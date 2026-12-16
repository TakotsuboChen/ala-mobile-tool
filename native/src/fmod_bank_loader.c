// ═══════════════════════════════════════════════════════════════════════════
// fmod_bank_loader.c — Real-Sample AENG v2/v3 & Assetto Corsa FMOD .bank Decoder
//
// Supports:
//  1. Built-in AENG v2/v3 multi-PU banks (lossless PCM1/PCM2 & Ogg Vorbis,
//     lazy per-PU decode from heap or zero-copy read-only mmap + FMOD RPM windows)
//  2. External Assetto Corsa FMOD Studio `.bank` (RIFF/FEV + FSB5 containers)
//     supporting Vorbis (mode 15 w/ F5VT setup table), FADPCM (mode 16), and PCM
// ═══════════════════════════════════════════════════════════════════════════
#include "fmod_bank_loader.h"

#ifdef FMOD_HOST_TEST
#include <stdio.h>
#define BL_LOGI(fmt, ...) fprintf(stderr, "[I] " fmt "\n", ##__VA_ARGS__)
#define BL_LOGW(fmt, ...) fprintf(stderr, "[W] " fmt "\n", ##__VA_ARGS__)
#define BL_LOGE(fmt, ...) fprintf(stderr, "[E] " fmt "\n", ##__VA_ARGS__)
#else
#include "native_log.h"
#define BL_LOGI(...) NLOGI(__VA_ARGS__)
#define BL_LOGW(...) NLOGW(__VA_ARGS__)
#define BL_LOGE(...) NLOGE(__VA_ARGS__)
#endif

#define STB_VORBIS_HEADER_ONLY
#include "../third_party/stb_vorbis.c"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

#define MAX_BANK_BYTES (224u * 1024u * 1024u)
#define MAX_DECODED_SAMPLES_PER_STEM (1440000) // 30s @ 48 kHz cap per stem

// ── Unaligned LE Helpers ──
static inline uint16_t rd_u16(const uint8_t *p) {
    uint16_t v;
    memcpy(&v, p, 2);
    return v;
}
static inline uint32_t rd_u32(const uint8_t *p) {
    uint32_t v;
    memcpy(&v, p, 4);
    return v;
}
static inline uint64_t rd_u64(const uint8_t *p) {
    uint64_t v;
    memcpy(&v, p, 8);
    return v;
}
static inline float rd_f32(const uint8_t *p) {
    float v;
    memcpy(&v, p, 4);
    return v;
}
static inline void wr_u16(uint8_t *p, uint16_t v) { memcpy(p, &v, 2); }
static inline void wr_u32(uint8_t *p, uint32_t v) { memcpy(p, &v, 4); }
static inline void wr_u64(uint8_t *p, uint64_t v) { memcpy(p, &v, 8); }

// ── Standard Ogg Direct CRC32 (poly 0x04C11DB7, MSB-first, init 0, no final xor) ──
static uint32_t g_ogg_crc_tbl[256];
static int g_ogg_crc_init = 0;

static void init_ogg_crc_table(void) {
    if (g_ogg_crc_init) return;
    for (uint32_t i = 0; i < 256; i++) {
        uint32_t r = i << 24;
        for (int b = 0; b < 8; b++) {
            r = (r & 0x80000000u) ? ((r << 1) ^ 0x04C11DB7u) : (r << 1);
        }
        g_ogg_crc_tbl[i] = r;
    }
    g_ogg_crc_init = 1;
}

static uint32_t ogg_crc32(const uint8_t *data, size_t len) {
    init_ogg_crc_table();
    uint32_t crc = 0;
    for (size_t i = 0; i < len; i++) {
        crc = (crc << 8) ^ g_ogg_crc_tbl[((crc >> 24) & 0xFFu) ^ data[i]];
    }
    return crc;
}

// ── Global Vorbis Setup Dictionary (from assets/fsb5_vorbis_setups.zbin) ──
typedef struct {
    uint32_t crc32;
    const uint8_t *setup;
    uint32_t setup_len;
} vorbis_setup_entry_t;

static pthread_mutex_t g_loader_lock = PTHREAD_MUTEX_INITIALIZER;
static uint8_t *g_vorbis_setup_blob = NULL;
static vorbis_setup_entry_t *g_vorbis_setups = NULL;
static uint32_t g_vorbis_setup_count = 0;

// ── Global AENG v2 / v3 Immutable Container ──
typedef struct {
    uint8_t pu_id;
    uint8_t view;
    uint8_t role;
    uint8_t flags;
    float root_val;
    float gain_scale;
    uint32_t offset;
    uint32_t size;
    uint32_t frames_hint;
    float rpm_min;
    float rpm_fade_in;
    float rpm_fade_out;
    float rpm_max;
} aeng_entry_t;

typedef struct {
    float mod_idle_rpm;
    float mod_shift_rpm;
    float mod_limit_rpm;
    float limiter_trigger_rpm;
    float on_thr_knee;
    float head_gain;
} aeng_pu_meta_t;

static uint8_t *g_aeng_blob = NULL;
static size_t g_aeng_size = 0;
static void *g_aeng_mmap_base = NULL;
static size_t g_aeng_mmap_len = 0;
static aeng_entry_t *g_aeng_entries = NULL;
static uint32_t g_aeng_entry_count = 0;
static uint32_t g_aeng_pu_count = 0;
static uint32_t g_aeng_version = 0;
static aeng_pu_meta_t g_aeng_pu_meta[32];
static uint32_t g_aeng_pu_meta_count = 0;

bool fmod_bank_init_vorbis_setups(const uint8_t *zbin_data, size_t zbin_size) {
    if (!zbin_data || zbin_size < 12) return false;
    if (memcmp(zbin_data, "F5VT", 4) != 0) {
        BL_LOGE("fmod_bank_init_vorbis_setups: bad magic");
        return false;
    }
    uint32_t count = rd_u32(zbin_data + 4);
    uint32_t raw_size = rd_u32(zbin_data + 8);
    if (count == 0 || count > 2048 || raw_size == 0 || raw_size > 16u * 1024u * 1024u) {
        BL_LOGE("fmod_bank_init_vorbis_setups: invalid header count=%u raw=%u", count, raw_size);
        return false;
    }

    uint8_t *raw = (uint8_t *) malloc(raw_size);
    if (!raw) return false;
    uLongf dest_len = (uLongf) raw_size;
    int zrc = uncompress(raw, &dest_len, zbin_data + 12, (uLong) (zbin_size - 12));
    if (zrc != Z_OK || dest_len != raw_size) {
        BL_LOGE("fmod_bank_init_vorbis_setups: zlib uncompress failed rc=%d", zrc);
        free(raw);
        return false;
    }

    vorbis_setup_entry_t *arr = (vorbis_setup_entry_t *) calloc(count, sizeof(vorbis_setup_entry_t));
    if (!arr) {
        free(raw);
        return false;
    }
    size_t pos = 0;
    uint32_t parsed = 0;
    while (parsed < count && pos + 8 <= dest_len) {
        uint32_t crc = rd_u32(raw + pos);
        uint32_t slen = rd_u32(raw + pos + 4);
        pos += 8;
        if (pos + slen > dest_len) break;
        arr[parsed].crc32 = crc;
        arr[parsed].setup = raw + pos;
        arr[parsed].setup_len = slen;
        pos += slen;
        parsed++;
    }
    if (parsed == 0) {
        free(arr);
        free(raw);
        return false;
    }

    pthread_mutex_lock(&g_loader_lock);
    free(g_vorbis_setups);
    free(g_vorbis_setup_blob);
    g_vorbis_setup_blob = raw;
    g_vorbis_setups = arr;
    g_vorbis_setup_count = parsed;
    pthread_mutex_unlock(&g_loader_lock);

    BL_LOGI("fmod_bank_init_vorbis_setups: ready %u setups (%u raw bytes)", parsed, raw_size);
    return true;
}

static const vorbis_setup_entry_t *find_vorbis_setup(uint32_t crc32_val) {
    // Snapshot pointer under lock (data stays immutable once initialized unless reloaded at init)
    for (uint32_t i = 0; i < g_vorbis_setup_count; i++) {
        if (g_vorbis_setups[i].crc32 == crc32_val) {
            return &g_vorbis_setups[i];
        }
    }
    return NULL;
}

// ── Stem Helper with Zero-Branch Wrap Padding (Mono or Planar Stereo) ──
static float *alloc_wrap_padded_channel(const float *src, int frames, bool is_loop) {
    float *alloc_buf = (float *) malloc((size_t) (frames + 4) * sizeof(float));
    if (!alloc_buf) return NULL;
    float *pcm = alloc_buf + 1;
    memcpy(pcm, src, (size_t) frames * sizeof(float));
    if (is_loop) {
        pcm[-1] = pcm[frames - 1];
        pcm[frames] = pcm[0];
        pcm[frames + 1] = pcm[1 % frames];
        pcm[frames + 2] = pcm[2 % frames];
    } else {
        pcm[-1] = 0.0f;
        pcm[frames] = 0.0f;
        pcm[frames + 1] = 0.0f;
        pcm[frames + 2] = 0.0f;
    }
    return alloc_buf;
}

bool f1_stem_alloc_from_planar(f1_stem_t *out, const float *left_48k, const float *right_48k,
                               int frames, uint32_t flags, float root_val, float gain_scale,
                               float rpm_min, float rpm_fade_in, float rpm_fade_out, float rpm_max) {
    if (!out || !left_48k || frames < 16) return false;
    if (frames > MAX_DECODED_SAMPLES_PER_STEM) frames = MAX_DECODED_SAMPLES_PER_STEM;
    bool is_loop = (flags & F1_STEM_FLAG_LOOP) != 0;

    float *alloc_l = alloc_wrap_padded_channel(left_48k, frames, is_loop);
    if (!alloc_l) return false;

    float *alloc_r = NULL;
    if (right_48k) {
        alloc_r = alloc_wrap_padded_channel(right_48k, frames, is_loop);
        if (!alloc_r) {
            free(alloc_l);
            return false;
        }
    }

    memset(out, 0, sizeof(*out));
    out->alloc_ptr = alloc_l;
    out->pcm = alloc_l + 1;
    out->alloc_r = alloc_r;
    out->pcm_r = alloc_r ? (alloc_r + 1) : NULL;
    out->frames = frames;
    out->channels = right_48k ? 2u : 1u;
    out->flags = flags;
    out->root_val = root_val;
    out->gain_scale = gain_scale;
    out->rpm_min = rpm_min;
    out->rpm_fade_in = rpm_fade_in;
    out->rpm_fade_out = rpm_fade_out;
    out->rpm_max = rpm_max;
    out->is_loop = is_loop;
    return true;
}

