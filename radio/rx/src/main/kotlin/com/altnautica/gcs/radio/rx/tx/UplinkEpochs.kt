package com.altnautica.gcs.radio.rx.tx

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The session epoch of the phone's ground transmitters. A drone refuses an
 * uplink session below the highest epoch it accepted, so a recorded one opens
 * nothing, and every uplink run must start above the last, whichever ground
 * ran it. A box counts the same way: the last epoch plus one, or the wall
 * clock in seconds when that is higher.
 */
@Singleton
class UplinkEpochs @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * The epoch for transmitters about to open, saved before it is returned.
     * [heard] is the highest session epoch this run received: a drone claims
     * its own above every uplink it accepted, and a box announces its own.
     */
    @Synchronized
    fun claim(heard: Long): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val epoch = next(prefs.getLong(KEY, 0L), heard, System.currentTimeMillis() / MS_PER_S)
        prefs.edit().putLong(KEY, epoch).commit()
        return epoch
    }

    companion object {
        private const val PREFS = "phone_ground"
        private const val KEY = "uplink_epoch"
        private const val MS_PER_S = 1_000L

        fun next(last: Long, heard: Long, clockS: Long): Long = maxOf(last + 1, heard + 1, clockS)
    }
}
