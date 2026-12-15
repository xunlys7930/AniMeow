package com.animeow.app.ui.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.animeow.app.data.preferences.CalendarDisplaySettings
import com.animeow.app.data.preferences.CalendarPreferences
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.preferences.CollectionPosterPreset
import com.animeow.app.data.preferences.DiscoveryDisplayConfig
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.data.preferences.withCollectionPosterStyle
import com.animeow.app.data.remote.RemoteAnime
import com.animeow.app.data.remote.RemoteCatalogSource
import com.animeow.app.ui.calendar.CalendarEvent
import com.animeow.app.ui.calendar.CalendarEventType
import com.animeow.app.ui.calendar.CalendarEventIndex
import com.animeow.app.ui.calendar.CalendarUiState
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.ContentDensity
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Version224LayoutTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    @Config(qualifiers = "w320dp-h880dp-port-xhdpi")
    fun compactLargeTypeKeepsTheSixthWeekAndOverflowCountReadable() {
        val date = LocalDate.of(2026, 8, 31)
        val events = List(103) { index ->
            CalendarEvent("event-$index", index.toLong(), date, "样本", "", CalendarEventType.WATCH_RECORD,
                coverUrl = if (index == 0) "file:///missing-fixture.jpg" else null)
        }
        var settings by mutableStateOf(CalendarDisplaySettings(
            density = com.animeow.app.data.preferences.CalendarContentDensity.COMPACT,
            markerStyle = com.animeow.app.data.preferences.CalendarMarkerStyle.COUNT,
        ))
        var clicked: LocalDate? = null
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 1.5f)) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            MonthGrid(CalendarUiState(selectedDate = date, visibleMonth = java.time.YearMonth.from(date),
                                index = CalendarEventIndex(events), displaySettings = settings)) { clicked = it }
                        }
                    }
                }
            }
            controller.visible()
            var before = 0f
            for (covers in listOf(false, true)) {
                compose.runOnIdle { settings = settings.copy(showDateCovers = covers) }
                val day = compose.onNodeWithText("31", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val count = compose.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                org.junit.Assert.assertTrue("date=$day count=$count", day.bottom <= count.top && count.height >= 30f)
                compose.onNodeWithText("28", useUnmergedTree = true).assertIsDisplayed()
                if (!covers) before = day.top
                if (covers) {
                    // Five empty weeks must not gain 170 dp because the sixth week has a picture.
                    org.junit.Assert.assertEquals(before, day.top, 1f)
                    val cover = compose.onNodeWithContentDescription("日期封面 · 样本", useUnmergedTree = true)
                        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    org.junit.Assert.assertTrue(day.bottom <= cover.top && cover.bottom <= count.top)
                }
            }
            compose.onNodeWithText("31").performClick()
            org.junit.Assert.assertEquals(date, clicked)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h800dp-port-xhdpi")
    fun weeklyOverflowAndDayLabelsRemainOnOneLineAtDoubleFontScale() {
        val day = LocalDate.of(2026, 8, 31)
        val events = List(103) { index ->
            CalendarEvent("event-$index", 1L, day, "周一", "", CalendarEventType.WATCH_RECORD)
        } + CalendarEvent("next", 2L, day.plusDays(1), "周二", "", CalendarEventType.WATCH_RECORD)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                var selected by remember { mutableStateOf(day) }
                MaterialTheme {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                        WeekContent(CalendarUiState(selectedDate = selected, index = CalendarEventIndex(events)), { selected = it }, {}, {}, {})
                    }
                }
            }
            controller.visible()
            val count = compose.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            count.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            org.junit.Assert.assertEquals(1, layouts.single().lineCount)
            org.junit.Assert.assertFalse(layouts.single().hasVisualOverflow)
            compose.onNodeWithText("二").performClick()
            compose.onNodeWithText("周二").assertIsDisplayed()
        }
    }

    @Test fun hiddenScheduleShowsOnlyTheLinkedRecordAndRepeatMenuCannotDeleteIt() {
        val date = LocalDate.of(2026, 8, 31)
        val repeat = CalendarEvent("rewatch-a", 9, date, "重看作品", "二刷 · 第 5 集",
            CalendarEventType.WATCH_RECORD, watchEpisode = 5)
        var focus by mutableStateOf(true)
        var opened: CalendarEvent? = null
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                MaterialTheme {
                    val state = CalendarUiState(selectedDate = date,
                        displaySettings = CalendarDisplaySettings(hiddenModules = setOf(com.animeow.app.data.preferences.CalendarModule.SCHEDULE)),
                        focusRequested = focus, focusedRecord = repeat)
                    if (focus) CalendarWatchFocus(state) { focus = false }
                    else WeekContent(state.copy(index = CalendarEventIndex(listOf(repeat))), {}, {}, {}, {}, { opened = it })
                }
            }
            controller.visible()
            compose.onNodeWithText("二刷 · 第 5 集").assertIsDisplayed()
            compose.onNodeWithText("这条记录仅在这里临时显示，日历筛选和布局保持不变。").assertIsDisplayed()
            compose.onNodeWithText("查看日历").performClick()
            compose.onNodeWithContentDescription("记录操作").performClick()
            compose.onNodeWithText("删除这条记录").assertDoesNotExist()
            compose.onNodeWithText("修改观看日期").assertDoesNotExist()
            compose.onNodeWithText("查看本集记录").performClick()
            org.junit.Assert.assertEquals(repeat, opened)
        }
    }

    @Test fun localImageReachesBothCoverSlotsAndEmptyWeekKeepsItsHeight() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val file = File(activity.cacheDir, "calendar-test-cover.png")
            val color = android.graphics.Color.rgb(211, 40, 97)
            val sample = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
            sample.eraseColor(color)
            file.outputStream().use { sample.compress(Bitmap.CompressFormat.PNG, 100, it) }
            sample.recycle()
            val date = LocalDate.of(2026, 11, 3)
            val url = mutableStateOf<String?>(null)
            val dates = mutableStateOf(false)
            activity.setContent {
                MaterialTheme {
                    WeekContent(CalendarUiState(selectedDate = date,
                        index = CalendarEventIndex(listOf(CalendarEvent("test", 1, date, "样本", "", CalendarEventType.AIR_DATE, coverUrl = url.value))),
                        displaySettings = CalendarDisplaySettings(showDateCovers = dates.value)), {}, {}, {}, {})
                }
            }
            controller.visible()
            val title = compose.onNodeWithText("样本", useUnmergedTree = true)
            val top = title.fetchSemanticsNode().boundsInRoot.top
            compose.runOnIdle { dates.value = true }
            org.junit.Assert.assertEquals(top, title.fetchSemanticsNode().boundsInRoot.top, 0.5f)
            compose.runOnIdle { url.value = file.toURI().toString() }
            val centers = listOf("日期", "日程").map {
                compose.onNodeWithContentDescription("${it}封面 · 样本", useUnmergedTree = true)
                    .assertIsDisplayed().fetchSemanticsNode().boundsInWindow.center
            }
            val root = activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                compose.waitUntil(5000) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.runOnIdle {
                        root.draw(Canvas(bitmap))
                        centers.all { bitmap.getPixel(it.x.toInt(), it.y.toInt()) == color }
                    }
                }
            } finally { bitmap.recycle(); file.delete() }
        }
    }

    @Test fun calendarCoversAreIndependentAndSurviveReopening() {
        val date = LocalDate.of(2026, 11, 3)
        val events = listOf(
            CalendarEvent("no-cover", 1, date, "无图", "", CalendarEventType.AIR_DATE),
            CalendarEvent("cover", 2, date, "有图", "", CalendarEventType.AIR_DATE, coverUrl = "file:///missing-fixture.jpg"),
        )
        val month = mutableStateOf(false)
        val config = mutableStateOf(CalendarDisplaySettings())
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent {
                MaterialTheme {
                    Column {
                        CalendarCoverControls(config.value, { config.value = config.value.copy(showCovers = it) },
                            { config.value = config.value.copy(showDateCovers = it) })
                        val state = CalendarUiState(selectedDate = date, visibleMonth = java.time.YearMonth.from(date),
                            index = CalendarEventIndex(events), displaySettings = config.value)
                        if (month.value) MonthGrid(state) {} else WeekContent(state, {}, {}, {}, {})
                    }
                }
            }
            controller.visible()
            val agenda = compose.onNodeWithContentDescription("日程封面 · 有图", useUnmergedTree = true)
            val day = compose.onNodeWithContentDescription("日期封面 · 有图", useUnmergedTree = true)
            agenda.assertExists()
            day.assertDoesNotExist()
            compose.onNodeWithText("显示日期格封面").performClick()
            day.assertIsDisplayed()
            agenda.assertExists()
            compose.onNodeWithText("显示日程封面").performClick()
            day.assertIsDisplayed()
            agenda.assertDoesNotExist()
            runBlocking {
                val prefs = CalendarPreferences(activity)
                val before = prefs.snapshot()
                try {
                    prefs.save(config.value)
                    org.junit.Assert.assertEquals(config.value, CalendarPreferences(activity).snapshot())
                } finally { prefs.save(before) }
            }
            compose.runOnIdle { month.value = true }
            day.assertIsDisplayed()
            compose.onNodeWithText("显示日期格封面").performClick()
            day.assertDoesNotExist()
        }
    }

    @Test fun selectingAnotherDayReplacesTheAgendaAndAnEmptyDayHasItsOwnMessage() {
        val start = LocalDate.of(2026, 11, 10)
        val events = listOf(
            CalendarEvent("first", 1, start, "周二的日程", "", CalendarEventType.AIR_DATE),
            CalendarEvent("second", 2, start.plusDays(1), "周三的日程", "", CalendarEventType.AIR_DATE),
        )
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                var date by remember { mutableStateOf(start) }
                MaterialTheme { WeekContent(CalendarUiState(selectedDate = date, index = CalendarEventIndex(events)), { date = it }, {}, {}, {}) }
            }
            controller.visible()
            compose.onNodeWithText("周二的日程").assertIsDisplayed()
            compose.onNodeWithText("周三的日程").assertDoesNotExist()
            compose.onNodeWithText("11").performClick()
            compose.onNodeWithText("周三的日程").assertIsDisplayed()
            compose.onNodeWithText("周二的日程").assertDoesNotExist()
            compose.onNodeWithText("12").performClick()
            compose.onNodeWithText("当天没有日历事件").assertIsDisplayed()
        }
    }

    @Test fun narrowSearchCardsAndBothCollectionPresetsRenderTheirImportantFacts() {
        for (dark in listOf(false, true)) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val work = AnimeEntity(title = "用于预览的较长动画标题", status = "在看", rating = 88,
                    coverUrl = "android.resource://${activity.packageName}/drawable/preview_cover",
                    watchedEpisodes = 3, totalEpisodes = 12, broadcastDay = 4)
                val results = (1..4).map { index ->
                    RemoteAnime(RemoteCatalogSource.BANGUMI, index.toString(), "结果 $index",
                        coverUrl = work.coverUrl, episodes = index + 20, airDate = "1998-10-0$index")
                }
                activity.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 1.3f)) {
                        MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                            Surface {
                                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    DiscoveryGridRow(results, DiscoveryDisplayConfig(gridColumns = 4, density = ContentDensity.COMPACT),
                                        6.dp, onClick = {}, onImport = {})
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CollectionPosterPreset.entries.forEach { preset ->
                                            Column(Modifier.weight(1f)) {
                                                PosterAnimeCard(work, AppearanceSettings().withCollectionPosterStyle(), preset.apply(TrackerSettings()),
                                                    selected = false, onClick = {}, onLongClick = {}, swipeEnabled = false, onSwipe = { _, _ -> })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                controller.visible()
                compose.onNodeWithText("21 集", substring = true).assertIsDisplayed()
                compose.onNodeWithText("1998-10-01", substring = true).assertIsDisplayed()
                compose.onNodeWithText("周四更新", substring = true).assertIsDisplayed()
                val root = activity.window.decorView
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                val file = File("../../build/android-2.2.4-layout/${if (dark) "dark" else "light"}.png")
                file.parentFile!!.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
    }
}
