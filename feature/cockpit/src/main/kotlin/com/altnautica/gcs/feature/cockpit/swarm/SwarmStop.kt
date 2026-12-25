package com.altnautica.gcs.feature.cockpit.swarm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** What one slot's newest beacon, or the node's own answer, says. */
data class SlotStopReading(
    val latched: Boolean,
    val epoch: Long,
    val airborne: Boolean,
    /** Airborne when last heard and silent since. */
    val ghost: Boolean,
    val ageMs: Long,
)

/** What became of one request to one drone. */
sealed interface StopSend {
    /** Nothing was sent: no path to the drone is known here. */
    data object None : StopSend
    data object Sending : StopSend
    data object Ok : StopSend

    /** [reason] is a refusal code or the drone's own words. */
    data class Failed(val reason: String) : StopSend
}

enum class SlotStopReason { Silent, NotLatched, Resumed, PauseFailed, PauseNoAnswer, PauseNotSent }

sealed interface SlotStopVerdict {
    data object Confirmed : SlotStopVerdict
    data object Waiting : SlotStopVerdict

    /** [detail] is why a Pause was refused. */
    data class NotConfirmed(val reason: SlotStopReason, val detail: String? = null) : SlotStopVerdict
}

/**
 * Whether a swarm stop reached one drone, the rule every surface shares. A stop is two things
 * per drone: the latch keeps the swarm layer from moving it, and Pause ends whatever else is
 * flying it. A slot counts as stopped only when both are shown to have landed, or when it is
 * latched and on the ground. Everything else is not confirmed, with the reason.
 */
object SwarmStop {
    /** After this long without proof a slot reads not confirmed; a late proof still confirms it. */
    const val CONFIRM_MS = 5_000L

    /** A beacon this old proves nothing about the drone now. */
    const val READING_FRESH_MS = 3_000L

    /**
     * [epoch] is the one this stop got on the swarm radio, null while no node answered it;
     * [latch] the stop sent straight to this drone's own agent; [elapsedMs] the time since it was sent.
     */
    fun verdict(epoch: Long?, latch: StopSend, pause: StopSend, reading: SlotStopReading?, elapsedMs: Long): SlotStopVerdict {
        val heard = reading?.takeIf { !it.ghost && it.ageMs < READING_FRESH_MS }
        val current = heard != null && epoch != null && heard.epoch >= epoch
        // A newer, unlatched epoch: someone resumed the swarm after this stop.
        if (current && !heard!!.latched) return SlotStopVerdict.NotConfirmed(SlotStopReason.Resumed)

        val latched = latch == StopSend.Ok || current
        val landed = heard != null && !heard.airborne
        if (latched && (pause == StopSend.Ok || landed)) return SlotStopVerdict.Confirmed

        if (elapsedMs < CONFIRM_MS && (!latched || pause == StopSend.Sending)) return SlotStopVerdict.Waiting
        if (!latched) return SlotStopVerdict.NotConfirmed(if (heard == null) SlotStopReason.Silent else SlotStopReason.NotLatched)
        return when (pause) {
            is StopSend.Failed -> SlotStopVerdict.NotConfirmed(SlotStopReason.PauseFailed, pause.reason)
            StopSend.None -> SlotStopVerdict.NotConfirmed(SlotStopReason.PauseNotSent)
            else -> SlotStopVerdict.NotConfirmed(SlotStopReason.PauseNoAnswer)
        }
    }
}

/** The stop one node holds. */
data class HeldStop(val latched: Boolean, val epoch: Long)

/** One slot of the swarm, as one node or the merged view knows it. */
data class SwarmSlot(val slot: Int, val deviceId: String?, val reading: SlotStopReading?)

/** The swarm: every slot issued or heard, ascending, and the newest stop held. */
data class SwarmView(val fleetId: Int, val slots: List<SwarmSlot>, val held: HeldStop?) {
    /** Whether there is a swarm to stop beside [flown]: another drone, or a stop still held. */
    fun inSwarm(flown: String): Boolean = held?.latched == true || slots.any { it.deviceId != flown }
}

