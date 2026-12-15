package com.animeow.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.animeow.app.data.preferences.SettingsShortcut
import com.animeow.app.data.preferences.SettingsShortcuts
import com.animeow.app.data.preferences.settingsShortcuts

@Composable
internal fun SettingsShortcutBar(open: (SettingsShortcut) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { SettingsShortcuts(context) }
    var pinned by remember(store) { mutableStateOf(store.pinned()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        pinned.forEach { item ->
            AssistChip(onClick = { open(item) }, label = { Text(item.title) })
        }
        TextButton(onClick = { editing = true }) { Text("管理常用") }
    }
    if (!editing) return
    var draft by rememberSaveable { mutableStateOf(pinned.map { it.id }) }
    var recent by remember(store) { mutableStateOf(store.recent()) }
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("常用设置 ${draft.size}/4") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                if (recent.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("最近调整", modifier = Modifier.weight(1f))
                            TextButton(onClick = { store.clearRecent(); recent = emptyList() }) { Text("清空记录") }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            recent.forEach { target ->
                                AssistChip(onClick = { editing = false; open(target) }, label = { Text(target.title) })
                            }
                        }
                        HorizontalDivider()
                    }
                }
                item { Text("按勾选顺序显示。选满后先取消一项。", style = MaterialTheme.typography.bodySmall) }
                items(settingsShortcuts.values.toList(), key = { it.id }) { item ->
                    val checked = item.id in draft
                    val enabled = checked || draft.size < 4
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { selected ->
                                draft = if (selected) draft + item.id else draft - item.id
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, onCheckedChange = null, enabled = enabled)
                        Spacer(Modifier.width(12.dp))
                        Text(item.title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { store.pin(draft); pinned = store.pinned(); editing = false }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
    )
}
