package com.animeow.app.data.maintenance

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppCacheManagerTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file(path: String) = File(folder.root, path)
    private fun sample(path: String) = file(path).apply {
        requireNotNull(parentFile).mkdirs()
        writeText("abc")
    }
    private var size = 17L
    private fun manager(clear: () -> Unit = { size = 0L }) =
        AppCacheManager(file("cache"), file("covers"), file("db"), { size }, clear)

    @Test fun onlyRebuildableContentIsOfferedEvenWithLegacyIds() = runBlocking {
        val protected = listOf(
            "cache/ebook_cache/books/only.epub", "cache/ebook_cache/txt/text",
            "cache/picked_images/image", "cache/cropped_images/avatar", "cache/native_restore/data",
            "cache/playback_buffer/video", "cache/shared/export", "cache/image_cache/journal",
            "cache/unknown.apk", "cache/cloud_upload/data", "db", "db-wal", "covers/cover",
        ).map(::sample)
        val derived = sample("cache/ebook_cache/images/book/cover")
        val manager = manager()
        val before = manager.scan()
        assertEquals(20L, before.totalCacheBytes)
        assertEquals(9L, before.persistentDataBytes)
        val ids = setOf("images", "ebook", "other", "external", "transfer", "cloud", "updates")
        val result = manager.clear(ids)
        assertEquals(20L, result.clearedBytes)
        assertTrue(result.failedCategories.isEmpty())
        assertTrue(!derived.exists())
        assertTrue(protected.all { it.readText() == "abc" })
        assertEquals(0L, manager.clear(ids).clearedBytes)
    }

    @Test fun partialFailureRetainsRemainingBytesAndNamesCategory() = runBlocking {
        sample("cache/ebook_cache/images/book/cover")
        val result = manager { error("busy") }.clear(setOf("images", "ebook"))
        assertEquals(listOf("在线图片"), result.failedCategories)
        assertEquals(3L, result.clearedBytes)
        assertEquals(17L, result.snapshot.totalCacheBytes)
    }

    @Test fun onlySelectedCategoryIsCleared() = runBlocking {
        val derived = sample("cache/ebook_cache/images/book/cover")
        val result = manager().clear(setOf("images"))
        assertEquals(17L, result.clearedBytes)
        assertEquals(3L, result.snapshot.totalCacheBytes)
        assertTrue(derived.isFile)
    }
}
