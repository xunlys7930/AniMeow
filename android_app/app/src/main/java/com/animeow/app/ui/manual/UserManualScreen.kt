package com.animeow.app.ui.manual

import com.animeow.app.ui.icons.AppIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.TextButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeow.app.BuildConfig
import com.animeow.app.data.preferences.UserManualPreferences
import com.animeow.app.ui.components.LocalAnimeSharedTransitionState
import com.animeow.app.ui.playback.PlaybackActivity
import com.animeow.app.ui.reader.RecentBookReadingSheet
import com.animeow.app.ui.search.SearchTerms
import com.animeow.app.ui.search.ToolNames

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserManualScreen(
    onBack: () -> Unit,
    initialQuery: String = "",
    onNavigate: (String) -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember { UserManualPreferences(context) }
    var query by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var showTips by rememberSaveable { mutableStateOf(false) }
    val allSections = remember {
        manualSections()
    }
    val sections = remember(allSections, query, category) { filterManualSections(allSections, query, category) }
    var showRecentBooks by rememberSaveable { mutableStateOf(false) }
    if (showRecentBooks) {
        val shared = LocalAnimeSharedTransitionState.current
        RecentBookReadingSheet(
            onDismiss = { showRecentBooks = false },
            onOpenAnimeDetail = { id ->
                shared?.clearOrigin(id)
                onNavigate("anime/$id")
            },
        )
    }
    val totalEntries = sections.sumOf { it.entries.size }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("用户使用手册")
                        Text(
                            "v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Back, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showTips = true }) {
                        Icon(AppIcons.Idea, contentDescription = "每日提示")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotBlank()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(AppIcons.Close, contentDescription = "清空搜索")
                            }
                        }
                    } else {
                        null
                    },
                    placeholder = { Text("搜索功能名称、关键词或位置") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                )
            }
            item(key = "categories") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(category == null, { category = null }, { Text("全部") })
                    allSections.forEach { section ->
                        FilterChip(category == section.title, { category = section.title }, { Text(section.title) })
                    }
                }
            }
            if (query.isNotBlank() || category != null) {
                item {
                    Text(
                        "找到 $totalEntries 条结果",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (sections.isEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                if (category != null) "「$category」中没有匹配的内容。" else "没有匹配的内容。试试「备份」「角色」「社区」或「主题」。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (category != null) {
                                TextButton(onClick = { category = null }) { Text("在全部分类中搜索") }
                            }
                        }
                    }
                }
            } else {
                sections.forEach { section ->
                    item(key = "header-${section.title}") {
                        Text(
                            section.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(section.entries, key = { "${section.title}-${it.title}" }) { entry ->
                        ManualEntryCard(entry, onNavigate) { showRecentBooks = true }
                    }
                }
            }
        }
    }
    if (showTips) ManualTipSettings(preferences) { showTips = false }
}

internal fun filterManualSections(sections: List<ManualSection>, query: String, category: String?): List<ManualSection> {
    val text = query.trim()
    val terms = SearchTerms(text)
    val visible = sections.filter { section ->
        if (category != null) section.title == category else text.isNotEmpty() || section.title != "更新与迁移记录"
    }
    if (text.isEmpty()) return visible
    // Global search passes a topic title. Surface that article ahead of incidental mentions.
    return visible.mapNotNull { section ->
        val entries = section.entries.mapNotNull { entry ->
            val score = if (terms.isEmpty) {
                if (listOf(section.title, entry.title, entry.description, entry.location, entry.keywords)
                        .any { it.contains(text, ignoreCase = true) }) 0 else null
            } else terms.rank(entry.title, entry.keywords, entry.location, section.title, entry.description)
            score?.let { it to entry }
        }.sortedBy { it.first }
        if (entries.isEmpty()) null else entries.first().first to section.copy(entries = entries.map { it.second })
    }.sortedBy { it.first }.map { it.second }
}

@Composable
internal fun ManualEntryCard(entry: ManualEntry, onNavigate: (String) -> Unit, onRecentBooks: () -> Unit) {
    val context = LocalContext.current
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                entry.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                entry.location,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (entry.title) {
                ToolNames.HISTORY -> TextButton(onClick = { context.startActivity(PlaybackActivity.history(context)) }) {
                    Text("查看播放历史")
                }
                "动画离线缓存", "下载批量处理与清理" -> TextButton(onClick = { context.startActivity(PlaybackActivity.downloads(context)) }) {
                    Text("打开下载管理")
                }
                "最近阅读" -> TextButton(onClick = onRecentBooks) { Text("查看最近阅读") }
                else -> manualDestination(entry.title)?.let { (label, route) ->
                    TextButton(onClick = { onNavigate(route) }) { Text(label) }
                }
            }
        }
    }
}
