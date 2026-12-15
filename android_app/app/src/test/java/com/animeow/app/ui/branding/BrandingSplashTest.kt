package com.animeow.app.ui.branding

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.animeow.app.data.branding.BrandingSettings
import com.animeow.app.ui.theme.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class BrandingSplashTest {
    @get:Rule val compose = createComposeRule()
    private val ready = mutableStateOf(false)
    private var ended = 0
    private var underneath = 0
    private lateinit var fail: () -> Unit

    private fun show(skip: Boolean, motion: MotionLevel = MotionLevel.NONE) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box {
                    Box(Modifier.fillMaxSize().clickable { underneath++ })
                    SplashLayer(ready.value, BrandingSettings(tapToSkip = skip, splashDurationMillis = 1000),
                        motion, Color.Black, { ended++ }, Modifier.testTag("splash")) { fail = it }
                }
            }
        }
    }

    @Test fun underlyingActionsBecomeAvailableOnlyAfterSplash() {
        val covered = mutableStateOf(true)
        compose.setContent {
            Box(Modifier.behindSplash(covered.value)) {
                androidx.compose.material3.Text("首页操作", Modifier.clickable { underneath++ })
            }
        }
        compose.onNodeWithText("首页操作").assertDoesNotExist()
        compose.runOnIdle { covered.value = false }
        compose.onNodeWithText("首页操作").performClick()
        assertEquals(1, underneath)
    }

    @Test fun stalledDecodeExitsWithoutSkipAndDoesNotLeakTouches() {
        show(false)
        compose.onNodeWithTag("splash").performTouchInput { click() }
        compose.onNodeWithText("正在加载").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("正在加载").assertExists()
        assertEquals(0, underneath)
        assertEquals(0, ended)
        compose.mainClock.advanceTimeBy(2800)
        assertEquals(1, ended)
        compose.runOnIdle { fail() }
        assertEquals(1, ended)
    }

    @Test fun lateSuccessGetsFullDisplayTimeInsteadOfDecodeTimeout() {
        show(false, MotionLevel.REDUCED)
        compose.mainClock.advanceTimeBy(2700)
        assertEquals(0, ended)
        compose.runOnIdle { ready.value = true }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("正在加载").assertDoesNotExist()
        assertEquals(0, ended)
        compose.mainClock.advanceTimeBy(500)
        assertEquals(1, ended)
    }

    @Test fun skipAndDecodeFailureCompleteOnce() {
        show(true, MotionLevel.FULL)
        compose.onNodeWithText("跳过").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, ended); fail() }
        compose.mainClock.advanceTimeBy(3200)
        assertEquals(1, ended)
        assertEquals(0, underneath)
    }
}
