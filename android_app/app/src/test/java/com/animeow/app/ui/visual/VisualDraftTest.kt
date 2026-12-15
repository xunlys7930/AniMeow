package com.animeow.app.ui.visual

import com.animeow.app.data.preferences.*
import com.animeow.app.ui.navigation.pageRoute
import com.animeow.app.ui.theme.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [36])
class VisualDraftTest {
    @Test fun layoutStylesSurviveFirstEditReopenAndRepeatedSwitches() {
        val original = VisualDraft(AppearanceSettings(showRating = true), TrackerSettings(cardTitleSizeSp = 14))
        val edited = original.titleTypography("all", size = 22).titleTypography("anime", size = 24)
            .copy(appearance = original.appearance.copy(showRating = false))
        val grid = edited.keepOtherLayouts(original)
        val list = edited.selectLayout(BentoCollectionLayout.LIST, original)
        assertEquals(list, grid.selectLayout(BentoCollectionLayout.LIST))
        assertEquals(14, list.tracker.cardTitleSizeSp)
        assertTrue(list.appearance.showRating)
        assertNull(list.styleByKey("title", "anime").titleSizeSp)
        val compact = list.titleTypography("all", size = 18).selectLayout(BentoCollectionLayout.COMPACT)
        assertEquals(14, compact.tracker.cardTitleSizeSp)
        val saved = compact.titleTypography("all", size = 12)
            .styledByKey("series_hero_title", "series", FieldStyle(scale = 130))
        val restored = TrackerSettingsCodec.fromJson(JSONObject(TrackerSettingsCodec.toJson(saved.tracker).toString()))
        val again = saved.copy(tracker = restored).selectLayout(BentoCollectionLayout.GRID)
        assertEquals(22, again.tracker.cardTitleSizeSp)
        assertEquals(24, again.styleByKey("title", "anime").titleSizeSp)
        assertEquals(130, again.styleByKey("series_hero_title", "series").scale)
        assertFalse(again.appearance.showRating)
        assertEquals(18, again.selectLayout(BentoCollectionLayout.LIST).tracker.cardTitleSizeSp)
        assertEquals(12, again.selectLayout(BentoCollectionLayout.COMPACT).tracker.cardTitleSizeSp)
    }

    private val base = VisualDraft(AppearanceSettings(), TrackerSettings())
    private val field = CardInfoField.TITLE
    private fun VisualDraft.position(layout: HomeLayout = appearance.homeLayout) =
        Positions(layout.storageKey, tracker.visualOffsets).get(field)

    @Test fun presetPreservesInheritedNonCollectionStylesAndExplicitZeroOffsets() {
        val before = TrackerSettings(
            visualStyles = "all.title,110,80,2,-1,-1;audio.title,120,90,1,-1,-1;all.detail_cover,130,60,0,-1,-1",
            visualOffsets = "all.title,5,6;game.title,0,0;all.detail_cover,4,2",
        )
        val after = before.withPresetCardGeometry()
        val styles = CardStyles.decode(after.visualStyles)
        assertEquals(110, styles["game.title"]?.scale)
        assertEquals(120, styles["audio.title"]?.scale)
        assertEquals(130, styles["detail.detail_cover"]?.scale)
        assertEquals(0 to 0, Positions("game", after.visualOffsets).get("title"))
        assertEquals(5 to 6, Positions("audio", after.visualOffsets).get("title"))
        assertEquals(4 to 2, Positions("detail", after.visualOffsets).get("detail_cover"))
        assertFalse(styles.containsKey("all.title"))
        assertEquals(0 to 0, Positions("bento", after.visualOffsets).get("title"))
        assertEquals(after, after.withPresetCardGeometry())
    }

