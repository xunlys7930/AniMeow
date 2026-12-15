package com.animeow.app.data.backup

import com.animeow.app.data.local.encodeAnimeSourceReferences
import com.animeow.app.data.local.parseAnimeSourceReferences

import com.animeow.app.data.local.normalizeAnimeRatingGrade
import com.animeow.app.data.local.EPISODE_DURATION_MAX_MINUTES
import com.animeow.app.data.local.subjectTypeDisplayName
import com.animeow.app.data.local.normalizeSubjectType
import java.math.BigDecimal
import java.time.LocalTime
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

enum class MergeItemDecision {
    KEEP_LOCAL,
    USE_REMOTE,
    SKIP,
}

enum class BackupDiffType {
    CHANGED,
    ONLY_REMOTE,
    ONLY_LOCAL,
}

data class BackupDiffEntry(
    val itemKey: String,
    val kindLabel: String,
    val title: String,
    val diffType: BackupDiffType,
    val localSummary: String,
    val remoteSummary: String,
    val typeConflict: Boolean = false,
)

/**
 * Produces a non-destructive union of two native database snapshots.
 *
 * Local values win when the same logical record was edited on both devices unless overridden by
 * per-item [MergeItemDecision]. Remote values fill empty metadata, higher viewing progress is
 * retained, and remote-only records/relations are remapped to collision-free local IDs.
 */
internal object NativeBackupMerger {
    fun merge(
        local: JSONObject,
        remote: JSONObject,
        includeCore: Boolean,
        includeAnalysis: Boolean,
        itemDecisions: Map<String, MergeItemDecision> = emptyMap(),
        onAnimeIdsMapped: (Map<Long, Long>) -> Unit = {},
    ): JSONObject {
        val result = JSONObject(local.toString())
        if (includeCore) onAnimeIdsMapped(mergeCore(result, remote, itemDecisions))
        if (includeAnalysis) mergeAnalysis(result, remote)
        return result
    }

    fun previewDiff(local: JSONObject, remote: JSONObject): List<BackupDiffEntry> {
        val changed = mutableListOf<BackupDiffEntry>()
        val onlyRemote = mutableListOf<BackupDiffEntry>()
        val onlyLocal = mutableListOf<BackupDiffEntry>()

        // 1. Animes / Books
        val allLocalAnimes = local.rows("animes")
        val externalTypes = allLocalAnimes.externalTypes()
        val localAnimes = allLocalAnimes.filter { it.isNull("deletedAt") || it.text("deletedAt") == null }
        val matchedLocalAnimes = BooleanArray(localAnimes.size)
        val candidates = mutableMapOf<String, MutableList<Int>>()
        localAnimes.forEachIndexed { idx, row ->
            animeKeys(row).forEach { key -> candidates.getOrPut(key) { mutableListOf() } += idx }
        }
        remote.rows("animes").filter { it.isNull("deletedAt") || it.text("deletedAt") == null }.forEach { r ->
            val title = r.text("title") ?: return@forEach
            val bucket = animeKindBucket(r)
            val kindLabel = subjectTypeDisplayName(bucket)
            val rStatus = r.text("status") ?: "未看"
            val rEp = r.nonNegativeInt("watchedEpisodes")
            val rRating = r.nullableInt("rating")?.takeIf { it in 1..100 }
            val rGrade = r.text("ratingGrade")
            val rSum = formatAnimeSummary(r, rStatus, rEp, rRating, rGrade)
            val typeConflict = externalTypes[r.externalIdentity()?.key]?.let { it != bucket } == true
            val matchedIdx = if (typeConflict) null else animeKeys(r).asSequence()
                .flatMap { candidates[it].orEmpty().asSequence() }
                .firstOrNull { canMatchAnime(localAnimes[it], r) }
            val rKey = animeDiffItemKey(r) ?: return@forEach
            if (matchedIdx != null) {
                matchedLocalAnimes[matchedIdx] = true
                val loc = localAnimes[matchedIdx]
                val lStatus = loc.text("status") ?: "未看"
                val lEp = loc.nonNegativeInt("watchedEpisodes")
                val lRating = loc.nullableInt("rating")?.takeIf { it in 1..100 }
                val lGrade = loc.text("ratingGrade")
                if (lStatus != rStatus || lEp != rEp || lRating != rRating || lGrade != rGrade) {
                    changed += BackupDiffEntry(
                        itemKey = rKey,
                        kindLabel = kindLabel,
                        title = title,
                        diffType = BackupDiffType.CHANGED,
                        localSummary = formatAnimeSummary(loc, lStatus, lEp, lRating, lGrade),
                        remoteSummary = rSum,
                    )
                }
            } else {
                onlyRemote += BackupDiffEntry(
                    itemKey = rKey,
                    kindLabel = kindLabel,
                    title = title,
                    diffType = BackupDiffType.ONLY_REMOTE,
                    typeConflict = typeConflict,
                    localSummary = if (typeConflict) "外部编号已用于其他类型，合并时跳过此条" else "（本机未收录）",
                    remoteSummary = rSum,
                )
            }
        }
        localAnimes.forEachIndexed { idx, loc ->
            if (!matchedLocalAnimes[idx]) {
                val title = loc.text("title") ?: return@forEachIndexed
                val kindLabel = subjectTypeDisplayName(animeKindBucket(loc))
                val key = animeDiffItemKey(loc)?.let { "local:$it" } ?: return@forEachIndexed
                onlyLocal += BackupDiffEntry(
                    itemKey = key,
                    kindLabel = kindLabel,
                    title = title,
                    diffType = BackupDiffType.ONLY_LOCAL,
                    localSummary = formatAnimeSummary(
                        loc, loc.text("status") ?: "未看",
                        loc.nonNegativeInt("watchedEpisodes"),
                        loc.nullableInt("rating")?.takeIf { it in 1..100 },
                        loc.text("ratingGrade"),
                    ),
                    remoteSummary = "（云端未含此项）",
                )
            }
        }

        // 2. Games
        val localGames = local.rows("games").filter { it.isNull("deletedAt") || it.text("deletedAt") == null }
        val matchedLocalGames = BooleanArray(localGames.size)
        val gameBySync = mutableMapOf<String, MutableList<Int>>()
        val gameByTitle = mutableMapOf<String, MutableList<Int>>()
        localGames.forEachIndexed { idx, g ->
            g.text("syncId")?.lowercase()?.let { s -> gameBySync.getOrPut(s) { mutableListOf() } += idx }
            g.text("title")?.lowercase()?.let { t -> gameByTitle.getOrPut(t) { mutableListOf() } += idx }
        }
        remote.rows("games").filter { it.isNull("deletedAt") || it.text("deletedAt") == null }.forEach { g ->
            val title = g.text("title") ?: return@forEach
            val rStatus = g.text("status") ?: "想玩"
            val rMins = g.nonNegativeInt("playMinutes")
            val rRating = g.nullableInt("rating")?.takeIf { it in 1..100 }
            val rSum = formatGameSummary(rStatus, rMins, rRating)
            val rSync = g.text("syncId")?.lowercase()
            fun pickGame(cands: List<Int>?): Int? =
                cands?.firstOrNull { idx ->
                    !matchedLocalGames[idx] &&
                        (localGames[idx].text("status") ?: "想玩") == rStatus &&
                        localGames[idx].nonNegativeInt("playMinutes") == rMins &&
                        localGames[idx].nullableInt("rating")?.takeIf { it in 1..100 } == rRating
                } ?: cands?.firstOrNull { !matchedLocalGames[it] }
            val matchedIdx = pickGame(rSync?.let(gameBySync::get)) ?: pickGame(gameByTitle[title.lowercase()])
            val rKey = gameDiffItemKey(g) ?: return@forEach
            if (matchedIdx != null) {
                matchedLocalGames[matchedIdx] = true
                val loc = localGames[matchedIdx]
                val lStatus = loc.text("status") ?: "想玩"
                val lMins = loc.nonNegativeInt("playMinutes")
                val lRating = loc.nullableInt("rating")?.takeIf { it in 1..100 }
                if (lStatus != rStatus || lMins != rMins || lRating != rRating) {
                    changed += BackupDiffEntry(
                        itemKey = gameDiffItemKey(loc) ?: rKey,
                        kindLabel = "游戏",
                        title = title,
                        diffType = BackupDiffType.CHANGED,
                        localSummary = formatGameSummary(lStatus, lMins, lRating),
                        remoteSummary = rSum,
                    )
                }
            } else {
                onlyRemote += BackupDiffEntry(
                    itemKey = rKey,
                    kindLabel = "游戏",
                    title = title,
                    diffType = BackupDiffType.ONLY_REMOTE,
                    localSummary = "（本机未收录）",
                    remoteSummary = rSum,
                )
            }
        }
        localGames.forEachIndexed { idx, loc ->
            if (!matchedLocalGames[idx]) {
                val title = loc.text("title") ?: return@forEachIndexed
                val key = gameDiffItemKey(loc) ?: return@forEachIndexed
                onlyLocal += BackupDiffEntry(
                    itemKey = key,
                    kindLabel = "游戏",
                    title = title,
                    diffType = BackupDiffType.ONLY_LOCAL,
                    localSummary = formatGameSummary(
                        loc.text("status") ?: "想玩",
                        loc.nonNegativeInt("playMinutes"),
                        loc.nullableInt("rating")?.takeIf { it in 1..100 },
                    ),
                    remoteSummary = "（云端未含此项）",
                )
            }
        }

        return (changed + onlyRemote + onlyLocal).take(2000)
    }

