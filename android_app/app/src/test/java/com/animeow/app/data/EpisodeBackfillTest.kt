package com.animeow.app.data

import android.app.Application
import com.animeow.app.data.widget.widgetToken
import androidx.room.Room
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class EpisodeBackfillTest {
    private val date = LocalDate.now().minusDays(1)
    private lateinit var db: AniMeowDatabase

    @Before fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).build()
    }

    @After fun closeDatabase() = db.close()

    @Test fun widgetRechecksIdentityAndStatusInTheWriteTransaction() = runBlocking {
        val repo = LibraryRepository(db)
        val dao = db.libraryDao()
        val original = AnimeEntity(id = 7, title = "测试", status = "在看", totalEpisodes = 0)
        dao.insertAnime(original)
        val token = requireNotNull(original.widgetToken())
        for (changed in listOf(original.copy(status = "弃坑"), original.copy(deletedAt = "now"),
            original.copy(subjectType = "book"), original.copy(title = "另一个对象"), original.copy(totalEpisodes = 12, watchedEpisodes = 12))) {
            dao.updateAnime(changed)
            assertNull(repo.incrementProgress(7, expectedWidgetToken = token))
        }
        dao.updateAnime(original)
        assertNotNull(repo.incrementProgress(7, expectedWidgetToken = token))
        assertNull(repo.incrementProgress(7, expectedWidgetToken = token))
        assertEquals(1, dao.getWatchRecords().size)
    }

    @Test fun staleUndoCannotEraseCorrectedDatesOrAReplayedProgressValue() = runBlocking {
        val dao = db.libraryDao()
        val repo = LibraryRepository(db)
        val id = dao.insertAnime(AnimeEntity(title = "合成", status = "在看", totalEpisodes = 2))
        val first = requireNotNull(repo.incrementProgress(id))
        val record = dao.getWatchRecordsForAnime(id).single()
        dao.updateWatchRecord(record.copy(recordDate = date.toString(), recordDateEditedAt = 100L))
        assertFalse(repo.restoreProgress(first))
        val final = requireNotNull(repo.incrementProgress(id, autoCompleteStatus = true))
        val completed = requireNotNull(dao.getAnime(id))
        dao.updateAnime(completed.copy(watchFinishDate = date.toString()))
        assertFalse(repo.restoreProgress(final))
        dao.updateAnime(completed.copy(updatedAt = requireNotNull(completed.updatedAt) + 1))
        assertFalse(repo.restoreProgress(final))
        assertEquals(2, dao.getWatchRecordsForAnime(id).size)
        assertEquals(2, dao.getAnime(id)?.watchedEpisodes)
    }

    @Test fun batchUpdatesProgressAndDatesAndCanBeUndone() = runBlocking {
        val dao = db.libraryDao()
        val id = dao.insertAnime(AnimeEntity(title = "测试", status = "想看", totalEpisodes = 3))
        val repo = LibraryRepository(db)
        val change = requireNotNull(repo.backfillWatchRecords(id, date, 1, 3, true, "看完"))
        val updated = requireNotNull(dao.getAnime(id))
        assertEquals(3, updated.watchedEpisodes)
        assertEquals("看完", updated.status)
        assertEquals(date.toString(), updated.watchStartDate)
        assertEquals(date.toString(), updated.watchFinishDate)
        assertEquals(listOf(1, 2, 3), dao.getWatchRecordsForAnime(id).map { it.episode }.sorted())
        assertNull(repo.backfillWatchRecords(id, date, 1, 3, true, "看完"))
        assertTrue(repo.undoEpisodeBackfill(change))
        assertEquals(0, dao.getAnime(id)?.watchedEpisodes)
        assertNull(dao.getAnime(id)?.watchFinishDate)
        assertTrue(dao.getWatchRecordsForAnime(id).isEmpty())
    }

    @Test fun failedInsertRollsBackAllChangesAndTheBatchCanBeRetried() = runBlocking {
        val dao = db.libraryDao()
        val id = dao.insertAnime(AnimeEntity(title = "测试", status = "想看", totalEpisodes = 3))
        val repo = LibraryRepository(db)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_second_record BEFORE INSERT ON watch_records " +
                "WHEN NEW.episode = 2 BEGIN SELECT RAISE(ABORT, 'test'); END",
        )
        assertTrue(runCatching { repo.backfillWatchRecords(id, date, 1, 3, true, "看完") }.isFailure)
        assertEquals(0, dao.getAnime(id)?.watchedEpisodes)
        assertTrue(dao.getWatchRecordsForAnime(id).isEmpty())
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_second_record")
        assertNotNull(repo.backfillWatchRecords(id, date, 1, 3, true, "看完"))
        assertEquals(3, dao.getWatchRecordsForAnime(id).size)
    }

    @Test fun gapAndRewatchAreHistoricalAndLateUndoPreservesNewProgress() = runBlocking {
        val dao = db.libraryDao()
        val id = dao.insertAnime(AnimeEntity(title = "测试", status = "在看", watchedEpisodes = 1, totalEpisodes = 5))
        val repo = LibraryRepository(db)
        assertNotNull(repo.backfillWatchRecords(id, date, 3, 3, true, "看完"))
        assertNotNull(repo.backfillWatchRecords(id, date.minusDays(1), 3, 3, true, "看完"))
        assertEquals(1, dao.getAnime(id)?.watchedEpisodes)
        val change = requireNotNull(repo.backfillWatchRecords(id, date, 2, 3, true, "看完"))
        assertEquals(3, dao.getAnime(id)?.watchedEpisodes)
        assertNotNull(repo.incrementProgress(id))
        assertFalse(repo.undoEpisodeBackfill(change))
        assertEquals(4, dao.getAnime(id)?.watchedEpisodes)
        assertEquals(4, dao.getWatchRecordsForAnime(id).size)
    }
}
