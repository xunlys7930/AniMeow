package com.animeow.app.ui.statistics

import com.animeow.app.ui.icons.AppIcons

import com.animeow.app.ui.navigation.LocalFloatingNavigationInset

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.animeow.app.ui.visual.LocalVisual
import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.VisualScroll
import com.animeow.app.ui.visual.visual
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.ui.preferences.AppearanceViewModel
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.components.motionAnimateContentSize
import com.animeow.app.ui.components.motionAnimateItem
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.StatisticsModule
import com.animeow.app.ui.theme.StatisticsPreset
import com.animeow.app.ui.theme.StatisticsChartStyle
import com.animeow.app.ui.theme.StatisticsLayoutStyle
import com.animeow.app.ui.theme.StatisticsMetric
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatisticsScreen(
    onBack: () -> Unit,
    showBack: Boolean = true,
    topBarContainerColor: Color = Color.Transparent,
    onSearchRequested: () -> Unit = {},
    onAnalysisRequested: () -> Unit,
    onTagIndexRequested: () -> Unit,
    onLibrarySelected: (StatisticsMetric) -> Unit,
    onStatusSelected: (String) -> Unit,
    onTagSelected: (Long) -> Unit,
    viewModel: StatisticsViewModel = viewModel(),
    appearanceViewModel: AppearanceViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { viewModel.refreshDate() }
    val visual = LocalVisual.current
    val savedSettings by appearanceViewModel.settings.collectAsStateWithLifecycle()
    val settings = visual?.draft?.appearance ?: savedSettings
    var showCustomization by remember { mutableStateOf(false) }
    val modules = settings.statisticsModuleOrder.filterNot(settings.hiddenStatisticsModules::contains)
    val listState = rememberLazyListState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("统计") },
                navigationIcon = {
                    if (showBack) {
                        IconButton(onClick = onBack) {
                            Icon(AppIcons.Back, contentDescription = "返回")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onSearchRequested) {
                        Icon(AppIcons.Search, contentDescription = "全局搜索")
                    }
                    IconButton(onClick = { showCustomization = true }) {
                        Icon(AppIcons.Tune, contentDescription = "自定义统计模块")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = topBarContainerColor,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { padding ->
        if (state.totalAnime == 0) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(AppIcons.Statistics, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("你的追番时光，值得记录", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text("添加作品并记录观看进度后，就能在这里看到时长、评分和喜爱的题材。", textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            VisualScroll(listState)
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = maxOf(32.dp, LocalFloatingNavigationInset.current + 20.dp)),
                verticalArrangement = Arrangement.spacedBy((12 * settings.statisticsDensity.scale).dp),
            ) {
                items(modules, key = StatisticsModule::storageKey) { module ->
                    Box(motionAnimateItem().visual(Part.STATISTICS_MODULES)) {
                        CompositionLocalProvider(
                            LocalStatisticsDensity provides settings.statisticsDensity,
                            LocalStatisticsLayoutStyle provides settings.statisticsLayoutStyle,
                        ) {
                            when (module) {
                                StatisticsModule.OVERVIEW -> OverviewModule(
                                    state = state,
                                    hiddenMetrics = settings.hiddenStatisticsMetrics,
                                    onLibrarySelected = onLibrarySelected,
                                )
                                StatisticsModule.STATUS -> when (settings.statisticsStatusChart) {
                                    StatisticsChartStyle.DONUT -> StatusModule(
                                        "状态分布",
                                        state.statusCounts,
                                        onItemClick = { item -> item.filterValue?.let(onStatusSelected) },
                                    )
                                    StatisticsChartStyle.RANKED -> BarModule(
                                        "状态分布",
                                        state.statusCounts,
                                        onItemClick = { item -> item.filterValue?.let(onStatusSelected) },
                                    )
                                }
                                StatisticsModule.RATING -> RatingDistribution(state.ratingCounts)
                                StatisticsModule.TAGS -> TagDistribution(
                                    state.tagCounts, settings.statisticsTagChart, onTagIndexRequested, onTagSelected,
                                )
                                StatisticsModule.ADAPTATION -> StatusModule(
                                    title = "改编类型",
                                    items = state.adaptationTypeCounts,
                                )
                                StatisticsModule.GENRE -> StatusModule(
                                    title = "题材分布",
                                    items = state.genreCounts,
                                )
                                StatisticsModule.YEAR -> BarModule(
                                    title = "年份分布",
                                    items = state.yearCounts,
                                )
                                StatisticsModule.ACTIVITY -> ActivityModule(state.monthlyActivity, state.activityByMonth)
                                StatisticsModule.ANALYSIS -> AnalysisModule(onAnalysisRequested)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomization) {
        StatisticsCustomizationSheet(
            settings = settings,
            onOrderChanged = appearanceViewModel::setStatisticsModuleOrder,
            onHiddenChanged = appearanceViewModel::setHiddenStatisticsModules,
            onPresetSelected = appearanceViewModel::applyStatisticsPreset,
            onDensitySelected = appearanceViewModel::setStatisticsDensity,
            onStatusChartSelected = appearanceViewModel::setStatisticsStatusChart,
            onTagChartSelected = appearanceViewModel::setStatisticsTagChart,
            onLayoutStyleSelected = appearanceViewModel::setStatisticsLayoutStyle,
            onHiddenMetricsChanged = appearanceViewModel::setHiddenStatisticsMetrics,
            onVisualEdit = if (visual != null) ({ showCustomization = false; visual.open() }) else null,
            onDismiss = { showCustomization = false },
        )
    }
}

@Composable
private fun AnalysisModule(onOpen: () -> Unit) {
    if (LocalStatisticsLayoutStyle.current == StatisticsLayoutStyle.DASHBOARD) {
        ModuleCard("AI 看番风格") {
            AnalysisModuleContent(onOpen)
        }
        return
    }
    val scale = LocalStatisticsDensity.current.scale
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Box(modifier = Modifier.padding((16 * scale).dp)) { AnalysisModuleContent(onOpen) }
    }
}

@Composable
private fun AnalysisModuleContent(onOpen: () -> Unit) {
    val scale = LocalStatisticsDensity.current.scale
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((12 * scale).dp),
    ) {
        Icon(AppIcons.Sparkles, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
        Column(Modifier.weight(1f)) {
            Text("生成你的口味画像", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("用汇总统计分析偏好，也可接入自己的模型。", style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = onOpen) { Text("分析") }
    }
}

private data class OverviewMetricValue(
    val metric: StatisticsMetric,
    val label: String,
    val value: String,
)

private fun overviewMetricValues(state: StatisticsUiState): List<OverviewMetricValue> = listOf(
    OverviewMetricValue(StatisticsMetric.TOTAL, "总收录", state.totalAnime.toString()),
    OverviewMetricValue(StatisticsMetric.ANIME, "动画", state.animeCount.toString()),
    OverviewMetricValue(StatisticsMetric.BOOK, "书籍", state.bookCount.toString()),
    OverviewMetricValue(StatisticsMetric.LIVE_ACTION, "真人影视", state.liveActionCount.toString()),
    OverviewMetricValue(StatisticsMetric.WATCHED_EPISODES, "动画已看集数", state.watchedEpisodes.toString()),
    OverviewMetricValue(StatisticsMetric.WATCH_HOURS, "动画估算时长", formatEstimatedWatchTime(state.watchMinutes)),
    OverviewMetricValue(StatisticsMetric.STREAK, "连续打卡", "${state.currentStreakDays} 天"),
    OverviewMetricValue(
        StatisticsMetric.AVERAGE_RATING,
        "平均评分",
        state.averageRating?.let { "%.1f / 10".format(it) } ?: "暂无评分",
    ),
)

@Composable
internal fun OverviewModule(
    state: StatisticsUiState,
    hiddenMetrics: Set<StatisticsMetric>,
    onLibrarySelected: (StatisticsMetric) -> Unit,
    layout: StatisticsLayoutStyle = LocalStatisticsLayoutStyle.current,
) {
    val metrics = overviewMetricValues(state).filterNot { it.metric in hiddenMetrics }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (layout) {
            StatisticsLayoutStyle.CLASSIC -> ClassicOverviewModule(metrics, onLibrarySelected)
            StatisticsLayoutStyle.DASHBOARD -> DashboardOverviewModule(metrics, onLibrarySelected)
        }
        if (metrics.any { it.metric == StatisticsMetric.TOTAL }) {
            Text(
                "总收录包含动画、书籍和真人影视，游戏与音声另计。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.repeatEpisodes > 0 && metrics.any { it.metric == StatisticsMetric.TOTAL }) {
            Text("重看打卡 ${state.repeatEpisodes} 集 · 完整重看 ${state.repeatCompletions} 轮，不重复计入收录和首刷估算时长。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (metrics.any { it.metric == StatisticsMetric.WATCH_HOURS }) {
            Text(
                "动画已看集优先使用分集时长，未填写时按每集 24 分钟估算。书籍保留作品、评分与记录活动统计，不折算动画时长。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ClassicOverviewModule(
    metrics: List<OverviewMetricValue>,
    onLibrarySelected: (StatisticsMetric) -> Unit,
) {
    val density = LocalStatisticsDensity.current
    val scale = density.scale
    val averageRating = metrics.firstOrNull { it.metric == StatisticsMetric.AVERAGE_RATING }
    val tileMetrics = metrics.filterNot { it.metric == StatisticsMetric.AVERAGE_RATING }
    Column(verticalArrangement = Arrangement.spacedBy((10 * scale).dp)) {
        if (metrics.isEmpty()) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "概览数据已全部隐藏，可从右上角重新选择。",
                    modifier = Modifier.padding((16 * scale).dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }
        tileMetrics.chunked(2).forEach { rowMetrics ->
            if (rowMetrics.size == 1) {
                MetricCard(rowMetrics[0], onLibrarySelected, Modifier.fillMaxWidth())
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((10 * scale).dp),
                ) {
                    rowMetrics.forEach { metric ->
                        MetricCard(metric, onLibrarySelected, Modifier.weight(1f))
                    }
                }
            }
        }
        averageRating?.let { metric ->
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Row(modifier = Modifier.padding((16 * scale).dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(metric.label, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(metric.value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun DashboardOverviewModule(
    metrics: List<OverviewMetricValue>,
    onLibrarySelected: (StatisticsMetric) -> Unit,
) {
    val density = LocalStatisticsDensity.current
    val scale = density.scale
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape((28 * density.itemScale).dp))
            .background(
                brush = Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.88f),
                    ),
                ),
            )
            .padding((18 * scale).dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((10 * scale).dp),
            ) {
                Box(
                    modifier = Modifier
                        .size((42 * density.itemScale).dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.68f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Statistics, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text("我的追番档案", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "只展示你真正关心的数据",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (metrics.isEmpty()) {
                Text(
                    "概览数据已全部隐藏，可从右上角重新选择。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                metrics.chunked(3).forEach { rowMetrics ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy((8 * scale).dp),
                    ) {
                        rowMetrics.forEach { metric ->
                            DashboardMetricCell(metric, onLibrarySelected, Modifier.weight(1f))
                        }
                        repeat(3 - rowMetrics.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.metricAction(metric: OverviewMetricValue, onSelected: (StatisticsMetric) -> Unit): Modifier =
    if (metric.metric in statisticsLibraryTypes) {
        animatedPressClick(onClickLabel = "查看${metric.label}明细") { onSelected(metric.metric) }
    } else this

@Composable
private fun MetricLabel(metric: OverviewMetricValue) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(metric.label, modifier = Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (metric.metric in statisticsLibraryTypes) {
            Icon(AppIcons.Forward, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun DashboardMetricCell(
    metric: OverviewMetricValue,
    onLibrarySelected: (StatisticsMetric) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale = LocalStatisticsDensity.current.scale
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
            .metricAction(metric, onLibrarySelected)
            .padding(horizontal = (9 * scale).dp, vertical = (11 * scale).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            metric.value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.labelSmall) {
            MetricLabel(metric)
        }
    }
}

@Composable
private fun MetricCard(
    metric: OverviewMetricValue,
    onLibrarySelected: (StatisticsMetric) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalStatisticsDensity.current.scale
    ElevatedCard(modifier = modifier.metricAction(metric, onLibrarySelected)) {
        Column(modifier = Modifier.padding((16 * density).dp)) {
            Text(metric.value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            MetricLabel(metric)
        }
    }
}

@Composable
internal fun RatingDistribution(items: List<NamedCount>) {
    BarModule("评分分布", items, note = "${items.sumOf(NamedCount::count)} 部作品已评分，未评分作品不计入均分和分布。")
}

@Composable
internal fun TagDistribution(
    items: List<NamedCount>,
    style: StatisticsChartStyle,
    onTagIndexRequested: () -> Unit,
    onTagSelected: (Long) -> Unit,
) {
    val top = items.take(10)
    val note = "最多展示前 10 个标签，同一作品可计入多个标签。"
    val select: (NamedCount) -> Unit = { item -> item.id?.let(onTagSelected) }
    when (style) {
        StatisticsChartStyle.DONUT -> StatusModule(
            "标签偏好", top, "查看全部", onTagIndexRequested, select,
            note = note + "环形占比按所示标签的命中次数计算。",
        )
        StatisticsChartStyle.RANKED -> BarModule(
            "标签偏好", top, "查看全部", onTagIndexRequested, select, note = note,
        )
    }
}

@Composable
private fun Modifier.statisticsDrilldown(item: NamedCount, onClick: (NamedCount) -> Unit): Modifier =
    heightIn(min = 48.dp).animatedPressClick(onClickLabel = "查看${item.name}作品") { onClick(item) }

@Composable
private fun StatusModule(
    title: String,
    items: List<NamedCount>,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onItemClick: ((NamedCount) -> Unit)? = null,
    note: String? = null,
) {
    val density = LocalStatisticsDensity.current
    val scale = density.scale
    ModuleCard(title, actionLabel, onAction, note) {
        if (items.isEmpty()) {
            Text("暂无${title}数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@ModuleCard
        }
        val legend: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy((4 * scale).dp)) {
                items.forEachIndexed { index, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .then(
                                if (onItemClick != null) Modifier.statisticsDrilldown(item, onItemClick)
                                else Modifier,
                            )
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(item.color?.let(::Color) ?: STAT_COLORS[index % STAT_COLORS.size]),
                        )
                        Text(item.name, modifier = Modifier.weight(1f).padding(start = 7.dp))
                        Text(item.count.toString(), fontWeight = FontWeight.SemiBold)
                        if (onItemClick != null) {
                            Icon(
                                AppIcons.Forward,
                                contentDescription = null,
                                modifier = Modifier.padding(start = 4.dp).size(16.dp),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val diameter = minOf((150 * density.itemScale).dp, maxWidth)
            val gap = (18 * scale).dp
            val fontScale = LocalDensity.current.fontScale
            val legendWidth = (48 + 104 * fontScale).dp
            if (maxWidth < diameter + gap + legendWidth) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    DonutChart(items, Modifier.size(diameter))
                    legend(Modifier.fillMaxWidth())
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    DonutChart(items, Modifier.size(diameter))
                    legend(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DonutChart(items: List<NamedCount>, modifier: Modifier = Modifier) {
    val chart = rememberStatisticsChart(items, durationMillis = 480, donut = true)
    Canvas(modifier = modifier) {
        var start = -90f
        val total = chart.totalWeight()
        if (total <= 0f) return@Canvas
        items.forEachIndexed { index, item ->
            val rawSweep = chart.weight(index) / total * 360f
            val sweep = rawSweep * chart.reveal
            if (sweep > 0.05f) {
                drawArc(
                    color = item.color?.let(::Color) ?: STAT_COLORS[index % STAT_COLORS.size],
                    alpha = chart.alpha,
                    startAngle = start,
                    sweepAngle = (sweep - 2f).coerceAtLeast(0.5f),
                    useCenter = false,
                    topLeft = Offset(10.dp.toPx(), 10.dp.toPx()),
                    size = Size(size.width - 20.dp.toPx(), size.height - 20.dp.toPx()),
                    style = Stroke(width = 22.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            start += rawSweep
        }
    }
}

@Composable
private fun BarModule(
    title: String,
    items: List<NamedCount>,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onItemClick: ((NamedCount) -> Unit)? = null,
    note: String? = null,
) {
    val scale = LocalStatisticsDensity.current.scale
    ModuleCard(title, actionLabel, onAction, note) {
        if (items.isEmpty() || items.all { it.count == 0 }) {
            Text("暂无${title}数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val chart = rememberStatisticsChart(items, durationMillis = 440)
            items.forEachIndexed { index, item ->
                val itemColor = item.color?.let(::Color) ?: MaterialTheme.colorScheme.primary
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .then(
                            if (onItemClick != null) Modifier.statisticsDrilldown(item, onItemClick)
                            else Modifier,
                        )
                        .padding(horizontal = (4 * scale).dp, vertical = (4 * scale).dp),
                    verticalArrangement = Arrangement.spacedBy((3 * scale).dp),
                ) {
                    Row {
                        Text(item.name, modifier = Modifier.weight(1f))
                        Text(item.count.toString(), fontWeight = FontWeight.SemiBold)
                        if (onItemClick != null) {
                            Icon(
                                AppIcons.Forward,
                                contentDescription = null,
                                modifier = Modifier.padding(start = 4.dp).size(16.dp),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .drawBehind {
                                val width = size.width * chart.fraction(index)
                                if (width <= 0f) return@drawBehind
                                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
                                drawRoundRect(
                                    color = itemColor,
                                    topLeft = Offset(left, 0f),
                                    size = Size(width, size.height),
                                    cornerRadius = CornerRadius(size.height / 2),
                                    alpha = chart.alpha,
                                )
                            },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ActivityModule(
    items: List<NamedCount>,
    activityByMonth: Map<String, List<MonthlyWorkActivity>> = emptyMap(),
) {
    val density = LocalStatisticsDensity.current
    val color = MaterialTheme.colorScheme.secondary
    var selectedMonth by rememberSaveable { mutableStateOf<String?>(null) }
    val note = if (activityByMonth.isEmpty()) null else "点按有记录的月份查看作品明细。重看按逐集记录计入。"
    ModuleCard("近 12 个月记录活动", note = note) {
        if (items.none { it.count > 0 }) {
            Text("这段时间还没有打卡或重看记录。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@ModuleCard
        }
        val chart = rememberStatisticsChart(items, durationMillis = 460)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Keep each month tappable and all rows on the same scale, even with enlarged text.
            val digits = items.maxOf { it.count.toString().length }
            val cellWidth = maxOf(48.dp, (8 + maxOf(4, digits) * 8 * LocalDensity.current.fontScale).dp)
            val columns = listOf(12, 6, 4, 3, 2, 1).first { it == 1 || cellWidth * it <= maxWidth }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (start in items.indices step columns) {
                    Row(Modifier.fillMaxWidth()) {
                        for (index in start until minOf(start + columns, items.size)) {
                            val item = items[index]
                            val month = item.filterValue
                            val label = if (month == null) item.name else "${month.take(4)}年${item.name}"
                            val action = if (month != null && !activityByMonth[month].isNullOrEmpty()) {
                                Modifier.clip(MaterialTheme.shapes.small)
                                    .animatedPressClick(onClickLabel = "查看当月明细") { selectedMonth = month }
                            } else Modifier
                            Column(
                                modifier = Modifier.weight(1f).then(action).clearAndSetSemantics {
                                    contentDescription = "$label，${item.count} 条记录"
                                },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    item.count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.count > 0) color else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Box(
                                    Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                                        .height(((if (columns >= 12) 106 else 64) * density.itemScale).dp)
                                        .drawBehind {
                                            val height = size.height * chart.fraction(index)
                                            if (height <= 0f) return@drawBehind
                                            drawRoundRect(
                                                color = color,
                                                topLeft = Offset(0f, size.height - height),
                                                size = Size(size.width, height),
                                                cornerRadius = CornerRadius(minOf(6.dp.toPx(), size.width / 2f, height / 2f)),
                                                alpha = chart.alpha,
                                            )
                                        },
                                )
                                Text(item.name, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
    val selected = items.firstOrNull { it.filterValue != null && it.filterValue == selectedMonth }
    val details = selectedMonth?.let(activityByMonth::get)
    if (selected != null && !details.isNullOrEmpty()) {
        ActivityDetails(selected, details) { selectedMonth = null }
    } else if (selectedMonth != null) {
        LaunchedEffect(selectedMonth) { selectedMonth = null }
    }
}

@Composable
private fun ActivityDetails(month: NamedCount, works: List<MonthlyWorkActivity>, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("${month.filterValue?.take(4)}年${month.name}记录") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text("${works.size} 部作品 · ${month.count} 条记录", color = MaterialTheme.colorScheme.primary)
                }
                items(works, key = MonthlyWorkActivity::animeId) { work ->
                    Column {
                        Text(work.title, style = MaterialTheme.typography.titleSmall)
                        val repeats = if (work.repeatCount > 0) "，其中重看 ${work.repeatCount} 条" else ""
                        Text("${work.count} 条记录$repeats", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } },
    )
}

@Composable
private fun ModuleCard(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalStatisticsDensity.current.scale
    val dashboard = LocalStatisticsLayoutStyle.current == StatisticsLayoutStyle.DASHBOARD
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().then(
            if (LocalMotionLevel.current == MotionLevel.FULL) Modifier.motionAnimateContentSize() else Modifier,
        ),
        shape = if (dashboard) RoundedCornerShape(24.dp) else MaterialTheme.shapes.medium,
        colors = if (dashboard) {
            CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            )
        } else {
            CardDefaults.elevatedCardColors()
        },
    ) {
        Column(
            modifier = Modifier.padding((16 * density).dp),
            verticalArrangement = Arrangement.spacedBy((10 * density).dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dashboard) {
                    Icon(
                        AppIcons.StarFilled,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 8.dp).size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (actionLabel != null && onAction != null) {
                    TextButton(onClick = onAction) { Text(actionLabel) }
                }
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

private val LocalStatisticsDensity = staticCompositionLocalOf { ContentDensity.COMFORTABLE }
private val LocalStatisticsLayoutStyle = staticCompositionLocalOf { StatisticsLayoutStyle.CLASSIC }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatisticsCustomizationSheet(
    settings: AppearanceSettings,
    onOrderChanged: (List<StatisticsModule>) -> Unit,
    onHiddenChanged: (Set<StatisticsModule>) -> Unit,
    onPresetSelected: (StatisticsPreset) -> Unit,
    onDensitySelected: (ContentDensity) -> Unit,
    onStatusChartSelected: (StatisticsChartStyle) -> Unit,
    onTagChartSelected: (StatisticsChartStyle) -> Unit,
    onLayoutStyleSelected: (StatisticsLayoutStyle) -> Unit,
    onHiddenMetricsChanged: (Set<StatisticsMetric>) -> Unit,
    onVisualEdit: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val order = remember {
        mutableStateListOf<StatisticsModule>().apply { addAll(settings.statisticsModuleOrder) }
    }
    LaunchedEffect(settings.statisticsModuleOrder) {
        if (order.toList() != settings.statisticsModuleOrder) {
            order.clear()
            order.addAll(settings.statisticsModuleOrder)
        }
    }
    StableModalBottomSheet(onDismissRequest = onDismiss, sheetGesturesEnabled = false) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("统计页定制", style = MaterialTheme.typography.headlineSmall)
                if (onVisualEdit != null) {
                    TextButton(onClick = onVisualEdit) { Text("实景编辑") }
                }
            }
            Text(
                "布局、概览数据、模块与图表都可独立选择；修改后会立即应用并自动保存。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("统计布局", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(StatisticsLayoutStyle.entries) { style ->
                    FilterChip(
                        selected = settings.statisticsLayoutStyle == style,
                        onClick = { onLayoutStyleSelected(style) },
                        label = { Text(style.displayName) },
                    )
                }
            }
            Text(
                settings.statisticsLayoutStyle.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("页面预设", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(StatisticsPreset.entries.filterNot { it == StatisticsPreset.CUSTOM }) { preset ->
                    FilterChip(
                        selected = settings.statisticsPreset == preset,
                        onClick = { onPresetSelected(preset) },
                        label = { Text(preset.displayName) },
                    )
                }
            }
            Text("页面密度", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ContentDensity.entries) { density ->
                    FilterChip(
                        selected = settings.statisticsDensity == density,
                        onClick = { onDensitySelected(density) },
                        label = { Text(density.displayName) },
                    )
                }
            }
            Text(
                settings.statisticsDensity.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("概览数据", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "每项都可以单独显示或隐藏；连续打卡默认关闭，平均评分等数据也可按需关闭。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StatisticsMetric.entries.forEach { metric ->
                val visible = metric !in settings.hiddenStatisticsMetrics
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(metric.displayName, fontWeight = FontWeight.SemiBold)
                        Text(
                            metric.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = visible,
                        onCheckedChange = { show ->
                            onHiddenMetricsChanged(
                                if (show) settings.hiddenStatisticsMetrics - metric
                                else settings.hiddenStatisticsMetrics + metric,
                            )
                        },
                    )
                }
            }
            Text("状态分布", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(StatisticsChartStyle.entries) { style ->
                    FilterChip(
                        selected = settings.statisticsStatusChart == style,
                        onClick = { onStatusChartSelected(style) },
                        label = { Text(style.displayName) },
                    )
                }
            }
            Text("标签偏好", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(StatisticsChartStyle.entries) { style ->
                    FilterChip(
                        selected = settings.statisticsTagChart == style,
                        onClick = { onTagChartSelected(style) },
                        label = { Text(style.displayName) },
                    )
                }
            }
            Text("模块顺序与显隐", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            order.forEach { module ->
                var dragOffset by remember(module) { mutableFloatStateOf(0f) }
                val visible = module !in settings.hiddenStatisticsModules
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer(translationY = dragOffset)
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .pointerInput(module, order.toList()) {
                            val threshold = 44.dp.toPx()
                            detectDragGesturesAfterLongPress(
                                onDragEnd = { dragOffset = 0f },
                                onDragCancel = { dragOffset = 0f },
                            ) { change, amount ->
                                change.consume()
                                dragOffset += amount.y
                                val index = order.indexOf(module)
                                if (dragOffset > threshold && index < order.lastIndex) {
                                    order.removeAt(index)
                                    order.add(index + 1, module)
                                    dragOffset = 0f
                                    onOrderChanged(order.toList())
                                } else if (dragOffset < -threshold && index > 0) {
                                    order.removeAt(index)
                                    order.add(index - 1, module)
                                    dragOffset = 0f
                                    onOrderChanged(order.toList())
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Drag, contentDescription = "拖动排序")
                    Text(module.displayName, modifier = Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = visible,
                        enabled = !visible || settings.hiddenStatisticsModules.size < StatisticsModule.entries.size - 1,
                        onCheckedChange = { show ->
                            onHiddenChanged(
                                if (show) settings.hiddenStatisticsModules - module
                                else settings.hiddenStatisticsModules + module,
                            )
                        },
                    )
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("完成") }
        }
    }
}

private val STAT_COLORS = listOf(
    Color(0xFF3482FF),
    Color(0xFF8A4FD0),
    Color(0xFF3E9B55),
    Color(0xFFF08A24),
    Color(0xFFE4568F),
    Color(0xFF00A2A5),
)
