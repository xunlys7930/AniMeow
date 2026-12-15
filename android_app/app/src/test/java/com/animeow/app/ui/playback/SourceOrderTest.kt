package com.animeow.app.ui.playback

import com.animeow.app.data.remote.PlaybackSource
import com.animeow.app.data.remote.PlaybackWork
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceOrderTest {
    private val quantum = PlaybackSource("lziapi", "来源")
    private val a = PlaybackSource("a", "甲")
    private val b = PlaybackSource("b", "乙")
    private val sources = listOf(quantum, a, b)

    @Test fun lowerPrioritySurvivesRememberedSelection() {
        assertEquals(listOf(a,b,quantum), sources.orderedSources("lziapi"))
        assertEquals(listOf(b,a,quantum), sources.orderedSources("b"))
        assertEquals(listOf(quantum), listOf(quantum).orderedSources(null))
    }

    @Test fun combinedResultsKeepManualFilterAvailable() {
        val groups = sources.map { source -> PlaybackSearchGroup(source, false,
            listOf(PlaybackWork("1", if (source == quantum) "星" else "星之旅", ""))) }
        assertEquals(listOf(a,b,quantum), groups.playbackSearchResults("星", null).map { it.first })
        assertEquals(quantum, groups.playbackSearchResults("星", quantum.id).single().first)
    }
}
