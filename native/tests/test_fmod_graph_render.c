// Host C integration & render suite across all 10 Power Units (F1 25 PU 0..4 + VRC FA26 PU 5..9).
// Exercises telemetry trajectories (full F1 sweep + real MEIZU_20 telemetry), verifies LRU cache ceiling,
// NaN/clip-free audio, balanced loudness, and writes stereo 48 kHz WAVs for listening inspection.
#include "fmod_bank_loader.h"
#include "fmod_graph_engine.h"

#include <errno.h>
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>

static const char *PU_SHORT[AENG_PU_COUNT] = {
    "pu0_fw47",
    "pu1_sf25",
    "pu2_rb21",
    "pu3_mcl39",
    "pu4_a525",
    "pu5_w17",
    "pu6_sf26",
    "pu7_rb22",
    "pu8_amr26",
    "pu9_r26",
};

static uint8_t *read_all_file(const char *path, size_t *out_sz) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return NULL; }
    long sz = ftell(f);
    if (sz <= 0) { fclose(f); return NULL; }
    rewind(f);
    uint8_t *buf = (uint8_t *) malloc((size_t) sz);
    if (!buf) { fclose(f); return NULL; }
    size_t got = fread(buf, 1, (size_t) sz, f);
    fclose(f);
    if (got != (size_t) sz) { free(buf); return NULL; }
    *out_sz = got;
    return buf;
}

static bool write_wav_stereo_48k(const char *path, const float *stereo, int total_frames) {
    FILE *f = fopen(path, "wb");
    if (!f) return false;
    uint32_t data_bytes = (uint32_t) total_frames * 2u * 2u;
    uint32_t riff_sz = 36u + data_bytes;
    uint8_t hdr[44] = {
        'R','I','F','F',
        (uint8_t)(riff_sz), (uint8_t)(riff_sz >> 8), (uint8_t)(riff_sz >> 16), (uint8_t)(riff_sz >> 24),
        'W','A','V','E',
        'f','m','t',' ',
        16,0,0,0, 1,0, 2,0,
        0x80,0xBB,0,0, // 48000 Hz
        0x00,0xEE,0x02,0, // 192000 B/s
        4,0, 16,0,
        'd','a','t','a',
        (uint8_t)(data_bytes), (uint8_t)(data_bytes >> 8), (uint8_t)(data_bytes >> 16), (uint8_t)(data_bytes >> 24),
    };
    fwrite(hdr, 1, 44, f);
    int16_t *pcm = (int16_t *) malloc((size_t) total_frames * 2u * sizeof(int16_t));
    if (!pcm) { fclose(f); return false; }
    for (int i = 0; i < total_frames * 2; i++) {
        float x = stereo[i];
        if (x > 1.0f) x = 1.0f;
        else if (x < -1.0f) x = -1.0f;
        pcm[i] = (int16_t) lrintf(x * 32767.0f);
    }
    fwrite(pcm, sizeof(int16_t), (size_t) total_frames * 2u, f);
    free(pcm);
    fclose(f);
    return true;
}

