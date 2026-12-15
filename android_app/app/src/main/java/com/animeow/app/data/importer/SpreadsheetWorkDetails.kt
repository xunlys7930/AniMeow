package com.animeow.app.data.importer

import com.animeow.app.data.importer.SpreadsheetField.*
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.animeRatingCompactLabel
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.local.normalizeAnimeRatingGrade
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.local.parseAnimeRatingInput
import com.animeow.app.data.local.subjectTypeDisplayName
import com.animeow.app.data.media.ANIMEOW_COVER_MARKER
import com.animeow.app.data.media.resolveExistingLocalCoverFile
import com.animeow.app.data.remote.RemoteAnime
import com.animeow.app.data.remote.RemoteCatalogSource
import com.animeow.app.data.remote.bangumiPublicScore
import com.animeow.app.data.remote.publicRating
import com.animeow.app.data.remote.sourceRatingSnapshot
import java.io.File
import java.net.URI
import java.time.Instant
import java.util.Locale

private val workDetailFields = setOf(
    TYPE, ORIGINAL_TITLE, COVER, RATING, BANGUMI_ID, BANGUMI_SCORE, SYNOPSIS, MEMO,
    AIR_DATE, FORMAT, START_DATE, FINISH_DATE, BOOK_VOLUMES, BOOK_CHAPTERS,
)
internal val spreadsheetNumericFields = setOf(WATCHED, TOTAL, RATING, BANGUMI_SCORE, BOOK_VOLUMES, BOOK_CHAPTERS)

internal fun suggestSpreadsheetMapping(headers: List<String>): Map<SpreadsheetField, Int> = buildMap {
    val fields = SpreadsheetField.entries
    val names = fields.associateWith { field ->
        (field.aliases + field.displayName).map { it.trim().lowercase(Locale.ROOT) }
    }
    val normalizedHeaders = headers.map { it.trim().lowercase(Locale.ROOT) }
    val used = mutableSetOf<Int>()
    for (field in fields) {
        val index = normalizedHeaders.indexOfFirst { it in names.getValue(field) }
        if (index >= 0 && used.add(index)) put(field, index)
    }
    for (field in fields.takeWhile { it != TYPE }) {
        if (field in this) continue
        val index = normalizedHeaders.indices.firstOrNull { index ->
            index !in used && names.getValue(field).any { alias -> normalizedHeaders[index].contains(alias) }
        } ?: continue
        used += index
        put(field, index)
    }
}

internal fun parseSpreadsheetWorkDetails(
    row: List<String>,
    mapping: Map<SpreadsheetField, Int>,
    coversRoot: File,
): Map<SpreadsheetField, String?> = buildMap {
    for (field in workDetailFields) {
        val column = mapping[field] ?: continue
        val raw = row.getOrNull(column)?.trim()?.takeIf(String::isNotEmpty)
        val value = when (field) {
            TYPE -> when (raw) {
                "书籍", "漫画", "小说", "轻小说" -> "book"
                "动画", "番剧" -> "anime"
                null -> null
                else -> normalizeSubjectType(raw)
            }
            COVER -> if (raw == null) null else spreadsheetCoverReference(raw, coversRoot) ?: continue
            RATING -> raw?.let { normalizeAnimeRatingGrade(it) ?: spreadsheetScore(it, field)?.toString() }
            BANGUMI_SCORE -> raw?.let { spreadsheetScore(it, field)?.toString() }
            BANGUMI_ID -> raw?.let {
                requireNotNull(it.toLongOrNull()?.takeIf { id -> id > 0 }) { "Bangumi 条目编号无效" }.toString()
            }
            BOOK_VOLUMES, BOOK_CHAPTERS -> raw?.let {
                val count = it.toDoubleOrNull()
                require(count != null && count >= 0 && count <= Int.MAX_VALUE && count % 1 == 0.0) {
                    "${field.displayName}必须为非负整数"
                }
                count.toInt().toString()
            }
            else -> raw
        }
        put(field, value)
    }
}

internal fun spreadsheetExportRow(
    work: AnimeEntity,
    tags: List<String>,
    coversRoot: File,
): List<String> = SpreadsheetField.entries.map { field ->
    when (field) {
        TITLE -> work.title
        STATUS -> work.status
        WATCHED -> work.watchedEpisodes.toString()
        TOTAL -> work.totalEpisodes.toString()
        REVIEW -> work.review
        TAGS -> tags.joinToString(",")
        STUDIO -> work.studio
        TYPE -> subjectTypeDisplayName(work.subjectType)
        ORIGINAL_TITLE -> work.originalTitle
        COVER -> work.coverUrl?.let { spreadsheetCoverReference(it, coversRoot) }
        RATING -> animeRatingCompactLabel(work)
        BANGUMI_ID -> work.spreadsheetBangumiId()
        BANGUMI_SCORE -> work.bangumiPublicScore()?.takeIf {
            work.spreadsheetBangumiId() != null && work.publicRating()?.optString("id") == work.externalId
        }?.toString()
        SYNOPSIS -> work.synopsis
        MEMO -> work.memo
        AIR_DATE -> work.airDate
        FORMAT -> work.mediaFormat
        START_DATE -> work.watchStartDate
        FINISH_DATE -> work.watchFinishDate
        BOOK_VOLUMES -> work.bookReadVolumes?.toString()
        BOOK_CHAPTERS -> work.bookReadChapters?.toString()
    }.orEmpty()
}

