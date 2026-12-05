package com.animeow.app.ui.playback

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private const val DISCLAIMER_PREFS = "playback_disclaimer"

@Composable
internal fun PlaybackDisclaimer(kind: String) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(DISCLAIMER_PREFS, Context.MODE_PRIVATE) }
    var accepted by remember(kind) { mutableStateOf(prefs.getBoolean(kind, false)) }
    if (accepted) return
    val watching = kind == "watch"
    val points = if (watching) listOf(
        "观看内容来自外部网页" to "AniMeow 只协助查找与播放外部链接。内容版权归原权利人，能否观看取决于对应网站。",
        "请遵守使用规则" to "请遵守当地法律和网站条款，仅观看你有权访问的内容。",
    ) else listOf(
        "缓存只保存在本机" to "缓存后可在无网时观看。卸载应用或清理缓存后，已保存内容可能被移除。",
        "请仅缓存有权观看的内容" to "视频来自外部网页，能否缓存取决于对应网站。",
    )
    AlertDialog(
        onDismissRequest = { },
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(if (watching) "观看前请了解" else "离线缓存说明") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                points.forEach { (title, body) ->
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text(body, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { prefs.edit().putBoolean(kind, true).apply(); accepted = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(if (watching) "我知道了，开始查找" else "我知道了，查看缓存") }
        },
    )
}
