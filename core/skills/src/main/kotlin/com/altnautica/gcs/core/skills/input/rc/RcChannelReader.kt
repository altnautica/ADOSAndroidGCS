package com.altnautica.gcs.core.skills.input.rc

import android.view.KeyEvent
import android.view.MotionEvent
import com.altnautica.gcs.core.skills.spec.RcSpec

/**
 * Reads an EdgeTX/OpenTX radio's channels from Android input: CH1..CH8 from the spec's
 * motion axes, CH9 onward from its gamepad key codes. Android delivers CH9..CH23 only,
 * so the later channels stay released.
 */
class RcChannelReader(spec: RcSpec) {
    private val axisCodes: IntArray = spec.channels.android.axes.map(MotionEvent::axisFromString).toIntArray()
    private val keyCodes: IntArray = spec.channels.android.buttons.map(KeyEvent::keyCodeFromString).toIntArray()

    /**
     * Fills `out[0..7]` from [ev]: the current sample when [historyPos] is null, else that batched one.
     * Android reports an axis whose range starts at 0 (the throttle) as 0..1; it is rescaled to -1..1.
     */
    fun axes(ev: MotionEvent, historyPos: Int?, out: FloatArray) {
        val device = ev.device
        for (i in axisCodes.indices) {
            val axis = axisCodes[i]
            val v = if (historyPos == null) ev.getAxisValue(axis) else ev.getHistoricalAxisValue(axis, historyPos)
            val unipolar = (device?.getMotionRange(axis, ev.source)?.min ?: -1f) >= 0f
            out[i] = (if (unipolar) v * 2f - 1f else v).coerceIn(-1f, 1f)
        }
    }

    /** Sets the channel of key [code] to ±1; false when the code carries no channel. */
    fun key(code: Int, pressed: Boolean, out: FloatArray): Boolean {
        val j = keyCodes.indexOf(code)
        if (j < 0) return false
        out[axisCodes.size + j] = if (pressed) 1f else -1f
        return true
    }

    /** The channel array before any input: axes centred, buttons released. */
    fun blank(): FloatArray = FloatArray(RC_CHANNELS) { if (it < axisCodes.size) 0f else -1f }
}
