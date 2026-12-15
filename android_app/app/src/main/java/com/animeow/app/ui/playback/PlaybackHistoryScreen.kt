package com.animeow.app.ui.playback

import com.animeow.app.data.local.supportsPlayback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.playback.*
import com.animeow.app.ui.components.motionAnimateContentSize
import com.animeow.app.ui.components.motionAnimateItem
import com.animeow.app.ui.components.motionExpandIn
import com.animeow.app.ui.components.motionShrinkOut
import kotlinx.coroutines.launch

/** Marks the detail activity opened from this list so back returns here. */
internal const val EXTRA_RETURN_TO_HISTORY = "playback_history_return"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackHistoryScreen(back: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as AniMeowApplication
    val history = remember { PlaybackHistory(context) }
    var rows by remember { mutableStateOf(history.entries()) }
    var removing by remember { mutableStateOf<List<PlaybackHistoryEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val associations = remember(context) { PlaybackAssociations(context) }
    val tokens = playbackTokens()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { rows = history.entries() }
    LaunchedEffect(history) {
        val identities = PlaybackIdentities(context)
        app.database.libraryDao().getActiveAnimes().filter { it.subjectType.supportsPlayback() }.forEach { anime ->
            val key = identities.key(anime)
            val checkpoint = history.read(key)
            val label = associations.read(key)?.lines?.flatMap { it.episodes }?.firstOrNull { it.id == checkpoint?.episodeId }?.label.orEmpty()
            history.importExisting(key, anime, label)
        }
        rows = history.entries()
    }
    fun open(row: PlaybackHistoryEntry, fromStart: Boolean, details: Boolean = false, next: Boolean = false) { scope.launch {
        val anime = app.database.libraryDao().getAnime(row.animeId)
        if (anime == null || anime.deletedAt != null || !anime.subjectType.supportsPlayback() || PlaybackIdentities(context).key(anime) != row.key) {
            error = "原作品已移除或记录已变化，可移除此条历史；下载仍可在下载管理中查看。"
        } else {
            if (details) {
                context.startActivity(android.content.Intent(context, com.animeow.app.MainActivity::class.java)
                    .putExtra(com.animeow.app.data.reminder.AnimeReminderNotifier.EXTRA_ANIME_ID, row.animeId)
                    .putExtra(EXTRA_RETURN_TO_HISTORY, true))
                return@launch
            }
            if (fromStart) row.checkpoint?.let { history.save(row.key, it.copy(positionMs = 0)) }
            context.startActivity(PlaybackActivity.intent(context, row.animeId).apply {
                if (next) row.checkpoint?.let { putExtra("nextFromCheckpoint", playbackResumeToken(it)) }
            })
        }
    } }
    Scaffold(
        containerColor = tokens.colors.background,
        topBar = {
            TopAppBar(
                title = { Text("播放历史") },
                navigationIcon = {
                    IconButton(onClick = back) {
                        com.animeow.app.ui.icons.AppIcon(com.animeow.app.ui.icons.AppIcons.Back, contentDescription = "返回")
                    }
                },
                actions = { TextButton(onClick = { removing = rows }, enabled = rows.isNotEmpty()) { Text("清空") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "error") {
                AnimatedVisibility(visible = error != null, enter = motionExpandIn(), exit = motionShrinkOut()) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
            if (rows.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.animeow.app.ui.icons.AppIcon(
                        com.animeow.app.ui.icons.AppIcons.History,
                        contentDescription = null,
                        modifier = Modifier.size(42.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                    Text("还没有播放历史", style = MaterialTheme.typography.titleLarge)
                    Text("开始观看后，会在这里保留续播位置", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = back) { Text("返回收藏") }
                }
            }
            items(rows, key = { it.key }) { row ->
                val next = remember(row) { completedPlaybackNext(row.checkpoint, associations.read(row.key)) }
                PlaybackHistoryCard(row, next != null, Modifier.then(motionAnimateItem()).motionAnimateContentSize(),
                    resume = { open(row, false, next = next != null) },
                    restart = { open(row, fromStart = !playbackCompleted(row.checkpoint)) },
                    details = { open(row, fromStart = false, details = true) },
                    remove = { removing = listOf(row) },
                )
            }
        }
    }
    removing?.let { selected -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("清除播放历史？") },
        text = { Text("仅清除这 ${selected.size} 部作品的播放历史和续播位置，保留资料库已看进度、评分和下载。") },
        confirmButton = { TextButton(onClick = { selected.forEach { history.remove(it.key) }; rows = history.entries(); removing = null }) { Text("清除历史") } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text("保留") } }) }
}


@Composable
internal fun PlaybackHistoryCard(
    row: PlaybackHistoryEntry, canPlayNext: Boolean, modifier: Modifier = Modifier,
    resume: () -> Unit, restart: () -> Unit, details: () -> Unit, remove: () -> Unit,
) {
    val tokens = playbackTokens()
    val completed = playbackCompleted(row.checkpoint)
    var menu by remember { mutableStateOf(false) }
    Surface(modifier.fillMaxWidth(), shape = tokens.card,
        color = tokens.colors.surface, border = BorderStroke(1.dp, tokens.edge)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val saved = row.checkpoint
                Box(Modifier.size(60.dp, 80.dp).clip(tokens.episode)) {
                    PlaybackCover(row.cover, modifier = Modifier.matchParentSize(), compact = true)
                    if (saved != null && saved.durationMs > 0L) {
                        val fraction = (saved.positionMs.toFloat() / saved.durationMs).coerceIn(0f, 1f)
                        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp)
                            .background(tokens.colors.surfaceContainerLow)) {
                            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(tokens.progress))
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (row.episode.isNotBlank()) Text(row.episode, style = MaterialTheme.typography.bodyMedium)
                    if (saved != null) Text(
                        playbackTime(saved.positionMs) + if (saved.durationMs > 0) " / ${playbackTime(saved.durationMs)}" else " · 时长未知",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = PlaybackTabularNumbers),
                        color = tokens.colors.onSurfaceVariant,
                    )
                    Text(playbackHistoryRelativeTime(row.updatedAt), style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.onSurfaceVariant)
                }
                Box(Modifier.align(Alignment.Top)) {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                        AppIcon(AppIcons.MoreVertical, "更多播放历史操作")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (canPlayNext || !completed && saved != null) {
                            DropdownMenuItem(text = { Text(if (completed) "重播本集" else "从头播放") }, onClick = {
                                menu = false
                                restart()
                            })
                        }
                        DropdownMenuItem(text = { Text("查看详情") }, onClick = {
                            menu = false
                            details()
                        })
                        DropdownMenuItem(text = { Text("移除") }, onClick = {
                            menu = false
                            remove()
                        })
                    }
                }
            }
            FilledTonalButton(
                onClick = resume,
                shape = CircleShape, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
            ) {
                Text(when { canPlayNext -> "播放下一集"; completed -> "重播本集"; else -> "继续观看" })
            }
        }
    }
}

internal fun playbackHistoryRelativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    if (timestamp <= 0L) return "播放时间未知"
    val minutes = (now - timestamp).coerceAtLeast(0L) / 60_000
    return when {
        minutes == 0L -> "刚刚"
        minutes < 60L -> "${minutes} 分钟前"
        minutes < 1440L -> "${minutes / 60} 小时前"
        minutes < 10_080L -> "${minutes / 1440} 天前"
        else -> java.text.DateFormat.getDateInstance().format(java.util.Date(timestamp))
    }
}
