#ifndef FMOD_BANK_LOADER_H
#define FMOD_BANK_LOADER_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// ── Shared Soundbank Container & Voice Stem Limits ──
#define AENG_MAGIC_0 'A'
#define AENG_MAGIC_1 'E'
#define AENG_MAGIC_2 'N'
#define AENG_MAGIC_3 'G'
#define AENG_V2_VERSION 2u
#define AENG_V3_VERSION 3u
#define AENG_V4_VERSION 4u

#define AENG_PU_COUNT 10
#define BANK_SAMPLE_RATE 48000.0f
#define F1_MAX_ENGINE_BANDS 20
#define F1_MAX_AUX_BANDS 6
#define F1_MAX_ONESHOTS 8

// Stem flags stored in AENG entry flags & f1_stem_t.flags
#define F1_STEM_FLAG_LOOP          (1u << 0)
#define F1_STEM_FLAG_FIXED_PITCH   (1u << 1) // FMOD ap=None (idle / redline fixed playback rate)
#define F1_STEM_FLAG_SHARED_ON_OFF (1u << 2) // Identical audio shared across ON & OFF (phase-lock!)

// Stem role IDs matching scripts/build_real_f1_banks.py
enum {
    F1_ROLE_ENGINE_ON = 0,
    F1_ROLE_ENGINE_OFF = 1,
    F1_ROLE_TRANSMISSION = 2,
    F1_ROLE_TURBO = 3,
    F1_ROLE_BOV = 4,
    F1_ROLE_MGUK = 5,
    F1_ROLE_GEAR_UP = 6,
    F1_ROLE_GEAR_DOWN = 7,
    F1_ROLE_BACKFIRE = 8,
    F1_ROLE_LIMITER = 9,
};

enum {
    F1_VIEW_EXT = 0,
    F1_VIEW_INT = 1,
    F1_VIEW_SHARED = 2,
};

enum {
    F1_BANK_SRC_NONE = 0,
    F1_BANK_SRC_AENG_V2 = 1,
    F1_BANK_SRC_AENG_V3 = 2,
    F1_BANK_SRC_AC_FMOD = 3,
};

// 48 kHz mono/stereo float32 audio stem with 1 prepend sample and 3 append samples around [0, frames)
// so branchless 4-point Catmull-Rom cubic interpolation reads pcm[-1..frames+2] directly.
typedef struct {
    float *alloc_ptr;    // Left / mono buffer backing allocation
    float *pcm;          // Left / mono [0 .. frames - 1]
    float *alloc_r;      // Optional Right channel allocation (NULL for mono stems)
    float *pcm_r;        // Optional Right [0 .. frames - 1] (NULL for mono stems)
    int frames;
    uint8_t channels;    // 1 or 2
    uint32_t flags;      // F1_STEM_FLAG_*
    float root_val;      // RPM for engine/limiter; ref m/s for transmission; 1.0 nominal for others
    float gain_scale;    // linear trim calibrated per bank
    float rpm_min;       // FMOD PMLB window start (<=0 / max<=min => legacy neighbor crossfade)
    float rpm_fade_in;   // FMOD fade-in finish RPM
    float rpm_fade_out;  // FMOD fade-out start RPM
    float rpm_max;       // FMOD PMLB window end
    bool is_loop;
} f1_stem_t;

typedef struct {
    int valid;
    uint32_t source_kind;    // F1_BANK_SRC_*
    int key_id;              // pu_id (0..9) for AENG or external slot ID for AC .bank
    char label[96];

    bool has_separate_int;   // true if dedicated interior/T-Cam tracks exist
    bool has_native_aux;     // true if real transmission/turbo/mguk/shift stems loaded cleanly

    // Per-PU Ala Mobile RPM & mix calibration (set from AENG v3 metadata or sensible defaults)
    float mod_idle_rpm;
    float mod_shift_rpm;
    float mod_limit_rpm;
    float limiter_trigger_rpm;
    float on_thr_knee;
    float head_gain;

    // Sorted ascending by root_val (RPM)
    f1_stem_t ext_on[F1_MAX_ENGINE_BANDS];
    int ext_on_count;
    f1_stem_t ext_off[F1_MAX_ENGINE_BANDS];
    int ext_off_count;

    f1_stem_t int_on[F1_MAX_ENGINE_BANDS];
    int int_on_count;
    f1_stem_t int_off[F1_MAX_ENGINE_BANDS];
    int int_off_count;

    f1_stem_t trans[F1_MAX_AUX_BANDS];
    int trans_count;

    f1_stem_t turbo;
    f1_stem_t bov;
    f1_stem_t mguk;
    f1_stem_t limiter;

    f1_stem_t gear_up[F1_MAX_ONESHOTS];
    int gear_up_count;
    f1_stem_t gear_down[F1_MAX_ONESHOTS];
    int gear_down_count;
    f1_stem_t backfire[F1_MAX_ONESHOTS];
    int backfire_count;
} f1_voice_bank_t;

