package com.altnautica.gcs.core.model

import kotlinx.coroutines.flow.Flow

/** Stable identity of an ADOS node (agent `device_id`, or a synthetic id for direct links). */
@JvmInline
value class DeviceId(val value: String)

/** Agent profile of a node. [Unknown] stays unknown: it is never treated as a drone. */
enum class NodeProfile { Drone, GroundStation, Workstation, Visor, Unknown }

enum class Liveness { Live, Stale, Offline }

enum class FcVariant { MavlinkArdupilot, MavlinkPx4, Msp, Unknown }

/** One way the app can reach a node. A node lists its reaches best-first. */
sealed interface Reach {
    /** Flight controller attached to the phone (USB serial, UDP or TCP). */
    data object DirectFc : Reach

    /** Agent reachable on the local network. */
    data object Lan : Reach

    /** Drone reached through the ground station that carries it. */
    data class ViaGround(val groundId: DeviceId) : Reach

    /** Receive-only link through a radio dongle attached to the phone. */
    data object PhoneRadio : Reach

    /** The node is known but cannot be reached for the given reason. */
    data class Blocked(val reason: BlockReason) : Reach
}

/**
 * Why a known node cannot be reached. [KeyRefused]: the node rejects the key this phone stored at
 * pairing. [StationTooOld]: its ground station cannot give one drone a link of its own, so what is
 * sent could reach another.
 */
enum class BlockReason { NotPaired, NoGrant, Offline, ReceiveOnly, KeyRefused, StationTooOld }

data class NodeSummary(
    val id: DeviceId,
    val name: String,
    val profile: NodeProfile,
    /** Ordered best-first. */
    val reaches: List<Reach>,
    val liveness: Liveness,
    val agentVersion: String?,
    val fcVariant: FcVariant,
    val carriedDroneId: DeviceId?,
    val lastSeenMs: Long?,
    /** The agent link runs over the operator's Tailscale network rather than the local network. */
    val viaTailnet: Boolean = false,
    /** Set for a drone of a ground station's fleet, reached through that station. */
    val fleet: FleetMembership? = null,
)

/** Producer of nodes for one link family; bound into a Hilt set. */
interface NodeSource {
    val nodes: Flow<List<NodeSummary>>
}
