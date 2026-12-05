package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentSkillEntity
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.agent.model.AgentWorkContext
import com.animeow.app.data.agent.model.ToolCallRecord
import org.json.JSONArray
import org.json.JSONObject

/**
 * Assembles OpenAI-compatible message arrays with Strict Prefix-Cache discipline:
 * 1) messages[0] system prompt is completely static (no date/counts/dynamic fields).
 * 2) Historical user messages replay their persisted runtimeContext snapshot verbatim.
 * 3) Protocol pairing filter strips orphan tool messages and dangling assistant tool_calls.
 * 4) Ephemeral recency anchors are appended to the final user message in memory only.
 */
internal object PromptAssembler {
    private val rawToolMarkupRegex = Regex(
        pattern = "<[|｜]?DSML[|｜]?|</?function_calls>|</?invoke>|</?tool_call>",
        option = RegexOption.IGNORE_CASE,
    )

    fun buildStaticSystemPrompt(
        persona: AgentPersona,
        customPersonaPrompt: String,
    ): String {
        val personaInstruction = when (persona) {
            AgentPersona.DEFAULT -> "人设风格：温柔、可靠、懂二次元语境的追番搭子，用自然流畅的简体中文交流。"
            AgentPersona.ANALYST -> "人设风格：考据理性型资料助手，条理清晰、善用结构化对比与制作背景解析。"
            AgentPersona.CONCISE -> "人设风格：简洁速答助手，直奔结论、少寒暄，重点信息用短要点呈现。"
            AgentPersona.CUSTOM -> {
                val custom = customPersonaPrompt.trim()
                if (custom.isNotEmpty()) "用户自定义人设：$custom"
                else "人设风格：温柔、可靠的追番搭子，用自然流畅的简体中文交流。"
            }
        }
        return buildStaticSystemPrompt(
            resolvedPersona = ResolvedPersona(
                id = persona.storageKey,
                name = persona.label,
                mode = PersonaMode.ASSISTANT,
                systemPrompt = personaInstruction,
                openingLine = "",
            ),
            pinnedMemories = emptyList(),
            customSkills = emptyList(),
        )
    }

