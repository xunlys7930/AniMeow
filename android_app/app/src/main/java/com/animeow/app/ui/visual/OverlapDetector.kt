package com.animeow.app.ui.visual

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class OverlapKind {
    OCCLUDED,
    CLIPPED,
    CRAMPED,
}

internal data class VisualBox(
    val part: Part,
    val rect: Rect,
    val layer: Int,
    val order: Int,
    val unclippedWidthPx: Float = rect.width,
    val unclippedHeightPx: Float = rect.height,
    val hasExplicitSize: Boolean = false,
    val scale: Int = 100,
)

internal data class VisualNodeRecord(
    val part: Part,
    val coords: LayoutCoordinates,
    val layer: Int,
    val order: Int,
    val hasExplicitSize: Boolean = false,
    val scale: Int = 100,
    val itemKey: String? = null,
)

internal data class OverlapIssue(
    val kind: OverlapKind,
    val primary: Part,
    val secondary: Part? = null,
    val ratio: Float = 0f,
    val highlightRect: Rect,
    val cardRect: Rect,
    val primaryRect: Rect,
    val secondaryRect: Rect? = null,
) {
    val signature: String get() = "${kind.name}:${primary.name}:${secondary?.name.orEmpty()}"

    fun summary(): String = when (kind) {
        OverlapKind.OCCLUDED ->
            "「${primary.label}」遮挡了「${secondary?.label.orEmpty()}」（约 ${(ratio * 100).roundToInt()}%）"
        OverlapKind.CLIPPED ->
            "「${primary.label}」超出卡片范围，可能被裁切"
        OverlapKind.CRAMPED ->
            "「${primary.label}」区域过小，可能难以辨认"
    }
}

internal fun analyzeCardOverlaps(
    cardRect: Rect,
    items: List<VisualBox>,
    density: Float,
): List<OverlapIssue> {
    if (cardRect.isEmpty || density <= 0f) return emptyList()
    val fields = items.filter { it.part.field != null && !it.rect.isEmpty }
    if (fields.isEmpty()) return emptyList()

    val issues = mutableListOf<OverlapIssue>()
    val minExplicitW = 20f * density
    val minExplicitH = 12f * density
    val minScaledW = 12f * density
    val minScaledH = 10f * density
    val clipMargin = 4f * density
    val minOverlapSide = 2f * density

    fields.forEach { box ->
        val r = box.rect
        val crampedByExplicitSize = box.hasExplicitSize &&
            (box.unclippedWidthPx < minExplicitW || box.unclippedHeightPx < minExplicitH)
        val crampedByScale = box.scale < 70 &&
            (box.unclippedWidthPx < minScaledW || box.unclippedHeightPx < minScaledH)
        if (crampedByExplicitSize || crampedByScale) {
            issues += OverlapIssue(
                kind = OverlapKind.CRAMPED,
                primary = box.part,
                highlightRect = r,
                cardRect = cardRect,
                primaryRect = r,
            )
        }
        val clippedByViewport = (box.unclippedHeightPx > 0f && r.height < box.unclippedHeightPx * 0.85f) ||
            (box.unclippedWidthPx > 0f && r.width < box.unclippedWidthPx * 0.85f)
        val clipped = !clippedByViewport && (
            r.left < cardRect.left - clipMargin ||
                r.top < cardRect.top - clipMargin ||
                r.right > cardRect.right + clipMargin ||
                r.bottom > cardRect.bottom + clipMargin
            )
        if (clipped) {
            issues += OverlapIssue(
                kind = OverlapKind.CLIPPED,
                primary = box.part,
                highlightRect = r,
                cardRect = cardRect,
                primaryRect = r,
            )
        }
    }

    for (i in fields.indices) {
        for (j in i + 1 until fields.size) {
            val a = fields[i]
            val b = fields[j]
            if (a.part == b.part) continue
            val inter = a.rect.intersect(b.rect)
            if (inter.width <= minOverlapSide || inter.height <= minOverlapSide) continue
            val interArea = inter.width * inter.height
            val minArea = minOf(a.rect.width * a.rect.height, b.rect.width * b.rect.height)
            if (minArea <= 0f) continue
            val ratio = (interArea / minArea).coerceIn(0f, 1f)
            if (ratio < 0.15f) continue

            val aAbove = a.layer > b.layer || (a.layer == b.layer && a.order >= b.order)
            val primary = if (aAbove) a else b
            val secondary = if (aAbove) b else a
            issues += OverlapIssue(
                kind = OverlapKind.OCCLUDED,
                primary = primary.part,
                secondary = secondary.part,
                ratio = ratio,
                highlightRect = inter,
                cardRect = cardRect,
                primaryRect = primary.rect,
                secondaryRect = secondary.rect,
            )
        }
    }

    return issues
}

