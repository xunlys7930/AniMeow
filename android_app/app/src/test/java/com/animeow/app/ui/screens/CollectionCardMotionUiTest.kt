package com.animeow.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SUBJECT_TYPE_BOOK
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.SwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class CollectionCardMotionUiTest {
    @get:Rule val compose = createComposeRule()

    private val item = AnimeEntity(id = 1, title = "测试卷", watchedEpisodes = 2, totalEpisodes = 10)

    private fun stepFrames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    fun progressAnimatesOnlyActualChangesAndRetargetsWithoutRecomposingItsHost() {
        val anime = mutableStateOf(item)
        lateinit var progress: State<Float>
        var commits = 0
        compose.setContent {
            CompositionLocalProvider(LocalMotionLevel provides MotionLevel.FULL) {
                progress = rememberCollectionProgress(anime.value)
                SideEffect { commits++ }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            assertEquals(0.2f, progress.value, 0f)
            compose.runOnIdle { anime.value = item.copy(watchedEpisodes = 8) }
            stepFrames(4)
            assertTrue(progress.value > 0.2f && progress.value < 0.8f)
            val before = commits
            stepFrames(3)
            assertEquals(before, commits)
            compose.runOnIdle { anime.value = item.copy(watchedEpisodes = 4) }
            stepFrames(20)
            assertEquals(0.4f, progress.value, 0.0001f)
            compose.runOnIdle { anime.value = item.copy(watchedEpisodes = 9) }
            stepFrames(3)
            compose.runOnIdle { anime.value = item.copy(id = 2, watchedEpisodes = 1) }
            stepFrames(2)
            assertEquals(0.1f, progress.value, 0f)
            stepFrames(20)
            assertEquals(0.1f, progress.value, 0f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun reducedAndDisabledMotionSnapEvenDuringAnExistingAnimation() {
        val level = mutableStateOf(MotionLevel.FULL)
        val anime = mutableStateOf(item)
        lateinit var progress: State<Float>
        compose.setContent {
            CompositionLocalProvider(LocalMotionLevel provides level.value) {
                progress = rememberCollectionProgress(anime.value)
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { anime.value = item.copy(watchedEpisodes = 8) }
            stepFrames(3)
            compose.runOnIdle { level.value = MotionLevel.REDUCED }
            stepFrames(2)
            assertEquals(0.8f, progress.value, 0f)
            for (motion in listOf(MotionLevel.REDUCED, MotionLevel.NONE)) {
                compose.runOnIdle {
                    level.value = motion
                    anime.value = item.copy(watchedEpisodes = 12)
                }
                stepFrames(2)
                assertEquals(1f, progress.value, 0f)
                compose.runOnIdle { anime.value = item.copy(totalEpisodes = 0) }
                stepFrames(2)
                assertEquals(0f, progress.value, 0f)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun shortDragShowsActualDirectionAndBookUnitWithoutOfferingIdleTrashOrCommitting() {
        val actions = mutableListOf<SwipeAction>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(300.dp, 80.dp).testTag("card")) {
                    SwipeActionContainer(
                        anime = item.copy(subjectType = SUBJECT_TYPE_BOOK),
                        startAction = SwipeAction.INCREMENT,
                        endAction = SwipeAction.TRASH,
                        enabled = true,
                        hapticEnabled = false,
                        soundEnabled = false,
                        onAction = { _, action -> actions.add(action) },
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        val card = compose.onNodeWithTag("card")
        compose.onNodeWithText("移入回收站").assertDoesNotExist()
        for (direction in listOf(1f, -1f)) {
            card.performTouchInput {
                down(center)
                repeat(4) { moveBy(Offset(width * direction * 0.08f, 0f)) }
            }
            compose.onNodeWithText(if (direction > 0) "+1 话" else "移入回收站").assertExists()
            compose.onNodeWithText(if (direction > 0) "移入回收站" else "+1 话").assertDoesNotExist()
            card.performTouchInput { cancel() }
            compose.waitForIdle()
            compose.onNodeWithText("移入回收站").assertDoesNotExist()
            compose.onNodeWithText("+1 话").assertDoesNotExist()
            assertTrue(actions.isEmpty())
        }
    }

    @Test
    fun seriesCoverStopsScanningWhenVisibleLayersAreFull() {
        val urls = listOf(null, " ", "main", "second", "second", "third")
        var reads = 0
        val members = object : AbstractList<AnimeEntity>() {
            override val size = 10_000
            override fun get(index: Int): AnimeEntity {
                reads++
                return item.copy(coverUrl = urls[index])
            }
        }
        assertEquals(listOf("main"), stackedSeriesCoverUrls("main", members, 1))
        assertEquals(0, reads)
        assertEquals(listOf("main", "second", "third"), stackedSeriesCoverUrls("main", members, 3))
        assertEquals(6, reads)
        assertEquals(listOf("main", "second"), stackedSeriesCoverUrls(null, members, 2))
    }
}
