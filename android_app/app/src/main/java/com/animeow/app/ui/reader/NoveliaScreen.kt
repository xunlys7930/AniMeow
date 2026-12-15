package com.animeow.app.ui.reader

import com.animeow.app.ui.theme.LocalContentDensity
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
import androidx.compose.foundation.lazy.rememberLazyListState
import com.animeow.app.ui.visual.VisualScroll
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
import androidx.compose.runtime.key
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
import com.animeow.app.data.reader.MojimoonClient
import com.animeow.app.data.reader.NovelSource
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
import com.animeow.app.ui.games.MediaCategoryTabs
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
    val source: NovelSource = NovelSource.NOVELIA,
    val query: String = "",
    val submittedQuery: String = "",
    val results: List<NoveliaTitle> = emptyList(),
    val nextPage: Int? = null,
    val detail: NoveliaDetail? = null,
    val searching: Boolean = false,
    val workingLabel: String? = null,
    val error: String? = null,
    val activeDownload: Triple<String, String, String>? = null,
    val failedDownload: Triple<String, String, String>? = null,
)

internal class NoveliaViewModel(application: Application, private val savedState: SavedStateHandle) : AndroidViewModel(application) {
    private val novelia = NoveliaClient(application)
    private val mojimoon = MojimoonClient()
    private val library = NoveliaLibrary(application)
    private val dao = AniMeowDatabase.getInstance(application).noveliaDao()
    private val originalBookId = savedState.get<Long>("bookId")?.takeIf { it > 0 }
    private val mutableState = MutableStateFlow(NoveliaUiState(
        source = NovelSource.entries.firstOrNull { it.key == savedState.get<String>("novelSource") } ?: NovelSource.NOVELIA,
        query = savedState.get<String>("query").orEmpty(),
    ))
    val state = mutableState.asStateFlow()
    val savedVolumes = library.observeSavedVolumes()
    val localFileRevision = library.localFileRevision
    private val searches = NoveliaSearchSession(viewModelScope, mutableState) { source, query, page ->
        when (source) {
            NovelSource.NOVELIA -> novelia.search(query, page)
            NovelSource.MOJIMOON -> mojimoon.search(query, page)
        }
    }
    private var operation: Job? = null

    init {
        search()
    }

    fun setQuery(value: String) {
        searches.setQuery(value)
        savedState["query"] = state.value.query
    }

    fun selectSource(source: NovelSource) {
        searches.selectSource(source)
        savedState["novelSource"] = state.value.source.key
    }

    fun observeVolumes(novelId: String) = dao.observeWorkVolumes(novelId)
    fun observeVolumes(novelIds: List<String>) = dao.observeVolumes(novelIds)

    suspend fun readableVolumeIds(volumes: List<NoveliaVolume>) = library.readableVolumeIds(volumes)

    fun search(more: Boolean = false) = searches.search(more)

    fun open(book: NoveliaTitle) = run("正在读取卷目", "无法读取卷目，请重试。") {
        val detail = readDetail(book.source, book.id)
        mutableState.update { it.copy(detail = detail, source = book.source) }
    }

    private suspend fun readDetail(source: NovelSource, id: String): NoveliaDetail = when (source) {
        NovelSource.NOVELIA -> novelia.detail(id)
        NovelSource.MOJIMOON -> mojimoon.detail(id)
    }

    fun download(file: NoveliaFile, edition: NoveliaEdition, onOpen: (Long, Long) -> Unit) {
        val detail = state.value.detail ?: return
        runDownload(Triple(detail.book.storageId, file.volumeId, edition.id), edition.label, detail.book.source) {
            val (animeId, volumeId) = library.download(detail, file, edition, bookId = originalBookId)
            onOpen(animeId, volumeId)
        }
    }

    fun repair(volume: NoveliaVolume, onOpen: (Long) -> Unit = {}) {
        val source = NovelSource.forStorageId(volume.novelId)
        runDownload(volume.downloadKey, volume.editionLabel, source) {
            val id = if (source == NovelSource.NOVELIA) volume.novelId else volume.novelId.removePrefix("${source.key}:")
            val detail = readDetail(source, id)
            val file = detail.files.firstOrNull { it.volumeId == volume.remoteName }
                ?: error("这卷暂时无法重新下载")
            val edition = file.editions.firstOrNull { it.id == volume.translator }
                ?: error("这个版本暂时无法重新下载")
            val (_, volumeId) = library.download(detail, file, edition)
            onOpen(volumeId)
        }
    }

    fun removeDownload(volume: NoveliaVolume) =
        run("正在移除下载", "无法移除下载，请稍后重试。") { library.removeDownload(volume) }

    private fun runDownload(key: Triple<String, String, String>, label: String, source: NovelSource, block: suspend () -> Unit) {
        run("正在准备 $label", "无法打开这一卷，请检查网络和本机空间后重试。", key, source, block)
    }

    fun cancelOperation() {
        if (state.value.searching) searches.cancel() else operation?.cancel()
    }

    fun closeDetail() {
        cancelOperation()
        mutableState.update { it.copy(detail = null, error = null, failedDownload = null) }
    }

