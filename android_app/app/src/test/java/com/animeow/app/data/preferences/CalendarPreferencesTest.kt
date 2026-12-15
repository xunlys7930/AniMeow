package com.animeow.app.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarPreferencesTest {
    @Test
    fun monthFocusPresetKeepsCalendarCompact() {
        val settings = calendarPresetSettings(CalendarPagePreset.MONTH_FOCUS)

        assertEquals(CalendarMarkerStyle.DOTS, settings.markerStyle)
        assertEquals(CalendarContentDensity.COMPACT, settings.density)
        assertTrue(settings.showCovers)
        assertFalse(settings.showDateCovers)
        assertTrue(CalendarModule.HISTORY in settings.hiddenModules)
    }

    @Test
    fun calendarPresetsKeepBothCoverChoicesAndFilters() {
        for (preset in CalendarPagePreset.entries) for (agenda in listOf(true, false)) for (dates in listOf(true, false)) {
            val original = CalendarDisplaySettings(showCovers = agenda, showDateCovers = dates,
                enabledEventTypes = DEFAULT_CALENDAR_EVENT_TYPES.take(1).toSet())
            val result = calendarPresetSettings(preset, original)
            assertEquals(agenda, result.showCovers)
            assertEquals(dates, result.showDateCovers)
            assertEquals(original.enabledEventTypes, result.enabledEventTypes)
        }
    }

    @Test
    fun normalizationRepairsInvalidModuleAndFilterState() {
        val settings = CalendarDisplaySettings(
            moduleOrder = listOf(CalendarModule.SCHEDULE, CalendarModule.SCHEDULE),
            hiddenModules = CalendarModule.entries.toSet(),
            enabledEventTypes = emptySet(),
        ).normalized()

        assertEquals(CalendarModule.entries.size, settings.moduleOrder.size)
        assertTrue(settings.hiddenModules.size < CalendarModule.entries.size)
        assertEquals(DEFAULT_CALENDAR_EVENT_TYPES, settings.enabledEventTypes)
    }

    @Test
    fun calendarDensityPresetsHaveVisibleSizeDifferences() {
        assertTrue(CalendarContentDensity.COMPACT.spacingScale < 0.7f)
        assertTrue(CalendarContentDensity.COMPACT.itemScale < CalendarContentDensity.COMFORTABLE.itemScale)
        assertTrue(CalendarContentDensity.RELAXED.spacingScale > 1.3f)
        assertTrue(CalendarContentDensity.RELAXED.itemScale > CalendarContentDensity.COMFORTABLE.itemScale)
    }
}
