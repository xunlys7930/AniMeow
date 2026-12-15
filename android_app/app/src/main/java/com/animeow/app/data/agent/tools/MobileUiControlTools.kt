package com.animeow.app.data.agent.tools

import com.animeow.app.data.preferences.findPersonalizationControl

import com.animeow.app.data.agent.db.AgentUiActionEntity
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.preferences.TrackerPreferences
import com.animeow.app.ui.theme.AppStyle
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.theme.ExitBehavior
import com.animeow.app.ui.theme.HomeLayout
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.NavigationBarStyle
import com.animeow.app.ui.theme.NavigationLabelMode
import com.animeow.app.ui.theme.ThemeMode
import com.animeow.app.ui.theme.canSetNavigationDestinationVisible
import com.animeow.app.ui.theme.isNavigationDestinationVisible
import com.animeow.app.ui.theme.parseNavigationOrder
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

private val NAMED_COLOR_PALETTE: Map<String, Long> = mapOf(
    "粉红" to 0xFFEC4899L,
    "粉红色" to 0xFFEC4899L,
    "粉色" to 0xFFEC4899L,
    "樱花粉" to 0xFFF472B6L,
    "桃粉" to 0xFFF43F5EL,
    "pink" to 0xFFEC4899L,
    "红" to 0xFFEF4444L,
    "红色" to 0xFFEF4444L,
    "red" to 0xFFEF4444L,
    "橙" to 0xFFF97316L,
    "橙色" to 0xFFF97316L,
    "orange" to 0xFFF97316L,
    "黄" to 0xFFEAB308L,
    "黄色" to 0xFFEAB308L,
    "yellow" to 0xFFEAB308L,
    "绿" to 0xFF22C55EL,
    "绿色" to 0xFF22C55EL,
    "薄荷绿" to 0xFF10B981L,
    "green" to 0xFF22C55EL,
    "青" to 0xFF06B6D4L,
    "青色" to 0xFF06B6D4L,
    "cyan" to 0xFF06B6D4L,
    "蓝" to 0xFF3B82F6L,
    "蓝色" to 0xFF3B82F6L,
    "天蓝" to 0xFF0EA5E9L,
    "天蓝色" to 0xFF0EA5E9L,
    "深蓝" to 0xFF2563EBL,
    "blue" to 0xFF3B82F6L,
    "紫" to 0xFF8B5CF6L,
    "紫色" to 0xFF8B5CF6L,
    "紫罗兰" to 0xFF7C3AEDL,
    "purple" to 0xFF8B5CF6L,
    "灰" to 0xFF64748BL,
    "灰色" to 0xFF64748BL,
    "gray" to 0xFF64748BL,
    "grey" to 0xFF64748BL,
    "棕" to 0xFF92400EL,
    "棕色" to 0xFF92400EL,
    "brown" to 0xFF92400EL,
)

/** Returns `(valid, argbOrNull)`. */
internal fun parseColorSettingInput(raw: Any?): Pair<Boolean, Long?> {
    if (raw == null || raw === JSONObject.NULL) return true to null
    if (raw is Number) {
        val v = raw.toLong()
        return true to ((v and 0xFFFFFFL) or 0xFF000000L)
    }
    val text = (raw as? String)?.trim() ?: return false to null
    if (text.isEmpty() || text.equals("null", ignoreCase = true) ||
        text.equals("default", ignoreCase = true) ||
        text.equals("linked", ignoreCase = true) ||
        text == "默认" || text == "跟随" || text == "联动"
    ) {
        return true to null
    }
    NAMED_COLOR_PALETTE[text.lowercase()]?.let { return true to it }
    val hex = text.removePrefix("#").removePrefix("0x").removePrefix("0X")
    if (hex.length == 6 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return true to (hex.toLong(16) or 0xFF000000L)
    }
    if (hex.length == 8 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return true to ((hex.toLong(16) and 0xFFFFFFL) or 0xFF000000L)
    }
    return false to null
}

internal fun parseNavigationRouteToken(raw: String): String? = when (raw.trim().lowercase()) {
    "tracker", "追番", "收藏", "首页" -> "tracker"
    "discovery", "发现", "找番" -> "discovery"
    "calendar", "日历", "放送" -> "calendar"
    "community", "社区", "群聊" -> "community"
    "statistics", "统计", "数据" -> "statistics"
    "assistant", "助手", "ai", "ai助手", "ai 助手" -> "assistant"
    "profile", "我的", "个人中心" -> "profile"
    else -> null
}

