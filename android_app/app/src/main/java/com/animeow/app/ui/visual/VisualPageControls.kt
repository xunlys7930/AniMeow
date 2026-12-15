package com.animeow.app.ui.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.animeow.app.data.games.GameLayout
import com.animeow.app.data.preferences.BentoCollectionLayout
import com.animeow.app.data.preferences.CardProgressPlacement
import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.FieldStyle
import com.animeow.app.data.preferences.SeriesHeroElement
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.data.preferences.shows
import com.animeow.app.data.preferences.withModuleVisible
import com.animeow.app.ui.components.HsvColorPickerDialog
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.glyph
import com.animeow.app.ui.navigation.AppDestination
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CalendarLayoutPreset
import com.animeow.app.ui.theme.CharacterImageAlignment
import com.animeow.app.ui.theme.CharacterLayout
import com.animeow.app.ui.theme.CommunityGroupView
import com.animeow.app.ui.theme.CommunityStyle
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.CoverAspectRatio
import com.animeow.app.ui.theme.CoverBadgeStyle
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.DetailCardStyle
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.theme.DetailProgressMode
import com.animeow.app.ui.theme.NavigationBarStyle
import com.animeow.app.ui.theme.NavigationLabelMode
import com.animeow.app.ui.theme.ProfileSearchStyle
import com.animeow.app.ui.theme.RatingBadgeColorStyle
import com.animeow.app.ui.theme.RatingIconStyle
import com.animeow.app.ui.theme.StatisticsChartStyle
import com.animeow.app.ui.theme.StatisticsLayoutStyle
import com.animeow.app.ui.theme.StatisticsPreset
import com.animeow.app.ui.theme.canSetNavigationDestinationVisible
import com.animeow.app.ui.theme.densityFor
import com.animeow.app.ui.theme.isNavigationDestinationVisible
import com.animeow.app.ui.theme.withNavigationDestinationVisible
import kotlin.math.roundToInt

internal fun subjectLabelOf(subject: String): String? = when (subject) {
    "anime" -> "动画"
    "book" -> "书籍"
    "live_action" -> "真人影视"
    "series" -> "合集"
    "game" -> "游戏"
    "audio" -> "音声"
    else -> null
}

