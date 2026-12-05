#ifndef ALIV_CRYPTO_H
#define ALIV_CRYPTO_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * 抹除敏感内存块（防止编译器优化掉清零）。
 */
void aliv_secure_zero(void *ptr, size_t len);

/**
 * 验证 ALIV1 AES-256-GCM 容器并解密为原始 PNG 字节流。
 *
 * 容器布局（与服务端 service/livery_crypto.go 严格一致）：
 *   [0..4]   "ALIV1"
 *   [5]      version = 0x01
 *   [6..9]   uint32 LE width
 *   [10..13] uint32 LE height   (0..13 共 14 字节作为 GCM AAD)
 *   [14..25] 12B nonce
 *   [26..N-17] ciphertext (AES-256-GCM)
 *   [N-16..N-1] 16B authentication tag
 *
 * 调用方在消费完 `*out_png` 后必须调用 aliv_secure_zero + free。
 */
bool aliv_decrypt_container(
    const uint8_t *blob,
    size_t blob_len,
    uint8_t **out_png,
    size_t *out_png_len,
    uint32_t *out_width,
    uint32_t *out_height
);

#ifdef __cplusplus
}
#endif

#endif // ALIV_CRYPTO_H
