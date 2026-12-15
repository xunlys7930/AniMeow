package com.animeow.app.ui.theme

import com.animeow.app.ui.visual.VisualDraft
import com.animeow.app.ui.visual.selectLayout
import com.animeow.app.ui.visual.keepOtherLayouts
import org.json.JSONObject
import com.animeow.app.data.preferences.*
import com.animeow.app.ui.icons.IconColorMode
import com.animeow.app.ui.icons.IconColorSettings
import com.animeow.app.ui.icons.IconStyle
import com.animeow.app.ui.icons.IconVariant

enum class GlassQuality(val storageKey: String, val label: String) {
    ADAPTIVE("adaptive", "自动适配"),
    LIQUID("liquid", "液态与模糊"),
    BLUR("blur", "仅高斯模糊"),
    LOW("low", "轻量半透明");
    companion object { fun fromStorage(value: String?) = entries.find { it.storageKey == value } ?: ADAPTIVE }
}

val DENSITY_PAGES = linkedMapOf(
    "tracker" to "追番首页",
    "series" to "系列",
    "game" to "游戏库",
    "audio" to "音声库",
    "anime" to "作品详情",
    "calendar" to "追番日历",
    "statistics" to "统计页",
    "characters" to "角色",
    "community" to "社区",
    "discovery" to "发现",
    "profile" to "我的",
    "novelia" to "阅读与书源",
)

fun AppearanceSettings.densityFor(page: String): ContentDensity = when (page) {
    "community" -> communityDensity
    "statistics" -> statisticsDensity
    else -> pageDensities[page] ?: contentDensity
}

internal fun AppearanceSettings.withPageDensity(page: String, value: ContentDensity?): AppearanceSettings = when (page) {
    "community" -> copy(communityDensity = value ?: contentDensity, pageDensities = pageDensities - page)
    "statistics" -> copy(statisticsDensity = value ?: contentDensity, pageDensities = pageDensities - page)
    else -> copy(pageDensities = if (value == null) pageDensities - page else pageDensities + (page to value))
}

internal fun pageDensitiesFromJson(json: JSONObject?): Map<String, ContentDensity> = DENSITY_PAGES.keys.mapNotNull { key ->
    json?.optString(key)?.takeIf { value -> ContentDensity.entries.any { it.storageKey == value } }?.let { key to ContentDensity.fromStorage(it) }
}.toMap()

/** Complete, deliberately different visual suites; functional preferences are retained. */
enum class AppearanceSuite(val label: String, val description: String) {
    QUIET("晴空三栏", "三列封面 · 标题与进度"),
    GLASS("夜幕映厅", "三列海报 · 渐变片名"),
    BUNKOBON("纸页书目", "窄幅书脊 · 单行索引"),
    SAKUGA("石墨追更", "横向卡片 · 分集进度");

    internal fun preview(current: ConfigurationBundle): ConfigurationBundle {
        val tracker = current.tracker ?: TrackerSettings()
        val layout = when (this) {
            SAKUGA -> BentoCollectionLayout.LIST
            BUNKOBON -> BentoCollectionLayout.COMPACT
            else -> BentoCollectionLayout.GRID
        }
        val style = apply(current.appearance)
        val cards = VisualDraft(current.appearance, tracker).selectLayout(layout).tracker.withPresetCardGeometry().copy(
            statusBadgeBackground = if (tracker.statusBadgeBackground == StatusBadgeBackground.CUSTOM)
                StatusBadgeBackground.CUSTOM else StatusBadgeBackground.TINTED,
            bentoCollectionLayout = layout,
            coverCornerDp = when (this) { QUIET -> 14f; GLASS -> 10f; BUNKOBON -> 6f; SAKUGA -> 9f },
            cardTitleSizeSp = if (this == GLASS) 12 else 14,
            cardTitleLines = if (this == BUNKOBON) 1 else 2,
            seriesTitleSizeSp = if (this == GLASS) 12 else 14,
            seriesTitleLines = if (this == BUNKOBON) 1 else 2,
            progressPlacement = if (this == GLASS) CardProgressPlacement.COVER_BOTTOM else CardProgressPlacement.DEFAULT,
            showCoverStatus = style.showStatus, showCoverRating = style.showRating, showCoverProgress = true,
        )
        return current.copy(appearance = style, tracker = VisualDraft(style, cards)
            .keepOtherLayouts(VisualDraft(current.appearance, tracker)).tracker)
    }

