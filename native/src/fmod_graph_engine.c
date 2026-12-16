// ═══════════════════════════════════════════════════════════════════════════
// fmod_graph_engine.c — Compiled FMOD Studio Graph (AENG v4 / FGR4) Runtime
//
// Executes exact compiled FMOD Studio RIFF/FEV graphs exported into AENG v4:
//   - Ala Mobile speed-gear & compression telemetry calibrator (F1 25 & FA26)
//   - 200 Hz control block: SEEK limiters, rising-edge CMDI parameter triggers,
//     WAIT / MUIT conditions, ADSR envelopes, topological BUS gains & EQs
//   - Lock-free 48 kHz render with IEEE-754 double sample phase + Catmull-Rom
//     cubic interpolation over background-decoded LRU int16_t PCM buffers
// ═══════════════════════════════════════════════════════════════════════════
#include "fmod_graph_engine.h"
#include "fmod_bank_loader.h"

#ifdef FMOD_HOST_TEST
#include <stdio.h>
#define FG_LOGI(fmt, ...) fprintf(stderr, "[FGR4 I] " fmt "\n", ##__VA_ARGS__)
#define FG_LOGW(fmt, ...) fprintf(stderr, "[FGR4 W] " fmt "\n", ##__VA_ARGS__)
#define FG_LOGE(fmt, ...) fprintf(stderr, "[FGR4 E] " fmt "\n", ##__VA_ARGS__)
#else
#include "native_log.h"
#define FG_LOGI(...) NLOGI(__VA_ARGS__)
#define FG_LOGW(...) NLOGW(__VA_ARGS__)
#define FG_LOGE(...) NLOGE(__VA_ARGS__)
#endif

#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <time.h>
#ifndef FMOD_HOST_TEST
#include <sys/prctl.h>
#endif

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

#define FGR4_CTL_DT_S (1.0f / 200.0f)
#define FGR4_DECODE_WORKERS 2u
#define FGR4_REQ_RING_CAP 64u
#define FGR4_RETIRE_CAP 128u
#define FGR4_CACHE_UNUSED_TICKS 200u
#define FGR4_CACHE_GRACE_TICKS 2u
#define FGR4_EQ_TAIL_BLOCKS 4
#define FGR4_PREWARM_BUDGET_BYTES (FGR4_CACHE_MAX_BYTES - 16u * 1024u * 1024u)

// ── Inline math & LE helpers ──
static inline float fg_clampf(float v, float lo, float hi) {
    return (v < lo) ? lo : ((v > hi) ? hi : v);
}

static inline float fg_db_to_lin(float db) {
    if (db <= -79.0f) return 0.0f;
    if (db > 24.0f) db = 24.0f;
    return powf(10.0f, db * 0.05f);
}

static inline int16_t fg_rd_i16_unaligned(const void *p) {
    int16_t v;
    memcpy(&v, p, sizeof(v));
    return v;
}

static inline uint32_t fg_rd_u32(const uint8_t *p) {
    uint32_t v;
    memcpy(&v, p, sizeof(v));
    return v;
}

static inline uint64_t fg_rd_u64(const uint8_t *p) {
    uint64_t v;
    memcpy(&v, p, sizeof(v));
    return v;
}

// ── Background LRU Decode Cache ──
enum {
    CACHE_EMPTY = 0,
    CACHE_QUEUED = 1,
    CACHE_READY = 2,
    CACHE_FAILED = 3,
};

typedef struct {
    _Atomic(int16_t *) alloc_ptr; // NULL unless ready; valid audio frames start at alloc_ptr + channels
    _Atomic(int) frames;
    _Atomic(int) channels;
    _Atomic(uint32_t) last_used_tick;
    _Atomic(int) state;
    uint32_t byte_size;
    bool is_loop;
    bool downmix_mono;
    float mix_l;
    float mix_r;
} sub_cache_slot_t;

typedef struct {
    int16_t *ptr;
    uint32_t retire_tick;
} retired_buf_t;

// ── Dynamic EQ Bus Routing & Biquad Filter State ──
typedef struct {
    float b0, b1, b2, a1, a2;
    float z1_l, z2_l, z1_r, z2_r;
    float last_sr, last_freq, last_q, last_gain_db;
    bool last_valid;
    bool active;
} biquad_band_t;

typedef struct {
    uint32_t bus_idx;
    int32_t parent_eq_slot; // -1 -> master mix buffer
    biquad_band_t band1;
    biquad_band_t band2;
    int tail_blocks;
    bool touched;
    float buf[FGR4_CTL_BLOCK_FRAMES * 2];
} eq_bus_state_t;

// ── Active Polyphonic Voice State ──
typedef struct {
    bool active;
    bool releasing;
    bool loop;
    uint32_t wait_idx;
    int32_t muit_idx; // -1 if standalone WAIT
    uint32_t subsong_idx;
    uint32_t bus_idx;
    double phase;
    double phase_inc;
    float gain_cur;
    float gain_target;
    float env;
    float att_step;
    float rel_step;
    uint32_t loop_rem;
} fgr4_voice_t;

// ── Ala Mobile Telemetry Calibrator State ──
typedef struct {
    bool initialized;
    bool prev_gear_valid;
    int prev_f1_gear;
    float smooth_rpm;
    float env_rpm;
    float boost_state;
    float crest_timer_s;
    float crest_amp;
    float blip_timer_s;
    float blip_floor;
    bool downshift_pending;
    bool standstill_gear_pending;
} ala_cal_state_t;

// ── Main Engine Instance ──
struct fgr4_engine {
    int pu_id;
    float output_sr;
    fgr4_pu_toc_t toc;

    const uint8_t *blob;
    uint32_t blob_size;
    const fgr4_param_t *params;         uint32_t param_count;
    const fgr4_bus_t *buses;            uint32_t bus_count;
    const fgr4_curve_pt_t *curve_pts;   uint32_t curve_pt_count;
    const fgr4_ctrl_t *ctrls;           uint32_t ctrl_count;
    const fgr4_cond_t *conds;           uint32_t cond_count;
    const fgr4_cmd_t *cmds;             uint32_t cmd_count;
    const fgr4_wait_t *waits;           uint32_t wait_count;
    const fgr4_muit_t *muits;           uint32_t muit_count;
    const uint16_t *muit_children;      uint32_t muit_child_count;
    const fgr4_subsong_t *subsongs;     uint32_t subsong_count;

    // Runtime parameter state
    float *param_cur;
    float *param_target;
    bool *cmd_prev_met;
    bool *wait_prev_met;
    bool *muit_prev_met;
    bool *ctrl_is_dup;
    uint16_t *muit_rr;
    float *bus_eff_gain;
    int16_t *bus_eq_slot;     // self EQ slot (-1 if bus has no EQ)
    int16_t *bus_route_slot;  // nearest ancestor-or-self EQ slot (-1 -> master_buf)

    eq_bus_state_t *eq_states;
    uint32_t eq_count;

    fgr4_voice_t voices[FGR4_MAX_ACTIVE_VOICES];
    _Atomic(uint32_t) ctl_tick;
    int block_rem_frames;
    float dc_x1[2];
    float dc_y1[2];
    ala_cal_state_t cal;
    uint32_t rng_state;

    // Cache & async decoder workers
    sub_cache_slot_t *cache;
    pthread_mutex_t cache_mu;
    pthread_cond_t cache_cv;
    pthread_t decode_threads[FGR4_DECODE_WORKERS];
    uint32_t workers_started;
    bool stop_worker;
    _Atomic(bool) sync_decode;
    uint32_t req_stack[FGR4_REQ_RING_CAP];
    uint32_t req_top;
    uint32_t prewarm_cursor;
    uint32_t cache_bytes_used;
    uint32_t cached_subsong_count;
    retired_buf_t retired[FGR4_RETIRE_CAP];
    uint32_t retired_count;

    // Atomic diagnostic snapshot
    _Atomic(float) diag_rpm;
    _Atomic(float) diag_thr;
    _Atomic(int) diag_gear;
    _Atomic(int) diag_voices;
    _Atomic(int) diag_cached;
    _Atomic(uint32_t) diag_cache_bytes;
    _Atomic(float) diag_rms;
    _Atomic(float) diag_peak;
};

// ── Curve & Controller Evaluation ──
static float eval_curve(const fgr4_curve_pt_t *pts, uint32_t count, float x) {
    if (!pts || count == 0u) return 0.0f;
    if (count == 1u || x <= pts[0].x) return pts[0].y;
    if (x >= pts[count - 1u].x) return pts[count - 1u].y;

    uint32_t lo = 0u;
    uint32_t hi = count - 1u;
    if (count > 12u) {
        while (lo + 1u < hi) {
            uint32_t mid = lo + ((hi - lo) >> 1u);
            if (pts[mid].x <= x) lo = mid;
            else hi = mid;
        }
    } else {
        while (lo + 1u < hi && pts[lo + 1u].x <= x) {
            lo++;
        }
    }
    float x0 = pts[lo].x;
    float x1 = pts[lo + 1u].x;
    float span = x1 - x0;
    if (span <= 1e-9f) return pts[lo + 1u].y;
    float t = (x - x0) / span;
    return pts[lo].y + t * (pts[lo + 1u].y - pts[lo].y);
}

static bool eval_conds(const fgr4_engine_t *eng, uint32_t start, uint32_t count) {
    for (uint32_t i = 0u; i < count; i++) {
        const fgr4_cond_t *c = &eng->conds[start + i];
        uint32_t pidx = c->param_idx & FGR4_COND_PARAM_MASK;
        bool max_excl = (c->param_idx & FGR4_COND_MAX_EXCL) != 0u;
        float v = eng->param_cur[pidx];
        if (v < c->min_val) return false;
        if (max_excl ? (v >= c->max_val) : (v > c->max_val)) return false;
    }
    return true;
}

typedef struct {
    float vol_db;
    float fade;
    float pitch_oct2;
    float eq1_freq_oct;
    float eq1_gain_off;
    float eq2_freq_oct;
    float eq2_gain_off;
    bool has_eq1_freq;
    bool has_eq1_gain;
    bool has_eq2_freq;
    bool has_eq2_gain;
} ctrl_accum_t;

static void init_ctrl_accum(ctrl_accum_t *a) {
    memset(a, 0, sizeof(*a));
    a->fade = 1.0f;
}

