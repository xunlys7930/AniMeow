package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.WorkPatch
import com.animeow.app.data.agent.model.WorkRef
import com.animeow.app.data.audio.audioLookupCode
import com.animeow.app.data.games.GameCatalogService
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.remote.DiscoveryFeedMode
import com.animeow.app.data.remote.DiscoveryFilters
import com.animeow.app.data.remote.DiscoverySourceFilter
import com.animeow.app.data.remote.MediaCatalogService
import com.animeow.app.data.remote.RemoteAnime
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal fun normalizeWorkStatusForKind(kind: WorkKind, raw: String): String {
    val clean = raw.trim()
    return when (kind) {
        WorkKind.GAME -> when (clean) {
            "想看", "未看", "未玩" -> "想玩"
            "在看", "在读", "进行中" -> "在玩"
            "看完", "已看", "已读", "已完成", "完成", "通关", "已通关" -> "已玩"
            "抛弃" -> "弃坑"
            else -> clean
        }
        WorkKind.AUDIO -> when (clean) {
            "想看", "未看", "未听" -> "想听"
            "在看", "在读", "进行中" -> "在听"
            "看完", "已看", "已读", "已完成", "完成", "听完" -> "已听"
            "抛弃" -> "弃坑"
            else -> clean
        }
        WorkKind.ANIME, WorkKind.BOOK -> when (clean) {
            "抛弃" -> "弃坑"
            else -> clean
        }
    }
}

internal fun normalizeProposalExternalSource(raw: String?): String? {
    val clean = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return when (clean.lowercase()) {
        "bangumi", "bgm", "bgm.tv" -> "bangumi"
        "anilist" -> "anilist"
        "kitsu" -> "kitsu"
        "tvmaze" -> "tvmaze"
        "server", "资料库服务器" -> "server"
        else -> clean.lowercase()
    }
}

