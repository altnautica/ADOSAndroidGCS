package com.altnautica.gcs.core.video

import android.os.SystemClock
import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.AgentClientFactory
import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.VideoTierState
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.VideoTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** The agent calls a [VideoTierHold] makes; an [AgentClient] in the app. */
interface VideoTierAgent {
    suspend fun videoTier(): AgentResult<VideoTierState>
    suspend fun holdVideoTier(tier: VideoTier, holder: String, ttlS: Int): AgentResult<VideoTierState>
    suspend fun releaseVideoTier(holder: String): AgentResult<VideoTierState>
}

/**
 * Holds a LAN-direct drone on the `main` video tier while the flight view plays it, and
 * lets go when the last viewer closes. A drone of a ground station's fleet is raised through
 * its station instead ([FleetFocusHold]).
 *
 * A drone streams a lower tier until somebody watches, so a fleet powering up together does
 * not flood the shared channel. The hold is a lease on the agent's `POST /api/video/tier`:
 * - this app takes the lease under one holder id ([holderId]), renews it every
 *   [RENEW_MS] (a third of the lease) on a fixed cadence, and releases it with `DELETE`
 *   when the last viewer goes, so a closed or crashed app expires on its own and never
 *   strands the drone on full quality;
 * - a failed renewal is retried after each of [RENEW_RETRY_MS] (then every last step)
 *   until the next scheduled renewal replaces it, so one lost or timed-out request never
 *   lets the lease lapse;
 * - viewers of the same drone share one lease, counted per [DeviceId]; a drone whose agent
 *   moves to another base URL keeps that one hold, which follows it there (renewals and the
 *   release go to the new address), so the old address never releases it;
 * - the release waits [RELEASE_GRACE_MS], so leaving and re-entering the flight view does
 *   not respawn the encoder twice;
 * - a drone that always runs its full-quality stream (`dual`) needs no lease, and a node
 *   without the route (a ground station) gets none;
 * - any other failed promotion (the request budget, a 503 while the video service
 *   starts, a timeout) is retried after each of [PROMOTE_BACKOFF_MS], then every last
 *   step, until the hold is dropped: a view that leaves and returns within the release
 *   grace finds its promotion still retrying;
 * - [awaitReady] lets a viewer wait for the promotion, and for the encoder to settle after
 *   a promotion that respawned it, so the first dial is not dropped by the respawn.
 */
