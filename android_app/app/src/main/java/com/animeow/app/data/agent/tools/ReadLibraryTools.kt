package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.db.AgentQuerySnapshotEntity
import com.animeow.app.data.agent.runtime.ConversationCompactor
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.resolveEffectiveAnimeProgress
import com.animeow.app.data.audio.AudioWork
import com.animeow.app.data.audio.audioTime
import com.animeow.app.data.games.GameEntity
import com.animeow.app.data.games.gamePlayTime
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.normalizeSubjectType
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

internal fun normalizeStatusAlias(raw: String): String = when (raw.trim()) {
    "已看", "已读", "已玩", "已听", "完成", "已完成" -> "已完成"
    "抛弃" -> "弃坑"
    else -> raw.trim()
}

private fun jsonStringProp(desc: String) = JSONObject().put("type", "string").put("description", desc)
private fun jsonIntProp(desc: String) = JSONObject().put("type", "integer").put("description", desc)
private fun jsonBoolProp(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

internal class GetLibraryOverviewTool : AgentTool {
    override val name = "get_library_overview"
    override val statusHint = "正在汇总你的藏品库概览…"
    override val isParallelSafeReadOnly = true
    override val description = "获取用户藏品库各载体（动画、书籍、游戏、音声）的总量、状态分布、评分统计与待补全数量。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject())

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val animesAll = ctx.libraryRepository.getActiveAnimesSnapshot()
        val animes = animesAll.filter { normalizeSubjectType(it.subjectType) == "anime" }
        val books = animesAll.filter { normalizeSubjectType(it.subjectType) == "book" }
        val games = ctx.mainDatabase.gameDao().all()
        val audios = ctx.mainDatabase.audioWorkDao().observe().first()
        val tags = ctx.libraryRepository.observeTags().first()
        val series = ctx.libraryRepository.observeSeries().first()

        val payload = JSONObject()
            .put(
                "counts",
                JSONObject()
                    .put("动画", animes.size)
                    .put("书籍", books.size)
                    .put("游戏", games.size)
                    .put("音声", audios.size)
                    .put("标签", tags.size)
                    .put("系列", series.size),
            )
            .put("animeStatus", JSONObject(animes.groupingBy { it.status.ifBlank { "未分类" } }.eachCount()))
            .put("bookStatus", JSONObject(books.groupingBy { it.status.ifBlank { "未分类" } }.eachCount()))
            .put("gameStatus", JSONObject(games.groupingBy { it.status.ifBlank { "未分类" } }.eachCount()))
            .put("audioStatus", JSONObject(audios.groupingBy { it.status.ifBlank { "未分类" } }.eachCount()))
            .put("unknownTotalAnimeCount", animes.count { it.totalEpisodes <= 0 })
            .put("unratedAnimeAndBookCount", animesAll.count { it.rating == null || it.rating <= 0 })
        return ToolExecutionResult.ok(payload)
    }
}

