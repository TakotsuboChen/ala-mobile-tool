// View-specific Unity lifecycle, isolated from the retired HUD gesture feature.
#define _GNU_SOURCE
#include "view_lifecycle_hook.h"
#include "view_camera.h"
#include "camera_runtime.h"
#include "native_log.h"
#include "crash_hook.h"
#include "shadowhook.h"
#include <elf.h>
#include <link.h>
#include <math.h>
#include <pthread.h>
#include <stddef.h>
#include <string.h>
#include <stdatomic.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)
#define UNITY_OBJ_CACHED_PTR_OFFSET 0x10

typedef void *(*il2cpp_resolve_icall_t)(const char *name);

typedef void *(*cam_get_main_t)(void);
typedef float (*cam_get_fov_t)(void *cam);
typedef void (*cam_set_fov_t)(void *cam, float value);
typedef void *(*comp_get_transform_t)(void *comp);
typedef void (*tr_vec3_t)(void *tr, vec3_t *v);
typedef void (*tr_quat_t)(void *tr, quat_t *q);

static view_lifecycle_config_t g_cfg;
static uintptr_t g_engine_base;
static atomic_bool g_hooks_installed;
static void *g_awake_stub = NULL;
static void *g_awake_orig = NULL;
static void *g_update_stub = NULL;
static void *g_update_orig = NULL;
static void *g_destroy_stub = NULL;
static void *g_destroy_orig = NULL;

static void *g_car_cam_late_stub = NULL;
static void *g_car_cam_late_orig = NULL;
static void *g_set_box_cam_stub = NULL;
static void *g_set_box_cam_orig = NULL;
static void *g_change_view_stub = NULL;
static void *g_change_view_orig = NULL;
static void *g_replay_tv_stub = NULL;
static void *g_replay_tv_orig = NULL;
static void *g_cm_push_stub = NULL;
static void *g_cm_push_orig = NULL;

static il2cpp_resolve_icall_t g_il2cpp_resolve_icall;
static cam_get_main_t       g_cam_get_main = NULL;
static cam_get_fov_t        g_cam_get_fov = NULL;
static cam_set_fov_t        g_cam_set_fov = NULL;
static comp_get_transform_t g_comp_get_transform = NULL;
static tr_vec3_t            g_tr_get_pos = NULL;
static tr_vec3_t            g_tr_set_pos = NULL;
static tr_quat_t            g_tr_get_rot = NULL;
static tr_quat_t            g_tr_set_rot = NULL;
static tr_vec3_t            g_tr_get_local_pos = NULL;
static tr_vec3_t            g_tr_set_local_pos = NULL;
static tr_quat_t            g_tr_get_local_rot = NULL;
static tr_quat_t            g_tr_set_local_rot = NULL;
static bool                 g_cam_api_resolved = false;
static bool                 g_cam_api_failed = false;

