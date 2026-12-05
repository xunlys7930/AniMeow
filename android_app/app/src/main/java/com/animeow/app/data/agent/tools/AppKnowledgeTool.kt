package com.animeow.app.data.agent.tools

import com.animeow.app.ui.manual.manualSections
import com.animeow.app.ui.manual.version218GuideEntries
import org.json.JSONArray
import org.json.JSONObject

internal data class MobileSettingMeta(
    val key: String,
    val label: String,
    val sectionLabel: String,
    val allowedValues: String,
    val description: String,
    val keywords: List<String>,
)

internal val MOBILE_SETTINGS_REGISTRY: List<MobileSettingMeta> = listOf(
    MobileSettingMeta(
        key = "themeMode",
        label = "深浅色模式",
        sectionLabel = "外观与配色",
        allowedValues = "system（跟随系统）、light（浅色）、dark（深色）",
        description = "切换全局浅色、深色或跟随系统主题。",
        keywords = listOf("主题", "深色", "浅色", "黑夜", "夜间", "护眼", "theme", "dark", "light"),
    ),
    MobileSettingMeta(
        key = "appStyle",
        label = "整体视觉风格",
        sectionLabel = "外观与配色",
        allowedValues = "miuix（默认大圆角）、anime_dynamic（二次元元气）、cyber_glass（赛博玻璃）、retro_pixel（复古像素）",
        description = "切换整体界面视觉语言与氛围风格。",
        keywords = listOf("风格", "视觉", "赛博", "元气", "像素", "miuix", "style"),
    ),
    MobileSettingMeta(
        key = "homeLayout",
        label = "收藏首页布局",
        sectionLabel = "页面与卡片",
        allowedValues = "bento（智能聚合）、card_feed（精致卡片流）、poster_wall（沉浸海报墙）、compact_index（紧凑索引）、time_line（年月时间线）",
        description = "控制收藏首页的列表/网格/聚合模块排布形态。",
        keywords = listOf("首页", "布局", "海报墙", "卡片流", "聚合", "时间线", "layout"),
    ),
    MobileSettingMeta(
        key = "detailLayout",
        label = "作品详情布局",
        sectionLabel = "页面与卡片",
        allowedValues = "classic（经典资料卡）、dashboard（进度看板）、magazine（杂志叙事）、minimal（极简阅读）、theater（海报剧场）",
        description = "控制作品详情页的信息组织与封面构图。",
        keywords = listOf("详情", "布局", "看板", "杂志", "极简", "海报剧场", "detail"),
    ),
    MobileSettingMeta(
        key = "contentDensity",
        label = "界面内容密度",
        sectionLabel = "页面与卡片",
        allowedValues = "comfortable（舒适）、compact（紧凑）、spacious（宽松）",
        description = "控制卡片、封面与列表留白密度。",
        keywords = listOf("密度", "紧凑", "宽松", "间距", "density"),
    ),
    MobileSettingMeta(
        key = "motionLevel",
        label = "界面动效强度",
        sectionLabel = "视觉与动效",
        allowedValues = "full（完整动效）、reduced（精简动效）、none（关闭装饰动效）",
        description = "调整页面转场和装饰动画强度，觉得晃动或想省电可调为 reduced 或 none。",
        keywords = listOf("动效", "动画", "流畅", "省电", "卡顿", "motion"),
    ),
    MobileSettingMeta(
        key = "fontScale",
        label = "全局文字大小",
        sectionLabel = "字体与阅读",
        allowedValues = "0.8 ～ 1.4 之间的数字（1.0 为标准大小）",
        description = "放大或缩小应用内文字显示比例。",
        keywords = listOf("字号", "字体", "大小", "太小", "太大", "缩放", "font"),
    ),
    MobileSettingMeta(
        key = "gridColumns",
        label = "收藏网格列数",
        sectionLabel = "页面与卡片",
        allowedValues = "2 ～ 6 之间的整数（常见 2 或 3）",
        description = "调整海报墙或网格模式下每行显示的作品数量。",
        keywords = listOf("列数", "网格", "几列", "每行", "columns"),
    ),
    MobileSettingMeta(
        key = "navigationBarStyle",
        label = "底部导航栏样式",
        sectionLabel = "导航与启动",
        allowedValues = "floating（悬浮胶囊）、liquid_glass（液态玻璃）、minimal（极简线条）、default（经典底栏）",
        description = "切换底部导航栏外形风格。",
        keywords = listOf("底栏", "导航", "胶囊", "玻璃", "样式", "navigation"),
    ),
    MobileSettingMeta(
        key = "autoCompleteStatus",
        label = "满集自动标为看完",
        sectionLabel = "操作与反馈",
        allowedValues = "true / false",
        description = "当已看集数达到已知总集数时是否自动切换为完成状态。",
        keywords = listOf("自动完成", "看完", "满集", "进度", "状态"),
    ),
    MobileSettingMeta(
        key = "hapticFeedback",
        label = "触觉震动反馈",
        sectionLabel = "操作与反馈",
        allowedValues = "true / false",
        description = "操作确认或点按时是否触发轻微震动反馈。",
        keywords = listOf("震动", "触觉", "振动", "反馈", "haptic"),
    ),
    MobileSettingMeta(
        key = "soundFeedback",
        label = "操作提示音效",
        sectionLabel = "操作与反馈",
        allowedValues = "true / false",
        description = "点击或确认操作时是否播放轻柔提示音。",
        keywords = listOf("声音", "音效", "提示音", "sound"),
    ),
    MobileSettingMeta(
        key = "cardSwipeActionsEnabled",
        label = "卡片左右滑动快捷操作",
        sectionLabel = "操作与反馈",
        allowedValues = "true / false",
        description = "是否在收藏列表卡片上开启左右滑动记集或切状态手势。",
        keywords = listOf("滑动", "左滑", "右滑", "手势", "swipe"),
    ),
    MobileSettingMeta(
        key = "highContrast",
        label = "增强文字可读性",
        sectionLabel = "外观与配色",
        allowedValues = "true / false",
        description = "提高文字与表面之间的对比度，适合弱视或强光环境。",
        keywords = listOf("对比度", "清晰", "可读性", "辅助", "contrast"),
    ),
    MobileSettingMeta(
        key = "groupSeriesOnHome",
        label = "首页按系列折叠聚合",
        sectionLabel = "收藏整理",
        allowedValues = "true / false",
        description = "控制收藏首页是否将同一系列的多季作品折叠为一张系列卡片。",
        keywords = listOf("系列", "折叠", "聚合", "分组", "多季"),
    ),
    MobileSettingMeta(
        key = "themeColor",
        label = "独立主题色",
        sectionLabel = "主题与配色",
        allowedValues = "#RRGGBB 十六进制色值或常见中文色名（如 粉红色、樱花粉、蓝色、紫色、绿色）；传 null 或 \"default\" 可恢复与强调色联动",
        description = "独立设置页面、卡片与通用控件的主题色。",
        keywords = listOf("主题色", "颜色", "配色", "粉色", "粉红", "蓝色", "themeColor", "独立主题色"),
    ),
    MobileSettingMeta(
        key = "accentColor",
        label = "强调色",
        sectionLabel = "主题与配色",
        allowedValues = "#RRGGBB 十六进制色值或常见中文色名（如 蓝色、天蓝、粉红色、紫色、橙色）；传 null 或 \"default\" 恢复默认",
        description = "设置导航高亮、指定图标与评分强调色。",
        keywords = listOf("强调色", "颜色", "配色", "蓝色", "粉色", "accentColor"),
    ),
    MobileSettingMeta(
        key = "useDynamicColor",
        label = "系统动态取色",
        sectionLabel = "主题与配色",
        allowedValues = "true / false",
        description = "是否跟随 Android 系统壁纸动态取色（Android 12+ 生效）。",
        keywords = listOf("动态色", "莫奈", "壁纸取色", "系统取色"),
    ),
    MobileSettingMeta(
        key = "randomAccentOnLaunch",
        label = "每次启动随机强调色",
        sectionLabel = "主题与配色",
        allowedValues = "true / false",
        description = "开启后每次启动应用随机更换强调色。",
        keywords = listOf("随机", "强调色", "启动随机"),
    ),
    MobileSettingMeta(
        key = "cornerScale",
        label = "全局圆角比例",
        sectionLabel = "页面与卡片",
        allowedValues = "0.5 ～ 1.5 之间的数字（1.0 为标准圆角）",
        description = "调整卡片、按钮和弹窗的圆角大小。",
        keywords = listOf("圆角", "方角", "弧度", "corner"),
    ),
    MobileSettingMeta(
        key = "navigationLabelMode",
        label = "底栏文字标签显示",
        sectionLabel = "导航与启动",
        allowedValues = "selected（仅选中时显示）、always（始终显示）、icons_only（仅图标）",
        description = "控制底部导航栏各标签文字的显示方式。",
        keywords = listOf("底栏文字", "标签显示", "仅图标", "导航标签"),
    ),
    MobileSettingMeta(
        key = "showDiscovery",
        label = "底栏显示发现",
        sectionLabel = "导航与启动",
        allowedValues = "true / false（底栏可见入口总数为 2 ～ 6 个）",
        description = "控制是否在底部导航栏显示「发现」入口。",
        keywords = listOf("发现", "底栏", "导航", "显示发现"),
    ),
    MobileSettingMeta(
        key = "showCalendar",
        label = "底栏显示日历",
        sectionLabel = "导航与启动",
        allowedValues = "true / false（底栏可见入口总数为 2 ～ 6 个）",
        description = "控制是否在底部导航栏显示「日历」入口。",
        keywords = listOf("日历", "底栏", "导航", "显示日历"),
    ),
    MobileSettingMeta(
        key = "showCommunity",
        label = "底栏显示社区",
        sectionLabel = "导航与启动",
        allowedValues = "true / false（底栏可见入口总数为 2 ～ 6 个）",
        description = "控制是否在底部导航栏显示「社区」入口。",
        keywords = listOf("社区", "底栏", "导航", "显示社区", "添加社区"),
    ),
    MobileSettingMeta(
        key = "showStatistics",
        label = "底栏显示统计",
        sectionLabel = "导航与启动",
        allowedValues = "true / false（底栏可见入口总数为 2 ～ 6 个）",
        description = "控制是否在底部导航栏显示「统计」入口。",
        keywords = listOf("统计", "底栏", "导航", "显示统计"),
    ),
    MobileSettingMeta(
        key = "showAssistant",
        label = "底栏显示助手",
        sectionLabel = "导航与启动",
        allowedValues = "true / false（底栏可见入口总数为 2 ～ 6 个）",
        description = "控制是否将「助手」加入底部导航栏。",
        keywords = listOf("助手", "底栏", "导航", "显示助手"),
    ),
    MobileSettingMeta(
        key = "navigationOrder",
        label = "底部导航栏顺序",
        sectionLabel = "导航与启动",
        allowedValues = "路由数组（可传中文或英文键）：tracker(追番)、discovery(发现)、calendar(日历)、community(社区)、statistics(统计)、assistant(助手)、profile(我的)",
        description = "自定义底部导航栏各入口的排列顺序，只需传入想排在前面的顺序或完整顺序。",
        keywords = listOf("导航顺序", "底栏顺序", "排序", "移动", "放到前面", "助手", "我的"),
    ),
    MobileSettingMeta(
        key = "startDestination",
        label = "应用启动默认页",
        sectionLabel = "导航与启动",
        allowedValues = "tracker(追番)、discovery(发现)、calendar(日历)、community(社区)、statistics(统计)、assistant(助手)、profile(我的)",
        description = "设置打开应用时默认进入的首页标签（须为当前可见的底栏入口）。",
        keywords = listOf("启动页", "默认页", "启动落点", "首页"),
    ),
    MobileSettingMeta(
        key = "showAgentEntryInHome",
        label = "首页顶部助手入口",
        sectionLabel = "导航与启动",
        allowedValues = "true / false",
        description = "控制是否在收藏页顶栏显示 AI 助手入口。",
        keywords = listOf("助手入口", "首页入口", "顶栏"),
    ),
    MobileSettingMeta(
        key = "showAgentEntryInProfile",
        label = "我的页助手入口",
        sectionLabel = "导航与启动",
        allowedValues = "true / false",
        description = "控制是否在「我的」页顶栏显示 AI 助手入口。",
        keywords = listOf("助手入口", "我的页"),
    ),
    MobileSettingMeta(
        key = "showAgentEntryInDetail",
        label = "详情页助手入口",
        sectionLabel = "导航与启动",
        allowedValues = "true / false",
        description = "控制是否在作品详情页顶栏显示「问 AI 助手」入口。",
        keywords = listOf("助手入口", "详情页", "问助手"),
    ),
    MobileSettingMeta(
        key = "exitBehavior",
        label = "返回键退出方式",
        sectionLabel = "操作与反馈",
        allowedValues = "double_press（双击返回）、confirm_dialog（弹窗确认）、direct（直接退出）",
        description = "控制在首页按系统返回键时的退出方式。",
        keywords = listOf("退出", "双击退出", "返回键", "退出方式"),
    ),
    MobileSettingMeta(
        key = "predictiveBackEnabled",
        label = "预测性返回手势预览",
        sectionLabel = "操作与反馈",
        allowedValues = "true / false",
        description = "返回手势滑动时是否显示上一页预览动画。",
        keywords = listOf("返回手势", "预测性返回", "手势预览"),
    ),
    MobileSettingMeta(
        key = "showTitle",
        label = "卡片显示作品标题",
        sectionLabel = "收藏卡片与封面",
        allowedValues = "true / false",
        description = "控制收藏列表卡片是否显示标题。",
        keywords = listOf("卡片", "标题", "显示标题"),
    ),
    MobileSettingMeta(
        key = "showStatus",
        label = "卡片显示观看状态",
        sectionLabel = "收藏卡片与封面",
        allowedValues = "true / false",
        description = "控制收藏列表卡片是否显示状态角标。",
        keywords = listOf("卡片", "状态", "显示状态"),
    ),
    MobileSettingMeta(
        key = "showRating",
        label = "卡片显示个人评分",
        sectionLabel = "收藏卡片与封面",
        allowedValues = "true / false",
        description = "控制收藏列表卡片是否显示个人评分。",
        keywords = listOf("卡片", "评分", "显示评分"),
    ),
    MobileSettingMeta(
        key = "showProgress",
        label = "卡片显示观看进度",
        sectionLabel = "收藏卡片与封面",
        allowedValues = "true / false",
        description = "控制收藏列表卡片是否显示当前进度。",
        keywords = listOf("卡片", "进度", "显示进度"),
    ),
)