internal fun AnimeEntity.withSpreadsheetDetails(details: Map<SpreadsheetField, String?>, overwrite: Boolean): AnimeEntity {
    if (details.isEmpty()) return this
    fun text(field: SpreadsheetField, current: String?): String? = when {
        field !in details -> current
        overwrite -> details[field]
        else -> current?.takeIf(String::isNotBlank) ?: details[field]
    }
    fun progress(field: SpreadsheetField, current: Int?): Int? {
        if (field !in details || !subjectType.isBookSubjectType()) return current
        val incoming = details[field]?.toIntOrNull()
        return if (overwrite) incoming else listOfNotNull(current, incoming).maxOrNull()
    }

    val applyRating = RATING in details && (overwrite || animeRatingCompactLabel(this).isEmpty())
    val importedRating = details[RATING]
    val attachBangumi = externalId.isNullOrBlank() && details[BANGUMI_ID] != null
    val work = copy(
        coverUrl = text(COVER, coverUrl),
        rating = if (applyRating) importedRating?.let(::parseAnimeRatingInput) else rating,
        ratingGrade = if (applyRating) normalizeAnimeRatingGrade(importedRating) else ratingGrade,
        originalTitle = text(ORIGINAL_TITLE, originalTitle),
        synopsis = text(SYNOPSIS, synopsis),
        memo = text(MEMO, memo),
        airDate = text(AIR_DATE, airDate),
        mediaFormat = text(FORMAT, mediaFormat),
        watchStartDate = text(START_DATE, watchStartDate),
        watchFinishDate = text(FINISH_DATE, watchFinishDate),
        bookReadVolumes = progress(BOOK_VOLUMES, bookReadVolumes),
        bookReadChapters = progress(BOOK_CHAPTERS, bookReadChapters),
        externalSource = if (attachBangumi) RemoteCatalogSource.BANGUMI.storageKey else externalSource,
        externalId = if (attachBangumi) details[BANGUMI_ID] else externalId,
        externalUrl = if (attachBangumi) "https://bgm.tv/subject/${details[BANGUMI_ID]}" else externalUrl,
    )
    val score = details[BANGUMI_SCORE]?.toDoubleOrNull() ?: return work
    val id = work.externalId?.takeIf { work.spreadsheetBangumiId() != null } ?: return work
    if (!overwrite && work.bangumiPublicScore() != null) return work
    val snapshot = work.publicRating()?.takeIf {
        it.optString("source") == RemoteCatalogSource.BANGUMI.storageKey && it.optString("id") == id
    }?.put("score", score)?.put("updatedAt", Instant.now().toString())?.toString()
        ?: RemoteAnime(RemoteCatalogSource.BANGUMI, id, work.title, score = score).sourceRatingSnapshot()
    return work.copy(sourceRatingJson = snapshot)
}

internal fun AnimeEntity.spreadsheetBangumiId(): String? =
    externalId?.trim()?.toLongOrNull()?.takeIf { externalSource.equals("bangumi", true) && it > 0 }?.toString()

private fun spreadsheetScore(value: String, field: SpreadsheetField): Double? {
    val score = value.replace('，', '.').toDoubleOrNull()
    require(score != null && score in 0.0..10.0) { "${field.displayName}必须为 0 至 10 分" }
    return score.takeIf { it > 0 }
}

private fun spreadsheetCoverReference(value: String, coversRoot: File): String? {
    if (value.startsWith(ANIMEOW_COVER_MARKER)) {
        val relative = value.removePrefix(ANIMEOW_COVER_MARKER)
        return value.takeIf { resolveExistingLocalCoverFile(coversRoot, relative) != null }
    }
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && uri.host != null && uri.userInfo == null) {
        return value
    }
    if (uri.scheme != "file") return null
    val relative = runCatching { File(uri).canonicalFile.toPath().let { path ->
        val root = coversRoot.canonicalFile.toPath()
        root.relativize(path).toString().replace(File.separatorChar, '/').takeIf { path.startsWith(root) }
    } }.getOrNull() ?: return null
    return (ANIMEOW_COVER_MARKER + relative).takeIf { resolveExistingLocalCoverFile(coversRoot, relative) != null }
}