bool f1_stem_alloc_from_pcm(f1_stem_t *out, const float *mono_48k, int frames,
                            float root_val, float gain_scale, bool is_loop) {
    return f1_stem_alloc_from_planar(
        out, mono_48k, NULL, frames,
        is_loop ? F1_STEM_FLAG_LOOP : 0u,
        root_val, gain_scale, 0.0f, 0.0f, 0.0f, 0.0f);
}

static void f1_stem_free(f1_stem_t *s) {
    if (s && s->alloc_ptr) {
        free(s->alloc_ptr);
    }
    if (s && s->alloc_r) {
        free(s->alloc_r);
    }
    if (s) memset(s, 0, sizeof(*s));
}

void fmod_bank_free(f1_voice_bank_t *bank) {
    if (!bank) return;
    for (int i = 0; i < F1_MAX_ENGINE_BANDS; i++) {
        f1_stem_free(&bank->ext_on[i]);
        f1_stem_free(&bank->ext_off[i]);
        f1_stem_free(&bank->int_on[i]);
        f1_stem_free(&bank->int_off[i]);
    }
    for (int i = 0; i < F1_MAX_AUX_BANDS; i++) {
        f1_stem_free(&bank->trans[i]);
    }
    f1_stem_free(&bank->turbo);
    f1_stem_free(&bank->bov);
    f1_stem_free(&bank->mguk);
    f1_stem_free(&bank->limiter);
    for (int i = 0; i < F1_MAX_ONESHOTS; i++) {
        f1_stem_free(&bank->gear_up[i]);
        f1_stem_free(&bank->gear_down[i]);
        f1_stem_free(&bank->backfire[i]);
    }
    free(bank);
}

// ── Decode Ogg Vorbis Memory Buffer -> Mono 48 kHz Float32 ──
static float *resample_to_48k(const float *in, int in_frames, int src_sr, int *out_frames) {
    if (!in || in_frames < 4 || src_sr <= 0) return NULL;
    if (src_sr == (int) BANK_SAMPLE_RATE) {
        float *cpy = (float *) malloc((size_t) in_frames * sizeof(float));
        if (!cpy) return NULL;
        memcpy(cpy, in, (size_t) in_frames * sizeof(float));
        *out_frames = in_frames;
        return cpy;
    }
    double ratio = (double) src_sr / (double) BANK_SAMPLE_RATE;
    int target_n = (int) floor((double) in_frames / ratio);
    if (target_n < 16) return NULL;
    if (target_n > MAX_DECODED_SAMPLES_PER_STEM) target_n = MAX_DECODED_SAMPLES_PER_STEM;
    float *out = (float *) malloc((size_t) target_n * sizeof(float));
    if (!out) return NULL;
    for (int i = 0; i < target_n; i++) {
        double p = (double) i * ratio;
        int i1 = (int) floor(p);
        float t = (float) (p - (double) i1);
        int i0 = (i1 > 0) ? (i1 - 1) : 0;
        int i2 = (i1 + 1 < in_frames) ? (i1 + 1) : (in_frames - 1);
        int i3 = (i1 + 2 < in_frames) ? (i1 + 2) : (in_frames - 1);
        if (i1 >= in_frames) i1 = in_frames - 1;
        float y0 = in[i0], y1 = in[i1], y2 = in[i2], y3 = in[i3];
        float c0 = y1;
        float c1 = 0.5f * (y2 - y0);
        float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
        float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
        out[i] = ((c3 * t + c2) * t + c1) * t + c0;
    }
    *out_frames = target_n;
    return out;
}

static bool decode_ogg_vorbis_48k(const uint8_t *ogg_bytes, size_t ogg_len,
                                   float **out_l, float **out_r, int *out_frames) {
    *out_l = NULL;
    *out_r = NULL;
    *out_frames = 0;
    if (!ogg_bytes || ogg_len < 32) return false;
    int err = 0;
    stb_vorbis *v = stb_vorbis_open_memory(ogg_bytes, (int) ogg_len, &err, NULL);
    if (!v) return false;

    stb_vorbis_info info = stb_vorbis_get_info(v);
    if (info.channels <= 0 || info.sample_rate < 4000) {
        stb_vorbis_close(v);
        return false;
    }
    const bool stereo = (info.channels >= 2);

    int cap = 131072;
    int total = 0;
    float *buf_l = (float *) malloc((size_t) cap * sizeof(float));
    float *buf_r = stereo ? (float *) malloc((size_t) cap * sizeof(float)) : NULL;
    if (!buf_l || (stereo && !buf_r)) {
        free(buf_l);
        free(buf_r);
        stb_vorbis_close(v);
        return false;
    }

    for (;;) {
        int ch_out = 0;
        float **outputs = NULL;
        int got = stb_vorbis_get_frame_float(v, &ch_out, &outputs);
        if (got <= 0 || !outputs) break;
        if (total + got > MAX_DECODED_SAMPLES_PER_STEM) {
            got = MAX_DECODED_SAMPLES_PER_STEM - total;
            if (got <= 0) break;
        }
        if (total + got > cap) {
            int new_cap = cap * 2;
            while (new_cap < total + got) new_cap *= 2;
            float *grown_l = (float *) realloc(buf_l, (size_t) new_cap * sizeof(float));
            if (!grown_l) {
                free(buf_l);
                free(buf_r);
                stb_vorbis_close(v);
                return false;
            }
            buf_l = grown_l;
            if (stereo) {
                float *grown_r = (float *) realloc(buf_r, (size_t) new_cap * sizeof(float));
                if (!grown_r) {
                    free(buf_l);
                    free(buf_r);
                    stb_vorbis_close(v);
                    return false;
                }
                buf_r = grown_r;
            }
            cap = new_cap;
        }
        memcpy(buf_l + total, outputs[0], (size_t) got * sizeof(float));
        if (stereo) {
            const float *src_r = (ch_out >= 2) ? outputs[1] : outputs[0];
            memcpy(buf_r + total, src_r, (size_t) got * sizeof(float));
        }
        total += got;
    }

    int sr = (int) info.sample_rate;
    stb_vorbis_close(v);
    if (total < 16) {
        free(buf_l);
        free(buf_r);
        return false;
    }
    if (sr == (int) BANK_SAMPLE_RATE) {
        *out_l = buf_l;
        *out_r = buf_r;
        *out_frames = total;
        return true;
    }
    int frames_l = 0;
    int frames_r = 0;
    float *res_l = resample_to_48k(buf_l, total, sr, &frames_l);
    free(buf_l);
    if (!res_l) {
        free(buf_r);
        return false;
    }
    if (stereo) {
        float *res_r = resample_to_48k(buf_r, total, sr, &frames_r);
        free(buf_r);
        if (!res_r || frames_r != frames_l) {
            free(res_l);
            free(res_r);
            return false;
        }
        *out_r = res_r;
    }
    *out_l = res_l;
    *out_frames = frames_l;
    return true;
}

static inline int16_t float_to_i16_clamped(float v) {
    if (v > 1.0f) v = 1.0f;
    else if (v < -1.0f) v = -1.0f;
    long iv = lrintf(v * 32767.0f);
    if (iv > 32767L) iv = 32767L;
    else if (iv < -32767L) iv = -32767L;
    return (int16_t) iv;
}

static int16_t *pack_wrap_padded_i16(const float *l, const float *r, int frames, bool is_loop,
                                     bool downmix_mono, float mix_l, float mix_r,
                                     int *out_frames, int *out_channels) {
    if (!l || frames < 16) return NULL;
    const bool flatten_mono = downmix_mono || (r == NULL);
    const int ch = flatten_mono ? 1 : 2;
    int16_t *buf = (int16_t *) calloc((size_t) (frames + 4) * (size_t) ch, sizeof(int16_t));
    if (!buf) return NULL;
    int16_t *s = buf + ch;
    if (ch == 1) {
        if (downmix_mono && r != NULL) {
            for (int i = 0; i < frames; i++) {
                s[i] = float_to_i16_clamped(l[i] * mix_l + r[i] * mix_r);
            }
        } else if (downmix_mono) {
            const float gain = mix_l + mix_r;
            for (int i = 0; i < frames; i++) {
                s[i] = float_to_i16_clamped(l[i] * gain);
            }
        } else {
            for (int i = 0; i < frames; i++) {
                s[i] = float_to_i16_clamped(l[i]);
            }
        }
        s[-1] = is_loop ? s[frames - 1] : 0;
        s[frames + 0] = is_loop ? s[0] : 0;
        s[frames + 1] = is_loop ? s[1 % frames] : 0;
        s[frames + 2] = is_loop ? s[2 % frames] : 0;
    } else {
        for (int i = 0; i < frames; i++) {
            s[(size_t) i * 2u + 0u] = float_to_i16_clamped(l[i]);
            s[(size_t) i * 2u + 1u] = float_to_i16_clamped(r[i]);
        }
        int p1 = 1 % frames;
        int p2 = 2 % frames;
        s[-2] = is_loop ? s[(size_t) (frames - 1) * 2u + 0u] : 0;
        s[-1] = is_loop ? s[(size_t) (frames - 1) * 2u + 1u] : 0;
        s[(size_t) frames * 2u + 0u] = is_loop ? s[0] : 0;
        s[(size_t) frames * 2u + 1u] = is_loop ? s[1] : 0;
        s[(size_t) (frames + 1) * 2u + 0u] = is_loop ? s[(size_t) p1 * 2u + 0u] : 0;
        s[(size_t) (frames + 1) * 2u + 1u] = is_loop ? s[(size_t) p1 * 2u + 1u] : 0;
        s[(size_t) (frames + 2) * 2u + 0u] = is_loop ? s[(size_t) p2 * 2u + 0u] : 0;
        s[(size_t) (frames + 2) * 2u + 1u] = is_loop ? s[(size_t) p2 * 2u + 1u] : 0;
    }
    *out_frames = frames;
    *out_channels = ch;
    return buf;
}

