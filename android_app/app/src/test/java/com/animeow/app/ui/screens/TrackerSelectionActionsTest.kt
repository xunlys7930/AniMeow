package com.animeow.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SUBJECT_TYPE_BOOK
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AniMeowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp-xhdpi")
class TrackerSelectionActionsTest {
    @Test fun bookProgressUsesReadingUnitsOnCardsAndInScreenReaderLabels() {
        val book = AnimeEntity(title = "书", subjectType = "book", watchedEpisodes = 3, totalEpisodes = 8)
        org.junit.Assert.assertEquals("已读 3 / 8 话", progressLabel(book))
        org.junit.Assert.assertEquals("已读 3 话", progressLabel(book.copy(totalEpisodes = 0)))
        org.junit.Assert.assertEquals("已看 3 / 8 集", progressLabel(book.copy(subjectType = "live_action")))
    }

    @get:Rule val compose = createEmptyComposeRule()

    private enum class Layout { LIST, LARGE, COMPACT }

    @Test fun listSelectionOwnsTrailingTap() = verifyActions(Layout.LIST)
    @Test fun largeSelectionOwnsTrailingTap() = verifyActions(Layout.LARGE)
    @Test fun compactSelectionOwnsTrailingTap() = verifyActions(Layout.COMPACT)

    private fun verifyActions(layout: Layout) {
        val appearance = AppearanceSettings()
        val tracker = TrackerSettings()
        var anime by mutableStateOf(AnimeEntity(id = 1L, title = "雨夜列车", status = "在看",
            watchedEpisodes = 2, totalEpisodes = 12))
        var selecting by mutableStateOf(false)
        var selected by mutableStateOf(false)
        var writes = 0
        val tap = { selected = !selected }
        val hold = { selecting = true; selected = true }
        val increment: () -> Unit = { writes++ }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                AniMeowTheme(appearance) {
                    CompositionLocalProvider(LocalTrackerSelectionMode provides selecting) {
                        Box(Modifier.width(300.dp).testTag("host")) {
                            when (layout) {
                                Layout.LIST -> AnimeListCard(anime, appearance, tracker, selected, tap, hold, increment, false, { _, _ -> })
                                Layout.LARGE -> LargeAnimeCard(anime, appearance, tracker, selected, tap, hold, increment, false, { _, _ -> })
                                Layout.COMPACT -> CompactAnimeRow(anime, appearance, tracker, selected, tap, hold, increment, false, { _, _ -> })
                            }
                        }
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            val host = compose.onNodeWithTag("host")
            host.performTouchInput { longClick(center) }
            compose.runOnIdle { assertTrue(selecting && selected) }
            for (expected in listOf(false, true)) {
                compose.onNodeWithContentDescription("雨夜列车 进度加一").assertDoesNotExist()
                host.performTouchInput {
                    click(Offset(width * 0.88f, if (layout == Layout.LARGE) height * 0.88f else center.y))
                }
                compose.runOnIdle {
                    assertEquals(expected, selected)
                    assertEquals(0, writes)
                }
            }
            compose.runOnIdle {
                selecting = false
                selected = false
            }
            compose.onNodeWithContentDescription("雨夜列车 进度加一").assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(1, writes)
                anime = anime.copy(watchedEpisodes = 12)
            }
            compose.onNodeWithContentDescription("雨夜列车 已看完").assertIsNotEnabled()
            compose.runOnIdle { anime = anime.copy(subjectType = SUBJECT_TYPE_BOOK) }
            compose.onNodeWithContentDescription("雨夜列车 已读完").assertIsNotEnabled()
            compose.runOnIdle { anime = anime.copy(totalEpisodes = 0) }
            compose.onNodeWithContentDescription("雨夜列车 进度加一").assertIsEnabled()
        }
    }
}
