#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <zlib.h>

static const uint8_t PNG_SIG[8] = {0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

static const int8_t BAYER_4X4[16] = {
    -8, 0, -6, 2,
    4, -4, 6, -2,
    -5, 3, -7, 1,
    7, -1, 5, -3,
};

typedef struct {
    uint8_t r;
    uint8_t g;
    uint8_t b;
    uint8_t a;
    uint32_t weight;
} ColorBin;

typedef struct {
    uint32_t start;
    uint32_t count;
    uint8_t rMin, rMax;
    uint8_t gMin, gMax;
    uint8_t bMin, bMax;
    uint8_t aMin, aMax;
    uint64_t totalWeight;
} ColorBox;

static inline void write_be32(uint8_t *dst, uint32_t v) {
    dst[0] = (uint8_t) ((v >> 24) & 0xFF);
    dst[1] = (uint8_t) ((v >> 16) & 0xFF);
    dst[2] = (uint8_t) ((v >> 8) & 0xFF);
    dst[3] = (uint8_t) (v & 0xFF);
}

static inline uint8_t clamp_u8(int v) {
    if (v < 0) return 0;
    if (v > 255) return 255;
    return (uint8_t) v;
}

static void refresh_box_bounds(const ColorBin *bins, ColorBox *box) {
    uint8_t rMin = 255, rMax = 0;
    uint8_t gMin = 255, gMax = 0;
    uint8_t bMin = 255, bMax = 0;
    uint8_t aMin = 255, aMax = 0;
    uint64_t tw = 0;
    uint32_t end = box->start + box->count;
    for (uint32_t i = box->start; i < end; i++) {
        const ColorBin *bn = &bins[i];
        if (bn->r < rMin) rMin = bn->r;
        if (bn->r > rMax) rMax = bn->r;
        if (bn->g < gMin) gMin = bn->g;
        if (bn->g > gMax) gMax = bn->g;
        if (bn->b < bMin) bMin = bn->b;
        if (bn->b > bMax) bMax = bn->b;
        if (bn->a < aMin) aMin = bn->a;
        if (bn->a > aMax) aMax = bn->a;
        tw += bn->weight;
    }
    box->rMin = rMin; box->rMax = rMax;
    box->gMin = gMin; box->gMax = gMax;
    box->bMin = bMin; box->bMax = bMax;
    box->aMin = aMin; box->aMax = aMax;
    box->totalWeight = tw;
}

typedef int (*bin_cmp_fn)(const void *, const void *);

static int cmp_bin_r(const void *pa, const void *pb) {
    return (int) ((const ColorBin *) pa)->r - (int) ((const ColorBin *) pb)->r;
}

static int cmp_bin_g(const void *pa, const void *pb) {
    return (int) ((const ColorBin *) pa)->g - (int) ((const ColorBin *) pb)->g;
}

static int cmp_bin_b(const void *pa, const void *pb) {
    return (int) ((const ColorBin *) pa)->b - (int) ((const ColorBin *) pb)->b;
}

static int cmp_bin_a(const void *pa, const void *pb) {
    return (int) ((const ColorBin *) pa)->a - (int) ((const ColorBin *) pb)->a;
}

static const bin_cmp_fn kBinCmps[4] = {cmp_bin_r, cmp_bin_g, cmp_bin_b, cmp_bin_a};

typedef struct {
    uint8_t *data;
    size_t len;
    size_t cap;
} DynBuf;

static int dynbuf_reserve(DynBuf *b, size_t extra) {
    if (b->len + extra <= b->cap) return 1;
    size_t ncap = b->cap == 0 ? (256 * 1024) : b->cap * 2;
    while (ncap < b->len + extra) {
        if (ncap > (size_t) (64 * 1024 * 1024)) return 0;
        ncap *= 2;
    }
    uint8_t *nd = (uint8_t *) realloc(b->data, ncap);
    if (!nd) return 0;
    b->data = nd;
    b->cap = ncap;
    return 1;
}

static int write_chunk(DynBuf *out, const char type[4], const uint8_t *payload, uint32_t plen) {
    if (!dynbuf_reserve(out, (size_t) plen + 12)) return 0;
    uint8_t *p = out->data + out->len;
    write_be32(p, plen);
    memcpy(p + 4, type, 4);
    if (plen > 0 && payload) {
        memcpy(p + 8, payload, plen);
    }
    uLong crc = crc32(0L, Z_NULL, 0);
    crc = crc32(crc, (const Bytef *) (p + 4), 4);
    if (plen > 0 && payload) {
        crc = crc32(crc, (const Bytef *) payload, plen);
    }
    write_be32(p + 8 + plen, (uint32_t) crc);
    out->len += (size_t) plen + 12;
    return 1;
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_livery_LiveryNativePng_nativeQuantize6Bit(
    JNIEnv *env,
    jclass clazz,
    jintArray pixelsArr
) {
    (void) clazz;
    if (!pixelsArr) return;
    jsize n = (*env)->GetArrayLength(env, pixelsArr);
    if (n <= 0) return;
    jint *px = (*env)->GetIntArrayElements(env, pixelsArr, NULL);
    if (!px) return;

    for (jsize i = 0; i < n; i++) {
        uint32_t c = (uint32_t) px[i];
        uint32_t a = c & 0xFF000000U;
        uint32_t r0 = (c >> 16) & 0xFFU;
        uint32_t g0 = (c >> 8) & 0xFFU;
        uint32_t b0 = c & 0xFFU;
        uint32_t r = (r0 & 0xFCU) | (r0 >> 6);
        uint32_t g = (g0 & 0xFCU) | (g0 >> 6);
        uint32_t b = (b0 & 0xFCU) | (b0 >> 6);
        px[i] = (jint) (a | (r << 16) | (g << 8) | b);
    }
    (*env)->ReleaseIntArrayElements(env, pixelsArr, px, 0);
}

JNIEXPORT jbyteArray JNICALL
Java_tools_alamobile_mod_livery_LiveryNativePng_nativeEncodeFastPng8(
    JNIEnv *env,
    jclass clazz,
    jintArray pixelsArr,
    jint edge,
    jboolean hasAlpha
) {
    (void) clazz;
    if (!pixelsArr || edge <= 0 || edge > 4096) return NULL;
    jsize nPixels = (*env)->GetArrayLength(env, pixelsArr);
    if (nPixels < (jsize) ((int64_t) edge * (int64_t) edge)) return NULL;

    jint *pixels = (*env)->GetIntArrayElements(env, pixelsArr, NULL);
    if (!pixels) return NULL;

    const int alphaMode = (hasAlpha == JNI_TRUE);
    const uint32_t bucketSize = alphaMode ? 65536U : 32768U;

    uint32_t *counts = (uint32_t *) calloc(bucketSize, sizeof(uint32_t));
    uint64_t *sumR = (uint64_t *) calloc(bucketSize, sizeof(uint64_t));
    uint64_t *sumG = (uint64_t *) calloc(bucketSize, sizeof(uint64_t));
    uint64_t *sumB = (uint64_t *) calloc(bucketSize, sizeof(uint64_t));
    uint64_t *sumA = (uint64_t *) calloc(bucketSize, sizeof(uint64_t));
    int16_t *lut = (int16_t *) malloc(bucketSize * sizeof(int16_t));
    ColorBin *bins = (ColorBin *) malloc(bucketSize * sizeof(ColorBin));
    uint8_t *currRow = (uint8_t *) malloc((size_t) edge);
    uint8_t *prevRow = (uint8_t *) calloc((size_t) edge, 1);
    uint8_t *filterRow = (uint8_t *) malloc((size_t) edge + 1);

    jbyteArray result = NULL;
    DynBuf idat = {0};
    DynBuf pngOut = {0};
    z_stream zs;
    memset(&zs, 0, sizeof(zs));
    int zsInit = 0;

    if (!counts || !sumR || !sumG || !sumB || !sumA || !lut || !bins || !currRow || !prevRow || !filterRow) {
        goto cleanup;
    }

    // 步长采样统计色桶直方图，确保 2048x2048 在数毫秒内完成。
    const int step = (edge > 1024) ? 2 : 1;
    for (int y = 0; y < edge; y += step) {
        const uint32_t *row = (const uint32_t *) (pixels + (size_t) y * (size_t) edge);
        for (int x = 0; x < edge; x += step) {
            uint32_t c = row[x];
            uint32_t a = c >> 24;
            uint32_t r = (c >> 16) & 0xFFU;
            uint32_t g = (c >> 8) & 0xFFU;
            uint32_t b = c & 0xFFU;
            uint32_t key = alphaMode
                ? (((a >> 4) << 12) | ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4))
                : (((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3));
            counts[key]++;
            sumR[key] += r;
            sumG[key] += g;
            sumB[key] += b;
            sumA[key] += a;
        }
    }

    uint32_t nBins = 0;
    for (uint32_t k = 0; k < bucketSize; k++) {
        uint32_t w = counts[k];
        if (w == 0) continue;
        bins[nBins].r = (uint8_t) (sumR[k] / w);
        bins[nBins].g = (uint8_t) (sumG[k] / w);
        bins[nBins].b = (uint8_t) (sumB[k] / w);
        bins[nBins].a = (uint8_t) (sumA[k] / w);
        bins[nBins].weight = w;
        nBins++;
    }
    if (nBins == 0) {
        goto cleanup;
    }

    ColorBox boxes[256];
    uint32_t nBoxes = 1;
    boxes[0].start = 0;
    boxes[0].count = nBins;
    refresh_box_bounds(bins, &boxes[0]);

    while (nBoxes < 256) {
        int bestIdx = -1;
        uint64_t bestScore = 0;
        int bestCh = 0;
        for (uint32_t i = 0; i < nBoxes; i++) {
            const ColorBox *bx = &boxes[i];
            if (bx->count <= 1) continue;
            int dr = (int) bx->rMax - (int) bx->rMin;
            int dg = (int) bx->gMax - (int) bx->gMin;
            int db = (int) bx->bMax - (int) bx->bMin;
            int da = alphaMode ? ((int) bx->aMax - (int) bx->aMin) * 2 : 0;
            int ch = 0, span = dr;
            if (dg > span) { span = dg; ch = 1; }
            if (db > span) { span = db; ch = 2; }
            if (da > span) { span = da; ch = 3; }
            if (span <= 0) continue;
            uint64_t score = (uint64_t) span * bx->totalWeight;
            if (score > bestScore) {
                bestScore = score;
                bestIdx = (int) i;
                bestCh = ch;
            }
        }
        if (bestIdx < 0) break;

        ColorBox target = boxes[bestIdx];
        int cmpIdx = (bestCh >= 0 && bestCh < 4) ? bestCh : 3;
        qsort(&bins[target.start], target.count, sizeof(ColorBin), kBinCmps[cmpIdx]);

        uint64_t halfW = target.totalWeight / 2;
        uint64_t acc = 0;
        uint32_t split = 1;
        while (split < target.count - 1) {
            acc += bins[target.start + split - 1].weight;
            if (acc >= halfW) break;
            split++;
        }

        boxes[bestIdx].start = target.start;
        boxes[bestIdx].count = split;
        refresh_box_bounds(bins, &boxes[bestIdx]);

        boxes[nBoxes].start = target.start + split;
        boxes[nBoxes].count = target.count - split;
        refresh_box_bounds(bins, &boxes[nBoxes]);
        nBoxes++;
    }

    uint8_t palR[256], palG[256], palB[256], palA[256];
    for (uint32_t i = 0; i < nBoxes; i++) {
        uint64_t sr = 0, sg = 0, sb = 0, sa = 0, sw = 0;
        uint32_t end = boxes[i].start + boxes[i].count;
        for (uint32_t j = boxes[i].start; j < end; j++) {
            uint64_t w = bins[j].weight;
            sr += (uint64_t) bins[j].r * w;
            sg += (uint64_t) bins[j].g * w;
            sb += (uint64_t) bins[j].b * w;
            sa += (uint64_t) bins[j].a * w;
            sw += w;
        }
        if (sw == 0) sw = 1;
        palR[i] = (uint8_t) ((sr + sw / 2) / sw);
        palG[i] = (uint8_t) ((sg + sw / 2) / sw);
        palB[i] = (uint8_t) ((sb + sw / 2) / sw);
        palA[i] = alphaMode ? (uint8_t) ((sa + sw / 2) / sw) : 255;
    }

    memset(lut, 0xFF, bucketSize * sizeof(int16_t)); // -1 sentinel

    if (deflateInit(&zs, 5) != Z_OK) {
        goto cleanup;
    }
    zsInit = 1;

    uint8_t zlibOut[32768];
    for (int y = 0; y < edge; y++) {
        const uint32_t *sRow = (const uint32_t *) (pixels + (size_t) y * (size_t) edge);
        const int8_t *bRow = &BAYER_4X4[(y & 3) * 4];
        for (int x = 0; x < edge; x++) {
            uint32_t p = sRow[x];
            int a = (int) (p >> 24);
            int dither = (a > 0) ? (int) bRow[x & 3] : 0;
            int r = clamp_u8((int) ((p >> 16) & 0xFFU) + dither);
            int g = clamp_u8((int) ((p >> 8) & 0xFFU) + dither);
            int b = clamp_u8((int) (p & 0xFFU) + dither);

            uint32_t key = alphaMode
                ? (uint32_t) (((a >> 4) << 12) | ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4))
                : (uint32_t) (((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3));

            int16_t mapped = lut[key];
            if (mapped < 0) {
                int best = 0;
                int64_t bestDist = INT64_MAX;
                for (uint32_t i = 0; i < nBoxes; i++) {
                    int dr = r - (int) palR[i];
                    int dg = g - (int) palG[i];
                    int db = b - (int) palB[i];
                    int da = alphaMode ? (a - (int) palA[i]) * 2 : 0;
                    int64_t dist = (int64_t) dr * dr * 2 + (int64_t) dg * dg * 4 + (int64_t) db * db + (int64_t) da * da;
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = (int) i;
                        if (dist == 0) break;
                    }
                }
                lut[key] = (int16_t) best;
                mapped = (int16_t) best;
            }
            currRow[x] = (uint8_t) mapped;
        }

        // 单遍选最优 PNG Filter (0=None, 1=Sub, 2=Up)
        uint64_t sad0 = 0, sad1 = 0, sad2 = 0;
        for (int i = 0; i < edge; i++) {
            uint8_t cur = currRow[i];
            int8_t s0 = (int8_t) cur;
            sad0 += (uint64_t) (s0 < 0 ? -s0 : s0);
            uint8_t left = (i >= 1) ? currRow[i - 1] : 0;
            int8_t d1 = (int8_t) (cur - left);
            sad1 += (uint64_t) (d1 < 0 ? -d1 : d1);
            int8_t d2 = (int8_t) (cur - prevRow[i]);
            sad2 += (uint64_t) (d2 < 0 ? -d2 : d2);
        }

        if (sad1 <= sad0 && sad1 <= sad2) {
            filterRow[0] = 1;
            filterRow[1] = currRow[0];
            for (int i = 1; i < edge; i++) {
                filterRow[1 + i] = (uint8_t) (currRow[i] - currRow[i - 1]);
            }
        } else if (sad2 <= sad0) {
            filterRow[0] = 2;
            for (int i = 0; i < edge; i++) {
                filterRow[1 + i] = (uint8_t) (currRow[i] - prevRow[i]);
            }
        } else {
            filterRow[0] = 0;
            memcpy(filterRow + 1, currRow, (size_t) edge);
        }
        memcpy(prevRow, currRow, (size_t) edge);

        zs.next_in = (Bytef *) filterRow;
        zs.avail_in = (uInt) (edge + 1);
        while (zs.avail_in > 0) {
            zs.next_out = (Bytef *) zlibOut;
            zs.avail_out = sizeof(zlibOut);
            if (deflate(&zs, Z_NO_FLUSH) == Z_STREAM_ERROR) goto cleanup;
            size_t have = sizeof(zlibOut) - zs.avail_out;
            if (have > 0) {
                if (!dynbuf_reserve(&idat, have)) goto cleanup;
                memcpy(idat.data + idat.len, zlibOut, have);
                idat.len += have;
            }
        }
    }

    int zret;
    do {
        zs.next_in = Z_NULL;
        zs.avail_in = 0;
        zs.next_out = (Bytef *) zlibOut;
        zs.avail_out = sizeof(zlibOut);
        zret = deflate(&zs, Z_FINISH);
        if (zret == Z_STREAM_ERROR) goto cleanup;
        size_t have = sizeof(zlibOut) - zs.avail_out;
        if (have > 0) {
            if (!dynbuf_reserve(&idat, have)) goto cleanup;
            memcpy(idat.data + idat.len, zlibOut, have);
            idat.len += have;
        }
    } while (zret != Z_STREAM_END);

    if (!dynbuf_reserve(&pngOut, idat.len + 2048)) goto cleanup;
    memcpy(pngOut.data, PNG_SIG, 8);
    pngOut.len = 8;

    uint8_t ihdr[13];
    write_be32(ihdr, (uint32_t) edge);
    write_be32(ihdr + 4, (uint32_t) edge);
    ihdr[8] = 8; // bit depth
    ihdr[9] = 3; // indexed-color (PNG-8)
    ihdr[10] = 0;
    ihdr[11] = 0;
    ihdr[12] = 0;
    if (!write_chunk(&pngOut, "IHDR", ihdr, 13)) goto cleanup;

    uint8_t plte[256 * 3];
    for (uint32_t i = 0; i < nBoxes; i++) {
        plte[i * 3] = palR[i];
        plte[i * 3 + 1] = palG[i];
        plte[i * 3 + 2] = palB[i];
    }
    if (!write_chunk(&pngOut, "PLTE", plte, nBoxes * 3)) goto cleanup;

    if (alphaMode) {
        if (!write_chunk(&pngOut, "tRNS", palA, nBoxes)) goto cleanup;
    }
    if (!write_chunk(&pngOut, "IDAT", idat.data, (uint32_t) idat.len)) goto cleanup;
    if (!write_chunk(&pngOut, "IEND", NULL, 0)) goto cleanup;

    result = (*env)->NewByteArray(env, (jsize) pngOut.len);
    if (result) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize) pngOut.len, (const jbyte *) pngOut.data);
    }

cleanup:
    if (zsInit) deflateEnd(&zs);
    free(pngOut.data);
    free(idat.data);
    free(filterRow);
    free(prevRow);
    free(currRow);
    free(bins);
    free(lut);
    free(sumA);
    free(sumB);
    free(sumG);
    free(sumR);
    free(counts);
    (*env)->ReleaseIntArrayElements(env, pixelsArr, pixels, JNI_ABORT);
    return result;
}
