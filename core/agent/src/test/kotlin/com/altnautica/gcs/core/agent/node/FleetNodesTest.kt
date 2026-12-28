package com.altnautica.gcs.core.agent.node

import com.altnautica.gcs.core.agent.discovery.DiscoveredAgent
import com.altnautica.gcs.core.agent.model.FleetMemberWire
import com.altnautica.gcs.core.agent.model.MemberVideoWire
import com.altnautica.gcs.core.agent.model.StatusFull
import com.altnautica.gcs.core.data.vault.NodeCredential
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoTier
import com.altnautica.gcs.core.model.hasOwnPairing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drones of a paired ground station's fleet become nodes reached through it. */
class FleetNodesTest {

    private val now = 100_000L
    private val ground = DeviceId("ground-0001")
    private val via = Reach.ViaGround(ground)
    private val station = cred("ground-0001", "Ground", "ground-station")

    private fun cred(id: String, name: String?, profile: String) =
        NodeCredential(deviceId = id, apiKey = "k-$id", name = name, lastIp = "192.168.1.50", lastPort = 8080, profile = profile)

    private val alpha = FleetMemberWire(
        deviceId = "drone-0001", slot = 1, name = "Alpha", bearer = "wifi", signalDbm = -58, tier = "grid", armed = false,
        video = MemberVideoWire(gridPath = "d01-grid", mainPath = "d01-main"),
    )

    private fun nodes(
        vararg members: FleetMemberWire,
        stored: List<NodeCredential> = listOf(station),
        discovered: List<DiscoveredAgent> = emptyList(),
        ageMs: Long = 1_000,
        carried: String? = null,
    ): Map<String, NodeSummary> = LanNodeAssembler.assemble(
        stored = stored,
        discovered = discovered,
        polls = mapOf("ground-0001" to NodePoll(StatusFull(profile = "ground-station"), now - ageMs, carried, null, fleet = members.toList(), fleetAtMs = now - ageMs)),
        nowMs = now,
    ).associateBy { it.id.value }

    @Test
    fun `a member is a named live drone reached through its station with no pairing of its own`() {
        val n = nodes(alpha).getValue("drone-0001")
        assertEquals("Alpha", n.name)
        assertEquals(NodeProfile.Drone, n.profile)
        assertEquals(listOf<Reach>(via), n.reaches)
        assertEquals(Liveness.Live, n.liveness)
        assertFalse(n.hasOwnPairing)
        val fleet = n.fleet!!
        assertEquals(ground, fleet.groundId)
        assertEquals(FleetBearer.Wifi, fleet.bearer)
        assertEquals(-58, fleet.signalDbm)
        assertEquals(VideoTier.Grid, fleet.tier)
        assertEquals("d01-grid", fleet.gridPath)
        assertEquals("d01-main", fleet.mainPath)
    }

    @Test
    fun `the radio carries a member too, and one on neither link stays listed as offline`() {
        val out = nodes(
            alpha.copy(bearer = "rtl", tier = "low"),
            alpha.copy(deviceId = "drone-0002", slot = 2, name = "", bearer = "none", signalDbm = -70, armed = true),
        )
        assertEquals(FleetBearer.Radio, out.getValue("drone-0001").fleet!!.bearer)
        assertEquals(Liveness.Live, out.getValue("drone-0001").liveness)
        val lost = out.getValue("drone-0002")
        assertEquals("the id stands in for a missing name", "drone-0002", lost.name)
        assertEquals(Liveness.Offline, lost.liveness)
        assertEquals("the path to it is still the station", listOf<Reach>(via), lost.reaches)
        assertNull("a last value is not shown as current", lost.fleet!!.signalDbm)
        assertNull(lost.fleet!!.armed)
    }

    @Test
    fun `a drone on the router is told apart from one on a hotspot, and its radio is still the radio`() {
        val onRouter = alpha.copy(viaRouter = true)
        fun bearerOf(m: FleetMemberWire) = nodes(m).getValue("drone-0001").fleet!!.bearer
        assertEquals(FleetBearer.Router, bearerOf(onRouter))
        assertEquals(FleetBearer.Wifi, bearerOf(alpha))
        assertEquals(FleetBearer.Radio, bearerOf(onRouter.copy(bearer = "rtl")))
        assertEquals(FleetBearer.None, bearerOf(onRouter.copy(bearer = "none")))
    }

