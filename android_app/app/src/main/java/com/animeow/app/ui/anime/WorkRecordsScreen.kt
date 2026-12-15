package com.animeow.app.ui.anime

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.local.*
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.theme.AppearanceSettings
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter

internal val LocalWorkRecords = staticCompositionLocalOf<(() -> Unit)?> { null }

internal data class DatedCheckIn(val record: WatchRecordEntity, val date: LocalDate?, val time: LocalTime?) {
    val label: String get() = (date?.toString() ?: "日期未知") +
        (time?.let { " · 打卡于 " + it.format(DateTimeFormatter.ofPattern("HH:mm")) } ?: "")
}

internal fun workCheckIns(records: List<WatchRecordEntity>, id: Long, zone: ZoneId = ZoneId.systemDefault()): List<DatedCheckIn> =
    records.filter { it.animeId == id }.map { record ->
        val stamp = runCatching { OffsetDateTime.parse(record.recordDate).atZoneSameInstant(zone) }.getOrNull()
        DatedCheckIn(record, stamp?.toLocalDate() ?: watchRecordDate(record.recordDate, zone), stamp?.toLocalTime())
    }.sortedWith(compareByDescending<DatedCheckIn> { it.date }.thenByDescending { it.time }.thenByDescending { it.record.id })

@Composable
private fun observedCheckIns(id: Long): List<DatedCheckIn> {
    val dao = (LocalContext.current.applicationContext as AniMeowApplication).database.libraryDao()
    val records by remember(dao, id) { dao.observeWorkRecords(id) }.collectAsStateWithLifecycle(emptyList())
    val zone = com.animeow.app.ui.calendar.rememberLocalCalendarDay().zone
    return remember(records, id, zone) { workCheckIns(records, id, zone) }
}

