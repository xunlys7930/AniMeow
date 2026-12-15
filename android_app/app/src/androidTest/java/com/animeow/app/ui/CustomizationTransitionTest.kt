package com.animeow.app.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.preferences.ConfigurationBundle
import com.animeow.app.data.preferences.ConfigurationProfileRepository
import com.animeow.app.ui.icons.IconSettings
import com.animeow.app.ui.icons.IconStyle
import com.animeow.app.ui.preferences.CustomizationScreen
import com.animeow.app.ui.preferences.CustomizationViewModel
import com.animeow.app.ui.theme.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CustomizationTransitionTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AniMeowApplication
    private var original: ConfigurationBundle? = null
    private val store = ViewModelStore()
    private lateinit var model: CustomizationViewModel
    private val starting = AppearanceSettings(frontendMode = FrontendMode.MODERN, frontendModeChoiceMade = true,
        themeMode = ThemeMode.LIGHT, useDynamicColor = false, accentColor = 0xFF7362AC, cornerScale = 0.8f,
        motionLevel = MotionLevel.NONE, icons = IconSettings(style = IconStyle.DUO, animated = false))

    private fun start() {
        runBlocking {
            original = ConfigurationProfileRepository(app).snapshotCurrent()
            AppearancePreferences(app).restore(starting)
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[CustomizationViewModel::class.java]
        }
        compose.setContent {
            val settings by model.settings.collectAsStateWithLifecycle()
            AniMeowTheme(settings) {
                CustomizationScreen(onBack = {}, onBrandingRequested = {}, viewModel = model)
            }
        }
        compose.waitUntil(10_000) { model.settings.value == starting }
    }

    @After fun restore() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }
        original?.let { runBlocking { ConfigurationProfileRepository(app).applyConfiguration(it) } }
    }

    @Test fun presetsKeepTheUnifiedInterface() {
        start()
        compose.onNodeWithText("整套外观预设").performScrollTo().performClick()
        compose.onNodeWithText("经典书架").assertDoesNotExist()
        compose.onNodeWithText("夜幕映厅").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.settings.value.appStyle == AppStyle.CYBER_GLASS }
        assertEquals(FrontendMode.MODERN, model.settings.value.frontendMode)
        screenshot("unified-preset")
    }

    @Test fun presetRespectsMotionPreference() {
        val initial = starting.copy(motionLevel = MotionLevel.REDUCED)
        AppearanceSuite.entries.forEach { assertEquals(MotionLevel.REDUCED, it.apply(initial).motionLevel) }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val file = File(app.getExternalFilesDir(null), "mobile-followup-qa/$name.png")
        file.parentFile!!.mkdirs()
        val image = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
