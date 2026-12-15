package com.animeow.app.ui.visual

import androidx.compose.runtime.*
import com.animeow.app.data.preferences.*
import com.animeow.app.ui.theme.*

internal val EDITABLE_DENSITY_PAGES = setOf(
    "tracker", "series", "game", "audio", "anime", "calendar",
    "statistics", "characters", "community", "discovery", "profile", "novelia",
)

internal fun Map<String, FieldStyle>.styleFor(elementKey: String, subject: String) =
    this["$subject.$elementKey"] ?: this["all.$elementKey"] ?: FieldStyle()

internal fun Map<String, FieldStyle>.styleFor(field: CardInfoField, subject: String) =
    styleFor(field.storageKey, subject)

internal class Positions(private val scope: String, raw: String) {
    private val values = CardOffsets.decode(raw)
    fun get(elementKey: String) = values["$scope.$elementKey"]
        ?: values["${scope.substringAfter(':')}.$elementKey"]
        ?: values["all.$elementKey"] ?: (0 to 0)
    fun get(field: CardInfoField) = get(field.storageKey)
}

internal data class VisualDraft(val appearance: AppearanceSettings, val tracker: TrackerSettings) {
    fun styleByKey(key: String, subject: String): FieldStyle =
        CardStyles.decode(tracker.visualStyles).styleFor(key, subject)

    fun style(field: CardInfoField, subject: String): FieldStyle =
        styleByKey(field.storageKey, subject)

    fun styledByKey(key: String, subject: String, style: FieldStyle?): VisualDraft {
        require(subject in CardStyles.subjects)
        val styles = CardStyles.decode(tracker.visualStyles).toMutableMap()
        val fullKey = "$subject.$key"
        if (style == null) styles.remove(fullKey) else styles[fullKey] = style
        return copy(tracker = tracker.copy(visualStyles = CardStyles.encode(styles)))
    }

    fun styled(field: CardInfoField, subject: String, style: FieldStyle?): VisualDraft =
        styledByKey(field.storageKey, subject, style)

    fun titleTypography(
        scope: String,
        size: Int? = null,
        lines: Int? = null,
        weight: Int? = null,
    ): VisualDraft {
        if (scope == "all") return copy(tracker = tracker.copy(
            cardTitleSizeSp = size ?: tracker.cardTitleSizeSp,
            cardTitleLines = lines ?: tracker.cardTitleLines,
            cardTitleWeight = weight ?: tracker.cardTitleWeight,
        ))
        val style = styleByKey("title", scope)
        return styledByKey("title", scope, style.copy(
            titleSizeSp = size ?: style.titleSizeSp,
            titleLines = lines ?: style.titleLines,
            titleWeight = weight ?: style.titleWeight,
        ))
    }

    fun resized(key: String, subject: String, widthDp: Int, heightDp: Int): VisualDraft {
        val current = styleByKey(key, subject)
        val w = if (widthDp <= 0) 0 else widthDp.coerceIn(24, 360)
        val h = if (heightDp <= 0) 0 else heightDp.coerceIn(16, 240)
        return styledByKey(key, subject, current.copy(widthDp = w, heightDp = h))
    }

    fun moveByKey(key: String, x: Int, y: Int, scope: String, all: Boolean): VisualDraft {
        val offsets = CardOffsets.decode(tracker.visualOffsets).toMutableMap()
        val targetScope = if (all) "all" else scope
        if (all) {
            val layouts = HomeLayout.entries.map { "${it.storageKey}.$key" }
            offsets.keys.removeAll(layouts + "all.$key")
        }
        val fullKey = "$targetScope.$key"
        val inherited = "all.$key" in offsets ||
            (':' in scope && "${scope.substringAfter(':')}.$key" in offsets)
        if (x == 0 && y == 0 && !inherited) offsets.remove(fullKey)
        else offsets[fullKey] = x.coerceIn(-96, 96) to y.coerceIn(-96, 96)
        return copy(tracker = tracker.copy(visualOffsets = CardOffsets.encode(offsets)))
    }

    fun resetPosition(key: String, scope: String): VisualDraft {
        val offsets = CardOffsets.decode(tracker.visualOffsets) - "$scope.$key"
        return copy(tracker = tracker.copy(visualOffsets = CardOffsets.encode(offsets)))
    }

    fun move(field: CardInfoField, x: Int, y: Int, all: Boolean): VisualDraft =
        moveByKey(field.storageKey, x, y, appearance.homeLayout.storageKey, all)