static bool is_dup_bus_ctrl(const fgr4_engine_t *eng, uint32_t start, uint32_t i) {
    const fgr4_ctrl_t *ci = &eng->ctrls[start + i];
    for (uint32_t k = 0u; k < i; k++) {
        const fgr4_ctrl_t *ck = &eng->ctrls[start + k];
        if (ck->param_idx == ci->param_idx && ck->pid == ci->pid && ck->pt_count == ci->pt_count) {
            if (ci->pt_count == 0u) return true;
            const fgr4_curve_pt_t *pi = &eng->curve_pts[ci->pt_start];
            const fgr4_curve_pt_t *pk = &eng->curve_pts[ck->pt_start];
            if (fabsf(pi[0].y - pk[0].y) < 1e-5f &&
                fabsf(pi[ci->pt_count - 1u].y - pk[ck->pt_count - 1u].y) < 1e-5f) {
                return true;
            }
        }
    }
    return false;
}

static void accum_ctrls(const fgr4_engine_t *eng, uint32_t start, uint32_t count,
                        bool dedup, ctrl_accum_t *out) {
    for (uint32_t i = 0u; i < count; i++) {
        if (dedup && eng->ctrl_is_dup && eng->ctrl_is_dup[start + i]) continue;
        const fgr4_ctrl_t *c = &eng->ctrls[start + i];
        float x = eng->param_cur[c->param_idx];
        float y = eval_curve(eng->curve_pts + c->pt_start, c->pt_count, x);
        switch (c->pid) {
            case FGR4_PID_VOL_DB:
                out->vol_db += y;
                break;
            case FGR4_PID_PITCH_OCT2:
                out->pitch_oct2 += y;
                break;
            case FGR4_PID_FADE_LIN:
                out->fade *= fg_clampf(y, 0.0f, 1.5f);
                break;
            case FGR4_PID_EQ_FREQ_OCT:
                out->eq1_freq_oct = out->has_eq1_freq ? fmaxf(out->eq1_freq_oct, y) : y;
                out->has_eq1_freq = true;
                break;
            case FGR4_PID_EQ_GAIN_DB:
                out->eq1_gain_off += (y - 1.0f);
                out->has_eq1_gain = true;
                break;
            case FGR4_PID_EQ2_FREQ_OCT:
                out->eq2_freq_oct = out->has_eq2_freq ? fmaxf(out->eq2_freq_oct, y) : y;
                out->has_eq2_freq = true;
                break;
            case FGR4_PID_EQ2_GAIN_DB:
                out->eq2_gain_off += (y - 1.0f);
                out->has_eq2_gain = true;
                break;
            default:
                break;
        }
    }
}

// ── Rbj Biquad Coefficient Designer & Processor ──
static void design_biquad(biquad_band_t *b, float sr, float freq_hz, float q, float gain_db) {
    if (fabsf(gain_db) < 0.05f || freq_hz < 18.0f) {
        b->active = false;
        b->last_valid = true;
        b->last_sr = sr;
        b->last_freq = freq_hz;
        b->last_q = q;
        b->last_gain_db = gain_db;
        return;
    }
    freq_hz = fg_clampf(freq_hz, 20.0f, sr * 0.45f);
    q = fg_clampf(q, 0.35f, 8.0f);
    gain_db = fg_clampf(gain_db, -24.0f, 18.0f);
    if (b->last_valid && b->active &&
        fabsf(sr - b->last_sr) < 1.0f &&
        fabsf(freq_hz - b->last_freq) < 0.5f &&
        fabsf(q - b->last_q) < 0.01f &&
        fabsf(gain_db - b->last_gain_db) < 0.02f) {
        return;
    }
    b->last_sr = sr;
    b->last_freq = freq_hz;
    b->last_q = q;
    b->last_gain_db = gain_db;
    b->last_valid = true;

    const float w0 = 2.0f * (float) M_PI * (freq_hz / sr);
    const float cosw = cosf(w0);
    const float sinw = sinf(w0);
    const float A = powf(10.0f, gain_db * 0.025f);
    float b0, b1, b2, a0, a1, a2;

    if (q <= 0.85f) {
        // High-shelf filter
        const float alpha = sinw * 0.5f * sqrtf((A + 1.0f / A) * (1.0f / q - 1.0f) + 2.0f);
        const float two_sqrtA_alpha = 2.0f * sqrtf(A) * alpha;
        b0 = A * ((A + 1.0f) + (A - 1.0f) * cosw + two_sqrtA_alpha);
        b1 = -2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosw);
        b2 = A * ((A + 1.0f) + (A - 1.0f) * cosw - two_sqrtA_alpha);
        a0 = (A + 1.0f) - (A - 1.0f) * cosw + two_sqrtA_alpha;
        a1 = 2.0f * ((A - 1.0f) - (A + 1.0f) * cosw);
        a2 = (A + 1.0f) - (A - 1.0f) * cosw - two_sqrtA_alpha;
    } else {
        // Peaking EQ filter
        const float alpha = sinw / (2.0f * q);
        b0 = 1.0f + alpha * A;
        b1 = -2.0f * cosw;
        b2 = 1.0f - alpha * A;
        a0 = 1.0f + alpha / A;
        a1 = -2.0f * cosw;
        a2 = 1.0f - alpha / A;
    }

    const float inv_a0 = 1.0f / a0;
    b->b0 = b0 * inv_a0;
    b->b1 = b1 * inv_a0;
    b->b2 = b2 * inv_a0;
    b->a1 = a1 * inv_a0;
    b->a2 = a2 * inv_a0;
    b->active = true;
}

static void process_biquad_stereo(biquad_band_t *b, float *lr, int frames) {
    if (!b->active) return;
    const float b0 = b->b0, b1 = b->b1, b2 = b->b2, a1 = b->a1, a2 = b->a2;
    float z1l = b->z1_l, z2l = b->z2_l, z1r = b->z1_r, z2r = b->z2_r;
    for (int i = 0; i < frames; i++) {
        float xl = lr[i * 2 + 0];
        float yl = b0 * xl + z1l;
        z1l = b1 * xl - a1 * yl + z2l;
        z2l = b2 * xl - a2 * yl;
        lr[i * 2 + 0] = yl;

        float xr = lr[i * 2 + 1];
        float yr = b0 * xr + z1r;
        z1r = b1 * xr - a1 * yr + z2r;
        z2r = b2 * xr - a2 * yr;
        lr[i * 2 + 1] = yr;
    }
    b->z1_l = (fabsf(z1l) > 1e-18f) ? z1l : 0.0f;
    b->z2_l = (fabsf(z2l) > 1e-18f) ? z2l : 0.0f;
    b->z1_r = (fabsf(z1r) > 1e-18f) ? z1r : 0.0f;
    b->z2_r = (fabsf(z2r) > 1e-18f) ? z2r : 0.0f;
}

// ── Background Cache Management & LRU Eviction ──
static void flush_retired_locked(fgr4_engine_t *eng, uint32_t cur_tick, bool force) {
    uint32_t write = 0u;
    for (uint32_t i = 0u; i < eng->retired_count; i++) {
        retired_buf_t r = eng->retired[i];
        if (force || (uint32_t) (cur_tick - r.retire_tick) >= FGR4_CACHE_GRACE_TICKS) {
            free(r.ptr);
        } else {
            eng->retired[write++] = r;
        }
    }
    eng->retired_count = write;
}

static void retire_ptr_locked(fgr4_engine_t *eng, int16_t *ptr, uint32_t cur_tick) {
    if (!ptr) return;
    flush_retired_locked(eng, cur_tick, false);
    if (eng->retired_count < FGR4_RETIRE_CAP) {
        eng->retired[eng->retired_count].ptr = ptr;
        eng->retired[eng->retired_count].retire_tick = cur_tick;
        eng->retired_count++;
    } else {
        // Retire oldest slot synchronously only if ring is completely full
        free(eng->retired[0].ptr);
        memmove(&eng->retired[0], &eng->retired[1],
                (size_t) (FGR4_RETIRE_CAP - 1u) * sizeof(retired_buf_t));
        eng->retired[FGR4_RETIRE_CAP - 1u].ptr = ptr;
        eng->retired[FGR4_RETIRE_CAP - 1u].retire_tick = cur_tick;
    }
}

static bool evict_to_fit_locked(fgr4_engine_t *eng, uint32_t incoming_bytes,
                                uint32_t keep_idx, uint32_t cur_tick) {
    while (eng->cache_bytes_used + incoming_bytes > FGR4_CACHE_MAX_BYTES) {
        int best_idx = -1;
        uint32_t best_age = 0u;
        for (int pass = 0; pass < 2 && best_idx < 0; pass++) {
            for (uint32_t i = 0u; i < eng->subsong_count; i++) {
                if (i == keep_idx) continue;
                sub_cache_slot_t *s = &eng->cache[i];
                if (atomic_load_explicit(&s->state, memory_order_relaxed) != CACHE_READY) continue;
                int16_t *p = atomic_load_explicit(&s->alloc_ptr, memory_order_relaxed);
                if (!p) continue;
                uint32_t used = atomic_load_explicit(&s->last_used_tick, memory_order_relaxed);
                uint32_t age = (uint32_t) (cur_tick - used);
                if (pass == 0 && age < FGR4_CACHE_UNUSED_TICKS) continue;
                if (best_idx < 0 || age > best_age) {
                    best_age = age;
                    best_idx = (int) i;
                }
            }
        }
        if (best_idx < 0) return false;
        sub_cache_slot_t *ev = &eng->cache[best_idx];
        int16_t *old_p = atomic_exchange_explicit(&ev->alloc_ptr, NULL, memory_order_acq_rel);
        atomic_store_explicit(&ev->state, CACHE_EMPTY, memory_order_release);
        if (eng->cache_bytes_used >= ev->byte_size) eng->cache_bytes_used -= ev->byte_size;
        else eng->cache_bytes_used = 0u;
        ev->byte_size = 0u;
        if (eng->cached_subsong_count > 0u) eng->cached_subsong_count--;
        retire_ptr_locked(eng, old_p, cur_tick);
    }
    return true;
}

