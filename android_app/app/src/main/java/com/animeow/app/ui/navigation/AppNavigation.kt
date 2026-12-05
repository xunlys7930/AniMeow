package com.animeow.app.ui.navigation

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.animeow.app.ui.components.LocalAnimatedVisibilityScope
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A shortcut opens a page above its caller; selecting the navigation bar switches tabs. */
internal val AppDestination.pageRoute: String get() = "page/$route"

internal const val CALENDAR_WATCH_DATE_ARG = "watchDate"
internal val calendarWatchDateRoutePattern: String
    get() = calendarWatchDateRoute("{$CALENDAR_WATCH_DATE_ARG}")

internal fun calendarWatchDateRoute(date: LocalDate): String = calendarWatchDateRoute(date.toString())

private fun calendarWatchDateRoute(date: String): String = "${AppDestination.CALENDAR.pageRoute}?$CALENDAR_WATCH_DATE_ARG=$date"

internal fun NavHostController.selectMainDestination(destination: AppDestination) {
    if (currentDestination?.route == destination.route) return
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Stable
internal class AppBackNavigation(
    currentRoute: String?,
    pageBackground: Color,
    predictive: Boolean,
    mainRoutes: Set<String>,
    interceptMainBack: Boolean,
    onMainBack: () -> Unit,
    onPageBack: () -> Unit,
    onMainPredictiveProgress: (BackEventCompat) -> Unit,
    onMainPredictiveEnd: suspend () -> Unit,
) {
    var currentRoute by mutableStateOf(currentRoute)
    var pageBackground by mutableStateOf(pageBackground)
    var predictive by mutableStateOf(predictive)
    var mainRoutes by mutableStateOf(mainRoutes)
    var interceptMainBack by mutableStateOf(interceptMainBack)
    var onMainBack: () -> Unit = onMainBack
    var onPageBack: () -> Unit = onPageBack
    var onMainPredictiveProgress: (BackEventCompat) -> Unit = onMainPredictiveProgress
    var onMainPredictiveEnd: suspend () -> Unit = onMainPredictiveEnd

    fun update(
        currentRoute: String?,
        pageBackground: Color,
        predictive: Boolean,
        mainRoutes: Set<String>,
        interceptMainBack: Boolean,
        onMainBack: () -> Unit,
        onPageBack: () -> Unit,
        onMainPredictiveProgress: (BackEventCompat) -> Unit,
        onMainPredictiveEnd: suspend () -> Unit,
    ) {
        if (this.currentRoute != currentRoute) this.currentRoute = currentRoute
        if (this.pageBackground != pageBackground) this.pageBackground = pageBackground
        if (this.predictive != predictive) this.predictive = predictive
        if (this.mainRoutes != mainRoutes) this.mainRoutes = mainRoutes
        if (this.interceptMainBack != interceptMainBack) this.interceptMainBack = interceptMainBack
        this.onMainBack = onMainBack
        this.onPageBack = onPageBack
        this.onMainPredictiveProgress = onMainPredictiveProgress
        this.onMainPredictiveEnd = onMainPredictiveEnd
    }
}

internal val LocalAppBackNavigation = compositionLocalOf<AppBackNavigation?> { null }

/**
 * Install the fallback after NavHost's handler and before page content. Editors, sheets and
 * selection modes can still handle Back first. Disabling the interactive preview must not
 * disable the ordinary pop animation triggered by either the toolbar or the system Back key.
 */
internal fun NavGraphBuilder.appComposable(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable(route, arguments) { entry ->
        val behavior = LocalAppBackNavigation.current
        val active = behavior != null && behavior.currentRoute == entry.destination.route
        val main = entry.destination.route in behavior?.mainRoutes.orEmpty()
        PredictiveBackHandler(enabled = active && main && behavior!!.predictive && behavior.interceptMainBack) { events ->
            try {
                events.collect { behavior!!.onMainPredictiveProgress(it) }
                behavior!!.onMainBack()
            } catch (_: CancellationException) {
                // A cancelled gesture must not navigate or show an exit confirmation.
            } finally {
                withContext(NonCancellable) { behavior!!.onMainPredictiveEnd() }
            }
        }
        BackHandler(enabled = active && !behavior!!.predictive) {
            if (main) behavior!!.onMainBack() else behavior!!.onPageBack()
        }
        // Keep an outgoing tab's padding steady while its floating bar animates away.
        CompositionLocalProvider(
            LocalAnimatedVisibilityScope provides this,
            LocalFloatingNavigationInset provides if (main) LocalFloatingNavigationInset.current else 0.dp,
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(behavior?.pageBackground ?: Color.Transparent)
                    .testTag("app-route:$route"),
            ) { content(entry) }
        }
    }
}
