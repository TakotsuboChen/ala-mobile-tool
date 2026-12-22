// SPDX-License-Identifier: Apache-2.0
#include "view_camera.h"
#include "camera_runtime.h"

#include <jni.h>
#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <time.h>

#define CAP_NEAR_CLIP 1
#define CAP_VEHICLE 2
#define CAP_GROUNDED 4
#define MOTION_SAMPLE_TIMEOUT_NS UINT64_C(200000000)
#define FRAME_60_NS UINT64_C(16666667)

// Read-only telemetry layout for the View engine fingerprint in OffsetTable.
enum {
    UNITY_CACHED_PTR = 0x10,
    CAMERA_VIEW_INDEX = 0x64, CAMERA_IS_ROAD = 0x20, CAMERA_IS_PIT = 0x13D,
    CAMERA_TARGET_BODY = 0x1A8,
    CAR_INPUTS = 0x210, CAR_INPUTS_AIRBORNE = 0x168, CAR_INPUTS_WHEELS = 0x28,
    CAR_INPUTS_STEER = 0x5C, CAR_INPUTS_THROTTLE = 0x174, CAR_INPUTS_BRAKE = 0x178,
    CAR_INPUTS_MODIFIER = 0x190, CAR_MODIFIER_TYPE = 0x24,
    ARRAY_LENGTH = 0x18, ARRAY_ITEMS = 0x20, WHEEL_LOAD = 0x138, WHEEL_MATERIAL = 0x2E8,
};
typedef enum { COCKPIT, T_CAM, CHASE, OTHER, T_CAM_ALT, VIEW_COUNT } profile_t;
typedef enum { GENERIC, YEAR_2022, YEAR_2026, YEAR_COUNT } car_year_t;
enum { PROFILE_COUNT = YEAR_COUNT * VIEW_COUNT };
typedef struct { float fov, x, y, z, pitch, yaw, roll; } pose_t;
typedef struct {
    bool in_race, ready, applied;
    profile_t profile;
    car_year_t car_year;
    bool in_pit, player_telemetry, hud_override;
    float game_fov, effective_fov;
    float game_near;
} status_t;


typedef void (*vector_call_t)(void *, vec3_t *);
static struct {
    void *(*transform)(void *);
    void *(*player_car)(void *, void *);
    void (*rotation)(void *, quat_t *);
    vector_call_t velocity, angular_velocity;
} api;

static atomic_bool supported = false;
static atomic_int unavailable_reason = VIEW_AVAILABLE;
static atomic_bool enabled = false;
static atomic_bool near_supported = false;
static atomic_int capabilities = 0;
static pthread_mutex_t state_lock = PTHREAD_MUTEX_INITIALIZER;
typedef struct {
    pose_t pose;
    dynamics_config_t dynamics;
} view_profile_t;

static struct {
    view_profile_t profiles[PROFILE_COUNT];
    uint32_t epoch, revision;
    unsigned samples;
    uint64_t preview_deadline;
    status_t status;
} shared = {.status = {.profile = OTHER, .game_fov = NAN, .effective_fov = NAN}};

// Owned by the existing HUD scopes on Unity's main thread.
static void *profile_camera;
static profile_t main_profile = OTHER;
static car_year_t main_year = GENERIC;
static bool main_pit, player_telemetry;
static uint64_t camera_seen_at;
static struct {
    bool basis_valid;
    void *owner, *body;
    uint64_t last_tick;
    profile_t sample_profile;
    car_year_t sample_year;
    vec3_t forward;
    quat_t basis;
    dynamics_state_t filter;
} vehicle;
typedef struct {
    void *camera, *body;
    profile_t profile;
    car_year_t year;
    bool held;
    uint64_t released_at;
} preview_transition_t;
static preview_transition_t transition;

static void *field_object(void *object, uintptr_t offset) {
    return object != NULL ? *(void **) ((unsigned char *) object + offset) : NULL;
}

static bool alive(void *object) {
    return field_object(object, UNITY_CACHED_PTR) != NULL;
}

static uint64_t clock_ns(void) {
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now) != 0) return 0;
    return (uint64_t) now.tv_sec * UINT64_C(1000000000) + (uint64_t) now.tv_nsec;
}

static void invalidate_locked(void) {
    shared.revision++;
    shared.status.applied = false;
    if (shared.status.in_race) shared.samples = 3;
}

