package com.animeow.app.ui.reader

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animeow.app.data.fonts.AppFontStore
import com.animeow.app.data.reader.BookBookmarkEntity
import com.animeow.app.data.reader.BookReaderRepository
import com.animeow.app.data.reader.LoadedReaderBook
import com.animeow.app.data.reader.ReaderIndent
import com.animeow.app.data.reader.ReaderPageMode
import com.animeow.app.data.reader.ReaderPreferences
import com.animeow.app.data.reader.ReaderSettings
import com.animeow.app.data.reader.ReaderTheme
import com.animeow.app.data.reader.ReaderTypeface
import com.animeow.app.data.reader.ebook.EbookBlock
import com.animeow.app.data.reader.ebook.EbookChapterRef
import com.animeow.app.data.reader.ebook.EbookFormat
import com.animeow.app.util.userSafeMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class ReaderJumpPoint(
    val chapterIndex: Int,
    val blockIndex: Int,
)

data class BookReaderUiState(
    val loading: Boolean = true,
    val chapterLoading: Boolean = false,
    val errorMessage: String? = null,
    val requiresFileRebind: Boolean = false,
    val bookTitle: String = "",
    val format: EbookFormat? = null,
    val detectedCharset: String? = null,
    val chapters: List<EbookChapterRef> = emptyList(),
    val currentChapterIndex: Int = 0,
    val currentBlocks: List<EbookBlock> = emptyList(),
    val neighboringChapters: Map<Int, List<EbookBlock>> = emptyMap(),
    val unavailableChapters: Set<Int> = emptySet(),
    val currentBlockIndex: Int = 0,
    val scrollRequestToken: Int = 0,
    val requestedScrollBlockIndex: Int = 0,
    val bookmarks: List<BookBookmarkEntity> = emptyList(),
    val legadoBookUrl: String? = null,
    val legadoChapterTitle: String? = null,
    val undoJumpPoint: ReaderJumpPoint? = null,
    val toastMessage: String? = null,
    val importingFont: Boolean = false,
) {
    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title ?: "正文"
}

