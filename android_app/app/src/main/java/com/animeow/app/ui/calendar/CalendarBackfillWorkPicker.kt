package com.animeow.app.ui.calendar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import java.time.LocalDate

@Composable
internal fun CalendarBackfillWorkPicker(
    works: List<AnimeEntity>,
    date: LocalDate,
    onDismiss: () -> Unit,
    onSelect: (Long) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(works, query) {
        val keyword = query.trim()
        works.filter {
            it.title.contains(keyword, ignoreCase = true) ||
                it.originalTitle.orEmpty().contains(keyword, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择补录作品") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("观看日期 $date")
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索已收藏的作品") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (matches.isEmpty()) {
                    Text(if (works.isEmpty()) "还没有可补录的作品" else "没有找到匹配的作品")
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 320.dp)) {
                        items(matches, key = AnimeEntity::id) { anime ->
                            ListItem(
                                headlineContent = { Text(anime.title) },
                                supportingContent = anime.originalTitle
                                    ?.takeIf { it.isNotBlank() && it != anime.title }
                                    ?.let { original -> { Text(original) } },
                                modifier = Modifier.clickable(role = Role.Button) { onSelect(anime.id) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
