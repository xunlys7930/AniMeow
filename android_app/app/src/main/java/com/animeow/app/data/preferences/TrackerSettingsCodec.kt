package com.animeow.app.data.preferences

import org.json.JSONObject

/** Portable profiles and native backups share the same keys and legacy defaults. */
internal object TrackerSettingsCodec {
    fun toJson(value: TrackerSettings): JSONObject = JSONObject()
        .put("hiddenHomeStatusIds", value.hiddenHomeStatusIds.joinToString(","))
        .put("hiddenActionStatusIds", value.hiddenActionStatusIds.joinToString(","))
        .put("progressPlacement", value.progressPlacement.name)
        .put("defaultStartStatus", value.defaultStartStatus)
        .put("lastSelectedStatus", value.lastSelectedStatus)
        .put("lastSubjectType", value.lastSubjectType)
        .put("lastSortKey", value.lastSortKey)
        .put("sortAscending", value.sortAscending)
        .put("groupSeriesOnHome", value.groupSeriesOnHome)
        .put("showStandaloneBookshelf", value.showStandaloneBookshelf)
        .put("homeBottomScope", value.homeBottomScope.storageKey)
        .put("bentoCollectionLayout", value.bentoCollectionLayout.storageKey)
        .put("layoutCardStyles", value.layoutCardStyles)
        .put("showContinueWatching", value.showContinueWatching)
        .put("showRecentAdded", value.showRecentAdded)
        .put("homeModuleOrder", value.homeModuleOrder.joinToString(",") { it.storageKey })
        .put("showIncompleteMetadata", value.showIncompleteMetadata)
        .put("showHomeCalendar", value.showHomeCalendar)
        .put("showWeeklyRecap", value.showWeeklyRecap)
        .put("showRecentPlayback", value.showRecentPlayback)
        .put("showSubjectType", value.showSubjectType)
        .put("showSeriesCount", value.showSeriesCount)
        .put("showStatusCount", value.showStatusCount)
        .put("timelineGroupField", value.timelineGroupField.storageKey)
        .put("showUpdateWeekday", value.showUpdateWeekday)
        .put("showCoverStatus", value.showCoverStatus)
        .put("statusBadgeBackground", value.statusBadgeBackground.storageKey)
        .put("statusBadgeCustomColor", value.statusBadgeCustomColor)
        .put("showCoverRating", value.showCoverRating)
        .put("showBangumiCardRating", value.showBangumiCardRating)
        .put("showCoverProgress", value.showCoverProgress)
        .put("showCoverSubjectType", value.showCoverSubjectType)
        .put("showCoverSeriesCount", value.showCoverSeriesCount)
        .put("showCoverUpdateWeekday", value.showCoverUpdateWeekday)
        .put("autoSyncNetworkCovers", value.autoSyncNetworkCovers)
        .put("infoScale", value.infoScale)
        .put("infoOpacity", value.infoOpacity)
        .put("infoTextOpacity", value.infoTextOpacity)
        .put("infoDarkBackgroundOpacity", value.infoDarkBackgroundOpacity)
        .put("infoLightBackgroundOpacity", value.infoLightBackgroundOpacity)
        .put("cardSurfaceOpacity", value.cardSurfaceOpacity)
        .put("statusFillOpacity", value.statusFillOpacity)
        .put("ratingFillOpacity", value.ratingFillOpacity)
        .put("infoCornerDp", value.infoCornerDp)
        .put("coverCornerDp", value.coverCornerDp)
        .put("coverImageOpacity", value.coverImageOpacity)
        .put("coverSaturation", value.coverSaturation)
        .put("coverFitMode", value.coverFitMode.storageKey)
        .put("cardGapDp", value.cardGapDp)
        .put("cardTitleSizeSp", value.cardTitleSizeSp)
        .put("cardTitleLines", value.cardTitleLines)
        .put("cardTitleWeight", value.cardTitleWeight)
        .put("visualStyles", CardStyles.normalize(value.visualStyles))
        .put("visualOffsets", CardOffsets.normalize(value.visualOffsets))
        .put("coverProgressAlpha", value.coverProgressAlpha)
        .put("detailTitleSizeSp", value.detailTitleSizeSp)
        .put("detailTitleLines", value.detailTitleLines)
        .put("detailTitleWeight", value.detailTitleWeight)
        .put("detailCoverCornerDp", value.detailCoverCornerDp)
        .put("detailCoverAspectRatio", value.detailCoverAspectRatio)
        .put("detailProgressBarHeightDp", value.detailProgressBarHeightDp)
        .put("seriesCoverStackStyle", value.seriesCoverStackStyle.storageKey)
        .put("seriesCoverCornerDp", value.seriesCoverCornerDp)
        .put("seriesCoverAspectRatio", value.seriesCoverAspectRatio)
        .put("seriesTitleSizeSp", value.seriesTitleSizeSp)
        .put("seriesTitleLines", value.seriesTitleLines)
        .put("seriesQuickEditSizeDp", value.seriesQuickEditSizeDp)
        .put("seriesQuickEditOpacity", value.seriesQuickEditOpacity)

