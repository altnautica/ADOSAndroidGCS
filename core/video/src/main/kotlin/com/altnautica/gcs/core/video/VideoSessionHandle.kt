package com.altnautica.gcs.core.video

import android.view.Surface
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.webrtc.EglBase
import org.webrtc.VideoSink

/**
 * Where a session's decoded pictures go. A WebRTC session hands out frames
 * to sinks drawn with a shared EGL context; a MediaCodec session decodes
 * straight into one [Surface].
 */
sealed interface VideoOutput {
    /**
     * Frames delivered to [VideoSink]s rendered with [eglContext]. A renderer
     * is added only while it holds a drawing surface: the session counts a
     * frame as shown (and reports LIVE) only when some sink received it.
     */
    interface Sinks : VideoOutput {
        val eglContext: EglBase.Context
        fun addSink(sink: VideoSink)
        fun removeSink(sink: VideoSink)
    }

    /** A decoder that renders into one surface at a time; null detaches it. */
    interface SurfaceTarget : VideoOutput {
        fun setSurface(surface: Surface?)

        /**
         * Fraction of the view's size the surface buffer is allocated at; the compositor
         * scales it up. A decoder sizes its own buffers and keeps 1; a producer that draws
         * with a software canvas asks for less, so each frame fills and copies fewer pixels.
         */
        val bufferScale: Float get() = 1f
    }
}

private val NoVideoRates: StateFlow<VideoRates?> = MutableStateFlow(null)

/** One running video session for one source. */
interface VideoSessionHandle {
    val source: VideoSource
    val state: StateFlow<VideoState>
    val output: VideoOutput

    /** Recording for this session, or null when the path cannot record. */
    val recording: VideoRecording?

    /** The last second's frame rates at each hop, for diagnostics; null where the path does not measure them. */
    val rates: StateFlow<VideoRates?> get() = NoVideoRates

    /** True while decoded pictures arrive, drawn or not; null where the path decodes only into a surface. */
    val decoding: StateFlow<Boolean>? get() = null

    /** Starts dialling; idempotent. */
    fun start()

    /** Tears the session down, releasing remote resources. Idempotent. */
    suspend fun stop()
}

/**
 * Builds sessions for the sources it understands. Bound with `@IntoSet`;
 * the first factory whose [supports] answers true wins.
 */
interface VideoSourceFactory {
    fun supports(src: VideoSource): Boolean

    /** Sources this factory claims for [node] ahead of the normal fallback order; empty for most factories. */
    fun candidates(node: NodeSummary, stream: String?): List<VideoSource> = emptyList()

    fun create(src: VideoSource): VideoSessionHandle
}

/** Recording control for one session. */
interface VideoRecording {
    val state: StateFlow<RecordingState>
    suspend fun start(): Result<Unit>
    suspend fun stop(): Result<Unit>
}

sealed interface RecordingState {
    data object Idle : RecordingState

    /** [startedAtMs] is wall-clock ms so a timer survives remounts. */
    data class Recording(val startedAtMs: Long, val target: String?) : RecordingState
    data class Failed(val reason: String) : RecordingState
}
