// 渲染分辨率覆盖（50%..200%）：
//   - 0%（不修改）：完全透传游戏原生分辨率（支持切回无损恢复）。
//   - 50%..100%：直接通过 Screen.SetResolution 覆写原生 Backbuffer 分辨率（突破游戏 80% 上限）。
//   - 101%..200%：Backbuffer 锁定 100% 原生，主相机及所有活跃叠加相机渲染到持久化超采
//     superResRT（优先 32-bit RGB111110Float HDR / ARGB32），再由 PresentCamera（Clear Nothing）
//     通过 CommandBuffer.Blit 下采样呈现到 Backbuffer（兼顾车手选择等叠加相机防黑屏）。

#define _GNU_SOURCE
#include "res_hook.h"
#include "crash_hook.h"
#include "native_log.h"

#include <elf.h>
#include <link.h>
#include <math.h>
#include <shadowhook.h>
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>

#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

// Unity 2022.3.62f3 实证对象与字段偏移
#define OFF_UNITY_CACHED_PTR           0x10 // UnityEngine.Object.m_CachedPtr
#define OFF_ARRAY_LENGTH               0x18 // Il2CppArray.max_length
#define OFF_ARRAY_DATA                 0x20 // Il2CppArray elements start

// Unity 枚举常量（8.1.0 dump.cs 实证）
#define UNITY_CAMERA_CLEAR_DEPTH        3
#define UNITY_CAMERA_CLEAR_NOTHING      4
#define UNITY_CAMERA_EVENT_AFTER_ALL   20
#define UNITY_BUILTIN_RT_CAMERA_TARGET  2
#define UNITY_RT_FORMAT_ARGB32          0
#define UNITY_RT_FORMAT_DEFAULT_HDR     9
#define UNITY_RT_FORMAT_RGB111110FLOAT 22
#define UNITY_RT_READWRITE_DEFAULT      0
#define UNITY_TEX_WRAP_CLAMP            1

#define RES_MAX_OVERLAY_CAMS 4

typedef struct {
    int32_t m_Type;
    int32_t m_NameID;
    int32_t m_InstanceID;
    int32_t _pad0;
    void   *m_BufferPointer;
    int32_t m_MipLevel;
    int32_t m_CubemapFace;
    int32_t m_DepthSlice;
    int32_t _pad1;
} unity_rti_t;

// ── IL2CPP 最小反射导出 + GCHandle 防 Boehm GC 回收 ───────────────────────────

typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef const void *(*il2cpp_class_get_type_t)(void *klass);
typedef void *(*il2cpp_type_get_object_t)(const void *type);
typedef void *(*il2cpp_string_new_t)(const char *str);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef uint32_t (*il2cpp_gchandle_new_t)(void *obj, bool pinned);
typedef void (*il2cpp_gchandle_free_t)(uint32_t gchandle);

static il2cpp_domain_get_t            g_il2cpp_domain_get = NULL;
static il2cpp_domain_get_assemblies_t g_il2cpp_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t    g_il2cpp_assembly_get_image = NULL;
static il2cpp_class_from_name_t       g_il2cpp_class_from_name = NULL;
static il2cpp_class_get_type_t        g_il2cpp_class_get_type = NULL;
static il2cpp_type_get_object_t       g_il2cpp_type_get_object = NULL;
static il2cpp_string_new_t            g_il2cpp_string_new = NULL;
static il2cpp_object_new_t            g_il2cpp_object_new = NULL;
static il2cpp_gchandle_new_t          g_il2cpp_gchandle_new = NULL;
static il2cpp_gchandle_free_t         g_il2cpp_gchandle_free = NULL;

typedef struct {
    void *ptr;
    uint32_t handle;
} managed_ref_t;

static inline bool is_unity_obj_alive(void *obj) {
    if (obj == NULL) return false;
    void *cached = *(void **) ((uintptr_t) obj + OFF_UNITY_CACHED_PTR);
    return cached != NULL;
}

static void managed_ref_clear(managed_ref_t *ref) {
    if (ref == NULL) return;
    if (ref->handle != 0 && g_il2cpp_gchandle_free != NULL) {
        g_il2cpp_gchandle_free(ref->handle);
    }
    ref->ptr = NULL;
    ref->handle = 0;
}

static void managed_ref_set(managed_ref_t *ref, void *obj) {
    if (ref == NULL) return;
    if (ref->ptr == obj && (obj == NULL || ref->handle != 0)) return;
    managed_ref_clear(ref);
    if (obj != NULL) {
        ref->ptr = obj;
        if (g_il2cpp_gchandle_new != NULL) {
            ref->handle = g_il2cpp_gchandle_new(obj, false);
        }
    }
}

static void *managed_ref_get_alive(managed_ref_t *ref) {
    if (ref == NULL || ref->ptr == NULL) return NULL;
    if (!is_unity_obj_alive(ref->ptr)) {
        managed_ref_clear(ref);
        return NULL;
    }
    return ref->ptr;
}

// ── ELF 基址与导出查找 ────────────────────────────────────────────────────────

typedef struct {
    const char *name;
    uintptr_t base;
} find_module_ctx_t;

static int find_module_callback(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    find_module_ctx_t *ctx = (find_module_ctx_t *) data;
    if (info->dlpi_name != NULL && strstr(info->dlpi_name, ctx->name) != NULL) {
        ctx->base = (uintptr_t) info->dlpi_addr;
        return 1;
    }
    return 0;
}

static uintptr_t get_module_base(const char *module_name) {
    find_module_ctx_t ctx = {.name = module_name, .base = 0};
    dl_iterate_phdr(find_module_callback, &ctx);
    return ctx.base;
}

