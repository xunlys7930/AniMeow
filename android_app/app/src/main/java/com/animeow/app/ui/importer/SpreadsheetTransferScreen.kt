package com.animeow.app.ui.importer

import com.animeow.app.ui.icons.AppIcons

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.data.importer.SpreadsheetConflictStrategy
import com.animeow.app.data.importer.SpreadsheetField
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpreadsheetTransferScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SpreadsheetTransferViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(state::class) {
        if (state is SpreadsheetTransferUiState.ImportSuccess || state is SpreadsheetTransferUiState.Error ||
            state is SpreadsheetTransferUiState.ExportSuccess) scroll.scrollToItem(1)
    }
    val contentEnter = motionFadeIn()
    val contentExit = motionFadeOut()
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::inspect)
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri -> uri?.let(viewModel::export) }

    val failureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri -> uri?.let(viewModel::saveFailures) }
    val busy = state is SpreadsheetTransferUiState.Inspecting || state is SpreadsheetTransferUiState.Importing ||
        state is SpreadsheetTransferUiState.Exporting || (state as? SpreadsheetTransferUiState.ImportSuccess)?.savingFailures == true
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("表格导入与导出") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Back, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(AppIcons.Table, contentDescription = null)
                            Text("轻量 Excel 搬家工具", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Text("支持 .xlsx 与 .csv，自动匹配常见中文/英文字段；导出文件可直接在 Excel、WPS 或 LibreOffice 编辑。")
                        Text("表格包含动画和书籍的评分、封面地址、作品资料和进度。跨设备迁移本机封面图片时，请用完整备份。")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { importLauncher.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "application/octet-stream")) },
                                enabled = !busy,
                            ) {
                                Icon(AppIcons.FileOpen, contentDescription = null)
                                Text("选择表格", modifier = Modifier.padding(start = 6.dp))
                            }
                            FilledTonalButton(
                                onClick = { exportLauncher.launch("AniMeow_${java.time.LocalDate.now()}.xlsx") },
                                enabled = !busy,
                            ) { Text("导出 .xlsx") }
                        }
                    }
                }
            }

            item {
                AnimatedContent(
                    targetState = state,
                    transitionSpec = { contentEnter togetherWith contentExit },
                    label = "spreadsheet-state",
                    contentKey = { it::class },
                ) { current ->
                    when (current) {
                        SpreadsheetTransferUiState.Idle -> MessageCard("选择一份表格开始预检，或直接导出当前资料库。")
                        SpreadsheetTransferUiState.Inspecting -> BusyCard("正在解析工作表")
                        is SpreadsheetTransferUiState.Importing -> BusyCard("正在导入，请稍候")
                        SpreadsheetTransferUiState.Exporting -> BusyCard("正在生成表格文件")
                        is SpreadsheetTransferUiState.Error -> ResultCard("操作未完成", current.message, viewModel::reset)
                        is SpreadsheetTransferUiState.ImportSuccess -> ImportResultCard(
                            current,
                            onSave = { failureLauncher.launch("AniMeow_待修正_${java.time.LocalDate.now()}.xlsx") },
                            onReset = viewModel::reset,
                        )
                        is SpreadsheetTransferUiState.ExportSuccess -> ResultCard(
                            "导出完成",
                            "已写入 ${current.summary.animeCount} 部作品和 ${current.summary.tagLinkCount} 条标签关联。",
                            viewModel::reset,
                        )
                        is SpreadsheetTransferUiState.Ready -> MappingCard(current, viewModel)
                    }
                }
            }

            val ready = state as? SpreadsheetTransferUiState.Ready
            if (ready != null) {
                item {
                    Text("数据预览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                ready.preview.rows.take(8).forEachIndexed { index, row ->
                    item(key = "preview-$index") {
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "第 ${ready.preview.rowNumbers[index]} 行 · " + row.getOrNull(ready.mapping[SpreadsheetField.TITLE] ?: -1).orEmpty().ifBlank { "（标题为空）" },
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    row.joinToString(" · ").take(180),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun MappingCard(
    state: SpreadsheetTransferUiState.Ready,
    viewModel: SpreadsheetTransferViewModel,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.preview.sourceName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${state.preview.format} · ${state.preview.dataRowCount} 行数据 · 请确认列映射", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("日期按文本读取，推荐 YYYY-MM-DD。Excel 日期序号请先转为文本。空行不导入，CSV 行号按记录计算。", style = MaterialTheme.typography.bodySmall)
            val conflicts = state.mapping.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            val unmapped = SpreadsheetField.entries.count { !it.required && it !in state.mapping }
            var expanded by remember(state.preview) { mutableStateOf(false) }
            val allFields = SpreadsheetField.entries.filter { expanded || it.required || it in state.mapping }
            allFields.forEach { field ->
                androidx.compose.runtime.key(field) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(field.displayName + if (field.required) " *" else "", style = MaterialTheme.typography.labelLarge)
                        ColumnSelector(
                            headers = state.preview.headers,
                            selected = state.mapping[field],
                            allowNone = !field.required,
                            onSelected = { viewModel.setMapping(field, it) },
                        )
                    }
                }
            }
            if (unmapped > 0) {
                androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起未映射字段" else "显示未映射字段（$unmapped）")
                }
            }
            Text("同名作品处理", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SpreadsheetConflictStrategy.entries.forEach { strategy ->
                    FilterChip(
                        selected = state.strategy == strategy,
                        onClick = { viewModel.setStrategy(strategy) },
                        label = { Text(strategy.displayName) },
                    )
                }
            }
            Text(state.strategy.description, style = MaterialTheme.typography.bodySmall)
            if (conflicts.isNotEmpty()) {
                val fields = state.mapping.filterValues { it in conflicts }.keys.joinToString("、") { it.displayName }
                Text("$fields 重复使用了同一列，请重新选择。", color = MaterialTheme.colorScheme.error)
            }
            state.message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = viewModel::importData,
                modifier = Modifier.fillMaxWidth(),
                enabled = conflicts.isEmpty() && state.mapping.containsKey(SpreadsheetField.TITLE),
            ) { Text("开始导入") }
        }
    }
}