static bool decode_subsong_blocking(fgr4_engine_t *eng, uint32_t sub_idx,
                                    uint32_t cur_tick, bool is_prewarm) {
    const fgr4_subsong_t *sub = &eng->subsongs[sub_idx];
    sub_cache_slot_t *slot = &eng->cache[sub_idx];
    const uint8_t *payload = eng->blob + sub->data_offset;
    int frames = 0;
    int ch = 0;
    int16_t *pcm = NULL;

    if (sub->codec == FGR4_CODEC_FSB5_VORBIS) {
        pcm = fmod_decode_fsb5_vorbis_i16_48k(
            payload, sub->data_size, (int) sub->channels, (int) sub->sample_rate,
            sub->total_samples, sub->vorbis_crc32, slot->is_loop,
            slot->downmix_mono, slot->mix_l, slot->mix_r, &frames, &ch);
    } else if (sub->codec == FGR4_CODEC_OGG_VORBIS) {
        pcm = fmod_decode_ogg_vorbis_i16_48k(
            payload, sub->data_size, slot->is_loop,
            slot->downmix_mono, slot->mix_l, slot->mix_r, &frames, &ch);
    }

    pthread_mutex_lock(&eng->cache_mu);
    if (!pcm || frames < 16 || (ch != 1 && ch != 2)) {
        free(pcm);
        atomic_store_explicit(&slot->state, CACHE_FAILED, memory_order_release);
        pthread_mutex_unlock(&eng->cache_mu);
        return false;
    }

    uint32_t bytes = (uint32_t) ((size_t) (frames + 4) * (size_t) ch * sizeof(int16_t));
    if (is_prewarm && eng->cache_bytes_used + bytes > FGR4_PREWARM_BUDGET_BYTES) {
        free(pcm);
        atomic_store_explicit(&slot->state, CACHE_EMPTY, memory_order_release);
        pthread_mutex_unlock(&eng->cache_mu);
        return false;
    }
    if (!evict_to_fit_locked(eng, bytes, sub_idx, cur_tick)) {
        free(pcm);
        atomic_store_explicit(&slot->state, CACHE_EMPTY, memory_order_release);
        pthread_mutex_unlock(&eng->cache_mu);
        return false;
    }

    atomic_store_explicit(&slot->frames, frames, memory_order_relaxed);
    atomic_store_explicit(&slot->channels, ch, memory_order_relaxed);
    atomic_store_explicit(&slot->last_used_tick, cur_tick, memory_order_relaxed);
    slot->byte_size = bytes;
    eng->cache_bytes_used += bytes;
    eng->cached_subsong_count++;
    atomic_store_explicit(&slot->alloc_ptr, pcm, memory_order_release);
    atomic_store_explicit(&slot->state, CACHE_READY, memory_order_release);

    atomic_store_explicit(&eng->diag_cached, (int) eng->cached_subsong_count, memory_order_relaxed);
    atomic_store_explicit(&eng->diag_cache_bytes, eng->cache_bytes_used, memory_order_relaxed);
    pthread_mutex_unlock(&eng->cache_mu);
    return true;
}

static void *decode_worker_main(void *arg) {
    fgr4_engine_t *eng = (fgr4_engine_t *) arg;
    setpriority(PRIO_PROCESS, 0, 10);
#ifndef FMOD_HOST_TEST
    prctl(PR_SET_NAME, "fgr4-dec", 0, 0, 0);
#endif
    for (;;) {
        pthread_mutex_lock(&eng->cache_mu);
        for (;;) {
            if (eng->stop_worker) {
                pthread_mutex_unlock(&eng->cache_mu);
                return NULL;
            }
            int picked = -1;
            bool is_prewarm = false;
            uint32_t tick_now = atomic_load_explicit(&eng->ctl_tick, memory_order_relaxed);

            // 1. LIFO on-demand live requests first (skip stale misses unless prewarm budget open)
            while (eng->req_top > 0u) {
                uint32_t cand = eng->req_stack[--eng->req_top];
                if (cand >= eng->subsong_count) continue;
                sub_cache_slot_t *cs = &eng->cache[cand];
                int st = atomic_load_explicit(&cs->state, memory_order_acquire);
                if (st == CACHE_READY || st == CACHE_FAILED ||
                    atomic_load_explicit(&cs->alloc_ptr, memory_order_acquire) != NULL) {
                    continue;
                }
                uint32_t used = atomic_load_explicit(&cs->last_used_tick, memory_order_relaxed);
                uint32_t age = (uint32_t) (tick_now - used);
                if (age > 60u && eng->cache_bytes_used >= FGR4_PREWARM_BUDGET_BYTES) {
                    atomic_store_explicit(&cs->state, CACHE_EMPTY, memory_order_release);
                    continue;
                }
                picked = (int) cand;
                break;
            }

            // 2. Background gentle pre-warming up to 144 MiB (loops first, then one-shots)
            if (picked < 0 && !atomic_load_explicit(&eng->sync_decode, memory_order_relaxed) &&
                eng->cache_bytes_used < FGR4_PREWARM_BUDGET_BYTES &&
                eng->prewarm_cursor < eng->subsong_count * 2u) {
                while (eng->prewarm_cursor < eng->subsong_count * 2u) {
                    uint32_t pos = eng->prewarm_cursor++;
                    bool loops_only = (pos < eng->subsong_count);
                    uint32_t cand = pos % eng->subsong_count;
                    sub_cache_slot_t *cs = &eng->cache[cand];
                    if (loops_only && !cs->is_loop) continue;
                    if (atomic_load_explicit(&cs->state, memory_order_acquire) == CACHE_EMPTY &&
                        atomic_load_explicit(&cs->alloc_ptr, memory_order_acquire) == NULL) {
                        atomic_store_explicit(&cs->state, CACHE_QUEUED, memory_order_release);
                        picked = (int) cand;
                        is_prewarm = true;
                        break;
                    }
                }
            }

            if (picked >= 0) {
                pthread_mutex_unlock(&eng->cache_mu);
                decode_subsong_blocking(eng, (uint32_t) picked, tick_now, is_prewarm);
                if (is_prewarm) {
                    struct timespec ts = { 0, 1000000L }; // 1 ms yield
                    nanosleep(&ts, NULL);
                }
                break;
            }
            pthread_cond_wait(&eng->cache_cv, &eng->cache_mu);
        }
    }
    return NULL;
}

static int16_t *acquire_subsong_rt(fgr4_engine_t *eng, uint32_t sub_idx,
                                   int *out_frames, int *out_ch) {
    uint32_t tick = atomic_load_explicit(&eng->ctl_tick, memory_order_relaxed);
    sub_cache_slot_t *slot = &eng->cache[sub_idx];
    atomic_store_explicit(&slot->last_used_tick, tick, memory_order_relaxed);
    int16_t *ptr = atomic_load_explicit(&slot->alloc_ptr, memory_order_acquire);
    if (ptr != NULL) {
        *out_frames = atomic_load_explicit(&slot->frames, memory_order_relaxed);
        *out_ch = atomic_load_explicit(&slot->channels, memory_order_relaxed);
        return ptr;
    }

    int st = atomic_load_explicit(&slot->state, memory_order_acquire);
    if (st == CACHE_FAILED) return NULL;

    if (atomic_load_explicit(&eng->sync_decode, memory_order_acquire)) {
        for (int wait_iter = 0; wait_iter < 25000; wait_iter++) {
            ptr = atomic_load_explicit(&slot->alloc_ptr, memory_order_acquire);
            if (ptr != NULL) {
                *out_frames = atomic_load_explicit(&slot->frames, memory_order_relaxed);
                *out_ch = atomic_load_explicit(&slot->channels, memory_order_relaxed);
                return ptr;
            }
            pthread_mutex_lock(&eng->cache_mu);
            int cur_st = atomic_load_explicit(&slot->state, memory_order_acquire);
            if (cur_st == CACHE_EMPTY) {
                atomic_store_explicit(&slot->state, CACHE_QUEUED, memory_order_release);
                pthread_mutex_unlock(&eng->cache_mu);
                if (decode_subsong_blocking(eng, sub_idx, tick, false)) {
                    ptr = atomic_load_explicit(&slot->alloc_ptr, memory_order_acquire);
                    if (ptr) {
                        *out_frames = atomic_load_explicit(&slot->frames, memory_order_relaxed);
                        *out_ch = atomic_load_explicit(&slot->channels, memory_order_relaxed);
                    }
                    return ptr;
                }
                return NULL;
            }
            if (cur_st == CACHE_READY) {
                ptr = atomic_load_explicit(&slot->alloc_ptr, memory_order_acquire);
                pthread_mutex_unlock(&eng->cache_mu);
                if (ptr) {
                    *out_frames = atomic_load_explicit(&slot->frames, memory_order_relaxed);
                    *out_ch = atomic_load_explicit(&slot->channels, memory_order_relaxed);
                    return ptr;
                }
                continue;
            }
            if (cur_st == CACHE_FAILED) {
                pthread_mutex_unlock(&eng->cache_mu);
                return NULL;
            }
            // Wait for any in-flight worker spawned before set_sync_decode(true) to finish
            pthread_mutex_unlock(&eng->cache_mu);
            struct timespec ts = { 0, 200000L };
            nanosleep(&ts, NULL);
        }
        return NULL;
    }

    if (st == CACHE_QUEUED) return NULL;

    if (pthread_mutex_trylock(&eng->cache_mu) == 0) {
        int cur_st = atomic_load_explicit(&slot->state, memory_order_relaxed);
        if (cur_st == CACHE_EMPTY && eng->req_top < FGR4_REQ_RING_CAP) {
            atomic_store_explicit(&slot->state, CACHE_QUEUED, memory_order_release);
            eng->req_stack[eng->req_top++] = sub_idx;
            pthread_cond_signal(&eng->cache_cv);
        }
        pthread_mutex_unlock(&eng->cache_mu);
    }
    return NULL;
}

