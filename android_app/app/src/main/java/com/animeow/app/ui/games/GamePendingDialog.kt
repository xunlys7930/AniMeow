package com.animeow.app.ui.games

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.animeow.app.data.games.GameEntity
import com.animeow.app.data.games.GamePendingSync
import com.animeow.app.data.games.matches

@Composable
internal fun GamePendingDialog(
    rows: List<GamePendingSync>,
    games: List<GameEntity>,
    dismiss: () -> Unit,
    retry: (List<GamePendingSync>) -> Unit,
) {
    val byId = games.associateBy { it.id }
    val eligible = rows.filter { row -> byId[row.gameId]?.let(row::matches) == true }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("当前账号待上报 · ${rows.size} 项") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(if (rows.isEmpty()) "当前账号没有待上报的记录。" else
                        "以下本机变更仍在等待同步。确认后只向 Bangumi 上报列出的状态或评分，不上传游玩时长与心得。")
                }
                items(rows, key = { it.gameId }) { row ->
                    val game = byId[row.gameId]
                    val fields = listOfNotNull(row.collectionType?.let { "状态" }, row.rate?.let { "评分" })
                    Column {
                        Text(game?.takeIf { it.syncId == row.gameSyncId }?.title ?: "已移除的游戏", style = MaterialTheme.typography.titleSmall)
                        Text(if (game != null && row.matches(game)) fields.joinToString("、") else "记录已变化，本次跳过",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            if (eligible.isNotEmpty()) TextButton(onClick = { retry(eligible) }) {
                Text("确认上报 ${eligible.size} 项")
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("关闭") } },
    )
}
