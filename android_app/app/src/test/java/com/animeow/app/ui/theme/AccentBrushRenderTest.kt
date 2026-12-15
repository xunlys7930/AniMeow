package com.animeow.app.ui.theme

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccentBrushRenderTest {
    private val colors = listOf(Color(0xFFEF5731), Color(0xFFAA73FF), Color(0xFF226FCF))
    private val phase = mutableFloatStateOf(0f)
    private val scope = CanvasDrawScope()

    private fun sample(brush: Brush, size: Size): List<Int> {
        val image = Bitmap.createBitmap(size.width.toInt(), size.height.toInt(), Bitmap.Config.ARGB_8888)
        try {
            scope.draw(Density(1f), LayoutDirection.Ltr, Canvas(android.graphics.Canvas(image)), size) {
                drawRect(brush, alpha = 0.68f)
            }
            return (1..9).flatMap { x -> (1..9).map { y -> image.getPixel(image.width * x / 10, image.height * y / 10) } }
        } finally { image.recycle() }
    }

    // Compare with the original moving endpoints at different phases, angles and aspect ratios.
    private fun reference(size: Size, degrees: Float): Brush {
        val wave = sin(phase.floatValue)
        val angle = degrees / 180f * PI + wave * 0.3
        val reach = (abs(cos(angle)) * size.width + abs(sin(angle)) * size.height).toFloat() / 2f
        val center = Offset(size.width / 2f + wave * size.width * 0.18f, size.height / 2f)
        val vector = Offset(cos(angle).toFloat() * reach, sin(angle).toFloat() * reach)
        return Brush.linearGradient(colors, start = center - vector, end = center + vector)
    }

    @Test fun flowMovesWithoutReplacingBrushOrLeakingIntoSiblingSizes() {
        for (degrees in listOf(0f, 35f, 90f, 253f, 360f)) {
            val paint = AccentPaint(colors, AccentGradientSettings(AccentMode.FLOW, angleDegrees = degrees), phase)
            val icon = Size(40f, 40f)
            val badge = Size(120f, 38f)
            val iconBrush = paint.cachedBrush(icon)
            val badgeBrush = paint.cachedBrush(badge)
            phase.floatValue = 0f
            val first = iconBrush()
            val firstPixels = sample(first, icon)
            val still = paint.cachedBrush(icon, animate = false)
            for (time in listOf(0f, 1.4f, 3.6f, 5f, 0f)) {
                phase.floatValue = time
                assertSame(first, iconBrush())
                assertNotSame(first, badgeBrush())
                for ((size, brush) in listOf(icon to iconBrush(), badge to badgeBrush())) {
                    val actual = sample(brush, size)
                    val ref = sample(reference(size, degrees), size)
                    for ((pixel, expected) in actual.zip(ref)) {
                        for (shift in 0..24 step 8) {
                            assertTrue("angle $degrees phase $time", abs(((pixel ushr shift) and 255) -
                                ((expected ushr shift) and 255)) <= 3)
                        }
                    }
                    if (size == icon && time != 0f) assertNotEquals(firstPixels, actual)
                }
                assertEquals(firstPixels, sample(still(), icon))
            }
        }
    }
}
