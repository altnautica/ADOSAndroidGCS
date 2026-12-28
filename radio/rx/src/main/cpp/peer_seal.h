// SPDX-License-Identifier: GPL-3.0-only
//
// Sealing to an X25519 public key, as the agent's sealed exchanges do it:
//   key = HMAC-SHA256(HMAC-SHA256(0x00 * 32, X25519(secret, peer)), context || 0x01)
//   ChaCha20-Poly1305, IETF nonce, empty associated data.

#pragma once

#include <sodium.h>

#include <cstdint>
#include <vector>

// The key two ends share under `context`; false when `peer_public` is a low-order point.
bool peer_session_key(const uint8_t secret[crypto_scalarmult_SCALARBYTES], const uint8_t peer_public[crypto_scalarmult_BYTES],
                      const std::vector<uint8_t> &context, uint8_t key[crypto_aead_chacha20poly1305_ietf_KEYBYTES]);

// Ephemeral public key (32) || nonce (12) || ciphertext, or empty when `peer_public` is no usable key.
// The ephemeral secret and the nonce must be fresh for every message.
std::vector<uint8_t> peer_seal(const uint8_t ephemeral_secret[crypto_scalarmult_SCALARBYTES],
                               const uint8_t nonce[crypto_aead_chacha20poly1305_ietf_NPUBBYTES],
                               const uint8_t peer_public[crypto_scalarmult_BYTES], const std::vector<uint8_t> &context,
                               const std::vector<uint8_t> &plaintext);