int16_t *fmod_decode_ogg_vorbis_i16_48k(const uint8_t *ogg_bytes, size_t ogg_len, bool is_loop,
                                        bool downmix_mono, float mix_l, float mix_r,
                                        int *out_frames, int *out_channels) {
    if (out_frames) *out_frames = 0;
    if (out_channels) *out_channels = 0;
    float *l = NULL;
    float *r = NULL;
    int n = 0;
    if (!decode_ogg_vorbis_48k(ogg_bytes, ogg_len, &l, &r, &n)) return NULL;
    int16_t *packed = pack_wrap_padded_i16(l, r, n, is_loop, downmix_mono, mix_l, mix_r,
                                           out_frames, out_channels);
    free(l);
    free(r);
    return packed;
}

static float *decode_ogg_vorbis_mono_48k(const uint8_t *ogg_bytes, size_t ogg_len, int *out_frames) {
    float *l = NULL;
    float *r = NULL;
    int n = 0;
    if (!decode_ogg_vorbis_48k(ogg_bytes, ogg_len, &l, &r, &n)) return NULL;
    if (r) {
        for (int i = 0; i < n; i++) l[i] = 0.5f * (l[i] + r[i]);
        free(r);
    }
    *out_frames = n;
    return l;
}

// ── AENG v2 / v3 Registration & Lazy PU Decoder ──
static void init_default_pu_meta(aeng_pu_meta_t *m) {
    m->mod_idle_rpm = 4050.0f;
    m->mod_shift_rpm = 12000.0f;
    m->mod_limit_rpm = 12900.0f;
    m->limiter_trigger_rpm = 12850.0f;
    m->on_thr_knee = 0.35f;
    m->head_gain = 1.0f;
}

typedef struct {
    uint32_t version;
    uint32_t num_pu;
    uint32_t num_entries;
    uint32_t pu_meta_count;
} aeng_header_info_t;

static bool parse_aeng_table(const uint8_t *blob, size_t aeng_size,
                             aeng_header_info_t *out_hdr,
                             aeng_pu_meta_t local_meta[32],
                             aeng_entry_t **out_entries) {
    if (!blob || aeng_size < 24 || aeng_size > MAX_BANK_BYTES) {
        BL_LOGE("fmod_bank_register_aeng: invalid buffer size=%zu", aeng_size);
        return false;
    }
    if (blob[0] != AENG_MAGIC_0 || blob[1] != AENG_MAGIC_1 ||
        blob[2] != AENG_MAGIC_2 || blob[3] != AENG_MAGIC_3) {
        BL_LOGE("fmod_bank_register_aeng: invalid magic");
        return false;
    }
    uint32_t version = rd_u32(blob + 4);
    uint32_t sr = rd_u32(blob + 8);
    uint32_t num_pu = rd_u32(blob + 12);
    uint32_t num_entries = rd_u32(blob + 16);
    uint32_t pu_meta_count = rd_u32(blob + 20);
    if (version == AENG_V4_VERSION) {
        if (sr != (uint32_t) BANK_SAMPLE_RATE || num_pu == 0 || num_pu > 32) {
            BL_LOGE("fmod_bank_register_aeng: bad v4 header sr=%u pu=%u", sr, num_pu);
            return false;
        }
        size_t toc_end = 24u + (size_t) num_pu * 64u;
        if (toc_end > aeng_size) {
            BL_LOGE("fmod_bank_register_aeng: truncated v4 TOC");
            return false;
        }
        for (uint32_t p = 0; p < num_pu; p++) {
            const uint8_t *tp = blob + 24u + (size_t) p * 64u;
            uint64_t boff = rd_u64(tp + 0);
            uint32_t bsz = rd_u32(tp + 8);
            if (boff < toc_end || bsz < 96u || boff > aeng_size || (uint64_t) bsz > aeng_size - boff) {
                BL_LOGE("fmod_bank_register_aeng: v4 PU %u out of range", p);
                return false;
            }
            if (memcmp(blob + boff, "FGR4", 4) != 0) {
                BL_LOGE("fmod_bank_register_aeng: v4 PU %u missing FGR4 magic", p);
                return false;
            }
        }
        for (uint32_t k = 0; k < 32; k++) init_default_pu_meta(&local_meta[k]);
        out_hdr->version = version;
        out_hdr->num_pu = num_pu;
        out_hdr->num_entries = 0u;
        out_hdr->pu_meta_count = 0u;
        *out_entries = NULL;
        return true;
    }
    if ((version != AENG_V2_VERSION && version != AENG_V3_VERSION) ||
        sr != (uint32_t) BANK_SAMPLE_RATE ||
        num_pu == 0 || num_pu > 32 || num_entries == 0 || num_entries > 4096 ||
        pu_meta_count > 32) {
        BL_LOGE("fmod_bank_register_aeng: bad header v=%u sr=%u pu=%u n=%u meta=%u",
                version, sr, num_pu, num_entries, pu_meta_count);
        return false;
    }

    size_t meta_bytes = (version == AENG_V3_VERSION) ? ((size_t) pu_meta_count * 24u) : 0u;
    size_t entry_stride = (version == AENG_V3_VERSION) ? 40u : 24u;
    size_t tbl_offset = 24u + meta_bytes;
    size_t tbl_bytes = (size_t) num_entries * entry_stride;
    if (tbl_offset + tbl_bytes > aeng_size) {
        BL_LOGE("fmod_bank_register_aeng: truncated table (v=%u)", version);
        return false;
    }

    for (uint32_t k = 0; k < 32; k++) init_default_pu_meta(&local_meta[k]);
    if (version == AENG_V3_VERSION) {
        for (uint32_t k = 0; k < pu_meta_count; k++) {
            const uint8_t *mp = blob + 24u + (size_t) k * 24u;
            local_meta[k].mod_idle_rpm = rd_f32(mp + 0);
            local_meta[k].mod_shift_rpm = rd_f32(mp + 4);
            local_meta[k].mod_limit_rpm = rd_f32(mp + 8);
            local_meta[k].limiter_trigger_rpm = rd_f32(mp + 12);
            local_meta[k].on_thr_knee = rd_f32(mp + 16);
            local_meta[k].head_gain = rd_f32(mp + 20);
        }
    }

    aeng_entry_t *entries = (aeng_entry_t *) calloc(num_entries, sizeof(aeng_entry_t));
    if (!entries) return false;
    for (uint32_t i = 0; i < num_entries; i++) {
        const uint8_t *p = blob + tbl_offset + (size_t) i * entry_stride;
        entries[i].pu_id = p[0];
        entries[i].view = p[1];
        entries[i].role = p[2];
        entries[i].flags = p[3];
        entries[i].root_val = rd_f32(p + 4);
        entries[i].gain_scale = rd_f32(p + 8);
        entries[i].offset = rd_u32(p + 12);
        entries[i].size = rd_u32(p + 16);
        entries[i].frames_hint = rd_u32(p + 20);
        if (version == AENG_V3_VERSION) {
            entries[i].rpm_min = rd_f32(p + 24);
            entries[i].rpm_fade_in = rd_f32(p + 28);
            entries[i].rpm_fade_out = rd_f32(p + 32);
            entries[i].rpm_max = rd_f32(p + 36);
        }
        if ((uint64_t) entries[i].offset + (uint64_t) entries[i].size > (uint64_t) aeng_size) {
            BL_LOGE("fmod_bank_register_aeng: entry %u out of range", i);
            free(entries);
            return false;
        }
    }

    out_hdr->version = version;
    out_hdr->num_pu = num_pu;
    out_hdr->num_entries = num_entries;
    out_hdr->pu_meta_count = pu_meta_count;
    *out_entries = entries;
    return true;
}

static void commit_aeng_backing(uint8_t *blob, size_t aeng_size, void *mmap_base, size_t mmap_len,
                                const aeng_header_info_t *hdr, const aeng_pu_meta_t local_meta[32],
                                aeng_entry_t *entries) {
    pthread_mutex_lock(&g_loader_lock);
    free(g_aeng_entries);
    if (g_aeng_mmap_base != NULL) {
        munmap(g_aeng_mmap_base, g_aeng_mmap_len);
    } else {
        free(g_aeng_blob);
    }
    g_aeng_blob = blob;
    g_aeng_size = aeng_size;
    g_aeng_mmap_base = mmap_base;
    g_aeng_mmap_len = mmap_len;
    g_aeng_entries = entries;
    g_aeng_entry_count = hdr->num_entries;
    g_aeng_pu_count = hdr->num_pu;
    g_aeng_version = hdr->version;
    g_aeng_pu_meta_count = (hdr->version == AENG_V3_VERSION) ? hdr->pu_meta_count : 0u;
    memcpy(g_aeng_pu_meta, local_meta, sizeof(aeng_pu_meta_t) * 32u);
    pthread_mutex_unlock(&g_loader_lock);
}

uint32_t fmod_bank_get_aeng_version(void) {
    pthread_mutex_lock(&g_loader_lock);
    uint32_t v = g_aeng_version;
    pthread_mutex_unlock(&g_loader_lock);
    return v;
}

const uint8_t *fmod_bank_get_aeng_blob(size_t *out_size) {
    pthread_mutex_lock(&g_loader_lock);
    const uint8_t *p = g_aeng_blob;
    if (out_size) *out_size = g_aeng_size;
    pthread_mutex_unlock(&g_loader_lock);
    return p;
}

bool fmod_bank_register_aeng(const uint8_t *aeng_data, size_t aeng_size) {
    aeng_header_info_t hdr = {0};
    aeng_pu_meta_t local_meta[32];
    aeng_entry_t *entries = NULL;
    if (!parse_aeng_table(aeng_data, aeng_size, &hdr, local_meta, &entries)) {
        return false;
    }

    uint8_t *blob = (uint8_t *) malloc(aeng_size);
    if (!blob) {
        free(entries);
        return false;
    }
    memcpy(blob, aeng_data, aeng_size);

    commit_aeng_backing(blob, aeng_size, NULL, 0u, &hdr, local_meta, entries);
    BL_LOGI("fmod_bank_register_aeng: registered heap v%u %u PUs / %u stems (%zu bytes)",
            hdr.version, hdr.num_pu, hdr.num_entries, aeng_size);
    return true;
}

