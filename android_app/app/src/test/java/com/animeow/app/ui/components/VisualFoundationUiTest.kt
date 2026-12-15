package com.animeow.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.foundation.layout.width
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.ui.anime.AnimeDetailQuickBar
import com.animeow.app.ui.games.MediaCategoryTabs
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.AppearanceSuite
import com.animeow.app.ui.theme.DetailProgressMode
import com.animeow.app.ui.theme.LocalDetailProgressMode
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class VisualFoundationUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun coverCrossfadeMillisFollowsMotionLevel() {
        assertEquals(220, coverCrossfadeMillis(MotionLevel.FULL))
        assertEquals(100, coverCrossfadeMillis(MotionLevel.REDUCED))
        assertEquals(0, coverCrossfadeMillis(MotionLevel.NONE))
    }

    @Test
    fun loadingSkeletonRendersListAndGridLayoutsAcrossThemesAndFontScales() {
        compose.setContent {
            AniMeowTheme(
                AppearanceSettings(
                    themeMode = ThemeMode.DARK,
                    motionLevel = MotionLevel.NONE,
                ),
            ) {
                CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.4f)) {
                    Column {
                        LibraryLoadingSkeleton(
                            rows = 2,
                            layout = LibrarySkeletonLayout.LIST,
                        )
                        LibraryLoadingSkeleton(
                            rows = 2,
                            layout = LibrarySkeletonLayout.GRID,
                            columns = 3,
                            aspectRatio = 0.72f,
                        )
                    }
                }
            }
        }
        val placeholders = compose.onAllNodesWithContentDescription("正在加载作品")
        placeholders.assertCountEquals(2)
        placeholders[0].assertIsDisplayed()
        placeholders[1].assertIsDisplayed()
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun loadingShimmerMovesInsideFixedBoundsAndStopsForReducedMotion() {
        var level by mutableStateOf(MotionLevel.FULL)
        lateinit var view: android.view.View
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            CompositionLocalProvider(com.animeow.app.ui.theme.LocalMotionLevel provides level) {
                LibraryLoadingSkeleton(rows = 1, layout = LibrarySkeletonLayout.GRID, columns = 3)
            }
        }
        val node = compose.onNodeWithContentDescription("正在加载作品")
        fun sample(): List<Int> = compose.runOnIdle {
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                view.draw(android.graphics.Canvas(bitmap))
                (1..10).map { bitmap.getPixel(it * bitmap.width / 36, bitmap.height / 3) }
            } finally { bitmap.recycle() }
        }
        compose.mainClock.advanceTimeBy(64)
        val start = sample()
        val bounds = node.getUnclippedBoundsInRoot()
        compose.mainClock.advanceTimeBy(560)
        assertTrue(start != sample())
        assertEquals(bounds, node.getUnclippedBoundsInRoot())
        compose.runOnIdle { level = MotionLevel.REDUCED }
        compose.mainClock.advanceTimeBy(64)
        val reduced = sample()
        compose.mainClock.advanceTimeBy(520)
        assertEquals(reduced, sample())
    }

    @Test
    fun loadingGridUsesActualSixColumnsGapsAndNoGhostCaptionsUnderOverlays() {
        compose.setContent {
            CompositionLocalProvider(com.animeow.app.ui.theme.LocalMotionLevel provides MotionLevel.REDUCED) {
                LibraryLoadingSkeleton(
                    modifier = Modifier.width(340.dp), rows = 2, layout = LibrarySkeletonLayout.GRID,
                    columns = 6, aspectRatio = 1f, columnGap = 8.dp, rowGap = 6.dp, showTitleLine = false, showInfoLine = false,
                )
            }
        }
        val bounds = compose.onNodeWithContentDescription("正在加载作品").getUnclippedBoundsInRoot()
        assertEquals(340f, (bounds.right - bounds.left).value, 0.5f)
        assertEquals(106f, (bounds.bottom - bounds.top).value, 0.5f)
    }

    @Test
    fun coverImagePlaceholderAndSurfaceCardRenderInHighContrastAndLargeFont() {
        compose.setContent {
            AniMeowTheme(
                AppearanceSettings(
                    themeMode = ThemeMode.LIGHT,
                    motionLevel = MotionLevel.REDUCED,
                    highContrast = true,
                ),
            ) {
                CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.4f)) {
                    AppSurfaceCard(role = AppSurfaceRole.SECONDARY_CONTAINER) {
                        AniMeowCoverImage(
                            model = null,
                            contentDescription = "葬送的芙莉莲",
                            modifier = Modifier.size(96.dp, 136.dp),
                            placeholderTitle = "葬送的芙莉莲",
                            subjectType = "anime",
                        )
                        Text("表面卡片内容", Modifier.padding(8.dp))
                    }
                }
            }
        }
        compose.onNodeWithText("葬送").assertIsDisplayed()
        compose.onNodeWithText("表面卡片内容").assertIsDisplayed()
    }

    @Test
    fun mediaCategoryTabsSwitchSelectionOnClick() {
        var selected by mutableStateOf("anime")
        compose.setContent {
            AniMeowTheme(AppearanceSettings(motionLevel = MotionLevel.NONE)) {
                MediaCategoryTabs(
                    items = listOf("all" to "总览", "anime" to "动画", "book" to "书籍"),
                    selectedKey = selected,
                    onSelected = { selected = it },
                )
            }
        }
        compose.onNodeWithTag("media_category_tab_indicator").assertIsDisplayed()
        compose.onNodeWithText("书籍").performClick()
        compose.waitForIdle()
        assertEquals("book", selected)
        compose.onNodeWithText("书籍").assertIsSelected()
    }

    @Test
    fun indicatorContinuesWhenSelectedLabelRemeasuresMidFlight() {
        var selected by mutableStateOf("a")
        var first by mutableStateOf("甲")
        compose.setContent {
            CompositionLocalProvider(com.animeow.app.ui.theme.LocalMotionLevel provides MotionLevel.FULL) {
                MediaCategoryTabs(listOf("a" to first, "b" to "乙", "c" to "丙"), selected, { selected = it })
            }
        }
        val indicator = compose.onNodeWithTag("media_category_tab_indicator")
        compose.waitForIdle()
        val start = indicator.getUnclippedBoundsInRoot().left
        compose.mainClock.autoAdvance = false
        try {
            fun frames(count: Int) = repeat(count) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle() // Deliver Android layout/onPlaced before advancing the next animation tick.
            }
            compose.runOnIdle { selected = "c" }
            frames(5)
            compose.runOnIdle { first = "Wider label" }
            frames(6)
            val middle = indicator.getUnclippedBoundsInRoot().left
            frames(24)
            val end = indicator.getUnclippedBoundsInRoot().left
            assertTrue("重新测量后仍应在过渡中 $start → $middle → $end", middle > start && middle < end)
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test
    fun mediaCategoryTabsSupportRapidSwitchesAcrossMotionLevelsAndLargeFont() {
        var selected by mutableStateOf("all")
        var motion by mutableStateOf(MotionLevel.FULL)
        compose.setContent {
            AniMeowTheme(AppearanceSettings(motionLevel = motion)) {
                CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.4f)) {
                    MediaCategoryTabs(
                        items = listOf(
                            "all" to "总览",
                            "anime" to "动画",
                            "book" to "书籍",
                            "game" to "游戏",
                            "audio" to "音声",
                        ),
                        selectedKey = selected,
                        onSelected = { selected = it },
                    )
                }
            }
        }
        listOf(MotionLevel.FULL, MotionLevel.REDUCED, MotionLevel.NONE).forEach { level ->
            compose.runOnIdle {
                motion = level
                selected = "all"
            }
            compose.waitForIdle()
            compose.onNodeWithTag("media_category_tab_indicator").assertIsDisplayed()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithText("动画").performClick()
                compose.mainClock.advanceTimeBy(48)
                compose.onNodeWithText("游戏").performClick()
                compose.mainClock.advanceTimeBy(48)
                compose.onNodeWithText("书籍").performClick()
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.waitForIdle()
            assertEquals("book", selected)
            compose.onNodeWithText("书籍").assertIsSelected()
            val indicatorBounds = compose.onNodeWithTag("media_category_tab_indicator").getUnclippedBoundsInRoot()
            val bookBounds = compose.onNodeWithText("书籍").getUnclippedBoundsInRoot()
            assertTrue(abs(indicatorBounds.left.value - bookBounds.left.value) < 20f)
            assertTrue(indicatorBounds.right.value >= bookBounds.right.value)
        }
    }

    @Test
    fun desktopAlignedSuitesPreserveCompatibilityAndResetBackground() {
        val base = AppearanceSettings(detailProgressMode = DetailProgressMode.COMBINED)
        val bunkobon = AppearanceSuite.BUNKOBON.apply(base)
        val sakuga = AppearanceSuite.SAKUGA.apply(base)

        listOf(bunkobon, sakuga).forEach { applied ->
            assertNull(applied.themeColor)
            assertNotNull(applied.backgroundColor)
            assertEquals(DetailProgressMode.COMBINED, applied.detailProgressMode)
        }

        val backToQuiet = AppearanceSuite.QUIET.apply(bunkobon)
        assertNull(backToQuiet.backgroundColor)
        assertEquals(DetailProgressMode.COMBINED, backToQuiet.detailProgressMode)
    }

    @Test
    fun detailQuickBarRendersPrimaryAndSecondaryActions() {
        var checkedIn = false
        var edited = false
        var statusChanged = false
        compose.setContent {
            AniMeowTheme(AppearanceSettings(motionLevel = MotionLevel.NONE)) {
                CompositionLocalProvider(LocalDetailProgressMode provides DetailProgressMode.SEPARATE) {
                    AnimeDetailQuickBar(
                        anime = AnimeEntity(title = "测验作品", watchedEpisodes = 2, totalEpisodes = 12),
                        onCheckIn = { checkedIn = true },
                        onEditProgress = { edited = true },
                        onChangeStatus = { statusChanged = true },
                        reminderSet = false,
                        onReminder = {},
                    )
                }
            }
        }
        compose.onNodeWithText("+1 集").performClick()
        compose.onNodeWithText("修改进度").performClick()
        compose.onNodeWithText("状态").performClick()
        assertTrue(checkedIn)
        assertTrue(edited)
        assertTrue(statusChanged)
    }
}
