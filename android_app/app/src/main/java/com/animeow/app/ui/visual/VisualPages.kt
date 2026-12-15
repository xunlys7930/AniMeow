package com.animeow.app.ui.visual

import com.animeow.app.ui.navigation.AppDestination
import com.animeow.app.ui.navigation.CHARACTERS_ROUTE
import com.animeow.app.ui.navigation.CHARACTER_COMMUNITY_ROUTE
import com.animeow.app.ui.navigation.CHARACTER_GROUPS_ROUTE
import com.animeow.app.ui.navigation.NOVELIA_ROUTE
import com.animeow.app.ui.navigation.NOVELIA_ROUTE_PATTERN
import com.animeow.app.ui.navigation.PERSONAL_CENTER_ROUTE
import com.animeow.app.ui.navigation.SERIES_DETAIL_ROUTE
import com.animeow.app.ui.navigation.SERIES_SHELF_ROUTE
import com.animeow.app.ui.navigation.pageRoute
import com.animeow.app.ui.theme.CardInfoField

internal enum class DragMode(val label: String) {
    MOVE("拖动位置"),
    SCALE("缩放大小"),
    SIZE("自由宽高"),
}

internal enum class VisualPanelTab(val label: String) {
    LAYOUT("布局"),
    COMPONENT("组件"),
    FINE_TUNE("精调"),
}

internal enum class VisualSheetMode(val label: String) {
    MINI("收起"),
    COMPACT("紧凑"),
    EXPANDED("展开"),
}

internal enum class VisualPanelOpacity(
    val label: String,
    val surfaceAlpha: Float,
    val cardAlpha: Float,
) {
    SOLID("清晰", 1.0f, 1.0f),
    TRANSLUCENT("半透", 0.90f, 0.96f),
    SHEER("通透", 0.82f, 0.92f);

    fun next(): VisualPanelOpacity = when (this) {
        SOLID -> TRANSLUCENT
        TRANSLUCENT -> SHEER
        SHEER -> SOLID
    }
}

internal enum class VisualFocusScope(val label: String) {
    ELEMENT("聚焦元素"),
    CARD("整卡"),
}

internal enum class Part(
    val label: String,
    val field: CardInfoField? = null,
    val styleKey: String? = field?.storageKey,
) {
    PAGE("页面"),
    MODULES("首页模块"),
    CARD("卡片"),
    COVER("封面", styleKey = "cover"),
    TITLE("标题", CardInfoField.TITLE),
    STATUS("状态", CardInfoField.STATUS),
    RATING("评分", CardInfoField.RATING),
    PROGRESS("进度", CardInfoField.PROGRESS),
    META("类型", CardInfoField.METADATA),
    SERIES_CARD("系列卡片"),
    SERIES_COVER("系列封面", styleKey = "series_cover"),
    SERIES_TITLE("系列标题", styleKey = "series_title"),
    SERIES_BADGE("系列角标", styleKey = "series_badge"),
    SERIES_EDIT_BUTTON("快捷按钮", styleKey = "series_edit_button"),
    SERIES_SUMMARY("系列摘要", styleKey = "series_summary"),
    NAV_BAR("底部导航"),
    SERIES_HERO("系列头部"),
    DETAIL_HEADER("详情头部"),
    DETAIL_TITLE("详情标题", styleKey = "detail_title"),
    DETAIL_COVER("详情封面", styleKey = "detail_cover"),
    DETAIL_STATUS("详情状态", styleKey = "detail_status"),
    DETAIL_PROGRESS("进度区域"),
    DETAIL_PROGRESS_TEXT("进度文字", styleKey = "detail_progress_text"),
    DETAIL_PROGRESS_BAR("进度条", styleKey = "detail_progress_bar"),
    DETAIL_MODULES("详情模块"),
    CALENDAR_VIEW("日历视图"),
    STATISTICS_MODULES("统计模块"),
    CHARACTER_CARD("角色卡片"),
    COMMUNITY_FEED("社区动态");

    val isStylable: Boolean get() = styleKey != null
    val isMovable: Boolean get() = styleKey != null
    val isCardChild: Boolean
        get() = this == COVER || this == TITLE || this == STATUS ||
            this == RATING || this == PROGRESS || this == META
    val isSeriesCardChild: Boolean
        get() = this == SERIES_COVER || this == SERIES_TITLE || this == SERIES_BADGE ||
            this == SERIES_EDIT_BUTTON || this == SERIES_SUMMARY
    val isSeriesCardPart: Boolean
        get() = this == SERIES_CARD || isSeriesCardChild
    val cardHostPart: Part
        get() = if (isSeriesCardPart) SERIES_CARD else CARD
    val isDetailChild: Boolean
        get() = this == DETAIL_TITLE || this == DETAIL_COVER || this == DETAIL_STATUS ||
            this == DETAIL_PROGRESS_TEXT || this == DETAIL_PROGRESS_BAR
    val supportsFocusStudio: Boolean get() = supportsFocusOn(VisualPage.TRACKER)
    fun supportsFocusOn(page: VisualPage): Boolean = VisualCapabilities.supportsFocus(page, this)
    val defaultFocusScope: VisualFocusScope
        get() = if (this == TITLE || this == STATUS || this == RATING || this == PROGRESS || this == META ||
            this == SERIES_TITLE || this == SERIES_BADGE || this == SERIES_EDIT_BUTTON || this == SERIES_SUMMARY
        ) {
            VisualFocusScope.CARD
        } else {
            VisualFocusScope.ELEMENT
        }

    val parent: Part
        get() = when (this) {
            COVER, TITLE, STATUS, RATING, PROGRESS, META -> CARD
            SERIES_COVER, SERIES_TITLE, SERIES_BADGE, SERIES_EDIT_BUTTON, SERIES_SUMMARY -> SERIES_CARD
            DETAIL_TITLE, DETAIL_COVER, DETAIL_STATUS -> DETAIL_HEADER
            DETAIL_PROGRESS_TEXT, DETAIL_PROGRESS_BAR -> DETAIL_PROGRESS
            DETAIL_PROGRESS -> DETAIL_MODULES
            else -> PAGE
        }
}

