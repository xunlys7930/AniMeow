package com.animeow.app.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.theme.GlassQuality
import com.animeow.app.ui.theme.LocalGlassQuality
import com.animeow.app.ui.theme.LocalHighContrast
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val BLUR_DOWNSAMPLE = 0.5f

@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var position by mutableStateOf(Offset.Zero)
    internal var ready by mutableStateOf(false)
    internal var recordedSize: IntSize = IntSize.Zero
    internal var recordedKey: Any? = null
    internal var recordCount: Int = 0
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Capture only the page layer, never the glass overlay itself. No screenshots or CPU copies. */
@Composable
fun Modifier.glassBackdropSource(
    backdrop: GlassBackdrop,
    enabled: Boolean = true,
    staticSource: Boolean = false,
    invalidationKey: Any? = Unit,
): Modifier =
    if (!enabled || Build.VERSION.SDK_INT < 31 || LocalGlassQuality.current == GlassQuality.LOW) this else
        onGloballyPositioned { backdrop.position = it.positionInRoot() }.drawWithContent {
            val currentSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val needsRecord = !staticSource ||
                !backdrop.ready ||
                backdrop.recordedSize != currentSize ||
                backdrop.recordedKey != invalidationKey
            if (needsRecord) {
                backdrop.layer.record { this@drawWithContent.drawContent() }
                backdrop.recordedSize = currentSize
                backdrop.recordedKey = invalidationKey
                backdrop.ready = true
                backdrop.recordCount += 1
            }
            drawLayer(backdrop.layer)
        }

@Composable
fun Modifier.glassBackdropEffect(
    backdrop: GlassBackdrop?,
    opacity: Float,
    blurRadius: Int,
    tint: Color,
    blurIndependentOfTint: Boolean = false,
): Modifier {
    val quality = LocalGlassQuality.current
    val alpha = if (LocalHighContrast.current) opacity.coerceIn(0.9f, 1f) else opacity.coerceIn(0f, 1f)
    val keepBlur = blurIndependentOfTint && blurRadius > 0
    val fallbackAlpha = if (keepBlur) alpha.coerceAtLeast(0.35f) else alpha
    // 轻量档必须在进入含新平台类型的绘制实现前返回，不能只关闭背景采样。
    if (Build.VERSION.SDK_INT < 31 || quality == GlassQuality.LOW || backdrop == null) {
        return drawWithCache {
            val highlightBrush = createGlassHighlightBrush(fallbackAlpha)
            onDrawWithContent {
                drawGlassTint(tint, fallbackAlpha, blurred = false, highlightBrush = highlightBrush)
                drawContent()
            }
        }
    }
    return with(GlassBackdropApi31) {
        effect(backdrop, alpha, if (keepBlur) 1f else alpha, fallbackAlpha, blurRadius, tint, quality)
    }
}

