package com.animeow.app.ui.search

import java.util.Locale

private val searchSeparators = Regex("[\\s　·・:：—_\\-]+")
private val searchWordBoundary = Regex("[\\s　]+")

internal fun normalizeSearchText(value: String): String =
    value.trim().lowercase(Locale.ROOT).replace(searchSeparators, "")

internal class SearchTerms(query: String) {
    private val phrase = normalizeSearchText(query)
    private val words = query.trim().split(searchWordBoundary)
        .map(::normalizeSearchText).filter(String::isNotEmpty)
    val isEmpty: Boolean get() = phrase.isEmpty()

    fun rank(title: String, vararg fields: String?): Int? {
        if (isEmpty) return null
        val name = normalizeSearchText(title)
        if (name == phrase) return 0
        if (name.startsWith(phrase)) return 1
        if (phrase in name) return 2
        val values = fields.mapNotNull { it?.let(::normalizeSearchText) }
        if (values.any { phrase in it }) return 3
        if (words.size > 1 && words.all { word -> word in name || values.any { word in it } }) return 4
        return null
    }
}

internal fun <T> List<T>.rankedSearch(rank: (T) -> Int?): List<T> =
    mapNotNull { item -> rank(item)?.let { score -> item to score } }
        .sortedBy { it.second }
        .map { it.first }

internal fun List<GlobalSearchAction>.rankActions(query: String): List<GlobalSearchAction> {
    val terms = SearchTerms(query)
    val control = com.animeow.app.data.preferences.findPersonalizationControl(query)?.control?.title
    val preferred = when (query.trim()) {
        "图标" -> listOf("桌面图标与启动封面", "功能图标", "评分图标")
        "图标换猫", "桌面图标", "换桌面图标" -> listOf("桌面图标与启动封面")
        "换手机", "恢复之前的收藏" -> listOf("云账号与设备备份", "导入原版与完整备份")
        else -> listOfNotNull(control)
    }
    return rankedSearch { action ->
        val priority = preferred.indexOf(action.title)
        if (priority >= 0) priority - preferred.size else terms.rank(action.title, action.subtitle, action.keywords)
    }
}