@Composable
internal fun PageControls(editor: VisualController, history: History) {
    val d = history.current
    val a = d.appearance
    val t = d.tracker
    fun apply(appearance: AppearanceSettings = a, tracker: TrackerSettings = t) =
        history.change(VisualDraft(appearance, tracker))

    val page = editor.page
    when (page) {
        VisualPage.TRACKER -> {
            var trackerGroup by remember { mutableStateOf("grid") }
            VisualSubSectionBar(
                items = listOf(
                    VisualSubSectionItem("grid", "网格排版"),
                    VisualSubSectionItem("preset", "风格预设"),
                    VisualSubSectionItem("modules", "首页模块"),
                    VisualSubSectionItem("reset", "还原"),
                ),
                selectedId = trackerGroup,
                onSelect = { trackerGroup = it },
            )
            when (trackerGroup) {
                "grid" -> {
                    if (editor.onSelectCollectionTab != null) {
                        val tabs = listOf("all" to "总览", "anime" to "动画", "book" to "书籍", "live_action" to "真人影视")
                        VisualStrip {
                            tabs.forEach { (key, label) ->
                                FilterChip(
                                    selected = editor.collectionTab == key,
                                    onClick = { editor.onSelectCollectionTab?.invoke(key) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    VisualSectionCard(title = "首页与网格布局") {
                        VisualChipGroup(
                            label = "展示布局",
                            values = com.animeow.app.ui.theme.HomeLayout.entries,
                            current = a.homeLayout,
                            textOf = { it.displayName },
                        ) { apply(a.copy(homeLayout = it)) }

                        if (a.homeLayout == com.animeow.app.ui.theme.HomeLayout.BENTO) {
                            VisualChipGroup(
                                label = "卡片样式（各布局独立保存）",
                                values = BentoCollectionLayout.entries,
                                current = t.bentoCollectionLayout,
                                textOf = { it.displayName },
                            ) { history.change(d.selectLayout(it, history.start)) }
                        }

                        VisualSliderRow(
                            label = "每行数量",
                            value = a.gridColumns,
                            valueText = "${a.gridColumns} 列",
                            min = 2,
                            max = 6,
                            onChange = { apply(a.copy(gridColumns = it)) },
                        )
                        GapControl(t) { apply(tracker = it) }
                        DensityControl(a, page.densityKey) { apply(it) }
                    }
                }
                "preset" -> {
                    VisualPresetStrip(history)
                    ProfileChoices(history)
                }
                "modules" -> {
                    VisualSectionCard(
                        title = "首页模块显隐与顺序",
                        subtitle = "清空搜索与筛选后可查看首页模块",
                    ) {
                        VisualOrderList(
                            values = t.homeModuleOrder,
                            label = { it.label },
                            visible = { t.shows(it) },
                            onToggleVisible = { apply(tracker = t.withModuleVisible(it, !t.shows(it))) },
                            onReorder = { apply(tracker = t.copy(homeModuleOrder = it)) },
                        )
                    }
                }
                else -> {
                    VisualSectionCard(title = "还原设置") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ history.change(VisualDraft(AppearanceSettings(), TrackerSettings()).onto(d)) }) {
                                Text("恢复默认外观")
                            }
                            TextButton({ history.change(history.start) }) {
                                Text("恢复打开前样式")
                            }
                        }
                    }
                }
            }
        }

        VisualPage.SERIES_DETAIL -> {
            VisualSectionCard(title = "合集网格与封面") {
                VisualSliderRow(
                    label = "默认每行数量",
                    value = a.gridColumns.coerceIn(2, 5),
                    valueText = "${a.gridColumns.coerceIn(2, 5)} 列",
                    min = 2,
                    max = 5,
                    onChange = { apply(a.copy(gridColumns = it)) },
                )
                GapControl(t) { apply(tracker = it) }
                DensityControl(a, page.densityKey) { apply(it) }
                VisualChipGroup(
                    label = "封面比例",
                    values = CoverAspectRatio.entries,
                    current = a.coverAspectRatio,
                    textOf = { it.displayName },
                ) { apply(a.copy(coverAspectRatio = it)) }
                VisualSliderRow(
                    label = "封面圆角",
                    value = t.coverCornerDp.toInt(),
                    valueText = "${t.coverCornerDp.toInt()}",
                    min = 0,
                    max = 32,
                    step = 2,
                    onChange = { apply(tracker = t.copy(coverCornerDp = it.toFloat())) },
                )
            }
            ResetToOpenedButton(history)
        }

        VisualPage.SERIES_SHELF -> {
            VisualSectionCard(
                title = "系列书架排版",
                subtitle = "仅展示本页直接生效的排版项",
            ) {
                GapControl(t) { apply(tracker = it) }
                DensityControl(a, page.densityKey) { apply(it) }
                VisualSliderRow(
                    label = "封面圆角",
                    value = t.coverCornerDp.toInt(),
                    valueText = "${t.coverCornerDp.toInt()}",
                    min = 0,
                    max = 32,
                    step = 2,
                    onChange = { apply(tracker = t.copy(coverCornerDp = it.toFloat())) },
                )
            }
            ResetToOpenedButton(history)
        }

        VisualPage.GAME -> {
            VisualSectionCard(title = "游戏库布局") {
                VisualChipGroup(
                    label = "展示风格",
                    values = GameLayout.entries,
                    current = a.gameLayout,
                    textOf = { it.label },
                ) { apply(a.copy(gameLayout = it)) }
                VisualSliderRow(
                    label = "每行数量",
                    value = a.gameGridColumns,
                    valueText = "${a.gameGridColumns} 列",
                    min = 2,
                    max = 5,
                    onChange = { apply(a.copy(gameGridColumns = it)) },
                )
                DensityControl(a, page.densityKey) { apply(it) }
            }
            ResetToOpenedButton(history)
        }

        VisualPage.AUDIO -> {
            VisualSectionCard(
                title = "音声库页面布局",
                subtitle = "卡片内的封面、标题、状态与评分可切到“精调”单独调大小和位置",
            ) {
                DensityControl(a, page.densityKey) { apply(it) }
            }
            ResetToOpenedButton(history)
        }

        VisualPage.DETAIL -> {
            var detailGroup by remember { mutableStateOf("layout") }
            VisualSubSectionBar(
                items = listOf(
                    VisualSubSectionItem("layout", "页面排版"),
                    VisualSubSectionItem("modules", "详情模块"),
                ),
                selectedId = detailGroup,
                onSelect = { detailGroup = it },
            )
            if (detailGroup == "layout") {
                VisualSectionCard(title = "详情页排版") {
                    VisualChipGroup(
                        label = "页面风格",
                        values = DetailLayout.entries,
                        current = a.detailLayout,
                        textOf = { it.displayName },
                    ) { apply(a.copy(detailLayout = it)) }
                    VisualChipGroup(
                        label = "信息卡片",
                        values = DetailCardStyle.entries,
                        current = a.detailCardStyle,
                        textOf = { it.displayName },
                    ) { apply(a.copy(detailCardStyle = it)) }
                    VisualChipGroup(
                        label = "进度展示",
                        values = DetailProgressMode.entries,
                        current = a.detailProgressMode,
                        textOf = { it.displayName },
                    ) { apply(a.copy(detailProgressMode = it)) }
                    DensityControl(a, page.densityKey) { apply(it) }
                    VisualSwitchRow(
                        label = "显示助手入口",
                        checked = a.showAgentEntryInDetail,
                        onCheckedChange = { apply(a.copy(showAgentEntryInDetail = it)) },
                    )
                }
            } else {
                VisualSectionCard(title = "详情模块显隐与顺序") {
                    VisualOrderList(
                        values = a.detailModuleOrder,
                        label = { it.displayName },
                        visible = { it !in a.hiddenDetailModules },
                        onToggleVisible = { m ->
                            val next = if (m in a.hiddenDetailModules) a.hiddenDetailModules - m else a.hiddenDetailModules + m
                            apply(a.copy(hiddenDetailModules = next))
                        },
                        onReorder = { apply(a.copy(detailModuleOrder = it)) },
                    )
                }
            }
            ResetToOpenedButton(history)
        }

        VisualPage.CALENDAR -> {
            val activePreset = a.calendarLayoutPreset
            VisualSectionCard(title = "追番日历视图") {
                VisualChipGroup(
                    label = "视图模式",
                    values = CalendarLayoutPreset.entries,
                    current = activePreset,
                    textOf = { it.displayName },
                ) { preset ->
                    apply(a.copy(calendarLayoutPreset = preset))
                }
                DensityControl(a, page.densityKey) { apply(it) }
            }
            ResetToOpenedButton(history)
        }

        VisualPage.STATISTICS -> {
            var statsGroup by remember { mutableStateOf("chart") }
            VisualSubSectionBar(
                items = listOf(
                    VisualSubSectionItem("chart", "图表风格"),
                    VisualSubSectionItem("modules", "统计模块"),
                ),
                selectedId = statsGroup,
                onSelect = { statsGroup = it },
            )
            if (statsGroup == "chart") {
                VisualSectionCard(title = "统计图表与风格") {
                    VisualChipGroup(
                        label = "整体风格",
                        values = StatisticsLayoutStyle.entries,
                        current = a.statisticsLayoutStyle,
                        textOf = { it.displayName },
                    ) { apply(a.copy(statisticsLayoutStyle = it)) }
                    VisualChipGroup(
                        label = "统计侧重",
                        values = StatisticsPreset.entries,
                        current = a.statisticsPreset,
                        textOf = { it.displayName },
                    ) { apply(a.copy(statisticsPreset = it)) }
                    VisualChipGroup(
                        label = "排版宽松度",
                        values = ContentDensity.entries,
                        current = a.statisticsDensity,
                        textOf = { it.displayName },
                    ) { apply(a.copy(statisticsDensity = it)) }
                    VisualChipGroup(
                        label = "状态分布图",
                        values = StatisticsChartStyle.entries,
                        current = a.statisticsStatusChart,
                        textOf = { it.displayName },
                    ) { apply(a.copy(statisticsStatusChart = it)) }
                    VisualChipGroup(
                        label = "标签分布图",
                        values = StatisticsChartStyle.entries,
                        current = a.statisticsTagChart,
                        textOf = { it.displayName },
                    ) { apply(a.copy(statisticsTagChart = it)) }
                }
            } else {
                VisualSectionCard(title = "统计模块显隐与顺序") {
                    VisualOrderList(
                        values = a.statisticsModuleOrder,
                        label = { it.displayName },
                        visible = { it !in a.hiddenStatisticsModules },
                        onToggleVisible = { m ->
                            val next = if (m in a.hiddenStatisticsModules) a.hiddenStatisticsModules - m else a.hiddenStatisticsModules + m
                            apply(a.copy(hiddenStatisticsModules = next))
                        },
                        onReorder = { apply(a.copy(statisticsModuleOrder = it)) },
                    )
                }
            }
            ResetToOpenedButton(history)
        }

        VisualPage.CHARACTER -> {
            VisualSectionCard(title = "角色管理布局") {
                VisualChipGroup(
                    label = "卡片布局",
                    values = CharacterLayout.entries.filter { it != CharacterLayout.ADAPTIVE },
                    current = a.characterLayout,
                    textOf = { it.displayName },
                ) { apply(a.copy(characterLayout = it)) }
                VisualChipGroup(
                    label = "头像对齐",
                    values = CharacterImageAlignment.entries,
                    current = a.characterImageAlignment,
                    textOf = { it.displayName },
                ) { apply(a.copy(characterImageAlignment = it)) }
                VisualSwitchRow(
                    label = "显示角色资料",
                    checked = a.characterShowMetadata,
                    onCheckedChange = { apply(a.copy(characterShowMetadata = it)) },
                )
                VisualSwitchRow(
                    label = "显示角色评分",
                    checked = a.characterShowRating,
                    onCheckedChange = { apply(a.copy(characterShowRating = it)) },
                )
                DensityControl(a, page.densityKey) { apply(it) }
            }
            ResetToOpenedButton(history)
        }

        VisualPage.COMMUNITY -> {
            VisualSectionCard(title = "社区浏览布局") {
                VisualChipGroup(
                    label = "信息流样式",
                    values = CommunityStyle.entries,
                    current = a.communityStyle,
                    textOf = { it.displayName },
                ) { apply(a.copy(communityStyle = it)) }
                VisualChipGroup(
                    label = "群聊列表",
                    values = CommunityGroupView.entries,
                    current = a.communityGroupView,
                    textOf = { it.displayName },
                ) { apply(a.copy(communityGroupView = it)) }
                VisualChipGroup(
                    label = "排版宽松度",
                    values = ContentDensity.entries,
                    current = a.communityDensity,
                    textOf = { it.displayName },
                ) { apply(a.copy(communityDensity = it)) }
                VisualSwitchRow(
                    label = "显示群聊简介",
                    checked = a.communityShowDescription,
                    onCheckedChange = { apply(a.copy(communityShowDescription = it)) },
                )
                VisualSwitchRow(
                    label = "显示下载入口",
                    checked = a.communityShowDownloads,
                    onCheckedChange = { apply(a.copy(communityShowDownloads = it)) },
                )
            }
            ResetToOpenedButton(history)
        }

        VisualPage.DISCOVERY, VisualPage.PROFILE, VisualPage.READER -> {
            if (page == VisualPage.PROFILE) {
                var profileGroup by remember { mutableStateOf("typography") }
                VisualSubSectionBar(
                    items = listOf(
                        VisualSubSectionItem("typography", "排版字体"),
                        VisualSubSectionItem("profile", "个人中心"),
                    ),
                    selectedId = profileGroup,
                    onSelect = { profileGroup = it },
                )
                if (profileGroup == "typography") {
                    VisualSectionCard(title = "页面排版与全局字体") {
                        DensityControl(a, page.densityKey) { apply(it) }
                        VisualSliderRow(
                            label = "全局文字大小",
                            value = (a.fontScale * 100).roundToInt(),
                            valueText = "${(a.fontScale * 100).roundToInt()}%",
                            min = 80,
                            max = 140,
                            step = 5,
                            onChange = { apply(a.copy(fontScale = it / 100f)) },
                        )
                        VisualSliderRow(
                            label = "全局圆角幅度",
                            value = (a.cornerScale * 100).roundToInt(),
                            valueText = "${(a.cornerScale * 100).roundToInt()}%",
                            min = 60,
                            max = 140,
                            step = 10,
                            onChange = { apply(a.copy(cornerScale = it / 100f)) },
                        )
                    }
                } else {
                    VisualSectionCard(title = "个人中心元素") {
                        VisualChipGroup(
                            label = "搜索栏样式",
                            values = ProfileSearchStyle.entries,
                            current = a.profileSearchStyle,
                            textOf = { it.displayName },
                        ) { apply(a.copy(profileSearchStyle = it)) }
                        VisualSwitchRow(
                            label = "显示应用版本",
                            checked = a.showVersionInProfile,
                            onCheckedChange = { apply(a.copy(showVersionInProfile = it)) },
                        )
                        VisualSwitchRow(
                            label = "显示社区动态",
                            checked = a.showCommunityActivityInProfile,
                            onCheckedChange = { apply(a.copy(showCommunityActivityInProfile = it)) },
                        )
                        VisualSwitchRow(
                            label = "显示助手入口",
                            checked = a.showAgentEntryInProfile,
                            onCheckedChange = { apply(a.copy(showAgentEntryInProfile = it)) },
                        )
                    }
                }
            } else {
                VisualSectionCard(title = "页面排版与全局字体") {
                    DensityControl(a, page.densityKey) { apply(it) }
                    VisualSliderRow(
                        label = "全局文字大小",
                        value = (a.fontScale * 100).roundToInt(),
                        valueText = "${(a.fontScale * 100).roundToInt()}%",
                        min = 80,
                        max = 140,
                        step = 5,
                        onChange = { apply(a.copy(fontScale = it / 100f)) },
                    )
                    VisualSliderRow(
                        label = "全局圆角幅度",
                        value = (a.cornerScale * 100).roundToInt(),
                        valueText = "${(a.cornerScale * 100).roundToInt()}%",
                        min = 60,
                        max = 140,
                        step = 10,
                        onChange = { apply(a.copy(cornerScale = it / 100f)) },
                    )
                }
            }
            ResetToOpenedButton(history)
        }
    }
}

@Composable
internal fun ComponentControls(editor: VisualController, history: History) {
    val d = history.current
    val a = d.appearance
    val t = d.tracker
    val page = editor.page
    val selectableParts = remember(page, editor.hasNavBar, editor.selected.isSeriesCardPart) {
        val all = page.parts(editor.hasNavBar).filter { it != Part.PAGE }
        if (page == VisualPage.TRACKER) {
            if (editor.selected.isSeriesCardPart) {
                all.filter { it.isSeriesCardPart }
            } else {
                all.filterNot { it.isSeriesCardChild }
            }
        } else {
            all
        }
    }

    fun apply(appearance: AppearanceSettings = a, tracker: TrackerSettings = t) =
        history.change(VisualDraft(appearance, tracker))

    if (selectableParts.isNotEmpty()) {
        VisualElementPickerBar(
            parts = selectableParts,
            selected = editor.selected,
            isModified = { candidate ->
                if (candidate == Part.SERIES_HERO) {
                    val styles = CardStyles.decode(t.visualStyles)
                    SeriesHeroElement.entries.any { it.percent(styles) != 100 }
                } else VisualCapabilities.groupsFor(page, candidate).any { g ->
                    VisualCapabilities.hasGroupChanges(
                        page = page,
                        part = candidate,
                        group = g,
                        draft = d,
                        styleScope = editor.styleScope,
                        offsetScope = editor.activeOffsetScope,
                    )
                }
            },
            onSelect = editor::select,
        )
    }

    when (val part = editor.selected) {
        Part.PAGE -> {
            VisualSectionCard(
                title = "轻点画布上的元素",
                subtitle = "点击页面上的封面、标题、状态或底部导航，即可在此直接调整样式",
            ) {
                Button(onClick = { editor.activeTab = VisualPanelTab.LAYOUT }) {
                    Text("返回页面布局设置")
                }
            }
        }

        Part.NAV_BAR -> NavBarControls(history)

        Part.MODULES -> {
            VisualSectionCard(
                title = "首页模块显隐与顺序",
                subtitle = "关闭开关可隐藏对应模块，点击上下箭头调整顺序",
            ) {
                VisualOrderList(
                    values = t.homeModuleOrder,
                    label = { it.label },
                    visible = { t.shows(it) },
                    onToggleVisible = { apply(tracker = t.withModuleVisible(it, !t.shows(it))) },
                    onReorder = { apply(tracker = t.copy(homeModuleOrder = it)) },
                )
            }
        }

        Part.CARD -> {
            if (!page.supportsCardGap && !page.supportsStatusRatingToggles) {
                VisualSectionCard(title = "卡片布局", subtitle = "当前页面可在布局中调整排版，或选择标题、封面等元素单独微调。") {
                    Button(onClick = { editor.activeTab = VisualPanelTab.LAYOUT }) { Text("调整页面布局") }
                }
            } else VisualSectionCard(title = "单独作品卡片与间距") {
                if (page.supportsStatusRatingToggles) CollectionFillControl(FocusAttr.CARD_FILL_ALPHA, a, t, { apply(tracker = it) })
                if (page.supportsCardGap) {
                    GapControl(t) { apply(tracker = it) }
                }
                if (page.supportsStatusRatingToggles) VisualSliderRow(
                    label = "信息文字大小",
                    value = (t.infoScale * 100).toInt(),
                    valueText = "${(t.infoScale * 100).toInt()}%",
                    min = 75,
                    max = 135,
                    step = 5,
                    onChange = { apply(tracker = t.copy(infoScale = it / 100f)) },
                )
                if (page.supportsCardOrder) {
                    Text(
                        text = "信息排列顺序（适用于列表与大卡片）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    VisualOrderList(
                        values = a.cardInfoOrder,
                        label = { it.displayName },
                        onReorder = { apply(a.copy(cardInfoOrder = it)) },
                    )
                }
            }
        }

        Part.SERIES_CARD -> {
            if (page == VisualPage.TRACKER) VisualSectionCard(title = "作品与系列通用") {
                CollectionFillControl(FocusAttr.CARD_FILL_ALPHA, a, t, { apply(tracker = it) })
            }
            VisualSectionCard(
                title = "系列卡片专属外观",
                subtitle = "仅作用于收藏页系列卡片，独立于单独作品卡片",
            ) {
                Text(
                    text = "封面堆叠效果",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                VisualChipGroup(
                    values = com.animeow.app.data.preferences.SeriesCoverStackStyle.entries,
                    current = t.seriesCoverStackStyle,
                    textOf = { it.label },
                ) { apply(tracker = t.copy(seriesCoverStackStyle = it)) }
                VisualSwitchRow(label = "显示右上角快捷编辑按钮", checked = a.showSeriesEditButton) {
                    apply(a.copy(showSeriesEditButton = it))
                }
                if (page.supportsCardGap) {
                    GapControl(t) { apply(tracker = it) }
                }
            }
        }

        Part.SERIES_COVER -> {
            VisualSectionCard(
                title = "系列封面样式",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.SERIES_COVER) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("精修")
                    }
                },
            ) {
                Text(
                    text = "封面堆叠效果",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                VisualChipGroup(
                    values = com.animeow.app.data.preferences.SeriesCoverStackStyle.entries,
                    current = t.seriesCoverStackStyle,
                    textOf = { it.label },
                ) { apply(tracker = t.copy(seriesCoverStackStyle = it)) }
                val ratioOptions = listOf("" to "跟随卡片") + CoverAspectRatio.entries.map { it.storageKey to it.displayName }
                VisualChipGroup(
                    values = ratioOptions.map { it.first },
                    current = t.seriesCoverAspectRatio,
                    textOf = { k -> ratioOptions.firstOrNull { it.first == k }?.second ?: "跟随卡片" },
                ) { apply(tracker = t.copy(seriesCoverAspectRatio = it)) }
                val effectiveCorner = if (t.seriesCoverCornerDp >= 0f) t.seriesCoverCornerDp.toInt() else t.coverCornerDp.toInt()
                VisualSliderRow(
                    label = "系列封面圆角",
                    value = effectiveCorner,
                    valueText = if (t.seriesCoverCornerDp < 0f) "跟随默认" else "$effectiveCorner dp",
                    min = 0,
                    max = 28,
                    step = 2,
                    scrubId = "panel_series_cover_corner",
                    onChange = { apply(tracker = t.copy(seriesCoverCornerDp = it.toFloat())) },
                    onReset = if (t.seriesCoverCornerDp >= 0f) {
                        { apply(tracker = t.copy(seriesCoverCornerDp = -1f)) }
                    } else null,
                )
            }
        }

        Part.SERIES_TITLE -> {
            VisualSectionCard(
                title = "系列标题样式",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.SERIES_TITLE) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("精修")
                    }
                },
            ) {
                VisualSliderRow(
                    label = "系列标题字号",
                    value = t.seriesTitleSizeSp.takeIf { it > 0 } ?: 14,
                    valueText = if (t.seriesTitleSizeSp == 0) "跟随卡片" else "${t.seriesTitleSizeSp} sp",
                    min = 10,
                    max = 24,
                    scrubId = "panel_series_title_size",
                    onChange = { apply(tracker = t.copy(seriesTitleSizeSp = it)) },
                    onReset = if (t.seriesTitleSizeSp != 0) {
                        { apply(tracker = t.copy(seriesTitleSizeSp = 0)) }
                    } else null,
                )
                VisualChipGroup(
                    values = (0..3).toList(),
                    current = t.seriesTitleLines,
                    textOf = { if (it == 0) "跟随卡片" else "$it 行" },
                ) { apply(tracker = t.copy(seriesTitleLines = it)) }
            }
        }

        Part.SERIES_BADGE -> {
            VisualSectionCard(
                title = "系列角标",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.SERIES_BADGE) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("精修")
                    }
                },
            ) {
                VisualSwitchRow(label = "封面显示系列角标", checked = t.showCoverSeriesCount) {
                    apply(tracker = t.copy(showCoverSeriesCount = it))
                }
                VisualSwitchRow(label = "角标显示作品数", checked = t.showSeriesCount) {
                    apply(tracker = t.copy(showSeriesCount = it))
                }
            }
        }

        Part.SERIES_EDIT_BUTTON -> {
            VisualSectionCard(
                title = "系列快捷按钮",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.SERIES_EDIT_BUTTON) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("精修")
                    }
                },
            ) {
                VisualSwitchRow(label = "显示右上角快捷编辑", checked = a.showSeriesEditButton) {
                    apply(a.copy(showSeriesEditButton = it))
                }
                VisualSliderRow(
                    label = "按钮大小",
                    value = t.seriesQuickEditSizeDp,
                    valueText = "${t.seriesQuickEditSizeDp} dp",
                    min = 18,
                    max = 38,
                    step = 2,
                    scrubId = "panel_series_quick_edit_size",
                    onChange = { apply(tracker = t.copy(seriesQuickEditSizeDp = it)) },
                    onReset = if (t.seriesQuickEditSizeDp != TrackerSettings().seriesQuickEditSizeDp) {
                        { apply(tracker = t.copy(seriesQuickEditSizeDp = TrackerSettings().seriesQuickEditSizeDp)) }
                    } else null,
                )
                val alphaPct = (t.seriesQuickEditOpacity * 100).roundToInt()
                VisualSliderRow(
                    label = "底色不透明度",
                    value = alphaPct,
                    valueText = "$alphaPct%",
                    min = 20,
                    max = 100,
                    step = 5,
                    scrubId = "panel_series_quick_edit_opacity",
                    onChange = { apply(tracker = t.copy(seriesQuickEditOpacity = it / 100f)) },
                    onReset = if (t.seriesQuickEditOpacity != TrackerSettings().seriesQuickEditOpacity) {
                        { apply(tracker = t.copy(seriesQuickEditOpacity = TrackerSettings().seriesQuickEditOpacity)) }
                    } else null,
                )
            }
        }

        Part.SERIES_SUMMARY -> {
            VisualSectionCard(
                title = "系列底部摘要",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.SERIES_SUMMARY) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("精修")
                    }
                },
            ) {
                VisualSwitchRow(label = "显示作品类型", checked = t.showCoverSubjectType) {
                    apply(tracker = t.copy(showCoverSubjectType = it))
                }
                VisualSwitchRow(label = "显示更新星期", checked = t.showCoverUpdateWeekday) {
                    apply(tracker = t.copy(showCoverUpdateWeekday = it))
                }
            }
        }

        Part.COVER -> {
            VisualSectionCard(
                title = "封面样式",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.COVER) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("放大精修", style = MaterialTheme.typography.labelMedium)
                    }
                },
            ) {
                if (page.supportsCoverAspectRatio) {
                    VisualChipGroup(
                        label = "封面比例",
                        values = CoverAspectRatio.entries,
                        current = a.coverAspectRatio,
                        textOf = { it.displayName },
                    ) { apply(a.copy(coverAspectRatio = it)) }
                }
                if (page.supportsCoverCorner) {
                    VisualSliderRow(
                        label = "封面圆角",
                        value = t.coverCornerDp.toInt(),
                        valueText = "${t.coverCornerDp.toInt()} dp",
                        min = 0,
                        max = 32,
                        step = 2,
                        onChange = { apply(tracker = t.copy(coverCornerDp = it.toFloat())) },
                    )
                }
                if (page.supportsCoverEffects) {
                    VisualSliderRow(
                        label = "图片不透明度",
                        value = (t.coverImageOpacity * 100).toInt(),
                        valueText = "${(t.coverImageOpacity * 100).toInt()}%",
                        min = 35,
                        max = 100,
                        step = 5,
                        onChange = { apply(tracker = t.copy(coverImageOpacity = it / 100f)) },
                    )
                    VisualSliderRow(
                        label = "图片色彩饱和度",
                        value = (t.coverSaturation * 100).toInt(),
                        valueText = "${(t.coverSaturation * 100).toInt()}%",
                        min = 0,
                        max = 150,
                        step = 10,
                        onChange = { apply(tracker = t.copy(coverSaturation = it / 100f)) },
                    )
                }
                if (!page.supportsCoverCorner && !page.supportsCoverEffects) {
                    Text(
                        text = "${page.label}的封面位置、尺寸与透明度可在“精调”页中自由调整。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(onClick = { editor.activeTab = VisualPanelTab.FINE_TUNE }) {
                        Text("前往精调")
                    }
                }
            }
        }

        Part.TITLE -> {
            val title = d.styleByKey("title", editor.styleScope)
            val titleSizeSp = title.titleSizeSp ?: t.cardTitleSizeSp
            val titleLines = title.titleLines ?: t.cardTitleLines
            val titleWeight = title.titleWeight ?: t.cardTitleWeight
            VisualSectionCard(title = "标题排版") {
                if (page.supportsTitlePosition) {
                    VisualChipGroup(
                        label = "标题摆放（通用）",
                        values = CoverTitlePosition.entries,
                        current = if (a.showTitle) a.coverTitlePosition else CoverTitlePosition.HIDDEN,
                        textOf = { it.displayName },
                    ) {
                        apply(a.copy(coverTitlePosition = it, showTitle = it != CoverTitlePosition.HIDDEN))
                    }
                }
                if (page.supportsTitleTypography) {
                    VisualSliderRow(
                        label = "标题大小",
                        value = titleSizeSp.takeIf { it > 0 } ?: 14,
                        valueText = if (titleSizeSp == 0) "自动" else "${titleSizeSp} sp",
                        min = 10,
                        max = 32,
                        onChange = { history.change(d.titleTypography(editor.styleScope, size = it)) },
                        onReset = if (titleSizeSp != 0) {
                            { history.change(d.titleTypography(editor.styleScope, size = 0)) }
                        } else null,
                    )
                    VisualChipGroup(
                        label = "最多行数",
                        values = (0..5).toList(),
                        current = titleLines,
                        textOf = { if (it == 0) "自动" else "$it 行" },
                    ) { history.change(d.titleTypography(editor.styleScope, lines = it)) }
                    VisualChipGroup(
                        label = "字体粗细",
                        values = listOf(0, 400, 500, 700, 900),
                        current = titleWeight,
                        textOf = {
                            when (it) {
                                0 -> "默认"
                                400 -> "常规"
                                500 -> "中等"
                                700 -> "粗体"
                                else -> "特粗"
                            }
                        },
                    ) { history.change(d.titleTypography(editor.styleScope, weight = it)) }
                } else {
                    Text(
                        text = "${page.label}的标题可前往“精调”调整缩放、位置与颜色。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(onClick = { editor.activeTab = VisualPanelTab.FINE_TUNE }) {
                        Text("前往精调")
                    }
                }
            }
        }

        Part.PROGRESS -> {
            if (page.supportsProgressPlacement) {
                VisualSectionCard(title = "进度展示") {
                    VisualChipGroup(
                        label = "展示位置",
                        values = CardProgressPlacement.entries,
                        current = if (a.showProgress) t.progressPlacement else CardProgressPlacement.HIDDEN,
                        textOf = { it.displayName },
                    ) {
                        apply(
                            a.copy(showProgress = it != CardProgressPlacement.HIDDEN),
                            t.copy(progressPlacement = it, showCoverProgress = it != CardProgressPlacement.HIDDEN),
                        )
                    }
                    VisualSliderRow(
                        label = "进度条不透明度",
                        value = (t.coverProgressAlpha * 100).toInt(),
                        valueText = "${(t.coverProgressAlpha * 100).toInt()}%",
                        min = 15,
                        max = 95,
                        step = 5,
                        onChange = { apply(tracker = t.copy(coverProgressAlpha = it / 100f)) },
                    )
                }
            } else {
                GoFineTuneHint(page.label, part.label) { editor.activeTab = VisualPanelTab.FINE_TUNE }
            }
        }

        Part.META -> {
            if (page.supportsMetaToggle) {
                VisualSectionCard(title = "作品类型信息") {
                    VisualSwitchRow(
                        label = "显示作品类型",
                        checked = t.showSubjectType,
                        onCheckedChange = { apply(tracker = t.copy(showSubjectType = it, showCoverSubjectType = it)) },
                    )
                }
            } else {
                GoFineTuneHint(page.label, part.label) { editor.activeTab = VisualPanelTab.FINE_TUNE }
            }
        }

        Part.STATUS -> {
            if (page.supportsStatusRatingToggles) {
                val visible = a.showStatus && t.showCoverStatus
                VisualSectionCard(title = "状态徽章样式") {
                    VisualSwitchRow(
                        label = "显示状态",
                        checked = visible,
                        onCheckedChange = { next -> apply(a.copy(showStatus = next), t.copy(showCoverStatus = next)) },
                    )
                    if (page.supportsCoverBadgeStyle) {
                        VisualChipGroup(
                            label = "徽章风格",
                            values = CoverBadgeStyle.entries,
                            current = a.coverBadgeStyle,
                            textOf = { it.displayName },
                        ) { apply(a.copy(coverBadgeStyle = it)) }
                    }
                    VisualSliderRow(
                        label = "徽章圆角",
                        value = t.infoCornerDp.toInt(),
                        valueText = "${t.infoCornerDp.toInt()}",
                        min = 0,
                        max = 24,
                        step = 2,
                        onChange = { apply(tracker = t.copy(infoCornerDp = it.toFloat())) },
                    )
                    CollectionFillControl(FocusAttr.STATUS_FILL_ALPHA, a, t, { apply(tracker = it) },
                        { apply(a.copy(statusChipFilled = it)) })
                    VisualSliderRow(
                        label = "信息文字不透明度",
                        value = (t.infoTextOpacity * 100).toInt(),
                        valueText = "${(t.infoTextOpacity * 100).toInt()}%",
                        min = 35,
                        max = 100,
                        step = 5,
                        onChange = { apply(tracker = t.copy(infoTextOpacity = it / 100f)) },
                    )
                }
            } else {
                GoFineTuneHint(page.label, part.label) { editor.activeTab = VisualPanelTab.FINE_TUNE }
            }
        }

        Part.RATING -> {
            var showRatingColorPicker by remember { mutableStateOf(false) }
            VisualSectionCard(
                title = "评分徽章样式",
                trailing = {
                    TextButton(
                        onClick = { editor.enterFocusMode(Part.RATING) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("精修")
                    }
                },
            ) {
                if (page.supportsStatusRatingToggles) {
                    val visible = a.showRating && t.showCoverRating
                    VisualSwitchRow(
                        label = "显示评分",
                        checked = visible,
                        onCheckedChange = { next -> apply(a.copy(showRating = next), t.copy(showCoverRating = next)) },
                    )
                    VisualSwitchRow(
                        label = "显示 Bangumi 评分",
                        checked = t.showBangumiCardRating,
                        onCheckedChange = { apply(tracker = t.copy(showBangumiCardRating = it)) },
                    )
                }
                Text(
                    text = "评分图标",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    RatingIconStyle.entries.forEach { ratingStyle ->
                        FilterChip(
                            selected = a.ratingIconStyle == ratingStyle,
                            onClick = { apply(a.copy(ratingIconStyle = ratingStyle)) },
                            label = { Text(ratingStyle.displayName) },
                            leadingIcon = ratingStyle.glyph?.let { glyph ->
                                { AppIcon(glyph, null, Modifier.size(16.dp)) }
                            },
                        )
                    }
                }
                VisualChipGroup(
                    label = "评分底色",
                    values = RatingBadgeColorStyle.entries,
                    current = a.ratingBadgeColorStyle,
                    textOf = { it.displayName },
                ) { apply(a.copy(ratingBadgeColorStyle = it)) }
                if (a.ratingBadgeColorStyle == RatingBadgeColorStyle.CUSTOM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(a.ratingBadgeCustomColor)),
                        )
                        Text(
                            text = "自定义底色",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { showRatingColorPicker = true }) {
                            Text("调整颜色")
                        }
                    }
                }
                if (page.supportsStatusRatingToggles) {
                    if (page.supportsCoverBadgeStyle) {
                        VisualChipGroup(
                            label = "徽章风格",
                            values = CoverBadgeStyle.entries,
                            current = a.coverBadgeStyle,
                            textOf = { it.displayName },
                        ) { apply(a.copy(coverBadgeStyle = it)) }
                    }
                    VisualSliderRow(
                        label = "徽章圆角",
                        value = t.infoCornerDp.toInt(),
                        valueText = "${t.infoCornerDp.toInt()}",
                        min = 0,
                        max = 24,
                        step = 2,
                        onChange = { apply(tracker = t.copy(infoCornerDp = it.toFloat())) },
                    )
                    CollectionFillControl(FocusAttr.RATING_FILL_ALPHA, a, t, { apply(tracker = it) })
                    VisualSliderRow(
                        label = "信息文字不透明度",
                        value = (t.infoTextOpacity * 100).toInt(),
                        valueText = "${(t.infoTextOpacity * 100).toInt()}%",
                        min = 35,
                        max = 100,
                        step = 5,
                        onChange = { apply(tracker = t.copy(infoTextOpacity = it / 100f)) },
                    )
                }
            }
            if (showRatingColorPicker) {
                HsvColorPickerDialog(
                    title = "评分角标自定义底色",
                    initialColor = a.ratingBadgeCustomColor,
                    onDismiss = { showRatingColorPicker = false },
                    onConfirm = { picked ->
                        apply(a.copy(ratingBadgeCustomColor = picked))
                        showRatingColorPicker = false
                    },
                )
            }
        }

        Part.DETAIL_TITLE -> {
            VisualSectionCard(
                title = "详情标题",
                trailing = {
                    TextButton(onClick = { editor.enterFocusMode(Part.DETAIL_TITLE) }) {
                        Text("精修")
                    }
                },
            ) {
                VisualSliderRow(
                    label = "标题字号",
                    value = t.detailTitleSizeSp.takeIf { it > 0 } ?: 24,
                    valueText = if (t.detailTitleSizeSp == 0) "自动" else "${t.detailTitleSizeSp} sp",
                    min = 14,
                    max = 36,
                    onChange = { apply(tracker = t.copy(detailTitleSizeSp = it)) },
                    onReset = if (t.detailTitleSizeSp != 0) {
                        { apply(tracker = t.copy(detailTitleSizeSp = 0)) }
                    } else null,
                )
                VisualChipGroup(
                    label = "最多行数",
                    values = (0..4).toList(),
                    current = t.detailTitleLines,
                    textOf = { if (it == 0) "自动" else "$it 行" },
                ) { apply(tracker = t.copy(detailTitleLines = it)) }
                VisualChipGroup(
                    label = "字体粗细",
                    values = listOf(0, 400, 500, 700, 900),
                    current = t.detailTitleWeight,
                    textOf = {
                        when (it) {
                            0 -> "默认"
                            400 -> "常规"
                            500 -> "中等"
                            700 -> "粗体"
                            else -> "特粗"
                        }
                    },
                ) { apply(tracker = t.copy(detailTitleWeight = it)) }
            }
        }

        Part.DETAIL_COVER -> {
            VisualSectionCard(
                title = "详情封面",
                trailing = {
                    TextButton(onClick = { editor.enterFocusMode(Part.DETAIL_COVER) }) {
                        Text("精修")
                    }
                },
            ) {
                val currentRatio = CoverAspectRatio.entries.firstOrNull { it.storageKey == t.detailCoverAspectRatio }
                VisualChipGroup(
                    label = "封面比例",
                    values = listOf<CoverAspectRatio?>(null) + CoverAspectRatio.entries,
                    current = currentRatio,
                    textOf = { it?.displayName ?: "自动" },
                ) { apply(tracker = t.copy(detailCoverAspectRatio = it?.storageKey.orEmpty())) }
                VisualSliderRow(
                    label = "封面圆角",
                    value = if (t.detailCoverCornerDp < 0f) 12 else t.detailCoverCornerDp.toInt(),
                    valueText = if (t.detailCoverCornerDp < 0f) "跟随主题" else "${t.detailCoverCornerDp.toInt()} dp",
                    min = 0,
                    max = 32,
                    step = 2,
                    onChange = { apply(tracker = t.copy(detailCoverCornerDp = it.toFloat())) },
                    onReset = if (t.detailCoverCornerDp >= 0f) {
                        { apply(tracker = t.copy(detailCoverCornerDp = -1f)) }
                    } else null,
                )
            }
        }

        Part.DETAIL_STATUS, Part.DETAIL_PROGRESS_TEXT -> {
            GoFineTuneHint(page.label, part.label) { editor.activeTab = VisualPanelTab.FINE_TUNE }
        }

        Part.DETAIL_PROGRESS -> {
            VisualSectionCard(title = "进度区域设置") {
                VisualChipGroup(
                    label = "进度交互方式",
                    values = DetailProgressMode.entries,
                    current = a.detailProgressMode,
                    textOf = { it.displayName },
                ) { apply(a.copy(detailProgressMode = it)) }
            }
        }

        Part.DETAIL_PROGRESS_BAR -> {
            VisualSectionCard(
                title = "详情进度条",
                trailing = {
                    TextButton(onClick = { editor.enterFocusMode(Part.DETAIL_PROGRESS_BAR) }) {
                        Text("精修")
                    }
                },
            ) {
                VisualSliderRow(
                    label = "进度条粗细",
                    value = t.detailProgressBarHeightDp.takeIf { it > 0 } ?: 4,
                    valueText = if (t.detailProgressBarHeightDp == 0) "默认" else "${t.detailProgressBarHeightDp} dp",
                    min = 3,
                    max = 16,
                    onChange = { apply(tracker = t.copy(detailProgressBarHeightDp = it)) },
                    onReset = if (t.detailProgressBarHeightDp != 0) {
                        { apply(tracker = t.copy(detailProgressBarHeightDp = 0)) }
                    } else null,
                )
            }
        }

        Part.SERIES_HERO -> {
            val styles = remember(t.visualStyles) { CardStyles.decode(t.visualStyles) }
            VisualSectionCard(title = "系列头部") {
                SeriesHeroElement.entries.forEach { element ->
                    val percent = element.percent(styles)
                    fun update(value: Int) {
                        val style = if (value == 100) null else FieldStyle(scale = value)
                        history.change(history.current.styledByKey(element.key, "series", style))
                    }
                    VisualSliderRow(
                        label = element.label,
                        value = percent,
                        valueText = "$percent%",
                        min = 75,
                        max = 140,
                        step = 5,
                        onChange = ::update,
                        onReset = if (percent != 100) ({ update(100) }) else null,
                    )
                }
            }
        }

        Part.DETAIL_HEADER, Part.DETAIL_MODULES,
        Part.CALENDAR_VIEW, Part.STATISTICS_MODULES, Part.CHARACTER_CARD, Part.COMMUNITY_FEED -> {
            PageControls(editor, history)
        }
    }
}

