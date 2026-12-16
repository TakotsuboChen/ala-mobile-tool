// ═══════════════════════════════════════════════════════════════════════════
// engine_sound_hook.c — Real-Sampled Multi-PU & AC FMOD .bank Audio Engine
//
// Zero synthetic oscillators / zero sinf() waves: every sound layer (Engine
// Ext/Int On- & Off-Load bands, Transmission whine, Turbo spool, 2026 BOV
// flutter, MGU-K deploy/regen, Upshift/Downshift transitions, Backfire pops,
// and Rev Limiter) plays genuine multi-second real F1 or custom AC .bank audio.
// ═══════════════════════════════════════════════════════════════════════════
#include "engine_sound_hook.h"
#include "fmod_bank_loader.h"
#include "fmod_graph_engine.h"
#ifndef FMOD_HOST_TEST
#include "aaudio_output.h"
#endif

#ifdef FMOD_HOST_TEST
#include <stdio.h>
#define LOGI(fmt, ...) fprintf(stderr, "[I] " fmt "\n", ##__VA_ARGS__)
#define LOGW(fmt, ...) fprintf(stderr, "[W] " fmt "\n", ##__VA_ARGS__)
#define LOGE(fmt, ...) fprintf(stderr, "[E] " fmt "\n", ##__VA_ARGS__)
#else
#include "pedal_hook.h"
#include "hud_hide_hook.h"
#include "native_log.h"
#include "shadowhook.h"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)
#endif

#include <link.h>
#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

// Verified IL2CPP v8.1.0 (200151) field offsets
#define OFF_EA_AUDIO_SRCS_ON           0xA0
#define OFF_EA_AUDIO_SRCS_OFF          0xA8
#define OFF_EA_OLD_GEAR                0x34
#define OFF_EA_REMOTE_PLAYER           0xC0
#define OFF_EA_JUST_UPSHIFTED          0xE1
#define OFF_EA_PLAYER_CAR              0xEC
#define OFF_EA_IS_ACTIVE_AERO_ERA      0xED
#define OFF_EA_IDT                     0x100
#define OFF_EA_WRPM                    0x108
#define OFF_EA_VOL_REDUCTION_FACTOR    0x11C
#define OFF_EA_TURBO_AS                0x120
#define OFF_EA_ELECTRIC_AS             0x128
#define OFF_EA_TRANSMISSION_AS         0x130
#define OFF_EA_LERPED_THROTTLE         0x138
#define OFF_EA_REPLAY_CAR              0x13C
#define OFF_EA_THIS_RB                 0x148
#define OFF_EA_ENGINE_CREATOR          0x158

#define OFF_EC_THIS_AS                 0xE0
#define OFF_EC_SAMPLE_RATE             0x150
#define OFF_EC_IS_PLAYER               0x18C

#define OFF_IDT_IS_ANTISTALLING        0x48
#define OFF_IDT_MIN_RPM                0x6C
#define OFF_IDT_MAX_RPM                0x70
#define OFF_IDT_PSI                    0x7C
#define OFF_IDT_TURBO_RPM              0x80 // Static preset (~513), NOT live turbo RPM!
#define OFF_IDT_TURBO_PRESSURE         0x84 // Live boost pressure computed in ProcessTurbo
#define OFF_IDT_LAST_TURBO_PRESSURE    0x88
#define OFF_IDT_WASTEGATE              0x8C // Smoothly slews toward throttle (+-0.05/tick)
#define OFF_IDT_THROTTLE               0xB4
#define OFF_IDT_THROTTLE_INPUT         0xB8 // Pedal input (clamped off during upshift cut)
#define OFF_IDT_GEAR                   0xC0
#define OFF_IDT_RPM                    0xC4
#define OFF_IDT_BODY                   0xE8
#define OFF_IDT_ENG_VOL_FACTOR         0x118
#define OFF_IDT_CLUTCH                 0x134
#define OFF_IDT_GEAR_WANTED            0x138
#define OFF_IDT_ENGINE_TORQUE          0x17C
#define OFF_IDT_SHIFTING_DOWN          0x1A4
#define OFF_IDT_SHIFTING_UP            0x1A5
#define OFF_IDT_IS_SHIFTING            0x1A7
#define OFF_IDT_REV_LIMITER_RPM        0x1AC
#define OFF_IDT_CM                     0x210
#define OFF_IDT_ERS_TORQUE             0x22C

#define OFF_CM_CAR_UNIQUE_ID           0x20
#define OFF_CM_CAR_TYPE                0x24
#define OFF_CM_ICINP                   0xE8

#define OFF_ICINP_CAR_SPEED            0x84
#define OFF_ICINP_ACTUAL_THROTTLE      0x16C
#define OFF_ICINP_ACTUAL_BRAKE         0x170
#define OFF_ICINP_RAW_THROTTLE         0x174
#define OFF_ICINP_BRAKE                0x178

#define OFF_SC_GEARS_SOURCE            0x80
#define OFF_SC_WIND_SOURCE             0x108
#define OFF_SC_SHIFTING                0x1B1
#define OFF_SC_IS_PLAYER               0x1E0

#define OFF_IL2CPP_ARRAY_LEN           0x18
#define OFF_IL2CPP_ARRAY_DATA          0x20

#define TEAM_COUNT 21
#define MAX_ACTIVE_ONESHOTS 6

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

typedef struct { float x, y, z; } vec3_hfa_t;
typedef void (*as_set_volume_t)(void *as, float vol, void *method_info);
typedef void (*as_void_t)(void *as, void *method_info);
typedef bool (*as_get_bool_t)(void *as, void *method_info);
typedef void (*as_set_float_t)(void *as, float val, void *method_info);
typedef void (*as_set_int_t)(void *as, int32_t val, void *method_info);
typedef bool (*beh_get_bool_t)(void *beh, void *method_info);
typedef void (*beh_set_bool_t)(void *beh, bool val, void *method_info);
typedef vec3_hfa_t (*rb_get_velocity_t)(void *rb, void *method_info);
typedef float (*time_get_scale_t)(void *method_info);
typedef bool (*al_get_pause_t)(void *method_info);
typedef void (*ea_set_sound_levels_t)(void *ea, void *method_info);

typedef void (*orig_ec_filter_t)(void *ec, void *data, int channels, void *method_info);
typedef void (*orig_ec_update_t)(void *ec, float motor_rpm, float max_vol, float lerped_thr, bool upshifted, void *method_info);
typedef void (*orig_ea_void_t)(void *ea, void *method_info);
typedef void (*orig_ea_cam_t)(void *ea, float distance, void *method_info);
typedef void (*orig_ers_contrib_t)(void *idt, float deploy_kw, float regen_kw, void *method_info);
typedef void (*orig_sc_void_t)(void *sc, void *method_info);

typedef struct {
    uint8_t pu_id;
    uint8_t era; // 0 = 2023 GroundEffect, 1 = 2026 ActiveAero
    float eq1_hz, eq1_db, eq1_q;       // Subtle airbox character trim
    float eq2_hz, eq2_db, eq2_q;       // Exhaust collector trim
    float warm_db;                     // Chassis body warmth
    float exhaust_gain;
    float gb_gain;
    float turbo_gain;
    float bov_gain;                    // 2026 no-MGU-H wastegate/BOV flutter
    float mguk_deploy_gain;
    float mguk_regen_gain;
    float upshift_cut_ms;
    float shift_shot_gain;
    float burble_prob;
    float pop_gain;
} team_profile_t;

// Subtle trim & auxiliary balance across all 21 teams (2023 + 2026) mapped to 10 PUs:
//   2023 Ground Effect: 0=Mercedes(FW47), 1=Ferrari(SF25), 2=Honda(RB21), 3=McLaren(MCL39), 4=Renault(A525)
//   2026 Active Aero:   5=Mercedes(W17), 6=Ferrari(SF26), 7=RedBullFord(RB22), 8=Honda(AMR26), 9=Audi(R26)
static const team_profile_t g_team_profiles[TEAM_COUNT] = {
    // ── 2023 Ground Effect (F1 25 cockpit banks with baked gearbox & turbo — preserve native mastering) ──
    // 0: 2023 Mercedes W14 -> PU 0 (Mercedes FW47)
    {0, 0,  740.f, 0.0f, 1.5f,  2300.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  20.f, 0.88f, 0.24f, 0.84f},
    // 1: 2023 Ferrari SF-23 -> PU 1 (Ferrari SF25 F1 25)
    {1, 0, 1050.f, 0.0f, 1.6f,  2650.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  21.f, 0.94f, 0.42f, 0.92f},
    // 2: 2023 Red Bull RB19 -> PU 2 (Honda RB21 F1 25)
    {2, 0,  580.f, 0.0f, 1.5f,  2050.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  22.f, 1.04f, 0.72f, 1.04f},
    // 3: 2023 Aston Martin AMR23 -> PU 0 (Mercedes FW47)
    {0, 0,  540.f, 0.0f, 1.4f,  1950.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  20.f, 0.88f, 0.28f, 0.86f},
    // 4: 2023 Williams FW45 -> PU 0 (Mercedes FW47)
    {0, 0,  890.f, 0.0f, 1.6f,  2450.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  20.f, 0.88f, 0.28f, 0.86f},
    // 5: 2023 McLaren MCL60 -> PU 3 (McLaren MCL39 F1 25 dedicated)
    {3, 0, 1250.f, 0.0f, 1.7f,  2800.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  21.f, 0.92f, 0.34f, 0.88f},
    // 6: 2023 Alpine A523 -> PU 4 (Renault A525 F1 25 dedicated)
    {4, 0,  860.f, 0.0f, 1.8f,  2950.f, 0.0f, 1.5f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  22.f, 0.96f, 0.48f, 0.96f},
    // 7: 2023 AlphaTauri AT04 -> PU 2 (Honda RB21 F1 25)
    {2, 0,  680.f, 0.0f, 1.6f,  2250.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  22.f, 1.02f, 0.68f, 1.00f},
    // 8: 2023 Haas VF-23 -> PU 1 (Ferrari SF25 F1 25)
    {1, 0,  460.f, 0.0f, 1.4f,  2100.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  21.f, 0.94f, 0.44f, 0.92f},
    // 9: 2023 Alfa Romeo C43 -> PU 1 (Ferrari SF25 F1 25)
    {1, 0, 1200.f, 0.0f, 1.7f,  2850.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.00f, 0.00f, 0.00f,  0.00f, 0.00f,  21.f, 0.92f, 0.38f, 0.90f},

    // ── 2026 Active Aero (NO MGU-H: loud un-muffled bark, real BOV flutter, strong 350kW MGU-K) ──
    // 10: 2026 Mercedes W17 -> PU 5 (Mercedes W17)
    {5, 1,  760.f, 0.0f, 1.5f,  2650.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.24f, 0.22f, 0.34f,  0.24f, 0.26f,  20.f, 0.90f, 0.36f, 0.88f},
    // 11: 2026 Ferrari SF-26 -> PU 6 (Ferrari SF-26)
    {6, 1, 1140.f, 0.0f, 1.6f,  3100.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.20f, 0.36f,  0.25f, 0.28f,  21.f, 0.94f, 0.52f, 0.96f},
    // 12: 2026 Red Bull RB22 (Red Bull Ford) -> PU 7
    {7, 1,  580.f, 0.0f, 1.5f,  2200.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.26f, 0.20f, 0.40f,  0.26f, 0.29f,  22.f, 1.04f, 0.72f, 1.05f},
    // 13: 2026 Aston Martin AMR26 (Honda RA626H) -> PU 8
    {8, 1,  940.f, 0.0f, 1.8f,  2500.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.20f, 0.42f,  0.26f, 0.29f,  22.f, 1.02f, 0.74f, 1.05f},
    // 14: 2026 Williams FW48 -> PU 5 (Mercedes W17)
    {5, 1,  920.f, 0.0f, 1.6f,  2800.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.22f, 0.34f,  0.24f, 0.26f,  20.f, 0.90f, 0.38f, 0.88f},
    // 15: 2026 McLaren MCL40 -> PU 5 (Mercedes W17)
    {5, 1, 1300.f, 0.0f, 1.7f,  3050.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.22f, 0.36f,  0.24f, 0.27f,  21.f, 0.92f, 0.40f, 0.90f},
    // 16: 2026 Alpine A526 -> PU 5 (Mercedes W17)
    {5, 1,  650.f, 0.0f, 1.5f,  2400.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.22f, 0.38f,  0.24f, 0.26f,  21.f, 0.92f, 0.50f, 0.92f},
    // 17: 2026 VCARB 03 (Red Bull Ford) -> PU 7
    {7, 1,  720.f, 0.0f, 1.6f,  2600.f, 0.0f, 1.5f,  0.0f,  1.00f, 0.26f, 0.20f, 0.40f,  0.26f, 0.28f,  22.f, 1.02f, 0.68f, 1.02f},
    // 18: 2026 Audi R26 (Audi AFR 26) -> PU 9
    {9, 1,  480.f, 0.0f, 1.4f,  1950.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.22f, 0.38f,  0.26f, 0.29f,  22.f, 0.96f, 0.58f, 0.98f},
    // 19: 2026 Haas VF-26 -> PU 6 (Ferrari SF-26)
    {6, 1,  480.f, 0.0f, 1.4f,  2300.f, 0.0f, 1.4f,  0.0f,  1.00f, 0.24f, 0.20f, 0.36f,  0.25f, 0.28f,  21.f, 0.94f, 0.50f, 0.96f},
    // 20: 2026 Cadillac MAC-26 -> PU 6 (Ferrari SF-26)
    {6, 1,  540.f, 0.0f, 1.4f,  2450.f, 0.0f, 1.3f,  0.0f,  1.00f, 0.24f, 0.20f, 0.38f,  0.25f, 0.28f,  21.f, 0.94f, 0.52f, 0.96f},
};

typedef struct {
    float exhaust_scale;
    float eq_scale;
    float gb_scale;
    float mguk_scale;
    float turbo_scale;
    float bov_scale;
    float pop_scale;
    float lpf_hz;
    float warm_db;
    float stereo_width;
} cam_profile_t;

// 0 = Exterior/Chase, 1 = TV Pod T-Cam (Broadcast), 2 = Cockpit/Helmet
// T-Cam & Cockpit run flat without EQ coloration so mastered MOD stems sound pure; Chase gently warms exhaust body.
static const cam_profile_t g_cam_profiles[3] = {
    {1.03f, 0.24f, 0.30f, 0.24f, 0.16f, 0.55f, 0.88f, 14500.f, 0.5f, 0.06f},
    {1.00f, 0.00f, 0.45f, 0.68f, 0.46f, 0.72f, 0.92f, 18500.f, 0.0f, 0.04f},
    {0.98f, 0.00f, 0.68f, 0.84f, 0.56f, 0.62f, 0.85f, 18500.f, 0.0f, 0.03f},
};

typedef struct {
    int active;
    int paused;
    int car_id;
    int car_type;
    int gear;
    int cam_mode;
    float brake;
    float rpm;
    float min_rpm;
    float max_rpm;
    float rev_limiter_rpm;
    float throttle;
    float throttle_input;
    float clutch_input;
    float ea_wrpm;
    float turbo_rpm;
    float turbo_press;
    float wastegate;
    float speed_mps;
    float deploy_kw;
    float regen_kw;
    float user_vol;
    uint8_t is_shifting;
    uint8_t shifting_up;
    uint8_t shifting_down;
    uint8_t has_re_telem;
    uint32_t upshift_seq;
    uint32_t downshift_seq;
    int64_t last_update_ns;
} sound_telem_t;

typedef struct {
    float b0, b1, b2, a1, a2;
    float z1, z2;
} biquad_t;

typedef struct {
    const f1_stem_t *stem;
    double pos;
    double pitch;
    float gain;
    int fade_in_smp;
    int total_fade_smp;
    int active;
} oneshot_voice_t;

