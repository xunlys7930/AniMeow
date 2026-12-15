package com.animeow.app.ui.visual

import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.HomeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualPresetsTest {
    @Test
    fun allStylePresetsApplyCleanlyWithoutLeakingPrivateOrBrowsingState() {
        val privateBase = VisualDraft(
            appearance = AppearanceSettings(backgroundImagePath = "/private/wallpaper.png"),
            tracker = TrackerSettings(
                lastSelectedStatus = "在看",
                sortAscending = true,
                visualOffsets = "bento.title,12,-8",
            ),
        )

        val poster = applyVisualPreset(privateBase, VisualStylePreset.POSTER_WALL).onto(privateBase)
        assertEquals(HomeLayout.POSTER_WALL, poster.appearance.homeLayout)
        assertEquals(3, poster.appearance.gridColumns)
        assertEquals(CoverTitlePosition.OVERLAY, poster.appearance.coverTitlePosition)
        assertEquals("", poster.tracker.visualOffsets)
        assertEquals("/private/wallpaper.png", poster.appearance.backgroundImagePath)
        assertEquals("在看", poster.tracker.lastSelectedStatus)

        val clean = applyVisualPreset(privateBase, VisualStylePreset.CLEAN_CARDS)
        assertEquals(HomeLayout.BENTO, clean.appearance.homeLayout)
        assertEquals(CoverTitlePosition.BELOW, clean.appearance.coverTitlePosition)

        val large = applyVisualPreset(privateBase, VisualStylePreset.IMMERSIVE_LARGE)
        assertEquals(2, large.appearance.gridColumns)

        val minimal = applyVisualPreset(privateBase, VisualStylePreset.MINIMAL_SHELF)
        assertFalse(minimal.appearance.showStatus)
        assertFalse(minimal.appearance.showRating)
        assertFalse(minimal.appearance.showProgress)
    }

    @Test
    fun visualPageCapabilitiesMatchRealScreenConsumption() {
        assertTrue(VisualPage.TRACKER.supportsGridColumns)
        assertTrue(VisualPage.TRACKER.supportsCardOrder)
        assertTrue(VisualPage.TRACKER.supportsProgressPlacement)

        assertFalse(VisualPage.SERIES_SHELF.supportsGridColumns)
        assertFalse(VisualPage.SERIES_SHELF.supportsCoverAspectRatio)
        assertTrue(VisualPage.SERIES_SHELF.supportsCardGap)
        assertTrue(VisualPage.SERIES_SHELF.supportsCoverCorner)
        assertTrue(VisualPage.SERIES_SHELF.supportsTitleTypography)

        assertTrue(VisualPage.GAME.supportsGridColumns)
        assertFalse(VisualPage.GAME.supportsCoverCorner)
        assertFalse(VisualPage.GAME.supportsTitlePosition)

        assertFalse(VisualPage.AUDIO.supportsCoverCorner)
        assertFalse(VisualPage.AUDIO.supportsTitleTypography)
    }
}