// ── Ala Mobile Telemetry Calibrator ──
static void calibrate_ala_telemetry_for_fgr4(fgr4_engine_t *eng, const fgr4_telem_t *t,
                                             float *out_rpm, float *out_thr, int *out_gear,
                                             float *out_spd_kmh, float *out_boost) {
    static const float GEAR_K[9] = { 0.0f, 110.0f, 88.5f, 72.5f, 62.0f, 53.6f, 47.0f, 41.2f, 36.5f };
    ala_cal_state_t *c = &eng->cal;
    const float idle_rpm = (eng->toc.idle_rpm > 1000.0f) ? eng->toc.idle_rpm : 3950.0f;
    const float limit_rpm = (eng->toc.limit_rpm > 5000.0f) ? eng->toc.limit_rpm : 12800.0f;

    int g = t->gear_raw;
    int f1_gear = (g == 0) ? 0 : (g == 1 ? -1 : (int) fg_clampf((float) (g - 1), 1.0f, 8.0f));
    float speed_kmh = fmaxf(0.0f, t->speed_mps * 3.6f);
    float raw_norm = fg_clampf((t->raw_rpm - 4000.0f) / 10500.0f, 0.0f, 1.0f);
    float rpm_raw_mapped = 4000.0f + raw_norm * 8500.0f;

    float target_rpm;
    if (f1_gear >= 1) {
        float rpm_spd = fg_clampf(speed_kmh * GEAR_K[f1_gear], idle_rpm, limit_rpm);
        float w = fg_clampf((speed_kmh - 35.0f) / 20.0f, 0.0f, 1.0f);
        target_rpm = (1.0f - w) * fmaxf(rpm_spd, rpm_raw_mapped) + w * rpm_spd;
    } else {
        target_rpm = fg_clampf(rpm_raw_mapped, idle_rpm, limit_rpm);
    }

    float thr = fg_clampf(fmaxf(t->throttle, t->throttle_input), 0.0f, 1.0f);

    if (!c->initialized) {
        c->initialized = true;
        c->prev_gear_valid = true;
        c->prev_f1_gear = f1_gear;
        c->smooth_rpm = target_rpm;
        c->env_rpm = target_rpm;
        c->boost_state = 0.2f;
    }

    if (c->prev_gear_valid && f1_gear != c->prev_f1_gear) {
        if (speed_kmh < 2.0f) {
            c->standstill_gear_pending = true;
        }
        if ((eng->toc.pu_flags & FGR4_PU_FLAG_FA26_SEEK) &&
            f1_gear >= 1 && c->prev_f1_gear > f1_gear && speed_kmh > 10.0f) {
            float rpm_norm = fg_clampf((c->smooth_rpm - 4500.0f) / 7500.0f, 0.0f, 1.0f);
            c->downshift_pending = true;
            c->crest_timer_s = 0.145f;
            c->crest_amp = 240.0f + 180.0f * rpm_norm;
            c->blip_timer_s = 0.082f;
            c->blip_floor = 0.25f + 0.09f * rpm_norm;
        }
    }
    c->prev_gear_valid = true;
    c->prev_f1_gear = f1_gear;

    float f1_rpm = target_rpm;
    if (eng->toc.pu_flags & FGR4_PU_FLAG_F125_GRAPH) {
        float tau = (eng->toc.rpm_smooth_tau_s > 0.001f) ? eng->toc.rpm_smooth_tau_s : 0.018f;
        float alpha = 1.0f - expf(-FGR4_CTL_DT_S / tau);
        c->smooth_rpm += alpha * (target_rpm - c->smooth_rpm);
        f1_rpm = c->smooth_rpm;
    } else if (eng->toc.pu_flags & FGR4_PU_FLAG_FA26_SEEK) {
        float max_up = 30000.0f * FGR4_CTL_DT_S;
        float max_dn = 26000.0f * FGR4_CTL_DT_S;
        float d = target_rpm - c->smooth_rpm;
        if (d > max_up) d = max_up;
        else if (d < -max_dn) d = -max_dn;
        c->smooth_rpm += d;
        float crest = 0.0f;
        if (c->crest_timer_s > 0.0f) {
            float u = fg_clampf(1.0f - (c->crest_timer_s / 0.145f), 0.0f, 1.0f);
            crest = c->crest_amp * sinf((float) M_PI * u);
            c->crest_timer_s = fmaxf(0.0f, c->crest_timer_s - FGR4_CTL_DT_S);
        }
        if (c->blip_timer_s > 0.0f) {
            thr = fmaxf(thr, c->blip_floor);
            c->blip_timer_s = fmaxf(0.0f, c->blip_timer_s - FGR4_CTL_DT_S);
        }
        f1_rpm = fg_clampf(c->smooth_rpm + crest, 3500.0f, 13800.0f);
    }

    float rpm_boost_norm = fg_clampf((f1_rpm - 4500.0f) / 7500.0f, 0.0f, 1.0f);
    float boost_tgt = fg_clampf(0.15f + 0.85f * thr * rpm_boost_norm, 0.0f, 1.0f);
    float b_step = ((boost_tgt > c->boost_state) ? 2.5f : 2.0f) * FGR4_CTL_DT_S;
    if (boost_tgt > c->boost_state) c->boost_state = fminf(boost_tgt, c->boost_state + b_step);
    else c->boost_state = fmaxf(boost_tgt, c->boost_state - b_step);

    *out_rpm = f1_rpm;
    *out_thr = thr;
    *out_gear = f1_gear;
    *out_spd_kmh = speed_kmh;
    *out_boost = c->boost_state;
}

// ── Voice Triggering & Mixing Helpers ──
static void spawn_voice(fgr4_engine_t *eng, uint32_t wait_idx, int32_t muit_idx,
                        bool loop, float gain_target, double phase_inc) {
    const fgr4_wait_t *w = &eng->waits[wait_idx];
    // Do not reuse a releasing same wait_idx — look for a free slot first
    int slot = -1;
    int steal_rel = -1;
    float steal_rel_score = 1e9f;
    int steal_any = -1;
    float steal_any_score = 1e9f;

    for (int i = 0; i < FGR4_MAX_ACTIVE_VOICES; i++) {
        const fgr4_voice_t *v = &eng->voices[i];
        if (!v->active) {
            slot = i;
            break;
        }
        float score = v->env * fmaxf(v->gain_cur, v->gain_target);
        if (v->releasing) {
            if (score < steal_rel_score) {
                steal_rel_score = score;
                steal_rel = i;
            }
        } else {
            if (score < steal_any_score) {
                steal_any_score = score;
                steal_any = i;
            }
        }
    }
    if (slot < 0) slot = (steal_rel >= 0) ? steal_rel : steal_any;
    if (slot < 0) return;
    if (slot == steal_any && steal_rel < 0 && steal_any_score > gain_target) return;

    float att_s = fmaxf(w->adsr_attack_ms, 2.0f) * 0.001f;
    float rel_s = fmaxf(w->adsr_release_ms, 8.0f) * 0.001f;

    fgr4_voice_t *v = &eng->voices[slot];
    v->active = true;
    v->releasing = false;
    v->loop = loop;
    v->wait_idx = wait_idx;
    v->muit_idx = muit_idx;
    v->subsong_idx = w->subsong_idx;
    v->bus_idx = w->bus_idx;
    v->phase = 0.0;
    v->phase_inc = phase_inc;
    v->gain_cur = gain_target;
    v->gain_target = gain_target;
    v->env = 0.0f;
    v->att_step = 1.0f / (att_s * eng->output_sr);
    v->rel_step = 1.0f / (rel_s * eng->output_sr);
    v->loop_rem = (w->loop_count > 0) ? (uint32_t) w->loop_count : 0u;
}

static void compute_voice_params(const fgr4_engine_t *eng, uint32_t wait_idx, int32_t muit_idx,
                                 float *out_gain, double *out_phase_inc) {
    const fgr4_wait_t *w = &eng->waits[wait_idx];
    ctrl_accum_t acc;
    init_ctrl_accum(&acc);
    acc.vol_db = w->base_vol_db;
    acc.pitch_oct2 = w->base_pitch;
    accum_ctrls(eng, w->ctrl_start, w->ctrl_count, false, &acc);
    if (muit_idx >= 0 && (uint32_t) muit_idx < eng->muit_count) {
        const fgr4_muit_t *m = &eng->muits[muit_idx];
        acc.vol_db += m->base_vol_db;
        accum_ctrls(eng, m->ctrl_start, m->ctrl_count, false, &acc);
    }

    float gain = fg_db_to_lin(acc.vol_db) * acc.fade * eng->bus_eff_gain[w->bus_idx];
    double pitch = exp2(2.0 * (double) acc.pitch_oct2);
    if (w->ap_param_idx >= 0 && w->ap_root > 1.0f) {
        float pv = fmaxf(eng->param_cur[w->ap_param_idx], 100.0f);
        pitch *= (double) pv / (double) w->ap_root;
    }
    if (pitch < 0.15) pitch = 0.15;
    else if (pitch > 4.5) pitch = 4.5;

    *out_gain = gain;
    *out_phase_inc = pitch * ((double) BANK_SAMPLE_RATE / (double) eng->output_sr);
}

// ── 200 Hz Control Step ──
static void run_cmd_passes(fgr4_engine_t *eng, int passes, bool startup_snap) {
    for (int pass = 0; pass < passes; pass++) {
        for (uint32_t i = 0u; i < eng->cmd_count; i++) {
            const fgr4_cmd_t *c = &eng->cmds[i];
            bool met = eval_conds(eng, c->cond_start, c->cond_count);
            bool fire = startup_snap ? met : (met && !eng->cmd_prev_met[i]);
            if (fire) {
                const fgr4_param_t *p = &eng->params[c->target_param_idx];
                float clamped = fg_clampf(c->set_value, p->min_val, p->max_val);
                eng->param_target[c->target_param_idx] = clamped;
                if (startup_snap && p->seek_up <= 0.0f && p->seek_down <= 0.0f) {
                    eng->param_cur[c->target_param_idx] = clamped;
                }
            }
            if (passes == 1 || pass == passes - 1) {
                eng->cmd_prev_met[i] = met;
            } else {
                // Keep rising-edge latched once met within a multi-pass tick
                eng->cmd_prev_met[i] = eng->cmd_prev_met[i] || met;
            }
        }
    }
}

