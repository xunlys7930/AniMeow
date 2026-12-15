package com.animeow.app.ui.screens

import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.visual
import com.animeow.app.ui.components.displayStatus
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.animeow.app.data.preferences.CardProgressPlacement
import androidx.compose.foundation.layout.FlowRow

import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.components.AniMeowCoverImage
import com.animeow.app.ui.components.collectionCardColors
import com.animeow.app.ui.components.collectionCardElevation
import com.animeow.app.ui.theme.densityFor
import com.animeow.app.ui.theme.tabularNumbers

import com.animeow.app.ui.navigation.LocalFloatingNavigationInset

import android.icu.text.Transliterator
import android.os.Build
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import android.view.SoundEffectConstants

import androidx.annotation.RequiresApi
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.episodeUnitLabel
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION
import com.animeow.app.ui.components.liveActionYear
import com.animeow.app.data.local.TagEntity
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.RemoteMetadataFields
import com.animeow.app.data.preferences.HomeBottomScope
import com.animeow.app.data.preferences.BentoCollectionLayout
import com.animeow.app.data.preferences.CoverFitMode
import com.animeow.app.data.preferences.TRACKER_START_ALL_STATUS
import com.animeow.app.data.preferences.TRACKER_START_LAST_STATUS
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.components.LocalAnimeSharedTransitionState
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.WatchStatusBadge
import com.animeow.app.ui.components.StatusBadgeControls
import com.animeow.app.data.preferences.StatusBadgeBackground
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.components.animeSharedCover
import com.animeow.app.ui.components.animeSharedTitle
import com.animeow.app.ui.components.seriesSharedCover
import com.animeow.app.ui.components.seriesSharedTitle
import com.animeow.app.ui.tracker.libraryItemClick
import com.animeow.app.ui.components.NewTagDialog
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CardInfoField
import com.animeow.app.ui.theme.APP_FONT_SCALE_MAX
import com.animeow.app.ui.theme.APP_FONT_SCALE_MIN
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.CoverAspectRatio
import com.animeow.app.ui.theme.HomeLayout
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.SwipeAction
import com.animeow.app.ui.theme.CoverBadgeStyle
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.RatingBadgeColorStyle
import com.animeow.app.ui.preferences.ColorPickerDialog
import com.animeow.app.ui.tracker.LibrarySort
import com.animeow.app.ui.tracker.LibraryDisplayItem
import com.animeow.app.ui.tracker.BatchMetadataOptions
import com.animeow.app.ui.tracker.BatchMetadataState
import com.animeow.app.ui.tracker.AdvancedLibraryFilters
import com.animeow.app.ui.tracker.TrackerViewModel
import com.animeow.app.ui.tracker.TrackerHomeSections
import java.nio.charset.Charset
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.max

// 追番首页的作品 / 系列卡片、滑动操作容器、封面与元信息组件。
@Composable
internal fun LibraryListItemCard(
    item: LibraryDisplayItem,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckIn: (AnimeEntity) -> Unit,
    swipeEnabled: Boolean,
    onSwipe: (AnimeEntity, SwipeAction) -> Unit,
    sharedOrigin: String? = null,
    seriesSharedOrigin: String? = null,
) {
    when (item) {
        is LibraryDisplayItem.AnimeItem -> AnimeListCard(
            anime = item.anime,
            settings = settings,
            trackerSettings = trackerSettings,
            selected = selected,
            onClick = onClick,
            onLongClick = onLongClick,
            onCheckIn = { onCheckIn(item.anime) },
            swipeEnabled = swipeEnabled,
            onSwipe = onSwipe,
            sharedOrigin = sharedOrigin,
        )
        is LibraryDisplayItem.SeriesItem -> SeriesListCard(
            item = item,
            settings = settings,
            trackerSettings = trackerSettings,
            selected = selected,
            onClick = onClick,
            onLongClick = onLongClick,
            sharedOrigin = seriesSharedOrigin,
        )
    }
}

@Composable
private fun InlineRating(rating: String, settings: AppearanceSettings, tracker: TrackerSettings, style: androidx.compose.ui.text.TextStyle) {
    if (tracker.ratingFillOpacity > 0f) {
        com.animeow.app.ui.components.CoverRatingBadge(rating, settings, tracker, style, Modifier.visual(Part.RATING, badge = true))
    } else {
        val ink = com.animeow.app.ui.visual.fieldStyle(Part.RATING)?.ink?.takeIf { it >= 0 }?.let { Color(it) }
            ?: MaterialTheme.colorScheme.onSurfaceVariant
        com.animeow.app.ui.icons.RatingText(
            text = rating, modifier = Modifier.visual(Part.RATING, badge = tracker.ratingFillOpacity == 0f),
            ratingIcon = settings.ratingIconStyle, color = ink.copy(alpha = ink.alpha * tracker.infoTextOpacity), style = style,
        )
    }
}

@Composable
internal fun CollectionTitle(
    tracker: TrackerSettings,
    text: String,
    modifier: Modifier,
    style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val title = com.animeow.app.ui.visual.fieldStyle(Part.TITLE)
    val lineLimit = title?.titleLines ?: tracker.cardTitleLines
    val lines = lineLimit.takeIf { it > 0 } ?: maxLines
    val size = title?.titleSizeSp ?: tracker.cardTitleSizeSp
    val weight = title?.titleWeight ?: tracker.cardTitleWeight
    Text(
        text = text, modifier = modifier, color = color,
        style = if (size == 0) style else style.copy(fontSize = size.sp, lineHeight = (size * 1.3f).sp),
        fontWeight = if (weight == 0) fontWeight else FontWeight(weight),
        minLines = minOf(minLines, lines), maxLines = lines,
        overflow = if (lineLimit > 0) TextOverflow.Ellipsis else overflow,
    )
}

private fun Modifier.captionCorners(radius: Float): Modifier {
    val bottom = radius.dp
    return if (bottom > 0.dp) clip(RoundedCornerShape(bottomStart = bottom, bottomEnd = bottom)) else this
}

internal fun effectiveSeriesCornerDp(tracker: TrackerSettings): Float =
    if (tracker.seriesCoverCornerDp >= 0f) tracker.seriesCoverCornerDp else tracker.coverCornerDp

internal fun effectiveSeriesAspectRatio(settings: AppearanceSettings, tracker: TrackerSettings): Float =
    com.animeow.app.ui.theme.CoverAspectRatio.entries
        .firstOrNull { it.storageKey == tracker.seriesCoverAspectRatio }
        ?.ratio ?: settings.coverAspectRatio.ratio

@Composable
internal fun SeriesCollectionTitle(
    tracker: TrackerSettings,
    text: String,
    modifier: Modifier,
    style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val effectiveLines = if (tracker.seriesTitleLines > 0) tracker.seriesTitleLines else tracker.cardTitleLines
    val lines = effectiveLines.takeIf { it > 0 } ?: maxLines
    val size = if (tracker.seriesTitleSizeSp > 0) tracker.seriesTitleSizeSp else tracker.cardTitleSizeSp
    Text(
        text = text, modifier = modifier, color = color,
        style = if (size == 0) style else style.copy(fontSize = size.sp, lineHeight = (size * 1.3f).sp),
        fontWeight = if (tracker.cardTitleWeight == 0) fontWeight else FontWeight(tracker.cardTitleWeight),
        minLines = minOf(minLines, lines), maxLines = lines,
        overflow = if (effectiveLines > 0) TextOverflow.Ellipsis else overflow,
    )
}

internal fun stackedSeriesCoverUrls(
    mainCover: String?,
    members: List<AnimeEntity>,
    maxLayers: Int,
): List<String> = buildList {
    if (maxLayers <= 0) return@buildList
    if (!mainCover.isNullOrBlank()) add(mainCover)
    if (size == maxLayers) return@buildList
    for (member in members) {
        val url = member.coverUrl ?: continue
        if (url.isBlank() || url in this) continue
        add(url)
        if (size == maxLayers) break
    }
}

