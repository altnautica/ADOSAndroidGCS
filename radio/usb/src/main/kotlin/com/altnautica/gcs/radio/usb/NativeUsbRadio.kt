// SPDX-License-Identifier: GPL-2.0-or-later
package com.altnautica.gcs.radio.usb

/**
 * The native RTL8812EU driver (`libados_radiod.so`). Loaded only inside the
 * radio service process; every call except [load] needs a handle from
 * [nativeOpen].
 */
internal object NativeUsbRadio {

    @Volatile private var loaded = false

    fun load() {
        if (loaded) return
        synchronized(this) {
            if (!loaded) {
                System.loadLibrary("ados_radiod")
                loaded = true
            }
        }
    }

    /** Opens and claims the radio behind [fd] (owned from here); throws IllegalStateException with a readable reason. */
    @JvmStatic external fun nativeOpen(fd: Int): Long

    /**
     * Brings the chip up on [channel] (blocking, about two seconds) and starts
     * writing frame records to [outFd], which the native side then owns.
     */
    @JvmStatic external fun nativeStart(handle: Long, channel: Int, bandwidthMhz: Int, outFd: Int): Boolean

    @JvmStatic external fun nativeSetChannel(handle: Long, channel: Int, bandwidthMhz: Int): Boolean

    /** [running, framesSeen, framesForwarded, framesDropped, framesCorrupt, channel] */
    @JvmStatic external fun nativeStats(handle: Long): LongArray

    /** The write end of a new transmit record pipe (the native side keeps the read end). */
    @JvmStatic external fun nativeTxFrames(handle: Long): Int

    /** [framesOffered, framesSent, framesRefused, bytesOffered, bytesSent] */
    @JvmStatic external fun nativeTxStats(handle: Long): LongArray

    @JvmStatic external fun nativeClose(handle: Long)
}
