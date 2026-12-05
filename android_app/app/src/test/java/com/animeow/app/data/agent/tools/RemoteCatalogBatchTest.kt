package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.remote.RemoteHttpException
import com.animeow.app.data.remote.RemoteSearchCooldown
import java.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteCatalogBatchTest {
    @Test
    fun `batch returns completed results and leaves a timed out query pending`() = runBlocking {
        val result = SearchRemoteCatalogTool.searchBatch(listOf("先查", "超时", "下批"), WorkKind.ANIME, budgetMillis = 1_000L) { keyword ->
            if (keyword == "超时") awaitCancellation()
            ToolExecutionResult.ok(JSONObject().put("returnedCount", 2))
        }
        val completed = result.payload.getJSONArray("results")
        assertEquals(1, completed.length())
        assertEquals(2, completed.getJSONObject(0).getJSONObject("result").getInt("returnedCount"))
        val pending = result.payload.getJSONArray("pendingKeywords")
        assertEquals("超时", pending.getString(0))
        assertEquals("下批", pending.getString(1))
    }

    @Test
    fun `batch stops after throttling and retains the preceding match`() = runBlocking {
        val calls = mutableListOf<String>()
        val result = SearchRemoteCatalogTool.searchBatch(listOf("有结果", "限流", "稍后"), WorkKind.BOOK) { keyword ->
            calls += keyword
            if (keyword == "限流") {
                ToolExecutionResult.validationError("稍后再试", "REMOTE_SEARCH_RATE_LIMIT")
            } else ToolExecutionResult.ok(JSONObject().put("returnedCount", 1))
        }
        assertEquals(listOf("有结果", "限流"), calls)
        assertEquals(2, result.payload.getJSONArray("results").length())
        assertEquals("稍后", result.payload.getJSONArray("pendingKeywords").getString(0))
    }

    @Test
    fun `cooldown honors server retry hints and increases fallback for repeated limits`() {
        var elapsed = 0L
        val wall = Instant.parse("2026-11-27T12:00:00Z").toEpochMilli()
        val cooldown = RemoteSearchCooldown(elapsedMillis = { elapsed }, wallMillis = { wall })

        cooldown.limit("12")
        elapsed = 11_999
        assertEquals(429, assertThrows(RemoteHttpException::class.java, cooldown::check).statusCode)
        elapsed = 12_000
        cooldown.check()
        cooldown.limit(null)
        elapsed = 21_999
        assertThrows(RemoteHttpException::class.java, cooldown::check)
        elapsed = 22_000
        cooldown.check()
        cooldown.success()

        cooldown.limit("Fri, 27 Nov 2026 12:00:20 GMT")
        elapsed = 41_999
        assertThrows(RemoteHttpException::class.java, cooldown::check)
        elapsed = 42_000
        cooldown.check()
    }
}
