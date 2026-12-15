package com.animeow.app.ui.agent

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.animeow.app.data.agent.llm.AgentAppearance
import com.animeow.app.data.agent.llm.AgentVisualStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAppearanceTest {
    @Test fun wallpaperAndChromeFollowAppUnlessAnAssistantPaletteIsSelected() {
        val host = AgentPageColors(Color.Transparent, Color.Red)
        for (style in AgentVisualStyle.entries) {
            val tokens = agentVisualPalette(style, darkColorScheme(), false, false, false)
            val local = AgentPageColors(tokens.colors.background, tokens.colors.surface)
            assertEquals(if (style == AgentVisualStyle.FOLLOW_APP) host else local, tokens.pageColors(host))
            assertEquals(local, tokens.pageColors(null))
        }
    }

    @Test
    fun oldOrUnknownStyleUsesDefaults() {
        assertEquals(AgentAppearance(), AgentAppearance.read(mutablePreferencesOf()))
        val prefs = mutablePreferencesOf(stringPreferencesKey("visualStyle") to "FUTURE")
        assertEquals(AgentAppearance(), AgentAppearance.read(prefs))
    }

    @Test
    fun allStylesAndReadingOptionsRoundTrip() {
        val prefs = mutablePreferencesOf()
        for (style in AgentVisualStyle.entries) {
            val appearance = AgentAppearance(style, showTurnUsageChip = true, roleplayThreeTrackLayout = false)
            AgentAppearance.write(prefs, appearance)
            assertEquals(appearance, AgentAppearance.read(prefs))
        }
    }

    @Test
    fun palettesKeepReadableTextAndDisableGlassAtReducedQuality() {
        for (app in listOf(lightColorScheme(), darkColorScheme())) {
            for (style in AgentVisualStyle.entries) {
                for (highContrast in listOf(false, true)) {
                    val tokens = agentVisualPalette(style, app, highContrast, glassAllowed = false, motion = false)
                    assertFalse(tokens.glass)
                    assertFalse(tokens.motion)
                    assertTrue(tokens.edge.alpha >= 0.55f)
                    assertTrue(contrast(tokens.colors.onSurface, tokens.colors.surface) >= 4.5f)
                    assertTrue(contrast(tokens.colors.onSurface, tokens.userBubble) >= 4.5f)
                    if (style == AgentVisualStyle.FOLLOW_APP) assertEquals(app, tokens.colors)
                }
            }
        }
    }

    private fun contrast(first: Color, second: Color): Float {
        val light = maxOf(first.luminance(), second.luminance())
        val dark = minOf(first.luminance(), second.luminance())
        return (light + 0.05f) / (dark + 0.05f)
    }
}
