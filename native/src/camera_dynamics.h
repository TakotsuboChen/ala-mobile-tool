// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdbool.h>

typedef struct {
    float x, y, z;
} vec3_t;

typedef struct {
    float x, y, z, w;
} quat_t;

typedef struct {
    float strength, speed_fov, horizon, look_ahead, inertia, road_motion, near_clip;
    float brake, throttle, return_time, fov_start, fov_end, look_limit, look_response, vibration, landing;
} dynamics_config_t;

typedef enum { MOTION_COCKPIT, MOTION_POD, MOTION_CHASE } camera_motion_style_t;

typedef struct {
    vec3_t velocity, right, up, forward;
    float brake, throttle, steer, kerb, yaw_rate;
    bool grounded;
} vehicle_sample_t;

typedef struct {
    bool has_previous;
    bool was_grounded;
    vec3_t previous_velocity;
    vec3_t filtered_velocity;
    float speed, lateral, brake, throttle, look, fov, ground_blend;
    float longitudinal_accel, lateral_accel, vertical_baseline;
    float brake_input, throttle_input, turn_intent;
    float braking_load, brake_surge;
    float acceleration_load, surge;
    float road, kerb_pulse, previous_kerb, descent, landing_pulse, road_phase;
    float airborne_time, road_holdoff;
    float lateral_baseline, road_side;
    float vibration, vibration_phase;
} dynamics_state_t;

typedef struct {
    float fov, pitch, yaw, roll;
    vec3_t offset;
} camera_motion_t;

float camera_clamp(float value, float minimum, float maximum);
float camera_dot(vec3_t a, vec3_t b);
bool camera_finite_vector(vec3_t v);
bool camera_valid_rotation(quat_t q);
quat_t camera_quat_normalize(quat_t q);
quat_t camera_quat_multiply(quat_t a, quat_t b);
quat_t camera_quat_axis(float degrees, float x, float y, float z);
bool camera_same_rotation(quat_t a, quat_t b);
void camera_quat_axes(quat_t q, vec3_t *right, vec3_t *up, vec3_t *forward);
bool dynamics_enabled(dynamics_config_t config);
void dynamics_step(dynamics_state_t *state, vehicle_sample_t sample, dynamics_config_t config,
                   float dt, camera_motion_style_t style);
camera_motion_t dynamics_motion(const dynamics_state_t *state, dynamics_config_t config,
                                quat_t camera_rotation, vec3_t vehicle_forward, camera_motion_style_t style);
