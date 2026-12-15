package com.animeow.app.data.preferences

import com.animeow.app.ui.theme.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36])
class ClassicFontPreferencesTest {
    @Test fun oldConfigurationsUseTheUnifiedInterface() {
        val old = AppearanceSettingsCodec.fromJson(JSONObject("""{"frontendMode":"legacy","navigationBarStyle":"liquid_glass","calendarLayoutPreset":"agenda"}"""))
        assertEquals(AppFontChoice.SYSTEM, old.appFontChoice)
        assertEquals(NavigationBarStyle.LIQUID_GLASS, old.activeNavigationBarStyle)
        assertEquals(CalendarLayoutPreset.AGENDA, old.activeCalendarLayoutPreset)
    }

    @Test fun inactiveBackupFieldsRoundTripWithoutChangingCurrentChoices() {
        val source = AppearanceSettings(
            navigationBarStyle = NavigationBarStyle.LIQUID_GLASS, legacyNavigationBarStyle = NavigationBarStyle.MINIMAL,
            calendarLayoutPreset = CalendarLayoutPreset.AGENDA, legacyCalendarLayoutPreset = CalendarLayoutPreset.MONTH,
            appFontChoice = AppFontChoice.WENKAI)
        val restored = AppearanceSettingsCodec.fromJson(AppearanceSettingsCodec.toJson(source))
        assertEquals(source, restored)
        assertEquals(NavigationBarStyle.LIQUID_GLASS, restored.activeNavigationBarStyle)
        assertEquals(CalendarLayoutPreset.AGENDA, restored.copy(frontendMode = FrontendMode.MODERN).activeCalendarLayoutPreset)
    }

    @Test fun legacyLayoutMigratesOnceAndBackupUsesTheSameFields() = kotlinx.coroutines.runBlocking {
        val mode = androidx.datastore.preferences.core.stringPreferencesKey("frontend_mode")
        val oldBar = androidx.datastore.preferences.core.stringPreferencesKey("legacy_navigation_bar_style")
        val newBar = androidx.datastore.preferences.core.stringPreferencesKey("navigation_bar_style")
        val previous = androidx.datastore.preferences.core.preferencesOf(mode to "legacy", oldBar to "minimal", newBar to "liquid_glass")
        assertTrue(UnifiedAppearanceMigration.shouldMigrate(previous))
        val restored = UnifiedAppearanceMigration.migrate(previous)
        assertFalse(UnifiedAppearanceMigration.shouldMigrate(restored))
        assertEquals("minimal", restored[newBar])
        val json = JSONObject().put("frontendMode", "legacy").put("legacyNavigationBarStyle", NavigationBarStyle.MINIMAL.storageKey)
            .put("legacyCalendarLayoutPreset", CalendarLayoutPreset.WEEK.storageKey)
        val settings = AppearanceSettingsCodec.fromJson(json)
        assertEquals(NavigationBarStyle.MINIMAL, settings.activeNavigationBarStyle)
        assertEquals(CalendarLayoutPreset.WEEK, settings.activeCalendarLayoutPreset)
    }

    @Test fun classicUsersWithoutExplicitKeysKeepTheirVisibleDefaults() = kotlinx.coroutines.runBlocking {
        val mode = androidx.datastore.preferences.core.stringPreferencesKey("frontend_mode")
        val bar = androidx.datastore.preferences.core.stringPreferencesKey("navigation_bar_style")
        val calendar = androidx.datastore.preferences.core.stringPreferencesKey("calendar_layout_preset")
        val columns = androidx.datastore.preferences.core.intPreferencesKey("grid_columns")
        for (previous in listOf(
            androidx.datastore.preferences.core.preferencesOf(mode to "legacy", columns to 2),
            androidx.datastore.preferences.core.preferencesOf(mode to "legacy", columns to 6,
                bar to NavigationBarStyle.LIQUID_GLASS.storageKey, calendar to CalendarLayoutPreset.AGENDA.storageKey),
        )) {
            val result = UnifiedAppearanceMigration.migrate(previous)
            assertEquals(NavigationBarStyle.DEFAULT.storageKey, result[bar])
            assertEquals(CalendarLayoutPreset.MONTH.storageKey, result[calendar])
            assertEquals(previous[columns], result[columns])
            assertFalse(UnifiedAppearanceMigration.shouldMigrate(result))
        }
        assertFalse(UnifiedAppearanceMigration.shouldMigrate(androidx.datastore.preferences.core.preferencesOf(mode to "modern", columns to 2)))
    }

    @Test fun suitesRespectFontAndNonGridLayoutsPreserveGridPreference() {
        val source = AppearanceSettings(gridColumns = 5, appFontChoice = AppFontChoice.WENKAI)
        AppearanceSuite.entries.forEach { suite ->
            val result = suite.apply(source)
            assertEquals(source.appFontChoice, result.appFontChoice)
            assertEquals(when (suite) {
                AppearanceSuite.QUIET, AppearanceSuite.GLASS -> 3
                AppearanceSuite.BUNKOBON, AppearanceSuite.SAKUGA -> 5
            }, result.gridColumns)
        }
    }

    @Test fun retiredOptionsCannotReturnThroughBackups() {
        assertEquals(listOf("强化动效", "弱化动效"), MotionLevel.choices.map { it.displayName })
        assertEquals(MotionLevel.REDUCED, MotionLevel.fromStorage("none"))
        assertEquals(FrontendMode.MODERN, FrontendMode.fromStorage("legacy"))
        assertEquals(2, PageTransitionStyle.entries.size)
        for (old in listOf("parallax", "card_stack")) {
            assertEquals(PageTransitionStyle.REFINED_SLIDE, PageTransitionStyle.fromStorage(old))
        }
        val source = AppearanceSettings(motionLevel = MotionLevel.REDUCED, fontScale = 1.3f, highContrast = true)
        AppearanceSuite.entries.forEach {
            val result = it.apply(source)
            assertEquals(source.motionLevel, result.motionLevel)
            assertEquals(source.fontScale, result.fontScale)
            assertEquals(source.highContrast, result.highContrast)
        }
    }

    @Test fun importedFontReferencesRejectPathsAndUnknownChoicesFallBack() {
        val restored = AppearanceSettingsCodec.fromJson(JSONObject("""{"appFontChoice":"unknown","customFontId":"../../font","customFontName":"字体"}"""))
        assertEquals(AppFontChoice.SYSTEM, restored.appFontChoice)
        assertNull(restored.customFontId)
    }
}
