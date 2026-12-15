package com.animeow.app.ui.discovery

import com.animeow.app.data.remote.BroadcastDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DailyBroadcastRequestTest {
    private val date = LocalDate.of(2026, 12, 31)
    private val request = DailyBroadcastState(date, date, ZoneId.of("Asia/Shanghai"), Instant.EPOCH)
    private val stale = BroadcastDay(emptyList(), listOf("旧放送"), Instant.EPOCH)
    private val fresh = BroadcastDay(emptyList(), emptyList(), Instant.EPOCH.plusSeconds(30))

    @Test fun lateResponseAndFailureCannotReplaceAnotherDateOrZone() = runBlocking {
        for (next in listOf(request.copy(date = date.plusDays(1)), request.copy(zone = ZoneId.of("UTC")))) {
            val state = MutableStateFlow(request)
            state.completeBroadcastLoad(request) { state.value = next; stale }
            assertEquals(next, state.value)
            state.completeBroadcastLoad(next) { fresh }
            state.completeBroadcastLoad(request) { error("旧任务失败") }
            assertEquals(next.copy(loading = false, data = fresh), state.value)
        }
    }

    @Test fun cancelledFallbackCannotEndSameDayRefreshOrPublishAnError() = runBlocking {
        for (fails in listOf(false, true)) {
            val state = MutableStateFlow(request)
            val previous = launch(start = CoroutineStart.UNDISPATCHED) {
                state.completeBroadcastLoad(request) {
                    try { awaitCancellation() } catch (_: CancellationException) {
                        if (fails) error("旧任务失败")
                        stale
                    }
                }
            }
            state.value = request.copy(date = date.plusDays(1))
            state.value = request
            previous.cancelAndJoin()
            assertEquals(request, state.value)
            state.completeBroadcastLoad(request) { fresh }
            assertSame(fresh, state.value.data)
            assertFalse(state.value.loading)
        }
    }

    @Test fun currentRefreshKeepsLastGoodResultAndClockUpdateOnFailure() = runBlocking {
        val state = MutableStateFlow(request.copy(data = fresh))
        val tick = Instant.EPOCH.plusSeconds(60)
        state.completeBroadcastLoad(state.value) {
            state.value = state.value.copy(now = tick)
            error("请重试")
        }
        assertEquals(request.copy(now = tick, data = fresh, loading = false, error = "请重试"), state.value)
        state.completeBroadcastLoad(state.value) { fresh }
        assertNull(state.value.error)
    }
}
