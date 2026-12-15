package com.animeow.app.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val LocalAppStyle = staticCompositionLocalOf { AppStyle.MIUIX }
val LocalMotionLevel = staticCompositionLocalOf { MotionLevel.FULL }
val LocalContentDensity = staticCompositionLocalOf { ContentDensity.COMFORTABLE }
val LocalDetailLayout = staticCompositionLocalOf { DetailLayout.CLASSIC }
val LocalDetailProgressMode = staticCompositionLocalOf { DetailProgressMode.SEPARATE }
val LocalGlassQuality = staticCompositionLocalOf { GlassQuality.ADAPTIVE }
val LocalHighContrast = staticCompositionLocalOf { false }
val LocalIndependentThemeColor = staticCompositionLocalOf<Color?> { null }
internal val LocalThemePowerSave = staticCompositionLocalOf { false }
internal val LocalHasCustomAccent = staticCompositionLocalOf { false }
val LocalAccentColorScheme = staticCompositionLocalOf { lightColorScheme() }
private val LocalSystemFontScale = staticCompositionLocalOf<Float?> { null }

@Composable
fun AniMeowTheme(
    settings: AppearanceSettings,
    content: @Composable () -> Unit,
) {
    val systemIsDark = androidx.compose.foundation.isSystemInDarkTheme()
    val isDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemIsDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val inPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val iconSystemAnimations = com.animeow.app.ui.icons.rememberIconSystemAnimationsEnabled()
    val powerManager = remember(context, inPreview) {
        if (inPreview) null else context.getSystemService(android.os.PowerManager::class.java)
    }
    var powerSave by remember(context, inPreview) { mutableStateOf(powerManager?.isPowerSaveMode == true) }
    DisposableEffect(context, powerManager, inPreview) {
        if (inPreview) return@DisposableEffect onDispose {}
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                powerSave = powerManager?.isPowerSaveMode == true
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver,
            android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    val appFont = rememberAppFont(settings)
    val systemDensity = LocalDensity.current
    // Nested previews use their own app scale against the original system scale.
    val systemFontScale = LocalSystemFontScale.current ?: systemDensity.fontScale
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val baseColorScheme = remember(context, configuration, inPreview, isDark, settings.appStyle, settings.useDynamicColor) {
        when {
            !inPreview && settings.useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            else -> styleColorScheme(appStyle = settings.appStyle, isDark = isDark)
        }
    }
    val bgColorScheme = remember(baseColorScheme, settings.backgroundColor) {
        settings.backgroundColor?.let { raw ->
            applyCustomBackgroundColor(baseColorScheme, Color(raw.toInt()))
        } ?: baseColorScheme
    }
    val accentColorScheme = remember(bgColorScheme, settings.accentColor, settings.useDynamicColor, isDark) {
        settings.accentColor?.takeUnless { settings.useDynamicColor }?.let { raw ->
            applyAccent(bgColorScheme, Color(raw.toInt()), isDark)
        } ?: bgColorScheme
    }
    val selectedColorScheme = remember(bgColorScheme, accentColorScheme, settings.themeColor, settings.backgroundColor, isDark) {
        settings.themeColor?.let { raw ->
            applyIndependentTheme(bgColorScheme, Color(raw.toInt()), isDark, preserveBackground = settings.backgroundColor != null)
        } ?: accentColorScheme
    }
    val colorScheme = remember(selectedColorScheme, settings.highContrast) {
        if (settings.highContrast) selectedColorScheme.copy(
            onSurfaceVariant = selectedColorScheme.onSurface, outline = selectedColorScheme.onSurface.copy(alpha = 0.72f),
        ) else selectedColorScheme
    }
    val glassQuality = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        // RenderEffect/模糊是 Android 12+ 的能力；旧系统整体退化为轻量半透明，
        // 避免任何玻璃触点在绘制期解析缺失的 android.graphics.RenderEffect 而闪退。
        GlassQuality.LOW
    } else if (settings.glassQuality == GlassQuality.ADAPTIVE) {
        val isLowRam = if (inPreview) false else context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
        if (isLowRam || powerSave) GlassQuality.LOW else GlassQuality.LIQUID
    } else settings.glassQuality

    CompositionLocalProvider(
        com.animeow.app.ui.icons.LocalIconSettings provides settings.icons,
        com.animeow.app.ui.icons.LocalIconSystemAnimationsEnabled provides iconSystemAnimations,
        LocalAppStyle provides settings.appStyle,
        LocalMotionLevel provides (if (iconSystemAnimations) settings.motionLevel else MotionLevel.NONE),
        LocalContentDensity provides settings.contentDensity,
        LocalDetailLayout provides settings.detailLayout,
        LocalDetailProgressMode provides settings.detailProgressMode,
        LocalGlassQuality provides if (settings.highContrast) GlassQuality.LOW else glassQuality,
        LocalThemePowerSave provides powerSave,
        LocalHighContrast provides settings.highContrast,
        LocalIndependentThemeColor provides settings.themeColor?.let { Color(it) },
        LocalAccentColorScheme provides accentColorScheme,
        LocalHasCustomAccent provides (settings.accentColor != null && !settings.useDynamicColor),
        LocalSystemFontScale provides systemFontScale,
        LocalDensity provides Density(
            density = systemDensity.density,
            // App scaling is relative to the user's system accessibility font size.
            fontScale = combinedFontScale(systemFontScale, settings.fontScale),
        ),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = remember(settings.appStyle, settings.cornerScale) { styleShapes(settings.appStyle, settings.cornerScale) },
            typography = remember(settings.appStyle, appFont) { styleTypography(settings.appStyle).withAppFont(appFont) },
            content = {
                ProvideAccentPaint(settings, accentColorScheme.primary, accentColorScheme.tertiary, iconSystemAnimations) {
                    com.animeow.app.ui.components.ProvideActionFeedback(settings, content)
                }
            },
        )
    }
}

