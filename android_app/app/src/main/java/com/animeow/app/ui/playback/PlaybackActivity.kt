@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.animeow.app.ui.playback

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.media3.exoplayer.offline.Download
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.dp
import androidx.core.view.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.playback.*
import com.animeow.app.data.remote.PlaybackWork
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.preferences.AppearanceViewModel
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons

class PlaybackActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val animeId = intent.getLongExtra("animeId", 0)
        if (animeId < 0) { finish(); return }
        enableEdgeToEdge()
        setContent {
            val appearance: AppearanceViewModel = viewModel()
            val settings by appearance.settings.collectAsStateWithLifecycle()
            AniMeowTheme(settings) {
                if (intent.getBooleanExtra("history", false)) {
                    val style = remember { PlaybackPreferences(application).read().visualStyle }
                    PlaybackVisualTheme(style) { PlaybackHistoryScreen(::finish) }
                } else {
                    val model: PlaybackViewModel = viewModel { PlaybackViewModel(application, animeId, initialDownloadId = intent.getStringExtra("downloadId"), initialNextFrom = intent.getStringExtra("nextFromCheckpoint"), initialWatchJump = intent.getStringExtra("watchJump")) }
                    if (animeId == 0L) PlaybackDownloadLibrary(model, ::finish) else PlaybackScreen(model, ::finish)
                }
            }
        }
    }
    companion object {
        fun intent(context: android.content.Context, animeId: Long) = Intent(context, PlaybackActivity::class.java).putExtra("animeId", animeId)
        fun downloads(context: android.content.Context) = intent(context, 0)
        fun history(context: android.content.Context) = intent(context, 0).putExtra("history", true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackScreen(model: PlaybackViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    PlaybackVisualTheme(state.settings.visualStyle) { PlaybackScreenContent(model, state, onBack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackScreenContent(model: PlaybackViewModel, state: PlaybackUiState, onBack: () -> Unit) {
    PlaybackDisclaimer("watch")
    ObservePlaybackDownloads(model, state.loaded)
    val cache = rememberCacheAction(model)
    val watchContext = androidx.compose.ui.platform.LocalContext.current
    val watch: WatchViewModel = viewModel { WatchViewModel(com.animeow.app.data.community.WatchService(watchContext), WatchPreferences(watchContext)) }
    WatchLifecycle(watch)
    LaunchedEffect(state.anime, state.session?.id) { watch.bind(state.anime, state.session) }
    @Composable fun WatchPanelContent(
        modifier: Modifier, inWorkbench: Boolean = false, composing: Boolean = false, initialTab: String = "讨论",
    ) {
        WatchInteractionPanel(watch, modifier, hasPlayback = true, inWorkbench = inWorkbench, composing = composing, initialTab = initialTab,
            onShare = { item ->
                val id = item.id.toLongOrNull()
                if (id == null) android.widget.Toast.makeText(watchContext, "该评论暂不支持分享到社区", android.widget.Toast.LENGTH_SHORT).show()
                else watchContext.startActivity(com.animeow.app.ui.community.WatchCommunityActivity.share(watchContext, id))
            },
            onPost = { watchContext.startActivity(com.animeow.app.ui.community.WatchCommunityActivity.post(watchContext, it)) },
            onSeek = { model.seekPlayback?.invoke((it + watch.state.value.settings.offsetMs).coerceAtLeast(0)) })
    }
    var fullScreen by rememberSaveable { mutableStateOf(false) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var unlockSignal by remember { mutableIntStateOf(0) }
    var panel by rememberSaveable { mutableStateOf<String?>(null) }
    var lastPanel by remember { mutableStateOf("settings") }
    SideEffect { panel?.let { lastPanel = it } }
    var pendingWork by remember { mutableStateOf<Pair<String, PlaybackWork>?>(null) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val watchingTabs = state.session != null && state.settings.layout == WatchingLayout.TABBED
    val typingDiscussion = !fullScreen && !locked && watchingTabs && selectedTab == 1 && keyboardOpen && panel == null
    val activity = LocalActivity.current
    val originalLightStatusBars = remember(activity) { activity?.let { WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val originalOrientation = remember(activity) { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    val latestFullScreen by rememberUpdatedState(fullScreen)
    val videoAtTop = state.session != null && state.openingTarget == null && !typingDiscussion
    val latestVideoAtTop by rememberUpdatedState(videoAtTop)
    val lightSurface by rememberUpdatedState(MaterialTheme.colorScheme.background.luminance() > 0.5f)
    fun applyWindow() {
        activity?.let {
            val controller = WindowCompat.getInsetsController(it.window, it.window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.isAppearanceLightStatusBars = !latestFullScreen && !latestVideoAtTop && lightSurface
            if (latestFullScreen) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(fullScreen) {
        activity?.requestedOrientation = if (fullScreen) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (fullScreen && state.settings.autoLock) locked = true
    }
    LaunchedEffect(fullScreen, videoAtTop, lightSurface) {
        applyWindow()
    }
    LaunchedEffect(state.session?.id) { if (state.session != null && panel == "episodes") panel = null }
    LaunchedEffect(state.openingTarget) { if (state.openingTarget != null) panel = null }
    LaunchedEffect(state.session) { if (state.session == null) { fullScreen = false; locked = false } }
    DisposableEffect(activity, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) applyWindow() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer); activity?.requestedOrientation = originalOrientation
            activity?.let {
                val controller = WindowCompat.getInsetsController(it.window, it.window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
                originalLightStatusBars?.let { original -> controller.isAppearanceLightStatusBars = original }
            }
        }
    }
    fun openSources() {
        if (state.openingTarget != null) model.cancelOpening()
        panel = "sources"
        if (state.sources.isEmpty()) model.loadSources() else if (state.searchGroups.isEmpty()) model.search()
    }
    LaunchedEffect(panel, state.sources) {
        if (panel == "sources" && state.sources.isNotEmpty() && state.searchGroups.isEmpty()) model.search()
    }
    fun back() { if (!locked) { if (fullScreen) fullScreen = false else onBack() } }
    BackHandler(panel != null && fullScreen) { panel = null }
    BackHandler(panel == null && (fullScreen || locked)) { if (locked) unlockSignal++ else fullScreen = false }
    Surface(Modifier.fillMaxSize(), color = playbackTokens().colors.background) {
        Box(Modifier.fillMaxSize()) {
            val portraitInsets = WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout)
            // Layout changes keep this player in the same composition slot and preserve its session.
            Column(Modifier.fillMaxSize().then(when {
                fullScreen -> Modifier
                videoAtTop -> Modifier.windowInsetsPadding(portraitInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                else -> Modifier.windowInsetsPadding(portraitInsets)
            })) {
                state.session?.let { session ->
                    PlaybackVideo(session, model, fullScreen, locked, { fullScreen = !fullScreen }, { locked = !locked }, ::back,
                        { panel = "episodes" }, { if (state.openingTarget != null) model.cancelOpening(); panel = "lines" }, { panel = "settings" },
                        when {
                            fullScreen || locked -> Modifier.weight(1f).fillMaxWidth()
                            typingDiscussion -> Modifier.fillMaxWidth().height(0.dp)
                            else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        },
                        controlsBlocked = panel != null || pendingWork != null, unlockSignal = unlockSignal, watch = watch,
                        interaction = { if (!fullScreen && watchingTabs) selectedTab = 1 else panel = "watch" },
                        danmakuSettings = { panel = "danmaku" }, quickDanmaku = { panel = "danmakuSend" },
                        speedSettings = { panel = "speed" },
                    )
                }
                if (state.session == null && state.openingTarget != null) PlaybackOpeningVideo(state, model,
                    { model.cancelOpening(); panel = "lines" }, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                if (!fullScreen && !locked) {
                    if (state.session == null && state.openingTarget == null) Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalIconButton(onClick = onBack, modifier = Modifier.size(48.dp)) { AppIcon(AppIcons.Back, "返回") }
                        Text(if (state.work == null) "查找观看来源" else "选择集数", Modifier.weight(1f).padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.titleMedium)
                        FilledTonalIconButton(onClick = { panel = "downloads" }, modifier = Modifier.size(48.dp)) {
                            AppIcon(AppIcons.Download, "下载管理")
                        }
                    }
                    if (state.busy && state.openingTarget == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (state.session == null && state.openingTarget == null) state.error?.let { ErrorNotice(it, { if (state.work != null) model.reloadEpisodes() else model.loadSources() }, ::openSources) }
                    if (state.work == null) SourcePicker(state, model, { source, work -> pendingWork = source to work }, Modifier.weight(1f).imePadding())
                    else {
                        if (state.session == null && state.openingTarget == null) {
                            PlaybackFirstEpisodeHeader(state) { panel = "lines" }
                        } else if (!typingDiscussion) {
                            PlaybackWorkHeader(state,
                                sources = { if (state.openingTarget != null) model.cancelOpening(); panel = "lines" },
                                cacheEpisode = { state.session?.episode?.let { cache(listOf(it)) } },
                                undo = model::undo,
                                openDownloads = { if (watchingTabs) selectedTab = 2 else panel = "downloads" },
                            )
                        }
                        if (watchingTabs && !typingDiscussion) {
                            PlaybackWorkbenchTabs(selectedTab, state.downloads.count { it.state == Download.STATE_COMPLETED }) { selectedTab = it }
                        }
                        when {
                            watchingTabs && selectedTab == 1 -> WatchPanelContent(Modifier.weight(1f), inWorkbench = true, composing = typingDiscussion)
                            watchingTabs && selectedTab == 2 -> Column(Modifier.weight(1f)) {
                                TextButton(onClick = { panel = "downloadSelection" }, enabled = !state.offlineOnly,
                                    modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) { Text("批量缓存") }
                                PlaybackDownloadPanel(state, model, Modifier.weight(1f))
                            }
                            state.session != null && state.settings.layout == WatchingLayout.CONTINUE ->
                                ContinueWatchingContent(state, model, { panel = "episodes" }, { panel = "downloadSelection" }, Modifier.weight(1f))
                            else -> EpisodePicker(state, model, Modifier.weight(1f), cache, onDownload = { panel = "downloadSelection" }, compact = state.settings.layout == WatchingLayout.COMPACT,
                                allowDetails = state.settings.layout == WatchingLayout.TABBED)
                        }
                    }
                }
            }
            if (!fullScreen && videoAtTop) {
                Box(Modifier.fillMaxWidth().windowInsetsTopHeight(portraitInsets)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent))))
            }
            val motion = playbackMotionEnabled()
            val drawerToken = rememberPlaybackTokens(state.settings.visualStyle, isDark = true)
            AnimatedVisibility(fullScreen && panel != null, modifier = Modifier.fillMaxSize(),
                enter = if (motion) fadeIn(tween(180)) else EnterTransition.None,
                exit = if (motion) fadeOut(tween(160)) else ExitTransition.None) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.20f)).clickable { panel = null })
            }
            AnimatedVisibility(fullScreen && panel != null,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(360.dp),
                enter = if (motion) slideInHorizontally(tween(260)) { it } + fadeIn(tween(180)) else EnterTransition.None,
                exit = if (motion) slideOutHorizontally(tween(220)) { it } + fadeOut(tween(160)) else ExitTransition.None) {
                val visiblePanel = panel ?: lastPanel
                CompositionLocalProvider(LocalPlaybackTokens provides drawerToken) {
                    MaterialTheme(colorScheme = drawerToken.colors) {
                        Surface(Modifier.fillMaxSize(), color = drawerToken.drawer, contentColor = drawerToken.colors.onSurface,
                            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                            border = BorderStroke(1.dp, drawerToken.edge)) {
                            Box(Modifier.fillMaxSize()) {
                                if (drawerToken.glass) PlaybackPosterBackdrop(
                                    state.work?.coverUrl?.takeIf { it.isNotBlank() } ?: state.anime?.coverUrl,
                                    state.source, Modifier.matchParentSize(), dark = true,
                                )
                                Column(Modifier.windowInsetsPadding(playbackFullscreenInsets()).imePadding()) {
                                    PlaybackDrawerHeader(playbackPanelTitle(visiblePanel)) { panel = null }
                                    when (visiblePanel) {
                                        "watch" -> WatchPanelContent(Modifier.weight(1f))
                                        "danmakuSend" -> WatchPanelContent(Modifier.weight(1f), initialTab = "弹幕")
                                        "danmaku" -> PlaybackDanmakuSettings(watch, Modifier.weight(1f))
                                        else -> PlaybackPanel(visiblePanel, state, model, cache, { panel = it }, ::openSources,
                                            { source, work -> pendingWork = source to work }, Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (!fullScreen) panel?.let { visiblePanel ->
        StableModalBottomSheet(onDismissRequest = { panel = null }) {
            if (visiblePanel in setOf("watch", "danmaku", "danmakuSend", "speed", "settings")) {
                PlaybackDrawerHeader(playbackPanelTitle(visiblePanel)) { panel = null }
            }
            val content = Modifier.fillMaxWidth().heightIn(max = 600.dp)
            when (visiblePanel) {
                "watch" -> WatchPanelContent(content)
                "danmakuSend" -> WatchPanelContent(content, initialTab = "弹幕")
                "danmaku" -> PlaybackDanmakuSettings(watch, content)
                "settings" -> Column(content) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                        TextButton(onClick = { panel = "watch" }) { Text("弹幕与讨论") }
                        TextButton(onClick = { panel = "danmaku" }) { Text("弹幕设置") }
                        if (state.session != null) TextButton(onClick = { locked = true; panel = null }) { Text("锁定触控") }
                    }
                    PlaybackPanel(visiblePanel, state, model, cache, { panel = it }, ::openSources,
                        { source, work -> pendingWork = source to work }, Modifier.weight(1f, fill = false))
                }
                else -> PlaybackPanel(visiblePanel, state, model, cache, { panel = it }, ::openSources,
                    { source, work -> pendingWork = source to work }, content)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    pendingWork?.let { (source, work) -> ConfirmPlaybackWork(state, source, work,
        dismiss = { pendingWork = null }, confirm = { pendingWork = null; panel = null; model.choose(source, work, continuePlayback = true) }) }
}

@Composable
private fun PlaybackWorkbenchTabs(selected: Int, cached: Int, onSelect: (Int) -> Unit) {
    val tokens = playbackTokens()
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = tokens.capsule, color = tokens.colors.surfaceContainerLow) {
        Row(Modifier.selectableGroup().horizontalScroll(rememberScrollState()).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("选集", "弹幕与讨论", "离线缓存").forEachIndexed { index, title ->
                val active = selected == index
                Surface(shape = tokens.capsule,
                    color = if (active) tokens.colors.primaryContainer else Color.Transparent,
                    modifier = Modifier.selectable(active, role = Role.Tab) { onSelect(index) }.heightIn(min = 48.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(title, softWrap = false, style = MaterialTheme.typography.labelLarge)
                        if (index == 2 && cached > 0) Text(cached.toString(), color = tokens.colors.primary,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = PlaybackTabularNumbers))
                    }
                }
            }
        }
    }
}

private fun playbackPanelTitle(panel: String) = when (panel) {
    "sources" -> "观看来源"
    "lines" -> "来源与线路"
    "episodes" -> "选集"
    "downloadSelection" -> "批量缓存"
    "downloads" -> "下载管理"
    "speed" -> "播放倍速"
    "watch" -> "弹幕与讨论"
    "danmaku" -> "弹幕设置"
    "danmakuSend" -> "发送弹幕"
    else -> "播放设置"
}

@Composable
private fun PlaybackDrawerHeader(title: String, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        FilledTonalIconButton(onClick = close, modifier = Modifier.size(48.dp)) {
            AppIcon(AppIcons.Close, "关闭面板")
        }
    }
}