static pthread_mutex_t g_state_lock = PTHREAD_MUTEX_INITIALIZER;
static void *g_current_odo = NULL;
static int    g_scope_depth = 0;
static unsigned g_replay_scope_depth;
static bool g_scope_saw_replay;
static void  *g_scope_cam = NULL;
static void  *g_zoomed_cam = NULL;
static uint32_t g_view_camera_handle;
static uint32_t (*g_hold_camera)(void *, bool);
static void *(*g_get_held_camera)(uint32_t);
static void (*g_release_camera)(uint32_t);
static cam_get_fov_t g_cam_get_near, g_cam_get_far;
static cam_set_fov_t g_cam_set_near;
static float g_logical_near, g_last_applied_near;
static bool g_wrote_fov, g_wrote_position, g_wrote_rotation, g_wrote_near;
static bool   g_has_logical_state = false;
static float  g_logical_fov = 60.0f;
static float  g_last_applied_fov = 60.0f;
static vec3_t g_logical_local_pos = {0};
static vec3_t g_last_applied_local_pos = {0};
static quat_t g_logical_local_rot = {0, 0, 0, 1};
static quat_t g_last_applied_local_rot = {0, 0, 0, 1};
static void *find_il2cpp_export(uintptr_t base, const char *name) {
    if (base == 0) return NULL;
    Elf64_Ehdr *ehdr = (Elf64_Ehdr *) base;
    Elf64_Phdr *phdr = (Elf64_Phdr *) (base + ehdr->e_phoff);
    Elf64_Dyn *dyn = NULL;
    for (int i = 0; i < ehdr->e_phnum; i++) {
        if (phdr[i].p_type == PT_DYNAMIC) {
            dyn = (Elf64_Dyn *) (base + phdr[i].p_vaddr);
            break;
        }
    }
    if (dyn == NULL) return NULL;
    Elf64_Sym *symtab = NULL;
    const char *strtab = NULL;
    uint32_t *gnu_hash = NULL;
    for (Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB: symtab = (Elf64_Sym *) (base + d->d_un.d_ptr); break;
            case DT_STRTAB: strtab = (const char *) (base + d->d_un.d_ptr); break;
            case DT_GNU_HASH: gnu_hash = (uint32_t *) (base + d->d_un.d_ptr); break;
        }
    }
    if (symtab == NULL || strtab == NULL || gnu_hash == NULL) return NULL;
    uint32_t nbuckets = gnu_hash[0], symoffset = gnu_hash[1], bloom_size = gnu_hash[2];
    uint64_t *bloom = (uint64_t *) (gnu_hash + 4);
    uint32_t *buckets = (uint32_t *) (bloom + bloom_size);
    uint32_t *chain = buckets + nbuckets;
    uint32_t max_symidx = 0;
    for (uint32_t i = 0; i < nbuckets; i++) {
        if (buckets[i] > max_symidx) max_symidx = buckets[i];
    }
    if (max_symidx >= symoffset) {
        uint32_t ci = max_symidx - symoffset;
        while ((chain[ci] & 1) == 0) ci++;
        max_symidx = symoffset + ci;
    }
    for (uint32_t i = 0; i <= max_symidx; i++) {
        Elf64_Sym *sym = &symtab[i];
        if (sym->st_name == 0 || ELF64_ST_TYPE(sym->st_info) != STT_FUNC) continue;
        if (strcmp(strtab + sym->st_name, name) == 0) {
            return (void *) (base + sym->st_value);
        }
    }
    return NULL;
}

static inline bool is_unity_alive(void *obj) {
    if (obj == NULL) return false;
    uintptr_t cached_ptr = *(uintptr_t *) ((uint8_t *) obj + UNITY_OBJ_CACHED_PTR_OFFSET);
    return cached_ptr != 0;
}

static bool resolve_camera_icalls(void) {
    if (g_cam_api_resolved) return true;
    if (g_cam_api_failed) return false;

    uintptr_t base = g_engine_base;
    if (base == 0) return false;

    if (g_il2cpp_resolve_icall == NULL) {
        g_il2cpp_resolve_icall = (il2cpp_resolve_icall_t) find_il2cpp_export(base, "il2cpp_resolve_icall");
    }
    if (g_il2cpp_resolve_icall == NULL) {
        LOGE("view: missing il2cpp_resolve_icall export");
        g_cam_api_failed = true;
        return false;
    }

    g_cam_get_main = (cam_get_main_t) g_il2cpp_resolve_icall("UnityEngine.Camera::get_main()");
    g_cam_get_fov = (cam_get_fov_t) g_il2cpp_resolve_icall("UnityEngine.Camera::get_fieldOfView()");
    g_cam_set_fov = (cam_set_fov_t) g_il2cpp_resolve_icall("UnityEngine.Camera::set_fieldOfView(System.Single)");
    g_comp_get_transform = (comp_get_transform_t) g_il2cpp_resolve_icall("UnityEngine.Component::get_transform()");
    g_tr_get_pos = (tr_vec3_t) g_il2cpp_resolve_icall("UnityEngine.Transform::get_position_Injected(UnityEngine.Vector3&)");
    g_tr_set_pos = (tr_vec3_t) g_il2cpp_resolve_icall("UnityEngine.Transform::set_position_Injected(UnityEngine.Vector3&)");
    g_tr_get_rot = (tr_quat_t) g_il2cpp_resolve_icall("UnityEngine.Transform::get_rotation_Injected(UnityEngine.Quaternion&)");
    g_tr_set_rot = (tr_quat_t) g_il2cpp_resolve_icall("UnityEngine.Transform::set_rotation_Injected(UnityEngine.Quaternion&)");
    g_tr_get_local_pos = (tr_vec3_t) g_il2cpp_resolve_icall("UnityEngine.Transform::get_localPosition_Injected(UnityEngine.Vector3&)");
    g_tr_set_local_pos = (tr_vec3_t) g_il2cpp_resolve_icall("UnityEngine.Transform::set_localPosition_Injected(UnityEngine.Vector3&)");
    g_tr_get_local_rot = (tr_quat_t) g_il2cpp_resolve_icall("UnityEngine.Transform::get_localRotation_Injected(UnityEngine.Quaternion&)");
    g_tr_set_local_rot = (tr_quat_t) g_il2cpp_resolve_icall("UnityEngine.Transform::set_localRotation_Injected(UnityEngine.Quaternion&)");

    if (!g_cam_get_main || !g_cam_get_fov || !g_cam_set_fov || !g_comp_get_transform ||
        !g_tr_get_pos || !g_tr_set_pos || !g_tr_get_rot || !g_tr_set_rot ||
        !g_tr_get_local_pos || !g_tr_set_local_pos || !g_tr_get_local_rot || !g_tr_set_local_rot) {
        LOGE("view: Camera/Transform icall resolution failed");
        g_cam_api_failed = true;
        return false;
    }

    g_cam_api_resolved = true;
    LOGI("view: Camera & Transform icalls resolved");
    return true;
}

