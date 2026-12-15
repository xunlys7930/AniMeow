package com.animeow.app.ui.navigation

import com.animeow.app.ui.manual.manualSections
import com.animeow.app.ui.search.rankActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingSearchActionsTest {
    @Test
    fun readingQueriesOpenTheIntendedDestinationAndHaveManualEntries() {
        val opened = mutableListOf<String>()
        val actions = readingSearchActions(navigate = { opened.add(it) }, openRecent = { opened.add("recent") })
        actions.rankActions("搜小说").first().onClick("搜小说")
        actions.rankActions("最近阅读").first().onClick("最近阅读")
        actions.rankActions("续读").first().onClick("续读")
        assertEquals(listOf(NOVELIA_ROUTE, "recent", "recent"), opened)

        val entries = manualSections().flatMap { it.entries }
        for (action in actions) {
            val entry = entries.single { it.title == action.title }
            assertTrue(entry.location.contains("全局搜索 > ${action.title}"))
        }
    }
}
