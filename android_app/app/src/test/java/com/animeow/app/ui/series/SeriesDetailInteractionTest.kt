package com.animeow.app.ui.series

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SeriesLinkedCrossMediaEntry
import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.FieldStyle
import com.animeow.app.data.preferences.SeriesHeroElement
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.visual.History
import com.animeow.app.ui.visual.VisualDraft
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h800dp-xhdpi")
class SeriesDetailInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val appearance = AppearanceSettings(fontScale = 1.4f, motionLevel = MotionLevel.NONE)

    @Test fun heroTitleResizesWithoutChangingShelfStyleAndSurvivesUndoRedoAndRestore() {
        val base = VisualDraft(appearance, TrackerSettings())
            .styledByKey("series_title", "series", FieldStyle(scale = 90))
        val history = History(base)
        compose.setContent {
            AniMeowTheme(appearance) {
                SeriesHero(
                    seriesId = 1L, sharedOrigin = null, seriesName = "系列名", description = null,
                    coverUrl = null, itemCount = 1, watchingCount = 1, watched = 0, total = 0,
                    onCoverClick = {}, onEdit = {}, onChooseCover = {},
                    styles = CardStyles.decode(history.current.tracker.visualStyles),
                )
            }
        }
        fun height() = compose.onNodeWithText("系列名").getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val initial = height()
        compose.runOnIdle {
            history.change(base.styledByKey(SeriesHeroElement.TITLE.key, "series", FieldStyle(scale = 130)))
        }
        val resized = height()
        org.junit.Assert.assertTrue(resized > initial)
        compose.runOnIdle { history.undo() }
        assertEquals(initial, height())
        compose.runOnIdle { history.redo() }
        assertEquals(resized, height())
        val restored = CardStyles.decode(CardStyles.normalize(history.current.onto(base).tracker.visualStyles))
        assertEquals(90, restored.getValue("series.series_title").scale)
        assertEquals(130, SeriesHeroElement.TITLE.percent(restored))
        assertEquals(100, SeriesHeroElement.SUMMARY.percent(restored))
        assertEquals(100, SeriesHeroElement.COVER.percent(restored))
    }

    @Test fun bothHeroActionsFitAlongsideEachOtherWithLongTitleAndLargeType() {
        var edits = 0
        var covers = 0
        compose.setContent {
            AniMeowTheme(appearance) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    SeriesHero(
                        seriesId = 1L, sharedOrigin = null, seriesName = "合成测试系列长标题".repeat(8),
                        description = "内容简介".repeat(12), coverUrl = null,
                        itemCount = 312, watchingCount = 101, watched = 100, total = 240,
                        onCoverClick = {}, onEdit = { edits++ }, onChooseCover = { covers++ },
                    )
                }
            }
        }
        for (label in listOf("编辑资料", "系列封面")) {
            compose.onNodeWithText(label).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .performTouchInput { click() }
        }
        compose.runOnIdle {
            assertEquals(1, edits)
            assertEquals(1, covers)
        }
    }

    @Test fun searchCanBeFocusedClearedAndClosedOverDeepGridWithoutScrollingIt() {
        var query by mutableStateOf("")
        var closed = false
        var focus by mutableStateOf(true)
        compose.setContent {
            AniMeowTheme(appearance) {
                Column {
                    SeriesSearchBar(query, focus, { focus = false }, { query = it }, { closed = true })
                    LazyVerticalGrid(GridCells.Fixed(2), state = rememberLazyGridState(150)) {
                        items(300) { Text("成员$it", Modifier.height(96.dp)) }
                    }
                }
            }
        }
        compose.onNode(hasSetTextAction()).assertIsDisplayed().assertIsFocused().performTextInput("测试")
        compose.onNodeWithContentDescription("清空搜索").performClick()
        compose.onNodeWithContentDescription("关闭系列搜索").performClick()
        compose.onNodeWithText("成员150").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("", query)
            assertEquals(true, closed)
        }
    }

    @Test fun linkedManagementIsBlockedDuringSelectionAndAvailableAfterwards() {
        var selecting by mutableStateOf(true)
        var opens = 0
        val game = SeriesLinkedCrossMediaEntry("GAME", "local", 1, "测试游戏", "", "在玩")
        compose.setContent {
            AniMeowTheme(appearance) {
                Box(Modifier.width(140.dp)) {
                    SeriesCrossMediaCard(game, 0.7f, enabled = !selecting) { opens++ }
                }
            }
        }
        compose.onNodeWithText(game.title).assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, opens); selecting = false }
        compose.onNodeWithText(game.title).assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun roleRemainsVisibleWithOverlayTitleAndNoProgress() {
        compose.setContent {
            AniMeowTheme(appearance) {
                Box(Modifier.width(140.dp)) {
                    SeriesAnimeCard(
                        AnimeEntity(id = 1, title = "外传作品", seriesRole = "番外"),
                        appearance.copy(showProgress = false, coverTitlePosition = CoverTitlePosition.OVERLAY),
                        TrackerSettings(showCoverStatus = true, showCoverSubjectType = false),
                        Color.Blue, selected = false, onClick = {}, onLongClick = {},
                    )
                }
            }
        }
        compose.onNodeWithText("番外").assertIsDisplayed()
    }
}