internal fun resolveNavigationRouteTarget(
    target: String,
    section: String?,
    query: String?,
): Triple<String, String?, String?> {
    val cleanTarget = target.trim().lowercase()
    val cleanSection = section?.trim()?.takeIf(String::isNotEmpty)
    val cleanQuery = query?.trim()?.takeIf(String::isNotEmpty)

    if (cleanTarget != "settings" && cleanTarget != "customization") {
        return Triple(cleanTarget, cleanSection, cleanQuery)
    }

    val control = cleanQuery?.let(::findPersonalizationControl)
    if (control != null) return Triple("customization", control.searchSection, control.control?.title)

    val probe = (cleanSection ?: cleanQuery).orEmpty().trim().lowercase()
    val mapped: Pair<String, String>? = when (probe) {
        "导航与启动", "navigation", "导航", "底栏入口", "底栏顺序", "导航顺序", "启动页", "显示社区", "显示助手" ->
            "customization" to "navigation"
        "操作与反馈", "behavior", "操作", "手势", "返回", "触感", "反馈" ->
            "customization" to "behavior"
        "主题与配色", "外观与配色", "visual", "主题", "配色", "颜色", "主题色", "强调色" ->
            "customization" to "visual"
        "功能图标", "icons", "图标" ->
            "customization" to "icons"
        "首页与详情", "layout", "布局", "密度" ->
            "customization" to "layout"
        "字体与阅读", "size", "字体", "字号" ->
            "customization" to "size"
        "收藏卡片与封面", "card", "卡片" ->
            "customization" to "card"
        "封面与信息层", "cover", "封面" ->
            "customization" to "cover"
        "视觉动效", "视觉与动效", "motion", "动效" ->
            "customization" to "motion"
        "底栏外形", "nav", "底栏样式" ->
            "customization" to "nav"
        "个性化配置", "profile", "配置档案", "视觉方案" ->
            "customization" to "profile"
        "页面与卡片", "pages" ->
            "customization" to "pages"
        "外观与阅读", "appearance" ->
            "customization" to "visual"
        "账号与数据", "账号与同步", "data", "account", "备份" ->
            "settings" to "data"
        "工具与内容", "tools", "community", "widget", "社区", "桌面小组件" ->
            "settings" to "tools"
        "帮助与维护", "help", "维护", "诊断" ->
            "settings" to "help"
        else -> null
    }

    if (mapped != null) {
        val (resolvedTarget, resolvedSection) = mapped
        // Clear redundant query matching the section label so CustomizationScreen opens the section directly instead of search mode.
        val nextQuery = if (cleanQuery != null && cleanQuery.equals(cleanSection, ignoreCase = true)) {
            null
        } else if (resolvedTarget == "customization" && cleanQuery != null && cleanQuery.lowercase() == probe) {
            null
        } else {
            cleanQuery
        }
        return Triple(resolvedTarget, resolvedSection, nextQuery)
    }

    return Triple(cleanTarget, cleanSection, cleanQuery)
}

internal object SettingsPatchApplier {
    private val allowedThemeModes = setOf("system", "light", "dark")
    private val allowedAppStyles = setOf("miuix", "anime_dynamic", "cyber_glass", "retro_pixel")
    private val allowedHomeLayouts = setOf("bento", "card_feed", "poster_wall", "compact_index", "time_line")
    private val allowedDetailLayouts = setOf("classic", "dashboard", "magazine", "minimal", "theater")
    private val allowedDensities = setOf("comfortable", "compact", "spacious")
    private val allowedMotions = MotionLevel.choices.map { it.storageKey }.toSet()
    private val allowedNavStyles = setOf("floating", "liquid_glass", "minimal", "default")
    private val allowedNavLabelModes = setOf("selected", "always", "icons_only")
    private val allowedExitBehaviors = setOf("double_press", "confirm_dialog", "direct")

    private val navVisibilityRouteMap = mapOf(
        "showDiscovery" to "discovery",
        "showCalendar" to "calendar",
        "showCommunity" to "community",
        "showStatistics" to "statistics",
        "showAssistant" to "assistant",
    )

