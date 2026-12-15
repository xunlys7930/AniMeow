package com.animeow.app.data.reader

import android.content.Context
import android.net.Uri
import android.net.http.HttpEngine
import android.os.Build
import androidx.annotation.RequiresApi
import com.animeow.app.BuildConfig
import com.animeow.app.data.reader.ebook.BookFileHasher
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject

internal enum class NovelSource(val key: String, val label: String, val website: String) {
    NOVELIA("novelia", "Novelia", "https://n.novelia.cc/wenku"),
    MOJIMOON("mojimoon", "Mojimoon", "https://wenku.mojimoon.top/"),
    ;

    fun storageId(id: String): String = if (this == NOVELIA) id else "$key:$id"

    companion object {
        fun forStorageId(id: String): NovelSource = if (id.startsWith("${MOJIMOON.key}:")) MOJIMOON else NOVELIA
    }
}

internal data class NoveliaTitle(
    val id: String,
    val title: String,
    val originalTitle: String,
    val source: NovelSource = NovelSource.NOVELIA,
) {
    val storageId get() = source.storageId(id)
}

internal data class NoveliaEdition(val id: String, val label: String)

internal data class NoveliaFile(
    val volumeId: String,
    val title: String,
    val editions: List<NoveliaEdition>,
    val downloadUrl: String? = null,
)

internal data class NoveliaDetail(
    val book: NoveliaTitle,
    val author: String,
    val published: List<String>,
    val files: List<NoveliaFile>,
)

internal class NoveliaHttpException(val status: Int) : IOException("HTTP $status")

private const val NOVELIA_HOST = "n.novelia.cc"

internal class NoveliaClient(context: Context) {
    private val applicationContext = context.applicationContext
    private val base = Uri.parse("https://$NOVELIA_HOST/api/wenku")

    suspend fun search(query: String, page: Int): Pair<List<NoveliaTitle>, Boolean> {
        val uri = base.buildUpon()
            .appendQueryParameter("query", query)
            .appendQueryParameter("page", page.toString())
            .appendQueryParameter("pageSize", "20")
            .appendQueryParameter("level", "0")
            .build()
        val response = getJson(uri)
        val titles = response.getJSONArray("items").objects().map { it.toTitle(it.getString("id")) }
        return titles to (page + 1 < response.getInt("pageNumber"))
    }

    suspend fun detail(id: String): NoveliaDetail = parseDetail(id, getJson(base.buildUpon().appendPath(id).build()))

    suspend fun download(bookId: String, file: NoveliaFile, edition: NoveliaEdition, destination: File) {
        val uri = base.buildUpon().appendPath(bookId).appendPath("file").appendPath(file.volumeId)
            .appendQueryParameter("mode", "zh")
            .appendQueryParameter("translationsMode", "priority")
            .appendQueryParameter("translations", edition.id)
            .appendQueryParameter("filename", file.volumeId)
            .build()
        get(uri) { input, length -> input.saveNovelFile(destination, length) }
    }

    private suspend fun getJson(uri: Uri): JSONObject = get(uri, acceptJson = true) { input, length ->
        JSONObject(java.io.ByteArrayOutputStream().use { output ->
            input.copyBounded(output, length, 2L * 1024 * 1024)
            output.toString(Charsets.UTF_8.name())
        })
    }

    private suspend fun <T> get(
        uri: Uri,
        acceptJson: Boolean = false,
        read: suspend (InputStream, Long) -> T,
    ): T = getNovelResponse(
        URL(uri.toString()),
        setOf(NOVELIA_HOST),
        accept = if (acceptJson) "application/json" else null,
        openConnection = { url ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                NoveliaHttpEngine.openConnection(applicationContext, url)
            } else {
                url.openConnection() as HttpURLConnection
            }
        },
        read = read,
    )

    companion object {
        private val editions = listOf(
            NoveliaEdition("sakura", "Sakura"),
            NoveliaEdition("gpt", "GPT"),
            NoveliaEdition("youdao", "有道"),
            NoveliaEdition("baidu", "百度"),
        )

        internal fun parseDetail(id: String, json: JSONObject): NoveliaDetail {
            val authors = json.optJSONArray("authors") ?: JSONArray()
            return NoveliaDetail(
                book = json.toTitle(id),
                author = (0 until authors.length()).map { authors.getString(it) }.joinToString("、"),
                published = json.optJSONArray("volumes").objects().mapNotNull {
                    it.text("titleZh").ifBlank { it.text("title") }.takeIf(String::isNotBlank)
                },
                files = json.optJSONArray("volumeJp").objects().mapNotNull { volume ->
                    val volumeId = volume.getString("volumeId")
                    val total = volume.optInt("total")
                    val available = editions.filter { total > 0 && volume.optInt(it.id) >= total }
                    if (!volumeId.endsWith(".epub", ignoreCase = true) || available.isEmpty()) null
                    else NoveliaFile(volumeId, volumeId.substringBeforeLast('.'), available)
                }.distinctBy(NoveliaFile::volumeId),
            )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private object NoveliaHttpEngine {
    private var engine: HttpEngine? = null

    @Synchronized
    private fun getEngine(context: Context): HttpEngine =
        engine ?: HttpEngine.Builder(context)
            .addQuicHint(NOVELIA_HOST, 443, 443)
            .build()
            .also { engine = it }

    fun openConnection(context: Context, url: URL): HttpURLConnection =
        getEngine(context).openConnection(url) as HttpURLConnection
}

private fun JSONObject.toTitle(id: String): NoveliaTitle {
    val original = text("title")
    return NoveliaTitle(id, text("titleZh").ifBlank { original }, original)
}

private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key).trim()

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).map(::getJSONObject)

internal suspend fun <T> getNovelResponse(
    address: URL,
    hosts: Set<String>,
    accept: String? = null,
    openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    read: suspend (InputStream, Long) -> T,
): T = withContext(Dispatchers.IO) {
    var url = address
    repeat(5) {
        currentCoroutineContext().ensureActive()
        if (url.protocol != "https" || url.host !in hosts || url.port !in setOf(-1, 443) || url.userInfo != null) {
            throw IOException("下载地址无效")
        }
        val connection = openConnection(url)
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 12_000
        connection.readTimeout = 25_000
        connection.setRequestProperty("User-Agent", "AniMeow/${BuildConfig.VERSION_NAME} (Android)")
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (accept != null) connection.setRequestProperty("Accept", accept)
        try {
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> return@withContext connection.inputStream.use { read(it, connection.contentLengthLong) }
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location") ?: throw IOException("缺少跳转地址")
                    url = URL(url, location)
                }
                else -> throw NoveliaHttpException(connection.responseCode)
            }
        } finally {
            connection.disconnect()
        }
    }
    throw IOException("文库跳转次数过多")
}

internal suspend fun InputStream.saveNovelFile(destination: File, length: Long) {
    destination.outputStream().use { output ->
        copyBounded(output, length, BookFileHasher.MAX_EBOOK_FILE_BYTES)
        output.fd.sync()
    }
}

internal suspend fun InputStream.copyBounded(output: OutputStream, length: Long, limit: Long) {
    if (length > limit) throw IOException("文件过大")
    val coroutine = currentCoroutineContext()
    val buffer = ByteArray(32 * 1024)
    var copied = 0L
    while (true) {
        coroutine.ensureActive()
        val count = read(buffer)
        if (count == -1) break
        copied += count
        if (copied > limit) throw IOException("文件过大")
        output.write(buffer, 0, count)
    }
    if (copied == 0L || (length >= 0 && copied != length)) throw IOException("下载未完成")
}
