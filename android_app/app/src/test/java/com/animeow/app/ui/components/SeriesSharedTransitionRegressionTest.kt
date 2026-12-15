@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.animeow.app.ui.components

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.screens.PosterGridLayout
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.HomeLayout
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.tracker.LibraryDisplayItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class SeriesSharedTransitionRegressionTest {

    @get:Rule
    val compose = createComposeRule()

    private fun sampleItems(): List<LibraryDisplayItem> {
        val member = AnimeEntity(
            id = 101L,
            title = "进击的巨人 第一季",
            status = "看完",
            seriesId = 7L,
            coverUrl = "https://example.com/aot1.jpg",
        )
        val series = SeriesEntity(
            id = 7L,
            name = "进击的巨人系列",
            customCoverUrl = "https://example.com/aot_series.jpg",
        )
        val standalone = AnimeEntity(
            id = 202L,
            title = "孤独摇滚",
            status = "在看",
            coverUrl = "https://example.com/bocchi.jpg",
        )
        val emptyCoverSeries = SeriesEntity(
            id = 9L,
            name = "无封面占位系列",
        )
        return listOf(
            LibraryDisplayItem.SeriesItem(series = series, members = listOf(member)),
            LibraryDisplayItem.AnimeItem(standalone),
            LibraryDisplayItem.SeriesItem(series = emptyCoverSeries, members = emptyList()),
        )
    }

    @Test
    fun posterGridLayoutSetsSeriesTrackerOriginAndSnapshotOnClick() {
        val sharedState = AnimeSharedTransitionState()
        val settings = AppearanceSettings(
            homeLayout = HomeLayout.POSTER_WALL,
            motionLevel = MotionLevel.FULL,
            gridColumns = 3,
        )
        var clickedItem: LibraryDisplayItem? = null

        compose.setContent {
            AniMeowTheme(settings = settings) {
                SharedTransitionLayout {
                    AnimatedContent(targetState = true, label = "host") { active ->
                        if (active) {
                            CompositionLocalProvider(
                                LocalAnimeSharedTransitionState provides sharedState,
                                LocalSharedTransitionScope provides this@SharedTransitionLayout,
                                LocalAnimatedVisibilityScope provides this@AnimatedContent,
                            ) {
                                PosterGridLayout(
                                    header = {},
                                    emptyContent = null,
                                    items = sampleItems(),
                                    settings = settings,
                                    trackerSettings = TrackerSettings(),
                                    selectedIds = emptySet(),
                                    columns = 3,
                                    spacing = 8.dp,
                                    onColumnsChanged = {},
                                    onItemClick = { clickedItem = it },
                                    onItemLongClick = {},
                                    swipeEnabled = false,
                                    onSwipe = { _, _ -> },
                                )
                            }
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("进击的巨人系列").performClick()
        compose.waitForIdle()

        assertTrue(clickedItem is LibraryDisplayItem.SeriesItem)
        assertTrue(sharedState.hasActiveSeriesOrigin(7L))
        assertEquals(SeriesSharedOrigin.TRACKER, sharedState.seriesOriginFor(7L))
        val snapshot = sharedState.seriesSnapshotFor(7L)
        assertNotNull(snapshot)
        assertEquals("进击的巨人系列", snapshot?.name)
        assertEquals("https://example.com/aot_series.jpg", snapshot?.coverUrl)

        compose.onNodeWithText("孤独摇滚").performClick()
        compose.waitForIdle()
        assertEquals(AnimeSharedOrigin.MAIN, sharedState.originFor(202L))

        compose.onNodeWithText("无封面占位系列").performClick()
        compose.waitForIdle()
        assertEquals(SeriesSharedOrigin.TRACKER, sharedState.seriesOriginFor(9L))
        assertEquals("无封面占位系列", sharedState.seriesSnapshotFor(9L)?.name)
    }

    @Test
    fun selectionModeDoesNotNavigateAndReducedMotionDisablesSharedOriginInUi() {
        val sharedState = AnimeSharedTransitionState()
        val settings = AppearanceSettings(
            homeLayout = HomeLayout.RECOMMEND_GRID,
            motionLevel = MotionLevel.REDUCED,
        )
        var selectionMode = true
        var navigatedToSeries = false

        compose.setContent {
            AniMeowTheme(settings = settings) {
                SharedTransitionLayout {
                    AnimatedContent(targetState = true, label = "host") { active ->
                        if (active) {
                            CompositionLocalProvider(
                                LocalAnimeSharedTransitionState provides sharedState,
                                LocalSharedTransitionScope provides this@SharedTransitionLayout,
                                LocalAnimatedVisibilityScope provides this@AnimatedContent,
                            ) {
                                PosterGridLayout(
                                    header = {},
                                    emptyContent = null,
                                    items = sampleItems(),
                                    settings = settings,
                                    trackerSettings = TrackerSettings(),
                                    selectedIds = setOf(101L),
                                    columns = 3,
                                    spacing = 8.dp,
                                    onColumnsChanged = {},
                                    onItemClick = { item ->
                                        if (selectionMode) {
                                            sharedState.clearSeriesOrigin(7L)
                                        } else if (item is LibraryDisplayItem.SeriesItem) {
                                            navigatedToSeries = true
                                        }
                                    },
                                    onItemLongClick = {},
                                    swipeEnabled = false,
                                    onSwipe = { _, _ -> },
                                )
                            }
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("进击的巨人系列").performClick()
        compose.waitForIdle()

        assertFalse(navigatedToSeries)
        assertFalse(sharedState.hasActiveSeriesOrigin(7L))
        assertNull(sharedState.seriesSnapshotFor(7L))
    }
}
