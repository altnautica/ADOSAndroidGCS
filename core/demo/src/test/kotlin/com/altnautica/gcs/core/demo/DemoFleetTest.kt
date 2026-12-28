package com.altnautica.gcs.core.demo

import com.altnautica.gcs.core.mavlink.MavlinkFrameParser
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.Reach
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo ground station carries a fleet the app treats like a real one. */
class DemoFleetTest {

    private val via = Reach.ViaGround(DemoIds.GROUND)
    private val nodes = DemoFleet.nodes(emptyMap())
    private val live = nodes.filter { it.liveness == Liveness.Live }

    @Test
    fun `every drone that is heard can be told apart from the others`() {
        assertTrue(live.size > 1)
        assertEquals("one is switched off", nodes.size - 1, live.size)
        assertEquals("each has its own streams", live.size, live.map { it.fleet!!.gridPath }.toSet().size)
    }

    @Test
    fun `a drone's simulated link speaks under the id of its slot`() = runBlocking {
        val provider = DemoTransportProvider(mockk(relaxed = true))
        val drone = live.last()
        assertTrue(provider.supports(drone, via))
        val transport = provider.open(drone, via)
        try {
            val parser = MavlinkFrameParser()
            var heard: Int? = null
            withTimeout(5_000) {
                transport.incoming.first { bytes ->
                    heard = parser.parse(bytes).firstOrNull()?.sysId
                    heard != null
                }
            }
            assertEquals(drone.fleet!!.slot, heard)
        } finally {
            transport.close()
        }
    }
}
