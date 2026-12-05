package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.WorkRef
import com.animeow.app.data.agent.model.parseAppliedIndices
import com.animeow.app.data.local.normalizeSubjectType
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

internal class ProposeManageTagsTool : AgentTool {
    override val name = "propose_manage_tags"
    override val statusHint = "正在生成标签整理预览方案…"
    override val description = "生成标签整理提案：支持为作品追加/移除/替换标签（单批 targets 最多 200 项，或传 snapshot_id + batch_offset/batch_limit 最多 500 项分批处理），或逐条具名清理 0 使用孤儿标签（delete_orphan_tags=true）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "string"))
                .put("delete_orphan_tags", JSONObject().put("type", "boolean").put("description", "为 true 时扫描并提议清理全部 0 使用孤儿标签"))
                .put("snapshot_id", JSONObject().put("type", "string").put("description", "可选：来自 query_library(complete=true) 的清单快照 ID"))
                .put("batch_offset", JSONObject().put("type", "integer").put("description", "可选：快照分批起始偏移量，默认 0"))
                .put("batch_limit", JSONObject().put("type", "integer").put("description", "可选：单批处理上限，1..500，默认 200"))
                .put(
                    "targets",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("anime", "book", "game", "audio"))))
                                        .put("work_id", JSONObject().put("type", "integer")),
                                )
                                .put("required", JSONArray(listOf("kind", "work_id"))),
                        ),
                )
                .put("add_tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")))
                .put("remove_tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")))
                .put("replace_tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        if (!ctx.canCreateMoreProposals()) return maxProposalsPerTurnError()
        val dao = ctx.mainDatabase.libraryDao()
        if (args.optBoolean("delete_orphan_tags", false)) {
            val usedIds = dao.getAnimeTags().map { it.tagId }.toSet()
            val orphans = dao.getTags().filter { it.id !in usedIds }
            if (orphans.isEmpty()) {
                return ToolExecutionResult.ok(JSONObject().put("nothingToChange", true).put("message", "当前没有 0 使用的孤儿标签"))
            }
            val items = orphans.take(MAX_TARGETS_PER_BATCH).mapIndexed { idx, tag ->
                ProposalItem(
                    index = idx,
                    displayTitle = "孤儿标签 · ${tag.name}",
                    diffSummary = "未使用次数为 0，确认后移除（支持一键撤销）",
                    action = ProposalAction.DeleteOrphanTags(
                        tagIds = listOf(tag.id),
                        tagNames = listOf(tag.name),
                    ),
                )
            }
            val pid = saveAgentProposal(ctx, ProposalCategory.MANAGE_TAGS, "清理 ${items.size} 个孤儿标签", items)
            return ToolExecutionResult.ok(
                JSONObject()
                    .put("proposalId", pid)
                    .put("itemCount", items.size)
                    .put("orphanCount", orphans.size),
            )
        }

        val addTags = jsonArrToList(args.optJSONArray("add_tags"))
        val removeTags = jsonArrToList(args.optJSONArray("remove_tags"))
        val replaceTags = if (args.has("replace_tags") && !args.isNull("replace_tags")) {
            jsonArrToList(args.optJSONArray("replace_tags"))
        } else {
            null
        }
        if (addTags.isEmpty() && removeTags.isEmpty() && replaceTags == null) {
            return ToolExecutionResult.validationError("请提供 add_tags、remove_tags 或 replace_tags")
        }

        val targetRefs = mutableListOf<Pair<WorkKind, Long>>()
        val targetsArr = args.optJSONArray("targets")
        val snapshotId = args.optString("snapshot_id").trim()
        var batchMeta: JSONObject? = null

        if (targetsArr != null && targetsArr.length() > 0) {
            if (targetsArr.length() > MAX_TARGETS_PER_BATCH) {
                return batchLimitExceededError(name, targetsArr.length(), MAX_TARGETS_PER_BATCH, supportsSnapshotPaging = true)
            }
            for (i in 0 until targetsArr.length()) {
                val obj = targetsArr.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(obj.optString("kind"))
                    ?: return ToolExecutionResult.validationError("第 ${i + 1} 项载体无效")
                val id = obj.optLong("work_id", -1L)
                if (id <= 0) return ToolExecutionResult.validationError("第 ${i + 1} 项 work_id 无效")
                targetRefs += kind to id
            }
        } else if (snapshotId.isNotEmpty()) {
            val snap = ctx.agentDao.getQuerySnapshot(snapshotId)
                ?: return ToolExecutionResult.validationError("未找到清单快照：$snapshotId", code = "SNAPSHOT_NOT_FOUND")
            val snapItems = JSONArray(snap.itemsJson)
            if (snapItems.length() == 0) {
                return ToolExecutionResult.validationError("快照 $snapshotId 为空")
            }
            val batchOffset = args.optInt("batch_offset", 0).coerceAtLeast(0)
            val batchLimit = args.optInt("batch_limit", MAX_TARGETS_PER_BATCH).coerceIn(1, MAX_SNAPSHOT_BATCH_LIMIT)
            if (batchOffset >= snapItems.length()) {
                return ToolExecutionResult.validationError("batch_offset（$batchOffset）超出快照总条数（${snapItems.length()}）")
            }
            val endIdx = (batchOffset + batchLimit).coerceAtMost(snapItems.length())
            for (i in batchOffset until endIdx) {
                val it = snapItems.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(it.optString("workKind")) ?: continue
                val id = it.optLong("id", -1L)
                if (id > 0) targetRefs += kind to id
            }
            if (snapItems.length() > batchLimit || batchOffset > 0) {
                batchMeta = buildBatchMetaJson(batchOffset, endIdx - batchOffset, snapItems.length(), batchLimit)
            }
        } else {
            return ToolExecutionResult.validationError("请提供 targets、snapshot_id 或设置 delete_orphan_tags=true")
        }

        if (targetRefs.isEmpty()) {
            return ToolExecutionResult.validationError("没有有效的目标作品")
        }

        val tagsById = dao.getTags().associateBy { it.id }
        val items = mutableListOf<ProposalItem>()
        var skipped = 0

        for ((kind, id) in targetRefs) {
            val (title, beforeTags) = when (kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val a = dao.getAnime(id) ?: return ToolExecutionResult.validationError("找不到作品 #$id")
                    if (a.deletedAt != null) return ToolExecutionResult.validationError("「${a.title}」在回收站中")
                    val actualKind = if (normalizeSubjectType(a.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                    if (actualKind != kind) return ToolExecutionResult.validationError("作品 #$id 载体不匹配")
                    a.title to dao.getTagIdsForAnime(id).mapNotNull { tagsById[it]?.name }
                }
                WorkKind.GAME -> {
                    val g = ctx.mainDatabase.gameDao().get(id) ?: return ToolExecutionResult.validationError("找不到游戏 #$id")
                    g.title to g.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                }
                WorkKind.AUDIO -> {
                    val au = ctx.mainDatabase.audioWorkDao().get(id) ?: return ToolExecutionResult.validationError("找不到音声 #$id")
                    au.title to au.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                }
            }

            val afterTags = if (replaceTags != null) {
                replaceTags.distinct()
            } else {
                val removeSet = removeTags.map { it.lowercase() }.toSet()
                (beforeTags.filter { it.lowercase() !in removeSet } + addTags).distinct()
            }

            if (afterTags == beforeTags) {
                skipped += 1
                continue
            }

            val added = afterTags.filter { t -> beforeTags.none { it.equals(t, ignoreCase = true) } }
            val removed = beforeTags.filter { t -> afterTags.none { it.equals(t, ignoreCase = true) } }
            val diff = buildList {
                if (added.isNotEmpty()) add("新增：${added.joinToString("、")}")
                if (removed.isNotEmpty()) add("移除：${removed.joinToString("、")}")
            }.joinToString("；")

            items += ProposalItem(
                index = items.size,
                displayTitle = "${kind.displayLabel} · $title",
                diffSummary = diff.ifEmpty { "标签已更新" },
                action = ProposalAction.ManageWorkTags(
                    ref = WorkRef(kind, id),
                    expectedTitle = title,
                    addTags = addTags,
                    removeTags = removeTags,
                    replaceTags = replaceTags,
                ),
            )
        }

        if (items.isEmpty()) {
            return ToolExecutionResult.ok(JSONObject().put("nothingToChange", true).put("skippedCount", skipped))
        }
        val batchSuffix = batchMeta?.let { "（第 ${it.optInt("batchIndex")}/${it.optInt("totalBatches")} 批）" }.orEmpty()
        val pTitle = (args.optString("title").trim().ifEmpty { "整理 ${items.size} 部作品标签" }) + batchSuffix
        val pid = saveAgentProposal(ctx, ProposalCategory.MANAGE_TAGS, pTitle, items)
        val payload = JSONObject()
            .put("proposalId", pid)
            .put("itemCount", items.size)
            .put("skippedUnchanged", skipped)
        if (batchMeta != null) {
            payload.put("batch", batchMeta)
            if (batchMeta.optBoolean("hasMoreBatches")) {
                payload.put(
                    "nextStepHint",
                    "还有 ${batchMeta.optInt("remainingCount")} 项未生成，可传 snapshot_id=\"$snapshotId\" 与 batch_offset=${batchMeta.optInt("nextBatchOffset")} 继续下一批。",
                )
            }
        }
        return ToolExecutionResult.ok(payload)
    }

    private fun jsonArrToList(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }

    private companion object {
        const val MAX_TARGETS_PER_BATCH = 200
        const val MAX_SNAPSHOT_BATCH_LIMIT = 500
    }
}

