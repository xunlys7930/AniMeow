package com.animeow.app.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.playback.PlaybackCheckpoint
import com.animeow.app.data.playback.PlaybackHistoryEntry
import com.animeow.app.data.preferences.*
import com.animeow.app.ui.screens.*
import com.animeow.app.ui.theme.*
import com.animeow.app.ui.tracker.RecentPlaybackCard
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SuiteRenderTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val previous = TrackerSettings(coverCornerDp = 32f, cardTitleLines = 5, cardGapDp = 23,
        cardTitleSizeSp = 10, progressPlacement = CardProgressPlacement.COVER_BOTTOM,
        lastSelectedStatus = "在看", visualOffsets = "bento.title=10,10")
    private val books = listOf("雨夜列车", "乘风越过群山的旅人 第二季", "晴海", "冬日来信", "星光与河流", "旅途").mapIndexed { i, title ->
        AnimeEntity(id = i + 1L, title = title, status = if (i % 2 == 0) "在看" else "想看",
            watchedEpisodes = if (i % 2 == 0) 3 else 0, totalEpisodes = 12, rating = 85)
    }

    @Test fun compactCoverOverlayCannotStealTitleOrRatingWidth() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val a = controller.get()
            a.setContent {
                AniMeowTheme(AppearanceSettings()) {
                    Box(Modifier.width(320.dp)) {
                        CompactAnimeRow(books.first(), AppearanceSettings(), previous, false, {}, {}, {}, false, { _, _ -> })
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            compose.onNodeWithText(books.first().title, useUnmergedTree = true).assertIsDisplayed()
            val overlay = compose.onNodeWithContentDescription("雨夜列车，", substring = true, useUnmergedTree = true)
            assertTrue(overlay.fetchSemanticsNode().boundsInRoot.width <= 38 * 2 + 1)
            compose.onNodeWithContentDescription("+1 集", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test fun independentPagesHaveASingleDensitySource() {
        val original = AppearanceSettings(pageDensities = mapOf("community" to ContentDensity.SPACIOUS))
        for (page in DENSITY_PAGES.keys) {
            val next = original.withPageDensity(page, ContentDensity.COMPACT)
            assertEquals(page, ContentDensity.COMPACT, next.densityFor(page))
            if (page == "community") assertEquals(ContentDensity.COMPACT, next.communityDensity)
            if (page == "statistics") assertEquals(ContentDensity.COMPACT, next.statisticsDensity)
            assertEquals(ContentDensity.COMFORTABLE, next.withPageDensity(page, null).densityFor(page))
        }
    }

    @Test fun initialsKeepExtendedCharactersIntact() {
        assertEquals("雨夜", coverInitials(" 雨夜列车 "))
        assertEquals("👩‍🚀月", coverInitials("👩‍🚀月亮"))
        assertEquals("e\u0301海", coverInitials("e\u0301海风"))
        assertEquals("", coverInitials("  "))
    }

    @Test fun quiet() = render(AppearanceSuite.QUIET)
    @Test fun glass() = render(AppearanceSuite.GLASS)
    @Test fun paper() = render(AppearanceSuite.BUNKOBON)
    @Test fun graphite() = render(AppearanceSuite.SAKUGA)

    private fun render(suite: AppearanceSuite) {
        val draft = suite.preview(ConfigurationBundle(AppearanceSettings(), tracker = previous))
        val settings = draft.appearance
        val cards = requireNotNull(draft.tracker)
        assertEquals("在看", cards.lastSelectedStatus)
        assertTrue(cards.coverCornerDp <= 14f && cards.cardTitleLines <= 2 && cards.visualOffsets.isBlank())
        val recent = PlaybackHistoryEntry("recent", 20L, "远方的海", "", "第 01 集", 1L,
            PlaybackCheckpoint("test", "1", "2", 879000, 1451000))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val a = controller.get()
            a.setContent {
                AniMeowTheme(settings) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.width(360.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("最近观看")
                            RecentPlaybackCard(recent, {}, {}, Modifier.fillMaxWidth().testTag("recent"))
                            when (cards.bentoCollectionLayout) {
                                BentoCollectionLayout.GRID -> books.chunked(settings.gridColumns).forEach { group ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        group.forEach { anime ->
                                            Box(Modifier.weight(1f)) {
                                                PosterAnimeCard(anime, settings, cards, false, {}, {}, false, { _, _ -> })
                                            }
                                        }
                                    }
                                }
                                BentoCollectionLayout.LIST -> books.forEach {
                                    AnimeListCard(it, settings, cards, false, {}, {}, {}, false, { _, _ -> })
                                }
                                BentoCollectionLayout.COMPACT -> books.forEach {
                                    CompactAnimeRow(it, settings, cards, false, {}, {}, {}, false, { _, _ -> })
                                }
                            }
                        }
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            compose.onNodeWithText(books.first().title, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("继续观看").assertIsDisplayed()
            assertTrue(compose.onNodeWithTag("recent").fetchSemanticsNode().boundsInRoot.height <= 240f)
            val root = a.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 720, 1600)
            val bitmap = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val file = File("../../build/suite-review/${suite.name}.png")
            file.parentFile?.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
