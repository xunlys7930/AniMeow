package com.animeow.app.ui.navigation

import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.isNavigationDestinationVisible
import com.animeow.app.ui.theme.parseNavigationOrder

import com.animeow.app.ui.icons.IconGlyph

enum class AppDestination(
    val route: String,
    val label: String,
    val icon: IconGlyph,
    val selectedIcon: IconGlyph,
) {
    TRACKER(
        route = "tracker",
        label = "收藏",
        icon = AppIcons.Tracker,
        selectedIcon = AppIcons.Tracker.selected(),
    ),
    DISCOVERY(
        route = "discovery",
        label = "发现",
        icon = AppIcons.Discover,
        selectedIcon = AppIcons.Discover.selected(),
    ),
    CALENDAR(
        route = "calendar",
        label = "日历",
        icon = AppIcons.Calendar,
        selectedIcon = AppIcons.Calendar.selected(),
    ),
    COMMUNITY(
        route = "community",
        label = "社区",
        icon = AppIcons.Community,
        selectedIcon = AppIcons.Community.selected(),
    ),
    STATISTICS(
        route = "statistics",
        label = "统计",
        icon = AppIcons.Statistics,
        selectedIcon = AppIcons.Statistics.selected(),
    ),
    ASSISTANT(
        route = "assistant",
        label = "助手",
        icon = AppIcons.Sparkles,
        selectedIcon = AppIcons.Sparkles.selected(),
    ),
    PROFILE(
        route = "profile",
        label = "我的",
        icon = AppIcons.Profile,
        selectedIcon = AppIcons.Profile.selected(),
    ),
}

internal fun AppearanceSettings.orderedDestinations(): List<AppDestination> {
    val byRoute = AppDestination.entries.associateBy { it.route }
    return parseNavigationOrder(navigationOrder.joinToString(",")).mapNotNull(byRoute::get)
}

internal fun AppearanceSettings.mainDestinations() = orderedDestinations().filter { isNavigationDestinationVisible(it.route) }

internal fun AppearanceSettings.launchDestination(): String {
    val destinations = mainDestinations()
    return destinations.firstOrNull { it.route == startDestination }?.route
        ?: destinations.firstOrNull()?.route ?: AppDestination.TRACKER.route
}

internal fun shouldSwitchMainPage(
    horizontal: Float, vertical: Float, durationMillis: Long, blocked: Boolean,
): Boolean {
    if (blocked || kotlin.math.abs(horizontal) <= kotlin.math.abs(vertical) * 1.2f) return false
    val distance = kotlin.math.abs(horizontal)
    return distance >= 64f || (distance >= 24f && distance * 1000 / durationMillis.coerceAtLeast(1L) >= 720f)
}
