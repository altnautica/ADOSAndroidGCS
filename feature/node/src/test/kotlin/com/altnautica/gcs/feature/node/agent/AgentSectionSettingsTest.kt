package com.altnautica.gcs.feature.node.agent

import com.altnautica.gcs.core.model.NodeProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An alert's Open settings lands on the Agent page section that holds those settings. */
class AgentSectionSettingsTest {
    @Test
    fun theFleetSectionEditsTheReturnHeightsUnderTheirOwnNames() {
        val keys = listOf("swarm.return_heights.base_m", "swarm.return_heights.step_m", "swarm.return_heights.max_m")
        val fleet = AgentSection.ALL.single { it.id == "fleet" }
        for (profile in listOf(NodeProfile.Drone, NodeProfile.GroundStation)) assertTrue(fleet.fieldsFor(profile).containsAll(keys))
        assertEquals(keys.toSet(), FIELD_TITLES.keys)
        assertEquals("three different names", 3, FIELD_TITLES.values.toSet().size)
    }

    @Test
    fun visionOpensVideoAndVision() = assertEquals("videoVision", AgentSection.forSettings("vision"))

    @Test
    fun aSectionOfTheSameIdOpensItself() = assertEquals("remoteAccess", AgentSection.forSettings("remoteAccess"))

    @Test
    fun aSectionThisPageLacksOpensTheList() = assertNull(AgentSection.forSettings("sensors"))
}