@Composable
private fun ColumnSelector(
    headers: List<String>,
    selected: Int?,
    allowNone: Boolean,
    onSelected: (Int?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { expanded = true }) {
            Text(selected?.let { "第 ${it + 1} 列 · ${headers[it]}" } ?: if (allowNone) "不导入" else "请选择标题列", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (allowNone) {
                DropdownMenuItem(text = { Text("不导入") }, onClick = { expanded = false; onSelected(null) })
            }
            headers.forEachIndexed { index, header ->
                DropdownMenuItem(text = { Text("第 ${index + 1} 列 · $header") }, onClick = { expanded = false; onSelected(index) })
            }
        }
    }
}

@Composable
private fun BusyCard(message: String) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CircularProgressIndicator()
            Text(message)
        }
    }
}

@Composable
private fun MessageCard(message: String) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Text(message, modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ResultCard(title: String, message: String, onReset: () -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onReset) { Text("完成") }
        }
    }
}

@Composable
internal fun ImportResultCard(
    current: SpreadsheetTransferUiState.ImportSuccess,
    onSave: () -> Unit,
    onReset: () -> Unit,
) {
    val summary = current.summary
    val failures = summary.failures
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (failures.isEmpty()) "导入完成" else "导入结束，有 ${failures.size} 行待修正",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("新增 ${summary.addedCount} · 合并 ${summary.mergedCount} · 覆盖 ${summary.replacedCount} · " +
                "跳过 ${summary.skippedCount} · 新建标签 ${summary.createdTagCount}")
            if (failures.isNotEmpty()) {
                val pageSize = 10
                val lastPage = failures.lastIndex / pageSize
                var page by remember(summary) { androidx.compose.runtime.mutableIntStateOf(0) }
                Text("异常行未写入。可单独保存已映射的字段、原行号和原因，修正后再导入。请妥善保管这份表格。",
                    style = MaterialTheme.typography.bodySmall)
                FilledTonalButton(onClick = onSave, enabled = !current.savingFailures) {
                    Text(if (current.savingFailures) "正在保存…" else "仅保存异常行 .xlsx")
                }
                current.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (lastPage > 0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.TextButton(onClick = { page = (page - 1).coerceAtLeast(0) }, enabled = page > 0) { Text("上一页") }
                        Text("${page + 1} / ${lastPage + 1}", style = MaterialTheme.typography.labelMedium)
                        androidx.compose.material3.TextButton(onClick = { page = (page + 1).coerceAtMost(lastPage) }, enabled = page < lastPage) { Text("下一页") }
                    }
                }
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(failures.subList(page * pageSize, minOf(failures.size, (page + 1) * pageSize))
                        .joinToString("\n") { "第 ${it.rowNumber} 行　${it.reason}" },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Button(onClick = onReset, enabled = !current.savingFailures) { Text("完成") }
        }
    }
}
