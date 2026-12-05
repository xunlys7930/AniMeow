package com.animeow.app.data.reader

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeSourceReference
import com.animeow.app.data.local.encodeAnimeSourceReferences
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.local.matchesExternalReference
import com.animeow.app.data.local.parseAnimeSourceReferences
import com.animeow.app.data.local.sourceReferences
import com.animeow.app.data.reader.ebook.EpubBookParser
import com.animeow.app.data.reader.ebook.ParsedEbookCatalog
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParserException

@Entity(
    tableName = "novelia_volumes",
    indices = [Index(value = ["novelId", "remoteName", "translator"], unique = true)],
)
data class NoveliaVolume(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val novelId: String,
    val remoteName: String,
    val title: String,
    val translator: String,
    val chapterIndex: Int = 0,
    val chapterTitle: String? = null,
    val blockIndex: Int = 0,
    val charOffset: Int = 0,
    val progressPermille: Int = 0,
    val lastReadAt: String? = null,
) {
    val editionLabel: String
        get() = when (translator) {
            "sakura" -> "Sakura"
            "gpt" -> "GPT"
            "youdao" -> "有道"
            "baidu" -> "百度"
            else -> translator
        }

    internal fun readerState(animeId: Long, totalChapters: Int) = BookReadingStateEntity(
        animeId = animeId,
        localFileName = title,
        fileFormat = "EPUB",
        chapterIndex = chapterIndex,
        chapterTitle = chapterTitle,
        totalChapters = totalChapters,
        blockIndex = blockIndex,
        charOffset = charOffset,
        progressPermille = progressPermille,
        lastReadAt = lastReadAt,
        syncProgressToMain = false,
        updatedAt = lastReadAt.orEmpty(),
    )
}