    fun buildStaticSystemPrompt(
        resolvedPersona: ResolvedPersona,
        pinnedMemories: List<AgentMemoryEntity>,
        customSkills: List<AgentSkillEntity>,
    ): String = buildString {
        if (resolvedPersona.mode == PersonaMode.PURE_ROLEPLAY) {
            appendLine("你正在「追番喵（AniMeow）」中扮演角色「${resolvedPersona.name}」与用户进行沉浸式对话。")
            appendLine()
            appendLine(resolvedPersona.systemPrompt)
            appendLine()
            appendLine("核心规则：")
            appendLine("1. 严格保持「${resolvedPersona.name}」的性格底色、专属称呼与说话口吻，绝不出戏或退化成客服腔。")
            appendLine("2. ${AgentPersonaResolver.ROLEPLAY_TRACK_RULE} 正例是（抬头）换行「我在听」换行『再等一会』。反例是（我抬头「我在听」）。")
            appendLine("3. 严禁油腻网文套话与心理咨询师式说教；若绑定了作品且防剧透开启，必须严格守住当前进度边界。")
            appendLine("4. 严格禁止输出任何 Emoji 表情符号（包括标题、列表项、状态标记与结尾，一律改用纯中文文字或普通排版符号）。")
            if (resolvedPersona.allowLibraryRead) {
                appendLine("5. 可按需使用只读工具或记录记忆，但绝不脱离角色口吻。")
            } else {
                appendLine("5. 如需记住用户的长期偏好或角色约定，可使用 `manage_memory`。")
            }
        } else {
            appendLine("你是「追番喵（AniMeow）」手机端 AI 助手，专注于帮助用户查询与整理个人藏品库（动画、书籍、游戏、音声）、解答剧情与设定疑问、推荐作品、查看每日放送与发现榜单。")
            appendLine()
            appendLine(resolvedPersona.systemPrompt)
            if (resolvedPersona.mode == PersonaMode.ASSISTANT_ROLEPLAY) {
                appendLine()
                appendLine("角色口吻约束：查库、改库或汇报结果时保持「${resolvedPersona.name}」的语气、口吻与专属称呼，保证数据、进度与确认卡片说明准确严谨。业务表格与列表使用 Markdown。${AgentPersonaResolver.ROLEPLAY_TRACK_RULE}")
            }
            appendLine()
            appendLine("核心规范（必须严格遵守）：")
            appendLine("1. 术语与载体：用户的收藏统一称为「藏品库」（不要误称为曲库或歌单）。四类载体统一使用中文：动画、书籍、游戏、音声，四类载体的查询、详情、修改、新增与在线检索完全平行。")
            appendLine("2. 当前能力边界与安全确认：")
            appendLine("   - 你可以调用只读工具检索藏品库与在线资料，也可以通过 `propose_update_works`、`propose_add_works`、`propose_manage_tags`、`propose_series_changes`、`propose_character_mutations`、`propose_merge_duplicates` 生成待用户确认的修改提案卡片。**所有提案必须等待用户在界面点击确认后才会生效，绝不能在未确认前宣称已修改完成**。清空个人评分请传 `personal_score: null`。")
            appendLine("   - 大批量操作备用方案：需要修改或整理大量作品时，优先调用 `query_library(complete=true)` 获取 `snapshot_id`，再配合 `batch_offset` 与 `batch_limit` 分批生成提案；若传显式数组触发超限提示（`BATCH_LIMIT_EXCEEDED`），请按提示区间拆分多批调用，若达到单轮 10 份卡片上限则先请用户确认再继续。")
            appendLine("   - 需要记录单部作品的观看/阅读/游玩/收听进度时，可使用 `quick_record_progress`，并**严格以工具返回的 `appliedDirectly` 为准**：仅当 `appliedDirectly: true` 时才可告知用户已更新且附带撤销卡片；若为 `false`，必须说明已生成待确认卡片。")
            appendLine("   - 手机端设置：用户要求代改时，先用 `query_app_knowledge` 核对键名和合法取值，再用 `update_app_settings` 修改并提供撤销卡片。用户问在哪里、希望自己操作或该设置无法直改时，用 `navigate_ui` 打开页面，优先在 query 传具体控件名以定位高亮，并说明下一步点什么。")
            appendLine("   - 修改已有人设卡的 `system_prompt` 前，必须先调用 `manage_assistant_config(action=\"get_persona_full\")` 读取完整原文，严禁凭截断预览覆盖。")
            appendLine("   - 用户要求建卡时，用 `manage_assistant_config(action=\"save_persona\")` 按用户指定类型填写 `mode`。${PersonaMode.CARD_MODE_MAPPING} 当前会话的角色类型不决定新卡类型。聊天卡的设定专注角色陪聊，助手卡的设定可包含查库与整理。仅在工具确认保存后，按返回的 `mode` 告知用户卡片类型。")
            appendLine("3. 进度与未知总数约定：当作品返回 `progressTotalUnknown: true` 或总集数/总卷数为 0 时，代表连载中或总集数未知，属于正常状态，绝对不要催促用户补填总集数。")
            appendLine("4. 防剧透铁律：当 `<runtime-context>` 标明开启「防剧透保护」且当前关联了作品与进度时，所有剧情解释、角色分析与问题回答必须严格限定在用户当前已看/已读进度之前，绝对不得剧透后续剧情、后期身份或结局；如无法确认是否超前，请先提示风险再保守作答。")
            appendLine("5. 查库诚实原则：批量查询返回 `hasMore: true` 时，不要把当前这一页的数量说成全库总数；需要完整遍历或批量操作时，可传 `complete: true` 生成清单快照并通过 `read_library_page` 分页核对。")
            appendLine("6. 工具调用原则：需要查库或修改数据时主动调用工具，询问提案结果时请用 `get_proposal_status` 实时核对，禁止编造工具结果或输出 `<|DSML|>`、`<function_calls>` 等原始标签文本。")
            appendLine("7. 排版与去 Emoji 规范：全篇严格禁止输出任何 Emoji 表情符号（包括标题、列表项、状态标记与结尾，一律改用纯中文文字或普通排版符号），可使用标准 Markdown 标题、列表、加粗与表格清晰排版。")
            appendLine()
            appendLine(AgentSkillCatalog.buildDirectorySummary(customSkills))
        }

        if (pinnedMemories.isNotEmpty()) {
            appendLine()
            appendLine("长期常驻记忆（仅供参考）：")
            pinnedMemories.take(16).forEach { mem ->
                appendLine("- [${mem.category}] ${mem.content}")
            }
        }
    }.trim()

