package com.animeow.app.ui.agent

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animeow.app.AniMeowApplication
import com.animeow.app.BuildConfig
import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentModelProfileEntity
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.db.AgentRunLogEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.db.AgentSkillEntity
import com.animeow.app.data.agent.db.AgentUiActionEntity
import com.animeow.app.data.agent.llm.AgentProviderCatalog
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.NativeWebSearchMode
import com.animeow.app.data.agent.llm.resolveNativeWebSearchMode
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.AgentWorkContext
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.WorkRef
import com.animeow.app.data.agent.model.resolveEffectiveAnimeProgress
import com.animeow.app.data.agent.runtime.ActiveRunState
import com.animeow.app.data.agent.runtime.AgentPersonaResolver
import com.animeow.app.data.agent.runtime.AgentReportExporter
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.data.agent.tools.ProposalExecutor
import com.animeow.app.data.agent.tools.SettingsPatchApplier
import com.animeow.app.data.local.normalizeSubjectType
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ProviderSwitchPrompt(
    val pendingText: String,
    val previousProviderName: String,
    val nextProviderName: String,
)

internal data class AgentChatUiState(
    val activeSession: AgentSessionEntity? = null,
    val sessions: List<AgentSessionEntity> = emptyList(),
    val messages: List<AgentMessageEntity> = emptyList(),
    val proposals: List<AgentProposalEntity> = emptyList(),
    val uiActions: List<AgentUiActionEntity> = emptyList(),
    val revertibleProposalCount: Int = 0,
    val proposalBusy: Boolean = false,
    val runLogs: List<AgentRunLogEntity> = emptyList(),
    val activeRun: ActiveRunState? = null,
    val errorMessage: String? = null,
    val attachedWork: AgentWorkContext? = null,
    val settings: AgentSettings = AgentSettings(),
    val hasApiKey: Boolean = false,
    val providerSwitchPrompt: ProviderSwitchPrompt? = null,
    val personaSwitchPrompt: PersonaSwitchPrompt? = null,
    val modelSwitchPrompt: ModelSwitchPrompt? = null,
    val noticeMessage: String? = null,
    val customPersonas: List<AgentPersonaEntity> = emptyList(),
    val activeCustomPersona: AgentPersonaEntity? = null,
    val modelProfiles: List<AgentModelProfileEntity> = emptyList(),
    val activeSessionModelProfile: AgentModelProfileEntity? = null,
    val webSearchMode: NativeWebSearchMode = NativeWebSearchMode.NONE,
    val memories: List<AgentMemoryEntity> = emptyList(),
    val customSkills: List<AgentSkillEntity> = emptyList(),
    val sessionEstimatedContextTokens: Int = 0,
    val lastRunLogByRunId: Map<String, AgentRunLogEntity> = emptyMap(),
    val sessionTotalTokens: Int = 0,
    val shouldShowDailyBetaNotice: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class AgentChatViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AniMeowApplication
    private val agentDao = app.agentDatabase.agentDao()
    private val settingsPrefs = app.agentSettingsPreferences
    private val runManager = app.agentRunManager
    private val exporter = AgentReportExporter(agentDao)
    private val proposalExecutor = ProposalExecutor(app.database, agentDao)

    private val currentSessionId = MutableStateFlow<Long?>(null)
    private val attachedWorkState = MutableStateFlow<AgentWorkContext?>(null)
    private val providerSwitchPrompt = MutableStateFlow<ProviderSwitchPrompt?>(null)
    private val personaSwitchPrompt = MutableStateFlow<PersonaSwitchPrompt?>(null)
    private val modelSwitchPrompt = MutableStateFlow<ModelSwitchPrompt?>(null)
    private val noticeMessage = MutableStateFlow<String?>(null)
    private val settingsVersion = MutableStateFlow(0)
    private val proposalBusyState = MutableStateFlow(false)
    private val _inputDraft = MutableStateFlow("")
    val inputDraft: StateFlow<String> = _inputDraft.asStateFlow()
    private val drafts = SessionDrafts(viewModelScope, settingsPrefs::saveInputDraft)
    private var draftOwner: Long? = null
    private val settingsLoadedState = MutableStateFlow(false)

    private val sessionController = AgentSessionController(
        scope = viewModelScope,
        agentDao = agentDao,
        settingsPrefs = settingsPrefs,
        runManager = runManager,
        currentSessionId = currentSessionId,
        attachedWorkState = attachedWorkState,
        personaSwitchPrompt = personaSwitchPrompt,
        modelSwitchPrompt = modelSwitchPrompt,
        noticeMessage = noticeMessage,
        restoreWork = ::restoreAttachedWorkFromSession,
    )

    private val sessionsFlow = agentDao.observeActiveSessions()
    private val messagesFlow = currentSessionId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else agentDao.observeMessages(id)
    }
    private val proposalsFlow = currentSessionId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else agentDao.observeProposals(id)
    }
    private val uiActionsFlow = currentSessionId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else agentDao.observeUiActions(id)
    }
    private val runLogsFlow = currentSessionId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else agentDao.observeRunLogs(id)
    }

    val uiState: StateFlow<AgentChatUiState> = combine(
        combine(currentSessionId, sessionsFlow, messagesFlow, proposalsFlow) { sid, list, msgs, props ->
            Quad(sid, list, msgs, props)
        },
        combine(runManager.activeRuns, runManager.lastErrors, attachedWorkState, settingsPrefs.settings) { runs, errs, work, cfg ->
            Quad(runs, errs, work, cfg)
        },
        combine(providerSwitchPrompt, noticeMessage, runLogsFlow, proposalBusyState) { sw, msg, logs, pBusy ->
            Quad(sw, msg, logs, pBusy)
        },
        combine(
            agentDao.observePersonas(),
            agentDao.observeModelProfiles(),
            agentDao.observeMemories(),
            agentDao.observeSkills(),
        ) { personas, profiles, mems, skills ->
            Quad(personas, profiles, mems, skills)
        },
        combine(uiActionsFlow, personaSwitchPrompt, modelSwitchPrompt, settingsVersion) { actions, pPrompt, mPrompt, _ ->
            Quad(actions, pPrompt, mPrompt, Unit)
        },
    ) { sessionPack, runtimePack, miscPack, phase4Pack, extraPack ->
        val sid = sessionPack.first
        val session = sessionPack.second.firstOrNull { it.id == sid }
        val cfg = runtimePack.fourth
        val props = sessionPack.fourth
        val personas = phase4Pack.first
        val profiles = phase4Pack.second
        val sessionProfileId = session?.modelProfileId?.takeIf(String::isNotBlank) ?: cfg.activeModelProfileId
        val activeProfileEntity = sessionProfileId?.let { id -> profiles.firstOrNull { it.id == id } }
        val effectiveEndpoint = activeProfileEntity?.endpoint ?: cfg.activeProfile.endpoint
        val effectiveProviderId = activeProfileEntity?.providerId ?: cfg.activeProfile.providerId
        val preset = AgentProviderCatalog.presetById(effectiveProviderId)
        val hasKey = !preset.requiresKey ||
            runCatching { settingsPrefs.loadApiKey(effectiveEndpoint).isNotBlank() }.getOrDefault(false)
        val sessionPersonaId = session?.personaId?.takeIf(String::isNotBlank)
        val activePersonaId = when (sessionPersonaId) {
            AgentPersonaResolver.BUILTIN_PERSONA_SENTINEL -> null
            null -> cfg.activePersonaId
            else -> sessionPersonaId
        }
        val activeCustomPersona = activePersonaId?.let { id -> personas.firstOrNull { it.id == id } }
        val cutoffId = session?.summaryThroughMessageId
        val uncompactedChars = sessionPack.third
            .filter { cutoffId == null || it.id > cutoffId }
            .sumOf { it.content.length + (it.runtimeContext?.length ?: 0) }
        val estimatedContextTokens = (uncompactedChars / 3).coerceAtLeast(0)
        val runLogsList = miscPack.third
        val runLogMap = runLogsList.associateBy { it.runId }
        val totalSessionTokens = runLogsList.sumOf { it.promptTokens + it.completionTokens }

        AgentChatUiState(
            activeSession = session,
            sessions = sessionPack.second,
            messages = sessionPack.third,
            proposals = props,
            uiActions = extraPack.first,
            revertibleProposalCount = props.count { ProposalStatus.fromWire(it.status).canRevert },
            proposalBusy = miscPack.fourth,
            runLogs = miscPack.third,
            activeRun = sid?.let { runtimePack.first[it] },
            errorMessage = sid?.let { runtimePack.second[it] },
            attachedWork = runtimePack.third,
            settings = cfg,
            hasApiKey = hasKey,
            providerSwitchPrompt = miscPack.first,
            personaSwitchPrompt = extraPack.second,
            modelSwitchPrompt = extraPack.third,
            noticeMessage = miscPack.second,
            customPersonas = personas,
            activeCustomPersona = activeCustomPersona,
            modelProfiles = profiles,
            activeSessionModelProfile = activeProfileEntity,
            webSearchMode = resolveNativeWebSearchMode(effectiveProviderId, effectiveEndpoint),
            memories = phase4Pack.third,
            customSkills = phase4Pack.fourth,
            sessionEstimatedContextTokens = estimatedContextTokens,
            lastRunLogByRunId = runLogMap,
            sessionTotalTokens = totalSessionTokens,
            shouldShowDailyBetaNotice = settingsLoadedState.value &&
                cfg.lastNoticeDismissedDate != java.time.LocalDate.now().toString(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentChatUiState())

    init {
        viewModelScope.launch {
            settingsPrefs.ensureInitializedAndSnapshot()
            settingsLoadedState.value = true
            val savedSid = settingsPrefs.loadLastActiveSessionId()
            val savedSession = savedSid?.let { agentDao.getSession(it) }?.takeIf { !it.archived }
            val target = savedSession ?: agentDao.getLatestActiveSession()
            if (target != null) {
                currentSessionId.value = target.id
                restoreAttachedWorkFromSession(target)
            } else {
                sessionController.createNewSession()
            }
        }
        viewModelScope.launch {
            currentSessionId.collect { sid ->
                draftOwner = sid
                _inputDraft.value = drafts.pending(sid).orEmpty()
                val restored = drafts.pending(sid) ?: settingsPrefs.loadInputDraft(sid)
                if (currentSessionId.value == sid && draftOwner == sid) {
                    _inputDraft.value = drafts.pending(sid) ?: restored
                }
                if (sid != null) {
                    settingsPrefs.saveLastActiveSessionId(sid)
                }
            }
        }
    }

    fun updateInputDraft(text: String) {
        val sid = currentSessionId.value
        if (draftOwner != sid) return
        _inputDraft.value = text
        drafts.edit(sid, text)
    }

    fun flushInputDraft() = drafts.flush()

    fun dismissDailyNoticeForToday() {
        viewModelScope.launch {
            settingsPrefs.dismissDailyNoticeForToday()
        }
    }

    fun refreshSettingsSignal() {
        settingsVersion.update { it + 1 }
    }

    fun clearNotice() {
        noticeMessage.value = null
    }

    fun clearError() {
        currentSessionId.value?.let { runManager.clearError(it) }
    }

    fun attachWork(kindWire: String?, workId: Long) {
        if (workId <= 0) return
        val kind = WorkKind.fromWire(kindWire) ?: WorkKind.ANIME
        viewModelScope.launch {
            val context = resolveWorkContext(kind, workId) ?: return@launch
            attachedWorkState.value = context
            val sid = currentSessionId.value
            val session = sid?.let { agentDao.getSession(it) }
            if (session != null) {
                agentDao.updateSession(
                    session.copy(
                        attachedWorkKind = context.ref.kind.wireKey,
                        attachedWorkId = context.ref.id,
                        attachedWorkTitle = context.title,
                    ),
                )
            }
        }
    }

    fun detachWork() {
        attachedWorkState.value = null
        viewModelScope.launch {
            val sid = currentSessionId.value ?: return@launch
            val session = agentDao.getSession(sid) ?: return@launch
            agentDao.updateSession(
                session.copy(attachedWorkKind = null, attachedWorkId = null, attachedWorkTitle = null),
            )
        }
    }

    fun createNewSession(keepAttachedWork: Boolean = false) =
        sessionController.createNewSession(keepAttachedWork)

    fun selectSession(session: AgentSessionEntity) = sessionController.selectSession(session)

    fun togglePinSession(session: AgentSessionEntity) = sessionController.togglePinSession(session)

    fun renameSession(session: AgentSessionEntity, newTitle: String) =
        sessionController.renameSession(session, newTitle)

    fun deleteSession(session: AgentSessionEntity) = sessionController.deleteSession(session)

    fun clearCurrentSessionMessages() = sessionController.clearCurrentSessionMessages()

    fun toggleSpoilerShield() = sessionController.toggleSpoilerShield(uiState.value.activeSession)

    fun toggleWebSearch() = sessionController.toggleWebSearch(uiState.value.activeSession)

    fun requestModelProfileChange(profileEntity: AgentModelProfileEntity?) {
        val st = uiState.value
        val currentEntity = st.activeSessionModelProfile
        val currentLabel = currentEntity?.let { "${it.name}（${it.model}）" }
            ?: "默认模型（${st.settings.activeProfile.model}）"
        val currentProviderId = currentEntity?.providerId ?: st.settings.activeProfile.providerId
        sessionController.requestModelProfileChange(
            session = st.activeSession,
            messages = st.messages,
            currentEffectiveProfileId = currentEntity?.id,
            currentModelLabel = currentLabel,
            currentProviderId = currentProviderId,
            nextProfileEntity = profileEntity,
            defaultProfile = st.settings.activeProfile,
        )
    }

    fun confirmModelSwitchKeepSession() =
        sessionController.confirmModelSwitchKeepSession(uiState.value.activeSession, uiState.value.settings.activeProfile)

    fun confirmModelSwitchNewSession() = sessionController.confirmModelSwitchNewSession()

    fun dismissModelSwitch() = sessionController.dismissModelSwitch()

    fun selectPersonaForSession(personaId: String?, personaName: String, nextMode: PersonaMode) {
        val st = uiState.value
        val curCustom = st.activeCustomPersona
        val curId = curCustom?.id
        val curName = curCustom?.name ?: st.settings.persona.label
        val curMode = curCustom?.let { PersonaMode.fromWire(it.mode) } ?: PersonaMode.ASSISTANT
        sessionController.requestPersonaChange(
            session = st.activeSession,
            messages = st.messages,
            currentEffectivePersonaId = curId,
            currentEffectivePersonaName = curName,
            currentMode = curMode,
            nextPersonaId = personaId,
            nextPersonaName = personaName,
            nextMode = nextMode,
        )
    }

    fun confirmPersonaSwitchKeepSession() =
        sessionController.confirmPersonaSwitchKeepSession(uiState.value.activeSession)

    fun confirmPersonaSwitchNewSession() = sessionController.confirmPersonaSwitchNewSession()

    fun dismissPersonaSwitch() = sessionController.dismissPersonaSwitch()

    fun switchMessageVariant(message: AgentMessageEntity, nextIndex: Int) =
        sessionController.switchMessageVariant(message, nextIndex)

    fun forkSessionFromMessage(messageId: Long) =
        sessionController.forkSessionFromMessage(uiState.value.activeSession, messageId)

    fun compactCurrentSession() =
        sessionController.compactCurrentSession(uiState.value.activeSession)

    private fun submitProposalAction(proposalId: String, action: suspend () -> Unit) {
        val sid = currentSessionId.value ?: return
        if (uiState.value.proposals.none { it.id == proposalId && it.sessionId == sid }) {
            noticeMessage.value = "方案或会话已变化，请重新核对"
            return
        }
        if (!proposalBusyState.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                noticeMessage.value = "未能确认操作结果，请核对记录后再处理"
            } finally {
                proposalBusyState.value = false
            }
        }
    }

    fun applyProposal(proposalId: String, selectedIndices: Set<Int>) {
        val selection = selectedIndices.toSet()
        if (selection.isEmpty()) return
        submitProposalAction(proposalId) {
            noticeMessage.value = proposalExecutor.applyProposal(proposalId, selection).message
        }
    }

    fun revertProposal(proposalId: String) = submitProposalAction(proposalId) {
        noticeMessage.value = proposalExecutor.revertProposal(proposalId).message
    }

    fun rejectProposal(proposalId: String) = submitProposalAction(proposalId) {
        if (proposalExecutor.rejectProposal(proposalId)) noticeMessage.value = "已放弃该方案"
    }

    suspend fun countRevertibleForSession(sessionId: Long): Int =
        agentDao.countRevertibleProposals(sessionId)

    fun revertUiAction(actionId: String) {
        if (proposalBusyState.value) return
        viewModelScope.launch {
            proposalBusyState.value = true
            runCatching {
                val action = agentDao.getUiAction(actionId) ?: error("找不到操作记录")
                if (action.reverted) error("该设置调整已撤销")
                val revertJson = action.revertPayloadJson?.takeIf(String::isNotBlank)
                    ?: error("缺少还原快照")
                SettingsPatchApplier.revertFromJson(
                    revertPayloadJson = revertJson,
                    appearancePrefs = app.appearancePreferences,
                    trackerPrefs = app.trackerPreferences,
                )
                agentDao.upsertUiAction(
                    action.copy(reverted = true, revertedAt = Instant.now().toString()),
                )
            }.onSuccess {
                noticeMessage.value = "已撤销设置调整并还原原设置"
            }.onFailure { err ->
                noticeMessage.value = err.message ?: "撤销设置失败"
            }
            proposalBusyState.value = false
        }
    }

    fun triggerUiAction(action: AgentUiActionEntity) {
        app.agentUiActionCoordinator.dispatchFromAction(action)
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val state = uiState.value
        val session = state.activeSession ?: return
        if (session.id != currentSessionId.value || draftOwner != session.id) return
        val boundProfile = state.activeSessionModelProfile
        val endpoint = boundProfile?.endpoint ?: state.settings.activeProfile.endpoint
        val model = boundProfile?.model ?: state.settings.activeProfile.model
        val providerId = boundProfile?.providerId ?: state.settings.activeProfile.providerId
        val providerName = boundProfile?.providerName ?: state.settings.activeProfile.providerName
        val preset = AgentProviderCatalog.presetById(providerId)
        val apiKey = settingsPrefs.loadApiKey(endpoint)
        if (endpoint.isBlank() || model.isBlank() || (preset.requiresKey && apiKey.isBlank())) {
            noticeMessage.value = "请先前往「模型与助手设置」完成模型与密钥配置"
            return
        }

        val hasHistory = state.messages.any {
            it.role == AgentMessageRole.USER.wireValue || it.role == AgentMessageRole.ASSISTANT.wireValue
        }
        val prevProvider = session.lastProviderId
        if (hasHistory && !prevProvider.isNullOrBlank() && prevProvider != providerId) {
            val prevName = AgentProviderCatalog.presetById(prevProvider).name
            providerSwitchPrompt.value = ProviderSwitchPrompt(
                pendingText = text,
                previousProviderName = prevName,
                nextProviderName = providerName,
            )
            return
        }

        updateInputDraft("")
        runManager.sendMessage(
            sessionId = session.id,
            userText = text,
            settings = state.settings,
            apiKey = apiKey,
            spoilerShieldEnabled = session.spoilerShieldEnabled,
            attachedWork = state.attachedWork,
        )
    }

    fun confirmProviderSwitchKeepHistory() {
        val prompt = providerSwitchPrompt.value ?: return
        providerSwitchPrompt.value = null
        val state = uiState.value
        val session = state.activeSession ?: return
        val endpoint = state.activeSessionModelProfile?.endpoint ?: state.settings.activeProfile.endpoint
        val apiKey = settingsPrefs.loadApiKey(endpoint)
        runManager.sendMessage(
            sessionId = session.id,
            userText = prompt.pendingText,
            settings = state.settings,
            apiKey = apiKey,
            spoilerShieldEnabled = session.spoilerShieldEnabled,
            attachedWork = state.attachedWork,
        )
    }

    fun confirmProviderSwitchNewSession() {
        val prompt = providerSwitchPrompt.value ?: return
        providerSwitchPrompt.value = null
        val state = uiState.value
        val work = state.attachedWork
        viewModelScope.launch {
            val cfg = settingsPrefs.ensureInitializedAndSnapshot()
            val now = Instant.now().toString()
            val newId = agentDao.insertSession(
                AgentSessionEntity(
                    title = "新对话",
                    spoilerShieldEnabled = uiState.value.activeSession?.spoilerShieldEnabled ?: cfg.defaultSpoilerShield,
                    attachedWorkKind = work?.ref?.kind?.wireKey,
                    attachedWorkId = work?.ref?.id,
                    attachedWorkTitle = work?.title,
                    lastProviderId = cfg.activeProfile.providerId,
                    lastModel = cfg.activeProfile.model,
                    personaId = uiState.value.activeSession?.personaId ?: cfg.activePersonaId,
                    modelProfileId = uiState.value.activeSession?.modelProfileId ?: cfg.activeModelProfileId,
                    webSearchEnabled = uiState.value.activeSession?.webSearchEnabled ?: cfg.defaultWebSearch,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            updateInputDraft("")
            currentSessionId.value = newId
            val effectiveEndpoint = state.activeSessionModelProfile?.endpoint ?: cfg.activeProfile.endpoint
            val apiKey = settingsPrefs.loadApiKey(effectiveEndpoint)
            runManager.sendMessage(
                sessionId = newId,
                userText = prompt.pendingText,
                settings = cfg,
                apiKey = apiKey,
                spoilerShieldEnabled = uiState.value.activeSession?.spoilerShieldEnabled ?: cfg.defaultSpoilerShield,
                attachedWork = work,
            )
        }
    }

    fun dismissProviderSwitch() {
        providerSwitchPrompt.value = null
    }

    fun stopCurrentRun() {
        currentSessionId.value?.let { runManager.stopRun(it) }
    }

    fun regenerateLast() {
        val state = uiState.value
        val session = state.activeSession ?: return
        val endpoint = state.activeSessionModelProfile?.endpoint ?: state.settings.activeProfile.endpoint
        val apiKey = settingsPrefs.loadApiKey(endpoint)
        runManager.regenerateLastAssistant(
            sessionId = session.id,
            settings = state.settings,
            apiKey = apiKey,
            spoilerShieldEnabled = session.spoilerShieldEnabled,
            attachedWork = state.attachedWork,
        )
    }

    suspend fun countAppliedProposalsAfterMessage(messageId: Long): Int {
        val sid = currentSessionId.value ?: return 0
        val afterMessages = agentDao.getMessages(sid).filter { it.id > messageId }
        val propIds = afterMessages.flatMap { msg ->
            msg.proposalIdsJson?.let { json ->
                runCatching {
                    val arr = org.json.JSONArray(json)
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                }.getOrDefault(emptyList())
            }.orEmpty()
        }.toSet()
        if (propIds.isEmpty()) return 0
        return agentDao.getProposals(sid).count { prop ->
            prop.id in propIds && ProposalStatus.fromWire(prop.status).canRevert
        }
    }

    fun editUserMessage(messageId: Long, newText: String, forkNewSession: Boolean = false) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        val state = uiState.value
        val session = state.activeSession ?: return
        if (session.id != currentSessionId.value || draftOwner != session.id) return
        val boundProfile = state.activeSessionModelProfile
        val endpoint = boundProfile?.endpoint ?: state.settings.activeProfile.endpoint
        val model = boundProfile?.model ?: state.settings.activeProfile.model
        val providerId = boundProfile?.providerId ?: state.settings.activeProfile.providerId
        val apiKey = settingsPrefs.loadApiKey(endpoint)
        val preset = AgentProviderCatalog.presetById(providerId)
        if (endpoint.isBlank() || model.isBlank() || (preset.requiresKey && apiKey.isBlank())) {
            noticeMessage.value = "请先前往「模型与助手设置」完成模型与密钥配置"
            return
        }
        if (forkNewSession) {
            runManager.forkAndSendEditedMessage(
                sourceSessionId = session.id,
                messageId = messageId,
                newText = clean,
                settings = state.settings,
                apiKey = apiKey,
                spoilerShieldEnabled = session.spoilerShieldEnabled,
                attachedWork = state.attachedWork,
                onNewSessionCreated = { newId ->
                    currentSessionId.value = newId
                },
            )
            noticeMessage.value = "已在新分叉中发送修改后的内容"
        } else {
            runManager.editUserMessageAndRegenerate(
                sessionId = session.id,
                messageId = messageId,
                newText = clean,
                settings = state.settings,
                apiKey = apiKey,
                spoilerShieldEnabled = session.spoilerShieldEnabled,
                attachedWork = state.attachedWork,
            )
        }
    }

    suspend fun buildReportContent(sanitized: Boolean): String {
        val sid = currentSessionId.value ?: return "当前没有可导出的会话"
        val profile = uiState.value.settings.activeProfile
        val apiKey = settingsPrefs.loadApiKey(profile.endpoint)
        val device = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MODEL}"
        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        return if (sanitized) {
            exporter.buildSanitizedDiagnosticReport(sid, version, device, listOf(apiKey))
        } else {
            exporter.buildFullDebugReportMarkdown(sid, version, device, listOf(apiKey))
        }
    }

    fun exportReportToUri(uri: Uri, sanitized: Boolean) {
        viewModelScope.launch {
            runCatching {
                val text = buildReportContent(sanitized)
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开目标文件")
                }
            }.onSuccess {
                noticeMessage.value = if (sanitized) "已保存脱敏诊断报告" else "已保存完整调试报告"
            }.onFailure { err ->
                noticeMessage.value = err.message ?: "导出报告失败"
            }
        }
    }

    private suspend fun restoreAttachedWorkFromSession(session: AgentSessionEntity) {
        val kind = WorkKind.fromWire(session.attachedWorkKind)
        val id = session.attachedWorkId
        attachedWorkState.value = if (kind != null && id != null && id > 0) {
            resolveWorkContext(kind, id)
        } else {
            null
        }
    }

    private suspend fun resolveWorkContext(kind: WorkKind, id: Long): AgentWorkContext? {
        return when (kind) {
            WorkKind.ANIME, WorkKind.BOOK -> {
                val anime = app.database.libraryDao().getAnime(id) ?: return null
                val actualKind = if (normalizeSubjectType(anime.subjectType) == "book") WorkKind.BOOK else WorkKind.ANIME
                val allTags = app.libraryRepository.observeTags().first().associate { it.id to it.name }
                val tagNames = app.database.libraryDao().getTagIdsForAnime(id).mapNotNull { allTags[it] }
                val progress = resolveEffectiveAnimeProgress(anime, tagNames)
                AgentWorkContext(
                    ref = WorkRef(actualKind, anime.id),
                    title = anime.title,
                    status = anime.status,
                    progressText = progress.displayText,
                    progressTotalUnknown = progress.totalUnknown,
                )
            }
            WorkKind.GAME -> {
                val game = app.database.gameDao().get(id) ?: return null
                AgentWorkContext(
                    ref = WorkRef(WorkKind.GAME, game.id),
                    title = game.title,
                    status = game.status,
                    progressText = "已玩 ${game.playMinutes / 60}小时 ${game.playMinutes % 60}分",
                    progressTotalUnknown = false,
                )
            }
            WorkKind.AUDIO -> {
                val audio = app.database.audioWorkDao().get(id) ?: return null
                AgentWorkContext(
                    ref = WorkRef(WorkKind.AUDIO, audio.id),
                    title = audio.title,
                    status = audio.status,
                    progressText = "已听 ${audio.listenedSeconds / 60} 分",
                    progressTotalUnknown = audio.durationSeconds <= 0,
                )
            }
        }
    }

    fun isRoleplayPersonaActive(): Boolean {
        val custom = uiState.value.activeCustomPersona ?: return false
        val mode = PersonaMode.fromWire(custom.mode)
        return mode == PersonaMode.PURE_ROLEPLAY || mode == PersonaMode.ASSISTANT_ROLEPLAY
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
