package com.animeow.app.data.maintenance

import android.content.Context
import coil.imageLoader
import com.animeow.app.util.runCatchingCancellable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CacheCategory(
    val id: String,
    val label: String,
    val description: String,
    val sizeBytes: Long,
)

data class CacheSnapshot(
    val categories: List<CacheCategory>,
    val persistentDataBytes: Long,
) {
    val totalCacheBytes: Long get() = categories.sumOf(CacheCategory::sizeBytes)
}

data class CacheClearResult(
    val clearedBytes: Long,
    val failedCategories: List<String>,
    val snapshot: CacheSnapshot,
)

@OptIn(coil.annotation.ExperimentalCoilApi::class)
internal class AppCacheManager(
    private val cache: File,
    private val covers: File,
    private val database: File,
    private val imageSize: () -> Long,
    private val clearImages: () -> Unit,
) {
    constructor(context: Context) : this(
        context.applicationContext.cacheDir,
        File(context.applicationContext.filesDir, "covers"),
        context.applicationContext.getDatabasePath("animeow.db"),
        { context.applicationContext.imageLoader.diskCache?.size ?: 0L },
        {
            val loader = context.applicationContext.imageLoader
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        },
    )

    // Never infer ownership from a name. Original books, drafts, live transfers and
    // Media3's buffer can all live under cacheDir.
    private val ebook = File(cache, "ebook_cache")
    private val illustrations = File(ebook, "images")

    suspend fun scan(): CacheSnapshot = withContext(Dispatchers.IO) {
        val illustrationBytes = if (Files.isSymbolicLink(ebook.toPath())) 0L else measure(illustrations)
        CacheSnapshot(
            categories = listOf(
                CacheCategory("images", "在线图片", "封面与角色图片，下次查看时需要联网加载", imageSize()),
                CacheCategory("ebook", "EPUB 插图", "重开章节时从原书提取，保留原书、正文、书签和进度", illustrationBytes),
            ).filter { it.sizeBytes > 0 }.sortedByDescending(CacheCategory::sizeBytes),
            persistentDataBytes = measure(covers) +
                listOf(database, File(database.path + "-wal"), File(database.path + "-shm"))
                    .filter { !Files.isSymbolicLink(it.toPath()) }.sumOf(File::length),
        )
    }

    suspend fun clear(ids: Set<String>): CacheClearResult = withContext(Dispatchers.IO) {
        val selected = scan().categories.filter { it.id in ids }
        val failed = mutableListOf<String>()
        for (category in selected) {
            ensureActive()
            runCatchingCancellable {
                when (category.id) {
                    "images" -> clearImages()
                    "ebook" -> {
                        check(!Files.isSymbolicLink(ebook.toPath()))
                        measure(illustrations, delete = true)
                    }
                }
            }.onFailure { failed.add(category.label) }
        }
        val after = scan()
        val remaining = after.categories.associate { it.id to it.sizeBytes }
        CacheClearResult(
            clearedBytes = selected.sumOf { (it.sizeBytes - (remaining[it.id] ?: 0L)).coerceAtLeast(0L) },
            failedCategories = failed,
            snapshot = after,
        )
    }

    // walkFileTree does not follow symbolic links by default. Leave directories
    // intact so a reader opening a chapter can regenerate illustrations in place.
    private suspend fun measure(root: File, delete: Boolean = false): Long {
        val context = currentCoroutineContext()
        val path = root.toPath()
        if (Files.notExists(path) || Files.isSymbolicLink(path)) return 0L
        var bytes = 0L
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                if (attrs.isRegularFile && file != path) {
                    bytes += attrs.size()
                    if (delete) Files.deleteIfExists(file)
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                if (exc !is java.nio.file.NoSuchFileException) throw exc
                return FileVisitResult.CONTINUE
            }
        })
        return bytes
    }
}
