package com.animeow.app.data

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.local.normalizeAnimeRatingGrade
import com.animeow.app.data.remote.BangumiCollectionItem
import com.animeow.app.data.remote.RemoteAnime
import com.animeow.app.data.remote.RemoteCatalogSource
import com.animeow.app.data.remote.publicRating
import com.animeow.app.data.remote.sourceRatingSnapshot
import java.util.Locale

enum class BangumiImportConflictStrategy(
    val displayName: String,
    val description: String,
) {
    PREFER_MINE(
        displayName = "采用本人收藏",
        description = "同一编号的作品将采用本人状态、非空短评及已勾选的有效评分，覆盖原感想和评分。清空或回退请用对比并合并收藏。",
    ),
    SKIP(
        displayName = "跳过已有",
        description = "只新增资料库中不存在的作品，现有条目保持不变",
    ),
    MERGE(
        displayName = "安全合并",
        description = "合并状态、进度与标签，同时保留本地封面和自定义内容",
    ),
}

enum class BangumiImportMatchKind(val displayName: String) {
    NEW("新增"),
    EXTERNAL_ID("Bangumi ID 已存在"),
    TITLE("同名条目"),
    TRASHED("回收站中"),
}

data class BangumiImportCandidate(
    val item: BangumiCollectionItem,
    val matchKind: BangumiImportMatchKind,
    val existingAnimeId: Long? = null,
    val existingTitle: String? = null,
) {
    val isDuplicate: Boolean get() = matchKind != BangumiImportMatchKind.NEW
}

data class BangumiImportSummary(
    val addedCount: Int,
    val mergedCount: Int,
    val restoredCount: Int,
    val skippedCount: Int,
    val importedTagCount: Int,
) {
    val changedCount: Int get() = addedCount + mergedCount + restoredCount
}

internal fun buildBangumiImportCandidates(
    items: List<BangumiCollectionItem>,
    existingAnimes: List<AnimeEntity>,
): List<BangumiImportCandidate> {
    val externalMatches = existingAnimes.asSequence()
        .filter { it.externalSource.equals(BANGUMI_SOURCE, ignoreCase = true) && !it.externalId.isNullOrBlank() }
        .groupBy { it.externalId.orEmpty() }
        .mapValues { (_, matches) ->
            matches.filter { it.deletedAt == null }.maxByOrNull(AnimeEntity::id)
                ?: matches.maxBy(AnimeEntity::id)
        }
    val activeTitleMatches = buildMap<String, AnimeEntity> {
        existingAnimes.asSequence().filter {
            it.deletedAt == null && !(it.externalSource.equals(BANGUMI_SOURCE, ignoreCase = true) && !it.externalId.isNullOrBlank())
        }.sortedByDescending(AnimeEntity::id).forEach { anime ->
            animeMatchKeys(anime).forEach { key -> putIfAbsent("${normalizeSubjectType(anime.subjectType)}:$key", anime) }
        }
    }

    return items.distinctBy(BangumiCollectionItem::subjectId).map { item ->
        val external = externalMatches[item.subjectId.toString()]
        if (external != null) {
            BangumiImportCandidate(
                item = item,
                matchKind = if (external.deletedAt == null) {
                    BangumiImportMatchKind.EXTERNAL_ID
                } else {
                    BangumiImportMatchKind.TRASHED
                },
                existingAnimeId = external.id,
                existingTitle = external.title,
            )
        } else {
            val titleMatch = collectionMatchKeys(item).firstNotNullOfOrNull { activeTitleMatches["${item.subjectType}:$it"] }
            BangumiImportCandidate(
                item = item,
                matchKind = if (titleMatch == null) BangumiImportMatchKind.NEW else BangumiImportMatchKind.TITLE,
                existingAnimeId = titleMatch?.id,
                existingTitle = titleMatch?.title,
            )
        }
    }
}

internal fun BangumiCollectionItem.toAnimeEntity(
    createdAt: String,
    importOwnRating: Boolean = false,
): AnimeEntity = normalizeCompletionProgress(AnimeEntity(
    title = title,
    coverUrl = coverUrl,
    status = status,
    rating = userRate?.takeIf { importOwnRating && it in 1..10 }?.times(10),
    review = comment?.trim()?.takeIf(String::isNotEmpty),
    createdAt = createdAt,
    airDate = airDate,
    watchedEpisodes = cappedWatchedEpisodes,
    totalEpisodes = totalEpisodes,
    tvEpisodes = totalEpisodes,
    subjectType = subjectType,
    externalSource = BANGUMI_SOURCE,
    externalId = subjectId.toString(),
    externalUrl = "https://bgm.tv/subject/$subjectId",
    sourceRatingJson = RemoteAnime(
        source = RemoteCatalogSource.BANGUMI,
        id = subjectId.toString(),
        title = title,
        score = subjectScore?.takeIf { it > 0.0 && it <= 10.0 },
        ratingCount = subjectRatingCount,
        sourceRank = subjectRank,
    ).sourceRatingSnapshot(),
    originalTitle = originalTitle.takeUnless { it.equals(title, ignoreCase = true) },
    synopsis = summary,
    mediaFormat = format,
))