static void *find_il2cpp_export(uintptr_t base, const char *name) {
    if (base == 0 || name == NULL) return NULL;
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
    uint32_t *sysv_hash = NULL;
    for (Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        if (d->d_tag == DT_SYMTAB) symtab = (Elf64_Sym *) (base + d->d_un.d_ptr);
        else if (d->d_tag == DT_STRTAB) strtab = (const char *) (base + d->d_un.d_ptr);
        else if (d->d_tag == DT_GNU_HASH) gnu_hash = (uint32_t *) (base + d->d_un.d_ptr);
        else if (d->d_tag == DT_HASH) sysv_hash = (uint32_t *) (base + d->d_un.d_ptr);
    }
    if (symtab == NULL || strtab == NULL) return NULL;

    if (gnu_hash != NULL) {
        uint32_t nbuckets = gnu_hash[0];
        uint32_t symoffset = gnu_hash[1];
        uint32_t bloom_size = gnu_hash[2];
        uint32_t *buckets = (uint32_t *) ((uint64_t *) (gnu_hash + 4) + bloom_size);
        uint32_t *chains = buckets + nbuckets;
        uint32_t h = 5381;
        for (const unsigned char *s = (const unsigned char *) name; *s; s++) {
            h = (h << 5) + h + *s;
        }
        uint32_t idx = buckets[h % nbuckets];
        if (idx >= symoffset) {
            for (;;) {
                uint32_t ch = chains[idx - symoffset];
                if (((ch ^ h) & ~1u) == 0 && strcmp(strtab + symtab[idx].st_name, name) == 0) {
                    if (symtab[idx].st_value != 0) return (void *) (base + symtab[idx].st_value);
                }
                if (ch & 1u) break;
                idx++;
            }
        }
    }
    if (sysv_hash != NULL) {
        uint32_t nchain = sysv_hash[1];
        for (uint32_t i = 0; i < nchain; i++) {
            if (symtab[i].st_value != 0 && strcmp(strtab + symtab[i].st_name, name) == 0) {
                return (void *) (base + symtab[i].st_value);
            }
        }
    }
    return NULL;
}

static int sanitize_res_pct(int pct) {
    if (pct <= 0) return RES_OVERRIDE_UNCHANGED;
    if (pct < RES_OVERRIDE_MIN) return RES_OVERRIDE_MIN;
    if (pct > RES_OVERRIDE_MAX) return RES_OVERRIDE_MAX;
    return pct;
}

// ── 配置、函数指针与运行时状态 ────────────────────────────────────────────────

static res_hook_config_t g_config = {0};
static atomic_bool g_hooks_installed = false;
static atomic_int  g_res_override_pct = RES_OVERRIDE_UNCHANGED;
static atomic_uint g_res_gen = 1;
static atomic_int  g_last_game_chosen_res = -1;

// Hook: GlobalVariables.applyChosenResolution
typedef void (*apply_chosen_res_fn_t)(int chosen_res, void *mi);
static apply_chosen_res_fn_t g_apply_chosen_res_orig = NULL;
static void *g_apply_chosen_res_stub = NULL;

// 直接调用的 Unity API
static int     (*g_fn_screen_get_width)(void *mi) = NULL;
static int     (*g_fn_screen_get_height)(void *mi) = NULL;
static void    (*g_fn_screen_set_res)(int w, int h, uint8_t fullscreen, void *mi) = NULL;
static void   *(*g_fn_display_get_main)(void *mi) = NULL;
static int     (*g_fn_display_sys_w)(void *disp, void *mi) = NULL;
static int     (*g_fn_display_sys_h)(void *disp, void *mi) = NULL;
static int     (*g_fn_sysinfo_max_tex)(void *mi) = NULL;
static uint8_t (*g_fn_sysinfo_supports_rt_fmt)(int fmt, void *mi) = NULL;

static void   *(*g_fn_camera_get_main)(void *mi) = NULL;
static void   *(*g_fn_cam_get_target_tex)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_target_tex)(void *cam, void *rt, void *mi) = NULL;
static float   (*g_fn_cam_get_depth)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_depth)(void *cam, float depth, void *mi) = NULL;
static void    (*g_fn_cam_set_culling_mask)(void *cam, int mask, void *mi) = NULL;
static int     (*g_fn_cam_get_clear_flags)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_clear_flags)(void *cam, int flags, void *mi) = NULL;
static int     (*g_fn_cam_get_all_count)(void *mi) = NULL;
static void   *(*g_fn_cam_get_all_cameras)(void *mi) = NULL;
static void    (*g_fn_cam_set_bg_color)(void *cam, float r, float g, float b, float a, void *mi) = NULL;
static void    (*g_fn_cam_set_occlusion)(void *cam, uint8_t on, void *mi) = NULL;
static uint8_t (*g_fn_cam_get_allow_hdr)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_allow_hdr)(void *cam, uint8_t on, void *mi) = NULL;
static void    (*g_fn_cam_set_allow_msaa)(void *cam, uint8_t on, void *mi) = NULL;
static void    (*g_fn_cam_add_cmdbuf)(void *cam, int evt, void *cmd, void *mi) = NULL;
static void    (*g_fn_cam_remove_cmdbuf)(void *cam, int evt, void *cmd, void *mi) = NULL;

static void    (*g_fn_go_ctor_name)(void *go, void *name, void *mi) = NULL;
static void   *(*g_fn_go_add_comp)(void *go, void *type, void *mi) = NULL;
static void    (*g_fn_beh_set_enabled)(void *beh, uint8_t en, void *mi) = NULL;
static uint8_t (*g_fn_beh_is_active_enabled)(void *beh, void *mi) = NULL;
static void    (*g_fn_obj_destroy)(void *obj, void *mi) = NULL;
static void    (*g_fn_obj_dont_destroy)(void *obj, void *mi) = NULL;

static void    (*g_fn_rt_ctor_5)(void *rt, int w, int h, int depth, int fmt, int rw, void *mi) = NULL;
static uint8_t (*g_fn_rt_create)(void *rt, void *mi) = NULL;
static uint8_t (*g_fn_rt_is_created)(void *rt, void *mi) = NULL;
static void    (*g_fn_rt_release)(void *rt, void *mi) = NULL;
static void    (*g_fn_rt_set_aa)(void *rt, int aa, void *mi) = NULL;
static void    (*g_fn_rt_set_use_mipmap)(void *rt, uint8_t v, void *mi) = NULL;
static void    (*g_fn_rt_set_auto_mips)(void *rt, uint8_t v, void *mi) = NULL;
static void    (*g_fn_tex_set_filter)(void *tex, int mode, void *mi) = NULL;
static void    (*g_fn_tex_set_wrap)(void *tex, int mode, void *mi) = NULL;

static void    (*g_fn_cmdbuf_ctor)(void *cmd, void *mi) = NULL;
static void    (*g_fn_cmdbuf_blit_rti)(void *cmd, const unity_rti_t *src, const unity_rti_t *dst, void *mi) = NULL;
static void    (*g_fn_cmdbuf_release)(void *cmd, void *mi) = NULL;
static void    (*g_fn_rti_ctor_builtin)(unity_rti_t *rti, int builtin_type, void *mi) = NULL;
static void    (*g_fn_rti_ctor_tex)(unity_rti_t *rti, void *tex, void *mi) = NULL;

