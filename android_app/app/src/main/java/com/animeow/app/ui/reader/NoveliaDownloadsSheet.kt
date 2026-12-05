package com.animeow.app.ui.reader

import android.app.Application
import android.text.format.Formatter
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.reader.SavedNoveliaVolume
import com.animeow.app.ui.components.ConfirmationDialog
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.motionAnimateItem

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NoveliaDownloadsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val downloadGate = rememberNoveliaDownloadGate()
    val model: NoveliaViewModel = viewModel(key = "novelia-downloads") {
        NoveliaViewModel(context.applicationContext as Application, SavedStateHandle())
    }
    val entries by model.savedVolumes.collectAsStateWithLifecycle(initialValue = null)
    val state by model.state.collectAsStateWithLifecycle()
    var confirmId by rememberSaveable { mutableStateOf<Long?>(null) }
    val busy = state.workingLabel != null

    StableModalBottomSheet(onDismissRequest = {
        if (state.activeDownload != null) model.cancelOperation()
        onDismiss()
    }) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.75f).dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            item(key = "header") {
                Text("小说下载", style = MaterialTheme.typography.titleLarge)
                val files = entries.orEmpty().mapNotNull(SavedNoveliaVolume::fileBytes)
                Text(
                    if (entries == null) "正在读取"
                    else "${files.size} 个已下载 · ${Formatter.formatFileSize(context, files.sum())}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (busy) {
                    Text(state.workingLabel.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (state.activeDownload != null) TextButton(onClick = model::cancelOperation) { Text("取消下载") }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (entries?.isEmpty() == true) {
                item(key = "empty") { Text("从 Novelia 下载的小说会显示在这里。") }
            }
            items(entries.orEmpty(), key = { it.volume.id }) { entry ->
                val volume = entry.volume
                val book = entry.book
                val size = entry.fileBytes
                Card(modifier = motionAnimateItem(Modifier.fillMaxWidth(), enableFade = false)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(book?.title ?: volume.title, style = MaterialTheme.typography.titleMedium)
                        val fileLabel = size?.let { Formatter.formatFileSize(context, it) } ?: "本机无文件"
                        val parts = listOfNotNull(volume.title.takeIf { book != null }, volume.editionLabel, fileLabel)
                        Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (size != null) {
                                if (book != null) OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        onDismiss()
                                        context.startActivity(BookReaderActivity.intent(context, book.id, volume.id))
                                    },
                                ) { Text(if (volume.lastReadAt == null) "阅读" else "续读") }
                                TextButton(onClick = { confirmId = volume.id }, enabled = !busy) { Text("移除下载") }
                            } else {
                                OutlinedButton(onClick = { downloadGate { model.repair(volume) } }, enabled = !busy) {
                                    Text(if (state.failedDownload == volume.downloadKey) "重试" else "重新下载")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    entries?.firstOrNull { it.volume.id == confirmId }?.let { entry ->
        ConfirmationDialog(
            title = "移除下载？",
            message = "将移除「${entry.volume.title}」的 ${entry.volume.editionLabel} 译本文件。阅读进度和书签会保留。",
            confirmLabel = "移除下载",
            onConfirm = {
                confirmId = null
                model.removeDownload(entry.volume)
            },
            onDismiss = { confirmId = null },
            destructive = true,
            busy = busy,
        )
    }
}
