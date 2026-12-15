package com.animeow.app.ui.importer

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.animeow.app.data.bangumi.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BangumiPlanCard(account: BangumiUploadAccount, rows: List<BangumiUploadRow>, choose: (Set<Long>, String) -> Unit) {
    val context = LocalContext.current
    val history = remember(account) { BangumiFieldHistory(context, account) }
    var auto by remember(account) { mutableStateOf(history.auto) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("动画收藏同步", style = MaterialTheme.typography.titleMedium)
            Text("针对当前筛选中双方已有的作品，包含可替换的短评、标签及空值。智能合并仅选择单边修改，首次差异和冲突请逐项选择。", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("smart" to "智能合并", "remote" to "以 Bangumi 为准", "local" to "以 AniMeow 为准", "manual" to "逐项选择（清空）").forEach { (mode, label) ->
                    OutlinedButton(onClick = { choose(rows.mapTo(hashSetOf()) { it.local.id }, mode) }) { Text(label) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("sendTags" to "上传标签", "takeTags" to "采用标签", "sendComment" to "上传短评", "takeComment" to "采用短评").forEach { (mode, label) ->
                    TextButton(onClick = { choose(rows.mapTo(hashSetOf()) { it.local.id }, mode) }) { Text(label) }
                }
            }
            Text("下次主动读取对比时，自动上传仅本机修改的非空内容。公开收藏可能公开这些信息。", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("tags" to "标签", "comment" to "短评").forEach { (key, label) ->
                    FilterChip(selected = key in auto, onClick = {
                        auto = if (key in auto) auto - key else auto + key
                        history.setAuto(auto)
                    }, label = { Text("自动上传$label") })
                }
            }
        }
    }
}
