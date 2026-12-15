package com.animeow.app.data.bangumi

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal enum class Change(val label: String) {
    SAME("一致"), FIRST("首次差异"), LOCAL("本机修改"), REMOTE("远端修改"), BOTH("双方冲突")
}

internal fun classifyField(local: String, remote: String, base: String?) = when {
    local == remote -> Change.SAME
    base == null -> Change.FIRST
    local == base -> Change.REMOTE
    remote == base -> Change.LOCAL
    else -> Change.BOTH
}

internal val syncFields = listOf("type", "rate", "progress", "tags", "comment")
internal val syncLabels = listOf("状态", "评分", "集数", "标签", "短评")

internal fun BangumiUploadLocal.values() = listOf(type.toString(), rate?.toString() ?: ratingText,
    progress.toString(), JSONArray(tags.sorted()).toString(), comment)

internal class BangumiFieldHistory(context: Context, account: BangumiUploadAccount) {
    private val store = context.getSharedPreferences("bgm_fields_${account.userId}_${account.bangumiId}", Context.MODE_PRIVATE)
    private fun key(row: BangumiUploadRow) = "${row.local.kind.id}/${row.local.subjectId}/${row.local.id}/"
    val auto get() = store.getStringSet("auto", emptySet()).orEmpty().toSet()
    fun setAuto(keys: Set<String>) = store.edit().putStringSet("auto", keys).apply()

    fun observe(rows: List<BangumiUploadRow>): List<BangumiUploadRow> {
        val edit = store.edit()
        val result = rows.map { row ->
            val remote = row.remote ?: return@map row
            if (row.blocked != null || row.local.kind != BangumiUploadKind.ANIME) return@map row
            val local = row.local.values()
            val other = listOf(remote.type.toString(), remote.rate.toString(), remote.progress.toString(),
                JSONArray(remote.tags.sorted()).toString(), remote.comment)
            row.copy(changes = syncFields.mapIndexed { i, field ->
                val k = key(row) + field
                if (local[i] == other[i]) edit.putString(k, local[i]).remove("pending/$k")
                classifyField(local[i], other[i], store.getString(k, null))
            })
        }
        check(edit.commit()) { "无法保存同步记录" }
        return result
    }

    fun automatic(row: BangumiUploadRow, enabled: Set<String>) = row.plan("auto", enabled.filterNot {
        store.contains("pending/" + key(row) + it)
    }.toSet())

    fun markPending(row: BangumiUploadRow, fields: JSONObject) {
        if (row.local.kind != BangumiUploadKind.ANIME || !fields.has("tags") && !fields.has("comment")) return
        val edit = store.edit()
        listOf("tags", "comment").filter(fields::has).forEach { edit.putBoolean("pending/" + key(row) + it, true) }
        check(edit.commit()) { "无法记录待核实字段，已停止上传" }
    }

    fun invalidate(row: BangumiUploadRow, fields: JSONObject) {
        val edit = store.edit()
        syncFields.filter(fields::has).forEach { edit.remove(key(row) + it) }
        check(edit.commit()) { "无法重置合并记录" }
    }

    fun confirmed(row: BangumiUploadRow, sent: JSONObject, received: JSONObject) {
        if (row.local.kind != BangumiUploadKind.ANIME) return
        val edit = store.edit()
        syncFields.forEach { field ->
            val value = when {
                sent.has(field) -> sent.get(field)
                received.has(field) -> received.get(field)
                else -> return@forEach
            }
            val normalized = if (value is JSONArray) JSONArray(List(value.length()) { value.getString(it) }.sorted()).toString() else value.toString()
            edit.putString(key(row) + field, normalized).remove("pending/" + key(row) + field)
        }
        check(edit.commit()) { "无法保存同步记录，请重新对比" }
    }
}

internal fun BangumiUploadRow.plan(mode: String, auto: Set<String> = emptySet()): BangumiUploadChoice {
    if (blocked != null || remote == null || changes.isEmpty()) return BangumiUploadChoice()
    fun send(i: Int) = mode == "local" || changes[i] == Change.LOCAL && (mode == "smart" ||
        mode == "auto" && syncFields[i] in auto && (i == 3 && local.tags.isNotEmpty() || i == 4 && local.comment.isNotBlank()))
    fun take(i: Int) = mode == "remote" || mode == "smart" && changes[i] == Change.REMOTE
    return sanitize(BangumiUploadChoice(status = send(0), rating = send(1), progress = send(2), tags = send(3), comment = send(4),
        downloadStatus = take(0), downloadRating = take(1), downloadProgress = take(2), downloadTags = take(3), downloadComment = take(4)))
}