static bool prepare_view_camera(void) {
    static bool rejected;
    if (g_hold_camera) return true;
    if (rejected) return false;
    uintptr_t base = g_engine_base;
    uint32_t (*hold)(void *, bool) = (uint32_t (*)(void *, bool)) find_il2cpp_export(base, "il2cpp_gchandle_new");
    g_get_held_camera = (void *(*)(uint32_t)) find_il2cpp_export(base, "il2cpp_gchandle_get_target");
    g_release_camera = (void (*)(uint32_t)) find_il2cpp_export(base, "il2cpp_gchandle_free");
    if (!hold || !g_get_held_camera || !g_release_camera) {
        view_camera_set_unavailable(VIEW_API_UNAVAILABLE);
        rejected = true;
        LOGW("Custom view camera lifecycle APIs are unavailable");
        return false;
    }
    if (!view_camera_prepare(g_il2cpp_resolve_icall, g_comp_get_transform, g_tr_get_rot,
                             g_cfg.view_get_player_car_offset, g_cfg.view_engine_build_id,
                             sizeof(g_cfg.view_engine_build_id))) {
        rejected = true;
        LOGW("Custom view requires a supported IL2CPP build and camera lifecycle APIs");
        return false;
    }
    g_hold_camera = hold;
    g_cam_get_near = (cam_get_fov_t) g_il2cpp_resolve_icall("UnityEngine.Camera::get_nearClipPlane()");
    g_cam_set_near = (cam_set_fov_t) g_il2cpp_resolve_icall("UnityEngine.Camera::set_nearClipPlane(System.Single)");
    g_cam_get_far = (cam_get_fov_t) g_il2cpp_resolve_icall("UnityEngine.Camera::get_farClipPlane()");
    view_camera_set_near_supported(g_cam_get_near && g_cam_set_near && g_cam_get_far);
    return true;
}

static float vec3_dist_sq(vec3_t a, vec3_t b) {
    float dx = a.x - b.x;
    float dy = a.y - b.y;
    float dz = a.z - b.z;
    return dx * dx + dy * dy + dz * dz;
}

static void *cam_zoom_get_main_camera(void *odo) {
    if (g_cam_get_main != NULL) {
        void *cam = g_cam_get_main();
        if (is_unity_alive(cam)) return cam;
    }
    if (is_unity_alive(odo) && g_cfg.odo_camera_main_field != 0) {
        void *cam = *(void **) ((uint8_t *) odo + g_cfg.odo_camera_main_field);
        if (is_unity_alive(cam)) return cam;
    }
    return NULL;
}

static void release_view_camera(void) {
    if (g_view_camera_handle) g_release_camera(g_view_camera_handle);
    g_view_camera_handle = 0;
}

