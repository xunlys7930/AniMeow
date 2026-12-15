package com.animeow.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.data.preferences.BentoCollectionLayout
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.navigation.AppBackNavigation
import com.animeow.app.ui.navigation.LocalAppBackNavigation
import com.animeow.app.ui.screens.BentoLayout
import com.animeow.app.ui.tracker.LibraryDisplayItem
import com.animeow.app.ui.tracker.TrackerHomeSections
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class PerformanceOptimizationUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bentoGridModeRendersAnimeAndSeriesCardsAt360dpAndLargeFont() {
        val items = listOf(
            LibraryDisplayItem.AnimeItem(
                AnimeEntity(id = 1L, title = "葬送的芙莉莲", status = "在看", watchedEpisodes = 12, totalEpisodes = 28),
            ),
            LibraryDisplayItem.SeriesItem(
                series = SeriesEntity(id = 2L, name = "物语系列"),
                members = listOf(
                    AnimeEntity(id = 3L, title = "化物语", seriesId = 2L, status = "看完", watchedEpisodes = 15, totalEpisodes = 15),
                ),
            ),
        )
        compose.setContent {
            AniMeowTheme(AppearanceSettings(gridColumns = 3, motionLevel = MotionLevel.NONE)) {
                CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.4f)) {
                    Box(Modifier.fillMaxSize()) {
                        BentoLayout(
                            header = { Text("顶部筛选") },
                            emptyContent = null,
                            items = items,
                            homeSections = TrackerHomeSections(),
                            isDefaultMode = true,
                            settings = AppearanceSettings(gridColumns = 3, motionLevel = MotionLevel.NONE),
                            trackerSettings = TrackerSettings(bentoCollectionLayout = BentoCollectionLayout.GRID),
                            selectedIds = emptySet(),
                            spacing = 8.dp,
                            onItemClick = {},
                            onItemLongClick = {},
                            onHomeBottomScopeSelected = {},
                            onBentoCollectionLayoutSelected = {},
                            onCheckIn = {},
                            swipeEnabled = false,
                            onSwipe = { _, _ -> },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("顶部筛选").assertIsDisplayed()
        compose.onNodeWithText("葬送的芙莉莲").assertIsDisplayed()
        compose.onNodeWithText("物语系列").assertIsDisplayed()
    }

    @Test
    fun appBackNavigationInPlaceUpdateDoesNotRecomposeUnrelatedConsumers() {
        var tick by mutableIntStateOf(0)
        var unrelatedChildCompositions = 0
        var routeReaderCompositions = 0
        compose.setContent {
            val backNav = remember {
                AppBackNavigation(
                    currentRoute = "tracker",
                    pageBackground = Color.White,
                    predictive = true,
                    mainRoutes = setOf("tracker", "profile"),
                    interceptMainBack = true,
                    onMainBack = {},
                    onPageBack = {},
                    onMainPredictiveProgress = {},
                    onMainPredictiveEnd = {},
                )
            }
            backNav.update(
                currentRoute = if (tick == 0) "tracker" else "profile",
                pageBackground = Color.White,
                predictive = true,
                mainRoutes = setOf("tracker", "profile"),
                interceptMainBack = true,
                onMainBack = {},
                onPageBack = {},
                onMainPredictiveProgress = {},
                onMainPredictiveEnd = {},
            )
            val onUnrelatedCompose = remember { { unrelatedChildCompositions += 1 } }
            val onRouteCompose = remember { { routeReaderCompositions += 1 } }
            // Read tick only in parent so parent recomposes and updates AppBackNavigation in place.
            val currentTick = tick
            CompositionLocalProvider(LocalAppBackNavigation provides backNav) {
                Text("tick=$currentTick")
                UnrelatedConsumer(onUnrelatedCompose)
                RouteReaderConsumer(onRouteCompose)
            }
        }
        compose.waitForIdle()
        assertEquals(1, unrelatedChildCompositions)
        assertEquals(1, routeReaderCompositions)
        compose.onNodeWithText("route=tracker").assertIsDisplayed()

        compose.runOnIdle { tick = 1 }
        compose.waitForIdle()
        // Parent recomposed, but stable LocalAppBackNavigation avoids cascading into unrelated subtree.
        assertEquals(1, unrelatedChildCompositions)
        assertEquals(2, routeReaderCompositions)
        compose.onNodeWithText("route=profile").assertIsDisplayed()
    }

    @Test
    fun glassReusesAnEffectAcrossFramesAndRebuildsOnlyForResize() {
        val sizes = mutableListOf<androidx.compose.ui.unit.IntSize>()
        val cache = SizedGlassEffect { sizes += it; null }
        val narrow = androidx.compose.ui.unit.IntSize(360, 48)
        val wide = androidx.compose.ui.unit.IntSize(720, 48)
        repeat(120) { cache.forSize(narrow) }
        repeat(120) { cache.forSize(wide) }
        assertEquals(listOf(narrow, wide), sizes)
    }

    @Test
    fun consecutiveTapsReboundPromptlyAndSystemDisableRestoresScale() {
        var level by mutableStateOf(MotionLevel.FULL)
        var taps = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(com.animeow.app.ui.theme.LocalMotionLevel provides level) {
                Box(Modifier.animatedPressClick { taps++ }) {
                    Box(Modifier.width(160.dp).height(60.dp).testTag("scaled-content"))
                }
            }
        }
        val node = compose.onNodeWithTag("scaled-content", useUnmergedTree = true)
        fun width() = node.fetchSemanticsNode().boundsInRoot.width
        val full = width()
        repeat(4) {
            node.performTouchInput { down(center); up() }
            compose.mainClock.advanceTimeBy(32)
        }
        assertEquals(4, taps)
        assertTrue("快速点按应产生回弹", width() < full)
        compose.mainClock.advanceTimeBy(320)
        assertEquals(full, width(), 0.5f)
        node.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(96)
        assertTrue(width() < full)
        compose.runOnIdle { level = MotionLevel.NONE }
        compose.mainClock.advanceTimeBy(48)
        assertEquals(full, width(), 0.5f)
        node.performTouchInput { cancel() }
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun animatedPressClickHandlesPressReleaseAcrossMotionLevels() {
        var level by mutableStateOf(MotionLevel.FULL)
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(com.animeow.app.ui.theme.LocalMotionLevel provides level) {
                Box(
                    Modifier
                        .width(120.dp)
                        .height(48.dp)
                        .testTag("press-box")
                        .animatedPressClick { clicks += 1 },
                )
            }
        }
        val node = compose.onNodeWithTag("press-box")
        for (target in listOf(MotionLevel.FULL, MotionLevel.REDUCED, MotionLevel.NONE)) {
            val expectedBefore = clicks
            compose.runOnIdle { level = target }
            compose.waitForIdle()
            node.performTouchInput {
                down(center)
                advanceEventTime(100)
                up()
            }
            compose.waitForIdle()
            node.performClick()
            compose.waitForIdle()
            assertEquals(expectedBefore + 2, clicks)
        }
    }
}

@Composable
private fun UnrelatedConsumer(onCompose: () -> Unit) {
    SideEffect(onCompose)
    Text("unrelated")
}

@Composable
private fun RouteReaderConsumer(onCompose: () -> Unit) {
    val nav = LocalAppBackNavigation.current
    SideEffect(onCompose)
    Text("route=${nav?.currentRoute}")
}
