package com.animeow.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.animeow.app.data.local.normalizeSubjectTypeFilter
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.trackerDataStore by preferencesDataStore(name = "tracker_preferences")

const val TRACKER_START_LAST_STATUS = "__last_status__"
const val TRACKER_START_ALL_STATUS = "__all_status__"

enum class HomeBottomScope(
    val storageKey: String,
    val displayName: String,
) {
    ANIME_ONLY("anime_only", "仅动画"),
    ALL("all", "全部作品");

    companion object {
        fun fromStorage(value: String?): HomeBottomScope =
            entries.firstOrNull { it.storageKey == value } ?: ANIME_ONLY
    }
}

enum class BentoCollectionLayout(
    val storageKey: String,
    val displayName: String,
) {
    GRID("grid", "网格"),
    LIST("list", "列表"),
    COMPACT("compact", "紧凑");

    companion object {
        fun fromStorage(value: String?): BentoCollectionLayout =
            entries.firstOrNull { it.storageKey == value } ?: GRID
    }
}

enum class CoverFitMode(
    val storageKey: String,
    val displayName: String,
) {
    CROP("crop", "裁切铺满"),
    FIT("fit", "完整显示"),
    STRETCH("stretch", "拉伸填满");

    companion object {
        fun fromStorage(value: String?): CoverFitMode =
            entries.firstOrNull { it.storageKey == value } ?: CROP
    }
}

enum class StatusBadgeBackground(val storageKey: String, val displayName: String) {
    SURFACE("surface", "跟随主题"),
    STATUS("status", "跟随状态色"),
    CUSTOM("custom", "自选颜色"),
    TINTED("tinted", "柔和状态色");

    companion object {
        fun fromStorage(value: String?): StatusBadgeBackground =
            entries.firstOrNull { it.storageKey == value } ?: SURFACE
    }
}

enum class SeriesCoverStackStyle(val storageKey: String, val label: String) {
    THREE_LAYER("three_layer", "三层堆叠"),
    TWO_LAYER("two_layer", "轻叠两层"),
    SINGLE("single", "单张纯封面");

    companion object {
        fun fromStorage(raw: String?): SeriesCoverStackStyle =
            entries.firstOrNull { it.storageKey == raw } ?: THREE_LAYER
    }
}

