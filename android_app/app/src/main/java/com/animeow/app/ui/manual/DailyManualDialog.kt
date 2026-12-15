package com.animeow.app.ui.manual

import android.widget.Toast
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import com.animeow.app.data.preferences.ManualDisplayMode
import com.animeow.app.data.preferences.UserManualPreferences
import com.animeow.app.data.preferences.modeOn
import com.animeow.app.ui.calendar.rememberLocalCalendarDay
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Build the same catalog as the manual only when a prompt is actually due.
private val tipsByTitle by lazy { dailyTips().associateBy(ManualEntry::title) }

internal fun com.animeow.app.ui.visual.VisualController.allowsHomePrompts(selecting: Boolean, typing: Boolean) =
    !requested && history == null && !selecting && !typing

// A pending date check also blocks the support prompt, even if DataStore is slow.
@Composable
internal fun dailyManualPromptPending(eligible: Boolean, onOpenManual: (String) -> Unit): Boolean {
    val context = LocalContext.current
    val preferences = remember { UserManualPreferences(context) }
    var topic by rememberSaveable { mutableStateOf<String?>(null) }
    var checked by remember { mutableStateOf(false) }
    if (!checked && eligible && LocalWindowInfo.current.isWindowFocused) {
        LaunchedEffect(Unit) {
            val restored = topic
            topic = runCatchingCancellable {
                withContext(Dispatchers.Default) {
                    preferences.claimDailyTip(restored) { tipsByTitle.keys.toList() }
                }
            }.getOrNull()
            checked = true
        }
    }
    val tip = if (checked && eligible) topic?.let(tipsByTitle::get) else null
    if (tip != null) {
        DailyManualDialog(
            tip = tip,
            onMode = preferences::setDisplayMode,
            onOpenManual = { topic = null; onOpenManual(tip.title) },
            onDismiss = { topic = null },
        )
    }
    return !checked || tip != null
}

@Composable
internal fun DailyManualDialog(
    tip: ManualEntry,
    onMode: suspend (ManualDisplayMode) -> Unit,
    onOpenManual: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    TipDialog(
        title = "每日小贴士",
        onDismiss = onDismiss,
        onMode = onMode,
        onSaved = { mode ->
            if (mode == ManualDisplayMode.NEVER) {
                Toast.makeText(context, "已关闭每日提示，可在用户使用手册中重新开启", Toast.LENGTH_SHORT).show()
            }
        },
    ) { saving, save ->
        Text(tip.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(tip.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AppIcons.Location, contentDescription = null)
                Text(tip.location, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Button(onClick = onOpenManual, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
            Text("查看手册")
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { save(ManualDisplayMode.NEVER) },
                enabled = !saving,
                modifier = Modifier.weight(1f),
            ) { Text("永不显示") }
            TextButton(
                onClick = { save(ManualDisplayMode.SKIP_TODAY) },
                enabled = !saving,
                modifier = Modifier.weight(1f),
            ) { Text("今日不显示") }
        }
    }
}

@Composable
internal fun ManualTipSettings(preferences: UserManualPreferences, onDismiss: () -> Unit) {
    val settings by preferences.settings.collectAsState(initial = null)
    val today = rememberLocalCalendarDay().today
    val current = settings?.modeOn(today)
    var choice by rememberSaveable(today.toString()) { mutableStateOf<ManualDisplayMode?>(null) }
    TipDialog("每日提示", onDismiss, preferences::setDisplayMode) { saving, save ->
        Text("每天首次打开 App 时，显示一条功能小贴士。今日不显示会在次日自动恢复。")
        Column(Modifier.selectableGroup()) {
            listOf(
                ManualDisplayMode.DAILY to "每日显示",
                ManualDisplayMode.SKIP_TODAY to "今日不显示",
                ManualDisplayMode.NEVER to "永不显示",
            ).forEach { (mode, label) ->
                val selected = (choice ?: current) == mode
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected, enabled = !saving && current != null, role = Role.RadioButton, onClick = { choice = mode },
                    ).heightIn(min = 48.dp).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }
        }
        Button(
            onClick = { choice?.let(save) ?: onDismiss() },
            enabled = !saving && current != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("完成") }
    }
}

@Composable
private fun TipDialog(
    title: String,
    onDismiss: () -> Unit,
    onMode: suspend (ManualDisplayMode) -> Unit,
    onSaved: (ManualDisplayMode) -> Unit = {},
    content: @Composable (saving: Boolean, save: (ManualDisplayMode) -> Unit) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = { if (!saving) onDismiss() }) {
        val fullMotion = LocalMotionLevel.current == MotionLevel.FULL
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val original = remember(window) { window?.attributes?.windowAnimations }
        SideEffect {
            if (window != null && original != null) {
                val target = if (fullMotion) original else 0
                if (window.attributes.windowAnimations != target) window.setWindowAnimations(target)
            }
        }
        val stretch = if (fullMotion) LocalOverscrollFactory.current else null
        CompositionLocalProvider(LocalOverscrollFactory provides stretch) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                // Keep every action reachable at large font scales and in short landscape windows.
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(AppIcons.Idea, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    }
                    content(saving) { mode ->
                        if (!saving) {
                            saving = true
                            failed = false
                            scope.launch {
                                runCatchingCancellable { onMode(mode) }
                                    .onSuccess { onDismiss(); onSaved(mode) }
                                    .onFailure { failed = true }
                                saving = false
                            }
                        }
                    }
                    if (failed) Text(
                        "没能保存选择，请重试。",
                        Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