@Singleton
class VideoTierHold(
    private val scope: CoroutineScope,
    val holderId: String,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val agentFor: suspend (DeviceId) -> VideoTierAgent?,
) {

    @Inject
    constructor(clients: AgentClientFactory, @VideoScope scope: CoroutineScope) :
        this(scope, newHolderId(), agentFor = { node -> clients.forNode(node)?.let(::ClientTierAgent) })

    /** Whether a settled promotion holds a lease. */
    private enum class Outcome { Lease, None }

    /** One drone's hold; its fields change under the [holds] lock. */
    private class Hold(var agentUrl: String) {
        var count = 1
        var releaseJob: Job? = null
        var renewJob: Job? = null
        var moveJob: Job? = null

        /** The agent the promotion or the latest move reached; renewals and the release use it. */
        var agent: VideoTierAgent? = null
        lateinit var promoted: Deferred<Outcome>

        /** When this hold's promotion moved the drone off a lower tier, respawning its encoder. */
        @Volatile var respawnedAtMs: Long? = null
    }

    private val holds = HashMap<DeviceId, Hold>()

    /**
     * Holds the agent [node] serving at [agentUrl] on `main`. A node already held at another
     * URL keeps its hold, which moves to [agentUrl]. Returns the release; calling it more than
     * once releases once.
     */
    fun acquire(node: DeviceId, agentUrl: String): () -> Unit {
        val hold = synchronized(holds) {
            holds[node]?.apply {
                releaseJob?.cancel()
                releaseJob = null
                count++
                if (this.agentUrl != agentUrl) {
                    this.agentUrl = agentUrl
                    moveJob?.cancel()
                    moveJob = scope.launch { move(node, this@apply) }
                }
            } ?: Hold(agentUrl).also { created ->
                holds[node] = created
                created.promoted = scope.async { promote(node, created) }
            }
        }
        val released = AtomicBoolean(false)
        return {
            if (released.compareAndSet(false, true)) release(node, hold)
        }
    }

    /**
     * Returns once [node] is ready to dial: no hold appears within [HOLD_LOOKUP_MS] (the
     * viewer may acquire just after asking), or its promotion settled and, when that promotion
     * respawned the encoder, [ENCODER_SETTLE_MS] have passed since. Never waits past [maxWaitMs].
     */
    suspend fun awaitReady(node: DeviceId, maxWaitMs: Long = READY_MAX_WAIT_MS) {
        withTimeoutOrNull(maxWaitMs) {
            var waited = 0L
            var hold = synchronized(holds) { holds[node] }
            while (hold == null && waited < HOLD_LOOKUP_MS) {
                delay(HOLD_POLL_MS)
                waited += HOLD_POLL_MS
                hold = synchronized(holds) { holds[node] }
            }
            if (hold == null) return@withTimeoutOrNull
            hold.promoted.await()
            val respawnedAt = hold.respawnedAtMs ?: return@withTimeoutOrNull
            delay(respawnedAt + ENCODER_SETTLE_MS - now())
        }
    }

    /** The hold is still the node's; a release in its grace leaves it so until the grace ends. */
    private fun current(node: DeviceId, hold: Hold): Boolean = holds[node] === hold

    /** Each attempt resolves the node's agent again, so a retry follows a node that moved. */
    private suspend fun promote(node: DeviceId, hold: Hold): Outcome {
        var attempt = 0
        while (true) {
            val agent = agentFor(node) ?: return Outcome.None
            attemptPromote(agent)?.let { (outcome, respawned) ->
                if (respawned) hold.respawnedAtMs = now()
                synchronized(holds) {
                    hold.agent = agent
                    if (outcome == Outcome.Lease && current(node, hold)) hold.renewJob = scope.launch { renew(agent, immediately = false) }
                }
                return outcome
            }
            delay(PROMOTE_BACKOFF_MS[attempt.coerceAtMost(PROMOTE_BACKOFF_MS.lastIndex)])
            attempt++
            if (!synchronized(holds) { current(node, hold) }) return Outcome.None
        }
    }

    /**
     * Points a hold at the node's new address once its promotion has settled: a held lease is
     * renewed there at once and then on the usual cadence. Nothing is sent to the old address.
     */
    private suspend fun move(node: DeviceId, hold: Hold) {
        if (hold.promoted.await() == Outcome.None) return
        val agent = agentFor(node) ?: return
        synchronized(holds) {
            if (!current(node, hold)) return
            hold.agent = agent
            hold.renewJob?.cancel()
            hold.renewJob = scope.launch { renew(agent, immediately = true) }
        }
    }

    /**
     * One promotion and whether it moved the drone off a lower tier (respawning its encoder);
     * null when it failed in a way worth retrying.
     */
    private suspend fun attemptPromote(agent: VideoTierAgent): Pair<Outcome, Boolean>? {
        val before = when (val r = agent.videoTier()) {
            is AgentResult.Ok -> r.value
            is AgentResult.Err -> return if (r.error.isTransient()) null else Outcome.None to false
        }
        if (before.dual) return Outcome.None to false
        return when (val r = agent.holdVideoTier(VideoTier.Main, holderId, LEASE_S)) {
            is AgentResult.Ok -> Outcome.Lease to (before.tier != VideoTier.Main.wire)
            is AgentResult.Err -> if (r.error.isTransient()) null else Outcome.None to false
        }
    }

    /**
     * Renews every [RENEW_MS] counted from the previous renewal's start, not its answer, so a
     * slow or timed-out request does not push the schedule back. Each scheduled renewal
     * retries its failures until it succeeds or the next one replaces it. [immediately] adds a
     * renewal now, before the first scheduled one.
     */
    private suspend fun renew(agent: VideoTierAgent, immediately: Boolean) = coroutineScope {
        var attempt: Job? = if (immediately) launch { renewUntilAccepted(agent) } else null
        while (true) {
            delay(RENEW_MS)
            attempt?.cancel()
            attempt = launch { renewUntilAccepted(agent) }
        }
    }

    private suspend fun renewUntilAccepted(agent: VideoTierAgent) {
        var retry = 0
        while (agent.holdVideoTier(VideoTier.Main, holderId, LEASE_S) is AgentResult.Err) {
            delay(RENEW_RETRY_MS[retry.coerceAtMost(RENEW_RETRY_MS.lastIndex)])
            retry++
        }
    }

    private fun release(node: DeviceId, hold: Hold) = synchronized(holds) {
        hold.count--
        if (hold.count > 0) return@synchronized
        hold.releaseJob = scope.launch {
            delay(RELEASE_GRACE_MS)
            val drop = synchronized(holds) {
                if (hold.count > 0 || !current(node, hold)) return@synchronized false
                holds.remove(node)
                hold.renewJob?.cancel()
                hold.moveJob?.cancel()
                true
            }
            if (!drop || hold.promoted.await() == Outcome.None) return@launch
            synchronized(holds) { hold.agent }?.releaseVideoTier(holderId)
        }
    }

    private class ClientTierAgent(private val client: AgentClient) : VideoTierAgent {
        override suspend fun videoTier() = client.videoTier()
        override suspend fun holdVideoTier(tier: VideoTier, holder: String, ttlS: Int) = client.holdVideoTier(tier, holder, ttlS)
        override suspend fun releaseVideoTier(holder: String) = client.releaseVideoTier(holder)
    }

    companion object {
        /** The lease this app asks for, in seconds; renewed every third of it. */
        const val LEASE_S = 30
        const val RENEW_MS = LEASE_S * 1_000L / 3

        /** The waits before each retry of a failed renewal; the last repeats. */
        val RENEW_RETRY_MS: List<Long> = listOf(2_000L, 4_000L)

        /**
         * How long the last released hold waits before releasing the lease: long enough that
         * a hop to another screen and back does not respawn the encoder twice.
         */
        const val RELEASE_GRACE_MS = 30_000L

        /** How long [awaitReady] looks for a hold the viewer has not taken yet. */
        const val HOLD_LOOKUP_MS = 300L
        private const val HOLD_POLL_MS = 50L

        /** The default ceiling on [awaitReady]. */
        const val READY_MAX_WAIT_MS = 3_000L

        /** How long after a respawning promotion the encoder is given before a dial. */
        const val ENCODER_SETTLE_MS = 1_500L

        /** The waits before each retry of a failed promotion; the last repeats while held. */
        val PROMOTE_BACKOFF_MS: List<Long> = listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)

        /**
         * A failure that may pass: the request budget, a server error (the video service still
         * starting), or an unreachable agent. Refusals of the caller or the route are final.
         */
        private fun AgentError.isTransient() = this is AgentError.Server || this is AgentError.Network

        /** One random holder id for this app process, for the leases it takes. */
        internal fun newHolderId(): String = "android:" + UUID.randomUUID().toString().replace("-", "").take(16)
    }
}
