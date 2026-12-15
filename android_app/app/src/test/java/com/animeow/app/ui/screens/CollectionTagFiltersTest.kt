package com.animeow.app.ui.screens

import com.animeow.app.ui.tracker.AdvancedLibraryFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionTagFiltersTest {
    @Test fun fixedCollectionDoesNotCountAsAnExtraFilter() {
        val live = AdvancedLibraryFilters(subjectType = "live_action")
        assertEquals(0, advancedFilterCount(live, "live_action"))
        assertEquals(1, advancedFilterCount(live, "all"))
        assertEquals(2, advancedFilterCount(live.copy(tagIds = setOf(1L), years = setOf("2026")), "live_action"))
    }

    @Test fun categorizesDatesAndLanguagesByName() {
        val examples = mapOf(
            "2024" to CollectionTagKind.DATE,
            "2024-07-08" to CollectionTagKind.DATE,
            "２０２４年７月" to CollectionTagKind.DATE,
            "2024/13" to CollectionTagKind.OTHER,
            "Sci-Fi 2" to CollectionTagKind.ENGLISH,
            "異世界アニメ" to CollectionTagKind.JAPANESE,
            "ﾛﾎﾞｯﾄ" to CollectionTagKind.JAPANESE,
            "时空冒险" to CollectionTagKind.CHINESE,
            "후기" to CollectionTagKind.OTHER,
        )
        examples.forEach { (name, kind) -> assertEquals(name, kind, collectionTagKind(name)) }
    }

    @Test fun purpleIncludesUnsetColorsAndUnsetCanBeIsolated() {
        assertTrue(CollectionTagColor.ALL.matches(null))
        assertTrue(CollectionTagColor.BLUE.matches(0xFF3482FF))
        assertTrue(CollectionTagColor.BLUE.matches(0xFF2678BD))
        assertTrue(CollectionTagColor.PURPLE.matches(0xFF8A4FD0))
        assertTrue(CollectionTagColor.PURPLE.matches(null))
        assertTrue(CollectionTagColor.UNSET.matches(null))
        assertFalse(CollectionTagColor.UNSET.matches(0xFF8A4FD0))
        assertTrue(CollectionTagColor.OTHER.matches(0xFFE85D75))
        assertFalse(CollectionTagColor.OTHER.matches(null))
    }
}
