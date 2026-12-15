package com.animeow.app.ui.visual

import androidx.core.content.edit
import android.content.Context
import com.animeow.app.data.preferences.ConfigurationBundle
import com.animeow.app.data.preferences.ConfigurationBundleCodec
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings
import org.json.JSONObject

/** Save just the fields owned by this editor against clean defaults, never real library records. */
internal class DraftRecovery(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("collection_visual_draft", Context.MODE_PRIVATE)
    private val defaults = VisualDraft(AppearanceSettings(), TrackerSettings())

    var extendedRecovery: VisualDraft? = null
        private set

    fun clear() {
        extendedRecovery = null
        prefs.edit { remove("draft") }
    }

    fun checkpoint(value: VisualDraft) {
        val safe = value.onto(defaults)
        val data = ConfigurationBundleCodec.toJson(ConfigurationBundle(safe.appearance, safe.tracker))
        data.put("visualDraftVersion", 1)
        prefs.edit { putString("draft", data.toString()) }
    }

    fun read(base: VisualDraft): VisualDraft? {
        extendedRecovery = null
        val raw = prefs.getString("draft", null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val tracker = json.getJSONObject("tracker")
            // First two editor generations shared a codec. Only the latter owned navigation.
            val ambiguous = !json.has("visualDraftVersion") &&
                !tracker.has("detailTitleSizeSp") && !tracker.has("cardSurfaceOpacity")
            val current = ConfigurationBundleCodec.toJson(ConfigurationBundle(base.appearance, base.tracker))
            for (section in listOf("appearance", "tracker")) {
                val saved = json.getJSONObject(section)
                val live = current.getJSONObject(section)
                live.keys().forEach { key -> if (!saved.has(key)) saved.put(key, live.get(key)) }
            }
            val bundle = ConfigurationBundleCodec.fromJson(json)
            val full = VisualDraft(bundle.appearance, requireNotNull(bundle.tracker)).onto(base)
            if (!ambiguous) return@runCatching full
            val safe = full.collectionOnlyOnto(base)
            extendedRecovery = full.takeUnless { it == safe }
            safe
        }.getOrNull()?.takeUnless { it == base && extendedRecovery == null }.also { if (it == null) clear() }
    }

    // The exact set written by the collection-only editor before multi-page editing.
    private fun VisualDraft.collectionOnlyOnto(base: VisualDraft): VisualDraft {
        val a = appearance
        val t = tracker
        return VisualDraft(base.appearance.copy(
            homeLayout = a.homeLayout, gridColumns = a.gridColumns,
            pageDensities = (base.appearance.pageDensities - "tracker") + a.pageDensities.filterKeys { it == "tracker" },
            coverTitlePosition = a.coverTitlePosition, coverAspectRatio = a.coverAspectRatio,
            coverBadgeStyle = a.coverBadgeStyle, cardInfoOrder = a.cardInfoOrder,
            showTitle = a.showTitle, showStatus = a.showStatus, showRating = a.showRating,
            showProgress = a.showProgress,
        ), base.tracker.copy(
            cardGapDp = t.cardGapDp,
            cardTitleSizeSp = t.cardTitleSizeSp,
            cardTitleLines = t.cardTitleLines,
            cardTitleWeight = t.cardTitleWeight,
            bentoCollectionLayout = t.bentoCollectionLayout,
            visualStyles = t.visualStyles,
            visualOffsets = t.visualOffsets, progressPlacement = t.progressPlacement,
            showCoverRating = t.showCoverRating, showCoverStatus = t.showCoverStatus,
            showCoverProgress = t.showCoverProgress, showSubjectType = t.showSubjectType,
            showCoverSubjectType = t.showCoverSubjectType, showBangumiCardRating = t.showBangumiCardRating,
            coverCornerDp = t.coverCornerDp, coverImageOpacity = t.coverImageOpacity,
            coverSaturation = t.coverSaturation, infoScale = t.infoScale, infoCornerDp = t.infoCornerDp,
            infoTextOpacity = t.infoTextOpacity, coverProgressAlpha = t.coverProgressAlpha,
            homeModuleOrder = t.homeModuleOrder, showContinueWatching = t.showContinueWatching,
            showRecentAdded = t.showRecentAdded, showRecentPlayback = t.showRecentPlayback,
            showIncompleteMetadata = t.showIncompleteMetadata, showHomeCalendar = t.showHomeCalendar,
            showWeeklyRecap = t.showWeeklyRecap,
        ))
    }
}
