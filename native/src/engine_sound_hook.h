#ifndef ENGINE_SOUND_HOOK_H
#define ENGINE_SOUND_HOOK_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    bool enable_engine_sound;

    // Method RVAs in libil2cpp.so
    uintptr_t engine_creator_on_audio_filter_read_offset;
    uintptr_t engine_creator_update_parameters_offset;
    uintptr_t engine_audio_update_offset;
    uintptr_t engine_audio_stop_sound_offset;
    uintptr_t engine_audio_on_destroy_offset;
    uintptr_t engine_audio_set_sound_levels_offset;
    uintptr_t engine_audio_on_cam_changed_offset;
    uintptr_t drivetrain_compute_ers_torque_offset;
    uintptr_t rigidbody_get_velocity_offset;
    uintptr_t audio_source_set_volume_offset;
    uintptr_t time_get_time_scale_offset;
    uintptr_t audio_listener_get_pause_offset;
    uintptr_t behaviour_get_enabled_offset;
    uintptr_t behaviour_set_enabled_offset;
    uintptr_t audio_source_play_offset;
    uintptr_t audio_source_get_is_playing_offset;
    uintptr_t audio_source_set_spatial_blend_offset;
    uintptr_t audio_source_set_spatialize_offset;
    uintptr_t audio_source_set_bypass_effects_offset;
    uintptr_t audio_source_set_bypass_listener_effects_offset;
    uintptr_t audio_source_set_bypass_reverb_zones_offset;
    uintptr_t audio_source_set_doppler_level_offset;
    uintptr_t audio_source_set_min_distance_offset;
    uintptr_t audio_source_set_max_distance_offset;
    uintptr_t audio_source_set_rolloff_mode_offset;
    uintptr_t sound_controller_gear_shift_update_offset;
    uintptr_t sound_controller_wind_sound_update_offset;
} engine_sound_hook_config_t;

bool engine_sound_install_hooks(const engine_sound_hook_config_t *config);
void engine_sound_uninstall_hooks(void);

// Single runtime switch source of truth (can toggle seamlessly mid-race)
void engine_sound_set_enabled(bool enabled);
bool engine_sound_is_enabled(void);

// Loads FMOD FSB5 Vorbis setup lookup table (`assets/fsb5_vorbis_setups.zbin`) once.
bool engine_sound_load_vorbis_setups(const uint8_t *zbin_data, size_t size);

// Registers built-in AENG v2/v3 multi-PU soundbank & pre-decodes default/active PU.
bool engine_sound_load_bank(const uint8_t *data, size_t size);

// Registers built-in AENG v2/v3 multi-PU soundbank via zero-copy read-only mmap on path[offset..offset+length].
bool engine_sound_load_bank_file(const char *path, size_t offset, size_t length);

// Registers an external Assetto Corsa FMOD `.bank` override (and optional GUIDs.txt) for a car/team
// target_slot: 0..20 = specific teamIndex (carId/2), -1 = global default `.bank` fallback,
// or -2023 / -2026 = era override.
bool engine_sound_register_ac_bank(int target_slot, const uint8_t *bank_data, size_t bank_size,
                                   const char *guids_txt, size_t guids_len, const char *label);

bool engine_sound_is_bank_ready(void);

#ifdef __cplusplus
}
#endif

#endif // ENGINE_SOUND_HOOK_H
