package com.animeow.app.ui.reader

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.animeow.app.data.reader.ReaderIndent
import com.animeow.app.data.reader.ReaderPageMode
import com.animeow.app.data.reader.ReaderSettings
import com.animeow.app.data.reader.ReaderTheme
import com.animeow.app.data.reader.ebook.EbookBlock
import com.animeow.app.data.reader.ebook.EbookFormat
import com.animeow.app.data.reader.ebook.TxtBookParser
import com.animeow.app.data.reader.legado.LegadoLauncher
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.ZoomableImageViewer
import com.animeow.app.ui.components.AniMeowContinuityEasing
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.preferences.AppearanceViewModel
import com.animeow.app.ui.theme.AniMeowTheme
import java.io.File
import kotlinx.coroutines.launch

class BookReaderActivity : ComponentActivity() {
    private var activeViewModel: BookReaderViewModel? = null
    private var volumePagingEnabled: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val animeId = intent.getLongExtra(EXTRA_ANIME_ID, 0L)
        val volumeId = intent.getLongExtra(EXTRA_VOLUME_ID, 0L).takeIf { it > 0 }
        if (animeId <= 0L) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            val appearance: AppearanceViewModel = viewModel()
            val appearanceSettings by appearance.settings.collectAsStateWithLifecycle()
            AniMeowTheme(appearanceSettings) {
                val readerModel: BookReaderViewModel = viewModel {
                    BookReaderViewModel(application, animeId, volumeId)
                }
                val readerSettings by readerModel.settings.collectAsStateWithLifecycle()
                DisposableEffect(readerModel) {
                    activeViewModel = readerModel
                    onDispose { activeViewModel = null }
                }
                LaunchedEffect(readerSettings.volumeKeyPaging, readerSettings.keepScreenOn) {
                    volumePagingEnabled = readerSettings.volumeKeyPaging
                    if (readerSettings.keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
                MaterialTheme(colorScheme = readerSettings.theme.readerColors()) {
                    CompositionLocalProvider(LocalReaderFontFamily provides rememberReaderFont(readerSettings)) {
                        BookReaderScreen(
                            model = readerModel,
                            onBack = {
                                readerModel.flushProgressNow()
                                finish()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumePagingEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    activeViewModel?.dispatchVolumePage(1)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    activeViewModel?.dispatchVolumePage(-1)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        private const val EXTRA_ANIME_ID = "animeId"
        private const val EXTRA_VOLUME_ID = "noveliaVolumeId"

        fun intent(context: Context, animeId: Long, volumeId: Long? = null): Intent =
            Intent(context, BookReaderActivity::class.java).putExtra(EXTRA_ANIME_ID, animeId).apply {
                if (volumeId != null) putExtra(EXTRA_VOLUME_ID, volumeId)
            }
    }
}

private fun ReaderTheme.readerColors() = (if (lightStatusBars) lightColorScheme() else darkColorScheme()).copy(
    background = backgroundColor,
    onBackground = textColor,
    surface = surfaceColor,
    onSurface = textColor,
    surfaceVariant = backgroundColor,
    onSurfaceVariant = secondaryTextColor,
    surfaceContainerLow = surfaceColor,
    surfaceContainer = surfaceColor,
    surfaceContainerHigh = surfaceColor,
    outlineVariant = secondaryTextColor.copy(alpha = 0.42f),
    primary = accentColor,
    onPrimary = backgroundColor,
    secondaryContainer = backgroundColor,
    onSecondaryContainer = textColor,
)

internal data class ReaderPageSlice(
    val startBlockIndex: Int,
    val blocks: List<Pair<Int, EbookBlock>>,
)

internal fun paginateReaderBlocks(
    blocks: List<EbookBlock>,
    fontSizeSp: Int,
): List<ReaderPageSlice> {
    if (blocks.isEmpty()) return listOf(ReaderPageSlice(0, emptyList()))
    val budgetCharsPerPage = ((22f / fontSizeSp.coerceAtLeast(14).toFloat()) * 420f).toInt().coerceIn(220, 680)
    val pages = ArrayList<ReaderPageSlice>()
    var current = ArrayList<Pair<Int, EbookBlock>>()
    var usedBudget = 0

    fun flush() {
        if (current.isNotEmpty()) {
            pages += ReaderPageSlice(startBlockIndex = current.first().first, blocks = current.toList())
            current = ArrayList()
            usedBudget = 0
        }
    }

    blocks.forEachIndexed { index, block ->
        when (block) {
            is EbookBlock.Illustration -> {
                flush()
                pages += ReaderPageSlice(startBlockIndex = index, blocks = listOf(index to block))
            }
            is EbookBlock.Paragraph -> {
                val cost = block.text.length.coerceAtLeast(36) + if (block.isHeading) 80 else 28
                if (current.isNotEmpty() && usedBudget + cost > budgetCharsPerPage) {
                    flush()
                }
                current += index to block
                usedBudget += cost
            }
        }
    }
    flush()
    return pages.ifEmpty { listOf(ReaderPageSlice(0, emptyList())) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BookReaderScreen(
    model: BookReaderViewModel,
    onBack: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val theme = settings.theme
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    var chromeVisible by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var activeSheet by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingIllustrationPath by remember { mutableStateOf<Pair<String, String>?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.rebindLocalFile(uri)
    }

    val chromeReveal = rememberReaderChromeReveal(
        visible = chromeVisible,
        interceptBack = activeSheet == null && viewingIllustrationPath == null && (chromeVisible || fullscreen),
    ) {
        if (chromeVisible) chromeVisible = false else fullscreen = false
    }
    val chromeMovingOrShown by remember(chromeReveal) { derivedStateOf { chromeReveal.value > 0f } }
    val chromeFullyShown by remember(chromeReveal) { derivedStateOf { chromeReveal.value >= 1f } }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        model.consumeToast()
    }

    val controller = remember(activity) {
        activity?.let { WindowCompat.getInsetsController(it.window, it.window.decorView) }
    }
    DisposableEffect(controller) {
        val previousStatus = controller?.isAppearanceLightStatusBars
        val previousNavigation = controller?.isAppearanceLightNavigationBars
        val previousBehavior = controller?.systemBarsBehavior
        onDispose {
            if (controller != null && previousStatus != null && previousNavigation != null && previousBehavior != null) {
                controller.isAppearanceLightStatusBars = previousStatus
                controller.isAppearanceLightNavigationBars = previousNavigation
                controller.systemBarsBehavior = previousBehavior
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    LaunchedEffect(controller, fullscreen, theme.lightStatusBars) {
        if (controller != null) {
            controller.isAppearanceLightStatusBars = theme.lightStatusBars
            controller.isAppearanceLightNavigationBars = theme.lightStatusBars
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) controller.hide(WindowInsetsCompat.Type.systemBars())
            else controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                model.flushProgressNow()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.backgroundColor),
    ) {
        when {
            state.loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = theme.accentColor)
                    Text("正在解析电子书章节…", color = theme.secondaryTextColor)
                }
            }
            state.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(AppIcons.Book, contentDescription = null, tint = theme.accentColor, modifier = Modifier.size(44.dp))
                    Text(
                        state.errorMessage.orEmpty(),
                        color = theme.textColor,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onBack) { Text("返回详情") }
                        if (state.requiresFileRebind) {
                            Button(onClick = { filePicker.launch(arrayOf("application/epub+zip", "text/plain", "*/*")) }) {
                                Text("选择电子书文件")
                            }
                        } else {
                            Button(onClick = { model.loadBook() }) { Text("重试") }
                        }
                    }
                }
            }
            else -> {
                Box(Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxSize()) {
                    if (settings.pageMode == ReaderPageMode.HORIZONTAL_PAGE) {
                        HorizontalPagedReaderBody(
                            state, settings, model, chromeVisible,
                            onToggleChrome = { chromeVisible = !chromeVisible },
                            onOpenIllustration = { path, label -> viewingIllustrationPath = path to label },
                        )
                    } else {
                        VerticalScrollReaderBody(
                            state, settings, chromeVisible,
                            pageEvents = model.volumePageEvents,
                            onPositionChanged = model::onViewportPositionChanged,
                            onRetryChapter = model::retryAdjacentChapter,
                            onToggleChrome = { chromeVisible = !chromeVisible },
                            onOpenIllustration = { path, label -> viewingIllustrationPath = path to label },
                        )
                    }
                }
            }
        }

        if (!state.loading && state.errorMessage == null && !chromeFullyShown) {
            ReaderStatusBar(
                state,
                onMenu = { chromeVisible = true },
                modifier = Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = 1f - chromeReveal.value },
            )
        }

        // 唤出式顶栏与底栏菜单
        if ((chromeVisible || chromeMovingOrShown) && !state.loading && state.errorMessage == null) {
            Box(Modifier.align(Alignment.TopCenter).readerChromeSlide(chromeReveal, top = true)) {
                ReaderTopChromeBar(
                    state = state,
                    fullscreen = fullscreen,
                    onBack = onBack,
                    onToggleBookmark = model::toggleBookmarkAtCurrentPosition,
                    onToggleFullscreen = {
                        fullscreen = !fullscreen
                        chromeVisible = false
                    },
                    onOpenCharsetSheet = { activeSheet = "charset" },
                    onOpenInLegado = {
                        LegadoLauncher.openLegado(context, state.legadoBookUrl.orEmpty()).feedback?.let { message ->
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    },
                )
            }
            Box(Modifier.align(Alignment.BottomCenter).readerChromeSlide(chromeReveal, top = false)) {
                ReaderBottomChromeBar(
                    state = state,
                    theme = theme,
                    onBack = onBack,
                    onSeekChapter = { model.openChapter(it, targetBlockIndex = 0, recordUndo = true) },
                    onSeekBlock = model::jumpToBlockInCurrentChapter,
                    onUndoJump = model::undoJump,
                    onOpenToc = { activeSheet = "toc" },
                    onOpenIllustrations = { activeSheet = "illustrations" },
                    onToggleDayNight = model::toggleDayNight,
                    onOpenSettings = { activeSheet = "settings" },
                )
            }
        }
    }

    if (activeSheet == "toc") {
        ReaderTocAndBookmarksSheet(
            state = state,
            onDismiss = { activeSheet = null },
            onSelectChapter = { idx ->
                activeSheet = null
                chromeVisible = false
                model.openChapter(idx, targetBlockIndex = 0, recordUndo = true)
            },
            onSelectBookmark = { bm ->
                activeSheet = null
                chromeVisible = false
                model.openChapter(bm.chapterIndex, targetBlockIndex = bm.blockIndex, recordUndo = true)
            },
            onDeleteBookmark = model::removeBookmark,
        )
    }

    if (activeSheet == "settings") {
        ReaderAppearanceSheet(
            settings = settings,
            model = model,
            importingFont = state.importingFont,
            onDismiss = { activeSheet = null },
            onPickAnotherFile = {
                activeSheet = null
                chromeVisible = false
                filePicker.launch(arrayOf("application/epub+zip", "text/plain", "*/*"))
            },
        )
    }

    if (activeSheet == "illustrations") {
        ReaderIllustrationsSheet(
            model = model,
            onOpenImage = { path, label -> viewingIllustrationPath = path to label },
            onDismiss = { activeSheet = null },
        )
    }

    if (activeSheet == "charset") {
        ReaderCharsetSheet(
            currentCharset = state.detectedCharset,
            onSelect = { chosen ->
                activeSheet = null
                model.switchTxtCharset(chosen)
            },
            onDismiss = { activeSheet = null },
        )
    }

    viewingIllustrationPath?.let { (filePath, title) ->
        ZoomableImageViewer(
            imageUrl = File(filePath).toURI().toString(),
            title = title,
            onDismiss = { viewingIllustrationPath = null },
        )
    }
}

@Composable
private fun HorizontalPagedReaderBody(
    state: BookReaderUiState,
    settings: ReaderSettings,
    model: BookReaderViewModel,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onOpenIllustration: (String, String) -> Unit,
) {
    val pages = remember(state.currentBlocks, settings.fontSizeSp) {
        paginateReaderBlocks(state.currentBlocks, settings.fontSizeSp)
    }
    val initialPage = remember(pages, state.requestedScrollBlockIndex, state.scrollRequestToken) {
        pages.indexOfLast { it.startBlockIndex <= state.requestedScrollBlockIndex }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = initialPage) { pages.size }
    val scope = rememberCoroutineScope()
    val latestChrome by rememberUpdatedState(chromeVisible)
    val latestToggleChrome by rememberUpdatedState(onToggleChrome)
    val chapterLoading by rememberUpdatedState(state.chapterLoading)
    val turnAnimation by rememberUpdatedState(motionAnimationSpec<Float>(240, AniMeowContinuityEasing))

    LaunchedEffect(state.scrollRequestToken, pages) {
        if (initialPage !in pages.indices) return@LaunchedEffect
        pagerState.scrollToPage(initialPage)
        snapshotFlow { pagerState.currentPage }.collect { page ->
            pages.getOrNull(page)?.let { slice ->
                model.onViewportPositionChanged(
                    ReaderJumpPoint(state.currentChapterIndex, slice.startBlockIndex),
                    state.scrollRequestToken,
                )
            }
        }
    }

    fun stepPage(delta: Int) {
        if (chapterLoading) return
        val next = pagerState.currentPage + delta
        when {
            next in 0 until pages.size -> scope.launch { pagerState.animateScrollToPage(next, animationSpec = turnAnimation) }
            next < 0 && state.currentChapterIndex > 0 ->
                model.openChapter(state.currentChapterIndex - 1, targetBlockIndex = Int.MAX_VALUE, recordUndo = false)
            next >= pages.size && state.currentChapterIndex < state.chapters.lastIndex ->
                model.openChapter(state.currentChapterIndex + 1, targetBlockIndex = 0, recordUndo = false)
        }
    }

    LaunchedEffect(model, pages.size, state.currentChapterIndex) {
        model.volumePageEvents.collect { delta -> stepPage(delta) }
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(pages.size, state.currentChapterIndex) {
                detectTapGestures { offset ->
                    val width = size.width.coerceAtLeast(1)
                    when {
                        latestChrome -> latestToggleChrome()
                        offset.x < width * 0.28f -> stepPage(-1)
                        offset.x > width * 0.72f -> stepPage(1)
                        else -> latestToggleChrome()
                    }
                }
            },
    ) { pageIdx ->
        val slice = pages[pageIdx]
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(
                    start = settings.horizontalMarginDp.dp,
                    end = settings.horizontalMarginDp.dp,
                    top = 20.dp,
                    bottom = 80.dp,
                )
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.dp),
        ) {
            if (pageIdx == 0) {
                Text(
                    text = state.currentChapterTitle,
                    color = settings.theme.textColor,
                    fontSize = (settings.fontSizeSp + 3).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = LocalReaderFontFamily.current,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            slice.blocks.forEach { (_, block) ->
                ReaderBlockItem(
                    block = block,
                    settings = settings,
                    chapterTitle = state.currentChapterTitle,
                    onOpenIllustration = onOpenIllustration,
                )
            }
            Spacer(Modifier.weight(1f, fill = false))
            Text(
                text = "第 ${pageIdx + 1} / ${pages.size} 页",
                color = settings.theme.secondaryTextColor.copy(alpha = 0.7f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

@Composable
internal fun ReaderBlockItem(
    block: EbookBlock,
    settings: ReaderSettings,
    chapterTitle: String,
    onOpenIllustration: (String, String) -> Unit,
) {
    val theme = settings.theme
    when (block) {
        is EbookBlock.Paragraph -> {
            if (block.isHeading && block.text == chapterTitle.trim()) return
            val firstCharacter = block.text.trimStart().firstOrNull()
            val indent = !block.isHeading && block.text.firstOrNull()?.isWhitespace() != true && when (settings.indent) {
                ReaderIndent.ALL -> true
                ReaderIndent.NOVEL -> firstCharacter != null && firstCharacter !in "「『“‘\""
                ReaderIndent.NONE -> false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                !block.isHeading && containsCjkText(block.text)
            ) {
                CharacterJustifiedReaderParagraph(block.text, settings, indent)
                return
            }
            Text(
                text = block.text,
                color = theme.textColor,
                fontSize = if (block.isHeading) (settings.fontSizeSp + 2).sp else settings.fontSizeSp.sp,
                lineHeight = (settings.fontSizeSp * settings.lineHeightMultiplier).sp,
                fontWeight = if (block.isHeading) FontWeight.SemiBold else FontWeight.Normal,
                fontFamily = LocalReaderFontFamily.current,
                style = MaterialTheme.typography.bodyLarge.copy(textIndent = if (indent) TextIndent(firstLine = 2.em) else TextIndent.None),
            )
        }
        is EbookBlock.Illustration -> {
            var unavailable by remember(block.cacheFilePath) { mutableStateOf(false) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.surfaceColor)
                    .clickable(enabled = !unavailable) {
                        onOpenIllustration(block.cacheFilePath, block.altText ?: chapterTitle)
                    }
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AsyncImage(
                    model = File(block.cacheFilePath),
                    onError = { unavailable = true },
                    onSuccess = { unavailable = false },
                    contentDescription = block.altText ?: "章节插图",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 520.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
                Text(
                    text = if (unavailable) "插图无法加载 · ${block.altText ?: "可继续阅读正文"}" else block.altText?.let { "$it · 点按放大查看" } ?: "点按插图全屏双指缩放",
                    color = theme.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderTocAndBookmarksSheet(
    state: BookReaderUiState,
    onDismiss: () -> Unit,
    onSelectChapter: (Int) -> Unit,
    onSelectBookmark: (com.animeow.app.data.reader.BookBookmarkEntity) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val tocListState = rememberLazyListState(initialFirstVisibleItemIndex = (state.currentChapterIndex - 2).coerceAtLeast(0))
    val filtered = remember(state.chapters, query) {
        state.chapters.withIndex().filter { it.value.title.contains(query.trim(), ignoreCase = true) }
    }
    LaunchedEffect(query, tab) {
        if (tab == 0) tocListState.scrollToItem(if (query.isBlank()) (state.currentChapterIndex - 2).coerceAtLeast(0) else 0)
    }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .navigationBarsPadding(),
        ) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("目录（${state.chapters.size}）") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("书签（${state.bookmarks.size}）") })
            }
            if (tab == 0) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索章节") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                if (filtered.isEmpty()) {
                    Text("没有匹配的章节。", modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                }
                LazyColumn(
                    state = tocListState,
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                ) {
                    itemsIndexed(filtered, key = { _, chapter -> chapter.index }) { _, (idx, chapter) ->
                        val active = idx == state.currentChapterIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectChapter(idx) }
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = chapter.title,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (active) {
                                Text("当前", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            } else {
                if (state.bookmarks.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("还没有添加书签，点按屏幕中央可在右上角添加书签", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        itemsIndexed(state.bookmarks, key = { _, bm -> bm.id }) { _, bm ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectBookmark(bm) }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(bm.chapterTitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    Text(bm.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                }
                                IconButton(onClick = { onDeleteBookmark(bm.id) }) {
                                    Icon(AppIcons.Delete, contentDescription = "删除书签")
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReaderAppearanceSheet(
    settings: ReaderSettings,
    model: BookReaderViewModel,
    importingFont: Boolean,
    onDismiss: () -> Unit,
    onPickAnotherFile: () -> Unit,
) {
    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("阅读排版与配色", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            ReaderFontOptions(settings, model, importing = importingFont)

            Text("阅读背景", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderTheme.entries.forEach { candidate ->
                    val selected = candidate == settings.theme
                    Surface(
                        onClick = { model.setTheme(candidate) },
                        color = candidate.backgroundColor,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(candidate.accentColor),
                            )
                            Text(candidate.label, color = candidate.textColor, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            Text("翻页方式", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderPageMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.pageMode == mode,
                        onClick = { model.setPageMode(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }

            StepperRow(
                label = "字号大小",
                valueText = "${settings.fontSizeSp} sp",
                onMinus = { model.setFontSize(settings.fontSizeSp - 1) },
                onPlus = { model.setFontSize(settings.fontSizeSp + 1) },
            )
            StepperRow(
                label = "行距倍率",
                valueText = String.format("%.2f×", settings.lineHeightMultiplier),
                onMinus = { model.setLineHeight(settings.lineHeightMultiplier - 0.1f) },
                onPlus = { model.setLineHeight(settings.lineHeightMultiplier + 0.1f) },
            )
            StepperRow(
                label = "段间距",
                valueText = "${settings.paragraphSpacingDp} dp",
                onMinus = { model.setParagraphSpacing(settings.paragraphSpacingDp - 2) },
                onPlus = { model.setParagraphSpacing(settings.paragraphSpacingDp + 2) },
            )
            StepperRow(
                label = "左右边距",
                valueText = "${settings.horizontalMarginDp} dp",
                onMinus = { model.setHorizontalMargin(settings.horizontalMarginDp - 4) },
                onPlus = { model.setHorizontalMargin(settings.horizontalMarginDp + 4) },
            )

            Text("段落缩进", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderIndent.entries.forEach { indent ->
                    FilterChip(
                        selected = settings.indent == indent,
                        onClick = { model.setIndent(indent) },
                        label = { Text(indent.label) },
                    )
                }
            }
            SwitchSettingRow("音量键翻页", settings.volumeKeyPaging, model::setVolumeKeyPaging)
            SwitchSettingRow("阅读时屏幕常亮", settings.keepScreenOn, model::setKeepScreenOn)
            SwitchSettingRow("读完章节自动推进收藏进度与日历", settings.autoSyncChapterProgress, model::setAutoSyncProgress)
            SwitchSettingRow("读至末章自动标记为「看完」", settings.autoCompleteOnLastChapter, model::setAutoCompleteLast)
            if (model.canReplaceFile) {
                TextButton(onClick = onPickAnotherFile) { Text("更换电子书文件") }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StepperRow(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onMinus, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) { Text("−") }
            Text(valueText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = onPlus, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) { Text("+") }
        }
    }
}

@Composable
private fun SwitchSettingRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderCharsetSheet(
    currentCharset: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("切换 TXT 文本编码", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "若正文出现乱码，可手动指定原文件编码（中文网文常见为 UTF-8 或 GB18030 / GBK）：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TxtBookParser.SUPPORTED_CHARSETS.forEach { charset ->
                val label = if (charset == "AUTO") "自动识别（推荐）" else charset
                val selected = charset.equals(currentCharset, ignoreCase = true)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(charset) }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    if (selected) Text("当前使用", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
