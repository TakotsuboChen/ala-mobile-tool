#include "aaudio_output.h"

#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#if defined(__ANDROID__) && !defined(FMOD_HOST_TEST)

#include <aaudio/AAudio.h>
#include <dlfcn.h>
#include <errno.h>
#include <pthread.h>
#include <semaphore.h>
#include <unistd.h>

#include "native_log.h"

#define TAG "EngineSoundAAudio"

#define AAUDIO_TARGET_SR        48000
#define AAUDIO_IDLE_GRACE_NS    350000000LL   // 350 ms idle fade grace when paused / stopped
#define AAUDIO_HB_TIMEOUT_NS    1000000000LL  // 1000 ms heartbeat tolerance for Unity GC hitches
#define AAUDIO_FADE_MS          15.0f         // 15 ms click-free fade-in / fade-out ramp
#define AAUDIO_MAX_FAILS        4            // Permanent fallback trigger after 4 open failures
#define AAUDIO_USAGE_GAME_VAL   14           // AAUDIO_USAGE_GAME (API 28+)
#define AAUDIO_CONTENT_MUSIC    2            // AAUDIO_CONTENT_TYPE_MUSIC (API 28+)

typedef void (*pfn_set_usage_t)(AAudioStreamBuilder *, int32_t);
typedef void (*pfn_set_content_t)(AAudioStreamBuilder *, int32_t);

static struct {
    // Worker lifecycle synchronization (never locked on RT callback thread or notify fast path)
    pthread_mutex_t life_mtx;
    atomic_bool worker_started;
    atomic_bool shutting_down;
    pthread_t worker_thread;
    sem_t wake_sem;
    atomic_bool sem_inited;

    // Shared desired state updated lock-free by game thread
    atomic_bool want_active;
    atomic_bool paused;
    _Atomic(aaudio_render_cb_t) render_cb;
    atomic_int_least64_t last_active_ns;
    atomic_bool open_requested;

    // Stream & health status updated by worker / error callback
    atomic_bool stream_live;
    atomic_bool need_reconnect;
    atomic_int last_error;
    atomic_bool permanent_fail;
    atomic_int sample_rate;
    atomic_int xrun_count;
} g_aa = {
    .life_mtx = PTHREAD_MUTEX_INITIALIZER,
};

// RT-thread-only envelope state (reset before stream start while RT thread does not exist).
static float g_rt_fade_gain = 0.0f;

static int64_t mono_now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + (int64_t)ts.tv_nsec;
}

static void apply_optional_api28_attrs(AAudioStreamBuilder *builder) {
    static pfn_set_usage_t s_set_usage = NULL;
    static pfn_set_content_t s_set_content = NULL;
    static atomic_bool s_resolved = false;
    if (!atomic_load_explicit(&s_resolved, memory_order_acquire)) {
        void *lib = dlopen("libaaudio.so", RTLD_NOLOAD | RTLD_NOW);
        if (!lib) lib = dlopen("libaaudio.so", RTLD_NOW);
        if (lib) {
            s_set_usage = (pfn_set_usage_t)dlsym(lib, "AAudioStreamBuilder_setUsage");
            s_set_content = (pfn_set_content_t)dlsym(lib, "AAudioStreamBuilder_setContentType");
        }
        atomic_store_explicit(&s_resolved, true, memory_order_release);
    }
    if (s_set_usage) s_set_usage(builder, AAUDIO_USAGE_GAME_VAL);
    if (s_set_content) s_set_content(builder, AAUDIO_CONTENT_MUSIC);
}

