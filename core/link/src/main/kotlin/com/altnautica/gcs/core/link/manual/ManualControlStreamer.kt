package com.altnautica.gcs.core.link.manual

import com.altnautica.gcs.core.link.mavlink.MavlinkLink
import com.altnautica.gcs.core.link.mavlink.VehicleTarget
import com.altnautica.gcs.core.mavlink.messages.ManualControl
import com.altnautica.gcs.core.mavlink.modes.FirmwareFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Stick input for `MANUAL_CONTROL`. [pitch], [roll] and [yaw] are -1..1
 * (positive = nose down / right / clockwise), [throttle] is 0 (stick fully down)
 * to 1, 0.5 centred. [buttons] must already exclude buttons the cockpit reserves for
 * skills.
 */
data class ManualControlInput(
    val pitch: Float,
    val roll: Float,
    val throttle: Float,
    val yaw: Float,
    val buttons: Int,
) {
    companion object {
        /** Every stick centred, throttle included: a rover reads throttle down as full reverse. */
        val NEUTRAL = ManualControlInput(pitch = 0f, roll = 0f, throttle = 0.5f, yaw = 0f, buttons = 0)
    }
}

/** Streams `MANUAL_CONTROL` while started. */
interface ManualControlStreamer {
    val enabled: StateFlow<Boolean>

    /** Starts (or retargets) the 25 Hz stream reading the newest value of [input]. */
    fun start(input: StateFlow<ManualControlInput>)

    /** Ends the stream and takes the sticks off the vehicle. */
    fun stop()
}

class MavlinkManualControlStreamer(
    scope: CoroutineScope,
    private val link: MavlinkLink,
) : ManualControlStreamer {

    private val _enabled = MutableStateFlow(false)
    override val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** The input being streamed, null while stopped. */
    private val source = MutableStateFlow<StateFlow<ManualControlInput>?>(null)

    /** Held by whoever writes stick frames, so a release never interleaves with the stream it ends. */
    private val writing = Mutex()

    /** Whether the vehicle holds stick frames of ours that were not released yet. */
    @Volatile
    private var held = false

    init {
        // Sticks taken up again cancel a release still in progress: its remaining frames would drop them.
        scope.launch { source.collectLatest { input -> if (input != null) stream(input) else letGo() } }
    }

    override fun start(input: StateFlow<ManualControlInput>) {
        source.value = input
        _enabled.value = true
    }

    override fun stop() {
        source.value = null
        _enabled.value = false
    }

    /**
     * [stop], returning once the release is written: for a caller about to close the link. Works
     * after the streamer's scope ended.
     */
    suspend fun release() {
        stop()
        letGo()
    }

    private suspend fun stream(input: StateFlow<ManualControlInput>) = writing.withLock {
        while (currentCoroutineContext().isActive) {
            link.target.value?.let { target ->
                held = true
                link.send(encode(target, input.value))
            }
            delay(PERIOD_MS)
        }
    }

    /**
     * Takes the sticks off the vehicle, which otherwise holds the last frame until its own timeout.
     *
     * ArduPilot clears a channel's override for an axis that is not provided, so the RC receiver has
     * the channel again. With no receiver the channel keeps the last value it read, so a rover, whose
     * centred throttle is a stop, is centred first. ArduSub and PX4 before 1.16 scale that value as a
     * deflection far past full stick, so everything else gets centred sticks. The frame has no
     * acknowledgement, so each is repeated.
     */
    private suspend fun letGo() = writing.withLock {
        val target = link.target.value
        if (!held || target == null) return@withLock
        val centred = encode(target, ManualControlInput.NEUTRAL)
        val ending = when (target.family) {
            FirmwareFamily.ArduCopter, FirmwareFamily.ArduPlane -> notProvided(target)
            FirmwareFamily.ArduRover -> {
                link.send(centred)
                delay(CENTRE_HOLD_MS)
                notProvided(target)
            }
            FirmwareFamily.ArduSub, FirmwareFamily.Px4, FirmwareFamily.Unknown -> centred
        }
        repeat(RELEASE_REPEATS) { link.send(ending) }
        held = false
    }

    companion object {
        /** 25 Hz. */
        const val PERIOD_MS = 40L

        /**
         * How long a rover holds centred sticks before its override is cleared. It samples its RC
         * input at 50 Hz, so a clear arriving with the centred frame would replace it unread.
         */
        const val CENTRE_HOLD_MS = 100L

        /** Copies of each release frame. */
        const val RELEASE_REPEATS = 3

        /** `INT16_MAX`: the axis is not provided. */
        const val AXIS_NOT_PROVIDED = 32767

        fun encode(target: VehicleTarget, input: ManualControlInput): ManualControl = ManualControl(
            target = target.sysId,
            x = scale(input.pitch),
            y = scale(input.roll),
            z = throttleAxis(target.family, input.throttle.coerceIn(0f, 1f)),
            r = scale(input.yaw),
            buttons = input.buttons and 0xFFFF,
        )

        /**
         * The z axis for a 0..1 throttle. ArduPilot's rovers and boats take -1000..1000 with 0 as
         * stopped; every other vehicle takes 0..1000, and where the thrust is reversible (ArduSub, a
         * PX4 rover) reads 500 as none.
         */
        private fun throttleAxis(family: FirmwareFamily, throttle: Float): Int =
            (if (family == FirmwareFamily.ArduRover) throttle * 2000f - 1000f else throttle * 1000f).toInt()

        private fun notProvided(target: VehicleTarget) = ManualControl(
            target = target.sysId,
            x = AXIS_NOT_PROVIDED,
            y = AXIS_NOT_PROVIDED,
            z = AXIS_NOT_PROVIDED,
            r = AXIS_NOT_PROVIDED,
            buttons = 0,
        )

        private fun scale(v: Float): Int = (v.coerceIn(-1f, 1f) * 1000f).toInt()
    }
}