static void restore_camera_from_logical(void *cam) {
    if (g_view_camera_handle) cam = g_get_held_camera(g_view_camera_handle);
    if (!is_unity_alive(cam)) return;
    float cur_fov = g_cam_get_fov(cam);
    if (g_wrote_fov && fabsf(cur_fov - g_last_applied_fov) < 0.05f) {
        g_cam_set_fov(cam, g_logical_fov);
    } else {
        g_logical_fov = cur_fov;
    }

    if (g_wrote_near && fabsf(g_cam_get_near(cam) - g_last_applied_near) < 0.0001f) {
        g_cam_set_near(cam, g_logical_near);
    }
    void *tr = g_comp_get_transform(cam);
    if (is_unity_alive(tr)) {
        vec3_t cur_lp = {0};
        g_tr_get_local_pos(tr, &cur_lp);
        const float position_tolerance = 1e-6f;
        if (g_wrote_position && vec3_dist_sq(cur_lp, g_last_applied_local_pos) < position_tolerance) {
            g_tr_set_local_pos(tr, &g_logical_local_pos);
        } else {
            g_logical_local_pos = cur_lp;
        }

        quat_t cur_lr = {0, 0, 0, 1};
        g_tr_get_local_rot(tr, &cur_lr);
        const bool same_rotation = camera_same_rotation(cur_lr, g_last_applied_local_rot);
        if (g_wrote_rotation && same_rotation) {
            g_tr_set_local_rot(tr, &g_logical_local_rot);
        } else {
            g_logical_local_rot = cur_lr;
        }
    }
}

static void cam_zoom_reset_main_thread_state(bool in_race) {
    if (g_view_camera_handle && g_has_logical_state) restore_camera_from_logical(g_zoomed_cam);
    release_view_camera();
    view_camera_reset(in_race);
    g_scope_depth = 0;
    g_scope_cam = NULL;
    g_zoomed_cam = NULL;
    g_has_logical_state = false;
}

static bool view_camera_hooks_ready(void) {
    return atomic_load(&g_hooks_installed);
}

static bool cam_zoom_begin_logic_scope(bool check_cam_match, void *expected_cam) {
    pthread_mutex_lock(&g_state_lock);
    void *odo = g_current_odo;
    pthread_mutex_unlock(&g_state_lock);

    const bool want_view = odo && view_camera_requested() && view_camera_hooks_ready();
    if (odo && view_camera_requested() && !want_view) {
        view_camera_set_unavailable(VIEW_HOOKS_UNAVAILABLE);
    }
    bool want_override = want_view;
    if (g_scope_depth == 0 && !want_override && !g_has_logical_state) {
        return false;
    }

    if (g_scope_depth > 0 && check_cam_match && expected_cam != g_scope_cam) return false;
    if (g_scope_depth == 0) {
        if (!resolve_camera_icalls()) {
            if (want_view) view_camera_set_unavailable(VIEW_API_UNAVAILABLE);
            return false;
        }
        if (want_view && !prepare_view_camera()) return false;
        void *cam = cam_zoom_get_main_camera(odo);
        if (check_cam_match && expected_cam != cam) {
            return false;
        }
        if (!is_unity_alive(cam)) {
            if (want_view && g_hold_camera) view_camera_sample(NULL, NULL);
            if (g_view_camera_handle) {
                if (g_has_logical_state) restore_camera_from_logical(g_zoomed_cam);
                release_view_camera();
                g_has_logical_state = false;
                g_zoomed_cam = NULL;
            }
            if (!want_override && g_has_logical_state) {
                g_has_logical_state = false;
                g_zoomed_cam = NULL;
            }
            return false;
        }

        // 相机实例切换时，先把旧相机恢复回逻辑位姿与 FOV（防残留）
        if (g_has_logical_state && g_zoomed_cam != cam) {
            restore_camera_from_logical(g_zoomed_cam);
            release_view_camera();
            g_has_logical_state = false;
            g_zoomed_cam = NULL;
        }

        if (g_view_camera_handle && g_get_held_camera(g_view_camera_handle) != cam) {
            if (g_has_logical_state) restore_camera_from_logical(cam);
            release_view_camera();
            g_has_logical_state = false;
        }
        if (g_has_logical_state) {
            restore_camera_from_logical(cam);
            g_has_logical_state = false;
            if (!want_override) {
                // 已完整还原为逻辑 FOV 与位姿，直接放行原函数
                release_view_camera();
                g_zoomed_cam = NULL;
                return false;
            }
        }
        g_scope_cam = cam;
        g_scope_saw_replay = g_replay_scope_depth != 0;
    }

    g_scope_depth++;
    return true;
}