    @Test
    fun `a station that stopped answering keeps its drones listed but reaches none`() {
        val n = nodes(alpha, ageMs = 61_000).getValue("drone-0001")
        assertEquals(listOf<Reach>(Reach.Blocked(BlockReason.Offline)), n.reaches)
        assertEquals(Liveness.Offline, n.liveness)
        assertEquals(FleetBearer.None, n.fleet!!.bearer)
    }

    @Test
    fun `a member that is also paired, carried or discovered stays one node`() {
        val paired = nodes(alpha, stored = listOf(station, cred("drone-0001", "My drone", "drone")), carried = "drone-0001")
        assertEquals(2, paired.size)
        val n = paired.getValue("drone-0001")
        assertEquals("the operator's own name wins", "My drone", n.name)
        assertEquals(listOf(Reach.Lan, via), n.reaches)
        assertEquals(1, n.fleet!!.slot)
        assertTrue(n.hasOwnPairing)

        val seen = DiscoveredAgent("svc", "drone-0001", "Seen", "1.0", null, true, "drone", null, "192.168.1.70", 8080, now)
        val found = nodes(alpha, discovered = listOf(seen))
        assertEquals("never offered for pairing", listOf<Reach>(via), found.getValue("drone-0001").reaches)
        assertEquals(2, found.size)
    }

    private fun poll(member: FleetMemberWire, ageMs: Long = 1_000, fleetAgeMs: Long = ageMs) =
        NodePoll(StatusFull(profile = "ground-station"), now - ageMs, null, null, fleet = listOf(member), fleetAtMs = now - fleetAgeMs)

    /** The one node of drone-0001 with [first] and [second] stored in that order. */
    private fun listedByTwo(first: Pair<String, NodePoll>, second: Pair<String, NodePoll>): NodeSummary = LanNodeAssembler.assemble(
        stored = listOf(first, second).map { cred(it.first, null, "ground-station") },
        discovered = emptyList(),
        polls = mapOf(first, second),
        nowMs = now,
    ).single { it.id.value == "drone-0001" }

    @Test
    fun `a drone carried by a station without a fleet table is blocked and says why`() {
        fun carriedBy(vararg stored: NodeCredential) = LanNodeAssembler.assemble(
            stored = listOf(station, *stored),
            discovered = emptyList(),
            polls = mapOf("ground-0001" to NodePoll(StatusFull(profile = "ground-station"), now, "drone-0001", null, fleetUnsupported = true)),
            nowMs = now,
        ).single { it.id.value == "drone-0001" }.reaches
        assertEquals(listOf<Reach>(Reach.Blocked(BlockReason.StationTooOld)), carriedBy())
        assertEquals("its own link is not affected", listOf<Reach>(Reach.Lan), carriedBy(cred("drone-0001", null, "drone")))
    }

    @Test
    fun `of two stations that list a drone the one that carries it wins, whichever comes first`() {
        val carries = "ground-0001" to poll(alpha)
        val left = "ground-0002" to poll(alpha.copy(slot = 5, bearer = "none", video = MemberVideoWire("d05-grid", "d05-main")))
        for (n in listOf(listedByTwo(carries, left), listedByTwo(left, carries))) {
            assertEquals("only the station that carries it", listOf<Reach>(via), n.reaches)
            assertEquals(ground, n.fleet!!.groundId)
            assertEquals("d01-grid", n.fleet!!.gridPath)
        }
    }

    @Test
    fun `an overdue table loses to a fresh one, and alone it keeps the path but shows no picture`() {
        val overdue = "ground-0002" to poll(alpha.copy(slot = 5, video = MemberVideoWire("d05-grid", "d05-main")), fleetAgeMs = 20_000)
        assertEquals(ground, listedByTwo(overdue, "ground-0001" to poll(alpha)).fleet!!.groundId)

        val none = "ground-0001" to poll(alpha.copy(bearer = "none"))
        val n = listedByTwo(none, overdue)
        assertEquals("the last known way to it", DeviceId("ground-0002"), n.fleet!!.groundId)
        assertNull("its slot may be another drone's by now", n.fleet!!.gridPath)
        assertNull(n.fleet!!.mainPath)
    }

    @Test
    fun `a drone silent on both links keeps the named picture that still plays`() {
        val silent = alpha.copy(bearer = "none")
        assertNull(nodes(silent).getValue("drone-0001").fleet!!.gridPath)
        val plays = silent.copy(video = MemberVideoWire("d01-grid", "d01-main", lastFrameAgeMs = 40))
        assertEquals("d01-grid", nodes(plays).getValue("drone-0001").fleet!!.gridPath)
    }
}
