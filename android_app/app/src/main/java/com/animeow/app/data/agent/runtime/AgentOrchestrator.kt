package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentArtifactEntity
import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentRunLogEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.LlmSseClient
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.llm.NativeWebSearchMode
import com.animeow.app.data.agent.llm.WebSourceCitation
import com.animeow.app.data.agent.llm.endpointHostOnly
import com.animeow.app.data.agent.llm.redactSensitiveText
import com.animeow.app.data.agent.llm.resolveNativeWebSearchMode
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.AgentWorkContext
import com.animeow.app.data.agent.model.MessageVariant
import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import com.animeow.app.data.agent.tools.AgentTool
import com.animeow.app.data.agent.tools.AgentToolRegistry
import com.animeow.app.data.agent.tools.ToolExecutionContext
import com.animeow.app.data.agent.tools.ToolExecutionResult
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class LlmTurnRequest(
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val messages: JSONArray,
    val tools: JSONArray,
    val temperature: Float,
    val webSearchMode: NativeWebSearchMode = NativeWebSearchMode.NONE,
)

internal fun interface LlmTurnExecutor {
    suspend fun execute(
        request: LlmTurnRequest,
        onDelta: (contentDelta: String, reasoningDelta: String) -> Unit,
    ): LlmStreamOutcome
}

internal data class OrchestratorProgress(
    val streamingContent: String = "",
    val streamingReasoning: String = "",
    val statusText: String = "正在思考中…",
    val stepIndex: Int = 0,
)

internal data class OrchestratorRunResult(
    val runId: String,
    val status: AgentRunStatus,
    val finalContent: String,
    val errorMessage: String? = null,
)

