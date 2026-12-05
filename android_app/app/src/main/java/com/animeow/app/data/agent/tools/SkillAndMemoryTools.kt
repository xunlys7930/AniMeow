package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.db.AgentSkillEntity
import com.animeow.app.data.agent.runtime.AgentSkillCatalog
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.data.agent.runtime.resolvePersonaAvatarUrl
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class LoadSkillTool : AgentTool {
    override val name = "load_skill"
    override val statusHint = "正在加载追番技能指南…"
    override val isParallelSafeReadOnly = true
    override val description = "按技能标识 slug（如 organize / recommend / spoiler_guard / relations / settings 或自定义技能）按需加载详细操作指南。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("slug", JSONObject().put("type", "string").put("description", "技能标识，如 organize / recommend / spoiler_guard / relations / settings")),
        )
        .put("required", JSONArray().put("slug"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val slug = args.optString("slug").trim()
        if (slug.isEmpty()) return ToolExecutionResult.validationError("请提供技能标识 slug")
        val customSkills = ctx.agentDao.listSkills()
        val skill = AgentSkillCatalog.findBySlugOrTrigger(slug, customSkills)
            ?: return ToolExecutionResult.validationError("未找到启用中的技能：$slug", code = "SKILL_NOT_FOUND")
        return ToolExecutionResult.ok(
            JSONObject()
                .put("slug", skill.slug)
                .put("name", skill.name)
                .put("description", skill.description)
                .put("guide", skill.promptBody),
        )
    }
}

internal class ManageMemoryTool : AgentTool {
    override val name = "manage_memory"
    override val statusHint = "正在更新助手记忆…"
    override val description = "管理三层记忆（list / save / archive / delete）。仅把长期稳定的看番偏好、雷区或角色约定写入常驻（pinned）记忆；不要把“这次想看什么”等单次临时需求写入常驻。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("action", JSONObject().put("type", "string").put("description", "操作类型：list / save / archive / delete"))
                .put("id", JSONObject().put("type", "string").put("description", "记忆编号（更新/归档/删除时可选传入）"))
                .put("tier", JSONObject().put("type", "string").put("description", "层级：pinned（常驻）或 archived（归档），默认 pinned"))
                .put("category", JSONObject().put("type", "string").put("description", "分类：preference / taboo / roleplay_note / taste_profile"))
                .put("content", JSONObject().put("type", "string").put("description", "记忆正文内容（简明扼要）")),
        )
        .put("required", JSONArray().put("action"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val action = args.optString("action").trim().lowercase()
        val scopePersonaId = ctx.activePersonaId?.takeIf { it.isNotBlank() && ctx.isolateMemoryByPersona }
        return when (action) {
            "list" -> {
                val items = ctx.agentDao.listMemories().filter { mem ->
                    if (scopePersonaId != null) mem.personaId == scopePersonaId else mem.personaId == null
                }
                val arr = JSONArray()
                items.forEach { m ->
                    arr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("tier", m.tier)
                            .put("category", m.category)
                            .put("content", m.content)
                            .put("source", m.source)
                            .put("updatedAt", m.updatedAt),
                    )
                }
                ToolExecutionResult.ok(JSONObject().put("count", items.size).put("items", arr))
            }
            "save" -> {
                val content = args.optString("content").trim()
                if (content.isEmpty()) return ToolExecutionResult.validationError("保存记忆需要提供非空 content")
                val tier = args.optString("tier", "pinned").trim().lowercase().let {
                    if (it == "archived") "archived" else "pinned"
                }
                val category = args.optString("category", "preference").trim().ifEmpty { "preference" }
                val existingId = args.optString("id").trim().takeIf(String::isNotEmpty)
                val now = Instant.now().toString()
                val existing = existingId?.let { ctx.agentDao.getMemory(it) }
                val entity = AgentMemoryEntity(
                    id = existing?.id ?: existingId ?: ("mem_" + UUID.randomUUID().toString().replace("-", "").take(12)),
                    tier = tier,
                    category = category,
                    content = content.take(400),
                    source = existing?.source ?: "agent",
                    personaId = scopePersonaId ?: existing?.personaId,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
                ctx.agentDao.upsertMemory(entity)
                ToolExecutionResult.ok(JSONObject().put("saved", true).put("id", entity.id).put("tier", entity.tier))
            }
            "archive" -> {
                val id = args.optString("id").trim()
                if (id.isEmpty()) return ToolExecutionResult.validationError("归档记忆需要提供 id")
                val existing = ctx.agentDao.getMemory(id)
                    ?: return ToolExecutionResult.validationError("未找到记忆：$id", code = "MEMORY_NOT_FOUND")
                ctx.agentDao.upsertMemory(existing.copy(tier = "archived", updatedAt = Instant.now().toString()))
                ToolExecutionResult.ok(JSONObject().put("archived", true).put("id", id))
            }
            "delete" -> {
                val id = args.optString("id").trim()
                if (id.isEmpty()) return ToolExecutionResult.validationError("删除记忆需要提供 id")
                ctx.agentDao.deleteMemory(id)
                ToolExecutionResult.ok(JSONObject().put("deleted", true).put("id", id))
            }
            else -> ToolExecutionResult.validationError("不支持的记忆操作：$action（仅支持 list / save / archive / delete）")
        }
    }
}

