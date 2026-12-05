package com.animeow.app.data.agent.llm

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.analysis.AnimeAnalysisPreferences
import com.animeow.app.data.analysis.CustomModelKeyStore
import com.animeow.app.data.analysis.DEFAULT_ENDPOINT
import com.animeow.app.data.analysis.DEFAULT_MODEL
import com.animeow.app.data.analysis.customModelBaseUrl
import com.animeow.app.data.analysis.fixedCustomModelTemperature
import com.animeow.app.data.analysis.validateCustomModelApiKey
import com.animeow.app.data.remote.JsonHttpClient
import com.animeow.app.data.remote.RemoteHttpException
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.agentSettingsDataStore by preferencesDataStore(name = "agent_assistant_preferences")

data class AgentProviderPreset(
    val id: String,
    val name: String,
    val region: String,
    val endpoint: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val requiresKey: Boolean = true,
    val badge: String? = null,
    val helpNote: String = "",
)

data class AgentModelProfile(
    val providerId: String = "deepseek",
    val providerName: String = "DeepSeek",
    val endpoint: String = DEFAULT_ENDPOINT,
    val model: String = "deepseek-flash",
    val temperature: Float = 0.5f,
)

internal const val DEFAULT_AGENT_MAX_STEPS = 16

enum class AgentVisualStyle(val label: String) {
    FOLLOW_APP("跟随应用主题"),
    AURORA("极光玻璃"),
    INK_STUDIO("深夜书房"),
    PAPER("暖纸物语"),
}

data class AgentAppearance(
    val visualStyle: AgentVisualStyle = AgentVisualStyle.FOLLOW_APP,
    val showTurnUsageChip: Boolean = false,
    val roleplayThreeTrackLayout: Boolean = true,
) {
    companion object {
        private val styleKey = stringPreferencesKey("visualStyle")
        private val usageKey = booleanPreferencesKey("showTurnUsageChip")
        private val threeTrackKey = booleanPreferencesKey("roleplayThreeTrackLayout")

        internal fun read(prefs: Preferences) = AgentAppearance(
            visualStyle = AgentVisualStyle.entries.find { it.name == prefs[styleKey] }
                ?: AgentVisualStyle.FOLLOW_APP,
            showTurnUsageChip = prefs[usageKey] ?: false,
            roleplayThreeTrackLayout = prefs[threeTrackKey] ?: true,
        )

        internal fun write(prefs: MutablePreferences, appearance: AgentAppearance) {
            prefs[styleKey] = appearance.visualStyle.name
            prefs[usageKey] = appearance.showTurnUsageChip
            prefs[threeTrackKey] = appearance.roleplayThreeTrackLayout
        }
    }
}

data class AgentSettings(
    val initialized: Boolean = false,
    val activeProfile: AgentModelProfile = AgentModelProfile(),
    val defaultSpoilerShield: Boolean = true,
    val persona: AgentPersona = AgentPersona.DEFAULT,
    val customPersonaPrompt: String = "",
    val quickProgressDirectWrite: Boolean = false,
    val defaultWebSearch: Boolean = false,
    val activePersonaId: String? = null,
    val activeModelProfileId: String? = null,
    val maxSteps: Int = DEFAULT_AGENT_MAX_STEPS,
    val maxTurnTokens: Int = 120_000,
    val autoCompactTokens: Int = 80_000,
    val lastNoticeDismissedDate: String = "",
    val appearance: AgentAppearance = AgentAppearance(),
)

data class CheckStageResult(
    val stageName: String,
    val passed: Boolean,
    val latencyMs: Long,
    val summary: String,
    val technicalDetail: String? = null,
)

internal object AgentProviderCatalog {
    val modelRoleLabels: Map<String, String> = mapOf(
        "deepseek-flash" to "主力首选",
        "deepseek-v4-pro" to "复杂对照",
        "qwen3.8-flash" to "常用推荐",
        "qwen3.7-flash" to "轻量低价",
        "ZHIPU/GLM-5.3-Flash" to "托管低价",
        "qwen3.7-max" to "进阶",
        "glm-5.3-flash" to "常用推荐",
        "glm-5.3" to "进阶",
        "doubao-seed-2-1-lite-260915" to "批量优先",
        "hy3" to "低价补充",
        "step-3.7-flash" to "性价比",
        "gemini-3.8-flash" to "常用首选",
        "gemini-3.5-flash-lite" to "轻量查库",
        "google/gemini-3.8-flash" to "常用首选",
        "google/gemini-3.5-flash-lite" to "轻量查库",
        "minimax/minimax-m3.1-flash" to "低价网关",
        "stepfun/step-3.7-flash" to "低价网关",
        "mistral-large-4" to "中价备选",
    )

