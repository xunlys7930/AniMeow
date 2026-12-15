package com.animeow.app.ui.preferences

import android.app.Application
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.preferences.*
import com.animeow.app.ui.theme.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomizationWorkflowUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun changedFontRequiresReviewAndApplyReturnsToTheSource() = scene("size", "文字大小") { activity, model, returns ->
        compose.onNodeWithContentDescription("文字大小").performSemanticsAction(SemanticsActions.SetProgress) { it(1.2f) }
        await { model.uiState.value.hasChanges }
        compose.onNodeWithText("查看变化").performClick()
        compose.onNodeWithText("确认本次调整").assertIsDisplayed()
        compose.onNodeWithText("原来：100%\n现在：120%").assertExists()
        assertEquals(0, returns())
        draw(activity, "font-review-light-large")
        compose.onNodeWithText("应用", substring = false).performClick()
        await { returns() == 1 }
        assertFalse(model.uiState.value.hasChanges)
        assertEquals(1.2f, runBlocking { AppearancePreferences(activity).snapshot() }.fontScale, .01f)
    }

    @Test fun undoAndDiscardKeepTheOriginalSettingsAndNestedReturnStack() = scene(null, "", dark = true) { activity, model, returns ->
        compose.onNodeWithContentDescription("文字大小").performSemanticsAction(SemanticsActions.SetProgress) { it(1.2f) }
        await { model.uiState.value.hasChanges }
        compose.onNodeWithText("撤销上一步").performClick()
        await { !model.uiState.value.hasChanges }
        compose.runOnIdle { model.setFontScale(1.3f) }
        await { model.uiState.value.hasChanges }
        compose.onNodeWithTag("customization-list").performScrollToNode(hasText("页面与卡片"))
        compose.onNodeWithText("页面与卡片").performClick()
        compose.onNodeWithText("底栏外形").performScrollTo().performClick()
        compose.onNodeWithContentDescription("返回上一级设置").performClick()
        compose.onNodeWithText("首页与详情").assertExists()
        compose.onNodeWithContentDescription("返回上一级设置").performClick()
        assertEquals(0, returns())
        compose.onNodeWithContentDescription("取消并返回").performClick()
        compose.onNodeWithText("放弃未应用的调整？").assertIsDisplayed()
        draw(activity, "discard-dark-large")
        compose.onNodeWithText("放弃调整").performClick()
        await { returns() == 1 }
        assertEquals(1f, runBlocking { AppearancePreferences(activity).snapshot() }.fontScale, .01f)
    }

    @Test fun navigationPreviewKeepsSafeBandSeparateFromUserGapAndRepairsEmptyOrder() {
        val gap = androidx.compose.runtime.mutableIntStateOf(0)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent {
                MaterialTheme {
                    NavigationPreview(
                        AppearanceSettings(navigationBarStyle = NavigationBarStyle.FLOATING,
                            navigationOrder = emptyList(), floatingBarBottomMargin = gap.intValue),
                        safeBottom = 24.dp,
                    )
                }
            }
            compose.onNodeWithTag("navigation-safe-band").assertHeightIsEqualTo(24.dp)
            fun firstBottom() = compose.onAllNodes(isSelectable())[0].fetchSemanticsNode().boundsInRoot.bottom
            val start = firstBottom()
            val safe = compose.onNodeWithTag("navigation-safe-band").fetchSemanticsNode().boundsInRoot
            assertTrue(start <= safe.top + 1f)
            compose.runOnIdle { gap.intValue = 40 }
            compose.waitForIdle()
            assertEquals(40f * compose.density.density, start - firstBottom(), 1f)
            assertEquals(safe, compose.onNodeWithTag("navigation-safe-band").fetchSemanticsNode().boundsInRoot)
            draw(activity, "navigation-safe-gap")
        }
    }

    @Test fun expandingNavigationPreviewRevealsItWithoutChangingSettings() = scene("nav", "") { _, model, _ ->
        compose.onNodeWithContentDescription("展开示意预览").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag("navigation-preview").assertIsDisplayed()
        compose.onNodeWithContentDescription("收起示意预览").performClick()
        compose.onNodeWithTag("navigation-preview").assertDoesNotExist()
        assertFalse(model.uiState.value.hasChanges)
    }

    @Test fun navbottomgapSearchOpensControlWithoutEdits() = scene("nav", "距离屏幕底部") { _, model, _ ->
        compose.mainClock.advanceTimeBy(750)
        compose.onNodeWithTag("setting-control-nav-bottom-gap").assertIsDisplayed()
        assertFalse(model.uiState.value.hasChanges)
    }

    @Test fun navigationGapCanBeAdjustedByOneDpAndStopsAtBothEnds() = scene("nav", "距离屏幕底部") { _, model, _ ->
        compose.mainClock.advanceTimeBy(750)
        compose.runOnIdle { model.setNavigationBarStyle(NavigationBarStyle.FLOATING) }
        compose.runOnIdle { model.setFloatingBarBottomMargin(0) }
        await { model.settings.value.floatingBarBottomMargin == 0 }
        val down = compose.onNodeWithContentDescription("底栏下移 1 dp")
        val up = compose.onNodeWithContentDescription("底栏上移 1 dp")
        down.assertIsNotEnabled()
        up.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("底部留白 1 dp").assertExists()
        await { model.settings.value.floatingBarBottomMargin == 1 }
        compose.runOnIdle { model.setFloatingBarBottomMargin(40) }
        await { model.settings.value.floatingBarBottomMargin == 40 }
        up.assertIsNotEnabled()
        down.performScrollTo().assertIsDisplayed().performClick()
        await { model.settings.value.floatingBarBottomMargin == 39 }
        compose.onNodeWithText("底部留白 39 dp").assertExists()
    }

    @Test fun revealingHiddenRatingIsExplicitAndUndoRestoresBothVisibilityFlags() =
        scene("cover", "评分角标透明度") { activity, model, _ ->
            val tracker = TrackerPreferences(activity)
            val original = runBlocking { tracker.snapshot() }
            try {
                runBlocking { tracker.save(original.copy(showCoverRating = false, ratingFillOpacity = 0.5f)) }
                compose.runOnIdle { model.setShowRating(false) }
                await { !model.settings.value.showRating && !model.trackerSettings.value.showCoverRating }
                compose.mainClock.advanceTimeBy(800)
                compose.onNodeWithText("在封面显示评分").performScrollTo().performClick()
                await { model.settings.value.showRating && model.trackerSettings.value.showCoverRating && model.uiState.value.canUndo }
                compose.runOnIdle { model.undo() }
                await { !model.settings.value.showRating && !model.trackerSettings.value.showCoverRating }
                assertEquals(0.5f, runBlocking { tracker.snapshot() }.ratingFillOpacity)
            } finally { runBlocking { tracker.save(original) } }
        }

    @Test fun ratingfillopacitySearchOpensControlWithoutEdits() = scene("cover", "评分角标透明度") { _, model, _ ->
        compose.mainClock.advanceTimeBy(750)
        compose.onNodeWithTag("setting-control-rating-fill-opacity").assertIsDisplayed()
        assertFalse(model.uiState.value.hasChanges)
    }

    @Test fun everyCatalogAnchorIsVisibleAndStaysInPlaceAfterTheSearchHighlight() {
        val controls = personalizationFields.values.flatten().filter { it.control != null }
        assertTrue(controls.size >= 20)
        for (field in controls) {
            val control = requireNotNull(field.control)
            scene(field.searchSection, control.aliases.first()) { _, model, _ ->
                compose.mainClock.advanceTimeBy(1000)
                val target = compose.onNodeWithTag("setting-control-${control.key}")
                val start = target.assertIsDisplayed().getUnclippedBoundsInRoot()
                compose.mainClock.advanceTimeBy(3500)
                compose.waitForIdle()
                assertEquals(control.key, start, target.assertIsDisplayed().getUnclippedBoundsInRoot())
                assertFalse(control.key, model.uiState.value.hasChanges)
            }
        }
    }

    @Test fun transitionSearchOpensExactControlWithoutChangingTheSelection() = scene("motion", "淡入淡出") { _, model, _ ->
        compose.mainClock.advanceTimeBy(750)
        compose.onNodeWithTag("setting-control-page-transition").assertIsDisplayed()
        assertFalse(model.uiState.value.hasChanges)
    }

    @Test fun progressSearchExpandsTheCardGroupWithoutChangingProgress() = scene("card", "隐藏进度") { _, model, _ ->
        compose.mainClock.advanceTimeBy(750)
        compose.onNodeWithTag("setting-control-show-progress").assertIsDisplayed()
        assertFalse(model.uiState.value.hasChanges)
    }

    @Test fun ratingAliasReachesTheNestedIconWithoutChangingSettings() = scene("card", "关掉评分星星") { _, model, _ ->
        compose.mainClock.advanceTimeBy(750)
        compose.onNodeWithTag("setting-control-rating-icon").assertIsDisplayed()
        assertFalse(model.uiState.value.hasChanges)
    }

    @Test fun exitSearchScrollsToItsControlAndAdvancedGroupsStayCollapsed() = scene("behavior", "返回退出方式", dark = true) { activity, _, _ ->
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("setting-control-exit-behavior").assertIsDisplayed()
        compose.onNodeWithText("右滑动作").assertDoesNotExist()
        draw(activity, "exit-search-dark-large")
        compose.onNodeWithText("手势与触感").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("右滑动作").assertExists()
    }

    @Test fun savedConfigurationIsConfirmedBeforePreviewAndDoesNotCreateADuplicate() = scene("profile", "") { activity, model, _ ->
        compose.onNodeWithText("配置名称").performTextInput("合成完整配置")
        compose.onNodeWithText("保存", substring = false).performScrollTo().performClick()
        await { model.uiState.value.profiles.any { it.name == "合成完整配置" } }
        compose.runOnIdle { model.setExitBehavior(ExitBehavior.DIRECT) }
        await { model.uiState.value.hasChanges }
        val count = model.uiState.value.profiles.size
        val profile = model.uiState.value.profiles.first { it.name == "合成完整配置" }
        await { !model.uiState.value.busy }
        compose.mainClock.advanceTimeBy(6000)
        await { model.uiState.value.message == null }
        compose.onNodeWithText("预览", substring = false).performScrollTo().assertIsEnabled()
        draw(activity, "configuration-before-preview")
        compose.onNodeWithText("预览", substring = false).performClick()
        await { model.uiState.value.pendingProfile != null }
        assertTrue(model.uiState.value.pendingProfileIsSaved)
        compose.onNodeWithText("应用个性化配置").assertIsDisplayed()
        compose.onNodeWithText("外观、操作、导航与页面偏好按实际差异列出；未包含的配置保留本机设置。").assertExists()
        compose.onNodeWithText("预览此配置").performClick()
        await { model.uiState.value.pendingProfile == null && !model.uiState.value.busy }
        assertEquals(count, model.uiState.value.profiles.size)
        assertEquals(profile.settings.exitBehavior, runBlocking { AppearancePreferences(activity).snapshot() }.exitBehavior)
    }

    @Test
    @Config(qualifiers = "w760dp-h360dp-xhdpi")
    fun opacitySearchIsVisibleInLandscapeWithLargeText() = scene("nav", "底栏透明度", dark = true, landscape = true) { activity, _, _ ->
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("setting-control-nav-opacity").assertIsDisplayed()
        draw(activity, "opacity-search-landscape-dark-large", 1520, 720)
    }

    @Test fun brandingSavedOutsideTheDraftSurvivesUndoAndDiscard() = scene("size", "文字大小") { activity, model, _ ->
        val branding = BrandingPreferences(activity)
        val original = runBlocking { branding.snapshot() }
        try {
            compose.runOnIdle { model.setFontScale(1.2f) }
            await { model.uiState.value.hasChanges }
            var opened = false
            compose.runOnIdle { model.openBranding { opened = true } }
            await { opened }
            runBlocking { branding.setTapToSkip(!original.tapToSkip) }
            var resumed = false
            compose.runOnIdle { model.beginDraft().invokeOnCompletion { resumed = true } }
            await { resumed }
            compose.onNodeWithText("撤销上一步").performClick()
            await { !model.uiState.value.hasChanges }
            assertEquals(1f, runBlocking { AppearancePreferences(activity).snapshot() }.fontScale, .001f)
            assertEquals(!original.tapToSkip, runBlocking { branding.snapshot() }.tapToSkip)
            var discarded = false
            compose.runOnIdle { model.discard { discarded = true } }
            await { discarded }
            assertEquals(!original.tapToSkip, runBlocking { branding.snapshot() }.tapToSkip)
        } finally { runBlocking { branding.save(original) } }
    }

    @Test fun profileComparisonNamesPageChangesAndRedactsPrivateSourceSettings() = scene("profile", "", dark = true) { activity, model, _ ->
        val profiles = ConfigurationProfileRepository(activity)
        val saved = runBlocking {
            val current = profiles.snapshotCurrent()
            profiles.save("合成配置对比", current.copy(
                appearance = current.appearance.copy(statisticsLayoutStyle = StatisticsLayoutStyle.DASHBOARD),
                tracker = current.tracker!!.copy(coverProgressAlpha = .82f),
                discovery = current.discovery!!.copy(aniListProxyUrl = "https://private.test/secret"),
            ))
        }
        try {
            compose.runOnIdle { model.applyProfile(saved) }
            await { model.uiState.value.pendingProfile != null }
            compose.onNodeWithText("应用个性化配置").assertIsDisplayed()
            compose.onNodeWithText("统计布局：经典卡片 → 档案仪表盘").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("封面进度不透明度：55% → 82%").performScrollTo().assertIsDisplayed()
            assertFalse(model.uiState.value.pendingChanges.any { it.after.contains("private.test") || it.after.contains("secret") })
            draw(activity, "am01-profile-comparison-dark-large")
            compose.onNodeWithText("取消", substring = false).performClick()
            await { model.uiState.value.pendingProfile == null }
        } finally { runBlocking { profiles.delete(saved.id) } }
    }

    @Test fun openingSettingsPreservesTwoColumnsAndQuietCanBeUndone() =
        scene(null, "", initialColumns = 2) { activity, model, _ ->
            fun read() = runBlocking { ConfigurationProfileRepository(activity).snapshotCurrent() }
            val before = read()
            assertEquals(2, before.appearance.gridColumns)
            compose.runOnIdle { model.applySuite(com.animeow.app.ui.theme.AppearanceSuite.QUIET) }
            await { model.uiState.value.canUndo && !model.uiState.value.busy }
            val preview = read()
            assertEquals(3, preview.appearance.gridColumns)
            assertEquals(com.animeow.app.data.preferences.BentoCollectionLayout.GRID, preview.tracker?.bentoCollectionLayout)
            assertEquals(before.appearance.appFontChoice, preview.appearance.appFontChoice)
            compose.runOnIdle { model.undo() }
            await { !model.uiState.value.hasChanges && !model.uiState.value.busy }
            val after = read()
            assertEquals(before.appearance.copy(frontendModeChoiceMade = true), after.appearance)
            assertEquals(before.tracker, after.tracker)
        }

    @Test fun fullSuiteUndoAndDiscardRestoreBothCardGeometryAndAppearance() = scene(null, "") { activity, model, _ ->
        val profiles = ConfigurationProfileRepository(activity)
        val original = runBlocking { profiles.snapshotCurrent() }
        compose.runOnIdle { model.applySuite(com.animeow.app.ui.theme.AppearanceSuite.GLASS) }
        await { model.uiState.value.canUndo && !model.uiState.value.busy }
        val changed = runBlocking { profiles.snapshotCurrent() }
        assertEquals(com.animeow.app.data.preferences.CardProgressPlacement.COVER_BOTTOM, changed.tracker?.progressPlacement)
        assertEquals(com.animeow.app.ui.theme.CoverTitlePosition.OVERLAY, changed.appearance.coverTitlePosition)
        compose.runOnIdle { model.undo() }
        await { !model.uiState.value.hasChanges && !model.uiState.value.busy }
        val undone = runBlocking { profiles.snapshotCurrent() }
        assertEquals(original.tracker, undone.tracker)
        // Device-local completion of the legacy interface choice is outside undo history.
        assertEquals(original.appearance.copy(frontendModeChoiceMade = true), undone.appearance)
        compose.runOnIdle { model.applySuite(com.animeow.app.ui.theme.AppearanceSuite.SAKUGA) }
        await { model.uiState.value.canUndo && !model.uiState.value.busy }
        assertEquals(com.animeow.app.data.preferences.BentoCollectionLayout.LIST, runBlocking { profiles.snapshotCurrent() }.tracker?.bentoCollectionLayout)
        var discarded = false
        compose.runOnIdle { model.discard { discarded = true } }
        await { discarded }
        val restored = runBlocking { profiles.snapshotCurrent() }
        assertEquals(original.tracker, restored.tracker)
        assertEquals(undone.appearance, restored.appearance)
    }

    @Test fun deviceChoiceMarkerDoesNotCreateAUserDraftOrUndoEntry() = scene("profile", "") { activity, model, _ ->
        val profiles = ConfigurationProfileRepository(activity)
        val saved = runBlocking {
            val current = profiles.snapshotCurrent()
            profiles.save("只有设备标记", current.copy(appearance = current.appearance.copy(frontendModeChoiceMade = true)))
        }
        try {
            compose.runOnIdle { model.applyProfile(saved) }
            await { model.uiState.value.pendingProfile != null }
            compose.onNodeWithText("预览此配置").performClick()
            await { model.uiState.value.pendingProfile == null }
            assertFalse(model.uiState.value.hasChanges)
            assertFalse(model.uiState.value.canUndo)
            assertTrue(runBlocking { AppearancePreferences(activity).snapshot() }.frontendModeChoiceMade)
        } finally { runBlocking { profiles.delete(saved.id) } }
    }

    private fun scene(section: String?, query: String, dark: Boolean = false, landscape: Boolean = false, initialColumns: Int = 3, run: (ComponentActivity, CustomizationViewModel, () -> Int) -> Unit) {
        val app = Instrumentation.newApplication(AniMeowApplication::class.java, RuntimeEnvironment.getApplication()) as AniMeowApplication
        val preferences = AppearancePreferences(app)
        val original = runBlocking { preferences.snapshot() }
        runBlocking { preferences.restore(AppearanceSettings(gridColumns = initialColumns, motionLevel = MotionLevel.NONE, navigationBarStyle = NavigationBarStyle.FLOATING)) }
        val store = ViewModelStore()
        val model = CustomizationViewModel(app, "").also { store.put("customization", it) }
        var returned = 0
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                activity.setContent { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    CompositionLocalProvider(LocalDensity provides Density(2f, 1.4f)) {
                        CustomizationScreen(onBack = { returned++ }, onBrandingRequested = {}, initialSection = section, initialQuery = query, viewModel = model)
                    }
                } }
                controller.visible()
                draw(activity, "initial-${section ?: "overview"}-${if (dark) "dark" else "light"}", if (landscape) 1520 else 720, if (landscape) 720 else 1520)
                var ready = false
                compose.runOnIdle { model.beginDraft().invokeOnCompletion { ready = true } }
                await { ready }
                run(activity, model) { returned }
            }
        } finally {
            store.clear()
            runBlocking { preferences.restore(original) }
        }
    }

    private fun await(condition: () -> Boolean) {
        compose.waitUntil(15000) { shadowOf(Looper.getMainLooper()).idle(); condition() }
    }

    private fun draw(activity: ComponentActivity, name: String, width: Int = 720, height: Int = 1520) {
        compose.waitForIdle()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val dialogRoot = WindowInspector.getGlobalWindowViews().lastOrNull { it !== root && it.isShown }
        val capture = if (dialogRoot != null && dialogRoot.width > 0 && dialogRoot.height > 0) {
            bitmap.recycle()
            Bitmap.createBitmap(dialogRoot.width, dialogRoot.height, Bitmap.Config.ARGB_8888).also { dialogRoot.draw(Canvas(it)) }
        } else bitmap.also { root.draw(Canvas(it)) }
        File("../../build/settings-polish-20261029/$name.png").apply { parentFile!!.mkdirs(); outputStream().use { capture.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        capture.recycle()
    }
}