internal class QueryLibraryTool : AgentTool {
    override val name = "query_library"
    override val statusHint = "正在检索你的藏品库…"
    override val isParallelSafeReadOnly = true
    override val description = "按载体、状态、关键词（支持 keywords 最多 30 个批量核查）、标签或缺失字段检索藏品库，支持分页。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("kind", jsonStringProp("载体过滤：all / anime / book / game / audio，默认 all"))
                .put("status", jsonStringProp("状态过滤，如 在看 / 看完 / 想看 / 弃坑"))
                .put("keyword", jsonStringProp("单个标题或原名关键词"))
                .put(
                    "keywords",
                    JSONObject()
                        .put("type", "array")
                        .put("items", JSONObject().put("type", "string"))
                        .put("description", "批量核查关键词数组，最多 30 项"),
                )
                .put("tag", jsonStringProp("按标签名过滤"))
                .put("missing_score", jsonBoolProp("只看未评分作品"))
                .put("min_score", JSONObject().put("type", "number").put("description", "最低个人评分（0..10）"))
                .put("max_score", JSONObject().put("type", "number").put("description", "最高个人评分（0..10）"))
                .put("progress_total_unknown", jsonBoolProp("只看总集数/总卷数未知的作品"))
                .put("missing_tags", jsonBoolProp("只看无标签作品"))
                .put("missing_release_date", jsonBoolProp("只看缺少开播/发行日期的作品"))
                .put("missing_cover", jsonBoolProp("只看缺少封面链接的作品"))
                .put("missing_external_id", jsonBoolProp("只看未绑定外部来源编号的作品"))
                .put("complete", jsonBoolProp("为 true 时保存完整匹配清单并返回 snapshot_id（供 read_library_page 或批量提案引用）"))
                .put("limit", jsonIntProp("每页返回条数，1..30，默认 15"))
                .put("offset", jsonIntProp("分页偏移量，默认 0")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val kindRaw = args.optString("kind", "all").trim().lowercase()
        val kindFilter = if (kindRaw.isBlank() || kindRaw == "all") null else {
            WorkKind.fromWire(kindRaw) ?: return ToolExecutionResult.validationError("不支持的载体类型：$kindRaw")
        }
        val statusFilter = args.optString("status").trim().takeIf(String::isNotEmpty)?.let(::normalizeStatusAlias)
        val keyword = args.optString("keyword").trim().lowercase().takeIf(String::isNotEmpty)
        val keywordsArr = args.optJSONArray("keywords")
        if (keywordsArr != null && keywordsArr.length() > 30) {
            return ToolExecutionResult.validationError("keywords 最多一次传入 30 个关键词")
        }
        val keywords = keywordsArr?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).trim().lowercase().takeIf(String::isNotEmpty) }
        }.orEmpty()
        val tagFilter = args.optString("tag").trim().lowercase().takeIf(String::isNotEmpty)
        val missingScore = args.optBoolean("missing_score", false)
        val minScore = if (args.has("min_score") && !args.isNull("min_score")) args.optDouble("min_score") else null
        val maxScore = if (args.has("max_score") && !args.isNull("max_score")) args.optDouble("max_score") else null
        val unknownTotal = args.optBoolean("progress_total_unknown", false)
        val missingTags = args.optBoolean("missing_tags", false)
        val missingRelease = args.optBoolean("missing_release_date", false)
        val missingCover = args.optBoolean("missing_cover", false)
        val missingExternal = args.optBoolean("missing_external_id", false)
        val complete = args.optBoolean("complete", false)
        val limit = args.optInt("limit", 15).coerceIn(1, 30)
        val offset = args.optInt("offset", 0).coerceAtLeast(0)

        val allTags = ctx.libraryRepository.observeTags().first().associate { it.id to it.name }
        val animeTagLinks = ctx.libraryRepository.observeAnimeTags().first().groupBy({ it.animeId }, { allTags[it.tagId] })

        val candidates = mutableListOf<JSONObject>()

        if (kindFilter == null || kindFilter == WorkKind.ANIME || kindFilter == WorkKind.BOOK) {
            val animes = ctx.libraryRepository.getActiveAnimesSnapshot()
            for (a in animes) {
                val subKind = if (normalizeSubjectType(a.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                if (kindFilter != null && subKind != kindFilter) continue
                if (!matchesStatus(a.status, statusFilter)) continue
                if (!matchesKeywords(a.title, a.originalTitle, keyword, keywords)) continue
                val tags = animeTagLinks[a.id].orEmpty().filterNotNull()
                if (tagFilter != null && tags.none { it.lowercase().contains(tagFilter) }) continue
                val score10 = a.rating?.takeIf { it > 0 }?.let { it / 10.0 }
                if (missingScore && score10 != null) continue
                if (minScore != null && (score10 == null || score10 < minScore)) continue
                if (maxScore != null && (score10 == null || score10 > maxScore)) continue
                if (unknownTotal && a.totalEpisodes > 0) continue
                if (missingTags && tags.isNotEmpty()) continue
                if (missingRelease && !a.airDate.isNullOrBlank()) continue
                if (missingCover && !a.coverUrl.isNullOrBlank()) continue
                if (missingExternal && !a.externalId.isNullOrBlank()) continue

                val progress = resolveEffectiveAnimeProgress(a, tags)
                candidates += JSONObject()
                    .put("workKind", subKind.wireKey)
                    .put("workKindLabel", subKind.displayLabel)
                    .put("id", a.id)
                    .put("title", a.title)
                    .put("originalTitle", a.originalTitle ?: JSONObject.NULL)
                    .put("status", a.status)
                    .put("progressDisplay", progress.displayText)
                    .put("progressTotalUnknown", progress.totalUnknown)
                    .put("personalScore", score10 ?: JSONObject.NULL)
                    .put("tags", JSONArray(tags))
            }
        }

        if (kindFilter == null || kindFilter == WorkKind.GAME) {
            val games = ctx.mainDatabase.gameDao().all()
            for (g in games) {
                if (!matchesStatus(g.status, statusFilter)) continue
                if (!matchesKeywords(g.title, g.originalTitle, keyword, keywords)) continue
                val tags = g.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                if (tagFilter != null && tags.none { it.lowercase().contains(tagFilter) }) continue
                val score10 = g.rating.takeIf { it > 0 }?.toDouble()
                if (missingScore && score10 != null) continue
                if (minScore != null && (score10 == null || score10 < minScore)) continue
                if (maxScore != null && (score10 == null || score10 > maxScore)) continue
                if (unknownTotal) continue
                if (missingTags && tags.isNotEmpty()) continue
                if (missingRelease && g.releaseDate.isNotBlank()) continue
                if (missingCover && g.coverUrl.isNotBlank()) continue
                if (missingExternal && (g.bangumiId != null || !g.vndbId.isNullOrBlank())) continue
                candidates += gameSummaryJson(g, tags)
            }
        }

        if (kindFilter == null || kindFilter == WorkKind.AUDIO) {
            val audios = ctx.mainDatabase.audioWorkDao().observe().first()
            for (au in audios) {
                if (!matchesStatus(au.status, statusFilter)) continue
                if (!matchesKeywords(au.title, au.originalTitle, keyword, keywords)) continue
                val tags = au.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                if (tagFilter != null && tags.none { it.lowercase().contains(tagFilter) }) continue
                val score10 = au.rating.takeIf { it > 0 }?.toDouble()
                if (missingScore && score10 != null) continue
                if (minScore != null && (score10 == null || score10 < minScore)) continue
                if (maxScore != null && (score10 == null || score10 > maxScore)) continue
                if (unknownTotal && au.durationSeconds > 0) continue
                if (missingTags && tags.isNotEmpty()) continue
                if (missingRelease && au.releaseDate.isNotBlank()) continue
                if (missingCover && au.coverUrl.isNotBlank()) continue
                if (missingExternal && au.workCode.isNotBlank()) continue
                candidates += audioSummaryJson(au, tags)
            }
        }

        val totalMatched = candidates.size
        val pageItems = candidates.drop(offset).take(limit)
        val result = JSONObject()
            .put("totalMatched", totalMatched)
            .put("returnedCount", pageItems.size)
            .put("offset", offset)
            .put("hasMore", offset + pageItems.size < totalMatched)
            .put("items", JSONArray(pageItems))
        if (complete) {
            val snapId = "qsnap_" + UUID.randomUUID().toString().replace("-", "").take(12)
            ctx.agentDao.insertQuerySnapshot(
                AgentQuerySnapshotEntity(
                    id = snapId,
                    sessionId = ctx.sessionId,
                    filterSummary = args.toString().take(200),
                    totalMatched = totalMatched,
                    itemsJson = JSONArray(candidates).toString(),
                    createdAt = Instant.now().toString(),
                ),
            )
            result.put("snapshotId", snapId)
        }
        return ToolExecutionResult.ok(result)
    }

    private fun matchesStatus(actual: String, filter: String?): Boolean {
        if (filter == null) return true
        val normActual = normalizeStatusAlias(actual)
        return normActual == filter || actual.trim() == filter
    }

    private fun matchesKeywords(title: String, original: String?, single: String?, batch: List<String>): Boolean {
        val hay = "${title.lowercase()} ${original.orEmpty().lowercase()}"
        if (single != null && single !in hay) return false
        if (batch.isNotEmpty() && batch.none { it in hay }) return false
        return true
    }

    private fun gameSummaryJson(g: GameEntity, tags: List<String>) = JSONObject()
        .put("workKind", WorkKind.GAME.wireKey)
        .put("workKindLabel", WorkKind.GAME.displayLabel)
        .put("id", g.id)
        .put("title", g.title)
        .put("originalTitle", g.originalTitle.ifBlank { null } ?: JSONObject.NULL)
        .put("status", g.status)
        .put("progressDisplay", "已玩 ${gamePlayTime(g.playMinutes)}")
        .put("progressTotalUnknown", false)
        .put("personalScore", g.rating.takeIf { it > 0 } ?: JSONObject.NULL)
        .put("tags", JSONArray(tags))

    private fun audioSummaryJson(au: AudioWork, tags: List<String>) = JSONObject()
        .put("workKind", WorkKind.AUDIO.wireKey)
        .put("workKindLabel", WorkKind.AUDIO.displayLabel)
        .put("id", au.id)
        .put("title", au.title)
        .put("originalTitle", au.originalTitle.ifBlank { null } ?: JSONObject.NULL)
        .put("status", au.status)
        .put("progressDisplay", "已听 ${audioTime(au.listenedSeconds)}")
        .put("progressTotalUnknown", au.durationSeconds <= 0)
        .put("personalScore", au.rating.takeIf { it > 0 } ?: JSONObject.NULL)
        .put("tags", JSONArray(tags))
}

