package com.animeow.app.ui

import com.animeow.app.ui.theme.densityFor
import com.animeow.app.ui.theme.LocalContentDensity
import com.animeow.app.ui.navigation.LocalPageDensities
import com.animeow.app.ui.navigation.rememberPageDensities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.animeow.app.ui.icons.AppIcons
import androidx.compose.foundation.layout.PaddingValues
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import com.animeow.app.ui.branding.behindSplash
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import com.animeow.app.ui.navigation.appComposable as composable
import com.animeow.app.ui.navigation.AppBackNavigation
import com.animeow.app.ui.navigation.LocalAppBackNavigation
import com.animeow.app.ui.navigation.pageRoute
import com.animeow.app.ui.navigation.selectMainDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.ui.components.AniMeowEnterEasing
import com.animeow.app.ui.components.AniMeowExitEasing
import com.animeow.app.ui.components.AniMeowStandardEasing
import com.animeow.app.ui.components.AnimeSharedTransitionState
import com.animeow.app.ui.components.LocalAnimeSharedTransitionState
import com.animeow.app.ui.components.LocalSharedTransitionScope
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.components.PageTransitions
import com.animeow.app.ui.components.scaledMotionDurationMillis
import com.animeow.app.ui.navigation.AppDestination
import com.animeow.app.ui.navigation.FloatingNavigationBar
import com.animeow.app.ui.navigation.navigationTabDrag
import com.animeow.app.ui.navigation.LocalFloatingNavigationInset
import com.animeow.app.ui.components.rememberGlassBackdrop
import com.animeow.app.ui.components.glassBackdropSource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import com.animeow.app.ui.community.CommunityInboxViewModel
import com.animeow.app.ui.community.CommunityInboxScreen
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.animeow.app.ui.manual.allowsHomePrompts
import androidx.lifecycle.repeatOnLifecycle
import com.animeow.app.ui.navigation.CALENDAR_WATCH_DATE_ARG
import com.animeow.app.ui.navigation.WATCH_EVENT_ARG
import com.animeow.app.ui.navigation.calendarWatchDateRoutePattern
import com.animeow.app.ui.screens.CalendarScreen
import com.animeow.app.ui.screens.DiscoveryScreen
import com.animeow.app.ui.screens.PersonalCenterScreen
import com.animeow.app.ui.screens.SettingsScreen
import com.animeow.app.ui.screens.TrackerScreen
import com.animeow.app.ui.theme.AppStyle
import com.animeow.app.ui.theme.CalendarLayoutPreset
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.CoverAspectRatio
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.RatingBadgeColorStyle
import com.animeow.app.ui.theme.DetailCardStyle
import com.animeow.app.ui.theme.NavigationBarStyle
import com.animeow.app.ui.theme.HomeLayout
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.ThemeMode
import com.animeow.app.ui.theme.DetailModule
import com.animeow.app.ui.theme.SwipeAction
import com.animeow.app.ui.character.CharacterManagementScreen
import com.animeow.app.ui.character.CharacterGroupsScreen
import com.animeow.app.ui.character.CharacterCommunityScreen
import com.animeow.app.ui.community.CommunityScreen
import com.animeow.app.ui.theme.CharacterLayout
import com.animeow.app.ui.theme.CharacterImageAlignment
import com.animeow.app.ui.cloud.FeedbackPoolScreen
import com.animeow.app.ui.maintenance.AppUpdateDialog
import com.animeow.app.ui.maintenance.UpdateViewModel
import com.animeow.app.ui.manual.dailyManualPromptPending
import com.animeow.app.data.remote.CommunityLaunchRequest
import com.animeow.app.ui.navigation.mainDestinations
import com.animeow.app.ui.navigation.launchDestination
import com.animeow.app.ui.navigation.shouldSwitchMainPage
import kotlinx.coroutines.launch
import kotlin.math.abs
import com.animeow.app.ui.navigation.*
import com.animeow.app.ui.visual.visual

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun AniMeowApp(
    settings: AppearanceSettings,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onPredictiveBackEnabledChanged: (Boolean) -> Unit,
    onExitBehaviorChanged: (com.animeow.app.ui.theme.ExitBehavior) -> Unit = {},
    onCalendarLayoutPresetSelected: (CalendarLayoutPreset) -> Unit = {},
    onHomeLayoutSelected: (HomeLayout) -> Unit,
    onDetailLayoutSelected: (DetailLayout) -> Unit,
    onContentDensitySelected: (ContentDensity) -> Unit,
    onFontScaleChanged: (Float) -> Unit,
    onCornerScaleChanged: (Float) -> Unit,
    onGridColumnsChanged: (Int) -> Unit,
    onCoverAspectRatioSelected: (CoverAspectRatio) -> Unit,
    onCoverTitlePositionSelected: (CoverTitlePosition) -> Unit,
    onDetailCardStyleSelected: (DetailCardStyle) -> Unit,
    onShowTitleChanged: (Boolean) -> Unit,
    onShowStatusChanged: (Boolean) -> Unit,
    onShowRatingChanged: (Boolean) -> Unit,
    onShowProgressChanged: (Boolean) -> Unit,
    onCardInfoOrderChanged: (List<com.animeow.app.ui.theme.CardInfoField>) -> Unit,
    onRatingBadgeColorStyleSelected: (RatingBadgeColorStyle) -> Unit,
    onRatingBadgeCustomColorSelected: (Long) -> Unit,
    onShowDiscoveryChanged: (Boolean) -> Unit,
    onShowCalendarChanged: (Boolean) -> Unit,
    onShowCommunityChanged: (Boolean) -> Unit,
    onShowStatisticsChanged: (Boolean) -> Unit,
    onShowAssistantChanged: (Boolean) -> Unit,
    onShowAgentEntryInHomeChanged: (Boolean) -> Unit,
    onShowAgentEntryInProfileChanged: (Boolean) -> Unit,
    onShowAgentEntryInDetailChanged: (Boolean) -> Unit,
    onShowVersionInProfileChanged: (Boolean) -> Unit,
    onDetailModuleOrderChanged: (List<DetailModule>) -> Unit,
    onHiddenDetailModulesChanged: (Set<DetailModule>) -> Unit,
    onCardSwipeActionsEnabledChanged: (Boolean) -> Unit,
    onSwipeStartActionSelected: (SwipeAction) -> Unit,
    onSwipeEndActionSelected: (SwipeAction) -> Unit,
    onAutoCompleteStatusChanged: (Boolean) -> Unit,
    onCompletionStatusSelected: (String) -> Unit,
    onNavigationOrderChanged: (List<String>) -> Unit,
    onStartDestinationSelected: (String) -> Unit,
    onCharacterLayoutSelected: (CharacterLayout) -> Unit,
    onCharacterImageAlignmentSelected: (CharacterImageAlignment) -> Unit,
    onCharacterShowMetadataChanged: (Boolean) -> Unit,
    onCharacterShowRatingChanged: (Boolean) -> Unit,
    onNavigationBarStyleSelected: (NavigationBarStyle) -> Unit,
    pendingAnimeId: Long?,
    animeDeepLinkAsRoot: Boolean = false,
    returnToPlaybackHistory: Boolean = false,
    onAnimeDeepLinkConsumed: () -> Unit,
    pendingCommunityRequest: CommunityLaunchRequest?,
    onCommunityLaunchRequestConsumed: () -> Unit,
    pendingReviewRequest: Boolean = false,
    onReviewRequestConsumed: () -> Unit = {},
    pendingAnnouncementRequest: Boolean = false,
    onAnnouncementRequestConsumed: () -> Unit = {},
    pendingLibraryRequest: Boolean = false,
    onLibraryRequestConsumed: () -> Unit = {},
    pendingShortcut: com.animeow.app.data.branding.LauncherAction? = null,
    onShortcutConsumed: () -> Unit = {},
    pendingBangumiOAuth: com.animeow.app.data.remote.BangumiOAuthCallback? = null,
    onBangumiOAuthConsumed: () -> Unit = {},
    startupReady: Boolean = true,
    onExitRequested: () -> Unit,
) {
    val navController = rememberNavController()
    val updateViewModel: UpdateViewModel = viewModel()
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    val currentEntry by navController.currentBackStackEntryAsState()
    val visibleDestinations = remember(
        settings.showDiscovery,
        settings.showCalendar,
        settings.showCommunity,
        settings.showStatistics,
        settings.showAssistant,
        settings.navigationOrder,
    ) {
        settings.mainDestinations()
    }
    val mainRouteSet = remember(visibleDestinations) { visibleDestinations.map { it.route }.toSet() }
    val currentRoute = currentEntry?.destination?.route
    val currentDestination = visibleDestinations.firstOrNull {
        it.route == currentRoute
    }
    val isMainDestination = currentDestination != null
    // Preference edits affect the next launch, not the back stack being edited now.
    val resolvedStartDestination = rememberSaveable {
        settings.launchDestination()
    }
    var collectionType by rememberSaveable { mutableStateOf("all") }
    val categoryContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(categoryContext) { com.animeow.app.data.preferences.LibraryCategories.init(categoryContext) }
    val visibleCategories by com.animeow.app.data.preferences.LibraryCategories.visible.collectAsStateWithLifecycle()
    LaunchedEffect(collectionType, visibleCategories) {
        if (collectionType != "all" && collectionType !in visibleCategories) collectionType = "all"
    }
    val quickAddPending = isPageActionPending(currentEntry, PageAction.QUICK_ADD)
    var fabOffsetX by rememberSaveable { mutableFloatStateOf(0f) }
    var fabOffsetY by rememberSaveable { mutableFloatStateOf(0f) }
    var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
    var predictiveBackDirection by remember { mutableFloatStateOf(1f) }
    var showExitDialog by remember { mutableStateOf(false) }
    var doubleBackPressedAt by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    val actionFeedback = com.animeow.app.ui.components.LocalActionFeedback.current
    val inboxViewModel: CommunityInboxViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val inboxState by inboxViewModel.state.collectAsStateWithLifecycle()
    val announcementRepository = remember {
        (navController.context.applicationContext as com.animeow.app.AniMeowApplication).announcementRepository
    }
    val announcements by announcementRepository.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val inboxVersion by com.animeow.app.data.cloud.CloudSessionSignals.sessionVersion.collectAsStateWithLifecycle()
    LaunchedEffect(isMainDestination, lifecycleOwner, inboxVersion) {
        if (isMainDestination) lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            // The first frame callback precedes drawing. Wait for the next frame before polling.
            repeat(2) { androidx.compose.runtime.withFrameNanos { } }
            while (true) {
                inboxViewModel.refreshSummary()
                com.animeow.app.util.runCatchingCancellable { announcementRepository.refresh() }
                kotlinx.coroutines.delay(60_000)
            }
        }
    }
    val motionEnabled = settings.motionLevel != MotionLevel.NONE && com.animeow.app.ui.icons.LocalIconSystemAnimationsEnabled.current
    val chromeAnimationDuration = scaledMotionDurationMillis(220, settings.motionLevel)
    val sharedTransitionState = remember { AnimeSharedTransitionState() }

    fun isSharedAnimeTransition(fromRoute: String?, toRoute: String?, animeId: Long?): Boolean {
        if (toRoute != DETAIL_ROUTE) return false
        val fromSupportsShared = fromRoute == AppDestination.TRACKER.route ||
            fromRoute?.startsWith(GLOBAL_SEARCH_ROUTE) == true ||
            fromRoute == SERIES_DETAIL_ROUTE ||
            fromRoute == SERIES_SHELF_ROUTE
        return fromSupportsShared && sharedTransitionState.hasActiveOrigin(animeId)
    }

    fun isSharedSeriesTransition(fromRoute: String?, toRoute: String?, seriesId: Long?): Boolean {
        if (toRoute != SERIES_DETAIL_ROUTE) return false
        val fromSupportsShared = fromRoute == AppDestination.TRACKER.route ||
            fromRoute == SERIES_SHELF_ROUTE
        return fromSupportsShared && sharedTransitionState.hasActiveSeriesOrigin(seriesId)
    }

    fun isSharedDetailTransition(
        from: androidx.navigation.NavBackStackEntry,
        to: androidx.navigation.NavBackStackEntry,
    ): Boolean {
        if (!motionEnabled || settings.motionLevel != MotionLevel.FULL) return false
        val fromRoute = from.destination.route
        val toRoute = to.destination.route
        val animeId = to.arguments?.getLong("animeId")
        val seriesId = to.arguments?.getLong("seriesId")
        return isSharedAnimeTransition(fromRoute, toRoute, animeId) ||
            isSharedSeriesTransition(fromRoute, toRoute, seriesId)
    }

    fun mainRouteDirection(fromRoute: String?, toRoute: String?): Int? {
        val fromDest = AppDestination.entries.find { it.route == fromRoute }
        val toDest = AppDestination.entries.find { it.route == toRoute }
        if (fromDest == null || toDest == null || fromDest == toDest) return null
        val fromOrder = visibleDestinations.indexOf(fromDest)
            .let { if (it >= 0) it else AppDestination.entries.indexOf(fromDest) }
        val toOrder = visibleDestinations.indexOf(toDest)
            .let { if (it >= 0) it else AppDestination.entries.indexOf(toDest) }
        return if (toOrder > fromOrder) 1 else -1
    }

    LaunchedEffect(pendingAnimeId) {
        pendingAnimeId?.let { animeId ->
            sharedTransitionState.clearOrigin(animeId)
            navController.navigate("anime/$animeId") {
                launchSingleTop = true
                // Opened from the playback history/download screens: this activity exists only for
                // the detail, so back must leave the activity and return to that list.
                if (animeDeepLinkAsRoot) popUpTo(navController.graph.startDestinationId) { inclusive = true }
            }
            onAnimeDeepLinkConsumed()
        }
    }
    LaunchedEffect(pendingAnnouncementRequest) {
        if (pendingAnnouncementRequest) {
            navController.navigate(ANNOUNCEMENTS_ROUTE) { launchSingleTop = true }
            onAnnouncementRequestConsumed()
        }
    }

    LaunchedEffect(pendingLibraryRequest) {
        if (pendingLibraryRequest) {
            navController.selectMainDestination(AppDestination.TRACKER)
            onLibraryRequestConsumed()
        }
    }

    LaunchedEffect(pendingShortcut) {
        pendingShortcut?.let { action ->
            val route = when (action) {
                com.animeow.app.data.branding.LauncherAction.ADD_ANIME -> EDITOR_ROUTE
                com.animeow.app.data.branding.LauncherAction.IMAGE_SEARCH -> IMAGE_SEARCH_ROUTE
                com.animeow.app.data.branding.LauncherAction.SEARCH_LIBRARY -> "$GLOBAL_SEARCH_ROUTE?scope=local"
            }
            navController.navigate(route) { launchSingleTop = true }
            onShortcutConsumed()
        }
    }

    LaunchedEffect(pendingReviewRequest) {
        if (pendingReviewRequest) {
            navController.navigate(COMMUNITY_MANAGEMENT_ROUTE) { launchSingleTop = true }
            onReviewRequestConsumed()
        }
    }

    val agentApp = categoryContext.applicationContext as com.animeow.app.AniMeowApplication
    val pendingAgentNav by agentApp.agentUiActionCoordinator.pendingNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAgentNav) {
        val cmd = pendingAgentNav ?: return@LaunchedEffect
        agentApp.agentUiActionCoordinator.consumeNavigation(cmd.id)
        when (cmd.target) {
            "work_detail" -> {
                if (cmd.workKind == "game" || cmd.workKind == "audio") {
                    collectionType = cmd.workKind
                    navController.selectMainDestination(AppDestination.TRACKER)
                } else if (cmd.workId != null && cmd.workId > 0) {
                    sharedTransitionState.clearOrigin(cmd.workId)
                    navController.navigate("anime/${cmd.workId}") { launchSingleTop = true }
                }
            }
            "characters" -> {
                val route = cmd.characterId?.let { "$CHARACTERS_ROUTE?characterId=$it" } ?: CHARACTERS_ROUTE
                navController.navigate(route) { launchSingleTop = true }
            }
            "series" -> {
                cmd.seriesId?.let { sharedTransitionState.clearSeriesOrigin(it) }
                val route = cmd.seriesId?.let { "series/$it" } ?: SERIES_SHELF_ROUTE
                navController.navigate(route) { launchSingleTop = true }
            }
            "tags" -> {
                val route = cmd.tagId?.let { "tags/$it" } ?: TAG_INDEX_ROUTE
                navController.navigate(route) { launchSingleTop = true }
            }
            "duplicates" -> navController.navigate(DUPLICATES_ROUTE) { launchSingleTop = true }
            "trash" -> navController.navigate(TRASH_ROUTE) { launchSingleTop = true }
            "settings" -> {
                val route = cmd.section?.let { "$SETTINGS_ROUTE?section=${Uri.encode(it)}" } ?: SETTINGS_ROUTE
                navController.navigate(route) { launchSingleTop = true }
            }
            "customization" -> {
                navController.navigate(customizationRoute(query = cmd.query.orEmpty(), section = cmd.section)) {
                    launchSingleTop = true
                }
            }
            "manual" -> {
                val route = cmd.query?.let { "$USER_MANUAL_ROUTE?query=${Uri.encode(it)}" } ?: USER_MANUAL_ROUTE
                navController.navigate(route) { launchSingleTop = true }
            }
            "sync" -> navController.navigate(CLOUD_ACCOUNT_ROUTE) { launchSingleTop = true }
            "statistics" -> navController.navigate(AppDestination.STATISTICS.pageRoute) { launchSingleTop = true }
            "discovery" -> navController.navigate(AppDestination.DISCOVERY.pageRoute) { launchSingleTop = true }
            "calendar" -> navController.selectMainDestination(AppDestination.CALENDAR)
            "tracker" -> {
                val wk = cmd.workKind
                if (wk != null && wk in visibleCategories) {
                    collectionType = wk
                } else if (wk == null) {
                    collectionType = "all"
                }
                navController.selectMainDestination(AppDestination.TRACKER)
            }
        }
    }

    BoxWithConstraints {
        val useNavigationRail = maxWidth >= 840.dp
        val navigationBackdrop = rememberGlassBackdrop()
        var bottomBarHeightPx by remember { mutableIntStateOf(0) }
        val floatingBarStyle = !useNavigationRail && settings.activeNavigationBarStyle.isFloating
        val floatingNavigation = isMainDestination && floatingBarStyle
        val navigationImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val floatingInset = with(LocalDensity.current) { if (floatingBarStyle && !navigationImeVisible) bottomBarHeightPx.toDp() else 0.dp }
        val density = LocalDensity.current.density
        val minFabOffsetX = -(maxWidth.value - 72f).coerceAtLeast(0f)
        val topSafe = WindowInsets.statusBars.getTop(LocalDensity.current) / density
        val barHeight = if (useNavigationRail || navigationImeVisible) 0f else bottomBarHeightPx / density
        val minFabOffsetY = -(maxHeight.value - topSafe - barHeight - 72f).coerceAtLeast(0f)
        LaunchedEffect(minFabOffsetX, minFabOffsetY) {
            fabOffsetX = fabOffsetX.coerceIn(minFabOffsetX, 0f)
            fabOffsetY = fabOffsetY.coerceIn(minFabOffsetY, 0f)
        }
        val chromeContainerColor = when (settings.appStyle) {
            AppStyle.MIUIX -> MaterialTheme.colorScheme.background
            AppStyle.ANIME_DYNAMIC -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
            AppStyle.CYBER_GLASS -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f)
            AppStyle.RETRO_PIXEL -> MaterialTheme.colorScheme.surface
        }
        val navigateToMainDestination: (AppDestination) -> Unit = { destination ->
            if (destination != currentDestination) actionFeedback.selection()
            navController.selectMainDestination(destination)
        }
        fun navigateRelativeDestination(offset: Int) {
            val index = visibleDestinations.indexOf(currentDestination)
            visibleDestinations.getOrNull(index + offset)?.let(navigateToMainDestination)
        }
        fun handleMainBack() {
            if (currentDestination != AppDestination.TRACKER) {
                navigateToMainDestination(AppDestination.TRACKER)
            } else handleExit(
                behavior = settings.exitBehavior,
                onExit = onExitRequested,
                onShowDialog = { showExitDialog = true },
                onDoubleBackFirst = {
                    doubleBackPressedAt = System.currentTimeMillis()
                    Toast.makeText(navController.context, "再按一次退出 AniMeow", Toast.LENGTH_SHORT).show()
                },
                doubleBackPressedAt = doubleBackPressedAt,
            )
        }
        // Let NavHost seek the real pop transition when its previous destination is the
        // same screen that the app's main Back action would open.
        val canPreviewTracker = currentDestination != AppDestination.TRACKER &&
            navController.previousBackStackEntry?.destination?.route == AppDestination.TRACKER.route
        val interceptMainBack = isMainDestination && when (currentDestination) {
            AppDestination.TRACKER -> settings.exitBehavior != com.animeow.app.ui.theme.ExitBehavior.DIRECT ||
                navController.previousBackStackEntry != null
            else -> !canPreviewTracker
        }
        val context = androidx.compose.ui.platform.LocalContext.current
        val wallpaperFile = remember(context, settings.backgroundImagePath) {
            settings.backgroundImagePath?.takeIf(String::isNotBlank)?.let {
                com.animeow.app.data.background.WallpaperAssetStore(context).resolve(it)
            }
        }
        val hasCustomWallpaper = wallpaperFile != null && settings.backgroundImageOpacity > 0f && settings.backgroundDimOverlay < 1f
        val rootScaffoldContainerColor = if (hasCustomWallpaper) {
            MaterialTheme.colorScheme.background.copy(alpha = settings.backgroundDimOverlay.coerceIn(0f, 1f))
        } else {
            MaterialTheme.colorScheme.background
        }
        val childScaffoldContainerColor = if (hasCustomWallpaper) Color.Transparent else MaterialTheme.colorScheme.background
        val effectiveMotionLevel = if (motionEnabled) settings.motionLevel else MotionLevel.NONE
        val pageTransitions = remember(
            settings.pageTransitionStyle,
            effectiveMotionLevel,
            hasCustomWallpaper,
        ) {
            PageTransitions(
                settings.pageTransitionStyle,
                effectiveMotionLevel,
                transparentPages = hasCustomWallpaper,
            )
        }
    com.animeow.app.ui.visual.VisualHost { visual ->
    val activeSettings = visual.draft?.appearance ?: settings
    val trackerPreferences = remember(context) { com.animeow.app.data.preferences.TrackerPreferences(context) }
    val persistedTracker by trackerPreferences.settings.collectAsStateWithLifecycle(initialValue = com.animeow.app.data.preferences.TrackerSettings())
    val activeTracker = visual.draft?.tracker ?: persistedTracker
    val globalStyles = remember(activeTracker.visualStyles) { com.animeow.app.data.preferences.CardStyles.decode(activeTracker.visualStyles) }
    val globalPositions = remember(activeTracker.visualOffsets, activeSettings.homeLayout) {
        com.animeow.app.ui.visual.Positions(activeSettings.homeLayout.storageKey, activeTracker.visualOffsets)
    }
    val activeDestinations = remember(
        activeSettings.showDiscovery,
        activeSettings.showCalendar,
        activeSettings.showCommunity,
        activeSettings.showStatistics,
        activeSettings.showAssistant,
        activeSettings.navigationOrder,
    ) {
        activeSettings.mainDestinations()
    }
    val activeFloatingBarStyle = !useNavigationRail && activeSettings.activeNavigationBarStyle.isFloating
    val activeFloatingNavigation = isMainDestination && activeFloatingBarStyle
    val activeFloatingInset = with(LocalDensity.current) { if (activeFloatingBarStyle && !navigationImeVisible) bottomBarHeightPx.toDp() else 0.dp }
    LaunchedEffect(currentRoute, collectionType, isMainDestination, visual.history) {
        if (visual.history != null) {
            visual.page = com.animeow.app.ui.visual.resolveVisualPage(currentRoute, collectionType)
            visual.collectionTab = collectionType
            visual.hasNavBar = isMainDestination
        }
    }
    DisposableEffect(visual) {
        visual.onSelectCollectionTab = { tab ->
            collectionType = tab
            if (navController.currentBackStackEntry?.destination?.route != AppDestination.TRACKER.route) {
                navController.navigateForVisualEditor(AppDestination.TRACKER.route, isMainDestination = true)
            }
        }
        visual.onNavigatePage = { targetPage ->
            when (targetPage) {
                com.animeow.app.ui.visual.VisualPage.TRACKER -> {
                    if (collectionType == "game" || collectionType == "audio") collectionType = "all"
                    navController.navigateForVisualEditor(AppDestination.TRACKER.route, isMainDestination = true)
                }
                com.animeow.app.ui.visual.VisualPage.GAME -> {
                    collectionType = "game"
                    navController.navigateForVisualEditor(AppDestination.TRACKER.route, isMainDestination = true)
                }
                com.animeow.app.ui.visual.VisualPage.AUDIO -> {
                    collectionType = "audio"
                    navController.navigateForVisualEditor(AppDestination.TRACKER.route, isMainDestination = true)
                }
                com.animeow.app.ui.visual.VisualPage.SERIES_SHELF -> {
                    navController.navigateForVisualEditor(SERIES_SHELF_ROUTE, isMainDestination = false)
                }
                com.animeow.app.ui.visual.VisualPage.DISCOVERY -> {
                    navController.navigateForVisualEditor(AppDestination.DISCOVERY.pageRoute, isMainDestination = false)
                }
                com.animeow.app.ui.visual.VisualPage.CALENDAR -> {
                    navController.navigateForVisualEditor(AppDestination.CALENDAR.route, isMainDestination = true)
                }
                com.animeow.app.ui.visual.VisualPage.STATISTICS -> {
                    navController.navigateForVisualEditor(AppDestination.STATISTICS.pageRoute, isMainDestination = false)
                }
                com.animeow.app.ui.visual.VisualPage.CHARACTER -> {
                    navController.navigateForVisualEditor(CHARACTERS_ROUTE, isMainDestination = false)
                }
                com.animeow.app.ui.visual.VisualPage.COMMUNITY -> {
                    navController.navigateForVisualEditor(AppDestination.COMMUNITY.pageRoute, isMainDestination = false)
                }
                com.animeow.app.ui.visual.VisualPage.PROFILE -> {
                    navController.navigateForVisualEditor(AppDestination.PROFILE.route, isMainDestination = true)
                }
                else -> Unit
            }
        }
        onDispose {
            visual.onNavigatePage = null
            visual.onSelectCollectionTab = null
        }
    }
    Box(modifier = Modifier.fillMaxSize().behindSplash(!startupReady)) {
        if (hasCustomWallpaper) {
            com.animeow.app.ui.components.WallpaperLayer(
                imageFile = wallpaperFile,
                scaleMode = activeSettings.backgroundScaleMode,
                opacity = activeSettings.backgroundImageOpacity,
                blurDp = activeSettings.backgroundImageBlur,
            )
        }
        var trackerSelectionMode by remember { mutableStateOf(false) }
        val promptBlocked = showExitDialog || quickAddPending ||
            pendingCommunityRequest != null || pendingAnimeId != null || pendingShortcut != null ||
            pendingBangumiOAuth != null || pendingReviewRequest || pendingLibraryRequest ||
            pendingAnnouncementRequest || updateState.dialog != null
        val promptsAllowed = startupReady && isMainDestination && !promptBlocked &&
            currentEntry?.lifecycle?.currentStateAsState()?.value == androidx.lifecycle.Lifecycle.State.RESUMED &&
            visual.allowsHomePrompts(trackerSelectionMode, navigationImeVisible)
        val deferPromotion = dailyManualPromptPending(eligible = promptsAllowed) { title ->
            navController.navigate("$USER_MANUAL_ROUTE?query=${Uri.encode(title)}") { launchSingleTop = true }
        }
        com.animeow.app.ui.promotion.PromotionPrompt(
            onSupportRequested = { navController.navigate(SUPPORT_ROUTE) },
            eligible = promptsAllowed,
            blocked = deferPromotion,
        )
        Scaffold(
            modifier = Modifier.graphicsLayer {
                val progress = predictiveBackProgress.coerceIn(0f, 1f)
                translationX = size.width * 0.12f * progress * predictiveBackDirection
                scaleX = 1f - 0.08f * progress
                scaleY = 1f - 0.08f * progress
                shape = androidx.compose.foundation.shape.RoundedCornerShape((28f * progress).dp)
                clip = progress > 0f
                shadowElevation = 12.dp.toPx() * progress
            },
            containerColor = rootScaffoldContainerColor,
            // Child routes own their system-bar insets. Keeping the root inset-free avoids
            // stacking a second status-bar gap above nested top app bars.
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {},
        // Keep the navigation footprint stable during the transition. Animating its
        // measured size would relayout the destination and its lazy grid on every frame.
        bottomBar = {
            val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            AnimatedVisibility(
                visible = isMainDestination && !useNavigationRail && !imeVisible,
                enter = if (!motionEnabled) EnterTransition.None else
                    fadeIn(tween(chromeAnimationDuration, easing = AniMeowEnterEasing)) +
                        scaleIn(
                            animationSpec = tween(chromeAnimationDuration, easing = AniMeowEnterEasing),
                            initialScale = if (settings.motionLevel == MotionLevel.FULL) 0.96f else 1f,
                        ),
                exit = if (!motionEnabled) ExitTransition.None else
                    fadeOut(tween(chromeAnimationDuration, easing = AniMeowExitEasing)) +
                        scaleOut(
                            animationSpec = tween(chromeAnimationDuration, easing = AniMeowExitEasing),
                            targetScale = if (settings.motionLevel == MotionLevel.FULL) 0.96f else 1f,
                        ),
            ) {
                Box(Modifier.onSizeChanged { bottomBarHeightPx = it.height }.visual(com.animeow.app.ui.visual.Part.NAV_BAR)) {
                val floating = activeSettings.activeNavigationBarStyle.isFloating
                val barContent: @Composable () -> Unit = {
                    NavigationBar(
                        modifier = Modifier.navigationTabDrag(
                            activeDestinations, currentDestination, navigateToMainDestination,
                            insets = NavigationBarDefaults.windowInsets,
                        ),
                        containerColor = if (floating) Color.Transparent else chromeContainerColor,
                        tonalElevation = if (floating) 0.dp else 3.dp,
                        windowInsets = if (floating) WindowInsets(0, 0, 0, 0) else NavigationBarDefaults.windowInsets,
                    ) {
                        activeDestinations.forEach { destination ->
                            val selected = currentDestination == destination
                            val iconScale by animateFloatAsState(
                                targetValue = if (selected && motionEnabled) 1.08f else 1f,
                                animationSpec = tween(
                                    durationMillis = chromeAnimationDuration,
                                    easing = AniMeowStandardEasing,
                                ),
                                label = "${destination.route}_navigation_icon_scale",
                            )
                            NavigationBarItem(
                                selected = selected,
                                colors = com.animeow.app.ui.navigation.navigationAccentColors(),
                                onClick = {
                                    navigateToMainDestination(destination)
                                },
                                icon = {
                                    Icon(
                                        icon = if (selected) {
                                            destination.selectedIcon
                                        } else {
                                            destination.icon
                                        },
                                        contentDescription = destination.label,
                                        modifier = Modifier.graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        },
                                    )
                                },
                                label = if (activeSettings.navigationLabelMode == com.animeow.app.ui.theme.NavigationLabelMode.ICONS_ONLY) null else { { Text(destination.label) } },
                                alwaysShowLabel = activeSettings.navigationLabelMode == com.animeow.app.ui.theme.NavigationLabelMode.ALWAYS,
                            )
                        }
                    }
                }
                if (floating) {
                    FloatingNavigationBar(activeSettings, activeDestinations, currentDestination, navigateToMainDestination,
                        backdrop = navigationBackdrop)
                } else {
                    barContent()
                }
                }
            }
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = currentDestination == AppDestination.TRACKER && !trackerSelectionMode,
                enter = if (!motionEnabled) EnterTransition.None else
                    fadeIn(tween(chromeAnimationDuration, easing = AniMeowEnterEasing)) +
                        scaleIn(
                            animationSpec = tween(chromeAnimationDuration, easing = AniMeowEnterEasing),
                            initialScale = 0.82f,
                        ),
                exit = if (!motionEnabled) ExitTransition.None else
                    fadeOut(tween(chromeAnimationDuration, easing = AniMeowExitEasing)) +
                        scaleOut(
                            animationSpec = tween(chromeAnimationDuration, easing = AniMeowExitEasing),
                            targetScale = 0.88f,
                        ),
            ) {
                FloatingActionButton(
                    onClick = { when (collectionType) { "game" -> navController.requestPageAction(PageAction.ADD_GAME); "audio" -> navController.requestPageAction(PageAction.ADD_AUDIO); else -> navController.requestPageAction(PageAction.QUICK_ADD) } },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(
                        defaultElevation = 4.dp,
                        pressedElevation = 6.dp,
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .offset { IntOffset(fabOffsetX.dp.roundToPx(), fabOffsetY.dp.roundToPx()) }
                        .pointerInput(minFabOffsetX, minFabOffsetY, density) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                fabOffsetX = (fabOffsetX + dragAmount.x / density).coerceIn(minFabOffsetX, 0f)
                                fabOffsetY = (fabOffsetY + dragAmount.y / density).coerceIn(minFabOffsetY, 0f)
                            }
                        },
                ) {
                    Icon(AppIcons.Add, contentDescription = "打开快速添加")
                }
            }
        },
    ) { innerPadding ->
        val direction = LocalLayoutDirection.current
        val pagePadding = PaddingValues(
            start = innerPadding.calculateStartPadding(direction), top = innerPadding.calculateTopPadding(),
            end = innerPadding.calculateEndPadding(direction), bottom = if (activeFloatingBarStyle) 0.dp else innerPadding.calculateBottomPadding(),
        )
        val appBackNavigation = remember {
            AppBackNavigation(
                currentRoute = currentRoute,
                pageBackground = childScaffoldContainerColor,
                predictive = settings.predictiveBackEnabled,
                mainRoutes = mainRouteSet,
                interceptMainBack = interceptMainBack,
                onMainBack = ::handleMainBack,
                onPageBack = { if (!navController.navigateUp()) handleMainBack() },
                onMainPredictiveProgress = { event ->
                    predictiveBackDirection = if (event.swipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT) 1f else -1f
                    predictiveBackProgress = if (motionEnabled) event.progress else 0f
                },
                onMainPredictiveEnd = {
                    androidx.compose.animation.core.animate(predictiveBackProgress, 0f,
                        animationSpec = tween(if (motionEnabled) 160 else 0)) { value, _ -> predictiveBackProgress = value }
                },
            )
        }
        appBackNavigation.update(
            currentRoute = currentRoute,
            pageBackground = childScaffoldContainerColor,
            predictive = settings.predictiveBackEnabled,
            mainRoutes = mainRouteSet,
            interceptMainBack = interceptMainBack,
            onMainBack = ::handleMainBack,
            onPageBack = { if (!navController.navigateUp()) handleMainBack() },
            onMainPredictiveProgress = { event ->
                predictiveBackDirection = if (event.swipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT) 1f else -1f
                predictiveBackProgress = if (motionEnabled) event.progress else 0f
            },
            onMainPredictiveEnd = {
                androidx.compose.animation.core.animate(predictiveBackProgress, 0f,
                    animationSpec = tween(if (motionEnabled) 160 else 0)) { value, _ -> predictiveBackProgress = value }
            },
        )
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides androidx.compose.ui.unit.Density(
                density = baseDensity.density,
                fontScale = baseDensity.fontScale * (activeSettings.fontScale / settings.fontScale.coerceAtLeast(0.5f)),
            ),
            LocalFloatingNavigationInset provides activeFloatingInset,
            com.animeow.app.ui.agent.LocalAgentPageColors provides
                com.animeow.app.ui.agent.AgentPageColors(childScaffoldContainerColor, chromeContainerColor),
            LocalAnimeSharedTransitionState provides sharedTransitionState,
            LocalAppBackNavigation provides appBackNavigation,
            com.animeow.app.ui.visual.LocalFieldStyles provides globalStyles,
            com.animeow.app.ui.visual.LocalPositions provides globalPositions,
            LocalContentDensity provides activeSettings.contentDensity,
            LocalPageDensities provides rememberPageDensities(activeSettings),
        ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(pagePadding)
                .consumeWindowInsets(pagePadding)
                .glassBackdropSource(navigationBackdrop, activeFloatingNavigation && activeSettings.activeNavigationBarStyle == NavigationBarStyle.LIQUID_GLASS)
                .mainNavigationSwipe(
                    enabled = isMainDestination && !useNavigationRail && !navigationImeVisible && visual.history == null && !showExitDialog,
                    onSwipeLeft = { navigateRelativeDestination(1) },
                    onSwipeRight = { navigateRelativeDestination(-1) },
                ),
        ) {
            AnimatedVisibility(
                visible = isMainDestination && useNavigationRail,
                enter = if (!motionEnabled) EnterTransition.None else
                    fadeIn(tween(chromeAnimationDuration, easing = AniMeowEnterEasing)) +
                        scaleIn(
                            animationSpec = tween(chromeAnimationDuration, easing = AniMeowEnterEasing),
                            initialScale = if (settings.motionLevel == MotionLevel.FULL) 0.96f else 1f,
                        ),
                exit = if (!motionEnabled) ExitTransition.None else
                    fadeOut(tween(chromeAnimationDuration, easing = AniMeowExitEasing)) +
                        scaleOut(
                            animationSpec = tween(chromeAnimationDuration, easing = AniMeowExitEasing),
                            targetScale = if (settings.motionLevel == MotionLevel.FULL) 0.96f else 1f,
                        ),
            ) {
                NavigationRail(containerColor = chromeContainerColor) {
                    activeDestinations.forEach { destination ->
                        val selected = currentDestination == destination
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected && motionEnabled) 1.08f else 1f,
                            animationSpec = tween(
                                durationMillis = chromeAnimationDuration,
                                easing = AniMeowStandardEasing,
                            ),
                            label = "${destination.route}_rail_icon_scale",
                        )
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                navigateToMainDestination(destination)
                            },
                            icon = {
                                Icon(
                                    icon = if (selected) destination.selectedIcon else destination.icon,
                                    contentDescription = destination.label,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                                )
                            },
                            label = { Text(destination.label) },
                        )
                    }
                }
            }
        SharedTransitionLayout(modifier = Modifier.weight(1f).clipToBounds()) {
            CompositionLocalProvider(LocalSharedTransitionScope provides this) {
        NavHost(
            navController = navController,
            startDestination = resolvedStartDestination,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                if (isSharedDetailTransition(initialState, targetState)) {
                    fadeIn(tween(280, easing = AniMeowEnterEasing))
                } else {
                    val direction = mainRouteDirection(initialState.destination.route, targetState.destination.route)
                    pageTransitions.enter(direction ?: 1, switchingTabs = direction != null)
                }
            },
            exitTransition = {
                if (isSharedDetailTransition(initialState, targetState)) {
                    fadeOut(tween(200, easing = AniMeowExitEasing))
                } else {
                    val direction = mainRouteDirection(initialState.destination.route, targetState.destination.route)
                    pageTransitions.exit(direction ?: 1, switchingTabs = direction != null)
                }
            },
            popEnterTransition = {
                if (isSharedDetailTransition(targetState, initialState)) {
                    fadeIn(tween(260, easing = AniMeowEnterEasing))
                } else {
                    val direction = mainRouteDirection(initialState.destination.route, targetState.destination.route)
                    pageTransitions.enter(direction ?: -1, foreground = false, switchingTabs = direction != null)
                }
            },
            popExitTransition = {
                if (isSharedDetailTransition(targetState, initialState)) {
                    fadeOut(tween(220, easing = AniMeowExitEasing))
                } else {
                    val direction = mainRouteDirection(initialState.destination.route, targetState.destination.route)
                    pageTransitions.exit(direction ?: -1, foreground = true, switchingTabs = direction != null)
                }
            },
        ) {
            composable(AppDestination.TRACKER.route) { entry ->
                val pageActions = rememberPageActions(entry)
                LaunchedEffect(collectionType) { pageActions.discardOtherCollections(collectionType) }
                Scaffold(
                    containerColor = childScaffoldContainerColor,
                    contentWindowInsets = WindowInsets.statusBars,
                ) { padding ->
                    Column(Modifier.padding(padding).fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                com.animeow.app.ui.games.CollectionTypeTabs(collectionType, { collectionType = it }, visibleCategories)
                            }
                            if (settings.showAgentEntryInHome) {
                                com.animeow.app.ui.agent.AgentHomeEntry(
                                    busy = agentApp.agentBusy,
                                    modifier = Modifier.padding(end = 8.dp),
                                    onClick = { navController.navigate(AGENT_CHAT_ROUTE) },
                                )
                            }
                        }
                        val motionLevel = LocalMotionLevel.current
                        val collectionStates = rememberSaveableStateHolder()
                        AnimatedContent(
                            targetState = collectionType,
                            transitionSpec = {
                                if (motionLevel == MotionLevel.NONE) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    val duration = scaledMotionDurationMillis(180, motionLevel)
                                    fadeIn(tween(duration, easing = AniMeowStandardEasing)) togetherWith
                                        fadeOut(tween(duration, easing = AniMeowStandardEasing))
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                            label = "collection_type_content",
                        ) { targetType ->
                            val densityKey = com.animeow.app.ui.visual.resolveDensityKey(AppDestination.TRACKER.route, targetType)
                            CompositionLocalProvider(LocalContentDensity provides activeSettings.densityFor(densityKey.orEmpty())) {
                                collectionStates.SaveableStateProvider(targetType) {
                                    if (targetType == "game") {
                                        com.animeow.app.ui.games.GameScreen(
                                            activeSettings,
                                            Modifier.fillMaxSize(),
                                            pageActions = pageActions,
                                            onSelectionModeChanged = { trackerSelectionMode = it },
                                            onSeriesOpen = { seriesId ->
                                                sharedTransitionState.clearSeriesOrigin(seriesId)
                                                navController.navigate("series/$seriesId")
                                            },
                                        )
                                    } else if (targetType == "audio") {
                                        com.animeow.app.ui.audio.AudioWorkScreen(
                                            Modifier.fillMaxSize(),
                                            pageActions = pageActions,
                                            onSeriesOpen = { seriesId ->
                                                sharedTransitionState.clearSeriesOrigin(seriesId)
                                                navController.navigate("series/$seriesId")
                                            },
                                        )
                                    } else TrackerScreen(
                                        modifier = Modifier.fillMaxSize(),
                                        collectionSubjectType = targetType,
                                        settings = activeSettings,
                                        pageActions = pageActions,
                                        onGlobalSearchRequested = { navController.navigate(if (targetType == "live_action") LIVE_SEARCH_ROUTE else GLOBAL_SEARCH_ROUTE) },
                                        onSelectionModeChanged = { trackerSelectionMode = it },
                                        onAddAnime = { navController.navigate(when (targetType) {
                                            "live_action" -> LIVE_EDITOR_ROUTE
                                            "book" -> BOOK_EDITOR_ROUTE
                                            else -> EDITOR_ROUTE
                                        }) },
                                        onDiscoveryRequested = { navController.navigate(AppDestination.DISCOVERY.pageRoute) },
                                        onImportRequested = { navController.navigate(PROFILE_TOOLS_ROUTE) },
                                        onFollowListRequested = { navController.navigate(FOLLOW_LIST_ROUTE) },
                                        onAnimeClick = { animeId -> navController.navigate("anime/$animeId") },
                                        onSeriesClick = { seriesId -> navController.navigate("series/$seriesId") },
                                        onHomeLayoutSelected = onHomeLayoutSelected,
                                        onDetailLayoutSelected = onDetailLayoutSelected,
                                        onContentDensitySelected = onContentDensitySelected,
                                        onFontScaleChanged = onFontScaleChanged,
                                        onCornerScaleChanged = onCornerScaleChanged,
                                        onGridColumnsChanged = onGridColumnsChanged,
                                        onCoverAspectRatioSelected = onCoverAspectRatioSelected,
                                        onCoverTitlePositionSelected = onCoverTitlePositionSelected,
                                        onShowTitleChanged = onShowTitleChanged,
                                        onShowStatusChanged = onShowStatusChanged,
                                        onShowRatingChanged = onShowRatingChanged,
                                        onShowProgressChanged = onShowProgressChanged,
                                        onCardInfoOrderChanged = onCardInfoOrderChanged,
                                        onRatingBadgeColorStyleSelected = onRatingBadgeColorStyleSelected,
                                        onRatingBadgeCustomColorSelected = onRatingBadgeCustomColorSelected,
                                        onCardSwipeActionsEnabledChanged = onCardSwipeActionsEnabledChanged,
                                        onSwipeStartActionSelected = onSwipeStartActionSelected,
                                        onSwipeEndActionSelected = onSwipeEndActionSelected,
                                        onAnimeEdit = { animeId -> navController.navigate("anime/edit?animeId=$animeId") },
                                        onAutoCompleteStatusChanged = onAutoCompleteStatusChanged,
                                        onCompletionStatusSelected = onCompletionStatusSelected,
                                    )
                                }
                            }
                        }
                    }
                }
                com.animeow.app.ui.tracker.QuickAddHost(pageActions, collectionType) { navController.navigate(it) }
            }
            listOf(AppDestination.DISCOVERY.route, AppDestination.DISCOVERY.pageRoute).forEach { route ->
            composable(route) { entry ->
                val pageActions = rememberPageActions(entry)
                val showBack = route == AppDestination.DISCOVERY.pageRoute
                Scaffold(
                    containerColor = childScaffoldContainerColor,
                    contentWindowInsets = WindowInsets.statusBars,
                ) { padding ->
                        DiscoveryScreen(
                            modifier = Modifier.padding(padding),
                            pageActions = pageActions,
                            onBackRequested = if (showBack) ({ navController.navigateUp(); Unit }) else null,
                            onGlobalSearchRequested = { navController.navigate(GLOBAL_SEARCH_ROUTE) },
                            onAnimeImported = { animeId -> navController.navigate("anime/$animeId") },
                            onImageSearchRequested = { navController.navigate(IMAGE_SEARCH_ROUTE) },
                            onCommunityRequested = { navController.navigate(AppDestination.COMMUNITY.pageRoute) },
                        )
                }
            }
            }
            listOf(AppDestination.CALENDAR.route, calendarWatchDateRoutePattern).forEach { route ->
            composable(
                route,
                arguments = if (route == calendarWatchDateRoutePattern) com.animeow.app.ui.navigation.calendarWatchArguments else emptyList(),
            ) { entry ->
                val initialWatchDate = entry.arguments?.getString(CALENDAR_WATCH_DATE_ARG)?.let { value ->
                    runCatching { java.time.LocalDate.parse(value) }.getOrNull()
                }
                val pageActions = rememberPageActions(entry)
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("日历") },
                            actions = {
                                IconButton(onClick = { navController.navigate(GLOBAL_SEARCH_ROUTE) }) {
                                    Icon(AppIcons.Search, contentDescription = "全局搜索")
                                }
                                IconButton(onClick = { navController.requestPageAction(PageAction.CUSTOMIZE_CALENDAR) }) {
                                    Icon(AppIcons.Tune, contentDescription = "定制日历页")
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = chromeContainerColor,
                                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                        )
                    },
                    containerColor = childScaffoldContainerColor,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                ) { padding ->
                        CalendarScreen(
                            modifier = Modifier.padding(padding),
                            settings = activeSettings,
                            pageActions = pageActions,
                            onAnimeClick = { animeId ->
                                sharedTransitionState.clearOrigin(animeId)
                                navController.navigate("anime/$animeId")
                            },
                            onEditAnime = { animeId -> navController.navigate("anime/edit?animeId=$animeId") },
                            onCalendarLayoutPresetSelected = onCalendarLayoutPresetSelected,
                            initialWatchDate = initialWatchDate,
                            initialEventId = entry.arguments?.getString(WATCH_EVENT_ARG),
                            onOpenWatchRecord = { event ->
                                navController.navigate(com.animeow.app.ui.navigation.workRecordsRoute(
                                    event.animeId, event.watchEpisode ?: 0, event.id))
                            },
                        )
                }
            }
            }
            listOf(AppDestination.COMMUNITY.route, AppDestination.COMMUNITY.pageRoute).forEach { route ->
            composable(route) { entry ->
                val pageActions = rememberPageActions(entry)
                CommunityScreen(
                    onMessagesRequested = { navController.navigate(COMMUNITY_INBOX_ROUTE) },
                    unreadMessages = inboxState.unreadCount,
                    pageActions = pageActions,
                    onPersonalCenterRequested = { navController.navigate(PERSONAL_CENTER_ROUTE) },
                    onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                    onCharacterCommunityRequested = { navController.navigate(CHARACTER_COMMUNITY_ROUTE) },
                    onManagementRequested = { navController.navigate(COMMUNITY_MANAGEMENT_ROUTE) },
                    onPostClick = { post -> navController.navigate("community/post/${post.id}") },
                    onUserClick = { userId -> navController.navigate("community/user/$userId") },
                    onBack = navController::navigateUp,
                    showBack = route == AppDestination.COMMUNITY.pageRoute,
                    topBarContainerColor = chromeContainerColor,
                )
            }
            }
            composable(AppDestination.PROFILE.route) {
                PersonalCenterScreen(
                    onSupportRequested = { navController.navigate(SUPPORT_ROUTE) },
                    onAnnouncementsRequested = { navController.navigate(ANNOUNCEMENTS_ROUTE) },
                    unreadAnnouncements = announcements.unreadCount,
                    onMessagesRequested = { navController.navigate(COMMUNITY_INBOX_ROUTE) },
                    unreadMessages = inboxState.unreadCount,
                    onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                    onCommunityRequested = { navController.navigate(AppDestination.COMMUNITY.pageRoute) },
                    onCreatePostRequested = {
                        navController.navigate(AppDestination.COMMUNITY.pageRoute)
                        navController.requestPageAction(PageAction.COMPOSE_POST)
                    },
                    onPostClick = { navController.navigate("community/post/$it") },
                    onSettingsRequested = { navController.navigate(SETTINGS_ROUTE) },
                    onToolsRequested = { navController.navigate(PROFILE_TOOLS_ROUTE) },
                    onStatisticsRequested = { navController.navigate(AppDestination.STATISTICS.pageRoute) },
                    onRemindersRequested = { navController.navigate(REMINDER_MANAGEMENT_ROUTE) },
                    onCustomizationRequested = { navController.navigate(CUSTOMIZATION_ROUTE) },
                    onOpenAnimeDetail = {
                        sharedTransitionState.clearOrigin(it)
                        navController.navigate("anime/$it")
                    },
                    onLegadoSyncRequested = { navController.navigate(LEGADO_SYNC_ROUTE) },
                    onAgentRequested = if (activeSettings.showAgentEntryInProfile) ({ navController.navigate(AGENT_CHAT_ROUTE) }) else null,
                    showVersion = activeSettings.showVersionInProfile,
                    showCommunityActivity = activeSettings.showCommunityActivityInProfile,
                )
            }
            composable(COMMUNITY_INBOX_ROUTE) {
                CommunityInboxScreen(
                    onBack = navController::navigateUp,
                    onLogin = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                    onPostClick = { navController.navigate("community/post/$it") },
                    onUserClick = { navController.navigate("community/user/$it") },
                    viewModel = inboxViewModel,
                )
            }
            profileRoutes(navController, settings, pendingBangumiOAuth, onBangumiOAuthConsumed)
            composable(
                "$SETTINGS_ROUTE?section={section}",
                arguments = listOf(navArgument("section") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(when (entry.arguments?.getString("section")) {
                                "data", "account" -> "账号与数据"
                                "tools", "community", "widget" -> "工具与内容"
                                "help" -> "帮助与维护"
                                else -> "设置"
                            }) },
                            navigationIcon = {
                                IconButton(onClick = navController::navigateUp) {
                                    Icon(AppIcons.Back, contentDescription = "返回")
                                }
                            },
                        )
                    },
                ) { padding ->
                    SettingsScreen(
                        initialSection = entry.arguments?.getString("section"),
                        onSearchRequested = { navController.navigate("$GLOBAL_SEARCH_ROUTE?scope=settings") },
                        onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                        onToolsRequested = { navController.navigate(PROFILE_TOOLS_ROUTE) },
                        onSectionRequested = { section -> navController.navigate("$SETTINGS_ROUTE?section=${Uri.encode(section)}") },
                        onControlRequested = { query, section -> navController.navigate(customizationRoute(query, section)) },
                        onCustomizationSectionRequested = { section -> navController.navigate(customizationRoute(section = section)) },
                        onDataToolsRequested = { navController.navigate("$PROFILE_TOOLS_ROUTE?section=data") },
                        onBangumiUploadRequested = { navController.navigate(BANGUMI_UPLOAD_ROUTE) },
                        onBangumiImportRequested = { navController.navigate(BANGUMI_IMPORT_ROUTE) },
                        onLegadoSyncRequested = { navController.navigate(LEGADO_SYNC_ROUTE) },
                        onUserManualRequested = { navController.navigate(USER_MANUAL_ROUTE) },
                        onHelpRequested = { navController.navigate(HELP_ROUTE) },
                        onDiagnosticsRequested = { navController.navigate(DIAGNOSTICS_ROUTE) },
                        onFeedbackPoolRequested = { navController.navigate(FEEDBACK_POOL_ROUTE) },
                        onAboutRequested = { navController.navigate(ABOUT_ROUTE) },
                        onBlockManagementRequested = { navController.navigate(COMMUNITY_BLOCKLIST_ROUTE) },
                        settings = settings,
                        onThemeModeSelected = onThemeModeSelected,
                        onPredictiveBackEnabledChanged = onPredictiveBackEnabledChanged,
                        onExitBehaviorChanged = onExitBehaviorChanged,
                        onShowDiscoveryChanged = onShowDiscoveryChanged,
                        onShowCalendarChanged = onShowCalendarChanged,
                        onShowCommunityChanged = onShowCommunityChanged,
                        onShowStatisticsChanged = onShowStatisticsChanged,
                        onShowAssistantChanged = onShowAssistantChanged,
                        onShowAgentEntryInHomeChanged = onShowAgentEntryInHomeChanged,
                        onShowAgentEntryInProfileChanged = onShowAgentEntryInProfileChanged,
                        onShowAgentEntryInDetailChanged = onShowAgentEntryInDetailChanged,
                        onShowVersionInProfileChanged = onShowVersionInProfileChanged,
                        onNavigationOrderChanged = onNavigationOrderChanged,
                        onStartDestinationSelected = onStartDestinationSelected,
                        onCustomizationRequested = { navController.navigate(CUSTOMIZATION_ROUTE) },
                        modifier = Modifier.padding(padding),
                    )
                }
            }
            searchRoutes(navController, activeSettings)
            libraryRoutes(navController, activeSettings, chromeContainerColor)
            composable(
                route = CHARACTERS_ROUTE_PATTERN,
                arguments = listOf(
                    navArgument("characterId") {
                        type = NavType.LongType
                        defaultValue = -1L
                    },
                ),
            ) { entry ->
                CharacterManagementScreen(
                    settings = activeSettings,
                    onBack = navController::navigateUp,
                    onGroupsRequested = { navController.navigate(CHARACTER_GROUPS_ROUTE) },
                    onLayoutSelected = onCharacterLayoutSelected,
                    onImageAlignmentSelected = onCharacterImageAlignmentSelected,
                    onShowMetadataChanged = onCharacterShowMetadataChanged,
                    onShowRatingChanged = onCharacterShowRatingChanged,
                    initialCharacterId = entry.arguments?.getLong("characterId")?.takeIf { it > 0 },
                )
            }
            composable(
                route = CHARACTER_GROUPS_ROUTE_PATTERN,
                arguments = listOf(
                    navArgument("groupId") {
                        type = NavType.LongType
                        defaultValue = -1L
                    },
                ),
            ) { entry ->
                CharacterGroupsScreen(
                    settings = settings,
                    onBack = navController::navigateUp,
                    onCommunityRequested = { navController.navigate(CHARACTER_COMMUNITY_ROUTE) },
                    initialGroupId = entry.arguments?.getLong("groupId")?.takeIf { it > 0 },
                )
            }
            composable(CHARACTER_COMMUNITY_ROUTE) { entry ->
                val shares = remember(entry) { CharacterShareRequests(entry.savedStateHandle) }
                val pendingShare by shares.pending.collectAsStateWithLifecycle()
                val approvedShare = remember(pendingShare) { shares.decode(pendingShare) }
                CharacterCommunityScreen(
                    settings = settings,
                    onBack = navController::navigateUp,
                    initialRequest = approvedShare,
                    onInitialRequestConsumed = { approvedShare?.let(shares::consume) },
                )
            }
            preferenceRoutes(navController) {
                collectionType = "all"
                navController.enterVisualEditorFromSettings()
                visual.open()
            }
            communityRoutes(navController)
            composable(PERSONAL_CENTER_ROUTE) {
                PersonalCenterScreen(
                    onSupportRequested = { navController.navigate(SUPPORT_ROUTE) },
                    onAnnouncementsRequested = { navController.navigate(ANNOUNCEMENTS_ROUTE) },
                    unreadAnnouncements = announcements.unreadCount,
                    onBack = navController::navigateUp,
                    onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                    onCommunityRequested = { navController.navigate(AppDestination.COMMUNITY.pageRoute) },
                    onCreatePostRequested = {
                        navController.navigate(AppDestination.COMMUNITY.pageRoute)
                        navController.requestPageAction(PageAction.COMPOSE_POST)
                    },
                    onPostClick = { navController.navigate("community/post/$it") },
                    onSettingsRequested = { navController.navigate(SETTINGS_ROUTE) },
                    onToolsRequested = { navController.navigate(PROFILE_TOOLS_ROUTE) },
                    onStatisticsRequested = { navController.navigate(AppDestination.STATISTICS.pageRoute) },
                    onRemindersRequested = { navController.navigate(REMINDER_MANAGEMENT_ROUTE) },
                    onCustomizationRequested = { navController.navigate(CUSTOMIZATION_ROUTE) },
                    onOpenAnimeDetail = {
                        sharedTransitionState.clearOrigin(it)
                        navController.navigate("anime/$it")
                    },
                    onLegadoSyncRequested = { navController.navigate(LEGADO_SYNC_ROUTE) },
                    onAgentRequested = if (activeSettings.showAgentEntryInProfile) ({ navController.navigate(AGENT_CHAT_ROUTE) }) else null,
                    showVersion = activeSettings.showVersionInProfile,
                    showCommunityActivity = activeSettings.showCommunityActivityInProfile,
                )
            }
            composable(FEEDBACK_POOL_ROUTE) {
                FeedbackPoolScreen(
                    onBack = navController::navigateUp,
                    onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                )
            }
            maintenanceRoutes(navController, updateViewModel)
            animeRoutes(navController, activeSettings, returnToPlaybackHistory,
                onDetailModuleOrderChanged, onHiddenDetailModulesChanged, onDetailCardStyleSelected,
                onCollectionReset = { collectionType = "all" })
        }
            }
        }
        }
        }
    }


    }
    }

    }
    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("退出 AniMeow") },
            text = { Text("确定要退出应用吗？") },
            confirmButton = {
                TextButton(onClick = {
                    showExitDialog = false
                    onExitRequested()
                }) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) { Text("取消") }
            },
        )
    }

    // 授权回跳只在账号与同步页消费；确保回到前台后自动进入该页
    if (pendingBangumiOAuth != null) {
        LaunchedEffect(pendingBangumiOAuth.key) {
            navController.navigate(CLOUD_ACCOUNT_ROUTE) { launchSingleTop = true }
        }
    }
    pendingCommunityRequest?.let { request ->
        AlertDialog(
            onDismissRequest = onCommunityLaunchRequestConsumed,
            title = { Text("识别到角色群组分享") },
            text = {
                Text(
                    "检测到 ${request.displayToken}。打开后只会先加载群组与本地差异预览，" +
                        "不会自动导入或修改资料库。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        navController.navigate(CHARACTER_COMMUNITY_ROUTE) { launchSingleTop = true }
                        val entry = navController.currentBackStackEntry
                        if (entry?.destination?.route == CHARACTER_COMMUNITY_ROUTE &&
                            CharacterShareRequests(entry.savedStateHandle).request(request)) {
                            onCommunityLaunchRequestConsumed()
                        }
                    },
                ) { Text("查看预览") }
            },
            dismissButton = {
                TextButton(onClick = onCommunityLaunchRequestConsumed) { Text("忽略") }
            },
        )
    }
    AppUpdateDialog(
        dialog = updateState.dialog,
        onDownload = updateViewModel::downloadAvailableUpdate,
        onInstall = updateViewModel::installDownloadedUpdate,
        onIgnore = updateViewModel::ignoreAvailableVersion,
        onDismiss = updateViewModel::dismissDialog,
        onCancelDownload = updateViewModel::cancelDownload,
    )

}

