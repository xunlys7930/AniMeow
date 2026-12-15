package com.animeow.app.ui.manual

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.createGraph
import com.animeow.app.ui.maintenance.UpdateViewModel
import com.animeow.app.ui.navigation.*
import com.animeow.app.ui.preferences.customizationControlTarget
import com.animeow.app.ui.preferences.customizationSection
import com.animeow.app.ui.theme.AppearanceSettings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h680dp-xhdpi")
class ManualActionsTest {
    @get:Rule val compose = createComposeRule()
    private val sections = manualSections()
    private val actions = sections.flatMap { it.entries }.mapNotNull { entry ->
        manualDestination(entry.title)?.let { entry to it }
    }

    @Test fun everyRoutedCardInvokesExactlyItsNamedActionAndCanBeFoundByTitle() {
        val shown = mutableStateOf(actions.first().first)
        val routes = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ManualEntryCard(shown.value, { routes.add(it) }, { fail("意外打开最近阅读") })
                }
            }
        }
        for ((entry, action) in actions) {
            assertEquals(entry.title, filterManualSections(sections, entry.title, null).first().entries.first().title)
            compose.runOnIdle { shown.value = entry }
            compose.onNodeWithText(action.first).performScrollTo().assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(entry.title, listOf(action.second), routes.toList()); routes.clear() }
        }
        println("Manual actionable cards: ${actions.size}, distinct destinations: ${actions.map { it.second.second }.distinct().size}")
        assertTrue(actions.size >= 50)
    }

    @Test fun featureDestinationsNavigateAndReturnWithRealArguments() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { activity ->
            val controller = NavHostController(activity.get())
            controller.setLifecycleOwner(activity.get())
            controller.setViewModelStore(activity.get().viewModelStore)
            controller.navigatorProvider.addNavigator(ComposeNavigator())
            val update = androidx.lifecycle.ViewModelProvider(activity.get())[UpdateViewModel::class.java]
            controller.graph = controller.createGraph(startDestination = LIBRARY_MANAGEMENT_ROUTE) {
                libraryRoutes(controller, AppearanceSettings(), Color.Transparent)
                preferenceRoutes(controller)
                searchRoutes(controller, AppearanceSettings())
                animeRoutes(controller, AppearanceSettings(), false, {}, {}, {}, {})
                maintenanceRoutes(controller, update)
                profileRoutes(controller, AppearanceSettings(), null) {}
            }
            val origin = controller.currentBackStackEntry
            for ((entry, action) in actions) {
                val route = action.second
                controller.navigate(route)
                val current = requireNotNull(controller.currentBackStackEntry)
                assertNotSame(entry.title, origin, current)
                val uri = android.net.Uri.parse(route)
                for (key in uri.queryParameterNames) {
                    assertEquals("${entry.title}/$key", uri.getQueryParameter(key), current.arguments?.get(key)?.toString())
                }
                if (route.startsWith("$PROFILE_TOOLS_ROUTE?")) {
                    assertTrue(entry.title, com.animeow.app.ui.screens.toolSectionIndex(current.arguments?.getString("section")) > 0)
                }
                if (route.startsWith("$CUSTOMIZATION_ROUTE?")) {
                    val section = current.arguments?.getString("section")
                    assertNotNull(entry.title, customizationSection(section))
                    val query = current.arguments?.getString("query").orEmpty()
                    if (query.isNotBlank()) assertEquals(entry.title, section, customizationControlTarget(query)?.section)
                }
                assertTrue(entry.title, controller.popBackStack())
                assertSame(entry.title, origin, controller.currentBackStackEntry)
            }
        }
    }

    @Test fun playbackAndReaderActionsUseOnlyTheRequestedLocalDestination() {
        val entries = sections.flatMap { it.entries }.associateBy { it.title }
        val shown = mutableStateOf(entries.getValue("播放历史"))
        var recent = 0
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ManualEntryCard(shown.value, { fail("不应打开其他页面") }, { recent++ })
                }
            }
        }
        val app = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
        for (title in listOf("播放历史", "动画离线缓存", "下载批量处理与清理")) {
            compose.runOnIdle { shown.value = entries.getValue(title) }
            val history = title == "播放历史"
            compose.onNodeWithText(if (history) "查看播放历史" else "打开下载管理")
                .performScrollTo().performClick()
            compose.runOnIdle {
                val intent = requireNotNull(app.nextStartedActivity)
                assertEquals(com.animeow.app.ui.playback.PlaybackActivity::class.java.name, intent.component?.className)
                assertEquals(history, intent.getBooleanExtra("history", false))
            }
        }
        compose.runOnIdle { shown.value = entries.getValue("最近阅读") }
        compose.onNodeWithText("查看最近阅读").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, recent); assertNull(app.nextStartedActivity) }
    }

    @Test fun newAppearanceQuestionsFindARelevantControl() {
        for ((query, key) in mapOf("去掉白框" to "card-surface-opacity", "状态角标透明度" to "status-fill-opacity",
                "评分填充色透明度" to "rating-fill-opacity", "导航栏距离屏幕底部" to "nav-bottom-gap")) {
            val entry = filterManualSections(sections, query, null).first().entries.first()
            val route = requireNotNull(manualDestination(entry.title)).second
            val target = android.net.Uri.parse(route).getQueryParameter("query").orEmpty()
            assertEquals(query, key, customizationControlTarget(target)?.key)
        }
    }
}
