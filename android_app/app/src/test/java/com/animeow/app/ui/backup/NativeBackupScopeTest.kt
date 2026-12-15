package com.animeow.app.ui.backup

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.animeow.app.data.backup.NATIVE_BACKUP_FORMAT_VERSION
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
class NativeBackupScopeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exclusionsCanBeReadBeforeExplicitExportAndCancelDoesNotOpenPicker() {
        var open by mutableStateOf(true)
        var requests = 0
        compose.setContent {
            MaterialTheme {
                if (open) NativeBackupScopeDialog({ requests++; open = false }, { open = false })
            }
        }
        compose.onNodeWithText("ZIP 格式 v$NATIVE_BACKUP_FORMAT_VERSION", substring = true).assertIsDisplayed()
        compose.onNodeWithText("分卷进度和书签只留在本机", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertEquals(0, requests)
        compose.runOnIdle { open = true }
        compose.onNodeWithText("选择保存位置").performClick()
        compose.waitForIdle()
        assertEquals(1, requests)
    }
}
