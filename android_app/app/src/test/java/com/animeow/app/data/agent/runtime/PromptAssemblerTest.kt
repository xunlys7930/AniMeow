package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.llm.classifyLlmHttpError
import com.animeow.app.data.agent.model.AgentErrorCategory
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.agent.model.ToolCallRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PromptAssemblerTest {

    @Test
    fun `static system prompt does not contain dynamic dates or counts`() {
        val p1 = PromptAssembler.buildStaticSystemPrompt(AgentPersona.DEFAULT, "")
        val p2 = PromptAssembler.buildStaticSystemPrompt(AgentPersona.DEFAULT, "")
        assertEquals(p1, p2)
        assertTrue(p1.contains("藏品库"))
        assertTrue(p1.contains("progressTotalUnknown"))
    }

    @Test
    fun `both roleplay modes keep the three track anchor off the cached prefix and stored history`() {
        val prior = AgentMessageEntity(id = 1, sessionId = 1, role = "user", content = "早上的话题", createdAt = "t1")
        val current = prior.copy(id = 2, content = "继续聊吧", createdAt = "t2")
        for (mode in listOf(PersonaMode.PURE_ROLEPLAY, PersonaMode.ASSISTANT_ROLEPLAY)) {
            val persona = ResolvedPersona("sample", "角色", mode, "角色设定", "", isCustomCard = true)
            val staticPrompt = PromptAssembler.buildStaticSystemPrompt(persona, emptyList(), emptyList())
            val anchor = requireNotNull(AgentPersonaResolver.buildRoleplayRuntimeAnchor(persona))
            val prefixWithoutAnchor = PromptAssembler.assembleRequestMessages(staticPrompt, listOf(prior, current))
            val withAnchor = PromptAssembler.assembleRequestMessages(
                staticPrompt, listOf(prior, current), lastUserEphemeralAnchor = anchor,
            )
            assertTrue(staticPrompt.contains(AgentPersonaResolver.ROLEPLAY_TRACK_RULE))
            assertTrue(anchor.contains(AgentPersonaResolver.ROLEPLAY_TRACK_RULE))
            assertEquals(prefixWithoutAnchor.getJSONObject(0).toString(), withAnchor.getJSONObject(0).toString())
            assertEquals(prefixWithoutAnchor.getJSONObject(1).toString(), withAnchor.getJSONObject(1).toString())
            assertTrue(withAnchor.getJSONObject(2).getString("content").endsWith(anchor))
            assertEquals("继续聊吧", current.content)
        }
    }

    @Test
    fun `sanitizePairedHistory drops orphan tool messages and dangling assistant tool calls`() {
        val validCalls = ToolCallRecord.listToStorageString(
            listOf(ToolCallRecord(id = "c_ok", name = "get_library_overview", argumentsJson = "{}")),
        )
        val danglingCalls = ToolCallRecord.listToStorageString(
            listOf(ToolCallRecord(id = "c_missing", name = "query_library", argumentsJson = "{}")),
        )
        val history = listOf(
            AgentMessageEntity(id = 1, sessionId = 1, role = "tool", content = "orphan", toolCallId = "old", createdAt = "t1"),
            AgentMessageEntity(id = 2, sessionId = 1, role = "user", content = "hi", runtimeContext = "<runtime-context>A</runtime-context>", createdAt = "t2"),
            AgentMessageEntity(id = 3, sessionId = 1, role = "assistant", content = "", toolCallsJson = danglingCalls, createdAt = "t3"),
            AgentMessageEntity(id = 4, sessionId = 1, role = "assistant", content = "", toolCallsJson = validCalls, createdAt = "t4"),
            AgentMessageEntity(id = 5, sessionId = 1, role = "tool", content = "{\"counts\":{}}", toolCallId = "c_ok", toolName = "get_library_overview", createdAt = "t5"),
            AgentMessageEntity(id = 6, sessionId = 1, role = "assistant", content = "done", createdAt = "t6"),
        )

        val request = PromptAssembler.assembleRequestMessages("sys", history)
        // Expected: system, user(#2), assistant(#4), tool(#5), assistant(#6) => 5 messages
        assertEquals(5, request.length())
        assertEquals("user", request.getJSONObject(1).getString("role"))
        assertTrue(request.getJSONObject(1).getString("content").contains("<runtime-context>A</runtime-context>"))
        assertEquals("c_ok", request.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertEquals("tool", request.getJSONObject(3).getString("role"))
    }

    @Test
    fun `detects raw DSML tool markup`() {
        assertTrue(PromptAssembler.containsRawToolMarkup("好的 <｜DSML｜invoke name=\"query_library\">"))
        assertTrue(PromptAssembler.containsRawToolMarkup("<function_calls>test</function_calls>"))
        assertFalse(PromptAssembler.containsRawToolMarkup("正常回答内容"))
    }

    @Test
    fun `thought_signature 400 is classified separately and redacts api key`() {
        val secret = "sk-test-secret-1234567890"
        val err = classifyLlmHttpError(
            statusCode = 400,
            rawBody = """{"error":{"message":"Function call is missing a thought_signature in functionCall parts. key=$secret"}}""",
            apiKey = secret,
        )
        assertEquals(AgentErrorCategory.THOUGHT_SIGNATURE_MISSING, err.category)
        assertFalse(err.userMessage.contains(secret))
        assertFalse(err.technicalDetail.contains(secret))
    }
}
