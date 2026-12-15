package com.animeow.app.ui.anime

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.ui.theme.*
import com.animeow.app.ui.theme.DetailModule.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h960dp-xhdpi")
class DetailModuleLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val anime = AnimeEntity(id = -1L, title = "山间来信", totalEpisodes = 12, synopsis = "旅途的起点")
    private var settings by mutableStateOf(AppearanceSettings(
        detailLayout = DetailLayout.DASHBOARD, motionLevel = MotionLevel.NONE,
        detailModuleOrder = listOf(WATCH_DATES, PROGRESS),
    ))
    private var width by mutableIntStateOf(360)
    private var edits = 0

    private fun scene(preview: Boolean = false, verify: () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                AniMeowTheme(settings) {
                    if (preview) {
                        val configuration = Configuration(LocalConfiguration.current).apply { screenWidthDp = width }
                        // Activity roots are measured at exactly the window width. The real settings
                        // page gives the preview a narrower slot inside a padded column.
                        Box(Modifier.fillMaxSize()) {
                            CompositionLocalProvider(LocalConfiguration provides configuration) {
                                Box(Modifier.width(276.dp).testTag("preview-slot")) { DetailLayoutPreview(settings) }
                            }
                        }
                    } else key(settings.detailModuleOrder) {
                        DetailModulesLayout(
                            Modifier.fillMaxSize(), settings.detailLayout,
                            settings.visibleDetailModules(anime, hasTags = false, hasSeries = false),
                            anime, emptyList(), emptyList(), null, emptyList(), settings.characterImageAlignment,
                            {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, onAdjustModules = { edits++ },
                        )
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            verify()
        }
    }

    private fun bounds(module: DetailModule) =
        compose.onNodeWithTag("detail-module-${module.storageKey}").fetchSemanticsNode().boundsInRoot

    @Test fun missingSeriesOffersAdjustmentWithoutRewritingSavedChoices() {
        val hidden = DetailModule.entries.toSet() - SERIES
        settings = settings.copy(detailModuleOrder = DetailModule.entries.toList(), hiddenDetailModules = hidden)
        scene {
            for (layout in DetailLayout.entries) {
                compose.runOnIdle { settings = settings.copy(detailLayout = layout) }
                compose.onNodeWithText("当前作品没有可显示的模块").assertIsDisplayed()
                compose.onNodeWithText("调整模块").assertIsDisplayed().performClick()
            }
            compose.runOnIdle {
                assertEquals(DetailLayout.entries.size, edits)
                assertEquals(hidden, settings.hiddenDetailModules)
                assertEquals(listOf(SERIES), settings.visibleDetailModules(anime, hasTags = false, hasSeries = true))
            }
        }
    }

    @Test fun dashboardPairsOnlyAdjacentVisibleModulesInEitherOrder() = scene {
        val half = bounds(WATCH_DATES)
        assertTrue(half.right < bounds(PROGRESS).left)
        compose.runOnIdle { settings = settings.copy(detailModuleOrder = listOf(PROGRESS, SYNOPSIS, WATCH_DATES)) }
        assertTrue(bounds(PROGRESS).width > half.width * 1.8f)
        assertTrue(bounds(PROGRESS).bottom < bounds(SYNOPSIS).top)
        assertTrue(bounds(SYNOPSIS).bottom < bounds(WATCH_DATES).top)
        compose.runOnIdle { settings = settings.copy(hiddenDetailModules = setOf(SYNOPSIS)) }
        assertTrue(bounds(PROGRESS).right < bounds(WATCH_DATES).left)
        compose.runOnIdle { settings = settings.copy(hiddenDetailModules = setOf(PROGRESS, SYNOPSIS)) }
        assertTrue(bounds(WATCH_DATES).width > half.width * 1.8f)
        compose.runOnIdle { settings = settings.copy(hiddenDetailModules = setOf(SYNOPSIS), fontScale = 1.4f) }
        assertTrue(bounds(PROGRESS).bottom < bounds(WATCH_DATES).top)
    }

    @Test fun previewUsesActualWindowWidthAndDetailDensity() = scene(preview = true) {
        compose.onNodeWithTag("preview-slot").assertWidthIsEqualTo(276.dp)
        val paired = bounds(WATCH_DATES)
        assertTrue(paired.right < bounds(PROGRESS).left)
        compose.runOnIdle { width = 320 }
        val ordinary = bounds(WATCH_DATES)
        assertTrue("320dp should stack the 360dp pair: $paired -> $ordinary", ordinary.width > paired.width * 1.8f)
        val gap = bounds(PROGRESS).top - ordinary.bottom
        assertTrue(gap > 0f)
        compose.runOnIdle {
            settings = settings.copy(pageDensities = mapOf("anime" to ContentDensity.COMPACT))
        }
        val compact = bounds(WATCH_DATES)
        assertTrue(compact.width > ordinary.width)
        assertTrue(bounds(PROGRESS).top - compact.bottom < gap)
    }
}
