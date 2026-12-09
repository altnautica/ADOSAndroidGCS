package com.altnautica.gcs.core.skills.input.rc

import com.altnautica.gcs.core.skills.spec.RcSpec
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * An EdgeTX/OpenTX radio in USB Joystick (Classic) mode as an ADOS controller: its
 * channels, stick conditioning and switch actions. The rules are those of
 * cockpit-spec/rc-transmitter.json, shared with every other port and checked against
 * cockpit-spec/rc-golden.json.
 */

/** CH1..CH32. */
const val RC_CHANNELS = 32

/** The stick functions: A roll, E pitch, T throttle, R yaw. */
private val FUNCTIONS = listOf("A", "E", "T", "R")

/**
 * The operator's radio setup. [channelOrder] names the function on CH1..CH4; [reverse]
 * lists the functions read negated; each switch channel is 5..32 or null when unassigned.
 */
@Serializable
data class RcSettings(
    @SerialName("channel_order") val channelOrder: String,
    val reverse: List<String> = emptyList(),
    @SerialName("arm_channel") val armChannel: Int? = null,
    @SerialName("kill_channel") val killChannel: Int? = null,
    @SerialName("rth_channel") val rthChannel: Int? = null,
    @SerialName("pause_channel") val pauseChannel: Int? = null,
)

@Serializable
data class RcConditioning(
    @SerialName("stick_deadband") val stickDeadband: Float,
    @SerialName("throttle_deadband") val throttleDeadband: Float,
    @SerialName("switch_on_above") val switchOnAbove: Float,
)

/** Every order of the four stick functions on CH1..CH4, the common two first. */
val RC_CHANNEL_ORDERS: List<String> = run {
    fun permutations(items: List<String>): List<String> =
        if (items.size <= 1) listOf(items.joinToString("")) else items.flatMapIndexed { i, head -> permutations(items - items[i]).map { head + it } }
    listOf("AETR", "TAER") + permutations(FUNCTIONS).filter { it != "AETR" && it != "TAER" }.sorted()
}

/** Whether the USB ids are an EdgeTX/OpenTX radio's. */
fun isRcTransmitter(vendorId: Int, productId: Int, spec: RcSpec): Boolean =
    vendorId == spec.identity.usbVendor && productId == spec.identity.usbProduct

/** The first broken rule's message, or null when [settings] is valid. */
fun validateRcSettings(settings: RcSettings, spec: RcSpec): String? {
    val order = settings.channelOrder
    if (order.length != 4 || order.toList().sorted() != FUNCTIONS.map { it[0] }.sorted()) {
        return "channel_order must be a permutation of AETR"
    }
    if (settings.reverse.any { it !in FUNCTIONS } || settings.reverse.toSet().size != settings.reverse.size) {
        return "reverse must list distinct functions from AETR"
    }
    val fields = listOf(
        "arm_channel" to settings.armChannel,
        "kill_channel" to settings.killChannel,
        "rth_channel" to settings.rthChannel,
        "pause_channel" to settings.pauseChannel,
    )
    for ((field, c) in fields) {
        if (c != null && c !in spec.switchChannelMin..spec.switchChannelMax) {
            return "$field must be null or ${spec.switchChannelMin}..${spec.switchChannelMax}"
        }
    }
    val used = fields.mapNotNull { it.second }
    if (used.toSet().size != used.size) return "switch channels must differ"
    return null
}

private fun deadband(v: Float, d: Float): Float {
    val a = abs(v)
    if (a <= d) return 0f
    return (sign(v) * (a - d) / (1f - d)).coerceIn(-1f, 1f)
}

/** `[roll, pitch, thr, yaw]` from the channels: + right, forward, climb, clockwise. */
fun rcAxes(ch: FloatArray, s: RcSettings, c: RcConditioning): FloatArray {
    fun one(f: String): Float {
        val raw = ch.getOrElse(s.channelOrder.indexOf(f[0])) { 0f }
        val v = if (f in s.reverse) -raw else raw
        return deadband(v, if (f == "T") c.throttleDeadband else c.stickDeadband)
    }
    return floatArrayOf(one("A"), one("E"), one("T"), one("R"))
}

/** A pilot action a switch fired: `arm`, `disarm`, `kill`, `rth` or `pause`. */
data class RcAction(val name: String, val heldMs: Long)

/** One tick's actions, in order, and the arm block after it. */
data class RcTick(val actions: List<RcAction>, val armBlock: String?)

/** Edge-triggered switch actions. A settings change or a pad reopen calls [reset]. */
class RcSwitches {
    private class State(val arm: Boolean, val kill: Boolean, val rth: Boolean, val pause: Boolean)

    private var prev: State? = null
    private var armBlock: String? = null
    private var killOnAt: Long? = null
    private var killFired = false

    fun reset() {
        prev = null
        armBlock = null
        killOnAt = null
        killFired = false
    }

    fun tick(ch: FloatArray, thr: Float, s: RcSettings, c: RcConditioning, killHoldMs: Long, nowMs: Long): RcTick {
        fun on(n: Int?): Boolean = n != null && ch.getOrElse(n - 1) { -1f } > c.switchOnAbove
        val cur = State(on(s.armChannel), on(s.killChannel), on(s.rthChannel), on(s.pauseChannel))
        val actions = mutableListOf<RcAction>()
        val prev = this.prev
        this.prev = cur
        if (prev == null) {
            if (cur.arm) armBlock = ARM_SWITCH_ON_AT_CONNECT
            return RcTick(actions, armBlock)
        }

        if (cur.kill) {
            if (!prev.kill) {
                killOnAt = nowMs
                killFired = false
            }
            val since = killOnAt
            if (since != null && !killFired && nowMs - since >= killHoldMs) {
                actions += RcAction("kill", nowMs - since)
                killFired = true
            }
        } else {
            killOnAt = null
            killFired = false
        }

        if (prev.arm && !cur.arm) {
            actions += RcAction("disarm", 0)
            armBlock = null
        }
        if (!prev.arm && cur.arm && armBlock != ARM_SWITCH_ON_AT_CONNECT) {
            if (thr == 0f) {
                actions += RcAction("arm", 0)
                armBlock = null
            } else {
                armBlock = THROTTLE_NOT_CENTRED
            }
        }

        if (!prev.rth && cur.rth) actions += RcAction("rth", 0)
        if (prev.rth && !cur.rth) actions += RcAction("pause", 0)
        if (!prev.pause && cur.pause) actions += RcAction("pause", 0)

        return RcTick(actions, armBlock)
    }

    companion object {
        const val ARM_SWITCH_ON_AT_CONNECT = "arm_switch_on_at_connect"
        const val THROTTLE_NOT_CENTRED = "throttle_not_centred"
    }
}
