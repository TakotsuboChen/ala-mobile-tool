#ifndef FMOD_GRAPH_ENGINE_H
#define FMOD_GRAPH_ENGINE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// ── AENG v4 / FGR4 Compiled FMOD Graph Binary Container ──
#define AENG_V4_VERSION 4u
#define FGR4_MAGIC_0 'F'
#define FGR4_MAGIC_1 'G'
#define FGR4_MAGIC_2 'R'
#define FGR4_MAGIC_3 '4'
#define FGR4_BLOB_VERSION 1u

// Per-PU behavior flags
// F125_GRAPH stores FMOD Studio normalized range-fraction/sec seek speeds (scaled by max_val - min_val at runtime);
// FA26_SEEK stores raw units/sec directly.
#define FGR4_PU_FLAG_F125_GRAPH (1u << 0) // F1 25 cockpit graph (speed-gear RPM + exponential 0.018s tau)
#define FGR4_PU_FLAG_FA26_SEEK  (1u << 1) // VRC FA26 graph (TeamEngineSwapper.lua seek/downshift crest/blip)

// External telemetry parameter bindings (PARM.ext_slot)
#define FGR4_EXT_RPMS                 0u
#define FGR4_EXT_THROTTLE             1u
#define FGR4_EXT_GEAR                 2u
#define FGR4_EXT_SPEED_KMH            3u
#define FGR4_EXT_BOOST                4u
#define FGR4_EXT_STANDSTILL_GEAR_TRIG 5u
#define FGR4_EXT_DOWNSHIFT_TRIG       6u
#define FGR4_EXT_INTERNAL             0xFFFFFFFFu

// Bus spatial / mic mix modes
#define FGR4_MIX_STEREO      0u // Keep native stereo (or upmix mono symmetrically)
#define FGR4_MIX_CENTERED_LR 1u // Sum L*mix_l + R*mix_r -> center L & R (eliminates split-mic screech)

// FMOD controller property IDs
#define FGR4_PID_VOL_DB        0u
#define FGR4_PID_PITCH_OCT2    1u
#define FGR4_PID_FADE_LIN      4u
#define FGR4_PID_EQ_FREQ_OCT   1001u
#define FGR4_PID_EQ_GAIN_DB    1003u
#define FGR4_PID_EQ2_FREQ_OCT  1005u
#define FGR4_PID_EQ2_GAIN_DB   1007u

// WAIT trigger flags
#define FGR4_WAIT_STANDALONE      (1u << 0)
#define FGR4_WAIT_STANDSTILL_GEAR (1u << 1)
#define FGR4_WAIT_ALWAYS_ON       (1u << 2)

// MUIT trigger flags
#define FGR4_MUIT_STANDSTILL_GEAR (1u << 0)
#define FGR4_MUIT_DOWNSHIFT_THUMP (1u << 1)

// Subsong stream codec & flags
#define FGR4_CODEC_FSB5_VORBIS 1u
#define FGR4_CODEC_OGG_VORBIS  2u
#define FGR4_SUB_FLAG_PRELOAD  (1u << 0)

// Cache & control timing constants
#define FGR4_CTL_BLOCK_FRAMES  240                // 5.0 ms @ 48 kHz (200 Hz control tick)
#define FGR4_MAX_ACTIVE_VOICES 64
#define FGR4_CACHE_MAX_BYTES   (160u * 1024u * 1024u)

// File header (24 B) at offset 0 of AENG v4
typedef struct {
    char magic[4];      // "AENG"
    uint32_t version;   // 4
    uint32_t sample_rate;
    uint32_t num_pu;
    uint32_t reserved0;
    uint32_t reserved1;
} fgr4_aeng_hdr_t;
_Static_assert(sizeof(fgr4_aeng_hdr_t) == 24, "fgr4_aeng_hdr_t must be 24 bytes");

// PU Table of Contents entry (64 B) immediately following fgr4_aeng_hdr_t
typedef struct {
    uint64_t blob_offset;
    uint32_t blob_size;
    uint32_t pu_flags;
    float master_gain;
    float rpm_smooth_tau_s;
    float idle_rpm;
    float limit_rpm;
    char label[32];
} fgr4_pu_toc_t;
_Static_assert(sizeof(fgr4_pu_toc_t) == 64, "fgr4_pu_toc_t must be 64 bytes");

// Self-contained FGR4 blob header (96 B) at blob_offset
typedef struct {
    char magic[4];      // "FGR4"
    uint32_t version;   // 1
    uint32_t param_count;       uint32_t param_off;
    uint32_t bus_count;         uint32_t bus_off;
    uint32_t curve_pt_count;    uint32_t curve_pt_off;
    uint32_t ctrl_count;        uint32_t ctrl_off;
    uint32_t cond_count;        uint32_t cond_off;
    uint32_t cmd_count;         uint32_t cmd_off;
    uint32_t wait_count;        uint32_t wait_off;
    uint32_t muit_count;        uint32_t muit_off;
    uint32_t muit_child_count;  uint32_t muit_child_off;
    uint32_t subsong_count;     uint32_t subsong_off;
    uint32_t reserved0;
    uint32_t reserved1;
} fgr4_blob_hdr_t;
_Static_assert(sizeof(fgr4_blob_hdr_t) == 96, "fgr4_blob_hdr_t must be 96 bytes");

typedef struct {
    uint32_t ext_slot;
    float min_val;
    float max_val;
    float def_val;
    float seek_up;
    float seek_down;
    uint32_t flags;
} fgr4_param_t;
_Static_assert(sizeof(fgr4_param_t) == 28, "fgr4_param_t must be 28 bytes");

