// Host DSP regression test for long-loop phase precision and high-gear slow acceleration smoothness.
// Build on host only with -DFMOD_HOST_TEST (NOT part of Android CMakeLists.txt).
#include "engine_sound_hook.h"
#include "fmod_bank_loader.h"
#include "fmod_graph_engine.h"

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

extern void engine_sound_dsp_process(float *out_buf, int frames, int channels, float sample_rate,
                                     const f1_voice_bank_t *override_bank,
                                     const void *telem_override_ptr);
extern float engine_sound_get_last_mod_rpm(void);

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
} host_telem_t;

// Iterative radix-2 Cooley-Tukey FFT for power-of-two real signals (size N = 65536).
static void fft_radix2(double *re, double *im, int n) {
    int j = 0;
    for (int i = 0; i < n; i++) {
        if (i < j) {
            double tr = re[i];
            double ti = im[i];
            re[i] = re[j];
            im[i] = im[j];
            re[j] = tr;
            im[j] = ti;
        }
        int m = n >> 1;
        while (m >= 1 && j >= m) {
            j -= m;
            m >>= 1;
        }
        j += m;
    }
    for (int len = 2; len <= n; len <<= 1) {
        double ang = -2.0 * M_PI / (double) len;
        double wlen_r = cos(ang);
        double wlen_i = sin(ang);
        for (int i = 0; i < n; i += len) {
            double wr = 1.0;
            double wi = 0.0;
            int half = len >> 1;
            for (int k = 0; k < half; k++) {
                int u_idx = i + k;
                int v_idx = u_idx + half;
                double vr = re[v_idx] * wr - im[v_idx] * wi;
                double vi = re[v_idx] * wi + im[v_idx] * wr;
                re[v_idx] = re[u_idx] - vr;
                im[v_idx] = im[u_idx] - vi;
                re[u_idx] += vr;
                im[u_idx] += vi;
                double next_wr = wr * wlen_r - wi * wlen_i;
                wi = wr * wlen_i + wi * wlen_r;
                wr = next_wr;
            }
        }
    }
}

static double track_2x_rpm_parabolic(const float *mono, int win_len, int nfft, double sr,
                                     double f_lo, double f_hi, double *fft_re, double *fft_im) {
    memset(fft_re, 0, (size_t) nfft * sizeof(double));
    memset(fft_im, 0, (size_t) nfft * sizeof(double));
    double denom = (double) (win_len - 1);
    for (int i = 0; i < win_len; i++) {
        double w = 0.5 * (1.0 - cos(2.0 * M_PI * (double) i / denom));
        fft_re[i] = (double) mono[i] * w;
    }
    fft_radix2(fft_re, fft_im, nfft);

    double df = sr / (double) nfft;
    int b_lo = (int) floor(f_lo / df);
    int b_hi = (int) ceil(f_hi / df);
    if (b_lo < 1) b_lo = 1;
    if (b_hi >= nfft / 2 - 1) b_hi = nfft / 2 - 2;

    int best_b = b_lo;
    double best_p = -1.0;
    for (int b = b_lo; b <= b_hi; b++) {
        double p = fft_re[b] * fft_re[b] + fft_im[b] * fft_im[b];
        if (p > best_p) {
            best_p = p;
            best_b = b;
        }
    }

    double pa = log(fft_re[best_b - 1] * fft_re[best_b - 1] + fft_im[best_b - 1] * fft_im[best_b - 1] + 1e-18);
    double pb = log(fft_re[best_b] * fft_re[best_b] + fft_im[best_b] * fft_im[best_b] + 1e-18);
    double pc = log(fft_re[best_b + 1] * fft_re[best_b + 1] + fft_im[best_b + 1] * fft_im[best_b + 1] + 1e-18);
    double den = pa - 2.0 * pb + pc;
    double delta = (fabs(den) > 1e-12) ? (0.5 * (pa - pc) / den) : 0.0;
    if (delta < -0.5) delta = -0.5;
    if (delta > 0.5) delta = 0.5;
    double f_peak = ((double) best_b + delta) * df;
    return f_peak * 30.0; // 2x crank order: f = 2 * RPM / 60 => RPM = f * 30
}

