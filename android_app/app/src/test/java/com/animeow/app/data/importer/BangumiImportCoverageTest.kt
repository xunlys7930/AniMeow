package com.animeow.app.data.importer

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.bangumi.BangumiMergeMatch
import com.animeow.app.data.BangumiImportConflictStrategy
import com.animeow.app.data.BangumiImportMatchKind
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION
import com.animeow.app.data.remote.BangumiService
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class BangumiImportCoverageTest {
    private fun page(type: Int, offset: Int, limit: Int, total: Int): String {
        val rows = JSONArray()
        repeat(minOf(limit, total - offset)) { i ->
            val id = (if (type == 6) 10000 else 0) + offset + i + 1
            rows.put(JSONObject().put("type", 3).put("private", id == 1)
                .put("subject", JSONObject().put("id", id).put("name", "作品$id").put("type", type)))
        }
        return JSONObject().put("total", total).put("limit", limit).put("offset", offset).put("data", rows).toString()
    }

    private fun fixture(block: suspend (AniMeowDatabase, BangumiCollectionImporter) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),
            AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try { block(db, BangumiCollectionImporter(db)) } finally { db.close() }
    }

    @Test fun categoryCapsDoNotProveAbsenceAndPreviewWritesNothing() = fixture { db, importer ->
        val dao = db.libraryDao()
        dao.insertAnime(AnimeEntity(title = "未读到", externalSource = "bangumi", externalId = "1001"))
        val before = dao.getAllAnimesIncludingDeleted()
        val preview = importer.previewSelfVia("sample") { type, offset, limit ->
            page(type, offset, limit, if (type == 2) 1024 else 3)
        }
        assertTrue(preview.truncated)
        assertEquals(1003, preview.candidates.size)
        assertEquals(1027, preview.reportedTotal)
        assertEquals(listOf("动画 1000 / 1024 项（已达上限）", "真人影视 3 项"), preview.coverage.map { it.label })
        assertEquals(3, preview.candidates.count { it.item.subjectType == SUBJECT_TYPE_LIVE_ACTION })
        assertEquals(1L, preview.candidates.first().item.subjectId)
        assertEquals(BangumiMergeMatch.REMOTE_UNKNOWN, importer.compareAnime(preview).single { it.local != null }.match)
        assertEquals(before, dao.getAllAnimesIncludingDeleted())
    }

    @Test fun editingOrDeletingTargetAfterPreviewRejectsTheWholeBatchWithoutRecreatingRows() = fixture { db, importer ->
        val dao = db.libraryDao()
        val id = dao.insertAnime(AnimeEntity(title = "作品2", externalSource = "bangumi", externalId = "2"))
        val preview = importer.previewSelfVia("fixture") { type, offset, limit ->
            page(type, offset, limit, if (type == 2) 2 else 0)
        }
        val edited = requireNotNull(dao.getAnime(id)).copy(review = "刚写的感想", rating = 92)
        dao.updateAnime(edited)
        suspend fun applyStale() = runCatching {
            importer.applyImport(preview, BangumiImportConflictStrategy.PREFER_MINE)
        }.exceptionOrNull()
        assertTrue(applyStale() is IllegalStateException)
        assertEquals(listOf(edited), dao.getAllAnimesIncludingDeleted())
        dao.deleteAnime(id)
        assertTrue(applyStale() is IllegalStateException)
        assertTrue(dao.getAllAnimesIncludingDeleted().isEmpty())
    }

    @Test fun sameTitleWithAnotherBangumiIdDoesNotReceiveUnrelatedProgress() = fixture { db, importer ->
        val dao = db.libraryDao()
        val id = dao.insertAnime(AnimeEntity(title = "作品1", externalSource = "bangumi", externalId = "99"))
        val before = dao.getAnime(id)
        val preview = importer.previewSelfVia("fixture") { type, offset, limit ->
            page(type, offset, limit, if (type == 2) 1 else 0)
        }
        assertEquals(BangumiImportMatchKind.NEW, preview.candidates.single().matchKind)
        assertEquals(1, importer.applyImport(preview, BangumiImportConflictStrategy.MERGE).addedCount)
        assertEquals(before, dao.getAnime(id))
    }

    @Test fun timeoutAndManualRetryYieldExactSameIdsAsBaseline() = fixture { db, importer ->
        val failure = runCatching {
            importer.previewSelfVia("sample") { type, offset, limit ->
                if (type == 6 && offset == 50) throw SocketTimeoutException()
                page(type, offset, limit, 106)
            }
        }.exceptionOrNull()
        assertTrue(failure is SocketTimeoutException)
        val preview = importer.previewSelfVia("sample") { type, offset, limit -> page(type, offset, limit, 106) }
        assertFalse(preview.truncated)
        assertEquals((1L..106L).toList() + (10001L..10106L).toList(), preview.candidates.map { it.item.subjectId })
        assertTrue(db.libraryDao().getAllAnimesIncludingDeleted().isEmpty())
    }

    @Test fun duplicatePagesWrongOffsetAndMissingTotalsCannotAppearComplete() = runBlocking {
        val service = BangumiService()
        for (staleOffset in listOf(true, false)) {
            var calls = 0
            val result = service.fetchCollectionPages { offset, limit ->
                check(++calls <= 2)
                JSONObject(page(2, 0, limit, 150)).put("offset", if (staleOffset) 0 else offset).toString()
            }
            assertEquals(50, result.items.size)
            assertTrue(result.truncated)
        }
        val bare = service.fetchCollectionPages { _, _ -> "[]" }
        assertTrue(bare.truncated)
        assertTrue(runCatching { service.fetchCollectionPages { _, _ -> "{}" } }.isFailure)
        val empty = service.fetchCollectionPages { _, limit -> page(2, 0, limit, 0) }
        assertFalse(empty.truncated)
    }

    @Test fun publicImportSkipsPrivateMalformedAndWrongCategoryRowsWithoutLosingNextPage() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = BangumiService().fetchCollectionPages(pageSize = 4, subjectType = 2, includePrivate = false) { offset, limit ->
            offsets += offset
            val json = JSONObject(page(2, offset, limit, 6))
            if (offset == 0) {
                json.getJSONArray("data").getJSONObject(1).put("subject_type", 6)
                json.getJSONArray("data").getJSONObject(2).put("subject_id", 999)
            }
            json.toString()
        }
        assertEquals(listOf(0, 4), offsets)
        assertEquals(listOf(4L, 5L, 6L), result.items.map { it.subjectId })
        assertTrue(result.truncated)
    }
}
