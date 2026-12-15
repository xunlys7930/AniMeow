package com.animeow.app.ui.search

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SeriesEntity
import com.animeow.app.ui.components.AnimeSharedOrigin
import com.animeow.app.ui.components.AnimeSharedTransitionState
import com.animeow.app.ui.components.LocalAnimeSharedTransitionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class GlobalSearchNavigationUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun searchRowRemembersQueryAndOpensTheSelectedIdEvenWhenSiblingTitlesMatch() {
        val series = SeriesEntity(id = 80L, name = "星空")
        val main = AnimeEntity(id = 11L, title = "序章", seriesId = series.id)
        val siblings = listOf(
            main.copy(id = 12L, title = "续篇"),
            main.copy(id = 13L, title = "续篇"),
        )
        val shared = AnimeSharedTransitionState()
        siblings.forEach { shared.markOpening(it.id, AnimeSharedOrigin.MAIN) }
        val events = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalAnimeSharedTransitionState provides shared) {
                MaterialTheme {
                    AnimeSearchRow(
                        anime = main,
                        series = series,
                        siblings = siblings,
                        rememberQuery = { events.add("remember") },
                        onSeriesClick = { events.add("series/$it") },
                        onAnimeClick = { events.add("anime/$it") },
                    )
                }
            }
        }

        compose.onAllNodesWithText("续篇")[1].performClick()
        compose.runOnIdle {
            assertNull(shared.originFor(13L))
            assertEquals(AnimeSharedOrigin.MAIN, shared.originFor(12L))
        }
        compose.onAllNodesWithText("续篇")[0].performClick()
        compose.onNodeWithText("序章").performClick()
        compose.onNodeWithText("同系列 · 星空").performClick()
        compose.runOnIdle {
            assertEquals(AnimeSharedOrigin.SEARCH, shared.originFor(11L))
            assertEquals(
                listOf("remember", "anime/13", "remember", "anime/12", "remember", "anime/11", "remember", "series/80"),
                events,
            )
        }
    }
}
