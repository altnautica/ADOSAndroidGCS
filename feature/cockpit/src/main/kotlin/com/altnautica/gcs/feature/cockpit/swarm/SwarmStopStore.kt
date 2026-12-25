package com.altnautica.gcs.feature.cockpit.swarm

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.model.CommandResult
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.skills.MonotonicClock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The last stop sent from this app and what became of it on every slot. */
data class SwarmStopRun(
    val id: Long,
    val sentAtMs: Long,
    val fleetId: Int,
    val slots: List<SwarmSlot>,
    val latch: Map<Int, StopSend>,
    val pause: Map<Int, StopSend>,
    /** The lowest epoch a transmitting node answered with: what a drone that heard it over the radio holds at least. */
    val airEpoch: Long? = null,
    /** The lowest epoch any other node answered with. */
    val localEpoch: Long? = null,
    /** Requests still out. */
    val open: Int = 0,
) {
    val epoch: Long? get() = airEpoch ?: localEpoch

    /** Every node answered and none put the stop on the swarm radio. */
    val notOnAir: Boolean get() = open == 0 && airEpoch == null
}

data class SlotVerdict(val slot: SwarmSlot, val verdict: SlotStopVerdict)

/** What handing the swarm back came to. */
data class SwarmResumeResult(
    /** Why the stop is still in force, or null once it is cleared. */
    val failure: String?,
    val handedBack: Int = 0,
    /** Per slot, why it was not handed back; null when no path leads to it. */
    val refused: List<Pair<Int, String?>> = emptyList(),
)

/** The swarm as every reachable node reports it, and the last stop sent. */
data class SwarmStopState(
    val flown: DeviceId? = null,
    val stations: SwarmStations = SwarmStations(),
    /** Per node, its newest view and when it was read. */
    val views: Map<DeviceId, Pair<SwarmView, Long>> = emptyMap(),
    val lastRun: SwarmStopRun? = null,
) {
    /** The flown drone's fleet: by its own word, else by the ground station that lists it, else by the one that carries it. */
    private val fleetId: Int? = views[flown]?.first?.fleetId
        ?: stations.all.firstNotNullOfOrNull { s -> views[s]?.first?.takeIf { v -> v.slots.any { it.deviceId == flown?.value } }?.fleetId }
        ?: stations.carriers.firstNotNullOfOrNull { views[it]?.first?.fleetId }

    /** The last stop, while it is about the flown drone's swarm. */
    val run: SwarmStopRun? = lastRun?.takeIf { r -> r.fleetId == fleetId || r.slots.any { it.deviceId == flown?.value } }

    /** The ground stations of the flown drone's fleet. One that carries it and has not said otherwise counts. */
    val fleetStations: List<DeviceId> = stations.all.filter { s ->
        views[s]?.let { (v, _) -> v.fleetId == fleetId } ?: (s in stations.carriers)
    }

    /** The fleet at [nowMs], every node's view folded together; the newest reading of a slot wins. */
    fun view(nowMs: Long): SwarmView? {
        val fleet = fleetId ?: return null
        val slots = sortedMapOf<Int, SwarmSlot>()
        var held: HeldStop? = null
        for ((view, readAtMs) in views.values) {
            if (view.fleetId != fleet) continue
            view.held?.let { h -> if (held == null || h.epoch > held!!.epoch) held = h }
            for (s in view.slots) {
                val aged = s.copy(reading = s.reading?.let { it.copy(ageMs = it.ageMs + (nowMs - readAtMs).coerceAtLeast(0)) })
                val known = slots[s.slot]
                slots[s.slot] = SwarmSlot(s.slot, known?.deviceId ?: s.deviceId, listOfNotNull(known?.reading, aged.reading).minByOrNull { it.ageMs })
            }
        }
        return SwarmView(fleet, slots.values.toList(), held)
    }

    /** One verdict per slot at [nowMs]: of the stop sent from here, else of the one the swarm holds. */
    fun verdicts(nowMs: Long): List<SlotVerdict> {
        val view = view(nowMs)
        val heard = view?.slots.orEmpty().associate { it.slot to it.reading }
        val r = run
        return (r?.slots ?: view?.slots.orEmpty()).map { s ->
            val reading = heard[s.slot]
            val verdict = if (r != null) {
                SwarmStop.verdict(r.epoch, r.latch.getValue(s.slot), r.pause.getValue(s.slot), reading, nowMs - r.sentAtMs)
            } else {
                SwarmStop.verdict(view?.held?.takeIf { it.latched }?.epoch, StopSend.None, StopSend.None, reading, Long.MAX_VALUE)
            }
            SlotVerdict(s, verdict)
        }
    }
}

