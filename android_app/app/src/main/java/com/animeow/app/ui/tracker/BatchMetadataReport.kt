package com.animeow.app.ui.tracker

import android.content.Context
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.animeow.app.data.LibraryRepository
import java.io.File
import java.util.Date
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// One device-only receipt per entry point. Keep IDs and outcomes, never titles, searches or write options.
internal class BatchMetadataReport(context: Context, private val seriesId: Long? = null) {
    private val file = File(context.noBackupFilesDir,
        if (seriesId == null) "metadata-library.json" else "metadata-series.json")

    companion object {
        private val lock = Any()
        private val writers = mutableMapOf<File, Any>()
    }

    fun begin(): Any = synchronized(lock) { Any().also { writers[file] = it } }

    suspend fun save(writer: Any, state: BatchMetadataState) = withContext(Dispatchers.IO) {
        val rows = JSONArray()
        for (row in state.results) {
            rows.put(JSONArray().put(row.animeId).put(row.outcome.name)
                .put(if (row.outcome == BatchMetadataOutcome.FAILED) row.detail else ""))
        }
        val bytes = JSONObject().put("series", seriesId ?: -1L).put("time", System.currentTimeMillis())
            .put("finished", !state.isRunning).put("rows", rows).toString().toByteArray()
        synchronized(lock) {
            if (writers[file] !== writer) return@synchronized
            val temporary = File(file.parentFile, file.name + ".new")
            try {
                temporary.outputStream().use { stream ->
                    stream.write(bytes)
                    stream.fd.sync()
                }
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temporary.delete()
            }
        }
    }

    suspend fun load(repository: LibraryRepository): BatchMetadataState? = withContext(Dispatchers.IO) {
        val bytes = synchronized(lock) {
            try { file.readBytes() } catch (_: java.io.FileNotFoundException) { null }
        } ?: return@withContext null
        val data = JSONObject(bytes.decodeToString())
        if (data.getLong("series") != (seriesId ?: -1L)) return@withContext null
        val finished = data.getBoolean("finished")
        val array = data.getJSONArray("rows")
        val seen = mutableSetOf<Long>()
        val rows = List(array.length()) { index ->
            val item = array.getJSONArray(index)
            val id = item.getLong(0)
            require(seen.add(id))
            val outcome = BatchMetadataOutcome.valueOf(item.getString(1))
            val reason = when (outcome) {
                BatchMetadataOutcome.FAILED -> item.getString(2)
                BatchMetadataOutcome.UNMATCHED -> "未找到可安全匹配的作品"
                BatchMetadataOutcome.PENDING -> if (finished) "停止时尚未处理" else "结果未记录，请先核对当前资料"
                BatchMetadataOutcome.SKIPPED -> "本次主动跳过"
                else -> ""
            }
            BatchMetadataResult(id, "", outcome, reason)
        }
        val titles = repository.getBatchMetadataSnapshot(seen.toList())
        val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(data.getLong("time")))
        BatchMetadataState(
            total = rows.size, completed = rows.count { it.outcome != BatchMetadataOutcome.PENDING },
            updated = rows.count { it.outcome == BatchMetadataOutcome.UPDATED },
            unmatched = rows.count { it.outcome == BatchMetadataOutcome.UNMATCHED },
            failed = rows.count { it.outcome == BatchMetadataOutcome.FAILED },
            results = rows.map { it.copy(title = titles[it.animeId]?.title ?: "作品 #${it.animeId}（当前不可用）") },
            message = stamp + if (finished) " · 上次补全记录（只读）" else " · 上次进度快照，未记录的结果需核对",
        )
    }
}
