package com.animeow.app.ui.agent

import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentModelProfileEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentSettingsPreferences
import com.animeow.app.data.agent.llm.WebSourceCitation
import com.animeow.app.data.agent.model.AgentWorkContext
import com.animeow.app.data.agent.model.MessageVariant
import com.animeow.app.data.agent.runtime.AgentPersonaResolver
import com.animeow.app.data.agent.runtime.AgentRunManager
import com.animeow.app.data.agent.runtime.ConversationCompactor
import com.animeow.app.data.agent.runtime.PersonaMode
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray

internal data class PersonaSwitchPrompt(
    val currentPersonaName: String,
    val nextPersonaId: String?,
    val nextPersonaName: String,
    val modeChangedNote: String? = null,
)

internal data class ModelSwitchPrompt(
    val nextProfileId: String?,
    val nextProfileLabel: String,
    val nextProviderId: String,
    val nextProviderName: String,
    val currentModelLabel: String,
    val isCrossProvider: Boolean,
)

/**
 * Handles session lifecycle, renaming, branching/forking, variant switching,
 * per-session model/persona binding, and conversation compaction.
 */
internal class AgentSessionController(
    private val scope: CoroutineScope,
    private val agentDao: AgentDao,
    private val settingsPrefs: AgentSettingsPreferences,
    private val runManager: AgentRunManager,
    private val currentSessionId: MutableStateFlow<Long?>,
    private val attachedWorkState: MutableStateFlow<AgentWorkContext?>,
    private val personaSwitchPrompt: MutableStateFlow<PersonaSwitchPrompt?>,
    private val modelSwitchPrompt: MutableStateFlow<ModelSwitchPrompt?>,
    private val noticeMessage: MutableStateFlow<String?>,
    private val restoreWork: suspend (AgentSessionEntity) -> Unit,
) {
    fun createNewSession(
        keepAttachedWork: Boolean = false,
        overridePersonaId: String? = null,
        useBuiltinPersona: Boolean = false,
        overrideModelProfileId: String? = null,
        useDefaultModel: Boolean = false,
    ) {
        scope.launch {
            val cfg = settingsPrefs.ensureInitializedAndSnapshot()
            val now = Instant.now().toString()
            val work = if (keepAttachedWork) attachedWorkState.value else null
            if (!keepAttachedWork) attachedWorkState.value = null
            val targetProfileId = when {
                useDefaultModel -> null
                overrideModelProfileId != null -> overrideModelProfileId
                else -> cfg.activeModelProfileId
            }
            val chosenProfile = targetProfileId?.let { agentDao.getModelProfile(it) }
            val targetPersonaId = when {
                useBuiltinPersona -> AgentPersonaResolver.BUILTIN_PERSONA_SENTINEL
                overridePersonaId != null -> overridePersonaId
                else -> cfg.activePersonaId
            }
            val id = agentDao.insertSession(
                AgentSessionEntity(
                    title = "新对话",
                    spoilerShieldEnabled = cfg.defaultSpoilerShield,
                    attachedWorkKind = work?.ref?.kind?.wireKey,
                    attachedWorkId = work?.ref?.id,
                    attachedWorkTitle = work?.title,
                    lastProviderId = chosenProfile?.providerId ?: cfg.activeProfile.providerId,
                    lastModel = chosenProfile?.model ?: cfg.activeProfile.model,
                    personaId = targetPersonaId,
                    modelProfileId = chosenProfile?.id ?: targetProfileId,
                    webSearchEnabled = chosenProfile?.webSearchDefault ?: cfg.defaultWebSearch,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            currentSessionId.value = id
        }
    }

    fun selectSession(session: AgentSessionEntity) {
        currentSessionId.value = session.id
        scope.launch { restoreWork(session) }
    }

    fun togglePinSession(session: AgentSessionEntity) {
        scope.launch {
            agentDao.updateSession(session.copy(pinned = !session.pinned))
        }
    }

    fun renameSession(session: AgentSessionEntity, newTitle: String) {
        val clean = newTitle.trim().take(40)
        if (clean.isEmpty()) return
        scope.launch {
            agentDao.updateSession(
                session.copy(
                    title = clean,
                    titleCustomized = true,
                    updatedAt = Instant.now().toString(),
                ),
            )
            noticeMessage.value = "已重命名对话"
        }
    }

    fun deleteSession(session: AgentSessionEntity) {
        scope.launch {
            runManager.stopRun(session.id)
            agentDao.clearSessionMessages(session.id)
            agentDao.clearSessionProposals(session.id)
            agentDao.clearSessionUiActions(session.id)
            agentDao.clearSessionQuerySnapshots(session.id)
            agentDao.clearSessionArtifacts(session.id)
            agentDao.clearSessionRunLogs(session.id)
            agentDao.deleteSessionById(session.id)
            if (currentSessionId.value == session.id) {
                val next = agentDao.getLatestActiveSession()
                if (next != null) {
                    currentSessionId.value = next.id
                    restoreWork(next)
                } else {
                    createNewSession()
                }
            }
        }
    }

    fun clearCurrentSessionMessages() {
        val sid = currentSessionId.value ?: return
        scope.launch {
            runManager.stopRun(sid)
            agentDao.clearSessionMessages(sid)
            agentDao.clearSessionProposals(sid)
            agentDao.clearSessionUiActions(sid)
            agentDao.clearSessionQuerySnapshots(sid)
            agentDao.clearSessionArtifacts(sid)
            agentDao.clearSessionRunLogs(sid)
            agentDao.getSession(sid)?.let {
                agentDao.updateSession(
                    it.copy(
                        title = "新对话",
                        titleCustomized = false,
                        rollingSummary = null,
                        summaryThroughMessageId = null,
                        updatedAt = Instant.now().toString(),
                    ),
                )
            }
            noticeMessage.value = "已清空当前对话记录"
        }
    }

    fun toggleSpoilerShield(session: AgentSessionEntity?) {
        val target = session ?: return
        scope.launch {
            agentDao.updateSession(target.copy(spoilerShieldEnabled = !target.spoilerShieldEnabled))
        }
    }

    fun toggleWebSearch(session: AgentSessionEntity?) {
        val target = session ?: return
        scope.launch {
            agentDao.updateSession(target.copy(webSearchEnabled = !target.webSearchEnabled))
        }
    }

    fun requestModelProfileChange(
        session: AgentSessionEntity?,
        messages: List<AgentMessageEntity>,
        currentEffectiveProfileId: String?,
        currentModelLabel: String,
        currentProviderId: String,
        nextProfileEntity: AgentModelProfileEntity?,
        defaultProfile: AgentModelProfile,
    ) {
        val target = session ?: return
        val nextId = nextProfileEntity?.id
        if (currentEffectiveProfileId == nextId &&
            (nextId != null || target.modelProfileId == null)
        ) {
            return
        }
        val nextLabel = nextProfileEntity?.let { "${it.name}（${it.model}）" }
            ?: "默认模型（${defaultProfile.model}）"
        val nextProviderId = nextProfileEntity?.providerId ?: defaultProfile.providerId
        val nextProviderName = nextProfileEntity?.providerName ?: defaultProfile.providerName
        val hasHistory = messages.any { it.role == "user" || it.role == "assistant" }
        val baseProviderId = target.lastProviderId?.takeIf(String::isNotBlank) ?: currentProviderId
        if (hasHistory) {
            modelSwitchPrompt.value = ModelSwitchPrompt(
                nextProfileId = nextId,
                nextProfileLabel = nextLabel,
                nextProviderId = nextProviderId,
                nextProviderName = nextProviderName,
                currentModelLabel = currentModelLabel,
                isCrossProvider = baseProviderId != nextProviderId,
            )
        } else {
            applyModelProfileToSession(target, nextProfileEntity, defaultProfile)
        }
    }

    fun confirmModelSwitchKeepSession(session: AgentSessionEntity?, defaultProfile: AgentModelProfile) {
        val prompt = modelSwitchPrompt.value ?: return
        modelSwitchPrompt.value = null
        val target = session ?: return
        scope.launch {
            val entity = prompt.nextProfileId?.let { agentDao.getModelProfile(it) }
            applyModelProfileToSessionInternal(target, entity, defaultProfile)
        }
    }

    fun confirmModelSwitchNewSession() {
        val prompt = modelSwitchPrompt.value ?: return
        modelSwitchPrompt.value = null
        createNewSession(
            keepAttachedWork = true,
            overrideModelProfileId = prompt.nextProfileId,
            useDefaultModel = prompt.nextProfileId == null,
        )
        noticeMessage.value = "已用「${prompt.nextProfileLabel}」开启新对话"
    }

    fun dismissModelSwitch() {
        modelSwitchPrompt.value = null
    }

    private fun applyModelProfileToSession(
        session: AgentSessionEntity,
        profileEntity: AgentModelProfileEntity?,
        defaultProfile: AgentModelProfile,
    ) {
        scope.launch {
            applyModelProfileToSessionInternal(session, profileEntity, defaultProfile)
        }
    }

    private suspend fun applyModelProfileToSessionInternal(
        session: AgentSessionEntity,
        profileEntity: AgentModelProfileEntity?,
        defaultProfile: AgentModelProfile,
    ) {
        // Keep lastProviderId intact so AgentChatViewModel still detects cross-provider switches when sending.
        agentDao.updateSession(
            session.copy(
                modelProfileId = profileEntity?.id,
                updatedAt = Instant.now().toString(),
            ),
        )
        noticeMessage.value = if (profileEntity != null) {
            "本对话已切换模型：${profileEntity.name}（${profileEntity.model}）"
        } else {
            "本对话已恢复使用默认模型（${defaultProfile.model}）"
        }
    }

    fun requestPersonaChange(
        session: AgentSessionEntity?,
        messages: List<AgentMessageEntity>,
        currentEffectivePersonaId: String?,
        currentEffectivePersonaName: String,
        currentMode: PersonaMode,
        nextPersonaId: String?,
        nextPersonaName: String,
        nextMode: PersonaMode,
    ) {
        val target = session ?: return
        if (currentEffectivePersonaId == nextPersonaId) return
        val modeNote = when {
            currentMode != PersonaMode.PURE_ROLEPLAY && nextMode == PersonaMode.PURE_ROLEPLAY ->
                "切换为「纯角色陪伴」后，角色会专注聊天。修改藏品、调整应用设置和联网查询会关闭。"
            currentMode == PersonaMode.PURE_ROLEPLAY && nextMode != PersonaMode.PURE_ROLEPLAY ->
                "切换为「${nextMode.displayLabel}」后，将恢复藏品库查询与整理提案能力。"
            else -> null
        }
        val hasHistory = messages.any { it.role == "user" || it.role == "assistant" }
        if (hasHistory) {
            personaSwitchPrompt.value = PersonaSwitchPrompt(
                currentPersonaName = currentEffectivePersonaName,
                nextPersonaId = nextPersonaId,
                nextPersonaName = nextPersonaName,
                modeChangedNote = modeNote,
            )
        } else {
            applyPersonaToSession(target, nextPersonaId, nextPersonaName)
        }
    }

    fun confirmPersonaSwitchKeepSession(session: AgentSessionEntity?) {
        val prompt = personaSwitchPrompt.value ?: return
        personaSwitchPrompt.value = null
        val target = session ?: return
        applyPersonaToSession(target, prompt.nextPersonaId, prompt.nextPersonaName)
    }

    fun confirmPersonaSwitchNewSession() {
        val prompt = personaSwitchPrompt.value ?: return
        personaSwitchPrompt.value = null
        createNewSession(
            keepAttachedWork = true,
            overridePersonaId = prompt.nextPersonaId,
            useBuiltinPersona = prompt.nextPersonaId == null,
        )
        noticeMessage.value = "已用「${prompt.nextPersonaName}」开启新对话"
    }

    fun dismissPersonaSwitch() {
        personaSwitchPrompt.value = null
    }

    private fun applyPersonaToSession(
        session: AgentSessionEntity,
        personaId: String?,
        personaName: String,
    ) {
        scope.launch {
            val storedId = personaId ?: AgentPersonaResolver.BUILTIN_PERSONA_SENTINEL
            agentDao.updateSession(
                session.copy(
                    personaId = storedId,
                    updatedAt = Instant.now().toString(),
                ),
            )
            noticeMessage.value = "当前对话人设已切换为「$personaName」"
        }
    }

    fun switchMessageVariant(message: AgentMessageEntity, nextIndex: Int) {
        val variants = MessageVariant.variantsFromEntity(message)
        if (nextIndex !in variants.indices) return
        val chosen = variants[nextIndex]
        scope.launch {
            agentDao.updateMessage(
                message.copy(
                    content = chosen.content,
                    reasoningContent = chosen.reasoningContent,
                    webCitationsJson = WebSourceCitation.listToJsonString(chosen.webCitations),
                    proposalIdsJson = chosen.proposalIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                    uiActionIdsJson = chosen.uiActionIds.takeIf { it.isNotEmpty() }?.let { JSONArray(it).toString() },
                    activeBranchIndex = nextIndex,
                ),
            )
        }
    }

    fun forkSessionFromMessage(sourceSession: AgentSessionEntity?, anchorMessageId: Long) {
        val source = sourceSession ?: return
        scope.launch {
            val slice = agentDao.getMessagesUpTo(source.id, anchorMessageId)
            if (slice.isEmpty()) return@launch
            val now = Instant.now().toString()
            val newSessionId = agentDao.insertSession(
                source.copy(
                    id = 0,
                    title = "${source.title.take(15)}（分叉）",
                    pinned = false,
                    titleCustomized = true,
                    rollingSummary = null,
                    summaryThroughMessageId = null,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            slice.forEach { msg ->
                agentDao.insertMessage(
                    msg.copy(
                        id = 0,
                        sessionId = newSessionId,
                    ),
                )
            }
            currentSessionId.value = newSessionId
            noticeMessage.value = "已从该条回复分叉出新对话"
        }
    }

    fun compactCurrentSession(session: AgentSessionEntity?) {
        val target = session ?: return
        if (target.id in runManager.activeRuns.value) {
            noticeMessage.value = "请等本轮回复结束后再压缩对话"
            return
        }
        scope.launch {
            val cfg = settingsPrefs.ensureInitializedAndSnapshot()
            val profileEntity = target.modelProfileId?.let { agentDao.getModelProfile(it) }
            val profile = if (profileEntity != null) {
                AgentModelProfile(
                    providerId = profileEntity.providerId,
                    providerName = profileEntity.providerName,
                    endpoint = profileEntity.endpoint,
                    model = profileEntity.model,
                    temperature = profileEntity.temperature,
                )
            } else {
                cfg.activeProfile
            }
            val apiKey = settingsPrefs.loadApiKey(profile.endpoint)
            val summary = ConversationCompactor.compactNow(target.id, profile, apiKey, agentDao)
            noticeMessage.value = if (summary != null) {
                "已压缩早期对话为前情摘要，保留最近消息"
            } else {
                "当前对话较短，暂无需压缩"
            }
        }
    }
}
