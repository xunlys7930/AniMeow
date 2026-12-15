package com.animeow.app.ui.reader

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.reader.NoveliaVolume
import com.animeow.app.data.reader.SavedNoveliaVolume
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class NoveliaDownloadsUiTest {
    @get:Rule val compose = createComposeRule()

    private val book = AnimeEntity(id = 7, title = "星空", originalTitle = "星の空", subjectType = "book")
    private val first = NoveliaVolume(
        11, "work", "one.epub", "星空 第1卷 在街角相遇的那一天", "sakura",
        chapterTitle = "Start", progressPermille = 125, lastReadAt = "2026-12-01T00:00:00Z",
    )
    private val second = first.copy(id = 12, translator = "gpt", progressPermille = 375, lastReadAt = "2026-12-02T00:00:00Z")
    private val entries = listOf(
        SavedNoveliaVolume(first, book, 1024),
        SavedNoveliaVolume(second, book, 2048),
        SavedNoveliaVolume(first.copy(id = 13, title = "第二卷", remoteName = "two.epub"), book, null),
        SavedNoveliaVolume(first.copy(id = 14, novelId = "other", lastReadAt = null), book.copy(id = 8, title = "晴天"), 256),
    )

    private fun clickAction(label: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(label))
        compose.onNodeWithContentDescription(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    @Test
    fun foldedResumeAndExpandedActionsUseExactEditionIdsAtLargeFont() {
        val opened = mutableListOf<Pair<Long, Long>>()
        val repairs = mutableListOf<Long>()
        val restore = StateRestorationTester(compose)
        restore.setContent {
            CompositionLocalProvider(LocalMotionLevel provides MotionLevel.NONE, LocalDensity provides Density(2f, 1.3f)) {
                MaterialTheme {
                    NoveliaDownloadList(entries, NoveliaUiState(), {}, { id, volume -> opened.add(id to volume) }, { repairs.add(it.id) }, {}, setOf(11L, 12L, 14L))
                }
            }
        }

        compose.onNodeWithText("续读 · 第1卷 · GPT").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("正文起点 · 37.5%").assertIsDisplayed()
        compose.onNodeWithText(first.title).assertDoesNotExist()
        compose.onNodeWithText("星空").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("星の空").assertIsDisplayed()
        compose.onAllNodesWithText(first.title)[0].assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        clickAction("续读 第1卷 · Sakura")
        clickAction("续读 第1卷 · GPT")
        clickAction("重新下载 第二卷 · Sakura")
        assertEquals(listOf(7L to 12L, 7L to 11L, 7L to 12L), opened)
        assertEquals(listOf(13L), repairs)
    }

    @Test
    fun removeRequiresConfirmationForTheChosenEditionOnly() {
        val removed = mutableListOf<Long>()
        compose.setContent {
            MaterialTheme {
                NoveliaDownloadList(entries.take(2), NoveliaUiState(), {}, { _, _ -> }, {}, { removed.add(it.id) }, setOf(11L, 12L))
            }
        }
        clickAction("移除下载 第1卷 · GPT")
        compose.onNodeWithText("「第1卷 · GPT」", substring = true).assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertTrue(removed.isEmpty())
        clickAction("移除下载 第1卷 · Sakura")
        compose.onNode(hasText("移除下载") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf(11L), removed)
    }
}
