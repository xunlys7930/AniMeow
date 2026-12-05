package com.animeow.app.ui.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSessionSheet(
    sessions: List<AgentSessionEntity>,
    activeSessionId: Long?,
    activeRevertibleCount: Int,
    onCountRevertible: suspend (Long) -> Int,
    onSelect: (AgentSessionEntity) -> Unit,
    onCreateNew: () -> Unit,
    onTogglePin: (AgentSessionEntity) -> Unit,
    onRename: (AgentSessionEntity, String) -> Unit = { _, _ -> },
    onDelete: (AgentSessionEntity) -> Unit,
    onClearCurrent: () -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var pendingDeleteSession by remember { mutableStateOf<AgentSessionEntity?>(null) }
    var pendingDeleteRevertibleCount by remember { mutableIntStateOf(0) }
    var renamingSession by remember { mutableStateOf<AgentSessionEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val filtered = remember(sessions, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) sessions else sessions.filter { it.title.lowercase().contains(q) }
    }

    if (confirmClear) {
        val warning = if (activeRevertibleCount > 0) {
            "清空后，当前对话中最近 $activeRevertibleCount 次藏品修改将无法再从这里一键撤销。已写入藏品库的数据不会被删除。"
        } else {
            "将删除当前对话中的所有消息与运行记录，你的藏品库不会受到影响。"
        }
        AgentDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空当前对话？") },
            text = { Text(warning) },
            actions = {
                Button(modifier = Modifier.fillMaxWidth(), onClick = {
                    confirmClear = false
                    onClearCurrent()
                    onDismiss()
                }) { Text("清空") }

                TextButton(modifier = Modifier.fillMaxWidth(), onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }

    pendingDeleteSession?.let { target ->
        val warning = if (pendingDeleteRevertibleCount > 0) {
            "删除该对话后，其中最近 $pendingDeleteRevertibleCount 次藏品修改将无法再从这里一键撤销。已写入藏品库的数据不会被删除。"
        } else {
            "确定删除「${target.title}」的对话记录吗？"
        }
        AgentDialog(
            onDismissRequest = { pendingDeleteSession = null },
            title = { Text("删除对话？") },
            text = { Text(warning) },
            actions = {
                Button(modifier = Modifier.fillMaxWidth(), onClick = {
                    pendingDeleteSession = null
                    onDelete(target)
                }) { Text("删除") }

                TextButton(modifier = Modifier.fillMaxWidth(), onClick = { pendingDeleteSession = null }) { Text("取消") }
            },
        )
    }

    renamingSession?.let { target ->
        AgentDialog(
            onDismissRequest = { renamingSession = null },
            title = { Text("重命名对话") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("对话标题") },
                )
            },
            actions = {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        onRename(target, renameText)
                        renamingSession = null
                    },
                ) { Text("保存") }

                TextButton(modifier = Modifier.fillMaxWidth(), onClick = { renamingSession = null }) { Text("取消") }
            },
        )
    }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("全部对话", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Button(onClick = {
                        onCreateNew()
                        onDismiss()
                    }) {
                        Text("新对话")
                    }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索对话标题") },
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                shape = CircleShape,
                trailingIcon = if (search.isNotEmpty()) {
                    { IconButton(onClick = { search = "" }) { Icon(AppIcons.Close, "清除搜索") } }
                } else null,
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (filtered.isEmpty()) item { Text("没有符合条件的对话", style = MaterialTheme.typography.bodySmall) }
                val groups = filtered.partition { it.pinned }
                for ((heading, group) in listOf("已置顶" to groups.first, "最近对话" to groups.second)) {
                    if (group.isEmpty()) continue
                    item(key = heading) {
                        Text(heading, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                    }
                    items(group, key = { it.id }) { session ->
                        val selected = session.id == activeSessionId
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(session)
                                    onDismiss()
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        if (session.pinned) Icon(AppIcons.Pin, "已置顶", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text(
                                            text = session.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val subtitle = listOfNotNull(
                                        session.attachedWorkTitle?.takeIf(String::isNotBlank),
                                        if (!session.spoilerShieldEnabled) "未防剧透" else session.lastModel?.takeIf(String::isNotBlank),
                                    ).joinToString(" · ")
                                    if (subtitle.isNotBlank()) Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                var menu by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { menu = true }) { Icon(AppIcons.MoreVertical, "对话操作") }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("重命名") }, onClick = {
                                            menu = false
                                            renameText = session.title
                                            renamingSession = session
                                        })
                                        DropdownMenuItem(text = { Text(if (session.pinned) "取消置顶" else "置顶") }, onClick = {
                                            menu = false
                                            onTogglePin(session)
                                        })
                                        if (selected) DropdownMenuItem(text = { Text("清空消息") }, onClick = {
                                            menu = false
                                            confirmClear = true
                                        })
                                        DropdownMenuItem(text = { Text("删除对话") }, onClick = {
                                            menu = false
                                            scope.launch {
                                                pendingDeleteRevertibleCount = onCountRevertible(session.id)
                                                pendingDeleteSession = session
                                            }
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
