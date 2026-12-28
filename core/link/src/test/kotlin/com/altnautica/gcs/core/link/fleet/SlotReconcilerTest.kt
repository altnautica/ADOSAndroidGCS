package com.altnautica.gcs.core.link.fleet

import com.altnautica.gcs.core.data.vault.CredentialVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotReconcilerTest {

    private data class Call(val deviceId: String, val method: String, val path: String, val contentType: String?, val body: String, val secret: String?)

    /** A Request lane standing in for the radio: answers per (device, path) and records every call. A drone holds no secret until told. */
    private class FakeLane(var held: Boolean = false, var ask: LaneAnswer? = null, var answer: (Call) -> Int?) : FleetRequestLane {
        val calls = mutableListOf<Call>()
        override suspend fun request(deviceId: String, method: String, path: String, contentType: String?, body: ByteArray, relaySecretHex: String?): LaneAnswer? {
            val c = Call(deviceId, method, path, contentType, body.decodeToString(), relaySecretHex)
            calls += c
            val status = answer(c) ?: return null
            if (method != "GET") return LaneAnswer(status, ByteArray(0))
            return ask ?: LaneAnswer(200, """{"held":$held,"key":"${"0a".repeat(32)}"}""".encodeToByteArray())
        }
    }

    /** Shows what was sealed, for whom and to which key, in place of a cipher. */
    private val sealer = object : PeerSealer {
        override fun seal(peerPublic: ByteArray, context: ByteArray, plaintext: ByteArray) =
            SealedToPeer(peerPublic, ByteArray(12), "sealed".toByteArray())
    }

    private val sealedOffer = """{"eph_pub":"${"0a".repeat(32)}","nonce":"${"00".repeat(12)}","sealed":"c2VhbGVk"}"""

    @Test
    fun `a drone that holds no secret gets it sealed to the key it names and then its slot under a ticket`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        val secret = store.fleet.value!!.slots.single().relaySecret!!
        val lane = FakeLane { 200 }
        reconciler(store, lane).tick(lane, sealer)

        assertEquals(3, lane.calls.size)
        val (ask, offer, slot) = lane.calls
        assertEquals(Call("drone-aa01", "GET", "/api/relay/peer-secret", null, "", secret), ask)
        assertEquals(Call("drone-aa01", "POST", "/api/relay/peer-secret", "application/json", sealedOffer, null), offer)
        assertTrue("never in plain form", lane.calls.none { secret in it.body })
        assertEquals(Call("drone-aa01", "PUT", "/api/config", "application/json", """{"key":"video.wfb.fleet_slot","value":1}""", secret), slot)
    }

    @Test
    fun `a drone that holds the secret is not offered it again`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane(held = true) { 200 }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        assertEquals(RelaySecretState.Held, r.secrets.value["drone-aa01"])
        assertEquals(listOf("GET", "PUT"), lane.calls.map { it.method })
    }

    @Test
    fun `a ticket another secret refuses is a conflict and any other refusal is asked again`() = runTest {
        for ((reason, state) in listOf("bad_signature" to RelaySecretState.Conflict, "expired" to RelaySecretState.Pending)) {
            val store = boundStore()
            store.enrol("drone-aa01")
            val lane = FakeLane(ask = LaneAnswer(401, """{"error":"E_RELAY_TICKET","reason":"$reason"}""".encodeToByteArray())) { 200 }
            val r = reconciler(store, lane)
            r.tick(lane, sealer)
            assertEquals(state, r.secrets.value["drone-aa01"])
            assertTrue("nothing secret on the air", lane.calls.none { it.method == "POST" })
        }
    }

    @Test
    fun `an agreeing fleet goes quiet`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane { 200 }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        lane.calls.clear()
        r.tick(lane, sealer)
        assertTrue(lane.calls.isEmpty())
        assertEquals(RelaySecretState.Held, r.secrets.value["drone-aa01"])
        assertEquals(1, r.slotsConfirmed.value["drone-aa01"])
    }

    @Test
    fun `a drone that does not answer is restated next tick`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane { null }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        assertEquals(RelaySecretState.Pending, r.secrets.value["drone-aa01"])
        lane.calls.clear()
        lane.answer = { 200 }
        r.tick(lane, sealer)
        assertEquals(3, lane.calls.size)
        assertEquals(1, r.slotsConfirmed.value["drone-aa01"])
    }

    @Test
    fun `a drone holding another ground's secret is reported once and not retried`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane { if (it.method == "POST") 409 else 200 }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        assertEquals(RelaySecretState.Conflict, r.secrets.value["drone-aa01"])
        assertTrue("no slot write a conflicted drone would refuse", lane.calls.none { it.method == "PUT" })
        lane.calls.clear()
        r.tick(lane, sealer)
        assertTrue(lane.calls.isEmpty())
    }

    @Test
    fun `a refused slot write is retried`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane { if (it.path == SlotReconciler.CONFIG_PATH) 401 else 200 }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        assertNull(r.slotsConfirmed.value["drone-aa01"])
        lane.calls.clear()
        r.tick(lane, sealer)
        assertEquals(listOf(SlotReconciler.CONFIG_PATH), lane.calls.map { it.path })
    }

    @Test
    fun `a slot the drone accepted with its radio restart still pending is acknowledged`() = runTest {
        // The drone writes the slot and answers 200 `radio_restart: "pending"`:
        // its radio moves onto the slot once the vehicle is disarmed, so the
        // write is done and restating it every tick would change nothing.
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane { 200 }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        assertEquals(1, r.slotsConfirmed.value["drone-aa01"])
        assertNull(r.slotsRefused.value["drone-aa01"])
        lane.calls.clear()
        r.tick(lane, sealer)
        assertTrue(lane.calls.isEmpty())
    }

    @Test
    fun `a slot the drone's radio would refuse is reported and not re-offered`() = runTest {
        // 422: the drone refuses a fleet identity its radio cannot come up on.
        // No retry changes that, so the slot is reported rather than restated
        // every tick, and is never read as acknowledged.
        val store = boundStore()
        store.enrol("drone-aa01")
        val lane = FakeLane { if (it.path == SlotReconciler.CONFIG_PATH) 422 else 200 }
        val r = reconciler(store, lane)
        r.tick(lane, sealer)
        assertNull(r.slotsConfirmed.value["drone-aa01"])
        assertEquals(1, r.slotsRefused.value["drone-aa01"])
        lane.calls.clear()
        r.tick(lane, sealer)
        assertTrue(lane.calls.isEmpty())
    }

    @Test
    fun `every enrolled drone is told its own slot`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        store.enrol("drone-bb02")
        val lane = FakeLane { 200 }
        reconciler(store, lane).tick(lane, sealer)
        val slotWrites = lane.calls.filter { it.path == SlotReconciler.CONFIG_PATH }.associate { it.deviceId to it.body }
        assertEquals("""{"key":"video.wfb.fleet_slot","value":1}""", slotWrites["drone-aa01"])
        assertEquals("""{"key":"video.wfb.fleet_slot","value":2}""", slotWrites["drone-bb02"])
    }

    @Test
    fun `with no Request lane bound the reconciler does nothing`() = runTest {
        val store = boundStore()
        store.enrol("drone-aa01")
        SlotReconciler(store, null, sealer, 10).run()
    }

    private fun reconciler(store: FleetGroundStore, lane: FleetRequestLane) = SlotReconciler(store, lane, sealer, SlotReconciler.INTERVAL_MS)

    private suspend fun kotlinx.coroutines.test.TestScope.boundStore(): FleetGroundStore {
        val vault = CredentialVault(MemoryPreferences(), PlainCipher, CoroutineScope(backgroundScope.coroutineContext))
        return FleetGroundStore(vault).apply { adopt(FleetKeys(ByteArray(64) { 1 }, ByteArray(64) { 2 }, ByteArray(32) { 3 }, "fp")) }
    }
}
