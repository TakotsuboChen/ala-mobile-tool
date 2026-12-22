// SPDX-License-Identifier: Apache-2.0
#include "camera_dynamics.h"

#include <math.h>

#define RAD_PER_DEG 0.017453292519943295f
#define DEG_PER_RAD 57.29577951308232f
#define FULL_CYCLE 6.283185307179586f

float camera_clamp(float value, float minimum, float maximum) {
    if (!isfinite(value)) return 0.0f;
    return fmaxf(minimum, fminf(maximum, value));
}

float camera_dot(vec3_t a, vec3_t b) {
    return a.x * b.x + a.y * b.y + a.z * b.z;
}

bool camera_finite_vector(vec3_t v) {
    return isfinite(v.x) && isfinite(v.y) && isfinite(v.z);
}

bool camera_valid_rotation(quat_t q) {
    float length = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w;
    return isfinite(length) && length > 1e-12f;
}

quat_t camera_quat_normalize(quat_t q) {
    if (!camera_valid_rotation(q)) return (quat_t) {0, 0, 0, 1};
    float scale = 1.0f / sqrtf(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w);
    return (quat_t) {q.x * scale, q.y * scale, q.z * scale, q.w * scale};
}

quat_t camera_quat_multiply(quat_t a, quat_t b) {
    return (quat_t) {
        a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
    };
}

quat_t camera_quat_axis(float degrees, float x, float y, float z) {
    float half = degrees * (0.5f * RAD_PER_DEG);
    float s = sinf(half);
    return (quat_t) {s * x, s * y, s * z, cosf(half)};
}

bool camera_same_rotation(quat_t a, quat_t b) {
    if (!camera_valid_rotation(a) || !camera_valid_rotation(b)) return false;
    a = camera_quat_normalize(a);
    b = camera_quat_normalize(b);
    float sign = a.x*b.x + a.y*b.y + a.z*b.z + a.w*b.w < 0.0f ? -1.0f : 1.0f;
    float x = a.x - sign*b.x, y = a.y - sign*b.y, z = a.z - sign*b.z, w = a.w - sign*b.w;
    return x*x + y*y + z*z + w*w < 2.0e-7f;
}

void camera_quat_axes(quat_t q, vec3_t *right, vec3_t *up, vec3_t *forward) {
    float xx = q.x*q.x, yy = q.y*q.y, zz = q.z*q.z;
    float xy = q.x*q.y, xz = q.x*q.z, yz = q.y*q.z;
    float wx = q.w*q.x, wy = q.w*q.y, wz = q.w*q.z;
    *right = (vec3_t) {1 - 2*(yy+zz), 2*(xy+wz), 2*(xz-wy)};
    *up = (vec3_t) {2*(xy-wz), 1 - 2*(xx+zz), 2*(yz+wx)};
    *forward = (vec3_t) {2*(xz+wy), 2*(yz-wx), 1 - 2*(xx+yy)};
}

bool dynamics_enabled(dynamics_config_t c) {
    return c.strength > 0 && (c.speed_fov > 0 || c.horizon > 0 ||
        (c.look_ahead > 0 && c.look_limit > 0) || c.inertia > 0 || c.road_motion > 0 ||
        c.brake > 0 || c.throttle > 0 || c.vibration > 0 || c.landing > 0);
}

static float follow(float current, float target, float dt, float seconds) {
    return current + (target - current) * -expm1f(-dt / seconds);
}

static float ease(float value) {
    float x = camera_clamp(value, 0, 1);
    return x * x * (3 - 2 * x);
}

static float tracking(float current, float target, float dt, float attack, float release) {
    bool returning = current * target >= 0 && fabsf(target) < fabsf(current);
    return follow(current, target, dt, returning ? release : attack);
}

static float phase(float current, float dt, float frequency) {
    current += dt * frequency;
    return current - (int) current;
}

typedef struct {
    float velocity, pedals, turn;
    float brake_attack, throttle_attack, lateral_attack;
    float yaw_weight, brake_cue, throttle_cue;
    float road_attack, road_release;
    float fov_attack, fov_release;
} response_t;

static const response_t responses[] = {
    [MOTION_COCKPIT] = {
        .velocity = .030f, .pedals = .045f, .turn = .028f,
        .brake_attack = .058f, .throttle_attack = .092f, .lateral_attack = .087f,
        .yaw_weight = .24f, .brake_cue = .12f, .throttle_cue = .07f,
        .road_attack = .032f, .road_release = .078f,
        .fov_attack = .225f, .fov_release = .29f,
    },
    [MOTION_POD] = {
        .velocity = .050f, .pedals = .065f, .turn = .055f,
        .brake_attack = .100f, .throttle_attack = .125f, .lateral_attack = .118f,
        .yaw_weight = .16f, .brake_cue = .09f, .throttle_cue = .04f,
        .road_attack = .052f, .road_release = .092f,
        .fov_attack = .30f, .fov_release = .27f,
    },
    [MOTION_CHASE] = {
        .brake_attack = .045f, .throttle_attack = .09f, .lateral_attack = .092f,
        .yaw_weight = .45f, .brake_cue = .32f, .throttle_cue = .12f,
        .road_attack = .029f, .road_release = .061f,
        .fov_attack = .27f, .fov_release = .23f,
    },
};

