package com.animeow.app.ui.diagnostics

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.animeow.app.data.diagnostics.DiagnosticStorageStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiagnosticStorageNoticeTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun failureAndRetryRemainUsableAtLargeTextInBothThemes() {
        for (dark in listOf(false, true)) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val status = mutableStateOf(DiagnosticStorageStatus(writeFailed = true, recoveryFailed = true))
                var retries = 0
                controller.get().setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f)) {
                        MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
                                DiagnosticStorageNotice(status.value, busy = false) {
                                    retries++
                                    status.value = DiagnosticStorageStatus()
                                }
                            }
                        }
                    }
                }
                controller.visible()
                compose.waitForIdle()
                val root = controller.get().window.decorView
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1520, View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, 720, 1520)
                compose.onNodeWithText("部分日志暂未保存。").assertIsDisplayed()
                compose.onNodeWithText("部分崩溃记录暂未恢复。").assertIsDisplayed()
                val screenshot = Bitmap.createBitmap(720, 450, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(screenshot))
                val output = File("../../build/android-diagnostic-notice/${if (dark) "dark" else "light"}.png")
                requireNotNull(output.parentFile).mkdirs()
                output.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                screenshot.recycle()

                compose.onNodeWithText("重试").assertIsDisplayed().performClick()
                compose.onNodeWithText("重试").assertDoesNotExist()
                assertEquals(1, retries)
            }
        }
    }
}
