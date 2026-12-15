package com.animeow.app.ui.cloud

import com.animeow.app.ui.icons.AppIcons

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.cloud.CloudBackupFormat
import com.animeow.app.data.cloud.CloudBackupInfo
import com.animeow.app.data.cloud.BangumiBinding
import com.animeow.app.data.remote.BangumiOAuthCallback
import com.animeow.app.data.backup.NativeRestorePoint
import com.animeow.app.data.backup.NativeRestoreSelection
import com.animeow.app.data.cloud.CloudConflictPolicy
import com.animeow.app.data.cloud.CloudSyncSettings
import com.animeow.app.ui.backup.NativeRestoreSelectionContent
import com.animeow.app.ui.community.CommunityProfileEditorDialog
import com.animeow.app.ui.community.CommunityViewModel
import com.animeow.app.ui.components.motionAnimateContentSize
import com.animeow.app.ui.components.ConfirmationDialog
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut

internal enum class AuthMode(val label: String) {
    LOGIN("登录"),
    REGISTER("注册"),
    RESET("改密"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudAccountScreen(
    onBack: () -> Unit,
    onFeedbackPoolRequested: () -> Unit,
    onBangumiImportRequested: () -> Unit = {},
    onBangumiUploadRequested: () -> Unit = {},
    onBangumiAddMissing: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: CloudAccountViewModel = viewModel(),
    communityViewModel: CommunityViewModel = viewModel(),
    pendingBangumiOAuth: BangumiOAuthCallback? = null,
    onBangumiOAuthConsumed: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val communityState by communityViewModel.state.collectAsStateWithLifecycle()
    val communityLocalStatistics by communityViewModel.localStatistics.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    val iconActionScope = rememberCoroutineScope()
    var refreshingIcon by remember { mutableStateOf(false) }
    var showSelectiveConflict by remember(state.session?.userId, state.conflictBackup) { mutableStateOf(false) }
    var showChangePassword by remember { mutableStateOf(false) }
    var showLogoutConfirmation by rememberSaveable { mutableStateOf(false) }
    var showEditProfile by rememberSaveable { mutableStateOf(false) }
    var profileSaveError by rememberSaveable { mutableStateOf<String?>(null) }
    var backupPendingDeletion by remember { mutableStateOf<CloudBackupInfo?>(null) }
    var showSetPassword by remember { mutableStateOf(false) }
    var showUnbindConfirmation by rememberSaveable { mutableStateOf(false) }
    val contentEnter = motionFadeIn()
    val contentExit = motionFadeOut()
    LaunchedEffect(state.session?.token) {
        communityViewModel.refreshSession()
        if (state.session == null) showLogoutConfirmation = false
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHost.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    LaunchedEffect(pendingBangumiOAuth?.key) {
        val callback = pendingBangumiOAuth ?: return@LaunchedEffect
        onBangumiOAuthConsumed()
        viewModel.handleBangumiCallback(callback)
    }
    val uriHandler = LocalUriHandler.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var showBangumiLoginTip by rememberSaveable { mutableStateOf(false) }
    var failedAuthorizeUrl by remember { mutableStateOf<String?>(null) }
    // 登录、绑定、重新授权共用：先提示需要能访问 bgm.tv 的网络，用户选择「不再提示」后直接前往
    val requestBangumiAuth: () -> Unit = {
        if (state.syncSettings.bangumiLoginTipHidden) viewModel.startBangumiAuth() else showBangumiLoginTip = true
    }
    LaunchedEffect(state.bangumiAuthorizeUrl) {
        state.bangumiAuthorizeUrl?.let { url ->
            viewModel.consumeBangumiAuthorizeUrl()
            if (runCatching { uriHandler.openUri(url) }.isFailure) failedAuthorizeUrl = url
        }
    }
    if (showBangumiLoginTip) {
        BangumiLoginTipDialog(
            onContinue = { hide ->
                showBangumiLoginTip = false
                if (hide) viewModel.setBangumiLoginTipHidden(true)
                viewModel.startBangumiAuth()
            },
            onDismiss = { showBangumiLoginTip = false },
        )
    }
    failedAuthorizeUrl?.let { url ->
        BangumiAuthorizeOpenFailedDialog(
            onCopy = {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                failedAuthorizeUrl = null
                iconActionScope.launch { snackbarHost.showSnackbar("授权链接已复制") }
            },
            onDismiss = { failedAuthorizeUrl = null },
        )
    }
    if (state.bangumiMeteredPrompt) {
        BangumiMeteredSyncDialog(
            pendingCount = state.bangumiPendingCount,
            onSyncAnyway = { viewModel.syncBangumiNow(allowMetered = true) },
            onDismiss = viewModel::dismissBangumiMeteredPrompt,
        )
    }
    LaunchedEffect(state.passwordSetupRequested) {
        if (state.passwordSetupRequested) {
            showSetPassword = true
            viewModel.consumePasswordSetupRequest()
        }
    }
    LaunchedEffect(communityState.message) {
        communityState.message?.let {
            if (showEditProfile && !communityState.profileSaved) profileSaveError = it
            snackbarHost.showSnackbar(it)
            communityViewModel.clearMessage()
        }
    }
    LaunchedEffect(communityState.profileSaved) {
        if (communityState.profileSaved) {
            showEditProfile = false
            communityViewModel.consumeProfileSaved()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                title = { Text("云账号与设备备份") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Back, contentDescription = "返回")
                    }
                },
                actions = {
                    if (state.session != null) {
                        IconButton(onClick = {
                            iconActionScope.launch {
                                refreshingIcon = true
                                try { viewModel.refresh().join() } finally { refreshingIcon = false }
                            }
                        }, enabled = !state.busy) {
                            Icon(AppIcons.Refresh, contentDescription = "刷新", running = refreshingIcon)
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.configured) {
                item {
                    InfoCard(
                        title = "云端服务暂未开放",
                        body = "本地资料库、备份和导入仍可正常使用，之后再来看看吧。",
                    )
                }
            } else {
                item {
                    AnimatedContent(
                        targetState = state.session,
                        transitionSpec = { contentEnter togetherWith contentExit },
                        label = "cloud-account",
                    ) { session ->
                        if (session == null) AuthCard(state.busy, viewModel, requestBangumiAuth)
                        else AccountCard(
                            username = session.username,
                            profileNickname = communityState.currentUser?.nickname,
                            busy = state.busy,
                            bangumi = state.bangumi,
                            hasPassword = state.hasPassword,
                            onChangePassword = { showChangePassword = true },
                            onEditProfile = {
                                profileSaveError = null
                                communityViewModel.refreshSession()
                                showEditProfile = true
                            },
                            onSetPassword = { showSetPassword = true },
                            onBangumiAuth = requestBangumiAuth,
                            onBangumiUnbind = { showUnbindConfirmation = true },
                            onLogout = { showLogoutConfirmation = true },
                        )
                    }
                }
                if (state.session == null) {
                    item {
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Bangumi 同步说明", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "1. 先在上方登录或注册 AniMeow 账号（也可直接用 Bangumi 登录）\n2. 登录后连接 Bangumi 账号，即可开启进度自动同步，或批量对比上传本机收藏",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = onBangumiImportRequested) { Text("仅按用户名导入公开收藏") }
                            }
                        }
                    }
                }
                if (state.session != null) {
                    item {
                        BangumiSyncSection(
                            settings = state.syncSettings,
                            pendingCount = state.bangumiPendingCount,
                            busy = state.busy,
                            syncing = state.bangumiSyncing,
                            viewModel = viewModel,
                            bangumi = state.bangumi,
                            onBindRequested = requestBangumiAuth,
                            onUploadRequested = onBangumiUploadRequested,
                            onAddMissing = onBangumiAddMissing,
                            onImportRequested = onBangumiImportRequested,
                        )
                    }
                    item {
                        val current = state
                        current.session?.let { SyncSection(it, current.syncSettings, current.busy, viewModel) }
                    }
                    item {
                        BackupSection(
                            backups = state.backups,
                            busy = state.busy,
                            viewModel = viewModel,
                            onDelete = { backupPendingDeletion = it },
                        )
                    }
                    if (state.restorePoints.isNotEmpty()) {
                        item { RestorePointSection(state.restorePoints, state.busy, viewModel::prepareRestorePoint) }
                    }
                    item { FeedbackEntrySection(onFeedbackPoolRequested) }
                }
            }
            if (state.busy) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator()
                        Text("正在安全处理…", modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }

    if (showLogoutConfirmation && state.session != null) {
        ConfirmationDialog(
            title = "退出当前账号？",
            message = "将退出账号“${state.session!!.username}”。本地追番资料和已发布的帖子会保留；同步、发帖和互动需要重新登录。",
            confirmLabel = "退出登录",
            onConfirm = { showLogoutConfirmation = false; viewModel.logout() },
            onDismiss = { showLogoutConfirmation = false },
            destructive = true,
            busy = state.busy,
        )
    }

    state.preparedRestore?.let { prepared ->
        var selection by remember(state.session?.userId, prepared.backup) { mutableStateOf(NativeRestoreSelection()) }
        val isLegacy = prepared.format == CloudBackupFormat.LEGACY
        val diffs = state.preparedRestoreDiffs
        var itemDecisions by remember(state.session?.userId, prepared.backup, diffs) {
            mutableStateOf(
                diffs.associate { entry ->
                    entry.itemKey to when (entry.diffType) {
                        com.animeow.app.data.backup.BackupDiffType.CHANGED ->
                            com.animeow.app.data.backup.MergeItemDecision.KEEP_LOCAL
                        com.animeow.app.data.backup.BackupDiffType.ONLY_REMOTE ->
                            if (entry.typeConflict) com.animeow.app.data.backup.MergeItemDecision.SKIP
                            else com.animeow.app.data.backup.MergeItemDecision.USE_REMOTE
                        com.animeow.app.data.backup.BackupDiffType.ONLY_LOCAL ->
                            com.animeow.app.data.backup.MergeItemDecision.KEEP_LOCAL
                    }
                },
            )
        }
        var confirmOverwrite by remember(state.session?.userId, prepared.backup) { mutableStateOf(false) }
        val changedCount = diffs.count { it.diffType == com.animeow.app.data.backup.BackupDiffType.CHANGED }
        val onlyRemoteCount = diffs.count { it.diffType == com.animeow.app.data.backup.BackupDiffType.ONLY_REMOTE }
        val onlyLocalCount = diffs.count { it.diffType == com.animeow.app.data.backup.BackupDiffType.ONLY_LOCAL }

        AlertDialog(
            onDismissRequest = viewModel::cancelRestore,
            title = { Text(if (isLegacy) "迁移旧版云备份？" else "从云端合并或恢复备份") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(prepared.backup.fileName, fontWeight = FontWeight.SemiBold)
                    Text("云端 → 本机 · ${prepared.backup.createdAt.ifBlank { prepared.backup.uploadDate }} · ${formatBytes(prepared.backup.payloadSize)}")
                    Text("来源设备尾号 ${prepared.backup.deviceId?.takeLast(6) ?: "未记录"} · ${prepared.preview.tagCount} 个标签")
                    Text("${prepared.preview.animeCount} 部动画、书籍或真人影视 · ${prepared.preview.gameCount} 部游戏 · ${prepared.preview.audioCount} 部音声 · ${prepared.preview.characterCount} 个角色 · ${prepared.preview.coverCount} 张封面")
                    if (isLegacy) {
                        Text(
                            "已识别为 1.3.9 旧版格式。迁移会替换当前资料库，并导入作品、书籍、系列、标签、观看记录、角色与本地封面。",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "当前外观、交互、云账号和 2.0 专属设置会保留；操作前会自动创建完整恢复点。",
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            "合并前会自动创建恢复点。安全合并保留本机独有记录。同一本书的文件指纹不同时，保留本机阅读位置和书签。",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (diffs.isEmpty()) {
                            Text(
                                "差异对比：本机核心藏品与该云备份一致。",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text(
                                "差异预览：${changedCount} 项冲突 · ${onlyRemoteCount} 项云端新增 · ${onlyLocalCount} 项仅本机",
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (changedCount > 0) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            itemDecisions = itemDecisions.toMutableMap().apply {
                                                diffs.filter { it.diffType == com.animeow.app.data.backup.BackupDiffType.CHANGED }
                                                    .forEach { put(it.itemKey, com.animeow.app.data.backup.MergeItemDecision.KEEP_LOCAL) }
                                            }
                                        },
                                    ) { Text("冲突全留本机") }
                                    OutlinedButton(
                                        onClick = {
                                            itemDecisions = itemDecisions.toMutableMap().apply {
                                                diffs.filter { it.diffType == com.animeow.app.data.backup.BackupDiffType.CHANGED }
                                                    .forEach { put(it.itemKey, com.animeow.app.data.backup.MergeItemDecision.USE_REMOTE) }
                                            }
                                        },
                                    ) { Text("冲突全用云端") }
                                }
                            }
                            diffs.take(60).forEach { entry ->
                                val decision = itemDecisions[entry.itemKey]
                                    ?: com.animeow.app.data.backup.MergeItemDecision.KEEP_LOCAL
                                ElevatedCard(Modifier.fillMaxWidth()) {
                                    Column(
                                        Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            "[${entry.kindLabel}] ${entry.title}",
                                            fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "本机：${entry.localSummary}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            "云端：${entry.remoteSummary}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        when (entry.diffType) {
                                            com.animeow.app.data.backup.BackupDiffType.CHANGED -> {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    FilterChip(
                                                        selected = decision == com.animeow.app.data.backup.MergeItemDecision.KEEP_LOCAL,
                                                        onClick = {
                                                            itemDecisions = itemDecisions + (entry.itemKey to com.animeow.app.data.backup.MergeItemDecision.KEEP_LOCAL)
                                                        },
                                                        label = { Text("保留本机") },
                                                    )
                                                    FilterChip(
                                                        selected = decision == com.animeow.app.data.backup.MergeItemDecision.USE_REMOTE,
                                                        onClick = {
                                                            itemDecisions = itemDecisions + (entry.itemKey to com.animeow.app.data.backup.MergeItemDecision.USE_REMOTE)
                                                        },
                                                        label = { Text("采用云端") },
                                                    )
                                                }
                                            }
                                            com.animeow.app.data.backup.BackupDiffType.ONLY_REMOTE -> {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    FilterChip(
                                                        selected = decision == com.animeow.app.data.backup.MergeItemDecision.USE_REMOTE,
                                                        onClick = {
                                                            itemDecisions = itemDecisions + (entry.itemKey to com.animeow.app.data.backup.MergeItemDecision.USE_REMOTE)
                                                        },
                                                        enabled = !entry.typeConflict,
                                                        label = { Text("导入本机") },
                                                    )
                                                    FilterChip(
                                                        selected = decision == com.animeow.app.data.backup.MergeItemDecision.SKIP,
                                                        onClick = {
                                                            itemDecisions = itemDecisions + (entry.itemKey to com.animeow.app.data.backup.MergeItemDecision.SKIP)
                                                        },
                                                        label = { Text("跳过") },
                                                    )
                                                }
                                            }
                                            com.animeow.app.data.backup.BackupDiffType.ONLY_LOCAL -> {
                                                Text(
                                                    "合并时保留本机独有记录",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (diffs.size > 60) {
                                Text(
                                    "当前仅展示前 60 条差异，其余共 ${diffs.size} 条将按上方批量/默认规则合并。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        NativeRestoreSelectionContent(
                            selection = selection,
                            onSelectionChange = { selection = it },
                        )
                        if (confirmOverwrite) {
                            Text(
                                "确认清空并全量替换为云端？本机独有条目将被移除（覆盖前将自动创建恢复点）。",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (!confirmOverwrite) confirmOverwrite = true
                                else viewModel.confirmRestore(selection)
                            },
                            enabled = !state.busy && !selection.isEmpty,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (confirmOverwrite) "再次点击确认全量覆盖本机" else "全量覆盖本机（清空并替换为云端）")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isLegacy) {
                            viewModel.confirmRestore(
                                NativeRestoreSelection(
                                    libraryAndCharacters = true,
                                    analysisHistory = true,
                                    appearanceSettings = false,
                                ),
                            )
                        } else {
                            viewModel.confirmMergeRestore(selection, itemDecisions)
                        }
                    },
                    enabled = !state.busy && (isLegacy || !selection.isEmpty),
                ) { Text(if (isLegacy) "确认迁移" else "按以上选择安全合并") }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelRestore) { Text("取消") } },
        )
    }

    state.preparedRestorePoint?.let { prepared ->
        AlertDialog(
            onDismissRequest = viewModel::cancelRestorePoint,
            title = { Text("回退到这个恢复点？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(prepared.point.createdAt.replace('T', ' ').take(19), fontWeight = FontWeight.SemiBold)
                    Text("${prepared.prepared.summary.animeCount} 部动画、书籍或真人影视 · ${prepared.prepared.summary.gameCount} 部游戏 · ${prepared.prepared.summary.audioCount} 部音声 · ${prepared.prepared.summary.characterCount} 个角色")
                    Text("回退后会重新检测与云端的同步关系。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { Button(onClick = viewModel::confirmRestorePoint) { Text("确认回退") } },
            dismissButton = { TextButton(onClick = viewModel::cancelRestorePoint) { Text("取消") } },
        )
    }

    state.conflictBackup?.let { backup ->
        val owner = state.session ?: return@let
        var confirmCloud by remember(owner, backup) { mutableStateOf<Boolean?>(null) }
        if (confirmCloud != null) {
            val useCloud = confirmCloud == true
            AlertDialog(
                onDismissRequest = { confirmCloud = null },
                title = { Text(if (useCloud) "确认用云端覆盖本机？" else "确认上传本机资料？") },
                text = {
                    Text("当前账号 ${state.session?.username.orEmpty()}\n${backup.fileName} · ${backup.createdAt.ifBlank { backup.uploadDate }}\n" +
                        if (useCloud) "本机独有内容可能被移除。操作前会创建本机恢复点。"
                        else "本机内容将成为新的云端备份，本次不会合并云端独有修改。")
                },
                confirmButton = {
                    Button(enabled = !state.busy, onClick = {
                        confirmCloud = null
                        if (useCloud) viewModel.resolveConflictWithCloud(owner, backup) else viewModel.resolveConflictWithLocal(owner, backup)
                    }) { Text(if (useCloud) "覆盖本机" else "上传本机资料") }
                },
                dismissButton = { TextButton(onClick = { confirmCloud = null }) { Text("返回对比") } },
            )
        } else AlertDialog(
            onDismissRequest = viewModel::dismissConflict,
            title = { Text("发现设备间冲突") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("本机与云端都在上次同步后发生了变化。任何云端覆盖操作都会先创建本机恢复点。")
                    Text(
                        "云端：${backup.createdAt.ifBlank { backup.uploadDate }} · ${formatBytes(backup.payloadSize)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = viewModel::prepareConflictDiff,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("对比差异并逐条合并（推荐）") }
                    OutlinedButton(
                        onClick = { showSelectiveConflict = true },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("按范围安全合并（冲突留本机）") }
                    OutlinedButton(
                        onClick = { confirmCloud = true },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("采用云端全部内容（覆盖本机）") }
                }
            },
            confirmButton = {
                Button(onClick = { confirmCloud = false }, enabled = !state.busy) {
                    Text("保留本机并上传")
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissConflict) { Text("稍后处理") } },
        )
    }

    if (showSelectiveConflict && state.conflictBackup != null) {
        SelectiveConflictDialog(
            busy = state.busy,
            onDismiss = { showSelectiveConflict = false },
            onConfirm = { selection ->
                showSelectiveConflict = false
                viewModel.resolveConflictSelectively(selection)
            },
        )
    }
    state.session?.let { session ->
        if (showChangePassword) {
            PasswordResetDialog(
                username = session.username,
                busy = state.busy,
                onSubmit = { password, inviteCode ->
                    showChangePassword = false
                    viewModel.resetPassword(session.username, password, inviteCode)
                },
                onDismiss = { showChangePassword = false },
            )
        }
        if (showSetPassword) {
            FirstPasswordSetupDialog(
                username = session.username,
                busy = state.busy,
                onSubmit = { password ->
                    showSetPassword = false
                    viewModel.setFirstPassword(password)
                },
                onDismiss = { showSetPassword = false },
            )
        }
    }

    if (showUnbindConfirmation) {
        ConfirmationDialog(
            title = "解除 Bangumi 绑定？",
            message = "只解除账号关联：本地追番记录、云备份都不会变化，Bangumi 侧数据也不会被删除或改动。解绑后仍可随时重新绑定。",
            confirmLabel = "解除绑定",
            onConfirm = {
                showUnbindConfirmation = false
                viewModel.unbindBangumi()
            },
            onDismiss = { showUnbindConfirmation = false },
            destructive = true,
            busy = state.busy,
        )
    }

    if (showEditProfile) {
        val profile = communityState.currentUser
        if (profile != null) {
            CommunityProfileEditorDialog(
                profile = profile,
                localStatistics = communityLocalStatistics,
                token = communityState.session?.token,
                busy = communityState.busy,
                presetImages = communityState.presetImages,
                presetDisclaimer = communityState.presetDisclaimer,
                saveError = profileSaveError,
                onDismiss = { showEditProfile = false },
                onSave = { nickname, signature, privateProfile, showStatistics, selected, avatar, removeAvatar, presetAvatar ->
                    profileSaveError = null
                    communityViewModel.updateProfile(
                        nickname = nickname,
                        signature = signature,
                        privateProfile = privateProfile,
                        showStatistics = showStatistics,
                        selectedStatistics = selected,
                        avatarUri = avatar,
                        removeAvatar = removeAvatar,
                        presetAvatar = presetAvatar,
                    )
                },
            )
        } else {
            AlertDialog(
                onDismissRequest = { showEditProfile = false },
                title = { Text("正在加载社区资料") },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator()
                        Text("正在获取你的社区名片…")
                    }
                },
                confirmButton = {},
            )
        }
    }

    backupPendingDeletion?.let { backup ->
        AlertDialog(
            onDismissRequest = { backupPendingDeletion = null },
            title = { Text("删除这份云端备份？") },
            text = { Text("${backup.fileName}\n删除后无法从服务器找回，本机资料不会变化。") },
            confirmButton = {
                Button(onClick = {
                    backupPendingDeletion = null
                    viewModel.deleteBackup(backup)
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { backupPendingDeletion = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun AuthCard(busy: Boolean, viewModel: CloudAccountViewModel, onBangumiAuth: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(AuthMode.LOGIN) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    ElevatedCard(modifier = Modifier.fillMaxWidth().motionAnimateContentSize()) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("连接我的 AniMeow", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("换号后仍使用本机资料库。登录其他账号前请核对本地收藏和同步设置，避免把上一账号的内容上传到新账号。", style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = onBangumiAuth,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            ) { Text("使用 Bangumi 账号登录") }
            Text(
                "无需注册，自动创建 AniMeow 账号（每台设备限一个）；已有账号可先登录再绑定。首次授权需在浏览器打开 Bangumi 官网，部分网络环境下可能无法直接连接。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Text("或使用 AniMeow 账号", style = MaterialTheme.typography.labelLarge)
            OutlinedButton(onClick = viewModel::loginWithDevice, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("用本机登录")
            }
            Text("曾在本设备注册过的账号，可直接登录。未关联账号时仍可使用密码或 Bangumi 登录。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AuthMode.entries.forEach { item ->
                    FilterChip(
                        selected = mode == item,
                        onClick = {
                            mode = item
                            confirmPassword = ""
                            validationError = null
                        },
                        label = { Text(item.label) },
                    )
                }
            }
            OutlinedTextField(username, { username = it }, modifier = Modifier.fillMaxWidth(), label = { Text("用户名") }, singleLine = true)
            CloudPasswordField(
                value = password,
                onValueChange = {
                    password = it
                    validationError = null
                },
                label = if (mode == AuthMode.RESET) "新密码" else "密码",
                visible = passwordVisible,
                onVisibilityChanged = { passwordVisible = it },
            )
            if (mode != AuthMode.LOGIN) {
                CloudPasswordField(
                    value = confirmPassword,
                    onValueChange = {
                        confirmPassword = it
                        validationError = null
                    },
                    label = "确认密码",
                    visible = confirmPasswordVisible,
                    onVisibilityChanged = { confirmPasswordVisible = it },
                )
                if (mode == AuthMode.REGISTER) {
                    Text(
                        "每台设备只能创建一个账号；创建后，该账号仍可在其他手机或平板正常登录。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    OutlinedTextField(
                        inviteCode,
                        { inviteCode = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("旧版邀请码（可选）") },
                        supportingText = { Text("仅原邀请码注册账号在非注册设备改密时需要") },
                        singleLine = true,
                    )
                }
            }
            validationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    val error = validateCloudAuthForm(mode, username, password, confirmPassword, inviteCode)
                    if (error != null) {
                        validationError = error
                    } else {
                        when (mode) {
                            AuthMode.LOGIN -> viewModel.login(username, password)
                            AuthMode.REGISTER -> viewModel.register(username, password)
                            AuthMode.RESET -> viewModel.resetPassword(username, password, inviteCode)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            ) { Text(mode.label) }
        }
    }
}

@Composable
private fun AccountCard(
    username: String,
    profileNickname: String?,
    busy: Boolean,
    bangumi: BangumiBinding?,
    hasPassword: Boolean,
    onChangePassword: () -> Unit,
    onEditProfile: () -> Unit,
    onSetPassword: () -> Unit,
    onBangumiAuth: () -> Unit,
    onBangumiUnbind: () -> Unit,
    onLogout: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(username, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        profileNickname
                            ?.takeIf { it.isNotBlank() && it != username }
                            ?.let { "社区昵称：$it" }
                            ?: "本地优先 · 同步策略由你决定",
                    )
                }
                IconButton(onClick = onChangePassword, enabled = !busy) {
                    Icon(AppIcons.PasswordReset, contentDescription = "修改密码")
                }
                IconButton(onClick = onLogout, enabled = !busy) {
                    Icon(AppIcons.Logout, contentDescription = "退出登录")
                }
            }
            OutlinedButton(onClick = onEditProfile, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(AppIcons.Edit, contentDescription = null)
                Text("编辑个人资料", modifier = Modifier.padding(start = 6.dp))
            }
            Text("Bangumi 账号", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (bangumi != null) {
                Text(
                    bangumi.nickname?.takeIf { it.isNotBlank() }
                        ?.let { "$it（@${bangumi.username}）" }
                        ?: "@${bangumi.username}",
                    fontWeight = FontWeight.SemiBold,
                )
                if (!bangumi.tokenActive) {
                    Text(
                        "Bangumi 授权已过期：收藏导入与同步暂时不可用，点「重新连接」即可恢复。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onBangumiAuth, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(if (bangumi.tokenActive) "重新授权" else "重新连接")
                    }
                    OutlinedButton(onClick = onBangumiUnbind, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text("解除绑定")
                    }
                }
            } else {
                OutlinedButton(onClick = onBangumiAuth, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("绑定 Bangumi 账号")
                }
                Text(
                    "绑定后可导入收藏并同步观看进度与评分；本地删除作品不会影响 Bangumi 数据。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!hasPassword) {
                FilledTonalButton(onClick = onSetPassword, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("设置登录密码")
                }
                Text(
                    "Bangumi 快捷登录的账号需先设置密码，才能解除绑定或在其他设备用密码登录。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
internal fun PasswordResetDialog(
    username: String,
    busy: Boolean,
    onSubmit: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember(username) { mutableStateOf("") }
    var confirmPassword by remember(username) { mutableStateOf("") }
    var inviteCode by remember(username) { mutableStateOf("") }
    var passwordVisible by remember(username) { mutableStateOf(false) }
    var confirmPasswordVisible by remember(username) { mutableStateOf(false) }
    var validationError by rememberSaveable(username) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改密码") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("账号：$username", fontWeight = FontWeight.SemiBold)
                Text("新账号会验证注册设备；原邀请码账号仍可填写旧邀请码。修改后当前设备会退出登录。")
                CloudPasswordField(
                    value = password,
                    onValueChange = { password = it; validationError = null },
                    label = "新密码",
                    visible = passwordVisible,
                    onVisibilityChanged = { passwordVisible = it },
                )
                CloudPasswordField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; validationError = null },
                    label = "确认新密码",
                    visible = confirmPasswordVisible,
                    onVisibilityChanged = { confirmPasswordVisible = it },
                )
                OutlinedTextField(
                    value = inviteCode,
                    onValueChange = { inviteCode = it; validationError = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("旧版邀请码（可选）") },
                    supportingText = { Text("仅原邀请码注册账号在其他设备改密时需要") },
                    singleLine = true,
                )
                validationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = {
                    val error = validateCloudAuthForm(
                        AuthMode.RESET,
                        username,
                        password,
                        confirmPassword,
                        inviteCode,
                    )
                    if (error == null) onSubmit(password, inviteCode) else validationError = error
                },
            ) { Text("修改并退出") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun FirstPasswordSetupDialog(
    username: String,
    busy: Boolean,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember(username) { mutableStateOf("") }
    var confirmPassword by remember(username) { mutableStateOf("") }
    var passwordVisible by remember(username) { mutableStateOf(false) }
    var confirmPasswordVisible by remember(username) { mutableStateOf(false) }
    var validationError by rememberSaveable(username) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置登录密码") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("账号：$username", fontWeight = FontWeight.SemiBold)
                Text("设置密码后即可解除 Bangumi 绑定，或在其他设备用密码登录。当前登录状态不会退出。")
                CloudPasswordField(
                    value = password,
                    onValueChange = { password = it; validationError = null },
                    label = "新密码",
                    visible = passwordVisible,
                    onVisibilityChanged = { passwordVisible = it },
                )
                CloudPasswordField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; validationError = null },
                    label = "确认新密码",
                    visible = confirmPasswordVisible,
                    onVisibilityChanged = { confirmPasswordVisible = it },
                )
                validationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = {
                    val error = when {
                        password.length !in 6..72 -> "密码需为 6-72 位"
                        confirmPassword != password -> "两次输入的密码不一致"
                        else -> null
                    }
                    if (error == null) onSubmit(password) else validationError = error
                },
            ) { Text("设置密码") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun CloudPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onVisibilityChanged: (Boolean) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { onVisibilityChanged(!visible) }) {
                Icon(
                    if (visible) AppIcons.VisibilityOff else AppIcons.Visibility,
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
                )
            }
        },
        singleLine = true,
    )
}

internal fun validateCloudAuthForm(
    mode: AuthMode,
    username: String,
    password: String,
    confirmPassword: String,
    inviteCode: String,
): String? = when {
    username.trim().isEmpty() -> "请填写用户名"
    password.length !in 6..72 -> "密码需为 6–72 位"
    mode != AuthMode.LOGIN && password != confirmPassword -> "两次输入的密码不一致"
    else -> null
}

@Composable
private fun SyncSection(
    session: com.animeow.app.data.cloud.CloudSession,
    settings: CloudSyncSettings,
    busy: Boolean,
    viewModel: CloudAccountViewModel,
) {
    var pendingPolicy by remember(session) { mutableStateOf<CloudConflictPolicy?>(null) }
    var confirmAccount by remember(session) { mutableStateOf(false) }
    val iconActionScope = rememberCoroutineScope()
    var syncingIcon by remember(session) { mutableStateOf(false) }
    fun synchronize() {
        iconActionScope.launch {
            syncingIcon = true
            try { viewModel.syncNow(session).join() } finally { syncingIcon = false }
        }
    }
    if (confirmAccount) {
        ConfirmationDialog(
            title = "确认同步账号",
            message = "本机资料由不同账号共用。是否与「${session.username}」同步？云端为空或仅有旧格式时会上传本机资料。可比较的备份有差异时会先询问。完成后，已开启的后台同步将使用此账号。",
            confirmLabel = "确认同步",
            onConfirm = { confirmAccount = false; synchronize() },
            onDismiss = { confirmAccount = false },
            busy = busy,
        )
    }
    fun save(
        enabled: Boolean = settings.autoSyncEnabled,
        interval: Int = settings.intervalHours,
        unmetered: Boolean = settings.unmeteredOnly,
        policy: CloudConflictPolicy = settings.conflictPolicy,
    ) = viewModel.updateSyncConfiguration(enabled, interval, unmetered, policy)

    ElevatedCard(modifier = Modifier.fillMaxWidth().motionAnimateContentSize()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("设备同步", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        settings.lastSyncMessage ?: "本地修改优先保存，按下方策略处理冲突",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(onClick = {
                    if (settings.backgroundAccountConfirmed) synchronize() else confirmAccount = true
                }, enabled = !busy) {
                    Icon(AppIcons.Sync, contentDescription = null, running = syncingIcon)
                    Text("同步", Modifier.padding(start = 5.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("后台自动同步", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (settings.autoSyncEnabled && !settings.backgroundAccountConfirmed)
                            "后台同步已暂停。请核对当前账号，点「同步」完成一次同步后恢复。"
                        else "仅在有网络且电量充足时运行",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = settings.autoSyncEnabled,
                    onCheckedChange = { save(enabled = it) },
                    enabled = !busy,
                )
            }
            if (settings.autoSyncEnabled) {
                Text("同步间隔", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(6, 12, 24, 72, 168)) { hours ->
                        FilterChip(
                            selected = settings.intervalHours == hours,
                            onClick = { save(interval = hours) },
                            label = { Text(if (hours < 24) "${hours} 小时" else "${hours / 24} 天") },
                            enabled = !busy,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("仅不限流量网络")
                        Text("适合封面较多的资料库", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = settings.unmeteredOnly,
                        onCheckedChange = { save(unmetered = it) },
                        enabled = !busy,
                    )
                }
            }
            Text("冲突处理", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(CloudConflictPolicy.entries) { policy ->
                    FilterChip(
                        selected = settings.conflictPolicy == policy,
                        onClick = {
                            if (policy == CloudConflictPolicy.ASK) save(policy = policy)
                            else if (policy != settings.conflictPolicy) pendingPolicy = policy
                        },
                        label = { Text(policy.label) },
                        enabled = !busy,
                    )
                }
            }
            Text("本机设备尾号 ${settings.deviceId.takeLast(6).ifBlank { "未登记" }} · " +
                when {
                    settings.pendingConflictBackupId != null -> "有冲突待处理"
                    settings.autoSyncEnabled && !settings.backgroundAccountConfirmed -> "等待确认同步账号"
                    settings.lastSyncAt == null -> "暂无同步完成记录"
                    !settings.autoSyncEnabled -> "自动同步已关闭"
                    else -> "已开启自动同步"
                }, style = MaterialTheme.typography.bodySmall)
            settings.lastSyncAt?.let {
                Text(
                    "最近处理：${it.replace('T', ' ').take(19)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    pendingPolicy?.let { policy ->
        ConfirmationDialog(
            title = "启用${policy.label}？",
            message = if (policy == CloudConflictPolicy.PREFER_CLOUD) {
                "设备间发生冲突时，将自动采用云端内容并替换本机对应资料，操作前会建立本机恢复点。选择“每次询问”可逐次确认。"
            } else {
                "设备间发生冲突时，将自动上传本机内容作为新的云端备份。选择“每次询问”可逐次确认。"
            },
            confirmLabel = "确认启用",
            onConfirm = { pendingPolicy = null; save(policy = policy) },
            onDismiss = { pendingPolicy = null },
            busy = busy,
        )
    }
}

@Composable
private fun BackupSection(
    backups: List<CloudBackupInfo>,
    busy: Boolean,
    viewModel: CloudAccountViewModel,
    onDelete: (CloudBackupInfo) -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("云端数据存储", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("服务器保留最近 3 份；云备份同步核心数据与网络封面链接（不含离线封面与字体），本地完整备份可保留全部离线资源", style = MaterialTheme.typography.bodySmall)
                }
                FilledTonalButton(onClick = viewModel::uploadBackup, enabled = !busy) {
                    Icon(AppIcons.CloudUpload, contentDescription = null)
                    Text("上传", modifier = Modifier.padding(start = 5.dp))
                }
            }
            if (backups.isEmpty()) Text("还没有云端备份", color = MaterialTheme.colorScheme.onSurfaceVariant)
            backups.forEach { backup ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(backup.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text("${formatBytes(backup.payloadSize)} · ${backup.createdAt.ifBlank { backup.uploadDate }}", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { viewModel.prepareRestore(backup) }, enabled = !busy) {
                        Icon(AppIcons.CloudDownload, contentDescription = "恢复")
                    }
                    IconButton(onClick = { onDelete(backup) }, enabled = !busy) {
                        Icon(AppIcons.Delete, contentDescription = "删除云端备份")
                    }
                }
            }
        }
    }
}

@Composable
private fun RestorePointSection(
    points: List<NativeRestorePoint>,
    busy: Boolean,
    onRestore: (NativeRestorePoint) -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("安全恢复点", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("云端覆盖前自动保留，最多 3 份。", style = MaterialTheme.typography.bodySmall)
            points.forEach { point ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(point.createdAt.replace('T', ' ').take(19), fontWeight = FontWeight.SemiBold)
                        Text(
                            "${formatBytes(point.sizeBytes)} · ${point.reason}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { onRestore(point) }, enabled = !busy) { Text("回退") }
                }
            }
        }
    }
}

@Composable
private fun FeedbackEntrySection(onOpen: () -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(AppIcons.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("开放反馈池", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "公开浏览建议与处理状态，也可以提交问题或功能想法。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = onOpen) { Text("打开反馈池") }
            }
        }
    }
}

@Composable
private fun SelectiveConflictDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (NativeRestoreSelection) -> Unit,
) {
    var library by rememberSaveable { mutableStateOf(true) }
    var analysis by rememberSaveable { mutableStateOf(false) }
    var appearance by rememberSaveable { mutableStateOf(false) }
    val selection = NativeRestoreSelection(
        libraryAndCharacters = library,
        analysisHistory = analysis,
        appearanceSettings = appearance,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("按范围合并云端内容") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("云端新增作品将合并到本机，相同作品保留本机修改；外观与设置项采用云端配置。合并前会自动保存恢复点。")
                NativeRestoreSelectionContent(selection) { updated ->
                    library = updated.libraryAndCharacters
                    analysis = updated.analysisHistory
                    appearance = updated.appearanceSettings
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selection) }, enabled = !busy && !selection.isEmpty) {
                Text("安全合并")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun InfoCard(title: String, body: String) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${"%.1f".format(bytes / 1024.0)} KB"
    else -> "${"%.1f".format(bytes / 1024.0 / 1024.0)} MB"
}
