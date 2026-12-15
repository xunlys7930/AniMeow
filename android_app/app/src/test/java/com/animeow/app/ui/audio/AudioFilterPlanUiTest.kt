package com.animeow.app.ui.audio

import android.app.Application
import android.app.Instrumentation
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelStore
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.audio.AudioWork
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.preferences.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w420dp-h1100dp-xhdpi")
class AudioFilterPlanUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun switchingPlansRestoresTagAndSortAndLegacyPlansClearBoth() {
        val singleton = AniMeowDatabase::class.java.getDeclaredField("instance").apply { isAccessible = true; set(null, null) }
        val app = Instrumentation.newApplication(AniMeowApplication::class.java, RuntimeEnvironment.getApplication()) as AniMeowApplication
        val store = ViewModelStore()
        try {
            runBlocking {
                val dao = app.database.audioWorkDao()
                dao.insert(AudioWork(title = "海风", tags = "自然，风", listenedSeconds = 60, updatedAt = "2026-12-02"))
                dao.insert(AudioWork(title = "海浪", tags = "海, 自然", listenedSeconds = 600, updatedAt = "2026-12-01"))
                dao.insert(AudioWork(title = "小提琴", tags = "音乐," + (1..14).joinToString(",") { "样本$it" }, listenedSeconds = 900, updatedAt = "2026-12-03"))
                val prefs = CollectionFilterPreferences(app)
                prefs.restore(JSONArray())
                val saved = CollectionFilterConditions(tags = listOf("自然"), sort = "listened")
                prefs.save(CollectionFilterPlan("tag", "自然长听", "audio", saved))
                prefs.save(CollectionFilterPlan("old", "旧方案", "audio", CollectionFilterConditions()))
                prefs.save(CollectionFilterPlan("gone", "已失效", "audio", saved.copy(tags = listOf("已删除"))))
            }
            val model = AudioWorkViewModel(app)
            store.put("audio", model)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                controller.get().setContent { MaterialTheme { Surface { AudioWorkScreen(viewModel = model) } } }
                controller.visible()
                fun waitText(text: String) = compose.waitUntil(10000) {
                    compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
                }
                fun above(first: String, second: String) {
                    compose.waitForIdle()
                    assertTrue(compose.onNodeWithText(first).fetchSemanticsNode().boundsInRoot.top <
                        compose.onNodeWithText(second).fetchSemanticsNode().boundsInRoot.top)
                }
                waitText("小提琴")
                compose.onNodeWithText("收藏筛选方案").performClick()
                waitText("自然长听")
                compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasContentDescription("应用方案已失效"))
                compose.onNodeWithContentDescription("应用方案已失效").assertIsNotEnabled()
                compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasContentDescription("应用方案自然长听"))
                compose.onNodeWithContentDescription("应用方案自然长听").performClick()
                waitText("筛选方案：自然长听")
                compose.onNodeWithText("标签：自然 ×").assertExists()
                compose.onNodeWithText("排序：已听时长").assertExists()
                compose.onNodeWithText("小提琴").assertDoesNotExist()
                above("海浪", "海风")
                compose.onNodeWithText("筛选方案：自然长听").performClick()
                compose.onNodeWithContentDescription("应用方案旧方案").performClick()
                waitText("小提琴")
                compose.onNodeWithText("标签：自然 ×").assertDoesNotExist()
                compose.onNodeWithText("排序：最近更新").assertExists()
                above("小提琴", "海风")
                compose.onNodeWithText("全部标签").performClick()
                compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("样本9")
                compose.onNode(hasText("样本9") and hasAnyAncestor(isDialog()) and hasSetTextAction().not()).performClick()
                waitText("标签：样本9 ×")
                compose.onNodeWithText("海风").assertDoesNotExist()
                compose.onNodeWithText("小提琴").assertExists()
                compose.onNode(hasSetTextAction()).performTextInput("海风")
                waitText("没有符合条件的音声")
                compose.onNodeWithText("清除筛选").performClick()
                waitText("海风")
                compose.onNodeWithText("标签：样本9 ×").assertDoesNotExist()
            }
        } finally {
            store.clear()
            app.database.close()
            singleton.set(null, null)
        }
    }
}
