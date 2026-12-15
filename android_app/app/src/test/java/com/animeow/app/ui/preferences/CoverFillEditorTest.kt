package com.animeow.app.ui.preferences

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.animeow.app.data.preferences.StatusBadgeBackground
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.RatingBadgeColorStyle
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
class CoverFillEditorTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val original = TrackerSettings(
        infoLightBackgroundOpacity = 0.8f,
        statusBadgeBackground = StatusBadgeBackground.CUSTOM,
        statusBadgeCustomColor = 0x80446688,
    )
    private var tracker by mutableStateOf(original)
    private val commits = mutableListOf<CoverFillTarget>()
    private var preview by mutableStateOf(true)

    @Test fun previewRevealIsExplicitAndOnlyChangesTheRequestedLayer() {
        val hidden = AppearanceSettings(showTitle = false, showStatus = false, statusChipFilled = false, showRating = false)
        val value = original.copy(showCoverRating = false, showCoverStatus = false, ratingFillOpacity = 0f)
        var settings by mutableStateOf(hidden)
        tracker = value
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                AniMeowTheme(settings) {
                    CoverFillEditor(settings, tracker, false, "", {}, { target ->
                        val next = target.reveal(settings, tracker)
                        settings = next.first
                        tracker = next.second
                    }) { target, alpha -> tracker = target.update(tracker, alpha) }
                }
            }
            controller.visible()
            compose.onNodeWithText("状态").performClick()
            compose.onNodeWithContentDescription("状态底色设为50%").performClick()
            compose.runOnIdle {
                assertEquals(hidden, settings)
                assertEquals(value.copy(statusFillOpacity = 0.5f), tracker)
            }
            compose.onNodeWithText("显示封面状态并开启填充").performClick()
            compose.onNodeWithText("显示封面状态并开启填充").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(hidden.copy(showStatus = true, statusChipFilled = true), settings)
                assertEquals(value.copy(showCoverStatus = true, statusFillOpacity = 0.5f), tracker)
            }
            compose.onNodeWithText("评分").performClick()
            compose.onNodeWithText("在封面显示评分").performClick()
            compose.runOnIdle { assertTrue(settings.showRating && tracker.showCoverRating); assertEquals(0f, tracker.ratingFillOpacity) }
            compose.onNodeWithText("卡片").performClick()
            compose.onNodeWithText("在封面下显示标题").performClick()
            compose.runOnIdle { assertTrue(settings.showTitle) }
        }
    }

    private fun scene(focus: String = "", scale: Float = 1f, test: () -> Unit) {
        val settings = AppearanceSettings(fontScale = scale, ratingBadgeColorStyle = RatingBadgeColorStyle.TRANSPARENT_DARK)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                AniMeowTheme(settings) {
                    CoverFillEditor(settings, tracker, preview, focus, {}, {}) { target, value ->
                        commits.add(target)
                        tracker = target.update(tracker, value)
                    }
                }
            }
            controller.visible()
            compose.waitForIdle()
            test()
        }
    }

    private fun slider(target: CoverFillTarget) = compose.onNodeWithContentDescription(target.title)

    private fun SemanticsNodeInteraction.value() =
        fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    @Test fun exactShortcutsPreserveOtherLayersAndCanPinInheritedOpacity() = scene {
        compose.onNodeWithContentDescription("卡片底色设为0%").performClick()
        compose.onNodeWithText("评分").performClick()
        compose.onNodeWithContentDescription("评分底色设为50%").performClick()
        compose.onNodeWithText("状态").performClick()
        compose.onNodeWithContentDescription("状态底色设为100%").performClick()
        compose.waitForIdle()
        assertEquals(original.copy(cardSurfaceOpacity = 0f, ratingFillOpacity = 0.5f, statusFillOpacity = 1f), tracker)
        assertEquals(3, commits.size)
        compose.onNodeWithText("卡片").performClick()
        assertEquals(0f, slider(CoverFillTarget.CARD).value(), 0.001f)
    }

    @Test fun draggingChangesTheSampleBeforeCommittingOnceOnRelease() = scene {
        val node = slider(CoverFillTarget.CARD)
        compose.onNodeWithTag("cover-fill-preview").assertIsDisplayed()
        node.performTouchInput {
            down(Offset(width * 0.92f, center.y))
            moveTo(Offset(width * 0.62f, center.y))
            moveTo(Offset(width * 0.34f, center.y))
        }
        compose.waitForIdle()
        val draft = node.value()
        assertTrue(draft in 0.1f..0.6f)
        assertTrue(commits.isEmpty())
        assertEquals(original, tracker)
        node.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(CoverFillTarget.CARD), commits)
        assertEquals(original.copy(cardSurfaceOpacity = draft), tracker)
        compose.onNodeWithContentDescription("还原卡片底色").performClick()
        compose.waitForIdle()
        assertEquals(original, tracker)
    }

    @Test fun resetRestoresOnlyTheSelectedLayerAndResumesInheritance() = scene("status-fill-opacity", 1.4f) {
        compose.onNodeWithTag("setting-control-status-fill-opacity").assertIsDisplayed()
        val status = slider(CoverFillTarget.STATUS)
        assertEquals(0.8f * 128f / 255f, status.value(), 0.001f)
        status.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithText("评分").performClick()
        val rating = slider(CoverFillTarget.RATING)
        assertEquals(0.5f, rating.value(), 0.001f)
        rating.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.waitForIdle()
        assertEquals(original.copy(statusFillOpacity = 0f, ratingFillOpacity = 1f), tracker)
        compose.onNodeWithContentDescription("还原评分底色").performClick()
        compose.waitForIdle()
        assertEquals(original.copy(statusFillOpacity = 0f), tracker)
        compose.onNodeWithText("状态").performClick()
        compose.onNodeWithContentDescription("还原状态底色").performClick()
        compose.waitForIdle()
        assertEquals(original, tracker)
        compose.runOnIdle { preview = false }
        compose.onNodeWithTag("cover-fill-preview").assertDoesNotExist()
        slider(CoverFillTarget.STATUS).assertIsDisplayed()
    }
}