internal class ProposeSeriesChangesTool : AgentTool {
    override val name = "propose_series_changes"
    override val statusHint = "正在生成系列整理预览方案…"
    override val description = "生成系列整理提案：`action=assign` 将指定作品归入已有或新建系列（单批最多 100 部，支持传 snapshot_id + batch_offset/batch_limit）；`action=delete_empty` 删除成员为 0 的空系列（支持 anime_book / game / audio）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("assign", "delete_empty"))))
                .put("series_kind", JSONObject().put("type", "string").put("description", "可选：delete_empty 时的系列类型：anime_book / game / audio，默认 anime_book"))
                .put("series_name", JSONObject().put("type", "string"))
                .put("series_id", JSONObject().put("type", "integer"))
                .put("create_if_missing", JSONObject().put("type", "boolean"))
                .put("snapshot_id", JSONObject().put("type", "string").put("description", "可选：来自 query_library(complete=true) 的清单快照 ID"))
                .put("batch_offset", JSONObject().put("type", "integer").put("description", "可选：快照分批起始偏移量，默认 0"))
                .put("batch_limit", JSONObject().put("type", "integer").put("description", "可选：单批处理上限，1..200，默认 100"))
                .put(
                    "targets",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("anime", "book", "game", "audio"))))
                                        .put("work_id", JSONObject().put("type", "integer"))
                                        .put("role", JSONObject().put("type", "string").put("description", "可选：本篇/续作/前传/外传")),
                                )
                                .put("required", JSONArray(listOf("kind", "work_id"))),
                        ),
                ),
        )
        .put("required", JSONArray().put("action"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        if (!ctx.canCreateMoreProposals()) return maxProposalsPerTurnError()
        val action = args.optString("action").trim().lowercase()
        val dao = ctx.mainDatabase.libraryDao()

        if (action == "delete_empty") {
            val sid = args.optLong("series_id", -1L)
            if (sid <= 0) return ToolExecutionResult.validationError("请提供有效 series_id")
            val seriesKind = args.optString("series_kind", "anime_book").trim().lowercase().ifEmpty { "anime_book" }
            if (seriesKind == "game" || seriesKind == "audio") {
                val msKind = if (seriesKind == "game") com.animeow.app.data.MediaSeriesKind.GAME else com.animeow.app.data.MediaSeriesKind.AUDIO
                val msDao = ctx.mainDatabase.mediaSeriesDao()
                val series = msDao.get(sid) ?: return ToolExecutionResult.validationError("找不到系列 #$sid")
                val count = msDao.members(msKind.name).count { it.seriesId == sid }
                if (count > 0) return ToolExecutionResult.validationError("系列「${series.name}」仍有 $count 部作品，不能删除")
                val item = ProposalItem(
                    index = 0,
                    displayTitle = "删除空系列 · ${series.name}",
                    diffSummary = "当前成员数 0，删除后不影响任何作品",
                    action = ProposalAction.DeleteEmptySeries(seriesId = sid, expectedName = series.name, seriesKind = seriesKind),
                )
                val pid = saveAgentProposal(ctx, ProposalCategory.SERIES_CHANGES, "删除空系列「${series.name}」", listOf(item))
                return ToolExecutionResult.ok(JSONObject().put("proposalId", pid).put("itemCount", 1))
            }
            val series = dao.getSeries(sid) ?: return ToolExecutionResult.validationError("找不到系列 #$sid")
            val count = dao.getActiveAnimes().count { it.seriesId == sid }
            if (count > 0) return ToolExecutionResult.validationError("系列「${series.name}」仍有 $count 部作品，不能删除")
            val item = ProposalItem(
                index = 0,
                displayTitle = "删除空系列 · ${series.name}",
                diffSummary = "当前成员数 0，删除后不影响任何作品",
                action = ProposalAction.DeleteEmptySeries(seriesId = sid, expectedName = series.name, seriesKind = "anime_book"),
            )
            val pid = saveAgentProposal(ctx, ProposalCategory.SERIES_CHANGES, "删除空系列「${series.name}」", listOf(item))
            return ToolExecutionResult.ok(JSONObject().put("proposalId", pid).put("itemCount", 1))
        }

        if (action != "assign") return ToolExecutionResult.validationError("action 必须是 assign 或 delete_empty")
        val seriesId = if (args.has("series_id") && !args.isNull("series_id")) args.optLong("series_id") else null
        val seriesName = args.optString("series_name").trim()
        if (seriesId == null && seriesName.isEmpty()) {
            return ToolExecutionResult.validationError("请提供 series_id 或 series_name")
        }
        val createIfMissing = args.optBoolean("create_if_missing", true)
        val targets = args.optJSONArray("targets")
        val snapshotId = args.optString("snapshot_id").trim()
        val parsedTargets = mutableListOf<Triple<WorkKind, Long, String?>>()
        var batchMeta: JSONObject? = null

        if (targets != null && targets.length() > 0) {
            if (targets.length() > MAX_SERIES_TARGETS_PER_BATCH) {
                return batchLimitExceededError(name, targets.length(), MAX_SERIES_TARGETS_PER_BATCH, supportsSnapshotPaging = true)
            }
            for (i in 0 until targets.length()) {
                val obj = targets.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(obj.optString("kind"))
                    ?: return ToolExecutionResult.validationError("第 ${i + 1} 项载体无效")
                val wid = obj.optLong("work_id", -1L)
                if (wid <= 0) return ToolExecutionResult.validationError("第 ${i + 1} 项 work_id 无效")
                val role = obj.optString("role").trim().takeIf(String::isNotEmpty)
                parsedTargets += Triple(kind, wid, role)
            }
        } else if (snapshotId.isNotEmpty()) {
            val snap = ctx.agentDao.getQuerySnapshot(snapshotId)
                ?: return ToolExecutionResult.validationError("未找到清单快照：$snapshotId", code = "SNAPSHOT_NOT_FOUND")
            val snapItems = JSONArray(snap.itemsJson)
            if (snapItems.length() == 0) {
                return ToolExecutionResult.validationError("快照 $snapshotId 为空")
            }
            val batchOffset = args.optInt("batch_offset", 0).coerceAtLeast(0)
            val batchLimit = args.optInt("batch_limit", MAX_SERIES_TARGETS_PER_BATCH).coerceIn(1, 200)
            if (batchOffset >= snapItems.length()) {
                return ToolExecutionResult.validationError("batch_offset（$batchOffset）超出快照总条数（${snapItems.length()}）")
            }
            val endIdx = (batchOffset + batchLimit).coerceAtMost(snapItems.length())
            for (i in batchOffset until endIdx) {
                val it = snapItems.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(it.optString("workKind")) ?: continue
                val wid = it.optLong("id", -1L)
                if (wid > 0) parsedTargets += Triple(kind, wid, null)
            }
            if (snapItems.length() > batchLimit || batchOffset > 0) {
                batchMeta = buildBatchMetaJson(batchOffset, endIdx - batchOffset, snapItems.length(), batchLimit)
            }
        } else {
            return ToolExecutionResult.validationError("请提供 targets 数组或 snapshot_id")
        }

        if (parsedTargets.isEmpty()) return ToolExecutionResult.validationError("没有可归组的有效作品")

        val resolvedName = seriesId?.let { dao.getSeries(it)?.name } ?: seriesName
        val items = mutableListOf<ProposalItem>()
        for ((idx, triple) in parsedTargets.withIndex()) {
            val (kind, wid, role) = triple
            val (title, expectedSeriesId) = when (kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val a = dao.getAnime(wid) ?: return ToolExecutionResult.validationError("找不到作品 #$wid")
                    a.title to a.seriesId
                }
                WorkKind.GAME -> {
                    val g = ctx.mainDatabase.gameDao().get(wid) ?: return ToolExecutionResult.validationError("找不到游戏 #$wid")
                    g.title to null
                }
                WorkKind.AUDIO -> {
                    val au = ctx.mainDatabase.audioWorkDao().get(wid) ?: return ToolExecutionResult.validationError("找不到音声 #$wid")
                    au.title to null
                }
            }
            items += ProposalItem(
                index = idx,
                displayTitle = "${kind.displayLabel} · $title",
                diffSummary = "归入系列「$resolvedName」" + (role?.let { "（$it）" } ?: ""),
                action = ProposalAction.AssignSeries(
                    seriesId = seriesId,
                    seriesName = resolvedName,
                    createIfMissing = createIfMissing,
                    targetRef = WorkRef(kind, wid),
                    expectedTitle = title,
                    expectedSeriesId = expectedSeriesId,
                    seriesRole = role,
                ),
            )
        }
        val batchSuffix = batchMeta?.let { "（第 ${it.optInt("batchIndex")}/${it.optInt("totalBatches")} 批）" }.orEmpty()
        val pid = saveAgentProposal(ctx, ProposalCategory.SERIES_CHANGES, "归入系列「$resolvedName」$batchSuffix", items)
        val payload = JSONObject().put("proposalId", pid).put("itemCount", items.size)
        if (batchMeta != null) payload.put("batch", batchMeta)
        return ToolExecutionResult.ok(payload)
    }

    private companion object {
        const val MAX_SERIES_TARGETS_PER_BATCH = 100
    }
}

