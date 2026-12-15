package com.animeow.app.ui.visual

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp-xhdpi")
class VisualSliderHistoryTest {
    @get:Rule val compose = createComposeRule()

    private val base = VisualDraft(AppearanceSettings(), TrackerSettings(statusFillOpacity = 0.35f, ratingFillOpacity = 0.75f))

    @Test fun focusStagePlacesStatusSwitchAboveSliderAndReset() {
        var reset: Float? = null
        compose.setContent {
            MaterialTheme {
                androidx.compose.animation.AnimatedContent(targetState = FocusAttr.STATUS_FILL_ALPHA, label = "focus") { attr ->
                    CollectionFillControl(attr, base.appearance.copy(statusChipFilled = true), base.tracker,
                        { reset = it.statusFillOpacity })
                }
            }
        }
        val toggle = compose.onNodeWithText("状态填充色").fetchSemanticsNode().boundsInRoot
        for (name in listOf("状态底色不透明度", "默认", "35%")) {
            val label = compose.onNodeWithText(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(name, label.top >= toggle.bottom)
        }
        compose.onNodeWithText("默认").performClick()
        compose.runOnIdle { assertEquals(-1f, requireNotNull(reset), 0f) }
    }

    @Test fun cardFillDragCommitsOnceAndDecrementIsAnIndependentStep() {
        val saved = mutableListOf<VisualDraft>()
        val history = History(base) { saved.add(it) }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalVisualSliderHistory provides history) {
                    val draft = history.current
                    CollectionFillControl(FocusAttr.CARD_FILL_ALPHA, draft.appearance, draft.tracker,
                        { history.change(draft.copy(tracker = it)) })
                }
            }
        }
        compose.onNodeWithContentDescription("卡片底色不透明度")
            .performTouchInput { swipe(center.copy(x = width * 0.95f), center, durationMillis = 500) }
        val afterDrag = compose.runOnIdle {
            assertEquals(listOf(history.current), saved)
            val alpha = history.current.tracker.cardSurfaceOpacity
            assertTrue(alpha in 0.1f..0.9f)
            assertEquals(base.tracker.copy(cardSurfaceOpacity = alpha), history.current.tracker)
            history.current
        }
        compose.onNodeWithContentDescription("减少卡片底色不透明度").performClick()
        compose.runOnIdle {
            assertEquals(2, saved.size)
            history.undo()
            assertEquals(afterDrag, history.current)
            history.undo()
            assertEquals(base, history.current)
            assertFalse(history.canUndo)
            history.redo()
            assertEquals(afterDrag, history.current)
        }
    }

    @Test fun repeatedSliderTicksPreviewWithoutEvictingEarlierHistoryOrWritingDraft() {
        val saved = mutableListOf<VisualDraft>()
        val history = History(base) { saved.add(it) }
        val slider = Any()
        val initial = base.titleTypography("book", size = 16)
        history.change(initial)
        repeat(100) { n ->
            val next = initial.copy(tracker = initial.tracker.copy(ratingFillOpacity = n / 100f))
            history.updateSlider(slider) { history.change(next) }
            assertEquals(next, history.current)
        }
        history.finishSlider(Any())
        assertEquals(listOf(initial), saved)
        history.finishSlider(slider)
        assertEquals(2, saved.size)
        history.undo()
        assertEquals(initial, history.current)
        history.undo()
        assertEquals(base, history.current)
        history.updateSlider(slider) { history.change(initial) }
        history.updateSlider(slider) { history.change(base) }
        history.finishSlider(slider)
        assertFalse(history.canUndo)
        assertTrue(history.canRedo)
    }

    @Test fun disposingSliderAfterDiscardCannotRecreateRecovery() {
        val recovery = DraftRecovery(RuntimeEnvironment.getApplication())
        recovery.clear()
        val editor = VisualController(recovery)
        editor.begin(base)
        val history = requireNotNull(editor.history)
        val slider = Any()
        history.change(base.titleTypography("book", size = 18))
        history.updateSlider(slider) { history.change(base.copy(tracker = base.tracker.copy(cardSurfaceOpacity = 0f))) }
        editor.close()
        history.finishSlider(slider)
        assertNull(recovery.read(base))
    }

    @Test fun earlySnapshotDefaultsCannotReplaceNavigationWithoutExplicitOptIn() {
        val context: Application = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("collection_visual_draft", Context.MODE_PRIVATE)
        val recovery = DraftRecovery(context)
        val live = base.copy(appearance = base.appearance.copy(floatingBarBottomMargin = 37, floatingBarOpacity = 0.7f))
        try {
            recovery.checkpoint(base.titleTypography("all", size = 17))
            val json = JSONObject(requireNotNull(prefs.getString("draft", null)))
            json.remove("visualDraftVersion")
            json.getJSONObject("tracker").apply {
                remove("detailTitleSizeSp")
                remove("cardSurfaceOpacity")
                remove("statusFillOpacity")
                remove("ratingFillOpacity")
            }
            prefs.edit().putString("draft", json.toString()).apply()
            val safe = requireNotNull(recovery.read(live))
            assertEquals(17, safe.tracker.cardTitleSizeSp)
            assertEquals(live.appearance, safe.appearance)
            assertEquals(base.appearance.floatingBarBottomMargin, recovery.extendedRecovery?.appearance?.floatingBarBottomMargin)
            recovery.checkpoint(safe.copy(appearance = safe.appearance.copy(floatingBarBottomMargin = 0)))
            assertEquals(0, recovery.read(live)?.appearance?.floatingBarBottomMargin)
            assertNull(recovery.extendedRecovery)
        } finally {
            recovery.clear()
        }
    }

    @Test fun oldDraftInheritsAbsentFillKeysButExplicitZeroSurvives() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("collection_visual_draft", Context.MODE_PRIVATE)
        val recovery = DraftRecovery(context)
        val current = base.copy(tracker = base.tracker.copy(cardSurfaceOpacity = 0.25f))
        try {
            recovery.checkpoint(base.titleTypography("all", size = 17))
            val json = JSONObject(requireNotNull(prefs.getString("draft", null)))
            json.getJSONObject("tracker").apply {
                remove("cardSurfaceOpacity")
                remove("statusFillOpacity")
                put("ratingFillOpacity", 0)
            }
            prefs.edit().putString("draft", json.toString()).apply()
            val restored = requireNotNull(recovery.read(current))
            assertEquals(current.tracker.copy(cardTitleSizeSp = 17, ratingFillOpacity = 0f), restored.tracker)
        } finally {
            recovery.clear()
        }
    }

    @Test fun nonCollectionCardsCannotEditUnrelatedBadgeSizeAndProgressHasNoEmptyGroup() {
        for (page in listOf(VisualPage.GAME, VisualPage.AUDIO, VisualPage.SERIES_SHELF)) {
            assertFalse(FocusAttr.CARD_INFO_SCALE in focusAttributesFor(page, Part.CARD))
            for (part in listOf(Part.CARD, Part.PROGRESS)) {
                val groups = VisualCapabilities.groupsFor(page, part)
                assertEquals(VisualCapabilities.supportsFocus(page, part), groups.isNotEmpty())
                for (group in groups) assertTrue(VisualCapabilities.attrsForGroup(page, part, group).isNotEmpty())
            }
        }
    }

    @Test fun componentAndFocusWarnThatFillsAreSharedEvenInLocalMode() {
        for ((part, attr) in listOf(Part.CARD to FocusAttr.CARD_FILL_ALPHA,
            Part.STATUS to FocusAttr.STATUS_FILL_ALPHA, Part.RATING to FocusAttr.RATING_FILL_ALPHA)) {
            for (page in listOf(VisualPage.TRACKER, VisualPage.SERIES_DETAIL)) {
                val component = VisualCapabilities.describeScope(page, part, true, "book", tab = VisualPanelTab.COMPONENT)
                assertEquals(component, VisualCapabilities.describeScope(page, part, true, "book", attr = attr))
                assertTrue(component.contains("通用"))
            }
        }
        val disabled = VisualDraft(AppearanceSettings(statusChipFilled = false), TrackerSettings())
        assertTrue(isFocusAttrModified(FocusAttr.STATUS_FILL_ALPHA, disabled, Part.STATUS, "book", "book:bento"))
    }
}
