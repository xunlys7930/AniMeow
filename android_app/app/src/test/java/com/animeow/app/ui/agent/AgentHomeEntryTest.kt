package com.animeow.app.ui.agent

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.agent.runtime.ActiveRunState
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class AgentHomeEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun coldToolbarNeedsNoAgentDatabaseAndRestoresOnlyTheBusyIndicator() {
        // Never attach the synthetic Application. No real startup jobs or network calls.
        val app = AniMeowApplication()
        fun field(name: String) = app.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(app)
        @Suppress("UNCHECKED_CAST")
        val runs = field("agentRuns") as MutableStateFlow<Map<Long, ActiveRunState>>
        val visible = mutableStateOf(true)
        var opens = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionLevel provides MotionLevel.REDUCED) {
                    if (visible.value) AgentHomeEntry(busy = app.agentBusy) { opens++ }
                }
            }
        }
        val idle = compose.onNodeWithContentDescription("AI 助手")
        val working = compose.onNodeWithContentDescription("AI 助手，正在回复")
        idle.assertIsDisplayed()
        compose.runOnIdle { runs.value = mapOf(1L to ActiveRunState(1L), 2L to ActiveRunState(2L)) }
        working.assertIsDisplayed().performClick()
        compose.runOnIdle { visible.value = false }
        working.assertDoesNotExist()
        compose.runOnIdle {
            runs.value = mapOf(2L to ActiveRunState(2L, streamingContent = "合成回复"))
            visible.value = true
        }
        working.assertIsDisplayed()
        compose.runOnIdle { runs.value = emptyMap() }
        idle.assertIsDisplayed()
        assertEquals(1, opens)
        for (property in listOf("agentDatabase", "agentRunManager", "agentSettingsPreferences")) {
            assertFalse((field(property + "\$delegate") as Lazy<*>).isInitialized())
        }
    }
}