data class TrackerSettings(
    val hiddenHomeStatusIds: Set<Long> = emptySet(),
    val hiddenActionStatusIds: Set<Long> = emptySet(),
    val progressPlacement: CardProgressPlacement = CardProgressPlacement.DEFAULT,
    val defaultStartStatus: String = TRACKER_START_LAST_STATUS,
    val lastSelectedStatus: String = "全部",
    val lastSubjectType: String = "all",
    val lastSortKey: String = "recent",
    val sortAscending: Boolean = false,
    val groupSeriesOnHome: Boolean = true,
    val showStandaloneBookshelf: Boolean = true,
    val homeBottomScope: HomeBottomScope = HomeBottomScope.ANIME_ONLY,
    val bentoCollectionLayout: BentoCollectionLayout = BentoCollectionLayout.GRID,
    val layoutCardStyles: String = "",
    val showContinueWatching: Boolean = true,
    val showRecentAdded: Boolean = false,
    val homeModuleOrder: List<HomeModule> = HomeModule.entries.toList(),
    val showIncompleteMetadata: Boolean = false,
    val showHomeCalendar: Boolean = false,
    val showWeeklyRecap: Boolean = false,
    val showRecentPlayback: Boolean = true,
    val showSubjectType: Boolean = false,
    val showSeriesCount: Boolean = true,
    val showUpdateWeekday: Boolean = false,
    val showCoverStatus: Boolean = true,
    val statusBadgeBackground: StatusBadgeBackground = StatusBadgeBackground.SURFACE,
    val statusBadgeCustomColor: Long = 0xFF466B59,
    val showCoverRating: Boolean = true,
    val showBangumiCardRating: Boolean = false,
    val showCoverProgress: Boolean = true,
    val showCoverSubjectType: Boolean = false,
    val showCoverSeriesCount: Boolean = true,
    val showCoverUpdateWeekday: Boolean = false,
    val showStatusCount: Boolean = true,
    val timelineGroupField: com.animeow.app.ui.theme.TimelineGroupField = com.animeow.app.ui.theme.TimelineGroupField.FOLLOW_SORT,
    val autoSyncNetworkCovers: Boolean = false,
    val infoScale: Float = 1f,
    val infoOpacity: Float = 0.88f,
    val infoTextOpacity: Float = 1f,
    val infoDarkBackgroundOpacity: Float = 0.88f,
    val infoLightBackgroundOpacity: Float = 0.88f,
    val cardSurfaceOpacity: Float = 1f,
    val statusFillOpacity: Float = -1f,
    val ratingFillOpacity: Float = -1f,
    val infoCornerDp: Float = 8f,
    val coverCornerDp: Float = 12f,
    val coverImageOpacity: Float = 1f,
    val coverSaturation: Float = 1f,
    val coverFitMode: CoverFitMode = CoverFitMode.CROP,
    val cardGapDp: Int = -1,
    val cardTitleSizeSp: Int = 0,
    val cardTitleLines: Int = 0,
    val cardTitleWeight: Int = 0,
    val visualStyles: String = "",
    val visualOffsets: String = "",
    val coverProgressAlpha: Float = 0.55f,
    val detailTitleSizeSp: Int = 0,
    val detailTitleLines: Int = 0,
    val detailTitleWeight: Int = 0,
    val detailCoverCornerDp: Float = -1f,
    val detailCoverAspectRatio: String = "",
    val detailProgressBarHeightDp: Int = 0,
    val seriesCoverStackStyle: SeriesCoverStackStyle = SeriesCoverStackStyle.THREE_LAYER,
    val seriesCoverCornerDp: Float = -1f,
    val seriesCoverAspectRatio: String = "",
    val seriesTitleSizeSp: Int = 0,
    val seriesTitleLines: Int = 0,
    val seriesQuickEditSizeDp: Int = 26,
    val seriesQuickEditOpacity: Float = 0.88f,
) {
    fun normalized(): TrackerSettings = copy(
        hiddenHomeStatusIds = hiddenHomeStatusIds.filterTo(sortedSetOf()) { it > 0 },
        hiddenActionStatusIds = hiddenActionStatusIds.filterTo(sortedSetOf()) { it > 0 },
        homeModuleOrder = HomeModule.normalize(homeModuleOrder),
        defaultStartStatus = defaultStartStatus.trim().ifEmpty { TRACKER_START_LAST_STATUS },
        lastSelectedStatus = lastSelectedStatus.trim().ifEmpty { "全部" },
        lastSubjectType = normalizeSubjectTypeFilter(lastSubjectType),
        lastSortKey = lastSortKey.trim().ifEmpty { "recent" },
        infoScale = infoScale.coerceIn(0.75f, 1.35f),
        infoOpacity = infoOpacity.coerceIn(0.35f, 1f),
        cardGapDp = cardGapDp.coerceIn(-1, 24),
        cardTitleSizeSp = if (cardTitleSizeSp == 0) 0 else cardTitleSizeSp.coerceIn(10, 32),
        cardTitleLines = cardTitleLines.coerceIn(0, 5),
        cardTitleWeight = if (cardTitleWeight == 0) 0 else cardTitleWeight.coerceIn(100, 900),
        visualStyles = CardStyles.normalize(visualStyles),
        visualOffsets = CardOffsets.normalize(visualOffsets),
        coverProgressAlpha = coverProgressAlpha.coerceIn(0.15f, 0.95f),
        infoTextOpacity = infoTextOpacity.coerceIn(0.35f, 1f),
        infoDarkBackgroundOpacity = infoDarkBackgroundOpacity.coerceIn(0f, 1f),
        infoLightBackgroundOpacity = infoLightBackgroundOpacity.coerceIn(0f, 1f),
        cardSurfaceOpacity = cardSurfaceOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f,
        statusFillOpacity = statusFillOpacity.takeIf { it.isFinite() && it >= 0f }?.coerceIn(0f, 1f) ?: -1f,
        ratingFillOpacity = ratingFillOpacity.takeIf { it.isFinite() && it >= 0f }?.coerceIn(0f, 1f) ?: -1f,
        infoCornerDp = infoCornerDp.coerceIn(0f, 24f),
        coverCornerDp = coverCornerDp.coerceIn(0f, 32f),
        coverImageOpacity = coverImageOpacity.coerceIn(0.35f, 1f),
        coverSaturation = coverSaturation.coerceIn(0f, 1.5f),
        statusBadgeCustomColor = (statusBadgeCustomColor and 0x00FFFFFFL) or 0xFF000000L,
        detailTitleSizeSp = if (detailTitleSizeSp == 0) 0 else detailTitleSizeSp.coerceIn(14, 36),
        detailTitleLines = detailTitleLines.coerceIn(0, 4),
        detailTitleWeight = if (detailTitleWeight == 0) 0 else detailTitleWeight.coerceIn(100, 900),
        detailCoverCornerDp = if (detailCoverCornerDp < 0f) -1f else detailCoverCornerDp.coerceIn(0f, 32f),
        detailCoverAspectRatio = detailCoverAspectRatio.trim().take(24),
        detailProgressBarHeightDp = if (detailProgressBarHeightDp == 0) 0 else detailProgressBarHeightDp.coerceIn(3, 16),
        seriesCoverCornerDp = if (seriesCoverCornerDp < 0f) -1f else seriesCoverCornerDp.coerceIn(0f, 28f),
        seriesCoverAspectRatio = seriesCoverAspectRatio.trim().take(24),
        seriesTitleSizeSp = if (seriesTitleSizeSp == 0) 0 else seriesTitleSizeSp.coerceIn(10, 24),
        seriesTitleLines = seriesTitleLines.coerceIn(0, 3),
        seriesQuickEditSizeDp = seriesQuickEditSizeDp.coerceIn(18, 38),
        seriesQuickEditOpacity = seriesQuickEditOpacity.coerceIn(0.2f, 1.0f),
    )
}