// IL2CPP 反射缓存（仅 UnityMain）
static void *g_cls_go = NULL;
static void *g_cls_rt = NULL;
static void *g_cls_cmdbuf = NULL;
static void *g_type_camera = NULL;
static bool  g_types_resolved = false;

// 分辨率状态（仅 UnityMain）
static int          g_native_w = 0;
static int          g_native_h = 0;
static int          g_orig_screen_w = 0;
static int          g_orig_screen_h = 0;
static bool         g_res_override_was_applied = false;
static unsigned int g_last_res_gen = 0;
static int          g_res_apply_cooldown = 0;

// 持久化超采 RT 状态（仅 UnityMain，仅 >100% 启用）
static managed_ref_t g_ssaa_rt_ref = {0};
static int           g_ssaa_rt_w = 0;
static int           g_ssaa_rt_h = 0;
static int           g_ssaa_rt_fmt = -1;
static managed_ref_t g_ssaa_present_go_ref = {0};
static managed_ref_t g_ssaa_present_cam_ref = {0};
static managed_ref_t g_ssaa_cmd_ref = {0};
static managed_ref_t g_ssaa_bound_cam_ref = {0};
static managed_ref_t g_ssaa_overlay_cam_refs[RES_MAX_OVERLAY_CAMS] = {0};
static float         g_present_cam_depth = -999.0f;
static bool          g_present_cam_enabled = false;

// 跨线程只读诊断指纹
static atomic_int g_diag_screen_w = 0;
static atomic_int g_diag_screen_h = 0;
static atomic_int g_diag_native_w = 0;
static atomic_int g_diag_native_h = 0;
static atomic_int g_diag_ssaa_w = 0;
static atomic_int g_diag_ssaa_h = 0;

static void *find_class_by_name(const char *ns, const char *name) {
    if (!g_il2cpp_domain_get || !g_il2cpp_domain_get_assemblies ||
        !g_il2cpp_assembly_get_image || !g_il2cpp_class_from_name) {
        return NULL;
    }
    void *domain = g_il2cpp_domain_get();
    if (!domain) return NULL;
    size_t count = 0;
    void **assemblies = g_il2cpp_domain_get_assemblies(domain, &count);
    if (!assemblies) return NULL;
    for (size_t i = 0; i < count; i++) {
        void *img = g_il2cpp_assembly_get_image(assemblies[i]);
        if (!img) continue;
        void *klass = g_il2cpp_class_from_name(img, ns, name);
        if (klass) return klass;
    }
    return NULL;
}

static void *class_to_system_type(void *klass) {
    if (!klass || !g_il2cpp_class_get_type || !g_il2cpp_type_get_object) return NULL;
    const void *t = g_il2cpp_class_get_type(klass);
    return t ? g_il2cpp_type_get_object(t) : NULL;
}

static void ensure_il2cpp_types_on_unity_main(void) {
    if (g_types_resolved) return;
    g_types_resolved = true;
    g_cls_go      = find_class_by_name("UnityEngine", "GameObject");
    g_cls_rt      = find_class_by_name("UnityEngine", "RenderTexture");
    g_cls_cmdbuf  = find_class_by_name("UnityEngine.Rendering", "CommandBuffer");
    g_type_camera = class_to_system_type(find_class_by_name("UnityEngine", "Camera"));
}

// ── 原生分辨率探测 + 50%..100% Backbuffer 覆盖 ───────────────────────────────

static void capture_native_resolution_once(void) {
    if (g_native_w > 0 && g_native_h > 0) return;

    int sw = g_fn_screen_get_width ? g_fn_screen_get_width(NULL) : 0;
    int sh = g_fn_screen_get_height ? g_fn_screen_get_height(NULL) : 0;
    if (sw > 0 && sh > 0 && g_orig_screen_w == 0) {
        g_orig_screen_w = sw;
        g_orig_screen_h = sh;
    }

    int nw = 0, nh = 0;
    if (g_fn_display_get_main && g_fn_display_sys_w && g_fn_display_sys_h) {
        void *disp = g_fn_display_get_main(NULL);
        if (disp != NULL) {
            nw = g_fn_display_sys_w(disp, NULL);
            nh = g_fn_display_sys_h(disp, NULL);
        }
    }
    if (nw < 64 || nh < 64) {
        nw = sw;
        nh = sh;
    }
    if (nw >= 64 && nh >= 64) {
        if (sw >= sh && nw < nh) {
            int tmp = nw; nw = nh; nh = tmp;
        }
        g_native_w = nw;
        g_native_h = nh;
        LOGI("res_hook: native display resolution=%dx%d (current screen=%dx%d)",
             g_native_w, g_native_h, sw, sh);
    }
}

static void sync_resolution_override_on_unity_main(void) {
    capture_native_resolution_once();
    if (g_native_w < 64 || g_native_h < 64) return;
    if (!g_fn_screen_set_res || !g_fn_screen_get_width || !g_fn_screen_get_height) return;

    if (g_res_apply_cooldown > 0) {
        g_res_apply_cooldown--;
        return;
    }

    int pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    unsigned int rgen = atomic_load_explicit(&g_res_gen, memory_order_acquire);

    if (pct <= 0) {
        if (g_res_override_was_applied && rgen != g_last_res_gen) {
            g_last_res_gen = rgen;
            g_res_override_was_applied = false;
            int chosen = atomic_load_explicit(&g_last_game_chosen_res, memory_order_acquire);
            if (chosen >= 0 && g_apply_chosen_res_orig != NULL) {
                g_apply_chosen_res_orig(chosen, NULL);
                LOGI("res_hook: restored game resolution via applyChosenResolution(%d)", chosen);
            } else if (g_orig_screen_w >= 64 && g_orig_screen_h >= 64) {
                g_fn_screen_set_res(g_orig_screen_w, g_orig_screen_h, 1, NULL);
                LOGI("res_hook: restored initial screen resolution %dx%d", g_orig_screen_w, g_orig_screen_h);
            }
            g_res_apply_cooldown = 15;
        } else {
            g_last_res_gen = rgen;
        }
        return;
    }

    // 50%..100% 直接设 Backbuffer；101%..200% 将 Backbuffer 锁死在 100% 原生（超采部分由 superResRT 承担）
    int bb_pct = (pct > 100) ? 100 : pct;
    int target_w = ((int) lroundf((float) g_native_w * (float) bb_pct / 100.0f)) & ~1;
    int target_h = ((int) lroundf((float) g_native_h * (float) bb_pct / 100.0f)) & ~1;
    if (target_w < 64 || target_h < 64) return;

    int cur_w = g_fn_screen_get_width(NULL);
    int cur_h = g_fn_screen_get_height(NULL);

    if (cur_w != target_w || cur_h != target_h || rgen != g_last_res_gen) {
        g_last_res_gen = rgen;
        if (cur_w != target_w || cur_h != target_h) {
            g_fn_screen_set_res(target_w, target_h, 1, NULL);
            g_res_override_was_applied = true;
            g_res_apply_cooldown = 15;
            LOGI("res_hook: Screen.SetResolution %dx%d -> %dx%d (override=%d%%, bb=%d%%, native=%dx%d)",
                 cur_w, cur_h, target_w, target_h, pct, bb_pct, g_native_w, g_native_h);
        } else {
            g_res_override_was_applied = true;
        }
    }
}

