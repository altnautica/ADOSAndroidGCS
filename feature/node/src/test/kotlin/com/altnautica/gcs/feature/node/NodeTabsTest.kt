package com.altnautica.gcs.feature.node

import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FcVariant
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import org.junit.Assert.assertEquals
import org.junit.Test

class NodeTabsTest {

    private fun node(profile: NodeProfile, vararg reaches: Reach) = NodeSummary(
        DeviceId("n"), "n", profile, reaches.toList(), Liveness.Live, null, FcVariant.Unknown, null, null,
    )

    @Test
    fun droneOnLanHasFullSet() {
        assertEquals(
            listOf(NodeTab.Overview, NodeTab.Logs, NodeTab.Agent),
            NodeTabs.tabsFor(node(NodeProfile.Drone, Reach.Lan)),
        )
    }

    @Test
    fun groundStationHasStationTabs() {
        assertEquals(
            listOf(
                NodeTab.Overview, NodeTab.CarriedDrones, NodeTab.Radio,
                NodeTab.Network, NodeTab.Mesh, NodeTab.Logs, NodeTab.Agent,
            ),
            NodeTabs.tabsFor(node(NodeProfile.GroundStation, Reach.Lan)),
        )
    }

    @Test
    fun workstationHasOverviewLogsAgent() {
        assertEquals(listOf(NodeTab.Overview, NodeTab.Logs, NodeTab.Agent), NodeTabs.tabsFor(node(NodeProfile.Workstation, Reach.Lan)))
    }

    @Test
    fun directFlightControllerDropsAgentTabsAndIsADrone() {
        assertEquals(
            listOf(NodeTab.Overview),
            NodeTabs.tabsFor(node(NodeProfile.Unknown, Reach.DirectFc)),
        )
    }

    @Test
    fun carriedDroneViaGroundKeepsAgentTabs() {
        val tabs = NodeTabs.tabsFor(node(NodeProfile.Drone, Reach.ViaGround(DeviceId("gs"))))
        assertEquals(NodeTab.Agent, tabs.last())
    }

    @Test
    fun radioOnlyDroneHasNoAgentTabs() {
        assertEquals(
            listOf(NodeTab.Overview),
            NodeTabs.tabsFor(node(NodeProfile.Drone, Reach.PhoneRadio)),
        )
    }

    @Test
    fun visorHasCaptureAndSessions() {
        assertEquals(
            listOf(NodeTab.Overview, NodeTab.Capture, NodeTab.Sessions, NodeTab.Logs, NodeTab.Agent),
            NodeTabs.tabsFor(node(NodeProfile.Visor, Reach.Lan)),
        )
    }

    @Test
    fun visorWithoutAgentLinkKeepsOverviewOnly() {
        assertEquals(listOf(NodeTab.Overview), NodeTabs.tabsFor(node(NodeProfile.Visor, Reach.PhoneRadio)))
    }

    @Test
    fun groundStationGainsGnssAndLoraWhenFitted() {
        assertEquals(
            listOf(
                NodeTab.Overview, NodeTab.CarriedDrones, NodeTab.Radio,
                NodeTab.Network, NodeTab.Gnss, NodeTab.Lora, NodeTab.Mesh, NodeTab.Logs, NodeTab.Agent,
            ),
            NodeTabs.tabsFor(node(NodeProfile.GroundStation, Reach.Lan), StationFeatures(gnss = true, lora = true)),
        )
        val gnssOnly = NodeTabs.tabsFor(node(NodeProfile.GroundStation, Reach.Lan), StationFeatures(gnss = true))
        assertEquals(true, NodeTab.Gnss in gnssOnly)
        assertEquals(false, NodeTab.Lora in gnssOnly)
    }

    @Test
    fun unknownAgentIsNotADroneAndGetsAgentOnly() {
        assertEquals(listOf(NodeTab.Agent), NodeTabs.tabsFor(node(NodeProfile.Unknown, Reach.Lan)))
    }

    @Test
    fun flightControllerSurfacesFollowProfileAndReach() {
        assertEquals(true, NodeTabs.hasFlightController(node(NodeProfile.Drone, Reach.PhoneRadio)))
        assertEquals(true, NodeTabs.hasFlightController(node(NodeProfile.Unknown, Reach.DirectFc)))
        assertEquals(false, NodeTabs.hasFlightController(node(NodeProfile.Unknown, Reach.Lan)))
        assertEquals(false, NodeTabs.hasFlightController(node(NodeProfile.GroundStation, Reach.Lan)))
        assertEquals(false, NodeTabs.hasFlightController(node(NodeProfile.Visor, Reach.DirectFc)))
    }
}