    val presets = listOf(
        AgentProviderPreset(
            id = "deepseek",
            name = "DeepSeek",
            region = "cn",
            endpoint = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-flash",
            suggestedModels = listOf("deepseek-flash", "deepseek-v4-pro"),
            badge = "主力推荐",
            helpNote = "国内直连稳定，首选基准模型 deepseek-flash（约 1M 上下文，高性价比且缓存命中价更低）；deepseek-v4-pro 适合复杂对照。",
        ),
        AgentProviderPreset(
            id = "dashscope",
            name = "阿里云百炼 (Qwen)",
            region = "cn",
            endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen3.8-flash",
            suggestedModels = listOf("qwen3.8-flash", "qwen3.7-flash", "ZHIPU/GLM-5.3-Flash", "qwen3.7-max"),
            badge = "国内首选",
            helpNote = "国内直连，OpenAI 兼容且支持工具调用：首选 qwen3.8-flash（约 1M），轻量短请求可选 qwen3.7-flash。",
        ),
        AgentProviderPreset(
            id = "zhipu",
            name = "智谱 AI (GLM)",
            region = "cn",
            endpoint = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-5.3-flash",
            suggestedModels = listOf("glm-5.3-flash", "glm-5.3"),
            badge = "高性价比",
            helpNote = "国内直连，优先推荐 glm-5.3-flash（工具调用与性价比兼顾）；直连请以拉取列表或控制台实际模型 ID 为准。",
        ),
        AgentProviderPreset(
            id = "siliconflow",
            name = "硅基流动",
            region = "cn",
            endpoint = "https://api.siliconflow.cn/v1",
            defaultModel = "deepseek-ai/DeepSeek-V4",
            suggestedModels = listOf(
                "deepseek-ai/DeepSeek-V4",
                "Qwen/Qwen3-235B-A22B",
                "zai-org/GLM-5.1",
                "moonshotai/Kimi-K2.6",
                "MiniMaxAI/MiniMax-M3",
            ),
            badge = "国内聚合",
            helpNote = "国内直连聚合平台，一个密钥调用多家开源模型；建议点「拉取模型列表」核对实时列表。",
        ),
        AgentProviderPreset(
            id = "volcengine",
            name = "火山方舟 (豆包)",
            region = "cn",
            endpoint = "https://ark.cn-beijing.volces.com/api/v3",
            defaultModel = "doubao-seed-2-1-lite-260915",
            suggestedModels = listOf("doubao-seed-2-1-lite-260915", "glm-5.3-flash", "doubao-seed-2.1-pro"),
            badge = "国内直连",
            helpNote = "国内直连，推荐豆包 Seed 2.1 Lite 或方舟托管 glm-5.3-flash；亦支持直接填写控制台推理接入点编号。",
        ),
        AgentProviderPreset(
            id = "hunyuan",
            name = "腾讯混元",
            region = "cn",
            endpoint = "https://api.hunyuan.cloud.tencent.com/v1",
            defaultModel = "hy3",
            suggestedModels = listOf("hy3", "hunyuan-turbos-latest", "hunyuan-t1-latest"),
            badge = "低价补充",
            helpNote = "国内直连，混元 Hy3（256K）；若使用旧版混元端点可选 hunyuan-turbos-latest。",
        ),
        AgentProviderPreset(
            id = "moonshot",
            name = "月之暗面 (Kimi)",
            region = "cn",
            endpoint = "https://api.moonshot.cn/v1",
            defaultModel = "kimi-k3",
            suggestedModels = listOf("kimi-k3", "kimi-k3.1-pro", "kimi-k2.5"),
            badge = "超长上下文",
            helpNote = "国内直连，擅长超长上下文；注意 kimi-k3.1-pro 单价偏高，日常整理建议优先选用 kimi-k3。",
        ),
        AgentProviderPreset(
            id = "minimax",
            name = "MiniMax",
            region = "cn",
            endpoint = "https://api.minimax.cn/v1",
            defaultModel = "MiniMax-M3",
            suggestedModels = listOf("MiniMax-M3", "MiniMax-M2.5"),
            helpNote = "国内直连，自然日常对话表现柔和；建议点「拉取模型列表」核对账号可用模型。",
        ),
        AgentProviderPreset(
            id = "stepfun",
            name = "阶跃星辰 (StepFun)",
            region = "cn",
            endpoint = "https://api.stepfun.com/v1",
            defaultModel = "step-3.7-flash",
            suggestedModels = listOf("step-3.7-flash", "step-2-16k"),
            helpNote = "国内直连，推荐 step-3.7-flash（256K，性价比好）。",
        ),
        AgentProviderPreset(
            id = "qianfan",
            name = "百度千帆 V2",
            region = "cn",
            endpoint = "https://qianfan.baidubce.com/v2",
            defaultModel = "ernie-4.0",
            suggestedModels = listOf("ernie-4.0", "ernie-3.5-8k"),
            helpNote = "国内直连，百度千帆 V2 标准兼容接口，支持调用平台托管模型。",
        ),
        AgentProviderPreset(
            id = "gemini",
            name = "Google Gemini",
            region = "global",
            endpoint = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "gemini-3.8-flash",
            suggestedModels = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"),
            badge = "需海外网络",
            helpNote = "国内需代理；首选 gemini-3.8-flash（约 1M），轻量查库选 gemini-3.5-flash-lite。",
        ),
        AgentProviderPreset(
            id = "openrouter",
            name = "OpenRouter",
            region = "global",
            endpoint = "https://openrouter.ai/api/v1",
            defaultModel = "google/gemini-3.8-flash",
            suggestedModels = listOf(
                "google/gemini-3.8-flash",
                "google/gemini-3.5-flash-lite",
                "minimax/minimax-m3.1-flash",
                "stepfun/step-3.7-flash",
                "deepseek/deepseek-v4",
            ),
            badge = "全球聚合",
            helpNote = "海外聚合网关（国内建议配合代理），推荐栏均为实测可稳定调用工具的型号。",
        ),
        AgentProviderPreset(
            id = "openai",
            name = "OpenAI",
            region = "global",
            endpoint = "https://api.openai.com/v1",
            defaultModel = "gpt-chat-latest",
            suggestedModels = listOf("gpt-chat-latest"),
            badge = "需海外网络",
            helpNote = "国内无法直连，需海外网络或改用中转站；使用第三方中转请选「自定义 / 中转服务」。",
        ),
        AgentProviderPreset(
            id = "mistral",
            name = "Mistral AI",
            region = "global",
            endpoint = "https://api.mistral.ai/v1",
            defaultModel = "mistral-large-4",
            suggestedModels = listOf("mistral-large-4", "mistral-medium-latest", "mistral-small-latest"),
            badge = "海外中价",
            helpNote = "海外服务，mistral-large-4 支持标准函数调用，可作海外备选。",
        ),
        AgentProviderPreset(
            id = "xai",
            name = "xAI (Grok)",
            region = "global",
            endpoint = "https://api.x.ai/v1",
            defaultModel = "grok-4.7",
            suggestedModels = listOf("grok-4.7", "grok-4.6"),
            badge = "需海外网络",
            helpNote = "国内需代理；日常高频追番整理建议优先使用国内直连 Flash 系列控制成本。",
        ),
        AgentProviderPreset(
            id = "groq",
            name = "Groq (极速推理)",
            region = "global",
            endpoint = "https://api.groq.com/openai/v1",
            defaultModel = "openai/gpt-oss-120b",
            suggestedModels = listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b"),
            badge = "需海外网络",
            helpNote = "国内需代理；极速推理，吐字延迟低，适合快速聊番与实时查询。",
        ),
        AgentProviderPreset(
            id = "custom",
            name = "自定义 / 中转服务",
            region = "custom",
            endpoint = "",
            defaultModel = "",
            suggestedModels = emptyList(),
            badge = "任意兼容",
            helpNote = "兼容任何 OpenAI 格式的第三方中转站，支持自动清洗末尾路径。",
        ),
    )

