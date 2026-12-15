package com.animeow.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.animeow.app.data.remote.BangumiOAuthCallback
import com.animeow.app.ui.cloud.CloudAccountScreen
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.navigation.appComposable as composable
import com.animeow.app.ui.screens.ProfileScreen
import com.animeow.app.ui.theme.AppearanceSettings

@OptIn(ExperimentalMaterial3Api::class)
internal fun NavGraphBuilder.profileRoutes(
    navController: NavHostController,
    settings: AppearanceSettings,
    pendingBangumiOAuth: BangumiOAuthCallback?,
    onBangumiOAuthConsumed: () -> Unit,
) {
    composable(
        "$PROFILE_TOOLS_ROUTE?section={section}",
        arguments = listOf(navArgument("section") { type = NavType.StringType; nullable = true; defaultValue = null }),
    ) { entry ->
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("全部工具") },
                    actions = {
                        IconButton(onClick = { navController.navigate(SETTINGS_ROUTE) }) {
                            Icon(AppIcons.Settings, contentDescription = "设置")
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = navController::navigateUp) {
                            Icon(AppIcons.Back, contentDescription = "返回")
                        }
                    },
                )
            },
        ) { padding ->
            ProfileScreen(
                initialSection = entry.arguments?.getString("section"),
                settings = settings,
                onCustomizationRequested = { navController.navigate(CUSTOMIZATION_ROUTE) },
                onLibraryManagementRequested = { navController.navigate(LIBRARY_MANAGEMENT_ROUTE) },
                onReminderManagementRequested = { navController.navigate(REMINDER_MANAGEMENT_ROUTE) },
                onTrashRequested = { navController.navigate(TRASH_ROUTE) },
                onDuplicateCleanupRequested = { navController.navigate(DUPLICATES_ROUTE) },
                onSeriesShelfRequested = { navController.navigate(SERIES_SHELF_ROUTE) },
                onTagIndexRequested = { navController.navigate(TAG_INDEX_ROUTE) },
                onStatisticsRequested = { navController.navigate(AppDestination.STATISTICS.pageRoute) },
                onAnimeAnalysisRequested = { navController.navigate(ANIME_ANALYSIS_ROUTE) },
                onAgentRequested = { navController.navigate(AGENT_CHAT_ROUTE) },
                onTierListRequested = { navController.navigate(TIER_LIST_ROUTE) },
                onCharactersRequested = { navController.navigate(CHARACTERS_ROUTE) },
                onCommunityRequested = { navController.navigate(AppDestination.COMMUNITY.pageRoute) },
                onBangumiImportRequested = { navController.navigate(BANGUMI_IMPORT_ROUTE) },
                onBangumiUploadRequested = { navController.navigate(BANGUMI_UPLOAD_ROUTE) },
                onLegadoSyncRequested = { navController.navigate(LEGADO_SYNC_ROUTE) },
                onOpenAnimeDetail = { navController.navigate("anime/$it") },
                onFollowListRequested = { navController.navigate(FOLLOW_LIST_ROUTE) },
                onSpreadsheetTransferRequested = { navController.navigate(SPREADSHEET_TRANSFER_ROUTE) },
                onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
                onDiagnosticsRequested = { navController.navigate(DIAGNOSTICS_ROUTE) },
                onFeedbackPoolRequested = { navController.navigate(FEEDBACK_POOL_ROUTE) },
                onHelpRequested = { navController.navigate(HELP_ROUTE) },
                onAboutRequested = { navController.navigate(ABOUT_ROUTE) },
                onUserManualRequested = { navController.navigate(USER_MANUAL_ROUTE) },
                modifier = Modifier.padding(padding),
            )
        }
    }
    composable(CLOUD_ACCOUNT_ROUTE) {
        CloudAccountScreen(
            onBack = navController::navigateUp,
            onFeedbackPoolRequested = { navController.navigate(FEEDBACK_POOL_ROUTE) },
            onBangumiImportRequested = { navController.navigate(BANGUMI_IMPORT_ROUTE) },
            onBangumiUploadRequested = { navController.navigate(BANGUMI_UPLOAD_ROUTE) },
            onBangumiAddMissing = { navController.navigate(BANGUMI_ADD_ROUTE) },
            pendingBangumiOAuth = pendingBangumiOAuth,
            onBangumiOAuthConsumed = onBangumiOAuthConsumed,
        )
    }
    composable(ANNOUNCEMENTS_ROUTE) {
        com.animeow.app.ui.announcements.AnnouncementScreen(
            onBack = { navController.navigateUp() },
            onLogin = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
        )
    }
}