static void expire_preview_locked(void) {
    if (shared.preview_deadline == 0) return;
    uint64_t now = clock_ns();
    if (now == 0 || now >= shared.preview_deadline) {
        shared.preview_deadline = 0;
        invalidate_locked();
    }
}

static void report(status_t reply, uint32_t revision) {
    pthread_mutex_lock(&state_lock);
    if (shared.revision == revision) shared.status = reply;
    pthread_mutex_unlock(&state_lock);
}

static void reset_vehicle_samples(void) {
    vehicle.last_tick = 0;
    vehicle.filter = (dynamics_state_t) {0};
}

static void clear_vehicle(void) {
    vehicle.owner = vehicle.body = NULL;
    vehicle.basis_valid = false;
    reset_vehicle_samples();
}

static camera_motion_style_t motion_style(profile_t profile) {
    if (profile == COCKPIT) return MOTION_COCKPIT;
    if (profile == CHASE) return MOTION_CHASE;
    return MOTION_POD;
}

static profile_t read_profile(void *controller) {
    const unsigned char *bytes = controller;
    if (bytes[CAMERA_IS_PIT]) return COCKPIT;
    if (bytes[CAMERA_IS_ROAD]) return OTHER;
    switch (*(const int32_t *) (bytes + CAMERA_VIEW_INDEX)) {
        case 0: return CHASE;
        case 1: return COCKPIT;
        case 2: return T_CAM;
        case 3: return T_CAM_ALT;
        default: return OTHER;
    }
}

static car_year_t car_year(void *inputs) {
    void *modifier = field_object(inputs, CAR_INPUTS_MODIFIER);
    if (!alive(modifier)) return GENERIC;
    switch (*(const int32_t *) ((const unsigned char *) modifier + CAR_MODIFIER_TYPE)) {
        case 0: return YEAR_2022;
        case 1: return YEAR_2026;
        default: return GENERIC;
    }
}

static float kerb_contact(void *inputs) {
    const unsigned char *wheels = field_object(inputs, CAR_INPUTS_WHEELS);
    if (wheels == NULL) return 0;
    uintptr_t count = *(const uintptr_t *) (wheels + ARRAY_LENGTH);
    if (count > 8) return 0;
    float contact = 0;
    for (uintptr_t i = 0; i < count; ++i) {
        const unsigned char *wheel = field_object((void *) wheels, ARRAY_ITEMS + i * sizeof(void *));
        if (wheel != NULL && *(const float *) (wheel + WHEEL_LOAD) > 0 &&
            *(const int32_t *) (wheel + WHEEL_MATERIAL) == -5) contact += 0.52f;
    }
    return fminf(1.0f, contact);
}

static void *player_inputs(void *controller, void *camera) {
    if (controller == NULL || camera == NULL || api.player_car == NULL) {
        clear_vehicle();
        return NULL;
    }
    void *body = field_object(controller, CAMERA_TARGET_BODY);
    void *player = api.player_car(controller, NULL);
    void *transform = alive(body) ? api.transform(body) : NULL;
    void *player_transform = alive(player) ? api.transform(player) : NULL;
    void *identity = field_object(transform, UNITY_CACHED_PTR);
    // Unity can expose the same native Transform through separate managed wrappers.
    if (identity == NULL || field_object(player_transform, UNITY_CACHED_PTR) != identity) {
        clear_vehicle();
        return NULL;
    }
    if (vehicle.owner != camera || vehicle.body != body) clear_vehicle();
    quat_t rotation = {0};
    api.rotation(transform, &rotation);
    if (!camera_valid_rotation(rotation)) { clear_vehicle(); return NULL; }
    vehicle.basis = camera_quat_normalize(rotation);
    vehicle.basis_valid = true;
    vehicle.owner = camera;
    vehicle.body = body;
    return field_object(player, CAR_INPUTS);
}

