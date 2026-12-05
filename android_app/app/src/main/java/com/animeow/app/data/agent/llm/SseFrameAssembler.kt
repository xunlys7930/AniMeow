package com.animeow.app.data.agent.llm

import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import org.json.JSONArray
import org.json.JSONObject

sealed interface SseAssembleOutcome {
    data class Complete(
        val content: String,
        val reasoningContent: String,
        val toolCalls: List<ToolCallRecord>,
        val finishReason: String?,
        val usage: TokenUsage?,
        val webCitations: List<WebSourceCitation> = emptyList(),
    ) : SseAssembleOutcome

    data class StreamInterrupted(
        val partialContent: String,
        val partialReasoning: String,
        val reason: String,
    ) : SseAssembleOutcome
}

private class PartialToolCall(
    var id: String = "",
    val name: StringBuilder = StringBuilder(),
    val arguments: StringBuilder = StringBuilder(),
    var extraContent: JSONObject? = null,
)

/**
 * Pure Kotlin + org.json SSE frame assembler.
 * Handles Gemini concurrent tool calls with identical index=0 via slotById + lastSlotByIndex
 * and preserves extra_content (e.g. Google thought_signature) without overwriting on empty deltas.
 */
internal class SseFrameAssembler {
    private val contentBuilder = StringBuilder()
    private val reasoningBuilder = StringBuilder()
    private val toolSlots = mutableListOf<PartialToolCall>()
    private val slotById = mutableMapOf<String, Int>()
    private val lastSlotByIndex = mutableMapOf<Int, Int>()
    private var finishReason: String? = null
    private var receivedDone: Boolean = false
    private var usage: TokenUsage? = null
    private val citationsByUrl = linkedMapOf<String, WebSourceCitation>()

    fun ingestDataLine(
        rawData: String,
        onDelta: (contentDelta: String, reasoningDelta: String) -> Unit = { _, _ -> },
    ) {
        val data = rawData.trim()
        if (data.isEmpty()) return
        if (data == "[DONE]") {
            receivedDone = true
            return
        }
        val root = runCatching { JSONObject(data) }.getOrNull() ?: return
        parseUsage(root.optJSONObject("usage"))?.let { usage = it }
        collectCitationsFromObject(root)

        val choices = root.optJSONArray("choices") ?: return
        if (choices.length() == 0) return
        val choice = choices.optJSONObject(0) ?: return
        collectCitationsFromObject(choice)

        choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }?.let {
            finishReason = it
        }

        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return
        collectCitationsFromObject(delta)
        val contentDelta = extractTextValue(delta.opt("content"))
        val reasoningDelta = extractTextValue(
            delta.opt("reasoning_content") ?: delta.opt("reasoning"),
        )
        if (contentDelta.isNotEmpty()) contentBuilder.append(contentDelta)
        if (reasoningDelta.isNotEmpty()) reasoningBuilder.append(reasoningDelta)
        if (contentDelta.isNotEmpty() || reasoningDelta.isNotEmpty()) {
            onDelta(contentDelta, reasoningDelta)
        }

