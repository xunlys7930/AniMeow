package com.animeow.app.ui.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.animeow.app.data.fonts.AppFontStore
import com.animeow.app.data.fonts.ImportedAppFont
import com.animeow.app.data.reader.ReaderSettings
import com.animeow.app.data.reader.ReaderTypeface
import com.animeow.app.ui.theme.AppFontChoice
import com.animeow.app.ui.theme.bundledFontFamily
import com.animeow.app.ui.theme.rememberImportedFont

internal val LocalReaderFontFamily = compositionLocalOf<FontFamily?> { null }

@Composable
internal fun rememberReaderFont(settings: ReaderSettings): FontFamily? {
    return when (settings.typeface) {
        ReaderTypeface.APP -> null
        ReaderTypeface.SERIF -> FontFamily.Serif
        ReaderTypeface.SANS -> FontFamily.SansSerif
        ReaderTypeface.NOTO_SANS -> bundledFontFamily(AppFontChoice.NOTO_SANS)
        ReaderTypeface.NOTO_SERIF -> bundledFontFamily(AppFontChoice.NOTO_SERIF)
        ReaderTypeface.WENKAI -> bundledFontFamily(AppFontChoice.WENKAI)
        ReaderTypeface.CUSTOM -> {
            val font = rememberImportedFont(settings.customFontId)
            font.family ?: FontFamily.Default.takeUnless { font.loading }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderFontOptions(settings: ReaderSettings, model: BookReaderViewModel, importing: Boolean) {
    val context = LocalContext.current
    val store = remember(context.applicationContext) { AppFontStore(context) }
    val imported by produceState<List<ImportedAppFont>>(emptyList(), store, settings.customFontId, importing) {
        if (!importing) value = store.list()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importFont)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("阅读字体", style = MaterialTheme.typography.labelLarge)
        val fallback = settings.typeface == ReaderTypeface.CUSTOM && LocalReaderFontFamily.current == FontFamily.Default
        Text("晚风穿过窗边，树影落在纸上。Chapter 12 · あの夏", fontFamily = LocalReaderFontFamily.current,
            style = MaterialTheme.typography.bodyLarge)
        if (fallback) {
            Text("所选字体缺失或损坏，已使用系统字体。可重新导入或选择其他字体。",
                fontFamily = FontFamily.Default, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderTypeface.entries.filterNot { it == ReaderTypeface.CUSTOM }.forEach { font ->
                FilterChip(
                    selected = settings.typeface == font,
                    onClick = { model.setTypeface(font) },
                    label = { Text(font.label) },
                    enabled = !importing,
                )
            }
            imported.forEach { font ->
                FilterChip(
                    selected = !fallback && settings.typeface == ReaderTypeface.CUSTOM && settings.customFontId == font.id,
                    onClick = { model.selectImportedFont(font.id) },
                    label = { Text(font.name) },
                    enabled = !importing,
                )
            }
        }
        OutlinedButton(
            onClick = { picker.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*")) },
            enabled = !importing,
        ) { Text(if (importing) "正在导入字体" else "导入 TTF / OTF") }
    }
}