static aaudio_data_callback_result_t aaudio_data_cb(AAudioStream *stream, void *user_data,
                                                    void *audio_data, int32_t num_frames) {
    (void)stream;
    (void)user_data;
    if (!audio_data || num_frames <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE;

    float *out = (float *)audio_data;
    const int sr = atomic_load_explicit(&g_aa.sample_rate, memory_order_relaxed);
    const int eff_sr = (sr > 8000) ? sr : AAUDIO_TARGET_SR;

    const bool want = atomic_load_explicit(&g_aa.want_active, memory_order_acquire);
    const bool paused = atomic_load_explicit(&g_aa.paused, memory_order_acquire);
    const aaudio_render_cb_t cb = atomic_load_explicit(&g_aa.render_cb, memory_order_acquire);
    const int64_t last_ns = atomic_load_explicit(&g_aa.last_active_ns, memory_order_acquire);
    const bool hb_alive = (last_ns > 0) && ((mono_now_ns() - last_ns) <= AAUDIO_HB_TIMEOUT_NS);

    const float target_gain = (want && !paused && hb_alive && cb != NULL) ? 1.0f : 0.0f;

    // Already silent and no active demand -> output pure zeros with minimal CPU.
    if (target_gain <= 0.0f && g_rt_fade_gain <= 0.0001f) {
        g_rt_fade_gain = 0.0f;
        memset(out, 0, (size_t)num_frames * 2u * sizeof(float));
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    if (cb != NULL) {
        cb(out, (int)num_frames, eff_sr);
    } else {
        memset(out, 0, (size_t)num_frames * 2u * sizeof(float));
    }

    // Smooth click-free 15 ms linear envelope when entering/exiting pause or stream boundaries.
    if (target_gain != g_rt_fade_gain) {
        const float step = 1.0f / (0.001f * AAUDIO_FADE_MS * (float)eff_sr);
        float g = g_rt_fade_gain;
        for (int32_t i = 0; i < num_frames; ++i) {
            if (g < target_gain) {
                g += step;
                if (g > target_gain) g = target_gain;
            } else {
                g -= step;
                if (g < target_gain) g = target_gain;
            }
            out[2 * i] *= g;
            out[2 * i + 1] *= g;
        }
        g_rt_fade_gain = g;
    } else if (target_gain < 0.9999f) {
        for (int32_t i = 0; i < num_frames * 2; ++i) {
            out[i] *= target_gain;
        }
    }

    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

static void aaudio_error_cb(AAudioStream *stream, void *user_data, aaudio_result_t error) {
    (void)stream;
    (void)user_data;
    // Never close/reopen or take heavy locks on AAudio error callback thread; wake worker instead.
    atomic_store_explicit(&g_aa.last_error, (int)error, memory_order_relaxed);
    atomic_store_explicit(&g_aa.need_reconnect, true, memory_order_release);
    if (atomic_load_explicit(&g_aa.sem_inited, memory_order_acquire)) {
        sem_post(&g_aa.wake_sem);
    }
}

static void close_stream_internal(AAudioStream **stream_ptr) {
    AAudioStream *s = *stream_ptr;
    if (!s) return;
    atomic_store_explicit(&g_aa.stream_live, false, memory_order_release);
    AAudioStream_requestStop(s);
    AAudioStream_close(s);
    *stream_ptr = NULL;
    atomic_store_explicit(&g_aa.sample_rate, 0, memory_order_relaxed);
    atomic_store_explicit(&g_aa.xrun_count, 0, memory_order_relaxed);
}

static AAudioStream *try_open_mode(aaudio_performance_mode_t perf_mode, int *out_err) {
    AAudioStreamBuilder *builder = NULL;
    aaudio_result_t res = AAudio_createStreamBuilder(&builder);
    if (res != AAUDIO_OK || !builder) {
        if (out_err) *out_err = (int)res;
        return NULL;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSampleRate(builder, AAUDIO_TARGET_SR);
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, perf_mode);
    apply_optional_api28_attrs(builder);
    AAudioStreamBuilder_setDataCallback(builder, aaudio_data_cb, NULL);
    AAudioStreamBuilder_setErrorCallback(builder, aaudio_error_cb, NULL);

    AAudioStream *stream = NULL;
    res = AAudioStreamBuilder_openStream(builder, &stream);
    AAudioStreamBuilder_delete(builder);
    if (res != AAUDIO_OK || !stream) {
        if (out_err) *out_err = (int)res;
        return NULL;
    }

    const int32_t actual_sr = AAudioStream_getSampleRate(stream);
    const int32_t actual_ch = AAudioStream_getChannelCount(stream);
    const aaudio_format_t actual_fmt = AAudioStream_getFormat(stream);
    if (actual_ch != 2 || actual_fmt != AAUDIO_FORMAT_PCM_FLOAT || actual_sr <= 8000) {
        native_log_print(ANDROID_LOG_WARN, TAG,
                         "Unexpected stream params sr=%d ch=%d fmt=%d (mode=%d)",
                         actual_sr, actual_ch, (int)actual_fmt, (int)perf_mode);
        AAudioStream_close(stream);
        if (out_err) *out_err = (int)AAUDIO_ERROR_INVALID_FORMAT;
        return NULL;
    }

    const int32_t burst = AAudioStream_getFramesPerBurst(stream);
    const int32_t cap = AAudioStream_getBufferCapacityInFrames(stream);
    if (burst > 0 && cap > 0) {
        // Use 3x burst in LOW_LATENCY (>= 256 frames) or 2x burst in NONE mode to avoid XRuns.
        int32_t target_buf = (perf_mode == AAUDIO_PERFORMANCE_MODE_LOW_LATENCY) ? (burst * 3) : (burst * 2);
        if (target_buf < 256) target_buf = 256;
        if (target_buf > cap) target_buf = cap;
        AAudioStream_setBufferSizeInFrames(stream, target_buf);
    }

    // Stream callbacks are not running yet; reset RT envelope safely before requestStart.
    g_rt_fade_gain = 0.0f;
    atomic_store_explicit(&g_aa.sample_rate, actual_sr, memory_order_release);
    atomic_store_explicit(&g_aa.xrun_count, 0, memory_order_relaxed);
    atomic_store_explicit(&g_aa.need_reconnect, false, memory_order_release);

    res = AAudioStream_requestStart(stream);
    if (res != AAUDIO_OK) {
        AAudioStream_close(stream);
        atomic_store_explicit(&g_aa.sample_rate, 0, memory_order_relaxed);
        if (out_err) *out_err = (int)res;
        return NULL;
    }

    atomic_store_explicit(&g_aa.stream_live, true, memory_order_release);
    if (out_err) *out_err = (int)AAUDIO_OK;
    native_log_print(ANDROID_LOG_INFO, TAG,
                     "AAudio started: mode=%s sr=%d burst=%d buf=%d cap=%d",
                     (perf_mode == AAUDIO_PERFORMANCE_MODE_LOW_LATENCY) ? "LOW_LATENCY" : "NONE",
                     actual_sr, burst,
                     AAudioStream_getBufferSizeInFrames(stream), cap);
    return stream;
}

static bool should_hold_stream_open(int64_t now_ns) {
    const int64_t last_ns = atomic_load_explicit(&g_aa.last_active_ns, memory_order_acquire);
    if (last_ns <= 0) return false;
    const bool want = atomic_load_explicit(&g_aa.want_active, memory_order_acquire);
    const bool paused = atomic_load_explicit(&g_aa.paused, memory_order_acquire);
    const int64_t grace_ns = (want && !paused) ? AAUDIO_HB_TIMEOUT_NS : AAUDIO_IDLE_GRACE_NS;
    return (now_ns - last_ns) <= grace_ns;
}

static void *aaudio_worker_main(void *arg) {
    (void)arg;
    AAudioStream *stream = NULL;
    int consecutive_fails = 0;

    while (!atomic_load_explicit(&g_aa.shutting_down, memory_order_acquire)) {
        atomic_store_explicit(&g_aa.open_requested, false, memory_order_release);
        const int64_t now_ns = mono_now_ns();

        // Check reconnect signal from errorCallback first.
        if (atomic_exchange_explicit(&g_aa.need_reconnect, false, memory_order_acq_rel)) {
            const int err = atomic_load_explicit(&g_aa.last_error, memory_order_relaxed);
            native_log_print(ANDROID_LOG_WARN, TAG,
                             "AAudio stream error=%d (%s); closing for reconnect",
                             err, AAudio_convertResultToText(err));
            close_stream_internal(&stream);
        }

        const bool perm_failed = atomic_load_explicit(&g_aa.permanent_fail, memory_order_acquire);
        const bool hold_open = !perm_failed && should_hold_stream_open(now_ns);
        const bool active_now = hold_open &&
                                atomic_load_explicit(&g_aa.want_active, memory_order_acquire) &&
                                !atomic_load_explicit(&g_aa.paused, memory_order_acquire);

        if (stream != NULL) {
            atomic_store_explicit(&g_aa.xrun_count, AAudioStream_getXRunCount(stream),
                                  memory_order_relaxed);
            if (!hold_open) {
                native_log_print(ANDROID_LOG_INFO, TAG, "Closing AAudio stream after 350 ms idle grace");
                close_stream_internal(&stream);
            }
        }

        if (stream == NULL && active_now && !perm_failed) {
            int err = 0;
            stream = try_open_mode(AAUDIO_PERFORMANCE_MODE_LOW_LATENCY, &err);
            if (!stream) {
                native_log_print(ANDROID_LOG_WARN, TAG,
                                 "LOW_LATENCY open failed (%d: %s), retrying NONE mode",
                                 err, AAudio_convertResultToText(err));
                stream = try_open_mode(AAUDIO_PERFORMANCE_MODE_NONE, &err);
            }
            if (stream) {
                consecutive_fails = 0;
            } else {
                consecutive_fails++;
                native_log_print(ANDROID_LOG_ERROR, TAG,
                                 "AAudio open failed (%d/%d), err=%d (%s)",
                                 consecutive_fails, AAUDIO_MAX_FAILS,
                                 err, AAudio_convertResultToText(err));
                if (consecutive_fails >= AAUDIO_MAX_FAILS) {
                    atomic_store_explicit(&g_aa.permanent_fail, true, memory_order_release);
                    native_log_print(ANDROID_LOG_ERROR, TAG,
                                     "AAudio permanently disabled after %d open failures; fallback to Unity mixer",
                                     AAUDIO_MAX_FAILS);
                } else {
                    // Exponential backoff before next open attempt while remaining responsive to shutdown.
                    usleep((useconds_t)(120000 * consecutive_fails));
                    continue;
                }
            }
        }

        if (atomic_load_explicit(&g_aa.shutting_down, memory_order_acquire)) break;

        if (stream != NULL) {
            // Poll every 80 ms while stream is running to catch 350 ms idle grace and XRun stats.
            struct timespec ts;
            clock_gettime(CLOCK_REALTIME, &ts);
            ts.tv_nsec += 80000000L;
            if (ts.tv_nsec >= 1000000000L) {
                ts.tv_sec += 1;
                ts.tv_nsec -= 1000000000L;
            }
            while (sem_timedwait(&g_aa.wake_sem, &ts) == -1 && errno == EINTR) {}
        } else {
            // Sleep until notify_state wakes us for a new open request or shutdown.
            while (sem_wait(&g_aa.wake_sem) == -1 && errno == EINTR) {}
        }
        while (sem_trywait(&g_aa.wake_sem) == 0) {}
    }

    close_stream_internal(&stream);
    return NULL;
}

static void ensure_worker_started(void) {
    pthread_mutex_lock(&g_aa.life_mtx);
    if (!atomic_load_explicit(&g_aa.worker_started, memory_order_acquire) &&
        !atomic_load_explicit(&g_aa.shutting_down, memory_order_acquire)) {
        if (!atomic_load_explicit(&g_aa.sem_inited, memory_order_acquire)) {
            sem_init(&g_aa.wake_sem, 0, 0);
            atomic_store_explicit(&g_aa.sem_inited, true, memory_order_release);
        }
        if (pthread_create(&g_aa.worker_thread, NULL, aaudio_worker_main, NULL) == 0) {
            atomic_store_explicit(&g_aa.worker_started, true, memory_order_release);
        } else {
            native_log_print(ANDROID_LOG_ERROR, TAG, "Failed to create AAudio worker thread");
        }
    }
    pthread_mutex_unlock(&g_aa.life_mtx);
}

void aaudio_output_notify_state(bool want_active, bool paused, aaudio_render_cb_t cb) {
    atomic_store_explicit(&g_aa.render_cb, cb, memory_order_release);
    atomic_store_explicit(&g_aa.paused, paused, memory_order_release);
    atomic_store_explicit(&g_aa.want_active, want_active, memory_order_release);

    if (want_active && !paused) {
        atomic_store_explicit(&g_aa.last_active_ns, mono_now_ns(), memory_order_release);
        if (atomic_load_explicit(&g_aa.permanent_fail, memory_order_acquire)) {
            return;
        }
        if (!atomic_load_explicit(&g_aa.worker_started, memory_order_acquire) &&
            !atomic_load_explicit(&g_aa.shutting_down, memory_order_acquire)) {
            ensure_worker_started();
        }
        if (!atomic_load_explicit(&g_aa.stream_live, memory_order_acquire) &&
            !atomic_exchange_explicit(&g_aa.open_requested, true, memory_order_acq_rel)) {
            if (atomic_load_explicit(&g_aa.sem_inited, memory_order_acquire)) {
                sem_post(&g_aa.wake_sem);
            }
        }
    } else if (!want_active && atomic_load_explicit(&g_aa.worker_started, memory_order_acquire) &&
               !atomic_load_explicit(&g_aa.stream_live, memory_order_acquire)) {
        atomic_store_explicit(&g_aa.open_requested, false, memory_order_release);
    }
}

void aaudio_output_shutdown(void) {
    atomic_store_explicit(&g_aa.want_active, false, memory_order_release);
    atomic_store_explicit(&g_aa.shutting_down, true, memory_order_release);

    pthread_mutex_lock(&g_aa.life_mtx);
    if (atomic_load_explicit(&g_aa.sem_inited, memory_order_acquire)) {
        sem_post(&g_aa.wake_sem);
    }
    if (atomic_load_explicit(&g_aa.worker_started, memory_order_acquire)) {
        pthread_join(g_aa.worker_thread, NULL);
        atomic_store_explicit(&g_aa.worker_started, false, memory_order_release);
    }
    if (atomic_load_explicit(&g_aa.sem_inited, memory_order_acquire)) {
        while (sem_trywait(&g_aa.wake_sem) == 0) {}
    }
    atomic_store_explicit(&g_aa.shutting_down, false, memory_order_release);
    atomic_store_explicit(&g_aa.permanent_fail, false, memory_order_release);
    atomic_store_explicit(&g_aa.open_requested, false, memory_order_release);
    atomic_store_explicit(&g_aa.need_reconnect, false, memory_order_release);
    atomic_store_explicit(&g_aa.last_active_ns, 0, memory_order_release);
    pthread_mutex_unlock(&g_aa.life_mtx);
}

bool aaudio_output_has_failed(void) {
    return atomic_load_explicit(&g_aa.permanent_fail, memory_order_acquire);
}

bool aaudio_output_is_running(void) {
    return atomic_load_explicit(&g_aa.stream_live, memory_order_acquire) &&
           !atomic_load_explicit(&g_aa.permanent_fail, memory_order_acquire);
}

int aaudio_output_get_sample_rate(void) {
    return atomic_load_explicit(&g_aa.sample_rate, memory_order_relaxed);
}

int32_t aaudio_output_get_xrun_count(void) {
    return atomic_load_explicit(&g_aa.xrun_count, memory_order_relaxed);
}

#else // Host stub build (FMOD_HOST_TEST)

void aaudio_output_notify_state(bool want_active, bool paused, aaudio_render_cb_t cb) {
    (void)want_active;
    (void)paused;
    (void)cb;
}
void aaudio_output_shutdown(void) {}
bool aaudio_output_has_failed(void) { return true; }
bool aaudio_output_is_running(void) { return false; }
int aaudio_output_get_sample_rate(void) { return 0; }
int32_t aaudio_output_get_xrun_count(void) { return 0; }

#endif