    fun apply(current: AppearanceSettings): AppearanceSettings {
        val base = current.copy(useDynamicColor = false, themeColor = null, backgroundColor = null, randomAccentOnLaunch = false,
            showTitle = true, showProgress = true, showStatus = true, showRating = true,
            pageDensities = current.pageDensities - "tracker", coverAspectRatio = CoverAspectRatio.POSTER,
            sectionSpacing = SectionSpacing.COMPACT, topBarSpacing = TopBarSpacing.COMPACT,
            cardInfoOrder = AppearanceSettings().cardInfoOrder, coverBadgeStyle = CoverBadgeStyle.FLOATING,
            ratingBadgeColorStyle = RatingBadgeColorStyle.TRANSPARENT_DARK, statusChipFilled = true,
            frontendModeChoiceMade = true, floatingBarHeight = 56, floatingBarHorizontalMargin = 20, floatingBarCornerRadius = 32,
            floatingBarShadowElevation = 8, navigationLabelMode = NavigationLabelMode.SELECTED)
        return when (this) {
            QUIET -> AccentPalettePreset.MINT_SKY.apply(base).copy(frontendMode = FrontendMode.MODERN, appStyle = AppStyle.MIUIX, themeMode = ThemeMode.SYSTEM,
                homeLayout = HomeLayout.BENTO, contentDensity = ContentDensity.COMFORTABLE,
                cornerScale = 1f,
                navigationBarStyle = NavigationBarStyle.FLOATING, glassQuality = GlassQuality.BLUR, detailCardStyle = DetailCardStyle.TONAL,
                detailLayout = DetailLayout.DASHBOARD, floatingBarOpacity = 0.94f, floatingBarBlur = 16,
                gridColumns = 3, coverTitlePosition = CoverTitlePosition.BELOW,
                icons = base.icons.copy(style = IconStyle.SOFT, variant = IconVariant.A, color = IconColorSettings()))
            GLASS -> AccentPalettePreset.NIGHT_FLOW.apply(base).copy(frontendMode = FrontendMode.MODERN, appStyle = AppStyle.CYBER_GLASS, themeMode = ThemeMode.DARK,
                homeLayout = HomeLayout.POSTER_WALL, contentDensity = ContentDensity.COMFORTABLE,
                cornerScale = 1f,
                navigationBarStyle = NavigationBarStyle.LIQUID_GLASS, glassQuality = GlassQuality.ADAPTIVE, detailCardStyle = DetailCardStyle.GLASS,
                detailLayout = DetailLayout.THEATER, floatingBarOpacity = 0.86f, floatingBarBlur = 16,
                gridColumns = 3, coverTitlePosition = CoverTitlePosition.OVERLAY, showStatus = false,
                icons = base.icons.copy(style = IconStyle.DUO, variant = IconVariant.B, color = IconColorSettings(IconColorMode.ACCENT)))
            BUNKOBON -> AccentPalettePreset.BUNKOBON_RED.apply(base).copy(frontendMode = FrontendMode.MODERN, appStyle = AppStyle.MIUIX, themeMode = ThemeMode.LIGHT,
                backgroundColor = 0xFFF8F6F0L, homeLayout = HomeLayout.COMPACT_INDEX, contentDensity = ContentDensity.COMPACT, showRating = false,
                cornerScale = 0.68f,
                navigationBarStyle = NavigationBarStyle.FLOATING, glassQuality = GlassQuality.LOW, detailCardStyle = DetailCardStyle.OUTLINED,
                detailLayout = DetailLayout.MINIMAL, floatingBarOpacity = 0.96f, floatingBarBlur = 8,
                coverTitlePosition = CoverTitlePosition.BELOW,
                icons = base.icons.copy(style = IconStyle.LINE, variant = IconVariant.A, color = IconColorSettings()))
            SAKUGA -> AccentPalettePreset.SAKUGA_AMBER.apply(base).copy(frontendMode = FrontendMode.MODERN, appStyle = AppStyle.CYBER_GLASS, themeMode = ThemeMode.DARK,
                backgroundColor = 0xFF15181EL, homeLayout = HomeLayout.BENTO, showRating = false, contentDensity = ContentDensity.COMFORTABLE,
                cornerScale = 0.75f,
                navigationBarStyle = NavigationBarStyle.FLOATING, glassQuality = GlassQuality.BLUR, detailCardStyle = DetailCardStyle.TONAL,
                detailLayout = DetailLayout.DASHBOARD, floatingBarOpacity = 0.92f, floatingBarBlur = 16,
                coverTitlePosition = CoverTitlePosition.BELOW,
                icons = base.icons.copy(style = IconStyle.SOFT, variant = IconVariant.A, color = IconColorSettings(IconColorMode.ACCENT)))
        }
    }
}

// Only reset collection geometry. A preset must never erase detail, game or audio adjustments.
internal fun TrackerSettings.withPresetCardGeometry(): TrackerSettings {
    val independent = setOf("detail", "game", "audio")
    // Capture only effective fallbacks. Clearing all.* must not change unrelated pages.
    fun <T> independentValues(values: Map<String, T>): Map<String, T> = buildMap {
        putAll(values.filterKeys { it.substringBefore('.') in independent || it.startsWith("series.series_hero_") })
        values.forEach { (key, value) ->
            if (!key.startsWith("all.")) return@forEach
            val part = key.removePrefix("all.")
            val pages = when {
                part.startsWith("detail_") -> listOf("detail")
                part == "cover" || CardInfoField.entries.any { it.storageKey == part } -> listOf("game", "audio")
                else -> emptyList()
            }
            for (page in pages) {
                val target = "$page.$part"
                if (target !in this) put(target, value)
            }
        }
    }
    return copy(
        visualStyles = CardStyles.encode(independentValues(CardStyles.decode(visualStyles))),
        visualOffsets = CardOffsets.encode(independentValues(CardOffsets.decode(visualOffsets))),
        cardGapDp = -1, infoScale = 1f, infoCornerDp = 7f, infoOpacity = 0.94f, infoTextOpacity = 1f,
        infoDarkBackgroundOpacity = 0.78f, infoLightBackgroundOpacity = 0.95f,
        coverImageOpacity = 1f, coverSaturation = 1f, coverFitMode = CoverFitMode.CROP,
        statusBadgeBackground = StatusBadgeBackground.STATUS, coverProgressAlpha = 0.84f,
        showCoverSubjectType = false, showCoverUpdateWeekday = false, showCoverSeriesCount = true,
        cardTitleSizeSp = 13, cardTitleWeight = 600, cardTitleLines = 2,
        seriesCoverCornerDp = -1f, seriesTitleSizeSp = 13, seriesTitleLines = 2,
        seriesCoverAspectRatio = "", seriesQuickEditSizeDp = 22,
    )
}
