#ifndef AAUDIO_OUTPUT_H
#define AAUDIO_OUTPUT_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Real-time stereo float32 render callback invoked by AAudio (must be lock-free, no I/O).
typedef void (*aaudio_render_cb_t)(float *stereo_out, int num_frames, int sample_rate);

// Updates desired playback state from the Unity/game main thread (non-blocking, lock-free fast path).
// - want_active: true while the player car F1 audio should remain alive.
// - paused: true when Time.timeScale <= 0.001 or AudioListener.pause is active.
// - cb: lock-free DSP fill callback for stereo interleaved 48 kHz float32 frames.
void aaudio_output_notify_state(bool want_active, bool paused, aaudio_render_cb_t cb);

// Stops the AAudio stream & joins the background management thread cleanly.
void aaudio_output_shutdown(void);

// Returns true if 4 consecutive AAudio open/start failures occurred (fallback to Unity mixer).
bool aaudio_output_has_failed(void);

// Returns true while an AAudio stream is open and running.
bool aaudio_output_is_running(void);

// Returns negotiated hardware sample rate in Hz (e.g. 48000), or 0 if not currently open.
int aaudio_output_get_sample_rate(void);

// Returns the stream's cumulative XRun (underrun) count, or 0 if not open.
int32_t aaudio_output_get_xrun_count(void);

#ifdef __cplusplus
}
#endif

#endif // AAUDIO_OUTPUT_H
