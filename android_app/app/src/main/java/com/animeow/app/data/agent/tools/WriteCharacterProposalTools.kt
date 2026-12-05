package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import org.json.JSONArray
import org.json.JSONObject

internal class ProposeCharacterMutationsTool : AgentTool {
    override val name = "propose_character_mutations"
    override val statusHint = "正在生成角色与关系整理预览方案…"
    override val description = """
生成待用户确认的角色与人物关系整理提案（单批 1–80 项，确认后在单一事务内原子生效且支持一键撤销；绝不触发跨作品「暂定」扩散）。
支持 action：
- `upsert_character`：新建或更新角色档案（可选 `anime_id` + `role_name` + `voice_actor` 顺带绑定出场作品）
- `link_work`：将角色关联到作品（`character_id` 或 `character_name` + `anime_id` + 可选 `role_name` / `voice_actor`）
- `unlink_work`：解除角色与作品的关联
- `upsert_relation`：建立或更新两位角色之间的人物关系（`source_character_id`/`source_name`、`target_character_id`/`target_name`、`relation_type`、`source_role`、`target_role`、`note`、`strength` 1..5）
- `delete_relation`：按 `relation_id` 或双方角色删除指定人物关系
- `delete_character`：删除指定角色及其关联（撤销可完整还原）
- `set_tags`：设置角色标签列表（`character_id` + `tags`）
    """.trimIndent()

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "string").put("description", "方案简短标题"))
                .put(
                    "operations",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put(
                                            "action",
                                            JSONObject().put(
                                                "type",
                                                "string",
                                            ).put(
                                                "enum",
                                                JSONArray(
                                                    listOf(
                                                        "upsert_character",
                                                        "link_work",
                                                        "unlink_work",
                                                        "upsert_relation",
                                                        "delete_relation",
                                                        "delete_character",
                                                        "set_tags",
                                                    ),
                                                ),
                                            ),
                                        )
                                        .put("character_id", JSONObject().put("type", "integer"))
                                        .put("bgm_id", JSONObject().put("type", "integer"))
                                        .put("anilist_id", JSONObject().put("type", "integer"))
                                        .put("name", JSONObject().put("type", "string"))
                                        .put("name_cn", JSONObject().put("type", "string"))
                                        .put("image_url", JSONObject().put("type", "string"))
                                        .put("summary", JSONObject().put("type", "string"))
                                        .put("gender", JSONObject().put("type", "string"))
                                        .put("birth_year", JSONObject().put("type", "integer"))
                                        .put("birth_month", JSONObject().put("type", "integer"))
                                        .put("birth_day", JSONObject().put("type", "integer"))
                                        .put("blood_type", JSONObject().put("type", "string"))
                                        .put("rating", JSONObject().put("type", "integer"))
                                        .put("review", JSONObject().put("type", "string"))
                                        .put("anime_id", JSONObject().put("type", "integer"))
                                        .put("role_name", JSONObject().put("type", "string"))
                                        .put("voice_actor", JSONObject().put("type", "string"))
                                        .put("character_name", JSONObject().put("type", "string"))
                                        .put("source_character_id", JSONObject().put("type", "integer"))
                                        .put("source_name", JSONObject().put("type", "string"))
                                        .put("target_character_id", JSONObject().put("type", "integer"))
                                        .put("target_name", JSONObject().put("type", "string"))
                                        .put("relation_type", JSONObject().put("type", "string"))
                                        .put("source_role", JSONObject().put("type", "string"))
                                        .put("target_role", JSONObject().put("type", "string"))
                                        .put("note", JSONObject().put("type", "string"))
                                        .put("strength", JSONObject().put("type", "integer"))
                                        .put("relation_id", JSONObject().put("type", "integer"))
                                        .put("tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))),
                                )
                                .put("required", JSONArray().put("action")),
                        ),
                ),
        )
        .put("required", JSONArray().put("operations"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        if (!ctx.canCreateMoreProposals()) return maxProposalsPerTurnError()
        val ops = args.optJSONArray("operations")
            ?: return ToolExecutionResult.validationError("请提供 operations 数组")
        if (ops.length() == 0) {
            return ToolExecutionResult.validationError("operations 不能为空")
        }
        if (ops.length() > 80) {
            return batchLimitExceededError(name, ops.length(), 80, supportsSnapshotPaging = false)
        }

        val dao = ctx.mainDatabase.libraryDao()
        val allChars = dao.getCharacterItems().associateBy { it.character.id }
        val items = mutableListOf<ProposalItem>()

        fun optStr(obj: JSONObject, key: String): String? =
            obj.optString(key).trim().takeIf { obj.has(key) && !obj.isNull(key) && it.isNotEmpty() }

        fun optLong(obj: JSONObject, key: String): Long? =
            if (obj.has(key) && !obj.isNull(key)) obj.optLong(key).takeIf { it > 0 } else null

        fun optInt(obj: JSONObject, key: String): Int? =
            if (obj.has(key) && !obj.isNull(key)) obj.optInt(key) else null

        fun charDisplay(cid: Long?, fallbackName: String?): String {
            val c = cid?.let { allChars[it]?.character }
            return c?.nameCn?.takeIf(String::isNotBlank) ?: c?.name ?: fallbackName ?: "指定角色"
        }

        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: continue
            val action = op.optString("action").trim().lowercase()
            when (action) {
                "upsert_character" -> {
                    val cid = optLong(op, "character_id") ?: optLong(op, "id")
                    val existing = cid?.let { allChars[it]?.character }
                    if (cid != null && existing == null) {
                        return ToolExecutionResult.validationError("第 ${i + 1} 项找不到角色 #$cid")
                    }
                    val name = optStr(op, "name") ?: existing?.name
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项新建角色需要提供 name")
                    val nameCn = optStr(op, "name_cn")
                    val display = nameCn ?: existing?.nameCn?.takeIf(String::isNotBlank) ?: name
                    val aid = optLong(op, "anime_id")
                    var workTitle: String? = null
                    if (aid != null) {
                        val anime = dao.getAnime(aid)
                            ?: return ToolExecutionResult.validationError("第 ${i + 1} 项找不到作品 #$aid")
                        if (anime.deletedAt != null) {
                            return ToolExecutionResult.validationError("「${anime.title}」在回收站中，无法关联角色")
                        }
                        workTitle = anime.title
                    }
                    val roleName = optStr(op, "role_name")
                    val va = optStr(op, "voice_actor")
                    val summary = buildList {
                        add(if (existing != null) "更新角色档案" else "新建角色档案")
                        if (workTitle != null) add("关联《$workTitle》${roleName?.let { "（$it）" }.orEmpty()}")
                    }.joinToString("并")

                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "角色 · $display",
                        diffSummary = summary,
                        action = ProposalAction.UpsertCharacter(
                            characterId = cid,
                            bgmId = optLong(op, "bgm_id"),
                            anilistId = optLong(op, "anilist_id"),
                            name = name,
                            nameCn = nameCn,
                            imageUrl = optStr(op, "image_url"),
                            summary = optStr(op, "summary"),
                            gender = optStr(op, "gender"),
                            birthYear = optInt(op, "birth_year"),
                            birthMonth = optInt(op, "birth_month"),
                            birthDay = optInt(op, "birth_day"),
                            bloodType = optStr(op, "blood_type"),
                            rating = optInt(op, "rating"),
                            review = optStr(op, "review"),
                            linkAnimeId = aid,
                            linkExpectedWorkTitle = workTitle,
                            linkRoleName = roleName,
                            linkVoiceActor = va,
                        ),
                    )
                }

                "link_work" -> {
                    val aid = optLong(op, "anime_id")
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项 link_work 缺少 anime_id")
                    val anime = dao.getAnime(aid)
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项找不到作品 #$aid")
                    if (anime.deletedAt != null) {
                        return ToolExecutionResult.validationError("「${anime.title}」在回收站中")
                    }
                    val cid = optLong(op, "character_id")
                    val cname = optStr(op, "character_name") ?: optStr(op, "name")
                    if (cid == null && cname == null) {
                        return ToolExecutionResult.validationError("第 ${i + 1} 项需要 character_id 或 character_name")
                    }
                    if (cid != null && allChars[cid] == null) {
                        return ToolExecutionResult.validationError("第 ${i + 1} 项找不到角色 #$cid")
                    }
                    val role = optStr(op, "role_name")
                    val va = optStr(op, "voice_actor")
                    val label = charDisplay(cid, cname)
                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "角色「$label」↔《${anime.title}》",
                        diffSummary = buildList {
                            add("绑定出场作品")
                            if (role != null) add("定位：$role")
                            if (va != null) add("声优：$va")
                        }.joinToString("；"),
                        action = ProposalAction.LinkCharacterWork(
                            characterId = cid,
                            characterName = cname,
                            animeId = aid,
                            expectedWorkTitle = anime.title,
                            roleName = role,
                            voiceActor = va,
                        ),
                    )
                }

                "unlink_work" -> {
                    val aid = optLong(op, "anime_id")
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项 unlink_work 缺少 anime_id")
                    val anime = dao.getAnime(aid)
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项找不到作品 #$aid")
                    val cid = optLong(op, "character_id")
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项 unlink_work 需要 character_id")
                    val c = allChars[cid]?.character
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项找不到角色 #$cid")
                    if (dao.getAnimeCharacter(aid, cid) == null) {
                        return ToolExecutionResult.validationError("角色「${charDisplay(cid, null)}」当前未关联《${anime.title}》")
                    }
                    val label = charDisplay(cid, c.name)
                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "角色「$label」×《${anime.title}》",
                        diffSummary = "解除作品关联（可撤销恢复）",
                        action = ProposalAction.UnlinkCharacterWork(
                            characterId = cid,
                            characterName = label,
                            animeId = aid,
                            expectedWorkTitle = anime.title,
                        ),
                    )
                }

                "upsert_relation" -> {
                    val srcId = optLong(op, "source_character_id")
                    val srcName = optStr(op, "source_name")
                    val dstId = optLong(op, "target_character_id")
                    val dstName = optStr(op, "target_name")
                    if ((srcId == null && srcName == null) || (dstId == null && dstName == null)) {
                        return ToolExecutionResult.validationError("第 ${i + 1} 项 upsert_relation 需要源角色与目标角色标识")
                    }
                    val relType = optStr(op, "relation_type") ?: "关联"
                    val srcRole = optStr(op, "source_role")
                    val dstRole = optStr(op, "target_role")
                    val strength = (optInt(op, "strength") ?: 3).coerceIn(1, 5)
                    val sLabel = charDisplay(srcId, srcName)
                    val dLabel = charDisplay(dstId, dstName)
                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "$sLabel ↔ $dLabel",
                        diffSummary = "建立/更新关系：$relType" + (srcRole?.let { "（$it）" }.orEmpty()),
                        action = ProposalAction.UpsertCharacterRelation(
                            sourceCharacterId = srcId,
                            sourceName = srcName,
                            targetCharacterId = dstId,
                            targetName = dstName,
                            relationType = relType,
                            sourceRole = srcRole,
                            targetRole = dstRole,
                            note = optStr(op, "note"),
                            strength = strength,
                        ),
                    )
                }

                "delete_relation" -> {
                    val rid = optLong(op, "relation_id") ?: optLong(op, "id")
                    val rel = if (rid != null) {
                        dao.getCharacterRelationById(rid)
                    } else {
                        val srcId = optLong(op, "source_character_id")
                        val dstId = optLong(op, "target_character_id")
                        if (srcId != null && dstId != null) {
                            dao.getCharacterRelation(minOf(srcId, dstId), maxOf(srcId, dstId))
                        } else {
                            null
                        }
                    } ?: return ToolExecutionResult.validationError("第 ${i + 1} 项未找到要删除的人物关系")
                    val sLabel = charDisplay(rel.sourceCharacterId, "#${rel.sourceCharacterId}")
                    val dLabel = charDisplay(rel.targetCharacterId, "#${rel.targetCharacterId}")
                    val label = "$sLabel ↔ $dLabel（${rel.relationType}）"
                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "删除关系 · $label",
                        diffSummary = "移除此人物关系（可撤销还原）",
                        action = ProposalAction.DeleteCharacterRelation(
                            relationId = rel.id,
                            summaryLabel = label,
                        ),
                    )
                }

                "delete_character" -> {
                    val cid = optLong(op, "character_id") ?: optLong(op, "id")
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项 delete_character 需要 character_id")
                    val item = allChars[cid]
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项找不到角色 #$cid")
                    val label = charDisplay(cid, item.character.name)
                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "删除角色 · $label",
                        diffSummary = "删除角色档案及其 ${item.workCount} 部作品关联、${item.relationCount} 条关系（支持完整撤销）",
                        action = ProposalAction.DeleteCharacter(characterId = cid, expectedName = label),
                    )
                }

                "set_tags" -> {
                    val cid = optLong(op, "character_id")
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项 set_tags 需要 character_id")
                    val item = allChars[cid]
                        ?: return ToolExecutionResult.validationError("第 ${i + 1} 项找不到角色 #$cid")
                    val arr = op.optJSONArray("tags") ?: JSONArray()
                    val tags = (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }.distinct()
                    val label = charDisplay(cid, item.character.name)
                    items += ProposalItem(
                        index = items.size,
                        displayTitle = "角色标签 · $label",
                        diffSummary = if (tags.isEmpty()) "清空角色标签" else "设为：${tags.joinToString("、")}",
                        action = ProposalAction.SetCharacterTags(characterId = cid, expectedName = label, tags = tags),
                    )
                }

                else -> return ToolExecutionResult.validationError("第 ${i + 1} 项不支持的角色操作：$action")
            }
        }

        val proposalTitle = args.optString("title").trim().ifEmpty { "角色与关系整理（${items.size} 项）" }
        val pid = saveAgentProposal(ctx, ProposalCategory.CHARACTER_MUTATIONS, proposalTitle, items)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("proposalId", pid)
                .put("itemCount", items.size)
                .put("note", "已生成角色整理预览卡片，等待用户点击确认后生效。"),
        )
    }
}
