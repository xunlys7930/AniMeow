package com.animeow.app.data.preferences

import com.animeow.app.data.branding.LauncherIcon
import com.animeow.app.ui.theme.AppStyle
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CalendarLayoutPreset
import com.animeow.app.ui.theme.CardInfoField
import com.animeow.app.ui.theme.CharacterLayout
import com.animeow.app.ui.theme.CommunityGroupView
import com.animeow.app.ui.theme.CoverAspectRatio
import com.animeow.app.ui.theme.CoverBadgeStyle
import com.animeow.app.ui.theme.CoverTitlePosition
import com.animeow.app.ui.theme.DetailCardStyle
import com.animeow.app.ui.theme.DetailLayout
import com.animeow.app.ui.theme.DetailModule
import com.animeow.app.ui.theme.HomeLayout
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.theme.ProfileSearchStyle
import com.animeow.app.ui.theme.ContentDensity
import com.animeow.app.ui.theme.RatingIconStyle
import com.animeow.app.ui.theme.StatisticsChartStyle
import com.animeow.app.ui.theme.StatisticsLayoutStyle
import com.animeow.app.ui.theme.StatisticsMetric
import com.animeow.app.ui.theme.StatisticsModule
import com.animeow.app.ui.theme.StatisticsPreset
import com.animeow.app.ui.theme.SwipeAction
import com.animeow.app.ui.theme.ThemeMode
import com.animeow.app.ui.theme.TierListStyle
import com.animeow.app.ui.preferences.defaultPortableConfiguration
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36])
class ConfigurationBundleCodecTest {
    @Test fun legacyCollectionLayoutDoesNotResetNewerDetailAndSeriesEdits() {
        val local = TrackerSettings(
            detailTitleSizeSp = 22, detailTitleLines = 3, detailTitleWeight = 700,
            detailCoverCornerDp = 7f, detailCoverAspectRatio = "poster", detailProgressBarHeightDp = 9,
            seriesCoverStackStyle = SeriesCoverStackStyle.SINGLE, seriesCoverCornerDp = 10f,
            seriesCoverAspectRatio = "square", seriesTitleSizeSp = 17, seriesTitleLines = 2,
            seriesQuickEditSizeDp = 38, seriesQuickEditOpacity = 0.42f,
        )
        val profile = ConfigurationBundle(AppearanceSettings(), TrackerSettings(cardGapDp = 7))
        val json = ConfigurationBundleCodec.toJson(profile)
        val tracker = json.getJSONObject("tracker")
        val absent = listOf(
            "detailTitleSizeSp", "detailTitleLines", "detailTitleWeight", "detailCoverCornerDp",
            "detailCoverAspectRatio", "detailProgressBarHeightDp", "seriesCoverStackStyle",
            "seriesCoverCornerDp", "seriesCoverAspectRatio", "seriesTitleSizeSp", "seriesTitleLines",
            "seriesQuickEditSizeDp", "seriesQuickEditOpacity",
        )
        absent.forEach { tracker.remove(it) }
        val old = ConfigurationBundleCodec.fromJson(json)
        val rewritten = ConfigurationBundleCodec.toJson(old)
        absent.forEach { assertFalse(it, rewritten.getJSONObject("tracker").has(it)) }
        assertEquals(local.copy(cardGapDp = 7), ConfigurationBundleCodec.fromJson(rewritten).trackerFor(local))
        tracker.put("detailTitleLines", 0).put("seriesCoverStackStyle", "three_layer")
        assertEquals(local.copy(cardGapDp = 7, detailTitleLines = 0, seriesCoverStackStyle = SeriesCoverStackStyle.THREE_LAYER),
            ConfigurationBundleCodec.fromJson(json).trackerFor(local))
        assertEquals(profile.tracker, ConfigurationBundleCodec.fromJson(ConfigurationBundleCodec.toJson(profile)).trackerFor(local))
    }

