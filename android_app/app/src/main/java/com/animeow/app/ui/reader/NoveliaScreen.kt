package com.animeow.app.ui.reader

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.reader.NoveliaClient
import com.animeow.app.data.reader.NoveliaBookUnavailableException
import com.animeow.app.data.reader.NoveliaDetail
import com.animeow.app.data.reader.NoveliaEdition
import com.animeow.app.data.reader.NoveliaFile
import com.animeow.app.data.reader.NoveliaHttpException
import com.animeow.app.data.reader.NoveliaLibrary
import com.animeow.app.data.reader.NoveliaTitle
import com.animeow.app.data.reader.NoveliaVolume
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException

internal data class NoveliaUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val results: List<NoveliaTitle> = emptyList(),
    val nextPage: Int? = null,
    val detail: NoveliaDetail? = null,
    val workingLabel: String? = null,
    val error: String? = null,
    val activeDownload: Triple<String, String, String>? = null,
    val failedDownload: Triple<String, String, String>? = null,
)

internal class NoveliaViewModel(application: Application, savedState: SavedStateHandle) : AndroidViewModel(application) {
    private val client = NoveliaClient(application)
    private val library = NoveliaLibrary(application, downloadFile = client::download)
    private val dao = AniMeowDatabase.getInstance(application).noveliaDao()
    private val originalBookId = savedState.get<Long>("bookId")?.takeIf { it > 0 }
    private val mutableState = MutableStateFlow(NoveliaUiState(query = savedState.get<String>("query").orEmpty()))
    val state = mutableState.asStateFlow()
    val savedVolumes = library.observeSavedVolumes()
    val localFileRevision = library.localFileRevision
    private var operation: Job? = null

    init {
        search()
    }

    fun setQuery(value: String) = mutableState.update { it.copy(query = value) }

    fun observeVolumes(novelId: String) = dao.observeWorkVolumes(novelId)
    fun observeVolumes(novelIds: List<String>) = dao.observeVolumes(novelIds)

    suspend fun readableVolumeIds(volumes: List<NoveliaVolume>) = library.readableVolumeIds(volumes)

    fun search(more: Boolean = false) {
        val current = state.value
        val query = if (more) current.submittedQuery else current.query.trim()
        val page = if (more) current.nextPage ?: return else 0
        if (query.isBlank()) return
        run("正在搜索", "搜索失败，请稍后重试。") {
            val (results, hasMore) = client.search(query, page)
            mutableState.update {
                it.copy(
                    submittedQuery = query,
                    results = ((if (more) it.results else emptyList()) + results).distinctBy(NoveliaTitle::id),
                    nextPage = (page + 1).takeIf { hasMore },
                )
            }
        }
    }

    fun open(book: NoveliaTitle) = run("正在读取卷目", "无法读取卷目，请重试。") {
        val detail = client.detail(book.id)
        mutableState.update { it.copy(detail = detail) }
    }

    fun download(file: NoveliaFile, edition: NoveliaEdition, onOpen: (Long, Long) -> Unit) {
        val detail = state.value.detail ?: return
        runDownload(Triple(detail.book.id, file.volumeId, edition.id), edition.label) {
            val (animeId, volumeId) = library.download(detail, file, edition, bookId = originalBookId)
            onOpen(animeId, volumeId)
        }
    }

    fun repair(volume: NoveliaVolume, onOpen: (Long) -> Unit = {}) {
        runDownload(volume.downloadKey, volume.editionLabel) {
            val detail = client.detail(volume.novelId)
            val file = detail.files.firstOrNull { it.volumeId == volume.remoteName }
                ?: error("这卷译本暂时无法重新下载")
            val edition = file.editions.firstOrNull { it.id == volume.translator }
                ?: error("这个译本暂时无法重新下载")
            val (_, volumeId) = library.download(detail, file, edition)
            onOpen(volumeId)
        }
    }

