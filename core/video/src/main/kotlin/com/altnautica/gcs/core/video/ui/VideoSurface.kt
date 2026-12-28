package com.altnautica.gcs.core.video.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoState
import com.altnautica.gcs.core.video.VideoOutput
import com.altnautica.gcs.core.video.VideoSessionHandle
import com.altnautica.gcs.core.video.VideoSessionManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.flowOf
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSink

/**
 * Main feed draws on a SurfaceView; a picture-in-picture second stream on a TextureView.
 * The picture-in-picture sits in a rounded, clipped card over the main feed, and a
 * SurfaceView's surface ignores that clip (it draws square corners), so the card keeps the
 * TextureView at the cost of a window redraw per picture-in-picture frame.
 */
enum class VideoSurfaceRole { Main, Pip }

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface VideoEntryPoint {
    fun videoSessionManager(): VideoSessionManager
}

@Composable
private fun rememberVideoSessionManager(): VideoSessionManager {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        EntryPointAccessors.fromApplication(context, VideoEntryPoint::class.java).videoSessionManager()
    }
}

/**
 * Shows [source] and keeps its session alive while composed. A null source,
 * or one no factory can play, draws nothing; read [rememberVideoState] to
 * show the matching empty state over it. [onVideoView] receives the main
 * role's view while it exists (null after release), for callers that copy its
 * pixels (the cockpit's panel backdrop and frame grab): a SurfaceView for a
 * decoder, a TextureView for a software-canvas producer (`bufferScale < 1`).
 */
@Composable
fun VideoSurface(
    source: VideoSource?,
    modifier: Modifier = Modifier,
    role: VideoSurfaceRole = VideoSurfaceRole.Main,
    onVideoView: ((View?) -> Unit)? = null,
) {
    val manager = rememberVideoSessionManager()
    var handle by remember { mutableStateOf<VideoSessionHandle?>(null) }
    DisposableEffect(source, manager) {
        val lease = source?.let(manager::acquire)
        handle = lease?.handle
        onDispose {
            handle = null
            lease?.release()
        }
    }
    // Only the main role reads the property; a PiP surface never starts the read.
    val overlay = role == VideoSurfaceRole.Main && rememberRatesOverlayEnabled()
    val h = handle ?: return
    if (!overlay) {
        VideoSessionView(h, role, modifier, onVideoView)
        return
    }
    Box(modifier) {
        VideoSessionView(h, role, Modifier.fillMaxSize(), onVideoView)
        VideoRatesOverlay(h, Modifier.align(Alignment.TopCenter).padding(top = 56.dp))
    }
}

/**
 * What a view is kept for. Sessions that show the same fleet drone share one view, so a change
 * of quality or path keeps the last picture up; any other session gets a view of its own, and
 * one drone's picture never stays under another's name.
 */
private fun viewKey(handle: VideoSessionHandle): Any {
    val member = (handle.source as? VideoSource.AgentWhep)?.member
    return if (member != null && handle.output is VideoOutput.Sinks) member else handle
}

/**
 * The view for one session, or for one fleet drone ([viewKey]): when the source changes at the
 * same call site (stream tabs, main/PiP swap) the old renderer is released from
 * the old session and a new one is built for the new session, so the picture
 * on screen is always the session whose state the band reports.
 */
@Composable
internal fun VideoSessionView(
    handle: VideoSessionHandle,
    role: VideoSurfaceRole,
    modifier: Modifier,
    onVideoView: ((View?) -> Unit)? = null,
) {
    // Only the main role reports its view; a picture-in-picture view is never sampled.
    val reporter = remember { ViewReporter() }
    reporter.sink = if (role != VideoSurfaceRole.Main) null else onVideoView
    val report = reporter
    key(viewKey(handle)) {
        when (val out = handle.output) {
            is VideoOutput.Sinks -> when (role) {
                VideoSurfaceRole.Main -> SinkSurfaceView(out, modifier, report)
                VideoSurfaceRole.Pip -> SinkTextureView(out, modifier)
            }
            // A software-canvas producer (bufferScale < 1) holds the Surface's lock while it
            // waits for a free buffer. A SurfaceView checks that same lock on the UI thread when
            // it is torn down, and its buffers may never come back once the view is leaving, so
            // a view switch froze the whole flight screen. A TextureView abandons its queue on
            // destroy, which wakes the producer instead, so such producers always get one.
            is VideoOutput.SurfaceTarget -> when {
                role == VideoSurfaceRole.Main && out.bufferScale >= 1f -> TargetSurfaceView(out, modifier, report)
                else -> TargetTextureView(out, modifier, report)
            }
        }
    }
}

/** State of [source]'s session; [VideoState.NoSource] when [source] is null or unplayable. */
@Composable
fun rememberVideoState(source: VideoSource?): State<VideoState> {
    val manager = rememberVideoSessionManager()
    val flow = remember(source, manager) {
        when {
            source == null || !manager.canPlay(source) -> flowOf(VideoState.NoSource)
            else -> manager.state(source)
        }
    }
    return flow.collectAsStateWithLifecycle(VideoState.Idle)
}

/**
 * The renderer joins the session only while its surface exists, so the
 * session reports LIVE only for frames that have somewhere to draw. Our
 * holder callback runs after the renderer's own (registered in its
 * constructor), so the EGL surface is ready before the first frame arrives.
 */
