package com.animeow.app.data.preferences

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36])
class StartupCheckTest {
    @Test fun togglePersistsIndependentlyOfIgnoredVersion() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val store = MaintenancePreferences(context)
        val old = store.snapshot()
        try {
            store.setAutoCheckUpdates(false)
            store.setIgnoredVersion("2.4.1")
            assertEquals(MaintenanceSettings(false, "2.4.1"), MaintenancePreferences(context).snapshot())
            store.setIgnoredVersion("")
            assertFalse(MaintenancePreferences(context).snapshot().autoCheckUpdates)
            store.setAutoCheckUpdates(true)
            assertTrue(MaintenancePreferences(context).snapshot().autoCheckUpdates)
        } finally { store.save(old) }
    }
}