    private fun animeKindBucket(row: JSONObject): String =
        normalizeSubjectType(row.text("subjectType"))

    private fun animeExtKey(row: JSONObject): String? {
        val src = row.text("externalSource")?.lowercase() ?: return null
        val id = row.text("externalId")?.lowercase() ?: return null
        return "${animeKindBucket(row)}:$src:$id"
    }

    // Decisions belong to one incoming row of this prepared snapshot. Identically
    // titled local and incoming records may refer to different years or editions.
    private fun animeDiffItemKey(row: JSONObject): String? {
        val identity = animeExtKey(row) ?: row.normalizedText("title") ?: return null
        return "work:${animeKindBucket(row)}:${row.nullableLong("id")}:${row.airYear()}:$identity"
    }

    private fun gameDiffItemKey(row: JSONObject): String? =
        row.text("syncId")?.lowercase()?.let { "game_sync:$it" }
            ?: row.text("title")?.lowercase()?.let { "game_title:$it" }

    private fun audioDiffItemKey(row: JSONObject): String? =
        row.text("syncId")?.lowercase()?.let { "audio_sync:$it" }
            ?: row.text("title")?.lowercase()?.let { "audio_title:$it" }

    private fun formatAnimeSummary(row: JSONObject, status: String, ep: Int, rating: Int?, grade: String?): String =
        buildString {
            row.airYear()?.let { append("$it · ") }
            row.externalIdentity()?.let { append("${it.source} #${it.id} · ") }
            append("$status · 进度 $ep")
            if (grade != null) append(" · 评级 $grade")
            else if (rating != null && rating > 0) append(" · 评分 ${String.format(Locale.US, "%.1f", rating / 10.0)}")
        }

    private fun formatGameSummary(status: String, mins: Int, rating: Int?): String =
        buildString {
            val dur = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
            append("$status · $dur")
            if (rating != null && rating > 0) append(" · 评分 ${String.format(Locale.US, "%.1f", rating / 10.0)}")
        }

    private fun lookupDecision(
        decisions: Map<String, MergeItemDecision>,
        local: JSONObject?,
        incoming: JSONObject,
        keyFn: (JSONObject) -> String?,
    ): MergeItemDecision? {
        if (decisions.isEmpty()) return null
        if (local != null) {
            keyFn(local)?.let { k -> decisions[k]?.let { return it } }
        }
        return keyFn(incoming)?.let(decisions::get)
    }

