package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoState
import com.altnautica.gcs.core.video.ui.SinkFeed
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.webrtc.EglBase
import org.webrtc.VideoSink

/** A fleet drone's stream is replaced only once the next one has a picture. */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoSwapTest {

    private class FakeHandle(override val source: VideoSource) : VideoSessionHandle {
        override val state = MutableStateFlow<VideoState>(VideoState.Connecting)
        override val decoding = MutableStateFlow(false)
        override val output: VideoOutput = mockk<VideoOutput.SurfaceTarget>(relaxed = true)
        override val recording: VideoRecording? = null
        override fun start() = Unit
        override suspend fun stop() = Unit
    }

    private val handles = HashMap<VideoSource, FakeHandle>()
    private val factory = object : VideoSourceFactory {
        override fun supports(src: VideoSource) = true
        override fun create(src: VideoSource) = FakeHandle(src).also { handles[src] = it }
    }

    private fun member(path: String, drone: String = "drone-0001") =
        VideoSource.AgentWhep(DeviceId("ground-0001"), "http://192.168.4.1:8080/", path, DeviceId(drone))

    private val grid = member("d01-grid")
    private val main = member("d01-main")
    private val wanted = MutableStateFlow<VideoSource?>(grid)

    /** What is on screen, with the shown source leased as the screen does. */
    private fun TestScope.shown(): List<ShownSource> {
        val sessions = VideoSessionManager(setOf(factory), backgroundScope)
        val out = mutableListOf<ShownSource>()
        backgroundScope.launch {
            sessions.swapping(wanted).collect {
                it.source?.let(sessions::acquire)
                out += it
            }
        }
        runCurrent()
        return out
    }

    @Test
    fun `more quality takes over with its first decoded picture, however long that takes`() = runTest {
        val shown = shown()
        assertEquals(listOf(ShownSource(grid, tookOver = false)), shown)
        wanted.value = main
        advanceTimeBy(60_000)
        assertEquals("the small stream stays up while the other dials", grid, shown.last().source)
        handles.getValue(main).decoding.value = true
        runCurrent()
        assertEquals(ShownSource(main, tookOver = true), shown.last())
    }

    @Test
    fun `the next stream shows at once when the present one stops`() = runTest {
        val shown = shown()
        wanted.value = main
        runCurrent()
        handles.getValue(grid).state.value = VideoState.Failed("ice")
        runCurrent()
        assertEquals(ShownSource(main, tookOver = false), shown.last())
    }

    @Test
    fun `focus lost while the full stream dials leaves the small one alone`() = runTest {
        val shown = shown()
        wanted.value = main
        runCurrent()
        wanted.value = grid
        runCurrent()
        handles.getValue(main).decoding.value = true
        runCurrent()
        assertEquals("never left the small stream", setOf<VideoSource?>(grid), shown.map { it.source }.toSet())
    }

    @Test
    fun `another drone shows at once, never behind the last one's picture`() = runTest {
        val shown = shown()
        val other = member("d02-grid", "drone-0002")
        wanted.value = other
        runCurrent()
        assertEquals(ShownSource(other, tookOver = false), shown.last())
        wanted.value = null
        runCurrent()
        assertEquals(ShownSource(null, tookOver = false), shown.last())
    }

    @Test
    fun `a stream that took over reads as live until its own state is known`() = runTest {
        val own = MutableStateFlow<VideoState>(VideoState.Connecting)
        val seen = mutableListOf<VideoState>()
        backgroundScope.launch { own.afterTakeOver().collect { seen += it } }
        runCurrent()
        own.value = VideoState.Live(80)
        runCurrent()
        own.value = VideoState.Connecting
        runCurrent()
        assertEquals("its later states are its own", listOf(VideoState.Live(null), VideoState.Live(80), VideoState.Connecting), seen)

        val stuck = mutableListOf<VideoState>()
        backgroundScope.launch { MutableStateFlow<VideoState>(VideoState.Connecting).afterTakeOver().collect { stuck += it } }
        advanceTimeBy(TAKE_OVER_MS + 1)
        assertEquals("a picture that never draws is not covered up", VideoState.Connecting, stuck.last())
    }

    private class FakeSinks : VideoOutput.Sinks {
        override val eglContext: EglBase.Context = mockk()
        val sinks = mutableListOf<VideoSink>()
        override fun addSink(sink: VideoSink) { sinks += sink }
        override fun removeSink(sink: VideoSink) { sinks -= sink }
    }

    @Test
    fun `one renderer moves between sessions and draws only while it has a surface`() {
        val sink = mockk<VideoSink>()
        val feed = SinkFeed(sink)
        val a = FakeSinks()
        val b = FakeSinks()
        feed.show(a)
        assertEquals("no surface yet", emptyList<VideoSink>(), a.sinks)
        feed.setDrawing(true)
        assertEquals(listOf(sink), a.sinks)
        feed.show(b)
        assertEquals(emptyList<VideoSink>(), a.sinks)
        assertEquals(listOf(sink), b.sinks)
        feed.setDrawing(false)
        assertEquals(emptyList<VideoSink>(), b.sinks)
    }
}
