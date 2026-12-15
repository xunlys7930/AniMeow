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
        assertEquals("第一卷 · Sakura", entries.first().volumeLabel)
        assertEquals("第一卷 · GPT", entries.last().volumeLabel)
        assertEquals("第12卷 · Sakura", volume.copy(title = "小说名 第12卷 序章").displayVolumeLabel())
        assertEquals("封面", volume.copy(chapterTitle = "Cover").readingChapter())
        assertEquals("正文起点", volume.copy(chapterTitle = "Start").readingChapter())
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
            assertEquals(listOf(detail.book.id), linked.downloadedNovelIds())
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
    fun bothSourcesCanAttachToOneBookAndKeepSeparateOfflineProgress() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val database = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        try {
            val works = database.libraryDao()
            val parent = works.insertAnime(AnimeEntity(title = "已有藏品", subjectType = "book", externalSource = "bangumi", externalId = "123"))
            val library = NoveliaLibrary(context, database) { _, file, _, destination -> writeEpub(destination, file.title) }
            val edition = NoveliaEdition("test", "测试版本")
            val file = NoveliaFile("first.epub", "第一卷", listOf(edition))
            val novelia = NoveliaDetail(NoveliaTitle("1054", "作品", ""), "", emptyList(), listOf(file))
            val mojimoon = novelia.copy(book = novelia.book.copy(source = NovelSource.MOJIMOON))
            val (_, noveliaId) = library.download(novelia, file, edition, bookId = parent)
            val (_, mojimoonId) = library.download(mojimoon, file, edition, bookId = parent)
            val reader = BookReaderRepository(context, database, operationLog = null)

            reader.saveReadingPosition(parent, 1, "第二章", 2, 0, 0, 2, true, true, volumeId = mojimoonId)
            reader.addBookmark(parent, 1, "第二章", 0, 0, "重制卷书签", volumeId = mojimoonId)
            val book = requireNotNull(works.getAnime(parent))
            assertEquals("123", book.externalId)
            assertEquals(listOf("1054", "mojimoon:1054"), book.downloadedNovelIds())
            assertEquals(listOf(parent), works.observeAnimes().first().map { it.id })
            val entries = library.observeSavedVolumes().first().associateBy { it.volume.id }
            assertEquals(parent, entries.getValue(mojimoonId).book?.id)
            assertTrue(library.fileFor(entries.getValue(noveliaId).volume) != library.fileFor(entries.getValue(mojimoonId).volume))
            val reopened = BookReaderRepository(context, database, operationLog = null)
            assertEquals(0, reopened.loadNoveliaBook(parent, noveliaId).state.chapterIndex)
            assertEquals(1, reopened.loadNoveliaBook(parent, mojimoonId).state.chapterIndex)
            assertEquals("重制卷书签", reopened.observeBookmarks(parent, mojimoonId).first().single().snippet)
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
            val saved = library.observeSavedVolumes().first()
            val recent = mergeRecentBookReading(emptyList(), saved.mapNotNull { it.book }, saved, 30)
            assertFalse(verifyRecentVolumes(recent, saved, library).first { it.volumeId == firstId }.hasFile)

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

    @Test fun listingReusesOnlyUnchangedSuccessfulChecks() {
        val file = File.createTempFile("listing", ".epub", RuntimeEnvironment.getApplication().cacheDir)
        val cache = VolumeReadabilityCache()
        var checks = 0
        try {
            file.writeText("first")
            assertTrue(cache.check(file) { checks++; true })
            assertTrue(cache.check(file) { error("unchanged") })
            file.writeText("damaged")
            assertFalse(cache.check(file) { checks++; false })
            assertTrue(cache.check(file) { checks++; true })
            assertTrue(file.delete())
            assertFalse(cache.check(file) { error("missing") })
            assertEquals(3, checks)
        } finally {
            file.delete()
        }
    }

    @Test fun twoVolumesTwoEditionsSurviveCacheClearButDownloadsStayOutsideTheBackup() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val copy = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val files = mutableSetOf<File>()
        val archive = File(context.cacheDir, "reading-${UUID.randomUUID()}.zip")
        try {
            val editions = listOf(NoveliaEdition("sakura", "Sakura"), NoveliaEdition("gpt", "GPT"))
            val volumes = (1..2).map { NoveliaFile("0$it.epub", "第${it}卷", editions) }
            val detail = NoveliaDetail(NoveliaTitle(UUID.randomUUID().toString(), "同书", "原名"), "", emptyList(), volumes)
            val library = NoveliaLibrary(context, db) { _, _, edition, target -> writeEpub(target, edition.label) }
            val reader = BookReaderRepository(context, db, operationLog = null)
            val rows = volumes.flatMap { volume -> editions.map { edition -> library.download(detail, volume, edition) } }
            val book = rows.map { it.first }.distinct().single()
            val saved = rows.map { requireNotNull(db.noveliaDao().getVolume(it.second)) }
            assertEquals(4, saved.map { it.id }.distinct().size)
            saved.forEachIndexed { index, volume ->
                files += library.fileFor(volume)
                reader.saveReadingPosition(book, 1, "第二章", 2, 1, index, 3, false, false, volumeId = volume.id)
                reader.addBookmark(book, 1, "第二章", 1, index, "分卷标记$index", volumeId = volume.id)
            }
            val service = com.animeow.app.data.backup.NativeBackupService(context, db)
            service.export(archive, includeFonts = false, includeCovers = false)
            java.util.zip.ZipFile(archive).use { zip ->
                assertFalse(zip.entries().asSequence().any { it.name.endsWith(".epub", true) })
                val tables = JSONObject(zip.getInputStream(zip.getEntry("database.json")).bufferedReader().use { it.readText() })
                assertFalse(tables.has("novelia_volumes"))
                assertFalse(tables.has("novelia_bookmarks"))
            }
            val illustration = File(context.cacheDir, "ebook_cache/images/sample.jpg")
            illustration.parentFile!!.mkdirs()
            illustration.writeText("derived")
            val cache = com.animeow.app.data.maintenance.AppCacheManager(context.cacheDir,
                File(context.filesDir, "covers"), context.getDatabasePath("sample"), { 0L }, {})
            cache.clear(setOf("ebook", "images"))
            assertFalse(illustration.exists())
            assertTrue(archive.isFile)
            assertEquals(saved.map { it.id }.toSet(), library.readableVolumeIds(saved))
            library.removeDownload(saved[0])
            suspend fun restore(target: com.animeow.app.data.backup.NativeBackupService) {
                val prepared = target.prepareRestore(archive)
                try { target.restore(prepared, com.animeow.app.data.backup.NativeRestoreSelection(true, false, false)) }
                finally { target.discard(prepared) }
            }
            restore(service)
            assertEquals(saved.drop(1).map { it.id }.toSet(), library.readableVolumeIds(saved))
            assertEquals(rows[0], library.download(detail, volumes[0], editions[0]))
            saved.forEachIndexed { index, volume ->
                val loaded = reader.loadNoveliaBook(book, volume.id)
                assertEquals(1, loaded.state.blockIndex)
                assertEquals(index, loaded.state.charOffset)
                assertEquals("分卷标记$index", reader.observeBookmarks(book, volume.id).first().single().snippet)
            }
            restore(com.animeow.app.data.backup.NativeBackupService(context, copy))
            assertEquals("同书", copy.libraryDao().getAnime(book)?.title)
            assertTrue(copy.noveliaDao().observeAllVolumes().first().isEmpty())
        } finally {
            db.close()
            copy.close()
            files.forEach { it.delete() }
            archive.delete()
        }
    }

    @Test fun reopenAndRedownloadKeepsParagraphPerEdition() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val name = "n-${System.nanoTime()}.db"
        fun open() = Room.databaseBuilder(context, AniMeowDatabase::class.java, name).build()
        var db = open()
        val files = mutableSetOf<File>()
        try {
            val editions = listOf(NoveliaEdition("sakura", "Sakura"), NoveliaEdition("gpt", "GPT"))
            val file = NoveliaFile("01.epub", "第一卷", editions)
            val detail = NoveliaDetail(NoveliaTitle(UUID.randomUUID().toString(), "同一本书", "原名"), "", emptyList(), listOf(file))
            fun library() = NoveliaLibrary(context, db) { _, _, edition, target -> writeEpub(target, edition.label) }
            val initial = library()
            val (book, first) = initial.download(detail, file, editions.first())
            val (sameBook, other) = initial.download(detail, file, editions.last())
            assertEquals(book, sameBook)
            val reader = BookReaderRepository(context, db, operationLog = null)
            val dao = db.noveliaDao()
            val source = requireNotNull(dao.getVolume(first))
            val sibling = requireNotNull(dao.getVolume(other))
            files += initial.fileFor(source)
            files += initial.fileFor(sibling)
            val key = listOf(source.novelId, source.remoteName, source.translator).joinToString("\u0000")
            val oldHash = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
            assertEquals("$oldHash.epub", initial.fileFor(source).name)
            reader.saveReadingPosition(book, 1, "第二章", 2, 1, 2, 3, false, false, volumeId = first)
            reader.addBookmark(book, 1, "第二章", 1, 2, "回到这一段", volumeId = first)
            reader.saveReadingPosition(book, 0, "第一章", 2, 0, 0, 1, false, false, volumeId = other)
            initial.removeDownload(source)
            db.close()
            db = open()
            val reopened = library()
            assertEquals(setOf(other), reopened.readableVolumeIds(listOf(source, sibling)))
            assertEquals(book to first, reopened.download(detail, file, editions.first()))
            val next = BookReaderRepository(context, db, operationLog = null)
            val loaded = next.loadNoveliaBook(book, first)
            assertEquals(1, loaded.state.chapterIndex)
            assertEquals(1, loaded.state.blockIndex)
            assertEquals(2, loaded.state.charOffset)
            val paragraph = next.loadChapterBlocks(loaded, 1)[loaded.state.blockIndex]
            assertEquals("回到这一段", (paragraph as com.animeow.app.data.reader.ebook.EbookBlock.Paragraph).text)
            assertEquals("回到这一段", next.observeBookmarks(book, first).first().single().snippet)
            assertTrue(next.observeBookmarks(book, other).first().isEmpty())
            assertEquals(0, next.loadNoveliaBook(book, other).state.chapterIndex)
        } finally {
            db.close()
            files.forEach { it.delete() }
            context.deleteDatabase(name)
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
            "two.xhtml" to "<html><body><p>第二章</p><p>回到这一段</p><p>后文</p></body></html>",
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