internal class GetWorkDetailTool : AgentTool {
    override val name = "get_work_detail"
    override val statusHint = "正在查看作品详情…"
    override val isParallelSafeReadOnly = true
    override val description = "读取指定载体与 ID 的作品详细资料（最多一次 30 部），支持动画、书籍、游戏、音声全部字段，不触发网络封面探测。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("kind", jsonStringProp("载体：anime / book / game / audio"))
                .put("work_id", jsonIntProp("作品编号"))
                .put("include_deleted", jsonBoolProp("是否包含回收站中的条目，默认 false"))
                .put(
                    "items",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("kind", jsonStringProp("载体"))
                                        .put("work_id", jsonIntProp("作品编号")),
                                ),
                        )
                        .put("description", "批量读取多部作品详情，最多 30 部"),
                ),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val includeDeleted = args.optBoolean("include_deleted", false)
        val targets = mutableListOf<Pair<WorkKind, Long>>()
        val itemsArr = args.optJSONArray("items")
        if (itemsArr != null && itemsArr.length() > 0) {
            if (itemsArr.length() > 30) return ToolExecutionResult.validationError("items 最多一次查询 30 部")
            for (i in 0 until itemsArr.length()) {
                val obj = itemsArr.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(obj.optString("kind"))
                    ?: return ToolExecutionResult.validationError("第 ${i + 1} 项载体缺失或无效")
                val id = obj.optLong("work_id", -1L)
                if (id <= 0) return ToolExecutionResult.validationError("第 ${i + 1} 项 work_id 无效")
                targets += kind to id
            }
        } else {
            val kind = WorkKind.fromWire(args.optString("kind"))
                ?: return ToolExecutionResult.validationError("请提供有效的 kind（anime / book / game / audio）")
            val id = args.optLong("work_id", -1L)
            if (id <= 0) return ToolExecutionResult.validationError("请提供有效的 work_id")
            targets += kind to id
        }

        val allTags = ctx.libraryRepository.observeTags().first().associate { it.id to it.name }
        val dao = ctx.mainDatabase.libraryDao()
        val results = JSONArray()
        for ((kind, id) in targets) {
            when (kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val anime = dao.getAnime(id) ?: continue
                    if (!includeDeleted && anime.deletedAt != null) continue
                    val actualKind = if (normalizeSubjectType(anime.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                    val tagNames = dao.getTagIdsForAnime(id).mapNotNull { allTags[it] }
                    val progress = resolveEffectiveAnimeProgress(anime, tagNames)
                    val synopsisText = anime.synopsis.orEmpty().let { s ->
                        if (ctx.spoilerShieldEnabled && s.length > 260) s.take(260) + "…（防剧透已精简）" else s
                    }
                    results.put(
                        JSONObject()
                            .put("workKind", actualKind.wireKey)
                            .put("workKindLabel", actualKind.displayLabel)
                            .put("id", anime.id)
                            .put("title", anime.title)
                            .put("originalTitle", anime.originalTitle ?: JSONObject.NULL)
                            .put("status", anime.status)
                            .put("progressDisplay", progress.displayText)
                            .put("progressTotalUnknown", progress.totalUnknown)
                            .put("effectiveProgress", progress.current)
                            .put("effectiveUnit", progress.unit)
                            .put("watchedEpisodes", anime.watchedEpisodes)
                            .put("totalEpisodes", anime.totalEpisodes)
                            .put("bookReadVolumes", anime.bookReadVolumes ?: JSONObject.NULL)
                            .put("bookReadChapters", anime.bookReadChapters ?: JSONObject.NULL)
                            .put("mediaFormat", anime.mediaFormat ?: JSONObject.NULL)
                            .put("personalScore", anime.rating?.takeIf { it > 0 }?.let { it / 10.0 } ?: JSONObject.NULL)
                            .put("airDate", anime.airDate ?: JSONObject.NULL)
                            .put("watchStartDate", anime.watchStartDate ?: JSONObject.NULL)
                            .put("watchFinishDate", anime.watchFinishDate ?: JSONObject.NULL)
                            .put("studio", anime.studio ?: JSONObject.NULL)
                            .put("coverUrl", anime.coverUrl ?: JSONObject.NULL)
                            .put("tags", JSONArray(tagNames))
                            .put("synopsis", synopsisText.ifBlank { JSONObject.NULL })
                            .put("review", anime.review ?: JSONObject.NULL)
                            .put("memo", anime.memo ?: JSONObject.NULL)
                            .put("externalSource", anime.externalSource ?: JSONObject.NULL)
                            .put("externalId", anime.externalId ?: JSONObject.NULL)
                            .put("inTrash", anime.deletedAt != null),
                    )
                }
                WorkKind.GAME -> {
                    val game = ctx.mainDatabase.gameDao().get(id) ?: continue
                    if (!includeDeleted && game.deletedAt != null) continue
                    val gameTags = game.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                    val synopsisText = game.synopsis.let { s ->
                        if (ctx.spoilerShieldEnabled && s.length > 260) s.take(260) + "…（防剧透已精简）" else s
                    }
                    val extSource = when {
                        !game.vndbId.isNullOrBlank() -> "vndb"
                        game.bangumiId != null -> "bangumi"
                        else -> null
                    }
                    val extId = game.vndbId?.takeIf(String::isNotBlank) ?: game.bangumiId?.toString()
                    results.put(
                        JSONObject()
                            .put("workKind", WorkKind.GAME.wireKey)
                            .put("workKindLabel", WorkKind.GAME.displayLabel)
                            .put("id", game.id)
                            .put("title", game.title)
                            .put("originalTitle", game.originalTitle.ifBlank { null } ?: JSONObject.NULL)
                            .put("status", game.status)
                            .put("progressDisplay", "已玩 ${gamePlayTime(game.playMinutes)}")
                            .put("playMinutes", game.playMinutes)
                            .put("personalScore", game.rating.takeIf { it > 0 } ?: JSONObject.NULL)
                            .put("developer", game.developer.ifBlank { null } ?: JSONObject.NULL)
                            .put("publisher", game.publisher.ifBlank { null } ?: JSONObject.NULL)
                            .put("platforms", game.platforms.ifBlank { null } ?: JSONObject.NULL)
                            .put("selectedPlatform", game.selectedPlatform.ifBlank { null } ?: JSONObject.NULL)
                            .put("genre", game.genre.ifBlank { null } ?: JSONObject.NULL)
                            .put("releaseDate", game.releaseDate.ifBlank { null } ?: JSONObject.NULL)
                            .put("startedOn", game.startedOn.ifBlank { null } ?: JSONObject.NULL)
                            .put("finishedOn", game.finishedOn.ifBlank { null } ?: JSONObject.NULL)
                            .put("coverUrl", game.coverUrl.ifBlank { null } ?: JSONObject.NULL)
                            .put("tags", JSONArray(gameTags))
                            .put("synopsis", synopsisText.ifBlank { JSONObject.NULL })
                            .put("review", game.review.ifBlank { null } ?: JSONObject.NULL)
                            .put("bangumiId", game.bangumiId ?: JSONObject.NULL)
                            .put("vndbId", game.vndbId ?: JSONObject.NULL)
                            .put("externalSource", extSource ?: JSONObject.NULL)
                            .put("externalId", extId ?: JSONObject.NULL)
                            .put("inTrash", game.deletedAt != null),
                    )
                }
                WorkKind.AUDIO -> {
                    val audio = ctx.mainDatabase.audioWorkDao().get(id) ?: continue
                    if (!includeDeleted && audio.deletedAt != null) continue
                    val audioTags = audio.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                    results.put(
                        JSONObject()
                            .put("workKind", WorkKind.AUDIO.wireKey)
                            .put("workKindLabel", WorkKind.AUDIO.displayLabel)
                            .put("id", audio.id)
                            .put("title", audio.title)
                            .put("originalTitle", audio.originalTitle.ifBlank { null } ?: JSONObject.NULL)
                            .put("status", audio.status)
                            .put("category", audio.category)
                            .put("progressDisplay", "已听 ${audioTime(audio.listenedSeconds)}")
                            .put("listenedSeconds", audio.listenedSeconds)
                            .put("durationSeconds", audio.durationSeconds)
                            .put("personalScore", audio.rating.takeIf { it > 0 } ?: JSONObject.NULL)
                            .put("circle", audio.circle.ifBlank { null } ?: JSONObject.NULL)
                            .put("voiceActors", audio.voiceActors.ifBlank { null } ?: JSONObject.NULL)
                            .put("releaseDate", audio.releaseDate.ifBlank { null } ?: JSONObject.NULL)
                            .put("workCode", audio.workCode.ifBlank { null } ?: JSONObject.NULL)
                            .put("sourceUrl", audio.sourceUrl.ifBlank { null } ?: JSONObject.NULL)
                            .put("coverUrl", audio.coverUrl.ifBlank { null } ?: JSONObject.NULL)
                            .put("tags", JSONArray(audioTags))
                            .put("review", audio.review.ifBlank { null } ?: JSONObject.NULL)
                            .put("inTrash", audio.deletedAt != null),
                    )
                }
            }
        }
        return ToolExecutionResult.ok(JSONObject().put("items", results))
    }
}

