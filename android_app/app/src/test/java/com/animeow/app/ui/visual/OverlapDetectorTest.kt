package com.animeow.app.ui.visual

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class OverlapDetectorTest {
    private val card = Rect(0f, 0f, 160f, 240f)

    @Test
    fun detectsOcclusionAndRespectsLayerPriority() {
        val items = listOf(
            VisualBox(Part.TITLE, Rect(10f, 150f, 120f, 190f), layer = 0, order = 0),
            VisualBox(Part.STATUS, Rect(20f, 155f, 90f, 185f), layer = 2, order = 1),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        val occluded = issues.filter { it.kind == OverlapKind.OCCLUDED }
        assertEquals(1, occluded.size)
        assertEquals(Part.STATUS, occluded.first().primary)
        assertEquals(Part.TITLE, occluded.first().secondary)
        assertTrue(occluded.first().ratio >= 0.15f)
        assertTrue(occluded.first().summary().contains("遮挡了"))
    }

    @Test
    fun coverOverlayDoesNotTriggerFalseOcclusion() {
        val items = listOf(
            VisualBox(Part.COVER, Rect(0f, 0f, 160f, 200f), layer = 0, order = 0),
            VisualBox(Part.STATUS, Rect(8f, 8f, 56f, 28f), layer = 0, order = 1),
            VisualBox(Part.RATING, Rect(100f, 8f, 152f, 28f), layer = 0, order = 2),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        assertTrue(issues.isEmpty())
    }

    @Test
    fun slightEdgeTouchBelowThresholdDoesNotTrigger() {
        val items = listOf(
            VisualBox(Part.TITLE, Rect(10f, 100f, 100f, 120f), layer = 0, order = 0),
            VisualBox(Part.PROGRESS, Rect(10f, 119f, 100f, 139f), layer = 0, order = 1),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        assertTrue(issues.none { it.kind == OverlapKind.OCCLUDED })
    }

    @Test
    fun detectsClippedAndCrampedFields() {
        val items = listOf(
            VisualBox(Part.RATING, Rect(135f, 10f, 175f, 32f), layer = 0, order = 0),
            VisualBox(Part.META, Rect(10f, 200f, 24f, 210f), layer = 0, order = 1, hasExplicitSize = true),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        assertTrue(issues.any { it.kind == OverlapKind.CLIPPED && it.primary == Part.RATING })
        assertTrue(issues.any { it.kind == OverlapKind.CRAMPED && it.primary == Part.META })
    }

    @Test
    fun smallNaturalTitleAndShortTitleDoNotTriggerCramped() {
        val items = listOf(
            VisualBox(Part.TITLE, Rect(10f, 150f, 110f, 161.5f), layer = 0, order = 0, hasExplicitSize = false, scale = 100),
            VisualBox(Part.META, Rect(10f, 170f, 22f, 186f), layer = 0, order = 1, hasExplicitSize = false, scale = 100),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        assertTrue(issues.none { it.kind == OverlapKind.CRAMPED })
    }

    @Test
    fun viewportClippedTitleDoesNotTriggerCrampedOrClipped() {
        val items = listOf(
            VisualBox(
                part = Part.TITLE,
                rect = Rect(10f, 0f, 110f, 4f),
                layer = 0,
                order = 0,
                unclippedWidthPx = 100f,
                unclippedHeightPx = 18f,
                hasExplicitSize = false,
                scale = 100,
            ),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        assertTrue(issues.isEmpty())
    }

    @Test
    fun extremeScaleDownStillTriggersCramped() {
        val items = listOf(
            VisualBox(
                part = Part.TITLE,
                rect = Rect(10f, 150f, 60f, 158f),
                layer = 0,
                order = 0,
                unclippedWidthPx = 50f,
                unclippedHeightPx = 8f,
                hasExplicitSize = false,
                scale = 55,
            ),
        )
        val issues = analyzeCardOverlaps(card, items, density = 1f)
        assertTrue(issues.any { it.kind == OverlapKind.CRAMPED && it.primary == Part.TITLE })
    }

    @Test
    fun computeAvoidanceOffsetResolvesOcclusionInsideCard() {
        val titleRect = Rect(10f, 140f, 120f, 165f)
        val statusRect = Rect(20f, 142f, 80f, 162f)
        val items = listOf(
            VisualBox(Part.TITLE, titleRect, layer = 0, order = 0),
            VisualBox(Part.STATUS, statusRect, layer = 1, order = 1),
        )
        val issue = analyzeCardOverlaps(card, items, density = 1f).first { it.kind == OverlapKind.OCCLUDED }
        val nextOffset = computeAvoidanceOffset(issue, currentOffset = 0 to 0, density = 1f, snap = true)
        assertTrue(nextOffset.first in -96..96 && nextOffset.second in -96..96)

        val movedStatus = statusRect.translate(nextOffset.first.toFloat(), nextOffset.second.toFloat())
        val after = analyzeCardOverlaps(
            card,
            listOf(
                VisualBox(Part.TITLE, titleRect, layer = 0, order = 0),
                VisualBox(Part.STATUS, movedStatus, layer = 1, order = 1),
            ),
            density = 1f,
        )
        assertTrue(after.none { it.kind == OverlapKind.OCCLUDED })
    }
}
