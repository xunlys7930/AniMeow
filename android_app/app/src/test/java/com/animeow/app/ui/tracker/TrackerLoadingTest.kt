package com.animeow.app.ui.tracker

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.data.preferences.TrackerSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class TrackerLoadingTest {
    private val rules = LibraryDisplayRules(BaseLibraryFilters("", "全部", LibrarySort.RECENT, false), AdvancedLibraryFilters(), TrackerSettings())

    @Test fun filmGroupsCombinePlatformAndTagsWithoutGuessingFromEpisodeCount() = runBlocking {
        val movie = AnimeEntity(id = 1, title = "电影", subjectType = "live_action", mediaFormat = "电影")
        val drama = movie.copy(id = 2, mediaFormat = "日剧")
        val unknown = movie.copy(id = 3, mediaFormat = null, totalEpisodes = 1)
        val anime = movie.copy(id = 4, subjectType = "anime")
        val tags = listOf(com.animeow.app.data.local.TagEntity(id = 8, name = "特撮"))
        suspend fun ids(group: FilmGroup): Set<Long> {
            val filter = rules.copy(advanced = AdvancedLibraryFilters(subjectType = "live_action"),
                filmGroup = group, filmTagIds = group.tagIds(tags))
            val loaded = trackerLibraryState(flowOf(listOf(movie, drama, unknown, anime)),
                flowOf(listOf(AnimeTagEntity(1, 8), AnimeTagEntity(2, 8), AnimeTagEntity(4, 8))),
                flowOf(emptyList()), flowOf(filter)).first()
            assertEquals(loaded.items.size, loaded.statusCounts["全部"])
            return loaded.items.flatMap { it.memberAnimeIds }.toSet()
        }
        assertEquals(setOf(1L, 2L, 3L), ids(FilmGroup.ALL))
        assertEquals(setOf(1L, 2L), ids(FilmGroup.TOKUSATSU))
        assertEquals(setOf(2L), ids(FilmGroup.SERIES))
        assertEquals(setOf(1L), ids(FilmGroup.MOVIE))
    }

    @Test fun tokusatsuRecoversOldImportsWithoutPersonalTags() = runBlocking {
        val drama = AnimeEntity(id = 1, title = "自定义标题", subjectType = "live_action", mediaFormat = "日剧",
            externalSource = "bangumi", externalId = "6016")
        val source = listOf(drama, drama.copy(id = 2, externalSource = "anilist"),
            drama.copy(id = 3, externalId = null, originalTitle = "仮面ライダー龍騎"),
            drama.copy(id = 4, externalId = null, title = "迪迦奥特曼"),
            drama.copy(id = 5, subjectType = "anime", title = "奥特曼"),
            drama.copy(id = 6, externalId = null, title = "半泽直树"),
            drama.copy(id = 7, externalId = null, title = "战队大作战"))
        val filter = rules.copy(advanced = AdvancedLibraryFilters(subjectType = "live_action"),
            filmGroup = FilmGroup.TOKUSATSU, tokusatsuIds = setOf("6016"))
        val result = trackerLibraryState(flowOf(source), flowOf(emptyList()), flowOf(emptyList()), flowOf(filter)).first()
        assertEquals(setOf(1L, 3L, 4L), result.items.flatMap { it.memberAnimeIds }.toSet())
        assertEquals(3, result.statusCounts["全部"])
    }

    @Test fun liveActionSearchDoesNotBringBackAnimationOnlySeries() = runBlocking {
        val film = AnimeEntity(id = 1, title = "电影", subjectType = "live_action", seriesId = 7)
        val animation = film.copy(id = 2, title = "动画", subjectType = "anime")
        val search = rules.copy(filters = rules.filters.copy(query = "同名"),
            advanced = AdvancedLibraryFilters(subjectType = "live_action"),
            settings = TrackerSettings(groupSeriesOnHome = true))
        val rows = trackerLibraryState(flowOf(listOf(film, animation, animation.copy(id = 3, seriesId = 8))),
            flowOf(emptyList()), flowOf(listOf(SeriesEntity(id = 7, name = "同名系列"), SeriesEntity(id = 8, name = "同名动画"))),
            flowOf(search)).first()
        assertEquals(setOf(1L), rows.items.single().memberAnimeIds)
    }

    @Test fun countsAndPlaybackRespectCollectionEvenWhenEmpty() = runBlocking {
        val animation = AnimeEntity(id = 1, title = "动画", status = "在看")
        val live = animation.copy(id = 2, title = "电影", subjectType = "live_action", status = "看完")
        suspend fun load(type: String, works: List<AnimeEntity>) = trackerLibraryState(
            flowOf(works), flowOf(emptyList()), flowOf(emptyList()),
            flowOf(rules.copy(advanced = AdvancedLibraryFilters(subjectType = type))),
        ).first()
        assertEquals(mapOf("全部" to 0), load("live_action", listOf(animation)).statusCounts)
        val mixed = listOf(animation, live)
        assertEquals(mapOf("全部" to 1, "看完" to 1), load("live_action", mixed).statusCounts)
        assertEquals(mapOf("全部" to 1, "在看" to 1), load("anime", mixed).statusCounts)
        assertEquals(2, load("all", mixed).statusCounts["全部"])
        assertTrue(showsPlaybackHistory("all"))
        assertTrue(showsPlaybackHistory("anime"))
        assertTrue(showsPlaybackHistory("live_action"))
        assertFalse(showsPlaybackHistory("book"))
    }

    @Test fun startupWaitsForDatabaseAndSavedFiltersWithoutPublishingAnEmptyLibrary() = runBlocking {
        val animes = MutableSharedFlow<List<AnimeEntity>>(replay = 1)
        val tags = MutableSharedFlow<List<AnimeTagEntity>>(replay = 1)
        val series = MutableSharedFlow<List<SeriesEntity>>(replay = 1)
        val filters = MutableSharedFlow<LibraryDisplayRules>(replay = 1)
        val first = async { trackerLibraryState(animes, tags, series, filters).first() }
        animes.emit(listOf(AnimeEntity(id = 1, title = "已保存的作品", status = "在看")))
        tags.emit(emptyList())
        yield()
        assertFalse(first.isCompleted)
        series.emit(emptyList())
        yield()
        assertFalse(first.isCompleted)
        filters.emit(rules)
        val loaded = withTimeout(2_000) { first.await() }
        assertFalse(loaded.isLoading)
        assertEquals("已保存的作品", loaded.items.single().title)
    }

    @Test fun anActuallyEmptyDatabaseCanFinishLoading() = runBlocking {
        val loaded = trackerLibraryState(flowOf(emptyList()), flowOf(emptyList()), flowOf(emptyList()), flowOf(rules)).first()
        assertFalse(loaded.isLoading)
        assertTrue(loaded.items.isEmpty())
    }

    @Test fun firstDisplayUsesSavedFiltersAndSeriesTogether() = runBlocking {
        val watching = AnimeEntity(id = 1, title = "第一季", status = "在看", seriesId = 2)
        val completed = watching.copy(id = 3, title = "第二季", status = "看完")
        val loaded = trackerLibraryState(flowOf(listOf(watching, completed)), flowOf(emptyList()),
            flowOf(listOf(SeriesEntity(id = 2, name = "已保存系列"))),
            flowOf(rules.copy(filters = rules.filters.copy(status = "在看")))).first()
        assertFalse(loaded.isLoading)
        assertEquals(setOf(1L), loaded.items.flatMap { it.memberAnimeIds }.toSet())
    }
}
