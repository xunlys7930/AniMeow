package com.animeow.app.data.bangumi

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.animeow.app.MainActivity
import com.animeow.app.R
import com.animeow.app.data.BangumiImportConflictStrategy
import com.animeow.app.data.BangumiImportSummary
import com.animeow.app.data.cloud.BangumiAccountService
import com.animeow.app.data.cloud.SecureCloudSessionStore
import com.animeow.app.data.cloud.isBangumiAuthRejected
import com.animeow.app.data.importer.BangumiCollectionImporter
import com.animeow.app.data.importer.BangumiCollectionPreview
import com.animeow.app.data.remote.bangumiFailureMessage
import com.animeow.app.data.remote.normalizeBangumiUsername
import com.animeow.app.ui.importer.BangumiBatchDirection
import com.animeow.app.ui.importer.BangumiBatchField
import com.animeow.app.ui.importer.BangumiUploadState
import com.animeow.app.ui.importer.BangumiImportUiState
import com.animeow.app.ui.importer.hasField
import com.animeow.app.ui.importer.isBatchEligible
import com.animeow.app.ui.importer.privateImportFallbackWarning
import com.animeow.app.util.runCatchingCancellable
import com.animeow.app.util.withDataTransferLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private object BangumiTaskNotificationHelper {
    private const val CHANNEL_ID = "animeow_bangumi_batch_sync"
    private const val CHANNEL_NAME = "Bangumi 同步进度"
    const val UPLOAD_NOTIFICATION_ID = 4101
    const val IMPORT_NOTIFICATION_ID = 4102

    private fun post(context: Context, notificationId: Int, notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(context)
        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        CHANNEL_NAME,
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "显示后台运行的 Bangumi 收藏对比、合并与导入进度"
                        setShowBadge(false)
                    },
                )
            }
        }
    }

    private fun launchIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun showProgress(
        context: Context,
        notificationId: Int,
        title: String,
        content: String,
        progress: Int? = null,
        max: Int = 0,
    ) {
        runCatching {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.app_icon)
                .setContentTitle(title)
                .setContentText(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(launchIntent(context))
                .setPriority(NotificationCompat.PRIORITY_LOW)
            if (progress != null && max > 0) {
                builder.setProgress(max, progress.coerceIn(0, max), false)
            } else {
                builder.setProgress(0, 0, true)
            }
            post(context, notificationId, builder.build())
        }
    }

    fun showFinished(
        context: Context,
        notificationId: Int,
        title: String,
        content: String,
    ) {
        runCatching {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.app_icon)
                .setContentTitle(title)
                .setContentText(content)
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(launchIntent(context))
                .setPriority(NotificationCompat.PRIORITY_LOW)
            post(context, notificationId, builder.build())
        }
    }

    fun cancel(context: Context, notificationId: Int) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }
    }
}

