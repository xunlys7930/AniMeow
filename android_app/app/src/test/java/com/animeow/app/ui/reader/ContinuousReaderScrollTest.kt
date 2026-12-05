package com.animeow.app.ui.reader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Layout
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import com.animeow.app.data.reader.ReaderIndent
import com.animeow.app.data.reader.ReaderSettings
import com.animeow.app.data.reader.ReaderTheme
import com.animeow.app.data.reader.ebook.EbookBlock
import com.animeow.app.data.reader.ebook.EbookChapterRef
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContinuousReaderScrollTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val catalog = List(4) { EbookChapterRef(it, "第 ${it + 1} 章") }
    private val blocks = List(4) { chapter ->
        List(6) { paragraph ->
            EbookBlock.Paragraph("第 ${chapter + 1} 章第 ${paragraph + 1} 段。连续阅读示例。".repeat(5))
        }
    }

    @Test
    fun cjkBodyUsesCharacterJustificationAndPreservesTheFirstLineIndent() {
        val text = "晚风穿过庭院树影落在窗前远处灯火安静明亮".repeat(5) + "\n短句。"
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f)) {
                    MaterialTheme {
                        ReaderBlockItem(
                            block = EbookBlock.Paragraph(text),
                            settings = ReaderSettings(indent = ReaderIndent.ALL),
                            chapterTitle = "",
                            onOpenIllustration = { _, _ -> },
                        )
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            val root = controller.get().window.decorView
            root.measure(
                View.MeasureSpec.makeMeasureSpec(667, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1520, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, 667, 1520)
            compose.waitForIdle()
            val matches = arrayListOf<View>()
            root.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
            val paragraph = matches.filterIsInstance<TextView>().single()
            val layout = paragraph.layout
            assertEquals(Layout.JUSTIFICATION_MODE_INTER_CHARACTER, paragraph.justificationMode)
            assertTrue(layout.lineCount > 2)
            assertTrue(layout.getLineRight(layout.lineCount - 1) < layout.width - 8f)
            val bitmap = Bitmap.createBitmap(paragraph.width, paragraph.height, Bitmap.Config.ARGB_8888)
            try {
                paragraph.draw(Canvas(bitmap))
                val right = (bitmap.width - 1 downTo 0).first { x ->
                    (layout.getLineTop(1) until layout.getLineBottom(1)).any { y ->
                        android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 96
                    }
                }
                assertTrue("wrapped line ends at $right of ${bitmap.width}", bitmap.width - 1 - right < 14)
            } finally {
                bitmap.recycle()
            }
            val formatted = paragraph.text as Spanned
            val indent = formatted.getSpans(0, formatted.length, LeadingMarginSpan::class.java).single()
            assertEquals(0, indent.getLeadingMargin(false))
            assertTrue(indent.getLeadingMargin(true) > paragraph.textSize)
        }
    }

    @Test
    fun windowRetainsNeighborsAndMapsChapterLocalPositions() {
        val middle = BookReaderUiState(
            chapters = catalog,
            currentChapterIndex = 1,
            currentBlocks = blocks[1],
            neighboringChapters = mapOf(0 to blocks[0], 2 to blocks[2]),
        )
        val moved = middle.atChapter(2, 1, blocks[2])
        assertEquals(mapOf(1 to blocks[1]), moved.neighboringChapters)
        assertEquals(ReaderJumpPoint(2, 5), chapterPositionFromKey(chapterItemKey(2, 5) + ":end"))
        assertEquals(11, ReaderChapterWindow(moved).itemIndex(ReaderJumpPoint(2, 1)))
        assertEquals(listOf(3, 1), readerNeighborIndexes(2, catalog.size))
        assertEquals(listOf(2), readerNeighborIndexes(3, catalog.size))
        assertEquals(listOf(1), readerNeighborIndexes(0, catalog.size))
    }

    @Test
    fun verticalSwipesCrossChapterBoundariesAndExplicitJumpsKeepTheirAnchor() {
        for (theme in listOf(ReaderTheme.PAPER_WHITE, ReaderTheme.NIGHT_DARK)) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val state = mutableStateOf(
                    BookReaderUiState(
                        loading = false,
                        chapters = catalog,
                        currentChapterIndex = 1,
                        currentBlocks = blocks[1],
                        neighboringChapters = mapOf(0 to blocks[0], 2 to blocks[2]),
                    ),
                )
                val positions = mutableListOf<Pair<ReaderJumpPoint, Int>>()
                val pageEvents = emptyFlow<Int>()
                controller.get().setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f)) {
                        MaterialTheme(colorScheme = if (theme.lightStatusBars) lightColorScheme() else darkColorScheme()) {
                            Box(Modifier.fillMaxSize().background(theme.backgroundColor)) {
                                VerticalScrollReaderBody(
                                    state = state.value,
                                    settings = ReaderSettings(theme = theme),
                                    chromeVisible = false,
                                    pageEvents = pageEvents,
                                    onPositionChanged = { point, token ->
                                        positions += point to token
                                        if (point.chapterIndex != state.value.currentChapterIndex) {
                                            val updated = state.value.atChapter(
                                                point.chapterIndex, point.blockIndex, blocks[point.chapterIndex],
                                            )
                                            val neighbors = readerNeighborIndexes(point.chapterIndex, catalog.size)
                                            state.value = updated.copy(neighboringChapters = neighbors.associateWith { blocks[it] })
                                        }
                                    },
                                    onRetryChapter = {},
                                    onToggleChrome = {},
                                    onOpenIllustration = { _, _ -> },
                                )
                            }
                        }
                    }
                }
                controller.visible()
                compose.waitForIdle()
                val root = controller.get().window.decorView
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1520, View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, 720, 1520)
                compose.onNodeWithText("第 2 章").assertIsDisplayed()
                val scroll = compose.onNode(hasScrollAction())
                var crossed = false
                repeat(12) {
                    if (!crossed) {
                        scroll.performTouchInput { swipeUp(durationMillis = 350) }
                        crossed = compose.runOnIdle { positions.lastOrNull()?.first?.chapterIndex == 2 }
                    }
                }
                assertTrue("Upward swipes should advance to the next chapter", crossed)
                saveScreenshot(root, theme)

                var returned = false
                repeat(12) {
                    if (!returned) {
                        scroll.performTouchInput { swipeDown(durationMillis = 350) }
                        returned = compose.runOnIdle { positions.lastOrNull()?.first?.chapterIndex == 1 }
                    }
                }
                assertTrue("Downward swipes should return to the previous chapter", returned)

                compose.runOnIdle {
                    state.value = state.value.atChapter(3, 2, blocks[3]).copy(
                        scrollRequestToken = 1,
                        requestedScrollBlockIndex = 2,
                    )
                }
                compose.runOnIdle { assertEquals(ReaderJumpPoint(3, 2) to 1, positions.last()) }
            }
        }
    }

    private fun saveScreenshot(root: View, theme: ReaderTheme) {
        val bitmap = Bitmap.createBitmap(720, 1520, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val output = File("../../build/android-continuous-reader/${theme.storageKey}.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
