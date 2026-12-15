package com.animeow.app.data.preferences

import android.app.Application
import com.animeow.app.ui.navigation.customizationRoute
import com.animeow.app.ui.navigation.customizationSearchActions
import com.animeow.app.ui.preferences.customizationControlTarget
import com.animeow.app.ui.search.rankActions
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SettingsShortcutsTest {
    @Test fun pinLimitOrderEmptySelectionAndLocalHistoryOnlyUseKnownIds() {
        val app = RuntimeEnvironment.getApplication()
        val store = SettingsShortcuts(app)
        assertEquals(listOf("font-scale", "home-layout", "detail-progress", "data"), store.pinned().map { it.id })
        store.pin(listOf("unknown", "show-title", "show-title", "page-transition", "home-layout", "data", "glass-quality"))
        assertEquals(listOf("show-title", "page-transition", "home-layout", "data"), SettingsShortcuts(app).pinned().map { it.id })
        store.pin(emptyList())
        assertTrue(SettingsShortcuts(app).pinned().isEmpty())
        store.record(listOf(AppearanceChange("motion", "动效强度", "secret", "private"),
            AppearanceChange("other", "动效强度", "unknown", "hidden")))
        assertEquals(listOf("motion-level"), store.recent().map { it.id })
        assertEquals("motion-level", app.getSharedPreferences("local_settings_shortcuts", 0).getString("recent", null))
        store.clearRecent()
        assertTrue(SettingsShortcuts(app).recent().isEmpty())
    }

    @Test fun productionCatalogRanksEveryControlAliasAndRoutesToSameAnchor() {
        var route = ""
        val actions = (com.animeow.app.ui.navigation.toolSearchActions({ route = it }, {}, {}) +
            com.animeow.app.ui.navigation.readingSearchActions({ route = it }, {}) +
            customizationSearchActions { route = it }).distinctBy { it.title }
        val cases = mutableSetOf<String>()
        val controls = personalizationFields.values.flatten().filter { it.control != null }
        assertTrue(controls.size >= 16)
        for (field in controls) {
            val control = requireNotNull(field.control)
            for (query in control.aliases + control.title) {
                cases += query
                val action = actions.rankActions(query).first()
                assertEquals(query, control.title, action.title)
                route = ""
                action.onClick(query)
                assertEquals(query, customizationRoute(control.aliases.first(), field.searchSection), route)
                assertEquals(query, control.key, customizationControlTarget(control.aliases.first())?.key)
            }
        }
        println("Personalization controls: ${controls.size}, search cases: ${cases.size}")
        assertTrue(cases.size >= 100)
    }
}
