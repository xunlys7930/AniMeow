package com.animeow.app.ui.agent

import android.app.ActivityManager
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.llm.AgentVisualStyle
import com.animeow.app.ui.playback.playbackMotionEnabled
import com.animeow.app.ui.theme.GlassQuality
import com.animeow.app.ui.theme.LocalGlassQuality
import com.animeow.app.ui.theme.LocalHighContrast
import com.animeow.app.ui.theme.LocalThemePowerSave

internal data class AgentPageColors(val background: Color, val topBar: Color)

internal val LocalAgentPageColors = androidx.compose.runtime.compositionLocalOf<AgentPageColors?> { null }

internal fun AgentVisualTokens.pageColors(host: AgentPageColors?): AgentPageColors =
    host?.takeIf { style == AgentVisualStyle.FOLLOW_APP }
        ?: AgentPageColors(colors.background, colors.surface)

@Composable
internal fun agentPageColors() = agentVisualTokens().pageColors(LocalAgentPageColors.current)

internal data class AgentVisualTokens(
    val style: AgentVisualStyle,
    val colors: ColorScheme,
    val userBubble: Color,
    val edge: Color,
    val narrationColor: Color,
    val dialogueStripeColor: Color,
    val thoughtSurfaceColor: Color,
    val thoughtBorderColor: Color,
    val glass: Boolean,
    val motion: Boolean,
)

private val LocalAgentVisualTokens = staticCompositionLocalOf<AgentVisualTokens?> { null }

@Composable
internal fun agentVisualTokens() =
    LocalAgentVisualTokens.current ?: rememberAgentVisualTokens(AgentVisualStyle.FOLLOW_APP)

@Composable
internal fun rememberAgentVisualTokens(
    style: AgentVisualStyle,
    colors: ColorScheme = MaterialTheme.colorScheme,
): AgentVisualTokens {
    val context = LocalContext.current
    val lowRam = remember(context) {
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: true
    }
    val highContrast = LocalHighContrast.current
    val glassAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        LocalGlassQuality.current != GlassQuality.LOW && !highContrast &&
        !LocalThemePowerSave.current && !lowRam
    val motion = playbackMotionEnabled()
    return remember(style, colors, highContrast, glassAllowed, motion) {
        agentVisualPalette(style, colors, highContrast, glassAllowed, motion)
    }
}

internal fun agentVisualPalette(
    style: AgentVisualStyle,
    app: ColorScheme,
    highContrast: Boolean,
    glassAllowed: Boolean,
    motion: Boolean,
): AgentVisualTokens {
    val dark = app.onSurface.luminance() > app.surface.luminance()
    fun tone(light: Long, night: Long) = Color(if (dark) night else light)
    val palette = when (style) {
        AgentVisualStyle.FOLLOW_APP -> null
        AgentVisualStyle.AURORA -> listOf(
            tone(0xFFF3F6FB, 0xFF0C1018), tone(0xFFFFFFFF, 0xFF141A26),
            tone(0xFFE9EFF8, 0xFF1C2434), tone(0xFF0284C7, 0xFF38BDF8),
            tone(0xFFDCEEFF, 0xFF16334A), tone(0xFFEEF2FF, 0xFF192236), Color(0xFF818CF8),
        )
        AgentVisualStyle.INK_STUDIO -> listOf(
            tone(0xFFF4F3F0, 0xFF0B0C0F), tone(0xFFFCFBF9, 0xFF13151A),
            tone(0xFFEAE7E1, 0xFF1B1E25), tone(0xFFC45A28, 0xFFE8A23E),
            tone(0xFFEAE4DA, 0xFF26231F), tone(0xFFF1ECE4, 0xFF1F1D19), Color(0xFFC9955A),
        )
        AgentVisualStyle.PAPER -> listOf(
            tone(0xFFF5F1E8, 0xFF151311), tone(0xFFFDFBF7, 0xFF1E1B18),
            tone(0xFFECE5D8, 0xFF282420), tone(0xFF386B52, 0xFF68B891),
            tone(0xFFDFECE5, 0xFF1E332A), tone(0xFFEDE8DC, 0xFF24201B), Color(0xFF9C8E7A),
        )
    }
    val ink = if (palette == null) app.onSurface else tone(0xFF171B24, 0xFFF3F6FC)
    val surface = palette?.get(1) ?: app.surface
    val accent = palette?.get(3)?.let { lerp(it, ink, if (highContrast) 0.65f else if (dark) 0f else 0.29f) }
        ?: app.primary
    val muted = if (highContrast) ink else lerp(ink, surface, 0.26f)
    val edge = ink.copy(alpha = if (!glassAllowed || highContrast) 0.56f else 0.10f)
    val colors = if (palette == null) app else app.copy(
        primary = accent,
        onPrimary = if (accent.luminance() > 0.179f) Color.Black else Color.White,
        primaryContainer = lerp(surface, accent, 0.16f),
        onPrimaryContainer = ink,
        background = palette[0], onBackground = ink,
        surface = surface, onSurface = ink, onSurfaceVariant = muted,
        surfaceTint = Color.Transparent,
        surfaceVariant = palette[2], surfaceContainerLow = surface,
        surfaceContainer = palette[2], surfaceContainerHigh = palette[2], outlineVariant = edge,
    )
    return AgentVisualTokens(
        style, colors, palette?.get(4) ?: lerp(surface, accent, 0.14f), edge,
        if (palette == null && !highContrast) app.onSurfaceVariant else muted, accent,
        palette?.get(5) ?: lerp(surface, app.tertiary, 0.14f), palette?.get(6) ?: app.tertiary,
        glassAllowed && style == AgentVisualStyle.AURORA, motion,
    )
}

@Composable
internal fun AgentVisualTheme(style: AgentVisualStyle, content: @Composable () -> Unit) {
    val tokens = rememberAgentVisualTokens(style)
    val shapes = MaterialTheme.shapes
    val radius = when (style) {
        AgentVisualStyle.FOLLOW_APP -> null
        AgentVisualStyle.AURORA -> 18.dp
        AgentVisualStyle.INK_STUDIO -> 14.dp
        AgentVisualStyle.PAPER -> 20.dp
    }
    CompositionLocalProvider(LocalAgentVisualTokens provides tokens) {
        MaterialTheme(
            colorScheme = tokens.colors,
            shapes = if (radius == null) shapes else shapes.copy(medium = RoundedCornerShape(radius)),
            content = content,
        )
    }
}
