package com.animeow.app.data.importer

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.animeow.app.data.local.AniMeowDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class FollowPagesTest {
    private fun snapshot(vararg pages: String) =
        """{"animeow_follow":1,"pages":[${pages.joinToString(",")}]}"""
    private fun page(n: Int, total: Int, ids: IntRange) =
        """{"page":$n,"code":0,"http":200,"total":$total,"list":[${ids.joinToString(",") {
            """{"title":"合成$it","media_id":"$it","follow_status":2,"uid":"private","rating":9}"""
        }}]}"""
    private suspend fun reject(raw: String, text: String) {
        val error = runCatching { parseFollowPages(raw.toByteArray()) }.exceptionOrNull()
        assertTrue(error.toString(), error is FollowPageProblem && text in error.message.orEmpty())
        assertFalse(error!!.message.orEmpty().contains("private"))
    }

    @Test fun shortPagesAndBoundariesUseTotalsWithoutAssumingPageSize() = runBlocking {
        for (count in listOf(0, 1, 15, 16, 30, 31, 1000)) {
            val pages = (1..count).chunked(15).mapIndexed { i, rows -> page(i + 1, count, rows.first()..rows.last()) }
            val rows = parseFollowPages(snapshot(*pages.ifEmpty { listOf(page(1, 0, 1..0)) }.toTypedArray()).toByteArray())
            assertEquals((1..count).toList(), rows.map { it.number })
            assertTrue(rows.all { it.work!!.status == "在看" && it.canAdd })
        }
        val short = snapshot(page(1, 4, 1..1), page(2, 4, 2..4))
        assertEquals(4, parseFollowPages(short.toByteArray()).size)
    }

    @Test fun incompleteOrInconsistentSnapshotCannotYieldAnyRows() = runBlocking {
        val a = page(1, 4, 1..2)
        reject(snapshot(a), "不完整")
        reject(snapshot(a, page(3, 4, 3..4)), "缺失")
        reject(snapshot(a, page(2, 6, 3..4)), "总量")
        reject(snapshot(a, page(2, 4, 1..2)), "编号重复")
        reject(snapshot(a, page(2, 4, 2..3)), "编号重复")
        reject(snapshot(a, page(2, 4, 3..5)), "超过")
        reject(snapshot(a, page(2, 4, 1..0)), "为空")
        reject(snapshot(a).dropLast(3), "中断")
        reject(snapshot(a.replace(""""total":4,""" , "")), "缺少可靠总量")
        reject(snapshot(a.replace(""""media_id":"1"""", """"media_id":1""")), "格式")
        reject(snapshot(a.replace(""""list"""", """"other"""")), "格式")
        reject(snapshot(a.replace(""""page":1""", """"page":1,"page":2""")), "格式")
        reject(snapshot(page(1, 5001, 1..1)), "5000")
    }

    @Test fun responseFailuresNeverBecomeAnEmptyCollection() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val file = File.createTempFile("follow", ".json", context.cacheDir)
        try {
            val service = SpreadsheetTransferService(context, db)
            val before = db.libraryDao().getAllAnimesIncludingDeleted()
            for ((http, code, message) in listOf(Triple(200, 53013, "公开"), Triple(412, 0, "拒绝"),
                Triple(403, 0, "拒绝"), Triple(429, 0, "频繁"), Triple(200, -101, "登录"),
                Triple(401, 0, "登录"), Triple(503, 0, "暂时"), Triple(408, 0, "超时"))) {
                file.writeText(snapshot(page(1, 2, 1..1), """{"http":$http,"code":$code,"message":"private"}"""))
                val error = runCatching { service.inspectFollowList(Uri.fromFile(file)) }.exceptionOrNull()
                assertTrue(error.toString(), error is FollowPageProblem && message in error.message.orEmpty())
                assertFalse(error!!.message.orEmpty().contains("private"))
            }
            file.writeText(snapshot(page(1, 0, 1..0)))
            assertTrue(service.inspectFollowList(Uri.fromFile(file)).isEmpty())
            file.writeText(snapshot(page(1, 1, 1..1)))
            val entity = service.inspectFollowList(Uri.fromFile(file)).single().work!!.entity(1)
            assertEquals("md1", entity.externalId)
            assertNull(entity.rating)
            assertEquals(before, db.libraryDao().getAllAnimesIncludingDeleted())
            assertTrue(db.libraryDao().followReceipts().isEmpty())
        } finally {
            file.delete()
            db.close()
        }
    }
}
