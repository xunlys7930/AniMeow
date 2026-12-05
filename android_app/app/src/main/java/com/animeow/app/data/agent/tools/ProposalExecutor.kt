package com.animeow.app.data.agent.tools

import androidx.room.withTransaction
import com.animeow.app.data.MediaSeriesEntity
import com.animeow.app.data.MediaSeriesKind
import com.animeow.app.data.MediaSeriesMember
import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.UndoEntry
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.encodeAppliedIndices
import com.animeow.app.data.agent.model.parseAppliedIndices
import com.animeow.app.data.audio.AudioWork
import com.animeow.app.data.audio.normalizeAudioWork
import com.animeow.app.data.games.GameEntity
import com.animeow.app.data.games.gameStatuses
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.data.local.TagEntity
import com.animeow.app.data.local.normalizeAnimeMemo
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.util.runCatchingCancellable
import com.animeow.app.util.withDataTransferLock
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class ProposalApplyOutcome(
    val success: Boolean,
    val status: ProposalStatus,
    val appliedCount: Int,
    val totalCount: Int,
    val message: String,
    val conflictDetail: String? = null,
    val proposalId: String? = null,
)

internal data class ProposalRevertOutcome(
    val success: Boolean,
    val message: String,
)

private val proposalMutationLock = Mutex()

