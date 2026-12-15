package com.animeow.app.ui.statistics

import com.animeow.app.ui.icons.AppIcons

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.ui.components.AniMeowCoverImage
import com.animeow.app.ui.theme.readableAccent
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.SUBJECT_TYPE_ALL
import com.animeow.app.data.local.SUBJECT_TYPE_ANIME
import com.animeow.app.data.local.SUBJECT_TYPE_BOOK
import com.animeow.app.data.local.SUBJECT_TYPE_LIVE_ACTION
import com.animeow.app.data.statusOrderTime
import com.animeow.app.data.local.animeRatingSortValue
import com.animeow.app.data.local.episodeUnitLabel
import com.animeow.app.data.local.formatAnimeRating
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.local.readingStatusLabels
import com.animeow.app.data.local.normalizeAnimeRatingGrade
import com.animeow.app.ui.components.motionFadeThroughSpec
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.StatisticsMetric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

internal const val UNCLASSIFIED_STATUS_ROUTE_TOKEN = "__animeow_unclassified__"

internal enum class StatusCollectionSort(val displayName: String) {
    RECENT("最近加入栏目"),
    TITLE("标题"),
    RATING("评分"),
    PROGRESS("作品进度"),
}

internal val statisticsLibraryTypes = mapOf(
    StatisticsMetric.TOTAL to SUBJECT_TYPE_ALL,
    StatisticsMetric.ANIME to SUBJECT_TYPE_ANIME,
    StatisticsMetric.BOOK to SUBJECT_TYPE_BOOK,
    StatisticsMetric.LIVE_ACTION to SUBJECT_TYPE_LIVE_ACTION,
)

internal fun statisticsLibraryItems(animes: List<AnimeEntity>, metric: StatisticsMetric): List<AnimeEntity> {
    val type = statisticsLibraryTypes.getValue(metric)
    return animes.filter { it.deletedAt == null && (type == SUBJECT_TYPE_ALL || normalizeSubjectType(it.subjectType) == type) }
}

data class StatusAnimeUiState(
    val status: String = "",
    val metric: StatisticsMetric? = null,
    val animes: List<AnimeEntity> = emptyList(),
    val statusColors: Map<String, Long> = emptyMap(),
    val readingLabels: Map<String, String> = emptyMap(),
)

class StatusAnimeViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {
    private val repository = (application as AniMeowApplication).libraryRepository
    private val metric = savedStateHandle.get<String>("metricKey")?.let { key ->
        statisticsLibraryTypes.keys.first { it.storageKey == key }
    }
    private val status = savedStateHandle.get<String>("statusName")
        ?.takeUnless { it == UNCLASSIFIED_STATUS_ROUTE_TOKEN }.orEmpty()

