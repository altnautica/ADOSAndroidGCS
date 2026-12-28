package com.altnautica.gcs.feature.node.groundstation

import com.altnautica.gcs.core.agent.groundstation.ApRadioSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundStationWritesTest {

    @Test
    fun theConfirmedRetryCarriesTheArmedOverride() {
        assertNull(apUpdate(false, null, null, null, force = false).force)
        assertEquals(true, apUpdate(false, null, null, null, force = true).force)
        assertNull(joinBody("home", "secret12", force = false)["force"])
        assertEquals(JsonPrimitive(true), joinBody("home", null, force = true)["force"])
        assertEquals(JsonPrimitive(true), modemBody(true, null, null, force = true)["force"])
        assertNull(modemBody(true, null, null, force = false)["force"])
        assertEquals(JsonPrimitive(true), shareUplinkBody(true, force = true)["force"])
        assertNull(shareUplinkBody(true, force = false)["force"])
    }

    private fun radio(id: String, channel: Int, width: Int = 80, standard: String = "ac") =
        ApRadio(id, match = "1-1.$channel", iface = "wlan1", channel = channel, widthMhz = width, standard = standard, maxStations = 15, up = true, error = null, clients = 3)

    @Test
    fun accessPointChannelsCoverBothBandsAndKeepAnUnknownChannel() {
        val offered = apChannelOptions(36)
        assertEquals((1..13).toList() + listOf(36, 40, 44, 48, 149, 153, 157, 161, 165), offered)
        assertEquals(listOf(52) + offered, apChannelOptions(52))
    }

    @Test
    fun aChangedChannelSendsEveryRadioWithItsOtherSettings() {
        val radios = listOf(radio("a", 36), radio("b", 149))
        assertNull("nothing picked", apRadiosWith(radios, emptyMap()))
        assertNull("the same channel picked again", apRadiosWith(radios, mapOf("a" to 36)))
        assertEquals(
            listOf(ApRadioSettings("a", "1-1.36", 44, 80, "ac", 15), ApRadioSettings("b", "1-1.149", 149, 80, "ac", 15)),
            apRadiosWith(radios, mapOf("a" to 44)),
        )
    }

    @Test
    fun aRadioThatChangesBandStartsWithThatBandsSettings() {
        val sent = apRadiosWith(listOf(radio("a", 6, width = 20, standard = "n")), mapOf("a" to 149))!!.single()
        assertEquals(80, sent.widthMhz)
        assertEquals("ac", sent.standard)
    }

    @Test
    fun turningTheAccessPointOffOrSharingTheUplinkAsksFirst() {
        assertTrue(apSwitchNeedsConfirm(turnOn = false))
        assertFalse(apSwitchNeedsConfirm(turnOn = true))
        assertTrue(shareNeedsConfirm(turnOn = true))
        assertFalse(shareNeedsConfirm(turnOn = false))
    }

    @Test
    fun txPowerIsCappedAtTheAgentCeiling() {
        val status = buildJsonObject { put("link", JsonObject(emptyMap())) }
        val capped = RadioLink.parse(status, buildJsonObject { put("tx_power_dbm", 10); put("tx_power_max_dbm", 12) })
        assertEquals(12, capped.txPowerMaxDbm)
        assertEquals(RadioLink.DEFAULT_TX_MAX_DBM, RadioLink.parse(status, null).txPowerMaxDbm)
        assertEquals(12, RadioLink.txPowerStart(25.0, 12))
        assertEquals(5, RadioLink.txPowerStart(null, 15))
    }
}