static void step_parameter_seeks(fgr4_engine_t *eng, bool is_startup) {
    // FMT 0x92 SeekModulator speeds are normalized fraction-of-range/sec; FA26 stores raw units/sec
    const bool scale_by_span = (eng->toc.pu_flags & FGR4_PU_FLAG_F125_GRAPH) != 0u;
    for (uint32_t i = 0u; i < eng->param_count; i++) {
        const fgr4_param_t *p = &eng->params[i];
        float tgt = fg_clampf(eng->param_target[i], p->min_val, p->max_val);
        if (is_startup || (p->seek_up <= 0.0f && p->seek_down <= 0.0f)) {
            eng->param_cur[i] = tgt;
            continue;
        }
        float scale = scale_by_span ? fmaxf(p->max_val - p->min_val, 0.0f) : 1.0f;
        float cur = eng->param_cur[i];
        float diff = tgt - cur;
        if (diff > 0.0f) {
            float step = (p->seek_up > 0.0f) ? (p->seek_up * scale * FGR4_CTL_DT_S) : diff;
            eng->param_cur[i] = (diff <= step) ? tgt : (cur + step);
        } else if (diff < 0.0f) {
            float step = (p->seek_down > 0.0f) ? (p->seek_down * scale * FGR4_CTL_DT_S) : -diff;
            eng->param_cur[i] = (-diff <= step) ? tgt : (cur - step);
        }
    }
}

static void snap_instant_params(fgr4_engine_t *eng) {
    for (uint32_t i = 0u; i < eng->param_count; i++) {
        const fgr4_param_t *p = &eng->params[i];
        float tgt = fg_clampf(eng->param_target[i], p->min_val, p->max_val);
        float diff = tgt - eng->param_cur[i];
        if ((diff > 0.0f && p->seek_up <= 0.0f) || (diff < 0.0f && p->seek_down <= 0.0f)) {
            eng->param_cur[i] = tgt;
        }
    }
}

static void update_buses_and_eqs(fgr4_engine_t *eng) {
    ctrl_accum_t acc;
    for (uint32_t bi = 0u; bi < eng->bus_count; bi++) {
        const fgr4_bus_t *b = &eng->buses[bi];
        init_ctrl_accum(&acc);
        accum_ctrls(eng, b->ctrl_start, b->ctrl_count, true, &acc);
        float local = b->static_gain * fg_db_to_lin(acc.vol_db) * acc.fade;
        eng->bus_eff_gain[bi] = (b->parent_idx >= 0) ? (eng->bus_eff_gain[b->parent_idx] * local) : local;

        int16_t eslot = eng->bus_eq_slot[bi];
        if (eslot >= 0) {
            eq_bus_state_t *es = &eng->eq_states[eslot];
            float q = (b->eq_q > 0.05f) ? b->eq_q : 0.707f;
            float f1 = acc.has_eq1_freq ? (20.0f * exp2f(acc.eq1_freq_oct)) : b->eq_freq_hz;
            float g1 = acc.has_eq1_gain ? (acc.eq1_gain_off * 30.0f) : 0.0f;
            design_biquad(&es->band1, eng->output_sr, f1, q, g1);

            if (acc.has_eq2_freq || acc.has_eq2_gain) {
                float f2 = acc.has_eq2_freq ? (20.0f * exp2f(acc.eq2_freq_oct)) : b->eq_freq_hz;
                float g2 = acc.has_eq2_gain ? (acc.eq2_gain_off * 30.0f) : 0.0f;
                design_biquad(&es->band2, eng->output_sr, f2, q, g2);
            } else {
                es->band2.active = false;
            }
        }
    }
}

static void engine_control_tick(fgr4_engine_t *eng, const fgr4_telem_t *telem) {
    float f1_rpm = 0.0f, thr = 0.0f, spd_kmh = 0.0f, boost = 0.0f;
    int f1_gear = 0;
    calibrate_ala_telemetry_for_fgr4(eng, telem, &f1_rpm, &thr, &f1_gear, &spd_kmh, &boost);

    bool is_startup = (atomic_load_explicit(&eng->ctl_tick, memory_order_relaxed) == 0u);
    bool ss_gear_trig = eng->cal.standstill_gear_pending;
    bool ds_trig = eng->cal.downshift_pending;
    eng->cal.standstill_gear_pending = false;
    eng->cal.downshift_pending = false;

    for (uint32_t i = 0u; i < eng->param_count; i++) {
        uint32_t ext = eng->params[i].ext_slot;
        float v = eng->param_target[i];
        if (ext == FGR4_EXT_RPMS) v = f1_rpm;
        else if (ext == FGR4_EXT_THROTTLE) v = thr;
        else if (ext == FGR4_EXT_GEAR) v = (float) f1_gear;
        else if (ext == FGR4_EXT_SPEED_KMH) v = spd_kmh;
        else if (ext == FGR4_EXT_BOOST) v = boost;
        else continue;
        eng->param_target[i] = fg_clampf(v, eng->params[i].min_val, eng->params[i].max_val);
        if (is_startup) eng->param_cur[i] = eng->param_target[i];
    }

    if (is_startup) {
        run_cmd_passes(eng, 4, true);
        step_parameter_seeks(eng, true);
        run_cmd_passes(eng, 2, true);
    } else {
        step_parameter_seeks(eng, false);
        run_cmd_passes(eng, 2, false);
        snap_instant_params(eng);
    }

    update_buses_and_eqs(eng);

    // Update existing active voices first & track active standalone WAITs
    bool active_wait_loop[1024];
    bool need_heap_bitmap = (eng->wait_count > 1024u);
    bool *wait_loop_map = need_heap_bitmap ? (bool *) calloc(eng->wait_count, sizeof(bool)) : active_wait_loop;
    if (!need_heap_bitmap) memset(active_wait_loop, 0, sizeof(bool) * eng->wait_count);

    for (int vi = 0; vi < FGR4_MAX_ACTIVE_VOICES; vi++) {
        fgr4_voice_t *v = &eng->voices[vi];
        if (!v->active) continue;
        float gain = 0.0f;
        double pinc = 1.0;
        compute_voice_params(eng, v->wait_idx, v->muit_idx, &gain, &pinc);
        v->gain_target = gain;
        v->phase_inc = pinc;
        if (v->loop && v->muit_idx < 0 && !v->releasing && wait_loop_map) {
            bool conds_ok = (eng->waits[v->wait_idx].flags & FGR4_WAIT_ALWAYS_ON)
                                ? true
                                : eval_conds(eng, eng->waits[v->wait_idx].cond_start,
                                             eng->waits[v->wait_idx].cond_count);
            // Cull loops at/below the -42 dB (0.007943) FMOD curve mute floor to prevent RB21 voice-cap saturation
            if (!conds_ok || gain < 8.5e-3f) {
                v->releasing = true;
            } else {
                wait_loop_map[v->wait_idx] = true;
            }
        }
    }

    // Evaluate standalone WAIT triggers
    for (uint32_t wi = 0u; wi < eng->wait_count; wi++) {
        const fgr4_wait_t *w = &eng->waits[wi];
        if (!(w->flags & FGR4_WAIT_STANDALONE)) continue;

        if (w->flags & FGR4_WAIT_STANDSTILL_GEAR) {
            if (!is_startup && ss_gear_trig && eng->bus_eff_gain[w->bus_idx] > 2e-3f &&
                eval_conds(eng, w->cond_start, w->cond_count)) {
                float gain = 0.0f;
                double pinc = 1.0;
                compute_voice_params(eng, wi, -1, &gain, &pinc);
                if (gain > 2e-3f) spawn_voice(eng, wi, -1, false, gain, pinc);
            }
            continue;
        }

        if (eng->bus_eff_gain[w->bus_idx] < 1e-4f) {
            if (w->loop_count >= 0) {
                eng->wait_prev_met[wi] = (w->flags & FGR4_WAIT_ALWAYS_ON)
                                             ? true
                                             : eval_conds(eng, w->cond_start, w->cond_count);
            }
            continue;
        }

        bool conds_ok = (w->flags & FGR4_WAIT_ALWAYS_ON) ? true : eval_conds(eng, w->cond_start, w->cond_count);
        bool prev = eng->wait_prev_met[wi];
        eng->wait_prev_met[wi] = conds_ok;

        if (w->loop_count < 0) {
            if (!conds_ok) continue;
            if (wait_loop_map && wait_loop_map[wi]) continue;
            float gain = 0.0f;
            double pinc = 1.0;
            compute_voice_params(eng, wi, -1, &gain, &pinc);
            // Only spawn looping stems clearly above FMOD's -42 dB (0.007943) mute floor
            if (gain > 1.0e-2f) {
                spawn_voice(eng, wi, -1, true, gain, pinc);
            }
        } else {
            if (!is_startup && conds_ok && !prev && w->cond_count > 0u) {
                float gain = 0.0f;
                double pinc = 1.0;
                compute_voice_params(eng, wi, -1, &gain, &pinc);
                if (gain > 2e-3f) spawn_voice(eng, wi, -1, false, gain, pinc);
            }
        }
    }
    if (need_heap_bitmap) free(wait_loop_map);

    // Evaluate MUIT triggers
    for (uint32_t mi = 0u; mi < eng->muit_count; mi++) {
        const fgr4_muit_t *m = &eng->muits[mi];
        if (m->child_count == 0u) continue;
        bool trigger = false;
        if (m->flags & FGR4_MUIT_STANDSTILL_GEAR) {
            trigger = (!is_startup && ss_gear_trig && eval_conds(eng, m->cond_start, m->cond_count));
        } else if (m->flags & FGR4_MUIT_DOWNSHIFT_THUMP) {
            trigger = (!is_startup && ds_trig);
        } else {
            bool met = eval_conds(eng, m->cond_start, m->cond_count);
            bool prev = eng->muit_prev_met[mi];
            eng->muit_prev_met[mi] = met;
            trigger = (!is_startup && met && !prev && m->cond_count > 0u);
        }
        if (!trigger) continue;

        uint32_t pick_pos = eng->muit_rr[mi] % m->child_count;
        eng->rng_state = eng->rng_state * 1664525u + 1013904223u;
        eng->muit_rr[mi] = (uint16_t) ((pick_pos + 1u + ((eng->rng_state >> 16u) & 1u)) % m->child_count);
        uint32_t c_wi = eng->muit_children[m->child_start + pick_pos];
        float gain = 0.0f;
        double pinc = 1.0;
        compute_voice_params(eng, c_wi, (int32_t) mi, &gain, &pinc);
        if (gain > 1e-3f) {
            spawn_voice(eng, c_wi, (int32_t) mi, false, gain, pinc);
        }
    }

    // Retire expired evicted cache buffers safely on RT thread boundary
    uint32_t cur_t = atomic_load_explicit(&eng->ctl_tick, memory_order_relaxed);
    if (eng->retired_count > 0u && pthread_mutex_trylock(&eng->cache_mu) == 0) {
        flush_retired_locked(eng, cur_t, false);
        pthread_mutex_unlock(&eng->cache_mu);
    }

    atomic_store_explicit(&eng->diag_rpm, f1_rpm, memory_order_relaxed);
    atomic_store_explicit(&eng->diag_thr, thr, memory_order_relaxed);
    atomic_store_explicit(&eng->diag_gear, f1_gear, memory_order_relaxed);

    atomic_store_explicit(&eng->ctl_tick, cur_t + 1u, memory_order_relaxed);
    eng->block_rem_frames = FGR4_CTL_BLOCK_FRAMES;
}

