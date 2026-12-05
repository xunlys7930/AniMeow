package com.animeow.app.ui.theme

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animeow.app.ui.components.LocalActionFeedback
import com.animeow.app.ui.games.CollectionTypeTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class AniMeowThemePreviewTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aniMeowThemeRendersSafelyInInspectionModeAndSupportsTabPreviewInteraction() {
        var feedbackTriggered = false
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                AniMeowTheme(
                    settings = AppearanceSettings(
                        themeMode = ThemeMode.LIGHT,
                        useDynamicColor = true,
                        soundFeedback = true,
                        hapticFeedback = true,
                        appFontChoice = AppFontChoice.CUSTOM,
                        customFontId = "nonexistent_preview_font",
                        glassQuality = GlassQuality.ADAPTIVE,
                    ),
                ) {
                    val feedback = LocalActionFeedback.current
                    Surface(color = MaterialTheme.colorScheme.background) {
                        var selected by remember { mutableStateOf("anime") }
                        CollectionTypeTabs(
                            selected = selected,
                            onSelected = {
                                feedback.selection()
                                feedbackTriggered = true
                                selected = it
                            },
                            visible = setOf("anime", "book", "game", "audio"),
                        )
                    }
                }
            }
        }

        listOf("总览", "动画", "书籍", "游戏", "音声").forEach { label ->
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithText("动画").assertIsSelected()

        compose.onNodeWithText("书籍").performClick()
        compose.waitForIdle()

        assertTrue(feedbackTriggered)
        compose.onNodeWithText("书籍").assertIsSelected()
    }

    @Test
    fun aniMeowThemePreservesRuntimePaletteOutsideInspectionMode() {
        var inPreview = true
        var observedPrimary: Color? = null
        var observedGlassQuality: GlassQuality? = null
        val expectedScheme = styleColorScheme(appStyle = AppStyle.MIUIX, isDark = false)

        compose.setContent {
            AniMeowTheme(
                settings = AppearanceSettings(
                    appStyle = AppStyle.MIUIX,
                    themeMode = ThemeMode.LIGHT,
                    useDynamicColor = false,
                    glassQuality = GlassQuality.ADAPTIVE,
                ),
            ) {
                inPreview = LocalInspectionMode.current
                observedPrimary = MaterialTheme.colorScheme.primary
                observedGlassQuality = LocalGlassQuality.current
                Text("运行时主题校验")
            }
        }

        compose.onNodeWithText("运行时主题校验").assertIsDisplayed()
        assertFalse(inPreview)
        assertEquals(expectedScheme.primary, observedPrimary)
        assertEquals(GlassQuality.LIQUID, observedGlassQuality)
    }
}