// Vehicle velocity can be held across render frames between physics updates.
static vec3_t smooth_velocity_delta(dynamics_state_t *s, vec3_t velocity, float dt, float seconds) {
    float weight = -expm1f(-dt / seconds);
    vec3_t delta = {
        (velocity.x - s->filtered_velocity.x) * weight,
        (velocity.y - s->filtered_velocity.y) * weight,
        (velocity.z - s->filtered_velocity.z) * weight,
    };
    s->filtered_velocity.x += delta.x;
    s->filtered_velocity.y += delta.y;
    s->filtered_velocity.z += delta.z;
    return delta;
}

void dynamics_step(dynamics_state_t *s, vehicle_sample_t sample, dynamics_config_t c,
                   float dt, camera_motion_style_t style) {
    vec3_t v = sample.velocity;
    if (!camera_finite_vector(v) || camera_dot(v, v) > 40000.0f ||
        !camera_finite_vector(sample.forward) || !camera_finite_vector(sample.right) ||
        !camera_finite_vector(sample.up)) {
        *s = (dynamics_state_t) {0};
        return;
    }
    float speed = fmaxf(0, camera_dot(v, sample.forward));
    vec3_t dv = {v.x - s->previous_velocity.x, v.y - s->previous_velocity.y, v.z - s->previous_velocity.z};
    float max_delta = fmaxf(5.0f, dt * 95.0f);
    if (!s->has_previous || !isfinite(dt) || dt <= 0 || dt > .18f || camera_dot(dv, dv) > max_delta * max_delta) {
        *s = (dynamics_state_t) {
            .has_previous = true, .previous_velocity = v, .filtered_velocity = v, .speed = speed,
            .was_grounded = sample.grounded, .ground_blend = sample.grounded ? 1.0f : 0.0f,
        };
        return;
    }

    const response_t *feel = &responses[style];
    bool cabin = style != MOTION_CHASE;
    float release = (c.return_time > 0 ? c.return_time : .33f) / 3.0f;
    s->previous_velocity = v;
    if (cabin) dv = smooth_velocity_delta(s, v, dt, feel->velocity);
    s->speed = follow(s->speed, speed, dt, .15f);
    s->ground_blend = follow(s->ground_blend, sample.grounded ? 1.0f : 0.0f, dt,
                             sample.grounded ? .10f : .045f);
    float driving = ease((s->speed - 1.5f) / 8.5f) * s->ground_blend;
    float longitudinal = camera_clamp(camera_dot(dv, sample.forward) / dt, -45, 28);
    float lateral = camera_clamp(camera_dot(dv, sample.right) / dt, -50, 50);
    s->longitudinal_accel = follow(s->longitudinal_accel, longitudinal, dt, .048f);
    s->lateral_accel = follow(s->lateral_accel, lateral, dt, .072f);

    float pedal_brake = camera_clamp(sample.brake, 0, 1);
    float pedal_throttle = camera_clamp(sample.throttle, 0, 1);
    if (cabin) {
        s->brake_input = pedal_brake = follow(s->brake_input, pedal_brake, dt, feel->pedals);
        s->throttle_input = pedal_throttle = follow(s->throttle_input, pedal_throttle, dt, feel->pedals);
    }
    float deceleration = ease((-s->longitudinal_accel - .7f) / 15.0f);
    float acceleration = ease((s->longitudinal_accel - .55f) / 8.5f);
    float brake = fmaxf(feel->brake_cue * pedal_brake, deceleration * (.24f + .76f * pedal_brake));
    float throttle = fmaxf(feel->throttle_cue * pedal_throttle, acceleration * (.25f + .75f * pedal_throttle));
    throttle *= 1 - pedal_brake;
    s->brake = tracking(s->brake, brake * driving, dt, feel->brake_attack, release);
    s->throttle = tracking(s->throttle, throttle * driving, dt, feel->throttle_attack, release);
    if (cabin) {
        float load = deceleration * ease((pedal_brake - .12f) / .62f);
        s->braking_load = follow(s->braking_load, load, dt, .24f);
        float onset = fmaxf(0, load - s->braking_load) * driving;
        s->brake_surge = tracking(s->brake_surge, onset, dt, .032f, .088f);
    }
    s->lateral = tracking(s->lateral, camera_clamp(s->lateral_accel / 19.0f, -1, 1) * driving,
                          dt, feel->lateral_attack, release);
    float power = acceleration * ease((pedal_throttle - .18f) / .60f) * (1 - pedal_brake);
    s->acceleration_load = follow(s->acceleration_load, power, dt, .27f);
    float surge = fmaxf(0, power - s->acceleration_load) * driving;
    s->surge = tracking(s->surge, surge, dt, .027f, .096f);

    float steer = camera_clamp(sample.steer, -1, 1);
    steer = (steer < 0 ? -1 : 1) * ease((fabsf(steer) - .035f) / .965f);
    float yaw_rate = camera_clamp(sample.yaw_rate, -1, 1);
    float turn = (1 - feel->yaw_weight) * steer + feel->yaw_weight * yaw_rate;
    if (cabin) s->turn_intent = turn = follow(s->turn_intent, turn, dt, feel->turn);
    float look = turn * ease((s->speed - 3.0f) / 14.0f) * s->ground_blend;
    float response = c.look_response > 0 ? c.look_response / 2.3f : .052f;
    s->look = tracking(s->look, look, dt, response, release);
    float end = fmaxf(c.fov_end, c.fov_start + 20);
    float zoom = ease((s->speed * 3.6f - c.fov_start) / (end - c.fov_start));
    s->fov = tracking(s->fov, zoom, dt, feel->fov_attack, feel->fov_release);

    float vertical = camera_clamp(camera_dot(dv, sample.up) / dt, -70, 70);
    s->vertical_baseline = follow(s->vertical_baseline, vertical, dt, .22f);
    float road_gate = ease(s->speed / 8.0f);
    float kerb = sample.grounded ? camera_clamp(sample.kerb, 0, 1) * road_gate : 0;
    bool landed = sample.grounded && !s->was_grounded;
    if (cabin) {
        if (landed) s->road_holdoff = .075f;
        else s->road_holdoff = fmaxf(0, s->road_holdoff - dt);
    }
    float bump = sample.grounded && !landed && s->road_holdoff == 0
        ? camera_clamp((vertical - s->vertical_baseline) / 28, -1, 1) : 0;
    s->road = tracking(s->road, bump * road_gate, dt, feel->road_attack, feel->road_release);
    if (cabin && c.road_motion > 0) {
        s->lateral_baseline = follow(s->lateral_baseline, s->lateral_accel, dt, .18f);
        float kick = sample.grounded && s->road_holdoff == 0
            ? camera_clamp((s->lateral_baseline - s->lateral_accel) / 13.0f, -1, 1) * road_gate : 0;
        s->road_side = tracking(s->road_side, kick, dt, .038f, .072f);
    } else {
        s->lateral_baseline = s->lateral_accel;
        s->road_side = 0;
    }
    s->kerb_pulse = fmaxf(follow(s->kerb_pulse, 0, dt, .085f), kerb - s->previous_kerb);
    s->previous_kerb = kerb;
    s->landing_pulse = follow(s->landing_pulse, 0, dt, .105f);
    if (!sample.grounded) {
        s->descent = fmaxf(s->descent, -camera_dot(v, sample.up));
        if (cabin) s->airborne_time += dt;
    } else {
        if (landed && (!cabin || (s->airborne_time >= 1.5f / 60.0f && s->descent > .45f))) {
            s->landing_pulse = fmaxf(s->landing_pulse,
            ease((s->descent + .6f) / 7.0f) * ease(s->speed / 4.0f));
        }
        s->descent = 0;
        s->airborne_time = 0;
    }
    s->was_grounded = sample.grounded;
    s->road_phase = phase(s->road_phase, dt, 3.8f + camera_clamp(s->speed * .065f, 0, 4.8f));
    if (style == MOTION_COCKPIT && c.vibration > 0) {
        float vibration = sample.grounded ? ease(speed / 4.2f) * (.34f + .42f * pedal_throttle + .24f * power) : 0;
        s->vibration = follow(s->vibration, vibration, dt, .09f);
        s->vibration_phase = phase(s->vibration_phase, dt, 4.8f + 3.3f * pedal_throttle);
    }
}

