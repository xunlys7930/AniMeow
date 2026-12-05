package com.animeow.app.data.reader

import android.content.Context
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

internal data class RecentBookReading(
    val animeId: Long,
    val title: String,
    val description: String,
    val readAt: Instant?,
    val sortAt: Instant?,
    val hasFile: Boolean,
    val volumeId: Long? = null,
) {
    val key: String get() = volumeId?.let { "novelia/$it" } ?: "book/$animeId"
}

internal fun observeRecentBookReading(context: Context, limit: Int) =
    AniMeowDatabase.getInstance(context).let { database ->
        combine(
            database.bookReadingDao().observeRecentStates(limit),
            database.libraryDao().observeAnimes(),
            NoveliaLibrary(context, database).observeSavedVolumes(),
        ) { states, books, saved ->
            mergeRecentBookReading(states, books, saved, limit)
        }.flowOn(Dispatchers.IO)
    }

internal fun mergeRecentBookReading(
    states: List<BookReadingStateEntity>,
    books: List<AnimeEntity>,
    saved: List<SavedNoveliaVolume>,
    limit: Int,
): List<RecentBookReading> {
    val booksById = books.associateBy(AnimeEntity::id)
    val local = states.mapNotNull { state ->
        val book = booksById[state.animeId] ?: return@mapNotNull null
        val chapter = when {
            state.hasLocalBook -> "${state.fileFormat ?: "本地电子书"} · ${state.chapterTitle ?: "第 ${state.chapterIndex + 1} 章"}"
            state.hasLegadoLink -> "《开源阅读》 · ${state.legadoChapterTitle ?: "第 ${(state.legadoChapterIndex ?: 0) + 1} 章"}"
            else -> "查看书籍详情"
        }
        val readAt = parseReadingTime(state.lastReadAt) ?: parseReadingTime(state.legadoLastReadAt)
        RecentBookReading(book.id, book.title, chapter, readAt, readAt ?: parseReadingTime(state.updatedAt), state.hasLocalBook)
    }
    val novelia = saved.mapNotNull { entry ->
        val book = entry.book ?: return@mapNotNull null
        val volume = entry.volume
        val readAt = parseReadingTime(volume.lastReadAt) ?: return@mapNotNull null
        val chapter = volume.chapterTitle?.takeIf(String::isNotBlank) ?: "第 ${volume.chapterIndex + 1} 章"
        RecentBookReading(
            animeId = book.id,
            title = book.title,
            description = "${volume.title} · ${volume.editionLabel} · $chapter",
            readAt = readAt,
            sortAt = readAt,
            hasFile = entry.fileBytes != null,
            volumeId = volume.id,
        )
    }
    return (local + novelia).sortedByDescending(RecentBookReading::sortAt).take(limit)
}

private fun parseReadingTime(timestamp: String?): Instant? = try {
    timestamp?.let(Instant::parse)
} catch (_: DateTimeParseException) {
    null
}
