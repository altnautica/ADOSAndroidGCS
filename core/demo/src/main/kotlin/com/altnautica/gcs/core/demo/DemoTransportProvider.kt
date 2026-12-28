package com.altnautica.gcs.core.demo

import com.altnautica.gcs.core.link.demo.DemoOptions
import com.altnautica.gcs.core.link.transport.DemoTransport
import com.altnautica.gcs.core.model.MavlinkByteTransport
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.TransportProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

/** Opens an in-process simulated vehicle for the demo drone and for each drone of the demo fleet. */
@Singleton
class DemoTransportProvider @Inject constructor(private val hub: DemoVehicleHub) : TransportProvider {

    override fun supports(node: NodeSummary, reach: Reach): Boolean = when (reach) {
        Reach.DirectFc -> node.id == DemoIds.DRONE
        is Reach.ViaGround -> reach.groundId == DemoIds.GROUND && DemoFleet.carries(node)
        else -> false
    }

    override suspend fun open(node: NodeSummary, reach: Reach): MavlinkByteTransport {
        require(supports(node, reach)) { "Not a demo vehicle: ${node.id.value}" }
        if (reach == Reach.DirectFc) return DemoTransport(Dispatchers.Default).also(hub::attach)
        val slot = checkNotNull(node.fleet).slot
        return DemoTransport(
            Dispatchers.Default,
            DemoOptions(systemId = slot, homeLatDeg = DemoOptions().homeLatDeg + slot * SPACING_DEG),
        )
    }

    private companion object {
        /** About 20 m between the fleet's take-off points. */
        const val SPACING_DEG = 0.00018
    }
}
