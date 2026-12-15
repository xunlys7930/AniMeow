package com.animeow.app.ui.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.agent.db.AgentSkillEntity
import com.animeow.app.data.agent.runtime.AgentSkillCatalog
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentMemorySkillSheet(
    memories: List<AgentMemoryEntity>,
    customSkills: List<AgentSkillEntity>,
    onGenerateTasteDraft: () -> Unit,
    onSaveMemory: (existingId: String?, tier: String, category: String, content: String) -> Unit,
    onToggleMemoryTier: (AgentMemoryEntity) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onInsertSlashCommand: (String) -> Unit,
    onSaveCustomSkill: (existingId: String?, slug: String, name: String, description: String, promptBody: String) -> Unit,
    onToggleSkillEnabled: (AgentSkillEntity) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onDismiss: () -> Unit,
    showSkills: Boolean = true,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingMemory by remember { mutableStateOf<AgentMemoryEntity?>(null) }
    var showMemoryEditor by remember { mutableStateOf(false) }
    var showSkillEditor by remember { mutableStateOf(false) }
    var editingSkill by remember { mutableStateOf<AgentSkillEntity?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(showMemoryEditor, editingMemory?.id, showSkillEditor, editingSkill?.id, selectedTab, showSkills) {
        val editorVisible = if (selectedTab == 0 || !showSkills) showMemoryEditor else showSkillEditor
        if (editorVisible) listState.scrollToItem(if (showSkills) 3 else 2)
    }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().heightIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column {
                    Text(if (showSkills) "记忆与追番技能" else "角色记忆", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (showSkills) "助手会话共用。常驻记忆会随对话提供给模型，归档后不再自动附加。"
                        else "仅此角色使用。常驻记忆会随角色对话提供给模型。", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (showSkills) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("长期记忆 ${memories.size}", "追番技能 ${AgentSkillCatalog.builtins.size + customSkills.size}").forEachIndexed { index, label ->
                            Surface(
                                onClick = { selectedTab = index },
                                modifier = Modifier.weight(1f),
                                shape = CircleShape,
                                color = if (selectedTab == index) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Text(label, Modifier.padding(horizontal = 9.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }

            if (selectedTab == 0 || !showSkills) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onGenerateTasteDraft,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("提炼本地口味初稿", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = {
                                editingMemory = null
                                showMemoryEditor = true
                            },
                        ) {
                            Text("新增记忆")
                        }
                    }
                }

                if (showMemoryEditor) item {
                    var memContent by rememberSaveable(editingMemory?.id) { mutableStateOf(editingMemory?.content.orEmpty()) }
                    var memTier by rememberSaveable(editingMemory?.id) { mutableStateOf(editingMemory?.tier ?: "pinned") }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = memContent,
                                onValueChange = { memContent = it.take(400) },
                                supportingText = { Text("${memContent.length}/400") },
                                label = { Text("记忆内容（例如：偏好原创悬疑、不看重度虐心结局）") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2,
                                maxLines = 4,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = { memTier = if (memTier == "pinned") "archived" else "pinned" }) {
                                    Text(if (memTier == "pinned") "当前：常驻记忆" else "当前：归档记忆")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(onClick = { showMemoryEditor = false }) { Text("取消") }
                                    Button(
                                        enabled = memContent.isNotBlank(),
                                        onClick = {
                                            onSaveMemory(editingMemory?.id, memTier, editingMemory?.category ?: "preference", memContent)
                                            showMemoryEditor = false
                                        },
                                    ) { Text("保存") }
                                }
                            }
                        }
                    }
                }

                if (memories.isEmpty()) {
                    item {
                        Text(
                            "暂无保存的记忆。你可以点击「提炼本地口味初稿」（不消耗模型额度），或让 AI 在对话中记住你的长期偏好。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
                items(memories, key = { it.id }) { mem ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                editingMemory = mem
                                showMemoryEditor = true
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${if (mem.tier == "pinned") "常驻" else "归档"} · ${memoryCategoryLabel(mem.category)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (mem.tier == "pinned") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = mem.content,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onToggleMemoryTier(mem) }) {
                                Icon(
                                    if (mem.tier == "pinned") AppIcons.Archive else AppIcons.Pin,
                                    if (mem.tier == "pinned") "归档记忆" else "设为常驻",
                                )
                            }
                            IconButton(onClick = { onDeleteMemory(mem.id) }) {
                                Icon(AppIcons.Delete, contentDescription = "删除记忆")
                            }
                        }
                    }
                }
            } else {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("点选技能只填入指令，发送后本轮使用，不会保存为长期记忆", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(
                                onClick = {
                                    editingSkill = null
                                    showSkillEditor = true
                                },
                            ) { Text("新建技能") }
                        }

                        val columns = if (LocalDensity.current.fontScale >= 1.3f) 1 else 2
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            maxItemsInEachRow = columns,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AgentSkillCatalog.builtins.forEach { builtin ->
                                Surface(
                                    onClick = {
                                        onInsertSlashCommand("${builtin.slashTrigger} ")
                                        onDismiss()
                                    },
                                    modifier = Modifier.fillMaxWidth(if (columns == 1) 1f else 0.47f),
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(builtin.slashTrigger, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                        Text(builtin.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(builtin.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                if (showSkillEditor) item {
                    var slug by rememberSaveable(editingSkill?.id) { mutableStateOf(editingSkill?.slug.orEmpty()) }
                    var name by rememberSaveable(editingSkill?.id) { mutableStateOf(editingSkill?.name.orEmpty()) }
                    var desc by rememberSaveable(editingSkill?.id) { mutableStateOf(editingSkill?.description.orEmpty()) }
                    var body by rememberSaveable(editingSkill?.id) { mutableStateOf(editingSkill?.promptBody.orEmpty()) }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = slug,
                                onValueChange = { slug = it },
                                label = { Text("斜杠指令（如 周报）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                label = { Text("技能名称") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = desc,
                                onValueChange = { desc = it },
                                label = { Text("简短说明") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = body,
                                onValueChange = { body = it },
                                label = { Text("执行步骤与要求") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = { showSkillEditor = false }) { Text("取消") }
                                Button(
                                    enabled = slug.isNotBlank() && name.isNotBlank() && body.isNotBlank(),
                                    onClick = {
                                        onSaveCustomSkill(editingSkill?.id, slug, name, desc, body)
                                        showSkillEditor = false
                                    },
                                ) { Text("保存") }
                            }
                        }
                    }
                }

                if (customSkills.isNotEmpty()) item { HorizontalDivider() }
                items(customSkills, key = { it.id }) { skill ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onInsertSlashCommand("/${skill.slug} ")
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("/${skill.slug} · ${skill.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(skill.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = skill.enabled, onCheckedChange = { onToggleSkillEnabled(skill) })
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(AppIcons.MoreVertical, "技能操作") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("编辑") }, onClick = {
                                        menu = false
                                        editingSkill = skill
                                        showSkillEditor = true
                                    })
                                    DropdownMenuItem(text = { Text("删除") }, onClick = {
                                        menu = false
                                        onDeleteSkill(skill.id)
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

private fun memoryCategoryLabel(category: String): String = when (category.lowercase()) {
    "preference" -> "偏好"
    "taste" -> "口味"
    "rule" -> "规则"
    "fact" -> "资料"
    "note" -> "备注"
    else -> "记忆"
}
