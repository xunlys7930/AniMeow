package com.animeow.app.ui.icons

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.BuildConfig
import com.animeow.app.R
import com.animeow.app.data.branding.BrandingAssetStore
import com.animeow.app.data.branding.BrandingSettings
import com.animeow.app.data.branding.LauncherIcon
import com.animeow.app.data.branding.LauncherIconManager
import com.animeow.app.data.preferences.BrandingPreferences
import com.animeow.app.ui.branding.BrandingSplash
import com.animeow.app.ui.theme.AniMeowTheme
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.MotionLevel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class BrandingAssetsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun iconAssetsMatchManifestAndPreviews() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(R.drawable.app_icon, context.applicationInfo.icon)
        LauncherIcon.entries.forEach { icon ->
            val component = ComponentName(context.packageName, "${BuildConfig.APP_NAMESPACE}.${icon.aliasName}")
            val activity = context.packageManager.getActivityInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS)
            assertNotNull(context.getDrawable(icon.previewResource))
            val colorResource = icon.backgroundResource
            if (colorResource == null) {
                assertEquals(icon.previewResource, activity.icon)
            } else {
                val drawable = context.getDrawable(activity.icon) as AdaptiveIconDrawable
                val expected = when (icon) {
                    LauncherIcon.MINT_GREEN -> "#DDF2E7"
                    LauncherIcon.MIST_BLUE -> "#DEECFA"
                    LauncherIcon.LAVENDER -> "#EBE1F6"
                    else -> error(icon.name)
                }
                assertEquals(Color.parseColor(expected), context.getColor(colorResource))
                assertEquals(context.getColor(colorResource), (drawable.background as ColorDrawable).color)
            }
        }
    }

    @Test fun switchingEveryOptionPersistsAndKeepsOneLauncherEntry() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = BrandingPreferences(context)
        val previous = preferences.snapshot().launcherIcon
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        try {
            // Begin from the default even if an earlier run selected another icon.
            preferences.setLauncherIcon(LauncherIcon.DEFAULT)
            LauncherIcon.entries.filterNot { it == LauncherIcon.DEFAULT }.plus(LauncherIcon.DEFAULT).forEach { icon ->
                preferences.setLauncherIcon(icon)
                val restored = BrandingPreferences(context).snapshot().launcherIcon
                assertEquals(icon, restored)
                LauncherIconManager(context).reconcile(restored)
                val entries = context.packageManager.queryIntentActivities(launcherIntent, 0)
                assertEquals(icon.displayName, 1, entries.size)
                assertEquals("${BuildConfig.APP_NAMESPACE}.${icon.aliasName}", entries.single().activityInfo.name)
            }
        } finally {
            preferences.setLauncherIcon(previous)
        }
    }

    @Test fun upgradeFromRetiredAliasKeepsALauncherEntry() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = BrandingPreferences(context)
        val manager = LauncherIconManager(context)
        val packageManager = context.packageManager
        val retired = ComponentName(context.packageName, "${BuildConfig.APP_NAMESPACE}.icon_mint")
        val default = ComponentName(context.packageName, "${BuildConfig.APP_NAMESPACE}.icon_default")
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        try {
            manager.reconcile(LauncherIcon.DEFAULT)
            packageManager.setComponentEnabledSetting(retired, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            packageManager.setComponentEnabledSetting(default, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            val previous = packageManager.queryIntentActivities(launcherIntent, 0).single().activityInfo
            assertEquals(retired.className, previous.name)
            assertEquals(R.drawable.app_icon, previous.icon)

            manager.reconcile(LauncherIcon.fromStorage("mint"))
            val current = packageManager.queryIntentActivities(launcherIntent, 0).single().activityInfo
            assertEquals(default.className, current.name)
        } finally {
            manager.reconcile(preferences.snapshot().launcherIcon)
        }
    }

    @Test fun importedSplashSurvivesCleanupLoadsAndCanBeSkipped() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = File(context.cacheDir, "branding-native-test.png")
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        val art = requireNotNull(context.getDrawable(LauncherIcon.DEFAULT.previewResource))
        art.setBounds(0, 0, 432, 432); art.draw(Canvas(bitmap))
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val store = BrandingAssetStore(context)
        val path = store.importSplash(Uri.fromFile(source))
        store.cleanupSplashFiles(path)
        val imported = requireNotNull(BrandingAssetStore(context).resolve(path))
        val finished = mutableStateOf(false)
        compose.setContent {
            AniMeowTheme(AppearanceSettings()) {
                BrandingSplash(BrandingSettings(customSplashEnabled = true, splashImagePath = path, splashDurationMillis = 5_000),
                    imported, MotionLevel.NONE, onFinished = { finished.value = true })
            }
        }
        compose.onNodeWithContentDescription("自定义启动封面").assertIsDisplayed()
        compose.waitUntil(10_000) {
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo))
                .fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
        assertFalse("The image must load instead of immediately taking the error exit", finished.value)
        val capture = compose.onRoot().captureToImage().asAndroidBitmap()
        val output = File(context.getExternalFilesDir(null), "icon-qa/splash-native.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { capture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("跳过").performClick()
        compose.runOnIdle { assertTrue(finished.value) }
    }
}
