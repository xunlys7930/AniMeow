package com.animeow.app.data.fonts

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class AppFontValidationTest {
    private fun fixture(name: String) = sequenceOf(File("src/main/res/font"), File("app/src/main/res/font"))
        .map { File(it, name) }.first { it.isFile }
    private fun font(name: String = "animeow_sans.ttf"): ByteArray = fixture(name).readBytes()

    @Test fun acceptsAllRedistributedSubsets() {
        listOf("animeow_sans.ttf", "animeow_serif.ttf", "animeow_wenkai.ttf").forEach { AppFontValidation.validate(font(it)) }
    }

    @Test fun streamingChecksUseABoundedBufferAndKeepTheExistingDigest() = runBlocking {
        val file = fixture("animeow_serif.ttf")
        val expected = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        RandomAccessFile(file, "r").use { source ->
            AppFontValidation.validate(source)
            source.seek(0)
            var chunks = 0
            val actual = AppFontValidation.digest({ buffer ->
                assertTrue(buffer.size <= 32 * 1024)
                chunks++
                source.read(buffer)
            })
            assertTrue(chunks > 10)
            assertEquals(expected, actual)
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { AppFontValidation.digest({ buffer -> buffer.size }) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { AppFontValidation.digest({ 0 }) }
        }
        Unit
    }

    @Test fun rejectsOverlappingOrDamagedCharacterAndMetricTables() {
        val bytes = font()
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        fun record(tag: String) = (0 until (data.getShort(4).toInt() and 0xffff)).map { 12 + it * 16 }
            .first { String(bytes, it, 4, Charsets.US_ASCII) == tag }
        fun damage(change: (ByteBuffer) -> Unit) {
            val copy = bytes.copyOf()
            change(ByteBuffer.wrap(copy).order(ByteOrder.BIG_ENDIAN))
            assertThrows(IllegalArgumentException::class.java) { AppFontValidation.validate(copy) }
        }
        damage { it.putInt(record("name") + 8, data.getInt(record("head") + 8)) }
        damage { it.putInt(record("hmtx") + 12, 1) }
        damage { it.putShort(data.getInt(record("hhea") + 8) + 34, 0) }
        damage { it.putInt(data.getInt(record("cmap") + 8) + 8, Int.MAX_VALUE) }
        damage { it.putShort(data.getInt(record("maxp") + 8) + 4, 0) }
        damage { it.putInt(record("loca") + 12, 2) }
    }

    @Test fun rejectsTruncatedFilesAndUnsupportedCollections() {
        val bytes = font()
        assertThrows(IllegalArgumentException::class.java) { AppFontValidation.validate(bytes.copyOf(30)) }
        "ttcf".toByteArray().copyInto(bytes)
        assertThrows(IllegalArgumentException::class.java) { AppFontValidation.validate(bytes) }
        assertThrows(IllegalArgumentException::class.java) { AppFontValidation.validate(ByteArray(AppFontValidation.MAX_BYTES + 1)) }
    }

    @Test fun rejectsUnsignedOutOfBoundsOffsetsAndDuplicateTables() {
        val offsetCorrupt = font()
        ByteBuffer.wrap(offsetCorrupt).order(ByteOrder.BIG_ENDIAN).putInt(20, -1)
        assertThrows(IllegalArgumentException::class.java) { AppFontValidation.validate(offsetCorrupt) }
        val duplicate = font()
        duplicate.copyInto(duplicate, destinationOffset = 28, startIndex = 12, endIndex = 16)
        assertThrows(IllegalArgumentException::class.java) { AppFontValidation.validate(duplicate) }
    }

    @Test fun identifiersCannotEscapeThePrivateFontDirectory() {
        assertNull(AppFontValidation.validId("../../font.ttf"))
        assertNull(AppFontValidation.validId("A".repeat(64)))
        assertEquals("a".repeat(64), AppFontValidation.validId("a".repeat(64)))
        assertEquals("字体.ttf", AppFontValidation.displayName("\n/字\\体.ttf\r"))
    }
}
