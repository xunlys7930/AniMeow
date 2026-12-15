package com.animeow.app.ui.anime

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.EpisodeDetailEntity
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class EpisodeContinuityTest {
    @get:Rule val compose = createComposeRule()
    private val work = AnimeEntity(id = 8, title = "旅人", totalEpisodes = 100, watchedEpisodes = 7, spEpisodes = 2)
    private val sample = EpisodeDetailEntity(8, 62, title = "晚风", synopsis = "沿着海岸走到远处的山坡。".repeat(110), review = "结尾评价")

    private fun SemanticsNodeInteraction.activate() = performSemanticsAction(SemanticsActions.OnClick) { it() }
    private fun click(label: String) = compose.onNodeWithText(label).activate()

    @Test
    fun editingReturnsToTheSameReadingLineAndListRowAfterRestoration() {
        val rows = mutableStateOf(listOf(sample))
        val writes = mutableListOf<Int>()
        val restore = StateRestorationTester(compose)
        restore.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.NONE) {
                    EpisodeInfoContent(onBack = {}, settings = AppearanceSettings(), anime = work, episodes = rows.value) {
                            number, title, _, synopsis, review, _ ->
                        writes.add(number)
                        rows.value = listOf(sample.copy(title = title, synopsis = synopsis, review = review))
                        true
                    }
                }
            }
        }
        compose.onNodeWithTag("episode-info-list").performScrollToIndex(60)
        val row = compose.onNodeWithTag("episode-row-62")
        val before = row.assertIsDisplayed().getUnclippedBoundsInRoot().top
        row.activate()
        val review = compose.onNodeWithText("结尾评价")
        val end = review.performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot().top
        click("编辑")
        compose.onNodeWithTag("episode-title-input").performTextReplacement("夜风")
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("episode-title-input").assertTextContains("夜风")
        compose.onNodeWithTag("episode-editor-save").performScrollTo().activate()
        assertEquals(end, review.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        compose.onNodeWithContentDescription("返回分集列表").activate()
        assertEquals(before, row.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("夜风").assertIsDisplayed()
        assertEquals(listOf(62), writes)
    }

    @Test
    fun duplicateSpecialTitlesKeepTheStoredNumberAcrossRecordsAndBackToSparseList() {
        val rows = listOf(
            EpisodeDetailEntity(8, 1, title = "SPY"),
            EpisodeDetailEntity(8, 29, title = "SP 1"),
            EpisodeDetailEntity(8, 300, title = "SP 1"),
        )
        val number = mutableStateOf<Int?>(null)
        var selectedWork: Long? = null
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.REDUCED) {
                    val holder = rememberSaveableStateHolder()
                    if (number.value == null) {
                        holder.SaveableStateProvider("episodes") {
                            EpisodeInfoContent(
                                onBack = {}, settings = AppearanceSettings(), anime = work, episodes = rows,
                                onRecords = { id, episode -> selectedWork = id; number.value = episode },
                            ) { _, _, _, _, _, _ -> error("Browsing must not write data") }
                        }
                    } else {
                        TextButton(onClick = { number.value = null }) { Text("返回原集") }
                    }
                }
            }
        }
        click("定位")
        compose.onNodeWithTag("episode-locator-input").performTextReplacement("sp")
        compose.onNodeWithTag("episode-result-1").assertDoesNotExist()
        compose.onNodeWithText("第 29 集 · SP 1").assertExists()
        click("第 300 集 · SP 1")
        compose.onNodeWithText("本季总集数之外的资料").assertIsDisplayed()
        compose.onNodeWithText("按日期补录").assertDoesNotExist()
        click("本集观看记录")
        compose.waitForIdle()
        assertEquals(8L, selectedWork)
        assertEquals(300, number.value)
        click("返回原集")
        compose.onNodeWithText("第 300 集").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回分集列表").activate()
        compose.onNodeWithTag("episode-row-300").assertIsDisplayed()
    }

    @Test
    fun directBookLinkWaitsForDetailsAndKeepsInputOnSaveFailure() {
        val rows = mutableStateOf<List<EpisodeDetailEntity>?>(null)
        var backCount = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.NONE) {
                    EpisodeInfoContent(
                        onBack = { backCount++ },
                        settings = AppearanceSettings(),
                        anime = work.copy(subjectType = "book", watchedEpisodes = 70),
                        episodes = rows.value,
                        initialEpisode = sample.episode,
                    ) { _, _, _, _, _, _ -> throw IOException("本地写入失败") }
                }
            }
        }
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.runOnIdle { rows.value = listOf(sample) }
        compose.onNodeWithText("已读").assertIsDisplayed()
        compose.onNodeWithText("按日期补录").assertDoesNotExist()
        click("编辑")
        compose.onNodeWithTag("episode-title-input").assertTextContains("晚风").performTextReplacement("新标题")
        compose.onNodeWithTag("episode-editor-save").performScrollTo().activate()
        compose.onNodeWithText("本地写入失败").assertExists()
        compose.onNodeWithTag("episode-title-input").assertTextContains("新标题")
        compose.onNodeWithContentDescription("返回").activate()
        click("放弃修改")
        compose.onNodeWithText("晚风").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").activate()
        assertEquals(1, backCount)
    }

    @Test
    fun specialAliasesOnlySelectExistingRowsAndNumericJumpUsesSeasonNumbers() {
        val rows = listOf(
            EpisodeDetailEntity(8, 1, title = "SPY"),
            EpisodeDetailEntity(8, 2, title = "特别篇"),
            EpisodeDetailEntity(8, 4, title = "特別篇"),
            EpisodeDetailEntity(8, 8, title = "SP01"),
            EpisodeDetailEntity(8, 99, title = "Extra Special 1"),
        ).associateBy(EpisodeDetailEntity::episode)
        val numbers = listOf(1, 2, 3, 4, 8, 99)
        assertEquals(listOf(2, 4, 8, 99), locateEpisodes(numbers, rows, " SP "))
        assertEquals(listOf(2, 4, 8, 99), locateEpisodes(numbers, rows, "特别篇"))
        assertEquals(listOf(3), locateEpisodes(numbers, rows, "003"))
        assertTrue(locateEpisodes(numbers, rows, "5").isEmpty())
        assertEquals(listOf(99), locateEpisodes(numbers, rows, "extra"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fullSynopsisScrollRestoresWithoutMovingOtherDetailModulesAndShortTextHasNoAction() {
        val text = mutableStateOf("轻舟驶过树林。".repeat(180))
        val restore = StateRestorationTester(compose)
        restore.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f)) {
                    Column {
                        SynopsisCard(8, text.value)
                        Text("下一模块")
                    }
                }
            }
        }
        val next = compose.onNodeWithText("下一模块")
        val before = next.assertIsDisplayed().getUnclippedBoundsInRoot().top
        click("查看完整简介")
        val reader = compose.onNodeWithTag("synopsis-reader")
        reader.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 650f) }
        fun offset() = reader.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val position = offset()
        assertTrue(position > 0f)
        restore.emulateSavedInstanceStateRestore()
        assertEquals(position, offset(), 1f)
        click("关闭")
        assertEquals(before, next.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        compose.runOnIdle { text.value = "一行短简介。" }
        compose.onNodeWithText("查看完整简介").assertDoesNotExist()
    }
}
