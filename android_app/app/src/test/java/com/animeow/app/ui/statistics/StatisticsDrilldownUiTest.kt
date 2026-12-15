package com.animeow.app.ui.statistics

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.StatisticsChartStyle
import com.animeow.app.ui.theme.StatisticsLayoutStyle
import com.animeow.app.ui.theme.StatisticsMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class StatisticsDrilldownUiTest {
    @get:Rule val compose = createComposeRule()

    private fun click(text: String) {
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    @Test
    @Config(qualifiers = "w320dp-h820dp-xhdpi")
    fun largeTypeLeavesRoomForLongTagAndCounterAndKeepsBothActions() {
        val chart = mutableStateOf(StatisticsChartStyle.DONUT)
        val selected = mutableListOf<Long>()
        var openedAll = 0
        val tag = NamedCount("来自异世界的旅行手记", 1024, id = 9)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.REDUCED, LocalDensity provides Density(2f, 1.6f)) {
                    TagDistribution(listOf(tag), chart.value, { openedAll++ }, { selected.add(it) })
                }
            }
        }
        for (style in StatisticsChartStyle.entries) {
            compose.runOnIdle { chart.value = style }
            val name = compose.onNodeWithText(tag.name, useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            val count = compose.onNodeWithText("1024", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(name.right - name.left >= 100.dp && name.right <= count.left)
            assertTrue(compose.onNodeWithText(tag.name).getUnclippedBoundsInRoot().let { it.bottom - it.top >= 48.dp })
            click(tag.name)
            click("查看全部")
        }
        assertEquals(listOf(9L, 9L), selected)
        assertEquals(2, openedAll)
    }

    @Test
    @Config(qualifiers = "w320dp-h820dp-xhdpi")
    fun activityMonthsWrapAtLargeTypeAndDetailsRestoreOverTheSameScrollPosition() {
        val restore = StateRestorationTester(compose)
        val months = (1..12).map { month ->
            NamedCount("${month}月", if (month == 1) 1024 else 0, filterValue = "2026-" + month.toString().padStart(2, '0'))
        }
        val works = mapOf("2026-01" to listOf(MonthlyWorkActivity(7, "金色山丘", 1024, 32)))
        val empty = mutableStateOf(false)
        restore.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.NONE, LocalDensity provides Density(2f, 1.6f)) {
                    LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = 1)) {
                        item { Spacer(Modifier.height(500.dp)) }
                        item(key = "activity") {
                            ActivityModule(
                                if (empty.value) months.map { it.copy(count = 0) } else months,
                                if (empty.value) emptyMap() else works,
                            )
                        }
                        item { Spacer(Modifier.height(800.dp)) }
                    }
                }
            }
        }
        val january = compose.onNodeWithContentDescription("2026年1月，1024 条记录")
        val before = january.assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
        assertTrue(before.right - before.left >= 48.dp)
        val may = compose.onNodeWithContentDescription("2026年5月，0 条记录")
        assertTrue(may.assertHasNoClickAction().getUnclippedBoundsInRoot().top >= before.bottom)
        january.performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("2026年1月记录").assertIsDisplayed()
        compose.onNodeWithText("1024 条记录，其中重看 32 条").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("金色山丘").assertIsDisplayed()
        click("关闭")
        compose.onNodeWithText("金色山丘").assertDoesNotExist()
        assertEquals(before, january.assertIsDisplayed().getUnclippedBoundsInRoot())
        january.performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { empty.value = true }
        compose.onNodeWithText("金色山丘").assertDoesNotExist()
        compose.onNodeWithText("这段时间还没有打卡或重看记录。").assertIsDisplayed()
        compose.runOnIdle { empty.value = false }
        compose.onNodeWithText("金色山丘").assertDoesNotExist()
    }

    @Test
    fun bothLayoutsOpenOnlyTheRequestedMetricAndRespectLegacyHiddenKeys() {
        val layout = mutableStateOf(StatisticsLayoutStyle.CLASSIC)
        val hidden = mutableStateOf(StatisticsMetric.parseSet("streak,watch_hours,average_rating"))
        val selected = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                OverviewModule(
                    state = StatisticsUiState(totalAnime = 86, animeCount = 71, bookCount = 11, liveActionCount = 4),
                    hiddenMetrics = hidden.value,
                    onLibrarySelected = { selected.add(it.storageKey) },
                    layout = layout.value,
                )
            }
        }
        for (style in StatisticsLayoutStyle.entries) {
            compose.runOnIdle { layout.value = style }
            compose.onNodeWithText("动画估算时长").assertDoesNotExist()
            compose.onNodeWithText("连续打卡").assertDoesNotExist()
            listOf("总收录", "动画", "书籍", "真人影视").forEach(::click)
        }
        val expected = listOf("total", "anime", "book", "live_action")
        assertEquals(expected + expected, selected)
        compose.runOnIdle { hidden.value = StatisticsMetric.parseSet("book,live_action") }
        compose.onNodeWithText("书籍").assertDoesNotExist()
        compose.onNodeWithText("真人影视").assertDoesNotExist()
        compose.onNodeWithText("动画估算时长").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h820dp-xhdpi")
    fun longStatusDoesNotPushProgressOffScreenAndOnlyDetailDensityResizesCards() {
        val state = StatusAnimeUiState(
            metric = StatisticsMetric.BOOK,
            animes = listOf(AnimeEntity(id = 1, title = "小路", subjectType = "book",
                status = "这是一条非常长的自定义阅读状态", watchedEpisodes = 248, totalEpisodes = 360)),
        )
        val settings = mutableStateOf(AppearanceSettings())
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, 1.4f)) {
                    StatusAnimeContent(state, settings.value, {}, {})
                }
            }
        }
        fun titleStart() = compose.onNodeWithText("小路", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left
        val start = titleStart()
        val progress = compose.onNodeWithText("248/360 话", useUnmergedTree = true).assertIsDisplayed()
        val status = compose.onNodeWithText(state.animes.single().status, useUnmergedTree = true).assertIsDisplayed()
        val track = progress.fetchSemanticsNode().boundsInRoot
        val badge = status.fetchSemanticsNode().boundsInRoot
        assertTrue("progress=$track status=$badge", track.top >= badge.bottom)
        compose.runOnIdle { settings.value = settings.value.copy(contentDensity = com.animeow.app.ui.theme.ContentDensity.COMPACT) }
        assertEquals(start, titleStart(), 0.5f)
        compose.runOnIdle { settings.value = settings.value.copy(statisticsDensity = com.animeow.app.ui.theme.ContentDensity.COMPACT) }
        assertTrue(titleStart() < start)
        progress.assertIsDisplayed()
    }

    @Test
    fun detailSearchSurvivesRestorationAndOpensTheFilteredBook() {
        var opened = 0L
        val state = StatusAnimeUiState(
            metric = StatisticsMetric.BOOK,
            animes = listOf(
                AnimeEntity(id = 1, title = "山", subjectType = "book"),
                AnimeEntity(id = 2, title = "海", subjectType = "book", status = "在看", watchedEpisodes = 3),
            ),
            readingLabels = mapOf("在看" to "在读"),
        )
        val restore = StateRestorationTester(compose)
        restore.setContent {
            MaterialTheme {
                StatusAnimeContent(state, AppearanceSettings(), onBack = {}, onAnimeClick = { opened = it })
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("海")
        compose.onNodeWithText("1 / 2 部作品").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("1 / 2 部作品").assertIsDisplayed()
        compose.onNodeWithText("山").assertDoesNotExist()
        compose.onNodeWithText("在读").assertIsDisplayed()
        click("3/? 话")
        assertEquals(2L, opened)
    }

    @Test
    fun bothTagChartsExplainOverlapAndRetainTagActionsAndModuleSpecificEmptyStates() {
        val chart = mutableStateOf(StatisticsChartStyle.DONUT)
        val tags = mutableStateOf(listOf(NamedCount("旅行", 2, id = 18)))
        val opened = mutableListOf<Long>()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.NONE) {
                    Column {
                        TagDistribution(tags.value, chart.value, {}, { opened.add(it) })
                        RatingDistribution(listOf(NamedCount("9.0–10.0", 1)))
                    }
                }
            }
        }
        for (style in StatisticsChartStyle.entries) {
            compose.runOnIdle {
                chart.value = style
                tags.value = listOf(NamedCount("旅行", 2, id = 18))
            }
            compose.onNodeWithText("同一作品可计入多个标签", substring = true).assertIsDisplayed()
            compose.onNodeWithText("1 部作品已评分", substring = true).assertIsDisplayed()
            click("旅行")
            compose.runOnIdle { tags.value = emptyList() }
            compose.onNodeWithText("暂无标签偏好数据").assertIsDisplayed()
        }
        assertEquals(listOf(18L, 18L), opened)
    }
}
