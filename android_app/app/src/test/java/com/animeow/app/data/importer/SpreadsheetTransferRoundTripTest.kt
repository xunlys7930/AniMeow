package com.animeow.app.data.importer

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.remote.bangumiPublicScore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.junit.runner.RunWith
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SpreadsheetTransferRoundTripTest {
    @Test
    fun retryWorkbookKeepsOnlyFailedMappedTextAndNeverReappliesSuccessfulRows() = runBlocking<Unit> {
        val context: Application = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val file = File.createTempFile("fix-", ".xlsx", context.cacheDir)
        try {
            val service = SpreadsheetTransferService(context, db)
            val mapping = mapOf(SpreadsheetField.TITLE to 0, SpreadsheetField.WATCHED to 1,
                SpreadsheetField.REVIEW to 2, SpreadsheetField.AIR_DATE to 3)
            val bad = (1..51).map {
                listOf(it.toString().padStart(5, '0'), "2.5", "=1+2\n引号「甲」", "2024-02-29", "无关列")
            }
            val input = SpreadsheetPreview("fixture", listOf("标题", "进度", "评价", "首播日期", "其他"),
                bad + listOf(listOf("正常", "3.0")), mapping, rowNumbers = (2..53).map { it * 2 })
            val result = service.importRows(input, mapping, SpreadsheetConflictStrategy.MERGE)
            assertEquals(1, result.addedCount)
            assertEquals(51, result.errorCount)
            assertEquals(104, result.errorRows.last())
            assertEquals(1, db.libraryDao().getActiveAnimes().size)
            service.exportFailures(Uri.fromFile(file), result)
            val retry = service.inspect(Uri.fromFile(file))
            assertEquals(mapping, retry.suggestedMapping)
            assertEquals(51, retry.rows.size)
            assertEquals(bad.last().take(4), retry.rows.last().take(4))
            assertEquals("104", retry.rows.last()[4])
            assertEquals(true, retry.rows.last()[5].contains("非负整数"))
            assertEquals(false, retry.rows.flatten().contains("无关列"))
            val corrected = retry.copy(rows = retry.rows.map { it.toMutableList().apply { this[1] = "2" } })
            val done = service.importRows(corrected, corrected.suggestedMapping, SpreadsheetConflictStrategy.REPLACE)
            assertEquals(51, done.addedCount)
            assertEquals(0, done.replacedCount + done.errorCount)
            assertEquals(52, db.libraryDao().getActiveAnimes().size)
        } finally {
            file.delete()
            db.close()
        }
    }

    @Test
    fun csvErrorRowsKeepBlankLinesAndQuotedNewlines() = runBlocking<Unit> {
        val context: Application = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val file = File.createTempFile("rows-", ".csv", context.cacheDir)
        try {
            file.writeText("标题,评价\nA,\"换行\n内容\"\n\n,标题缺失\n")
            val service = SpreadsheetTransferService(context, db)
            val preview = service.inspect(Uri.fromFile(file))
            assertEquals("分隔文本 · UTF-8", preview.format)
            assertEquals(listOf(2, 4), preview.rowNumbers)
            val result = service.importRows(preview, mapOf(SpreadsheetField.TITLE to 0, SpreadsheetField.REVIEW to 1), SpreadsheetConflictStrategy.MERGE)
            assertEquals(listOf(4), result.errorRows)
            assertEquals(1, result.addedCount)
        } finally {
            file.delete()
            db.close()
        }
    }

    @Test
    fun xlsxRoundTripPreservesRatingsCoverAndDetailsForSameTitleAnimationAndBook() = runBlocking<Unit> {
        val context: Application = RuntimeEnvironment.getApplication()
        val cover = File(context.filesDir, "covers/native/fixture.jpg").apply {
            parentFile?.mkdirs()
            writeText("cover fixture")
        }
        val file = File.createTempFile("works-", ".xlsx", context.cacheDir)
        val uri = Uri.fromFile(file)
        val anime = AnimeEntity(
            title = "同名作品", originalTitle = "Original",
            status = "在看", watchedEpisodes = 3, totalEpisodes = 12, rating = 87,
            coverUrl = "https://lain.bgm.tv/cover.jpg", memo = "私人笔记", review = "一行\n第二行",
            synopsis = "简介 <例>", airDate = "2026-04-01", mediaFormat = "TV",
            externalSource = "bangumi", externalId = "253",
            sourceRatingJson = """{"source":"bangumi","id":"253","score":8.1}""",
        )
        val book = AnimeEntity(
            title = anime.title, subjectType = "book", ratingGrade = "A",
            coverUrl = cover.toURI().toString(), bookReadVolumes = 0, bookReadChapters = 17,
        )
        val source = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val destination = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        try {
            source.libraryDao().insertAnime(anime)
            source.libraryDao().insertAnime(book)
            assertEquals(2, SpreadsheetTransferService(context, source).export(uri).animeCount)
            val service = SpreadsheetTransferService(context, destination)
            val preview = service.inspect(uri)
            assertEquals(SpreadsheetField.entries.size, preview.suggestedMapping.size)
            val result = service.importRows(preview, preview.suggestedMapping, SpreadsheetConflictStrategy.MERGE)
            assertEquals(2, result.addedCount)
            assertEquals(0, result.errorCount)
            val works = destination.libraryDao().getActiveAnimes().associateBy { it.subjectType }
            val restored = works.getValue("anime")
            assertEquals(anime.rating, restored.rating)
            assertEquals(anime.coverUrl, restored.coverUrl)
            assertEquals(anime.review, restored.review)
            assertEquals(anime.originalTitle, restored.originalTitle)
            assertEquals(anime.memo, restored.memo)
            assertEquals(anime.airDate, restored.airDate)
            assertEquals(anime.mediaFormat, restored.mediaFormat)
            assertEquals(anime.synopsis, restored.synopsis)
            assertEquals(anime.externalId, restored.externalId)
            assertEquals(8.1, requireNotNull(restored.bangumiPublicScore()), 0.001)
            val restoredBook = works.getValue("book")
            assertEquals(book.ratingGrade, restoredBook.ratingGrade)
            assertEquals("animeow-cover://native/fixture.jpg", restoredBook.coverUrl)
            assertEquals(book.bookReadVolumes, restoredBook.bookReadVolumes)
            assertEquals(book.bookReadChapters, restoredBook.bookReadChapters)
            assertNotNull(restored.sourceRatingJson)
        } finally {
            source.close()
            destination.close()
            file.delete()
            cover.delete()
        }
    }
}
