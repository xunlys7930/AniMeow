package com.animeow.app.data.preferences

import androidx.datastore.preferences.core.Preferences
import com.animeow.app.data.preferences.AppearancePreferences.Keys as AppearanceKeys
import com.animeow.app.data.preferences.TrackerPreferences.Keys as TrackerKeys

internal data class PersonalizationSection(
    val key: String,
    val label: String,
    val keywords: List<String>,
    val title: String = label,
    val summary: String = "",
)

internal data class PersonalizationControl(val key: String, val title: String, val aliases: List<String>)

/** One declaration owns the label, reset policy, storage key and search destination of a field. */
internal data class PersonalizationField(
    val key: String,
    val label: String,
    val category: String,
    val storageKey: Preferences.Key<*>,
    val additionalStorageKeys: List<Preferences.Key<*>> = emptyList(),
    val resettable: Boolean = true,
    val searchSection: String? = category,
    val entryPoint: String,
    val preservationReason: String? = null,
    val compared: Boolean = true,
    val control: PersonalizationControl? = null,
)

internal val personalizationSections = listOf(
    PersonalizationSection("visual", "主题", listOf("悬浮球", "悬浮球外观", "奶油猫团", "月光琉璃", "静音猫爪", "风格", "主题", "主题色", "独立主题色", "联动", "颜色", "配色", "强调色", "渐变", "流动", "色点", "方向", "周期", "动态色", "随机", "MIUIX", "浅色", "深色", "暗色", "系统动态色", "壁纸", "随机强调色", "自定义", "色板", "换色", "套件", "预览", "二次元", "赛博", "复古", "像素", "护眼"), "主题与配色", "主题色、强调色与渐变、背景壁纸"),
    PersonalizationSection("icons", "图标", listOf("图标", "功能图标", "风格", "线条", "圆角", "双色", "变体", "单独", "颜色", "配色", "强调色", "自定义颜色", "动态图标", "交互动效", "icon", "A/B"), "功能图标", "整套风格、A/B 变体、颜色与逐个定制"),
    PersonalizationSection("layout", "布局", listOf("首页", "详情", "布局", "圆角", "看板", "极简阅读", "剧场", "VidHub", "密度", "列数", "画幅", "材质", "玻璃", "描边", "顶部", "间距", "时间线", "分组", "海报", "方形", "宽幅", "经典", "卡片", "tonal", "outlined", "glass", "舒适", "紧凑", "网格", "缩放", "栏目", "宽松", "信息密度"), "首页与详情", "首页模块、详情布局、圆角、密度与间距"),
    PersonalizationSection("size", "字体", listOf("字体", "字号", "字太小", "字太大", "文字大小", "大小", "缩放", "滑块", "百分比"), "字体与阅读", "内置与导入字体、文字大小"),
    PersonalizationSection("card", "卡片", listOf("卡片", "排序", "顺序", "拖动", "卡片信息", "角标", "系列编辑", "铅笔", "置顶", "隐藏图标", "评分", "标题", "进度", "状态", "填充", "封面", "位置", "数量", "显示标题", "显示状态", "状态填充色", "状态标签", "显示评分", "显示进度", "评分图标", "评分底色", "跟随强调色", "渐变评分", "流动评分", "橙色", "黑框白字", "主题色", "半透明", "深色", "自定义颜色", "ARGB", "封面标题", "爪印", "星标", "数字"), "收藏卡片与封面", "显示字段、顺序、封面、角标与评分"),
    PersonalizationSection("cover", "封面", listOf("封面", "透明度", "文字", "黑框", "白框", "信息框", "饱和度", "图片", "黑色信息框", "白色信息框", "封面图像", "预览", "信息层"), "封面与信息层", "封面透明度、饱和度与文字底框"),
    PersonalizationSection("motion", "动效", listOf("动效", "动画", "过渡", "视差", "淡化", "紧致", "动效强度", "转场", "refined", "parallax", "soft", "fade", "玻璃", "性能"), "视觉动效", "转场动画、动效强度与玻璃性能"),
    PersonalizationSection("nav", "底栏", listOf("底栏", "底部导航", "悬浮", "胶囊", "边距", "留白", "圆角", "阴影", "浮动", "经典底栏", "透明", "高度", "标签"), "底栏外形", "悬浮样式、标签、透明度与尺寸"),
    PersonalizationSection("behavior", "操作", listOf("操作", "进度操作", "合并操作", "独立按钮", "+1", "精确修改", "触觉", "触觉反馈", "声音", "操作音效", "手势", "滑动", "快捷操作", "右滑", "左滑", "返回", "退出", "双击", "弹窗", "预测性", "长按", "短按"), "操作与反馈", "进度操作、滑动、返回、触感与音效"),
    PersonalizationSection("navigation", "导航", listOf("导航", "发现", "日历", "社区", "统计", "搜索入口", "我的", "月视图", "周视图", "议程", "剪贴板", "入口", "排序", "启动页", "显示发现", "显示日历", "显示社区", "显示统计"), "导航与启动", "入口显示、顺序、启动页与日历默认视图"),
    PersonalizationSection("brand", "启动", listOf("品牌", "启动", "封面", "图标", "桌面"), "品牌与启动", "桌面图标、启动封面与桌面小组件"),
    PersonalizationSection("profile", "配置", listOf("配置", "档案", "个性化配置", "视觉方案", "我的视觉方案", "导入", "导出", "恢复默认", "云端", "备份", "上传"), "个性化配置", "保存外观、操作习惯、导航与页面偏好"),
)

