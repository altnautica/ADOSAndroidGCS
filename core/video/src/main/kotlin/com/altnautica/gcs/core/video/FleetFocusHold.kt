package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.agent.AgentClientFactory
import com.altnautica.gcs.core.agent.groundstation.FleetApi
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.FocusResultWire
import com.altnautica.gcs.core.model.DeviceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Whether a ground station raised a fleet drone to full quality for this viewer. */
sealed interface FocusState {
    /** Nobody asks, or the station has not answered yet. */
    data object Pending : FocusState
    data object Granted : FocusState

    /** The station refused; [reason] is its own sentence for the operator, when it gave one. */
    data class Refused(val reason: String?) : FocusState
}

/** The ground station calls a [FleetFocusHold] makes; a [FleetApi] in the app. */
interface FleetFocusAgent {
    suspend fun focus(drone: DeviceId, holder: String, ttlS: Int): AgentResult<FocusResultWire>
    suspend fun release(drone: DeviceId, holder: String)
}

/**
 * Raises a fleet drone to full quality for as long as somebody watches it, with a lease its
 * ground station keeps: [LEASE_S] seconds, renewed every [RENEW_MS], released the moment the
 * viewer leaves. An app that dies lets the lease run out.
 *
 * Every hold has its own holder id, so the release of one that just ended never drops the
 * lease of the next.
 */
@Singleton
class FleetFocusHold(
    /** Outlives the viewer: a release still goes out after the screen that held is gone. */
    private val scope: CoroutineScope,
    private val holderId: String,
    private val agentFor: suspend (ground: DeviceId) -> FleetFocusAgent?,
) {
    @Inject
    constructor(clients: AgentClientFactory, @VideoScope scope: CoroutineScope) :
        this(scope, VideoTierHold.newHolderId(), { ground -> clients.forNode(ground)?.let { ClientFocusAgent(it.groundStation.fleet) } })

    private val holds = AtomicInteger()

    /** Holds [drone] in focus on [ground] while collected; emits what the station answered. */
    fun hold(ground: DeviceId, drone: DeviceId): Flow<FocusState> = flow {
        val holder = "$holderId-${holds.incrementAndGet()}"
        // A request cut off by the viewer leaving may still have reached the station.
        var asked: FleetFocusAgent? = null
        emit(FocusState.Pending)
        try {
            while (true) {
                val agent = agentFor(ground)
                asked = agent ?: asked
                val answer = agent?.focus(drone, holder, LEASE_S)
                if (answer is AgentResult.Ok) {
                    emit(if (answer.value.granted) FocusState.Granted else FocusState.Refused(answer.value.reason))
                    delay(RENEW_MS)
                } else {
                    delay(RETRY_MS)
                }
            }
        } finally {
            asked?.let { agent -> scope.launch { agent.release(drone, holder) } }
        }
    }.distinctUntilChanged()

    private class ClientFocusAgent(private val fleet: FleetApi) : FleetFocusAgent {
        override suspend fun focus(drone: DeviceId, holder: String, ttlS: Int) = fleet.focus(drone, holder, ttlS)
        override suspend fun release(drone: DeviceId, holder: String) {
            fleet.releaseFocus(drone, holder)
        }
    }

    companion object {
        const val LEASE_S = 30
        const val RENEW_MS = 10_000L

        /** The wait after a request the station did not answer. */
        const val RETRY_MS = 2_000L
    }
}
