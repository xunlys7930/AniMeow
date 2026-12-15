package com.animeow.app.data.remote

import android.content.Context
import com.animeow.app.data.bangumi.EpisodeNumbering
import com.animeow.app.data.bangumi.EpisodeNumberMetadata
import com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.preferences.BangumiApiMode
import com.animeow.app.data.preferences.DEFAULT_BANGUMI_API_PROXY
import com.animeow.app.data.preferences.DiscoveryNetworkSettings
import com.animeow.app.data.preferences.DiscoveryPreferences
import com.animeow.app.util.runCatchingCancellable
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal class BangumiService(
    private val client: JsonHttpClient = JsonHttpClient(),
    context: Context? = null,
    private val modeOverride: BangumiApiMode? = null,
    private val officialBaseUrl: String = OFFICIAL_BASE_URL,
) {
    private val preferences = context?.applicationContext?.let(::DiscoveryPreferences)

    suspend fun search(
        query: String,
        subjectType: String = "anime",
        limit: Int = 24,
    ): List<RemoteAnime> {
        val normalizedSubjectType = normalizeSubjectType(subjectType)
        val type = bangumiSubjectType(normalizedSubjectType)
        val body = JSONObject()
            .put("keyword", query)
            .put("sort", "match")
            .put("filter", JSONObject().put("type", JSONArray().put(type)))
            .toString()
        val settings = networkSettings()
        val response = post(settings, "/v0/search/subjects?limit=${limit.coerceIn(1, 50)}&offset=0", body)
        return parseSearchResponse(response, normalizedSubjectType).normalizeImageUrls()
    }

    suspend fun calendar(): List<RemoteAnime> {
        val settings = networkSettings()
        val response = get(settings, "/calendar")
        return parseCalendarResponse(response).normalizeImageUrls()
    }

    suspend fun ranking(
        filters: DiscoveryFilters = DiscoveryFilters(sort = DiscoverySort.RANK),
        subjectType: String = "anime",
        limit: Int = 40,
    ): List<RemoteAnime> {
        val settings = networkSettings()
        val normalizedSubjectType = normalizeSubjectType(subjectType)
        val type = bangumiSubjectType(normalizedSubjectType)
        val sort = when (filters.sort) {
            DiscoverySort.SCORE -> "score"
            DiscoverySort.NEWEST -> "date"
            DiscoverySort.POPULARITY, DiscoverySort.TRENDING -> "heat"
            DiscoverySort.RANK -> "rank"
        }
        val path = buildString {
            append("/v0/subjects?type=$type&sort=$sort&limit=${limit.coerceIn(1, 50)}&offset=0")
            filters.year?.let { append("&year=$it") }
            filters.seasonMonth?.let { append("&month=$it") }
        }
        val response = get(settings, path)
        return applyClientFilters(parseSearchResponse(response, normalizedSubjectType), filters)
            .normalizeImageUrls()
    }

    /** Search endpoint supports date/tag predicates before pagination; format remains a local predicate. */
    suspend fun discoverPaged(query: String?, subjectType: String, filters: DiscoveryFilters, page: Int, limit: Int = 24, forceServer: Boolean = false): RemoteFetchResult {
        val type = normalizeSubjectType(subjectType)
        val size = limit.coerceIn(1, if (subjectType == SUBJECT_TYPE_LIVE_ACTION) 20 else 50)
        val safePage = page.coerceAtLeast(1)
        val filter = JSONObject().put("type", JSONArray().put(bangumiSubjectType(type)))
        if (query.isNullOrBlank()) when (filters.sort) {
            DiscoverySort.RANK -> filter.put("rank", JSONArray().put(">0"))
            DiscoverySort.SCORE, DiscoverySort.TRENDING -> filter.put("rating_count", JSONArray().put(">=100"))
            else -> Unit
        }
        filters.tag?.takeIf(String::isNotBlank)?.let { filter.put("tag", JSONArray().put(it)) }
        discoveryDateRange(filters)?.let { (start, end) ->
            filter.put("air_date", JSONArray().put(">=$start").put("<$end"))
        }
        if (query.isNullOrBlank() && filters.sort == DiscoverySort.TRENDING && !filter.has("air_date"))
            filter.put("air_date", JSONArray().put("<${java.time.LocalDate.now().plusDays(1)}"))
        val body = JSONObject().put("keyword", query.orEmpty()).put("sort", when (filters.sort) {
            DiscoverySort.RANK -> "rank"
            DiscoverySort.SCORE -> "score"
            DiscoverySort.NEWEST -> "match" // Search API has no date sort; label the current-page ordering below.
            DiscoverySort.POPULARITY -> "heat"
            DiscoverySort.TRENDING -> if (query.isNullOrBlank()) "heat" else "match"
        }).put("filter", filter)
        val path = "/v0/search/subjects?limit=$size&offset=${(safePage - 1) * size}"
        val response = if (forceServer) PublicMetadataService().bangumi("POST", path, body.toString()) else post(networkSettings(), path, body.toString())
        val raw = parseSearchResponse(response, type).normalizeImageUrls()
        val root = JSONObject(response)
        val total = root.optInt("total", -1)
        val rawCount = root.optJSONArray("data")?.length() ?: 0
        // Tags have already been matched remotely; response tags may only include a popular subset.
        val eligible = if (query.isNullOrBlank()) when (filters.sort) {
            DiscoverySort.RANK -> raw.filter { (it.sourceRank ?: 0) > 0 }
            DiscoverySort.SCORE -> raw.filter { (it.ratingCount ?: 0) >= 100 }
            DiscoverySort.TRENDING -> raw.filter { (it.ratingCount ?: 0) >= 100 && isAirDateReleased(it.airDate) }
            else -> raw
        } else raw
        val items = applyDiscoveryFilters(eligible, filters.copy(tag = null), RemoteCatalogSource.BANGUMI)
        return RemoteFetchResult(items, page = safePage,
            hasMore = if (total >= 0) safePage.toLong() * size < total else rawCount == size,
            resultScope = if (filters.sort == DiscoverySort.NEWEST) "Bangumi 分批加载，最新放送按本页结果排序" else
                "Bangumi ${if (filters.sort == DiscoverySort.RANK) "有效综合排名" else if (filters.sort == DiscoverySort.SCORE && query.isNullOrBlank()) "评分榜（至少 100 人评分）" else if (filters.sort == DiscoverySort.TRENDING && query.isNullOrBlank()) "趋势按来源热度（已放送、至少 100 人评分）" else "来源排序"}；格式、季度和最低评分进一步筛选当前批次${if (forceServer) "；经服务器缓存" else ""}")
    }

    suspend fun seriesSubject(subjectId: Long, subjectType: String? = null): RemoteAnime? {
        require(subjectId in 1..Int.MAX_VALUE.toLong()) { "请输入有效的 Bangumi 作品编号" }
        return parseSeriesSubject(get(networkSettings(), "/v0/subjects/$subjectId"), subjectType)
    }

    internal fun parseSeriesSubject(response: String, expectedType: String?): RemoteAnime? {
        val row = JSONObject(response)
        val type = seriesSubjectTypes.firstOrNull { bangumiSubjectType(it) == row.optInt("type") } ?: return null
        if (expectedType != null && expectedType != type) return null
        return row.toRemoteAnime(type)?.withNormalizedImageUrl()
    }

    suspend fun searchSeriesWorks(query: String): List<SeriesSourceWork> {
        val items = if (query.matches(Regex("[1-9][0-9]{0,9}"))) {
            listOfNotNull(seriesSubject(query.toLong()))
        } else {
            seriesSubjectTypes.flatMap { search(query, it) }
        }
        return items.distinctBy { it.importId }.map { it.toSeriesSourceWork() }
    }

    suspend fun seriesRelations(subjectId: Long): List<SeriesSourceWork> {
        require(subjectId in 1..Int.MAX_VALUE.toLong()) { "作品来源编号无效，请先核对来源" }
        return parseSeriesSourceWorks(get(networkSettings(), "/v0/subjects/$subjectId/subjects"))
            .filter { it.id != subjectId.toString() }
    }

    suspend fun relatedSubjects(subjectId: Long, subjectType: String): List<RemoteAnime> {
        require(subjectId > 0)
        val expectedType = bangumiSubjectType(subjectType)
        val response = get(networkSettings(), "/v0/subjects/$subjectId/subjects")
        val rows = publicArray(response)
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optInt("type") != expectedType || row.optString("relation") !in SERIES_RELATIONS) continue
                row.toRemoteAnime(subjectType)?.let { add(it.withNormalizedImageUrl()) }
            }
        }.distinctBy { it.importId }
    }

    suspend fun subject(subjectId: Long, subjectType: String = "anime"): RemoteAnime? {
        if (subjectId <= 0) return null
        val settings = networkSettings()
        val response = get(settings, "/v0/subjects/$subjectId")
        val row = JSONObject(response)
        if (row.has("type") && row.optInt("type") != bangumiSubjectType(subjectType)) return null
        return listOfNotNull(row.toRemoteAnime(normalizeSubjectType(subjectType))?.withNormalizedImageUrl()).withPublicCache(response).firstOrNull()
    }

    suspend fun searchCharacters(
        query: String,
        limit: Int = 24,
    ): List<RemoteCharacter> {
        val keyword = query.trim()
        if (keyword.isEmpty()) return emptyList()
        val settings = networkSettings()
        val response = post(
            settings,
            "/v0/search/characters?limit=${limit.coerceIn(1, 50)}&offset=0",
            JSONObject()
                .put("keyword", keyword)
                .put("filter", JSONObject())
                .toString(),
        )
        return parseCharacterSearchResponse(response).map { character ->
            character.copy(imageUrl = normalizeBangumiImageUrl(character.imageUrl))
        }
    }

    suspend fun character(characterId: Long): RemoteCharacter? {
        if (characterId <= 0) return null
        val settings = networkSettings()
        val response = get(settings, "/v0/characters/$characterId")
        return JSONObject(response).toRemoteCharacter()?.let { character ->
            character.copy(imageUrl = normalizeBangumiImageUrl(character.imageUrl))
        }
    }

    suspend fun subjectCharacters(subjectId: Long): List<RemoteCharacter> {
        require(subjectId > 0) { "作品 ID 无效" }
        return parseSubjectCharacters(get(networkSettings(), "/v0/subjects/$subjectId/characters"))
    }

    suspend fun subjectPersons(subjectId: Long): BangumiStaffPage {
        require(subjectId in 1..Int.MAX_VALUE.toLong()) { "作品编号无效" }
        return parseBangumiStaff(get(networkSettings(), "/v0/subjects/$subjectId/persons"))
    }

    internal fun parseSubjectCharacters(response: String): List<RemoteCharacter> {
        val rows = publicArray(response)
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            row.toRemoteCharacter()?.copy(roleName = row.optString("relation").takeIf { it.isNotBlank() && it != "null" })
        }.distinctBy { it.id }
    }

    suspend fun fetchUserAnimeCollections(
        username: String,
        pageSize: Int = 50,
        maxItems: Int = 1_000,
        subjectType: Int = 2,
    ): BangumiCollectionFetchResult {
        val cleanUsername = normalizeBangumiUsername(username)
        require(cleanUsername.isNotEmpty()) { "请输入 Bangumi 用户名或 UID" }

        val encodedUsername = URLEncoder.encode(cleanUsername, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return fetchCollectionPages(pageSize, maxItems, subjectType, includePrivate = false) { offset, limit ->
            get(
                networkSettings(),
                "/v0/users/$encodedUsername/collections" +
                    "?subject_type=$subjectType&limit=$limit&offset=$offset",
            )
        }
    }

    /**
     * token 直连「我的收藏」（`/v0/users/{username}/collections`）。Bangumi GET 接口不解析 `-`，
     * 因此必须传规范化用户名。401 原样抛给上层做「换新令牌重试一次 → 降级中转/公开路径」处理。
     */
    suspend fun fetchMyAnimeCollections(
        accessToken: String,
        username: String,
        pageSize: Int = 50,
        maxItems: Int = 1_000,
        subjectType: Int = 2,
    ): BangumiCollectionFetchResult {
        require(accessToken.isNotBlank()) { "Bangumi 授权已失效，请重新连接" }
        val cleanUsername = normalizeBangumiUsername(username)
        require(cleanUsername.isNotEmpty()) { "请输入 Bangumi 用户名或 UID" }
        val encodedUsername = URLEncoder.encode(cleanUsername, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return fetchCollectionPages(pageSize, maxItems, subjectType) { offset, limit ->
            getWithAuth(
                networkSettings(),
                "/v0/users/$encodedUsername/collections" +
                    "?subject_type=$subjectType&limit=$limit&offset=$offset",
                accessToken,
            )
        }
    }

    /**
     * 与 [fetchMyAnimeCollections] 同一分页与解析，页面由调用方提供
     * （例如经 AniMeow 服务器中转读取私密收藏）。[pageLoader] 返回 Bangumi 收藏页 JSON。
     */
    suspend fun fetchCollectionPages(
        pageSize: Int = 50,
        maxItems: Int = 1_000,
        subjectType: Int? = null,
        includePrivate: Boolean = true,
        pageLoader: suspend (offset: Int, limit: Int) -> String,
    ): BangumiCollectionFetchResult {
        val safePageSize = pageSize.coerceIn(1, 50)
        val cap = maxItems.coerceIn(1, 1_000)
        val collected = linkedMapOf<Long, BangumiCollectionItem>()
        var offset = 0
        var reportedTotal = 0
        var incomplete = false

        // Bound work by remote rows, not unique IDs. A repeating page must terminate.
        while (offset < cap) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val limit = minOf(safePageSize, cap - offset)
            val page = parseCollectionPage(pageLoader(offset, limit), limit, subjectType, includePrivate)
            if (page.offset != null && page.offset != offset) {
                incomplete = true
                break
            }
            if (!page.totalKnown || (offset > 0 && reportedTotal != page.total)) incomplete = true
            reportedTotal = maxOf(reportedTotal, page.total)
            if (page.rawCount > limit || page.rawCount > page.limit || page.items.size != page.rawCount) incomplete = true
            val before = collected.size
            page.items.take(limit).forEach { item ->
                if (collected.putIfAbsent(item.subjectId, item) != null) incomplete = true
            }
            offset += minOf(page.rawCount, limit)
            if (offset > reportedTotal) incomplete = true
            if (offset >= reportedTotal || page.rawCount == 0 || collected.size == before || !page.totalKnown) break
        }
        return BangumiCollectionFetchResult(
            items = collected.values.toList(),
            reportedTotal = maxOf(reportedTotal, collected.size),
            truncated = incomplete || reportedTotal != collected.size,
        )
    }

    /**
     * 剧集索引：本篇（type=0）的「集数 → 剧集 ID」。写观看进度用剧集 ID，
     * 非整数集数（如 6.5）无法安全映射，P0 阶段跳过。
     */
    suspend fun fetchEpisodeIndex(subjectId: Long): Map<Int, Long> {
        require(subjectId > 0) { "作品 ID 无效" }
        val collected = linkedMapOf<Int, Long>()
        var offset = 0
        while (offset < EPISODE_INDEX_MAX) {
            val settings = networkSettings()
            val response = get(settings, "/v0/episodes?subject_id=$subjectId&type=0&limit=100&offset=$offset")
            val root = JSONObject(response)
            val data = root.optJSONArray("data") ?: break
            if (data.length() == 0) break
            for (index in 0 until data.length()) {
                val row = data.optJSONObject(index) ?: continue
                val episodeId = row.optLong("id", -1).takeIf { it > 0 } ?: continue
                val ep = row.optDouble("ep", -1.0)
                val epNumber = ep.takeIf { it > 0 && it == Math.floor(it) }?.toInt() ?: continue
                collected.putIfAbsent(epNumber, episodeId)
            }
            if (data.length() < 100) break
            offset += 100
        }
        return collected
    }

    /**
     * Read-only episode labels for detail/editor UI. Never changes the ep-based write index.
     * A full, unambiguous list matching the local season total is required before conversion.
     */
    suspend fun fetchEpisodeNumbering(subjectId: Long, expectedTotal: Int): EpisodeNumbering? {
        if (subjectId <= 0 || expectedTotal !in 1..EPISODE_INDEX_MAX) return null
        val key = subjectId to expectedTotal
        EpisodeNumberingCache.get(key)?.let { return it.numbering }
        val rows = mutableListOf<EpisodeNumberMetadata>()
        val settings = networkSettings()
        var offset = 0
        while (offset < expectedTotal) {
            val root = JSONObject(get(settings, "/v0/episodes?subject_id=$subjectId&type=0&limit=100&offset=$offset"))
            if (root.optInt("total", -1) != expectedTotal) return EpisodeNumberingCache.put(key, null)
            val data = root.optJSONArray("data") ?: return EpisodeNumberingCache.put(key, null)
            if (data.length() == 0 || data.length() > expectedTotal - offset) return EpisodeNumberingCache.put(key, null)
            for (index in 0 until data.length()) {
                val row = data.optJSONObject(index) ?: return EpisodeNumberingCache.put(key, null)
                rows += EpisodeNumberMetadata(row.optLong("id", -1), row.optInt("type", -1), row.optDouble("sort", Double.NaN))
            }
            offset += data.length()
        }
        return EpisodeNumberingCache.put(key, EpisodeNumbering.fromEpisodes(rows, expectedTotal))
    }

    /** 修改自己的收藏（状态/评分）。type 与 rate 都可空，只传需要改动的字段。 */
    suspend fun modifySelfCollection(accessToken: String, subjectId: Long, type: Int?, rate: Int?) {
        require(subjectId > 0) { "作品 ID 无效" }
        require(type != null || rate != null) { "没有需要同步的收藏变更" }
        val body = JSONObject().apply {
            type?.let { put("type", it) }
            rate?.let { put("rate", it) }
        }.toString()
        postWithAuth(networkSettings(), "/v0/users/-/collections/$subjectId", body, accessToken)
    }

    /**
     * 单集观看状态（0 未看 / 2 看过）。批量接口是 PATCH，
     * 而 HttpURLConnection 不支持 PATCH，因此逐集使用 PUT。
     */
    suspend fun setEpisodeCollection(accessToken: String, episodeId: Long, type: Int) {
        require(episodeId > 0) { "剧集 ID 无效" }
        putWithAuth(
            networkSettings(),
            "/v0/users/-/collections/-/episodes/$episodeId",
            JSONObject().put("type", type).toString(),
            accessToken,
        )
    }

    internal fun parseSearchResponse(json: String, subjectType: String = "anime"): List<RemoteAnime> {
        val data = JSONObject(json).optJSONArray("data") ?: JSONArray()
        return buildList {
            for (index in 0 until data.length()) {
                val row = data.optJSONObject(index) ?: continue
                if (row.has("type") && row.optInt("type") != bangumiSubjectType(subjectType)) continue
                row.toRemoteAnime(subjectType)?.let(::add)
            }
        }.withPublicCache(json)
    }

    internal fun parseCalendarResponse(json: String): List<RemoteAnime> {
        val days = publicArray(json)
        val seen = hashSetOf<String>()
        return buildList {
            for (dayIndex in 0 until days.length()) {
                val day = days.optJSONObject(dayIndex) ?: continue
                val weekday = day.optJSONObject("weekday")?.optInt("id")?.takeIf { it in 1..7 }
                val items = day.optJSONArray("items") ?: continue
                for (itemIndex in 0 until items.length()) {
                    val remote = items.optJSONObject(itemIndex)?.toRemoteAnime("anime") ?: continue
                    if (seen.add(remote.id)) add(remote.copy(broadcastDay = weekday))
                }
            }
        }.withPublicCache(json)
    }

    internal fun parseCharacterSearchResponse(json: String): List<RemoteCharacter> {
        val data = JSONObject(json).optJSONArray("data") ?: JSONArray()
        return buildList {
            for (index in 0 until data.length()) {
                data.optJSONObject(index)?.toRemoteCharacter()?.let(::add)
            }
        }
    }

    internal fun parseCollectionPage(
        json: String,
        fallbackLimit: Int = 50,
        expectedType: Int? = null,
        includePrivate: Boolean = true,
    ): BangumiCollectionPage {
        val trimmed = json.trim()
        val rootObject = trimmed.takeIf { it.startsWith("{") }?.let(::JSONObject)
        val data = rootObject?.optJSONArray("data")
            ?: trimmed.takeIf { it.startsWith("[") }?.let(::JSONArray)
            ?: throw IllegalArgumentException("收藏分页缺少数据，请重新预检")
        val items = buildList {
            for (index in 0 until data.length()) {
                val row = data.optJSONObject(index) ?: continue
                if (!includePrivate && row.optString("private", "false").lowercase() !in listOf("false", "0")) continue
                val subject = row.optJSONObject("subject")
                val id = row.optLong("subject_id", -1)
                if (id > 0 && subject != null && subject.optLong("id", id) != id) continue
                if (expectedType != null && (row.optInt("subject_type", expectedType) != expectedType ||
                        (subject != null && subject.optInt("type", expectedType) != expectedType))) continue
                row.toBangumiCollectionItem(expectedType)?.let(::add)
            }
        }
        val total = rootObject?.optString("total")?.toIntOrNull()?.takeIf { it >= 0 }
        val limit = rootObject?.optInt("limit", fallbackLimit)
            ?.takeIf { it > 0 }
            ?: fallbackLimit.coerceAtLeast(1)
        val offset = if (rootObject != null && rootObject.has("offset"))
            rootObject.optString("offset").toIntOrNull() ?: -1 else null
        return BangumiCollectionPage(items, total ?: data.length(), limit, data.length(), offset, total != null)
    }

    private fun JSONObject.toRemoteAnime(subjectType: String): RemoteAnime? {
        val id = optLong("id", -1).takeIf { it > 0 }?.toString() ?: return null
        val original = optString("name").takeIf { it.isNotBlank() && it != "null" }
        val localized = optString("name_cn").takeIf { it.isNotBlank() && it != "null" }
        val title = localized ?: original ?: return null
        val images = optJSONObject("images")
        val rating = optJSONObject("rating")
        val tagsJson = optJSONArray("tags")
        val tags = buildList {
            if (subjectType == SUBJECT_TYPE_LIVE_ACTION) {
                optJSONArray("meta_tags")?.let { meta ->
                    for (i in 0 until meta.length()) meta.optString(i).takeIf(String::isNotBlank)?.let(::add)
                }
            }
            if (tagsJson != null) {
                for (index in 0 until tagsJson.length()) {
                    tagsJson.optJSONObject(index)?.optString("name")
                        ?.takeIf(String::isNotBlank)
                        ?.let(::add)
                }
            }
        }
        val episodeCount = optInt("total_episodes", 0).takeIf { it > 0 }
            ?: optInt("eps", 0).takeIf { it > 0 }
        return RemoteAnime(
            source = RemoteCatalogSource.BANGUMI,
            id = id,
            title = title,
            originalTitle = original?.takeUnless { it == title },
            coverUrl = normalizeBangumiImageUrl(
                images?.optString("large")?.takeIf(String::isNotBlank)
                    ?: images?.optString("common")?.takeIf(String::isNotBlank),
            ),
            summary = optString("summary").takeIf(String::isNotBlank),
            score = rating?.optDouble("score", 0.0)?.takeIf { it > 0.0 },
            ratingCount = rating?.optInt("total", -1)?.takeIf { it >= 0 },
            sourceRank = rating?.optInt("rank", 0)?.takeIf { it > 0 },
            popularity = optJSONObject("collection")?.let { values ->
                listOf("wish", "collect", "doing", "on_hold", "dropped").sumOf { values.optInt(it, 0).coerceAtLeast(0).toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            },
            episodes = episodeCount,
            airDate = optString("date").takeIf { it.isNotBlank() && it != "null" }
                ?: optString("air_date").takeIf { it.isNotBlank() && it != "null" },
            tags = if (subjectType == SUBJECT_TYPE_LIVE_ACTION) tags.distinct().take(32) else tags.take(12),
            format = optString("platform").takeIf(String::isNotBlank),
            subjectType = if (optInt("type") == 6) SUBJECT_TYPE_LIVE_ACTION else normalizeSubjectType(subjectType),
            siteUrl = "https://bgm.tv/subject/$id",
            localizedTitles = buildMap {
                original?.let { put(if (Regex("[\\u3040-\\u30ff]").containsMatchIn(it)) "ja" else "und", it) }
                localized?.let { put("zh", it) }
            },
            titleLanguage = if (localized != null) "zh" else "und",
            localizedSummaries = optString("summary").takeIf { it.isNotBlank() && it != "null" }?.let {
                mapOf((if (Regex("[\\u3040-\\u30ff]").containsMatchIn(it)) "ja" else "zh") to it)
            } ?: emptyMap(),
            summaryLanguage = if (Regex("[\\u3040-\\u30ff]").containsMatchIn(optString("summary"))) "ja" else "zh",
            ratingDistribution = rating?.optJSONObject("count")?.let { counts ->
                buildMap {
                    for (score in 1..10) {
                        counts.optInt(score.toString(), -1).takeIf { it >= 0 }?.let { put(score, it) }
                    }
                }
            } ?: emptyMap(),
        )
    }

    private fun JSONObject.toBangumiCollectionItem(expectedType: Int?): BangumiCollectionItem? {
        val subject = optJSONObject("subject") ?: JSONObject()
        val subjectId = subject.optLong("id", -1).takeIf { it > 0 }
            ?: optLong("subject_id", -1).takeIf { it > 0 }
            ?: return null
        fun text(key: String): String = if (subject.isNull(key)) "" else subject.optString(key).trim()
        val originalTitle = text("name")
        val localizedTitle = text("name_cn")
        val title = localizedTitle.ifEmpty { originalTitle }.ifEmpty { return null }
        val images = subject.optJSONObject("images")
        val rating = subject.optJSONObject("rating")
        val rawTags = optJSONArray("tags")
        val tags = buildList {
            if (optInt("subject_type", subject.optInt("type", expectedType ?: 2)) == 6) {
                for (key in listOf("meta_tags", "tags")) {
                    val subjectTags = subject.optJSONArray(key) ?: continue
                    for (index in 0 until subjectTags.length()) {
                        val tag = subjectTags.opt(index)
                        val name = if (tag is JSONObject) tag.optString("name") else tag as? String
                        if (name?.trim() in setOf("特摄", "特撮", "特攝")) add("特摄")
                    }
                }
            }
            if (rawTags != null) {
                for (index in 0 until rawTags.length()) {
                    rawTags.optString(index).trim().takeIf(String::isNotEmpty)?.let(::add)
                }
            }
        }.distinctBy { it.lowercase(java.util.Locale.ROOT) }
        val totalEpisodes = subject.optInt("total_episodes", 0).takeIf { it > 0 }
            ?: subject.optInt("eps", 0).takeIf { it > 0 }
            ?: 0
        return BangumiCollectionItem(
            subjectId = subjectId,
            collectionType = optInt("type", 1),
            subjectType = if (optInt("subject_type", subject.optInt("type", expectedType ?: 2)) == 6) SUBJECT_TYPE_LIVE_ACTION else "anime",
            title = title,
            originalTitle = originalTitle.ifEmpty { title },
            coverUrl = listOf("large", "medium", "common", "small", "grid").firstNotNullOfOrNull { key ->
                if (images == null || images.isNull(key)) null else normalizeBangumiImageUrl(images.optString(key))
            },
            airDate = text("date").takeIf(String::isNotEmpty),
            watchedEpisodes = optInt("ep_status", 0).coerceAtLeast(0),
            totalEpisodes = totalEpisodes,
            subjectScore = subject.optDouble("score").takeIf { it > 0.0 && it <= 10.0 }
                ?: rating?.optDouble("score")?.takeIf { it > 0.0 && it <= 10.0 },
            subjectRatingCount = rating?.optInt("total", -1)?.takeIf { it >= 0 },
            subjectRank = subject.optInt("rank").takeIf { it > 0 }
                ?: rating?.optInt("rank")?.takeIf { it > 0 },
            userRate = optInt("rate", 0).takeIf { it > 0 },
            comment = optString("comment").trim().takeIf(String::isNotEmpty),
            tags = tags,
            updatedAt = optString("updated_at").trim().takeIf(String::isNotEmpty),
            summary = text("summary").ifEmpty { text("short_summary") }.takeIf(String::isNotEmpty),
            format = text("platform").takeIf(String::isNotEmpty),
        )
    }

    private fun JSONObject.toRemoteCharacter(): RemoteCharacter? {
        val id = optLong("id", -1).takeIf { it > 0 } ?: return null
        val name = optString("name").takeIf(String::isNotBlank) ?: return null
        val infobox = optJSONArray("infobox") ?: JSONArray()
        val nameCn = optString("name_cn").takeIf(String::isNotBlank)
            ?: infobox.findText("简体中文名", "中文名", "Chinese name")
        val gender = jsonText(opt("gender"))
            ?: infobox.findText("性别", "Gender")
        val bloodType = optString("blood_type").takeIf(String::isNotBlank)
            ?: infobox.findText("血型", "Blood type")
        val images = optJSONObject("images")
        return RemoteCharacter(
            id = id,
            name = name,
            nameCn = nameCn,
            imageUrl = normalizeBangumiImageUrl(
                images?.optString("large")?.takeIf(String::isNotBlank)
                    ?: images?.optString("medium")?.takeIf(String::isNotBlank)
                    ?: images?.optString("small")?.takeIf(String::isNotBlank),
            ),
            summary = optString("summary").takeIf(String::isNotBlank),
            gender = gender,
            birthYear = optNullableInt("birth_year"),
            birthMonth = optNullableInt("birth_mon") ?: optNullableInt("birth_month"),
            birthDay = optNullableInt("birth_day"),
            bloodType = bloodType,
            infoboxJson = infobox.toString(),
        )
    }

    private fun JSONArray.findText(vararg keys: String): String? {
        for (index in 0 until length()) {
            val row = optJSONObject(index) ?: continue
            val key = row.optString("key")
            if (keys.none { it.equals(key, ignoreCase = true) }) continue
            jsonText(row.opt("value"))?.takeIf(String::isNotBlank)?.let { return it }
        }
        return null
    }

    private fun JSONObject.optNullableInt(key: String): Int? = when (val value = opt(key)) {
        is Number -> value.toInt().takeIf { it > 0 }
        is String -> value.toIntOrNull()?.takeIf { it > 0 }
        else -> null
    }

    private fun jsonText(value: Any?): String? = when (value) {
        null, JSONObject.NULL -> null
        is String -> value.trim().takeIf(String::isNotEmpty)
        is Number, is Boolean -> value.toString()
        is JSONArray -> buildList {
            for (index in 0 until value.length()) {
                jsonText(value.opt(index))?.let(::add)
            }
        }.joinToString(" / ").takeIf(String::isNotBlank)
        is JSONObject -> jsonText(value.opt("v"))
            ?: jsonText(value.opt("value"))
            ?: value.toString().takeIf { it != "{}" }
        else -> value.toString().takeIf(String::isNotBlank)
    }

    private suspend fun networkSettings(): DiscoveryNetworkSettings =
        (preferences?.snapshot() ?: DiscoveryNetworkSettings()).let { settings ->
            modeOverride?.let { settings.copy(bangumiApiMode = it) } ?: settings
        }

    private suspend fun get(settings: DiscoveryNetworkSettings, path: String): String {
        if (settings.publicDataRoute == com.animeow.app.data.preferences.PublicDataRoute.SERVER &&
            !path.startsWith("/v0/users/")) return PublicMetadataService().bangumi("GET", path)
        return executeByMode(
            settings = settings,
            label = path,
            official = { client.get(OFFICIAL_BASE_URL + path) },
            proxy = { client.get(settings.bangumiApiProxyBase.trimEnd('/') + path) },
        )

    }

    private suspend fun getWithAuth(
        settings: DiscoveryNetworkSettings,
        path: String,
        accessToken: String,
    ): String {
        val headers = mapOf("Authorization" to "Bearer $accessToken")
        // 默认公开镜像对 /v0/users/{name}/collections 无密钥会剥离 Authorization 并返回不含私密收藏的 200，
        // 必须仅直连官方，失败后交由上层走服务器中转。
        val isDefaultPublicMirror = settings.bangumiApiProxyBase.trimEnd('/')
            .equals(DEFAULT_BANGUMI_API_PROXY.trimEnd('/'), ignoreCase = true)
        if (isDefaultPublicMirror) {
            return client.get(officialBaseUrl.trimEnd('/') + path, headers)
        }
        return executeByMode(
            settings = settings,
            label = path,
            official = { client.get(officialBaseUrl.trimEnd('/') + path, headers) },
            proxy = { client.get(settings.bangumiApiProxyBase.trimEnd('/') + path, headers) },
        )
    }

    private suspend fun postWithAuth(
        settings: DiscoveryNetworkSettings,
        path: String,
        body: String,
        accessToken: String,
    ): String {
        val headers = mapOf("Authorization" to "Bearer $accessToken")
        return executeByMode(
            settings = settings,
            label = path,
            official = { client.post(OFFICIAL_BASE_URL + path, body, headers) },
            proxy = { client.post(settings.bangumiApiProxyBase.trimEnd('/') + path, body, headers) },
        )
    }

    private suspend fun putWithAuth(
        settings: DiscoveryNetworkSettings,
        path: String,
        body: String,
        accessToken: String,
    ): String {
        val headers = mapOf("Authorization" to "Bearer $accessToken")
        return executeByMode(
            settings = settings,
            label = path,
            official = { client.put(OFFICIAL_BASE_URL + path, body, headers) },
            proxy = { client.put(settings.bangumiApiProxyBase.trimEnd('/') + path, body, headers) },
        )
    }

    private suspend fun post(settings: DiscoveryNetworkSettings, path: String, body: String): String {
        if (settings.publicDataRoute == com.animeow.app.data.preferences.PublicDataRoute.SERVER) return PublicMetadataService().bangumi("POST", path, body)
        return executeByMode(
            settings = settings,
            label = path,
            official = { client.post(OFFICIAL_BASE_URL + path, body, respectRateLimit = path.startsWith("/v0/search/subjects?")) },
            proxy = { client.post(settings.bangumiApiProxyBase.trimEnd('/') + path, body, respectRateLimit = path.startsWith("/v0/search/subjects?")) },
        )

    }

    private suspend fun <T> executeByMode(
        settings: DiscoveryNetworkSettings,
        label: String,
        official: suspend () -> T,
        proxy: suspend () -> T,
    ): T = when (settings.bangumiApiMode) {
        BangumiApiMode.OFFICIAL_ONLY -> official()
        BangumiApiMode.PROXY_ONLY -> proxy()
        BangumiApiMode.OFFICIAL_FIRST -> preferred(label, official, proxy)
        BangumiApiMode.PROXY_FIRST -> preferred(label, proxy, official)
        BangumiApiMode.AUTO -> preferred(label, official, proxy)
    }

    private suspend fun <T> preferred(
        label: String,
        first: suspend () -> T,
        fallback: suspend () -> T,
    ): T {
        val firstResult = runCatchingCancellable { first() }
        if (firstResult.isSuccess) return firstResult.getOrThrow()
        val firstError = firstResult.exceptionOrNull()!!
        if (!shouldTryRemoteFallback(firstError)) throw firstError
        return runCatchingCancellable { fallback() }.getOrElse { secondError ->
            // 两条线路的状态码都要留给上层：否则"用户不存在"和"线路故障"会被压成同一句话。
            if (firstError !== secondError) secondError.addSuppressed(firstError)
            throw IllegalStateException(
                "Bangumi $label 的首选与备用接口均不可用：${secondError.message.orEmpty()}",
                secondError,
            )
        }
    }

    private fun List<RemoteAnime>.normalizeImageUrls(): List<RemoteAnime> =
        map { it.withNormalizedImageUrl() }

    private fun RemoteAnime.withNormalizedImageUrl(): RemoteAnime =
        copy(coverUrl = normalizeBangumiImageUrl(coverUrl))

    private fun applyClientFilters(items: List<RemoteAnime>, filters: DiscoveryFilters): List<RemoteAnime> =
        applyDiscoveryFilters(items, filters, RemoteCatalogSource.BANGUMI)

    private companion object {
        const val OFFICIAL_BASE_URL = "https://api.bgm.tv"
        const val EPISODE_INDEX_MAX = 2_000
    }
}

private val seriesSubjectTypes = listOf("anime", "book", SUBJECT_TYPE_LIVE_ACTION)

internal fun RemoteAnime.toSeriesSourceWork() =
    SeriesSourceWork(importId, title, bangumiSubjectType(subjectType), "", cacheStale)

private fun bangumiSubjectType(subjectType: String): Int = when (normalizeSubjectType(subjectType)) {
    "book" -> 1
    SUBJECT_TYPE_LIVE_ACTION -> 6
    else -> 2
}
