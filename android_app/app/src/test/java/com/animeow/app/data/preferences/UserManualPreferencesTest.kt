package com.animeow.app.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserManualPreferencesTest {
    @get:Rule val folder = TemporaryFolder()
    private val topics = listOf("同步", "下载", "阅读")

    private fun withStore(block: suspend (DataStore<Preferences>) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(
                scope = scope,
                storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                    folder.root.resolve("manual.preferences_pb").absolutePath.toPath()
                },
            )
            block(store)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun competingLaunchesClaimOnlyOnceAndOnlyAnOpenDialogCanRestore() = withStore { store ->
        val day = LocalDate.of(2026, 12, 31)
        val claims = coroutineScope {
            List(8) {
                async(Dispatchers.Default) { UserManualPreferences(store) { day }.claimDailyTip { topics } }
            }.awaitAll().filterNotNull()
        }
        val chosen = claims.single()
        val preferences = UserManualPreferences(store) { day }
        assertNull(preferences.claimDailyTip { error("Already shown, do not load tips") })
        assertEquals(chosen, preferences.claimDailyTip(chosen) { topics })
        assertNull(preferences.claimDailyTip("已移除") { topics })
        assertNull(preferences.claimDailyTip(chosen) { topics - chosen })
        preferences.setDisplayMode(ManualDisplayMode.NEVER)
        assertNull(preferences.claimDailyTip(chosen) { error("Disabled") })
    }

    @Test
    fun legacyNeverSurvivesUpgradeAndSkipTodayWorksBeforeAnyPromptAndExpires() = withStore { store ->
        val modeKey = stringPreferencesKey("display_mode")
        val dateKey = stringPreferencesKey("last_shown_date")
        store.edit { it[modeKey] = "NEVER"; it[dateKey] = "bad date" }
        var date = LocalDate.of(2028, 2, 29)
        fun preferences() = UserManualPreferences(store) { date }
        assertNull(preferences().claimDailyTip { error("Disabled") })
        date = date.plusDays(1)
        assertNull(preferences().claimDailyTip { error("Still disabled") })
        preferences().setDisplayMode(ManualDisplayMode.SKIP_TODAY)
        assertEquals(UserManualSettings(ManualDisplayMode.SKIP_TODAY, "2028-03-01"), preferences().snapshot())
        assertNull(preferences().claimDailyTip { error("Skipped") })
        date = date.plusDays(1)
        assertEquals(ManualDisplayMode.DAILY, preferences().snapshot().displayMode)
        val next = requireNotNull(preferences().claimDailyTip { topics })
        date = date.minusDays(1)
        assertNull(preferences().claimDailyTip { error("Clock moved back to a skipped date") })
        date = date.plusDays(2)
        assertEquals(topics[(topics.indexOf(next) + 1) % topics.size], preferences().claimDailyTip { topics })
    }

    @Test
    fun rotationHandlesExtremeDatesReorderingRemovalAndEmptyCatalogs() = withStore { store ->
        var date = LocalDate.MIN
        val preferences = UserManualPreferences(store) { date }
        assertNull(preferences.claimDailyTip { listOf(" ", "") })
        val first = requireNotNull(preferences.claimDailyTip { topics })
        val reordered = listOf(first, first, "新条目", "旧条目")
        date = LocalDate.MAX
        assertEquals("新条目", preferences.claimDailyTip { reordered })
        date = LocalDate.of(1970, 1, 1)
        assertEquals(topics.first(), preferences.claimDailyTip { topics })
        date = date.plusDays(1)
        assertEquals("唯一", preferences.claimDailyTip { listOf("唯一") })
    }

    @Test
    fun legacyDateAlreadyShownDoesNotReplayAndRotationCoversEachTopicBeforeRepeating() = withStore { store ->
        var date = LocalDate.of(2026, 12, 31)
        store.edit {
            it[stringPreferencesKey("display_mode")] = "DAILY"
            it[stringPreferencesKey("last_shown_date")] = date.toString()
        }
        val preferences = UserManualPreferences(store) { date }
        assertNull(preferences.claimDailyTip { error("Already displayed by previous version") })
        val seen = List(topics.size + 1) {
            date = date.plusDays(1)
            preferences.claimDailyTip { topics }
        }
        assertEquals(topics.toSet(), seen.dropLast(1).toSet())
        assertEquals(seen.first(), seen.last())
    }
}
