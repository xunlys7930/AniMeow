package com.animeow.app.ui.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.IconGlyph
import com.animeow.app.ui.icons.Playback
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun playbackFullscreenInsets() = WindowInsets.displayCutout
    .union(WindowInsets.navigationBarsIgnoringVisibility)
    .union(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackOverlay(
    title: String, position: Long, duration: Long, playing: Boolean, locked: Boolean, fullScreen: Boolean,
    dragging: Float?, togglePlay: () -> Unit, seekBack: () -> Unit, seekForward: () -> Unit,
    toggleFullScreen: () -> Unit, toggleLock: () -> Unit, back: () -> Unit, episodes: () -> Unit,
    sources: () -> Unit, settings: () -> Unit, next: () -> Unit, hasNext: Boolean, ratio: () -> Unit,
    drag: (Float) -> Unit, dragFinished: () -> Unit, speed: Float = 1f, interaction: () -> Unit = {},
    buffered: Long = 0L, danmakuEnabled: Boolean = true, toggleDanmaku: () -> Unit = {},
    danmakuSettings: () -> Unit = interaction, quickDanmaku: () -> Unit = interaction,
    speedSettings: () -> Unit = settings,
) {
    val timeStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = PlaybackTabularNumbers)
    val tokens = playbackTokens()
    val controlsInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBars)
    Box(Modifier.fillMaxSize().then(if (fullScreen) Modifier.windowInsetsPadding(controlsInsets) else Modifier)) {
        if (locked) {
            VideoControl(AppIcons.Unlock, "解锁触控", toggleLock, Modifier.align(Alignment.CenterEnd).padding(8.dp))
            return@Box
        }

        Row(
            Modifier.fillMaxWidth().align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.77f), Color.Transparent)))
                .then(if (fullScreen) Modifier else Modifier.windowInsetsPadding(
                    WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top),
                ))
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VideoControl(AppIcons.Back, if (fullScreen) "退出横屏" else "返回详情", back)
            Text(title, Modifier.weight(1f).padding(horizontal = 4.dp), color = Color.White, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (fullScreen) VideoSystemStatus()
            else DanmakuToggle(danmakuEnabled, toggleDanmaku, interaction, danmakuSettings)
            VideoControl(AppIcons.Settings, "播放设置", settings)
        }

        val playIcon = if (playing) AppIcons.Playback.Pause else AppIcons.Playback.Play
        val playLabel = if (playing) "暂停" else "播放"
        if (fullScreen) {
            VideoControl(AppIcons.Lock, "锁定触控", toggleLock, Modifier.align(Alignment.CenterStart).padding(start = 8.dp))
        } else {
            VideoControl(playIcon, playLabel, togglePlay, Modifier.align(Alignment.Center), prominent = true)
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))))
            .padding(horizontal = 6.dp)) {
            val fraction = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            val loaded = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
            val positionLabel = playbackTime(dragging?.let { (it * duration).toLong() } ?: position)
            val durationLabel = playbackTime(duration)
            val compact = !fullScreen && LocalDensity.current.fontScale < 1.3f
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = if (compact) 0.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (compact) "$positionLabel\n$durationLabel" else "$positionLabel / $durationLabel",
                    color = Color.White, style = timeStyle, softWrap = false)
                Slider(value = fraction, onValueChange = drag, onValueChangeFinished = dragFinished, enabled = duration > 0,
                    thumb = { Box(Modifier.size(if (dragging != null) 13.dp else 10.dp).background(Color.White, CircleShape)) },
                    track = {
                        Canvas(Modifier.fillMaxWidth().height(if (dragging != null) 5.dp else 3.dp)) {
                            val corners = CornerRadius(size.height / 2f)
                            drawRoundRect(Color.White.copy(alpha = 0.24f), cornerRadius = corners)
                            if (loaded > 0f) drawRoundRect(Color.White.copy(alpha = 0.45f), size = Size(size.width * loaded, size.height), cornerRadius = corners)
                            if (fraction > 0f) drawRoundRect(tokens.progress, size = Size(size.width * fraction, size.height), cornerRadius = corners)
                        }
                    },
                    modifier = Modifier.weight(1f).padding(start = 8.dp).height(32.dp).semantics {
                        contentDescription = "播放进度"
                        if (duration > 0) customActions = listOf(
                            CustomAccessibilityAction("后退") { seekBack(); true },
                            CustomAccessibilityAction("快进") { seekForward(); true },
                        )
                    },
                )
                if (compact) {
                    VideoPill("${speed}×", speedSettings)
                    VideoControl(AppIcons.Playback.Fullscreen, "全屏", toggleFullScreen)
                }
            }
            if (fullScreen) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    VideoControl(playIcon, playLabel, togglePlay)
                    VideoControl(AppIcons.Playback.Next, "下一集", next, enabled = hasNext)
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        VideoPill("选集", episodes)
                        VideoPill("线路", sources)
                        VideoPill("${speed}×", speedSettings)
                        DanmakuToggle(danmakuEnabled, toggleDanmaku, interaction, danmakuSettings)
                        VideoPill("发弹幕", quickDanmaku)
                        VideoPill("弹幕设置", danmakuSettings)
                        VideoControl(AppIcons.Crop, "切换画面比例", ratio)
                    }
                    VideoControl(AppIcons.Playback.ExitFullscreen, "退出全屏", toggleFullScreen)
                }
            } else if (!compact) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    VideoPill("${speed}×", speedSettings)
                    VideoControl(AppIcons.Playback.Fullscreen, "全屏", toggleFullScreen)
                }
            }
        }
    }
}

