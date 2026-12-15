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
    val volumeLabel: String? = null,
) {
    val key: String get() = volumeId?.let { "novelia/$it" } ?: "book/$animeId"
}

private val volumeNumber = Regex("""第?\s*[0-9０-９一二三四五六七八九十百零〇]+(?:[.．][0-9０-９]+)?\s*[卷巻册]|vol\.?\s*\d+(?:\.\d+)?""", RegexOption.IGNORE_CASE)

internal fun NoveliaVolume.displayVolumeLabel(): String {
    val short = volumeNumber.find(title)?.value?.trim() ?: title
    return listOf(short, editionLabel).filter(String::isNotBlank).joinToString(" · ")
}

internal fun NoveliaVolume.readingChapter(): String = when (val name = chapterTitle?.trim()) {
    null, "" -> "第 ${chapterIndex + 1} 章"
    else -> when (name.lowercase()) {
        "cover" -> "封面"
        "start" -> "正文起点"
        else -> name
    }
}

internal fun observeRecentBookReading(context: Context, limit: Int) =
    AniMeowDatabase.getInstance(context).let { database ->
        val library = NoveliaLibrary(context, database)
        combine(
            database.bookReadingDao().observeRecentStates(limit),
            database.libraryDao().observeAnimes(),
            library.observeSavedVolumes(),
        ) { states, books, saved ->
            val recent = mergeRecentBookReading(states, books, saved, limit)
            verifyRecentVolumes(recent, saved, library)
        }.flowOn(Dispatchers.IO)
    }

// Only entries that offer a direct reader action need a local integrity check.
internal suspend fun verifyRecentVolumes(
    recent: List<RecentBookReading>,
    saved: List<SavedNoveliaVolume>,
    library: NoveliaLibrary,
): List<RecentBookReading> {
    val ids = recent.mapNotNullTo(hashSetOf()) { if (it.hasFile) it.volumeId else null }
    if (ids.isEmpty()) return recent
    val readable = library.readableVolumeIds(saved.mapNotNull { entry -> entry.volume.takeIf { it.id in ids } })
    return recent.map { entry ->
        if (entry.volumeId in ids && entry.volumeId !in readable) entry.copy(hasFile = false) else entry
    }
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
        val chapter = volume.readingChapter()
        RecentBookReading(
            animeId = book.id,
            title = book.title,
            description = "${volume.displayVolumeLabel()} · $chapter",
            readAt = readAt,
            sortAt = readAt,
            hasFile = entry.fileBytes != null,
            volumeId = volume.id,
            volumeLabel = volume.displayVolumeLabel(),
        )
    }
    return (local + novelia).sortedByDescending(RecentBookReading::sortAt).take(limit)
}

private fun parseReadingTime(timestamp: String?): Instant? = try {
    timestamp?.let(Instant::parse)
} catch (_: DateTimeParseException) {
    null
}