bool fmod_bank_register_aeng_mmap(const char *path, size_t offset, size_t length) {
    if (!path || path[0] == '\0') {
        BL_LOGE("fmod_bank_register_aeng_mmap: empty path");
        return false;
    }
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        BL_LOGW("fmod_bank_register_aeng_mmap: open(%s) failed errno=%d", path, errno);
        return false;
    }
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size <= 0) {
        BL_LOGW("fmod_bank_register_aeng_mmap: fstat(%s) failed errno=%d", path, errno);
        close(fd);
        return false;
    }
    const uint64_t file_sz = (uint64_t) st.st_size;
    if ((uint64_t) offset >= file_sz) {
        BL_LOGW("fmod_bank_register_aeng_mmap: offset %zu >= file size %llu",
                offset, (unsigned long long) file_sz);
        close(fd);
        return false;
    }
    const uint64_t avail = file_sz - (uint64_t) offset;
    const size_t aeng_size = (length > 0u) ? length : (size_t) avail;
    if ((uint64_t) aeng_size > avail || aeng_size < 24u || aeng_size > MAX_BANK_BYTES) {
        BL_LOGW("fmod_bank_register_aeng_mmap: invalid slice off=%zu len=%zu avail=%llu",
                offset, aeng_size, (unsigned long long) avail);
        close(fd);
        return false;
    }

    long ps = sysconf(_SC_PAGESIZE);
    size_t page_sz = (ps > 0) ? (size_t) ps : 4096u;
    size_t delta = offset & (page_sz - 1u);
    off_t aligned_off = (off_t) (offset - delta);
    size_t map_len = delta + aeng_size;

    void *base = mmap(NULL, map_len, PROT_READ, MAP_PRIVATE, fd, aligned_off);
    close(fd);
    if (base == MAP_FAILED) {
        BL_LOGW("fmod_bank_register_aeng_mmap: mmap(%s) failed errno=%d", path, errno);
        return false;
    }

    const uint8_t *blob = (const uint8_t *) base + delta;
    aeng_header_info_t hdr = {0};
    aeng_pu_meta_t local_meta[32];
    aeng_entry_t *entries = NULL;
    if (!parse_aeng_table(blob, aeng_size, &hdr, local_meta, &entries)) {
        munmap(base, map_len);
        return false;
    }

    commit_aeng_backing((uint8_t *) blob, aeng_size, base, map_len, &hdr, local_meta, entries);
    BL_LOGI("fmod_bank_register_aeng_mmap: mapped v%u %u PUs / %u stems (%zu bytes @ off=%zu)",
            hdr.version, hdr.num_pu, hdr.num_entries, aeng_size, offset);
    return true;
}

static void insert_sorted_band(f1_stem_t *arr, int *count, int cap, const f1_stem_t *stem) {
    if (*count >= cap) {
        f1_stem_t tmp = *stem;
        f1_stem_free(&tmp);
        return;
    }
    float key = (stem->rpm_max > stem->rpm_min) ? stem->rpm_min : stem->root_val;
    int pos = *count;
    while (pos > 0) {
        float prev_key = (arr[pos - 1].rpm_max > arr[pos - 1].rpm_min) ? arr[pos - 1].rpm_min : arr[pos - 1].root_val;
        if (prev_key < key || (fabsf(prev_key - key) < 1e-3f && arr[pos - 1].root_val <= stem->root_val)) break;
        arr[pos] = arr[pos - 1];
        pos--;
    }
    arr[pos] = *stem;
    (*count)++;
}

static bool decode_pcm16_48k(const uint8_t *payload, size_t len,
                             float **out_l, float **out_r, int *out_frames) {
    if (!payload || len < 6 || payload[0] != 'P' || payload[1] != 'C' || payload[2] != 'M') {
        return false;
    }
    int channels = 0;
    if (payload[3] == '1') channels = 1;
    else if (payload[3] == '2') channels = 2;
    else return false;

    const size_t data_bytes = len - 4u;
    const size_t frame_bytes = (size_t) channels * 2u;
    if (data_bytes < frame_bytes || (data_bytes % frame_bytes) != 0u) return false;

    const size_t n_frames_sz = data_bytes / frame_bytes;
    if (n_frames_sz == 0u || n_frames_sz > (size_t) MAX_DECODED_SAMPLES_PER_STEM) return false;
    const int n_frames = (int) n_frames_sz;

    float *l = (float *) malloc((size_t) n_frames * sizeof(float));
    if (!l) return false;
    float *r = (channels == 2) ? (float *) malloc((size_t) n_frames * sizeof(float)) : NULL;
    if (channels == 2 && !r) {
        free(l);
        return false;
    }

    const float inv_s16 = 1.0f / 32768.0f;
    const uint8_t *p = payload + 4u;
    if (channels == 1) {
        for (int i = 0; i < n_frames; i++) {
            int16_t s = (int16_t) rd_u16(p + (size_t) i * 2u);
            l[i] = (float) s * inv_s16;
        }
    } else {
        for (int i = 0; i < n_frames; i++) {
            const size_t off = (size_t) i * 4u;
            int16_t sl = (int16_t) rd_u16(p + off);
            int16_t sr = (int16_t) rd_u16(p + off + 2u);
            l[i] = (float) sl * inv_s16;
            r[i] = (float) sr * inv_s16;
        }
    }

    *out_l = l;
    *out_r = r;
    *out_frames = n_frames;
    return true;
}

static bool decode_stem_payload_48k(const uint8_t *payload, size_t len,
                                    float **out_l, float **out_r, int *out_frames) {
    if (!payload || len < 4) return false;
    if (payload[0] == 'P' && payload[1] == 'C' && payload[2] == 'M' &&
        (payload[3] == '1' || payload[3] == '2')) {
        return decode_pcm16_48k(payload, len, out_l, out_r, out_frames);
    }
    return decode_ogg_vorbis_48k(payload, len, out_l, out_r, out_frames);
}

f1_voice_bank_t *fmod_bank_decode_aeng_pu(int pu_id) {
    pthread_mutex_lock(&g_loader_lock);
    if (!g_aeng_blob || !g_aeng_entries || pu_id < 0 || (uint32_t) pu_id >= g_aeng_pu_count) {
        pthread_mutex_unlock(&g_loader_lock);
        return NULL;
    }
    uint32_t match_idx[256];
    uint32_t match_n = 0;
    for (uint32_t i = 0; i < g_aeng_entry_count && match_n < 256; i++) {
        if (g_aeng_entries[i].pu_id == (uint8_t) pu_id || g_aeng_entries[i].pu_id == 255u) {
            match_idx[match_n++] = i;
        }
    }
    const uint8_t *blob = g_aeng_blob;
    const aeng_entry_t *entries = g_aeng_entries;
    const uint32_t aeng_ver = g_aeng_version;
    aeng_pu_meta_t meta;
    if ((uint32_t) pu_id < g_aeng_pu_meta_count) {
        meta = g_aeng_pu_meta[pu_id];
    } else {
        init_default_pu_meta(&meta);
    }
    pthread_mutex_unlock(&g_loader_lock);

    if (match_n == 0) return NULL;
    f1_voice_bank_t *bank = (f1_voice_bank_t *) calloc(1, sizeof(f1_voice_bank_t));
    if (!bank) return NULL;

    bank->source_kind = (aeng_ver == AENG_V3_VERSION) ? F1_BANK_SRC_AENG_V3 : F1_BANK_SRC_AENG_V2;
    bank->key_id = pu_id;
    bank->mod_idle_rpm = meta.mod_idle_rpm;
    bank->mod_shift_rpm = meta.mod_shift_rpm;
    bank->mod_limit_rpm = meta.mod_limit_rpm;
    bank->limiter_trigger_rpm = meta.limiter_trigger_rpm;
    bank->on_thr_knee = meta.on_thr_knee;
    bank->head_gain = (meta.head_gain > 0.05f) ? meta.head_gain : 1.0f;
    snprintf(bank->label, sizeof(bank->label), "AENG_PU_%d", pu_id);

    for (uint32_t m = 0; m < match_n; m++) {
        const aeng_entry_t *e = &entries[match_idx[m]];
        int n_frames = 0;
        float *pcm_l = NULL;
        float *pcm_r = NULL;
        if (!decode_stem_payload_48k(blob + e->offset, e->size, &pcm_l, &pcm_r, &n_frames)) {
            continue;
        }

        f1_stem_t stem = {0};
        bool ok = f1_stem_alloc_from_planar(
            &stem, pcm_l, pcm_r, n_frames, (uint32_t) e->flags,
            e->root_val, e->gain_scale,
            e->rpm_min, e->rpm_fade_in, e->rpm_fade_out, e->rpm_max);
        free(pcm_l);
        free(pcm_r);
        if (!ok) continue;

        switch (e->role) {
            case F1_ROLE_ENGINE_ON:
                if (e->view == F1_VIEW_INT) {
                    insert_sorted_band(bank->int_on, &bank->int_on_count, F1_MAX_ENGINE_BANDS, &stem);
                } else {
                    insert_sorted_band(bank->ext_on, &bank->ext_on_count, F1_MAX_ENGINE_BANDS, &stem);
                }
                break;
            case F1_ROLE_ENGINE_OFF:
                if (e->view == F1_VIEW_INT) {
                    insert_sorted_band(bank->int_off, &bank->int_off_count, F1_MAX_ENGINE_BANDS, &stem);
                } else {
                    insert_sorted_band(bank->ext_off, &bank->ext_off_count, F1_MAX_ENGINE_BANDS, &stem);
                }
                break;
            case F1_ROLE_TRANSMISSION:
                if (bank->trans_count < F1_MAX_AUX_BANDS) {
                    bank->trans[bank->trans_count++] = stem;
                } else {
                    f1_stem_free(&stem);
                }
                break;
            case F1_ROLE_TURBO:
                f1_stem_free(&bank->turbo);
                bank->turbo = stem;
                break;
            case F1_ROLE_BOV:
                f1_stem_free(&bank->bov);
                bank->bov = stem;
                break;
            case F1_ROLE_MGUK:
                f1_stem_free(&bank->mguk);
                bank->mguk = stem;
                break;
            case F1_ROLE_LIMITER:
                f1_stem_free(&bank->limiter);
                bank->limiter = stem;
                break;
            case F1_ROLE_GEAR_UP:
                if (bank->gear_up_count < F1_MAX_ONESHOTS) bank->gear_up[bank->gear_up_count++] = stem;
                else f1_stem_free(&stem);
                break;
            case F1_ROLE_GEAR_DOWN:
                if (bank->gear_down_count < F1_MAX_ONESHOTS) bank->gear_down[bank->gear_down_count++] = stem;
                else f1_stem_free(&stem);
                break;
            case F1_ROLE_BACKFIRE:
                if (bank->backfire_count < F1_MAX_ONESHOTS) bank->backfire[bank->backfire_count++] = stem;
                else f1_stem_free(&stem);
                break;
            default:
                f1_stem_free(&stem);
                break;
        }
    }

    bank->has_separate_int = (bank->int_on_count >= 2);
    bank->has_native_aux = (bank->trans_count > 0 || bank->turbo.frames > 0 || bank->gear_up_count > 0);
    bank->valid = (bank->ext_on_count >= 2 || bank->int_on_count >= 2);
    if (!bank->valid) {
        fmod_bank_free(bank);
        return NULL;
    }
    BL_LOGI("fmod_bank_decode_aeng_pu: decoded PU=%d ext_on=%d ext_off=%d int_on=%d int_off=%d ups=%d downs=%d pops=%d",
            pu_id, bank->ext_on_count, bank->ext_off_count, bank->int_on_count, bank->int_off_count,
            bank->gear_up_count, bank->gear_down_count, bank->backfire_count);
    return bank;
}

