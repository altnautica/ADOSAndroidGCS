package com.altnautica.gcs.core.agent.node

import com.altnautica.gcs.core.agent.discovery.DiscoveredAgent
import com.altnautica.gcs.core.agent.groundstation.PairedDrone
import com.altnautica.gcs.core.agent.model.FleetMemberWire
import com.altnautica.gcs.core.agent.model.StatusFull
import com.altnautica.gcs.core.data.vault.NodeCredential
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import com.altnautica.gcs.core.model.FcVariant
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.Tailnet
import com.altnautica.gcs.core.model.VideoTier

/** The latest status poll of one paired node. */
data class NodePoll(
    val status: StatusFull?,
    /** `elapsedRealtime` of the last successful poll, null when none succeeded. */
    val lastOkMs: Long?,
    /** The drone a ground station reports as paired to it. */
    val carriedDroneId: String?,
    val agentVersion: String?,
    /** A ground station's summary of that drone (mode, battery), polled with it; null elsewhere. */
    val carriedDrone: PairedDrone? = null,
    /**
     * Oldest [lastOkMs] still shown as current for this node's endpoint
     * ([AgentStatusRepository.LAN_MAX_POLL_AGE_MS] or, through a relay, [AgentStatusRepository.RELAY_MAX_POLL_AGE_MS]).
     */
    val maxAgeMs: Long = AgentStatusRepository.LAN_MAX_POLL_AGE_MS,
    /** The last poll was refused (401/403): the node no longer accepts the stored key. */
    val keyRefused: Boolean = false,
    /** The drones registered with a ground station, in slot order; empty elsewhere. */
    val fleet: List<FleetMemberWire> = emptyList(),
    /** `elapsedRealtime` of the read [fleet] came with; null when none was read. */
    val fleetAtMs: Long? = null,
    /** A ground station from before fleets: it cannot give one drone a link of its own. */
    val fleetUnsupported: Boolean = false,
)

/** Pure merge of stored credentials, discovery, and status polls into [NodeSummary]s. */
object LanNodeAssembler {

    const val LIVE_MS = 45_000L
    const val STALE_MS = 60_000L

    /** A stream whose last frame is older has stopped. */
    private const val PLAYING_MS = 5_000L

    fun assemble(
        stored: List<NodeCredential>,
        discovered: List<DiscoveredAgent>,
        polls: Map<String, NodePoll>,
        nowMs: Long,
    ): List<NodeSummary> {
        val out = LinkedHashMap<String, NodeSummary>()
        val discoveredById = discovered.filter { it.deviceId != null }.associateBy { it.deviceId!! }

        for (cred in stored) {
            val poll = polls[cred.deviceId]
            val txt = discoveredById[cred.deviceId]
            out[cred.deviceId] = NodeSummary(
                id = cred.id,
                name = cred.name ?: txt?.name ?: cred.deviceId,
                profile = profile(poll?.status?.profile ?: txt?.profile ?: cred.profile),
                // A refused key leaves no usable reach: the link supervisor stops redialling and Fly asks to pair again.
                reaches = if (poll?.keyRefused == true) listOf(Reach.Blocked(BlockReason.KeyRefused)) else listOf(Reach.Lan),
                liveness = liveness(poll?.lastOkMs, nowMs),
                agentVersion = poll?.agentVersion ?: poll?.status?.version ?: txt?.version,
                fcVariant = fcVariant(poll?.status),
                carriedDroneId = poll?.carriedDroneId?.let(::DeviceId),
                lastSeenMs = poll?.lastOkMs,
                // Mirrors the endpoint choice: not seen here and a tailnet address stored, or a tailnet IP on file.
                viaTailnet = txt == null && (cred.tailnetUrl != null || cred.lastIp?.let(Tailnet::isIpv4) == true),
            )
        }

        // Drones carried by a reachable ground station gain a relayed reach. A ground
        // that has stopped answering (past the live window) relays nothing: its last
        // poll still names the drone, but a relayed reach through it would rank ahead
        // of a working link (the phone radio) and take every command to a ground that
        // is gone.
        for (cred in stored) {
            val poll = polls[cred.deviceId] ?: continue
            val carried = poll.carriedDroneId ?: continue
            val ground = out[cred.deviceId] ?: continue
            if (ground.profile != NodeProfile.GroundStation || ground.liveness != Liveness.Live) continue
            val existing = out[carried]
            if (poll.fleetUnsupported && existing != null) continue
            val via = if (poll.fleetUnsupported) Reach.Blocked(BlockReason.StationTooOld) else Reach.ViaGround(ground.id)
            out[carried] = existing?.copy(reaches = (existing.reaches + via).distinct())
                ?: NodeSummary(
                    id = DeviceId(carried),
                    name = carried,
                    profile = NodeProfile.Drone,
                    reaches = listOf(via),
                    liveness = ground.liveness,
                    agentVersion = null,
                    fcVariant = FcVariant.Unknown,
                    carriedDroneId = null,
                    lastSeenMs = ground.lastSeenMs,
                )
        }

        val claims = LinkedHashMap<String, MutableList<FleetClaim>>()
        for (cred in stored) {
            val poll = polls[cred.deviceId] ?: continue
            val ground = out[cred.deviceId] ?: continue
            for (member in poll.fleet) claims.getOrPut(member.deviceId) { mutableListOf() } += fleetClaim(member, ground, poll, nowMs)
        }
        val paired = stored.mapTo(HashSet()) { it.deviceId }
        for ((id, stations) in claims) {
            // A drone moved between stations stays in the old one's table: the one that carries it wins.
            val member = stations.minBy { it.standing }.summary
            out[id] = out[id]?.takeIf { id in paired }?.let { withMembership(it, member) } ?: member
        }

        // Nodes on the LAN this install holds no key for.
        for (agent in discovered) {
            val id = agent.deviceId ?: continue
            if (id in out) continue
            out[id] = NodeSummary(
                id = DeviceId(id),
                name = agent.name ?: id,
                profile = profile(agent.profile),
                reaches = listOf(Reach.Blocked(BlockReason.NotPaired)),
                liveness = Liveness.Live,
                agentVersion = agent.version,
                fcVariant = FcVariant.Unknown,
                carriedDroneId = null,
                lastSeenMs = agent.lastSeenMs,
            )
        }
        return out.values.toList()
    }