// ── 101%..200% 超采 RT + PresentCamera + 叠加相机同步 ────────────────────────

static void set_present_cam_enabled(bool enabled) {
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    if (pcam == NULL) {
        g_present_cam_enabled = false;
        return;
    }
    if (g_present_cam_enabled == enabled) return;
    if (g_fn_beh_set_enabled) {
        g_fn_beh_set_enabled(pcam, enabled ? 1 : 0, NULL);
    }
    g_present_cam_enabled = enabled;
}

static void unbind_all_overlay_cams(void *rt_alive) {
    for (int i = 0; i < RES_MAX_OVERLAY_CAMS; i++) {
        void *ocam = managed_ref_get_alive(&g_ssaa_overlay_cam_refs[i]);
        if (ocam != NULL && g_fn_cam_set_target_tex) {
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(ocam, NULL) == rt_alive) {
                g_fn_cam_set_target_tex(ocam, NULL, NULL);
            }
        }
        managed_ref_clear(&g_ssaa_overlay_cam_refs[i]);
    }
}

static void teardown_super_res_on_unity_main(const char *reason) {
    void *bound_cam = managed_ref_get_alive(&g_ssaa_bound_cam_ref);
    void *rt_alive  = managed_ref_get_alive(&g_ssaa_rt_ref);
    unbind_all_overlay_cams(rt_alive);
    if (bound_cam != NULL && g_fn_cam_set_target_tex) {
        if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(bound_cam, NULL) == rt_alive) {
            g_fn_cam_set_target_tex(bound_cam, NULL, NULL);
        }
    }
    managed_ref_clear(&g_ssaa_bound_cam_ref);

    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    if (pcam != NULL) {
        if (g_ssaa_cmd_ref.ptr != NULL && g_fn_cam_remove_cmdbuf) {
            g_fn_cam_remove_cmdbuf(pcam, UNITY_CAMERA_EVENT_AFTER_ALL, g_ssaa_cmd_ref.ptr, NULL);
        }
        set_present_cam_enabled(false);
    }

    if (g_ssaa_cmd_ref.ptr != NULL) {
        if (g_fn_cmdbuf_release) g_fn_cmdbuf_release(g_ssaa_cmd_ref.ptr, NULL);
        managed_ref_clear(&g_ssaa_cmd_ref);
    }

    if (g_ssaa_rt_ref.ptr != NULL) {
        if (rt_alive != NULL) {
            if (g_fn_rt_release) g_fn_rt_release(rt_alive, NULL);
            if (g_fn_obj_destroy) g_fn_obj_destroy(rt_alive, NULL);
        }
        managed_ref_clear(&g_ssaa_rt_ref);
        g_ssaa_rt_w = 0;
        g_ssaa_rt_h = 0;
        g_ssaa_rt_fmt = -1;
        LOGI("res_hook: superRes RT torn down (reason=%s)", reason);
    }
}

static bool ensure_present_camera_on_unity_main(void) {
    if (managed_ref_get_alive(&g_ssaa_present_cam_ref) != NULL &&
        managed_ref_get_alive(&g_ssaa_present_go_ref) != NULL) {
        return true;
    }
    managed_ref_clear(&g_ssaa_present_cam_ref);
    managed_ref_clear(&g_ssaa_present_go_ref);
    g_present_cam_enabled = false;

    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_go || !g_type_camera || !g_il2cpp_object_new || !g_il2cpp_string_new ||
        !g_fn_go_ctor_name || !g_fn_go_add_comp || !g_fn_obj_dont_destroy) {
        return false;
    }

    void *go = g_il2cpp_object_new(g_cls_go);
    if (!go) return false;
    void *name = g_il2cpp_string_new("__AlaRes_PresentCam");
    g_fn_go_ctor_name(go, name, NULL);
    if (!is_unity_obj_alive(go)) return false;
    g_fn_obj_dont_destroy(go, NULL);

    void *pcam = g_fn_go_add_comp(go, g_type_camera, NULL);
    if (!is_unity_obj_alive(pcam)) return false;

    if (g_fn_cam_set_culling_mask) g_fn_cam_set_culling_mask(pcam, 0, NULL);
    if (g_fn_cam_set_target_tex)   g_fn_cam_set_target_tex(pcam, NULL, NULL);
    if (g_fn_cam_set_clear_flags)  g_fn_cam_set_clear_flags(pcam, UNITY_CAMERA_CLEAR_NOTHING, NULL);
    if (g_fn_cam_set_bg_color)     g_fn_cam_set_bg_color(pcam, 0.0f, 0.0f, 0.0f, 1.0f, NULL);
    if (g_fn_cam_set_allow_hdr)    g_fn_cam_set_allow_hdr(pcam, 0, NULL);
    if (g_fn_cam_set_allow_msaa)   g_fn_cam_set_allow_msaa(pcam, 0, NULL);
    if (g_fn_cam_set_occlusion)    g_fn_cam_set_occlusion(pcam, 0, NULL);
    if (g_fn_cam_set_depth)        g_fn_cam_set_depth(pcam, 50.0f, NULL);
    if (g_fn_beh_set_enabled)      g_fn_beh_set_enabled(pcam, 0, NULL);

    managed_ref_set(&g_ssaa_present_go_ref, go);
    managed_ref_set(&g_ssaa_present_cam_ref, pcam);
    g_present_cam_depth = 50.0f;
    g_present_cam_enabled = false;
    LOGI("res_hook: created persistent PresentCamera go=%p cam=%p", go, pcam);
    return true;
}