static void synth_drive_telem(double t_s, fgr4_telem_t *out) {
    memset(out, 0, sizeof(*out));
    out->alive = true;
    out->rev_limiter_rpm = 15000.0f;
    out->user_vol = 1.0f;

    static const double GEAR_K[9] = { 0.0, 110.0, 88.5, 72.5, 62.0, 53.6, 47.0, 41.2, 36.5 };
    int f1_gear = 0;
    double speed_kmh = 0.0;
    double thr = 0.0;
    double raw_rpm = 4200.0;

    if (t_s < 0.8) {
        // Standstill warmup + launch throttle blip + engage 1st gear
        f1_gear = (t_s < 0.55) ? 0 : 1;
        speed_kmh = 0.0;
        if (t_s > 0.25 && t_s < 0.48) {
            thr = 0.72;
            raw_rpm = 4200.0 + (t_s - 0.25) / 0.23 * 6500.0;
        } else {
            thr = (t_s >= 0.55) ? 0.35 : 0.02;
            raw_rpm = 4400.0;
        }
    } else if (t_s < 6.5) {
        // Full throttle launch & crisp 1 -> 8 acceleration to 316 km/h
        double u = (t_s - 0.8) / 5.7;
        speed_kmh = 8.0 + u * 308.0;
        thr = 1.0;
        if (speed_kmh < 105.0) f1_gear = 1;
        else if (speed_kmh < 134.0) f1_gear = 2;
        else if (speed_kmh < 164.0) f1_gear = 3;
        else if (speed_kmh < 194.0) f1_gear = 4;
        else if (speed_kmh < 224.0) f1_gear = 5;
        else if (speed_kmh < 256.0) f1_gear = 6;
        else if (speed_kmh < 288.0) f1_gear = 7;
        else f1_gear = 8;
        raw_rpm = speed_kmh * GEAR_K[f1_gear];
    } else if (t_s < 9.0) {
        // Heavy braking zone downshifts 8 -> 2
        double u = (t_s - 6.5) / 2.5;
        speed_kmh = 316.0 - u * 236.0; // down to 80 km/h
        thr = 0.0;
        if (speed_kmh > 272.0) f1_gear = 8;
        else if (speed_kmh > 236.0) f1_gear = 7;
        else if (speed_kmh > 202.0) f1_gear = 6;
        else if (speed_kmh > 170.0) f1_gear = 5;
        else if (speed_kmh > 140.0) f1_gear = 4;
        else if (speed_kmh > 110.0) f1_gear = 3;
        else f1_gear = 2;
        raw_rpm = speed_kmh * GEAR_K[f1_gear];
    } else {
        // Corner exit throttle 2 -> 4
        double u = (t_s - 9.0) / 1.0;
        speed_kmh = 80.0 + u * 88.0;
        thr = 0.88;
        if (speed_kmh < 118.0) f1_gear = 2;
        else if (speed_kmh < 146.0) f1_gear = 3;
        else f1_gear = 4;
        raw_rpm = speed_kmh * GEAR_K[f1_gear];
    }

    out->gear_raw = (f1_gear == 0) ? 0 : (f1_gear + 1);
    out->speed_mps = (float) (speed_kmh / 3.6);
    out->raw_rpm = (float) raw_rpm;
    out->throttle = (float) thr;
    out->throttle_input = (float) thr;
}

static void real_ala_telem(double t_s, fgr4_telem_t *out) {
    // Models observed MEIZU_20 raw telemetry: compressed RPM scale (9300-14300) + accurate speed_mps & gear
    memset(out, 0, sizeof(*out));
    out->alive = true;
    out->rev_limiter_rpm = 15000.0f;
    out->user_vol = 1.0f;

    int g_raw;
    double spd_mps;
    double raw_rpm;
    double thr;

    if (t_s < 1.0) {
        g_raw = 0; spd_mps = 0.0; thr = 0.0; raw_rpm = 4200.0;
    } else if (t_s < 3.0) {
        double u = (t_s - 1.0) / 2.0;
        g_raw = (u < 0.65) ? 2 : 3;
        spd_mps = 3.0 + u * 31.0;
        thr = 1.0;
        raw_rpm = 9500.0 + u * 4500.0;
    } else if (t_s < 6.0) {
        double u = (t_s - 3.0) / 3.0;
        if (u < 0.30) g_raw = 4;
        else if (u < 0.60) g_raw = 5;
        else if (u < 0.85) g_raw = 6;
        else g_raw = 7;
        spd_mps = 34.0 + u * 42.0;
        thr = 1.0;
        raw_rpm = 11200.0 + 2500.0 * fmod(u * 4.0, 1.0);
    } else {
        double u = (t_s - 6.0) / 3.0;
        if (u < 0.25) g_raw = 6;
        else if (u < 0.50) g_raw = 5;
        else if (u < 0.75) g_raw = 4;
        else g_raw = 3;
        spd_mps = 76.0 - u * 48.0;
        thr = 0.0;
        // Simulate Ala Mobile transient raw_rpm drop to 9000 during off-throttle coast/downshift
        raw_rpm = 10800.0 - 1500.0 * u;
    }

    out->gear_raw = g_raw;
    out->speed_mps = (float) spd_mps;
    out->raw_rpm = (float) raw_rpm;
    out->throttle = (float) thr;
    out->throttle_input = (float) thr;
}

