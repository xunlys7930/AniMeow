package com.animeow.app.data.agent.llm

import com.animeow.app.data.agent.model.ToolCallRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SseFrameAssemblerTest {

    @Test
    fun `gemini thought_signature is preserved and subsequent empty deltas do not overwrite it`() {
        val assembler = SseFrameAssembler()
        assembler.ingestDataLine(
            """
            {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_g1","type":"function","function":{"name":"get_library_overview","arguments":"{}"},"extra_content":{"google":{"thought_signature":"sig_abc_123"}}}]}}]}
            """.trimIndent(),
        )
        assembler.ingestDataLine(
            """
            {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":""}}]}}]}
            """.trimIndent(),
        )
        assembler.ingestDataLine("""{"choices":[{"finish_reason":"tool_calls"}]}""")
        assembler.ingestDataLine("[DONE]")

        val outcome = assembler.finalize() as SseAssembleOutcome.Complete
        assertEquals(1, outcome.toolCalls.size)
        val record = outcome.toolCalls.first()
        assertNotNull(record.extraContent)
        assertEquals("sig_abc_123", record.extraContent!!.getJSONObject("google").getString("thought_signature"))

        // Storage roundtrip and wire serialization keep snake_case "extra_content"
        val roundtrip = ToolCallRecord.listFromStorageString(ToolCallRecord.listToStorageString(outcome.toolCalls)).first()
        val wire = roundtrip.toOpenAiWireJson()
        assertTrue(wire.has("extra_content"))
        assertEquals("sig_abc_123", wire.getJSONObject("extra_content").getJSONObject("google").getString("thought_signature"))
    }

    @Test
    fun `standard tool call without extra_content omits extra_content key on wire`() {
        val record = ToolCallRecord(id = "call_1", name = "query_library", argumentsJson = """{"limit":5}""")
        val wire = record.toOpenAiWireJson()
        assertFalse(wire.has("extra_content"))
        assertEquals("query_library", wire.getJSONObject("function").getString("name"))
    }

    @Test
    fun `concurrent tool calls all with index 0 and distinct ids are split cleanly`() {
        val assembler = SseFrameAssembler()
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"get_library_overview","arguments":"{"},"extra_content":{"google":{"thought_signature":"s1"}}}]}}]}""",
        )
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]}}]}""",
        )
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c2","type":"function","function":{"name":"query_library","arguments":"{\"limit\":"}}]}}]}""",
        )
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"5}"}}]}}]}""",
        )
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c3","type":"function","function":{"name":"get_broadcast_calendar","arguments":"{}"}}]}}]}""",
        )
        assembler.ingestDataLine("""{"choices":[{"finish_reason":"tool_calls"}]}""")

        val outcome = assembler.finalize() as SseAssembleOutcome.Complete
        assertEquals(3, outcome.toolCalls.size)
        assertEquals("get_library_overview", outcome.toolCalls[0].name)
        assertEquals("{}", outcome.toolCalls[0].argumentsJson)
        assertNotNull(outcome.toolCalls[0].extraContent)

        assertEquals("query_library", outcome.toolCalls[1].name)
        assertEquals("""{"limit":5}""", outcome.toolCalls[1].argumentsJson)
        assertEquals(null, outcome.toolCalls[1].extraContent)

        assertEquals("get_broadcast_calendar", outcome.toolCalls[2].name)
        assertEquals("{}", outcome.toolCalls[2].argumentsJson)
    }

    @Test
    fun `standard interleaved index 0 and index 1 chunks assemble separately`() {
        val assembler = SseFrameAssembler()
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"tool_a","arguments":"{\"x\":"}},{"index":1,"id":"b","function":{"name":"tool_b","arguments":"{\"y\":"}}]}}]}""",
        )
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}},{"index":1,"function":{"arguments":"2}"}}]}}]}""",
        )
        assembler.ingestDataLine("[DONE]")

        val outcome = assembler.finalize() as SseAssembleOutcome.Complete
        assertEquals(2, outcome.toolCalls.size)
        assertEquals("tool_a", outcome.toolCalls[0].name)
        assertEquals("""{"x":1}""", outcome.toolCalls[0].argumentsJson)
        assertEquals("tool_b", outcome.toolCalls[1].name)
        assertEquals("""{"y":2}""", outcome.toolCalls[1].argumentsJson)
    }

    @Test
    fun `stream without done or finish_reason is treated as interrupted`() {
        val assembler = SseFrameAssembler()
        assembler.ingestDataLine("""{"choices":[{"delta":{"content":"说到一半"}}]}""")
        val outcome = assembler.finalize()
        assertTrue(outcome is SseAssembleOutcome.StreamInterrupted)
        assertEquals("说到一半", (outcome as SseAssembleOutcome.StreamInterrupted).partialContent)
    }

    @Test
    fun `parses deepseek and openai cached prompt tokens`() {
        val ds = SseFrameAssembler()
        ds.ingestDataLine("""{"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1000,"completion_tokens":20,"prompt_cache_hit_tokens":880}}""")
        val dsRes = ds.finalize() as SseAssembleOutcome.Complete
        assertEquals(880, dsRes.usage?.cachedPromptTokens)

        val oai = SseFrameAssembler()
        oai.ingestDataLine("""{"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":500,"completion_tokens":10,"prompt_tokens_details":{"cached_tokens":400}}}""")
        val oaiRes = oai.finalize() as SseAssembleOutcome.Complete
        assertEquals(400, oaiRes.usage?.cachedPromptTokens)
    }
}
