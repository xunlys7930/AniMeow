package com.animeow.app.ui.navigation

import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.manual.filterManualSections
import com.animeow.app.ui.manual.manualDestination
import com.animeow.app.ui.manual.manualSections
import com.animeow.app.ui.screens.toolSectionIndex
import com.animeow.app.ui.search.GlobalSearchAction
import com.animeow.app.ui.search.ToolNames
import com.animeow.app.ui.search.rankActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSearchActionsTest {
    @Test
    fun renamedActionsOpenTheTargetAndDistinguishCheckInsFromPlayback() {
        val opened = mutableListOf<String>()
        val actions = listOf(
            GlobalSearchAction("同步", "真人影视", "特摄同步", AppIcons.Sync) { opened.add("sync") },
        ) + toolSearchActions(
            navigate = { opened.add(it) },
            openHistory = { opened.add("history") },
            openDownloads = { opened.add("downloads") },
        )
        val cases = mapOf(
            "资料库与全部工具" to PROFILE_TOOLS_ROUTE,
            "工具箱" to PROFILE_TOOLS_ROUTE,
            "分类显示" to "$PROFILE_TOOLS_ROUTE?section=categories",
            "打开 音声" to "$PROFILE_TOOLS_ROUTE?section=categories",
            "导入旧版数据" to "$PROFILE_TOOLS_ROUTE?section=data",
            "从备份恢复" to "$PROFILE_TOOLS_ROUTE?section=data",
            "恢复原生备份" to "$PROFILE_TOOLS_ROUTE?section=data",
            "真人影视" to LIVE_SEARCH_ROUTE,
            "特摄" to LIVE_SEARCH_ROUTE,
            "LIVE-action" to LIVE_SEARCH_ROUTE,
            "播放历史" to "history",
            "观看历史" to "history",
            "观看记录" to WORK_RECORDS_ROUTE,
            "按集号" to WORK_RECORDS_ROUTE,
            "下载记录" to "downloads",
            "视频 下载" to "downloads",
            "动画离线缓存" to "downloads",
            "下载管理" to "downloads",
        )
        for ((query, destination) in cases) {
            actions.rankActions(query).first().onClick(query)
            assertEquals(query, destination, opened.last())
        }
        assertEquals(cases.size, opened.size)
        assertTrue(actions.rankActions("观看记录").any { it.title == ToolNames.HISTORY })
    }

    @Test
    fun manualSearchSupportsAliasesAndPrioritizesExactLinkedArticles() {
        val sections = manualSections()
        val cases = mapOf(
            "下载记录" to "动画离线缓存",
            "视频　下载" to "动画离线缓存",
            "播放 记录" to ToolNames.HISTORY,
            "Live-Action" to ToolNames.LIVE,
            "显示 音声" to ToolNames.CATEGORIES,
            "从备份恢复" to "恢复原生备份",
            "导入旧版数据" to "导入原版数据",
        )
        for ((query, title) in cases) {
            val matches = filterManualSections(sections, query, null).flatMap { it.entries }
            assertTrue(query, matches.any { it.title == title })
        }
        for (title in listOf("最近阅读", "播放历史", "全部工具", "获取小说")) {
            assertEquals(title, filterManualSections(sections, title, null).first().entries.first().title)
        }
        assertTrue(filterManualSections(sections, "下载记录", "读书与书架").isEmpty())
        assertTrue(filterManualSections(sections, "", null).none { it.title == "更新与迁移记录" })
        assertEquals(NOVELIA_ROUTE, manualDestination("获取小说")?.second)
        assertEquals(LIVE_SEARCH_ROUTE, manualDestination("真人影视与特摄")?.second)
        assertEquals("$PROFILE_TOOLS_ROUTE?section=data", manualDestination("导入原版数据")?.second)
        assertEquals("$PROFILE_TOOLS_ROUTE?section=categories", manualDestination("分类显示")?.second)
    }

    @Test
    fun sectionLinksAccountForTheSeparateReadingAndViewingRows() {
        assertEquals(0, toolSectionIndex(null))
        assertEquals(0, toolSectionIndex("unknown"))
        assertEquals(1, toolSectionIndex("reading"))
        assertEquals(2, toolSectionIndex("categories"))
        assertEquals(4, toolSectionIndex("library"))
        assertEquals(5, toolSectionIndex("data"))
        assertEquals(6, toolSectionIndex("extensions"))
        assertEquals(7, toolSectionIndex("help"))
    }
}
