package com.animeow.app.data.diagnostics

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.reader.BookReaderRepository
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import com.animeow.app.R
import org.xmlpull.v1.XmlPullParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class DiagnosticLogServiceTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun retentionPrunesOnReadAfterIdleAndKeepsNewestFiveHundredEvenForTies() {
        var clock = Instant.parse("2026-06-15T00:00:00Z")
        val disk = LocalDiagnosticLogStore(context) { clock }
        try {
            val entries = (1..502).map { DiagnosticLogEntry("id-$it", "info", "sample", null, clock.toEpochMilli()) }
            disk.append(entries)
            assertEquals(entries.takeLast(500).reversed(), disk.read())
            clock = clock.plusSeconds(14 * 86400L)
            assertEquals(500, disk.read().size)
            clock = clock.plusMillis(1)
            assertTrue(disk.read().isEmpty())
            clock = clock.minusSeconds(86400)
            assertTrue("expired records should not reappear after clock rollback", disk.read().isEmpty())
        } finally {
            disk.close()
        }
    }

    @Test
    fun redactionHandlesAdjacentChineseAndIncompleteQuotedSecrets() {
        val input = "邮箱地址是sample@example.org请勿分享\n私人笔记：不可显示\n令牌：带 空格\npassword=\"unfinished private text\nuser_id=222222"
        val output = sanitizeDiagnosticText(input, 1200)
        listOf("sample", "example.org", "不可显示", "空格", "unfinished", "private text", "222222").forEach {
            assertFalse(it, output.contains(it))
        }
    }

    @Test
    fun privateFieldsAndMultilingualAccountsAreRemovedFromExport() {
        val input = "账号：test-user\n备注=合成 私人内容 加空格\nemail test@example.org\napiKey=synthetic-value"
        val output = formatDiagnosticLogs(listOf(DiagnosticLogEntry("a", "INFO", input, input, 0)), true)
        listOf("test-user", "私人内容", "加空格", "test@example.org", "synthetic-value").forEach {
            assertFalse(it, output.contains(it))
        }
    }

    @Test
    fun defaultOffAndFailedWriteCanBeRetriedWithoutDuplication() = runBlocking {
        context.getSharedPreferences("diagnostic_preferences", Context.MODE_PRIVATE)
            .edit().putBoolean("operation_log_enabled", true).commit()
        val disk = LocalDiagnosticLogStore(context)
        val store = FailingStore(disk)
        val service = OperationLogService(context, store)
        try {
            assertFalse(service.enabled)
            service.record("关闭时不会新增")
            assertTrue(service.loadLogs().isEmpty())

            service.setEnabled(true)
            store.failWrites = true
            service.record("等待保存")
            service.flush()
            assertTrue(service.storageStatus.value.writeFailed)
            assertTrue(disk.read().isEmpty())

            store.failWrites = false
            service.flush()
            service.flush()
            assertFalse(service.storageStatus.value.writeFailed)
            assertEquals(listOf("[操作] 等待保存"), disk.read().map { it.message })
            assertTrue(File(context.noBackupFilesDir, "operation_logs.db").isFile)
            assertFalse(context.getDatabasePath("operation_logs.db").exists())

            service.setEnabled(false)
            service.record("关闭后忽略")
            service.flush()
            assertEquals(1, disk.read().size)
        } finally {
            disk.close()
        }
    }

    @Test
    fun crashSurvivesFailedRecoveryAndRestartWithoutDuplicateAndCanBeCleared() = runBlocking {
        val crashes = PendingCrashFiles(context)
        crashes.capture(IllegalStateException("private crash body https://example.invalid/session?token=synthetic"))
        val folder = File(context.noBackupFilesDir, "pending_crashes")
        val pending = requireNotNull(folder.listFiles()).single()
        val bytes = pending.readBytes()
        val first = LocalDiagnosticLogStore(context)
        try {
            val failed = OperationLogService(context, FailingStore(first).also { it.failWrites = true }, crashes)
            failed.recoverCrashes()
            assertTrue(failed.storageStatus.value.recoveryFailed)
            assertTrue(pending.exists())
            assertTrue(first.read().isEmpty())
        } finally {
            first.close()
        }

        val reopened = LocalDiagnosticLogStore(context)
        try {
            val second = OperationLogService(context, reopened, PendingCrashFiles(context))
            second.recoverCrashes()
            assertFalse(second.enabled)
            assertFalse(second.storageStatus.value.recoveryFailed)
            assertFalse(pending.exists())
            val recovered = reopened.read().single()
            assertEquals("crash", recovered.level)
            assertFalse(recovered.message.contains("private crash body"))
            assertFalse(recovered.detail.orEmpty().contains("example.invalid"))

            pending.writeBytes(bytes) // Replays a crash committed before its pending file could be removed.
            second.recoverCrashes()
            assertEquals(listOf(recovered.key), reopened.read().map { it.key })
            assertFalse(pending.exists())
            val legacy = File(context.filesDir, "diagnostics/pending_crash.json")
            requireNotNull(legacy.parentFile).mkdirs()
            legacy.writeText(org.json.JSONObject()
                .put("time", Instant.now().toString())
                .put("message", "private legacy exception body")
                .put("stack", "private legacy exception body\nat com.animeow.Fixture.open(Fixture.kt:1)")
                .toString())
            second.recoverCrashes()
            assertFalse(legacy.exists())
            val (report, _) = second.report()
            assertTrue(report.contains("旧版崩溃记录"))
            assertFalse(report.contains("private legacy exception body"))
            second.clear()
            assertTrue(reopened.read().isEmpty())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun clipboardReportAndFileExportUseTheSameRedaction() = runBlocking {
        val disk = LocalDiagnosticLogStore(context)
        val service = OperationLogService(context, disk)
        try {
            disk.append(listOf(DiagnosticLogEntry("fixture", "error",
                """password="a synthetic password" address=https://example.invalid/private?q=sensitive""",
                """Authorization: Basic synthetic-header
Cookie: sid=synthetic-cookie
{"access_token":"synthetic-token","api_key":"synthetic-key"}""",
                System.currentTimeMillis())))
            val (copied, count) = service.report()
            val output = File(context.cacheDir, "diagnostic-export.txt")
            assertEquals(count, service.export(Uri.fromFile(output)))
            val copiedContent = copied.lineSequence().filterNot { it.startsWith("# 生成时间") }.toList()
            val fileContent = output.readText().lineSequence().filterNot { it.startsWith("# 生成时间") }.toList()
            assertEquals(copiedContent, fileContent)
            for (privateValue in listOf("a synthetic password", "example.invalid", "synthetic-header", "synthetic-cookie", "synthetic-token", "synthetic-key")) {
                assertFalse(privateValue, copied.contains(privateValue))
            }
            assertTrue(copied.contains("已隐藏"))
        } finally {
            disk.close()
        }
    }

    @Test
    fun platformBackupRulesExcludeLegacyAndCurrentSwitchesAndLegacyCrashFiles() {
        for ((resource, groups) in listOf(R.xml.backup_rules to 1, R.xml.data_extraction_rules to 2)) {
            val counts = mutableMapOf<String, Int>()
            context.resources.getXml(resource).use { xml ->
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType != XmlPullParser.START_TAG) continue
                    val entry = "${xml.name}:${xml.getAttributeValue(null, "domain")}:${xml.getAttributeValue(null, "path")}"
                    counts[entry] = (counts[entry] ?: 0) + 1
                }
            }
            assertEquals(groups, counts["include:database:."])
            assertEquals(groups, counts["include:sharedpref:."])
            assertEquals(groups, counts["exclude:sharedpref:diagnostic_preferences.xml"])
            assertEquals(groups, counts["exclude:sharedpref:diagnostic_local_preferences.xml"])
            assertTrue(counts.keys.none { it == "include:file:." || it.startsWith("include:file:diagnostics") })
        }
    }

    @Test
    fun libraryAndReaderShareTheSwitchAndReportOnlyCommittedResults() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val disk = LocalDiagnosticLogStore(context)
        val service = OperationLogService(context, disk)
        val library = LibraryRepository(database, service)
        val reader = BookReaderRepository(context, database, service)
        val source = File(context.cacheDir, "diagnostic-reading-fixture.txt").apply {
            writeText("第一章\n用于诊断测试的正文，不应进入日志。")
        }
        try {
            val anime = database.libraryDao().insertAnime(AnimeEntity(title = "秘密作品名", totalEpisodes = 8))
            library.setProgress(anime, 1)
            reader.importLocalEbookAsNewWork(Uri.fromFile(source))
            assertTrue(service.loadLogs().isEmpty())

            service.setEnabled(true)
            reader.importLocalEbookAsNewWork(Uri.fromFile(source))
            library.setProgress(anime, 2)
            val date = LocalDate.now().minusDays(1)
            val backfill = requireNotNull(library.backfillWatchRecords(anime, date, 3, 4, false, "看完"))
            assertTrue(library.undoEpisodeBackfill(backfill))
            assertFalse(library.undoEpisodeBackfill(backfill))
            assertTrue(runCatching { library.backfillWatchRecords(anime, date.plusDays(2), 3, 4, false, "看完") }.isFailure)
            assertEquals(2, database.libraryDao().getAnime(anime)?.watchedEpisodes)

            val (report, _) = service.report()
            for (event in listOf("导入本地电子书建档", "修改观看进度 · 已保存", "补录观看记录 · 已保存", "撤销补录 · 已撤销",
                "撤销补录 · 记录已变化", "补录观看记录 · 失败", "错误编号=IllegalArgumentException")) {
                assertTrue(event, report.contains(event))
            }
            assertFalse(report.contains("秘密作品名"))
            assertFalse(report.contains("用于诊断测试的正文"))
        } finally {
            database.close()
            disk.close()
        }
    }

    private class FailingStore(private val delegate: DiagnosticLogStore) : DiagnosticLogStore by delegate {
        var failWrites = false
        override fun append(entries: List<DiagnosticLogEntry>) {
            if (failWrites) throw IOException("synthetic disk failure")
            delegate.append(entries)
        }
    }
}
