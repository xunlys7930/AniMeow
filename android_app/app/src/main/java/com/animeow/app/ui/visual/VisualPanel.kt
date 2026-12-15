package com.animeow.app.ui.visual

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.components.motionAnimateContentSize
import com.animeow.app.ui.components.motionFadeThroughSpec
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.theme.LocalMotionLevel

@Composable
internal fun VisualPanel(editor: VisualController, history: History) {
    val d = history.current
    val t = d.tracker
    val part = editor.selected
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val visibleOverlaps = editor.visibleOverlaps
    val motionLevel = LocalMotionLevel.current
    val isScrubbing = editor.isScrubbing
    val effectivePanelAlpha = if (isScrubbing) 1f else editor.panelOpacity.surfaceAlpha

    fun fixFirstOverlap() {
        val issue = visibleOverlaps.firstOrNull() ?: return
        val key = issue.primary.styleKey ?: return
        if (issue.kind == OverlapKind.CRAMPED) {
            val style = d.styleByKey(key, editor.styleScope)
            history.change(
                d.styledByKey(
                    key,
                    editor.styleScope,
                    style.copy(widthDp = 0, heightDp = 0, scale = style.scale.coerceAtLeast(100)),
                ),
            )
            return
        }
        val scopeKey = editor.activeOffsetScope
        val current = Positions(scopeKey, t.visualOffsets).get(key)
        val next = computeAvoidanceOffset(issue, current, density, editor.snap)
        if (next != current) {
            history.change(d.moveByKey(key, next.first, next.second, scopeKey, editor.all))
        }
    }

    fun stepSheetMode(grow: Boolean) {
        editor.sheetMode = when (editor.sheetMode) {
            VisualSheetMode.MINI -> if (grow) VisualSheetMode.COMPACT else VisualSheetMode.MINI
            VisualSheetMode.COMPACT -> if (grow) VisualSheetMode.EXPANDED else VisualSheetMode.MINI
            VisualSheetMode.EXPANDED -> if (grow) VisualSheetMode.EXPANDED else VisualSheetMode.COMPACT
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = effectivePanelAlpha),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isScrubbing) 0.65f else 0.55f),
        ),
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .motionAnimateContentSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (editor.busy) {
                Text("正在保存设置…", style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }

            if (!isScrubbing) {
                var dragAccumulator by remember { mutableFloatStateOf(0f) }
                val dragThresholdPx = 28f * density
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(editor.top) {
                            detectVerticalDragGestures(
                                onDragStart = { dragAccumulator = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    dragAccumulator += dragAmount
                                    val towardExpand = if (editor.top) dragAccumulator > dragThresholdPx else dragAccumulator < -dragThresholdPx
                                    val towardCollapse = if (editor.top) dragAccumulator < -dragThresholdPx else dragAccumulator > dragThresholdPx
                                    if (towardExpand) {
                                        stepSheetMode(grow = true)
                                        dragAccumulator = 0f
                                    } else if (towardCollapse) {
                                        stepSheetMode(grow = false)
                                        dragAccumulator = 0f
                                    }
                                },
                            )
                        }
                        .clickable {
                            editor.sheetMode = if (editor.isSheetOpen) VisualSheetMode.MINI else VisualSheetMode.COMPACT
                        }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        Text(
                            text = part.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }

                    if (part != Part.PAGE) {
                        TextButton(
                            onClick = { editor.select(part.parent) },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("上级", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    if (part.supportsFocusOn(editor.page)) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    if (!editor.enterFocusMode()) {
                                        Toast.makeText(context, "当前画面无可放大的目标元素", Toast.LENGTH_SHORT).show()
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AppIcon(AppIcons.Crop, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text(
                                    text = "精修",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else if (part != Part.PAGE && part != Part.MODULES) {
                        FilledTonalButton(
                            onClick = {
                                editor.activeTab = VisualPanelTab.COMPONENT
                                editor.sheetMode = VisualSheetMode.COMPACT
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("调整模块布局", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    IconButton(
                        onClick = { editor.top = !editor.top },
                        modifier = Modifier.size(48.dp),
                    ) {
                        AppIcon(
                            if (editor.top) AppIcons.Down else AppIcons.Up,
                            contentDescription = if (editor.top) "移到底部" else "移到顶部",
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            editor.sheetMode = when (editor.sheetMode) {
                                VisualSheetMode.MINI -> VisualSheetMode.COMPACT
                                VisualSheetMode.COMPACT, VisualSheetMode.EXPANDED -> VisualSheetMode.MINI
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        AppIcon(
                            if (editor.isSheetOpen) AppIcons.Expand else AppIcons.Collapse,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (editor.isSheetOpen) "收起" else "展开",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                if (visibleOverlaps.isNotEmpty()) {
                    OverlapBanner(
                        issues = visibleOverlaps,
                        compact = !editor.isSheetOpen,
                        onFix = ::fixFirstOverlap,
                        onKeep = { editor.ignoreCurrentOverlaps() },
                        onExpand = { editor.sheetMode = VisualSheetMode.COMPACT },
                    )
                }

                if (!editor.isSheetOpen) {
                    return@Column
                }

                Text(
                    text = VisualCapabilities.describeScope(
                        page = editor.page,
                        part = part,
                        isLocalScope = editor.local,
                        subject = editor.activeSubjectScope,
                        tab = editor.activeTab,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                VisualTabBar(
                    activeTab = editor.activeTab,
                    onSelectTab = { tab ->
                        editor.activeTab = tab
                        if (tab == VisualPanelTab.FINE_TUNE && editor.selected.styleKey == null) {
                            val firstStylable = editor.page.parts(editor.hasNavBar).firstOrNull { it.isStylable }
                            if (firstStylable != null) editor.select(firstStylable)
                        }
                    },
                )
            }

            if (!editor.isSheetOpen) {
                return@Column
            }

            val containerHeightDp = with(LocalDensity.current) {
                LocalWindowInfo.current.containerSize.height.toDp()
            }
            val maxPanelHeight = if (isScrubbing) {
                136.dp
            } else {
                when (editor.sheetMode) {
                    VisualSheetMode.EXPANDED -> (containerHeightDp * 0.44f).coerceIn(280.dp, 400.dp)
                    VisualSheetMode.COMPACT, VisualSheetMode.MINI -> (containerHeightDp * 0.28f).coerceIn(190.dp, 260.dp)
                }
            }

            AnimatedContent(
                targetState = editor.activeTab,
                transitionSpec = { motionFadeThroughSpec(motionLevel) },
                label = "visual_panel_tab",
            ) { tab ->
                VisualScrollablePane(maxHeight = maxPanelHeight) {
                    when (tab) {
                        VisualPanelTab.LAYOUT -> PageControls(editor, history)
                        VisualPanelTab.COMPONENT -> ComponentControls(editor, history)
                        VisualPanelTab.FINE_TUNE -> FineTuneControls(editor, history)
                    }
                }
            }
        }
    }
}

@Composable
private fun VisualTabBar(
    activeTab: VisualPanelTab,
    onSelectTab: (VisualPanelTab) -> Unit,
) {
    val nonScrubAlpha = visualNonScrubAlpha()
    val cardAlpha = LocalVisualCardAlpha.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = (cardAlpha + 0.14f).coerceAtMost(0.95f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = nonScrubAlpha },
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            VisualPanelTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Surface(
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0f)
                    },
                    contentColor = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelectTab(tab) },
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlapBanner(
    issues: List<OverlapIssue>,
    compact: Boolean,
    onFix: () -> Unit,
    onKeep: () -> Unit,
    onExpand: () -> Unit,
) {
    val first = issues.first()
    val suffix = if (issues.size > 1) " 等 ${issues.size} 处" else ""
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = first.summary() + suffix,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            if (compact) {
                TextButton(onClick = onExpand, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("查看")
                }
            }
            TextButton(onClick = onFix, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (first.kind == OverlapKind.CRAMPED) "还原" else "避让")
            }
            TextButton(onClick = onKeep, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("本轮忽略")
            }
        }
    }
}
