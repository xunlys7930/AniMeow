package com.animeow.app.ui.preferences

import com.animeow.app.ui.icons.AppIcons

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.fonts.ImportedAppFont
import com.animeow.app.ui.theme.AppFontChoice
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.ImportedFontState
import com.animeow.app.ui.theme.bundledFontFamily
import com.animeow.app.ui.theme.rememberImportedFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun FontCustomizationControls(settings: AppearanceSettings, state: CustomizationUiState, viewModel: CustomizationViewModel) {
    val context = LocalContext.current
    var pendingRemoval by remember { mutableStateOf<ImportedAppFont?>(null) }
    var showLicenses by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(viewModel::importFont) }
    fun pickFile() = launcher.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*"))
    val isCustom = settings.appFontChoice == AppFontChoice.CUSTOM
    val current = rememberImportedFont(settings.customFontId.takeIf { isCustom })
    if (isCustom && !current.loading && current.family == null) {
        Text("所选字体缺失或损坏，已使用系统字体。可重新导入原文件修复。",
            fontFamily = FontFamily.Default, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { viewModel.setFontChoice(AppFontChoice.SYSTEM) }, enabled = !state.busy) {
            Text("恢复系统字体", fontFamily = FontFamily.Default)
        }
    }
    AppFontChoice.entries.filter { it != AppFontChoice.CUSTOM }.forEach { font ->
        val family = bundledFontFamily(font) ?: FontFamily.Default
        val active = settings.appFontChoice == font
        Surface(
            modifier = Modifier.semantics { role = Role.RadioButton; selected = active },
            onClick = { viewModel.setFontChoice(font) }, enabled = !state.busy,
            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
        ) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(font.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = family)
                    Text("山间来信 · Vol. 12 · あの夏", style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Normal, fontFamily = family)
                }
                RadioButton(selected = active, onClick = null)
            }
        }
    }
    FilledTonalButton(onClick = ::pickFile, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
        Text("导入 TTF / OTF 字体", fontFamily = FontFamily.Default)
    }
    Text("导入后先预览。每款不超过 24 MiB，最多 8 款，共 96 MiB。本机完整备份可携带字体，云备份与外观分享不含字体文件。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    state.fonts.forEach { font ->
        val active = isCustom && settings.customFontId == font.id
        val status = when {
            !active -> ""
            current.loading -> " · 校验中"
            current.family == null -> " · 已回退"
            else -> " · 使用中"
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(font.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontFamily = FontFamily.Default)
                Text("${"%.1f".format(font.byteSize / 1024f / 1024f)} MiB$status", style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Default, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { viewModel.previewFont(font) }, enabled = !state.busy) {
                Text("预览", fontFamily = FontFamily.Default)
            }
            IconButton(onClick = { pendingRemoval = font }, enabled = !state.busy) {
                Icon(AppIcons.Delete, contentDescription = "移除字体 ${font.name}")
            }
        }
    }
    state.fontPreview?.let { font ->
        val active = isCustom && settings.customFontId == font.id
        FontPreviewDialog(
            font = font,
            preview = if (active) current else rememberImportedFont(font.id),
            active = active,
            onUse = { viewModel.selectFont(font); viewModel.previewFont(null) },
            onReplace = { viewModel.previewFont(null); pickFile() },
            onDismiss = { viewModel.previewFont(null) },
        )
    }
    TextButton(onClick = { showLicenses = true }) { Text("内置字体的来源与开源授权") }
    pendingRemoval?.let { font ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null }, title = { Text("移除字体？", fontFamily = FontFamily.Default) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(font.name, fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold)
                    Text("将立即删除本机的字体文件。引用此字体的配置会使用系统字体，需要时可重新导入。",
                        fontFamily = FontFamily.Default)
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.removeFont(font); pendingRemoval = null }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("保留") } },
        )
    }
    if (showLicenses) {
        val licenses by produceState("正在读取授权信息…", context) {
            value = withContext(Dispatchers.IO) {
                listOf("NOTICE.txt", "NotoSansSC-OFL.txt", "NotoSerifSC-OFL.txt", "LXGWWenKaiLite-OFL.txt")
                    .joinToString("\n\n") { name -> runCatching { context.assets.open("font-licenses/$name").bufferedReader().use { it.readText() } }.getOrDefault(name) }
            }
        }
        AlertDialog(onDismissRequest = { showLicenses = false }, title = { Text("字体来源与授权") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(licenses, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { showLicenses = false }) { Text("知道了") } })
    }
}


@Composable
internal fun FontPreviewDialog(
    font: ImportedAppFont,
    preview: ImportedFontState,
    active: Boolean,
    onUse: () -> Unit,
    onReplace: () -> Unit,
    onDismiss: () -> Unit,
) {
    val family = preview.family
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("字体预览", fontFamily = FontFamily.Default) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(font.name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Default)
                when {
                    preview.loading -> Text("正在校验字体…", fontFamily = FontFamily.Default)
                    family == null -> Text("字体缺失或损坏，无法使用。请重新导入原文件或选择其他字体。",
                        fontFamily = FontFamily.Default, color = MaterialTheme.colorScheme.error)
                    else -> {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("常规", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Default,
                                    color = MaterialTheme.colorScheme.primary)
                                Text("山间来信 · Vol. 12", Modifier.fillMaxWidth().testTag("font-preview-normal"),
                                    fontFamily = family, fontWeight = FontWeight.Normal, style = MaterialTheme.typography.bodyLarge)
                                Text("粗体", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Default,
                                    color = MaterialTheme.colorScheme.primary)
                                Text("山间来信 · Vol. 12", Modifier.fillMaxWidth().testTag("font-preview-bold"),
                                    fontFamily = family, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        Text("第 03 话《あの夏》 21:30 更新。Story by 青木。", fontFamily = family,
                            style = MaterialTheme.typography.bodyMedium)
                        Text(if (active) "当前正在使用此字体。" else "缺字由系统补足。选择使用后，可在外观设置中应用或撤销。",
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Default)
                    }
                }
            }
        },
        confirmButton = {
            when {
                preview.loading -> Unit
                family == null -> TextButton(onClick = onReplace) { Text("重新导入", fontFamily = FontFamily.Default) }
                active -> TextButton(onClick = onDismiss) { Text("完成", fontFamily = FontFamily.Default) }
                else -> TextButton(onClick = onUse) { Text("使用", fontFamily = FontFamily.Default) }
            }
        },
        dismissButton = {
            if (preview.loading || !active || family == null) {
                TextButton(onClick = onDismiss) { Text("取消", fontFamily = FontFamily.Default) }
            }
        },
    )
}
