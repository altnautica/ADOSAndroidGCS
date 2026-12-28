package com.altnautica.gcs.core.agent.pilot

import com.altnautica.gcs.core.model.PilotActionResult
import com.altnautica.gcs.core.model.PilotState

/** One server frame of the pilot WebSocket (`/api/v1/pilot/stream`). */
sealed interface PilotFrame {
    /** `{kind:"pilot", ts_ms, data}` at 10 Hz. */
    data class State(val tsMs: Long?, val state: PilotState) : PilotFrame

    /** `{kind:"keepalive", ts_ms}` at 1 Hz while idle. */
    data class Keepalive(val tsMs: Long?) : PilotFrame

    /** `{kind:"action_result", name, id?, ok, err?}`: the pilot's answer to one `action`. */
    data class ActionResult(val name: String, val id: String?, val ok: Boolean, val err: String?) : PilotFrame {
        fun toResult(): PilotActionResult = when {
            ok -> PilotActionResult.Accepted
            err == PilotWire.DELIVERY_UNKNOWN -> PilotActionResult.NoAnswer
            else -> PilotActionResult.Refused(err)
        }
    }
}
