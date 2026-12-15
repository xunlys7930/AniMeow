package com.animeow.app.ui.reader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.reader.NovelSource
import com.animeow.app.data.reader.NoveliaDetail
import com.animeow.app.data.reader.NoveliaEdition
import com.animeow.app.data.reader.NoveliaFile
import com.animeow.app.data.reader.NoveliaHttpException
import com.animeow.app.data.reader.NoveliaTitle
import com.animeow.app.data.reader.NoveliaVolume
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel
import java.io.File
import java.net.SocketException
import java.time.LocalDate
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoveliaScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun copyrightNoticeReturnsTheNextDayUnlessPermanentlyDismissed() {
        val context = RuntimeEnvironment.getApplication()
        val today = LocalDate.of(2026, 12, 3)
        val preferences = NoveliaNoticePreferences(context)
        assertTrue(preferences.shouldShow(today))
        preferences.accept(false, today)
        assertFalse(NoveliaNoticePreferences(context).shouldShow(today))
        assertTrue(preferences.shouldShow(today.plusDays(1)))
        preferences.accept(true, today.plusDays(1))
        preferences.accept(false, today.plusDays(1))
        assertFalse(NoveliaNoticePreferences(context).shouldShow(today.plusDays(2)))
    }

    @Test
    fun bookDetailOpensNoveliaWithTheTitleAndKeepsLegadoSync() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val title = "狼与香辛料 & 狼と香辛料"
            var searchTitle = ""
            var syncOpened = false
            controller.get().setContent {
                MaterialTheme {
                    BookReadingEntryButton(
                        anime = AnimeEntity(title = title, subjectType = "book", createdAt = "2026-12-03T00:00:00Z"),
                        onOpenNovelia = { searchTitle = it },
                        onOpenLegadoSync = { syncOpened = true },
                    )
                }
            }
            controller.visible()
            compose.onNodeWithText("获取小说").assertIsDisplayed().performClick()
            assertEquals(title, searchTitle)
            compose.onNodeWithText("从《开源阅读》同步").assertIsDisplayed().performClick()
            assertEquals(true, syncOpened)
        }
    }

    @Test
    fun searchErrorsDistinguishConnectionHttpAndResponseFormat() {
        val fallback = "搜索失败"
        assertEquals("当前网络无法连接 Novelia，可切换网络后重试。", noveliaFailureMessage(SocketException("reset"), fallback))
        assertEquals("Novelia 请求过于频繁，请稍后再试。", noveliaFailureMessage(NoveliaHttpException(429), fallback))
        assertEquals("暂时无法读取 Novelia 返回的内容，请稍后再试。", noveliaFailureMessage(JSONException("HTML"), fallback))
        assertEquals("Mojimoon 请求过于频繁，请稍后再试。", noveliaFailureMessage(NoveliaHttpException(429), fallback, NovelSource.MOJIMOON))
    }

    @Test
    fun sourcePickerKeepsTheQueryAndShowsTheSelectedSourcesVolumeState() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val book = NoveliaTitle("1054", "搜索命中的作品", "", NovelSource.MOJIMOON)
            val state = mutableStateOf(NoveliaUiState(query = "测试轻小说"))
            controller.get().setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f), LocalMotionLevel provides MotionLevel.NONE) {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        NoveliaContent(
                            state = state.value,
                            volumes = emptyList(),
                            readableIds = emptySet(),
                            onBack = {},
                            onQueryChange = {},
                            onSearch = {},
                            onOpen = { state.value = state.value.copy(detail = NoveliaDetail(it, "", emptyList(), emptyList())) },
                            onCancel = {},
                            onDownload = { _, _ -> },
                            onSourceChange = { state.value = state.value.copy(source = it, results = listOf(book)) },
                        )
                    }
                }
            }
            controller.visible()
            compose.onNodeWithText("Novelia").assertIsSelected()
            compose.onNodeWithText("Mojimoon").performClick().assertIsSelected()
            compose.onNodeWithText("书名、作者或编号").assertIsDisplayed()
            compose.onNodeWithText("测试轻小说", substring = false).assertIsDisplayed()
            val root = controller.get().window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1520, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 720, 1520)
            compose.waitForIdle()
            val bitmap = Bitmap.createBitmap(720, 1520, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val output = File("../../build/android-novelia/source-picker-dark.png")
            output.parentFile.mkdirs()
            output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            compose.onNodeWithText("搜索命中的作品").assertIsDisplayed().performClick()
            compose.onNodeWithText("这部作品暂无已发布的重制卷。").assertIsDisplayed()
        }
    }

    @Test
    fun quickResumeChoosesMostRecentlyReadAvailableEdition() {
        val first = NoveliaVolume(1, "work", "v1", "第一卷", "sakura", lastReadAt = "2026-12-01T12:00:00Z")
        val second = first.copy(id = 2, remoteName = "v2", lastReadAt = "2026-12-01T12:00:00.250Z")
        val unread = first.copy(id = 3, remoteName = "v3", lastReadAt = null)
        val volumes = listOf(first, second, unread)
        assertEquals(second, latestReadableNoveliaVolume(volumes, setOf(1, 2, 3)))
        assertEquals(first, latestReadableNoveliaVolume(volumes, setOf(1, 3)))
        assertNull(latestReadableNoveliaVolume(volumes, setOf(3)))
    }

    @Test
    fun narrowScreenKeepsTranslationActionUsableAtLargeText() {
        val editions = listOf(NoveliaEdition("sakura", "Sakura"), NoveliaEdition("gpt", "GPT"))
        val file = NoveliaFile("volume.epub", "第一卷　日文标题较长的轻小说机翻译本", editions)
        val detail = NoveliaDetail(
            book = NoveliaTitle("novel", "测试小说", "原題"),
            author = "测试作者",
            published = listOf("第一卷"),
            files = listOf(file),
        )
        for (dark in listOf(false, true)) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                var selected: Pair<NoveliaFile, NoveliaEdition>? = null
                val saved = NoveliaVolume(1, detail.book.id, file.volumeId, file.title, editions[0].id)
                val screenState = mutableStateOf(NoveliaUiState(detail = detail))
                val savedVolumes = mutableStateOf(emptyList<NoveliaVolume>())
                val readableIds = mutableStateOf(emptySet<Long>())
                controller.get().setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f)) {
                        MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                            NoveliaContent(
                                state = screenState.value,
                                volumes = savedVolumes.value,
                                readableIds = readableIds.value,
                                onBack = {},
                                onQueryChange = {},
                                onSearch = {},
                                onOpen = {},
                                onCancel = {},
                                onDownload = { selectedFile, edition -> selected = selectedFile to edition },
                            )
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
                compose.waitForIdle()
                compose.onNodeWithText("出版卷目").assertIsDisplayed()
                compose.onNodeWithText("Sakura · 下载").assertIsDisplayed().performClick()
                assertEquals(file to editions[0], selected)

                val bitmap = Bitmap.createBitmap(720, 1520, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                val output = File("../../build/android-novelia/volumes-${if (dark) "dark" else "light"}.png")
                output.parentFile.mkdirs()
                output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()

                compose.runOnIdle { savedVolumes.value = listOf(saved) }
                compose.onNodeWithText("Sakura · 重新下载").assertIsDisplayed()
                compose.runOnIdle {
                    screenState.value = screenState.value.copy(workingLabel = "正在下载", activeDownload = saved.downloadKey)
                }
                compose.onNodeWithText("Sakura · 下载中").assertIsDisplayed()
                compose.runOnIdle {
                    screenState.value = screenState.value.copy(workingLabel = null, activeDownload = null, failedDownload = saved.downloadKey)
                }
                compose.onNodeWithText("Sakura · 重试").assertIsDisplayed().performClick()
                compose.runOnIdle {
                    screenState.value = screenState.value.copy(failedDownload = null)
                    readableIds.value = setOf(saved.id)
                }
                compose.onNodeWithText("Sakura · 已下载 · 阅读").assertIsDisplayed()
                compose.runOnIdle {
                    savedVolumes.value = listOf(
                        saved.copy(chapterTitle = "Start", progressPermille = 123),
                        saved.copy(id = 2, translator = editions[1].id, chapterTitle = "第三章", progressPermille = 670),
                    )
                    readableIds.value = setOf(saved.id, 2L)
                }
                compose.onNodeWithText("正文起点 · 12.3%").assertIsDisplayed()
                compose.onNodeWithText("第三章 · 67%").assertIsDisplayed()
                compose.onNodeWithText("GPT · 已下载 · 阅读").performClick()
                assertEquals(file to editions[1], selected)
            }
        }
    }
}
