package com.animeow.app.ui.manual

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.animeow.app.data.preferences.ManualDisplayMode
import com.animeow.app.data.preferences.UserManualPreferences
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w320dp-h580dp-xhdpi")
class DailyManualDialogTest {
    @get:Rule val compose = createComposeRule()
    private val tip = ManualEntry("找到阅读进度", "可在阅读界面继续上次阅读。", "我的 > 全部工具 > 最近阅读")

    private fun click(text: String) {
        compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    @Test
    fun largeTextKeepsLocationAndActionsReachableWithReducedAndDisabledMotion() {
        val level = mutableStateOf(MotionLevel.REDUCED)
        var opened = 0
        val modes = mutableListOf<ManualDisplayMode>()
        var dismissed = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.7f), LocalMotionLevel provides level.value) {
                    DailyManualDialog(
                        tip.copy(description = tip.description.repeat(14)),
                        onMode = { modes += it },
                        onOpenManual = { opened++ },
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        compose.onNodeWithText(tip.location).performScrollTo().assertIsDisplayed()
        click("查看手册")
        compose.runOnIdle { level.value = MotionLevel.NONE }
        compose.onNodeWithText("永不显示").performScrollTo().assertIsDisplayed()
        click("今日不显示")
        compose.waitForIdle()
        assertEquals(listOf(ManualDisplayMode.SKIP_TODAY), modes)
        assertEquals(1, opened)
        assertEquals(1, dismissed)
    }

    @Test
    fun failedOptOutStaysOpenAndOnlySuccessfulRetryDismisses() {
        val pending = CompletableDeferred<Unit>()
        val modes = mutableListOf<ManualDisplayMode>()
        var dismissed = 0
        compose.setContent {
            MaterialTheme {
                DailyManualDialog(
                    tip,
                    onMode = {
                        modes += it
                        if (modes.size == 1) throw IOException("test failure")
                        pending.await()
                    },
                    onOpenManual = {},
                    onDismiss = { dismissed++ },
                )
            }
        }
        click("永不显示")
        compose.onNodeWithText("没能保存选择，请重试。").performScrollTo().assertIsDisplayed()
        assertEquals(0, dismissed)
        click("永不显示")
        compose.onNodeWithText("永不显示").assertIsNotEnabled()
        compose.onNodeWithText("查看手册").assertIsNotEnabled()
        assertEquals(0, dismissed)
        compose.runOnIdle { pending.complete(Unit) }
        compose.waitForIdle()
        assertEquals(1, dismissed)
        assertEquals(listOf(ManualDisplayMode.NEVER, ManualDisplayMode.NEVER), modes)
    }

    @Test
    fun settingsReopenOnThePersistedChoiceAndAllowReenabling() {
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                return transform(data.value).also { data.value = it }
            }
        }
        val preferences = UserManualPreferences(store)
        val visible = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (visible.value) ManualTipSettings(preferences) { visible.value = false }
            }
        }
        compose.onNodeWithText("每日显示").assertIsSelected()
        click("永不显示")
        click("完成")
        compose.onNodeWithText("每日提示").assertDoesNotExist()
        assertEquals(ManualDisplayMode.NEVER, runBlocking { preferences.snapshot().displayMode })
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithText("永不显示").assertIsSelected()
        click("每日显示")
        click("完成")
        compose.waitForIdle()
        assertEquals(ManualDisplayMode.DAILY, runBlocking { preferences.snapshot().displayMode })
    }

    @Test
    fun visualEditingSelectionAndTypingKeepBothPromptsOutOfTheWay() {
        val editor = com.animeow.app.ui.visual.VisualController(
            com.animeow.app.ui.visual.DraftRecovery(org.robolectric.RuntimeEnvironment.getApplication()))
        fun allowed() = editor.allowsHomePrompts(selecting = false, typing = false)
        assertTrue(allowed())
        assertTrue(!editor.allowsHomePrompts(selecting = true, typing = false))
        assertTrue(!editor.allowsHomePrompts(selecting = false, typing = true))
        editor.requested = true
        assertTrue(!allowed())
        editor.begin(com.animeow.app.ui.visual.VisualDraft(
            com.animeow.app.ui.theme.AppearanceSettings(), com.animeow.app.data.preferences.TrackerSettings()))
        editor.requested = false
        editor.preview = true
        assertTrue(!allowed())
        editor.history = null
        assertTrue(allowed())
    }

    @Test
    fun eachRotatingTipOpensItsExactCurrentArticle() {
        val sections = manualSections()
        val tips = dailyTips()
        assertTrue(tips.isNotEmpty())
        tips.forEach { tip ->
            val first = filterManualSections(sections, tip.title, null).first().entries.first()
            assertEquals(tip, first)
        }
    }
}
