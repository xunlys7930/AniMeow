package com.animeow.app.ui.reader

import com.animeow.app.data.reader.NovelSource
import com.animeow.app.data.reader.NoveliaTitle
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoveliaSearchSessionTest {
    @Test
    fun lateResultAndLateErrorCannotReplaceNewSearchOrClearItsBusyState() = runBlocking {
        val state = MutableStateFlow(NoveliaUiState(query = "初稿"))
        val pending = mutableListOf<Continuation<Pair<List<NoveliaTitle>, Boolean>>>()
        val session = NoveliaSearchSession(this, state) { _, _, _ ->
            suspendCoroutine { pending.add(it) }
        }
        session.search()
        yield()
        session.setQuery("新稿")
        session.search()
        yield()
        session.selectSource(NovelSource.MOJIMOON)
        yield()
        pending[0].resume(listOf(NoveliaTitle("1", "旧结果", "")) to true)
        pending[1].resumeWithException(IllegalStateException("已失效"))
        yield()
        val beforeResponse = state.value
        val book = NoveliaTitle("1", "新结果", "", NovelSource.MOJIMOON)
        pending[2].resume(listOf(book) to false)
        yield()

        assertTrue(beforeResponse.searching)
        assertTrue(beforeResponse.results.isEmpty())
        assertNull(beforeResponse.error)
        assertNull(beforeResponse.nextPage)
        assertFalse(state.value.searching)
        assertEquals(NovelSource.MOJIMOON, state.value.source)
        assertEquals("新稿", state.value.submittedQuery)
        assertEquals(listOf(book), state.value.results)
    }

    @Test
    fun paginationDeduplicatesAndEditingTheQueryInvalidatesOldPages() = runBlocking {
        val state = MutableStateFlow(NoveliaUiState(query = "书"))
        val pages = mutableListOf<Pair<String, Int>>()
        val session = NoveliaSearchSession(this, state) { _, query, page ->
            pages.add(query to page)
            (0..page).map { NoveliaTitle("$it", "$query$it", "") } to true
        }
        session.search()
        yield()
        session.setQuery(" 书 ")
        session.search(more = true)
        yield()
        assertEquals(listOf("书0", "书1"), state.value.results.map { it.title })
        session.setQuery("另一本")
        assertNull(state.value.nextPage)
        assertTrue(state.value.results.isEmpty())
        session.search(more = true)
        session.search()
        yield()
        assertEquals(listOf("书" to 0, "书" to 1, "另一本" to 0), pages)
        assertEquals("另一本0", state.value.results.single().title)
    }

    @Test
    fun searchDoesNotReplaceDownloadOrStartAfterExplicitCancellation() = runBlocking {
        val download = NoveliaUiState(query = "原书", workingLabel = "正在下载", activeDownload = Triple("1", "2", "3"))
        val state = MutableStateFlow(download)
        val session = NoveliaSearchSession(this, state) { _, _, _ -> throw AssertionError("不应开始搜索") }
        session.setQuery("别的书")
        session.selectSource(NovelSource.MOJIMOON)
        session.search()
        session.cancel()
        assertEquals(download, state.value)

        state.value = NoveliaUiState(query = "原书")
        session.search()
        session.cancel()
        yield()
        assertEquals(NoveliaUiState(query = "原书"), state.value)
    }
}
