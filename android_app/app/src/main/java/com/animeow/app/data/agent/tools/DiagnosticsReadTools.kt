package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.local.normalizeSubjectType
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

internal class ReadLibraryPageTool : AgentTool {
    override val name = "read_library_page"
    override val statusHint = "正在翻阅完整查询清单…"
    override val isParallelSafeReadOnly = true
    override val description = "按 query_library(complete=true) 返回的 snapshot_id 分页读取完整藏品清单。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("snapshot_id", JSONObject().put("type", "string").put("description", "清单快照 ID（qsnap_...）"))
                .put("offset", JSONObject().put("type", "integer").put("description", "起始偏移量，默认 0"))
                .put("limit", JSONObject().put("type", "integer").put("description", "每页条数，1..50，默认 25")),
        )
        .put("required", JSONArray().put("snapshot_id"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val id = args.optString("snapshot_id").trim()
        if (id.isEmpty()) return ToolExecutionResult.validationError("请提供 snapshot_id")
        val snap = ctx.agentDao.getQuerySnapshot(id)
            ?: return ToolExecutionResult.validationError("未找到清单快照：$id", code = "SNAPSHOT_NOT_FOUND")
        val all = runCatching { JSONArray(snap.itemsJson) }.getOrNull() ?: JSONArray()
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val limit = args.optInt("limit", 25).coerceIn(1, 50)
        val page = JSONArray()
        val end = (offset + limit).coerceAtMost(all.length())
        for (i in offset until end) {
            page.put(all.get(i))
        }
        return ToolExecutionResult.ok(
            JSONObject()
                .put("snapshotId", snap.id)
                .put("filterSummary", snap.filterSummary)
                .put("totalMatched", snap.totalMatched)
                .put("offset", offset)
                .put("returnedCount", page.length())
                .put("hasMore", end < all.length())
                .put("items", page),
        )
    }
}

internal class RunLibraryDiagnosticsTool : AgentTool {
    override val name = "run_library_diagnostics"
    override val statusHint = "正在扫描藏品库待整理项…"
    override val isParallelSafeReadOnly = true
    override val description = "扫描藏品库全载体（动画、书籍、游戏、音声）待整理的数据健康度问题（重复标题、空系列、0 使用孤儿标签、缺评分、缺封面、未知总集数、未绑外部来源）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject())

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val dao = ctx.mainDatabase.libraryDao()
        val animes = dao.getActiveAnimes()
        val games = ctx.mainDatabase.gameDao().all()
        val audios = ctx.mainDatabase.audioWorkDao().observe().first()
        val allTags = dao.getTags()
        val animeTagLinks = dao.getAnimeTags()
        val seriesList = ctx.libraryRepository.observeSeries().first()
        val msDao = ctx.mainDatabase.mediaSeriesDao()
        val gameSeries = msDao.series("GAME")
        val audioSeries = msDao.series("AUDIO")
        val gameMembers = msDao.members("GAME").mapNotNull { it.seriesId }.toSet()
        val audioMembers = msDao.members("AUDIO").mapNotNull { it.seriesId }.toSet()

        val usedTagIds = animeTagLinks.map { it.tagId }.toSet()
        val orphanTags = allTags.filter { it.id !in usedTagIds }

        val usedSeriesIds = animes.mapNotNull { it.seriesId }.toSet()
        val emptySeries = seriesList.filter { it.id !in usedSeriesIds }
        val emptyMediaSeriesCount = gameSeries.count { it.id !in gameMembers } + audioSeries.count { it.id !in audioMembers }

        val dupGroups = animes.groupBy { normalizeTitleKey(it.title) }
            .filter { it.key.isNotEmpty() && it.value.size > 1 }
            .entries.take(15)
            .map { (_, group) ->
                JSONObject()
                    .put("titleSample", group.first().title)
                    .put("count", group.size)
                    .put("items", JSONArray(group.map { a ->
                        JSONObject()
                            .put("kind", if (normalizeSubjectType(a.subjectType) == "book") "book" else "anime")
                            .put("id", a.id)
                            .put("title", a.title)
                    }))
            }
        val gameDupCount = games.groupBy { normalizeTitleKey(it.title) }.count { it.key.isNotEmpty() && it.value.size > 1 }
        val audioDupCount = audios.groupBy { normalizeTitleKey(it.title) }.count { it.key.isNotEmpty() && it.value.size > 1 }

