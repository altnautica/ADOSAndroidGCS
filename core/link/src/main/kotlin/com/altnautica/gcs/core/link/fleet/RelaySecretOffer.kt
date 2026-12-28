package com.altnautica.gcs.core.link.fleet

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Base64

/** What only the holder of one X25519 key can open; [ephemeralPublic] and [nonce] are made for this one message. */
class SealedToPeer(val ephemeralPublic: ByteArray, val nonce: ByteArray, val ciphertext: ByteArray)

/**
 * Seals to a peer's X25519 public key: key = HMAC-SHA256(HMAC-SHA256(0x00 x 32, shared), context || 0x01),
 * then ChaCha20-Poly1305 with a 12-byte nonce and no associated data. Bound by the phone radio.
 */
interface PeerSealer {
    /** Null when [peerPublic] is no usable key. */
    fun seal(peerPublic: ByteArray, context: ByteArray, plaintext: ByteArray): SealedToPeer?
}

/**
 * A relay secret offered over a radio the whole fleet hears: the drone names a key first
 * (`GET /api/relay/peer-secret`) and the secret goes out sealed to it, so no other drone reads it.
 */
object RelaySecretOffer {
    private val LABEL = "ados-relay-secret/1\u0000".toByteArray(Charsets.US_ASCII)
    private const val KEY_BYTES = 32
    private val json = Json { ignoreUnknownKeys = true }

    /** What a drone says about its relay secret; [key] is the public key to seal one to, as hex. */
    @Serializable
    class Standing(val held: Boolean, val key: String)

    /** Hex, hex and base64. */
    @Serializable
    private class Offer(@SerialName("eph_pub") val ephPub: String, val nonce: String, val sealed: String)

    fun standing(body: ByteArray): Standing? =
        runCatching { json.decodeFromString(Standing.serializer(), body.decodeToString()) }.getOrNull()

    /** The body that offers [secret] to [deviceId], which named [key]; null when that is no usable key. */
    fun body(sealer: PeerSealer, key: String, deviceId: String, secret: String): ByteArray? {
        val peer = unhex(key)?.takeIf { it.size == KEY_BYTES } ?: return null
        val made = sealer.seal(peer, LABEL + deviceId.toByteArray(Charsets.UTF_8), secret.toByteArray(Charsets.US_ASCII)) ?: return null
        val offer = Offer(hex(made.ephemeralPublic), hex(made.nonce), Base64.getEncoder().encodeToString(made.ciphertext))
        return json.encodeToString(Offer.serializer(), offer).encodeToByteArray()
    }

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun unhex(s: String): ByteArray? =
        s.takeIf { it.length % 2 == 0 }?.chunked(2)?.map { (it.toIntOrNull(16) ?: return null).toByte() }?.toByteArray()
}
