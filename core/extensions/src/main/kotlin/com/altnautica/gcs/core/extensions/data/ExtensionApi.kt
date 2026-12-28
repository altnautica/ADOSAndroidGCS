package com.altnautica.gcs.core.extensions.data

import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.AgentClientFactory
import com.altnautica.gcs.core.agent.groundstation.FleetApi
import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.model.DeviceId
import kotlinx.serialization.json.JsonElement
import com.altnautica.gcs.core.agent.nav.AutonomyFeedApi
import com.altnautica.gcs.core.agent.nav.NavApi
import com.altnautica.gcs.core.agent.pilot.PilotWire
import com.altnautica.gcs.core.agent.plugins.PluginApi
import com.altnautica.gcs.core.agent.ws.AgentSockets
import com.altnautica.gcs.core.agent.ws.WsFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/** A failed extension call, reduced to what the UI shows. */
sealed interface ExtensionFailure {
    data object Unauthorized : ExtensionFailure
    data object PinRequired : ExtensionFailure
    data object FeatureAbsent : ExtensionFailure
    data class Network(val message: String?) : ExtensionFailure
    data class Refused(val message: String?) : ExtensionFailure

    companion object {
        fun from(e: AgentError): ExtensionFailure = when (e) {
            AgentError.Unauthorized -> Unauthorized
            is AgentError.PinRequired -> PinRequired
            AgentError.FeatureAbsent, AgentError.ProfileMismatch -> FeatureAbsent
            is AgentError.Network -> Network(e.cause.message)
            is AgentError.PeerApi -> Network(e.message ?: e.code)
            is AgentError.RelayTicket -> Refused(e.reason)
            is AgentError.Armed -> Refused("vehicle is armed")
            is AgentError.Server -> Refused(e.message ?: "HTTP ${e.code}")
        }
    }
}

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Err(val failure: ExtensionFailure) : ApiResult<Nothing>
}

fun <T> AgentResult<T>.toApi(): ApiResult<T> = when (this) {
    is AgentResult.Ok -> ApiResult.Ok(value)
    is AgentResult.Err -> ApiResult.Err(ExtensionFailure.from(error))
}

data class PerceptionInfo(val tier: String?, val npuTops: Double?)

/**
 * One camera of the node's video roster, as a camera parameter offers it. [fovDeg] is the
 * leg's horizontal field of view and [mountPitchDeg] its mount pitch, when reported.
 */
data class RosterCamera(
    val id: String,
    val name: String?,
    val purposes: List<String>,
    val enabled: Boolean,
    val fovDeg: Float? = null,
    val mountPitchDeg: Float? = null,
)

/**
 * The extension routes of one node's agent (direct or through a ground-station relay),
 * plus the autonomy feeds (detections, navigation stream, live map) extensions and the
 * cockpit read.
 */
interface ExtensionApi : AutonomyFeedApi {
    suspend fun list(): ApiResult<JsonElement>
    suspend fun detail(pluginId: String): ApiResult<JsonObject>
    suspend fun gcsAsset(pluginId: String, path: String): ApiResult<ByteArray>
    suspend fun config(pluginId: String): ApiResult<JsonObject>
    suspend fun putConfig(pluginId: String, key: String, value: JsonElement): ApiResult<JsonElement>
    suspend fun state(pluginId: String): ApiResult<JsonObject>
    suspend fun setEnabled(pluginId: String, enabled: Boolean): ApiResult<JsonElement>
    suspend fun grant(pluginId: String, permissionId: String): ApiResult<JsonElement>
    suspend fun revoke(pluginId: String, permissionId: String): ApiResult<JsonElement>
    suspend fun uninstall(pluginId: String): ApiResult<JsonElement>
    suspend fun catalog(): ApiResult<JsonElement>
    suspend fun installFromCatalog(url: String, sha256: String?, jobId: String): ApiResult<JsonElement>
    suspend fun designate(body: JsonObject): ApiResult<JsonElement>
    suspend fun startRecording(): ApiResult<JsonElement>
    suspend fun stopRecording(): ApiResult<JsonElement>

    /** Perception tier and NPU throughput from `/api/status/full`; null fields when unreported. */
    suspend fun perceptionInfo(): ApiResult<PerceptionInfo>