static f1_voice_bank_t *build_synthetic_8s_bank(void) {
    const int sr = 48000;
    const int frames = 384000; // 8.0s loop (deep inside >262,144 frame zone)
    float *pcm = (float *) malloc((size_t) frames * sizeof(float));
    if (!pcm) return NULL;
    for (int i = 0; i < frames; i++) {
        double t = (double) i / (double) sr;
        // 12000 RPM => 2x = 400 Hz (period 120), 3x = 600 Hz (period 80); 384000 % 240 == 0
        pcm[i] = (float) (0.25 * sin(2.0 * M_PI * 400.0 * t) + 0.20 * sin(2.0 * M_PI * 600.0 * t));
    }

    f1_voice_bank_t *bank = (f1_voice_bank_t *) calloc(1, sizeof(f1_voice_bank_t));
    if (!bank) {
        free(pcm);
        return NULL;
    }
    bank->source_kind = F1_BANK_SRC_AENG_V3;
    bank->mod_idle_rpm = 3950.0f;
    bank->mod_shift_rpm = 11800.0f;
    bank->mod_limit_rpm = 12550.0f;
    bank->limiter_trigger_rpm = 12650.0f;
    bank->on_thr_knee = 0.36f;
    bank->head_gain = 0.90f;
    snprintf(bank->label, sizeof(bank->label), "SYNTH_8S_12000");

    bool ok1 = f1_stem_alloc_from_planar(&bank->int_on[0], pcm, NULL, frames,
                                         F1_STEM_FLAG_LOOP, 12000.0f, 1.0f,
                                         0.0f, 0.0f, 99999.0f, 99999.0f);
    bool ok2 = f1_stem_alloc_from_planar(&bank->int_off[0], pcm, NULL, frames,
                                         F1_STEM_FLAG_LOOP, 12000.0f, 1.0f,
                                         0.0f, 0.0f, 99999.0f, 99999.0f);
    free(pcm);
    if (!ok1 || !ok2) {
        fmod_bank_free(bank);
        return NULL;
    }
    bank->int_on_count = 1;
    bank->int_off_count = 1;
    bank->has_separate_int = true;
    bank->valid = true;
    return bank;
}

