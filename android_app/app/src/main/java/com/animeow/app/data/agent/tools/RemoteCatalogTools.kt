package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.runtime.extractPrimaryCharacterName
import com.animeow.app.data.audio.audioLookupCode
import com.animeow.app.data.games.GameCatalogService
import com.animeow.app.data.games.catalogSource
import com.animeow.app.data.remote.DiscoveryFeedMode
import com.animeow.app.data.remote.DiscoveryFilters
import com.animeow.app.data.remote.DiscoverySourceFilter
import com.animeow.app.data.remote.MediaCatalogService
import com.animeow.app.data.remote.RemoteAnime
import com.animeow.app.data.remote.collectRemoteFailures
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private fun remoteAnimeToJson(item: RemoteAnime, spoilerShield: Boolean): JSONObject {
    val summary = item.summary.orEmpty().let { text ->
        if (spoilerShield && text.length > 220) text.take(220) + "…（防剧透已精简）" else text
    }
    val resolvedCover = item.coverUrl?.takeIf(String::isNotBlank)
        ?: item.coverUrls.values.firstOrNull(String::isNotBlank)
    return JSONObject()
        .put("source", item.source.displayName)
        .put("sourceId", item.id)
        .put("externalSource", item.importSource)
        .put("externalId", item.importId)
        .put("coverUrl", resolvedCover ?: JSONObject.NULL)
        .put("title", item.title)
        .put("originalTitle", item.originalTitle ?: JSONObject.NULL)
        .put("score", item.score ?: JSONObject.NULL)
        .put("episodes", item.episodes ?: JSONObject.NULL)
        .put("airDate", item.airDate ?: JSONObject.NULL)
        .put("studio", item.studio ?: JSONObject.NULL)
        .put("tags", JSONArray(item.tags.take(8)))
        .put("summary", summary.ifBlank { JSONObject.NULL })
        .put("siteUrl", item.siteUrl ?: JSONObject.NULL)
}

internal class SearchRemoteCatalogTool : AgentTool {
    override val name = "search_remote_catalog"
    override val statusHint = "正在检索在线资料库…"
    override val isParallelSafeReadOnly = true
    override val description = "在追番喵、Bangumi / AniList / VNDB / DLsite 检索作品。可传单个 query 或 keywords 批量检索同一载体。批量响应包含已完成结果和待查关键词，请勿把超时、限流或未查询当作没有匹配。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "搜索关键词（音声也可直接传 RJ 编号或 DLsite 链接）"))
                .put("keywords", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                    .put("minItems", 1).put("maxItems", MAX_BATCH_KEYWORDS).put("description", "同一载体的多个作品名，最多 8 个，与 query 二选一"))
                .put("kind", JSONObject().put("type", "string").put("description", "载体：anime / book / game / audio，默认 anime"))
                .put("limit", JSONObject().put("type", "integer").put("description", "每个词最多返回条数，1..15，单词默认 8，批量默认 4")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val query = (args.opt("query") as? String).orEmpty().trim()
        val kind = WorkKind.fromWire(args.optString("kind", "anime")) ?: WorkKind.ANIME
        if (!args.has("keywords")) {
            if (query.isEmpty()) return ToolExecutionResult.validationError("请提供搜索关键词")
            return search(query, kind, args.optInt("limit", 8).coerceIn(1, 15), ctx)
        }
        if (query.isNotEmpty()) return ToolExecutionResult.validationError("单个关键词与批量关键词请二选一")
        val array = args.optJSONArray("keywords")
            ?: return ToolExecutionResult.validationError("请提供关键词列表")
        if (array.length() > MAX_BATCH_KEYWORDS) {
            return batchLimitExceededError(name, array.length(), MAX_BATCH_KEYWORDS)
        }
        val keywords = (0 until array.length()).map { (array.opt(it) as? String)?.trim().orEmpty() }
        if (keywords.isEmpty() || keywords.any { it.length !in 1..80 }) {
            return ToolExecutionResult.validationError("请提供 1 至 8 个关键词，每个 1 至 80 字")
        }
        val limit = args.optInt("limit", 4).coerceIn(1, 15)
        val budget = (ctx.readBudgetMillis - 250L).coerceIn(0L, 30_000L)
        return searchBatch(keywords.distinct(), kind, budget) { keyword -> search(keyword, kind, limit, ctx) }
    }

