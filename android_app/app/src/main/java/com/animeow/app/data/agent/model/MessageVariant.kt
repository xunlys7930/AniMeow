package com.animeow.app.data.agent.model

import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.llm.WebSourceCitation
import org.json.JSONArray
import org.json.JSONObject

internal data class MessageVariant(
    val content: String,
    val reasoningContent: String? = null,
    val webCitations: List<WebSourceCitation> = emptyList(),
    val proposalIds: List<String> = emptyList(),
    val uiActionIds: List<String> = emptyList(),
    val createdAt: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("content", content)
        if (!reasoningContent.isNullOrBlank()) put("reasoningContent", reasoningContent)
        if (webCitations.isNotEmpty()) {
            put("webCitations", JSONArray().apply { webCitations.forEach { put(it.toJson()) } })
        }
        if (proposalIds.isNotEmpty()) put("proposalIds", JSONArray(proposalIds))
        if (uiActionIds.isNotEmpty()) put("uiActionIds", JSONArray(uiActionIds))
        if (createdAt.isNotBlank()) put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): MessageVariant = MessageVariant(
            content = obj.optString("content"),
            reasoningContent = obj.optString("reasoningContent").takeIf(String::isNotBlank),
            webCitations = obj.optJSONArray("webCitations")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(WebSourceCitation::fromJson) }
            }.orEmpty(),
            proposalIds = obj.optJSONArray("proposalIds")?.let(::jsonArrayToStrings).orEmpty(),
            uiActionIds = obj.optJSONArray("uiActionIds")?.let(::jsonArrayToStrings).orEmpty(),
            createdAt = obj.optString("createdAt"),
        )

        fun listToJsonString(items: List<MessageVariant>): String? {
            if (items.isEmpty()) return null
            return JSONArray().apply { items.forEach { put(it.toJson()) } }.toString()
        }

        fun listFromJsonString(raw: String?): List<MessageVariant> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let(::fromJson)
                }
            }.getOrDefault(emptyList())
        }

        fun variantsFromEntity(entity: AgentMessageEntity): List<MessageVariant> {
            val parsed = listFromJsonString(entity.variantsJson)
            if (parsed.isNotEmpty()) return parsed
            return listOf(
                MessageVariant(
                    content = entity.content,
                    reasoningContent = entity.reasoningContent,
                    webCitations = WebSourceCitation.listFromJsonString(entity.webCitationsJson),
                    proposalIds = parseStringArray(entity.proposalIdsJson),
                    uiActionIds = parseStringArray(entity.uiActionIdsJson),
                    createdAt = entity.createdAt,
                ),
            )
        }

        fun parseStringArray(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching { jsonArrayToStrings(JSONArray(raw)) }.getOrDefault(emptyList())
        }

        private fun jsonArrayToStrings(arr: JSONArray): List<String> =
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }
}
