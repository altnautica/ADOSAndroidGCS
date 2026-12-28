package com.altnautica.gcs.radio.rx.auxlanes

import com.altnautica.gcs.core.link.fleet.PeerSealer
import com.altnautica.gcs.core.link.fleet.RelaySecretOffer
import com.altnautica.gcs.core.link.fleet.SealedToPeer
import com.altnautica.gcs.radio.rx.invite.JdkInviteCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The relay secret's sealed form against the offer the agent's own code made and opened. */
class RelaySecretVectorTest {

    private val v = GroundVectors.load()
    private var context: ByteArray? = null

    /** The reference ciphers with the vector's ephemeral key and nonce in place of fresh ones. */
    private val sealer = object : PeerSealer {
        override fun seal(peerPublic: ByteArray, context: ByteArray, plaintext: ByteArray): SealedToPeer {
            this@RelaySecretVectorTest.context = context
            val made = JdkInviteCrypto.seal(plaintext, v.getValue("offer_eph_secret"), peerPublic, v.getValue("offer_nonce"), context)
            return SealedToPeer(made.gsEphemeralPublic, made.nonce, made.ciphertext)
        }
    }

    private val key = v.getValue("offer_drone_public").joinToString("") { "%02x".format(it) }
    private val secret = "0123456789abcdef".repeat(4)

    @Test
    fun `an offer matches the agent's byte for byte`() {
        val body = RelaySecretOffer.body(sealer, key, "drone-0001", secret)!!.decodeToString()
        assertEquals(GroundVectors.offerJson(), body)
        assertArrayEquals(v.getValue("offer_context"), context)
    }

    @Test
    fun `a key that is none is never sealed to`() {
        for (bad in listOf("", "zz".repeat(32), key.dropLast(2), key.dropLast(1))) {
            assertNull(bad, RelaySecretOffer.body(sealer, bad, "drone-0001", secret))
        }
    }
}
