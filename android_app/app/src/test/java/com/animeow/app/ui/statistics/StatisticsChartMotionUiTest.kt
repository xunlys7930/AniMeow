package com.animeow.app.ui.statistics

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.theme.LocalMotionLevel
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
class StatisticsChartMotionUiTest {
    @get:Rule val compose = createComposeRule()

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    fun entranceAndDataChangesDoNotRecomposeOrRemeasureTheChartOnEachFrame() {
        val level = mutableStateOf(MotionLevel.NONE)
        val rows = mutableStateOf(listOf(NamedCount("甲", 2, id = 1), NamedCount("乙", 8, id = 2)))
        lateinit var chart: StatisticsChartMotion
        var commits = 0
        var measures = 0
        compose.setContent {
            CompositionLocalProvider(LocalMotionLevel provides level.value) {
                val current = rememberStatisticsChart(rows.value, 440)
                SideEffect {
                    chart = current
                    commits++
                }
                Box(
                    Modifier.size(80.dp).layout { measurable, constraints ->
                        measures++
                        val child = measurable.measure(constraints)
                        layout(child.width, child.height) { child.place(0, 0) }
                    }.drawBehind {
                        drawRect(Color.Blue, alpha = current.fraction(0) * current.alpha)
                    },
                )
            }
        }
        compose.waitForIdle()
        assertEquals(0.25f, chart.fraction(0), 0f)
        assertEquals(1f, chart.alpha, 0f)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { level.value = MotionLevel.FULL }
            frames(4)
            assertTrue(chart.fraction(0) > 0f && chart.fraction(0) < 0.25f)
            assertEquals(1f, chart.alpha, 0f)
            val before = commits to measures
            frames(30)
            assertEquals(before, commits to measures)
            assertEquals(0.25f, chart.fraction(0), 0f)

            compose.runOnIdle { rows.value = listOf(NamedCount("甲", 6, id = 1), rows.value.last()) }
            frames(4)
            assertEquals(1f, chart.reveal, 0f)
            assertTrue(chart.fraction(0) > 0.25f && chart.fraction(0) < 0.75f)
            val duringUpdate = commits to measures
            frames(20)
            assertEquals(duringUpdate, commits to measures)
            assertEquals(0.75f, chart.fraction(0), 0f)

            compose.runOnIdle { level.value = MotionLevel.REDUCED }
            frames(3)
            assertEquals(0.75f, chart.fraction(0), 0f)
            assertTrue(chart.alpha > 0f && chart.alpha < 1f)
            compose.runOnIdle { rows.value = listOf(NamedCount("甲", 0, id = 1), rows.value.last()) }
            frames(3)
            assertEquals(0f, chart.fraction(0), 0f)
            assertTrue(chart.alpha < 1f)
            compose.runOnIdle { level.value = MotionLevel.NONE }
            frames(2)
            assertEquals(1f, chart.alpha, 0f)
            assertEquals(0f, chart.fraction(0), 0f)
            assertEquals(1f, chart.fraction(1), 0f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun donutRetainsTagIdentityWhenRankingChangesAndHandlesZeroTotals() {
        val rows = mutableStateOf(listOf(NamedCount("甲", 8, id = 1), NamedCount("乙", 2, id = 2)))
        lateinit var chart: StatisticsChartMotion
        compose.setContent {
            CompositionLocalProvider(LocalMotionLevel provides MotionLevel.FULL) {
                chart = rememberStatisticsChart(rows.value, 480, donut = true)
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { rows.value = listOf(NamedCount("乙", 9, id = 2), NamedCount("甲", 1, id = 1)) }
            val trail = List(6) { frames(1); chart.weight(0) }
            assertTrue("ranked weights $trail", trail.any { it > 2f && it < 8f })
            assertEquals(10f, chart.totalWeight(), 0.001f)
            frames(20)
            assertEquals(9f, chart.weight(0), 0f)
            compose.runOnIdle { rows.value = rows.value.map { it.copy(count = 0) } }
            frames(20)
            assertEquals(0f, chart.totalWeight(), 0f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun monthlyActivityExposesMonthAndCountWithoutMovingTheAccessibilityTarget() {
        val count = mutableStateOf(0)
        compose.setContent {
            MaterialTheme {
                ActivityModule(listOf(NamedCount("四月", count.value), NamedCount("五月", 10)))
            }
        }
        val before = compose.onNodeWithContentDescription("四月，0 条记录").assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.runOnIdle { count.value = 8 }
        val after = compose.onNodeWithContentDescription("四月，8 条记录").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(before, after)
    }
}
