package com.animeow.app.ui.navigation

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.animeow.app.data.preferences.AppearanceSettingsCodec
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.mainNavigationSwipe
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.NavigationBarStyle
import com.animeow.app.ui.theme.NavigationLabelMode
import com.animeow.app.ui.visual.FocusAttr
import com.animeow.app.ui.visual.History
import com.animeow.app.ui.visual.NavigationDimensionControls
import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.VisualDraft
import com.animeow.app.ui.visual.isFocusAttrModified
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w375dp-h800dp-xhdpi")
class FloatingNavigationGeometryTest {
    @get:Rule val compose = createComposeRule()
    private val tabs = listOf(AppDestination.TRACKER, AppDestination.DISCOVERY,
        AppDestination.CALENDAR, AppDestination.COMMUNITY, AppDestination.PROFILE)

    @Test fun selectedLabelsKeepTheBarAndEveryHitTargetStableAcrossRapidSwitches() {
        val current = mutableStateOf(tabs.first())
        val shown = tabs.take(3)
        val motion = mutableStateOf(com.animeow.app.ui.theme.MotionLevel.FULL)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 2f),
                    com.animeow.app.ui.theme.LocalMotionLevel provides motion.value) {
                    FloatingNavigationBar(AppearanceSettings(navigationLabelMode = NavigationLabelMode.SELECTED,
                        floatingBarHeight = 48, floatingBarBottomMargin = 15),
                        shown, current.value, { current.value = it }, Modifier.width(330.dp).testTag("bar"),
                        applySystemInsets = false)
                }
            }
        }
        fun bounds() = shown.map {
            compose.onNodeWithContentDescription(it.label).assertHasClickAction()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).getBoundsInRoot()
        }
        val start = bounds()
        val bar = compose.onNodeWithTag("bar").getBoundsInRoot()
        compose.mainClock.autoAdvance = false
        for (mode in com.animeow.app.ui.theme.MotionLevel.entries) {
            compose.runOnIdle { motion.value = mode }
            compose.mainClock.advanceTimeByFrame()
            for (tab in listOf(shown[1], shown[2], shown[0])) {
                compose.onNodeWithContentDescription(tab.label).performSemanticsAction(SemanticsActions.OnClick)
                repeat(4) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                    assertEquals(bar, compose.onNodeWithTag("bar").getBoundsInRoot())
                    assertEquals(start, bounds())
                }
                compose.onNodeWithContentDescription(tab.label).assertIsSelected()
            }
            compose.mainClock.advanceTimeBy(350)
            assertEquals(start, bounds())
        }
    }

    @Test fun overlappingSafeAreasUseTheLargestBottomAndPreserveSideCutouts() {
        val density = Density(2f)
        for ((bars, cutout, gestures, expected) in listOf(
            listOf(0, 0, 0, 0), listOf(0, 0, 40, 40), listOf(32, 10, 48, 48),
            listOf(96, 0, 48, 96), listOf(32, 52, 48, 52),
        )) {
            val insets = navigationSafeInsets(
                WindowInsets(15, 90, 0, bars), WindowInsets(20, 72, 35, cutout), WindowInsets(40, 0, 40, gestures),
            )
            assertEquals(expected, insets.getBottom(density))
            assertEquals(20, insets.getLeft(density, LayoutDirection.Ltr))
            assertEquals(35, insets.getRight(density, LayoutDirection.Ltr))
            assertEquals(0, insets.getTop(density))
        }
    }

    @Test fun bottomGapIsAdditionalToSafeAreaAndPreviewCanOmitSystemInsets() {
        val extra = mutableStateOf(0)
        val safe = mutableStateOf(24)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().height(220.dp).testTag("screen")) {
                    val inset = WindowInsets(0, 0, 0, with(LocalDensity.current) { safe.value.dp.roundToPx() })
                    FloatingNavigationBar(
                        AppearanceSettings(floatingBarBottomMargin = extra.value, navigationLabelMode = NavigationLabelMode.ICONS_ONLY),
                        tabs, tabs.first(), {},
                        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(inset),
                        applySystemInsets = false,
                    )
                }
            }
        }
        for ((system, gap) in listOf(24 to 0, 24 to 7, 48 to 40, 0 to 6)) {
            compose.runOnIdle { safe.value = system; extra.value = gap }
            val screen = compose.onNodeWithTag("screen").getBoundsInRoot()
            val tab = compose.onNodeWithContentDescription(tabs.first().label).getBoundsInRoot()
            assertEquals((system + gap).dp, screen.bottom - tab.bottom)
        }
    }

    @Test fun shortLandscapeUsesSafeAreaThenFullTabHeightThenOnlyTheGapThatFits() {
        val height = mutableStateOf(108)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(340.dp).height(height.value.dp).testTag("viewport")) {
                    val safe = WindowInsets(left = 48, top = 0, right = 72, bottom = 96)
                    FloatingNavigationBar(
                        AppearanceSettings(floatingBarBottomMargin = 40, floatingBarHeight = 56,
                            navigationLabelMode = NavigationLabelMode.ICONS_ONLY),
                        tabs, tabs.first(), {},
                        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(safe), applySystemInsets = false,
                    )
                }
            }
        }
        for ((windowHeight, expectedGap) in listOf(108 to 4, 144 to 40, 96 to 0)) {
            compose.runOnIdle { height.value = windowHeight }
            val viewport = compose.onNodeWithTag("viewport").getBoundsInRoot()
            for (tab in tabs) {
                val target = compose.onNodeWithContentDescription(tab.label)
                    .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).getBoundsInRoot()
                assertEquals((48 + expectedGap).dp, viewport.bottom - target.bottom)
                assertTrue(target.left >= viewport.left + 24.dp)
                assertTrue(target.right <= viewport.right - 36.dp)
            }
        }
    }

    @Test fun oddPixelWidthNeverRoundsBothMarginsUpAtTheExpenseOfATab() {
        compose.setContent {
            MaterialTheme {
                FloatingNavigationBar(
                    AppearanceSettings(floatingBarHorizontalMargin = 60, navigationLabelMode = NavigationLabelMode.ICONS_ONLY),
                    tabs, tabs.first(), {}, Modifier.width(320.5.dp), applySystemInsets = false,
                )
            }
        }
        for (tab in tabs) {
            compose.onNodeWithContentDescription(tab.label).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        }
    }

    @Test fun roundedCapsuleDoesNotCutHolesBetweenTouchTargetsOrPassTapsToAPoster() {
        val hits = mutableListOf<AppDestination>()
        var posterClicks = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(300.dp).height(96.dp)) {
                    Box(Modifier.matchParentSize().clickable { posterClicks++ })
                    FloatingNavigationBar(
                        AppearanceSettings(navigationBarStyle = NavigationBarStyle.FLOATING,
                            floatingBarCornerRadius = 48, floatingBarHeight = 48,
                            navigationLabelMode = NavigationLabelMode.ICONS_ONLY),
                        tabs, tabs.first(), { hits.add(it) },
                        Modifier.align(Alignment.BottomCenter), applySystemInsets = false,
                    )
                }
            }
        }
        val tab = tabs[2]
        compose.onNodeWithContentDescription(tab.label).performTouchInput {
            click(Offset(2f, 2f))
            click(Offset(width - 2f, height - 2f))
        }
        compose.runOnIdle {
            assertEquals(listOf(tab, tab), hits)
            assertEquals(0, posterClicks)
        }
    }

    @Test fun capsuleAndMinimalBarsBothSupportDragSelection() {
        val style = mutableStateOf(NavigationBarStyle.FLOATING)
        val hits = mutableListOf<AppDestination>()
        compose.setContent {
            MaterialTheme {
                FloatingNavigationBar(
                    AppearanceSettings(navigationBarStyle = style.value),
                    tabs, tabs[2], { hits.add(it) }, Modifier.width(320.dp), applySystemInsets = false,
                )
            }
        }
        for (mode in listOf(NavigationBarStyle.FLOATING, NavigationBarStyle.MINIMAL)) {
            compose.runOnIdle { style.value = mode }
            compose.onNodeWithContentDescription(tabs[2].label).performTouchInput {
                down(center)
                moveTo(center.copy(x = center.x + width))
                up()
            }
        }
        compose.runOnIdle { assertEquals(listOf(tabs[3], tabs[3]), hits) }
    }

    @Test fun mainSwipeSurvivesCallbackRefreshAndUsesTheLatestDestination() {
        val target = mutableStateOf(1)
        val hits = mutableListOf<Int>()
        compose.setContent {
            val next = target.value
            Box(Modifier.size(300.dp).testTag("main").mainNavigationSwipe(true, { hits.add(next) }, {}))
        }
        val page = compose.onNodeWithTag("main")
        page.performTouchInput { down(center) }
        compose.runOnIdle { target.value = 2 }
        page.performTouchInput {
            moveTo(center.copy(x = width * 0.15f))
            up()
        }
        compose.runOnIdle { assertEquals(listOf(2), hits) }
    }

    @Test fun glassDragCanBeCancelledByReleasingAboveTheBarAfterMovingHorizontally() {
        val hits = mutableListOf<AppDestination>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).height(240.dp)) {
                    FloatingNavigationBar(
                        AppearanceSettings(navigationBarStyle = NavigationBarStyle.LIQUID_GLASS,
                            floatingBarBottomMargin = 40, navigationLabelMode = NavigationLabelMode.ICONS_ONLY),
                        tabs, tabs[2], { hits.add(it) },
                        Modifier.align(Alignment.BottomCenter), applySystemInsets = false,
                    )
                }
            }
        }
        val middle = compose.onNodeWithContentDescription(tabs[2].label)
        middle.performTouchInput {
            down(center)
            val next = center.copy(x = center.x + width)
            moveTo(next)
            moveTo(next.copy(y = -height.toFloat()))
            up()
        }
        compose.runOnIdle { assertTrue(hits.isEmpty()) }
        middle.performTouchInput {
            down(center)
            moveTo(center.copy(x = center.x + width))
            up()
        }
        compose.runOnIdle { assertEquals(listOf(tabs[3]), hits) }
    }

    @Test fun extremeSplitScreenKeepsEveryTabReachableAndFollowsSelection() {
        val current = mutableStateOf(tabs.first())
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    FloatingNavigationBar(
                        AppearanceSettings(navigationBarStyle = NavigationBarStyle.LIQUID_GLASS,
                            floatingBarHorizontalMargin = 60, floatingBarBottomMargin = 40, floatingBarHeight = 48,
                            navigationLabelMode = NavigationLabelMode.ALWAYS),
                        tabs, current.value, { current.value = it }, Modifier.width(180.dp), applySystemInsets = false,
                    )
                }
            }
        }
        compose.runOnIdle { current.value = tabs.last() }
        compose.onNodeWithContentDescription(tabs.last().label).assertIsDisplayed().assertIsSelected()
        for (tab in tabs) {
            compose.onNodeWithContentDescription(tab.label).performScrollTo().assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        }
    }

    @Test fun editingOnlyTheBottomGapMarksDimensionsSupportsUndoAndSurvivesStorage() {
        val start = VisualDraft(AppearanceSettings(), TrackerSettings())
        val history = History(start)
        fun modified() = isFocusAttrModified(FocusAttr.NAV_DIMENSIONS, history.current, Part.NAV_BAR, "all", "all")
        compose.setContent {
            MaterialTheme {
                Column {
                    NavigationDimensionControls(history.current.appearance) {
                        history.change(history.current.copy(appearance = it))
                    }
                }
            }
        }
        compose.runOnIdle { assertFalse(modified()) }
        compose.onNodeWithContentDescription("底部留白").performSemanticsAction(SemanticsActions.SetProgress) { it(17f) }
        compose.runOnIdle {
            assertTrue(modified())
            assertEquals(17, history.current.appearance.floatingBarBottomMargin)
            history.undo()
            assertFalse(modified())
            history.redo()
            val saved = history.current.onto(start).appearance
            assertEquals(17, AppearanceSettingsCodec.fromJson(AppearanceSettingsCodec.toJson(saved)).floatingBarBottomMargin)
            assertEquals(6, AppearanceSettingsCodec.fromJson(JSONObject()).floatingBarBottomMargin)
        }
        compose.onNodeWithText("默认").performClick()
        compose.runOnIdle { assertFalse(modified()) }
    }
}
