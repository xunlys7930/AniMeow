package com.animeow.app.data.agent.model

import org.json.JSONArray
import org.json.JSONObject

enum class ProposalCategory(val wireValue: String, val displayLabel: String) {
    UPDATE_WORKS("update_works", "作品资料与进度变更"),
    ADD_WORKS("add_works", "新增作品入库"),
    MANAGE_TAGS("manage_tags", "标签整理"),
    SERIES_CHANGES("series_changes", "系列归类与整理"),
    CHARACTER_MUTATIONS("character_mutations", "角色与关系整理"),
    MERGE_DUPLICATES("merge_duplicates", "重复作品合并"),
    QUICK_PROGRESS("quick_progress", "快捷记录进度"),
    ;

    companion object {
        fun fromWire(value: String?): ProposalCategory =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: UPDATE_WORKS
    }
}

data class WorkPatch(
    val title: String? = null,
    val originalTitle: String? = null,
    val status: String? = null,
    val watchedEpisodes: Int? = null,
    val totalEpisodes: Int? = null,
    val bookReadVolumes: Int? = null,
    val bookReadChapters: Int? = null,
    val playMinutes: Long? = null,
    val listenedSeconds: Long? = null,
    val durationSeconds: Long? = null,
    val personalScore: Double? = null,
    val clearPersonalScore: Boolean = false,
    val review: String? = null,
    val memo: String? = null,
    val airDate: String? = null,
    val coverUrl: String? = null,
    val studio: String? = null,
    val publisher: String? = null,
    val platforms: String? = null,
    val selectedPlatform: String? = null,
    val genre: String? = null,
    val synopsis: String? = null,
    val mediaFormat: String? = null,
    val voiceActors: String? = null,
    val category: String? = null,
    val workCode: String? = null,
    val sourceUrl: String? = null,
    val startedOn: String? = null,
    val finishedOn: String? = null,
    val externalSource: String? = null,
    val externalId: String? = null,
) {
    fun isEmpty(): Boolean = title == null &&
        originalTitle == null &&
        status == null &&
        watchedEpisodes == null &&
        totalEpisodes == null &&
        bookReadVolumes == null &&
        bookReadChapters == null &&
        playMinutes == null &&
        listenedSeconds == null &&
        durationSeconds == null &&
        personalScore == null &&
        !clearPersonalScore &&
        review == null &&
        memo == null &&
        airDate == null &&
        coverUrl == null &&
        studio == null &&
        publisher == null &&
        platforms == null &&
        selectedPlatform == null &&
        genre == null &&
        synopsis == null &&
        mediaFormat == null &&
        voiceActors == null &&
        category == null &&
        workCode == null &&
        sourceUrl == null &&
        startedOn == null &&
        finishedOn == null &&
        externalSource == null &&
        externalId == null

    fun toJson(): JSONObject = JSONObject().apply {
        title?.let { put("title", it) }
        originalTitle?.let { put("originalTitle", it) }
        status?.let { put("status", it) }
        watchedEpisodes?.let { put("watchedEpisodes", it) }
        totalEpisodes?.let { put("totalEpisodes", it) }
        bookReadVolumes?.let { put("bookReadVolumes", it) }
        bookReadChapters?.let { put("bookReadChapters", it) }
        playMinutes?.let { put("playMinutes", it) }
        listenedSeconds?.let { put("listenedSeconds", it) }
        durationSeconds?.let { put("durationSeconds", it) }
        personalScore?.let { put("personalScore", it) }
        if (clearPersonalScore) put("clearPersonalScore", true)
        review?.let { put("review", it) }
        memo?.let { put("memo", it) }
        airDate?.let { put("airDate", it) }
        coverUrl?.let { put("coverUrl", it) }
        studio?.let { put("studio", it) }
        publisher?.let { put("publisher", it) }
        platforms?.let { put("platforms", it) }
        selectedPlatform?.let { put("selectedPlatform", it) }
        genre?.let { put("genre", it) }
        synopsis?.let { put("synopsis", it) }
        mediaFormat?.let { put("mediaFormat", it) }
        voiceActors?.let { put("voiceActors", it) }
        category?.let { put("category", it) }
        workCode?.let { put("workCode", it) }
        sourceUrl?.let { put("sourceUrl", it) }
        startedOn?.let { put("startedOn", it) }
        finishedOn?.let { put("finishedOn", it) }
        externalSource?.let { put("externalSource", it) }
        externalId?.let { put("externalId", it) }
    }

    companion object {
        private fun optNullableStr(obj: JSONObject, key: String): String? =
            obj.optString(key).takeIf { obj.has(key) && !obj.isNull(key) }

        fun fromJson(obj: JSONObject): WorkPatch = WorkPatch(
            title = optNullableStr(obj, "title"),
            originalTitle = optNullableStr(obj, "originalTitle"),
            status = optNullableStr(obj, "status"),
            watchedEpisodes = if (obj.has("watchedEpisodes") && !obj.isNull("watchedEpisodes")) obj.optInt("watchedEpisodes") else null,
            totalEpisodes = if (obj.has("totalEpisodes") && !obj.isNull("totalEpisodes")) obj.optInt("totalEpisodes") else null,
            bookReadVolumes = if (obj.has("bookReadVolumes") && !obj.isNull("bookReadVolumes")) obj.optInt("bookReadVolumes") else null,
            bookReadChapters = if (obj.has("bookReadChapters") && !obj.isNull("bookReadChapters")) obj.optInt("bookReadChapters") else null,
            playMinutes = if (obj.has("playMinutes") && !obj.isNull("playMinutes")) obj.optLong("playMinutes") else null,
            listenedSeconds = if (obj.has("listenedSeconds") && !obj.isNull("listenedSeconds")) obj.optLong("listenedSeconds") else null,
            durationSeconds = if (obj.has("durationSeconds") && !obj.isNull("durationSeconds")) obj.optLong("durationSeconds") else null,
            personalScore = if (obj.has("personalScore") && !obj.isNull("personalScore")) obj.optDouble("personalScore") else null,
            clearPersonalScore = obj.optBoolean("clearPersonalScore", false),
            review = optNullableStr(obj, "review"),
            memo = optNullableStr(obj, "memo"),
            airDate = optNullableStr(obj, "airDate"),
            coverUrl = optNullableStr(obj, "coverUrl"),
            studio = optNullableStr(obj, "studio"),
            publisher = optNullableStr(obj, "publisher"),
            platforms = optNullableStr(obj, "platforms"),
            selectedPlatform = optNullableStr(obj, "selectedPlatform"),
            genre = optNullableStr(obj, "genre"),
            synopsis = optNullableStr(obj, "synopsis"),
            mediaFormat = optNullableStr(obj, "mediaFormat"),
            voiceActors = optNullableStr(obj, "voiceActors"),
            category = optNullableStr(obj, "category"),
            workCode = optNullableStr(obj, "workCode"),
            sourceUrl = optNullableStr(obj, "sourceUrl"),
            startedOn = optNullableStr(obj, "startedOn"),
            finishedOn = optNullableStr(obj, "finishedOn"),
            externalSource = optNullableStr(obj, "externalSource"),
            externalId = optNullableStr(obj, "externalId"),
        )
    }
}