internal class ProposalExecutor(
    private val mainDatabase: AniMeowDatabase,
    private val agentDao: AgentDao,
) {
    suspend fun applyProposal(
        proposalId: String,
        selectedIndices: Set<Int>? = null,
    ): ProposalApplyOutcome = proposalMutationLock.withLock {
        val proposal = agentDao.getProposal(proposalId)
            ?: return@withLock ProposalApplyOutcome(false, ProposalStatus.FAILED, 0, 0, "找不到该方案，可能已被清理")
        val currentStatus = ProposalStatus.fromWire(proposal.status)
        if (currentStatus != ProposalStatus.PENDING) {
            saveEvent(proposal, "apply", "invalid_status")
            return@withLock ProposalApplyOutcome(
                success = false,
                status = currentStatus,
                appliedCount = 0,
                totalCount = 0,
                message = "该方案当前状态为「${currentStatus.displayLabel}」，无法重复执行",
            )
        }

        val items = runCatching { ProposalItem.listFromJsonString(proposal.itemsJson) }
            .getOrElse { err ->
                saveEvent(proposal, "apply", "invalid_data")
                return@withLock ProposalApplyOutcome(false, ProposalStatus.FAILED, 0, 0, "方案数据损坏：${err.message}")
            }
        val targetItems = if (selectedIndices == null) {
            items
        } else {
            items.filter { it.index in selectedIndices }
        }
        if (targetItems.isEmpty()) {
            saveEvent(proposal, "apply", "empty_selection", totalCount = items.size)
            return@withLock ProposalApplyOutcome(false, ProposalStatus.PENDING, 0, items.size, "请至少勾选 1 项变更后再执行")
        }

        val undoEntries = mutableListOf<UndoEntry>()
        val appliedIndices = mutableListOf<Int>()

        val txResult = runCatchingCancellable {
            withDataTransferLock {
                mainDatabase.withTransaction {
                    for (item in targetItems) {
                        val undo = executeActionInTx(item.index, item.action)
                        undoEntries += undo
                        appliedIndices += item.index
                    }
                }
            }
        }

        val now = Instant.now().toString()
        if (txResult.isFailure) {
            val detail = txResult.exceptionOrNull()?.message ?: "校验未通过，已全部回滚"
            val updated = proposal.copy(
                status = ProposalStatus.FAILED.wireValue,
                conflictDetail = "本次写入 0 项：$detail",
                updatedAt = now,
            )
            saveEvent(updated, "apply", "rolled_back", totalCount = items.size, selectedCount = targetItems.size)
            return@withLock ProposalApplyOutcome(
                success = false,
                status = ProposalStatus.FAILED,
                appliedCount = 0,
                totalCount = items.size,
                message = "执行失败，已回滚全部更改（写入 0 项）：$detail",
                conflictDetail = updated.conflictDetail,
            )
        }

        val finalStatus = if (appliedIndices.size == items.size) {
            ProposalStatus.APPLIED
        } else {
            ProposalStatus.PARTIALLY_APPLIED
        }
        saveEvent(
            proposal.copy(
                status = finalStatus.wireValue,
                appliedIndicesJson = encodeAppliedIndices(appliedIndices),
                undoSnapshotJson = UndoEntry.listToJsonString(undoEntries),
                conflictDetail = null,
                appliedAt = now,
                updatedAt = now,
            ),
            "apply", "success", appliedIndices.size, items.size, targetItems.size,
        )
        ProposalApplyOutcome(
            success = true,
            status = finalStatus,
            appliedCount = appliedIndices.size,
            totalCount = items.size,
            message = "已执行 ${appliedIndices.size} 项" + if (appliedIndices.size < items.size) "（未勾选 ${items.size - appliedIndices.size} 项）" else "",
        )
    }

    suspend fun revertProposal(proposalId: String): ProposalRevertOutcome = proposalMutationLock.withLock {
        val proposal = agentDao.getProposal(proposalId)
            ?: return@withLock ProposalRevertOutcome(false, "找不到该方案记录")
        val currentStatus = ProposalStatus.fromWire(proposal.status)
        if (!currentStatus.canRevert) {
            saveEvent(proposal, "revert", "invalid_status")
            return@withLock ProposalRevertOutcome(false, "当前状态为「${currentStatus.displayLabel}」，不可撤销")
        }
        val undoEntries = runCatching { UndoEntry.listFromJsonString(proposal.undoSnapshotJson) }.getOrDefault(emptyList())
        if (undoEntries.isEmpty()) {
            saveEvent(proposal, "revert", "missing_snapshot")
            return@withLock ProposalRevertOutcome(false, "缺少撤销快照，无法安全还原")
        }

        val txResult = runCatchingCancellable {
            withDataTransferLock {
                mainDatabase.withTransaction {
                    for (entry in undoEntries.asReversed()) {
                        revertEntryInTx(entry)
                    }
                }
            }
        }
        if (txResult.isFailure) {
            val reason = txResult.exceptionOrNull()?.message ?: "目标记录已被后续修改"
            saveEvent(proposal, "revert", "rolled_back", selectedCount = undoEntries.size)
            return@withLock ProposalRevertOutcome(false, "无法撤销（已保留当前数据）：$reason")
        }

        val now = Instant.now().toString()
        saveEvent(
            proposal.copy(
                status = ProposalStatus.REVERTED.wireValue,
                revertedAt = now,
                updatedAt = now,
            ),
            "revert", "success", undoEntries.size,
        )
        ProposalRevertOutcome(true, "已成功撤销本次修改并还原原记录")
    }

    suspend fun rejectProposal(proposalId: String, assistantSessionId: Long? = null): Boolean = proposalMutationLock.withLock {
        val proposal = agentDao.getProposal(proposalId) ?: return@withLock false
        if (assistantSessionId != null && proposal.sessionId != assistantSessionId) return@withLock false
        val action = if (assistantSessionId == null) "reject" else "cancel"
        if (ProposalStatus.fromWire(proposal.status) != ProposalStatus.PENDING) {
            saveEvent(proposal, action, "invalid_status")
            return@withLock false
        }
        val now = Instant.now().toString()
        saveEvent(proposal.copy(status = ProposalStatus.REJECTED.wireValue, updatedAt = now), action, "success")
        true
    }

    private suspend fun saveEvent(
        proposal: AgentProposalEntity,
        action: String,
        result: String,
        changedCount: Int = 0,
        totalCount: Int = 0,
        selectedCount: Int = 0,
        isNewProposal: Boolean = false,
    ) {
        val events = proposal.lifecycleEventsJson?.let(::JSONArray) ?: JSONArray()
        events.put(
            JSONObject()
                .put("at", Instant.now().toString())
                .put("action", action)
                .put("result", result)
                .put("status", proposal.status)
                .put("changedCount", changedCount)
                .put("totalCount", totalCount)
                .put("selectedCount", selectedCount),
        )
        withContext(NonCancellable) {
            val recorded = proposal.copy(lifecycleEventsJson = events.toString())
            if (isNewProposal) agentDao.upsertProposal(recorded) else agentDao.updateProposal(recorded)
        }
    }

    suspend fun applyDirectQuickProgress(
        sessionId: Long,
        runId: String,
        title: String,
        item: ProposalItem,
    ): ProposalApplyOutcome {
        val proposalId = "prop_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val undoEntries = mutableListOf<UndoEntry>()
        val txResult = runCatchingCancellable {
            withDataTransferLock {
                mainDatabase.withTransaction {
                    undoEntries += executeActionInTx(item.index, item.action)
                }
            }
        }
        val now = Instant.now().toString()
        if (txResult.isFailure) {
            val detail = txResult.exceptionOrNull()?.message ?: "快捷更新失败，未写入任何数据"
            return ProposalApplyOutcome(
                success = false,
                status = ProposalStatus.FAILED,
                appliedCount = 0,
                totalCount = 1,
                message = detail,
                conflictDetail = detail,
            )
        }
        saveEvent(
            AgentProposalEntity(
                id = proposalId,
                sessionId = sessionId,
                runId = runId,
                category = ProposalCategory.QUICK_PROGRESS.wireValue,
                title = title,
                summary = item.diffSummary,
                status = ProposalStatus.APPLIED.wireValue,
                itemsJson = ProposalItem.listToJsonString(listOf(item)),
                appliedIndicesJson = encodeAppliedIndices(listOf(item.index)),
                undoSnapshotJson = UndoEntry.listToJsonString(undoEntries),
                createdAt = now,
                appliedAt = now,
                updatedAt = now,
            ),
            "quick_progress", "success", 1, 1, 1, isNewProposal = true,
        )
        return ProposalApplyOutcome(
            success = true,
            status = ProposalStatus.APPLIED,
            appliedCount = 1,
            totalCount = 1,
            message = "已快捷更新：${item.diffSummary}",
            proposalId = proposalId,
        )
    }

    private suspend fun executeActionInTx(index: Int, action: ProposalAction): UndoEntry {
        val dao = mainDatabase.libraryDao()
        val gameDao = mainDatabase.gameDao()
        val audioDao = mainDatabase.audioWorkDao()

        return when (action) {
            is ProposalAction.UpdateWork -> when (action.ref.kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val old = dao.getAnime(action.ref.id)
                        ?: error("作品 #${action.ref.id} 已不存在")
                    require(old.deletedAt == null) { "「${old.title}」在回收站中，请先恢复" }
                    val actualKind = if (normalizeSubjectType(old.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                    require(actualKind == action.ref.kind) { "作品 #${old.id} 载体不匹配" }
                    require(old.title == action.expectedTitle) { "「${action.expectedTitle}」已被改名为「${old.title}」，请让助手重新核对" }
                    if (action.expectedUpdatedMarker != null) {
                        val currentMarker = (old.updatedAt ?: 0L).toString()
                        require(currentMarker == action.expectedUpdatedMarker) { "「${old.title}」在预览后已被手动修改，已停止覆盖" }
                    }
                    val p = action.patch
                    val nextTotal = p.totalEpisodes ?: old.totalEpisodes
                    require(nextTotal >= 0) { "总集数不能为负数" }
                    var nextWatched = p.watchedEpisodes ?: old.watchedEpisodes
                    require(nextWatched >= 0) { "进度不能为负数" }
                    if (nextTotal > 0 && nextWatched > nextTotal) {
                        require(p.watchedEpisodes == null) { "已看集数（$nextWatched）不能超过总集数（$nextTotal）" }
                        nextWatched = nextTotal
                    }
                    val nextStatus = p.status?.trim()?.takeIf(String::isNotEmpty) ?: old.status
                    val nextRating = when {
                        p.clearPersonalScore -> null
                        p.personalScore != null -> {
                            require(p.personalScore in 0.0..10.0) { "评分需在 0–10 之间" }
                            if (p.personalScore <= 0.0) null else (p.personalScore * 10.0).roundToInt().coerceIn(1, 100)
                        }
                        else -> old.rating
                    }
                    val nextExtSource = p.externalSource ?: old.externalSource
                    val nextExtId = p.externalId ?: old.externalId
                    if (!nextExtSource.isNullOrBlank() && !nextExtId.isNullOrBlank() &&
                        (nextExtSource != old.externalSource || nextExtId != old.externalId)
                    ) {
                        val conflict = dao.getAnimeByExternalIdIncludingDeleted(nextExtSource, nextExtId)
                        if (conflict != null && conflict.id != old.id) {
                            error("外部编号 $nextExtSource:$nextExtId 已被「${conflict.title}」(#${conflict.id}) 占用")
                        }
                    }
                    val nowMs = System.currentTimeMillis()
                    val nextTitle = p.title?.trim()?.takeIf(String::isNotEmpty) ?: old.title
                    val updated = old.copy(
                        title = nextTitle,
                        originalTitle = p.originalTitle?.trim() ?: old.originalTitle,
                        status = nextStatus,
                        watchedEpisodes = nextWatched,
                        totalEpisodes = nextTotal,
                        bookReadVolumes = p.bookReadVolumes ?: old.bookReadVolumes,
                        bookReadChapters = p.bookReadChapters ?: old.bookReadChapters,
                        rating = nextRating,
                        review = p.review ?: old.review,
                        memo = p.memo?.let(::normalizeAnimeMemo) ?: old.memo,
                        airDate = p.airDate ?: old.airDate,
                        coverUrl = p.coverUrl?.takeIf(String::isNotBlank) ?: old.coverUrl,
                        studio = p.studio ?: old.studio,
                        synopsis = p.synopsis ?: old.synopsis,
                        mediaFormat = p.mediaFormat ?: old.mediaFormat,
                        voiceActors = p.voiceActors ?: old.voiceActors,
                        watchStartDate = p.startedOn ?: old.watchStartDate,
                        watchFinishDate = p.finishedOn ?: old.watchFinishDate,
                        externalSource = nextExtSource,
                        externalId = nextExtId,
                        updatedAt = nowMs,
                    )
                    dao.updateAnime(updated)
                    UndoEntry(
                        index = index,
                        kind = "anime_update",
                        payload = JSONObject()
                            .put("id", old.id)
                            .put("beforeTitle", old.title)
                            .put("beforeOriginalTitle", old.originalTitle ?: JSONObject.NULL)
                            .put("beforeStatus", old.status)
                            .put("beforeWatched", old.watchedEpisodes)
                            .put("beforeTotal", old.totalEpisodes)
                            .put("beforeBookVolumes", old.bookReadVolumes ?: JSONObject.NULL)
                            .put("beforeBookChapters", old.bookReadChapters ?: JSONObject.NULL)
                            .put("beforeRating", old.rating ?: JSONObject.NULL)
                            .put("beforeReview", old.review ?: JSONObject.NULL)
                            .put("beforeMemo", old.memo ?: JSONObject.NULL)
                            .put("beforeAirDate", old.airDate ?: JSONObject.NULL)
                            .put("beforeCoverUrl", old.coverUrl ?: JSONObject.NULL)
                            .put("beforeStudio", old.studio ?: JSONObject.NULL)
                            .put("beforeSynopsis", old.synopsis ?: JSONObject.NULL)
                            .put("beforeMediaFormat", old.mediaFormat ?: JSONObject.NULL)
                            .put("beforeVoiceActors", old.voiceActors ?: JSONObject.NULL)
                            .put("beforeStartDate", old.watchStartDate ?: JSONObject.NULL)
                            .put("beforeFinishDate", old.watchFinishDate ?: JSONObject.NULL)
                            .put("beforeExtSource", old.externalSource ?: JSONObject.NULL)
                            .put("beforeExtId", old.externalId ?: JSONObject.NULL)
                            .put("beforeUpdatedAt", old.updatedAt ?: JSONObject.NULL)
                            .put("afterUpdatedAt", nowMs),
                    )
                }

                WorkKind.GAME -> {
                    val old = gameDao.get(action.ref.id) ?: error("游戏 #${action.ref.id} 已不存在")
                    require(old.deletedAt == null) { "游戏「${old.title}」在回收站中" }
                    require(old.title == action.expectedTitle) { "「${action.expectedTitle}」已被改名为「${old.title}」" }
                    if (action.expectedUpdatedMarker != null) {
                        require(old.updatedAt == action.expectedUpdatedMarker) { "游戏「${old.title}」在预览后已被手动修改" }
                    }
                    val p = action.patch
                    val nextStatus = p.status?.trim()?.takeIf(String::isNotEmpty)?.let { normalizeWorkStatusForKind(WorkKind.GAME, it) } ?: old.status
                    require(nextStatus in gameStatuses) { "不支持的游戏状态：$nextStatus" }
                    val nextMinutes = p.playMinutes ?: old.playMinutes
                    require(nextMinutes >= 0) { "游玩时长不能为负" }
                    val nextRating = when {
                        p.clearPersonalScore -> 0
                        p.personalScore != null -> {
                            require(p.personalScore in 0.0..10.0) { "评分需在 0–10 之间" }
                            if (p.personalScore <= 0.0) 0 else p.personalScore.roundToInt().coerceIn(1, 10)
                        }
                        else -> old.rating
                    }
                    var nextBangumiId = old.bangumiId
                    var nextVndbId = old.vndbId
                    if (!p.externalSource.isNullOrBlank() && !p.externalId.isNullOrBlank()) {
                        when (p.externalSource.lowercase()) {
                            "bangumi" -> {
                                val bgmId = p.externalId.toLongOrNull() ?: error("Bangumi 游戏编号必须是数字：${p.externalId}")
                                val conflict = gameDao.byBangumiId(bgmId)
                                if (conflict != null && conflict.id != old.id) error("Bangumi 编号 $bgmId 已被游戏「${conflict.title}」占用")
                                nextBangumiId = bgmId
                            }
                            "vndb" -> {
                                val conflict = gameDao.byVndbId(p.externalId)
                                if (conflict != null && conflict.id != old.id) error("VNDB 编号 ${p.externalId} 已被游戏「${conflict.title}」占用")
                                nextVndbId = p.externalId
                            }
                        }
                    }
                    val nowIso = Instant.now().toString()
                    val updated = old.copy(
                        title = p.title?.trim()?.takeIf(String::isNotEmpty) ?: old.title,
                        originalTitle = p.originalTitle?.trim() ?: old.originalTitle,
                        status = nextStatus,
                        playMinutes = nextMinutes,
                        rating = nextRating,
                        review = p.review ?: old.review,
                        releaseDate = p.airDate ?: old.releaseDate,
                        developer = p.studio ?: old.developer,
                        publisher = p.publisher ?: old.publisher,
                        platforms = p.platforms ?: old.platforms,
                        selectedPlatform = p.selectedPlatform ?: old.selectedPlatform,
                        genre = p.genre ?: old.genre,
                        synopsis = p.synopsis ?: old.synopsis,
                        coverUrl = p.coverUrl?.takeIf(String::isNotBlank) ?: old.coverUrl,
                        startedOn = p.startedOn ?: old.startedOn,
                        finishedOn = p.finishedOn ?: old.finishedOn,
                        bangumiId = nextBangumiId,
                        vndbId = nextVndbId,
                        updatedAt = nowIso,
                    )
                    gameDao.update(updated)
                    UndoEntry(
                        index = index,
                        kind = "game_update",
                        payload = JSONObject()
                            .put("id", old.id)
                            .put("beforeTitle", old.title)
                            .put("beforeOriginalTitle", old.originalTitle)
                            .put("beforeStatus", old.status)
                            .put("beforePlayMinutes", old.playMinutes)
                            .put("beforeRating", old.rating)
                            .put("beforeReview", old.review)
                            .put("beforeReleaseDate", old.releaseDate)
                            .put("beforeDeveloper", old.developer)
                            .put("beforePublisher", old.publisher)
                            .put("beforePlatforms", old.platforms)
                            .put("beforeSelectedPlatform", old.selectedPlatform)
                            .put("beforeGenre", old.genre)
                            .put("beforeSynopsis", old.synopsis)
                            .put("beforeCoverUrl", old.coverUrl)
                            .put("beforeStartedOn", old.startedOn)
                            .put("beforeFinishedOn", old.finishedOn)
                            .put("beforeBangumiId", old.bangumiId ?: JSONObject.NULL)
                            .put("beforeVndbId", old.vndbId ?: JSONObject.NULL)
                            .put("beforeUpdatedAt", old.updatedAt)
                            .put("afterUpdatedAt", nowIso),
                    )
                }

                WorkKind.AUDIO -> {
                    val old = audioDao.get(action.ref.id) ?: error("音声 #${action.ref.id} 已不存在")
                    require(old.deletedAt == null) { "音声「${old.title}」在回收站中" }
                    require(old.title == action.expectedTitle) { "「${action.expectedTitle}」已被改名为「${old.title}」" }
                    if (action.expectedUpdatedMarker != null) {
                        require(old.updatedAt == action.expectedUpdatedMarker) { "音声「${old.title}」在预览后已被手动修改" }
                    }
                    val p = action.patch
                    val nextStatus = p.status?.trim()?.takeIf(String::isNotEmpty)?.let { normalizeWorkStatusForKind(WorkKind.AUDIO, it) } ?: old.status
                    val nextRating = when {
                        p.clearPersonalScore -> 0
                        p.personalScore != null -> {
                            require(p.personalScore in 0.0..10.0) { "评分需在 0–10 之间" }
                            if (p.personalScore <= 0.0) 0 else p.personalScore.roundToInt().coerceIn(1, 10)
                        }
                        else -> old.rating
                    }
                    val nowIso = Instant.now().toString()
                    val candidate = normalizeAudioWork(
                        old.copy(
                            title = p.title?.trim()?.takeIf(String::isNotEmpty) ?: old.title,
                            originalTitle = p.originalTitle?.trim() ?: old.originalTitle,
                            status = nextStatus,
                            category = p.category ?: old.category,
                            listenedSeconds = p.listenedSeconds ?: old.listenedSeconds,
                            durationSeconds = p.durationSeconds ?: old.durationSeconds,
                            rating = nextRating,
                            review = p.review ?: old.review,
                            releaseDate = p.airDate ?: old.releaseDate,
                            circle = p.studio ?: old.circle,
                            voiceActors = p.voiceActors ?: old.voiceActors,
                            workCode = p.workCode ?: p.externalId ?: old.workCode,
                            sourceUrl = p.sourceUrl ?: old.sourceUrl,
                            coverUrl = p.coverUrl?.takeIf(String::isNotBlank) ?: old.coverUrl,
                            updatedAt = nowIso,
                        ),
                    )
                    audioDao.update(candidate)
                    UndoEntry(
                        index = index,
                        kind = "audio_update",
                        payload = JSONObject()
                            .put("id", old.id)
                            .put("beforeTitle", old.title)
                            .put("beforeOriginalTitle", old.originalTitle)
                            .put("beforeStatus", old.status)
                            .put("beforeCategory", old.category)
                            .put("beforeListened", old.listenedSeconds)
                            .put("beforeDuration", old.durationSeconds)
                            .put("beforeRating", old.rating)
                            .put("beforeReview", old.review)
                            .put("beforeReleaseDate", old.releaseDate)
                            .put("beforeCircle", old.circle)
                            .put("beforeVoiceActors", old.voiceActors)
                            .put("beforeWorkCode", old.workCode)
                            .put("beforeSourceUrl", old.sourceUrl)
                            .put("beforeCoverUrl", old.coverUrl)
                            .put("beforeUpdatedAt", old.updatedAt)
                            .put("afterUpdatedAt", nowIso),
                    )
                }
            }

            is ProposalAction.AddWork -> when (action.kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    if (!action.externalSource.isNullOrBlank() && !action.externalId.isNullOrBlank()) {
                        val existing = dao.getAnimeByExternalIdIncludingDeleted(action.externalSource, action.externalId)
                        if (existing != null) {
                            error("作品「${action.title}」的外链 ${action.externalSource}:${action.externalId} 已存在于「${existing.title}」(#${existing.id})")
                        }
                    }
                    val nowMs = System.currentTimeMillis()
                    val initialRating = action.personalScore?.takeIf { it > 0.0 }?.let {
                        require(it in 0.0..10.0) { "评分需在 0–10 之间" }
                        (it * 10.0).roundToInt().coerceIn(1, 100)
                    }
                    val entity = AnimeEntity(
                        title = action.title.trim(),
                        originalTitle = action.originalTitle?.trim(),
                        status = action.status,
                        totalEpisodes = (action.totalEpisodes ?: 0).coerceAtLeast(0),
                        bookReadVolumes = action.bookReadVolumes,
                        bookReadChapters = action.bookReadChapters,
                        rating = initialRating,
                        review = action.review,
                        subjectType = action.kind.wireKey,
                        airDate = action.airDate,
                        studio = action.studio,
                        synopsis = action.synopsis,
                        mediaFormat = action.mediaFormat,
                        voiceActors = action.voiceActors,
                        coverUrl = action.coverUrl,
                        externalSource = action.externalSource,
                        externalId = action.externalId,
                        createdAt = Instant.now().toString(),
                        updatedAt = nowMs,
                    )
                    val newId = dao.insertAnime(entity)
                    val createdTagIds = mutableListOf<Long>()
                    if (action.tags.isNotEmpty()) {
                        val links = action.tags.distinct().map { tagName ->
                            val existingTag = dao.getTagByName(tagName)
                            val tid = existingTag?.id ?: dao.insertTag(TagEntity(name = tagName)).also { createdTagIds += it }
                            AnimeTagEntity(animeId = newId, tagId = tid)
                        }
                        dao.insertAnimeTags(links)
                    }
                    UndoEntry(
                        index = index,
                        kind = "anime_add",
                        payload = JSONObject()
                            .put("id", newId)
                            .put("createdTagIds", JSONArray(createdTagIds)),
                    )
                }
                WorkKind.GAME -> {
                    val bgmId = if (action.externalSource.equals("bangumi", ignoreCase = true)) action.externalId?.toLongOrNull() else null
                    val vnId = if (action.externalSource.equals("vndb", ignoreCase = true)) action.externalId else null
                    if (bgmId != null) {
                        gameDao.byBangumiId(bgmId)?.let { error("Bangumi 游戏编号 $bgmId 已存在于「${it.title}」(#${it.id})") }
                    }
                    if (!vnId.isNullOrBlank()) {
                        gameDao.byVndbId(vnId)?.let { error("VNDB 编号 $vnId 已存在于「${it.title}」(#${it.id})") }
                    }
                    val initialRating = action.personalScore?.takeIf { it > 0.0 }?.roundToInt()?.coerceIn(1, 10) ?: 0
                    val normStatus = normalizeWorkStatusForKind(WorkKind.GAME, action.status).takeIf { it in gameStatuses } ?: "想玩"
                    val entity = GameEntity(
                        title = action.title.trim(),
                        originalTitle = action.originalTitle.orEmpty(),
                        status = normStatus,
                        playMinutes = (action.playMinutes ?: 0L).coerceAtLeast(0L),
                        rating = initialRating,
                        review = action.review.orEmpty(),
                        releaseDate = action.airDate.orEmpty(),
                        developer = action.studio.orEmpty(),
                        publisher = action.publisher.orEmpty(),
                        platforms = action.platforms.orEmpty(),
                        genre = action.genre.orEmpty(),
                        synopsis = action.synopsis.orEmpty(),
                        coverUrl = action.coverUrl.orEmpty(),
                        bangumiId = bgmId,
                        vndbId = vnId,
                        tags = action.tags.distinct().joinToString("，"),
                    )
                    val newId = gameDao.insert(entity)
                    UndoEntry(index = index, kind = "game_add", payload = JSONObject().put("id", newId))
                }
                WorkKind.AUDIO -> {
                    val initialRating = action.personalScore?.takeIf { it > 0.0 }?.roundToInt()?.coerceIn(1, 10) ?: 0
                    val normStatus = normalizeWorkStatusForKind(WorkKind.AUDIO, action.status)
                    val resolvedCode = action.workCode
                        ?: action.externalId?.takeIf { action.externalSource.equals("dlsite", ignoreCase = true) }
                        ?: ""
                    val entity = normalizeAudioWork(
                        AudioWork(
                            title = action.title.trim(),
                            originalTitle = action.originalTitle.orEmpty(),
                            status = normStatus,
                            category = action.category ?: "其他",
                            listenedSeconds = (action.listenedSeconds ?: 0L).coerceAtLeast(0L),
                            durationSeconds = (action.durationSeconds ?: 0L).coerceAtLeast(0L),
                            rating = initialRating,
                            review = action.review.orEmpty(),
                            releaseDate = action.airDate.orEmpty(),
                            circle = action.studio.orEmpty(),
                            voiceActors = action.voiceActors.orEmpty(),
                            workCode = resolvedCode,
                            sourceUrl = action.sourceUrl.orEmpty(),
                            coverUrl = action.coverUrl.orEmpty(),
                            tags = action.tags.distinct().joinToString("，"),
                        ),
                    )
                    val newId = audioDao.insert(entity)
                    UndoEntry(index = index, kind = "audio_add", payload = JSONObject().put("id", newId))
                }
            }

            is ProposalAction.ManageWorkTags -> when (action.ref.kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val old = dao.getAnime(action.ref.id) ?: error("作品 #${action.ref.id} 已不存在")
                    require(old.deletedAt == null && old.title == action.expectedTitle) { "「${action.expectedTitle}」状态已变化" }
                    val beforeTagIds = dao.getTagIdsForAnime(old.id)
                    val allTagsById = dao.getAllTags().associateBy { it.id }
                    val beforeNames = beforeTagIds.mapNotNull { allTagsById[it]?.name }
                    val nextNames = computeNextTags(beforeNames, action.addTags, action.removeTags, action.replaceTags)
                    val createdTagIds = mutableListOf<Long>()
                    val nextIds = nextNames.map { name ->
                        val existing = dao.getTagByName(name)
                        existing?.id ?: dao.insertTag(TagEntity(name = name)).also { createdTagIds += it }
                    }
                    dao.clearAnimeTagsForAnime(old.id)
                    if (nextIds.isNotEmpty()) {
                        dao.insertAnimeTags(nextIds.map { AnimeTagEntity(animeId = old.id, tagId = it) })
                    }
                    UndoEntry(
                        index = index,
                        kind = "anime_tags",
                        payload = JSONObject()
                            .put("animeId", old.id)
                            .put("beforeTagIds", JSONArray(beforeTagIds))
                            .put("createdTagIds", JSONArray(createdTagIds)),
                    )
                }
                WorkKind.GAME -> {
                    val old = gameDao.get(action.ref.id) ?: error("游戏 #${action.ref.id} 已不存在")
                    require(old.deletedAt == null && old.title == action.expectedTitle) { "「${action.expectedTitle}」状态已变化" }
                    val before = old.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                    val next = computeNextTags(before, action.addTags, action.removeTags, action.replaceTags).joinToString("，")
                    val nowIso = Instant.now().toString()
                    gameDao.update(old.copy(tags = next, updatedAt = nowIso))
                    UndoEntry(
                        index = index,
                        kind = "game_tags",
                        payload = JSONObject().put("id", old.id).put("beforeTags", old.tags).put("afterUpdatedAt", nowIso),
                    )
                }
                WorkKind.AUDIO -> {
                    val old = audioDao.get(action.ref.id) ?: error("音声 #${action.ref.id} 已不存在")
                    require(old.deletedAt == null && old.title == action.expectedTitle) { "「${action.expectedTitle}」状态已变化" }
                    val before = old.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                    val next = computeNextTags(before, action.addTags, action.removeTags, action.replaceTags).joinToString("，")
                    val nowIso = Instant.now().toString()
                    audioDao.update(old.copy(tags = next, updatedAt = nowIso))
                    UndoEntry(
                        index = index,
                        kind = "audio_tags",
                        payload = JSONObject().put("id", old.id).put("beforeTags", old.tags).put("afterUpdatedAt", nowIso),
                    )
                }
            }

            is ProposalAction.DeleteOrphanTags -> {
                val restored = JSONArray()
                for (tid in action.tagIds) {
                    val tag = dao.getTag(tid) ?: continue
                    val refs = dao.getAnimeIdsForTag(tid)
                    require(refs.isEmpty()) { "标签「${tag.name}」当前仍有 ${refs.size} 部关联作品，不能当作孤儿标签删除" }
                    restored.put(
                        JSONObject()
                            .put("id", tag.id)
                            .put("name", tag.name)
                            .put("color", tag.color ?: JSONObject.NULL)
                            .put("blocked", tag.blocked)
                            .put("sortOrder", tag.sortOrder ?: JSONObject.NULL),
                    )
                    dao.deleteTag(tid)
                }
                UndoEntry(index = index, kind = "delete_orphan_tags", payload = JSONObject().put("tags", restored))
            }

            is ProposalAction.AssignSeries -> {
                when (action.targetRef.kind) {
                    WorkKind.ANIME, WorkKind.BOOK -> {
                        val old = dao.getAnime(action.targetRef.id) ?: error("作品 #${action.targetRef.id} 已不存在")
                        require(old.deletedAt == null && old.title == action.expectedTitle) { "「${action.expectedTitle}」状态已变化" }
                        require(old.seriesId == action.expectedSeriesId) { "「${old.title}」的所属系列在预览后已被修改" }
                        val existing = action.seriesId?.let { dao.getSeries(it) } ?: dao.getSeriesByName(action.seriesName.trim())
                        var createdSeriesId: Long? = null
                        val targetSeriesId = existing?.id ?: run {
                            require(action.createIfMissing) { "系列「${action.seriesName}」不存在" }
                            dao.insertSeriesItem(
                                SeriesEntity(name = action.seriesName.trim(), createdAt = Instant.now().toString()),
                            ).also { createdSeriesId = it }
                        }
                        dao.updateAnime(
                            old.copy(
                                seriesId = targetSeriesId,
                                seriesRole = action.seriesRole ?: old.seriesRole,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        UndoEntry(
                            index = index,
                            kind = "assign_anime_series",
                            payload = JSONObject()
                                .put("animeId", old.id)
                                .put("beforeSeriesId", old.seriesId ?: JSONObject.NULL)
                                .put("beforeSeriesRole", old.seriesRole ?: JSONObject.NULL)
                                .put("createdSeriesId", createdSeriesId ?: JSONObject.NULL),
                        )
                    }
                    WorkKind.GAME, WorkKind.AUDIO -> {
                        val msKind = if (action.targetRef.kind == WorkKind.GAME) MediaSeriesKind.GAME else MediaSeriesKind.AUDIO
                        val workSyncId = if (msKind == MediaSeriesKind.GAME) {
                            gameDao.get(action.targetRef.id)?.takeIf { it.deletedAt == null && it.title == action.expectedTitle }?.syncId
                        } else {
                            audioDao.get(action.targetRef.id)?.takeIf { it.deletedAt == null && it.title == action.expectedTitle }?.syncId
                        } ?: error("作品 #${action.targetRef.id} 不存在或名称已变更")

                        val msDao = mainDatabase.mediaSeriesDao()
                        val existing = action.seriesId?.let { msDao.get(it) }
                            ?: msDao.series(msKind.name).firstOrNull { it.name == action.seriesName.trim() }
                        var createdSeriesId: Long? = null
                        val targetSeriesId = existing?.id ?: run {
                            require(action.createIfMissing) { "系列「${action.seriesName}」不存在" }
                            msDao.insert(MediaSeriesEntity(kind = msKind.name, name = action.seriesName.trim()))
                                .also { createdSeriesId = it }
                        }
                        val oldMember = msDao.members(msKind.name).firstOrNull { it.workSyncId == workSyncId }
                        val nowIso = Instant.now().toString()
                        msDao.put(
                            MediaSeriesMember(
                                id = oldMember?.id ?: 0L,
                                kind = msKind.name,
                                workSyncId = workSyncId,
                                seriesId = targetSeriesId,
                                sortOrder = oldMember?.sortOrder ?: 0,
                                updatedAt = nowIso,
                            ),
                        )
                        UndoEntry(
                            index = index,
                            kind = "assign_media_series",
                            payload = JSONObject()
                                .put("kind", msKind.name)
                                .put("workSyncId", workSyncId)
                                .put("beforeMemberId", oldMember?.id ?: 0L)
                                .put("beforeSeriesId", oldMember?.seriesId ?: JSONObject.NULL)
                                .put("beforeSortOrder", oldMember?.sortOrder ?: 0)
                                .put("createdSeriesId", createdSeriesId ?: JSONObject.NULL),
                        )
                    }
                }
            }

            is ProposalAction.DeleteEmptySeries -> {
                if (action.seriesKind == "game" || action.seriesKind == "audio") {
                    val msKind = if (action.seriesKind == "game") MediaSeriesKind.GAME else MediaSeriesKind.AUDIO
                    val msDao = mainDatabase.mediaSeriesDao()
                    val series = msDao.get(action.seriesId) ?: error("系列 #${action.seriesId} 已不存在")
                    require(series.deletedAt == null) { "系列「${series.name}」已被删除" }
                    require(series.name == action.expectedName) { "系列名称已变更为「${series.name}」" }
                    val members = msDao.members(msKind.name).count { it.seriesId == series.id }
                    require(members == 0) { "系列「${series.name}」当前仍有 $members 部作品，已拒绝删除" }
                    val nowIso = Instant.now().toString()
                    msDao.update(series.copy(deletedAt = nowIso, updatedAt = nowIso))
                    UndoEntry(
                        index = index,
                        kind = "delete_empty_media_series",
                        payload = JSONObject().put("id", series.id),
                    )
                } else {
                    val series = dao.getSeries(action.seriesId) ?: error("系列 #${action.seriesId} 已不存在")
                    require(series.name == action.expectedName) { "系列名称已变更为「${series.name}」" }
                    val members = dao.getActiveAnimes().count { it.seriesId == series.id }
                    require(members == 0) { "系列「${series.name}」当前仍有 $members 部作品，已拒绝删除" }
                    dao.deleteSeries(series.id)
                    UndoEntry(
                        index = index,
                        kind = "delete_empty_series",
                        payload = JSONObject()
                            .put("id", series.id)
                            .put("name", series.name)
                            .put("description", series.description ?: JSONObject.NULL)
                            .put("customCoverUrl", series.customCoverUrl ?: JSONObject.NULL)
                            .put("createdAt", series.createdAt ?: JSONObject.NULL),
                    )
                }
            }

            is ProposalAction.UpsertCharacter,
            is ProposalAction.LinkCharacterWork,
            is ProposalAction.UnlinkCharacterWork,
            is ProposalAction.UpsertCharacterRelation,
            is ProposalAction.DeleteCharacterRelation,
            is ProposalAction.DeleteCharacter,
            is ProposalAction.SetCharacterTags ->
                CharacterProposalExecutorHelper.executeInTx(index, action, dao)
                    ?: error("未能执行角色提案操作")

            is ProposalAction.MergeDuplicateAnimes,
            is ProposalAction.PurgeTrashedPlaceholders ->
                MergeProposalExecutorHelper.executeInTx(index, action, mainDatabase)
                    ?: error("未能执行合并提案操作")
        }
    }

    private suspend fun revertEntryInTx(entry: UndoEntry) {
        val dao = mainDatabase.libraryDao()
        val gameDao = mainDatabase.gameDao()
        val audioDao = mainDatabase.audioWorkDao()
        val p = entry.payload

        when (entry.kind) {
            "anime_update" -> {
                val cur = dao.getAnime(p.getLong("id")) ?: error("原作品已被删除")
                val expectedAfter = p.getLong("afterUpdatedAt")
                require((cur.updatedAt ?: 0L) == expectedAfter) { "「${cur.title}」之后又被修改过，请手动调整" }
                dao.updateAnime(
                    cur.copy(
                        title = if (p.has("beforeTitle")) p.getString("beforeTitle") else cur.title,
                        originalTitle = if (p.has("beforeOriginalTitle")) p.optString("beforeOriginalTitle").takeIf { !p.isNull("beforeOriginalTitle") } else cur.originalTitle,
                        status = p.getString("beforeStatus"),
                        watchedEpisodes = p.getInt("beforeWatched"),
                        totalEpisodes = p.getInt("beforeTotal"),
                        bookReadVolumes = if (p.has("beforeBookVolumes")) (if (p.isNull("beforeBookVolumes")) null else p.getInt("beforeBookVolumes")) else cur.bookReadVolumes,
                        bookReadChapters = if (p.has("beforeBookChapters")) (if (p.isNull("beforeBookChapters")) null else p.getInt("beforeBookChapters")) else cur.bookReadChapters,
                        rating = if (p.isNull("beforeRating")) null else p.getInt("beforeRating"),
                        review = p.optString("beforeReview").takeIf { !p.isNull("beforeReview") },
                        memo = p.optString("beforeMemo").takeIf { !p.isNull("beforeMemo") },
                        airDate = p.optString("beforeAirDate").takeIf { !p.isNull("beforeAirDate") },
                        coverUrl = if (p.has("beforeCoverUrl")) {
                            p.optString("beforeCoverUrl").takeIf { !p.isNull("beforeCoverUrl") }
                        } else {
                            cur.coverUrl
                        },
                        studio = if (p.has("beforeStudio")) p.optString("beforeStudio").takeIf { !p.isNull("beforeStudio") } else cur.studio,
                        synopsis = if (p.has("beforeSynopsis")) p.optString("beforeSynopsis").takeIf { !p.isNull("beforeSynopsis") } else cur.synopsis,
                        mediaFormat = if (p.has("beforeMediaFormat")) p.optString("beforeMediaFormat").takeIf { !p.isNull("beforeMediaFormat") } else cur.mediaFormat,
                        voiceActors = if (p.has("beforeVoiceActors")) p.optString("beforeVoiceActors").takeIf { !p.isNull("beforeVoiceActors") } else cur.voiceActors,
                        watchStartDate = if (p.has("beforeStartDate")) p.optString("beforeStartDate").takeIf { !p.isNull("beforeStartDate") } else cur.watchStartDate,
                        watchFinishDate = if (p.has("beforeFinishDate")) p.optString("beforeFinishDate").takeIf { !p.isNull("beforeFinishDate") } else cur.watchFinishDate,
                        externalSource = p.optString("beforeExtSource").takeIf { !p.isNull("beforeExtSource") },
                        externalId = p.optString("beforeExtId").takeIf { !p.isNull("beforeExtId") },
                        updatedAt = if (p.isNull("beforeUpdatedAt")) null else p.getLong("beforeUpdatedAt"),
                    ),
                )
            }
            "game_update" -> {
                val cur = gameDao.get(p.getLong("id")) ?: error("原游戏已被删除")
                require(cur.updatedAt == p.getString("afterUpdatedAt")) { "「${cur.title}」之后又被修改过" }
                gameDao.update(
                    cur.copy(
                        title = if (p.has("beforeTitle")) p.getString("beforeTitle") else cur.title,
                        originalTitle = if (p.has("beforeOriginalTitle")) p.optString("beforeOriginalTitle") else cur.originalTitle,
                        status = p.getString("beforeStatus"),
                        playMinutes = p.getLong("beforePlayMinutes"),
                        rating = p.getInt("beforeRating"),
                        review = p.optString("beforeReview"),
                        releaseDate = p.optString("beforeReleaseDate"),
                        developer = if (p.has("beforeDeveloper")) p.optString("beforeDeveloper") else cur.developer,
                        publisher = if (p.has("beforePublisher")) p.optString("beforePublisher") else cur.publisher,
                        platforms = if (p.has("beforePlatforms")) p.optString("beforePlatforms") else cur.platforms,
                        selectedPlatform = if (p.has("beforeSelectedPlatform")) p.optString("beforeSelectedPlatform") else cur.selectedPlatform,
                        genre = if (p.has("beforeGenre")) p.optString("beforeGenre") else cur.genre,
                        synopsis = if (p.has("beforeSynopsis")) p.optString("beforeSynopsis") else cur.synopsis,
                        coverUrl = if (p.has("beforeCoverUrl")) p.optString("beforeCoverUrl") else cur.coverUrl,
                        startedOn = if (p.has("beforeStartedOn")) p.optString("beforeStartedOn") else cur.startedOn,
                        finishedOn = if (p.has("beforeFinishedOn")) p.optString("beforeFinishedOn") else cur.finishedOn,
                        bangumiId = if (p.has("beforeBangumiId")) (if (p.isNull("beforeBangumiId")) null else p.getLong("beforeBangumiId")) else cur.bangumiId,
                        vndbId = if (p.has("beforeVndbId")) p.optString("beforeVndbId").takeIf { !p.isNull("beforeVndbId") } else cur.vndbId,
                        updatedAt = p.getString("beforeUpdatedAt"),
                    ),
                )
            }
            "audio_update" -> {
                val cur = audioDao.get(p.getLong("id")) ?: error("原音声已被删除")
                require(cur.updatedAt == p.getString("afterUpdatedAt")) { "「${cur.title}」之后又被修改过" }
                audioDao.update(
                    cur.copy(
                        title = if (p.has("beforeTitle")) p.getString("beforeTitle") else cur.title,
                        originalTitle = if (p.has("beforeOriginalTitle")) p.optString("beforeOriginalTitle") else cur.originalTitle,
                        status = p.getString("beforeStatus"),
                        category = if (p.has("beforeCategory")) p.optString("beforeCategory") else cur.category,
                        listenedSeconds = p.getLong("beforeListened"),
                        durationSeconds = if (p.has("beforeDuration")) p.getLong("beforeDuration") else cur.durationSeconds,
                        rating = p.getInt("beforeRating"),
                        review = p.optString("beforeReview"),
                        releaseDate = p.optString("beforeReleaseDate"),
                        circle = if (p.has("beforeCircle")) p.optString("beforeCircle") else cur.circle,
                        voiceActors = if (p.has("beforeVoiceActors")) p.optString("beforeVoiceActors") else cur.voiceActors,
                        workCode = if (p.has("beforeWorkCode")) p.optString("beforeWorkCode") else cur.workCode,
                        sourceUrl = if (p.has("beforeSourceUrl")) p.optString("beforeSourceUrl") else cur.sourceUrl,
                        coverUrl = if (p.has("beforeCoverUrl")) p.optString("beforeCoverUrl") else cur.coverUrl,
                        updatedAt = p.getString("beforeUpdatedAt"),
                    ),
                )
            }
            "anime_add" -> {
                val id = p.getLong("id")
                dao.clearAnimeTagsForAnime(id)
                dao.deleteAnime(id)
                val createdTags = p.optJSONArray("createdTagIds")
                if (createdTags != null) {
                    for (i in 0 until createdTags.length()) {
                        val tid = createdTags.getLong(i)
                        if (dao.getAnimeIdsForTag(tid).isEmpty()) dao.deleteTag(tid)
                    }
                }
            }
            "game_add" -> {
                gameDao.get(p.getLong("id"))?.let {
                    gameDao.update(it.copy(deletedAt = Instant.now().toString()))
                }
            }
            "audio_add" -> {
                audioDao.get(p.getLong("id"))?.let {
                    audioDao.update(it.copy(deletedAt = Instant.now().toString()))
                }
            }
            "anime_tags" -> {
                val animeId = p.getLong("animeId")
                dao.clearAnimeTagsForAnime(animeId)
                val beforeIds = p.getJSONArray("beforeTagIds")
                val links = (0 until beforeIds.length()).map {
                    AnimeTagEntity(animeId = animeId, tagId = beforeIds.getLong(it))
                }
                if (links.isNotEmpty()) dao.insertAnimeTags(links)
                val createdTags = p.optJSONArray("createdTagIds")
                if (createdTags != null) {
                    for (i in 0 until createdTags.length()) {
                        val tid = createdTags.getLong(i)
                        if (dao.getAnimeIdsForTag(tid).isEmpty()) dao.deleteTag(tid)
                    }
                }
            }
            "game_tags" -> {
                val cur = gameDao.get(p.getLong("id")) ?: error("原游戏已不存在")
                require(cur.updatedAt == p.getString("afterUpdatedAt")) { "「${cur.title}」之后又被修改过" }
                gameDao.update(cur.copy(tags = p.getString("beforeTags"), updatedAt = Instant.now().toString()))
            }
            "audio_tags" -> {
                val cur = audioDao.get(p.getLong("id")) ?: error("原音声已不存在")
                require(cur.updatedAt == p.getString("afterUpdatedAt")) { "「${cur.title}」之后又被修改过" }
                audioDao.update(cur.copy(tags = p.getString("beforeTags"), updatedAt = Instant.now().toString()))
            }
            "delete_orphan_tags" -> {
                val arr = p.getJSONArray("tags")
                val items = (0 until arr.length()).map { i ->
                    val t = arr.getJSONObject(i)
                    TagEntity(
                        id = t.getLong("id"),
                        name = t.getString("name"),
                        color = if (t.isNull("color")) null else t.getLong("color"),
                        blocked = t.optBoolean("blocked", false),
                        sortOrder = if (t.isNull("sortOrder")) null else t.getInt("sortOrder"),
                    )
                }
                if (items.isNotEmpty()) dao.insertTags(items)
            }
            "assign_anime_series" -> {
                val anime = dao.getAnime(p.getLong("animeId")) ?: error("原作品已不存在")
                dao.updateAnime(
                    anime.copy(
                        seriesId = if (p.isNull("beforeSeriesId")) null else p.getLong("beforeSeriesId"),
                        seriesRole = p.optString("beforeSeriesRole").takeIf { !p.isNull("beforeSeriesRole") },
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                if (!p.isNull("createdSeriesId")) {
                    val sid = p.getLong("createdSeriesId")
                    if (dao.getActiveAnimes().none { it.seriesId == sid }) dao.deleteSeries(sid)
                }
            }
            "assign_media_series" -> {
                val msDao = mainDatabase.mediaSeriesDao()
                val kind = p.getString("kind")
                val workSyncId = p.getString("workSyncId")
                val cur = msDao.members(kind).firstOrNull { it.workSyncId == workSyncId }
                if (cur != null) {
                    msDao.put(
                        cur.copy(
                            seriesId = if (p.isNull("beforeSeriesId")) null else p.getLong("beforeSeriesId"),
                            sortOrder = p.optInt("beforeSortOrder", 0),
                            updatedAt = Instant.now().toString(),
                        ),
                    )
                }
                if (!p.isNull("createdSeriesId")) {
                    val sid = p.getLong("createdSeriesId")
                    msDao.get(sid)?.let { msDao.update(it.copy(deletedAt = Instant.now().toString())) }
                }
            }
            "delete_empty_series" -> {
                dao.insertSeries(
                    listOf(
                        SeriesEntity(
                            id = p.getLong("id"),
                            name = p.getString("name"),
                            description = p.optString("description").takeIf { !p.isNull("description") },
                            customCoverUrl = p.optString("customCoverUrl").takeIf { !p.isNull("customCoverUrl") },
                            createdAt = p.optString("createdAt").takeIf { !p.isNull("createdAt") },
                        ),
                    ),
                )
            }
            "delete_empty_media_series" -> {
                val msDao = mainDatabase.mediaSeriesDao()
                msDao.get(p.getLong("id"))?.let {
                    msDao.update(it.copy(deletedAt = null, updatedAt = Instant.now().toString()))
                }
            }
            else -> {
                val handledChar = CharacterProposalExecutorHelper.revertInTx(entry, dao)
                if (!handledChar) {
                    val handledMerge = MergeProposalExecutorHelper.revertInTx(entry, mainDatabase)
                    if (!handledMerge) error("不支持的撤销记录类型：${entry.kind}")
                }
            }
        }
    }

    private fun computeNextTags(
        before: List<String>,
        addTags: List<String>,
        removeTags: List<String>,
        replaceTags: List<String>?,
    ): List<String> {
        if (replaceTags != null) return replaceTags.map(String::trim).filter(String::isNotEmpty).distinct()
        val removeSet = removeTags.map { it.trim().lowercase() }.toSet()
        val kept = before.filter { it.trim().lowercase() !in removeSet }
        return (kept + addTags.map(String::trim).filter(String::isNotEmpty)).distinct()
    }
}
