package com.animeow.app.data

import com.animeow.app.data.reader.BookReadingStateEntity
import com.animeow.app.data.local.sourceReferences
import com.animeow.app.data.local.encodeAnimeSourceReferences
import com.animeow.app.data.local.parseAnimeSourceReferences
import androidx.room.withTransaction
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.local.normalizeAnimeRatingGrade
import com.animeow.app.data.local.withNormalizedSubjectType
import java.time.Instant
import java.time.LocalTime
import com.animeow.app.data.diagnostics.OperationLogService

internal class LibraryMergeOperations(
    private val database: AniMeowDatabase,
    private val operationLog: OperationLogService?,
) {
    private val dao = database.libraryDao()

    suspend fun mergeAnimes(targetId: Long, sourceIds: Set<Long>, expected: List<AnimeEntity>? = null): AnimeMergeResult? {
        val duplicates = sourceIds.filterNot { it == targetId }
        if (duplicates.isEmpty()) return null
        val result = database.withTransaction {
            val items = dao.getAnimes(listOf(targetId) + duplicates)
            require(expected == null || items.toSet() == expected.toSet()) {
                "合并对象有变化，请重新核对资料"
            }
            val target = items.firstOrNull { it.id == targetId && it.deletedAt == null }
                ?: return@withTransaction null
            val sources = items.filter { it.id != targetId && it.deletedAt == null }.sortedBy { it.id }
            require(sources.size == duplicates.size) { "所选作品已发生变化，请重新选择后合并" }
            require(sources.all { normalizeSubjectType(it.subjectType) == normalizeSubjectType(target.subjectType) }) {
                "不同类型的作品不能合并为同一个条目"
            }
            require(sources.none { dao.rewatchEvents(it.id).isNotEmpty() }) {
                "待合并作品有独立重看记录，请将有记录的作品选为保留项。多份重看历史暂不能合并。"
            }
            val actualSourceIds = sources.map(AnimeEntity::id)
            val merged = mergeAnimeMetadata(target, sources).withNormalizedSubjectType()
            dao.updateAnime(merged)
            dao.copyAnimeTags(targetId, actualSourceIds)
            dao.copyAnimeCharacters(targetId, actualSourceIds)
            dao.fillMergedCharacterRoles(targetId, actualSourceIds)
            dao.fillMergedCharacterVoiceActors(targetId, actualSourceIds)
            dao.copyCharacterGroupWorks(targetId, actualSourceIds)
            dao.copyWatchRecords(targetId, actualSourceIds)
            dao.copyEpisodeDetails(targetId, actualSourceIds)
            mergeBookReadingData(targetId, actualSourceIds)
            dao.moveAnimesToTrash(actualSourceIds, Instant.now().toString())
            AnimeMergeResult(merged, actualSourceIds.toSet())
        }
        if (result != null) {
            operationLog?.record(
                "合并重复作品",
                "查重",
                mapOf("targetId" to targetId, "sourceCount" to result.sourceIds.size),
            )
        }
        return result
    }

    private suspend fun mergeBookReadingData(targetId: Long, sourceIds: List<Long>) {
        if (sourceIds.isEmpty()) return
        val bookDao = database.bookReadingDao()
        val states = bookDao.getStates(listOf(targetId) + sourceIds).associateBy { it.animeId }
        val target = states[targetId]
        val all = (listOf(targetId) + sourceIds).mapNotNull(states::get)
        val binding = target?.takeIf { it.hasLocalIdentity() }
            ?: all.filter { it.hasLocalIdentity() }.maxWithOrNull(
                compareBy<BookReadingStateEntity>({ it.hasLocalBook }, { it.progressPermille }, { it.chapterIndex }),
            )
        val compatible = all.filter { binding == null || binding.sameDocument(it) }
        if (all.any { it.animeId != targetId }) {
            // A paragraph index is only meaningful within one edition. Copy the entire
            // position from one record instead of taking independent maxima for each field.
            val position = compatible.maxWithOrNull(
                compareBy<BookReadingStateEntity>({ it.progressPermille }, { it.chapterIndex }, { it.blockIndex }, { it.charOffset }),
            ) ?: target ?: all.first()
            val linked = all.filter { it.hasLegadoLink }
            val link = target?.takeIf { it.hasLegadoLink } ?: linked.maxByOrNull { it.legadoChapterIndex ?: -1 }
            val remote = linked.filter { it.legadoBookUrl == link?.legadoBookUrl }
                .maxByOrNull { it.legadoChapterIndex ?: -1 } ?: target ?: position
            val local = binding ?: position
            val readable = compatible.firstOrNull { it.hasLocalBook } ?: local
            val mergedState = position.copy(
                animeId = targetId,
                localFileUri = readable.localFileUri,
                localFileName = readable.localFileName ?: local.localFileName,
                fileFormat = readable.fileFormat ?: local.fileFormat,
                fileFingerprint = local.fileFingerprint ?: readable.fileFingerprint,
                charsetName = readable.charsetName ?: local.charsetName,
                lastReadAt = compatible.mapNotNull { it.lastReadAt }.maxOrNull(),
                legadoBookUrl = link?.legadoBookUrl ?: remote.legadoBookUrl,
                legadoOriginName = link?.legadoOriginName ?: remote.legadoOriginName,
                legadoAuthor = link?.legadoAuthor ?: remote.legadoAuthor,
                legadoChapterIndex = remote.legadoChapterIndex,
                legadoChapterTitle = remote.legadoChapterTitle,
                legadoTotalChapters = remote.legadoTotalChapters,
                legadoLastReadAt = remote.legadoLastReadAt,
                syncProgressToMain = target?.syncProgressToMain ?: local.syncProgressToMain,
                updatedAt = Instant.now().toString(),
            )
            bookDao.upsertState(mergedState)
        }
        val compatibleIds = sourceIds.filter { id ->
            binding == null || states[id]?.let(binding::sameDocument) == true
        }
        if (compatibleIds.isEmpty()) return
        val existingBookmarks = bookDao.getBookmarks(targetId)
        val existingKeys = existingBookmarks.mapTo(mutableSetOf()) { it.copy(id = 0, animeId = targetId, createdAt = "") }
        val copiedBookmarks = bookDao.getBookmarksForAnimes(compatibleIds).mapNotNull { bookmark ->
            val copy = bookmark.copy(id = 0, animeId = targetId)
            if (!existingKeys.add(copy.copy(createdAt = ""))) null else copy
        }
        if (copiedBookmarks.isNotEmpty()) {
            bookDao.insertBookmarks(copiedBookmarks)
        }
    }

}

