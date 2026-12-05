package com.animeow.app.data.agent.tools

import com.animeow.app.data.agent.llm.WebSourceCitation
import com.animeow.app.data.agent.llm.buildDeepSeekToolEndpoint
import com.animeow.app.data.agent.llm.redactSensitiveText
import com.animeow.app.data.analysis.validateCustomModelApiKey
import com.animeow.app.data.agent.llm.validatePublicFetchUrl
import com.animeow.app.data.agent.llm.wrapUntrustedWebOutput
import com.animeow.app.data.remote.JsonHttpClient
import com.animeow.app.data.remote.RemoteHttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class DeepSeekWebSearchTool : AgentTool {
    override val name = "web_search"
    override val statusHint = "正在全网检索最新资讯…"
    override val isParallelSafeReadOnly = true
    override val description = "使用 DeepSeek 官方联网搜索获取最新公开网页结果并返回来源引用。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "搜索关键词"))
                .put("count", JSONObject().put("type", "integer").put("description", "返回条数 1..10，默认 5")),
        )
        .put("required", JSONArray().put("query"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return ToolExecutionResult.validationError("联网搜索需要提供非空关键词 query")
        val count = args.optInt("count", 5).coerceIn(1, 10)
        val key = runCatching { validateCustomModelApiKey(ctx.apiKey) }.getOrElse {
            return ToolExecutionResult.validationError(it.message ?: "API Key 格式不正确")
        }
        if (key.isEmpty() || ctx.endpoint.isBlank()) {
            return ToolExecutionResult.validationError("当前模型未配置接口地址或 API Key，无法调用联网搜索")
        }

        val url = runCatching { buildDeepSeekToolEndpoint(ctx.endpoint, "search") }.getOrElse {
            return ToolExecutionResult.validationError(it.message ?: "接口地址格式不正确")
        }
        val body = JSONObject().put("query", query).put("count", count).toString()
        val headers = mapOf(
            "Accept" to "application/json",
            "Authorization" to "Bearer $key",
        )
        val rawText = try {
            withContext(Dispatchers.IO) {
                JsonHttpClient(connectTimeoutMs = 12_000, readTimeoutMs = 25_000).post(url, body, headers)
            }
        } catch (err: RemoteHttpException) {
            return ToolExecutionResult.executionFailure(
                "联网搜索失败（状态码 ${err.statusCode}）：${redactSensitiveText(err.responseBody.take(200), listOf(key))}",
            )
        } catch (err: Exception) {
            return ToolExecutionResult.executionFailure(
                "联网搜索请求失败：${redactSensitiveText(err.message.orEmpty(), listOf(key))}",
            )
        }

        val root = runCatching { JSONObject(rawText) }.getOrElse { JSONObject().put("raw", rawText) }
        val resultsArr = root.optJSONArray("results")
            ?: root.optJSONArray("data")
            ?: root.optJSONObject("data")?.optJSONArray("results")
            ?: JSONArray()
        val normalized = JSONArray()
        for (i in 0 until resultsArr.length()) {
            val item = resultsArr.optJSONObject(i) ?: continue
            val itemUrl = item.optString("url").ifBlank { item.optString("link") }.trim()
            val title = item.optString("title").trim().ifEmpty { itemUrl }
            val snippet = item.optString("snippet").ifBlank { item.optString("content") }.trim()
            val publishedAt = item.optString("published_at").ifBlank { item.optString("date") }.trim()
                .takeIf { it.isNotEmpty() && it != "null" }
            if (itemUrl.isNotEmpty()) {
                ctx.onWebCitation(
                    WebSourceCitation(
                        title = title,
                        url = itemUrl,
                        snippet = snippet.take(300),
                        publishedAt = publishedAt,
                        source = "deepseek",
                    ),
                )
            }
            normalized.put(
                JSONObject()
                    .put("title", title)
                    .put("url", itemUrl)
                    .put("snippet", snippet.take(400))
                    .put("publishedAt", publishedAt ?: JSONObject.NULL),
            )
        }
        val wrapped = wrapUntrustedWebOutput("deepseek_web_search", normalized.toString())
        return ToolExecutionResult.ok(
            JSONObject()
                .put("count", normalized.length())
                .put("content", wrapped),
        )
    }
}

internal class DeepSeekWebFetchTool : AgentTool {
    override val name = "web_fetch"
    override val statusHint = "正在读取网页正文…"
    override val isParallelSafeReadOnly = true
    override val description = "读取指定公开 http/https 网页的正文内容（自动拦截内网地址并截断超长正文）。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("url", JSONObject().put("type", "string").put("description", "公开网页 http/https 链接")),
        )
        .put("required", JSONArray().put("url"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val rawUrl = args.optString("url").trim()
        val safeUrl = runCatching { validatePublicFetchUrl(rawUrl) }.getOrElse {
            return ToolExecutionResult.validationError(it.message ?: "网页链接不合法")
        }
        val key = runCatching { validateCustomModelApiKey(ctx.apiKey) }.getOrElse {
            return ToolExecutionResult.validationError(it.message ?: "API Key 格式不正确")
        }
        if (key.isEmpty() || ctx.endpoint.isBlank()) {
            return ToolExecutionResult.validationError("当前模型未配置接口地址或 API Key，无法读取网页")
        }

        val endpoint = runCatching { buildDeepSeekToolEndpoint(ctx.endpoint, "fetch") }.getOrElse {
            return ToolExecutionResult.validationError(it.message ?: "接口地址格式不正确")
        }
        val headers = mapOf(
            "Accept" to "application/json",
            "Authorization" to "Bearer $key",
        )
        val rawText = try {
            withContext(Dispatchers.IO) {
                JsonHttpClient(connectTimeoutMs = 12_000, readTimeoutMs = 30_000)
                    .post(endpoint, JSONObject().put("url", safeUrl).toString(), headers)
            }
        } catch (err: RemoteHttpException) {
            return ToolExecutionResult.executionFailure(
                "网页读取失败（状态码 ${err.statusCode}）：${redactSensitiveText(err.responseBody.take(200), listOf(key))}",
            )
        } catch (err: Exception) {
            return ToolExecutionResult.executionFailure(
                "网页读取请求失败：${redactSensitiveText(err.message.orEmpty(), listOf(key))}",
            )
        }

        val root = runCatching { JSONObject(rawText) }.getOrElse { JSONObject().put("content", rawText) }
        val title = root.optString("title").trim().ifEmpty { safeUrl }
        val text = root.optString("content")
            .ifBlank { root.optString("text") }
            .ifBlank { rawText }
            .take(12_000)
        ctx.onWebCitation(
            WebSourceCitation(
                title = title,
                url = safeUrl,
                snippet = text.take(240),
                source = "deepseek_fetch",
            ),
        )
        return ToolExecutionResult.ok(
            JSONObject()
                .put("url", safeUrl)
                .put("title", title)
                .put("content", wrapUntrustedWebOutput("deepseek_web_fetch", text)),
        )
    }
}