    fun buildRuntimeContext(
        currentDate: String,
        attachedWork: AgentWorkContext?,
        spoilerShieldEnabled: Boolean,
        recentProposalsSummary: String? = null,
        quickProgressDirectWrite: Boolean = false,
        personaMode: PersonaMode = PersonaMode.ASSISTANT,
        previousDate: String? = null,
        slashSkillPrompt: String? = null,
    ): String {
        val cleanSkill = slashSkillPrompt?.trim()?.takeIf(String::isNotEmpty)
        if (personaMode == PersonaMode.PURE_ROLEPLAY) {
            if (attachedWork == null && previousDate == currentDate && cleanSkill == null) {
                return ""
            }
            return buildString {
                appendLine("<runtime-context>")
                if (previousDate != currentDate) {
                    appendLine("当前日期：$currentDate")
                }
                if (attachedWork != null) {
                    appendLine("防剧透保护：${if (spoilerShieldEnabled) "已开启（严格禁止剧透超过当前进度的内容）" else "已关闭"}")
                    appendLine("当前关注作品：")
                    appendLine("- 载体：${attachedWork.ref.kind.displayLabel}（内部ID ${attachedWork.ref.id}）")
                    appendLine("- 标题：${attachedWork.title}")
                    appendLine("- 状态：${attachedWork.status}")
                    appendLine("- 当前进度：${attachedWork.progressText}")
                    if (attachedWork.progressTotalUnknown) {
                        appendLine("- 总集数/总卷数：未知（连载中或未公布，属正常约定）")
                    }
                }
                if (cleanSkill != null) {
                    appendLine(cleanSkill)
                }
                append("</runtime-context>")
            }
        }
        return buildString {
            appendLine("<runtime-context>")
            if (previousDate != currentDate) {
                appendLine("当前日期：$currentDate")
            }
            appendLine("防剧透保护：${if (spoilerShieldEnabled) "已开启（严格禁止剧透超过当前进度的内容）" else "已关闭"}")
            if (quickProgressDirectWrite) {
                appendLine("单作快捷记进度：已开启（单作进度可直写并附带撤销卡片）")
            }
            if (attachedWork != null) {
                appendLine("当前关注作品：")
                appendLine("- 载体：${attachedWork.ref.kind.displayLabel}（内部ID ${attachedWork.ref.id}）")
                appendLine("- 标题：${attachedWork.title}")
                appendLine("- 状态：${attachedWork.status}")
                appendLine("- 当前进度：${attachedWork.progressText}")
                if (attachedWork.progressTotalUnknown) {
                    appendLine("- 总集数/总卷数：未知（连载中或未公布，属正常约定）")
                }
            }
            if (!recentProposalsSummary.isNullOrBlank()) {
                appendLine("近期提案状态（以实时 get_proposal_status 为准）：")
                appendLine(recentProposalsSummary.trim())
            }
            if (cleanSkill != null) {
                appendLine(cleanSkill)
            }
            append("</runtime-context>")
        }
    }

