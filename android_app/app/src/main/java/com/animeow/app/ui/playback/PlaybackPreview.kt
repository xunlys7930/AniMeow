@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.animeow.app.ui.playback

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.inspector.frame.FrameExtractor
import com.animeow.app.data.playback.PlaybackDownloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Per-gesture sampling. Small pointer jitter reuses the last sync frame. */
internal class DragPreviewSamples {
    private var lastSuccess: Long? = null
    private var misses = 0
    val exhausted get() = misses >= 2

    fun needsFrame(targetMs: Long): Boolean =
        !exhausted && (lastSuccess?.let { kotlin.math.abs(targetMs - it) >= 1000L } ?: true)

    fun record(targetMs: Long, success: Boolean) {
        if (success) {
            lastSuccess = targetMs
            misses = 0
        } else {
            misses++
        }
    }
}

private const val FRAME_BYTES = 12L * 1024 * 1024
private const val DRAG_BYTES = 2 * FRAME_BYTES

/** Uses playback demuxers for HLS as well as MP4, without seeking the visible player. */
internal class PlaybackPreview(private val context: Context, private val session: PlaybackSession) : AutoCloseable {
    private var extractor: FrameExtractor? = null
    private val bytes = AtomicLong()
    private val dragBytes = AtomicLong()

    fun startDrag() { dragBytes.set(0) }
    val budgetExhausted get() = dragBytes.get() >= DRAG_BYTES
    @Volatile private var started = 0L

    suspend fun frame(target: Long): Bitmap? = withContext(Dispatchers.Main.immediate) {
        bytes.set(0); started = SystemClock.elapsedRealtime()
        try {
            val reader = extractor ?: run {
                // Downloads still come from local data; online previews read directly so they never
                // wait on the cache span the visible player is writing.
                val factory = if (session.offline) PlaybackDownloads.get(context).playbackFactory(session.stream.headers, true, session.downloadId)
                else DefaultHttpDataSource.Factory().setDefaultRequestProperties(session.stream.headers)
                    .setConnectTimeoutMs(10000).setReadTimeoutMs(10000)
                val bounded = DataSource.Factory {
                    val upstream = factory.createDataSource()
                    object : DataSource by upstream {
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            val remaining = minOf(FRAME_BYTES - bytes.get(), DRAG_BYTES - dragBytes.get())
                            if (remaining <= 0 || SystemClock.elapsedRealtime() - started > 8000)
                                throw IOException("Preview read budget exhausted")
                            return upstream.read(buffer, offset, minOf(length, remaining.toInt())).also {
                                if (it > 0) {
                                    bytes.addAndGet(it.toLong())
                                    dragBytes.addAndGet(it.toLong())
                                }
                            }
                        }
                    }
                }
                FrameExtractor.Builder(context, MediaItem.Builder().setUri(session.stream.url).setMimeType(session.stream.mimeType).build())
                    .setMediaSourceFactory(DefaultMediaSourceFactory(bounded))
                    .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    .setEffects(listOf(Presentation.createForHeight(135)))
                    .build().also { extractor = it }
            }
            withTimeoutOrNull(8000) {
                suspendCancellableCoroutine { continuation ->
                    val future = reader.getFrame(target.coerceAtLeast(0))
                    future.addListener({
                        if (continuation.isActive) try { continuation.resume(future.get().bitmap) }
                        catch (error: Exception) { continuation.resumeWithException(error) }
                    }, Executor { it.run() })
                    continuation.invokeOnCancellation { future.cancel(true) }
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
    override fun close() { extractor?.close(); extractor = null }
}

internal fun playbackDragTarget(start: Long, deltaX: Float, width: Int, duration: Long): Long =
    if (duration <= 0 || width <= 0) start else (start + deltaX / width * minOf(duration, 180_000L)).toLong().coerceIn(0, duration)
