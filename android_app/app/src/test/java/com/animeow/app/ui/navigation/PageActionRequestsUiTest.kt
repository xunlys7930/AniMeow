package com.animeow.app.ui.navigation

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageActionRequestsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun recordAndCalendarRoutesResolveSpecificEventsAndLegacyLinks() {
        lateinit var nav: NavHostController
        val restore = StateRestorationTester(compose)
        restore.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") { Text("首页") }
                composable(WORK_RECORDS_PATTERN, arguments = workRecordsArguments) { Text("记录") }
                composable(calendarWatchDateRoutePattern, arguments = calendarWatchArguments) { Text("日历") }
            }
        }
        val date = java.time.LocalDate.of(2026, 12, 31)
        val eventId = "rewatch-同名/5?x=1&y=2"
        fun go(route: String) {
            compose.runOnIdle { nav.navigate(route) }
            compose.waitForIdle()
        }
        go(WORK_RECORDS_ROUTE)
        compose.runOnIdle { assertEquals(0L, nav.currentBackStackEntry?.arguments?.getLong("work")) }
        go(calendarWatchDateRoute(date))
        compose.runOnIdle {
            assertEquals(date.toString(), nav.currentBackStackEntry?.arguments?.getString(CALENDAR_WATCH_DATE_ARG))
            assertNull(nav.currentBackStackEntry?.arguments?.getString(WATCH_EVENT_ARG))
        }
        go(calendarWatchDateRoute(date, eventId))
        compose.runOnIdle { assertEquals(eventId, nav.currentBackStackEntry?.arguments?.getString(WATCH_EVENT_ARG)) }
        go(workRecordsRoute(7, 5, eventId))
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            val args = nav.currentBackStackEntry?.arguments
            assertEquals(7L, args?.getLong("work"))
            assertEquals(5, args?.getInt("episode"))
            assertEquals(eventId, args?.getString(WATCH_EVENT_ARG))
        }
    }

    @Test fun realEditorSaveOnProfileReleasesNavigationAndPersistsItsOwnDensity() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val profiles = com.animeow.app.data.preferences.ConfigurationProfileRepository(context)
        val before = kotlinx.coroutines.runBlocking { profiles.snapshotCurrent() }
        val compact = com.animeow.app.ui.theme.ContentDensity.COMPACT
        val goal = if (before.appearance.pageDensities["profile"] == compact)
            com.animeow.app.ui.theme.ContentDensity.SPACIOUS else compact
        lateinit var editor: com.animeow.app.ui.visual.VisualController
        lateinit var nav: NavHostController
        try {
            compose.setContent {
                MaterialTheme {
                    nav = rememberNavController()
                    com.animeow.app.ui.visual.VisualHost { controller ->
                        editor = controller
                        SideEffect {
                            controller.onNavigatePage = { target ->
                                assertEquals(com.animeow.app.ui.visual.VisualPage.PROFILE, target)
                                nav.navigateForVisualEditor(AppDestination.PROFILE.route, true)
                                controller.page = target
                            }
                        }
                        NavHost(nav, startDestination = AppDestination.TRACKER.route) {
                            AppDestination.entries.forEach { tab ->
                                composable(tab.route) { Text("当前页面 " + tab.label) }
                            }
                            composable("test-settings") { Text("设置入口") }
                            composable("test-editor") {
                                Button(onClick = {
                                    nav.enterVisualEditorFromSettings()
                                    controller.open()
                                }) { Text("进入实景编辑") }
                            }
                        }
                    }
                }
            }
            fun await(condition: () -> Boolean) {
                compose.waitUntil(15_000L) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    condition()
                }
            }
            compose.runOnIdle { nav.selectMainDestination(AppDestination.PROFILE) }
            compose.runOnIdle { nav.navigate("test-settings"); nav.navigate("test-editor") }
            compose.onNodeWithText("进入实景编辑").performClick()
            await { editor.history != null }
            compose.onNodeWithText("收藏页").performClick()
            compose.onNodeWithText("我的").performScrollTo().performClick()
            compose.runOnIdle {
                assertEquals(AppDestination.PROFILE.route, nav.currentDestination?.route)
                val history = requireNotNull(editor.history)
                val appearance = history.current.appearance
                history.change(history.current.copy(appearance = appearance.copy(
                    pageDensities = appearance.pageDensities + ("profile" to goal))))
            }
            compose.onNodeWithText("保存").performClick()
            await { editor.history == null && !editor.busy }
            compose.onNodeWithText("当前页面 我的").assertIsDisplayed()
            assertEquals(goal, kotlinx.coroutines.runBlocking { profiles.snapshotCurrent() }.appearance.pageDensities["profile"])
            repeat(3) {
                for (tab in listOf(AppDestination.TRACKER, AppDestination.CALENDAR, AppDestination.PROFILE)) {
                    compose.runOnIdle { nav.selectMainDestination(tab) }
                    compose.onNodeWithText("当前页面 " + tab.label).assertIsDisplayed()
                    compose.onNodeWithText("进入实景编辑").assertDoesNotExist()
                    compose.runOnIdle { assertFalse(editor.requested); assertNull(editor.history) }
                }
            }
        } finally {
            kotlinx.coroutines.runBlocking { profiles.applyConfiguration(before) }
        }
    }

    @Test fun profileEditorDoesNotReopenSettingsWhenSwitchingBackToCollection() {
        exerciseEditorTabs(AppDestination.TRACKER)
    }

    @Test fun profileAsStartAlsoReturnsToItsOwnTabAfterEditing() {
        exerciseEditorTabs(AppDestination.PROFILE)
    }

    private fun exerciseEditorTabs(start: AppDestination) {
        lateinit var nav: NavHostController
        val restore = StateRestorationTester(compose)
        restore.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = start.route) {
                AppDestination.entries.forEach { destination ->
                    composable(destination.route) { Text(destination.label) }
                }
                composable("test-settings") { Text("设置入口") }
                composable("test-editor") { Text("编辑入口") }
            }
        }
        fun switch(tab: AppDestination) {
            compose.runOnIdle { nav.selectMainDestination(tab) }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(tab.route, nav.currentDestination?.route) }
        }
        switch(AppDestination.PROFILE)
        compose.runOnIdle { nav.navigate("test-settings"); nav.navigate("test-editor") }
        compose.runOnIdle { nav.enterVisualEditorFromSettings() }
        compose.runOnIdle { assertEquals(AppDestination.TRACKER.route, nav.currentDestination?.route) }
        compose.runOnIdle { nav.navigateForVisualEditor(AppDestination.PROFILE.route, true) }
        compose.runOnIdle { assertEquals(AppDestination.PROFILE.route, nav.currentDestination?.route) }
        repeat(3) {
            switch(AppDestination.TRACKER)
            switch(AppDestination.CALENDAR)
            switch(AppDestination.PROFILE)
        }
        restore.emulateSavedInstanceStateRestore()
        switch(AppDestination.TRACKER)
        switch(AppDestination.PROFILE)
        compose.onNodeWithText("编辑入口").assertDoesNotExist()
    }

    @Test fun navigateFirstPinsTheComposerToItsEntryAndWaitsForLoginAcrossRestoration() {
        var loggedIn by mutableStateOf(false); var openings = 0
        lateinit var nav: NavHostController
        lateinit var requests: PageActionRequests
        run {
            val restoration = StateRestorationTester(compose)
            restoration.setContent {
                MaterialTheme {
                    nav = rememberNavController()
                    NavHost(nav, startDestination = AppDestination.PROFILE.route) {
                        composable(AppDestination.PROFILE.route) {
                            Button(onClick = {
                                nav.navigate(AppDestination.COMMUNITY.pageRoute)
                                nav.requestPageAction(PageAction.COMPOSE_POST)
                            }) { Text("发帖入口") }
                        }
                        composable(AppDestination.COMMUNITY.pageRoute) { entry ->
                            requests = rememberPageActions(entry)
                            var showing by rememberSaveable { mutableStateOf(false) }
                            HandlePageAction(requests, PageAction.COMPOSE_POST, loggedIn) { openings++; showing = true }
                            Column { Text("社区页面"); if (showing) Text("发帖表单已打开") }
                        }
                    }
                }
            }
            compose.onNodeWithText("发帖入口").performClick(); compose.waitForIdle()
            compose.onNodeWithText("社区页面").assertIsDisplayed()
            assertEquals(0, openings); assertTrue(requests.isPending(PageAction.COMPOSE_POST))
            restoration.emulateSavedInstanceStateRestore(); compose.waitForIdle()
            assertTrue(requests.isPending(PageAction.COMPOSE_POST))
            compose.runOnIdle { loggedIn = true }
            compose.onNodeWithText("发帖表单已打开").assertIsDisplayed()
            assertEquals(1, openings); assertNull(requests.pending.value)
            restoration.emulateSavedInstanceStateRestore(); compose.waitForIdle()
            compose.onNodeWithText("发帖表单已打开").assertIsDisplayed(); assertEquals(1, openings)
            compose.runOnIdle { assertTrue(nav.popBackStack()) }
            compose.onNodeWithText("发帖入口").assertIsDisplayed()
        }
    }

    @Test fun pausedPagesKeepThePendingActionUntilTheyAreResumed() {
        var openings = 0
        val requests = PageActionRequests(AppDestination.TRACKER, SavedStateHandle())
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        compose.setContent { MaterialTheme { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            var visible by rememberSaveable { mutableStateOf(false) }
            HandlePageAction(requests, PageAction.SEARCH_GAME) { openings++; visible = true }
            Text(if (visible) "游戏搜索已打开" else "等待操作")
        } } }
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED; requests.request(PageAction.SEARCH_GAME) }
        compose.waitForIdle(); assertEquals(0, openings); assertTrue(requests.isPending(PageAction.SEARCH_GAME))
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.onNodeWithText("游戏搜索已打开").assertIsDisplayed()
        assertEquals(1, openings); assertNull(requests.pending.value)
    }

    @Test fun onePendingActionIsConsumedOnlyOnceEvenIfTwoObserversAreMounted() {
        var calls = 0
        val requests = PageActionRequests(AppDestination.CALENDAR, SavedStateHandle())
        requests.request(PageAction.CUSTOMIZE_CALENDAR)
        run {
            compose.setContent { MaterialTheme {
                HandlePageAction(requests, PageAction.CUSTOMIZE_CALENDAR) { calls++ }
                HandlePageAction(requests, PageAction.CUSTOMIZE_CALENDAR) { calls++ }
                Text("日历请求测试")
            } }
            compose.waitForIdle(); assertEquals(1, calls); assertNull(requests.pending.value)
        }
    }

}