        val toolCalls = delta.optJSONArray("tool_calls") ?: return
        for (i in 0 until toolCalls.length()) {
            val tc = toolCalls.optJSONObject(i) ?: continue
            ingestToolCallChunk(tc, fallbackIndex = i)
        }
    }

    private fun ingestToolCallChunk(tc: JSONObject, fallbackIndex: Int) {
        val rawId = tc.optString("id").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val index = if (tc.has("index") && !tc.isNull("index")) tc.optInt("index", fallbackIndex) else fallbackIndex

        val slotIndex = if (rawId.isNotEmpty()) {
            val existing = slotById[rawId]
            if (existing != null) {
                lastSlotByIndex[index] = existing
                existing
            } else {
                val created = toolSlots.size
                toolSlots.add(PartialToolCall(id = rawId))
                slotById[rawId] = created
                lastSlotByIndex[index] = created
                created
            }
        } else {
            val byIndex = lastSlotByIndex[index]
            if (byIndex != null) {
                byIndex
            } else if (toolSlots.isNotEmpty()) {
                toolSlots.lastIndex
            } else {
                val created = toolSlots.size
                toolSlots.add(PartialToolCall(id = "call_$created"))
                lastSlotByIndex[index] = created
                created
            }
        }

        val slot = toolSlots[slotIndex]
        if (rawId.isNotEmpty() && slot.id.isEmpty()) {
            slot.id = rawId
        }
        tc.optJSONObject("function")?.let { fn ->
            fn.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let { slot.name.append(it) }
            fn.optString("arguments").takeIf { it != "null" }?.let { slot.arguments.append(it) }
        }
        val extra = tc.optJSONObject("extra_content")
        if (extra != null && extra.length() > 0) {
            slot.extraContent = JSONObject(extra.toString())
        }
    }

    private fun parseUsage(usageObj: JSONObject?): TokenUsage? {
        if (usageObj == null) return null
        val prompt = usageObj.optInt("prompt_tokens", 0)
        val completion = usageObj.optInt("completion_tokens", 0)
        val total = usageObj.optInt("total_tokens", prompt + completion)
        val detailsCached = usageObj.optJSONObject("prompt_tokens_details")?.optInt("cached_tokens", -1) ?: -1
        val dsCached = usageObj.optInt("prompt_cache_hit_tokens", -1)
        val cached = when {
            detailsCached >= 0 -> detailsCached
            dsCached >= 0 -> dsCached
            else -> 0
        }
        if (prompt == 0 && completion == 0 && total == 0) return null
        return TokenUsage(
            promptTokens = prompt,
            completionTokens = completion,
            cachedPromptTokens = cached,
            totalTokens = total,
            isEstimated = false,
        )
    }

    private fun extractTextValue(raw: Any?): String = when (raw) {
        null, JSONObject.NULL -> ""
        is String -> raw
        is JSONArray -> buildString {
            for (i in 0 until raw.length()) {
                when (val part = raw.opt(i)) {
                    is String -> append(part)
                    is JSONObject -> append(part.optString("text"))
                }
            }
        }
        else -> ""
    }

    private fun collectCitationsFromObject(obj: JSONObject) {
        obj.optJSONArray("annotations")?.let { arr ->
            for (i in 0 until arr.length()) {
                val ann = arr.optJSONObject(i) ?: continue
                val uc = ann.optJSONObject("url_citation") ?: ann
                recordCitation(
                    url = uc.optString("url"),
                    title = uc.optString("title"),
                    snippet = uc.optString("content").ifBlank { uc.optString("snippet") },
                    publishedAt = uc.optString("published_at").ifBlank { uc.optString("date") },
                    source = "web",
                )
            }
        }
        obj.optJSONArray("citations")?.let { arr ->
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is String -> recordCitation(url = item, title = item, snippet = "", publishedAt = null, source = "web")
                    is JSONObject -> recordCitation(
                        url = item.optString("url"),
                        title = item.optString("title"),
                        snippet = item.optString("snippet").ifBlank { item.optString("content") },
                        publishedAt = item.optString("published_at").ifBlank { item.optString("date") },
                        source = item.optString("source").ifBlank { "web" },
                    )
                }
            }
        }
        obj.optJSONObject("search_info")?.optJSONArray("search_results")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                recordCitation(
                    url = item.optString("url"),
                    title = item.optString("title"),
                    snippet = item.optString("snippet").ifBlank { item.optString("content") },
                    publishedAt = item.optString("date").ifBlank { item.optString("publish_time") },
                    source = item.optString("site_name").ifBlank { "dashscope" },
                )
            }
        }
        obj.optJSONArray("web_search")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                recordCitation(
                    url = item.optString("link").ifBlank { item.optString("url") },
                    title = item.optString("title"),
                    snippet = item.optString("content").ifBlank { item.optString("snippet") },
                    publishedAt = item.optString("publish_date"),
                    source = item.optString("media").ifBlank { "zhipu" },
                )
            }
        }
    }

    private fun recordCitation(
        url: String,
        title: String,
        snippet: String,
        publishedAt: String?,
        source: String,
    ) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return
        }
        val cleanTitle = title.trim().ifEmpty { cleanUrl }
        val cleanDate = publishedAt?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val existing = citationsByUrl[cleanUrl]
        if (existing == null) {
            citationsByUrl[cleanUrl] = WebSourceCitation(
                title = cleanTitle,
                url = cleanUrl,
                snippet = snippet.trim(),
                publishedAt = cleanDate,
                source = source,
            )
        } else {
            citationsByUrl[cleanUrl] = existing.copy(
                title = if (existing.title == existing.url && cleanTitle != cleanUrl) cleanTitle else existing.title,
                snippet = existing.snippet.ifBlank { snippet.trim() },
                publishedAt = existing.publishedAt ?: cleanDate,
            )
        }
    }

    fun finalize(): SseAssembleOutcome {
        if (!receivedDone && finishReason.isNullOrBlank()) {
            return SseAssembleOutcome.StreamInterrupted(
                partialContent = contentBuilder.toString(),
                partialReasoning = reasoningBuilder.toString(),
                reason = "未收到流式结束信号（可能因网络中断或服务提前断开）",
            )
        }
        val records = toolSlots.mapIndexedNotNull { idx, slot ->
            val name = slot.name.toString().trim()
            if (name.isEmpty()) return@mapIndexedNotNull null
            val id = slot.id.trim().ifEmpty { "call_$idx" }
            val args = slot.arguments.toString().trim().ifEmpty { "{}" }
            ToolCallRecord(
                id = id,
                name = name,
                argumentsJson = args,
                extraContent = slot.extraContent,
            )
        }
        return SseAssembleOutcome.Complete(
            content = contentBuilder.toString(),
            reasoningContent = reasoningBuilder.toString(),
            toolCalls = records,
            finishReason = finishReason,
            usage = usage,
            webCitations = citationsByUrl.values.toList(),
        )
    }
}