        return ToolExecutionResult.ok(
            JSONObject()
                .put("totalActiveAnimeAndBook", animes.size)
                .put("totalActiveGames", games.size)
                .put("totalActiveAudios", audios.size)
                .put("orphanTagCount", orphanTags.size)
                .put("orphanTagSamples", JSONArray(orphanTags.take(20).map { JSONObject().put("id", it.id).put("name", it.name) }))
                .put("emptySeriesCount", emptySeries.size)
                .put("emptyMediaSeriesCount", emptyMediaSeriesCount)
                .put("emptySeriesSamples", JSONArray(emptySeries.take(20).map { JSONObject().put("id", it.id).put("name", it.name) }))
                .put("duplicateTitleGroupCount", dupGroups.size)
                .put("gameDuplicateGroupCount", gameDupCount)
                .put("audioDuplicateGroupCount", audioDupCount)
                .put("duplicateTitleSamples", JSONArray(dupGroups))
                .put("missingScoreCount", animes.count { it.rating == null || it.rating <= 0 })
                .put("missingCoverCount", animes.count { it.coverUrl.isNullOrBlank() })
                .put("unknownTotalCount", animes.count { it.totalEpisodes <= 0 })
                .put("missingExternalIdCount", animes.count { it.externalId.isNullOrBlank() })
                .put("gameMissingScoreCount", games.count { it.rating <= 0 })
                .put("gameMissingCoverCount", games.count { it.coverUrl.isBlank() })
                .put("gameMissingExternalIdCount", games.count { it.bangumiId == null && it.vndbId.isNullOrBlank() })
                .put("audioMissingScoreCount", audios.count { it.rating <= 0 })
                .put("audioMissingCoverCount", audios.count { it.coverUrl.isBlank() })
                .put("audioMissingWorkCodeCount", audios.count { it.workCode.isBlank() }),
        )
    }

    private fun normalizeTitleKey(title: String): String =
        title.lowercase().replace(Regex("[\\s·:：\\-_/\\\\~～!！?？\"'“”‘’()（）]"), "")
}

internal class FindExternalIdUsageTool : AgentTool {
    override val name = "find_external_id_usage"
    override val statusHint = "正在反查外部编号占用情况…"
    override val isParallelSafeReadOnly = true
    override val description = "按外部来源（如 bangumi / vndb / dlsite）和外部编号反查当前在库及回收站中的占用条目。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("source", JSONObject().put("type", "string").put("description", "外部来源，如 bangumi / vndb"))
                .put("external_id", JSONObject().put("type", "string").put("description", "外部编号")),
        )
        .put("required", JSONArray().put("source").put("external_id"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val source = args.optString("source").trim().lowercase()
        val extId = args.optString("external_id").trim()
        if (source.isEmpty() || extId.isEmpty()) {
            return ToolExecutionResult.validationError("请提供 source 与 external_id")
        }
        val matches = JSONArray()
        val anime = ctx.mainDatabase.libraryDao().getAnimeByExternalIdIncludingDeleted(source, extId)
        if (anime != null) {
            matches.put(
                JSONObject()
                    .put("workKind", if (normalizeSubjectType(anime.subjectType) == "book") "book" else "anime")
                    .put("id", anime.id)
                    .put("title", anime.title)
                    .put("inTrash", anime.deletedAt != null)
                    .put("deletedAt", anime.deletedAt ?: JSONObject.NULL),
            )
        }
        if (source == "bangumi") {
            extId.toLongOrNull()?.let { bgmId ->
                ctx.mainDatabase.gameDao().byBangumiId(bgmId)?.let { g ->
                    matches.put(
                        JSONObject()
                            .put("workKind", "game")
                            .put("id", g.id)
                            .put("title", g.title)
                            .put("inTrash", g.deletedAt != null),
                    )
                }
            }
        } else if (source == "vndb") {
            ctx.mainDatabase.gameDao().byVndbId(extId)?.let { g ->
                matches.put(
                    JSONObject()
                        .put("workKind", "game")
                        .put("id", g.id)
                        .put("title", g.title)
                        .put("inTrash", g.deletedAt != null),
                )
            }
        } else if (source in setOf("dlsite", "rj", "audio")) {
            val normCode = extId.uppercase()
            ctx.mainDatabase.audioWorkDao().observe().first()
                .filter { it.workCode.equals(normCode, ignoreCase = true) }
                .forEach { au ->
                    matches.put(
                        JSONObject()
                            .put("workKind", "audio")
                            .put("id", au.id)
                            .put("title", au.title)
                            .put("inTrash", au.deletedAt != null),
                    )
                }
        }
        return ToolExecutionResult.ok(
            JSONObject()
                .put("source", source)
                .put("externalId", extId)
                .put("used", matches.length() > 0)
                .put("matches", matches),
        )
    }
}

internal class GetRuntimeStatsTool : AgentTool {
    override val name = "get_runtime_stats"
    override val statusHint = "正在汇总会话运行统计…"
    override val isParallelSafeReadOnly = true
    override val description = "查看当前会话的运行轮次、Token 消耗、提示词缓存命中率与提案统计。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject())

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val runs = ctx.agentDao.getRunLogs(ctx.sessionId)
        val proposals = ctx.agentDao.getProposals(ctx.sessionId)
        val totalPrompt = runs.sumOf { it.promptTokens }
        val totalCached = runs.sumOf { it.cachedPromptTokens }
        val totalCompletion = runs.sumOf { it.completionTokens }
        val hitRate = if (totalPrompt > 0) String.format("%.1f%%", totalCached * 100.0 / totalPrompt) else "0.0%"
        return ToolExecutionResult.ok(
            JSONObject()
                .put("runCount", runs.size)
                .put("totalPromptTokens", totalPrompt)
                .put("totalCachedTokens", totalCached)
                .put("totalCompletionTokens", totalCompletion)
                .put("cacheHitRate", hitRate)
                .put("pendingProposals", proposals.count { ProposalStatus.fromWire(it.status) == ProposalStatus.PENDING })
                .put("revertibleProposals", proposals.count { ProposalStatus.fromWire(it.status).canRevert }),
        )
    }
}
