package com.animeow.app.ui.reader

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.animeow.app.data.reader.NoveliaDetail
import com.animeow.app.data.reader.NoveliaFile
import com.animeow.app.data.reader.NoveliaTitle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class NoveliaNavigationUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun volumeListStartsAtTopAndBackRestoresTheSearchResultsPosition() {
        val books = (1..50).map { NoveliaTitle("$it", "作品$it", "") }
        val files = (1..50).map { NoveliaFile("$it", "卷$it", emptyList()) }
        val state = mutableStateOf(NoveliaUiState(query = "作品", submittedQuery = "作品", results = books))
        compose.setContent {
            MaterialTheme {
                NoveliaContent(
                    state = state.value,
                    volumes = emptyList(),
                    readableIds = emptySet(),
                    onBack = { state.value = state.value.copy(detail = null) },
                    onQueryChange = {},
                    onSearch = {},
                    onOpen = { book ->
                        state.value = state.value.copy(detail = NoveliaDetail(book, "作者", emptyList(), files))
                    },
                    onCancel = {},
                    onDownload = { _, _ -> },
                )
            }
        }

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(16)
        compose.onNodeWithText("作品16").assertIsDisplayed().performClick()
        compose.onNodeWithText("作者").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(35)
        compose.onNodeWithText("卷34").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("作品16").assertIsDisplayed()
    }
}
