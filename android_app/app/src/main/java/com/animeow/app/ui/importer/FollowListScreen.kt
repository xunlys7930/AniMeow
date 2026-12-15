package com.animeow.app.ui.importer

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.importer.*
import com.animeow.app.data.local.FollowImportReceipt
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.*

internal class FollowListModel(app: Application) : AndroidViewModel(app) {
    private val database = (app as AniMeowApplication).database
    private val sheets = SpreadsheetTransferService(app, database)
    private val service = FollowImport(database)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var rows by mutableStateOf(emptyList<FollowLine>())
        private set
    var chosen by mutableStateOf(emptySet<Int>())
        private set
    var batchTitles by mutableStateOf(emptyMap<Long, String>())
        private set
    var receipts by mutableStateOf(emptyList<FollowImportReceipt>())
        private set

    init { perform { loadBatch() } }

    private suspend fun loadBatch() {
        val records = withContext(Dispatchers.IO) { service.recent() }
        batchTitles = withContext(Dispatchers.IO) {
            records.chunked(500).flatMap { batch -> database.libraryDao().getAnimes(batch.map { it.animeId }) }
                .filter { it.deletedAt == null }.associate { it.id to it.title }
        }
        receipts = records
    }

    private fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: FollowPageProblem) {
                message = requireNotNull(problem.message)
            } catch (_: Exception) {
                message = "操作未完成。请检查文件格式、标题列和本机资料，重新打开清单核对结果。"
            } finally { busy = false }
        }
    }

    fun inspect(uri: Uri) = perform {
        rows = emptyList()
        chosen = emptySet()
        rows = withContext(Dispatchers.IO) { service.preview(sheets.inspectFollowList(uri)) }
        if (rows.isEmpty()) message = "读取成功，未找到追番。本机收藏保持不变。"
    }

    fun select(ids: Set<Int>) {
        if (!busy) chosen = ids
    }

    fun add() = perform {
        val selectedRows = chosen.size
        val added = withContext(Dispatchers.IO) { service.add(rows, chosen) }
        chosen = emptySet()
        loadBatch()
        message = "来源 ${rows.size} 行，新增 ${added.size} 部，已处理 ${selectedRows} 行，未写入 ${rows.size - selectedRows} 行。可继续核对剩余条目。"
        rows = withContext(Dispatchers.IO) { service.preview(rows) }
    }

    fun undo() = perform {
        val count = withContext(Dispatchers.IO) { service.undo(receipts) }
        message = "移入回收站 $count 部，保留 ${receipts.size - count} 部。"
        chosen = emptySet()
        receipts = emptyList()
        rows = emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowListScreen(onBack: () -> Unit, onOpen: (Long) -> Unit, model: FollowListModel = viewModel()) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(model::inspect) }
    var showExample by rememberSaveable { mutableStateOf(false) }
    var showBatch by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<FollowGroup?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf(false) }
    val rows = model.rows
    val chosen = model.chosen
    val receipts = model.receipts
    val filtered = remember(rows, query, group) {
        rows.filter { row ->
            (group == null || row.group == group) && (query.isBlank() ||
                listOf(row.work?.title, row.work?.status, row.work?.key, row.reason).any { it?.contains(query.trim(), true) == true })
        }
    }
    val selected = remember(rows, chosen) { rows.filter { it.number in chosen } }
    val works = remember(selected) { selected.flatMap { it.targets } }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("B 站追番清单") }, navigationIcon = {
                IconButton(onClick = onBack) { AppIcon(AppIcons.Back, "返回") }
            })
        },
        bottomBar = {
            if (chosen.isNotEmpty()) Surface(tonalElevation = 3.dp) {
                Button(onClick = { confirm = true }, enabled = !model.busy && works.size <= 5000,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    Text(if (works.size > 5000) "最多新增 5000 部，请减少选择" else "核对新增 ${works.size} 部")
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("仅导入你有权使用的动画清单。UID 在线读取尚未开通，无需登录 B 站。文件在本机解析，导入后作品可能随个人云同步传到其他设备。")
                Row {
                    Button(enabled = !model.busy, onClick = {
                        group = null
                        query = ""
                        picker.launch(arrayOf("application/json", "text/csv", "text/plain", "application/vnd.ms-excel",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream"))
                    }) { Text("选择清单") }
                    TextButton(onClick = { showExample = !showExample }) { Text(if (showExample) "收起示例" else "查看示例") }
                }
                if (showExample) androidx.compose.foundation.text.selection.SelectionContainer {
                    Text("CSV 或 XLSX，首行使用下列表头。标题必填，其他列可省略，最多 5000 行。状态 1 想看、2 在看、3 看过。只填写已完整看完的正片数。\n$FOLLOW_TEMPLATE\n示例动画,101,202,2,3,12,第4话03:20,2025,动画\n\n如需分季，类型填写连续正片合集，季度编号留空。分季正片区间示例为 ss101:1-12:第一季|ss102:13-24:第二季。跳集、特别篇或顺序不明时不要拆分。\n\n也支持 AniMeow 分页 JSON，编号用字符串。页码从 1 连续递增，每页声明相同总量，缺页或重复时整批停止。示例如下。\n" +
                        """{"animeow_follow":1,"pages":[{"page":1,"http":200,"code":0,"total":1,"list":[{"title":"示例动画","media_id":"101","follow_status":2}]}]}""")
                }
                if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (model.message.isNotEmpty()) Text(model.message, color = MaterialTheme.colorScheme.primary)
            }
            if (receipts.isNotEmpty()) {
                item {
                    Text("最近一批 ${receipts.size} 部 · 7 天内可撤销，下次导入会替换这份撤销记录。")
                    Row {
                        TextButton(onClick = { showBatch = !showBatch }) { Text(if (showBatch) "收起本批" else "查看本批作品") }
                        TextButton(enabled = !model.busy, onClick = { undo = true }) { Text("撤销本批") }
                    }
                }
                if (showBatch) items(receipts, key = { "receipt-${it.animeId}" }) { record ->
                    val title = model.batchTitles[record.animeId]
                    TextButton(enabled = title != null, onClick = { onOpen(record.animeId) }) { Text(title ?: "作品已移除") }
                }
            }
            if (rows.isNotEmpty()) {
                item {
                    Text("共 ${rows.size} 行 · 已选 ${chosen.size} 行、${works.size} 部 · 仅新增，不修改已有作品")
                    OutlinedTextField(query, { query = it }, label = { Text("搜索标题、状态或编号") }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(group == null, { group = null }, { Text("全部") })
                        FollowGroup.entries.forEach { type ->
                            FilterChip(group == type, { group = type }, { Text("${type.label} ${rows.count { it.group == type }}") })
                        }
                    }
                    Row {
                        TextButton(onClick = { model.select(filtered.filter { it.group == FollowGroup.NEW && it.canAdd }.map { it.number }.toSet()) }) { Text("仅选当前建议新增") }
                        TextButton(onClick = { model.select(emptySet()) }) { Text("清空选择") }
                    }
                    if (filtered.isEmpty()) Text("没有符合筛选条件的条目")
                }
                items(filtered, key = { it.number }) { line ->
                    val picked = line.number in chosen
                    val work = line.work
                    Card(Modifier.fillMaxWidth().toggleable(picked, enabled = line.canAdd && !model.busy, role = Role.Checkbox) {
                        model.select(if (it) chosen + line.number else chosen - line.number)
                    }) {
                        Column(Modifier.padding(12.dp)) {
                            Row {
                                if (line.canAdd) Checkbox(picked, onCheckedChange = null)
                                Text("第 ${line.number} 行 · ${work?.title ?: "无效数据"}", style = MaterialTheme.typography.titleMedium)
                            }
                            if (work != null) {
                                Text(listOf(work.status, work.media, work.season, work.year, work.format).filter(String::isNotBlank).joinToString(" · "))
                                Text("完整看完 ${work.completed ?: "未知"} / ${work.total ?: "未知"} 集")
                                if (work.hint.isNotBlank()) Text("仅供参考 · ${work.hint}")
                            }
                            var start = 1
                            line.seasons.forEach { season ->
                                val end = start + requireNotNull(season.total) - 1
                                val progress = if (season.completed == null) "进度待核对" else "${season.status} ${season.completed}/${season.total}"
                                Text("第 $start–$end 集 · ${season.title} · ${season.season} · $progress")
                                start = end + 1
                            }
                            Text("${line.group.label} · ${line.reason}", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
    if (confirm || undo) AlertDialog(
        onDismissRequest = { confirm = false; undo = false },
        title = { Text(if (undo) "撤销最近一批？" else "新增 ${works.size} 部动画？") },
        text = {
            Column(Modifier.heightIn(max = 340.dp)) {
                val outside = chosen.size - filtered.count { it.number in chosen }
                if (!undo && outside > 0) Text("含当前筛选外的 ${outside} 行，请一并核对。", color = MaterialTheme.colorScheme.error)
                Text(if (undo) "未修改的作品将移入回收站，后续手改会保留。个人云同步可能同步此变更。" else
                    "其余 ${rows.size - chosen.size} 行不写入。不会修改 B 站、上报 Bangumi 或贡献封面。个人云同步可能同步新增作品。本次会替换上批撤销记录。")
                if (!undo) LazyColumn {
                    if (selected.any { it.seasons.isNotEmpty() }) item {
                        Text("请确认从第 1 集起连续看完，未跳集、未重复计数，也不含特别篇。各季分别新增，填写的合集编号用于以后查重。")
                    }
                    items(works) { Text("· ${it.title} · ${it.status} · ${it.completed ?: "未知"} / ${it.total ?: "未知"}") }
                }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (undo) model.undo() else model.add()
            confirm = false
            undo = false
        }) { Text(if (undo) "移入回收站" else "确认新增") } },
        dismissButton = { TextButton(onClick = { confirm = false; undo = false }) { Text("取消") } },
    )
}
