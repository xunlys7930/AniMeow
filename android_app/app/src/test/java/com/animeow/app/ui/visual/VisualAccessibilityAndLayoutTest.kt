package com.animeow.app.ui.visual

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.animeow.app.data.preferences.CardOffsets
import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.screens.CollectionTitle
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class VisualAccessibilityAndLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun movingBothAnimeTitlesDoesNotMoveOrResizeBookTitleInSameLayout() {
        val base = VisualDraft(AppearanceSettings(), TrackerSettings(cardTitleSizeSp = 14))
        val draft = mutableStateOf(base)
        val layout = base.appearance.homeLayout.storageKey
        val titles = listOf("动画甲", "动画乙", "书籍甲")
        compose.setContent {
            val tracker = draft.value.tracker
            Column(Modifier.padding(12.dp)) {
                titles.forEachIndexed { index, title ->
                    val subject = if (index == 2) "book" else "anime"
                    val scope = CardOffsets.collectionScope(layout, subject)
                    CompositionLocalProvider(
                        LocalPositions provides Positions(scope, tracker.visualOffsets),
                        LocalCardSubject provides subject,
                        LocalFieldStyles provides CardStyles.decode(tracker.visualStyles),
                    ) {
                        Box(Modifier.height(56.dp).padding(top = 8.dp)) {
                            CollectionTitle(tracker, title, Modifier.visual(Part.TITLE), fontWeight = FontWeight.Normal)
                        }
                    }
                }
            }
        }
        fun bounds() = titles.map { compose.onNodeWithText(it).getBoundsInRoot() }
        val before = bounds()
        val moved = base.moveByKey("title", 0, -1, CardOffsets.collectionScope(layout, "anime"), false)
        compose.runOnIdle { draft.value = moved }
        val after = bounds()
        for (index in 0..1) assertEquals(before[index].top - 1.dp, after[index].top)
        assertEquals(before[2], after[2])
        compose.runOnIdle { draft.value = moved.titleTypography("anime", size = 24) }
        val enlarged = bounds()
        for (index in 0..1) {
            val height = enlarged[index].bottom - enlarged[index].top
            assertTrue(height > before[index].bottom - before[index].top)
        }
        assertEquals(before[2], enlarged[2])
    }

    @Test
    fun topBarButtonsHaveMinimumTouchTargetAndZeroDriftAcrossUndoRedo() {
        val context = RuntimeEnvironment.getApplication()
        val editor = VisualController(DraftRecovery(context))
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        editor.begin(base)
        val history = requireNotNull(editor.history)

        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                AniMeowTheme(settings = AppearanceSettings()) {
                    Box(Modifier.width(360.dp)) {
                        VisualTopBar(
                            editor = editor,
                            history = history,
                            onSave = {},
                            onRequestClose = {},
                        )
                    }
                }
            }
        }

        // Verify 48dp touch target on core controls and title is displayed
        compose.onNodeWithText("收藏页").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭实景编辑").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("撤销").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).assertIsNotEnabled()
        compose.onNodeWithContentDescription("重做").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).assertIsNotEnabled()

        val undoBoundsBefore = compose.onNodeWithContentDescription("撤销").getBoundsInRoot()
        val redoBoundsBefore = compose.onNodeWithContentDescription("重做").getBoundsInRoot()

        // Mutate state so undo becomes enabled, then undo so redo becomes enabled
        history.change(base.moveByKey("title", 1, 0, "bento", false))
        compose.waitForIdle()
        val undoBoundsActive = compose.onNodeWithContentDescription("撤销").getBoundsInRoot()
        assertTrue(abs((undoBoundsActive.left - undoBoundsBefore.left).value) <= 2f)

        compose.onNodeWithContentDescription("撤销").performClick()
        compose.waitForIdle()
        val redoBoundsActive = compose.onNodeWithContentDescription("重做").getBoundsInRoot()
        assertTrue(abs((redoBoundsActive.left - redoBoundsBefore.left).value) <= 2f)
    }

    @Test
    fun focusTopBarWorksAt320dpWithLargeFontScaleAndZeroResetDrift() {
        val context = RuntimeEnvironment.getApplication()
        val editor = VisualController(DraftRecovery(context))
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        editor.begin(base)
        editor.select(Part.TITLE)
        val history = requireNotNull(editor.history)

        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                AniMeowTheme(settings = AppearanceSettings(themeMode = ThemeMode.DARK)) {
                    Box(Modifier.width(320.dp)) {
                        VisualFocusTopBar(editor = editor, history = history)
                    }
                }
            }
        }

        compose.onNodeWithText("标题精修").assertIsDisplayed()
        compose.onNodeWithText("完成精修").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("撤销").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("重做").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun buttonOnlyFlowCanSelectTitleNudgeOneDpUndoAndExit() {
        val context = RuntimeEnvironment.getApplication()
        val editor = VisualController(DraftRecovery(context))
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        editor.begin(base)
        val history = requireNotNull(editor.history)
        var closed = false

        compose.setContent {
            AniMeowTheme(settings = AppearanceSettings()) {
                Box(Modifier.width(360.dp)) {
                    VisualTopBar(
                        editor = editor,
                        history = history,
                        onSave = {},
                        onRequestClose = { closed = true },
                    )
                }
            }
        }

        editor.select(Part.TITLE)
        history.change(base.moveByKey("title", 0, -1, "bento", false))
        assertEquals(0 to -1, Positions("bento", history.current.tracker.visualOffsets).get("title"))

        compose.waitForIdle()
        compose.onNodeWithContentDescription("撤销").performClick()
        compose.waitForIdle()
        assertEquals(0 to 0, Positions("bento", history.current.tracker.visualOffsets).get("title"))

        compose.onNodeWithContentDescription("关闭实景编辑").performClick()
        compose.waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun finalPassOverlayAllowsHorizontalAndVerticalScrollWithoutPassThrough() {
        var underlyingClicks = 0
        lateinit var hState: ScrollState
        lateinit var vState: ScrollState

        compose.setContent {
            hState = rememberScrollState()
            vState = rememberScrollState()
            Box(Modifier.width(300.dp).height(220.dp)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable { underlyingClicks++ },
                )
                Column(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Final)
                                }
                            }
                        },
                ) {
                    Row(
                        Modifier
                            .width(300.dp)
                            .horizontalScroll(hState)
                            .testTag("picker-row"),
                    ) {
                        repeat(12) { idx ->
                            Text("项目$idx", Modifier.padding(16.dp))
                        }
                    }
                    Column(
                        Modifier
                            .width(300.dp)
                            .height(140.dp)
                            .verticalScroll(vState)
                            .testTag("panel-col"),
                    ) {
                        repeat(14) { idx ->
                            Text("列表项$idx", Modifier.padding(14.dp))
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag("picker-row").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("panel-col").performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("Horizontal scroll should advance under Final pass overlay", hState.value > 0)
        assertTrue("Vertical scroll should advance under Final pass overlay", vState.value > 0)
        assertEquals(0, underlyingClicks)
    }

    @Test
    fun controllerSelectResetsFocusPanZoomAndUpdatesToken() {
        val context = RuntimeEnvironment.getApplication()
        val editor = VisualController(DraftRecovery(context))
        editor.begin(VisualDraft(AppearanceSettings(), TrackerSettings()))
        editor.page = VisualPage.DETAIL
        editor.focusMode = true
        editor.select(Part.DETAIL_TITLE)
        editor.focusUserZoom = 1.8f
        editor.focusUserPan = Offset(24f, -18f)
        editor.focusNodeToken = "old-token"

        editor.select(Part.DETAIL_PROGRESS_BAR)

        assertEquals(1f, editor.focusUserZoom, 0.001f)
        assertEquals(Offset.Zero, editor.focusUserPan)
        assertEquals(null, editor.focusNodeToken)
    }

    @Test
    fun stageGesturesScrollsNewScrollableAfterLayoutSwitch() {
        val context = RuntimeEnvironment.getApplication()
        val editor = VisualController(DraftRecovery(context))
        editor.begin(VisualDraft(AppearanceSettings(), TrackerSettings()))
        val history = requireNotNull(editor.history)

        lateinit var scrollA: ScrollState
        lateinit var scrollB: ScrollState

        compose.setContent {
            scrollA = rememberScrollState()
            scrollB = rememberScrollState()
            val liveCameraState = rememberUpdatedState(FocusCameraTransform())
            val selectedRectState = rememberUpdatedState(null)
            val feedback = LocalHapticFeedback.current

            Box(Modifier.width(360.dp).height(600.dp)) {
                Column(
                    Modifier
                        .width(360.dp)
                        .height(600.dp)
                        .verticalScroll(scrollA),
                ) {
                    repeat(30) { Text("布局A-$it", Modifier.padding(16.dp)) }
                }
                Column(
                    Modifier
                        .width(360.dp)
                        .height(600.dp)
                        .verticalScroll(scrollB),
                ) {
                    repeat(30) { Text("布局B-$it", Modifier.padding(16.dp)) }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .testTag("visual-stage")
                        .visualStageGestures(
                            editor = editor,
                            history = history,
                            liveCameraState = liveCameraState,
                            selectedScreenRectState = selectedRectState,
                            feedback = feedback,
                        ),
                )
            }
        }

        // 模拟进入实景编辑时绑定了旧布局 scrollA，随后切换展示布局变为 scrollB
        editor.scroll = scrollA
        compose.waitForIdle()
        editor.scroll = scrollB
        compose.waitForIdle()

        compose.onNodeWithTag("visual-stage").performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("Switching layout should scroll new scrollB", scrollB.value > 0)
        assertEquals("Old scrollA should remain untouched", 0, scrollA.value)
    }
}
