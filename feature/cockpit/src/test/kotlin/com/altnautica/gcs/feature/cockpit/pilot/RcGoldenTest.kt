package com.altnautica.gcs.feature.cockpit.pilot

import com.altnautica.gcs.core.skills.input.PadSnapshot
import com.altnautica.gcs.core.skills.input.GamepadAxes
import com.altnautica.gcs.core.skills.input.rc.RC_CHANNELS
import com.altnautica.gcs.core.skills.input.rc.RcAction
import com.altnautica.gcs.core.skills.input.rc.RcConditioning
import com.altnautica.gcs.core.skills.input.rc.RcSettings
import com.altnautica.gcs.core.skills.input.rc.RcSwitches
import com.altnautica.gcs.core.skills.input.rc.rcAxes
import com.altnautica.gcs.core.skills.input.rc.validateRcSettings
import com.altnautica.gcs.feature.cockpit.testSpec
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shared RC transmitter golden vectors (`cockpit-spec/rc-golden.json`): channel order,
 * reverse and deadbands give the same `[roll, pitch, thr, yaw]`, the switches fire the same
 * actions tick by tick, and validation gives the same messages as on every other surface.
 */
class RcGoldenTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val golden = Json.parseToJsonElement(File("src/main/assets/cockpit-spec/rc-golden.json").readText()).jsonObject
    private val tolerance = golden.getValue("tolerance").jsonPrimitive.float
    private val killHoldMs = golden.getValue("kill_hold_ms").jsonPrimitive.long
    private val cond = json.decodeFromJsonElement(RcConditioning.serializer(), golden.getValue("conditioning"))

    private fun settings(o: JsonObject): RcSettings = json.decodeFromJsonElement(RcSettings.serializer(), o.getValue("settings"))

    private fun JsonElement.stringOrNull(): String? = if (this is JsonNull) null else jsonPrimitive.content

    /** CH1..CH8 from the case; the axes left read 0 and the buttons -1. */
    private fun channels(values: List<Float>): FloatArray = FloatArray(RC_CHANNELS) { i -> values.getOrElse(i) { if (i < AXES) 0f else -1f } }

    @Test
    fun `the conditioning matches the spec`() {
        assertEquals(testSpec.rcTransmitter.conditioning, cond)
    }

    @Test
    fun `axes cases give the golden roll pitch throttle yaw`() {
        for (c in golden.getValue("axes_cases").jsonArray.map { it.jsonObject }) {
            val name = c.getValue("name").jsonPrimitive.content
            val ch = channels(c.getValue("channels").jsonArray.map { it.jsonPrimitive.float })
            val want = c.getValue("out").jsonArray.map { it.jsonPrimitive.float }
            val got = rcAxes(ch, settings(c), cond)
            for (i in want.indices) assertEquals("$name axis $i", want[i], got[i], tolerance)
            // The streamed frame conditions a radio pad the same way, with no buttons.
            val frame = StickConditioning(rc = settings(c), rcCond = cond)
                .condition(PadSnapshot(1, 0x1209, 0x4F54, GamepadAxes.Neutral, GamepadAxes.Neutral, 0, 0L, emptyList(), ch))
            assertEquals("$name frame", got.toList(), listOf(frame.roll, frame.pitch, frame.throttle, frame.yaw))
            assertEquals("$name buttons", 0L, frame.buttons)
        }
    }

    @Test
    fun `switch cases fire the golden actions tick by tick`() {
        for (c in golden.getValue("switch_cases").jsonArray.map { it.jsonObject }) {
            val name = c.getValue("name").jsonPrimitive.content
            val s = settings(c)
            val switches = RcSwitches()
            val ch = FloatArray(RC_CHANNELS) { -1f }
            for (step in c.getValue("steps").jsonArray.map { it.jsonObject }) {
                val t = step.getValue("t_ms").jsonPrimitive.long
                for ((n, v) in step.getValue("channels").jsonObject) ch[n.toInt() - 1] = v.jsonPrimitive.float
                val want = step.getValue("expect").jsonArray.map {
                    val a = it.jsonObject
                    RcAction(a.getValue("name").jsonPrimitive.content, a.getValue("held_ms").jsonPrimitive.long)
                }
                val tick = switches.tick(ch, step.getValue("thr").jsonPrimitive.float, s, cond, killHoldMs, t)
                assertEquals("$name at $t actions", want, tick.actions)
                assertEquals("$name at $t arm block", step.getValue("arm_block").stringOrNull(), tick.armBlock)
            }
        }
    }

    @Test
    fun `settings cases validate with the golden messages`() {
        for (c in golden.getValue("settings_cases").jsonArray.map { it.jsonObject }) {
            val s = settings(c)
            assertEquals(s.toString(), c.getValue("error").stringOrNull(), validateRcSettings(s, testSpec.rcTransmitter))
        }
    }

    private companion object {
        const val AXES = 8
    }
}
