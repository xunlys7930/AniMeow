package com.animeow.app.data.media

import android.app.Application
import android.graphics.Bitmap
import com.animeow.app.data.preferences.DiscoveryNetworkSettings
import com.animeow.app.data.preferences.PublicDataRoute
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersistentRemoteImageStoreTest {
    @Test
    fun cachedFileReusesMemoryFastPathAndThrottlesLastModifiedUpdates() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cacheDir = File(context.cacheDir, "persistent-store-fast-path-${System.nanoTime()}").apply { mkdirs() }
        val sourceUrl = "https://lain.bgm.tv/pic/cover/c/ab/cd/12345.jpg"
        val canonical = requireNotNull(canonicalRemoteImageUrl(sourceUrl, ""))
        val key = canonical.sha256()
        val cachedFile = File(cacheDir, "$key.jpg")
        try {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            cachedFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap.recycle()

            var now = 2_000_000_000L
            val store = PersistentRemoteImageStore(context, directory = cacheDir, nowProvider = { now })
            val settings = DiscoveryNetworkSettings(publicDataRoute = PublicDataRoute.DIRECT, useBangumiImageProxy = false)

            // Cold hit populates the verified cache and touches lastModified.
            val first = store.resolve(sourceUrl, settings)
            assertEquals(cachedFile.absolutePath, first?.absolutePath)
            assertEquals(now, cachedFile.lastModified())

            // Within 10-minute throttle window: fast path returns without updating lastModified.
            now += 60_000L
            val second = store.resolve(sourceUrl, settings)
            assertEquals(cachedFile.absolutePath, second?.absolutePath)
            assertEquals(2_000_000_000L, cachedFile.lastModified())

            // Past throttle window: fast path updates lastModified again.
            now += 11 * 60_000L
            val third = store.resolve(sourceUrl, settings)
            assertEquals(cachedFile.absolutePath, third?.absolutePath)
            assertEquals(now, cachedFile.lastModified())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun deletedCachedFileInvalidatesFastPathInsteadOfReturningMissingFile() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cacheDir = File(context.cacheDir, "persistent-store-delete-${System.nanoTime()}").apply { mkdirs() }
        val sourceUrl = "http://127.0.0.1:1/unreachable-cover.jpg"
        val canonical = requireNotNull(canonicalRemoteImageUrl(sourceUrl, ""))
        val key = canonical.sha256()
        val cachedFile = File(cacheDir, "$key.jpg")
        try {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            cachedFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap.recycle()

            val store = PersistentRemoteImageStore(context, directory = cacheDir)
            val settings = DiscoveryNetworkSettings(publicDataRoute = PublicDataRoute.DIRECT, useBangumiImageProxy = false)

            assertNotNull(store.resolve(sourceUrl, settings))
            assertTrue(cachedFile.delete())

            // Deleting the file bypasses fast path cleanly and returns null when offline/unreachable.
            assertNull(store.resolve(sourceUrl, settings))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    private fun String.sha256(): String = MessageDigest.getInstance("SHA-256")
        .digest(toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
