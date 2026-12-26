#include "aliv_crypto.h"

#include <stdlib.h>
#include <string.h>

#define ALIV_MAGIC       "ALIV1"
#define ALIV_VERSION     0x01
#define ALIV_HEADER_LEN  14
#define ALIV_NONCE_LEN   12
#define ALIV_TAG_LEN     16
#define ALIV_MIN_LEN     (ALIV_HEADER_LEN + ALIV_NONCE_LEN + ALIV_TAG_LEN)

// 混淆密钥分片：与服务端 ../ala-mobile-paddock/service/livery_crypto.go 逐字节一致。
static const uint8_t g_mask_a[32] = {
    0x73, 0x19, 0xA4, 0x5C, 0xE2, 0x8B, 0x3D, 0xF0,
    0x41, 0x97, 0x0E, 0xC6, 0x58, 0x2A, 0xD1, 0x6F,
    0x84, 0x33, 0xB9, 0x72, 0x15, 0xEC, 0x49, 0x0A,
    0xDE, 0x61, 0x95, 0x2F, 0x7B, 0xC3, 0x50, 0x88,
};

static const uint8_t g_mask_b[32] = {
    0x21, 0x4E, 0xF1, 0x09, 0xB7, 0x62, 0x8C, 0x1A,
    0x93, 0x55, 0x7D, 0x34, 0xE8, 0x11, 0x6B, 0x44,
    0xCF, 0x90, 0x26, 0xAD, 0x3B, 0x7E, 0x05, 0x5D,
    0x14, 0x82, 0x47, 0xEB, 0x69, 0x0C, 0x9F, 0x31,
};

void aliv_secure_zero(void *ptr, size_t len) {
    if (ptr == NULL || len == 0) return;
    memset(ptr, 0, len);
    __asm__ __volatile__("" : : "r"(ptr) : "memory");
}

static inline uint32_t rotr32(uint32_t x, uint32_t n) {
    return (x >> n) | (x << (32 - n));
}

static inline uint32_t load_be32(const uint8_t *b) {
    return ((uint32_t) b[0] << 24) | ((uint32_t) b[1] << 16) |
           ((uint32_t) b[2] << 8) | (uint32_t) b[3];
}

static inline void store_be32(uint8_t *b, uint32_t v) {
    b[0] = (uint8_t) (v >> 24);
    b[1] = (uint8_t) (v >> 16);
    b[2] = (uint8_t) (v >> 8);
    b[3] = (uint8_t) v;
}

static inline void store_be64(uint8_t *b, uint64_t v) {
    for (int i = 0; i < 8; i++) {
        b[i] = (uint8_t) (v >> (56 - i * 8));
    }
}

static inline uint32_t load_le32(const uint8_t *b) {
    return (uint32_t) b[0] | ((uint32_t) b[1] << 8) |
           ((uint32_t) b[2] << 16) | ((uint32_t) b[3] << 24);
}

// ═══════════════════════════════════════════════════════════════════════════
// SHA-256 (FIPS 180-4)
// ═══════════════════════════════════════════════════════════════════════════

static const uint32_t SHA256_K[64] = {
    0x428a2f98U, 0x71374491U, 0xb5c0fbcfU, 0xe9b5dba5U, 0x3956c25bU, 0x59f111f1U, 0x923f82a4U, 0xab1c5ed5U,
    0xd807aa98U, 0x12835b01U, 0x243185beU, 0x550c7dc3U, 0x72be5d74U, 0x80deb1feU, 0x9bdc06a7U, 0xc19bf174U,
    0xe49b69c1U, 0xefbe4786U, 0x0fc19dc6U, 0x240ca1ccU, 0x2de92c6fU, 0x4a7484aaU, 0x5cb0a9dcU, 0x76f988daU,
    0x983e5152U, 0xa831c66dU, 0xb00327c8U, 0xbf597fc7U, 0xc6e00bf3U, 0xd5a79147U, 0x06ca6351U, 0x14292967U,
    0x27b70a85U, 0x2e1b2138U, 0x4d2c6dfcU, 0x53380d13U, 0x650a7354U, 0x766a0abbU, 0x81c2c92eU, 0x92722c85U,
    0xa2bfe8a1U, 0xa81a664bU, 0xc24b8b70U, 0xc76c51a3U, 0xd192e819U, 0xd6990624U, 0xf40e3585U, 0x106aa070U,
    0x19a4c116U, 0x1e376c08U, 0x2748774cU, 0x34b0bcb5U, 0x391c0cb3U, 0x4ed8aa4aU, 0x5b9cca4fU, 0x682e6ff3U,
    0x748f82eeU, 0x78a5636fU, 0x84c87814U, 0x8cc70208U, 0x90befffaU, 0xa4506cebU, 0xbef9a3f7U, 0xc67178f2U
};