class TrackerPreferences private constructor(private val dataStore: DataStore<Preferences>) {
    internal companion object {
        fun fromStore(store: DataStore<Preferences>) = TrackerPreferences(store)
    }

    constructor(context: Context) : this(context.applicationContext.trackerDataStore)

    val settings: Flow<TrackerSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map(::read)

    private fun read(values: Preferences): TrackerSettings {
            val legacyInfoOpacity = values[Keys.INFO_OPACITY] ?: 0.88f
            return TrackerSettings(
                hiddenHomeStatusIds = parseStatusIds(values[Keys.HIDDEN_HOME_STATUSES]),
                hiddenActionStatusIds = parseStatusIds(values[Keys.HIDDEN_ACTION_STATUSES]),
                progressPlacement = CardProgressPlacement.fromStorage(values[Keys.PROGRESS_PLACEMENT]),
                defaultStartStatus = values[Keys.DEFAULT_START_STATUS] ?: TRACKER_START_LAST_STATUS,
                lastSelectedStatus = values[Keys.LAST_SELECTED_STATUS] ?: "全部",
                lastSubjectType = values[Keys.LAST_SUBJECT_TYPE] ?: "all",
                lastSortKey = values[Keys.LAST_SORT_KEY] ?: "recent",
                sortAscending = values[Keys.SORT_ASCENDING] ?: false,
                groupSeriesOnHome = values[Keys.GROUP_SERIES_ON_HOME] ?: true,
                showStandaloneBookshelf = values[Keys.SHOW_STANDALONE_BOOKSHELF] ?: true,
                homeBottomScope = HomeBottomScope.fromStorage(values[Keys.HOME_BOTTOM_SCOPE]),
                bentoCollectionLayout = BentoCollectionLayout.fromStorage(values[Keys.BENTO_COLLECTION_LAYOUT]),
                layoutCardStyles = values[Keys.LAYOUT_CARD_STYLES].orEmpty(),
                showContinueWatching = values[Keys.SHOW_CONTINUE_WATCHING] ?: true,
                showRecentAdded = values[Keys.SHOW_RECENT_ADDED] ?: false,
                homeModuleOrder = HomeModule.parse(values[Keys.HOME_MODULE_ORDER]),
                showIncompleteMetadata = values[Keys.SHOW_INCOMPLETE] ?: false,
                showHomeCalendar = values[Keys.SHOW_HOME_CALENDAR] ?: false,
                showWeeklyRecap = values[Keys.SHOW_WEEKLY_RECAP] ?: false,
                showRecentPlayback = values[Keys.SHOW_RECENT_PLAYBACK] ?: true,
                showSubjectType = values[Keys.SHOW_SUBJECT_TYPE] ?: false,
                showSeriesCount = values[Keys.SHOW_SERIES_COUNT] ?: true,
                showUpdateWeekday = values[Keys.SHOW_UPDATE_WEEKDAY] ?: false,
                showCoverStatus = values[Keys.SHOW_COVER_STATUS] ?: true,
                statusBadgeBackground = StatusBadgeBackground.fromStorage(values[Keys.STATUS_BADGE_BACKGROUND]),
                statusBadgeCustomColor = values[Keys.STATUS_BADGE_CUSTOM_COLOR] ?: 0xFF466B59,
                showCoverRating = values[Keys.SHOW_COVER_RATING] ?: true,
                showBangumiCardRating = values[Keys.SHOW_BANGUMI_CARD_RATING] ?: false,
                showCoverProgress = values[Keys.SHOW_COVER_PROGRESS] ?: true,
                showCoverSubjectType = values[Keys.SHOW_COVER_SUBJECT_TYPE] ?: false,
                showCoverSeriesCount = values[Keys.SHOW_COVER_SERIES_COUNT] ?: true,
                showCoverUpdateWeekday = values[Keys.SHOW_COVER_UPDATE_WEEKDAY] ?: false,
                showStatusCount = values[Keys.SHOW_STATUS_COUNT] ?: true,
                timelineGroupField = com.animeow.app.ui.theme.TimelineGroupField.fromStorage(values[Keys.TIMELINE_GROUP_FIELD]),
                autoSyncNetworkCovers = values[Keys.AUTO_SYNC_NETWORK_COVERS] ?: false,
                infoScale = values[Keys.INFO_SCALE] ?: 1f,
                infoOpacity = legacyInfoOpacity,
                infoTextOpacity = values[Keys.INFO_TEXT_OPACITY] ?: 1f,
                infoDarkBackgroundOpacity = values[Keys.INFO_DARK_BACKGROUND_OPACITY] ?: legacyInfoOpacity,
                infoLightBackgroundOpacity = values[Keys.INFO_LIGHT_BACKGROUND_OPACITY] ?: legacyInfoOpacity,
                cardSurfaceOpacity = values[Keys.CARD_SURFACE_OPACITY] ?: 1f,
                statusFillOpacity = values[Keys.STATUS_FILL_OPACITY] ?: -1f,
                ratingFillOpacity = values[Keys.RATING_FILL_OPACITY] ?: -1f,
                infoCornerDp = values[Keys.INFO_CORNER_DP] ?: 8f,
                coverCornerDp = values[Keys.COVER_CORNER_DP] ?: 12f,
                coverImageOpacity = values[Keys.COVER_IMAGE_OPACITY] ?: 1f,
                coverSaturation = values[Keys.COVER_SATURATION] ?: 1f,
                coverFitMode = CoverFitMode.fromStorage(values[Keys.COVER_FIT_MODE]),
                cardGapDp = values[Keys.CARD_GAP_DP] ?: -1,
                cardTitleSizeSp = values[Keys.CARD_TITLE_SIZE_SP] ?: 0,
                cardTitleLines = values[Keys.CARD_TITLE_LINES] ?: 0,
                cardTitleWeight = values[Keys.CARD_TITLE_WEIGHT] ?: 0,
                visualStyles = values[Keys.VISUAL_STYLES].orEmpty(),
                visualOffsets = values[Keys.VISUAL_OFFSETS].orEmpty(),
                coverProgressAlpha = values[Keys.COVER_PROGRESS_ALPHA] ?: 0.55f,
                detailTitleSizeSp = values[Keys.DETAIL_TITLE_SIZE_SP] ?: 0,
                detailTitleLines = values[Keys.DETAIL_TITLE_LINES] ?: 0,
                detailTitleWeight = values[Keys.DETAIL_TITLE_WEIGHT] ?: 0,
                detailCoverCornerDp = values[Keys.DETAIL_COVER_CORNER_DP] ?: -1f,
                detailCoverAspectRatio = values[Keys.DETAIL_COVER_ASPECT_RATIO].orEmpty(),
                detailProgressBarHeightDp = values[Keys.DETAIL_PROGRESS_BAR_HEIGHT_DP] ?: 0,
                seriesCoverStackStyle = SeriesCoverStackStyle.fromStorage(values[Keys.SERIES_COVER_STACK_STYLE]),
                seriesCoverCornerDp = values[Keys.SERIES_COVER_CORNER_DP] ?: -1f,
                seriesCoverAspectRatio = values[Keys.SERIES_COVER_ASPECT_RATIO].orEmpty(),
                seriesTitleSizeSp = values[Keys.SERIES_TITLE_SIZE_SP] ?: 0,
                seriesTitleLines = values[Keys.SERIES_TITLE_LINES] ?: 0,
                seriesQuickEditSizeDp = values[Keys.SERIES_QUICK_EDIT_SIZE_DP] ?: 26,
                seriesQuickEditOpacity = values[Keys.SERIES_QUICK_EDIT_OPACITY] ?: 0.88f,
            ).normalized()
        }

