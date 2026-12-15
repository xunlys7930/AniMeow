@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.animeow.app.ui.playback

import com.animeow.app.data.local.supportsPlayback

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.media3.exoplayer.offline.Download
import com.animeow.app.data.playback.PlaybackDownloadInfo
import com.animeow.app.data.playback.PlaybackDownloads
import com.animeow.app.data.playback.PlaybackPreferences
import com.animeow.app.data.playback.playbackCompleted
import com.animeow.app.ui.icons.Playback
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.playback.PlaybackHistory
import com.animeow.app.data.playback.PlaybackIdentities
import com.animeow.app.data.playback.PlaybackAssociations
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons

@Composable
internal fun PlaybackEntryButton(anime: AnimeEntity) {
    if (!anime.subjectType.supportsPlayback()) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val history = remember { PlaybackHistory(context) }
    val key = remember(anime.id, anime.createdAt) { PlaybackIdentities(context).key(anime) }
    var checkpoint by remember(key) { mutableStateOf(history.read(key)) }
    var resumeCount by remember(key) { mutableIntStateOf(0) }
    val label = remember(key, checkpoint) {
        PlaybackAssociations(context).read(key)?.takeIf { it.source == checkpoint?.source && it.work.id == checkpoint?.workId }
            ?.lines?.flatMap { it.episodes }?.firstOrNull { it.id == checkpoint?.episodeId }?.label
    }
    DisposableEffect(lifecycle, key) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) {
            checkpoint = history.read(key)
            resumeCount++
        } }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var cached by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key, resumeCount) {
        try {
            cached = PlaybackDownloads.get(context).list().count { download ->
                download.state == Download.STATE_COMPLETED && PlaybackDownloadInfo.decode(download.request.data)?.workKey == key
            }
        } catch (failure: java.io.IOException) {
            Log.w("PlaybackEntry", "Could not read cached episodes", failure)
        }
    }
    val style = remember(context, resumeCount) { PlaybackPreferences(context).read().visualStyle }
    val tokens = rememberPlaybackTokens(style)
    val atEnd = playbackCompleted(checkpoint)
    val title = when {
        checkpoint == null -> "观看"
        atEnd -> label?.let { "重播 · $it" } ?: "重播上次一集"
        else -> label?.let { "继续观看 · $it" } ?: "继续观看"
    }
    val progress = checkpoint?.let { if (it.durationMs > 0) (it.positionMs.toFloat() / it.durationMs).coerceIn(0f, 1f) else 0f } ?: 0f
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp)) {
        val stack = maxWidth < 286.dp || (LocalDensity.current.fontScale >= 1.35f && maxWidth < 360.dp)
        val main: @Composable (Modifier) -> Unit = { modifier ->
            Surface(onClick = { context.startActivity(PlaybackActivity.intent(context, anime.id)) },
                modifier = modifier.heightIn(min = 56.dp), shape = tokens.capsule,
                color = tokens.colors.primaryContainer, contentColor = tokens.colors.onPrimaryContainer,
                border = BorderStroke(1.dp, tokens.edge)) {
                Box {
                    Box(Modifier.matchParentSize().background(tokens.progress, alpha = 0.10f))
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(Modifier.size(32.dp).background(tokens.colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(AppIcons.Playback.Play), null, Modifier.size(20.dp), tint = tokens.colors.onPrimary)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val last = checkpoint
                            Text(if (last == null) "首次需要选择来源" else "上次看到 " + playbackTime(last.positionMs) +
                                if (last.durationMs > 0) " / " + playbackTime(last.durationMs) else "",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = PlaybackTabularNumbers))
                        }
                    }
                    if (progress > 0f) Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp)
                        .fillMaxWidth(progress).height(3.dp).clip(CircleShape).background(tokens.progress))
                }
            }
        }
        val discussion: @Composable () -> Unit = {
            OutlinedButton(
                onClick = { context.startActivity(WatchDiscussionActivity.library(context, anime.id)) },
                modifier = Modifier.heightIn(min = 56.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, tokens.edge),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.colors.onSurface),
            ) {
                AppIcon(AppIcons.Chat, null, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("讨论", softWrap = false)
            }
        }
        if (normalizeSubjectType(anime.subjectType) != "anime") {
            main(Modifier.fillMaxWidth())
        } else if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                main(Modifier.fillMaxWidth())
                discussion()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                main(Modifier.weight(1f))
                discussion()
            }
        }
    }
    if (cached > 0) TextButton(
        onClick = { context.startActivity(PlaybackActivity.downloads(context)) },
        modifier = Modifier.heightIn(min = 48.dp),
    ) { Text("已缓存 $cached 集") }
}