    private suspend fun search(query: String, kind: WorkKind, limit: Int, ctx: ToolExecutionContext): ToolExecutionResult {
        return try {
            when (kind) {
                WorkKind.GAME -> {
                    val page = GameCatalogService().search(query, 0)
                    val items = page.items.take(limit).map { g ->
                        val extSource = if (!g.vndbId.isNullOrBlank()) "vndb" else "bangumi"
                        val extId = g.vndbId ?: g.bangumiId?.toString().orEmpty()
                        JSONObject()
                            .put("source", g.catalogSource)
                            .put("externalSource", extSource)
                            .put("externalId", extId)
                            .put("bangumiId", g.bangumiId ?: JSONObject.NULL)
                            .put("vndbId", g.vndbId ?: JSONObject.NULL)
                            .put("title", g.title)
                            .put("originalTitle", g.originalTitle.ifBlank { null } ?: JSONObject.NULL)
                            .put("developer", g.developer.ifBlank { null } ?: JSONObject.NULL)
                            .put("publisher", g.publisher.ifBlank { null } ?: JSONObject.NULL)
                            .put("platforms", g.platforms.ifBlank { null } ?: JSONObject.NULL)
                            .put("releaseDate", g.releaseDate.ifBlank { null } ?: JSONObject.NULL)
                            .put("score", g.score.takeIf { it > 0.0 } ?: JSONObject.NULL)
                            .put("coverUrl", g.coverUrl.ifBlank { null } ?: JSONObject.NULL)
                            .put("synopsis", g.synopsis.ifBlank { null } ?: JSONObject.NULL)
                    }
                    ToolExecutionResult.ok(
                        JSONObject()
                            .put("query", query)
                            .put("kind", "game")
                            .put("returnedCount", items.size)
                            .put("items", JSONArray(items)),
                    )
                }
                WorkKind.AUDIO -> {
                    val mediaService = MediaCatalogService()
                    val code = audioLookupCode(query)
                    val items = if (code != null) {
                        val meta = mediaService.audio(code)
                        listOf(
                            JSONObject()
                                .put("source", "DLsite")
                                .put("externalSource", "dlsite")
                                .put("externalId", meta.workCode)
                                .put("workCode", meta.workCode)
                                .put("title", meta.title)
                                .put("originalTitle", meta.originalTitle.ifBlank { null } ?: JSONObject.NULL)
                                .put("circle", meta.circle.ifBlank { null } ?: JSONObject.NULL)
                                .put("voiceActors", meta.voiceActors.ifBlank { null } ?: JSONObject.NULL)
                                .put("category", meta.category)
                                .put("releaseDate", meta.releaseDate.ifBlank { null } ?: JSONObject.NULL)
                                .put("tags", meta.tags.ifBlank { null } ?: JSONObject.NULL)
                                .put("coverUrl", meta.coverUrl.ifBlank { null } ?: JSONObject.NULL)
                                .put("sourceUrl", meta.sourceUrl.ifBlank { null } ?: JSONObject.NULL),
                        )
                    } else {
                        mediaService.searchAudio(query).take(limit).map { c ->
                            JSONObject()
                                .put("source", "DLsite")
                                .put("externalSource", "dlsite")
                                .put("externalId", c.workCode)
                                .put("workCode", c.workCode)
                                .put("title", c.title)
                                .put("circle", c.circle.ifBlank { null } ?: JSONObject.NULL)
                                .put("coverUrl", c.coverUrl.ifBlank { null } ?: JSONObject.NULL)
                        }
                    }
                    ToolExecutionResult.ok(
                        JSONObject()
                            .put("query", query)
                            .put("kind", "audio")
                            .put("returnedCount", items.size)
                            .put("items", JSONArray(items)),
                    )
                }
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val subjectType = if (kind == WorkKind.BOOK) "book" else "anime"
                    val result = ctx.discoveryRepository.search(
                        query = query,
                        source = DiscoverySourceFilter.ALL,
                        subjectType = subjectType,
                        filters = DiscoveryFilters(),
                        page = 1,
                        feedMode = DiscoveryFeedMode.FEATURED,
                    )
                    val items = result.items.take(limit).map { remoteAnimeToJson(it, ctx.spoilerShieldEnabled) }
                    ToolExecutionResult.ok(
                        JSONObject()
                            .put("query", query)
                            .put("kind", subjectType)
                            .put("returnedCount", items.size)
                            .put("items", JSONArray(items))
                            .put("warnings", JSONArray(result.warnings)),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (collectRemoteFailures(error).any { it.statusCode == 429 }) {
                ToolExecutionResult.validationError("在线查询较多，请稍后再试", "REMOTE_SEARCH_RATE_LIMIT")
            } else ToolExecutionResult.executionFailure("在线检索暂时不可用，请稍后重试", "REMOTE_SEARCH_ERROR")
        }
    }

    companion object {
        const val MAX_BATCH_KEYWORDS = 8

        internal suspend fun searchBatch(
            keywords: List<String>,
            kind: WorkKind,
            budgetMillis: Long = 30_000L,
            search: suspend (String) -> ToolExecutionResult,
        ): ToolExecutionResult {
            val results = JSONArray()
            val stopReason = withTimeoutOrNull(budgetMillis) {
                for (keyword in keywords) {
                    val result = search(keyword)
                    results.put(JSONObject().put("query", keyword).put("result", result.payload))
                    if (result.errorCode == "REMOTE_SEARCH_RATE_LIMIT") return@withTimeoutOrNull "rate_limit"
                }
                "completed"
            } ?: "time_budget"
            return ToolExecutionResult.ok(
                JSONObject()
                    .put("kind", kind.wireKey)
                    .put("results", results)
                    .put("pendingKeywords", JSONArray(keywords.drop(results.length())))
                    .put("stopReason", stopReason),
            )
        }
    }
}

internal class GetDiscoveryFeedTool : AgentTool {
    override val name = "get_discovery_feed"
    override val statusHint = "正在查看追番喵发现榜单…"
    override val isParallelSafeReadOnly = true
    override val description = "读取追番喵发现页的推荐、当季新番或高分排行榜（支持按标签过滤）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("feed", JSONObject().put("type", "string").put("description", "榜单类型：seasonal / ranking / featured，默认 seasonal"))
                .put("kind", JSONObject().put("type", "string").put("description", "载体：anime 或 book，默认 anime"))
                .put("tag", JSONObject().put("type", "string").put("description", "可选题材标签"))
                .put("limit", JSONObject().put("type", "integer").put("description", "最多返回条数，1..15，默认 10")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val feed = args.optString("feed", "seasonal").trim().lowercase()
        val kind = WorkKind.fromWire(args.optString("kind", "anime")) ?: WorkKind.ANIME
        val subjectType = if (kind == WorkKind.BOOK) "book" else "anime"
        val tag = args.optString("tag").trim().takeIf(String::isNotEmpty)
        val limit = args.optInt("limit", 10).coerceIn(1, 15)
        val filters = DiscoveryFilters(tag = tag)

        return try {
            val result = when (feed) {
                "ranking" -> ctx.discoveryRepository.ranking(DiscoverySourceFilter.ALL, subjectType, filters, page = 1)
                "featured" -> ctx.discoveryRepository.featured(DiscoverySourceFilter.ALL, subjectType, filters, page = 1)
                else -> ctx.discoveryRepository.seasonal(DiscoverySourceFilter.ALL, filters, page = 1)
            }
            val items = result.items.take(limit).map { remoteAnimeToJson(it, ctx.spoilerShieldEnabled) }
            ToolExecutionResult.ok(
                JSONObject()
                    .put("feed", feed)
                    .put("returnedCount", items.size)
                    .put("items", JSONArray(items)),
            )
        } catch (error: Exception) {
            ToolExecutionResult.executionFailure(error.message ?: "发现页暂时不可用", "DISCOVERY_FEED_ERROR")
        }
    }
}

internal class GetBroadcastCalendarTool : AgentTool {
    override val name = "get_broadcast_calendar"
    override val statusHint = "正在查询每日放送表…"
    override val isParallelSafeReadOnly = true
    override val description = "获取今日或指定星期几的当季番剧放送时间表。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("weekday", JSONObject().put("type", "integer").put("description", "星期几（1=周一 .. 7=周日），不填则查今天")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val requestedDay = args.optInt("weekday", today.dayOfWeek.value).coerceIn(1, 7)
        val dayDiff = requestedDay - today.dayOfWeek.value
        val targetDate = today.plusDays(dayDiff.toLong())

        return try {
            val day = ctx.discoveryRepository.dailyBroadcast(targetDate, zone)
            val timeFmt = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
            val entries = day.entries.take(25).map { entry ->
                val resolvedCover = entry.anime.coverUrl?.takeIf(String::isNotBlank)
                    ?: entry.anime.coverUrls.values.firstOrNull(String::isNotBlank)
                JSONObject()
                    .put("title", entry.anime.title)
                    .put("originalTitle", entry.anime.originalTitle ?: JSONObject.NULL)
                    .put("coverUrl", resolvedCover ?: JSONObject.NULL)
                    .put("externalSource", entry.anime.importSource)
                    .put("externalId", entry.anime.importId)
                    .put("episodeLabel", if (entry.episode > 0) "第 ${entry.episode} 集" else JSONObject.NULL)
                    .put("airTime", timeFmt.format(entry.airingAt))
                    .put("score", entry.anime.score ?: JSONObject.NULL)
            }
            ToolExecutionResult.ok(
                JSONObject()
                    .put("date", targetDate.toString())
                    .put("weekday", DayOfWeek.of(requestedDay).value)
                    .put("count", entries.size)
                    .put("entries", JSONArray(entries))
                    .put("warnings", JSONArray(day.warnings)),
            )
        } catch (error: Exception) {
            ToolExecutionResult.executionFailure(error.message ?: "放送表读取失败", "CALENDAR_ERROR")
        }
    }
}

internal class SearchCharacterAvatarsTool : AgentTool {
    override val name = "search_character_avatars"
    override val statusHint = "正在检索角色资料与头像…"
    override val isParallelSafeReadOnly = true
    override val description = "按角色名称或本地作品 ID 检索角色官图头像与资料（支持伺服器缓存、Bangumi 与 AniList 多源兜底）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "角色名称关键词（可不填，若提供 work_id 则拉取该作品的角色列表）"))
                .put("work_id", JSONObject().put("type", "integer").put("description", "可选：本地动画或书籍的内部 ID，传入后优先读取该作关联的 Bangumi/AniList 角色官图"))
                .put("limit", JSONObject().put("type", "integer").put("description", "最多返回条数，1..20，默认 10")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val rawQuery = args.optString("query").trim()
        val cleanQuery = extractPrimaryCharacterName(rawQuery)
        val workId = args.optLong("work_id", -1L).takeIf { it > 0 }
        val limit = args.optInt("limit", 10).coerceIn(1, 20)

        if (cleanQuery.isEmpty() && workId == null) {
            return ToolExecutionResult.validationError("请至少提供 query（角色名）或 work_id（本地作品 ID）")
        }

        return try {
            val collected = linkedMapOf<String, JSONObject>()

            if (workId != null) {
                val anime = ctx.mainDatabase.libraryDao().getAnime(workId)
                    ?: return ToolExecutionResult.validationError("找不到本地作品 #$workId")
                val catalog = ctx.characterRepository.workCharacters(anime)
                val filtered = if (cleanQuery.isNotEmpty()) {
                    catalog.characters.filter { rc ->
                        rc.name.contains(cleanQuery, ignoreCase = true) ||
                            rc.nameCn.orEmpty().contains(cleanQuery, ignoreCase = true) ||
                            rc.displayName.contains(cleanQuery, ignoreCase = true)
                    }.ifEmpty { catalog.characters }
                } else {
                    catalog.characters
                }
                for (rc in filtered) {
                    val img = rc.imageUrl?.takeIf(String::isNotBlank)
                    val key = "${rc.sourceKey}::${rc.id}"
                    collected.putIfAbsent(
                        key,
                        JSONObject()
                            .put("name", rc.name)
                            .put("nameCn", rc.nameCn ?: JSONObject.NULL)
                            .put("displayName", rc.displayName)
                            .put("imageUrl", img ?: JSONObject.NULL)
                            .put("roleName", rc.roleName ?: JSONObject.NULL)
                            .put("externalSource", rc.source.name.lowercase())
                            .put("externalId", rc.id),
                    )
                    if (collected.size >= limit) break
                }
            }

            if (cleanQuery.isNotEmpty() && collected.size < limit) {
                val remoteList = ctx.characterRepository.searchBangumi(cleanQuery)
                for (rc in remoteList) {
                    val key = "${rc.sourceKey}::${rc.id}"
                    collected.putIfAbsent(
                        key,
                        JSONObject()
                            .put("name", rc.name)
                            .put("nameCn", rc.nameCn ?: JSONObject.NULL)
                            .put("displayName", rc.displayName)
                            .put("imageUrl", rc.imageUrl?.takeIf(String::isNotBlank) ?: JSONObject.NULL)
                            .put("roleName", rc.roleName ?: JSONObject.NULL)
                            .put("externalSource", rc.source.name.lowercase())
                            .put("externalId", rc.id),
                    )
                    if (collected.size >= limit) break
                }
            }

            val items = collected.values.toList()
            ToolExecutionResult.ok(
                JSONObject()
                    .put("query", cleanQuery)
                    .put("workId", workId ?: JSONObject.NULL)
                    .put("returnedCount", items.size)
                    .put("items", JSONArray(items)),
            )
        } catch (error: Exception) {
            ToolExecutionResult.executionFailure(error.message ?: "检索角色头像失败", "CHARACTER_SEARCH_ERROR")
        }
    }
}