    val state: StateFlow<StatusAnimeUiState> = combine(
        repository.observeAnimes(),
        repository.observeWatchStatuses(),
    ) { animes, statuses ->
        StatusAnimeUiState(
            status = status,
            metric = metric,
            animes = if (metric != null) statisticsLibraryItems(animes, metric) else animes.filter { it.status == status },
            statusColors = statuses.associate { it.name to it.color },
            readingLabels = readingStatusLabels(statuses),
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StatusAnimeUiState(status = status, metric = metric),
    )
}

@Composable
fun StatusAnimeScreen(
    settings: AppearanceSettings,
    onBack: () -> Unit,
    onAnimeClick: (Long) -> Unit,
    viewModel: StatusAnimeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    StatusAnimeContent(state, settings, onBack, onAnimeClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatusAnimeContent(
    state: StatusAnimeUiState,
    settings: AppearanceSettings,
    onBack: () -> Unit,
    onAnimeClick: (Long) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(StatusCollectionSort.RECENT) }
    val filtered = remember(state.animes, query, sort) {
        filterStatusAnime(state.animes, query, sort)
    }
    val title = state.metric?.displayName ?: state.status.ifBlank { "未分类" }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title)
                        Text(
                            "${filtered.size} / ${state.animes.size} 部作品",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Back, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                singleLine = true,
                label = { Text("在 $title 中搜索") },
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(AppIcons.Close, contentDescription = "清空搜索")
                        }
                    }
                } else null,
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(StatusCollectionSort.entries, key = StatusCollectionSort::name) { option ->
                    FilterChip(
                        selected = sort == option,
                        onClick = { sort = option },
                        label = { Text(option.displayName) },
                    )
                }
            }
            AnimatedContent(
                targetState = filtered.isEmpty(),
                modifier = Modifier.weight(1f),
                transitionSpec = { motionFadeThroughSpec(settings.motionLevel, enterMillis = 180, exitMillis = 180) },
                label = "status_collection_content",
            ) { empty ->
                if (empty) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                AppIcons.Tracker,
                                contentDescription = null,
                                modifier = Modifier.size(52.dp),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                            Text(when {
                                state.animes.isNotEmpty() -> "没有匹配的作品"
                                state.metric != null -> "暂无收录的作品"
                                else -> "这个状态还没有作品"
                            })
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy((10 * settings.statisticsDensity.scale).dp),
                    ) {
                        items(filtered, key = AnimeEntity::id) { anime ->
                            val color = state.statusColors[anime.status]?.let(::Color) ?: MaterialTheme.colorScheme.primary
                            val label = if (anime.subjectType.isBookSubjectType()) state.readingLabels[anime.status] else null
                            StatusAnimeCard(anime, settings, color, label ?: anime.status.ifBlank { "未分类" }) {
                                onAnimeClick(anime.id)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusAnimeCard(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    statusColor: Color,
    statusLabel: String,
    onClick: () -> Unit,
) {
    val scale = settings.statisticsDensity.scale
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable(
            role = Role.Button,
            onClickLabel = "查看《${anime.title}》详情",
            onClick = onClick,
        ),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.padding((12 * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((12 * scale).dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = (70 * scale).dp, height = (100 * scale).dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (anime.coverUrl.isNullOrBlank()) {
                    Icon(AppIcons.Tracker, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
                } else {
                    AniMeowCoverImage(
                        model = anime.coverUrl,
                        contentDescription = null,
                        showPlaceholderLabel = false,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    anime.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                anime.originalTitle?.takeIf(String::isNotBlank)?.let {
                    Text(
                        it,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    maxItemsInEachRow = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.25f) 1 else 2,
                ) {
                    if (settings.showStatus) {
                        val surface = MaterialTheme.colorScheme.surface
                        val fill = if (settings.statusChipFilled)
                            com.animeow.app.ui.components.tintedStatusBackground(statusColor, surface) else surface
                        Text(
                            statusLabel,
                            modifier = Modifier.align(Alignment.CenterVertically)
                                .then(if (settings.statusChipFilled) Modifier.clip(CircleShape).background(fill)
                                    .padding(horizontal = 8.dp, vertical = 3.dp) else Modifier),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = remember(statusColor, fill) { readableAccent(statusColor, fill) },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (settings.showProgress) {
                        statisticsProgressLabel(anime)?.let { Text(it, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium) }
                    }
                }
                if (settings.showRating && (anime.rating != null || !anime.ratingGrade.isNullOrBlank())) {
                    val rating = normalizeAnimeRatingGrade(anime.ratingGrade) ?: formatAnimeRating(anime.rating)
                    com.animeow.app.ui.icons.RatingText(
                        rating,
                        ratingIcon = settings.ratingIconStyle,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Icon(
                AppIcons.Forward,
                contentDescription = "打开 ${anime.title}",
                tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

internal fun statisticsProgressLabel(anime: AnimeEntity): String? {
    val count = anime.watchedEpisodes.coerceAtLeast(0)
    val total = anime.totalEpisodes.takeIf { it > 0 }
    if (count == 0 && total == null) return null
    return "$count/${total ?: "?"} ${episodeUnitLabel(anime.subjectType)}"
}

internal fun filterStatusAnime(
    animes: List<AnimeEntity>,
    query: String,
    sort: StatusCollectionSort,
): List<AnimeEntity> {
    val keyword = query.trim()
    val statusTimes = if (sort == StatusCollectionSort.RECENT) animes.associate { it.id to it.statusOrderTime() } else emptyMap()
    return animes.asSequence()
        .filter {
            keyword.isEmpty() || it.title.contains(keyword, ignoreCase = true) ||
                it.originalTitle?.contains(keyword, ignoreCase = true) == true
        }
        .let { sequence ->
            when (sort) {
                StatusCollectionSort.RECENT -> sequence.sortedWith(
                    compareByDescending<AnimeEntity> { statusTimes.getValue(it.id) }.thenByDescending { it.id },
                )
                StatusCollectionSort.TITLE -> sequence.sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
                StatusCollectionSort.RATING -> sequence.sortedByDescending { animeRatingSortValue(it) ?: -1 }
                StatusCollectionSort.PROGRESS -> sequence.sortedWith(
                    compareByDescending<AnimeEntity> {
                        if (it.totalEpisodes > 0) it.watchedEpisodes.coerceIn(0, it.totalEpisodes).toDouble() / it.totalEpisodes
                        else null
                    }.thenByDescending { if (it.totalEpisodes <= 0) it.watchedEpisodes else 0 },
                )
            }
        }
        .toList()
}