internal fun mergeBangumiCollection(
    existing: AnimeEntity,
    item: BangumiCollectionItem,
    now: String,
    importOwnRating: Boolean = false,
    preferMine: Boolean = false,
): AnimeEntity {
    val imported = item.toAnimeEntity(existing.createdAt ?: now, importOwnRating)

    val mergedStatus = when {
        imported.watchedEpisodes > existing.watchedEpisodes -> imported.status
        imported.watchedEpisodes < existing.watchedEpisodes -> existing.status
        statusPriority(imported.status) > statusPriority(existing.status) -> imported.status
        else -> existing.status
    }
    val sameBangumiItem = existing.externalSource.equals(BANGUMI_SOURCE, ignoreCase = true) &&
        existing.externalId == item.subjectId.toString()
    val existingHasCompleteIdentity = !existing.externalSource.isNullOrBlank() && !existing.externalId.isNullOrBlank()
    val useImportedIdentity = !existingHasCompleteIdentity
    val replace = preferMine && sameBangumiItem
    val replaceRating = replace && imported.rating != null
    val existingGrade = normalizeAnimeRatingGrade(existing.ratingGrade).takeUnless { replaceRating }

    return normalizeCompletionProgress(existing.copy(
        coverUrl = existing.coverUrl?.takeIf(String::isNotBlank) ?: imported.coverUrl,
        status = if (replace || sameBangumiItem && imported.status == "看完") imported.status else mergedStatus,
        rating = when {
            replaceRating -> imported.rating
            existingGrade != null -> null
            sameBangumiItem || useImportedIdentity -> existing.rating ?: imported.rating
            else -> existing.rating
        },
        ratingGrade = existingGrade,
        sourceRatingJson = when {
            useImportedIdentity -> imported.sourceRatingJson ?: existing.sourceRatingJson
            sameBangumiItem -> fillBangumiRatingDetails(existing, imported, item)
            else -> existing.sourceRatingJson
        },
        review = if (replace && !imported.review.isNullOrBlank()) imported.review else mergeBangumiReview(existing.review, imported.review),
        createdAt = existing.createdAt ?: now,
        airDate = existing.airDate?.takeIf(String::isNotBlank) ?: imported.airDate,
        watchedEpisodes = maxOf(existing.watchedEpisodes, imported.watchedEpisodes),
        totalEpisodes = maxOf(existing.totalEpisodes, imported.totalEpisodes),
        tvEpisodes = maxOf(existing.tvEpisodes, imported.tvEpisodes),
        subjectType = if (sameBangumiItem || useImportedIdentity) imported.subjectType else existing.subjectType,
        deletedAt = null,
        externalSource = if (useImportedIdentity) imported.externalSource else existing.externalSource,
        externalId = if (useImportedIdentity) imported.externalId else existing.externalId,
        externalUrl = when {
            useImportedIdentity -> imported.externalUrl
            sameBangumiItem && existing.externalUrl.isNullOrBlank() -> imported.externalUrl
            else -> existing.externalUrl
        },
        originalTitle = existing.originalTitle?.takeIf(String::isNotBlank) ?: imported.originalTitle,
        synopsis = existing.synopsis?.takeIf(String::isNotBlank) ?: imported.synopsis,
        mediaFormat = existing.mediaFormat?.takeIf(String::isNotBlank) ?: imported.mediaFormat,
    ))
}

private fun fillBangumiRatingDetails(existing: AnimeEntity, imported: AnimeEntity, item: BangumiCollectionItem): String? {
    val incoming = imported.sourceRatingJson ?: return existing.sourceRatingJson
    val current = existing.publicRating()?.takeIf {
        it.optString("source") == BANGUMI_SOURCE && it.optString("id") == existing.externalId
    } ?: return incoming
    if (current.optDouble("score").let { !(it > 0.0 && it <= 10.0) }) {
        item.subjectScore?.takeIf { it > 0.0 && it <= 10.0 }?.let { current.put("score", it) }
    }
    if (current.isNull("count")) item.subjectRatingCount?.let { current.put("count", it) }
    if (current.isNull("rank")) item.subjectRank?.let { current.put("rank", it) }
    return current.toString()
}

internal fun mergeBangumiReview(existing: String?, imported: String?): String? {
    return existing?.takeIf(String::isNotBlank) ?: imported?.trim()?.takeIf(String::isNotEmpty)
}

internal fun collectionMatchKeys(item: BangumiCollectionItem): List<String> = listOf(
    item.title,
    item.originalTitle,
).map(::normalizedBangumiTitle).filter(String::isNotEmpty).distinct()

private fun animeMatchKeys(anime: AnimeEntity): List<String> = listOfNotNull(
    anime.title,
    anime.originalTitle,
).map(::normalizedBangumiTitle).filter(String::isNotEmpty).distinct()

internal fun normalizedBangumiTitle(value: String): String = value
    .trim()
    .lowercase(Locale.ROOT)
    .replace(Regex("[\\s　]+"), "")

private fun statusPriority(status: String): Int = when (status) {
    "看完" -> 5
    "在看" -> 4
    "弃坑" -> 3
    "想看" -> 2
    "未看" -> 1
    else -> 0
}

internal const val BANGUMI_SOURCE = "bangumi"
