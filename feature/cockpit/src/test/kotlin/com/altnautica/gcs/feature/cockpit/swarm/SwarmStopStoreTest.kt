package com.altnautica.gcs.feature.cockpit.swarm

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.model.CommandResult
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.skills.MonotonicClock
import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One press reaches every drone it can, and each slot keeps its own result. */
class SwarmStopStoreTest {
    private val gs = DeviceId("gs")
    private val a = DeviceId("a")
    private val b = DeviceId("b")
    private val dead = AgentResult.Err(AgentError.Network(IOException("unreachable")))

    /** Answers by `node/via path[ cmd]`; anything not scripted has no path. Logs every POST. */
    private inner class Reach : SwarmReach {
        val answers = mutableMapOf<String, suspend () -> AgentResult<JsonElement>?>()
        val posts = mutableListOf<String>()
        override fun stations(flown: DeviceId): Flow<SwarmStations> = MutableStateFlow(SwarmStations(setOf(gs), setOf(gs)))
        override suspend fun request(lane: SwarmLane, method: String, path: String, body: JsonObject?): AgentResult<JsonElement>? {
            val cmd = body?.get("cmd")?.let { " " + it.jsonPrimitive.content }.orEmpty()
            val key = lane.node.value + (lane.via?.let { "/" + it.value } ?: "") + " " + path.removePrefix("api/") + cmd
            if (method == "POST") posts += key
            return answers[key]?.invoke()
        }

        fun ok(key: String, json: String) {
            answers[key] = { AgentResult.Ok(Json.parseToJsonElement(json)) }
        }
    }

    /** Slots 1 (a, flown), 2 (b) and 3 (nobody known), heard by the ground station. */
    private fun table(stopped: Set<Int> = emptySet(), latched: Boolean = false) = """{"fleet_id":4,"slot":0,"swarm_stop":{"latched":$latched,"epoch":${if (latched) 50 else 0}},
        "slots":[{"slot":1,"device_id":"a"},{"slot":2,"device_id":"b"},{"slot":3,"device_id":null}],"neighbors":[
        ${(1..3).joinToString(",") { """{"slot":$it,"stop_latched":${it in stopped},"stop_epoch":${if (it in stopped) 50 else 0},"airborne":true,"age_ms":100}""" }}]}"""

    private fun TestScope.watching(reach: Reach): SwarmStopStore {
        val store = SwarmStopStore(reach, MonotonicClock { testScheduler.currentTime }, backgroundScope)
        backgroundScope.launch { store.watch(a) }
        runCurrent()
        return store
    }

    private fun SwarmStopStore.verdictsAt(now: Long) = state.value.verdicts(now).associate { it.slot.slot to it.verdict }

    @Test
    fun `each slot is judged on its own, never as one success`() = runTest {
        val reach = Reach()
        reach.ok("gs swarm/neighbors", table())
        reach.ok("gs swarm/stop", """{"ok":true,"epoch":50,"on_air":true}""")
        reach.ok("a/gs swarm/stop", """{"ok":true,"epoch":51,"on_air":false}""")
        reach.ok("a/gs command pausemission", """{"via":"pilot","status":"ok"}""")
        reach.ok("b/gs swarm/stop", """{"ok":true,"epoch":52,"on_air":false}""")
        reach.ok("b/gs command pausemission", """{"via":"pilot","status":"error","message":"pilot refused pause: failsafe"}""")
        val store = watching(reach)
        assertTrue(store.state.value.view(0)!!.inSwarm("a"))

        store.stop(null)
        reach.ok("gs swarm/neighbors", table(stopped = setOf(1, 2, 3)))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("a relayed drone and the station are all told", setOf("gs swarm/stop", "a/gs swarm/stop", "b/gs swarm/stop"), reach.posts.filter { it.endsWith("swarm/stop") && !it.matches(Regex("[ab] .*")) }.toSet())
        assertEquals(50L, store.state.value.run!!.epoch)
        val v = store.verdictsAt(testScheduler.currentTime)
        assertEquals(SlotStopVerdict.Confirmed, v[1])
        assertEquals(SlotStopVerdict.NotConfirmed(SlotStopReason.PauseFailed, "failsafe"), v[2])
        assertEquals("latched over the radio, but nobody here can pause it", SlotStopVerdict.NotConfirmed(SlotStopReason.PauseNotSent), v[3])
        assertFalse(store.state.value.run!!.notOnAir)
    }

