package com.animeow.app.ui.visual

import com.animeow.app.data.preferences.CardOffsets
import com.animeow.app.data.preferences.CardStyles
import com.animeow.app.data.preferences.FieldStyle
import com.animeow.app.data.preferences.SeriesCoverStackStyle
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.data.preferences.TrackerSettingsCodec
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.RatingBadgeColorStyle
import com.animeow.app.ui.theme.RatingIconStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36])
class VisualSeriesCardCapabilitiesTest {

    private val seriesParts = listOf(
        Part.SERIES_CARD,
        Part.SERIES_COVER,
        Part.SERIES_TITLE,
        Part.SERIES_BADGE,
        Part.SERIES_EDIT_BUTTON,
        Part.SERIES_SUMMARY,
    )

    @Test
    fun allSeriesPartsSupportFocusWithNonEmptyGroupsAndAttributes() {
        for (part in seriesParts) {
            assertTrue("${part.name} should support focus on TRACKER", part.supportsFocusOn(VisualPage.TRACKER))
            val groups = VisualCapabilities.groupsFor(VisualPage.TRACKER, part)
            assertTrue("${part.name} should have non-empty intent groups", groups.isNotEmpty())
            val defaultGroup = VisualCapabilities.defaultGroupFor(VisualPage.TRACKER, part)
            assertTrue("${part.name} defaultGroup should be in groups", defaultGroup in groups)
            for (group in groups) {
                val attrs = VisualCapabilities.attrsForGroup(VisualPage.TRACKER, part, group)
                assertTrue("${part.name}/$group should have non-empty attrs", attrs.isNotEmpty())
            }
        }
    }

    @Test
    fun seriesPartsExcludeSingleWorkOnlyAttributes() {
        val singleWorkOnlyAttrs = setOf(
            FocusAttr.STATUS_VISIBLE,
            FocusAttr.RATING_VISIBLE,
            FocusAttr.RATING_BGM,
            FocusAttr.PROGRESS_POS,
            FocusAttr.PROGRESS_ALPHA,
        )
        for (part in seriesParts) {
            val attrs = focusAttributesFor(VisualPage.TRACKER, part).toSet()
            val overlap = attrs.intersect(singleWorkOnlyAttrs)
            assertTrue("${part.name} must not expose single-work attrs: $overlap", overlap.isEmpty())
        }
    }

    @Test
    fun seriesOffsetsAndStylesDoNotPolluteSingleWorkCard() {
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        val movedSeries = base
            .moveByKey("series_cover", 4, -8, "bento", all = false)
            .moveByKey("series_title", -2, 6, "bento", all = false)
            .moveByKey("series_edit_button", -4, 4, "bento", all = false)
            .styledByKey("series_badge", "all", FieldStyle(scale = 120, opacity = 80))
            .styledByKey("series_edit_button", "all", FieldStyle(scale = 90, opacity = 75))

        val offsets = Positions("bento", movedSeries.tracker.visualOffsets)
        assertEquals(4 to -8, offsets.get("series_cover"))
        assertEquals(-2 to 6, offsets.get("series_title"))
        assertEquals(-4 to 4, offsets.get("series_edit_button"))
        assertEquals(0 to 0, offsets.get("cover"))
        assertEquals(0 to 0, offsets.get("title"))

        val styles = CardStyles.decode(movedSeries.tracker.visualStyles)
        assertEquals(120, styles["all.series_badge"]?.scale)
        assertEquals(90, styles["all.series_edit_button"]?.scale)
        assertFalse(styles.containsKey("all.cover"))
        assertFalse(styles.containsKey("all.status"))
        assertEquals(4 to -8, CardOffsets.decode(movedSeries.tracker.visualOffsets)["bento.series_cover"])
    }

    @Test
    fun seriesSettingsCodecRoundTripAndLegacyDefaults() {
        val customized = TrackerSettings(
            seriesCoverStackStyle = SeriesCoverStackStyle.SINGLE,
            seriesCoverCornerDp = 18f,
            seriesCoverAspectRatio = "square",
            seriesTitleSizeSp = 17,
            seriesTitleLines = 3,
            seriesQuickEditSizeDp = 22,
            seriesQuickEditOpacity = 0.65f,
        )
        val json = TrackerSettingsCodec.toJson(customized)
        val decoded = TrackerSettingsCodec.fromJson(json)
        assertEquals(SeriesCoverStackStyle.SINGLE, decoded.seriesCoverStackStyle)
        assertEquals(18f, decoded.seriesCoverCornerDp, 0.001f)
        assertEquals("square", decoded.seriesCoverAspectRatio)
        assertEquals(17, decoded.seriesTitleSizeSp)
        assertEquals(3, decoded.seriesTitleLines)
        assertEquals(22, decoded.seriesQuickEditSizeDp)
        assertEquals(0.65f, decoded.seriesQuickEditOpacity, 0.001f)

        val clamped = TrackerSettings(
            seriesQuickEditSizeDp = 99,
            seriesQuickEditOpacity = 0.01f,
        ).normalized()
        assertEquals(38, clamped.seriesQuickEditSizeDp)
        assertEquals(0.2f, clamped.seriesQuickEditOpacity, 0.001f)

        val legacy = TrackerSettingsCodec.fromJson(org.json.JSONObject())
        assertEquals(SeriesCoverStackStyle.THREE_LAYER, legacy.seriesCoverStackStyle)
        assertEquals(-1f, legacy.seriesCoverCornerDp, 0.001f)
        assertEquals("", legacy.seriesCoverAspectRatio)
        assertEquals(0, legacy.seriesTitleSizeSp)
        assertEquals(0, legacy.seriesTitleLines)
        assertEquals(26, legacy.seriesQuickEditSizeDp)
        assertEquals(0.88f, legacy.seriesQuickEditOpacity, 0.001f)
    }

