package com.animeow.app.data.reader

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class NoveliaLibraryTest {
    @Test
    fun detailSeparatesPublicationMetadataAndCompleteEpubTranslations() {
        val detail = NoveliaClient.parseDetail("novel", JSONObject("""
            {
              "title": "原題", "titleZh": "译名", "authors": ["作者"],
              "volumes": [{"title":"第一巻","titleZh":"第一卷"},{"title":"第二巻","titleZh":null}],
              "volumeJp": [
                {"volumeId":"第一巻.epub","total":10,"sakura":10,"gpt":7,"baidu":10},
                {"volumeId":"第二巻.epub","total":10,"gpt":9},
                {"volumeId":"第三巻.txt","total":5,"sakura":5}
              ]
            }
        """.trimIndent()))
        assertEquals("译名", detail.book.title)
        assertEquals(listOf("第一卷", "第二巻"), detail.published)
        assertEquals(listOf("第一巻.epub"), detail.files.map { it.volumeId })
        assertEquals(listOf("sakura", "baidu"), detail.files.single().editions.map { it.id })
    }

    @Test
    fun recentReadingCombinesLocalBooksAndEachReadNoveliaEdition() {
        val book = AnimeEntity(id = 1, title = "小说", subjectType = "book")
        val local = BookReadingStateEntity(
            animeId = book.id,
            localFileUri = "content://books/local",
            lastReadAt = "2026-12-03T00:00:00Z",
            updatedAt = "2026-12-03T00:00:00Z",
        )
        val volume = NoveliaVolume(4, "novel", "one.epub", "第一卷", "sakura",
            chapterTitle = "第七章", lastReadAt = "2026-12-03T00:00:00.100Z")
        val saved = listOf(
            SavedNoveliaVolume(volume, book, null),
            SavedNoveliaVolume(volume.copy(id = 5, translator = "gpt", lastReadAt = "2026-12-02T00:00:00Z"), book, 4096),
            SavedNoveliaVolume(volume.copy(id = 6, lastReadAt = null), book, 4096),
            SavedNoveliaVolume(volume.copy(id = 7), null, 4096),
        )
        val entries = mergeRecentBookReading(listOf(local), listOf(book), saved, limit = 3)
        assertEquals(listOf("novelia/4", "book/1", "novelia/5"), entries.map { it.key })
        assertEquals("第一卷 · Sakura · 第七章", entries.first().description)
        assertFalse(entries.first().hasFile)
        assertTrue(entries.last().hasFile)
        assertEquals(listOf("novelia/4"), mergeRecentBookReading(listOf(local), listOf(book), saved, limit = 1).map { it.key })
    }

    @Test
    fun detailDownloadAttachesCachedEditionToTheOriginalBookAndRetainsProgress() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val database = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        try {
            val works = database.libraryDao()
            val original = works.insertAnime(AnimeEntity(
                title = "原收藏书籍", subjectType = "book", externalSource = "bangumi",
                externalId = "1234", bookReadVolumes = 2,
            ))
            val edition = NoveliaEdition("sakura", "Sakura")
            val file = NoveliaFile("第一卷.epub", "第一卷", listOf(edition))
            val detail = NoveliaDetail(NoveliaTitle(UUID.randomUUID().toString(), "文库书名", ""), "", emptyList(), listOf(file))
            var transfers = 0
            val library = NoveliaLibrary(context, database) { _, _, _, target ->
                transfers++
                writeEpub(target, file.title)
            }

            val (previousDuplicate, volumeId) = library.download(detail, file, edition)
            val reader = BookReaderRepository(context, database, operationLog = null)
            reader.saveReadingPosition(previousDuplicate, 1, "第二章", 2, 0, 0, 2, true, true, volumeId = volumeId)
            reader.addBookmark(previousDuplicate, 1, "第二章", 0, 0, "上一页", volumeId = volumeId)

            assertEquals(original to volumeId, library.download(detail, file, edition, bookId = original))
            assertEquals(1, transfers)
            val linked = requireNotNull(works.getAnime(original))
            assertEquals("1234", linked.externalId)
            assertEquals(2, linked.bookReadVolumes)
            assertEquals(listOf(detail.book.id), linked.noveliaIds())
            assertEquals(1, reader.loadNoveliaBook(original, volumeId).state.chapterIndex)
            assertEquals("上一页", reader.observeBookmarks(original, volumeId).first().single().snippet)
            assertEquals(2, works.observeAnimes().first().size)
            assertTrue(runCatching { library.download(detail, file, edition, bookId = Long.MAX_VALUE) }
                .exceptionOrNull() is NoveliaBookUnavailableException)
            assertEquals(2, works.observeAnimes().first().size)
        } finally {
            database.close()
        }
    }

    @Test
    fun downloadsKeepOneWorkAndIndependentOfflineStateThroughRetryAndLibraryRestore() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val database = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        try {
            val dao = database.noveliaDao()
            val works = database.libraryDao()
            val edition = NoveliaEdition("sakura", "Sakura")
            val firstFile = NoveliaFile("一卷.epub", "第一卷", listOf(edition))
            val secondFile = NoveliaFile("二卷.epub", "第二卷", listOf(edition))
            val detail = NoveliaDetail(
                book = NoveliaTitle(UUID.randomUUID().toString(), "作品", "原題"),
                author = "作者",
                published = emptyList(),
                files = listOf(firstFile, secondFile),
            )
            var downloads = 0
            var interrupted = true
            var corrupt = true
            var cancelFirst = false
            var invalidFirst = false
            val firstPartial = CompletableDeferred<File>()
            val library = NoveliaLibrary(context, database) { _, file, _, destination ->
                downloads++
                when {
                    file == firstFile && cancelFirst -> {
                        destination.writeText("partial")
                        firstPartial.complete(destination)
                        awaitCancellation()
                    }
                    file == firstFile && invalidFirst -> destination.writeText("not an epub")
                    file == secondFile && interrupted -> {
                        destination.writeText("partial")
                        throw IOException("connection interrupted")
                    }
                    file == secondFile && corrupt -> destination.writeText("not an epub")
                    else -> writeEpub(destination, file.title)
                }
            }
            val (animeId, firstId) = library.download(detail, firstFile, edition)
            val reader = BookReaderRepository(context, database, operationLog = null)
            works.updateAnime(requireNotNull(works.getAnime(animeId)).copy(bookReadVolumes = 3, bookReadChapters = 17))
            reader.saveReadingPosition(animeId, 1, "第二章", 2, 0, 0, 2, true, true, volumeId = firstId)
            reader.addBookmark(animeId, 1, "第二章", 0, 0, "书签内容", volumeId = firstId)

            assertEquals(animeId to firstId, library.download(detail, firstFile, edition))
            assertEquals(1, downloads)
            assertTrue(runCatching { library.download(detail, secondFile, edition) }.exceptionOrNull() is IOException)
            interrupted = false
            assertTrue(runCatching { library.download(detail, secondFile, edition) }.exceptionOrNull() is IOException)
            assertEquals(listOf(firstId), dao.getWorkVolumes(detail.book.id).map { it.id })
            assertTrue(reader.loadNoveliaBook(animeId, firstId).catalog.workingFile.isFile)

            corrupt = false
            val (sameAnimeId, secondId) = library.download(detail, secondFile, edition)
            assertEquals(animeId, sameAnimeId)
            assertEquals(4, downloads)
            val reopened = BookReaderRepository(context, database, operationLog = null)
            assertEquals(1, reopened.loadNoveliaBook(animeId, firstId).state.chapterIndex)
            assertEquals(0, reopened.loadNoveliaBook(animeId, secondId).state.chapterIndex)
            assertEquals("书签内容", reopened.observeBookmarks(animeId, firstId).first().single().snippet)
            assertTrue(reopened.observeBookmarks(animeId, secondId).first().isEmpty())
            assertTrue(reopened.observeBookmarks(animeId).first().isEmpty())
            assertEquals(3, works.getAnime(animeId)?.bookReadVolumes)
            assertEquals(17, works.getAnime(animeId)?.bookReadChapters)
            assertNull(database.bookReadingDao().getState(animeId))

            val parent = requireNotNull(works.getAnime(animeId))
            works.clearAnimes()
            works.insertAnimes(listOf(parent.copy(id = animeId + 10, createdAt = "2026-01-01T00:00:00Z", externalSource = "bangumi", externalId = "123")))
            assertTrue(runCatching { reopened.loadNoveliaBook(animeId, firstId) }.isFailure)
            assertEquals(1, reopened.loadNoveliaBook(animeId + 10, firstId).state.chapterIndex)
            assertEquals(animeId + 10 to firstId, library.download(detail, firstFile, edition))
            assertEquals(4, downloads)
            assertEquals("书签内容", reopened.observeBookmarks(animeId + 10, firstId).first().single().snippet)
            val firstVolume = requireNotNull(dao.getVolume(firstId))
            val secondVolume = requireNotNull(dao.getVolume(secondId))
            val firstPath = library.fileFor(firstVolume)
            assertFalse(File(library.fileFor(secondVolume).path + ".part").exists())
            firstPath.writeText("corrupt local EPUB")
            assertEquals(setOf(secondId), library.readableVolumeIds(listOf(firstVolume, secondVolume)))

            invalidFirst = true
            assertTrue(runCatching { library.download(detail, firstFile, edition) }.exceptionOrNull() is IOException)
            assertEquals("corrupt local EPUB", firstPath.readText())
            invalidFirst = false
            library.removeDownload(firstVolume)
            library.removeDownload(firstVolume)
            val listed = library.observeSavedVolumes().first().associateBy { it.volume.id }
            assertNull(listed.getValue(firstId).fileBytes)
            assertEquals(animeId + 10, listed.getValue(firstId).book?.id)
            assertEquals(1, listed.getValue(firstId).volume.chapterIndex)
            assertTrue(listed.getValue(secondId).fileBytes!! > 0)
            assertEquals("书签内容", reopened.observeBookmarks(animeId + 10, firstId).first().single().snippet)
            assertTrue(firstPath.mkdir())
            assertTrue(runCatching { library.removeDownload(firstVolume) }.exceptionOrNull() is IOException)
            assertTrue(firstPath.isDirectory)
            assertTrue(firstPath.delete())

            cancelFirst = true
            val cancelled = launch { library.download(detail, firstFile, edition) }
            val partial = firstPartial.await()
            cancelled.cancelAndJoin()
            assertFalse(partial.exists())
            assertFalse(firstPath.exists())
            cancelFirst = false

            assertEquals(animeId + 10 to firstId, library.download(detail, firstFile, edition))
            assertEquals(setOf(firstId, secondId), library.readableVolumeIds(listOf(firstVolume, secondVolume)))
            firstPath.writeText("corrupt local EPUB")
            assertEquals(animeId + 10 to firstId, library.download(detail, firstFile, edition))
            assertEquals(1, reopened.loadNoveliaBook(animeId + 10, firstId).state.chapterIndex)
            assertEquals("书签内容", reopened.observeBookmarks(animeId + 10, firstId).first().single().snippet)
        } finally {
            database.close()
        }
    }

    private fun writeEpub(file: File, title: String) {
        val entries = mapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""",
            "book.opf" to """
                <package><metadata><title>$title</title></metadata><manifest>
                <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
                <item id="two" href="two.xhtml" media-type="application/xhtml+xml"/>
                </manifest><spine><itemref idref="one"/><itemref idref="two"/></spine></package>
            """.trimIndent(),
            "one.xhtml" to "<html><body><p>第一章</p></body></html>",
            "two.xhtml" to "<html><body><p>第二章</p></body></html>",
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
}