typedef struct {
    float side, brake, throttle, surge, pitch, roll, road, landing;
    float brake_surge, road_side;
} motion_scale_t;

static const motion_scale_t scales[] = {
    [MOTION_COCKPIT] = {.062f, .092f, .058f, .081f, 2.30f, 1.65f, .041f, .044f, .044f, .034f},
    [MOTION_POD]     = {.020f, .024f, .019f, .013f, .90f, .50f, .010f, .011f, .014f, .009f},
    [MOTION_CHASE]   = {.240f, .130f, .195f, .110f, 1.5f, 1.35f, .058f, .078f, 0, 0},
};

static float horizon_correction(vec3_t right, vec3_t up, vec3_t forward, float lock,
                                camera_motion_style_t style) {
    if (lock == 0) return 0;
    float weight = 1.f;
    if (style == MOTION_CHASE) {
        if (fabsf(forward.y) >= .89f || up.y <= .22f) return 0;
    } else {
        // Project world up into the camera plane to separate steep pitch from bank.
        float projection = sqrtf(right.y * right.y + up.y * up.y);
        if (projection <= .28f || up.y <= 0) return 0;
        float pitch_weight = ease((projection - .28f) / (.61f - .28f));
        float bank_weight = ease((up.y / projection - .12f) / (.58f - .12f));
        weight = pitch_weight * bank_weight;
    }
    return camera_clamp(-atan2f(right.y, up.y) * DEG_PER_RAD * lock, -29, 29) * weight;
}