// Loads compressed FMOD FSB5 Vorbis setup dictionary (fsb5_vorbis_setups.zbin) once.
bool fmod_bank_init_vorbis_setups(const uint8_t *zbin_data, size_t zbin_size);

// Registers the built-in AENG v2/v3 blob in immutable heap memory (lazy per-PU decode).
bool fmod_bank_register_aeng(const uint8_t *aeng_data, size_t aeng_size);

// Maps a Stored (uncompressed) built-in AENG v2/v3/v4 file or APK asset slice via read-only mmap
// so lazy per-PU decoding incurs near-zero anonymous RAM overhead.
bool fmod_bank_register_aeng_mmap(const char *path, size_t offset, size_t length);

// Returns active registered AENG container version (0 if none loaded).
uint32_t fmod_bank_get_aeng_version(void);

// Returns immutable backing pointer and byte length of registered AENG container.
const uint8_t *fmod_bank_get_aeng_blob(size_t *out_size);

// Decodes an FSB5 Vorbis subsong or raw Ogg Vorbis stream into a wrap-padded 48 kHz interleaved
// int16_t buffer preserving native mono/stereo channels (or pre-downmixing to mono when
// downmix_mono=true via l*mix_l + r*mix_r). Valid frames start at ptr + (*out_channels),
// with [-1] and [frames .. frames+2] wrap-padded for Catmull-Rom cubic interpolation; free() when done.
int16_t *fmod_decode_fsb5_vorbis_i16_48k(const uint8_t *stream_data, size_t stream_len,
                                         int channels, int rate, uint32_t total_samples,
                                         uint32_t setup_crc32, bool is_loop,
                                         bool downmix_mono, float mix_l, float mix_r,
                                         int *out_frames, int *out_channels);
int16_t *fmod_decode_ogg_vorbis_i16_48k(const uint8_t *ogg_bytes, size_t ogg_len, bool is_loop,
                                        bool downmix_mono, float mix_l, float mix_r,
                                        int *out_frames, int *out_channels);

// Decodes a single built-in PU (0..9) from registered AENG blob into a new voice bank.
f1_voice_bank_t *fmod_bank_decode_aeng_pu(int pu_id);

// Parses & decodes an external Assetto Corsa FMOD Studio `.bank` (RIFF/FEV + FSB5 Vorbis/FADPCM/PCM)
// plus optional sibling GUIDs.txt UTF-8 text into a unified voice bank.
f1_voice_bank_t *fmod_bank_decode_ac_file(const uint8_t *bank_data, size_t bank_size,
                                           const char *guids_txt, size_t guids_len,
                                           const char *label);

// Frees all stem buffers owned by a voice bank. Never call on the real-time audio thread!
void fmod_bank_free(f1_voice_bank_t *bank);

// Helper used by loaders & DSP to wrap-pad mono loop boundaries for Catmull-Rom cubic reads.
bool f1_stem_alloc_from_pcm(f1_stem_t *out, const float *mono_48k, int frames,
                            float root_val, float gain_scale, bool is_loop);

// Extended stereo + FMOD RPM-window stem allocator.
bool f1_stem_alloc_from_planar(f1_stem_t *out, const float *left_48k, const float *right_48k,
                               int frames, uint32_t flags, float root_val, float gain_scale,
                               float rpm_min, float rpm_fade_in, float rpm_fade_out, float rpm_max);

#ifdef __cplusplus
}
#endif

#endif // FMOD_BANK_LOADER_H