    fun fromJson(json: JSONObject): TrackerSettings = TrackerSettings(
        hiddenHomeStatusIds = parseStatusIds(json.optString("hiddenHomeStatusIds")),
        hiddenActionStatusIds = parseStatusIds(json.optString("hiddenActionStatusIds")),
        progressPlacement = CardProgressPlacement.fromStorage(json.optString("progressPlacement")),
        defaultStartStatus = json.optString("defaultStartStatus", TRACKER_START_LAST_STATUS),
        lastSelectedStatus = json.optString("lastSelectedStatus", "全部"),
        lastSubjectType = json.optString("lastSubjectType", "all"),
        lastSortKey = json.optString("lastSortKey", "recent"),
        sortAscending = json.optBoolean("sortAscending", false),
        groupSeriesOnHome = json.optBoolean("groupSeriesOnHome", true),
        showStandaloneBookshelf = json.optBoolean("showStandaloneBookshelf", true),
        homeBottomScope = HomeBottomScope.fromStorage(json.optString("homeBottomScope")),
        layoutCardStyles = json.optString("layoutCardStyles"),
        bentoCollectionLayout = BentoCollectionLayout.fromStorage(json.optString("bentoCollectionLayout")),
        showContinueWatching = json.optBoolean("showContinueWatching", true),
        showRecentAdded = json.optBoolean("showRecentAdded", false),
        homeModuleOrder = com.animeow.app.data.preferences.HomeModule.parse(json.optString("homeModuleOrder")),
        showIncompleteMetadata = json.optBoolean("showIncompleteMetadata", false),
        showHomeCalendar = json.optBoolean("showHomeCalendar", false),
        showWeeklyRecap = json.optBoolean("showWeeklyRecap", false),
        showRecentPlayback = json.optBoolean("showRecentPlayback", true),
        showSubjectType = json.optBoolean("showSubjectType", false),
        showSeriesCount = json.optBoolean("showSeriesCount", true),
        showStatusCount = json.optBoolean("showStatusCount", true),
        timelineGroupField = com.animeow.app.ui.theme.TimelineGroupField.fromStorage(json.optString("timelineGroupField")),
        showUpdateWeekday = json.optBoolean("showUpdateWeekday", false),
        showCoverStatus = json.optBoolean("showCoverStatus", true),
        statusBadgeBackground = StatusBadgeBackground.fromStorage(json.optString("statusBadgeBackground")),
        statusBadgeCustomColor = json.optLong("statusBadgeCustomColor", 0xFF466B59),
        showCoverRating = json.optBoolean("showCoverRating", true),
        showBangumiCardRating = json.optBoolean("showBangumiCardRating", false),
        showCoverProgress = json.optBoolean("showCoverProgress", true),
        showCoverSubjectType = json.optBoolean("showCoverSubjectType", false),
        showCoverSeriesCount = json.optBoolean("showCoverSeriesCount", true),
        showCoverUpdateWeekday = json.optBoolean("showCoverUpdateWeekday", false),
        autoSyncNetworkCovers = json.optBoolean("autoSyncNetworkCovers", false),
        infoScale = json.optDouble("infoScale", 1.0).toFloat(),
        infoOpacity = json.optDouble("infoOpacity", 0.88).toFloat(),
        infoTextOpacity = json.optDouble("infoTextOpacity", 1.0).toFloat(),
        cardSurfaceOpacity = json.optDouble("cardSurfaceOpacity", 1.0).toFloat(),
        statusFillOpacity = json.optDouble("statusFillOpacity", -1.0).toFloat(),
        ratingFillOpacity = json.optDouble("ratingFillOpacity", -1.0).toFloat(),
        infoDarkBackgroundOpacity = json.optDouble(
            "infoDarkBackgroundOpacity",
            json.optDouble("infoOpacity", 0.88),
        ).toFloat(),
        infoLightBackgroundOpacity = json.optDouble(
            "infoLightBackgroundOpacity",
            json.optDouble("infoOpacity", 0.88),
        ).toFloat(),
        infoCornerDp = json.optDouble("infoCornerDp", 8.0).toFloat(),
        coverCornerDp = json.optDouble("coverCornerDp", 12.0).toFloat(),
        coverImageOpacity = json.optDouble("coverImageOpacity", 1.0).toFloat(),
        coverSaturation = json.optDouble("coverSaturation", 1.0).toFloat(),
        coverFitMode = CoverFitMode.fromStorage(json.optString("coverFitMode")),
        cardGapDp = json.optInt("cardGapDp", -1),
        cardTitleSizeSp = json.optInt("cardTitleSizeSp", 0),
        cardTitleLines = json.optInt("cardTitleLines", 0),
        cardTitleWeight = json.optInt("cardTitleWeight", 0),
        visualStyles = json.optString("visualStyles"),
        visualOffsets = json.optString("visualOffsets"),
        coverProgressAlpha = json.optDouble("coverProgressAlpha", 0.55).toFloat(),
        detailTitleSizeSp = json.optInt("detailTitleSizeSp", 0),
        detailTitleLines = json.optInt("detailTitleLines", 0),
        detailTitleWeight = json.optInt("detailTitleWeight", 0),
        detailCoverCornerDp = json.optDouble("detailCoverCornerDp", -1.0).toFloat(),
        detailCoverAspectRatio = json.optString("detailCoverAspectRatio", ""),
        detailProgressBarHeightDp = json.optInt("detailProgressBarHeightDp", 0),
        seriesCoverStackStyle = SeriesCoverStackStyle.fromStorage(json.optString("seriesCoverStackStyle")),
        seriesCoverCornerDp = json.optDouble("seriesCoverCornerDp", -1.0).toFloat(),
        seriesCoverAspectRatio = json.optString("seriesCoverAspectRatio", ""),
        seriesTitleSizeSp = json.optInt("seriesTitleSizeSp", 0),
        seriesTitleLines = json.optInt("seriesTitleLines", 0),
        seriesQuickEditSizeDp = json.optInt("seriesQuickEditSizeDp", 26),
        seriesQuickEditOpacity = json.optDouble("seriesQuickEditOpacity", 0.88).toFloat(),
    ).normalized()

}
