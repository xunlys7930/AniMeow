package com.animeow.app.ui.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentProviderCatalog
import com.animeow.app.data.agent.llm.CheckStageResult
import com.animeow.app.data.analysis.customModelBaseUrl
import com.animeow.app.data.analysis.isValidCustomModelApiKeyInput
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentModelEditor(
    viewModel: AgentConfigViewModel,
    snackbarHost: SnackbarHostState,
    initialProfile: AgentModelProfile,
    initialName: String,
    initialWebSearch: Boolean,
    initialDefault: Boolean,
    existingId: String?,
    replacesLegacy: Boolean,
    defaultIsFixed: Boolean,
    saving: Boolean,
    onBack: () -> Unit,
) {
    var providerId by rememberSaveable { mutableStateOf(initialProfile.providerId) }
    var choosingProvider by rememberSaveable { mutableStateOf(false) }
    var regionTab by rememberSaveable { mutableStateOf(AgentProviderCatalog.presetById(providerId).region) }
    var endpoint by rememberSaveable { mutableStateOf(initialProfile.endpoint) }
    var model by rememberSaveable { mutableStateOf(initialProfile.model) }
    var temperature by rememberSaveable { mutableFloatStateOf(initialProfile.temperature) }
    var name by rememberSaveable { mutableStateOf(initialName) }
    var webSearch by rememberSaveable { mutableStateOf(initialWebSearch) }
    var setDefault by rememberSaveable { mutableStateOf(initialDefault) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val base = runCatching { customModelBaseUrl(endpoint) }.getOrNull()
    var apiKey by remember(base) { mutableStateOf("") }
    var showKey by remember(base) { mutableStateOf(false) }
    var confirmForgetKey by remember(base) { mutableStateOf(false) }
    val savedKey = remember(base, saving) { base?.let(viewModel::loadApiKey).orEmpty() }
    val effectiveKey = apiKey.ifBlank { savedKey }
    val apiKeyInvalid = !isValidCustomModelApiKeyInput(apiKey)

    var showModelsSheet by remember(base, apiKey) { mutableStateOf(false) }
    var fetchedModels by remember(base, apiKey) { mutableStateOf<List<String>>(emptyList()) }
    var fetchingModels by remember(base, apiKey) { mutableStateOf(false) }
    val preset = AgentProviderCatalog.presetById(providerId)
    val currentProfile = AgentModelProfile(preset.id, preset.name, endpoint.trim(), model.trim(), temperature)
    var checkedProfile by remember(currentProfile, apiKey) { mutableStateOf<List<CheckStageResult>>(emptyList()) }
    var busy by remember(currentProfile, apiKey) { mutableStateOf(false) }
    var showTechDetails by remember(currentProfile, apiKey) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val changed = name != initialName || providerId != initialProfile.providerId || endpoint != initialProfile.endpoint ||
        model != initialProfile.model || temperature != initialProfile.temperature || apiKey.isNotBlank() ||
        webSearch != initialWebSearch || setDefault != initialDefault

    val back: () -> Unit = {
        if (!saving) {
            if (changed) confirmDiscard = true else onBack()
        }
    }
    BackHandler(onBack = back)
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("放弃本次修改？") },
            text = { Text("你填写的模型配置还没有保存。") },
            confirmButton = { TextButton(onClick = onBack) { Text("放弃修改") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } },
        )
    }
    if (confirmForgetKey && base != null) {
        AlertDialog(
            onDismissRequest = { confirmForgetKey = false },
            title = { Text("清除已保存的密钥？") },
            text = { Text("清除后，使用这个接口地址的模型都需要重新填写密钥。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmForgetKey = false
                    viewModel.forgetApiKey(base)
                }) { Text("清除密钥") }
            },
            dismissButton = { TextButton(onClick = { confirmForgetKey = false }) { Text("取消") } },
        )
    }

    if (showModelsSheet) {
        var filter by remember { mutableStateOf("") }
        StableModalBottomSheet(onDismissRequest = { showModelsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "选择模型（共 ${fetchedModels.size} 个）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (preset.suggestedModels.isNotEmpty()) {
                    Text(
                        "当前推荐：${preset.suggestedModels.joinToString(" / ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("筛选模型名称") },
                )
                val itemsList = remember(fetchedModels, filter) {
                    val q = filter.trim().lowercase()
                    if (q.isEmpty()) fetchedModels else fetchedModels.filter { it.lowercase().contains(q) }
                }
                if (itemsList.isEmpty()) {
                    Text(if (fetchedModels.isEmpty()) "没有获取到可选模型，可返回手动填写模型名。" else "没有找到匹配的模型。")
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val recommendedSet = preset.suggestedModels.map { it.lowercase() }.toSet()
                    items(itemsList) { item ->
                        val isRecommended = item.lowercase() in recommendedSet
                        val roleLabel = AgentProviderCatalog.modelRoleLabels[item]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    model = item
                                    showModelsSheet = false
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = item,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isRecommended) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isRecommended) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (isRecommended || roleLabel != null) {
                                Text(
                                    text = roleLabel ?: "推荐",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                title = { Text(if (existingId != null || replacesLegacy) "编辑模型" else "添加模型") },
                navigationIcon = {
                    IconButton(onClick = back, enabled = !saving) { Icon(AppIcons.Back, contentDescription = "返回") }
                },
                actions = {
                    TextButton(
                        enabled = !saving && (existingId == null || changed),
                        onClick = {
                            val problem = when {
                                base == null -> "请填写有效的模型接口地址"
                                model.isBlank() -> "请填写或选择模型名称"
                                apiKeyInvalid -> "请检查 API Key 的格式"
                                else -> null
                            }
                            if (problem != null) {
                                scope.launch { snackbarHost.showSnackbar(problem) }
                            } else {
                                viewModel.saveNamedModelProfile(
                                    name, currentProfile, apiKey, webSearch, setDefault, existingId, replacesLegacy,
                                )
                            }
                        },
                    ) { Text(if (saving) "正在保存" else "保存模型") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("显示名称（选填）") },
                        supportingText = { Text("留空时使用模型名") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(
                        modifier = if (defaultIsFixed) Modifier else Modifier.toggleable(
                            value = setDefault,
                            enabled = !saving,
                            role = Role.Switch,
                            onValueChange = { setDefault = it },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            val label = when {
                                !defaultIsFixed -> "设为默认模型"
                                existingId != null || replacesLegacy -> "当前默认"
                                else -> "保存后成为默认模型"
                            }
                            Text(label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "新对话和跟随默认的对话会使用这个模型。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!defaultIsFixed) Switch(checked = setDefault, onCheckedChange = null, enabled = !saving)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { choosingProvider = !choosingProvider },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("服务商：${preset.name}") }
                    if (choosingProvider) {
                        Text("服务商分组", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("cn" to "国内直连", "global" to "国际与聚合", "custom" to "自定义中转").forEach { (reg, label) ->
                                Surface(
                                    onClick = { regionTab = reg },
                                    shape = CircleShape,
                                    color = if (regionTab == reg) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Text(label, Modifier.padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AgentProviderCatalog.presets
                                .filter { it.region == regionTab }
                                .forEach { item ->
                                    val badgeText = item.badge?.let { " · $it" }.orEmpty()
                                    FilterChip(
                                        selected = providerId == item.id || (providerId == "ark" && item.id == "volcengine"),
                                        onClick = {
                                            if (preset.id != item.id) {
                                                providerId = item.id
                                                endpoint = item.endpoint
                                                model = item.defaultModel.ifEmpty { item.suggestedModels.firstOrNull().orEmpty() }
                                            }
                                            choosingProvider = false
                                        },
                                        label = { Text("${item.name}$badgeText") },
                                    )
                                }
                        }

                        if (preset.helpNote.isNotBlank()) {
                            androidx.compose.material3.Surface(
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = preset.helpNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("接口地址") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key") },
                        placeholder = if (savedKey.isNotBlank()) ({ Text("已保存，可直接复用") }) else null,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        isError = apiKeyInvalid,
                        supportingText = {
                            Text(when {
                                apiKeyInvalid -> "请粘贴密钥本身，去掉空格、换行和 Bearer 前缀"
                                savedKey.isNotBlank() -> "留空会沿用已保存的密钥。填写新密钥会更新此地址下所有模型使用的密钥。"
                                apiKey.isBlank() && preset.requiresKey -> "需要密钥才能对话。同一接口地址下的模型可以共用。"
                                else -> "密钥会加密保存在本机，同一接口地址下的模型可以共用。"
                            })
                        },
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            if (apiKey.isNotEmpty()) {
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(
                                        if (showKey) AppIcons.VisibilityOff else AppIcons.Visibility,
                                        contentDescription = if (showKey) "隐藏密钥" else "显示密钥",
                                    )
                                }
                            }
                        },
                    )

                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("模型名") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    if (preset.suggestedModels.isNotEmpty()) {
                        Text("推荐模型", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            preset.suggestedModels.forEach { candidate ->
                                val role = AgentProviderCatalog.modelRoleLabels[candidate]
                                val labelText = if (role != null) "$candidate · $role" else candidate
                                FilterChip(
                                    selected = model == candidate,
                                    onClick = { model = candidate },
                                    label = { Text(labelText) },
                                )
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !fetchingModels && base != null && !apiKeyInvalid,
                            onClick = {
                                scope.launch {
                                    fetchingModels = true
                                    try {
                                        fetchedModels = viewModel.fetchModels(endpoint, effectiveKey)
                                        showModelsSheet = true
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        snackbarHost.showSnackbar("获取模型列表失败，请检查接口地址和密钥，也可以手动填写模型名")
                                    } finally {
                                        fetchingModels = false
                                    }
                                }
                            },
                        ) { Text(if (fetchingModels) "正在获取…" else "获取模型列表") }
                        OutlinedButton(
                            enabled = !busy && base != null && model.isNotBlank() && !apiKeyInvalid,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    checkedProfile = emptyList()
                                    try {
                                        checkedProfile = viewModel.runCheck(currentProfile, effectiveKey) { checkedProfile = it }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        snackbarHost.showSnackbar("连接检测失败，请稍后重试")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        ) { Text(if (busy) "正在检测…" else "检测连接") }
                    }

                    if (busy || checkedProfile.isNotEmpty()) {
                        AgentConnectionProgress(checkedProfile, busy)
                        val details = checkedProfile.mapNotNull { it.technicalDetail?.takeIf(String::isNotBlank) }
                        if (details.isNotEmpty()) {
                            TextButton(onClick = { showTechDetails = !showTechDetails }) {
                                Text(if (showTechDetails) "收起技术详情" else "查看技术详情")
                            }
                            if (showTechDetails) {
                                details.forEach { detail ->
                                    Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            item {
                TextButton(onClick = { showAdvanced = !showAdvanced }) {
                    Text(if (showAdvanced) "收起模型选项" else "更多模型选项")
                }
                if (showAdvanced) {
                    if (savedKey.isNotBlank()) {
                        TextButton(enabled = !saving, onClick = { confirmForgetKey = true }) {
                            Text("清除已保存的密钥")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("默认开启联网")
                            Text("适用于支持联网的模型，可在对话中切换。", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = webSearch, onCheckedChange = { webSearch = it })
                    }
                    Text(
                        "回答随机度（温度）：${String.format("%.2f", temperature)}",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0.2f to "严谨 0.2", 0.5f to "均衡 0.5", 0.9f to "创意 0.9").forEach { (tempVal, label) ->
                            FilterChip(
                                selected = kotlin.math.abs(temperature - tempVal) < 0.05f,
                                onClick = { temperature = tempVal },
                                label = { Text(label) },
                            )
                        }
                    }
                    Slider(
                        value = temperature,
                        onValueChange = { temperature = it },
                        valueRange = 0f..2f,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentConnectionProgress(results: List<CheckStageResult>, busy: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.small, color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) LinearProgressIndicator(progress = { results.size / 3f }, modifier = Modifier.fillMaxWidth())
            listOf("连接与密钥", "逐步输出回复", "使用助手工具").forEachIndexed { index, title ->
                val result = results.getOrNull(index)
                val running = result == null && busy && index == results.size
                val color = when {
                    result?.passed == true -> colors.primary
                    result != null -> colors.error
                    else -> colors.onSurfaceVariant
                }
                val status = when {
                    result?.passed == true -> "通过"
                    result != null -> "失败"
                    running -> "检测中"
                    busy -> "待检测"
                    else -> "未检测"
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).background(color, CircleShape))
                    Column(Modifier.weight(1f)) {
                        Text("${index + 1}. $title", style = MaterialTheme.typography.labelLarge)
                        if (result != null && !result.passed) {
                            Text(result.summary, style = MaterialTheme.typography.bodySmall, color = color)
                        }
                    }
                    Text(
                        listOfNotNull(status, result?.latencyMs?.takeIf { it > 0 }?.let { "$it ms" }).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = color,
                    )
                }
            }
        }
    }
}