    fun presetForEndpoint(endpoint: String): AgentProviderPreset {
        val base = runCatching { customModelBaseUrl(endpoint) }.getOrNull() ?: return presets.last()
        return presets.firstOrNull { it.endpoint.isNotEmpty() && customModelBaseUrl(it.endpoint) == base }
            ?: presets.last()
    }

    fun presetById(id: String): AgentProviderPreset {
        val normalized = if (id == "ark") "volcengine" else id
        return presets.firstOrNull { it.id == normalized } ?: presets.last()
    }

    fun isNonChatModel(modelId: String): Boolean {
        val lower = modelId.lowercase()
        return listOf("embedding", "embed", "whisper", "tts", "dall-e", "rerank", "moderation", "audio-")
            .any { it in lower }
    }
}

internal class AgentSettingsPreferences(private val context: Context) {
    private val appContext = context.applicationContext
    private val dataStore = appContext.agentSettingsDataStore
    private val keyStore = CustomModelKeyStore(appContext)
    private val analysisPreferences = AnimeAnalysisPreferences(appContext)

    val settings: Flow<AgentSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { prefs ->
            val initialized = prefs[Keys.INITIALIZED] ?: false
            val endpoint = prefs[Keys.ENDPOINT] ?: DEFAULT_ENDPOINT
            val preset = AgentProviderCatalog.presetForEndpoint(endpoint)
            val providerId = prefs[Keys.PROVIDER_ID] ?: preset.id
            val providerName = prefs[Keys.PROVIDER_NAME] ?: preset.name
            AgentSettings(
                initialized = initialized,
                activeProfile = AgentModelProfile(
                    providerId = providerId,
                    providerName = providerName,
                    endpoint = endpoint,
                    model = prefs[Keys.MODEL] ?: DEFAULT_MODEL,
                    temperature = (prefs[Keys.TEMPERATURE] ?: 0.7f).coerceIn(0f, 2f),
                ),
                defaultSpoilerShield = prefs[Keys.DEFAULT_SPOILER_SHIELD] ?: true,
                persona = AgentPersona.fromStorage(prefs[Keys.PERSONA]),
                customPersonaPrompt = prefs[Keys.CUSTOM_PERSONA].orEmpty(),
                quickProgressDirectWrite = prefs[Keys.QUICK_PROGRESS_DIRECT_WRITE] ?: false,
                defaultWebSearch = prefs[Keys.DEFAULT_WEB_SEARCH] ?: false,
                activePersonaId = prefs[Keys.ACTIVE_PERSONA_ID],
                activeModelProfileId = prefs[Keys.ACTIVE_MODEL_PROFILE_ID],
                maxSteps = (prefs[Keys.MAX_STEPS] ?: DEFAULT_AGENT_MAX_STEPS).coerceIn(2, 20),
                maxTurnTokens = (prefs[Keys.MAX_TURN_TOKENS] ?: 120_000).coerceIn(20_000, 400_000),
                autoCompactTokens = (prefs[Keys.AUTO_COMPACT_TOKENS] ?: 80_000).coerceIn(16_000, 256_000),
                lastNoticeDismissedDate = prefs[Keys.LAST_NOTICE_DISMISSED_DATE].orEmpty(),
                appearance = AgentAppearance.read(prefs),
            )
        }

