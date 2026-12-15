package com.animeow.app.data.reader

import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val RELEASE_REPO = "mojimoon/wenku8-epub"
private const val CATALOG_LIMIT = 8L * 1024 * 1024
private const val CATALOG_TTL_MS = 10 * 60 * 1000L
private const val PAGE_SIZE = 20

internal class MojimoonClient(
    private val loadCatalog: suspend () -> String = ::readMojimoonPage,
) {
    private val mutex = Mutex()
    private var books = emptyMap<String, JSONObject>()
    private var fetchedAt = 0L

    private suspend fun catalog(): Map<String, JSONObject> = mutex.withLock {
        if (books.isEmpty() || SystemClock.elapsedRealtime() - fetchedAt >= CATALOG_TTL_MS) {
            books = parseMojimoonCatalog(loadCatalog())
            fetchedAt = SystemClock.elapsedRealtime()
        }
        books
    }

    suspend fun search(query: String, page: Int): Pair<List<NoveliaTitle>, Boolean> = withContext(Dispatchers.IO) {
        val terms = query.split(Regex("\\s+")).filter(String::isNotBlank)
        val matching = catalog().values.asSequence().filter { item ->
            terms.all { word -> listOf("t", "a", "au", "n").any { item.optString(it).contains(word, ignoreCase = true) } }
        }.drop(page * PAGE_SIZE).take(PAGE_SIZE + 1).map { it.toMojimoonTitle() }.toList()
        matching.take(PAGE_SIZE) to (matching.size > PAGE_SIZE)
    }

    suspend fun detail(id: String): NoveliaDetail = withContext(Dispatchers.IO) {
        val item = catalog()[id] ?: throw IOException("这部作品暂时不在 Mojimoon 目录中")
        parseMojimoonDetail(item)
    }
}

private suspend fun readMojimoonPage(): String =
    getNovelResponse(URL(NovelSource.MOJIMOON.website), setOf("wenku.mojimoon.top"), accept = "text/html") { input, length ->
        ByteArrayOutputStream().use { output ->
            input.copyBounded(output, length, CATALOG_LIMIT)
            output.toString(Charsets.UTF_8.name())
        }
    }

internal suspend fun downloadMojimoonVolume(file: NoveliaFile, destination: File) {
    val url = file.downloadUrl ?: throw IOException("找不到重制卷的下载地址")
    getNovelResponse(URL(url), setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")) { input, length ->
        input.saveNovelFile(destination, length)
    }
}

private val dataScript = Regex("""<script\b[^>]*\sid\s*=\s*["']data["'][^>]*>([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
private val bookNumber = Regex("[0-9]{1,12}")
private val releasePart = Regex("[A-Za-z0-9_-]{1,80}")

internal fun parseMojimoonCatalog(page: String): Map<String, JSONObject> {
    // The catalog page publishes its search and release metadata as a JSON script.
    val raw = dataScript.find(page)?.groupValues?.get(1) ?: throw IOException("暂时无法读取 Mojimoon 目录")
    val items = JSONObject(raw).getJSONArray("items")
    val books = items.mojimoonObjects().filter { bookNumber.matches(it.optString("n")) && it.optString("t").isNotBlank() }
        .associateBy { it.getString("n") }
    if (books.isEmpty()) throw IOException("暂时无法读取 Mojimoon 目录")
    return books
}

internal fun parseMojimoonDetail(item: JSONObject): NoveliaDetail {
    val book = item.toMojimoonTitle()
    val files = item.optJSONArray("B").mojimoonObjects().flatMap { release ->
        val repository = release.optString("r", RELEASE_REPO)
        val tag = release.optString("t", "book-${book.id}")
        val variant = release.optString("d")
        if (repository != RELEASE_REPO || !releasePart.matches(tag) ||
            (variant.isNotEmpty() && !releasePart.matches(variant))) return@flatMap emptyList()
        val volumes = release.optJSONArray("v") ?: return@flatMap emptyList()
        val indices = release.optJSONArray("i")
        val edition = NoveliaEdition("remastered", when {
            variant == "orig" -> "重制 · 原图"
            variant == "noimg" -> "重制 · 无插图"
            variant.toIntOrNull() != null -> "重制 · 插图 ${variant}px"
            else -> "重制 EPUB"
        })
        (0 until volumes.length()).mapNotNull { index ->
            val title = volumes.optJSONArray(index)?.optString(0)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val number = if (indices == null) index + 1 else indices.optInt(index)
            if (number !in 1..99) return@mapNotNull null
            val variantPart = if (variant.isEmpty()) "" else "$variant-"
            val name = "${book.id}-${variantPart}v${number.toString().padStart(2, '0')}.epub"
            NoveliaFile(name, title, listOf(edition), "https://github.com/$repository/releases/download/$tag/$name")
        }
    }.distinctBy(NoveliaFile::volumeId)
    return NoveliaDetail(book, item.optString("au"), emptyList(), files)
}

private fun JSONObject.toMojimoonTitle(): NoveliaTitle =
    NoveliaTitle(getString("n"), getString("t"), optString("a"), NovelSource.MOJIMOON)

private fun JSONArray?.mojimoonObjects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