@RequiresApi(31)
private object GlassBackdropApi31 {
    @DoNotInline
    @Composable
    fun Modifier.effect(
        backdrop: GlassBackdrop,
        tintAlpha: Float,
        backdropAlpha: Float,
        fallbackAlpha: Float,
        blurRadius: Int,
        tint: Color,
        quality: GlassQuality,
    ): Modifier {
        val blurLayer = rememberGraphicsLayer()
        var position by remember { mutableStateOf(Offset.Zero) }
        val radius = with(LocalDensity.current) { blurRadius.coerceIn(0, 40).dp.toPx() }
        val downsample = if (radius > 0f) BLUR_DOWNSAMPLE else 1f
        val scaledRadius = radius * downsample
        val gaussian = remember(scaledRadius) {
            try {
                if (scaledRadius > 0f) RenderEffect.createBlurEffect(scaledRadius, scaledRadius, Shader.TileMode.CLAMP) else null
            } catch (_: RuntimeException) {
                null
            }
        }
        val lensStrengthPx = with(LocalDensity.current) { 5.dp.toPx() * downsample }
        val effects = remember(gaussian, quality, lensStrengthPx) {
            SizedGlassEffect { size ->
                if (Build.VERSION.SDK_INT >= 33 && quality != GlassQuality.BLUR) {
                    LiquidGlassApi33.createEffect(gaussian, size, lensStrengthPx) ?: gaussian?.asComposeRenderEffect()
                } else gaussian?.asComposeRenderEffect()
            }
        }
        return onGloballyPositioned { position = it.positionInRoot() }.drawWithCache {
            val inset = ceil(scaledRadius * 2f).toInt()
            val scaledWidth = ceil(size.width * downsample).toInt().coerceAtLeast(1)
            val scaledHeight = ceil(size.height * downsample).toInt().coerceAtLeast(1)
            val layerSize = IntSize(scaledWidth + inset * 2, scaledHeight + inset * 2)
            blurLayer.renderEffect = effects.forSize(layerSize)
            val blurredHighlightBrush = createGlassHighlightBrush(tintAlpha)
            val fallbackHighlightBrush = createGlassHighlightBrush(fallbackAlpha)
            onDrawWithContent {
                if (backdropAlpha > 0f) {
                    val canBlur = backdrop.ready && (blurLayer.renderEffect != null || radius == 0f)
                    if (canBlur) {
                        blurLayer.record(size = layerSize) {
                            translate(inset.toFloat(), inset.toFloat()) {
                                scale(downsample, downsample, Offset.Zero) {
                                    translate(backdrop.position.x - position.x, backdrop.position.y - position.y) {
                                        drawLayer(backdrop.layer)
                                    }
                                }
                            }
                        }
                        blurLayer.alpha = backdropAlpha
                        val invScale = 1f / downsample
                        translate(-inset * invScale, -inset * invScale) {
                            scale(invScale, invScale, Offset.Zero) {
                                drawLayer(blurLayer)
                            }
                        }
                    }
                    drawGlassTint(
                        tint = tint,
                        alpha = if (canBlur) tintAlpha else fallbackAlpha,
                        blurred = canBlur,
                        highlightBrush = if (canBlur) blurredHighlightBrush else fallbackHighlightBrush,
                    )
                }
                drawContent()
            }
        }
    }
}

// Cache one size per surface. Changing tint or position should not compile another shader.
internal class SizedGlassEffect(private val build: (IntSize) -> androidx.compose.ui.graphics.RenderEffect?) {
    private var previousSize: IntSize? = null
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun forSize(size: IntSize): androidx.compose.ui.graphics.RenderEffect? {
        if (previousSize != size) {
            effect = build(size)
            previousSize = size
        }
        return effect
    }
}

private fun createGlassHighlightBrush(alpha: Float): Brush? =
    if (alpha <= 0f) null
    else Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.24f * alpha),
            Color.Transparent,
            Color.White.copy(alpha = 0.08f * alpha),
        ),
    )

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassTint(
    tint: Color,
    alpha: Float,
    blurred: Boolean,
    highlightBrush: Brush?,
) {
    if (alpha <= 0f) return
    drawRect(tint.copy(alpha = alpha * if (blurred) 0.38f else 0.78f))
    if (highlightBrush != null) {
        drawRect(highlightBrush)
    }
}

// RuntimeShader 类型只存在于 Android 13+；Android 12 的高斯路径不应解析它。
@RequiresApi(33)
internal object LiquidGlassApi33 {
    @DoNotInline
    fun createEffect(gaussian: RenderEffect?, size: IntSize, strength: Float): androidx.compose.ui.graphics.RenderEffect? =
        try {
            val shader = RuntimeShader(SHADER)
            shader.setFloatUniform("resolution", size.width.toFloat(), size.height.toFloat())
            shader.setFloatUniform("strength", strength)
            val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
            (if (gaussian != null) RenderEffect.createChainEffect(lens, gaussian) else lens).asComposeRenderEffect()
        } catch (_: RuntimeException) {
            // 驱动拒绝着色器时保留高斯/半透明回退，避免已保存的外观导致启动循环闪退。
            null
        }

    private val SHADER = """
    uniform shader content;
    uniform float2 resolution;
    uniform float strength;
    half4 main(float2 p) {
        float2 q = (p / resolution - 0.5) * 2.0;
        float edge = pow(clamp(max(abs(q.x), abs(q.y)), 0.0, 1.0), 4.0);
        return content.eval(p - q * edge * strength);
    }
""".trimIndent()
}