static int run_synthetic_regression(void) {
    f1_voice_bank_t *bank = build_synthetic_8s_bank();
    if (!bank) {
        fprintf(stderr, "[FAIL] unable to allocate synthetic bank\n");
        return 1;
    }

    const int sr = 48000;
    const int blk_frames = 480;   // 10 ms per DSP call
    const int warmup_blks = 650;  // 6.5 s (~269,700 frames into 8s loop, >262,144 ULP=1/32 boundary)
    const int sweep_blks = 900;   // 9.0 s high-gear slow acceleration
    const int total_samples = sweep_blks * blk_frames;

    float *mono = (float *) malloc((size_t) total_samples * sizeof(float));
    float *mod_hist = (float *) malloc((size_t) sweep_blks * sizeof(float));
    double *fft_re = (double *) malloc(65536u * sizeof(double));
    double *fft_im = (double *) malloc(65536u * sizeof(double));
    if (!mono || !mod_hist || !fft_re || !fft_im) {
        fprintf(stderr, "[FAIL] OOM allocating test buffers\n");
        free(mono);
        free(mod_hist);
        free(fft_re);
        free(fft_im);
        fmod_bank_free(bank);
        return 1;
    }

    host_telem_t t = {0};
    t.active = 1;
    t.paused = 0;
    t.car_id = 10; // teamIdx=5 (McLaren PU 3)
    t.car_type = 0;
    t.gear = 9;
    t.cam_mode = 1;
    t.min_rpm = 4000.0f;
    t.max_rpm = 15000.0f;
    t.rev_limiter_rpm = 15000.0f;
    t.throttle = 1.0f;
    t.throttle_input = 1.0f;
    t.speed_mps = 83.2f;
    t.user_vol = 1.0f;
    t.has_re_telem = 1;
    t.rpm = 12300.0f;

    float stereo_buf[480 * 2];
    int nan_count = 0;
    int clip_count = 0;

    for (int k = 0; k < warmup_blks; k++) {
        engine_sound_dsp_process(stereo_buf, blk_frames, 2, (float) sr, bank, &t);
        for (int i = 0; i < blk_frames * 2; i++) {
            if (!isfinite(stereo_buf[i])) nan_count++;
            if (fabsf(stereo_buf[i]) > 0.96f) clip_count++;
        }
    }

    for (int k = 0; k < sweep_blks; k++) {
        float u = (float) k / (float) (sweep_blks - 1);
        t.rpm = 12300.0f + u * (13760.0f - 12300.0f);
        t.speed_mps = 83.2f + u * (93.1f - 83.2f);
        engine_sound_dsp_process(stereo_buf, blk_frames, 2, (float) sr, bank, &t);
        mod_hist[k] = engine_sound_get_last_mod_rpm();
        for (int i = 0; i < blk_frames; i++) {
            float l = stereo_buf[2 * i];
            float r = stereo_buf[2 * i + 1];
            if (!isfinite(l) || !isfinite(r)) nan_count++;
            if (fabsf(l) > 0.96f || fabsf(r) > 0.96f) clip_count++;
            mono[k * blk_frames + i] = 0.5f * (l + r);
        }
    }

    const int win = 8192;
    const int hop = 4800; // 100 ms
    const int n_steps = (total_samples - win) / hop + 1;
    double max_track_err = 0.0;
    double max_step_jump = 0.0;
    double min_step_diff = 1e9;
    int flat_runs = 0;
    int cur_flat = 0;
    double prev_rpm = 0.0;

    for (int s = 0; s < n_steps; s++) {
        int start = s * hop;
        int center_blk = (start + win / 2) / blk_frames;
        if (center_blk >= sweep_blks) center_blk = sweep_blks - 1;
        double expected = (double) mod_hist[center_blk];
        double est = track_2x_rpm_parabolic(mono + start, win, 65536, (double) sr,
                                            310.0, 440.0, fft_re, fft_im);
        double err = fabs(est - expected);
        if (err > max_track_err) max_track_err = err;
        if (s > 0) {
            double d = est - prev_rpm;
            if (fabs(d) > max_step_jump) max_step_jump = fabs(d);
            if (d < min_step_diff) min_step_diff = d;
            if (d < 4.0) {
                cur_flat++;
                if (cur_flat > flat_runs) flat_runs = cur_flat;
            } else {
                cur_flat = 0;
            }
        }
        prev_rpm = est;
    }

    printf("[SYNTH 8s g=9] steps=%d nan=%d clips=%d max_err=%.2f RPM max_step=%.2f RPM min_diff=%.2f RPM max_flat_run=%d\n",
           n_steps, nan_count, clip_count, max_track_err, max_step_jump, min_step_diff, flat_runs);

    int fail = 0;
    if (nan_count != 0 || clip_count != 0) fail++;
    if (max_track_err >= 15.0) fail++;
    if (max_step_jump >= 45.0) fail++;
    if (min_step_diff <= 3.0) fail++;
    if (flat_runs >= 2) fail++;

    free(mono);
    free(mod_hist);
    free(fft_re);
    free(fft_im);
    fmod_bank_free(bank);
    if (fail) {
        fprintf(stderr, "[FAIL] synthetic 8s phase continuity assertion failed\n");
        return 1;
    }
    printf("[PASS] synthetic 8s mid-loop slow sweep\n");
    return 0;
}

static bool load_vorbis_setups_default(void) {
    const char *cands[] = {
        "app/src/main/assets/fsb5_vorbis_setups.zbin",
        "../app/src/main/assets/fsb5_vorbis_setups.zbin",
        "../../app/src/main/assets/fsb5_vorbis_setups.zbin",
    };
    for (size_t i = 0; i < sizeof(cands) / sizeof(cands[0]); i++) {
        FILE *f = fopen(cands[i], "rb");
        if (!f) continue;
        fseek(f, 0, SEEK_END);
        long sz = ftell(f);
        fseek(f, 0, SEEK_SET);
        if (sz > 12) {
            uint8_t *buf = (uint8_t *) malloc((size_t) sz);
            if (buf && fread(buf, 1, (size_t) sz, f) == (size_t) sz) {
                bool ok = fmod_bank_init_vorbis_setups(buf, (size_t) sz);
                free(buf);
                fclose(f);
                if (ok) return true;
                continue;
            }
            free(buf);
        }
        fclose(f);
    }
    return false;
}

