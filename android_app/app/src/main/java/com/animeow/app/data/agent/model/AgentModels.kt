package com.animeow.app.data.agent.model

import org.json.JSONArray
import org.json.JSONObject

enum class WorkKind(val wireKey: String, val displayLabel: String) {
    ANIME("anime", "动画"),
    BOOK("book", "书籍"),
    GAME("game", "游戏"),
    AUDIO("audio", "音声"),
    ;

    companion object {
        fun fromWire(value: String?): WorkKind? = when (value?.trim()?.lowercase()) {
            "anime", "tv", "ova", "movie", "动画" -> ANIME
            "book", "manga", "novel", "light_novel", "书籍", "漫画", "轻小说" -> BOOK
            "game", "vn", "galgame", "游戏" -> GAME
            "audio", "asmr", "drama", "音声" -> AUDIO
            else -> null
        }
    }
}

data class WorkRef(
    val kind: WorkKind,
    val id: Long,
) {
    fun storageKey(): String = "${kind.wireKey}:$id"
}

/** Pre-registered strongly typed proposal status for Phase 2 write workflows. */
enum class ProposalStatus(val wireValue: String, val displayLabel: String) {
    PENDING("pending", "待确认"),
    PARTIALLY_APPLIED("partially_applied", "部分执行"),
    APPLIED("applied", "已执行"),
    REVERTED("reverted", "已撤销"),
    REJECTED("rejected", "已拒绝"),
    EXPIRED("expired", "已过期"),
    FAILED("failed", "执行失败"),
    ;

    val hasAppliedChanges: Boolean
        get() = this == APPLIED || this == PARTIALLY_APPLIED

    val canRevert: Boolean
        get() = hasAppliedChanges

    val isTerminal: Boolean
        get() = this == REVERTED || this == REJECTED || this == EXPIRED

    companion object {
        fun fromWire(value: String?): ProposalStatus =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: PENDING
    }
}

enum class AgentMessageRole(val wireValue: String) {
    USER("user"),
    ASSISTANT("assistant"),
    TOOL("tool"),
    ;

    companion object {
        fun fromWire(value: String?): AgentMessageRole =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: ASSISTANT
    }
}

enum class AgentRunStatus(val wireValue: String, val displayLabel: String) {
    RUNNING("running", "进行中"),
    COMPLETED("completed", "已完成"),
    STOPPED("stopped", "已停止"),
    FAILED("failed", "失败"),
    GUARD_STOPPED("guard_stopped", "触发保护停止"),
    ;

    companion object {
        fun fromWire(value: String?): AgentRunStatus =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) } ?: FAILED
    }
}

enum class AgentErrorCategory(val displayLabel: String) {
    AUTH("密钥或权限无效"),
    RATE_LIMIT("请求过于频繁或额度不足"),
    NOT_FOUND("找不到模型或接口"),
    THOUGHT_SIGNATURE_MISSING("对话缺少推理签名"),
    MESSAGE_SEQUENCE("历史工具消息序列异常"),
    TOOLS_UNSUPPORTED("当前模型不支持工具调用"),
    STREAM_INTERRUPTED("流式响应意外中断"),
    TIMEOUT("请求超时"),
    NETWORK("网络连接异常"),
    SERVER("模型服务商暂时繁忙"),
    UNKNOWN("未知请求异常"),
}

enum class AgentPersona(
    val storageKey: String,
    val label: String,
    val description: String,
) {
    DEFAULT("default", "温柔追番搭子", "语气自然亲切，注重防剧透与个性化陪伴"),
    ANALYST("analyst", "考据与资料向", "结构化分析题材、制作背景与系列脉络"),
    CONCISE("concise", "简洁速答", "直击重点，减少寒暄与冗长铺垫"),
    CUSTOM("custom", "自定义人设", "按你填写的自定义角色与风格提示词回复"),
    ;

    companion object {
        fun fromStorage(value: String?): AgentPersona =
            entries.firstOrNull { it.storageKey == value } ?: DEFAULT
    }
}

data class ToolCallRecord(
    val id: String,
    val name: String,
    val argumentsJson: String,
    val extraContent: JSONObject? = null,
) {
    /** Single canonical OpenAI-compatible wire serializer (preserves Google extra_content). */
    fun toOpenAiWireJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", "function")
        put(
            "function",
            JSONObject()
                .put("name", name)
                .put("arguments", argumentsJson.ifBlank { "{}" }),
        )
        if (extraContent != null) {
            put("extra_content", JSONObject(extraContent.toString()))
        }
    }

    fun toStorageJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("arguments", argumentsJson)
        if (extraContent != null) {
            put("extra_content", JSONObject(extraContent.toString()))
        }
    }

    companion object {
        fun fromStorageJson(obj: JSONObject): ToolCallRecord? {
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            val arguments = obj.optString("arguments").ifBlank { "{}" }
            val extra = obj.optJSONObject("extra_content") ?: obj.optJSONObject("extraContent")
            return ToolCallRecord(
                id = id,
                name = name,
                argumentsJson = arguments,
                extraContent = extra?.let { JSONObject(it.toString()) },
            )
        }

        fun listToStorageString(records: List<ToolCallRecord>): String? {
            if (records.isEmpty()) return null
            return JSONArray().apply { records.forEach { put(it.toStorageJson()) } }.toString()
        }

        fun listFromStorageString(raw: String?): List<ToolCallRecord> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let(::fromStorageJson)
                }
            }.getOrDefault(emptyList())
        }
    }
}

data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val cachedPromptTokens: Int = 0,
    val totalTokens: Int = 0,
    val isEstimated: Boolean = false,
) {
    val uncachedPromptTokens: Int
        get() = (promptTokens - cachedPromptTokens).coerceAtLeast(0)

    val cacheHitPercent: Double?
        get() = if (promptTokens > 0) (cachedPromptTokens * 100.0 / promptTokens) else null

    operator fun plus(other: TokenUsage): TokenUsage = TokenUsage(
        promptTokens = promptTokens + other.promptTokens,
        completionTokens = completionTokens + other.completionTokens,
        cachedPromptTokens = cachedPromptTokens + other.cachedPromptTokens,
        totalTokens = totalTokens + other.totalTokens,
        isEstimated = isEstimated || other.isEstimated,
    )
}

data class AgentWorkContext(
    val ref: WorkRef,
    val title: String,
    val status: String,
    val progressText: String,
    val progressTotalUnknown: Boolean,
)