@Composable
internal fun SeriesStackedCover(
    item: LibraryDisplayItem.SeriesItem,
    trackerSettings: TrackerSettings,
    modifier: Modifier = Modifier,
    showCountPill: Boolean = true,
    pillPadding: Dp = 8.dp,
    sharedOrigin: String? = null,
) {
    val seriesCornerDp = effectiveSeriesCornerDp(trackerSettings)
    val cornerShape = RoundedCornerShape(seriesCornerDp.dp)
    val backgroundContainer = MaterialTheme.colorScheme.primaryContainer

    val mainCover = item.coverUrl

    val maxStackLayers = when (trackerSettings.seriesCoverStackStyle) {
        com.animeow.app.data.preferences.SeriesCoverStackStyle.THREE_LAYER -> 3
        com.animeow.app.data.preferences.SeriesCoverStackStyle.TWO_LAYER -> 2
        com.animeow.app.data.preferences.SeriesCoverStackStyle.SINGLE -> 1
    }
    val covers = remember(item.members, mainCover, maxStackLayers) {
        stackedSeriesCoverUrls(mainCover, item.members, maxStackLayers)
    }

    Box(modifier = modifier.visual(Part.SERIES_COVER)) {
        if (maxStackLayers >= 3 && covers.size >= 3) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = 12f
                        translationY = -6f
                        scaleX = 0.91f
                        scaleY = 0.91f
                        alpha = 0.55f
                    }
                    .clip(cornerShape)
                    .background(backgroundContainer),
            ) {
                TrackerCoverImage(covers[2], item.title, Modifier.fillMaxSize(), trackerSettings)
            }
        }
        if (maxStackLayers >= 2 && covers.size >= 2) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = 6f
                        translationY = -3f
                        scaleX = 0.95f
                        scaleY = 0.95f
                        alpha = 0.78f
                    }
                    .clip(cornerShape)
                    .background(backgroundContainer),
            ) {
                TrackerCoverImage(covers[1], item.title, Modifier.fillMaxSize(), trackerSettings)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .seriesSharedCover(item.series.id, sharedOrigin, cornerShape)
                .clip(cornerShape)
                .background(backgroundContainer),
        ) {
            if (!mainCover.isNullOrBlank()) {
                TrackerCoverImage(mainCover, item.title, Modifier.fillMaxSize(), trackerSettings)
            } else {
                Text(
                    item.title.take(2),
                    modifier = Modifier.align(Alignment.Center),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (showCountPill && trackerSettings.showCoverSeriesCount) {
            val hasQuickEdit = LocalSeriesQuickEdit.current != null
            val safePillPadding = maxOf(
                pillPadding,
                (seriesCornerDp.coerceAtLeast(0f) * 0.42f).coerceAtMost(14f).dp,
            )
            InfoPill(
                text = seriesCountLabel(item, trackerSettings),
                settings = trackerSettings,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        start = safePillPadding,
                        top = safePillPadding,
                        end = if (hasQuickEdit) (maxOf(trackerSettings.seriesQuickEditSizeDp, 32) + 8).dp else safePillPadding,
                    )
                    .visual(Part.SERIES_BADGE, badge = true),
            )
        }
        if (showCountPill && LocalSeriesQuickEdit.current != null) {
            val editInset = maxOf(2f, (seriesCornerDp.coerceAtLeast(0f) * 0.38f) - 6f).dp
            SeriesQuickEditButton(
                item = item,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = editInset, end = editInset),
                trackerSettings = trackerSettings,
            )
        }

    }
}

