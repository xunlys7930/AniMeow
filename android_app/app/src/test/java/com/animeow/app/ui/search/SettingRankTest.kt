package com.animeow.app.ui.search

import com.animeow.app.data.preferences.personalizationFields
import com.animeow.app.ui.icons.AppIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingRankTest {
    @Test fun exactNamesAndAliasesReachTheirTargetBeforeGenericMatches() {
        val controls = personalizationFields.values.flatten().mapNotNull { it.control }
        val icons = listOf("桌面图标与启动封面", "功能图标", "评分图标")
        val names = controls.map { it.title } + icons + listOf("云账号与设备备份", "导入原版与完整备份")
        val queries = controls.flatMap { control -> (control.aliases + control.title).map { it to control.title } } +
            listOf("图标换猫" to icons.first(), "换手机" to "云账号与设备备份", "恢复之前的收藏" to "云账号与设备备份")
        val actions = (listOf("相关设置") + names.distinct().reversed()).map {
            GlobalSearchAction(it, "", queries.joinToString(" ") { pair -> pair.first }, AppIcons.Settings) {}
        }
        assertTrue(queries.distinct().size >= 30)
        for ((query, title) in queries) assertEquals(query, title, actions.rankActions(query).first().title)
        assertEquals(icons, actions.rankActions("图标").take(3).map { it.title })
    }
}
