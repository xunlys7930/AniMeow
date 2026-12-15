@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.animeow.app.ui.components

import android.app.Application
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.ui.anime.HeaderCard
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.theme.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class ContinuityMotionUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun animeSharedTransitionStateTracksOriginsAndDistinctKeys() {
        val state = AnimeSharedTransitionState()
        assertFalse(state.hasActiveOrigin(12L))
        assertFalse(state.hasActiveOrigin(0L))
        assertNull(state.originFor(12L))

        state.markOpening(12L, AnimeSharedOrigin.PINNED)
        assertTrue(state.hasActiveOrigin(12L))
        assertEquals(AnimeSharedOrigin.PINNED, state.originFor(12L))

        state.markOpening(12L, AnimeSharedOrigin.MAIN)
        assertEquals(AnimeSharedOrigin.MAIN, state.originFor(12L))

        assertNotEquals(
            animeSharedCoverKey(AnimeSharedOrigin.MAIN, 12L),
            animeSharedCoverKey(AnimeSharedOrigin.PINNED, 12L),
        )
        assertNotEquals(
            animeSharedTitleKey(AnimeSharedOrigin.WATCHING, 12L),
            animeSharedTitleKey(AnimeSharedOrigin.SEARCH, 12L),
        )

        state.clearOrigin(12L)
        assertFalse(state.hasActiveOrigin(12L))
        assertNull(state.originFor(12L))
    }

    @Test
    fun sharedTransitionNavHostSupportsAllMotionLevelsRapidBackAndAllDetailLayouts() {
        var motionLevel by mutableStateOf(MotionLevel.FULL)
        var detailLayout by mutableStateOf(DetailLayout.CLASSIC)
        var coverUrl by mutableStateOf<String?>("https://example.com/cover.jpg")
        var title by mutableStateOf("葬送的芙莉莲")

        val longTitle = "这是一个非常长非常长的动画标题用于验证共享标题边界在五套详情布局与快速打断返回下的表现"

        compose.setContent {
            AniMeowTheme(AppearanceSettings(motionLevel = motionLevel, detailLayout = detailLayout)) {
                val sharedState = remember { AnimeSharedTransitionState() }
                val navController = rememberNavController()
                CompositionLocalProvider(
                    LocalAnimeSharedTransitionState provides sharedState,
                ) {
                    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                            NavHost(
                                navController = navController,
                                startDestination = "list",
                                enterTransition = { fadeIn(tween(240)) },
                                exitTransition = { fadeOut(tween(180)) },
                                popEnterTransition = { fadeIn(tween(220)) },
                                popExitTransition = { fadeOut(tween(200)) },
                            ) {
                                composable("list") {
                                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(16.dp)
                                                .clickable {
                                                    sharedState.markOpening(42L, AnimeSharedOrigin.MAIN)
                                                    navController.navigate("detail/42")
                                                }
                                                .testTag("source_card"),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(96.dp, 136.dp)
                                                    .animeSharedCover(42L, AnimeSharedOrigin.MAIN, RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                            )
                                            Text(
                                                text = title,
                                                modifier = Modifier
                                                    .animeSharedTitle(42L, AnimeSharedOrigin.MAIN)
                                                    .testTag("source_title"),
                                            )
                                        }
                                    }
                                }
                                composable(
                                    route = "detail/{animeId}",
                                    arguments = listOf(navArgument("animeId") { type = NavType.LongType }),
                                ) {
                                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                        val anime = AnimeEntity(
                                            id = 42L,
                                            title = title,
                                            originalTitle = "Sousou no Frieren",
                                            status = "在看",
                                            coverUrl = coverUrl,
                                            studio = "MADHOUSE",
                                        )
                                        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                                            Button(onClick = { navController.popBackStack() }) {
                                                Text("返回列表")
                                            }
                                            HeaderCard(anime = anime, layout = detailLayout, onCoverClick = {})
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Verify all 5 detail layouts render cleanly inside SharedTransitionLayout and return safely.
        DetailLayout.entries.forEach { layout ->
            compose.runOnIdle {
                detailLayout = layout
                coverUrl = if (layout == DetailLayout.THEATER) null else "https://example.com/cover.jpg"
                title = if (layout == DetailLayout.MAGAZINE) longTitle else "葬送的芙莉莲"
            }
            compose.waitForIdle()
            compose.onNodeWithTag("source_card").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("返回列表").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("source_card").assertIsDisplayed()
        }

        // Verify rapid forward/back interruption under FULL, REDUCED, and NONE.
        listOf(MotionLevel.FULL, MotionLevel.REDUCED, MotionLevel.NONE).forEach { level ->
            compose.runOnIdle {
                motionLevel = level
                detailLayout = DetailLayout.CLASSIC
                coverUrl = null
                title = longTitle
            }
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("source_card").performClick()
                compose.mainClock.advanceTimeBy(80)
                compose.onNodeWithText("返回列表").performClick()
                compose.mainClock.advanceTimeBy(80)
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.waitForIdle()
            compose.onNodeWithTag("source_card").assertIsDisplayed()
        }
    }

    @Test
    fun seriesSharedTransitionStateTracksOriginsSeparatelyFromAnime() {
        val state = AnimeSharedTransitionState()
        assertFalse(state.hasActiveSeriesOrigin(7L))
        assertFalse(state.hasActiveSeriesOrigin(0L))
        assertNull(state.seriesOriginFor(7L))

        state.markOpening(7L, AnimeSharedOrigin.PLAYBACK)
        state.markSeriesOpening(7L, SeriesSharedOrigin.TRACKER)

        assertTrue(state.hasActiveOrigin(7L))
        assertTrue(state.hasActiveSeriesOrigin(7L))
        assertEquals(AnimeSharedOrigin.PLAYBACK, state.originFor(7L))
        assertEquals(SeriesSharedOrigin.TRACKER, state.seriesOriginFor(7L))

        assertNotEquals(
            seriesSharedCoverKey(SeriesSharedOrigin.TRACKER, 7L),
            animeSharedCoverKey(AnimeSharedOrigin.PLAYBACK, 7L),
        )
        assertNotEquals(
            seriesSharedTitleKey(SeriesSharedOrigin.TRACKER, 7L),
            seriesSharedTitleKey(SeriesSharedOrigin.SHELF, 7L),
        )

        state.clearOrigin(7L)
        assertFalse(state.hasActiveOrigin(7L))
        assertTrue(state.hasActiveSeriesOrigin(7L))

        state.clearSeriesOrigin(7L)
        assertFalse(state.hasActiveSeriesOrigin(7L))
        assertNull(state.seriesOriginFor(7L))
    }

    @Test
    fun seriesAndHomeModuleSharedTransitionsSupportMultiHopAndInterrupt() {
        var motionLevel by mutableStateOf(MotionLevel.FULL)
        var seriesTitle by mutableStateOf("物语系列")
        var animeTitle by mutableStateOf("化物语")

        compose.setContent {
            AniMeowTheme(AppearanceSettings(motionLevel = motionLevel, detailLayout = DetailLayout.CLASSIC)) {
                val sharedState = remember { AnimeSharedTransitionState() }
                val navController = rememberNavController()
                CompositionLocalProvider(
                    LocalAnimeSharedTransitionState provides sharedState,
                ) {
                    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                            NavHost(
                                navController = navController,
                                startDestination = "tracker",
                                enterTransition = { fadeIn(tween(240)) },
                                exitTransition = { fadeOut(tween(180)) },
                                popEnterTransition = { fadeIn(tween(220)) },
                                popExitTransition = { fadeOut(tween(200)) },
                            ) {
                                composable("tracker") {
                                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sharedState.markSeriesOpening(7L, SeriesSharedOrigin.TRACKER)
                                                        navController.navigate("series/7")
                                                    }
                                                    .testTag("tracker_series_card"),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(80.dp, 112.dp)
                                                        .seriesSharedCover(7L, SeriesSharedOrigin.TRACKER, RoundedCornerShape(12.dp))
                                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                                )
                                                Text(
                                                    text = seriesTitle,
                                                    modifier = Modifier.seriesSharedTitle(7L, SeriesSharedOrigin.TRACKER),
                                                )
                                            }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sharedState.markOpening(42L, AnimeSharedOrigin.PLAYBACK)
                                                        navController.navigate("detail/42")
                                                    }
                                                    .testTag("playback_card"),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(64.dp, 88.dp)
                                                        .animeSharedCover(42L, AnimeSharedOrigin.PLAYBACK, RoundedCornerShape(8.dp))
                                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                                )
                                                Text(
                                                    text = animeTitle,
                                                    modifier = Modifier.animeSharedTitle(42L, AnimeSharedOrigin.PLAYBACK),
                                                )
                                            }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sharedState.markOpening(42L, AnimeSharedOrigin.HOME_CONTINUE)
                                                        navController.navigate("detail/42")
                                                    }
                                                    .testTag("continue_card"),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(80.dp, 120.dp)
                                                        .animeSharedCover(42L, AnimeSharedOrigin.HOME_CONTINUE, RoundedCornerShape(8.dp))
                                                        .background(MaterialTheme.colorScheme.tertiaryContainer),
                                                )
                                                Text(
                                                    text = animeTitle,
                                                    modifier = Modifier.animeSharedTitle(42L, AnimeSharedOrigin.HOME_CONTINUE),
                                                )
                                            }
                                        }
                                    }
                                }
                                composable(
                                    route = "series/{seriesId}",
                                    arguments = listOf(navArgument("seriesId") { type = NavType.LongType }),
                                ) {
                                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                        val origin = sharedState.seriesOriginFor(7L)
                                        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                                            Button(onClick = { navController.popBackStack() }) {
                                                Text("返回收藏")
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(76.dp, 108.dp)
                                                    .seriesSharedCover(7L, origin, RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                            )
                                            Text(
                                                text = seriesTitle,
                                                modifier = Modifier.seriesSharedTitle(7L, origin),
                                            )
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        sharedState.markOpening(42L, AnimeSharedOrigin.SERIES_DETAIL)
                                                        navController.navigate("detail/42")
                                                    }
                                                    .testTag("series_member_card"),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(96.dp, 136.dp)
                                                        .animeSharedCover(42L, AnimeSharedOrigin.SERIES_DETAIL, RoundedCornerShape(12.dp))
                                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                                )
                                                Text(
                                                    text = animeTitle,
                                                    modifier = Modifier.animeSharedTitle(42L, AnimeSharedOrigin.SERIES_DETAIL),
                                                )
                                            }
                                        }
                                    }
                                }
                                composable(
                                    route = "detail/{animeId}",
                                    arguments = listOf(navArgument("animeId") { type = NavType.LongType }),
                                ) {
                                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                        val anime = AnimeEntity(
                                            id = 42L,
                                            title = animeTitle,
                                            originalTitle = "Bakemonogatari",
                                            status = "在看",
                                            coverUrl = null,
                                            studio = "SHAFT",
                                        )
                                        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                                            Button(onClick = { navController.popBackStack() }) {
                                                Text("返回上一页")
                                            }
                                            HeaderCard(anime = anime, layout = DetailLayout.CLASSIC, onCoverClick = {})
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        listOf(MotionLevel.FULL, MotionLevel.REDUCED, MotionLevel.NONE).forEach { level ->
            compose.runOnIdle {
                motionLevel = level
                seriesTitle = if (level == MotionLevel.REDUCED) "超长系列名称用于验证系列标题共享边界在多跳返回下的稳定表现" else "物语系列"
                animeTitle = if (level == MotionLevel.REDUCED) "超长作品标题用于验证最近观看与系列内作品共享过渡" else "化物语"
            }
            compose.waitForIdle()
            compose.onNodeWithTag("tracker_series_card").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("series_member_card").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("返回上一页").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("返回收藏").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("playback_card").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("返回上一页").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("continue_card").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("返回上一页").assertIsDisplayed().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("tracker_series_card").assertIsDisplayed()
        }
    }
}