static void sync_overlay_cameras(void *main_cam, void *pcam, void *cur_rt, bool cam_hdr) {
    float max_depth = g_fn_cam_get_depth ? g_fn_cam_get_depth(main_cam, NULL) : 0.0f;

    bool has_bound_overlay = false;
    for (int i = 0; i < RES_MAX_OVERLAY_CAMS; i++) {
        void *ocam = managed_ref_get_alive(&g_ssaa_overlay_cam_refs[i]);
        if (ocam == NULL) continue;
        bool active = !g_fn_beh_is_active_enabled || (g_fn_beh_is_active_enabled(ocam, NULL) != 0);
        if (!active) {
            if (g_fn_cam_set_target_tex &&
                (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(ocam, NULL) == cur_rt)) {
                g_fn_cam_set_target_tex(ocam, NULL, NULL);
            }
            managed_ref_clear(&g_ssaa_overlay_cam_refs[i]);
        } else {
            has_bound_overlay = true;
        }
    }

    int all_cnt = g_fn_cam_get_all_count ? g_fn_cam_get_all_count(NULL) : 0;
    if ((all_cnt > 2 || has_bound_overlay) && g_fn_cam_get_all_cameras && g_fn_cam_get_clear_flags) {
        void *arr = g_fn_cam_get_all_cameras(NULL);
        if (arr != NULL) {
            uint32_t len = *(uint32_t *) ((uintptr_t) arr + OFF_ARRAY_LENGTH);
            void **elems = (void **) ((uintptr_t) arr + OFF_ARRAY_DATA);
            float main_depth = max_depth;
            for (uint32_t i = 0; i < len; i++) {
                void *c = elems[i];
                if (!is_unity_obj_alive(c) || c == main_cam || c == pcam) continue;
                int cf = g_fn_cam_get_clear_flags(c, NULL);
                if (cf != UNITY_CAMERA_CLEAR_DEPTH && cf != UNITY_CAMERA_CLEAR_NOTHING) continue;
                float d = g_fn_cam_get_depth ? g_fn_cam_get_depth(c, NULL) : 0.0f;
                if (d < main_depth) continue;
                void *tt = g_fn_cam_get_target_tex ? g_fn_cam_get_target_tex(c, NULL) : NULL;
                if (tt != NULL && tt != cur_rt) continue;

                if (g_fn_cam_set_allow_msaa) g_fn_cam_set_allow_msaa(c, 0, NULL);
                if (g_fn_cam_set_allow_hdr)  g_fn_cam_set_allow_hdr(c, cam_hdr ? 1 : 0, NULL);
                if (tt != cur_rt) {
                    g_fn_cam_set_target_tex(c, cur_rt, NULL);
                    bool recorded = false;
                    for (int s = 0; s < RES_MAX_OVERLAY_CAMS; s++) {
                        if (g_ssaa_overlay_cam_refs[s].ptr == c) { recorded = true; break; }
                    }
                    if (!recorded) {
                        for (int s = 0; s < RES_MAX_OVERLAY_CAMS; s++) {
                            if (g_ssaa_overlay_cam_refs[s].ptr == NULL) {
                                managed_ref_set(&g_ssaa_overlay_cam_refs[s], c);
                                break;
                            }
                        }
                    }
                    LOGI("res_hook: bound overlay cam=%p (depth=%.1f clear=%d) to shared superResRT", c, d, cf);
                }
                if (d > max_depth) max_depth = d;
            }
        }
    }

    float want_present_depth = max_depth + 0.5f;
    if (pcam != NULL && g_fn_cam_set_depth && fabsf(g_present_cam_depth - want_present_depth) > 0.01f) {
        g_fn_cam_set_depth(pcam, want_present_depth, NULL);
        g_present_cam_depth = want_present_depth;
    }
}

