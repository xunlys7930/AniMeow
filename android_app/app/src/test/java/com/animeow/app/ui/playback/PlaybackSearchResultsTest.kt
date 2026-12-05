package com.animeow.app.ui.playback

import com.animeow.app.data.remote.PlaybackSource
import com.animeow.app.data.remote.PlaybackWork
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSearchResultsTest {
    private val first = PlaybackSource("first", "来源一")
    private val second = PlaybackSource("second", "来源二")
    private val unrelated = PlaybackWork("award", "第75届奥斯卡颁奖典礼", "")
    private val contained = PlaybackWork("review", "重看千与千寻", "")
    private val exact = PlaybackWork("film", "千与千寻", "")
    private val prefix = PlaybackWork("special", "千与千寻：幕后花絮", "")
    private val laterExact = exact.copy(title = "千与·千寻")
    private val groups = listOf(
        PlaybackSearchGroup(first, results = listOf(unrelated, contained, exact)),
        PlaybackSearchGroup(second, results = listOf(prefix, laterExact)),
    )

    @Test fun allSourcesAreRankedTogetherAndKeepTheirSource() {
        assertEquals(
            listOf(first to exact, second to laterExact, second to prefix, first to contained, first to unrelated),
            groups.playbackSearchResults(" 千与千寻 ", sourceId = null),
        )
    }

    @Test fun singleSourceKeepsItsReturnedOrder() {
        assertEquals(
            listOf(first to unrelated, first to contained, first to exact),
            groups.playbackSearchResults("千与千寻", sourceId = first.id),
        )
    }
}