static void cam_zoom_end_logic_scope(bool entered, bool allow_view, void *controller) {
    if (!entered) return;
    if (g_scope_depth <= 0) return;
    allow_view = allow_view && !g_scope_saw_replay && g_replay_scope_depth == 0;
    if (allow_view && controller && g_hold_camera && view_camera_hooks_ready()) {
        view_camera_sample(controller, g_scope_cam);
    }
    g_scope_depth--;
    if (g_scope_depth > 0) return;

    void *cam = g_scope_cam;
    g_scope_cam = NULL;
    if (!is_unity_alive(cam)) {
        release_view_camera();
        g_has_logical_state = false;
        g_zoomed_cam = NULL;
        return;
    }

    pthread_mutex_lock(&g_state_lock);
    void *odo = g_current_odo;
    pthread_mutex_unlock(&g_state_lock);

    const bool custom = allow_view && g_hold_camera && view_camera_requested() && view_camera_hooks_ready() &&
        cam_zoom_get_main_camera(odo) == cam;
    if (odo == NULL || !custom) {
        release_view_camera();
        g_has_logical_state = false;
        g_zoomed_cam = NULL;
        return;
    }

    void *tr = g_comp_get_transform(cam);
    if (!is_unity_alive(tr)) {
        if (custom) view_camera_sample(NULL, NULL);
        release_view_camera();
        g_has_logical_state = false;
        g_zoomed_cam = NULL;
        return;
    }

    float base_fov = g_cam_get_fov(cam);
    vec3_t base_lp = {0}, base_wp = {0};
    quat_t base_lr = {0, 0, 0, 1}, base_wr = {0, 0, 0, 1};
    g_tr_get_local_pos(tr, &base_lp);
    g_tr_get_local_rot(tr, &base_lr);
    g_tr_get_pos(tr, &base_wp);
    g_tr_get_rot(tr, &base_wr);

    float stock_near = g_cam_get_near ? g_cam_get_near(cam) : NAN;
    float far_clip = g_cam_get_far ? g_cam_get_far(cam) : NAN;
    view_camera_pose_t desired = view_camera_pose(cam, base_fov, stock_near, far_clip, base_wr, false, base_fov);

    vec3_t position = {
        base_wp.x + desired.world_shift.x, base_wp.y + desired.world_shift.y, base_wp.z + desired.world_shift.z
    };
    g_wrote_fov = fabsf(desired.fov - base_fov) > 0.0001f;
    g_wrote_near = g_cam_set_near && fabsf(desired.near_clip - stock_near) > 0.0001f;
    g_wrote_position = camera_finite_vector(base_lp) && camera_finite_vector(position) &&
        camera_dot(desired.world_shift, desired.world_shift) > 1e-8f;
    g_wrote_rotation = desired.rotated && camera_valid_rotation(base_lr);
    if (!g_wrote_fov && !g_wrote_near && !g_wrote_position && !g_wrote_rotation) {
        release_view_camera();
        return;
    }
    if (!g_view_camera_handle) {
        g_view_camera_handle = g_hold_camera(cam, false);
        if (!g_view_camera_handle) return;
    }
    g_zoomed_cam = cam;
    g_has_logical_state = true;
    g_logical_fov = base_fov;
    g_logical_near = stock_near;
    g_logical_local_pos = base_lp;
    g_logical_local_rot = base_lr;
    if (g_wrote_fov) {
        g_cam_set_fov(cam, desired.fov);
        g_last_applied_fov = g_cam_get_fov(cam);
    }
    if (g_wrote_near) {
        g_cam_set_near(cam, desired.near_clip);
        g_last_applied_near = g_cam_get_near(cam);
    }
    if (g_wrote_position) {
        g_tr_set_pos(tr, &position);
        g_tr_get_local_pos(tr, &g_last_applied_local_pos);
    }
    if (g_wrote_rotation) {
        g_tr_set_rot(tr, &desired.world_rotation);
        g_tr_get_local_rot(tr, &g_last_applied_local_rot);
    }
}

// odometerHandler & camera lifecycle hooks (Unity main thread).
static void proxy_odometer_awake(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_awake_orig)(this, method_info);
        return;
    }
    pthread_mutex_lock(&g_state_lock);
    g_current_odo = this;
    pthread_mutex_unlock(&g_state_lock);
    cam_zoom_reset_main_thread_state(true);
    ((t) g_awake_orig)(this, method_info);
}