    @Test
    fun `with nobody answering, no slot is confirmed and the stop is said not to be on the air`() = runTest {
        val reach = Reach()
        reach.ok("gs swarm/neighbors", table())
        val store = watching(reach)
        for (key in listOf("gs swarm/stop", "a/gs swarm/stop", "b/gs swarm/stop", "a/gs command pausemission")) reach.answers[key] = { dead }
        reach.answers["b/gs command pausemission"] = { awaitCancellation() }
        reach.answers["gs swarm/neighbors"] = { dead }
        store.stop(null)
        runCurrent()
        assertTrue(store.verdictsAt(testScheduler.currentTime).values.all { it == SlotStopVerdict.Waiting || it is SlotStopVerdict.NotConfirmed })
        advanceTimeBy(9_000)
        runCurrent()
        val v = store.verdictsAt(testScheduler.currentTime)
        assertEquals(setOf<SlotStopVerdict>(SlotStopVerdict.NotConfirmed(SlotStopReason.Silent)), v.values.toSet())
        assertEquals(3, v.size)
        assertTrue(store.state.value.run!!.notOnAir)
    }

    @Test
    fun `the flown drone is paused on its flight controller only when no agent answers`() = runTest {
        val reach = Reach()
        reach.ok("gs swarm/neighbors", table())
        reach.answers["a/gs command pausemission"] = { dead }
        var paused = 0
        val fc: suspend () -> CommandResult = { paused++; CommandResult.Accepted }
        val store = watching(reach)
        store.stop(fc)
        runCurrent()
        assertEquals("the other drones have no such link", 1, paused)
        assertEquals(StopSend.Ok, store.state.value.run!!.pause[1])

        reach.ok("a/gs command pausemission", """{"via":"pilot","status":"error","message":"pilot refused pause: failsafe"}""")
        store.stop(fc)
        runCurrent()
        assertEquals("a pilot that refused is not overridden", 1, paused)
        assertEquals(StopSend.Failed("failsafe"), store.state.value.run!!.pause[1])
    }

    @Test
    fun `answers to a replaced stop are dropped`() = runTest {
        val reach = Reach()
        reach.ok("gs swarm/neighbors", table())
        val store = watching(reach)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        reach.answers["a/gs command pausemission"] = {
            gate.await()
            AgentResult.Ok(Json.parseToJsonElement("""{"via":"pilot","status":"ok"}"""))
        }
        store.stop(null)
        runCurrent()
        reach.answers["a/gs command pausemission"] = { dead }
        store.stop(null)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(StopSend.Failed("no response"), store.state.value.run!!.pause[1])
    }

    @Test
    fun `a resume clears the stop, then hands every reachable drone back`() = runTest {
        val reach = Reach()
        reach.ok("gs swarm/neighbors", table(stopped = setOf(1, 2, 3), latched = true))
        val store = watching(reach)
        assertEquals("a stop sent elsewhere is judged too", SlotStopVerdict.NotConfirmed(SlotStopReason.PauseNotSent), store.verdictsAt(0)[1])

        assertEquals(SwarmResumeResult(failure = "no response"), store.resume())
        assertTrue("still held: nobody is handed back", reach.posts.none { it.endsWith("swarmresume") })

        reach.ok("gs swarm/resume", """{"ok":true,"epoch":60,"on_air":true}""")
        reach.ok("a/gs command swarmresume", """{"via":"pilot","status":"ok"}""")
        reach.ok("b/gs command swarmresume", """{"via":"pilot","status":"error","message":"pilot refused swarm_resume: landed"}""")
        assertEquals(SwarmResumeResult(failure = null, handedBack = 1, refused = listOf(2 to "landed", 3 to null)), store.resume())
    }

    @Test
    fun `another fleet's ground station is neither shown nor told`() = runTest {
        val other = DeviceId("gs2")
        val base = Reach()
        base.ok("gs swarm/neighbors", table())
        base.ok("gs2 swarm/neighbors", """{"fleet_id":9,"slot":0,"slots":[{"slot":5,"device_id":"z"}],"neighbors":[]}""")
        val reach = object : SwarmReach by base {
            override fun stations(flown: DeviceId) = MutableStateFlow(SwarmStations(setOf(gs, other), setOf(gs)))
        }
        val store = SwarmStopStore(reach, MonotonicClock { testScheduler.currentTime }, backgroundScope)
        backgroundScope.launch { store.watch(a) }
        runCurrent()
        assertEquals(listOf(1, 2, 3), store.state.value.view(0)!!.slots.map { it.slot })
        store.stop(null)
        runCurrent()
        assertTrue(base.posts.none { it.contains("gs2") })
    }
}
