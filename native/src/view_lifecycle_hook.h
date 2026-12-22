// View lifecycle binding is version- and engine-specific.
#pragma once
#include <stdbool.h>
#include <stdint.h>

typedef struct {
    uintptr_t odo_awake_offset;
    uintptr_t odo_update_offset;
    uintptr_t odo_on_destroy_offset;
    uintptr_t odo_camera_main_field;
    uintptr_t car_cam_late_update_call_offset;
    uintptr_t car_cam_set_box_cam_offset;
    uintptr_t car_cam_change_view_offset;
    uintptr_t car_cam_my_camera_field;
    uintptr_t replay_tv_handling_offset;
    uintptr_t cm_brain_push_state_offset;
    uintptr_t view_get_player_car_offset;
    unsigned char view_engine_build_id[20];
} view_lifecycle_config_t;

bool view_lifecycle_install_hooks(const view_lifecycle_config_t *config);
