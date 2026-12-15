package com.animeow.app.data.games

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.local.AniMeowDatabase
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class GameOfflineProgressTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private suspend fun fixture(block: suspend (GameRepository, GameDao, GameEntity) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.gameDao()
            val id = dao.insert(GameEntity(title = "合成游戏", playMinutes = 10))
            block(GameRepository(context, db), dao, dao.get(id)!!)
        } finally { db.close() }
    }

    @Test fun simultaneousIncrementsUseTheLatestRowAndStaleEditorsCannotUndoThem() = runBlocking {
        fixture { repository, dao, opened ->
            val latest = opened.copy(status = "已玩", playMinutes = 120, review = "保留", rating = 9,
                startedOn = "2026-10-17", updatedAt = "2026-10-18T00:00:00Z")
            dao.update(latest)
            listOf(15L, 20L, 30L).map { async { repository.recordPlay(opened, it) } }.awaitAll()
            val saved = dao.get(opened.id)!!
            assertEquals(latest.copy(playMinutes = 185, updatedAt = saved.updatedAt), saved)
            assertTrue(runCatching { repository.save(latest.copy(review = "旧编辑")) }.isFailure)
            assertTrue(runCatching { repository.delete(latest) }.isFailure)
            assertEquals(saved, dao.get(saved.id))
            repository.save(saved.copy(playMinutes = 0))
            assertEquals(0L, dao.get(saved.id)?.playMinutes)
        }
    }

    @Test fun quickPlayRejectsInvalidDurationsSubstitutedIdsAndRemovedGames() = runBlocking {
        fixture { repository, dao, opened ->
            for (minutes in listOf(-1L, 0L, 1441L, Long.MAX_VALUE)) {
                assertTrue(runCatching { repository.recordPlay(opened, minutes) }.isFailure)
            }
            assertTrue(runCatching { repository.recordPlay(opened.copy(syncId = "replaced"), 10) }.isFailure)
            assertEquals(opened, dao.get(opened.id))
            repository.recordPlay(opened, 1440)
            val next = dao.get(opened.id)!!
            assertEquals("在玩", next.status)
            assertTrue(next.startedOn.isNotBlank())
            assertEquals(1450L, next.playMinutes)
            dao.update(next.copy(playMinutes = 60_000_000))
            assertTrue(runCatching { repository.recordPlay(opened, 1) }.isFailure)
            repository.updateSelection(setOf(opened.id), delete = true)
            assertTrue(runCatching { repository.recordPlay(opened, 1) }.isFailure)
            assertTrue(runCatching { repository.save(next) }.isFailure)
            assertNotNull(dao.get(opened.id)?.deletedAt)
            assertEquals(60_000_000L, dao.get(opened.id)?.playMinutes)
        }
    }

    @Test fun offlineTimeAndUnsentRatingSurviveReopeningAndOnlyConfirmedFieldsLeaveTheQueue() = runBlocking {
        val name = "synthetic-game-offline-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AniMeowDatabase::class.java, name).allowMainThreadQueries().build()
        var db = open()
        try {
            val dao = db.gameDao()
            val id = dao.insert(GameEntity(title = "离线游戏", bangumiId = 11, status = "在玩", rating = 9, playMinutes = 65))
            val game = dao.get(id)!!
            val pending = GamePendingSync(id, game.syncId, 11, 21, 31, 3, 9, game.updatedAt)
            dao.enqueue(pending)
            val repository = GameRepository(context, db)
            repository.recordPlay(game, 35)
            val next = dao.pending(21, 31).single()
            assertTrue(next.matches(dao.get(id)!!))
            assertFalse(repository.sendPending(pending, true, true) { _, _ -> fail("陈旧预览不能发送") })
            val failure = runCatching { repository.sendPending(next, true, true) { _, _ -> throw IOException("offline") } }
            assertTrue(failure.exceptionOrNull() is IOException)
            db.close()
            db = open()
            val reopened = GameRepository(context, db)
            assertEquals(100L, db.gameDao().get(id)?.playMinutes)
            assertEquals(listOf(next), db.gameDao().pending(21, 31))
            assertTrue(reopened.sendPending(next, true, false) { type, rate -> assertEquals(3, type); assertNull(rate) })
            val rating = next.copy(collectionType = null)
            assertEquals(listOf(rating), db.gameDao().pending(21, 31))
            assertFalse(reopened.sendPending(rating, true, false) { _, _ -> fail() })
            assertTrue(reopened.sendPending(rating, false, true) { type, rate -> assertNull(type); assertEquals(9, rate) })
            assertEquals(0, db.gameDao().pendingCount())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun lateAcknowledgementCannotDeleteANewerIntentEvenAtTheSameVersion() = runBlocking {
        fixture { repository, dao, opened ->
            val game = opened.copy(bangumiId = 11, rating = 8, status = "在玩")
            dao.update(game)
            val status = GamePendingSync(game.id, game.syncId, 11, 21, 31, 3, null, game.updatedAt)
            val both = status.copy(rate = 8)
            dao.enqueue(status)
            assertTrue(repository.sendPending(status, true, true) { _, _ -> dao.enqueue(both) })
            assertEquals(listOf(both), dao.pending(21, 31))
            dao.enqueue(both.copy(ownerUserId = 22))
            repository.delete(game)
            assertEquals(0, dao.pendingCount())
            assertEquals(game.playMinutes, dao.get(game.id)?.playMinutes)
        }
    }

    @Test fun incompletePaginationNeverReturnsAPartialImport() = runBlocking {
        fun page(total: Int, offset: Int, items: Int) = JSONObject().put("total", total).put("offset", offset)
            .put("data", JSONArray().apply { repeat(items) { put(JSONObject().put("subject_id", offset + it + 1)) } })
        assertTrue(loadGameCollectionRows { page(0, 0, 0) }.isEmpty())
        assertEquals(2, loadGameCollectionRows { page(2, it, 1) }.size)
        for (broken in listOf(page(2, 1, 0), page(2, 0, 1), page(3, 1, 1), page(2, 1, 2), JSONObject().put("data", JSONArray()))) {
            assertTrue(runCatching { loadGameCollectionRows { if (it == 0) page(2, 0, 1) else broken } }.isFailure)
        }
    }

    @Test fun importingMissingFieldsCannotResetRatingOrOverwriteConcurrentEdits() = runBlocking {
        fixture { repository, dao, opened ->
            val game = opened.copy(bangumiId = 11, rating = 8, status = "在玩", review = "心得")
            dao.update(game)
            fun row() = JSONObject().put("subject_id", 11).put("type", 2)
                .put("subject", JSONObject().put("id", 11).put("type", 4).put("name", "合成游戏"))
            suspend fun applyRow(value: JSONObject) = repository.applyGameCollections(
                listOf(value), dao.importVersions().associateBy { it.bangumiId }, 21, 31,
            )
            for (bad in listOf(row().apply { remove("type") }, row().put("type", 0), row().put("type", 2.5),
                row().put("subject_id", 12))) {
                assertEquals(0, applyRow(bad))
            }
            assertEquals(game, dao.get(game.id))
            for (partial in listOf(row(), row().put("rate", JSONObject.NULL), row().put("rate", -1), row().put("rate", "x"))) {
                assertEquals(1, applyRow(partial))
                assertEquals(8, dao.get(game.id)?.rating)
            }
            assertEquals(1, applyRow(row().put("rate", 0)))
            val saved = dao.get(game.id)!!
            assertEquals(game.copy(rating = 0, status = "已玩", updatedAt = saved.updatedAt), saved)
            val before = dao.importVersions().associateBy { it.bangumiId }
            val edited = saved.copy(status = "搁置", updatedAt = "edited", playMinutes = 99, rating = 9)
            dao.update(edited)
            assertEquals(0, repository.applyGameCollections(listOf(row().put("rate", 3)), before, 21, 31))
            assertEquals(edited, dao.get(game.id))
            dao.enqueue(GamePendingSync(game.id, game.syncId, 11, 21, 31, 4, 9, edited.updatedAt))
            assertEquals(0, applyRow(row().put("rate", 3)))
            assertEquals(edited, dao.get(game.id))
        }
    }

    @Test fun badgeClearsWhileAnotherAccountIsStillLoadingAndOnlyCountsTheActiveBinding() = runBlocking {
        fixture { _, dao, game ->
            val versions = MutableStateFlow(0L)
            val first = GamePendingOwner(21, 31)
            val second = GamePendingOwner(22, 32)
            val owner = AtomicReference<GamePendingOwner?>(first)
            val pending = GamePendingSync(game.id, game.syncId, 11, first.user, first.binding, 3, 8, game.updatedAt)
            dao.enqueue(pending)
            dao.enqueue(pending.copy(gameId = 92))
            dao.enqueue(pending.copy(bangumiUserId = 99))
            dao.enqueue(pending.copy(ownerUserId = second.user, bangumiUserId = second.binding))
            val caller = Thread.currentThread()
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val counts = Channel<Int>(Channel.UNLIMITED)
            val job = launch {
                dao.gamePendingCounts(versions) {
                    assertNotSame(caller, Thread.currentThread())
                    if (owner.get() == second) {
                        entered.complete(Unit)
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                    owner.get()
                }.collect { counts.send(it) }
            }
            try {
                withTimeout(5_000) {
                    assertEquals(2, counts.receive())
                    owner.set(second)
                    versions.value++
                    entered.await()
                    assertEquals(0, counts.receive())
                    release.countDown()
                    assertEquals(1, counts.receive())
                    owner.set(null)
                    versions.value++
                    assertEquals(0, counts.receive())
                }
            } finally {
                release.countDown()
                job.cancelAndJoin()
            }
        }
    }

    @Test fun pendingPreviewNeverPublishesRowsAfterRebindingOrLogout() = runBlocking {
        fixture { _, dao, game ->
            val versions = MutableStateFlow(0L)
            val pending = GamePendingSync(game.id, game.syncId, 11, 21, 31, 3, null, game.updatedAt)
            dao.enqueue(pending)
            dao.enqueue(pending.copy(bangumiUserId = 32))
            val caller = Thread.currentThread()
            val owner = GamePendingOwner(21, 31)
            val rows = dao.gamePendingPreview(0, versions) {
                assertNotSame(caller, Thread.currentThread())
                owner
            }
            assertEquals(listOf(pending), rows)
            var reads = 0
            assertNull(dao.gamePendingPreview(0, versions) { if (++reads == 1) owner else owner.copy(binding = 32) })
            assertNull(dao.gamePendingPreview(0, versions) { versions.value++; owner })
            assertNull(dao.gamePendingPreview(0, versions) { error("过期预览不应再读取凭据") })
            assertEquals(2, dao.pendingCount())
        }
    }
}