/**
 * Sends the swarm stop and keeps every result with its slot. One press sends the latched stop to
 * every ground station of the fleet, which spread it over the swarm radio, and to every drone's
 * own agent, plus a Pause to every drone. All of it goes out at once and nothing waits for a node
 * that does not answer. App-wide, so a stop is not cut short by leaving the cockpit and is still
 * being checked on return.
 */
@Singleton
class SwarmStopStore internal constructor(
    private val reach: SwarmReach,
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(reach: SwarmReach, clock: MonotonicClock) : this(reach, clock, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private val runs = AtomicLong()
    private val _state = MutableStateFlow(SwarmStopState())
    val state: StateFlow<SwarmStopState> = _state.asStateFlow()

    /** Reads the swarm around [flown] from every node that hears it, until cancelled. */
    suspend fun watch(flown: DeviceId) {
        _state.update { if (it.flown == flown) it else SwarmStopState(flown = flown, lastRun = it.lastRun) }
        reach.stations(flown).collectLatest { stations ->
            _state.update { s -> s.copy(stations = stations, views = s.views.filterKeys { it == flown || it in stations.all }) }
            coroutineScope { for (node in stations.all + flown) launch { poll(node) } }
        }
    }

    private suspend fun poll(node: DeviceId) {
        while (true) {
            // A failed read keeps the last one, whose readings age out on their own.
            when (val r = withTimeoutOrNull(READ_TIMEOUT_MS) { reach.request(SwarmLane(node), "GET", NEIGHBORS_PATH) }) {
                is AgentResult.Ok -> {
                    val view = SwarmWire.view(r.value, node.value)
                    val now = clock.nowMs()
                    _state.update { it.copy(views = if (view == null) it.views - node else it.views + (node to (view to now))) }
                }
                is AgentResult.Err -> if (r.error == AgentError.FeatureAbsent) _state.update { it.copy(views = it.views - node) }
                null -> Unit
            }
            if (checking(_state.value)) delay(POLL_STOPPED_MS) else withTimeoutOrNull(POLL_MS) { _state.first(::checking) }
        }
    }

    private fun checking(s: SwarmStopState): Boolean = s.run != null || s.views.values.any { (v, _) -> v.held?.latched == true }

    /**
     * Sends the stop. A second press starts over with fresh requests. [flightControllerPause]
     * pauses the flown drone on its own MAVLink link when none of its agents answers.
     */
    fun stop(flightControllerPause: (suspend () -> CommandResult)?): Job {
        val now = clock.nowMs()
        val s = _state.value
        val view = s.view(now)
        val slots = view?.slots.orEmpty()
        val sends = slots.associate { it.slot to if (it.deviceId == null) StopSend.None else StopSend.Sending }
        val reachable = slots.filter { it.deviceId != null }
        val run = SwarmStopRun(
            id = runs.incrementAndGet(),
            sentAtMs = now,
            fleetId = view?.fleetId ?: return scope.launch {},
            slots = slots,
            latch = sends,
            pause = sends,
            open = s.fleetStations.size + 2 * reachable.size,
        )
        _state.update { it.copy(lastRun = run) }
        // Answers to a stop that a newer press replaced are dropped.
        fun update(change: (SwarmStopRun) -> SwarmStopRun) =
            _state.update { st -> st.lastRun?.takeIf { it.id == run.id }?.let { st.copy(lastRun = change(it)) } ?: st }
        fun heard(a: SwarmStopAnswer) = update {
            if (a.onAir) it.copy(airEpoch = minOf(it.airEpoch ?: a.epoch, a.epoch)) else it.copy(localEpoch = minOf(it.localEpoch ?: a.epoch, a.epoch))
        }
        return scope.launch {
            for (station in s.fleetStations) launch {
                (post(listOf(SwarmLane(station)), STOP_PATH) as? Sent.Ok)?.let { heard(it.value) }
                update { it.copy(open = it.open - 1) }
            }
            for (slot in reachable) {
                val lanes = lanes(slot, s.fleetStations)
                launch {
                    val sent = post(lanes, STOP_PATH)
                    if (sent is Sent.Ok) heard(sent.value)
                    update { it.copy(latch = it.latch + (slot.slot to sent.asStopSend()), open = it.open - 1) }
                }
                launch {
                    var sent = command(lanes, PAUSE)
                    if (flightControllerPause != null && slot.deviceId == s.flown?.value && (sent is Sent.NoPath || sent is Sent.Failed && !sent.answered)) {
                        sent = flightController(flightControllerPause)
                    }
                    update { it.copy(pause = it.pause + (slot.slot to sent.asStopSend()), open = it.open - 1) }
                }
            }
        }
    }

    /**
     * Clears the latch on every node, then hands every drone back to the swarm. The first node
     * that takes it clears the latch for the fleet; one that never answers holds nothing up.
     */
    suspend fun resume(): SwarmResumeResult = scope.async {
        val s = _state.value
        val slots = s.view(clock.nowMs())?.slots.orEmpty()
        val members = slots.filter { it.deviceId != null }.map { it to lanes(it, s.fleetStations) }
        val told = members.map { it.second } + s.fleetStations.map { listOf(SwarmLane(it)) }
        val answers = Channel<Sent<SwarmStopAnswer>>(Channel.UNLIMITED)
        for (lanes in told) scope.launch { answers.send(post(lanes, RESUME_PATH)) }
        var failure: String? = null
        var cleared = false
        for (i in told.indices) {
            val a = answers.receive()
            if (a is Sent.Ok) { cleared = true; break }
            if (a is Sent.Failed && (failure == null || a.answered)) failure = a.reason
        }
        if (!cleared) return@async SwarmResumeResult(failure = failure ?: SwarmWire.NO_RESPONSE)
        _state.update { it.copy(lastRun = null) }

        // The latch is off; each pilot still holds until it is handed back.
        val back = members.map { (slot, lanes) -> async { slot.slot to command(lanes, HAND_BACK) } }.awaitAll()
        val refused = back.mapNotNull { (slot, sent) ->
            when (sent) {
                is Sent.Ok -> null
                is Sent.Failed -> slot to sent.reason
                Sent.NoPath -> slot to null
            }
        } + slots.filter { it.deviceId == null }.map { it.slot to null }
        SwarmResumeResult(failure = null, handedBack = back.count { it.second is Sent.Ok }, refused = refused.sortedBy { it.first })
    }.await()

    /** Every way to [slot]'s agent: its own address, then the relay of each ground station of the fleet. */
    private fun lanes(slot: SwarmSlot, stations: List<DeviceId>): List<SwarmLane> {
        val id = DeviceId(slot.deviceId!!)
        return listOf(SwarmLane(id)) + stations.map { SwarmLane(id, via = it) }
    }

    private sealed interface Sent<out T> {
        data class Ok<T>(val value: T) : Sent<T>

        /** [answered]: the agent itself refused, rather than never answering. */
        data class Failed(val reason: String, val answered: Boolean) : Sent<Nothing>
        data object NoPath : Sent<Nothing>
    }

    private fun Sent<*>.asStopSend(): StopSend = when (this) {
        is Sent.Ok -> StopSend.Ok
        is Sent.Failed -> StopSend.Failed(reason)
        Sent.NoPath -> StopSend.None
    }

    private suspend fun post(lanes: List<SwarmLane>, path: String): Sent<SwarmStopAnswer> = race(lanes, path, JsonObject(emptyMap())) { raw ->
        SwarmWire.answer(raw)?.let { Sent.Ok(it) } ?: Sent.Failed(SwarmWire.NO_RESPONSE, answered = true)
    }

    private suspend fun command(lanes: List<SwarmLane>, verb: String): Sent<Unit> =
        race(lanes, COMMAND_PATH, JsonObject(mapOf("cmd" to JsonPrimitive(verb), "args" to JsonArray(emptyList())))) { raw ->
            SwarmWire.commandRefusal(raw)?.let { Sent.Failed(it, answered = true) } ?: Sent.Ok(Unit)
        }

    /** Sends over every lane at once: the first that takes it wins, else a refusal outranks silence. Each request may be repeated safely. */
    private suspend fun <T> race(lanes: List<SwarmLane>, path: String, body: JsonObject, read: (JsonElement) -> Sent<T>): Sent<T> = coroutineScope {
        val answers = Channel<Sent<T>>(Channel.UNLIMITED)
        val requests = launch {
            for (lane in lanes) launch {
                val r = withTimeoutOrNull(SEND_TIMEOUT_MS) { Reply(reach.request(lane, "POST", path, body)) }
                answers.send(
                    when (val result = r?.result) {
                        is AgentResult.Ok -> read(result.value)
                        is AgentResult.Err -> failure(result.error)
                        null -> if (r == null) Sent.Failed(SwarmWire.NO_RESPONSE, answered = false) else Sent.NoPath
                    },
                )
            }
        }
        var worst: Sent<T> = Sent.NoPath
        for (i in lanes.indices) {
            val a = answers.receive()
            if (a is Sent.Ok) {
                requests.cancelChildren()
                requests.cancel()
                return@coroutineScope a
            }
            if (a is Sent.Failed && (worst !is Sent.Failed || a.answered && !worst.answered)) worst = a
        }
        worst
    }

    private class Reply(val result: AgentResult<JsonElement>?)

    private fun failure(e: AgentError): Sent.Failed = when (e) {
        is AgentError.Network, is AgentError.PeerApi, is AgentError.RelayTicket -> Sent.Failed(SwarmWire.NO_RESPONSE, answered = false)
        AgentError.Unauthorized, is AgentError.PinRequired -> Sent.Failed("not_authorized", answered = true)
        is AgentError.Armed -> Sent.Failed("armed", answered = true)
        AgentError.FeatureAbsent, AgentError.ProfileMismatch -> Sent.Failed("unknown_action", answered = true)
        is AgentError.Server -> Sent.Failed(e.message ?: SwarmWire.NO_RESPONSE, answered = e.code != UNAVAILABLE)
    }

    private suspend fun flightController(pause: suspend () -> CommandResult): Sent<Unit> = when (val r = pause()) {
        CommandResult.Accepted -> Sent.Ok(Unit)
        is CommandResult.Rejected -> Sent.Failed(r.reason, answered = true)
        is CommandResult.Denied -> Sent.Failed(r.reason, answered = true)
        CommandResult.Unsupported -> Sent.Failed("unsupported", answered = true)
        CommandResult.Timeout -> Sent.Failed(SwarmWire.NO_RESPONSE, answered = false)
    }

    companion object {
        const val POLL_MS = 2_000L

        /** The bus beacons twice a second; that rate is needed only while a stop is being checked. */
        const val POLL_STOPPED_MS = 500L

        /** How long a node has to answer. Past it the slot is not confirmed anyway. */
        const val SEND_TIMEOUT_MS = 8_000L
        private const val READ_TIMEOUT_MS = 3_000L
        private const val UNAVAILABLE = 503
        const val NEIGHBORS_PATH = "api/swarm/neighbors"
        const val STOP_PATH = "api/swarm/stop"
        const val RESUME_PATH = "api/swarm/resume"
        const val COMMAND_PATH = "api/command"
        const val PAUSE = "pausemission"
        const val HAND_BACK = "swarmresume"
    }
}