static void sync_super_res_on_camera(void *cam, int res_pct) {
    if (res_pct <= 100) {
        if (g_ssaa_rt_ref.ptr != NULL || g_ssaa_bound_cam_ref.ptr != NULL) {
            teardown_super_res_on_unity_main("under_100");
        }
        return;
    }

    float scale = (float) res_pct / 100.0f;
    if (scale > 2.0f) scale = 2.0f;

    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    if (!is_unity_obj_alive(cam) || cam == pcam) {
        set_present_cam_enabled(false);
        return;
    }
    if (!g_fn_screen_get_width || !g_fn_screen_get_height || !g_fn_rt_ctor_5 || !g_fn_rt_create ||
        !g_fn_cmdbuf_ctor || !g_fn_cmdbuf_blit_rti || !g_fn_rti_ctor_builtin || !g_fn_rti_ctor_tex ||
        !g_fn_cam_set_target_tex || !g_fn_cam_add_cmdbuf || !g_il2cpp_object_new) {
        return;
    }

    int sw = g_fn_screen_get_width(NULL);
    int sh = g_fn_screen_get_height(NULL);
    if (sw < 64 || sh < 64) return;

    int tw = (int) lroundf((float) sw * scale);
    int th = (int) lroundf((float) sh * scale);
    int max_tex = g_fn_sysinfo_max_tex ? g_fn_sysinfo_max_tex(NULL) : 4096;
    if (max_tex < 2048) max_tex = 2048;
    if (tw > max_tex || th > max_tex) {
        float clamp_ratio = (float) max_tex / (float) (tw > th ? tw : th);
        tw = (int) ((float) tw * clamp_ratio);
        th = (int) ((float) th * clamp_ratio);
    }
    tw &= ~1;
    th &= ~1;
    if (tw < 64 || th < 64) return;

    bool cam_hdr = g_fn_cam_get_allow_hdr ? (g_fn_cam_get_allow_hdr(cam, NULL) != 0) : false;
    int fmt = UNITY_RT_FORMAT_ARGB32;
    if (cam_hdr && g_fn_sysinfo_supports_rt_fmt) {
        if (g_fn_sysinfo_supports_rt_fmt(UNITY_RT_FORMAT_RGB111110FLOAT, NULL)) {
            fmt = UNITY_RT_FORMAT_RGB111110FLOAT;
        } else if (g_fn_sysinfo_supports_rt_fmt(UNITY_RT_FORMAT_DEFAULT_HDR, NULL)) {
            fmt = UNITY_RT_FORMAT_DEFAULT_HDR;
        }
    }

    void *cur_rt = managed_ref_get_alive(&g_ssaa_rt_ref);
    bool rt_ok = (cur_rt != NULL) &&
                 (!g_fn_rt_is_created || g_fn_rt_is_created(cur_rt, NULL) != 0) &&
                 g_ssaa_rt_w == tw && g_ssaa_rt_h == th && g_ssaa_rt_fmt == fmt &&
                 g_ssaa_cmd_ref.ptr != NULL && pcam != NULL;

    if (!rt_ok) {
        teardown_super_res_on_unity_main("rebuild");
        if (!ensure_present_camera_on_unity_main()) return;
        pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
        if (pcam == NULL) return;
        ensure_il2cpp_types_on_unity_main();
        if (!g_cls_rt || !g_cls_cmdbuf) return;

        void *rt = g_il2cpp_object_new(g_cls_rt);
        if (!rt) return;
        g_fn_rt_ctor_5(rt, tw, th, 24, fmt, UNITY_RT_READWRITE_DEFAULT, NULL);
        if (!is_unity_obj_alive(rt)) return;

        if (g_fn_rt_set_aa)         g_fn_rt_set_aa(rt, 1, NULL);
        if (g_fn_rt_set_use_mipmap) g_fn_rt_set_use_mipmap(rt, 0, NULL);
        if (g_fn_rt_set_auto_mips)  g_fn_rt_set_auto_mips(rt, 0, NULL);
        if (g_fn_tex_set_filter)    g_fn_tex_set_filter(rt, 1, NULL); // Bilinear
        if (g_fn_tex_set_wrap)      g_fn_tex_set_wrap(rt, UNITY_TEX_WRAP_CLAMP, NULL);

        if (!g_fn_rt_create(rt, NULL)) {
            LOGE("res_hook: superResRT.Create() failed (%dx%d fmt=%d)", tw, th, fmt);
            if (g_fn_obj_destroy) g_fn_obj_destroy(rt, NULL);
            return;
        }

        void *cmd = g_il2cpp_object_new(g_cls_cmdbuf);
        if (!cmd) {
            if (g_fn_rt_release) g_fn_rt_release(rt, NULL);
            if (g_fn_obj_destroy) g_fn_obj_destroy(rt, NULL);
            return;
        }
        g_fn_cmdbuf_ctor(cmd, NULL);

        unity_rti_t src_rti, dst_rti;
        memset(&src_rti, 0, sizeof(src_rti));
        memset(&dst_rti, 0, sizeof(dst_rti));
        g_fn_rti_ctor_tex(&src_rti, rt, NULL);
        g_fn_rti_ctor_builtin(&dst_rti, UNITY_BUILTIN_RT_CAMERA_TARGET, NULL);
        g_fn_cmdbuf_blit_rti(cmd, &src_rti, &dst_rti, NULL);

        g_fn_cam_add_cmdbuf(pcam, UNITY_CAMERA_EVENT_AFTER_ALL, cmd, NULL);

        managed_ref_set(&g_ssaa_rt_ref, rt);
        managed_ref_set(&g_ssaa_cmd_ref, cmd);
        g_ssaa_rt_w = tw;
        g_ssaa_rt_h = th;
        g_ssaa_rt_fmt = fmt;
        cur_rt = rt;

        LOGI("res_hook: superRes RT ready %dx%d (screen=%dx%d scale=%.2fx fmt=%d)",
             tw, th, sw, sh, scale, fmt);
    }

    void *prev_bound = managed_ref_get_alive(&g_ssaa_bound_cam_ref);
    if (prev_bound != cam) {
        if (prev_bound != NULL) {
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(prev_bound, NULL) == cur_rt) {
                g_fn_cam_set_target_tex(prev_bound, NULL, NULL);
            }
        }
        if (g_fn_cam_set_allow_msaa) g_fn_cam_set_allow_msaa(cam, 0, NULL);
        g_fn_cam_set_target_tex(cam, cur_rt, NULL);
        managed_ref_set(&g_ssaa_bound_cam_ref, cam);

        float main_depth = g_fn_cam_get_depth ? g_fn_cam_get_depth(cam, NULL) : 0.0f;
        if (g_fn_cam_set_depth && pcam) {
            g_fn_cam_set_depth(pcam, main_depth + 0.5f, NULL);
            g_present_cam_depth = main_depth + 0.5f;
        }
        set_present_cam_enabled(true);
        LOGI("res_hook: bound superRes RT %dx%d to cam=%p", g_ssaa_rt_w, g_ssaa_rt_h, cam);
    } else {
        if (g_fn_cam_get_target_tex && g_fn_cam_get_target_tex(cam, NULL) != cur_rt) {
            g_fn_cam_set_target_tex(cam, cur_rt, NULL);
        }
        set_present_cam_enabled(true);
    }

    sync_overlay_cameras(cam, pcam, cur_rt,
                         fmt == UNITY_RT_FORMAT_RGB111110FLOAT || fmt == UNITY_RT_FORMAT_DEFAULT_HDR);
}

// ── Hook 回调 ────────────────────────────────────────────────────────────────

static void proxy_apply_chosen_resolution(int chosen_res, void *mi) {
    atomic_store_explicit(&g_last_game_chosen_res, chosen_res, memory_order_release);
    int pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    if (pct > 0) {
        LOGI("res_hook: intercepted GlobalVariables.applyChosenResolution(%d) (override=%d%%)", chosen_res, pct);
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        return;
    }
    g_apply_chosen_res_orig(chosen_res, mi);
}

// ── 公共 API ─────────────────────────────────────────────────────────────────

