package com.altnautica.gcs.core.link.mavlink

import com.altnautica.gcs.core.mavlink.MavlinkFrameWriter
import com.altnautica.gcs.core.mavlink.enums.MavAutopilot
import com.altnautica.gcs.core.mavlink.enums.MavState
import com.altnautica.gcs.core.mavlink.enums.MavType
import com.altnautica.gcs.core.mavlink.messages.Heartbeat
import com.altnautica.gcs.core.model.MavlinkByteTransport
import com.altnautica.gcs.core.model.TransportState
import com.altnautica.gcs.core.model.WriteResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Whose autopilot a link talks to when its drone changes its system id. */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetTargetTest {

    private class Station : MavlinkByteTransport {
        override val state: StateFlow<TransportState> = MutableStateFlow(TransportState.Open)
        override val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        private val drones = HashMap<Int, MavlinkFrameWriter>()

        override suspend fun write(bytes: ByteArray) = WriteResult.Sent

        override suspend fun close() = Unit

        suspend fun heartbeatFrom(sysId: Int) = incoming.emit(
            drones.getOrPut(sysId) { MavlinkFrameWriter(sysId = sysId, compId = 1) }.encode(
                Heartbeat(MavType.MAV_TYPE_QUADROTOR, MavAutopilot.MAV_AUTOPILOT_ARDUPILOTMEGA, 0, 0, MavState.MAV_STATE_STANDBY, 3),
            ),
        )
    }

    private val station = Station()

    private suspend fun TestScope.link(oneDrone: Boolean): TransportMavlinkLink {
        val link = TransportMavlinkLink(backgroundScope) { testScheduler.currentTime }
        link.attach(station, oneDrone)
        runCurrent()
        return link
    }

    private suspend fun TestScope.beat(vararg sysIds: Int) {
        for (id in sysIds) station.heartbeatFrom(id)
        runCurrent()
    }

    @Test
    fun `on its own stream a drone that comes back under another id is still the vehicle`() = runTest {
        val link = link(oneDrone = true)
        beat(1)
        assertEquals(1, link.target.value?.sysId)
        advanceTimeBy(TransportMavlinkLink.TARGET_SILENCE_MS)
        beat(3)
        assertEquals("the known autopilot may still speak", 1, link.target.value?.sysId)
        advanceTimeBy(1)
        beat(3)
        assertEquals(3, link.target.value?.sysId)
        assertEquals("streams are asked for again", 1, link.targetSession.value)
        beat(1)
        assertEquals(3, link.target.value?.sysId)
    }

    @Test
    fun `where several may be heard another autopilot never takes over`() = runTest {
        val link = link(oneDrone = false)
        beat(1)
        advanceTimeBy(60_000)
        beat(3)
        assertEquals(1, link.target.value?.sysId)
    }
}