    /** Smoothly inherits existing AnimeAnalysisPreferences endpoint/model/key on first launch. */
    suspend fun ensureInitializedAndSnapshot(): AgentSettings {
        val current = settings.first()
        if (current.initialized) return current
        val legacy = analysisPreferences.snapshot()
        val preset = AgentProviderCatalog.presetForEndpoint(legacy.endpoint)
        val migrated = AgentSettings(
            initialized = true,
            activeProfile = AgentModelProfile(
                providerId = preset.id,
                providerName = preset.name,
                endpoint = legacy.endpoint.ifBlank { DEFAULT_ENDPOINT },
                model = legacy.model.ifBlank { DEFAULT_MODEL },
                temperature = legacy.temperature.coerceIn(0f, 2f),
            ),
            defaultSpoilerShield = true,
            persona = AgentPersona.DEFAULT,
            customPersonaPrompt = "",
            lastNoticeDismissedDate = current.lastNoticeDismissedDate,
            appearance = current.appearance,
        )
        save(migrated)
        return migrated
    }

    suspend fun save(settings: AgentSettings) {
        val cleanEndpoint = settings.activeProfile.endpoint.trim()
        val preset = AgentProviderCatalog.presetForEndpoint(cleanEndpoint)
        dataStore.edit { prefs ->
            prefs[Keys.INITIALIZED] = true
            prefs[Keys.PROVIDER_ID] = settings.activeProfile.providerId.ifBlank { preset.id }
            prefs[Keys.PROVIDER_NAME] = settings.activeProfile.providerName.ifBlank { preset.name }
            prefs[Keys.ENDPOINT] = cleanEndpoint
            prefs[Keys.MODEL] = settings.activeProfile.model.trim()
            prefs[Keys.TEMPERATURE] = settings.activeProfile.temperature.coerceIn(0f, 2f)
            prefs[Keys.DEFAULT_SPOILER_SHIELD] = settings.defaultSpoilerShield
            prefs[Keys.PERSONA] = settings.persona.storageKey
            prefs[Keys.CUSTOM_PERSONA] = settings.customPersonaPrompt.trim()
            prefs[Keys.QUICK_PROGRESS_DIRECT_WRITE] = settings.quickProgressDirectWrite
            prefs[Keys.DEFAULT_WEB_SEARCH] = settings.defaultWebSearch
            if (settings.activePersonaId.isNullOrBlank()) {
                prefs.remove(Keys.ACTIVE_PERSONA_ID)
            } else {
                prefs[Keys.ACTIVE_PERSONA_ID] = settings.activePersonaId.trim()
            }
            if (settings.activeModelProfileId.isNullOrBlank()) {
                prefs.remove(Keys.ACTIVE_MODEL_PROFILE_ID)
            } else {
                prefs[Keys.ACTIVE_MODEL_PROFILE_ID] = settings.activeModelProfileId.trim()
            }
            prefs[Keys.MAX_STEPS] = settings.maxSteps.coerceIn(2, 20)
            prefs[Keys.MAX_TURN_TOKENS] = settings.maxTurnTokens.coerceIn(20_000, 400_000)
            prefs[Keys.AUTO_COMPACT_TOKENS] = settings.autoCompactTokens.coerceIn(16_000, 256_000)
            if (settings.lastNoticeDismissedDate.isNotBlank()) {
                prefs[Keys.LAST_NOTICE_DISMISSED_DATE] = settings.lastNoticeDismissedDate
            }
        }
    }

