package com.animeow.app.ui.reader

import com.animeow.app.data.reader.NovelSource
import com.animeow.app.data.reader.NoveliaTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Search can be superseded while typing. Downloads and detail requests belong to the view model. */
internal class NoveliaSearchSession(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<NoveliaUiState>,
    private val fetch: suspend (NovelSource, String, Int) -> Pair<List<NoveliaTitle>, Boolean>,
) {
    private var request: Job? = null

    fun setQuery(value: String) {
        val current = state.value
        if (current.workingLabel != null || current.detail != null) return
        if (value.trim() == current.query.trim()) {
            state.value = current.copy(query = value)
            return
        }
        cancel()
        state.value = NoveliaUiState(source = current.source, query = value)
    }

    fun selectSource(source: NovelSource) {
        val current = state.value
        if (current.workingLabel != null || current.detail != null || source == current.source) return
        cancel()
        state.value = NoveliaUiState(source = source, query = current.query)
        search()
    }

    fun cancel() {
        request?.cancel()
        request = null
        if (state.value.searching) state.value = state.value.copy(searching = false)
    }

    fun search(more: Boolean = false) {
        val current = state.value
        if (current.workingLabel != null || current.detail != null || current.searching) return
        val query = current.query.trim()
        if (query.isBlank() || (more && query != current.submittedQuery)) return
        val page = if (more) current.nextPage ?: return else 0
        state.value = current.copy(searching = true, error = null, failedDownload = null)
        request = scope.launch {
            try {
                val (results, hasMore) = fetch(current.source, query, page)
                // A blocking client may complete after cancellation, even after a new search starts.
                if (!isActive) return@launch
                val previous = if (more) current.results else emptyList()
                state.value = state.value.copy(
                    submittedQuery = query,
                    results = (previous + results).distinctBy(NoveliaTitle::id),
                    nextPage = (page + 1).takeIf { hasMore },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (isActive) state.value = state.value.copy(
                    error = noveliaFailureMessage(error, "搜索失败，请稍后重试。", current.source),
                )
            } finally {
                if (isActive) state.value = state.value.copy(searching = false)
            }
        }
    }
}
