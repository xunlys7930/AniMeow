package com.animeow.app.data.diagnostics

import android.content.Context
import android.net.Uri
import android.util.Log
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DiagnosticStorageStatus(
    val writeFailed: Boolean = false,
    val recoveryFailed: Boolean = false,
    val droppedRecords: Int = 0,
)

class OperationLogService internal constructor(
    context: Context,
    private val store: DiagnosticLogStore = LocalDiagnosticLogStore(context),
    private val crashes: PendingCrashFiles = PendingCrashFiles(context.applicationContext),
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("diagnostic_local_preferences", Context.MODE_PRIVATE)
    private val pending = ArrayDeque<DiagnosticLogEntry>()
    private val writeSignal = Channel<Unit>(Channel.CONFLATED)
    private val storageLock = Mutex()
    private val mutableStorageStatus = MutableStateFlow(DiagnosticStorageStatus())
    val storageStatus = mutableStorageStatus.asStateFlow()

    @Volatile
    var enabled: Boolean = preferences.getBoolean(KEY_ENABLED, false)
        private set

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (signal in writeSignal) {
                delay(WRITE_DELAY_MS)
                if (!storageStatus.value.writeFailed) flush()
            }
        }
    }

    suspend fun setEnabled(value: Boolean) = withContext(Dispatchers.IO) {
        storageLock.withLock {
            check(preferences.edit().putBoolean(KEY_ENABLED, value).commit()) { "无法保存操作日志设置" }
            enabled = value
            if (!value) writePending()
        }
    }

    fun record(action: String, screen: String? = null, details: Map<String, Any?> = emptyMap()) {
        if (!enabled) return
        val safeDetails = details.entries.asSequence()
            .filter { it.value is Number || it.value is Boolean }
            .take(20).joinToString(" · ") { "${it.key}=${it.value}" }
        enqueue(
            "operation",
            "[操作] ${screen?.let { "[$it] " }.orEmpty()}$action",
            safeDetails.ifBlank { null },
        )
    }

    internal fun recordOutcome(
        area: String,
        action: String,
        result: String,
        stage: String? = null,
        errorCode: String? = null,
    ) {
        if (!enabled) return
        val detail = listOfNotNull(stage?.let { "阶段=$it" }, errorCode?.let { "错误编号=$it" }).joinToString(" · ")
        enqueue("operation", "[操作] [$area] $action · $result", detail.ifBlank { null })
    }

    fun recordError(error: Throwable, screen: String? = null) {
        if (!enabled) return
        enqueue("error", "[错误] ${screen?.let { "[$it] " }.orEmpty()}${error.javaClass.simpleName}", diagnosticStack(error))
    }

    suspend fun recoverCrashes() = withContext(Dispatchers.IO) {
        storageLock.withLock {
            try {
                crashes.recover(store)
                store.pruneExpired()
                mutableStorageStatus.update { it.copy(recoveryFailed = false) }
            } catch (error: Exception) {
                Log.w(TAG, "Unable to recover pending crashes: ${error.javaClass.simpleName}")
                mutableStorageStatus.update { it.copy(recoveryFailed = true) }
            }
        }
    }

    suspend fun loadLogs(): List<DiagnosticLogEntry> = withContext(Dispatchers.IO) {
        storageLock.withLock {
            writePending()
            store.read()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        storageLock.withLock {
            val count = synchronized(pending) { pending.size }
            store.clear()
            synchronized(pending) {
                repeat(count) { pending.removeFirst() }
                mutableStorageStatus.update { it.copy(writeFailed = false, droppedRecords = 0) }
            }
            try {
                crashes.clear()
                mutableStorageStatus.update { it.copy(recoveryFailed = false) }
            } catch (error: Exception) {
                mutableStorageStatus.update { it.copy(recoveryFailed = true) }
                throw error
            }
        }
    }

    suspend fun report(): Pair<String, Int> {
        return withContext(Dispatchers.IO) {
            recoverCrashes()
            val logs = loadLogs()
            formatDiagnosticLogs(logs, enabled) to logs.size
        }
    }

    suspend fun export(uri: Uri): Int = withContext(Dispatchers.IO) {
        val (text, count) = report()
        appContext.contentResolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)
            ?.use { it.write(text) } ?: error("无法写入日志文件")
        count
    }

    internal suspend fun flush() = withContext(Dispatchers.IO) {
        storageLock.withLock { writePending() }
    }

    private fun enqueue(level: String, message: String, detail: String?) {
        val entry = DiagnosticLogEntry(
            UUID.randomUUID().toString(), level, sanitizeDiagnosticText(message, 1200),
            detail?.let { sanitizeDiagnosticText(it, 12_000) }, System.currentTimeMillis(),
        )
        synchronized(pending) {
            if (!enabled) return
            if (pending.size >= LocalDiagnosticLogStore.MAX_LOGS) {
                mutableStorageStatus.update { it.copy(droppedRecords = it.droppedRecords + 1) }
                return
            }
            pending.addLast(entry)
        }
        writeSignal.trySend(Unit)
    }

    private fun writePending() {
        val entries = synchronized(pending) { pending.toList() }
        if (entries.isEmpty()) return
        try {
            store.append(entries)
            synchronized(pending) {
                repeat(entries.size) { pending.removeFirst() }
            }
            mutableStorageStatus.update { it.copy(writeFailed = false) }
        } catch (error: Exception) {
            Log.w(TAG, "Unable to write operation logs", error)
            mutableStorageStatus.update { it.copy(writeFailed = true) }
        }
    }

    companion object {
        private const val TAG = "OperationLog"
        private const val KEY_ENABLED = "operation_log_enabled"
        private const val WRITE_DELAY_MS = 800L
    }
}

internal inline fun <T> OperationLogService?.trackResult(
    area: String,
    action: String,
    stage: String,
    result: (T) -> String,
    block: () -> T,
): T {
    val value = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        this?.recordOutcome(area, action, "失败", stage, error.javaClass.simpleName)
        throw error
    }
    if (this?.enabled == true) recordOutcome(area, action, result(value), stage)
    return value
}