    fun removeDownload(volume: NoveliaVolume) =
        run("正在移除下载", "无法移除下载，请稍后重试。") { library.removeDownload(volume) }

    private fun runDownload(key: Triple<String, String, String>, label: String, block: suspend () -> Unit) {
        run("正在准备 $label 译本", "无法打开译本，请检查网络和本机空间后重试。", key, block)
    }

    fun cancelOperation() {
        operation?.cancel()
    }

    fun closeDetail() {
        cancelOperation()
        mutableState.update { it.copy(detail = null, error = null, failedDownload = null) }
    }

    private fun run(
        label: String,
        failureMessage: String,
        downloadKey: Triple<String, String, String>? = null,
        block: suspend () -> Unit,
    ) {
        if (state.value.workingLabel != null) return
        mutableState.update { it.copy(workingLabel = label, error = null, activeDownload = downloadKey, failedDownload = null) }
        operation = viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update { it.copy(error = noveliaFailureMessage(error, failureMessage), failedDownload = downloadKey) }
            } finally {
                mutableState.update { it.copy(workingLabel = null, activeDownload = null) }
            }
        }
    }
}

internal fun noveliaFailureMessage(error: Exception, fallback: String): String = when (error) {
    is NoveliaBookUnavailableException -> error.message ?: fallback
    is SocketTimeoutException -> "连接 Novelia 超时，请稍后重试。"
    is UnknownHostException, is SocketException, is SSLException ->
        "当前网络无法连接 Novelia，可切换网络后重试。"
    is NoveliaHttpException -> when (error.status) {
        401, 403 -> "Novelia 暂时拒绝了访问，可试试网页版。"
        429 -> "Novelia 请求过于频繁，请稍后再试。"
        in 500..599 -> "Novelia 暂时无法提供服务，请稍后再试。"
        else -> fallback
    }
    is JSONException -> "暂时无法读取 Novelia 返回的内容，请稍后再试。"
    else -> fallback
}

@Composable
internal fun NoveliaScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context.applicationContext) { NoveliaNoticePreferences(context) }
    var allowed by rememberSaveable { mutableStateOf(!preferences.shouldShow()) }
    if (allowed) {
        NoveliaSearchScreen(onBack = onBack)
    } else {
        NoveliaNoticeDialog(
            onDecline = onBack,
            onAccept = { hideForever ->
                preferences.accept(hideForever)
                allowed = true
            },
        )
    }
}

