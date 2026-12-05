package com.animeow.app.ui.agent

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.model.AgentPersona
import com.animeow.app.data.agent.runtime.GeneratedPersonaCardDraft
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.data.agent.runtime.extractPrimaryCharacterName
import com.animeow.app.data.local.CharacterListItem
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentPersonaSheet(
    builtinPersona: AgentPersona,
    customPersonas: List<AgentPersonaEntity>,
    activeCustomPersonaId: String?,
    characters: List<CharacterListItem>,
    onSelectPersona: (personaId: String?, displayName: String, mode: PersonaMode) -> Unit,
    onGenerateDraft: suspend (characterName: String, mode: PersonaMode, extraHint: String) -> Result<GeneratedPersonaCardDraft>,
    onSavePersonaCard: (
        existingId: String?,
        name: String,
        summary: String,
        mode: PersonaMode,
        systemPrompt: String,
        openingLine: String,
        avatarUri: String?,
        linkedCharacterId: Long?,
        linkedWorkKind: String?,
        linkedWorkId: Long?,
        antiSpoilerWorkLock: Boolean,
        allowLibraryRead: Boolean,
    ) -> Unit,
    onDeletePersonaCard: (String) -> Unit,
    onSearchAvatars: suspend (query: String) -> List<Pair<String, String>> = { emptyList() },
    onImportLocalAvatar: suspend (Uri) -> String? = { null },
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showEditor by remember { mutableStateOf(false) }
    var editingCard by remember { mutableStateOf<AgentPersonaEntity?>(null) }
    var modeFilter by remember { mutableStateOf<PersonaMode?>(null) }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("人设与角色卡", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Button(
                    onClick = {
                        editingCard = null
                        showEditor = !showEditor
                    },
                ) {
                    Text(if (showEditor) "返回列表" else "新建 / AI 建卡")
                }
            }

            if (showEditor) {
                PersonaEditorSection(
                    initial = editingCard,
                    characters = characters,
                    onGenerateDraft = onGenerateDraft,
                    onSearchAvatars = onSearchAvatars,
                    onImportLocalAvatar = onImportLocalAvatar,
                    onSave = { name, summary, mode, prompt, opening, avatar, charId, wKind, wId, lock, allowRead ->
                        onSavePersonaCard(
                            editingCard?.id,
                            name,
                            summary,
                            mode,
                            prompt,
                            opening,
                            avatar,
                            charId,
                            wKind,
                            wId,
                            lock,
                            allowRead,
                        )
                        showEditor = false
                    },
                )
            } else {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (activeCustomPersonaId == null) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelectPersona(null, builtinPersona.label, PersonaMode.ASSISTANT)
                            onDismiss()
                        },
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssistantAvatarBadge(builtinPersona.label, null, 44.dp)
                        Column(Modifier.weight(1f)) {
                        Text(
                            text = builtinPersona.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = builtinPersona.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        }
                        if (activeCustomPersonaId == null) Icon(AppIcons.CheckCircle, "已使用默认助手")
                    }
                }

                HorizontalDivider()

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = modeFilter == null,
                        onClick = { modeFilter = null },
                        label = { Text("全部") },
                    )
                    FilterChip(
                        selected = modeFilter == PersonaMode.PURE_ROLEPLAY,
                        onClick = { modeFilter = PersonaMode.PURE_ROLEPLAY },
                        label = { Text(PersonaMode.PURE_ROLEPLAY.displayLabel) },
                    )
                    FilterChip(
                        selected = modeFilter == PersonaMode.ASSISTANT_ROLEPLAY,
                        onClick = { modeFilter = PersonaMode.ASSISTANT_ROLEPLAY },
                        label = { Text(PersonaMode.ASSISTANT_ROLEPLAY.displayLabel) },
                    )
                }

                val filteredPersonas = remember(customPersonas, modeFilter) {
                    if (modeFilter == null) {
                        customPersonas
                    } else {
                        customPersonas.filter { PersonaMode.fromWire(it.mode) == modeFilter }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (filteredPersonas.isEmpty()) {
                        item {
                            Text(
                                text = if (customPersonas.isEmpty()) {
                                    "还没有自定义角色卡。点击右上角「新建 / AI 建卡」即可快速创建纯角色陪伴或角色管库助手。"
                                } else {
                                    "当前分类下暂无角色卡，切换上方筛选试试。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    items(filteredPersonas, key = { it.id }) { card ->
                        val selected = card.id == activeCustomPersonaId
                        val mode = PersonaMode.fromWire(card.mode)
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectPersona(card.id, card.name, mode)
                                    onDismiss()
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (!card.avatarUri.isNullOrBlank()) {
                                    AsyncImage(
                                        model = card.avatarUri,
                                        contentDescription = card.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.secondaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = card.name.trim().take(1).ifEmpty { "角" },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (selected) Icon(AppIcons.Check, "当前角色", Modifier.size(15.dp))
                                        Text(
                                            text = card.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                    ) {
                                        Text(
                                            text = mode.displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = card.summary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                var menu by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { menu = true }) { Icon(AppIcons.MoreVertical, "角色卡操作") }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("编辑") }, onClick = {
                                            menu = false
                                            editingCard = card
                                            showEditor = true
                                        })
                                        DropdownMenuItem(text = { Text("删除") }, onClick = {
                                            menu = false
                                            scope.launch { onDeletePersonaCard(card.id) }
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaEditorSection(
    initial: AgentPersonaEntity?,
    characters: List<CharacterListItem>,
    onGenerateDraft: suspend (characterName: String, mode: PersonaMode, extraHint: String) -> Result<GeneratedPersonaCardDraft>,
    onSearchAvatars: suspend (query: String) -> List<Pair<String, String>>,
    onImportLocalAvatar: suspend (Uri) -> String?,
    onSave: (
        name: String,
        summary: String,
        mode: PersonaMode,
        systemPrompt: String,
        openingLine: String,
        avatarUri: String?,
        linkedCharacterId: Long?,
        linkedWorkKind: String?,
        linkedWorkId: Long?,
        antiSpoilerWorkLock: Boolean,
        allowLibraryRead: Boolean,
    ) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var summary by remember(initial?.id) { mutableStateOf(initial?.summary.orEmpty()) }
    var mode by remember(initial?.id) { mutableStateOf(PersonaMode.fromWire(initial?.mode ?: PersonaMode.PURE_ROLEPLAY.wireValue)) }
    var prompt by remember(initial?.id) { mutableStateOf(initial?.systemPrompt.orEmpty()) }
    var opening by remember(initial?.id) { mutableStateOf(initial?.openingLine.orEmpty()) }
    var avatarUri by remember(initial?.id) { mutableStateOf(initial?.avatarUri) }
    var linkedCharId by remember(initial?.id) { mutableStateOf(initial?.linkedCharacterId) }
    var linkedWorkKind by remember(initial?.id) { mutableStateOf(initial?.linkedWorkKind) }
    var linkedWorkId by remember(initial?.id) { mutableStateOf(initial?.linkedWorkId) }
    var antiSpoilerLock by remember(initial?.id) { mutableStateOf(initial?.antiSpoilerWorkLock ?: true) }
    var allowLibraryRead by remember(initial?.id) { mutableStateOf(initial?.allowLibraryRead ?: false) }
    var extraHint by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var genError by remember { mutableStateOf<String?>(null) }
    var searchingAvatars by remember { mutableStateOf(false) }
    var avatarCandidates by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                onImportLocalAvatar(uri)?.let { imported -> avatarUri = imported }
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                PersonaEditorGroup("角色定位") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = mode == PersonaMode.PURE_ROLEPLAY,
                            onClick = { mode = PersonaMode.PURE_ROLEPLAY },
                            enabled = !generating,
                            label = { Text("聊天卡 · 纯角色陪伴") },
                        )
                        FilterChip(
                            selected = mode == PersonaMode.ASSISTANT_ROLEPLAY,
                            onClick = { mode = PersonaMode.ASSISTANT_ROLEPLAY },
                            enabled = !generating,
                            label = { Text("助手卡 · 角色管库助手") },
                        )
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("角色名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = extraHint,
                        onValueChange = { extraHint = it },
                        label = { Text("AI 建卡补充要求（可选，如：青梅竹马、傲娇）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            enabled = !generating && name.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    generating = true
                                    genError = null
                                    onGenerateDraft(name, mode, extraHint)
                                        .onSuccess { draft ->
                                            name = draft.name
                                            summary = draft.summary
                                            prompt = draft.systemPrompt
                                            opening = draft.openingLine
                                            if (draft.avatarUri != null) avatarUri = draft.avatarUri
                                            if (draft.linkedCharacterId != null) linkedCharId = draft.linkedCharacterId
                                            if (draft.linkedWorkKind != null) linkedWorkKind = draft.linkedWorkKind
                                            if (draft.linkedWorkId != null) linkedWorkId = draft.linkedWorkId
                                        }
                                        .onFailure { err -> genError = err.message ?: "生成失败" }
                                    generating = false
                                }
                            },
                        ) {
                            Text(if (generating) "正在生成人设…" else "AI 调研一键建卡")
                        }
                        if (generating) CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    }
                    genError?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item {
                PersonaEditorGroup("头像与作品关联") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!avatarUri.isNullOrBlank()) {
                            AsyncImage(
                                model = avatarUri,
                                contentDescription = name.ifBlank { "角色头像" },
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = name.trim().take(1).ifEmpty { "角" },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OutlinedButton(
                                enabled = name.isNotBlank() && !searchingAvatars,
                                onClick = {
                                    scope.launch {
                                        searchingAvatars = true
                                        avatarCandidates = onSearchAvatars(name)
                                        searchingAvatars = false
                                    }
                                },
                            ) {
                                if (searchingAvatars) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("在线搜头像")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                },
                            ) {
                                Text("相册选图")
                            }
                            if (!avatarUri.isNullOrBlank()) {
                                TextButton(onClick = { avatarUri = null }) {
                                    Text("清除头像")
                                }
                            }
                        }
                    }
                    if (avatarCandidates.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            items(avatarCandidates, key = { it.second }) { (label, url) ->
                                val isPicked = avatarUri == url
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .width(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { avatarUri = url }
                                        .padding(4.dp),
                                ) {
                                    AsyncImage(
                                        model = url,
                                        contentDescription = label,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .border(
                                                width = if (isPicked) 2.dp else 0.75.dp,
                                                color = if (isPicked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                shape = CircleShape,
                                            ),
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (characters.isNotEmpty() && name.isNotBlank()) {
                        val primaryQuery = extractPrimaryCharacterName(name)
                        val matched = characters.filter {
                            val c = it.character
                            c.name.contains(primaryQuery, ignoreCase = true) || c.nameCn.orEmpty().contains(primaryQuery, ignoreCase = true)
                        }.take(4)
                        if (matched.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                matched.forEach { item ->
                                    val c = item.character
                                    val display = c.nameCn?.takeIf(String::isNotBlank) ?: c.name
                                    FilterChip(
                                        selected = linkedCharId == c.id,
                                        onClick = {
                                            linkedCharId = c.id
                                            avatarUri = c.imageUrl?.takeIf(String::isNotBlank)
                                            if (name.isBlank()) name = display
                                        },
                                        label = { Text("关联：$display") },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                PersonaEditorGroup("人设与开场白") {
                    OutlinedTextField(
                        value = summary,
                        onValueChange = { summary = it },
                        label = { Text("一句话简介") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("角色人设设定（第二人称）") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = opening,
                        onValueChange = { opening = it },
                        label = { Text("自定义开场白（可选）") },
                            supportingText = { Text("（）动作旁白用第三人称 · 「」台词 · 『』内心") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item {
                PersonaEditorGroup("互动边界") {
                    if (mode == PersonaMode.PURE_ROLEPLAY) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("允许该角色读取我的藏品库", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = allowLibraryRead, onCheckedChange = { allowLibraryRead = it })
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("关联作品防剧透锁定", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = antiSpoilerLock, onCheckedChange = { antiSpoilerLock = it })
                    }
                }
            }
        }
        Button(
            enabled = name.isNotBlank() && prompt.isNotBlank(),
            onClick = {
                onSave(
                    name,
                    summary,
                    mode,
                    prompt,
                    opening,
                    avatarUri,
                    linkedCharId,
                    linkedWorkKind,
                    linkedWorkId,
                    antiSpoilerLock,
                    allowLibraryRead,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存角色卡")
        }
    }

}


@Composable
private fun PersonaEditorGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}