    // Merge only the properties owned by this editor. Keep browsing, automation and account settings live.
    fun onto(base: VisualDraft): VisualDraft {
        val a = appearance
        val t = tracker
        return VisualDraft(base.appearance.copy(
            homeLayout = a.homeLayout,
            gridColumns = a.gridColumns,
            pageDensities = (base.appearance.pageDensities - EDITABLE_DENSITY_PAGES) +
                a.pageDensities.filterKeys { it in EDITABLE_DENSITY_PAGES },
            coverTitlePosition = a.coverTitlePosition,
            coverAspectRatio = a.coverAspectRatio,
            coverBadgeStyle = a.coverBadgeStyle,
            cardInfoOrder = a.cardInfoOrder,
            showTitle = a.showTitle,
            showStatus = a.showStatus,
            showRating = a.showRating,
            showProgress = a.showProgress,
            fontScale = a.fontScale,
            cornerScale = a.cornerScale,
            sectionSpacing = a.sectionSpacing,
            topBarSpacing = a.topBarSpacing,
            showSeriesEditButton = a.showSeriesEditButton,
            showPinBadges = a.showPinBadges,
            ratingIconStyle = a.ratingIconStyle,
            ratingBadgeColorStyle = a.ratingBadgeColorStyle,
            ratingBadgeCustomColor = a.ratingBadgeCustomColor,
            statusChipFilled = a.statusChipFilled,
            gameLayout = a.gameLayout,
            gameGridColumns = a.gameGridColumns,
            detailLayout = a.detailLayout,
            detailCardStyle = a.detailCardStyle,
            detailProgressMode = a.detailProgressMode,
            detailModuleOrder = a.detailModuleOrder,
            hiddenDetailModules = a.hiddenDetailModules,
            showAgentEntryInDetail = a.showAgentEntryInDetail,
            calendarLayoutPreset = a.calendarLayoutPreset,
            legacyCalendarLayoutPreset = a.legacyCalendarLayoutPreset,
            statisticsLayoutStyle = a.statisticsLayoutStyle,
            statisticsPreset = a.statisticsPreset,
            statisticsDensity = a.statisticsDensity,
            statisticsStatusChart = a.statisticsStatusChart,
            statisticsTagChart = a.statisticsTagChart,
            statisticsModuleOrder = a.statisticsModuleOrder,
            hiddenStatisticsModules = a.hiddenStatisticsModules,
            characterLayout = a.characterLayout,
            characterImageAlignment = a.characterImageAlignment,
            characterShowMetadata = a.characterShowMetadata,
            characterShowRating = a.characterShowRating,
            communityStyle = a.communityStyle,
            communityGroupView = a.communityGroupView,
            communityDensity = a.communityDensity,
            communityShowDescription = a.communityShowDescription,
            communityShowDownloads = a.communityShowDownloads,
            profileSearchStyle = a.profileSearchStyle,
            showVersionInProfile = a.showVersionInProfile,
            showCommunityActivityInProfile = a.showCommunityActivityInProfile,
            showAgentEntryInProfile = a.showAgentEntryInProfile,
            navigationBarStyle = a.navigationBarStyle,
            legacyNavigationBarStyle = a.legacyNavigationBarStyle,
            navigationLabelMode = a.navigationLabelMode,
            floatingBarHorizontalMargin = a.floatingBarHorizontalMargin,
            floatingBarBottomMargin = a.floatingBarBottomMargin,
            floatingBarCornerRadius = a.floatingBarCornerRadius,
            floatingBarShadowElevation = a.floatingBarShadowElevation,
            floatingBarHeight = a.floatingBarHeight,
            floatingBarOpacity = a.floatingBarOpacity,
            floatingBarBlur = a.floatingBarBlur,
            showDiscovery = a.showDiscovery,
            showCalendar = a.showCalendar,
            showCommunity = a.showCommunity,
            showStatistics = a.showStatistics,
            showAssistant = a.showAssistant,
            navigationOrder = a.navigationOrder,
            startDestination = a.startDestination,
        ), base.tracker.copy(
            statusBadgeBackground = t.statusBadgeBackground,
            statusBadgeCustomColor = t.statusBadgeCustomColor,
            infoOpacity = t.infoOpacity,
            infoDarkBackgroundOpacity = t.infoDarkBackgroundOpacity,
            infoLightBackgroundOpacity = t.infoLightBackgroundOpacity,
            coverFitMode = t.coverFitMode,
            cardGapDp = t.cardGapDp,
            cardTitleSizeSp = t.cardTitleSizeSp,
            cardTitleLines = t.cardTitleLines,
            cardTitleWeight = t.cardTitleWeight,
            bentoCollectionLayout = t.bentoCollectionLayout,
            layoutCardStyles = t.layoutCardStyles,
            visualStyles = t.visualStyles,
            visualOffsets = t.visualOffsets,
            progressPlacement = t.progressPlacement,
            showCoverRating = t.showCoverRating,
            showCoverStatus = t.showCoverStatus,
            showCoverProgress = t.showCoverProgress,
            showSubjectType = t.showSubjectType,
            showCoverSubjectType = t.showCoverSubjectType,
            showSeriesCount = t.showSeriesCount,
            showCoverSeriesCount = t.showCoverSeriesCount,
            showUpdateWeekday = t.showUpdateWeekday,
            showCoverUpdateWeekday = t.showCoverUpdateWeekday,
            showBangumiCardRating = t.showBangumiCardRating,
            coverCornerDp = t.coverCornerDp,
            coverImageOpacity = t.coverImageOpacity,
            coverSaturation = t.coverSaturation,
            infoScale = t.infoScale,
            infoCornerDp = t.infoCornerDp,
            infoTextOpacity = t.infoTextOpacity,
            cardSurfaceOpacity = t.cardSurfaceOpacity,
            statusFillOpacity = t.statusFillOpacity,
            ratingFillOpacity = t.ratingFillOpacity,
            coverProgressAlpha = t.coverProgressAlpha,
            homeModuleOrder = t.homeModuleOrder,
            showContinueWatching = t.showContinueWatching,
            showRecentAdded = t.showRecentAdded,
            showRecentPlayback = t.showRecentPlayback,
            showIncompleteMetadata = t.showIncompleteMetadata,
            showHomeCalendar = t.showHomeCalendar,
            showWeeklyRecap = t.showWeeklyRecap,
            showStandaloneBookshelf = t.showStandaloneBookshelf,
            groupSeriesOnHome = t.groupSeriesOnHome,
            detailTitleSizeSp = t.detailTitleSizeSp,
            detailTitleLines = t.detailTitleLines,
            detailTitleWeight = t.detailTitleWeight,
            detailCoverCornerDp = t.detailCoverCornerDp,
            detailCoverAspectRatio = t.detailCoverAspectRatio,
            detailProgressBarHeightDp = t.detailProgressBarHeightDp,
            seriesCoverStackStyle = t.seriesCoverStackStyle,
            seriesCoverCornerDp = t.seriesCoverCornerDp,
            seriesCoverAspectRatio = t.seriesCoverAspectRatio,
            seriesTitleSizeSp = t.seriesTitleSizeSp,
            seriesTitleLines = t.seriesTitleLines,
            seriesQuickEditSizeDp = t.seriesQuickEditSizeDp,
            seriesQuickEditOpacity = t.seriesQuickEditOpacity,
        ))
    }
}

