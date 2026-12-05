package com.animeow.app.data.agent.tools

import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.llm.WebSourceCitation
import com.animeow.app.data.agent.model.ProposalCategory
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.preferences.TrackerPreferences
import com.animeow.app.data.remote.DiscoveryRepository
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class ToolExecutionContext(
    val sessionId: Long,
    val runId: String = "",
    val spoilerShieldEnabled: Boolean,
    val mainDatabase: AniMeowDatabase,
    val libraryRepository: LibraryRepository,
    val characterRepository: CharacterRepository,
    val discoveryRepository: DiscoveryRepository,
    val agentDao: AgentDao,
    val appearancePreferences: AppearancePreferences? = null,
    val trackerPreferences: TrackerPreferences? = null,
    val quickProgressDirectWrite: Boolean = false,
    val isRegenerate: Boolean = false,
    val sourceUserMessageId: Long? = null,
    val requestedNewPersonaMode: PersonaMode? = null,
    val endpoint: String = "",
    val apiKey: String = "",
    val activePersonaId: String? = null,
    val isolateMemoryByPersona: Boolean = false,
    val fullReadPersonaIds: MutableSet<String> = mutableSetOf(),
    val readBudgetMillis: Long = Long.MAX_VALUE,
    val canCreateMoreProposals: () -> Boolean = { true },
    val onProposalCreated: (String) -> Unit = {},
    val onUiActionCreated: (String) -> Unit = {},
    val onWebCitation: (WebSourceCitation) -> Unit = {},
)

internal suspend fun saveAgentProposal(
    ctx: ToolExecutionContext,
    category: ProposalCategory,
    title: String,
    items: List<ProposalItem>,
): String {
    check(ctx.canCreateMoreProposals()) { "本轮已达到单轮最多 10 份待确认方案上限，请先让用户确认当前方案后再继续。" }
    val proposalId = "prop_" + UUID.randomUUID().toString().replace("-", "").take(12)
    val now = Instant.now().toString()
    ctx.agentDao.upsertProposal(
        AgentProposalEntity(
            id = proposalId,
            sessionId = ctx.sessionId,
            runId = ctx.runId,
            category = category.wireValue,
            title = title,
            summary = "共 ${items.size} 项待确认变更",
            status = ProposalStatus.PENDING.wireValue,
            itemsJson = ProposalItem.listToJsonString(items),
            createdAt = now,
            updatedAt = now,
        ),
    )
    ctx.onProposalCreated(proposalId)
    return proposalId
}

internal fun maxProposalsPerTurnError(): ToolExecutionResult = ToolExecutionResult.validationError(
    "本轮已达到单轮最多 10 份待确认方案上限，请先汇总已有方案并请用户确认执行后再继续后续批次。",
    code = "MAX_PROPOSALS_PER_TURN_REACHED",
)

internal fun batchLimitExceededError(
    toolName: String,
    receivedCount: Int,
    maxPerBatch: Int,
    supportsSnapshotPaging: Boolean = false,
): ToolExecutionResult {
    val totalBatches = ((receivedCount + maxPerBatch - 1) / maxPerBatch).coerceAtLeast(1)
    val ranges = (0 until minOf(totalBatches, 4)).map { b ->
        val start = b * maxPerBatch
        val end = minOf(receivedCount, start + maxPerBatch) - 1
        "$start..$end"
    }
    val fallbackHint = if (supportsSnapshotPaging) {
        "建议改用 query_library(complete=true) 获取 snapshot_id，再配合 batch_offset / batch_limit（每批最多 $maxPerBatch 项）分 $totalBatches 批调用 $toolName；或将输入列表按建议区间拆分为多批调用。"
    } else {
        "请将输入列表拆分为每批不超过 $maxPerBatch 项的多批调用（预计共 $totalBatches 批，如 ${ranges.joinToString("、")}）；若超过 10 批可先出前几批待用户确认后继续。"
    }
    return ToolExecutionResult(
        success = false,
        payload = JSONObject()
            .put("error", "$toolName 单批最多支持 $maxPerBatch 项（当前传入 $receivedCount 项）")
            .put("code", "BATCH_LIMIT_EXCEEDED")
            .put("maxPerBatch", maxPerBatch)
            .put("receivedCount", receivedCount)
            .put("totalBatches", totalBatches)
            .put("suggestedRanges", JSONArray(ranges))
            .put("fallbackHint", fallbackHint),
        errorCode = "BATCH_LIMIT_EXCEEDED",
        countTowardCircuitBreaker = false,
    )
}

internal fun buildBatchMetaJson(
    batchOffset: Int,
    batchCount: Int,
    totalCount: Int,
    batchLimit: Int,
): JSONObject {
    val processedEnd = (batchOffset + batchCount).coerceAtMost(totalCount)
    val totalBatches = ((totalCount + batchLimit - 1) / batchLimit).coerceAtLeast(1)
    val batchIndex = (batchOffset / batchLimit) + 1
    val hasMore = processedEnd < totalCount
    return JSONObject()
        .put("batchIndex", batchIndex)
        .put("totalBatches", totalBatches)
        .put("processedStart", batchOffset)
        .put("processedEnd", processedEnd)
        .put("totalItems", totalCount)
        .put("hasMoreBatches", hasMore)
        .put("nextBatchOffset", if (hasMore) processedEnd else JSONObject.NULL)
        .put("remainingCount", (totalCount - processedEnd).coerceAtLeast(0))
}