@Composable
internal fun WorkRecordSummary(id: Long) {
    val open = LocalWorkRecords.current ?: return
    val recent = observedCheckIns(id).firstOrNull()
    if (recent != null) Text("最近一次 · 第 ${recent.record.episode} 集 · ${recent.label}")
    TextButton(onClick = open) { Text("全部记录") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkRecordsScreen(
    id: Long, episode: Int, settings: AppearanceSettings,
    onBack: () -> Unit, onWork: (Long) -> Unit, onDate: (LocalDate, String?) -> Unit,
    initialEventId: String? = null,
) {
    val dao = (LocalContext.current.applicationContext as AniMeowApplication).database.libraryDao()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var query by rememberSaveable(id) { mutableStateOf("") }
    var selected by rememberSaveable(id, episode) { mutableStateOf(episode.takeIf { it > 0 }?.toString().orEmpty()) }
    var backfill by rememberSaveable(id) { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(if (id == 0L) "选择作品" else "观看记录") }, navigationIcon = {
            IconButton(onClick = onBack) { AppIcon(AppIcons.Back, "返回") }
        })
    }, snackbarHost = { SnackbarHost(snackbar) { EpisodeBackfillSnackbar(it) } }) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        if (id == 0L) {
            val library by remember(dao) { dao.observeAnimes() }.collectAsStateWithLifecycle(emptyList())
            val matches = remember(library, query) {
                library.filter { !it.subjectType.isBookSubjectType() && it.deletedAt == null && it.title.contains(query.trim(), true) }
            }
            LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
                item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("输入作品名查找打卡") }, singleLine = true) }
                if (matches.isEmpty()) item { Text("没有匹配的动画或真人影视") }
                items(matches, key = { it.id }) { anime ->
                    TextButton(onClick = { onWork(anime.id) }) {
                        Text("${anime.title} · ${subjectTypeDisplayName(anime.subjectType)} · ${anime.airDate.orEmpty()} #${anime.id}")
                    }
                }
            }
            return@Scaffold
        }
        val current by remember(dao, id) { dao.observeAnime(id) }.collectAsStateWithLifecycle(null)
        val anime = current?.takeUnless { it.deletedAt != null || it.subjectType.isBookSubjectType() }
        if (anime == null) {
            Text("暂无可查看的作品", Modifier.padding(padding))
            return@Scaffold
        }
        val events by remember(dao, id) { dao.observeRewatch(id) }.collectAsStateWithLifecycle(null)
        val records by remember(dao, id) { dao.observeWorkRecords(id) }.collectAsStateWithLifecycle(null)
        if (events == null || records == null) {
            Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val rounds = remember(events) { watchRounds(events.orEmpty()) }
        val zone = com.animeow.app.ui.calendar.rememberLocalCalendarDay().zone
        val all = remember(records, id, zone) { workCheckIns(records.orEmpty(), id, zone) }
        val visible = remember(all, selected) { all.filter { selected.isEmpty() || it.record.episode == selected.toIntOrNull() } }
        val sections = remember(rounds, selected) {
            rounds.asReversed().filterNot { it.state == RoundState.CANCELLED }.map { round ->
                round to round.episodes.asReversed().filter { selected.isEmpty() || it.episode == selected.toIntOrNull() }
            }
        }
        val listState = rememberLazyListState()
        var located by rememberSaveable(id, initialEventId) { mutableStateOf(false) }
        LaunchedEffect(initialEventId) {
            if (initialEventId == null || located) return@LaunchedEffect
            val index = watchTargetIndex(initialEventId, sections, visible)
            if (index != null) listState.scrollToItem(index)
            located = true
            if (index == null) snackbar.showSnackbar("未找到原记录，可能已删除或撤销")
        }
        LazyColumn(modifier, state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(anime.title, style = MaterialTheme.typography.titleLarge) }
            item { RewatchPanel(anime, rounds) }
            item {
                OutlinedTextField(selected, { selected = it.filter(Char::isDigit).take(6) }, label = { Text("按集号查看") },
                    singleLine = true, trailingIcon = { if (selected.isNotEmpty()) TextButton(onClick = { selected = "" }) { Text("全部") } })
            }
            for ((round, episodes) in sections) {
                item(key = round.last.roundId) { Text(round.summary, style = MaterialTheme.typography.titleMedium) }
                items(episodes,
                    key = { "repeat-${it.id}" }) { entry ->
                    val date = watchRecordDate(entry.recordedAt, zone)
                    val time = runCatching {
                        OffsetDateTime.parse(entry.recordedAt).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
                    }.getOrNull()
                    val source = if (entry.action == "PLAYBACK") "播放自动记录" else "手动打卡"
                    val eventId = "rewatch-${entry.id}"
                    ListItem(overlineContent = if (initialEventId == eventId) ({ Text("来自日历 · ${round.label}") }) else null,
                        headlineContent = { Text("第 ${entry.episode} 集 · $source") }, supportingContent = {
                        Text(listOfNotNull(date?.toString() ?: "日期未知", time).joinToString(" · "))
                    }, trailingContent = { if (date != null) TextButton(onClick = { onDate(date, eventId) }) { Text("日历") } })
                }
            }
            item {
                Text("历史记录 · 未分轮 · ${visible.size} 条")
                Text("打卡时间不代表实际播放时间。仅有日期的记录按天显示。")
                TextButton(onClick = { backfill = true }) { Text("按日期补录") }
            }
            if (visible.isEmpty()) item {
                Text(if (all.isEmpty()) "已记录 ${anime.watchedEpisodes}/${anime.totalEpisodes.takeIf { it > 0 } ?: "未知"}，暂无逐集日期" else "本集暂无打卡")
            }
            items(visible, key = { it.record.id }) { check ->
                val eventId = "record-${check.record.id}"
                ListItem(overlineContent = if (initialEventId == eventId) ({ Text("来自日历 · 未分轮") }) else null,
                    headlineContent = { Text("第 ${check.record.episode} 集") },
                    supportingContent = { Text(check.label) },
                    trailingContent = { check.date?.let { date -> TextButton(onClick = { onDate(date, eventId) }) { Text("日历") } } })
            }
        }
        if (backfill) EpisodeBackfillDialog(anime, settings, snackbar, scope, { backfill = false },
            initialEpisode = selected.toIntOrNull()?.takeIf { it > 0 }, onOpenDate = { onDate(it, null) })
    }
}

