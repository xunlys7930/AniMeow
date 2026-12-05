package com.animeow.app.ui.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon as VectorIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentModelProfileEntity
import com.animeow.app.data.agent.llm.NativeWebSearchMode
import com.animeow.app.ui.icons.AgentIcons
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentChatTopBar(
    state: AgentChatUiState,
    showBack: Boolean,
    onBack: () -> Unit,
    onSessions: () -> Unit,
    onNew: () -> Unit,
    onOpenConfig: () -> Unit,
    onCompact: () -> Unit,
    onReport: () -> Unit,
    onNotice: () -> Unit,
) {
    var showMoreMenu by remember { mutableStateOf(false) }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        title = {
            Surface(
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                onClick = onSessions,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    AssistantAvatarBadge(
                        name = state.activeCustomPersona?.name ?: "追番喵助手",
                        avatarUri = state.activeCustomPersona?.avatarUri,
                    )
                    Column(modifier = Modifier.weight(1f, fill = false).widthIn(max = 194.dp)) {
                        Text(
                            state.activeSession?.title ?: "新对话",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "${state.activeCustomPersona?.name ?: state.settings.persona.label} · ${state.activeSessionModelProfile?.name ?: state.settings.activeProfile.model}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(AppIcons.Expand, contentDescription = "切换对话", modifier = Modifier.size(16.dp))
                }
            }
        },
        navigationIcon = {
            if (showBack) {
                IconButton(onClick = onBack) {
                    Icon(AppIcons.Back, contentDescription = "返回")
                }
            }
        },
        actions = {
            IconButton(onClick = onNew) {
                Icon(AppIcons.Add, contentDescription = "新开对话")
            }
            Box {
                IconButton(onClick = { showMoreMenu = true }) {
                    Icon(AppIcons.MoreVertical, contentDescription = "更多选项")
                }
                DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(AppIcons.Tune, contentDescription = null) },
                        text = { Text("模型与助手设置") },
                        onClick = {
                            showMoreMenu = false
                            onOpenConfig()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(AppIcons.Archive, contentDescription = null) },
                        text = { Text("压缩长对话") },
                        onClick = {
                            showMoreMenu = false
                            onCompact()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(AppIcons.History, contentDescription = null) },
                        text = { Text("运行记录与导出报告") },
                        onClick = {
                            showMoreMenu = false
                            onReport()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(AppIcons.Info, contentDescription = null) },
                        text = { Text("初期版本与反馈说明") },
                        onClick = {
                            showMoreMenu = false
                            onNotice()
                        },
                    )
                }
            }
        },
    )
}

@Composable
internal fun AgentChatContextBar(
    state: AgentChatUiState,
    isPureRoleplay: Boolean,
    onPersona: () -> Unit,
    onModel: (AgentModelProfileEntity?) -> Unit,
    onOpenConfig: () -> Unit,
    onShield: () -> Unit,
    onWeb: () -> Unit,
    onMemory: () -> Unit,
    onCompact: () -> Unit,
) {
    var showModelMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val personaLabel = state.activeCustomPersona?.name ?: state.settings.persona.label
        AgentContextPill(personaLabel, AgentIcons.Persona, onClick = onPersona)

        Box {
            val modelLabel = state.activeSessionModelProfile?.name
                ?: state.settings.activeProfile.model.ifBlank { "未选模型" }
            AgentContextPill(modelLabel, AgentIcons.ContextGauge, onClick = { showModelMenu = true })
            DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                DropdownMenuItem(
                    text = { Text("跟随默认模型（${state.settings.activeProfile.model}）") },
                    onClick = {
                        showModelMenu = false
                        onModel(null)
                    },
                )
                state.modelProfiles.forEach { prof ->
                    DropdownMenuItem(
                        text = { Text("${prof.name}（${prof.model}）") },
                        onClick = {
                            showModelMenu = false
                            onModel(prof)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("管理模型与额度设置…") },
                    onClick = {
                        showModelMenu = false
                        onOpenConfig()
                    },
                )
            }
        }

        val shieldOn = state.activeSession?.spoilerShieldEnabled ?: true
        AgentContextPill(
            if (shieldOn) "防剧透" else "不防剧透",
            if (shieldOn) AgentIcons.ShieldOn else AgentIcons.ShieldOff,
            shieldOn,
            onShield,
        )
        if (!isPureRoleplay && state.webSearchMode != NativeWebSearchMode.NONE) {
            val webOn = state.activeSession?.webSearchEnabled == true
            AgentContextPill(if (webOn) "联网已开" else "联网已关", AgentIcons.WebSearch, webOn, onWeb)
        }
        AgentContextPill(
            if (isPureRoleplay) "角色记忆" else "记忆与技能",
            AgentIcons.Memory,
            onClick = onMemory,
        )
    }
    val threshold = state.settings.autoCompactTokens
    if (state.sessionEstimatedContextTokens >= threshold * 0.75f) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VectorIcon(painterResource(AgentIcons.ContextGauge), null, Modifier.size(16.dp))
            val ratio = (state.sessionEstimatedContextTokens * 100L / threshold).coerceAtMost(100L)
            Text("对话较长（$ratio%），可以整理前文", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onCompact) { Text("整理") }
        }
    }
}

@Composable
private fun AgentContextPill(
    title: String,
    icon: Int,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.defaultMinSize(minHeight = 44.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = if (selected) colors.primaryContainer else colors.surfaceContainer,
            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp).widthIn(max = 180.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                VectorIcon(painterResource(icon), null, Modifier.size(14.dp))
                Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