internal enum class VisualPage(
    val label: String,
    val densityKey: String,
    val styleSubject: String? = null,
    val offsetScope: String? = null,
) {
    TRACKER("收藏页", "tracker", null, null),
    SERIES_DETAIL("系列详情", "series", "series", "series"),
    SERIES_SHELF("系列书架", "series", "series", "series"),
    GAME("游戏库", "game", "game", "game"),
    AUDIO("音声库", "audio", "audio", "audio"),
    DETAIL("作品详情", "anime", "detail", "detail"),
    CALENDAR("追番日历", "calendar"),
    STATISTICS("统计页", "statistics"),
    CHARACTER("角色管理", "characters"),
    COMMUNITY("社区", "community"),
    DISCOVERY("发现", "discovery"),
    PROFILE("我的", "profile"),
    READER("阅读与书源", "novelia");

    val supportsGridColumns: Boolean get() = this == TRACKER || this == SERIES_DETAIL || this == GAME
    val supportsCardGap: Boolean get() = this == TRACKER || this == SERIES_DETAIL || this == SERIES_SHELF
    val supportsCoverAspectRatio: Boolean get() = this == TRACKER || this == SERIES_DETAIL
    val supportsCoverCorner: Boolean get() = this == TRACKER || this == SERIES_DETAIL || this == SERIES_SHELF
    val supportsCoverEffects: Boolean get() = this == TRACKER || this == SERIES_DETAIL
    val supportsTitlePosition: Boolean get() = this == TRACKER || this == SERIES_DETAIL
    val supportsTitleTypography: Boolean get() = this == TRACKER || this == SERIES_DETAIL || this == SERIES_SHELF
    val supportsCardOrder: Boolean get() = this == TRACKER
    val supportsCoverBadgeStyle: Boolean get() = this == TRACKER || this == SERIES_DETAIL
    val supportsProgressPlacement: Boolean get() = this == TRACKER
    val supportsStatusRatingToggles: Boolean get() = this == TRACKER || this == SERIES_DETAIL
    val supportsMetaToggle: Boolean get() = this == TRACKER || this == SERIES_DETAIL

    fun parts(hasNavBar: Boolean): List<Part> = when (this) {
        TRACKER -> buildList {
            add(Part.PAGE)
            add(Part.MODULES)
            add(Part.CARD)
            add(Part.COVER)
            add(Part.TITLE)
            add(Part.STATUS)
            add(Part.RATING)
            add(Part.PROGRESS)
            add(Part.META)
            add(Part.SERIES_CARD)
            add(Part.SERIES_COVER)
            add(Part.SERIES_TITLE)
            add(Part.SERIES_BADGE)
            add(Part.SERIES_EDIT_BUTTON)
            add(Part.SERIES_SUMMARY)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        SERIES_DETAIL -> listOf(
            Part.PAGE, Part.SERIES_HERO, Part.CARD, Part.COVER,
            Part.TITLE, Part.STATUS, Part.RATING, Part.PROGRESS, Part.META,
        )
        SERIES_SHELF -> listOf(
            Part.PAGE, Part.CARD, Part.COVER, Part.TITLE, Part.PROGRESS,
        )
        GAME -> buildList {
            add(Part.PAGE)
            add(Part.CARD)
            add(Part.COVER)
            add(Part.TITLE)
            add(Part.STATUS)
            add(Part.PROGRESS)
            add(Part.META)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        AUDIO -> buildList {
            add(Part.PAGE)
            add(Part.CARD)
            add(Part.COVER)
            add(Part.TITLE)
            add(Part.STATUS)
            add(Part.PROGRESS)
            add(Part.RATING)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        DETAIL -> listOf(
            Part.PAGE,
            Part.DETAIL_HEADER,
            Part.DETAIL_TITLE,
            Part.DETAIL_COVER,
            Part.DETAIL_STATUS,
            Part.DETAIL_PROGRESS,
            Part.DETAIL_PROGRESS_TEXT,
            Part.DETAIL_PROGRESS_BAR,
            Part.DETAIL_MODULES,
        )
        CALENDAR -> buildList {
            add(Part.PAGE)
            add(Part.CALENDAR_VIEW)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        STATISTICS -> buildList {
            add(Part.PAGE)
            add(Part.STATISTICS_MODULES)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        CHARACTER -> listOf(Part.PAGE, Part.CHARACTER_CARD)
        COMMUNITY -> buildList {
            add(Part.PAGE)
            add(Part.COMMUNITY_FEED)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        DISCOVERY -> buildList {
            add(Part.PAGE)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        PROFILE -> buildList {
            add(Part.PAGE)
            if (hasNavBar) add(Part.NAV_BAR)
        }
        READER -> listOf(Part.PAGE)
    }
}

internal fun resolveVisualPage(route: String?, collectionType: String): VisualPage {
    val clean = route?.substringBefore('?')?.trim().orEmpty()
    return when {
        clean == AppDestination.TRACKER.route -> when (collectionType) {
            "game" -> VisualPage.GAME
            "audio" -> VisualPage.AUDIO
            else -> VisualPage.TRACKER
        }
        clean == SERIES_DETAIL_ROUTE || clean.startsWith("series/") -> VisualPage.SERIES_DETAIL
        clean == SERIES_SHELF_ROUTE -> VisualPage.SERIES_SHELF
        clean.startsWith("anime/") && !clean.startsWith("anime/edit") -> VisualPage.DETAIL
        clean == AppDestination.CALENDAR.route || clean.startsWith("calendar") -> VisualPage.CALENDAR
        clean == AppDestination.STATISTICS.route || clean == AppDestination.STATISTICS.pageRoute -> VisualPage.STATISTICS
        clean.startsWith(CHARACTERS_ROUTE) ||
            clean.startsWith(CHARACTER_GROUPS_ROUTE) ||
            clean == CHARACTER_COMMUNITY_ROUTE -> VisualPage.CHARACTER
        clean == AppDestination.COMMUNITY.route || clean == AppDestination.COMMUNITY.pageRoute -> VisualPage.COMMUNITY
        clean == AppDestination.DISCOVERY.route || clean == AppDestination.DISCOVERY.pageRoute -> VisualPage.DISCOVERY
        clean == AppDestination.PROFILE.route || clean == PERSONAL_CENTER_ROUTE -> VisualPage.PROFILE
        clean == NOVELIA_ROUTE || clean == NOVELIA_ROUTE_PATTERN || clean.startsWith("$NOVELIA_ROUTE/") -> VisualPage.READER
        else -> VisualPage.TRACKER
    }
}

internal fun resolveDensityKey(route: String?, collectionType: String): String? {
    val clean = route?.substringBefore('?')?.trim().orEmpty()
    if (clean.isEmpty()) return null
    val isVisualRoute = clean == AppDestination.TRACKER.route ||
        clean == SERIES_DETAIL_ROUTE ||
        clean.startsWith("series/") ||
        clean == SERIES_SHELF_ROUTE ||
        (clean.startsWith("anime/") && !clean.startsWith("anime/edit")) ||
        clean == AppDestination.CALENDAR.route ||
        clean.startsWith("calendar") ||
        clean == AppDestination.STATISTICS.route ||
        clean == AppDestination.STATISTICS.pageRoute ||
        clean.startsWith(CHARACTERS_ROUTE) ||
        clean.startsWith(CHARACTER_GROUPS_ROUTE) ||
        clean == CHARACTER_COMMUNITY_ROUTE ||
        clean == AppDestination.COMMUNITY.route ||
        clean == AppDestination.COMMUNITY.pageRoute ||
        clean == AppDestination.DISCOVERY.route ||
        clean == AppDestination.DISCOVERY.pageRoute ||
        clean == AppDestination.PROFILE.route ||
        clean == PERSONAL_CENTER_ROUTE ||
        clean == NOVELIA_ROUTE ||
        clean == NOVELIA_ROUTE_PATTERN ||
        clean.startsWith("$NOVELIA_ROUTE/")
    return if (isVisualRoute) {
        resolveVisualPage(clean, collectionType).densityKey
    } else {
        clean.substringBefore('/').takeIf { it.isNotEmpty() }
    }
}