typedef struct {
    int initialized;
    float dev_sr;
    const f1_voice_bank_t *last_bank;
    int last_team;
    int last_cam;

    double rpm;
    double mod_rpm_smooth;
    double lim_hold_rpm;
    float load;
    float load_snap;
    float throttle_in;
    float brake_smooth;
    float brake_cascade_blend;
    float brk_offset_rpm;
    int was_heavy_brake;
    int coast_brk_hold;
    float speed_mps;
    float turbo_norm;
    float turbo_press;
    float prev_turbo_press;
    float wastegate;
    float deploy_norm;
    float regen_norm;
    float user_vol;
    float master_env;

    // Independent hysteresis trackers for On-Load & Off-Load anchors (double precision avoids >2.7s ULP stairs)
    double on_phase[F1_MAX_ENGINE_BANDS];
    double off_phase[F1_MAX_ENGINE_BANDS];
    int on_lo, on_hi;
    float on_hold_smp;
    int off_lo, off_hi;
    float off_hold_smp;

    // Auxiliary sample playback cursors
    double trans_phase;
    double turbo_phase;
    double mguk_phase;
    double limiter_phase;
    float limiter_blend;

    // Shift ignition cut, rev-match blip, BOV cooldown & anti-sawtooth limiter timers
    uint32_t seen_upshift_seq;
    uint32_t seen_downshift_seq;
    float upshift_timer_s;
    float upshift_dur_s;
    float upshift_lock_s;
    float downshift_cut_s;
    float downshift_blip_s;
    float downshift_blip_total_s;
    float dn_body_env;
    float lp_body_l, lp_body_r;
    float rb_stutter_timer_s;
    int rb_stutter_rem;
    float downshift_pop_delay_s;
    uint8_t downshift_pop_is_rb;
    float post_pop_timer_s;
    float burble_cooldown_s;
    float bov_cooldown_s;
    oneshot_voice_t shots[MAX_ACTIVE_ONESHOTS];

    uint32_t rng;

    biquad_t bq_hpf_l, bq_hpf_r;
    biquad_t bq_warm_l, bq_warm_r;
    biquad_t bq_eq1_l, bq_eq1_r;
    biquad_t bq_eq2_l, bq_eq2_r;
    biquad_t bq_lpf_l, bq_lpf_r;
    float dyn_lpf_z_l, dyn_lpf_z_r;
    float dyn_lpf_cutoff;

    sound_telem_t cached_telem;
} dsp_state_t;

static dsp_state_t g_dsp = {0};

// ── External AC .bank Raw Payloads (per team, per era, or global default) ──
typedef struct {
    uint8_t *bank_bytes;
    size_t bank_size;
    char *guids_txt;
    size_t guids_len;
    char label[64];
} ac_raw_override_t;

static pthread_mutex_t g_bank_sys_lock = PTHREAD_MUTEX_INITIALIZER;
static ac_raw_override_t g_ac_team_raw[TEAM_COUNT];
static ac_raw_override_t g_ac_era23_raw;
static ac_raw_override_t g_ac_era26_raw;
static ac_raw_override_t g_ac_default_raw;

// Permanent lock-free readable decoded cache (freed only on uninstall)
static f1_voice_bank_t *g_pu_slots[AENG_PU_COUNT] = {0};
static f1_voice_bank_t *g_team_ac_slots[TEAM_COUNT] = {0};
static f1_voice_bank_t *g_era23_ac_slot = NULL;
static f1_voice_bank_t *g_era26_ac_slot = NULL;
static f1_voice_bank_t *g_default_ac_slot = NULL;

static _Atomic(f1_voice_bank_t *) g_active_bank = NULL;
static _Atomic(fgr4_engine_t *) g_active_fgr4 = NULL;
static int g_active_fgr4_pu = -1;
static _Atomic(int) g_fgr4_dsp_in_flight = 0;
static atomic_int g_engine_sound_active __attribute__((unused)) = 0; // Single source of truth!
static atomic_int g_bank_ready = 0;

// Background decoder worker (avoids decoding Vorbis/FSB5 on main thread or audio thread!)
static pthread_t g_decode_thread;
static bool g_decode_thread_started = false;
static bool g_decode_thread_stop = false;
static pthread_cond_t g_decode_cond = PTHREAD_COND_INITIALIZER;
static int g_wanted_team_idx = 0;
static int g_applied_team_idx = -1;
static bool g_reload_needed = false;

static atomic_uint_least32_t g_telem_seq = 0;
static sound_telem_t g_telem_shared = {0};
static _Atomic float g_diag_mod_rpm = 0.0f;
static _Atomic float g_diag_brk_blend = 0.0f;

