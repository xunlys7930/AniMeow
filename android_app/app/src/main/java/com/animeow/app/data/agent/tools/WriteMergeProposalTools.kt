package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.local.normalizeSubjectType
import org.json.JSONArray
import org.json.JSONObject

internal class ProposeMergeDuplicatesTool : AgentTool {
    override val name = "propose_merge_duplicates"
    override val statusHint = "正在生成重复作品合并预览方案…"
    override val description = """
生成待用户确认的重复作品合并或回收站占位清理提案（支持一键完整撤销）：
- `merges`：最多 30 组重复合并，每组需指定 `kind`（anime/book）、保留的 `target_id` 和要合并并移入回收站的 `source_ids`。合并会保留别名、标签、角色、观看记录、分集资料与评价。
- `purge_trashed_ids`：最多 100 条已在回收站中的占位条目彻底清理（仅限回收站内条目）。
    """.trimIndent()

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "string").put("description", "方案简短标题"))
                .put(
                    "merges",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("anime", "book"))))
                                        .put("target_id", JSONObject().put("type", "integer").put("description", "保留的主作品 ID"))
                                        .put("source_ids", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")).put("description", "要合并入主作品的重复 ID 列表"))
                                        .put("adopt_source_external_id", JSONObject().put("type", "boolean").put("description", "主条目缺少外部编号时是否继承重复项的外部编号，默认 true")),
                                )
                                .put("required", JSONArray(listOf("kind", "target_id", "source_ids"))),
                        ),
                )
                .put(
                    "purge_trashed_ids",
                    JSONObject()
                        .put("type", "array")
                        .put("items", JSONObject().put("type", "integer"))
                        .put("description", "可选：彻底清理已在回收站中的条目 ID 列表（最多 20 条）"),
                ),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        if (!ctx.canCreateMoreProposals()) return maxProposalsPerTurnError()
        val mergesArr = args.optJSONArray("merges")
        val purgeArr = args.optJSONArray("purge_trashed_ids")
        if ((mergesArr == null || mergesArr.length() == 0) && (purgeArr == null || purgeArr.length() == 0)) {
            return ToolExecutionResult.validationError("请提供 merges 或 purge_trashed_ids")
        }

        val dao = ctx.mainDatabase.libraryDao()
        val items = mutableListOf<ProposalItem>()

        if (mergesArr != null && mergesArr.length() > 0) {
            if (mergesArr.length() > 30) {
                return batchLimitExceededError(name, mergesArr.length(), 30, supportsSnapshotPaging = false)
            }
            for (i in 0 until mergesArr.length()) {
                val obj = mergesArr.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(obj.optString("kind"))
                if (kind != WorkKind.ANIME && kind != WorkKind.BOOK) {
                    return ToolExecutionResult.validationError("第 ${i + 1} 组重复合并仅支持动画或书籍")
                }
                val targetId = obj.optLong("target_id", -1L)
                if (targetId <= 0) return ToolExecutionResult.validationError("第 ${i + 1} 组缺少有效 target_id")
                val srcJson = obj.optJSONArray("source_ids")
                    ?: return ToolExecutionResult.validationError("第 ${i + 1} 组缺少 source_ids")
                val sourceIds = (0 until srcJson.length()).map { srcJson.getLong(it) }.distinct().filter { it != targetId }
                if (sourceIds.isEmpty()) {
                    return ToolExecutionResult.validationError("第 ${i + 1} 组 source_ids 不能为空且不能与 target_id 相同")
                }

                val target = dao.getAnime(targetId)
                    ?: return ToolExecutionResult.validationError("找不到保留条目 #$targetId")
                if (target.deletedAt != null) {
                    return ToolExecutionResult.validationError("「${target.title}」在回收站中，不能作为保留主条目")
                }
                val targetActualKind = if (normalizeSubjectType(target.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                if (targetActualKind != kind) {
                    return ToolExecutionResult.validationError("条目 #$targetId 实际为「${targetActualKind.displayLabel}」，与指定载体不一致")
                }

                val sources = dao.getAnimes(sourceIds)
                if (sources.size != sourceIds.size) {
                    return ToolExecutionResult.validationError("第 ${i + 1} 组中部分待合并作品不存在")
                }
                sources.forEach { src ->
                    if (src.deletedAt != null) {
                        return ToolExecutionResult.validationError("「${src.title}」已经在回收站中")
                    }
                    val sKind = if (normalizeSubjectType(src.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                    if (sKind != targetActualKind) {
                        return ToolExecutionResult.validationError("动画和书籍不能合并为同一个条目（#${src.id}「${src.title}」）")
                    }
                }

                val adoptExt = obj.optBoolean("adopt_source_external_id", true)
                items += ProposalItem(
                    index = items.size,
                    displayTitle = "合并重复 · ${target.title}",
                    diffSummary = "保留 #${target.id}，合并 ${sources.joinToString("、") { "#${it.id}「${it.title}」" }}（源条目移入回收站，支持完整撤销）",
                    action = ProposalAction.MergeDuplicateAnimes(
                        kind = kind,
                        targetId = target.id,
                        expectedTargetTitle = target.title,
                        expectedTargetUpdatedMarker = (target.updatedAt ?: 0L).toString(),
                        sourceIds = sources.map { it.id },
                        expectedSourceTitles = sources.map { it.title },
                        adoptSourceExternalId = adoptExt,
                    ),
                )
            }
        }

        if (purgeArr != null && purgeArr.length() > 0) {
            if (purgeArr.length() > 100) {
                return batchLimitExceededError(name, purgeArr.length(), 100, supportsSnapshotPaging = false)
            }
            val ids = (0 until purgeArr.length()).map { purgeArr.getLong(it) }.distinct()
            val titles = mutableListOf<String>()
            for (aid in ids) {
                val item = dao.getAnime(aid) ?: return ToolExecutionResult.validationError("找不到条目 #$aid")
                if (item.deletedAt == null) {
                    return ToolExecutionResult.validationError("「${item.title}」(#$aid) 不在回收站中，不能直接彻底清理")
                }
                titles += item.title
            }
            items += ProposalItem(
                index = items.size,
                displayTitle = "清理 ${ids.size} 条回收站占位条目",
                diffSummary = titles.take(5).joinToString("、") + if (titles.size > 5) " 等 ${titles.size} 项" else "",
                action = ProposalAction.PurgeTrashedPlaceholders(
                    animeIds = ids,
                    expectedTitles = titles,
                ),
            )
        }

        val pTitle = args.optString("title").trim().ifEmpty {
            if (items.size == 1) items.first().displayTitle else "重复作品整理（${items.size} 项）"
        }
        val pid = saveAgentProposal(ctx, ProposalCategory.MERGE_DUPLICATES, pTitle, items)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("proposalId", pid)
                .put("itemCount", items.size)
                .put("note", "已生成重复整理预览卡片，等待用户点击确认后执行。"),
        )
    }
}
