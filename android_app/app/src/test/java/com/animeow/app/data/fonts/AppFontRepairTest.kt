package com.animeow.app.data.fonts

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import com.animeow.app.util.withDataTransferLock
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFontRepairTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun sameSizeCorruptionFallsBackAndReimportRepairsTheExistingIdentity() = runBlocking {
        val directory = temporary.newFolder()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
        }
        val source = sequenceOf(File("src/main/res/font"), File("app/src/main/res/font"))
            .map { File(it, "animeow_sans.ttf") }.first { it.isFile }
        val store = AppFontStore(context)
        val imported = store.import(Uri.fromFile(source))
        assertNotNull(store.load(imported.id))
        val target = File(directory, "branding/fonts/${imported.id}.font")
        RandomAccessFile(target, "rw").use {
            val position = it.length() - 1
            it.seek(position)
            val byte = it.read()
            it.seek(position)
            it.write(byte xor 1)
        }
        assertEquals(source.length(), target.length())
        assertNull(store.load(imported.id))
        val damaged = temporary.newFile("bad.ttf").apply { writeText("broken") }
        assertTrue(runCatching { store.import(Uri.fromFile(damaged)) }.isFailure)
        assertNull(store.load(imported.id))
        val changes = mutableListOf<String>()
        val listener = launch(start = CoroutineStart.UNDISPATCHED) { AppFontStore.changesFor(imported.id).toList(changes) }
        try {
            assertEquals(listOf(imported.id), changes)
            store.remove("b".repeat(64))
            yield()
            assertEquals(listOf(imported.id), changes)
            assertEquals(imported.id, store.import(Uri.fromFile(source)).id)
            yield()
            assertEquals(listOf(imported.id, imported.id), changes)
        } finally {
            listener.cancel()
        }
        assertEquals(imported, store.list().single())
        withTimeout(10_000) {
            assertNotNull(store.loadForDisplay(imported.id))
            withDataTransferLock { assertNotNull(store.load(imported.id)) }
        }
        assertFalse(target.parentFile!!.listFiles().orEmpty().any { it.extension == "tmp" })
        store.remove(imported.id)
        assertNull(store.load(imported.id))
    }
}