    @Test fun oldCalendarProfilesPreserveDateCoversWhileExplicitOffStillApplies() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val preferences = CalendarPreferences(context)
        val profiles = ConfigurationProfileRepository(context)
        val initial = preferences.snapshot()
        val source = ConfigurationBundle(AppearancePreferences(context).snapshot(),
            calendar = CalendarDisplaySettings(showCovers = false, showDateCovers = false))
        val json = ConfigurationBundleCodec.toJson(source)
        json.getJSONObject("calendar").remove("showDateCovers")
        val saved = profiles.save("旧日历设置", ConfigurationBundleCodec.fromJson(json))
        try {
            val old = profiles.list().single { it.id == saved.id }.configuration
            assertFalse(ConfigurationBundleCodec.toJson(old).getJSONObject("calendar").has("showDateCovers"))
            preferences.save(CalendarDisplaySettings(showCovers = true, showDateCovers = true))
            profiles.applyConfiguration(old)
            val current = source.copy(calendar = CalendarDisplaySettings(showCovers = false, showDateCovers = true))
            assertEquals(current.calendar, preferences.snapshot())
            assertTrue(appearanceChanges(current, old).none { it.category == "calendar" })
            assertTrue(appearanceChanges(current, source).any { it.category == "calendar" })
            profiles.applyConfiguration(source)
            assertEquals(source.calendar, preferences.snapshot())
        } finally {
            preferences.save(initial)
            profiles.delete(saved.id)
        }
    }

    @Test fun applyingReloadedLegacyProfileKeepsFillsEditedSinceItWasSaved() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val profiles = ConfigurationProfileRepository(context)
        val preferences = TrackerPreferences(context)
        val json = ConfigurationBundleCodec.toJson(
            ConfigurationBundle(AppearanceSettings(), TrackerSettings(cardGapDp = 9, ratingFillOpacity = 0f)),
        )
        json.getJSONObject("tracker").apply {
            remove("cardSurfaceOpacity")
            remove("statusFillOpacity")
        }
        val saved = profiles.save("旧版收藏", ConfigurationBundleCodec.fromJson(json))
        val reloaded = profiles.list().single { it.id == saved.id }
        preferences.update { it.copy(cardSurfaceOpacity = 0f, statusFillOpacity = 0.45f, ratingFillOpacity = 1f) }
        profiles.apply(reloaded)
        val applied = preferences.snapshot()
        assertEquals(9, applied.cardGapDp)
        assertEquals(0f, applied.cardSurfaceOpacity, 0f)
        assertEquals(0.45f, applied.statusFillOpacity, 0f)
        assertEquals(0f, applied.ratingFillOpacity, 0f)
    }

    @Test fun olderV2FillsRemainUnspecifiedThroughProfileRewriteAndResolveAtApplyTime() {
        val keys = listOf("cardSurfaceOpacity", "statusFillOpacity", "ratingFillOpacity")
        val json = ConfigurationBundleCodec.toJson(
            ConfigurationBundle(AppearanceSettings(), TrackerSettings(cardGapDp = 8)),
        )
        keys.forEach { json.getJSONObject("tracker").remove(it) }
        val archive = JSONObject().put("profiles", JSONArray().put(JSONObject().put("configuration", json)))
        val rewritten = JSONObject(ConfigurationProfileRepository.normalizeSnapshotJson(archive.toString()))
            .getJSONArray("profiles").getJSONObject(0).getJSONObject("configuration")
        keys.forEach { assertFalse(rewritten.getJSONObject("tracker").has(it)) }

        val profile = ConfigurationBundleCodec.fromJson(rewritten)
        val current = TrackerSettings(cardSurfaceOpacity = 0f, statusFillOpacity = 0.35f, ratingFillOpacity = 0.7f)
        val later = current.copy(cardSurfaceOpacity = 0.8f, statusFillOpacity = 0f, ratingFillOpacity = 0f)
        for (base in listOf(current, later)) {
            val applied = profile.trackerFor(base)
            assertEquals(8, applied.cardGapDp)
            assertEquals(base.cardSurfaceOpacity, applied.cardSurfaceOpacity, 0f)
            assertEquals(base.statusFillOpacity, applied.statusFillOpacity, 0f)
            assertEquals(base.ratingFillOpacity, applied.ratingFillOpacity, 0f)
        }
    }

    @Test fun partialProfilesOnlyInheritOmittedFillsAndExplicitDefaultsStillApply() {
        val current = TrackerSettings(cardSurfaceOpacity = 0.25f, statusFillOpacity = 0.5f, ratingFillOpacity = 0.75f)
        val saved = TrackerSettings(cardSurfaceOpacity = 1f, statusFillOpacity = -1f, ratingFillOpacity = 0f)
        val json = ConfigurationBundleCodec.toJson(ConfigurationBundle(AppearanceSettings(), saved))
        assertEquals(saved, ConfigurationBundleCodec.fromJson(json).trackerFor(current))
        json.getJSONObject("tracker").put("statusFillOpacity", JSONObject.NULL)
        val partial = ConfigurationBundleCodec.fromJson(json)
        val restored = ConfigurationBundleCodec.fromJson(ConfigurationBundleCodec.toJson(partial))
        assertEquals(saved.copy(statusFillOpacity = 0.5f), restored.trackerFor(current))
        assertEquals(current, ConfigurationBundleCodec.fromJson(JSONObject()).trackerFor(current))
    }

    @Test fun profilePreviewSkipsMissingFillsButShowsExplicitTransparentAndFollowStyle() {
        val current = ConfigurationBundle(
            AppearanceSettings(), TrackerSettings(cardSurfaceOpacity = 0.2f, statusFillOpacity = 0.3f, ratingFillOpacity = 0.4f),
        )
        val json = ConfigurationBundleCodec.toJson(current)
        val tracker = json.getJSONObject("tracker")
        tracker.remove("cardSurfaceOpacity")
        tracker.remove("statusFillOpacity")
        tracker.remove("ratingFillOpacity")
        val old = ConfigurationBundleCodec.fromJson(json)
        assertTrue(appearanceChanges(current, old).none { it.label.endsWith("底色不透明度") })

        tracker.put("statusFillOpacity", -1.0).put("ratingFillOpacity", 0.0)
        val changes = appearanceChanges(current, ConfigurationBundleCodec.fromJson(json))
        assertFalse(changes.any { it.label == "卡片底色不透明度" })
        assertEquals("跟随样式", changes.single { it.label == "状态底色不透明度" }.after)
        assertEquals("0%", changes.single { it.label == "评分底色不透明度" }.after)
    }

    @Test fun coverProgressOpacitySurvivesPortableConfigurations() {
        val source = ConfigurationBundle(AppearanceSettings(), tracker = TrackerSettings(coverProgressAlpha = 0.82f))
        val restored = ConfigurationBundleCodec.fromJson(ConfigurationBundleCodec.toJson(source))
        assertEquals(0.82f, restored.tracker!!.coverProgressAlpha, 0.0001f)
    }

    @Test
    fun roundTripsEveryPortableSection() {
        val source = ConfigurationBundle(
            appearance = AppearanceSettings(
                appStyle = AppStyle.RETRO_PIXEL,
                themeMode = ThemeMode.DARK,
                homeLayout = HomeLayout.COMPACT_INDEX,
                detailLayout = DetailLayout.MAGAZINE,
                contentDensity = ContentDensity.SPACIOUS,
                motionLevel = MotionLevel.REDUCED,
                useDynamicColor = true,
                fontScale = 1.4f,
                appFontChoice = com.animeow.app.ui.theme.AppFontChoice.CUSTOM,
                customFontId = "a".repeat(64),
                customFontName = "本机字体.ttf",
                cornerScale = 0.7f,
                gridColumns = 6,
                showTitle = false,
                showStatus = false,
                showRating = false,
                showProgress = false,
                coverBadgeStyle = CoverBadgeStyle.CORNER,
                ratingIconStyle = RatingIconStyle.TROPHY,
                coverTitlePosition = CoverTitlePosition.HIDDEN,
                coverAspectRatio = CoverAspectRatio.LANDSCAPE,
                detailCardStyle = DetailCardStyle.GLASS,
                profileSearchStyle = ProfileSearchStyle.HIDDEN,
                showDiscovery = false,
                showCalendar = false,
                showCommunity = true,
                showCommunityActivityInProfile = true,
                showStatistics = true,
                showAssistant = false,
                showAgentEntryInHome = false,
                showAgentEntryInProfile = false,
                showAgentEntryInDetail = false,
                detailModuleOrder = DetailModule.entries.reversed(),
                cardInfoOrder = CardInfoField.entries.reversed(),
                hiddenDetailModules = setOf(DetailModule.REMINDER, DetailModule.SERIES),
                cardSwipeActionsEnabled = true,
                swipeStartAction = SwipeAction.EDIT,
                swipeEndAction = SwipeAction.TRASH,
                hapticFeedback = true,
                soundFeedback = true,
                autoCompleteStatus = false,
                completionStatus = "归档",
                accentColor = 0xFF00A6A6L,
                randomAccentOnLaunch = true,
                navigationOrder = listOf("profile", "community", "statistics", "calendar", "discovery", "tracker", "assistant"),
                startDestination = "profile",
                statisticsModuleOrder = StatisticsModule.entries.reversed(),
                hiddenStatisticsModules = setOf(StatisticsModule.ANALYSIS),
                statisticsPreset = StatisticsPreset.ANALYSIS,
                statisticsDensity = ContentDensity.SPACIOUS,
                statisticsStatusChart = StatisticsChartStyle.RANKED,
                statisticsTagChart = StatisticsChartStyle.RANKED,
                statisticsLayoutStyle = StatisticsLayoutStyle.DASHBOARD,
                hiddenStatisticsMetrics = setOf(StatisticsMetric.STREAK, StatisticsMetric.AVERAGE_RATING),
                communityGroupView = CommunityGroupView.LIST,
                communityDensity = ContentDensity.COMPACT,
                communityShowDescription = false,
                communityShowDownloads = false,
                tierListStyle = TierListStyle.MINIMAL,
                tierListCount = 3,
                tierBoardTitle = "完全自定义榜单",
                tierDisplayLabels = listOf("神", "佳", "良", "普", "弃"),
                characterLayout = CharacterLayout.GRID,
                characterShowMetadata = false,
                characterShowRating = false,
                calendarLayoutPreset = CalendarLayoutPreset.AGENDA,
                floatingBarHeight = 72,
                navigationBarStyle = com.animeow.app.ui.theme.NavigationBarStyle.LIQUID_GLASS,
                legacyNavigationBarStyle = com.animeow.app.ui.theme.NavigationBarStyle.MINIMAL,
                legacyCalendarLayoutPreset = CalendarLayoutPreset.MONTH,
                floatingBarOpacity = 0f,
                floatingBarBlur = 40,
                navigationLabelMode = com.animeow.app.ui.theme.NavigationLabelMode.ICONS_ONLY,
            ),
            tracker = TrackerSettings(
                showCoverRating = false,
                showBangumiCardRating = true,
                autoSyncNetworkCovers = true,
                infoOpacity = 0.62f,
                infoTextOpacity = 0.74f,
                infoDarkBackgroundOpacity = 0.46f,
                infoLightBackgroundOpacity = 0.83f,
                bentoCollectionLayout = BentoCollectionLayout.COMPACT,
                coverImageOpacity = 0.72f,
                coverSaturation = 0.4f,
                coverFitMode = CoverFitMode.FIT,
                statusBadgeBackground = StatusBadgeBackground.CUSTOM,
                statusBadgeCustomColor = 0xFFE7D8B1,
                showContinueWatching = false,
                showRecentAdded = true,
            ),
            discovery = DiscoveryNetworkSettings(
                metadataLookupOrder = MetadataLookupStep.entries.reversed(),
                aniListProxyUrl = "https://example.org/graphql",
                allowAniListProxy = false,
                contributePublicMetadata = false,
                showServerSource = true,
                includeServerInAllSources = true,
                display = DiscoveryDisplayConfig(
                    layout = DiscoveryResultLayout.GRID,
                    gridColumns = 5,
                    density = ContentDensity.COMPACT,
                    showSource = false,
                    showScore = true,
                    showAirDate = false,
                    showTags = false,
                ),
            ),
            calendar = CalendarDisplaySettings(showCovers = false, showDateCovers = true, hiddenModules = setOf(CalendarModule.HISTORY)),
            editor = AnimeEditorSettings(
                preset = AnimeEditorPreset.CUSTOM,
                hiddenModules = setOf(AnimeEditorModule.REMINDER),
            ),
            branding = PortableBrandingSettings(launcherIcon = LauncherIcon.ORIGINAL, tapToSkip = false),
        )

        val restored = ConfigurationBundleCodec.fromJson(ConfigurationBundleCodec.toJson(source))

        assertEquals(source, restored)
        assertEquals(6, restored.sectionCount)
    }

    @Test
    fun normalizingV1ProfileDoesNotInventNewSections() {
        val legacy = JSONObject()
            .put("schemaVersion", 1)
            .put(
                "profiles",
                JSONArray().put(
                    JSONObject()
                        .put("id", "legacy")
                        .put("name", "旧外观")
                        .put("settings", AppearanceSettingsCodec.toJson(AppearanceSettings())),
                ),
            )

        val normalized = JSONObject(ConfigurationProfileRepository.normalizeSnapshotJson(legacy.toString()))
        val profile = normalized.getJSONArray("profiles").getJSONObject(0)
        val configuration = profile.getJSONObject("configuration")

        assertEquals(2, normalized.getInt("schemaVersion"))
        assertTrue(configuration.has("appearance"))
        assertFalse(configuration.has("tracker"))
        assertFalse(configuration.has("branding"))
    }

    @Test
    fun defaultResetCoversEveryPortableCustomizationSection() {
        val defaults = defaultPortableConfiguration()

        assertEquals(AppearanceSettings(), defaults.appearance)
        assertEquals(TrackerSettings(), defaults.tracker)
        assertEquals(DiscoveryNetworkSettings(), defaults.discovery)
        assertEquals(CalendarDisplaySettings(), defaults.calendar)
        assertEquals(AnimeEditorSettings(), defaults.editor)
        assertEquals(PortableBrandingSettings(), defaults.branding)
        assertEquals(6, defaults.sectionCount)
    }

    @Test
    fun legacyAppearanceWithoutMetricSelectionUsesNewSafeDefault() {
        val restored = AppearanceSettingsCodec.fromJson(JSONObject())

        assertEquals(StatisticsLayoutStyle.CLASSIC, restored.statisticsLayoutStyle)
        assertEquals(setOf(StatisticsMetric.STREAK), restored.hiddenStatisticsMetrics)
    }

    @Test
    fun legacyProfilesKeepSafeNetworkDefaultsAndMigrateDuplicateLayout() {
        val restored = ConfigurationBundleCodec.fromJson(JSONObject("""{"appearance":{"homeLayout":"recommend_grid"},"discovery":{}}"""))
        assertEquals(HomeLayout.POSTER_WALL, restored.appearance.homeLayout)
        assertEquals(1f, restored.appearance.floatingBarOpacity)
        assertEquals(MetadataLookupStep.entries.toList(), restored.discovery!!.metadataLookupOrder)
        assertTrue(restored.discovery.allowAniListProxy)
        assertEquals(listOf(MetadataLookupStep.ANILIST, MetadataLookupStep.SERVER, MetadataLookupStep.BANGUMI, MetadataLookupStep.KITSU, MetadataLookupStep.TVMAZE, MetadataLookupStep.PROXY),
            MetadataLookupStep.fromStorage("anilist,unknown,anilist,server"))
        assertEquals(MetadataLookupStep.entries.toList(), MetadataLookupStep.fromStorage("server,bangumi,anilist,proxy"))
        assertEquals(MetadataLookupStep.PROXY, MetadataLookupStep.fromStorage("proxy,bangumi,server,anilist").first())
    }

    @Test
    fun legacyAppearanceKeepsAssistantTabHiddenAndNativeEntriesVisibleByDefault() {
        val restored = AppearanceSettingsCodec.fromJson(JSONObject())
        assertFalse(restored.showCommunity)
        assertFalse(restored.showCommunityActivityInProfile)
        assertFalse(restored.showAssistant)
        assertTrue(restored.showAgentEntryInHome)
        assertTrue(restored.showAgentEntryInProfile)
        assertTrue(restored.showAgentEntryInDetail)
    }
}