    suspend fun validateAndApply(
        patchObj: JSONObject,
        appearancePrefs: AppearancePreferences,
        trackerPrefs: TrackerPreferences,
    ): Result<Triple<JSONObject, JSONObject, String>> {
        val currentApp = appearancePrefs.snapshot()
        val currentTracker = trackerPrefs.snapshot()
        val cleanPatch = JSONObject()
        val revertPatch = JSONObject()
        val changeLabels = mutableListOf<String>()

        val rawEntries = mutableListOf<Pair<String, Any?>>()
        val keys = patchObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key == "patch" || key == "reason") continue
            val valObj = patchObj.opt(key)
            if (MOBILE_SETTINGS_REGISTRY.none { it.key == key }) {
                return Result.failure(IllegalArgumentException("设置项 `$key` 不在允许修改的范围内，请先调用 query_app_knowledge 核对"))
            }
            rawEntries += key to valObj
        }

        if (rawEntries.isEmpty()) {
            return Result.failure(IllegalArgumentException("未提供任何有效的设置修改项"))
        }

        // Order: disable nav tabs before enabling (to respect MAX_VISIBLE_NAVIGATION_DESTINATIONS),
        // and apply useDynamicColor / randomAccentOnLaunch AFTER accentColor so reverts/combos are exact.
        val orderedEntries = rawEntries.sortedWith(
            compareBy<Pair<String, Any?>> { (k, v) ->
                when {
                    k in navVisibilityRouteMap && v == false -> 0
                    k in navVisibilityRouteMap && v == true -> 1
                    k == "navigationOrder" -> 2
                    k == "startDestination" -> 3
                    k == "accentColor" -> 4
                    k == "useDynamicColor" || k == "randomAccentOnLaunch" -> 5
                    else -> 2
                }
            },
        )

        var accentColorModifiedToNonNull = false
        val explicitKeys = rawEntries.map { it.first }.toSet()

        for ((key, valObj) in orderedEntries) {
            val meta = MOBILE_SETTINGS_REGISTRY.first { it.key == key }
            when (key) {
                "themeMode" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedThemeModes }
                        ?: return Result.failure(IllegalArgumentException("themeMode 仅支持 system / light / dark"))
                    revertPatch.put(key, currentApp.themeMode.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setThemeMode(ThemeMode.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "appStyle" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedAppStyles }
                        ?: return Result.failure(IllegalArgumentException("appStyle 仅支持 miuix / anime_dynamic / cyber_glass / retro_pixel"))
                    revertPatch.put(key, currentApp.appStyle.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setAppStyle(AppStyle.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "homeLayout" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedHomeLayouts }
                        ?: return Result.failure(IllegalArgumentException("homeLayout 仅支持 bento / card_feed / poster_wall / compact_index / time_line"))
                    revertPatch.put(key, currentApp.homeLayout.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setHomeLayout(HomeLayout.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "detailLayout" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedDetailLayouts }
                        ?: return Result.failure(IllegalArgumentException("detailLayout 仅支持 classic / dashboard / magazine / minimal / theater"))
                    revertPatch.put(key, currentApp.detailLayout.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setDetailLayout(DetailLayout.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "contentDensity" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedDensities }
                        ?: return Result.failure(IllegalArgumentException("contentDensity 仅支持 comfortable / compact / spacious"))
                    revertPatch.put(key, currentApp.contentDensity.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setContentDensity(ContentDensity.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "motionLevel" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedMotions }
                        ?: return Result.failure(IllegalArgumentException("motionLevel 仅支持 full / reduced"))
                    revertPatch.put(key, currentApp.motionLevel.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setMotionLevel(MotionLevel.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "fontScale" -> {
                    val num = (valObj as? Number)?.toFloat()
                        ?.takeIf { it.isFinite() && it in 0.8f..1.4f }
                        ?: return Result.failure(IllegalArgumentException("fontScale 需在 0.8 到 1.4 之间"))
                    revertPatch.put(key, currentApp.fontScale.toDouble())
                    cleanPatch.put(key, num.toDouble())
                    appearancePrefs.setFontScale(num)
                    changeLabels += "${meta.label} -> ${String.format("%.2f", num)}"
                }
                "cornerScale" -> {
                    val num = (valObj as? Number)?.toFloat()
                        ?.takeIf { it.isFinite() && it in 0.5f..1.5f }
                        ?: return Result.failure(IllegalArgumentException("cornerScale 需在 0.5 到 1.5 之间"))
                    revertPatch.put(key, currentApp.cornerScale.toDouble())
                    cleanPatch.put(key, num.toDouble())
                    appearancePrefs.setCornerScale(num)
                    changeLabels += "${meta.label} -> ${String.format("%.2f", num)}"
                }
                "gridColumns" -> {
                    val cols = (valObj as? Number)?.toInt()
                        ?.takeIf { it in 2..6 }
                        ?: return Result.failure(IllegalArgumentException("gridColumns 需为 2 到 6 的整数"))
                    revertPatch.put(key, currentApp.gridColumns)
                    cleanPatch.put(key, cols)
                    appearancePrefs.setGridColumns(cols)
                    changeLabels += "${meta.label} -> $cols 列"
                }
                "navigationBarStyle" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedNavStyles }
                        ?: return Result.failure(IllegalArgumentException("navigationBarStyle 仅支持 floating / liquid_glass / minimal / default"))
                    revertPatch.put(key, currentApp.navigationBarStyle.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setNavigationBarStyle(NavigationBarStyle.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "navigationLabelMode" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedNavLabelModes }
                        ?: return Result.failure(IllegalArgumentException("navigationLabelMode 仅支持 selected / always / icons_only"))
                    revertPatch.put(key, currentApp.navigationLabelMode.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setNavigationLabelMode(NavigationLabelMode.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "exitBehavior" -> {
                    val s = (valObj as? String)?.trim()?.lowercase()
                        ?.takeIf { it in allowedExitBehaviors }
                        ?: return Result.failure(IllegalArgumentException("exitBehavior 仅支持 double_press / confirm_dialog / direct"))
                    revertPatch.put(key, currentApp.exitBehavior.storageKey)
                    cleanPatch.put(key, s)
                    appearancePrefs.setExitBehavior(ExitBehavior.fromStorage(s))
                    changeLabels += "${meta.label} -> $s"
                }
                "showDiscovery", "showCalendar", "showCommunity", "showStatistics", "showAssistant" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("$key 需为布尔值 true/false"))
                    val route = navVisibilityRouteMap.getValue(key)
                    val liveSnap = appearancePrefs.snapshot()
                    if (!liveSnap.canSetNavigationDestinationVisible(route, b)) {
                        val hint = if (b) "底栏最多同时显示 6 个入口，请先隐藏另一个入口后再开启" else "底栏至少需要保留 2 个可见入口"
                        return Result.failure(IllegalArgumentException(hint))
                    }
                    val prevVal = when (key) {
                        "showDiscovery" -> currentApp.showDiscovery
                        "showCalendar" -> currentApp.showCalendar
                        "showCommunity" -> currentApp.showCommunity
                        "showStatistics" -> currentApp.showStatistics
                        else -> currentApp.showAssistant
                    }
                    revertPatch.put(key, prevVal)
                    cleanPatch.put(key, b)
                    when (key) {
                        "showDiscovery" -> appearancePrefs.setShowDiscovery(b)
                        "showCalendar" -> appearancePrefs.setShowCalendar(b)
                        "showCommunity" -> appearancePrefs.setShowCommunity(b)
                        "showStatistics" -> appearancePrefs.setShowStatistics(b)
                        "showAssistant" -> appearancePrefs.setShowAssistant(b)
                    }
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "navigationOrder" -> {
                    val rawList = when (valObj) {
                        is JSONArray -> (0 until valObj.length()).map { valObj.optString(it) }
                        is String -> valObj.split(',', '，', '、', ' ').filter(String::isNotBlank)
                        else -> return Result.failure(IllegalArgumentException("navigationOrder 需为路由数组"))
                    }
                    val parsedRoutes = rawList.mapNotNull(::parseNavigationRouteToken)
                    if (parsedRoutes.isEmpty()) {
                        return Result.failure(IllegalArgumentException("navigationOrder 未包含有效导航项（支持 tracker/discovery/calendar/community/statistics/assistant/profile 或对应中文名）"))
                    }
                    val normalized = parseNavigationOrder(parsedRoutes.joinToString(","))
                    revertPatch.put(key, JSONArray(currentApp.navigationOrder))
                    cleanPatch.put(key, JSONArray(normalized))
                    appearancePrefs.setNavigationOrder(normalized)
                    changeLabels += "${meta.label} -> ${normalized.joinToString(" > ")}"
                }
                "startDestination" -> {
                    val route = (valObj as? String)?.let(::parseNavigationRouteToken)
                        ?: return Result.failure(IllegalArgumentException("startDestination 不支持：$valObj"))
                    val liveSnap = appearancePrefs.snapshot()
                    if (!liveSnap.isNavigationDestinationVisible(route)) {
                        return Result.failure(IllegalArgumentException("目标入口当前未在底栏显示，请先开启对应底栏显示开关"))
                    }
                    revertPatch.put(key, currentApp.startDestination)
                    cleanPatch.put(key, route)
                    appearancePrefs.setStartDestination(route)
                    changeLabels += "${meta.label} -> $route"
                }
                "showAgentEntryInHome", "showAgentEntryInProfile", "showAgentEntryInDetail" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("$key 需为布尔值 true/false"))
                    val prevVal = when (key) {
                        "showAgentEntryInHome" -> currentApp.showAgentEntryInHome
                        "showAgentEntryInProfile" -> currentApp.showAgentEntryInProfile
                        else -> currentApp.showAgentEntryInDetail
                    }
                    revertPatch.put(key, prevVal)
                    cleanPatch.put(key, b)
                    when (key) {
                        "showAgentEntryInHome" -> appearancePrefs.setShowAgentEntryInHome(b)
                        "showAgentEntryInProfile" -> appearancePrefs.setShowAgentEntryInProfile(b)
                        "showAgentEntryInDetail" -> appearancePrefs.setShowAgentEntryInDetail(b)
                    }
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "themeColor" -> {
                    val (ok, colorVal) = parseColorSettingInput(valObj)
                    if (!ok) {
                        return Result.failure(IllegalArgumentException("无法识别主题色：$valObj，请传 #RRGGBB 或常见颜色名（如 粉红色、蓝色）"))
                    }
                    revertPatch.put(
                        key,
                        currentApp.themeColor?.let { String.format("#%06X", (it and 0xFFFFFFL)) } ?: JSONObject.NULL,
                    )
                    cleanPatch.put(
                        key,
                        colorVal?.let { String.format("#%06X", (it and 0xFFFFFFL)) } ?: JSONObject.NULL,
                    )
                    appearancePrefs.setThemeColor(colorVal)
                    changeLabels += "${meta.label} -> ${colorVal?.let { String.format("#%06X", (it and 0xFFFFFFL)) } ?: "跟随强调色"}"
                }
                "accentColor" -> {
                    val (ok, colorVal) = parseColorSettingInput(valObj)
                    if (!ok) {
                        return Result.failure(IllegalArgumentException("无法识别强调色：$valObj，请传 #RRGGBB 或常见颜色名（如 蓝色、粉红色）"))
                    }
                    revertPatch.put(
                        key,
                        currentApp.accentColor?.let { String.format("#%06X", (it and 0xFFFFFFL)) } ?: JSONObject.NULL,
                    )
                    cleanPatch.put(
                        key,
                        colorVal?.let { String.format("#%06X", (it and 0xFFFFFFL)) } ?: JSONObject.NULL,
                    )
                    appearancePrefs.setAccentColor(colorVal, manual = colorVal != null)
                    if (colorVal != null) accentColorModifiedToNonNull = true
                    changeLabels += "${meta.label} -> ${colorVal?.let { String.format("#%06X", (it and 0xFFFFFFL)) } ?: "默认"}"
                }
                "useDynamicColor" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("useDynamicColor 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.useDynamicColor)
                    cleanPatch.put(key, b)
                    appearancePrefs.setUseDynamicColor(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "randomAccentOnLaunch" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("randomAccentOnLaunch 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.randomAccentOnLaunch)
                    cleanPatch.put(key, b)
                    appearancePrefs.setRandomAccentOnLaunch(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "predictiveBackEnabled" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("predictiveBackEnabled 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.predictiveBackEnabled)
                    cleanPatch.put(key, b)
                    appearancePrefs.setPredictiveBackEnabled(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "autoCompleteStatus" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("autoCompleteStatus 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.autoCompleteStatus)
                    cleanPatch.put(key, b)
                    appearancePrefs.setAutoCompleteStatus(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "hapticFeedback" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("hapticFeedback 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.hapticFeedback)
                    cleanPatch.put(key, b)
                    appearancePrefs.setHapticFeedback(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "soundFeedback" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("soundFeedback 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.soundFeedback)
                    cleanPatch.put(key, b)
                    appearancePrefs.setSoundFeedback(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "cardSwipeActionsEnabled" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("cardSwipeActionsEnabled 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.cardSwipeActionsEnabled)
                    cleanPatch.put(key, b)
                    appearancePrefs.setCardSwipeActionsEnabled(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "highContrast" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("highContrast 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.highContrast)
                    cleanPatch.put(key, b)
                    appearancePrefs.setHighContrast(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "showTitle" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("showTitle 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.showTitle)
                    cleanPatch.put(key, b)
                    appearancePrefs.setShowTitle(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "showStatus" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("showStatus 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.showStatus)
                    cleanPatch.put(key, b)
                    appearancePrefs.setShowStatus(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "showRating" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("showRating 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.showRating)
                    cleanPatch.put(key, b)
                    appearancePrefs.setShowRating(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "showProgress" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("showProgress 需为布尔值 true/false"))
                    revertPatch.put(key, currentApp.showProgress)
                    cleanPatch.put(key, b)
                    appearancePrefs.setShowProgress(b)
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
                "groupSeriesOnHome" -> {
                    val b = (valObj as? Boolean)
                        ?: return Result.failure(IllegalArgumentException("groupSeriesOnHome 需为布尔值 true/false"))
                    revertPatch.put(key, currentTracker.groupSeriesOnHome)
                    cleanPatch.put(key, b)
                    trackerPrefs.update { it.copy(groupSeriesOnHome = b) }
                    changeLabels += "${meta.label} -> ${if (b) "开启" else "关闭"}"
                }
            }
        }

        if (accentColorModifiedToNonNull) {
            if ("useDynamicColor" !in explicitKeys) {
                revertPatch.put("useDynamicColor", currentApp.useDynamicColor)
            }
            if ("randomAccentOnLaunch" !in explicitKeys) {
                revertPatch.put("randomAccentOnLaunch", currentApp.randomAccentOnLaunch)
            }
        }

        return Result.success(Triple(cleanPatch, revertPatch, changeLabels.joinToString("；")))
    }

    suspend fun revertFromJson(
        revertPayloadJson: String,
        appearancePrefs: AppearancePreferences,
        trackerPrefs: TrackerPreferences,
    ) {
        val obj = JSONObject(revertPayloadJson)
        validateAndApply(obj, appearancePrefs, trackerPrefs).getOrThrow()
    }
}

internal class UpdateAppSettingsTool : AgentTool {
    override val name = "update_app_settings"
    override val statusHint = "正在调整应用设置…"
    override val description = "按白名单立即修改追番喵手机端外观、主题配色、底栏显示/排序、助手入口或操作设置，并生成气泡内一键撤销卡片。修改前请先调用 query_app_knowledge 确认设置键与合法值。"
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("patch", JSONObject().put("type", "object").put("description", "要修改的设置键值对对象，键名来自 query_app_knowledge"))
                .put("reason", JSONObject().put("type", "string").put("description", "简短说明调整原因")),
        )
        .put("required", JSONArray().put("patch"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val appearancePrefs = ctx.appearancePreferences
            ?: return ToolExecutionResult.executionFailure("当前环境不支持修改外观设置")
        val trackerPrefs = ctx.trackerPreferences
            ?: return ToolExecutionResult.executionFailure("当前环境不支持修改收藏设置")
        val patchObj = args.optJSONObject("patch")
            ?: return ToolExecutionResult.validationError("请提供 patch 对象")

        val applied = SettingsPatchApplier.validateAndApply(patchObj, appearancePrefs, trackerPrefs)
            .getOrElse { err ->
                return ToolExecutionResult.validationError(err.message ?: "设置参数校验失败")
            }
        val (cleanPatch, revertPatch, summary) = applied
        val actionId = "uiact_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val now = Instant.now().toString()
        ctx.agentDao.upsertUiAction(
            AgentUiActionEntity(
                id = actionId,
                sessionId = ctx.sessionId,
                runId = ctx.runId,
                actionType = "update_settings",
                label = "已调整应用设置",
                detailSummary = summary,
                payloadJson = cleanPatch.toString(),
                revertPayloadJson = revertPatch.toString(),
                reverted = false,
                createdAt = now,
            ),
        )
        ctx.onUiActionCreated(actionId)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("actionId", actionId)
                .put("applied", cleanPatch)
                .put("summary", summary)
                .put("note", "设置已即时生效，用户可在回复下方卡片中一键撤销还原。"),
        )
    }
}

internal class NavigateUiTool : AgentTool {
    override val name = "navigate_ui"
    override val statusHint = "正在准备页面跳转…"
    override val description = """
引导并跳转至追番喵手机端指定页面（如作品详情、角色管理、系列书架、标签索引、查重与合并、回收站、设置、外观定制、使用手册、账号与同步、统计、发现、日历、收藏首页）。
    """.trimIndent()

    private val allowedTargets = setOf(
        "work_detail",
        "characters",
        "series",
        "tags",
        "duplicates",
        "trash",
        "settings",
        "customization",
        "manual",
        "sync",
        "statistics",
        "discovery",
        "calendar",
        "tracker",
    )

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "target",
                    JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray(allowedTargets.toList())),
                )
                .put("work_kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("anime", "book", "game", "audio"))))
                .put("work_id", JSONObject().put("type", "integer").put("description", "target=work_detail 时必填"))
                .put("series_id", JSONObject().put("type", "integer").put("description", "target=series 时可选，打开指定系列"))
                .put("character_id", JSONObject().put("type", "integer").put("description", "target=characters 时可选，打开指定角色"))
                .put("tag_id", JSONObject().put("type", "integer").put("description", "target=tags 时可选，打开指定标签"))
                .put(
                    "section",
                    JSONObject().put(
                        "type",
                        "string",
                    ).put(
                        "description",
                        "可选分区（支持英文键或标准中文分区名）：customization 可用 visual(主题与配色)/navigation(导航与启动)/behavior(操作与反馈)/icons(功能图标)/layout(首页与详情)/size(字体与阅读)/card(收藏卡片与封面)/cover(封面与信息层)/motion(视觉动效)/nav(底栏外形)/profile(个性化配置)；settings 可用 data(账号与数据)/tools(工具与内容)/help(帮助与维护)",
                    ),
                )
                .put("query", JSONObject().put("type", "string").put("description", "manual 可用搜索词；customization 或 settings 可用具体控件名称，支持定位并高亮，例如预测性返回手势、文字大小、详情进度操作、返回退出方式、底栏背景不透明度")),
        )
        .put("required", JSONArray().put("target"))

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val rawTarget = args.optString("target").trim().lowercase()
        if (rawTarget !in allowedTargets) {
            return ToolExecutionResult.validationError("不支持的跳转目标：$rawTarget")
        }
        val rawSection = args.optString("section").trim().takeIf(String::isNotEmpty)
        val rawQuery = args.optString("query").trim().takeIf(String::isNotEmpty)
        val (target, section, query) = resolveNavigationRouteTarget(rawTarget, rawSection, rawQuery)

        val payload = JSONObject().put("target", target)
        val label: String
        val detail: String

        when (target) {
            "work_detail" -> {
                val wid = args.optLong("work_id", -1L)
                if (wid <= 0) return ToolExecutionResult.validationError("跳转到作品详情需要提供 work_id")
                val kind = WorkKind.fromWire(args.optString("work_kind")) ?: WorkKind.ANIME
                if (kind == WorkKind.ANIME || kind == WorkKind.BOOK) {
                    val anime = ctx.mainDatabase.libraryDao().getAnime(wid)
                        ?: return ToolExecutionResult.validationError("找不到作品 #$wid")
                    payload.put("workKind", kind.wireKey).put("workId", wid)
                    label = "前往《${anime.title}》详情"
                    detail = "打开「${anime.title}」作品详情页"
                } else {
                    payload.put("workKind", kind.wireKey).put("workId", wid)
                    label = "前往${kind.displayLabel}收藏"
                    detail = "切换到收藏页查看对应${kind.displayLabel}"
                }
            }
            "series" -> {
                val sid = args.optLong("series_id", -1L).takeIf { it > 0 }
                if (sid != null) {
                    val s = ctx.mainDatabase.libraryDao().getSeries(sid)
                        ?: return ToolExecutionResult.validationError("找不到系列 #$sid")
                    payload.put("seriesId", sid)
                    label = "打开系列「${s.name}」"
                    detail = "进入系列详情页"
                } else {
                    label = "打开系列书架"
                    detail = "查看全部作品系列"
                }
            }
            "characters" -> {
                val cid = args.optLong("character_id", -1L).takeIf { it > 0 }
                if (cid != null) {
                    val c = ctx.mainDatabase.libraryDao().getCharacter(cid)
                        ?: return ToolExecutionResult.validationError("找不到角色 #$cid")
                    payload.put("characterId", cid)
                    label = "查看角色「${c.nameCn ?: c.name}」"
                    detail = "进入角色详情与关系页"
                } else {
                    label = "打开角色管理"
                    detail = "浏览角色与关系管理"
                }
            }
            "tags" -> {
                val tid = args.optLong("tag_id", -1L).takeIf { it > 0 }
                if (tid != null) {
                    val t = ctx.mainDatabase.libraryDao().getTag(tid)
                        ?: return ToolExecutionResult.validationError("找不到标签 #$tid")
                    payload.put("tagId", tid)
                    label = "查看标签「${t.name}」"
                    detail = "按标签浏览关联作品"
                } else {
                    label = "打开标签索引"
                    detail = "浏览与整理作品标签"
                }
            }
            else -> {
                section?.let { payload.put("section", it) }
                query?.let { payload.put("query", it) }
                label = when (target) {
                    "duplicates" -> "打开查重与合并"
                    "trash" -> "打开回收站"
                    "settings" -> "打开设置"
                    "customization" -> when (section) {
                        "navigation" -> "打开导航与启动"
                        "behavior" -> "打开操作与反馈"
                        "visual" -> "打开主题与配色"
                        else -> "打开外观与阅读"
                    }
                    "manual" -> "打开使用手册"
                    "sync" -> "打开账号与同步"
                    "statistics" -> "打开追番统计"
                    "discovery" -> "前往发现页"
                    "calendar" -> "前往追番日历"
                    else -> "前往收藏首页"
                }
                detail = when {
                    target == "customization" && query != null -> "定位设置：$query"
                    query != null -> "附带检索：$query"
                    section != null -> "定位分区：$section"
                    else -> label
                }
            }
        }

        val actionId = "uiact_" + UUID.randomUUID().toString().replace("-", "").take(12)
        ctx.agentDao.upsertUiAction(
            AgentUiActionEntity(
                id = actionId,
                sessionId = ctx.sessionId,
                runId = ctx.runId,
                actionType = "navigate",
                label = label,
                detailSummary = detail,
                payloadJson = payload.toString(),
                createdAt = Instant.now().toString(),
            ),
        )
        ctx.onUiActionCreated(actionId)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("actionId", actionId)
                .put("label", label)
                .put("note", "本轮回答完成后将自动跳转至目标页面，并保留卡片方便再次前往。"),
        )
    }
}

internal class ApplyLibraryFilterTool : AgentTool {
    override val name = "apply_library_filter"
    override val statusHint = "正在配置收藏页筛选…"
    override val description = "在收藏首页应用或清空筛选与排序条件（关键词、状态、载体、标签名、年份、排序字段与升降序），本轮回答完成后自动切换到收藏首页并生效。"

    private val allowedSorts = setOf("recent", "updated", "air_date", "finish_date", "rating", "title", "progress")

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("clear", JSONObject().put("type", "boolean").put("description", "为 true 时重置全部筛选条件"))
                .put("keyword", JSONObject().put("type", "string").put("description", "搜索关键词"))
                .put("status", JSONObject().put("type", "string").put("description", "状态名，如 全部 / 在看 / 想看 / 看完 / 弃坑"))
                .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(listOf("all", "anime", "book", "game", "audio"))))
                .put("tag", JSONObject().put("type", "string").put("description", "标签名称"))
                .put("year", JSONObject().put("type", "string").put("description", "年份，如 2026"))
                .put("sort", JSONObject().put("type", "string").put("enum", JSONArray(allowedSorts.toList())))
                .put("ascending", JSONObject().put("type", "boolean").put("description", "是否升序")),
        )

    override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
        val clear = args.optBoolean("clear", false)
        val keyword = args.optString("keyword").trim().takeIf(String::isNotEmpty)
        val status = args.optString("status").trim().takeIf(String::isNotEmpty)
        val kind = args.optString("kind").trim().lowercase().takeIf(String::isNotEmpty)
        val tagName = args.optString("tag").trim().takeIf(String::isNotEmpty)
        val year = args.optString("year").trim().takeIf(String::isNotEmpty)
        val sort = args.optString("sort").trim().lowercase().takeIf(String::isNotEmpty)
        val hasAscending = args.has("ascending") && !args.isNull("ascending")

        if (sort != null && sort !in allowedSorts) {
            return ToolExecutionResult.validationError("不支持的排序字段：$sort")
        }
        if (year != null && (year.length != 4 || !year.all(Char::isDigit))) {
            return ToolExecutionResult.validationError("年份格式需为 4 位数字，例如 2026")
        }

        var tagId: Long? = null
        if (tagName != null) {
            val tag = ctx.mainDatabase.libraryDao().getTagByName(tagName)
                ?: return ToolExecutionResult.validationError("藏品库中没有找到标签「$tagName」")
            tagId = tag.id
        }

        val payload = JSONObject()
            .put("clear", clear)
        keyword?.let { payload.put("keyword", it) }
        status?.let { payload.put("status", it) }
        kind?.let { payload.put("kind", it) }
        tagId?.let { payload.put("tagId", it).put("tagName", tagName) }
        year?.let { payload.put("year", it) }
        sort?.let { payload.put("sort", it) }
        if (hasAscending) payload.put("ascending", args.getBoolean("ascending"))

        val summary = if (clear) {
            "清空收藏首页全部筛选条件"
        } else {
            buildList {
                kind?.let { add("载体=$it") }
                status?.let { add("状态=$it") }
                keyword?.let { add("关键词=「$it」") }
                tagName?.let { add("标签=「$it」") }
                year?.let { add("年份=$it") }
                sort?.let { add("排序=$it") }
            }.joinToString("，").ifEmpty { "切换到收藏首页" }
        }

        val actionId = "uiact_" + UUID.randomUUID().toString().replace("-", "").take(12)
        ctx.agentDao.upsertUiAction(
            AgentUiActionEntity(
                id = actionId,
                sessionId = ctx.sessionId,
                runId = ctx.runId,
                actionType = "apply_filter",
                label = if (clear) "已重置收藏筛选" else "已应用收藏筛选",
                detailSummary = summary,
                payloadJson = payload.toString(),
                createdAt = Instant.now().toString(),
            ),
        )
        ctx.onUiActionCreated(actionId)
        return ToolExecutionResult.ok(
            JSONObject()
                .put("actionId", actionId)
                .put("summary", summary)
                .put("note", "本轮回答完成后将自动切换到收藏首页应用筛选。"),
        )
    }
}