@Composable
internal fun FineTuneControls(editor: VisualController, history: History) {
    val d = history.current
    val t = d.tracker
    val stylableParts = editor.page.parts(editor.hasNavBar).filter { it.isStylable }
    if (stylableParts.isEmpty()) {
        VisualSectionCard(
            title = "当前页面无独立精调元素",
            subtitle = "请切换到“布局”页调整整体展示风格与排版宽松度",
        ) {
            Button(onClick = { editor.activeTab = VisualPanelTab.LAYOUT }) {
                Text("查看页面布局")
            }
        }
        return
    }

    VisualElementPickerBar(
        parts = stylableParts,
        selected = editor.selected,
        isModified = { candidate ->
            VisualCapabilities.groupsFor(editor.page, candidate).any { g ->
                VisualCapabilities.hasGroupChanges(
                    page = editor.page,
                    part = candidate,
                    group = g,
                    draft = d,
                    styleScope = editor.styleScope,
                    offsetScope = editor.activeOffsetScope,
                )
            }
        },
        onSelect = editor::select,
    )

    val part = editor.selected
    val key = part.styleKey ?: return
    val scope = editor.styleScope
    val style = d.styleByKey(key, scope)
    fun changeStyle(value: FieldStyle?) = history.change(d.styledByKey(key, scope, value))

    val scopeKey = editor.activeOffsetScope
    val (x, y) = Positions(scopeKey, t.visualOffsets).get(key)

    var fineGroup by remember { mutableStateOf("position") }
    VisualSubSectionBar(
        items = listOf(
            VisualSubSectionItem("position", "微移", hasChanges = x != 0 || y != 0),
            VisualSubSectionItem("scale", "元素大小", hasChanges = style.scale != 100 || style.opacity != 100),
            VisualSubSectionItem("size", "尺寸层级", hasChanges = style.widthDp > 0 || style.heightDp > 0 || style.layer != 0),
            VisualSubSectionItem("color", "配色", hasChanges = style.ink >= 0 || style.fill >= 0),
            VisualSubSectionItem("scope", "作用范围"),
        ),
        selectedId = fineGroup,
        onSelect = { fineGroup = it },
    )

    when (fineGroup) {
        "position" -> {
            VisualSectionCard(
                title = "微移与手势",
                subtitle = "微调按钮默认 1 dp/次，独立于网格吸附",
            ) {
                VisualChipGroup(
                    label = "画布拖动动作",
                    values = DragMode.entries,
                    current = editor.dragMode,
                    textOf = { it.label },
                    onSelect = { editor.dragMode = it },
                )
                VisualNudgeControl(
                    styleKey = key,
                    editor = editor,
                    history = history,
                    showSnapSwitch = true,
                )
            }
        }
        "scale" -> {
            VisualSectionCard(title = "元素大小与透明度") {
                VisualSliderRow(
                    label = "元素大小",
                    value = style.scale,
                    valueText = "${style.scale}%",
                    min = 50,
                    max = 200,
                    step = 5,
                    onChange = { changeStyle(style.copy(scale = it)) },
                    onReset = if (style.scale != 100) { { changeStyle(style.copy(scale = 100)) } } else null,
                )
                VisualSliderRow(
                    label = "不透明度",
                    value = style.opacity,
                    valueText = "${style.opacity}%",
                    min = 10,
                    max = 100,
                    step = 5,
                    onChange = { changeStyle(style.copy(opacity = it)) },
                )
            }
        }
        "size" -> {
            VisualSectionCard(title = "宽高与层级") {
                VisualSwitchRow(
                    label = "固定宽度",
                    subtitle = if (style.widthDp > 0) "当前宽度 ${style.widthDp}" else "当前跟随内容自动适应",
                    checked = style.widthDp > 0,
                    onCheckedChange = { enabled -> changeStyle(style.copy(widthDp = if (enabled) 120 else 0)) },
                )
                if (style.widthDp > 0) {
                    VisualSliderRow(
                        label = "宽度数值",
                        value = style.widthDp,
                        valueText = "${style.widthDp}",
                        min = 24,
                        max = 360,
                        step = 4,
                        onChange = { changeStyle(style.copy(widthDp = it)) },
                    )
                }
                VisualSwitchRow(
                    label = "固定高度",
                    subtitle = if (style.heightDp > 0) "当前高度 ${style.heightDp}" else "当前跟随内容自动适应",
                    checked = style.heightDp > 0,
                    onCheckedChange = { enabled -> changeStyle(style.copy(heightDp = if (enabled) 32 else 0)) },
                )
                if (style.heightDp > 0) {
                    VisualSliderRow(
                        label = "高度数值",
                        value = style.heightDp,
                        valueText = "${style.heightDp}",
                        min = 16,
                        max = 240,
                        step = 4,
                        onChange = { changeStyle(style.copy(heightDp = it)) },
                    )
                }
                VisualSliderRow(
                    label = "前后层级",
                    value = style.layer,
                    valueText = when {
                        style.layer > 0 -> "置前 +${style.layer}"
                        style.layer < 0 -> "置后 ${style.layer}"
                        else -> "默认"
                    },
                    min = -5,
                    max = 5,
                    onChange = { changeStyle(style.copy(layer = it)) },
                )
            }
        }
        "color" -> {
            var colorTarget by remember(scope, key) { mutableStateOf("") }
            VisualSectionCard(title = "配色覆盖") {
                VisualColorPickerRow(
                    label = "前景与文字色",
                    currentColor = style.ink,
                    onSelect = { changeStyle(style.copy(ink = it)) },
                    onClear = { changeStyle(style.copy(ink = -1)) },
                    onOpenCustom = { colorTarget = "ink" },
                )
                VisualColorPickerRow(
                    label = "背景填充色",
                    currentColor = style.fill,
                    onSelect = { changeStyle(style.copy(fill = it)) },
                    onClear = { changeStyle(style.copy(fill = -1)) },
                    onOpenCustom = { colorTarget = "fill" },
                )
            }
            if (colorTarget.isNotEmpty()) {
                val ink = colorTarget == "ink"
                val initial = if (ink) style.ink else style.fill
                HsvColorPickerDialog(
                    title = part.label + if (ink) "前景色" else "背景色",
                    initialColor = if (initial >= 0) initial else if (ink) 0xff222222L else 0xffe8eef8L,
                    onDismiss = { colorTarget = "" },
                    onConfirm = { color ->
                        changeStyle(if (ink) style.copy(ink = color) else style.copy(fill = color))
                        colorTarget = ""
                    },
                )
            }
        }
        else -> {
            val activeScope = editor.activeSubjectScope
            val subjectLabel = subjectLabelOf(activeScope)?.takeIf { editor.page == VisualPage.TRACKER }
            if (subjectLabel != null) {
                val hasLocalOverride = "$activeScope.$key" in CardStyles.decode(t.visualStyles)
                val isLocalScope = editor.local
                VisualSectionCard(
                    title = "作用范围",
                    subtitle = if (!editor.local && hasLocalOverride) {
                        "当前${subjectLabel}页有专属样式，切到“仅${subjectLabel}页”可单独修改"
                    } else {
                        "统一控制样式与位置位移的应用范围"
                    },
                ) {
                    VisualStrip {
                        FilterChip(
                            selected = isLocalScope,
                            onClick = {
                                editor.useSharedDefaults = false
                            },
                            label = { Text("仅${subjectLabel}页") },
                        )
                        FilterChip(
                            selected = !isLocalScope,
                            onClick = {
                                editor.useSharedDefaults = true
                            },
                            label = { Text("通用样式（保留专属设置）") },
                        )
                    }
                }
            }
            VisualSectionCard(title = "还原元素") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ changeStyle(null) }) {
                        Text(if (editor.local) "恢复通用样式" else "还原此元素")
                    }
                    if (t.visualOffsets.isNotBlank()) {
                        TextButton({ history.change(d.resetPosition(key, if (editor.all) "all" else editor.activeOffsetScope)) }) {
                            Text("恢复此元素位置")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoFineTuneHint(
    pageLabel: String,
    partLabel: String,
    onGo: () -> Unit,
) {
    VisualSectionCard(
        title = "${pageLabel} · $partLabel",
        subtitle = "该元素在当前页面可自由调整大小、位置与配色",
    ) {
        FilledTonalButton(onClick = onGo) {
            Text("前往精调")
        }
    }
}

@Composable
private fun GapControl(settings: TrackerSettings, onChange: (TrackerSettings) -> Unit) {
    VisualSwitchRow(
        label = "自定义卡片间距",
        subtitle = if (settings.cardGapDp >= 0) "当前间距 ${settings.cardGapDp}" else "当前跟随页面宽松度自动调节",
        checked = settings.cardGapDp >= 0,
        onCheckedChange = { enabled -> onChange(settings.copy(cardGapDp = if (enabled) 8 else -1)) },
    )
    if (settings.cardGapDp >= 0) {
        VisualSliderRow(
            label = "间距大小",
            value = settings.cardGapDp,
            valueText = "${settings.cardGapDp}",
            min = 0,
            max = 24,
            onChange = { onChange(settings.copy(cardGapDp = it)) },
        )
    }
}

@Composable
private fun DensityControl(
    a: AppearanceSettings,
    densityKey: String,
    onChange: (AppearanceSettings) -> Unit,
) {
    VisualChipGroup(
        label = when (densityKey) {
            "discovery" -> "发现结果间距"
            "calendar" -> "日历格高与日程间距"
            "novelia" -> "书源列表间距"
            else -> "页面排版宽松度"
        },
        values = ContentDensity.entries,
        current = a.densityFor(densityKey),
        textOf = { it.displayName },
    ) { density ->
        onChange(a.copy(pageDensities = a.pageDensities + (densityKey to density)))
    }
}

@Composable
private fun ResetToOpenedButton(history: History) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        TextButton({ history.change(history.start) }) {
            Text("恢复打开前样式")
        }
    }
}

@Composable
internal fun NavigationDimensionControls(a: AppearanceSettings, apply: (AppearanceSettings) -> Unit) {
    VisualSliderRow(
        label = "底部留白", value = a.floatingBarBottomMargin, valueText = "${a.floatingBarBottomMargin} dp",
        min = 0, max = 40, scrubId = "focus_nav_bottom",
        onChange = { apply(a.copy(floatingBarBottomMargin = it)) },
        onReset = { apply(a.copy(floatingBarBottomMargin = AppearanceSettings().floatingBarBottomMargin)) },
    )
    if (LocalVisualScrubbingKey.current == null) {
        Text(com.animeow.app.ui.navigation.navigationDistanceLabel(a.floatingBarBottomMargin),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    VisualSliderRow(
        label = "底栏高度", value = a.floatingBarHeight, valueText = "${a.floatingBarHeight} dp",
        min = 48, max = 80, step = 2, scrubId = "focus_nav_height",
        onChange = { apply(a.copy(floatingBarHeight = it)) },
    )
    VisualSliderRow(
        label = "两侧留白", value = a.floatingBarHorizontalMargin, valueText = "${a.floatingBarHorizontalMargin} dp",
        min = 0, max = 60, scrubId = "focus_nav_horizontal",
        onChange = { apply(a.copy(floatingBarHorizontalMargin = it)) },
    )
    VisualSliderRow(
        label = "底栏圆角", value = a.floatingBarCornerRadius, valueText = "${a.floatingBarCornerRadius} dp",
        min = 0, max = 48, step = 2, scrubId = "focus_nav_corner",
        onChange = { apply(a.copy(floatingBarCornerRadius = it)) },
    )
    VisualSliderRow(
        label = "底栏不透明度", value = (a.floatingBarOpacity * 100).roundToInt(),
        valueText = "${(a.floatingBarOpacity * 100).roundToInt()}%",
        min = 0, max = 100, step = 5, scrubId = "focus_nav_opacity",
        onChange = { apply(a.copy(floatingBarOpacity = it / 100f)) },
    )
}

@Composable
internal fun NavBarControls(history: History) {
    val d = history.current
    val a = d.appearance
    fun apply(appearance: AppearanceSettings) = history.change(VisualDraft(appearance, d.tracker))

    val activeStyle = a.navigationBarStyle
    var navGroup by remember { mutableStateOf("style") }

    VisualSubSectionBar(
        items = listOf(
            VisualSubSectionItem("style", "外观与尺寸"),
            VisualSubSectionItem("items", "入口与顺序"),
        ),
        selectedId = navGroup,
        onSelect = { navGroup = it },
    )

    if (navGroup == "style") {
        VisualSectionCard(title = "底部导航样式") {
            VisualChipGroup(
                label = "外观风格",
                values = NavigationBarStyle.entries,
                current = activeStyle,
                textOf = { it.displayName },
            ) { style ->
                apply(a.copy(navigationBarStyle = style))
            }
            VisualChipGroup(
                label = "文字标签",
                values = NavigationLabelMode.entries,
                current = a.navigationLabelMode,
                textOf = { it.displayName },
            ) { apply(a.copy(navigationLabelMode = it)) }

            if (activeStyle.isFloating) {
                NavigationDimensionControls(a, ::apply)
            }
        }
    } else {
        VisualSectionCard(title = "入口显示与顺序") {
            val toggles = listOf(
                "discovery" to "发现",
                "calendar" to "日历",
                "community" to "社区",
                "statistics" to "统计",
                "assistant" to "助手",
            )
            VisualStrip {
                toggles.forEach { (route, label) ->
                    val visible = a.isNavigationDestinationVisible(route)
                    val canToggle = a.canSetNavigationDestinationVisible(route, !visible)
                    FilterChip(
                        selected = visible,
                        onClick = { if (canToggle) apply(a.withNavigationDestinationVisible(route, !visible)) },
                        enabled = canToggle,
                        label = { Text(label) },
                    )
                }
            }
            val ordered = a.navigationOrder.mapNotNull { route -> AppDestination.entries.firstOrNull { it.route == route } }
            VisualOrderList(
                values = ordered,
                label = { it.label },
                onReorder = { list -> apply(a.copy(navigationOrder = list.map { it.route })) },
            )
        }
    }
}
