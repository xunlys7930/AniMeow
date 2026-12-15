package com.animeow.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.animeow.app.data.local.AnimeEntity

internal val LocalReadingLabels = compositionLocalOf<Map<String, String>> { emptyMap() }

@Composable
internal fun AnimeEntity.displayStatus(): String =
    if (subjectType == "book") LocalReadingLabels.current[status] ?: status else status