// ── Vorbis Setup Header Parser (modes blockflag extractor per Vorbis I spec 4.2.4) ──
typedef struct {
    const uint8_t *data;
    size_t bytes;
    size_t bitpos;
} lsb_bits_t;

static inline uint32_t bits_read(lsb_bits_t *b, int n) {
    uint32_t v = 0;
    for (int i = 0; i < n; i++) {
        size_t p = b->bitpos + (size_t) i;
        if ((p >> 3) >= b->bytes) {
            b->bitpos = b->bytes * 8 + 1;
            return 0;
        }
        if ((b->data[p >> 3] >> (p & 7u)) & 1u) v |= (1u << i);
    }
    b->bitpos += (size_t) n;
    return v;
}

static inline int bits_ok(const lsb_bits_t *b) {
    return b->bitpos <= b->bytes * 8;
}

static int ilog_u32(uint32_t v) {
    int r = 0;
    while (v) { v >>= 1; r++; }
    return r;
}

static int vorbis_parse_modes(const uint8_t *setup, size_t setup_len, int channels, uint8_t *out_modes, int max_modes) {
    if (!setup || setup_len < 16 || setup[0] != 5 || memcmp(setup + 1, "vorbis", 6) != 0) return -1;
    lsb_bits_t b = { setup, setup_len, 7u * 8u };

    int cb_count = (int) bits_read(&b, 8) + 1;
    for (int c = 0; c < cb_count; c++) {
        if (bits_read(&b, 24) != 0x564342u) return -1;
        uint32_t dims = bits_read(&b, 16);
        uint32_t entries = bits_read(&b, 24);
        if (!bits_ok(&b)) return -1;
        if (bits_read(&b, 1)) {
            bits_read(&b, 5);
            uint32_t done = 0;
            int guard = 0;
            while (done < entries && guard < 64 && bits_ok(&b)) {
                int bl = ilog_u32(entries - done);
                uint32_t run = bits_read(&b, bl);
                done += run;
                guard++;
            }
            if (done != entries) return -1;
        } else {
            uint32_t sparse = bits_read(&b, 1);
            for (uint32_t e = 0; e < entries; e++) {
                if (!sparse || bits_read(&b, 1)) bits_read(&b, 5);
            }
        }
        uint32_t lookup = bits_read(&b, 4);
        if (lookup == 1 || lookup == 2) {
            bits_read(&b, 32);
            bits_read(&b, 32);
            uint32_t vbits = bits_read(&b, 4) + 1;
            bits_read(&b, 1);
            uint32_t nvals = 0;
            if (lookup == 1) {
                uint32_t n = 0;
                double root = pow((double) entries, 1.0 / (double) (dims ? dims : 1));
                n = (uint32_t) root;
                // Safe integer bound check without float overflow
                while (1) {
                    uint64_t p = 1;
                    uint32_t nxt = n + 1;
                    for (uint32_t d = 0; d < dims && p <= entries; d++) p *= nxt;
                    if (p <= entries) n = nxt;
                    else break;
                }
                while (n > 0) {
                    uint64_t p = 1;
                    for (uint32_t d = 0; d < dims && p <= entries; d++) p *= n;
                    if (p > entries) n--;
                    else break;
                }
                nvals = n;
            } else {
                nvals = entries * dims;
            }
            b.bitpos += (size_t) nvals * vbits;
        } else if (lookup != 0) {
            return -1;
        }
        if (!bits_ok(&b)) return -1;
    }

    int time_count = (int) bits_read(&b, 6) + 1;
    b.bitpos += (size_t) time_count * 16u;

    int floor_count = (int) bits_read(&b, 6) + 1;
    for (int f = 0; f < floor_count; f++) {
        uint32_t ftype = bits_read(&b, 16);
        if (ftype == 0) {
            b.bitpos += 54u;
            int books = (int) bits_read(&b, 4) + 1;
            b.bitpos += (size_t) books * 8u;
        } else if (ftype == 1) {
            int parts = (int) bits_read(&b, 5);
            uint32_t classes[32] = {0};
            uint32_t max_c = 0;
            for (int p = 0; p < parts && p < 32; p++) {
                classes[p] = bits_read(&b, 4);
                if (classes[p] >= max_c) max_c = classes[p] + 1;
            }
            uint32_t dims_of[16] = {0};
            for (uint32_t c = 0; c < max_c && c < 16; c++) {
                dims_of[c] = bits_read(&b, 3) + 1;
                uint32_t sub = bits_read(&b, 2);
                if (sub) bits_read(&b, 8);
                b.bitpos += (8u << sub);
            }
            bits_read(&b, 2);
            uint32_t rbits = bits_read(&b, 4);
            for (int p = 0; p < parts && p < 32; p++) {
                b.bitpos += (size_t) rbits * dims_of[classes[p] & 15u];
            }
        } else {
            return -1;
        }
        if (!bits_ok(&b)) return -1;
    }

    int res_count = (int) bits_read(&b, 6) + 1;
    for (int r = 0; r < res_count; r++) {
        if (bits_read(&b, 16) > 2) return -1;
        b.bitpos += 72u;
        int n_cls = (int) bits_read(&b, 6) + 1;
        bits_read(&b, 8);
        int cascades[64] = {0};
        for (int c = 0; c < n_cls && c < 64; c++) {
            int low = (int) bits_read(&b, 3);
            int hi = bits_read(&b, 1) ? (int) bits_read(&b, 5) : 0;
            cascades[c] = hi * 8 + low;
        }
        for (int c = 0; c < n_cls && c < 64; c++) {
            for (int k = 0; k < 8; k++) {
                if ((cascades[c] >> k) & 1) bits_read(&b, 8);
            }
        }
        if (!bits_ok(&b)) return -1;
    }

    int ch_bits = ilog_u32((uint32_t) (channels > 1 ? (channels - 1) : 0));
    int map_count = (int) bits_read(&b, 6) + 1;
    for (int m = 0; m < map_count; m++) {
        if (bits_read(&b, 16) != 0) return -1;
        int submaps = bits_read(&b, 1) ? ((int) bits_read(&b, 4) + 1) : 1;
        if (bits_read(&b, 1)) {
            int steps = (int) bits_read(&b, 8) + 1;
            b.bitpos += (size_t) steps * 2u * (size_t) ch_bits;
        }
        if (bits_read(&b, 2) != 0) return -1;
        if (submaps > 1) b.bitpos += (size_t) channels * 4u;
        b.bitpos += (size_t) submaps * 24u;
        if (!bits_ok(&b)) return -1;
    }

    int mode_count = (int) bits_read(&b, 6) + 1;
    if (mode_count > max_modes) mode_count = max_modes;
    for (int i = 0; i < mode_count; i++) {
        out_modes[i] = (uint8_t) bits_read(&b, 1);
        b.bitpos += 40u;
    }
    if (!bits_ok(&b) || bits_read(&b, 1) == 0) return -1;
    return mode_count;
}

// ── Reconstruct Full In-Memory Ogg Vorbis from FSB5 Stream & Decode ──
typedef struct {
    uint8_t *buf;
    size_t len;
    size_t cap;
} mem_vec_t;

static bool vec_append(mem_vec_t *v, const void *data, size_t n) {
    if (n == 0) return true;
    if (v->len + n > v->cap) {
        size_t ncap = v->cap ? v->cap * 2 : 4096;
        while (ncap < v->len + n) ncap *= 2;
        uint8_t *g = (uint8_t *) realloc(v->buf, ncap);
        if (!g) return false;
        v->buf = g;
        v->cap = ncap;
    }
    memcpy(v->buf + v->len, data, n);
    v->len += n;
    return true;
}

static bool emit_ogg_page(mem_vec_t *out, const uint8_t *lacing, uint8_t nseg,
                          const uint8_t *body, size_t body_len,
                          int64_t granule, uint32_t seq, uint8_t flags) {
    uint8_t hdr[27 + 255];
    memcpy(hdr, "OggS", 4);
    hdr[4] = 0; // version
    hdr[5] = flags;
    wr_u64(hdr + 6, (uint64_t) granule);
    wr_u32(hdr + 14, 1u); // serialno
    wr_u32(hdr + 18, seq);
    wr_u32(hdr + 22, 0u); // crc placeholder
    hdr[26] = nseg;
    if (nseg > 0) memcpy(hdr + 27, lacing, nseg);

    size_t hdr_len = 27u + (size_t) nseg;
    size_t start = out->len;
    if (!vec_append(out, hdr, hdr_len) || !vec_append(out, body, body_len)) return false;
    uint32_t crc = ogg_crc32(out->buf + start, hdr_len + body_len);
    wr_u32(out->buf + start + 22, crc);
    return true;
}