static void proxy_odometer_update(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_update_orig)(this, method_info);
        return;
    }
    pthread_mutex_lock(&g_state_lock);
    bool instance_switched = g_current_odo != this;
    g_current_odo = this;
    pthread_mutex_unlock(&g_state_lock);
    if (instance_switched) cam_zoom_reset_main_thread_state(true);

    bool scope = cam_zoom_begin_logic_scope(false, NULL);
    ((t) g_update_orig)(this, method_info);
    cam_zoom_end_logic_scope(scope, true, NULL);
}

static void proxy_odometer_on_destroy(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_destroy_orig)(this, method_info);
        return;
    }
    pthread_mutex_lock(&g_state_lock);
    bool reset_cam = g_current_odo == this;
    if (reset_cam) g_current_odo = NULL;
    pthread_mutex_unlock(&g_state_lock);
    if (reset_cam) cam_zoom_reset_main_thread_state(false);
    ((t) g_destroy_orig)(this, method_info);
}

static void proxy_car_cam_late_update_call(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_car_cam_late_orig)(this, method_info);
        return;
    }
    void *my_cam = (this != NULL && g_cfg.car_cam_my_camera_field != 0)
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    bool scope = cam_zoom_begin_logic_scope(true, my_cam);
    ((t) g_car_cam_late_orig)(this, method_info);
    void *current = scope ? cam_zoom_get_main_camera(g_current_odo) : NULL;
    void *owner = scope && this && g_cfg.car_cam_my_camera_field
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    const bool matched = current && current == owner && current == g_scope_cam;
    cam_zoom_end_logic_scope(scope, matched, matched ? this : NULL);
}

static void proxy_car_cam_set_box_cam(void *this, bool pit_in, void *method_info) {
    typedef void (*t)(void *, bool, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_set_box_cam_orig)(this, pit_in, method_info);
        return;
    }
    void *my_cam = (this != NULL && g_cfg.car_cam_my_camera_field != 0)
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    bool scope = cam_zoom_begin_logic_scope(true, my_cam);
    ((t) g_set_box_cam_orig)(this, pit_in, method_info);
    if (scope) view_camera_sample(NULL, NULL);
    cam_zoom_end_logic_scope(scope, false, NULL);
}

static void *proxy_car_cam_change_view(void *this, int favourite_camera, void *method_info) {
    typedef void *(*t)(void *, int, void *);
    if (!atomic_load(&g_hooks_installed)) return ((t) g_change_view_orig)(this, favourite_camera, method_info);
    void *my_cam = (this != NULL && g_cfg.car_cam_my_camera_field != 0)
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    bool scope = cam_zoom_begin_logic_scope(true, my_cam);
    void *ret = ((t) g_change_view_orig)(this, favourite_camera, method_info);
    if (scope) view_camera_sample(NULL, NULL);
    cam_zoom_end_logic_scope(scope, false, NULL);
    return ret;
}

static void proxy_replay_tv_handling(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_replay_tv_orig)(this, method_info);
        return;
    }
    bool scope = cam_zoom_begin_logic_scope(false, NULL);
    // Scope only the engine callback we can identify. The duration of a replay
    // outside this callback needs an engine state signal verified on device.
    ++g_replay_scope_depth;
    if (scope) {
        g_scope_saw_replay = true;
        view_camera_sample(NULL, NULL);
    }
    ((t) g_replay_tv_orig)(this, method_info);
    cam_zoom_end_logic_scope(scope, false, NULL);
    --g_replay_scope_depth;
}

static void proxy_cm_brain_push_state(void *this, void *state_ref, void *method_info) {
    typedef void (*t)(void *, void *, void *);
    if (!atomic_load(&g_hooks_installed)) {
        ((t) g_cm_push_orig)(this, state_ref, method_info);
        return;
    }
    bool scope = cam_zoom_begin_logic_scope(false, NULL);
    ((t) g_cm_push_orig)(this, state_ref, method_info);
    cam_zoom_end_logic_scope(scope, true, NULL);
}

// Install only against a verified engine image. No old-version RVA may reach ShadowHook.
static atomic_flag g_install_lock = ATOMIC_FLAG_INIT;
// A failed unhook leaves the stub's lifetime uncertain. Quarantine the entire
// installer until process restart while surviving proxies forward to originals.
static bool g_rollback_failed;

