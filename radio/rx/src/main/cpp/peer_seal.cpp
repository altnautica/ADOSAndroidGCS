// SPDX-License-Identifier: GPL-3.0-only

#include "peer_seal.h"

#include <cstring>

bool peer_session_key(const uint8_t secret[crypto_scalarmult_SCALARBYTES], const uint8_t peer_public[crypto_scalarmult_BYTES],
                      const std::vector<uint8_t> &context, uint8_t key[crypto_aead_chacha20poly1305_ietf_KEYBYTES]) {
    uint8_t shared[crypto_scalarmult_BYTES];
    if (crypto_scalarmult(shared, secret, peer_public) != 0) return false;

    // prk = HMAC-SHA256(key = 0x00 * 32, msg = shared)
    const uint8_t zero_salt[crypto_auth_hmacsha256_KEYBYTES] = {0};
    uint8_t prk[crypto_auth_hmacsha256_BYTES];
    crypto_auth_hmacsha256_state st;
    crypto_auth_hmacsha256_init(&st, zero_salt, sizeof(zero_salt));
    crypto_auth_hmacsha256_update(&st, shared, sizeof(shared));
    crypto_auth_hmacsha256_final(&st, prk);
    sodium_memzero(shared, sizeof(shared));

    // key = HMAC-SHA256(key = prk, msg = context || 0x01)
    const uint8_t counter = 0x01;
    crypto_auth_hmacsha256_init(&st, prk, sizeof(prk));
    crypto_auth_hmacsha256_update(&st, context.data(), context.size());
    crypto_auth_hmacsha256_update(&st, &counter, 1);
    crypto_auth_hmacsha256_final(&st, key);
    sodium_memzero(prk, sizeof(prk));
    sodium_memzero(&st, sizeof(st));
    return true;
}

std::vector<uint8_t> peer_seal(const uint8_t ephemeral_secret[crypto_scalarmult_SCALARBYTES],
                               const uint8_t nonce[crypto_aead_chacha20poly1305_ietf_NPUBBYTES],
                               const uint8_t peer_public[crypto_scalarmult_BYTES], const std::vector<uint8_t> &context,
                               const std::vector<uint8_t> &plaintext) {
    constexpr size_t kNonceAt = crypto_scalarmult_BYTES;
    constexpr size_t kSealedAt = kNonceAt + crypto_aead_chacha20poly1305_ietf_NPUBBYTES;
    uint8_t key[crypto_aead_chacha20poly1305_ietf_KEYBYTES];
    if (!peer_session_key(ephemeral_secret, peer_public, context, key)) return {};

    std::vector<uint8_t> out(kSealedAt + plaintext.size() + crypto_aead_chacha20poly1305_ietf_ABYTES);
    crypto_scalarmult_base(out.data(), ephemeral_secret);
    std::memcpy(out.data() + kNonceAt, nonce, crypto_aead_chacha20poly1305_ietf_NPUBBYTES);
    crypto_aead_chacha20poly1305_ietf_encrypt(out.data() + kSealedAt, nullptr, plaintext.data(), plaintext.size(), nullptr, 0,
                                              nullptr, nonce, key);
    sodium_memzero(key, sizeof(key));
    return out;
}
