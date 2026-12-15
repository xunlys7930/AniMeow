package com.animeow.app.data.local

import java.util.Locale

const val SUBJECT_TYPE_ANIME = "anime"
const val SUBJECT_TYPE_BOOK = "book"
const val SUBJECT_TYPE_LIVE_ACTION = "live_action"
const val SUBJECT_TYPE_ALL = "all"

fun normalizeSubjectType(value: String?): String = when (value.normalizedSubjectTypeKey()) {
    SUBJECT_TYPE_BOOK, "manga", "novel" -> SUBJECT_TYPE_BOOK
    SUBJECT_TYPE_LIVE_ACTION -> SUBJECT_TYPE_LIVE_ACTION
    else -> SUBJECT_TYPE_ANIME
}

fun normalizeSubjectTypeFilter(value: String?): String = when (value.normalizedSubjectTypeKey()) {
    SUBJECT_TYPE_ALL -> SUBJECT_TYPE_ALL
    SUBJECT_TYPE_ANIME -> SUBJECT_TYPE_ANIME
    SUBJECT_TYPE_BOOK, "manga", "novel" -> SUBJECT_TYPE_BOOK
    SUBJECT_TYPE_LIVE_ACTION -> SUBJECT_TYPE_LIVE_ACTION
    else -> SUBJECT_TYPE_ALL
}

fun subjectTypeDisplayName(value: String?): String = when (normalizeSubjectType(value)) {
    SUBJECT_TYPE_BOOK -> "书籍"
    SUBJECT_TYPE_LIVE_ACTION -> "真人影视"
    else -> "动画"
}

internal fun String?.supportsPlayback(): Boolean =
    this == SUBJECT_TYPE_ANIME || this == SUBJECT_TYPE_LIVE_ACTION

fun String?.isBookSubjectType(): Boolean = normalizeSubjectType(this) == SUBJECT_TYPE_BOOK

fun AnimeEntity.withNormalizedSubjectType(): AnimeEntity = copy(
    subjectType = normalizeSubjectType(subjectType),
)

private fun String?.normalizedSubjectTypeKey(): String =
    orEmpty().trim().lowercase(Locale.ROOT)
