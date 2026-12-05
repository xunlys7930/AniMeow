package com.animeow.app.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon as VectorIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentRunLogEntity
import com.animeow.app.data.agent.llm.AgentVisualStyle
import com.animeow.app.data.agent.llm.WebSourceCitation
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.MessageVariant
import com.animeow.app.ui.icons.AgentIcons
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun AgentMessageBubble(
    message: AgentMessageEntity,
    assistantDisplayName: String,
    assistantAvatarUri: String?,
    runLog: AgentRunLogEntity?,
    isRoleplay: Boolean,
    roleplayThreeTrack: Boolean,
    showTurnUsage: Boolean,
    showRegenerate: Boolean,
    canEditUserMessage: Boolean,
    onEditUserMessage: () -> Unit,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onSwitchVariant: (Int) -> Unit,
    onForkFromHere: () -> Unit,
    onOpenCitationUrl: (String) -> Unit,
) {
    val isUser = AgentMessageRole.fromWire(message.role) == AgentMessageRole.USER
    val variants = remember(message.id, message.variantsJson, message.content) {
        MessageVariant.variantsFromEntity(message)
    }
    val citations = remember(message.id, message.webCitationsJson) {
        WebSourceCitation.listFromJsonString(message.webCitationsJson)
    }

    val tokens = agentVisualTokens()
    if (isUser) {
        var showActions by remember(message.id) { mutableStateOf(false) }
        val bubbleWidth = minOf(310.dp, (LocalConfiguration.current.screenWidthDp * 0.82f).dp)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Box {
                val shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
                Surface(
                    shape = shape,
                    color = tokens.userBubble,
                    modifier = Modifier.widthIn(max = bubbleWidth).clip(shape).combinedClickable(
                        onClickLabel = "消息操作",
                        onClick = { showActions = true },
                        onLongClickLabel = "消息操作",
                        onLongClick = { showActions = true },
                    ).semantics {
                        customActions = buildList {
                            if (canEditUserMessage) add(CustomAccessibilityAction("编辑后重发") {
                                onEditUserMessage()
                                true
                            })
                            add(CustomAccessibilityAction("复制消息") {
                                onCopy()
                                true
                            })
                            add(CustomAccessibilityAction("从此处分叉") {
                                onForkFromHere()
                                true
                            })
                        }
                    },
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                    DropdownMenuItem(
                        text = { Text("编辑") },
                        leadingIcon = { Icon(AppIcons.Edit, null) },
                        enabled = canEditUserMessage,
                        onClick = {
                            showActions = false
                            onEditUserMessage()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("复制") },
                        leadingIcon = { Icon(AppIcons.Copy, null) },
                        onClick = {
                            showActions = false
                            onCopy()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("从此处分叉") },
                        leadingIcon = { VectorIcon(painterResource(AgentIcons.BranchFork), null) },
                        onClick = {
                            showActions = false
                            onForkFromHere()
                        },
                    )
                }
            }
        }
        return
    }

    val framed = isRoleplay || tokens.style != AgentVisualStyle.INK_STUDIO
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            AssistantAvatarBadge(
                name = assistantDisplayName,
                avatarUri = assistantAvatarUri,
            )
            Text(
                text = assistantDisplayName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (message.stopped) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text("已停止", Modifier.padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
            val runTotalTokens = if (runLog != null) runLog.promptTokens + runLog.completionTokens else 0
            if (showTurnUsage && runLog != null && runTotalTokens > 0) {
                val cachePct = if (runLog.promptTokens > 0) {
                    ((runLog.cachedPromptTokens * 100) / runLog.promptTokens).coerceIn(0, 100)
                } else {
                    0
                }
                val statsText = if (cachePct > 0) {
                    "${formatCompactTokens(runTotalTokens)} · 缓存 ${cachePct}%"
                } else {
                    formatCompactTokens(runTotalTokens)
                }
                Text(
                    text = statsText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (framed) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent,
            modifier = Modifier.fillMaxWidth(),
            border = if (framed) BorderStroke(0.75.dp, tokens.edge) else null,
        ) {
            Column(
                modifier = Modifier.padding(if (framed) 14.dp else 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                message.reasoningContent?.takeIf(String::isNotBlank)?.let { AgentReasoningPanel(it) }

                SelectionContainer {
                    AgentMarkdownContent(
                        markdown = message.content,
                        roleplayStyle = isRoleplay,
                        roleplayThreeTrack = roleplayThreeTrack,
                    )
                }

                if (citations.isNotEmpty()) AgentCitationPanel(citations, onOpenCitationUrl)

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (variants.size > 1) {
                        val idx = message.activeBranchIndex.coerceIn(0, variants.lastIndex)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AgentMessageAction(AgentIcons.Previous, "上一版回复", idx > 0) { onSwitchVariant(idx - 1) }
                            Text(
                                text = "${idx + 1} / ${variants.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            AgentMessageAction(AgentIcons.Next, "下一版回复", idx < variants.lastIndex) { onSwitchVariant(idx + 1) }
                        }
                    }
                    IconButton(onClick = onCopy) { Icon(AppIcons.Copy, "复制", modifier = Modifier.size(18.dp)) }
                    AgentMessageAction(AgentIcons.BranchFork, "从此处分叉", onClick = onForkFromHere)
                    if (showRegenerate) {
                        AgentMessageAction(AgentIcons.Regenerate, "重新生成", onClick = onRegenerate)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentMessageAction(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        VectorIcon(painterResource(icon), label, Modifier.size(18.dp))
    }
}

private fun formatCompactTokens(tokens: Int): String = when {
    tokens >= 10_000 -> "${tokens / 1000}K"
    tokens >= 1_000 -> String.format("%.1fK", tokens / 1000f)
    else -> "${tokens}"
}
