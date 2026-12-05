package com.animeow.app.data.agent.model

import com.animeow.app.data.local.AnimeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectiveProgressTest {
    @Test
    fun animeUsesEpisodeUnitAndUnknownTotalFlag() {
        val ongoing = AnimeEntity(
            id = 1L,
            title = "葬送的芙莉莲",
            subjectType = "anime",
            status = "在看",
            watchedEpisodes = 14,
            totalEpisodes = 0,
        )
        val result = resolveEffectiveAnimeProgress(ongoing)
        assertEquals(14, result.current)
        assertEquals("集", result.unit)
        assertTrue(result.totalUnknown)
        assertTrue(result.isInProgress)
        assertEquals("已看 14 集（总集数未知）", result.displayText)
    }

    @Test
    fun bookPrefersVolumeWhenVolumesPresentOrLightNovel() {
        val lightNovel = AnimeEntity(
            id = 2L,
            title = "狼与香辛料",
            subjectType = "book",
            mediaFormat = "轻小说",
            status = "在读",
            watchedEpisodes = 12,
            totalEpisodes = 24,
            bookReadVolumes = 5,
            bookReadChapters = 30,
        )
        val result = resolveEffectiveAnimeProgress(lightNovel, listOf("轻小说", "奇幻"))
        assertEquals(5, result.current)
        assertEquals("卷", result.unit)
        assertFalse(result.totalUnknown)
        assertTrue(result.displayText.contains("5 / 24 卷"))
        assertTrue(result.displayText.contains("第 30 话"))
    }

    @Test
    fun bookPrefersChapterWhenMangaTagAndFormat() {
        val manga = AnimeEntity(
            id = 3L,
            title = "迷宫饭",
            subjectType = "book",
            mediaFormat = "漫画",
            status = "已完成",
            watchedEpisodes = 97,
            totalEpisodes = 97,
            bookReadVolumes = 14,
            bookReadChapters = 97,
        )
        val result = resolveEffectiveAnimeProgress(manga, listOf("漫画"))
        assertEquals(97, result.current)
        assertEquals("话", result.unit)
        assertFalse(result.isInProgress)
    }
}
