package com.altnautica.gcs.core.skills.input

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.altnautica.gcs.core.skills.MonotonicClock
import com.altnautica.gcs.core.skills.testSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** An EdgeTX/OpenTX radio publishes its channels and never drives the gamepad axes or buttons. */
class AdosInputRouterRcTest {
    private val axisNames = mapOf(
        "AXIS_X" to MotionEvent.AXIS_X, "AXIS_Y" to MotionEvent.AXIS_Y, "AXIS_Z" to MotionEvent.AXIS_Z,
        "AXIS_RX" to MotionEvent.AXIS_RX, "AXIS_RY" to MotionEvent.AXIS_RY, "AXIS_RZ" to MotionEvent.AXIS_RZ,
        "AXIS_THROTTLE" to MotionEvent.AXIS_THROTTLE, "AXIS_RUDDER" to MotionEvent.AXIS_RUDDER,
    )
    private val keyNames = mapOf(
        "KEYCODE_BUTTON_A" to KeyEvent.KEYCODE_BUTTON_A, "KEYCODE_BUTTON_B" to KeyEvent.KEYCODE_BUTTON_B,
        "KEYCODE_BUTTON_C" to KeyEvent.KEYCODE_BUTTON_C, "KEYCODE_BUTTON_X" to KeyEvent.KEYCODE_BUTTON_X,
        "KEYCODE_BUTTON_Y" to KeyEvent.KEYCODE_BUTTON_Y, "KEYCODE_BUTTON_Z" to KeyEvent.KEYCODE_BUTTON_Z,
        "KEYCODE_BUTTON_L1" to KeyEvent.KEYCODE_BUTTON_L1, "KEYCODE_BUTTON_R1" to KeyEvent.KEYCODE_BUTTON_R1,
        "KEYCODE_BUTTON_L2" to KeyEvent.KEYCODE_BUTTON_L2, "KEYCODE_BUTTON_R2" to KeyEvent.KEYCODE_BUTTON_R2,
        "KEYCODE_BUTTON_SELECT" to KeyEvent.KEYCODE_BUTTON_SELECT, "KEYCODE_BUTTON_START" to KeyEvent.KEYCODE_BUTTON_START,
        "KEYCODE_BUTTON_MODE" to KeyEvent.KEYCODE_BUTTON_MODE, "KEYCODE_BUTTON_THUMBL" to KeyEvent.KEYCODE_BUTTON_THUMBL,
        "KEYCODE_BUTTON_THUMBR" to KeyEvent.KEYCODE_BUTTON_THUMBR,
    )

    @Before
    fun setUp() {
        mockkStatic(InputDevice::class, MotionEvent::class, KeyEvent::class)
        every { InputDevice.getDeviceIds() } returns IntArray(0)
        every { MotionEvent.axisFromString(any()) } answers { axisNames.getValue(firstArg()) }
        every { KeyEvent.keyCodeFromString(any()) } answers { keyNames.getValue(firstArg()) }
    }

    @After
    fun tearDown() = unmockkStatic(InputDevice::class, MotionEvent::class, KeyEvent::class)

    private fun router(): AdosInputRouter {
        val context = mockk<Context>(relaxed = true) { every { getSystemService(InputManager::class.java) } returns null }
        return AdosInputRouter(context, MonotonicClock { 0L }, testSpec)
    }

    /** A pad whose axes report no motion range, except [unipolar] axes ranging 0..1. */
    private fun device(vendor: Int, product: Int, vararg unipolar: Int): InputDevice = mockk(relaxed = true) {
        every { vendorId } returns vendor
        every { productId } returns product
        every { getMotionRange(any(), any()) } returns null
        for (axis in unipolar) {
            every { getMotionRange(axis, any()) } returns mockk(relaxed = true) {
                every { min } returns 0f
                every { max } returns 1f
            }
        }
    }

    private fun motion(dev: InputDevice, vararg values: Pair<Int, Float>) = mockk<MotionEvent>(relaxed = true) {
        every { isFromSource(any()) } returns true
        every { actionMasked } returns MotionEvent.ACTION_MOVE
        every { device } returns dev
        every { deviceId } returns 1
        every { historySize } returns 0
        every { getAxisValue(any()) } returns 0f
        values.forEach { (axis, v) -> every { getAxisValue(axis) } returns v }
    }

    private fun key(dev: InputDevice, code: Int, down: Boolean) = mockk<KeyEvent> {
        every { action } returns if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        every { keyCode } returns code
        every { repeatCount } returns 0
        every { isFromSource(any()) } returns true
        every { metaState } returns 0
        every { deviceId } returns 1
        every { device } returns dev
    }

    @Test
    fun `a radio axis publishes its channel and leaves the gamepad axes neutral`() {
        val r = router()
        r.onMotion(motion(device(0x1209, 0x4F54), MotionEvent.AXIS_RX to 0.5f))
        val ch = r.snapshot.value.channels
        assertNotNull(ch)
        assertEquals(0.5f, ch!![3], 1e-6f)
        assertEquals(-1f, ch[8], 0f)
        assertEquals(GamepadAxes.Neutral, r.snapshot.value.axes)
    }

    @Test
    fun `a radio button sets its channel and no gamepad button`() {
        val r = router()
        val dev = device(0x1209, 0x4F54)
        r.onKey(key(dev, KeyEvent.KEYCODE_BUTTON_A, down = true))
        assertEquals(1f, r.snapshot.value.channels!![8], 0f)
        assertEquals(0, r.buttons.value)
        r.onKey(key(dev, KeyEvent.KEYCODE_BUTTON_A, down = false))
        assertEquals(-1f, r.snapshot.value.channels!![8], 0f)
    }

    @Test
    fun `any other pad publishes no channels`() {
        val r = router()
        r.onMotion(motion(device(0x054C, 0x09CC), MotionEvent.AXIS_RX to 0.5f))
        assertNull(r.snapshot.value.channels)
    }

    @Test
    fun `a 0 to 1 throttle axis reads as -1 to 1`() {
        val r = router()
        val dev = device(0x1209, 0x4F54, MotionEvent.AXIS_THROTTLE)
        r.onMotion(motion(dev, MotionEvent.AXIS_THROTTLE to 0f, MotionEvent.AXIS_X to 0.25f))
        assertEquals(-1f, r.snapshot.value.channels!![6], 1e-6f)
        assertEquals(0.25f, r.snapshot.value.channels!![0], 1e-6f)
        r.onMotion(motion(dev, MotionEvent.AXIS_THROTTLE to 0.75f))
        assertEquals(0.5f, r.snapshot.value.channels!![6], 1e-6f)
    }

    @Test
    fun `neutralize withholds the radio channels until its next input`() {
        val r = router()
        val dev = device(0x1209, 0x4F54)
        r.onKey(key(dev, KeyEvent.KEYCODE_BUTTON_A, down = true))
        r.neutralize()
        // No blanked switches: a blank would read as the arm switch going off and disarm.
        assertNull(r.snapshot.value.channels)
        assertEquals(1, r.snapshot.value.deviceId)
        r.onMotion(motion(dev, MotionEvent.AXIS_RX to 0.5f))
        val ch = r.snapshot.value.channels
        assertNotNull(ch)
        assertEquals(0.5f, ch!![3], 1e-6f)
        assertEquals(-1f, ch[8], 0f)
    }
}
