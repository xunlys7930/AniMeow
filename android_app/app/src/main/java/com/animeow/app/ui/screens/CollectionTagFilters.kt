package com.animeow.app.ui.screens

import androidx.core.graphics.ColorUtils
import java.lang.Character.UnicodeScript
import java.text.Normalizer

internal const val DEFAULT_COLLECTION_TAG_COLOR = 0xFF8A4FD0L

internal enum class CollectionTagColor(val label: String) {
    ALL("全部"),
    BLUE("蓝色"),
    PURPLE("紫色"),
    UNSET("未设颜色"),
    OTHER("其他");

    fun matches(color: Long?): Boolean = when (this) {
        ALL -> true
        UNSET -> color == null
        else -> collectionTagColor(color ?: DEFAULT_COLLECTION_TAG_COLOR) == this
    }
}

private fun collectionTagColor(color: Long): CollectionTagColor {
    val argb = color.toInt()
    val hsl = FloatArray(3)
    ColorUtils.RGBToHSL(argb shr 16 and 0xFF, argb shr 8 and 0xFF, argb and 0xFF, hsl)
    val (hue, saturation) = hsl
    return when {
        saturation < 0.2f -> CollectionTagColor.OTHER
        hue >= 195f && hue < 245f -> CollectionTagColor.BLUE
        hue >= 245f && hue < 300f -> CollectionTagColor.PURPLE
        else -> CollectionTagColor.OTHER
    }
}

internal enum class CollectionTagKind(val label: String) {
    ALL("全部"),
    DATE("日期"),
    ENGLISH("英文"),
    JAPANESE("日文"),
    CHINESE("中文"),
    OTHER("其他"),
}

private val numericDate = Regex("""\d{4}(?:([-/.])(?:0?[1-9]|1[0-2])(?:\1(?:0?[1-9]|[12]\d|3[01]))?)?""")
private val writtenDate = Regex("""\d{4}年(?:(?:0?[1-9]|1[0-2])月(?:(?:0?[1-9]|[12]\d|3[01])[日号])?)?""")

internal fun collectionTagKind(name: String): CollectionTagKind {
    val normalized = Normalizer.normalize(name.trim(), Normalizer.Form.NFKC)
    if (numericDate.matches(normalized) || writtenDate.matches(normalized)) return CollectionTagKind.DATE

    val letters = normalized.codePoints().filter { Character.isLetter(it) }.toArray()
    val scripts = letters.map(UnicodeScript::of)
    return when {
        scripts.any { it == UnicodeScript.HIRAGANA || it == UnicodeScript.KATAKANA } -> CollectionTagKind.JAPANESE
        UnicodeScript.HAN in scripts && scripts.all { it == UnicodeScript.HAN || it == UnicodeScript.LATIN } -> CollectionTagKind.CHINESE
        letters.isNotEmpty() && letters.all { it in 'A'.code..'Z'.code || it in 'a'.code..'z'.code } -> CollectionTagKind.ENGLISH
        else -> CollectionTagKind.OTHER
    }
}
