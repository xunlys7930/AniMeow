package com.animeow.app.ui.navigation

import android.app.Application
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.LocalContentDensity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class DestinationDensityUiTest {
    @get:Rule val compose = createComposeRule()

    @Composable private fun sample(name: String) {
        Box(Modifier.testTag(name).width(48.dp).height(100.dp * LocalContentDensity.current.scale))
    }

    @Test fun overlappingScreensKeepOwnDensityOnPushAndPopAndReadLiveDrafts() {
        lateinit var nav: NavHostController
        val settings = mutableStateOf(AppearanceSettings(pageDensities = mapOf("calendar" to ContentDensity.COMPACT),
            statisticsDensity = ContentDensity.SPACIOUS))
        val start = AppDestination.CALENDAR.route
        val target = AppDestination.STATISTICS.pageRoute
        compose.setContent {
            nav = rememberNavController()
            CompositionLocalProvider(LocalPageDensities provides rememberPageDensities(settings.value)) {
                NavHost(nav, start, enterTransition = { fadeIn(tween(350)) }, exitTransition = { fadeOut(tween(350)) }) {
                    appComposable(start) { sample("calendar") }
                    appComposable(target) { sample("statistics") }
                }
            }
        }
        compose.onNodeWithTag("calendar").assertHeightIsEqualTo(72.dp)
        compose.mainClock.autoAdvance = false
        fun frame(calendar: Int) {
            compose.mainClock.advanceTimeBy(128)
            compose.waitForIdle()
            compose.onNodeWithTag("calendar").assertHeightIsEqualTo(calendar.dp)
            compose.onNodeWithTag("statistics").assertHeightIsEqualTo(128.dp)
        }
        compose.runOnIdle { nav.navigate(target) }
        frame(72)
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { nav.popBackStack() }
        frame(72)
        compose.runOnIdle { settings.value = settings.value.copy(pageDensities = emptyMap()) }
        frame(100)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("calendar").assertHeightIsEqualTo(100.dp)
    }
}