    private fun run(
        label: String,
        failureMessage: String,
        downloadKey: Triple<String, String, String>? = null,
        source: NovelSource = state.value.source,
        block: suspend () -> Unit,
    ) {
        if (state.value.searching || state.value.workingLabel != null) return
        mutableState.update { it.copy(workingLabel = label, error = null, activeDownload = downloadKey, failedDownload = null) }
        operation = viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update { it.copy(error = noveliaFailureMessage(error, failureMessage, source), failedDownload = downloadKey) }
            } finally {
                mutableState.update { it.copy(workingLabel = null, activeDownload = null) }
            }
        }
    }
}

internal fun noveliaFailureMessage(error: Exception, fallback: String, source: NovelSource = NovelSource.NOVELIA): String = when (error) {
    is NoveliaBookUnavailableException -> error.message ?: fallback
    is SocketTimeoutException -> "连接 ${source.label} 超时，请稍后重试。"
    is UnknownHostException, is SocketException, is SSLException ->
        "当前网络无法连接 ${source.label}，可切换网络后重试。"
    is NoveliaHttpException -> when (error.status) {
        401, 403 -> "${source.label} 暂时拒绝了访问，可试试网页版。"
        429 -> "${source.label} 请求过于频繁，请稍后再试。"
        in 500..599 -> "${source.label} 暂时无法提供服务，请稍后再试。"
        else -> fallback
    }
    is JSONException -> "暂时无法读取 ${source.label} 返回的内容，请稍后再试。"
    else -> fallback
}

@Composable
internal fun NoveliaScreen(onBack: () -> Unit, openDownloads: Boolean = false) {
    val context = LocalContext.current
    val preferences = remember(context.applicationContext) { NoveliaNoticePreferences(context) }
    var allowed by rememberSaveable { mutableStateOf(!preferences.shouldShow()) }
    if (allowed) {
        NoveliaSearchScreen(onBack = onBack, openDownloads = openDownloads)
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
private fun NoveliaSearchScreen(onBack: () -> Unit, openDownloads: Boolean, model: NoveliaViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    var showDownloads by rememberSaveable { mutableStateOf(openDownloads) }
    val novelId = state.detail?.book?.storageId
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
        onSourceChange = model::selectSource,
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
    onSourceChange: (NovelSource) -> Unit = {},
) {
    val detail = state.detail
    val savedByEdition = remember(volumes) { volumes.associateBy { it.downloadKey } }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val busy = state.searching || state.workingLabel != null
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
                        (if (state.searching) "正在搜索" else state.workingLabel)?.let { label ->
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                            TextButton(onClick = onCancel) { Text("取消") }
                        }
                        state.error?.let { error ->
                            Text(error, color = MaterialTheme.colorScheme.error)
                            if (detail == null) {
                                TextButton(onClick = {
                                    val website = Uri.parse(state.source.website)
                                    val url = if (state.source == NovelSource.NOVELIA) {
                                        website.buildUpon().appendQueryParameter("query", state.query.trim()).build()
                                    } else website
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, url))
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(context, "找不到可打开网页的应用", Toast.LENGTH_SHORT).show()
                                    }
                                }) { Text("在浏览器打开 ${state.source.label}") }
                            }
                        }
                    }
                }
            }
        },
    ) { insets ->
        val pageScale = LocalContentDensity.current.scale
        val resultsState = rememberLazyListState()
        val listState = if (detail == null) resultsState else key(detail.book.storageId) { rememberLazyListState() }
        VisualScroll(listState)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp * pageScale),
            contentPadding = PaddingValues(horizontal = 16.dp * pageScale, vertical = 8.dp * pageScale),
        ) {
            if (detail == null) {
                item("search") {
                    MediaCategoryTabs(
                        items = NovelSource.entries.map { it.key to it.label },
                        selectedKey = state.source.key,
                        onSelected = { key ->
                            focus.clearFocus()
                            onSourceChange(NovelSource.entries.first { it.key == key })
                        },
                        modifier = Modifier.padding(bottom = 8.dp),
                        enabled = state.workingLabel == null,
                        minItemHeight = 48.dp,
                    )
                    OutlinedTextField(
                        value = state.query,
                        enabled = state.workingLabel == null,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (state.source == NovelSource.NOVELIA) "书名" else "书名、作者或编号") },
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
                items(state.results, key = { "result/${it.storageId}" }) { book ->
                    Card(onClick = { onOpen(book) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp * pageScale), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    if (detail.book.source == NovelSource.NOVELIA) {
                        Text("可下载的机翻 EPUB", style = MaterialTheme.typography.titleMedium)
                        if (detail.files.isEmpty()) Text("这部作品暂无可下载的完整机翻卷。")
                    } else {
                        Text("可下载的重制 EPUB", style = MaterialTheme.typography.titleMedium)
                        if (detail.files.isEmpty()) Text("这部作品暂无已发布的重制卷。")
                    }
                }
                items(detail.files, key = { "file/${it.volumeId}" }) { file ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp * pageScale), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(file.title, style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                file.editions.forEach { edition ->
                                    val key = Triple(detail.book.storageId, file.volumeId, edition.id)
                                    val saved = savedByEdition[key]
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
                                    ) {
                                        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                            Text("${edition.label} · $action")
                                            if (saved != null && saved.hasReadingProgress) {
                                                Text(saved.readingSummary(), style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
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
