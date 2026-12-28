package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.FocusResultWire
import com.altnautica.gcs.core.model.DeviceId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.net.SocketTimeoutException

/** A viewer keeps a fleet drone in focus for as long as it watches, and gives it back after. */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetFocusHoldTest {

    private val ground = DeviceId("ground-0001")
    private val drone = DeviceId("drone-0001")

    private class Station : FleetFocusAgent {
        val calls = mutableListOf<String>()
        val holders = mutableListOf<String>()
        var answer: (DeviceId) -> AgentResult<FocusResultWire> = { AgentResult.Ok(FocusResultWire(it.value, granted = true, tier = "main")) }

        override suspend fun focus(drone: DeviceId, holder: String, ttlS: Int): AgentResult<FocusResultWire> {
            calls += "focus ${drone.value} $ttlS"
            holders += holder
            return answer(drone)
        }

        override suspend fun release(drone: DeviceId, holder: String) {
            calls += "release ${drone.value}"
            holders += holder
        }
    }

    private fun TestScope.hold(station: FleetFocusAgent?) = FleetFocusHold(backgroundScope, "android:0123456789abcdef") { station }

    /** Watches [drone] and records every state the hold reports. */
    private fun TestScope.watch(hold: FleetFocusHold, seen: MutableList<FocusState> = mutableListOf()): Job =
        backgroundScope.launch { hold.hold(ground, drone).collect { seen += it } }

    @Test
    fun `focus is asked for 30 s, renewed every 10 s and released on leaving`() = runTest {
        val station = Station()
        val seen = mutableListOf<FocusState>()
        val watching = watch(hold(station), seen)
        runCurrent()
        assertEquals(listOf("focus drone-0001 30"), station.calls)
        advanceTimeBy(9_999)
        assertEquals("not renewed before 10 s", 1, station.calls.size)
        advanceTimeBy(10_002)
        assertEquals("renewed at 10 and 20 s", 3, station.calls.size)
        assertEquals("one lease holder for the whole visit", 1, station.holders.toSet().size)

        watching.cancel()
        runCurrent()
        assertEquals("release drone-0001", station.calls.last())
        assertEquals("the release names the same holder", 1, station.holders.toSet().size)
        val settled = station.calls.size
        advanceTimeBy(60_000)
        assertEquals("nothing more once released", settled, station.calls.size)
        assertEquals(listOf(FocusState.Pending, FocusState.Granted), seen)
    }

    @Test
    fun `a refusal is passed on in the station's words and its end is noticed`() = runTest {
        val station = Station()
        station.answer = { AgentResult.Ok(FocusResultWire(it.value, granted = false, tier = "grid", reason = "Another drone took this focus.")) }
        val seen = mutableListOf<FocusState>()
        watch(hold(station), seen)
        runCurrent()
        assertEquals(listOf(FocusState.Pending, FocusState.Refused("Another drone took this focus.")), seen)

        station.answer = { AgentResult.Ok(FocusResultWire(it.value, granted = true, tier = "main")) }
        advanceTimeBy(FleetFocusHold.RENEW_MS + 1)
        assertEquals(FocusState.Granted, seen.last())
    }

    @Test
    fun `a station that does not answer is asked again every 2 s for as long as the view is open`() = runTest {
        val station = Station()
        station.answer = { AgentResult.Err(AgentError.Network(SocketTimeoutException("timeout"))) }
        val seen = mutableListOf<FocusState>()
        watch(hold(station), seen)
        advanceTimeBy(5 * 60_000L + 1)
        assertEquals("one request every 2 s, with no cap", 151, station.calls.size)
        assertEquals("no answer is no refusal", listOf<FocusState>(FocusState.Pending), seen)

        station.answer = { AgentResult.Ok(FocusResultWire(it.value, granted = true, tier = "main")) }
        advanceTimeBy(FleetFocusHold.RETRY_MS)
        assertEquals(FocusState.Granted, seen.last())
    }

    @Test
    fun `a new visit asks under a new holder, so the old one's release cannot end it`() = runTest {
        val station = Station()
        val hold = hold(station)
        val first = watch(hold)
        runCurrent()
        first.cancel()
        watch(hold)
        runCurrent()
        val (firstVisit, secondVisit) = station.calls.zip(station.holders).filter { it.first.startsWith("focus") }.map { it.second }
        assertNotEquals(firstVisit, secondVisit)
        val released = station.calls.zip(station.holders).filter { it.first.startsWith("release") }.map { it.second }
        assertEquals("only the first visit is released, whichever call arrives first", listOf(firstVisit), released)
    }
}