static bool reconstruct_fsb5_ogg(const uint8_t *stream_data, size_t stream_len,
                                 int channels, int rate, uint32_t total_samples,
                                 uint32_t setup_crc32, mem_vec_t *out_ogg) {
    out_ogg->buf = NULL;
    out_ogg->len = 0;
    out_ogg->cap = 0;
    const vorbis_setup_entry_t *setup = find_vorbis_setup(setup_crc32);
    if (!setup) {
        BL_LOGW("FSB5 Vorbis setup missing for CRC32=0x%08X", setup_crc32);
        return false;
    }
    uint8_t modes[64] = {0};
    int mode_count = vorbis_parse_modes(setup->setup, setup->setup_len, channels, modes, 64);
    if (mode_count <= 0) return false;
    int mode_bits = ilog_u32((uint32_t) (mode_count - 1));
    int mode_mask = (1 << mode_bits) - 1;
    const int bs_short = 256;
    const int bs_long = 2048;

    // 1. Identification + Comment + Setup packets
    uint8_t ident[30];
    ident[0] = 1;
    memcpy(ident + 1, "vorbis", 6);
    wr_u32(ident + 7, 0u);
    ident[11] = (uint8_t) channels;
    wr_u32(ident + 12, (uint32_t) rate);
    wr_u32(ident + 16, 0u);
    wr_u32(ident + 20, 0u);
    wr_u32(ident + 24, 0u);
    ident[28] = 0xB8; // 8 (short=256) | 11<<4 (long=2048)
    ident[29] = 1;

    static const uint8_t comment[16] = {
        3, 'v','o','r','b','i','s',
        0,0,0,0, // empty vendor
        0,0,0,0, // 0 comments
        1        // framing
    };

    mem_vec_t ogg = {0};
    uint32_t seq = 0;

    uint8_t lac0 = 30;
    if (!emit_ogg_page(&ogg, &lac0, 1, ident, 30, 0, seq++, 0x02)) { free(ogg.buf); return false; }

    // Page 1: comment + setup
    mem_vec_t body1 = {0};
    uint8_t lac1[255];
    uint8_t nseg1 = 0;
    lac1[nseg1++] = (uint8_t) sizeof(comment);
    vec_append(&body1, comment, sizeof(comment));
    uint32_t rem = setup->setup_len;
    while (rem >= 255 && nseg1 < 254) {
        lac1[nseg1++] = 255;
        rem -= 255;
    }
    lac1[nseg1++] = (uint8_t) rem;
    vec_append(&body1, setup->setup, setup->setup_len);
    emit_ogg_page(&ogg, lac1, nseg1, body1.buf, body1.len, 0, seq++, 0x00);
    free(body1.buf);

    // Collect packet slices & compute granules
    typedef struct { uint32_t off; uint16_t sz; int64_t gran; } pkt_ref_t;
    size_t max_pkts = stream_len / 4u + 8u;
    pkt_ref_t *pkts = (pkt_ref_t *) malloc(max_pkts * sizeof(pkt_ref_t));
    if (!pkts) { free(ogg.buf); return false; }

    size_t pos = 0, np = 0;
    int64_t granule = 0;
    int prev_bs = 0;
    while (pos + 2 <= stream_len && np < max_pkts) {
        uint16_t sz = rd_u16(stream_data + pos);
        pos += 2;
        if (sz == 0 || pos + sz > stream_len) break;
        const uint8_t *pkt = stream_data + pos;
        int m_idx = (pkt[0] >> 1) & mode_mask;
        if ((pkt[0] & 1u) || m_idx >= mode_count) break;
        int bs = modes[m_idx] ? bs_long : bs_short;
        granule = prev_bs ? (granule + (bs + prev_bs) / 4) : 0;
        prev_bs = bs;
        pkts[np].off = (uint32_t) pos;
        pkts[np].sz = sz;
        pkts[np].gran = granule;
        np++;
        pos += sz;
    }
    if (np == 0) {
        free(pkts);
        free(ogg.buf);
        return false;
    }
    if (total_samples > 0 && (int64_t) total_samples < pkts[np - 1].gran) {
        pkts[np - 1].gran = (int64_t) total_samples;
    }

    uint8_t lac[255];
    uint8_t nseg = 0;
    mem_vec_t pbody = {0};
    int64_t last_gran = -1;
    uint8_t cont = 0;
    for (size_t i = 0; i < np; i++) {
        uint16_t sz = pkts[i].sz;
        const uint8_t *p = stream_data + pkts[i].off;
        uint8_t need_segs = (uint8_t) (sz / 255 + 1);
        if (nseg > 0 && ((int) nseg + need_segs > 255 || pbody.len + sz > 8192)) {
            emit_ogg_page(&ogg, lac, nseg, pbody.buf, pbody.len, last_gran, seq++, cont);
            nseg = 0;
            pbody.len = 0;
            cont = 0;
        }
        uint16_t r_sz = sz;
        size_t r_off = 0;
        while (r_sz >= 255) {
            if (nseg == 255) {
                emit_ogg_page(&ogg, lac, nseg, pbody.buf, pbody.len, -1, seq++, cont);
                nseg = 0;
                pbody.len = 0;
                cont = 1;
            }
            lac[nseg++] = 255;
            vec_append(&pbody, p + r_off, 255);
            r_off += 255;
            r_sz -= 255;
        }
        lac[nseg++] = (uint8_t) r_sz;
        vec_append(&pbody, p + r_off, r_sz);
        last_gran = pkts[i].gran;
    }
    emit_ogg_page(&ogg, lac, nseg, pbody.buf, pbody.len, last_gran, seq++, cont | 0x04);
    free(pbody.buf);
    free(pkts);
    *out_ogg = ogg;
    return true;
}

int16_t *fmod_decode_fsb5_vorbis_i16_48k(const uint8_t *stream_data, size_t stream_len,
                                         int channels, int rate, uint32_t total_samples,
                                         uint32_t setup_crc32, bool is_loop,
                                         bool downmix_mono, float mix_l, float mix_r,
                                         int *out_frames, int *out_channels) {
    if (out_frames) *out_frames = 0;
    if (out_channels) *out_channels = 0;
    mem_vec_t ogg = {0};
    if (!reconstruct_fsb5_ogg(stream_data, stream_len, channels, rate, total_samples, setup_crc32, &ogg)) {
        return NULL;
    }
    int16_t *res = fmod_decode_ogg_vorbis_i16_48k(ogg.buf, ogg.len, is_loop,
                                                   downmix_mono, mix_l, mix_r,
                                                   out_frames, out_channels);
    free(ogg.buf);
    return res;
}

static float *decode_fsb5_vorbis_mono_48k(const uint8_t *stream_data, size_t stream_len,
                                          int channels, int rate, uint32_t total_samples,
                                          uint32_t setup_crc32, int *out_frames) {
    mem_vec_t ogg = {0};
    if (!reconstruct_fsb5_ogg(stream_data, stream_len, channels, rate, total_samples, setup_crc32, &ogg)) {
        return NULL;
    }
    float *res = decode_ogg_vorbis_mono_48k(ogg.buf, ogg.len, out_frames);
    free(ogg.buf);
    return res;
}

// ── FMOD FADPCM (codec 16) Block Decoder ──
static const int64_t FADPCM_COEFS[7][2] = {
    {0, 0}, {60, 0}, {122, 60}, {115, 52}, {98, 55}, {0, 0}, {0, 0}
};

static float *decode_fadpcm_mono_48k(const uint8_t *data, size_t data_len, int channels,
                                     int rate, uint32_t expected_samples, int *out_frames) {
    if (channels < 1 || channels > 8 || data_len < 140) return NULL;
    size_t n_blocks = data_len / 140u;
    n_blocks -= n_blocks % (size_t) channels;
    if (n_blocks == 0) return NULL;

    size_t frames_per_ch = (n_blocks / (size_t) channels) * 256u;
    if (expected_samples > 0 && expected_samples < frames_per_ch) {
        frames_per_ch = (size_t) expected_samples;
    }
    if (frames_per_ch > MAX_DECODED_SAMPLES_PER_STEM) frames_per_ch = MAX_DECODED_SAMPLES_PER_STEM;

    float *mono = (float *) calloc(frames_per_ch, sizeof(float));
    if (!mono) return NULL;
    const float scale_inv = (1.0f / 32768.0f) / (float) channels;

    size_t ch_frames = n_blocks / (size_t) channels;
    for (size_t bf = 0; bf < ch_frames; bf++) {
        for (int c = 0; c < channels; c++) {
            const uint8_t *fr = data + (bf * (size_t) channels + (size_t) c) * 140u;
            uint32_t coefs = rd_u32(fr);
            uint32_t shifts = rd_u32(fr + 4);
            int64_t h1 = (int16_t) rd_u16(fr + 8);
            int64_t h2 = (int16_t) rd_u16(fr + 10);
            for (int g = 0; g < 8; g++) {
                uint32_t idx = ((coefs >> (4 * g)) & 0xFu) % 7u;
                int64_t c1 = FADPCM_COEFS[idx][0];
                int64_t c2 = FADPCM_COEFS[idx][1];
                uint32_t shift = 6u + ((shifts >> (4 * g)) & 0xFu);
                for (int j = 0; j < 4; j++) {
                    uint32_t w = rd_u32(fr + 12 + (size_t) (4 * g + j) * 4u);
                    for (int k = 0; k < 8; k++) {
                        int32_t nib = (int32_t) ((w >> (4 * k)) & 0xFu);
                        if (nib >= 8) nib -= 16;
                        int64_t s = (((int64_t) nib << shift) + h1 * c1 - h2 * c2) >> 6;
                        if (s > 32767) s = 32767;
                        else if (s < -32768) s = -32768;
                        h2 = h1;
                        h1 = s;
                        size_t out_i = bf * 256u + (size_t) (32 * g + 8 * j + k);
                        if (out_i < frames_per_ch) {
                            mono[out_i] += (float) s * scale_inv;
                        }
                    }
                }
            }
        }
    }

    if (rate == (int) BANK_SAMPLE_RATE) {
        *out_frames = (int) frames_per_ch;
        return mono;
    }
    float *res = resample_to_48k(mono, (int) frames_per_ch, rate, out_frames);
    free(mono);
    return res;
}

