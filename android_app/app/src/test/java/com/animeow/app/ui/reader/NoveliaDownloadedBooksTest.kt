package com.animeow.app.ui.reader

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.reader.NoveliaVolume
import com.animeow.app.data.reader.SavedNoveliaVolume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoveliaDownloadedBooksTest {
    private val book = AnimeEntity(id = 4, title = "同名小说", subjectType = "book")
    private val first = NoveliaVolume(11, "work", "one.epub", "第一卷", "sakura", lastReadAt = "2026-12-01T00:00:00Z")

    @Test
    fun sameTitleBooksStaySeparateAndEditionsOfTheSameVolumeStayTogether() {
        val other = book.copy(id = 8)
        val groups = groupDownloadedBooks(listOf(
            SavedNoveliaVolume(first, book, 100),
            SavedNoveliaVolume(first.copy(id = 12, remoteName = "two.epub"), book, 100),
            SavedNoveliaVolume(first.copy(id = 13, translator = "gpt", lastReadAt = "2026-12-02T00:00:00Z"), book, 120),
            SavedNoveliaVolume(first.copy(id = 14, novelId = "mojimoon:work", translator = "remastered"), book, 200),
            SavedNoveliaVolume(first.copy(id = 15, novelId = "other"), other, 100),
            SavedNoveliaVolume(first.copy(id = 16, novelId = "unlinked"), null, 50),
            SavedNoveliaVolume(first.copy(id = 17, novelId = "removed"), null, 80),
        ), (11L..17L).toSet())
        assertEquals(4, groups.size)
        assertEquals(listOf(11L, 13L, 12L, 14L), groups.first().entries.map { it.volume.id })
        assertEquals(13L, groups.first().recent?.id)
        assertEquals(15L, groups[1].recent?.id)
        assertNull(groups[2].recent)
        assertNull(groups[3].recent)
    }

    @Test
    fun resumeSkipsMissingEditionAndProgressIsClampedAndTranslated() {
        val missing = first.copy(id = 12, translator = "gpt", lastReadAt = "2026-12-02T00:00:00Z")
        val group = groupDownloadedBooks(listOf(
            SavedNoveliaVolume(missing, book, null),
            SavedNoveliaVolume(missing.copy(id = 13, translator = "baidu"), book, 26),
            SavedNoveliaVolume(first, book, 100),
        ), setOf(11L, 12L)).single()
        assertEquals(first, group.recent)
        assertEquals("未读", first.copy(lastReadAt = null).readingSummary())
        assertEquals("封面 · 0%", first.copy(chapterTitle = "Cover", progressPermille = -8).readingSummary())
        assertEquals("正文起点 · 17.5%", first.copy(chapterTitle = "Start", progressPermille = 175).readingSummary())
        assertEquals("终章 · 100%", first.copy(chapterTitle = "终章", progressPermille = 2000).readingSummary())
    }
}
