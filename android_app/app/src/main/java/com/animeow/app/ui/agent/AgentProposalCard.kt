package com.animeow.app.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentProposalEntity
import com.animeow.app.data.agent.model.ProposalAction
import com.animeow.app.data.agent.model.ProposalItem
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.parseAppliedIndices
import com.animeow.app.data.agent.runtime.stripDisallowedEmojis
import com.animeow.app.ui.icons.AgentIcons

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentProposalCard(
    proposal: AgentProposalEntity,
    busy: Boolean,
    onApply: (proposalId: String, selectedIndices: Set<Int>) -> Unit,
    onReject: (proposalId: String) -> Unit,
    onRevert: (proposalId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = ProposalStatus.fromWire(proposal.status)
    val items = remember(proposal.itemsJson) {
        runCatching { ProposalItem.listFromJsonString(proposal.itemsJson) }.getOrDefault(emptyList())
    }
    val appliedIndices = remember(proposal.appliedIndicesJson) {
        parseAppliedIndices(proposal.appliedIndicesJson).toSet()
    }
    var selectedIndices by remember(proposal.id, proposal.itemsJson) {
        mutableStateOf(items.map { it.index }.toSet())
    }
    var visibleCount by remember(proposal.id, items.size) { mutableIntStateOf(12) }
    var appliedCount by remember(proposal.id) { mutableIntStateOf(3) }
    var skippedCount by remember(proposal.id) { mutableIntStateOf(12) }
    var showUnselected by remember(proposal.id) { mutableStateOf(false) }

    val colors = MaterialTheme.colorScheme
    val appliedColor = if (colors.surface.luminance() < 0.25f) Color(0xFF7BD6A5) else Color(0xFF236647)
    val stripe = when (status) {
        ProposalStatus.PENDING -> colors.primary
        ProposalStatus.APPLIED, ProposalStatus.PARTIALLY_APPLIED -> appliedColor
        ProposalStatus.FAILED -> colors.error
        ProposalStatus.REJECTED, ProposalStatus.REVERTED, ProposalStatus.EXPIRED -> colors.onSurfaceVariant
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow,
        border = BorderStroke(0.75.dp, agentVisualTokens().edge),
    ) {
        ProposalAccent(stripe) {
            Column(
                modifier = Modifier.padding(start = 15.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(painterResource(AgentIcons.ProposalDiff), null, Modifier.size(18.dp), tint = stripe)
                    Text(
                        text = stripDisallowedEmojis(proposal.title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = CircleShape,
                        color = when (status) {
                            ProposalStatus.PENDING -> MaterialTheme.colorScheme.primaryContainer
                            ProposalStatus.APPLIED, ProposalStatus.PARTIALLY_APPLIED -> MaterialTheme.colorScheme.secondaryContainer
                            ProposalStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    ) {
                        Text(
                            text = status.displayLabel,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }

                when (status) {
                    ProposalStatus.PENDING -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已选 ${selectedIndices.size} / ${items.size} 项",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    selectedIndices = if (selectedIndices.size == items.size) {
                                        emptySet()
                                    } else {
                                        items.map { it.index }.toSet()
                                    }
                                },
                            ) {
                                Text(if (selectedIndices.size == items.size) "取消全选" else "全选")
                            }
                        }

                        val hiddenSelected = items.drop(visibleCount).count { it.index in selectedIndices }
                        if (hiddenSelected > 0) {
                            Text("确认时也会写入折叠的 $hiddenSelected 项，可展开核对或取消全选。", style = MaterialTheme.typography.bodySmall)
                        }
                        items.take(visibleCount).forEach { item ->
                            val checked = item.index in selectedIndices
                            val toggle: (Boolean) -> Unit = { next ->
                                selectedIndices = if (next) selectedIndices + item.index else selectedIndices - item.index
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = colors.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().toggleable(checked, enabled = !busy, role = Role.Checkbox, onValueChange = toggle),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                                    ProposalItemText(item, Modifier.weight(1f))
                                }
                            }
                        }

                        if (items.size > 12) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (visibleCount < items.size) {
                                    val remaining = items.size - visibleCount
                                    TextButton(onClick = { visibleCount = (visibleCount + 20).coerceAtMost(items.size) }) {
                                        Text("展开更多（剩余 $remaining 项）")
                                    }
                                    if (items.size <= 80) {
                                        TextButton(onClick = { visibleCount = items.size }) {
                                            Text("展开全部")
                                        }
                                    }
                                }
                                if (visibleCount > 12) {
                                    TextButton(onClick = { visibleCount = 12 }) {
                                        Text("收起列表")
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                enabled = !busy && selectedIndices.isNotEmpty(),
                                onClick = { onApply(proposal.id, selectedIndices) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("确认写入（${selectedIndices.size} 项）")
                            }
                            OutlinedButton(
                                enabled = !busy,
                                onClick = { onReject(proposal.id) },
                            ) {
                                Text("放弃")
                            }
                        }
                    }

                    ProposalStatus.APPLIED, ProposalStatus.PARTIALLY_APPLIED -> {
                        val appliedItems = items.filter { it.index in appliedIndices }
                        val skippedItems = items.filter { it.index !in appliedIndices }
                        Text(
                            text = if (skippedItems.isEmpty()) {
                                "已执行全部 ${appliedItems.size} 项修改"
                            } else {
                                "已执行 ${appliedItems.size} 项，未勾选 ${skippedItems.size} 项"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        appliedItems.take(appliedCount).forEach { item -> ProposalItemText(item) }
                        if (appliedItems.size > 3) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (appliedCount < appliedItems.size) {
                                    TextButton(onClick = { appliedCount = (appliedCount + 20).coerceAtMost(appliedItems.size) }) {
                                        Text("查看其余（${appliedItems.size - appliedCount} 项）")
                                    }
                                    if (appliedItems.size <= 80) {
                                        TextButton(onClick = { appliedCount = appliedItems.size }) { Text("展开全部") }
                                    }
                                }
                                if (appliedCount > 3) {
                                    TextButton(onClick = { appliedCount = 3 }) { Text("收起明细") }
                                }
                            }
                        }
                        if (skippedItems.isNotEmpty()) {
                            TextButton(onClick = { showUnselected = !showUnselected }) {
                                Text(if (showUnselected) "收起未勾选项目" else "查看未勾选的 ${skippedItems.size} 项")
                            }
                            if (showUnselected) {
                                skippedItems.take(skippedCount).forEach { item -> ProposalItemText(item) }
                                if (skippedCount < skippedItems.size) {
                                    TextButton(onClick = { skippedCount = (skippedCount + 20).coerceAtMost(skippedItems.size) }) {
                                        Text("继续查看未勾选项目")
                                    }
                                }
                            }
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { onRevert(proposal.id) },
                        ) {
                            Text("一键撤销本次修改")
                        }
                    }

                    ProposalStatus.FAILED -> {
                        Surface(shape = MaterialTheme.shapes.small, color = colors.errorContainer) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("本次写入 0 项，原记录未受影响。", style = MaterialTheme.typography.bodySmall)
                                proposal.conflictDetail?.takeIf(String::isNotBlank)?.let {
                                    Text(stripDisallowedEmojis(it), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    ProposalStatus.REVERTED, ProposalStatus.REJECTED, ProposalStatus.EXPIRED -> {
                        Text(
                            text = when (status) {
                                ProposalStatus.REVERTED -> "已撤销本次修改并还原原记录。"
                                ProposalStatus.REJECTED -> "已放弃执行此方案。"
                                ProposalStatus.EXPIRED -> "藏品库已恢复或变更，此旧方案已自动过期，请让助手重新核对。"
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProposalAccent(color: Color, content: @Composable BoxScope.() -> Unit) {
    Box {
        content()
        Box(Modifier.matchParentSize().drawBehind {
            drawRect(color, size = Size(3.5.dp.toPx(), size.height))
        })
    }
}

@Composable
private fun ProposalItemText(item: ProposalItem, modifier: Modifier = Modifier) {
    val kind = when (val action = item.action) {
        is ProposalAction.UpdateWork -> action.ref.kind
        is ProposalAction.AddWork -> action.kind
        is ProposalAction.MergeDuplicateAnimes -> action.kind
        else -> null
    }
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stripDisallowedEmojis(item.displayTitle), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            kind?.let {
                Surface(color = colors.primaryContainer, shape = CircleShape) {
                    Text(it.displayLabel, Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val summary = stripDisallowedEmojis(item.diffSummary)
        val styled = buildAnnotatedString {
            summary.split('；').forEachIndexed { index, change ->
                if (index > 0) append("；")
                append(change.substringBefore('→'))
                if ('→' in change) {
                    withStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)) {
                        append("→")
                        append(change.substringAfter('→'))
                    }
                }
            }
        }
        Text(styled, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}