@Entity(
    tableName = "novelia_bookmarks",
    foreignKeys = [ForeignKey(entity = NoveliaVolume::class, parentColumns = ["id"], childColumns = ["volumeId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("volumeId")],
)
data class NoveliaBookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val volumeId: Long,
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndex: Int,
    val charOffset: Int,
    val snippet: String,
    val note: String?,
    val createdAt: String,
)

@Dao
interface NoveliaDao {
    @Query("SELECT * FROM novelia_volumes ORDER BY id DESC")
    fun observeAllVolumes(): Flow<List<NoveliaVolume>>

    @Query("SELECT * FROM novelia_volumes WHERE novelId IN (:novelIds) ORDER BY id")
    fun observeVolumes(novelIds: List<String>): Flow<List<NoveliaVolume>>

    @Query("SELECT * FROM novelia_volumes WHERE novelId = :novelId ORDER BY id")
    fun observeWorkVolumes(novelId: String): Flow<List<NoveliaVolume>>

    @Query("SELECT * FROM novelia_volumes WHERE id = :id")
    suspend fun getVolume(id: Long): NoveliaVolume?

    @Query("SELECT * FROM novelia_volumes WHERE novelId = :novelId ORDER BY id")
    suspend fun getWorkVolumes(novelId: String): List<NoveliaVolume>

    @Insert
    suspend fun insertVolume(volume: NoveliaVolume): Long

    @Query("SELECT * FROM animes WHERE subjectType = 'book' AND (externalId = :novelId OR INSTR(mergedSourcesJson, :novelId) > 0) ORDER BY deletedAt IS NOT NULL, id")
    suspend fun findWorkCandidates(novelId: String): List<AnimeEntity>

    @Query("""
        UPDATE novelia_volumes SET chapterIndex = :chapterIndex, chapterTitle = :chapterTitle, blockIndex = :blockIndex,
            charOffset = :charOffset, progressPermille = :progressPermille, lastReadAt = :lastReadAt
        WHERE id = :id
    """)
    suspend fun saveProgress(
        id: Long,
        chapterIndex: Int,
        chapterTitle: String,
        blockIndex: Int,
        charOffset: Int,
        progressPermille: Int,
        lastReadAt: String,
    )

    @Query("""
        SELECT b.id, :animeId AS animeId, b.chapterIndex, b.chapterTitle, b.blockIndex, b.charOffset, b.snippet, b.note, b.createdAt
        FROM novelia_bookmarks b
        WHERE b.volumeId = :volumeId
        ORDER BY b.chapterIndex, b.blockIndex, b.id
    """)
    fun observeBookmarks(animeId: Long, volumeId: Long): Flow<List<BookBookmarkEntity>>

    @Insert
    suspend fun insertBookmark(bookmark: NoveliaBookmark): Long

    @Query("DELETE FROM novelia_bookmarks WHERE volumeId = :volumeId AND id = :id")
    suspend fun deleteBookmark(volumeId: Long, id: Long)
}

internal data class SavedNoveliaVolume(
    val volume: NoveliaVolume,
    val book: AnimeEntity?,
    val fileBytes: Long?,
)

internal class NoveliaBookUnavailableException(message: String) : IOException(message)

internal class NoveliaLibrary(
    context: Context,
    private val database: AniMeowDatabase = AniMeowDatabase.getInstance(context),
    private val downloadFile: suspend (String, NoveliaFile, NoveliaEdition, File) -> Unit = NoveliaClient(context)::download,
) {
    private val directory = File(context.noBackupFilesDir, "novelia")
    private val dao = database.noveliaDao()
    private val works = database.libraryDao()
    val localFileRevision = changes.asStateFlow()

    fun observeSavedVolumes(): Flow<List<SavedNoveliaVolume>> =
        combine(dao.observeAllVolumes(), works.observeAnimes(), changes) { volumes, books, _ ->
            val bookByNoveliaId = buildMap {
                books.filter { it.subjectType.isBookSubjectType() }.sortedBy(AnimeEntity::id).forEach { book ->
                    book.noveliaIds().forEach { id -> putIfAbsent(id, book) }
                }
            }
            volumes.map { volume ->
                val file = fileFor(volume)
                SavedNoveliaVolume(volume, bookByNoveliaId[volume.novelId], file.takeIf(File::isFile)?.length())
            }
        }.flowOn(Dispatchers.IO)

    suspend fun removeDownload(volume: NoveliaVolume) = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            val path = fileFor(volume).toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("无法移除下载")
            Files.deleteIfExists(path)
            changes.update { it + 1 }
        }
    }

    fun fileFor(volume: NoveliaVolume): File {
        val key = listOf(volume.novelId, volume.remoteName, volume.translator).joinToString("\u0000")
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(directory, "$hash.epub")
    }

    suspend fun readableVolumeIds(volumes: List<NoveliaVolume>): Set<Long> = withContext(Dispatchers.IO) {
        buildSet {
            volumes.forEach { volume ->
                currentCoroutineContext().ensureActive()
                if (isReadable(volume)) add(volume.id)
            }
        }
    }

    private fun isReadable(volume: NoveliaVolume): Boolean = try {
        validateEpub(fileFor(volume), volume.title)
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: XmlPullParserException) {
        false
    }

    suspend fun download(
        detail: NoveliaDetail,
        file: NoveliaFile,
        edition: NoveliaEdition,
        bookId: Long? = null,
    ): Pair<Long, Long> =
        withContext(Dispatchers.IO) {
            downloadLock.withLock {
                val volumes = dao.getWorkVolumes(detail.book.id)
                val existing = volumes.find { it.remoteName == file.volumeId && it.translator == edition.id }
                val parent = downloadWork(detail.book.id, bookId)

                val volume = existing ?: NoveliaVolume(
                    novelId = detail.book.id,
                    remoteName = file.volumeId,
                    title = file.title,
                    translator = edition.id,
                )
                val destination = fileFor(volume)
                val needsDownload = existing == null || !isReadable(existing)
                if (!needsDownload && parent?.matchesExternalReference(NOVELIA_SOURCE, detail.book.id) == true) {
                    return@withLock parent.id to requireNotNull(existing).id
                }

                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法保存电子书")
                val partial = File(directory, destination.name + ".part")
                try {
                    if (needsDownload) {
                        downloadFile(detail.book.id, file, edition, partial)
                        validateEpub(partial, volume.title)
                    }
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        if (needsDownload) {
                            Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                        }
                        try {
                            database.withTransaction {
                                val linked = downloadWork(detail.book.id, bookId)
                                val source = AnimeSourceReference(
                                    title = detail.book.title,
                                    originalTitle = detail.book.originalTitle.takeIf { it.isNotBlank() && it != detail.book.title },
                                    source = NOVELIA_SOURCE,
                                    externalId = detail.book.id,
                                )
                                if (linked != null && !linked.matchesExternalReference(NOVELIA_SOURCE, detail.book.id)) {
                                    val references = parseAnimeSourceReferences(linked.mergedSourcesJson) + source
                                    works.updateAnime(linked.copy(mergedSourcesJson = encodeAnimeSourceReferences(references)))
                                }
                                val animeId = linked?.id ?: works.insertAnime(
                                    AnimeEntity(
                                        title = detail.book.title,
                                        originalTitle = detail.book.originalTitle.takeIf { it.isNotBlank() && it != detail.book.title },
                                        studio = detail.author.takeIf(String::isNotBlank),
                                        status = "想看",
                                        totalEpisodes = 0,
                                        watchedEpisodes = 0,
                                        subjectType = "book",
                                        mediaFormat = "小说",
                                        createdAt = Instant.now().toString(),
                                        mergedSourcesJson = encodeAnimeSourceReferences(listOf(source)),
                                    ),
                                )
                                animeId to (existing?.id ?: dao.insertVolume(volume))
                            }.also {
                                if (needsDownload) changes.update { revision -> revision + 1 }
                            }
                        } catch (error: Exception) {
                            if (needsDownload) destination.delete()
                            throw error
                        }
                    }
                } finally {
                    partial.delete()
                }
            }
        }

    private suspend fun downloadWork(novelId: String, bookId: Long?): AnimeEntity? {
        val book = if (bookId == null) {
            dao.findWorkCandidates(novelId).firstOrNull { it.matchesExternalReference(NOVELIA_SOURCE, novelId) }
        } else {
            works.getAnime(bookId)?.takeIf { it.subjectType.isBookSubjectType() }
                ?: throw NoveliaBookUnavailableException("找不到原书籍，请返回后重试。")
        }
        if (book?.deletedAt != null) {
            throw NoveliaBookUnavailableException("书籍已移入回收站，请先恢复书籍。")
        }
        return book
    }

    companion object {
        private val downloadLock = Mutex()
        private val changes = MutableStateFlow(0L)

        internal fun validateEpub(file: File, title: String): ParsedEbookCatalog {
            ZipFile(file).use { zip ->
                val mime = zip.getEntry("mimetype") ?: throw IOException("文件缺少 EPUB 类型标识")
                val expected = "application/epub+zip".encodeToByteArray()
                val valid = mime.size == expected.size.toLong() && DataInputStream(zip.getInputStream(mime)).use {
                    val actual = ByteArray(expected.size)
                    it.readFully(actual)
                    actual.contentEquals(expected) && it.read() == -1
                }
                if (!valid) {
                    throw IOException("文件不是 EPUB")
                }
            }
            return EpubBookParser.parseCatalog(file, title, requireChapterEntries = true)
        }
    }
}

// Source references survive native backup merges and leave the primary Bangumi link available.
internal const val NOVELIA_SOURCE = "novelia"

internal fun AnimeEntity.noveliaIds(): List<String> = sourceReferences()
    .filter { it.source == NOVELIA_SOURCE }
    .mapNotNull { it.externalId }
    .distinct()
