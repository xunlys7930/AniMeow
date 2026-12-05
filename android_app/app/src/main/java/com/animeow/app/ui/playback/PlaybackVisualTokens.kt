package com.animeow.app.ui.playback

import android.app.ActivityManager
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.animeow.app.data.playback.PlaybackVisualStyle
import com.animeow.app.ui.icons.LocalIconSystemAnimationsEnabled
import com.animeow.app.ui.theme.GlassQuality
import com.animeow.app.ui.theme.LocalAccentColorScheme
import com.animeow.app.ui.theme.LocalGlassQuality
import com.animeow.app.ui.theme.LocalHasCustomAccent
import com.animeow.app.ui.theme.LocalHighContrast
import com.animeow.app.ui.theme.LocalIndependentThemeColor
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.LocalThemePowerSave
import com.animeow.app.ui.theme.MotionLevel

internal data class PlaybackVisualTokens(
    val colors: ColorScheme,
    val card: RoundedCornerShape,
    val episode: RoundedCornerShape,
    val edge: Color,
    val progress: Brush,
    val drawer: Color,
    val posterAlpha: Float,
    val glass: Boolean,
) {
    val capsule get() = RoundedCornerShape(50)
}

internal val LocalPlaybackTokens = staticCompositionLocalOf<PlaybackVisualTokens?> { null }
@Composable
internal fun playbackTokens(style: PlaybackVisualStyle = PlaybackVisualStyle.AURORA) =
    LocalPlaybackTokens.current ?: rememberPlaybackTokens(style)

internal const val PlaybackTabularNumbers = "tnum"

@Composable
internal fun playbackMotionEnabled() =
    LocalMotionLevel.current == MotionLevel.FULL && LocalIconSystemAnimationsEnabled.current

internal fun playbackStyleAccent(style: PlaybackVisualStyle, dark: Boolean) = when (style) {
    PlaybackVisualStyle.AURORA -> Color(if (dark) 0xFF38BDF8 else 0xFF0284C7)
    PlaybackVisualStyle.CINEMA -> Color(if (dark) 0xFFE8A23E else 0xFFC45A28)
    PlaybackVisualStyle.PAPER -> Color(if (dark) 0xFF68B891 else 0xFF386B52)
}

@Composable
internal fun rememberPlaybackTokens(
    style: PlaybackVisualStyle,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    isDark: Boolean = colorScheme.onSurface.luminance() > colorScheme.surface.luminance(),
    glassQuality: GlassQuality = LocalGlassQuality.current,
    highContrast: Boolean = LocalHighContrast.current,
): PlaybackVisualTokens {
    val context = LocalContext.current
    val lowRam = remember(context) { context.getSystemService(ActivityManager::class.java).isLowRamDevice }
    val powerSave = LocalThemePowerSave.current
    val glass = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && glassQuality != GlassQuality.LOW &&
        !highContrast && !lowRam && !powerSave
    val custom = if (LocalHasCustomAccent.current) LocalAccentColorScheme.current.primary
        else LocalIndependentThemeColor.current?.let { colorScheme.primary }
    return remember(style, colorScheme, isDark, highContrast, glass, custom) {
        val accent = (if (style == PlaybackVisualStyle.AURORA) custom else null) ?: playbackStyleAccent(style, isDark)
        val aurora = style == PlaybackVisualStyle.AURORA
        val cinema = style == PlaybackVisualStyle.CINEMA
        val background = when (style) {
            PlaybackVisualStyle.AURORA -> Color(if (isDark) 0xFF0C1018 else 0xFFF3F6FB)
            PlaybackVisualStyle.CINEMA -> Color(if (isDark) 0xFF0B0C0F else 0xFFF4F3F0)
            PlaybackVisualStyle.PAPER -> Color(if (isDark) 0xFF151311 else 0xFFF5F1E8)
        }
        val surface = when (style) {
            PlaybackVisualStyle.AURORA -> Color(if (isDark) 0xFF141A26 else 0xFFFFFFFF)
            PlaybackVisualStyle.CINEMA -> Color(if (isDark) 0xFF14161B else 0xFFFCFBF9)
            PlaybackVisualStyle.PAPER -> Color(if (isDark) 0xFF1E1B18 else 0xFFFDFBF7)
        }
        val low = when (style) {
            PlaybackVisualStyle.AURORA -> Color(if (isDark) 0xFF1C2434 else 0xFFE9EFF8)
            PlaybackVisualStyle.CINEMA -> Color(if (isDark) 0xFF1C1F26 else 0xFFE9E6DF)
            PlaybackVisualStyle.PAPER -> Color(if (isDark) 0xFF282420 else 0xFFECE5D8)
        }
        val ink = if (isDark) Color(0xFFF3F6FC) else Color(0xFF171B24)
        val primary = lerp(accent, ink, if (highContrast) 0.65f else if (isDark) 0f else 0.25f)
        val edge = ink.copy(alpha = if (highContrast) 0.56f else if (cinema) 0.12f else if (aurora) 0.08f else 0.09f)
        val onPrimary = if (primary.luminance() > 0.179f) Color.Black else Color.White
        val accentContainer = lerp(surface, accent, if (isDark) 0.22f else 0.14f)
        val colors = colorScheme.copy(
            primary = primary, onPrimary = onPrimary,
            primaryContainer = accentContainer, onPrimaryContainer = ink,
            secondary = primary, onSecondary = onPrimary,
            secondaryContainer = accentContainer, onSecondaryContainer = ink,
            surfaceVariant = low,
            background = background,
            onBackground = ink,
            surface = surface,
            onSurface = ink,
            onSurfaceVariant = if (highContrast) ink else lerp(ink, surface, 0.28f),
            surfaceTint = Color.Transparent,
            surfaceContainer = low,
            surfaceContainerLow = low,
            surfaceContainerHigh = low,
            outline = ink.copy(alpha = if (highContrast) 0.72f else 0.48f),
            outlineVariant = edge,
        )
        val end = if (custom != null) lerp(accent, Color(if (isDark) 0xFF2DD4BF else 0xFF0D9488), 0.4f)
            else Color(if (isDark) 0xFF2DD4BF else 0xFF0D9488)
        PlaybackVisualTokens(
            colors, RoundedCornerShape((if (aurora) 16 else if (cinema) 12 else 18).dp),
            RoundedCornerShape((if (aurora) 12 else if (cinema) 8 else 14).dp),
            edge, if (aurora && !highContrast) Brush.horizontalGradient(listOf(accent, end)) else SolidColor(primary),
            if (!glass) Color(0xE6141822) else when (style) {
                PlaybackVisualStyle.AURORA -> Color(0xDB121620)
                PlaybackVisualStyle.CINEMA -> Color(0xEB0E1014)
                PlaybackVisualStyle.PAPER -> Color(0xE6191613)
            },
            if (highContrast) 0f else if (aurora) 0.24f else if (cinema) 0.12f else 0.18f,
            glass && aurora,
        )
    }
}


@Composable
internal fun PlaybackVisualTheme(style: PlaybackVisualStyle, content: @Composable () -> Unit) {
    val tokens = rememberPlaybackTokens(style)
    CompositionLocalProvider(LocalPlaybackTokens provides tokens) {
        MaterialTheme(colorScheme = tokens.colors, content = content)
    }
}
