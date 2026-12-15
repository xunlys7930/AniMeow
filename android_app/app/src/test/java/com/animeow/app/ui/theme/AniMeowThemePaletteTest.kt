package com.animeow.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AniMeowThemePaletteTest {

    private val defaultM3PurpleGreys = setOf(
        Color(0xFFE8DEF8),
        Color(0xFFF7F2FA),
        Color(0xFFF3EDF7),
        Color(0xFFECE6F0),
        Color(0xFFE6E0E9),
        Color(0xFF4A4458),
        Color(0xFFCCC2DC),
        Color(0xFF625B71),
        Color(0xFF7D5260),
        Color(0xFFEFB8C8),
    )

    private fun contrast(a: Color, b: Color): Float {
        val l1 = a.luminance()
        val l2 = b.luminance()
        return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
    }

    @Test
    fun allBuiltInSchemesEliminateM3DefaultPurpleAndKeepContrastAndContainerOrder() {
        for (style in AppStyle.entries) {
            for (isDark in listOf(false, true)) {
                val scheme = styleColorScheme(style, isDark)
                val allColors = listOf(
                    scheme.primary,
                    scheme.onPrimary,
                    scheme.primaryContainer,
                    scheme.onPrimaryContainer,
                    scheme.secondary,
                    scheme.onSecondary,
                    scheme.secondaryContainer,
                    scheme.onSecondaryContainer,
                    scheme.tertiary,
                    scheme.onTertiary,
                    scheme.tertiaryContainer,
                    scheme.onTertiaryContainer,
                    scheme.background,
                    scheme.onBackground,
                    scheme.surface,
                    scheme.onSurface,
                    scheme.surfaceVariant,
                    scheme.onSurfaceVariant,
                    scheme.surfaceContainerLowest,
                    scheme.surfaceContainerLow,
                    scheme.surfaceContainer,
                    scheme.surfaceContainerHigh,
                    scheme.surfaceContainerHighest,
                    scheme.outline,
                    scheme.outlineVariant,
                )
                for (color in allColors) {
                    assertFalse(
                        "Default M3 purple-grey leaked in $style (dark=$isDark): $color",
                        color in defaultM3PurpleGreys,
                    )
                }

                val containers = listOf(
                    scheme.surfaceContainerLowest.luminance(),
                    scheme.surfaceContainerLow.luminance(),
                    scheme.surfaceContainer.luminance(),
                    scheme.surfaceContainerHigh.luminance(),
                    scheme.surfaceContainerHighest.luminance(),
                )
                for (i in 0 until containers.lastIndex) {
                    if (isDark) {
                        assertTrue(
                            "Dark container luminance should increase at $i in $style: $containers",
                            containers[i] < containers[i + 1],
                        )
                    } else {
                        assertTrue(
                            "Light container luminance should decrease at $i in $style: $containers",
                            containers[i] > containers[i + 1],
                        )
                    }
                }

                val pairs = listOf(
                    "onPrimary/primary" to (scheme.onPrimary to scheme.primary),
                    "onPrimaryContainer/primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
                    "onSecondary/secondary" to (scheme.onSecondary to scheme.secondary),
                    "onSecondaryContainer/secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
                    "onTertiary/tertiary" to (scheme.onTertiary to scheme.tertiary),
                    "onTertiaryContainer/tertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
                    "onBackground/background" to (scheme.onBackground to scheme.background),
                    "onSurface/surface" to (scheme.onSurface to scheme.surface),
                    "onSurfaceVariant/surfaceVariant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
                )
                for ((name, pair) in pairs) {
                    val ratio = contrast(pair.first, pair.second)
                    assertTrue(
                        "Contrast < 4.5 for $name in $style (dark=$isDark): $ratio",
                        ratio >= 4.5f,
                    )
                }
            }
        }
    }

    @Test
    fun applyAccentDerivesSecondaryAndTertiaryContainersWithoutPurpleLeak() {
        for (isDark in listOf(false, true)) {
            val base = styleColorScheme(AppStyle.MIUIX, isDark)
            val accented = applyAccent(base, Color(0xFF0E9F6E), isDark)

            assertFalse(accented.secondaryContainer in defaultM3PurpleGreys)
            assertFalse(accented.tertiaryContainer in defaultM3PurpleGreys)
            assertEquals(accented.primary, accented.surfaceTint)
            assertTrue(contrast(accented.onSecondaryContainer, accented.secondaryContainer) >= 4.5f)
            assertTrue(contrast(accented.onTertiaryContainer, accented.tertiaryContainer) >= 4.5f)
        }
    }

    @Test
    fun typographyUsesChineseLineHeightsAndTabularNumbersExtension() {
        val typography = styleTypography(AppStyle.MIUIX)
        assertTrue(typography.bodyMedium.lineHeight > typography.bodyMedium.fontSize)
        assertTrue(typography.titleLarge.lineHeight > typography.titleLarge.fontSize)

        val tnum = TextStyle.Default.tabularNumbers
        assertEquals("tnum", tnum.fontFeatureSettings)
    }

    @Test
    fun ratingIconStylesKeepAllStorageKeysAndFallbackCompatibility() {
        val expectedKeys = listOf(
            "paw",
            "cat",
            "star",
            "glowing_star",
            "heart",
            "fire",
            "diamond",
            "sparkles",
            "thumbs_up",
            "clover",
            "blossom",
            "trophy",
            "none",
        )
        assertEquals(expectedKeys, RatingIconStyle.entries.map { it.storageKey })
        assertEquals(RatingIconStyle.TROPHY, RatingIconStyle.fromStorage("trophy"))
        assertEquals(RatingIconStyle.NONE, RatingIconStyle.fromStorage("unknown"))
        assertEquals(RatingIconStyle.NONE, RatingIconStyle.fromStorage(null))
        assertEquals(RatingIconStyle.NONE, AppearanceSettings().ratingIconStyle)
    }
}
