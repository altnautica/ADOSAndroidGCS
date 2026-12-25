package com.altnautica.gcs.core.link.manual

import com.altnautica.gcs.core.link.mavlink.VehicleTarget
import com.altnautica.gcs.core.link.testing.ScriptedLink
import com.altnautica.gcs.core.mavlink.enums.MavAutopilot
import com.altnautica.gcs.core.mavlink.enums.MavType
import com.altnautica.gcs.core.mavlink.messages.ManualControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a stick position and letting go of the sticks mean on the wire, per vehicle class. */
class ManualControlStreamerTest {

    private fun ardupilot(type: Int) = VehicleTarget(1, 1, MavAutopilot.MAV_AUTOPILOT_ARDUPILOTMEGA, type)
    private fun px4(type: Int) = VehicleTarget(1, 1, MavAutopilot.MAV_AUTOPILOT_PX4, type)

    private val copter = ardupilot(MavType.MAV_TYPE_QUADROTOR)
    private val plane = ardupilot(MavType.MAV_TYPE_FIXED_WING)
    private val quadplane = ardupilot(MavType.MAV_TYPE_VTOL_TILTROTOR)
    private val rover = ardupilot(MavType.MAV_TYPE_GROUND_ROVER)
    private val boat = ardupilot(MavType.MAV_TYPE_SURFACE_BOAT)
    private val sub = ardupilot(MavType.MAV_TYPE_SUBMARINE)
    private val px4Copter = px4(MavType.MAV_TYPE_QUADROTOR)
    private val px4Rover = px4(MavType.MAV_TYPE_GROUND_ROVER)
    private val unknown = VehicleTarget(1, 1, MavAutopilot.MAV_AUTOPILOT_GENERIC, MavType.MAV_TYPE_QUADROTOR)

    private val letGo = List(4) { 32767 }
    private val sticks = ManualControlInput(pitch = -0.5f, roll = 0.25f, throttle = 1f, yaw = 1f, buttons = 0)

    private fun ScriptedLink.axes(): List<List<Int>> = sent.map { (it as ManualControl).run { listOf(x, y, z, r) } }

    /** The frames that follow a stream stopped after its first stick frame. */
    private suspend fun TestScope.released(target: VehicleTarget): List<List<Int>> {
        val link = ScriptedLink(target)
        val streamer = MavlinkManualControlStreamer(backgroundScope, link)
        streamer.start(MutableStateFlow(sticks))
        runCurrent()
        link.sent.clear()
        streamer.stop()
        advanceTimeBy(1_000)
        return link.axes()
    }

    @Test
    fun `throttle down, centred and up per vehicle class`() {
        for ((target, z) in listOf(
            rover to listOf(-1000, 0, 1000),
            boat to listOf(-1000, 0, 1000),
            copter to listOf(0, 500, 1000),
            plane to listOf(0, 500, 1000),
            quadplane to listOf(0, 500, 1000),
            sub to listOf(0, 500, 1000),
            px4Copter to listOf(0, 500, 1000),
            px4Rover to listOf(0, 500, 1000),
            unknown to listOf(0, 500, 1000),
        )) {
            assertEquals("$target", z, listOf(0f, 0.5f, 1f).map { MavlinkManualControlStreamer.encode(target, sticks.copy(throttle = it)).z })
        }
    }

    @Test
    fun `ArduCopter and ArduPlane get their channels back at once`() = runTest {
        for (target in listOf(copter, plane, quadplane)) assertEquals("$target", List(3) { letGo }, released(target))
    }

    @Test
    fun `ArduSub, PX4 and unknown firmware get centred sticks`() = runTest {
        for (target in listOf(sub, px4Copter, px4Rover, unknown)) {
            assertEquals("$target", List(3) { listOf(0, 0, 500, 0) }, released(target))
        }
    }

    @Test
    fun `a rover or boat is stopped first and let go 100 ms later`() = runTest {
        for (target in listOf(rover, boat)) {
            val link = ScriptedLink(target)
            val streamer = MavlinkManualControlStreamer(backgroundScope, link)
            streamer.start(MutableStateFlow(sticks))
            runCurrent()
            link.sent.clear()
            streamer.stop()
            advanceTimeBy(100)
            assertEquals("$target", listOf(listOf(0, 0, 0, 0)), link.axes())
            runCurrent()
            assertEquals("$target", List(3) { letGo }, link.axes().drop(1))
        }
    }

    @Test
    fun `sticks taken up again are not let go`() = runTest {
        val link = ScriptedLink(rover)
        val streamer = MavlinkManualControlStreamer(backgroundScope, link)
        val input = MutableStateFlow(sticks)
        streamer.start(input)
        runCurrent()
        streamer.stop()
        runCurrent()
        link.sent.clear()
        streamer.start(input)
        advanceTimeBy(1_000)
        assertEquals(setOf(listOf(-500, 250, 1000, 1000)), link.axes().toSet())
    }

    @Test
    fun `a second stop neither repeats nor cuts short the release`() = runTest {
        val link = ScriptedLink(rover)
        val streamer = MavlinkManualControlStreamer(backgroundScope, link)
        streamer.stop()
        runCurrent()
        assertEquals("nothing to let go before a stick frame", 0, link.sent.size)
        streamer.start(MutableStateFlow(sticks))
        runCurrent()
        link.sent.clear()
        streamer.stop()
        advanceTimeBy(50)
        streamer.stop()
        advanceTimeBy(1_000)
        assertEquals(listOf(listOf(0, 0, 0, 0)) + List(3) { letGo }, link.axes())
    }

    @Test
    fun `a closing link lets go even after its scope ended`() = runTest {
        val link = ScriptedLink(rover)
        val scope = CoroutineScope(coroutineContext + Job())
        val streamer = MavlinkManualControlStreamer(scope, link)
        streamer.start(MutableStateFlow(sticks))
        runCurrent()
        link.sent.clear()
        scope.cancel()
        streamer.release()
        assertEquals(listOf(listOf(0, 0, 0, 0)) + List(3) { letGo }, link.axes())
        streamer.release()
        assertEquals("released once", 4, link.sent.size)
    }
}
