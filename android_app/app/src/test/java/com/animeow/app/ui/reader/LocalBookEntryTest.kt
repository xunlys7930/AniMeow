package com.animeow.app.ui.reader

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.animeow.app.data.reader.BookReadingStateEntity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class LocalBookEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun roundedZeroStillResumesAndNarrowActionsStayBelowChapter() {
        val initial = BookReadingStateEntity(1, localFileUri = "fixture", fileFormat = "EPUB",
            chapterTitle = "很长的章节标题".repeat(9), totalChapters = 1536, charOffset = 7, updatedAt = "")
        val state = mutableStateOf(initial)
        var opens = 0
        var picks = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.6f)) {
                    Box(Modifier.width(260.dp)) { LocalBookEntry(state.value, { opens++ }, { picks++ }) }
                }
            }
        }
        val summary = compose.onNodeWithText("EPUB · 第 1/1536 章 · 0.0%").assertIsDisplayed().getUnclippedBoundsInRoot()
        val button = compose.onNodeWithText("继续阅读").assertIsDisplayed()
        assertTrue(button.getUnclippedBoundsInRoot().top >= summary.bottom)
        button.performClick()
        compose.runOnIdle { state.value = initial.copy(charOffset = 0, chapterIndex = 0) }
        compose.onNodeWithText("开始阅读").assertIsDisplayed()
        compose.runOnIdle { state.value = initial.copy(localFileUri = null, totalChapters = 0, chapterTitle = null) }
        compose.onNodeWithText("云端记录 · 第 1 章").assertIsDisplayed()
        compose.onNodeWithText("选择电子书").performClick()
        compose.runOnIdle { assertEquals(1, opens); assertEquals(1, picks) }
    }
}
