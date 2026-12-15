package com.animeow.app.data.diagnostics

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

data class DiagnosticLogEntry(
    val key: String,
    val level: String,
    val message: String,
    val detail: String?,
    val timeMillis: Long,
) {
    val timestamp: String get() = Instant.ofEpochMilli(timeMillis).toString()
}

internal interface DiagnosticLogStore {
    fun append(entries: List<DiagnosticLogEntry>)
    fun read(): List<DiagnosticLogEntry>
    fun clear()
    fun pruneExpired()
}

internal class LocalDiagnosticLogStore(
    context: Context,
    private val now: () -> Instant = Instant::now,
) : SQLiteOpenHelper(
    context.applicationContext,
    File(context.noBackupFilesDir, "operation_logs.db").absolutePath,
    null,
    1,
), DiagnosticLogStore {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE logs (id INTEGER PRIMARY KEY, event_key TEXT NOT NULL UNIQUE, level TEXT NOT NULL, " +
                "message TEXT NOT NULL, detail TEXT, time_ms INTEGER NOT NULL)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("Unsupported diagnostic log version: $oldVersion to $newVersion")

    override fun append(entries: List<DiagnosticLogEntry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            entries.forEach { entry ->
                val values = ContentValues().apply {
                    put("event_key", entry.key)
                    put("level", entry.level)
                    put("message", entry.message)
                    put("detail", entry.detail)
                    put("time_ms", entry.timeMillis)
                }
                db.insertWithOnConflict("logs", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.delete("logs", "time_ms < ?", arrayOf(cutoff().toString()))
            db.execSQL("DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY time_ms DESC, id DESC LIMIT $MAX_LOGS)")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun pruneExpired() {
        // Do not create a database on startup for users who never enabled logging.
        if (databaseName?.let { File(it).isFile } == true) {
            writableDatabase.delete("logs", "time_ms < ?", arrayOf(cutoff().toString()))
        }
    }

    override fun read(): List<DiagnosticLogEntry> {
        pruneExpired()
        return readableDatabase.rawQuery(
            "SELECT event_key, level, message, detail, time_ms FROM logs " +
                "WHERE time_ms >= ? ORDER BY time_ms DESC, id DESC LIMIT $MAX_LOGS",
            arrayOf(cutoff().toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(DiagnosticLogEntry(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getLong(4)))
                }
            }
        }
    }

    override fun clear() {
        writableDatabase.delete("logs", null, null)
    }

    private fun cutoff(): Long = now().minus(14, ChronoUnit.DAYS).toEpochMilli()

    companion object {
        internal const val MAX_LOGS = 500
    }
}
