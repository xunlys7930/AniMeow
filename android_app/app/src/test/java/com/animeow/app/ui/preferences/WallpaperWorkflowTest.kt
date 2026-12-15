package com.animeow.app.ui.preferences

import android.app.Application
import android.app.Instrumentation
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.background.WallpaperAssetStore
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.preferences.ConfigurationProfileRepository
import com.animeow.app.ui.theme.AppearanceSettings
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [36], qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperWorkflowTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private fun image(): File {
        val file = File.createTempFile("sample", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    private fun job(action: () -> Job) {
        val result = compose.runOnIdle(action)
        compose.waitUntil(15_000L) { shadowOf(Looper.getMainLooper()).idle(); result.isCompleted }
        assertFalse(result.isCancelled)
    }

    @Test fun replacementUndoRemovalDiscardAndProfileReferencesPreserveActualImages() {
        val app = Instrumentation.newApplication(AniMeowApplication::class.java, context) as AniMeowApplication
        val files = WallpaperAssetStore(app)
        val source = image()
        val prefs = AppearancePreferences(app)
        val profiles = ConfigurationProfileRepository(app)
        val before = runBlocking { prefs.snapshot() }
        val first = runBlocking { files.importWallpaper(Uri.fromFile(source)) }
        val unrelated = runBlocking { files.importWallpaper(Uri.fromFile(source)) }
        val initial = before.copy(backgroundImagePath = first)
        runBlocking { prefs.restore(initial) }
        val store = ViewModelStore()
        val model = CustomizationViewModel(app, "").also { store.put("wallpaper", it) }
        fun current() = runBlocking { prefs.snapshot().backgroundImagePath }
        val saved = runBlocking { profiles.saveCurrent("本机保留") }
        try {
            job(model::beginDraft)
            job { model.importWallpaper(Uri.fromFile(source)) }
            val next = requireNotNull(current())
            assertNotEquals(first, next)
            assertNotNull(files.resolve(first))
            job(model::undo)
            assertEquals(first, current())
            assertNotNull(files.resolve(first))
            assertNull(files.resolve(next))
            job(model::removeWallpaper)
            assertNull(current())
            assertNotNull(files.resolve(first))
            job { model.discard {} }
            assertEquals(first, current())
            assertNotNull(files.resolve(first))
            job(model::beginDraft)
            val shared = File(context.cacheDir, "shared.json")
            runBlocking { profiles.export(Uri.fromFile(shared), "外部", profiles.snapshotCurrent().forAppearanceSharing()) }
            job { model.importProfile(Uri.fromFile(shared)) }
            assertEquals(first, model.uiState.value.pendingProfile?.settings?.backgroundImagePath)
            compose.runOnIdle { model.dismissImport() }
            job(model::removeWallpaper)
            job { model.commit {} }
            assertNull(current())
            assertNotNull(files.resolve(saved.settings.backgroundImagePath))
            assertNotNull(files.resolve(unrelated))
            job { model.applyProfile(saved) }
            job(model::confirmImport)
            assertEquals(first, current())
            assertNotNull(files.resolve(current()))
        } finally {
            store.clear()
            runBlocking { prefs.restore(before); profiles.delete(saved.id) }
            source.delete()
        }
    }

    @Test fun previewCompositesBothSlidersAndExposesZeroVisibility() {
        coil.Coil.reset()
        val image = image()
        var opacity = -1f
        var overlay = -1f
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            MaterialTheme(colorScheme = lightColorScheme(background = Color.White)) {
                Column {
                    WallpaperAdjustments(image, AppearanceSettings(backgroundImageOpacity = 1f, backgroundDimOverlay = 0f),
                        { opacity = it }, {}, { overlay = it })
                }
            }
        }
        fun green(): Int {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            return try {
                view.draw(android.graphics.Canvas(bitmap))
                android.graphics.Color.green(bitmap.getPixel(view.width / 2, 48))
            } finally { bitmap.recycle() }
        }
        fun slider(label: String, value: Float) {
            compose.onNodeWithContentDescription(label).performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
            compose.waitForIdle()
        }
        compose.waitForIdle()
        compose.waitUntil(15_000) {
            shadowOf(Looper.getMainLooper()).idle()
            green() < 10
        }
        slider("壁纸不透明度", 0.5f)
        assertEquals(0.5f, opacity, 0.01f)
        assertTrue(green() in 120..135)
        slider("页面遮罩浓度", 0.5f)
        assertEquals(0.5f, overlay, 0.01f)
        assertTrue(green() in 185..198)
        slider("页面遮罩浓度", 1f)
        assertEquals(255, green())
        compose.onNodeWithText("遮罩已完全盖住壁纸", substring = true).assertExists()
        slider("壁纸不透明度", 0f)
        compose.onNodeWithText("不透明度为 0%", substring = true).assertExists()
    }

    @Test @Config(sdk = [30]) fun legacyDeviceKeepsButCannotEditUnsupportedBlur() {
        val image = image()
        compose.setContent {
            MaterialTheme {
                Column { WallpaperAdjustments(image, AppearanceSettings(backgroundImageBlur = 15), {}, { fail() }, {}) }
            }
        }
        compose.onNodeWithContentDescription("壁纸高斯模糊").assertDoesNotExist()
        compose.onNodeWithText("壁纸模糊需要 Android 12", substring = true).assertExists()
    }
}
