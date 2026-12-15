package com.animeow.app.ui.navigation

import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.animeow.app.ui.importer.BangumiImportScreen
import com.animeow.app.ui.importer.BangumiUploadScreen
import com.animeow.app.ui.importer.SpreadsheetTransferScreen
import com.animeow.app.ui.preferences.CustomizationScreen
import com.animeow.app.ui.preferences.BrandingScreen
import com.animeow.app.ui.reader.LegadoSyncScreen
import com.animeow.app.ui.reader.NoveliaScreen
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.animeow.app.ui.navigation.appComposable as composable

internal fun NavGraphBuilder.preferenceRoutes(navController: NavHostController, onVisual: () -> Unit = {}) {
    composable(BANGUMI_IMPORT_ROUTE) {
        BangumiImportScreen(
            onBack = navController::navigateUp,
            onMerge = { navController.navigate(BANGUMI_UPLOAD_ROUTE) },
            onAddMissing = { navController.navigate(BANGUMI_ADD_ROUTE) },
        )
    }
    composable(
        "$BANGUMI_ADD_ROUTE?kind={kind}",
        arguments = listOf(navArgument("kind") { type = NavType.StringType; defaultValue = "" }),
    ) { entry ->
        BangumiUploadScreen(
            onBack = navController::navigateUp,
            onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
            startWithMissing = true,
            initialKind = entry.arguments?.getString("kind").orEmpty(),
        )
    }
    composable(BANGUMI_UPLOAD_ROUTE) {
        BangumiUploadScreen(
            onBack = navController::navigateUp,
            onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
        )
    }
    composable(FOLLOW_LIST_ROUTE) {
        com.animeow.app.ui.importer.FollowListScreen(navController::navigateUp, { navController.navigate("anime/$it") })
    }
    composable(SPREADSHEET_TRANSFER_ROUTE) {
        SpreadsheetTransferScreen(onBack = navController::navigateUp)
    }
    composable(LEGADO_SYNC_ROUTE) {
        LegadoSyncScreen(onBack = navController::navigateUp)
    }
    composable(
        route = NOVELIA_ROUTE_PATTERN,
        arguments = listOf(
            navArgument("query") { type = NavType.StringType; defaultValue = "" },
            navArgument("bookId") { type = NavType.LongType; defaultValue = 0L },
            navArgument("downloads") { type = NavType.BoolType; defaultValue = false },
        ),
    ) { entry ->
        NoveliaScreen(onBack = navController::navigateUp, openDownloads = entry.arguments?.getBoolean("downloads") == true)
    }
    composable(
        route = CUSTOMIZATION_ROUTE_PATTERN,
        arguments = listOf(
            navArgument("query") {
                type = NavType.StringType
                defaultValue = ""
            },
            navArgument("section") {
                type = NavType.StringType
                defaultValue = ""
            },
        ),
    ) { entry ->
        CustomizationScreen(
            onVisual = onVisual,
            onBack = navController::navigateUp,
            onCloudAccountRequested = { navController.navigate(CLOUD_ACCOUNT_ROUTE) },
            onBrandingRequested = { navController.navigate(BRANDING_ROUTE) },
            initialQuery = entry.arguments?.getString("query").orEmpty(),
            initialSection = entry.arguments?.getString("section")?.takeIf(String::isNotBlank),
        )
    }
    composable(BRANDING_ROUTE) {
        BrandingScreen(onBack = navController::navigateUp)
    }
}