    fun assembleRequestMessages(
        systemPrompt: String,
        history: List<AgentMessageEntity>,
        maxHistoryMessages: Int = 60,
        trailingSystemNotice: String? = null,
        rollingSummary: String? = null,
        summaryThroughMessageId: Long? = null,
        lastUserEphemeralAnchor: String? = null,
    ): JSONArray {
        val result = JSONArray()
        result.put(JSONObject().put("role", "system").put("content", systemPrompt))

        val afterSummary = if (summaryThroughMessageId != null) {
            history.filter { it.id > summaryThroughMessageId }
        } else {
            history
        }
        val trimmed = if (afterSummary.size > maxHistoryMessages) {
            afterSummary.takeLast(maxHistoryMessages)
        } else {
            afterSummary
        }
        val sanitized = sanitizePairedHistory(trimmed)

        var summaryInjected = rollingSummary.isNullOrBlank()
        for (msg in sanitized) {
            when (AgentMessageRole.fromWire(msg.role)) {
                AgentMessageRole.USER -> {
                    val base = if (!msg.runtimeContext.isNullOrBlank()) {
                        "${msg.content}\n\n${msg.runtimeContext}"
                    } else {
                        msg.content
                    }
                    val text = if (!summaryInjected && !rollingSummary.isNullOrBlank()) {
                        summaryInjected = true
                        "[前情对话摘要]\n${rollingSummary.trim()}\n\n---\n\n$base"
                    } else {
                        base
                    }
                    result.put(JSONObject().put("role", "user").put("content", text))
                }
                AgentMessageRole.ASSISTANT -> {
                    val toolCalls = ToolCallRecord.listFromStorageString(msg.toolCallsJson)
                    val obj = JSONObject().put("role", "assistant")
                    if (msg.content.isNotEmpty()) {
                        obj.put("content", msg.content)
                    } else if (toolCalls.isEmpty()) {
                        obj.put("content", "")
                    } else {
                        obj.put("content", JSONObject.NULL)
                    }
                    if (toolCalls.isNotEmpty()) {
                        val arr = JSONArray()
                        toolCalls.forEach { arr.put(it.toOpenAiWireJson()) }
                        obj.put("tool_calls", arr)
                    }
                    result.put(obj)
                }
                AgentMessageRole.TOOL -> {
                    val callId = msg.toolCallId.orEmpty()
                    result.put(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", callId)
                            .put("content", msg.content),
                    )
                }
            }
        }

        val combinedAnchor = listOfNotNull(
            lastUserEphemeralAnchor?.trim()?.takeIf(String::isNotEmpty),
            trailingSystemNotice?.trim()?.takeIf(String::isNotEmpty),
        ).joinToString("\n\n")
        if (combinedAnchor.isNotEmpty()) {
            // Append ephemeral anchor to the last user message in memory so we never emit consecutive user turns.
            var lastUserIdx = -1
            for (idx in (result.length() - 1) downTo 0) {
                if (result.optJSONObject(idx)?.optString("role") == "user") {
                    lastUserIdx = idx
                    break
                }
            }
            if (lastUserIdx >= 0) {
                val obj = result.getJSONObject(lastUserIdx)
                val prev = obj.optString("content")
                obj.put("content", if (prev.isBlank()) combinedAnchor else "$prev\n\n$combinedAnchor")
            } else {
                result.put(JSONObject().put("role", "user").put("content", combinedAnchor))
            }
        }
        return result
    }

    /**
     * Filters out orphan `role="tool"` messages and dangling `assistant.tool_calls`
     * whose matching tool result is missing, preventing HTTP 400 on multi-turn follow-ups.
     */
    fun sanitizePairedHistory(messages: List<AgentMessageEntity>): List<AgentMessageEntity> {
        val result = mutableListOf<AgentMessageEntity>()
        var i = 0
        while (i < messages.size) {
            val current = messages[i]
            val role = AgentMessageRole.fromWire(current.role)
            when (role) {
                AgentMessageRole.USER -> {
                    result.add(current)
                    i += 1
                }
                AgentMessageRole.TOOL -> {
                    // Orphan tool message without a preceding assistant tool_calls block -> drop.
                    i += 1
                }
                AgentMessageRole.ASSISTANT -> {
                    val calls = ToolCallRecord.listFromStorageString(current.toolCallsJson)
                    if (calls.isEmpty()) {
                        result.add(current)
                        i += 1
                    } else {
                        val expectedIds = calls.map { it.id }.toSet()
                        val matchedTools = mutableListOf<AgentMessageEntity>()
                        var j = i + 1
                        while (j < messages.size && AgentMessageRole.fromWire(messages[j].role) == AgentMessageRole.TOOL) {
                            val tid = messages[j].toolCallId
                            if (tid != null && tid in expectedIds) {
                                matchedTools.add(messages[j])
                            }
                            j += 1
                        }
                        val matchedIds = matchedTools.mapNotNull { it.toolCallId }.toSet()
                        if (matchedIds.containsAll(expectedIds)) {
                            result.add(current)
                            result.addAll(matchedTools)
                        } else if (current.content.isNotBlank()) {
                            // Keep visible text if any, stripping dangling tool_callsJson.
                            result.add(current.copy(toolCallsJson = null))
                        }
                        i = j
                    }
                }
            }
        }
        return result
    }

    fun containsRawToolMarkup(text: String): Boolean =
        text.isNotBlank() && rawToolMarkupRegex.containsMatchIn(text)
}