    @Test fun legacyAndCustomFillsSurvivePresetsAndOnlyResetWithCoverSettings() {
        val old = TrackerSettingsCodec.fromJson(JSONObject().put("infoOpacity", 0.6))
        assertEquals(1f, old.cardSurfaceOpacity)
        assertEquals(-1f, old.statusFillOpacity)
        assertEquals(-1f, old.ratingFillOpacity)
        val tracker = old.copy(cardSurfaceOpacity = 0f, statusFillOpacity = 0.35f, ratingFillOpacity = 0.75f)
        val draft = VisualDraft(base.appearance.copy(floatingBarBottomMargin = 27),
            TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(tracker)))
        fun verify(a: AppearanceSettings, t: TrackerSettings) {
            assertEquals(27, a.floatingBarBottomMargin)
            assertEquals(0f, t.cardSurfaceOpacity)
            assertEquals(0.35f, t.statusFillOpacity)
            assertEquals(0.75f, t.ratingFillOpacity)
        }
        val bundle = ConfigurationBundle(draft.appearance, tracker = draft.tracker)
        AppearanceSuite.entries.forEach { suite ->
            val preview = suite.preview(bundle)
            verify(preview.appearance, requireNotNull(preview.tracker))
        }
        VisualStylePreset.entries.forEach { preset ->
            val saved = applyVisualPreset(draft, preset).onto(base)
            verify(saved.appearance, saved.tracker)
        }
        val reset = requireNotNull(resetAppearanceCategory(bundle, "cover").tracker)
        assertEquals(1f, reset.cardSurfaceOpacity)
        assertEquals(-1f, reset.statusFillOpacity)
        assertEquals(-1f, reset.ratingFillOpacity)
    }

    @Test fun scopedOffsetsInheritLegacyLayoutButCanOverrideWithZeroAndResetOneElement() {
        val legacy = base.copy(tracker = TrackerSettings(
            visualOffsets = "all.title,5,6;bento.title,3,2;game.title,7,8;series.title,-2,0",
        ))
        val scope = CardOffsets.collectionScope("bento", "anime")
        fun VisualDraft.at(subject: String, layout: String = "bento") =
            Positions(CardOffsets.collectionScope(layout, subject), tracker.visualOffsets).get(field)
        assertEquals(3 to 2, legacy.at("anime"))
        val moved = legacy.moveByKey("title", 0, 0, scope, false)
            .moveByKey("cover", -4, 1, scope, false)
        val saved = moved.copy(tracker = TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(moved.tracker)))
        assertEquals(0 to 0, saved.at("anime"))
        assertEquals(3 to 2, saved.at("book"))
        assertEquals(3 to 2, saved.at("live_action"))
        assertEquals(5 to 6, saved.at("anime", "poster_wall"))
        val reset = saved.resetPosition("title", scope)
        assertEquals(3 to 2, reset.at("anime"))
        assertEquals(-4 to 1, Positions(scope, reset.tracker.visualOffsets).get("cover"))
        val shared = saved.moveByKey("title", 1, -1, "bento", true)
        assertEquals(0 to 0, shared.at("anime"))
        assertEquals(1 to -1, shared.at("book"))
        assertEquals(7 to 8, Positions("game", shared.tracker.visualOffsets).get(field))
        assertEquals(-2 to 0, Positions("series", shared.tracker.visualOffsets).get(field))
    }

    @Test fun scopedTitleRetainsLegacyStylesAndOtherSubjectTypography() {
        val legacy = base.titleTypography("all", size = 17, lines = 2, weight = 500)
            .styled(field, "all", FieldStyle(scale = 110))
        val draft = legacy.titleTypography("anime", size = 21)
        val saved = TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(draft.tracker))
        assertEquals(17, saved.cardTitleSizeSp)
        assertEquals(FieldStyle(scale = 110, titleSizeSp = 21), CardStyles.decode(saved.visualStyles).styleFor(field, "anime"))
        assertEquals(FieldStyle(scale = 110), CardStyles.decode(saved.visualStyles).styleFor(field, "book"))
        val edited = draft.titleTypography("anime", lines = 0, weight = 700)
        assertEquals(FieldStyle(scale = 110, titleSizeSp = 21, titleLines = 0, titleWeight = 700), edited.style(field, "anime"))
        assertEquals(legacy, edited.styled(field, "anime", null))
    }

    @Test fun fullSetOfCategoryOffsetsSurvivesNormalization() {
        val offsets = buildMap {
            for (subject in listOf("anime", "book", "live_action", "all")) {
                for (layout in HomeLayout.entries) {
                    val scope = CardOffsets.collectionScope(layout.storageKey, subject)
                    for (key in CardStyles.elements) put("$scope.$key", -96 to -96)
                }
            }
        }
        val encoded = CardOffsets.encode(offsets)
        assertTrue(encoded.length > 8192)
        assertEquals(offsets, CardOffsets.decode(CardOffsets.normalize(encoded)))
    }

    @Test fun categoryStyleOverridesOnlyItsOwnTab() {
        val global = FieldStyle(scale = 125, layer = 1, ink = 0xff345678L)
        val local = global.copy(scale = 85, opacity = 65)
        val d = base.styled(field, "all", global).styled(field, "book", local)
        assertEquals(local, d.style(field, "book"))
        assertEquals(global, d.style(field, "anime"))
        assertEquals(global, d.styled(field, "book", null).style(field, "book"))
        assertEquals(d.tracker, TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(d.tracker)))
        assertEquals("", CardStyles.normalize("private-id,100,55,1,-1,-1"))
        assertEquals("all.title,200,10,5,-1,-1", CardStyles.normalize("all.title,205,0,9,-2,-1"))
    }

    @Test fun recoveryKeepsEditsButNotWallpaperOrLibraryFilters() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val recovery = DraftRecovery(context)
        recovery.clear()
        val privateBase = base.copy(appearance = base.appearance.copy(backgroundImagePath = "/private/photo.jpg"),
            tracker = base.tracker.copy(lastSelectedStatus = "自定义状态"))
        val editor = VisualController(recovery)
        editor.begin(privateBase)
        val history = requireNotNull(editor.history)
        history.change(privateBase.move(field, 15, 10, false))
        val raw = context.getSharedPreferences("collection_visual_draft", 0).getString("draft", null)!!
        assertFalse(raw.contains("/private/photo.jpg"))
        assertFalse(raw.contains("自定义状态"))
        assertEquals(15 to 10, recovery.read(base)!!.position())
        history.undo()
        assertNull(recovery.read(base))
        history.redo()
        val next = VisualController(recovery)
        next.begin(base)
        next.resolveDraft(true)
        assertEquals(15 to 10, next.draft!!.position())
        next.close()
        assertNull(recovery.read(base))
    }

    @Test fun guidesSnapOnlyWithinFourDp() {
        val card = androidx.compose.ui.geometry.Rect(0f, 0f, 120f, 200f)
        val item = androidx.compose.ui.geometry.Rect(48f, 5f, 68f, 25f)
        val guides = alignCard(item, card, 1f)
        assertEquals(60f, guides.x)
        assertEquals(2f, guides.dx)
        assertNull(guides.y)
        assertEquals(-5f, alignCard(item, card, 2f).dy)
    }

    @Test fun oldProfilesAndMalformedKeys() {
        assertEquals("", TrackerSettingsCodec.fromJson(JSONObject()).visualOffsets)
        assertEquals("all.title,96,-96", CardOffsets.normalize("account,1,2;all.title,150,-100;all.rating,bad,7"))
        assertEquals("", CardOffsets.normalize("all.title,1,2;".repeat(1000)))
    }

    @Test fun scopedPositionsRoundTrip() {
        val moved = base.move(field, 12, 9, true).move(field, 0, 0, false)
        assertEquals(0 to 0, moved.position())
        assertEquals(12 to 9, moved.position(HomeLayout.POSTER_WALL))
        val restored = TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(moved.tracker))
        assertEquals(moved.tracker, restored)
        assertEquals(base, moved.move(field, 0, 0, true))
    }

    @Test fun dragIsOneChangeAndNewBranchDropsRedo() {
        val h = History(base)
        h.preview(base.move(field, 2, 3, false))
        val end = base.move(field, 4, 7, false)
        h.change(end, base)
        h.undo()
        assertEquals(base, h.current)
        assertFalse(h.canUndo)
        h.redo()
        assertEquals(end, h.current)
        h.undo()
        h.change(base.move(field, 0, 8, true))
        assertFalse(h.canRedo)
    }

    @Test fun titleAndSpacingRoundTripWithBoundsAndLegacyDefaults() {
        val legacy = TrackerSettingsCodec.fromJson(JSONObject())
        assertEquals(-1, legacy.cardGapDp)
        assertEquals(0, legacy.cardTitleSizeSp)
        val custom = base.copy(tracker = base.tracker.copy(cardGapDp = 12, cardTitleSizeSp = 18,
            cardTitleWeight = 700, cardTitleLines = 3))
        assertEquals(custom, custom.onto(base))
        assertEquals(custom.tracker, TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(custom.tracker)))
        assertEquals(24, custom.tracker.copy(cardGapDp = 999).normalized().cardGapDp)
        assertEquals(5, custom.tracker.copy(cardTitleLines = 12).normalized().cardTitleLines)
    }

    @Test fun savingOnlyChangesEditorFields() {
        val current = base.copy(tracker = base.tracker.copy(lastSelectedStatus = "看完", sortAscending = true))
        val saved = base.move(field, 5, 6, false).onto(current)
        assertEquals(5 to 6, saved.position())
        assertEquals("看完", saved.tracker.lastSelectedStatus)
        assertTrue(saved.tracker.sortAscending)
    }

    @Test fun freeWidthAndHeightRoundTripWithLegacyCompatibility() {
        val resized = base.resized("title", "series", 12, 500)
        val style = resized.styleByKey("title", "series")
        assertEquals(24, style.widthDp)
        assertEquals(240, style.heightDp)
        assertEquals(
            "series.title,100,100,0,-1,-1,24,240",
            resized.tracker.visualStyles,
        )
        assertEquals(resized.tracker, TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(resized.tracker)))

        val legacy6 = CardStyles.decode("all.title,110,80,2,-1,-1")
        assertEquals(FieldStyle(scale = 110, opacity = 80, layer = 2, widthDp = 0, heightDp = 0), legacy6["all.title"])

        val autoReset = resized.resized("title", "series", 0, 0)
        assertEquals("series.title,100,100,0,-1,-1", autoReset.tracker.visualStyles)

        val coverMoved = base.moveByKey("cover", 8, -12, "game", false)
        assertEquals(8 to -12, Positions("game", coverMoved.tracker.visualOffsets).get("cover"))
        assertEquals(0 to 0, Positions("audio", coverMoved.tracker.visualOffsets).get("cover"))
    }

    @Test fun resolveVisualPageCoversAllRoutesAndFallback() {
        assertEquals(VisualPage.TRACKER, resolveVisualPage("tracker", "all"))
        assertEquals(VisualPage.GAME, resolveVisualPage("tracker", "game"))
        assertEquals(VisualPage.AUDIO, resolveVisualPage("tracker", "audio"))
        assertEquals(VisualPage.SERIES_DETAIL, resolveVisualPage("series/42", "all"))
        assertEquals(VisualPage.SERIES_SHELF, resolveVisualPage(com.animeow.app.ui.navigation.SERIES_SHELF_ROUTE, "all"))
        assertEquals(VisualPage.DETAIL, resolveVisualPage("anime/7", "all"))
        assertEquals(VisualPage.CALENDAR, resolveVisualPage("calendar?watchDate=2026-12-13", "all"))
        assertEquals(VisualPage.STATISTICS, resolveVisualPage(com.animeow.app.ui.navigation.AppDestination.STATISTICS.pageRoute, "all"))
        assertEquals(VisualPage.CHARACTER, resolveVisualPage("characters?characterId=3", "all"))
        assertEquals(VisualPage.COMMUNITY, resolveVisualPage(com.animeow.app.ui.navigation.AppDestination.COMMUNITY.pageRoute, "all"))
        assertEquals(VisualPage.DISCOVERY, resolveVisualPage("discovery", "all"))
        assertEquals(VisualPage.PROFILE, resolveVisualPage(com.animeow.app.ui.navigation.PERSONAL_CENTER_ROUTE, "all"))
        assertEquals(VisualPage.READER, resolveVisualPage(com.animeow.app.ui.navigation.NOVELIA_ROUTE, "all"))
        assertEquals(VisualPage.TRACKER, resolveVisualPage("unknown_route", "all"))
    }

    @Test fun resolveDensityKeyMapsVisualSubRoutesProperly() {
        assertEquals("tracker", resolveDensityKey("tracker", "all"))
        assertEquals("game", resolveDensityKey("tracker", "game"))
        assertEquals("audio", resolveDensityKey("tracker", "audio"))
        assertEquals("series", resolveDensityKey(com.animeow.app.ui.navigation.SERIES_SHELF_ROUTE, "all"))
        assertEquals("discovery", resolveDensityKey(com.animeow.app.ui.navigation.AppDestination.DISCOVERY.pageRoute, "all"))
        assertEquals("statistics", resolveDensityKey(com.animeow.app.ui.navigation.AppDestination.STATISTICS.pageRoute, "all"))
        assertEquals("community", resolveDensityKey(com.animeow.app.ui.navigation.AppDestination.COMMUNITY.pageRoute, "all"))
        assertEquals("settings", resolveDensityKey("settings/appearance", "all"))
    }

    @Test fun multiPageSettingsMergeWithoutOverwritingBrowsingOrPrivacy() {
        val current = base.copy(
            appearance = base.appearance.copy(
                backgroundImagePath = "/private/wallpaper.png",
                pageDensities = mapOf("tracker" to ContentDensity.COMFORTABLE, "other" to ContentDensity.SPACIOUS),
            ),
            tracker = base.tracker.copy(lastSelectedStatus = "在看", sortAscending = true),
        )
        val edited = base.copy(
            appearance = base.appearance.copy(
                detailLayout = DetailLayout.DASHBOARD,
                statisticsLayoutStyle = StatisticsLayoutStyle.DASHBOARD,
                characterLayout = CharacterLayout.GRID,
                communityStyle = CommunityStyle.WATERFALL,
                navigationBarStyle = NavigationBarStyle.LIQUID_GLASS,
                pageDensities = mapOf("series" to ContentDensity.COMPACT, "calendar" to ContentDensity.SPACIOUS),
            ),
        ).resized("cover", "audio", 96, 72)

        val merged = edited.onto(current)
        assertEquals("/private/wallpaper.png", merged.appearance.backgroundImagePath)
        assertEquals("在看", merged.tracker.lastSelectedStatus)
        assertTrue(merged.tracker.sortAscending)
        assertEquals(DetailLayout.DASHBOARD, merged.appearance.detailLayout)
        assertEquals(StatisticsLayoutStyle.DASHBOARD, merged.appearance.statisticsLayoutStyle)
        assertEquals(CharacterLayout.GRID, merged.appearance.characterLayout)
        assertEquals(CommunityStyle.WATERFALL, merged.appearance.communityStyle)
        assertEquals(NavigationBarStyle.LIQUID_GLASS, merged.appearance.navigationBarStyle)
        assertEquals(ContentDensity.COMPACT, merged.appearance.pageDensities["series"])
        assertEquals(ContentDensity.SPACIOUS, merged.appearance.pageDensities["calendar"])
        assertEquals(ContentDensity.SPACIOUS, merged.appearance.pageDensities["other"])
        assertEquals(96 to 72, merged.styleByKey("cover", "audio").let { it.widthDp to it.heightDp })
    }

    @Test fun detailStyleFieldsRoundTripWithLegacyDefaults() {
        val legacy = TrackerSettingsCodec.fromJson(JSONObject())
        assertEquals(0, legacy.detailTitleSizeSp)
        assertEquals(0, legacy.detailTitleLines)
        assertEquals(0, legacy.detailTitleWeight)
        assertEquals(-1f, legacy.detailCoverCornerDp, 0.01f)
        assertEquals("", legacy.detailCoverAspectRatio)
        assertEquals(0, legacy.detailProgressBarHeightDp)

        val custom = base.copy(
            tracker = base.tracker.copy(
                detailTitleSizeSp = 28,
                detailTitleLines = 2,
                detailTitleWeight = 700,
                detailCoverCornerDp = 16f,
                detailCoverAspectRatio = CoverAspectRatio.SQUARE.storageKey,
                detailProgressBarHeightDp = 8,
            ),
        )
        assertEquals(custom, custom.onto(base))
        assertEquals(custom.tracker, TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(custom.tracker)))
        assertEquals(36, custom.tracker.copy(detailTitleSizeSp = 99).normalized().detailTitleSizeSp)
        assertEquals(16, custom.tracker.copy(detailProgressBarHeightDp = 99).normalized().detailProgressBarHeightDp)
    }
}