internal class AgentOrchestrator(
    private val agentDao: AgentDao,
    private val toolRegistry: AgentToolRegistry? = null,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val turnExecutor: LlmTurnExecutor = defaultLlmTurnExecutor(LlmSseClient()),
) {
    suspend fun runTurn(
        sessionId: Long,
        userText: String,
        settings: AgentSettings,
        apiKey: String,
        spoilerShieldEnabled: Boolean,
        attachedWork: AgentWorkContext?,
        toolContext: ToolExecutionContext,
        persistUserMessage: Boolean = true,
        recentProposalsSummary: String? = null,
        isRegenerate: Boolean = false,
        sourceUserMessageId: Long? = null,
        regenerateTargetMessageId: Long? = null,
        overrideProfile: AgentModelProfile? = null,
        onCompletedUiActions: (List<String>) -> Unit = {},
        onProgress: (OrchestratorProgress) -> Unit = {},
    ): OrchestratorRunResult {
        val runId = "run_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val startedAt = Instant.now()
        val profile = overrideProfile ?: settings.activeProfile
        val initialSession = agentDao.getSession(sessionId)
        val resolvedPersona = AgentPersonaResolver.resolve(initialSession, settings, agentDao)
        val customSkills = agentDao.listSkills()
        val pinnedMemories = agentDao.listMemories().filter { mem ->
            mem.tier == "pinned" && (
                if (resolvedPersona.mode == PersonaMode.PURE_ROLEPLAY && resolvedPersona.isCustomCard) {
                    mem.personaId == resolvedPersona.id
                } else {
                    mem.personaId == null
                }
            )
        }

        val slashSkill = if (persistUserMessage) {
            AgentSkillCatalog.resolveSlashCommand(userText, customSkills)
        } else {
            null
        }
        val effectiveUserText = slashSkill?.remainingInput ?: userText.trim()

        val webMode = if (resolvedPersona.mode != PersonaMode.PURE_ROLEPLAY && initialSession?.webSearchEnabled == true) {
            resolveNativeWebSearchMode(profile.providerId, profile.endpoint)
        } else {
            NativeWebSearchMode.NONE
        }
        val activeRegistry = toolRegistry ?: AgentToolRegistry.createPhase4(
            personaMode = resolvedPersona.mode,
            allowLibraryRead = resolvedPersona.allowLibraryRead,
            enableDeepSeekWebTools = webMode == NativeWebSearchMode.DEEPSEEK_TOOLS,
        )

        val createdProposalIds = mutableListOf<String>()
        val createdUiActionIds = mutableListOf<String>()
        val collectedCitations = linkedMapOf<String, WebSourceCitation>()
        val boundToolContext = toolContext.copy(
            runId = runId,
            quickProgressDirectWrite = settings.quickProgressDirectWrite,
            isRegenerate = isRegenerate,
            sourceUserMessageId = sourceUserMessageId,
            requestedNewPersonaMode = PersonaMode.explicitCreationMode(effectiveUserText),
            endpoint = profile.endpoint,
            apiKey = apiKey,
            activePersonaId = resolvedPersona.id,
            isolateMemoryByPersona = resolvedPersona.mode == PersonaMode.PURE_ROLEPLAY && resolvedPersona.isCustomCard,
            canCreateMoreProposals = { createdProposalIds.size < MAX_PROPOSALS_PER_TURN },
            onProposalCreated = { pid ->
                if (pid !in createdProposalIds && createdProposalIds.size < MAX_PROPOSALS_PER_TURN) {
                    createdProposalIds += pid
                }
            },
            onUiActionCreated = { aid ->
                if (aid !in createdUiActionIds && createdUiActionIds.size < 6) {
                    createdUiActionIds += aid
                }
            },
            onWebCitation = { citation ->
                if (citation.url.isNotBlank() && collectedCitations.size < 16) {
                    collectedCitations.putIfAbsent(citation.url, citation)
                }
            },
        )

        if (persistUserMessage) {
            val todayStr = LocalDate.now().toString()
            val prevRuntime = agentDao.getMessages(sessionId)
                .lastOrNull { it.role == AgentMessageRole.USER.wireValue }
                ?.runtimeContext
            val previousDate = prevRuntime?.let {
                Regex("当前日期：(\\d{4}-\\d{2}-\\d{2})").find(it)?.groupValues?.getOrNull(1)
            }
            val runtimeCtx = PromptAssembler.buildRuntimeContext(
                currentDate = todayStr,
                attachedWork = attachedWork,
                spoilerShieldEnabled = spoilerShieldEnabled,
                recentProposalsSummary = if (resolvedPersona.mode == PersonaMode.PURE_ROLEPLAY) null else recentProposalsSummary,
                quickProgressDirectWrite = settings.quickProgressDirectWrite,
                personaMode = resolvedPersona.mode,
                previousDate = previousDate,
                slashSkillPrompt = slashSkill?.promptBody,
            )
            agentDao.insertMessage(
                AgentMessageEntity(
                    sessionId = sessionId,
                    role = AgentMessageRole.USER.wireValue,
                    content = userText.trim(),
                    runtimeContext = runtimeCtx.takeIf(String::isNotBlank),
                    runId = runId,
                    createdAt = startedAt.toString(),
                ),
            )
        }

        val session = agentDao.getSession(sessionId)
        if (session != null) {
            val nextTitle = if (session.title == "新对话" && !session.titleCustomized && effectiveUserText.isNotBlank()) {
                effectiveUserText.replace('\n', ' ').take(22)
            } else {
                session.title
            }
            agentDao.updateSession(
                session.copy(
                    title = nextTitle,
                    lastProviderId = profile.providerId,
                    lastModel = profile.model,
                    updatedAt = startedAt.toString(),
                ),
            )
        }

        val stepsTrace = JSONArray()
        var totalUsage = TokenUsage()
        var toolCallCount = 0
        var toolFailureCount = 0
        var consecutiveToolFailures = 0
        val seenCallSigs = mutableSetOf<String>()
        var currentContent = ""
        var currentReasoning = ""
        var stepsExecuted = 0
        var guardReason: String? = null
        var runStatus = AgentRunStatus.RUNNING

        suspend fun flushRunLog(
            status: AgentRunStatus,
            errorCategory: String? = null,
            errorSummary: String? = null,
        ) {
            val finishedAt = Instant.now()
            val durationMs = (finishedAt.toEpochMilli() - startedAt.toEpochMilli()).coerceAtLeast(0L)
            agentDao.upsertRunLog(
                AgentRunLogEntity(
                    runId = runId,
                    sessionId = sessionId,
                    providerId = profile.providerId,
                    providerName = profile.providerName,
                    endpointHost = endpointHostOnly(profile.endpoint),
                    model = profile.model,
                    status = status.wireValue,
                    errorCategory = errorCategory,
                    errorSummary = errorSummary,
                    stepsCount = stepsExecuted,
                    toolCallCount = toolCallCount,
                    toolFailureCount = toolFailureCount,
                    promptTokens = totalUsage.promptTokens,
                    cachedPromptTokens = totalUsage.cachedPromptTokens,
                    completionTokens = totalUsage.completionTokens,
                    usageEstimated = totalUsage.isEstimated,
                    guardReason = guardReason,
                    durationMs = durationMs,
                    stepsJson = stepsTrace.toString(),
                    startedAt = startedAt.toString(),
                    finishedAt = finishedAt.toString(),
                ),
            )
        }

        flushRunLog(AgentRunStatus.RUNNING)

        val systemPrompt = PromptAssembler.buildStaticSystemPrompt(
            resolvedPersona = resolvedPersona,
            pinnedMemories = pinnedMemories,
            customSkills = customSkills,
        )
        val toolsJson = activeRegistry.toOpenAiToolsJson()
        val effectiveTemp = com.animeow.app.data.analysis.fixedCustomModelTemperature(profile.endpoint, profile.model)
            ?: profile.temperature.coerceIn(0f, 2f)
        // Roleplay & skill rules live in static systemPrompt or per-turn persisted runtimeContext
        // so cross-turn Prefix-Cache never invalidates.
        val ephemeralAnchor: String? = null

        val latestSession = agentDao.getSession(sessionId)
        val archivedHistoryId = latestSession?.summaryThroughMessageId
            ?.let { ConversationCompactor.archiveId(sessionId, it) }
            ?.takeIf { activeRegistry.find("read_tool_artifact") != null && agentDao.hasSessionArtifact(sessionId, it) }
        val rollingSummary = latestSession?.rollingSummary?.let { summary ->
            if (archivedHistoryId == null) summary else
                "$summary\n前情原文已归档。需要核对细节时，用 read_tool_artifact 读取 $archivedHistoryId，可沿 previousArtifactId 回查更早记录。"
        }
        val configuredMaxSteps = settings.maxSteps.coerceIn(2, 20)
        val configuredMaxTurnTokens = settings.maxTurnTokens.coerceIn(20_000, 400_000)
        var softBudgetWarned = false
        val softDeadline = monotonicMillis() + RUN_TIMEOUT_MS - WRAP_UP_RESERVE_MS

        fun timeUntilWrapUp() = softDeadline - monotonicMillis()

        suspend fun executeTool(call: ToolCallRecord, tool: AgentTool): ToolExecutionResult {
            val remaining = timeUntilWrapUp()
            fun timeBudgetReached() = ToolExecutionResult.validationError(
                "本轮查询时间已用完，请汇总已获得的结果并说明哪些资料还没查完。",
                code = "TURN_TIME_BUDGET_REACHED",
            )
            if (remaining <= 0) return timeBudgetReached()
            val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
                ?: return ToolExecutionResult.validationError("工具参数不是合法的 JSON 对象", code = "INVALID_JSON_ARGS")
            return try {
                // Writes must reach their own commit point; only reads can be interrupted for wrap-up.
                if (tool.isParallelSafeReadOnly) {
                    withTimeoutOrNull(remaining) {
                        tool.execute(args, boundToolContext.copy(readBudgetMillis = remaining))
                    } ?: timeBudgetReached()
                } else tool.execute(args, boundToolContext)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ToolExecutionResult.executionFailure(redactSensitiveText(error.message ?: "工具执行失败", listOf(apiKey)))
            }
        }

        try {
            val outcome = withTimeoutOrNull(RUN_TIMEOUT_MS) {
                var trailingNotice: String? = null
                var finalAnswer = ""
                var billableTurnTokens = 0

                for (step in 1..(configuredMaxSteps + 1)) {
                    stepsExecuted = step
                    if (timeUntilWrapUp() <= 0 && guardReason == null) {
                        guardReason = "接近单轮时间上限，已进入收尾总结"
                        trailingNotice = "本轮查询时间即将用完。请汇总已核对的结果，说明哪些资料还没查完，不要再调用工具。"
                    } else if (step > configuredMaxSteps && guardReason == null) {
                        guardReason = "达到单轮最大工具步数（$configuredMaxSteps 步），已进入收尾总结"
                        trailingNotice = "本轮查询步数已用完。请基于目前已查到的资料直接回答，不要再调用工具。"
                    }
                    val isWrapUpStep = guardReason != null

                    val history = agentDao.getMessages(sessionId)
                    val requestMessages = PromptAssembler.assembleRequestMessages(
                        systemPrompt = systemPrompt,
                        history = history,
                        trailingSystemNotice = trailingNotice,
                        rollingSummary = rollingSummary,
                        summaryThroughMessageId = latestSession?.summaryThroughMessageId,
                        lastUserEphemeralAnchor = ephemeralAnchor,
                    )
                    trailingNotice = null

                    val contentBuf = StringBuilder()
                    val reasoningBuf = StringBuilder()
                    onProgress(
                        OrchestratorProgress(
                            streamingContent = "",
                            streamingReasoning = "",
                            statusText = if (isWrapUpStep) "正在整理最终回答…" else "正在思考中…",
                            stepIndex = step,
                        ),
                    )

                    val stepStartMs = System.currentTimeMillis()
                    val request = LlmTurnRequest(
                        endpoint = profile.endpoint,
                        apiKey = apiKey,
                        model = profile.model,
                        messages = requestMessages,
                        tools = toolsJson, // Preserve the cached prefix; wrap-up tool calls are intercepted below.
                        temperature = effectiveTemp,
                        webSearchMode = webMode,
                    )
                    val onDelta: (String, String) -> Unit = { cDelta, rDelta ->
                        if (cDelta.isNotEmpty()) contentBuf.append(cDelta)
                        if (rDelta.isNotEmpty()) reasoningBuf.append(rDelta)
                        currentContent = contentBuf.toString()
                        currentReasoning = reasoningBuf.toString()
                        onProgress(
                            OrchestratorProgress(
                                streamingContent = stripDisallowedEmojis(currentContent),
                                streamingReasoning = currentReasoning,
                                statusText = if (currentContent.isEmpty() && currentReasoning.isNotEmpty()) "正在推理中…" else "正在生成回答…",
                                stepIndex = step,
                            ),
                        )
                    }
                    val llmOutcome = if (isWrapUpStep) {
                        turnExecutor.execute(request, onDelta)
                    } else {
                        withTimeoutOrNull(timeUntilWrapUp()) { turnExecutor.execute(request, onDelta) }
                    }
                    val stepDurationMs = (System.currentTimeMillis() - stepStartMs).coerceAtLeast(0L)
                    if (llmOutcome == null) {
                        stepsTrace.put(JSONObject().put("step", step).put("type", "turn_soft_timeout").put("durationMs", stepDurationMs))
                        guardReason = "接近单轮时间上限，已进入收尾总结"
                        trailingNotice = "本轮查询时间即将用完。请汇总已核对的结果，说明哪些资料还没查完，不要再调用工具。"
                        continue
                    }

                    when (llmOutcome) {
                        is LlmStreamOutcome.Failure -> {
                            stepsTrace.put(
                                JSONObject()
                                    .put("step", step)
                                    .put("type", "llm_error")
                                    .put("durationMs", stepDurationMs)
                                    .put("errorCategory", llmOutcome.error.category.name)
                                    .put("error", llmOutcome.error.userMessage),
                            )
                            val partial = stripDisallowedEmojis(llmOutcome.partialContent.ifBlank { currentContent })
                            if (partial.isNotBlank()) {
                                agentDao.insertMessage(
                                    AgentMessageEntity(
                                        sessionId = sessionId,
                                        role = AgentMessageRole.ASSISTANT.wireValue,
                                        content = partial.ifBlank { "（本轮已停止，已保留已生成的卡片）" },
                                        reasoningContent = llmOutcome.partialReasoning.ifBlank { currentReasoning }.takeIf(String::isNotBlank),
                                        stopped = true,
                                        runId = runId,
                                        proposalIdsJson = createdProposalIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                                        uiActionIdsJson = createdUiActionIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                                        createdAt = Instant.now().toString(),
                                    ),
                                )
                            }
                            runStatus = AgentRunStatus.FAILED
                            flushRunLog(
                                status = AgentRunStatus.FAILED,
                                errorCategory = llmOutcome.error.category.name,
                                errorSummary = llmOutcome.error.userMessage,
                            )
                            return@withTimeoutOrNull OrchestratorRunResult(
                                runId = runId,
                                status = AgentRunStatus.FAILED,
                                finalContent = partial,
                                errorMessage = llmOutcome.error.userMessage,
                            )
                        }

                        is LlmStreamOutcome.Success -> {
                            val stepUsage = llmOutcome.usage ?: estimateUsage(requestMessages, toolsJson, llmOutcome.content, llmOutcome.toolCalls)
                            totalUsage += stepUsage
                            billableTurnTokens += (stepUsage.promptTokens - stepUsage.cachedPromptTokens).coerceAtLeast(0) +
                                stepUsage.completionTokens
                            llmOutcome.webCitations.forEach { c ->
                                if (c.url.isNotBlank() && collectedCitations.size < 16) {
                                    collectedCitations.putIfAbsent(c.url, c)
                                }
                            }

                            val calls = llmOutcome.toolCalls
                            if (calls.isEmpty()) {
                                var text = llmOutcome.content.trim()
                                if (!isWrapUpStep && PromptAssembler.containsRawToolMarkup(text)) {
                                    // Trigger one clean rewrite without raw tool tags.
                                    trailingNotice = "刚才的回复包含未解析的内部调用标记，请改用自然流畅的纯中文重新回答用户，不要输出任何标签。"
                                    stepsTrace.put(
                                        JSONObject()
                                            .put("step", step)
                                            .put("type", "raw_markup_rewrite")
                                            .put("durationMs", stepDurationMs),
                                    )
                                    continue
                                }
                                if (text.isEmpty() || PromptAssembler.containsRawToolMarkup(text)) {
                                    text = if (isWrapUpStep) "本轮查询已结束，部分资料可能还没核对完。可以缩小范围后继续。"
                                        else "（模型未返回可见文本，请尝试重新提问或切换模型）"
                                }
                                finalAnswer = stripDisallowedEmojis(text)
                                persistCompletedAssistantMessage(
                                    sessionId = sessionId,
                                    runId = runId,
                                    content = finalAnswer,
                                    reasoningContent = llmOutcome.reasoningContent.takeIf(String::isNotBlank),
                                    proposalIds = createdProposalIds,
                                    uiActionIds = createdUiActionIds,
                                    citations = collectedCitations.values.toList(),
                                    regenerateTargetMessageId = regenerateTargetMessageId,
                                )
                                stepsTrace.put(
                                    JSONObject()
                                        .put("step", step)
                                        .put("type", "final_answer")
                                        .put("durationMs", stepDurationMs)
                                        .put("promptTokens", stepUsage.promptTokens)
                                        .put("cachedTokens", stepUsage.cachedPromptTokens)
                                        .put("completionTokens", stepUsage.completionTokens),
                                )
                                runStatus = if (guardReason != null) AgentRunStatus.GUARD_STOPPED else AgentRunStatus.COMPLETED
                                flushRunLog(runStatus)
                                if (runStatus == AgentRunStatus.COMPLETED && createdUiActionIds.isNotEmpty()) {
                                    onCompletedUiActions(createdUiActionIds.toList())
                                }
                                return@withTimeoutOrNull OrchestratorRunResult(
                                    runId = runId,
                                    status = runStatus,
                                    finalContent = finalAnswer,
                                )
                            }

                            if (isWrapUpStep) {
                                // Intercept out-of-bounds tool calls on wrap-up step without executing them.
                                val fallbackText = stripDisallowedEmojis(
                                    llmOutcome.content.trim().takeUnless(PromptAssembler::containsRawToolMarkup).orEmpty()
                                        .ifEmpty { "本轮查询已结束，部分资料可能还没核对完。可以缩小范围后继续。" },
                                )
                                persistCompletedAssistantMessage(
                                    sessionId = sessionId,
                                    runId = runId,
                                    content = fallbackText,
                                    reasoningContent = llmOutcome.reasoningContent.takeIf(String::isNotBlank),
                                    proposalIds = createdProposalIds,
                                    uiActionIds = createdUiActionIds,
                                    citations = collectedCitations.values.toList(),
                                    regenerateTargetMessageId = regenerateTargetMessageId,
                                )
                                stepsTrace.put(
                                    JSONObject()
                                        .put("step", step)
                                        .put("type", "wrapup_tool_intercepted")
                                        .put("interceptedTools", JSONArray(calls.map { it.name }))
                                        .put("durationMs", stepDurationMs),
                                )
                                runStatus = AgentRunStatus.GUARD_STOPPED
                                flushRunLog(AgentRunStatus.GUARD_STOPPED)
                                return@withTimeoutOrNull OrchestratorRunResult(
                                    runId = runId,
                                    status = AgentRunStatus.GUARD_STOPPED,
                                    finalContent = fallbackText,
                                )
                            }

                            // Persist assistant message with toolCalls paired before executing tools.
                            agentDao.insertMessage(
                                AgentMessageEntity(
                                    sessionId = sessionId,
                                    role = AgentMessageRole.ASSISTANT.wireValue,
                                    content = llmOutcome.content,
                                    reasoningContent = llmOutcome.reasoningContent.takeIf(String::isNotBlank),
                                    toolCallsJson = ToolCallRecord.listToStorageString(calls),
                                    runId = runId,
                                    createdAt = Instant.now().toString(),
                                ),
                            )

                            val callEntries = calls.map { call ->
                                val sig = "${call.name}::${canonicalJson(call.argumentsJson)}"
                                val tool = activeRegistry.find(call.name)
                                Triple(call, sig, tool)
                            }
                            val uniqueSigsInBatch = callEntries.map { it.second }.toSet().size == callEntries.size
                            val canParallelRead = callEntries.size > 1 &&
                                uniqueSigsInBatch &&
                                callEntries.all { (_, sig, tool) ->
                                    sig !in seenCallSigs && tool != null && tool.isParallelSafeReadOnly
                                }

                            val executedPairs: List<Pair<ToolCallRecord, Pair<ToolExecutionResult, Long>>> = if (canParallelRead) {
                                onProgress(
                                    OrchestratorProgress(
                                        streamingContent = "",
                                        streamingReasoning = "",
                                        statusText = "正在并行查询 ${callEntries.size} 项资料…",
                                        stepIndex = step,
                                    ),
                                )
                                val semaphore = Semaphore(4)
                                coroutineScope {
                                    callEntries.map { (call, _, tool) ->
                                        async {
                                            semaphore.withPermit {
                                                val tStart = System.currentTimeMillis()
                                                val res = executeTool(call, requireNotNull(tool))
                                                val dur = (System.currentTimeMillis() - tStart).coerceAtLeast(0L)
                                                call to (res to dur)
                                            }
                                        }
                                    }.awaitAll()
                                }
                            } else {
                                callEntries.map { (call, sig, tool) ->
                                    onProgress(
                                        OrchestratorProgress(
                                            streamingContent = "",
                                            streamingReasoning = "",
                                            statusText = activeRegistry.statusHintFor(call.name),
                                            stepIndex = step,
                                        ),
                                    )
                                    val tStart = System.currentTimeMillis()
                                    val res = if (sig in seenCallSigs) {
                                        ToolExecutionResult.validationError(
                                            "本轮已使用相同参数调用过 ${call.name}，请直接复用先前结果，不要重复调用。",
                                            code = "DUPLICATE_CALL",
                                        )
                                    } else if (tool == null) {
                                        ToolExecutionResult.validationError("未找到工具：${call.name}", code = "UNKNOWN_TOOL")
                                    } else {
                                        executeTool(call, tool)
                                    }
                                    val dur = (System.currentTimeMillis() - tStart).coerceAtLeast(0L)
                                    call to (res to dur)
                                }
                            }

                            for ((call, resPair) in executedPairs) {
                                toolCallCount += 1
                                val (execResult, tDurationMs) = resPair
                                val sig = "${call.name}::${canonicalJson(call.argumentsJson)}"

                                if (execResult.success) {
                                    seenCallSigs.add(sig)
                                    consecutiveToolFailures = 0
                                } else if (execResult.countTowardCircuitBreaker) {
                                    toolFailureCount += 1
                                    consecutiveToolFailures += 1
                                }

                                val rawWire = execResult.toWireString()
                                var artifactId: String? = null
                                val persistedWire = if (rawWire.length > ARTIFACT_SPILL_THRESHOLD_CHARS) {
                                    val artId = "art_" + UUID.randomUUID().toString().replace("-", "").take(12)
                                    artifactId = artId
                                    agentDao.insertArtifact(
                                        AgentArtifactEntity(
                                            id = artId,
                                            sessionId = sessionId,
                                            toolName = call.name,
                                            content = rawWire,
                                            totalChars = rawWire.length,
                                            createdAt = Instant.now().toString(),
                                        ),
                                    )
                                    JSONObject()
                                        .put("spilled", true)
                                        .put("artifactId", artId)
                                        .put("totalChars", rawWire.length)
                                        .put("preview", rawWire.take(1800))
                                        .put("hint", "内容较长已自动存档，如需完整细节请调用 read_tool_artifact 分页读取。")
                                        .toString()
                                } else {
                                    rawWire
                                }

                                agentDao.insertMessage(
                                    AgentMessageEntity(
                                        sessionId = sessionId,
                                        role = AgentMessageRole.TOOL.wireValue,
                                        content = persistedWire,
                                        toolCallId = call.id,
                                        toolName = call.name,
                                        runId = runId,
                                        createdAt = Instant.now().toString(),
                                    ),
                                )

                                stepsTrace.put(
                                    JSONObject()
                                        .put("step", step)
                                        .put("type", "tool_call")
                                        .put("tool", call.name)
                                        .put("args", call.argumentsJson.take(600))
                                        .put("durationMs", tDurationMs)
                                        .put("success", execResult.success)
                                        .put("errorCode", execResult.errorCode ?: JSONObject.NULL)
                                        .put("outputChars", rawWire.length)
                                        .put("artifactId", artifactId ?: JSONObject.NULL)
                                        .put("outputPreview", rawWire.take(300)),
                                )
                            }

                            if (consecutiveToolFailures >= MAX_CONSECUTIVE_TOOL_FAILURES ||
                                toolFailureCount >= MAX_TOTAL_TOOL_FAILURES
                            ) {
                                guardReason = "工具连续或累计失败次数达到保护上限，已切入收尾总结"
                                trailingNotice = "部分资料查询多次失败，请立即向用户说明已核对到的情况及未能查到的原因，不要再继续重试工具。"
                            } else if (billableTurnTokens >= configuredMaxTurnTokens && step < configuredMaxSteps) {
                                guardReason = "已达单次回复额度上限（${configuredMaxTurnTokens / 1000}K），已收尾总结"
                                trailingNotice = "本轮对话已达到单次回复 Token 额度上限。请立即基于当前已掌握的资料给出完整总结回答，不要再调用任何工具。"
                            } else if (!softBudgetWarned && billableTurnTokens >= (configuredMaxTurnTokens * 0.8).toInt() && step < configuredMaxSteps) {
                                softBudgetWarned = true
                                trailingNotice = "本轮已使用超过 80% 额度，请尽快汇总已有结论或生成提案，避免继续大范围试探。"
                            }
                        }
                    }
                }

                OrchestratorRunResult(runId, AgentRunStatus.COMPLETED, finalAnswer)
            }

            if (outcome != null) return outcome

            // Run timeout reached
            guardReason = "单轮总耗时超过 ${RUN_TIMEOUT_MS / 1000} 秒限制"
            if (currentContent.isNotBlank() || createdProposalIds.isNotEmpty() || createdUiActionIds.isNotEmpty()) {
                val safeCurrent = stripDisallowedEmojis(currentContent)
                agentDao.insertMessage(
                    AgentMessageEntity(
                        sessionId = sessionId,
                        role = AgentMessageRole.ASSISTANT.wireValue,
                        content = safeCurrent.ifBlank { "（本轮已停止，已保留已生成的卡片）" },
                        reasoningContent = currentReasoning.takeIf(String::isNotBlank),
                        stopped = true,
                        runId = runId,
                        proposalIdsJson = createdProposalIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                        uiActionIdsJson = createdUiActionIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                        createdAt = Instant.now().toString(),
                    ),
                )
            }
            flushRunLog(AgentRunStatus.GUARD_STOPPED, errorCategory = "TIMEOUT", errorSummary = guardReason)
            return OrchestratorRunResult(
                runId = runId,
                status = AgentRunStatus.GUARD_STOPPED,
                finalContent = currentContent,
                errorMessage = "本轮处理耗时过长已自动停止，请缩小问题范围后重试",
            )
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                if (currentContent.isNotBlank() || createdProposalIds.isNotEmpty() || createdUiActionIds.isNotEmpty()) {
                    val safeCurrent = stripDisallowedEmojis(currentContent)
                    agentDao.insertMessage(
                        AgentMessageEntity(
                            sessionId = sessionId,
                            role = AgentMessageRole.ASSISTANT.wireValue,
                            content = safeCurrent.ifBlank { "（已停止生成，已保留本轮生成的卡片）" },
                            reasoningContent = currentReasoning.takeIf(String::isNotBlank),
                            stopped = true,
                            runId = runId,
                            proposalIdsJson = createdProposalIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                            uiActionIdsJson = createdUiActionIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                            createdAt = Instant.now().toString(),
                        ),
                    )
                }
                flushRunLog(AgentRunStatus.STOPPED)
            }
            throw cancelled
        }
    }

    private suspend fun persistCompletedAssistantMessage(
        sessionId: Long,
        runId: String,
        content: String,
        reasoningContent: String?,
        proposalIds: List<String>,
        uiActionIds: List<String>,
        citations: List<WebSourceCitation>,
        regenerateTargetMessageId: Long?,
    ) {
        val now = Instant.now().toString()
        val existing = regenerateTargetMessageId?.let { agentDao.getMessage(it) }
        if (existing != null && existing.sessionId == sessionId) {
            val prevVariants = MessageVariant.variantsFromEntity(existing)
            val newVariant = MessageVariant(
                content = content,
                reasoningContent = reasoningContent,
                webCitations = citations,
                proposalIds = proposalIds,
                uiActionIds = uiActionIds,
                createdAt = now,
            )
            val updatedList = prevVariants + newVariant
            agentDao.updateMessage(
                existing.copy(
                    content = content,
                    reasoningContent = reasoningContent,
                    stopped = false,
                    runId = runId,
                    proposalIdsJson = proposalIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                    uiActionIdsJson = uiActionIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                    webCitationsJson = WebSourceCitation.listToJsonString(citations),
                    activeBranchIndex = updatedList.lastIndex,
                    variantsJson = MessageVariant.listToJsonString(updatedList),
                ),
            )
        } else {
            agentDao.insertMessage(
                AgentMessageEntity(
                    sessionId = sessionId,
                    role = AgentMessageRole.ASSISTANT.wireValue,
                    content = content,
                    reasoningContent = reasoningContent,
                    stopped = false,
                    runId = runId,
                    proposalIdsJson = proposalIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                    uiActionIdsJson = uiActionIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                    webCitationsJson = WebSourceCitation.listToJsonString(citations),
                    createdAt = now,
                ),
            )
        }
    }

    private fun estimateUsage(messages: JSONArray, toolsJson: JSONArray, outputText: String, calls: List<ToolCallRecord>): TokenUsage {
        val promptChars = messages.toString().length + toolsJson.toString().length
        val outputChars = outputText.length + calls.sumOf { it.name.length + it.argumentsJson.length }
        val estPrompt = (promptChars / 3).coerceAtLeast(1)
        val estOut = (outputChars / 3).coerceAtLeast(1)
        return TokenUsage(
            promptTokens = estPrompt,
            completionTokens = estOut,
            cachedPromptTokens = 0,
            totalTokens = estPrompt + estOut,
            isEstimated = true,
        )
    }

    private fun canonicalJson(raw: String): String =
        runCatching { JSONObject(raw.ifBlank { "{}" }).toString() }.getOrElse { raw.trim() }

    companion object {
        const val MAX_PROPOSALS_PER_TURN = 10
        const val RUN_TIMEOUT_MS = 300_000L
        const val WRAP_UP_RESERVE_MS = 45_000L
        const val MAX_CONSECUTIVE_TOOL_FAILURES = 3
        const val MAX_TOTAL_TOOL_FAILURES = 5
        const val ARTIFACT_SPILL_THRESHOLD_CHARS = 14_000

        fun defaultLlmTurnExecutor(client: LlmSseClient): LlmTurnExecutor =
            LlmTurnExecutor { req, onDelta ->
                client.streamChatCompletion(
                    endpoint = req.endpoint,
                    apiKey = req.apiKey,
                    model = req.model,
                    messages = req.messages,
                    tools = req.tools,
                    temperature = req.temperature,
                    webSearchMode = req.webSearchMode,
                    onDelta = onDelta,
                )
            }
    }
}
