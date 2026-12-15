package com.animeow.app.ui.tracker

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.*
import com.animeow.app.data.local.*
import com.animeow.app.data.remote.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class BatchMetadataControllerTest {
    @Test fun hundredItemReportSurvivesRecreationAndNeverReplaysAnUncertainWrite() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val repo = LibraryRepository(db)
            val ids = (1..100).map { db.libraryDao().insertAnime(AnimeEntity(title = "本机样本$it")) }
            val calls = mutableListOf<Long>()
            val controller = BatchMetadataController(scope, repo, search = { anime, _ ->
                calls += anime.id
                when (calls.size) {
                    1 -> throw java.io.IOException("private diagnostic")
                    24 -> awaitCancellation()
                    else -> RemoteFetchResult(emptyList())
                }
            }, report = BatchMetadataReport(app), onError = {}, onFinished = {})
            controller.startBatchMetadataMatch(BatchMetadataOptions(), ids.toSet())
            withTimeout(15000) { while (calls.size < 24) delay(10) }
            val snapshot = requireNotNull(BatchMetadataReport(app).load(repo))
            assertEquals(20, snapshot.completed)
            assertEquals(80, snapshot.count(BatchMetadataOutcome.PENDING))
            assertTrue(snapshot.results.last().detail.contains("核对"))
            controller.cancelBatchMetadataMatch()
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            controller.clearBatchMetadataMessage()
            val receipt = requireNotNull(BatchMetadataReport(app).load(repo))
            assertEquals(ids, receipt.results.map { it.animeId })
            assertEquals(100, receipt.completed + receipt.count(BatchMetadataOutcome.PENDING))
            assertEquals(23, receipt.completed)
            assertEquals(1, receipt.failed)
            assertEquals(22, receipt.unmatched)
            assertEquals("本机样本1", receipt.results.first().title)
            assertTrue(receipt.results.first().detail.contains("来源或保存"))
            assertEquals(ids.take(24), calls)
            val raw = java.io.File(app.noBackupFilesDir, "metadata-library.json").readText()
            assertFalse(raw.contains("本机样本"))
            assertFalse(raw.contains("private diagnostic"))
            val older = BatchMetadataReport(app, 1)
            val token = older.begin()
            val newer = BatchMetadataReport(app, 2)
            newer.save(newer.begin(), receipt)
            older.save(token, snapshot)
            assertNull(older.load(repo))
            assertEquals(23, newer.load(repo)?.completed)
        } finally { scope.cancel(); db.close() }
    }

    @Test fun tagsOnlyWithNoNewTagsLeavesThePublicRatingAndUpdatedCountAlone() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val dao = db.libraryDao()
            val id = dao.insertAnime(AnimeEntity(title = "同源作品", externalSource = "bangumi", externalId = "10",
                rating = 75, sourceRatingJson = """{"source":"bangumi","id":"10","score":7.0}"""))
            val original = dao.getAnime(id)
            val controller = BatchMetadataController(scope, LibraryRepository(db), search = { anime, _ ->
                RemoteFetchResult(listOf(RemoteAnime(RemoteCatalogSource.BANGUMI, "10", anime.title, score = 8.3)))
            }, onError = { throw it }, onFinished = {})
            val fields = RemoteMetadataFields(cover = false, rating = false, episodes = false, studio = false,
                synopsis = false, airDate = false, externalLink = false, tags = true)
            controller.startBatchMetadataMatch(BatchMetadataOptions(fields, true), setOf(id))
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertEquals(BatchMetadataOutcome.UNCHANGED, controller.state.value.results.single().outcome)
            assertEquals(0, controller.state.value.updated)
            assertEquals(original, dao.getAnime(id))
        } finally { scope.cancel(); db.close() }
    }

    @Test fun immediateStopStillReportsFrozenSelectionAndMissingItemsRemainVisibleOnRetry() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val first = db.libraryDao().insertAnime(AnimeEntity(title = "原作品"))
            val selection = linkedSetOf(first, 99L)
            val calls = mutableListOf<Long>()
            val controller = BatchMetadataController(scope, LibraryRepository(db), search = { anime, _ ->
                calls += anime.id
                RemoteFetchResult(emptyList())
            }, onError = { throw it }, onFinished = {})
            controller.startBatchMetadataMatch(BatchMetadataOptions(), selection)
            selection.clear()
            controller.cancelBatchMetadataMatch()
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertTrue(calls.isEmpty())
            assertEquals(setOf(first, 99L), controller.state.value.retryIds)
            controller.retryBatchMetadataMatch()
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertEquals(listOf(first), calls)
            val state = controller.state.value
            assertEquals(2, state.total)
            assertEquals(2, state.completed)
            assertEquals(1, state.failed)
            assertEquals(1, state.unmatched)
            assertTrue(state.results.last().detail.contains("不存在"))
        } finally { scope.cancel(); db.close() }
    }

    @Test fun concurrentMetadataEditsRejectOnlyConflictsWhileProgressAndReviewsSurvive() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val dao = db.libraryDao()
            val first = dao.insertAnime(AnimeEntity(title = "编辑简介"))
            val second = dao.insertAnime(AnimeEntity(title = "修改进度"))
            val third = dao.insertAnime(AnimeEntity(title = "改名"))
            val controller = BatchMetadataController(scope, LibraryRepository(db), search = { anime, _ ->
                dao.updateAnime(when (anime.id) {
                    first -> anime.copy(synopsis = "手写简介")
                    second -> anime.copy(watchedEpisodes = 3, review = "保留评价")
                    else -> anime.copy(title = "另一个标题")
                })
                RemoteFetchResult(listOf(RemoteAnime(RemoteCatalogSource.BANGUMI, anime.id.toString(), anime.title,
                    summary = "来源简介", tags = listOf("来源标签"))))
            }, onError = { throw it }, onFinished = {})
            controller.startBatchMetadataMatch(BatchMetadataOptions(RemoteMetadataFields(tags = true), true), setOf(first, second, third))
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertEquals(setOf(first, third), controller.state.value.retryIds)
            assertEquals(1, controller.state.value.updated)
            assertEquals("手写简介", dao.getAnime(first)?.synopsis)
            assertTrue(dao.getTagIdsForAnime(first).isEmpty())
            assertEquals("来源简介", dao.getAnime(second)?.synopsis)
            assertEquals(3, dao.getAnime(second)?.watchedEpisodes)
            assertEquals("保留评价", dao.getAnime(second)?.review)
            assertNull(dao.getAnime(third)?.synopsis)
        } finally { scope.cancel(); db.close() }
    }

    @Test fun stopDuringSaveCountsTheCommittedRowAndLeavesTheNextPending() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val dao = db.libraryDao()
            val first = dao.insertAnime(AnimeEntity(title = "已保存"))
            val second = dao.insertAnime(AnimeEntity(title = "未开始"))
            lateinit var controller: BatchMetadataController
            val repository = LibraryRepository(db, onPublicMetadata = { controller.cancelBatchMetadataMatch() })
            controller = BatchMetadataController(scope, repository, search = { anime, _ ->
                RemoteFetchResult(listOf(RemoteAnime(RemoteCatalogSource.BANGUMI, anime.id.toString(), anime.title, summary = "已写入")))
            }, onError = { throw it }, onFinished = {})
            controller.startBatchMetadataMatch(BatchMetadataOptions(), setOf(first, second))
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            val state = controller.state.value
            assertEquals(1, state.completed)
            assertEquals(1, state.updated)
            assertEquals(setOf(second), state.retryIds)
            assertEquals("已写入", dao.getAnime(first)?.synopsis)
            assertNull(dao.getAnime(second)?.synopsis)
        } finally { scope.cancel(); db.close() }
    }

    @Test fun skipDoesNotSearchAliasesAndRetryTouchesOnlyUnresolvedItems() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val dao = db.libraryDao()
            val first = dao.insertAnime(AnimeEntity(title = "第一部", originalTitle = "First", watchedEpisodes = 10, totalEpisodes = 12))
            val second = dao.insertAnime(AnimeEntity(title = "第二部"))
            val personalTag = dao.insertTag(TagEntity(name = "个人标签"))
            dao.insertAnimeTags(listOf(AnimeTagEntity(first, personalTag)))
            val calls = mutableListOf<Long>()
            var releaseFirst = false
            var succeeded = emptySet<Long>()
            val controller = BatchMetadataController(scope, LibraryRepository(db), search = { anime, _ ->
                calls += anime.id
                if (anime.id == first && !releaseFirst) awaitCancellation()
                RemoteFetchResult(listOf(RemoteAnime(RemoteCatalogSource.BANGUMI, anime.id.toString(), anime.title,
                    episodes = 6, summary = "公开简介", tags = listOf("来源标签"))))
            }, onError = { throw it }, onFinished = { succeeded = it })
            controller.startBatchMetadataMatch(BatchMetadataOptions(fields = RemoteMetadataFields(tags = true), overwriteExisting = true), setOf(first, second))
            withTimeout(5000) { while (calls.isEmpty()) delay(10) }
            controller.skipCurrentMetadataMatch()
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertEquals(listOf(first, second), calls)
            assertEquals(BatchMetadataOutcome.SKIPPED, controller.state.value.results.first().outcome)
            assertEquals(setOf(first), controller.state.value.retryIds)
            assertEquals(setOf(second), succeeded)
            releaseFirst = true
            controller.retryBatchMetadataMatch()
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertEquals(listOf(first, second, first), calls)
            assertEquals(10, dao.getAnime(first)?.watchedEpisodes)
            assertEquals(6, dao.getAnime(first)?.totalEpisodes)
            assertTrue(personalTag in dao.getTagIdsForAnime(first))
            assertEquals(2, dao.getTagIdsForAnime(first).size)
            assertTrue(controller.state.value.retryIds.isEmpty())
        } finally { scope.cancel(); db.close() }
    }

    @Test fun networkFailureUnmatchedAndStoppedPendingRowsRemainDistinguishable() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val dao = db.libraryDao()
            val ids = (1..3).map { dao.insertAnime(AnimeEntity(title = "作品$it")) }
            var waiting = false
            val controller = BatchMetadataController(scope, LibraryRepository(db), search = { anime, _ ->
                when (anime.id) {
                    ids[0] -> throw java.io.IOException("offline")
                    ids[1] -> RemoteFetchResult(emptyList())
                    else -> { waiting = true; awaitCancellation() }
                }
            }, onError = {}, onFinished = {})
            controller.startBatchMetadataMatch(BatchMetadataOptions(), ids.toSet())
            withTimeout(5000) { while (!waiting) delay(10) }
            controller.cancelBatchMetadataMatch()
            withTimeout(5000) { while (controller.state.value.isRunning) delay(10) }
            assertEquals(listOf(BatchMetadataOutcome.FAILED, BatchMetadataOutcome.UNMATCHED, BatchMetadataOutcome.PENDING), controller.state.value.results.map { it.outcome })
            assertEquals(2, controller.state.value.completed)
            assertEquals(ids.toSet(), controller.state.value.retryIds)
            assertTrue(controller.state.value.message!!.contains("已停止"))
        } finally { scope.cancel(); db.close() }
    }
}
