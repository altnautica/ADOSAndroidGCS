package com.altnautica.gcs.core.agent.nav

import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.api.BatteryHealth
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Live autonomy feeds of one node: vision detections, the navigation stream
 * (pose, scan, nav, follow and follow events) and the live occupancy map.
 * Served by the node's agent, or in-process for a simulated node.
 */
interface AutonomyFeedApi {
    /** Detection batch text frames (agent wire shape, snake_case) until the stream closes. */
    fun detections(): Flow<String>

    /**
     * True when reading [detections] is itself what keeps the detector running, as through a
     * ground station: a client then sends no detection [visionDemand] of its own.
     */
    val detectionHeldByStream: Boolean get() = false

    /**
     * Navigation stream text frames `{kind, ts_ms, data}` until the stream closes. Each
     * text in [outbound] goes to the agent on the same socket (the `{"type":"view"}`
     * lease that names the camera and layers this client draws).
     */
    fun navStream(outbound: Flow<String>): Flow<String>

    /**
     * The pilot channel (`/api/v1/pilot/stream`): every text in [outgoing] (input,
     * release, action, session.take, hb frames) goes to the pilot; server frames
     * (`pilot`, `keepalive`, `action_result`) come back until the socket closes.
     */
    fun pilotStream(outgoing: Flow<String>): Flow<String>

    /**
     * `POST /api/vision/demand` equivalent: `{camera_id, hold_s, owner, kind?}` holds
     * (or with `hold_s` 0 releases) detection, depth or surfaces on a camera.
     */
    suspend fun visionDemand(body: JsonObject): AgentResult<JsonElement>

    /** `GET /api/vision/status`: registered models, backend state and detection health. */
    suspend fun visionStatus(): AgentResult<JsonObject>

    /** `PUT /api/vision/detector {model_id}`: makes a registered model the detector (the engine restarts). */
    suspend fun setDetector(modelId: String): AgentResult<JsonElement>

    /** Occupancy tiles changed after [since]: `{seq, frame, res_m, tile_cells, tiles[]}`. */
    suspend fun mapLive(since: Long): AgentResult<JsonObject>

    /**
     * `GET /api/v1/nav/status?view=<camera_id>:<layer,…>`: the latest frame of each kind
     * `{ts_ms, age_ms, data}`, projected to [view], which the request also leases. The
     * polling fallback when the navigation socket cannot open; null where no agent serves it.
     */
    suspend fun navStatus(view: String?): AgentResult<JsonObject>? = null

    /**
     * `GET /api/v1/battery`: the agent battery engine, with the FC's return reserve in
     * `thresholds.reserve_percent` and each pack's time to it. Null where no agent serves it.
     */
    suspend fun battery(): AgentResult<BatteryHealth>? = null

    /** The stored `vision.enabled` (`GET /api/config`); null where no agent serves it. */
    suspend fun visionEnabled(): AgentResult<Boolean>? = null

    /** `PUT /api/config {key: "vision.enabled", value: on}`; null where no agent serves it. */
    suspend fun setVisionEnabled(on: Boolean): AgentResult<JsonElement>? = null

    /**
     * `POST /api/services/ados-vision/restart`. An agent that does not restart the unit through its
     * API answers 200 with an "Unknown service" message. Null where no agent serves it.
     */
    suspend fun restartVision(): AgentResult<JsonElement>? = null

    /** Restart the agent supervisor ([com.altnautica.gcs.core.agent.AgentClient.restartSupervisor]); null where no agent serves it. */
    suspend fun restartAgent(): AgentResult<JsonElement>? = null

    /**
     * The compute node this drone's capture forwarder streams to: `compute_node_id` of the
     * Capture extension's `GET /api/plugins/com.altnautica.capture/x/capture/readiness`.
     * Null when none is resolved or no agent serves it.
     */
    suspend fun computeNodeId(): String? = null

    /**
     * Binary frames of [deviceId]'s world stream on this node's Reconstruct extension
     * (`/api/plugins/com.altnautica.reconstruct/x/ws/live/<device_id>`, needs a
     * `plugins.http:com.altnautica.reconstruct` ticket) until it closes. Null where no agent
     * serves it.
     */
    fun worldStream(deviceId: String): Flow<ByteArray>? = null
}

/**
 * Target and follow controls an in-process autonomy source answers (a simulated node);
 * an agent-served node takes these through its extension routes instead.
 */
interface AutonomyControlApi {
    /** `POST /api/vision/designate` equivalent: `{camera_id, bbox{x,y,width,height}}` in frame px. */
    suspend fun designate(body: JsonObject): AgentResult<JsonElement>

    /** `PUT /api/plugins/{id}/config {key, value}` equivalent. */
    suspend fun putPluginConfig(pluginId: String, key: String, value: JsonElement): AgentResult<JsonElement>
}

/** Host navigation and map routes (`/api/v1/nav/...`, `/api/v1/map/...`). */
class NavApi internal constructor(private val client: AgentClient) {

    /**
     * `GET /api/v1/nav/status[?view=]`: the latest frame of each kind with its age; absent
     * kinds are null. A [view] (`<camera_id>:<layer,…>`) leases that camera and layers.
     */
    suspend fun status(view: String? = null): AgentResult<JsonObject> =
        client.get(STATUS_PATH, JsonObject.serializer(), view?.let { mapOf("view" to it) } ?: emptyMap())

    /** `GET /api/vision/status`: registered models, backend state and detection health. */
    suspend fun visionStatus(): AgentResult<JsonObject> = client.get(VISION_STATUS_PATH, JsonObject.serializer())

    /** `GET /api/v1/map/live?since=`: occupancy tiles changed after [since]. */
    suspend fun mapLive(since: Long): AgentResult<JsonObject> =
        client.get(MAP_LIVE_PATH, JsonObject.serializer(), mapOf("since" to since.toString()))

    companion object {
        const val STATUS_PATH = "api/v1/nav/status"
        const val MAP_LIVE_PATH = "api/v1/map/live"
        const val VISION_STATUS_PATH = "api/vision/status"

        /** WebSocket path of the navigation stream (needs a `nav.stream` ticket). */
        const val STREAM_WS_PATH = "api/v1/nav/stream"
        const val STREAM_TICKET_SCOPE = "nav.stream"
    }
}
