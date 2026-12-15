package com.animeow.app.ui.visual

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.animeow.app.data.preferences.ConfigurationProfile
import com.animeow.app.data.preferences.ConfigurationProfileRepository
import kotlinx.coroutines.CancellationException

@Composable
internal fun ProfileChoices(history: History) {
    var expanded by remember { mutableStateOf(false) }
    VisualSectionCard(
        title = "从已有方案试用",
        subtitle = "仅套用外观样式，不覆盖个人筛选与账号",
        trailing = {
            TextButton({ expanded = !expanded }) {
                Text(if (expanded) "收起" else "展开")
            }
        },
    ) {
        if (!expanded) return@VisualSectionCard
        val context = LocalContext.current
        var profiles by remember { mutableStateOf<List<ConfigurationProfile>?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(context) {
            try {
                profiles = ConfigurationProfileRepository(context).list()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failed = true
            }
        }
        when {
            failed -> Text("读取方案失败，请收起后重试", style = MaterialTheme.typography.bodySmall)
            profiles == null -> LinearProgressIndicator()
            profiles.isNullOrEmpty() -> Text("暂无已保存方案", style = MaterialTheme.typography.bodySmall)
            else -> VisualStrip {
                profiles.orEmpty().forEach { profile ->
                    OutlinedButton({
                        val source = profile.configuration
                        val current = history.current
                        history.change(VisualDraft(source.appearance, source.trackerFor(current.tracker)).onto(current))
                        expanded = false
                    }) { Text(profile.name) }
                }
            }
        }
    }
}
