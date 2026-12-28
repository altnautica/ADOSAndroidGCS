package com.altnautica.gcs.core.link.fleet

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Optional
import javax.inject.Inject
import javax.inject.Singleton

/** Where the relay secret the phone issued a drone stands. */
enum class RelaySecretState {
    /** Not yet confirmed (the drone is off, out of range, or not yet offered). */
    Pending,

    /** The drone holds this phone's secret. */
    Held,

    /** The drone holds another ground's secret; it must be rebound to change hands. Not retried. */
    Conflict,
}

/**
 * Tells each enrolled drone the slot and the relay secret the phone issued
 * it, over the aux uplink's Request lane, every [INTERVAL_MS] until the fleet
 * agrees, as the ground station's slot reconciler does. The secret goes first
 * (the slot write carries a ticket the drone can only check once it holds the
 * secret). The drone is asked with a ticket whether it holds it: one that does
 * says so and nothing secret goes on the air, one that holds none names a key
 * and is offered the secret sealed to it ([RelaySecretOffer]), because every
 * drone hears the uplink. A drone that holds another secret refuses the ticket
 * and is reported, not re-offered. The drone answers an accepted slot with a 2xx (its radio moves
 * onto it once the vehicle is disarmed, `radio_restart: "pending"`), so a 2xx
 * is the acknowledgement whatever the body says; it answers a slot its radio
 * would refuse with 422, which no retry can change, so that slot is reported
 * and not re-offered until the registry issues another. Acknowledgements live
 * in memory: a restart restates once.
 *
 * Runs while the phone is the fleet's ground and holds the uplink: the radio
 * session launches [run] in that run's scope.
 */
@Singleton
class SlotReconciler internal constructor(
    private val store: FleetGroundStore,
    private val lane: FleetRequestLane?,
    private val sealer: PeerSealer?,
    private val intervalMs: Long,
) {
    @Inject constructor(store: FleetGroundStore, lane: Optional<FleetRequestLane>, sealer: Optional<PeerSealer>) :
        this(store, lane.orElse(null), sealer.orElse(null), INTERVAL_MS)

    private val _secrets = MutableStateFlow<Map<String, RelaySecretState>>(emptyMap())

    /** Per device id, where its relay secret stands, as last learned. */
    val secrets: StateFlow<Map<String, RelaySecretState>> = _secrets.asStateFlow()

    private val _slotsConfirmed = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Per device id, the slot the drone acknowledged. */
    val slotsConfirmed: StateFlow<Map<String, Int>> = _slotsConfirmed.asStateFlow()

    private val _slotsRefused = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Per device id, the slot the drone refused as one its radio cannot use (422). */
    val slotsRefused: StateFlow<Map<String, Int>> = _slotsRefused.asStateFlow()

    /** Reconciles until cancelled; returns at once when the radio's parts are not bound. */
    suspend fun run() {
        val lane = lane ?: return
        val sealer = sealer ?: return
        while (true) {
            tick(lane, sealer)
            delay(intervalMs)
        }
    }

    /** One pass over the fleet. */
    internal suspend fun tick(lane: FleetRequestLane, sealer: PeerSealer) {
        val slots = store.fleet.value?.slots ?: return
        val present = slots.map { it.deviceId }.toSet()
        _secrets.update { it.filterKeys(present::contains) }
        _slotsConfirmed.update { it.filterKeys(present::contains) }
        _slotsRefused.update { it.filterKeys(present::contains) }

        for (s in slots) {
            val secret = s.relaySecret ?: continue
            if (_secrets.value[s.deviceId] in SETTLED) continue
            val state = settleSecret(lane, sealer, s.deviceId, secret)
            _secrets.update { it + (s.deviceId to state) }
        }
        for (s in slots) {
            if (_slotsConfirmed.value[s.deviceId] == s.slot) continue
            if (_slotsRefused.value[s.deviceId] == s.slot) continue
            // A drone holding another ground's secret refuses every ticket this phone can mint.
            if (_secrets.value[s.deviceId] == RelaySecretState.Conflict) continue
            val secret = s.relaySecret ?: continue
            val body = """{"key":"$SLOT_KEY","value":${s.slot}}""".encodeToByteArray()
            val status = lane.request(s.deviceId, "PUT", CONFIG_PATH, JSON, body, secret)?.status
            when (status) {
                in 200..299 -> _slotsConfirmed.update { it + (s.deviceId to s.slot) }
                UNPROCESSABLE -> _slotsRefused.update { it + (s.deviceId to s.slot) }
            }
        }
    }

    /** Makes sure [deviceId] holds [secret]. No answer, or one that settles nothing, leaves it to the next pass. */
    private suspend fun settleSecret(lane: FleetRequestLane, sealer: PeerSealer, deviceId: String, secret: String): RelaySecretState {
        val asked = lane.request(deviceId, "GET", SECRET_PATH, null, ByteArray(0), secret) ?: return RelaySecretState.Pending
        if (asked.status == UNAUTHORIZED && refusalReason(asked.body) == BAD_SIGNATURE) return RelaySecretState.Conflict
        val standing = asked.takeIf { it.status == OK }?.let { RelaySecretOffer.standing(it.body) } ?: return RelaySecretState.Pending
        if (standing.held) return RelaySecretState.Held
        val offer = RelaySecretOffer.body(sealer, standing.key, deviceId, secret) ?: return RelaySecretState.Pending
        return when (lane.request(deviceId, "POST", SECRET_PATH, JSON, offer, null)?.status) {
            in 200..299 -> RelaySecretState.Held
            CONFLICT -> RelaySecretState.Conflict
            else -> RelaySecretState.Pending
        }
    }

    private fun refusalReason(body: ByteArray): String? = runCatching {
        Json.parseToJsonElement(body.decodeToString()).jsonObject["reason"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    companion object {
        const val INTERVAL_MS = 30_000L
        const val CONFIG_PATH = "/api/config"
        const val SECRET_PATH = "/api/relay/peer-secret"
        const val SLOT_KEY = "video.wfb.fleet_slot"
        private const val JSON = "application/json"
        private const val OK = 200
        private const val UNAUTHORIZED = 401
        private const val CONFLICT = 409

        /** The drone's word for a ticket its secret does not verify; any other refusal says nothing about the secret. */
        private const val BAD_SIGNATURE = "bad_signature"

        /** The drone's answer to a fleet identity its radio would refuse. */
        private const val UNPROCESSABLE = 422
        private val SETTLED = setOf(RelaySecretState.Held, RelaySecretState.Conflict)
    }
}
