package com.animeow.app.ui.games

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.animeow.app.data.games.gameTagNames
import com.animeow.app.ui.components.StableModalBottomSheet

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GameTagPicker(
    available: List<String>, initial: String = "", busy: Boolean = false, batch: Boolean = false, embedded: Boolean = false,
    onSave: (String, Boolean) -> Unit, onDismiss: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(gameTagNames(initial)) }
    var created by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var remove by rememberSaveable { mutableStateOf(false) }
    val options = remember(available, created, selected) { (available + created + selected).distinct() }
    val name = query.trim()
    val shownTags = remember(options, name) { options.filter { it.contains(name, ignoreCase = true) } }
    val lengthValid = selected.joinToString("，").length <= 1024
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (batch) "批量管理游戏标签" else "选择游戏标签", style = MaterialTheme.typography.titleLarge)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(120.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (batch) item(span = { GridItemSpan(maxLineSpan) }) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!remove, { remove = false }, label = { Text("添加标签") }, enabled = !busy)
                        FilterChip(remove, { remove = true }, label = { Text("移除标签") }, enabled = !busy)
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(),
                        label = { Text("搜索或新建标签") }, enabled = !busy, singleLine = true)
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(if (batch) "确认后只修改所选标签。" else "确认后将标签加入游戏编辑草稿。",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!remove && name.isNotBlank() && name !in options && gameTagNames(name).size == 1) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        TextButton(enabled = !busy, onClick = {
                            created = created + name
                            selected = selected + name
                            query = ""
                        }) { Text("新建并选择“$name”") }
                    }
                }
                items(shownTags, key = { it }) { tag ->
                    FilterChip(tag in selected, { selected = if (tag in selected) selected - tag else selected + tag },
                        label = { Text(tag) }, enabled = !busy)
                }
                if (shownTags.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(if (name.isEmpty() && !remove) "输入名称新建标签，确认后才会应用到游戏。" else "没有匹配的标签")
                }
            }
            if (!lengthValid) Text("所选标签过长，请减少后再保存", color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(enabled = !busy, onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(enabled = !busy && lengthValid && (!batch || selected.isNotEmpty()), onClick = { onSave(selected.joinToString("，"), remove) }, modifier = Modifier.weight(1f)) { Text(if (busy) "正在保存…" else "确认") }
            }
        }
    }
    if (embedded) content() else androidx.compose.ui.window.Dialog(onDismissRequest = { if (!busy) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) { content() }
    }
}

@Composable
internal fun GameTagManager(available: List<String>, busy: Boolean, onChange: (String, String?) -> Unit, onDismiss: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val shownTags = remember(available, query) { available.filter { it.contains(query.trim(), ignoreCase = true) } }
    fun back() {
        when {
            editing != null -> editing = null
            deleting != null -> deleting = null
            else -> onDismiss()
        }
    }
    StableModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.82f).dp)
                .navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val oldName = editing
            val tagToRemove = deleting
            when {
                oldName != null -> {
                    Text("修改标签名称", style = MaterialTheme.typography.headlineSmall)
                    OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(),
                        label = { Text("标签名称") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = ::back) { Text("取消") }
                        Button(
                            enabled = !busy && name.trim().isNotBlank() && gameTagNames(name).size == 1,
                            onClick = {
                                onChange(oldName, name.trim())
                                editing = null
                            },
                        ) { Text("保存") }
                    }
                }
                tagToRemove != null -> {
                    Text("移除标签“$tagToRemove”？", style = MaterialTheme.typography.headlineSmall)
                    Text("将从所有游戏中移除此标签，游戏和个人记录保留。")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = ::back) { Text("取消") }
                        Button(enabled = !busy, onClick = {
                            onChange(tagToRemove, null)
                            deleting = null
                        }) { Text("移除标签") }
                    }
                }
                else -> {
                    Text("管理游戏标签", style = MaterialTheme.typography.headlineSmall)
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                        label = { Text("搜索标签") }, singleLine = true)
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        if (shownTags.isEmpty()) item { Text(if (available.isEmpty()) "还没有游戏标签" else "没有匹配的标签") }
                        items(shownTags, key = { it }) { tag ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(enabled = !busy, onClick = { editing = tag; name = tag }, modifier = Modifier.weight(1f)) { Text(tag) }
                                TextButton(enabled = !busy, onClick = { deleting = tag }) { Text("移除") }
                            }
                        }
                    }
                    TextButton(enabled = !busy, onClick = onDismiss) { Text("完成") }
                }
            }
        }
    }
}
