package com.animeow.app.data.preferences

import android.content.Context
import androidx.core.content.edit

internal data class SettingsShortcut(val id: String, val title: String, val section: String, val query: String = "")

internal val settingsShortcuts by lazy {
    val controls = personalizationFields.values.flatten().mapNotNull { field ->
        val control = field.control ?: return@mapNotNull null
        SettingsShortcut(control.key, control.title, requireNotNull(field.searchSection), control.title)
    }
    (listOf(SettingsShortcut("data", "导入与同步", "data")) +
        controls).associateBy { it.id }
}

internal class SettingsShortcuts(context: Context) {
    private val storage = context.applicationContext.getSharedPreferences("local_settings_shortcuts", Context.MODE_PRIVATE)
    private fun read(key: String, defaults: String = "") =
        storage.getString(key, defaults).orEmpty().split(',').distinct().mapNotNull(settingsShortcuts::get)
    fun pinned() = read("pinned", "font-scale,home-layout,detail-progress,data").take(4)
    fun recent() = read("recent").take(6)
    fun pin(ids: List<String>) {
        val valid = ids.distinct().filter(settingsShortcuts::containsKey).take(4)
        storage.edit { putString("pinned", valid.joinToString(",")) }
    }
    fun clearRecent() = storage.edit { remove("recent") }
    fun record(changes: List<AppearanceChange>) {
        val fields = personalizationFields.values.flatten()
        val keys = changes.mapNotNull { change ->
            fields.firstOrNull { it.category == change.category && it.label == change.label }?.control?.key
        }
        if (keys.isEmpty()) return
        val ids = (keys + recent().map { it.id }).distinct().take(6)
        storage.edit { putString("recent", ids.joinToString(",")) }
    }
}
