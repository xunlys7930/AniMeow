package com.animeow.app.data.local

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.playback.PlaybackCheckpoint
import com.animeow.app.data.playback.PlaybackHistory
import com.animeow.app.data.playback.PlaybackIdentities
import com.animeow.app.data.playback.recordRepeatInterval
import com.animeow.app.data.playback.repeatComplete
import com.animeow.app.ui.calendar.buildCalendarEvents
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class RewatchTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val anime = AnimeEntity(1, "合成动画", status = "永久收藏", watchedEpisodes = 12, totalEpisodes = 12, watchFinishDate = "2025-10-01")
    @Test fun restartUndoAndNextRoundKeepTheFirstViewingIntact() = runBlocking {
        val name = "repeat-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AniMeowDatabase::class.java, name).build()
        var db = open()
        try {
            db.libraryDao().insertAnime(anime)
            var event = requireNotNull(db.rewatch(1, null, RoundAction.START))
            assertNull(db.rewatch(1, null, RoundAction.START))
            val roundId = event.roundId
            repeat(3) {
                val old = event
                event = requireNotNull(db.rewatch(1, old.id, RoundAction.MANUAL))
                assertNull(db.rewatch(1, old.id, RoundAction.MANUAL))
            }
            db.close()
            db = open()
            event = requireNotNull(db.rewatch(1, event.id, RoundAction.UNDO))
            suspend fun rounds() = watchRounds(db.libraryDao().rewatchEvents(1))
            assertEquals("二刷 2/12", rounds().single().summary)
            assertNull(db.rewatch(1, event.id, RoundAction.CANCEL))
            event = requireNotNull(db.rewatch(1, event.id, RoundAction.PAUSE))
            assertNull(db.rewatch(1, event.id, RoundAction.PLAYBACK, 3))
            event = requireNotNull(db.rewatch(1, event.id, RoundAction.RESUME))
            assertNull(db.rewatch(1, event.id, RoundAction.PLAYBACK, 5))
            for (episode in 3..12) {
                event = requireNotNull(db.rewatch(1, event.id, RoundAction.PLAYBACK, episode))
                assertNull(db.rewatch(1, event.id, RoundAction.PLAYBACK, episode))
            }
            assertEquals(RoundState.COMPLETED, rounds().single().state)
            event = requireNotNull(db.rewatch(1, event.id, RoundAction.START))
            assertNotEquals(roundId, event.roundId)
            event = requireNotNull(db.rewatch(1, event.id, RoundAction.MANUAL))
            assertEquals("第 3 轮 1/12", rounds().last().summary)
            val stats = com.animeow.app.ui.statistics.calculateStatistics(listOf(anime), emptyList(), emptyList(), emptyList(),
                rewatchEvents = db.libraryDao().rewatchEvents(1))
            assertEquals(1, stats.totalAnime)
            assertEquals(1, stats.repeatCompletions)
            assertEquals(13, stats.repeatEpisodes)
            assertEquals(12, stats.watchedEpisodes)
            assertEquals(13, buildCalendarEvents(listOf(anime), emptyList(), YearMonth.now(), db.libraryDao().rewatchEvents(1)).count { it.id.startsWith("rewatch-") })
            requireNotNull(db.rewatch(1, event.id, RoundAction.END))
            assertEquals(RoundState.ENDED, rounds().last().state)
            assertEquals(anime, db.libraryDao().getActiveAnimes().single())
            assertTrue(db.libraryDao().getWatchRecords().isEmpty())
            assertTrue(db.libraryDao().getBangumiPendingSyncs().isEmpty())
            db.libraryDao().deleteAnime(1)
            assertTrue(db.libraryDao().rewatchEvents(1).isEmpty())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun repeatCoverageResumesLocallyAndDoesNotLeakAcrossUndoOrEpisodes() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val key = PlaybackIdentities(context).key(anime)
        val history = PlaybackHistory(context)
        try {
            val dao = db.libraryDao()
            dao.insertAnime(anime)
            suspend fun round() = watchRounds(dao.rewatchEvents(anime.id)).last()
            val start = requireNotNull(db.rewatch(anime.id, null, RoundAction.START))
            val first = PlaybackCheckpoint("one", "work", "ep1", 0, 100_000, listOf(0L..100_000L), handled = true)
            val playing = round()
            assertFalse(first.repeatComplete(playing, 1, 100_000))
            val partial = first.recordRepeatInterval(playing, 1, 0, 60_000)
            history.describe(key, anime, "第 1 集")
            history.save(key, partial)
            val paused = requireNotNull(db.rewatch(anime.id, start.id, RoundAction.PAUSE))
            assertEquals(partial, partial.recordRepeatInterval(round(), 1, 60_000, 100_000))
            val resumed = requireNotNull(db.rewatch(anime.id, paused.id, RoundAction.RESUME))
            val active = round()
            assertEquals(start.id, active.progressAnchor)
            val reopened = PlaybackHistory(context)
            val saved = requireNotNull(reopened.readEpisode(key, "one", "work", "ep1"))
            assertEquals(partial, saved)
            assertEquals(saved, reopened.read(key))
            assertNull(reopened.readEpisode(key, "two", "work", "ep1"))
            assertNull(reopened.readEpisode(key, "one", "work", "ep2"))
            assertEquals(saved, saved.recordRepeatInterval(active, null, 60_000, 100_000))
            assertEquals(saved, saved.recordRepeatInterval(active, 2, 60_000, 100_000))
            // Replay 30 seconds, then seek across a gap. Only actual coverage counts.
            val almost = saved.recordRepeatInterval(active, 1, 30_000, 60_000)
                .recordRepeatInterval(active, 1, 71_000, 100_000)
            assertFalse(almost.repeatComplete(active, 1, 100_000))
            val enough = almost.recordRepeatInterval(active, 1, 60_000, 61_000)
            assertTrue(enough.repeatComplete(active, 1, 100_000))
            assertEquals(first.ranges, enough.ranges)
            reopened.save(key, enough)
            val portable = reopened.backupRows(sequenceOf(anime)).getJSONObject(0).getJSONObject("checkpoint")
            assertFalse(portable.has("repeatAnchor"))
            assertFalse(portable.has("repeatRanges"))
            val done = requireNotNull(db.rewatch(anime.id, resumed.id, RoundAction.PLAYBACK, 1))
            assertNull(db.rewatch(anime.id, resumed.id, RoundAction.PLAYBACK, 1))
            assertFalse(enough.repeatComplete(round(), 2, 100_000))
            requireNotNull(db.rewatch(anime.id, done.id, RoundAction.UNDO))
            val retry = round()
            val old = requireNotNull(reopened.read(key))
            assertFalse(old.repeatComplete(retry, 1, 100_000))
            val fresh = old.recordRepeatInterval(retry, 1, 0, 1_000)
            assertEquals(listOf(0L..1_000L), fresh.repeatRanges)
            assertEquals(anime, dao.getAnime(anime.id))
            assertTrue(dao.getBangumiPendingSyncs().isEmpty())
            reopened.remove(key)
            assertNull(reopened.readEpisode(key, "one", "work", "ep1"))
        } finally {
            history.remove(key)
            db.close()
        }
    }

    @Test fun cancellingAnEmptyRoundDoesNotCountAsAViewing() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        try {
            db.libraryDao().insertAnime(anime)
            val first = requireNotNull(db.rewatch(1, null, RoundAction.START))
            val cancelled = requireNotNull(db.rewatch(1, first.id, RoundAction.CANCEL))
            requireNotNull(db.rewatch(1, cancelled.id, RoundAction.START))
            assertEquals("二刷 0/12", watchRounds(db.libraryDao().rewatchEvents(1)).last().summary)
            assertFalse(anime.copy(totalEpisodes = 0).canStartRewatch())
            assertFalse(anime.copy(subjectType = "book").canStartRewatch())
            assertFalse(anime.copy(watchedEpisodes = 8).canStartRewatch())
        } finally { db.close() }
    }
}
