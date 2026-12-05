package com.animeow.app.ui.agent

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentRunLogEntity
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.IconGlyph
import com.animeow.app.util.shareTextAsFile
import java.time.LocalDate
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentRunReportSheet(
    runLogs: List<AgentRunLogEntity>,
    onBuildReport: suspend (sanitized: Boolean) -> String,
    onExportToUri: (android.net.Uri, sanitized: Boolean) -> Unit,
    onNotice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingSanitizedExport by remember { mutableStateOf(false) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri != null) {
            onExportToUri(uri, pendingSanitizedExport)
        }
    }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().heightIn(max = 620.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text("运行记录与导出报告", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(listOf(true, false)) { sanitized ->
                val fileName = "animeow-agent-${if (sanitized) "diagnostic" else "debug"}-${LocalDate.now()}.md"
                val heading = if (sanitized) "脱敏诊断报告" else "完整调试报告"
                val description = if (sanitized) {
                    "适合反馈问题。隐藏密钥、对话标题、作品名和正文。"
                } else {
                    "适合本地查看。隐藏密钥，保留对话和操作记录。"
                }
                Surface(
                    color = if (sanitized) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(heading, style = MaterialTheme.typography.titleSmall)
                        Text(description, style = MaterialTheme.typography.bodySmall)
                        val singleColumn = LocalDensity.current.fontScale >= 1.3f
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            maxItemsInEachRow = if (singleColumn) 1 else 3,
                        ) {
                            val actionModifier = if (singleColumn) Modifier.fillMaxWidth() else Modifier.weight(1f)
                            ReportAction("分享文件", AppIcons.Share, actionModifier) {
                                scope.launch {
                                    shareTextAsFile(context, fileName, onBuildReport(sanitized), "text/markdown", "分享$heading")
                                        .onFailure { onNotice("分享文件失败") }
                                }
                            }
                            ReportAction("保存文件", AppIcons.Save, actionModifier) {
                                pendingSanitizedExport = sanitized
                                saveLauncher.launch(fileName)
                            }
                            ReportAction("复制文本", AppIcons.Copy, actionModifier) {
                                scope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(heading, onBuildReport(sanitized))))
                                    onNotice("已复制$heading")
                                }
                            }
                        }
                    }
                }
            }
            if (runLogs.isEmpty()) {
                item { Text("当前对话还没有运行记录", style = MaterialTheme.typography.bodySmall) }
            }
            items(runLogs.asReversed(), key = { it.runId }) { log ->
                val colors = MaterialTheme.colorScheme
                val status = AgentRunStatus.fromWire(log.status)
                val cacheRate = if (log.promptTokens > 0) log.cachedPromptTokens * 100L / log.promptTokens else 0L
                Surface(modifier = Modifier.fillMaxWidth(), color = colors.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${log.providerName} · ${log.model}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Surface(shape = CircleShape, color = if (log.errorSummary.isNullOrBlank()) colors.primaryContainer else colors.errorContainer) {
                                Text(status.displayLabel, Modifier.padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ReportMetric("耗时", "${log.durationMs} ms", Modifier.weight(1f))
                            ReportMetric("步骤与工具", "${log.stepsCount} 步 · ${log.toolCallCount} 次", Modifier.weight(1f))
                            ReportMetric("用量 · 缓存", "${if (log.usageEstimated) "约 " else ""}${log.promptTokens + log.completionTokens} · $cacheRate%", Modifier.weight(1f))
                        }
                        if (log.toolFailureCount > 0) Text("${log.toolFailureCount} 次工具操作未成功", style = MaterialTheme.typography.bodySmall)
                        log.errorSummary?.takeIf(String::isNotBlank)?.let {
                            Text("本次回复遇到问题，详情见报告。", style = MaterialTheme.typography.bodySmall, color = colors.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportAction(label: String, icon: IconGlyph, modifier: Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(horizontal = 3.dp, vertical = 6.dp)) {
        AppIcon(icon, null, Modifier.padding(end = 3.dp))
        Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ReportMetric(label: String, value: String, modifier: Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
        }
    }
}
