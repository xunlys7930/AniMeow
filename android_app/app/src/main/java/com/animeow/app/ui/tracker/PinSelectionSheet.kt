package com.animeow.app.ui.tracker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.isActiveForPinFilter
import com.animeow.app.data.local.isUnfinishedForPinFilter
import com.animeow.app.ui.components.AniMeowCoverImage
import com.animeow.app.ui.components.StableModalBottomSheet

internal const val PIN_UNCLASSIFIED_STATUS = "未分类"

internal data class PinStatusOption(
    val statusKey: String,
    val label: String,
    val animeIds: Set<Long>,
) {
    val count: Int get() = animeIds.size
}

internal fun normalizePinStatusKey(rawStatus: String): String =
    rawStatus.trim().ifEmpty { PIN_UNCLASSIFIED_STATUS }

internal fun buildPinStatusOptions(
    candidates: List<AnimeEntity>,
    statusOrder: List<String> = emptyList(),
): List<PinStatusOption> {
    if (candidates.isEmpty()) return emptyList()
    val grouped = linkedMapOf<String, MutableSet<Long>>()
    for (anime in candidates) {
        val key = normalizePinStatusKey(anime.status)
        grouped.getOrPut(key) { linkedSetOf() }.add(anime.id)
    }
    val orderedKeys = linkedSetOf<String>()
    for (raw in statusOrder) {
        val key = raw.trim()
        if (key.isEmpty() || key == "全部") continue
        if (key in grouped) orderedKeys += key
    }
    for (key in grouped.keys) {
        if (key != PIN_UNCLASSIFIED_STATUS) orderedKeys += key
    }
    if (PIN_UNCLASSIFIED_STATUS in grouped) orderedKeys += PIN_UNCLASSIFIED_STATUS
    return orderedKeys.map { key ->
        PinStatusOption(
            statusKey = key,
            label = key,
            animeIds = grouped.getValue(key),
        )
    }
}

internal fun togglePinStatusSelection(
    currentCheckedIds: Set<Long>,
    option: PinStatusOption,
): Set<Long> = if (option.animeIds.isNotEmpty() && option.animeIds.all { it in currentCheckedIds }) {
    currentCheckedIds - option.animeIds
} else {
    currentCheckedIds + option.animeIds
}

internal enum class PinSelectionPreset(val label: String) {
    UNFINISHED("仅未看完"),
    WATCHING("仅在看"),
    ALL("全部作品"),
}

internal fun applyPinSelectionPreset(
    candidates: List<AnimeEntity>,
    preset: PinSelectionPreset,
): Set<Long> = when (preset) {
    PinSelectionPreset.UNFINISHED ->
        candidates.filter { it.isUnfinishedForPinFilter() }.mapTo(linkedSetOf(), AnimeEntity::id)
    PinSelectionPreset.WATCHING ->
        candidates.filter { it.isActiveForPinFilter() }.mapTo(linkedSetOf(), AnimeEntity::id)
    PinSelectionPreset.ALL ->
        candidates.mapTo(linkedSetOf(), AnimeEntity::id)
}

internal fun defaultPinSelection(candidates: List<AnimeEntity>): Set<Long> {
    if (candidates.isEmpty()) return emptySet()
    val unfinished = applyPinSelectionPreset(candidates, PinSelectionPreset.UNFINISHED)
    if (unfinished.isNotEmpty()) return unfinished
    val unpinned = candidates.filter { it.pinnedAt == null }.mapTo(linkedSetOf(), AnimeEntity::id)
    if (unpinned.isNotEmpty()) return unpinned
    return candidates.mapTo(linkedSetOf(), AnimeEntity::id)
}

internal fun shouldOpenPinSelectionSheet(
    selectedItems: List<LibraryDisplayItem>,
    selectedAnimes: List<AnimeEntity>,
    targetPinned: Boolean,
): Boolean {
    if (!targetPinned || selectedAnimes.isEmpty()) return false
    if (selectedItems.any { it is LibraryDisplayItem.SeriesItem && it.members.size > 1 }) {
        return true
    }
    if (selectedAnimes.size <= 1) return false
    val hasUnfinished = selectedAnimes.any { it.isUnfinishedForPinFilter() }
    val hasCompletedOrDropped = selectedAnimes.any { !it.isUnfinishedForPinFilter() }
    return hasUnfinished && hasCompletedOrDropped
}

