package com.altnautica.gcs.core.extensions.data

import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.AgentClientFactory
import com.altnautica.gcs.core.agent.ws.AgentSockets
import com.altnautica.gcs.core.agent.ws.WsFrame
import com.altnautica.gcs.core.extensions.FakeNodeSource
import com.altnautica.gcs.core.extensions.NODE
import com.altnautica.gcs.core.extensions.summary
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.Reach
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A drone behind a ground station is seen through the station's one detection stream. */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetDetectionsTest {

    private val ground = DeviceId("ground-0001")
    private val station = mockk<AgentClient>()
    private val relayed = mockk<AgentClient>()
    private val direct = mockk<AgentClient>()
    private val clients = mockk<AgentClientFactory> {
        coEvery { forNode(ground) } returns station
        coEvery { forNode(NODE) } returns direct
        every { forCarried(station, NODE) } returns relayed
    }

    /** Every socket opened, as the client it went to and its path. */
    private val opened = mutableListOf<Pair<AgentClient, String>>()
    private var closed = 0
    private var frames: Flow<WsFrame> = flow { awaitCancellation() }
    private val sockets = mockk<AgentSockets> {
        every { open(any(), any(), "vision.detections", any()) } answers {
            opened += firstArg<AgentClient>() to secondArg()
            flow {
                try {
                    frames.collect { emit(it) }
                } finally {
                    closed++
                }
            }
        }
    }

    private fun frame(id: String, label: String) = WsFrame.Text(
        """{"batch":{"v":4,"camera_id":"main","detections":[{"class_label":"$label","confidence":0.9}]},"device_id":"$id"}""",
    )

    private fun TestScope.feed(vararg reaches: Reach): PerceptionFeed {
        val repo = ExtensionRepository(setOf(FakeNodeSource(listOf(summary(reaches.toList())))), AgentExtensionApiProvider(clients, sockets), backgroundScope)
        return PerceptionFeed(repo, backgroundScope)
    }

    @Test
    fun `the station's stream is read for this drone alone`() = runTest {
        frames = flow {
            emit(frame("drone-9", "car"))
            emit(WsFrame.Text("""{"kind":"keepalive","ts_ms":1}"""))
            emit(frame(NODE.value, "person"))
            emit(frame("drone-9", "car"))
            awaitCancellation()
        }
        val feed = feed(Reach.ViaGround(ground))
        val release = feed.acquire(NODE)
        runCurrent()
        assertEquals(listOf(station to "api/v1/ground-station/fleet/detections/ws"), opened)
        assertTrue(feed.latest(NODE)!!.payload.toString().contains("person"))
        assertEquals("one batch, not the others' or the keepalive", 1, feed.receiptTimes(NODE).size)
        release()
        runCurrent()
        assertEquals("let go with its last reader", 1, closed)
    }

    @Test
    fun `a stream that drops is opened again every 3 s with no cap`() = runTest {
        frames = flow { error("dropped") }
        val release = feed(Reach.ViaGround(ground)).acquire(NODE)
        advanceTimeBy(60_000)
        assertEquals("at 0, 3, … 57 s", 20, opened.size)
        release()
    }

    @Test
    fun `a drone paired with this phone keeps its own stream and asks for detection itself`() = runTest {
        val release = feed(Reach.Lan, Reach.ViaGround(ground)).acquire(NODE)
        runCurrent()
        assertEquals(listOf(direct to "api/vision/detections/ws"), opened)
        release()
        val provider = AgentExtensionApiProvider(clients, sockets)
        assertFalse(provider.forNode(NODE, ExtensionReach.Lan)!!.detectionHeldByStream)
        assertTrue(provider.forNode(NODE, ExtensionReach.ViaGround(ground))!!.detectionHeldByStream)
    }
}