internal class ListTaxonomyTool : AgentTool {
    override val name = "list_taxonomy"
    override val statusHint = "正在查看标签与系列分类…"
    override val isParallelSafeReadOnly = true
    override val description = "分页查询藏品库中的标签（tag）、系列（series）或角色（character）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("entity", jsonStringProp("查询类型：tag / series / character"))
                .put("keyword", jsonStringProp("可选关键词过滤"))
                .put("missing_avatar", jsonBoolProp("仅当 entity=character 时有效：为 true 时只返回缺少头像的角色"))
                .put("limit", jsonIntProp("每页条数，1..50，默认 30"))
                .put("offset", jsonIntProp("分页偏移量，默认 0")),
        )
        .put("required", JSONArray().put("entity"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val entity = args.optString("entity").trim().lowercase()
        val keyword = args.optString("keyword").trim().lowercase().takeIf(String::isNotEmpty)
        val missingAvatarOnly = args.optBoolean("missing_avatar", false)
        val limit = args.optInt("limit", 30).coerceIn(1, 50)
        val offset = args.optInt("offset", 0).coerceAtLeast(0)

        val items: List<JSONObject> = when (entity) {
            "tag" -> ctx.libraryRepository.observeTags().first()
                .filter { keyword == null || it.name.lowercase().contains(keyword) }
                .map { JSONObject().put("id", it.id).put("name", it.name).put("blocked", it.blocked) }
            "series" -> {
                val animeBookSeries = ctx.libraryRepository.observeSeries().first()
                    .filter { keyword == null || it.name.lowercase().contains(keyword) }
                    .map { JSONObject().put("id", it.id).put("name", it.name).put("seriesKind", "anime_book") }
                val gameSeries = ctx.mainDatabase.mediaSeriesDao().series("GAME")
                    .filter { keyword == null || it.name.lowercase().contains(keyword) }
                    .map { JSONObject().put("id", it.id).put("name", it.name).put("seriesKind", "game") }
                val audioSeries = ctx.mainDatabase.mediaSeriesDao().series("AUDIO")
                    .filter { keyword == null || it.name.lowercase().contains(keyword) }
                    .map { JSONObject().put("id", it.id).put("name", it.name).put("seriesKind", "audio") }
                animeBookSeries + gameSeries + audioSeries
            }
            "character" -> ctx.characterRepository.observeCharacters().first()
                .filter { item ->
                    val ch = item.character
                    val matchesKw = keyword == null ||
                        ch.name.lowercase().contains(keyword) ||
                        ch.nameCn.orEmpty().lowercase().contains(keyword)
                    val matchesAvatar = !missingAvatarOnly || ch.imageUrl.isNullOrBlank()
                    matchesKw && matchesAvatar
                }
                .map { item ->
                    val ch = item.character
                    val avatar = ch.imageUrl?.takeIf(String::isNotBlank)
                    JSONObject()
                        .put("id", ch.id)
                        .put("name", ch.nameCn?.takeIf(String::isNotBlank) ?: ch.name)
                        .put("originalName", ch.name)
                        .put("hasAvatar", avatar != null)
                        .put("avatarUrl", avatar ?: JSONObject.NULL)
                        .put("workCount", item.workCount)
                }
            else -> return ToolExecutionResult.validationError("entity 必须是 tag / series / character")
        }

        val page = items.drop(offset).take(limit)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("totalMatched", items.size)
                .put("returnedCount", page.size)
                .put("offset", offset)
                .put("hasMore", offset + page.size < items.size)
                .put("items", JSONArray(page)),
        )
    }
}

