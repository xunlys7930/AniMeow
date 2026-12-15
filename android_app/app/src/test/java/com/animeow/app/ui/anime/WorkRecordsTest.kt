package com.animeow.app.ui.anime

import com.animeow.app.data.local.WatchRecordEntity
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WorkRecordsTest {
    @Test fun onlyObservedDatesAppearAndRepeatCheckInsSurvive() {
        val rows = listOf(
            WatchRecordEntity(1, 4, 1, recordDate = "2026-01-01"),
            WatchRecordEntity(2, 4, 5, recordDate = "2026-02-02"),
            WatchRecordEntity(3, 4, 5, recordDate = "2026-02-02T17:15:00Z"),
            WatchRecordEntity(4, 4, 12, recordDate = "2026-03-01"),
            WatchRecordEntity(5, 9, 5, recordDate = "2026-04-01"),
        )
        val results = workCheckIns(rows, 4, ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf(12, 5, 5, 1), results.map { it.record.episode })
        assertEquals(listOf("2026-02-03 · 打卡于 01:15", "2026-02-02"), results.filter { it.record.episode == 5 }.map { it.label })
        assertTrue(workCheckIns(rows, 7).isEmpty())
    }
}