internal class History(val start: VisualDraft, private val checkpoint: (VisualDraft) -> Unit = {}) {
    var current by mutableStateOf(start)
        private set
    private val past = mutableStateListOf<VisualDraft>()
    private val future = mutableStateListOf<VisualDraft>()
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    // Slider updates are live previews. Keep the original draft until the gesture ends,
    // even if recomposition changes the callback or the editor removes this control.
    private var sliderOwner: Any? = null
    private var sliderOrigin: VisualDraft? = null
    private var updatingSlider = false

    fun isUpdatingSlider(owner: Any) = sliderOwner === owner

    fun updateSlider(owner: Any, update: () -> Unit) {
        if (sliderOwner !== owner) {
            finishSlider()
            sliderOwner = owner
            sliderOrigin = current
        }
        updatingSlider = true
        try {
            update()
        } finally {
            updatingSlider = false
        }
    }

    fun finishSlider(owner: Any? = sliderOwner) {
        if (sliderOwner !== owner) return
        val origin = sliderOrigin ?: return
        forgetSlider()
        record(origin)
    }

    fun forgetSlider() {
        sliderOwner = null
        sliderOrigin = null
    }

    fun change(next: VisualDraft, previous: VisualDraft = current) {
        if (!updatingSlider) finishSlider()
        current = next
        if (!updatingSlider) record(previous)
    }

    private fun record(previous: VisualDraft) {
        if (previous == current) return
        past.add(previous)
        if (past.size > 50) past.removeAt(0)
        future.clear()
        checkpoint(current)
    }
    fun preview(next: VisualDraft) { current = next }
    fun undo() {
        finishSlider()
        if (!canUndo) return
        future.add(current)
        current = past.removeAt(past.lastIndex)
        checkpoint(current)
    }
    fun redo() {
        finishSlider()
        if (!canRedo) return
        past.add(current)
        current = future.removeAt(future.lastIndex)
        checkpoint(current)
    }
}