// ── 48 kHz Catmull-Rom Cubic Voice Render ──
static void render_voice_chunk(fgr4_engine_t *eng, fgr4_voice_t *v, const fgr4_telem_t *telem,
                               float *master_lr, int nframes) {
    int pcm_frames = 0, pcm_ch = 0;
    int16_t *alloc_ptr = acquire_subsong_rt(eng, v->subsong_idx, &pcm_frames, &pcm_ch);
    if (!alloc_ptr || pcm_frames < 16) {
        // Hold phase/env at 0 while awaiting async decode so arrival fades in click-free
        v->gain_cur = v->gain_target;
        if (v->releasing) {
            v->env = fmaxf(0.0f, v->env - v->rel_step * (float) nframes);
            if (v->env <= 1e-5f) v->active = false;
        }
        return;
    }

    const fgr4_bus_t *bus = &eng->buses[v->bus_idx];
    const int16_t eq_slot = eng->bus_route_slot[v->bus_idx];
    float *dst = master_lr;
    if (eq_slot >= 0) {
        eq_bus_state_t *es = &eng->eq_states[eq_slot];
        if (!es->touched) {
            memset(es->buf, 0, (size_t) nframes * 2u * sizeof(float));
            es->touched = true;
            es->tail_blocks = FGR4_EQ_TAIL_BLOCKS;
        }
        dst = es->buf;
    }

    const int16_t *s = alloc_ptr + pcm_ch;
    const double d_frames = (double) pcm_frames;
    const double phase_inc = v->phase_inc;
    double phase = v->phase;
    const float g0 = v->gain_cur;
    const float g_step = (v->gain_target - g0) / (float) nframes;
    float env = v->env;
    const float att_step = v->att_step;
    const float rel_step = v->rel_step;
    const bool loop = v->loop;
    const bool releasing = v->releasing;
    const bool pre_downmixed = eng->cache[v->subsong_idx].downmix_mono && (pcm_ch == 1);
    const bool centered = !pre_downmixed && (telem->centered_mix || (bus->mix_mode == FGR4_MIX_CENTERED_LR));
    const float mix_l = (bus->mix_mode == FGR4_MIX_CENTERED_LR) ? bus->mix_l : 0.5f;
    const float mix_r = (bus->mix_mode == FGR4_MIX_CENTERED_LR) ? bus->mix_r : 0.5f;
    const float inv_32768 = 1.0f / 32768.0f;

    for (int i = 0; i < nframes; i++) {
        if (!releasing) {
            env += att_step;
            if (env > 1.0f) env = 1.0f;
        } else {
            env -= rel_step;
            if (env <= 0.0f) {
                env = 0.0f;
                v->active = false;
                break;
            }
        }

        if (phase >= d_frames) {
            if (loop) {
                phase -= floor(phase / d_frames) * d_frames;
            } else if (v->loop_rem > 0u) {
                v->loop_rem--;
                phase -= floor(phase / d_frames) * d_frames;
            } else {
                v->active = false;
                break;
            }
        }
        if (phase < 0.0) phase = 0.0;

        int idx = (int) phase;
        float f = (float) (phase - (double) idx);
        float f2 = f * f;
        float f3 = f2 * f;

        float l_val, r_val;
        if (pcm_ch == 1) {
            float xm1 = (float) fg_rd_i16_unaligned(&s[idx - 1]);
            float x0 = (float) fg_rd_i16_unaligned(&s[idx + 0]);
            float x1 = (float) fg_rd_i16_unaligned(&s[idx + 1]);
            float x2 = (float) fg_rd_i16_unaligned(&s[idx + 2]);
            float samp = 0.5f * ((2.0f * x0) + (-xm1 + x1) * f +
                                 (2.0f * xm1 - 5.0f * x0 + 4.0f * x1 - x2) * f2 +
                                 (-xm1 + 3.0f * x0 - 3.0f * x1 + x2) * f3) * inv_32768;
            l_val = samp;
            r_val = samp;
        } else {
            int i0 = idx * 2;
            float lm1 = (float) fg_rd_i16_unaligned(&s[i0 - 2]);
            float l0 = (float) fg_rd_i16_unaligned(&s[i0 + 0]);
            float l1 = (float) fg_rd_i16_unaligned(&s[i0 + 2]);
            float l2 = (float) fg_rd_i16_unaligned(&s[i0 + 4]);
            l_val = 0.5f * ((2.0f * l0) + (-lm1 + l1) * f +
                            (2.0f * lm1 - 5.0f * l0 + 4.0f * l1 - l2) * f2 +
                            (-lm1 + 3.0f * l0 - 3.0f * l1 + l2) * f3) * inv_32768;

            float rm1 = (float) fg_rd_i16_unaligned(&s[i0 - 1]);
            float r0 = (float) fg_rd_i16_unaligned(&s[i0 + 1]);
            float r1 = (float) fg_rd_i16_unaligned(&s[i0 + 3]);
            float r2 = (float) fg_rd_i16_unaligned(&s[i0 + 5]);
            r_val = 0.5f * ((2.0f * r0) + (-rm1 + r1) * f +
                            (2.0f * rm1 - 5.0f * r0 + 4.0f * r1 - r2) * f2 +
                            (-rm1 + 3.0f * r0 - 3.0f * r1 + r2) * f3) * inv_32768;
        }

        float amp = (g0 + g_step * (float) i) * env;
        if (centered) {
            float m = (l_val * mix_l + r_val * mix_r) * amp;
            dst[i * 2 + 0] += m;
            dst[i * 2 + 1] += m;
        } else {
            dst[i * 2 + 0] += l_val * amp;
            dst[i * 2 + 1] += r_val * amp;
        }
        phase += phase_inc;
    }

    v->phase = phase;
    v->gain_cur = v->gain_target;
    v->env = env;
}

// ── Public Lifecycle & RT API ──
static bool validate_fgr4_blob(fgr4_engine_t *eng, uint32_t pu_id) {
    const fgr4_aeng_hdr_t *ah = (const fgr4_aeng_hdr_t *) eng->blob;
    const fgr4_pu_toc_t *toc_tbl = (const fgr4_pu_toc_t *) (eng->blob + sizeof(fgr4_aeng_hdr_t));
    if (pu_id >= ah->num_pu) return false;
    eng->toc = toc_tbl[pu_id];
    if (eng->toc.blob_offset + (uint64_t) eng->toc.blob_size > (uint64_t) eng->blob_size ||
        eng->toc.blob_size < sizeof(fgr4_blob_hdr_t)) {
        return false;
    }

    const uint8_t *base = eng->blob + eng->toc.blob_offset;
    const uint32_t bsz = eng->toc.blob_size;
    const fgr4_blob_hdr_t *bh = (const fgr4_blob_hdr_t *) base;
    if (bh->magic[0] != FGR4_MAGIC_0 || bh->magic[1] != FGR4_MAGIC_1 ||
        bh->magic[2] != FGR4_MAGIC_2 || bh->magic[3] != FGR4_MAGIC_3 ||
        bh->version != FGR4_BLOB_VERSION) {
        return false;
    }

#define CHECK_TBL(field_off, field_cnt, elem_sz, dst_ptr, type_t) do { \
    uint64_t _need = (uint64_t) (field_cnt) * (uint64_t) (elem_sz); \
    if ((uint64_t) (field_off) > (uint64_t) bsz || _need > (uint64_t) bsz - (uint64_t) (field_off)) \
        return false; \
    (dst_ptr) = (const type_t *) (base + (field_off)); \
} while (0)

    eng->param_count = bh->param_count;
    eng->bus_count = bh->bus_count;
    eng->curve_pt_count = bh->curve_pt_count;
    eng->ctrl_count = bh->ctrl_count;
    eng->cond_count = bh->cond_count;
    eng->cmd_count = bh->cmd_count;
    eng->wait_count = bh->wait_count;
    eng->muit_count = bh->muit_count;
    eng->muit_child_count = bh->muit_child_count;
    eng->subsong_count = bh->subsong_count;

    CHECK_TBL(bh->param_off, bh->param_count, sizeof(fgr4_param_t), eng->params, fgr4_param_t);
    CHECK_TBL(bh->bus_off, bh->bus_count, sizeof(fgr4_bus_t), eng->buses, fgr4_bus_t);
    CHECK_TBL(bh->curve_pt_off, bh->curve_pt_count, sizeof(fgr4_curve_pt_t), eng->curve_pts, fgr4_curve_pt_t);
    CHECK_TBL(bh->ctrl_off, bh->ctrl_count, sizeof(fgr4_ctrl_t), eng->ctrls, fgr4_ctrl_t);
    CHECK_TBL(bh->cond_off, bh->cond_count, sizeof(fgr4_cond_t), eng->conds, fgr4_cond_t);
    CHECK_TBL(bh->cmd_off, bh->cmd_count, sizeof(fgr4_cmd_t), eng->cmds, fgr4_cmd_t);
    CHECK_TBL(bh->wait_off, bh->wait_count, sizeof(fgr4_wait_t), eng->waits, fgr4_wait_t);
    CHECK_TBL(bh->muit_off, bh->muit_count, sizeof(fgr4_muit_t), eng->muits, fgr4_muit_t);
    CHECK_TBL(bh->muit_child_off, bh->muit_child_count, sizeof(uint16_t), eng->muit_children, uint16_t);
    CHECK_TBL(bh->subsong_off, bh->subsong_count, sizeof(fgr4_subsong_t), eng->subsongs, fgr4_subsong_t);