internal val appearanceFields = listOf(
    PersonalizationField("appStyle", "主题套色", "visual", AppearanceKeys.APP_STYLE, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("themeMode", "深浅模式", "visual", AppearanceKeys.THEME_MODE, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("overlayStyle", "悬浮球外观", "visual", AppearanceKeys.OVERLAY_STYLE, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("useDynamicColor", "系统动态色", "visual", AppearanceKeys.USE_DYNAMIC_COLOR, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("themeColor", "独立主题色", "visual", AppearanceKeys.THEME_COLOR, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("backgroundColor", "背景颜色", "visual", AppearanceKeys.BACKGROUND_COLOR, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("backgroundImagePath", "背景壁纸", "visual", AppearanceKeys.BACKGROUND_IMAGE_PATH, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("backgroundScaleMode", "壁纸显示模式", "visual", AppearanceKeys.BACKGROUND_SCALE_MODE, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("backgroundImageOpacity", "壁纸透明度", "visual", AppearanceKeys.BACKGROUND_IMAGE_OPACITY, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("backgroundImageBlur", "壁纸模糊度", "visual", AppearanceKeys.BACKGROUND_IMAGE_BLUR, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("backgroundDimOverlay", "背景遮罩浓度", "visual", AppearanceKeys.BACKGROUND_DIM_OVERLAY, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("accentColor", "强调色", "visual", AppearanceKeys.ACCENT_COLOR, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("accentGradient", "强调色渐变与流动", "visual", AppearanceKeys.ACCENT_GRADIENT, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("randomAccentOnLaunch", "启动随机配色", "visual", AppearanceKeys.RANDOM_ACCENT_ON_LAUNCH, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("highContrast", "增强可读性", "visual", AppearanceKeys.HIGH_CONTRAST, entryPoint = "设置 → 主题与配色"),
    PersonalizationField("icons", "功能图标", "icons", AppearanceKeys.ICON_SETTINGS, entryPoint = "设置 → 功能图标"),
    PersonalizationField("homeLayout", "首页布局", "layout", AppearanceKeys.HOME_LAYOUT, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("detailLayout", "详情布局", "layout", AppearanceKeys.DETAIL_LAYOUT, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("detailCardStyle", "详情卡片", "layout", AppearanceKeys.DETAIL_CARD_STYLE, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("contentDensity", "默认密度", "layout", AppearanceKeys.CONTENT_DENSITY, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("pageDensities", "各页密度", "layout", AppearanceKeys.PAGE_DENSITIES, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("cornerScale", "圆角", "layout", AppearanceKeys.CORNER_SCALE, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("sectionSpacing", "栏目间距", "layout", AppearanceKeys.SECTION_SPACING, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("topBarSpacing", "顶部间距", "layout", AppearanceKeys.TOP_BAR_SPACING, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("gridColumns", "网格列数", "layout", AppearanceKeys.GRID_COLUMNS, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("gameLayout", "游戏布局", "layout", AppearanceKeys.GAME_LAYOUT, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("gameGridColumns", "游戏网格列数", "layout", AppearanceKeys.GAME_GRID_COLUMNS, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("fontScale", "文字大小", "size", AppearanceKeys.FONT_SCALE, entryPoint = "设置 → 字体与阅读", control = PersonalizationControl("font-scale", "文字大小", listOf("字号", "字太小", "字太大", "文字大小", "字体大小", "字体缩放"))),
    PersonalizationField("appFontChoice", "字体", "size", AppearanceKeys.APP_FONT_CHOICE, entryPoint = "设置 → 字体与阅读"),
    PersonalizationField("customFontId", "导入字体", "size", AppearanceKeys.CUSTOM_FONT_ID, entryPoint = "设置 → 字体与阅读"),
    PersonalizationField("customFontName", "字体名称", "size", AppearanceKeys.CUSTOM_FONT_NAME, entryPoint = "设置 → 字体与阅读"),
    PersonalizationField("showTitle", "显示标题", "card", AppearanceKeys.SHOW_TITLE, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showStatus", "显示状态", "card", AppearanceKeys.SHOW_STATUS, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showRating", "显示评分", "card", AppearanceKeys.SHOW_RATING, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showProgress", "显示进度", "card", AppearanceKeys.SHOW_PROGRESS, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("cardInfoOrder", "卡片信息排序", "card", AppearanceKeys.CARD_INFO_ORDER, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showSeriesEditButton", "系列编辑按钮", "card", AppearanceKeys.SHOW_SERIES_EDIT_BUTTON, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showPinBadges", "置顶图标", "card", AppearanceKeys.SHOW_PIN_BADGES, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("coverBadgeStyle", "封面徽章", "card", AppearanceKeys.COVER_BADGE_STYLE, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("ratingIconStyle", "评分图标", "card", AppearanceKeys.RATING_ICON_STYLE, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("ratingBadgeColorStyle", "评分底色", "card", AppearanceKeys.RATING_BADGE_COLOR_STYLE, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("ratingBadgeCustomColor", "自定评分颜色", "card", AppearanceKeys.RATING_BADGE_CUSTOM_COLOR, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("coverTitlePosition", "标题位置", "card", AppearanceKeys.COVER_TITLE_POSITION, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("statusChipFilled", "状态填充", "card", AppearanceKeys.STATUS_CHIP_FILLED, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("coverAspectRatio", "封面画幅", "cover", AppearanceKeys.COVER_ASPECT_RATIO, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("motionLevel", "动效强度", "motion", AppearanceKeys.MOTION_LEVEL, entryPoint = "设置 → 视觉动效"),
    PersonalizationField("pageTransitionStyle", "页面过渡", "motion", AppearanceKeys.PAGE_TRANSITION_STYLE, entryPoint = "设置 → 视觉动效"),
    PersonalizationField("glassQuality", "玻璃性能档位", "motion", AppearanceKeys.GLASS_QUALITY, entryPoint = "设置 → 视觉动效"),
    PersonalizationField("detailProgressMode", "详情进度操作", "behavior", AppearanceKeys.DETAIL_PROGRESS_MODE, entryPoint = "设置 → 操作与反馈", control = PersonalizationControl("detail-progress", "详情进度操作", listOf("进度操作", "详情进度操作", "合并操作", "独立按钮"))),
    PersonalizationField("predictiveBackEnabled", "预测性返回", "behavior", AppearanceKeys.PREDICTIVE_BACK_ENABLED, entryPoint = "设置 → 操作与反馈", control = PersonalizationControl("predictive-back", "预测性返回手势", listOf("预测性返回", "预测性返回手势", "返回预览"))),
    PersonalizationField("exitBehavior", "返回退出方式", "behavior", AppearanceKeys.EXIT_BEHAVIOR, entryPoint = "设置 → 操作与反馈", control = PersonalizationControl("exit-behavior", "返回退出方式", listOf("退出方式", "返回退出方式", "双击退出", "直接退出"))),
    PersonalizationField("cardSwipeActionsEnabled", "卡片滑动", "behavior", AppearanceKeys.CARD_SWIPE_ACTIONS_ENABLED, entryPoint = "设置 → 操作与反馈"),
    PersonalizationField("swipeStartAction", "右滑操作", "behavior", AppearanceKeys.SWIPE_START_ACTION, entryPoint = "设置 → 操作与反馈"),
    PersonalizationField("swipeEndAction", "左滑操作", "behavior", AppearanceKeys.SWIPE_END_ACTION, entryPoint = "设置 → 操作与反馈"),
    PersonalizationField("hapticFeedback", "触觉反馈", "behavior", AppearanceKeys.HAPTIC_FEEDBACK, entryPoint = "设置 → 操作与反馈"),
    PersonalizationField("soundFeedback", "操作音效", "behavior", AppearanceKeys.SOUND_FEEDBACK, entryPoint = "设置 → 操作与反馈"),
    PersonalizationField("navigationBarStyle", "新版导航", "nav", AppearanceKeys.NAVIGATION_BAR_STYLE, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("legacyNavigationBarStyle", "经典导航", "nav", AppearanceKeys.LEGACY_NAVIGATION_BAR_STYLE, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("floatingBarHorizontalMargin", "导航两侧留白", "nav", AppearanceKeys.FLOATING_BAR_HORIZONTAL_MARGIN, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("floatingBarBottomMargin", "导航底部留白", "nav", AppearanceKeys.FLOATING_BAR_BOTTOM_MARGIN, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("floatingBarCornerRadius", "导航圆角", "nav", AppearanceKeys.FLOATING_BAR_CORNER_RADIUS, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("floatingBarShadowElevation", "导航阴影", "nav", AppearanceKeys.FLOATING_BAR_SHADOW_ELEVATION, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("floatingBarHeight", "导航高度", "nav", AppearanceKeys.FLOATING_BAR_HEIGHT, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("floatingBarOpacity", "导航不透明度", "nav", AppearanceKeys.FLOATING_BAR_OPACITY, entryPoint = "设置 → 底栏外形", control = PersonalizationControl("nav-opacity", "底栏背景不透明度", listOf("底栏透明度", "底栏不透明度", "导航透明度", "底栏背景不透明度", "背景不透明度"))),
    PersonalizationField("floatingBarBlur", "导航模糊", "nav", AppearanceKeys.FLOATING_BAR_BLUR, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("navigationLabelMode", "导航文字", "nav", AppearanceKeys.NAVIGATION_LABEL_MODE, entryPoint = "设置 → 底栏外形"),
    PersonalizationField("showDiscovery", "发现入口", "navigation", AppearanceKeys.SHOW_DISCOVERY, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showCalendar", "日历入口", "navigation", AppearanceKeys.SHOW_CALENDAR, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showCommunity", "社区入口", "navigation", AppearanceKeys.SHOW_COMMUNITY, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showStatistics", "统计入口", "navigation", AppearanceKeys.SHOW_STATISTICS, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showAssistant", "助手底栏入口", "navigation", AppearanceKeys.SHOW_ASSISTANT, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showAgentEntryInHome", "首页助手入口", "navigation", AppearanceKeys.SHOW_AGENT_ENTRY_IN_HOME, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showAgentEntryInProfile", "我的页助手入口", "navigation", AppearanceKeys.SHOW_AGENT_ENTRY_IN_PROFILE, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showAgentEntryInDetail", "详情页助手入口", "navigation", AppearanceKeys.SHOW_AGENT_ENTRY_IN_DETAIL, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("navigationOrder", "导航顺序", "navigation", AppearanceKeys.NAVIGATION_ORDER, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("startDestination", "启动页面", "navigation", AppearanceKeys.START_DESTINATION, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("calendarLayoutPreset", "日历样式", "navigation", AppearanceKeys.CALENDAR_LAYOUT_PRESET, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("legacyCalendarLayoutPreset", "经典日历", "navigation", AppearanceKeys.LEGACY_CALENDAR_LAYOUT_PRESET, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("profileSearchStyle", "个人中心搜索", "navigation", AppearanceKeys.PROFILE_SEARCH_STYLE, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("clipboardShareDetection", "剪贴板分享码识别", "navigation", AppearanceKeys.CLIPBOARD_SHARE_DETECTION, entryPoint = "设置 → 导航与启动"),
    PersonalizationField("showVersionInProfile", "显示版本", "maintenance", AppearanceKeys.SHOW_VERSION_IN_PROFILE, entryPoint = "设置 → 帮助与维护", searchSection = null),
    PersonalizationField("frontendMode", "界面风格", "visual", AppearanceKeys.FRONTEND_MODE, entryPoint = "设置 → 帮助与维护 → 经典模式", searchSection = null),
    PersonalizationField("frontendModeChoiceMade", "首次界面选择标记", "device", AppearanceKeys.FRONTEND_MODE_CHOICE_MADE, entryPoint = "首次打开的界面选择", resettable = false, searchSection = null, preservationReason = "设备首次选择标记，不参与用户设置对比或分类恢复", compared = false),
    PersonalizationField("detailModuleOrder", "详情模块顺序", "layout", AppearanceKeys.DETAIL_MODULE_ORDER, entryPoint = "作品详情 → 模块设置", resettable = false, searchSection = null, preservationReason = "详情模块编排独立管理，分类恢复保留"),
    PersonalizationField("hiddenDetailModules", "隐藏的详情模块", "layout", AppearanceKeys.HIDDEN_DETAIL_MODULES, entryPoint = "作品详情 → 模块设置", resettable = false, searchSection = null, preservationReason = "详情模块编排独立管理，分类恢复保留"),
    PersonalizationField("autoCompleteStatus", "进度完成时自动改状态", "behavior", AppearanceKeys.AUTO_COMPLETE_STATUS, entryPoint = "收藏页 → 进度设置", resettable = false, searchSection = null, preservationReason = "收藏页进度规则独立管理，分类恢复保留"),
    PersonalizationField("completionStatus", "完成后的状态", "behavior", AppearanceKeys.COMPLETION_STATUS, entryPoint = "收藏页 → 进度设置", resettable = false, searchSection = null, preservationReason = "收藏页进度规则独立管理，分类恢复保留"),
    PersonalizationField("statisticsModuleOrder", "统计模块顺序", "statistics", AppearanceKeys.STATISTICS_MODULE_ORDER, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("hiddenStatisticsModules", "隐藏的统计模块", "statistics", AppearanceKeys.HIDDEN_STATISTICS_MODULES, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("statisticsPreset", "统计预设", "statistics", AppearanceKeys.STATISTICS_PRESET, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("statisticsDensity", "统计页密度", "statistics", AppearanceKeys.STATISTICS_DENSITY, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("statisticsStatusChart", "状态图表样式", "statistics", AppearanceKeys.STATISTICS_STATUS_CHART, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("statisticsTagChart", "标签图表样式", "statistics", AppearanceKeys.STATISTICS_TAG_CHART, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("statisticsLayoutStyle", "统计布局", "statistics", AppearanceKeys.STATISTICS_LAYOUT_STYLE, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("hiddenStatisticsMetrics", "隐藏的统计指标", "statistics", AppearanceKeys.HIDDEN_STATISTICS_METRICS, entryPoint = "统计页设置", resettable = false, searchSection = null, preservationReason = "由统计页设置独立管理，外观分类恢复保留"),
    PersonalizationField("communityStyle", "社区样式", "community", AppearanceKeys.COMMUNITY_STYLE, entryPoint = "社区页设置", resettable = false, searchSection = null, preservationReason = "由社区页设置独立管理，外观分类恢复保留"),
    PersonalizationField("showCommunityActivityInProfile", "在我的页面显示社区动态", "community", AppearanceKeys.SHOW_COMMUNITY_ACTIVITY_IN_PROFILE, entryPoint = "设置 → 工具与内容 → 社区与屏蔽", resettable = false, searchSection = null, preservationReason = "由社区与屏蔽独立管理，外观分类恢复保留"),
    PersonalizationField("communityGroupView", "群聊展示方式", "community", AppearanceKeys.COMMUNITY_GROUP_VIEW, entryPoint = "社区页设置", resettable = false, searchSection = null, preservationReason = "由社区页设置独立管理，外观分类恢复保留"),
    PersonalizationField("communityDensity", "社区信息密度", "community", AppearanceKeys.COMMUNITY_DENSITY, entryPoint = "社区页设置", resettable = false, searchSection = null, preservationReason = "由社区页设置独立管理，外观分类恢复保留"),
    PersonalizationField("communityShowDescription", "群聊说明", "community", AppearanceKeys.COMMUNITY_SHOW_DESCRIPTION, entryPoint = "社区页设置", resettable = false, searchSection = null, preservationReason = "由社区页设置独立管理，外观分类恢复保留"),
    PersonalizationField("communityShowDownloads", "群聊下载入口", "community", AppearanceKeys.COMMUNITY_SHOW_DOWNLOADS, entryPoint = "社区页设置", resettable = false, searchSection = null, preservationReason = "由社区页设置独立管理，外观分类恢复保留"),
    PersonalizationField("tierListStyle", "排行榜样式", "tier", AppearanceKeys.TIER_LIST_STYLE, entryPoint = "排行榜页设置", resettable = false, searchSection = null, preservationReason = "由排行榜页设置独立管理，外观分类恢复保留"),
    PersonalizationField("tierListCount", "排行榜等级数量", "tier", AppearanceKeys.TIER_LIST_COUNT, entryPoint = "排行榜页设置", resettable = false, searchSection = null, preservationReason = "由排行榜页设置独立管理，外观分类恢复保留"),
    PersonalizationField("tierBoardTitle", "排行榜标题", "tier", AppearanceKeys.TIER_BOARD_TITLE, entryPoint = "排行榜页设置", resettable = false, searchSection = null, preservationReason = "由排行榜页设置独立管理，外观分类恢复保留"),
    PersonalizationField("tierDisplayLabels", "排行榜等级名称", "tier", AppearanceKeys.TIER_LABEL_S, additionalStorageKeys = listOf(AppearanceKeys.TIER_LABEL_A, AppearanceKeys.TIER_LABEL_B, AppearanceKeys.TIER_LABEL_C, AppearanceKeys.TIER_LABEL_D), entryPoint = "排行榜页设置", resettable = false, searchSection = null, preservationReason = "由排行榜页设置独立管理，外观分类恢复保留"),
    PersonalizationField("characterLayout", "角色布局", "character", AppearanceKeys.CHARACTER_LAYOUT, entryPoint = "角色页设置", resettable = false, searchSection = null, preservationReason = "由角色页设置独立管理，外观分类恢复保留"),
    PersonalizationField("characterImageAlignment", "角色图片对齐", "character", AppearanceKeys.CHARACTER_IMAGE_ALIGNMENT, entryPoint = "角色页设置", resettable = false, searchSection = null, preservationReason = "由角色页设置独立管理，外观分类恢复保留"),
    PersonalizationField("characterShowMetadata", "角色资料显示", "character", AppearanceKeys.CHARACTER_SHOW_METADATA, entryPoint = "角色页设置", resettable = false, searchSection = null, preservationReason = "由角色页设置独立管理，外观分类恢复保留"),
    PersonalizationField("characterShowRating", "角色评分显示", "character", AppearanceKeys.CHARACTER_SHOW_RATING, entryPoint = "角色页设置", resettable = false, searchSection = null, preservationReason = "由角色页设置独立管理，外观分类恢复保留"),
)

internal val trackerFields = listOf(
    PersonalizationField("homeModuleOrder", "首页模块顺序", "layout", TrackerKeys.HOME_MODULE_ORDER, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showContinueWatching", "阅读进度", "layout", TrackerKeys.SHOW_CONTINUE_WATCHING, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showRecentAdded", "最近添加", "layout", TrackerKeys.SHOW_RECENT_ADDED, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showIncompleteMetadata", "待补资料", "layout", TrackerKeys.SHOW_INCOMPLETE, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showHomeCalendar", "今日排期", "layout", TrackerKeys.SHOW_HOME_CALENDAR, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showWeeklyRecap", "本周回顾", "layout", TrackerKeys.SHOW_WEEKLY_RECAP, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showRecentPlayback", "最近观看", "layout", TrackerKeys.SHOW_RECENT_PLAYBACK, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showStandaloneBookshelf", "独立书架", "layout", TrackerKeys.SHOW_STANDALONE_BOOKSHELF, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("groupSeriesOnHome", "系列归组", "layout", TrackerKeys.GROUP_SERIES_ON_HOME, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("homeBottomScope", "书库范围", "layout", TrackerKeys.HOME_BOTTOM_SCOPE, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("bentoCollectionLayout", "分区书库样式", "layout", TrackerKeys.BENTO_COLLECTION_LAYOUT, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("timelineGroupField", "时间线分组", "layout", TrackerKeys.TIMELINE_GROUP_FIELD, entryPoint = "设置 → 首页与详情"),
    PersonalizationField("showStatusCount", "状态数量", "card", TrackerKeys.SHOW_STATUS_COUNT, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showSubjectType", "卡片作品类型", "card", TrackerKeys.SHOW_SUBJECT_TYPE, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showSeriesCount", "卡片系列数量", "card", TrackerKeys.SHOW_SERIES_COUNT, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showUpdateWeekday", "卡片更新日", "card", TrackerKeys.SHOW_UPDATE_WEEKDAY, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showCoverStatus", "封面状态", "card", TrackerKeys.SHOW_COVER_STATUS, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("statusBadgeBackground", "状态徽章底色", "card", TrackerKeys.STATUS_BADGE_BACKGROUND, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("statusBadgeCustomColor", "自选徽章颜色", "card", TrackerKeys.STATUS_BADGE_CUSTOM_COLOR, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showCoverRating", "封面评分", "card", TrackerKeys.SHOW_COVER_RATING, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showCoverProgress", "封面进度", "card", TrackerKeys.SHOW_COVER_PROGRESS, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showCoverSubjectType", "封面作品类型", "card", TrackerKeys.SHOW_COVER_SUBJECT_TYPE, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showCoverSeriesCount", "封面系列数量", "card", TrackerKeys.SHOW_COVER_SERIES_COUNT, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("showCoverUpdateWeekday", "封面更新日", "card", TrackerKeys.SHOW_COVER_UPDATE_WEEKDAY, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("progressPlacement", "卡片进度位置", "card", TrackerKeys.PROGRESS_PLACEMENT, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("hiddenHomeStatusIds", "首页状态栏目", "card", TrackerKeys.HIDDEN_HOME_STATUSES, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("hiddenActionStatusIds", "修改状态菜单", "card", TrackerKeys.HIDDEN_ACTION_STATUSES, entryPoint = "设置 → 收藏卡片与封面"),
    PersonalizationField("infoScale", "信息缩放", "cover", TrackerKeys.INFO_SCALE, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("infoOpacity", "信息透明度", "cover", TrackerKeys.INFO_OPACITY, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("infoTextOpacity", "文字透明度", "cover", TrackerKeys.INFO_TEXT_OPACITY, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("infoDarkBackgroundOpacity", "黑色信息框", "cover", TrackerKeys.INFO_DARK_BACKGROUND_OPACITY, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("infoLightBackgroundOpacity", "白色信息框", "cover", TrackerKeys.INFO_LIGHT_BACKGROUND_OPACITY, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("infoCornerDp", "信息框圆角", "cover", TrackerKeys.INFO_CORNER_DP, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("coverCornerDp", "封面圆角", "cover", TrackerKeys.COVER_CORNER_DP, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("coverImageOpacity", "封面透明度", "cover", TrackerKeys.COVER_IMAGE_OPACITY, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("coverSaturation", "封面饱和度", "cover", TrackerKeys.COVER_SATURATION, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("coverFitMode", "封面适配", "cover", TrackerKeys.COVER_FIT_MODE, entryPoint = "设置 → 封面与信息层"),
    PersonalizationField("defaultStartStatus", "收藏默认状态", "library", TrackerKeys.DEFAULT_START_STATUS, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
    PersonalizationField("lastSelectedStatus", "收藏上次状态", "library", TrackerKeys.LAST_SELECTED_STATUS, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
    PersonalizationField("lastSubjectType", "收藏上次分类", "library", TrackerKeys.LAST_SUBJECT_TYPE, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
    PersonalizationField("lastSortKey", "收藏上次排序", "library", TrackerKeys.LAST_SORT_KEY, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
    PersonalizationField("sortAscending", "收藏排序方向", "library", TrackerKeys.SORT_ASCENDING, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
    PersonalizationField("autoSyncNetworkCovers", "自动同步网络封面", "library", TrackerKeys.AUTO_SYNC_NETWORK_COVERS, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
    PersonalizationField("coverProgressAlpha", "封面进度不透明度", "library", TrackerKeys.COVER_PROGRESS_ALPHA, entryPoint = "收藏页 → 筛选与布局", resettable = false, searchSection = null, preservationReason = "收藏页独立设置或浏览记忆，分类恢复保留"),
)

internal val personalizationFields = linkedMapOf("appearance" to appearanceFields, "tracker" to trackerFields)

internal fun findPersonalizationControl(query: String): PersonalizationField? {
    val name = query.trim()
    if (name.isEmpty()) return null
    return personalizationFields.values.asSequence().flatten().firstOrNull { field ->
        field.control?.let { control ->
            control.key.equals(name, ignoreCase = true) ||
                control.title.equals(name, ignoreCase = true) ||
                control.aliases.any { it.equals(name, ignoreCase = true) }
        } == true
    }
}

internal fun personalizationCategoryTitle(key: String): String =
    personalizationSections.firstOrNull { it.key == key }?.title ?: when (key) {
        "maintenance" -> "帮助与维护"
        "statistics" -> "统计页设置"
        "community" -> "社区页设置"
        "tier" -> "排行榜设置"
        "character" -> "角色页设置"
        "library" -> "收藏页设置"
        "discovery" -> "发现与来源设置"
        "calendar" -> "日历偏好"
        "editor" -> "编辑偏好"
        "branding" -> "品牌与启动"
        else -> "其他个性化设置"
    }
