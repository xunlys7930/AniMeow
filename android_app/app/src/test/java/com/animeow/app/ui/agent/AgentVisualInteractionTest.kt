package com.animeow.app.ui.agent

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.llm.AgentVisualStyle
import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.model.WorkPatch
import com.animeow.app.data.agent.model.WorkRef
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class AgentVisualInteractionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun assistantPulseChangesPixelsWithoutRecomposingTheHost() {
        val pulse = mutableFloatStateOf(0f)
        var commits = 0
        lateinit var view: android.view.View
        compose.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            SideEffect { commits++ }
            Box(Modifier.size(30.dp).background(Color.White).agentPulse(Color.Black, pulse))
        }
        fun sample(value: Float): Int {
            compose.runOnIdle { pulse.floatValue = value }
            compose.mainClock.advanceTimeByFrame()
            return compose.runOnIdle {
                val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bitmap))
                android.graphics.Color.red(bitmap.getPixel(30, 30)).also { bitmap.recycle() }
            }
        }
        assertEquals(255, sample(0f))
        val initial = commits
        assertEquals(128.0, sample(0.5f).toDouble(), 1.0)
        assertEquals(0, sample(1f))
        assertEquals(initial, commits)
    }

    @Test
    fun modelRowsSwitchDefaultWithoutOpeningEditorAndExposeConnectionReuse() {
        val default = mutableStateOf("长名称的整理模型")
        var edited: String? = null
        var reused: String? = null
        compose.setContent {
            AniMeowTheme(AppearanceSettings(themeMode = ThemeMode.DARK, motionLevel = MotionLevel.NONE)) {
                CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.4f)) {
                    Column {
                        listOf("长名称的整理模型", "日常对话").forEach { name ->
                            AgentModelRow(
                                name = name,
                                detail = "测试服务商 · sample-model-with-a-long-name",
                                isDefault = default.value == name,
                                enabled = true,
                                onEdit = { edited = name },
                                onSetDefault = { default.value = name },
                                onReuse = { reused = name },
                                onDelete = {},
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("设为默认").assertIsDisplayed().performClick()
        compose.onNodeWithText("当前默认").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("日常对话", default.value)
            assertEquals(null, edited)
        }
        compose.onNodeWithContentDescription("日常对话的更多操作").performClick()
        compose.onNodeWithText("复用连接添加").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("日常对话", reused) }
    }

    @Test
    fun narrowProposalExpandsInBatchesAndKeepsPartialSelection() {
        val proposal = AgentProposalEntity(
            id = "proposal", sessionId = 1L, runId = "run", category = "update_works",
            title = "测试更新", summary = "", status = ProposalStatus.PENDING.wireValue,
            itemsJson = ProposalItem.listToJsonString((0 until 60).map { index ->
                val title = "测试条目 $index"
                ProposalItem(
                    index, title, "进度 1 → 2 集",
                    ProposalAction.UpdateWork(WorkRef(WorkKind.ANIME, index + 1L), title, "", null, WorkPatch(watchedEpisodes = 2)),
                )
            }),
            createdAt = "t", updatedAt = "t",
        )
        var confirmed = emptySet<Int>()
        compose.setContent {
            AniMeowTheme(AppearanceSettings(themeMode = ThemeMode.DARK, motionLevel = MotionLevel.NONE)) {
                CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.4f)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        AgentVisualTheme(AgentVisualStyle.INK_STUDIO) {
                            AgentProposalCard(proposal, false, { _, selected -> confirmed = selected }, {}, {})
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("测试条目 12").assertDoesNotExist()
        compose.onNodeWithText("测试条目 0").performClick()
        compose.onNodeWithText("展开更多（剩余 48 项）").performScrollTo().performClick()
        compose.onNodeWithText("测试条目 12").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("确认写入（59 项）").performScrollTo().performClick()
        compose.runOnIdle { assertEquals((1 until 60).toSet(), confirmed) }
    }

    @Test
    fun roleplayTracksAndMarkdownTableRenderTogether() {
        compose.setContent {
            AniMeowTheme(AppearanceSettings(themeMode = ThemeMode.LIGHT, highContrast = true, motionLevel = MotionLevel.NONE)) {
                AgentVisualTheme(AgentVisualStyle.PAPER) {
                    AgentMarkdownContent(
                        "（我轻轻放下杯子）「我听着呢」『今天慢慢聊』\n\n| 动画 | 进度 |\n| --- | --- |\n| 测试作品 | 3 集 |",
                        roleplayStyle = true,
                        roleplayThreeTrack = true,
                    )
                }
            }
        }
        compose.onNodeWithText("轻轻放下杯子").assertIsDisplayed()
        compose.onNodeWithText("我听着呢").assertIsDisplayed()
        compose.onNodeWithContentDescription("内心").assertIsDisplayed()
        compose.onNodeWithText("今天慢慢聊").assertIsDisplayed()
        compose.onNodeWithText("测试作品").assertIsDisplayed()
    }
}
