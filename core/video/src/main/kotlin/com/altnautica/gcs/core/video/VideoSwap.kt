package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest

/** The source on screen; [tookOver] when it replaced a playing stream of the same drone with a picture ready. */
data class ShownSource(val source: VideoSource?, val tookOver: Boolean)

/**
 * The source to show for each [wanted] one. Another stream of the same fleet drone (more or
 * less quality, or the path it now arrives by) is dialled out of sight while the present one
 * stays on screen, and takes over with its first decoded picture, or at once when the present
 * one stops. Any other change is shown at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun VideoSessionManager.swapping(wanted: Flow<VideoSource?>): Flow<ShownSource> = flow {
    var shown: VideoSource? = null
    emitAll(
        wanted.distinctUntilChanged().transformLatest { next ->
            val ready = shown?.let { it != next && sameDrone(it, next) && awaitPicture(it, checkNotNull(next)) } == true
            shown = next
            emit(ShownSource(next, tookOver = ready))
        },
    )
}

private fun sameDrone(a: VideoSource, b: VideoSource?): Boolean =
    a is VideoSource.AgentWhep && b is VideoSource.AgentWhep && a.member != null && a.member == b.member

/** True once [next] decodes; false when [present] stopped first, or [next] cannot decode unseen. */
private suspend fun VideoSessionManager.awaitPicture(present: VideoSource, next: VideoSource): Boolean {
    val lease = acquire(next) ?: return false
    return try {
        val decoding = lease.handle.decoding ?: return false
        merge(
            decoding.filter { it }.map { true },
            state(present).filter { it is VideoState.Failed || it is VideoState.Frozen }.map { false },
        ).first()
    } finally {
        lease.release()
    }
}

/**
 * The state of a source that took over with a picture ready: live from the start, because the
 * last picture stays up until the first new one is drawn. Its own state counts from its first
 * drawn frame, or after [TAKE_OVER_MS] without one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<VideoState>.afterTakeOver(): Flow<VideoState> = flow {
    emit(VideoState.Live(null))
    var own = false
    emitAll(
        this@afterTakeOver.transformLatest { state ->
            if (!own && (state is VideoState.Connecting || state is VideoState.Idle)) delay(TAKE_OVER_MS)
            own = true
            emit(state)
        },
    )
}

/** Long enough for the renderer to move to the new session and its watchdog to see a drawn frame. */
const val TAKE_OVER_MS = 1_000L