@Composable
internal fun Modifier.mainNavigationSwipe(
    enabled: Boolean,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    val left by rememberUpdatedState(onSwipeLeft)
    val right by rememberUpdatedState(onSwipeRight)
    pointerInput(Unit) {
        val reservedEdge = 24.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x <= reservedEdge || down.position.x >= size.width - reservedEdge) return@awaitEachGesture
            var totalX = 0f
            var totalY = 0f
            var blocked = false
            var elapsed: Long
            do {
                // Let tabs, sliders and nested scrollables consume their drag first.
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.changes.size != 1) return@awaitEachGesture
                val change = event.changes.single()
                if (change.id != down.id) return@awaitEachGesture
                val delta = change.position - change.previousPosition
                totalX += delta.x
                totalY += delta.y
                if (change.isConsumed && delta != androidx.compose.ui.geometry.Offset.Zero) blocked = true
                elapsed = change.uptimeMillis - down.uptimeMillis
            } while (change.pressed)
            if (shouldSwitchMainPage(totalX / density, totalY / density, elapsed, blocked)) {
                if (totalX < 0f) left() else right()
            }
        }
    }
}


private fun handleExit(
    behavior: com.animeow.app.ui.theme.ExitBehavior,
    onExit: () -> Unit,
    onShowDialog: () -> Unit,
    onDoubleBackFirst: () -> Unit,
    doubleBackPressedAt: Long,
) {
    when (behavior) {
        com.animeow.app.ui.theme.ExitBehavior.DIRECT -> onExit()
        com.animeow.app.ui.theme.ExitBehavior.CONFIRM_DIALOG -> onShowDialog()
        com.animeow.app.ui.theme.ExitBehavior.DOUBLE_PRESS -> {
            val now = System.currentTimeMillis()
            if (now - doubleBackPressedAt < 2000) {
                onExit()
            } else {
                onDoubleBackFirst()
            }
        }
    }
}