internal fun combinedFontScale(systemFontScale: Float, appFontScale: Float): Float =
    systemFontScale.coerceAtLeast(0.1f) * appFontScale.coerceIn(APP_FONT_SCALE_MIN, APP_FONT_SCALE_MAX)

internal fun applyAccent(base: ColorScheme, accent: Color, isDark: Boolean): ColorScheme {
    val readable = readableAccent(accent, base.surface)
    val onAccent = contrastingText(readable)
    val container = blend(readable, base.surface, if (isDark) 0.68f else 0.78f)
    val onContainer = contrastingText(container)
    val secondary = readableAccent(blend(accent, base.secondary, 0.42f), base.surface)
    val onSecondary = contrastingText(secondary)
    val secondaryContainer = blend(readable, base.surfaceContainer, if (isDark) 0.76f else 0.85f)
    val onSecondaryContainer = contrastingText(secondaryContainer)
    val tertiary = readableAccent(blend(accent, base.tertiary, 0.36f), base.surface)
    val onTertiary = contrastingText(tertiary)
    val tertiaryContainer = blend(tertiary, base.surfaceContainer, if (isDark) 0.76f else 0.85f)
    val onTertiaryContainer = contrastingText(tertiaryContainer)
    return base.copy(
        primary = readable,
        onPrimary = onAccent,
        primaryContainer = container,
        onPrimaryContainer = onContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        surfaceTint = readable,
    )
}

internal fun applyCustomBackgroundColor(base: ColorScheme, customBackground: Color): ColorScheme {
    val isDark = customBackground.luminance() < 0.5f
    val onBg = contrastingText(customBackground)
    val containerStep = if (isDark) Color.White else Color.Black
    val surface = blend(customBackground, containerStep, 0.04f)
    val onSurface = contrastingText(surface)
    val surfaceVariant = blend(customBackground, containerStep, 0.10f)
    val onSurfaceVariant = blend(onSurface, customBackground, 0.35f)
    return base.copy(
        background = customBackground,
        onBackground = onBg,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceContainerLowest = blend(customBackground, containerStep, 0.015f),
        surfaceContainerLow = blend(customBackground, containerStep, 0.035f),
        surfaceContainer = blend(customBackground, containerStep, 0.07f),
        surfaceContainerHigh = blend(customBackground, containerStep, 0.11f),
        surfaceContainerHighest = blend(customBackground, containerStep, 0.15f),
        outline = onBg.copy(alpha = 0.28f),
        outlineVariant = onBg.copy(alpha = 0.16f),
    )
}

