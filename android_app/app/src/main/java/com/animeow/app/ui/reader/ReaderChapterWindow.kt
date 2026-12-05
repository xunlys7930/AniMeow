package com.animeow.app.ui.reader

import com.animeow.app.data.reader.ebook.EbookBlock

internal fun readerNeighborIndexes(chapterIndex: Int, chapterCount: Int): List<Int> =
    listOf(chapterIndex + 1, chapterIndex - 1).filter { it in 0 until chapterCount }

internal fun BookReaderUiState.blocksForChapter(index: Int): List<EbookBlock>? =
    if (index == currentChapterIndex) currentBlocks else neighboringChapters[index]

internal fun BookReaderUiState.atChapter(
    index: Int,
    blockIndex: Int,
    blocks: List<EbookBlock>,
): BookReaderUiState {
    if (index == currentChapterIndex) return copy(currentBlockIndex = blockIndex)
    val neighbors = readerNeighborIndexes(index, chapters.size)
    return copy(
        currentChapterIndex = index,
        currentBlockIndex = blockIndex,
        currentBlocks = blocks,
        neighboringChapters = (neighboringChapters + (currentChapterIndex to currentBlocks))
            .filterKeys { it in neighbors },
        unavailableChapters = unavailableChapters.filterTo(mutableSetOf()) { it in neighbors },
    )
}

internal class ReaderChapterWindow(state: BookReaderUiState) {
    val chapters = (state.neighboringChapters + (state.currentChapterIndex to state.currentBlocks)).toSortedMap()
    val precedingChapter = (chapters.firstKey() - 1).takeIf { it >= 0 }
    val followingChapter = (chapters.lastKey() + 1).takeIf { it < state.chapters.size }

    fun itemIndex(point: ReaderJumpPoint): Int {
        val precedingItems = chapters.entries
            .takeWhile { it.key < point.chapterIndex }
            .sumOf { 2 + it.value.size }
        val blockOffset = if (point.blockIndex == 0) 0 else point.blockIndex + 1
        return (if (precedingChapter == null) 0 else 1) + precedingItems + blockOffset
    }
}

internal fun chapterItemKey(chapter: Int, block: Int): String = "$chapter:$block"

internal fun chapterPositionFromKey(key: Any?): ReaderJumpPoint? {
    val value = key as? String ?: return null
    val chapter = value.substringBefore(':', "").toIntOrNull() ?: return null
    val block = value.substringAfter(':', "").substringBefore(':').toIntOrNull() ?: return null
    return ReaderJumpPoint(chapter, block.coerceAtLeast(0))
}