static int render_and_check_pu(const uint8_t *blob, size_t aeng_sz, int pu_id,
                               const char *tag, void (*telem_fn)(double, fgr4_telem_t *),
                               double duration_s, const char *wav_path) {
    fgr4_engine_t *eng = fgr4_engine_create(blob, aeng_sz, pu_id, 48000.0f);
    if (!eng) {
        fprintf(stderr, "[FAIL] pu=%d create failed\n", pu_id);
        return 1;
    }
    fgr4_engine_set_sync_decode(eng, true);

    const int blk = FGR4_CTL_BLOCK_FRAMES;
    const int n_blks = (int) ((duration_s * 48000.0) / blk);
    const int total_frames = n_blks * blk;
    float *stereo = (float *) calloc((size_t) total_frames * 2u, sizeof(float));
    if (!stereo) {
        fgr4_engine_free(eng);
        return 1;
    }

    int nan_cnt = 0;
    int hard_clip = 0;
    double sum_sq = 0.0;
    double peak = 0.0;
    int max_voices = 0;
    double seg_sq = 0.0;
    int seg_blks = 0;
    double min_100ms_rms = 1e9;

    for (int b = 0; b < n_blks; b++) {
        double t_s = (double) (b * blk) / 48000.0;
        fgr4_telem_t telem;
        telem_fn(t_s, &telem);
        float *dst = stereo + (size_t) b * blk * 2u;
        fgr4_engine_process(eng, dst, blk, 2, 48000.0f, &telem);
        for (int i = 0; i < blk * 2; i++) {
            float x = dst[i];
            if (!isfinite(x)) nan_cnt++;
            double ax = fabs((double) x);
            if (ax >= 0.9995) hard_clip++;
            if (ax > peak) peak = ax;
            sum_sq += (double) x * (double) x;
            if (t_s >= 1.2) seg_sq += (double) x * (double) x;
        }
        if (t_s >= 1.2) {
            seg_blks++;
            if (seg_blks == 20) {
                double seg_rms = sqrt(seg_sq / ((double) seg_blks * blk * 2.0));
                if (seg_rms < min_100ms_rms) min_100ms_rms = seg_rms;
                seg_sq = 0.0;
                seg_blks = 0;
            }
        }
        fgr4_diag_t d;
        fgr4_engine_get_diag(eng, &d);
        if (d.active_voices > max_voices) max_voices = d.active_voices;
    }
    if (min_100ms_rms > 1e8) min_100ms_rms = 0.0;

    fgr4_diag_t final_d;
    fgr4_engine_get_diag(eng, &final_d);
    double rms = sqrt(sum_sq / ((double) total_frames * 2.0));
    double rms_db = (rms > 1e-9) ? 20.0 * log10(rms) : -120.0;
    double peak_db = (peak > 1e-9) ? 20.0 * log10(peak) : -120.0;

    bool wav_ok = write_wav_stereo_48k(wav_path, stereo, total_frames);
    printf("[%-18s] voices_max=%2d sub=%3d/%3d cache=%5.2fMiB rms=%6.2fdBFS min100=%.4f pk=%6.2fdBFS (%.3f) nan=%d clip=%d wav=%d\n",
           tag, max_voices, final_d.cached_subsongs, final_d.total_subsongs,
           (double) final_d.cache_bytes / (1024.0 * 1024.0),
           rms_db, min_100ms_rms, peak_db, peak, nan_cnt, hard_clip, wav_ok ? 1 : 0);

    int fail = 0;
    if (nan_cnt != 0 || hard_clip != 0 || !wav_ok) fail++;
    if (rms_db < -28.0 || rms_db > -5.5) fail++;
    if (min_100ms_rms <= 0.015) fail++;
    if (max_voices >= FGR4_MAX_ACTIVE_VOICES) fail++;
    if (final_d.cache_bytes > FGR4_CACHE_MAX_BYTES) fail++;
    if (final_d.cached_subsongs <= 0 || max_voices <= 0) fail++;

    free(stereo);
    fgr4_engine_free(eng);
    if (fail) {
        fprintf(stderr, "[FAIL] %s failed audio quality or cache assertions\n", tag);
    }
    return fail;
}

