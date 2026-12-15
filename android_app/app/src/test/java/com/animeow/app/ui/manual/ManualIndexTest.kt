package com.animeow.app.ui.manual

import com.animeow.app.ui.navigation.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualIndexTest {
    @Test fun uniqueTasksAndReadOnlyLinks() {
        val sections = manualSections()
        assertEquals("开始收藏", sections.first().title)
        assertTrue(sections.none { it.title.startsWith("2.") })
        val entries = sections.flatMap { it.entries }
        assertEquals(entries.size, entries.distinctBy { it.title }.size)
        assertTrue(entries.size >= 152)
        assertTrue(entries.none { "追番页" in it.location || "按对象细调" in it.location })
        val links = entries.mapNotNull { manualDestination(it.title) }
        assertTrue(links.size >= 40)
        assertTrue(links.all { (label, route) -> label.isNotBlank() && route.isNotBlank() && "{" !in route })
        assertEquals(customizationRoute(section = "icons"), manualDestination("功能图标与交互动效")?.second)
        assertEquals(NOVELIA_DOWNLOADS_ROUTE, manualDestination("找回下载的小说")?.second)
        assertNull(manualDestination("分集信息"))
    }
}
