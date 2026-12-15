package com.animeow.app.ui.tracker

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.data.local.isCompletedForPinFilter
import com.animeow.app.data.local.isDroppedForPinFilter
import com.animeow.app.data.local.isUnfinishedForPinFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinSelectionRulesTest {
    private fun anime(
        id: Long,
        status: String,
        watched: Int = 0,
        total: Int = 12,
        pinnedAt: Long? = null,
        seriesId: Long? = 1L,
    ) = AnimeEntity(
        id = id,
        title = "作品 $id",
        status = status,
        watchedEpisodes = watched,
        totalEpisodes = total,
        pinnedAt = pinnedAt,
        seriesId = seriesId,
    )

    @Test
    fun watchStatusClassifierDistinguishesCompletedDroppedAndUnfinished() {
        assertTrue(anime(1, "看完", 12, 12).isCompletedForPinFilter())
        assertTrue(anime(2, "看过").isCompletedForPinFilter())
        assertTrue(anime(3, "已读").isCompletedForPinFilter())
        assertTrue(anime(4, "已通关").isCompletedForPinFilter())
        assertTrue(anime(5, "已听").isCompletedForPinFilter())
        assertTrue(anime(6, "", watched = 12, total = 12).isCompletedForPinFilter())

        // Re-watching a completed episode count should remain unfinished while status is 在看.
        assertFalse(anime(7, "在看", watched = 12, total = 12).isCompletedForPinFilter())
        assertTrue(anime(7, "在看", watched = 12, total = 12).isUnfinishedForPinFilter())

        assertTrue(anime(8, "抛弃").isDroppedForPinFilter())
        assertFalse(anime(8, "抛弃").isUnfinishedForPinFilter())
        assertTrue(anime(9, "想看").isUnfinishedForPinFilter())
        assertTrue(anime(10, "搁置").isUnfinishedForPinFilter())
    }

    @Test
    fun defaultPinSelectionFiltersOutCompletedAndDroppedWorks() {
        val candidates = listOf(
            anime(1, "看完", 12, 12),
            anime(2, "在看", 5, 12),
            anime(3, "想看", 0, 12),
            anime(4, "抛弃", 2, 12),
        )
        assertEquals(setOf(2L, 3L), defaultPinSelection(candidates))
        assertEquals(setOf(2L), applyPinSelectionPreset(candidates, PinSelectionPreset.WATCHING))
        assertEquals(setOf(1L, 2L, 3L, 4L), applyPinSelectionPreset(candidates, PinSelectionPreset.ALL))
    }

    @Test
    fun defaultPinSelectionFallsBackWhenAllWorksAreCompleted() {
        val allCompleted = listOf(
            anime(1, "看完", 12, 12, pinnedAt = 100L),
            anime(2, "已看", 12, 12, pinnedAt = null),
        )
        assertEquals(setOf(2L), defaultPinSelection(allCompleted))
    }

    @Test
    fun shouldOpenPinSelectionSheetOnlyWhenNeeded() {
        val s1 = anime(1, "看完", 12, 12)
        val s2 = anime(2, "在看", 3, 12)
        val seriesItem = LibraryDisplayItem.SeriesItem(
            series = SeriesEntity(id = 1L, name = "系列", createdAt = ""),
            members = listOf(s1, s2),
        )
        val singleSeriesItem = LibraryDisplayItem.SeriesItem(
            series = SeriesEntity(id = 2L, name = "单部系列", createdAt = ""),
            members = listOf(s2),
        )
        val standalone = LibraryDisplayItem.AnimeItem(s2)

        assertTrue(shouldOpenPinSelectionSheet(listOf(seriesItem), listOf(s1, s2), targetPinned = true))
        assertTrue(shouldOpenPinSelectionSheet(listOf(standalone, LibraryDisplayItem.AnimeItem(s1)), listOf(s2, s1), targetPinned = true))
        assertFalse(shouldOpenPinSelectionSheet(listOf(singleSeriesItem), listOf(s2), targetPinned = true))
        assertFalse(shouldOpenPinSelectionSheet(listOf(standalone), listOf(s2), targetPinned = true))
        assertFalse(shouldOpenPinSelectionSheet(listOf(seriesItem), listOf(s1, s2), targetPinned = false))
    }

    @Test
    fun buildPinStatusOptionsRespectsOrderAndIncludesCustomAndUnclassified() {
        val candidates = listOf(
            anime(1, "看完"),
            anime(2, "自定义状态"),
            anime(3, "在看"),
            anime(4, "  "),
            anime(5, "想看"),
            anime(6, "在看"),
        )
        val options = buildPinStatusOptions(
            candidates = candidates,
            statusOrder = listOf("全部", "想看", "在看", "看完", "搁置"),
        )
        assertEquals(
            listOf("想看", "在看", "看完", "自定义状态", PIN_UNCLASSIFIED_STATUS),
            options.map(PinStatusOption::label),
        )
        assertEquals(setOf(5L), options[0].animeIds)
        assertEquals(setOf(3L, 6L), options[1].animeIds)
        assertEquals(setOf(1L), options[2].animeIds)
        assertEquals(setOf(2L), options[3].animeIds)
        assertEquals(setOf(4L), options[4].animeIds)
    }

    @Test
    fun togglePinStatusSelectionSupportsMultiSelectAndPartialCompletion() {
        val candidates = listOf(
            anime(1, "看完"),
            anime(2, "在看"),
            anime(3, "在看"),
            anime(4, "想看"),
            anime(5, "自定义"),
        )
        val options = buildPinStatusOptions(candidates, listOf("在看", "想看", "看完")).associateBy { it.statusKey }

        var selected = setOf(2L) // 部分勾选“在看”
        selected = togglePinStatusSelection(selected, options.getValue("在看"))
        assertEquals(setOf(2L, 3L), selected) // 点一次补全该状态

        selected = togglePinStatusSelection(selected, options.getValue("想看"))
        selected = togglePinStatusSelection(selected, options.getValue("自定义"))
        selected = togglePinStatusSelection(selected, options.getValue("看完"))
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L), selected) // 支持叠加多选多种状态

        selected = togglePinStatusSelection(selected, options.getValue("在看"))
        assertEquals(setOf(1L, 4L, 5L), selected) // 再次点击“在看”仅取消该状态
    }
}
