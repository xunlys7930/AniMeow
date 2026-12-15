package com.animeow.app.ui.visual

import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.CardOffsets
import com.animeow.app.data.preferences.AppearanceSettingsCodec
import com.animeow.app.data.preferences.BentoCollectionLayout
import com.animeow.app.data.preferences.TrackerSettingsCodec
import org.json.JSONObject

// Only card fields can cross this boundary. Never restore theme, account or filters on a layout tap.
private val appearanceKeys = listOf(
    "coverTitlePosition", "coverAspectRatio", "coverBadgeStyle", "cardInfoOrder",
    "showTitle", "showStatus", "showRating", "showProgress",
    "showSeriesEditButton", "showPinBadges", "ratingIconStyle", "ratingBadgeColorStyle",
    "ratingBadgeCustomColor", "statusChipFilled",
)
private val trackerKeys = listOf(
    "cardGapDp", "cardTitleSizeSp", "cardTitleLines", "cardTitleWeight",
    "visualStyles", "visualOffsets", "progressPlacement", "showCoverRating",
    "showCoverStatus", "showCoverProgress", "showSubjectType", "showCoverSubjectType",
    "showSeriesCount", "showCoverSeriesCount", "showUpdateWeekday", "showCoverUpdateWeekday",
    "showBangumiCardRating", "coverCornerDp", "coverImageOpacity", "coverSaturation",
    "infoScale", "infoCornerDp", "infoTextOpacity", "cardSurfaceOpacity",
    "statusFillOpacity", "ratingFillOpacity", "coverProgressAlpha", "seriesCoverStackStyle",
    "seriesCoverCornerDp", "seriesCoverAspectRatio", "seriesTitleSizeSp", "seriesTitleLines",
    "seriesQuickEditSizeDp", "seriesQuickEditOpacity", "statusBadgeBackground", "statusBadgeCustomColor",
    "infoOpacity", "infoDarkBackgroundOpacity", "infoLightBackgroundOpacity", "coverFitMode",
)

private fun JSONObject.copyFields(source: JSONObject, keys: List<String>) = apply {
    for (key in keys) if (source.has(key)) put(key, source.get(key))
}

private val otherPages = setOf("game", "audio", "detail")
private fun independent(key: String) =
    key.substringBefore('.') in otherPages ||
        key.substringAfter('.').startsWith("detail_") || key.startsWith("series.series_hero_")

private fun <T> merge(current: Map<String, T>, incoming: Map<String, T>) =
    incoming.filterKeys { !independent(it) } + current.filterKeys(::independent)

private fun VisualDraft.cardFields() = JSONObject()
    .copyFields(AppearanceSettingsCodec.toJson(appearance), appearanceKeys)
    .copyFields(TrackerSettingsCodec.toJson(tracker), trackerKeys)

private fun VisualDraft.savedLayouts() = runCatching {
    JSONObject(tracker.layoutCardStyles.ifBlank { "{}" })
}.getOrElse { JSONObject() }

// Old installations have one shared style. Seed untouched layouts from the pre-edit state.
internal fun VisualDraft.keepOtherLayouts(before: VisualDraft): VisualDraft {
    if (tracker.layoutCardStyles.isNotEmpty() || this == before) return this
    val initial = before.cardFields()
    if (initial.toString() == cardFields().toString()) return this
    return seedLayouts(before)
}

internal fun VisualDraft.seedLayouts(before: VisualDraft = this): VisualDraft {
    if (tracker.layoutCardStyles.isNotEmpty()) return this
    val initial = before.cardFields()
    val saved = JSONObject()
    for (layout in BentoCollectionLayout.entries) {
        if (layout != tracker.bentoCollectionLayout) saved.put(layout.storageKey, initial)
    }
    return copy(tracker = tracker.copy(layoutCardStyles = saved.toString()))
}