typedef struct {
    int32_t parent_idx;
    float static_gain;
    uint32_t mix_mode;
    float mix_l;
    float mix_r;
    uint32_t ctrl_start;
    uint32_t ctrl_count;
    float eq_freq_hz;
    float eq_q;
} fgr4_bus_t;
_Static_assert(sizeof(fgr4_bus_t) == 36, "fgr4_bus_t must be 36 bytes");

typedef struct {
    float x;
    float y;
} fgr4_curve_pt_t;
_Static_assert(sizeof(fgr4_curve_pt_t) == 8, "fgr4_curve_pt_t must be 8 bytes");

typedef struct {
    uint32_t param_idx;
    uint32_t pid;
    uint32_t pt_start;
    uint32_t pt_count;
    uint32_t flags;
} fgr4_ctrl_t;
_Static_assert(sizeof(fgr4_ctrl_t) == 20, "fgr4_ctrl_t must be 20 bytes");

// fgr4_cond_t.param_idx bit flags (backwards-compatible with AENG v4 v1 blobs)
#define FGR4_COND_MAX_EXCL   0x80000000u // Half-open [min_val, max_val) from FMT 0x92 flag 0x5220
#define FGR4_COND_PARAM_MASK 0x7FFFFFFFu

typedef struct {
    uint32_t param_idx;
    float min_val;
    float max_val;
} fgr4_cond_t;
_Static_assert(sizeof(fgr4_cond_t) == 12, "fgr4_cond_t must be 12 bytes");

typedef struct {
    uint32_t target_param_idx;
    float set_value;
    uint32_t cond_start;
    uint32_t cond_count;
} fgr4_cmd_t;
_Static_assert(sizeof(fgr4_cmd_t) == 16, "fgr4_cmd_t must be 16 bytes");

typedef struct {
    uint32_t subsong_idx;
    uint32_t bus_idx;
    int32_t loop_count;
    float base_vol_db;
    float base_pitch;
    int32_t ap_param_idx;
    float ap_root;
    float adsr_attack_ms;
    float adsr_release_ms;
    uint32_t cond_start;
    uint32_t cond_count;
    uint32_t ctrl_start;
    uint32_t ctrl_count;
    uint32_t flags;
} fgr4_wait_t;
_Static_assert(sizeof(fgr4_wait_t) == 56, "fgr4_wait_t must be 56 bytes");

typedef struct {
    uint32_t bus_idx;
    int32_t loop_count;
    float base_vol_db;
    uint32_t cond_start;
    uint32_t cond_count;
    uint32_t ctrl_start;
    uint32_t ctrl_count;
    uint32_t child_start;
    uint32_t child_count;
    uint32_t flags;
} fgr4_muit_t;
_Static_assert(sizeof(fgr4_muit_t) == 40, "fgr4_muit_t must be 40 bytes");

typedef struct {
    uint32_t codec;
    uint32_t sample_rate;
    uint16_t channels;
    uint16_t flags;
    uint32_t total_samples;
    uint32_t vorbis_crc32;
    uint32_t data_offset;
    uint32_t data_size;
} fgr4_subsong_t;
_Static_assert(sizeof(fgr4_subsong_t) == 28, "fgr4_subsong_t must be 28 bytes");

// Raw Ala Mobile telemetry input consumed per audio callback
typedef struct {
    bool alive;
    int gear_raw;         // Ala Mobile gear (0=N, 1=R, 2..9=F1 1..8)
    float speed_mps;
    float raw_rpm;
    float throttle;
    float throttle_input;
    float rev_limiter_rpm;
    float user_vol;
    bool is_shifting;
    bool centered_mix;
} fgr4_telem_t;

typedef struct {
    int pu_id;
    char label[32];
    float f1_rpm;
    float f1_throttle;
    int f1_gear;
    int active_voices;
    int cached_subsongs;
    int total_subsongs;
    uint32_t cache_bytes;
    float last_rms;
    float last_peak;
} fgr4_diag_t;

typedef struct fgr4_engine fgr4_engine_t;

// Creates a runtime FMOD graph engine instance for PU [0..num_pu-1] backed by an immutable AENG v4 blob.
// Pre-decodes SUB_FLAG_PRELOAD stems before returning and spawns the background LRU stream decoder thread.
fgr4_engine_t *fgr4_engine_create(const uint8_t *aeng_base, size_t aeng_size,
                                  int pu_id, float output_sample_rate);

// Destroys an FGR4 engine cleanly (joins background worker thread, frees decoded cache).
// NEVER call from the real-time audio callback thread!
void fgr4_engine_free(fgr4_engine_t *eng);

// Real-time 48 kHz audio callback processor (lock-free, allocation-free, double-precision phase).
void fgr4_engine_process(fgr4_engine_t *eng, float *out_buf, int frames, int channels,
                         float output_sample_rate, const fgr4_telem_t *telem);

// Updates async pre-decode synchronous fallback mode (host test convenience).
void fgr4_engine_set_sync_decode(fgr4_engine_t *eng, bool sync_decode);

// Reads telemetry/cache diagnostic snapshot safely from any thread.
void fgr4_engine_get_diag(const fgr4_engine_t *eng, fgr4_diag_t *out_diag);

// Decodes all remaining uncached subsongs immediately (host regression helper).
int fgr4_engine_predecode_all(fgr4_engine_t *eng);

#ifdef __cplusplus
}
#endif

#endif // FMOD_GRAPH_ENGINE_H
