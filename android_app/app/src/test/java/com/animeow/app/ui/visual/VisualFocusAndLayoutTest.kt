package com.animeow.app.ui.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.animeow.app.data.preferences.FieldStyle
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CoverAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [36])
class VisualFocusAndLayoutTest {

    @Test
    fun computeFocusCameraScalesPortraitCoverToFillStage() {
        val viewport = IntSize(1080, 2400)
        val coverRect = Rect(60f, 300f, 360f, 750f) // 300x450 竖图封面
        val camera = computeFocusCamera(
            viewportSize = viewport,
            topInsetPx = 180f,
            bottomInsetPx = 420f,
            horizontalPadPx = 36f,
            targetCanvasRect = coverRect,
            fillFractionW = 0.92f,
            fillFractionH = 0.90f,
        )

        // 可用舞台宽 1008 -> 92% = 927.36；高 1800 -> 90% = 1620
        // 300 -> 927.36 (3.0912x) vs 450 -> 1620 (3.6x)，取较小值 3.0912
        assertEquals(3.0912f, camera.scale, 0.01f)
        val screenRect = requireNotNull(camera.targetScreenRect)
        // 屏幕居中在舞台中心 (540, 1080)
        assertEquals(540f, screenRect.center.x, 0.5f)
        assertEquals(1080f, screenRect.center.y, 0.5f)
        assertEquals(927.36f, screenRect.width, 1f)
    }

    @Test
    fun computeFocusCameraAppliesUserZoomPanAndHandlesZeroBounds() {
        val zero = computeFocusCamera(
            viewportSize = IntSize.Zero,
            topInsetPx = 100f,
            bottomInsetPx = 200f,
            horizontalPadPx = 20f,
            targetCanvasRect = Rect(0f, 0f, 100f, 100f),
        )
        assertEquals(1f, zero.scale, 0.001f)
        assertNull(zero.targetScreenRect)

        val viewport = IntSize(1000, 2000)
        val wideCard = Rect(100f, 400f, 900f, 700f) // 800x300
        val zoomed = computeFocusCamera(
            viewportSize = viewport,
            topInsetPx = 100f,
            bottomInsetPx = 300f,
            horizontalPadPx = 50f,
            targetCanvasRect = wideCard,
            fillFractionW = 0.90f,
            fillFractionH = 0.86f,
            userZoom = 1.5f,
            userPan = Offset(25f, -40f),
        )
        // fitScale = min(900*0.9/800=1.0125, 1600*0.86/300=4.58) = 1.0125
        // scale = 1.0125 * 1.5 = 1.51875
        assertEquals(1.51875f, zoomed.scale, 0.01f)
        val screenRect = requireNotNull(zoomed.targetScreenRect)
        assertEquals(525f, screenRect.center.x, 0.5f)
        assertEquals(860f, screenRect.center.y, 0.5f)
    }

    @Test
    fun screenToCanvasAndCanvasToScreenAreInverse() {
        val camera = computeFocusCamera(
            viewportSize = IntSize(1080, 2200),
            topInsetPx = 160f,
            bottomInsetPx = 380f,
            horizontalPadPx = 24f,
            targetCanvasRect = Rect(120f, 260f, 420f, 660f),
            userZoom = 1.2f,
            userPan = Offset(-18f, 32f),
        )
        val original = Offset(275f, 490f)
        val screenPoint = Offset(
            original.x * camera.scale + camera.translationX,
            original.y * camera.scale + camera.translationY,
        )
        val roundTrip = camera.screenToCanvas(screenPoint)
        assertEquals(original.x, roundTrip.x, 0.01f)
        assertEquals(original.y, roundTrip.y, 0.01f)

        val rect = Rect(120f, 260f, 420f, 660f)
        val projected = camera.canvasToScreen(rect)
        assertEquals(rect.width * camera.scale, projected.width, 0.1f)
        assertEquals(rect.height * camera.scale, projected.height, 0.1f)
    }