// ── Math & Biquad Helpers ──
static inline float clampf_fast(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

static inline double clampd_fast(double v, double lo, double hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

static inline float smoothstep01(float x) {
    x = clampf_fast(x, 0.0f, 1.0f);
    return x * x * (3.0f - 2.0f * x);
}

static inline float transparent_soft_clip(float x) {
    float a = fabsf(x);
    if (a <= 0.85f) return x;
    float excess = (a - 0.85f) / 0.10f;
    float c = 0.85f + 0.10f * tanhf(excess);
    return (x >= 0.0f) ? clampf_fast(c, 0.0f, 0.95f) : -clampf_fast(c, 0.0f, 0.95f);
}

static inline float fast_randf(uint32_t *state) {
    uint32_t x = *state;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    *state = x;
    return ((float) (x >> 8) * (1.0f / 8388608.0f)) - 1.0f;
}

static int64_t monotonic_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000000000LL + (int64_t) ts.tv_nsec;
}

static void biquad_reset(biquad_t *q) { q->z1 = 0.0f; q->z2 = 0.0f; }

static void biquad_set_peaking(biquad_t *bq, float sr, float freq, float gain_db, float q) {
    if (fabsf(gain_db) < 0.05f || freq <= 10.0f || freq >= 0.45f * sr) {
        bq->b0 = 1.0f; bq->b1 = 0.0f; bq->b2 = 0.0f; bq->a1 = 0.0f; bq->a2 = 0.0f;
        return;
    }
    float w0 = 2.0f * (float) M_PI * freq / sr;
    float A = powf(10.0f, gain_db / 40.0f);
    float alpha = sinf(w0) / (2.0f * q);
    float cw = cosf(w0);
    float a0_inv = 1.0f / (1.0f + alpha / A);
    bq->b0 = (1.0f + alpha * A) * a0_inv;
    bq->b1 = (-2.0f * cw) * a0_inv;
    bq->b2 = (1.0f - alpha * A) * a0_inv;
    bq->a1 = (-2.0f * cw) * a0_inv;
    bq->a2 = (1.0f - alpha / A) * a0_inv;
}

static void biquad_set_lpf(biquad_t *bq, float sr, float cutoff, float q) {
    float fc = clampf_fast(cutoff, 120.0f, 0.45f * sr);
    float w0 = 2.0f * (float) M_PI * fc / sr;
    float alpha = sinf(w0) / (2.0f * q);
    float cw = cosf(w0);
    float a0_inv = 1.0f / (1.0f + alpha);
    float b0 = (1.0f - cw) * 0.5f;
    bq->b0 = b0 * a0_inv;
    bq->b1 = (1.0f - cw) * a0_inv;
    bq->b2 = b0 * a0_inv;
    bq->a1 = (-2.0f * cw) * a0_inv;
    bq->a2 = (1.0f - alpha) * a0_inv;
}

static void biquad_set_hpf(biquad_t *bq, float sr, float cutoff, float q) {
    float fc = clampf_fast(cutoff, 15.0f, 0.40f * sr);
    float w0 = 2.0f * (float) M_PI * fc / sr;
    float alpha = sinf(w0) / (2.0f * q);
    float cw = cosf(w0);
    float a0_inv = 1.0f / (1.0f + alpha);
    float b0 = (1.0f + cw) * 0.5f;
    bq->b0 = b0 * a0_inv;
    bq->b1 = -(1.0f + cw) * a0_inv;
    bq->b2 = b0 * a0_inv;
    bq->a1 = (-2.0f * cw) * a0_inv;
    bq->a2 = (1.0f - alpha) * a0_inv;
}

static inline float biquad_tick(biquad_t *bq, float in) {
    float out = bq->b0 * in + bq->z1;
    bq->z1 = bq->b1 * in - bq->a1 * out + bq->z2;
    bq->z2 = bq->b2 * in - bq->a2 * out;
    if (!isfinite(bq->z1)) bq->z1 = 0.0f;
    if (!isfinite(bq->z2)) bq->z2 = 0.0f;
    return out;
}

static int resolve_team_index(int car_id, int car_type) {
    if (car_id >= 0 && car_id < TEAM_COUNT * 2) return car_id / 2;
    return (car_type == 1) ? 10 : 0;
}

// ── Lock-Free Telemetry Exchange ──
__attribute__((unused)) static void publish_telemetry(const sound_telem_t *t) {
    uint32_t s = atomic_load_explicit(&g_telem_seq, memory_order_relaxed);
    atomic_store_explicit(&g_telem_seq, s + 1u, memory_order_relaxed);
    atomic_thread_fence(memory_order_release);
    g_telem_shared = *t;
    atomic_thread_fence(memory_order_release);
    atomic_store_explicit(&g_telem_seq, s + 2u, memory_order_release);
}

static void read_telemetry_audio(sound_telem_t *out) {
    for (int retry = 0; retry < 3; retry++) {
        uint32_t s1 = atomic_load_explicit(&g_telem_seq, memory_order_acquire);
        if (s1 & 1u) continue;
        sound_telem_t snap = g_telem_shared;
        atomic_thread_fence(memory_order_acquire);
        uint32_t s2 = atomic_load_explicit(&g_telem_seq, memory_order_acquire);
        if (s1 == s2) { *out = snap; return; }
    }
}

// ── Background Bank Decoder Worker ──
static void retire_fgr4_engine(fgr4_engine_t *old_eng) {
    if (!old_eng) return;
    for (int i = 0; i < 400; i++) {
        if (atomic_load_explicit(&g_fgr4_dsp_in_flight, memory_order_acquire) == 0) break;
        struct timespec ts = { 0, 1000000L };
        nanosleep(&ts, NULL);
    }
    fgr4_engine_free(old_eng);
}

#ifndef FMOD_HOST_TEST
static void clear_active_fgr4_for_reload(void) {
    pthread_mutex_lock(&g_bank_sys_lock);
    fgr4_engine_t *old_eng = atomic_exchange_explicit(&g_active_fgr4, NULL, memory_order_acq_rel);
    g_active_fgr4_pu = -1;
    pthread_mutex_unlock(&g_bank_sys_lock);
    retire_fgr4_engine(old_eng);
}
#endif

static f1_voice_bank_t *resolve_ac_override_locked(int team_idx) {
    if (team_idx < 0 || team_idx >= TEAM_COUNT) team_idx = 0;
    const team_profile_t *tp = &g_team_profiles[team_idx];

    // 1. Specific team AC .bank override
    if (g_team_ac_slots[team_idx] && g_team_ac_slots[team_idx]->valid) {
        return g_team_ac_slots[team_idx];
    }
    if (g_ac_team_raw[team_idx].bank_bytes) {
        f1_voice_bank_t *b = fmod_bank_decode_ac_file(
            g_ac_team_raw[team_idx].bank_bytes, g_ac_team_raw[team_idx].bank_size,
            g_ac_team_raw[team_idx].guids_txt, g_ac_team_raw[team_idx].guids_len,
            g_ac_team_raw[team_idx].label);
        if (b) {
            g_team_ac_slots[team_idx] = b;
            return b;
        }
        // Don't retry malformed bank repeatedly
        free(g_ac_team_raw[team_idx].bank_bytes);
        free(g_ac_team_raw[team_idx].guids_txt);
        memset(&g_ac_team_raw[team_idx], 0, sizeof(ac_raw_override_t));
    }

    // 2. Era AC .bank override (2023.bank / 2026.bank)
    ac_raw_override_t *era_raw = (tp->era == 1) ? &g_ac_era26_raw : &g_ac_era23_raw;
    f1_voice_bank_t **era_slot = (tp->era == 1) ? &g_era26_ac_slot : &g_era23_ac_slot;
    if (*era_slot && (*era_slot)->valid) return *era_slot;
    if (era_raw->bank_bytes) {
        f1_voice_bank_t *b = fmod_bank_decode_ac_file(
            era_raw->bank_bytes, era_raw->bank_size,
            era_raw->guids_txt, era_raw->guids_len, era_raw->label);
        if (b) { *era_slot = b; return b; }
        free(era_raw->bank_bytes);
        free(era_raw->guids_txt);
        memset(era_raw, 0, sizeof(*era_raw));
    }

    // 3. Global default.bank override
    if (g_default_ac_slot && g_default_ac_slot->valid) return g_default_ac_slot;
    if (g_ac_default_raw.bank_bytes) {
        f1_voice_bank_t *b = fmod_bank_decode_ac_file(
            g_ac_default_raw.bank_bytes, g_ac_default_raw.bank_size,
            g_ac_default_raw.guids_txt, g_ac_default_raw.guids_len, g_ac_default_raw.label);
        if (b) { g_default_ac_slot = b; return b; }
        free(g_ac_default_raw.bank_bytes);
        free(g_ac_default_raw.guids_txt);
        memset(&g_ac_default_raw, 0, sizeof(g_ac_default_raw));
    }
    return NULL;
}

static bool activate_team_audio_locked(int target, bool force_reload) {
    if (target < 0 || target >= TEAM_COUNT) target = 0;
    const team_profile_t *tp = &g_team_profiles[target];

    f1_voice_bank_t *ac_bank = resolve_ac_override_locked(target);
    if (ac_bank && ac_bank->valid) {
        fgr4_engine_t *old_eng = atomic_exchange_explicit(&g_active_fgr4, NULL, memory_order_acq_rel);
        g_active_fgr4_pu = -1;
        atomic_store_explicit(&g_active_bank, ac_bank, memory_order_release);
        atomic_store_explicit(&g_bank_ready, 1, memory_order_release);
        g_applied_team_idx = target;
        if (old_eng) {
            pthread_mutex_unlock(&g_bank_sys_lock);
            retire_fgr4_engine(old_eng);
            pthread_mutex_lock(&g_bank_sys_lock);
        }
        LOGI("EngineSound: activated AC voice bank [%s] for teamIdx=%d", ac_bank->label, target);
        return true;
    }

    int pu = (tp->pu_id < AENG_PU_COUNT) ? tp->pu_id : 0;
    if (fmod_bank_get_aeng_version() == AENG_V4_VERSION) {
        fgr4_engine_t *cur_eng = atomic_load_explicit(&g_active_fgr4, memory_order_acquire);
        if (cur_eng && g_active_fgr4_pu == pu && !force_reload) {
            atomic_store_explicit(&g_active_bank, NULL, memory_order_release);
            atomic_store_explicit(&g_bank_ready, 1, memory_order_release);
            g_applied_team_idx = target;
            return true;
        }
        size_t aeng_sz = 0;
        const uint8_t *aeng_blob = fmod_bank_get_aeng_blob(&aeng_sz);
        if (!aeng_blob || aeng_sz < sizeof(fgr4_aeng_hdr_t)) return false;
        pthread_mutex_unlock(&g_bank_sys_lock);
        fgr4_engine_t *next_eng = fgr4_engine_create(aeng_blob, aeng_sz, pu, BANK_SAMPLE_RATE);
        pthread_mutex_lock(&g_bank_sys_lock);
        if (!next_eng) return false;
        if (fmod_bank_get_aeng_blob(NULL) != aeng_blob || fmod_bank_get_aeng_version() != AENG_V4_VERSION) {
            pthread_mutex_unlock(&g_bank_sys_lock);
            fgr4_engine_free(next_eng);
            pthread_mutex_lock(&g_bank_sys_lock);
            return false;
        }
        fgr4_engine_t *old_eng = atomic_exchange_explicit(&g_active_fgr4, next_eng, memory_order_acq_rel);
        g_active_fgr4_pu = pu;
        atomic_store_explicit(&g_active_bank, NULL, memory_order_release);
        atomic_store_explicit(&g_bank_ready, 1, memory_order_release);
        g_applied_team_idx = target;
        if (old_eng) {
            pthread_mutex_unlock(&g_bank_sys_lock);
            retire_fgr4_engine(old_eng);
            pthread_mutex_lock(&g_bank_sys_lock);
        }
        LOGI("EngineSound: activated AENG v4 FGR4 PU=%d for teamIdx=%d", pu, target);
        return true;
    }

    // Built-in legacy AENG v2/v3 fallback
    f1_voice_bank_t *bank = g_pu_slots[pu];
    if (!bank || !bank->valid) {
        pthread_mutex_unlock(&g_bank_sys_lock);
        f1_voice_bank_t *decoded = fmod_bank_decode_aeng_pu(pu);
        pthread_mutex_lock(&g_bank_sys_lock);
        if (decoded) {
            if (!g_pu_slots[pu]) g_pu_slots[pu] = decoded;
            else fmod_bank_free(decoded);
            bank = g_pu_slots[pu];
        }
    }
    if (bank && bank->valid) {
        fgr4_engine_t *old_eng = atomic_exchange_explicit(&g_active_fgr4, NULL, memory_order_acq_rel);
        g_active_fgr4_pu = -1;
        atomic_store_explicit(&g_active_bank, bank, memory_order_release);
        atomic_store_explicit(&g_bank_ready, 1, memory_order_release);
        g_applied_team_idx = target;
        if (old_eng) {
            pthread_mutex_unlock(&g_bank_sys_lock);
            retire_fgr4_engine(old_eng);
            pthread_mutex_lock(&g_bank_sys_lock);
        }
        LOGI("EngineSound: activated legacy voice bank [%s] for teamIdx=%d", bank->label, target);
        return true;
    }
    return false;
}

static void *bank_decoder_worker(void *arg) {
    (void) arg;
    for (;;) {
        pthread_mutex_lock(&g_bank_sys_lock);
        while (!g_decode_thread_stop && !g_reload_needed && g_wanted_team_idx == g_applied_team_idx) {
            pthread_cond_wait(&g_decode_cond, &g_bank_sys_lock);
        }
        if (g_decode_thread_stop) {
            pthread_mutex_unlock(&g_bank_sys_lock);
            break;
        }
        int target = g_wanted_team_idx;
        bool force = g_reload_needed;
        g_reload_needed = false;
        activate_team_audio_locked(target, force);
        pthread_mutex_unlock(&g_bank_sys_lock);
    }
    return NULL;
}

static void ensure_worker_started(void) {
    if (!g_decode_thread_started) {
        g_decode_thread_stop = false;
        if (pthread_create(&g_decode_thread, NULL, bank_decoder_worker, NULL) == 0) {
            g_decode_thread_started = true;
        }
    }
}

__attribute__((unused)) static void request_team_bank_async(int team_idx) {
    if (team_idx < 0 || team_idx >= TEAM_COUNT) return;
    pthread_mutex_lock(&g_bank_sys_lock);
    ensure_worker_started();
    if (g_wanted_team_idx != team_idx) {
        g_wanted_team_idx = team_idx;
        pthread_cond_signal(&g_decode_cond);
    }
    pthread_mutex_unlock(&g_bank_sys_lock);
}

// ── Branchless Wrap-Padded Catmull-Rom Sample Read (Mono or Planar Stereo) ──
static inline float sample_pcm_cubic(const float *p, int frames, double phase) {
    if (!p || frames < 4) return 0.0f;
    double fl = floor(phase);
    int i0 = (int) fl;
    float frac = (float) (phase - fl);
    if (i0 < 0 || i0 >= frames) {
        i0 %= frames;
        if (i0 < 0) i0 += frames;
    }
    float y0 = p[i0 - 1];
    float y1 = p[i0];
    float y2 = p[i0 + 1];
    float y3 = p[i0 + 2];
    float c0 = y1;
    float c1 = 0.5f * (y2 - y0);
    float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
    float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
    return ((c3 * frac + c2) * frac + c1) * frac + c0;
}

static inline void sample_stem_stereo(const f1_stem_t *st, double phase, float *out_l, float *out_r) {
    if (!st || st->frames < 4 || !st->pcm) {
        *out_l = 0.0f;
        *out_r = 0.0f;
        return;
    }
    float sl = sample_pcm_cubic(st->pcm, st->frames, phase);
    float sr = st->pcm_r ? sample_pcm_cubic(st->pcm_r, st->frames, phase) : sl;
    *out_l = sl;
    *out_r = sr;
}

// Unified C1-smooth realistic F1 RPM curve across idle, corners, and straightaways:
// Eliminates discontinuous per-gear kinks ("哆来咪发唆") while mapping Ala Mobile's compressed
// 11,000..14,500 RPM band cleanly onto authentic F1 ~8,980..12,350 RPM stems.
static double map_ala_rpm_to_mod_gear(double ala_rpm, int gear, const f1_voice_bank_t *b) {
    (void) gear;
    if (!b || (b->source_kind != F1_BANK_SRC_AENG_V3 && b->source_kind != F1_BANK_SRC_AC_FMOD)) {
        return ala_rpm;
    }
    double m_idle  = clampd_fast((b->mod_idle_rpm  > 1000.0f) ? (double) b->mod_idle_rpm  : 3950.0, 3600.0, 4200.0);
    double m_shift = clampd_fast((b->mod_shift_rpm > 4000.0f) ? (double) b->mod_shift_rpm : 11800.0, 11400.0, 12100.0);
    double m_limit = clampd_fast((b->mod_limit_rpm > (float) m_shift + 300.0f) ? (double) b->mod_limit_rpm : (m_shift + 750.0),
                                 m_shift + 400.0, 12800.0);

    if (ala_rpm <= 4000.0) {
        double u = clampd_fast((ala_rpm - 1800.0) / 2200.0, 0.0, 1.0);
        return m_idle * (0.70 + 0.30 * u);
    }
    if (ala_rpm <= 13514.0) {
        double u = (ala_rpm - 4000.0) / 9514.0;
        return m_idle + (m_shift - m_idle) * pow(u, 1.45);
    }
    double u = clampd_fast((ala_rpm - 13514.0) / 1486.0, 0.0, 1.0);
    return m_shift + (m_limit - m_shift) * (1.0 - pow(1.0 - u, 1.60));
}

// Phase-locks stems shared between ON and OFF layers when active so partial throttle never self-comb-filters.
static void sync_shared_on_off_phases(const f1_stem_t *on_arr, int n_on,
                                      const f1_stem_t *off_arr, int n_off,
                                      double mod_rpm, dsp_state_t *d) {
    if (!on_arr || !off_arr) return;
    float mr = (float) mod_rpm;
    for (int i = 0; i < n_off; i++) {
        if ((off_arr[i].flags & F1_STEM_FLAG_SHARED_ON_OFF) == 0u) continue;
        bool off_act = (off_arr[i].rpm_max <= off_arr[i].rpm_min) ||
                       (mr >= off_arr[i].rpm_min && mr <= off_arr[i].rpm_max);
        for (int j = 0; j < n_on; j++) {
            if ((on_arr[j].flags & F1_STEM_FLAG_SHARED_ON_OFF) != 0u &&
                on_arr[j].frames == off_arr[i].frames &&
                fabsf(on_arr[j].root_val - off_arr[i].root_val) < 1.0f) {
                bool on_act = (on_arr[j].rpm_max <= on_arr[j].rpm_min) ||
                              (mr >= on_arr[j].rpm_min && mr <= on_arr[j].rpm_max);
                if (on_act) {
                    d->off_phase[i] = d->on_phase[j];
                } else if (off_act) {
                    d->on_phase[j] = d->off_phase[i];
                }
                break;
            }
        }
    }
}

// True stereo FMOD window crossfader (falls back to hysteresis neighbor crossfade if windows unset)
static void eval_rpm_band_layer_stereo(const f1_stem_t *bands, int count, double *phases,
                                       int *io_lo, int *io_hi, float *io_hold_smp,
                                       double mod_rpm, float sr, double sr_scale,
                                       float *out_l, float *out_r, bool *out_any_stereo) {
    *out_l = 0.0f;
    *out_r = 0.0f;
    *out_any_stereo = false;
    if (!bands || count <= 0) return;
    const float mr = (float) mod_rpm;

    // 1. FMOD PMLB window mode (used by AENG v3 MOD banks)
    if (bands[0].rpm_max > bands[0].rpm_min) {
        float sum_l = 0.0f, sum_r = 0.0f, sum_w2 = 0.0f;
        bool used_stereo = false;
        float top_end = bands[0].rpm_max;
        int top_idx = 0;
        for (int i = 0; i < count; i++) {
            if (bands[i].rpm_max > top_end) {
                top_end = bands[i].rpm_max;
                top_idx = i;
            }
        }

        for (int i = 0; i < count; i++) {
            const f1_stem_t *b = &bands[i];
            float w = 0.0f;
            if (mr >= b->rpm_min && mr <= b->rpm_max) {
                float w_in = 1.0f;
                if (b->rpm_fade_in > b->rpm_min + 1.0f && mr < b->rpm_fade_in) {
                    float u = clampf_fast((mr - b->rpm_min) / (b->rpm_fade_in - b->rpm_min), 0.0f, 1.0f);
                    w_in = sinf(u * (float) (M_PI * 0.5));
                }
                float w_out = 1.0f;
                if (b->rpm_max > b->rpm_fade_out + 1.0f && mr > b->rpm_fade_out) {
                    float u = clampf_fast((b->rpm_max - mr) / (b->rpm_max - b->rpm_fade_out), 0.0f, 1.0f);
                    w_out = sinf(u * (float) (M_PI * 0.5));
                }
                w = w_in * w_out;
            }
            if (w <= 1e-4f) continue;

            double pitch = (b->flags & F1_STEM_FLAG_FIXED_PITCH)
                ? sr_scale
                : clampd_fast((mod_rpm / fmax((double) b->root_val, 800.0)) * sr_scale, 0.42, 1.65);
            float sl = 0.0f, sright = 0.0f;
            sample_stem_stereo(b, phases[i], &sl, &sright);
            if (b->channels >= 2) used_stereo = true;
            sl *= b->gain_scale;
            sright *= b->gain_scale;
            phases[i] += pitch;
            if (phases[i] >= (double) b->frames) phases[i] -= (double) b->frames;

            sum_l += w * sl;
            sum_r += w * sright;
            sum_w2 += w * w;
        }

        if (sum_w2 > 1e-6f) {
            float norm = (sum_w2 > 0.20f) ? (1.0f / sqrtf(sum_w2)) : 1.0f;
            *out_l = sum_l * norm;
            *out_r = sum_r * norm;
            *out_any_stereo = used_stereo;
            return;
        }

        // Edge guard outside min..max windows: pin safely to bottom or top stem
        int fb = (mr > bands[0].rpm_min) ? top_idx : 0;
        const f1_stem_t *b = &bands[fb];
        double pitch = (b->flags & F1_STEM_FLAG_FIXED_PITCH)
            ? sr_scale
            : clampd_fast((mod_rpm / fmax((double) b->root_val, 800.0)) * sr_scale, 0.42, 1.65);
        float sl = 0.0f, sright = 0.0f;
        sample_stem_stereo(b, phases[fb], &sl, &sright);
        phases[fb] += pitch;
        if (phases[fb] >= (double) b->frames) phases[fb] -= (double) b->frames;
        *out_l = sl * b->gain_scale;
        *out_r = sright * b->gain_scale;
        *out_any_stereo = (b->channels >= 2);
        return;
    }

    // 2. Legacy hysteresis neighbor crossfader (AENG v2 / raw external .bank)
    if (count == 1) {
        double pitch = (bands[0].flags & F1_STEM_FLAG_FIXED_PITCH)
            ? sr_scale
            : clampd_fast((mod_rpm / fmax((double) bands[0].root_val, 800.0)) * sr_scale, 0.35, 2.2);
        float sl = 0.0f, sright = 0.0f;
        sample_stem_stereo(&bands[0], phases[0], &sl, &sright);
        phases[0] += pitch;
        if (phases[0] >= (double) bands[0].frames) phases[0] -= (double) bands[0].frames;
        *out_l = sl * bands[0].gain_scale;
        *out_r = sright * bands[0].gain_scale;
        *out_any_stereo = (bands[0].channels >= 2);
        return;
    }

    float min_r = bands[0].root_val;
    float max_r = bands[count - 1].root_val;
    float cl_rpm = clampf_fast(mr, min_r, max_r);

    int ideal_lo = count - 1, ideal_hi = count - 1;
    if (cl_rpm <= min_r) {
        ideal_lo = ideal_hi = 0;
    } else {
        for (int i = 0; i < count - 1; i++) {
            if (cl_rpm >= bands[i].root_val && cl_rpm <= bands[i + 1].root_val) {
                ideal_lo = i;
                ideal_hi = i + 1;
                break;
            }
        }
    }

    if (*io_hi >= count || *io_lo >= count || (*io_lo == 0 && *io_hi == 0 && ideal_hi > 1)) {
        *io_lo = ideal_lo;
        *io_hi = ideal_hi;
    }
    int gap = abs(ideal_hi - *io_hi);
    int g2 = abs(ideal_lo - *io_lo);
    if (g2 > gap) gap = g2;
    bool multi_jump = gap > 1;
    bool escape = (cl_rpm > bands[*io_hi].root_val * 1.24f) || (cl_rpm < bands[*io_lo].root_val * 0.78f);
    if (*io_hold_smp > 0.0f) *io_hold_smp -= 1.0f;

    if (ideal_lo != *io_lo || ideal_hi != *io_hi) {
        bool pass_hyst = true;
        if (ideal_hi > *io_hi) pass_hyst = cl_rpm > (bands[*io_hi].root_val + 140.0f);
        else if (ideal_hi < *io_hi) pass_hyst = cl_rpm < (bands[*io_lo].root_val - 140.0f);
        if (multi_jump || escape || (*io_hold_smp <= 0.0f && pass_hyst)) {
            *io_lo = ideal_lo;
            *io_hi = ideal_hi;
            *io_hold_smp = sr * 0.028f;
        }
    }

    int lo = *io_lo;
    int hi = *io_hi;
    double p_lo = (bands[lo].flags & F1_STEM_FLAG_FIXED_PITCH)
        ? sr_scale
        : clampd_fast((mod_rpm / fmax((double) bands[lo].root_val, 800.0)) * sr_scale, 0.35, 2.2);
    double p_hi = (bands[hi].flags & F1_STEM_FLAG_FIXED_PITCH)
        ? sr_scale
        : clampd_fast((mod_rpm / fmax((double) bands[hi].root_val, 800.0)) * sr_scale, 0.35, 2.2);

    float s_lo_l = 0.0f, s_lo_r = 0.0f;
    float s_hi_l = 0.0f, s_hi_r = 0.0f;
    sample_stem_stereo(&bands[lo], phases[lo], &s_lo_l, &s_lo_r);
    s_lo_l *= bands[lo].gain_scale;
    s_lo_r *= bands[lo].gain_scale;
    if (hi == lo) {
        s_hi_l = s_lo_l;
        s_hi_r = s_lo_r;
    } else {
        sample_stem_stereo(&bands[hi], phases[hi], &s_hi_l, &s_hi_r);
        s_hi_l *= bands[hi].gain_scale;
        s_hi_r *= bands[hi].gain_scale;
    }

    phases[lo] += p_lo;
    if (phases[lo] >= (double) bands[lo].frames) phases[lo] -= (double) bands[lo].frames;
    if (hi != lo) {
        phases[hi] += p_hi;
        if (phases[hi] >= (double) bands[hi].frames) phases[hi] -= (double) bands[hi].frames;
    }

    *out_any_stereo = (bands[lo].channels >= 2) || (bands[hi].channels >= 2);
    if (hi == lo) {
        *out_l = s_lo_l;
        *out_r = s_lo_r;
        return;
    }
    float span = bands[hi].root_val - bands[lo].root_val;
    float u = clampf_fast((cl_rpm - bands[lo].root_val) / (span > 1.0f ? span : 1.0f), 0.0f, 1.0f);
    float ang = u * (float) (M_PI * 0.5);
    float ca = cosf(ang);
    float sa = sinf(ang);
    *out_l = ca * s_lo_l + sa * s_hi_l;
    *out_r = ca * s_lo_r + sa * s_hi_r;
}

static void trigger_oneshot(dsp_state_t *d, const f1_stem_t *arr, int count, float gain, float pitch_spread) {
    if (!arr || count <= 0 || gain <= 1e-4f) return;
    int pick = (int) (((0.5f + 0.5f * fast_randf(&d->rng)) * (float) count));
    if (pick < 0) pick = 0;
    if (pick >= count) pick = count - 1;
    const f1_stem_t *st = &arr[pick];
    if (st->frames < 16 || !st->pcm) return;

    int slot = 0;
    for (int i = 0; i < MAX_ACTIVE_ONESHOTS; i++) {
        if (!d->shots[i].active) { slot = i; break; }
    }
    float jitter = 1.0f + fast_randf(&d->rng) * pitch_spread;
    d->shots[slot].stem = st;
    d->shots[slot].pos = 0.0;
    d->shots[slot].pitch = clampd_fast((double) jitter * ((double) BANK_SAMPLE_RATE / (double) d->dev_sr), 0.72, 1.32);
    d->shots[slot].gain = gain;
    d->shots[slot].fade_in_smp = 0;
    d->shots[slot].total_fade_smp = (int) (d->dev_sr * 0.004f); // 4ms anti-click attack
    d->shots[slot].active = 1;
}

static void dsp_reconfigure_filters(dsp_state_t *d, const team_profile_t *tp, const cam_profile_t *cp, bool is_mod_bank) {
    float sr = d->dev_sr;
    float mod_scale = is_mod_bank ? cp->eq_scale : 1.0f;
    float hpf_hz = is_mod_bank ? 25.0f : 30.0f;
    float warm_hz = is_mod_bank ? 210.0f : 225.0f;
    biquad_set_hpf(&d->bq_hpf_l, sr, hpf_hz, 0.707f);
    biquad_set_hpf(&d->bq_hpf_r, sr, hpf_hz, 0.707f);
    biquad_set_peaking(&d->bq_warm_l, sr, warm_hz, tp->warm_db * mod_scale + cp->warm_db, 1.05f);
    biquad_set_peaking(&d->bq_warm_r, sr, warm_hz, tp->warm_db * mod_scale + cp->warm_db, 1.05f);
    biquad_set_peaking(&d->bq_eq1_l, sr, tp->eq1_hz, tp->eq1_db * mod_scale, tp->eq1_q);
    biquad_set_peaking(&d->bq_eq1_r, sr, tp->eq1_hz, tp->eq1_db * mod_scale, tp->eq1_q);
    biquad_set_peaking(&d->bq_eq2_l, sr, tp->eq2_hz, tp->eq2_db * mod_scale, tp->eq2_q);
    biquad_set_peaking(&d->bq_eq2_r, sr, tp->eq2_hz, tp->eq2_db * mod_scale, tp->eq2_q);
    biquad_set_lpf(&d->bq_lpf_l, sr, cp->lpf_hz, 0.707f);
    biquad_set_lpf(&d->bq_lpf_r, sr, cp->lpf_hz, 0.707f);
}

void engine_sound_dsp_process(float *out_buf, int frames, int channels, float sample_rate,
                              const f1_voice_bank_t *override_bank,
                              const void *telem_override_ptr) {
    dsp_state_t *d = &g_dsp;
    if (!d->initialized || fabsf(d->dev_sr - sample_rate) > 1.0f) {
        memset(d, 0, sizeof(*d));
        d->initialized = 1;
        d->dev_sr = (sample_rate >= 8000.0f && sample_rate <= 192000.0f) ? sample_rate : BANK_SAMPLE_RATE;
        d->last_team = -1;
        d->last_cam = -1;
        d->rng = 0x9E3779B9u;
        d->rpm = 4200.0;
        d->mod_rpm_smooth = 4000.0;
        d->lim_hold_rpm = 4200.0;
        d->dyn_lpf_cutoff = 14000.0f;
        biquad_reset(&d->bq_hpf_l);  biquad_reset(&d->bq_hpf_r);
        biquad_reset(&d->bq_warm_l); biquad_reset(&d->bq_warm_r);
        biquad_reset(&d->bq_eq1_l);  biquad_reset(&d->bq_eq1_r);
        biquad_reset(&d->bq_eq2_l);  biquad_reset(&d->bq_eq2_r);
        biquad_reset(&d->bq_lpf_l);  biquad_reset(&d->bq_lpf_r);
    }

    if (!telem_override_ptr && atomic_load_explicit(&g_engine_sound_active, memory_order_acquire) == 0) {
        memset(out_buf, 0, (size_t) frames * (size_t) channels * sizeof(float));
        return;
    }

    if (!override_bank) {
        atomic_fetch_add_explicit(&g_fgr4_dsp_in_flight, 1, memory_order_acq_rel);
        fgr4_engine_t *fg = atomic_load_explicit(&g_active_fgr4, memory_order_acquire);
        if (fg) {
            if (telem_override_ptr) {
                d->cached_telem = *(const sound_telem_t *) telem_override_ptr;
            } else {
                read_telemetry_audio(&d->cached_telem);
            }
            const sound_telem_t *t = &d->cached_telem;
            int64_t now_ns = monotonic_ns();
            bool alive = (t->active != 0) && (t->paused == 0) &&
                         (telem_override_ptr != NULL || (t->last_update_ns > 0 && (now_ns - t->last_update_ns) < 350000000LL));
            float sr_use = (sample_rate >= 8000.0f && sample_rate <= 192000.0f) ? sample_rate : BANK_SAMPLE_RATE;
            fgr4_telem_t ft = {
                .alive = alive,
                .gear_raw = t->gear,
                .speed_mps = t->speed_mps,
                .raw_rpm = t->rpm,
                .throttle = t->throttle,
                .throttle_input = t->throttle_input,
                .rev_limiter_rpm = t->rev_limiter_rpm,
                .user_vol = clampf_fast(t->user_vol, 0.0f, 1.5f),
                .is_shifting = (t->is_shifting != 0),
                .centered_mix = false,
            };
            fgr4_engine_process(fg, out_buf, frames, channels, sr_use, &ft);
            fgr4_diag_t fd;
            fgr4_engine_get_diag(fg, &fd);
            atomic_store_explicit(&g_diag_mod_rpm, fd.f1_rpm, memory_order_relaxed);
            atomic_store_explicit(&g_diag_brk_blend, fd.f1_throttle, memory_order_relaxed);
            atomic_fetch_sub_explicit(&g_fgr4_dsp_in_flight, 1, memory_order_acq_rel);
            return;
        }
        atomic_fetch_sub_explicit(&g_fgr4_dsp_in_flight, 1, memory_order_acq_rel);
    }

    const f1_voice_bank_t *bank = override_bank ? override_bank
                                                : atomic_load_explicit(&g_active_bank, memory_order_acquire);
    if (!bank || !bank->valid) {
        memset(out_buf, 0, (size_t) frames * (size_t) channels * sizeof(float));
        return;
    }

    if (telem_override_ptr) {
        d->cached_telem = *(const sound_telem_t *) telem_override_ptr;
    } else {
        read_telemetry_audio(&d->cached_telem);
    }
    const sound_telem_t *t = &d->cached_telem;
    int64_t now_ns = monotonic_ns();
    bool alive = (t->active != 0) && (t->paused == 0) &&
                 (telem_override_ptr != NULL || (t->last_update_ns > 0 && (now_ns - t->last_update_ns) < 350000000LL));

    int team_idx = resolve_team_index(t->car_id, t->car_type);
    int cam_idx = (t->cam_mode >= 0 && t->cam_mode <= 2) ? t->cam_mode : 0;
    const team_profile_t *tp = &g_team_profiles[team_idx];
    const cam_profile_t *cp = &g_cam_profiles[cam_idx];
    bool is_mod_bank = (bank->source_kind == F1_BANK_SRC_AENG_V3 || bank->source_kind == F1_BANK_SRC_AC_FMOD);

    if (bank != d->last_bank) {
        d->last_bank = bank;
        d->on_lo = d->on_hi = 0;
        d->off_lo = d->off_hi = 0;
        d->on_hold_smp = d->off_hold_smp = 0.0f;
        memset(d->on_phase, 0, sizeof(d->on_phase));
        memset(d->off_phase, 0, sizeof(d->off_phase));
        memset(d->shots, 0, sizeof(d->shots));
        d->trans_phase = d->turbo_phase = d->mguk_phase = d->limiter_phase = 0.0;
        d->upshift_timer_s = 0.0f;
        d->upshift_lock_s = 0.0f;
        d->downshift_cut_s = 0.0f;
        d->downshift_blip_s = 0.0f;
        d->downshift_blip_total_s = 0.0f;
        d->dn_body_env = 0.0f;
        d->lp_body_l = d->lp_body_r = 0.0f;
        d->rb_stutter_rem = 0;
        d->rb_stutter_timer_s = 0.0f;
        d->downshift_pop_delay_s = 0.0f;
        d->downshift_pop_is_rb = 0u;
        d->post_pop_timer_s = 0.0f;
        d->brake_cascade_blend = 0.0f;
        d->coast_brk_hold = 0;
        d->bov_cooldown_s = 0.0f;
        d->last_team = -1;
    }
    if (team_idx != d->last_team || cam_idx != d->last_cam) {
        dsp_reconfigure_filters(d, tp, cp, is_mod_bank);
        d->last_team = team_idx;
        d->last_cam = cam_idx;
    }

    // Event triggers from telemetry counters (subtle mechanical clicks & torque cut — NO fake explosions)
    if (alive && t->upshift_seq != d->seen_upshift_seq) {
        d->seen_upshift_seq = t->upshift_seq;
        d->upshift_dur_s = tp->upshift_cut_ms * 0.001f;
        d->upshift_timer_s = d->upshift_dur_s;
        d->upshift_lock_s = 0.012f; // crisp 12ms guard if game updates gear 1 tick before RPM
        d->downshift_cut_s = 0.0f;
        d->downshift_blip_s = 0.0f;
        d->rb_stutter_rem = 0;
        d->downshift_pop_delay_s = 0.0f;
        d->downshift_pop_is_rb = 0u;
        d->post_pop_timer_s = 0.0f;
        if (bank->gear_up_count > 0) {
            trigger_oneshot(d, bank->gear_up, bank->gear_up_count,
                            tp->shift_shot_gain * 0.78f * fmaxf(0.55f, cp->exhaust_scale), 0.03f);
        }
    }
    if (alive && t->downshift_seq != d->seen_downshift_seq) {
        d->seen_downshift_seq = t->downshift_seq;
        d->downshift_cut_s = 0.016f;
        d->downshift_blip_s = 0.110f;
        d->downshift_blip_total_s = 0.110f;
        d->dn_body_env = 1.0f;
        d->brk_offset_rpm *= 0.65f;
        if (bank->gear_down_count > 0) {
            trigger_oneshot(d, bank->gear_down, bank->gear_down_count,
                            tp->shift_shot_gain * 0.76f * fmaxf(0.55f, cp->exhaust_scale), 0.04f);
        }
        bool is_rb_honda = (tp->pu_id == 2 || tp->pu_id == 7 || tp->pu_id == 8);
        bool has_follow_pop = (tp->pu_id == 1 || tp->pu_id == 3 || tp->pu_id == 4 ||
                               tp->pu_id == 6 || tp->pu_id == 9);
        if (bank->backfire_count > 0 && d->mod_rpm_smooth > 5000.0f) {
            d->downshift_pop_delay_s = 0.028f; // 28 ms stagger avoids sample-0 collision with gear_down
            d->downshift_pop_is_rb = is_rb_honda ? 1u : 0u;
            if (is_rb_honda) {
                d->rb_stutter_rem = (d->brake_smooth > 0.14f || d->mod_rpm_smooth > 7800.0f) ? 3 : 2;
                d->rb_stutter_timer_s = 0.068f + 0.016f * (0.5f + 0.5f * fast_randf(&d->rng));
                d->post_pop_timer_s = 0.0f;
                d->burble_cooldown_s = 0.24f;
            } else if (has_follow_pop) {
                d->post_pop_timer_s = 0.088f;
                d->burble_cooldown_s = 0.20f;
            } else {
                d->post_pop_timer_s = 0.0f;
                d->burble_cooldown_s = 0.20f;
            }
        } else {
            d->downshift_pop_delay_s = 0.0f;
        }
    }

    const float buf_dt = (float) frames / d->dev_sr;
    if (d->bov_cooldown_s > 0.0f) d->bov_cooldown_s -= buf_dt;
    float thr_pedal = t->has_re_telem ? clampf_fast(t->throttle_input, 0.0f, 1.0f) : clampf_fast(t->throttle, 0.0f, 1.0f);
    float boost_drop = d->prev_turbo_press - d->turbo_press;
    d->prev_turbo_press = d->turbo_press;
    // BOV flutter fires ONCE per sustained lift-off when boost genuinely decays (never spamming all shot slots)
    if (alive && bank->bov.frames > 0 && tp->bov_gain > 0.05f && d->bov_cooldown_s <= 0.0f &&
        thr_pedal < 0.16f && d->turbo_press > 0.28f && boost_drop > 0.018f && !t->shifting_up) {
        trigger_oneshot(d, &bank->bov, 1,
                        tp->bov_gain * cp->bov_scale * 0.36f * clampf_fast(d->turbo_press, 0.45f, 1.05f),
                        0.05f);
        d->bov_cooldown_s = 0.45f;
    }

    bool use_int = (cam_idx >= 1 && bank->has_separate_int);
    const f1_stem_t *on_arr = use_int ? bank->int_on : (bank->ext_on_count > 0 ? bank->ext_on : bank->int_on);
    int n_on = use_int ? bank->int_on_count : (bank->ext_on_count > 0 ? bank->ext_on_count : bank->int_on_count);
    const f1_stem_t *off_arr = (use_int && bank->int_off_count > 0) ? bank->int_off
                                : (bank->ext_off_count > 0 ? bank->ext_off
                                   : (bank->int_off_count > 0 ? bank->int_off : on_arr));
    int n_off = (use_int && bank->int_off_count > 0) ? bank->int_off_count
                : (bank->ext_off_count > 0 ? bank->ext_off_count
                   : (bank->int_off_count > 0 ? bank->int_off_count : n_on));

    const float sr = d->dev_sr;
    const float dt = 1.0f / sr;
    const double dt_d = 1.0 / (double) sr;
    const double sr_scale_d = (double) BANK_SAMPLE_RATE / (double) sr;

    const float a_env = 1.0f - expf(-dt / 0.015f);
    const float a_fast = 1.0f - expf(-dt / 0.007f);
    const float a_mod_fast = 1.0f - expf(-dt / 0.018f);
    const double a_fast_d = 1.0 - exp(-dt_d / 0.007);
    const double a_mod_blip_d = 1.0 - exp(-dt_d / 0.012);
    const double a_mod_fast_d = 1.0 - exp(-dt_d / 0.018);
    const double a_mod_slow_d = 1.0 - exp(-dt_d / 0.026); // Suppresses rigid wheel-lock & kerb chatter!
    const float a_load_up = 1.0f - expf(-dt / 0.026f);  // Crisp tip-in response
    const float a_load_dn = 1.0f - expf(-dt / 0.090f);  // Smooth 90ms exhaust release (no cockpit snap!)
    const float a_brk_in = 1.0f - expf(-dt / 0.110f);
    const float a_brk_out = 1.0f - expf(-dt / 0.240f);
    const float a_body_dec = 1.0f - expf(-dt / 0.200f);
    const float a_lp185 = clampf_fast(2.0f * (float) M_PI * 185.0f * dt, 0.005f, 0.25f);
    const float a_aux = 1.0f - expf(-dt / 0.024f);

    float target_env = alive ? 1.0f : 0.0f;
    double raw_rpm = alive ? clampd_fast((double) t->rpm, 1800.0, 15500.0) : d->rpm;
    float rev_lim = (t->rev_limiter_rpm >= 11000.0f) ? t->rev_limiter_rpm
                  : ((t->max_rpm > 9000.0f) ? t->max_rpm : 15000.0f);
    float raw_ped = alive ? clampf_fast(thr_pedal, 0.0f, 1.0f) : 0.0f;

    // Anti-sawtooth capture filter for IRDSDrivetrain::FixedUpdate's 15,000 -> 14,250 instantaneous reset:
    // Holds sustained top-end plateau across fast downward drops on limiter while tracking normally if driver lifts or brakes.
    bool on_limiter_band = alive && (t->is_shifting == 0) && (raw_ped > 0.55f) && (raw_rpm >= (double) rev_lim * 0.935);
    double a_lim_dec = 1.0 - exp(-dt_d / (on_limiter_band ? 0.220 : 0.012));
    double a_lim_use = (raw_rpm >= d->lim_hold_rpm) ? a_fast_d : a_lim_dec;

    float target_load = alive ? clampf_fast(t->throttle, 0.0f, 1.0f) : 0.0f;
    float target_brk = alive ? clampf_fast(t->brake, 0.0f, 1.0f) : 0.0f;
    float target_spd = alive ? clampf_fast(t->speed_mps, 0.0f, 120.0f) : 0.0f;
    float target_trpm = alive ? clampf_fast(t->turbo_rpm, 0.0f, 1.35f) : 0.0f;
    float target_tpress = alive ? clampf_fast(t->turbo_press, 0.0f, 1.35f) : 0.0f;
    float target_wg = alive ? clampf_fast(t->wastegate, 0.0f, 1.0f) : 0.0f;
    float ers_scale = (tp->era == 1) ? 350.0f : 120.0f;
    float target_deploy = alive ? clampf_fast(t->deploy_kw / ers_scale, 0.0f, 1.2f) : 0.0f;
    float target_regen = alive ? clampf_fast(t->regen_kw / ers_scale, 0.0f, 1.2f) : 0.0f;
    float target_uvol = alive ? clampf_fast(t->user_vol, 0.0f, 1.0f) : d->user_vol;
    float head_g = (bank->head_gain > 0.05f) ? bank->head_gain : 1.0f;

    for (int f = 0; f < frames; f++) {
        d->master_env += (target_env - d->master_env) * a_env;
        if (!alive && d->master_env < 1e-5f) {
            d->master_env = 0.0f;
            for (int c = 0; c < channels; c++) out_buf[f * channels + c] = 0.0f;
            continue;
        }
        d->lim_hold_rpm += (raw_rpm - d->lim_hold_rpm) * a_lim_use;
        d->rpm = d->lim_hold_rpm;
        float a_ld = (target_load >= d->load) ? a_load_up : a_load_dn;
        d->load += (target_load - d->load) * a_ld;
        d->load_snap = target_load;
        d->throttle_in += (raw_ped - d->throttle_in) * a_ld;
        d->brake_smooth += (target_brk - d->brake_smooth) * a_fast;
        d->speed_mps += (target_spd - d->speed_mps) * a_aux;
        d->turbo_norm += (target_trpm - d->turbo_norm) * a_aux;
        d->turbo_press += (target_tpress - d->turbo_press) * a_aux;
        d->wastegate += (target_wg - d->wastegate) * a_aux;
        d->deploy_norm += (target_deploy - d->deploy_norm) * a_aux;
        d->regen_norm += (target_regen - d->regen_norm) * a_aux;
        d->user_vol += (target_uvol - d->user_vol) * a_env;
        d->dn_body_env *= (1.0f - a_body_dec);

        // 1. Virtual F1 Gearbox, Speed-Proportional Braking Downshifts, & Kerb Filter
        double normal_mod = map_ala_rpm_to_mod_gear(d->rpm, t->gear, bank);
        if (d->upshift_lock_s > 0.0f) {
            if (normal_mod > d->mod_rpm_smooth) normal_mod = d->mod_rpm_smooth;
            d->upshift_lock_s -= dt;
            if (d->upshift_lock_s < 0.0f) d->upshift_lock_s = 0.0f;
        }

        if (alive && (t->gear >= 2) && (d->brake_smooth > 0.08f) && (raw_ped < 0.12f) && (d->speed_mps > 8.0f)) {
            d->coast_brk_hold = 1;
        } else if (!alive || raw_ped >= 0.16f || t->shifting_up || t->gear < 2 || d->speed_mps <= 6.0f) {
            d->coast_brk_hold = 0;
        }

        bool heavy_brake = alive && (t->gear >= 2) && (raw_ped < 0.16f) && (d->speed_mps > 6.5f) &&
                           (d->brake_smooth > 0.08f || d->coast_brk_hold != 0);
        int g_f1 = t->gear - 1;
        if (g_f1 < 1) g_f1 = 1;
        if (g_f1 > 8) g_f1 = 8;
        // Speed-anchored heavy-braking cascade (14,000+..10,000 Ala -> ~11,800..7,350 real F1)
        // Latches entry RPM offset so brake initiation never plunges suddenly to low RPM.
        float pu_shift_ref = (bank->mod_shift_rpm > 4000.0f) ? bank->mod_shift_rpm : 11850.0f;
        float pu_idle_ref = (bank->mod_idle_rpm > 2000.0f) ? bank->mod_idle_rpm : 3950.0f;
        float pu_scale = clampf_fast(pu_shift_ref / 11850.0f, 0.94f, 1.04f);
        float spd_env;
        if (d->speed_mps >= 20.0f) {
            float su = clampf_fast((d->speed_mps - 20.0f) / 66.0f, 0.0f, 1.0f);
            spd_env = (7350.0f + powf(su, 0.85f) * 4450.0f) * pu_scale;
        } else {
            float sl = clampf_fast((d->speed_mps - 6.0f) / 14.0f, 0.0f, 1.0f);
            float slow_floor = fmaxf(pu_idle_ref + 250.0f, 4200.0f);
            spd_env = slow_floor + sl * (7350.0f * pu_scale - slow_floor);
        }

        if (heavy_brake) {
            if (!d->was_heavy_brake) {
                d->was_heavy_brake = 1;
                d->brk_offset_rpm = clampf_fast((float) d->mod_rpm_smooth - spd_env, -1800.0f, 1500.0f);
            }
            d->brk_offset_rpm *= expf(-dt / 0.50f);
            d->brake_cascade_blend += (1.0f - d->brake_cascade_blend) * a_brk_in;
        } else {
            d->was_heavy_brake = 0;
            d->brk_offset_rpm *= expf(-dt / 0.12f);
            d->brake_cascade_blend += (0.0f - d->brake_cascade_blend) * a_brk_out;
        }

        float cascade_mod = clampf_fast(spd_env + d->brk_offset_rpm, 3800.0f, 13200.0f);
        float blip_pitch = 0.0f;
        float blip_norm = 0.0f;
        if (d->downshift_blip_s > 0.0f) {
            float tot_s = (d->downshift_blip_total_s > 1e-4f) ? d->downshift_blip_total_s : 0.110f;
            float bp = clampf_fast(d->downshift_blip_s / tot_s, 0.0f, 1.0f);
            blip_norm = sinf(bp * (float) M_PI);
            float g_frac = clampf_fast((float) g_f1 / 7.0f, 0.0f, 1.0f);
            blip_pitch = (380.0f + 240.0f * g_frac) * blip_norm * d->brake_cascade_blend;
            d->downshift_blip_s -= dt;
            if (d->downshift_blip_s < 0.0f) d->downshift_blip_s = 0.0f;
        }
        double target_mod = normal_mod + (double) d->brake_cascade_blend * (((double) cascade_mod + (double) blip_pitch) - normal_mod);

        double diff_mod = fabs(target_mod - d->mod_rpm_smooth);
        double a_use = (t->is_shifting || d->downshift_blip_s > 0.0f) ? a_mod_blip_d
                     : ((diff_mod > 320.0) ? a_mod_fast_d : a_mod_slow_d);
        d->mod_rpm_smooth += (target_mod - d->mod_rpm_smooth) * a_use;
        double mod_rpm = d->mod_rpm_smooth;

        float on_l = 0.0f, on_r = 0.0f, off_l = 0.0f, off_r = 0.0f;
        bool on_stereo = false, off_stereo = false;
        sync_shared_on_off_phases(on_arr, n_on, off_arr, n_off, mod_rpm, d);
        eval_rpm_band_layer_stereo(on_arr, n_on, d->on_phase, &d->on_lo, &d->on_hi,
                                   &d->on_hold_smp, mod_rpm, sr, sr_scale_d, &on_l, &on_r, &on_stereo);
        eval_rpm_band_layer_stereo(off_arr, n_off, d->off_phase, &d->off_lo, &d->off_hi,
                                   &d->off_hold_smp, mod_rpm, sr, sr_scale_d, &off_l, &off_r, &off_stereo);
        float eff_load = d->load;
        if (blip_norm > 0.0f) {
            float blip_floor = 0.62f * blip_norm;
            if (blip_floor > eff_load) eff_load = blip_floor;
        }

        // Authentic FMOD asymmetric throttle crossfade (W16/FA26 curves: ON rises 0.06..0.88, OFF drops 0.10..0.85)
        float u_on = smoothstep01((eff_load - 0.06f) / 0.80f);
        float u_off = smoothstep01((eff_load - 0.10f) / 0.75f);
        float w_on = sinf(u_on * (float) (M_PI * 0.5));
        float w_off = cosf(u_off * (float) (M_PI * 0.5));
        float norm_w = 1.0f / fmaxf(0.95f, sqrtf(w_on * w_on + w_off * w_off));
        float ice_l = (off_l * w_off + on_l * w_on) * norm_w;
        float ice_r = (off_r * w_off + on_r * w_on) * norm_w;
        bool has_native_stereo = on_stereo || off_stereo;

        // 2. Smooth Top-End Limiter Texture (enabled for BOTH built-in AENG v3 & external AC .bank!)
        if (is_mod_bank && bank->limiter.frames > 0) {
            float lim_trig = (bank->limiter_trigger_rpm > 5000.0f) ? bank->limiter_trigger_rpm : 12650.0f;
            bool at_limiter = (mod_rpm > (double) lim_trig && eff_load > 0.40f);
            float target_lim = at_limiter ? 0.55f : 0.0f;
            d->limiter_blend += (target_lim - d->limiter_blend) * a_mod_fast;
            if (d->limiter_blend > 1e-3f) {
                float lim_l = 0.0f, lim_r = 0.0f;
                sample_stem_stereo(&bank->limiter, d->limiter_phase, &lim_l, &lim_r);
                if (bank->limiter.channels >= 2) has_native_stereo = true;
                double p_lim = (bank->limiter.flags & F1_STEM_FLAG_FIXED_PITCH)
                    ? sr_scale_d
                    : clampd_fast((mod_rpm / fmax((double) bank->limiter.root_val, 8000.0)) * sr_scale_d, 0.80, 1.18);
                d->limiter_phase += p_lim;
                if (d->limiter_phase >= (double) bank->limiter.frames) d->limiter_phase -= (double) bank->limiter.frames;
                ice_l = (1.0f - d->limiter_blend) * ice_l + d->limiter_blend * lim_l * bank->limiter.gain_scale;
                ice_r = (1.0f - d->limiter_blend) * ice_r + d->limiter_blend * lim_r * bank->limiter.gain_scale;
            }
        }

        // 3. Seamless-Shift F1 Ignition / Downshift Torque Cut Dip
        float shift_cut_env = 1.0f;
        if (d->upshift_timer_s > 0.0f) {
            float cut_floor = is_mod_bank ? 0.68f : 0.42f;
            float p = 1.0f - (d->upshift_timer_s / (d->upshift_dur_s > 1e-4f ? d->upshift_dur_s : 0.022f));
            shift_cut_env = (p < 0.42f) ? (1.0f - (1.0f - cut_floor) * sinf(p / 0.42f * (float) (M_PI * 0.5)))
                                        : (cut_floor + (1.0f - cut_floor) * ((p - 0.42f) / 0.58f));
            d->upshift_timer_s -= dt;
            if (d->upshift_timer_s < 0.0f) d->upshift_timer_s = 0.0f;
        } else if (d->downshift_cut_s > 0.0f) {
            float cut_floor = is_mod_bank ? 0.64f : 0.45f;
            float p = 1.0f - (d->downshift_cut_s / 0.016f);
            shift_cut_env = (p < 0.40f) ? (1.0f - (1.0f - cut_floor) * sinf(p / 0.40f * (float) (M_PI * 0.5)))
                                        : (cut_floor + (1.0f - cut_floor) * ((p - 0.40f) / 0.60f));
            d->downshift_cut_s -= dt;
            if (d->downshift_cut_s < 0.0f) d->downshift_cut_s = 0.0f;
        }

        // 4. Camera Weight, Low/Mid Downshift Chest Punch, & Air-Absorption Contour
        ice_l *= shift_cut_env * tp->exhaust_gain;
        ice_r *= shift_cut_env * tp->exhaust_gain;
        d->lp_body_l += (ice_l - d->lp_body_l) * a_lp185;
        d->lp_body_r += (ice_r - d->lp_body_r) * a_lp185;
        float body_boost = 0.16f * d->dn_body_env;
        ice_l += d->lp_body_l * body_boost;
        ice_r += d->lp_body_r * body_boost;
        ice_l = biquad_tick(&d->bq_warm_l, ice_l);
        ice_r = biquad_tick(&d->bq_warm_r, ice_r);
        ice_l = biquad_tick(&d->bq_eq1_l, ice_l);
        ice_l = biquad_tick(&d->bq_eq2_l, ice_l);
        ice_r = biquad_tick(&d->bq_eq1_r, ice_r);
        ice_r = biquad_tick(&d->bq_eq2_r, ice_r);
        ice_l = biquad_tick(&d->bq_lpf_l, ice_l) * cp->exhaust_scale;
        ice_r = biquad_tick(&d->bq_lpf_r, ice_r) * cp->exhaust_scale;

        float rpm01 = clampf_fast(((float) mod_rpm - 3800.0f) / 9000.0f, 0.0f, 1.0f);
        if (!is_mod_bank) {
            float dyn_target = 3600.0f + 5600.0f * d->load_snap + 2800.0f * rpm01;
            if (dyn_target > cp->lpf_hz) dyn_target = cp->lpf_hz;
            d->dyn_lpf_cutoff += (dyn_target - d->dyn_lpf_cutoff) * 0.01f;
            float g_lpf = clampf_fast(2.0f * (float) M_PI * d->dyn_lpf_cutoff * dt, 0.08f, 0.94f);
            d->dyn_lpf_z_l += (ice_l - d->dyn_lpf_z_l) * g_lpf;
            d->dyn_lpf_z_r += (ice_r - d->dyn_lpf_z_r) * g_lpf;
            ice_l = d->dyn_lpf_z_l;
            ice_r = d->dyn_lpf_z_r;
        }

        // 5. Red Bull / Honda Downshift Stutter ("卡痰声") & Staggered Backfire / Overrun Crackle
        if (d->burble_cooldown_s > 0.0f) d->burble_cooldown_s -= dt;
        if (d->downshift_pop_delay_s > 0.0f) {
            d->downshift_pop_delay_s -= dt;
            if (d->downshift_pop_delay_s <= 0.0f) {
                d->downshift_pop_delay_s = 0.0f;
                if (alive && bank->backfire_count > 0) {
                    float bf_gain = tp->pop_gain * fmaxf(0.60f, cp->pop_scale) *
                                    (d->downshift_pop_is_rb ? 0.66f : 0.56f);
                    trigger_oneshot(d, bank->backfire, bank->backfire_count, bf_gain, 0.08f);
                }
            }
        }
        if (d->rb_stutter_rem > 0) {
            d->rb_stutter_timer_s -= dt;
            if (d->rb_stutter_timer_s <= 0.0f) {
                bool is_rb_honda = (tp->pu_id == 2 || tp->pu_id == 7 || tp->pu_id == 8);
                bool use_thump = (bank->gear_down_count > 0 && is_rb_honda && (d->rb_stutter_rem & 1) == 0);
                if (use_thump) {
                    trigger_oneshot(d, bank->gear_down, bank->gear_down_count,
                                    tp->shift_shot_gain * 0.62f * fmaxf(0.55f, cp->exhaust_scale), 0.06f);
                } else if (bank->backfire_count > 0) {
                    float dec_amp = 0.42f + 0.10f * (float) d->rb_stutter_rem;
                    trigger_oneshot(d, bank->backfire, bank->backfire_count,
                                    tp->pop_gain * fmaxf(0.60f, cp->pop_scale) * dec_amp, 0.10f);
                }
                d->rb_stutter_rem--;
                d->rb_stutter_timer_s = 0.048f + 0.022f * (0.5f + 0.5f * fast_randf(&d->rng));
            }
        } else if (d->post_pop_timer_s > 0.0f) {
            d->post_pop_timer_s -= dt;
            if (d->post_pop_timer_s <= 0.0f) {
                d->post_pop_timer_s = 0.0f;
                if (alive && bank->backfire_count > 0) {
                    trigger_oneshot(d, bank->backfire, bank->backfire_count,
                                    tp->pop_gain * fmaxf(0.58f, cp->pop_scale) * 0.48f, 0.09f);
                }
            }
        } else if (alive && bank->backfire_count > 0 && eff_load < 0.15f && mod_rpm > 6200.0 &&
                   d->burble_cooldown_s <= 0.0f && tp->burble_prob > 0.10f) {
            bool is_rb_overrun = (tp->pu_id == 2 || tp->pu_id == 7 || tp->pu_id == 8) && (d->brake_smooth > 0.12f || raw_ped < 0.08f);
            float roll = 0.5f + 0.5f * fast_randf(&d->rng);
            float chance = is_rb_overrun ? (tp->burble_prob * 0.45f) : (tp->burble_prob * 0.025f);
            if (roll < chance) {
                trigger_oneshot(d, bank->backfire, bank->backfire_count,
                                tp->pop_gain * fmaxf(0.55f, cp->pop_scale) * (is_rb_overrun ? 0.46f : 0.34f), 0.10f);
                d->burble_cooldown_s = is_rb_overrun ? 0.14f : 0.24f;
            } else {
                d->burble_cooldown_s = 0.18f;
            }
        }

        // Mix triggered stereo/mono one-shots with smooth 4ms attack fade-in
        float shot_l = 0.0f, shot_r = 0.0f;
        for (int s = 0; s < MAX_ACTIVE_ONESHOTS; s++) {
            oneshot_voice_t *v = &d->shots[s];
            if (!v->active || !v->stem) continue;
            float sl = 0.0f, sright = 0.0f;
            sample_stem_stereo(v->stem, v->pos, &sl, &sright);
            float env_in = 1.0f;
            if (v->fade_in_smp < v->total_fade_smp && v->total_fade_smp > 0) {
                env_in = (float) v->fade_in_smp / (float) v->total_fade_smp;
                v->fade_in_smp++;
            }
            float g = v->gain * v->stem->gain_scale * env_in;
            shot_l += sl * g;
            shot_r += sright * g;
            if (v->stem->channels >= 2) has_native_stereo = true;
            v->pos += v->pitch;
            if (v->pos >= (double) (v->stem->frames - 2)) v->active = 0;
        }

        // 6. Real Sampled Auxiliary Loops (Transmission, Boost-Driven Turbo, 2023/2026 MGU-K)
        float spd_norm = clampf_fast(d->speed_mps / 92.0f, 0.0f, 1.15f);
        float trans_l = 0.0f, trans_r = 0.0f;
        if (bank->trans_count > 0 && d->speed_mps > 3.5f) {
            const f1_stem_t *tr = &bank->trans[0];
            float gear_step = (t->gear >= 2 && t->gear <= 9) ? (0.88f + 0.020f * (float) (t->gear - 1)) : 0.78f;
            double p_tr = clampd_fast(((double) d->speed_mps / fmax((double) tr->root_val, 30.0)) * (double) gear_step * sr_scale_d, 0.25, 1.80);
            float coast_ld = (eff_load < 0.15f && mod_rpm > 5600.0) ? 0.58f : 0.14f;
            float tr_ld = fmaxf(0.18f + 0.82f * eff_load, coast_ld);
            float gate = smoothstep01(spd_norm / 0.10f);
            float tsl = 0.0f, tsr = 0.0f;
            sample_stem_stereo(tr, d->trans_phase, &tsl, &tsr);
            float tg = gate * tr_ld * tp->gb_gain * cp->gb_scale * tr->gain_scale;
            trans_l = tsl * tg;
            trans_r = tsr * tg;
            if (tr->channels >= 2) has_native_stereo = true;
            d->trans_phase += p_tr;
            if (d->trans_phase >= (double) tr->frames) d->trans_phase -= (double) tr->frames;
        }

        // Turbo follows true live boost pressure (turboAirPresure/PSI) & spool — silent at idle!
        float turbo_l = 0.0f, turbo_r = 0.0f;
        if (bank->turbo.frames > 0 && (d->turbo_press > 0.04f || d->turbo_norm > 0.06f)) {
            float t_lvl = smoothstep01((d->turbo_press - 0.04f) / 0.65f) * clampf_fast(0.30f + 0.70f * d->turbo_norm, 0.0f, 1.15f);
            double p_tb = clampd_fast((0.55 + 0.68 * (double) d->turbo_norm) * sr_scale_d, 0.42, 1.65);
            float tbl = 0.0f, tbr = 0.0f;
            sample_stem_stereo(&bank->turbo, d->turbo_phase, &tbl, &tbr);
            float tbg = t_lvl * tp->turbo_gain * cp->turbo_scale * bank->turbo.gain_scale;
            turbo_l = tbl * tbg;
            turbo_r = tbr * tbg;
            if (bank->turbo.channels >= 2) has_native_stereo = true;
            d->turbo_phase += p_tb;
            if (d->turbo_phase >= (double) bank->turbo.frames) d->turbo_phase -= (double) bank->turbo.frames;
        }

        float mguk_l = 0.0f, mguk_r = 0.0f;
        if (bank->mguk.frames > 0 && (d->deploy_norm > 0.01f || d->regen_norm > 0.01f)) {
            float m_pitch = 0.64f + 0.48f * spd_norm + 0.24f * rpm01;
            if (d->regen_norm > d->deploy_norm) m_pitch *= 0.88f;
            float amp = clampf_fast(d->deploy_norm, 0.0f, 1.15f) * tp->mguk_deploy_gain +
                        clampf_fast(d->regen_norm, 0.0f, 1.15f) * tp->mguk_regen_gain;
            float mgl = 0.0f, mgr = 0.0f;
            sample_stem_stereo(&bank->mguk, d->mguk_phase, &mgl, &mgr);
            float mgg = amp * cp->mguk_scale * bank->mguk.gain_scale;
            mguk_l = mgl * mgg;
            mguk_r = mgr * mgg;
            if (bank->mguk.channels >= 2) has_native_stereo = true;
            d->mguk_phase += clampd_fast((double) m_pitch * sr_scale_d, 0.45, 1.85);
            if (d->mguk_phase >= (double) bank->mguk.frames) d->mguk_phase -= (double) bank->mguk.frames;
        }

        // 7. Clean Master Stereo Mix -> DC Block HPF -> Zero-Comb Soft Ceiling
        (void) has_native_stereo;
        float mix_l = (ice_l + shot_l + trans_l + turbo_l + mguk_l) * head_g;
        float mix_r = (ice_r + shot_r + trans_r + turbo_r + mguk_r) * head_g;
        mix_l = biquad_tick(&d->bq_hpf_l, mix_l);
        mix_r = biquad_tick(&d->bq_hpf_r, mix_r);
        float out_l = mix_l * d->master_env * d->user_vol;
        float out_r = mix_r * d->master_env * d->user_vol;

        if (channels == 1) {
            out_buf[f] = transparent_soft_clip(0.5f * (out_l + out_r));
        } else {
            out_buf[f * channels] = transparent_soft_clip(out_l);
            out_buf[f * channels + 1] = transparent_soft_clip(out_r);
            for (int c = 2; c < channels; c++) out_buf[f * channels + c] = 0.0f;
        }
    }
    atomic_store_explicit(&g_diag_mod_rpm, (float) d->mod_rpm_smooth, memory_order_relaxed);
    atomic_store_explicit(&g_diag_brk_blend, d->brake_cascade_blend, memory_order_relaxed);
}

#ifdef FMOD_HOST_TEST
float engine_sound_get_last_mod_rpm(void) {
    return atomic_load_explicit(&g_diag_mod_rpm, memory_order_relaxed);
}
float engine_sound_get_last_brk_blend(void) {
    return atomic_load_explicit(&g_diag_brk_blend, memory_order_relaxed);
}
#endif

#ifndef FMOD_HOST_TEST

// ── IL2CPP Hook Layer (Android Runtime Only) ──
static engine_sound_hook_config_t g_cfg = {0};
static as_set_volume_t g_as_set_volume = NULL;
static as_void_t g_as_play = NULL;
static as_get_bool_t g_as_get_is_playing = NULL;
static as_set_float_t g_as_set_spatial_blend = NULL;
static as_set_int_t g_as_set_spatialize = NULL;
static as_set_int_t g_as_set_bypass_effects = NULL;
static as_set_int_t g_as_set_bypass_listener_effects = NULL;
static as_set_int_t g_as_set_bypass_reverb_zones = NULL;
static as_set_float_t g_as_set_doppler_level = NULL;
static as_set_float_t g_as_set_min_distance = NULL;
static as_set_float_t g_as_set_max_distance = NULL;
static as_set_int_t g_as_set_rolloff_mode = NULL;
static beh_get_bool_t g_beh_get_enabled = NULL;
static beh_set_bool_t g_beh_set_enabled = NULL;
static rb_get_velocity_t g_rb_get_velocity = NULL;
static time_get_scale_t g_time_get_scale = NULL;
static al_get_pause_t g_al_get_pause = NULL;
static ea_set_sound_levels_t g_ea_set_sound_levels = NULL;

static void *g_stub_ec_filter = NULL;
static orig_ec_filter_t g_orig_ec_filter = NULL;
static void *g_stub_ec_update = NULL;
static orig_ec_update_t g_orig_ec_update = NULL;
static void *g_stub_ea_update = NULL;
static orig_ea_void_t g_orig_ea_update = NULL;
static void *g_stub_ea_stop = NULL;
static orig_ea_void_t g_orig_ea_stop = NULL;
static void *g_stub_ea_destroy = NULL;
static orig_ea_void_t g_orig_ea_destroy = NULL;
static void *g_stub_ea_cam = NULL;
static orig_ea_cam_t g_orig_ea_cam = NULL;
static void *g_stub_ers_contrib = NULL;
static orig_ers_contrib_t g_orig_ers_contrib = NULL;
static void *g_stub_sc_gear_shift = NULL;
static orig_sc_void_t g_orig_sc_gear_shift = NULL;
static void *g_stub_sc_wind_sound = NULL;
static orig_sc_void_t g_orig_sc_wind_sound = NULL;
static bool g_hooks_installed = false;

static void *g_player_ea = NULL;
static void *g_player_ec = NULL;
static void *g_player_idt = NULL;
static float g_real_cam_distance = 4.0f;
static bool g_cam_override_applied = false;
static bool g_ec_play_logged = false;
static bool g_sr_logged = false;
static int g_prev_gear = 0;
static uint32_t g_upshift_seq = 0;
static uint32_t g_downshift_seq = 0;
static float g_last_deploy_kw = 0.0f;
static float g_last_regen_kw = 0.0f;
static int64_t g_last_ers_ns = 0;
static int g_last_logged_car_id = -999;

typedef struct { const char *name; uintptr_t base; } mod_find_t;
static int mod_find_cb(struct dl_phdr_info *info, size_t sz, void *arg) {
    (void) sz;
    mod_find_t *m = (mod_find_t *) arg;
    if (info->dlpi_name && strstr(info->dlpi_name, m->name)) {
        m->base = (uintptr_t) info->dlpi_addr;
        return 1;
    }
    return 0;
}
static uintptr_t get_il2cpp_base(void) {
    mod_find_t m = {"libil2cpp.so", 0};
    dl_iterate_phdr(mod_find_cb, &m);
    return m.base;
}

static void aaudio_render_cb(float *stereo_out, int num_frames, int sample_rate) {
    if (!stereo_out || num_frames <= 0) return;
    float sr = (sample_rate >= 8000) ? (float) sample_rate : BANK_SAMPLE_RATE;
    engine_sound_dsp_process(stereo_out, num_frames, 2, sr, NULL, NULL);
}

static void set_source_active(void *as, float vol, bool set_beh, bool beh_enabled) {
    if (!as) return;
    if (g_as_set_volume) g_as_set_volume(as, vol, NULL);
    if (set_beh && g_beh_set_enabled) {
        if (!g_beh_get_enabled || ((bool) g_beh_get_enabled(as, NULL) != beh_enabled)) {
            g_beh_set_enabled(as, beh_enabled, NULL);
        }
    }
}

static void update_ea_stock_sources(void *ea, float vol, bool set_beh, bool beh_enabled) {
    if (!ea) return;
    const uintptr_t arr_offs[2] = { OFF_EA_AUDIO_SRCS_ON, OFF_EA_AUDIO_SRCS_OFF };
    for (int k = 0; k < 2; k++) {
        void *arr_obj = *(void **) ((uint8_t *) ea + arr_offs[k]);
        if (!arr_obj) continue;
        int32_t n = *(int32_t *) ((uint8_t *) arr_obj + OFF_IL2CPP_ARRAY_LEN);
        if (n > 0 && n <= 32) {
            void **arr = (void **) ((uint8_t *) arr_obj + OFF_IL2CPP_ARRAY_DATA);
            for (int i = 0; i < n; i++) set_source_active(arr[i], vol, set_beh, beh_enabled);
        }
    }
    const uintptr_t single_offs[3] = { OFF_EA_TURBO_AS, OFF_EA_ELECTRIC_AS, OFF_EA_TRANSMISSION_AS };
    for (int k = 0; k < 3; k++) {
        void *as = *(void **) ((uint8_t *) ea + single_offs[k]);
        set_source_active(as, vol, set_beh, beh_enabled);
    }
}

static void mute_ea_stock_sources(void *ea, bool disable_beh) {
    update_ea_stock_sources(ea, 0.0f, disable_beh, false);
}

static void restore_audio_source_3d(void *as);

static void restore_ea_stock_sources(void *ea) {
    update_ea_stock_sources(ea, 0.5f, true, true);
    if (g_player_ec) {
        void *this_as = *(void **) ((uint8_t *) g_player_ec + OFF_EC_THIS_AS);
        if (this_as) {
            set_source_active(this_as, 1.0f, true, true);
            restore_audio_source_3d(this_as);
        }
    }
    if (ea && g_ea_set_sound_levels) g_ea_set_sound_levels(ea, NULL);
}

static bool is_player_ea(const void *ea) {
    if (!ea) return false;
    uint8_t player_car = *(const uint8_t *) ((const uint8_t *) ea + OFF_EA_PLAYER_CAR);
    uint8_t replay_car = *(const uint8_t *) ((const uint8_t *) ea + OFF_EA_REPLAY_CAR);
    uint8_t remote_car = *(const uint8_t *) ((const uint8_t *) ea + OFF_EA_REMOTE_PLAYER);
    return player_car != 0 && replay_car == 0 && remote_car == 0;
}

static void lock_audio_source_2d(void *as) {
    if (!as) return;
    if (g_as_set_spatial_blend) g_as_set_spatial_blend(as, 0.0f, NULL);
    if (g_as_set_doppler_level) g_as_set_doppler_level(as, 0.0f, NULL);
    if (g_as_set_rolloff_mode) g_as_set_rolloff_mode(as, 1, NULL); // 1 = Linear
    if (g_as_set_min_distance) g_as_set_min_distance(as, 5000.0f, NULL);
    if (g_as_set_max_distance) g_as_set_max_distance(as, 50000.0f, NULL);
    if (g_as_set_spatialize) g_as_set_spatialize(as, 0, NULL);
    if (g_as_set_bypass_effects) g_as_set_bypass_effects(as, 1, NULL);
    if (g_as_set_bypass_listener_effects) g_as_set_bypass_listener_effects(as, 1, NULL);
    if (g_as_set_bypass_reverb_zones) g_as_set_bypass_reverb_zones(as, 1, NULL);
    if (g_as_set_volume) g_as_set_volume(as, 1.0f, NULL);
}

static void restore_audio_source_3d(void *as) {
    if (!as) return;
    if (g_as_set_spatial_blend) g_as_set_spatial_blend(as, 1.0f, NULL);
    if (g_as_set_doppler_level) g_as_set_doppler_level(as, 1.0f, NULL);
    if (g_as_set_rolloff_mode) g_as_set_rolloff_mode(as, 0, NULL); // 0 = Logarithmic
    if (g_as_set_min_distance) g_as_set_min_distance(as, 1.0f, NULL);
    if (g_as_set_max_distance) g_as_set_max_distance(as, 500.0f, NULL);
    if (g_as_set_bypass_effects) g_as_set_bypass_effects(as, 0, NULL);
    if (g_as_set_bypass_listener_effects) g_as_set_bypass_listener_effects(as, 0, NULL);
    if (g_as_set_bypass_reverb_zones) g_as_set_bypass_reverb_zones(as, 0, NULL);
}

static void ensure_player_ec_alive(void *ea) {
    if (!ea) return;
    void *ec = *(void **) ((uint8_t *) ea + OFF_EA_ENGINE_CREATOR);
    if (!ec) return;
    g_player_ec = ec;
    *(uint8_t *) ((uint8_t *) ec + OFF_EC_IS_PLAYER) = 1;
    if (g_beh_get_enabled && g_beh_set_enabled) {
        if (!g_beh_get_enabled(ec, NULL)) g_beh_set_enabled(ec, true, NULL);
    } else if (g_beh_set_enabled) {
        g_beh_set_enabled(ec, true, NULL);
    }
    void *this_as = *(void **) ((uint8_t *) ec + OFF_EC_THIS_AS);
    if (!this_as) return;
    if (!aaudio_output_has_failed()) {
        set_source_active(this_as, 0.0f, true, false);
        return;
    }
    if (g_beh_get_enabled && g_beh_set_enabled) {
        if (!g_beh_get_enabled(this_as, NULL)) g_beh_set_enabled(this_as, true, NULL);
    }
    lock_audio_source_2d(this_as);
    if (g_as_play && (!g_as_get_is_playing || !g_as_get_is_playing(this_as, NULL))) {
        g_as_play(this_as, NULL);
        if (!g_ec_play_logged) {
            g_ec_play_logged = true;
            LOGI("EngineSound: activated fallback Unity AudioSource Play() (camDist=%.2fm)",
                 g_real_cam_distance);
        }
    }
}

static int map_cam_mode(void) {
    int view_idx = -1;
    bool road_cam = false;
    hud_hide_get_cam_view_state(&view_idx, &road_cam);
    if (road_cam || g_real_cam_distance >= 2.15f) return 0; // Exterior / Chase / Trackside TV
    if (view_idx == 2 || view_idx == 3 || g_real_cam_distance >= 0.95f) return 1; // T-Cam / Bonnet
    return 2; // Cockpit
}

static void hook_ea_on_cam_changed(void *this_ea, float distance, void *method_info) {
    if (is_player_ea(this_ea)) {
        if (isfinite(distance) && distance >= 0.0f) {
            g_real_cam_distance = distance;
        }
        int enabled = atomic_load_explicit(&g_engine_sound_active, memory_order_acquire);
        int bank_ok = atomic_load_explicit(&g_bank_ready, memory_order_acquire);
        if (enabled && bank_ok) {
            // Keep Unity EngineCreator enabled in ALL cameras (chase/TV distance >= 2.0m disables it!)
            g_cam_override_applied = true;
            if (g_orig_ea_cam) g_orig_ea_cam(this_ea, 0.5f, method_info);
            ensure_player_ec_alive(this_ea);
            mute_ea_stock_sources(this_ea, !aaudio_output_has_failed());
            return;
        }
        g_cam_override_applied = false;
    }
    if (g_orig_ea_cam) g_orig_ea_cam(this_ea, distance, method_info);
}

static void hook_ec_on_audio_filter_read(void *this_ec, void *data_arr, int channels, void *method_info) {
    int enabled = atomic_load_explicit(&g_engine_sound_active, memory_order_acquire);
    int bank_ok = atomic_load_explicit(&g_bank_ready, memory_order_acquire);
    bool is_player = (this_ec != NULL) && (*(uint8_t *) ((uint8_t *) this_ec + OFF_EC_IS_PLAYER) != 0);

    if (enabled && bank_ok && is_player && data_arr != NULL && channels >= 1 && channels <= 8) {
        int32_t total = *(int32_t *) ((uint8_t *) data_arr + OFF_IL2CPP_ARRAY_LEN);
        if (total > 0 && total <= 65536 && (total % channels) == 0) {
            float *samples = (float *) ((uint8_t *) data_arr + OFF_IL2CPP_ARRAY_DATA);
            if (!aaudio_output_has_failed()) {
                // Standalone AAudio stream owns DSP rendering; emit silence into Unity mixer.
                memset(samples, 0, (size_t) total * sizeof(float));
                return;
            }
            float sr = *(float *) ((uint8_t *) this_ec + OFF_EC_SAMPLE_RATE);
            if (!isfinite(sr) || sr < 8000.0f || sr > 192000.0f) sr = BANK_SAMPLE_RATE;
            engine_sound_dsp_process(samples, total / channels, channels, sr, NULL, NULL);
            return;
        }
    }
    if (g_orig_ec_filter) g_orig_ec_filter(this_ec, data_arr, channels, method_info);
}

static void hook_ec_update_parameters(void *this_ec, float motor_rpm, float max_vol,
                                        float lerped_thr, bool upshifted, void *method_info) {
    if (this_ec != NULL && *(uint8_t *) ((uint8_t *) this_ec + OFF_EC_IS_PLAYER) != 0) {
        g_player_ec = this_ec;
        int enabled = atomic_load_explicit(&g_engine_sound_active, memory_order_acquire);
        int bank_ok = atomic_load_explicit(&g_bank_ready, memory_order_acquire);
        if (enabled && bank_ok) {
            // Skip original UpdateParameters so Unity cannot overwrite 2D settings or thrash AudioSource.volume
            void *this_as = *(void **) ((uint8_t *) this_ec + OFF_EC_THIS_AS);
            if (!aaudio_output_has_failed()) {
                set_source_active(this_as, 0.0f, true, false);
            } else {
                lock_audio_source_2d(this_as);
            }
            return;
        }
    }
    if (g_orig_ec_update) g_orig_ec_update(this_ec, motor_rpm, max_vol, lerped_thr, upshifted, method_info);
}

static void hook_ea_update(void *this_ea, void *method_info) {
    if (g_orig_ea_update) g_orig_ea_update(this_ea, method_info);
    if (!is_player_ea(this_ea)) return;

    g_player_ea = this_ea;
    void *idt = *(void **) ((uint8_t *) this_ea + OFF_EA_IDT);
    g_player_idt = idt;
    if (!idt) return;

    bool use_aaudio = !aaudio_output_has_failed();
    int enabled = atomic_load_explicit(&g_engine_sound_active, memory_order_acquire);
    int bank_ok = atomic_load_explicit(&g_bank_ready, memory_order_acquire);
    if (enabled && bank_ok) {
        if (!g_cam_override_applied && g_orig_ea_cam) {
            g_cam_override_applied = true;
            g_orig_ea_cam(this_ea, 0.5f, NULL);
        }
        ensure_player_ec_alive(this_ea);
        mute_ea_stock_sources(this_ea, use_aaudio);
    } else if (g_cam_override_applied) {
        g_cam_override_applied = false;
        g_ec_play_logged = false;
        g_sr_logged = false;
        restore_ea_stock_sources(this_ea);
        if (g_orig_ea_cam) g_orig_ea_cam(this_ea, g_real_cam_distance, NULL);
    }

    if (g_ea_set_sound_levels) g_ea_set_sound_levels(this_ea, NULL);
    float sound_engine_vol = *(float *) ((uint8_t *) this_ea + OFF_EA_VOL_REDUCTION_FACTOR);
    float eng_factor = *(float *) ((uint8_t *) idt + OFF_IDT_ENG_VOL_FACTOR);
    if (!isfinite(sound_engine_vol)) sound_engine_vol = 1.0f;
    if (!isfinite(eng_factor) || eng_factor <= 0.0f) eng_factor = 1.0f;

    int paused = 0;
    if (g_time_get_scale && g_time_get_scale(NULL) <= 0.001f) paused = 1;
    if (g_al_get_pause && g_al_get_pause(NULL)) paused = 1;

    int car_id = -1;
    int car_type = (*(uint8_t *) ((uint8_t *) this_ea + OFF_EA_IS_ACTIVE_AERO_ERA) != 0) ? 1 : 0;
    float brake = 0.0f;
    float icinp_spd = 0.0f;
    float icinp_raw_thr = 0.0f;
    float icinp_act_thr = 0.0f;
    bool has_icinp = false;
    void *cm = *(void **) ((uint8_t *) idt + OFF_IDT_CM);
    if (cm) {
        car_id = *(int32_t *) ((uint8_t *) cm + OFF_CM_CAR_UNIQUE_ID);
        car_type = *(int32_t *) ((uint8_t *) cm + OFF_CM_CAR_TYPE);
        void *icinp = *(void **) ((uint8_t *) cm + OFF_CM_ICINP);
        if (icinp) {
            has_icinp = true;
            float rt = *(const float *) ((const uint8_t *) icinp + OFF_ICINP_RAW_THROTTLE);
            float at = *(const float *) ((const uint8_t *) icinp + OFF_ICINP_ACTUAL_THROTTLE);
            if (isfinite(rt)) icinp_raw_thr = clampf_fast(rt, 0.0f, 1.0f);
            if (isfinite(at)) icinp_act_thr = clampf_fast(at, 0.0f, 1.0f);
            float abrk = *(const float *) ((const uint8_t *) icinp + OFF_ICINP_ACTUAL_BRAKE);
            float rbrk = *(const float *) ((const uint8_t *) icinp + OFF_ICINP_BRAKE);
            if (isfinite(abrk)) brake = fmaxf(brake, clampf_fast(abrk, 0.0f, 1.0f));
            if (isfinite(rbrk)) brake = fmaxf(brake, clampf_fast(rbrk, 0.0f, 1.0f));
            float cs = *(const float *) ((const uint8_t *) icinp + OFF_ICINP_CAR_SPEED);
            if (isfinite(cs) && cs >= 0.0f && cs <= 140.0f) icinp_spd = cs;
        }
    }
    if (car_id < 0) {
        int pid = pedal_get_car_unique_id();
        if (pid >= 0) {
            car_id = pid;
            int pera = pedal_get_car_era();
            if (pera >= 0) car_type = pera;
        }
    }
    int tidx = resolve_team_index(car_id, car_type);
    if (car_id != g_last_logged_car_id && car_id >= 0) {
        g_last_logged_car_id = car_id;
        LOGI("EngineSound: active player carId=%d era=%d -> teamIdx=%d pu=%u",
             car_id, car_type, tidx, (unsigned) g_team_profiles[tidx].pu_id);
    }
    request_team_bank_async(tidx);

    int gear = *(int32_t *) ((uint8_t *) idt + OFF_IDT_GEAR);
    float rpm = *(float *) ((uint8_t *) idt + OFF_IDT_RPM);
    float min_rpm = *(float *) ((uint8_t *) idt + OFF_IDT_MIN_RPM);
    float max_rpm = *(float *) ((uint8_t *) idt + OFF_IDT_MAX_RPM);
    float rev_lim = *(float *) ((uint8_t *) idt + OFF_IDT_REV_LIMITER_RPM);
    float throttle = *(float *) ((uint8_t *) idt + OFF_IDT_THROTTLE);
    (void) *(volatile float *) ((uint8_t *) idt + OFF_IDT_THROTTLE_INPUT); // dead >20m/s (zeroed in FixedUpdate)
    float idt_thr = isfinite(throttle) ? clampf_fast(throttle, 0.0f, 1.0f) : 0.0f;
    float real_ped = has_icinp ? fmaxf(icinp_raw_thr, icinp_act_thr) : idt_thr;
    float real_load = clampf_fast(fmaxf(idt_thr, has_icinp ? icinp_act_thr : 0.0f), 0.0f, 1.0f);
    float clutch_in = *(float *) ((uint8_t *) idt + OFF_IDT_CLUTCH);
    float psi = *(float *) ((uint8_t *) idt + OFF_IDT_PSI);
    float turbo_air = *(float *) ((uint8_t *) idt + OFF_IDT_TURBO_PRESSURE);
    float wastegate = *(float *) ((uint8_t *) idt + OFF_IDT_WASTEGATE);
    uint8_t is_shifting = *(uint8_t *) ((uint8_t *) idt + OFF_IDT_IS_SHIFTING);
    uint8_t shifting_up = *(uint8_t *) ((uint8_t *) idt + OFF_IDT_SHIFTING_UP);
    uint8_t shifting_down = *(uint8_t *) ((uint8_t *) idt + OFF_IDT_SHIFTING_DOWN);
    float ea_wrpm = *(float *) ((uint8_t *) this_ea + OFF_EA_WRPM);

    if (gear > g_prev_gear && gear >= 2 && g_prev_gear >= 1 && rpm > 6500.0f) g_upshift_seq++;
    else if (gear < g_prev_gear && gear >= 1 && rpm > 4800.0f) g_downshift_seq++;
    g_prev_gear = gear;

    // Derive physical compressor spool from real ProcessTurbo boost + wastegate + engine RPM
    // (idt +0x80 turboRPM is a static ~513 preset, never live spool!)
    float boost_norm = (psi > 1.0f) ? clampf_fast(turbo_air / psi, 0.0f, 1.35f) : clampf_fast(turbo_air, 0.0f, 1.35f);
    float wg_norm = clampf_fast(wastegate, 0.0f, 1.0f);
    float rpm_spool = clampf_fast((rpm - 4500.0f) / 8500.0f, 0.0f, 1.15f);
    float true_turbo_norm = clampf_fast(boost_norm * 0.65f + rpm_spool * wg_norm * 0.45f, 0.0f, 1.25f);

    float speed_mps = 0.0f;
    void *rb = *(void **) ((uint8_t *) idt + OFF_IDT_BODY);
    if (!rb) rb = *(void **) ((uint8_t *) this_ea + OFF_EA_THIS_RB);
    if (rb && g_rb_get_velocity) {
        vec3_hfa_t v = g_rb_get_velocity(rb, NULL);
        float v2 = v.x * v.x + v.y * v.y + v.z * v.z;
        if (isfinite(v2) && v2 >= 0.0f) speed_mps = sqrtf(v2);
    }
    if (speed_mps <= 0.1f && icinp_spd > 0.1f) speed_mps = icinp_spd;

    int64_t now_ns = monotonic_ns();
    bool ers_fresh = (now_ns - g_last_ers_ns) < 350000000LL;
    sound_telem_t telem = {
        .active = 1,
        .paused = paused,
        .car_id = car_id,
        .car_type = car_type,
        .gear = gear,
        .cam_mode = map_cam_mode(),
        .brake = brake,
        .rpm = rpm,
        .min_rpm = min_rpm,
        .max_rpm = max_rpm,
        .rev_limiter_rpm = isfinite(rev_lim) ? rev_lim : 15000.0f,
        .throttle = real_load,
        .throttle_input = real_ped,
        .clutch_input = clampf_fast(clutch_in, 0.0f, 1.0f),
        .ea_wrpm = isfinite(ea_wrpm) ? clampf_fast(ea_wrpm, 0.0f, 1.2f) : 0.0f,
        .turbo_rpm = true_turbo_norm,
        .turbo_press = boost_norm,
        .wastegate = wg_norm,
        .speed_mps = speed_mps,
        .deploy_kw = ers_fresh ? g_last_deploy_kw : 0.0f,
        .regen_kw = ers_fresh ? g_last_regen_kw : 0.0f,
        .user_vol = clampf_fast(sound_engine_vol, 0.0f, 1.0f) * clampf_fast(eng_factor, 0.35f, 1.0f),
        .is_shifting = is_shifting,
        .shifting_up = shifting_up,
        .shifting_down = shifting_down,
        .has_re_telem = 1,
        .upshift_seq = g_upshift_seq,
        .downshift_seq = g_downshift_seq,
        .last_update_ns = now_ns,
    };
    publish_telemetry(&telem);
    aaudio_output_notify_state(enabled && bank_ok, paused != 0, aaudio_render_cb);

    if (enabled && bank_ok && !g_sr_logged && g_player_ec) {
        float ec_sr = *(const float *) ((const uint8_t *) g_player_ec + OFF_EC_SAMPLE_RATE);
        if (isfinite(ec_sr) && ec_sr >= 8000.0f) {
            g_sr_logged = true;
            LOGI("EngineSound: AudioSettings.outputSampleRate=%.0f Hz (mod_bank=%d aaudio=%d)",
                 ec_sr, bank_ok, use_aaudio ? 1 : 0);
        }
    }

    static int64_t g_last_diag_ns = 0;
    static int g_diag_prev_gear = 0;
    if (enabled && !paused && ((now_ns - g_last_diag_ns) >= 500000000LL || gear != g_diag_prev_gear)) {
        g_last_diag_ns = now_ns;
        g_diag_prev_gear = gear;
        float diag_mod = atomic_load_explicit(&g_diag_mod_rpm, memory_order_relaxed);
        float diag_cscd = atomic_load_explicit(&g_diag_brk_blend, memory_order_relaxed);
        bool aa_on = aaudio_output_is_running();
        int aa_sr = aa_on ? aaudio_output_get_sample_rate()
                          : (g_player_ec ? (int) *(const float *) ((const uint8_t *) g_player_ec + OFF_EC_SAMPLE_RATE) : 0);
        int32_t aa_xrun = aa_on ? aaudio_output_get_xrun_count() : 0;
        const char *out_mode = aa_on ? "aaudio" : (use_aaudio ? "aaudio_init" : "unity");
        atomic_fetch_add_explicit(&g_fgr4_dsp_in_flight, 1, memory_order_acq_rel);
        fgr4_engine_t *fg_diag = atomic_load_explicit(&g_active_fgr4, memory_order_acquire);
        if (fg_diag) {
            fgr4_diag_t fd;
            fgr4_engine_get_diag(fg_diag, &fd);
            LOGI("EngineSoundDiag: pu=%u(fgr4:%s) cam=%d g=%d raw=%.0f f1rpm=%.0f f1g=%d thr=%.2f spd=%.1f v=%d sub=%d/%d cache=%.1fMB rms=%.3f pk=%.3f out=%s sr=%d xrun=%d",
                 (unsigned) g_team_profiles[tidx].pu_id, fd.label, telem.cam_mode, gear, rpm,
                 fd.f1_rpm, fd.f1_gear, fd.f1_throttle, speed_mps,
                 fd.active_voices, fd.cached_subsongs, fd.total_subsongs,
                 (float) fd.cache_bytes / (1024.0f * 1024.0f),
                 fd.last_rms, fd.last_peak, out_mode, aa_sr, (int) aa_xrun);
        } else {
            LOGI("EngineSoundDiag: pu=%u cam=%d g=%d raw=%.0f mod=%.0f cscd=%.2f brk=%.2f thr=%.2f load=%.2f spd=%.1f out=%s sr=%d xrun=%d",
                 (unsigned) g_team_profiles[tidx].pu_id, telem.cam_mode, gear, rpm,
                 diag_mod, diag_cscd, brake, real_ped, real_load, speed_mps,
                 out_mode, aa_sr, (int) aa_xrun);
        }
        atomic_fetch_sub_explicit(&g_fgr4_dsp_in_flight, 1, memory_order_acq_rel);
    }
}

static void hook_ea_stop_sound(void *this_ea, void *method_info) {
    if (this_ea == g_player_ea && this_ea != NULL) {
        sound_telem_t t = {0};
        publish_telemetry(&t);
        aaudio_output_notify_state(false, false, aaudio_render_cb);
    }
    if (g_orig_ea_stop) g_orig_ea_stop(this_ea, method_info);
}

static void hook_ea_on_destroy(void *this_ea, void *method_info) {
    if (this_ea == g_player_ea && this_ea != NULL) {
        sound_telem_t t = {0};
        publish_telemetry(&t);
        aaudio_output_notify_state(false, false, aaudio_render_cb);
        g_player_ea = NULL;
        g_player_ec = NULL;
        g_player_idt = NULL;
        g_real_cam_distance = 4.0f;
        g_cam_override_applied = false;
        g_ec_play_logged = false;
        g_sr_logged = false;
        g_prev_gear = 0;
        g_last_logged_car_id = -999;
    }
    if (g_orig_ea_destroy) g_orig_ea_destroy(this_ea, method_info);
}

static void hook_compute_ers_torque(void *this_idt, float deploy_kw, float regen_kw, void *method_info) {
    if (g_orig_ers_contrib) g_orig_ers_contrib(this_idt, deploy_kw, regen_kw, method_info);
    if (this_idt != NULL && (this_idt == g_player_idt || *(void **) ((uint8_t *) this_idt + OFF_IDT_CM) != NULL)) {
        if (this_idt != g_player_idt) {
            void *cm = *(void **) ((uint8_t *) this_idt + OFF_IDT_CM);
            if (!cm || *(uint8_t *) ((uint8_t *) cm + 0x9C) == 0) return;
        }
        g_last_deploy_kw = isfinite(deploy_kw) ? fmaxf(0.0f, deploy_kw) : 0.0f;
        g_last_regen_kw = isfinite(regen_kw) ? fmaxf(0.0f, regen_kw) : 0.0f;
        g_last_ers_ns = monotonic_ns();
    }
}

static void hook_sc_gear_shift_update(void *this_sc, void *method_info) {
    if (this_sc && *(uint8_t *) ((uint8_t *) this_sc + OFF_SC_IS_PLAYER) != 0) {
        int enabled = atomic_load_explicit(&g_engine_sound_active, memory_order_acquire);
        int bank_ok = atomic_load_explicit(&g_bank_ready, memory_order_acquire);
        if (enabled && bank_ok) {
            void *gears_as = *(void **) ((uint8_t *) this_sc + OFF_SC_GEARS_SOURCE);
            if (gears_as && g_as_set_volume) g_as_set_volume(gears_as, 0.0f, NULL);
            *(uint8_t *) ((uint8_t *) this_sc + OFF_SC_SHIFTING) = 1;
            return;
        }
    }
    if (g_orig_sc_gear_shift) g_orig_sc_gear_shift(this_sc, method_info);
}

static void hook_sc_wind_sound_update(void *this_sc, void *method_info) {
    if (this_sc && *(uint8_t *) ((uint8_t *) this_sc + OFF_SC_IS_PLAYER) != 0) {
        int enabled = atomic_load_explicit(&g_engine_sound_active, memory_order_acquire);
        int bank_ok = atomic_load_explicit(&g_bank_ready, memory_order_acquire);
        if (enabled && bank_ok) {
            void *wind_as = *(void **) ((uint8_t *) this_sc + OFF_SC_WIND_SOURCE);
            if (wind_as && g_as_set_volume) g_as_set_volume(wind_as, 0.0f, NULL);
            return;
        }
    }
    if (g_orig_sc_wind_sound) g_orig_sc_wind_sound(this_sc, method_info);
}

bool engine_sound_load_vorbis_setups(const uint8_t *zbin_data, size_t size) {
    return fmod_bank_init_vorbis_setups(zbin_data, size);
}

static bool finish_load_aeng_bank(void) {
    pthread_mutex_lock(&g_bank_sys_lock);
    g_reload_needed = false;
    int target = g_wanted_team_idx;
    bool ok = activate_team_audio_locked(target, true);
    ensure_worker_started();
    pthread_mutex_unlock(&g_bank_sys_lock);
    return ok;
}

bool engine_sound_load_bank(const uint8_t *data, size_t size) {
    clear_active_fgr4_for_reload();
    if (!fmod_bank_register_aeng(data, size)) return false;
    return finish_load_aeng_bank();
}

bool engine_sound_load_bank_file(const char *path, size_t offset, size_t length) {
    clear_active_fgr4_for_reload();
    if (!fmod_bank_register_aeng_mmap(path, offset, length)) return false;
    return finish_load_aeng_bank();
}

bool engine_sound_register_ac_bank(int target_slot, const uint8_t *bank_data, size_t bank_size,
                                   const char *guids_txt, size_t guids_len, const char *label) {
    if (!bank_data || bank_size < 64) return false;
    uint8_t *bcopy = (uint8_t *) malloc(bank_size);
    if (!bcopy) return false;
    memcpy(bcopy, bank_data, bank_size);

    char *gcopy = NULL;
    if (guids_txt && guids_len > 0) {
        gcopy = (char *) malloc(guids_len + 1);
        if (gcopy) { memcpy(gcopy, guids_txt, guids_len); gcopy[guids_len] = '\0'; }
    }

    pthread_mutex_lock(&g_bank_sys_lock);
    ac_raw_override_t *dst = NULL;
    f1_voice_bank_t **slot_ptr = NULL;
    if (target_slot >= 0 && target_slot < TEAM_COUNT) {
        dst = &g_ac_team_raw[target_slot];
        slot_ptr = &g_team_ac_slots[target_slot];
    } else if (target_slot == -2023) {
        dst = &g_ac_era23_raw;
        slot_ptr = &g_era23_ac_slot;
    } else if (target_slot == -2026) {
        dst = &g_ac_era26_raw;
        slot_ptr = &g_era26_ac_slot;
    } else {
        dst = &g_ac_default_raw;
        slot_ptr = &g_default_ac_slot;
    }

    // If current active bank points at slot_ptr, move active bank back to NULL cleanly before replacing?
    // Safe rule: replace raw override, clear slot only if not currently active (or trigger reload cleanly)
    free(dst->bank_bytes);
    free(dst->guids_txt);
    dst->bank_bytes = bcopy;
    dst->bank_size = bank_size;
    dst->guids_txt = gcopy;
    dst->guids_len = gcopy ? guids_len : 0;
    snprintf(dst->label, sizeof(dst->label), "%s", label ? label : "custom.bank");

    if (slot_ptr && *slot_ptr && atomic_load_explicit(&g_active_bank, memory_order_acquire) != *slot_ptr) {
        fmod_bank_free(*slot_ptr);
        *slot_ptr = NULL;
    }
    ensure_worker_started();
    g_reload_needed = true;
    pthread_cond_signal(&g_decode_cond);
    pthread_mutex_unlock(&g_bank_sys_lock);
    LOGI("engine_sound_register_ac_bank: registered [%s] slot=%d (%zu bytes)",
         label ? label : "custom.bank", target_slot, bank_size);
    return true;
}

bool engine_sound_is_bank_ready(void) {
    return atomic_load_explicit(&g_bank_ready, memory_order_acquire) != 0;
}

void engine_sound_set_enabled(bool enabled) {
    atomic_store_explicit(&g_engine_sound_active, enabled ? 1 : 0, memory_order_release);
    if (!enabled) {
        aaudio_output_notify_state(false, false, aaudio_render_cb);
    }
    LOGI("engine_sound_set_enabled: active=%d", enabled ? 1 : 0);
}

bool engine_sound_is_enabled(void) {
    return atomic_load_explicit(&g_engine_sound_active, memory_order_acquire) != 0;
}

bool engine_sound_install_hooks(const engine_sound_hook_config_t *config) {
    if (!config) return false;
    memcpy(&g_cfg, config, sizeof(g_cfg));
    atomic_store_explicit(&g_engine_sound_active, config->enable_engine_sound ? 1 : 0, memory_order_release);

    if (g_hooks_installed) {
        LOGI("engine_sound_install_hooks: already installed, synced active=%d",
             config->enable_engine_sound ? 1 : 0);
        return true;
    }

    uintptr_t base = get_il2cpp_base();
    if (base == 0) {
        LOGE("engine_sound_install_hooks: libil2cpp.so base not found");
        return false;
    }

    if (g_cfg.audio_source_set_volume_offset) g_as_set_volume = (as_set_volume_t) (base + g_cfg.audio_source_set_volume_offset);
    if (g_cfg.audio_source_play_offset) g_as_play = (as_void_t) (base + g_cfg.audio_source_play_offset);
    if (g_cfg.audio_source_get_is_playing_offset) g_as_get_is_playing = (as_get_bool_t) (base + g_cfg.audio_source_get_is_playing_offset);
    if (g_cfg.audio_source_set_spatial_blend_offset) g_as_set_spatial_blend = (as_set_float_t) (base + g_cfg.audio_source_set_spatial_blend_offset);
    if (g_cfg.audio_source_set_spatialize_offset) g_as_set_spatialize = (as_set_int_t) (base + g_cfg.audio_source_set_spatialize_offset);
    if (g_cfg.audio_source_set_bypass_effects_offset) g_as_set_bypass_effects = (as_set_int_t) (base + g_cfg.audio_source_set_bypass_effects_offset);
    if (g_cfg.audio_source_set_bypass_listener_effects_offset) g_as_set_bypass_listener_effects = (as_set_int_t) (base + g_cfg.audio_source_set_bypass_listener_effects_offset);
    if (g_cfg.audio_source_set_bypass_reverb_zones_offset) g_as_set_bypass_reverb_zones = (as_set_int_t) (base + g_cfg.audio_source_set_bypass_reverb_zones_offset);
    if (g_cfg.audio_source_set_doppler_level_offset) g_as_set_doppler_level = (as_set_float_t) (base + g_cfg.audio_source_set_doppler_level_offset);
    if (g_cfg.audio_source_set_min_distance_offset) g_as_set_min_distance = (as_set_float_t) (base + g_cfg.audio_source_set_min_distance_offset);
    if (g_cfg.audio_source_set_max_distance_offset) g_as_set_max_distance = (as_set_float_t) (base + g_cfg.audio_source_set_max_distance_offset);
    if (g_cfg.audio_source_set_rolloff_mode_offset) g_as_set_rolloff_mode = (as_set_int_t) (base + g_cfg.audio_source_set_rolloff_mode_offset);
    if (g_cfg.behaviour_get_enabled_offset) g_beh_get_enabled = (beh_get_bool_t) (base + g_cfg.behaviour_get_enabled_offset);
    if (g_cfg.behaviour_set_enabled_offset) g_beh_set_enabled = (beh_set_bool_t) (base + g_cfg.behaviour_set_enabled_offset);
    if (g_cfg.rigidbody_get_velocity_offset) g_rb_get_velocity = (rb_get_velocity_t) (base + g_cfg.rigidbody_get_velocity_offset);
    if (g_cfg.time_get_time_scale_offset) g_time_get_scale = (time_get_scale_t) (base + g_cfg.time_get_time_scale_offset);
    if (g_cfg.audio_listener_get_pause_offset) g_al_get_pause = (al_get_pause_t) (base + g_cfg.audio_listener_get_pause_offset);
    if (g_cfg.engine_audio_set_sound_levels_offset) g_ea_set_sound_levels = (ea_set_sound_levels_t) (base + g_cfg.engine_audio_set_sound_levels_offset);

    if (g_cfg.engine_creator_on_audio_filter_read_offset) {
        g_stub_ec_filter = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.engine_creator_on_audio_filter_read_offset),
            (void *) hook_ec_on_audio_filter_read, (void **) &g_orig_ec_filter);
    }
    if (g_cfg.engine_creator_update_parameters_offset) {
        g_stub_ec_update = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.engine_creator_update_parameters_offset),
            (void *) hook_ec_update_parameters, (void **) &g_orig_ec_update);
    }
    if (g_cfg.engine_audio_update_offset) {
        g_stub_ea_update = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.engine_audio_update_offset),
            (void *) hook_ea_update, (void **) &g_orig_ea_update);
    }
    if (g_cfg.engine_audio_stop_sound_offset) {
        g_stub_ea_stop = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.engine_audio_stop_sound_offset),
            (void *) hook_ea_stop_sound, (void **) &g_orig_ea_stop);
    }
    if (g_cfg.engine_audio_on_destroy_offset) {
        g_stub_ea_destroy = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.engine_audio_on_destroy_offset),
            (void *) hook_ea_on_destroy, (void **) &g_orig_ea_destroy);
    }
    if (g_cfg.engine_audio_on_cam_changed_offset) {
        g_stub_ea_cam = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.engine_audio_on_cam_changed_offset),
            (void *) hook_ea_on_cam_changed, (void **) &g_orig_ea_cam);
    }
    if (g_cfg.drivetrain_compute_ers_torque_offset) {
        g_stub_ers_contrib = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.drivetrain_compute_ers_torque_offset),
            (void *) hook_compute_ers_torque, (void **) &g_orig_ers_contrib);
    }
    if (g_cfg.sound_controller_gear_shift_update_offset) {
        g_stub_sc_gear_shift = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.sound_controller_gear_shift_update_offset),
            (void *) hook_sc_gear_shift_update, (void **) &g_orig_sc_gear_shift);
    }
    if (g_cfg.sound_controller_wind_sound_update_offset) {
        g_stub_sc_wind_sound = shadowhook_hook_sym_addr(
            (void *) (base + g_cfg.sound_controller_wind_sound_update_offset),
            (void *) hook_sc_wind_sound_update, (void **) &g_orig_sc_wind_sound);
    }

    g_hooks_installed = (g_stub_ec_filter != NULL && g_stub_ea_update != NULL);
    LOGI("engine_sound_install_hooks: installed=%d filter=%p update=%p cam=%p ers=%p gear=%p wind=%p active=%d",
         g_hooks_installed ? 1 : 0, g_stub_ec_filter, g_stub_ea_update, g_stub_ea_cam, g_stub_ers_contrib,
         g_stub_sc_gear_shift, g_stub_sc_wind_sound, config->enable_engine_sound ? 1 : 0);
    return g_hooks_installed;
}