/** Only an explicitly chosen theme tints surfaces; null keeps the previous appearance intact. */
private fun applyIndependentTheme(base: ColorScheme, seed: Color, isDark: Boolean, preserveBackground: Boolean = false): ColorScheme {
    fun tinted(color: Color, light: Float, dark: Float): Color {
        val neutral = (color.red + color.green + color.blue) / 3f
        return blend(seed, Color(neutral, neutral, neutral), 1f - if (isDark) dark else light)
    }
    val surfaces = base.copy(
        background = if (preserveBackground) base.background else tinted(base.background, 0.035f, 0.06f),
        surface = tinted(base.surface, 0.02f, 0.045f),
        surfaceVariant = tinted(base.surfaceVariant, 0.10f, 0.10f),
        surfaceContainerLowest = tinted(base.surfaceContainerLowest, 0.01f, 0.025f),
        surfaceContainerLow = tinted(base.surfaceContainerLow, 0.025f, 0.04f),
        surfaceContainer = tinted(base.surfaceContainer, 0.045f, 0.06f),
        surfaceContainerHigh = tinted(base.surfaceContainerHigh, 0.06f, 0.08f),
        surfaceContainerHighest = tinted(base.surfaceContainerHighest, 0.08f, 0.10f),
    )
    return applyAccent(surfaces, seed, isDark).let { it.copy(surfaceTint = it.primary) }
}

internal fun contrastingText(color: Color): Color = if ((color.luminance() + 0.05f) / 0.05f >= 1.05f / (color.luminance() + 0.05f)) Color.Black else Color.White

internal fun readableAccent(accent: Color, background: Color): Color {
    fun contrast(a: Color, b: Color): Float = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
    val target = contrastingText(background)
    for (step in 0..20) {
        val candidate = blend(accent, target, step / 20f)
        if (contrast(candidate, background) >= 4.5f) return candidate
    }
    return target
}

private fun blend(foreground: Color, background: Color, backgroundWeight: Float): Color {
    val weight = backgroundWeight.coerceIn(0f, 1f)
    return Color(
        red = foreground.red * (1 - weight) + background.red * weight,
        green = foreground.green * (1 - weight) + background.green * weight,
        blue = foreground.blue * (1 - weight) + background.blue * weight,
        alpha = 1f,
    )
}

internal fun styleColorScheme(
    appStyle: AppStyle,
    isDark: Boolean,
): ColorScheme = when (appStyle) {
    AppStyle.MIUIX -> if (isDark) MiuixDarkColors else MiuixLightColors
    AppStyle.ANIME_DYNAMIC -> if (isDark) AnimeDarkColors else AnimeLightColors
    AppStyle.CYBER_GLASS -> if (isDark) CyberDarkColors else CyberLightColors
    AppStyle.RETRO_PIXEL -> if (isDark) PixelDarkColors else PixelLightColors
}

private fun styleShapes(appStyle: AppStyle, scale: Float): Shapes = when (appStyle) {
    AppStyle.MIUIX -> Shapes(
        extraSmall = RoundedCornerShape(10.dp * scale),
        small = RoundedCornerShape(14.dp * scale),
        medium = RoundedCornerShape(20.dp * scale),
        large = RoundedCornerShape(26.dp * scale),
        extraLarge = RoundedCornerShape(32.dp * scale),
    )
    AppStyle.ANIME_DYNAMIC -> Shapes(
        extraSmall = RoundedCornerShape(12.dp * scale),
        small = RoundedCornerShape(18.dp * scale),
        medium = RoundedCornerShape(24.dp * scale),
        large = RoundedCornerShape(30.dp * scale),
        extraLarge = RoundedCornerShape(36.dp * scale),
    )
    AppStyle.CYBER_GLASS -> Shapes(
        extraSmall = RoundedCornerShape(8.dp * scale),
        small = RoundedCornerShape(12.dp * scale),
        medium = RoundedCornerShape(18.dp * scale),
        large = RoundedCornerShape(22.dp * scale),
        extraLarge = RoundedCornerShape(26.dp * scale),
    )
    AppStyle.RETRO_PIXEL -> Shapes(
        extraSmall = RoundedCornerShape(1.dp * scale),
        small = RoundedCornerShape(2.dp * scale),
        medium = RoundedCornerShape(3.dp * scale),
        large = RoundedCornerShape(4.dp * scale),
        extraLarge = RoundedCornerShape(5.dp * scale),
    )
}