    suspend fun snapshot(): TrackerSettings = settings.first()

    suspend fun save(value: TrackerSettings) = update { value }

    /** Apply only the requested change to the latest store, including other screens' edits. */
    suspend fun update(transform: (TrackerSettings) -> TrackerSettings) {
        dataStore.edit { values -> write(values, transform(read(values)).normalized()) }
    }

    private fun write(values: MutablePreferences, normalized: TrackerSettings) {
            values[Keys.HIDDEN_HOME_STATUSES] = normalized.hiddenHomeStatusIds.joinToString(",")
            values[Keys.HIDDEN_ACTION_STATUSES] = normalized.hiddenActionStatusIds.joinToString(",")
            values[Keys.PROGRESS_PLACEMENT] = normalized.progressPlacement.name
            values[Keys.DEFAULT_START_STATUS] = normalized.defaultStartStatus
            values[Keys.LAST_SELECTED_STATUS] = normalized.lastSelectedStatus
            values[Keys.LAST_SUBJECT_TYPE] = normalized.lastSubjectType
            values[Keys.LAST_SORT_KEY] = normalized.lastSortKey
            values[Keys.SORT_ASCENDING] = normalized.sortAscending
            values[Keys.GROUP_SERIES_ON_HOME] = normalized.groupSeriesOnHome
            values[Keys.SHOW_STANDALONE_BOOKSHELF] = normalized.showStandaloneBookshelf
            values[Keys.HOME_BOTTOM_SCOPE] = normalized.homeBottomScope.storageKey
            values[Keys.BENTO_COLLECTION_LAYOUT] = normalized.bentoCollectionLayout.storageKey
            values[Keys.LAYOUT_CARD_STYLES] = normalized.layoutCardStyles
            values[Keys.SHOW_CONTINUE_WATCHING] = normalized.showContinueWatching
            values[Keys.SHOW_RECENT_ADDED] = normalized.showRecentAdded
            values[Keys.HOME_MODULE_ORDER] = normalized.homeModuleOrder.joinToString(",") { it.storageKey }
            values[Keys.SHOW_INCOMPLETE] = normalized.showIncompleteMetadata
            values[Keys.SHOW_HOME_CALENDAR] = normalized.showHomeCalendar
            values[Keys.SHOW_WEEKLY_RECAP] = normalized.showWeeklyRecap
            values[Keys.SHOW_RECENT_PLAYBACK] = normalized.showRecentPlayback
            values[Keys.SHOW_SUBJECT_TYPE] = normalized.showSubjectType
            values[Keys.SHOW_SERIES_COUNT] = normalized.showSeriesCount
            values[Keys.SHOW_UPDATE_WEEKDAY] = normalized.showUpdateWeekday
            values[Keys.SHOW_COVER_STATUS] = normalized.showCoverStatus
            values[Keys.STATUS_BADGE_BACKGROUND] = normalized.statusBadgeBackground.storageKey
            values[Keys.STATUS_BADGE_CUSTOM_COLOR] = normalized.statusBadgeCustomColor
            values[Keys.SHOW_COVER_RATING] = normalized.showCoverRating
            values[Keys.SHOW_BANGUMI_CARD_RATING] = normalized.showBangumiCardRating
            values[Keys.SHOW_COVER_PROGRESS] = normalized.showCoverProgress
            values[Keys.SHOW_COVER_SUBJECT_TYPE] = normalized.showCoverSubjectType
            values[Keys.SHOW_COVER_SERIES_COUNT] = normalized.showCoverSeriesCount
            values[Keys.SHOW_COVER_UPDATE_WEEKDAY] = normalized.showCoverUpdateWeekday
            values[Keys.SHOW_STATUS_COUNT] = normalized.showStatusCount
            values[Keys.TIMELINE_GROUP_FIELD] = normalized.timelineGroupField.storageKey
            values[Keys.AUTO_SYNC_NETWORK_COVERS] = normalized.autoSyncNetworkCovers
            values[Keys.INFO_SCALE] = normalized.infoScale
            values[Keys.INFO_OPACITY] = normalized.infoOpacity
            values[Keys.INFO_TEXT_OPACITY] = normalized.infoTextOpacity
            values[Keys.INFO_DARK_BACKGROUND_OPACITY] = normalized.infoDarkBackgroundOpacity
            values[Keys.INFO_LIGHT_BACKGROUND_OPACITY] = normalized.infoLightBackgroundOpacity
            values[Keys.CARD_SURFACE_OPACITY] = normalized.cardSurfaceOpacity
            values[Keys.STATUS_FILL_OPACITY] = normalized.statusFillOpacity
            values[Keys.RATING_FILL_OPACITY] = normalized.ratingFillOpacity
            values[Keys.INFO_CORNER_DP] = normalized.infoCornerDp
            values[Keys.COVER_CORNER_DP] = normalized.coverCornerDp
            values[Keys.COVER_IMAGE_OPACITY] = normalized.coverImageOpacity
            values[Keys.COVER_SATURATION] = normalized.coverSaturation
            values[Keys.COVER_FIT_MODE] = normalized.coverFitMode.storageKey
            values[Keys.CARD_GAP_DP] = normalized.cardGapDp
            values[Keys.CARD_TITLE_SIZE_SP] = normalized.cardTitleSizeSp
            values[Keys.CARD_TITLE_LINES] = normalized.cardTitleLines
            values[Keys.CARD_TITLE_WEIGHT] = normalized.cardTitleWeight
            values[Keys.VISUAL_STYLES] = normalized.visualStyles
            values[Keys.VISUAL_OFFSETS] = normalized.visualOffsets
            values[Keys.COVER_PROGRESS_ALPHA] = normalized.coverProgressAlpha
            values[Keys.DETAIL_TITLE_SIZE_SP] = normalized.detailTitleSizeSp
            values[Keys.DETAIL_TITLE_LINES] = normalized.detailTitleLines
            values[Keys.DETAIL_TITLE_WEIGHT] = normalized.detailTitleWeight
            values[Keys.DETAIL_COVER_CORNER_DP] = normalized.detailCoverCornerDp
            values[Keys.DETAIL_COVER_ASPECT_RATIO] = normalized.detailCoverAspectRatio
            values[Keys.DETAIL_PROGRESS_BAR_HEIGHT_DP] = normalized.detailProgressBarHeightDp
            values[Keys.SERIES_COVER_STACK_STYLE] = normalized.seriesCoverStackStyle.storageKey
            values[Keys.SERIES_COVER_CORNER_DP] = normalized.seriesCoverCornerDp
            values[Keys.SERIES_COVER_ASPECT_RATIO] = normalized.seriesCoverAspectRatio
            values[Keys.SERIES_TITLE_SIZE_SP] = normalized.seriesTitleSizeSp
            values[Keys.SERIES_TITLE_LINES] = normalized.seriesTitleLines
            values[Keys.SERIES_QUICK_EDIT_SIZE_DP] = normalized.seriesQuickEditSizeDp
            values[Keys.SERIES_QUICK_EDIT_OPACITY] = normalized.seriesQuickEditOpacity
    }

