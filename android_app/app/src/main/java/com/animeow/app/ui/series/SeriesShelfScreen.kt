package com.animeow.app.ui.series

import com.animeow.app.ui.theme.LocalContentDensity
import com.animeow.app.ui.icons.AppIcons

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.TrackerPreferences
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.visual.LocalCardSubject
import com.animeow.app.ui.visual.LocalFieldStyles
import com.animeow.app.ui.visual.LocalPositions
import com.animeow.app.ui.visual.LocalVisual
import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.Positions
import com.animeow.app.ui.visual.VisualScroll
import com.animeow.app.ui.visual.visual
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.ui.components.AnimeSharedOrigin
import com.animeow.app.ui.components.LocalAnimeSharedTransitionState
import com.animeow.app.ui.components.SeriesSharedOrigin
import com.animeow.app.ui.components.animeSharedCover
import com.animeow.app.ui.components.animeSharedTitle
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.components.seriesSharedCover
import com.animeow.app.ui.components.seriesSharedTitle

private enum class ShelfSection(val label: String) {
    SERIES("系列"),
    STANDALONE("独立作品"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesShelfScreen(
    onBack: () -> Unit,
    onSeriesClick: (Long) -> Unit,
    onAnimeClick: (Long) -> Unit,
    viewModel: SeriesShelfViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val visual = LocalVisual.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val trackerPrefs = remember(context) { TrackerPreferences(context) }
    val savedTracker by trackerPrefs.settings.collectAsStateWithLifecycle(initialValue = TrackerSettings())
    val trackerSettings = visual?.draft?.tracker ?: savedTracker
    val seriesPositions = remember(trackerSettings.visualOffsets) { Positions("series", trackerSettings.visualOffsets) }
    val seriesStyles = remember(trackerSettings.visualStyles) { CardStyles.decode(trackerSettings.visualStyles) }
    var section by remember { mutableStateOf(ShelfSection.SERIES) }
    val sectionEnter = motionFadeIn(220)
    val sectionExit = motionFadeOut(150)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("系列书架") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Back, contentDescription = "返回")
                    }
                },
                actions = {
                    if (visual != null) {
                        IconButton(onClick = { visual.open() }) {
                            Icon(AppIcons.Tune, contentDescription = "实景编辑")
                        }
                    }
                },
            )
        },
    ) { padding ->
        CompositionLocalProvider(
            LocalPositions provides seriesPositions,
            LocalFieldStyles provides seriesStyles,
            LocalCardSubject provides "series",
        ) {
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ShelfSection.entries.forEach { option ->
                    FilterChip(
                        selected = section == option,
                        onClick = { section = option },
                        label = {
                            Text(
                                "${option.label} (${if (option == ShelfSection.SERIES) state.series.size else state.standalone.size})",
                            )
                        },
                    )
                }
            }
            AnimatedContent(
                targetState = section,
                modifier = Modifier.weight(1f),
                transitionSpec = { sectionEnter togetherWith sectionExit },
                label = "series_shelf_section",
            ) { current ->
                when (current) {
                    ShelfSection.SERIES -> SeriesList(state.series, trackerSettings, onSeriesClick)
                    ShelfSection.STANDALONE -> StandaloneList(state.standalone, trackerSettings, onAnimeClick)
                }
            }
        }
        }
    }
}

