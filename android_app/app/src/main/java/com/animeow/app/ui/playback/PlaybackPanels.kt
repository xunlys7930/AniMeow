@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.animeow.app.ui.playback

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.data.playback.*
import com.animeow.app.data.remote.*
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.launch

@Composable
internal fun ErrorNotice(message: String, retry: () -> Unit, repair: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(message)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = retry) { Text("重试") }
                TextButton(onClick = repair) { Text("重新关联") }
            }
        }
    }
}

@Composable
internal fun PlaybackWorkHeader(
    state: PlaybackUiState, sources: () -> Unit, cacheEpisode: () -> Unit, undo: () -> Unit,
    openDownloads: () -> Unit,
) {
    val tokens = playbackTokens()
    val session = state.session.takeIf { state.openingTarget == null }
    val sourceId = session?.source ?: state.source
    val currentLine = if (session != null) {
        state.lines.takeIf { state.source == session.source && state.work?.id == session.work.id }
            ?.firstOrNull { line -> line.episodes.any { it.id == session.episode.id } }
    } else state.lines.firstOrNull { it.id == state.line }
    val sourceLine = listOfNotNull(state.sources.firstOrNull { it.id == sourceId }?.name, currentLine?.name)
        .joinToString(" · ").ifBlank { "来源与线路" }
    val watched = state.anime?.watchedEpisodes ?: 0
    val total = state.anime?.totalEpisodes?.takeIf { it > 0 }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (state.undo != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(state.notice.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                FilledTonalButton(onClick = undo, modifier = Modifier.heightIn(min = 48.dp)) { Text("撤销") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(state.anime?.title ?: session?.work?.title ?: state.work?.title.orEmpty(),
                    Modifier.weight(1f), maxLines = if (LocalDensity.current.fontScale >= 1.35f) 2 else 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(state.repeatProgress ?: ("已看 $watched" + (total?.let { " / $it" } ?: " 集")), softWrap = false,
                    color = tokens.colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = PlaybackTabularNumbers))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SuggestionChip(sources, label = { Text(if (state.offlineOnly) "本地选集与下载" else sourceLine, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                icon = {
                    Box(Modifier.size(7.dp).background(
                        if (state.playbackStatus == "播放中") Color(0xFF4AB987) else tokens.colors.onSurfaceVariant, CircleShape))
                }, shape = tokens.capsule, modifier = Modifier.widthIn(max = 246.dp).heightIn(min = 48.dp))
            if (state.upscaleStatus.isNotBlank()) PlaybackStatusBadge(state.upscaleStatus, Modifier.widthIn(max = 220.dp))
            if (session?.offline == true) {
                SuggestionChip(openDownloads, { Text("本集使用缓存", maxLines = 1) }, shape = tokens.capsule, modifier = Modifier.heightIn(min = 48.dp))
            } else if (session != null && !state.offlineOnly && session.source == state.source && session.work.id == state.work?.id) {
                SuggestionChip(cacheEpisode, { Text("缓存本集", maxLines = 1) }, icon = { AppIcon(AppIcons.Download, null, Modifier.size(16.dp)) },
                    enabled = !state.downloadBusy, shape = tokens.capsule, modifier = Modifier.heightIn(min = 48.dp))
            }
            PlaybackStatusBadge(when {
                state.repeatPaused -> "重看已暂停，不自动记集"
                !state.settings.autoMarkProgress -> "自动记集已关闭"
                state.repeatProgress != null -> "自动记录本轮进度"
                else -> "自动记集已开启"
            })
        }
        if (state.undo == null) state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun PlaybackStatusBadge(text: String, modifier: Modifier = Modifier) {
    val tokens = playbackTokens()
    Text(text, modifier.background(tokens.colors.surfaceContainerLow, tokens.capsule).padding(horizontal = 10.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tokens.colors.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackOpeningVideo(state: PlaybackUiState, model: PlaybackViewModel, sources: () -> Unit, modifier: Modifier) {
    val work = state.work
    val cover = work?.coverUrl?.takeIf { it.isNotBlank() } ?: state.anime?.coverUrl
    val sourceLine = state.openingLine.orEmpty()
    val title = state.openingTarget?.label.orEmpty()
    Box(modifier.background(Color(0xFF10131B))) {
        PlaybackPosterBackdrop(cover, state.source, Modifier.matchParentSize(), dark = true)
        if (state.busy) CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOfNotNull(state.anime?.title ?: work?.title, title).joinToString(" · "), Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    FilledTonalButton(onClick = model::cancelOpening, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消切换") }
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlaybackStageProgress()
                    Text("正在打开 $title", style = MaterialTheme.typography.titleSmall)
                    if (sourceLine.isNotBlank()) Text(sourceLine, style = MaterialTheme.typography.labelSmall)
                }
            }
        } else {
            PlaybackFailureCard(
                message = state.error ?: "这一集未能打开",
                positionKept = (state.session?.let { model.checkpointFor(it.id)?.positionMs } ?: state.resume?.positionMs ?: 0L) > 0L,
                retryLabel = "重新解析", retry = model::retry,
                switchLabel = if (state.offlineOnly) "本地选集与下载" else "切换线路", switch = sources,
                dismiss = model::cancelOpening, dismissLabel = "取消切换",
                diagnostic = sourceLine.takeIf { it.isNotBlank() },
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
internal fun PlaybackStageProgress() {
    val tokens = playbackTokens()
    val motion = playbackMotionEnabled()
    val transition = if (motion) rememberInfiniteTransition(label = "loading") else null
    val phase = transition?.animateFloat(0.3f, 0.9f, infiniteRepeatable(tween(740), RepeatMode.Reverse), label = "loading progress")
    Box(Modifier.width(108.dp).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
        Box(Modifier.fillMaxWidth(0.52f).fillMaxHeight().background(tokens.progress, alpha = phase?.value ?: 0.75f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackFailureCard(
    message: String, positionKept: Boolean, retryLabel: String, retry: () -> Unit,
    switchLabel: String?, switch: () -> Unit, dismiss: () -> Unit, dismissLabel: String,
    diagnostic: String?, modifier: Modifier = Modifier, retryEnabled: Boolean = true,
) {
    var details by remember(message, diagnostic) { mutableStateOf(false) }
    val tokens = playbackTokens()
    Surface(modifier.padding(8.dp).widthIn(max = 392.dp), color = tokens.drawer, contentColor = Color.White,
        shape = tokens.card, border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(message, style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (positionKept) Text("已保留播放位置", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                Button(onClick = retry, enabled = retryEnabled, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)) { Text(retryLabel) }
                if (switchLabel != null) FilledTonalButton(onClick = switch, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)) { Text(switchLabel) }
                TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(dismissLabel, color = Color.White) }
            }
            if (diagnostic != null) {
                TextButton(onClick = { details = !details }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (details) "收起诊断" else "诊断详情", color = Color.White)
                }
                if (details) Text(diagnostic, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun SourcePicker(state: PlaybackUiState, model: PlaybackViewModel, choose: (String, PlaybackWork) -> Unit, modifier: Modifier) {
    val tokens = playbackTokens()
    val colors = MaterialTheme.colorScheme
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = state.searchGroups
    val activeFilter = filter?.takeIf { id -> groups.any { it.source.id == id } }
    val results = remember(groups, state.query, activeFilter) { groups.playbackSearchResults(state.query, activeFilter) }
    val canSearch = state.sources.isNotEmpty() && state.query.isNotBlank()
    val motion = playbackMotionEnabled()
    val pulse = if (motion && groups.any { it.loading }) {
        val transition = rememberInfiniteTransition(label = "source search")
        transition.animateFloat(0.45f, 1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "source status")
    } else null
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.session != null) Text("更换观看来源", style = MaterialTheme.typography.titleLarge)
                Surface(shape = tokens.card, color = colors.surfaceContainerLow) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PlaybackCover(state.anime?.coverUrl, modifier = Modifier.size(36.dp, 48.dp), compact = true)
                        Column(Modifier.weight(1f)) {
                            Text(state.anime?.title.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("修改关键词不会更改资料库名称", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
                OutlinedTextField(state.query, model::query, Modifier.fillMaxWidth(), shape = tokens.capsule,
                    placeholder = { Text("搜索关键词", maxLines = 1) }, singleLine = true,
                    leadingIcon = { AppIcon(AppIcons.Search, "搜索关键词", Modifier.size(20.dp)) },
                    trailingIcon = { FilledTonalButton(
                        onClick = { filter = null; model.search() },
                        enabled = canSearch, modifier = Modifier.padding(end = 4.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) { Text("搜索", softWrap = false) } },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { if (canSearch) { filter = null; model.search() } }))
                SourceRefresh(state, model)
                if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(activeFilter == null, { filter = null }, { Text("全部 (${groups.sumOf { it.results.size }})") }, shape = tokens.capsule, modifier = Modifier.heightIn(min = 48.dp))
                    groups.forEach { group ->
                        val id = group.source.id
                        val label = when {
                            group.loading -> "${group.source.name} · 查找中"
                            group.error != null -> "${group.source.name} · 重试"
                            else -> "${group.source.name} (${group.results.size})"
                        }
                        FilterChip(activeFilter == id, { filter = id; if (group.error != null) model.search(id) },
                            label = { Text(label, maxLines = 1, color = if (group.error != null) colors.error else Color.Unspecified) },
                            leadingIcon = if (group.loading) {
                                { Box(Modifier.size(6.dp).background(colors.primary.copy(alpha = pulse?.value ?: 1f), CircleShape)) }
                            } else null, shape = tokens.capsule, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                if (activeFilter != null) {
                    val group = groups.first { it.source.id == activeFilter }
                    if (group.error != null) Text("此来源暂时无法查找，点上方重试。", color = colors.error)
                    else if (!group.loading && group.results.isEmpty()) Text("此来源没有匹配结果，可以换个关键词。")
                } else if (groups.isNotEmpty() && groups.none { it.loading || it.results.isNotEmpty() }) {
                    Text(if (groups.any { it.error != null }) "暂时没有可用结果，可重试失败的来源或修改关键词。" else "未找到匹配作品，可以换个关键词。")
                }
            }
        }
        items(results, key = { (source, work) -> "${source.id}:${work.id}" }) { (source, work) ->
            Surface(onClick = { choose(source.id, work) }, enabled = !state.busy, shape = tokens.card,
                color = colors.surface, border = BorderStroke(1.dp, tokens.edge)) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PlaybackCover(work.coverUrl, source.id, Modifier.size(54.dp, 72.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(work.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(source.name, Modifier.background(colors.surfaceContainerLow, tokens.capsule).padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    AppIcon(AppIcons.ChevronRight, null, Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
internal fun SourceRefresh(state: PlaybackUiState, model: PlaybackViewModel) {
    TextButton(onClick = { model.loadSources(refreshSearch = true) }, enabled = !state.sourcesLoading) {
        Text(if (state.sourcesLoading) "正在刷新来源…" else "刷新可用来源")
    }
    state.sourcesError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
internal fun PlaybackCover(url: String?, source: String? = null, modifier: Modifier = Modifier.size(72.dp, 104.dp), label: String? = "作品封面", compact: Boolean = false) {
    val context = LocalContext.current
    var failed by remember(url) { mutableStateOf(false) }
    var loaded by remember(url) { mutableStateOf(false) }
    val request = remember(url, source) {
        ImageRequest.Builder(context).data(url).apply {
            if (source != null) {
                // Source images, like source videos, are read directly without account credentials.
                diskCacheKey("playback-cover:$url")
                addHeader("User-Agent", "Mozilla/5.0 (compatible; AniMeow/2.2.0)")
            }
        }.build()
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow), contentAlignment = Alignment.Center) {
        if (!url.isNullOrBlank()) AsyncImage(request, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onSuccess = { loaded = true }, onError = { failed = true })
        if (!loaded && label != null) {
            Column(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                AppIcon(
                    if (failed) AppIcons.Error else AppIcons.Television,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
                if (!compact) Text(
                    when { url.isNullOrBlank() -> "无封面"; failed -> "加载失败"; else -> "加载中…" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun ConfirmPlaybackWork(state: PlaybackUiState, source: String, work: PlaybackWork, dismiss: () -> Unit, confirm: () -> Unit) {
    val tokens = playbackTokens()
    val anime = state.anime
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = tokens.colors.background) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(onClick = dismiss, modifier = Modifier.size(48.dp)) { AppIcon(AppIcons.Back, "返回重新选择") }
                        Text("核对观看作品", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("请核对名称和封面，确认是要观看的同一部作品。", color = tokens.colors.onSurfaceVariant)
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val stacked = maxWidth < 284.dp || (LocalDensity.current.fontScale >= 1.35f && maxWidth < 390.dp)
                            val library: @Composable (Modifier) -> Unit = { modifier ->
                                PlaybackWorkIdentity("我的资料库", anime?.coverUrl, anime?.title.orEmpty(),
                                    "已看 ${anime?.watchedEpisodes ?: 0} 集" + (anime?.totalEpisodes?.takeIf { it > 0 }?.let { " / 共 $it 集" } ?: ""),
                                    modifier, stacked)
                            }
                            val candidate: @Composable (Modifier) -> Unit = { modifier ->
                                PlaybackWorkIdentity(state.sources.firstOrNull { it.id == source }?.name?.let { "来源 · $it" } ?: "观看来源",
                                    work.coverUrl, work.title, "集数将在确认后读取", modifier, stacked, source)
                            }
                            if (stacked) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                library(Modifier.fillMaxWidth())
                                candidate(Modifier.fillMaxWidth())
                            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                library(Modifier.weight(1f))
                                Box(Modifier.size(30.dp).background(tokens.colors.surfaceContainerLow, CircleShape), contentAlignment = Alignment.Center) {
                                    AppIcon(AppIcons.ChevronRight, "对照", Modifier.size(18.dp))
                                }
                                candidate(Modifier.weight(1f))
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(onClick = confirm, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            val switching = state.session?.let { it.source != source || it.work.id != work.id } == true
                            Text(if (switching) "确认并切换来源" else "确认一致，进入选集")
                        }
                        TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("返回重新选择") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackWorkIdentity(label: String, cover: String?, title: String, detail: String, modifier: Modifier, stacked: Boolean, source: String? = null) {
    val tokens = playbackTokens()
    Surface(modifier, shape = tokens.card, color = tokens.colors.surface, border = BorderStroke(1.dp, tokens.edge)) {
        val metadata: @Composable (Modifier) -> Unit = { area ->
            Column(area, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = tokens.colors.onSurfaceVariant)
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = tokens.colors.onSurfaceVariant)
            }
        }
        if (stacked) Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PlaybackCover(cover, source, Modifier.size(48.dp, 64.dp), "$label 封面", compact = true)
            metadata(Modifier.weight(1f))
        } else Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybackCover(cover, source, Modifier.fillMaxWidth().aspectRatio(3f / 4), "$label 封面")
            metadata(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun PlaybackPosterBackdrop(url: String?, source: String?, modifier: Modifier = Modifier, dark: Boolean = false) {
    val tokens = playbackTokens()
    val backdrop = if (dark) Color(0xFF10131B) else tokens.colors.surface
    Box(modifier.clip(tokens.card).background(backdrop)) {
        val start = if (!tokens.glass && tokens.posterAlpha > 0) tokens.colors.primary.copy(alpha = tokens.posterAlpha / 2) else Color.Transparent
        if (tokens.glass && !url.isNullOrBlank()) PlaybackCover(url, source, Modifier.fillMaxSize().blur(20.dp), label = null)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            if (tokens.glass) listOf(backdrop, backdrop.copy(alpha = 1 - tokens.posterAlpha), backdrop)
            else listOf(start, Color.Transparent),
        )))
    }
}

@Composable
internal fun PlaybackFirstEpisodeHeader(state: PlaybackUiState, onLines: () -> Unit) {
    val tokens = playbackTokens()
    val work = state.work ?: return
    val watched = state.anime?.watchedEpisodes ?: 0
    val line = state.lines.firstOrNull { it.id == state.line }
    val recommended = line?.episodes?.firstOrNull { it.number == watched + 1 }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = tokens.card, border = BorderStroke(1.dp, tokens.edge)) {
        Box {
            PlaybackPosterBackdrop(work.coverUrl.ifBlank { state.anime?.coverUrl.orEmpty() }, state.source, Modifier.matchParentSize())
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlaybackCover(work.coverUrl.ifBlank { state.anime?.coverUrl.orEmpty() }, state.source, Modifier.size(64.dp, 88.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(state.anime?.title ?: work.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (recommended == null) "已看 $watched 集" else "已看 $watched 集 · 建议接看 ${recommended.label}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = PlaybackTabularNumbers))
                    state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    SuggestionChip(onLines, label = { Text(listOfNotNull(
                        state.sources.firstOrNull { it.id == state.source }?.name, line?.name,
                    ).joinToString(" · ").ifBlank { "来源与线路" }) }, shape = tokens.capsule, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
}

@Composable
internal fun PlaybackPanel(panel: String, state: PlaybackUiState, model: PlaybackViewModel,
    cache: (List<PlaybackEpisode>) -> Unit, change: (String?) -> Unit, search: () -> Unit,
    choose: (String, PlaybackWork) -> Unit, modifier: Modifier) {
    when (panel) {
        "sources" -> SourcePicker(state, model, choose, modifier)
        "lines" -> SourceLinesPanel(state, model, search, { change(null) }, modifier)
        "episodes", "downloadSelection" -> EpisodePicker(state, model, modifier, cache,
            downloadMode = panel == "downloadSelection", onDownload = { change("downloadSelection") })
        "settings" -> Box(modifier.padding(horizontal = 16.dp)) { PlaybackSettingsContent(state.settings, model::settings, state.upscaleStatus) }
        "speed" -> Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).selectableGroup()) {
            playbackSpeeds.forEach { speed ->
                PlaybackOptionRow("${speed}×", if (speed == 1f) "原速" else "", state.settings.speed == speed) {
                    model.settings(state.settings.copy(speed = speed))
                    change(null)
                }
            }
        }
        "downloads" -> PlaybackDownloadPanel(state, model, modifier)
        else -> TextButton(onClick = { change(null) }) { Text("关闭") }
    }
}

@Composable
private fun SourceLinesPanel(state: PlaybackUiState, model: PlaybackViewModel, search: () -> Unit, close: () -> Unit, modifier: Modifier) {
    var detail by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.work?.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text(state.sources.firstOrNull { it.id == state.source }?.name ?: "当前来源",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val currentEpisode = state.session?.takeIf { it.source == state.source && it.work.id == state.work?.id }?.episode
        val sortedLines = state.lines.sortedByDescending { line -> currentEpisode != null && line.episodes.any { it.id == currentEpisode.id } }
        items(sortedLines, key = { it.id }) { line ->
            val isSelected = line.id == state.line
            val isPlayingLine = currentEpisode != null && line.episodes.any { it.id == currentEpisode.id }
            val check = state.checks[line.id]
            Surface(
                onClick = { model.line(line.id); close() },
                shape = playbackTokens().card,
                color = if (isSelected || isPlayingLine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (isSelected || isPlayingLine) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else playbackTokens().edge,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RadioButton(isSelected, onClick = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${line.name} · ${line.episodes.size} 集${if (isSelected) " · 已选" else ""}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (isPlayingLine) {
                                Text("当前播放线路", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (!state.offlineOnly) {
                            OutlinedButton(
                                onClick = {
                                    if (check?.running == true) model.cancelCheck(line.id) else model.checkLine(line)
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(if (check?.running == true) "取消检查" else "检查")
                            }
                        }
                    }
                    if (check == null) {
                        Text("未检查", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
                    } else {
                        Text(
                            listOf(check.phase, check.detail).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                        if (check.running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        else TextButton(onClick = { detail = line.id }) { Text("查看检查详情") }
                    }
                }
            }
        }
        item {
            FilledTonalButton(onClick = search, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("更换其他来源") }
            if (!state.offlineOnly) SourceRefresh(state, model)
            Text("连接检查不代表整集播放质量。", style = MaterialTheme.typography.bodySmall)
        }
    }
    detail?.let { id -> state.checks[id]?.let { check ->
        val source = state.sources.firstOrNull { it.id == state.source }
        val text = "来源：${state.source}\n来源版本：${source?.version.orEmpty().ifBlank { "未提供" }}\n规则版本：${source?.rulesVersion.orEmpty().ifBlank { "未提供" }}\n线路：${state.lines.firstOrNull { it.id == id }?.name.orEmpty()}\n${check.phase}\n${check.detail}\n检查时间：${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(check.checkedAt))}\n连接检查不代表整集播放质量。"
        AlertDialog(onDismissRequest = { detail = null }, title = { Text("线路检查详情") }, text = { Text(text) },
            confirmButton = { TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { Text("复制诊断") } },
            dismissButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    } }
}

@Composable
internal fun EpisodePicker(state: PlaybackUiState, model: PlaybackViewModel, modifier: Modifier,
    cache: (List<PlaybackEpisode>) -> Unit, downloadMode: Boolean = false, onDownload: () -> Unit = {}, compact: Boolean = false,
    allowDetails: Boolean = false,
) {
    var reversed by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    var tools by remember { mutableStateOf(false) }
    LaunchedEffect(state.source, state.work?.id, state.line) { selection = emptySet(); page = 0 }
    val episodes = state.lines.firstOrNull { it.id == state.line }?.episodes.orEmpty().let { if (reversed) it.reversed() else it }
    val shown = episodes.chunked(60).getOrNull(page).orEmpty()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val columns = when {
        allowDetails && showDetails -> 1
        LocalDensity.current.fontScale >= 1.6f -> 2
        LocalDensity.current.fontScale >= 1.3f -> 3
        compact -> 5
        else -> 4
    }
    fun downloaded(id: String) = state.downloads.any { it.info.episode.id == id && it.info.source == state.source && it.info.work.id == state.work?.id && it.state == Download.STATE_COMPLETED }
    Column(modifier) {
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (downloadMode) "缓存集数" else if (compact) "选集 · ${episodes.size} 集" else "共 ${episodes.size} 集", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (allowDetails) IconButton(onClick = { showDetails = !showDetails }, modifier = Modifier.size(48.dp)) {
                        AppIcon(if (showDetails) AppIcons.Grid else AppIcons.List, if (showDetails) "切换到紧凑网格" else "切换到详情列表")
                    }
                    if (!downloadMode && !state.offlineOnly) IconButton(onClick = onDownload, modifier = Modifier.size(48.dp)) {
                        AppIcon(AppIcons.Download, "缓存集数")
                    }
                    Box {
                        TextButton(onClick = { tools = true }) { Text(if (reversed) "倒序" else "正序"); AppIcon(AppIcons.Expand, "选集工具", Modifier.size(18.dp)) }
                        DropdownMenu(tools, { tools = false }) {
                            DropdownMenuItem(text = { Text(if (reversed) "正序排列" else "倒序排列") }, onClick = { reversed = !reversed; page = 0; tools = false })
                            val playingEpisode = state.session?.takeIf {
                                it.source == state.source && it.work.id == state.work?.id
                            }?.episode
                            val currentIndex = episodes.indexOfFirst { it.id == playingEpisode?.id }
                            DropdownMenuItem(
                                text = { Text("定位当前集") },
                                enabled = currentIndex >= 0,
                                onClick = {
                                    tools = false
                                    page = currentIndex / 60
                                    scope.launch {
                                        withFrameNanos { }
                                        listState.animateScrollToItem(currentIndex % 60 / columns + 1)
                                    }
                                },
                            )
                            if (!downloadMode && !state.offlineOnly) DropdownMenuItem(text = { Text("刷新集数") }, enabled = !state.busy,
                                onClick = { tools = false; model.reloadEpisodes() })
                        }
                    }
                }
                if (episodes.size > 60) Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    episodes.chunked(60).forEachIndexed { index, _ -> FilterChip(page == index, { page = index }, label = { Text("${index * 60 + 1}–${minOf((index + 1) * 60, episodes.size)}") }) }
                }
                if (downloadMode) TextButton(onClick = { selection = shown.filterNot { downloaded(it.id) }.map { it.id }.toSet() }) { Text("全选本段") }
                if (episodes.isEmpty()) Text("此线路暂无可用集数，可刷新或选择其他来源。")
            }
            items(shown.chunked(columns), key = { it.first().id }) { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { episode ->
                        val cached = downloaded(episode.id)
                        if (downloadMode) {
                            val selected = episode.id in selection
                            Surface(onClick = { selection = if (selected) selection - episode.id else selection + episode.id },
                                enabled = !state.busy && !cached, shape = playbackTokens().episode,
                                border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else playbackTokens().edge),
                                color = when {
                                    cached -> MaterialTheme.colorScheme.surfaceContainerLow
                                    selected -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surface
                                },
                                contentColor = if (cached) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f).heightIn(min = 64.dp)) {
                                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(episode.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = PlaybackTabularNumbers))
                                    if (cached || selected) Text(if (cached) "已有" else "已选", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        } else {
                            PlaybackEpisodeCard(state, model, episode, cached, Modifier.weight(1f), compact, columns == 1)
                        }
                    }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            item { state.downloadNotice?.let { Text(it) } }
        }
        if (downloadMode) {
            val tokens = playbackTokens()
            val selectedEpisodes = episodes.filter { it.id in selection && !downloaded(it.id) }
            Surface(Modifier.fillMaxWidth().padding(10.dp), shape = tokens.card, color = tokens.colors.surfaceContainerLow,
                border = BorderStroke(1.dp, tokens.edge)) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("已选 ${selectedEpisodes.size} 集 · 大小待获取",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = PlaybackTabularNumbers))
                    Button(onClick = { cache(selectedEpisodes); selection = emptySet() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = tokens.capsule,
                        enabled = selectedEpisodes.isNotEmpty() && !state.downloadBusy) { Text("加入下载队列") }
                }
            }
        }
    }
}

@Composable
private fun PlaybackEpisodeCard(
    state: PlaybackUiState, model: PlaybackViewModel, episode: PlaybackEpisode, cached: Boolean,
    modifier: Modifier = Modifier, compact: Boolean = false, details: Boolean = true,
) {
    val tokens = playbackTokens()
    val session = state.session
    val current = session?.let { it.episode.id == episode.id && it.source == state.source && it.work.id == state.work?.id } == true
    val opening = state.openingTarget?.id == episode.id
    val highlighted = opening || (current && state.openingTarget == null)
    val watched = episode.number?.let { it <= (state.anime?.watchedEpisodes ?: 0) } == true
    val checkpoint = remember(state.source, state.work?.id, session?.id, state.openingTarget?.id, episode.id) {
        model.episodeCheckpoint(state.source, state.work?.id, episode.id)
    }
    val progress = checkpoint?.let { if (it.durationMs > 0) (it.positionMs.toFloat() / it.durationMs).coerceIn(0f, 1f) else 0f } ?: 0f
    val accessibleStatus = listOfNotNull(
        if (opening) (if (state.busy) "正在打开" else "打开失败") else state.playbackStatus.takeIf { current },
        "已看".takeIf { watched }, "已缓存".takeIf { cached },
        checkpoint?.takeIf { progress > 0f }?.let { "上次看到 ${playbackTime(it.positionMs)}" },
    ).joinToString("，")
    Surface(onClick = { model.play(episode) }, enabled = !state.busy,
        shape = tokens.episode,
        modifier = modifier.heightIn(min = if (compact) 52.dp else 62.dp).semantics {
            if (accessibleStatus.isNotBlank()) contentDescription = accessibleStatus
        },
        border = BorderStroke(1.dp, if (highlighted) tokens.colors.primary else tokens.edge),
        color = when {
            highlighted -> tokens.colors.primaryContainer
            watched || compact -> tokens.colors.surfaceContainerLow
            else -> tokens.colors.surface
        },
    ) {
        Box {
            Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 4.dp else 10.dp, vertical = 7.dp),
                horizontalAlignment = if (details) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (compact) episode.number?.toString() ?: episode.label else episode.label,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = PlaybackTabularNumbers),
                    maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (highlighted || watched || cached || details && progress > 0f) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, if (details) Alignment.Start else Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (highlighted) PlaybackEpisodeBars(current && state.playbackStatus == "播放中" && !opening)
                        if (watched && !highlighted) Box(Modifier.size(6.dp).background(Color(0xFF4AB987), CircleShape))
                        if (cached) Text("缓", Modifier.background(tokens.colors.surface, tokens.episode).padding(horizontal = 3.dp),
                            style = MaterialTheme.typography.labelSmall, color = tokens.colors.onSurfaceVariant, maxLines = 1)
                        if (details && progress > 0f && checkpoint != null) {
                            Text(playbackTime(checkpoint.positionMs), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = PlaybackTabularNumbers))
                        }
                    }
                }
            }
            if (progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(2.5.dp).background(tokens.progress))
        }
    }
}

@Composable
private fun PlaybackEpisodeBars(playing: Boolean) {
    val tint = playbackTokens().colors.primary
    val animated = playing && playbackMotionEnabled()
    val transition = if (animated) rememberInfiniteTransition(label = "episode activity") else null
    val phase = transition?.animateFloat(0f, 6.283f, infiniteRepeatable(tween(780, easing = LinearEasing)), label = "episode level")
    Canvas(Modifier.size(12.dp, 10.dp)) {
        repeat(3) { index ->
            val part = phase?.value?.let { 0.55f + 0.32f * kotlin.math.sin(it + index * 1.15f) } ?: (0.85f - index * 0.19f)
            val x = (index + 0.5f) * size.width / 3f
            drawLine(tint, Offset(x, size.height * (1f - part)), Offset(x, size.height - 1.dp.toPx()), 1.7.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun ContinueWatchingContent(state: PlaybackUiState, model: PlaybackViewModel, episodes: () -> Unit, download: () -> Unit, modifier: Modifier) {
    val current = state.session ?: return
    val tokens = playbackTokens()
    val all = state.lines.firstOrNull { it.id == state.line }?.episodes.orEmpty()
    val next = availableNextEpisode(state, current)
    val currentIndex = all.indexOfFirst { it.id == current.episode.id }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (next != null) Surface(onClick = model::nextEpisode, enabled = !state.busy,
                shape = tokens.card, color = tokens.colors.primaryContainer, border = BorderStroke(1.dp, tokens.edge)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("下一集", style = MaterialTheme.typography.labelMedium, color = tokens.colors.primary)
                        Text(next.label, style = MaterialTheme.typography.titleMedium)
                    }
                    AppIcon(AppIcons.Play, null, Modifier.size(22.dp))
                }
            } else Text("当前线路暂无连续下一集")
            Row {
                TextButton(onClick = episodes, modifier = Modifier.heightIn(min = 48.dp)) { Text("全部选集") }
                if (!state.offlineOnly) TextButton(onClick = download, modifier = Modifier.heightIn(min = 48.dp)) { Text("缓存集数") }
            }
            Text("接下来", style = MaterialTheme.typography.titleMedium)
        }
        items(all.drop(currentIndex + 1).take(3), key = { it.id }) { episode ->
            val cached = state.downloads.any { it.info.source == state.source && it.info.work.id == state.work?.id &&
                it.info.episode.id == episode.id && it.state == Download.STATE_COMPLETED }
            PlaybackEpisodeCard(state, model, episode, cached, Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackSettingsContent(settings: PlaybackSettings, update: (PlaybackSettings) -> Unit, upscaleStatus: String = "") {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaybackSwitchRow("自动记录已看进度", settings.autoMarkProgress, { update(settings.copy(autoMarkProgress = it)) })
                Text(if (settings.autoMarkProgress) "已开启 · 自动接续记录集数" else "已关闭 · 保留续播和手动记录",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text("累计实际播放达到本集 90% 后自动记集，可撤销。拖动跳过不计，重看不重复增加；跳集或特别篇请手动调整。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("开关仅保存在本机；Bangumi 上报另由同步设置控制。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("播放页外观风格", style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val dark = playbackTokens(settings.visualStyle).colors.onSurface.luminance() > 0.5f
            PlaybackVisualStyle.entries.forEach { style ->
                val selected = settings.visualStyle == style
                val tokens = playbackTokens(settings.visualStyle)
                Surface(
                    shape = tokens.card,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else tokens.edge),
                    modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) {
                        update(settings.copy(visualStyle = style))
                    },
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(14.dp).background(playbackStyleAccent(style, dark), CircleShape))
                        Text(style.title + if (style == PlaybackVisualStyle.AURORA) " · 默认" else "")
                    }
                }
            }
        }
        Text("观看布局", style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchingLayout.entries.forEach { layout ->
                PlaybackOptionRow(layout.title + if (layout == WatchingLayout.TABBED) " · 默认" else "", layout.description,
                    settings.layout == layout) { update(settings.copy(layout = layout)) }
            }
        }
        Text("切换布局保留当前播放", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("画质增强／超分 · 已选${settings.upscale.title}", style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybackUpscale.entries.forEach { mode ->
                PlaybackOptionRow(mode.title, mode.description, settings.upscale == mode) { update(settings.copy(upscale = mode)) }
            }
        }
        if (settings.upscale == PlaybackUpscale.AI) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.animeow.app.data.playback.PlaybackAiQuality.entries.forEach { quality ->
                    FilterChip(settings.aiQuality == quality, { update(settings.copy(aiQuality = quality)) }, label = { Text(quality.title) })
                }
            }
            Text(settings.aiQuality.description, style = MaterialTheme.typography.bodySmall)
        }
        if (upscaleStatus.isNotBlank()) Text(upscaleStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        Text("默认关闭。放大不等于原生高分辨率；出现卡顿可切回原画。", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("倍速")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { playbackSpeeds.forEach { speed -> FilterChip(settings.speed == speed, { update(settings.copy(speed = speed)) }, label = { Text("${speed}×") }) } }
        PlaybackSwitchRow("自动下一集", settings.autoNext, { update(settings.copy(autoNext = it)) })
        Text("仅在前台、同线路有连续编号的下一集时连播。", style = MaterialTheme.typography.bodySmall)
        Text("画面")
        Row { FilterChip(!settings.crop, { update(settings.copy(crop = false)) }, label = { Text("适应") }); FilterChip(settings.crop, { update(settings.copy(crop = true)) }, label = { Text("裁剪") }) }
        Text("按钮跳转时长")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { playbackSkipSeconds.forEach { seconds -> FilterChip(settings.skipSeconds == seconds, { update(settings.copy(skipSeconds = seconds)) }, label = { Text("$seconds 秒") }) } }
        Text("双击暂停／继续；横向拖动预览，松手跳转，上滑取消。按钮跳转时长不影响横拖灵敏度。", style = MaterialTheme.typography.bodySmall)
        PlaybackSwitchRow("全屏自动锁定", settings.autoLock, { update(settings.copy(autoLock = it)) })
    }
}

@Composable
private fun PlaybackSwitchRow(title: String, checked: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked,
        role = androidx.compose.ui.semantics.Role.Switch, onValueChange = update), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(checked, null)
    }
}

@Composable
private fun PlaybackOptionRow(title: String, description: String, selected: Boolean, choose: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
