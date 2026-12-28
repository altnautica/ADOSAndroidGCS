package com.altnautica.gcs.radio.rx.auxlanes

import com.altnautica.gcs.radio.rx.auxmux.AuxChannel
import java.security.MessageDigest

/**
 * One drone as the uplink names it: its fleet slot and the first two bytes of its device id's
 * SHA-256. Every drone hears the uplink, and only the one both fit takes a datagram. A MAVLink
 * system id is no address here: two drones may use the same one.
 */
internal class DroneAddress(val slot: Int, deviceId: String) {
    private val tag = MessageDigest.getInstance("SHA-256").digest(deviceId.toByteArray(Charsets.UTF_8))

    /** The [AuxChannel.TO_DRONE] payload carrying [body] of [channel]: `slot u8 | tag 2 | channel u8 | body`. */
    fun wrap(channel: AuxChannel, body: ByteArray): ByteArray {
        val out = ByteArray(LEN + body.size)
        out[0] = slot.toByte()
        out[1] = tag[0]
        out[2] = tag[1]
        out[3] = channel.wire.toByte()
        body.copyInto(out, LEN)
        return out
    }

    companion object {
        /** The version of this form; a drone names the one it takes in its status. */
        const val VERSION = 1

        /** Bytes put before what is carried. */
        const val LEN = 4
    }
}