/** The node's answer to a stop or a resume: the epoch it got and whether its radio spread it. */
data class SwarmStopAnswer(val epoch: Long, val onAir: Boolean)

object SwarmWire {
    /** `GET /api/swarm/neighbors` of [node] as the stop needs it; null when it runs no swarm bus. */
    fun view(raw: JsonElement, node: String): SwarmView? {
        val doc = raw as? JsonObject ?: return null
        val fleet = doc["fleet_id"].int() ?: return null
        val held = (doc["swarm_stop"] as? JsonObject)?.let { h -> HeldStop(h["latched"].bool() ?: return@let null, h["epoch"].long() ?: return@let null) }
        val bySlot = sortedMapOf<Int, SwarmSlot>()
        for (r in doc["slots"].rows()) {
            val slot = r["slot"].int() ?: continue
            bySlot[slot] = SwarmSlot(slot, r["device_id"].str(), null)
        }
        for (r in doc["neighbors"].rows()) {
            val slot = r["slot"].int() ?: continue
            val reading = SlotStopReading(
                latched = r["stop_latched"].bool() == true,
                epoch = r["stop_epoch"].long() ?: 0L,
                // A row that does not say it is on the ground may be in the air.
                airborne = r["airborne"].bool() != false,
                ghost = r["ghost"].bool() == true,
                ageMs = r["age_ms"].long() ?: SwarmStop.READING_FRESH_MS,
            )
            bySlot[slot] = SwarmSlot(slot, r["device_id"].str() ?: bySlot[slot]?.deviceId, reading)
        }
        // A ground station is slot 0 and flies nothing.
        val own = doc["slot"].int()
        if (own != null && own > 0) {
            val airborne = (doc["own"] as? JsonObject)?.get("airborne").bool() != false
            bySlot[own] = SwarmSlot(own, node, held?.let { SlotStopReading(it.latched, it.epoch, airborne, ghost = false, ageMs = 0L) })
        }
        return SwarmView(fleet, bySlot.values.toList(), held)
    }

    /** The answer to `POST /api/swarm/stop` and `/api/swarm/resume`, or null when it is not one. */
    fun answer(raw: JsonElement): SwarmStopAnswer? {
        val o = raw as? JsonObject ?: return null
        if (o["ok"].bool() != true) return null
        return SwarmStopAnswer(o["epoch"].long() ?: return null, o["on_air"].bool() == true)
    }

    /**
     * Why the pilot, or the flight controller, refused a flight command (`POST /api/command`);
     * null when it took it.
     */
    fun commandRefusal(raw: JsonElement): String? {
        val o = raw as? JsonObject ?: return NO_RESPONSE
        if (o["via"].str() == "pilot") {
            if (o["status"].str() == "ok") return null
            return PILOT_REFUSAL.find(o["message"].str().orEmpty())?.groupValues?.get(1) ?: NO_RESPONSE
        }
        val ack = o["ack"] as? JsonObject ?: return NO_RESPONSE
        if (ack["accepted"].bool() == true) return null
        return ack["statustext"].str() ?: ack["result_name"].str() ?: NO_RESPONSE
    }

    const val NO_RESPONSE = "no response"
    private val PILOT_REFUSAL = Regex("^pilot refused \\S+: (.+)$")

    private fun JsonElement?.prim() = this as? JsonPrimitive
    private fun JsonElement?.int(): Int? = prim()?.takeIf { !it.isString }?.intOrNull
    private fun JsonElement?.long(): Long? = prim()?.takeIf { !it.isString }?.longOrNull
    private fun JsonElement?.bool(): Boolean? = prim()?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonElement?.str(): String? = prim()?.takeIf { it.isString }?.content
    private fun JsonElement?.rows(): List<JsonObject> = (this as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
