package com.animeow.app.data.preferences

import com.animeow.app.ui.theme.CardInfoField

internal data class FieldStyle(
    val scale: Int = 100,
    val opacity: Int = 100,
    val layer: Int = 0,
    val ink: Long = -1,
    val fill: Long = -1,
    val widthDp: Int = 0,
    val heightDp: Int = 0,
    val titleSizeSp: Int? = null,
    val titleLines: Int? = null,
    val titleWeight: Int? = null,
)

internal enum class SeriesHeroElement(val key: String, val label: String) {
    COVER("series_hero_cover", "系列封面大小"),
    TITLE("series_hero_title", "系列标题字号"),
    SUMMARY("series_hero_summary", "简介与统计字号");

    fun percent(styles: Map<String, FieldStyle>) =
        (styles["series.$key"]?.scale ?: 100).coerceIn(75, 140)
}

internal object CardStyles {
    val subjects = setOf("all", "anime", "book", "live_action", "series", "game", "audio", "detail")
    val elements = CardInfoField.entries.map { it.storageKey } + listOf(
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
    private val keys = subjects.flatMap { scope -> elements.map { "$scope.$it" } }.toSet() +
        SeriesHeroElement.entries.map { "series.${it.key}" }

    fun decode(raw: String): Map<String, FieldStyle> {
        if (raw.isBlank() || raw.length > 8192) return emptyMap()
        return buildMap {
            raw.split(';').forEach { row ->
                val p = row.split(',')
                if (p[0] !in CardStyles.keys) return@forEach
                val hasTypography = p.size == 11 && p[0].endsWith(".title") && p[0] != "all.title"
                if (p.size != 6 && p.size != 8 && !hasTypography) return@forEach
                val scale = p[1].toIntOrNull() ?: return@forEach
                val opacity = p[2].toIntOrNull() ?: return@forEach
                val layer = p[3].toIntOrNull() ?: return@forEach
                fun color(i: Int) = p[i].toLongOrNull()?.takeIf { it in 0..0xffffffffL } ?: -1L
                val widthDp = if (p.size >= 8) {
                    val v = p[6].toIntOrNull() ?: return@forEach
                    if (v <= 0) 0 else v.coerceIn(24, 360)
                } else 0
                val heightDp = if (p.size >= 8) {
                    val v = p[7].toIntOrNull() ?: return@forEach
                    if (v <= 0) 0 else v.coerceIn(16, 240)
                } else 0
                put(
                    p[0],
                    FieldStyle(
                        scale = scale.coerceIn(50, 200),
                        opacity = opacity.coerceIn(10, 100),
                        layer = layer.coerceIn(-5, 5),
                        ink = color(4),
                        fill = color(5),
                        widthDp = widthDp,
                        heightDp = heightDp,
                        titleSizeSp = p.getOrNull(8)?.toIntOrNull()?.takeIf { it == 0 || it in 10..32 },
                        titleLines = p.getOrNull(9)?.toIntOrNull()?.takeIf { it in 0..5 },
                        titleWeight = p.getOrNull(10)?.toIntOrNull()?.takeIf { it == 0 || it in 100..900 },
                    ),
                )
            }
        }
    }

    fun encode(styles: Map<String, FieldStyle>) = styles.toSortedMap().entries.joinToString(";") { (key, value) ->
        val typography = if (value.titleSizeSp != null || value.titleLines != null || value.titleWeight != null) {
            ",${value.titleSizeSp ?: ""},${value.titleLines ?: ""},${value.titleWeight ?: ""}"
        } else ""
        if (value.widthDp == 0 && value.heightDp == 0 && typography.isEmpty()) {
            "$key,${value.scale},${value.opacity},${value.layer},${value.ink},${value.fill}"
        } else {
            val w = if (value.widthDp <= 0) 0 else value.widthDp.coerceIn(24, 360)
            val h = if (value.heightDp <= 0) 0 else value.heightDp.coerceIn(16, 240)
            "$key,${value.scale},${value.opacity},${value.layer},${value.ink},${value.fill},$w,$h$typography"
        }
    }

    fun normalize(raw: String) = encode(decode(raw))
}