private fun BookReadingStateEntity.hasLocalIdentity() = hasLocalBook || !fileFingerprint.isNullOrBlank()

private fun BookReadingStateEntity.sameDocument(other: BookReadingStateEntity): Boolean = when {
    animeId == other.animeId -> true
    !fileFingerprint.isNullOrBlank() && !other.fileFingerprint.isNullOrBlank() ->
        fileFingerprint == other.fileFingerprint
    else -> hasLocalBook && localFileUri == other.localFileUri
}

internal fun mergeAnimeMetadata(
    target: AnimeEntity,
    sources: List<AnimeEntity>,
): AnimeEntity {
    val all = listOf(target) + sources
    require(all.map { normalizeSubjectType(it.subjectType) }.distinct().size == 1) { "不同类型的作品不能合并为同一个条目" }
    val progressWinner = all.maxWithOrNull(
        compareBy<AnimeEntity>(AnimeEntity::watchedEpisodes)
            .thenBy { mergeStatusPriority(it.status) }
            .thenBy(AnimeEntity::totalEpisodes),
    ) ?: target
    // Sources retain their identity in the trash, so only the target may own its unique DB key.
    // All other identities are stored as references for search, re-import detection and role lookup.
    val externalIdentity = target.takeIf(AnimeEntity::hasCompleteExternalIdentity)
    val externalUrl = externalIdentity?.let { owner ->
        owner.externalUrl?.trim()?.takeIf(String::isNotEmpty)
            ?: all.firstNotNullOfOrNull { candidate ->
                candidate.takeIf { it.hasSameExternalIdentity(owner) }
                    ?.externalUrl
                    ?.trim()
                    ?.takeIf(String::isNotEmpty)
            }
    }
    val targetGrade = normalizeAnimeRatingGrade(target.ratingGrade)
    val targetScore = target.rating?.takeIf { it in 1..100 }
    val sourceGrade = sources.firstNotNullOfOrNull { normalizeAnimeRatingGrade(it.ratingGrade) }
    val mergedGrade = when {
        targetGrade != null -> targetGrade
        targetScore != null -> null
        else -> sourceGrade
    }
    val mergedScore = when {
        targetGrade != null -> null
        targetScore != null -> targetScore
        sourceGrade != null -> null
        else -> sources.mapNotNull(AnimeEntity::rating).filter { it in 1..100 }.maxOrNull()
    }
    val reminder = all.firstNotNullOfOrNull(AnimeEntity::completeReminder)
    fun text(selector: (AnimeEntity) -> String?): String? =
        all.asSequence().mapNotNull(selector).firstOrNull { it.isNotBlank() }
    fun earliest(selector: (AnimeEntity) -> String?): String? =
        all.mapNotNull(selector).filter(String::isNotBlank).minOrNull()
    fun latest(selector: (AnimeEntity) -> String?): String? =
        all.mapNotNull(selector).filter(String::isNotBlank).maxOrNull()

    return normalizeCompletionProgress(target.copy(
        coverUrl = text(AnimeEntity::coverUrl),
        rating = mergedScore,
        ratingGrade = mergedGrade,
        funRatingTier = text(AnimeEntity::funRatingTier),
        review = mergeReviewText(all),
        memo = mergeMemoText(all),
        seriesId = target.seriesId ?: all.firstNotNullOfOrNull(AnimeEntity::seriesId),
        seriesRole = all.firstOrNull { it.seriesId != null && it.seriesId == (target.seriesId ?: all.firstNotNullOfOrNull(AnimeEntity::seriesId)) && it.seriesRole != null }?.seriesRole,
        status = progressWinner.status,
        createdAt = earliest(AnimeEntity::createdAt),
        airDate = earliest(AnimeEntity::airDate),
        studio = text(AnimeEntity::studio),
        voiceActors = text(AnimeEntity::voiceActors),
        coverOrientation = text(AnimeEntity::coverOrientation),
        sourceRatingJson = text(AnimeEntity::sourceRatingJson),
        bookReadVolumes = target.bookReadVolumes ?: sources.firstNotNullOfOrNull { it.bookReadVolumes },
        bookReadChapters = target.bookReadChapters ?: sources.firstNotNullOfOrNull { it.bookReadChapters },
        watchStartDate = earliest(AnimeEntity::watchStartDate),
        watchFinishDate = latest(AnimeEntity::watchFinishDate),
        watchedEpisodes = all.maxOf(AnimeEntity::watchedEpisodes),
        totalEpisodes = all.maxOf(AnimeEntity::totalEpisodes),
        tvEpisodes = all.maxOf(AnimeEntity::tvEpisodes),
        spEpisodes = all.maxOf(AnimeEntity::spEpisodes),
        reminderDay = reminder?.first,
        reminderTime = reminder?.second,
        broadcastDay = all.firstOrNull { it.broadcastDay in 1..7 }?.broadcastDay,
        broadcastTime = all.firstOrNull { it.broadcastDay in 1..7 }?.broadcastTime,
        pinnedAt = all.mapNotNull(AnimeEntity::pinnedAt).maxOrNull(),
        externalSource = externalIdentity?.externalSource ?: target.externalSource,
        externalId = externalIdentity?.externalId ?: target.externalId,
        externalUrl = externalUrl ?: if (externalIdentity == null) target.externalUrl else null,
        mergedSourcesJson = encodeAnimeSourceReferences(
            parseAnimeSourceReferences(target.mergedSourcesJson) + sources.flatMap { it.sourceReferences() },
        ),
        originalTitle = text(AnimeEntity::originalTitle),
        synopsis = all.mapNotNull(AnimeEntity::synopsis).filter(String::isNotBlank).maxByOrNull(String::length),
        mediaFormat = text(AnimeEntity::mediaFormat),
        deletedAt = null,
    ))
}

