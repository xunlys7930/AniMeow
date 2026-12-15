package com.animeow.app.ui.backup

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import com.animeow.app.data.backup.NATIVE_BACKUP_FORMAT_VERSION
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeow.app.data.backup.NativeRestoreSelection

private const val LOCAL_READING_NOTICE =
    "「小说下载」的离线卷、分卷进度和书签只留在本机。换机前请另行记录阅读位置。"

@Composable
internal fun NativeBackupScopeDialog(onChooseFile: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出完整备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("AniMeow ${com.animeow.app.BuildConfig.VERSION_NAME} · ZIP 格式 v$NATIVE_BACKUP_FORMAT_VERSION",
                    style = MaterialTheme.typography.labelLarge)
                Text("包含收藏与进度、播放历史、标签、系列、角色、本地封面、AI 分析历史、自定义配置和导入的字体。")
                Text("不含离线视频、电子书原文件和账号登录状态。换机时请另行复制本地 TXT 或 EPUB。")
                Text(LOCAL_READING_NOTICE)
                Text("备份含个人感想等私密资料，请保存到可信位置。", color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = { Button(onClick = onChooseFile) { Text("选择保存位置") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun NativeRestoreSelectionContent(
    selection: NativeRestoreSelection,
    onSelectionChange: (NativeRestoreSelection) -> Unit,
) {
    RestoreSelectionRow(
        title = "资料库、角色与封面",
        body = "作品、进度、播放历史（如备份包含）、标签、系列、角色、角色组、提醒及关联封面",
        checked = selection.libraryAndCharacters,
        onCheckedChange = { onSelectionChange(selection.copy(libraryAndCharacters = it)) },
    )
    if (selection.libraryAndCharacters) {
        Text("不恢复离线视频或电子书原文件。$LOCAL_READING_NOTICE",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    RestoreSelectionRow(
        title = "AI 分析历史",
        body = "本机保存的看番风格分析记录；模型、提示词等属于自定义配置",
        checked = selection.analysisHistory,
        onCheckedChange = { onSelectionChange(selection.copy(analysisHistory = it)) },
    )
    RestoreSelectionRow(
        title = "自定义配置与品牌资源",
        body = "主题、布局、动效、发现、日历、编辑器、配置档案、启动页与图标资源；不含账号和设备身份",
        checked = selection.appearanceSettings,
        onCheckedChange = { onSelectionChange(selection.copy(appearanceSettings = it)) },
    )
}

@Composable
private fun RestoreSelectionRow(
    title: String,
    body: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