static void sample_player(void *inputs, dynamics_config_t tuning, camera_motion_style_t style, uint64_t now) {
    if (!alive(inputs) || !vehicle.basis_valid || !api.velocity || !dynamics_enabled(tuning)) {
        reset_vehicle_samples();
        return;
    }
    if (now == 0) { reset_vehicle_samples(); return; }
    if (vehicle.last_tick != 0 && (now < vehicle.last_tick || now - vehicle.last_tick > MOTION_SAMPLE_TIMEOUT_NS)) {
        reset_vehicle_samples();
    }
    if (vehicle.last_tick != 0 && now - vehicle.last_tick < UINT64_C(3000000)) return;
    float dt = vehicle.last_tick != 0 ? (float) (now - vehicle.last_tick) / 1.0e9f : 0.0f;
    const unsigned char *state = inputs;
    vehicle_sample_t sample = {
        .velocity = {NAN, NAN, NAN},
        .brake = *(const float *) (state + CAR_INPUTS_BRAKE),
        .throttle = *(const float *) (state + CAR_INPUTS_THROTTLE),
        .steer = *(const float *) (state + CAR_INPUTS_STEER),
        .grounded = state[CAR_INPUTS_AIRBORNE] == 0,
    };
    camera_quat_axes(vehicle.basis, &sample.right, &sample.up, &sample.forward);
    vehicle.forward = sample.forward;
    api.velocity(vehicle.body, &sample.velocity);
    if (api.angular_velocity != NULL && tuning.look_limit > 0 && tuning.look_ahead > 0) {
        vec3_t angular = {0};
        api.angular_velocity(vehicle.body, &angular);
        sample.yaw_rate = camera_clamp(camera_dot(angular, sample.up) / 1.05f, -1, 1);
    }
    sample.kerb = sample.grounded && tuning.road_motion > 0 ? kerb_contact(inputs) : 0;
    dynamics_step(&vehicle.filter, sample, tuning, dt, style);
    if (vehicle.filter.has_previous) vehicle.last_tick = now;
    else reset_vehicle_samples();
}

static bool preview_keeps_sampling(profile_t profile) {
    return profile == COCKPIT || profile == T_CAM || profile == T_CAM_ALT;
}

static float preview_blend(void *camera, profile_t profile, car_year_t year, bool preview, uint64_t now) {
    if (transition.camera != camera || transition.body != vehicle.body ||
        transition.profile != profile || transition.year != year) {
        transition = (preview_transition_t) {.camera = camera, .body = vehicle.body, .profile = profile, .year = year};
    }
    if (preview) {
        transition.held = true;
        transition.released_at = 0;
        return 0;
    }
    if (transition.held) {
        if (now == 0) return 0;
        transition.held = false;
        transition.released_at = now;
    }
    if (transition.released_at == 0) return 1;
    const uint64_t duration = (profile == COCKPIT ? 8 : 6) * FRAME_60_NS;
    if (now == 0) return 0;
    if (now < transition.released_at) transition.released_at = now;
    const uint64_t elapsed = now - transition.released_at;
    if (elapsed >= duration) {
        transition.released_at = 0;
        return 1;
    }
    float progress = (float) elapsed / (float) duration;
    return progress * progress * (3.0f - 2.0f * progress);
}

static float blend_fov(float stock, float target, float blend) {
    if (blend >= 1 || stock == target) return target;
    if (stock < 0.5f || stock > 178.0f) return stock + (target - stock) * blend;

    const float half_radians_per_degree = 0.00872664626f;
    const float from = stock * half_radians_per_degree;
    const float to = target * half_radians_per_degree;
    const float from_scale = cosf(from) / sinf(from);
    const float to_scale = cosf(to) / sinf(to);
    const float scale = from_scale + (to_scale - from_scale) * blend;
    return atan2f(1.0f, scale) / half_radians_per_degree;
}

bool view_camera_prepare(void *(*resolve)(const char *), void *(*transform)(void *),
                         void (*rotation)(void *, quat_t *), uintptr_t player_rva,
                         const unsigned char *build_id, size_t build_id_size) {
    camera_engine_t engine;
    if (atomic_load(&supported)) return true;
    if (camera_engine_find(&engine, build_id, build_id_size) != 1) {
        view_camera_set_unavailable(VIEW_ENGINE_MISMATCH);
        return false;
    }
    if (!player_rva || !camera_engine_code(&engine, player_rva) || !transform || !rotation) {
        view_camera_set_unavailable(VIEW_API_UNAVAILABLE);
        return false;
    }
    api.transform = transform;
    api.rotation = rotation;
    api.player_car = (void *(*)(void *, void *)) (engine.base + player_rva);
    api.velocity = (vector_call_t) resolve("UnityEngine.Rigidbody::get_velocity_Injected(UnityEngine.Vector3&)");
    api.angular_velocity = (vector_call_t) resolve("UnityEngine.Rigidbody::get_angularVelocity_Injected(UnityEngine.Vector3&)");
    atomic_store(&capabilities, api.player_car && api.velocity ? CAP_VEHICLE | CAP_GROUNDED : 0);
    atomic_store(&supported, true);
    return true;
}

