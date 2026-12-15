package com.animeow.app.data.agent.tools

import com.animeow.app.data.LibraryMergeOperations
import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.UndoEntry
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeCharacterEntity
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.CharacterGroupWorkEntity
import com.animeow.app.data.local.EpisodeDetailEntity
import com.animeow.app.data.local.WatchRecordEntity
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.reader.BookBookmarkEntity
import com.animeow.app.data.reader.BookReadingStateEntity
import org.json.JSONArray
import org.json.JSONObject

internal object MergeProposalExecutorHelper {
    suspend fun executeInTx(
        index: Int,
        action: ProposalAction,
        mainDatabase: AniMeowDatabase,
    ): UndoEntry? {
        return when (action) {
            is ProposalAction.MergeDuplicateAnimes -> executeMergeAnimes(index, action, mainDatabase)
            is ProposalAction.PurgeTrashedPlaceholders -> executePurgeTrash(index, action, mainDatabase)
            else -> null
        }
    }

    suspend fun revertInTx(entry: UndoEntry, mainDatabase: AniMeowDatabase): Boolean {
        val dao = mainDatabase.libraryDao()
        val bookDao = mainDatabase.bookReadingDao()
        val p = entry.payload

        when (entry.kind) {
            "merge_duplicate_animes" -> {
                val targetBefore = animeFromJson(p.getJSONObject("targetBefore"))
                val curTarget = dao.getAnime(targetBefore.id) ?: error("合并目标作品已不存在")
                val expectedAfter = p.getLong("afterUpdatedAt")
                require((curTarget.updatedAt ?: 0L) == expectedAfter) {
                    "「${curTarget.title}」在合并后又被修改过，请手动核对调整"
                }

                // Restore source rows first (releasing external identity if adopted by target)
                val sourcesArr = p.getJSONArray("sourcesBefore")
                val sourceAnimes = (0 until sourcesArr.length()).map { animeFromJson(sourcesArr.getJSONObject(it)) }
                dao.updateAnime(targetBefore)
                sourceAnimes.forEach { src -> dao.updateAnime(src) }

                // Restore target child tables
                dao.clearAnimeTagsForAnime(targetBefore.id)
                val tagIds = p.getJSONArray("targetTagIds")
                if (tagIds.length() > 0) {
                    dao.insertAnimeTags((0 until tagIds.length()).map { AnimeTagEntity(targetBefore.id, tagIds.getLong(it)) })
                }

                dao.clearAnimeCharactersForAnime(targetBefore.id)
                val charsArr = p.getJSONArray("targetCharacters")
                if (charsArr.length() > 0) {
                    dao.insertAnimeCharacters((0 until charsArr.length()).map { animeCharacterFromJson(charsArr.getJSONObject(it)) })
                }

                dao.clearCharacterGroupWorksForAnime(targetBefore.id)
                val groupsArr = p.getJSONArray("targetGroupWorks")
                if (groupsArr.length() > 0) {
                    dao.insertCharacterGroupWorks((0 until groupsArr.length()).map { groupWorkFromJson(groupsArr.getJSONObject(it)) })
                }

                dao.clearWatchRecordsForAnime(targetBefore.id)
                val watchArr = p.getJSONArray("targetWatchRecords")
                if (watchArr.length() > 0) {
                    dao.insertWatchRecords((0 until watchArr.length()).map { watchRecordFromJson(watchArr.getJSONObject(it)) })
                }

                dao.clearEpisodeDetailsForAnime(targetBefore.id)
                val epArr = p.getJSONArray("targetEpisodeDetails")
                for (i in 0 until epArr.length()) {
                    dao.upsertEpisodeDetail(episodeDetailFromJson(epArr.getJSONObject(i)))
                }

                bookDao.deleteStateForAnime(targetBefore.id)
                if (!p.isNull("targetBookState")) {
                    bookDao.upsertState(bookStateFromJson(p.getJSONObject("targetBookState")))
                }
                bookDao.deleteBookmarksForAnime(targetBefore.id)
                val bmArr = p.getJSONArray("targetBookBookmarks")
                if (bmArr.length() > 0) {
                    bookDao.insertBookmarks((0 until bmArr.length()).map { bookmarkFromJson(bmArr.getJSONObject(it)) })
                }
            }
            "purge_trashed_placeholders" -> {
                val items = p.getJSONArray("items")
                for (i in 0 until items.length()) {
                    val obj = items.getJSONObject(i)
                    val anime = animeFromJson(obj.getJSONObject("anime"))
                    dao.insertAnimes(listOf(anime))
                    val tagIds = obj.getJSONArray("tagIds")
                    if (tagIds.length() > 0) {
                        dao.insertAnimeTags((0 until tagIds.length()).map { AnimeTagEntity(anime.id, tagIds.getLong(it)) })
                    }
                    val chars = obj.getJSONArray("characters")
                    if (chars.length() > 0) {
                        dao.insertAnimeCharacters((0 until chars.length()).map { animeCharacterFromJson(chars.getJSONObject(it)) })
                    }
                    val groups = obj.getJSONArray("groupWorks")
                    if (groups.length() > 0) {
                        dao.insertCharacterGroupWorks((0 until groups.length()).map { groupWorkFromJson(groups.getJSONObject(it)) })
                    }
                    val watches = obj.getJSONArray("watchRecords")
                    if (watches.length() > 0) {
                        dao.insertWatchRecords((0 until watches.length()).map { watchRecordFromJson(watches.getJSONObject(it)) })
                    }
                    val eps = obj.getJSONArray("episodeDetails")
                    for (j in 0 until eps.length()) {
                        dao.upsertEpisodeDetail(episodeDetailFromJson(eps.getJSONObject(j)))
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private suspend fun executeMergeAnimes(
        index: Int,
        action: ProposalAction.MergeDuplicateAnimes,
        mainDatabase: AniMeowDatabase,
    ): UndoEntry {
        val dao = mainDatabase.libraryDao()
        val bookDao = mainDatabase.bookReadingDao()
        val targetBefore = dao.getAnime(action.targetId) ?: error("保留条目 #${action.targetId} 已不存在")
        require(targetBefore.deletedAt == null) { "「${targetBefore.title}」在回收站中，不能作为保留主条目" }
        require(targetBefore.title == action.expectedTargetTitle) {
            "「${action.expectedTargetTitle}」已改名为「${targetBefore.title}」，请重新核对"
        }
        if (action.expectedTargetUpdatedMarker != null) {
            val currentMarker = (targetBefore.updatedAt ?: 0L).toString()
            require(currentMarker == action.expectedTargetUpdatedMarker) {
                "「${targetBefore.title}」在预览后已被手动修改，已停止合并"
            }
        }
        val expectedKind = if (normalizeSubjectType(targetBefore.subjectType) == "book") "book" else "anime"
        require(expectedKind == action.kind.wireKey) { "作品 #${targetBefore.id} 载体不匹配" }

        val sourcesBefore = dao.getAnimes(action.sourceIds)
        require(sourcesBefore.size == action.sourceIds.distinct().size) { "部分待合并重复条目已不存在" }
        sourcesBefore.forEach { src ->
            require(src.deletedAt == null) { "「${src.title}」已在回收站中，无需重复合并" }
        }

        // Capture full target snapshot before merge
        val targetTagIds = dao.getTagIdsForAnime(targetBefore.id)
        val targetChars = dao.getAnimeCharactersForAnime(targetBefore.id)
        val targetGroups = dao.getCharacterGroupWorksForAnime(targetBefore.id)
        val targetWatches = dao.getWatchRecordsForAnime(targetBefore.id)
        val targetEps = dao.getEpisodeDetails(targetBefore.id)
        val targetBookState = bookDao.getState(targetBefore.id)
        val targetBookmarks = bookDao.getBookmarks(targetBefore.id)

        val mergeResult = LibraryMergeOperations(mainDatabase, null).mergeAnimes(
            targetId = action.targetId,
            sourceIds = action.sourceIds.toSet(),
        ) ?: error("未能执行合并，请检查条目状态")

        // Optionally adopt external identity from a source if target lacked one
        var mergedTarget = mergeResult.target
        if (action.adoptSourceExternalId &&
            (mergedTarget.externalSource.isNullOrBlank() || mergedTarget.externalId.isNullOrBlank())
        ) {
            val donor = sourcesBefore.firstOrNull { !it.externalSource.isNullOrBlank() && !it.externalId.isNullOrBlank() }
            if (donor != null) {
                val curDonor = dao.getAnime(donor.id)
                if (curDonor != null) {
                    dao.updateAnime(curDonor.copy(externalSource = null, externalId = null, externalUrl = null))
                    mergedTarget = mergedTarget.copy(
                        externalSource = donor.externalSource,
                        externalId = donor.externalId,
                        externalUrl = donor.externalUrl ?: mergedTarget.externalUrl,
                    )
                }
            }
        }

        val nowMs = System.currentTimeMillis()
        dao.updateAnime(mergedTarget.copy(updatedAt = nowMs))

        return UndoEntry(
            index = index,
            kind = "merge_duplicate_animes",
            payload = JSONObject()
                .put("targetBefore", animeToJson(targetBefore))
                .put("sourcesBefore", JSONArray(sourcesBefore.map(::animeToJson)))
                .put("targetTagIds", JSONArray(targetTagIds))
                .put("targetCharacters", JSONArray(targetChars.map(::animeCharacterToJson)))
                .put("targetGroupWorks", JSONArray(targetGroups.map(::groupWorkToJson)))
                .put("targetWatchRecords", JSONArray(targetWatches.map(::watchRecordToJson)))
                .put("targetEpisodeDetails", JSONArray(targetEps.map(::episodeDetailToJson)))
                .put("targetBookState", targetBookState?.let(::bookStateToJson) ?: JSONObject.NULL)
                .put("targetBookBookmarks", JSONArray(targetBookmarks.map(::bookmarkToJson)))
                .put("afterUpdatedAt", nowMs),
        )
    }

    private suspend fun executePurgeTrash(
        index: Int,
        action: ProposalAction.PurgeTrashedPlaceholders,
        mainDatabase: AniMeowDatabase,
    ): UndoEntry {
        val dao = mainDatabase.libraryDao()
        val snapshots = JSONArray()
        for (aid in action.animeIds.distinct()) {
            val anime = dao.getAnime(aid) ?: error("回收站条目 #$aid 已不存在")
            require(anime.deletedAt != null) { "「${anime.title}」(#$aid) 不在回收站中，拒绝彻底清理" }
            val tagIds = dao.getTagIdsForAnime(aid)
            val chars = dao.getAnimeCharactersForAnime(aid)
            val groups = dao.getCharacterGroupWorksForAnime(aid)
            require(dao.rewatchEvents(aid).isEmpty()) { "作品有重看记录，无法作为空白占位项清理" }
            val watches = dao.getWatchRecordsForAnime(aid)
            val eps = dao.getEpisodeDetails(aid)
            snapshots.put(
                JSONObject()
                    .put("anime", animeToJson(anime))
                    .put("tagIds", JSONArray(tagIds))
                    .put("characters", JSONArray(chars.map(::animeCharacterToJson)))
                    .put("groupWorks", JSONArray(groups.map(::groupWorkToJson)))
                    .put("watchRecords", JSONArray(watches.map(::watchRecordToJson)))
                    .put("episodeDetails", JSONArray(eps.map(::episodeDetailToJson))),
            )
        }
        val ids = action.animeIds.distinct()
        dao.clearAnimeTagsForAnimes(ids)
        dao.clearWatchRecordsForAnimes(ids)
        dao.clearAnimeCharactersForAnimes(ids)
        dao.clearCharacterGroupWorksForAnimes(ids)
        ids.forEach { dao.clearEpisodeDetailsForAnime(it) }
        dao.deleteAnimes(ids)

        return UndoEntry(
            index = index,
            kind = "purge_trashed_placeholders",
            payload = JSONObject().put("items", snapshots),
        )
    }

    private fun animeToJson(a: AnimeEntity): JSONObject = JSONObject()
        .put("id", a.id)
        .put("title", a.title)
        .put("coverUrl", a.coverUrl ?: JSONObject.NULL)
        .put("status", a.status)
        .put("rating", a.rating ?: JSONObject.NULL)
        .put("ratingGrade", a.ratingGrade ?: JSONObject.NULL)
        .put("funRatingTier", a.funRatingTier ?: JSONObject.NULL)
        .put("review", a.review ?: JSONObject.NULL)
        .put("seriesId", a.seriesId ?: JSONObject.NULL)
        .put("createdAt", a.createdAt ?: JSONObject.NULL)
        .put("airDate", a.airDate ?: JSONObject.NULL)
        .put("studio", a.studio ?: JSONObject.NULL)
        .put("watchStartDate", a.watchStartDate ?: JSONObject.NULL)
        .put("watchFinishDate", a.watchFinishDate ?: JSONObject.NULL)
        .put("watchedEpisodes", a.watchedEpisodes)
        .put("totalEpisodes", a.totalEpisodes)
        .put("tvEpisodes", a.tvEpisodes)
        .put("spEpisodes", a.spEpisodes)
        .put("subjectType", a.subjectType)
        .put("reminderDay", a.reminderDay ?: JSONObject.NULL)
        .put("reminderTime", a.reminderTime ?: JSONObject.NULL)
        .put("deletedAt", a.deletedAt ?: JSONObject.NULL)
        .put("externalSource", a.externalSource ?: JSONObject.NULL)
        .put("externalId", a.externalId ?: JSONObject.NULL)
        .put("externalUrl", a.externalUrl ?: JSONObject.NULL)
        .put("originalTitle", a.originalTitle ?: JSONObject.NULL)
        .put("synopsis", a.synopsis ?: JSONObject.NULL)
        .put("mediaFormat", a.mediaFormat ?: JSONObject.NULL)
        .put("broadcastDay", a.broadcastDay ?: JSONObject.NULL)
        .put("broadcastTime", a.broadcastTime ?: JSONObject.NULL)
        .put("pinnedAt", a.pinnedAt ?: JSONObject.NULL)
        .put("mergedSourcesJson", a.mergedSourcesJson ?: JSONObject.NULL)
        .put("voiceActors", a.voiceActors ?: JSONObject.NULL)
        .put("coverOrientation", a.coverOrientation ?: JSONObject.NULL)
        .put("statusChangedAt", a.statusChangedAt ?: JSONObject.NULL)
        .put("sourceRatingJson", a.sourceRatingJson ?: JSONObject.NULL)
        .put("bookReadVolumes", a.bookReadVolumes ?: JSONObject.NULL)
        .put("bookReadChapters", a.bookReadChapters ?: JSONObject.NULL)
        .put("seriesRole", a.seriesRole ?: JSONObject.NULL)
        .put("memo", a.memo ?: JSONObject.NULL)
        .put("updatedAt", a.updatedAt ?: JSONObject.NULL)

    private fun animeFromJson(o: JSONObject): AnimeEntity = AnimeEntity(
        id = o.getLong("id"),
        title = o.getString("title"),
        coverUrl = o.optString("coverUrl").takeIf { !o.isNull("coverUrl") },
        status = o.getString("status"),
        rating = if (o.isNull("rating")) null else o.getInt("rating"),
        ratingGrade = o.optString("ratingGrade").takeIf { !o.isNull("ratingGrade") },
        funRatingTier = o.optString("funRatingTier").takeIf { !o.isNull("funRatingTier") },
        review = o.optString("review").takeIf { !o.isNull("review") },
        seriesId = if (o.isNull("seriesId")) null else o.getLong("seriesId"),
        createdAt = o.optString("createdAt").takeIf { !o.isNull("createdAt") },
        airDate = o.optString("airDate").takeIf { !o.isNull("airDate") },
        studio = o.optString("studio").takeIf { !o.isNull("studio") },
        watchStartDate = o.optString("watchStartDate").takeIf { !o.isNull("watchStartDate") },
        watchFinishDate = o.optString("watchFinishDate").takeIf { !o.isNull("watchFinishDate") },
        watchedEpisodes = o.getInt("watchedEpisodes"),
        totalEpisodes = o.getInt("totalEpisodes"),
        tvEpisodes = o.optInt("tvEpisodes", 0),
        spEpisodes = o.optInt("spEpisodes", 0),
        subjectType = o.optString("subjectType", "anime"),
        reminderDay = if (o.isNull("reminderDay")) null else o.getInt("reminderDay"),
        reminderTime = o.optString("reminderTime").takeIf { !o.isNull("reminderTime") },
        deletedAt = o.optString("deletedAt").takeIf { !o.isNull("deletedAt") },
        externalSource = o.optString("externalSource").takeIf { !o.isNull("externalSource") },
        externalId = o.optString("externalId").takeIf { !o.isNull("externalId") },
        externalUrl = o.optString("externalUrl").takeIf { !o.isNull("externalUrl") },
        originalTitle = o.optString("originalTitle").takeIf { !o.isNull("originalTitle") },
        synopsis = o.optString("synopsis").takeIf { !o.isNull("synopsis") },
        mediaFormat = o.optString("mediaFormat").takeIf { !o.isNull("mediaFormat") },
        broadcastDay = if (o.isNull("broadcastDay")) null else o.getInt("broadcastDay"),
        broadcastTime = o.optString("broadcastTime").takeIf { !o.isNull("broadcastTime") },
        pinnedAt = if (o.isNull("pinnedAt")) null else o.getLong("pinnedAt"),
        mergedSourcesJson = o.optString("mergedSourcesJson").takeIf { !o.isNull("mergedSourcesJson") },
        voiceActors = o.optString("voiceActors").takeIf { !o.isNull("voiceActors") },
        coverOrientation = o.optString("coverOrientation").takeIf { !o.isNull("coverOrientation") },
        statusChangedAt = if (o.isNull("statusChangedAt")) null else o.getLong("statusChangedAt"),
        sourceRatingJson = o.optString("sourceRatingJson").takeIf { !o.isNull("sourceRatingJson") },
        bookReadVolumes = if (o.isNull("bookReadVolumes")) null else o.getInt("bookReadVolumes"),
        bookReadChapters = if (o.isNull("bookReadChapters")) null else o.getInt("bookReadChapters"),
        seriesRole = o.optString("seriesRole").takeIf { !o.isNull("seriesRole") },
        memo = o.optString("memo").takeIf { !o.isNull("memo") },
        updatedAt = if (o.isNull("updatedAt")) null else o.getLong("updatedAt"),
    )

    private fun animeCharacterToJson(ac: AnimeCharacterEntity): JSONObject = JSONObject()
        .put("animeId", ac.animeId)
        .put("characterId", ac.characterId)
        .put("roleName", ac.roleName ?: JSONObject.NULL)
        .put("sortOrder", ac.sortOrder)
        .put("voiceActor", ac.voiceActor ?: JSONObject.NULL)

    private fun animeCharacterFromJson(o: JSONObject): AnimeCharacterEntity = AnimeCharacterEntity(
        animeId = o.getLong("animeId"),
        characterId = o.getLong("characterId"),
        roleName = o.optString("roleName").takeIf { !o.isNull("roleName") },
        sortOrder = o.optInt("sortOrder", 0),
        voiceActor = o.optString("voiceActor").takeIf { !o.isNull("voiceActor") },
    )

    private fun groupWorkToJson(gw: CharacterGroupWorkEntity): JSONObject = JSONObject()
        .put("groupId", gw.groupId)
        .put("animeId", gw.animeId)
        .put("sortOrder", gw.sortOrder)

    private fun groupWorkFromJson(o: JSONObject): CharacterGroupWorkEntity = CharacterGroupWorkEntity(
        groupId = o.getLong("groupId"),
        animeId = o.getLong("animeId"),
        sortOrder = o.optInt("sortOrder", 0),
    )

    private fun watchRecordToJson(w: WatchRecordEntity): JSONObject = JSONObject()
        .put("id", w.id)
        .put("animeId", w.animeId)
        .put("episode", w.episode)
        .put("status", w.status ?: JSONObject.NULL)
        .put("recordDate", w.recordDate ?: JSONObject.NULL)
        .put("recordSyncId", w.recordSyncId ?: JSONObject.NULL)
        .put("originalRecordDate", w.originalRecordDate ?: JSONObject.NULL)
        .put("recordDateEditedAt", w.recordDateEditedAt ?: JSONObject.NULL)

    private fun watchRecordFromJson(o: JSONObject): WatchRecordEntity = WatchRecordEntity(
        id = o.getLong("id"),
        animeId = o.getLong("animeId"),
        episode = o.getInt("episode"),
        status = o.optString("status").takeIf { !o.isNull("status") },
        recordDate = o.optString("recordDate").takeIf { !o.isNull("recordDate") },
        recordSyncId = o.optString("recordSyncId").takeIf { !o.isNull("recordSyncId") },
        originalRecordDate = o.optString("originalRecordDate").takeIf { !o.isNull("originalRecordDate") },
        recordDateEditedAt = o.optLong("recordDateEditedAt").takeIf { !o.isNull("recordDateEditedAt") },
    )

    private fun episodeDetailToJson(e: EpisodeDetailEntity): JSONObject = JSONObject()
        .put("animeId", e.animeId)
        .put("episode", e.episode)
        .put("title", e.title ?: JSONObject.NULL)
        .put("durationMinutes", e.durationMinutes ?: JSONObject.NULL)
        .put("synopsis", e.synopsis ?: JSONObject.NULL)
        .put("review", e.review ?: JSONObject.NULL)
        .put("rating", e.rating ?: JSONObject.NULL)
        .put("updatedAt", e.updatedAt ?: JSONObject.NULL)

    private fun episodeDetailFromJson(o: JSONObject): EpisodeDetailEntity = EpisodeDetailEntity(
        animeId = o.getLong("animeId"),
        episode = o.getInt("episode"),
        title = o.optString("title").takeIf { !o.isNull("title") },
        durationMinutes = if (o.isNull("durationMinutes")) null else o.getInt("durationMinutes"),
        synopsis = o.optString("synopsis").takeIf { !o.isNull("synopsis") },
        review = o.optString("review").takeIf { !o.isNull("review") },
        rating = if (o.isNull("rating")) null else o.getInt("rating"),
        updatedAt = o.optString("updatedAt").takeIf { !o.isNull("updatedAt") },
    )

    private fun bookStateToJson(s: BookReadingStateEntity): JSONObject = JSONObject()
        .put("animeId", s.animeId)
        .put("localFileUri", s.localFileUri ?: JSONObject.NULL)
        .put("localFileName", s.localFileName ?: JSONObject.NULL)
        .put("fileFormat", s.fileFormat ?: JSONObject.NULL)
        .put("fileFingerprint", s.fileFingerprint ?: JSONObject.NULL)
        .put("charsetName", s.charsetName ?: JSONObject.NULL)
        .put("chapterIndex", s.chapterIndex)
        .put("chapterTitle", s.chapterTitle ?: JSONObject.NULL)
        .put("totalChapters", s.totalChapters)
        .put("blockIndex", s.blockIndex)
        .put("charOffset", s.charOffset)
        .put("progressPermille", s.progressPermille)
        .put("lastReadAt", s.lastReadAt ?: JSONObject.NULL)
        .put("legadoBookUrl", s.legadoBookUrl ?: JSONObject.NULL)
        .put("legadoOriginName", s.legadoOriginName ?: JSONObject.NULL)
        .put("legadoAuthor", s.legadoAuthor ?: JSONObject.NULL)
        .put("legadoChapterIndex", s.legadoChapterIndex ?: JSONObject.NULL)
        .put("legadoChapterTitle", s.legadoChapterTitle ?: JSONObject.NULL)
        .put("legadoTotalChapters", s.legadoTotalChapters ?: JSONObject.NULL)
        .put("legadoLastReadAt", s.legadoLastReadAt ?: JSONObject.NULL)
        .put("syncProgressToMain", s.syncProgressToMain)
        .put("updatedAt", s.updatedAt)

    private fun bookStateFromJson(o: JSONObject): BookReadingStateEntity = BookReadingStateEntity(
        animeId = o.getLong("animeId"),
        localFileUri = o.optString("localFileUri").takeIf { !o.isNull("localFileUri") },
        localFileName = o.optString("localFileName").takeIf { !o.isNull("localFileName") },
        fileFormat = o.optString("fileFormat").takeIf { !o.isNull("fileFormat") },
        fileFingerprint = o.optString("fileFingerprint").takeIf { !o.isNull("fileFingerprint") },
        charsetName = o.optString("charsetName").takeIf { !o.isNull("charsetName") },
        chapterIndex = o.optInt("chapterIndex", 0),
        chapterTitle = o.optString("chapterTitle").takeIf { !o.isNull("chapterTitle") },
        totalChapters = o.optInt("totalChapters", 0),
        blockIndex = o.optInt("blockIndex", 0),
        charOffset = o.optInt("charOffset", 0),
        progressPermille = o.optInt("progressPermille", 0),
        lastReadAt = o.optString("lastReadAt").takeIf { !o.isNull("lastReadAt") },
        legadoBookUrl = o.optString("legadoBookUrl").takeIf { !o.isNull("legadoBookUrl") },
        legadoOriginName = o.optString("legadoOriginName").takeIf { !o.isNull("legadoOriginName") },
        legadoAuthor = o.optString("legadoAuthor").takeIf { !o.isNull("legadoAuthor") },
        legadoChapterIndex = if (o.isNull("legadoChapterIndex")) null else o.getInt("legadoChapterIndex"),
        legadoChapterTitle = o.optString("legadoChapterTitle").takeIf { !o.isNull("legadoChapterTitle") },
        legadoTotalChapters = if (o.isNull("legadoTotalChapters")) null else o.getInt("legadoTotalChapters"),
        legadoLastReadAt = o.optString("legadoLastReadAt").takeIf { !o.isNull("legadoLastReadAt") },
        syncProgressToMain = o.optBoolean("syncProgressToMain", true),
        updatedAt = o.getString("updatedAt"),
    )

    private fun bookmarkToJson(b: BookBookmarkEntity): JSONObject = JSONObject()
        .put("id", b.id)
        .put("animeId", b.animeId)
        .put("chapterIndex", b.chapterIndex)
        .put("chapterTitle", b.chapterTitle)
        .put("blockIndex", b.blockIndex)
        .put("charOffset", b.charOffset)
        .put("snippet", b.snippet)
        .put("note", b.note ?: JSONObject.NULL)
        .put("createdAt", b.createdAt)

    private fun bookmarkFromJson(o: JSONObject): BookBookmarkEntity = BookBookmarkEntity(
        id = o.getLong("id"),
        animeId = o.getLong("animeId"),
        chapterIndex = o.getInt("chapterIndex"),
        chapterTitle = o.getString("chapterTitle"),
        blockIndex = o.optInt("blockIndex", 0),
        charOffset = o.optInt("charOffset", 0),
        snippet = o.getString("snippet"),
        note = o.optString("note").takeIf { !o.isNull("note") },
        createdAt = o.getString("createdAt"),
    )
}