val TextStyle.tabularNumbers: TextStyle
    get() = copy(fontFeatureSettings = "tnum")

internal fun styleTypography(appStyle: AppStyle): Typography {
    val base = Typography().let { t ->
        t.copy(
            titleLarge = t.titleLarge.copy(fontSize = 21.sp, lineHeight = 28.sp),
            titleMedium = t.titleMedium.copy(fontSize = 16.sp, lineHeight = 23.sp),
            titleSmall = t.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
            bodyLarge = t.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = t.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
            bodySmall = t.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
        )
    }
    return when (appStyle) {
        AppStyle.MIUIX -> base.copy(
            headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        AppStyle.ANIME_DYNAMIC -> base.copy(
            headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 0.3.sp),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 0.2.sp),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
            labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.35.sp),
        )
        AppStyle.CYBER_GLASS -> base.copy(
            headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 1.1.sp),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.9.sp),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.7.sp),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.55.sp),
            labelLarge = base.labelLarge.copy(letterSpacing = 0.8.sp),
        )
        AppStyle.RETRO_PIXEL -> base.copy(
            displayLarge = base.displayLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
            headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp),
            titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            titleMedium = base.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            bodyLarge = base.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            bodyMedium = base.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            labelLarge = base.labelLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
        )
    }
}

private val MiuixLightColors = lightColorScheme(
    primary = Color(0xFF246CEB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE8FF),
    onPrimaryContainer = Color(0xFF0A2B66),
    secondary = Color(0xFF3E6298),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2ECF8),
    onSecondaryContainer = Color(0xFF152C4C),
    tertiary = Color(0xFF137A7F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD3F1F2),
    onTertiaryContainer = Color(0xFF06373A),
    background = Color(0xFFF5F7FB),
    onBackground = Color(0xFF141820),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141820),
    surfaceVariant = Color(0xFFE8EDF6),
    onSurfaceVariant = Color(0xFF444C5C),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFD),
    surfaceContainer = Color(0xFFF0F4FA),
    surfaceContainerHigh = Color(0xFFE7EDF6),
    surfaceContainerHighest = Color(0xFFDDE5F1),
    outline = Color(0xFFC5CFE0),
    outlineVariant = Color(0xFFDDE4F0),
    surfaceTint = Color(0xFF246CEB),
    inverseSurface = Color(0xFF212631),
    inverseOnSurface = Color(0xFFF2F5FA),
    inversePrimary = Color(0xFF8DB5FF),
)

private val MiuixDarkColors = darkColorScheme(
    primary = Color(0xFF8DB5FF),
    onPrimary = Color(0xFF062D67),
    primaryContainer = Color(0xFF214882),
    onPrimaryContainer = Color(0xFFDCE8FF),
    secondary = Color(0xFF9FBCE6),
    onSecondary = Color(0xFF0E2647),
    secondaryContainer = Color(0xFF25354C),
    onSecondaryContainer = Color(0xFFDCE8FA),
    tertiary = Color(0xFF7FD5D9),
    onTertiary = Color(0xFF043437),
    tertiaryContainer = Color(0xFF164A4D),
    onTertiaryContainer = Color(0xFFD3F1F2),
    background = Color(0xFF0E1117),
    onBackground = Color(0xFFE8ECF4),
    surface = Color(0xFF161B24),
    onSurface = Color(0xFFE8ECF4),
    surfaceVariant = Color(0xFF242C3A),
    onSurfaceVariant = Color(0xFFB8C3D4),
    surfaceContainerLowest = Color(0xFF0B0E14),
    surfaceContainerLow = Color(0xFF141922),
    surfaceContainer = Color(0xFF1B212D),
    surfaceContainerHigh = Color(0xFF232B3A),
    surfaceContainerHighest = Color(0xFF2C3647),
    outline = Color(0xFF475266),
    outlineVariant = Color(0xFF2E3747),
    surfaceTint = Color(0xFF8DB5FF),
    inverseSurface = Color(0xFFE8ECF4),
    inverseOnSurface = Color(0xFF1B212D),
    inversePrimary = Color(0xFF246CEB),
)