internal fun VisualDraft.selectLayout(target: BentoCollectionLayout, before: VisualDraft = this): VisualDraft {
    if (target == tracker.bentoCollectionLayout) return this
    val saved = savedLayouts()
    val baseline by lazy { before.cardFields() }
    val fields = saved.optJSONObject(target.storageKey)?.let { stored ->
        // Older snapshots may not include settings added in a later version.
        JSONObject().copyFields(baseline, appearanceKeys).copyFields(baseline, trackerKeys)
            .copyFields(stored, appearanceKeys).copyFields(stored, trackerKeys)
    } ?: baseline
    val siblings = JSONObject()
    for (layout in BentoCollectionLayout.entries) {
        if (layout == target) continue
        siblings.put(layout.storageKey, if (layout == tracker.bentoCollectionLayout) cardFields()
            else saved.optJSONObject(layout.storageKey) ?: baseline)
    }
    val a = AppearanceSettingsCodec.fromJson(JSONObject().copyFields(fields, appearanceKeys))
    val t = TrackerSettingsCodec.fromJson(JSONObject().copyFields(fields, trackerKeys))
    return VisualDraft(
        appearance.copy(
            coverTitlePosition = a.coverTitlePosition,
            coverAspectRatio = a.coverAspectRatio,
            coverBadgeStyle = a.coverBadgeStyle,
            cardInfoOrder = a.cardInfoOrder,
            showTitle = a.showTitle,
            showStatus = a.showStatus,
            showRating = a.showRating,
            showProgress = a.showProgress,
            showSeriesEditButton = a.showSeriesEditButton,
            showPinBadges = a.showPinBadges,
            ratingIconStyle = a.ratingIconStyle,
            ratingBadgeColorStyle = a.ratingBadgeColorStyle,
            ratingBadgeCustomColor = a.ratingBadgeCustomColor,
            statusChipFilled = a.statusChipFilled,
        ),
        tracker.copy(
            bentoCollectionLayout = target,
            layoutCardStyles = siblings.toString(),
            cardGapDp = t.cardGapDp,
            cardTitleSizeSp = t.cardTitleSizeSp,
            cardTitleLines = t.cardTitleLines,
            cardTitleWeight = t.cardTitleWeight,
            visualStyles = CardStyles.encode(merge(CardStyles.decode(tracker.visualStyles), CardStyles.decode(t.visualStyles))),
            visualOffsets = CardOffsets.encode(merge(CardOffsets.decode(tracker.visualOffsets), CardOffsets.decode(t.visualOffsets))),
            progressPlacement = t.progressPlacement,
            showCoverRating = t.showCoverRating,
            showCoverStatus = t.showCoverStatus,
            showCoverProgress = t.showCoverProgress,
            showSubjectType = t.showSubjectType,
            showCoverSubjectType = t.showCoverSubjectType,
            showSeriesCount = t.showSeriesCount,
            showCoverSeriesCount = t.showCoverSeriesCount,
            showUpdateWeekday = t.showUpdateWeekday,
            showCoverUpdateWeekday = t.showCoverUpdateWeekday,
            showBangumiCardRating = t.showBangumiCardRating,
            coverCornerDp = t.coverCornerDp,
            coverImageOpacity = t.coverImageOpacity,
            coverSaturation = t.coverSaturation,
            infoScale = t.infoScale,
            infoCornerDp = t.infoCornerDp,
            infoTextOpacity = t.infoTextOpacity,
            cardSurfaceOpacity = t.cardSurfaceOpacity,
            statusFillOpacity = t.statusFillOpacity,
            ratingFillOpacity = t.ratingFillOpacity,
            coverProgressAlpha = t.coverProgressAlpha,
            seriesCoverStackStyle = t.seriesCoverStackStyle,
            seriesCoverCornerDp = t.seriesCoverCornerDp,
            seriesCoverAspectRatio = t.seriesCoverAspectRatio,
            seriesTitleSizeSp = t.seriesTitleSizeSp,
            seriesTitleLines = t.seriesTitleLines,
            seriesQuickEditSizeDp = t.seriesQuickEditSizeDp,
            seriesQuickEditOpacity = t.seriesQuickEditOpacity,
            statusBadgeBackground = t.statusBadgeBackground,
            statusBadgeCustomColor = t.statusBadgeCustomColor,
            infoOpacity = t.infoOpacity,
            infoDarkBackgroundOpacity = t.infoDarkBackgroundOpacity,
            infoLightBackgroundOpacity = t.infoLightBackgroundOpacity,
            coverFitMode = t.coverFitMode,
        ),
    )
}