@Composable
private fun SeriesList(
    items: List<SeriesShelfItem>,
    trackerSettings: TrackerSettings,
    onClick: (Long) -> Unit,
) {
    if (items.isEmpty()) {
        EmptyShelf("还没有包含作品的系列")
        return
    }
    val listState = rememberLazyListState()
    VisualScroll(listState)
    val itemGap = if (trackerSettings.cardGapDp >= 0) trackerSettings.cardGapDp.dp else 12.dp * LocalContentDensity.current.scale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    val coverShape = RoundedCornerShape(trackerSettings.coverCornerDp.coerceAtLeast(0f).dp)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(16.dp * LocalContentDensity.current.scale),
        verticalArrangement = Arrangement.spacedBy(itemGap),
    ) {
        items(items, key = { it.series.id }) { item ->
            ElevatedCard(
                modifier = Modifier.fillMaxWidth().visual(Part.CARD).clickable {
                    sharedTransitionState?.markSeriesOpening(item.series.id, SeriesSharedOrigin.SHELF, item.series.name, item.coverUrl)
                    onClick(item.series.id)
                },
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShelfCover(
                        item.coverUrl,
                        item.series.name,
                        cornerDp = trackerSettings.coverCornerDp,
                        modifier = Modifier.visual(Part.COVER),
                        sharedModifier = Modifier.seriesSharedCover(item.series.id, SeriesSharedOrigin.SHELF, coverShape),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        com.animeow.app.ui.screens.CollectionTitle(
                            tracker = trackerSettings,
                            text = item.series.name,
                            modifier = Modifier.visual(Part.TITLE).seriesSharedTitle(item.series.id, SeriesSharedOrigin.SHELF),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        item.series.description?.let {
                            Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${item.totalMemberCount} 部作品 · ${item.watchedEpisodes}/${item.totalEpisodes.takeIf { it > 0 } ?: "?"} 集", modifier = Modifier.visual(Part.PROGRESS))
                        if (item.totalEpisodes > 0) {
                            LinearProgressIndicator(
                                progress = { (item.watchedEpisodes.toFloat() / item.totalEpisodes).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StandaloneList(
    items: List<AnimeEntity>,
    trackerSettings: TrackerSettings,
    onClick: (Long) -> Unit,
) {
    if (items.isEmpty()) {
        EmptyShelf("所有作品都已归入系列")
        return
    }
    val listState = rememberLazyListState()
    VisualScroll(listState)
    val itemGap = if (trackerSettings.cardGapDp >= 0) trackerSettings.cardGapDp.dp else 8.dp * LocalContentDensity.current.scale
    val sharedTransitionState = LocalAnimeSharedTransitionState.current
    val coverShape = RoundedCornerShape(trackerSettings.coverCornerDp.coerceAtLeast(0f).dp)
    LazyColumn(state = listState, contentPadding = PaddingValues(16.dp * LocalContentDensity.current.scale), verticalArrangement = Arrangement.spacedBy(itemGap)) {
        items(items, key = AnimeEntity::id) { anime ->
            ElevatedCard(modifier = Modifier.fillMaxWidth().visual(Part.CARD).clickable {
                sharedTransitionState?.markOpening(anime.id, AnimeSharedOrigin.SERIES_SHELF)
                onClick(anime.id)
            }) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ShelfCover(
                        anime.coverUrl,
                        anime.title,
                        compact = true,
                        cornerDp = trackerSettings.coverCornerDp,
                        modifier = Modifier.visual(Part.COVER),
                        sharedModifier = Modifier.animeSharedCover(anime.id, AnimeSharedOrigin.SERIES_SHELF, coverShape),
                    )
                    Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                        com.animeow.app.ui.screens.CollectionTitle(
                            tracker = trackerSettings,
                            text = anime.title,
                            modifier = Modifier.visual(Part.TITLE).animeSharedTitle(anime.id, AnimeSharedOrigin.SERIES_SHELF),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("${anime.status} · ${anime.watchedEpisodes}/${anime.totalEpisodes.takeIf { it > 0 } ?: "?"} 集", modifier = Modifier.visual(Part.PROGRESS), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShelfCover(
    url: String?,
    title: String,
    compact: Boolean = false,
    cornerDp: Float = 12f,
    modifier: Modifier = Modifier,
    sharedModifier: Modifier = Modifier,
) {
    val width = (if (compact) 48.dp else 76.dp) * LocalContentDensity.current.itemScale
    val height = (if (compact) 68.dp else 108.dp) * LocalContentDensity.current.itemScale
    val shape = RoundedCornerShape(cornerDp.coerceAtLeast(0f).dp)
    Box(
        modifier = modifier.size(width, height).then(sharedModifier).clip(shape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(title.take(2), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EmptyShelf(message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(AppIcons.Collection, contentDescription = null, modifier = Modifier.size(52.dp), tint = MaterialTheme.colorScheme.primary)
            Text(message, style = MaterialTheme.typography.titleMedium)
        }
    }
}