static int run_real_pu3_regression(const char *aeng_path) {
    (void) load_vorbis_setups_default();
    if (!fmod_bank_register_aeng_mmap(aeng_path, 0u, 0u)) {
        fprintf(stderr, "[FAIL] unable to mmap %s\n", aeng_path);
        return 1;
    }

    const int sr = 48000;
    const int blk_frames = 480;
    const int warmup_blks = 650;
    const int sweep_blks = 900;
    const int total_samples = sweep_blks * blk_frames;

    float *mono = (float *) malloc((size_t) total_samples * sizeof(float));
    double *fft_re = (double *) malloc(65536u * sizeof(double));
    double *fft_im = (double *) malloc(65536u * sizeof(double));
    if (!mono || !fft_re || !fft_im) {
        free(mono);
        free(fft_re);
        free(fft_im);
        return 1;
    }

    if (fmod_bank_get_aeng_version() == AENG_V4_VERSION) {
        size_t aeng_sz = 0;
        const uint8_t *blob = fmod_bank_get_aeng_blob(&aeng_sz);
        fgr4_engine_t *eng = fgr4_engine_create(blob, aeng_sz, 3, (float) sr);
        if (!eng) {
            fprintf(stderr, "[FAIL] unable to create FGR4 PU 3 engine\n");
            free(mono); free(fft_re); free(fft_im);
            return 1;
        }
        fgr4_engine_set_sync_decode(eng, true);

        fgr4_telem_t ft = {
            .alive = true,
            .gear_raw = 9,
            .speed_mps = 83.2f,
            .raw_rpm = 12300.0f,
            .throttle = 1.0f,
            .throttle_input = 1.0f,
            .rev_limiter_rpm = 15000.0f,
            .user_vol = 1.0f,
            .is_shifting = false,
            .centered_mix = false,
        };
        float stereo_buf[480 * 2];
        int nan_count = 0;
        int clip_count = 0;
        double sum_sq = 0.0;

        for (int k = 0; k < warmup_blks; k++) {
            fgr4_engine_process(eng, stereo_buf, blk_frames, 2, (float) sr, &ft);
            for (int i = 0; i < blk_frames * 2; i++) {
                if (!isfinite(stereo_buf[i])) nan_count++;
                if (fabsf(stereo_buf[i]) >= 0.9995f) clip_count++;
            }
        }
        for (int k = 0; k < sweep_blks; k++) {
            float u = (float) k / (float) (sweep_blks - 1);
            ft.raw_rpm = 12300.0f + u * (13760.0f - 12300.0f);
            ft.speed_mps = 83.2f + u * (93.1f - 83.2f);
            fgr4_engine_process(eng, stereo_buf, blk_frames, 2, (float) sr, &ft);
            for (int i = 0; i < blk_frames; i++) {
                float l = stereo_buf[2 * i];
                float r = stereo_buf[2 * i + 1];
                if (!isfinite(l) || !isfinite(r)) nan_count++;
                if (fabsf(l) >= 0.9995f || fabsf(r) >= 0.9995f) clip_count++;
                mono[k * blk_frames + i] = 0.5f * (l + r);
                sum_sq += 0.5 * ((double) l * l + (double) r * r);
            }
        }

        const int win = 8192;
        const int hop = 4800;
        const int n_steps = (total_samples - win) / hop + 1;
        double max_diff = 0.0;
        for (int i = 1; i < total_samples; i++) {
            double d = fabs((double) mono[i] - (double) mono[i - 1]);
            if (d > max_diff) max_diff = d;
        }
        double rms = sqrt(sum_sq / (double) total_samples);
        fgr4_diag_t diag;
        fgr4_engine_get_diag(eng, &diag);

        printf("[REAL FGR4 PU3 g=8] steps=%d nan=%d clips=%d rms=%.4f max_ds=%.4f pk=%.4f voices=%d\n",
               n_steps, nan_count, clip_count, rms, max_diff, diag.last_peak, diag.active_voices);

        fgr4_engine_free(eng);
        free(mono);
        free(fft_re);
        free(fft_im);
        if (nan_count != 0 || clip_count != 0 || rms < 0.03 || max_diff > 0.65) {
            fprintf(stderr, "[FAIL] real FGR4 PU3 continuity regression failed\n");
            return 1;
        }
        printf("[PASS] real FGR4 PU3 mid-loop slow sweep\n");
        return 0;
    }

    f1_voice_bank_t *bank = fmod_bank_decode_aeng_pu(3);
    if (!bank) {
        fprintf(stderr, "[FAIL] unable to decode PU 3\n");
        free(mono); free(fft_re); free(fft_im);
        return 1;
    }

    host_telem_t t = {0};
    t.active = 1;
    t.paused = 0;
    t.car_id = 10; // McLaren PU 3
    t.car_type = 0;
    t.gear = 9;
    t.cam_mode = 1;
    t.min_rpm = 4000.0f;
    t.max_rpm = 15000.0f;
    t.rev_limiter_rpm = 15000.0f;
    t.throttle = 1.0f;
    t.throttle_input = 1.0f;
    t.speed_mps = 83.2f;
    t.user_vol = 1.0f;
    t.has_re_telem = 1;
    t.rpm = 12300.0f;

    float stereo_buf[480 * 2];
    int nan_count = 0;
    int clip_count = 0;

    for (int k = 0; k < warmup_blks; k++) {
        engine_sound_dsp_process(stereo_buf, blk_frames, 2, (float) sr, bank, &t);
        for (int i = 0; i < blk_frames * 2; i++) {
            if (!isfinite(stereo_buf[i])) nan_count++;
            if (fabsf(stereo_buf[i]) > 0.96f) clip_count++;
        }
    }

    for (int k = 0; k < sweep_blks; k++) {
        float u = (float) k / (float) (sweep_blks - 1);
        t.rpm = 12300.0f + u * (13760.0f - 12300.0f);
        t.speed_mps = 83.2f + u * (93.1f - 83.2f);
        engine_sound_dsp_process(stereo_buf, blk_frames, 2, (float) sr, bank, &t);
        for (int i = 0; i < blk_frames; i++) {
            float l = stereo_buf[2 * i];
            float r = stereo_buf[2 * i + 1];
            if (!isfinite(l) || !isfinite(r)) nan_count++;
            if (fabsf(l) > 0.96f || fabsf(r) > 0.96f) clip_count++;
            mono[k * blk_frames + i] = 0.5f * (l + r);
        }
    }

    const int win = 8192;
    const int hop = 4800;
    const int n_steps = (total_samples - win) / hop + 1;
    double max_step_jump = 0.0;
    int jumps_over_80 = 0;
    double prev_rpm = 0.0;

    for (int s = 0; s < n_steps; s++) {
        int start = s * hop;
        double u = (double) (start + win / 2) / (double) total_samples;
        double approx_f2 = ((10373.0 + u * 1613.0) / 60.0) * 2.0;
        double est = track_2x_rpm_parabolic(mono + start, win, 65536, (double) sr,
                                            approx_f2 - 25.0, approx_f2 + 25.0, fft_re, fft_im);
        if (s > 0) {
            double jump = fabs(est - prev_rpm);
            if (jump > max_step_jump) max_step_jump = jump;
            if (jump > 80.0) jumps_over_80++;
        }
        prev_rpm = est;
    }

    printf("[REAL PU3 g=9] steps=%d nan=%d clips=%d max_step=%.2f RPM jumps_over_80=%d\n",
           n_steps, nan_count, clip_count, max_step_jump, jumps_over_80);

    free(mono);
    free(fft_re);
    free(fft_im);
    fmod_bank_free(bank);
    if (nan_count != 0 || clip_count != 0 || jumps_over_80 != 0 || max_step_jump >= 80.0) {
        fprintf(stderr, "[FAIL] real PU3 continuity regression failed\n");
        return 1;
    }
    printf("[PASS] real PU3 mid-loop slow sweep\n");
    return 0;
}

int main(int argc, char **argv) {
    if (run_synthetic_regression() != 0) return 1;
    if (argc >= 2 && argv[1] && argv[1][0] != '\0') {
        if (run_real_pu3_regression(argv[1]) != 0) return 1;
    }
    return 0;
}