    /** Stage records of an install job until a terminal stage. */
    fun installJob(jobId: String): Flow<String>

    /** `GET /api/video/roster`. */
    suspend fun cameras(): ApiResult<List<RosterCamera>>

    /** The node's gimbal rate control, when it is reached over the agent's REST API. */
    val gimbal: com.altnautica.gcs.core.agent.gimbal.GimbalApi? get() = null
}

/** The ground station that carries [drone]; [station] is its own agent. */
class CarriedBy(val station: AgentClient, val drone: DeviceId)

/**
 * [ExtensionApi] over the agent REST client. A drone [carriedBy] a ground station is reached
 * through the station's relay, but its detections come from the station's own stream, which
 * serves it on every link the station has to it.
 */
class AgentExtensionApi(
    private val client: AgentClient,
    private val sockets: AgentSockets,
    private val carriedBy: CarriedBy? = null,
) : ExtensionApi {
    private val p get() = client.plugins

    override val gimbal: com.altnautica.gcs.core.agent.gimbal.GimbalApi get() = client.gimbal

    override suspend fun list() = p.list().toApi()
    override suspend fun detail(pluginId: String) = p.detail(pluginId).toApi()
    override suspend fun gcsAsset(pluginId: String, path: String): ApiResult<ByteArray> =
        when (val r = p.gcsAsset(pluginId, path)) {
            is AgentResult.Ok -> if (r.value.isSuccessful) {
                ApiResult.Ok(r.value.bytes)
            } else {
                ApiResult.Err(ExtensionFailure.Refused("HTTP ${r.value.code}"))
            }
            is AgentResult.Err -> ApiResult.Err(ExtensionFailure.from(r.error))
        }

    override suspend fun config(pluginId: String) = p.config(pluginId).toApi()
    override suspend fun putConfig(pluginId: String, key: String, value: JsonElement) =
        p.putConfig(pluginId, key, value).toApi()

    override suspend fun state(pluginId: String) = p.state(pluginId).toApi()
    override suspend fun setEnabled(pluginId: String, enabled: Boolean) =
        (if (enabled) p.enable(pluginId) else p.disable(pluginId)).toApi()

    override suspend fun grant(pluginId: String, permissionId: String) = p.grant(pluginId, permissionId).toApi()
    override suspend fun revoke(pluginId: String, permissionId: String) = p.revoke(pluginId, permissionId).toApi()
    override suspend fun uninstall(pluginId: String) = p.uninstall(pluginId).toApi()
    override suspend fun catalog() = p.catalog().toApi()

    override suspend fun installFromCatalog(url: String, sha256: String?, jobId: String) =
        p.installFromCatalog(url, sha256, jobId).toApi()

    override suspend fun designate(body: JsonObject) =
        client.requestJson("POST", "api/vision/designate", body).toApi()

    override suspend fun startRecording(): ApiResult<JsonElement> = client.startVideoRecording().toApi().map()
    override suspend fun stopRecording(): ApiResult<JsonElement> = client.stopVideoRecording().toApi().map()

    override suspend fun perceptionInfo(): ApiResult<PerceptionInfo> = when (val r = client.statusFull()) {
        is AgentResult.Ok -> ApiResult.Ok(PerceptionInfo(r.value.perceptionTier, r.value.npuTops))
        is AgentResult.Err -> ApiResult.Err(ExtensionFailure.from(r.error))
    }

    override fun detections(): Flow<String> {
        val by = carriedBy ?: return sockets.open(client, PluginApi.DETECTIONS_WS_PATH, PluginApi.DETECTIONS_TICKET_SCOPE).textFrames()
        return sockets.open(by.station, FleetApi.DETECTIONS_WS_PATH, PluginApi.DETECTIONS_TICKET_SCOPE).textFrames()
            .mapNotNull { FleetApi.batchOf(it, by.drone) }
    }

    override val detectionHeldByStream: Boolean get() = carriedBy != null

    override fun navStream(outbound: Flow<String>): Flow<String> =
        sockets.open(client, NavApi.STREAM_WS_PATH, NavApi.STREAM_TICKET_SCOPE, outbound).textFrames()

    override fun pilotStream(outgoing: Flow<String>): Flow<String> =
        sockets.open(client, PilotWire.STREAM_WS_PATH, PilotWire.TICKET_SCOPE, outgoing).textFrames()

    override suspend fun visionDemand(body: JsonObject): AgentResult<JsonElement> =
        client.requestJson("POST", "api/vision/demand", body)

    override suspend fun visionStatus(): AgentResult<JsonObject> = client.nav.visionStatus()

    override suspend fun setDetector(modelId: String): AgentResult<JsonElement> =
        client.requestJson("PUT", "api/vision/detector", kotlinx.serialization.json.buildJsonObject { put("model_id", kotlinx.serialization.json.JsonPrimitive(modelId)) })

    override suspend fun mapLive(since: Long): AgentResult<JsonObject> = client.nav.mapLive(since)

    override suspend fun navStatus(view: String?): AgentResult<JsonObject> = client.nav.status(view)

    override suspend fun battery(): AgentResult<com.altnautica.gcs.core.agent.model.api.BatteryHealth> = client.battery()

    override suspend fun visionEnabled(): AgentResult<Boolean> = when (val r = client.config()) {
        is AgentResult.Ok -> AgentResult.Ok(
            ((r.value["vision"] as? JsonObject)?.get("enabled") as? kotlinx.serialization.json.JsonPrimitive)?.content == "true",
        )
        is AgentResult.Err -> r
    }

    override suspend fun setVisionEnabled(on: Boolean): AgentResult<JsonElement> =
        client.putConfig("vision.enabled", kotlinx.serialization.json.JsonPrimitive(on))

    override suspend fun restartVision(): AgentResult<JsonElement> = client.restartService("ados-vision")

    override suspend fun restartAgent(): AgentResult<JsonElement> = client.restartSupervisor()

    override suspend fun computeNodeId(): String? =
        ((client.requestJson("GET", PluginApi.CAPTURE_READINESS_PATH) as? AgentResult.Ok<*>)?.value as? JsonObject)
            ?.get("compute_node_id")
            ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
            ?.takeIf { it.isString }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    override fun worldStream(deviceId: String): Flow<ByteArray> =
        sockets.open(client, PluginApi.worldStreamPath(deviceId), PluginApi.RECONSTRUCT_TICKET_SCOPE)
            .mapNotNull { (it as? WsFrame.Binary)?.bytes }

    override suspend fun cameras(): ApiResult<List<RosterCamera>> = when (val r = client.cameraRoster()) {
        is AgentResult.Ok -> ApiResult.Ok(
            r.value.mapNotNull { c ->
                val id = (c["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                RosterCamera(
                    id = id,
                    name = (c["name"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content,
                    purposes = (c["purpose"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty(),
                    enabled = (c["enabled"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "false",
                    fovDeg = (c["fov_deg"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.content?.toFloatOrNull(),
                    mountPitchDeg = (c["mount_pitch_deg"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.content?.toFloatOrNull(),
                )
            },
        )
        is AgentResult.Err -> ApiResult.Err(ExtensionFailure.from(r.error))
    }

    override fun installJob(jobId: String): Flow<String> =
        sockets.open(client, PluginApi.installJobPath(jobId)).textFrames()

    private fun Flow<WsFrame>.textFrames(): Flow<String> = mapNotNull { (it as? WsFrame.Text)?.text }

    private fun <T> ApiResult<T>.map(): ApiResult<JsonElement> = when (this) {
        is ApiResult.Ok -> ApiResult.Ok(JsonObject(emptyMap()))
        is ApiResult.Err -> this
    }
}

/** Resolves the [ExtensionApi] for a node over its best agent path. */
fun interface ExtensionApiProvider {
    suspend fun forNode(node: DeviceId, reach: ExtensionReach): ExtensionApi?
}

@Singleton
class AgentExtensionApiProvider @Inject constructor(
    private val clients: AgentClientFactory,
    private val sockets: AgentSockets,
) : ExtensionApiProvider {
    override suspend fun forNode(node: DeviceId, reach: ExtensionReach): ExtensionApi? = when (reach) {
        ExtensionReach.Lan -> clients.forNode(node)?.let { AgentExtensionApi(it, sockets) }
        is ExtensionReach.ViaGround -> clients.forNode(reach.groundId)?.let { station ->
            AgentExtensionApi(clients.forCarried(station, node), sockets, CarriedBy(station, node))
        }
        ExtensionReach.Unreachable -> null
    }
}
