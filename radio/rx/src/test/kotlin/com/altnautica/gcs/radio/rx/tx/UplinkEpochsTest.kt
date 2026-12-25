package com.altnautica.gcs.radio.rx.tx

import org.junit.Assert.assertEquals
import org.junit.Test

class UplinkEpochsTest {

    @Test
    fun `an epoch follows the clock`() {
        assertEquals(1_800_000_060L, UplinkEpochs.next(last = 1_800_000_000L, heard = 1_800_000_030L, clockS = 1_800_000_060L))
    }

    @Test
    fun `an epoch rises when the clock stepped back or two runs share a second`() {
        assertEquals(1_800_000_001L, UplinkEpochs.next(last = 1_800_000_000L, heard = 0L, clockS = 100L))
        assertEquals(1_800_000_001L, UplinkEpochs.next(last = 1_800_000_000L, heard = 0L, clockS = 1_800_000_000L))
    }

    @Test
    fun `an epoch goes above every session heard`() {
        assertEquals(1_900_000_001L, UplinkEpochs.next(last = 5L, heard = 1_900_000_000L, clockS = 1_800_000_000L))
    }
}