void view_camera_set_unavailable(view_availability_t reason) {
    atomic_store(&unavailable_reason, reason);
}

bool view_camera_requested(void) {
    return atomic_load(&enabled);
}

static void clear_frame(void) {
    profile_camera = NULL;
    main_profile = OTHER;
    main_year = GENERIC;
    main_pit = false;
    player_telemetry = false;
    camera_seen_at = 0;
    clear_vehicle();
    transition = (preview_transition_t) {0};
}

void view_camera_reset(bool in_race) {
    clear_frame();
    pthread_mutex_lock(&state_lock);
    shared.epoch++;
    shared.preview_deadline = 0;
    shared.status = (status_t) {.in_race = in_race, .profile = OTHER,
        .game_fov = NAN, .effective_fov = NAN, .game_near = NAN};
    invalidate_locked();
    pthread_mutex_unlock(&state_lock);
}

void view_camera_sample(void *controller, void *camera) {
    if (!view_camera_requested()) return;
    if (!camera || !controller || !atomic_load(&supported)) {
        clear_frame();
        pthread_mutex_lock(&state_lock);
        if (shared.preview_deadline != 0 || shared.status.ready) {
            shared.preview_deadline = 0;
            shared.status.ready = false;
            invalidate_locked();
        }
        pthread_mutex_unlock(&state_lock);
        return;
    }

    void *inputs = player_inputs(controller, camera);
    profile_camera = camera;
    const uint64_t now = clock_ns();
    camera_seen_at = now;
    main_profile = read_profile(controller);
    main_year = car_year(inputs);
    main_pit = ((const unsigned char *) controller)[CAMERA_IS_PIT] != 0;
    player_telemetry = !main_pit && vehicle.basis_valid && api.velocity && alive(inputs);

    pthread_mutex_lock(&state_lock);
    expire_preview_locked();
    const bool preview = shared.preview_deadline != 0;
    dynamics_config_t tuning = shared.profiles[main_year * VIEW_COUNT + main_profile].dynamics;
    pthread_mutex_unlock(&state_lock);

    if (vehicle.sample_profile != main_profile || vehicle.sample_year != main_year ||
        !player_telemetry || (preview && !preview_keeps_sampling(main_profile))) {
        reset_vehicle_samples();
    }
    vehicle.sample_profile = main_profile;
    vehicle.sample_year = main_year;
    if (player_telemetry && main_profile != OTHER && (!preview || preview_keeps_sampling(main_profile))) {
        sample_player(inputs, tuning, motion_style(main_profile), now);
    }
}

