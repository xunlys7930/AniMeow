package com.animeow.app.ui.character

import com.animeow.app.ui.icons.AppIcons

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.imePadding
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import com.animeow.app.ui.visual.LocalVisual
import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.VisualScroll
import com.animeow.app.ui.visual.visual
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.animeow.app.ui.components.StableModalBottomSheet as ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.CharacterEntity
import com.animeow.app.data.local.CharacterListItem
import com.animeow.app.data.local.CharacterRelationItem
import com.animeow.app.data.local.CharacterTagEntity
import com.animeow.app.data.local.CharacterWorkItem
import com.animeow.app.data.local.subjectTypeDisplayName
import com.animeow.app.data.remote.RemoteCharacter
import com.animeow.app.ui.components.DisplayPill
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.components.motionAnimateContentSize
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.components.motionFadeThroughSpec
import com.animeow.app.ui.components.motionSlideContentSpec
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CharacterLayout
import com.animeow.app.ui.theme.CharacterImageAlignment
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.Saver

private enum class CharacterDetailTab(val label: String) {
    PROFILE("资料"),
    WORKS("作品与声优"),
    RELATIONS("关系星图"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterManagementScreen(
    settings: AppearanceSettings,
    onBack: () -> Unit,
    onGroupsRequested: () -> Unit,
    onLayoutSelected: (CharacterLayout) -> Unit,
    onImageAlignmentSelected: (CharacterImageAlignment) -> Unit,
    onShowMetadataChanged: (Boolean) -> Unit,
    onShowRatingChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    initialCharacterId: Long? = null,
    viewModel: CharacterManagementViewModel = viewModel(),
) {
    val visual = LocalVisual.current
    val settings = visual?.draft?.appearance ?: settings
    val characters by viewModel.characters.collectAsStateWithLifecycle()
    val allCharacters by viewModel.allCharacterItems.collectAsStateWithLifecycle()
    val requestedId by viewModel.selectedCharacterId.collectAsStateWithLifecycle()
    val details by viewModel.selectedDetails.collectAsStateWithLifecycle()
    val current = details?.takeIf { it.id == requestedId }
    val selected = current?.item
    val detailPlaceholder = when {
        requestedId == null -> "选择一位角色查看完整资料"
        current == null -> "正在加载角色资料…"
        else -> "角色不存在或已删除"
    }
    val selectedTags = current?.tags.orEmpty()
    val selectedWorks = current?.works.orEmpty()
    val selectedRelations = current?.relations.orEmpty()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val remoteSearch by viewModel.remoteSearch.collectAsStateWithLifecycle()
    val tools by viewModel.tools.collectAsStateWithLifecycle()
    val relationWorkSync by viewModel.relationWorkSync.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var searchText by rememberSaveable { mutableStateOf("") }
    var compactDetailVisible by rememberSaveable(initialCharacterId) { mutableStateOf(initialCharacterId != null) }
    var lastOpenedId by rememberSaveable(initialCharacterId) { mutableStateOf(initialCharacterId) }
    fun openCharacter(id: Long) {
        lastOpenedId = id
        viewModel.selectCharacter(id)
    }
    var showRemoteSearch by rememberSaveable { mutableStateOf(false) }
    var showManualEditor by remember { mutableStateOf<CharacterEntity?>(null) }
    var creatingManualCharacter by remember { mutableStateOf(false) }
    var showCustomization by rememberSaveable { mutableStateOf(false) }
    var showReviewEditor by rememberSaveable { mutableStateOf(false) }
    var showTagEditor by rememberSaveable { mutableStateOf(false) }
    var linkTargetId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingVoiceActor by rememberSaveable { mutableStateOf<LongArray?>(null) }
    fun editVoiceActor(work: CharacterWorkItem) {
        selected?.character?.id?.let { editingVoiceActor = longArrayOf(it, work.anime.id) }
    }
    var editingRelation by remember { mutableStateOf<CharacterRelationItem?>(null) }
    var showRelationEditor by rememberSaveable { mutableStateOf(false) }
    var deleteTargetId by rememberSaveable { mutableStateOf<Long?>(null) }
    var duplicateDeleteTarget by remember { mutableStateOf<CharacterListItem?>(null) }
    var duplicateMergeTarget by remember {
        mutableStateOf<Pair<List<CharacterListItem>, CharacterListItem>?>(null)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message -> snackbarHostState.showSnackbar(message) }
    }
    LaunchedEffect(linkTargetId, selected?.character?.id) {
        if (selected != null && selected.character.id == linkTargetId) viewModel.prepareLinkWorks(selected.character.id)
    }
    LaunchedEffect(initialCharacterId) {
        viewModel.setQuery(searchText)
        lastOpenedId?.let(viewModel::selectCharacter)
    }
    LaunchedEffect(selected?.character?.id) {
        if (selected != null && selected.character.id == viewModel.selectedCharacterId.value) {
            lastOpenedId = selected.character.id
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val masterDetail = wide && settings.characterLayout == CharacterLayout.ADAPTIVE
        val showingCompactDetail = !masterDetail && compactDetailVisible && requestedId != null
        BackHandler(showingCompactDetail && initialCharacterId == null) { compactDetailVisible = false }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (showingCompactDetail) selected?.character?.displayName ?: "角色资料"
                            else "角色中心",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = if (showingCompactDetail && initialCharacterId == null) {
                            { compactDetailVisible = false }
                        } else onBack) {
                            Icon(AppIcons.Back, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (!showingCompactDetail) {
                            IconButton(onClick = { showCustomization = true }) {
                                Icon(AppIcons.Tune, contentDescription = "定制角色页面")
                            }
                            IconButton(onClick = viewModel::scanDuplicates) {
                                if (tools.isScanningDuplicates) {
                                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(AppIcons.Merge, contentDescription = "角色查重")
                                }
                            }
                            IconButton(onClick = onGroupsRequested) {
                                Icon(AppIcons.Group, contentDescription = "角色组")
                            }
                            FilledIconButton(onClick = { showRemoteSearch = true }) {
                                Icon(AppIcons.PersonAdd, contentDescription = "添加角色")
                            }
                            Spacer(Modifier.width(6.dp))
                        } else if (selected != null) {
                            IconButton(onClick = {
                                showManualEditor = selected.character
                                creatingManualCharacter = false
                            }) {
                                Icon(AppIcons.Edit, contentDescription = "编辑角色")
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
        ) { padding ->
            if (masterDetail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    CharacterCatalog(
                        characters = characters,
                        selectedId = selected?.character?.id,
                        searchText = searchText,
                        layout = CharacterLayout.LIST,
                        gridColumns = settings.gridColumns,
                        showMetadata = settings.characterShowMetadata,
                        showRating = settings.characterShowRating,
                        imageAlignment = settings.characterImageAlignment,
                        onSearchTextChanged = {
                            searchText = it
                            viewModel.setQuery(it)
                        },
                        onCharacterClick = ::openCharacter,
                        onAddCharacter = { showRemoteSearch = true },
                        modifier = Modifier.width(380.dp).fillMaxHeight(),
                    )
                    HorizontalDivider(
                        modifier = Modifier.fillMaxHeight().width(1.dp),
                    )
                    CharacterDetailPane(
                        selected = selected,
                        placeholder = detailPlaceholder,
                        tags = selectedTags,
                        works = selectedWorks,
                        relations = selectedRelations,
                        settings = settings,
                        onEdit = {
                            showManualEditor = selected?.character
                            creatingManualCharacter = false
                        },
                        onEditReview = { showReviewEditor = true },
                        onEditTags = { showTagEditor = true },
                        onLinkWork = { linkTargetId = selected?.character?.id },
                        onUnlinkWork = { workId -> selected?.character?.id?.let { viewModel.unlinkWork(it, workId) } },
                        onEditVoiceActor = ::editVoiceActor,
                        onAddRelation = { editingRelation = null; showRelationEditor = true },
                        onEditRelation = { editingRelation = it; showRelationEditor = true },
                        onDeleteRelation = viewModel::deleteRelation,
                        onCharacterClick = ::openCharacter,
                        onDeleteCharacter = { deleteTargetId = selected?.character?.id },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else {
                AnimatedContent(
                    targetState = showingCompactDetail,
                    transitionSpec = {
                        motionSlideContentSpec(settings.motionLevel, forward = targetState, durationMillis = 240)
                    },
                    label = "character_master_detail",
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) { detailVisible ->
                    if (detailVisible) {
                        CharacterDetailPane(
                            selected = selected,
                            placeholder = detailPlaceholder,
                            tags = selectedTags,
                            works = selectedWorks,
                            relations = selectedRelations,
                            settings = settings,
                            onEdit = {
                                showManualEditor = selected?.character
                                creatingManualCharacter = false
                            },
                            onEditReview = { showReviewEditor = true },
                            onEditTags = { showTagEditor = true },
                            onLinkWork = { linkTargetId = selected?.character?.id },
                            onUnlinkWork = { workId -> selected?.character?.id?.let { viewModel.unlinkWork(it, workId) } },
                            onEditVoiceActor = ::editVoiceActor,
                            onAddRelation = { editingRelation = null; showRelationEditor = true },
                            onEditRelation = { editingRelation = it; showRelationEditor = true },
                            onDeleteRelation = viewModel::deleteRelation,
                            onCharacterClick = { id ->
                                openCharacter(id)
                                compactDetailVisible = true
                            },
                            onDeleteCharacter = { deleteTargetId = selected?.character?.id },
                        )
                    } else {
                        CharacterCatalog(
                            characters = characters,
                            selectedId = selected?.character?.id,
                            searchText = searchText,
                            layout = settings.characterLayout,
                            gridColumns = settings.gridColumns,
                            showMetadata = settings.characterShowMetadata,
                            showRating = settings.characterShowRating,
                            imageAlignment = settings.characterImageAlignment,
                            onSearchTextChanged = {
                                searchText = it
                                viewModel.setQuery(it)
                            },
                            onCharacterClick = { characterId ->
                                openCharacter(characterId)
                                compactDetailVisible = true
                            },
                            onAddCharacter = { showRemoteSearch = true },
                        )
                    }
                }
            }
        }
    }

    if (showRemoteSearch) {
        RemoteCharacterSearchDialog(
            state = remoteSearch,
            onSearch = viewModel::searchRemote,
            onImport = { character ->
                viewModel.importRemote(character)
                showRemoteSearch = false
            },
            onManualCreate = {
                viewModel.clearRemoteSearch()
                showRemoteSearch = false
                creatingManualCharacter = true
                showManualEditor = CharacterEntity(name = "")
            },
            onDismiss = {
                showRemoteSearch = false
                viewModel.clearRemoteSearch()
            },
        )
    }
    showManualEditor?.let { character ->
        CharacterEditorDialog(
            character = character,
            isNew = creatingManualCharacter,
            onRestoreSourceImage = if (character.bgmId != null || character.anilistId != null) {
                { viewModel.sourceCharacterImage(character) }
            } else null,
            onSave = {
                viewModel.saveManual(it)
                showManualEditor = null
                creatingManualCharacter = false
            },
            onDismiss = {
                showManualEditor = null
                creatingManualCharacter = false
            },
        )
    }
    if (showCustomization) {
        CharacterCustomizationSheet(
            settings = settings,
            onLayoutSelected = onLayoutSelected,
            onImageAlignmentSelected = onImageAlignmentSelected,
            onShowMetadataChanged = onShowMetadataChanged,
            onShowRatingChanged = onShowRatingChanged,
            onVisualEdit = if (visual != null) ({ showCustomization = false; visual.open() }) else null,
            onDismiss = { showCustomization = false },
        )
    }
    if (showReviewEditor && selected != null) {
        CharacterReviewDialog(
            character = selected.character,
            onSave = { rating, review ->
                viewModel.updateReview(rating, review)
                showReviewEditor = false
            },
            onDismiss = { showReviewEditor = false },
        )
    }
    if (showTagEditor && selected != null) {
        CharacterTagsDialog(
            allTags = tags,
            selectedIds = selectedTags.mapTo(mutableSetOf(), CharacterTagEntity::id),
            onSave = {
                viewModel.setTags(it)
                showTagEditor = false
            },
            onCreate = { name, current -> viewModel.createAndAttachTag(name, current) },
            onDismiss = { showTagEditor = false },
        )
    }
    editingVoiceActor?.let { target ->
        val work = selectedWorks.firstOrNull { it.anime.id == target[1] }
        if (selected != null && selected.character.id == target[0] && work != null) {
            key(target[0], target[1]) {
                VoiceActorBindingDialog(
                    characterName = selected.character.displayName,
                    workTitle = work.anime.title,
                    originalName = selected.character.name,
                    roleName = work.roleName,
                    initialValue = work.voiceActor,
                    onSave = { viewModel.setVoiceActor(target[0], target[1], it) },
                    onDismiss = { editingVoiceActor = null },
                )
            }
        }
    }
    if (selected != null && selected.character.id == linkTargetId) {
        key(selected.character.id) {
            WorkLinkDialog(
                isLoading = tools.isLoadingWorks || tools.linkTargetId != linkTargetId,
                works = tools.linkableWorks.takeIf { tools.linkTargetId == linkTargetId }.orEmpty(),
                onConfirm = { ids, role ->
                    viewModel.linkWorks(selected.character.id, ids, role)
                    linkTargetId = null
                },
                onDismiss = { linkTargetId = null },
            )
        }
    }
    if (showRelationEditor && selected != null) {
        RelationEditorDialog(
            sourceCharacterId = selected.character.id,
            sourceName = selected.character.displayName,
            existingRelations = selectedRelations,
            initialRelation = editingRelation,
            candidates = allCharacters,
            onConfirm = { id, sourceRole, targetRole, note, strength ->
                viewModel.saveRelation(id, sourceRole, targetRole, note, strength)
                showRelationEditor = false
            },
            onDismiss = { showRelationEditor = false },
        )
    }
    if (selected != null && selected.character.id == deleteTargetId) {
        DeleteCharacterDialog(
            character = selected,
            onConfirm = {
                viewModel.deleteCharacter(selected.character.id)
                deleteTargetId = null
                compactDetailVisible = false
            },
            onDismiss = { deleteTargetId = null },
        )
    }
    if (tools.duplicateGroups.isNotEmpty()) {
        DuplicateCharactersDialog(
            groups = tools.duplicateGroups,
            imageAlignment = settings.characterImageAlignment,
            onDelete = { duplicateDeleteTarget = it },
            onMerge = { group, keep -> duplicateMergeTarget = group to keep },
            onDismiss = viewModel::dismissDuplicates,
        )
    }
    duplicateDeleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { duplicateDeleteTarget = null },
            title = { Text("删除重复角色？") },
            text = {
                Text("「${target.character.displayName}」的作品关联、关系、标签和角色组成员资格会一并删除，且无法撤销。")
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.deleteCharacter(target.character.id)
                    duplicateDeleteTarget = null
                }) { Text("永久删除") }
            },
            dismissButton = {
                TextButton(onClick = { duplicateDeleteTarget = null }) { Text("取消") }
            },
        )
    }
    duplicateMergeTarget?.let { (group, keep) ->
        AlertDialog(
            onDismissRequest = { duplicateMergeTarget = null },
            title = { Text("合并为「${keep.character.displayName}」？") },
            text = {
                Text(
                    "其余 ${group.size - 1} 份资料的作品、标签、关系和角色组成员资格会汇总到保留项，重复档案随后永久删除。",
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.mergeDuplicateGroup(
                        keepId = keep.character.id,
                        sourceIds = group.map { it.character.id }.filterNot { it == keep.character.id },
                    )
                    duplicateMergeTarget = null
                }) { Text("合并") }
            },
            dismissButton = {
                TextButton(onClick = { duplicateMergeTarget = null }) { Text("取消") }
            },
        )
    }
    relationWorkSync?.let { sync ->
        val sourceName = allCharacters.firstOrNull { it.character.id == sync.sourceCharacterId }
            ?.character?.displayName ?: "当前角色"
        val targetName = allCharacters.firstOrNull { it.character.id == sync.targetCharacterId }
            ?.character?.displayName ?: "目标角色"
        RelationWorkSyncDialog(
            state = sync,
            sourceName = sourceName,
            targetName = targetName,
            onConfirm = viewModel::syncRelationWorks,
            onDismiss = viewModel::dismissRelationWorkSync,
        )
    }
}

internal val CharacterEntity.displayName: String
    get() = nameCn?.takeIf(String::isNotBlank) ?: name

private fun CharacterImageAlignment.toAlignment(): Alignment = when (this) {
    CharacterImageAlignment.TOP -> Alignment.TopCenter
    CharacterImageAlignment.CENTER -> Alignment.Center
    CharacterImageAlignment.BOTTOM -> Alignment.BottomCenter
}

@Composable
private fun CharacterCatalog(
    characters: List<CharacterCatalogEntry>,
    selectedId: Long?,
    searchText: String,
    layout: CharacterLayout,
    gridColumns: Int,
    showMetadata: Boolean,
    showRating: Boolean,
    imageAlignment: CharacterImageAlignment,
    onSearchTextChanged: (String) -> Unit,
    onCharacterClick: (Long) -> Unit,
    onAddCharacter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pageScale = com.animeow.app.ui.theme.LocalContentDensity.current.scale
    Column(modifier = modifier.fillMaxSize()) {
        Text("角色中心 · 测试功能", Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text("角色资料、关联和关系星图仍在完善，欢迎通过反馈池提出建议。",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = searchText,
            onValueChange = onSearchTextChanged,
            modifier = Modifier.fillMaxWidth().padding(horizontal = (16 * pageScale).dp, vertical = (10 * pageScale).dp),
            placeholder = { Text("姓名、别名、作品或声优", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
            trailingIcon = {
                AnimatedVisibility(
                    visible = searchText.isNotEmpty(),
                    enter = motionFadeIn(),
                    exit = motionFadeOut(),
                ) {
                    IconButton(onClick = { onSearchTextChanged("") }) {
                        Icon(AppIcons.Close, contentDescription = "清除搜索")
                    }
                }
            },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
        )
        if (characters.isEmpty()) {
            EmptyCharacterState(
                searching = searchText.isNotBlank(),
                onAddCharacter = onAddCharacter,
                onClearSearch = { onSearchTextChanged("") },
                modifier = Modifier.weight(1f),
            )
        } else if (layout == CharacterLayout.GRID) {
            val gridState = rememberLazyGridState()
            val density = LocalDensity.current
            val available = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
            val gap = (10 * pageScale).dp
            val fit = ((available - (28 * pageScale).dp + gap) / ((88 * density.fontScale.coerceAtLeast(1f)).dp + gap)).toInt()
            VisualScroll(gridState)
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(minOf(gridColumns.coerceIn(2, 5), fit.coerceAtLeast(1))),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = (14 * pageScale).dp, end = (14 * pageScale).dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy((10 * pageScale).dp),
                verticalArrangement = Arrangement.spacedBy((10 * pageScale).dp),
            ) {
                gridItems(characters, key = { it.item.character.id }) { entry ->
                    val item = entry.item
                    Box(Modifier.visual(Part.CHARACTER_CARD)) {
                    CharacterGridCard(
                        item = item,
                        match = entry.match,
                        selected = item.character.id == selectedId,
                        showMetadata = showMetadata,
                        showRating = showRating,
                        imageAlignment = imageAlignment,
                        onClick = { onCharacterClick(item.character.id) },
                    )
                    }
                }
            }
        } else {
            val listState = rememberLazyListState()
            VisualScroll(listState)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = (12 * pageScale).dp, end = (12 * pageScale).dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy((8 * pageScale).dp),
            ) {
                items(characters, key = { it.item.character.id }) { entry ->
                    val item = entry.item
                    Box(Modifier.visual(Part.CHARACTER_CARD)) {
                    CharacterListCard(
                        item = item,
                        match = entry.match,
                        selected = item.character.id == selectedId,
                        showMetadata = showMetadata,
                        showRating = showRating,
                        imageAlignment = imageAlignment,
                        onClick = { onCharacterClick(item.character.id) },
                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyCharacterState(
    searching: Boolean,
    onAddCharacter: () -> Unit,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                if (searching) AppIcons.Search else AppIcons.Sparkles,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                if (searching) "没有匹配的角色" else "还没有角色资料",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (searching) "可用原名、别名、标签、作品名、作品内称谓或声优搜索" else "收藏喜欢的角色，整理他们的作品与关系。可以搜索添加，也可以手动创建。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
            FilledTonalButton(onClick = if (searching) onClearSearch else onAddCharacter) {
                Text(if (searching) "清除搜索条件" else "添加第一位角色")
            }
        }
    }
}

@Composable
private fun CharacterListCard(
    item: CharacterListItem,
    match: String?,
    selected: Boolean,
    showMetadata: Boolean,
    showRating: Boolean,
    imageAlignment: CharacterImageAlignment,
    onClick: () -> Unit,
) {
    val character = item.character
    val pageScale = com.animeow.app.ui.theme.LocalContentDensity.current.scale
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .animatedPressClick(
                onClickLabel = "查看${character.displayName}详情",
                onClick = onClick,
            )
            .motionAnimateContentSize(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding((10 * pageScale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CharacterPortrait(character, Modifier.size((68 * pageScale).dp), contentAlignment = imageAlignment.toAlignment())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(character.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                (match ?: character.name.takeUnless { it == character.displayName })?.let {
                    Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (showMetadata) {
                    Text(
                        "${item.workCount} 部作品 · ${item.relationCount} 条关系 · ${item.tagCount} 个标签",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showRating) RatingBadge(character.rating)
        }
    }
}

@Composable
private fun CharacterGridCard(
    item: CharacterListItem,
    match: String?,
    selected: Boolean,
    showMetadata: Boolean,
    showRating: Boolean,
    imageAlignment: CharacterImageAlignment,
    onClick: () -> Unit,
) {
    val character = item.character
    val pageScale = com.animeow.app.ui.theme.LocalContentDensity.current.scale
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .animatedPressClick(
                onClickLabel = "查看${character.displayName}详情",
                onClick = onClick,
            ),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.large,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().then(
                if (character.imageDisplayMode == "fit") Modifier.aspectRatio(1f)
                else Modifier.height((184 * pageScale).dp),
            )) {
                CharacterPortrait(character, Modifier.fillMaxSize(), rounded = false, contentAlignment = imageAlignment.toAlignment())
                if (showRating && character.rating != null) {
                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { RatingBadge(character.rating) }
                }
            }
            Column(Modifier.padding((11 * pageScale).dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(character.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                if (match != null) Text(match, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (showMetadata) {
                    Text(
                        "${item.workCount} 作品 · ${item.relationCount} 关系",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CharacterPortrait(
    character: CharacterEntity,
    modifier: Modifier,
    rounded: Boolean = true,
    contentAlignment: Alignment = Alignment.TopCenter,
) {
    val complete = character.imageDisplayMode == "fit"
    Box(
        modifier = modifier
            .then(if (rounded && !complete) Modifier.clip(MaterialTheme.shapes.large) else Modifier)
            .background(if (complete) Color.Transparent else MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (!character.imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = character.imageUrl,
                contentDescription = character.displayName,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (complete) ContentScale.Fit else ContentScale.Crop,
                alignment = if (complete) Alignment.BottomCenter else if (character.imageDisplayMode == "crop") Alignment.Center else contentAlignment,
            )
        } else {
            Text(
                character.displayName.take(2),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun RatingBadge(rating: Int?) {
    if (rating == null) return
    DisplayPill(rating.toString(), icon = AppIcons.Star)
}

@Composable
internal fun CharacterDetailPane(
    selected: CharacterListItem?,
    placeholder: String,
    tags: List<CharacterTagEntity>,
    works: List<CharacterWorkItem>,
    relations: List<CharacterRelationItem>,
    settings: AppearanceSettings,
    onEdit: () -> Unit,
    onEditReview: () -> Unit,
    onEditTags: () -> Unit,
    onLinkWork: () -> Unit,
    onUnlinkWork: (Long) -> Unit,
    onEditVoiceActor: (CharacterWorkItem) -> Unit,
    onAddRelation: () -> Unit,
    onEditRelation: (CharacterRelationItem) -> Unit,
    onDeleteRelation: (Long) -> Unit,
    onCharacterClick: (Long) -> Unit,
    onDeleteCharacter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selected == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(placeholder, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val character = selected.character
    var tabIndex by rememberSaveable(character.id) { mutableIntStateOf(0) }
    val tab = CharacterDetailTab.entries[tabIndex.coerceIn(0, CharacterDetailTab.entries.lastIndex)]
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val compact = with(LocalDensity.current) { fontScale > 1.2f || window.width.toDp() < 360.dp || window.height.toDp() < 440.dp }
    var truncatedName by remember(character.id, character.displayName, window, LocalDensity.current) { mutableStateOf(false) }
    var truncatedOriginal by remember(character.id, character.name, window, LocalDensity.current) { mutableStateOf(false) }
    val original = character.name.takeIf { it.isNotBlank() && it != character.displayName }
    val counts = "${selected.workCount} 部作品 · ${selected.relationCount} 条关系 · ${selected.tagCount} 个标签"
    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
        ) {
            CharacterPortrait(character, Modifier.size(if (compact) 52.dp else 80.dp),
                contentAlignment = settings.characterImageAlignment.toAlignment())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(character.displayName, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layout ->
                        truncatedName = layout.hasVisualOverflow || (0 until layout.lineCount).any(layout::isLineEllipsized)
                    })
                if (!compact) original?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { layout ->
                            truncatedOriginal = layout.hasVisualOverflow || (layout.lineCount > 0 && layout.isLineEllipsized(0))
                        })
                }
                if (settings.characterShowMetadata && !compact) {
                    Text(counts, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
            }
            IconButton(onClick = onEdit) { Icon(AppIcons.Edit, contentDescription = "编辑角色资料") }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(CharacterDetailTab.entries) { candidate ->
                FilterChip(
                    selected = tab == candidate,
                    onClick = { tabIndex = candidate.ordinal },
                    label = { Text(candidate.label) },
                )
            }
        }
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                motionFadeThroughSpec(settings.motionLevel, enterMillis = 220, exitMillis = 160)
            },
            modifier = Modifier.weight(1f),
            label = "character_detail_tab",
        ) { currentTab ->
            when (currentTab) {
                CharacterDetailTab.PROFILE -> CharacterProfileTab(
                    item = selected,
                    showFullName = truncatedName,
                    original = original.takeIf { compact || truncatedOriginal },
                    counts = counts.takeIf { compact && settings.characterShowMetadata },
                    onShowAllWorks = { tabIndex = CharacterDetailTab.WORKS.ordinal },
                    tags = tags,
                    settings = settings,
                    onEditReview = onEditReview,
                    onEditTags = onEditTags,
                    works = works,
                    onEditVoiceActor = onEditVoiceActor,
                    onLinkWork = onLinkWork,
                    onDeleteCharacter = onDeleteCharacter,
                )
                CharacterDetailTab.WORKS -> CharacterWorksTab(
                    works = works,
                    onLinkWork = onLinkWork,
                    onUnlinkWork = onUnlinkWork,
                    onEditVoiceActor = onEditVoiceActor,
                )
                CharacterDetailTab.RELATIONS -> CharacterRelationsTab(
                    center = character,
                    relations = relations,
                    onAddRelation = onAddRelation,
                    onEditRelation = onEditRelation,
                    onDeleteRelation = onDeleteRelation,
                    onCharacterClick = onCharacterClick,
                )
            }
        }
    }
}

@Composable
private fun CharacterProfileTab(
    item: CharacterListItem,
    showFullName: Boolean,
    original: String?,
    counts: String?,
    onShowAllWorks: () -> Unit,
    tags: List<CharacterTagEntity>,
    settings: AppearanceSettings,
    onEditReview: () -> Unit,
    onEditTags: () -> Unit,
    onDeleteCharacter: () -> Unit,
    works: List<CharacterWorkItem>,
    onEditVoiceActor: (CharacterWorkItem) -> Unit,
    onLinkWork: () -> Unit,
) {
    val character = item.character
    val (aliases, infoboxRows) = remember(character.infoboxJson, character.name, character.nameCn) {
        characterInfoRows(character.infoboxJson)
            .filterNot { it.isAlias && (it.value == character.name || it.value == character.displayName) }
            .partition { it.isAlias }
    }
    LazyColumn(
        modifier = Modifier.testTag("character-profile"),
        contentPadding = PaddingValues(18.dp, 14.dp, 18.dp, 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (counts != null) item { Text(counts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        if (settings.characterShowMetadata && (!character.gender.isNullOrBlank() || birthdayText(character) != null ||
            !character.bloodType.isNullOrBlank() || character.bgmId != null || character.anilistId != null)
        ) {
            item {
                ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
                    LazyRow(
                        contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        character.gender?.takeIf(String::isNotBlank)?.let { gender ->
                            item { InfoChip(gender, if (gender.contains("女")) AppIcons.Female else AppIcons.Male) }
                        }
                        birthdayText(character)?.let { item { InfoChip(it, AppIcons.Birthday) } }
                        character.bloodType?.takeIf(String::isNotBlank)?.let { item { InfoChip("$it 型", AppIcons.Blood) } }
                        character.bgmId?.let { item { InfoChip("Bangumi #$it", AppIcons.MoreHorizontal) } }
                        character.anilistId?.let { item { InfoChip("AniList #$it", AppIcons.MoreHorizontal) } }
                    }
                }
            }
        }
        if (showFullName || original != null || (settings.characterShowMetadata && aliases.isNotEmpty())) {
            item {
                DetailCard(title = if (showFullName || original != null) "角色姓名" else "角色别名") {
                    if (showFullName) Text(character.displayName, fontWeight = FontWeight.Medium)
                    original?.let { Text("原名 · $it", Modifier.padding(vertical = 2.dp)) }
                    if (settings.characterShowMetadata) aliases.forEach { (label, value) ->
                        Text("$label · $value", Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
        item {
            DetailCard(title = "作品与声优", action = { TextButton(onClick = onLinkWork) { Text("关联作品") } }) {
                Text("按作品绑定这位角色的声优", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (works.isEmpty()) Text("先关联作品，再绑定声优。", Modifier.padding(top = 12.dp))
                works.take(3).forEach { work ->
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Column {
                            Text(work.anime.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            work.roleName?.takeIf(String::isNotBlank)?.let {
                                Text("作品内称谓：$it", style = MaterialTheme.typography.bodySmall)
                            }
                            Text(work.voiceActor?.takeIf(String::isNotBlank)?.let { "声优：$it" } ?: "尚未绑定声优",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { onEditVoiceActor(work) }) {
                            Text(if (work.voiceActor.isNullOrBlank()) "绑定声优" else "编辑声优")
                        }
                    }
                }
                if (works.size > 3) {
                    TextButton(onClick = onShowAllWorks, modifier = Modifier.fillMaxWidth()) { Text("查看全部 ${works.size} 部作品") }
                }
            }
        }
        character.summary?.takeIf(String::isNotBlank)?.let { summary ->
            item {
                DetailCard(title = "角色简介") {
                    Text(summary, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        item {
            DetailCard(
                title = "角色标签",
                action = { TextButton(onClick = onEditTags) { Text("编辑") } },
            ) {
                if (tags.isEmpty()) {
                    Text("还没有角色标签", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(tags, key = CharacterTagEntity::id) { tag ->
                            DisplayPill(tag.name, icon = AppIcons.Hash)
                        }
                    }
                }
            }
        }
        if (settings.characterShowRating) {
            item {
                DetailCard(
                    title = "我的评价",
                    action = { TextButton(onClick = onEditReview) { Text("编辑") } },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            character.rating?.let { "$it / 10" } ?: "未评分",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    character.review?.takeIf(String::isNotBlank)?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it)
                    }
                }
            }
        }
        if (settings.characterShowMetadata && infoboxRows.isNotEmpty()) {
            item {
                DetailCard(title = "更多资料") {
                    infoboxRows.take(10).forEach { (key, value) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(key, Modifier.width(100.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = onDeleteCharacter, modifier = Modifier.fillMaxWidth()) {
                Icon(AppIcons.DeleteForever, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("永久删除角色")
            }
        }
    }
}

@Composable
private fun DetailCard(
    title: String,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                action?.invoke()
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun InfoChip(text: String, icon: com.animeow.app.ui.icons.IconGlyph) {
    DisplayPill(text, icon = icon)
}

@Composable
private fun CharacterWorksTab(
    works: List<CharacterWorkItem>,
    onLinkWork: () -> Unit,
    onUnlinkWork: (Long) -> Unit,
    onEditVoiceActor: (CharacterWorkItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.testTag("character-works"),
        contentPadding = PaddingValues(18.dp, 14.dp, 18.dp, 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FilledTonalButton(onClick = onLinkWork, modifier = Modifier.fillMaxWidth()) {
                Icon(AppIcons.Link, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("关联资料库作品")
            }
        }
        if (works.isEmpty()) {
            item { EmptySection("还没有关联作品", "可将动画或书籍与这位角色关联。") }
        } else {
            items(works, key = { it.anime.id }) { work ->
                WorkCard(work, onUnlink = { onUnlinkWork(work.anime.id) }, onEditVoiceActor = { onEditVoiceActor(work) })
            }
        }
    }
}

@Composable
internal fun WorkCard(item: CharacterWorkItem, onUnlink: () -> Unit, onEditVoiceActor: () -> Unit) {
    var confirm by remember(item.anime.id, item.voiceActor, item.roleName) { mutableStateOf(false) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("解除与《${item.anime.title}》的关联？") },
        text = { Text("该作品中的称谓与声优绑定会一并移除，角色档案和作品都保留。") },
        confirmButton = { TextButton(onClick = { confirm = false; onUnlink() }) { Text("解除关联") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(width = 54.dp, height = 76.dp).clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            ) {
                item.anime.coverUrl?.let {
                    AsyncImage(it, item.anime.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(item.anime.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.voiceActor?.takeIf(String::isNotBlank)?.let { "声优：$it" } ?: "尚未绑定声优",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    item.roleName?.takeIf(String::isNotBlank)?.let { "作品内称谓：$it" } ?: subjectTypeDisplayName(item.anime.subjectType),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onEditVoiceActor, contentPadding = PaddingValues(0.dp)) {
                    Text(if (item.voiceActor.isNullOrBlank()) "绑定声优" else "编辑声优")
                }
            }
            IconButton(onClick = { confirm = true }) { Icon(AppIcons.Close, contentDescription = "移除关联") }
        }
    }
}

@Composable
private fun CharacterRelationsTab(
    center: CharacterEntity,
    relations: List<CharacterRelationItem>,
    onAddRelation: () -> Unit,
    onEditRelation: (CharacterRelationItem) -> Unit,
    onDeleteRelation: (Long) -> Unit,
    onCharacterClick: (Long) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(18.dp, 14.dp, 18.dp, 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FilledTonalButton(onClick = onAddRelation, modifier = Modifier.fillMaxWidth()) {
                Icon(AppIcons.Hub, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("添加角色关系")
            }
        }
        item {
            CharacterRelationGraph(center, relations, onCharacterClick)
        }
        if (relations.isEmpty()) {
            item { EmptySection("关系星图还是空的", "添加亲友、宿敌、搭档或自定义关系。") }
        } else {
            items(relations, key = { it.relation.id }) { relation ->
                ElevatedCard(Modifier.fillMaxWidth().clickable {
                    onCharacterClick(relation.relatedCharacterId)
                }, shape = MaterialTheme.shapes.large) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CharacterPortrait(
                            CharacterEntity(id = relation.relatedCharacterId, name = relation.displayName,
                                imageUrl = relation.relatedImageUrl,
                                imageDisplayMode = relation.relatedImageDisplayMode),
                            Modifier.size(52.dp),
                        )
                        val fromCenter = relation.relation.sourceCharacterId == center.id
                        val first = if (fromCenter) center.displayName else relation.displayName
                        val second = if (fromCenter) relation.displayName else center.displayName
                        val edge = relation.relation
                        val pair = if (edge.sourceRole == null && edge.targetRole == null) "$first ↔ $second" else "$first → $second"
                        Column(Modifier.weight(1f)) {
                            Text(pair, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOfNotNull(edge.roleOf(edge.sourceCharacterId).takeIf(String::isNotBlank),
                                    edge.roleOf(edge.targetCharacterId).takeIf(String::isNotBlank), "强度 ${edge.strength}/5").distinct().joinToString(" · "),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            relation.relation.note?.let {
                                Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column {
                            IconButton(onClick = { onEditRelation(relation) }) {
                                Icon(AppIcons.Edit, contentDescription = "编辑关系")
                            }
                            var confirm by remember(relation) { mutableStateOf(false) }
                            if (confirm) AlertDialog(
                                onDismissRequest = { confirm = false },
                                title = { Text("解除角色关系？") },
                                text = { Text("$pair\n只删除这条关系及关系备注，保留两个角色与作品。") },
                                confirmButton = { TextButton(onClick = { confirm = false; onDeleteRelation(relation.relation.id) }) { Text("解除关系") } },
                                dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
                            )
                            IconButton(onClick = { confirm = true }) {
                                Icon(AppIcons.Close, contentDescription = "删除关系")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySection(title: String, subtitle: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun birthdayText(character: CharacterEntity): String? {
    val month = character.birthMonth
    val day = character.birthDay
    return when {
        character.birthYear != null && month != null && day != null -> "${character.birthYear}年${month}月${day}日"
        month != null && day != null -> "${month}月${day}日"
        character.birthYear != null -> "${character.birthYear}年"
        else -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CharacterCustomizationSheet(
    settings: AppearanceSettings,
    onLayoutSelected: (CharacterLayout) -> Unit,
    onImageAlignmentSelected: (CharacterImageAlignment) -> Unit,
    onShowMetadataChanged: (Boolean) -> Unit,
    onShowRatingChanged: (Boolean) -> Unit,
    onVisualEdit: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("定制角色中心", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (onVisualEdit != null) {
                    TextButton(onClick = onVisualEdit) { Text("实景编辑") }
                }
            }
            Text("设置会即时生效并写入完整备份。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("布局方式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CharacterLayout.entries.filter { it != CharacterLayout.ADAPTIVE }.forEach { layout ->
                FilterChip(
                    selected = settings.characterLayout == layout,
                    onClick = { onLayoutSelected(layout) },
                    label = { Text(layout.displayName) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text("图片显示范围", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("高比例图片截取显示的位置，默认顶部以保留头部", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CharacterImageAlignment.entries.forEach { alignment ->
                FilterChip(
                    selected = settings.characterImageAlignment == alignment,
                    onClick = { onImageAlignmentSelected(alignment) },
                    label = { Text(alignment.displayName) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ToggleRow("显示作品、关系与标签计数", settings.characterShowMetadata, onShowMetadataChanged)
            ToggleRow("显示个人评分", settings.characterShowRating, onShowRatingChanged)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, onCheckedChange = onChanged)
    }
}

@Composable
internal fun RemoteCharacterSearchDialog(
    state: RemoteCharacterSearchState,
    onSearch: (String) -> Unit,
    onImport: (RemoteCharacter) -> Unit,
    onManualCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(state.query) }
    val matches = query.trim() == state.query
    val maySearch = query.isNotBlank() && (!matches || !state.isSearching)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从 Bangumi 添加角色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("角色姓名") },
                    leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { onSearch(query) }, enabled = maySearch) {
                            Icon(AppIcons.Search, contentDescription = "搜索")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    !matches || state.query.isEmpty() -> Text("输入中文、日文或英文姓名后搜索。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.isSearching -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
                    state.results.isEmpty() -> Text("没有匹配的角色，可尝试原名或手动创建。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.results, key = RemoteCharacter::sourceKey) { character ->
                            ElevatedCard(
                                Modifier.fillMaxWidth().animatedPressClick(
                                    onClickLabel = "导入${character.displayName}",
                                ) { onImport(character) },
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier.size(58.dp).clip(MaterialTheme.shapes.medium)
                                            .background(MaterialTheme.colorScheme.secondaryContainer),
                                    ) {
                                        character.imageUrl?.let {
                                            AsyncImage(it, character.displayName, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(character.displayName, fontWeight = FontWeight.SemiBold)
                                        if (character.name != character.displayName) {
                                            Text(character.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text("${character.source.label} #${character.id}", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary)
                                        character.summary?.takeIf(String::isNotBlank)?.let {
                                            Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Icon(AppIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSearch(query) }, enabled = maySearch) { Text("搜索") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onManualCreate) { Text("手动创建") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun CharacterEditorDialog(
    character: CharacterEntity,
    isNew: Boolean,
    onSave: suspend (CharacterEntity) -> Unit,
    onDismiss: () -> Unit,
    onRestoreSourceImage: (suspend () -> String)? = null,
) {
    var name by rememberSaveable(character.id, isNew) { mutableStateOf(character.name) }
    var nameCn by rememberSaveable(character.id, isNew) { mutableStateOf(character.nameCn.orEmpty()) }
    var imageUrl by rememberSaveable(character.id, isNew) { mutableStateOf(character.imageUrl.orEmpty()) }
    var imageDisplayMode by rememberSaveable(character.id, isNew) { mutableStateOf(character.imageDisplayMode) }
    var gender by rememberSaveable(character.id, isNew) { mutableStateOf(character.gender.orEmpty()) }
    var summary by rememberSaveable(character.id, isNew) { mutableStateOf(character.summary.orEmpty()) }
    var pendingImage by rememberSaveable(character.id, isNew) { mutableStateOf<String?>(null) }
    var cropSource by rememberSaveable(character.id, isNew) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { cropSource = uri.toString(); error = null }
    }
    cropSource?.let { source ->
        com.animeow.app.ui.community.ImageCropDialog(
            imageUrl = source,
            cropShape = com.animeow.app.ui.community.CropShape.Rectangle,
            title = "裁剪角色图片",
            squarePngSize = 1024,
            onConfirm = { uri -> imageUrl = uri.toString(); pendingImage = imageUrl; cropSource = null },
            onDismiss = { cropSource = null },
        )
    }
    if (cropSource == null) ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (isNew) "手动创建角色" else "编辑角色资料", style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { OutlinedTextField(name, { name = it }, enabled = !busy, label = { Text("原名 *") }, modifier = Modifier.fillMaxWidth()) }
                item { OutlinedTextField(nameCn, { nameCn = it }, enabled = !busy, label = { Text("中文名") }, modifier = Modifier.fillMaxWidth()) }
                item {
                    OutlinedButton(enabled = !busy, onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, modifier = Modifier.fillMaxWidth()) { Text("选择并裁剪本地图片") }
                    if (imageUrl.startsWith("file:") || imageUrl.startsWith("content:") || imageUrl.startsWith("animeow-cover:")) {
                        Text(if (pendingImage != null) "已选择图片，保存时复制到应用" else "使用本地图片", style = MaterialTheme.typography.bodyMedium)
                        TextButton(enabled = !busy, onClick = { imageUrl = ""; pendingImage = null }) { Text("改用图片地址") }
                    } else {
                        OutlinedTextField(imageUrl, { imageUrl = it; pendingImage = null }, enabled = !busy,
                            label = { Text("图片地址") }, modifier = Modifier.fillMaxWidth())
                    }
                    if (imageUrl != character.imageUrl.orEmpty()) {
                        TextButton(enabled = !busy, onClick = {
                            imageUrl = character.imageUrl.orEmpty(); pendingImage = null; error = null
                        }) { Text("恢复编辑前图片") }
                    }
                    if (onRestoreSourceImage != null) {
                        TextButton(enabled = !busy, onClick = {
                            busy = true; error = null
                            scope.launch {
                                try { imageUrl = onRestoreSourceImage(); pendingImage = null }
                                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (_: Exception) { error = "来源图片暂时无法读取，当前图片已保留，可稍后重试" }
                                finally { busy = false }
                            }
                        }) { Text("恢复来源图片") }
                    }
                    Text("本地图片仅随含图片的设备备份迁移，不随角色组分享。云备份默认不含图片。", style = MaterialTheme.typography.bodySmall)
                }
                item {
                    Text("图片显示方式", style = MaterialTheme.typography.labelLarge)
                    listOf(null to "沿用页面设置", "fit" to "完整显示", "crop" to "裁切填满").forEach { (mode, label) ->
                        FilterChip(
                            selected = imageDisplayMode == mode,
                            enabled = !busy,
                            onClick = { imageDisplayMode = mode },
                            label = { Text(label) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text("完整显示：透明正方形区域，竖图左右居中，横图底部对齐。",
                        style = MaterialTheme.typography.bodySmall)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CharacterPortrait(character.copy(imageUrl = imageUrl.takeIf(String::isNotBlank),
                            imageDisplayMode = imageDisplayMode), Modifier.size(120.dp))
                    }
                }
                item { OutlinedTextField(gender, { gender = it }, enabled = !busy, label = { Text("性别") }, modifier = Modifier.fillMaxWidth()) }
                item {
                    OutlinedTextField(
                        summary,
                        { summary = it },
                        enabled = !busy,
                        label = { Text("角色简介") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            try {
                                pendingImage?.let { source ->
                                    imageUrl = com.animeow.app.data.media.CoverImageStore(context)
                                        .importCharacterImage(android.net.Uri.parse(source))
                                    pendingImage = null
                                }
                                onSave(character.copy(
                                    name = name,
                                    nameCn = nameCn.takeIf(String::isNotBlank),
                                    imageUrl = imageUrl.takeIf(String::isNotBlank),
                                    imageDisplayMode = imageDisplayMode,
                                    gender = gender.takeIf(String::isNotBlank),
                                    summary = summary.takeIf(String::isNotBlank),
                                ))
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { error = "保存未完成，请检查所选图片和角色是否仍可用后重试" }
                            finally { busy = false }
                        }
                    },
                    enabled = name.isNotBlank() && !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(if (busy) "正在保存" else "保存") }
            }
        }
    }
}

@Composable
private fun CharacterReviewDialog(
    character: CharacterEntity,
    onSave: (Int?, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var rating by remember(character.id) { mutableFloatStateOf(character.rating?.toFloat() ?: 0f) }
    var review by remember(character.id) { mutableStateOf(character.review.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("评价${character.displayName}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(if (rating < 1f) "未评分" else "${rating.toInt()} / 10", style = MaterialTheme.typography.titleLarge)
                Slider(rating, { rating = it }, valueRange = 0f..10f, steps = 9)
                OutlinedTextField(
                    review,
                    { review = it },
                    label = { Text("个人评价") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(rating.toInt().takeIf { it > 0 }, review) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun CharacterTagsDialog(
    allTags: List<CharacterTagEntity>,
    selectedIds: Set<Long>,
    onSave: (Set<Long>) -> Unit,
    onCreate: (String, Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selection by remember(selectedIds) { mutableStateOf(selectedIds) }
    var newTag by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑角色标签") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            newTag,
                            { newTag = it },
                            label = { Text("新标签") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                onCreate(newTag, selection)
                                newTag = ""
                            },
                            enabled = newTag.isNotBlank(),
                        ) { Icon(AppIcons.Add, contentDescription = "创建标签") }
                    }
                }
                items(allTags, key = CharacterTagEntity::id) { tag ->
                    FilterChip(
                        selected = tag.id in selection,
                        onClick = {
                            selection = if (tag.id in selection) selection - tag.id else selection + tag.id
                        },
                        label = { Text(tag.name) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(selection) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun WorkLinkDialog(
    isLoading: Boolean,
    works: List<AnimeEntity>,
    onConfirm: (Set<Long>, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var selection by rememberSaveable(stateSaver = Saver<Set<Long>, LongArray>(
        save = { it.toLongArray() }, restore = { it.toSet() },
    )) { mutableStateOf(emptySet<Long>()) }
    var roleName by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    val titles = remember(works) { works.associate { it.id to (characterSearchKey(it.title) to characterSearchKey(it.originalTitle.orEmpty())) } }
    val filtered = remember(works, query) {
        val term = characterSearchKey(query)
        if (term.isEmpty()) works else works.filter {
            val (title, original) = titles.getValue(it.id)
            title.contains(term) || original.contains(term)
        }
    }
    val activeSelection = remember(works, selection) { selection.intersect(titles.keys) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关联作品") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    OutlinedTextField(query, { query = it }, label = { Text("搜索作品名或原名") },
                        singleLine = true, modifier = Modifier.fillMaxWidth().testTag("link-work-query"))
                }
                item {
                    OutlinedTextField(roleName, { roleName = it }, label = { Text("作品内称谓（可选）") }, modifier = Modifier.fillMaxWidth())
                }
                if (isLoading) {
                    item {
                        Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (filtered.isEmpty()) {
                    item { Text(if (works.isEmpty()) "暂无可关联的作品" else "没有匹配的作品") }
                } else {
                    items(filtered, key = AnimeEntity::id) { anime ->
                        FilterChip(
                            selected = anime.id in activeSelection,
                            onClick = { selection = if (anime.id in activeSelection) activeSelection - anime.id else activeSelection + anime.id },
                            label = {
                                Column(Modifier.padding(vertical = 6.dp)) {
                                    Text(anime.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val source = anime.originalTitle?.takeIf { it.isNotBlank() && it != anime.title }
                                    val date = anime.airDate?.takeIf(String::isNotBlank)
                                    Text(listOfNotNull(source, subjectTypeDisplayName(anime.subjectType), date).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("link-work-${anime.id}"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(activeSelection, roleName) }, enabled = !isLoading && activeSelection.isNotEmpty()) {
                Text("关联 ${activeSelection.size} 部")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun RelationWorkSyncDialog(
    state: RelationWorkSyncState,
    sourceName: String,
    targetName: String,
    onConfirm: (Set<Long>, Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var targetToSource by remember(state) {
        mutableStateOf<Set<Long>>(state.targetWorksMissingFromSource.mapTo(mutableSetOf()) { it.anime.id })
    }
    var sourceToTarget by remember(state) {
        mutableStateOf<Set<Long>>(state.sourceWorksMissingFromTarget.mapTo(mutableSetOf()) { it.anime.id })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同步关系角色的作品？") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(
                        "两位角色的作品关联不一致。取消不需要补齐的项目后再确认。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.targetWorksMissingFromSource.isNotEmpty()) {
                    item { Text("补到 $sourceName", fontWeight = FontWeight.SemiBold) }
                    items(state.targetWorksMissingFromSource, key = { "target_to_source_${it.anime.id}" }) { work ->
                        FilterChip(
                            selected = work.anime.id in targetToSource,
                            onClick = {
                                targetToSource = if (work.anime.id in targetToSource) {
                                    targetToSource - work.anime.id
                                } else targetToSource + work.anime.id
                            },
                            label = { Text(work.anime.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (state.sourceWorksMissingFromTarget.isNotEmpty()) {
                    item { Text("补到 $targetName", fontWeight = FontWeight.SemiBold) }
                    items(state.sourceWorksMissingFromTarget, key = { "source_to_target_${it.anime.id}" }) { work ->
                        FilterChip(
                            selected = work.anime.id in sourceToTarget,
                            onClick = {
                                sourceToTarget = if (work.anime.id in sourceToTarget) {
                                    sourceToTarget - work.anime.id
                                } else sourceToTarget + work.anime.id
                            },
                            label = { Text(work.anime.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(targetToSource, sourceToTarget) }) {
                Text("同步 ${targetToSource.size + sourceToTarget.size} 项")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("跳过") } },
    )
}

@Composable
private fun DeleteCharacterDialog(
    character: CharacterListItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("永久删除角色？") },
        text = {
            Text(
                "「${character.character.displayName}」将从 ${character.workCount} 部作品、${character.relationCount} 条关系、标签和角色组中移除。此操作无法撤销。",
            )
        },
        confirmButton = { Button(onClick = onConfirm) { Text("永久删除") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun DuplicateCharactersDialog(
    groups: List<List<CharacterListItem>>,
    imageAlignment: CharacterImageAlignment,
    onDelete: (CharacterListItem) -> Unit,
    onMerge: (List<CharacterListItem>, CharacterListItem) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发现 ${groups.sumOf { it.size - 1 }} 个重复角色") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                groups.forEachIndexed { index, group ->
                    item(key = "title_$index") {
                        Text("重复组 ${index + 1}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    items(group, key = { "duplicate_${it.character.id}" }) { item ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CharacterPortrait(item.character, Modifier.size(48.dp), contentAlignment = imageAlignment.toAlignment())
                                Column(Modifier.weight(1f)) {
                                    Text(item.character.displayName, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${item.workCount} 作品 · ${item.relationCount} 关系 · ID ${item.character.id}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = { onMerge(group, item) }) { Text("保留并合并") }
                                IconButton(onClick = { onDelete(item) }) {
                                    Icon(AppIcons.DeleteForever, contentDescription = "删除此重复项")
                                }
                            }
                        }
                    }
                    item(key = "divider_$index") { HorizontalDivider() }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}