@Composable
internal fun SeriesListCard(
    item: LibraryDisplayItem.SeriesItem,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    sharedOrigin: String? = null,
) {
    val densityScale = settings.densityFor("tracker").scale
    val itemScale = settings.densityFor("tracker").itemScale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    CompositionLocalProvider(com.animeow.app.ui.visual.LocalVisualItemKey provides item.stableKey) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth()
            .semantics { this.selected = selected }
            .visual(Part.SERIES_CARD).libraryItemClick(item, onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markSeriesOpening(item.series.id, sharedOrigin, item.title, item.coverUrl)
                onClick()
            },
        shape = MaterialTheme.shapes.large,
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        Box {
        Row(
            modifier = Modifier.padding((9 * densityScale).dp),
            horizontalArrangement = Arrangement.spacedBy((10 * densityScale).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SeriesStackedCover(
                item = item,
                trackerSettings = trackerSettings,
                modifier = Modifier.size((56 * itemScale).dp, (76 * itemScale).dp),
                showCountPill = false,
                sharedOrigin = sharedOrigin,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((5 * densityScale).dp)) {
                if (settings.showTitle) {
                    SeriesCollectionTitle(
                        trackerSettings,
                        item.title,
                        Modifier.visual(Part.SERIES_TITLE).seriesSharedTitle(item.series.id, sharedOrigin),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                SeriesMetadataLine(item, trackerSettings)
                item.series.description?.takeIf(String::isNotBlank)?.let {
                    Text(
                        it,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            InfoPill(seriesCountLabel(item, trackerSettings), trackerSettings, modifier = Modifier.visual(Part.SERIES_BADGE, badge = true))
            SeriesQuickEditButton(item, trackerSettings = trackerSettings)
        }
        SelectionOverlay(selected, Alignment.CenterEnd)
        }
    }
    }
}

@Composable
internal fun LargeSeriesCard(
    item: LibraryDisplayItem.SeriesItem,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    sharedOrigin: String? = null,
) {
    val densityScale = settings.densityFor("tracker").scale
    val itemScale = settings.densityFor("tracker").itemScale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    val metadata = seriesMetadataLabels(item, trackerSettings.showSubjectType, trackerSettings.showUpdateWeekday)
    val description = item.series.description?.takeIf(String::isNotBlank)
    CompositionLocalProvider(com.animeow.app.ui.visual.LocalVisualItemKey provides item.stableKey) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth()
            .semantics { this.selected = selected }
            .visual(Part.SERIES_CARD).libraryItemClick(item, onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markSeriesOpening(item.series.id, sharedOrigin, item.title, item.coverUrl)
                onClick()
            },
        shape = RoundedCornerShape(effectiveSeriesCornerDp(trackerSettings).dp),
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height((176 * itemScale).dp)
                    .captionCorners(effectiveSeriesCornerDp(trackerSettings)),
            ) {
                SeriesStackedCover(
                    item = item,
                    trackerSettings = trackerSettings,
                    modifier = Modifier.fillMaxSize(),
                    showCountPill = true,
                    pillPadding = (10 * densityScale).dp,
                    sharedOrigin = sharedOrigin,
                )
                SelectionOverlay(selected)
            }
            if (settings.showTitle || metadata.isNotEmpty() || description != null) Column(
                Modifier.padding((14 * densityScale).dp),
                verticalArrangement = Arrangement.spacedBy((6 * densityScale).dp),
            ) {
                if (settings.showTitle) {
                    SeriesCollectionTitle(
                        trackerSettings,
                        item.title,
                        Modifier.visual(Part.SERIES_TITLE).seriesSharedTitle(item.series.id, sharedOrigin),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                SeriesMetadataLine(item, trackerSettings, labels = metadata)
                description?.let {
                    Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    }
}

/** Landscape thumbnails can be shorter than the title and badges together.
 * Keep the normal poster grid on the direct composition path. */
@Composable
private fun PosterFrame(
    ratio: Float,
    tracker: TrackerSettings,
    series: Boolean = false,
    content: @Composable (captionBelow: Boolean, badgesBelow: Boolean) -> Unit,
) {
    if (ratio <= 1.2f) {
        Column { content(false, false) }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = maxWidth / ratio
        val font = LocalDensity.current.fontScale
        val badgeSpace = (68 * tracker.infoScale * font).dp
        val style = if (series) null else com.animeow.app.ui.visual.fieldStyle(Part.TITLE)
        val titleSize = if (series && tracker.seriesTitleSizeSp > 0) tracker.seriesTitleSizeSp
            else style?.titleSizeSp ?: tracker.cardTitleSizeSp
        val lines = if (series && tracker.seriesTitleLines > 0) tracker.seriesTitleLines
            else style?.titleLines ?: tracker.cardTitleLines
        val captionSpace = (28 + (maxOf(14, titleSize) * 1.3f * maxOf(2, lines) + 48) * font).dp
        Column { content(height < maxOf(captionSpace, badgeSpace), height < badgeSpace) }
    }
}

@Composable
internal fun PosterSeriesCard(
    item: LibraryDisplayItem.SeriesItem,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    sharedOrigin: String? = null,
) {
    val densityScale = settings.densityFor("tracker").scale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    val belowMetadata = seriesMetadataLabels(item, trackerSettings.showCoverSubjectType, trackerSettings.showCoverUpdateWeekday)
    CompositionLocalProvider(com.animeow.app.ui.visual.LocalVisualItemKey provides item.stableKey) {
    ElevatedCard(
        modifier = modifier.semantics { this.selected = selected }
            .visual(Part.SERIES_CARD).libraryItemClick(item, onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markSeriesOpening(item.series.id, sharedOrigin, item.title, item.coverUrl)
                onClick()
            },
        shape = RoundedCornerShape(effectiveSeriesCornerDp(trackerSettings).dp),
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        PosterFrame(effectiveSeriesAspectRatio(settings, trackerSettings), trackerSettings, series = true) { captionBelow, _ ->
            Box(
                Modifier.fillMaxWidth().aspectRatio(effectiveSeriesAspectRatio(settings, trackerSettings))
                    .captionCorners(effectiveSeriesCornerDp(trackerSettings)),
            ) {
                SeriesStackedCover(
                    item = item,
                    trackerSettings = trackerSettings,
                    modifier = Modifier.fillMaxSize(),
                    showCountPill = true,
                    pillPadding = (7 * densityScale).dp,
                    sharedOrigin = sharedOrigin,
                )
                if (!captionBelow && settings.showTitle && settings.coverTitlePosition == CoverTitlePosition.OVERLAY) {
                    Box(
                        modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.3f to Color.Black.copy(alpha = trackerSettings.infoDarkBackgroundOpacity * 0.4f),
                                    1f to Color.Black.copy(alpha = trackerSettings.infoDarkBackgroundOpacity),
                                ),
                            )
                            .padding(
                                horizontal = (9 * densityScale).dp,
                                vertical = (7 * densityScale).dp,
                            ),
                    ) {
                        SeriesCollectionTitle(
                            trackerSettings,
                            item.title,
                            modifier = Modifier.visual(Part.SERIES_TITLE).seriesSharedTitle(item.series.id, sharedOrigin),
                            color = Color.White.copy(alpha = trackerSettings.infoTextOpacity),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                SelectionOverlay(selected)
            }
            val titleBelow = settings.showTitle && (settings.coverTitlePosition == CoverTitlePosition.BELOW ||
                (captionBelow && settings.coverTitlePosition == CoverTitlePosition.OVERLAY))
            val progressBelow = settings.showProgress && trackerSettings.showCoverProgress &&
                trackerSettings.progressPlacement == CardProgressPlacement.DEFAULT
            val summary = buildList {
                if (progressBelow) add(seriesCountLabel(item, trackerSettings))
                addAll(belowMetadata)
            }.joinToString(" · ")
            if (titleBelow || summary.isNotBlank()) {
                Column(
                    Modifier
                        .padding(
                            horizontal = (6 * densityScale).dp,
                            vertical = (4 * densityScale).dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy((2 * densityScale).dp),
                ) {
                    if (titleBelow) {
                        SeriesCollectionTitle(trackerSettings,
                            item.title, Modifier.visual(Part.SERIES_TITLE).seriesSharedTitle(item.series.id, sharedOrigin),
                            minLines = 1,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                        )
                    }
                    if (summary.isNotBlank()) {
                        Text(
                            text = summary,
                            modifier = Modifier.visual(Part.SERIES_SUMMARY),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            minLines = 1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
internal fun CompactSeriesRow(
    item: LibraryDisplayItem.SeriesItem,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    sharedOrigin: String? = null,
) {
    val densityScale = settings.densityFor("tracker").scale
    val itemScale = settings.densityFor("tracker").itemScale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    CompositionLocalProvider(com.animeow.app.ui.visual.LocalVisualItemKey provides item.stableKey) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth()
            .semantics { this.selected = selected }
            .visual(Part.SERIES_CARD).libraryItemClick(item, onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markSeriesOpening(item.series.id, sharedOrigin, item.title, item.coverUrl)
                onClick()
            },
        shape = MaterialTheme.shapes.medium,
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        Box {
        Row(
            Modifier.padding(
                horizontal = (8 * densityScale).dp,
                vertical = (5 * densityScale).dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((8 * densityScale).dp),
        ) {
            SeriesStackedCover(
                item = item,
                trackerSettings = trackerSettings,
                modifier = Modifier.size((34 * itemScale).dp, (46 * itemScale).dp),
                showCountPill = false,
                sharedOrigin = sharedOrigin,
            )
            if (settings.showTitle) {
                Box(Modifier.weight(1f)) {
                    SeriesCollectionTitle(
                        trackerSettings,
                        item.title,
                        Modifier.visual(Part.SERIES_TITLE).seriesSharedTitle(item.series.id, sharedOrigin),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            InfoPill(seriesCountLabel(item, trackerSettings), trackerSettings, modifier = Modifier.visual(Part.SERIES_BADGE, badge = true))
            SeriesQuickEditButton(item, trackerSettings = trackerSettings)
        }
        SelectionOverlay(selected, Alignment.CenterEnd)
        }
    }
    }
}

@Composable
private fun CardCheckIn(
    anime: AnimeEntity,
    onCheckIn: () -> Unit,
    densityScale: Float,
    compact: Boolean = false,
    includeUnit: Boolean = false,
) {
    if (LocalTrackerSelectionMode.current) {
        // Keep the trailing check mark clear of text, without consuming the card's click.
        if (!includeUnit) Spacer(Modifier.width(40.dp))
        return
    }
    val finished = anime.totalEpisodes > 0 && anime.watchedEpisodes >= anime.totalEpisodes
    val action = "+1 ${episodeUnitLabel(anime.subjectType)}"
    val done = if (anime.subjectType.isBookSubjectType()) "已读完" else "已看完"
    val label = if (finished) "${anime.title} $done" else "${anime.title} 进度加一"
    if (compact) {
        IconButton(onClick = onCheckIn, enabled = !finished,
            modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
            Icon(if (finished) AppIcons.Check else AppIcons.Add, contentDescription = if (finished) null else action)
        }
    } else {
        FilledTonalButton(
            onClick = onCheckIn,
            enabled = !finished,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
            contentPadding = PaddingValues(
                horizontal = (10 * densityScale.coerceAtLeast(0.82f)).dp,
                vertical = (6 * densityScale.coerceAtLeast(0.82f)).dp,
            ),
        ) { Text(if (finished) "✓" else if (includeUnit) action else "+1") }
    }
}

@Composable
internal fun AnimeListCard(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckIn: () -> Unit,
    swipeEnabled: Boolean,
    onSwipe: (AnimeEntity, SwipeAction) -> Unit,
    sharedOrigin: String? = null,
) {
    val rating = if (settings.showRating) cardRatingLabel(anime, trackerSettings.showBangumiCardRating) else ""
    val densityScale = settings.densityFor("tracker").scale
    val itemScale = settings.densityFor("tracker").itemScale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    SwipeActionContainer(
        anime = anime,
        startAction = settings.swipeStartAction,
        endAction = settings.swipeEndAction,
        enabled = swipeEnabled,
        hapticEnabled = settings.hapticFeedback,
        soundEnabled = settings.soundFeedback,
        onAction = onSwipe,
    ) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .visual(Part.CARD).libraryItemClick(LibraryDisplayItem.AnimeItem(anime), onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markOpening(anime.id, sharedOrigin)
                onClick()
            },
        shape = MaterialTheme.shapes.large,
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        Box {
        Row(
            modifier = Modifier.padding((9 * densityScale).dp),
            horizontalArrangement = Arrangement.spacedBy((10 * densityScale).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimeCover(
                anime,
                width = (56 * itemScale).dp,
                height = (76 * itemScale).dp,
                trackerSettings = trackerSettings,
                showProgress = settings.showProgress,
                sharedOrigin = sharedOrigin,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((2 * densityScale).dp)) {
                settings.cardInfoOrder.forEach { field ->
                    when (field) {
                        CardInfoField.TITLE -> if (settings.showTitle) {
                            CollectionTitle(trackerSettings,
                                text = anime.title,
                                modifier = Modifier.visual(Part.TITLE).animeSharedTitle(anime.id, sharedOrigin),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        CardInfoField.METADATA -> AnimeMetadataLine(anime, trackerSettings)
                        CardInfoField.STATUS -> if (settings.showStatus) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                WatchStatusBadge(anime.displayStatus(), trackerStatusColor(anime.status), trackerSettings, modifier = Modifier.visual(Part.STATUS, badge = true),
                                    filled = settings.statusChipFilled, style = MaterialTheme.typography.labelMedium)
                                anime.liveActionYear()?.let { year ->
                                    Text(year, style = MaterialTheme.typography.labelMedium.tabularNumbers,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                        CardInfoField.PROGRESS -> if ((settings.showProgress && trackerSettings.progressPlacement == CardProgressPlacement.DEFAULT)) {
                            Column {
                                Text(
                                    progressLabel(anime), Modifier.visual(Part.PROGRESS),
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (anime.totalEpisodes > 0) {
                                    val progress = rememberCollectionProgress(anime)
                                    LinearProgressIndicator(
                                        progress = { progress.value },
                                        modifier = Modifier
                                            .padding(top = 4.dp, bottom = 2.dp)
                                            .fillMaxWidth(0.85f)
                                            .height(3.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        drawStopIndicator = {},
                                    )
                                }
                            }
                        }
                        CardInfoField.RATING -> if (rating.isNotEmpty()) {
                            InlineRating(rating, settings, trackerSettings, MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            CardCheckIn(anime, onCheckIn, densityScale = densityScale)
        }
        SelectionOverlay(selected, Alignment.CenterEnd)
        }
    }
    }
}

@Composable
internal fun LargeAnimeCard(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckIn: () -> Unit,
    swipeEnabled: Boolean,
    onSwipe: (AnimeEntity, SwipeAction) -> Unit,
    sharedOrigin: String? = null,
) {
    val rating = if (settings.showRating) cardRatingLabel(anime, trackerSettings.showBangumiCardRating) else ""
    val densityScale = settings.densityFor("tracker").scale
    val itemScale = settings.densityFor("tracker").itemScale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    SwipeActionContainer(
        anime = anime,
        startAction = settings.swipeStartAction,
        endAction = settings.swipeEndAction,
        enabled = swipeEnabled,
        hapticEnabled = settings.hapticFeedback,
        soundEnabled = settings.soundFeedback,
        onAction = onSwipe,
    ) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .visual(Part.CARD).libraryItemClick(LibraryDisplayItem.AnimeItem(anime), onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markOpening(anime.id, sharedOrigin)
                onClick()
            },
        shape = RoundedCornerShape(trackerSettings.coverCornerDp.dp),
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        Column {
            val coverShape = RoundedCornerShape(trackerSettings.coverCornerDp.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((176 * itemScale).dp)
                    .captionCorners(trackerSettings.coverCornerDp)
                    .background(MaterialTheme.colorScheme.primaryContainer),
            ) {
                TrackerCoverImage(
                    model = anime.coverUrl,
                    contentDescription = anime.title,
                    modifier = Modifier.fillMaxSize().visual(Part.COVER).animeSharedCover(anime.id, sharedOrigin, coverShape),
                    trackerSettings = trackerSettings,
                    placeholderTitle = anime.title,
                    subjectType = anime.subjectType,
                )
                CoverProgressOverlay(anime, settings.showProgress, trackerSettings)
                SelectionOverlay(selected)
            }
            Column(
                modifier = Modifier.padding((14 * densityScale).dp),
                verticalArrangement = Arrangement.spacedBy((6 * densityScale).dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy((4 * densityScale).dp),
                    ) {
                        settings.cardInfoOrder.forEach { field ->
                            when (field) {
                                CardInfoField.TITLE -> if (settings.showTitle) {
                                    CollectionTitle(trackerSettings,
                                        anime.title,
                                        modifier = Modifier.visual(Part.TITLE).animeSharedTitle(anime.id, sharedOrigin),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                CardInfoField.METADATA -> AnimeMetadataLine(anime, trackerSettings)
                                CardInfoField.STATUS -> if (settings.showStatus) {
                                    val sColor = trackerStatusColor(anime.status)
                                    WatchStatusBadge(anime.displayStatus(), sColor, trackerSettings, modifier = Modifier.visual(Part.STATUS, badge = true), filled = settings.statusChipFilled)
                                }
                                CardInfoField.PROGRESS -> if ((settings.showProgress && trackerSettings.progressPlacement == CardProgressPlacement.DEFAULT)) {
                                    Text(progressLabel(anime), Modifier.visual(Part.PROGRESS), style = MaterialTheme.typography.bodyMedium.tabularNumbers, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                CardInfoField.RATING -> if (rating.isNotEmpty()) {
                                    InlineRating(rating, settings, trackerSettings, MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    CardCheckIn(anime, onCheckIn, densityScale = densityScale, includeUnit = true)
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PosterAnimeCard(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    swipeEnabled: Boolean,
    onSwipe: (AnimeEntity, SwipeAction) -> Unit,
    modifier: Modifier = Modifier,
    sharedOrigin: String? = null,
) {
    val densityScale = settings.densityFor("tracker").scale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    SwipeActionContainer(
        anime = anime,
        startAction = settings.swipeStartAction,
        endAction = settings.swipeEndAction,
        enabled = swipeEnabled,
        hapticEnabled = settings.hapticFeedback,
        soundEnabled = settings.soundFeedback,
        onAction = onSwipe,
    ) {
    ElevatedCard(
        modifier = modifier.semantics { this.selected = selected }
            .visual(Part.CARD).libraryItemClick(LibraryDisplayItem.AnimeItem(anime), onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markOpening(anime.id, sharedOrigin)
                onClick()
            },
        shape = RoundedCornerShape(trackerSettings.coverCornerDp.dp),
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        PosterFrame(settings.coverAspectRatio.ratio, trackerSettings) { captionBelow, badgesBelow ->
            val defaultRatio = settings.coverAspectRatio.ratio
            val isFramedLandscapeInPortraitGrid = anime.coverOrientation == "landscape" && defaultRatio < 1f
            val boxRatio = defaultRatio
            val coverShape = RoundedCornerShape(trackerSettings.coverCornerDp.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(boxRatio)
                    .captionCorners(trackerSettings.coverCornerDp)
                    .background(
                        if (isFramedLandscapeInPortraitGrid) Color(0xFF141A24)
                        else MaterialTheme.colorScheme.primaryContainer,
                    ),
            ) {
                if (!anime.coverUrl.isNullOrBlank()) {
                    if (isFramedLandscapeInPortraitGrid) {
                        AniMeowCoverImage(
                            model = anime.coverUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            showPlaceholderLabel = false,
                            contentScale = ContentScale.Crop,
                            alpha = 0.28f,
                        )
                        TrackerCoverImage(
                            model = anime.coverUrl,
                            contentDescription = anime.title,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .visual(Part.COVER).animeSharedCover(anime.id, sharedOrigin, coverShape),
                            trackerSettings = trackerSettings,
                            placeholderTitle = anime.title,
                            subjectType = anime.subjectType,
                        )
                    } else {
                        TrackerCoverImage(
                            model = anime.coverUrl,
                            contentDescription = anime.title,
                            modifier = Modifier.fillMaxSize().visual(Part.COVER).animeSharedCover(anime.id, sharedOrigin, coverShape),
                            trackerSettings = trackerSettings,
                            placeholderTitle = anime.title,
                            subjectType = anime.subjectType,
                        )
                    }
                } else {
                    AniMeowCoverImage(
                        model = null,
                        contentDescription = anime.title,
                        modifier = Modifier.fillMaxSize().visual(Part.COVER).animeSharedCover(anime.id, sharedOrigin, coverShape),
                        placeholderTitle = anime.title,
                        subjectType = anime.subjectType,
                    )
                }
                if (!badgesBelow) PosterBadges(
                    anime = anime,
                    settings = settings,
                    trackerSettings = trackerSettings,
                    selected = selected,
                    includeBottomBar = false,
                )
                val titleOnCover = !captionBelow && settings.showTitle && settings.coverTitlePosition == CoverTitlePosition.OVERLAY
                val showCoverProgress = !captionBelow && settings.showProgress && trackerSettings.showCoverProgress &&
                    trackerSettings.progressPlacement == CardProgressPlacement.COVER_BOTTOM
                val progressWithTitle = titleOnCover && showCoverProgress
                val showBottomBadgeBar = !badgesBelow && settings.coverBadgeStyle == CoverBadgeStyle.BOTTOM_BAR &&
                    hasVisiblePosterBadges(anime, settings, trackerSettings)
                if (titleOnCover || showCoverProgress || showBottomBadgeBar) {
                    val horizontalPadding = maxOf(9f * densityScale, trackerSettings.coverCornerDp.coerceAtLeast(0f) * 0.38f).dp
                    Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                        if (titleOnCover) {
                            val backgroundAlpha = if (progressWithTitle) trackerSettings.coverProgressAlpha else trackerSettings.infoDarkBackgroundOpacity
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            0f to Color.Transparent,
                                            0.32f to Color.Black.copy(alpha = backgroundAlpha * 0.82f),
                                            1f to Color.Black.copy(alpha = backgroundAlpha),
                                        ),
                                    )
                                    .padding(
                                        start = horizontalPadding, end = horizontalPadding,
                                        top = (18 * densityScale).dp, bottom = (7 * densityScale).dp,
                                    ),
                            ) {
                                CollectionTitle(trackerSettings,
                                    anime.title,
                                    modifier = Modifier.visual(Part.TITLE).animeSharedTitle(anime.id, sharedOrigin),
                                    color = Color.White.copy(alpha = trackerSettings.infoTextOpacity),
                                    maxLines = if (boxRatio > 1.2f && showBottomBadgeBar) 1 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (progressWithTitle) {
                                    Text(progressLabel(anime), Modifier.visual(Part.PROGRESS), color = Color.White,
                                        style = MaterialTheme.typography.labelSmall.tabularNumbers,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else if (showCoverProgress) {
                            CoverProgressOverlayContent(anime, trackerSettings)
                        }
                        if (showBottomBadgeBar) {
                            PosterBottomBadgeBar(
                                anime = anime,
                                settings = settings,
                                trackerSettings = trackerSettings,
                            )
                        }
                    }
                }
                SelectionOverlay(selected)
            }
            if (badgesBelow && hasVisiblePosterBadges(anime, settings, trackerSettings)) {
                Box(Modifier.fillMaxWidth()) { PosterBadges(anime, settings, trackerSettings) }
            }
            val titleBelow = settings.showTitle && (settings.coverTitlePosition == CoverTitlePosition.BELOW ||
                (captionBelow && settings.coverTitlePosition == CoverTitlePosition.OVERLAY))
            val progressBelow = settings.showProgress && trackerSettings.showCoverProgress &&
                (trackerSettings.progressPlacement == CardProgressPlacement.DEFAULT ||
                    (captionBelow && trackerSettings.progressPlacement == CardProgressPlacement.COVER_BOTTOM))
            val summary = buildList {
                if (progressBelow) add(progressLabel(anime))
                if (trackerSettings.showCoverSubjectType) add(subjectTypeLabel(anime.subjectType))
                if (trackerSettings.showCoverUpdateWeekday) animeUpdateWeekday(anime)?.let { add(weekdayLabel(it)) }
            }.joinToString(" · ")
            if (titleBelow || summary.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .padding(
                            horizontal = (6 * densityScale).dp,
                            vertical = (4 * densityScale).dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy((2 * densityScale).dp),
                ) {
                    if (titleBelow) {
                        CollectionTitle(trackerSettings,
                            anime.title,
                            modifier = Modifier.visual(Part.TITLE).animeSharedTitle(anime.id, sharedOrigin),
                            minLines = 1,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                        )
                    }
                    if (summary.isNotBlank()) {
                        if (progressBelow && anime.subjectType == SUBJECT_TYPE_LIVE_ACTION && anime.totalEpisodes > 0) {
                            val progress = rememberCollectionProgress(anime)
                            LinearProgressIndicator(
                                progress = { progress.value },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).height(3.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                drawStopIndicator = {},
                            )
                        }
                        Text(
                            text = summary,
                            modifier = Modifier.visual(if (progressBelow) Part.PROGRESS else Part.META),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            minLines = 1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
    }
}

internal fun coverBadgeInset(
    badgeStyle: CoverBadgeStyle,
    coverCornerDp: Float,
): PaddingValues {
    val safeCorner = coverCornerDp.coerceAtLeast(0f) * 0.42f
    return when (badgeStyle) {
        CoverBadgeStyle.EDGE -> {
            val edgePad = (coverCornerDp.coerceAtLeast(0f) * 0.38f).coerceIn(0f, 10f).dp
            PaddingValues(edgePad)
        }
        CoverBadgeStyle.CORNER -> PaddingValues(maxOf(4f, safeCorner).coerceAtMost(12f).dp)
        else -> PaddingValues(maxOf(7f, safeCorner).coerceAtMost(14f).dp)
    }
}

internal fun hasVisiblePosterBadges(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
): Boolean {
    val showStatus = settings.showStatus && trackerSettings.showCoverStatus
    val showRating = settings.showRating && trackerSettings.showCoverRating && cardRatingLabel(anime, trackerSettings.showBangumiCardRating).isNotEmpty()
    return showStatus || showRating
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PosterBottomBadgeBar(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    statusColor: Color = trackerStatusColor(anime.status),
    modifier: Modifier = Modifier,
) {
    val rating = if (settings.showRating) cardRatingLabel(anime, trackerSettings.showBangumiCardRating) else ""
    val showStatus = settings.showStatus && trackerSettings.showCoverStatus
    val showRating = trackerSettings.showCoverRating && rating.isNotEmpty()
    if (!showStatus && !showRating) return
    val cornerSafeHorizontal = maxOf(8f * trackerSettings.infoScale, trackerSettings.coverCornerDp.coerceAtLeast(0f) * 0.42f).dp
    val cornerSafeBottom = maxOf(5f * trackerSettings.infoScale, trackerSettings.coverCornerDp.coerceAtLeast(0f) * 0.3f).dp
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = trackerSettings.infoDarkBackgroundOpacity))
            .padding(
                start = cornerSafeHorizontal,
                end = cornerSafeHorizontal,
                top = (5 * trackerSettings.infoScale).dp,
                bottom = cornerSafeBottom,
            ),
        horizontalArrangement = if (showStatus) Arrangement.SpaceBetween else Arrangement.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (showStatus) {
            WatchStatusBadge(anime.displayStatus(), statusColor, trackerSettings,
                modifier = Modifier.visual(Part.STATUS, badge = true), filled = settings.statusChipFilled)
        }
        if (showRating) {
            com.animeow.app.ui.components.CoverRatingBadge(
                rating,
                settings,
                trackerSettings,
                modifier = Modifier.visual(Part.RATING, badge = true), textStyle = scaledInfoTextStyle(trackerSettings),
            )
        }
    }
}

@Composable
internal fun BoxScope.PosterBadges(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    statusColor: Color = trackerStatusColor(anime.status),
    selected: Boolean = false,
    includeBottomBar: Boolean = true,
) {
    val showStatus = settings.showStatus && trackerSettings.showCoverStatus
    val rating = if (settings.showRating && trackerSettings.showCoverRating) {
        cardRatingLabel(anime, trackerSettings.showBangumiCardRating)
    } else ""
    val showRating = rating.isNotEmpty()
    if (!showStatus && !showRating) return
    if (settings.coverBadgeStyle == CoverBadgeStyle.BOTTOM_BAR) {
        if (includeBottomBar) {
            PosterBottomBadgeBar(
                anime = anime,
                settings = settings,
                trackerSettings = trackerSettings,
                statusColor = statusColor,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        return
    }
    val padding = coverBadgeInset(settings.coverBadgeStyle, trackerSettings.coverCornerDp)
    val inset = padding.calculateTopPadding()
    // Measure both labels at their natural widths. A wrapped rating can use the whole
    // second row, even when the check mark takes up the first row's trailing corner.
    Layout(
        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .padding(if (selected) PaddingValues(horizontal = minOf(inset, 10.dp), vertical = inset) else padding),
        content = {
            Box {
                if (showStatus) WatchStatusBadge(anime.displayStatus(), statusColor, trackerSettings,
                    modifier = Modifier.visual(Part.STATUS, badge = true), filled = settings.statusChipFilled)
            }
            Box {
                if (showRating) com.animeow.app.ui.components.CoverRatingBadge(
                    rating, settings, trackerSettings, scaledInfoTextStyle(trackerSettings),
                    modifier = Modifier.visual(Part.RATING, badge = true),
                )
            }
        },
    ) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val status = children[0].measure(loose)
        val score = children[1].measure(loose)
        val clearance = if (selected) (34.dp - minOf(inset, 10.dp)).roundToPx() else 0
        val gap = if (showStatus && showRating) 4.dp.roundToPx() else 0
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else status.width + gap + score.width + clearance
        val rowEnd = width - clearance
        val statusY = if (status.width > rowEnd) 32.dp.roundToPx() else 0
        val wrap = status.width + gap + score.width > rowEnd
        val scoreY = if (wrap && showRating) {
            maxOf(statusY + status.height + 2.dp.roundToPx(), if (selected) 32.dp.roundToPx() else 0)
        } else 0
        val height = maxOf(statusY + status.height, scoreY + score.height).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            status.placeRelative(0, statusY)
            score.placeRelative(if (wrap) 0 else rowEnd - score.width, scoreY)
        }
    }
}

@Composable
internal fun trackerStatusColor(status: String): Color =
    LocalTrackerStatusColors.current[status]?.let(::Color) ?: when (status.trim()) {
        "在看" -> Color(0xFF2196F3)
        "看完" -> Color(0xFF4CAF50)
        "未看", "想看" -> Color(0xFFFF9800)
        "弃坑" -> Color(0xFFF44336)
        else -> MaterialTheme.colorScheme.primary
    }

@Composable
internal fun CompactAnimeRow(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    trackerSettings: TrackerSettings,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckIn: () -> Unit,
    swipeEnabled: Boolean,
    onSwipe: (AnimeEntity, SwipeAction) -> Unit,
    sharedOrigin: String? = null,
) {
    val rating = if (settings.showRating) cardRatingLabel(anime, trackerSettings.showBangumiCardRating) else ""
    val densityScale = settings.densityFor("tracker").scale
    val itemScale = settings.densityFor("tracker").itemScale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    SwipeActionContainer(
        anime = anime,
        startAction = settings.swipeStartAction,
        endAction = settings.swipeEndAction,
        enabled = swipeEnabled,
        hapticEnabled = settings.hapticFeedback,
        soundEnabled = settings.soundFeedback,
        onAction = onSwipe,
    ) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .visual(Part.CARD).libraryItemClick(LibraryDisplayItem.AnimeItem(anime), onLongClick) {
                if (sharedOrigin != null) sharedTransitionState?.markOpening(anime.id, sharedOrigin)
                onClick()
            },
        shape = MaterialTheme.shapes.medium,
        colors = collectionCardColors(selected, trackerSettings),
        elevation = collectionCardElevation(selected, trackerSettings),
    ) {
        Box {
        Row(
            modifier = Modifier.padding(
                horizontal = (10 * densityScale).dp,
                vertical = (7 * densityScale).dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((10 * densityScale).dp),
        ) {
            AnimeCover(
                anime,
                width = (38 * itemScale).dp,
                height = (52 * itemScale).dp,
                trackerSettings = trackerSettings,
                showProgress = settings.showProgress,
                sharedOrigin = sharedOrigin,
            )
            Column(modifier = Modifier.weight(1f)) {
                if (settings.showTitle) {
                    CollectionTitle(trackerSettings,
                        anime.title,
                        modifier = Modifier.visual(Part.TITLE).animeSharedTitle(anime.id, sharedOrigin),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                    )
                }
                AnimeMetadataLine(anime, trackerSettings)
            }
            if (settings.showStatus || (settings.showProgress && trackerSettings.progressPlacement == CardProgressPlacement.DEFAULT) || rating.isNotEmpty()) {
                Column(horizontalAlignment = Alignment.End) {
                    if (settings.showStatus) {
                        val sColor = trackerStatusColor(anime.status)
                        WatchStatusBadge(anime.displayStatus(), sColor, trackerSettings, modifier = Modifier.visual(Part.STATUS, badge = true), filled = settings.statusChipFilled)
                    }
                    if (rating.isNotEmpty()) {
                        InlineRating(rating, settings, trackerSettings, MaterialTheme.typography.labelSmall)
                    }
                    if ((settings.showProgress && trackerSettings.progressPlacement == CardProgressPlacement.DEFAULT)) {
                        Text(
                            if (anime.totalEpisodes > 0) "${anime.watchedEpisodes}/${anime.totalEpisodes}" else anime.watchedEpisodes.toString(),
                            style = MaterialTheme.typography.labelMedium.tabularNumbers,
                        )
                    }
                }
            }
            CardCheckIn(anime, onCheckIn, densityScale = densityScale, compact = true)
        }
        SelectionOverlay(selected, Alignment.CenterEnd)
        }
    }
    }
}

// Start at the saved position. A card entering the viewport should never replay its history.
@Composable
internal fun rememberCollectionProgress(anime: AnimeEntity): State<Float> {
    val target = if (anime.totalEpisodes > 0) {
        (anime.watchedEpisodes.toFloat() / anime.totalEpisodes).coerceIn(0f, 1f)
    } else 0f
    if (LocalMotionLevel.current != MotionLevel.FULL) return rememberUpdatedState(target)

    val progress = remember(anime.id) { mutableFloatStateOf(target) }
    val scope = rememberCoroutineScope()
    val spec = motionAnimationSpec<Float>(230)
    DisposableEffect(progress, target) {
        // Avoid launching a coroutine for every visible card on first layout.
        val start = progress.floatValue
        val job = if (start == target) null else scope.launch {
            animate(start, target, animationSpec = spec) { value, _ -> progress.floatValue = value }
        }
        onDispose { job?.cancel() }
    }
    return progress
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeActionContainer(
    anime: AnimeEntity,
    startAction: SwipeAction,
    endAction: SwipeAction,
    enabled: Boolean,
    hapticEnabled: Boolean,
    soundEnabled: Boolean,
    onAction: (AnimeEntity, SwipeAction) -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled || startAction == SwipeAction.NONE && endAction == SwipeAction.NONE) {
        CompositionLocalProvider(com.animeow.app.ui.visual.LocalVisualItemKey provides "anime:${anime.id}") {
            content()
        }
        return
    }
    val feedback = com.animeow.app.ui.components.LocalActionFeedback.current
    val scope = rememberCoroutineScope()
    val commitGuard = remember { CardSwipeCommitGuard() }
    val state = rememberSwipeToDismissBoxState(
        positionalThreshold = { distance -> distance * 0.78f },
    )
    SwipeToDismissBox(
        state = state,
        modifier = Modifier.requireDeliberateCardSwipe(commitGuard),
        enableDismissFromStartToEnd = startAction != SwipeAction.NONE,
        enableDismissFromEndToStart = endAction != SwipeAction.NONE,
        onDismiss = { dismissValue ->
            val shouldCommit = commitGuard.isArmed
            commitGuard.isArmed = false
            val action = when (dismissValue) {
                SwipeToDismissBoxValue.StartToEnd -> startAction
                SwipeToDismissBoxValue.EndToStart -> endAction
                SwipeToDismissBoxValue.Settled -> SwipeAction.NONE
            }
            if (shouldCommit && action != SwipeAction.NONE) {
                if (hapticEnabled || soundEnabled) feedback.confirm()
                onAction(anime, action)
            }
            scope.launch {
                state.snapTo(SwipeToDismissBoxValue.Settled)
            }
        },
        backgroundContent = hint@{
            // targetValue remains Settled until the threshold, even during a rightward drag.
            val direction by remember(state) { derivedStateOf { state.dismissDirection } }
            if (direction == SwipeToDismissBoxValue.Settled) return@hint
            val fromStart = direction == SwipeToDismissBoxValue.StartToEnd
            val action = if (fromStart) startAction else endAction
            if (action == SwipeAction.NONE) return@hint
            val motion = LocalMotionLevel.current
            val color = when (action) {
                SwipeAction.INCREMENT -> MaterialTheme.colorScheme.tertiary
                SwipeAction.CYCLE_STATUS -> MaterialTheme.colorScheme.primary
                SwipeAction.EDIT -> MaterialTheme.colorScheme.secondary
                SwipeAction.TRASH -> MaterialTheme.colorScheme.error
                SwipeAction.NONE -> MaterialTheme.colorScheme.surfaceVariant
            }
            val icon = when (action) {
                SwipeAction.INCREMENT -> AppIcons.AddCircle
                SwipeAction.CYCLE_STATUS -> AppIcons.Sync
                SwipeAction.EDIT -> AppIcons.Edit
                SwipeAction.TRASH -> AppIcons.Delete
                SwipeAction.NONE -> AppIcons.Close
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.shapes.large)
                    .background(color.copy(alpha = 0.17f))
                    .padding(horizontal = 22.dp),
                horizontalArrangement = if (fromStart) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.graphicsLayer {
                        if (motion != MotionLevel.NONE) {
                            val reveal = (abs(state.requireOffset()) / 80.dp.toPx()).coerceIn(0f, 1f)
                            alpha = 0.35f + 0.65f * reveal
                            if (motion == MotionLevel.FULL) {
                                scaleX = 0.9f + 0.1f * reveal
                                scaleY = scaleX
                            }
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, tint = color)
                    Spacer(Modifier.size(7.dp))
                    Text(
                        if (action == SwipeAction.INCREMENT) "+1 ${episodeUnitLabel(anime.subjectType)}" else action.displayName,
                        color = color,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        },
        content = {
            CompositionLocalProvider(com.animeow.app.ui.visual.LocalVisualItemKey provides "anime:${anime.id}") {
                content()
            }
        },
    )
}

internal class CardSwipeCommitGuard {
    var isArmed: Boolean = false
}

/**
 * A fast page-navigation flick must never be enough to mutate a library item.
 * Card actions are armed only after a long, strongly horizontal drag; velocity
 * alone cannot bypass this guard as it can with SwipeToDismissBox's fling logic.
 */
internal fun Modifier.requireDeliberateCardSwipe(
    guard: CardSwipeCommitGuard,
): Modifier = pointerInput(guard) {
    val minimumCommitDistance = 160.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        guard.isArmed = false
        var totalX = 0f
        var totalY = 0f
        var pressed = true
        while (pressed) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.changes.size > 1) {
                guard.isArmed = false
                break
            }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val delta = change.position - change.previousPosition
            totalX += delta.x
            totalY += delta.y
            val requiredDistance = max(size.width * 0.78f, minimumCommitDistance)
            if (
                abs(totalX) >= requiredDistance &&
                abs(totalX) > abs(totalY) * 1.5f
            ) {
                guard.isArmed = true
            }
            pressed = change.pressed
        }
    }
}

@Composable
internal fun AnimeCover(
    anime: AnimeEntity,
    width: Dp,
    height: Dp,
    trackerSettings: TrackerSettings,
    showProgress: Boolean = true,
    sharedOrigin: String? = null,
) {
    val isLandscape = anime.coverOrientation == "landscape"
    val effectiveWidth = if (isLandscape) (height.value * 1.24f).dp else width
    val ratio = com.animeow.app.data.local.coverAspectRatio(anime.coverOrientation, width.value / height.value)
    // The progress overlay fills its parent. Bound that parent to the thumbnail,
    // otherwise the overlay can consume the entire row before the title is measured.
    Box(Modifier.size(effectiveWidth, effectiveWidth / ratio).clip(RoundedCornerShape(trackerSettings.coverCornerDp.dp))) {
        LibraryCover(
            title = anime.title,
            coverUrl = anime.coverUrl,
            width = effectiveWidth,
            height = effectiveWidth / ratio,
            trackerSettings = trackerSettings,
            animeId = anime.id,
            sharedOrigin = sharedOrigin,
            subjectType = anime.subjectType,
        )
        CoverProgressOverlay(anime, showProgress, trackerSettings, compact = effectiveWidth.value < 54)
    }
}

@Composable
internal fun CoverProgressOverlayContent(
    anime: AnimeEntity,
    tracker: TrackerSettings,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = tracker.coverProgressAlpha.coerceIn(0.15f, 0.95f)))
            .visual(Part.PROGRESS).semantics { contentDescription = "${anime.title}，${progressLabel(anime)}" }
            .padding(horizontal = 3.dp, vertical = 2.dp),
    ) {
        Text(
            if (compact) "${anime.watchedEpisodes}" else "${anime.watchedEpisodes} / ${anime.totalEpisodes.takeIf { it > 0 } ?: "?"}",
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
        )
        if (anime.totalEpisodes > 0) {
            val progress = rememberCollectionProgress(anime)
            LinearProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = Color.White,
                trackColor = Color.DarkGray,
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
internal fun BoxScope.CoverProgressOverlay(anime: AnimeEntity, enabled: Boolean, tracker: TrackerSettings, compact: Boolean = false) {
    if (!enabled || !tracker.showCoverProgress || tracker.progressPlacement != CardProgressPlacement.COVER_BOTTOM) return
    CoverProgressOverlayContent(anime, tracker, compact, Modifier.align(Alignment.BottomCenter))
}

@Composable
internal fun LibraryCover(
    title: String,
    coverUrl: String?,
    width: Dp,
    height: Dp,
    trackerSettings: TrackerSettings,
    animeId: Long = 0L,
    sharedOrigin: String? = null,
    subjectType: String? = null,
) {
    val coverShape = RoundedCornerShape(trackerSettings.coverCornerDp.dp)
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .visual(Part.COVER).animeSharedCover(animeId, sharedOrigin, coverShape)
            .clip(coverShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.BottomStart,
    ) {
        TrackerCoverImage(
            model = coverUrl,
            contentDescription = title,
            modifier = Modifier.fillMaxSize(),
            trackerSettings = trackerSettings,
            placeholderTitle = title,
            subjectType = subjectType,
        )
    }
}

@Composable
internal fun TrackerCoverImage(
    model: String?,
    contentDescription: String?,
    modifier: Modifier,
    trackerSettings: TrackerSettings,
    placeholderTitle: String = contentDescription.orEmpty(),
    subjectType: String? = null,
) {
    val colorFilter = remember(trackerSettings.coverSaturation) {
        if (kotlin.math.abs(trackerSettings.coverSaturation - 1f) <= 0.005f) null
        else ColorFilter.colorMatrix(
            ColorMatrix().apply { setToSaturation(trackerSettings.coverSaturation) },
        )
    }
    val imageModifier = if (trackerSettings.coverImageOpacity < 0.999f) {
        modifier.graphicsLayer { alpha = trackerSettings.coverImageOpacity }
    } else {
        modifier
    }
    AniMeowCoverImage(
        model = model,
        contentDescription = contentDescription,
        modifier = imageModifier,
        placeholderTitle = placeholderTitle,
        subjectType = subjectType,
        contentScale = when (trackerSettings.coverFitMode) {
            CoverFitMode.CROP -> ContentScale.Crop
            CoverFitMode.FIT -> ContentScale.Fit
            CoverFitMode.STRETCH -> ContentScale.FillBounds
        },
        colorFilter = colorFilter,
    )
}

@Composable
internal fun InfoPill(
    text: String,
    settings: TrackerSettings,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = settings.infoLightBackgroundOpacity),
                RoundedCornerShape(settings.infoCornerDp.dp),
            )
            .padding(
                horizontal = (7 * settings.infoScale).dp,
                vertical = (3 * settings.infoScale).dp,
            ),
        style = scaledInfoTextStyle(settings),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = settings.infoTextOpacity),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun AnimeMetadataLine(
    anime: AnimeEntity,
    settings: TrackerSettings,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    showSubjectType: Boolean = settings.showSubjectType,
    showUpdateWeekday: Boolean = settings.showUpdateWeekday,
) {
    val labels = buildList {
        if (showSubjectType) add(subjectTypeLabel(anime.subjectType))
        if (showUpdateWeekday) animeUpdateWeekday(anime)?.let { add(weekdayLabel(it)) }
    }
    if (labels.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showSubjectType && anime.subjectType == SUBJECT_TYPE_LIVE_ACTION) {
                Icon(AppIcons.Television, null, Modifier.padding(end = 4.dp).size(16.dp), tint = color)
            }
            Text(
                labels.joinToString(" · "), Modifier.visual(Part.META),
                color = color,
                style = scaledInfoTextStyle(settings),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun SeriesMetadataLine(
    item: LibraryDisplayItem.SeriesItem,
    settings: TrackerSettings,
    showSubjectType: Boolean = settings.showSubjectType,
    showUpdateWeekday: Boolean = settings.showUpdateWeekday,
    labels: List<String> = seriesMetadataLabels(item, showSubjectType, showUpdateWeekday),
) {
    if (labels.isNotEmpty()) {
        Text(
            labels.joinToString(" · "),
            modifier = Modifier.visual(Part.SERIES_SUMMARY),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = scaledInfoTextStyle(settings),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun seriesMetadataLabels(
    item: LibraryDisplayItem.SeriesItem,
    showSubjectType: Boolean,
    showUpdateWeekday: Boolean,
): List<String> = buildList {
        if (showSubjectType) {
            item.members.map { subjectTypeLabel(it.subjectType) }.distinct().takeIf(List<String>::isNotEmpty)
                ?.let { add(it.joinToString("/")) }
        }
        if (showUpdateWeekday) {
            item.members.mapNotNull(::animeUpdateWeekday).distinct().sorted()
                .takeIf(List<Int>::isNotEmpty)
                ?.let { add(it.joinToString("/") { day -> weekdayLabel(day) }) }
        }
        if (item.members.isEmpty() && (showSubjectType || showUpdateWeekday)) add("暂无成员")
}

@Composable
internal fun scaledInfoTextStyle(settings: TrackerSettings) =
    MaterialTheme.typography.labelSmall.copy(
        fontSize = MaterialTheme.typography.labelSmall.fontSize * settings.infoScale,
        lineHeight = MaterialTheme.typography.labelSmall.lineHeight * settings.infoScale,
    )

internal fun seriesCountLabel(item: LibraryDisplayItem.SeriesItem, settings: TrackerSettings): String =
    if (settings.showSeriesCount) "系列 · ${item.members.size} 部" else "系列"

internal fun subjectTypeLabel(value: String): String = when (normalizeSubjectType(value)) {
    "live_action" -> "真人影视"
    "book" -> "书籍"
    else -> "动画"
}

internal fun weekdayLabel(day: Int): String = when (day) {
    1 -> "周一更新"
    2 -> "周二更新"
    3 -> "周三更新"
    4 -> "周四更新"
    5 -> "周五更新"
    6 -> "周六更新"
    7, 0 -> "周日更新"
    else -> "每周更新"
}

// Explicit broadcast schedules take precedence; older records keep their reminder/date fallback.
internal fun animeUpdateWeekday(anime: AnimeEntity): Int? =
    anime.broadcastDay?.takeIf { it in 1..7 } ?: anime.reminderDay ?: anime.airDate.toAirDateWeekdayOrNull()

internal fun String?.toAirDateWeekdayOrNull(): Int? {
    val normalized = this?.trim()?.take(10)?.takeIf { it.length == 10 } ?: return null
    val date = runCatching { LocalDate.parse(normalized) }.getOrNull() ?: return null
    return date.dayOfWeek.value
}

@Composable
internal fun readableGridColumns(requested: Int): Int {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val preferred = requested.coerceIn(2, 6)
    if (fontScale < 1.2f) return preferred
    val availableWidth = LocalWindowInfo.current.containerSize.width / density.density - 32
    val fittingColumns = ((availableWidth + 12) / (96f * fontScale + 12)).toInt().coerceAtLeast(2)
    return preferred.coerceAtMost(fittingColumns)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BentoCollectionHeader(
    title: String,
    subtitle: String,
    scope: HomeBottomScope?,
    layout: BentoCollectionLayout,
    onScopeSelected: (HomeBottomScope) -> Unit,
    onLayoutSelected: (BentoCollectionLayout) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.padding(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (scope != null) HomeBottomScopeToggle(value = scope, onSelected = onScopeSelected)
            BentoCollectionLayoutToggle(value = layout, onSelected = onLayoutSelected)
        }
    }
}

@Composable
internal fun SectionHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, modifier = Modifier.padding(start = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
