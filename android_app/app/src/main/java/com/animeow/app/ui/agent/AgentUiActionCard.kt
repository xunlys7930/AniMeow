package com.animeow.app.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentUiActionEntity
import com.animeow.app.data.agent.runtime.stripDisallowedEmojis
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons

@Composable
internal fun AgentUiActionCard(
    action: AgentUiActionEntity,
    busy: Boolean,
    onRevertSettings: (actionId: String) -> Unit,
    onTriggerAction: (AgentUiActionEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val settings = action.actionType == "update_settings"
    val filtering = action.actionType == "apply_filter"
    val destination = action.actionType == "navigate"
    val buttonLabel = when {
        action.reverted -> null
        settings && !action.revertPayloadJson.isNullOrBlank() -> "撤销"
        filtering -> "应用筛选"
        destination -> "立即前往"
        else -> null
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow,
        border = BorderStroke(0.75.dp, agentVisualTokens().edge),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(34.dp).background(
                    if (action.reverted) colors.surfaceContainer else colors.primaryContainer,
                    CircleShape,
                ),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(
                    when {
                        settings -> AppIcons.Tune
                        filtering -> AppIcons.Filter
                        else -> AppIcons.OpenExternal
                    },
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stripDisallowedEmojis(action.label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                val summary = when {
                    action.reverted -> "已还原原设置"
                    action.detailSummary.isNotBlank() -> stripDisallowedEmojis(action.detailSummary)
                    settings -> "已应用设置"
                    filtering -> "筛选指令"
                    else -> "页面跳转"
                }
                Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            buttonLabel?.let {
                OutlinedButton(
                    enabled = !busy,
                    onClick = { if (settings) onRevertSettings(action.id) else onTriggerAction(action) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) { Text(it, maxLines = 1) }
            }
        }
    }
}