// ── PCM (modes 1..5) Decoder -> Mono 48 kHz ──
static float *decode_pcm_mono_48k(const uint8_t *data, size_t len, int mode, int channels,
                                  int rate, uint32_t expected_samples, int *out_frames) {
    if (channels < 1 || channels > 8) return NULL;
    int bps = 2;
    if (mode == 1) bps = 1;
    else if (mode == 2) bps = 2;
    else if (mode == 3) bps = 3;
    else if (mode == 4 || mode == 5) bps = 4;
    else return NULL;

    size_t frame_bytes = (size_t) bps * (size_t) channels;
    size_t frames = len / frame_bytes;
    if (expected_samples > 0 && expected_samples < frames) frames = expected_samples;
    if (frames < 16) return NULL;
    if (frames > MAX_DECODED_SAMPLES_PER_STEM) frames = MAX_DECODED_SAMPLES_PER_STEM;

    float *mono = (float *) malloc(frames * sizeof(float));
    if (!mono) return NULL;
    const float inv_ch = 1.0f / (float) channels;
    for (size_t i = 0; i < frames; i++) {
        float acc = 0.0f;
        for (int c = 0; c < channels; c++) {
            const uint8_t *p = data + (i * (size_t) channels + (size_t) c) * (size_t) bps;
            if (mode == 1) {
                acc += ((float) p[0] - 128.0f) * (1.0f / 128.0f);
            } else if (mode == 2) {
                int16_t s = (int16_t) rd_u16(p);
                acc += (float) s * (1.0f / 32768.0f);
            } else if (mode == 3) {
                int32_t s = (int32_t) ((uint32_t) p[0] | ((uint32_t) p[1] << 8) | ((uint32_t) p[2] << 16));
                if (s & 0x800000) s |= ~0xFFFFFF;
                acc += (float) s * (1.0f / 8388608.0f);
            } else if (mode == 4) {
                int32_t s = (int32_t) rd_u32(p);
                acc += (float) s * (1.0f / 2147483648.0f);
            } else {
                acc += rd_f32(p);
            }
        }
        mono[i] = acc * inv_ch;
    }
    if (rate == (int) BANK_SAMPLE_RATE) {
        *out_frames = (int) frames;
        return mono;
    }
    float *res = resample_to_48k(mono, (int) frames, rate, out_frames);
    free(mono);
    return res;
}

// ── Name & Acoustic Classifier for AC .bank Samples ──
static void str_tolower_copy(char *dst, size_t dst_sz, const char *src) {
    size_t i = 0;
    for (; i + 1 < dst_sz && src && src[i]; i++) {
        dst[i] = (char) tolower((unsigned char) src[i]);
    }
    dst[i] = '\0';
}

static bool has_kw(const char *lower, const char *kw) {
    return strstr(lower, kw) != NULL;
}

static float extract_rpm_from_name(const char *lower) {
    const char *p = lower;
    float best = 0.0f;
    while (*p) {
        if (isdigit((unsigned char) *p)) {
            char *end = NULL;
            long val = strtol(p, &end, 10);
            float f = (float) val;
            if (end && (*end == 'k' || *end == 'K')) {
                if (f >= 1.0f && f <= 20.0f) f *= 1000.0f;
            } else if (val >= 20 && val <= 190 && (end == lower + strlen(lower) || !isalnum((unsigned char) *end))) {
                // Check common shorthand like ext_on_85 (=8500)
                if (p > lower && (p[-1] == '_' || p[-1] == '-')) f *= 100.0f;
            }
            if (f >= 1200.0f && f <= 19500.0f) {
                best = f;
            }
            p = end ? end : (p + 1);
        } else {
            p++;
        }
    }
    return best;
}

static float compute_rms(const float *x, int n) {
    if (!x || n <= 0) return 0.0f;
    double s = 0.0;
    for (int i = 0; i < n; i++) s += (double) x[i] * (double) x[i];
    return (float) sqrt(s / (double) n);
}

static float compute_zcr_hz(const float *x, int n) {
    if (!x || n < 256) return 400.0f;
    int cross = 0;
    for (int i = 1; i < n; i++) {
        if ((x[i - 1] < 0.0f && x[i] >= 0.0f) || (x[i - 1] >= 0.0f && x[i] < 0.0f)) cross++;
    }
    return 0.5f * ((float) cross / ((float) n / BANK_SAMPLE_RATE));
}

static void normalize_stem_rms(float *pcm, int frames, float target_rms) {
    float r = compute_rms(pcm, frames);
    if (r < 1e-6f) return;
    float g = target_rms / r;
    if (g > 3.5f) g = 3.5f;
    for (int i = 0; i < frames; i++) {
        float v = pcm[i] * g;
        if (v > 0.92f) v = 0.92f;
        else if (v < -0.92f) v = -0.92f;
        pcm[i] = v;
    }
}

