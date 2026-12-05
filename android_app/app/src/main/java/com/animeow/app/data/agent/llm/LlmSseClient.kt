package com.animeow.app.data.agent.llm

import com.animeow.app.BuildConfig
import com.animeow.app.data.agent.model.AgentErrorCategory
import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import com.animeow.app.data.analysis.validateCustomModelApiKey
import com.animeow.app.util.userSafeErrorMessage
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal data class LlmClassifiedError(
    val category: AgentErrorCategory,
    val statusCode: Int?,
    val userMessage: String,
    val technicalDetail: String,
)

internal sealed interface LlmStreamOutcome {
    data class Success(
        val content: String,
        val reasoningContent: String,
        val toolCalls: List<ToolCallRecord>,
        val finishReason: String?,
        val usage: TokenUsage?,
        val webCitations: List<WebSourceCitation> = emptyList(),
    ) : LlmStreamOutcome

    data class Failure(
        val error: LlmClassifiedError,
        val partialContent: String = "",
        val partialReasoning: String = "",
    ) : LlmStreamOutcome
}

internal class LlmSseClient(
    connectTimeoutMs: Int = 15_000,
    readTimeoutMs: Int = 45_000,
    private val firstPacketTimeoutMs: Long = 35_000L,
) {
    private val http = baseHttp.newBuilder()
        .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .build()

    suspend fun streamChatCompletion(
        endpoint: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        temperature: Float,
        maxTokens: Int? = null,
        webSearchMode: NativeWebSearchMode = NativeWebSearchMode.NONE,
        onDelta: (contentDelta: String, reasoningDelta: String) -> Unit,
    ): LlmStreamOutcome {
        val cleanKey = try {
            validateCustomModelApiKey(apiKey)
        } catch (err: IllegalArgumentException) {
            return LlmStreamOutcome.Failure(
                LlmClassifiedError(
                    category = AgentErrorCategory.AUTH,
                    statusCode = null,
                    userMessage = err.message ?: "API Key 格式不正确",
                    technicalDetail = "INVALID_API_KEY_FORMAT",
                ),
            )
        }
        val url = endpoint.trimEnd('/') + "/chat/completions"
        val firstAttempt = executeOnce(
            url = url,
            apiKey = cleanKey,
            model = model,
            messages = messages,
            tools = tools,
            temperature = temperature,
            maxTokens = maxTokens,
            webSearchMode = webSearchMode,
            includeStreamUsage = true,
            onDelta = onDelta,
        )
        // Some OpenAI-compatible gateways reject stream_options with 400; retry once without it.
        if (firstAttempt is LlmStreamOutcome.Failure &&
            firstAttempt.error.statusCode == 400 &&
            firstAttempt.error.technicalDetail.contains("stream_options", ignoreCase = true)
        ) {
            return executeOnce(
                url = url,
                apiKey = cleanKey,
                model = model,
                messages = messages,
                tools = tools,
                temperature = temperature,
                maxTokens = maxTokens,
                webSearchMode = webSearchMode,
                includeStreamUsage = false,
                onDelta = onDelta,
            )
        }
        return firstAttempt
    }

    private suspend fun executeOnce(
        url: String,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        temperature: Float,
        maxTokens: Int?,
        webSearchMode: NativeWebSearchMode,
        includeStreamUsage: Boolean,
        onDelta: (contentDelta: String, reasoningDelta: String) -> Unit,
    ): LlmStreamOutcome = coroutineScope {
        val effectiveModel = if (webSearchMode == NativeWebSearchMode.OPENROUTER_ONLINE &&
            !model.endsWith(":online", ignoreCase = true)
        ) {
            "$model:online"
        } else {
            model
        }
        val effectiveTools = JSONArray().apply {
            if (tools != null) {
                for (i in 0 until tools.length()) {
                    put(tools.get(i))
                }
            }
            when (webSearchMode) {
                NativeWebSearchMode.ZHIPU_WEB_SEARCH -> put(
                    JSONObject()
                        .put("type", "web_search")
                        .put("web_search", JSONObject().put("enable", true).put("search_result", true)),
                )
                NativeWebSearchMode.MOONSHOT_BUILTIN -> put(
                    JSONObject()
                        .put("type", "builtin_function")
                        .put("function", JSONObject().put("name", $$"$web_search")),
                )
                else -> {}
            }
        }
        val body = JSONObject().apply {
            put("model", effectiveModel)
            put("messages", messages)
            put("stream", true)
            put("temperature", temperature.toDouble())
            if (includeStreamUsage) {
                put("stream_options", JSONObject().put("include_usage", true))
            }
            if (maxTokens != null) {
                put("max_tokens", maxTokens)
            }
            if (effectiveTools.length() > 0) {
                put("tools", effectiveTools)
                put("tool_choice", "auto")
            }
            if (webSearchMode == NativeWebSearchMode.DASHSCOPE_ENABLE_SEARCH) {
                put("enable_search", true)
                put("search_options", JSONObject().put("enable_source", true).put("enable_citation", true))
            }
        }.toString()

        val firstPacket = CompletableDeferred<Unit>()
        val exchange = async(Dispatchers.IO) {
            try {
                readResponse(url, apiKey, body, firstPacket, onDelta)
            } finally {
                firstPacket.complete(Unit)
            }
        }
        if (withTimeoutOrNull(firstPacketTimeoutMs) { firstPacket.await() } == null) {
            exchange.cancel()
            LlmStreamOutcome.Failure(
                LlmClassifiedError(
                    category = AgentErrorCategory.TIMEOUT,
                    statusCode = null,
                    userMessage = "等待模型开始回复超时，请稍后重试",
                    technicalDetail = "FIRST_PACKET_TIMEOUT",
                ),
            )
        } else exchange.await()
    }

    private suspend fun readResponse(
        url: String,
        apiKey: String,
        body: String,
        firstPacket: CompletableDeferred<Unit>,
        onDelta: (String, String) -> Unit,
    ): LlmStreamOutcome = suspendCancellableCoroutine { continuation ->
        try {
            val request = Request.Builder()
                .url(url)
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "text/event-stream")
                .header("User-Agent", "xunlys7930/AniMeow/${BuildConfig.VERSION_NAME} (+https://github.com/xunlys7930/AniMeow)")
                .header("Authorization", "Bearer $apiKey")
                .build()
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            if (!continuation.isActive) return@suspendCancellableCoroutine

            val assembler = SseFrameAssembler()
            val emitDelta: (String, String) -> Unit = { content, reasoning ->
                if (continuation.isActive) onDelta(content, reasoning)
            }
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.peekBody(6_000).string().take(1_500)
                    val classified = classifyLlmHttpError(response.code, errorBody, apiKey)
                    if (continuation.isActive) continuation.resume(LlmStreamOutcome.Failure(classified))
                    return@suspendCancellableCoroutine
                }

                val responseBody = checkNotNull(response.body)
                if (response.header("Content-Type").orEmpty().contains("application/json", ignoreCase = true)) {
                    responseBody.source().request(1)
                    firstPacket.complete(Unit)
                    assembler.ingestDataLine(responseBody.string(), emitDelta)
                    assembler.ingestDataLine("[DONE]", emitDelta)
                } else {
                    responseBody.charStream().buffered().use { reader ->
                        val dataLines = StringBuilder()
                        fun emitFrame(): Boolean {
                            if (dataLines.isEmpty() || !continuation.isActive) return false
                            val frame = dataLines.toString()
                            dataLines.setLength(0)
                            firstPacket.complete(Unit)
                            assembler.ingestDataLine(frame, emitDelta)
                            return frame.trim() == "[DONE]"
                        }
                        while (continuation.isActive) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) {
                                if (emitFrame()) break
                            } else if (line.startsWith("data:")) {
                                if (dataLines.isNotEmpty()) dataLines.append('\n')
                                dataLines.append(line.removePrefix("data:").trimStart())
                            }
                        }
                        emitFrame()
                    }
                }
            }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            when (val result = assembler.finalize()) {
                is SseAssembleOutcome.Complete -> continuation.resume(
                    LlmStreamOutcome.Success(
                        content = result.content,
                        reasoningContent = result.reasoningContent,
                        toolCalls = result.toolCalls,
                        finishReason = result.finishReason,
                        usage = result.usage,
                        webCitations = result.webCitations,
                    ),
                )
                is SseAssembleOutcome.StreamInterrupted -> continuation.resume(
                    LlmStreamOutcome.Failure(
                        error = LlmClassifiedError(
                            category = AgentErrorCategory.STREAM_INTERRUPTED,
                            statusCode = null,
                            userMessage = "回复流式传输意外中断，未完成的内容不会执行任何操作，请重试",
                            technicalDetail = result.reason,
                        ),
                        partialContent = result.partialContent,
                        partialReasoning = result.partialReasoning,
                    ),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (continuation.isActive) {
                val classified = classifyTransportError(error, apiKey)
                val withStage = if (error is SocketTimeoutException && firstPacket.isCompleted) {
                    classified.copy(userMessage = "回复中途长时间没有更新，请重试", technicalDetail = "STREAM_IDLE_TIMEOUT")
                } else classified
                continuation.resume(LlmStreamOutcome.Failure(withStage))
            }
        }
    }

    private companion object {
        val baseHttp = OkHttpClient.Builder()
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

internal fun classifyLlmHttpError(
    statusCode: Int,
    rawBody: String,
    apiKey: String,
): LlmClassifiedError {
    val safeBody = redactSensitiveText(rawBody, listOf(apiKey))
    val lower = safeBody.lowercase()
    val extractedMsg = extractApiErrorMessage(safeBody)

    if (statusCode == 400) {
        if ("thought_signature" in lower) {
            return LlmClassifiedError(
                category = AgentErrorCategory.THOUGHT_SIGNATURE_MISSING,
                statusCode = 400,
                userMessage = "当前对话缺少模型推理签名，请新开一个对话后重试",
                technicalDetail = "HTTP 400 · thought_signature missing: ${safeBody.take(400)}",
            )
        }
        if ("tool_call_id" in lower || "role 'tool'" in lower || "role \"tool\"" in lower || "must be a response to a preceeding" in lower) {
            return LlmClassifiedError(
                category = AgentErrorCategory.MESSAGE_SEQUENCE,
                statusCode = 400,
                userMessage = "历史消息中的工具记录格式不匹配，建议新开对话后重试",
                technicalDetail = "HTTP 400 · message sequence: ${safeBody.take(400)}",
            )
        }
        if ("tool" in lower && ("not support" in lower || "unsupported" in lower || "unrecognized" in lower)) {
            return LlmClassifiedError(
                category = AgentErrorCategory.TOOLS_UNSUPPORTED,
                statusCode = 400,
                userMessage = "当前所选模型暂不支持工具调用，请在模型设置中更换支持工具的对话模型",
                technicalDetail = "HTTP 400 · tools unsupported: ${safeBody.take(400)}",
            )
        }
    }

    val (category, fallback) = when (statusCode) {
        401, 403 -> AgentErrorCategory.AUTH to "模型密钥无效或无权限，请检查模型设置中的 API Key"
        404 -> AgentErrorCategory.NOT_FOUND to "找不到对应的模型或接口，请核对模型名与接口地址"
        429 -> AgentErrorCategory.RATE_LIMIT to "请求过于频繁或账号额度不足，请稍后再试"
        in 500..599 -> AgentErrorCategory.SERVER to "模型服务商暂时繁忙，请稍后再试"
        else -> AgentErrorCategory.UNKNOWN to "模型请求未成功，请检查配置后重试"
    }
    val userMsg = if (extractedMsg.isNotBlank()) {
        userSafeErrorMessage(extractedMsg, fallback)
    } else {
        fallback
    }
    return LlmClassifiedError(
        category = category,
        statusCode = statusCode,
        userMessage = "$userMsg（状态码 $statusCode）",
        technicalDetail = "HTTP $statusCode · ${safeBody.take(500)}",
    )
}

internal fun classifyTransportError(error: Exception, apiKey: String): LlmClassifiedError {
    val safeDetail = redactSensitiveText(error.message.orEmpty(), listOf(apiKey))
    return when (error) {
        is SocketTimeoutException -> LlmClassifiedError(
            category = AgentErrorCategory.TIMEOUT,
            statusCode = null,
            userMessage = "等待模型响应超时，请检查网络或稍后重试",
            technicalDetail = "SocketTimeoutException: $safeDetail",
        )
        is UnknownHostException -> LlmClassifiedError(
            category = AgentErrorCategory.NETWORK,
            statusCode = null,
            userMessage = "无法解析模型服务地址，请检查网络连接",
            technicalDetail = "UnknownHostException: $safeDetail",
        )
        is SSLException -> LlmClassifiedError(
            category = AgentErrorCategory.NETWORK,
            statusCode = null,
            userMessage = "无法建立安全连接，请检查网络环境与系统时间",
            technicalDetail = "SSLException: $safeDetail",
        )
        else -> LlmClassifiedError(
            category = AgentErrorCategory.NETWORK,
            statusCode = null,
            userMessage = "网络连接异常，请稍后重试",
            technicalDetail = "${error::class.java.simpleName}: $safeDetail",
        )
    }
}

internal fun redactSensitiveText(text: String, secrets: List<String>): String {
    var result = text
    secrets.map(String::trim).filter { it.length >= 6 }.forEach { secret ->
        result = result.replace(secret, "[已隐藏]")
    }
    result = result.replace(Regex("(?i)(Authorization\\s+value:\\s*)([\\s\\S]+)"), "$1[已隐藏]")
    result = result.replace(Regex("(?i)(Bearer\\s+)([^\\r\\n]+)"), "$1[已隐藏]")
    result = result.replace(Regex("sk-[A-Za-z0-9]{10,}"), "[已隐藏]")
    return result
}

private fun extractApiErrorMessage(body: String): String = runCatching {
    val root = JSONObject(body)
    val err = root.optJSONObject("error")
    err?.optString("message")?.takeIf(String::isNotBlank)
        ?: root.optString("message").takeIf(String::isNotBlank)
        ?: ""
}.getOrDefault("")