#undef CHECK_TBL

    if (eng->bus_count == 0u || eng->subsong_count == 0u) return false;

    for (uint32_t i = 0u; i < eng->bus_count; i++) {
        if (eng->buses[i].parent_idx >= (int32_t) i) return false;
        if (eng->buses[i].ctrl_start + eng->buses[i].ctrl_count > eng->ctrl_count) return false;
    }
    for (uint32_t i = 0u; i < eng->ctrl_count; i++) {
        if (eng->ctrls[i].param_idx >= eng->param_count) return false;
        if (eng->ctrls[i].pt_start + eng->ctrls[i].pt_count > eng->curve_pt_count) return false;
    }
    for (uint32_t i = 0u; i < eng->cond_count; i++) {
        if ((eng->conds[i].param_idx & FGR4_COND_PARAM_MASK) >= eng->param_count) return false;
    }
    for (uint32_t i = 0u; i < eng->cmd_count; i++) {
        if (eng->cmds[i].target_param_idx >= eng->param_count) return false;
        if (eng->cmds[i].cond_start + eng->cmds[i].cond_count > eng->cond_count) return false;
    }
    for (uint32_t i = 0u; i < eng->wait_count; i++) {
        const fgr4_wait_t *w = &eng->waits[i];
        if (w->subsong_idx >= eng->subsong_count || w->bus_idx >= eng->bus_count) return false;
        if (w->ap_param_idx >= (int32_t) eng->param_count) return false;
        if (w->cond_start + w->cond_count > eng->cond_count) return false;
        if (w->ctrl_start + w->ctrl_count > eng->ctrl_count) return false;
    }
    for (uint32_t i = 0u; i < eng->muit_count; i++) {
        const fgr4_muit_t *m = &eng->muits[i];
        if (m->bus_idx >= eng->bus_count) return false;
        if (m->cond_start + m->cond_count > eng->cond_count) return false;
        if (m->ctrl_start + m->ctrl_count > eng->ctrl_count) return false;
        if (m->child_start + m->child_count > eng->muit_child_count) return false;
        for (uint32_t k = 0u; k < m->child_count; k++) {
            if (eng->muit_children[m->child_start + k] >= eng->wait_count) return false;
        }
    }
    for (uint32_t i = 0u; i < eng->subsong_count; i++) {
        const fgr4_subsong_t *s = &eng->subsongs[i];
        if ((uint64_t) s->data_offset > (uint64_t) bsz ||
            (uint64_t) s->data_size > (uint64_t) bsz - (uint64_t) s->data_offset) {
            return false;
        }
        if ((s->channels != 1u && s->channels != 2u) || s->sample_rate < 4000u) return false;
    }

    // Store subsong payloads relative to blob root rather than aeng_base by shifting pointer
    eng->blob = base;
    eng->blob_size = bsz;
    return true;
}

static bool bus_has_eq(const fgr4_engine_t *eng, uint32_t bi) {
    const fgr4_bus_t *b = &eng->buses[bi];
    if (b->eq_freq_hz > 10.0f) return true;
    for (uint32_t k = 0u; k < b->ctrl_count; k++) {
        uint32_t pid = eng->ctrls[b->ctrl_start + k].pid;
        if (pid >= FGR4_PID_EQ_FREQ_OCT) return true;
    }
    return false;
}

fgr4_engine_t *fgr4_engine_create(const uint8_t *aeng_base, size_t aeng_size,
                                  int pu_id, float output_sample_rate) {
    if (!aeng_base || aeng_size < sizeof(fgr4_aeng_hdr_t) || pu_id < 0) return NULL;
    const fgr4_aeng_hdr_t *ah = (const fgr4_aeng_hdr_t *) aeng_base;
    if (ah->magic[0] != AENG_MAGIC_0 || ah->magic[1] != AENG_MAGIC_1 ||
        ah->magic[2] != AENG_MAGIC_2 || ah->magic[3] != AENG_MAGIC_3 ||
        ah->version != AENG_V4_VERSION || ah->num_pu == 0u ||
        (uint32_t) pu_id >= ah->num_pu) {
        return NULL;
    }

    fgr4_engine_t *eng = (fgr4_engine_t *) calloc(1, sizeof(fgr4_engine_t));
    if (!eng) return NULL;

    eng->pu_id = pu_id;
    eng->output_sr = (output_sample_rate >= 8000.0f) ? output_sample_rate : BANK_SAMPLE_RATE;
    eng->blob = aeng_base;
    eng->blob_size = (aeng_size <= 0xFFFFFFFFu) ? (uint32_t) aeng_size : 0xFFFFFFFFu;
    eng->rng_state = 0x9E3779B9u ^ (uint32_t) pu_id;
    pthread_mutex_init(&eng->cache_mu, NULL);
    pthread_cond_init(&eng->cache_cv, NULL);

    if (!validate_fgr4_blob(eng, (uint32_t) pu_id)) {
        FG_LOGE("fgr4_engine_create: invalid FGR4 blob for PU %d", pu_id);
        fgr4_engine_free(eng);
        return NULL;
    }

    eng->param_cur = (float *) calloc(eng->param_count, sizeof(float));
    eng->param_target = (float *) calloc(eng->param_count, sizeof(float));
    eng->cmd_prev_met = (bool *) calloc(eng->cmd_count ? eng->cmd_count : 1u, sizeof(bool));
    eng->wait_prev_met = (bool *) calloc(eng->wait_count ? eng->wait_count : 1u, sizeof(bool));
    eng->muit_prev_met = (bool *) calloc(eng->muit_count ? eng->muit_count : 1u, sizeof(bool));
    eng->ctrl_is_dup = (bool *) calloc(eng->ctrl_count ? eng->ctrl_count : 1u, sizeof(bool));
    eng->muit_rr = (uint16_t *) calloc(eng->muit_count ? eng->muit_count : 1u, sizeof(uint16_t));
    eng->bus_eff_gain = (float *) calloc(eng->bus_count, sizeof(float));
    eng->bus_eq_slot = (int16_t *) calloc(eng->bus_count, sizeof(int16_t));
    eng->bus_route_slot = (int16_t *) calloc(eng->bus_count, sizeof(int16_t));
    eng->cache = (sub_cache_slot_t *) calloc(eng->subsong_count, sizeof(sub_cache_slot_t));

    if (!eng->param_cur || !eng->param_target || !eng->cmd_prev_met ||
        !eng->wait_prev_met || !eng->muit_prev_met || !eng->ctrl_is_dup || !eng->muit_rr ||
        !eng->bus_eff_gain || !eng->bus_eq_slot || !eng->bus_route_slot || !eng->cache) {
        fgr4_engine_free(eng);
        return NULL;
    }

    for (uint32_t bi = 0u; bi < eng->bus_count; bi++) {
        const fgr4_bus_t *b = &eng->buses[bi];
        for (uint32_t i = 0u; i < b->ctrl_count; i++) {
            eng->ctrl_is_dup[b->ctrl_start + i] = is_dup_bus_ctrl(eng, b->ctrl_start, i);
        }
    }

    for (uint32_t i = 0u; i < eng->param_count; i++) {
        float def = fg_clampf(eng->params[i].def_val, eng->params[i].min_val, eng->params[i].max_val);
        eng->param_cur[i] = def;
        eng->param_target[i] = def;
    }

    uint32_t eq_n = 0u;
    for (uint32_t bi = 0u; bi < eng->bus_count; bi++) {
        if (bus_has_eq(eng, bi)) {
            eng->bus_eq_slot[bi] = (int16_t) eq_n++;
        } else {
            eng->bus_eq_slot[bi] = -1;
        }
        int32_t par = eng->buses[bi].parent_idx;
        if (eng->bus_eq_slot[bi] >= 0) {
            eng->bus_route_slot[bi] = eng->bus_eq_slot[bi];
        } else if (par >= 0) {
            eng->bus_route_slot[bi] = eng->bus_route_slot[par];
        } else {
            eng->bus_route_slot[bi] = -1;
        }
    }
    eng->eq_count = eq_n;
    if (eq_n > 0u) {
        eng->eq_states = (eq_bus_state_t *) calloc(eq_n, sizeof(eq_bus_state_t));
        if (!eng->eq_states) {
            fgr4_engine_free(eng);
            return NULL;
        }
        for (uint32_t bi = 0u; bi < eng->bus_count; bi++) {
            int16_t slot = eng->bus_eq_slot[bi];
            if (slot >= 0) {
                eq_bus_state_t *es = &eng->eq_states[slot];
                es->bus_idx = bi;
                int32_t par = eng->buses[bi].parent_idx;
                es->parent_eq_slot = (par >= 0) ? eng->bus_route_slot[par] : -1;
            }
        }
    }

    uint8_t *mono_seen = (uint8_t *) calloc(eng->subsong_count, sizeof(uint8_t));
    for (uint32_t wi = 0u; wi < eng->wait_count; wi++) {
        uint32_t si = eng->waits[wi].subsong_idx;
        const fgr4_bus_t *b = &eng->buses[eng->waits[wi].bus_idx];
        sub_cache_slot_t *cs = &eng->cache[si];
        if (eng->waits[wi].loop_count < 0) {
            cs->is_loop = true;
        }
        if (mono_seen) {
            if (b->mix_mode == FGR4_MIX_CENTERED_LR) {
                if (mono_seen[si] == 0u) {
                    mono_seen[si] = 1u;
                    cs->downmix_mono = true;
                    cs->mix_l = b->mix_l;
                    cs->mix_r = b->mix_r;
                } else if (mono_seen[si] == 1u &&
                           (fabsf(cs->mix_l - b->mix_l) > 1e-4f || fabsf(cs->mix_r - b->mix_r) > 1e-4f)) {
                    mono_seen[si] = 2u;
                    cs->downmix_mono = false;
                }
            } else {
                mono_seen[si] = 2u;
                cs->downmix_mono = false;
            }
        }
    }
    free(mono_seen);

    // Pre-decode up to 32 idle/launch stems synchronously for instant sound on launch
    for (uint32_t si = 0u; si < eng->subsong_count; si++) {
        if (eng->subsongs[si].flags & FGR4_SUB_FLAG_PRELOAD) {
            decode_subsong_blocking(eng, si, 0u, false);
        }
    }

    for (uint32_t wi = 0u; wi < FGR4_DECODE_WORKERS; wi++) {
        if (pthread_create(&eng->decode_threads[wi], NULL, decode_worker_main, eng) == 0) {
            eng->workers_started++;
        }
    }

    FG_LOGI("fgr4_engine_create: PU %d (%s) params=%u buses=%u cmds=%u waits=%u muits=%u subs=%u eq=%u preloaded=%u workers=%u",
            pu_id, eng->toc.label, eng->param_count, eng->bus_count, eng->cmd_count,
            eng->wait_count, eng->muit_count, eng->subsong_count, eng->eq_count,
            eng->cached_subsong_count, eng->workers_started);
    return eng;
}

