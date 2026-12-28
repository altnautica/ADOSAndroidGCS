package com.altnautica.gcs.core.demo

import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FcVariant
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoTier

/**
 * The drones the demo ground station carries: most on its hotspot, one on the long-range
 * radio at a lower tier, one not heard. Each is reached only through the station.
 */
object DemoFleet {
    private const val SIZE = 8

    /** The slot on the long-range radio, and the one that is switched off. */
    private const val RADIO_SLOT = 7
    private const val SILENT_SLOT = 8

    fun nodes(heartbeats: Map<DeviceId, Long>): List<NodeSummary> = (1..SIZE).map { slot ->
        val id = DeviceId("demo-fleet-$slot")
        node(id, slot, heartbeats[id])
    }

    /** True for a drone of the demo fleet. */
    fun carries(node: NodeSummary): Boolean = node.fleet?.groundId == DemoIds.GROUND

    private fun node(id: DeviceId, slot: Int, lastSeenMs: Long?): NodeSummary {
        val bearer = when (slot) {
            RADIO_SLOT -> FleetBearer.Radio
            SILENT_SLOT -> FleetBearer.None
            else -> FleetBearer.Wifi
        }
        val heard = bearer != FleetBearer.None
        return NodeSummary(
            id = id,
            name = "Demo fleet $slot",
            profile = NodeProfile.Drone,
            reaches = listOf(Reach.ViaGround(DemoIds.GROUND)),
            liveness = if (heard) Liveness.Live else Liveness.Offline,
            agentVersion = null,
            fcVariant = FcVariant.MavlinkArdupilot,
            carriedDroneId = null,
            lastSeenMs = lastSeenMs,
            fleet = FleetMembership(
                groundId = DemoIds.GROUND,
                slot = slot,
                bearer = bearer,
                signalDbm = if (heard) -50 - 3 * slot else null,
                tier = if (bearer == FleetBearer.Radio) VideoTier.Low else VideoTier.Grid,
                gridPath = path(slot, "grid").takeIf { heard },
                mainPath = path(slot, "main").takeIf { heard },
                systemIdConflict = false,
                armed = if (heard) false else null,
            ),
        )
    }

    private fun path(slot: Int, tier: String) = "d${slot.toString().padStart(2, '0')}-$tier"
}