internal class QueryAppKnowledgeTool : AgentTool {
    override val name = "query_app_knowledge"
    override val statusHint = "正在查阅应用手册与设置项…"
    override val isParallelSafeReadOnly = true
    override val description = "检索追番喵手机端功能使用手册、入口路径以及可调整设置项的合法取值与当前值。修改任何设置前应先调用本工具核对。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("topic", JSONObject().put("type", "string").put("description", "查询关键词，如「深色模式」「系列」「Bangumi」「字体」；留空则返回常用索引"))
                .put("include_current_settings", JSONObject().put("type", "boolean").put("description", "是否附带全部可调设置的当前值快照，默认 false")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val topic = args.optString("topic").trim()
        val includeSnapshot = args.optBoolean("include_current_settings", false)
        val appearance = ctx.appearancePreferences?.snapshot()
        val tracker = ctx.trackerPreferences?.snapshot()

        fun currentValFor(key: String): Any? = when (key) {
            "themeMode" -> appearance?.themeMode?.storageKey
            "appStyle" -> appearance?.appStyle?.storageKey
            "homeLayout" -> appearance?.homeLayout?.storageKey
            "detailLayout" -> appearance?.detailLayout?.storageKey
            "contentDensity" -> appearance?.contentDensity?.storageKey
            "motionLevel" -> appearance?.motionLevel?.storageKey
            "fontScale" -> appearance?.fontScale
            "gridColumns" -> appearance?.gridColumns
            "navigationBarStyle" -> appearance?.navigationBarStyle?.storageKey
            "autoCompleteStatus" -> appearance?.autoCompleteStatus
            "hapticFeedback" -> appearance?.hapticFeedback
            "soundFeedback" -> appearance?.soundFeedback
            "cardSwipeActionsEnabled" -> appearance?.cardSwipeActionsEnabled
            "highContrast" -> appearance?.highContrast
            "groupSeriesOnHome" -> tracker?.groupSeriesOnHome
            "themeColor" -> appearance?.themeColor?.let { String.format("#%06X", (it and 0xFFFFFFL)) }
            "accentColor" -> appearance?.accentColor?.let { String.format("#%06X", (it and 0xFFFFFFL)) }
            "useDynamicColor" -> appearance?.useDynamicColor
            "randomAccentOnLaunch" -> appearance?.randomAccentOnLaunch
            "cornerScale" -> appearance?.cornerScale
            "navigationLabelMode" -> appearance?.navigationLabelMode?.storageKey
            "showDiscovery" -> appearance?.showDiscovery
            "showCalendar" -> appearance?.showCalendar
            "showCommunity" -> appearance?.showCommunity
            "showStatistics" -> appearance?.showStatistics
            "showAssistant" -> appearance?.showAssistant
            "navigationOrder" -> appearance?.navigationOrder?.let { JSONArray(it) }
            "startDestination" -> appearance?.startDestination
            "showAgentEntryInHome" -> appearance?.showAgentEntryInHome
            "showAgentEntryInProfile" -> appearance?.showAgentEntryInProfile
            "showAgentEntryInDetail" -> appearance?.showAgentEntryInDetail
            "exitBehavior" -> appearance?.exitBehavior?.storageKey
            "predictiveBackEnabled" -> appearance?.predictiveBackEnabled
            "showTitle" -> appearance?.showTitle
            "showStatus" -> appearance?.showStatus
            "showRating" -> appearance?.showRating
            "showProgress" -> appearance?.showProgress
            else -> null
        }

        val q = topic.lowercase()
        val tokens = q.split(Regex("[\\s,，、]+")).filter(String::isNotBlank)

        val matchedSettings = JSONArray()
        for (meta in MOBILE_SETTINGS_REGISTRY) {
            val hit = tokens.isEmpty() ||
                meta.key.lowercase().contains(q) ||
                meta.label.lowercase().contains(q) ||
                meta.description.lowercase().contains(q) ||
                meta.keywords.any { k ->
                    val kl = k.lowercase()
                    q.contains(kl) || tokens.any { t -> kl.contains(t) || t.contains(kl) }
                }
            if (hit) {
                matchedSettings.put(
                    JSONObject()
                        .put("key", meta.key)
                        .put("label", meta.label)
                        .put("sectionLabel", meta.sectionLabel)
                        .put("allowedValues", meta.allowedValues)
                        .put("description", meta.description)
                        .put("currentValue", currentValFor(meta.key) ?: JSONObject.NULL),
                )
            }
        }

        val allManualEntries = manualSections().flatMap { sec ->
            sec.entries.map { sec.title to it }
        } + version218GuideEntries().map { "2.1.8+ 功能导览" to it }

        val matchedGuides = JSONArray()
        for ((sectionTitle, entry) in allManualEntries) {
            val hit = tokens.isEmpty() ||
                entry.title.lowercase().contains(q) ||
                entry.description.lowercase().contains(q) ||
                entry.keywords.lowercase().split(',', ' ', '，').any { k ->
                    val kl = k.trim()
                    kl.isNotEmpty() && (q.contains(kl) || tokens.any { t -> kl.contains(t) || t.contains(kl) })
                }
            if (hit) {
                matchedGuides.put(
                    JSONObject()
                        .put("section", sectionTitle)
                        .put("title", entry.title)
                        .put("location", entry.location)
                        .put("summary", entry.description),
                )
                if (matchedGuides.length() >= 12) break
            }
        }

        if (tokens.isNotEmpty() && matchedSettings.length() == 0 && matchedGuides.length() == 0) {
            val available = JSONArray(
                MOBILE_SETTINGS_REGISTRY.map { m ->
                    JSONObject().put("key", m.key).put("label", m.label).put("sectionLabel", m.sectionLabel)
                },
            )
            return ToolExecutionResult.ok(
                JSONObject()
                    .put("unmatched", true)
                    .put("matchedSettings", JSONArray())
                    .put("matchedGuides", JSONArray())
                    .put("availableSettings", available)
                    .put("note", "未精确命中，可按 availableSettings.key 或换个关键词再次查询。"),
            )
        }

        val result = JSONObject()
            .put("matchedSettings", matchedSettings)
            .put("matchedGuides", matchedGuides)
        if (includeSnapshot) {
            val snap = JSONObject()
            MOBILE_SETTINGS_REGISTRY.forEach { m ->
                snap.put(m.key, currentValFor(m.key) ?: JSONObject.NULL)
            }
            result.put("currentSettingsSnapshot", snap)
        }
        return ToolExecutionResult.ok(result)
    }
}
