package com.animeow.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.data.preferences.CardProgressPlacement
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.*
import com.animeow.app.ui.tracker.LibraryDisplayItem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp-xhdpi")
class PosterCardLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var anime by mutableStateOf(AnimeEntity(id = 1, title = "乘风越过群山的旅人 第二季", status = "在看",
        watchedEpisodes = 3, totalEpisodes = 12, rating = 88))
    private var settings by mutableStateOf(AppearanceSettings(
        coverBadgeStyle = CoverBadgeStyle.FLOATING, ratingIconStyle = RatingIconStyle.STAR,
        coverAspectRatio = CoverAspectRatio.POSTER, motionLevel = MotionLevel.NONE))
    private var tracker by mutableStateOf(TrackerSettings(infoScale = 1.35f, coverCornerDp = 24f))
    private var width by mutableIntStateOf(95)
    private var series by mutableStateOf(false)

    private fun scene(selected: Boolean = false, verify: () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                AniMeowTheme(settings) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.width(width.dp).testTag("card")) {
                            if (series) {
                                val item = LibraryDisplayItem.SeriesItem(SeriesEntity(id = 2, name = "山间来信"), listOf(anime))
                                PosterSeriesCard(item, settings, tracker, selected, {}, {})
                            } else {
                                PosterAnimeCard(anime, settings, tracker, selected, {}, {}, false, { _, _ -> })
                            }
                        }
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            verify()
        }
    }

    private fun text(label: String) = compose.onNodeWithText(label, substring = true, useUnmergedTree = true)
    private fun SemanticsNodeInteraction.bounds() = assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    @Test fun selectedNarrowPosterWrapsWholeBadgesAndKeepsCheckMarkClear() = scene(selected = true) {
        val status = text("在看")
        val layouts = mutableListOf<TextLayoutResult>()
        status.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().isLineEllipsized(0))
        val rating = text("8.8").bounds()
        assertTrue("status ${status.bounds()} rating $rating card ${compose.onNodeWithTag("card").bounds()}", status.bounds().bottom <= rating.top)
        assertTrue(rating.right <= compose.onNodeWithTag("card").bounds().right)
        compose.runOnIdle { width = 220 }
        assertTrue(status.bounds().right < text("8.8").bounds().left)
    }

    @Test fun landscapeMovesCaptionAndProgressOutOfShortCoverButKeepsWideOverlay() {
        settings = settings.copy(coverAspectRatio = CoverAspectRatio.LANDSCAPE,
            coverTitlePosition = CoverTitlePosition.OVERLAY, coverBadgeStyle = CoverBadgeStyle.BOTTOM_BAR)
        tracker = tracker.copy(cardTitleLines = 2, progressPlacement = CardProgressPlacement.COVER_BOTTOM)
        scene {
            val title = text(anime.title).bounds()
            val progress = text("已看 3 / 12 集").bounds()
            assertTrue(text("在看").bounds().bottom <= title.top)
            assertTrue(text("8.8").bounds().bottom <= title.top)
            assertTrue(title.bottom <= progress.top)
            compose.runOnIdle { width = 300 }
            assertTrue(text(anime.title).bounds().bottom <= text("在看").bounds().top)
            assertEquals(CoverTitlePosition.OVERLAY, settings.coverTitlePosition)
        }
    }

    @Test fun missingWeekdayDoesNotLeaveCaptionPaddingOnEitherCard() {
        settings = settings.copy(showTitle = false, showProgress = false)
        tracker = tracker.copy(showCoverSubjectType = false, showCoverUpdateWeekday = true)
        scene {
            for (isSeries in listOf(false, true)) {
                compose.runOnIdle {
                    series = isSeries
                    anime = anime.copy(broadcastDay = null)
                }
                val poster = compose.onNodeWithTag("card").bounds()
                assertEquals(poster.width * 1.5f, poster.height, 1f)
                compose.runOnIdle { anime = anime.copy(broadcastDay = 4) }
                text("周四更新").assertIsDisplayed()
                assertTrue(compose.onNodeWithTag("card").bounds().height > poster.height)
            }
        }
    }
}
