package com.animeow.app.ui.navigation

import com.animeow.app.data.branding.LauncherAction
import com.animeow.app.ui.theme.*
import org.junit.Assert.*
import org.junit.Test

class MainNavigationTest {
    @Test fun visibilityOrderingAndStartupUseOneListInBothModes() {
        for (mode in FrontendMode.entries) {
            val ordered = AppearanceSettings(frontendMode = mode, startDestination = "calendar",
                showCalendar = false, navigationOrder = listOf("profile", "unknown", "calendar", "profile", "tracker"))
            val cases = listOf(ordered, ordered.copy(navigationOrder = listOf("tracker", "profile")), AppearanceSettings(frontendMode = mode))
            for (case in cases) repeat(2) {
                val destinations = case.mainDestinations().map { it.route }
                assertTrue(case.launchDestination() in destinations)
                assertEquals(destinations.distinct(), destinations)
                assertEquals(case.normalizedNavigationVisibility().startDestination, case.launchDestination())
            }
            assertEquals("profile", ordered.launchDestination())
        }
    }

    @Test fun aChildDragOrVerticalListMustNeverChangePages() {
        assertFalse(shouldSwitchMainPage(250f, 3f, 20L, true))
        assertFalse(shouldSwitchMainPage(72f, 90f, 20L, false))
        assertFalse(shouldSwitchMainPage(18f, 0f, 8L, false))
        assertFalse(shouldSwitchMainPage(40f, 0f, 200L, false))
        assertTrue(shouldSwitchMainPage(40f, 0f, 40L, false))
        assertTrue(shouldSwitchMainPage(-85f, 10f, 400L, false))
    }

    @Test fun onlyDeclaredShortcutActionsResolve() {
        for (action in LauncherAction.entries) {
            assertEquals(action, LauncherAction.fromIntentAction(action.intentAction))
            assertNull(LauncherAction.fromIntentAction(action.intentAction + ".other"))
        }
        assertNull(LauncherAction.fromIntentAction(null))
    }
}