    private fun mergeCore(
        result: JSONObject,
        remote: JSONObject,
        decisions: Map<String, MergeItemDecision> = emptyMap(),
    ): Map<Long, Long> {
        mergeSimpleEntityTable(result, remote, table = "audio_works",
            keys = { row -> listOfNotNull(row.normalizedText("syncId")?.let { "sync:$it" }) },
            allowInsert = { incoming ->
                lookupDecision(decisions, null, incoming, ::audioDiffItemKey) != MergeItemDecision.SKIP
            },
            mergeMatched = { local, incoming ->
                val applyRemote = when (lookupDecision(decisions, local, incoming, ::audioDiffItemKey)) {
                    MergeItemDecision.USE_REMOTE -> true
                    MergeItemDecision.KEEP_LOCAL, MergeItemDecision.SKIP -> false
                    null -> {
                        val remoteTime = runCatching { java.time.Instant.parse(incoming.optString("updatedAt")) }.getOrNull()
                        val localTime = runCatching { java.time.Instant.parse(local.optString("updatedAt")) }.getOrNull()
                        remoteTime != null && (localTime == null || remoteTime > localTime)
                    }
                }
                if (applyRemote) {
                    incoming.keys().forEach { key -> if (key != "id" && key != "syncId") local.put(key, incoming.opt(key)) }
                }
            },
        )
        val gameMap = mergeSimpleEntityTable(result, remote, table = "games",
            keys = { row -> listOfNotNull(
                row.normalizedText("syncId")?.let { "sync:$it" },
                row.positiveLong("bangumiId")?.let { "bgm:$it" },
                row.normalizedText("vndbId")?.takeIf { it.matches(Regex("v[1-9]\\d{0,8}")) }?.let { "vndb:$it" },
            ) },
            allowInsert = { incoming ->
                lookupDecision(decisions, null, incoming, ::gameDiffItemKey) != MergeItemDecision.SKIP
            },
            mergeMatched = { local, incoming ->
                val applyRemote = when (lookupDecision(decisions, local, incoming, ::gameDiffItemKey)) {
                    MergeItemDecision.USE_REMOTE -> true
                    MergeItemDecision.KEEP_LOCAL, MergeItemDecision.SKIP -> false
                    null -> {
                        val incomingTime = runCatching { java.time.Instant.parse(incoming.optString("updatedAt")) }.getOrNull()
                        val localTime = runCatching { java.time.Instant.parse(local.optString("updatedAt")) }.getOrNull()
                        incomingTime != null && (localTime == null || incomingTime > localTime)
                    }
                }
                if (applyRemote) {
                    incoming.keys().forEach { key -> if (key != "id" && key != "syncId") local.put(key, incoming.opt(key)) }
                }
            },
        )
        val mediaSeriesMap = mergeSimpleEntityTable(result, remote, table = "media_series",
            keys = { row -> listOfNotNull(row.normalizedText("syncId")?.let { "sync:$it" }) },
            prepareIncoming = { it.optString("kind") in setOf("GAME", "AUDIO") && !it.normalizedText("syncId").isNullOrBlank() },
            canMatch = { local, incoming -> local.optString("kind") == incoming.optString("kind") },
            mergeMatched = ::mergeLatestMediaRecord,
        )
        val canonicalGames = result.rows("games").associateBy { it.long("id") }
        val gameSyncMap = remote.rows("games").associate { row ->
            row.optString("syncId") to gameMap[row.long("id")]?.let { canonicalGames[it]?.optString("syncId") }
        }
        val seriesById = result.rows("media_series").associateBy { it.long("id") }
        mergeSimpleEntityTable(result, remote, table = "media_series_members",
            keys = { listOf("${it.optString("kind")}:${it.optString("workSyncId")}") },
            prepareIncoming = { row ->
                val kind = row.optString("kind")
                if (kind == "GAME") gameSyncMap[row.optString("workSyncId")]?.let { row.put("workSyncId", it) }
                val remoteSeries = row.positiveLong("seriesId")
                val mapped = remoteSeries?.let(mediaSeriesMap::get)
                val validSeries = if (row.isNull("seriesId")) true else mapped != null && seriesById[mapped]?.optString("kind") == kind
                if (validSeries) row.put("seriesId", mapped ?: JSONObject.NULL)
                kind in setOf("GAME", "AUDIO") && !row.normalizedText("workSyncId").isNullOrBlank() && validSeries &&
                    row.normalizeRequiredInt("sortOrder", default = 0, range = 0..Int.MAX_VALUE)
            }, mergeMatched = ::mergeLatestMediaRecord,
        )
        mergeSimpleEntityTable(
            result,
            remote,
            table = "watch_statuses",
            keys = { row -> listOfNotNull(row.normalizedText("name")?.let { "name:$it" }) },
            prepareIncoming = { row ->
                if (row.text("name") == "未看") row.put("name", "想看")
                row.normalizeRequiredInt("sortOrder", default = 0, range = 0..Int.MAX_VALUE)
                true
            },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "color")
                local.putMinimumNonNegativeInt("sortOrder", incoming)
            },
        )

        val seriesMap = mergeSimpleEntityTable(
            result,
            remote,
            table = "series",
            keys = { row -> listOfNotNull(row.normalizedText("name")?.let { "name:$it" }) },
            prepareIncoming = { row ->
                row.put(
                    "linkedMediaJson",
                    com.animeow.app.data.local.normalizeSeriesLinkedMediaJson(row.text("linkedMediaJson"), gameSyncMap)
                        ?: JSONObject.NULL,
                )
                true
            },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "description", "customCoverUrl")
                local.putEarliest("createdAt", incoming)
                local.put(
                    "linkedMediaJson",
                    com.animeow.app.data.local.mergeSeriesLinkedMediaJson(
                        local.text("linkedMediaJson"),
                        incoming.text("linkedMediaJson"),
                    ) ?: JSONObject.NULL,
                )
            },
        )
        val tagMap = mergeSimpleEntityTable(
            result,
            remote,
            table = "tags",
            keys = { row -> listOfNotNull(row.normalizedText("name")?.let { "name:$it" }) },
            prepareIncoming = { row ->
                // 兼容没有 blocked 列的旧备份：把缺失/布尔/非法值统一成 0/1，
                // 避免入库时触发 NOT NULL 约束错误，同时不丢失显式的“屏蔽”状态。
                row.normalizeTagBlocked()
                true
            },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "color", "blocked", "sortOrder")
            },
        )
        val characterMap = mergeSimpleEntityTable(
            result,
            remote,
            table = "characters",
            keys = ::characterKeys,
            prepareIncoming = { row ->
                row.normalizeCharacterNumbers()
                true
            },
            canMatch = ::canMatchCharacter,
            mergeMatched = ::mergeCharacter,
        )
        val characterTagMap = mergeSimpleEntityTable(
            result,
            remote,
            table = "character_tags",
            keys = { row -> listOfNotNull(row.normalizedText("name")?.let { "name:$it" }) },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "color")
                local.putEarliest("createdAt", incoming)
            },
        )
        val groupMap = mergeSimpleEntityTable(
            result,
            remote,
            table = "character_groups",
            keys = ::characterGroupKeys,
            canMatch = ::canMatchCharacterGroup,
            mergeMatched = ::mergeCharacterGroup,
        )

        val typeByExternalKey = result.rows("animes").externalTypes()
        val animeMap = mergeSimpleEntityTable(
            result,
            remote,
            table = "animes",
            keys = ::animeKeys,
            prepareIncoming = { row ->
                if (row.text("status") == "未看") row.put("status", "想看")
                row.normalizeAnimeValues()
                if (lookupDecision(decisions, null, row, ::animeDiffItemKey) == MergeItemDecision.SKIP) {
                    return@mergeSimpleEntityTable false
                }
                // Validate before title fallback can bind a previously unlinked local work.
                row.externalIdentity()?.key?.let { key ->
                    val type = animeKindBucket(row)
                    require(typeByExternalKey.getOrPut(key) { type } == type) {
                        "同一外部编号对应不同作品类型，请先核对来源或跳过冲突条目。"
                    }
                }
                row.remapNullable("seriesId", seriesMap)
            },
            canMatch = ::canMatchAnime,
            mergeMatched = { local, incoming ->
                when (lookupDecision(decisions, null, incoming, ::animeDiffItemKey)) {
                    MergeItemDecision.USE_REMOTE -> applyAnimeUseRemote(local, incoming)
                    MergeItemDecision.KEEP_LOCAL, MergeItemDecision.SKIP -> {
                        local.put(
                            "mergedSourcesJson",
                            encodeAnimeSourceReferences(
                                parseAnimeSourceReferences(local.text("mergedSourcesJson")) +
                                    parseAnimeSourceReferences(incoming.text("mergedSourcesJson")),
                            ) ?: JSONObject.NULL,
                        )
                    }
                    null -> mergeAnime(local, incoming)
                }
            },
        )

        mergeIdEntityTable(
            result,
            remote,
            table = "watch_records",
            prepareIncoming = { row ->
                row.normalizeRequiredInt("episode", range = 0..Int.MAX_VALUE) &&
                    row.remapRequired("animeId", animeMap)
            },
            key = { row ->
                val identity = row.text("recordSyncId")?.let { "sync:$it" }
                    ?: "legacy:" + (row.text("originalRecordDate") ?: row.text("recordDate")).orEmpty()
                "${row.long("animeId")}|${row.nonNegativeInt("episode")}|$identity"
            },
            mergeMatched = { local, incoming ->
                val localEdit = local.positiveLong("recordDateEditedAt") ?: 0
                val incomingEdit = incoming.positiveLong("recordDateEditedAt") ?: 0
                val incomingDate = incoming.text("recordDate").orEmpty()
                if (incomingEdit > localEdit || (incomingEdit > 0L && incomingEdit == localEdit &&
                        incomingDate > local.text("recordDate").orEmpty())) {
                    local.put("recordDate", incoming.opt("recordDate"))
                    local.put("originalRecordDate", incoming.opt("originalRecordDate"))
                    local.put("recordDateEditedAt", incomingEdit)
                }
                local.fillMissingFrom(incoming, "status", "recordDate")
            },
        )
        // Only merge identical histories or append an extension of the same history.
        // Concurrent offline branches require a decision, never an implicit last-writer win.
        mergeCompositeTable(
            result, remote, table = "rewatch_events",
            prepareIncoming = { row ->
                require(row.text("id") != null && row.text("roundId") != null && row.positiveLong("sequence") != null) { "重看记录格式不完整" }
                row.remapRequired("animeId", animeMap)
            },
            key = { row -> "${row.long("animeId")}:${row.long("sequence")}" },
            mergeMatched = { local, incoming ->
                require(listOf("id", "roundId", "action", "episode", "total", "recordedAt").all {
                    local.optString(it) == incoming.optString(it)
                }) { "两份备份的重看记录有冲突，请保留各自备份并核对后选择恢复来源" }
            },
        )
        mergeCompositeTable(
            result,
            remote,
            table = "episode_details",
            prepareIncoming = { row ->
                row.normalizeOptionalInt("durationMinutes", 1..EPISODE_DURATION_MAX_MINUTES)
                row.normalizeOptionalInt("rating", 1..100)
                row.normalizeRequiredInt("episode", range = 1..Int.MAX_VALUE) &&
                    row.remapRequired("animeId", animeMap)
            },
            key = { row -> "${row.long("animeId")}|${row.nonNegativeInt("episode")}" },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "title", "durationMinutes", "synopsis", "review", "rating")
                local.putLatest("updatedAt", incoming)
            },
        )
        val localFingerprints = result.rows("book_reading_states").associate { it.long("animeId") to it.text("fileFingerprint") }
        val otherEditions = remote.rows("book_reading_states").mapNotNullTo(hashSetOf()) { row ->
            val remoteId = row.nullableLong("animeId") ?: return@mapNotNullTo null
            val localFingerprint = localFingerprints[animeMap[remoteId]] ?: return@mapNotNullTo null
            remoteId.takeIf { row.text("fileFingerprint")?.let { it != localFingerprint } == true }
        }
        mergeCompositeTable(
            result,
            remote,
            table = "book_reading_states",
            prepareIncoming = { row ->
                // 本机 SAF content:// URI 属于设备私有路径，合并远端快照时一律剥离
                row.put("localFileUri", JSONObject.NULL)
                row.normalizeRequiredInt("chapterIndex", range = 0..1_000_000, default = 0)
                row.normalizeRequiredInt("totalChapters", range = 0..1_000_000, default = 0)
                row.normalizeRequiredInt("blockIndex", range = 0..10_000_000, default = 0)
                row.normalizeRequiredInt("charOffset", range = 0..100_000_000, default = 0)
                row.normalizeRequiredInt("progressPermille", range = 0..1000, default = 0)
                row.normalizeOptionalInt("legadoChapterIndex", 0..1_000_000)
                row.normalizeOptionalInt("legadoTotalChapters", 0..1_000_000)
                when {
                    !row.has("syncProgressToMain") || row.isNull("syncProgressToMain") -> row.put("syncProgressToMain", 1)
                    row.opt("syncProgressToMain") is Boolean -> row.put("syncProgressToMain", if (row.optBoolean("syncProgressToMain")) 1 else 0)
                    else -> row.normalizeRequiredInt("syncProgressToMain", range = 0..1, default = 1)
                }
                if (row.text("updatedAt") == null) row.put("updatedAt", "")
                row.remapRequired("animeId", animeMap)
            },
            key = { row -> "${row.long("animeId")}" },
            mergeMatched = { local, incoming ->
                val fingerprint = local.text("fileFingerprint")
                val sameFile = fingerprint == null || incoming.text("fileFingerprint")?.let { it == fingerprint } != false
                val sameLink = local.text("legadoBookUrl") == null || local.text("legadoBookUrl") == incoming.text("legadoBookUrl")
                if (sameFile) {
                    local.fillMissingFrom(incoming, "localFileName", "fileFormat", "fileFingerprint", "charsetName")
                    val ahead = listOf("progressPermille", "chapterIndex", "blockIndex", "charOffset")
                        .firstOrNull { local.nonNegativeInt(it) != incoming.nonNegativeInt(it) }
                        ?.let { incoming.nonNegativeInt(it) > local.nonNegativeInt(it) } == true
                    if (ahead) {
                        if (local.nonNegativeInt("chapterIndex") != incoming.nonNegativeInt("chapterIndex")) {
                            local.put("chapterTitle", incoming.text("chapterTitle") ?: JSONObject.NULL)
                        }
                        for (field in listOf("chapterIndex", "blockIndex", "charOffset", "progressPermille")) {
                            local.put(field, incoming.nonNegativeInt(field))
                        }
                    }
                    if (local.nonNegativeInt("chapterIndex") == incoming.nonNegativeInt("chapterIndex")) {
                        local.fillMissingFrom(incoming, "chapterTitle")
                    }
                    local.putMaximumNonNegativeInt("totalChapters", incoming)
                    local.putLatest("lastReadAt", incoming)
                }
                if (sameLink) {
                    local.fillMissingFrom(incoming, "legadoBookUrl", "legadoOriginName", "legadoAuthor")
                    val localLegadoIdx = local.nullableInt("legadoChapterIndex") ?: -1
                    val incomingLegadoIdx = incoming.nullableInt("legadoChapterIndex") ?: -1
                    if (incomingLegadoIdx > localLegadoIdx) {
                        local.put("legadoChapterIndex", incomingLegadoIdx)
                        local.put("legadoChapterTitle", incoming.text("legadoChapterTitle") ?: JSONObject.NULL)
                        if (incoming.hasMeaningful("legadoBookUrl")) local.put("legadoBookUrl", incoming.opt("legadoBookUrl"))
                        if (incoming.hasMeaningful("legadoOriginName")) local.put("legadoOriginName", incoming.opt("legadoOriginName"))
                        if (incoming.hasMeaningful("legadoAuthor")) local.put("legadoAuthor", incoming.opt("legadoAuthor"))
                    } else if (incomingLegadoIdx == localLegadoIdx) {
                        local.fillMissingFrom(incoming, "legadoChapterTitle")
                    }
                    val maxLegadoTotal = listOfNotNull(
                        local.nullableInt("legadoTotalChapters"),
                        incoming.nullableInt("legadoTotalChapters"),
                    ).maxOrNull()
                    local.put("legadoTotalChapters", maxLegadoTotal ?: JSONObject.NULL)
                    local.putLatest("legadoLastReadAt", incoming)
                }
                if (sameFile || sameLink) local.putLatest("updatedAt", incoming)
            },
        )
        mergeIdEntityTable(
            result,
            remote,
            table = "book_bookmarks",
            prepareIncoming = { row ->
                if (row.nullableLong("animeId") in otherEditions) return@mergeIdEntityTable false
                row.normalizeRequiredInt("chapterIndex", range = 0..1_000_000, default = 0)
                row.normalizeRequiredInt("blockIndex", range = 0..10_000_000, default = 0)
                row.normalizeRequiredInt("charOffset", range = 0..100_000_000, default = 0)
                if (row.text("chapterTitle") == null) row.put("chapterTitle", "")
                if (row.text("snippet") == null) row.put("snippet", "")
                if (row.text("createdAt") == null) row.put("createdAt", "")
                row.remapRequired("animeId", animeMap)
            },
            key = { row ->
                "${row.long("animeId")}|${row.nonNegativeInt("chapterIndex")}|${row.nonNegativeInt("blockIndex")}|${row.nonNegativeInt("charOffset")}|${row.text("note").orEmpty()}"
            },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "chapterTitle", "snippet", "note", "createdAt")
            },
        )
        mergeCompositeTable(
            result,
            remote,
            table = "anime_tags",
            prepareIncoming = { row ->
                row.remapRequired("animeId", animeMap) && row.remapRequired("tagId", tagMap)
            },
            key = { row -> "${row.long("animeId")}|${row.long("tagId")}" },
        )
        mergeCompositeTable(
            result,
            remote,
            table = "anime_characters",
            prepareIncoming = { row ->
                row.normalizeRequiredInt("sortOrder", default = 0, range = 0..Int.MAX_VALUE)
                row.remapRequired("animeId", animeMap) && row.remapRequired("characterId", characterMap)
            },
            key = { row -> "${row.long("animeId")}|${row.long("characterId")}" },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "roleName", "voiceActor")
                local.putMinimumNonNegativeInt("sortOrder", incoming)
            },
        )
        mergeIdEntityTable(
            result,
            remote,
            table = "character_relations",
            prepareIncoming = { row ->
                row.normalizeRequiredInt("strength", default = 3, range = 1..5)
                if (
                    !row.remapRequired("sourceCharacterId", characterMap) ||
                    !row.remapRequired("targetCharacterId", characterMap)
                ) {
                    false
                } else {
                    val first = row.long("sourceCharacterId")
                    val second = row.long("targetCharacterId")
                    if (first == second) false else {
                        if (first > second) {
                            val sourceRole = row.opt("sourceRole") ?: JSONObject.NULL
                            row.put("sourceRole", row.opt("targetRole") ?: JSONObject.NULL)
                            row.put("targetRole", sourceRole)
                        }
                        row.put("sourceCharacterId", minOf(first, second))
                        row.put("targetCharacterId", maxOf(first, second))
                        true
                    }
                }
            },
            key = { row ->
                "${row.long("sourceCharacterId")}|${row.long("targetCharacterId")}"
            },
            mergeMatched = { local, incoming ->
                // An empty role is intentional, so only NULL/missing roles may be filled.
                listOf("sourceRole", "targetRole").forEach { field ->
                    if (local.isNull(field) && !incoming.isNull(field)) local.put(field, incoming.get(field))
                }
                local.fillMissingFrom(incoming, "relationType", "note", "strength", "createdAt")
                local.putLatest("updatedAt", incoming)
            },
        )
        mergeCompositeTable(
            result,
            remote,
            table = "character_tag_links",
            prepareIncoming = { row ->
                row.remapRequired("characterId", characterMap) &&
                    row.remapRequired("tagId", characterTagMap)
            },
            key = { row -> "${row.long("characterId")}|${row.long("tagId")}" },
        )
        mergeCompositeTable(
            result,
            remote,
            table = "character_group_characters",
            prepareIncoming = { row ->
                row.normalizeRequiredInt("sortOrder", default = 0, range = 0..Int.MAX_VALUE)
                row.remapRequired("groupId", groupMap) &&
                    row.remapRequired("characterId", characterMap)
            },
            key = { row -> "${row.long("groupId")}|${row.long("characterId")}" },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "roleName")
                local.putMinimumNonNegativeInt("sortOrder", incoming)
            },
        )
        mergeCompositeTable(
            result,
            remote,
            table = "character_group_works",
            prepareIncoming = { row ->
                row.normalizeRequiredInt("sortOrder", default = 0, range = 0..Int.MAX_VALUE)
                row.remapRequired("groupId", groupMap) && row.remapRequired("animeId", animeMap)
            },
            key = { row -> "${row.long("groupId")}|${row.long("animeId")}" },
            mergeMatched = { local, incoming ->
                local.putMinimumNonNegativeInt("sortOrder", incoming)
            },
        )
        return animeMap
    }

    private fun mergeAnalysis(result: JSONObject, remote: JSONObject) {
        mergeIdEntityTable(
            result,
            remote,
            table = "anime_analysis_records",
            prepareIncoming = { true },
            key = { row ->
                row.nullableLong("serverRecordId")?.let { "server:$it" }
                    ?: "local:${row.text("createdAt").orEmpty()}|${row.text("model").orEmpty()}|" +
                        row.text("analysis").orEmpty()
            },
            mergeMatched = { local, incoming ->
                local.fillMissingFrom(incoming, "userId", "username", "model", "analysis", "statsJson", "createdAt")
            },
        )
    }

    private fun mergeLatestMediaRecord(local: JSONObject, incoming: JSONObject) {
        val remoteTime = runCatching { java.time.Instant.parse(incoming.optString("updatedAt")) }.getOrNull()
        val localTime = runCatching { java.time.Instant.parse(local.optString("updatedAt")) }.getOrNull()
        if (remoteTime != null && (localTime == null || remoteTime > localTime)) {
            incoming.keys().forEach { key -> if (key != "id" && key != "syncId") local.put(key, incoming.opt(key)) }
        }
    }

    private fun mergeSimpleEntityTable(
        result: JSONObject,
        remote: JSONObject,
        table: String,
        keys: (JSONObject) -> List<String>,
        prepareIncoming: (JSONObject) -> Boolean = { true },
        canMatch: (JSONObject, JSONObject) -> Boolean = { _, _ -> true },
        allowInsert: (JSONObject) -> Boolean = { true },
        mergeMatched: (JSONObject, JSONObject) -> Unit,
    ): Map<Long, Long> {
        val localRows = result.rows(table)
        val remoteRows = remote.rows(table)
        val byKey = linkedMapOf<String, MutableList<JSONObject>>()
        fun index(row: JSONObject) {
            keys(row).distinct().forEach { key ->
                val candidates = byKey.getOrPut(key) { mutableListOf() }
                if (candidates.none { it === row }) candidates += row
            }
        }
        localRows.forEach(::index)
        val usedIds = localRows.mapNotNull { it.positiveLong("id") }.toMutableSet()
        val idMap = mutableMapOf<Long, Long>()
        remoteRows.forEach { source ->
            val incoming = JSONObject(source.toString())
            val remoteId = incoming.nullableLong("id") ?: return@forEach
            if (!prepareIncoming(incoming)) return@forEach
            val existing = keys(incoming).asSequence()
                .flatMap { key -> byKey[key].orEmpty().asSequence() }
                .distinct()
                .firstOrNull { candidate -> canMatch(candidate, incoming) }
            if (existing != null) {
                val targetId = existing.long("id")
                idMap[remoteId] = targetId
                mergeMatched(existing, incoming)
                index(existing)
            } else if (allowInsert(incoming)) {
                val targetId = allocateId(remoteId, usedIds)
                incoming.put("id", targetId)
                usedIds += targetId
                idMap[remoteId] = targetId
                localRows += incoming
                index(incoming)
            }
        }
        result.put(table, JSONArray(localRows))
        return idMap
    }

    private fun mergeIdEntityTable(
        result: JSONObject,
        remote: JSONObject,
        table: String,
        prepareIncoming: (JSONObject) -> Boolean,
        key: (JSONObject) -> String,
        mergeMatched: (JSONObject, JSONObject) -> Unit,
    ) {
        val localRows = result.rows(table)
        val byKey = localRows.associateByTo(linkedMapOf(), key)
        val usedIds = localRows.mapNotNull { it.positiveLong("id") }.toMutableSet()
        remote.rows(table).forEach { source ->
            val incoming = JSONObject(source.toString())
            if (!prepareIncoming(incoming)) return@forEach
            val recordKey = key(incoming)
            val existing = byKey[recordKey]
            if (existing != null) {
                mergeMatched(existing, incoming)
            } else {
                val remoteId = incoming.nullableLong("id") ?: 0L
                val targetId = allocateId(remoteId, usedIds)
                incoming.put("id", targetId)
                usedIds += targetId
                localRows += incoming
                byKey[recordKey] = incoming
            }
        }
        result.put(table, JSONArray(localRows))
    }

    private fun mergeCompositeTable(
        result: JSONObject,
        remote: JSONObject,
        table: String,
        prepareIncoming: (JSONObject) -> Boolean,
        key: (JSONObject) -> String,
        mergeMatched: (JSONObject, JSONObject) -> Unit = { _, _ -> },
    ) {
        val localRows = result.rows(table)
        val byKey = localRows.associateByTo(linkedMapOf(), key)
        remote.rows(table).forEach { source ->
            val incoming = JSONObject(source.toString())
            if (!prepareIncoming(incoming)) return@forEach
            val recordKey = key(incoming)
            val existing = byKey[recordKey]
            if (existing == null) {
                localRows += incoming
                byKey[recordKey] = incoming
            } else {
                mergeMatched(existing, incoming)
            }
        }
        result.put(table, JSONArray(localRows))
    }

    private fun applyAnimeUseRemote(local: JSONObject, incoming: JSONObject) {
        local.normalizeAnimeValues()
        incoming.normalizeAnimeValues()
        listOf(
            "status",
            "watchedEpisodes",
            "totalEpisodes",
            "tvEpisodes",
            "spEpisodes",
            "rating",
            "ratingGrade",
            "funRatingTier",
            "review",
            "memo",
            "watchStartDate",
            "watchFinishDate",
            "bookReadVolumes",
            "bookReadChapters",
            "statusChangedAt",
            "updatedAt",
        ).forEach { field ->
            local.put(field, incoming.opt(field) ?: JSONObject.NULL)
        }
        incoming.text("coverUrl")?.let { local.put("coverUrl", it) }
        local.put(
            "mergedSourcesJson",
            encodeAnimeSourceReferences(
                parseAnimeSourceReferences(local.text("mergedSourcesJson")) +
                    parseAnimeSourceReferences(incoming.text("mergedSourcesJson")),
            ) ?: JSONObject.NULL,
        )
        local.put("deletedAt", JSONObject.NULL)
    }

    private fun mergeAnime(local: JSONObject, incoming: JSONObject) {
        local.put("sourceRatingJson", com.animeow.app.data.remote.mergeSourceRatingSnapshots(
            local.text("sourceRatingJson"), incoming.text("sourceRatingJson")) ?: JSONObject.NULL)
        local.normalizeAnimeValues()
        incoming.normalizeAnimeValues()
        local.fillMissingFrom(
            incoming,
            "coverUrl",
            "funRatingTier",
            "review",
            "memo",
            "seriesId",
            "airDate",
            "studio",
            "voiceActors",
            "coverOrientation",
            "sourceRatingJson",
            "watchStartDate",
            "watchFinishDate",
            "originalTitle",
            "synopsis",
            "mediaFormat",
        )
        local.mergeAnimeRatingFrom(incoming)
        local.mergeReminderFrom(incoming)
        if (local.nullableInt("broadcastDay") !in 1..7 && incoming.nullableInt("broadcastDay") in 1..7) {
            local.put("broadcastDay", incoming.opt("broadcastDay"))
            local.put("broadcastTime", incoming.opt("broadcastTime") ?: JSONObject.NULL)
        }
        local.mergeExternalIdentityFrom(incoming)
        local.put("mergedSourcesJson", encodeAnimeSourceReferences(
            parseAnimeSourceReferences(local.text("mergedSourcesJson")) + parseAnimeSourceReferences(incoming.text("mergedSourcesJson")),
        ) ?: JSONObject.NULL)
        listOf("watchedEpisodes", "totalEpisodes", "tvEpisodes", "spEpisodes").forEach { field ->
            local.putMaximumNonNegativeInt(field, incoming)
        }
        val localStatus = local.text("status")
        val incStatus = incoming.text("status")
        val localUnstarted = localStatus.isNullOrBlank() || localStatus in setOf("想看", "未看")
        val incProgressed = incStatus in setOf("在看", "搁置", "看完", "抛弃", "弃番")
        if (
            localStatus.isNullOrBlank() ||
            (localUnstarted && (incoming.nonNegativeInt("watchedEpisodes") > 0 || incProgressed))
        ) {
            incStatus?.let {
                local.put("status", it)
                local.put("statusChangedAt", incoming.opt("statusChangedAt") ?: JSONObject.NULL)
            }
        } else if (local.text("status") == incoming.text("status")) {
            local.fillMissingFrom(incoming, "statusChangedAt")
        }
        val localUpdated = local.optLong("updatedAt", 0L).takeIf { !local.isNull("updatedAt") && it > 0L }
        val incomingUpdated = incoming.optLong("updatedAt", 0L).takeIf { !incoming.isNull("updatedAt") && it > 0L }
        if (incomingUpdated != null && (localUpdated == null || incomingUpdated > localUpdated)) {
            local.put("updatedAt", incomingUpdated)
        }
        if (local.isNull("seriesRole") && local.optLong("seriesId", -1) == incoming.optLong("seriesId", -2)) {
            incoming.text("seriesRole")?.takeIf { it in com.animeow.app.data.local.SERIES_ROLES }?.let { local.put("seriesRole", it) }
        }
        local.putEarliest("createdAt", incoming)
        for (field in listOf("bookReadVolumes", "bookReadChapters")) {
            if (local.isNull(field) && incoming.nullableInt(field) in 0..10000) local.put(field, incoming.getInt(field))
        }
        local.putEarliest("watchStartDate", incoming)
        local.putLatest("watchFinishDate", incoming)
        val localDeleted = local.text("deletedAt")
        val incomingDeleted = incoming.text("deletedAt")
        if (localDeleted.isNullOrBlank() || incomingDeleted.isNullOrBlank()) {
            local.put("deletedAt", JSONObject.NULL)
        } else {
            local.put("deletedAt", maxOf(localDeleted, incomingDeleted))
        }
        local.normalizeAnimeCompletion()
    }

    private fun mergeCharacter(local: JSONObject, incoming: JSONObject) {
        local.normalizeCharacterNumbers()
        incoming.normalizeCharacterNumbers()
        local.fillMissingFrom(
            incoming,
            "bgmId",
            "anilistId",
            "nameCn",
            "imageUrl",
            "imageDisplayMode",
            "summary",
            "gender",
            "birthYear",
            "birthMonth",
            "birthDay",
            "bloodType",
            "infoboxJson",
            "rating",
            "review",
        )
        local.putLatest("updatedAt", incoming)
    }

    private fun mergeCharacterGroup(local: JSONObject, incoming: JSONObject) {
        local.fillMissingFrom(
            incoming,
            "description",
            "coverUrl",
            "communityId",
            "shareCode",
            "source",
            "isPublic",
            "extraJson",
            "createdAt",
        )
        local.putLatest("updatedAt", incoming)
    }

    private fun List<JSONObject>.externalTypes(): MutableMap<String, String> =
        mapNotNull { row -> row.externalIdentity()?.key?.let { it to animeKindBucket(row) } }
            .toMap(mutableMapOf())

    private fun animeKeys(row: JSONObject): List<String> {
        val type = normalizeSubjectType(row.text("subjectType"))
        val year = row.airYear()
        return buildList {
            row.externalIdentity()?.let { identity -> add(identity.key) }
            row.normalizedText("title")?.let { title ->
                if (year != null) add("title:$type:$year:$title")
                add("title:$type:*:$title")
            }
            row.normalizedText("originalTitle")?.let { title ->
                if (year != null) add("original:$type:$year:$title")
                add("original:$type:*:$title")
            }
        }
    }

    private fun characterKeys(row: JSONObject): List<String> {
        return buildList {
            row.positiveLong("bgmId")?.let { add("bgm:$it") }
            row.positiveLong("anilistId")?.let { add("anilist:$it") }
            row.normalizedText("nameCn")?.let { add("name:$it") }
            row.normalizedText("name")?.let { add("name:$it") }
        }.distinct()
    }

    private fun characterGroupKeys(row: JSONObject): List<String> {
        return buildList {
            row.normalizedText("communityId")?.let { add("community:$it") }
            row.normalizedText("shareCode")?.let { add("share:$it") }
            row.normalizedText("name")?.let { add("name:$it") }
        }.distinct()
    }

    private fun canMatchAnime(local: JSONObject, incoming: JSONObject): Boolean {
        if (animeKindBucket(local) != animeKindBucket(incoming)) return false
        val localIdentity = local.externalIdentity()
        val incomingIdentity = incoming.externalIdentity()
        if (localIdentity != null && incomingIdentity != null) {
            return localIdentity.matches(incomingIdentity)
        }
        val localYear = local.airYear()
        val incomingYear = incoming.airYear()
        return localYear == null || incomingYear == null || localYear == incomingYear
    }

    private fun canMatchCharacter(local: JSONObject, incoming: JSONObject): Boolean {
        val localId = local.positiveLong("bgmId")
        val incomingId = incoming.positiveLong("bgmId")
        val localAniList = local.positiveLong("anilistId")
        val incomingAniList = incoming.positiveLong("anilistId")
        return (localId == null || incomingId == null || localId == incomingId) &&
            (localAniList == null || incomingAniList == null || localAniList == incomingAniList)
    }

    private fun canMatchCharacterGroup(local: JSONObject, incoming: JSONObject): Boolean {
        val localCommunityId = local.normalizedText("communityId")
        val incomingCommunityId = incoming.normalizedText("communityId")
        if (localCommunityId != null && incomingCommunityId != null) {
            return localCommunityId == incomingCommunityId
        }
        val localShareCode = local.normalizedText("shareCode")
        val incomingShareCode = incoming.normalizedText("shareCode")
        return localShareCode == null || incomingShareCode == null || localShareCode == incomingShareCode
    }

    private fun JSONObject.normalizeAnimeValues() {
        val rawSubjectType = text("subjectType")
        put("subjectType", normalizeSubjectType(rawSubjectType))
        if (text("seriesRole") !in com.animeow.app.data.local.SERIES_ROLES || positiveLong("seriesId") == null) put("seriesRole", JSONObject.NULL)
        put("memo", com.animeow.app.data.local.normalizeAnimeMemo(text("memo")) ?: JSONObject.NULL)
        normalizeOptionalInt("bookReadVolumes", 0..10000)
        normalizeOptionalInt("bookReadChapters", 0..10000)
        listOf("watchedEpisodes", "totalEpisodes", "tvEpisodes", "spEpisodes").forEach { field ->
            normalizeRequiredInt(field, default = 0, range = 0..Int.MAX_VALUE)
        }
        normalizeAnimeRating()
        normalizeReminder()
        normalizeAnimeCompletion()
    }

    private fun JSONObject.normalizeAnimeCompletion() {
        if (text("status")?.trim() != "看完") return
        val total = nonNegativeInt("totalEpisodes")
        if (total > 0) put("watchedEpisodes", total)
    }

    private fun JSONObject.normalizeAnimeRating() {
        val grade = normalizeAnimeRatingGrade(text("ratingGrade"))
        val score = nullableInt("rating")?.takeIf { it in 1..100 }
        when {
            grade != null -> {
                put("ratingGrade", grade)
                put("rating", JSONObject.NULL)
            }
            score != null -> {
                put("rating", score)
                put("ratingGrade", JSONObject.NULL)
            }
            else -> {
                put("rating", JSONObject.NULL)
                put("ratingGrade", JSONObject.NULL)
            }
        }
    }

    private fun JSONObject.mergeAnimeRatingFrom(incoming: JSONObject) {
        if (hasAnimeRating() || !incoming.hasAnimeRating()) return
        incoming.text("ratingGrade")?.let { grade ->
            put("ratingGrade", grade)
            put("rating", JSONObject.NULL)
            return
        }
        incoming.nullableInt("rating")?.let { score ->
            put("rating", score)
            put("ratingGrade", JSONObject.NULL)
        }
    }

    private fun JSONObject.hasAnimeRating(): Boolean =
        normalizeAnimeRatingGrade(text("ratingGrade")) != null || nullableInt("rating") in 1..100

    private fun JSONObject.normalizeReminder() {
        val reminder = reminder()
        if (reminder == null) {
            put("reminderDay", JSONObject.NULL)
            put("reminderTime", JSONObject.NULL)
        } else {
            put("reminderDay", reminder.day)
            put("reminderTime", reminder.time.toString())
        }
    }

    private fun JSONObject.mergeReminderFrom(incoming: JSONObject) {
        if (reminder() != null) return
        val reminder = incoming.reminder() ?: return
        put("reminderDay", reminder.day)
        put("reminderTime", reminder.time.toString())
    }

    private fun JSONObject.reminder(): AnimeReminder? {
        val day = nullableInt("reminderDay")?.takeIf { it in 1..7 } ?: return null
        val time = text("reminderTime")?.let { value ->
            runCatching { LocalTime.parse(value) }.getOrNull()
        } ?: return null
        return AnimeReminder(day, time)
    }

    private fun JSONObject.mergeExternalIdentityFrom(incoming: JSONObject) {
        val localIdentity = externalIdentity()
        val incomingIdentity = incoming.externalIdentity()
        when {
            localIdentity != null -> {
                put("externalSource", localIdentity.source)
                put("externalId", localIdentity.id)
                if (
                    !hasMeaningful("externalUrl") &&
                    incomingIdentity != null &&
                    localIdentity.matches(incomingIdentity)
                ) {
                    incoming.text("externalUrl")?.let { put("externalUrl", it) }
                }
            }
            incomingIdentity != null -> {
                put("externalSource", incomingIdentity.source)
                put("externalId", incomingIdentity.id)
                put("externalUrl", incoming.text("externalUrl") ?: JSONObject.NULL)
            }
        }
    }

    private fun JSONObject.externalIdentity(): AnimeExternalIdentity? {
        val source = text("externalSource") ?: return null
        val id = text("externalId") ?: return null
        return AnimeExternalIdentity(
            source = source,
            id = id,
            normalizedSource = source.lowercase(Locale.ROOT),
            normalizedId = id.lowercase(Locale.ROOT),
        )
    }

    private fun JSONObject.airYear(): String? = text("airDate")
        ?.take(4)
        ?.takeIf { value -> value.length == 4 && value.all(Char::isDigit) }

    private fun JSONObject.normalizeCharacterNumbers() {
        normalizePositiveLong("bgmId")
        normalizeOptionalInt("birthYear", 1..9999)
        normalizeOptionalInt("birthMonth", 1..12)
        normalizeOptionalInt("birthDay", 1..31)
        normalizeOptionalInt("rating", 1..10)
    }

    private fun JSONObject.rows(table: String): MutableList<JSONObject> {
        val array = optJSONArray(table) ?: JSONArray()
        return MutableList(array.length()) { index -> JSONObject(array.getJSONObject(index).toString()) }
    }

    private fun JSONObject.fillMissingFrom(incoming: JSONObject, vararg fields: String) {
        fields.forEach { field ->
            if (!hasMeaningful(field) && incoming.hasMeaningful(field)) put(field, incoming.opt(field))
        }
    }

    private fun JSONObject.hasMeaningful(field: String): Boolean {
        if (!has(field) || isNull(field)) return false
        val value = opt(field)
        return value !is String || value.isNotBlank()
    }

    private fun JSONObject.remapRequired(field: String, mapping: Map<Long, Long>): Boolean {
        val mapped = nullableLong(field)?.let(mapping::get) ?: return false
        put(field, mapped)
        return true
    }

    private fun JSONObject.remapNullable(field: String, mapping: Map<Long, Long>): Boolean {
        if (!has(field) || isNull(field)) return true
        val current = nullableLong(field)
        if (current == null) {
            put(field, JSONObject.NULL)
            return true
        }
        val mapped = mapping[current]
        if (mapped == null) put(field, JSONObject.NULL) else put(field, mapped)
        return true
    }

    private fun JSONObject.normalizeTagBlocked() {
        when {
            !has("blocked") || isNull("blocked") -> put("blocked", 0)
            opt("blocked") is Boolean -> put("blocked", if (optBoolean("blocked")) 1 else 0)
            else -> normalizeRequiredInt("blocked", range = 0..1, default = 0)
        }
    }

    private fun JSONObject.normalizeRequiredInt(
        field: String,
        range: IntRange,
        default: Int? = null,
    ): Boolean {
        val value = nullableInt(field)?.takeIf { it in range }
        if (value != null) {
            put(field, value)
            return true
        }
        if (default != null) {
            put(field, default)
            return true
        }
        return false
    }

    private fun JSONObject.normalizeOptionalInt(field: String, range: IntRange) {
        val value = nullableInt(field)?.takeIf { it in range }
        put(field, value ?: JSONObject.NULL)
    }

    private fun JSONObject.normalizePositiveLong(field: String) {
        put(field, positiveLong(field) ?: JSONObject.NULL)
    }

    private fun JSONObject.putMaximumNonNegativeInt(field: String, incoming: JSONObject) {
        put(field, maxOf(nonNegativeInt(field), incoming.nonNegativeInt(field)))
    }

    private fun JSONObject.putMinimumNonNegativeInt(field: String, incoming: JSONObject) {
        val first = nullableInt(field)?.takeIf { it >= 0 }
        val second = incoming.nullableInt(field)?.takeIf { it >= 0 }
        put(field, listOfNotNull(first, second).minOrNull() ?: 0)
    }

    private fun JSONObject.putEarliest(field: String, incoming: JSONObject) {
        val first = text(field)
        val second = incoming.text(field)
        when {
            first.isNullOrBlank() && !second.isNullOrBlank() -> put(field, second)
            !first.isNullOrBlank() && !second.isNullOrBlank() -> put(field, minOf(first, second))
        }
    }

    private fun JSONObject.putLatest(field: String, incoming: JSONObject) {
        val first = text(field)
        val second = incoming.text(field)
        when {
            first.isNullOrBlank() && !second.isNullOrBlank() -> put(field, second)
            !first.isNullOrBlank() && !second.isNullOrBlank() -> put(field, maxOf(first, second))
        }
    }

    private fun JSONObject.text(field: String): String? =
        if (!has(field) || isNull(field)) null else optString(field).trim().takeIf(String::isNotEmpty)

    private fun JSONObject.normalizedText(field: String): String? = text(field)
        ?.lowercase(Locale.ROOT)
        ?.replace(Regex("\\s+"), " ")

    private fun JSONObject.nullableLong(field: String): Long? =
        if (!has(field) || isNull(field)) null else opt(field).toExactLong()

    private fun JSONObject.positiveLong(field: String): Long? = nullableLong(field)?.takeIf { it > 0 }

    private fun JSONObject.nullableInt(field: String): Int? = nullableLong(field)
        ?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }
        ?.toInt()

    private fun JSONObject.nonNegativeInt(field: String): Int = nullableInt(field)?.takeIf { it >= 0 } ?: 0

    private fun JSONObject.long(field: String): Long = nullableLong(field) ?: 0L

    private fun Any?.toExactLong(): Long? {
        val value = when (this) {
            is Byte, is Short, is Int, is Long -> return (this as Number).toLong()
            is Number, is String -> toString().trim()
            else -> return null
        }
        return runCatching { BigDecimal(value).longValueExact() }.getOrNull()
    }

    private fun allocateId(preferred: Long, usedIds: Set<Long>): Long {
        if (preferred > 0 && preferred !in usedIds) return preferred
        val maximum = usedIds.maxOrNull()
        if (maximum == null) return 1L
        if (maximum < Long.MAX_VALUE) return maximum + 1L
        var candidate = 1L
        while (candidate in usedIds) {
            check(candidate < Long.MAX_VALUE) { "合并记录失败，请稍后重试" }
            candidate += 1L
        }
        return candidate
    }

    private data class AnimeExternalIdentity(
        val source: String,
        val id: String,
        val normalizedSource: String,
        val normalizedId: String,
    ) {
        val key: String get() = "external:$normalizedSource:$normalizedId"

        fun matches(other: AnimeExternalIdentity): Boolean =
            normalizedSource == other.normalizedSource && normalizedId == other.normalizedId
    }

    private data class AnimeReminder(val day: Int, val time: LocalTime)
}