@Composable
private fun NoveliaSearchScreen(onBack: () -> Unit, model: NoveliaViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    var showDownloads by rememberSaveable { mutableStateOf(false) }
    val novelId = state.detail?.book?.id
    val volumes by remember(model, novelId) {
        novelId?.let(model::observeVolumes) ?: flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val context = LocalContext.current
    val downloadGate = rememberNoveliaDownloadGate()
    val navigateBack = if (novelId == null) onBack else model::closeDetail
    BackHandler(novelId != null, navigateBack)
    NoveliaContent(
        state = state,
        volumes = volumes,
        readableIds = rememberReadableNoveliaIds(model, volumes, state.activeDownload),
        onBack = navigateBack,
        onQueryChange = model::setQuery,
        onSearch = model::search,
        onOpen = model::open,
        onCancel = model::cancelOperation,
        onManageDownloads = { showDownloads = true },
        onDownload = { file, edition ->
            downloadGate {
                model.download(file, edition) { animeId, volumeId ->
                    context.startActivity(BookReaderActivity.intent(context, animeId, volumeId))
                }
            }
        },
    )
    if (showDownloads) {
        NoveliaDownloadsSheet(onDismiss = { showDownloads = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NoveliaContent(
    state: NoveliaUiState,
    volumes: List<NoveliaVolume>,
    readableIds: Set<Long>?,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: (Boolean) -> Unit,
    onOpen: (NoveliaTitle) -> Unit,
    onCancel: () -> Unit,
    onDownload: (NoveliaFile, NoveliaEdition) -> Unit,
    onManageDownloads: (() -> Unit)? = null,
) {
    val detail = state.detail
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val busy = state.workingLabel != null
    fun search() {
        focus.clearFocus()
        onSearch(false)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (detail == null) "获取小说" else "文库卷目") },
                navigationIcon = {
                    IconButton(onClick = onBack) { AppIcon(AppIcons.Back, contentDescription = "返回") }
                },
                actions = {
                    if (onManageDownloads != null) {
                        IconButton(onClick = onManageDownloads, enabled = !busy) {
                            AppIcon(AppIcons.Download, contentDescription = "小说下载")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (busy || state.error != null) {
                Surface(tonalElevation = 2.dp) {
                    Column(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        state.workingLabel?.let { label ->
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                            TextButton(onClick = onCancel) { Text("取消") }
                        }
                        state.error?.let { error ->
                            Text(error, color = MaterialTheme.colorScheme.error)
                            if (detail == null) {
                                TextButton(onClick = {
                                    val url = Uri.parse("https://n.novelia.cc/wenku").buildUpon()
                                        .appendQueryParameter("query", state.query.trim())
                                        .build()
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, url))
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(context, "找不到可打开网页的应用", Toast.LENGTH_SHORT).show()
                                    }
                                }) { Text("在浏览器打开 Novelia") }
                            }
                        }
                    }
                }
            }
        },
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (detail == null) {
                item("search") {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Novelia 书名") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                    )
                    Button(onClick = { search() }, enabled = !busy && state.query.isNotBlank()) { Text("搜索") }
                }
            }
            if (detail == null) {
                if (state.submittedQuery.isNotBlank() && state.results.isEmpty() && !busy && state.error == null) {
                    item("empty") { Text("没有找到相关作品。") }
                }
                items(state.results, key = NoveliaTitle::id) { book ->
                    Card(onClick = { onOpen(book) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(book.title, style = MaterialTheme.typography.titleMedium)
                            if (book.originalTitle.isNotBlank() && book.originalTitle != book.title) {
                                Text(book.originalTitle, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                if (state.nextPage != null) {
                    item("more") {
                        OutlinedButton(onClick = { onSearch(true) }, enabled = !busy) { Text("加载更多") }
                    }
                }
            } else {
                item("work") {
                    Text(detail.book.title, style = MaterialTheme.typography.headlineSmall)
                    if (detail.author.isNotBlank()) Text(detail.author, style = MaterialTheme.typography.bodyMedium)
                }
                item("available") {
                    Text("可下载的机翻 EPUB", style = MaterialTheme.typography.titleMedium)
                    if (detail.files.isEmpty()) Text("这部作品暂无可下载的完整机翻卷。")
                }
                items(detail.files, key = { "file/${it.volumeId}" }) { file ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(file.title, style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                file.editions.forEach { edition ->
                                    val key = Triple(detail.book.id, file.volumeId, edition.id)
                                    val saved = volumes.firstOrNull { it.downloadKey == key }
                                    val action = when {
                                        state.activeDownload == key -> if (saved?.id in readableIds.orEmpty()) "打开中" else "下载中"
                                        state.failedDownload == key -> "重试"
                                        saved == null -> "下载"
                                        readableIds == null -> "正在检查"
                                        saved.id in readableIds -> "已下载 · 阅读"
                                        else -> "重新下载"
                                    }
                                    OutlinedButton(
                                        onClick = { onDownload(file, edition) },
                                        enabled = !busy && (saved == null || readableIds != null),
                                    ) { Text("${edition.label} · $action") }
                                }
                            }
                        }
                    }
                }
                if (detail.published.isNotEmpty()) {
                    item("published") { Text("出版卷目", style = MaterialTheme.typography.titleMedium) }
                    items(detail.published) { title -> Text(title, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}
