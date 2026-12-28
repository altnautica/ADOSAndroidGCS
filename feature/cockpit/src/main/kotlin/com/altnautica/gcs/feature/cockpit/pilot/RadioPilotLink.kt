package com.altnautica.gcs.feature.cockpit.pilot

import com.altnautica.gcs.core.agent.pilot.PilotMsgpack
import com.altnautica.gcs.core.agent.pilot.PilotWire
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.PhoneRadioUplink
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The pilot channel of a drone reached only over the phone radio: the same
 * JSON frames the pilot WebSocket carries, translated where the onboard
 * stream would translate them.
 *
 * Up: each `input`, `release`, `session.take`, `hb`, `bye` and `action`
 * frame becomes the `pilot.v1` msgpack body the stream sends the pilot, one
 * datagram each, never batched, addressed to the drone's flight controller.
 * Input frames are thinned to [inputHz] (the radio path's airtime lever; the
 * drone brakes after 300 ms without input). The downlink carries no
 * `action_result`, so an action is answered here, as a ground station answers
 * it: with what the drone's state says of its id, and when that says nothing
 * within [ANSWER_WAIT_MS], with nobody knowing. That it left the phone is no
 * answer. A drone too old for frames that name it is sent nothing. Down: each `state` the drone sends becomes the
 * `{kind:"pilot", ts_ms, data}` frame the stream sends a client.
 *
 * The link ends (with an [IOException], so the channel reconnects) when the
 * phone stops transmitting.
 */
internal class RadioPilotLink(
    private val uplink: PhoneRadioUplink,
    private val node: DeviceId,
    private val inputHz: () -> Int,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** When the next input frame may go: frames are thinned to [inputHz] on average, never in bursts. */
    @Volatile private var nextInputMs: Long? = null

    /** One action the drone has not answered; [giveUp] says so when its time is over. */
    private class Waiting(val frame: JsonObject, val giveUp: Job)

    fun open(outgoing: Flow<String>): Flow<String> = channelFlow {
        if (!uplink.transmitting.value) throw IOException("the phone radio does not hold the uplink")
        val waiting = ConcurrentHashMap<String, Waiting>()
        launch {
            uplink.pilotFrom(node).collect { body ->
                val state = stateOf(body) ?: return@collect
                send(toClient(state, nowMs()))
                hear(state, waiting)
            }
        }
        launch {
            uplink.transmitting.first { !it }
            close(IOException("the phone radio uplink went down"))
        }
        outgoing.collect { text -> forward(text, waiting) }
    }

    private suspend fun ProducerScope<String>.forward(text: String, waiting: ConcurrentHashMap<String, Waiting>) {
        val frame = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return
        val op = (frame["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val body = toPilot(frame)
        if (body == null) {
            if (op == "action") send(actionResult(frame, ok = false, err = "malformed"))
            return
        }
        if (op == "input") {
            val now = elapsedMs()
            val period = 1_000L / inputHz().coerceAtLeast(1)
            val due = nextInputMs
            if (due != null && now < due) return
            // On schedule, the next slot follows this one; after a pause, it follows now.
            nextInputMs = if (due == null || now - due >= period) now + period else due + period
        }
        if (op == "action") act(frame, body, waiting) else uplink.sendPilot(node, body)
    }

    private suspend fun ProducerScope<String>.act(frame: JsonObject, body: ByteArray, waiting: ConcurrentHashMap<String, Waiting>) {
        if (uplink.outdated(node)) return send(actionResult(frame, ok = false, err = PilotWire.TARGET_OUTDATED))
        val id = frame.str("id")
        // The answer may be there before the send returns.
        if (id != null) {
            waiting[id] = Waiting(
                frame,
                launch {
                    delay(ANSWER_WAIT_MS)
                    if (waiting.remove(id) != null) send(actionResult(frame, ok = false, err = PilotWire.DELIVERY_UNKNOWN))
                },
            )
        }
        val sent = uplink.sendPilot(node, body)
        if (sent && id != null) return
        id?.let(waiting::remove)?.giveUp?.cancel()
        send(actionResult(frame, ok = false, err = if (sent) PilotWire.DELIVERY_UNKNOWN else "aux_unavailable"))
    }

    /** Answers the actions [state] settles. One the drone is still at is waited for as long as the surface likes. */
    private suspend fun ProducerScope<String>.hear(state: JsonObject, waiting: ConcurrentHashMap<String, Waiting>) {
        for (echo in state["actions"] as? JsonArray ?: return) {
            val e = echo as? JsonObject ?: continue
            val id = e.str("id") ?: continue
            when (val ok = (e["ok"] as? JsonPrimitive)?.booleanOrNull) {
                null -> waiting[id]?.giveUp?.cancel()
                else -> waiting.remove(id)?.let {
                    it.giveUp.cancel()
                    send(actionResult(it.frame, ok, if (ok) null else e.str("err") ?: "refused"))
                }
            }
        }
    }

    companion object {
        /** How long the drone's word on an action is waited for; its state comes twice a second. */
        const val ANSWER_WAIT_MS = 2_500L

        /** Ops a surface may send; the rest belong to on-board services. */
        val SURFACE_OPS = setOf("input", "release", "session.take", "hb", "bye", "action")

        /**
         * The `pilot.v1` body for a client frame, or null for an op a surface
         * may not send or a frame missing what its op needs.
         */
        fun toPilot(frame: JsonObject): ByteArray? {
            val op = frame.str("op") ?: return null
            if (op !in SURFACE_OPS) return null
            val ok = when (op) {
                "input" -> frame.str("src") != null && frame.uint("session") && frame.uint("seq") && frame.uint("t_ms") &&
                    (frame["axes"] as? JsonArray)?.let { a -> a.size == 4 && a.all { it.isNumber() } } == true && frame.uint("buttons")
                "release", "session.take" -> frame.str("src") != null && frame.uint("session")
                "action" -> frame.str("name") != null && frame.str("src") != null
                else -> frame["src"].let { it == null || it is JsonPrimitive && it.isString }
            }
            return if (ok) PilotMsgpack.encode(frame) else null
        }

        /** The `state` a pilot message carries, or null for a message a surface does not see. */
        fun stateOf(body: ByteArray): JsonObject? {
            val msg = PilotMsgpack.decode(body) as? JsonObject ?: return null
            return if (msg.str("op") == "state") JsonObject(msg - "op") else null
        }

        /** The client frame for a pilot [state]. */
        fun toClient(state: JsonObject, nowMs: Long): String = buildJsonObject {
            put("kind", "pilot")
            put("ts_ms", nowMs)
            put("data", state)
        }.toString()

        private fun actionResult(frame: JsonObject, ok: Boolean, err: String?): String = buildJsonObject {
            put("kind", "action_result")
            put("name", frame["name"] ?: JsonNull)
            put("id", frame["id"] ?: JsonNull)
            put("ok", ok)
            err?.let { put("err", it) }
        }.toString()

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun JsonObject.uint(key: String): Boolean =
            (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toULongOrNull() != null

        private fun JsonElement.isNumber(): Boolean =
            this is JsonPrimitive && !isString && this !is JsonNull && content.toDoubleOrNull() != null
    }
}
