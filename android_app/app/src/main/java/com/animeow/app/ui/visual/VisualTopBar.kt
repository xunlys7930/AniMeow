package com.animeow.app.ui.visual

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.IconGlyph

internal val VISUAL_SWITCHABLE_PAGES = listOf(
    VisualPage.TRACKER,
    VisualPage.SERIES_SHELF,
    VisualPage.GAME,
    VisualPage.AUDIO,
    VisualPage.DISCOVERY,
    VisualPage.CALENDAR,
    VisualPage.STATISTICS,
    VisualPage.CHARACTER,
    VisualPage.COMMUNITY,
    VisualPage.PROFILE,
)

private fun VisualPage.iconGlyph(): IconGlyph = when (this) {
    VisualPage.TRACKER -> AppIcons.Tracker
    VisualPage.SERIES_DETAIL, VisualPage.SERIES_SHELF -> AppIcons.Collection
    VisualPage.GAME -> AppIcons.Play
    VisualPage.AUDIO -> AppIcons.Bookmark
    VisualPage.DETAIL -> AppIcons.Book
    VisualPage.CALENDAR -> AppIcons.Calendar
    VisualPage.STATISTICS -> AppIcons.Statistics
    VisualPage.CHARACTER -> AppIcons.Group
    VisualPage.COMMUNITY -> AppIcons.Community
    VisualPage.DISCOVERY -> AppIcons.Discover
    VisualPage.PROFILE -> AppIcons.Profile
    VisualPage.READER -> AppIcons.Book
}

@Composable
internal fun VisualTopBar(
    editor: VisualController,
    history: History,
    onSave: () -> Unit,
    onRequestClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPagePicker by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    val previewScope = rememberCoroutineScope()

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
        ),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        if (editor.browseMode) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppIcon(
                    AppIcons.Touch,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "浏览页面中 · 可正常点击进入详情",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = { editor.browseMode = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("回到编辑")
                }
                Button(
                    onClick = onSave,
                    enabled = !editor.busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("保存")
                }
            }
        } else {
            Column(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onRequestClose,
                        enabled = !editor.busy,
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(AppIcons.Close, contentDescription = "关闭实景编辑")
                    }

                    if (editor.onNavigatePage != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(
                                    enabled = !editor.busy,
                                    role = Role.Button,
                                    onClickLabel = "切换预览页面",
                                ) { showPagePicker = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = editor.page.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                AppIcon(
                                    AppIcons.Expand,
                                    contentDescription = "切换页面",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            text = editor.page.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                        )
                    }

                    Button(
                        onClick = onSave,
                        enabled = !editor.busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text("保存")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    // 固定占位：撤销
                    IconButton(
                        onClick = history::undo,
                        enabled = history.canUndo && !editor.busy,
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(AppIcons.Undo, contentDescription = "撤销", modifier = Modifier.size(18.dp))
                    }

                    // 固定占位：重做（常驻不隐藏，不可用时置灰，避免按钮漂移）
                    IconButton(
                        onClick = history::redo,
                        enabled = history.canRedo && !editor.busy,
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(
                            AppIcons.Undo,
                            contentDescription = "重做",
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer { scaleX = -1f },
                        )
                    }

                    // 预览按钮：短按切换预览，按住超过 200ms 实时纯预览并在松手时原位恢复
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .semantics {
                                contentDescription = "预览页面效果，短按切换或按住预览"
                                onClick(label = "切换纯预览") {
                                    if (!editor.busy) editor.preview = !editor.preview
                                    true
                                }
                            }
                            .pointerInput(editor.busy) {
                                if (editor.busy) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var heldPreview = false
                                    val holdJob = previewScope.launch {
                                        delay(200)
                                        heldPreview = true
                                        editor.preview = true
                                    }
                                    try {
                                        do {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                        } while (true)
                                    } finally {
                                        holdJob.cancel()
                                        if (heldPreview) {
                                            editor.preview = false
                                        } else {
                                            editor.preview = !editor.preview
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        AppIcon(AppIcons.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                    }

                    Spacer(Modifier.weight(1f))

                    // 更多次级菜单：浏览模式与界面透明度偏好
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            enabled = !editor.busy,
                            modifier = Modifier.size(48.dp),
                        ) {
                            AppIcon(AppIcons.MoreVertical, contentDescription = "更多编辑选项", modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("进入浏览模式（可点击跳转）") },
                                onClick = {
                                    showMoreMenu = false
                                    editor.browseMode = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("切换面板透明偏好（当前：${editor.panelOpacity.label}）") },
                                onClick = {
                                    editor.panelOpacity = editor.panelOpacity.next()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPagePicker) {
        VisualPagePickerSheet(
            current = editor.page,
            onSelect = { target ->
                showPagePicker = false
                if (target != editor.page) {
                    editor.onNavigatePage?.invoke(target)
                }
            },
            onDismiss = { showPagePicker = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VisualPagePickerSheet(
    current: VisualPage,
    onSelect: (VisualPage) -> Unit,
    onDismiss: () -> Unit,
) {
    StableModalBottomSheet(onDismissRequest = onDismiss, sheetGesturesEnabled = false) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "切换预览页面",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(VISUAL_SWITCHABLE_PAGES, key = VisualPage::name) { page ->
                    val selected = page == current
                    Surface(
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelect(page) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(
                                page.iconGlyph(),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = page.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Text(
                text = "需要编辑合集详情或作品详情时，可先点顶部“浏览”进入目标页面后再切回编辑。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun VisualDiscardChangesDialog(
    onContinueEdit: () -> Unit,
    onDiscard: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onContinueEdit,
        title = { Text("放弃未保存的外观调整？") },
        text = { Text("当前页面有尚未保存的样式更改，离开后将不会应用。") },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text("放弃并退出")
            }
        },
        dismissButton = {
            Button(onClick = onContinueEdit) {
                Text("继续编辑")
            }
        },
    )
}
