package com.animeow.app.ui.anime

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.CoverAspectRatio
import com.animeow.app.ui.visual.LocalVisual
import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.VisualOpenRequest
import com.animeow.app.ui.visual.VisualPage
import com.animeow.app.ui.visual.visual
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.formatAnimeRating
import com.animeow.app.data.local.normalizeAnimeRatingGrade
import com.animeow.app.data.local.subjectTypeDisplayName
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.ui.components.AniMeowCoverImage
import com.animeow.app.ui.components.LocalAnimeSharedTransitionState
import com.animeow.app.ui.components.animeSharedCover
import com.animeow.app.ui.components.animeSharedTitle
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.theme.DetailProgressMode
import com.animeow.app.ui.theme.LocalDetailProgressMode
import com.animeow.app.ui.theme.tabularNumbers

internal val LocalDetailVisualTrackerSettings = compositionLocalOf { TrackerSettings() }

internal fun detailTitleTextStyle(base: TextStyle, tracker: TrackerSettings): TextStyle {
    val sizeSp = tracker.detailTitleSizeSp
    val weight = tracker.detailTitleWeight
    var result = base
    if (sizeSp > 0) {
        result = result.copy(fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.3f).sp)
    }
    if (weight > 0) {
        result = result.copy(fontWeight = FontWeight(weight))
    }
    return result
}

internal fun detailTitleMaxLines(defaultMaxLines: Int, tracker: TrackerSettings): Int =
    if (tracker.detailTitleLines > 0) tracker.detailTitleLines else defaultMaxLines

internal fun detailCoverCornerShape(defaultShape: Shape, tracker: TrackerSettings): Shape =
    if (tracker.detailCoverCornerDp >= 0f) RoundedCornerShape(tracker.detailCoverCornerDp.dp) else defaultShape

internal fun detailCoverAspectRatio(defaultRatio: Float, tracker: TrackerSettings): Float =
    CoverAspectRatio.entries.firstOrNull { it.storageKey == tracker.detailCoverAspectRatio }?.ratio ?: defaultRatio

