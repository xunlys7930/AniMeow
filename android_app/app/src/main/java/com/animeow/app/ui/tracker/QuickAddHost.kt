package com.animeow.app.ui.tracker

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.animeow.app.data.reader.BookReaderRepository
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.IconGlyph
import com.animeow.app.ui.navigation.*
import com.animeow.app.ui.reader.BookReaderActivity
import com.animeow.app.util.userSafeMessage
import kotlinx.coroutines.launch

@Composable
internal fun rememberEbookImport(onNavigate: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ebookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching { BookReaderRepository(context).importLocalEbookAsNewWork(uri) }
                    .onSuccess { newAnimeId ->
                        onNavigate("anime/$newAnimeId")
                        context.startActivity(BookReaderActivity.intent(context, newAnimeId))
                    }
                    .onFailure { error ->
                        Toast.makeText(context, error.userSafeMessage("导入电子书失败"), Toast.LENGTH_LONG).show()
                    }
            }
        }
    }
    return { ebookPicker.launch(arrayOf("text/plain", "application/epub+zip", "application/octet-stream", "*/*")) }
}

/** The sheet belongs to this tracker entry, including while its saved navigation state is restored. */
@Composable
internal fun QuickAddHost(requests: PageActionRequests, collectionType: String = "all", onNavigate: (String) -> Unit) {
    val importEbook = rememberEbookImport(onNavigate)
    val pending by requests.pending.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (pending != PageAction.QUICK_ADD.name || lifecycle != Lifecycle.State.RESUMED) return
    fun open(route: String) {
        if (requests.consume(PageAction.QUICK_ADD)) onNavigate(route)
    }
    val preferences = LocalContext.current.getSharedPreferences("quick_add", 0)
    val editors = mapOf("anime" to EDITOR_ROUTE, "book" to BOOK_EDITOR_ROUTE, "live_action" to LIVE_EDITOR_ROUTE)
    val scoped = collectionType in editors
    val overview = !scoped
    val book = collectionType == "book"
    val film = collectionType == "live_action"
    var imports by rememberSaveable(collectionType) { mutableStateOf(false) }
    var kind by rememberSaveable(collectionType) {
        mutableStateOf(if (scoped) collectionType else preferences.getString("last_type", null)?.takeIf { it in editors } ?: "anime")
    }
    fun create() {
        preferences.edit().putString("last_type", kind).apply()
        open(editors.getValue(kind))
    }
    fun ebook() {
        if (requests.consume(PageAction.QUICK_ADD)) importEbook()
    }
    StableModalBottomSheet(onDismissRequest = { requests.consume(PageAction.QUICK_ADD) }) {
        BackHandler(enabled = imports) { imports = false }
        val mainScroll = rememberScrollState()
        val sourceScroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().verticalScroll(if (imports) sourceScroll else mainScroll)
                .navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (imports) TextButton(onClick = { imports = false }) { Text("返回") }
                Text(
                    when {
                        imports -> "从其他地方导入"
                        film -> "添加真人影视"
                        book -> "添加书籍"
                        overview -> "快速添加"
                        else -> "添加动画"
                    },
                    modifier = Modifier.padding(8.dp),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (imports) {
                if (overview || collectionType == "anime") {
                    QuickAddAction(AppIcons.Table, "B 站追番清单", "从 CSV、XLSX 或 AniMeow 分页 JSON 导入动画") { open(FOLLOW_LIST_ROUTE) }
                }
                if (book || overview) {
                    QuickAddAction(AppIcons.Sync, "从《开源阅读》同步", "本地备份、WebDAV 或局域网服务") { open(LEGADO_SYNC_ROUTE) }
                    QuickAddAction(AppIcons.FileOpen, "导入本地电子书（TXT / EPUB）", "识别章节与封面，打开阅读器", ::ebook)
                }
                QuickAddAction(AppIcons.CloudDownload, "从 Bangumi 补齐收藏", "用绑定账号对比，选择缺少的作品") {
                    open(if (overview) BANGUMI_ADD_ROUTE else "$BANGUMI_ADD_ROUTE?kind=$collectionType")
                }
                if (overview) {
                    QuickAddAction(AppIcons.CloudDownload, "导入 Bangumi 公开收藏", "按用户名预览动画与真人影视") { open(BANGUMI_IMPORT_ROUTE) }
                    QuickAddAction(AppIcons.Table, "导入 Excel / CSV", "自定义列映射并预检批量数据") { open(SPREADSHEET_TRANSFER_ROUTE) }
                }
                return@Column
            }
            val search = when {
                film -> "搜索真人影视" to "剧集、电影或特摄"
                book -> "搜索书籍资料" to "按书名查找并加入收藏"
                overview -> "搜作品加入收藏" to "查找动画、书籍或真人影视"
                else -> "搜索动画" to "查找番剧或动画电影"
            }
            QuickAddAction(AppIcons.Search, search.first, search.second) {
                open("$GLOBAL_SEARCH_ROUTE?scope=" + if (overview) "online" else collectionType)
            }
            if (book || overview) {
                QuickAddAction(AppIcons.Book, "获取小说", "从 Novelia 找可下载阅读的版本") { open(NOVELIA_ROUTE) }
            }
            if (book) QuickAddAction(AppIcons.FileOpen, "导入本地电子书（TXT / EPUB）", "从本机选文件并阅读", ::ebook)
            if (overview) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
                    listOf("anime" to "动画", "book" to "书籍", "live_action" to "真人影视").forEach { (id, name) ->
                        FilterChip(selected = kind == id, onClick = { kind = id }, label = { Text(name) })
                    }
                }
            }
            val createLabel = when (kind) {
                "live_action" -> "手动创建真人影视"
                "book" -> "创建书籍"
                else -> "手动创建动画"
            }
            QuickAddAction(AppIcons.EditNote, createLabel, "从空白表单开始", ::create)
            if (!book && !film) QuickAddAction(AppIcons.ImageSearch, "以图搜番", "上传截图识别动画与集数") { open(IMAGE_SEARCH_ROUTE) }
            QuickAddAction(AppIcons.CloudDownload, "从其他地方导入", when {
                overview -> "B 站、Bangumi、开源阅读、电子书、表格"
                !film && !book -> "B 站追番清单、Bangumi"
                book -> "开源阅读、电子书、Bangumi"
                else -> "从 Bangumi 补齐收藏"
            }) { imports = true }
        }
    }
}

@Composable
private fun QuickAddAction(
    icon: IconGlyph,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.SemiBold) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier
            .fillMaxWidth()
            .animatedPressClick(
                role = Role.Button,
                onClickLabel = "打开$title",
                onClick = onClick,
            ),
    )
}