internal data class ToolExecutionResult(
    val success: Boolean,
    val payload: JSONObject,
    val errorCode: String? = null,
    val countTowardCircuitBreaker: Boolean = !success,
) {
    fun toWireString(): String = payload.toString()

    companion object {
        fun ok(payload: JSONObject): ToolExecutionResult = ToolExecutionResult(
            success = true,
            payload = payload,
            errorCode = null,
            countTowardCircuitBreaker = false,
        )

        fun validationError(message: String, code: String = "VALIDATION_ERROR"): ToolExecutionResult =
            ToolExecutionResult(
                success = false,
                payload = JSONObject().put("error", message).put("code", code),
                errorCode = code,
                countTowardCircuitBreaker = false,
            )

        fun executionFailure(message: String, code: String = "EXECUTION_ERROR"): ToolExecutionResult =
            ToolExecutionResult(
                success = false,
                payload = JSONObject().put("error", message).put("code", code),
                errorCode = code,
                countTowardCircuitBreaker = true,
            )
    }
}

internal interface AgentTool {
    val name: String
    val statusHint: String
    val description: String
    val parametersSchema: JSONObject
    val isParallelSafeReadOnly: Boolean get() = false

    suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult

    fun toOpenAiToolJson(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject()
                .put("name", name)
                .put("description", description)
                .put("parameters", parametersSchema),
        )
}

internal class AgentToolRegistry(
    tools: List<AgentTool>,
) {
    // Sort deterministically by tool name so Strict Prefix-Cache never invalidates due to registration order.
    private val sortedTools: List<AgentTool> = tools.sortedBy { it.name }
    private val byName = sortedTools.associateBy { it.name }

    /** Fixed deterministic order so Strict Prefix-Cache is preserved across every step. */
    fun toOpenAiToolsJson(): JSONArray = JSONArray().apply {
        sortedTools.forEach { put(it.toOpenAiToolJson()) }
    }

    fun find(name: String): AgentTool? = byName[name]

    fun statusHintFor(name: String): String =
        byName[name]?.statusHint ?: "正在处理中…"

    companion object {
        fun createPhase1ReadOnly(): AgentToolRegistry = AgentToolRegistry(
            listOf(
                GetLibraryOverviewTool(),
                QueryLibraryTool(),
                GetWorkDetailTool(),
                ListTaxonomyTool(),
                ReadToolArtifactTool(),
                SearchRemoteCatalogTool(),
                GetDiscoveryFeedTool(),
                GetBroadcastCalendarTool(),
            ),
        )

        fun createPhase2(): AgentToolRegistry = AgentToolRegistry(
            listOf(
                GetLibraryOverviewTool(),
                QueryLibraryTool(),
                ReadLibraryPageTool(),
                GetWorkDetailTool(),
                ListTaxonomyTool(),
                RunLibraryDiagnosticsTool(),
                FindExternalIdUsageTool(),
                GetRuntimeStatsTool(),
                GetProposalStatusTool(),
                ReadToolArtifactTool(),
                SearchRemoteCatalogTool(),
                GetDiscoveryFeedTool(),
                GetBroadcastCalendarTool(),
                ProposeUpdateWorksTool(),
                ProposeAddWorksTool(),
                ProposeManageTagsTool(),
                ProposeSeriesChangesTool(),
                CancelProposalTool(),
            ),
        )

        fun createPhase3(): AgentToolRegistry = createPhase4(
            personaMode = PersonaMode.ASSISTANT,
            allowLibraryRead = true,
            enableDeepSeekWebTools = false,
        )

        fun createPhase4(
            personaMode: PersonaMode = PersonaMode.ASSISTANT,
            allowLibraryRead: Boolean = true,
            enableDeepSeekWebTools: Boolean = false,
        ): AgentToolRegistry {
            if (personaMode == PersonaMode.PURE_ROLEPLAY) {
                if (!allowLibraryRead) {
                    return AgentToolRegistry(listOf(ManageMemoryTool()))
                }
                return AgentToolRegistry(
                    listOf(
                        GetLibraryOverviewTool(),
                        QueryLibraryTool(),
                        GetWorkDetailTool(),
                        ListTaxonomyTool(),
                        ManageMemoryTool(),
                    ),
                )
            }
            val list = mutableListOf<AgentTool>(
                GetLibraryOverviewTool(),
                QueryLibraryTool(),
                ReadLibraryPageTool(),
                GetWorkDetailTool(),
                ListTaxonomyTool(),
                RunLibraryDiagnosticsTool(),
                FindExternalIdUsageTool(),
                GetRuntimeStatsTool(),
                GetProposalStatusTool(),
                ReadToolArtifactTool(),
                QueryAppKnowledgeTool(),
                SearchRemoteCatalogTool(),
                SearchCharacterAvatarsTool(),
                GetDiscoveryFeedTool(),
                GetBroadcastCalendarTool(),
                ProposeUpdateWorksTool(),
                ProposeAddWorksTool(),
                ProposeManageTagsTool(),
                ProposeSeriesChangesTool(),
                ProposeCharacterMutationsTool(),
                ProposeMergeDuplicatesTool(),
                QuickRecordProgressTool(),
                CancelProposalTool(),
                NavigateUiTool(),
                ApplyLibraryFilterTool(),
                UpdateAppSettingsTool(),
                LoadSkillTool(),
                ManageMemoryTool(),
                ManageAssistantConfigTool(),
            )
            if (enableDeepSeekWebTools) {
                list += DeepSeekWebSearchTool()
                list += DeepSeekWebFetchTool()
            }
            return AgentToolRegistry(list)
        }
    }
}