    suspend fun setDefaultStartStatus(value: String) {
        dataStore.edit { it[Keys.DEFAULT_START_STATUS] = value.trim().ifEmpty { TRACKER_START_LAST_STATUS } }
    }

    suspend fun setLastSelectedStatus(value: String) {
        dataStore.edit { it[Keys.LAST_SELECTED_STATUS] = value.trim().ifEmpty { "全部" } }
    }

    suspend fun setLastSubjectType(value: String) {
        dataStore.edit { it[Keys.LAST_SUBJECT_TYPE] = normalizeSubjectTypeFilter(value) }
    }

    suspend fun setLastSort(key: String, ascending: Boolean) {
        dataStore.edit { values ->
            values[Keys.LAST_SORT_KEY] = key.trim().ifEmpty { "recent" }
            values[Keys.SORT_ASCENDING] = ascending
        }
    }

    internal object Keys {
        val SHOW_RECENT_PLAYBACK = booleanPreferencesKey("show_recent_playback")
        val HIDDEN_HOME_STATUSES = stringPreferencesKey("hidden_home_status_ids")
        val HIDDEN_ACTION_STATUSES = stringPreferencesKey("hidden_action_status_ids")
        val PROGRESS_PLACEMENT = stringPreferencesKey("card_progress_placement")
        val DEFAULT_START_STATUS = stringPreferencesKey("default_start_status")
        val LAST_SELECTED_STATUS = stringPreferencesKey("last_selected_status")
        val LAST_SUBJECT_TYPE = stringPreferencesKey("last_subject_type")
        val LAST_SORT_KEY = stringPreferencesKey("last_sort_key")
        val SORT_ASCENDING = booleanPreferencesKey("sort_ascending")
        val GROUP_SERIES_ON_HOME = booleanPreferencesKey("group_series_on_home")
        val SHOW_STANDALONE_BOOKSHELF = booleanPreferencesKey("show_standalone_bookshelf")
        val HOME_BOTTOM_SCOPE = stringPreferencesKey("home_bottom_scope")
        val BENTO_COLLECTION_LAYOUT = stringPreferencesKey("bento_collection_layout")
        val LAYOUT_CARD_STYLES = stringPreferencesKey("layout_card_styles")
        val SHOW_CONTINUE_WATCHING = booleanPreferencesKey("show_continue_watching")
        val SHOW_RECENT_ADDED = booleanPreferencesKey("show_recent_added")
        val HOME_MODULE_ORDER = stringPreferencesKey("home_module_order")
        val SHOW_INCOMPLETE = booleanPreferencesKey("show_incomplete_metadata")
        val SHOW_HOME_CALENDAR = booleanPreferencesKey("show_home_calendar")
        val SHOW_WEEKLY_RECAP = booleanPreferencesKey("show_weekly_recap")
        val SHOW_SUBJECT_TYPE = booleanPreferencesKey("show_subject_type")
        val SHOW_SERIES_COUNT = booleanPreferencesKey("show_series_count")
        val SHOW_UPDATE_WEEKDAY = booleanPreferencesKey("show_update_weekday")
        val SHOW_COVER_STATUS = booleanPreferencesKey("show_cover_status")
        val STATUS_BADGE_BACKGROUND = stringPreferencesKey("status_badge_background")
        val STATUS_BADGE_CUSTOM_COLOR = longPreferencesKey("status_badge_custom_color")
        val SHOW_COVER_RATING = booleanPreferencesKey("show_cover_rating")
        val SHOW_BANGUMI_CARD_RATING = booleanPreferencesKey("show_bangumi_card_rating")
        val SHOW_COVER_PROGRESS = booleanPreferencesKey("show_cover_progress")
        val SHOW_COVER_SUBJECT_TYPE = booleanPreferencesKey("show_cover_subject_type")
        val SHOW_COVER_SERIES_COUNT = booleanPreferencesKey("show_cover_series_count")
        val SHOW_COVER_UPDATE_WEEKDAY = booleanPreferencesKey("show_cover_update_weekday")
        val SHOW_STATUS_COUNT = booleanPreferencesKey("show_status_count")
        val TIMELINE_GROUP_FIELD = stringPreferencesKey("timeline_group_field")
        val AUTO_SYNC_NETWORK_COVERS = booleanPreferencesKey("auto_sync_network_covers")
        val INFO_SCALE = floatPreferencesKey("info_scale")
        val INFO_OPACITY = floatPreferencesKey("info_opacity")
        val INFO_TEXT_OPACITY = floatPreferencesKey("info_text_opacity")
        val INFO_DARK_BACKGROUND_OPACITY = floatPreferencesKey("info_dark_background_opacity")
        val INFO_LIGHT_BACKGROUND_OPACITY = floatPreferencesKey("info_light_background_opacity")
        val CARD_SURFACE_OPACITY = floatPreferencesKey("card_surface_opacity")
        val STATUS_FILL_OPACITY = floatPreferencesKey("status_fill_opacity")
        val RATING_FILL_OPACITY = floatPreferencesKey("rating_fill_opacity")
        val INFO_CORNER_DP = floatPreferencesKey("info_corner_dp")
        val COVER_CORNER_DP = floatPreferencesKey("cover_corner_dp")
        val COVER_IMAGE_OPACITY = floatPreferencesKey("cover_image_opacity")
        val COVER_SATURATION = floatPreferencesKey("cover_saturation")
        val COVER_FIT_MODE = stringPreferencesKey("cover_fit_mode")
        val CARD_GAP_DP = intPreferencesKey("card_gap_dp")
        val CARD_TITLE_SIZE_SP = intPreferencesKey("card_title_size_sp")
        val CARD_TITLE_LINES = intPreferencesKey("card_title_lines")
        val CARD_TITLE_WEIGHT = intPreferencesKey("card_title_weight")
        val VISUAL_STYLES = stringPreferencesKey("visual_card_styles")
        val VISUAL_OFFSETS = stringPreferencesKey("visual_card_offsets")
        val COVER_PROGRESS_ALPHA = floatPreferencesKey("cover_progress_alpha")
        val DETAIL_TITLE_SIZE_SP = intPreferencesKey("detail_title_size_sp")
        val DETAIL_TITLE_LINES = intPreferencesKey("detail_title_lines")
        val DETAIL_TITLE_WEIGHT = intPreferencesKey("detail_title_weight")
        val DETAIL_COVER_CORNER_DP = floatPreferencesKey("detail_cover_corner_dp")
        val DETAIL_COVER_ASPECT_RATIO = stringPreferencesKey("detail_cover_aspect_ratio")
        val DETAIL_PROGRESS_BAR_HEIGHT_DP = intPreferencesKey("detail_progress_bar_height_dp")
        val SERIES_COVER_STACK_STYLE = stringPreferencesKey("series_cover_stack_style")
        val SERIES_COVER_CORNER_DP = floatPreferencesKey("series_cover_corner_dp")
        val SERIES_COVER_ASPECT_RATIO = stringPreferencesKey("series_cover_aspect_ratio")
        val SERIES_TITLE_SIZE_SP = intPreferencesKey("series_title_size_sp")
        val SERIES_TITLE_LINES = intPreferencesKey("series_title_lines")
        val SERIES_QUICK_EDIT_SIZE_DP = intPreferencesKey("series_quick_edit_size_dp")
        val SERIES_QUICK_EDIT_OPACITY = floatPreferencesKey("series_quick_edit_opacity")
    }
}
