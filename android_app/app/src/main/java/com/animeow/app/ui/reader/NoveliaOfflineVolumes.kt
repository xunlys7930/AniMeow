package com.animeow.app.ui.reader

import com.animeow.app.data.reader.displayVolumeLabel
import com.animeow.app.data.reader.readingChapter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.reader.NoveliaVolume
import com.animeow.app.data.reader.downloadedNovelIds
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.motionAnimateItem
import java.time.Instant
import java.time.format.DateTimeParseException

internal val NoveliaVolume.downloadKey: Triple<String, String, String>
    get() = Triple(novelId, remoteName, translator)

internal val NoveliaVolume.hasReadingProgress: Boolean
    get() = !lastReadAt.isNullOrBlank() || progressPermille > 0

internal fun NoveliaVolume.readingSummary(): String {
    if (!hasReadingProgress) return "未读"
    val progress = progressPermille.coerceIn(0, 1000)
    val percent = if (progress % 10 == 0) "${progress / 10}" else "${progress / 10}.${progress % 10}"
    return "${readingChapter()} · $percent%"
}

@Composable
internal fun OfflineVolumeInfo(volume: NoveliaVolume, availability: String? = null) {
    val label = volume.displayVolumeLabel()
    Text(label, style = MaterialTheme.typography.titleSmall)
    if (volume.title.isNotBlank() && !label.startsWith(volume.title)) {
        Text(volume.title, style = MaterialTheme.typography.bodyMedium)
    }
    Text(
        listOfNotNull(volume.readingSummary(), availability).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (volume.progressPermille > 0) {
        LinearProgressIndicator(
            progress = { volume.progressPermille.coerceIn(0, 1000) / 1000f },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

internal fun latestReadableNoveliaVolume(volumes: List<NoveliaVolume>, readableIds: Set<Long>): NoveliaVolume? =
    volumes.asSequence()
        .filter { it.id in readableIds }
        .mapNotNull { volume ->
            val timestamp = volume.lastReadAt ?: return@mapNotNull null
            try {
                volume to Instant.parse(timestamp)
            } catch (_: DateTimeParseException) {
                null
            }
        }
        .maxWithOrNull(compareBy<Pair<NoveliaVolume, Instant>> { it.second }.thenBy { it.first.id })
        ?.first

@Composable
internal fun rememberReadableNoveliaIds(
    model: NoveliaViewModel,
    volumes: List<NoveliaVolume>,
    activeDownload: Triple<String, String, String>?,
): Set<Long>? {
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeCount++ }
    val fileRevision by model.localFileRevision.collectAsStateWithLifecycle()
    val volumeKeys = volumes.map { it.id to it.downloadKey }
    val readableIds by produceState<Set<Long>?>(null, volumeKeys, resumeCount, activeDownload, fileRevision) {
        value = model.readableVolumeIds(volumes)
    }
    return readableIds
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NoveliaOfflineVolumes(anime: AnimeEntity) {
    val novelIds = remember(anime.externalSource, anime.externalId, anime.mergedSourcesJson) { anime.downloadedNovelIds() }
    if (novelIds.isEmpty()) return
    val model: NoveliaViewModel = viewModel()
    val context = LocalContext.current
    val downloadGate = rememberNoveliaDownloadGate()
    val volumes by remember(model, novelIds) { model.observeVolumes(novelIds) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val state by model.state.collectAsStateWithLifecycle()
    var showing by rememberSaveable(anime.id) { mutableStateOf(false) }
    if (volumes.isEmpty()) return

    val readableIds = rememberReadableNoveliaIds(model, volumes, state.activeDownload)
    val recent = remember(volumes, readableIds) { latestReadableNoveliaVolume(volumes, readableIds.orEmpty()) }
    val volumeListState = rememberLazyListState()
    fun openVolume(id: Long) {
        context.startActivity(BookReaderActivity.intent(context, anime.id, id))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (recent != null) {
            Button(onClick = { openVolume(recent.id) }) {
                Column {
                    Text("继续阅读 · ${recent.displayVolumeLabel()}")
                    Text(recent.readingSummary(), style = MaterialTheme.typography.labelSmall)
                }
            }
            OutlinedButton(onClick = { showing = true }) { Text("选择卷目") }
        } else {
            Button(onClick = { showing = true }) { Text("离线阅读（${volumes.size} 个译本）") }
        }
    }
    if (!showing) return

    StableModalBottomSheet(onDismissRequest = {
        model.cancelOperation()
        showing = false
    }) {
        LazyColumn(
            state = volumeListState,
            modifier = Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.75f).dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item {
                Text("离线卷目", style = MaterialTheme.typography.titleLarge)
                state.workingLabel?.let {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = model::cancelOperation) { Text("取消下载") }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            items(volumes, key = NoveliaVolume::id) { volume ->
                val readable = volume.id in readableIds.orEmpty()
                val availability = when {
                    state.activeDownload == volume.downloadKey -> "下载中"
                    state.failedDownload == volume.downloadKey -> "下载失败 · 重试"
                    readableIds == null -> "正在检查文件"
                    !readable -> "文件不可用 · 重新下载"
                    volume.id == recent?.id -> "最近阅读"
                    else -> null
                }
                Card(
                    onClick = {
                        if (readable) openVolume(volume.id) else downloadGate { model.repair(volume, ::openVolume) }
                    },
                    enabled = readableIds != null && state.activeDownload == null,
                    modifier = motionAnimateItem(Modifier.fillMaxWidth(), enableFade = false),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OfflineVolumeInfo(volume, availability)
                    }
                }
            }
        }
    }
}
