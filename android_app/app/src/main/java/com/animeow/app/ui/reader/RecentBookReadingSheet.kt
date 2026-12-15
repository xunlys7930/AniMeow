package com.animeow.app.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animeow.app.data.reader.observeRecentBookReading
import com.animeow.app.ui.components.AppSurfaceCard
import com.animeow.app.ui.components.AppSurfaceRole
import com.animeow.app.ui.components.StableModalBottomSheet
import com.animeow.app.ui.components.animatedPressClick
import com.animeow.app.ui.components.motionAnimateItem
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentBookReadingSheet(onDismiss: () -> Unit, onOpenAnimeDetail: (Long) -> Unit) {
    val context = LocalContext.current
    val entries by remember(context) { observeRecentBookReading(context, 30) }
        .collectAsStateWithLifecycle(initialValue = null)
    val timeFormat = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault()).withZone(ZoneId.systemDefault()) }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "heading") {
                Text("最近阅读", style = MaterialTheme.typography.titleLarge)
            }
            if (entries.isNullOrEmpty()) {
                item(key = "empty") { Text(if (entries == null) "正在读取" else "暂无阅读记录。") }
            }
            items(entries.orEmpty(), key = { it.key }) { entry ->
                AppSurfaceCard(
                    role = AppSurfaceRole.SECONDARY_CONTAINER,
                    shape = MaterialTheme.shapes.large,
                    modifier = motionAnimateItem(Modifier.fillMaxWidth(), enableFade = false),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().animatedPressClick(onClick = {
                            onDismiss()
                            if (entry.hasFile) {
                                context.startActivity(BookReaderActivity.intent(context, entry.animeId, entry.volumeId))
                            } else {
                                onOpenAnimeDetail(entry.animeId)
                            }
                        }).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(entry.volumeLabel ?: entry.title, style = MaterialTheme.typography.titleSmall)
                            if (entry.volumeLabel != null) Text(entry.title, style = MaterialTheme.typography.bodyMedium)
                            val detail = entry.volumeLabel?.let { entry.description.removePrefix("$it · ") } ?: entry.description
                            val description = if (!entry.hasFile && entry.volumeId != null) {
                                "$detail · 需重新下载"
                            } else detail
                            Text(description, style = MaterialTheme.typography.bodySmall)
                            entry.readAt?.let {
                                Text(timeFormat.format(it), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text(
                            if (entry.hasFile) "续读" else "查看详情",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