internal class GetProposalStatusTool : AgentTool {
    override val name = "get_proposal_status"
    override val statusHint = "正在核对提案当前状态…"
    override val isParallelSafeReadOnly = true
    override val description = "按 proposal_id 实时查询提案的最新执行状态、已生效数量、冲突详情与可撤销状态。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("proposal_id", JSONObject().put("type", "string")))
        .put("required", JSONArray().put("proposal_id"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val pid = args.optString("proposal_id").trim()
        val p = ctx.agentDao.getProposal(pid)
            ?: return ToolExecutionResult.validationError("未找到提案：$pid", code = "PROPOSAL_NOT_FOUND")
        val status = ProposalStatus.fromWire(p.status)
        val items = runCatching { ProposalItem.listFromJsonString(p.itemsJson) }.getOrDefault(emptyList())
        val applied = parseAppliedIndices(p.appliedIndicesJson)
        val allApplied = status == ProposalStatus.APPLIED || (status == ProposalStatus.PARTIALLY_APPLIED && applied.size == items.size)

        val payload = JSONObject()
            .put("proposalId", p.id)
            .put("title", p.title)
            .put("status", status.wireValue)
            .put("statusLabel", status.displayLabel)
            .put("totalCount", items.size)
            .put("appliedCount", applied.size)
            .put("allItemsApplied", allApplied)
            .put("canRevert", status.canRevert)
            .put("conflictDetail", p.conflictDetail ?: JSONObject.NULL)
            .put("appliedAt", p.appliedAt ?: JSONObject.NULL)
            .put("revertedAt", p.revertedAt ?: JSONObject.NULL)
        if (!allApplied && applied.isNotEmpty()) {
            payload.put("appliedIndices", JSONArray(applied))
        }
        return ToolExecutionResult.ok(payload)
    }
}

internal class CancelProposalTool : AgentTool {
    override val name = "cancel_proposal"
    override val statusHint = "正在撤回待确认提案…"
    override val description = "撤回当前会话中尚未执行的待确认提案（仅对 pending 状态有效）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("proposal_id", JSONObject().put("type", "string")))
        .put("required", JSONArray().put("proposal_id"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val pid = args.optString("proposal_id").trim()
        val rejected = ProposalExecutor(ctx.mainDatabase, ctx.agentDao).rejectProposal(pid, assistantSessionId = ctx.sessionId)
        if (!rejected) return ToolExecutionResult.validationError("当前会话找不到可撤回的待确认提案", code = "PROPOSAL_NOT_PENDING")
        return ToolExecutionResult.ok(JSONObject().put("proposalId", pid).put("status", ProposalStatus.REJECTED.wireValue))
    }
}
