package com.animeow.app.ui.reader

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal class NoveliaNoticePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("novelia_notice", Context.MODE_PRIVATE)

    fun shouldShow(today: LocalDate = LocalDate.now()): Boolean =
        !preferences.getBoolean("dismissed_forever", false) &&
            preferences.getString("accepted_date", null) != today.toString()

    fun accept(hideForever: Boolean, today: LocalDate = LocalDate.now()) {
        preferences.edit().putString("accepted_date", today.toString()).apply {
            if (hideForever) putBoolean("dismissed_forever", true)
        }.apply()
    }
}

@Composable
internal fun rememberNoveliaDownloadGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val preferences = remember(context.applicationContext) { NoveliaNoticePreferences(context) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    pending?.let { download ->
        NoveliaNoticeDialog(
            onDecline = { pending = null },
            onAccept = { hideForever ->
                preferences.accept(hideForever)
                pending = null
                download()
            },
        )
    }
    return { download -> if (preferences.shouldShow()) pending = download else download() }
}

@Composable
internal fun NoveliaNoticeDialog(onDecline: () -> Unit, onAccept: (Boolean) -> Unit) {
    var hideForever by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDecline,
        title = { Text("下载与版权说明") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AniMeow 不制作、托管或提供小说资源。搜索结果和下载来自 Novelia 或 Mojimoon。")
                Text("请尊重作者和权利人，支持正版，并在授权范围内获取和使用作品。下载的临时试读文件请于 24 小时内自行删除。")
                Row(
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp).toggleable(
                        value = hideForever, role = Role.Checkbox, onValueChange = { hideForever = it },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(checked = hideForever, onCheckedChange = null)
                    Text("以后不再显示")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAccept(hideForever) }) { Text("我已知悉，继续") } },
        dismissButton = { TextButton(onClick = onDecline) { Text("返回") } },
    )
}
