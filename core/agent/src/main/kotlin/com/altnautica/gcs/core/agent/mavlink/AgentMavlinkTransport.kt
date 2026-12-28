package com.altnautica.gcs.core.agent.mavlink

import android.util.Log
import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.AgentClientFactory
import com.altnautica.gcs.core.agent.AgentEndpoints
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.http.AgentEndpoint
import com.altnautica.gcs.core.agent.http.AgentHttp
import com.altnautica.gcs.core.agent.net.LanNetworkWatcher
import com.altnautica.gcs.core.agent.net.awaitWake
import com.altnautica.gcs.core.agent.node.LocalNodeApis
import com.altnautica.gcs.core.agent.ws.AgentSockets
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.MavlinkByteTransport
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.TransportProvider
import com.altnautica.gcs.core.model.TransportState
import com.altnautica.gcs.core.model.WriteResult
import com.altnautica.gcs.core.model.inFleetOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Raw MAVLink over the agent's WebSocket proxy (`ws://<host>:8765/`, or
 * `wss://<host>/api/mavlink/ws` on an HTTPS base with a minted ticket; binary
 * frames, `X-ADOS-Key` on the handshake). Re-dials with 1 → 3 s backoff until
 * [close]; a refused key ends in [TransportState.Failed]. A network change
 * ([kicks]) drops the current socket and ends any backoff, so a socket left on a
 * network that has gone redials at once.
 *
 * [resolve] is asked for the endpoint before every dial so an address change
 * found by discovery is picked up on reconnect.
 */
