package com.animeow.app.data.preferences

import com.animeow.app.ui.theme.CardInfoField
import com.animeow.app.ui.theme.HomeLayout

/** Only stable style keys and bounded logical distances may enter shareable profiles. */
internal object CardOffsets {
    private val layouts = HomeLayout.entries.map { it.storageKey }
    private val categories = setOf("anime", "book", "live_action")
    private val scopes = layouts + listOf("all", "series", "game", "audio", "detail") +
        categories.flatMap { subject -> layouts.map { "$subject:$it" } }

    fun collectionScope(layout: String, subject: String) =
        if (subject in categories) "$subject:$layout" else layout
    private val elements = CardInfoField.entries.map { it.storageKey } + listOf(
        "cover",
        "series_cover",
        "series_title",
        "series_badge",
        "series_summary",
        "series_edit_button",
        "detail_title",
        "detail_cover",
        "detail_status",
        "detail_progress_text",
        "detail_progress_bar",
    )
    private val allowedKeys = scopes.flatMap { scope ->
        elements.map { "$scope.$it" }
    }.toSet()

    // Each entry is a whitelisted key followed by at most ",-96,-96;".
    private val maxEncodedLength = allowedKeys.sumOf { it.length + 9 }

    fun decode(raw: String): Map<String, Pair<Int, Int>> {
        if (raw.isBlank() || raw.length > maxEncodedLength) return emptyMap()
        if (raw.length > 8192 && raw.count { it == ';' } >= allowedKeys.size) return emptyMap()
        return buildMap {
            raw.split(';').forEach { item ->
                val p = item.split(',')
                if (p.size != 3 || p[0] !in allowedKeys) return@forEach
                val x = p[1].toIntOrNull()?.coerceIn(-96, 96) ?: return@forEach
                val y = p[2].toIntOrNull()?.coerceIn(-96, 96) ?: return@forEach
                put(p[0], x to y)
            }
        }
    }

    fun encode(data: Map<String, Pair<Int, Int>>) = data.toSortedMap().entries.joinToString(";") {
        "${it.key},${it.value.first},${it.value.second}"
    }

    fun normalize(raw: String) = encode(decode(raw))
}