sealed interface ProposalAction {
    fun toJson(): JSONObject

    data class UpdateWork(
        val ref: WorkRef,
        val expectedTitle: String,
        val expectedStatus: String,
        val expectedUpdatedMarker: String?,
        val patch: WorkPatch,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "update_work")
            .put("kind", ref.kind.wireKey)
            .put("workId", ref.id)
            .put("expectedTitle", expectedTitle)
            .put("expectedStatus", expectedStatus)
            .put("expectedUpdatedMarker", expectedUpdatedMarker ?: JSONObject.NULL)
            .put("patch", patch.toJson())
    }

    data class AddWork(
        val kind: WorkKind,
        val title: String,
        val originalTitle: String?,
        val status: String,
        val totalEpisodes: Int?,
        val airDate: String?,
        val studio: String?,
        val synopsis: String?,
        val coverUrl: String?,
        val externalSource: String?,
        val externalId: String?,
        val tags: List<String>,
        val mediaFormat: String? = null,
        val bookReadVolumes: Int? = null,
        val bookReadChapters: Int? = null,
        val playMinutes: Long? = null,
        val listenedSeconds: Long? = null,
        val durationSeconds: Long? = null,
        val personalScore: Double? = null,
        val review: String? = null,
        val voiceActors: String? = null,
        val category: String? = null,
        val platforms: String? = null,
        val publisher: String? = null,
        val genre: String? = null,
        val workCode: String? = null,
        val sourceUrl: String? = null,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "add_work")
            .put("kind", kind.wireKey)
            .put("title", title)
            .put("originalTitle", originalTitle ?: JSONObject.NULL)
            .put("status", status)
            .put("totalEpisodes", totalEpisodes ?: JSONObject.NULL)
            .put("airDate", airDate ?: JSONObject.NULL)
            .put("studio", studio ?: JSONObject.NULL)
            .put("synopsis", synopsis ?: JSONObject.NULL)
            .put("coverUrl", coverUrl ?: JSONObject.NULL)
            .put("externalSource", externalSource ?: JSONObject.NULL)
            .put("externalId", externalId ?: JSONObject.NULL)
            .put("tags", JSONArray(tags))
            .put("mediaFormat", mediaFormat ?: JSONObject.NULL)
            .put("bookReadVolumes", bookReadVolumes ?: JSONObject.NULL)
            .put("bookReadChapters", bookReadChapters ?: JSONObject.NULL)
            .put("playMinutes", playMinutes ?: JSONObject.NULL)
            .put("listenedSeconds", listenedSeconds ?: JSONObject.NULL)
            .put("durationSeconds", durationSeconds ?: JSONObject.NULL)
            .put("personalScore", personalScore ?: JSONObject.NULL)
            .put("review", review ?: JSONObject.NULL)
            .put("voiceActors", voiceActors ?: JSONObject.NULL)
            .put("category", category ?: JSONObject.NULL)
            .put("platforms", platforms ?: JSONObject.NULL)
            .put("publisher", publisher ?: JSONObject.NULL)
            .put("genre", genre ?: JSONObject.NULL)
            .put("workCode", workCode ?: JSONObject.NULL)
            .put("sourceUrl", sourceUrl ?: JSONObject.NULL)
    }

    data class ManageWorkTags(
        val ref: WorkRef,
        val expectedTitle: String,
        val addTags: List<String>,
        val removeTags: List<String>,
        val replaceTags: List<String>?,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "manage_work_tags")
            .put("kind", ref.kind.wireKey)
            .put("workId", ref.id)
            .put("expectedTitle", expectedTitle)
            .put("addTags", JSONArray(addTags))
            .put("removeTags", JSONArray(removeTags))
            .put("replaceTags", replaceTags?.let(::JSONArray) ?: JSONObject.NULL)
    }

    data class DeleteOrphanTags(
        val tagIds: List<Long>,
        val tagNames: List<String>,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "delete_orphan_tags")
            .put("tagIds", JSONArray(tagIds))
            .put("tagNames", JSONArray(tagNames))
    }

    data class AssignSeries(
        val seriesId: Long?,
        val seriesName: String,
        val createIfMissing: Boolean,
        val targetRef: WorkRef,
        val expectedTitle: String,
        val expectedSeriesId: Long?,
        val seriesRole: String?,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "assign_series")
            .put("seriesId", seriesId ?: JSONObject.NULL)
            .put("seriesName", seriesName)
            .put("createIfMissing", createIfMissing)
            .put("kind", targetRef.kind.wireKey)
            .put("workId", targetRef.id)
            .put("expectedTitle", expectedTitle)
            .put("expectedSeriesId", expectedSeriesId ?: JSONObject.NULL)
            .put("seriesRole", seriesRole ?: JSONObject.NULL)
    }

    data class DeleteEmptySeries(
        val seriesId: Long,
        val expectedName: String,
        val seriesKind: String = "anime_book",
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "delete_empty_series")
            .put("seriesId", seriesId)
            .put("expectedName", expectedName)
            .put("seriesKind", seriesKind)
    }

    data class UpsertCharacter(
        val characterId: Long?,
        val bgmId: Long?,
        val anilistId: Long?,
        val name: String,
        val nameCn: String?,
        val imageUrl: String?,
        val summary: String?,
        val gender: String?,
        val birthYear: Int?,
        val birthMonth: Int?,
        val birthDay: Int?,
        val bloodType: String?,
        val rating: Int?,
        val review: String?,
        val linkAnimeId: Long?,
        val linkExpectedWorkTitle: String?,
        val linkRoleName: String?,
        val linkVoiceActor: String?,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "upsert_character")
            .put("characterId", characterId ?: JSONObject.NULL)
            .put("bgmId", bgmId ?: JSONObject.NULL)
            .put("anilistId", anilistId ?: JSONObject.NULL)
            .put("name", name)
            .put("nameCn", nameCn ?: JSONObject.NULL)
            .put("imageUrl", imageUrl ?: JSONObject.NULL)
            .put("summary", summary ?: JSONObject.NULL)
            .put("gender", gender ?: JSONObject.NULL)
            .put("birthYear", birthYear ?: JSONObject.NULL)
            .put("birthMonth", birthMonth ?: JSONObject.NULL)
            .put("birthDay", birthDay ?: JSONObject.NULL)
            .put("bloodType", bloodType ?: JSONObject.NULL)
            .put("rating", rating ?: JSONObject.NULL)
            .put("review", review ?: JSONObject.NULL)
            .put("linkAnimeId", linkAnimeId ?: JSONObject.NULL)
            .put("linkExpectedWorkTitle", linkExpectedWorkTitle ?: JSONObject.NULL)
            .put("linkRoleName", linkRoleName ?: JSONObject.NULL)
            .put("linkVoiceActor", linkVoiceActor ?: JSONObject.NULL)
    }

    data class LinkCharacterWork(
        val characterId: Long?,
        val characterName: String?,
        val animeId: Long,
        val expectedWorkTitle: String,
        val roleName: String?,
        val voiceActor: String?,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "link_character_work")
            .put("characterId", characterId ?: JSONObject.NULL)
            .put("characterName", characterName ?: JSONObject.NULL)
            .put("animeId", animeId)
            .put("expectedWorkTitle", expectedWorkTitle)
            .put("roleName", roleName ?: JSONObject.NULL)
            .put("voiceActor", voiceActor ?: JSONObject.NULL)
    }

    data class UnlinkCharacterWork(
        val characterId: Long,
        val characterName: String,
        val animeId: Long,
        val expectedWorkTitle: String,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "unlink_character_work")
            .put("characterId", characterId)
            .put("characterName", characterName)
            .put("animeId", animeId)
            .put("expectedWorkTitle", expectedWorkTitle)
    }

    data class UpsertCharacterRelation(
        val sourceCharacterId: Long?,
        val sourceName: String?,
        val targetCharacterId: Long?,
        val targetName: String?,
        val relationType: String,
        val sourceRole: String?,
        val targetRole: String?,
        val note: String?,
        val strength: Int,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "upsert_character_relation")
            .put("sourceCharacterId", sourceCharacterId ?: JSONObject.NULL)
            .put("sourceName", sourceName ?: JSONObject.NULL)
            .put("targetCharacterId", targetCharacterId ?: JSONObject.NULL)
            .put("targetName", targetName ?: JSONObject.NULL)
            .put("relationType", relationType)
            .put("sourceRole", sourceRole ?: JSONObject.NULL)
            .put("targetRole", targetRole ?: JSONObject.NULL)
            .put("note", note ?: JSONObject.NULL)
            .put("strength", strength)
    }

    data class DeleteCharacterRelation(
        val relationId: Long,
        val summaryLabel: String,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "delete_character_relation")
            .put("relationId", relationId)
            .put("summaryLabel", summaryLabel)
    }

    data class DeleteCharacter(
        val characterId: Long,
        val expectedName: String,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "delete_character")
            .put("characterId", characterId)
            .put("expectedName", expectedName)
    }

    data class SetCharacterTags(
        val characterId: Long,
        val expectedName: String,
        val tags: List<String>,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "set_character_tags")
            .put("characterId", characterId)
            .put("expectedName", expectedName)
            .put("tags", JSONArray(tags))
    }

    data class MergeDuplicateAnimes(
        val kind: WorkKind,
        val targetId: Long,
        val expectedTargetTitle: String,
        val expectedTargetUpdatedMarker: String?,
        val sourceIds: List<Long>,
        val expectedSourceTitles: List<String>,
        val adoptSourceExternalId: Boolean,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "merge_duplicate_animes")
            .put("kind", kind.wireKey)
            .put("targetId", targetId)
            .put("expectedTargetTitle", expectedTargetTitle)
            .put("expectedTargetUpdatedMarker", expectedTargetUpdatedMarker ?: JSONObject.NULL)
            .put("sourceIds", JSONArray(sourceIds))
            .put("expectedSourceTitles", JSONArray(expectedSourceTitles))
            .put("adoptSourceExternalId", adoptSourceExternalId)
    }

    data class PurgeTrashedPlaceholders(
        val animeIds: List<Long>,
        val expectedTitles: List<String>,
    ) : ProposalAction {
        override fun toJson(): JSONObject = JSONObject()
            .put("type", "purge_trashed_placeholders")
            .put("animeIds", JSONArray(animeIds))
            .put("expectedTitles", JSONArray(expectedTitles))
    }

    companion object {
        fun fromJson(obj: JSONObject): ProposalAction {
            fun optNullableStr(key: String): String? =
                obj.optString(key).takeIf { obj.has(key) && !obj.isNull(key) && it.isNotEmpty() }
            fun optNullableLong(key: String): Long? =
                if (obj.has(key) && !obj.isNull(key)) obj.optLong(key) else null
            fun optNullableInt(key: String): Int? =
                if (obj.has(key) && !obj.isNull(key)) obj.optInt(key) else null
            fun optLongList(key: String): List<Long> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).map { arr.getLong(it) }
            }

            return when (val type = obj.optString("type")) {
                "update_work" -> UpdateWork(
                    ref = WorkRef(WorkKind.fromWire(obj.optString("kind")) ?: WorkKind.ANIME, obj.getLong("workId")),
                    expectedTitle = obj.optString("expectedTitle"),
                    expectedStatus = obj.optString("expectedStatus"),
                    expectedUpdatedMarker = obj.optString("expectedUpdatedMarker").takeIf {
                        obj.has("expectedUpdatedMarker") && !obj.isNull("expectedUpdatedMarker")
                    },
                    patch = WorkPatch.fromJson(obj.optJSONObject("patch") ?: JSONObject()),
                )
                "add_work" -> AddWork(
                    kind = WorkKind.fromWire(obj.optString("kind")) ?: WorkKind.ANIME,
                    title = obj.optString("title"),
                    originalTitle = optNullableStr("originalTitle"),
                    status = obj.optString("status", "想看"),
                    totalEpisodes = optNullableInt("totalEpisodes"),
                    airDate = optNullableStr("airDate"),
                    studio = optNullableStr("studio"),
                    synopsis = optNullableStr("synopsis"),
                    coverUrl = optNullableStr("coverUrl"),
                    externalSource = optNullableStr("externalSource"),
                    externalId = optNullableStr("externalId"),
                    tags = jsonArrayToStrings(obj.optJSONArray("tags")),
                    mediaFormat = optNullableStr("mediaFormat"),
                    bookReadVolumes = optNullableInt("bookReadVolumes"),
                    bookReadChapters = optNullableInt("bookReadChapters"),
                    playMinutes = optNullableLong("playMinutes"),
                    listenedSeconds = optNullableLong("listenedSeconds"),
                    durationSeconds = optNullableLong("durationSeconds"),
                    personalScore = if (obj.has("personalScore") && !obj.isNull("personalScore")) obj.optDouble("personalScore") else null,
                    review = optNullableStr("review"),
                    voiceActors = optNullableStr("voiceActors"),
                    category = optNullableStr("category"),
                    platforms = optNullableStr("platforms"),
                    publisher = optNullableStr("publisher"),
                    genre = optNullableStr("genre"),
                    workCode = optNullableStr("workCode"),
                    sourceUrl = optNullableStr("sourceUrl"),
                )
                "manage_work_tags" -> ManageWorkTags(
                    ref = WorkRef(WorkKind.fromWire(obj.optString("kind")) ?: WorkKind.ANIME, obj.getLong("workId")),
                    expectedTitle = obj.optString("expectedTitle"),
                    addTags = jsonArrayToStrings(obj.optJSONArray("addTags")),
                    removeTags = jsonArrayToStrings(obj.optJSONArray("removeTags")),
                    replaceTags = if (obj.has("replaceTags") && !obj.isNull("replaceTags")) {
                        jsonArrayToStrings(obj.optJSONArray("replaceTags"))
                    } else {
                        null
                    },
                )
                "delete_orphan_tags" -> {
                    val idsArr = obj.optJSONArray("tagIds") ?: JSONArray()
                    val ids = (0 until idsArr.length()).map { idsArr.getLong(it) }
                    DeleteOrphanTags(tagIds = ids, tagNames = jsonArrayToStrings(obj.optJSONArray("tagNames")))
                }
                "assign_series" -> AssignSeries(
                    seriesId = if (obj.has("seriesId") && !obj.isNull("seriesId")) obj.optLong("seriesId") else null,
                    seriesName = obj.optString("seriesName"),
                    createIfMissing = obj.optBoolean("createIfMissing", true),
                    targetRef = WorkRef(WorkKind.fromWire(obj.optString("kind")) ?: WorkKind.ANIME, obj.getLong("workId")),
                    expectedTitle = obj.optString("expectedTitle"),
                    expectedSeriesId = if (obj.has("expectedSeriesId") && !obj.isNull("expectedSeriesId")) obj.optLong("expectedSeriesId") else null,
                    seriesRole = obj.optString("seriesRole").takeIf { obj.has("seriesRole") && !obj.isNull("seriesRole") },
                )
                "delete_empty_series" -> DeleteEmptySeries(
                    seriesId = obj.getLong("seriesId"),
                    expectedName = obj.optString("expectedName"),
                    seriesKind = optNullableStr("seriesKind") ?: "anime_book",
                )
                "upsert_character" -> UpsertCharacter(
                    characterId = optNullableLong("characterId"),
                    bgmId = optNullableLong("bgmId"),
                    anilistId = optNullableLong("anilistId"),
                    name = obj.optString("name"),
                    nameCn = optNullableStr("nameCn"),
                    imageUrl = optNullableStr("imageUrl"),
                    summary = optNullableStr("summary"),
                    gender = optNullableStr("gender"),
                    birthYear = optNullableInt("birthYear"),
                    birthMonth = optNullableInt("birthMonth"),
                    birthDay = optNullableInt("birthDay"),
                    bloodType = optNullableStr("bloodType"),
                    rating = optNullableInt("rating"),
                    review = optNullableStr("review"),
                    linkAnimeId = optNullableLong("linkAnimeId"),
                    linkExpectedWorkTitle = optNullableStr("linkExpectedWorkTitle"),
                    linkRoleName = optNullableStr("linkRoleName"),
                    linkVoiceActor = optNullableStr("linkVoiceActor"),
                )
                "link_character_work" -> LinkCharacterWork(
                    characterId = optNullableLong("characterId"),
                    characterName = optNullableStr("characterName"),
                    animeId = obj.getLong("animeId"),
                    expectedWorkTitle = obj.optString("expectedWorkTitle"),
                    roleName = optNullableStr("roleName"),
                    voiceActor = optNullableStr("voiceActor"),
                )
                "unlink_character_work" -> UnlinkCharacterWork(
                    characterId = obj.getLong("characterId"),
                    characterName = obj.optString("characterName"),
                    animeId = obj.getLong("animeId"),
                    expectedWorkTitle = obj.optString("expectedWorkTitle"),
                )
                "upsert_character_relation" -> UpsertCharacterRelation(
                    sourceCharacterId = optNullableLong("sourceCharacterId"),
                    sourceName = optNullableStr("sourceName"),
                    targetCharacterId = optNullableLong("targetCharacterId"),
                    targetName = optNullableStr("targetName"),
                    relationType = obj.optString("relationType", "关联"),
                    sourceRole = optNullableStr("sourceRole"),
                    targetRole = optNullableStr("targetRole"),
                    note = optNullableStr("note"),
                    strength = obj.optInt("strength", 3),
                )
                "delete_character_relation" -> DeleteCharacterRelation(
                    relationId = obj.getLong("relationId"),
                    summaryLabel = obj.optString("summaryLabel"),
                )
                "delete_character" -> DeleteCharacter(
                    characterId = obj.getLong("characterId"),
                    expectedName = obj.optString("expectedName"),
                )
                "set_character_tags" -> SetCharacterTags(
                    characterId = obj.getLong("characterId"),
                    expectedName = obj.optString("expectedName"),
                    tags = jsonArrayToStrings(obj.optJSONArray("tags")),
                )
                "merge_duplicate_animes" -> MergeDuplicateAnimes(
                    kind = WorkKind.fromWire(obj.optString("kind")) ?: WorkKind.ANIME,
                    targetId = obj.getLong("targetId"),
                    expectedTargetTitle = obj.optString("expectedTargetTitle"),
                    expectedTargetUpdatedMarker = optNullableStr("expectedTargetUpdatedMarker"),
                    sourceIds = optLongList("sourceIds"),
                    expectedSourceTitles = jsonArrayToStrings(obj.optJSONArray("expectedSourceTitles")),
                    adoptSourceExternalId = obj.optBoolean("adoptSourceExternalId", true),
                )
                "purge_trashed_placeholders" -> PurgeTrashedPlaceholders(
                    animeIds = optLongList("animeIds"),
                    expectedTitles = jsonArrayToStrings(obj.optJSONArray("expectedTitles")),
                )
                else -> error("未知提案操作类型：$type")
            }
        }

        private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
        }
    }
}

