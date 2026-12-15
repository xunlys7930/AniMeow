package com.animeow.app.data.fonts

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import com.animeow.app.util.runCatchingCancellable
import com.animeow.app.util.withDataTransferLock
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onSubscription
import org.json.JSONObject

data class ImportedAppFont(val id: String, val name: String, val byteSize: Long)

internal object AppFontValidation {
    const val MAX_BYTES = 24 * 1024 * 1024
    private val idPattern = Regex("[a-f0-9]{64}")
    fun validId(value: String?): String? = value?.takeIf(idPattern::matches)
    fun displayName(value: String): String = value.filterNot { it.isISOControl() || it in "/\\" }.trim().take(80).ifBlank { "导入字体" }

    fun validate(bytes: ByteArray) = validate(bytes.size.toLong()) { offset, length ->
        ByteBuffer.wrap(bytes, offset, length).slice().order(ByteOrder.BIG_ENDIAN)
    }

    fun validate(file: RandomAccessFile) = validate(file.length()) { offset, length ->
        file.seek(offset.toLong())
        ByteBuffer.wrap(ByteArray(length).also(file::readFully)).order(ByteOrder.BIG_ENDIAN)
    }

    private data class Table(val offset: Int, val size: Int)
    private fun ByteBuffer.uint16(at: Int) = getShort(at).toInt() and 0xffff

    // Read only the directory (at most 8 KiB) and small fixed-size table headers.
    private fun validate(length: Long, read: (Int, Int) -> ByteBuffer) {
        require(length >= 12) { "字体文件为空或不完整" }
        require(length <= MAX_BYTES) { "字体不能超过 24 MiB" }
        val header = read(0, 12)
        val signature = header.getInt(0)
        require(signature == 0x00010000 || signature == 0x4F54544F) { "请选择 TTF 或 OTF 字体，不支持压缩包、TTC、WOFF" }
        val count = header.uint16(4)
        val start = 12 + count * 16
        require(count in 1..512 && start <= length) { "字体表损坏" }
        val records = read(12, count * 16)
        val tables = mutableMapOf<String, Table>()
        repeat(count) { index ->
            val entry = index * 16
            val tag = String(ByteArray(4) { records[entry + it] }, Charsets.US_ASCII)
            val offset = records.getInt(entry + 8)
            val size = records.getInt(entry + 12)
            require(tag !in tables && offset >= start && size >= 0 && offset.toLong() + size <= length) { "字体表越界或重复" }
            tables[tag] = Table(offset, size)
        }
        var previousEnd = start
        tables.values.filter { it.size > 0 }.sortedBy { it.offset }.forEach {
            require(it.offset >= previousEnd) { "字体表重叠" }
            previousEnd = it.offset + it.size
        }
        fun table(tag: String, minimum: Int): Table =
            requireNotNull(tables[tag]?.takeIf { it.size >= minimum }) { "字体缺少必要数据或表已损坏" }
        fun prefix(tag: String, bytes: Int) = read(table(tag, bytes).offset, bytes)

        val head = prefix("head", 54)
        require(head.getInt(12) == 0x5F0F3CF5 && head.uint16(18) in 16..16384) { "字体头损坏" }
        val glyphs = prefix("maxp", 6).uint16(4)
        val metrics = prefix("hhea", 36).uint16(34)
        require(metrics in 1..glyphs) { "字体度量信息损坏" }
        table("hmtx", 4 * metrics + 2 * (glyphs - metrics))
        val cmap = prefix("cmap", 12)
        val encodings = cmap.uint16(2)
        val firstMap = cmap.getInt(8)
        require(cmap.uint16(0) == 0 && encodings > 0 &&
            firstMap in (4 + 8 * encodings)..(tables.getValue("cmap").size - 4)) { "字体字符映射损坏" }
        val name = prefix("name", 6)
        require(6 + 12 * name.uint16(2) <= tables.getValue("name").size) { "字体名称表损坏" }
        if (signature == 0x00010000) {
            val format = head.uint16(50)
            require(format in 0..1) { "字形索引损坏" }
            table("loca", (glyphs + 1) * (if (format == 0) 2 else 4))
            table("glyf", 1)
        } else {
            table(if ("CFF " in tables) "CFF " else "CFF2", 4)
        }
    }

    // The same bounded stream handles import and cold-start verification. Never allocate
    // a full-size array for the font, even when a document provider reports the wrong size.
    suspend fun digest(read: (ByteArray) -> Int, copyTo: OutputStream? = null): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer)
            if (count < 0) break
            require(count in 1..buffer.size) { "无法读取所选字体" }
            total += count
            require(total <= MAX_BYTES) { "字体不能超过 24 MiB，请选择较小的字体文件" }
            sha.update(buffer, 0, count)
            copyTo?.write(buffer, 0, count)
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }
}

