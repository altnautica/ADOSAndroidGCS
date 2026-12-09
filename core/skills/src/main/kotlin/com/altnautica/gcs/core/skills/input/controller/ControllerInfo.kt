package com.altnautica.gcs.core.skills.input.controller

/** USB/Bluetooth vendor id of PlayStation controllers. */
const val PLAYSTATION_VENDOR_ID = 0x054C

/** Product ids of the DualShock 4 (first and second revision, wireless adapter). */
val DUALSHOCK4_PRODUCT_IDS: Set<Int> = setOf(0x05C4, 0x09CC, 0x0BA0)

/** USB ids an EdgeTX/OpenTX radio reports in USB Joystick mode (`rc-transmitter.json` identity). */
const val RC_TRANSMITTER_VENDOR_ID = 0x1209
const val RC_TRANSMITTER_PRODUCT_ID = 0x4F54

/** Button-glyph family of a controller, decided by its USB ids only. */
enum class ControllerFamily { PlayStation, RcTransmitter, Generic }

/** An attached game controller. [batteryPct] is null when the platform does not report it. */
data class ControllerInfo(
    val deviceId: Int,
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val family: ControllerFamily,
    val batteryPct: Int?,
    val charging: Boolean,
)

fun ControllerInfo.isDualShock4(): Boolean = vendorId == PLAYSTATION_VENDOR_ID && productId in DUALSHOCK4_PRODUCT_IDS

/** An EdgeTX/OpenTX radio in USB Joystick mode. */
fun ControllerInfo.isRcTransmitter(): Boolean = vendorId == RC_TRANSMITTER_VENDOR_ID && productId == RC_TRANSMITTER_PRODUCT_ID

/** Optional controller hardware the platform exposes to apps. */
data class ControllerCapabilities(val rumble: Boolean, val lightbar: Boolean) {
    companion object {
        val None = ControllerCapabilities(rumble = false, lightbar = false)
    }
}

/** One motion axis as the platform reports it: its constant name and raw range. */
data class AxisRange(val name: String, val min: Float, val max: Float, val flat: Float)

/** Controller family from the USB ids; device names are never used. */
fun controllerFamily(vendorId: Int, productId: Int): ControllerFamily = when {
    vendorId == PLAYSTATION_VENDOR_ID -> ControllerFamily.PlayStation
    vendorId == RC_TRANSMITTER_VENDOR_ID && productId == RC_TRANSMITTER_PRODUCT_ID -> ControllerFamily.RcTransmitter
    else -> ControllerFamily.Generic
}