void fgr4_engine_free(fgr4_engine_t *eng) {
    if (!eng) return;
    if (eng->workers_started > 0u) {
        pthread_mutex_lock(&eng->cache_mu);
        eng->stop_worker = true;
        pthread_cond_broadcast(&eng->cache_cv);
        pthread_mutex_unlock(&eng->cache_mu);
        for (uint32_t wi = 0u; wi < eng->workers_started; wi++) {
            pthread_join(eng->decode_threads[wi], NULL);
        }
        eng->workers_started = 0u;
    }

    if (eng->cache) {
        for (uint32_t i = 0u; i < eng->subsong_count; i++) {
            int16_t *p = atomic_exchange_explicit(&eng->cache[i].alloc_ptr, NULL, memory_order_acq_rel);
            free(p);
        }
        free(eng->cache);
    }
    flush_retired_locked(eng, atomic_load_explicit(&eng->ctl_tick, memory_order_relaxed), true);
    pthread_cond_destroy(&eng->cache_cv);
    pthread_mutex_destroy(&eng->cache_mu);

    free(eng->param_cur);
    free(eng->param_target);
    free(eng->cmd_prev_met);
    free(eng->wait_prev_met);
    free(eng->muit_prev_met);
    free(eng->ctrl_is_dup);
    free(eng->muit_rr);
    free(eng->bus_eff_gain);
    free(eng->bus_eq_slot);
    free(eng->bus_route_slot);
    free(eng->eq_states);
    free(eng);
}

void fgr4_engine_set_sync_decode(fgr4_engine_t *eng, bool sync_decode) {
    if (eng) {
        atomic_store_explicit(&eng->sync_decode, sync_decode, memory_order_release);
        if (!sync_decode) {
            pthread_mutex_lock(&eng->cache_mu);
            pthread_cond_broadcast(&eng->cache_cv);
            pthread_mutex_unlock(&eng->cache_mu);
        }
    }
}

int fgr4_engine_predecode_all(fgr4_engine_t *eng) {
    if (!eng) return 0;
    int decoded = 0;
    uint32_t cur_t = atomic_load_explicit(&eng->ctl_tick, memory_order_relaxed);
    for (uint32_t si = 0u; si < eng->subsong_count; si++) {
        for (int wait_iter = 0; wait_iter < 25000; wait_iter++) {
            if (atomic_load_explicit(&eng->cache[si].alloc_ptr, memory_order_acquire) != NULL) {
                decoded++;
                break;
            }
            pthread_mutex_lock(&eng->cache_mu);
            int st = atomic_load_explicit(&eng->cache[si].state, memory_order_acquire);
            if (st == CACHE_EMPTY) {
                atomic_store_explicit(&eng->cache[si].state, CACHE_QUEUED, memory_order_release);
                pthread_mutex_unlock(&eng->cache_mu);
                if (decode_subsong_blocking(eng, si, cur_t, false)) decoded++;
                break;
            }
            pthread_mutex_unlock(&eng->cache_mu);
            if (st != CACHE_QUEUED) break;
            struct timespec ts = { 0, 200000L };
            nanosleep(&ts, NULL);
        }
    }
    return decoded;
}

void fgr4_engine_process(fgr4_engine_t *eng, float *out_buf, int frames, int channels,
                         float output_sample_rate, const fgr4_telem_t *telem) {
    if (!out_buf || frames <= 0 || channels <= 0) return;
    memset(out_buf, 0, (size_t) frames * (size_t) channels * sizeof(float));
    if (!eng || !telem || !telem->alive) {
        atomic_store_explicit(&eng->diag_rms, 0.0f, memory_order_relaxed);
        return;
    }
    if (output_sample_rate >= 8000.0f) {
        eng->output_sr = output_sample_rate;
    }

    float master_block[FGR4_CTL_BLOCK_FRAMES * 2];
    const float m_gain = (eng->toc.master_gain > 0.01f ? eng->toc.master_gain : 1.0f) *
                         fg_clampf(telem->user_vol, 0.0f, 1.5f);

    double sum_sq = 0.0;
    float max_pk = 0.0f;
    int active_v = 0;
    int done = 0;

    while (done < frames) {
        if (eng->block_rem_frames <= 0) {
            engine_control_tick(eng, telem);
        }
        int chunk = frames - done;
        if (chunk > eng->block_rem_frames) chunk = eng->block_rem_frames;
        if (chunk > FGR4_CTL_BLOCK_FRAMES) chunk = FGR4_CTL_BLOCK_FRAMES;

        memset(master_block, 0, (size_t) chunk * 2u * sizeof(float));
        for (uint32_t ei = 0u; ei < eng->eq_count; ei++) {
            eng->eq_states[ei].touched = false;
        }

        int v_cnt = 0;
        for (int vi = 0; vi < FGR4_MAX_ACTIVE_VOICES; vi++) {
            fgr4_voice_t *v = &eng->voices[vi];
            if (!v->active) continue;
            v_cnt++;
            render_voice_chunk(eng, v, telem, master_block, chunk);
        }
        active_v = v_cnt;

        // Flush EQ buses in reverse topological order (child EQ before parent EQ / master)
        for (int ei = (int) eng->eq_count - 1; ei >= 0; ei--) {
            eq_bus_state_t *es = &eng->eq_states[ei];
            if (!es->touched && es->tail_blocks <= 0) continue;
            if (!es->touched) {
                memset(es->buf, 0, (size_t) chunk * 2u * sizeof(float));
                es->tail_blocks--;
            }
            process_biquad_stereo(&es->band1, es->buf, chunk);
            process_biquad_stereo(&es->band2, es->buf, chunk);
            float *dst = (es->parent_eq_slot >= 0) ? eng->eq_states[es->parent_eq_slot].buf : master_block;
            if (es->parent_eq_slot >= 0 && !eng->eq_states[es->parent_eq_slot].touched) {
                memset(dst, 0, (size_t) chunk * 2u * sizeof(float));
                eng->eq_states[es->parent_eq_slot].touched = true;
                eng->eq_states[es->parent_eq_slot].tail_blocks = FGR4_EQ_TAIL_BLOCKS;
            }
            for (int k = 0; k < chunk * 2; k++) {
                dst[k] += es->buf[k];
            }
        }

        // Apply master gain, DC blocker (R=0.9985), and transparent soft clipper -> out_buf
        for (int i = 0; i < chunk; i++) {
            float l = master_block[i * 2 + 0] * m_gain;
            float r = master_block[i * 2 + 1] * m_gain;

            float dl = l - eng->dc_x1[0] + 0.9985f * eng->dc_y1[0];
            eng->dc_x1[0] = l;
            eng->dc_y1[0] = (fabsf(dl) > 1e-18f) ? dl : 0.0f;

            float dr = r - eng->dc_x1[1] + 0.9985f * eng->dc_y1[1];
            eng->dc_x1[1] = r;
            eng->dc_y1[1] = (fabsf(dr) > 1e-18f) ? dr : 0.0f;

            float chans[2] = { dl, dr };
            for (int c = 0; c < 2; c++) {
                float x = chans[c];
                if (!isfinite(x)) x = 0.0f;
                float ax = fabsf(x);
                if (ax > 0.92f) {
                    x = copysignf(0.92f + 0.075f * tanhf((ax - 0.92f) / 0.075f), x);
                }
                chans[c] = x;
                float aout = fabsf(x);
                if (aout > max_pk) max_pk = aout;
                sum_sq += (double) x * (double) x;
            }

            int dst_frame = done + i;
            if (channels == 1) {
                out_buf[dst_frame] = 0.5f * (chans[0] + chans[1]);
            } else {
                out_buf[dst_frame * channels + 0] = chans[0];
                out_buf[dst_frame * channels + 1] = chans[1];
                for (int c = 2; c < channels; c++) {
                    out_buf[dst_frame * channels + c] = 0.0f;
                }
            }
        }

        eng->block_rem_frames -= chunk;
        done += chunk;
    }

    float rms = (float) sqrt(sum_sq / (double) (frames * 2));
    atomic_store_explicit(&eng->diag_voices, active_v, memory_order_relaxed);
    atomic_store_explicit(&eng->diag_rms, rms, memory_order_relaxed);
    atomic_store_explicit(&eng->diag_peak, max_pk, memory_order_relaxed);
}

void fgr4_engine_get_diag(const fgr4_engine_t *eng, fgr4_diag_t *out_diag) {
    if (!out_diag) return;
    memset(out_diag, 0, sizeof(*out_diag));
    if (!eng) return;
    out_diag->pu_id = eng->pu_id;
    memcpy(out_diag->label, eng->toc.label, sizeof(out_diag->label));
    out_diag->label[sizeof(out_diag->label) - 1u] = '\0';
    out_diag->f1_rpm = atomic_load_explicit(&eng->diag_rpm, memory_order_relaxed);
    out_diag->f1_throttle = atomic_load_explicit(&eng->diag_thr, memory_order_relaxed);
    out_diag->f1_gear = atomic_load_explicit(&eng->diag_gear, memory_order_relaxed);
    out_diag->active_voices = atomic_load_explicit(&eng->diag_voices, memory_order_relaxed);
    out_diag->cached_subsongs = atomic_load_explicit(&eng->diag_cached, memory_order_relaxed);
    out_diag->total_subsongs = (int) eng->subsong_count;
    out_diag->cache_bytes = atomic_load_explicit(&eng->diag_cache_bytes, memory_order_relaxed);
    out_diag->last_rms = atomic_load_explicit(&eng->diag_rms, memory_order_relaxed);
    out_diag->last_peak = atomic_load_explicit(&eng->diag_peak, memory_order_relaxed);
}