internal class AppFontStore(context: Context) {
    private val appContext = context.applicationContext
    // NativeBackupService already snapshots and rolls back the entire branding directory.
    private val directory get() = File(appContext.filesDir, "branding/fonts")

    suspend fun import(uri: Uri): ImportedAppFont = withContext(Dispatchers.IO) {
        withDataTransferLock {
            mutationMutex.withLock {
                directory.mkdirs()
                val temporary = File.createTempFile("import_", ".tmp", directory)
                try {
                    val id = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        temporary.outputStream().use { output -> AppFontValidation.digest(input::read, output) }
                    } ?: error("无法读取所选字体")
                    val destination = fontFile(id)
                    val others = listFiles().filter { it.id != id }
                    require(others.size < 8 && others.sumOf { it.byteSize } + temporary.length() <= 96L * 1024 * 1024) {
                        "最多保留 8 款字体、合计 96 MiB，请先删除不再使用的字体"
                    }
                    RandomAccessFile(temporary, "r").use { AppFontValidation.validate(it) }
                    requireNotNull(buildTypeface(temporary)) { "系统无法加载此字体，请更换文件" }
                    val name = AppFontValidation.displayName(readDisplayName(uri))
                    currentCoroutineContext().ensureActive()
                    // Both paths are in the same private directory. Replace a corrupt copy
                    // atomically even if its hash-based filename already exists.
                    Files.move(temporary.toPath(), destination.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    changes.emit(id)
                    File(directory, "$id.json").writeText(JSONObject().put("name", name).toString())
                    ImportedAppFont(id, name, destination.length())
                } finally {
                    temporary.delete()
                }
            }
        }
    }

    suspend fun list(): List<ImportedAppFont> = withContext(Dispatchers.IO) { listFiles() }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        withDataTransferLock {
            mutationMutex.withLock {
                require(AppFontValidation.validId(id) != null)
                check(!fontFile(id).exists() || fontFile(id).delete()) { "无法删除字体" }
                changes.emit(id)
                File(directory, "$id.json").delete()
            }
        }
    }

    // UI reads must see the same path throughout validation and construction. Backup
    // restore calls load directly because its caller may already hold the transfer lock.
    suspend fun loadForDisplay(id: String): Typeface? = withDataTransferLock { load(id) }

    suspend fun load(id: String?): Typeface? = withContext(Dispatchers.IO) {
        val validId = AppFontValidation.validId(id) ?: return@withContext null
        runCatchingCancellable {
            val source = fontFile(validId)
            RandomAccessFile(source, "r").use { file ->
                AppFontValidation.validate(file)
                file.seek(0)
                check(AppFontValidation.digest(file::read) == validId)
            }
            currentCoroutineContext().ensureActive()
            buildTypeface(source)
        }.getOrNull()
    }

    // Own the descriptor explicitly instead of relying on Typeface.Builder(fd)'s
    // internal duplicate. Font.Builder loads a single face and preserves its weight.
    private fun buildTypeface(source: File): Typeface? {
        if (android.os.Build.VERSION.SDK_INT < 29) return Typeface.Builder(source).build()
        val font = RandomAccessFile(source, "r").use { input ->
            android.os.ParcelFileDescriptor.dup(input.fd).use { handle ->
                android.graphics.fonts.Font.Builder(handle).build()
            }
        }
        val family = android.graphics.fonts.FontFamily.Builder(font).build()
        return Typeface.CustomFallbackBuilder(family).setStyle(font.style).build()
    }

    private fun fontFile(id: String) = File(directory, "$id.font")
    private fun listFiles(): List<ImportedAppFont> = directory.listFiles().orEmpty().mapNotNull { file ->
        val id = AppFontValidation.validId(file.name.removeSuffix(".font"))?.takeIf { file.extension == "font" } ?: return@mapNotNull null
        val metadata = File(directory, "$id.json")
        val name = runCatching { if (metadata.length() in 1..4096) JSONObject(metadata.readText()).optString("name") else "" }.getOrDefault("")
        ImportedAppFont(id, AppFontValidation.displayName(name), file.length())
    }.sortedBy { it.name }

    private fun readDisplayName(uri: Uri): String = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "导入字体"

    companion object {
        private val mutationMutex = Mutex()
        private val changes = MutableSharedFlow<String>(extraBufferCapacity = 8)

        // Register before the first load, so a repair racing cold start cannot be missed.
        // Importing a different preview must not re-hash or re-layout the active font.
        fun changesFor(id: String) = changes.onSubscription { emit(id) }.filter { it == id }
    }
}