    /** How good a station's claim to a drone is, best first. */
    private enum class Standing {
        /** Its current table has the drone on a link. */
        Carries,

        /** Its last table had, but it is overdue: the path stays, the picture does not. */
        Carried,

        /** It lists the drone and hears nothing of it. */
        Lists,

        /** It does not answer. */
        Silent,
    }

    private class FleetClaim(val standing: Standing, val summary: NodeSummary)

    /**
     * A drone of [ground]'s fleet, reached through the station with no key of its own. A station
     * that has stopped answering reaches nothing, and what an old table says of a drone, its
     * stream names included, is not shown: its slot may be another drone's by now.
     */
    private fun fleetClaim(m: FleetMemberWire, ground: NodeSummary, poll: NodePoll, nowMs: Long): FleetClaim {
        val answering = ground.liveness == Liveness.Live && Reach.Lan in ground.reaches
        val bearer = when (m.bearer) {
            "wifi" -> FleetBearer.Wifi
            "rtl" -> FleetBearer.Radio
            else -> FleetBearer.None
        }
        val linked = bearer != FleetBearer.None
        val fresh = answering && poll.fleetAtMs?.let { nowMs - it <= poll.maxAgeMs } == true
        val heard = fresh && linked
        // Pictures can still arrive from a drone whose status is silent.
        val plays = heard || (fresh && m.video.lastFrameAgeMs?.let { it < PLAYING_MS } == true)
        val standing = when {
            !answering -> Standing.Silent
            heard -> Standing.Carries
            linked -> Standing.Carried
            else -> Standing.Lists
        }
        val summary = NodeSummary(
            id = DeviceId(m.deviceId),
            name = m.name.ifBlank { m.deviceId },
            profile = NodeProfile.Drone,
            reaches = listOf(if (answering) Reach.ViaGround(ground.id) else Reach.Blocked(BlockReason.Offline)),
            liveness = if (heard) Liveness.Live else Liveness.Offline,
            agentVersion = null,
            fcVariant = FcVariant.Unknown,
            carriedDroneId = null,
            // The station's `last_seen_ms` is on its own clock, so only its poll dates the drone here.
            lastSeenMs = ground.lastSeenMs.takeIf { heard },
            fleet = FleetMembership(
                groundId = ground.id,
                slot = m.slot,
                bearer = if (heard) bearer else FleetBearer.None,
                signalDbm = m.signalDbm.takeIf { heard },
                tier = VideoTier.of(m.tier),
                gridPath = m.video.gridPath.takeIf { plays },
                mainPath = m.video.mainPath.takeIf { plays },
                systemIdConflict = m.systemIdConflict,
                armed = m.armed.takeIf { heard },
                linkNote = m.linkNote?.takeIf { heard && it.isNotBlank() },
            ),
        )
        return FleetClaim(standing, summary)
    }

    /** A drone paired with this phone gains its place in a fleet; only the station that place is in may reach it. */
    private fun withMembership(existing: NodeSummary, member: NodeSummary): NodeSummary = existing.copy(
        name = existing.name.takeUnless { it == existing.id.value } ?: member.name,
        reaches = existing.reaches.filterNot { it is Reach.ViaGround } + member.reaches.filterNot { it is Reach.Blocked },
        liveness = minOf(existing.liveness, member.liveness),
        lastSeenMs = listOfNotNull(existing.lastSeenMs, member.lastSeenMs).maxOrNull(),
        fleet = member.fleet,
    )

    fun liveness(lastOkMs: Long?, nowMs: Long): Liveness {
        if (lastOkMs == null) return Liveness.Offline
        val age = nowMs - lastOkMs
        return when {
            age < LIVE_MS -> Liveness.Live
            age < STALE_MS -> Liveness.Stale
            else -> Liveness.Offline
        }
    }

    fun profile(value: String?): NodeProfile = when (value?.lowercase()?.replace('_', '-')) {
        "drone" -> NodeProfile.Drone
        "ground-station" -> NodeProfile.GroundStation
        "workstation" -> NodeProfile.Workstation
        "visor" -> NodeProfile.Visor
        else -> NodeProfile.Unknown
    }

    fun fcVariant(status: StatusFull?): FcVariant {
        val firmware = status?.fcFirmware?.lowercase()
        val variant = status?.fcVariant?.lowercase()
        return when {
            firmware == "ardupilot" -> FcVariant.MavlinkArdupilot
            firmware == "px4" -> FcVariant.MavlinkPx4
            firmware in MSP_FIRMWARE || variant in MSP_FIRMWARE -> FcVariant.Msp
            else -> FcVariant.Unknown
        }
    }

    private val MSP_FIRMWARE = setOf("betaflight", "inav", "msp")
}
