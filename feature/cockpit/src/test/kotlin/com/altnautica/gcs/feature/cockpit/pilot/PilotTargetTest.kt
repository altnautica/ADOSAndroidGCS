package com.altnautica.gcs.feature.cockpit.pilot

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.nav.AutonomyFeedApi
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.PilotAction
import com.altnautica.gcs.core.model.PilotInput
import com.altnautica.gcs.core.model.PilotState
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoTier
import com.altnautica.gcs.core.skills.MonotonicClock
import com.altnautica.gcs.feature.cockpit.testDroneNode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A drone flown through a ground station is named by its device id on every frame. */
@OptIn(ExperimentalCoroutinesApi::class)
class PilotTargetTest {

    /** One pilot socket: the frames it took, answered with keepalives. */
    private class Socket(val agent: DeviceId) {
        val sent = mutableListOf<JsonObject>()
        fun open(outgoing: Flow<String>): Flow<String> = callbackFlow {
            launch { outgoing.collect { sent += Json.parseToJsonElement(it).jsonObject } }
            while (true) {
                trySend("""{"kind":"keepalive","ts_ms":1}""")
                delay(500)
            }
        }

        val ops get() = sent.map { it.getValue("op").jsonPrimitive.content }
        val targets get() = sent.map { it["target_device"]?.jsonPrimitive?.content }.toSet()
    }

    private val sockets = mutableListOf<Socket>()

    private fun api(agent: DeviceId) = object : AutonomyFeedApi {
        private val absent = AgentResult.Err(AgentError.FeatureAbsent)
        override fun detections() = emptyFlow<String>()
        override fun navStream(outbound: Flow<String>) = flow<String> { awaitCancellation() }
        override fun pilotStream(outgoing: Flow<String>) = Socket(agent).also { sockets += it }.open(outgoing)
        override suspend fun navStatus(view: String?): AgentResult<JsonObject>? = null
        override suspend fun visionDemand(body: JsonObject) = absent
        override suspend fun visionStatus() = absent
        override suspend fun setDetector(modelId: String) = absent
        override suspend fun mapLive(since: Long) = absent
    }

    private val drone = DeviceId("drone-0001")
    private val ground = DeviceId("ground-0001")
    private val via = Reach.ViaGround(ground)

    private fun member(conflict: Boolean = false, bearer: FleetBearer = FleetBearer.Wifi, reaches: List<Reach> = listOf(via)) =
        testDroneNode(drone.value).copy(
            reaches = reaches,
            fleet = FleetMembership(ground, 1, bearer, -58, VideoTier.Grid, "d01-grid", "d01-main", conflict, armed = false),
        )

    private val node = MutableStateFlow<NodeSummary?>(member())
    private val reach = MutableStateFlow<Reach?>(via)

    private fun TestScope.pilot(): CockpitPilot = CockpitPilot(
        backgroundScope, MonotonicClock { testScheduler.currentTime }, MutableStateFlow(drone), { api(it) },
        MutableStateFlow<PilotState?>(null), reach, node,
    ).also { runCurrent() }

    @Test
    fun `every frame to a drone behind a ground station names it, the subscription first`() = runTest {
        val link = pilot().link.value!!
        link.input(PilotInput(0f, 0f, 0f, 0f, 0))
        link.takeSession()
        link.release()
        backgroundScope.async { link.action(PilotAction(PilotAction.PAUSE)) }
        advanceTimeBy(1_500)
        val socket = sockets.single()
        assertEquals("the station's own stream", ground, socket.agent)
        assertEquals("subscribe", socket.ops.first())
        assertTrue("every op went out: ${socket.ops}", socket.ops.containsAll(listOf("input", "session.take", "release", "action", "hb")))
        assertEquals("no frame without the target", setOf<String?>("drone-0001"), socket.targets)
        assertTrue("a numeric target is refused", socket.sent.none { "target" in it })

        link.leave()
        assertEquals("bye", socket.ops.last())
        assertEquals(setOf<String?>("drone-0001"), socket.targets)
    }

    @Test
    fun `a drone's own stream names nobody`() = runTest {
        reach.value = Reach.Lan
        pilot().link.value!!.takeSession()
        advanceTimeBy(1_500)
        val socket = sockets.single()
        assertEquals(drone, socket.agent)
        assertTrue("${socket.ops}", "hb" in socket.ops)
        assertEquals(setOf<String?>(null), socket.targets)
    }

    @Test
    fun `what the station says of the drone's link or shared id keeps the socket`() = runTest {
        val pilot = pilot()
        val link = pilot.link.value
        for (row in listOf(member(bearer = FleetBearer.Radio), member(conflict = true))) {
            node.value = row
            advanceTimeBy(5_000)
        }
        assertEquals(link, pilot.link.value)
        assertEquals(1, sockets.size)
    }

    @Test
    fun `an outdated station is said and gets no socket`() = runTest {
        val blocked = Reach.Blocked(BlockReason.StationTooOld)
        node.value = testDroneNode(drone.value).copy(reaches = listOf(blocked))
        reach.value = blocked
        val pilot = pilot()
        advanceTimeBy(5_000)
        assertTrue(pilot.stationTooOld.value)
        assertTrue("no frame may reach it", sockets.none { it.agent == ground })
    }

    @Test
    fun `the path follows the vehicle's link, and a silent station is never replaced by a guess`() {
        fun path(shown: NodeSummary?, reach: Reach?) = pilotPath(drone, shown, reach)
        val fleet = PilotPath(drone, ground)
        assertEquals(drone, fleet.target)
        assertEquals("no link open yet: the listed way", fleet, path(member(), null))
        val offline = Reach.Blocked(BlockReason.Offline)
        assertEquals(fleet, path(member(reaches = listOf(offline)), offline))
        assertEquals("the drone's own link reaches it alone", PilotPath(drone, drone), path(member(reaches = listOf(Reach.Lan, via)), Reach.Lan))
        assertNull("a station that does not list the drone could hand it to another", path(testDroneNode(drone.value), via))
        assertNull(path(null, via))
        val radio = path(testDroneNode(drone.value), Reach.PhoneRadio)!!
        assertEquals(PilotPath(drone, drone, overRadio = true), radio)
        assertEquals("every drone hears the phone's radio", drone, radio.target)
    }
}