private val AnimeLightColors = lightColorScheme(
    primary = Color(0xFF8A4FD0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF0DBFF),
    onPrimaryContainer = Color(0xFF321052),
    secondary = Color(0xFFB43F76),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBE2EE),
    onSecondaryContainer = Color(0xFF47112B),
    tertiary = Color(0xFF4F5FC8),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0E5FF),
    onTertiaryContainer = Color(0xFF121C58),
    background = Color(0xFFFDF7FA),
    onBackground = Color(0xFF1E1621),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1E1621),
    surfaceVariant = Color(0xFFF3E9F1),
    onSurfaceVariant = Color(0xFF524354),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBF3F8),
    surfaceContainer = Color(0xFFF6ECF4),
    surfaceContainerHigh = Color(0xFFEFE3ED),
    surfaceContainerHighest = Color(0xFFE8D9E6),
    outline = Color(0xFFD9C6D6),
    outlineVariant = Color(0xFFEBDEE9),
    surfaceTint = Color(0xFF8A4FD0),
    inverseSurface = Color(0xFF2D2331),
    inverseOnSurface = Color(0xFFFAF1F7),
    inversePrimary = Color(0xFFD2A8FF),
)

private val AnimeDarkColors = darkColorScheme(
    primary = Color(0xFFD2A8FF),
    onPrimary = Color(0xFF421267),
    primaryContainer = Color(0xFF60328A),
    onPrimaryContainer = Color(0xFFF0DBFF),
    secondary = Color(0xFFF59BC1),
    onSecondary = Color(0xFF541432),
    secondaryContainer = Color(0xFF522742),
    onSecondaryContainer = Color(0xFFFBE2EE),
    tertiary = Color(0xFFB4C0FF),
    onTertiary = Color(0xFF1B276B),
    tertiaryContainer = Color(0xFF323E85),
    onTertiaryContainer = Color(0xFFE0E5FF),
    background = Color(0xFF140F17),
    onBackground = Color(0xFFF2EAF4),
    surface = Color(0xFF1D1621),
    onSurface = Color(0xFFF2EAF4),
    surfaceVariant = Color(0xFF302435),
    onSurfaceVariant = Color(0xFFCEBED3),
    surfaceContainerLowest = Color(0xFF0F0B12),
    surfaceContainerLow = Color(0xFF1A141E),
    surfaceContainer = Color(0xFF221A27),
    surfaceContainerHigh = Color(0xFF2B2231),
    surfaceContainerHighest = Color(0xFF362B3D),
    outline = Color(0xFF594761),
    outlineVariant = Color(0xFF3C2F42),
    surfaceTint = Color(0xFFD2A8FF),
    inverseSurface = Color(0xFFF2EAF4),
    inverseOnSurface = Color(0xFF221A27),
    inversePrimary = Color(0xFF8A4FD0),
)

private val CyberLightColors = lightColorScheme(
    primary = Color(0xFF006C8A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBDE9FF),
    onPrimaryContainer = Color(0xFF001F2A),
    secondary = Color(0xFF34627A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8ECF7),
    onSecondaryContainer = Color(0xFF0E2D3D),
    tertiary = Color(0xFF1F6B5C),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCDEEE6),
    onTertiaryContainer = Color(0xFF063028),
    background = Color(0xFFF2F7FA),
    onBackground = Color(0xFF101B21),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF101B21),
    surfaceVariant = Color(0xFFE1ECF2),
    onSurfaceVariant = Color(0xFF3B4D59),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5FAFC),
    surfaceContainer = Color(0xFFECF3F7),
    surfaceContainerHigh = Color(0xFFE2ECF2),
    surfaceContainerHighest = Color(0xFFD8E5ED),
    outline = Color(0xFFBDCDD8),
    outlineVariant = Color(0xFFD7E3EA),
    surfaceTint = Color(0xFF006C8A),
    inverseSurface = Color(0xFF1A2832),
    inverseOnSurface = Color(0xFFEEF6FA),
    inversePrimary = Color(0xFF64D8FF),
)

