package com.animeow.app.ui.reader

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.animeow.app.data.reader.BookReadingStateEntity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.reader.BookReaderRepository
import com.animeow.app.data.reader.legado.LegadoLauncher
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.util.userSafeMessage
import kotlinx.coroutines.launch

/**
 * 书籍详情页的小说下载、本地阅读和进度同步操作区。
 * 严格仅对 `book` 类型作品渲染，不影响任何动画详情布局。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookReadingEntryButton(
    anime: AnimeEntity,
    onOpenLegadoSync: (() -> Unit)? = null,
    onOpenNovelia: ((String) -> Unit)? = null,
) {
    if (!anime.subjectType.isBookSubjectType()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember(context.applicationContext) { BookReaderRepository(context) }
    val readingState by remember(repository, anime.id) {
        repository.observeState(anime.id)
    }.collectAsStateWithLifecycle(initialValue = null)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching { repository.bindLocalEbook(anime.id, uri) }
                    .onSuccess {
                        context.startActivity(BookReaderActivity.intent(context, anime.id))
                    }
                    .onFailure { error ->
                        Toast.makeText(context, error.userSafeMessage("绑定电子书失败"), Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.52f),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val state = readingState
            if (onOpenNovelia != null) {
                Button(
                    onClick = { onOpenNovelia(anime.title) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("获取小说")
                }
            }
            NoveliaOfflineVolumes(anime)
            LocalBookEntry(
                state = state,
                onRead = { context.startActivity(BookReaderActivity.intent(context, anime.id)) },
                onPick = { picker.launch(arrayOf("application/epub+zip", "text/plain", "*/*")) },
            )

            if (state != null && state.hasLegadoLink) {
                val legadoChapter = state.legadoChapterTitle?.takeIf(String::isNotBlank)
                    ?: state.legadoChapterIndex?.let { "第 ${it + 1} 章" }
                    ?: "尚未开始阅读"
                val totalSuffix = state.legadoTotalChapters?.takeIf { it > 0 }?.let { "（共 $it 章）" }.orEmpty()
                Text(
                    text = "《开源阅读》进度：$legadoChapter$totalSuffix" +
                        if (!state.syncProgressToMain) " · 已开启卷/章隔离保护" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state?.hasLocalBook == true) {
                    AssistChip(
                        onClick = { picker.launch(arrayOf("application/epub+zip", "text/plain", "*/*")) },
                        leadingIcon = { Icon(AppIcons.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("更换电子书文件") },
                    )
                }
                if (state?.hasLegadoLink == true) {
                    AssistChip(
                        onClick = {
                            LegadoLauncher.openLegado(context, state.legadoBookUrl.orEmpty()).feedback?.let { message ->
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                        },
                        leadingIcon = { Icon(AppIcons.OpenExternal, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("打开《开源阅读》继续阅读") },
                    )
                }
                if (onOpenLegadoSync != null) {
                    AssistChip(
                        onClick = onOpenLegadoSync,
                        leadingIcon = { Icon(AppIcons.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(if (state?.hasLegadoLink == true) "更新《开源阅读》进度" else "从《开源阅读》同步") },
                    )
                }
            }
        }
    }
}

@Composable
internal fun LocalBookEntry(state: BookReadingStateEntity?, onRead: () -> Unit, onPick: () -> Unit) {
    val local = state?.hasLocalBook == true
    val started = state != null && (!state.lastReadAt.isNullOrBlank() || state.progressPermille > 0 ||
        state.chapterIndex > 0 || state.blockIndex > 0 || state.charOffset > 0)
    val chapter = (state?.chapterIndex ?: 0).coerceAtLeast(0).toLong() + 1
    val total = state?.totalChapters?.takeIf { it >= chapter }
    val position = if (total != null) "第 $chapter/$total 章" else "第 $chapter 章"
    val chapterName = state?.chapterTitle?.trim()?.takeIf { it.isNotEmpty() }
    val title = when {
        local -> chapterName ?: state.localFileName?.takeIf { it.isNotBlank() } ?: "本地电子书"
        started || total != null -> "云端记录 · ${chapterName ?: position}"
        else -> "本地电子书"
    }
    val progress = (state?.progressPermille ?: 0).coerceIn(0, 1000)
    val summary = when {
        local -> "${state.fileFormat?.takeIf { it.isNotBlank() } ?: "本地文件"} · $position · ${progress / 10}.${progress % 10}%"
        started || total != null -> "选择相同版本的 TXT 或 EPUB 文件，从上次位置继续阅读"
        else -> "支持本机 TXT 和 EPUB 文件，含轻小说插图"
    }
    val info: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(AppIcons.Book, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val action: @Composable (Modifier) -> Unit = { modifier ->
        if (local) Button(onClick = onRead, modifier = modifier) {
            Text(if (started) "继续阅读" else "开始阅读")
        } else OutlinedButton(onClick = onPick, modifier = modifier) { Text("选择电子书") }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < (338f * LocalDensity.current.fontScale).dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                info(Modifier.fillMaxWidth())
                action(Modifier.fillMaxWidth())
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                info(Modifier.weight(1f))
                action(Modifier)
            }
        }
    }
}
