package com.animeow.app.ui.anime

import com.animeow.app.data.remote.RemoteAnime
import com.animeow.app.data.remote.RemoteCatalogSource
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EditorPublicMetadataTest {
    private val original = AnimeEditorState(title = "本机", rating = "8.5", review = "感想", memo = "私密",
        selectedTagIds = setOf(1L), watchedEpisodes = "7", totalEpisodes = "12", coverUrl = "file:///local",
        externalSource = "anilist", externalId = "99", externalUrl = "old", studio = "本机制作方")
    private val incoming = RemoteAnime(RemoteCatalogSource.BANGUMI, "11", "候选", summary = "公开内容",
        score = 4.5, coverUrl = "https://example.invalid/cover", episodes = 5, tags = listOf("来源标签"))

    @Test fun fillOnlyLeavesKnownIdentityAndPersonalValuesAlone() {
        assertEquals(original.copy(synopsis = "公开内容"), original.withPublicMetadata(incoming, false))
        val empty = AnimeEditorState().withPublicMetadata(incoming, false)
        assertEquals("", empty.rating)
        assertNotNull(empty.sourceRatingJson)
        assertEquals("5", empty.totalEpisodes)
    }

    @Test fun overwriteSkipsEmptyFieldsAndProtectsUserContentAndProgress() {
        val next = original.withPublicMetadata(incoming, true)
        assertEquals("候选", next.title)
        assertEquals("8.5", next.rating)
        assertEquals("感想", next.review)
        assertEquals("私密", next.memo)
        assertEquals("本机制作方", next.studio)
        assertEquals(setOf(1L), next.selectedTagIds)
        assertEquals("12", next.totalEpisodes)
        assertEquals("7", next.watchedEpisodes)
        assertEquals("11", next.externalId)
        assertNull(next.externalUrl)
        assertEquals(original, original.withPublicMetadata(incoming.copy(subjectType = "book"), true))
        val completed = original.copy(watchedEpisodes = "12", status = "看完")
        assertEquals("12", completed.withPublicMetadata(incoming.copy(episodes = 24), true).totalEpisodes)
    }
}
