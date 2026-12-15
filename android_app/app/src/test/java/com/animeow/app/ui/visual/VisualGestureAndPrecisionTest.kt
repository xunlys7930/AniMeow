package com.animeow.app.ui.visual

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class VisualGestureAndPrecisionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun screenDeltaToOffsetUnitsRespectsCameraScaleWithinOneDpWhenSnapOff() {
        val density = 3.0f
        // 1.5x zoom, 10 dp right (45 px), -5 dp up (-22.5 px)
        val (x15, y15) = screenDeltaToOffsetUnits(
            totalDeltaPx = Offset(45f, -22.5f),
            cameraScale = 1.5f,
            density = density,
            snap = false,
            baseX = 0,
            baseY = 0,
            guideDx = null,
            guideDy = null,
        )
        assertEquals(10, x15)
        assertEquals(-5, y15)

        // 2.0x zoom, 12 dp right (72 px), 4 dp down (24 px)
        val (x20, y20) = screenDeltaToOffsetUnits(
            totalDeltaPx = Offset(72f, 24f),
            cameraScale = 2.0f,
            density = density,
            snap = false,
            baseX = 2,
            baseY = -1,
            guideDx = null,
            guideDy = null,
        )
        assertEquals(14, x20)
        assertEquals(3, y20)

        // With snap enabled, snaps to 4dp grid
        val (snappedX, snappedY) = screenDeltaToOffsetUnits(
            totalDeltaPx = Offset(9f, -6f),
            cameraScale = 1.0f,
            density = density,
            snap = true,
            baseX = 0,
            baseY = 0,
            guideDx = null,
            guideDy = null,
        )
        assertEquals(4, snappedX)
        assertEquals(0, snappedY)
    }

    @Test
    fun expandedTouchBoxAndResizeHandleCoverSmallElementsReliably() {
        val smallTitle = Rect(100f, 200f, 140f, 220f) // 40x20 px
        val expanded = smallTitle.expandToMinTouchSize(144f) // 48dp * 3 = 144px
        assertTrue(expanded.width >= 144f)
        assertTrue(expanded.height >= 144f)
        assertTrue(expanded.contains(Offset(100f, 200f)))

        val handle = computeResizeHandleRect(Rect(50f, 50f, 250f, 250f), density = 3f)
        assertNotNull(handle)
        assertTrue(handle!!.width >= 144f)
        assertTrue(handle.contains(Offset(250f, 250f)))
    }

    @Test
    fun nudgeInputValidationRejectsEmptyInvalidAndOutOfRangeValues() {
        assertTrue(validateNudgeInput("") is NudgeInputValidation.Invalid)
        assertTrue(validateNudgeInput("   ") is NudgeInputValidation.Invalid)
        assertTrue(validateNudgeInput("abc") is NudgeInputValidation.Invalid)
        assertTrue(validateNudgeInput("12.5") is NudgeInputValidation.Invalid)
        assertTrue(validateNudgeInput("97") is NudgeInputValidation.Invalid)
        assertTrue(validateNudgeInput("-97") is NudgeInputValidation.Invalid)

        val neg = validateNudgeInput("-12")
        assertTrue(neg is NudgeInputValidation.Valid)
        assertEquals(-12, (neg as NudgeInputValidation.Valid).value)

        val zero = validateNudgeInput("0")
        assertTrue(zero is NudgeInputValidation.Valid)
        assertEquals(0, (zero as NudgeInputValidation.Valid).value)
    }

    @Test
    fun nudgeButtonsMoveOneDpRegardlessOfSnapAndSupportUndoRedo() = verifyNudges(true)

    @Test
    fun nudgeButtonsMoveOneDpWithoutSnapAndSupportUndoRedo() = verifyNudges(false)

    private fun verifyNudges(snap: Boolean) {
        val context = RuntimeEnvironment.getApplication()
        val editor = VisualController(DraftRecovery(context))
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        editor.begin(base)
        editor.snap = snap
        val history = requireNotNull(editor.history)

        compose.setContent {
            AniMeowTheme(settings = AppearanceSettings()) {
                VisualNudgeControl(
                    styleKey = "title",
                    editor = editor,
                    history = history,
                )
            }
        }

        // Right 3 times, up 2 times -> (3, -2)
        repeat(3) { compose.onNodeWithContentDescription("右移 1 dp，长按连续移动").performClick() }
        repeat(2) { compose.onNodeWithContentDescription("上移 1 dp，长按连续移动").performClick() }
        compose.waitForIdle()

        assertEquals(3 to -2, Positions("bento", history.current.tracker.visualOffsets).get("title"))

        // Undo 1 step -> (3, -1), Redo -> (3, -2)
        history.undo()
        assertEquals(3 to -1, Positions("bento", history.current.tracker.visualOffsets).get("title"))
        history.redo()
        assertEquals(3 to -2, Positions("bento", history.current.tracker.visualOffsets).get("title"))

        // Switch step to 4 dp and tap Left once -> (-1, -2)
        compose.onNodeWithText("4 dp").performClick()
        compose.onNodeWithContentDescription("左移 4 dp，长按连续移动").performClick()
        compose.waitForIdle()
        assertEquals(-1 to -2, Positions("bento", history.current.tracker.visualOffsets).get("title"))
    }
}