bool res_install_hooks(const res_hook_config_t *config) {
    if (config != NULL) {
        g_config = *config;
    }
    int pct = sanitize_res_pct(g_config.initial_res_pct);
    atomic_store_explicit(&g_res_override_pct, pct, memory_order_release);

    if (atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) {
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        return true;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("res_hook: failed to locate libil2cpp.so base");
        return false;
    }

    g_fn_screen_get_width      = g_config.screen_get_width_offset       ? (int (*)(void *)) (base + g_config.screen_get_width_offset) : NULL;
    g_fn_screen_get_height     = g_config.screen_get_height_offset      ? (int (*)(void *)) (base + g_config.screen_get_height_offset) : NULL;
    g_fn_screen_set_res        = g_config.screen_set_resolution_offset  ? (void (*)(int, int, uint8_t, void *)) (base + g_config.screen_set_resolution_offset) : NULL;
    g_fn_display_get_main      = g_config.display_get_main_offset       ? (void *(*)(void *)) (base + g_config.display_get_main_offset) : NULL;
    g_fn_display_sys_w         = g_config.display_get_system_width_offset ? (int (*)(void *, void *)) (base + g_config.display_get_system_width_offset) : NULL;
    g_fn_display_sys_h         = g_config.display_get_system_height_offset ? (int (*)(void *, void *)) (base + g_config.display_get_system_height_offset) : NULL;
    g_fn_sysinfo_max_tex       = g_config.sysinfo_max_tex_size_offset   ? (int (*)(void *)) (base + g_config.sysinfo_max_tex_size_offset) : NULL;
    g_fn_sysinfo_supports_rt_fmt = g_config.sysinfo_supports_rt_fmt_offset ? (uint8_t (*)(int, void *)) (base + g_config.sysinfo_supports_rt_fmt_offset) : NULL;

    g_fn_camera_get_main       = g_config.camera_get_main_offset        ? (void *(*)(void *)) (base + g_config.camera_get_main_offset) : NULL;
    g_fn_cam_get_target_tex    = g_config.camera_get_target_tex_offset  ? (void *(*)(void *, void *)) (base + g_config.camera_get_target_tex_offset) : NULL;
    g_fn_cam_set_target_tex    = g_config.camera_set_target_tex_offset  ? (void (*)(void *, void *, void *)) (base + g_config.camera_set_target_tex_offset) : NULL;
    g_fn_cam_get_depth         = g_config.camera_get_depth_offset       ? (float (*)(void *, void *)) (base + g_config.camera_get_depth_offset) : NULL;
    g_fn_cam_set_depth         = g_config.camera_set_depth_offset       ? (void (*)(void *, float, void *)) (base + g_config.camera_set_depth_offset) : NULL;
    g_fn_cam_set_culling_mask  = g_config.camera_set_culling_mask_offset ? (void (*)(void *, int, void *)) (base + g_config.camera_set_culling_mask_offset) : NULL;
    g_fn_cam_get_clear_flags   = g_config.camera_get_clear_flags_offset ? (int (*)(void *, void *)) (base + g_config.camera_get_clear_flags_offset) : NULL;
    g_fn_cam_set_clear_flags   = g_config.camera_set_clear_flags_offset ? (void (*)(void *, int, void *)) (base + g_config.camera_set_clear_flags_offset) : NULL;
    g_fn_cam_get_all_count     = g_config.camera_get_all_count_offset   ? (int (*)(void *)) (base + g_config.camera_get_all_count_offset) : NULL;
    g_fn_cam_get_all_cameras   = g_config.camera_get_all_cameras_offset ? (void *(*)(void *)) (base + g_config.camera_get_all_cameras_offset) : NULL;
    g_fn_cam_set_bg_color      = g_config.camera_set_bg_color_offset    ? (void (*)(void *, float, float, float, float, void *)) (base + g_config.camera_set_bg_color_offset) : NULL;
    g_fn_cam_set_occlusion     = g_config.camera_set_occlusion_offset   ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_occlusion_offset) : NULL;
    g_fn_cam_get_allow_hdr     = g_config.camera_get_allow_hdr_offset   ? (uint8_t (*)(void *, void *)) (base + g_config.camera_get_allow_hdr_offset) : NULL;
    g_fn_cam_set_allow_hdr     = g_config.camera_set_allow_hdr_offset   ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_allow_hdr_offset) : NULL;
    g_fn_cam_set_allow_msaa    = g_config.camera_set_allow_msaa_offset  ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_allow_msaa_offset) : NULL;
    g_fn_cam_add_cmdbuf        = g_config.camera_add_cmdbuf_offset      ? (void (*)(void *, int, void *, void *)) (base + g_config.camera_add_cmdbuf_offset) : NULL;
    g_fn_cam_remove_cmdbuf     = g_config.camera_remove_cmdbuf_offset   ? (void (*)(void *, int, void *, void *)) (base + g_config.camera_remove_cmdbuf_offset) : NULL;

    g_fn_go_ctor_name          = g_config.go_ctor_name_offset           ? (void (*)(void *, void *, void *)) (base + g_config.go_ctor_name_offset) : NULL;
    g_fn_go_add_comp           = g_config.go_add_component_type_offset  ? (void *(*)(void *, void *, void *)) (base + g_config.go_add_component_type_offset) : NULL;
    g_fn_beh_set_enabled       = g_config.behaviour_set_enabled_offset  ? (void (*)(void *, uint8_t, void *)) (base + g_config.behaviour_set_enabled_offset) : NULL;
    g_fn_beh_is_active_enabled = g_config.behaviour_is_active_enabled_offset ? (uint8_t (*)(void *, void *)) (base + g_config.behaviour_is_active_enabled_offset) : NULL;
    g_fn_obj_destroy           = g_config.object_destroy_offset         ? (void (*)(void *, void *)) (base + g_config.object_destroy_offset) : NULL;
    g_fn_obj_dont_destroy      = g_config.object_dont_destroy_offset    ? (void (*)(void *, void *)) (base + g_config.object_dont_destroy_offset) : NULL;

    g_fn_rt_ctor_5             = g_config.rt_ctor_5_offset              ? (void (*)(void *, int, int, int, int, int, void *)) (base + g_config.rt_ctor_5_offset) : NULL;
    g_fn_rt_create             = g_config.rt_create_offset              ? (uint8_t (*)(void *, void *)) (base + g_config.rt_create_offset) : NULL;
    g_fn_rt_is_created         = g_config.rt_is_created_offset          ? (uint8_t (*)(void *, void *)) (base + g_config.rt_is_created_offset) : NULL;
    g_fn_rt_release            = g_config.rt_release_offset             ? (void (*)(void *, void *)) (base + g_config.rt_release_offset) : NULL;
    g_fn_rt_set_aa             = g_config.rt_set_aa_offset              ? (void (*)(void *, int, void *)) (base + g_config.rt_set_aa_offset) : NULL;
    g_fn_rt_set_use_mipmap     = g_config.rt_set_use_mipmap_offset      ? (void (*)(void *, uint8_t, void *)) (base + g_config.rt_set_use_mipmap_offset) : NULL;
    g_fn_rt_set_auto_mips      = g_config.rt_set_auto_mips_offset       ? (void (*)(void *, uint8_t, void *)) (base + g_config.rt_set_auto_mips_offset) : NULL;
    g_fn_tex_set_filter        = g_config.texture_set_filter_mode_offset ? (void (*)(void *, int, void *)) (base + g_config.texture_set_filter_mode_offset) : NULL;
    g_fn_tex_set_wrap          = g_config.texture_set_wrap_mode_offset  ? (void (*)(void *, int, void *)) (base + g_config.texture_set_wrap_mode_offset) : NULL;

    g_fn_cmdbuf_ctor           = g_config.cmdbuf_ctor_offset            ? (void (*)(void *, void *)) (base + g_config.cmdbuf_ctor_offset) : NULL;
    g_fn_cmdbuf_blit_rti       = g_config.cmdbuf_blit_rti_offset        ? (void (*)(void *, const unity_rti_t *, const unity_rti_t *, void *)) (base + g_config.cmdbuf_blit_rti_offset) : NULL;
    g_fn_cmdbuf_release        = g_config.cmdbuf_release_offset         ? (void (*)(void *, void *)) (base + g_config.cmdbuf_release_offset) : NULL;
    g_fn_rti_ctor_builtin      = g_config.rti_ctor_builtin_offset       ? (void (*)(unity_rti_t *, int, void *)) (base + g_config.rti_ctor_builtin_offset) : NULL;
    g_fn_rti_ctor_tex          = g_config.rti_ctor_tex_offset           ? (void (*)(unity_rti_t *, void *, void *)) (base + g_config.rti_ctor_tex_offset) : NULL;

    g_il2cpp_domain_get            = (il2cpp_domain_get_t) find_il2cpp_export(base, "il2cpp_domain_get");
    g_il2cpp_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export(base, "il2cpp_domain_get_assemblies");
    g_il2cpp_assembly_get_image    = (il2cpp_assembly_get_image_t) find_il2cpp_export(base, "il2cpp_assembly_get_image");
    g_il2cpp_class_from_name       = (il2cpp_class_from_name_t) find_il2cpp_export(base, "il2cpp_class_from_name");
    g_il2cpp_class_get_type        = (il2cpp_class_get_type_t) find_il2cpp_export(base, "il2cpp_class_get_type");
    g_il2cpp_type_get_object       = (il2cpp_type_get_object_t) find_il2cpp_export(base, "il2cpp_type_get_object");
    g_il2cpp_string_new            = (il2cpp_string_new_t) find_il2cpp_export(base, "il2cpp_string_new");
    g_il2cpp_object_new            = (il2cpp_object_new_t) find_il2cpp_export(base, "il2cpp_object_new");
    g_il2cpp_gchandle_new          = (il2cpp_gchandle_new_t) find_il2cpp_export(base, "il2cpp_gchandle_new");
    g_il2cpp_gchandle_free         = (il2cpp_gchandle_free_t) find_il2cpp_export(base, "il2cpp_gchandle_free");

    if (g_config.apply_chosen_resolution_offset != 0) {
        uintptr_t t_res = base + g_config.apply_chosen_resolution_offset;
        g_apply_chosen_res_stub = shadowhook_hook_sym_addr(
                (void *) t_res, (void *) proxy_apply_chosen_resolution, (void **) &g_apply_chosen_res_orig);
        if (g_apply_chosen_res_stub != NULL) {
            crash_hook_register("GlobalVariables.applyChosenResolution", (void *) t_res);
        }
    }

    atomic_store_explicit(&g_hooks_installed, true, memory_order_release);
    LOGI("res_hook: installed (resPct=%d%%, applyChosenHook=%d)",
         pct, g_apply_chosen_res_stub != NULL ? 1 : 0);
    return true;
}

