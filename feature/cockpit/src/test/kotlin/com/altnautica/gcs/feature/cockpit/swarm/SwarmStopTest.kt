package com.altnautica.gcs.feature.cockpit.swarm

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A slot reads stopped only on proof from that drone: the latch, plus an accepted Pause or the ground under it. */
class SwarmStopTest {
    private val heard = SlotStopReading(latched = true, epoch = 8, airborne = true, ghost = false, ageMs = 200)

    private fun verdict(
        epoch: Long? = 8,
        latch: StopSend = StopSend.None,
        pause: StopSend = StopSend.Ok,
        reading: SlotStopReading? = heard,
        elapsedMs: Long = SwarmStop.CONFIRM_MS,
    ) = SwarmStop.verdict(epoch, latch, pause, reading, elapsedMs)

    private fun not(reason: SlotStopReason, detail: String? = null) = SlotStopVerdict.NotConfirmed(reason, detail)

    @Test
    fun `proof from the drone confirms`() {
        assertEquals(SlotStopVerdict.Confirmed, verdict())
        assertEquals("its own agent took it, though nothing is heard", SlotStopVerdict.Confirmed, verdict(latch = StopSend.Ok, reading = null))
        assertEquals("on the ground there is nothing to pause", SlotStopVerdict.Confirmed, verdict(pause = StopSend.Failed("not_armed"), reading = heard.copy(airborne = false)))
        assertEquals("a later stop latched it", SlotStopVerdict.Confirmed, verdict(reading = heard.copy(epoch = 9)))
    }

    @Test
    fun `anything short of proof does not`() {
        assertEquals("latched by an earlier stop", not(SlotStopReason.NotLatched), verdict(reading = heard.copy(epoch = 7)))
        assertEquals("no node answered", not(SlotStopReason.NotLatched), verdict(epoch = null))
        assertEquals(not(SlotStopReason.Silent), verdict(reading = heard.copy(ghost = true, ageMs = 9_000)))
        assertEquals(not(SlotStopReason.Silent), verdict(reading = heard.copy(ageMs = 3_000)))
        assertEquals(not(SlotStopReason.Silent), verdict(reading = null))
        assertEquals(not(SlotStopReason.Resumed), verdict(latch = StopSend.Ok, reading = heard.copy(latched = false, epoch = 9)))
        assertEquals(not(SlotStopReason.PauseFailed, "failsafe"), verdict(pause = StopSend.Failed("failsafe")))
        assertEquals(not(SlotStopReason.PauseNoAnswer), verdict(pause = StopSend.Sending))
        assertEquals(not(SlotStopReason.PauseNotSent), verdict(pause = StopSend.None))
    }

    @Test
    fun `it waits for proof only until the deadline, and a refusal ends the wait at once`() {
        val early = SwarmStop.CONFIRM_MS - 1
        assertEquals(SlotStopVerdict.Waiting, verdict(reading = null, elapsedMs = early))
        assertEquals(SlotStopVerdict.Waiting, verdict(pause = StopSend.Sending, elapsedMs = early))
        assertEquals(not(SlotStopReason.PauseFailed, "failsafe"), verdict(pause = StopSend.Failed("failsafe"), elapsedMs = early))
    }

    private fun view(json: String, node: String = "gs") = SwarmWire.view(Json.parseToJsonElement(json), node)

    @Test
    fun `a ground station's table lists every slot issued or heard`() {
        val v = view(
            """{"fleet_id":4,"slot":0,"swarm_stop":{"latched":false,"epoch":3},
            "slots":[{"slot":1,"device_id":"a"},{"slot":2,"device_id":"b"}],
            "neighbors":[{"slot":2,"device_id":null,"stop_latched":true,"stop_epoch":5,"age_ms":120},{"slot":3,"airborne":false,"age_ms":10}]}""",
        )!!
        assertEquals(listOf(1 to "a", 2 to "b", 3 to null), v.slots.map { it.slot to it.deviceId })
        assertNull("issued, never heard", v.slots[0].reading)
        assertEquals("a row that does not say it landed may be flying", SlotStopReading(true, 5, true, false, 120), v.slots[1].reading)
        assertFalse(v.slots[2].reading!!.airborne)
        assertTrue(v.inSwarm("a"))
    }

    @Test
    fun `a drone alone is in no swarm unless a stop is held, and a node without a bus reports none`() {
        val alone = view("""{"fleet_id":4,"slot":1,"swarm_stop":{"latched":false,"epoch":0},"own":{"airborne":true},"slots":[],"neighbors":[]}""", "a")!!
        assertFalse(alone.inSwarm("a"))
        assertTrue(alone.copy(held = HeldStop(true, 9)).inSwarm("a"))
        assertNull(view("""{"fleet_id":null,"slot":null,"slots":[],"neighbors":[]}"""))
    }

    @Test
    fun `a flight command is taken only when the pilot or the flight controller says so`() {
        fun refusal(json: String) = SwarmWire.commandRefusal(Json.parseToJsonElement(json))
        assertNull(refusal("""{"via":"pilot","status":"ok"}"""))
        assertEquals("failsafe", refusal("""{"via":"pilot","status":"error","message":"pilot refused pause: failsafe"}"""))
        assertNull(refusal("""{"status":"ok","ack":{"accepted":true}}"""))
        assertEquals("DENIED", refusal("""{"status":"error","ack":{"accepted":false,"result_name":"DENIED"}}"""))
        assertEquals("sent without an answer", "no response", refusal("""{"status":"ok"}"""))
    }
}
