package com.animeow.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.agent.db.AgentModelProfileEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentConfigScreen(
    onBack: () -> Unit,
    viewModel: AgentConfigViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val appColors = MaterialTheme.colorScheme
    AgentVisualTheme(settings.appearance.visualStyle) {
        AgentConfigContent(onBack, viewModel, settings, appColors)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AgentConfigContent(
    onBack: () -> Unit,
    viewModel: AgentConfigViewModel,
    settings: AgentSettings,
    appColors: ColorScheme,
) {
    val modelProfiles by viewModel.modelProfiles.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val saved = settings

    val profiles = modelProfiles.orEmpty()
    val legacyDefault = remember(saved.activeModelProfileId, saved.activeProfile, notice) {
        viewModel.hasLegacyModel(saved)
    }
    var editor by rememberSaveable(stateSaver = ModelEditorRequest.saver) { mutableStateOf<ModelEditorRequest?>(null) }
    var pendingDelete by remember { mutableStateOf<AgentModelProfileEntity?>(null) }
    val snackbarHost = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val modelSaved by viewModel.modelSaved.collectAsStateWithLifecycle()
    LaunchedEffect(modelSaved) {
        if (modelSaved) {
            editor = null
            viewModel.acknowledgeModelSaved()
        }
    }

    val scope = rememberCoroutineScope()
    LaunchedEffect(notice) {
        notice?.let {
            snackbarHost.currentSnackbarData?.dismiss()
            scope.launch { snackbarHost.showSnackbar(it) }
            viewModel.clearNotice()
        }
    }
    var defaultSpoiler by rememberSaveable(saved.defaultSpoilerShield) { mutableStateOf(saved.defaultSpoilerShield) }
    var quickProgressDirect by rememberSaveable(saved.quickProgressDirectWrite) { mutableStateOf(saved.quickProgressDirectWrite) }
    var persona by rememberSaveable(saved.persona.storageKey) { mutableStateOf(saved.persona) }
    var customPersona by rememberSaveable(saved.customPersonaPrompt) { mutableStateOf(saved.customPersonaPrompt) }

    var maxSteps by rememberSaveable(saved.maxSteps) { mutableStateOf(saved.maxSteps) }
    var maxTurnTokens by rememberSaveable(saved.maxTurnTokens) { mutableStateOf(saved.maxTurnTokens) }
    var autoCompactTokens by rememberSaveable(saved.autoCompactTokens) { mutableStateOf(saved.autoCompactTokens) }
    var maxTurnTokensText by remember(maxTurnTokens) { mutableStateOf(maxTurnTokens.toString()) }
    var autoCompactTokensText by remember(autoCompactTokens) { mutableStateOf(autoCompactTokens.toString()) }

    var showBudgets by rememberSaveable { mutableStateOf(false) }

    val request = editor
    if (request != null && modelProfiles != null && saved.initialized) {
        val source = profiles.find { it.id == request.sourceId }
        val initialProfile = source?.toModelProfile() ?: if (request.useLegacy || profiles.isEmpty() && !legacyDefault) {
            saved.activeProfile
        } else {
            AgentModelProfile()
        }
        AgentModelEditor(
            viewModel = viewModel,
            snackbarHost = snackbarHost,
            initialProfile = if (source != null && !request.editing) initialProfile.copy(model = "") else initialProfile,
            initialName = source?.name.orEmpty().takeIf { request.editing }.orEmpty(),
            initialWebSearch = source?.webSearchDefault ?: (request.useLegacy && saved.defaultWebSearch),
            initialDefault = request.useLegacy || profiles.isEmpty() && !legacyDefault,
            existingId = source?.id?.takeIf { request.editing },
            replacesLegacy = request.useLegacy,
            defaultIsFixed = request.useLegacy || profiles.isEmpty() && !legacyDefault ||
                source != null && request.editing && source.id == saved.activeModelProfileId,
            saving = saving,
            onBack = { editor = null },
        )
        return
    }

    pendingDelete?.let { item ->
        val isDefault = item.id == saved.activeModelProfileId
        val replacement = profiles.firstOrNull { it.id != item.id }.takeIf { isDefault }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除「${item.name}」？") },
            text = {
                Text(when {
                    replacement != null -> "「${replacement.name}」将成为默认模型。使用被删模型的对话也会改用它。"
                    isDefault -> "删除后需要添加模型，才能继续使用默认模型对话。"
                    else -> "使用这个模型的对话会改用默认模型。"
                })
            },
            confirmButton = {
                TextButton(enabled = !saving, onClick = {
                    pendingDelete = null
                    viewModel.deleteModelProfile(item.id, replacement?.id)
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } },
        )
    }

    Scaffold(
        containerColor = agentPageColors().background,
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = agentPageColors().topBar),
                title = { Text("模型与助手设置", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(AppIcons.Back, contentDescription = "返回") }
                },
                actions = {
                    TextButton(
                        enabled = saved.initialized && !saving && (defaultSpoiler != saved.defaultSpoilerShield ||
                            quickProgressDirect != saved.quickProgressDirectWrite || persona != saved.persona ||
                            customPersona != saved.customPersonaPrompt || maxSteps != saved.maxSteps ||
                            maxTurnTokens != saved.maxTurnTokens || autoCompactTokens != saved.autoCompactTokens),
                        onClick = {
                            viewModel.saveAssistantPreferences(
                                defaultSpoilerShield = defaultSpoiler,
                                persona = persona,
                                customPersonaPrompt = customPersona,
                                quickProgressDirectWrite = quickProgressDirect,
                                maxSteps = maxSteps,
                                maxTurnTokens = maxTurnTokens,
                                autoCompactTokens = autoCompactTokens,
                            )
                        },
                    ) {
                        Text("保存偏好")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("我的模型", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "新对话和跟随默认的对话会使用默认模型。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { editor = ModelEditorRequest() },
                    enabled = modelProfiles != null && saved.initialized && !saving,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                ) { Text("添加模型") }
            }
            if (modelProfiles == null || !saved.initialized) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            } else {
                if (legacyDefault) {
                    item {
                        AgentModelRow(
                            name = saved.activeProfile.model,
                            detail = saved.activeProfile.providerName,
                            isDefault = true,
                            enabled = !saving,
                            onEdit = { editor = ModelEditorRequest(useLegacy = true) },
                        )
                    }
                }
                if (!legacyDefault && profiles.isEmpty()) {
                    item {
                        Text(
                            "添加第一个模型后，就可以在对话中使用它。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (!legacyDefault && saved.activeModelProfileId == null) {
                    item {
                        Text(
                            "请选择一个默认模型。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(profiles.sortedByDescending { it.id == saved.activeModelProfileId }, key = { it.id }) { item ->
                    AgentModelRow(
                        name = item.name,
                        detail = "${item.providerName} · ${item.model}",
                        isDefault = item.id == saved.activeModelProfileId,
                        enabled = !saving,
                        onEdit = { editor = ModelEditorRequest(sourceId = item.id, editing = true) },
                        onSetDefault = { viewModel.activateModelProfile(item.id) },
                        onReuse = { editor = ModelEditorRequest(sourceId = item.id) },
                        onDelete = { pendingDelete = item },
                    )
                }
            }
            item {
                AgentAppearanceCard(saved.appearance, appColors, viewModel::updateAppearance)
            }
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("对话与伴看偏好", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("新对话默认开启防剧透", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "可在单个对话顶栏随时临时开关",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = defaultSpoiler, onCheckedChange = { defaultSpoiler = it })
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("单作快捷记进度（免确认卡）", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "默认关闭；开启后单部作品的集数/时长更新可直接生效，仍保留一键撤销卡片（重新生成回复时自动拦截）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = quickProgressDirect, onCheckedChange = { quickProgressDirect = it })
                        }

                        Text("回复风格（人设）", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgentPersona.entries.forEach { item ->
                                FilterChip(
                                    selected = persona == item,
                                    onClick = { persona = item },
                                    label = { Text(item.label) },
                                )
                            }
                        }
                        if (persona == AgentPersona.CUSTOM) {
                            OutlinedTextField(
                                value = customPersona,
                                onValueChange = { customPersona = it },
                                label = { Text("自定义人设说明") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2,
                                maxLines = 4,
                            )
                        }

                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            onClick = { showBudgets = !showBudgets },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("高级预算与上下文策略", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "单轮最多 $maxSteps 步 · 额度 ${maxTurnTokens / 1000}K · 满 ${autoCompactTokens / 1000}K 自动整理",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Icon(if (showBudgets) AppIcons.Collapse else AppIcons.Expand, if (showBudgets) "收起" else "展开")
                            }
                        }
                        if (showBudgets) {
                            Text(
                                "控制每轮回复的工具步数、用量与自动整理前文的时机。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            Text("单轮最大工具步数：${maxSteps} 步", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(4, 8, 12, 16).forEach { stepsOption ->
                                    FilterChip(
                                        selected = maxSteps == stepsOption,
                                        onClick = { maxSteps = stepsOption },
                                        label = { Text("${stepsOption} 步") },
                                    )
                                }
                            }

                            Text("单次回复额度上限（未缓存输入 + 输出 Token）", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(40_000, 80_000, 120_000, 240_000).forEach { budget ->
                                    FilterChip(
                                        selected = maxTurnTokens == budget,
                                        onClick = { maxTurnTokens = budget },
                                        label = { Text("${budget / 1000}K") },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = maxTurnTokensText,
                                onValueChange = { raw ->
                                    maxTurnTokensText = raw.filter(Char::isDigit).take(7)
                                    maxTurnTokensText.toIntOrNull()?.let { parsed ->
                                        maxTurnTokens = parsed.coerceIn(20_000, 400_000)
                                    }
                                },
                                label = { Text("自定义单轮 Token 上限（20000 - 400000）") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )

                            Text("自动整理前文阈值（Token）", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(32_000, 64_000, 80_000, 128_000).forEach { threshold ->
                                    FilterChip(
                                        selected = autoCompactTokens == threshold,
                                        onClick = { autoCompactTokens = threshold },
                                        label = { Text("${threshold / 1000}K") },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = autoCompactTokensText,
                                onValueChange = { raw ->
                                    autoCompactTokensText = raw.filter(Char::isDigit).take(7)
                                    autoCompactTokensText.toIntOrNull()?.let { parsed ->
                                        autoCompactTokens = parsed.coerceIn(16_000, 256_000)
                                    }
                                },
                                label = { Text("自定义自动整理阈值（16000 - 256000）") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                        }
                    }
                }
            }

        }
    }
}

private data class ModelEditorRequest(
    val sourceId: String? = null,
    val editing: Boolean = false,
    val useLegacy: Boolean = false,
) {
    companion object {
        val saver = listSaver<ModelEditorRequest?, Any>(
            save = { request -> request?.let { listOf(it.sourceId.orEmpty(), it.editing, it.useLegacy) }.orEmpty() },
            restore = { ModelEditorRequest((it[0] as String).ifEmpty { null }, it[1] as Boolean, it[2] as Boolean) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentModelRow(
    name: String,
    detail: String,
    isDefault: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
    onSetDefault: (() -> Unit)? = null,
    onReuse: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (isDefault) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = if (isDefault) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 8.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (isDefault) Text("当前默认", style = MaterialTheme.typography.labelMedium)
                    Text(
                        name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (onReuse != null && onDelete != null) {
                    Box {
                        IconButton(onClick = { menu = true }, enabled = enabled) {
                            Icon(AppIcons.MoreVertical, contentDescription = "${name}的更多操作")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("复用连接添加") }, onClick = {
                                menu = false
                                onReuse()
                            })
                            DropdownMenuItem(text = { Text("删除模型") }, onClick = {
                                menu = false
                                onDelete()
                            })
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isDefault && onSetDefault != null) {
                    TextButton(onClick = onSetDefault, enabled = enabled) { Text("设为默认") }
                }
                TextButton(onClick = onEdit, enabled = enabled) { Text("编辑模型") }
            }
        }
    }
}
