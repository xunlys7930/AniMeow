package com.animeow.app.data

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.WatchRecordEntity
import com.animeow.app.data.local.watchRecordDate
import java.time.LocalDate

internal data class EpisodeBackfill(val before: AnimeEntity, val after: AnimeEntity, val records: List<WatchRecordEntity>)

internal fun validEpisodeBackfill(first: Int, last: Int, total: Int): Boolean =
    first > 0 && last >= first && (total <= 0 || last <= total) && last - first < 500

internal fun missingEpisodeRecords(
    anime: AnimeEntity,
    date: LocalDate,
    episodes: IntRange,
    existing: List<WatchRecordEntity>,
): List<WatchRecordEntity> {
    val recorded = existing.filter { watchRecordDate(it.recordDate) == date }.mapTo(hashSetOf()) { it.episode }
    val connectsToProgress = episodes.first.toLong() <= anime.watchedEpisodes.toLong() + 1
    return episodes.filterNot(recorded::contains).map { episode ->
        WatchRecordEntity(
            animeId = anime.id,
            episode = episode,
            status = if (episode == anime.totalEpisodes && connectsToProgress) "completed" else "watched",
            recordDate = date.toString(),
        )
    }
}

internal fun advanceEpisodeProgress(
    anime: AnimeEntity,
    current: Int,
    date: LocalDate,
    autoCompleteStatus: Boolean,
    completionStatus: String,
): AnimeEntity {
    val reachedEnd = anime.totalEpisodes > 0 && current >= anime.totalEpisodes
    val nextStatus = when {
        autoCompleteStatus && reachedEnd -> completionStatus
        anime.status.trim() in setOf("想看", "未看") -> "在看"
        else -> anime.status
    }
    val nextStartDate = anime.watchStartDate?.takeIf(String::isNotBlank)
        ?: date.toString().takeIf { anime.watchedEpisodes == 0 }
    val nextFinishDate = if (autoCompleteStatus && reachedEnd) {
        date.toString()
    } else {
        anime.watchFinishDate
    }
    val now = System.currentTimeMillis()
    val nextStatusChangedAt = if (nextStatus != anime.status) now else anime.statusChangedAt
    return anime.copy(
        watchedEpisodes = current,
        status = nextStatus,
        statusChangedAt = nextStatusChangedAt,
        updatedAt = now,
        watchFinishDate = nextFinishDate,
        watchStartDate = nextStartDate,
    )
}
