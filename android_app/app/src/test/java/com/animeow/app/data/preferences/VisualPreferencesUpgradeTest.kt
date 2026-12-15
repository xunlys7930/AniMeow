package com.animeow.app.data.preferences

import android.app.Application
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.*
import com.animeow.app.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.sink
import okio.source
import org.junit.Assert.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class VisualPreferencesUpgradeTest {
    @get:Rule val folder = TemporaryFolder()
    private val jobs = mutableListOf<Job>()
    private fun file(name: String) = folder.root.resolve("$name.preferences_pb")

    // A process-wide Context delegate can already hold data from another test.
    // Use fresh stores for both launches and close them before reopening the same files.
    private fun open(name: String): androidx.datastore.core.DataStore<Preferences> {
        val job = SupervisorJob()
        jobs += job
        return PreferenceDataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file(name).absolutePath.toPath() },
            scope = CoroutineScope(job + Dispatchers.IO),
            migrations = if (name == "appearance_preferences") listOf(UnifiedAppearanceMigration) else emptyList(),
        )
    }

    private suspend fun closeStores() {
        jobs.forEach { it.cancelAndJoin() }
        jobs.clear()
    }

    @After fun tearDown() = runBlocking { closeStores() }

    @Test fun unownedSyncHistoryIsNotAssignedToTheNextLogin() = runBlocking {
        val name = "cloud_sync_preferences"
        val legacy = preferencesOf(
            booleanPreferencesKey("auto_sync_enabled") to true,
            intPreferencesKey("interval_hours") to 72,
            booleanPreferencesKey("unmetered_only") to true,
            stringPreferencesKey("conflict_policy") to "prefer_cloud",
            stringPreferencesKey("device_id") to "old-device",
            stringPreferencesKey("last_synced_fingerprint") to "unknown-owner",
            longPreferencesKey("last_remote_backup_id") to 7L,
            stringPreferencesKey("last_sync_at") to "old-time",
            stringPreferencesKey("last_sync_message") to "previous-private-message",
            longPreferencesKey("pending_conflict_backup_id") to 9L,
        )
        file(name).sink().buffer().use { PreferencesSerializer.writeTo(legacy, it) }
        fun prefs() = com.animeow.app.data.cloud.CloudSyncPreferences(open(name), null)
        val before = prefs()
        val options = before.configurationSnapshot()
        assertEquals(com.animeow.app.data.cloud.CloudSyncConfiguration(
            true, 72, true, com.animeow.app.data.cloud.CloudConflictPolicy.PREFER_CLOUD,
        ), options)
        val first = before.forAccount(11)
        val initial = first.snapshot()
        assertEquals("old-device", initial.deviceId)
        assertFalse(initial.backgroundAccountConfirmed)
        assertNull(initial.lastSyncMessage)
        assertNull(initial.lastRemoteBackupId)
        assertNull(initial.pendingConflictBackupId)
        assertNull(initial.lastSyncedFingerprint)
        assertNull(initial.lastSyncAt)
        first.markSynced("account-11", 7L, "first", "time-a")
        before.forAccount(12).markConflict(7L, "second", "time-b")
        closeStores()
        val restarted = prefs()
        assertEquals(options, restarted.configurationSnapshot())
        val a = restarted.forAccount(11).snapshot()
        val b = restarted.forAccount(12).snapshot()
        assertTrue(a.backgroundAccountConfirmed)
        assertEquals("account-11", a.lastSyncedFingerprint)
        assertNull(a.pendingConflictBackupId)
        assertFalse(b.backgroundAccountConfirmed)
        assertNull(b.lastSyncedFingerprint)
        assertEquals(7L, b.pendingConflictBackupId)
        assertEquals("second", b.lastSyncMessage)
        restarted.forAccount(12).markSynced("account-12", 8L, "success", "time-c")
        assertFalse(restarted.forAccount(11).snapshot().backgroundAccountConfirmed)
        assertTrue(restarted.forAccount(12).snapshot().backgroundAccountConfirmed)
        assertNull(restarted.snapshot().lastSyncMessage)
    }

    // Literal pre-upgrade keys are intentional: reading and writing through the same
    // current constants would not catch a renamed key or a lost preference.
    @Test fun existingFilesMigrateOnceAndUnrelatedEditsDoNotReapplyASuite() = runBlocking {
        suspend fun seed(name: String, data: Preferences) {
            file(name).sink().buffer().use { PreferencesSerializer.writeTo(data, it) }
        }
        suspend fun stored(name: String) = file(name).source().buffer().use {
            PreferencesSerializer.readFrom(it)
        }
        val oldAppearance = preferencesOf(
            stringPreferencesKey("frontend_mode") to "legacy",
            booleanPreferencesKey("frontend_mode_choice_made") to true,
            stringPreferencesKey("navigation_bar_style") to "minimal",
            stringPreferencesKey("legacy_navigation_bar_style") to "liquid_glass",
            stringPreferencesKey("calendar_layout_preset") to "month",
            stringPreferencesKey("legacy_calendar_layout_preset") to "agenda",
            intPreferencesKey("floating_bar_bottom_margin") to 0,
            floatPreferencesKey("floating_bar_opacity") to 0f,
            intPreferencesKey("floating_bar_height") to 68,
            intPreferencesKey("floating_bar_horizontal_margin") to 31,
            stringPreferencesKey("app_style") to "retro_pixel",
            stringPreferencesKey("app_font_choice") to "wenkai",
            floatPreferencesKey("font_scale") to 1.25f,
            stringPreferencesKey("motion_level") to "none",
            stringPreferencesKey("page_transition_style") to "soft_fade",
            stringPreferencesKey("home_layout") to "compact_index",
            stringPreferencesKey("page_densities") to """{"tracker":"compact","series":"spacious"}""",
            intPreferencesKey("grid_columns") to 2,
            booleanPreferencesKey("show_rating") to false,
        )
        val oldCalendar = preferencesOf(
            stringPreferencesKey("preset") to "journal",
            stringPreferencesKey("marker_style") to "dots",
            stringPreferencesKey("density") to "compact",
            booleanPreferencesKey("show_covers") to false,
            stringSetPreferencesKey("enabled_event_types") to setOf("air_date", "broadcast"),
        )
        val oldTracker = preferencesOf(
            stringPreferencesKey("bento_collection_layout") to "list",
            stringPreferencesKey("card_progress_placement") to "COVER_BOTTOM",
            intPreferencesKey("card_gap_dp") to 0,
            intPreferencesKey("card_title_lines") to 3,
            floatPreferencesKey("info_opacity") to 0.63f,
            floatPreferencesKey("info_light_background_opacity") to 0f,
            floatPreferencesKey("cover_image_opacity") to 0.74f,
            floatPreferencesKey("cover_progress_alpha") to 0.22f,
            stringPreferencesKey("visual_card_styles") to "all.title,120,78,2,-1,-1",
            stringPreferencesKey("visual_card_offsets") to "bento.title,-4,9",
        )
        seed("appearance_preferences", oldAppearance)
        seed("calendar_preferences", oldCalendar)
        seed("tracker_preferences", oldTracker)

        assertEquals(oldAppearance.asMap(), stored("appearance_preferences").asMap())
        val appearance = AppearancePreferences.fromStore(open("appearance_preferences"))
        val calendar = CalendarPreferences.fromStore(open("calendar_preferences"))
        val tracker = TrackerPreferences.fromStore(open("tracker_preferences"))
        val first = appearance.snapshot()
        assertEquals(FrontendMode.MODERN, first.frontendMode)
        assertEquals(NavigationBarStyle.LIQUID_GLASS, first.activeNavigationBarStyle)
        assertEquals(CalendarLayoutPreset.AGENDA, first.activeCalendarLayoutPreset)
        assertEquals(0, first.floatingBarBottomMargin)
        assertEquals(0f, first.floatingBarOpacity, 0f)
        assertEquals(68, first.floatingBarHeight)
        assertEquals(31, first.floatingBarHorizontalMargin)
        assertEquals(AppStyle.RETRO_PIXEL, first.appStyle)
        assertEquals(AppFontChoice.WENKAI, first.appFontChoice)
        assertEquals(1.25f, first.fontScale, 0f)
        assertEquals(MotionLevel.REDUCED, first.motionLevel)
        assertEquals(PageTransitionStyle.SOFT_FADE, first.pageTransitionStyle)
        assertEquals(HomeLayout.COMPACT_INDEX, first.homeLayout)
        assertEquals(ContentDensity.COMPACT, first.densityFor("tracker"))
        assertEquals(ContentDensity.SPACIOUS, first.densityFor("series"))
        assertEquals(2, first.gridColumns)
        assertFalse(first.showRating)
        val agenda = calendar.snapshot()
        assertEquals(CalendarPagePreset.JOURNAL, agenda.preset)
        assertEquals(CalendarMarkerStyle.DOTS, agenda.markerStyle)
        assertEquals(CalendarContentDensity.COMPACT, agenda.density)
        assertFalse(agenda.showCovers)
        assertFalse(agenda.showDateCovers)
        assertEquals(setOf("air_date", "broadcast"), agenda.enabledEventTypes)
        val cards = tracker.snapshot()
        assertEquals(BentoCollectionLayout.LIST, cards.bentoCollectionLayout)
        assertEquals(CardProgressPlacement.COVER_BOTTOM, cards.progressPlacement)
        assertEquals(0, cards.cardGapDp)
        assertEquals(3, cards.cardTitleLines)
        assertEquals(0.63f, cards.infoDarkBackgroundOpacity, 0f)
        assertEquals(0f, cards.infoLightBackgroundOpacity, 0f)
        assertEquals(0.74f, cards.coverImageOpacity, 0f)
        assertEquals(0.22f, cards.coverProgressAlpha, 0f)
        assertEquals("all.title,120,78,2,-1,-1", cards.visualStyles)
        assertEquals("bento.title,-4,9", cards.visualOffsets)
        assertEquals(1f, cards.cardSurfaceOpacity, 0f)
        assertEquals(-1f, cards.statusFillOpacity, 0f)
        assertEquals(-1f, cards.ratingFillOpacity, 0f)

        // First read must only persist the three deliberate classic-mode translations.
        val migrated = stored("appearance_preferences")
        assertEquals(oldAppearance.toMutablePreferences().apply {
            this[stringPreferencesKey("frontend_mode")] = "modern"
            this[stringPreferencesKey("navigation_bar_style")] = "liquid_glass"
            this[stringPreferencesKey("calendar_layout_preset")] = "agenda"
        }.asMap(), migrated.asMap())
        assertEquals(oldCalendar.asMap(), stored("calendar_preferences").asMap())
        assertEquals(oldTracker.asMap(), stored("tracker_preferences").asMap())
        assertFalse(UnifiedAppearanceMigration.shouldMigrate(migrated))

        appearance.setNavigationBarStyle(NavigationBarStyle.FLOATING)
        appearance.setCalendarLayoutPreset(CalendarLayoutPreset.WEEK)
        appearance.setFloatingBarBottomMargin(40)
        calendar.save(agenda.copy(showDateCovers = true))
        tracker.update { it.copy(showWeeklyRecap = true) }
        closeStores()
        assertEquals(first.copy(navigationBarStyle = NavigationBarStyle.FLOATING,
            calendarLayoutPreset = CalendarLayoutPreset.WEEK, floatingBarBottomMargin = 40),
            AppearancePreferences.fromStore(open("appearance_preferences")).snapshot())
        assertEquals(agenda.copy(showDateCovers = true), CalendarPreferences.fromStore(open("calendar_preferences")).snapshot())
        assertEquals(cards.copy(showWeeklyRecap = true), TrackerPreferences.fromStore(open("tracker_preferences")).snapshot())
        val updated = stored("appearance_preferences")
        assertFalse(UnifiedAppearanceMigration.shouldMigrate(updated))
        assertEquals("floating", updated[stringPreferencesKey("navigation_bar_style")])
        assertEquals("week", updated[stringPreferencesKey("calendar_layout_preset")])
        assertEquals(40, updated[intPreferencesKey("floating_bar_bottom_margin")])
    }
}