static int test_async_pu3_zero_dropout(const uint8_t *blob, size_t aeng_sz) {
    fgr4_engine_t *eng = fgr4_engine_create(blob, aeng_sz, 3, 48000.0f);
    if (!eng) {
        fprintf(stderr, "[FAIL] pu3 async create failed\n");
        return 1;
    }

    int elapsed_ms = 0;
    fgr4_diag_t d;
    for (int iter = 0; iter < 160; iter++) {
        fgr4_engine_get_diag(eng, &d);
        if (d.cached_subsongs >= d.total_subsongs) break;
        struct timespec ts = { 0, 25000000L }; // 25 ms
        nanosleep(&ts, NULL);
        elapsed_ms += 25;
    }

    const int blk = FGR4_CTL_BLOCK_FRAMES;
    const int n_blks = (int) ((9.0 * 48000.0) / blk);
    float buf[FGR4_CTL_BLOCK_FRAMES * 2];
    int nan_cnt = 0;
    int hard_clip = 0;
    double seg_sq = 0.0;
    int seg_blks = 0;
    double min_seg_rms = 1e9;

    for (int b = 0; b < n_blks; b++) {
        double t_s = (double) (b * blk) / 48000.0;
        fgr4_telem_t telem;
        real_ala_telem(t_s, &telem);
        fgr4_engine_process(eng, buf, blk, 2, 48000.0f, &telem);
        for (int i = 0; i < blk * 2; i++) {
            if (!isfinite(buf[i])) nan_cnt++;
            if (fabsf(buf[i]) >= 0.9995f) hard_clip++;
            if (t_s >= 1.2) seg_sq += (double) buf[i] * (double) buf[i];
        }
        if (t_s >= 1.2) {
            seg_blks++;
            if (seg_blks == 20) { // 100 ms window
                double seg_rms = sqrt(seg_sq / ((double) seg_blks * blk * 2.0));
                if (seg_rms < min_seg_rms) min_seg_rms = seg_rms;
                seg_sq = 0.0;
                seg_blks = 0;
            }
        }
    }

    fgr4_engine_get_diag(eng, &d);
    double mb = (double) d.cache_bytes / (1024.0 * 1024.0);
    printf("[pu3_async_prewarm ] wait=%4dms sub=%3d/%3d cache=%5.2fMiB min_100ms_rms=%.4f nan=%d clip=%d\n",
           elapsed_ms, d.cached_subsongs, d.total_subsongs, mb, min_seg_rms, nan_cnt, hard_clip);

    int fail = 0;
    if (d.cached_subsongs != d.total_subsongs || d.total_subsongs != 268) fail++;
    if (d.cache_bytes > 90u * 1024u * 1024u) fail++;
    if (min_seg_rms <= 0.015) fail++;
    if (nan_cnt != 0 || hard_clip != 0) fail++;

    fgr4_engine_free(eng);
    if (fail) fprintf(stderr, "[FAIL] pu3_async_prewarm failed zero-dropout assertions\n");
    return fail;
}

