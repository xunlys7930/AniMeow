package com.animeow.app.ui.calendar

import android.app.Application
import android.app.Instrumentation
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.local.*
import com.animeow.app.data.preferences.*
import com.animeow.app.ui.anime.watchTargetIndex
import com.animeow.app.ui.anime.workCheckIns
import com.animeow.app.ui.navigation.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class CalendarWatchTargetTest {
    private val date = LocalDate.of(2026, 12, 31)

    @Test fun switchingZoneRebuildsLocalTimesWithoutDuplicatingTheYearEndCompletion() {
        val work = AnimeEntity(id = 7, title = "跨年", totalEpisodes = 12, watchFinishDate = "2026-12-31")
        val entries = listOf(
            WatchRecordEntity(1, 7, 12, status = "completed", recordDate = "2026-12-31T23:30:00-05:00"),
            WatchRecordEntity(2, 7, 11, recordDate = "2026-12-13T23:30:00Z"),
            WatchRecordEntity(3, 7, 10, recordDate = "2026-12-10"),
        )
        val repeats = listOf(RewatchEvent("again", 7, 1, "round", "PLAYBACK", 1, 12, "2026-12-13T23:30:00Z"))
        for (zone in listOf(ZoneId.of("UTC"), ZoneId.of("Asia/Shanghai"), ZoneId.of("America/New_York"))) {
            val events = buildCalendarEvents(listOf(work), entries, YearMonth.from(date), repeats, zone)
            val checks = workCheckIns(entries, 7, zone)
            assertEquals(1, events.count { it.type == CalendarEventType.WATCH_FINISH })
            checks.forEach { check ->
                val event = events.single { it.watchRecordId == check.record.id }
                assertEquals(check.date, event.date)
                assertEquals(check.time?.let { "打卡于 $it" }, event.time)
            }
            val day = if (zone.id == "Asia/Shanghai") 14 else 13
            assertEquals(day, events.single { it.id == "rewatch-again" }.date.dayOfMonth)
            assertEquals(day, events.single { it.watchRecordId == 2L }.date.dayOfMonth)
            assertEquals(LocalDate.of(2026, 12, 10), events.single { it.watchRecordId == 3L }.date)
        }
    }

    @Test fun onlyAutomaticTodayFollowsMidnightAndManualHistoryStaysOnItsDay() {
        val old = LocalCalendarDay(ZoneId.of("UTC"), date)
        val next = LocalCalendarDay(ZoneId.of("Asia/Shanghai"), date.plusDays(1))
        val today = CalendarSelection(old)
        assertEquals(next.today, today.withClock(next).day)
        assertEquals(date, today.select(date).withClock(next).day)
        val manual = today.select(date.minusDays(4), "record-3").withClock(next)
        assertEquals(date.minusDays(4), manual.day)
        assertEquals("record-3", manual.eventId)
        assertEquals(next.zone, manual.clock.zone)
    }

    @Test fun oldDateOnlyLinksStillWorkAndEventKeysAreEncodedBothWays() {
        val key = "rewatch-含空格 /?&="
        val old = calendarWatchDateRoute(date)
        assertTrue(old.endsWith("?watchDate=2026-12-31"))
        assertEquals("library/watch-records?work=7&episode=5", workRecordsRoute(7, 5))
        for (route in listOf(calendarWatchDateRoute(date, key), workRecordsRoute(7, 5, key))) {
            val uri = android.net.Uri.parse("app://local/$route")
            assertEquals(key, uri.getQueryParameter(WATCH_EVENT_ARG))
            assertFalse(route.contains("含空格"))
        }
    }

    @Test fun exactEventSurvivesDuplicatesAndUnassignedHistoryHasNoInventedTime() {
        val work = AnimeEntity(id = 7, title = "同名", totalEpisodes = 12)
        val entries = (1..1000).map {
            WatchRecordEntity(it.toLong(), 7, 5, recordDate = date.toString())
        } + WatchRecordEntity(1001, 8, 5, recordDate = date.toString())
        val repeat = RewatchEvent("same", 7, 1, "round", "PLAYBACK", 5, 12, date.toString())
        val events = buildCalendarEvents(listOf(work, work.copy(id = 8)), entries, YearMonth.from(date), listOf(repeat))
        assertEquals(1002, events.size)
        assertEquals(7L, events.watchTarget("record-1", date)?.animeId)
        assertEquals(8L, events.watchTarget("record-1001", date)?.animeId)
        assertEquals(5, events.watchTarget("rewatch-same", date)?.watchEpisode)
        assertNull(events.watchTarget("record-1", date.plusDays(1)))
        assertNull(events.watchTarget("record-1002", date))
        assertNull(events.watchTarget("record-1", date)?.time)
        val rounds = watchRounds(listOf(repeat)).map { it to it.episodes }
        val history = workCheckIns(entries, 7)
        assertEquals(4, watchTargetIndex("rewatch-same", rounds, history))
        assertEquals(6, watchTargetIndex("record-1000", rounds, history))
        assertEquals(1005, watchTargetIndex("record-1", rounds, history))
        assertNull(watchTargetIndex("record-1001", rounds, history))
        val undo = repeat.copy(id = "undo", sequence = 2, action = "UNDO")
        assertNull(buildCalendarEvents(listOf(work), emptyList(), YearMonth.from(date), listOf(repeat, undo))
            .watchTarget("rewatch-same", date))
    }

    @Test fun filteringDoesNotHideTheOneTimeTargetOrOverwritePreferences() = runBlocking {
        val singleton = AniMeowDatabase::class.java.getDeclaredField("instance").apply { isAccessible = true; set(null, null) }
        val app = Instrumentation.newApplication(AniMeowApplication::class.java, RuntimeEnvironment.getApplication()) as AniMeowApplication
        val store = ViewModelStore()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val prefs = CalendarPreferences(app)
        val before = prefs.snapshot()
        try {
            val settings = before.copy(hiddenModules = setOf(CalendarModule.SCHEDULE),
                enabledEventTypes = setOf(CalendarEventType.BROADCAST.storageKey))
            prefs.save(settings)
            val dao = app.database.libraryDao()
            val work = dao.insertAnime(AnimeEntity(title = "跨年"))
            val stamp = date.atTime(21, 15).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
            val id = dao.insertWatchRecord(WatchRecordEntity(animeId = work, episode = 5, recordDate = stamp))
            dao.insertWatchRecord(WatchRecordEntity(animeId = work, episode = 5, recordDate = date.toString()))
            val model = CalendarViewModel(app)
            store.put("calendar", model)
            scope.launch { model.state.collect() }
            model.openWatchDate(date, "record-$id")
            waitFor { model.state.value.focusRequested }
            assertTrue(model.state.value.selectedEvents.isEmpty())
            assertEquals(id, model.state.value.focusedRecord?.watchRecordId)
            assertEquals("打卡于 21:15", model.state.value.focusedRecord?.time)
            model.dismissWatchTarget()
            waitFor { !model.state.value.focusRequested }
            model.selectDate(date.plusDays(1))
            waitFor { model.state.value.selectedDate == date.plusDays(1) }
            assertEquals(YearMonth.of(2027, 1), model.state.value.visibleMonth)
            model.openWatchDate(date, "record-$id")
            model.setMode(CalendarMode.AGENDA)
            waitFor { model.state.value.mode == CalendarMode.AGENDA }
            assertEquals(date.plusDays(1), model.state.value.selectedDate)
            assertFalse(model.state.value.focusRequested)
            assertEquals(settings, prefs.snapshot())
            // Keep the same visible month while changing zone, without touching the host clock.
            val origin = LocalDate.of(2026, 12, 13)
            val late = dao.insertWatchRecord(WatchRecordEntity(
                animeId = work, episode = 4, recordDate = "2026-12-13T23:30:00Z"))
            prefs.save(settings.copy(enabledEventTypes = setOf(CalendarEventType.WATCH_RECORD.storageKey)))
            model.selectDate(origin)
            model.syncClock(LocalCalendarDay(ZoneId.of("UTC"), origin))
            waitFor { model.state.value.selectedEvents.any { it.watchRecordId == late && it.time == "打卡于 23:30" } }
            model.syncClock(LocalCalendarDay(ZoneId.of("Asia/Shanghai"), origin.plusDays(1)))
            waitFor { model.state.value.eventsByDate[origin.plusDays(1)].orEmpty()
                .any { it.watchRecordId == late && it.time == "打卡于 07:30" } }
            assertEquals(origin, model.state.value.selectedDate)
            assertEquals(origin.plusDays(1), model.state.value.today)
            assertFalse(model.state.value.selectedEvents.any { it.watchRecordId == late })
            val index = model.state.value.index
            model.selectDate(origin.plusDays(1))
            waitFor { model.state.value.selectedEvents.any { it.watchRecordId == late } }
            assertSame(index, model.state.value.index)
        } finally {
            scope.cancel()
            store.clear()
            prefs.save(before)
            app.database.close()
            singleton.set(null, null)
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("日历状态未同步")
    }
}
