package com.animeow.app.ui.reader

import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.reader.ReaderTheme
import com.animeow.app.data.reader.ebook.EbookFormat
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.IconGlyph
import java.util.Date
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun ReaderStatusBar(state: BookReaderUiState, onMenu: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val deviceStatus by produceState("", context) {
        val battery = context.getSystemService(BatteryManager::class.java)
        while (true) {
            val time = DateFormat.getTimeFormat(context).format(Date())
            val level = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?.takeIf { it in 0..100 }?.let { " · 电量 $it%" }.orEmpty()
            value = time + level
            delay(15_000)
        }
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.currentChapterTitle,
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onMenu) { Text("菜单") }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("${state.bookPercent()}%", style = MaterialTheme.typography.labelMedium)
                Text(
                    deviceStatus,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
internal fun ReaderTopChromeBar(
    state: BookReaderUiState,
    fullscreen: Boolean,
    onBack: () -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenCharsetSheet: () -> Unit,
    onOpenInLegado: () -> Unit,
) {
    val hasBookmark = state.bookmarks.any {
        it.chapterIndex == state.currentChapterIndex && it.blockIndex == state.currentBlockIndex
    }
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f), shadowElevation = 4.dp) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { AppIcon(AppIcons.Back, contentDescription = "返回作品") }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(state.bookTitle, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        state.currentChapterTitle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onToggleBookmark) {
                    AppIcon(
                        if (hasBookmark) AppIcons.BookmarkFilled else AppIcons.Bookmark,
                        contentDescription = if (hasBookmark) "移除当前位置书签" else "添加书签",
                        tint = if (hasBookmark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = onToggleFullscreen) {
                    AppIcon(if (fullscreen) AppIcons.Close else AppIcons.Expand,
                        contentDescription = if (fullscreen) "退出全屏" else "全屏阅读")
                }
            }
            if (state.format == EbookFormat.TXT || !state.legadoBookUrl.isNullOrBlank()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    if (state.format == EbookFormat.TXT) {
                        TextButton(onClick = onOpenCharsetSheet) { Text("编码 · ${state.detectedCharset ?: "自动"}") }
                    }
                    if (!state.legadoBookUrl.isNullOrBlank()) {
                        TextButton(onClick = onOpenInLegado) { Text("打开《开源阅读》") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderBottomChromeBar(
    state: BookReaderUiState,
    theme: ReaderTheme,
    onBack: () -> Unit,
    onOpenToc: () -> Unit,
    onOpenIllustrations: () -> Unit,
    onToggleDayNight: () -> Unit,
    onOpenSettings: () -> Unit,
    onSeekChapter: (Int) -> Unit,
    onSeekBlock: (Int) -> Unit,
    onUndoJump: () -> Unit,
) {
    var withinChapter by rememberSaveable { mutableStateOf(false) }
    val lastIndex = if (withinChapter) state.currentBlocks.lastIndex else state.chapters.lastIndex
    val currentIndex = if (withinChapter) state.currentBlockIndex else state.currentChapterIndex
    var sliderValue by remember(withinChapter, currentIndex) { mutableFloatStateOf(currentIndex.toFloat()) }
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f), shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ReaderTool("作品", AppIcons.Book, onBack, Modifier.weight(1f))
                ReaderTool("目录", AppIcons.List, onOpenToc, Modifier.weight(1f))
                ReaderTool("插图", AppIcons.Image, onOpenIllustrations, Modifier.weight(1f))
                ReaderTool(if (theme.lightStatusBars) "夜间" else "日间", AppIcons.Palette, onToggleDayNight, Modifier.weight(1f))
                ReaderTool("设置", AppIcons.Settings, onOpenSettings, Modifier.weight(1f))
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onSeekChapter(state.currentChapterIndex - 1) },
                    enabled = !state.chapterLoading && state.currentChapterIndex > 0,
                ) { AppIcon(AppIcons.ChevronLeft, contentDescription = "上一章") }
                if (lastIndex > 0) {
                    Slider(
                        value = sliderValue.coerceIn(0f, lastIndex.toFloat()),
                        onValueChange = { sliderValue = it },
                        onValueChangeFinished = {
                            val target = sliderValue.roundToInt()
                            if (target != currentIndex) {
                                if (withinChapter) onSeekBlock(target) else onSeekChapter(target)
                            }
                        },
                        enabled = !state.chapterLoading,
                        valueRange = 0f..lastIndex.toFloat(),
                        modifier = Modifier.weight(1f).semantics {
                            contentDescription = if (withinChapter) "本章位置" else "跳转章节"
                        },
                    )
                } else {
                    Text("当前位置", modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                }
                IconButton(
                    onClick = { onSeekChapter(state.currentChapterIndex + 1) },
                    enabled = !state.chapterLoading && state.currentChapterIndex < state.chapters.lastIndex,
                ) { AppIcon(AppIcons.ChevronRight, contentDescription = "下一章") }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val preview = if (withinChapter) state.currentChapterTitle
                    else state.chapters.getOrNull(sliderValue.roundToInt())?.title ?: state.currentChapterTitle
                Column(Modifier.weight(1f)) {
                    Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    Text(
                        "全书 ${state.bookPercent()}% · 本章 ${(state.chapterFraction() * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { withinChapter = !withinChapter }) {
                    Text(if (withinChapter) "跳章节" else "跳段落")
                }
            }
            if (state.undoJumpPoint != null) TextButton(onClick = onUndoJump) { Text("撤回刚才的跳转") }
        }
    }
}

@Composable
private fun ReaderTool(label: String, icon: IconGlyph, onClick: () -> Unit, modifier: Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AppIcon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}

private fun BookReaderUiState.chapterFraction(): Float {
    val last = currentBlocks.lastIndex
    return if (last > 0) currentBlockIndex.coerceIn(0, last).toFloat() / last else 0f
}

private fun BookReaderUiState.bookPercent(): Int {
    if (chapters.isEmpty()) return 0
    return ((currentChapterIndex + chapterFraction()) * 100 / chapters.size).toInt().coerceIn(0, 100)
}
