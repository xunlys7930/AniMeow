package com.animeow.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.animeow.app.ui.games.GameTagManager
import com.animeow.app.ui.games.GameTagPicker
import com.animeow.app.ui.tags.TagIndexItem
import com.animeow.app.ui.tags.TagMergeTargetDialog
import com.animeow.app.ui.tracker.AdvancedLibraryFilters
import com.animeow.app.ui.tracker.LibrarySort
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.animeow.app.data.BatchTagDraft
import com.animeow.app.data.local.TagEntity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchTagsInteractionTest {
    @get:Rule val compose = createComposeRule()

    private val largeTags = (1L..1500L).map { TagEntity(id = it, name = "合成标签${it.toString().padStart(4, '0')}") }

    @Test fun mergeDialogFindsAndSelectsTheLastTagAtLargeFontSize() {
        var retained = 0L
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme {
                    TagMergeTargetDialog(largeTags.map { TagIndexItem(it, 0) }, { retained = it }, {})
                }
            }
        }
        compose.onNodeWithText("#合成标签1500").assertDoesNotExist()
        compose.onNodeWithText("搜索已选标签").performTextInput("1500")
        compose.onNodeWithText("#合成标签1500").assertIsDisplayed().performClick()
        assertEquals(1500L, retained)
    }

    @Test fun gameTagPickerCanSearchAndSubmitTheLastTag() {
        var saved = ""
        compose.setContent { MaterialTheme {
            Box(Modifier.fillMaxSize()) {
                GameTagPicker(largeTags.map { it.name }, batch = true, embedded = true,
                    onSave = { value, _ -> saved = value }, onDismiss = {})
            }
        } }
        compose.onNodeWithText("合成标签1500").assertDoesNotExist()
        compose.onNodeWithText("搜索或新建标签").performTextInput("1500")
        compose.onNodeWithText("合成标签1500").assertIsDisplayed().performClick()
        compose.onNodeWithText("确认").assertIsDisplayed().performClick()
        assertEquals("合成标签1500", saved)
    }

    @Test fun gameTagManagerCanFindAndRenameTheLastTag() {
        var renamed: Pair<String, String?>? = null
        compose.setContent { MaterialTheme {
            GameTagManager(largeTags.map { it.name }, false, { old, new -> renamed = old to new }, {})
        } }
        compose.onNodeWithText("合成标签1500").assertDoesNotExist()
        compose.onNodeWithText("搜索标签").performTextInput("1500")
        compose.onNodeWithText("合成标签1500").assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("改名后的标签")
        compose.onNodeWithText("保存").performClick()
        assertEquals("合成标签1500" to "改名后的标签", renamed)
    }

    @Test fun advancedFilterCanSelectAYearAndATagBeyondTheOldLimits() {
        var chosenYear = ""
        var chosenTag = 0L
        compose.setContent { MaterialTheme {
            com.animeow.app.ui.screens.AdvancedFilterSheet(
                filters = AdvancedLibraryFilters(), years = (2025 downTo 2005).map(Int::toString),
                tags = largeTags, onSubjectTypeSelected = {}, onTagToggled = { chosenTag = it },
                onTagMatchAllChanged = {}, onYearToggled = { chosenYear = it }, onYearsCleared = {},
                onClear = {}, showSubjectType = true, currentSort = LibrarySort.entries.first(), ascending = false,
                onSortSelected = {}, onToggleDirection = {}, onDisplayRequested = {}, onManageRequested = {},
                onGlobalSearchRequested = {}, onDismissRequest = {},
            )
        } }
        val panel = compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        panel.performScrollToNode(hasText("2025"))
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("2025")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
            .performScrollToIndex(21)
        compose.onNodeWithText("2005").assertIsDisplayed().performClick()
        panel.performScrollToNode(hasText("搜索标签"))
        compose.onNodeWithText("搜索标签").performTextInput("1500")
        panel.performScrollToNode(hasText("合成标签1500"))
        compose.onNodeWithText("合成标签1500").assertIsDisplayed().performClick()
        assertEquals("2005", chosenYear)
        assertEquals(1500L, chosenTag)
    }

    @Test fun tagConfirmationIncludesHiddenWorksBeforeWriting() {
        var calls = 0
        compose.setContent { MaterialTheme {
            BatchTagSheet(listOf(TagEntity(id = 1, name = "已选标签")), 10, false, null, hiddenCount = 3,
                onApply = { _, _, _ -> calls++ }, onDismissRequest = {})
        } }
        compose.onNodeWithText("共 10 部（可见 7 部，隐藏 3 部也会处理）", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("batch-tag-1").performClick()
        assertEquals(0, calls)
        compose.onNodeWithTag("batch-tag-apply").performClick()
        assertEquals(1, calls)
    }

    @Test fun selectionIsExplicitAndFailedApplyPreservesAllChoicesForRetry() {
        var attempts = 0
        var applied = emptySet<Long>()
        var removing = false
        var error by mutableStateOf<String?>(null)
        compose.setContent { MaterialTheme {
            BatchTagSheet(listOf(TagEntity(id = 1, name = "标签一"), TagEntity(id = 2, name = "标签二")), 3, false, error,
                onApply = { ids, remove, _ -> attempts++; applied = ids; removing = remove; error = "模拟失败，请重试" }, onDismissRequest = {})
        } }
        compose.onNodeWithTag("batch-tag-apply").assertIsNotEnabled()
        compose.onNodeWithTag("batch-tag-1").performClick()
        compose.onNodeWithTag("batch-tag-2").performClick()
        assertEquals(0, attempts)
        compose.onNodeWithTag("batch-tag-apply").performClick()
        compose.onNodeWithText("模拟失败，请重试").assertExists()
        compose.onNodeWithTag("batch-tag-1").assertIsOn()
        compose.onNodeWithTag("batch-tag-2").assertIsOn()
        compose.onNodeWithText("移除", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("batch-tag-apply").performClick()
        assertEquals(2, attempts)
        assertEquals(setOf(1L, 2L), applied)
        assertTrue(removing)
    }

    @Test fun creatingTagOnlyAddsADraftAndCancelNeverAppliesIt() {
        var calls = 0
        var drafts = emptyList<BatchTagDraft>()
        compose.setContent { MaterialTheme {
            BatchTagSheet(emptyList(), 2, false, null,
                onApply = { _, _, values -> calls++; drafts = values }, onDismissRequest = {})
        } }
        compose.onNodeWithText("新建标签并选中").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("标签名称").performTextInput("待创建标签")
        compose.onNodeWithText("加入本次选择").performClick()
        assertEquals(0, calls)
        compose.onNodeWithText("待创建标签（新建）").assertExists()
        compose.onNodeWithText("取消新建").performClick()
        compose.onNodeWithTag("batch-tag-apply").assertIsNotEnabled()
        assertTrue(drafts.isEmpty())
    }

    @Test fun longListWithLargeTextKeepsApplyVisibleAndReturnsToNewTagForm() {
        var applied = emptySet<Long>()
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 1.4f)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    BatchTagSheet((1L..40L).map { TagEntity(id = it, name = "用于检查长标题和大字体的标签$it") }, 3, false, null,
                        onApply = { ids, _, _ -> applied = ids }, onDismissRequest = {})
                }
            }
        }
        compose.onNodeWithTag("batch-tag-list").performScrollToNode(hasTestTag("batch-tag-40"))
        compose.onNodeWithTag("batch-tag-40").performClick()
        compose.onNodeWithTag("batch-tag-apply").assertIsDisplayed().performClick()
        assertEquals(setOf(40L), applied)
        compose.onNodeWithText("新建标签并选中").performClick()
        compose.onNodeWithText("标签名称").assertIsDisplayed().performTextInput("尚未确认的新标签")
        compose.onNodeWithTag("batch-tag-apply").assertIsNotEnabled()
        compose.onNodeWithText("取消新建").performScrollTo().performClick()
        compose.onNodeWithTag("batch-tag-apply").assertIsEnabled()
    }
}
