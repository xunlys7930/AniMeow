package com.animeow.app.ui.visual

import android.app.Application
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class VisualDetailCapabilitiesTest {

    @Test
    fun noFocusEligiblePartHasZeroAttributesAcrossAllPages() {
        for (page in VisualPage.entries) {
            for (part in page.parts(hasNavBar = true)) {
                if (part.supportsFocusOn(page)) {
                    val attrs = focusAttributesFor(page, part)
                    assertTrue("Expected non-empty attrs for $page/$part", attrs.isNotEmpty())
                    val groups = VisualCapabilities.groupsFor(page, part)
                    assertTrue("Expected non-empty intent groups for $page/$part", groups.isNotEmpty())
                }
            }
        }
    }

    @Test
    fun detailPageProvidesSubElementsAndParentNavigation() {
        val detailParts = VisualPage.DETAIL.parts(hasNavBar = false)
        assertTrue(Part.DETAIL_TITLE in detailParts)
        assertTrue(Part.DETAIL_COVER in detailParts)
        assertTrue(Part.DETAIL_STATUS in detailParts)
        assertTrue(Part.DETAIL_PROGRESS in detailParts)
        assertTrue(Part.DETAIL_PROGRESS_TEXT in detailParts)
        assertTrue(Part.DETAIL_PROGRESS_BAR in detailParts)

        assertTrue(Part.DETAIL_TITLE.supportsFocusOn(VisualPage.DETAIL))
        assertTrue(Part.DETAIL_COVER.supportsFocusOn(VisualPage.DETAIL))
        assertTrue(Part.DETAIL_PROGRESS_TEXT.supportsFocusOn(VisualPage.DETAIL))
        assertTrue(Part.DETAIL_PROGRESS_BAR.supportsFocusOn(VisualPage.DETAIL))
        assertFalse(Part.DETAIL_MODULES.supportsFocusOn(VisualPage.DETAIL))

        assertEquals(Part.DETAIL_HEADER, Part.DETAIL_TITLE.parent)
        assertEquals(Part.DETAIL_HEADER, Part.DETAIL_COVER.parent)
        assertEquals(Part.DETAIL_PROGRESS, Part.DETAIL_PROGRESS_TEXT.parent)
        assertEquals(Part.DETAIL_PROGRESS, Part.DETAIL_PROGRESS_BAR.parent)
    }

    @Test
    fun intentGroupsMatchUserMentalModelAndRememberLastGroupPerPart() {
        assertEquals(
            listOf(IntentGroup.TEXT, IntentGroup.PLACEMENT, IntentGroup.NUDGE, IntentGroup.SIZE, IntentGroup.MORE),
            VisualCapabilities.groupsFor(VisualPage.TRACKER, Part.TITLE),
        )
        assertEquals(
            listOf(IntentGroup.IMAGE, IntentGroup.APPEARANCE, IntentGroup.SIZE, IntentGroup.POSITION),
            VisualCapabilities.groupsFor(VisualPage.TRACKER, Part.COVER),
        )

        val editor = VisualController(DraftRecovery(RuntimeEnvironment.getApplication()))
        editor.begin(VisualDraft(AppearanceSettings(), TrackerSettings()))

        // Unvisited defaults to primary group
        editor.select(Part.TITLE)
        assertEquals(IntentGroup.TEXT, editor.activeIntentGroup)

        // Change group on TITLE to NUDGE
        editor.selectIntentGroup(IntentGroup.NUDGE)
        assertEquals(IntentGroup.NUDGE, editor.activeIntentGroup)

        // Switch to COVER -> defaults to APPEARANCE
        editor.select(Part.COVER)
        assertEquals(IntentGroup.APPEARANCE, editor.activeIntentGroup)

        // Switch back to TITLE -> remembers NUDGE
        editor.select(Part.TITLE)
        assertEquals(IntentGroup.NUDGE, editor.activeIntentGroup)
    }
}
