package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentArtifactEntity
import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.LlmSseClient
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.analysis.fixedCustomModelTemperature
import java.time.Instant
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal object ConversationCompactor {
    const val AUTO_MESSAGE_THRESHOLD = 28
    const val AUTO_CHAR_THRESHOLD = 36_000
    const val DEFAULT_AUTO_COMPACT_TOKENS = 80_000
    const val KEEP_RECENT_MESSAGES = 10
    const val ARCHIVE_TOOL_NAME = "conversation_compaction"
    private const val ARCHIVE_CHUNK_CHARS = 48_000

    fun archiveId(sessionId: Long, cutoffId: Long) = "art_history_${sessionId}_$cutoffId"

    fun shouldAutoCompact(
        messages: List<AgentMessageEntity>,
        summaryThroughMessageId: Long?,
        autoCompactTokens: Int = DEFAULT_AUTO_COMPACT_TOKENS,
    ): Boolean {
        val uncompacted = if (summaryThroughMessageId != null) {
            messages.filter { it.id > summaryThroughMessageId }
        } else {
            messages
        }
        val visibleCount = uncompacted.count { msg ->
            val role = AgentMessageRole.fromWire(msg.role)
            role == AgentMessageRole.USER ||
                (role == AgentMessageRole.ASSISTANT && msg.content.isNotBlank())
        }
        if (visibleCount > AUTO_MESSAGE_THRESHOLD) return true
        val chars = uncompacted.sumOf { it.content.length + (it.runtimeContext?.length ?: 0) }
        val estTokens = chars / 3
        val tokenLimit = autoCompactTokens.coerceIn(16_000, 256_000)
        return chars > AUTO_CHAR_THRESHOLD && estTokens >= tokenLimit || estTokens >= tokenLimit
    }

    suspend fun compactIfNeeded(
        sessionId: Long,
        profile: AgentModelProfile,
        apiKey: String,
        agentDao: AgentDao,
        sseClient: LlmSseClient = LlmSseClient(),
        autoCompactTokens: Int = DEFAULT_AUTO_COMPACT_TOKENS,
    ): Boolean {
        val session = agentDao.getSession(sessionId) ?: return false
        val messages = agentDao.getMessages(sessionId)
        if (!shouldAutoCompact(messages, session.summaryThroughMessageId, autoCompactTokens)) return false
        return compactNow(sessionId, profile, apiKey, agentDao, sseClient) != null
    }

    suspend fun compactNow(
        sessionId: Long,
        profile: AgentModelProfile,
        apiKey: String,
        agentDao: AgentDao,
        sseClient: LlmSseClient = LlmSseClient(),
    ): String? {
        val session = agentDao.getSession(sessionId) ?: return null
        val allMessages = agentDao.getMessages(sessionId)
        val uncompacted = if (session.summaryThroughMessageId != null) {
            allMessages.filter { it.id > session.summaryThroughMessageId }
        } else {
            allMessages
        }
        if (uncompacted.size <= KEEP_RECENT_MESSAGES + 2) return null

        var splitIndex = (uncompacted.size - KEEP_RECENT_MESSAGES).coerceAtLeast(1)
        // Keep the active turn and all its tool results together.
        while (splitIndex > 0 && uncompacted[splitIndex].role != AgentMessageRole.USER.wireValue) {
            splitIndex -= 1
        }
        if (splitIndex <= 1) return null

        val toCompact = uncompacted.take(splitIndex)
        val cutoffId = toCompact.last().id
        val transcript = toCompact.mapNotNull { msg ->
            when (AgentMessageRole.fromWire(msg.role)) {
                AgentMessageRole.USER -> "用户：${msg.content.take(400)}"
                AgentMessageRole.ASSISTANT -> if (msg.content.isNotBlank()) "助手：${msg.content.take(400)}" else null
                AgentMessageRole.TOOL -> null
            }
        }.joinToString("\n")
        if (transcript.isBlank()) return null

        val llmSummary = if (apiKey.isNotBlank() && profile.endpoint.isNotBlank() && profile.model.isNotBlank()) {
            val prompt = buildString {
                if (!session.rollingSummary.isNullOrBlank()) {
                    appendLine("已有前情摘要：")
                    appendLine(session.rollingSummary)
                    appendLine()
                }
                appendLine("请将以下新增对话浓缩为 200-450 字的简体中文前情摘要，务必保留：用户提到的作品名与进度、明确偏好、尚未解决的问题及关键提案/操作结论。")
                appendLine(transcript.take(6_000))
            }
            val messagesJson = JSONArray()
                .put(JSONObject().put("role", "system").put("content", "你是对话记忆压缩助手，只输出紧凑客观的要点摘要。"))
                .put(JSONObject().put("role", "user").put("content", prompt))
            val temp = fixedCustomModelTemperature(profile.endpoint, profile.model) ?: 0.2f
            val outcome = withTimeoutOrNull(20_000L) {
                sseClient.streamChatCompletion(
                    endpoint = profile.endpoint,
                    apiKey = apiKey,
                    model = profile.model,
                    messages = messagesJson,
                    tools = null,
                    temperature = temp,
                    maxTokens = 600,
                    onDelta = { _, _ -> },
                )
            }
            (outcome as? LlmStreamOutcome.Success)?.content?.trim()?.takeIf(String::isNotBlank)
        } else {
            null
        }

        val finalSummary = llmSummary ?: buildFallbackSummary(session.rollingSummary, toCompact)
        val previousArchive = session.summaryThroughMessageId
            ?.let { archiveId(sessionId, it) }
            ?.takeIf { agentDao.hasSessionArtifact(sessionId, it) }
        val messagesToArchive = if (previousArchive == null) allMessages.takeWhile { it.id <= cutoffId } else toCompact
        val original = messagesToArchive.joinToString("\n") { message ->
            JSONObject()
                .put("messageId", message.id)
                .put("role", message.role)
                .put("content", message.content)
                .put("toolName", message.toolName)
                .put("toolCallId", message.toolCallId)
                .put("toolCalls", message.toolCallsJson)
                .toString()
        }
        val archiveId = archiveId(sessionId, cutoffId)
        val chunks = buildList {
            var start = 0
            while (start < original.length) {
                var end = minOf(start + ARCHIVE_CHUNK_CHARS, original.length)
                if (end < original.length && original[end - 1].isHighSurrogate()) end--
                add(original.substring(start, end))
                start = end
            }
        }
        val now = Instant.now().toString()
        var precedingArtifactId = previousArchive
        val archives = chunks.mapIndexed { index, chunk ->
            val id = if (index == chunks.lastIndex) archiveId else "${archiveId}_$index"
            val body = JSONObject()
                .put("previousArtifactId", precedingArtifactId ?: JSONObject.NULL)
                .put("content", chunk)
                .toString()
            precedingArtifactId = id
            AgentArtifactEntity(id, sessionId, ARCHIVE_TOOL_NAME, body, body.length, now)
        }
        return finalSummary.takeIf {
            agentDao.storeCompaction(sessionId, session.summaryThroughMessageId, cutoffId, it.take(2_000), archives)
        }
    }

    private fun buildFallbackSummary(existing: String?, slice: List<AgentMessageEntity>): String {
        val highlights = slice
            .filter { AgentMessageRole.fromWire(it.role) != AgentMessageRole.TOOL && it.content.isNotBlank() }
            .takeLast(6)
            .joinToString("\n") { msg ->
                val roleLabel = if (AgentMessageRole.fromWire(msg.role) == AgentMessageRole.USER) "用户" else "助手"
                "- $roleLabel：${msg.content.replace('\n', ' ').take(90)}"
            }
        return if (existing.isNullOrBlank()) {
            "前情要点：\n$highlights"
        } else {
            "${existing.take(900)}\n近期补充：\n$highlights"
        }
    }
}
