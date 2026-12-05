package com.animeow.app.ui.reader

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.animeow.app.data.reader.ReaderPageMode
import com.animeow.app.data.reader.ReaderSettings
import com.animeow.app.ui.components.AniMeowContinuityEasing
import com.animeow.app.ui.components.motionAnimationSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun VerticalScrollReaderBody(
    state: BookReaderUiState,
    settings: ReaderSettings,
    chromeVisible: Boolean,
    pageEvents: Flow<Int>,
    onPositionChanged: (ReaderJumpPoint, Int) -> Unit,
    onRetryChapter: (Int) -> Unit,
    onToggleChrome: () -> Unit,
    onOpenIllustration: (String, String) -> Unit,
) {
    val window = remember(state.currentChapterIndex, state.currentBlocks, state.neighboringChapters, state.chapters.size) {
        ReaderChapterWindow(state)
    }
    val target = ReaderJumpPoint(state.currentChapterIndex, state.requestedScrollBlockIndex)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = window.itemIndex(target))
    val scope = rememberCoroutineScope()
    val latestChrome by rememberUpdatedState(chromeVisible)
    val latestToggleChrome by rememberUpdatedState(onToggleChrome)
    val latestPositionChanged by rememberUpdatedState(onPositionChanged)
    val latestWindow by rememberUpdatedState(window)
    val chapterLoading by rememberUpdatedState(state.chapterLoading)
    val turnAnimation by rememberUpdatedState(motionAnimationSpec<Float>(240, AniMeowContinuityEasing))

    suspend fun turnScreen(delta: Int) {
        if (chapterLoading) return
        listState.animateScrollBy(listState.layoutInfo.viewportSize.height * 0.87f * delta, turnAnimation)
    }

    LaunchedEffect(state.scrollRequestToken) {
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        val initialIndex = latestWindow.itemIndex(target)
        listState.scrollToItem(initialIndex)
        val settledIndex = latestWindow.itemIndex(target)
        if (settledIndex != initialIndex) listState.scrollToItem(settledIndex)
        snapshotFlow {
            val firstItem = listState.firstVisibleItemIndex
            val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstItem }?.key
            chapterPositionFromKey(key)
        }.filterNotNull().collect { point -> latestPositionChanged(point, state.scrollRequestToken) }
    }

    LaunchedEffect(pageEvents) {
        pageEvents.collect { delta -> turnScreen(delta) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(settings.pageMode) {
                detectTapGestures { offset ->
                    when {
                        latestChrome || settings.pageMode != ReaderPageMode.TAP_SCROLL -> latestToggleChrome()
                        offset.x < size.width * 0.28f -> scope.launch { turnScreen(-1) }
                        offset.x > size.width * 0.72f -> scope.launch { turnScreen(1) }
                        else -> latestToggleChrome()
                    }
                }
            },
        contentPadding = PaddingValues(
            start = settings.horizontalMarginDp.dp,
            end = settings.horizontalMarginDp.dp,
            top = 20.dp,
            bottom = 80.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.dp),
    ) {
        window.precedingChapter?.let { index ->
            item(key = chapterItemKey(window.chapters.firstKey(), -1) + ":preceding") {
                ReaderChapterBoundary(index, state, settings, onRetryChapter, Modifier.padding(vertical = 12.dp))
            }
        }
        window.chapters.forEach { (index, blocks) ->
            val title = state.chapters[index].title
            item(key = chapterItemKey(index, -1)) {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Text(
                        text = title,
                        color = settings.theme.textColor,
                        fontSize = (settings.fontSizeSp + 4).sp,
                        lineHeight = ((settings.fontSizeSp + 4) * 1.35f).sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = LocalReaderFontFamily.current,
                        modifier = Modifier.semantics { heading() },
                    )
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
            }
            itemsIndexed(blocks, key = { blockIndex, _ -> chapterItemKey(index, blockIndex) }) { _, block ->
                ReaderBlockItem(block, settings, title, onOpenIllustration)
            }
            item(key = chapterItemKey(index, blocks.lastIndex) + ":end") {
                if (index == window.chapters.lastKey()) {
                    // A short chapter still has room to reach the reading line and become active.
                    ReaderChapterBoundary(window.followingChapter, state, settings, onRetryChapter, Modifier.fillParentMaxHeight())
                } else {
                    Spacer(Modifier)
                }
            }
        }
    }
}

@Composable
private fun ReaderChapterBoundary(
    chapter: Int?,
    state: BookReaderUiState,
    settings: ReaderSettings,
    onRetryChapter: (Int) -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier.fillMaxWidth(),
        contentAlignment = if (chapter == null) Alignment.Center else Alignment.TopCenter,
    ) {
        when {
            chapter == null -> Text(
                "已读至本书最后一章",
                color = settings.theme.secondaryTextColor,
                modifier = Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            chapter in state.unavailableChapters -> TextButton(onClick = { onRetryChapter(chapter) }) {
                Text("章节读取失败，重试")
            }
            else -> Text(
                "正在准备章节…",
                color = settings.theme.secondaryTextColor,
                modifier = Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
