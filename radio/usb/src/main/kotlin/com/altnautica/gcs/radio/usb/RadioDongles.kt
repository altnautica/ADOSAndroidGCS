// SPDX-License-Identifier: GPL-2.0-or-later
package com.altnautica.gcs.radio.usb

/** USB identities of the radios the phone-radio receiver drives (mirrors `res/xml/radio_device_filter.xml`). */
object RadioDongles {
    const val REALTEK_VENDOR_ID = 0x0BDA

    /** The chip the driver binds. */
    const val SUPPORTED_CHIP = "RTL8812EU"

    /** RTL8812EU, the only part the driver binds. */
    val SUPPORTED_PRODUCT_IDS: Set<Int> = setOf(0xA81A)

    /**
     * Realtek radios sold alongside it that the driver does not bind, by chip:
     * the RTL8812BU (a different chipset under the same name) and the RTL8812AU.
     */
    private val UNSUPPORTED: Map<Int, String> = mapOf(
        0xB812 to "RTL8812BU",
        0xB832 to "RTL8812BU",
        0x8812 to "RTL8812AU",
        0x881A to "RTL8812AU",
        0x881B to "RTL8812AU",
    )

    fun isSupported(vendorId: Int, productId: Int): Boolean =
        vendorId == REALTEK_VENDOR_ID && productId in SUPPORTED_PRODUCT_IDS

    /** The chip of a Realtek radio the driver does not bind, or null. */
    fun unsupportedChip(vendorId: Int, productId: Int): String? =
        if (vendorId == REALTEK_VENDOR_ID) UNSUPPORTED[productId] else null
}
