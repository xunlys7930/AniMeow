package com.animeow.app.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.components.ratingBrushOpacity
import com.animeow.app.ui.components.ratingGradientContrast
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackerVisualBoundsTest {
    @Test fun lastRowClearsQuickAddAndSelectionDoesNotDoubleCountNavigation() {
        for (inset in listOf(0, 56, 92, 132)) {
            assertEquals((inset + 72).dp, trackerEndSpace(inset.dp, false))
            assertEquals(8.dp, trackerEndSpace(inset.dp, true))
        }
    }

    @Test fun correctedGradientHasRequestedOpacityAndTone() {
        val colors = listOf(Color.Black, Color.White)
        val scrim = ratingGradientContrast(colors).scrimAlpha
        for (step in 0..100) {
            val opacity = step / 100f
            val brushAlpha = ratingBrushOpacity(opacity, scrim)
            for (color in colors) {
                val result = Color.Black.copy(alpha = scrim * opacity)
                    .compositeOver(color.copy(alpha = brushAlpha))
                assertEquals(opacity, result.alpha, 0.006f)
                val expected = Color.Black.copy(alpha = scrim).compositeOver(color).copy(alpha = opacity)
                for (surface in colors) {
                    assertEquals(expected.compositeOver(surface).red, result.compositeOver(surface).red, 0.009f)
                }
            }
        }
    }
}