internal class BangumiUploadSessionManager(
    private val context: Context,
    private val service: BangumiUploadService,
    private val scope: CoroutineScope,
    private val enableNotifications: Boolean = true,
    private val currentOwner: () -> Long? = { runCatching { SecureCloudSessionStore(context).load()?.userId }.getOrNull() },
    private val readLastReport: (Long) -> String? = service::lastReport,
) {
    private val refreshGeneration = AtomicLong()
    private val mutable = MutableStateFlow(BangumiUploadState())
    val state: StateFlow<BangumiUploadState> = mutable.asStateFlow()
    private var readingJob: Job? = null
    private val stop = AtomicBoolean(false)

    init {
        refreshSession()
    }

    fun refreshSession() {
        val generation = refreshGeneration.incrementAndGet()
        val userId = currentOwner()
        mutable.update { state ->
            val owner = state.preview?.account?.userId ?: state.report?.let { JSONObject(it).optLong("user_id") }
            if (!state.busy && owner != null && owner != userId) BangumiUploadState(kind = state.kind) else state
        }
        if (userId == null || mutable.value.let { it.busy || it.report != null || it.preview != null }) return
        scope.launch(Dispatchers.IO) {
            val report = readLastReport(userId) ?: return@launch
            if (currentOwner() != userId) return@launch
            mutable.update {
                if (refreshGeneration.get() == generation && it.report == null && it.preview == null && !it.busy)
                    it.copy(report = report) else it
            }
        }
    }

    fun chooseKind(kind: BangumiUploadKind) {
        if (!state.value.busy) mutable.update { it.copy(kind = kind, preview = null, choices = emptyMap(), error = null) }
    }

    fun read(allowAuto: Boolean = false) {
        if (state.value.busy) return
        val kind = state.value.kind
        mutable.update { it.copy(reading = true, preview = null, choices = emptyMap(), error = null, progress = "正在核对绑定账号") }
        if (enableNotifications) {
            BangumiTaskNotificationHelper.showProgress(
                context,
                BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                "Bangumi 收藏对比读取中",
                "正在核对绑定账号并读取${kind.label}收藏",
            )
        }
        readingJob = scope.launch {
            runCatchingCancellable {
                service.preview(kind) { read, total ->
                    mutable.update { it.copy(progress = "已读取 $read / $total 项收藏") }
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showProgress(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            "Bangumi 收藏对比读取中",
                            "已读取 $read / $total 项${kind.label}收藏",
                            progress = read,
                            max = total,
                        )
                    }
                }
            }.fold(
                onSuccess = { preview ->
                    val history = BangumiFieldHistory(context, preview.account)
                    val auto = if (allowAuto) history.auto else emptySet()
                    val chosen = if (auto.isEmpty()) emptyMap() else preview.rows.associate {
                        it.local.id to history.automatic(it, auto)
                    }.filterValues { it.selected }
                    mutable.update { it.copy(reading = false, preview = preview, choices = chosen, progress = "", report = null) }
                    if (chosen.isNotEmpty()) upload(privateNew = true)
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.cancel(context, BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID)
                    }
                },
                onFailure = { error ->
                    val msg = bangumiUploadFailureMessage(error, "读取失败，请稍后重试")
                    mutable.update { it.copy(reading = false, error = msg, progress = "") }
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            "Bangumi 收藏读取未完成",
                            msg,
                        )
                    }
                },
            )
        }
    }

    fun checkUncertain() {
        val current = state.value
        val report = current.report ?: return
        if (current.busy || current.preview != null) return
        mutable.update { it.copy(reading = true, error = null, progress = "正在核对本批次账号") }
        readingJob = scope.launch {
            runCatchingCancellable {
                service.checkUncertain(report) { index, total ->
                    mutable.update { it.copy(progress = "只读核对待确认作品 $index / $total") }
                }
            }.fold(
                onSuccess = { checked -> mutable.update { it.copy(reading = false, report = checked, progress = "") } },
                onFailure = { error ->
                    val message = bangumiUploadFailureMessage(error, "核对未完成，原批次保留，可读取完整收藏对比")
                    mutable.update { it.copy(reading = false, progress = "", error = message) }
                },
            )
        }
    }

    fun cancelRead() {
        if (!state.value.reading) return
        readingJob?.cancel()
        mutable.update { it.copy(reading = false, progress = "", preview = null, choices = emptyMap()) }
        if (enableNotifications) {
            BangumiTaskNotificationHelper.cancel(context, BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID)
        }
    }

    fun select(id: Long, choice: BangumiUploadChoice) {
        if (state.value.busy) return
        val row = state.value.preview?.rows?.firstOrNull { it.local.id == id } ?: return
        val previous = state.value.choices[id] ?: BangumiUploadChoice()
        val safe = row.sanitize(choice, previous)
        mutable.update { current ->
            val updated = if (safe.selected) current.choices + (id to safe) else current.choices - id
            current.copy(choices = updated)
        }
    }

    fun selectRows(ids: Set<Long>, localOnly: Boolean) {
        val current = state.value
        if (current.busy) return
        val next = current.choices.toMutableMap()
        current.preview?.rows?.filter { it.local.id in ids && (!localOnly || it.remote == null) }
            ?.forEach { row ->
                val safe = row.safeUploadChoice()
                if (safe.selected) next[row.local.id] = safe else next.remove(row.local.id)
            }
        mutable.update { it.copy(choices = next) }
    }

    fun selectDownloadRows(ids: Set<Long>) {
        val current = state.value
        if (current.busy) return
        val next = current.choices.toMutableMap()
        current.preview?.rows?.filter { it.local.id in ids }?.forEach { row ->
            val safe = row.safeDownloadChoice()
            if (safe.selected) next[row.local.id] = safe
        }
        mutable.update { it.copy(choices = next) }
    }

    fun toggleBatchField(ids: Set<Long>, direction: BangumiBatchDirection, field: BangumiBatchField) {
        val current = state.value
        if (current.busy) return
        val eligible = current.preview?.rows?.filter { it.local.id in ids && it.isBatchEligible(direction, field) }.orEmpty()
        if (eligible.isEmpty()) return
        val selectAll = eligible.any { !(current.choices[it.local.id]?.hasField(direction, field) ?: false) }
        val next = current.choices.toMutableMap()
        eligible.forEach { row ->
            val prev = next[row.local.id] ?: BangumiUploadChoice()
            val raw = when (direction) {
                BangumiBatchDirection.UPLOAD -> when (field) {
                    BangumiBatchField.STATUS -> prev.copy(status = selectAll, downloadStatus = if (selectAll) false else prev.downloadStatus)
                    BangumiBatchField.RATING -> prev.copy(rating = selectAll, downloadRating = if (selectAll) false else prev.downloadRating)
                    BangumiBatchField.PROGRESS -> prev.copy(progress = selectAll, downloadProgress = if (selectAll) false else prev.downloadProgress)
                }
                BangumiBatchDirection.DOWNLOAD -> when (field) {
                    BangumiBatchField.STATUS -> prev.copy(downloadStatus = selectAll, status = if (selectAll) false else prev.status)
                    BangumiBatchField.RATING -> prev.copy(downloadRating = selectAll, rating = if (selectAll) false else prev.rating)
                    BangumiBatchField.PROGRESS -> prev.copy(downloadProgress = selectAll, progress = if (selectAll) false else prev.progress)
                }
            }
            val safe = row.sanitize(raw, prev)
            if (safe.selected) next[row.local.id] = safe else next.remove(row.local.id)
        }
        mutable.update { it.copy(choices = next) }
    }

    fun clearRows(ids: Set<Long>) {
        if (!state.value.busy) mutable.update { current -> current.copy(choices = current.choices - ids) }
    }

    fun clearSelection() {
        if (!state.value.busy) mutable.update { it.copy(choices = emptyMap()) }
    }

    fun saveBookProgress(id: Long, rawVolumes: String, rawChapters: String) {
        val preview = state.value.preview ?: return
        if (state.value.busy) return
        val volumes = rawVolumes.trim().toIntOrNull()
        val chapters = rawChapters.trim().toIntOrNull()
        if (rawVolumes.isNotBlank() && volumes !in 0..10000 || rawChapters.isNotBlank() && chapters !in 0..10000) {
            mutable.update { it.copy(error = "卷数和话数请填写 0 至 10000，未知可留空") }
            return
        }
        mutable.update { it.copy(reading = true, error = null, progress = "正在保存书籍进度") }
        readingJob = scope.launch {
            runCatchingCancellable { service.saveBookProgress(preview, id, volumes, chapters) }.fold(
                onSuccess = {
                    mutable.update { it.copy(reading = false) }
                    read()
                },
                onFailure = { error ->
                    mutable.update { it.copy(reading = false, progress = "", error = bangumiUploadFailureMessage(error, "书籍进度未保存，请重新读取")) }
                },
            )
        }
    }

    fun proposeAssociation(id: Long, rawSubjectId: String) {
        val preview = state.value.preview ?: return
        if (state.value.busy) return
        val subjectId = rawSubjectId.trim().toLongOrNull()?.takeIf { it > 0 }
        if (subjectId == null) {
            mutable.update { it.copy(error = "请输入有效的 Bangumi 数字编号") }
            return
        }
        mutable.update { it.copy(reading = true, error = null, association = null, progress = "正在核对关联作品") }
        readingJob = scope.launch {
            runCatchingCancellable { service.proposeAssociation(preview, id, subjectId) }.fold(
                onSuccess = { proposal -> mutable.update { it.copy(reading = false, association = proposal, progress = "") } },
                onFailure = { error -> mutable.update { it.copy(reading = false, progress = "", error = bangumiUploadFailureMessage(error, "关联资料读取失败，请重试")) } },
            )
        }
    }

    fun dismissAssociation() {
        mutable.update { it.copy(association = null) }
    }

    fun confirmAssociation() {
        val proposal = state.value.association ?: return
        if (state.value.busy) return
        mutable.update { it.copy(reading = true, association = null, error = null, progress = "正在保存关联") }
        readingJob = scope.launch {
            runCatchingCancellable { service.confirmAssociation(proposal) }.fold(
                onSuccess = {
                    mutable.update { it.copy(reading = false) }
                    read()
                },
                onFailure = { error -> mutable.update { it.copy(reading = false, progress = "", error = bangumiUploadFailureMessage(error, "关联未保存，请重新读取")) } },
            )
        }
    }

    fun importRemote(subjectIds: Set<Long>, includeProgress: Boolean) {
        val preview = state.value.preview ?: return
        if (state.value.busy) return
        if (subjectIds.isEmpty()) return
        mutable.update { it.copy(adding = true, error = null, report = null) }
        if (enableNotifications) {
            BangumiTaskNotificationHelper.showProgress(
                context,
                BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                "Bangumi 收藏添加中",
                "正在将远端收藏添加到本机",
            )
        }
        scope.launch {
            runCatchingCancellable { service.importRemoteBatch(preview, subjectIds, includeProgress) }.fold(
                onSuccess = { result ->
                    mutable.update { it.copy(adding = false, preview = result.preview, report = result.report) }
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            "Bangumi 收藏添加完成",
                            "已添加 ${result.added} 部到本机，另有 ${subjectIds.size - result.added} 部未添加",
                        )
                    }
                },
                onFailure = { error ->
                    val report = withContext(Dispatchers.IO) { service.lastReport(preview.account.userId) }
                    val msg = bangumiUploadFailureMessage(error, "添加结果需要核实，请重新读取；不会自动重复添加")
                    mutable.update { it.copy(adding = false, preview = null, choices = emptyMap(), report = report, error = msg) }
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            "Bangumi 收藏添加未完成",
                            msg,
                        )
                    }
                },
            )
        }
    }

    fun restoreLatest() {
        val report = state.value.report ?: return
        if (state.value.busy) return
        mutable.update { it.copy(uploading = true, error = null) }
        scope.launch {
            runCatchingCancellable { service.restore(report) }.fold(
                onSuccess = { mutable.update { it.copy(uploading = false, report = null, progress = "本机已恢复，请重新对比") } },
                onFailure = { e -> mutable.update { it.copy(uploading = false, error = bangumiUploadFailureMessage(e, "恢复失败")) } }
            )
        }
    }

    fun selectPlan(ids: Set<Long>, mode: String) {
        mutable.update { current ->
            if (current.busy) return@update current
            val choices = current.choices.toMutableMap()
            current.preview?.rows?.filter { it.local.id in ids && it.changes.isNotEmpty() }?.forEach { row ->
                val previous = choices[row.local.id] ?: BangumiUploadChoice()
                val choice = when (mode) {
                    "sendTags" -> row.sanitize(previous.copy(tags = true, downloadTags = false))
                    "takeTags" -> row.sanitize(previous.copy(tags = false, downloadTags = true))
                    "sendComment" -> row.sanitize(previous.copy(comment = true, downloadComment = false))
                    "takeComment" -> row.sanitize(previous.copy(comment = false, downloadComment = true))
                    else -> row.plan(mode)
                }
                if (choice.selected) choices[row.local.id] = choice else choices.remove(row.local.id)
            }
            current.copy(choices = choices)
        }
    }

    fun upload(privateNew: Boolean) {
        val current = state.value
        if (current.busy || current.selectedCount == 0) return
        val preview = current.preview ?: return
        val totalSelected = current.selectedCount
        stop.set(false)
        mutable.update { it.copy(uploading = true, stopping = false, paused = false, error = null, report = null) }
        if (enableNotifications) {
            BangumiTaskNotificationHelper.showProgress(
                context,
                BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                "Bangumi 收藏合并进行中",
                "正在处理 0 / $totalSelected 项",
                progress = 0,
                max = totalSelected,
            )
        }
        scope.launch {
            runCatchingCancellable {
                service.execute(preview, current.choices, privateNew, stop::get, { state.value.paused }) { report ->
                    mutable.update { it.copy(report = report) }
                    if (enableNotifications) {
                        val done = runCatching {
                            val items = JSONObject(report).optJSONArray("items") ?: return@runCatching 0
                            (0 until items.length()).count { idx ->
                                items.getJSONObject(idx).optString("state") in setOf("uploaded", "downloaded", "merged", "skipped", "failed", "uncertain")
                            }
                        }.getOrDefault(0)
                        BangumiTaskNotificationHelper.showProgress(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            "Bangumi 收藏合并进行中",
                            "已处理 $done / $totalSelected 项（离开页面仍会在后台继续）",
                            progress = done,
                            max = totalSelected,
                        )
                    }
                }
            }.fold(
                onSuccess = { report ->
                    mutable.update { it.copy(uploading = false, stopping = false, paused = false, preview = null, choices = emptyMap(), report = report) }
                    if (enableNotifications) {
                        val result = JSONObject(report)
                        val items = result.getJSONArray("items")
                        val skipped = (0 until items.length()).count { items.getJSONObject(it).optString("state") == "skipped" }
                        val failed = (0 until items.length()).count { items.getJSONObject(it).optString("state") == "failed" }
                        val uncertain = (0 until items.length()).count { items.getJSONObject(it).optString("state") == "uncertain" }
                        val review = (0 until items.length()).count { items.getJSONObject(it).optBoolean("needs_review") }
                        val finished = result.optString("state") == "finished"
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            when {
                                !finished -> "Bangumi 收藏合并未全部完成"
                                failed > 0 || uncertain > 0 -> "Bangumi 收藏合并已完成（部分失败）"
                                review > 0 -> "Bangumi 本机记录需要核对"
                                else -> "Bangumi 收藏合并已完成"
                            },
                            when {
                                !finished -> "点击查看已处理项目和未完成原因"
                                uncertain > 0 || failed > 0 -> "失败 $failed 项，跳过 $skipped 项，待核实 $uncertain 项，点击查看详情"
                                review > 0 -> "有 $review 项修改已确认，本机记录需重新对比"
                                skipped > 0 -> "已跳过 $skipped 项，点击查看原因"
                                else -> "本次共处理 $totalSelected 项收藏，点击查看结果"
                            },
                        )
                    }
                },
                onFailure = { error ->
                    val msg = bangumiUploadFailureMessage(error, "操作未完成，请重新读取对比；已发出的修改可能需要核实")
                    mutable.update { it.copy(uploading = false, stopping = false, paused = false, preview = null, choices = emptyMap(), error = msg) }
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.UPLOAD_NOTIFICATION_ID,
                            "Bangumi 收藏合并未完成",
                            msg,
                        )
                    }
                },
            )
        }
    }

    fun togglePause() {
        mutable.update { if (it.uploading && !it.stopping) it.copy(paused = !it.paused) else it }
    }

    fun stopAfterCurrent() {
        stop.set(true)
        mutable.update { it.copy(stopping = true, paused = false) }
    }

    fun export(uri: Uri) {
        val report = state.value.report ?: return
        scope.launch {
            runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    check(SecureCloudSessionStore(context).load()?.userId == JSONObject(report).optLong("user_id")) { "账号已变化，请重新登录后查看记录" }
                    context.contentResolver.openOutputStream(uri, "w")?.use {
                        it.write(report.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入所选位置")
                }
            }.onFailure { error ->
                mutable.update { it.copy(error = bangumiUploadFailureMessage(error, "导出失败，请换个位置重试")) }
            }
        }
    }
}

