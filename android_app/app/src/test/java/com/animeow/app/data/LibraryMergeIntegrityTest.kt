package com.animeow.app.data

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.local.*
import com.animeow.app.data.reader.BookBookmarkEntity
import com.animeow.app.data.reader.BookReadingStateEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LibraryMergeIntegrityTest {
    private fun fixture(block: suspend (AniMeowDatabase) -> Unit) = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),
            AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try { block(database) } finally { database.close() }
    }

    @Test fun failureOnLastWriteRollsBackAssociationsAndRetryMergesOnce() = fixture { db ->
        val dao = db.libraryDao()
        val repo = LibraryRepository(db)
        val series = dao.insertSeriesItem(SeriesEntity(name = "测试系列"))
        val keep = dao.insertAnime(AnimeEntity(title = "星海", rating = 86))
        val other = dao.insertAnime(AnimeEntity(title = "星海原名", rating = 95, watchedEpisodes = 2,
            totalEpisodes = 12, seriesId = series, externalSource = "bangumi", externalId = "1234"))
        val tag = dao.insertTag(TagEntity(name = "冷门"))
        dao.insertAnimeTags(listOf(AnimeTagEntity(other, tag)))
        val role = dao.insertCharacter(CharacterEntity(name = "旅人"))
        dao.insertAnimeCharacter(AnimeCharacterEntity(other, role, "主角", voiceActor = "合成配音"))
        val group = dao.insertCharacterGroup(CharacterGroupEntity(name = "群组"))
        dao.insertCharacterGroupWork(CharacterGroupWorkEntity(group, other))
        dao.insertWatchRecord(WatchRecordEntity(animeId = other, episode = 2, recordDate = "2026-01-01T00:00:00Z"))
        dao.upsertEpisodeDetail(EpisodeDetailEntity(other, 2, title = "抵达"))
        val snapshot = dao.getAnimes(listOf(keep, other))
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER stop_merge BEFORE UPDATE OF deletedAt ON animes WHEN NEW.id = $other " +
            "BEGIN SELECT RAISE(ABORT, 'synthetic final write failure'); END")
        val failure = runCatching { repo.mergeAnimes(keep, setOf(other), snapshot) }.exceptionOrNull()
        assertTrue(failure.toString(), failure?.message?.contains("synthetic final write failure") == true)
        assertEquals(snapshot, dao.getAnimes(listOf(keep, other)))
        assertTrue(dao.getTagIdsForAnime(keep).isEmpty())
        assertNull(dao.getAnimeCharacter(keep, role))
        assertTrue(dao.getCharacterGroupWorksForAnime(keep).isEmpty())
        assertTrue(dao.getWatchRecordsForAnime(keep).isEmpty())
        assertTrue(dao.getEpisodeDetails(keep).isEmpty())
        sql.execSQL("DROP TRIGGER stop_merge")
        val merged = requireNotNull(repo.mergeAnimes(keep, setOf(other), snapshot)).target
        assertEquals(86, merged.rating)
        assertEquals(2, merged.watchedEpisodes)
        assertEquals(series, merged.seriesId)
        assertTrue(merged.matchesExternalReference("bangumi", "1234"))
        assertNotNull(dao.getAnime(other)?.deletedAt)
        assertTrue(runCatching { repo.mergeAnimes(keep, setOf(other), snapshot) }.isFailure)
        assertEquals(listOf(tag), dao.getTagIdsForAnime(keep))
        assertEquals("合成配音", dao.getAnimeCharacter(keep, role)?.voiceActor)
        assertEquals(group, dao.getCharacterGroupWorksForAnime(keep).single().groupId)
        assertEquals(2, dao.getWatchRecordsForAnime(keep).single().episode)
        assertEquals("抵达", dao.getEpisodeDetails(keep).single().title)
    }

    @Test fun separateEditionsNeverMixFileLocationBookmarksOrRemoteProgress() = fixture { db ->
        val dao = db.libraryDao()
        val books = db.bookReadingDao()
        suspend fun add() = dao.insertAnime(AnimeEntity(title = "同名", subjectType = "book"))
        val keep = add()
        val sibling = add()
        val duplicate = add()
        val current = BookReadingStateEntity(keep, localFileUri = "content://fixture/a", fileFingerprint = "A",
            chapterIndex = 2, chapterTitle = "旧章", blockIndex = 30, progressPermille = 300,
            legadoBookUrl = "https://example.invalid/a", legadoChapterIndex = 5, updatedAt = "1")
        books.upsertState(current)
        books.upsertState(current.copy(animeId = sibling, localFileUri = "content://fixture/b",
            fileFingerprint = "B", chapterIndex = 90, blockIndex = 70, progressPermille = 900,
            legadoBookUrl = "https://example.invalid/b", legadoChapterIndex = 80))
        books.upsertState(current.copy(animeId = duplicate, localFileUri = "content://fixture/moved",
            chapterIndex = 3, chapterTitle = "新章", blockIndex = 1, charOffset = 5, legadoChapterIndex = 8))
        val mark = BookBookmarkEntity(animeId = keep, chapterIndex = 2, chapterTitle = "旧章",
            snippet = "片段", note = "原笔记", createdAt = "1")
        books.insertBookmark(mark)
        books.insertBookmark(mark.copy(animeId = sibling, note = "另一版本"))
        books.insertBookmark(mark.copy(animeId = duplicate, note = "同段补充"))
        books.insertBookmark(mark.copy(animeId = duplicate, createdAt = "2"))
        LibraryRepository(db).mergeAnimes(keep, setOf(sibling, duplicate))
        val next = requireNotNull(books.getState(keep))
        assertEquals(current.localFileUri, next.localFileUri)
        assertEquals("A", next.fileFingerprint)
        assertEquals(3, next.chapterIndex)
        assertEquals("新章", next.chapterTitle)
        assertEquals(1, next.blockIndex)
        assertEquals(5, next.charOffset)
        assertEquals(300, next.progressPermille)
        assertEquals(current.legadoBookUrl, next.legadoBookUrl)
        assertEquals(8, next.legadoChapterIndex)
        assertEquals(listOf("原笔记", "同段补充").sorted(), books.getBookmarks(keep).mapNotNull { it.note }.sorted())
        assertEquals("另一版本", books.getBookmarks(sibling).single().note)
    }
}
