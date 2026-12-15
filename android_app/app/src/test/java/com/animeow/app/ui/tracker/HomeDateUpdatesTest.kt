package com.animeow.app.ui.tracker

import java.time.LocalDate
import java.time.ZoneId
import com.animeow.app.ui.calendar.LocalCalendarDay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class HomeDateUpdatesTest {
    @Test fun foregroundRefreshPublishesNewDateWithoutWaitingForMinuteTick() = runBlocking {
        val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var today = LocalCalendarDay(ZoneId.of("UTC"), LocalDate.of(2026, 10, 25))
        val clock = MutableStateFlow(today)
        val dates = mutableListOf<LocalCalendarDay>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { homeDateUpdates(refresh, clock) { today }.take(3).toList(dates) }
        withTimeout(2000) { while (dates.isEmpty()) yield() }
        refresh.emit(Unit)
        yield()
        assertEquals(1, dates.size)
        today = today.copy(today = today.today.plusDays(1))
        refresh.emit(Unit)
        withTimeout(2000) { while (dates.size < 2) yield() }
        clock.value = today.copy(zone = ZoneId.of("Asia/Shanghai"))
        withTimeout(2000) { job.join() }
        assertEquals(listOf(25, 26, 26), dates.map { it.today.dayOfMonth })
        assertEquals(ZoneId.of("Asia/Shanghai"), dates.last().zone)
    }
}