internal class BangumiImportSessionManager(
    private val context: Context,
    private val importer: BangumiCollectionImporter,
    private val accountService: BangumiAccountService,
    private val relayService: BangumiRelayService,
    private val scope: CoroutineScope,
    private val enableNotifications: Boolean = true,
) {
    private val _state = MutableStateFlow<BangumiImportUiState>(BangumiImportUiState.Idle)
    val state: StateFlow<BangumiImportUiState> = _state.asStateFlow()
    private val _boundAccount = MutableStateFlow<String?>(null)
    val boundAccount: StateFlow<String?> = _boundAccount.asStateFlow()

    init {
        scope.launch {
            _boundAccount.value = runCatchingCancellable { accountService.fetchProfile() }
                .getOrNull()?.bangumi?.username
                ?: accountService.loadTokens()?.username?.takeIf(String::isNotBlank)
        }
    }

    fun inspect(username: String) {
        if (_state.value is BangumiImportUiState.Importing || _state.value is BangumiImportUiState.Loading) return
        val cleanUsername = normalizeBangumiUsername(username)
        if (cleanUsername.isEmpty()) {
            _state.value = BangumiImportUiState.Error("请输入 Bangumi 用户名或 UID")
            return
        }
        _state.value = BangumiImportUiState.Loading(cleanUsername)
        scope.launch {
            if (enableNotifications) {
                BangumiTaskNotificationHelper.showProgress(
                    context,
                    BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID,
                    "Bangumi 收藏读取中",
                    "正在读取 @$cleanUsername 的公开收藏",
                )
            }
            _state.value = runCatchingCancellable { importer.preview(cleanUsername) }
                .fold(
                    onSuccess = {
                        if (enableNotifications) BangumiTaskNotificationHelper.cancel(context, BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID)
                        BangumiImportUiState.Ready(it)
                    },
                    onFailure = {
                        if (enableNotifications) BangumiTaskNotificationHelper.cancel(context, BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID)
                        BangumiImportUiState.Error(bangumiFailureMessage(it, "读取公开收藏失败"))
                    },
                )
        }
    }

    fun inspectMine() {
        if (_state.value is BangumiImportUiState.Importing || _state.value is BangumiImportUiState.Loading) return
        val username = _boundAccount.value.orEmpty()
        _state.value = BangumiImportUiState.Loading(username, ownCollection = true)
        scope.launch {
            val resolved = username.ifEmpty {
                val name = runCatchingCancellable { accountService.fetchProfile() }
                    .getOrNull()?.bangumi?.username.orEmpty()
                if (name.isNotEmpty()) _boundAccount.value = name
                name
            }
            if (resolved.isEmpty()) {
                _state.value = BangumiImportUiState.Error(
                    "尚未绑定 Bangumi 账号：可到「账号与同步」绑定后免输用户名导入（含私密收藏），或输入用户名导入公开收藏",
                )
                return@launch
            }
            if (enableNotifications) {
                BangumiTaskNotificationHelper.showProgress(
                    context,
                    BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID,
                    "Bangumi 收藏读取中",
                    "正在读取 @$resolved 的动画与真人影视收藏",
                )
            }
            _state.value = runCatchingCancellable {
                val (preview, warning) = previewMineWithFallback(resolved)
                BangumiImportUiState.Ready(preview = preview, warning = warning, comparison = importer.compareAnime(preview))
            }.fold(
                onSuccess = {
                    if (enableNotifications) BangumiTaskNotificationHelper.cancel(context, BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID)
                    it
                },
                onFailure = {
                    if (enableNotifications) BangumiTaskNotificationHelper.cancel(context, BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID)
                    BangumiImportUiState.Error(bangumiFailureMessage(it, "读取收藏失败"))
                },
            )
        }
    }

    private suspend fun previewMineWithFallback(username: String): Pair<BangumiCollectionPreview, String?> {
        var directError: Throwable? = null
        var relayError: Throwable? = null
        for (route in BangumiRouteMemory.plan()) {
            when (route) {
                BangumiSyncRoute.DIRECT -> {
                    val direct = runCatchingCancellable { previewDirect(username) }
                    if (direct.isSuccess) {
                        BangumiRouteMemory.markDirectOk()
                        return direct.getOrThrow() to null
                    }
                    val error = direct.exceptionOrNull()!!
                    directError = error
                    if (isDirectRouteDown(error)) BangumiRouteMemory.markDirectDown()
                    if (!shouldFallbackToRelay(error)) break
                }
                BangumiSyncRoute.RELAY -> {
                    val relayed = runCatchingCancellable {
                        importer.previewSelfVia(username) { subjectType, offset, limit ->
                            relayService.fetchMyAnimeCollectionsPage(offset, limit, subjectType)
                        }
                    }
                    if (relayed.isSuccess) {
                        BangumiRouteMemory.markRelayOk()
                        return relayed.getOrThrow() to null
                    }
                    val error = relayed.exceptionOrNull()!!
                    relayError = error
                    if (error is BangumiRelayUnavailableException) {
                        BangumiRouteMemory.markRelayMissing()
                    } else if (directError == null && !shouldFallbackToRelay(error)) {
                        break
                    }
                }
            }
        }
        val fallback = runCatchingCancellable { importer.preview(username) }
        if (fallback.isSuccess) {
            return fallback.getOrThrow() to privateImportFallbackWarning(directError, relayError)
        }
        throw fallback.exceptionOrNull()!!
    }

    private suspend fun previewDirect(username: String): BangumiCollectionPreview {
        val first = runCatchingCancellable { importer.previewSelf(accountService.accessToken(), username) }
        if (first.isSuccess) return first.getOrThrow()
        val firstError = first.exceptionOrNull()!!
        if (!isBangumiAuthRejected(firstError)) throw firstError
        return importer.previewSelf(accountService.refreshTokens().accessToken, username)
    }

    fun selectStrategy(strategy: BangumiImportConflictStrategy) {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        _state.value = current.copy(strategy = strategy)
    }

    fun toggleComparison() {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        if (current.comparison != null) _state.value = current.copy(showingComparison = !current.showingComparison)
    }

    fun toggleSubject(subjectId: Long) {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        _state.value = current.copy(
            selectedSubjectIds = if (subjectId in current.selectedSubjectIds) {
                current.selectedSubjectIds - subjectId
            } else {
                current.selectedSubjectIds + subjectId
            },
        )
    }

    fun toggleAll() {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        val allIds = current.preview.candidates.mapTo(linkedSetOf()) { it.item.subjectId }
        _state.value = current.copy(
            selectedSubjectIds = if (current.selectedSubjectIds.size == allIds.size) emptySet() else allIds,
        )
    }

    fun setImportTags(enabled: Boolean) {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        _state.value = current.copy(importTags = enabled)
    }

    fun setImportPersonalRating(enabled: Boolean) {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        _state.value = current.copy(importPersonalRating = enabled)
    }

    fun confirmImport() {
        val current = _state.value as? BangumiImportUiState.Ready ?: return
        val selectedPreview = current.preview.copy(
            candidates = current.preview.candidates.filter { it.item.subjectId in current.selectedSubjectIds },
        )
        if (selectedPreview.candidates.isEmpty()) return
        val count = selectedPreview.candidates.size
        val request = current.copy(preview = selectedPreview, message = null)
        if (!_state.compareAndSet(current, BangumiImportUiState.Importing(request))) return
        scope.launch {
            if (enableNotifications) {
                BangumiTaskNotificationHelper.showProgress(
                    context,
                    BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID,
                    "Bangumi 收藏导入中",
                    "正在将 $count 部作品导入本地藏品库",
                )
            }
            _state.value = runCatchingCancellable {
                if (selectedPreview.viaToken || current.strategy == BangumiImportConflictStrategy.PREFER_MINE) {
                    val owner = accountService.fetchProfile().bangumi
                    check(selectedPreview.viaToken && owner?.username == selectedPreview.username) { "账号已变化，请重新读取" }
                }
                withDataTransferLock {
                    importer.applyImport(selectedPreview, current.strategy, current.importTags, current.importPersonalRating)
                }
            }.fold(
                onSuccess = { summary ->
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID,
                            "Bangumi 收藏导入完成",
                            "新增 ${summary.addedCount} · 合并 ${summary.mergedCount}",
                        )
                    }
                    BangumiImportUiState.Success(summary)
                },
                onFailure = { err ->
                    val msg = bangumiFailureMessage(err, "导入失败，资料库未发生改变")
                    if (enableNotifications) {
                        BangumiTaskNotificationHelper.showFinished(
                            context,
                            BangumiTaskNotificationHelper.IMPORT_NOTIFICATION_ID,
                            "Bangumi 收藏导入失败",
                            msg,
                        )
                    }
                    current.copy(message = msg)
                },
            )
        }
    }

    fun reset() {
        if (_state.value is BangumiImportUiState.Importing || _state.value is BangumiImportUiState.Loading) return
        _state.value = BangumiImportUiState.Idle
    }
}