private fun pinCandidateSubtitle(
    anime: AnimeEntity,
    seriesName: String?,
): String {
    val progress = if (anime.totalEpisodes > 0) {
        "${anime.watchedEpisodes}/${anime.totalEpisodes}"
    } else if (anime.watchedEpisodes > 0) {
        "已看 ${anime.watchedEpisodes}"
    } else {
        null
    }
    val statusText = anime.status.ifBlank { "未分类" }
    return listOfNotNull(
        seriesName?.takeIf(String::isNotBlank),
        statusText,
        progress,
    ).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PinSelectionSheet(
    candidates: List<AnimeEntity>,
    seriesNames: Map<Long, String> = emptyMap(),
    statusOrder: List<String> = emptyList(),
    title: String = "选择要置顶的作品",
    onConfirmPin: (Set<Long>) -> Unit,
    onUnpinAll: ((Set<Long>) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val unfinishedIds = remember(candidates) { applyPinSelectionPreset(candidates, PinSelectionPreset.UNFINISHED) }
    val allIds = remember(candidates) { applyPinSelectionPreset(candidates, PinSelectionPreset.ALL) }
    val statusOptions = remember(candidates, statusOrder) { buildPinStatusOptions(candidates, statusOrder) }
    val pinnedIds = remember(candidates) {
        candidates.filter { it.pinnedAt != null }.mapTo(linkedSetOf(), AnimeEntity::id)
    }
    var checkedIds by remember(candidates) { mutableStateOf(defaultPinSelection(candidates)) }

    val unfinishedActive = checkedIds == unfinishedIds && unfinishedIds.isNotEmpty()

    StableModalBottomSheet(onDismissRequest = onDismiss, sheetGesturesEnabled = false) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = buildString {
                    append("共 ${candidates.size} 部 · 已选 ${checkedIds.size} 部")
                    if (unfinishedIds.isEmpty()) {
                        append("（所选作品均已看完，可按需手动勾选）")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = unfinishedActive,
                    onClick = { checkedIds = unfinishedIds },
                    label = { Text("${PinSelectionPreset.UNFINISHED.label} (${unfinishedIds.size})") },
                )
                TextButton(
                    onClick = { checkedIds = allIds },
                    enabled = checkedIds != allIds,
                ) {
                    Text("全选 (${allIds.size})")
                }
                TextButton(
                    onClick = { checkedIds = emptySet() },
                    enabled = checkedIds.isNotEmpty(),
                ) {
                    Text("清空")
                }
            }

            if (statusOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "按状态筛选（可多选）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        statusOptions.forEach { option ->
                            val selectedCount = option.animeIds.count { it in checkedIds }
                            val allOptionSelected = option.count > 0 && selectedCount == option.count
                            val chipLabel = if (selectedCount in 1 until option.count) {
                                "${option.label} ($selectedCount/${option.count})"
                            } else {
                                "${option.label} (${option.count})"
                            }
                            FilterChip(
                                selected = allOptionSelected,
                                onClick = { checkedIds = togglePinStatusSelection(checkedIds, option) },
                                label = { Text(chipLabel) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(candidates, key = AnimeEntity::id) { anime ->
                    val checked = anime.id in checkedIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(
                                role = Role.Checkbox,
                                onClickLabel = if (checked) "取消勾选《${anime.title}》" else "勾选《${anime.title}》",
                                onClick = {
                                    checkedIds = if (checked) checkedIds - anime.id else checkedIds + anime.id
                                },
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                        )
                        AniMeowCoverImage(
                            model = anime.coverUrl,
                            contentDescription = anime.title,
                            modifier = Modifier
                                .size(width = 40.dp, height = 54.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            placeholderTitle = anime.title,
                            subjectType = anime.subjectType,
                            contentScale = ContentScale.Crop,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = anime.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = pinCandidateSubtitle(anime, anime.seriesId?.let(seriesNames::get)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (anime.pinnedAt != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = "已置顶",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onUnpinAll != null && pinnedIds.isNotEmpty()) {
                    TextButton(onClick = { onUnpinAll(pinnedIds) }) {
                        Text("取消全部置顶")
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
                Spacer(Modifier.width(4.dp))
                Button(
                    onClick = { onConfirmPin(checkedIds) },
                    enabled = checkedIds.isNotEmpty(),
                ) {
                    Text("置顶已选（${checkedIds.size} 部）")
                }
            }
        }
    }
}
