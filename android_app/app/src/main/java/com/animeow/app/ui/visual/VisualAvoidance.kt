package com.animeow.app.ui.visual

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp

internal val LocalVisualExtraBottomPadding = compositionLocalOf { 0.dp }

internal data class VisualSafeViewport(
    val topPx: Float,
    val bottomPx: Float,
) {
    val heightPx: Float get() = (bottomPx - topPx).coerceAtLeast(1f)
}

internal fun computeSafeViewport(
    viewportHeightPx: Float,
    safeTopPx: Float,
    safeBottomPx: Float,
    topBarBottomPx: Float,
    panelTopPx: Float,
    panelBottomPx: Float,
    panelAtTop: Boolean,
    imeBottomPx: Float,
    marginPx: Float,
): VisualSafeViewport {
    if (viewportHeightPx <= 1f) return VisualSafeViewport(0f, 1f)
    val effectiveTop = if (panelAtTop) {
        maxOf(safeTopPx, topBarBottomPx, panelBottomPx) + marginPx
    } else {
        maxOf(safeTopPx, topBarBottomPx) + marginPx
    }
    val bottomLimitFromInsets = viewportHeightPx - maxOf(safeBottomPx, imeBottomPx) - marginPx
    val effectiveBottom = if (!panelAtTop && panelTopPx > 0f) {
        minOf(bottomLimitFromInsets, panelTopPx - marginPx)
    } else {
        bottomLimitFromInsets
    }
    return VisualSafeViewport(
        topPx = effectiveTop.coerceIn(0f, viewportHeightPx - 1f),
        bottomPx = effectiveBottom.coerceIn(effectiveTop + 1f, viewportHeightPx),
    )
}

/**
 * Computes the minimal vertical scroll delta (positive = scroll down / reveal lower items,
 * negative = scroll up / reveal upper items) so [targetRect] is completely visible inside [safe].
 * For oversized targets taller than [safe.heightPx], ensures at least the top portion or [focusPointY]
 * is visible inside [safe].
 */
internal fun computeMinScrollDeltaForVisibility(
    targetRect: Rect,
    safe: VisualSafeViewport,
    focusPointY: Float? = null,
): Float {
    if (targetRect.isEmpty) return 0f
    if (targetRect.height <= safe.heightPx) {
        return when {
            targetRect.top < safe.topPx -> targetRect.top - safe.topPx
            targetRect.bottom > safe.bottomPx -> targetRect.bottom - safe.bottomPx
            else -> 0f
        }
    }
    // Oversized target: keep the sub-element or top anchor visible.
    val anchorY = focusPointY ?: targetRect.top
    return when {
        anchorY < safe.topPx -> anchorY - safe.topPx
        anchorY > safe.bottomPx -> anchorY - safe.bottomPx
        else -> 0f
    }
}
