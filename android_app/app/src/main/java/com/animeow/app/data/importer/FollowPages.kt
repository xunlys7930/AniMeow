package com.animeow.app.data.importer

import android.util.JsonReader
import android.util.JsonToken
import java.io.IOException
import java.io.InputStreamReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Only local, user-provided snapshots. No endpoint, account identifiers or credentials.
internal class FollowPageProblem(message: String) : IllegalArgumentException(message)

private fun stop(reason: String): Nothing = throw FollowPageProblem(reason)
private fun malformed(): Nothing = stop("分页清单格式不正确，请检查版本、字段类型和必填项。")

private inline fun JsonReader.fields(read: (String) -> Unit) {
    val seen = mutableSetOf<String>()
    beginObject()
    while (hasNext()) {
        val key = nextName()
        if (key.length > 64 || !seen.add(key) || seen.size > 64) malformed()
        read(key)
    }
    endObject()
}

private fun JsonReader.integer(): Int {
    if (peek() != JsonToken.NUMBER) malformed()
    return nextString().toIntOrNull() ?: malformed()
}

private val columns = listOf("title", "media_id", "season_id", "follow_status", "completed", "total_episodes", "progress", "year", "format", "segments")

private fun JsonReader.record(): List<String> {
    val cells = MutableList(columns.size) { "" }
    fields { key ->
        val index = columns.indexOf(key)
        if (index < 0) skipValue()
        else if (peek() == JsonToken.NULL) nextNull()
        else {
            if (peek() != JsonToken.STRING && (index !in setOf(3, 4, 5, 7) || peek() != JsonToken.NUMBER)) malformed()
            cells[index] = nextString().also { if (it.length > 256) malformed() }
        }
    }
    if (cells[0].isBlank() || (cells[1].isBlank() && cells[2].isBlank())) malformed()
    return cells
}

private fun checkResponse(http: Int?, code: Int?) {
    when {
        http == 401 || code == -101 -> stop("来源登录已失效，请使用重新授权后取得的清单。")
        http == 412 || http == 403 -> stop("来源拒绝访问，已停止读取。可以改用 CSV 或 XLSX 清单。")
        http == 429 -> stop("来源请求过于频繁，请按来源提示等待后重新取得清单。")
        http == 408 || http in 500..599 -> stop("来源超时或暂时不可用，请稍后重新取得完整清单。")
        http != 200 -> malformed()
        code == 53013 -> stop("这份追番暂时无法公开读取。你可以改用 CSV 或 XLSX 清单导入。")
        code != 0 -> stop("未确认来源读取成功，请重新取得完整清单。")
    }
}

internal suspend fun parseFollowPages(bytes: ByteArray): List<FollowLine> {
    val context = currentCoroutineContext()
    val all = mutableListOf<List<String>>()
    var version: Int? = null
    var total: Int? = null
    var page = 0
    val identities = mutableSetOf<String>()
    try {
        JsonReader(InputStreamReader(bytes.inputStream(), Charsets.UTF_8.newDecoder())).use { reader ->
            reader.fields { name ->
                when (name) {
                    "animeow_follow" -> version = reader.integer()
                    "pages" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            context.ensureActive()
                            if (++page > 5000) stop("清单页数超过上限。")
                            var number: Int? = null
                            var http: Int? = null
                            var code: Int? = null
                            var declared: Int? = null
                            var hasList = false
                            val start = all.size
                            reader.fields { field ->
                                when (field) {
                                    "page" -> number = reader.integer()
                                    "http" -> http = reader.integer()
                                    "code" -> code = reader.integer()
                                    "total" -> declared = reader.integer()
                                    "list" -> {
                                        hasList = true
                                        reader.beginArray()
                                        while (reader.hasNext()) {
                                            context.ensureActive()
                                            if (all.size >= 5000) stop("清单超过 5000 行，请分批整理。")
                                            all += reader.record()
                                        }
                                        reader.endArray()
                                    }
                                    else -> reader.skipValue()
                                }
                            }
                            checkResponse(http, code)
                            if (!hasList) malformed()
                            if (number != page) stop("第 ${page} 页缺失或顺序不正确，请重新取得完整清单。")
                            val count = declared ?: stop("已读取 ${all.size} 行，缺少可靠总量，暂不能导入。")
                            if (count !in 0..5000 || (total != null && total != count)) stop("总量变化或超过 5000 行，请重新核对。")
                            if (start == all.size && (count != 0 || page != 1)) stop("第 ${page} 页为空，清单不完整。")
                            total = count
                            for (row in all.subList(start, all.size)) {
                                val key = if (row[2].isNotBlank()) "ss" + row[2].trim().lowercase().removePrefix("ss")
                                    else "md" + row[1].trim().lowercase().removePrefix("md")
                                if (!identities.add(key)) stop("第 ${page} 页作品编号重复，可能存在重页或冲突，请核对后重试。")
                            }
                            if (all.size > count) stop("已读取条数超过声明总量，请重新核对。")
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            if (version != 1 || page == 0 || reader.peek() != JsonToken.END_DOCUMENT) malformed()
        }
    } catch (_: IOException) {
        stop("分页清单损坏或读取中断，请重新取得完整文件。")
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: IllegalStateException) {
        malformed()
    }
    if (total != all.size) stop("仅收到 ${all.size} / $total 行，清单不完整，未导入。")
    if (all.isEmpty()) return emptyList()
    return parseFollowList(SpreadsheetPreview("分页清单", FOLLOW_TEMPLATE.split(","), all, emptyMap(), (1..all.size).toList()))
}