/**
 * Allows the assistant to inspect and safely update personas/skills while enforcing
 * full-prompt read before overwriting an existing persona's system_prompt (prevents
 * preview-truncation overwrite bugs).
 */
internal class ManageAssistantConfigTool : AgentTool {
    override val name = "manage_assistant_config"
    override val statusHint = "正在读取或整理人设与技能配置…"
    override val description = "查看或维护自定义人设卡与自定义技能。注意：修改已存在人设的 system_prompt 前，必须先调用 get_persona_full 读取完整原文，严禁凭截断预览覆盖。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("action", JSONObject().put("type", "string").put("description", "list_personas / get_persona_full / save_persona / list_skills / save_skill"))
                .put("persona_id", JSONObject().put("type", "string").put("description", "人设编号"))
                .put("name", JSONObject().put("type", "string").put("description", "人设或技能名称"))
                .put("summary", JSONObject().put("type", "string").put("description", "简短介绍"))
                .put("mode", JSONObject().put("type", "string")
                    .put("enum", JSONArray(listOf(PersonaMode.PURE_ROLEPLAY.wireValue, PersonaMode.ASSISTANT_ROLEPLAY.wireValue)))
                    .put("description", "保存的人设卡类型。${PersonaMode.CARD_MODE_MAPPING} 用户明确指定类型时必须填写并遵循。"))
                .put("system_prompt", JSONObject().put("type", "string").put("description", "完整人设提示词"))
                .put("opening_line", JSONObject().put("type", "string").put("description", "自定义开场白"))
                .put("avatar_url", JSONObject().put("type", "string").put("description", "角色头像 URL（可选，不传将自动按角色名继承或搜索头像）"))
                .put("linked_character_id", JSONObject().put("type", "integer").put("description", "关联本地角色 ID（可选）"))
                .put("slug", JSONObject().put("type", "string").put("description", "技能短标识"))
                .put("description", JSONObject().put("type", "string").put("description", "技能描述"))
                .put("prompt_body", JSONObject().put("type", "string").put("description", "技能正文指令")),
        )
        .put("required", JSONArray().put("action"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val action = args.optString("action").trim().lowercase()
        return when (action) {
            "list_personas" -> {
                val list = ctx.agentDao.listPersonas()
                val arr = JSONArray()
                list.forEach { p ->
                    arr.put(
                        JSONObject()
                            .put("id", p.id)
                            .put("name", p.name)
                            .put("summary", p.summary)
                            .put("mode", p.mode)
                            .put("avatarUrl", p.avatarUri.orEmpty())
                            .put("linkedCharacterId", p.linkedCharacterId ?: JSONObject.NULL)
                            .put("promptPreview", p.systemPrompt.take(120))
                            .put("promptLength", p.systemPrompt.length)
                            .put("previewTruncated", p.systemPrompt.length > 120),
                    )
                }
                ToolExecutionResult.ok(JSONObject().put("count", list.size).put("items", arr))
            }
            "get_persona_full" -> {
                val pid = args.optString("persona_id").trim()
                if (pid.isEmpty()) return ToolExecutionResult.validationError("请提供 persona_id")
                val persona = ctx.agentDao.getPersona(pid)
                    ?: return ToolExecutionResult.validationError("未找到人设：$pid", code = "PERSONA_NOT_FOUND")
                ctx.fullReadPersonaIds.add(pid)
                ToolExecutionResult.ok(
                    JSONObject()
                        .put("id", persona.id)
                        .put("name", persona.name)
                        .put("summary", persona.summary)
                        .put("mode", persona.mode)
                        .put("system_prompt", persona.systemPrompt)
                        .put("opening_line", persona.openingLine)
                        .put("avatarUrl", persona.avatarUri.orEmpty())
                        .put("linkedCharacterId", persona.linkedCharacterId ?: JSONObject.NULL)
                        .put("antiSpoilerWorkLock", persona.antiSpoilerWorkLock)
                        .put("allowLibraryRead", persona.allowLibraryRead),
                )
            }
            "save_persona" -> {
                val pid = args.optString("persona_id").trim().takeIf(String::isNotEmpty)
                val existing = pid?.let { ctx.agentDao.getPersona(it) }
                val newPrompt = args.optString("system_prompt").trim()
                if (existing != null && newPrompt.isNotEmpty() && existing.id !in ctx.fullReadPersonaIds) {
                    return ToolExecutionResult.validationError(
                        "修改已有人设的 system_prompt 前，必须先调用 get_persona_full(persona_id=\"${existing.id}\") 读取完整原文，防止截断预览覆盖丢失后半段设定。",
                        code = "REQUIRE_FULL_PERSONA_READ",
                    )
                }
                val name = args.optString("name").trim().ifEmpty { existing?.name.orEmpty() }
                if (name.isEmpty()) return ToolExecutionResult.validationError("请提供人设名称 name")
                val modeArg = args.optString("mode").trim()
                val requestedMode = ctx.requestedNewPersonaMode
                if (existing == null && requestedMode != null &&
                    PersonaMode.fromWire(modeArg) != requestedMode
                ) {
                    return ToolExecutionResult.validationError(
                        "用户指定了「${requestedMode.displayLabel}」。请使用 mode=${requestedMode.wireValue}，按此类型编写角色设定后再保存。",
                        code = "PERSONA_MODE_MISMATCH",
                    )
                }
                val modeRaw = modeArg.ifEmpty { existing?.mode ?: PersonaMode.PURE_ROLEPLAY.wireValue }
                val mode = PersonaMode.fromWire(modeRaw)
                if (mode == PersonaMode.ASSISTANT) {
                    return ToolExecutionResult.validationError("自定义人设模式仅支持 pure_roleplay 或 assistant_roleplay")
                }
                val finalPrompt = newPrompt.ifEmpty { existing?.systemPrompt.orEmpty() }
                if (finalPrompt.isEmpty()) return ToolExecutionResult.validationError("请提供 system_prompt")
                val requestedCharId = args.optLong("linked_character_id", -1L).takeIf { it > 0L } ?: existing?.linkedCharacterId
                val requestedAvatar = args.optString("avatar_url").trim().takeIf(String::isNotEmpty)
                val resolvedAvatar = requestedAvatar
                    ?: existing?.avatarUri?.takeIf(String::isNotBlank)
                    ?: resolvePersonaAvatarUrl(
                        nameQuery = name,
                        linkedCharacterId = requestedCharId,
                        characterRepository = ctx.characterRepository,
                    )
                val now = Instant.now().toString()
                val entity = AgentPersonaEntity(
                    id = existing?.id ?: pid ?: ("persona_" + UUID.randomUUID().toString().replace("-", "").take(10)),
                    name = name,
                    summary = args.optString("summary").trim().ifEmpty { existing?.summary ?: "自定义人设" },
                    mode = mode.wireValue,
                    systemPrompt = finalPrompt,
                    openingLine = args.optString("opening_line").trim().ifEmpty { existing?.openingLine.orEmpty() },
                    avatarUri = resolvedAvatar,
                    linkedCharacterId = requestedCharId,
                    linkedWorkKind = existing?.linkedWorkKind,
                    linkedWorkId = existing?.linkedWorkId,
                    antiSpoilerWorkLock = existing?.antiSpoilerWorkLock ?: true,
                    allowLibraryRead = existing?.allowLibraryRead ?: (mode == PersonaMode.ASSISTANT_ROLEPLAY),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
                ctx.agentDao.upsertPersona(entity)
                ctx.fullReadPersonaIds.add(entity.id)
                ToolExecutionResult.ok(
                    JSONObject()
                        .put("saved", true)
                        .put("id", entity.id)
                        .put("name", entity.name)
                        .put("mode", entity.mode)
                        .put("avatarUrl", entity.avatarUri.orEmpty()),
                )
            }
            "list_skills" -> {
                val skills = ctx.agentDao.listSkills()
                val arr = JSONArray()
                skills.forEach { s ->
                    arr.put(
                        JSONObject()
                            .put("id", s.id)
                            .put("slug", s.slug)
                            .put("name", s.name)
                            .put("description", s.description)
                            .put("enabled", s.enabled),
                    )
                }
                ToolExecutionResult.ok(JSONObject().put("count", skills.size).put("items", arr))
            }
            "save_skill" -> {
                val slug = args.optString("slug").trim().removePrefix("/")
                val name = args.optString("name").trim()
                val body = args.optString("prompt_body").trim()
                if (slug.isEmpty() || name.isEmpty() || body.isEmpty()) {
                    return ToolExecutionResult.validationError("保存技能需要提供 slug、name 与 prompt_body")
                }
                val existing = ctx.agentDao.getSkillBySlug(slug)
                val now = Instant.now().toString()
                val entity = AgentSkillEntity(
                    id = existing?.id ?: ("skill_" + UUID.randomUUID().toString().replace("-", "").take(10)),
                    slug = slug,
                    name = name,
                    description = args.optString("description").trim().ifEmpty { existing?.description ?: name },
                    promptBody = body,
                    enabled = existing?.enabled ?: true,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
                ctx.agentDao.upsertSkill(entity)
                ToolExecutionResult.ok(JSONObject().put("saved", true).put("id", entity.id).put("slug", entity.slug))
            }
            else -> ToolExecutionResult.validationError("不支持的 action：$action")
        }
    }
}
