package com.altnautica.gcs.feature.cockpit.swarm

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.altnautica.gcs.core.designsystem.theme.AdosTheme
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.feature.cockpit.flow.LocalCockpitStrings
import com.altnautica.gcs.feature.cockpit.testSpec
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Stop swarm: there while the drone is in a swarm, sent on one press, answered per slot. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SwarmStopButtonTest {
    @get:Rule
    val compose = createComposeRule()

    private val gs = DeviceId("gs")

    private class Host(initial: SwarmStopState, private val onStop: (SwarmStopState) -> SwarmStopState) : SwarmStopHost {
        override val state = MutableStateFlow(initial)
        var stops = 0
        override fun nowMs() = 10_000L
        override fun stop() {
            stops++
            state.value = onStop(state.value)
        }
        override suspend fun resume() = SwarmResumeResult(failure = null)
    }

    private fun swarm(vararg slots: SwarmSlot) =
        SwarmStopState(DeviceId("a"), SwarmStations(setOf(gs), setOf(gs)), mapOf(gs to (SwarmView(4, slots.toList(), HeldStop(false, 0)) to 10_000L)))

    private fun show(host: SwarmStopHost) = compose.setContent {
        AdosTheme { CompositionLocalProvider(LocalCockpitStrings provides testSpec.setupStrings) { SwarmStopButton(host, compact = false) } }
    }

    private val self = SwarmSlot(1, "a", SlotStopReading(true, 50, airborne = true, ghost = false, ageMs = 0))
    private val peer = SwarmSlot(2, "b", null)

    @Test
    fun `a drone alone shows no Stop swarm`() {
        show(Host(swarm(self)) { it })
        compose.onNodeWithTag(SWARM_STOP_TAG).assertDoesNotExist()
    }

    @Test
    fun `one press sends and shows each slot's own result`() {
        val host = Host(swarm(self, peer)) { s ->
            s.copy(
                lastRun = SwarmStopRun(
                    1, sentAtMs = 0, fleetId = 4, slots = listOf(self, peer),
                    latch = mapOf(1 to StopSend.Ok, 2 to StopSend.Failed("no response")),
                    pause = mapOf(1 to StopSend.Ok, 2 to StopSend.Failed("no response")),
                    airEpoch = 50,
                ),
            )
        }
        show(host)
        compose.onNodeWithText("Stop swarm").assertIsDisplayed()
        compose.onNodeWithTag(SWARM_STOP_TAG).performClick()
        assertEquals(1, host.stops)
        compose.onNodeWithText("1 of 2 slots confirmed stopped").assertIsDisplayed()
        compose.onNodeWithText("Stopped").assertIsDisplayed()
        compose.onNodeWithText("Not confirmed").assertIsDisplayed()
        compose.onNodeWithText("Nothing heard from this drone.").assertIsDisplayed()
    }
}
