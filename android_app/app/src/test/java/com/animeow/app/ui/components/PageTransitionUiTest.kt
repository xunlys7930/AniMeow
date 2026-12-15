package com.animeow.app.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.PageTransitionStyle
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
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageTransitionUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun softFadeDoesNotShowTwoPagesInTheSameFrame() {
        verifyFadeThrough(PageTransitions(PageTransitionStyle.SOFT_FADE, MotionLevel.FULL))
    }

    @Test fun transparentPagesDoNotShowThroughDuringReducedCardTransition() {
        verifyFadeThrough(PageTransitions(PageTransitionStyle.REFINED_SLIDE, MotionLevel.REDUCED, transparentPages = true))
    }

    private fun verifyFadeThrough(transitions: PageTransitions) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val page = mutableIntStateOf(0)
            controller.get().setContent {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AnimatedContent(
                        targetState = page.intValue,
                        modifier = Modifier.size(240.dp, 80.dp).clipToBounds(),
                        transitionSpec = {
                            val forward = targetState > initialState
                            val direction = if (forward) 1 else -1
                            transitions.enter(direction, foreground = forward) togetherWith
                                transitions.exit(direction, foreground = !forward)
                        },
                    ) { index ->
                        Box(Modifier.fillMaxSize()) {
                            Box(
                                Modifier.offset(x = 90.dp, y = if (index == 0) 10.dp else 50.dp)
                                    .size(60.dp, 20.dp)
                                    .background(if (index == 0) Color.Red else Color.Green),
                            )
                        }
                    }
                }
            }
            controller.visible()
            val root = controller.get().findViewById<View>(android.R.id.content)
            root.measure(exactWidth, exactHeight)
            root.layout(0, 0, 360, 760)
            compose.waitForIdle()
            val frame = Bitmap.createBitmap(360, 760, Bitmap.Config.ARGB_8888)
            try {
                assertEquals(setOf(0), visiblePages(root, frame))
                compose.mainClock.autoAdvance = false
                for (target in listOf(1, 0)) {
                    compose.runOnIdle { page.intValue = target }
                    var sawOutgoing = false
                    var sawIncoming = false
                    repeat(25) {
                        compose.mainClock.advanceTimeByFrame()
                        val visible = visiblePages(root, frame)
                        assertTrue("Both pages appeared in the same frame", visible.size <= 1)
                        sawOutgoing = sawOutgoing || 1 - target in visible
                        sawIncoming = sawIncoming || target in visible
                    }
                    assertTrue(sawOutgoing)
                    assertTrue(sawIncoming)
                    assertEquals(setOf(target), visiblePages(root, frame))
                }
            } finally {
                frame.recycle()
                compose.mainClock.autoAdvance = true
            }
        }
    }

    private fun visiblePages(root: View, frame: Bitmap): Set<Int> {
        root.measure(exactWidth, exactHeight)
        root.layout(0, 0, 360, 760)
        frame.eraseColor(android.graphics.Color.BLACK)
        root.draw(Canvas(frame))
        return buildSet {
            if ((0 until 240).any { android.graphics.Color.red(frame.getPixel(it, 20)) > 0 }) add(0)
            if ((0 until 240).any { android.graphics.Color.green(frame.getPixel(it, 60)) > 0 }) add(1)
        }
    }

    private val exactWidth = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY)
    private val exactHeight = View.MeasureSpec.makeMeasureSpec(760, View.MeasureSpec.EXACTLY)
}
