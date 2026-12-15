package com.animeow.app.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.preferences.*
import com.animeow.app.ui.screens.*
import com.animeow.app.ui.theme.*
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
class CollectionFillRenderTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun softStatusColorsKeepReadableInkWithoutChangingExistingConfigurations() {
        for (surface in listOf(Color.White, Color(0xFFF8F6F0), Color(0xFF15181E), Color.Black)) {
            for (color in listOf(Color(0xFFFF9800), Color(0xFF2196F3), Color(0xFF4CAF50), Color.White, Color.Black)) {
                val fill = tintedStatusBackground(color, surface)
                val ink = readableAccent(color, fill)
                val ratio = (maxOf(fill.luminance(), ink.luminance()) + 0.05f) /
                    (minOf(fill.luminance(), ink.luminance()) + 0.05f)
                assertTrue("$color on $surface: $ratio", ratio >= 4.5f)
            }
        }
        for (style in StatusBadgeBackground.entries) {
            val current = TrackerSettings(statusBadgeBackground = style)
            val restored = TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(current))
            assertEquals(style, restored.statusBadgeBackground)
            val applied = AppearanceSuite.QUIET.preview(ConfigurationBundle(AppearanceSettings(), tracker = restored))
            assertEquals(if (style == StatusBadgeBackground.CUSTOM) style else StatusBadgeBackground.TINTED,
                applied.tracker?.statusBadgeBackground)
        }
    }

    @Test fun transparentHalfAndSolidCardsBlendWithTheBackdrop() {
        val draft = AppearanceSuite.QUIET.preview(ConfigurationBundle(AppearanceSettings(), tracker = TrackerSettings()))
        val backdrop = 0xFF729696.toInt()
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val a = controller.get()
            val entry = AnimeEntity(id = 1, title = "山间来信", status = "在看", rating = 88,
                watchedEpisodes = 8, totalEpisodes = 12,
                coverUrl = "android.resource://${a.packageName}/drawable/preview_cover").withCardRatingPreview()
            val appearance = draft.appearance.copy(showTitle = true, coverTitlePosition = CoverTitlePosition.BELOW,
                showRating = true, showStatus = true, statusChipFilled = true)
            a.setContent {
                AniMeowTheme(appearance) {
                    Row(Modifier.fillMaxWidth().background(Color(backdrop)).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(3) { index ->
                            val alpha = index / 2f
                            Column(Modifier.weight(1f)) {
                                Text("${index * 50}%", color = Color.Black)
                                Box(Modifier.testTag("card-$index")) {
                                    PosterAnimeCard(entry, appearance, requireNotNull(draft.tracker).copy(
                                        showCoverStatus = true, showCoverRating = true,
                                        cardSurfaceOpacity = alpha, ratingFillOpacity = alpha, statusFillOpacity = alpha,
                                    ), false, {}, {}, false, { _, _ -> })
                                }
                            }
                        }
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            val root = a.window.decorView
            val view = a.findViewById<View>(android.R.id.content)
            val bounds = (0..2).map { compose.onNodeWithTag("card-$it").fetchSemanticsNode().boundsInRoot }
            val offset = IntArray(2).also(view::getLocationInWindow)
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val file = File("../../build/suite-review/collection-fill.png")
            file.parentFile?.mkdirs()
            val crop = Bitmap.createBitmap(bitmap, offset[0], offset[1], view.width, bounds.maxOf { it.bottom }.toInt() + 12)
            file.outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val colors = bounds.map { crop.getPixel(it.center.x.toInt(), it.bottom.toInt() - 4) }
            // Sample the padding inside each badge, clear of the text and rounded ends.
            val statuses = bounds.map { crop.getPixel(it.left.toInt() + 21, it.top.toInt() + 35) }
            val ratings = bounds.map { crop.getPixel(it.right.toInt() - 21, it.top.toInt() + 35) }
            val covers = bounds.map { crop.getPixel(it.center.x.toInt(), it.center.y.toInt()) }
            // With a fixed radius, the exposed bottom corner always shows the same
            // fill as the caption, even at 50% and 100% card opacity.
            val corners = bounds.map { card ->
                val edge = card.top + card.width / appearance.coverAspectRatio.ratio
                crop.getPixel(card.left.toInt() + 3, edge.toInt() - 3)
            }
            crop.recycle()
            bitmap.recycle()
            assertEquals(colors, corners)
            assertEquals(1, covers.distinct().size)
            assertEquals(3, statuses.distinct().size)
            assertEquals(3, ratings.distinct().size)
            assertEquals(backdrop, colors.first())
            assertNotEquals(backdrop, colors.last())
            for (shift in listOf(0, 8, 16)) {
                val channels = colors.map { (it ushr shift) and 255 }
                assertEquals((channels.first() + channels.last()) / 2.0, channels[1].toDouble(), 2.0)
            }
        }
    }
}