internal fun watchTargetIndex(
    target: String,
    sections: List<Pair<WatchRound, List<RewatchEvent>>>,
    history: List<DatedCheckIn>,
): Int? {
    var index = 3 // Work title, rewatch panel and episode filter.
    for ((_, episodes) in sections) {
        index++ // Round heading.
        val offset = episodes.indexOfFirst { "rewatch-${it.id}" == target }
        if (offset >= 0) return index + offset
        index += episodes.size
    }
    val offset = history.indexOfFirst { "record-${it.record.id}" == target }
    return if (offset < 0) null else index + 1 + offset // Unassigned history heading.
}

@Composable
internal fun DetailRewatchPanel(anime: AnimeEntity) {
    if (LocalWorkRecords.current == null || anime.subjectType.isBookSubjectType()) return
    val app = LocalContext.current.applicationContext as? AniMeowApplication ?: return
    val records by remember(app, anime.id) { app.database.libraryDao().observeRewatch(anime.id) }
        .collectAsStateWithLifecycle(initialValue = null)
    records?.let { RewatchPanel(anime, remember(it) { watchRounds(it) }) }
}

@Composable
private fun RewatchPanel(anime: AnimeEntity, rounds: List<WatchRound>) {
    val last = rounds.lastOrNull()
    if (last == null && !anime.canStartRewatch()) return
    val database = (LocalContext.current.applicationContext as AniMeowApplication).database
    val scope = rememberCoroutineScope()
    var pending by remember(anime.id, last?.last?.id) { mutableStateOf<RoundAction?>(null) }
    var busy by remember(anime.id) { mutableStateOf(false) }
    var error by remember(anime.id) { mutableStateOf("") }
    val number = rounds.count { it.state != RoundState.CANCELLED } + 2
    val next = if (number == 2) "二刷" else "第 $number 轮"
    fun submit(action: RoundAction) {
        if (busy) return
        busy = true
        error = ""
        pending = null
        scope.launch {
            try {
                if (database.rewatch(anime.id, last?.last?.id, action) == null) error = "记录已变化，请核对当前轮次"
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { error = "未能保存，请重新核对记录" }
            finally { busy = false }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if (last != null && last.state != RoundState.CANCELLED) {
            val status = when (last.state) {
                RoundState.ACTIVE -> "进行中"
                RoundState.PAUSED -> "已暂停"
                RoundState.COMPLETED -> "已完成"
                else -> "已提前结束"
            }
            Text("${last.summary} · $status", style = MaterialTheme.typography.titleMedium)
            Text("已完整重看 ${rounds.count { it.state == RoundState.COMPLETED }} 轮 · 原进度独立保留")
        }
        if (last?.open == true) {
            if (last.state == RoundState.ACTIVE) {
                Button(enabled = !busy, onClick = { submit(RoundAction.MANUAL) }) {
                    Text("${last.label} · 记录第 ${last.episodes.size + 1} 集")
                }
                TextButton(enabled = !busy, onClick = { submit(RoundAction.PAUSE) }) { Text("暂停本轮") }
            } else TextButton(enabled = !busy, onClick = { submit(RoundAction.RESUME) }) { Text("继续本轮") }
            if (last.episodes.isEmpty()) TextButton(enabled = !busy, onClick = { submit(RoundAction.CANCEL) }) { Text("取消空轮") }
            else TextButton(enabled = !busy, onClick = { pending = RoundAction.END }) { Text("提前结束本轮") }
        } else if (anime.canStartRewatch()) {
            OutlinedButton(enabled = !busy, onClick = { pending = RoundAction.START }) { Text("开始$next") }
        }
        if (last?.accepts(RoundAction.UNDO) == true) {
            TextButton(enabled = !busy, onClick = { submit(RoundAction.UNDO) }) { Text("撤销${last.label}第 ${last.episodes.size} 集") }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
    pending?.let { action ->
        val start = action == RoundAction.START
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (start) "开始$next？" else "提前结束本轮？") },
            text = { Text(if (start) "首刷 ${anime.watchedEpisodes}/${anime.totalEpisodes} 和原记录都会保留。本轮从 0/${anime.totalEpisodes} 开始，不会回退 Bangumi 进度。请使用本轮按钮记集。跨端同步暂未验证。" else "保留已记录的集数，不计为完整重看。结束后不能继续本轮。") },
            confirmButton = { TextButton(onClick = { submit(action) }) { Text(if (start) "确认开始" else "确认结束") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("返回") } },
        )
    }
}