data class ProposalItem(
    val index: Int,
    val displayTitle: String,
    val diffSummary: String,
    val action: ProposalAction,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("index", index)
        .put("displayTitle", displayTitle)
        .put("diffSummary", diffSummary)
        .put("action", action.toJson())

    companion object {
        fun listToJsonString(items: List<ProposalItem>): String =
            JSONArray().apply { items.forEach { put(it.toJson()) } }.toString()

        fun listFromJsonString(raw: String): List<ProposalItem> {
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            return (0 until arr.length()).map { idx ->
                val obj = arr.getJSONObject(idx)
                ProposalItem(
                    index = obj.optInt("index", idx),
                    displayTitle = obj.optString("displayTitle"),
                    diffSummary = obj.optString("diffSummary"),
                    action = ProposalAction.fromJson(obj.getJSONObject("action")),
                )
            }
        }
    }
}

data class UndoEntry(
    val index: Int,
    val kind: String,
    val payload: JSONObject,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("index", index)
        .put("kind", kind)
        .put("payload", payload)

    companion object {
        fun listToJsonString(entries: List<UndoEntry>): String =
            JSONArray().apply { entries.forEach { put(it.toJson()) } }.toString()

        fun listFromJsonString(raw: String?): List<UndoEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            val arr = JSONArray(raw)
            return (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                UndoEntry(
                    index = obj.getInt("index"),
                    kind = obj.getString("kind"),
                    payload = obj.getJSONObject("payload"),
                )
            }
        }
    }
}

internal fun parseAppliedIndices(raw: String?): List<Int> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { arr.getInt(it) }.distinct().sorted()
    }.getOrDefault(emptyList())
}

internal fun encodeAppliedIndices(indices: List<Int>): String =
    JSONArray().apply { indices.distinct().sorted().forEach(::put) }.toString()
