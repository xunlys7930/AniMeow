package com.animeow.app.ui.visual

import com.animeow.app.data.preferences.CardProgressPlacement
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings

internal enum class IntentGroup(val id: String, val label: String) {
    TEXT("text", "文字"),
    PLACEMENT("placement", "摆放"),
    NUDGE("nudge", "微移"),
    SIZE("size", "尺寸"),
    IMAGE("image", "图片"),
    APPEARANCE("appearance", "外观"),
    POSITION("position", "位置"),
    DISPLAY("display", "显示"),
    LAYOUT("layout", "布局"),
    MORE("more", "更多"),
}

internal object VisualCapabilities {

    /**
     * Single source of truth for which parts support Focus Studio on a given page.
     * Any module-level part without independent focus attributes returns false
     * so the panel routes directly to layout adjustment instead of an empty dead-end.
     */
    fun supportsFocus(page: VisualPage, part: Part): Boolean {
        if (part == Part.PAGE || part == Part.MODULES) return false
        return when (part) {
            Part.DETAIL_MODULES,
            Part.SERIES_HERO,
            Part.CALENDAR_VIEW,
            Part.STATISTICS_MODULES,
            Part.CHARACTER_CARD,
            Part.COMMUNITY_FEED -> false
            else -> focusAttributesFor(page, part).isNotEmpty()
        }
    }

