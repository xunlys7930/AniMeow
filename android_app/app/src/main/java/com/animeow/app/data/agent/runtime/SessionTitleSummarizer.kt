package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.LlmSseClient
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.analysis.fixedCustomModelTemperature
import java.time.Instant
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal object SessionTitleSummarizer {
    private const val SUMMARY_TIMEOUT_MS = 15_000L

    fun cleanGeneratedTitle(raw: String): String? {
        val firstLine = raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null

        var cleaned = firstLine
            .replace(Regex("^(标题|Title)\\s*[:：]\\s*", RegexOption.IGNORE_CASE), "")
            .trimEnd('。', '.', '！', '!', '？', '?', '，', ',', '；', ';')
            .trim()
        val pairs = listOf('"' to '"', '\'' to '\'', '「' to '」', '『' to '』', '《' to '》', '“' to '”')
        for ((open, close) in pairs) {
            if (cleaned.length >= 2 && cleaned.startsWith(open) && cleaned.endsWith(close)) {
                cleaned = cleaned.substring(1, cleaned.length - 1).trim()
            }
        }
        cleaned = cleaned.trimEnd('。', '.', '！', '!', '？', '?', '，', ',', '；', ';')
            .trim()
        if (cleaned.length < 2) return null
        return if (cleaned.length > 22) cleaned.take(22) else cleaned
    }

    suspend fun summarizeIfEligible(
        sessionId: Long,
        expectedOldTitle: String,
        userText: String,
        assistantText: String,
        profile: AgentModelProfile,
        apiKey: String,
        agentDao: AgentDao,
        sseClient: LlmSseClient = LlmSseClient(connectTimeoutMs = 8_000, readTimeoutMs = 12_000),
    ): String? {
        if (apiKey.isBlank() || profile.endpoint.isBlank() || profile.model.isBlank()) return null
        val session = agentDao.getSession(sessionId) ?: return null
        if (session.titleCustomized || session.title != expectedOldTitle) return null

        val prompt = """
            请根据以下首轮对话，提炼一个 4 到 16 个字的简短简体中文对话标题。
            要求：只输出标题本身，不要带引号、书名号、前缀或标点解释。
            用户：${userText.take(200)}
            助手：${assistantText.take(260)}
        """.trimIndent()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", "你是对话标题提炼器，只输出简短中文标题。"))
            .put(JSONObject().put("role", "user").put("content", prompt))

        val temp = fixedCustomModelTemperature(profile.endpoint, profile.model) ?: 0.3f
        val outcome = withTimeoutOrNull(SUMMARY_TIMEOUT_MS) {
            sseClient.streamChatCompletion(
                endpoint = profile.endpoint,
                apiKey = apiKey,
                model = profile.model,
                messages = messages,
                tools = null,
                temperature = temp,
                maxTokens = 48,
                onDelta = { _, _ -> },
            )
        } ?: return null

        if (outcome !is LlmStreamOutcome.Success) return null
        val title = cleanGeneratedTitle(outcome.content) ?: return null
        val updated = agentDao.updateSessionTitleIfMatches(
            sessionId = sessionId,
            expectedOldTitle = expectedOldTitle,
            newTitle = title,
            updatedAt = Instant.now().toString(),
        )
        return if (updated > 0) title else null
    }
}