@Composable
private fun DanmakuToggle(enabled: Boolean, toggle: () -> Unit, discussion: () -> Unit, settings: () -> Unit) {
    val label = if (enabled) "关闭弹幕" else "开启弹幕"
    VideoIconButton(toggle, Modifier.semantics {
        customActions = listOf(
            CustomAccessibilityAction("弹幕与讨论") { discussion(); true },
            CustomAccessibilityAction("弹幕设置") { settings(); true },
        )
    }) {
        Row(Modifier.background(playbackTokens().drawer, CircleShape).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(painterResource(if (enabled) AppIcons.Playback.Danmaku else AppIcons.Playback.DanmakuOff), label, Modifier.size(16.dp), Color.White)
            Box(Modifier.size(5.dp).background(if (enabled) Color(0xFF66D8AD) else Color.White.copy(alpha = 0.45f), CircleShape))
        }
    }
}

@Composable
private fun VideoPill(label: String, action: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClick = action).padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
        Text(label, Modifier.background(playbackTokens().drawer, CircleShape).padding(horizontal = 8.dp, vertical = 5.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = PlaybackTabularNumbers), softWrap = false)
    }
}

@Composable
private fun VideoIconButton(action: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    IconButton(onClick = action, modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp), enabled = enabled) {
        content()
    }
}

@Composable
private fun VideoControl(icon: Int, label: String, action: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, prominent: Boolean = false) {
    VideoIconButton(action, modifier, enabled) {
        Icon(painterResource(icon), label, Modifier.background(playbackTokens().drawer, CircleShape)
            .padding(if (prominent) 10.dp else 6.dp).size(if (prominent) 24.dp else 20.dp),
            tint = if (enabled) Color.White else Color.LightGray.copy(alpha = 0.58f))
    }
}

@Composable
private fun VideoControl(icon: IconGlyph, label: String, action: () -> Unit, modifier: Modifier = Modifier) {
    VideoIconButton(action, modifier) {
        AppIcon(icon, label, Modifier.background(playbackTokens().drawer, CircleShape).padding(6.dp).size(20.dp), tint = Color.White, preserveTint = true)
    }
}

@Composable
private fun VideoSystemStatus() {
    val context = LocalContext.current
    val format = remember(context) { DateFormat.getTimeFormat(context) }
    var time by remember(format) { mutableStateOf(format.format(Date())) }
    var battery by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(context, format) {
        fun update(intent: Intent?) {
            time = DateFormat.getTimeFormat(context).format(Date())
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
                battery = if (level >= 0 && scale > 0) (100L * level / scale).toInt().coerceIn(0, 100) else null
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update(intent)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        update(ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    val charge = battery
    Text(if (charge == null) time else "$time  ·  $charge%", color = Color.White,
        modifier = Modifier.background(playbackTokens().drawer, CircleShape).padding(horizontal = 8.dp, vertical = 5.dp)
            .semantics { contentDescription = if (charge == null) "当前时间 $time" else "当前时间 $time，电量 $charge%" },
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = PlaybackTabularNumbers), softWrap = false)
}

@Composable
internal fun PlaybackFeedback(message: String?, level: Pair<Boolean, Float>?, modifier: Modifier, temporarySpeed: Boolean) {
    if (message == null && level == null) return
    val tokens = playbackTokens()
    val moving = playbackMotionEnabled()
    val value = level?.second?.coerceIn(0f, 1f) ?: 0f
    val scaled = if (moving && level != null) animateFloatAsState(value, tween(130), label = "gesture level") else null
    val glow = if (moving && temporarySpeed && message != null) {
        rememberInfiniteTransition(label = "temporary speed").animateFloat(0.12f, 0.3f,
            infiniteRepeatable(tween(560), RepeatMode.Reverse), label = "speed glow")
    } else null
    Surface(modifier, color = tokens.drawer, contentColor = Color.White, shape = CircleShape) {
        if (message != null) Text(message,
            Modifier.drawBehind {
                if (temporarySpeed) drawRect(tokens.progress, alpha = glow?.value ?: 0.12f)
            }.padding(horizontal = 15.dp, vertical = 9.dp),
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = PlaybackTabularNumbers))
        else if (level != null) Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(if (level.first) AppIcons.Playback.Brightness else AppIcons.Playback.Volume),
                if (level.first) "亮度" else "音量", Modifier.size(20.dp))
            Canvas(Modifier.width(94.dp).height(3.dp)) {
                val corners = CornerRadius(size.height / 2f)
                drawRoundRect(Color.White.copy(alpha = 0.25f), cornerRadius = corners)
                val width = size.width * (scaled?.value ?: value)
                if (width > 0f) {
                    val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - width else 0f
                    drawRoundRect(tokens.progress, topLeft = androidx.compose.ui.geometry.Offset(x, 0f),
                        size = Size(width, size.height), cornerRadius = corners)
                }
            }
            Text("${(value * 100).toInt()}%", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = PlaybackTabularNumbers))
        }
    }
}
