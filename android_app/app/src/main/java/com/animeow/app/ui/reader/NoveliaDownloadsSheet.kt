package com.animeow.app.ui.reader

import com.animeow.app.data.reader.displayVolumeLabel
import com.animeow.app.data.reader.NoveliaVolume

import android.app.Application
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.reader.SavedNoveliaVolume
import com.animeow.app.ui.components.ConfirmationDialog
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.components.motionAnimateItem

internal data class DownloadedBook(
    val key: String,
    val entries: List<SavedNoveliaVolume>,
    val recent: NoveliaVolume?,
)

internal fun groupDownloadedBooks(entries: List<SavedNoveliaVolume>, readableIds: Set<Long>): List<DownloadedBook> =
    entries.groupBy { row -> row.book?.let { "book/${it.id}" } ?: "source/${row.volume.novelId}" }
        .map { (key, rows) ->
            // A single local book can have several sources. Keep editions of each file together.
            val ordered = rows.groupBy { it.volume.novelId to it.volume.remoteName }.values.flatten()
            val available = rows.filter { it.book != null && it.fileBytes != null }.map { it.volume }
            DownloadedBook(key, ordered, latestReadableNoveliaVolume(available, readableIds))
        }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoveliaDownloadsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val downloadGate = rememberNoveliaDownloadGate()
    val model: NoveliaViewModel = viewModel(key = "novelia-downloads") {
        NoveliaViewModel(context.applicationContext as Application, SavedStateHandle())
    }
    val entries by model.savedVolumes.collectAsStateWithLifecycle(initialValue = null)
    val state by model.state.collectAsStateWithLifecycle()
    StableModalBottomSheet(onDismissRequest = {
        if (state.activeDownload != null) model.cancelOperation()
        onDismiss()
    }) {
        val files = remember(entries) { entries?.filter { it.fileBytes != null }?.map { it.volume } }
        val readableIds = files?.let { rememberReadableNoveliaIds(model, it, state.activeDownload) }
        NoveliaDownloadList(
            entries = entries,
            readableIds = readableIds,
            state = state,
            onCancel = model::cancelOperation,
            onOpen = { bookId, volumeId ->
                // Keep the expanded book and list position when the reader returns.
                context.startActivity(BookReaderActivity.intent(context, bookId, volumeId))
            },
            onRepair = { volume -> downloadGate { model.repair(volume) } },
            onRemove = model::removeDownload,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoveliaDownloadList(
    entries: List<SavedNoveliaVolume>?,
    state: NoveliaUiState,
    onCancel: () -> Unit,
    onOpen: (Long, Long) -> Unit,
    onRepair: (NoveliaVolume) -> Unit,
    onRemove: (NoveliaVolume) -> Unit,
    readableIds: Set<Long>?,
) {
    val context = LocalContext.current
    val groups = remember(entries, readableIds) { groupDownloadedBooks(entries.orEmpty(), readableIds.orEmpty()) }
    val files = remember(entries) { entries.orEmpty().mapNotNull(SavedNoveliaVolume::fileBytes) }
    var confirmId by rememberSaveable { mutableStateOf<Long?>(null) }
    var expandedKeys by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val expanded = expandedKeys ?: listOfNotNull(groups.singleOrNull()?.key)
    val busy = state.workingLabel != null
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.75f).dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
    ) {
        item(key = "header") {
            Text("小说下载", style = MaterialTheme.typography.titleLarge)
            Text(
                if (entries == null) "正在读取"
                else "${groups.size} 本书 · ${files.size} 个已下载 · ${Formatter.formatFileSize(context, files.sum())}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (busy) {
                Text(state.workingLabel.orEmpty(), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.activeDownload != null) TextButton(onClick = onCancel) { Text("取消下载") }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (entries?.isEmpty() == true) {
            item(key = "empty") { Text("下载的小说会显示在这里。") }
        }
        groups.forEach { group ->
            val open = group.key in expanded
            val book = group.entries.first().book
            item(key = group.key) {
                Card(modifier = motionAnimateItem(Modifier.fillMaxWidth())) {
                    val title = book?.title ?: group.entries.first().volume.title
                    val action = if (open) "收起" else "展开"
                    Row(
                        Modifier.fillMaxWidth().animatedPressClick(onClickLabel = "$action$title 的译本") {
                            expandedKeys = if (open) expanded - group.key else expanded + group.key
                        }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            if (open) book?.originalTitle?.takeIf { it.isNotBlank() && it != title }?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium)
                            }
                            val downloaded = group.entries.count { it.fileBytes != null }
                            Text(
                                if (book == null) "未关联书籍，暂时无法直接阅读"
                                else "${group.entries.size} 个译本 · $downloaded 个已下载",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    val recent = group.recent
                    if (!open && recent != null && book != null) {
                        OutlinedButton(
                            onClick = { onOpen(book.id, recent.id) },
                            enabled = !busy,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                        ) {
                            Column {
                                Text("续读 · ${recent.displayVolumeLabel()}")
                                Text(recent.readingSummary(), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            if (open) items(group.entries, key = { it.volume.id }) { entry ->
                val volume = entry.volume
                val size = entry.fileBytes
                val label = volume.displayVolumeLabel()
                val readable = size != null && volume.id in readableIds.orEmpty()
                val fileLabel = when {
                    state.activeDownload == volume.downloadKey -> "下载中"
                    size == null -> "本机无文件"
                    readableIds == null -> "正在检查文件"
                    !readable -> "文件不可用"
                    else -> Formatter.formatFileSize(context, size)
                }
                Column(
                    modifier = motionAnimateItem(Modifier.fillMaxWidth()).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OfflineVolumeInfo(volume, if (volume.id == group.recent?.id) "最近阅读 · $fileLabel" else fileLabel)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (readable && book != null) {
                            val action = if (volume.hasReadingProgress) "续读" else "阅读"
                            OutlinedButton(
                                modifier = Modifier.semantics { contentDescription = "$action $label" },
                                enabled = !busy,
                                onClick = { onOpen(book.id, volume.id) },
                            ) { Text(action) }
                        } else if (!readable && (size == null || readableIds != null)) {
                            val action = if (state.failedDownload == volume.downloadKey) "重试" else "重新下载"
                            OutlinedButton(
                                modifier = Modifier.semantics { contentDescription = "$action $label" },
                                onClick = { onRepair(volume) }, enabled = !busy,
                            ) { Text(action) }
                        }
                        if (size != null) {
                            TextButton(
                                modifier = Modifier.semantics { contentDescription = "移除下载 $label" },
                                onClick = { confirmId = volume.id }, enabled = !busy,
                            ) { Text("移除下载") }
                        }
                    }
                }
            }
        }
    }
    entries?.firstOrNull { it.volume.id == confirmId && it.fileBytes != null }?.let { entry ->
        val volume = entry.volume
        ConfirmationDialog(
            title = "移除下载？",
            message = "将移除「${entry.book?.title ?: volume.title}」的「${volume.displayVolumeLabel()}」文件。阅读进度和书签会保留。",
            confirmLabel = "移除下载",
            onConfirm = {
                confirmId = null
                onRemove(volume)
            },
            onDismiss = { confirmId = null },
            destructive = true,
            busy = busy,
        )
    }
}