view_camera_pose_t view_camera_pose(void *camera, float stock_fov, float stock_near,
                                  float far_clip, quat_t stock_rotation, bool hud_override, float hud_fov) {
    view_camera_pose_t output = {.fov = hud_override ? hud_fov : stock_fov, .near_clip = stock_near};
    if (!view_camera_requested() || !atomic_load(&supported)) return output;

    const uint64_t now = clock_ns();
    const bool matched = camera != NULL && camera == profile_camera && camera_seen_at != 0 &&
        now >= camera_seen_at && now - camera_seen_at <= MOTION_SAMPLE_TIMEOUT_NS;
    const profile_t profile = matched ? main_profile : OTHER;
    const car_year_t year = matched ? main_year : GENERIC;
    const bool pit = matched && main_pit;
    const size_t index = year * VIEW_COUNT + profile;
    pthread_mutex_lock(&state_lock);
    expire_preview_locked();
    if (hud_override) shared.preview_deadline = 0;
    const bool preview = shared.preview_deadline != 0;
    const bool in_race = shared.status.in_race;
    const uint32_t revision = shared.revision;
    const bool requested = shared.samples > 0 ||
        shared.status.profile != profile || shared.status.car_year != year ||
        shared.status.in_pit != pit || shared.status.hud_override != hud_override || shared.status.player_telemetry != (matched && player_telemetry);
    if (shared.samples > 0) shared.samples--;
    const view_profile_t settings = shared.profiles[index];
    const pose_t pose = settings.pose;
    const dynamics_config_t tuning = settings.dynamics;
    pthread_mutex_unlock(&state_lock);

    const bool ready = in_race && matched && isfinite(stock_fov) && stock_fov > 0 &&
        stock_fov < 180 && camera_valid_rotation(stock_rotation);
    const bool blend_pending = transition.held || transition.released_at != 0;
    float blend = preview ? 0 : 1;
    if (ready && !pit && !hud_override && preview_keeps_sampling(profile)) {
        blend = preview_blend(camera, profile, year, preview, now);
    } else {
        transition = (preview_transition_t) {0};
    }

    const bool owned = ready && vehicle.owner == camera && vehicle.basis_valid;
    if (owned && !pit && !hud_override && blend > 0) {
        const bool dynamic = player_telemetry && profile != OTHER &&
            vehicle.last_tick != 0 && now >= vehicle.last_tick &&
            now - vehicle.last_tick <= MOTION_SAMPLE_TIMEOUT_NS && dynamics_enabled(tuning);
        stock_rotation = camera_quat_normalize(stock_rotation);
        const camera_motion_t motion = dynamic
            ? dynamics_motion(&vehicle.filter, tuning, stock_rotation, vehicle.forward, motion_style(profile))
            : (camera_motion_t) {0};
        if (pose.fov > 0 || motion.fov > 0) {
            const float target_fov = camera_clamp((pose.fov > 0 ? pose.fov : stock_fov) + motion.fov, 0.5f, 178.0f);
            output.fov = blend_fov(stock_fov, target_fov, blend);
        }
        if (tuning.near_clip > 0 && isfinite(stock_near) && stock_near > 0 &&
            isfinite(far_clip) && far_clip > fmaxf(stock_near, tuning.near_clip)) {
            output.near_clip = stock_near + (tuning.near_clip - stock_near) * blend;
        }
        vec3_t shift = {(pose.x + motion.offset.x) * blend, (pose.y + motion.offset.y) * blend,
                        (pose.z + motion.offset.z) * blend};
        if (camera_dot(shift, shift) > 1e-8f) {
            vec3_t right, up, forward;
            const bool use_vehicle = profile != CHASE && profile != OTHER;
            camera_quat_axes(use_vehicle ? vehicle.basis : stock_rotation, &right, &up, &forward);
            output.world_shift = (vec3_t) {
                shift.x * right.x + shift.y * up.x + shift.z * forward.x,
                shift.x * right.y + shift.y * up.y + shift.z * forward.y,
                shift.x * right.z + shift.y * up.z + shift.z * forward.z,
            };
        }
        const float pitch = (pose.pitch + motion.pitch) * blend;
        const float yaw = (pose.yaw + motion.yaw) * blend;
        const float roll = (pose.roll + motion.roll) * blend;
        if (fabsf(pitch) + fabsf(yaw) + fabsf(roll) > 0.001f) {
            quat_t desired = camera_quat_multiply(stock_rotation, camera_quat_axis(yaw, 0, 1, 0));
            desired = camera_quat_multiply(desired, camera_quat_axis(-pitch, 1, 0, 0));
            output.world_rotation = camera_quat_normalize(camera_quat_multiply(desired, camera_quat_axis(roll, 0, 0, 1)));
            output.rotated = true;
        }
    }
    if (requested || blend_pending || !matched) {
        report((status_t) {
            .in_race = in_race, .ready = ready && (owned || pit), .applied = owned && !pit && !hud_override && blend > 0,
            .profile = profile, .car_year = year, .in_pit = pit, .player_telemetry = matched && player_telemetry,
            .game_fov = stock_fov, .effective_fov = output.fov, .game_near = stock_near, .hud_override = hud_override,
        }, revision);
    }
    return output;
}

JNIEXPORT void JNICALL Java_tools_alamobile_mod_NativeBridge_setCustomViewEnabled(
        JNIEnv *env, jclass type, jboolean selected) {
    (void) env;
    (void) type;
    atomic_store(&enabled, selected == JNI_TRUE);
    pthread_mutex_lock(&state_lock);
    shared.preview_deadline = 0;
    shared.status.ready = false;
    invalidate_locked();
    pthread_mutex_unlock(&state_lock);
}