    @Test
    fun visualDraftOntoPreservesSeriesAndRatingFields() {
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        val edited = VisualDraft(
            appearance = AppearanceSettings(
                showSeriesEditButton = false,
                ratingIconStyle = RatingIconStyle.STAR,
                ratingBadgeColorStyle = RatingBadgeColorStyle.CUSTOM,
                ratingBadgeCustomColor = 0xFF336699L,
            ),
            tracker = TrackerSettings(
                seriesCoverStackStyle = SeriesCoverStackStyle.TWO_LAYER,
                seriesCoverCornerDp = 16f,
                seriesCoverAspectRatio = "square",
                seriesTitleSizeSp = 18,
                seriesTitleLines = 2,
                seriesQuickEditSizeDp = 32,
                seriesQuickEditOpacity = 0.55f,
            ),
        )
        val merged = edited.onto(base)
        assertFalse(merged.appearance.showSeriesEditButton)
        assertEquals(RatingIconStyle.STAR, merged.appearance.ratingIconStyle)
        assertEquals(RatingBadgeColorStyle.CUSTOM, merged.appearance.ratingBadgeColorStyle)
        assertEquals(0xFF336699L, merged.appearance.ratingBadgeCustomColor)
        assertEquals(SeriesCoverStackStyle.TWO_LAYER, merged.tracker.seriesCoverStackStyle)
        assertEquals(16f, merged.tracker.seriesCoverCornerDp, 0.001f)
        assertEquals("square", merged.tracker.seriesCoverAspectRatio)
        assertEquals(18, merged.tracker.seriesTitleSizeSp)
        assertEquals(2, merged.tracker.seriesTitleLines)
        assertEquals(32, merged.tracker.seriesQuickEditSizeDp)
        assertEquals(0.55f, merged.tracker.seriesQuickEditOpacity, 0.001f)
    }

    @Test
    fun ratingPartExposesIconAndColorStyleAcrossPages() {
        for (page in listOf(VisualPage.TRACKER, VisualPage.SERIES_DETAIL, VisualPage.AUDIO)) {
            assertEquals(IntentGroup.APPEARANCE, VisualCapabilities.defaultGroupFor(page, Part.RATING))
            val attrs = focusAttributesFor(page, Part.RATING)
            assertTrue("${page.name} should expose RATING_ICON", FocusAttr.RATING_ICON in attrs)
            assertTrue("${page.name} should expose RATING_COLOR_STYLE", FocusAttr.RATING_COLOR_STYLE in attrs)
        }
        val modifiedDraft = VisualDraft(
            appearance = AppearanceSettings(
                ratingIconStyle = RatingIconStyle.PAW,
                ratingBadgeColorStyle = RatingBadgeColorStyle.THEME_PRIMARY,
            ),
            tracker = TrackerSettings(),
        )
        assertTrue(isFocusAttrModified(FocusAttr.RATING_ICON, modifiedDraft, Part.RATING, "all", "bento"))
        assertTrue(isFocusAttrModified(FocusAttr.RATING_COLOR_STYLE, modifiedDraft, Part.RATING, "all", "bento"))
    }

    @Test
    fun describeScopeExplicitlyDistinguishesSeriesFromSingleWorkCards() {
        val seriesScope = VisualCapabilities.describeScope(
            page = VisualPage.TRACKER,
            part = Part.SERIES_COVER,
            isLocalScope = false,
            subject = "all",
        )
        val singleScope = VisualCapabilities.describeScope(
            page = VisualPage.TRACKER,
            part = Part.COVER,
            isLocalScope = false,
            subject = "all",
        )
        assertTrue(seriesScope.contains("系列卡片"))
        assertTrue(seriesScope.contains("不影响单独作品卡片"))
        assertTrue(singleScope.contains("单独作品卡片"))
    }
}
