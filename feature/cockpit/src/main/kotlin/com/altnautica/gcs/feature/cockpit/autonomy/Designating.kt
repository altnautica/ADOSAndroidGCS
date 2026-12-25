package com.altnautica.gcs.feature.cockpit.autonomy

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.extensions.data.ApiResult
import com.altnautica.gcs.core.extensions.data.ExtensionFailure
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The engine's own refusals of a designation, each with its spec text (`refusal.<code>`). */
private val DESIGNATE_REFUSALS = setOf("tracker_off", "track_gone")

/** The `POST /api/vision/designate` body for [d] on [cameraId], its box in frame px. */
internal fun designateBody(d: Detection, cameraId: String): JsonObject = buildJsonObject {
    put("camera_id", cameraId)
    put("bbox", buildJsonObject {
        put("x", d.box.x)
        put("y", d.box.y)
        put("width", d.box.w)
        put("height", d.box.h)
    })
    // The agent locks this track or refuses: never whoever stands in the box by now.
    d.trackId?.let { put("track_id", it) }
    if (d.classLabel.isNotEmpty()) {
        put("class_label", d.classLabel)
        put("confidence", d.confidence)
    }
}

/** Null when [r] took the designation, else the reason key of its refusal; a null [r] never reached the node. */
internal fun localRefusal(r: AgentResult<JsonElement>?): String? = when (r) {
    is AgentResult.Ok -> refusal(r.value, null)
    is AgentResult.Err -> refusal(null, (r.error as? AgentError.Server)?.message)
    null -> refusal(null, null)
}

/** [localRefusal] for a node reached over its own API. */
internal fun nodeRefusal(r: ApiResult<JsonElement>?): String? = when (r) {
    is ApiResult.Ok -> refusal(r.value, null)
    is ApiResult.Err -> refusal(null, (r.failure as? ExtensionFailure.Refused)?.message)
    null -> refusal(null, null)
}

private fun refusal(reply: JsonElement?, message: String?): String? {
    val taken = ((reply as? JsonObject)?.get("designated") as? JsonPrimitive)?.booleanOrNull == true
    return if (taken) null else message?.takeIf { it in DESIGNATE_REFUSALS } ?: CockpitAutonomy.REASON_REFUSED
}
