package com.altnautica.gcs.radio.rx.auxlanes

import com.altnautica.gcs.radio.rx.auxmux.AuxChannel
import com.altnautica.gcs.radio.rx.auxmux.AuxDecodeResult
import com.altnautica.gcs.radio.rx.auxmux.AuxMuxDecoder
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * The aux lane's writers and readers, both directions, for every drone the
 * phone radio hears. [send] puts one aux-mux frame on the uplink and answers
 * false while the phone cannot transmit.
 *
 * Down: MAVLink, pilot `state` and status per drone, relay-proxy responses to
 * [relay], config-tunnel frames to [tunnel]. Up: MAVLink frames and pilot
 * requests for one drone ([DroneAddress]), relay requests, link feedback and
 * config-tunnel requests. [slotOf] is the fleet slot a drone holds now, null
 * while it is not known.
 */
class AuxLanes(private val slotOf: (deviceId: String) -> Int?, private val send: (ByteArray) -> Boolean) {
    val relay = RelayRequestClient(send)
    val tunnel = ConfigTunnelClient(send)

    private val mavlinkFlows = ConcurrentHashMap<String, MutableSharedFlow<ByteArray>>()
    private val pilotFlows = ConcurrentHashMap<String, MutableSharedFlow<ByteArray>>()

    /** By device id, whether the drone takes addressed frames, from its last status. */
    private val takesAddressed = ConcurrentHashMap<String, Boolean>()

    /** [deviceId] said that it is too old for frames that name it. It would drop them, so none are sent. */
    fun outdated(deviceId: String): Boolean = takesAddressed[deviceId] == false

    /** MAVLink bytes received from [deviceId] (whole aux payloads, frames back to back). */
    fun mavlink(deviceId: String): Flow<ByteArray> = flow(mavlinkFlows, deviceId, MAVLINK_BUFFER).asSharedFlow()

    /** `pilot.v1` bodies [deviceId]'s pilot sent down. */
    fun pilot(deviceId: String): Flow<ByteArray> = flow(pilotFlows, deviceId, PILOT_BUFFER).asSharedFlow()

    /** One aux-downlink datagram from [deviceId]; true when it carried MAVLink. */
    fun onAuxDown(deviceId: String, datagram: ByteArray): Boolean {
        val frame = AuxMuxDecoder.decode(datagram) as? AuxDecodeResult.Frame ?: return false
        when (frame.channel) {
            AuxChannel.MAVLINK -> {
                mavlinkFlows[deviceId]?.tryEmit(frame.payload)
                return true
            }
            AuxChannel.RESPONSE -> relay.onResponse(frame.payload)
            AuxChannel.CONFIG_TUNNEL -> tunnel.onFrame(frame.payload)
            AuxChannel.PILOT -> {
                if (frame.payload.size < 2) return false
                pilotFlows[deviceId]?.tryEmit(frame.payload.copyOfRange(1, frame.payload.size))
            }
            AuxChannel.STATUS -> DroneStatus.parse(frame.payload)?.let { takesAddressed[it.deviceId] = it.takesAddressed }
            else -> Unit
        }
        return false
    }

    /**
     * Sends MAVLink frames up to [deviceId], several per aux frame where they fit, never splitting
     * one. The messages every drone is meant to take ([FLEET_WIDE_MESSAGES]) go to all of them; any
     * other, whatever system id it names, to this drone alone. False when any part could not go out.
     */
    fun sendMavlink(deviceId: String, bytes: ByteArray): Boolean {
        val frames = AuxMuxDecoder.splitMavlinkFrames(bytes).ifEmpty { return false }
        val (everyone, own) = frames.partition { AuxMuxDecoder.mavlinkMessageId(it) in FLEET_WIDE_MESSAGES }
        var ok = batches(everyone, AuxMuxDecoder.MAX_PAYLOAD).all { sendFrame(AuxChannel.MAVLINK, it) }
        if (own.isNotEmpty()) {
            for (batch in batches(own, AuxMuxDecoder.MAX_PAYLOAD - DroneAddress.LEN)) ok = sendTo(deviceId, AuxChannel.MAVLINK, batch) && ok
        }
        return ok
    }

    /** [frames] joined into payloads of at most [room] bytes. */
    private fun batches(frames: List<ByteArray>, room: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        for (f in frames) {
            val last = out.lastOrNull()
            if (last != null && last.size + f.size <= room) out[out.lastIndex] = last + f else out += f
        }
        return out
    }

    /** One pilot request for [deviceId], as one datagram; false while its slot is not known or it is [outdated]. */
    fun sendPilot(deviceId: String, body: ByteArray): Boolean = sendTo(deviceId, AuxChannel.PILOT, body)

    private fun sendTo(deviceId: String, channel: AuxChannel, body: ByteArray): Boolean {
        if (outdated(deviceId)) return false
        val slot = slotOf(deviceId) ?: return false
        return sendFrame(AuxChannel.TO_DRONE, DroneAddress(slot, deviceId).wrap(channel, body))
    }

    /** One link-feedback record. */
    fun sendFeedback(record: LinkFeedback): Boolean = sendFrame(AuxChannel.LINK_FEEDBACK, record.encode())

    private fun sendFrame(channel: AuxChannel, payload: ByteArray): Boolean =
        AuxMuxDecoder.encode(channel, payload)?.let(send) ?: false

    private fun flow(map: ConcurrentHashMap<String, MutableSharedFlow<ByteArray>>, id: String, buffer: Int) =
        map.getOrPut(id) { MutableSharedFlow(extraBufferCapacity = buffer, onBufferOverflow = BufferOverflow.DROP_OLDEST) }

    private companion object {
        /** HEARTBEAT, SYSTEM_TIME, TIMESYNC and GPS_RTCM_DATA: none of them moves an aircraft. */
        val FLEET_WIDE_MESSAGES = setOf(0, 2, 111, 233)
        const val MAVLINK_BUFFER = 256
        const val PILOT_BUFFER = 16
    }
}