    suspend fun updateAppearance(transform: (AgentAppearance) -> AgentAppearance) {
        dataStore.edit { prefs -> AgentAppearance.write(prefs, transform(AgentAppearance.read(prefs))) }
    }

    suspend fun dismissDailyNoticeForToday(today: String = java.time.LocalDate.now().toString()) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_NOTICE_DISMISSED_DATE] = today
        }
    }

    suspend fun loadLastActiveSessionId(): Long? =
        dataStore.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .first()[Keys.LAST_ACTIVE_SESSION_ID]

    suspend fun saveLastActiveSessionId(sessionId: Long?) {
        dataStore.edit { prefs ->
            if (sessionId == null || sessionId <= 0L) {
                prefs.remove(Keys.LAST_ACTIVE_SESSION_ID)
            } else {
                prefs[Keys.LAST_ACTIVE_SESSION_ID] = sessionId
            }
        }
    }

    suspend fun loadInputDraft(sessionId: Long?): String {
        val raw = dataStore.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .first()[Keys.INPUT_DRAFTS_JSON]
            .orEmpty()
        if (raw.isBlank()) return ""
        val key = sessionId?.toString() ?: "_default"
        return runCatching { JSONObject(raw).optString(key, "") }.getOrDefault("")
    }

    suspend fun saveInputDraft(sessionId: Long?, text: String) {
        val key = sessionId?.toString() ?: "_default"
        dataStore.edit { prefs ->
            val obj = runCatching { JSONObject(prefs[Keys.INPUT_DRAFTS_JSON].orEmpty()) }
                .getOrElse { JSONObject() }
            if (text.isEmpty()) {
                obj.remove(key)
            } else {
                obj.put(key, text.take(8_000))
                while (obj.length() > 20) {
                    val firstKey = obj.keys().asSequence().firstOrNull { it != key } ?: break
                    obj.remove(firstKey)
                }
            }
            if (obj.length() == 0) {
                prefs.remove(Keys.INPUT_DRAFTS_JSON)
            } else {
                prefs[Keys.INPUT_DRAFTS_JSON] = obj.toString()
            }
        }
    }

    fun loadApiKey(endpoint: String): String =
        runCatching { keyStore.load(endpoint) }.getOrDefault("")

    fun saveApiKey(endpoint: String, apiKey: String, remember: Boolean) {
        keyStore.save(endpoint, apiKey, remember)
    }

    fun effectiveTemperature(profile: AgentModelProfile): Float =
        fixedCustomModelTemperature(profile.endpoint, profile.model) ?: profile.temperature.coerceIn(0f, 2f)

    suspend fun fetchModels(endpoint: String, apiKey: String): List<String> {
        val base = customModelBaseUrl(endpoint)
        val cleanKey = validateCustomModelApiKey(apiKey)
        val client = JsonHttpClient(connectTimeoutMs = 12_000, readTimeoutMs = 20_000)
        val headers = buildMap {
            put("Accept", "application/json")
            cleanKey.takeIf(String::isNotEmpty)?.let { put("Authorization", "Bearer $it") }
        }
        val response = try {
            client.get("$base/models", headers)
        } catch (error: RemoteHttpException) {
            val classified = classifyLlmHttpError(error.statusCode, error.responseBody, cleanKey)
            throw IllegalStateException(classified.userMessage)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException(classifyTransportError(error, cleanKey).userMessage)
        }
        val data = JSONObject(response).optJSONArray("data")
            ?: error("服务未返回模型列表，可手动填写模型名")
        val preset = AgentProviderCatalog.presetForEndpoint(base)
        val recommendedRank = preset.suggestedModels.withIndex().associate { it.value.lowercase() to it.index }
        val models = (0 until data.length()).mapNotNull { index ->
            data.optJSONObject(index)?.optString("id")?.trim()?.takeIf {
                it.isNotEmpty() && !AgentProviderCatalog.isNonChatModel(it)
            }
        }.distinct().sortedWith(
            compareBy<String>(
                { recommendedRank[it.lowercase()] ?: Int.MAX_VALUE },
                { it.lowercase() },
            ),
        )
        require(models.isNotEmpty()) { "未获取到可用对话模型，请检查权限或手动填写模型名" }
        return models
    }

    suspend fun runThreeStageCheck(
        profile: AgentModelProfile,
        apiKey: String,
        onProgress: (List<CheckStageResult>) -> Unit = {},
    ): List<CheckStageResult> {
        val results = mutableListOf<CheckStageResult>()
        val base = runCatching { customModelBaseUrl(profile.endpoint) }.getOrElse { error ->
            return listOf(
                CheckStageResult("1. 接口连通与鉴权", false, 0, error.message ?: "接口地址格式不正确"),
            )
        }
        val cleanKey = runCatching { validateCustomModelApiKey(apiKey) }.getOrElse { error ->
            return listOf(
                CheckStageResult("1. 接口连通与鉴权", false, 0, error.message ?: "API Key 格式不正确"),
            )
        }
        val sseClient = LlmSseClient()
        val cleanModel = profile.model.trim()
        if (cleanModel.isEmpty()) {
            return listOf(CheckStageResult("1. 接口连通与鉴权", false, 0, "请先填写或选择模型名"))
        }

        // Stage 1: Auth / Basic Reachability
        val s1Start = System.nanoTime()
        val s1 = runCatching {
            val client = JsonHttpClient(connectTimeoutMs = 10_000, readTimeoutMs = 15_000)
            val headers = buildMap {
                put("Accept", "application/json")
                cleanKey.takeIf(String::isNotEmpty)?.let { put("Authorization", "Bearer $it") }
            }
            try {
                client.get("$base/models", headers)
                "已连接服务并验证密钥"
            } catch (e: RemoteHttpException) {
                if (e.statusCode == 404 || e.statusCode == 405) {
                    // Some relays disable /models; fall back to non-stream minimal completion.
                    val body = JSONObject()
                        .put("model", cleanModel)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "OK")))
                        .put("max_tokens", 8)
                        .put("stream", false)
                    client.post("$base/chat/completions", body.toString(), headers)
                    "模型接口可正常响应"
                } else {
                    throw e
                }
            }
        }
        val s1Ms = (System.nanoTime() - s1Start) / 1_000_000
        if (s1.isFailure) {
            val err = s1.exceptionOrNull()!!
            val msg = when (err) {
                is RemoteHttpException -> classifyLlmHttpError(err.statusCode, err.responseBody, cleanKey).userMessage
                is IllegalArgumentException -> err.message ?: "请求参数格式不正确"
                else -> classifyTransportError(err as? Exception ?: Exception(err), cleanKey).userMessage
            }
            results += CheckStageResult("1. 接口连通与鉴权", false, s1Ms, msg, redactSensitiveText(err.message.orEmpty(), listOf(cleanKey)))
            return results
        }
        results += CheckStageResult("1. 接口连通与鉴权", true, s1Ms, s1.getOrNull() ?: "通过")
        onProgress(results.toList())

        // Stage 2: SSE Streaming
        val s2Start = System.nanoTime()
        val s2Messages = JSONArray().put(JSONObject().put("role", "user").put("content", "请只回复 OK"))
        val s2Result = sseClient.streamChatCompletion(
            endpoint = base,
            apiKey = apiKey,
            model = cleanModel,
            messages = s2Messages,
            tools = null,
            temperature = effectiveTemperature(profile),
            maxTokens = 16,
            onDelta = { _, _ -> },
        )
        val s2Ms = (System.nanoTime() - s2Start) / 1_000_000
        when (s2Result) {
            is LlmStreamOutcome.Success -> {
                results += CheckStageResult(
                    "2. 流式响应",
                    true,
                    s2Ms,
                    "流式输出正常（已接收完整结束信号）",
                )
            }
            is LlmStreamOutcome.Failure -> {
                results += CheckStageResult(
                    "2. 流式响应",
                    false,
                    s2Ms,
                    s2Result.error.userMessage,
                    s2Result.error.technicalDetail,
                )
                return results
            }
        }

        // Stage 3: Tool Calling Support
        onProgress(results.toList())
        val s3Start = System.nanoTime()
        val pingTool = JSONArray().put(
            JSONObject()
                .put("type", "function")
                .put(
                    "function",
                    JSONObject()
                        .put("name", "ping_library")
                        .put("description", "Check whether tool definitions are accepted")
                        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject())),
                ),
        )
        val s3Messages = JSONArray().put(JSONObject().put("role", "user").put("content", "只回复 OK，不需要调用工具"))
        val s3Result = sseClient.streamChatCompletion(
            endpoint = base,
            apiKey = apiKey,
            model = cleanModel,
            messages = s3Messages,
            tools = pingTool,
            temperature = effectiveTemperature(profile),
            maxTokens = 24,
            onDelta = { _, _ -> },
        )
        val s3Ms = (System.nanoTime() - s3Start) / 1_000_000
        when (s3Result) {
            is LlmStreamOutcome.Success -> {
                results += CheckStageResult("3. 工具调用能力", true, s3Ms, "支持工具调用协议，可用于查库与伴看")
            }
            is LlmStreamOutcome.Failure -> {
                results += CheckStageResult(
                    "3. 工具调用能力",
                    false,
                    s3Ms,
                    s3Result.error.userMessage,
                    s3Result.error.technicalDetail,
                )
            }
        }
        return results
    }

    private object Keys {
        val INITIALIZED = booleanPreferencesKey("initialized")
        val PROVIDER_ID = stringPreferencesKey("provider_id")
        val PROVIDER_NAME = stringPreferencesKey("provider_name")
        val ENDPOINT = stringPreferencesKey("endpoint")
        val MODEL = stringPreferencesKey("model")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val DEFAULT_SPOILER_SHIELD = booleanPreferencesKey("default_spoiler_shield")
        val PERSONA = stringPreferencesKey("persona")
        val CUSTOM_PERSONA = stringPreferencesKey("custom_persona")
        val QUICK_PROGRESS_DIRECT_WRITE = booleanPreferencesKey("quick_progress_direct_write")
        val DEFAULT_WEB_SEARCH = booleanPreferencesKey("default_web_search")
        val ACTIVE_PERSONA_ID = stringPreferencesKey("active_persona_id")
        val ACTIVE_MODEL_PROFILE_ID = stringPreferencesKey("active_model_profile_id")
        val MAX_STEPS = intPreferencesKey("max_steps")
        val MAX_TURN_TOKENS = intPreferencesKey("max_turn_tokens")
        val AUTO_COMPACT_TOKENS = intPreferencesKey("auto_compact_tokens")
        val LAST_NOTICE_DISMISSED_DATE = stringPreferencesKey("last_notice_dismissed_date")
        val INPUT_DRAFTS_JSON = stringPreferencesKey("input_drafts_json")
        val LAST_ACTIVE_SESSION_ID = androidx.datastore.preferences.core.longPreferencesKey("last_active_session_id")
    }
}

internal fun endpointHostOnly(endpoint: String): String =
    runCatching { URI(endpoint.trim()).host.orEmpty() }.getOrDefault("")
