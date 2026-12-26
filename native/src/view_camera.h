// SPDX-License-Identifier: Apache-2.0
#ifndef VIEW_CAMERA_H
#define VIEW_CAMERA_H

#include "camera_dynamics.h"
#include <stddef.h>
#include <stdint.h>

typedef enum {
    VIEW_AVAILABLE, VIEW_HOOKS_UNAVAILABLE, VIEW_ENGINE_MISMATCH, VIEW_API_UNAVAILABLE
} view_availability_t;

typedef struct {
    float fov, near_clip;
    vec3_t world_shift;
    quat_t world_rotation;
    bool rotated;
} view_camera_pose_t;

bool view_camera_prepare(void *(*resolve)(const char *), void *(*transform)(void *),
                         void (*rotation)(void *, quat_t *), uintptr_t player_rva,
                         const unsigned char *build_id, size_t build_id_size);
void view_camera_set_unavailable(view_availability_t reason);
bool view_camera_requested(void);
void view_camera_set_near_supported(bool available);
void view_camera_reset(bool in_race);
void view_camera_sample(void *controller, void *camera);
view_camera_pose_t view_camera_pose(void *camera, float stock_fov, float stock_near,
                                  float far_clip, quat_t stock_rotation, bool hud_override, float hud_fov);
#endif