internal fun detailProgressBarHeight(defaultDp: Dp, tracker: TrackerSettings): Dp =
    if (tracker.detailProgressBarHeightDp > 0) tracker.detailProgressBarHeightDp.dp else defaultDp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DetailLongPressTitle(
    anime: AnimeEntity,
    textStyle: TextStyle,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight = FontWeight.Bold,
    defaultMaxLines: Int = Int.MAX_VALUE,
    modifier: Modifier = Modifier,
) {
    val tracker = LocalDetailVisualTrackerSettings.current
    val visual = LocalVisual.current
    val sharedOrigin = LocalAnimeSharedTransitionState.current?.originFor(anime.id)
    var showMenu by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Text(
            text = anime.title,
            modifier = Modifier
                .visual(Part.DETAIL_TITLE)
                .animeSharedTitle(anime.id, sharedOrigin)
                .then(
                    if (visual?.history == null && visual != null) {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = { showMenu = true },
                            onLongClickLabel = "编辑此处",
                        )
                    } else Modifier,
                ),
            style = detailTitleTextStyle(textStyle, tracker),
            fontWeight = if (tracker.detailTitleWeight > 0) FontWeight(tracker.detailTitleWeight) else fontWeight,
            color = color,
            maxLines = detailTitleMaxLines(defaultMaxLines, tracker),
            overflow = if (tracker.detailTitleLines > 0 || defaultMaxLines < Int.MAX_VALUE) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
        if (visual != null) {
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                DropdownMenuItem(
                    text = { Text("编辑此处（标题）") },
                    onClick = {
                        showMenu = false
                        visual.open(
                            VisualOpenRequest(
                                targetPage = VisualPage.DETAIL,
                                targetItemKey = "anime:${anime.id}",
                                initialPart = Part.DETAIL_TITLE,
                            ),
                        )
                    },
                )
                DropdownMenuItem(
                    text = { Text("调整详情页外观") },
                    onClick = {
                        showMenu = false
                        visual.open(
                            VisualOpenRequest(
                                targetPage = VisualPage.DETAIL,
                                targetItemKey = "anime:${anime.id}",
                                initialPart = Part.DETAIL_HEADER,
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
internal fun DetailPoster(anime: AnimeEntity, modifier: Modifier, onCoverClick: () -> Unit) {
    val sharedOrigin = LocalAnimeSharedTransitionState.current?.originFor(anime.id)
    val tracker = LocalDetailVisualTrackerSettings.current
    val posterShape = detailCoverCornerShape(RoundedCornerShape(12.dp), tracker)
    Box(modifier
        .visual(Part.DETAIL_COVER)
        .animeSharedCover(anime.id, sharedOrigin, posterShape)
        .clip(posterShape)
        .background(MaterialTheme.colorScheme.secondaryContainer)
        .border(BorderStroke(0.75.dp, Color.White.copy(alpha = 0.22f)), posterShape)
        .clickable(enabled = !anime.coverUrl.isNullOrBlank(), role = Role.Button,
            onClickLabel = "查看封面大图", onClick = onCoverClick), contentAlignment = Alignment.Center) {
        AniMeowCoverImage(
            model = anime.coverUrl,
            contentDescription = "《${anime.title}》封面",
            modifier = Modifier.fillMaxSize(),
            placeholderTitle = anime.title,
            subjectType = anime.subjectType,
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
internal fun MinimalDetailHeader(anime: AnimeEntity, onCoverClick: () -> Unit) {
    val isLandscape = anime.coverOrientation == "landscape"
    val tracker = LocalDetailVisualTrackerSettings.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("作品档案  /  ${subjectTypeDisplayName(anime.subjectType)}", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary)
        if (isLandscape) {
            DetailPoster(anime, Modifier.fillMaxWidth().aspectRatio(detailCoverAspectRatio(16f / 9f, tracker)), onCoverClick)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailLongPressTitle(
                    anime = anime,
                    textStyle = MaterialTheme.typography.headlineMedium,
                )
                anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(anime.status, modifier = Modifier.visual(Part.DETAIL_STATUS), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DetailLongPressTitle(
                        anime = anime,
                        textStyle = MaterialTheme.typography.headlineMedium,
                    )
                    anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(anime.status, modifier = Modifier.visual(Part.DETAIL_STATUS), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                DetailPoster(anime, Modifier.width(66.dp).aspectRatio(detailCoverAspectRatio(com.animeow.app.data.local.coverAspectRatio(anime.coverOrientation, 66f / 96f), tracker)), onCoverClick)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun DashboardDetailHeader(anime: AnimeEntity, onCoverClick: () -> Unit) {
    val isLandscape = anime.coverOrientation == "landscape"
    val tracker = LocalDetailVisualTrackerSettings.current
    DetailSurface(Modifier.fillMaxWidth()) {
        if (isLandscape) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DetailPoster(anime, Modifier.fillMaxWidth().aspectRatio(detailCoverAspectRatio(16f / 9f, tracker)), onCoverClick)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DetailLongPressTitle(
                        anime = anime,
                        textStyle = MaterialTheme.typography.titleLarge,
                    )
                    Text(listOf(subjectTypeDisplayName(anime.subjectType), anime.status).joinToString(" · "),
                        modifier = Modifier.visual(Part.DETAIL_STATUS),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                DetailPoster(anime, Modifier.width(56.dp).aspectRatio(detailCoverAspectRatio(com.animeow.app.data.local.coverAspectRatio(anime.coverOrientation, 56f / 80f), tracker)), onCoverClick)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    DetailLongPressTitle(
                        anime = anime,
                        textStyle = MaterialTheme.typography.titleLarge,
                    )
                    Text(listOf(subjectTypeDisplayName(anime.subjectType), anime.status).joinToString(" · "),
                        modifier = Modifier.visual(Part.DETAIL_STATUS),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TheaterDetailHeader(anime: AnimeEntity, onCoverClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val sharedOrigin = LocalAnimeSharedTransitionState.current?.originFor(anime.id)
    val stageColor = Color(
        red = 0x10 / 255f * 0.88f + primary.red * 0.12f,
        green = 0x13 / 255f * 0.88f + primary.green * 0.12f,
        blue = 0x1C / 255f * 0.88f + primary.blue * 0.12f,
        alpha = 1f,
    )
    val isLandscape = anime.coverOrientation == "landscape"
    val tracker = LocalDetailVisualTrackerSettings.current
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(stageColor)) {
        Box(Modifier.fillMaxWidth().height(296.dp)) {
            if (!anime.coverUrl.isNullOrBlank()) {
                AniMeowCoverImage(
                    model = anime.coverUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    showPlaceholderLabel = false,
                    contentScale = ContentScale.Crop,
                    alpha = 0.62f,
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to stageColor.copy(alpha = 0.22f),
                        0.45f to stageColor.copy(alpha = 0.55f),
                        1f to stageColor,
                    ),
                ),
            )
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = if (isLandscape) 24.dp else 116.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (isLandscape) {
                DetailPoster(anime, Modifier.fillMaxWidth().aspectRatio(detailCoverAspectRatio(16f / 9f, tracker)), onCoverClick)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(subjectTypeDisplayName(anime.subjectType), color = Color(0xFFC6D1E6), style = MaterialTheme.typography.labelMedium)
                    DetailLongPressTitle(
                        anime = anime,
                        textStyle = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                    )
                    anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }?.let {
                        Text(it, color = Color(0xFFBFC9DA), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(anime.status, color = Color.White, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.visual(Part.DETAIL_STATUS).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                    DetailPoster(anime, Modifier.width(98.dp).aspectRatio(detailCoverAspectRatio(com.animeow.app.data.local.coverAspectRatio(anime.coverOrientation, 98f / 146f), tracker)), onCoverClick)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(subjectTypeDisplayName(anime.subjectType), color = Color(0xFFC6D1E6), style = MaterialTheme.typography.labelMedium)
                        DetailLongPressTitle(
                            anime = anime,
                            textStyle = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                        )
                        anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }?.let {
                            Text(it, color = Color(0xFFBFC9DA), style = MaterialTheme.typography.bodySmall)
                        }
                        Text(anime.status, color = Color.White, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.visual(Part.DETAIL_STATUS).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }
            val subtitle = listOfNotNull(anime.airDate?.take(4)?.takeIf { it.isNotBlank() },
                anime.mediaFormat?.takeIf { it.isNotBlank() }, anime.studio?.takeIf { it.isNotBlank() }).joinToString("  ·  ")
            if (subtitle.isNotBlank()) Text(subtitle, color = Color(0xFFC6D1E6), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun DistinctDetailProgress(anime: AnimeEntity, layout: DetailLayout, onEdit: () -> Unit, onCheckIn: () -> Unit,
    episodeEntry: (@Composable () -> Unit)? = null) {
    val hasTotal = anime.totalEpisodes > 0
    val target = if (hasTotal) (anime.watchedEpisodes.toFloat() / anime.totalEpisodes).coerceIn(0f, 1f) else 0f
    val progress by animateFloatAsState(target, motionAnimationSpec(420), label = "detail-layout-progress")
    val canIncrement = !hasTotal || anime.watchedEpisodes < anime.totalEpisodes
    val combined = LocalDetailProgressMode.current == DetailProgressMode.COMBINED
    val progressLabel = detailProgressLabel(anime.watchedEpisodes, anime.totalEpisodes, LocalEpisodeNumbering.current)
    val tracker = LocalDetailVisualTrackerSettings.current
    val barHeight = detailProgressBarHeight(4.dp, tracker)
    if (layout == DetailLayout.DASHBOARD) {
        DetailSurface(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("观看进度", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (combined) ProgressEditAffordance(onEdit)
                }
                Box(Modifier.size(96.dp).visual(Part.DETAIL_PROGRESS_BAR), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxSize(),
                        strokeWidth = detailProgressBarHeight(7.dp, tracker),
                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${anime.watchedEpisodes}", style = (if (anime.watchedEpisodes < 10000) MaterialTheme.typography.headlineSmall
                            else MaterialTheme.typography.bodySmall).tabularNumbers, fontWeight = FontWeight.Bold)
                        Text(if (LocalEpisodeNumbering.current != null) "本季已看" else "已看集数", style = MaterialTheme.typography.labelSmall)
                    }
                }
                EpisodeNumberingSummary(anime)
                if (combined) {
                    CombinedProgressButton(anime, onCheckIn, onEdit, Modifier.fillMaxWidth().visual(Part.DETAIL_PROGRESS_TEXT))
                } else {
                    Text(progressLabel, modifier = Modifier.visual(Part.DETAIL_PROGRESS_TEXT), style = MaterialTheme.typography.bodyMedium.tabularNumbers, textAlign = TextAlign.Center)
                    Button(onClick = onCheckIn, enabled = canIncrement, modifier = Modifier.fillMaxWidth()) { Text("+1 集") }
                    TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) { Text("修改进度") }
                }
                episodeEntry?.invoke()
            }
        }
        return
    }
    DetailSurface(Modifier.fillMaxWidth(), tonalContainerColor = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("观看进度", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    if (!combined) Text(progressLabel, modifier = Modifier.visual(Part.DETAIL_PROGRESS_TEXT), style = MaterialTheme.typography.headlineSmall.tabularNumbers, fontWeight = FontWeight.Bold)
                }
                if (combined) {
                    ProgressEditAffordance(onEdit)
                } else if (layout == DetailLayout.MINIMAL) {
                    FilledIconButton(onClick = onCheckIn, enabled = canIncrement) { AppIcon(AppIcons.Add, "记录下一集") }
                }
            }
            EpisodeNumberingSummary(anime)
            if (hasTotal) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(barHeight).visual(Part.DETAIL_PROGRESS_BAR))
            if (combined) {
                CombinedProgressButton(anime, onCheckIn, onEdit, Modifier.fillMaxWidth())
            } else if (layout == DetailLayout.THEATER) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Button(onClick = onCheckIn, enabled = canIncrement, modifier = Modifier.fillMaxWidth()) {
                        AppIcon(AppIcons.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (canIncrement) "记录下一集" else "已记录全部集数")
                    }
                    TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("修改进度") }
                }
            } else TextButton(onClick = onEdit, contentPadding = PaddingValues(0.dp)) { Text("修改进度") }
            episodeEntry?.invoke()
        }
    }
}

@Composable
internal fun DashboardWatchDates(anime: AnimeEntity, onEdit: () -> Unit) {
    val book = anime.subjectType.isBookSubjectType()
    DetailSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (book) "阅读足迹" else "追番足迹", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            DateMilestone(if (book) "开始阅读" else "开始观看", anime.watchStartDate)
            DateMilestone(if (book) "完成阅读" else "完成观看", anime.watchFinishDate)
            if (!book) WorkRecordSummary(anime.id)
            DateMilestone("加入资料库", anime.createdAt)
            TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) { Text("编辑日期") }
        }
    }
}

@Composable
private fun DateMilestone(label: String, value: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(3.dp, 32.dp).clip(RoundedCornerShape(2.dp)).background(
            if (value.isNullOrBlank()) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value?.take(10)?.takeIf { it.isNotBlank() } ?: "尚未记录", style = MaterialTheme.typography.bodyMedium.tabularNumbers,
                fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun DetailMetadataHighlights(anime: AnimeEntity) {
    val rating = normalizeAnimeRatingGrade(anime.ratingGrade) ?: formatAnimeRating(anime.rating).takeIf { it.isNotBlank() } ?: "—"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("资料评分" to rating, "总集数" to anime.totalEpisodes.takeIf { it > 0 }?.toString().orEmpty().ifBlank { "—" },
            "首播年份" to anime.airDate?.take(4).orEmpty().ifBlank { "—" }).forEach { (label, value) ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
                .padding(horizontal = 8.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(value, style = MaterialTheme.typography.titleLarge.tabularNumbers, fontWeight = FontWeight.Bold)
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