internal fun collectOverlaps(
    nodes: Map<Any, VisualNodeRecord>,
    density: Float,
): List<OverlapIssue> {
    if (nodes.isEmpty() || density <= 0f) return emptyList()
    val cards = nodes.values.filter { it.part == Part.CARD && it.coords.isAttached }
    if (cards.isEmpty()) return emptyList()

    val cardRecords = cards.associate { record ->
        val bounds = record.coords.boundsInRoot()
        val fullW = record.coords.size.width.toFloat()
        val fullH = record.coords.size.height.toFloat()
        val mostlyVisible = (fullW <= 0f || bounds.width >= fullW * 0.75f) &&
            (fullH <= 0f || bounds.height >= fullH * 0.75f)
        record.coords to (bounds to mostlyVisible)
    }
    val activeCards = if (cardRecords.values.any { it.second }) {
        cardRecords.filterValues { it.second }.mapValues { it.value.first }
    } else {
        cardRecords.mapValues { it.value.first }
    }
    val cardRectByCoords = activeCards
    val grouped = LinkedHashMap<LayoutCoordinates, MutableList<VisualBox>>()

    for (record in nodes.values) {
        if (record.part.field == null || !record.coords.isAttached) continue
        val rect = record.coords.boundsInRoot()
        if (rect.isEmpty) continue

        var parent: LayoutCoordinates? = record.coords.parentLayoutCoordinates
        var ownerCard: LayoutCoordinates? = null
        while (parent != null) {
            if (parent in cardRectByCoords) {
                ownerCard = parent
                break
            }
            parent = parent.parentLayoutCoordinates
        }
        if (ownerCard == null) {
            val center = rect.center
            ownerCard = cardRectByCoords.entries.firstOrNull { (_, cardRect) ->
                cardRect.contains(center)
            }?.key
        }
        if (ownerCard != null) {
            val scaleFactor = (record.scale / 100f).coerceAtLeast(0.1f)
            grouped.getOrPut(ownerCard) { mutableListOf() }.add(
                VisualBox(
                    part = record.part,
                    rect = rect,
                    layer = record.layer,
                    order = record.order,
                    unclippedWidthPx = record.coords.size.width * scaleFactor,
                    unclippedHeightPx = record.coords.size.height * scaleFactor,
                    hasExplicitSize = record.hasExplicitSize,
                    scale = record.scale,
                ),
            )
        }
    }

    val allIssues = mutableListOf<OverlapIssue>()
    grouped.forEach { (cardCoords, boxes) ->
        val cardRect = cardRectByCoords[cardCoords] ?: return@forEach
        allIssues += analyzeCardOverlaps(cardRect, boxes, density)
    }

    val deduped = LinkedHashMap<String, OverlapIssue>()
    allIssues
        .sortedWith(compareBy<OverlapIssue> { it.kind.ordinal }.thenByDescending { it.ratio })
        .forEach { issue ->
            if (issue.signature !in deduped) deduped[issue.signature] = issue
        }
    return deduped.values.toList()
}

internal fun computeAvoidanceOffset(
    issue: OverlapIssue,
    currentOffset: Pair<Int, Int>,
    density: Float,
    snap: Boolean,
): Pair<Int, Int> {
    if (density <= 0f) return currentOffset
    val gapPx = 4f * density
    val marginPx = 2f * density

    var deltaPxX = 0f
    var deltaPxY = 0f

    when (issue.kind) {
        OverlapKind.OCCLUDED -> {
            val sec = issue.secondaryRect ?: return currentOffset
            val pri = issue.primaryRect
            val card = issue.cardRect
            val candidates = listOf(
                0f to (sec.bottom + gapPx - pri.top),
                0f to (sec.top - gapPx - pri.bottom),
                (sec.right + gapPx - pri.left) to 0f,
                (sec.left - gapPx - pri.right) to 0f,
            )
            val best = candidates.minByOrNull { (dx, dy) ->
                val moved = pri.translate(dx, dy)
                val insideCard = moved.left >= card.left - 2f * density &&
                    moved.right <= card.right + 2f * density &&
                    moved.top >= card.top - 2f * density &&
                    moved.bottom <= card.bottom + 2f * density
                val penalty = if (insideCard) 0f else 10_000f * density
                penalty + abs(dx) + abs(dy)
            } ?: (0f to 0f)
            deltaPxX = best.first
            deltaPxY = best.second
        }
        OverlapKind.CLIPPED -> {
            val pri = issue.primaryRect
            val card = issue.cardRect
            if (pri.left < card.left + marginPx) {
                deltaPxX = card.left + marginPx - pri.left
            } else if (pri.right > card.right - marginPx) {
                deltaPxX = card.right - marginPx - pri.right
            }
            if (pri.top < card.top + marginPx) {
                deltaPxY = card.top + marginPx - pri.top
            } else if (pri.bottom > card.bottom - marginPx) {
                deltaPxY = card.bottom - marginPx - pri.bottom
            }
        }
        OverlapKind.CRAMPED -> return currentOffset
    }

    fun applyStep(baseDp: Int, deltaPx: Float): Int {
        val raw = baseDp + deltaPx / density
        val snapped = if (snap) (raw / 4f).roundToInt() * 4 else raw.roundToInt()
        return snapped.coerceIn(-96, 96)
    }

    return applyStep(currentOffset.first, deltaPxX) to applyStep(currentOffset.second, deltaPxY)
}
