package com.animeow.app.ui.agent

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.launch
import org.json.JSONArray

private const val AGENT_FEEDBACK_QQ_GROUP = "1073623448"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentChatScreen(
    initialWorkKind: String? = null,
    initialWorkId: Long = -1L,
    showBack: Boolean = true,
    isMainTab: Boolean = false,
    onBack: () -> Unit,
    onOpenConfig: () -> Unit,
    viewModel: AgentChatViewModel = viewModel(),
    configViewModel: AgentConfigViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AgentVisualTheme(state.settings.appearance.visualStyle) {
        AgentChatContent(state, initialWorkKind, initialWorkId, showBack, isMainTab, onBack, onOpenConfig, viewModel, configViewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AgentChatContent(
    state: AgentChatUiState,
    initialWorkKind: String?,
    initialWorkId: Long,
    showBack: Boolean,
    isMainTab: Boolean,
    onBack: () -> Unit,
    onOpenConfig: () -> Unit,
    viewModel: AgentChatViewModel,
    configViewModel: AgentConfigViewModel,
) {
    val isPureRoleplay = state.activeCustomPersona?.let { PersonaMode.fromWire(it.mode) } == PersonaMode.PURE_ROLEPLAY
    val input by viewModel.inputDraft.collectAsStateWithLifecycle()
    val characters by configViewModel.characters.collectAsStateWithLifecycle()
    val configNotice by configViewModel.notice.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var showSessionSheet by remember { mutableStateOf(false) }
    var showReportSheet by remember { mutableStateOf(false) }
    var showPersonaSheet by remember { mutableStateOf(false) }
    var showMemorySkillSheet by remember { mutableStateOf(false) }
    var dismissedBetaNoticeThisVisit by rememberSaveable { mutableStateOf(false) }
    var forceShowBetaNotice by remember { mutableStateOf(false) }
    var editingUserMessage by remember { mutableStateOf<AgentMessageEntity?>(null) }
    var editDraftText by remember { mutableStateOf("") }
    var editAfterAppliedCount by remember { mutableStateOf(0) }

    DisposableEffect(Unit) {
        onDispose { viewModel.flushInputDraft() }
    }

    LaunchedEffect(initialWorkKind, initialWorkId) {
        if (initialWorkId > 0) {
            viewModel.attachWork(initialWorkKind, initialWorkId)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshSettingsSignal()
    }

    LaunchedEffect(state.noticeMessage) {
        state.noticeMessage?.let {
            snackbarHost.showSnackbar(it)
            viewModel.clearNotice()
        }
    }

    LaunchedEffect(configNotice) {
        configNotice?.let {
            snackbarHost.showSnackbar(it)
            configViewModel.clearNotice()
        }
    }

    val visibleMessages = remember(state.messages) {
        state.messages.filter { msg ->
            val role = AgentMessageRole.fromWire(msg.role)
            role == AgentMessageRole.USER ||
                (role == AgentMessageRole.ASSISTANT && (msg.content.isNotBlank() || msg.stopped))
        }
    }

    val sessionId = state.activeSession?.id
    var followLatest by remember(sessionId) { mutableStateOf(true) }
    val userScroll = remember(sessionId) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) followLatest = false
                return Offset.Zero
            }
        }
    }
    val streamingContent by rememberUpdatedState(state.activeRun?.streamingContent)
    LaunchedEffect(sessionId, followLatest) {
        if (followLatest) {
            snapshotFlow { listState.layoutInfo.totalItemsCount to streamingContent }.collect { (count, _) ->
                if (count > 0 && followLatest) listState.requestScrollToItem(count - 1)
            }
        } else {
            snapshotFlow { !listState.isScrollInProgress && !listState.canScrollForward }.collect { atLatest ->
                if (atLatest) followLatest = true
            }
        }
    }

    if ((state.shouldShowDailyBetaNotice && !dismissedBetaNoticeThisVisit) || forceShowBetaNotice) {
        AgentDialog(
            onDismissRequest = {
                dismissedBetaNoticeThisVisit = true
                forceShowBetaNotice = false
            },
            title = { Text("AI 助手初期版本说明", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "当前 AI 助手仍处于初期版本，功能与稳定性还在持续打磨完善中，使用过程中可能会遇到边界问题。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "遇到问题如何反馈",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "建议点右上角「更多 → 运行记录与导出报告」，优先选择脱敏诊断报告中的「分享文件」或「保存文件」（会自动隐藏 API Key），连同问题描述发给开发者排查。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "反馈 QQ 群：$AGENT_FEEDBACK_QQ_GROUP",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            clipboard.setClipEntry(
                                                ClipEntry(ClipData.newPlainText("QQ 群号", AGENT_FEEDBACK_QQ_GROUP)),
                                            )
                                            snackbarHost.showSnackbar("已复制反馈 QQ 群号：$AGENT_FEEDBACK_QQ_GROUP")
                                        }
                                    },
                                ) {
                                    Text("复制群号")
                                }
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "免责声明：AI 助手具备整理与修改本地藏品数据的能力。因使用本功能或模型误操作导致的数据异常或丢失，追番喵不承担责任，请务必提前做好本地或云端备份。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            },
            actions = {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        dismissedBetaNoticeThisVisit = true
                        forceShowBetaNotice = false
                        viewModel.dismissDailyNoticeForToday()
                    },
                ) {
                    Text("今日不再提示")
                }
                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        dismissedBetaNoticeThisVisit = true
                        forceShowBetaNotice = false
                    },
                ) {
                    Text("本次关闭")
                }
            },
        )
    }

    state.providerSwitchPrompt?.let { prompt ->
        AgentDialog(
            onDismissRequest = viewModel::dismissProviderSwitch,
            title = { Text("切换了模型服务商") },
            text = {
                Text(
                    "当前对话此前使用「${prompt.previousProviderName}」，现在将改用「${prompt.nextProviderName}」。选择携带历史会把当前对话一并发送给新服务商。",
                )
            },
            actions = {
                Button(modifier = Modifier.fillMaxWidth(), onClick = viewModel::confirmProviderSwitchNewSession) {
                    Text("新开空白对话")
                }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = viewModel::confirmProviderSwitchKeepHistory) {
                    Text("携带历史继续")
                }
                TextButton(modifier = Modifier.fillMaxWidth(), onClick = viewModel::dismissProviderSwitch) { Text("取消") }
            },
        )
    }

    state.personaSwitchPrompt?.let { prompt ->
        AgentDialog(
            onDismissRequest = viewModel::dismissPersonaSwitch,
            title = { Text("切换人设或角色卡") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("当前对话已有记录。从「${prompt.currentPersonaName}」切换为「${prompt.nextPersonaName}」可能让回复延续旧人设的口吻，建议用新人设开启新对话。")
                    prompt.modeChangedNote?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            actions = {
                Button(modifier = Modifier.fillMaxWidth(), onClick = viewModel::confirmPersonaSwitchNewSession) {
                    Text("用新人设开新对话")
                }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = viewModel::confirmPersonaSwitchKeepSession) {
                    Text("继续留在当前对话")
                }
                TextButton(modifier = Modifier.fillMaxWidth(), onClick = viewModel::dismissPersonaSwitch) {
                    Text("取消")
                }
            },
        )
    }

    state.modelSwitchPrompt?.let { prompt ->
        AgentDialog(
            onDismissRequest = viewModel::dismissModelSwitch,
            title = { Text(if (prompt.isCrossProvider) "跨服务商切换模型" else "切换当前对话模型") },
            text = {
                Text(
                    if (prompt.isCrossProvider) {
                        "当前对话已有记录。从「${prompt.currentModelLabel}」切换为「${prompt.nextProfileLabel}」会把已有对话发送给另一家服务商（${prompt.nextProviderName}），建议开启新对话。"
                    } else {
                        "当前对话已有记录。从「${prompt.currentModelLabel}」切换为「${prompt.nextProfileLabel}」后，回复风格可能发生变化，建议开启新对话。"
                    },
                )
            },
            actions = {
                Button(modifier = Modifier.fillMaxWidth(), onClick = viewModel::confirmModelSwitchNewSession) {
                    Text("用新模型开新对话")
                }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = viewModel::confirmModelSwitchKeepSession) {
                    Text("留在当前对话")
                }
                TextButton(modifier = Modifier.fillMaxWidth(), onClick = viewModel::dismissModelSwitch) {
                    Text("取消")
                }
            },
        )
    }

    editingUserMessage?.let { targetMsg ->
        AgentDialog(
            onDismissRequest = { editingUserMessage = null },
            title = { Text("编辑已发送内容") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editDraftText,
                        onValueChange = { editDraftText = it },
                        label = { Text("消息内容") },
                        minLines = 2,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (editAfterAppliedCount > 0) {
                            "提示：直接「保存并重发」会清除该条之后的回复，但后续已确认写入藏品库的 $editAfterAppliedCount 项修改不会被自动撤回；如需保留原记录可选择「分叉重发」。"
                        } else {
                            "「保存并重发」将替换原消息并清除其后的回复重新生成；「分叉重发」会保留原对话并开启新分支。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (editAfterAppliedCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = editDraftText.isNotBlank(),
                    onClick = {
                        val updated = editDraftText
                        editingUserMessage = null
                        viewModel.editUserMessage(targetMsg.id, updated, forkNewSession = false)
                    },
                ) {
                    Text("保存并重发")
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = editDraftText.isNotBlank(),
                    onClick = {
                        val updated = editDraftText
                        editingUserMessage = null
                        viewModel.editUserMessage(targetMsg.id, updated, forkNewSession = true)
                    },
                ) {
                    Text("分叉重发")
                }
                TextButton(modifier = Modifier.fillMaxWidth(), onClick = { editingUserMessage = null }) {
                    Text("取消")
                }
            },
        )
    }

    if (showSessionSheet) {
        AgentSessionSheet(
            sessions = state.sessions,
            activeSessionId = state.activeSession?.id,
            activeRevertibleCount = state.revertibleProposalCount,
            onCountRevertible = viewModel::countRevertibleForSession,
            onSelect = viewModel::selectSession,
            onCreateNew = { viewModel.createNewSession(keepAttachedWork = false) },
            onTogglePin = viewModel::togglePinSession,
            onRename = viewModel::renameSession,
            onDelete = viewModel::deleteSession,
            onClearCurrent = viewModel::clearCurrentSessionMessages,
            onDismiss = { showSessionSheet = false },
        )
    }

    if (showPersonaSheet) {
        AgentPersonaSheet(
            builtinPersona = state.settings.persona,
            customPersonas = state.customPersonas,
            activeCustomPersonaId = state.activeCustomPersona?.id,
            characters = characters,
            onSelectPersona = viewModel::selectPersonaForSession,
            onGenerateDraft = configViewModel::generatePersonaDraft,
            onSavePersonaCard = configViewModel::savePersonaCard,
            onDeletePersonaCard = configViewModel::deletePersonaCard,
            onSearchAvatars = configViewModel::searchPersonaAvatars,
            onImportLocalAvatar = configViewModel::importLocalPersonaAvatar,
            onDismiss = { showPersonaSheet = false },
        )
    }

    val memoryOwner = state.activeCustomPersona?.id?.takeIf { isPureRoleplay }
    if (showMemorySkillSheet) androidx.compose.runtime.key(memoryOwner) {
        AgentMemorySkillSheet(
            memories = state.memories.filter { it.personaId == memoryOwner },
            customSkills = state.customSkills,
            onGenerateTasteDraft = configViewModel::generateLocalTasteDraft,
            onSaveMemory = { id, tier, cat, content -> configViewModel.saveMemory(id, tier, cat, content, memoryOwner) },
            onToggleMemoryTier = configViewModel::toggleMemoryTier,
            onDeleteMemory = configViewModel::deleteMemory,
            onInsertSlashCommand = { prefix -> viewModel.updateInputDraft(prefix + input) },
            onSaveCustomSkill = configViewModel::saveCustomSkill,
            onToggleSkillEnabled = configViewModel::toggleSkillEnabled,
            onDeleteSkill = configViewModel::deleteCustomSkill,
            onDismiss = { showMemorySkillSheet = false },
            showSkills = !isPureRoleplay,
        )
    }

    if (showReportSheet) {
        AgentRunReportSheet(
            runLogs = state.runLogs,
            onBuildReport = viewModel::buildReportContent,
            onExportToUri = viewModel::exportReportToUri,
            onNotice = { msg -> scope.launch { snackbarHost.showSnackbar(msg) } },
            onDismiss = { showReportSheet = false },
        )
    }

    Scaffold(
        containerColor = agentPageColors().background,
        snackbarHost = { SnackbarHost(snackbarHost) },
        contentWindowInsets = if (isMainTab) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            AgentChatTopBar(
                state, showBack, onBack,
                onSessions = { showSessionSheet = true },
                onNew = { viewModel.createNewSession(keepAttachedWork = false) },
                onOpenConfig = onOpenConfig,
                onCompact = { viewModel.compactCurrentSession() },
                onReport = { showReportSheet = true },
                onNotice = { forceShowBetaNotice = true },
            )
        },
        bottomBar = {
            AgentComposerBar(
                state, input, isPureRoleplay, isMainTab,
                onDetach = viewModel::detachWork,
                onInput = viewModel::updateInputDraft,
                onSend = { viewModel.sendMessage(it) },
                onStop = viewModel::stopCurrentRun,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AgentChatContextBar(
                state, isPureRoleplay,
                onPersona = { showPersonaSheet = true },
                onModel = viewModel::requestModelProfileChange,
                onOpenConfig = onOpenConfig,
                onShield = viewModel::toggleSpoilerShield,
                onWeb = viewModel::toggleWebSearch,
                onMemory = { showMemorySkillSheet = true },
                onCompact = { viewModel.compactCurrentSession() },
            )

            if (!state.hasApiKey || state.settings.activeProfile.model.isBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(AppIcons.Key, contentDescription = null, modifier = Modifier.size(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("尚未完成模型配置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "连接模型后即可开始对话。密钥仅加密保存在本机。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(onClick = onOpenConfig) {
                            Text("去配置")
                        }
                    }
                }
            }

            state.errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = viewModel::clearError) {
                            Text("关闭")
                        }
                    }
                }
            }

            if (visibleMessages.isEmpty() && state.activeRun == null) {
                EmptyAgentWelcome(
                    attachedWork = state.attachedWork,
                    roleplayThreeTrack = state.settings.appearance.roleplayThreeTrackLayout,
                    shieldOn = state.activeSession?.spoilerShieldEnabled ?: state.settings.defaultSpoilerShield,
                    activePersona = state.activeCustomPersona,
                    onQuickPrompt = { prompt -> viewModel.sendMessage(prompt) },
                    onInsertSlash = { prefix -> viewModel.updateInputDraft(prefix + input) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                val proposalsById = remember(state.proposals) { state.proposals.associateBy { it.id } }
                val linkedProposalIds = remember(visibleMessages) {
                    visibleMessages.flatMap { parseProposalIds(it.proposalIdsJson) }.toSet()
                }
                val orphanProposals = remember(state.proposals, linkedProposalIds) {
                    state.proposals.filter { it.id !in linkedProposalIds }
                }
                val uiActionsById = remember(state.uiActions) { state.uiActions.associateBy { it.id } }
                val linkedActionIds = remember(visibleMessages) {
                    visibleMessages.flatMap { parseProposalIds(it.uiActionIdsJson) }.toSet()
                }
                val orphanUiActions = remember(state.uiActions, linkedActionIds) {
                    state.uiActions.filter { it.id !in linkedActionIds }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(userScroll),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(visibleMessages, key = { _, m -> m.id }) { index, msg ->
                        val isLastAssistant = index == visibleMessages.lastIndex &&
                            AgentMessageRole.fromWire(msg.role) == AgentMessageRole.ASSISTANT
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgentMessageBubble(
                                message = msg,
                                assistantDisplayName = state.activeCustomPersona?.name ?: "追番喵助手",
                                assistantAvatarUri = state.activeCustomPersona?.avatarUri,
                                runLog = msg.runId?.let { state.lastRunLogByRunId[it] },
                                isRoleplay = viewModel.isRoleplayPersonaActive(),
                                roleplayThreeTrack = state.settings.appearance.roleplayThreeTrackLayout,
                                showTurnUsage = state.settings.appearance.showTurnUsageChip,
                                showRegenerate = isLastAssistant && state.activeRun == null,
                                canEditUserMessage = state.activeRun == null,
                                onEditUserMessage = {
                                    scope.launch {
                                        editAfterAppliedCount = viewModel.countAppliedProposalsAfterMessage(msg.id)
                                        editDraftText = msg.content
                                        editingUserMessage = msg
                                    }
                                },
                                onCopy = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("AniMeow AI", msg.content)))
                                        snackbarHost.showSnackbar("已复制内容")
                                    }
                                },
                                onRegenerate = viewModel::regenerateLast,
                                onSwitchVariant = { nextIdx -> viewModel.switchMessageVariant(msg, nextIdx) },
                                onForkFromHere = { viewModel.forkSessionFromMessage(msg.id) },
                                onOpenCitationUrl = { url ->
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                },
                            )
                            parseProposalIds(msg.proposalIdsJson).forEach { pid ->
                                proposalsById[pid]?.let { proposal ->
                                    AgentProposalCard(
                                        proposal = proposal,
                                        busy = state.proposalBusy,
                                        onApply = viewModel::applyProposal,
                                        onReject = viewModel::rejectProposal,
                                        onRevert = viewModel::revertProposal,
                                    )
                                }
                            }
                            parseProposalIds(msg.uiActionIdsJson).forEach { aid ->
                                uiActionsById[aid]?.let { uiAction ->
                                    AgentUiActionCard(
                                        action = uiAction,
                                        busy = state.proposalBusy,
                                        onRevertSettings = viewModel::revertUiAction,
                                        onTriggerAction = viewModel::triggerUiAction,
                                    )
                                }
                            }
                        }
                    }
                    orphanProposals.forEach { proposal ->
                        item(key = "orphan_prop_${proposal.id}") {
                            AgentProposalCard(
                                proposal = proposal,
                                busy = state.proposalBusy,
                                onApply = viewModel::applyProposal,
                                onReject = viewModel::rejectProposal,
                                onRevert = viewModel::revertProposal,
                            )
                        }
                    }
                    orphanUiActions.forEach { uiAction ->
                        item(key = "orphan_act_${uiAction.id}") {
                            AgentUiActionCard(
                                action = uiAction,
                                busy = state.proposalBusy,
                                onRevertSettings = viewModel::revertUiAction,
                                onTriggerAction = viewModel::triggerUiAction,
                            )
                        }
                    }
                    state.activeRun?.let { active ->
                        item(key = "active_streaming") {
                            StreamingAssistantBubble(
                                active = active,
                                assistantDisplayName = state.activeCustomPersona?.name ?: "追番喵助手",
                                assistantAvatarUri = state.activeCustomPersona?.avatarUri,
                                isRoleplay = viewModel.isRoleplayPersonaActive(),
                                roleplayThreeTrack = state.settings.appearance.roleplayThreeTrackLayout,
                            )
                        }
                    }
                    item(key = "latest_anchor") {
                        androidx.compose.foundation.layout.Spacer(Modifier.size(1.dp))
                    }
                }
                if (!followLatest && listState.canScrollForward) {
                    TextButton(
                        onClick = { followLatest = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text("回到最新")
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssistantAvatarBadge(
    name: String,
    avatarUri: String?,
    size: Dp = 28.dp,
) {
    if (!avatarUri.isNullOrBlank()) {
        AsyncImage(
            model = avatarUri,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon = AppIcons.Sparkles,
                contentDescription = null,
                modifier = Modifier.size(size / 2),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

private fun parseProposalIds(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }.getOrDefault(emptyList())
}