@Composable
private fun SinkSurfaceView(out: VideoOutput.Sinks, modifier: Modifier, onView: ViewReporter?) {
    AndroidView(
        modifier = modifier,
        factory = { ctx: Context ->
            SurfaceViewRenderer(ctx).apply {
                init(out.eglContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                val feed = SinkFeed(this)
                tag = feed
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = feed.setDrawing(true)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) = feed.setDrawing(false)
                })
                onView?.show(this)
            }
        },
        update = { view -> (view.tag as SinkFeed).show(out) },
        onRelease = { view ->
            onView?.release(view)
            (view.tag as SinkFeed).setDrawing(false)
            view.release()
        },
    )
}

@Composable
private fun SinkTextureView(out: VideoOutput.Sinks, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx: Context ->
            val renderer = EglRenderer("pip")
            renderer.init(out.eglContext, org.webrtc.EglBase.CONFIG_PLAIN, GlRectDrawer())
            val feed = SinkFeed(renderer)
            TextureView(ctx).apply {
                tag = feed
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        renderer.setLayoutAspectRatio(w.toFloat() / h.coerceAtLeast(1))
                        renderer.createEglSurface(st)
                        feed.setDrawing(true)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                        renderer.setLayoutAspectRatio(w.toFloat() / h.coerceAtLeast(1))
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        feed.setDrawing(false)
                        renderer.releaseEglSurface { }
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        update = { view -> (view.tag as SinkFeed).show(out) },
        onRelease = { view ->
            val feed = view.tag as SinkFeed
            feed.setDrawing(false)
            (feed.sink as EglRenderer).release()
        },
    )
}

/**
 * Hands one renderer the pictures of the session it shows. Moving to another session leaves
 * the renderer's surface alone, so the last picture stays until the first new one is drawn.
 */
internal class SinkFeed(val sink: VideoSink) {
    private var out: VideoOutput.Sinks? = null
    private var drawing = false

    fun show(next: VideoOutput.Sinks) {
        if (next === out) return
        out?.removeSink(sink)
        out = next
        if (drawing) next.addSink(sink)
    }

    /** The renderer joins a session only while it has a surface to draw on. */
    fun setDrawing(on: Boolean) {
        drawing = on
        if (on) out?.addSink(sink) else out?.removeSink(sink)
    }
}

@Composable
private fun TargetSurfaceView(out: VideoOutput.SurfaceTarget, modifier: Modifier, onView: ViewReporter?) {
    AndroidView(
        modifier = modifier,
        factory = { ctx: Context ->
            SurfaceView(ctx).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = out.setSurface(holder.surface)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) = out.setSurface(null)
                })
                if (out.bufferScale < 1f) {
                    addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                        val (w, h) = scaledBufferSize(r - l, b - t, out.bufferScale)
                        if (w > 0 && h > 0) holder.setFixedSize(w, h)
                    }
                }
                onView?.show(this)
            }
        },
        onRelease = { view ->
            onView?.release(view)
            out.setSurface(null)
        },
    )
}

@Composable
private fun TargetTextureView(out: VideoOutput.SurfaceTarget, modifier: Modifier, onView: ViewReporter?) {
    AndroidView(
        modifier = modifier,
        factory = { ctx: Context ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var surface: Surface? = null

                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        applyBufferScale(st, w, h)
                        surface = Surface(st).also(out::setSurface)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = applyBufferScale(st, w, h)

                    private fun applyBufferScale(st: SurfaceTexture, w: Int, h: Int) {
                        if (out.bufferScale >= 1f) {
                            tag = VideoBufferSize(w, h)
                            return
                        }
                        val (bw, bh) = scaledBufferSize(w, h, out.bufferScale)
                        if (bw > 0 && bh > 0) {
                            st.setDefaultBufferSize(bw, bh)
                            tag = VideoBufferSize(bw, bh)
                        }
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        out.setSurface(null)
                        // Returning true abandons the queue, waking a producer blocked in
                        // lockCanvas; only then can its Surface be released without waiting
                        // on the UI thread for the lock that producer holds.
                        surface?.let { s -> Thread({ s.release() }, "video-surface-release").start() }
                        surface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
                onView?.show(this)
            }
        },
        onRelease = { view ->
            onView?.release(view)
            out.setSurface(null)
        },
    )
}

/** The pixel size of a main-role TextureView's buffer, kept as the view's tag. */
data class VideoBufferSize(val width: Int, val height: Int)

/** [view]'s buffer size when it is a main-role TextureView whose buffer is sized. */
fun videoBufferSize(view: TextureView): VideoBufferSize? = view.tag as? VideoBufferSize

/**
 * Reports the shown view to [sink]. On a session switch the new view can be
 * built before the old one is released, so a release clears the report only
 * when the released view is still the one reported.
 */
internal class ViewReporter {
    var sink: ((View?) -> Unit)? = null
    private var shown: View? = null

    fun show(view: View) {
        shown = view
        sink?.invoke(view)
    }

    fun release(view: View) {
        if (shown !== view) return
        shown = null
        sink?.invoke(null)
    }
}

/** The view size scaled by [scale], rounded to even pixels (some gralloc paths reject odd sizes). */
internal fun scaledBufferSize(width: Int, height: Int, scale: Float): Pair<Int, Int> =
    ((width * scale).toInt() and 1.inv()) to ((height * scale).toInt() and 1.inv())
