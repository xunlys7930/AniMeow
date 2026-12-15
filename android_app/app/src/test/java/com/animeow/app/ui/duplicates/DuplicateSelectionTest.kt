package com.animeow.app.ui.duplicates

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.animeow.app.data.local.AnimeEntity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w400dp-h1050dp-xhdpi")
class DuplicateSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun manualSelectionUpdatesPreviewAndRequiresFreshConfirmation() {
        val first = AnimeEntity(id = 1, title = "晨光", rating = 85, watchedEpisodes = 2, totalEpisodes = 12)
        val second = first.copy(id = 2, title = "Morning", rating = 73, watchedEpisodes = 5)
        var rows by mutableStateOf(listOf(first, second, first.copy(id = 3, title = "原作", subjectType = "book")))
        val merges = mutableListOf<Long>()
        compose.setContent {
            MaterialTheme {
                DuplicateCleanupContent(rows, emptyList(), null, remember { SnackbarHostState() }, {},
                    { group, id -> assertEquals(listOf(1L, 2L), group.items.map { it.id }); merges.add(id) })
            }
        }
        compose.onNodeWithText("手动选择合并").performClick()
        compose.onNodeWithText("晨光").performClick()
        compose.onNodeWithText("原作").assertDoesNotExist()
        compose.onNodeWithText("Morning").performClick()
        fun keep(title: String) = compose.onNode(hasText(title) and isSelectable())
        keep("晨光").performClick()
        compose.onNodeWithText("将保留《晨光》 #1 · 进度 5/12 · 评分 8.5 / 10", substring = true).assertExists()
        keep("Morning").performClick()
        compose.onNodeWithText("将保留《Morning》 #2 · 进度 5/12 · 评分 7.3 / 10", substring = true).assertExists()
        compose.onNodeWithText("合并").performClick()
        compose.onNodeWithText("保留 #2", substring = true).assertExists()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("合并").performClick()
        compose.runOnIdle { rows = listOf(first, second.copy(rating = 91)) }
        compose.onNodeWithText("合并这 2 条记录？").assertDoesNotExist()
        assertEquals(emptyList<Long>(), merges)
        compose.onNodeWithText("合并").performClick()
        compose.onNode(hasText("评分 9.1 / 10", substring = true) and hasAnyAncestor(isDialog())).assertExists()
        compose.onNode(hasText("合并") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf(2L), merges)
    }
}
