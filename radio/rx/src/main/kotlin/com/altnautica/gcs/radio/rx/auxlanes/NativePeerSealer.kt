package com.altnautica.gcs.radio.rx.auxlanes

import com.altnautica.gcs.core.link.fleet.PeerSealer
import com.altnautica.gcs.core.link.fleet.SealedToPeer
import com.altnautica.gcs.radio.rx.WfbReceiver
import javax.inject.Inject
import javax.inject.Singleton

/** [PeerSealer] backed by the native libsodium build. */
@Singleton
class NativePeerSealer @Inject constructor() : PeerSealer {
    override fun seal(peerPublic: ByteArray, context: ByteArray, plaintext: ByteArray): SealedToPeer? {
        WfbReceiver.loadLibrary()
        val made = WfbReceiver.nativeSealToPeer(peerPublic, context, plaintext) ?: return null
        return SealedToPeer(
            ephemeralPublic = made.copyOfRange(0, KEY_BYTES),
            nonce = made.copyOfRange(KEY_BYTES, KEY_BYTES + NONCE_BYTES),
            ciphertext = made.copyOfRange(KEY_BYTES + NONCE_BYTES, made.size),
        )
    }

    private companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
    }
}
