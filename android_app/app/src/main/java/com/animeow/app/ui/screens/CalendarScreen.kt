package com.animeow.app.ui.screens

import com.animeow.app.ui.theme.LocalContentDensity
import com.animeow.app.ui.navigation.PageAction
import com.animeow.app.ui.navigation.PageActionRequests
import com.animeow.app.ui.navigation.HandlePageAction

import com.animeow.app.ui.icons.AppIcons

import com.animeow.app.ui.navigation.LocalFloatingNavigationInset

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.animeow.app.ui.visual.LocalVisual
import com.animeow.app.ui.visual.Part
import com.animeow.app.ui.visual.VisualScroll
import com.animeow.app.ui.visual.visual
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import com.animeow.app.ui.icons.AppIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.animeow.app.ui.components.StableModalBottomSheet as ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import com.animeow.app.ui.components.AniMeowCoverImage
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.preferences.CalendarContentDensity
import com.animeow.app.data.preferences.CalendarDisplaySettings
import com.animeow.app.data.preferences.CalendarMarkerStyle
import com.animeow.app.data.preferences.CalendarModule
import com.animeow.app.data.preferences.CalendarPagePreset
import com.animeow.app.ui.anime.EpisodeBackfillDialog
import com.animeow.app.ui.anime.EpisodeBackfillSnackbar
import com.animeow.app.ui.calendar.CalendarEvent
import com.animeow.app.ui.calendar.CalendarEventType
import com.animeow.app.ui.calendar.CalendarMode
import com.animeow.app.ui.calendar.CalendarUiState
import com.animeow.app.ui.calendar.CalendarViewModel
import com.animeow.app.ui.calendar.CalendarBackfillWorkPicker
import com.animeow.app.ui.calendar.BroadcastScheduleSheet
import com.animeow.app.ui.calendar.MissingDateItem
import com.animeow.app.ui.calendar.MissingDateKind
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.WatchDatePicker
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import com.animeow.app.ui.components.motionFadeOut
import com.animeow.app.ui.components.motionFadeThroughSpec
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.CalendarLayoutPreset
import com.animeow.app.util.prefixedUserError
import com.animeow.app.util.runCatchingCancellable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CalendarScreen(
    modifier: Modifier = Modifier,
    settings: AppearanceSettings,
    pageActions: PageActionRequests? = null,
    onAnimeClick: (Long) -> Unit = {},
    onEditAnime: (Long) -> Unit = {},
    onCalendarLayoutPresetSelected: (CalendarLayoutPreset) -> Unit = {},
    initialWatchDate: LocalDate? = null,
    initialEventId: String? = null,
    onOpenWatchRecord: (CalendarEvent) -> Unit = {},
    viewModel: CalendarViewModel = viewModel(),
) {
    val visual = LocalVisual.current
    val settings = visual?.draft?.appearance ?: settings
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clock = com.animeow.app.ui.calendar.rememberLocalCalendarDay()
    LaunchedEffect(clock, viewModel) { viewModel.syncClock(clock) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var recordToEdit by remember { mutableStateOf<CalendarEvent?>(null) }
    val onEditRecord: (CalendarEvent) -> Unit = { recordToEdit = it }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showCustomization by rememberSaveable { mutableStateOf(false) }
    var showMissingDates by rememberSaveable { mutableStateOf(false) }
    var showBroadcasts by rememberSaveable { mutableStateOf(false) }
    var backfillDate by rememberSaveable { mutableStateOf<String?>(null) }
    var backfillAnimeId by rememberSaveable { mutableStateOf<Long?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    HandlePageAction(pageActions, PageAction.CUSTOMIZE_CALENDAR) { showCustomization = true }
    val onDeleteRecord: (Long) -> Unit = { recordId ->
        scope.launch {
            runCatchingCancellable { viewModel.deleteWatchRecord(recordId) }
                .onSuccess { snackbarHostState.showSnackbar("观看记录已删除") }
                .onFailure { error ->
                    snackbarHostState.showSnackbar(prefixedUserError("删除失败", error))
                }
        }
    }

    LaunchedEffect(settings.activeCalendarLayoutPreset) {
        viewModel.setMode(
            when (settings.activeCalendarLayoutPreset) {
                CalendarLayoutPreset.MONTH -> CalendarMode.MONTH
                CalendarLayoutPreset.AGENDA -> CalendarMode.AGENDA
                CalendarLayoutPreset.WEEK, CalendarLayoutPreset.WEEK_AGENDA -> CalendarMode.WEEK
            },
        )
    }
    LaunchedEffect(initialWatchDate, initialEventId) {
        initialWatchDate?.let { viewModel.openWatchDate(it, initialEventId) }
    }
    if (state.focusRequested) CalendarWatchFocus(state, viewModel::dismissWatchTarget)
    LaunchedEffect(state.repairState.message) {
        state.repairState.message?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.clearRepairMessage()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            CalendarControls(
                state = state,
                onPrevious = viewModel::previousPeriod,
                onNext = viewModel::nextPeriod,
                onToday = viewModel::jumpToday,
            )
            CalendarActionRow(
                state = state,
                onModeSelected = { mode ->
                    viewModel.setMode(mode)
                    // Reuse the existing per-interface preference, including the customization sheet.
                    onCalendarLayoutPresetSelected(when (mode) {
                        CalendarMode.MONTH -> CalendarLayoutPreset.MONTH
                        CalendarMode.WEEK -> CalendarLayoutPreset.WEEK
                        CalendarMode.AGENDA -> CalendarLayoutPreset.AGENDA
                    })
                },
                onFiltersRequested = { showFilters = true },
                onCustomizationRequested = { showCustomization = true },
                onMissingDatesRequested = { showMissingDates = true },
                onBroadcastsRequested = { showBroadcasts = true },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${state.selectedDate.monthValue} 月 ${state.selectedDate.dayOfMonth} 日",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { backfillDate = state.selectedDate.toString() }) { Text("按日期补录") }
            }
            AnimatedVisibility(
                visible = state.displaySettings.showLegend,
                enter = motionFadeIn(),
                exit = motionFadeOut(),
            ) {
                CalendarLegend(state.displaySettings.enabledEventTypes)
            }
            PermissionCards(
                needsNotificationPermission = needsNotificationPermission && state.hasReminders,
                onRequestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            )
            AnimatedContent(
                targetState = state.mode,
                modifier = Modifier.weight(1f).visual(Part.CALENDAR_VIEW),
                transitionSpec = {
                    motionFadeThroughSpec(settings.motionLevel, enterMillis = 220, exitMillis = 154)
                },
                label = "calendar_mode",
            ) { mode ->
                when (mode) {
                    CalendarMode.MONTH -> MonthContent(state, viewModel::selectDate, onAnimeClick, onDeleteRecord, onEditRecord, onOpenWatchRecord)
                    CalendarMode.WEEK -> WeekContent(state, viewModel::selectDate, onAnimeClick, onDeleteRecord, onEditRecord, onOpenWatchRecord)
                    CalendarMode.AGENDA -> AgendaContent(state, onAnimeClick, onDeleteRecord, onEditRecord, onOpenWatchRecord)
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp + LocalFloatingNavigationInset.current),
        ) { EpisodeBackfillSnackbar(it) }
    }

    backfillDate?.let { dateText ->
        val date = LocalDate.parse(dateText)
        val works = remember(state.libraryAnimes) {
            state.libraryAnimes.filter { it.deletedAt == null && !it.subjectType.isBookSubjectType() }
        }
        val dismiss = {
            backfillDate = null
            backfillAnimeId = null
        }
        val anime = works.firstOrNull { it.id == backfillAnimeId }
        if (anime == null) {
            CalendarBackfillWorkPicker(works, date, dismiss, onSelect = { backfillAnimeId = it })
        } else {
            EpisodeBackfillDialog(
                anime = anime,
                settings = settings,
                snackbarHostState = snackbarHostState,
                scope = scope,
                onDismiss = dismiss,
                initialDate = date,
                onOpenDate = viewModel::selectDate,
            )
        }
    }

    recordToEdit?.let { event ->
        WatchDatePicker(event.date, onDismiss = { recordToEdit = null }) { date ->
            recordToEdit = null
            if (date != event.date) scope.launch {
                runCatchingCancellable { viewModel.changeWatchRecordDate(event, date) }
                    .onSuccess {
                        val action = snackbarHostState.showSnackbar(
                            message = "观看日期已改为 $date",
                            actionLabel = "查看当天",
                            withDismissAction = true,
                        )
                        if (action == SnackbarResult.ActionPerformed) viewModel.selectDate(date)
                    }
                    .onFailure { error -> snackbarHostState.showSnackbar(prefixedUserError("修改日期失败", error)) }
            }
        }
    }
    if (showFilters) {
        CalendarFilterSheet(
            settings = state.displaySettings,
            onToggle = viewModel::setEventTypeEnabled,
            onShowAll = { CalendarEventType.entries.forEach { viewModel.setEventTypeEnabled(it, true) } },
            onDismiss = { showFilters = false },
        )
    }
    if (showBroadcasts) {
        BroadcastScheduleSheet(viewModel, onAnimeClick, onDismiss = { showBroadcasts = false })
    }
    if (showCustomization) {
        CalendarCustomizationSheet(
            settings = state.displaySettings,
            currentLayoutPreset = settings.activeCalendarLayoutPreset,
            onCalendarLayoutPresetSelected = onCalendarLayoutPresetSelected,
            onPresetSelected = viewModel::applyPreset,
            onMarkerSelected = viewModel::setMarkerStyle,
            onDensitySelected = viewModel::setDensity,
            onVisualEdit = if (visual != null) ({ showCustomization = false; visual.open() }) else null,
            onShowCoversChanged = viewModel::setShowCovers,
            onShowDateCoversChanged = viewModel::setShowDateCovers,
            onShowLegendChanged = viewModel::setShowLegend,
            onModuleVisibilityChanged = viewModel::setModuleVisible,
            onMoveModule = viewModel::moveModule,
            onReset = viewModel::resetDisplaySettings,
            onDismiss = { showCustomization = false },
        )
    }
    if (showMissingDates) {
        MissingDatesSheet(
            state = state,
            onRepairAirDates = viewModel::repairMissingAirDatesOnline,
            onInferWatchDates = viewModel::inferMissingWatchDates,
            onEditAnime = { animeId ->
                showMissingDates = false
                onEditAnime(animeId)
            },
            onDismiss = { showMissingDates = false },
        )
    }
}

@Composable
private fun CalendarControls(
    state: CalendarUiState,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onPrevious) {
            Icon(AppIcons.Back, contentDescription = "上一时段")
        }
        Text(
            text = if (state.mode == CalendarMode.WEEK) {
                "${state.selectedDate.monthValue} 月 · 第 ${state.selectedDate.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear())} 周"
            } else {
                state.visibleMonth.format(DateTimeFormatter.ofPattern("yyyy 年 M 月"))
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        AssistChip(
            onClick = onToday,
            label = { Text("今天") },
        )
        IconButton(onClick = onNext) {
            Icon(AppIcons.Forward, contentDescription = "下一时段")
        }
    }
}

// One animation per selector, not one coroutine per day. A new selection interrupts
// the last animation. The first frame and system-disabled animations are fully painted.
@Composable
internal fun <T> rememberCalendarHighlight(selection: T): androidx.compose.runtime.State<Float> {
    val motion = LocalMotionLevel.current
    val spec = motionAnimationSpec<Float>(185)
    var previous by remember(motion) { mutableStateOf(selection) }
    val strength = remember(selection, motion) {
        Animatable(when {
            previous == selection || motion == MotionLevel.NONE -> 1f
            motion == MotionLevel.FULL -> 0.28f
            else -> 0.68f
        })
    }
    LaunchedEffect(strength) {
        previous = selection
        if (strength.value < 1f) strength.animateTo(1f, spec)
    }
    return strength.asState()
}

@Composable
private fun Modifier.calendarHighlight(selected: Boolean, strength: androidx.compose.runtime.State<Float>, idle: Color): Modifier {
    if (!selected) return if (idle == Color.Transparent) this else background(idle)
    val color = MaterialTheme.colorScheme.primaryContainer
    return drawBehind { drawRect(color, alpha = strength.value) }
}

@Composable
private fun CalendarActionRow(
    state: CalendarUiState,
    onModeSelected: (CalendarMode) -> Unit,
    onFiltersRequested: () -> Unit,
    onCustomizationRequested: () -> Unit,
    onMissingDatesRequested: () -> Unit,
    onBroadcastsRequested: () -> Unit,
) {
    var showMore by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val highlight = rememberCalendarHighlight(state.mode)
            CalendarMode.entries.forEach { mode ->
                val selected = state.mode == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .calendarHighlight(selected, highlight, Color.Transparent)
                        .semantics { this.selected = selected }
                        .clickable(role = Role.Tab, onClick = { onModeSelected(mode) })
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        mode.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = onBroadcastsRequested) {
                Icon(AppIcons.CloudDownload, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("追番排期")
            }
            Text(
                if (state.followingAnimes.isEmpty()) "导入新番排期" else "已订阅 ${state.followingAnimes.size} 部",
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box {
                IconButton(onClick = { showMore = true }) { Icon(AppIcons.MoreVertical, "日历更多操作") }
                DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                    DropdownMenuItem(text = { Text(if (state.hiddenEventTypeCount == 0) "事件筛选" else "事件筛选 · 隐藏 ${state.hiddenEventTypeCount} 类") }, onClick = { showMore = false; onFiltersRequested() }, leadingIcon = { Icon(AppIcons.Filter, null) })
                    DropdownMenuItem(text = { Text("补全日期 · ${state.missingDateItems.size} 部") }, onClick = { showMore = false; onMissingDatesRequested() }, leadingIcon = { Icon(AppIcons.CalendarOff, null) })
                    DropdownMenuItem(text = { Text("定制日历") }, onClick = { showMore = false; onCustomizationRequested() }, leadingIcon = { Icon(AppIcons.Tune, null) })
                }
            }
        }
    }
}

@Composable
private fun CalendarLegend(enabledTypes: Set<String>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CalendarEventType.entries.filter { it.storageKey in enabledTypes }.forEach { type ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(eventColor(type)))
                Text(type.displayName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PermissionCards(
    needsNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
) {
    if (needsNotificationPermission) {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Alarm, contentDescription = null)
                Text("允许通知后，每周更新提醒才能准时显示", modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                FilledTonalButton(onClick = onRequestNotificationPermission) { Text("允许") }
            }
        }
    }
}

@Composable
private fun MonthContent(
    state: CalendarUiState,
    onDateSelected: (LocalDate) -> Unit,
    onAnimeClick: (Long) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onEditRecord: (CalendarEvent) -> Unit,
    onOpenWatchRecord: (CalendarEvent) -> Unit = {},
) {
    val settings = state.displaySettings
    val listState = rememberLazyListState()
    VisualScroll(listState)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 12.dp * LocalContentDensity.current.scale, end = 12.dp * LocalContentDensity.current.scale, bottom = maxOf(104.dp, LocalFloatingNavigationInset.current + 16.dp)),
        verticalArrangement = Arrangement.spacedBy(densitySpacing(settings.density) * LocalContentDensity.current.scale),
    ) {
        settings.moduleOrder.filterNot(settings.hiddenModules::contains).forEach { module ->
            when (module) {
                CalendarModule.MONTH -> item("calendar-month") {
                    CalendarMonthModule(state, onDateSelected)
                }
                CalendarModule.SCHEDULE -> {
                    item("calendar-schedule-title") {
                        ModuleTitle(
                            "${state.selectedDate.monthValue} 月 ${state.selectedDate.dayOfMonth} 日",
                            "${state.selectedEvents.size} 个事件",
                        )
                    }
                    if (state.selectedEvents.isEmpty()) {
                        item("calendar-schedule-empty") { EmptyModuleMessage("当天没有记录") }
                    } else {
                        items(state.selectedEvents, key = { "selected-${it.id}" }) { event ->
                            CalendarEventCard(event, settings, onAnimeClick = onAnimeClick, onDeleteRecord = onDeleteRecord, onEditRecord = onEditRecord, onOpenWatchRecord = onOpenWatchRecord)
                        }
                    }
                }
                CalendarModule.HISTORY -> {
                    item("calendar-history-title") {
                        ModuleTitle("那年今日", "其他年份的同一天")
                    }
                    if (state.historyEvents.isEmpty()) {
                        item("calendar-history-empty") { EmptyModuleMessage("暂时没有往年记录") }
                    } else {
                        items(state.historyEvents, key = { "history-${it.id}" }) { event ->
                            CalendarEventCard(
                                event,
                                settings,
                                showDate = true,
                                onAnimeClick = onAnimeClick,
                                onDeleteRecord = onDeleteRecord,
                                onEditRecord = onEditRecord,
                                onOpenWatchRecord = onOpenWatchRecord,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthModule(state: CalendarUiState, onDateSelected: (LocalDate) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            WEEKDAY_LABELS.forEach { label ->
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        MonthGrid(state, onDateSelected)
    }
}

@Composable
internal fun MonthGrid(state: CalendarUiState, onDateSelected: (LocalDate) -> Unit) {
    val month = state.visibleMonth
    val weeks = remember(month) {
        buildList<LocalDate?> {
            repeat(month.atDay(1).dayOfWeek.value - 1) { add(null) }
            for (day in 1..month.lengthOfMonth()) add(month.atDay(day))
            while (size % 7 != 0) add(null)
        }.chunked(7)
    }
    val highlight = rememberCalendarHighlight(state.selectedDate)
    val marker = state.displaySettings.markerStyle
    val minimum = (when (state.displaySettings.density) {
        CalendarContentDensity.COMPACT -> 48.dp
        CalendarContentDensity.COMFORTABLE -> 58.dp
        CalendarContentDensity.RELAXED -> 66.dp
    } * LocalContentDensity.current.itemScale).coerceAtLeast(48.dp)
    val dateLine = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    val markerHeight = when (marker) {
        CalendarMarkerStyle.DOTS -> 5.dp
        else -> with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() } + 4.dp
    }
    val minimumDayHeight = maxOf(minimum, dateLine + markerHeight + 12.dp)
    val today = state.today
    // The parent list scrolls. A second fixed-height viewport can clip the sixth week at fractional densities.
    Column(Modifier.fillMaxWidth()) {
        weeks.forEach { week ->
            val showThumbnails = state.displaySettings.showDateCovers && week.any { day ->
                day != null && state.eventsByDate[day].orEmpty().any { !it.coverUrl.isNullOrBlank() }
            }
            val dayHeight = minimumDayHeight + if (showThumbnails) 34.dp else 0.dp
            Row(Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    Box(Modifier.weight(1f)) {
                        if (date != null) CalendarDayCell(
                            date = date,
                            events = state.eventsByDate[date].orEmpty(),
                            selected = date == state.selectedDate,
                            today = date == today,
                            highlight = highlight,
                            markerStyle = marker,
                            height = dayHeight,
                            showThumbnail = showThumbnails,
                            onClick = { onDateSelected(date) },
                        )
                    }
                }
            }
        }
    }
}

private fun calendarCount(count: Int) = if (count > 99) "99+" else count.toString()

@Composable
private fun CalendarNumber(text: String, color: Color, date: Boolean = false, bold: Boolean = false) {
    val style = if (date) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.labelSmall
    BasicText(
        text, maxLines = 1, softWrap = false,
        style = style.copy(color = color, fontWeight = if (bold) FontWeight.Bold else style.fontWeight),
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
    )
}

@Composable
private fun CalendarDateCover(events: List<CalendarEvent>) {
    val event = events.firstOrNull { !it.coverUrl.isNullOrBlank() }
    if (event == null) {
        Spacer(Modifier.height(32.dp))
    } else {
        AniMeowCoverImage(
            model = event.coverUrl, contentDescription = null, showPlaceholderLabel = false,
            modifier = Modifier.size(25.dp, 32.dp).clip(RoundedCornerShape(5.dp))
                .semantics { contentDescription = "日期封面 · ${event.title}" },
        )
    }
}

@Composable
private fun CalendarDayCell(
    date: LocalDate,
    events: List<CalendarEvent>,
    selected: Boolean,
    today: Boolean,
    highlight: androidx.compose.runtime.State<Float>,
    markerStyle: CalendarMarkerStyle,
    showThumbnail: Boolean,
    height: Dp,
    onClick: () -> Unit,
) {
    val primaryType = events.firstOrNull()?.type
    val background = when {
        markerStyle == CalendarMarkerStyle.TINT && primaryType != null -> eventColor(primaryType).copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    Column(
        modifier = Modifier
            .fillMaxWidth().height(height)
            .padding(1.dp)
            .clip(MaterialTheme.shapes.medium)
            .calendarHighlight(selected, highlight, background)
            .semantics { this.selected = selected }
            .clickable(
                role = Role.Button,
                onClickLabel = "选择 $date，共 ${events.size} 个事件",
                onClick = onClick,
            )
            .padding(horizontal = 1.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        CalendarNumber(
            date.dayOfMonth.toString(),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            date = true, bold = today || selected,
        )
        if (showThumbnail) CalendarDateCover(events)
        when (markerStyle) {
            CalendarMarkerStyle.TINT -> if (events.isNotEmpty()) {
                CalendarNumber(calendarCount(events.size), MaterialTheme.colorScheme.onSurface)
            } else Unit
            CalendarMarkerStyle.DOTS -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                events.map(CalendarEvent::type).distinct().take(3).forEach { type ->
                    Box(Modifier.size(5.dp).clip(CircleShape).background(eventColor(type)))
                }
            }
            CalendarMarkerStyle.COUNT -> if (events.isNotEmpty()) {
                val tint = eventColor(primaryType!!)
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 19.dp).clip(CircleShape)
                        .background(tint).padding(horizontal = 2.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CalendarNumber(calendarCount(events.size), if (tint.luminance() > 0.179f) Color.Black else Color.White)
                }
            } else Unit
        }
    }
}

@Composable
internal fun WeekContent(
    state: CalendarUiState,
    onDateSelected: (LocalDate) -> Unit,
    onAnimeClick: (Long) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onEditRecord: (CalendarEvent) -> Unit,
    onOpenWatchRecord: (CalendarEvent) -> Unit = {},
) {
    val start = state.selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val days = (0L..6L).map(start::plusDays)
    val showThumbnails = state.displaySettings.showDateCovers && days.any { date ->
        state.eventsByDate[date].orEmpty().any { !it.coverUrl.isNullOrBlank() }
    }
    val highlight = rememberCalendarHighlight(state.selectedDate)
    val weekHasEvents = days.any { state.eventsByDate[it].orEmpty().isNotEmpty() }
    val listState = rememberLazyListState()
    VisualScroll(listState)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 12.dp * LocalContentDensity.current.scale, end = 12.dp * LocalContentDensity.current.scale, bottom = maxOf(104.dp, LocalFloatingNavigationInset.current + 16.dp)),
        verticalArrangement = Arrangement.spacedBy(densitySpacing(state.displaySettings.density) * LocalContentDensity.current.scale),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                days.forEach { date ->
                    val selected = date == state.selectedDate
                    val eventCount = state.eventsByDate[date].orEmpty().size
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(MaterialTheme.shapes.medium)
                            .calendarHighlight(selected, highlight, MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .semantics { this.selected = selected }
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "选择 $date，共 $eventCount 个事件",
                                onClick = { onDateSelected(date) },
                            )
                            .padding(vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val ink = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        CalendarNumber(WEEKDAY_LABELS[date.dayOfWeek.value - 1], ink)
                        CalendarNumber(date.dayOfMonth.toString(), ink, date = true, bold = true)
                        if (showThumbnails) CalendarDateCover(state.eventsByDate[date].orEmpty())
                        if (weekHasEvents) {
                            CalendarNumber(
                                if (eventCount > 0) calendarCount(eventCount) else "",
                                if (selected) ink else MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        item("week-selected-date") {
            ModuleTitle(
                "${state.selectedDate.monthValue} 月 ${state.selectedDate.dayOfMonth} 日",
                "${state.selectedEvents.size} 个事件",
            )
        }
        if (state.selectedEvents.isEmpty()) {
            item("week-selected-empty") { EmptyModuleMessage("当天没有日历事件") }
        } else {
            items(state.selectedEvents, key = CalendarEvent::id) { event ->
                CalendarEventCard(
                    event,
                    state.displaySettings,
                    onAnimeClick = onAnimeClick,
                    onDeleteRecord = onDeleteRecord,
                    onEditRecord = onEditRecord,
                    onOpenWatchRecord = onOpenWatchRecord,
                )
            }
        }
    }
}

// The agenda only shows days with events. Prefer the next date, or the last available one.
internal fun calendarAgendaPosition(groups: Map<LocalDate, List<CalendarEvent>>, day: LocalDate): Int? {
    val target = groups.keys.firstOrNull { it >= day } ?: groups.keys.lastOrNull() ?: return null
    return groups.entries.takeWhile { it.key < target }.sumOf { 1 + it.value.size }
}

@Composable
private fun AgendaContent(
    state: CalendarUiState,
    onAnimeClick: (Long) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onEditRecord: (CalendarEvent) -> Unit,
    onOpenWatchRecord: (CalendarEvent) -> Unit = {},
) {
    val groups = remember(state.index, state.visibleMonth) { state.index.agenda(state.visibleMonth) }
    val listState = rememberLazyListState()
    VisualScroll(listState)
    val selectedIndex = calendarAgendaPosition(groups, state.selectedDate)
    LaunchedEffect(state.selectedDate, selectedIndex) {
        if (selectedIndex != null) listState.scrollToItem(selectedIndex)
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 12.dp * LocalContentDensity.current.scale, end = 12.dp * LocalContentDensity.current.scale, bottom = maxOf(104.dp, LocalFloatingNavigationInset.current + 16.dp)),
        verticalArrangement = Arrangement.spacedBy(densitySpacing(state.displaySettings.density) * LocalContentDensity.current.scale),
    ) {
        if (groups.isEmpty()) {
            item { EmptyModuleMessage("本月没有日历事件") }
        } else {
            groups.forEach { (date, events) ->
                item("agenda-title-$date") {
                    ModuleTitle(
                        "${date.monthValue} 月 ${date.dayOfMonth} 日 · 周${WEEKDAY_LABELS[date.dayOfWeek.value - 1]}",
                        "${events.size} 个事件",
                    )
                }
                items(events, key = { "agenda-${it.id}" }) { event ->
                    CalendarEventCard(
                        event,
                        state.displaySettings,
                        onAnimeClick = onAnimeClick,
                        onDeleteRecord = onDeleteRecord,
                        onEditRecord = onEditRecord,
                        onOpenWatchRecord = onOpenWatchRecord,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CalendarWatchFocus(state: CalendarUiState, onDismiss: () -> Unit) {
    val event = state.focusedRecord
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("定位到的观看记录") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (event == null) {
                    Text("这条记录已移动或删除，请返回观看记录刷新。")
                } else {
                    Text(event.title, style = MaterialTheme.typography.titleMedium)
                    Text(listOfNotNull(event.date.toString(), event.time).joinToString(" · "))
                    val episode = if (event.watchRecordId != null && event.type == CalendarEventType.WATCH_FINISH)
                        "第 ${event.watchEpisode} 集 · " else ""
                    Text(episode + event.subtitle)
                    if (event.type.storageKey !in state.displaySettings.enabledEventTypes ||
                        (state.mode == CalendarMode.MONTH && CalendarModule.SCHEDULE in state.displaySettings.hiddenModules)) {
                        Text("这条记录仅在这里临时显示，日历筛选和布局保持不变。",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("查看日历") } },
    )
}

@Composable
private fun CalendarEventCard(
    event: CalendarEvent,
    settings: CalendarDisplaySettings,
    showDate: Boolean = false,
    onAnimeClick: (Long) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onEditRecord: (CalendarEvent) -> Unit,
    onOpenWatchRecord: (CalendarEvent) -> Unit = {},
) {
    val density = settings.density
    val compact = density == CalendarContentDensity.COMPACT
    val coverWidth = (46 * density.itemScale).dp
    val coverHeight = (66 * density.itemScale).dp
    var showRecordMenu by remember { mutableStateOf(false) }
    var confirmRecordDeletion by remember { mutableStateOf(false) }
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable { onAnimeClick(event.animeId) },
    ) {
        Row(
            modifier = Modifier.padding((12 * density.spacingScale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((12 * density.spacingScale).dp),
        ) {
            if (settings.showCovers && !event.coverUrl.isNullOrBlank()) {
                AniMeowCoverImage(
                    model = event.coverUrl,
                    contentDescription = null,
                    modifier = Modifier.size(coverWidth, coverHeight).clip(MaterialTheme.shapes.small)
                        .semantics { contentDescription = "日程封面 · ${event.title}" },
                    showPlaceholderLabel = false,
                )
            } else {
                Box(
                    modifier = Modifier.size((42 * density.itemScale).dp)
                        .clip(CircleShape)
                        .background(eventColor(event.type).copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(eventIcon(event.type), contentDescription = null, tint = eventColor(event.type))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(event.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        if (showDate) append("${event.date.year}/${event.date.monthValue}/${event.date.dayOfMonth} · ")
                        append(event.subtitle)
                        event.time?.let { append(" · $it") }
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                )
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(eventColor(event.type)))
            if (event.watchRecordId != null || event.watchEpisode != null) {
                Box {
                    IconButton(onClick = { showRecordMenu = true }) {
                        Icon(AppIcons.MoreVertical, contentDescription = "记录操作")
                    }
                    DropdownMenu(
                        expanded = showRecordMenu,
                        onDismissRequest = { showRecordMenu = false },
                    ) {
                        if (event.watchEpisode != null) {
                            DropdownMenuItem(
                                text = { Text("查看本集记录") },
                                onClick = {
                                    showRecordMenu = false
                                    onOpenWatchRecord(event)
                                },
                            )
                        }
                        if (event.editableRecord != null) {
                            DropdownMenuItem(
                                text = { Text("修改观看日期") },
                                onClick = {
                                    showRecordMenu = false
                                    onEditRecord(event)
                                },
                            )
                        }
                        if (event.watchRecordId != null) DropdownMenuItem(
                            text = { Text("删除这条记录", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    AppIcons.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                showRecordMenu = false
                                confirmRecordDeletion = true
                            },
                        )
                    }
                }
            }
        }
    }
    if (confirmRecordDeletion) {
        AlertDialog(
            onDismissRequest = { confirmRecordDeletion = false },
            title = { Text("删除观看记录") },
            text = {
                Text(
                    "确定删除《${event.title}》的“${event.subtitle}”吗？" +
                        "这只会移除日历记录，不会回退当前进度。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRecordDeletion = false
                        event.watchRecordId?.let(onDeleteRecord)
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRecordDeletion = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ModuleTitle(title: String, subtitle: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyModuleMessage(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f))
            .padding(vertical = 18.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                AppIcons.CalendarOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp),
            )
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CalendarFilterSheet(
    settings: CalendarDisplaySettings,
    onToggle: (CalendarEventType, Boolean) -> Unit,
    onShowAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("筛选日历事件", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("筛选会同时作用于月历标记、周视图和议程，并自动保存。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CalendarEventType.entries.forEach { type ->
                    val selected = type.storageKey in settings.enabledEventTypes
                    FilterChip(
                        selected = selected,
                        onClick = { onToggle(type, !selected) },
                        label = { Text(type.displayName) },
                        leadingIcon = { Icon(eventIcon(type), contentDescription = null) },
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onShowAll) { Text("显示全部") }
                FilledTonalButton(onClick = onDismiss) { Text("完成") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CalendarCustomizationSheet(
    settings: CalendarDisplaySettings,
    currentLayoutPreset: CalendarLayoutPreset = CalendarLayoutPreset.WEEK_AGENDA,
    onCalendarLayoutPresetSelected: (CalendarLayoutPreset) -> Unit = {},
    onPresetSelected: (CalendarPagePreset) -> Unit,
    onMarkerSelected: (CalendarMarkerStyle) -> Unit,
    onDensitySelected: (CalendarContentDensity) -> Unit,
    onVisualEdit: (() -> Unit)? = null,
    onShowCoversChanged: (Boolean) -> Unit,
    onShowDateCoversChanged: (Boolean) -> Unit,
    onShowLegendChanged: (Boolean) -> Unit,
    onModuleVisibilityChanged: (CalendarModule, Boolean) -> Unit,
    onMoveModule: (CalendarModule, Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    StableModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetGesturesEnabled = false,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxHeight(0.9f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("定制日历", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("设置自动保存，只改变日历页面", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onReset) {
                        Icon(AppIcons.Refresh, contentDescription = "恢复日历默认设置")
                    }
                    if (onVisualEdit != null) {
                        TextButton(onClick = onVisualEdit) { Text("实景编辑") }
                    }
                }
            }
            item {
                CalendarCoverControls(settings, onShowCoversChanged, onShowDateCoversChanged)
            }
            item {
                CalendarSettingsSection("默认打开视图", AppIcons.Calendar) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = currentLayoutPreset == CalendarLayoutPreset.MONTH,
                            onClick = { onCalendarLayoutPresetSelected(CalendarLayoutPreset.MONTH) },
                            label = { Text("月视图") },
                        )
                        FilterChip(
                            selected = currentLayoutPreset == CalendarLayoutPreset.WEEK || currentLayoutPreset == CalendarLayoutPreset.WEEK_AGENDA,
                            onClick = { onCalendarLayoutPresetSelected(CalendarLayoutPreset.WEEK) },
                            label = { Text("周视图") },
                        )
                        FilterChip(
                            selected = currentLayoutPreset == CalendarLayoutPreset.AGENDA,
                            onClick = { onCalendarLayoutPresetSelected(CalendarLayoutPreset.AGENDA) },
                            label = { Text("议程") },
                        )
                    }
                    Text(
                        "修改打开日历时默认进入的视图，与「展示定制」实时同步",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                CalendarSettingsSection("布局预设", AppIcons.Tune) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CalendarPagePreset.entries.filterNot { it == CalendarPagePreset.CUSTOM }.forEach { preset ->
                            FilterChip(
                                selected = settings.preset == preset,
                                onClick = { onPresetSelected(preset) },
                                label = { Text(preset.displayName) },
                            )
                        }
                    }
                    Text(settings.preset.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                CalendarSettingsSection("信息密度", AppIcons.Visibility) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CalendarContentDensity.entries.forEach { density ->
                            FilterChip(
                                selected = settings.density == density,
                                onClick = { onDensitySelected(density) },
                                label = { Text(density.displayName) },
                            )
                        }
                    }
                    Text(
                        settings.density.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                CalendarSettingsSection("日期事件标记", AppIcons.Calendar) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CalendarMarkerStyle.entries.forEach { marker ->
                            FilterChip(
                                selected = settings.markerStyle == marker,
                                onClick = { onMarkerSelected(marker) },
                                label = { Text(marker.displayName) },
                            )
                        }
                    }
                }
            }
            item {
                CalendarSettingsSection("内容显示", AppIcons.Image) {
                    CalendarSwitchRow("显示事件颜色图例", "在日历上方解释各类颜色", settings.showLegend, onShowLegendChanged)
                }
            }
            item {
                CalendarSettingsSection("模块顺序与显隐", AppIcons.Tune) {
                    settings.moduleOrder.forEachIndexed { index, module ->
                        val visible = module !in settings.hiddenModules
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(module.displayName, fontWeight = FontWeight.SemiBold)
                                    Text(module.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onMoveModule(module, -1) }, enabled = index > 0) {
                                    Icon(AppIcons.Up, contentDescription = "上移")
                                }
                                IconButton(onClick = { onMoveModule(module, 1) }, enabled = index < settings.moduleOrder.lastIndex) {
                                    Icon(AppIcons.Down, contentDescription = "下移")
                                }
                                Switch(checked = visible, onCheckedChange = { onModuleVisibilityChanged(module, it) })
                            }
                        }
                        if (index < settings.moduleOrder.lastIndex) Spacer(Modifier.height(8.dp))
                    }
                }
            }
            item {
                FilledTonalButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("完成") }
            }
        }
    }
}

@Composable
private fun CalendarSettingsSection(
    title: String,
    icon: com.animeow.app.ui.icons.IconGlyph,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        content()
    }
}

@Composable
internal fun CalendarCoverControls(settings: CalendarDisplaySettings, onAgenda: (Boolean) -> Unit, onDates: (Boolean) -> Unit) {
    CalendarSettingsSection("作品封面", AppIcons.Image) {
        CalendarSwitchRow("显示日程封面", "日程、历史回顾、追番排期与补全日期", settings.showCovers, onAgenda)
        CalendarSwitchRow("显示日期格封面", "月历和周历每天展示一张封面，保留事件标记", settings.showDateCovers, onDates)
    }
}

@Composable
private fun CalendarSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MissingDatesSheet(
    state: CalendarUiState,
    onRepairAirDates: (Set<Long>) -> Unit,
    onInferWatchDates: (Set<Long>) -> Unit,
    onEditAnime: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    StableModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetGesturesEnabled = false,
    ) {
        Column(modifier = Modifier.fillMaxHeight(0.9f)) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("待补充日期", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "${state.missingDateItems.size} 部作品需要整理。自动操作只填空值，不覆盖已有日期。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { onRepairAirDates(emptySet()) },
                        enabled = !state.repairState.isRunning && state.missingDateItems.any { MissingDateKind.AIR_DATE in it.missing },
                    ) {
                        Icon(AppIcons.CloudDownload, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("联网补全")
                    }
                    OutlinedButton(
                        onClick = { onInferWatchDates(emptySet()) },
                        enabled = !state.repairState.isRunning && state.missingDateItems.any {
                            MissingDateKind.WATCH_START in it.missing || MissingDateKind.WATCH_FINISH in it.missing
                        },
                    ) {
                        Icon(AppIcons.Magic, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("从打卡推断")
                    }
                }
                if (state.repairState.isRunning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                HorizontalDivider()
            }
            if (state.missingDateItems.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(AppIcons.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                        Text("关键日期已经补全", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("所有作品都具备当前状态需要的日期信息", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.missingDateItems, key = { it.anime.id }) { item ->
                        MissingDateCard(
                            item = item,
                            showCover = state.displaySettings.showCovers,
                            enabled = !state.repairState.isRunning,
                            onRepairAirDate = { onRepairAirDates(setOf(item.anime.id)) },
                            onInferWatchDates = { onInferWatchDates(setOf(item.anime.id)) },
                            onEdit = { onEditAnime(item.anime.id) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MissingDateCard(
    item: MissingDateItem,
    showCover: Boolean,
    enabled: Boolean,
    onRepairAirDate: () -> Unit,
    onInferWatchDates: () -> Unit,
    onEdit: () -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showCover && !item.anime.coverUrl.isNullOrBlank()) {
                AniMeowCoverImage(
                    model = item.anime.coverUrl,
                    contentDescription = item.anime.title,
                    modifier = Modifier.size(44.dp, 62.dp).clip(MaterialTheme.shapes.small),
                    showPlaceholderLabel = false,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.anime.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    item.missing.forEach { kind ->
                        Text(
                            kind.displayName,
                            modifier = Modifier.clip(CircleShape)
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            if (MissingDateKind.AIR_DATE in item.missing) {
                IconButton(onClick = onRepairAirDate, enabled = enabled) {
                    Icon(AppIcons.CloudDownload, contentDescription = "联网补全放送日期")
                }
            }
            if (MissingDateKind.WATCH_START in item.missing || MissingDateKind.WATCH_FINISH in item.missing) {
                IconButton(onClick = onInferWatchDates, enabled = enabled) {
                    Icon(AppIcons.Magic, contentDescription = "从打卡记录推断")
                }
            }
            IconButton(onClick = onEdit, enabled = enabled) {
                Icon(AppIcons.Edit, contentDescription = "手动编辑日期")
            }
        }
    }
}

@Composable
private fun eventColor(type: CalendarEventType): Color = when (type) {
    CalendarEventType.BROADCAST -> MaterialTheme.colorScheme.primary
    CalendarEventType.AIR_DATE -> MaterialTheme.colorScheme.tertiary
    CalendarEventType.WATCH_START -> MaterialTheme.colorScheme.primary
    CalendarEventType.WATCH_FINISH -> Color(0xFF3E9B55)
    CalendarEventType.WATCH_RECORD -> MaterialTheme.colorScheme.secondary
    CalendarEventType.REMINDER -> Color(0xFFE07A25)
}

private fun eventIcon(type: CalendarEventType) = when (type) {
    CalendarEventType.BROADCAST -> AppIcons.Play
    CalendarEventType.AIR_DATE -> AppIcons.Calendar
    CalendarEventType.WATCH_START -> AppIcons.Play
    CalendarEventType.WATCH_FINISH -> AppIcons.CheckCircle
    CalendarEventType.WATCH_RECORD -> AppIcons.Calendar
    CalendarEventType.REMINDER -> AppIcons.Alarm
}

private fun densitySpacing(density: CalendarContentDensity): Dp = when (density) {
    CalendarContentDensity.COMPACT -> 6.dp
    CalendarContentDensity.COMFORTABLE -> 10.dp
    CalendarContentDensity.RELAXED -> 14.dp
}

private val WEEKDAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")