static void sha256_transform(uint32_t state[8], const uint8_t block[64]) {
    uint32_t w[64];
    for (int i = 0; i < 16; i++) {
        w[i] = load_be32(block + i * 4);
    }
    for (int i = 16; i < 64; i++) {
        uint32_t s0 = rotr32(w[i - 15], 7) ^ rotr32(w[i - 15], 18) ^ (w[i - 15] >> 3);
        uint32_t s1 = rotr32(w[i - 2], 17) ^ rotr32(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }

    uint32_t a = state[0], b = state[1], c = state[2], d = state[3];
    uint32_t e = state[4], f = state[5], g = state[6], h = state[7];
    for (int i = 0; i < 64; i++) {
        uint32_t S1 = rotr32(e, 6) ^ rotr32(e, 11) ^ rotr32(e, 25);
        uint32_t ch = (e & f) ^ ((~e) & g);
        uint32_t temp1 = h + S1 + ch + SHA256_K[i] + w[i];
        uint32_t S0 = rotr32(a, 2) ^ rotr32(a, 13) ^ rotr32(a, 22);
        uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        uint32_t temp2 = S0 + maj;
        h = g; g = f; f = e; e = d + temp1;
        d = c; c = b; b = a; a = temp1 + temp2;
    }

    state[0] += a; state[1] += b; state[2] += c; state[3] += d;
    state[4] += e; state[5] += f; state[6] += g; state[7] += h;
    aliv_secure_zero(w, sizeof(w));
}

static void sha256_sum(const uint8_t *data, size_t len, uint8_t out[32]) {
    uint32_t state[8] = {
        0x6a09e667U, 0xbb67ae85U, 0x3c6ef372U, 0xa54ff53aU,
        0x510e527fU, 0x9b05688cU, 0x1f83d9abU, 0x5be0cd19U
    };
    uint8_t buf[64];
    size_t idx = 0;

    for (size_t i = 0; i < len; i++) {
        buf[idx++] = data[i];
        if (idx == 64) {
            sha256_transform(state, buf);
            idx = 0;
        }
    }

    buf[idx++] = 0x80;
    if (idx > 56) {
        while (idx < 64) buf[idx++] = 0;
        sha256_transform(state, buf);
        idx = 0;
    }
    while (idx < 56) buf[idx++] = 0;
    store_be64(buf + 56, (uint64_t) len * 8ULL);
    sha256_transform(state, buf);

    for (int i = 0; i < 8; i++) {
        store_be32(out + i * 4, state[i]);
    }
    aliv_secure_zero(buf, sizeof(buf));
    aliv_secure_zero(state, sizeof(state));
}

// ═══════════════════════════════════════════════════════════════════════════
// AES-256 (FIPS 197 forward block cipher, for GCM CTR + GHASH H/S)
// ═══════════════════════════════════════════════════════════════════════════

static const uint8_t AES_SBOX[256] = {
    0x63,0x7c,0x77,0x7b,0xf2,0x6b,0x6f,0xc5,0x30,0x01,0x67,0x2b,0xfe,0xd7,0xab,0x76,
    0xca,0x82,0xc9,0x7d,0xfa,0x59,0x47,0xf0,0xad,0xd4,0xa2,0xaf,0x9c,0xa4,0x72,0xc0,
    0xb7,0xfd,0x93,0x26,0x36,0x3f,0xf7,0xcc,0x34,0xa5,0xe5,0xf1,0x71,0xd8,0x31,0x15,
    0x04,0xc7,0x23,0xc3,0x18,0x96,0x05,0x9a,0x07,0x12,0x80,0xe2,0xeb,0x27,0xb2,0x75,
    0x09,0x83,0x2c,0x1a,0x1b,0x6e,0x5a,0xa0,0x52,0x3b,0xd6,0xb3,0x29,0xe3,0x2f,0x84,
    0x53,0xd1,0x00,0xed,0x20,0xfc,0xb1,0x5b,0x6a,0xcb,0xbe,0x39,0x4a,0x4c,0x58,0xcf,
    0xd0,0xef,0xaa,0xfb,0x43,0x4d,0x33,0x85,0x45,0xf9,0x02,0x7f,0x50,0x3c,0x9f,0xa8,
    0x51,0xa3,0x40,0x8f,0x92,0x9d,0x38,0xf5,0xbc,0xb6,0xda,0x21,0x10,0xff,0xf3,0xd2,
    0xcd,0x0c,0x13,0xec,0x5f,0x97,0x44,0x17,0xc4,0xa7,0x7e,0x3d,0x64,0x5d,0x19,0x73,
    0x60,0x81,0x4f,0xdc,0x22,0x2a,0x90,0x88,0x46,0xee,0xb8,0x14,0xde,0x5e,0x0b,0xdb,
    0xe0,0x32,0x3a,0x0a,0x49,0x06,0x24,0x5c,0xc2,0xd3,0xac,0x62,0x91,0x95,0xe4,0x79,
    0xe7,0xc8,0x37,0x6d,0x8d,0xd5,0x4e,0xa9,0x6c,0x56,0xf4,0xea,0x65,0x7a,0xae,0x08,
    0xba,0x78,0x25,0x2e,0x1c,0xa6,0xb4,0xc6,0xe8,0xdd,0x74,0x1f,0x4b,0xbd,0x8b,0x8a,
    0x70,0x3e,0xb5,0x66,0x48,0x03,0xf6,0x0e,0x61,0x35,0x57,0xb9,0x86,0xc1,0x1d,0x9e,
    0xe1,0xf8,0x98,0x11,0x69,0xd9,0x8e,0x94,0x9b,0x1e,0x87,0xe9,0xce,0x55,0x28,0xdf,
    0x8c,0xa1,0x89,0x0d,0xbf,0xe6,0x42,0x68,0x41,0x99,0x2d,0x0f,0xb0,0x54,0xbb,0x16
};

static inline uint32_t sub_word(uint32_t w) {
    return ((uint32_t) AES_SBOX[(w >> 24) & 0xFF] << 24) |
           ((uint32_t) AES_SBOX[(w >> 16) & 0xFF] << 16) |
           ((uint32_t) AES_SBOX[(w >> 8) & 0xFF] << 8) |
           ((uint32_t) AES_SBOX[w & 0xFF]);
}

static inline uint32_t rot_word(uint32_t w) {
    return (w << 8) | (w >> 24);
}

static inline uint8_t xtime(uint8_t x) {
    return (uint8_t) ((x << 1) ^ ((x & 0x80) ? 0x1B : 0x00));
}

static void aes256_key_expansion(const uint8_t key[32], uint32_t rk[60]) {
    static const uint32_t rcon[8] = {
        0x01000000U, 0x02000000U, 0x04000000U, 0x08000000U,
        0x10000000U, 0x20000000U, 0x40000000U, 0x80000000U
    };
    for (int i = 0; i < 8; i++) {
        rk[i] = load_be32(key + i * 4);
    }
    for (int i = 8; i < 60; i++) {
        uint32_t temp = rk[i - 1];
        if ((i % 8) == 0) {
            temp = sub_word(rot_word(temp)) ^ rcon[(i / 8) - 1];
        } else if ((i % 8) == 4) {
            temp = sub_word(temp);
        }
        rk[i] = rk[i - 8] ^ temp;
    }
}

static void add_round_key(uint8_t s[16], const uint32_t *rk) {
    for (int c = 0; c < 4; c++) {
        uint32_t w = rk[c];
        s[c * 4 + 0] ^= (uint8_t) (w >> 24);
        s[c * 4 + 1] ^= (uint8_t) (w >> 16);
        s[c * 4 + 2] ^= (uint8_t) (w >> 8);
        s[c * 4 + 3] ^= (uint8_t) w;
    }
}

static void aes256_encrypt_block(const uint32_t rk[60], const uint8_t in[16], uint8_t out[16]) {
    uint8_t s[16];
    memcpy(s, in, 16);
    add_round_key(s, rk);

    for (int round = 1; round <= 14; round++) {
        for (int i = 0; i < 16; i++) s[i] = AES_SBOX[s[i]];

        // ShiftRows (column-major state)
        uint8_t t;
        t = s[1];  s[1]  = s[5];  s[5]  = s[9];  s[9]  = s[13]; s[13] = t;
        t = s[2];  s[2]  = s[10]; s[10] = t;
        t = s[6];  s[6]  = s[14]; s[14] = t;
        t = s[15]; s[15] = s[11]; s[11] = s[7];  s[7]  = s[3];  s[3]  = t;

        if (round < 14) {
            for (int c = 0; c < 4; c++) {
                uint8_t a0 = s[c * 4 + 0];
                uint8_t a1 = s[c * 4 + 1];
                uint8_t a2 = s[c * 4 + 2];
                uint8_t a3 = s[c * 4 + 3];
                uint8_t xr = a0 ^ a1 ^ a2 ^ a3;
                s[c * 4 + 0] = a0 ^ xr ^ xtime(a0 ^ a1);
                s[c * 4 + 1] = a1 ^ xr ^ xtime(a1 ^ a2);
                s[c * 4 + 2] = a2 ^ xr ^ xtime(a2 ^ a3);
                s[c * 4 + 3] = a3 ^ xr ^ xtime(a3 ^ a0);
            }
        }
        add_round_key(s, rk + round * 4);
    }

    memcpy(out, s, 16);
}

// ═══════════════════════════════════════════════════════════════════════════
// GCM (NIST SP 800-38D)
// ═══════════════════════════════════════════════════════════════════════════

static void gf128_mul(uint8_t x[16], const uint8_t y[16]) {
    uint8_t z[16] = {0};
    uint8_t v[16];
    memcpy(v, y, 16);

    for (int i = 0; i < 128; i++) {
        uint8_t bit = (uint8_t) ((x[i >> 3] >> (7 - (i & 7))) & 1U);
        if (bit) {
            for (int j = 0; j < 16; j++) z[j] ^= v[j];
        }
        uint8_t lsb = (uint8_t) (v[15] & 1U);
        for (int j = 15; j > 0; j--) {
            v[j] = (uint8_t) ((v[j] >> 1) | ((v[j - 1] & 1U) << 7));
        }
        v[0] >>= 1;
        if (lsb) v[0] ^= 0xE1;
    }
    memcpy(x, z, 16);
}

static void ghash_update_padded(uint8_t tag[16], const uint8_t h[16],
                                const uint8_t *data, size_t len) {
    size_t pos = 0;
    while (pos + 16 <= len) {
        for (int j = 0; j < 16; j++) tag[j] ^= data[pos + j];
        gf128_mul(tag, h);
        pos += 16;
    }
    if (pos < len) {
        uint8_t last[16] = {0};
        memcpy(last, data + pos, len - pos);
        for (int j = 0; j < 16; j++) tag[j] ^= last[j];
        gf128_mul(tag, h);
    }
}

static void derive_livery_aes_key(uint8_t out_key[32]) {
    uint8_t seed[32];
    for (int i = 0; i < 32; i++) {
        uint8_t mix = (uint8_t) ((i * 0x5A + 0xA5) & 0xFF);
        seed[i] = g_mask_a[i] ^ g_mask_b[i] ^ mix;
    }
    sha256_sum(seed, sizeof(seed), out_key);
    aliv_secure_zero(seed, sizeof(seed));
}

bool aliv_decrypt_container(
    const uint8_t *blob,
    size_t blob_len,
    uint8_t **out_png,
    size_t *out_png_len,
    uint32_t *out_width,
    uint32_t *out_height
) {
    if (out_png == NULL || out_png_len == NULL || blob == NULL) return false;
    *out_png = NULL;
    *out_png_len = 0;
    if (out_width) *out_width = 0;
    if (out_height) *out_height = 0;

    if (blob_len < ALIV_MIN_LEN) return false;
    if (memcmp(blob, ALIV_MAGIC, 5) != 0 || blob[5] != ALIV_VERSION) return false;

    uint32_t width = load_le32(blob + 6);
    uint32_t height = load_le32(blob + 10);
    if (width < 16 || width > 4096 || height < 16 || height > 4096) return false;

    const uint8_t *aad = blob;
    const uint8_t *nonce = blob + ALIV_HEADER_LEN;
    const uint8_t *ct = blob + ALIV_HEADER_LEN + ALIV_NONCE_LEN;
    size_t ct_len = blob_len - ALIV_HEADER_LEN - ALIV_NONCE_LEN - ALIV_TAG_LEN;
    const uint8_t *blob_tag = blob + blob_len - ALIV_TAG_LEN;
    if (ct_len < 8 || ct_len > (16U * 1024U * 1024U)) return false;

    uint8_t aes_key[32];
    uint32_t rk[60];
    derive_livery_aes_key(aes_key);
    aes256_key_expansion(aes_key, rk);
    aliv_secure_zero(aes_key, sizeof(aes_key));

    // H = AES_E(0^128), J0 = nonce || 1, S = AES_E(J0)
    uint8_t zero[16] = {0};
    uint8_t h[16];
    aes256_encrypt_block(rk, zero, h);

    uint8_t j0[16];
    memcpy(j0, nonce, ALIV_NONCE_LEN);
    j0[12] = 0; j0[13] = 0; j0[14] = 0; j0[15] = 1;

    uint8_t s_tag[16];
    aes256_encrypt_block(rk, j0, s_tag);

    uint8_t ghash[16] = {0};
    ghash_update_padded(ghash, h, aad, ALIV_HEADER_LEN);
    ghash_update_padded(ghash, h, ct, ct_len);

    uint8_t len_block[16];
    store_be64(len_block, (uint64_t) ALIV_HEADER_LEN * 8ULL);
    store_be64(len_block + 8, (uint64_t) ct_len * 8ULL);
    for (int j = 0; j < 16; j++) ghash[j] ^= len_block[j];
    gf128_mul(ghash, h);

    uint8_t diff = 0;
    for (int j = 0; j < 16; j++) {
        uint8_t expected = ghash[j] ^ s_tag[j];
        diff |= (uint8_t) (expected ^ blob_tag[j]);
    }
    if (diff != 0) {
        aliv_secure_zero(rk, sizeof(rk));
        aliv_secure_zero(h, sizeof(h));
        aliv_secure_zero(s_tag, sizeof(s_tag));
        aliv_secure_zero(ghash, sizeof(ghash));
        return false;
    }

    uint8_t *plain = (uint8_t *) malloc(ct_len);
    if (plain == NULL) {
        aliv_secure_zero(rk, sizeof(rk));
        aliv_secure_zero(h, sizeof(h));
        aliv_secure_zero(s_tag, sizeof(s_tag));
        aliv_secure_zero(ghash, sizeof(ghash));
        return false;
    }

    // GCTR starting at inc32(J0)
    uint8_t ctr[16];
    memcpy(ctr, j0, 16);
    uint8_t keystream[16];
    size_t pos = 0;
    while (pos < ct_len) {
        uint32_t c = load_be32(ctr + 12) + 1U;
        store_be32(ctr + 12, c);
        aes256_encrypt_block(rk, ctr, keystream);
        size_t chunk = ct_len - pos;
        if (chunk > 16) chunk = 16;
        for (size_t k = 0; k < chunk; k++) {
            plain[pos + k] = ct[pos + k] ^ keystream[k];
        }
        pos += chunk;
    }

    aliv_secure_zero(keystream, sizeof(keystream));
    aliv_secure_zero(rk, sizeof(rk));
    aliv_secure_zero(h, sizeof(h));
    aliv_secure_zero(s_tag, sizeof(s_tag));
    aliv_secure_zero(ghash, sizeof(ghash));

    // 服务端 Livery 处理链支持将 PNG 或 JPEG 原样/压缩后加密封入 ALIV1 容器；
    // 放行两种魔数（下游 AImageDecoder 与 Unity ImageConversion.LoadImage 均原生支持 PNG/JPEG）。
    static const uint8_t png_sig[8] = {0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    static const uint8_t jpg_sig[3] = {0xFF, 0xD8, 0xFF};
    bool is_png = (ct_len >= sizeof(png_sig) && memcmp(plain, png_sig, sizeof(png_sig)) == 0);
    bool is_jpg = (ct_len >= sizeof(jpg_sig) && memcmp(plain, jpg_sig, sizeof(jpg_sig)) == 0);
    if (!is_png && !is_jpg) {
        aliv_secure_zero(plain, ct_len);
        free(plain);
        return false;
    }

    *out_png = plain;
    *out_png_len = ct_len;
    if (out_width) *out_width = width;
    if (out_height) *out_height = height;
    return true;
}
