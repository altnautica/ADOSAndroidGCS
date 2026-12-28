package com.altnautica.gcs.radio.rx.auxlanes

import com.altnautica.gcs.radio.rx.auxmux.AuxChannel
import com.altnautica.gcs.radio.rx.auxmux.AuxDecodeResult
import com.altnautica.gcs.radio.rx.auxmux.AuxMuxDecoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The uplink reaches every drone, so what is meant for one names it by slot and device id. */
class PilotAddressTest {

    private val vectors = GroundVectors.load()
    private val sent = mutableListOf<ByteArray>()
    private val slots = mutableMapOf("drone-0001" to 7)
    private val lanes = AuxLanes(slots::get) { sent.add(it) }

    /** A MAVLink 2 frame of [msgId] with [size] payload bytes; its checksum is not looked at here. */
    private fun frame(msgId: Int, size: Int = 9) = ByteArray(12 + size).also {
        it[0] = 0xFD.toByte()
        it[1] = size.toByte()
        it[7] = msgId.toByte()
        it[8] = (msgId shr 8).toByte()
    }

    private fun decoded() = sent.map { AuxMuxDecoder.decode(it) as AuxDecodeResult.Frame }

    @Test
    fun `an address and what it carries match the agent's encoder`() {
        val to = DroneAddress(7, "drone-0001")
        fun framed(channel: AuxChannel, body: ByteArray) = AuxMuxDecoder.encode(AuxChannel.TO_DRONE, to.wrap(channel, body))
        assertArrayEquals(vectors.getValue("aux_to_drone_mavlink"), framed(AuxChannel.MAVLINK, "payload bytes".toByteArray()))
        assertTrue(lanes.sendPilot("drone-0001", byteArrayOf(0x81.toByte(), 0xA1.toByte())))
        assertArrayEquals(vectors.getValue("aux_to_drone_pilot"), sent.single())
    }

    @Test
    fun `nothing for one drone goes out while its slot is not known`() {
        assertFalse(lanes.sendPilot("drone-0002", byteArrayOf(0x41)))
        assertFalse(lanes.sendMavlink("drone-0002", frame(76)))
        assertEquals(0, sent.size)
        assertTrue("the heartbeat is for everyone", lanes.sendMavlink("drone-0002", frame(0)))
    }

    @Test
    fun `fleet-wide messages reach every drone and all others this one alone`() {
        val command = frame(76)
        val everyone = listOf(frame(0), frame(2), frame(111), frame(233))
        assertTrue(lanes.sendMavlink("drone-0001", everyone[0] + command + everyone[1] + everyone[2] + everyone[3] + frame(70)))
        val (wide, own) = decoded()
        assertEquals(AuxChannel.MAVLINK, wide.channel)
        assertArrayEquals(everyone.reduce(ByteArray::plus), wide.payload)
        assertEquals(AuxChannel.TO_DRONE, own.channel)
        assertArrayEquals(DroneAddress(7, "drone-0001").wrap(AuxChannel.MAVLINK, command + frame(70)), own.payload)
    }

    @Test
    fun `a batch leaves room for the address`() {
        // Five frames of 240 bytes fill a payload exactly, so one of them moves to the next.
        assertTrue(lanes.sendMavlink("drone-0001", (1..5).map { frame(76, 228) }.reduce(ByteArray::plus)))
        assertEquals(listOf(4 * 240 + DroneAddress.LEN, 240 + DroneAddress.LEN), decoded().map { it.payload.size })
    }

    @Test
    fun `a drone that does not say it takes addressed frames is sent none`() {
        val pilot = byteArrayOf(0x41)
        assertTrue("it has not described itself yet", lanes.sendPilot("drone-0001", pilot))
        for ((status, outdated) in listOf("status_older" to true, "status_newer" to true, "status_addressed" to false)) {
            lanes.onAuxDown("drone-0001", vectors.getValue(status))
            sent.clear()
            assertEquals(status, outdated, lanes.outdated("drone-0001"))
            assertEquals(status, !outdated, lanes.sendPilot("drone-0001", pilot))
            assertEquals(status, !outdated, lanes.sendMavlink("drone-0001", frame(76)))
            assertEquals(status, if (outdated) 0 else 2, sent.size)
            assertTrue("$status: the heartbeat names nobody", lanes.sendMavlink("drone-0001", frame(0)))
            assertFalse("another drone", lanes.outdated("drone-0002"))
        }
    }

    @Test
    fun `a drone that moved slot is addressed on the new one`() {
        slots["drone-0001"] = 9
        lanes.sendPilot("drone-0001", byteArrayOf(0x41))
        assertEquals(9, decoded().single().payload[0].toInt())
    }
}
