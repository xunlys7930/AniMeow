package com.animeow.app.ui.visual

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

internal data class Guides(val x: Float? = null, val y: Float? = null, val dx: Float? = null, val dy: Float? = null)

internal fun alignCard(item: Rect, card: Rect?, density: Float): Guides {
    if (card == null || card.isEmpty || item.isEmpty) return Guides()
    fun axis(left: Float, right: Float, start: Float, end: Float): Pair<Float, Float>? {
        val center = (start + end) / 2
        return listOf(start to start - left, end to end - right, center to center - (left + right) / 2)
            .minBy { abs(it.second) }.takeIf { abs(it.second) <= 4 * density }
    }
    val x = axis(item.left, item.right, card.left, card.right)
    val y = axis(item.top, item.bottom, card.top, card.bottom)
    return Guides(x?.first, y?.first, x?.second, y?.second)
}