void view_camera_set_near_supported(bool available) {
    atomic_store(&near_supported, available);
}
JNIEXPORT void JNICALL Java_tools_alamobile_mod_NativeBridge_setRaceCameraProfile(
    JNIEnv *env, jclass type, jint profile, jfloat fov, jfloat x, jfloat y, jfloat z,
    jfloat pitch, jfloat yaw, jfloat roll, jfloat strength, jfloat speed_fov, jfloat horizon,
    jfloat look_ahead, jfloat inertia, jfloat road_motion, jfloat near_clip, jfloat brake,
    jfloat throttle, jfloat return_time, jfloat fov_start, jfloat fov_end, jfloat look_limit,
    jfloat look_response, jfloat vibration, jfloat landing) {
    (void) env; (void) type;
    if (profile < 0 || profile >= PROFILE_COUNT) return;
    pose_t pose = {
        fov >= 10.0f && fov <= 150.0f ? fov : 0.0f,
        camera_clamp(x, -5, 5), camera_clamp(y, -5, 5), camera_clamp(z, -5, 5),
        camera_clamp(pitch, -45, 45), camera_clamp(yaw, -90, 90), camera_clamp(roll, -30, 30),
    };

    dynamics_config_t value = {
        .strength = camera_clamp(strength, 0, 2), .speed_fov = camera_clamp(speed_fov, 0, 30),
        .horizon = camera_clamp(horizon, 0, 1), .look_ahead = camera_clamp(look_ahead, 0, 1),
        .inertia = camera_clamp(inertia, 0, 1), .road_motion = camera_clamp(road_motion, 0, 1),
        .near_clip = near_clip > 0 ? camera_clamp(near_clip, 0.02f, 1.0f) : 0,
        .brake = camera_clamp(brake, 0, 1), .throttle = camera_clamp(throttle, 0, 1),
        .return_time = camera_clamp(return_time, .10f, .90f), .fov_start = camera_clamp(fov_start, 30, 280),
        .fov_end = camera_clamp(fov_end, 60, 380), .look_limit = camera_clamp(look_limit, 0, 20),
        .look_response = camera_clamp(look_response, .060f, .50f),
        .vibration = profile % VIEW_COUNT == COCKPIT ? camera_clamp(vibration, 0, 1) : 0,
        .landing = camera_clamp(landing, 0, 1),
    };
    value.fov_end = fmaxf(value.fov_end, value.fov_start + 20);
    pthread_mutex_lock(&state_lock);
    shared.profiles[profile] = (view_profile_t) {.pose = pose, .dynamics = value};
    invalidate_locked();
    pthread_mutex_unlock(&state_lock);
}

JNIEXPORT void JNICALL Java_tools_alamobile_mod_NativeBridge_setRaceCameraPreview(
    JNIEnv *env, jclass type, jboolean enable, jint session_epoch) {
    (void) env; (void) type;
    pthread_mutex_lock(&state_lock);
    if ((uint32_t) session_epoch == shared.epoch) {
        bool was_previewing = shared.preview_deadline != 0;
        uint64_t now = enable && shared.status.ready && shared.status.in_race && !shared.status.in_pit &&
                       !shared.status.hud_override ? clock_ns() : 0;
        shared.preview_deadline = now != 0 ? now + UINT64_C(1500000000) : 0;
        if (was_previewing != (shared.preview_deadline != 0)) invalidate_locked();
    }
    pthread_mutex_unlock(&state_lock);
}

JNIEXPORT jfloatArray JNICALL Java_tools_alamobile_mod_NativeBridge_getRaceCameraStatus(JNIEnv *env, jclass type) {
    (void) type;
    pthread_mutex_lock(&state_lock);
    expire_preview_locked();
    status_t s = shared.status;
    if (s.in_race) shared.samples = 3;
    pthread_mutex_unlock(&state_lock);
    jfloat values[] = {s.in_race ? 1 : 0, s.ready ? 1 : 0, s.applied ? 1 : 0, (jfloat) s.profile,
                       s.game_fov, s.effective_fov, (jfloat) s.car_year, s.in_pit ? 1 : 0, s.game_near,
                       s.player_telemetry ? 1 : 0, s.hud_override ? 1 : 0, (jfloat) atomic_load(&unavailable_reason)};
    const jsize length = (jsize) (sizeof(values) / sizeof(values[0]));
    jfloatArray result = (*env)->NewFloatArray(env, length);
    if (result != NULL) (*env)->SetFloatArrayRegion(env, result, 0, length, values);
    return result;
}

JNIEXPORT jint JNICALL Java_tools_alamobile_mod_NativeBridge_getRaceCameraSessionEpoch(JNIEnv *env, jclass type) {
    (void) env; (void) type;
    pthread_mutex_lock(&state_lock);
    jint epoch = (jint) shared.epoch;
    pthread_mutex_unlock(&state_lock);
    return epoch;
}

JNIEXPORT jint JNICALL Java_tools_alamobile_mod_NativeBridge_getCameraCapabilities(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    return atomic_load(&capabilities) | (atomic_load(&near_supported) ? CAP_NEAR_CLIP : 0);
}