internal class ProposeUpdateWorksTool : AgentTool {
    override val name = "propose_update_works"
    override val statusHint = "正在生成作品修改预览方案…"
    override val description = """
生成待用户确认的作品修改提案（支持动画、书籍、游戏、音声全部载体）。
清空个人评分时请传 `personal_score: null`（或 `0`），系统会自动对动画/书籍写为空、对游戏/音声置 0。
支持两种传参方式：
1) `operations`: 逐项数组（单批最多 200 项，超限可按提示分批），每项必须包含 `kind`（anime/book/game/audio）与 `work_id`，以及要修改的字段；
2) `snapshot_id` + `patch`: 对清单快照批量应用统一修改；若快照超过单批上限，可配合 `batch_offset` 与 `batch_limit`（默认 200，最大 500）分批生成。
    """.trimIndent()

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "string").put("description", "方案简短标题"))
                .put("snapshot_id", JSONObject().put("type", "string").put("description", "可选：来自 query_library(complete=true) 的清单快照 ID"))
                .put("batch_offset", JSONObject().put("type", "integer").put("description", "可选：快照分批起始偏移量，默认 0"))
                .put("batch_limit", JSONObject().put("type", "integer").put("description", "可选：单批处理上限，1..500，默认 200"))
                .put("patch", patchSchema("批量统一修改对象（与 snapshot_id 配合）"))
                .put(
                    "operations",
                    JSONObject()
                        .put("type", "array")
                        .put("description", "逐项修改列表（单批最多 200 项）")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put("properties", patchPropertiesSchema(includeIdentity = true))
                                .put("required", JSONArray(listOf("kind", "work_id"))),
                        ),
                ),
        )

    private fun patchPropertiesSchema(includeIdentity: Boolean): JSONObject = JSONObject().apply {
        if (includeIdentity) {
            put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("anime", "book", "game", "audio"))))
            put("work_id", JSONObject().put("type", "integer"))
        }
        put("title", JSONObject().put("type", "string"))
        put("original_title", JSONObject().put("type", "string"))
        put("status", JSONObject().put("type", "string"))
        put("watched_episodes", JSONObject().put("type", "integer"))
        put("total_episodes", JSONObject().put("type", "integer"))
        put("book_read_volumes", JSONObject().put("type", "integer"))
        put("book_read_chapters", JSONObject().put("type", "integer"))
        put("play_minutes", JSONObject().put("type", "integer"))
        put("listened_seconds", JSONObject().put("type", "integer"))
        put("duration_seconds", JSONObject().put("type", "integer"))
        put("personal_score", JSONObject().put("type", JSONArray(listOf("number", "null"))).put("description", "0~10 分制；传 null 或 0 表示清空为未评"))
        put("review", JSONObject().put("type", "string"))
        put("memo", JSONObject().put("type", "string"))
        put("air_date", JSONObject().put("type", "string"))
        put("release_date", JSONObject().put("type", "string"))
        put("cover_url", JSONObject().put("type", "string"))
        put("studio", JSONObject().put("type", "string").put("description", "制作方 / 作者出版社 / 游戏开发商 / 音声社团"))
        put("developer", JSONObject().put("type", "string"))
        put("circle", JSONObject().put("type", "string"))
        put("publisher", JSONObject().put("type", "string"))
        put("platforms", JSONObject().put("type", "string"))
        put("selected_platform", JSONObject().put("type", "string"))
        put("genre", JSONObject().put("type", "string"))
        put("synopsis", JSONObject().put("type", "string"))
        put("media_format", JSONObject().put("type", "string"))
        put("voice_actors", JSONObject().put("type", "string"))
        put("category", JSONObject().put("type", "string"))
        put("work_code", JSONObject().put("type", "string"))
        put("source_url", JSONObject().put("type", "string"))
        put("started_on", JSONObject().put("type", "string"))
        put("finished_on", JSONObject().put("type", "string"))
        put("external_source", JSONObject().put("type", "string"))
        put("external_id", JSONObject().put("type", "string"))
    }

    private fun patchSchema(desc: String): JSONObject = JSONObject()
        .put("type", "object")
        .put("description", desc)
        .put("properties", patchPropertiesSchema(includeIdentity = false))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        if (!ctx.canCreateMoreProposals()) return maxProposalsPerTurnError()
        val rawOps = mutableListOf<Pair<WorkRef, WorkPatch>>()
        val opsArr = args.optJSONArray("operations")
        val snapshotId = args.optString("snapshot_id").trim()
        var batchMeta: JSONObject? = null

        if (opsArr != null && opsArr.length() > 0) {
            if (opsArr.length() > MAX_OPERATIONS_PER_BATCH) {
                return batchLimitExceededError(name, opsArr.length(), MAX_OPERATIONS_PER_BATCH, supportsSnapshotPaging = true)
            }
            for (i in 0 until opsArr.length()) {
                val obj = opsArr.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(obj.optString("kind"))
                    ?: return ToolExecutionResult.validationError("第 ${i + 1} 项缺少有效载体 kind")
                val id = obj.optLong("work_id", -1L)
                if (id <= 0) return ToolExecutionResult.validationError("第 ${i + 1} 项缺少有效 work_id")
                val patch = parsePatch(kind, obj)
                if (patch.isEmpty()) return ToolExecutionResult.validationError("第 ${i + 1} 项未提供任何修改字段")
                rawOps += WorkRef(kind, id) to patch
            }
        } else if (snapshotId.isNotEmpty()) {
            val snap = ctx.agentDao.getQuerySnapshot(snapshotId)
                ?: return ToolExecutionResult.validationError("未找到清单快照：$snapshotId", code = "SNAPSHOT_NOT_FOUND")
            val patchObj = args.optJSONObject("patch")
                ?: return ToolExecutionResult.validationError("使用 snapshot_id 时请提供 patch 对象")
            val snapItems = JSONArray(snap.itemsJson)
            if (snapItems.length() == 0) {
                return ToolExecutionResult.validationError("快照 $snapshotId 为空，没有可修改的作品")
            }
            val batchOffset = args.optInt("batch_offset", 0).coerceAtLeast(0)
            val batchLimit = args.optInt("batch_limit", MAX_OPERATIONS_PER_BATCH).coerceIn(1, MAX_SNAPSHOT_BATCH_LIMIT)
            if (batchOffset >= snapItems.length()) {
                return ToolExecutionResult.validationError("batch_offset（$batchOffset）超出快照总条数（${snapItems.length()}）")
            }
            val endIdx = (batchOffset + batchLimit).coerceAtMost(snapItems.length())
            for (i in batchOffset until endIdx) {
                val it = snapItems.optJSONObject(i) ?: continue
                val kind = WorkKind.fromWire(it.optString("workKind")) ?: continue
                val id = it.optLong("id", -1L)
                if (id <= 0) continue
                val patch = parsePatch(kind, patchObj)
                if (patch.isEmpty()) return ToolExecutionResult.validationError("patch 未提供任何修改字段")
                rawOps += WorkRef(kind, id) to patch
            }
            if (snapItems.length() > batchLimit || batchOffset > 0) {
                batchMeta = buildBatchMetaJson(batchOffset, endIdx - batchOffset, snapItems.length(), batchLimit)
            }
        } else {
            return ToolExecutionResult.validationError("请提供 operations 或 snapshot_id + patch")
        }

        if (rawOps.isEmpty()) return ToolExecutionResult.validationError("没有可生成的有效修改项")

        val dao = ctx.mainDatabase.libraryDao()
        val gameDao = ctx.mainDatabase.gameDao()
        val audioDao = ctx.mainDatabase.audioWorkDao()
        val items = mutableListOf<ProposalItem>()

        for ((idx, pair) in rawOps.withIndex()) {
            val (ref, patch) = pair
            when (ref.kind) {
                WorkKind.ANIME, WorkKind.BOOK -> {
                    val anime = dao.getAnime(ref.id)
                        ?: return ToolExecutionResult.validationError("找不到${ref.kind.displayLabel} #${ref.id}")
                    if (anime.deletedAt != null) return ToolExecutionResult.validationError("「${anime.title}」在回收站中，无法修改")
                    val actualKind = if (normalizeSubjectType(anime.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                    if (actualKind != ref.kind) {
                        return ToolExecutionResult.validationError("编号 #${ref.id} 实际为「${actualKind.displayLabel}」，而非「${ref.kind.displayLabel}」")
                    }
                    val diffs = buildList {
                        patch.title?.let { add("标题：${anime.title} -> $it") }
                        patch.originalTitle?.let { add("原名：${anime.originalTitle ?: "未填"} -> $it") }
                        patch.status?.let { add("状态：${anime.status} -> $it") }
                        if (patch.watchedEpisodes != null || patch.totalEpisodes != null) {
                            val newW = patch.watchedEpisodes ?: anime.watchedEpisodes
                            val newT = patch.totalEpisodes ?: anime.totalEpisodes
                            val oldTLabel = if (anime.totalEpisodes <= 0) "未知" else "${anime.totalEpisodes}"
                            val newTLabel = if (newT <= 0) "未知" else "$newT"
                            add("进度：${anime.watchedEpisodes}/$oldTLabel -> $newW/$newTLabel")
                        }
                        patch.bookReadVolumes?.let { add("已读卷数：${anime.bookReadVolumes ?: 0} -> $it") }
                        patch.bookReadChapters?.let { add("已读话数：${anime.bookReadChapters ?: 0} -> $it") }
                        if (patch.clearPersonalScore || (patch.personalScore != null && patch.personalScore <= 0.0)) {
                            val oldScore = anime.rating?.takeIf { it > 0 }?.let { "${it / 10.0}" } ?: "未评"
                            add("评分：$oldScore -> 未评")
                        } else if (patch.personalScore != null) {
                            val oldScore = anime.rating?.takeIf { it > 0 }?.let { "${it / 10.0}" } ?: "未评"
                            add("评分：$oldScore -> ${patch.personalScore}")
                        }
                        patch.mediaFormat?.let { add("形态：${anime.mediaFormat ?: "未填"} -> $it") }
                        patch.studio?.let { add("制作/作者：${anime.studio ?: "未填"} -> $it") }
                        patch.review?.let { add("短评已更新") }
                        patch.memo?.let { add("备注已更新") }
                        patch.synopsis?.let { add("简介已更新") }
                        patch.airDate?.let { add("日期：${anime.airDate ?: "未填"} -> $it") }
                        patch.startedOn?.let { add("开始日期：${anime.watchStartDate ?: "未填"} -> $it") }
                        patch.finishedOn?.let { add("完成日期：${anime.watchFinishDate ?: "未填"} -> $it") }
                        patch.coverUrl?.let { add("封面已更新") }
                        patch.externalId?.let { add("外链：${patch.externalSource ?: anime.externalSource ?: "bangumi"}:$it") }
                    }
                    items += ProposalItem(
                        index = idx,
                        displayTitle = "${actualKind.displayLabel} · ${anime.title}",
                        diffSummary = diffs.joinToString("；").ifEmpty { "资料更新" },
                        action = ProposalAction.UpdateWork(
                            ref = WorkRef(actualKind, anime.id),
                            expectedTitle = anime.title,
                            expectedStatus = anime.status,
                            expectedUpdatedMarker = (anime.updatedAt ?: 0L).toString(),
                            patch = patch,
                        ),
                    )
                }
                WorkKind.GAME -> {
                    val game = gameDao.get(ref.id) ?: return ToolExecutionResult.validationError("找不到游戏 #${ref.id}")
                    if (game.deletedAt != null) return ToolExecutionResult.validationError("游戏「${game.title}」在回收站中")
                    val diffs = buildList {
                        patch.title?.let { add("标题：${game.title} -> $it") }
                        patch.originalTitle?.let { add("原名：${game.originalTitle.ifBlank { "未填" }} -> $it") }
                        patch.status?.let { add("状态：${game.status} -> $it") }
                        patch.playMinutes?.let { add("时长：${game.playMinutes}分 -> ${it}分") }
                        if (patch.clearPersonalScore || (patch.personalScore != null && patch.personalScore <= 0.0)) {
                            add("评分：${if (game.rating > 0) game.rating else "未评"} -> 未评")
                        } else if (patch.personalScore != null) {
                            add("评分：${if (game.rating > 0) game.rating else "未评"} -> ${patch.personalScore}")
                        }
                        patch.studio?.let { add("开发商：${game.developer.ifBlank { "未填" }} -> $it") }
                        patch.publisher?.let { add("发行商：${game.publisher.ifBlank { "未填" }} -> $it") }
                        patch.platforms?.let { add("平台：$it") }
                        patch.selectedPlatform?.let { add("游玩平台：$it") }
                        patch.genre?.let { add("类型：$it") }
                        patch.airDate?.let { add("发售日：${game.releaseDate.ifBlank { "未填" }} -> $it") }
                        patch.startedOn?.let { add("开始日期：$it") }
                        patch.finishedOn?.let { add("通关日期：$it") }
                        patch.review?.let { add("心得已更新") }
                        patch.synopsis?.let { add("简介已更新") }
                        patch.coverUrl?.let { add("封面已更新") }
                        patch.externalId?.let { add("外链：${patch.externalSource ?: "bangumi"}:$it") }
                    }
                    items += ProposalItem(
                        index = idx,
                        displayTitle = "游戏 · ${game.title}",
                        diffSummary = diffs.joinToString("；").ifEmpty { "资料更新" },
                        action = ProposalAction.UpdateWork(
                            ref = WorkRef(WorkKind.GAME, game.id),
                            expectedTitle = game.title,
                            expectedStatus = game.status,
                            expectedUpdatedMarker = game.updatedAt,
                            patch = patch,
                        ),
                    )
                }
                WorkKind.AUDIO -> {
                    val audio = audioDao.get(ref.id) ?: return ToolExecutionResult.validationError("找不到音声 #${ref.id}")
                    if (audio.deletedAt != null) return ToolExecutionResult.validationError("音声「${audio.title}」在回收站中")
                    val diffs = buildList {
                        patch.title?.let { add("标题：${audio.title} -> $it") }
                        patch.originalTitle?.let { add("原名：${audio.originalTitle.ifBlank { "未填" }} -> $it") }
                        patch.status?.let { add("状态：${audio.status} -> $it") }
                        patch.category?.let { add("分类：${audio.category} -> $it") }
                        patch.listenedSeconds?.let { add("已听：${audio.listenedSeconds}秒 -> ${it}秒") }
                        patch.durationSeconds?.let { add("总时长：${audio.durationSeconds}秒 -> ${it}秒") }
                        if (patch.clearPersonalScore || (patch.personalScore != null && patch.personalScore <= 0.0)) {
                            add("评分：${if (audio.rating > 0) audio.rating else "未评"} -> 未评")
                        } else if (patch.personalScore != null) {
                            add("评分：${if (audio.rating > 0) audio.rating else "未评"} -> ${patch.personalScore}")
                        }
                        patch.studio?.let { add("社团：${audio.circle.ifBlank { "未填" }} -> $it") }
                        patch.voiceActors?.let { add("声优：$it") }
                        patch.airDate?.let { add("发售日：${audio.releaseDate.ifBlank { "未填" }} -> $it") }
                        (patch.workCode ?: patch.externalId)?.let { add("编号：$it") }
                        patch.sourceUrl?.let { add("来源链接已更新") }
                        patch.review?.let { add("感想已更新") }
                        patch.coverUrl?.let { add("封面已更新") }
                    }
                    items += ProposalItem(
                        index = idx,
                        displayTitle = "音声 · ${audio.title}",
                        diffSummary = diffs.joinToString("；").ifEmpty { "资料更新" },
                        action = ProposalAction.UpdateWork(
                            ref = WorkRef(WorkKind.AUDIO, audio.id),
                            expectedTitle = audio.title,
                            expectedStatus = audio.status,
                            expectedUpdatedMarker = audio.updatedAt,
                            patch = patch,
                        ),
                    )
                }
            }
        }

        val batchSuffix = batchMeta?.let { "（第 ${it.optInt("batchIndex")}/${it.optInt("totalBatches")} 批）" }.orEmpty()
        val baseTitle = args.optString("title").trim().ifEmpty {
            if (items.size == 1) "修改「${items.first().displayTitle}」" else "批量修改 ${items.size} 部作品"
        }
        val title = if (batchSuffix.isNotEmpty() && !baseTitle.contains("第 ")) baseTitle + batchSuffix else baseTitle
        val proposalId = saveAgentProposal(ctx, ProposalCategory.UPDATE_WORKS, title, items)

        val sampleDiffs = JSONArray(items.take(3).map {
            JSONObject().put("title", it.displayTitle).put("diff", it.diffSummary)
        })
        val payload = JSONObject()
            .put("proposalId", proposalId)
            .put("status", ProposalStatus.PENDING.wireValue)
            .put("itemCount", items.size)
            .put("sampleDiffs", sampleDiffs)
            .put("note", "已生成待确认卡片，等待用户点击确认后才会写入藏品库。")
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

    private fun optStr(obj: JSONObject, key: String): String? =
        obj.optString(key).trim().takeIf { obj.has(key) && !obj.isNull(key) && it.isNotBlank() }

    private fun parsePatch(kind: WorkKind, obj: JSONObject): WorkPatch {
        val hasScore = obj.has("personal_score")
        val scoreIsNull = hasScore && obj.isNull("personal_score")
        val scoreVal = if (hasScore && !scoreIsNull) obj.optDouble("personal_score") else null
        val rawStatus = optStr(obj, "status")?.let { normalizeWorkStatusForKind(kind, it) }
        return WorkPatch(
            title = optStr(obj, "title"),
            originalTitle = optStr(obj, "original_title"),
            status = rawStatus,
            watchedEpisodes = if (obj.has("watched_episodes") && !obj.isNull("watched_episodes")) obj.optInt("watched_episodes") else null,
            totalEpisodes = if (obj.has("total_episodes") && !obj.isNull("total_episodes")) obj.optInt("total_episodes") else null,
            bookReadVolumes = if (obj.has("book_read_volumes") && !obj.isNull("book_read_volumes")) obj.optInt("book_read_volumes") else null,
            bookReadChapters = if (obj.has("book_read_chapters") && !obj.isNull("book_read_chapters")) obj.optInt("book_read_chapters") else null,
            playMinutes = if (obj.has("play_minutes") && !obj.isNull("play_minutes")) obj.optLong("play_minutes") else null,
            listenedSeconds = if (obj.has("listened_seconds") && !obj.isNull("listened_seconds")) obj.optLong("listened_seconds") else null,
            durationSeconds = if (obj.has("duration_seconds") && !obj.isNull("duration_seconds")) obj.optLong("duration_seconds") else null,
            personalScore = scoreVal,
            clearPersonalScore = scoreIsNull || (scoreVal != null && scoreVal <= 0.0),
            review = obj.optString("review").takeIf { obj.has("review") && !obj.isNull("review") },
            memo = obj.optString("memo").takeIf { obj.has("memo") && !obj.isNull("memo") },
            airDate = obj.optString("air_date").takeIf { obj.has("air_date") && !obj.isNull("air_date") }
                ?: obj.optString("release_date").takeIf { obj.has("release_date") && !obj.isNull("release_date") },
            coverUrl = optStr(obj, "cover_url"),
            studio = optStr(obj, "studio") ?: optStr(obj, "developer") ?: optStr(obj, "circle"),
            publisher = optStr(obj, "publisher"),
            platforms = optStr(obj, "platforms"),
            selectedPlatform = optStr(obj, "selected_platform"),
            genre = optStr(obj, "genre"),
            synopsis = obj.optString("synopsis").takeIf { obj.has("synopsis") && !obj.isNull("synopsis") },
            mediaFormat = optStr(obj, "media_format"),
            voiceActors = optStr(obj, "voice_actors"),
            category = optStr(obj, "category"),
            workCode = optStr(obj, "work_code"),
            sourceUrl = optStr(obj, "source_url"),
            startedOn = optStr(obj, "started_on"),
            finishedOn = optStr(obj, "finished_on"),
            externalSource = normalizeProposalExternalSource(optStr(obj, "external_source")),
            externalId = optStr(obj, "external_id"),
        )
    }

    private companion object {
        const val MAX_OPERATIONS_PER_BATCH = 200
        const val MAX_SNAPSHOT_BATCH_LIMIT = 500
    }
}

internal class ProposeAddWorksTool : AgentTool {
    override val name = "propose_add_works"
    override val statusHint = "正在生成新增入库预览方案…"
    override val description = "生成待用户确认的新增作品入库提案（单批最多 50 部，支持动画、书籍、游戏、音声全部载体）。若已通过检索/发现页获取 coverUrl、externalSource、externalId，请一并传入。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "string"))
                .put(
                    "works",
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
                                        .put("title", JSONObject().put("type", "string"))
                                        .put("original_title", JSONObject().put("type", "string"))
                                        .put("status", JSONObject().put("type", "string"))
                                        .put("total_episodes", JSONObject().put("type", "integer"))
                                        .put("book_read_volumes", JSONObject().put("type", "integer"))
                                        .put("book_read_chapters", JSONObject().put("type", "integer"))
                                        .put("play_minutes", JSONObject().put("type", "integer"))
                                        .put("listened_seconds", JSONObject().put("type", "integer"))
                                        .put("duration_seconds", JSONObject().put("type", "integer"))
                                        .put("personal_score", JSONObject().put("type", "number"))
                                        .put("review", JSONObject().put("type", "string"))
                                        .put("air_date", JSONObject().put("type", "string"))
                                        .put("release_date", JSONObject().put("type", "string"))
                                        .put("studio", JSONObject().put("type", "string"))
                                        .put("developer", JSONObject().put("type", "string"))
                                        .put("circle", JSONObject().put("type", "string"))
                                        .put("publisher", JSONObject().put("type", "string"))
                                        .put("platforms", JSONObject().put("type", "string"))
                                        .put("genre", JSONObject().put("type", "string"))
                                        .put("media_format", JSONObject().put("type", "string"))
                                        .put("voice_actors", JSONObject().put("type", "string"))
                                        .put("category", JSONObject().put("type", "string"))
                                        .put("work_code", JSONObject().put("type", "string"))
                                        .put("source_url", JSONObject().put("type", "string"))
                                        .put("synopsis", JSONObject().put("type", "string"))
                                        .put("cover_url", JSONObject().put("type", "string").put("description", "作品封面链接（推荐直接透传检索结果中的 coverUrl）"))
                                        .put("external_source", JSONObject().put("type", "string").put("description", "外部来源标识（如 bangumi / vndb / dlsite / anilist）"))
                                        .put("external_id", JSONObject().put("type", "string").put("description", "外部条目编号"))
                                        .put("tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))),
                                )
                                .put("required", JSONArray(listOf("kind", "title"))),
                        ),
                ),
        )
        .put("required", JSONArray().put("works"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        if (!ctx.canCreateMoreProposals()) return maxProposalsPerTurnError()
        val arr = args.optJSONArray("works")
            ?: return ToolExecutionResult.validationError("请提供 works 数组")
        if (arr.length() == 0) {
            return ToolExecutionResult.validationError("works 不能为空")
        }
        if (arr.length() > MAX_ADD_PER_BATCH) {
            return batchLimitExceededError(name, arr.length(), MAX_ADD_PER_BATCH, supportsSnapshotPaging = false)
        }
        val items = mutableListOf<ProposalItem>()
        val allowOnlineEnrich = arr.length() <= 10
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val kind = WorkKind.fromWire(obj.optString("kind"))
                ?: return ToolExecutionResult.validationError("第 ${i + 1} 项缺少有效载体 kind")
            val wTitle = obj.optString("title").trim()
            if (wTitle.isEmpty()) return ToolExecutionResult.validationError("第 ${i + 1} 项缺少作品名称")
            val tagsArr = obj.optJSONArray("tags")
            var tags = if (tagsArr != null) {
                (0 until tagsArr.length()).mapNotNull { tagsArr.optString(it).trim().takeIf(String::isNotEmpty) }
            } else {
                emptyList()
            }
            val rawStatus = obj.optString("status").trim()
            val status = if (rawStatus.isNotEmpty()) {
                normalizeWorkStatusForKind(kind, rawStatus)
            } else {
                when (kind) {
                    WorkKind.GAME -> "想玩"
                    WorkKind.AUDIO -> "想听"
                    else -> "想看"
                }
            }

            var originalTitle = obj.optString("original_title").trim().takeIf(String::isNotEmpty)
            var totalEpisodes = if (obj.has("total_episodes") && !obj.isNull("total_episodes")) obj.optInt("total_episodes") else null
            val bookReadVolumes = if (obj.has("book_read_volumes") && !obj.isNull("book_read_volumes")) obj.optInt("book_read_volumes") else null
            val bookReadChapters = if (obj.has("book_read_chapters") && !obj.isNull("book_read_chapters")) obj.optInt("book_read_chapters") else null
            val playMinutes = if (obj.has("play_minutes") && !obj.isNull("play_minutes")) obj.optLong("play_minutes") else null
            val listenedSeconds = if (obj.has("listened_seconds") && !obj.isNull("listened_seconds")) obj.optLong("listened_seconds") else null
            val durationSeconds = if (obj.has("duration_seconds") && !obj.isNull("duration_seconds")) obj.optLong("duration_seconds") else null
            val personalScore = if (obj.has("personal_score") && !obj.isNull("personal_score")) obj.optDouble("personal_score") else null
            val review = obj.optString("review").trim().takeIf(String::isNotEmpty)
            var airDate = obj.optString("air_date").trim().takeIf(String::isNotEmpty)
                ?: obj.optString("release_date").trim().takeIf(String::isNotEmpty)
            var studio = obj.optString("studio").trim().takeIf(String::isNotEmpty)
                ?: obj.optString("developer").trim().takeIf(String::isNotEmpty)
                ?: obj.optString("circle").trim().takeIf(String::isNotEmpty)
            var publisher = obj.optString("publisher").trim().takeIf(String::isNotEmpty)
            var platforms = obj.optString("platforms").trim().takeIf(String::isNotEmpty)
            var genre = obj.optString("genre").trim().takeIf(String::isNotEmpty)
            val mediaFormat = obj.optString("media_format").trim().takeIf(String::isNotEmpty)
            var voiceActors = obj.optString("voice_actors").trim().takeIf(String::isNotEmpty)
            var category = obj.optString("category").trim().takeIf(String::isNotEmpty)
            var workCode = obj.optString("work_code").trim().takeIf(String::isNotEmpty)
            var sourceUrl = obj.optString("source_url").trim().takeIf(String::isNotEmpty)
            var synopsis = obj.optString("synopsis").trim().takeIf(String::isNotEmpty)
            var coverUrl = obj.optString("cover_url").trim().takeIf(String::isNotEmpty)
            var externalSource = normalizeProposalExternalSource(obj.optString("external_source").takeIf(String::isNotBlank))
            var externalId = obj.optString("external_id").trim().takeIf(String::isNotEmpty)

            if (allowOnlineEnrich && coverUrl == null) {
                when (kind) {
                    WorkKind.ANIME, WorkKind.BOOK -> {
                        val matched = enrichFromRemoteCatalog(
                            ctx = ctx,
                            kind = kind,
                            title = wTitle,
                            originalTitle = originalTitle,
                            externalSource = externalSource,
                            externalId = externalId,
                        )
                        if (matched != null) {
                            val matchedCover = matched.coverUrl?.takeIf(String::isNotBlank)
                                ?: matched.coverUrls.values.firstOrNull(String::isNotBlank)
                            if (!matchedCover.isNullOrBlank()) coverUrl = matchedCover
                            if (externalSource == null && externalId == null) {
                                externalSource = matched.importSource
                                externalId = matched.importId
                            }
                            if (originalTitle == null) originalTitle = matched.originalTitle?.takeIf(String::isNotBlank)
                            if (totalEpisodes == null) totalEpisodes = matched.episodes
                            if (airDate == null) airDate = matched.airDate?.takeIf(String::isNotBlank)
                            if (studio == null) studio = matched.studio?.takeIf(String::isNotBlank)
                            if (synopsis == null) synopsis = matched.summary?.takeIf(String::isNotBlank)
                            if (tags.isEmpty() && matched.tags.isNotEmpty()) tags = matched.tags.take(6)
                        }
                    }
                    WorkKind.GAME -> {
                        val matched = withTimeoutOrNull(3_000L) {
                            runCatching { GameCatalogService().search(wTitle, 0).items.firstOrNull() }.getOrNull()
                        }
                        if (matched != null) {
                            if (matched.coverUrl.isNotBlank()) coverUrl = matched.coverUrl
                            if (originalTitle == null) originalTitle = matched.originalTitle.takeIf(String::isNotBlank)
                            if (airDate == null) airDate = matched.releaseDate.takeIf(String::isNotBlank)
                            if (studio == null) studio = matched.developer.takeIf(String::isNotBlank)
                            if (publisher == null) publisher = matched.publisher.takeIf(String::isNotBlank)
                            if (platforms == null) platforms = matched.platforms.takeIf(String::isNotBlank)
                            if (genre == null) genre = matched.genre.takeIf(String::isNotBlank)
                            if (synopsis == null) synopsis = matched.synopsis.takeIf(String::isNotBlank)
                            if (externalSource == null && externalId == null) {
                                if (!matched.vndbId.isNullOrBlank()) {
                                    externalSource = "vndb"
                                    externalId = matched.vndbId
                                } else if (matched.bangumiId != null) {
                                    externalSource = "bangumi"
                                    externalId = matched.bangumiId.toString()
                                }
                            }
                        }
                    }
                    WorkKind.AUDIO -> {
                        val code = audioLookupCode(workCode ?: externalId ?: wTitle)
                        if (code != null) {
                            val meta = withTimeoutOrNull(3_000L) {
                                runCatching { MediaCatalogService().audio(code) }.getOrNull()
                            }
                            if (meta != null) {
                                if (meta.coverUrl.isNotBlank()) coverUrl = meta.coverUrl
                                if (originalTitle == null) originalTitle = meta.originalTitle.takeIf(String::isNotBlank)
                                if (studio == null) studio = meta.circle.takeIf(String::isNotBlank)
                                if (voiceActors == null) voiceActors = meta.voiceActors.takeIf(String::isNotBlank)
                                if (category == null) category = meta.category.takeIf(String::isNotBlank)
                                if (airDate == null) airDate = meta.releaseDate.takeIf(String::isNotBlank)
                                if (workCode == null) workCode = meta.workCode.takeIf(String::isNotBlank)
                                if (sourceUrl == null) sourceUrl = meta.sourceUrl.takeIf(String::isNotBlank)
                                if (tags.isEmpty() && meta.tags.isNotBlank()) {
                                    tags = meta.tags.split(',', '，').map(String::trim).filter(String::isNotEmpty).take(6)
                                }
                            }
                        }
                    }
                }
            }

            items += ProposalItem(
                index = i,
                displayTitle = "${kind.displayLabel} · $wTitle",
                diffSummary = "新增入库（初始状态：$status）",
                action = ProposalAction.AddWork(
                    kind = kind,
                    title = wTitle,
                    originalTitle = originalTitle,
                    status = status,
                    totalEpisodes = totalEpisodes,
                    airDate = airDate,
                    studio = studio,
                    synopsis = synopsis,
                    coverUrl = coverUrl,
                    externalSource = externalSource,
                    externalId = externalId,
                    tags = tags,
                    mediaFormat = mediaFormat,
                    bookReadVolumes = bookReadVolumes,
                    bookReadChapters = bookReadChapters,
                    playMinutes = playMinutes,
                    listenedSeconds = listenedSeconds,
                    durationSeconds = durationSeconds,
                    personalScore = personalScore,
                    review = review,
                    voiceActors = voiceActors,
                    category = category,
                    platforms = platforms,
                    publisher = publisher,
                    genre = genre,
                    workCode = workCode,
                    sourceUrl = sourceUrl,
                ),
            )
        }
        val title = args.optString("title").trim().ifEmpty { "新增入库 ${items.size} 部作品" }
        val proposalId = saveAgentProposal(ctx, ProposalCategory.ADD_WORKS, title, items)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("proposalId", proposalId)
                .put("status", ProposalStatus.PENDING.wireValue)
                .put("itemCount", items.size),
        )
    }

    private companion object {
        const val MAX_ADD_PER_BATCH = 50
    }

    private suspend fun enrichFromRemoteCatalog(
        ctx: ToolExecutionContext,
        kind: WorkKind,
        title: String,
        originalTitle: String?,
        externalSource: String?,
        externalId: String?,
    ): RemoteAnime? = withTimeoutOrNull(4_000L) {
        runCatching {
            val result = ctx.discoveryRepository.search(
                query = title,
                source = DiscoverySourceFilter.ALL,
                subjectType = kind.wireKey,
                filters = DiscoveryFilters(),
                page = 1,
                feedMode = DiscoveryFeedMode.FEATURED,
            )
            val candidates = result.items
            if (candidates.isEmpty()) return@runCatching null
            if (!externalSource.isNullOrBlank() && !externalId.isNullOrBlank()) {
                candidates.firstOrNull {
                    it.importSource.equals(externalSource, ignoreCase = true) && it.importId == externalId
                }?.let { return@runCatching it }
            }
            val normTitle = title.replace(Regex("\\s+"), "").lowercase()
            val normOrig = originalTitle?.replace(Regex("\\s+"), "")?.lowercase()
            candidates.firstOrNull { cand ->
                val cTitle = cand.title.replace(Regex("\\s+"), "").lowercase()
                val cOrig = cand.originalTitle?.replace(Regex("\\s+"), "")?.lowercase()
                cTitle == normTitle ||
                    (cOrig != null && (cOrig == normTitle || (normOrig != null && cOrig == normOrig)))
            } ?: candidates.singleOrNull()?.takeIf { cand ->
                val cTitle = cand.title.replace(Regex("\\s+"), "").lowercase()
                cTitle.contains(normTitle) || normTitle.contains(cTitle)
            }
        }.getOrNull()
    }
}