    @Test
    fun focusAttributesMatchPageCapabilities() {
        val trackerCover = focusAttributesFor(VisualPage.TRACKER, Part.COVER)
        assertTrue(FocusAttr.COVER_RATIO in trackerCover)
        assertTrue(FocusAttr.COVER_CORNER in trackerCover)
        assertTrue(FocusAttr.COVER_OPACITY in trackerCover)
        assertTrue(FocusAttr.COVER_SATURATION in trackerCover)
        assertTrue(FocusAttr.FINE_SCALE in trackerCover)
        assertTrue(FocusAttr.FINE_COLOR in trackerCover)

        val shelfCover = focusAttributesFor(VisualPage.SERIES_SHELF, Part.COVER)
        assertFalse(FocusAttr.COVER_RATIO in shelfCover)
        assertTrue(FocusAttr.COVER_CORNER in shelfCover)
        assertFalse(FocusAttr.COVER_OPACITY in shelfCover)
        assertTrue(FocusAttr.FINE_SCALE in shelfCover)

        val gameTitle = focusAttributesFor(VisualPage.GAME, Part.TITLE)
        assertFalse(FocusAttr.TITLE_POS in gameTitle)
        assertFalse(FocusAttr.TITLE_SIZE in gameTitle)
        assertTrue(FocusAttr.FINE_OFFSET in gameTitle)
        assertTrue(FocusAttr.FINE_SCALE in gameTitle)

        val audioCover = focusAttributesFor(VisualPage.AUDIO, Part.COVER)
        assertFalse(FocusAttr.COVER_CORNER in audioCover)
        assertTrue(FocusAttr.FINE_SIZE in audioCover)
    }

    @Test
    fun isFocusAttrModifiedDetectsChangesAccurately() {
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        assertFalse(isFocusAttrModified(FocusAttr.COVER_RATIO, base, Part.COVER, "all", "bento"))
        assertFalse(isFocusAttrModified(FocusAttr.FINE_SCALE, base, Part.COVER, "all", "bento"))
        assertFalse(isFocusAttrModified(FocusAttr.FINE_OFFSET, base, Part.COVER, "all", "bento"))

        val modified = base
            .copy(appearance = base.appearance.copy(coverAspectRatio = CoverAspectRatio.SQUARE))
            .styledByKey("cover", "all", FieldStyle(scale = 120, ink = 0xff112233L))
            .moveByKey("cover", 8, 0, "bento", false)

        assertTrue(isFocusAttrModified(FocusAttr.COVER_RATIO, modified, Part.COVER, "all", "bento"))
        assertTrue(isFocusAttrModified(FocusAttr.FINE_SCALE, modified, Part.COVER, "all", "bento"))
        assertTrue(isFocusAttrModified(FocusAttr.FINE_OFFSET, modified, Part.COVER, "all", "bento"))
        assertTrue(isFocusAttrModified(FocusAttr.FINE_COLOR, modified, Part.COVER, "all", "bento"))
        assertFalse(isFocusAttrModified(FocusAttr.FINE_OPACITY, modified, Part.COVER, "all", "bento"))
    }

    @Test
    fun panelOpacityCyclesAndPartDefaultsMatchExpectation() {
        assertEquals(VisualPanelOpacity.TRANSLUCENT, VisualPanelOpacity.SOLID.next())
        assertEquals(VisualPanelOpacity.SHEER, VisualPanelOpacity.TRANSLUCENT.next())
        assertEquals(VisualPanelOpacity.SOLID, VisualPanelOpacity.SHEER.next())

        assertFalse(Part.PAGE.supportsFocusStudio)
        assertFalse(Part.MODULES.supportsFocusStudio)
        assertTrue(Part.COVER.supportsFocusStudio)
        assertEquals(VisualFocusScope.ELEMENT, Part.COVER.defaultFocusScope)
        assertEquals(VisualFocusScope.CARD, Part.TITLE.defaultFocusScope)
        assertEquals(VisualFocusScope.CARD, Part.STATUS.defaultFocusScope)
    }

    @Test
    fun controllerCloseResetsAllFocusAndSheetStates() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val controller = VisualController(DraftRecovery(context))
        controller.begin(VisualDraft(AppearanceSettings(), TrackerSettings()))
        controller.sheetMode = VisualSheetMode.EXPANDED
        controller.focusMode = true
        controller.focusUserZoom = 1.8f
        controller.focusUserPan = Offset(20f, -15f)
        controller.activeFocusAttr = FocusAttr.COVER_CORNER
        controller.activeScrubKey = "cover_corner"

        controller.close()

        assertFalse(controller.focusMode)
        assertEquals(VisualSheetMode.MINI, controller.sheetMode)
        assertEquals(1f, controller.focusUserZoom, 0.001f)
        assertEquals(Offset.Zero, controller.focusUserPan)
        assertNull(controller.activeFocusAttr)
        assertNull(controller.activeScrubKey)
        assertNull(controller.focusNodeToken)
        assertNull(controller.history)
    }
}
