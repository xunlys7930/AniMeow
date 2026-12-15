package com.animeow.app.ui.preferences

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.animeow.app.data.preferences.BentoCollectionLayout
import com.animeow.app.data.preferences.ConfigurationBundle
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.AppearanceSuite
import com.animeow.app.ui.theme.HomeLayout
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
class HomePagePreviewTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val base = ConfigurationBundle(AppearanceSettings())
    private var draft by mutableStateOf(AppearanceSuite.QUIET.preview(base))

    private fun preview(verify: () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                AniMeowTheme(draft.appearance) {
                    HomePagePreview(draft.appearance, requireNotNull(draft.tracker))
                }
            }
            controller.visible()
            compose.waitForIdle()
            verify()
        }
    }

    private fun assertCards(count: Int, grid: Boolean) {
        // All tracker cards expose their selection state. Inspect even static preview descendants.
        val cards = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false),
            useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(count, cards.size)
        assertTrue(cards.all { it.width > 0 && it.height > 0 })
        cards.zipWithNext().forEach { (first, next) ->
            if (grid) {
                assertEquals(first.top, next.top, 1f)
                assertTrue(first.right <= next.left)
            } else {
                assertEquals(first.left, next.left, 1f)
                assertTrue(first.bottom <= next.top)
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        if (count >= 2) {
            val title = compose.onNodeWithText("乘风越过群山的旅人 第二季", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val card = cards[1]
            assertTrue(title.left >= card.left && title.right <= card.right && title.bottom <= card.bottom)
        }
    }

    @Test fun fourSuitesUseActualCollectionCards() = preview {
        assertCards(3, grid = true)
        compose.runOnIdle { draft = AppearanceSuite.GLASS.preview(base) }
        assertCards(3, grid = true)
        compose.runOnIdle { draft = AppearanceSuite.SAKUGA.preview(base) }
        assertCards(2, grid = false)
        compose.runOnIdle { draft = AppearanceSuite.BUNKOBON.preview(base) }
        assertCards(3, grid = false)
        compose.onNodeWithText("8/12", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun changesFollowBentoLayoutGridWidthAndFontScale() = preview {
        compose.runOnIdle {
            draft = draft.copy(tracker = requireNotNull(draft.tracker).copy(bentoCollectionLayout = BentoCollectionLayout.COMPACT))
        }
        assertCards(3, grid = false)
        for (columns in 2..6) {
            compose.runOnIdle {
                draft = draft.copy(appearance = draft.appearance.copy(gridColumns = columns),
                    tracker = requireNotNull(draft.tracker).copy(bentoCollectionLayout = BentoCollectionLayout.GRID))
            }
            assertCards(columns, grid = true)
        }
        compose.runOnIdle { draft = draft.copy(appearance = draft.appearance.copy(fontScale = 1.4f)) }
        assertCards(2, grid = true)
        compose.runOnIdle { draft = draft.copy(appearance = draft.appearance.copy(homeLayout = HomeLayout.CARD_FEED)) }
        assertCards(1, grid = false)
    }
}
