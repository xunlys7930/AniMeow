package com.animeow.app.ui.statistics

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.TagEntity
import com.animeow.app.ui.theme.StatisticsMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatisticsDrilldownTest {
    @Test
    fun detailCountsFollowLibraryRemovalRestoreAndLegacyBookTypes() {
        val rows = (1L..86L).map { id ->
            val type = when (id) {
                in 1L..71L -> "anime"
                72L -> "manga"
                73L -> "novel"
                in 74L..82L -> "book"
                else -> "live_action"
            }
            AnimeEntity(id = id, title = "作品$id", subjectType = type)
        }
        val removed = rows.dropLast(1) + rows.last().copy(deletedAt = "2026-12-13")
        for (source in listOf(rows, removed, rows)) {
            val active = source.filter { it.deletedAt == null }
            val state = calculateStatistics(active, emptyList(), emptyList(), emptyList())
            val expected = mapOf(
                StatisticsMetric.TOTAL to state.totalAnime,
                StatisticsMetric.ANIME to state.animeCount,
                StatisticsMetric.BOOK to state.bookCount,
                StatisticsMetric.LIVE_ACTION to state.liveActionCount,
            )
            assertEquals(expected.keys, statisticsLibraryTypes.keys)
            for ((metric, count) in expected) {
                assertEquals(count, statisticsLibraryItems(source, metric).size)
            }
            assertEquals(active.map { it.id }, statisticsLibraryItems(source, StatisticsMetric.TOTAL).map { it.id })
            assertEquals((72L..82L).toList(), statisticsLibraryItems(source, StatisticsMetric.BOOK).map { it.id })
        }
    }

    @Test
    fun progressSortKeepsUnknownTotalsAfterRatiosAndLabelsBooksInChapters() {
        val unknown = AnimeEntity(id = 1, title = "连载", watchedEpisodes = 2)
        val done = AnimeEntity(id = 2, title = "完结", watchedEpisodes = 12, totalEpisodes = 12)
        val book = AnimeEntity(id = 3, title = "漫画", watchedEpisodes = 1, totalEpisodes = 4, subjectType = "manga")
        val ongoing = unknown.copy(id = 4, watchedEpisodes = 20)
        val sorted = filterStatusAnime(listOf(unknown, book, ongoing, done), "", StatusCollectionSort.PROGRESS)
        assertEquals(listOf(2L, 3L, 4L, 1L), sorted.map { it.id })
        assertEquals("1/4 话", statisticsProgressLabel(book))
        assertEquals("2/? 集", statisticsProgressLabel(unknown))
        assertNull(statisticsProgressLabel(unknown.copy(watchedEpisodes = 0)))
    }

    @Test
    fun unratedWorksDoNotInflateTheSampleAndTagsCanOverlap() {
        val state = calculateStatistics(
            listOf(AnimeEntity(id = 1, title = "甲", rating = 90), AnimeEntity(id = 2, title = "乙"), AnimeEntity(id = 3, title = "丙")),
            listOf(TagEntity(1, "奇幻"), TagEntity(2, "旅行")),
            listOf(AnimeTagEntity(1, 1), AnimeTagEntity(1, 2), AnimeTagEntity(2, 1)),
            emptyList(),
        )
        assertEquals(9.0, state.averageRating!!, 0.001)
        assertEquals(1, state.ratingCounts.sumOf { it.count })
        assertEquals(listOf(2, 1), state.tagCounts.map { it.count })
    }
}
