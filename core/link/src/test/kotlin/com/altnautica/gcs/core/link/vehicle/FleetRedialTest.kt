package com.altnautica.gcs.core.link.vehicle

import com.altnautica.gcs.core.data.vault.CredentialVault
import com.altnautica.gcs.core.link.mavlink.ElapsedClock
import com.altnautica.gcs.core.link.param.ParamCache
import com.altnautica.gcs.core.mavlink.MavlinkFrameWriter
import com.altnautica.gcs.core.mavlink.enums.MavAutopilot
import com.altnautica.gcs.core.mavlink.enums.MavState
import com.altnautica.gcs.core.mavlink.enums.MavType
import com.altnautica.gcs.core.mavlink.messages.Heartbeat
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FcVariant
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.MavlinkByteTransport
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSource
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.TransportProvider
import com.altnautica.gcs.core.model.TransportState
import com.altnautica.gcs.core.model.VideoTier
import com.altnautica.gcs.core.model.WriteResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The socket to a ground station carries one drone and stays while the station hears that drone. */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetRedialTest {

    private val drone = DeviceId("drone-0001")
    private val ground = DeviceId("ground-0001")

    private fun member(conflict: Boolean = false, signalDbm: Int = -58) = NodeSummary(
        drone, "Alpha", NodeProfile.Drone, listOf(Reach.ViaGround(ground)), Liveness.Live, null, FcVariant.MavlinkArdupilot, null, null,
        fleet = FleetMembership(ground, 1, FleetBearer.Wifi, signalDbm, VideoTier.Grid, null, null, conflict, armed = false),
    )

    /** How many sockets were opened, and how many are open. */
    private var opened = 0
    private var open = 0

    /** What the drones send. */
    private val heard = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)

    private val provider = object : TransportProvider {
        override fun supports(node: NodeSummary, reach: Reach) = true
        override suspend fun open(node: NodeSummary, reach: Reach): MavlinkByteTransport {
            opened++
            open++
            return object : MavlinkByteTransport {
                override val state = MutableStateFlow<TransportState>(TransportState.Open)
                override val incoming = heard
                override suspend fun write(bytes: ByteArray) = WriteResult.Sent
                override suspend fun close() {
                    open--
                }
            }
        }
    }

    private fun TestScope.repository(node: MutableStateFlow<List<NodeSummary>>) = VehicleRepository(
        setOf(object : NodeSource { override val nodes = node }),
        setOf(provider),
        mockk(relaxed = true),
        mockk<CredentialVault> { coEvery { mavlinkSigningKey(any()) } returns null },
        mockk(relaxed = true),
        mockk<ReplayVehicles> { every { active } returns MutableStateFlow(emptyMap()) },
        ElapsedClock { testScheduler.currentTime },
        mockk<ParamCache>(relaxed = true) { coEvery { load(any()) } returns null },
        backgroundScope,
    )

    @Test
    fun `an id shared with another drone and a new signal leave the socket alone`() = runTest {
        val node = MutableStateFlow(listOf(member()))
        val repo = repository(node)
        backgroundScope.launch { repo.vehicle(drone).collect {} }
        advanceTimeBy(1_000)
        for (row in listOf(member(signalDbm = -70), member(conflict = true), member())) {
            node.value = listOf(row)
            advanceTimeBy(1_000)
        }
        assertEquals(1, opened)
        assertEquals(1, open)
    }

    @Test
    fun `a station that stops answering does not cut a link that still hears the drone`() = runTest {
        val node = MutableStateFlow(listOf(member()))
        val repo = repository(node)
        backgroundScope.launch { repo.vehicle(drone).collect {} }
        val fc = MavlinkFrameWriter(sysId = 1, compId = 1)
        val beats = backgroundScope.launch {
            while (true) {
                heard.emit(fc.encode(Heartbeat(MavType.MAV_TYPE_QUADROTOR, MavAutopilot.MAV_AUTOPILOT_ARDUPILOTMEGA, 0, 0, MavState.MAV_STATE_STANDBY, 3)))
                delay(1_000)
            }
        }
        advanceTimeBy(3_000)

        node.value = listOf(member().copy(reaches = listOf(Reach.Blocked(BlockReason.Offline)), liveness = Liveness.Offline))
        advanceTimeBy(60_000)
        assertEquals("the flight link works, so it stays", 1, open)

        beats.cancel()
        advanceTimeBy(8_000)
        assertEquals("nothing is heard and no way is left", 0, open)
        assertEquals(1, opened)
    }
}
