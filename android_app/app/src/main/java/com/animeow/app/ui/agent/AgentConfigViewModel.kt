package com.animeow.app.ui.agent

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.agent.db.AgentModelProfileEntity
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.db.AgentSkillEntity
import com.animeow.app.data.agent.llm.AgentAppearance
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentProviderCatalog
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.CheckStageResult
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.agent.runtime.AgentPersonaResolver
import com.animeow.app.data.agent.runtime.GeneratedPersonaCardDraft
import com.animeow.app.data.agent.runtime.LocalTasteProfiler
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.data.agent.runtime.extractPrimaryCharacterName
import com.animeow.app.data.local.CharacterListItem
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class AgentConfigViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AniMeowApplication
    private val prefs = app.agentSettingsPreferences
    private val agentDao = app.agentDatabase.agentDao()

    val settings: StateFlow<AgentSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentSettings())

    val modelProfiles: StateFlow<List<AgentModelProfileEntity>?> = agentDao.observeModelProfiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val customPersonas: StateFlow<List<AgentPersonaEntity>> = agentDao.observePersonas()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val memories: StateFlow<List<AgentMemoryEntity>> = agentDao.observeMemories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val customSkills: StateFlow<List<AgentSkillEntity>> = agentDao.observeSkills()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val characters: StateFlow<List<CharacterListItem>> = app.characterRepository.observeCharacters()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()
    private val _modelSaved = MutableStateFlow(false)
    val modelSaved: StateFlow<Boolean> = _modelSaved.asStateFlow()

    fun acknowledgeModelSaved() {
        _modelSaved.value = false
    }

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    init {
        viewModelScope.launch { prefs.ensureInitializedAndSnapshot() }
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun postNotice(message: String) {
        _notice.value = message
    }

    fun loadApiKey(endpoint: String): String = prefs.loadApiKey(endpoint)

    fun forgetApiKey(endpoint: String) = saveChange("已清除这个地址的密钥", "清除密钥失败，请重试") {
        withContext(Dispatchers.IO) { prefs.saveApiKey(endpoint, "", remember = false) }
    }

    fun updateAppearance(transform: (AgentAppearance) -> AgentAppearance) {
        viewModelScope.launch {
            try {
                prefs.updateAppearance(transform)
            } catch (_: IOException) {
                _notice.value = "保存外观设置失败，请重试"
            }
        }
    }

    fun saveAssistantPreferences(
        defaultSpoilerShield: Boolean,
        persona: AgentPersona,
        customPersonaPrompt: String,
        quickProgressDirectWrite: Boolean,
        maxSteps: Int,
        maxTurnTokens: Int,
        autoCompactTokens: Int,
    ) = saveChange("助手偏好已保存", "保存助手偏好失败，请重试") {
        val current = prefs.ensureInitializedAndSnapshot()
        prefs.save(
            current.copy(
                defaultSpoilerShield = defaultSpoilerShield,
                persona = persona,
                customPersonaPrompt = customPersonaPrompt,
                quickProgressDirectWrite = quickProgressDirectWrite,
                maxSteps = maxSteps,
                maxTurnTokens = maxTurnTokens,
                autoCompactTokens = autoCompactTokens,
            ),
        )
    }

    suspend fun fetchModels(endpoint: String, apiKey: String): List<String> =
        prefs.fetchModels(endpoint, apiKey)

    suspend fun runCheck(
        profile: AgentModelProfile,
        apiKey: String,
        onProgress: (List<CheckStageResult>) -> Unit,
    ): List<CheckStageResult> = prefs.runThreeStageCheck(profile, apiKey, onProgress)

    fun saveNamedModelProfile(
        name: String,
        profile: AgentModelProfile,
        newApiKey: String,
        webSearchDefault: Boolean,
        setAsDefault: Boolean,
        existingId: String?,
        replacesLegacy: Boolean,
    ) = saveChange("模型已保存", "保存模型失败，请重试") {
        val current = prefs.ensureInitializedAndSnapshot()
        val now = Instant.now().toString()
        val legacyToKeep = setAsDefault && !replacesLegacy && hasLegacyModel(current)
        if (newApiKey.isNotBlank()) {
            withContext(Dispatchers.IO) { prefs.saveApiKey(profile.endpoint, newApiKey, remember = true) }
        }
        app.agentDatabase.withTransaction {
            val existing = existingId?.let { checkNotNull(agentDao.getModelProfile(it)) }
            val actualDefault = setAsDefault || (existing != null && current.activeModelProfileId == existing.id)
            val entity = AgentModelProfileEntity(
                id = existing?.id ?: ("prof_" + UUID.randomUUID().toString().replace("-", "").take(10)),
                name = name.trim().ifEmpty { profile.model },
                providerId = profile.providerId,
                providerName = profile.providerName,
                endpoint = profile.endpoint,
                model = profile.model,
                temperature = profile.temperature,
                webSearchDefault = webSearchDefault,
                isDefault = actualDefault,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            agentDao.upsertModelProfile(entity)
            if (actualDefault) {
                if (legacyToKeep) keepLegacyModel(current)
                saveDefaultModel(current, entity)
            }
        }
        _modelSaved.value = true
    }

    fun activateModelProfile(id: String) = saveChange("默认模型已切换", "切换默认模型失败，请重试") {
        val current = prefs.ensureInitializedAndSnapshot()
        app.agentDatabase.withTransaction {
            if (hasLegacyModel(current)) keepLegacyModel(current)
            saveDefaultModel(current, checkNotNull(agentDao.getModelProfile(id)))
        }
    }

    fun deleteModelProfile(id: String, replacementId: String?) =
        saveChange("模型已删除", "删除模型失败，请重试") {
            val current = prefs.ensureInitializedAndSnapshot()
            app.agentDatabase.withTransaction {
                if (current.activeModelProfileId == id) {
                    val replacement = replacementId?.let { checkNotNull(agentDao.getModelProfile(it)) }
                    agentDao.deleteModelProfile(id)
                    saveDefaultModel(current, replacement)
                } else {
                    agentDao.deleteModelProfile(id)
                }
            }
        }

    private suspend fun saveDefaultModel(current: AgentSettings, entity: AgentModelProfileEntity?) {
        agentDao.markDefaultModelProfile(entity?.id)
        prefs.save(
            current.copy(
                activeProfile = entity?.toModelProfile() ?: current.activeProfile.copy(model = ""),
                defaultWebSearch = entity?.webSearchDefault ?: false,
                activeModelProfileId = entity?.id,
            ),
        )
    }

    fun hasLegacyModel(settings: AgentSettings): Boolean =
        settings.activeModelProfileId == null && settings.activeProfile.model.isNotBlank() &&
            (!AgentProviderCatalog.presetById(settings.activeProfile.providerId).requiresKey ||
                prefs.loadApiKey(settings.activeProfile.endpoint).isNotBlank())

    private suspend fun keepLegacyModel(settings: AgentSettings) {
        val profile = settings.activeProfile
        if (agentDao.listModelProfiles().any {
                it.toModelProfile() == profile && it.webSearchDefault == settings.defaultWebSearch
            }) return
        val now = Instant.now().toString()
        agentDao.upsertModelProfile(
            AgentModelProfileEntity(
                id = "prof_" + UUID.randomUUID().toString().replace("-", "").take(10),
                name = profile.model,
                providerId = profile.providerId,
                providerName = profile.providerName,
                endpoint = profile.endpoint,
                model = profile.model,
                temperature = profile.temperature,
                webSearchDefault = settings.defaultWebSearch,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    private fun saveChange(success: String, failure: String, block: suspend () -> Unit) {
        if (_saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                block()
                _notice.value = success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _notice.value = failure
            } finally {
                _saving.value = false
            }
        }
    }

    suspend fun generatePersonaDraft(
        characterName: String,
        mode: PersonaMode,
        extraHint: String,
    ): Result<GeneratedPersonaCardDraft> = runCatching {
        val cfg = prefs.ensureInitializedAndSnapshot()
        val key = prefs.loadApiKey(cfg.activeProfile.endpoint)
        AgentPersonaResolver.generatePersonaDraft(
            characterNameQuery = characterName,
            targetMode = mode,
            extraHint = extraHint,
            profile = cfg.activeProfile,
            apiKey = key,
            characterRepository = app.characterRepository,
            libraryRepository = app.libraryRepository,
        )
    }

    fun savePersonaCard(
        existingId: String?,
        name: String,
        summary: String,
        mode: PersonaMode,
        systemPrompt: String,
        openingLine: String,
        avatarUri: String?,
        linkedCharacterId: Long?,
        linkedWorkKind: String?,
        linkedWorkId: Long?,
        antiSpoilerWorkLock: Boolean,
        allowLibraryRead: Boolean,
    ) {
        val cleanName = name.trim()
        val cleanPrompt = systemPrompt.trim()
        if (cleanName.isEmpty() || cleanPrompt.isEmpty()) {
            _notice.value = "角色名称与人设提示词不能为空"
            return
        }
        viewModelScope.launch {
            val now = Instant.now().toString()
            val id = existingId ?: ("persona_" + UUID.randomUUID().toString().replace("-", "").take(10))
            val existing = existingId?.let { agentDao.getPersona(it) }
            agentDao.upsertPersona(
                AgentPersonaEntity(
                    id = id,
                    name = cleanName,
                    summary = summary.trim().ifEmpty { mode.displayLabel },
                    mode = mode.wireValue,
                    systemPrompt = cleanPrompt,
                    openingLine = openingLine.trim(),
                    avatarUri = avatarUri?.takeIf(String::isNotBlank),
                    linkedCharacterId = linkedCharacterId,
                    linkedWorkKind = linkedWorkKind,
                    linkedWorkId = linkedWorkId,
                    antiSpoilerWorkLock = antiSpoilerWorkLock,
                    allowLibraryRead = if (mode == PersonaMode.PURE_ROLEPLAY) allowLibraryRead else true,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
            _notice.value = "已保存角色卡「$cleanName」"
        }
    }

    fun deletePersonaCard(personaId: String) {
        viewModelScope.launch {
            agentDao.deletePersona(personaId)
            val current = prefs.ensureInitializedAndSnapshot()
            if (current.activePersonaId == personaId) {
                prefs.save(current.copy(activePersonaId = null))
            }
            _notice.value = "已删除角色卡"
        }
    }

    fun generateLocalTasteDraft() {
        viewModelScope.launch {
            val saved = LocalTasteProfiler.generateAndSaveDraft(
                libraryRepository = app.libraryRepository,
                mainDatabase = app.database,
                agentDao = agentDao,
            )
            _notice.value = if (saved != null) {
                "已从本地藏品提炼口味初稿并写入常驻记忆"
            } else {
                "本地藏品库暂无足够条目，暂无法提炼口味初稿"
            }
        }
    }

    fun saveMemory(
        existingId: String?,
        tier: String,
        category: String,
        content: String,
        personaId: String? = null,
    ) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val now = Instant.now().toString()
            val existing = existingId?.let { agentDao.getMemory(it) }
            agentDao.upsertMemory(
                AgentMemoryEntity(
                    id = existing?.id ?: existingId ?: ("mem_" + UUID.randomUUID().toString().replace("-", "").take(12)),
                    tier = if (tier == "archived") "archived" else "pinned",
                    category = category.trim().ifEmpty { "preference" },
                    content = clean.take(400),
                    source = existing?.source ?: "user",
                    personaId = personaId ?: existing?.personaId,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
            _notice.value = "已保存记忆"
        }
    }

    fun toggleMemoryTier(memory: AgentMemoryEntity) {
        val next = if (memory.tier == "pinned") "archived" else "pinned"
        viewModelScope.launch {
            agentDao.upsertMemory(memory.copy(tier = next, updatedAt = Instant.now().toString()))
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            agentDao.deleteMemory(id)
        }
    }

    fun saveCustomSkill(
        existingId: String?,
        slug: String,
        name: String,
        description: String,
        promptBody: String,
    ) {
        val cleanSlug = slug.trim().removePrefix("/")
        val cleanName = name.trim()
        val cleanBody = promptBody.trim()
        if (cleanSlug.isEmpty() || cleanName.isEmpty() || cleanBody.isEmpty()) {
            _notice.value = "请填写技能指令、名称与内容"
            return
        }
        viewModelScope.launch {
            val now = Instant.now().toString()
            val existing = existingId?.let { agentDao.getSkillBySlug(cleanSlug) }
            agentDao.upsertSkill(
                AgentSkillEntity(
                    id = existingId ?: existing?.id ?: ("skill_" + UUID.randomUUID().toString().replace("-", "").take(10)),
                    slug = cleanSlug,
                    name = cleanName,
                    description = description.trim().ifEmpty { cleanName },
                    promptBody = cleanBody,
                    enabled = existing?.enabled ?: true,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
            _notice.value = "已保存自定义技能 /$cleanSlug"
        }
    }

    fun toggleSkillEnabled(skill: AgentSkillEntity) {
        viewModelScope.launch {
            agentDao.upsertSkill(skill.copy(enabled = !skill.enabled, updatedAt = Instant.now().toString()))
        }
    }

    suspend fun searchPersonaAvatars(query: String): List<Pair<String, String>> {
        val clean = extractPrimaryCharacterName(query)
        if (clean.isBlank()) return emptyList()
        val candidates = linkedMapOf<String, String>()
        val local = runCatching { app.characterRepository.observeCharacters().first() }.getOrElse { emptyList() }
        local.filter { item ->
            val ch = item.character
            ch.name.contains(clean, ignoreCase = true) || ch.nameCn.orEmpty().contains(clean, ignoreCase = true)
        }.forEach { item ->
            val label = item.character.nameCn?.takeIf(String::isNotBlank) ?: item.character.name
            val img = item.character.imageUrl?.takeIf(String::isNotBlank)
            if (!img.isNullOrBlank()) candidates.putIfAbsent(img, label)
        }
        if (candidates.size < 6) {
            val remote = withTimeoutOrNull(4_500L) {
                runCatching { app.characterRepository.searchBangumi(clean) }.getOrNull()
            }.orEmpty()
            remote.forEach { rc ->
                val img = rc.imageUrl?.takeIf(String::isNotBlank) ?: return@forEach
                candidates.putIfAbsent(img, rc.displayName)
            }
        }
        return candidates.entries.take(8).map { (url, label) -> label to url }
    }

    suspend fun importLocalPersonaAvatar(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(app.filesDir, "agent_persona_avatars").apply { mkdirs() }
            val ext = when (app.contentResolver.getType(uri)) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                else -> "jpg"
            }
            val dest = File(dir, "avatar_${UUID.randomUUID().toString().replace("-", "").take(12)}.$ext")
            app.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            Uri.fromFile(dest).toString()
        }.getOrNull()
    }

    fun deleteCustomSkill(skillId: String) {
        viewModelScope.launch {
            agentDao.deleteSkill(skillId)
        }
    }
}

internal fun AgentModelProfileEntity.toModelProfile() = AgentModelProfile(
    providerId = providerId,
    providerName = providerName,
    endpoint = endpoint,
    model = model,
    temperature = temperature,
)
