package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.WorkPatch
import com.animeow.app.data.agent.model.WorkRef
import com.animeow.app.data.local.normalizeSubjectType
import org.json.JSONArray
import org.json.JSONObject

internal class QuickRecordProgressTool : AgentTool {
    override val name = "quick_record_progress"
    override val statusHint = "正在处理单作进度记录…"
    override val description = """
仅用于单部作品的轻量进度更新（已看集数 / 游玩分钟 / 已听秒数，及可选状态切换）。
若用户在设置中开启了「单作快捷记进度」，将直接生效并附带可撤销卡片；否则（及重新生成回复时）会自动转为待确认提案卡片，等待用户点击确认。
禁止用本工具修改评分、短评、备注、标题或批量多部作品。
    """.trimIndent()

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("anime", "book", "game", "audio"))))
                .put("work_id", JSONObject().put("type", "integer"))
                .put("watched_episodes", JSONObject().put("type", "integer"))
                .put("book_read_volumes", JSONObject().put("type", "integer").put("description", "可选：书籍已读卷数"))
                .put("book_read_chapters", JSONObject().put("type", "integer").put("description", "可选：书籍已读话数"))
                .put("play_minutes", JSONObject().put("type", "integer"))
                .put("listened_seconds", JSONObject().put("type", "integer"))
                .put("status", JSONObject().put("type", "string").put("description", "可选：同步切换状态，如 在看 / 看完 / 在玩 / 已玩 / 在听 / 听完")),
        )
        .put("required", JSONArray(listOf("kind", "work_id")))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val kind = WorkKind.fromWire(args.optString("kind"))
            ?: return ToolExecutionResult.validationError("请提供有效载体 kind（anime/book/game/audio）")
        val workId = args.optLong("work_id", -1L)
        if (workId <= 0) return ToolExecutionResult.validationError("请提供有效 work_id")

        val watched = if (args.has("watched_episodes") && !args.isNull("watched_episodes")) args.optInt("watched_episodes") else null
        val bookVols = if (args.has("book_read_volumes") && !args.isNull("book_read_volumes")) args.optInt("book_read_volumes") else null
        val bookChaps = if (args.has("book_read_chapters") && !args.isNull("book_read_chapters")) args.optInt("book_read_chapters") else null
        val playMin = if (args.has("play_minutes") && !args.isNull("play_minutes")) args.optLong("play_minutes") else null
        val listened = if (args.has("listened_seconds") && !args.isNull("listened_seconds")) args.optLong("listened_seconds") else null
        val rawStatus = args.optString("status").trim().takeIf { args.has("status") && !args.isNull("status") && it.isNotEmpty() }
        val status = rawStatus?.let { normalizeWorkStatusForKind(kind, it) }

        val patch = WorkPatch(
            status = status,
            watchedEpisodes = watched,
            bookReadVolumes = bookVols,
            bookReadChapters = bookChaps,
            playMinutes = playMin,
            listenedSeconds = listened,
        )
        if (patch.isEmpty()) {
            return ToolExecutionResult.validationError("请至少提供一个进度字段或状态字段")
        }

        val item = buildProposalItem(kind, workId, patch, ctx)
            ?: return ToolExecutionResult.validationError("找不到指定${kind.displayLabel} #$workId 或该作品在回收站中")
        val title = "快捷记进度 · ${item.displayTitle}"

        // Guard 1 & 2: Disabled setting or regenerate turn -> degrade to PENDING proposal
        if (!ctx.quickProgressDirectWrite || ctx.isRegenerate) {
            val pid = saveAgentProposal(ctx, ProposalCategory.UPDATE_WORKS, title, listOf(item))
            val reason = if (ctx.isRegenerate) {
                "重新生成回复已自动拦截直写，已生成待确认卡片以防重复记集。"
            } else {
                "单作快捷记进度开关未开启，已生成待确认卡片，请等待用户点击确认。"
            }
            return ToolExecutionResult.ok(
                JSONObject()
                    .put("appliedDirectly", false)
                    .put("proposalId", pid)
                    .put("status", ProposalStatus.PENDING.wireValue)
                    .put("note", reason),
            )
        }

        // Guard 3: Prevent duplicate direct write within the same run / user message turn
        val existingRunQuick = ctx.agentDao.getProposals(ctx.sessionId).any {
            it.runId == ctx.runId && it.category == ProposalCategory.QUICK_PROGRESS.wireValue
        }
        if (existingRunQuick) {
            val pid = saveAgentProposal(ctx, ProposalCategory.UPDATE_WORKS, title, listOf(item))
            return ToolExecutionResult.ok(
                JSONObject()
                    .put("appliedDirectly", false)
                    .put("proposalId", pid)
                    .put("status", ProposalStatus.PENDING.wireValue)
                    .put("note", "本轮已执行过一次快捷记进度，其余修改已转为待确认卡片。"),
            )
        }

        val executor = ProposalExecutor(ctx.mainDatabase, ctx.agentDao)
        val outcome = executor.applyDirectQuickProgress(ctx.sessionId, ctx.runId, title, item)
        if (!outcome.success || outcome.proposalId == null) {
            return ToolExecutionResult.executionFailure(outcome.message)
        }
        ctx.onProposalCreated(outcome.proposalId)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("appliedDirectly", true)
                .put("proposalId", outcome.proposalId)
                .put("status", ProposalStatus.APPLIED.wireValue)
                .put("diff", item.diffSummary)
                .put("note", "已直接更新该作品进度，并生成支持一键撤销的回执卡片。"),
        )
    }

    private suspend fun buildProposalItem(
        kind: WorkKind,
        workId: Long,
        patch: WorkPatch,
        ctx: ToolExecutionContext,
    ): ProposalItem? {
        return when (kind) {
            WorkKind.ANIME, WorkKind.BOOK -> {
                val anime = ctx.mainDatabase.libraryDao().getAnime(workId)?.takeIf { it.deletedAt == null } ?: return null
                val actualKind = if (normalizeSubjectType(anime.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                if (actualKind != kind) return null
                val diffs = buildList {
                    patch.watchedEpisodes?.let {
                        val totalLabel = if (anime.totalEpisodes <= 0) "未知" else "${anime.totalEpisodes}"
                        add("进度：${anime.watchedEpisodes}/$totalLabel -> $it/$totalLabel")
                    }
                    patch.bookReadVolumes?.let { add("已读卷数：${anime.bookReadVolumes ?: 0} -> $it") }
                    patch.bookReadChapters?.let { add("已读话数：${anime.bookReadChapters ?: 0} -> $it") }
                    patch.status?.let { add("状态：${anime.status} -> $it") }
                }
                ProposalItem(
                    index = 0,
                    displayTitle = "${actualKind.displayLabel} · ${anime.title}",
                    diffSummary = diffs.joinToString("；").ifEmpty { "更新进度" },
                    action = ProposalAction.UpdateWork(
                        ref = WorkRef(actualKind, anime.id),
                        expectedTitle = anime.title,
                        expectedStatus = anime.status,
                        expectedUpdatedMarker = (anime.updatedAt ?: 0L).toString(),
                        patch = patch,
                    ),
                )
            }
            WorkKind.GAME -> {
                val game = ctx.mainDatabase.gameDao().get(workId)?.takeIf { it.deletedAt == null } ?: return null
                val diffs = buildList {
                    patch.playMinutes?.let { add("时长：${game.playMinutes}分 -> ${it}分") }
                    patch.status?.let { add("状态：${game.status} -> $it") }
                }
                ProposalItem(
                    index = 0,
                    displayTitle = "游戏 · ${game.title}",
                    diffSummary = diffs.joinToString("；").ifEmpty { "更新进度" },
                    action = ProposalAction.UpdateWork(
                        ref = WorkRef(WorkKind.GAME, game.id),
                        expectedTitle = game.title,
                        expectedStatus = game.status,
                        expectedUpdatedMarker = game.updatedAt,
                        patch = patch,
                    ),
                )
            }
            WorkKind.AUDIO -> {
                val audio = ctx.mainDatabase.audioWorkDao().get(workId)?.takeIf { it.deletedAt == null } ?: return null
                val diffs = buildList {
                    patch.listenedSeconds?.let { add("已听：${audio.listenedSeconds}秒 -> ${it}秒") }
                    patch.status?.let { add("状态：${audio.status} -> $it") }
                }
                ProposalItem(
                    index = 0,
                    displayTitle = "音声 · ${audio.title}",
                    diffSummary = diffs.joinToString("；").ifEmpty { "更新进度" },
                    action = ProposalAction.UpdateWork(
                        ref = WorkRef(WorkKind.AUDIO, audio.id),
                        expectedTitle = audio.title,
                        expectedStatus = audio.status,
                        expectedUpdatedMarker = audio.updatedAt,
                        patch = patch,
                    ),
                )
            }
        }
    }
}