camera_motion_t dynamics_motion(const dynamics_state_t *s, dynamics_config_t c, quat_t camera_rotation,
                                vec3_t vehicle_forward, camera_motion_style_t style) {
    camera_motion_t motion = {0};
    if (!s->has_previous || !dynamics_enabled(c)) return motion;
    vec3_t right, up, forward;
    camera_quat_axes(camera_quat_normalize(camera_rotation), &right, &up, &forward);
    float facing = ease((camera_dot(forward, vehicle_forward) - .20f) / .61f);
    const motion_scale_t *gain = &scales[style];
    float strength = c.strength;
    float brake = s->brake * c.brake * strength;
    float brake_surge = s->brake_surge * c.brake * strength;
    float throttle = s->throttle * c.throttle * strength;
    float side = s->lateral * c.inertia * strength;
    float surge = s->surge * c.throttle * strength;
    float rear_limit = style == MOTION_COCKPIT ? .105f : 2 * gain->throttle;
    float forward_limit = style == MOTION_COCKPIT ? .134f : 2 * gain->brake;
    motion.offset.z = camera_clamp(gain->brake * brake + gain->brake_surge * brake_surge
                                   - gain->throttle * throttle - gain->surge * surge,
                                   -rear_limit, forward_limit) * facing;
    motion.pitch = camera_clamp(gain->pitch * (-.80f * brake - .37f * brake_surge
                                + .30f * throttle + .44f * surge), -3.5f, 2) * facing;
    motion.yaw = camera_clamp(s->look * c.look_ahead * c.look_limit * strength, -c.look_limit, c.look_limit) * facing;
    motion.fov = camera_clamp(c.speed_fov * strength * s->fov, 0, 36);
    float lock = camera_clamp(c.horizon * strength, 0, 1);
    motion.roll = -gain->roll * side * facing + horizon_correction(right, up, forward, lock, style);

    bool pod = style == MOTION_POD;
    float rumble = sinf(s->road_phase * FULL_CYCLE) * s->previous_kerb * (pod ? .080f : .18f);
    float road = (s->road * .60f + s->kerb_pulse * .75f + rumble) * c.road_motion * strength;
    float landing = s->landing_pulse * c.landing * strength;
    float shake_phase = s->vibration_phase * FULL_CYCLE;
    float buzz = (sinf(shake_phase) + .25f * sinf(shake_phase * 2 + .8f)) *
        .8f * s->vibration * c.vibration * strength;
    float side_offset = -gain->side * side;
    if (style != MOTION_CHASE) {
        // With aggregate kerb contact there is no left or right wheel location.
        // Measured lateral acceleration supplies the directional kick, with an independent phase for rumble.
        float side_rumble = sinf(s->road_phase * FULL_CYCLE + .70f) *
            (.32f * s->kerb_pulse + .22f * s->previous_kerb + .12f * fabsf(s->road));
        side_offset += gain->road_side * (s->road_side * .48f + side_rumble) * c.road_motion * strength;
        if (!pod) {
            float side_buzz = (sinf(shake_phase + 1.12f) + .18f * sinf(shake_phase * 2 + 2.28f)) *
                .8f * s->vibration * c.vibration * strength;
            side_offset += .014f * side_buzz;
        }
    }
    motion.offset.x = camera_clamp(side_offset, -2 * gain->side, 2 * gain->side) * facing;
    motion.offset.y = camera_clamp(gain->road * road + gain->landing * landing + .008f * buzz,
                                  -gain->road, gain->road + gain->landing) * facing;
    motion.pitch += camera_clamp((pod ? .35f : .80f) * road + (pod ? .72f : 1.40f) * landing +
                                  .20f * buzz, -1.2f, 2.8f) * facing;
    motion.roll += camera_clamp((pod ? .16f : .46f) * rumble * c.road_motion * strength +
                                 .12f * buzz, -.55f, .55f) * facing;
    return motion;
}