    fun groupsFor(page: VisualPage, part: Part): List<IntentGroup> = when (part) {
        Part.TITLE -> buildList {
            if (page.supportsTitleTypography) add(IntentGroup.TEXT)
            if (page.supportsTitlePosition) add(IntentGroup.PLACEMENT)
            add(IntentGroup.NUDGE)
            add(IntentGroup.SIZE)
            add(IntentGroup.MORE)
        }
        Part.DETAIL_TITLE -> listOf(
            IntentGroup.TEXT,
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.COVER -> buildList {
            if (page.supportsCoverEffects) add(IntentGroup.IMAGE)
            if (page.supportsCoverAspectRatio || page.supportsCoverCorner) add(IntentGroup.APPEARANCE)
            add(IntentGroup.SIZE)
            add(IntentGroup.POSITION)
        }
        Part.DETAIL_COVER -> listOf(
            IntentGroup.APPEARANCE,
            IntentGroup.SIZE,
            IntentGroup.POSITION,
        )
        Part.STATUS -> buildList {
            if (page.supportsStatusRatingToggles) {
                add(IntentGroup.DISPLAY)
                add(IntentGroup.APPEARANCE)
            }
            add(IntentGroup.NUDGE)
            add(IntentGroup.SIZE)
            add(IntentGroup.MORE)
        }
        Part.RATING -> buildList {
            if (page.supportsStatusRatingToggles) {
                add(IntentGroup.DISPLAY)
            }
            add(IntentGroup.APPEARANCE)
            add(IntentGroup.NUDGE)
            add(IntentGroup.SIZE)
            add(IntentGroup.MORE)
        }
        Part.DETAIL_STATUS -> listOf(
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.PROGRESS -> buildList {
            if (page.supportsProgressPlacement) {
                add(IntentGroup.PLACEMENT)
                add(IntentGroup.APPEARANCE)
            }
            add(IntentGroup.NUDGE)
            add(IntentGroup.SIZE)
            add(IntentGroup.MORE)
        }
        Part.DETAIL_PROGRESS_TEXT -> listOf(
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.DETAIL_PROGRESS_BAR -> listOf(
            IntentGroup.APPEARANCE,
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.DETAIL_PROGRESS, Part.DETAIL_HEADER -> listOf(IntentGroup.LAYOUT)
        Part.META -> buildList {
            if (page.supportsMetaToggle) add(IntentGroup.DISPLAY)
            add(IntentGroup.NUDGE)
            add(IntentGroup.SIZE)
            add(IntentGroup.MORE)
        }
        Part.CARD, Part.SERIES_CARD -> buildList {
            if (page.supportsCardGap) add(IntentGroup.LAYOUT)
            if (page.supportsStatusRatingToggles) {
                add(IntentGroup.APPEARANCE)
                add(IntentGroup.TEXT)
            }
        }
        Part.SERIES_COVER -> listOf(
            IntentGroup.APPEARANCE,
            IntentGroup.SIZE,
            IntentGroup.POSITION,
            IntentGroup.MORE,
        )
        Part.SERIES_TITLE -> listOf(
            IntentGroup.TEXT,
            IntentGroup.PLACEMENT,
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.SERIES_BADGE -> listOf(
            IntentGroup.DISPLAY,
            IntentGroup.APPEARANCE,
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.SERIES_EDIT_BUTTON -> listOf(
            IntentGroup.DISPLAY,
            IntentGroup.APPEARANCE,
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.SERIES_SUMMARY -> listOf(
            IntentGroup.DISPLAY,
            IntentGroup.NUDGE,
            IntentGroup.SIZE,
            IntentGroup.MORE,
        )
        Part.NAV_BAR -> listOf(IntentGroup.APPEARANCE, IntentGroup.SIZE, IntentGroup.LAYOUT)
        else -> emptyList()
    }

    fun defaultGroupFor(page: VisualPage, part: Part): IntentGroup {
        val groups = groupsFor(page, part)
        return when (part) {
            Part.COVER, Part.DETAIL_COVER, Part.SERIES_COVER, Part.SERIES_EDIT_BUTTON, Part.RATING -> IntentGroup.APPEARANCE.takeIf { it in groups } ?: groups.firstOrNull() ?: IntentGroup.SIZE
            Part.TITLE, Part.DETAIL_TITLE, Part.SERIES_TITLE -> IntentGroup.TEXT.takeIf { it in groups } ?: groups.firstOrNull() ?: IntentGroup.NUDGE
            Part.STATUS, Part.META, Part.SERIES_BADGE, Part.SERIES_SUMMARY -> IntentGroup.DISPLAY.takeIf { it in groups } ?: groups.firstOrNull() ?: IntentGroup.NUDGE
            else -> groups.firstOrNull() ?: IntentGroup.LAYOUT
        }
    }

    fun attrsForGroup(page: VisualPage, part: Part, group: IntentGroup): List<FocusAttr> {
        val all = focusAttributesFor(page, part)
        return all.filter { attrGroupOf(part, it) == group }
    }

    fun attrGroupOf(part: Part, attr: FocusAttr): IntentGroup = when (attr) {
        FocusAttr.TITLE_SIZE, FocusAttr.TITLE_LINES, FocusAttr.TITLE_WEIGHT,
        FocusAttr.SERIES_TITLE_SIZE, FocusAttr.SERIES_TITLE_LINES,
        FocusAttr.DETAIL_TITLE_SIZE, FocusAttr.DETAIL_TITLE_LINES, FocusAttr.DETAIL_TITLE_WEIGHT,
        FocusAttr.CARD_INFO_SCALE -> IntentGroup.TEXT

        FocusAttr.TITLE_POS, FocusAttr.PROGRESS_POS -> IntentGroup.PLACEMENT

        FocusAttr.COVER_OPACITY, FocusAttr.COVER_SATURATION -> IntentGroup.IMAGE

        FocusAttr.COVER_RATIO, FocusAttr.COVER_CORNER,
        FocusAttr.SERIES_COVER_STACK, FocusAttr.SERIES_COVER_RATIO, FocusAttr.SERIES_COVER_CORNER,
        FocusAttr.SERIES_QUICK_EDIT_SIZE, FocusAttr.SERIES_QUICK_EDIT_OPACITY,
        FocusAttr.DETAIL_COVER_RATIO, FocusAttr.DETAIL_COVER_CORNER,
        FocusAttr.DETAIL_PROGRESS_BAR_HEIGHT,
        FocusAttr.CARD_FILL_ALPHA, FocusAttr.STATUS_FILL_ALPHA, FocusAttr.RATING_FILL_ALPHA,
        FocusAttr.PROGRESS_ALPHA,
        FocusAttr.STATUS_BADGE_STYLE, FocusAttr.STATUS_CORNER, FocusAttr.STATUS_TEXT_ALPHA,
        FocusAttr.RATING_ICON, FocusAttr.RATING_COLOR_STYLE,
        FocusAttr.RATING_BADGE_STYLE, FocusAttr.RATING_CORNER, FocusAttr.RATING_TEXT_ALPHA,
        FocusAttr.NAV_STYLE, FocusAttr.NAV_LABELS -> IntentGroup.APPEARANCE

        FocusAttr.STATUS_VISIBLE, FocusAttr.RATING_VISIBLE, FocusAttr.RATING_BGM, FocusAttr.META_VISIBLE,
        FocusAttr.SERIES_BADGE_VISIBLE -> IntentGroup.DISPLAY

        FocusAttr.SERIES_QUICK_EDIT -> if (part == Part.SERIES_EDIT_BUTTON) IntentGroup.DISPLAY else IntentGroup.LAYOUT
        FocusAttr.CARD_GAP, FocusAttr.CARD_INFO_ORDER, FocusAttr.NAV_ITEMS,
        FocusAttr.DETAIL_HEADER_STYLE, FocusAttr.DETAIL_PROGRESS_MODE -> IntentGroup.LAYOUT

        FocusAttr.NAV_DIMENSIONS -> IntentGroup.SIZE

        FocusAttr.FINE_SIZE, FocusAttr.FINE_SCALE -> IntentGroup.SIZE
        FocusAttr.FINE_OFFSET -> if (part == Part.COVER || part == Part.DETAIL_COVER || part == Part.SERIES_COVER) IntentGroup.POSITION else IntentGroup.NUDGE
        FocusAttr.FINE_OPACITY, FocusAttr.FINE_LAYER, FocusAttr.FINE_COLOR, FocusAttr.FINE_SCOPE -> IntentGroup.MORE
    }

    fun describeScope(
        page: VisualPage,
        part: Part,
        isLocalScope: Boolean,
        subject: String,
        attr: FocusAttr? = null,
        tab: VisualPanelTab? = null,
    ): String {
        val component = tab == VisualPanelTab.COMPONENT && page.supportsStatusRatingToggles
        if (attr == FocusAttr.CARD_FILL_ALPHA || component && (part == Part.CARD || part == Part.SERIES_CARD)) {
            return "底色通用 · 收藏作品、系列卡片与系列详情中的作品"
        }
        if (attr == FocusAttr.STATUS_FILL_ALPHA || attr == FocusAttr.RATING_FILL_ALPHA ||
            component && (part == Part.STATUS || part == Part.RATING)
        ) return "角标底色通用 · 收藏与系列详情跨分类生效"
        if (part == Part.SERIES_HERO && tab == VisualPanelTab.COMPONENT) return "仅作用于所有系列详情页的头部"
        if (part == Part.NAV_BAR) return "作用范围：全部主页面底部导航"
        if (page == VisualPage.DETAIL) return "作用范围：全部作品详情页（不单独隔离单部作品）"
        if (page == VisualPage.SERIES_DETAIL || page == VisualPage.SERIES_SHELF) return "作用范围：合集详情与系列书架同类卡片"
        if (page == VisualPage.GAME) return "作用范围：游戏库同类卡片"
        if (page == VisualPage.AUDIO) return "作用范围：音声库同类卡片"
        val subjectLabel = subjectLabelOf(subject)
        val typography = attr == FocusAttr.TITLE_SIZE || attr == FocusAttr.TITLE_LINES || attr == FocusAttr.TITLE_WEIGHT
        val fine = when (attr) {
            FocusAttr.FINE_OFFSET, FocusAttr.FINE_SCOPE, FocusAttr.FINE_SCALE, FocusAttr.FINE_SIZE,
            FocusAttr.FINE_OPACITY, FocusAttr.FINE_COLOR, FocusAttr.FINE_LAYER -> true
            else -> tab == VisualPanelTab.FINE_TUNE
        }
        if (page == VisualPage.TRACKER && (attr != null || tab != null)) {
            if (tab == VisualPanelTab.COMPONENT && part == Part.TITLE && isLocalScope && subjectLabel != null) {
                return "仅${subjectLabel}页的标题文字 · 摆放通用"
            }
            if (!typography && !fine) {
                return if (part.isSeriesCardPart) "作用范围：系列卡片通用" else "作用范围：通用设置，跨分类生效"
            }
            if (!isLocalScope || subjectLabel == null) return "通用设置，保留各页专属设置"
            val target = if (part.isSeriesCardPart) "系列卡片" else "作品卡片"
            return "作用范围：仅${subjectLabel}页$target"
        }
        return when {
            part == Part.PAGE || part == Part.MODULES -> "作用范围：${page.label}整体排版"
            part.isSeriesCardPart -> "作用范围：收藏页全部系列卡片（不影响单独作品卡片）"
            isLocalScope && subjectLabel != null -> "作用范围：仅${subjectLabel}页同类卡片"
            page == VisualPage.TRACKER && (part == Part.CARD || part.isCardChild) ->
                "作用范围：收藏页单独作品卡片（不单独隔离单张卡片）"
            else -> "作用范围：${page.label}同类卡片（不单独隔离单张卡片）"
        }
    }

    fun hasGroupChanges(
        page: VisualPage,
        part: Part,
        group: IntentGroup,
        draft: VisualDraft,
        styleScope: String,
        offsetScope: String,
    ): Boolean = attrsForGroup(page, part, group).any {
        isFocusAttrModified(it, draft, part, styleScope, offsetScope)
    }
}
