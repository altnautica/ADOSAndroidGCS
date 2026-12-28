package com.altnautica.gcs.core.agent.groundstation

import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.FleetMembersWire
import com.altnautica.gcs.core.agent.model.FocusReleasedWire
import com.altnautica.gcs.core.agent.model.FocusRequestWire
import com.altnautica.gcs.core.agent.model.FocusResultWire
import com.altnautica.gcs.core.agent.model.SelectRequestWire
import com.altnautica.gcs.core.agent.model.SelectResultWire
import com.altnautica.gcs.core.agent.model.api.MemberRemoved
import com.altnautica.gcs.core.agent.model.api.SlotReleased
import com.altnautica.gcs.core.agent.plugins.PluginApi
import com.altnautica.gcs.core.model.DeviceId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The drones a ground station carries, under `/api/v1/ground-station/fleet`. */
class FleetApi internal constructor(private val client: AgentClient) {

    suspend fun members(): AgentResult<FleetMembersWire> = client.get("$BASE/members", FleetMembersWire.serializer())

    /** Raises [drone] to full quality for [ttlS] seconds; repeat before then to keep it. */
    suspend fun focus(drone: DeviceId, holder: String, ttlS: Int): AgentResult<FocusResultWire> = client.send(
        "POST", "$BASE/focus",
        FocusRequestWire.serializer(), FocusRequestWire(drone.value, holder, ttlS),
        FocusResultWire.serializer(),
    )

    suspend fun releaseFocus(drone: DeviceId, holder: String): AgentResult<FocusReleasedWire> = client.sendJson(
        "DELETE", "$BASE/focus", null, FocusReleasedWire.serializer(),
        query = mapOf("device_id" to drone.value, "holder" to holder),
    )

    /**
     * Puts the station's own cockpit, controller and front panel on [drone]. While that controller
     * flies an armed drone the station answers `409 E_STICKS_IN_USE` unless [confirm] is set.
     */
    suspend fun select(drone: DeviceId, confirm: Boolean = false): AgentResult<SelectResultWire> = client.send(
        "POST", "$BASE/select",
        SelectRequestWire.serializer(), SelectRequestWire(drone.value, confirm),
        SelectResultWire.serializer(),
    )

    /**
     * Takes [drone] out of the fleet. The station asks the drone to drop the fleet's radio key and
     * frees its slot once it confirms; otherwise the slot stays reserved. A drone that is not heard is
     * refused with [NOT_HEARD] unless [force] is set; an armed one always is.
     */
    suspend fun remove(drone: DeviceId, force: Boolean = false): AgentResult<MemberRemoved> = client.sendJson(
        "DELETE", "$BASE/members/${AgentClient.segment(drone.value)}", null, MemberRemoved.serializer(),
        query = if (force) mapOf("force" to "true") else emptyMap(),
        waitS = REMOVE_WAIT_S,
    )

    /** Frees the reserved [slot] of a removed drone that never confirmed; the operator vouches that it is gone. */
    suspend fun releaseReserved(slot: Int): AgentResult<SlotReleased> =
        client.sendJson("DELETE", "$BASE/reserved/$slot", null, SlotReleased.serializer())

    companion object {
        /** The station's controller is flying an armed drone; ask before moving it. */
        const val STICKS_IN_USE = "E_STICKS_IN_USE"

        /** The drone cannot be asked to leave; ask the operator before removing it by force. */
        const val NOT_HEARD = "E_DRONE_NOT_HEARD"

        /** The station asks the drone over every link it has before it answers. */
        private const val REMOVE_WAIT_S = 30L

        private const val BASE = "api/v1/ground-station/fleet"

        /** WebSocket of every drone's detections (needs a [PluginApi.DETECTIONS_TICKET_SCOPE] ticket): `{device_id, batch}` frames. */
        const val DETECTIONS_WS_PATH = "$BASE/detections/ws"

        /**
         * The batch in one frame of [DETECTIONS_WS_PATH] when it is [drone]'s; null for another drone's
         * frame and for a keepalive. The stream carries the whole fleet, so a frame that does not
         * name [drone] at all is passed over without decoding it.
         */
        fun batchOf(frame: String, drone: DeviceId): String? {
            if (drone.value !in frame) return null
            val o = runCatching { Json.parseToJsonElement(frame) }.getOrNull() as? JsonObject ?: return null
            val from = (o["device_id"] as? JsonPrimitive)?.contentOrNull
            return (o["batch"] as? JsonObject)?.takeIf { from == drone.value }?.toString()
        }
    }
}
