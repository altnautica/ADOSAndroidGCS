package com.altnautica.gcs.feature.cockpit.autonomy

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.extensions.data.ExtensionApi
import com.altnautica.gcs.core.extensions.data.ExtensionReach
import com.altnautica.gcs.core.extensions.data.ExtensionRepository
import com.altnautica.gcs.core.extensions.data.PerceptionFeed
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.skills.MonotonicClock
import com.altnautica.gcs.feature.cockpit.hud.layers.LayerStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A ground station runs a drone's detector while somebody listens, so the cockpit listens only while boxes show. */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetBoxesTest {

    private val drone = DeviceId("drone-0001")
    private val via = ExtensionReach.ViaGround(DeviceId("ground-0001"))
    private val reach = MutableStateFlow<ExtensionReach>(ExtensionReach.Unreachable)
    private val boxesShown = MutableStateFlow(false)

    /** How many readers the detection stream has now. */
    private var readers = 0

    private fun TestScope.start() {
        // A real feed over a fake agent: a mocked feed's release function cannot be stubbed reliably.
        val absent = AgentResult.Err(AgentError.FeatureAbsent)
        val agent = mockk<ExtensionApi> {
            every { detections() } returns flow {
                readers++
                try {
                    awaitCancellation()
                } finally {
                    readers--
                }
            }
            every { navStream(any()) } returns emptyFlow()
            coEvery { navStatus(any()) } returns absent
            coEvery { mapLive(any()) } returns absent
            coEvery { computeNodeId() } returns null
        }
        val repo = mockk<ExtensionRepository> {
            coEvery { api(any()) } returns agent
            every { reachOf(any()) } returns reach
        }
        AutonomyFeed(
            backgroundScope, MonotonicClock { testScheduler.currentTime }, MutableStateFlow(drone), repo, PerceptionFeed(repo, backgroundScope),
            emptySet(), LayerStore(), emptyFlow(), { null }, boxesShown = boxesShown,
        ).start()
        runCurrent()
    }

    @Test
    fun `the station's stream is open only while the boxes show`() = runTest {
        reach.value = via
        start()
        assertEquals("the boxes are off", 0, readers)
        boxesShown.value = true
        runCurrent()
        assertEquals(1, readers)
        boxesShown.value = false
        runCurrent()
        assertEquals(0, readers)
    }

    @Test
    fun `a drone reached directly is read as before, and one out of reach is not`() = runTest {
        start()
        boxesShown.value = true
        runCurrent()
        assertEquals("no way to it", 0, readers)
        boxesShown.value = false
        reach.value = ExtensionReach.Lan
        runCurrent()
        assertEquals(1, readers)
        reach.value = via
        runCurrent()
        assertEquals("now only the station reaches it", 0, readers)
    }
}