internal class ReadToolArtifactTool : AgentTool {
    override val name = "read_tool_artifact"
    override val statusHint = "正在读取完整工具记录…"
    override val isParallelSafeReadOnly = true
    override val description = "按 artifact_id 分页回读工具长结果或前情对话原文。前情记录可沿 previousArtifactId 继续回读。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("artifact_id", jsonStringProp("工具溢写标识（例如 art_...）"))
                .put("offset", jsonIntProp("字符起始偏移量，默认 0"))
                .put("limit", jsonIntProp("本次读取字符数，500..8000，默认 4000")),
        )
        .put("required", JSONArray().put("artifact_id"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val id = args.optString("artifact_id").trim()
        if (id.isEmpty()) return ToolExecutionResult.validationError("请提供 artifact_id")
        val artifact = ctx.agentDao.getArtifact(id)
            ?.takeIf {
                it.sessionId == ctx.sessionId || (it.toolName != ConversationCompactor.ARCHIVE_TOOL_NAME && it.toolName != name)
            }
            ?: return ToolExecutionResult.validationError("未找到对应的记录：$id", code = "ARTIFACT_NOT_FOUND")
        val offset = args.optInt("offset", 0).coerceIn(0, artifact.content.length)
        val limit = args.optInt("limit", 4000).coerceIn(500, 8000)
        var end = (offset + limit).coerceAtMost(artifact.content.length)
        if (end < artifact.content.length && artifact.content[end - 1].isHighSurrogate()) end--
        val slice = artifact.content.substring(offset, end)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("artifactId", artifact.id)
                .put("toolName", artifact.toolName)
                .put("totalChars", artifact.totalChars)
                .put("offset", offset)
                .put("returnedChars", slice.length)
                .put("hasMore", end < artifact.totalChars)
                .put("content", slice),
        )
    }
}
