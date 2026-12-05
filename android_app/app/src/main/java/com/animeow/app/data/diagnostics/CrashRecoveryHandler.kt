package com.animeow.app.data.diagnostics

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import org.json.JSONObject

internal class PendingCrashFiles(context: Context) {
    private val directory = File(context.noBackupFilesDir, "pending_crashes")
    private val legacyFile = File(context.filesDir, "diagnostics/pending_crash.json")
    private val legacyStackFrame = Regex("""^\s*at [\w.$]+\.[\w$<>]+\((?:[\w.$-]+:\d+|Native Method|Unknown Source)\)$""")

    fun capture(error: Throwable) {
        val key = UUID.randomUUID().toString()
        val file = AtomicFile(File(directory, "$key.json"))
        val bytes = JSONObject()
            .put("time", System.currentTimeMillis())
            .put("type", error.javaClass.simpleName)
            .put("stack", diagnosticStack(error))
            .toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
            check(file.baseFile.isFile) { "Unable to commit pending crash" }
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    fun recover(store: DiagnosticLogStore) {
        var firstFailure: Exception? = null
        for (file in pendingFiles()) {
            try {
                val content = file.readBytes()
                val root = JSONObject(content.toString(Charsets.UTF_8))
                val legacy = file == legacyFile
                val key = if (legacy) {
                    "legacy-" + MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
                } else file.nameWithoutExtension
                val time = if (legacy) Instant.parse(root.getString("time")).toEpochMilli() else root.getLong("time")
                val type = if (legacy) "旧版崩溃记录" else root.getString("type")
                val detail = root.optString("stack").lineSequence()
                    .filter { line -> if (legacy) legacyStackFrame.matches(line) else line.startsWith("at ") }
                    .take(60).joinToString("\n")
                store.append(listOf(DiagnosticLogEntry(key, "crash", "[崩溃恢复] $type", sanitizeDiagnosticText(detail, 12_000), time)))
                check(!file.exists() || file.delete()) { "Unable to remove recovered crash" }
            } catch (error: Exception) {
                if (firstFailure == null) firstFailure = error
            }
        }
        firstFailure?.let { throw it }
    }

    fun clear() {
        for (file in pendingFiles()) {
            if (!file.delete() && file.exists()) throw IOException("Unable to clear pending crash")
        }
    }

    private fun pendingFiles(): List<File> {
        val current = if (directory.exists()) {
            directory.listFiles { file -> file.isFile && file.extension == "json" }?.toList()
                ?: throw IOException("Unable to read pending crashes")
        } else emptyList()
        return if (legacyFile.isFile) current + legacyFile else current
    }
}

class CrashRecoveryHandler private constructor(
    private val pending: PendingCrashFiles,
    private val previous: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            pending.capture(throwable)
        } catch (error: Exception) {
            Log.w("CrashRecovery", "Unable to save a pending crash", error)
        } finally {
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        fun install(context: Context) {
            val handler = CrashRecoveryHandler(PendingCrashFiles(context.applicationContext), Thread.getDefaultUncaughtExceptionHandler())
            Thread.setDefaultUncaughtExceptionHandler(handler)
        }
    }
}
