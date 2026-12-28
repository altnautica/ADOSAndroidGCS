package com.altnautica.gcs.feature.cockpit.video

import com.altnautica.gcs.core.agent.AgentEndpoints
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.FocusResultWire
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoState
import com.altnautica.gcs.core.video.FleetFocusAgent
import com.altnautica.gcs.core.video.FleetFocusHold
import com.altnautica.gcs.core.video.VideoOutput
import com.altnautica.gcs.core.video.VideoRecording
import com.altnautica.gcs.core.video.VideoSessionHandle
import com.altnautica.gcs.core.video.VideoSessionManager
import com.altnautica.gcs.core.video.VideoSourceFactory
import com.altnautica.gcs.core.video.VideoSourceSelector
import com.altnautica.gcs.feature.cockpit.CockpitEvent
import com.altnautica.gcs.feature.cockpit.testDroneNode
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The flight view plays a fleet drone small at once and at full quality once its station agrees. */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoControllerFleetTest {

    private class FakeHandle(override val source: VideoSource) : VideoSessionHandle {
        override val state = MutableStateFlow<VideoState>(VideoState.Connecting)
        override val decoding = MutableStateFlow(false)
        override val output: VideoOutput = mockk<VideoOutput.SurfaceTarget>(relaxed = true)
        override val recording: VideoRecording? = null
        override fun start() = Unit
        override suspend fun stop() = Unit

        fun play() {
            decoding.value = true
            state.value = VideoState.Live(80)
        }
    }

    private val handles = HashMap<VideoSource, FakeHandle>()
    private val factory = object : VideoSourceFactory {
        override fun supports(src: VideoSource) = true
        override fun create(src: VideoSource) = FakeHandle(src).also { handles[src] = it }
    }

    private val ground = DeviceId("ground-0001")
    private val drone = DeviceId("drone-0001")
    private fun member(path: String) = VideoSource.AgentWhep(ground, "http://192.168.4.1:8080/", path, drone)
    private val main = member("d01-main")
    private val grid = member("d01-grid")

    private val calls = mutableListOf<String>()
    private var refusal: String? = null
    private val station = object : FleetFocusAgent {
        override suspend fun focus(drone: DeviceId, holder: String, ttlS: Int): AgentResult<FocusResultWire> {
            calls += "focus ${drone.value}"
            return AgentResult.Ok(FocusResultWire(drone.value, granted = refusal == null, reason = refusal))
        }

        override suspend fun release(drone: DeviceId, holder: String) {
            calls += "release ${drone.value}"
        }
    }

    private val seenEvents = mutableListOf<CockpitEvent>()

    /** A controller flying the fleet drone, with the shown source leased as the video surface does. */
    private fun TestScope.controller(): CockpitVideoController {
        val sessions = VideoSessionManager(setOf(factory), backgroundScope)
        val events = MutableSharedFlow<CockpitEvent>(extraBufferCapacity = 8)
        backgroundScope.launch { events.collect { seenEvents += it } }
        val ctl = CockpitVideoController(
            backgroundScope,
            MutableStateFlow<NodeSummary?>(testDroneNode(drone.value)),
            mockk<VideoSourceSelector> { every { candidates(any(), any(), any()) } returns listOf(main, grid) },
            sessions,
            mockk(relaxed = true),
            FleetFocusHold(backgroundScope, "android:0123456789abcdef") { station },
            mockk<AgentEndpoints> { coEvery { endpointFor(any()) } returns null },
            mockk(relaxed = true),
            events,
        )
        backgroundScope.launch {
            var lease: VideoSessionManager.Lease? = null
            ctl.video.collect { v ->
                val next = v.main?.let(sessions::acquire)
                lease?.release()
                lease = next
            }
        }
        runCurrent()
        return ctl
    }

    @Test
    fun `the small stream shows until the full one has a picture, and comes back on leaving`() = runTest {
        val ctl = controller()
        assertEquals("nobody watches: no focus", emptyList<String>(), calls)
        assertEquals(grid, ctl.video.value.main)
        handles.getValue(grid).play()

        ctl.setFlightViewShown(true)
        runCurrent()
        assertEquals(listOf("focus drone-0001"), calls)
        assertEquals("granted, still dialling", grid, ctl.video.value.main)
        assertEquals(VideoState.Live(null), ctl.videoState.value)
        handles.getValue(main).decoding.value = true
        runCurrent()
        assertEquals(main, ctl.video.value.main)
        assertEquals("no gap in the picture", VideoState.Live(null), ctl.videoState.value)
        handles.getValue(main).play()
        assertTrue("the station's own cameras are not the drone's", ctl.video.value.streams.isEmpty())

        ctl.setFlightViewShown(false)
        runCurrent()
        assertEquals("release drone-0001", calls.last())
        assertEquals("the small stream was still warm", grid, ctl.video.value.main)
        assertEquals(emptyList<CockpitEvent>(), seenEvents)
    }

    @Test
    fun `a refused focus stays on the small stream and says why once`() = runTest {
        refusal = "Another drone took this focus."
        val ctl = controller()
        ctl.setFlightViewShown(true)
        advanceTimeBy(60_000)
        assertEquals(grid, ctl.video.value.main)
        assertTrue("the full stream was never dialled", main !in handles)
        assertEquals(listOf<CockpitEvent>(CockpitEvent.FullQualityUnavailable("Another drone took this focus.")), seenEvents)
    }

    @Test
    fun `a full stream without a picture for 5 s is reported, and still takes over later`() = runTest {
        val ctl = controller()
        handles.getValue(grid).play()
        ctl.setFlightViewShown(true)
        advanceTimeBy(4_999)
        assertEquals(emptyList<CockpitEvent>(), seenEvents)
        advanceTimeBy(2)
        assertEquals(listOf<CockpitEvent>(CockpitEvent.FullQualityUnavailable(null)), seenEvents)
        assertEquals(grid, ctl.video.value.main)
        handles.getValue(main).play()
        runCurrent()
        assertEquals(main, ctl.video.value.main)
    }

    @Test
    fun `a full stream that stops falls back to the small one and is tried again`() = runTest {
        val ctl = controller()
        handles.getValue(grid).play()
        ctl.setFlightViewShown(true)
        runCurrent()
        handles.getValue(main).play()
        runCurrent()
        assertEquals(main, ctl.video.value.main)

        handles.getValue(main).decoding.value = false
        handles.getValue(main).state.value = VideoState.Failed("ice")
        advanceTimeBy(TAKE_OVER_AND_A_BIT_MS)
        assertEquals(grid, ctl.video.value.main)
        advanceTimeBy(5_000)
        handles.getValue(main).play()
        runCurrent()
        assertEquals("back at full quality without a tap", main, ctl.video.value.main)
        assertEquals("one focus throughout", 0, calls.count { it.startsWith("release") })
    }

    private companion object {
        const val TAKE_OVER_AND_A_BIT_MS = 1_100L
    }
}