static bool install_view_hooks(const view_lifecycle_config_t *config) {
    if (g_rollback_failed) {
        view_camera_set_unavailable(VIEW_HOOKS_UNAVAILABLE);
        return false;
    }
    if (atomic_load(&g_hooks_installed)) return true;
    if (!config || !config->odo_camera_main_field || !config->car_cam_my_camera_field) {
        view_camera_set_unavailable(VIEW_HOOKS_UNAVAILABLE);
        return false;
    }
    camera_engine_t engine;
    const unsigned char empty_id[20] = {0};
    if (memcmp(config->view_engine_build_id, empty_id, sizeof(empty_id)) == 0 ||
        camera_engine_find(&engine, config->view_engine_build_id, sizeof(config->view_engine_build_id)) != 1) {
        view_camera_set_unavailable(VIEW_ENGINE_MISMATCH);
        return false;
    }
    struct {
        uintptr_t rva;
        void *proxy;
        void **original;
        void **stub;
        const char *name;
    } hooks[] = {
        {config->odo_awake_offset, proxy_odometer_awake, &g_awake_orig, &g_awake_stub, "view.Awake"},
        {config->odo_update_offset, proxy_odometer_update, &g_update_orig, &g_update_stub, "view.Update"},
        {config->odo_on_destroy_offset, proxy_odometer_on_destroy, &g_destroy_orig, &g_destroy_stub, "view.OnDestroy"},
        {config->car_cam_late_update_call_offset, proxy_car_cam_late_update_call, &g_car_cam_late_orig, &g_car_cam_late_stub, "view.Late"},
        {config->car_cam_set_box_cam_offset, proxy_car_cam_set_box_cam, &g_set_box_cam_orig, &g_set_box_cam_stub, "view.Box"},
        {config->car_cam_change_view_offset, proxy_car_cam_change_view, &g_change_view_orig, &g_change_view_stub, "view.Change"},
        {config->replay_tv_handling_offset, proxy_replay_tv_handling, &g_replay_tv_orig, &g_replay_tv_stub, "view.Replay"},
        {config->cm_brain_push_state_offset, proxy_cm_brain_push_state, &g_cm_push_orig, &g_cm_push_stub, "view.Cinemachine"},
    };
    const size_t count = sizeof(hooks) / sizeof(hooks[0]);
    if (!config->view_get_player_car_offset || !camera_engine_code(&engine, config->view_get_player_car_offset)) {
        view_camera_set_unavailable(VIEW_ENGINE_MISMATCH);
        return false;
    }
    for (size_t i = 0; i < count; ++i) {
        if (!hooks[i].rva || !camera_engine_code(&engine, hooks[i].rva)) {
            LOGE("View binding rejected: %s", hooks[i].name);
            view_camera_set_unavailable(VIEW_ENGINE_MISMATCH);
            return false;
        }
    }

    g_cfg = *config;
    g_engine_base = engine.base;
    for (size_t i = 0; i < count; ++i) {
        void *address = (void *) (engine.base + hooks[i].rva);
        *hooks[i].stub = shadowhook_hook_sym_addr(address, hooks[i].proxy, hooks[i].original);
        if (!*hooks[i].stub) {
            int error = shadowhook_get_errno();
            LOGE("View hook %s failed: %d (%s)", hooks[i].name, error, shadowhook_to_errmsg(error));
            while (i > 0) {
                --i;
                int result = shadowhook_unhook(*hooks[i].stub);
                if (result == 0) {
                    *hooks[i].stub = NULL;
                    crash_hook_register(hooks[i].name, NULL);
                } else {
                    int unhook_error = shadowhook_get_errno();
                    LOGE("View rollback %s failed: result=%d errno=%d (%s)",
                         hooks[i].name, result, unhook_error, shadowhook_to_errmsg(unhook_error));
                    g_rollback_failed = true;
                }
            }
            view_camera_set_unavailable(VIEW_HOOKS_UNAVAILABLE);
            return false;
        }
        crash_hook_register(hooks[i].name, address);
    }
    atomic_store(&g_hooks_installed, true);
    LOGI("View lifecycle hooks installed");
    return true;
}

bool view_lifecycle_install_hooks(const view_lifecycle_config_t *config) {
    if (atomic_flag_test_and_set(&g_install_lock)) return false;
    bool installed = install_view_hooks(config);
    atomic_flag_clear(&g_install_lock);
    return installed;
}