private fun mergeReviewText(items: List<AnimeEntity>): String? {
    val collected = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    items.forEach { anime ->
        val review = anime.review?.trim()?.takeIf(String::isNotBlank) ?: return@forEach
        if (!seen.add(review)) return@forEach
        collected += if (collected.isEmpty()) review else "《${anime.title}》的评价\n$review"
    }
    return collected.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
}

private fun mergeMemoText(items: List<AnimeEntity>): String? {
    val collected = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    items.forEach { anime ->
        val memo = com.animeow.app.data.local.normalizeAnimeMemo(anime.memo) ?: return@forEach
        if (!seen.add(memo)) return@forEach
        collected += if (collected.isEmpty()) memo else "《${anime.title}》的备注\n$memo"
    }
    return com.animeow.app.data.local.normalizeAnimeMemo(collected.takeIf { it.isNotEmpty() }?.joinToString("\n\n"))
}

private fun AnimeEntity.hasSameExternalIdentity(other: AnimeEntity): Boolean =
    externalSource?.trim()?.lowercase(java.util.Locale.ROOT) ==
        other.externalSource?.trim()?.lowercase(java.util.Locale.ROOT) &&
        externalId?.trim()?.lowercase(java.util.Locale.ROOT) ==
        other.externalId?.trim()?.lowercase(java.util.Locale.ROOT)

private fun AnimeEntity.completeReminder(): Pair<Int, String>? {
    val day = reminderDay?.takeIf { it in 1..7 } ?: return null
    val time = reminderTime?.trim()?.let { value ->
        runCatching { LocalTime.parse(value) }.getOrNull()
    } ?: return null
    return day to time.toString()
}

private fun mergeStatusPriority(status: String): Int = when (status) {
    "看完" -> 5
    "在看" -> 4
    "弃坑" -> 3
    "想看" -> 2
    "未看" -> 1
    else -> 2
}
