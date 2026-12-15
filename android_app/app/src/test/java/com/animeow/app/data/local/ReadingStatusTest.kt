package com.animeow.app.data.local

import org.junit.Test
import org.junit.Assert.assertEquals

class ReadingStatusTest {
    @Test fun onlyUnchangedDefaultsGetUniqueReadingLabels() {
        fun item(id: Long, name: String) = WatchStatusEntity(id, name, 0, 0)
        val defaults = listOf(item(1, "在看"), item(2, "看完"), item(3, "想看"), item(4, "弃坑"))
        assertEquals(mapOf("在看" to "在读", "看完" to "读完", "想看" to "想读"), readingStatusLabels(defaults))
        assertEquals(emptyMap<String, String>(), readingStatusLabels(listOf(item(1, "精读"), item(9, "在看"))))
        assertEquals(null, readingStatusLabels(defaults + item(8, "想读"))["想看"])
        assertEquals("想看", defaults[2].name)
    }
}