static int test_fa26_part_throttle(const uint8_t *blob, size_t aeng_sz) {
    int fails = 0;
    const int blk = FGR4_CTL_BLOCK_FRAMES;
    const int settle_blks = (int) ((0.5 * 48000.0) / blk);
    const int sweep_blks = (int) ((3.0 * 48000.0) / blk);
    float buf[FGR4_CTL_BLOCK_FRAMES * 2];

    for (int pu = 5; pu < AENG_PU_COUNT; pu++) {
        fgr4_engine_t *eng = fgr4_engine_create(blob, aeng_sz, pu, 48000.0f);
        if (!eng) {
            fprintf(stderr, "[FAIL] pu=%d part-throttle create failed\n", pu);
            return 1;
        }
        fgr4_engine_set_sync_decode(eng, true);

        int nan_cnt = 0;
        int hard_clip = 0;
        double seg_sq = 0.0;
        int seg_blks = 0;
        double min_100ms_rms = 1e9;

        for (int b = 0; b < settle_blks + sweep_blks; b++) {
            double thr = 0.10;
            if (b >= settle_blks) {
                double u = (double) (b - settle_blks) / (double) (sweep_blks - 1);
                // Smooth 0.10 -> 0.50 -> 0.90 -> 0.50 -> 0.10 sweep
                thr = (u <= 0.5) ? (0.10 + (u / 0.5) * 0.80) : (0.90 - ((u - 0.5) / 0.5) * 0.80);
            }
            fgr4_telem_t telem = {
                .alive = true,
                .gear_raw = 5,
                .speed_mps = 40.3f,
                .raw_rpm = 9000.0f,
                .throttle = (float) thr,
                .throttle_input = (float) thr,
                .rev_limiter_rpm = 15000.0f,
                .user_vol = 1.0f,
            };
            fgr4_engine_process(eng, buf, blk, 2, 48000.0f, &telem);
            for (int i = 0; i < blk * 2; i++) {
                if (!isfinite(buf[i])) nan_cnt++;
                if (fabsf(buf[i]) >= 0.9995f) hard_clip++;
                if (b >= settle_blks) seg_sq += (double) buf[i] * (double) buf[i];
            }
            if (b >= settle_blks) {
                seg_blks++;
                if (seg_blks == 20) {
                    double seg_rms = sqrt(seg_sq / ((double) seg_blks * blk * 2.0));
                    if (seg_rms < min_100ms_rms) min_100ms_rms = seg_rms;
                    seg_sq = 0.0;
                    seg_blks = 0;
                }
            }
        }
        if (min_100ms_rms > 1e8) min_100ms_rms = 0.0;
        printf("[%-18s] 9k_part_thr min100=%.4f nan=%d clip=%d\n",
               PU_SHORT[pu], min_100ms_rms, nan_cnt, hard_clip);
        if (min_100ms_rms <= 0.025 || nan_cnt != 0 || hard_clip != 0) {
            fprintf(stderr, "[FAIL] %s failed part-throttle continuity assertions\n", PU_SHORT[pu]);
            fails++;
        }
        fgr4_engine_free(eng);
    }
    return fails;
}

int main(int argc, char **argv) {
    const char *aeng_path = (argc >= 2) ? argv[1]
        : "build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng";
    const char *zbin_path = (argc >= 3) ? argv[2]
        : "app/src/main/assets/fsb5_vorbis_setups.zbin";
    const char *out_dir = (argc >= 4) ? argv[3] : "/tmp/sound_cmp";

    mkdir(out_dir, 0755);

    size_t zbin_sz = 0;
    uint8_t *zbin = read_all_file(zbin_path, &zbin_sz);
    if (!zbin || !fmod_bank_init_vorbis_setups(zbin, zbin_sz)) {
        fprintf(stderr, "[FAIL] cannot load vorbis setups %s\n", zbin_path);
        free(zbin);
        return 1;
    }
    free(zbin);

    if (!fmod_bank_register_aeng_mmap(aeng_path, 0u, 0u)) {
        fprintf(stderr, "[FAIL] cannot mmap %s\n", aeng_path);
        return 1;
    }
    size_t aeng_sz = 0;
    const uint8_t *blob = fmod_bank_get_aeng_blob(&aeng_sz);
    if (!blob || fmod_bank_get_aeng_version() != AENG_V4_VERSION) {
        fprintf(stderr, "[FAIL] expected AENG v4 container\n");
        return 1;
    }

    int fails = 0;
    char wav_path[512];
    for (int pu = 0; pu < AENG_PU_COUNT; pu++) {
        snprintf(wav_path, sizeof(wav_path), "%s/c_%s.wav", out_dir, PU_SHORT[pu]);
        fails += render_and_check_pu(blob, aeng_sz, pu, PU_SHORT[pu], synth_drive_telem, 10.0, wav_path);
    }

    for (int pu = 0; pu <= 5; pu++) {
        char real_tag[32];
        snprintf(real_tag, sizeof(real_tag), "%s_real_ala", PU_SHORT[pu]);
        snprintf(wav_path, sizeof(wav_path), "%s/c_%s_real_ala.wav", out_dir, PU_SHORT[pu]);
        fails += render_and_check_pu(blob, aeng_sz, pu, real_tag, real_ala_telem, 9.0, wav_path);
    }

    fails += test_fa26_part_throttle(blob, aeng_sz);
    fails += test_async_pu3_zero_dropout(blob, aeng_sz);

    if (fails > 0) {
        fprintf(stderr, "FAILED %d assertions\n", fails);
        return 1;
    }
    printf("[ALL 10 PUs + REAL ALA TELEMETRY PASSED]\n");
    return 0;
}
