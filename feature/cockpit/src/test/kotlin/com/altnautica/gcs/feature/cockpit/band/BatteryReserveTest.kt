package com.altnautica.gcs.feature.cockpit.band

import com.altnautica.gcs.feature.cockpit.band.BatteryHealthFixture.health
import com.altnautica.gcs.feature.cockpit.band.BatteryHealthFixture.pack
import com.altnautica.gcs.feature.cockpit.chrome.StatusSeverity
import com.altnautica.gcs.feature.cockpit.chrome.batteryUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryReserveTest {
    @Test
    fun `the gauge marks the flight controller's return reserve and the time to it`() {
        val reserve = BatteryReserve.from(health(reservePercent = 22, packs = listOf(pack("normal", etaS = 340))))
        assertEquals(BatteryReserve(22, 340), reserve)
        val ui = batteryUi(pct = 64, reserve = reserve, flightControllerTimeS = 900, severity = StatusSeverity.Ok)
        assertEquals(22, ui.reservePct)
        assertEquals("the time runs to the reserve, not to empty", 340, ui.timeLeftS)
        assertTrue(ui.toReserve)
    }

    @Test
    fun `without a battery engine there is no reserve mark and the time is labelled to empty`() {
        assertNull(BatteryReserve.from(null))
        assertNull(BatteryReserve.from(health(enabled = false)))
        assertNull("a stale engine is not trusted", BatteryReserve.from(health(stale = true)))
        val ui = batteryUi(pct = 64, reserve = null, flightControllerTimeS = 900, severity = StatusSeverity.Ok)
        assertNull("the app's low-battery warning is never drawn as a reserve", ui.reservePct)
        assertEquals(900, ui.timeLeftS)
        assertFalse("the FC estimate is time to empty", ui.toReserve)
    }

    @Test
    fun `an idle pack keeps the reserve mark with no time to it`() {
        val reserve = BatteryReserve.from(health(reservePercent = 25, packs = listOf(pack("idle"))))
        assertEquals(BatteryReserve(25, null), reserve)
        val ui = batteryUi(pct = 90, reserve = reserve, flightControllerTimeS = null, severity = StatusSeverity.Ok)
        assertEquals(25, ui.reservePct)
        assertNull(ui.timeLeftS)
    }
}
