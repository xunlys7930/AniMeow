package com.animeow.app.ui.screens

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.components.PageTransitions
import com.animeow.app.ui.theme.*
import com.animeow.app.ui.tracker.LibraryDisplayItem
import com.animeow.app.ui.visual.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class PosterNavigationUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pinchesDoNotAccumulateAcrossTouchesOrEscapeAnEditorDraft() {
        val editor = VisualController(DraftRecovery(RuntimeEnvironment.getApplication()))
        val changes = mutableListOf<Int>()
        val selecting = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalVisual provides editor, LocalTrackerSelectionMode provides selecting.value) {
                Box(Modifier.fillMaxSize().testTag("grid").posterColumnPinch(3) { changes.add(it) })
            }
        }
        val grid = compose.onNodeWithTag("grid")
        fun pinch(factor: Float) = grid.performTouchInput {
            val radius = Offset(width * 0.22f, 0f)
            down(0, center - radius)
            down(1, center + radius)
            for (step in 1..5) {
                val delta = radius * (1f + (factor - 1f) * step / 5)
                updatePointerTo(0, center - delta)
                updatePointerTo(1, center + delta)
                move()
            }
            up(1)
            up(0)
        }
        repeat(4) { pinch(1.1f) }
        grid.performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        pinch(1.85f)
        pinch(0.55f)
        compose.runOnIdle {
            assertEquals(listOf(2, 4), changes)
            selecting.value = true
        }
        pinch(1.6f)
        val base = VisualDraft(AppearanceSettings(gridColumns = 3), TrackerSettings())
        compose.runOnIdle {
            selecting.value = false
            editor.begin(base)
        }
        pinch(0.5f)
        compose.runOnIdle {
            assertEquals(base, editor.draft)
            editor.history = null
            assertEquals(listOf(2, 4), changes)
        }
        pinch(1.4f)
        compose.runOnIdle { assertEquals(listOf(2, 4, 2), changes) }
    }

    @Test fun reducedMotionTenDetailReturnsKeepExactGridPosition() {
        val settings = AppearanceSettings(gridColumns = 3, motionLevel = MotionLevel.REDUCED,
            showTitle = true, coverTitlePosition = CoverTitlePosition.BELOW)
        val transitions = PageTransitions(PageTransitionStyle.SOFT_FADE, MotionLevel.REDUCED)
        val cards = (1L..120L).map { LibraryDisplayItem.AnimeItem(AnimeEntity(id = it, title = "作品$it", status = "在看")) }
        compose.setContent {
            AniMeowTheme(settings) {
                val nav = rememberNavController()
                NavHost(nav, "collection",
                    enterTransition = { transitions.enter(1) }, exitTransition = { transitions.exit(1) },
                    popEnterTransition = { transitions.enter(-1) }, popExitTransition = { transitions.exit(-1) }) {
                    composable("collection") {
                        PosterGridLayout(header = {}, emptyContent = null, items = cards,
                            settings = settings, trackerSettings = TrackerSettings(), selectedIds = emptySet(),
                            columns = 3, onColumnsChanged = {}, spacing = 8.dp,
                            onItemClick = { nav.navigate("detail/" + (it as LibraryDisplayItem.AnimeItem).anime.id) },
                            onItemLongClick = {}, swipeEnabled = false, onSwipe = { _, _ -> })
                    }
                    composable("detail/{id}") { entry ->
                        Text("返回 " + entry.arguments?.getString("id"), Modifier.clickable { nav.popBackStack() })
                    }
                }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(52)
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) {
            it(0f, 83f)
        }
        val card = compose.onNodeWithText("作品59")
        val bounds = card.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        repeat(10) {
            card.performClick()
            compose.onNodeWithText("返回 59").assertIsDisplayed().performClick()
            assertEquals("return $it", bounds, card.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        }
    }
}