void res_set_override_pct(int pct) {
    int clean = sanitize_res_pct(pct);
    int prev = atomic_exchange_explicit(&g_res_override_pct, clean, memory_order_acq_rel);
    if (prev != clean) {
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        LOGI("res_hook: resolution override changed %d%% -> %d%% (queued for UnityMain)", prev, clean);
    }
}

int res_get_override_pct(void) {
    return atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
}

void res_on_unity_main_tick(void) {
    if (!atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) return;

    sync_resolution_override_on_unity_main();

    int res_pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    void *cam = g_fn_camera_get_main ? g_fn_camera_get_main(NULL) : NULL;
    if (is_unity_obj_alive(cam)) {
        sync_super_res_on_camera(cam, res_pct);
    } else if (res_pct <= 100 && g_ssaa_rt_ref.ptr != NULL) {
        teardown_super_res_on_unity_main("no_cam");
    } else if (g_present_cam_enabled) {
        set_present_cam_enabled(false);
    }

    if (g_fn_screen_get_width && g_fn_screen_get_height) {
        atomic_store_explicit(&g_diag_screen_w, g_fn_screen_get_width(NULL), memory_order_relaxed);
        atomic_store_explicit(&g_diag_screen_h, g_fn_screen_get_height(NULL), memory_order_relaxed);
    }
    atomic_store_explicit(&g_diag_native_w, g_native_w, memory_order_relaxed);
    atomic_store_explicit(&g_diag_native_h, g_native_h, memory_order_relaxed);
    atomic_store_explicit(&g_diag_ssaa_w, g_ssaa_rt_w, memory_order_relaxed);
    atomic_store_explicit(&g_diag_ssaa_h, g_ssaa_rt_h, memory_order_relaxed);
}

void res_get_diag_status(char *buf, size_t buf_size) {
    if (buf == NULL || buf_size == 0) return;
    snprintf(buf, buf_size,
             "resPct=%d%% screen=%dx%d native=%dx%d superRT=%dx%d",
             atomic_load_explicit(&g_res_override_pct, memory_order_acquire),
             atomic_load_explicit(&g_diag_screen_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_screen_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_native_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_native_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ssaa_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ssaa_h, memory_order_relaxed));
}