f1_voice_bank_t *fmod_bank_decode_ac_file(const uint8_t *bank_data, size_t bank_size,
                                           const char *guids_txt, size_t guids_len,
                                           const char *label) {
    (void) guids_txt;
    (void) guids_len;
    if (!bank_data || bank_size < 64 || bank_size > MAX_BANK_BYTES) return NULL;

    f1_voice_bank_t *bank = (f1_voice_bank_t *) calloc(1, sizeof(f1_voice_bank_t));
    if (!bank) return NULL;
    bank->source_kind = F1_BANK_SRC_AC_FMOD;
    bank->mod_idle_rpm = 4050.0f;
    bank->mod_shift_rpm = 12000.0f;
    bank->mod_limit_rpm = 12900.0f;
    bank->limiter_trigger_rpm = 12850.0f;
    bank->on_thr_knee = 0.35f;
    bank->head_gain = 1.0f;
    snprintf(bank->label, sizeof(bank->label), "AC:%s", label ? label : "custom.bank");

    static const uint32_t FREQ_TABLE[11] = {
        4000, 8000, 11000, 11025, 16000, 22050, 24000, 32000, 44100, 48000, 96000
    };

    typedef struct {
        float *pcm;
        int frames;
        char name[96];
        bool has_loop;
        float est_zcr;
        float rms_val;
    } raw_sub_t;
    raw_sub_t *subs = (raw_sub_t *) calloc(128, sizeof(raw_sub_t));
    int n_subs = 0;

    // Scan every FSB5 container inside .bank
    size_t pos = 0;
    while (pos + 64 <= bank_size && n_subs < 128) {
        if (memcmp(bank_data + pos, "FSB5", 4) != 0) {
            pos++;
            continue;
        }
        const uint8_t *fsb = bank_data + pos;
        size_t fsb_rem = bank_size - pos;
        uint32_t ver = rd_u32(fsb + 4);
        uint32_t n_samp = rd_u32(fsb + 8);
        uint32_t shdr_sz = rd_u32(fsb + 12);
        uint32_t name_sz = rd_u32(fsb + 16);
        uint32_t data_sz = rd_u32(fsb + 20);
        uint32_t mode = rd_u32(fsb + 24);
        size_t hdr_len = (ver == 0) ? 64u : ((ver == 1) ? 60u : 0u);
        if (hdr_len == 0 || n_samp == 0 || n_samp > 128 ||
            hdr_len + shdr_sz + name_sz + data_sz > fsb_rem) {
            pos += 4;
            continue;
        }

        const uint8_t *shdr = fsb + hdr_len;
        const uint8_t *names = shdr + shdr_sz;
        const uint8_t *data_base = names + name_sz;

        // Parse subsong headers
        typedef struct {
            uint64_t data_off;
            uint64_t data_end;
            uint32_t sample_cnt;
            int freq;
            int ch;
            uint32_t vorbis_crc;
            bool has_vorbis;
            bool has_loop;
        } sh_info_t;

        sh_info_t sh[128];
        memset(sh, 0, sizeof(sh));
        size_t sp = 0;
        for (uint32_t i = 0; i < n_samp && sp + 8 <= shdr_sz; i++) {
            uint64_t desc = rd_u64(shdr + sp);
            sp += 8;
            bool extra = (desc & 1u) != 0;
            uint32_t fidx = (uint32_t) ((desc >> 1) & 0xFu);
            sh[i].freq = (fidx <= 10u) ? (int) FREQ_TABLE[fidx] : 48000;
            sh[i].ch = ((desc >> 5) & 1u) ? 2 : 1;
            sh[i].data_off = ((desc >> 6) & 0xFFFFFFFuLL) << 4;
            sh[i].sample_cnt = (uint32_t) (desc >> 34);

            while (extra && sp + 4 <= shdr_sz) {
                uint32_t ck = rd_u32(shdr + sp);
                sp += 4;
                extra = (ck & 1u) != 0;
                uint32_t csz = (ck >> 1) & 0xFFFFFFu;
                uint32_t ctp = (ck >> 25) & 0x7Fu;
                if (sp + csz > shdr_sz) break;
                if (ctp == 0x01 && csz >= 1) {
                    sh[i].ch = shdr[sp];
                } else if (ctp == 0x02 && csz >= 4) {
                    sh[i].freq = (int) rd_u32(shdr + sp);
                } else if (ctp == 0x03 && csz >= 8) {
                    sh[i].has_loop = true;
                } else if (ctp == 0x0B && csz >= 4) {
                    sh[i].vorbis_crc = rd_u32(shdr + sp);
                    sh[i].has_vorbis = true;
                } else if (ctp == 0x0E && csz >= 4) {
                    uint32_t layers = rd_u32(shdr + sp);
                    if (layers > 0 && layers <= 8) sh[i].ch *= (int) layers;
                }
                sp += csz;
            }
        }
        for (uint32_t i = 0; i < n_samp; i++) {
            uint64_t nxt = data_sz;
            for (uint32_t j = i + 1; j < n_samp; j++) {
                if (sh[j].data_off > sh[i].data_off && sh[j].data_off < nxt) nxt = sh[j].data_off;
            }
            sh[i].data_end = nxt;
        }

        for (uint32_t i = 0; i < n_samp && n_subs < 128; i++) {
            if (sh[i].data_end <= sh[i].data_off || sh[i].data_end > data_sz) continue;
            const uint8_t *sbytes = data_base + sh[i].data_off;
            size_t slen = (size_t) (sh[i].data_end - sh[i].data_off);
            int n_frames = 0;
            float *pcm = NULL;
            if (mode == 15 && sh[i].has_vorbis) {
                pcm = decode_fsb5_vorbis_mono_48k(sbytes, slen, sh[i].ch, sh[i].freq, sh[i].sample_cnt, sh[i].vorbis_crc, &n_frames);
            } else if (mode == 16) {
                pcm = decode_fadpcm_mono_48k(sbytes, slen, sh[i].ch, sh[i].freq, sh[i].sample_cnt, &n_frames);
            } else if (mode >= 1 && mode <= 5) {
                pcm = decode_pcm_mono_48k(sbytes, slen, (int) mode, sh[i].ch, sh[i].freq, sh[i].sample_cnt, &n_frames);
            }
            if (!pcm || n_frames < 16) {
                free(pcm);
                continue;
            }
            if (name_sz >= n_samp * 4u) {
                uint32_t noff = rd_u32(names + (size_t) i * 4u);
                if (noff < name_sz) {
                    snprintf(subs[n_subs].name, sizeof(subs[n_subs].name), "%s", (const char *) (names + noff));
                }
            }
            subs[n_subs].pcm = pcm;
            subs[n_subs].frames = n_frames;
            subs[n_subs].has_loop = sh[i].has_loop;
            subs[n_subs].rms_val = compute_rms(pcm, n_frames);
            subs[n_subs].est_zcr = compute_zcr_hz(pcm, n_frames);
            n_subs++;
        }
        pos += hdr_len + shdr_sz + name_sz + data_sz;
    }

    if (n_subs == 0) {
        free(subs);
        fmod_bank_free(bank);
        return NULL;
    }

    // Track unassigned engine-like long loops for heuristic fallback
    int fallback_engine_idx[64];
    int fallback_n = 0;

    for (int i = 0; i < n_subs; i++) {
        char low[96];
        str_tolower_copy(low, sizeof(low), subs[i].name);
        float dur_s = (float) subs[i].frames / BANK_SAMPLE_RATE;

        // Ignore tyre/skid/wind/door/horn/bodywork/tc/500_backfire/second_phase noise from engine slots
        if (has_kw(low, "skid") || has_kw(low, "wind") || has_kw(low, "surface") ||
            has_kw(low, "wheel") || has_kw(low, "tyre") || has_kw(low, "tire") ||
            has_kw(low, "door") || has_kw(low, "horn") || has_kw(low, "body") ||
            has_kw(low, "crash") || has_kw(low, "tc") || has_kw(low, "traction") ||
            has_kw(low, "music") || has_kw(low, "starter") || has_kw(low, "second_phase") ||
            has_kw(low, "missgear") || has_kw(low, "500_")) {
            free(subs[i].pcm);
            subs[i].pcm = NULL;
            continue;
        }

        if (has_kw(low, "bov") || has_kw(low, "blow") || has_kw(low, "waste") || has_kw(low, "flutter")) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.055f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 1.0f, 1.0f, dur_s > 0.7f)) {
                f1_stem_free(&bank->bov);
                bank->bov = st;
            }
            free(subs[i].pcm);
            continue;
        }
        if (has_kw(low, "turbo") || has_kw(low, "spool") || has_kw(low, "boost")) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.065f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 1.0f, 1.0f, true)) {
                f1_stem_free(&bank->turbo);
                bank->turbo = st;
            }
            free(subs[i].pcm);
            continue;
        }
        if (has_kw(low, "mguk") || has_kw(low, "ers") || has_kw(low, "electric") || has_kw(low, "hybrid")) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.080f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 1.0f, 1.0f, true)) {
                f1_stem_free(&bank->mguk);
                bank->mguk = st;
            }
            free(subs[i].pcm);
            continue;
        }
        if (has_kw(low, "trans") || has_kw(low, "gearbox") || has_kw(low, "whine") || has_kw(low, "tranny")) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.120f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 72.0f, 1.0f, true)) {
                if (bank->trans_count < F1_MAX_AUX_BANDS) bank->trans[bank->trans_count++] = st;
                else f1_stem_free(&st);
            }
            free(subs[i].pcm);
            continue;
        }
        if (has_kw(low, "backfire") || has_kw(low, "pop") || has_kw(low, "crackle") || has_kw(low, "bang")) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.032f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 1.0f, 1.0f, false)) {
                if (bank->backfire_count < F1_MAX_ONESHOTS) bank->backfire[bank->backfire_count++] = st;
                else f1_stem_free(&st);
            }
            free(subs[i].pcm);
            continue;
        }
        if (has_kw(low, "limiter") || has_kw(low, "revlimit") || has_kw(low, "redline") || has_kw(low, "cut")) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.155f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 12650.0f, 1.0f, dur_s > 0.35f)) {
                f1_stem_free(&bank->limiter);
                bank->limiter = st;
            }
            free(subs[i].pcm);
            continue;
        }
        if (has_kw(low, "gear") || has_kw(low, "shift")) {
            bool is_down = has_kw(low, "down") || has_kw(low, "dn");
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.036f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 1.0f, 1.0f, false)) {
                if (is_down) {
                    if (bank->gear_down_count < F1_MAX_ONESHOTS) bank->gear_down[bank->gear_down_count++] = st;
                    else f1_stem_free(&st);
                } else {
                    if (bank->gear_up_count < F1_MAX_ONESHOTS) bank->gear_up[bank->gear_up_count++] = st;
                    else f1_stem_free(&st);
                }
            }
            free(subs[i].pcm);
            continue;
        }

        // Short unlabeled sample -> gentle one-shot actuator heuristic
        if (dur_s < 0.42f && !subs[i].has_loop && low[0] == '\0') {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, 0.032f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, 1.0f, 1.0f, false)) {
                if (subs[i].est_zcr < 350.0f && bank->backfire_count < F1_MAX_ONESHOTS) {
                    bank->backfire[bank->backfire_count++] = st;
                } else if (bank->gear_up_count < F1_MAX_ONESHOTS) {
                    bank->gear_up[bank->gear_up_count++] = st;
                } else {
                    f1_stem_free(&st);
                }
            }
            free(subs[i].pcm);
            continue;
        }

        // Named or generic engine band loop
        bool is_off = has_kw(low, "off") || has_kw(low, "decel") || has_kw(low, "coast") || has_kw(low, "overrun");
        bool is_on = has_kw(low, "on") || has_kw(low, "accel") || has_kw(low, "load") || has_kw(low, "power") || has_kw(low, "idle");
        bool is_int = has_kw(low, "int") || has_kw(low, "cockpit") || has_kw(low, "cabin") || has_kw(low, "onboard");
        float rpm_hint = extract_rpm_from_name(low);
        if (has_kw(low, "idle") && rpm_hint == 0.0f) rpm_hint = 4200.0f;

        if ((is_on || is_off) && rpm_hint >= 1200.0f) {
            f1_stem_t st = {0};
            normalize_stem_rms(subs[i].pcm, subs[i].frames, is_off ? 0.14f : 0.19f);
            if (f1_stem_alloc_from_pcm(&st, subs[i].pcm, subs[i].frames, rpm_hint, 1.0f, true)) {
                if (is_int) {
                    if (is_off) insert_sorted_band(bank->int_off, &bank->int_off_count, F1_MAX_ENGINE_BANDS, &st);
                    else insert_sorted_band(bank->int_on, &bank->int_on_count, F1_MAX_ENGINE_BANDS, &st);
                } else {
                    if (is_off) insert_sorted_band(bank->ext_off, &bank->ext_off_count, F1_MAX_ENGINE_BANDS, &st);
                    else insert_sorted_band(bank->ext_on, &bank->ext_on_count, F1_MAX_ENGINE_BANDS, &st);
                }
            }
            free(subs[i].pcm);
        } else if (dur_s >= 0.38f && fallback_n < 64) {
            fallback_engine_idx[fallback_n++] = i;
        } else {
            free(subs[i].pcm);
        }
    }

    // Fallback ordering for unnamed / un-RPM'd AC engine loops sorted by acoustic pitch estimate
    if (bank->ext_on_count < 2 && bank->int_on_count < 2 && fallback_n >= 2) {
        for (int a = 0; a < fallback_n; a++) {
            for (int b = a + 1; b < fallback_n; b++) {
                if (subs[fallback_engine_idx[a]].est_zcr > subs[fallback_engine_idx[b]].est_zcr) {
                    int tmp = fallback_engine_idx[a];
                    fallback_engine_idx[a] = fallback_engine_idx[b];
                    fallback_engine_idx[b] = tmp;
                }
            }
        }
        for (int idx = 0; idx < fallback_n && idx < F1_MAX_ENGINE_BANDS; idx++) {
            raw_sub_t *s = &subs[fallback_engine_idx[idx]];
            float frac = (fallback_n > 1) ? ((float) idx / (float) (fallback_n - 1)) : 0.5f;
            float rpm = 4800.0f + frac * (12600.0f - 4800.0f);
            normalize_stem_rms(s->pcm, s->frames, 0.185f);
            f1_stem_t st = {0};
            if (f1_stem_alloc_from_pcm(&st, s->pcm, s->frames, rpm, 1.0f, true)) {
                insert_sorted_band(bank->ext_on, &bank->ext_on_count, F1_MAX_ENGINE_BANDS, &st);
            }
            free(s->pcm);
            s->pcm = NULL;
        }
    } else {
        for (int idx = 0; idx < fallback_n; idx++) {
            free(subs[fallback_engine_idx[idx]].pcm);
        }
    }
    free(subs);

    bank->has_separate_int = (bank->int_on_count >= 2);
    bank->has_native_aux = (bank->trans_count > 0 || bank->turbo.frames > 0 || bank->gear_up_count > 0);
    bank->valid = (bank->ext_on_count >= 2 || bank->int_on_count >= 2);
    if (!bank->valid) {
        BL_LOGW("fmod_bank_decode_ac_file: no usable engine bands in %s", bank->label);
        fmod_bank_free(bank);
        return NULL;
    }

    BL_LOGI("fmod_bank_decode_ac_file: loaded %s ext(on=%d,off=%d) int(on=%d,off=%d) trans=%d up=%d dn=%d pop=%d",
            bank->label, bank->ext_on_count, bank->ext_off_count, bank->int_on_count, bank->int_off_count,
            bank->trans_count, bank->gear_up_count, bank->gear_down_count, bank->backfire_count);
    return bank;
}
