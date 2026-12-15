package com.animeow.app.ui.preferences

import com.animeow.app.data.preferences.ConfigurationBundle

/** Draft checkpoints advance only after the corresponding settings write succeeds. */
internal class CustomizationDraft {
    var original: ConfigurationBundle? = null
        private set
    private val history = ArrayDeque<ConfigurationBundle>()
    private var refreshBranding = false

    fun wallpaperReferences(): Set<String> = buildSet {
        original?.appearance?.backgroundImagePath?.let(::add)
        history.mapNotNullTo(this) { it.appearance.backgroundImagePath }
    }

    val canUndo: Boolean get() = history.isNotEmpty()
    val undoTarget: ConfigurationBundle? get() = history.lastOrNull()

    fun begin(current: ConfigurationBundle) {
        if (original == null) original = current
        if (refreshBranding) {
            // Branding saves immediately, so every older checkpoint must preserve its new value.
            original = original?.copy(branding = current.branding)
            val rebased = history.map { it.copy(branding = current.branding) }
            history.clear(); history.addAll(rebased)
            refreshBranding = false
        }
    }

    fun openBranding(current: ConfigurationBundle) {
        if (original == null) original = current
        refreshBranding = true
    }

    fun commit(current: ConfigurationBundle) {
        original = current
        clear()
    }

    fun discarded() {
        original = null
        clear()
    }

    fun record(before: ConfigurationBundle) {
        history.addLast(before)
        while (history.size > 20) history.removeFirst()
    }

    fun undoCompleted() {
        history.removeLast()
    }

    private fun clear() {
        history.clear()
        refreshBranding = false
    }
}
