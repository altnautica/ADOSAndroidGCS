package com.altnautica.gcs.radio.rx.auxlanes

import com.altnautica.gcs.core.agent.pilot.PilotMsgpack
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** What the phone reads of a drone's status frame: whose it is and whether it takes addressed frames ([DroneAddress]). */
internal class DroneStatus(val deviceId: String, val takesAddressed: Boolean) {
    companion object {
        private const val SCHEMA_VERSION = 2

        /** Null for a frame of another schema version or without a device id. */
        fun parse(payload: ByteArray): DroneStatus? {
            val o = PilotMsgpack.decode(payload) as? JsonObject ?: return null
            fun field(key: String) = o[key] as? JsonPrimitive
            if (field("v")?.intOrNull != SCHEMA_VERSION) return null
            val id = field("id")?.contentOrNull?.ifBlank { null } ?: return null
            return DroneStatus(id, field("ta")?.intOrNull == DroneAddress.VERSION)
        }
    }
}
