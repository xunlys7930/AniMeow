package com.animeow.app.data.preferences

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.animeow.app.ui.theme.CalendarLayoutPreset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CalendarModePersistenceTest {
    @Test fun selectedViewSurvivesRecreationAndAppearanceChanges() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppearancePreferences(context)
        val original = prefs.snapshot()
        try {
            prefs.setCalendarLayoutPreset(CalendarLayoutPreset.WEEK)
            assertEquals(CalendarLayoutPreset.WEEK, AppearancePreferences(context).snapshot().activeCalendarLayoutPreset)
            CalendarPreferences(context).save(CalendarPreferences(context).snapshot())
            assertEquals(CalendarLayoutPreset.WEEK, prefs.snapshot().activeCalendarLayoutPreset)
            prefs.setCalendarLayoutPreset(CalendarLayoutPreset.MONTH)
            assertEquals(CalendarLayoutPreset.MONTH, AppearancePreferences(context).snapshot().activeCalendarLayoutPreset)
        } finally {
            prefs.restore(original)
        }
    }
}
