package com.animeow.app.data.agent.runtime

import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.AgentSettingsPreferences
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.AgentWorkContext
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.parseAppliedIndices
import com.animeow.app.data.agent.tools.AgentToolRegistry
import com.animeow.app.data.agent.tools.ToolExecutionContext
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.preferences.TrackerPreferences
import com.animeow.app.data.remote.DiscoveryRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActiveRunState(
    val sessionId: Long,
    val streamingContent: String = "",
    val streamingReasoning: String = "",
    val statusText: String = "正在思考中…",
    val stepIndex: Int = 0,
)

/**
 * Application-scoped runner holding active LLM streams so rotating screens
 * or navigating to detail pages never cancels ongoing generation or duplicates listeners.
 */
internal class AgentRunManager(
    private val scope: CoroutineScope,
    private val agentDatabase: AgentDatabase,
    private val mainDatabase: AniMeowDatabase,
    private val libraryRepository: LibraryRepository,
    private val characterRepository: CharacterRepository,
    private val discoveryRepository: DiscoveryRepository,
    private val settingsPreferences: AgentSettingsPreferences,
    private val appearancePreferences: AppearancePreferences? = null,
    private val trackerPreferences: TrackerPreferences? = null,
    private val uiActionCoordinator: AgentUiActionCoordinator? = null,
    activeRunState: MutableStateFlow<Map<Long, ActiveRunState>> = MutableStateFlow(emptyMap()),
) {
    private val agentDao = agentDatabase.agentDao()
    private val orchestrator = AgentOrchestrator(
        agentDao = agentDao,
        toolRegistry = null,
    )

    private val jobs = ConcurrentHashMap<Long, Job>()
    private val _activeRuns = activeRunState
    val activeRuns: StateFlow<Map<Long, ActiveRunState>> = _activeRuns.asStateFlow()

    private val _lastErrors = MutableStateFlow<Map<Long, String>>(emptyMap())
    val lastErrors: StateFlow<Map<Long, String>> = _lastErrors.asStateFlow()

    fun clearError(sessionId: Long) {
        _lastErrors.update { it - sessionId }
    }

    fun sendMessage(
        sessionId: Long,
        userText: String,
        settings: AgentSettings,
        apiKey: String,
        spoilerShieldEnabled: Boolean,
        attachedWork: AgentWorkContext?,
    ) {
        val clean = userText.trim()
        if (clean.isEmpty()) return
        if (jobs[sessionId]?.isActive == true) return

        launchRun(
            sessionId = sessionId,
            userText = clean,
            settings = settings,
            apiKey = apiKey,
            spoilerShieldEnabled = spoilerShieldEnabled,
            attachedWork = attachedWork,
            persistUserMessage = true,
        )
    }

    fun regenerateLastAssistant(
        sessionId: Long,
        settings: AgentSettings,
        apiKey: String,
        spoilerShieldEnabled: Boolean,
        attachedWork: AgentWorkContext?,
    ) {
        if (jobs[sessionId]?.isActive == true) return
        scope.launch {
            val messages = agentDao.getMessages(sessionId)
            val lastUser = messages.lastOrNull { it.role == AgentMessageRole.USER.wireValue } ?: return@launch
            val trailing = messages.filter { it.id > lastUser.id }
            val lastAssistant = trailing.lastOrNull { it.role == AgentMessageRole.ASSISTANT.wireValue }
            if (lastAssistant == null) {
                // No completed assistant bubble yet; clean up any trailing tool intermediates and rerun.
                trailing.firstOrNull()?.let { agentDao.deleteMessagesFrom(sessionId, it.id) }
            }
            launchRun(
                sessionId = sessionId,
                userText = lastUser.content,
                settings = settings,
                apiKey = apiKey,
                spoilerShieldEnabled = spoilerShieldEnabled,
                attachedWork = attachedWork,
                persistUserMessage = false,
                isRegenerate = true,
                sourceUserMessageId = lastUser.id,
                regenerateTargetMessageId = lastAssistant?.id,
            )
        }
    }

    fun editUserMessageAndRegenerate(
        sessionId: Long,
        messageId: Long,
        newText: String,
        settings: AgentSettings,
        apiKey: String,
        spoilerShieldEnabled: Boolean,
        attachedWork: AgentWorkContext?,
    ) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        if (jobs[sessionId]?.isActive == true) return
        scope.launch {
            val messages = agentDao.getMessages(sessionId)
            val target = messages.firstOrNull {
                it.id == messageId && it.role == AgentMessageRole.USER.wireValue
            } ?: return@launch

            val firstAfter = messages.firstOrNull { it.id > target.id }
            if (firstAfter != null) {
                agentDao.deleteMessagesFrom(sessionId, firstAfter.id)
            }

            val session = agentDao.getSession(sessionId)
            if (session != null && session.summaryThroughMessageId != null && session.summaryThroughMessageId >= target.id) {
                agentDao.clearConversationArchives(sessionId)
                agentDao.updateSession(
                    session.copy(
                        rollingSummary = null,
                        summaryThroughMessageId = null,
                        updatedAt = java.time.Instant.now().toString(),
                    ),
                )
            }

            val resolvedPersona = AgentPersonaResolver.resolve(session, settings, agentDao)
            val customSkills = agentDao.listSkills()
            val slashSkill = AgentSkillCatalog.resolveSlashCommand(clean, customSkills)
            val prevRuntime = messages.lastOrNull {
                it.id < target.id && it.role == AgentMessageRole.USER.wireValue
            }?.runtimeContext
            val previousDate = prevRuntime?.let {
                Regex("当前日期：(\\d{4}-\\d{2}-\\d{2})").find(it)?.groupValues?.getOrNull(1)
            }
            val recentProposals = buildRecentProposalsSummary(sessionId)
            val rebuiltRuntime = PromptAssembler.buildRuntimeContext(
                currentDate = java.time.LocalDate.now().toString(),
                attachedWork = attachedWork,
                spoilerShieldEnabled = spoilerShieldEnabled,
                recentProposalsSummary = if (resolvedPersona.mode == PersonaMode.PURE_ROLEPLAY) null else recentProposals,
                quickProgressDirectWrite = settings.quickProgressDirectWrite,
                personaMode = resolvedPersona.mode,
                previousDate = previousDate,
                slashSkillPrompt = slashSkill?.promptBody,
            )
            agentDao.updateMessage(
                target.copy(
                    content = clean,
                    runtimeContext = rebuiltRuntime.takeIf(String::isNotBlank),
                ),
            )

            launchRun(
                sessionId = sessionId,
                userText = clean,
                settings = settings,
                apiKey = apiKey,
                spoilerShieldEnabled = spoilerShieldEnabled,
                attachedWork = attachedWork,
                persistUserMessage = false,
                isRegenerate = false,
                sourceUserMessageId = target.id,
            )
        }
    }

    fun forkAndSendEditedMessage(
        sourceSessionId: Long,
        messageId: Long,
        newText: String,
        settings: AgentSettings,
        apiKey: String,
        spoilerShieldEnabled: Boolean,
        attachedWork: AgentWorkContext?,
        onNewSessionCreated: (Long) -> Unit,
    ) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        scope.launch {
            val sourceSession = agentDao.getSession(sourceSessionId) ?: return@launch
            val slice = agentDao.getMessagesUpTo(sourceSessionId, messageId)
                .filter { it.id < messageId }
            val now = java.time.Instant.now().toString()
            val newSessionId = agentDao.insertSession(
                sourceSession.copy(
                    id = 0,
                    title = "${sourceSession.title.take(15)}（编辑分叉）",
                    pinned = false,
                    titleCustomized = true,
                    rollingSummary = null,
                    summaryThroughMessageId = null,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            slice.forEach { msg ->
                agentDao.insertMessage(msg.copy(id = 0, sessionId = newSessionId))
            }
            onNewSessionCreated(newSessionId)
            launchRun(
                sessionId = newSessionId,
                userText = clean,
                settings = settings,
                apiKey = apiKey,
                spoilerShieldEnabled = spoilerShieldEnabled,
                attachedWork = attachedWork,
                persistUserMessage = true,
            )
        }
    }

    fun stopRun(sessionId: Long) {
        jobs[sessionId]?.cancel()
    }

    private suspend fun resolveEffectiveProfile(sessionId: Long, settings: AgentSettings): Pair<AgentModelProfile, String> {
        val session = agentDao.getSession(sessionId)
        val profileId = session?.modelProfileId?.takeIf(String::isNotBlank) ?: settings.activeModelProfileId
        val entity = profileId?.let { agentDao.getModelProfile(it) }
        val profile = if (entity != null) {
            AgentModelProfile(
                providerId = entity.providerId,
                providerName = entity.providerName,
                endpoint = entity.endpoint,
                model = entity.model,
                temperature = entity.temperature,
            )
        } else {
            settings.activeProfile
        }
        val key = settingsPreferences.loadApiKey(profile.endpoint)
        return profile to key
    }

    private fun launchRun(
        sessionId: Long,
        userText: String,
        settings: AgentSettings,
        apiKey: String,
        spoilerShieldEnabled: Boolean,
        attachedWork: AgentWorkContext?,
        persistUserMessage: Boolean,
        isRegenerate: Boolean = false,
        sourceUserMessageId: Long? = null,
        regenerateTargetMessageId: Long? = null,
    ) {
        _lastErrors.update { it - sessionId }
        _activeRuns.update { it + (sessionId to ActiveRunState(sessionId = sessionId)) }

        val job = scope.launch {
            try {
                val (effectiveProfile, effectiveKey) = resolveEffectiveProfile(sessionId, settings)
                val finalKey = effectiveKey.ifBlank { apiKey }
                val sessionBefore = agentDao.getSession(sessionId)
                val shouldSummarizeTitle = persistUserMessage &&
                    sessionBefore != null &&
                    !sessionBefore.titleCustomized &&
                    agentDao.getMessages(sessionId).none { it.role == AgentMessageRole.USER.wireValue }

                if (persistUserMessage) com.animeow.app.util.runCatchingCancellable {
                    ConversationCompactor.compactIfNeeded(
                        sessionId = sessionId,
                        profile = effectiveProfile,
                        apiKey = finalKey,
                        agentDao = agentDao,
                        autoCompactTokens = settings.autoCompactTokens,
                    )
                }

                val recentProposalsSummary = buildRecentProposalsSummary(sessionId)
                val result = orchestrator.runTurn(
                    sessionId = sessionId,
                    userText = userText,
                    settings = settings,
                    apiKey = finalKey,
                    spoilerShieldEnabled = spoilerShieldEnabled,
                    attachedWork = attachedWork,
                    toolContext = ToolExecutionContext(
                        sessionId = sessionId,
                        spoilerShieldEnabled = spoilerShieldEnabled,
                        mainDatabase = mainDatabase,
                        libraryRepository = libraryRepository,
                        characterRepository = characterRepository,
                        discoveryRepository = discoveryRepository,
                        agentDao = agentDao,
                        appearancePreferences = appearancePreferences,
                        trackerPreferences = trackerPreferences,
                    ),
                    persistUserMessage = persistUserMessage,
                    recentProposalsSummary = recentProposalsSummary,
                    isRegenerate = isRegenerate,
                    sourceUserMessageId = sourceUserMessageId,
                    regenerateTargetMessageId = regenerateTargetMessageId,
                    overrideProfile = effectiveProfile,
                    onCompletedUiActions = { ids ->
                        val coordinator = uiActionCoordinator ?: return@runTurn
                        scope.launch {
                            val actions = ids.mapNotNull { agentDao.getUiAction(it) }
                            val lastForeground = actions.lastOrNull {
                                it.actionType == "navigate" || it.actionType == "apply_filter"
                            }
                            if (lastForeground != null) {
                                coordinator.dispatchFromAction(lastForeground)
                            }
                        }
                    },
                ) { progress ->
                    _activeRuns.update { map ->
                        map + (
                            sessionId to ActiveRunState(
                                sessionId = sessionId,
                                streamingContent = progress.streamingContent,
                                streamingReasoning = progress.streamingReasoning,
                                statusText = progress.statusText,
                                stepIndex = progress.stepIndex,
                            )
                            )
                    }
                }
                if (result.errorMessage != null) {
                    _lastErrors.update { it + (sessionId to result.errorMessage) }
                } else if (shouldSummarizeTitle && !isRegenerate && result.status == AgentRunStatus.COMPLETED) {
                    val trimmedInput = userText.trim()
                    val needsAiTitle = trimmedInput.length > 16 || '\n' in trimmedInput
                    val expectedTitle = agentDao.getSession(sessionId)?.title.orEmpty()
                    if (needsAiTitle && expectedTitle.isNotBlank()) {
                        scope.launch {
                            runCatching {
                                SessionTitleSummarizer.summarizeIfEligible(
                                    sessionId = sessionId,
                                    expectedOldTitle = expectedTitle,
                                    userText = userText,
                                    assistantText = result.finalContent,
                                    profile = effectiveProfile,
                                    apiKey = finalKey,
                                    agentDao = agentDao,
                                )
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Stopped by user; orchestrator already persisted partial message & STOPPED log.
            } catch (error: Exception) {
                _lastErrors.update { it + (sessionId to (error.message ?: "助手运行出现异常，请重试")) }
            } finally {
                jobs.remove(sessionId)
                _activeRuns.update { it - sessionId }
            }
        }
        jobs[sessionId] = job
    }

    private suspend fun buildRecentProposalsSummary(sessionId: Long): String? {
        val session = agentDao.getSession(sessionId)
        val personaId = session?.personaId?.takeIf(String::isNotBlank)
        if (personaId != null && personaId != AgentPersonaResolver.BUILTIN_PERSONA_SENTINEL) {
            val persona = agentDao.getPersona(personaId)
            if (persona != null && PersonaMode.fromWire(persona.mode) == PersonaMode.PURE_ROLEPLAY) {
                return null
            }
        }
        val recent = agentDao.getProposals(sessionId).takeLast(6)
        if (recent.isEmpty()) return null
        return recent.joinToString("\n") { p ->
            val st = ProposalStatus.fromWire(p.status)
            val applied = parseAppliedIndices(p.appliedIndicesJson).size
            "- ${p.id} | ${p.title} | 状态=${st.displayLabel}（已执行${applied}项）"
        }
    }
}
