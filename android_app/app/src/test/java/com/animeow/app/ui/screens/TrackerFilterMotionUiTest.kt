package com.animeow.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.tracker.AdvancedLibraryFilters
import com.animeow.app.ui.tracker.LibrarySort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class TrackerFilterMotionUiTest {
    @get:Rule val compose = createComposeRule()

    // In paused-clock Robolectric tests, Android layout is delivered separately from Compose frames.
    private fun stepFrames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    @Test
    fun calendarSelectionHasNoInitialFlashAndInterruptsWithoutHostFrameUpdates() {
        val level = mutableStateOf(MotionLevel.FULL)
        val day = mutableStateOf(1)
        lateinit var alpha: androidx.compose.runtime.State<Float>
        var commits = 0
        compose.setContent {
            CompositionLocalProvider(LocalMotionLevel provides level.value) {
                alpha = rememberCalendarHighlight(day.value)
                SideEffect { commits++ }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        for (mode in MotionLevel.entries) {
            compose.runOnIdle { level.value = mode }
            stepFrames(2)
            assertEquals(1f, alpha.value, 0f)
            compose.runOnIdle { day.value += 1 }
            stepFrames(2)
            if (mode == MotionLevel.NONE) assertEquals(1f, alpha.value, 0f)
            else assertTrue(alpha.value > 0f && alpha.value < 1f)
            compose.runOnIdle { day.value += 1 }
            stepFrames(3)
            val before = commits
            stepFrames(15)
            assertEquals(1f, alpha.value, 0f)
            assertEquals(before, commits)
        }
    }

    @Test
    fun rapidStatusChangesKeepSelectionImmediateWithoutRecomposingTheHostOnEveryFrame() {
        val level = mutableStateOf(MotionLevel.FULL)
        val selected = mutableStateOf("全部")
        var compositions = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides level.value) {
                    SideEffect { compositions++ }
                    StatusFilters(
                        options = listOf("全部", "在看", "看完"),
                        selected = selected.value,
                        onSelected = { selected.value = it },
                        labels = mapOf("在看" to "在读", "看完" to "读完"),
                    )
                }
            }
        }
        for (motion in MotionLevel.entries) {
            compose.runOnIdle {
                level.value = motion
                selected.value = "全部"
            }
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            try {
                click("在读")
                compose.runOnIdle { assertEquals("在看", selected.value) }
                stepFrames(3)
                compose.onNodeWithText("在读").assertIsSelected()
                click("读完")
                compose.runOnIdle { assertEquals("看完", selected.value) }
                stepFrames(3)
                compose.onNodeWithText("读完").assertIsSelected()
                compose.onNodeWithText("在读").assertIsNotSelected()
                val before = compose.runOnIdle { compositions }
                stepFrames(16)
                compose.runOnIdle {
                    assertEquals("看完", selected.value)
                    assertEquals(before, compositions)
                }
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test
    fun onlyFullMotionExpandsTheFilterRowAndRemovingAChipKeepsItsNeighbourUsable() {
        val level = mutableStateOf(MotionLevel.FULL)
        val years = mutableStateOf(emptySet<String>())
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides level.value) {
                    Column {
                        ActiveFilterSummary(
                            filters = AdvancedLibraryFilters(years = years.value),
                            tags = emptyList(),
                            onClearSubjectType = {},
                            onRemoveYear = { years.value = years.value - it },
                            onRemoveTag = {},
                            onToggleTagMode = {},
                            query = "",
                            status = "全部",
                            sort = LibrarySort.RECENT,
                            ascending = false,
                            onClearQuery = {},
                            onClearStatus = {},
                            onClearSort = {},
                        )
                        Text("作品列表")
                    }
                }
            }
        }
        fun listTop() = compose.onNodeWithText("作品列表").getUnclippedBoundsInRoot().top
        for (motion in MotionLevel.entries) {
            compose.runOnIdle { level.value = motion }
            compose.waitForIdle()
            val collapsed = listTop()
            compose.mainClock.autoAdvance = false
            try {
                compose.runOnIdle { years.value = setOf("2024", "2025") }
                val positions = List(20) {
                    stepFrames(1)
                    listTop()
                }
                val expanded = positions.last()
                assertTrue("筛选栏应展开 $motion $positions", expanded > collapsed)
                val hasIntermediateFrame = positions.any { it > collapsed && it < expanded }
                assertEquals("筛选栏高度变化 $motion $positions", motion == MotionLevel.FULL, hasIntermediateFrame)
            } finally {
                compose.mainClock.autoAdvance = true
            }
            val oldLeft = compose.onNodeWithText("2025").getUnclippedBoundsInRoot().left
            click("2024")
            compose.waitForIdle()
            val remaining = compose.onNodeWithText("2025").assertIsDisplayed()
            assertTrue(remaining.getUnclippedBoundsInRoot().left < oldLeft)
            click("2025")
            compose.waitForIdle()
            assertEquals(collapsed, listTop())
        }
    }
}
