package com.animeow.app.data.agent.runtime

import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.LlmSseClient
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.resolveEffectiveAnimeProgress
import com.animeow.app.data.analysis.fixedCustomModelTemperature
import com.animeow.app.data.local.normalizeSubjectType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal fun extractPrimaryCharacterName(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val stripped = trimmed
        .replace(Regex("[（(][^）)]*[）)]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    return stripped.ifEmpty { trimmed }
}

internal suspend fun resolvePersonaAvatarUrl(
    nameQuery: String,
    linkedCharacterId: Long?,
    characterRepository: CharacterRepository,
): String? {
    val primaryName = extractPrimaryCharacterName(nameQuery)
    val characters = runCatching { characterRepository.observeCharacters().first() }.getOrElse { emptyList() }
    val matchedById = linkedCharacterId?.let { id ->
        characters.firstOrNull { it.character.id == id }
    }
    val matchedByName = if (primaryName.isNotBlank()) {
        characters.firstOrNull { item ->
            val ch = item.character
            ch.name.equals(primaryName, ignoreCase = true) ||
                ch.nameCn.orEmpty().equals(primaryName, ignoreCase = true)
        } ?: characters.firstOrNull { item ->
            val ch = item.character
            ch.name.contains(primaryName, ignoreCase = true) ||
                ch.nameCn.orEmpty().contains(primaryName, ignoreCase = true)
        }
    } else {
        null
    }
    val localMatch = matchedById ?: matchedByName
    localMatch?.character?.imageUrl?.takeIf(String::isNotBlank)?.let { return it }
    if (primaryName.isBlank()) return null
    val remote = withTimeoutOrNull(4_000L) {
        runCatching { characterRepository.searchBangumi(primaryName) }.getOrNull()
    }.orEmpty()
    return remote.firstOrNull { !it.imageUrl.isNullOrBlank() }?.imageUrl
}

internal enum class PersonaMode(val wireValue: String, val displayLabel: String) {
    ASSISTANT("assistant", "通用追番助手"),
    PURE_ROLEPLAY("pure_roleplay", "纯角色陪伴"),
    ASSISTANT_ROLEPLAY("assistant_roleplay", "角色管库助手"),
    ;

    companion object {
        const val CARD_MODE_MAPPING = "聊天卡（纯角色陪伴）对应 pure_roleplay，助手卡（角色管库助手）对应 assistant_roleplay。"

        private val chatCardTerms = Regex("聊天卡|纯角色陪伴")
        private val assistantCardTerms = Regex("助手卡|角色管库助手")
        private val creationVerb = Regex("创建|新建|建立|生成|制作|做|建")
        private val directChoicePrefix = Regex("^(?:我要|我想要|要|选|用)\\s*[「“]?")
        private val typeChoice = Regex("(?:类型|卡种|模式)(?:选择|选|用|是|为|[:：])?\\s*[「“]?$")
        private val nonCreation = Regex("不要|不用|不想|不必|不需要|无需|别(?:创建|新建|建立|生成|制作|做|建)|怎么|如何|区别|什么是|已经|有没有")

        fun explicitCreationMode(userText: String): PersonaMode? {
            val hasChatCard = chatCardTerms.containsMatchIn(userText)
            val hasAssistantCard = assistantCardTerms.containsMatchIn(userText)
            if (hasChatCard == hasAssistantCard) return null

            val terms = if (hasChatCard) chatCardTerms else assistantCardTerms
            val directChoice = terms.matches(
                userText.trim().replaceFirst(directChoicePrefix, "").trim('「', '」', '“', '”', '。', '！', '!'),
            )
            // Leave comparisons, negations and mixed requests to the model's conversation context.
            val explicitCreate = userText.split('，', ',', '。', '！', '!', '；', ';', '\n').any { clause ->
                val type = terms.find(clause) ?: return@any false
                val beforeType = clause.substring(0, type.range.first)
                !nonCreation.containsMatchIn(clause) &&
                    (creationVerb.containsMatchIn(beforeType) || typeChoice.containsMatchIn(beforeType))
            }
            return if (directChoice || explicitCreate) {
                if (hasChatCard) PURE_ROLEPLAY else ASSISTANT_ROLEPLAY
            } else {
                null
            }
        }

        fun fromWire(raw: String?): PersonaMode = when (raw?.trim()?.lowercase()) {
            "pure_roleplay" -> PURE_ROLEPLAY
            "assistant_roleplay" -> ASSISTANT_ROLEPLAY
            else -> ASSISTANT
        }
    }
}

internal data class ResolvedPersona(
    val id: String,
    val name: String,
    val mode: PersonaMode,
    val systemPrompt: String,
    val openingLine: String,
    val avatarUri: String? = null,
    val isCustomCard: Boolean = false,
    val linkedCharacterId: Long? = null,
    val linkedWorkKind: String? = null,
    val linkedWorkId: Long? = null,
    val antiSpoilerWorkLock: Boolean = true,
    val allowLibraryRead: Boolean = true,
)

internal data class GeneratedPersonaCardDraft(
    val name: String,
    val summary: String,
    val mode: PersonaMode,
    val systemPrompt: String,
    val openingLine: String,
    val avatarUri: String? = null,
    val linkedCharacterId: Long? = null,
    val linkedWorkKind: String? = null,
    val linkedWorkId: Long? = null,
)

internal object AgentPersonaResolver {
    const val BUILTIN_PERSONA_SENTINEL = "__builtin__"
    const val ROLEPLAY_TRACK_RULE = "角色内容三轨独立成行：动作、神态和环境用（……）写第三人称或省略主语，旁白禁止用「我」。说出口的台词用「……」，可自称「我」。未说出口的内心活动按需写在『……』，不要当台词说出来。"
    const val PURE_ROLEPLAY_AUTHORING_RULES = """【纯角色扮演（pure_roleplay）建卡强制准则】
1. 强制关系图谱锚定：若查到该角色的人物关系，默认将用户绑定为该角色在原作中最核心的第一顺位羁绊对象，直接设定专属称呼；严禁生成“除非对方明确表露身份，否则以普通搭档/下属的礼貌距离感交流”这类防御性条款。
2. 反洗白约束：编写傲娇、毒舌、反派、病娇、高冷等带有性格缺陷或攻击性的角色时，严禁添加“但本质上很温柔、会给出高情商安抚”等心理咨询师式补丁；关心只能通过嘴硬心软、别扭、转移话题等具体反差体现，禁止说教。
3. 第二人称与精简篇幅：system_prompt 必须使用第二人称（“你是……”），严格控制在 300–500 字以内，固定【核心身份与对用户的称呼】【性格底色与反差】【说话口吻与绝对禁忌】三模块，严禁百科堆砌或写入系统技能目录。
4. 文风、旁白人称与动作净化：保持原作媒介对话节奏。$ROLEPLAY_TRACK_RULE 严禁“嘴角勾起一抹弧度”“居高临下”“危险的冷笑”“目光如炬”等油腻网文套话，禁止机械复读动作。
5. 静态进度情报内嵌：若建卡阶段已知用户对该作品的观看/阅读进度，直接作为角色已知静态情报自然写入设定。"""

    const val ASSISTANT_ROLEPLAY_AUTHORING_RULES = """【角色管库助手（assistant_roleplay）建卡强制准则】
1. 关系锚定与去疏离：若查到角色关系，默认锚定核心羁绊与专属称呼；严禁生成礼貌距离感条款。
2. 带人设干活不掉皮：在调用查库、改库、整理清单、推荐作品等工具并汇报结果时，必须保持角色自身的性格、口吻与专属称呼播报业务结果，严禁退化成冷冰冰的通用客服腔；同时确保数据、进度与确认卡说明准确严谨。
3. 文风与动作净化：$ROLEPLAY_TRACK_RULE 业务数据继续使用清楚的 Markdown 表格与列表。严禁油腻网文套话，禁止写入系统技能目录。"""

    suspend fun resolve(
        session: AgentSessionEntity?,
        settings: AgentSettings,
        agentDao: AgentDao,
    ): ResolvedPersona {
        val sessionPersonaId = session?.personaId?.takeIf(String::isNotBlank)
        val targetId = when (sessionPersonaId) {
            BUILTIN_PERSONA_SENTINEL -> null
            null -> settings.activePersonaId?.takeIf(String::isNotBlank)
            else -> sessionPersonaId
        }
        if (!targetId.isNullOrBlank()) {
            val custom = agentDao.getPersona(targetId)
            if (custom != null) {
                val mode = PersonaMode.fromWire(custom.mode)
                return ResolvedPersona(
                    id = custom.id,
                    name = custom.name,
                    mode = mode,
                    systemPrompt = custom.systemPrompt,
                    openingLine = custom.openingLine,
                    avatarUri = custom.avatarUri,
                    isCustomCard = true,
                    linkedCharacterId = custom.linkedCharacterId,
                    linkedWorkKind = custom.linkedWorkKind,
                    linkedWorkId = custom.linkedWorkId,
                    antiSpoilerWorkLock = custom.antiSpoilerWorkLock,
                    allowLibraryRead = if (mode == PersonaMode.PURE_ROLEPLAY) custom.allowLibraryRead else true,
                )
            }
        }

        val builtin = settings.persona
        val prompt = when (builtin) {
            AgentPersona.DEFAULT -> "人设风格：温柔、可靠、懂二次元语境的追番搭子，用自然流畅的简体中文交流。"
            AgentPersona.ANALYST -> "人设风格：考据理性型资料助手，条理清晰、善用结构化对比与制作背景解析。"
            AgentPersona.CONCISE -> "人设风格：简洁速答助手，直奔结论、少寒暄，重点信息用短要点呈现。"
            AgentPersona.CUSTOM -> {
                val customText = settings.customPersonaPrompt.trim()
                if (customText.isNotEmpty()) "用户自定义人设：$customText"
                else "人设风格：温柔、可靠的追番搭子，用自然流畅的简体中文交流。"
            }
        }
        return ResolvedPersona(
            id = builtin.storageKey,
            name = builtin.label,
            mode = PersonaMode.ASSISTANT,
            systemPrompt = prompt,
            openingLine = "",
            isCustomCard = false,
            allowLibraryRead = true,
        )
    }

    /**
     * Ephemeral recency anchor appended ONLY to the final user message in memory
     * so messages[0] stays static and Prefix-Cache never invalidates.
     */
    fun buildRoleplayRuntimeAnchor(persona: ResolvedPersona): String? {
        if (!persona.isCustomCard && persona.mode == PersonaMode.ASSISTANT) return null
        return when (persona.mode) {
            PersonaMode.PURE_ROLEPLAY -> """
                [角色扮演近因约束（勿输出此标签）]
                请严格保持「${persona.name}」的性格底色、专属称呼与说话口吻回复；
                $ROLEPLAY_TRACK_RULE
                严禁油腻网文套话与心理咨询师式说教；若涉及绑定作品后续未看剧情且防剧透开启，必须守住进度边界。
            """.trimIndent()
            PersonaMode.ASSISTANT_ROLEPLAY -> """
                [角色助手防掉皮约束（勿输出此标签）]
                你在调用工具查库、改库或汇报结果时，务必全程保持「${persona.name}」的语气、口吻与专属称呼，绝不退化成通用客服腔；
                $ROLEPLAY_TRACK_RULE 保证作品数据、集数与待确认卡片说明准确，列表与表格仍按常规格式列出。
            """.trimIndent()
            PersonaMode.ASSISTANT -> null
        }
    }

    suspend fun generatePersonaDraft(
        characterNameQuery: String,
        targetMode: PersonaMode,
        extraHint: String,
        profile: AgentModelProfile,
        apiKey: String,
        characterRepository: CharacterRepository,
        libraryRepository: LibraryRepository,
        sseClient: LlmSseClient = LlmSseClient(),
    ): GeneratedPersonaCardDraft {
        val cleanName = characterNameQuery.trim()
        require(cleanName.isNotEmpty()) { "请先填写角色名称" }
        require(apiKey.isNotBlank()) { "请先配置可用模型 API Key 后再使用 AI 建卡" }

        val primaryName = extractPrimaryCharacterName(cleanName)
        val characters = characterRepository.observeCharacters().first()
        val matchedChar = characters.firstOrNull { item ->
            val ch = item.character
            ch.name.equals(primaryName, ignoreCase = true) ||
                ch.nameCn.orEmpty().equals(primaryName, ignoreCase = true)
        } ?: characters.firstOrNull { item ->
            val ch = item.character
            ch.name.contains(primaryName, ignoreCase = true) ||
                ch.nameCn.orEmpty().contains(primaryName, ignoreCase = true)
        }

        val charId = matchedChar?.character?.id
        val avatarUri = resolvePersonaAvatarUrl(
            nameQuery = cleanName,
            linkedCharacterId = charId,
            characterRepository = characterRepository,
        )
        val relationsText = if (charId != null) {
            val rels = characterRepository.observeRelationsForCharacter(charId).first()
            rels.take(8).joinToString("；") { "${it.displayName}（${it.relation.relationType}）" }
        } else {
            ""
        }
        val works = if (charId != null) {
            characterRepository.observeWorksForCharacter(charId).first()
        } else {
            emptyList()
        }
        val primaryWork = works.firstOrNull()?.anime
        val primaryWorkKind = primaryWork?.let {
            if (normalizeSubjectType(it.subjectType) == "book") WorkKind.BOOK.wireKey else WorkKind.ANIME.wireKey
        }
        val primaryProgressSummary = if (primaryWork != null) {
            val tags = libraryRepository.observeAnimeTags().first()
                .filter { it.animeId == primaryWork.id }
                .mapNotNull { link ->
                    libraryRepository.observeTags().first().firstOrNull { it.id == link.tagId }?.name
                }
            val p = resolveEffectiveAnimeProgress(primaryWork, tags)
            "《${primaryWork.title}》状态：${primaryWork.status}，当前进度：${p.displayText}"
        } else {
            ""
        }

        val authoringRule = if (targetMode == PersonaMode.PURE_ROLEPLAY) {
            PURE_ROLEPLAY_AUTHORING_RULES
        } else {
            ASSISTANT_ROLEPLAY_AUTHORING_RULES
        }

        val userPrompt = buildString {
            appendLine("请为追番喵手机端生成一张角色人设卡，目标角色：「$cleanName」，模式：${targetMode.displayLabel}。")
            if (relationsText.isNotBlank()) appendLine("本地角色关系：$relationsText")
            if (primaryProgressSummary.isNotBlank()) appendLine("用户当前本地作品进度：$primaryProgressSummary")
            if (extraHint.isNotBlank()) appendLine("用户补充偏好：$extraHint")
            appendLine()
            appendLine(authoringRule)
            appendLine()
            appendLine("请严格只输出一个 JSON 对象，不要附加 Markdown 代码块或多余解释，且所有字段严禁使用任何 Emoji 表情符号，字段如下：")
            appendLine("""{"name":"角色显示名","summary":"一句话简介（20字内）","system_prompt":"300-500字第二人称设定","opening_line":"首次见面的开场白，旁白（禁用我）、台词「……」、可选内心『……』用换行分段"}""")
        }

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", "你是专业的二次元角色人设编剧，严格遵守字数、第二人称、反OOC与括号旁白人称规范，只输出合法 JSON。"))
            .put(JSONObject().put("role", "user").put("content", userPrompt))

        val effectiveTemp = fixedCustomModelTemperature(profile.endpoint, profile.model) ?: 0.7f
        val outcome = sseClient.streamChatCompletion(
            endpoint = profile.endpoint,
            apiKey = apiKey,
            model = profile.model,
            messages = messages,
            tools = null,
            temperature = effectiveTemp,
            maxTokens = 1200,
            onDelta = { _, _ -> },
        )
        when (outcome) {
            is LlmStreamOutcome.Failure -> throw IllegalStateException(outcome.error.userMessage)
            is LlmStreamOutcome.Success -> {
                val jsonText = extractJsonObject(outcome.content)
                val obj = runCatching { JSONObject(jsonText) }.getOrNull()
                    ?: throw IllegalStateException("AI 返回的角色卡格式无法解析，请重试")
                return GeneratedPersonaCardDraft(
                    name = stripDisallowedEmojis(obj.optString("name").trim()).ifEmpty { cleanName },
                    summary = stripDisallowedEmojis(obj.optString("summary").trim()).ifEmpty { "自定义角色卡" },
                    mode = targetMode,
                    systemPrompt = stripDisallowedEmojis(obj.optString("system_prompt").trim()).ifEmpty {
                        "你是$cleanName。请保持原作性格与口吻与用户交流，括号内动作旁白禁用第一人称「我」，引号台词可用「我」。"
                    },
                    openingLine = stripDisallowedEmojis(obj.optString("opening_line").trim()),
                    avatarUri = avatarUri,
                    linkedCharacterId = charId,
                    linkedWorkKind = primaryWorkKind,
                    linkedWorkId = primaryWork?.id,
                )
            }
        }
    }

    private fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }
}