class BookReaderViewModel(
    application: Application,
    val animeId: Long,
    private val volumeId: Long? = null,
) : AndroidViewModel(application) {
    val canReplaceFile: Boolean get() = volumeId == null
    private val repository = BookReaderRepository(application)
    private val preferences = ReaderPreferences(application)

    val settings: StateFlow<ReaderSettings> = preferences.settings

    private val _state = MutableStateFlow(BookReaderUiState())
    val state: StateFlow<BookReaderUiState> = _state.asStateFlow()

    private val _volumePageEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val volumePageEvents: SharedFlow<Int> = _volumePageEvents.asSharedFlow()

    private var loadedBook: LoadedReaderBook? = null
    private var saveJob: Job? = null
    private var bookJob: Job? = null
    private var chapterJob: Job? = null
    private val preloadJobs = mutableMapOf<Int, Job>()
    private val chapterReads = Mutex()

    init {
        viewModelScope.launch {
            repository.observeBookmarks(animeId, volumeId).collect { list ->
                _state.update { it.copy(bookmarks = list) }
            }
        }
        loadBook()
    }

    fun loadBook(charsetOverride: String? = null) {
        bookJob?.cancel()
        chapterJob?.cancel()
        saveJob?.cancel()
        cancelPreloads()
        loadedBook = null
        bookJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    chapterLoading = false,
                    errorMessage = null,
                    requiresFileRebind = false,
                    neighboringChapters = emptyMap(),
                    unavailableChapters = emptySet(),
                    undoJumpPoint = null,
                )
            }
            runCatching {
                val loaded = if (volumeId == null) repository.loadReaderBook(animeId, charsetOverride)
                else repository.loadNoveliaBook(animeId, volumeId)
                val targetChapter = loaded.state.chapterIndex.coerceIn(0, (loaded.catalog.chapters.size - 1).coerceAtLeast(0))
                val blocks = readChapterBlocks(loaded, targetChapter)
                val targetBlock = loaded.state.blockIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
                loadedBook = loaded
                _state.update { prev ->
                    prev.copy(
                        loading = false,
                        errorMessage = null,
                        requiresFileRebind = false,
                        bookTitle = if (volumeId == null) loaded.anime.title else loaded.state.localFileName ?: loaded.anime.title,
                        format = loaded.catalog.format,
                        detectedCharset = loaded.catalog.detectedCharset,
                        chapters = loaded.catalog.chapters,
                        currentChapterIndex = targetChapter,
                        currentBlocks = blocks,
                        currentBlockIndex = targetBlock,
                        requestedScrollBlockIndex = targetBlock,
                        scrollRequestToken = prev.scrollRequestToken + 1,
                        legadoBookUrl = loaded.state.legadoBookUrl,
                        legadoChapterTitle = loaded.state.legadoChapterTitle,
                    )
                }
                preloadNeighbors()
            }.onFailure { error ->
                if (error is CancellationException) throw error
                val msg = error.userSafeMessage("打开电子书失败，请检查文件是否仍在原位置")
                val needsRebind = msg.contains("重新选择") || msg.contains("尚未为") || msg.contains("无法读取所选电子书")
                _state.update {
                    it.copy(
                        loading = false,
                        errorMessage = msg,
                        requiresFileRebind = volumeId == null && needsRebind,
                    )
                }
            }
        }
    }

    fun rebindLocalFile(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, errorMessage = null) }
            runCatching {
                repository.bindLocalEbook(animeId, uri)
            }.onSuccess {
                loadBook()
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        loading = false,
                        errorMessage = error.userSafeMessage("绑定电子书文件失败，请重试"),
                        requiresFileRebind = true,
                    )
                }
            }
        }
    }

    fun openChapter(
        chapterIndex: Int,
        targetBlockIndex: Int = 0,
        recordUndo: Boolean = false,
    ) {
        val loaded = loadedBook ?: return
        val chapters = loaded.catalog.chapters
        if (chapterIndex !in chapters.indices) return
        chapterJob?.cancel()
        val current = _state.value
        val previousPoint = if (recordUndo) {
            ReaderJumpPoint(current.currentChapterIndex, current.currentBlockIndex)
        } else {
            current.undoJumpPoint
        }
        val cached = current.blocksForChapter(chapterIndex)
        if (cached == null) cancelPreloads()
        chapterJob = viewModelScope.launch {
            _state.update { it.copy(chapterLoading = true) }
            val blocks = try {
                cached ?: readChapterBlocks(loaded, chapterIndex)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        chapterLoading = false,
                        toastMessage = error.userSafeMessage("读取章节失败"),
                    )
                }
                preloadNeighbors()
                return@launch
            }
            val safeBlock = targetBlockIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
            _state.update { prev ->
                prev.atChapter(chapterIndex, safeBlock, blocks).copy(
                    chapterLoading = false,
                    requestedScrollBlockIndex = safeBlock,
                    scrollRequestToken = prev.scrollRequestToken + 1,
                    undoJumpPoint = previousPoint,
                )
            }
            preloadNeighbors()
            saveJob?.cancel()
            saveJob = viewModelScope.launch {
                persistPositionImmediate(chapterIndex, safeBlock, blocks.size)
            }
        }
    }

    fun jumpToBlockInCurrentChapter(targetBlockIndex: Int) {
        val blocks = _state.value.currentBlocks
        if (blocks.isEmpty()) return
        val safeTarget = targetBlockIndex.coerceIn(0, blocks.lastIndex)
        val undo = ReaderJumpPoint(_state.value.currentChapterIndex, _state.value.currentBlockIndex)
        _state.update { prev ->
            prev.copy(
                currentBlockIndex = safeTarget,
                requestedScrollBlockIndex = safeTarget,
                scrollRequestToken = prev.scrollRequestToken + 1,
                undoJumpPoint = undo,
            )
        }
        schedulePositionSave(_state.value.currentChapterIndex, safeTarget, blocks.size)
    }

    fun undoJump() {
        val point = _state.value.undoJumpPoint ?: return
        _state.update { it.copy(undoJumpPoint = null) }
        if (point.chapterIndex == _state.value.currentChapterIndex) {
            val safeBlock = point.blockIndex.coerceIn(0, (_state.value.currentBlocks.size - 1).coerceAtLeast(0))
            _state.update { prev ->
                prev.copy(
                    currentBlockIndex = safeBlock,
                    requestedScrollBlockIndex = safeBlock,
                    scrollRequestToken = prev.scrollRequestToken + 1,
                )
            }
            schedulePositionSave(point.chapterIndex, safeBlock, _state.value.currentBlocks.size)
        } else {
            openChapter(point.chapterIndex, point.blockIndex, recordUndo = false)
        }
    }

    fun onViewportPositionChanged(point: ReaderJumpPoint, scrollRequestToken: Int) {
        val current = _state.value
        if (current.loading || current.chapterLoading || current.scrollRequestToken != scrollRequestToken) return
        val blocks = current.blocksForChapter(point.chapterIndex)?.takeIf { it.isNotEmpty() } ?: return
        val safeBlock = point.blockIndex.coerceIn(0, blocks.lastIndex)
        val crossedChapter = point.chapterIndex != current.currentChapterIndex
        if (!crossedChapter && safeBlock == current.currentBlockIndex) return
        _state.update { it.atChapter(point.chapterIndex, safeBlock, blocks) }
        if (crossedChapter) preloadNeighbors()
        schedulePositionSave(point.chapterIndex, safeBlock, blocks.size)
    }

    fun retryAdjacentChapter(index: Int) {
        _state.update { it.copy(unavailableChapters = it.unavailableChapters - index) }
        preloadNeighbors()
    }

    private suspend fun readChapterBlocks(loaded: LoadedReaderBook, index: Int): List<EbookBlock> =
        // EPUB chapters can extract the same cached illustration.
        chapterReads.withLock { repository.loadChapterBlocks(loaded, index) }

    private fun cancelPreloads() {
        val running = preloadJobs.values.toList()
        preloadJobs.clear()
        running.forEach(Job::cancel)
    }

    private fun preloadNeighbors() {
        val loaded = loadedBook ?: return
        val current = _state.value
        val neighbors = readerNeighborIndexes(current.currentChapterIndex, current.chapters.size)
        preloadJobs.keys.filterNot { it in neighbors }.forEach { preloadJobs.remove(it)?.cancel() }
        for (index in neighbors) {
            if (index in current.neighboringChapters || index in current.unavailableChapters || index in preloadJobs) continue
            preloadJobs[index] = viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val blocks = readChapterBlocks(loaded, index)
                    _state.update { it.copy(neighboringChapters = it.neighboringChapters + (index to blocks)) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("BookReader", "Unable to preload chapter", error)
                    _state.update { it.copy(unavailableChapters = it.unavailableChapters + index) }
                } finally {
                    if (preloadJobs[index] === coroutineContext[Job]) preloadJobs.remove(index)
                }
            }
            preloadJobs.getValue(index).start()
        }
    }

    fun flushProgressNow() {
        val current = _state.value
        if (current.loading || current.chapters.isEmpty()) return
        saveJob?.cancel()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            // The Activity can finish before Room completes the final position write.
            withContext(NonCancellable) {
                persistPositionImmediate(current.currentChapterIndex, current.currentBlockIndex, current.currentBlocks.size)
            }
        }
    }

    fun switchTxtCharset(charset: String) {
        loadBook(charsetOverride = charset)
    }

    fun toggleBookmarkAtCurrentPosition() {
        val current = _state.value
        if (current.chapters.isEmpty() || current.currentBlocks.isEmpty()) return
        val existing = current.bookmarks.firstOrNull {
            it.chapterIndex == current.currentChapterIndex && it.blockIndex == current.currentBlockIndex
        }
        viewModelScope.launch {
            if (existing != null) {
                repository.removeBookmark(existing.id, volumeId)
                _state.update { it.copy(toastMessage = "已移除当前位置书签") }
            } else {
                val block = current.currentBlocks.getOrNull(current.currentBlockIndex)
                val snippet = when (block) {
                    is EbookBlock.Paragraph -> block.text
                    is EbookBlock.Illustration -> block.altText ?: "[插图]"
                    null -> current.currentChapterTitle
                }
                repository.addBookmark(
                    animeId = animeId,
                    volumeId = volumeId,
                    chapterIndex = current.currentChapterIndex,
                    chapterTitle = current.currentChapterTitle,
                    blockIndex = current.currentBlockIndex,
                    charOffset = 0,
                    snippet = snippet,
                )
                _state.update { it.copy(toastMessage = "已添加书签") }
            }
        }
    }

    fun removeBookmark(id: Long) {
        viewModelScope.launch { repository.removeBookmark(id, volumeId) }
    }

    fun consumeToast() {
        _state.update { it.copy(toastMessage = null) }
    }

    fun dispatchVolumePage(delta: Int) {
        _volumePageEvents.tryEmit(delta)
    }

    fun setTheme(theme: ReaderTheme) = preferences.update { it.copy(theme = theme) }
    fun toggleDayNight() = preferences.toggleDayNight()
    fun setPageMode(mode: ReaderPageMode) {
        if (settings.value.pageMode == mode) return
        requestCurrentPosition()
        preferences.update { it.copy(pageMode = mode) }
    }
    fun setTypeface(typeface: ReaderTypeface) = preferences.update { it.copy(typeface = typeface) }

    fun selectImportedFont(id: String) =
        preferences.update { it.copy(typeface = ReaderTypeface.CUSTOM, customFontId = id) }

    fun importFont(uri: Uri) {
        if (state.value.importingFont) return
        _state.update { it.copy(importingFont = true) }
        viewModelScope.launch {
            try {
                selectImportedFont(AppFontStore(getApplication()).import(uri).id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(toastMessage = error.userSafeMessage("无法导入字体")) }
            } finally {
                _state.update { it.copy(importingFont = false) }
            }
        }
    }
    fun setFontSize(sizeSp: Int) {
        requestCurrentPosition()
        preferences.update { it.copy(fontSizeSp = sizeSp) }
    }
    fun setLineHeight(multiplier: Float) = preferences.update { it.copy(lineHeightMultiplier = multiplier) }
    fun setParagraphSpacing(dp: Int) = preferences.update { it.copy(paragraphSpacingDp = dp) }
    fun setHorizontalMargin(dp: Int) = preferences.update { it.copy(horizontalMarginDp = dp) }
    fun setIndent(indent: ReaderIndent) = preferences.update { it.copy(indent = indent) }

    internal suspend fun collectIllustrations(onChapter: (String, List<EbookBlock.Illustration>) -> Unit) {
        val loaded = checkNotNull(loadedBook)
        if (loaded.catalog.format != EbookFormat.EPUB) return
        for (chapter in loaded.catalog.chapters) {
            val blocks = readChapterBlocks(loaded, chapter.index)
            onChapter(chapter.title, blocks.filterIsInstance<EbookBlock.Illustration>())
        }
    }

    private fun requestCurrentPosition() {
        _state.update { it.copy(requestedScrollBlockIndex = it.currentBlockIndex, scrollRequestToken = it.scrollRequestToken + 1) }
    }
    fun setVolumeKeyPaging(enabled: Boolean) = preferences.update { it.copy(volumeKeyPaging = enabled) }
    fun setKeepScreenOn(enabled: Boolean) = preferences.update { it.copy(keepScreenOn = enabled) }
    fun setAutoSyncProgress(enabled: Boolean) = preferences.update { it.copy(autoSyncChapterProgress = enabled) }
    fun setAutoCompleteLast(enabled: Boolean) = preferences.update { it.copy(autoCompleteOnLastChapter = enabled) }

    private fun schedulePositionSave(chapterIndex: Int, blockIndex: Int, totalBlocks: Int) {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(450L)
            persistPositionImmediate(chapterIndex, blockIndex, totalBlocks)
        }
    }

    private suspend fun persistPositionImmediate(chapterIndex: Int, blockIndex: Int, totalBlocks: Int) {
        val chapters = _state.value.chapters
        if (chapters.isEmpty()) return
        val cfg = settings.value
        val title = chapters.getOrNull(chapterIndex)?.title ?: "第 ${chapterIndex + 1} 章"
        runCatching {
            repository.saveReadingPosition(
                animeId = animeId,
                chapterIndex = chapterIndex,
                chapterTitle = title,
                totalChapters = chapters.size,
                blockIndex = blockIndex,
                charOffset = 0,
                totalBlocksInChapter = totalBlocks,
                autoSyncMainProgress = cfg.autoSyncChapterProgress,
                autoCompleteLastChapter = cfg.autoCompleteOnLastChapter,
                volumeId = volumeId,
            )
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.w("BookReader", "Unable to save reading position", error)
            _state.update { it.copy(toastMessage = "阅读位置保存失败，请重试") }
        }
    }
}