class AgentMavlinkTransport(
    private val client: OkHttpClient,
    /** The node this link reaches; for logs only. */
    private val nodeId: String,
    private val resolve: suspend () -> AgentEndpoint?,
    /** Test seam: dial this URL instead of the derived proxy URL. */
    private val wsUrlOverride: String? = null,
    dispatcherScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** One emission per phone network change. */
    private val kicks: Flow<Unit> = emptyFlow(),
    /**
     * Mints a one-shot MAVLink WebSocket ticket for an HTTPS endpoint, whose
     * `/api/mavlink/ws` route treats every caller as remote; null when none could be had.
     */
    private val ticket: suspend (AgentEndpoint) -> String? = { null },
    /** The one drone wanted from a ground station's proxy; null takes whatever the proxy sends. */
    private val drone: DeviceId? = null,
) : MavlinkByteTransport {

    private val scope = dispatcherScope
    private val _state = MutableStateFlow<TransportState>(TransportState.Idle)
    override val state: StateFlow<TransportState> = _state.asStateFlow()

    private val _incoming = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = INCOMING_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val incoming: Flow<ByteArray> = _incoming.asSharedFlow()

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var closed = false

    init {
        scope.launch { run() }
        scope.launch {
            kicks.collect {
                val ws = socket ?: return@collect
                Log.i(TAG, "ws_kick node=$nodeId")
                ws.cancel()
            }
        }
    }

    private suspend fun run() {
        var backoff = MIN_BACKOFF_MS
        while (!closed) {
            _state.value = TransportState.Connecting
            val endpoint = resolve()
            if (endpoint == null) {
                Log.w(TAG, "ws_no_endpoint node=$nodeId")
                _state.value = TransportState.Failed("node is not paired or has no known address")
                return
            }
            val needsTicket = wsUrlOverride == null && endpoint.baseUrl.isHttps
            val minted = if (needsTicket) ticket(endpoint) else null
            if (needsTicket && minted == null) {
                Log.w(TAG, "ws_no_ticket node=$nodeId in_ms=$backoff")
                val kicked = kicks.awaitWake(backoff)
                backoff = if (kicked) MIN_BACKOFF_MS else (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                continue
            }
            val ended = CompletableDeferred<DialEnd>()
            val request = Request.Builder().url(wsUrlOverride ?: wsUrl(endpoint, drone)).apply {
                endpoint.apiKey?.let { header(AgentHttp.KEY_HEADER, it) }
                minted?.let { header("Sec-WebSocket-Protocol", "${AgentSockets.TICKET_PROTOCOL}, $it") }
            }.build()
            val ws = client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        Log.i(TAG, "ws_open node=$nodeId url=${request.url}")
                        _state.value = TransportState.Open
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        _incoming.tryEmit(bytes.toByteArray())
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        Log.i(TAG, "ws_closed node=$nodeId code=$code reason=$reason")
                        webSocket.close(NORMAL_CLOSE, null)
                        ended.complete(if (code == UNAUTHORIZED_CLOSE) DialEnd.Refused else DialEnd.Dropped(reason))
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        Log.i(TAG, "ws_closed node=$nodeId code=$code reason=$reason")
                        ended.complete(if (code == UNAUTHORIZED_CLOSE) DialEnd.Refused else DialEnd.Dropped(reason))
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val code = response?.code
                        Log.w(TAG, "ws_failure node=$nodeId code=$code error=${t.message}")
                        ended.complete(if (code == 401 || code == 403) DialEnd.Refused else DialEnd.Dropped(t.message))
                    }
                },
            )
            socket = ws
            val end = ended.await()
            val wasOpen = _state.value == TransportState.Open
            socket = null
            if (closed) break
            if (end is DialEnd.Refused) {
                Log.w(TAG, "ws_refused node=$nodeId")
                _state.value = TransportState.Failed("the node refused this device's key")
                return
            }
            if (wasOpen) backoff = MIN_BACKOFF_MS
            _state.value = TransportState.Connecting
            Log.i(TAG, "ws_retry node=$nodeId in_ms=$backoff")
            val kicked = kicks.awaitWake(backoff)
            backoff = if (kicked) MIN_BACKOFF_MS else (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    override suspend fun write(bytes: ByteArray): WriteResult {
        val ws = socket
        if (ws == null || _state.value != TransportState.Open) return WriteResult.Failed("not connected")
        return if (ws.send(bytes.toByteString())) WriteResult.Sent else WriteResult.Failed("send queue full or closing")
    }

    override suspend fun close() {
        closed = true
        socket?.close(NORMAL_CLOSE, null)
        socket = null
        _state.value = TransportState.Closed("closed")
        scope.cancel()
    }

    private sealed interface DialEnd {
        data object Refused : DialEnd
        data class Dropped(val reason: String?) : DialEnd
    }

    companion object {
        const val MIN_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 3_000L
        const val NORMAL_CLOSE = 1000
        const val UNAUTHORIZED_CLOSE = 4401
        private const val INCOMING_BUFFER = 512
        private const val TAG = "AdosLink"

        /**
         * The MAVLink WebSocket for the agent behind [endpoint]: `ws://<host>:8765/` on a plain
         * base, or `wss://<host>[:port]/api/mavlink/ws` on an HTTPS base (one origin, e.g. a
         * tailnet publish). With [drone] a ground station's proxy carries that drone alone, both
         * ways, and refuses one that is not in its fleet.
         */
        fun wsUrl(endpoint: AgentEndpoint, drone: DeviceId? = null): String {
            val base = endpoint.baseUrl
            val query = drone?.let { "?device=${AgentClient.segment(it.value)}" }.orEmpty()
            val literal = if (base.host.contains(':')) "[${base.host}]" else base.host
            if (!base.isHttps) return "ws://$literal:${AgentEndpoint.MAVLINK_WS_PORT}/$query"
            val port = if (base.port == HTTPS_PORT) "" else ":${base.port}"
            return "wss://$literal$port$MAVLINK_WS_PATH$query"
        }

        private const val HTTPS_PORT = 443
        const val MAVLINK_WS_PATH = "/api/mavlink/ws"
    }
}

/**
 * Opens [AgentMavlinkTransport]s for [Reach.Lan] (the node's own proxy) and
 * [Reach.ViaGround] (the proxy of a station that lists the drone, asked for this drone only: its
 * router carries every drone it serves). A node served in-process ([locals]) has no agent to dial.
 */
@Singleton
class AgentMavlinkTransportProvider @Inject constructor(
    private val endpoints: AgentEndpoints,
    private val http: AgentHttp,
    private val watcher: LanNetworkWatcher,
    private val clients: AgentClientFactory,
    private val locals: Set<@JvmSuppressWildcards LocalNodeApis>,
) : TransportProvider {

    override fun supports(node: NodeSummary, reach: Reach): Boolean = when (reach) {
        Reach.Lan -> true
        is Reach.ViaGround -> node.inFleetOf(reach.groundId) && locals.none { it.handles(reach.groundId) }
        else -> false
    }

    override suspend fun open(node: NodeSummary, reach: Reach): MavlinkByteTransport {
        val target = when (reach) {
            is Reach.Lan -> node.id
            is Reach.ViaGround -> reach.groundId
            else -> throw IllegalArgumentException("unsupported reach $reach")
        }
        return AgentMavlinkTransport(
            http.webSocketClient,
            nodeId = target.value,
            resolve = { endpoints.endpointFor(target) },
            kicks = watcher.kicks,
            ticket = { endpoint ->
                (clients.forEndpoint(endpoint).wsTicket(MAVLINK_TICKET_SCOPE) as? AgentResult.Ok)?.value?.ticket
            },
            drone = node.id.takeIf { reach is Reach.ViaGround },
        )
    }

    private companion object {
        /** Ticket scope the agent's MAVLink router accepts on a remote WebSocket. */
        const val MAVLINK_TICKET_SCOPE = "gs.mavlink_ws"
    }
}
