package com.animeow.app.data

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class WatchRecordDateEditTest {
    @Test fun editKeepsRecordIdentityAndProgressAndRejectsStaleOrDuplicateEdits() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).build()
        try {
            val dao = db.libraryDao()
            val id = dao.insertAnime(AnimeEntity(title = "测试", status = "在看", watchedEpisodes = 3, totalEpisodes = 8))
            val repo = LibraryRepository(db)
            val date = LocalDate.of(LocalDate.now().year - 2, 12, 31)
            val change = requireNotNull(repo.backfillWatchRecords(id, date, 3, 3, true, "看完"))
            val original = change.records.single()
            repo.changeWatchRecordDate(original, date)
            assertEquals(original, dao.getWatchRecordsForAnime(id).single())
            val edited = date.minusMonths(1).plusDays(1)
            repo.changeWatchRecordDate(original, edited)
            val afterFirstEdit = dao.getWatchRecordsForAnime(id).single()
            assertTrue(runCatching { repo.changeWatchRecordDate(original, date) }.isFailure)
            requireNotNull(repo.backfillWatchRecords(id, date, 3, 3, true, "看完"))
            assertTrue(runCatching { repo.changeWatchRecordDate(afterFirstEdit, date) }.isFailure)
            val corrected = date.plusDays(1)
            repo.changeWatchRecordDate(afterFirstEdit, corrected)
            val saved = dao.getWatchRecordsForAnime(id).first { it.id == original.id }
            assertEquals(corrected.toString(), saved.recordDate)
            assertEquals(date.toString(), saved.originalRecordDate)
            assertEquals(original.recordSyncId, saved.recordSyncId)
            assertEquals(3, dao.getAnime(id)?.watchedEpisodes)
            assertFalse(repo.undoEpisodeBackfill(change))
            val otherDay = date.minusDays(3)
            val extra = requireNotNull(repo.backfillWatchRecords(id, otherDay, 4, 5, true, "看完"))
            assertEquals(5, dao.getAnime(id)?.watchedEpisodes)
            assertTrue(repo.undoEpisodeBackfill(extra))
            assertEquals(3, dao.getAnime(id)?.watchedEpisodes)
            assertEquals(2, dao.getWatchRecordsForAnime(id).size)
        } finally {
            db.close()
        }
    }
}