void engine_sound_uninstall_hooks(void) {
    aaudio_output_shutdown();
    clear_active_fgr4_for_reload();
    if (g_stub_ec_filter) { shadowhook_unhook(g_stub_ec_filter); g_stub_ec_filter = NULL; }
    if (g_stub_ec_update) { shadowhook_unhook(g_stub_ec_update); g_stub_ec_update = NULL; }
    if (g_stub_ea_update) { shadowhook_unhook(g_stub_ea_update); g_stub_ea_update = NULL; }
    if (g_stub_ea_stop) { shadowhook_unhook(g_stub_ea_stop); g_stub_ea_stop = NULL; }
    if (g_stub_ea_destroy) { shadowhook_unhook(g_stub_ea_destroy); g_stub_ea_destroy = NULL; }
    if (g_stub_ea_cam) { shadowhook_unhook(g_stub_ea_cam); g_stub_ea_cam = NULL; }
    if (g_stub_ers_contrib) { shadowhook_unhook(g_stub_ers_contrib); g_stub_ers_contrib = NULL; }
    if (g_stub_sc_gear_shift) { shadowhook_unhook(g_stub_sc_gear_shift); g_stub_sc_gear_shift = NULL; }
    if (g_stub_sc_wind_sound) { shadowhook_unhook(g_stub_sc_wind_sound); g_stub_sc_wind_sound = NULL; }
    g_hooks_installed = false;
}

#endif // FMOD_HOST_TEST