private val CyberDarkColors = darkColorScheme(
    primary = Color(0xFF64D8FF),
    onPrimary = Color(0xFF003546),
    primaryContainer = Color(0xFF004D63),
    onPrimaryContainer = Color(0xFFBDE9FF),
    secondary = Color(0xFF93C5DF),
    onSecondary = Color(0xFF0A2A3B),
    secondaryContainer = Color(0xFF1B3A4B),
    onSecondaryContainer = Color(0xFFD8ECF7),
    tertiary = Color(0xFF7ED8C5),
    onTertiary = Color(0xFF05332A),
    tertiaryContainer = Color(0xFF154E43),
    onTertiaryContainer = Color(0xFFCDEEE6),
    background = Color(0xFF080C12),
    onBackground = Color(0xFFE4EFF5),
    surface = Color(0xFF101720),
    onSurface = Color(0xFFE4EFF5),
    surfaceVariant = Color(0xFF1D2936),
    onSurfaceVariant = Color(0xFFB1C5D4),
    surfaceContainerLowest = Color(0xFF06090E),
    surfaceContainerLow = Color(0xFF0E141C),
    surfaceContainer = Color(0xFF141D28),
    surfaceContainerHigh = Color(0xFF1C2735),
    surfaceContainerHighest = Color(0xFF243242),
    outline = Color(0xFF384D62),
    outlineVariant = Color(0xFF233242),
    surfaceTint = Color(0xFF64D8FF),
    inverseSurface = Color(0xFFE4EFF5),
    inverseOnSurface = Color(0xFF141D28),
    inversePrimary = Color(0xFF006C8A),
)

private val PixelLightColors = lightColorScheme(
    primary = Color(0xFF526B2D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E7AC),
    onPrimaryContainer = Color(0xFF172000),
    secondary = Color(0xFF7B502C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3DEC8),
    onSecondaryContainer = Color(0xFF361F09),
    tertiary = Color(0xFF3C6A5B),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCBE8DD),
    onTertiaryContainer = Color(0xFF0B2E24),
    background = Color(0xFFF1F3DC),
    onBackground = Color(0xFF1C2012),
    surface = Color(0xFFF9FBEC),
    onSurface = Color(0xFF1C2012),
    surfaceVariant = Color(0xFFE2E7C5),
    onSurfaceVariant = Color(0xFF474E34),
    surfaceContainerLowest = Color(0xFFFCFDF4),
    surfaceContainerLow = Color(0xFFF4F6E2),
    surfaceContainer = Color(0xFFECEFD6),
    surfaceContainerHigh = Color(0xFFE4E8CA),
    surfaceContainerHighest = Color(0xFFDCE1BF),
    outline = Color(0xFFAAB480),
    outlineVariant = Color(0xFFCFD6B0),
    surfaceTint = Color(0xFF526B2D),
    inverseSurface = Color(0xFF2A301D),
    inverseOnSurface = Color(0xFFF2F5E0),
    inversePrimary = Color(0xFFB7D27B),
)

private val PixelDarkColors = darkColorScheme(
    primary = Color(0xFFB7D27B),
    onPrimary = Color(0xFF263600),
    primaryContainer = Color(0xFF3C500F),
    onPrimaryContainer = Color(0xFFD7E7AC),
    secondary = Color(0xFFE5B489),
    onSecondary = Color(0xFF452408),
    secondaryContainer = Color(0xFF5C3819),
    onSecondaryContainer = Color(0xFFF3DEC8),
    tertiary = Color(0xFF94CFB9),
    onTertiary = Color(0xFF083529),
    tertiaryContainer = Color(0xFF1E4E40),
    onTertiaryContainer = Color(0xFFCBE8DD),
    background = Color(0xFF13170D),
    onBackground = Color(0xFFE6ECD6),
    surface = Color(0xFF1B2113),
    onSurface = Color(0xFFE6ECD6),
    surfaceVariant = Color(0xFF2C3520),
    onSurfaceVariant = Color(0xFFBCC6A1),
    surfaceContainerLowest = Color(0xFF0F120A),
    surfaceContainerLow = Color(0xFF181D11),
    surfaceContainer = Color(0xFF202717),
    surfaceContainerHigh = Color(0xFF28301D),
    surfaceContainerHighest = Color(0xFF313B24),
    outline = Color(0xFF596642),
    outlineVariant = Color(0xFF3A4429),
    surfaceTint = Color(0xFFB7D27B),
    inverseSurface = Color(0xFFE6ECD6),
    inverseOnSurface = Color(0xFF202717),
    inversePrimary = Color(0xFF526B2D),
)
