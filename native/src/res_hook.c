// 渲染分辨率覆盖（50%..200%）+ 照相模式输出分辨率对齐 & 去除右上角 Logo：
//   - 0%（不修改）：完全透传游戏原生分辨率（支持切回无损恢复）。
//   - 50%..100%：直接通过 Screen.SetResolution 覆写原生 Backbuffer 分辨率（突破游戏 80% 上限），
//     照相模式快门开/关均直接读 Backbuffer，输出分辨率天然与覆盖设置一致。
//   - 101%..200%：Backbuffer 锁定 100% 原生，主相机及活跃叠加相机渲染到持久化超采 superResRT
//     （优先 32-bit RGB111110Float HDR / ARGB32），再由 PresentCamera（Clear Nothing）下采样呈现；
//     照相模式快门关（ScreenCapture.CaptureScreenshotAsTexture）与快门开（CaptureMotionBlurScreenshot +
//     ScreenCapture.CaptureScreenshotIntoRenderTexture）均在 >100% 时直取 superResRT 并以同等超采分辨率
//     经 GPU 硬件 Linear→sRGB 转换出图（未开启「去除照相模式的 Logo」时按屏幕比例精准合成右上角 Logo）。
//   - 去除照相模式的 Logo：同步控制 ReplayUIHandling.gameLogo (SafePanelReplay/Watermark) 显隐，支持运行时热切。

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

// Unity 2022.3.62f3 & 游戏 8.1.0 (200155) 实证对象与字段偏移
#define OFF_UNITY_CACHED_PTR           0x10 // UnityEngine.Object.m_CachedPtr
#define OFF_ARRAY_LENGTH               0x18 // Il2CppArray.max_length
#define OFF_ARRAY_DATA                 0x20 // Il2CppArray elements start
#define OFF_REPLAY_UI_GAME_LOGO        0x58 // ReplayUIHandling.gameLogo (Watermark)
#define OFF_UI_GRAPHIC_COLOR           0x28 // UnityEngine.UI.Graphic.m_Color (RGBA floats)

// ReplayUIHandling.<CaptureMotionBlurScreenshot>d__43 字段偏移（8.1.0 dump.cs 实证）
#define OFF_MB_STATE                   0x10 // int32_t <>1__state
#define OFF_MB_THIS                    0x28 // ReplayUIHandling* <>4__this
#define OFF_MB_PHOTO_CAM               0x48 // Camera* <photoCam>5__6
#define OFF_MB_WIDTH                   0x60 // int32_t <width>5__9
#define OFF_MB_HEIGHT                  0x64 // int32_t <height>5__10
#define OFF_MB_ACCUMULATION            0x70 // RenderTexture* <accumulation>5__12
#define OFF_MB_TEMP_SCENE              0x78 // RenderTexture* <tempScene>5__13
#define OFF_MB_RT1                     0x80 // RenderTexture* <rt1>5__14
#define OFF_MB_RT2                     0x88 // RenderTexture* <rt2>5__15
#define OFF_MB_TEMP_ACCUM              0x90 // RenderTexture* <tempAccum>5__16

// Unity 枚举常量（8.1.0 dump.cs 实证）
#define UNITY_CAMERA_CLEAR_DEPTH        3
#define UNITY_CAMERA_CLEAR_NOTHING      4
#define UNITY_CAMERA_EVENT_AFTER_ALL   20
#define UNITY_BUILTIN_RT_CAMERA_TARGET  2
#define UNITY_RT_FORMAT_ARGB32          0
#define UNITY_RT_FORMAT_ARGBHALF        2
#define UNITY_RT_FORMAT_DEFAULT_HDR     9
#define UNITY_RT_FORMAT_ARGBFLOAT      11
#define UNITY_RT_FORMAT_RGB111110FLOAT 22
#define UNITY_RT_READWRITE_DEFAULT      0
#define UNITY_RT_READWRITE_LINEAR       1
#define UNITY_RT_READWRITE_SRGB         2
#define UNITY_TEX_FORMAT_RGBA32         4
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

typedef struct {
    float x;
    float y;
} unity_vec2_t;

typedef struct {
    float x;
    float y;
    float z;
} unity_vec3_t;

typedef struct {
    float x;
    float y;
    float w;
    float h;
} unity_rect_t;

typedef struct {
    float r;
    float g;
    float b;
    float a;
} unity_color_t;

// ── IL2CPP 最小反射导出 + GCHandle 防 Boehm GC 回收 ───────────────────────────

typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef const void *(*il2cpp_class_get_type_t)(void *klass);
typedef void *(*il2cpp_type_get_object_t)(const void *type);
typedef void *(*il2cpp_string_new_t)(const char *str);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef void *(*il2cpp_array_new_t)(void *element_klass, uintptr_t length);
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
static il2cpp_array_new_t             g_il2cpp_array_new = NULL;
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
static atomic_bool g_hide_photo_logo = false;
static atomic_bool g_force_scene_rt = false;

// Hooks
typedef void (*apply_chosen_res_fn_t)(int chosen_res, void *mi);
static apply_chosen_res_fn_t g_apply_chosen_res_orig = NULL;
static void *g_apply_chosen_res_stub = NULL;

typedef void (*replay_ui_void_fn_t)(void *self, void *mi);
static replay_ui_void_fn_t g_replay_ui_start_orig = NULL;
static void *g_replay_ui_start_stub = NULL;
static replay_ui_void_fn_t g_replay_ui_take_pic_orig = NULL;
static void *g_replay_ui_take_pic_stub = NULL;

typedef uint8_t (*mb_movenext_fn_t)(void *self, void *mi);
static mb_movenext_fn_t g_mb_movenext_orig = NULL;
static void *g_mb_movenext_stub = NULL;

typedef void *(*capture_as_tex_fn_t)(void *mi);
static capture_as_tex_fn_t g_capture_as_tex_orig = NULL;
static void *g_capture_as_tex_stub = NULL;

typedef void (*capture_into_rt_fn_t)(void *rt, void *mi);
static capture_into_rt_fn_t g_capture_into_rt_orig = NULL;
static void *g_capture_into_rt_stub = NULL;

typedef void (*cam_set_target_tex_fn_t)(void *cam, void *rt, void *mi);
static cam_set_target_tex_fn_t g_cam_set_target_tex_orig = NULL;
static void *g_cam_set_target_tex_stub = NULL;

typedef void (*ng_save_tex_fn_t)(void *image, void *album, void *filename, void *callback, void *mi);
static ng_save_tex_fn_t g_ng_save_tex_orig = NULL;
static void *g_ng_save_tex_stub = NULL;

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
static void    (*g_fn_go_set_active)(void *go, uint8_t active, void *mi) = NULL;
static uint8_t (*g_fn_go_get_active_self)(void *go, void *mi) = NULL;
static uint8_t (*g_fn_go_get_active_in_hier)(void *go, void *mi) = NULL;
static void   *(*g_fn_go_get_transform)(void *go, void *mi) = NULL;
static void   *(*g_fn_go_get_comp_type)(void *go, void *type, void *mi) = NULL;
static void    (*g_fn_beh_set_enabled)(void *beh, uint8_t en, void *mi) = NULL;
static uint8_t (*g_fn_beh_is_active_enabled)(void *beh, void *mi) = NULL;
static void    (*g_fn_obj_destroy)(void *obj, void *mi) = NULL;
static void    (*g_fn_obj_dont_destroy)(void *obj, void *mi) = NULL;

static void    (*g_fn_rt_ctor_5)(void *rt, int w, int h, int depth, int fmt, int rw, void *mi) = NULL;
static uint8_t (*g_fn_rt_create)(void *rt, void *mi) = NULL;
static uint8_t (*g_fn_rt_is_created)(void *rt, void *mi) = NULL;
static void    (*g_fn_rt_release)(void *rt, void *mi) = NULL;
static void   *(*g_fn_rt_get_active)(void *mi) = NULL;
static void    (*g_fn_rt_set_active)(void *rt, void *mi) = NULL;
static void   *(*g_fn_rt_get_temp_5)(int w, int h, int depth, int fmt, int rw, void *mi) = NULL;
static void    (*g_fn_rt_release_temp)(void *rt, void *mi) = NULL;
static void    (*g_fn_rt_set_aa)(void *rt, int aa, void *mi) = NULL;
static void    (*g_fn_rt_set_use_mipmap)(void *rt, uint8_t v, void *mi) = NULL;
static void    (*g_fn_rt_set_auto_mips)(void *rt, uint8_t v, void *mi) = NULL;
static void    (*g_fn_tex_set_filter)(void *tex, int mode, void *mi) = NULL;
static void    (*g_fn_tex_set_wrap)(void *tex, int mode, void *mi) = NULL;

static void    (*g_fn_tex2d_ctor_4)(void *tex, int w, int h, int fmt, uint8_t mip_chain, void *mi) = NULL;
static void    (*g_fn_tex2d_read_pixels_4)(void *tex, unity_rect_t rect, int dest_x, int dest_y, uint8_t recalc_mips, void *mi) = NULL;
static void    (*g_fn_tex2d_apply_2)(void *tex, uint8_t update_mips, uint8_t make_non_readable, void *mi) = NULL;
static void   *(*g_fn_tex2d_get_writable_data)(void *tex, int frame, void *mi) = NULL;
static uint64_t (*g_fn_tex2d_get_raw_data_size)(void *tex, void *mi) = NULL;

static void    (*g_fn_graphics_blit_2)(void *src, void *dst, void *mi) = NULL;
static void    (*g_fn_graphics_exec_cmdbuf)(void *cmd, void *mi) = NULL;
static void    (*g_fn_cmdbuf_ctor)(void *cmd, void *mi) = NULL;
static void    (*g_fn_cmdbuf_clear)(void *cmd, void *mi) = NULL;
static void    (*g_fn_cmdbuf_blit_rti)(void *cmd, const unity_rti_t *src, const unity_rti_t *dst, void *mi) = NULL;
static void    (*g_fn_cmdbuf_blit_tex_inj)(void *cmd, void *src, const unity_rti_t *dst,
                                           void *mat, int pass,
                                           const unity_vec2_t *scale, const unity_vec2_t *offset,
                                           int src_depth_slice, int dst_depth_slice, void *mi) = NULL;
static void    (*g_fn_cmdbuf_release)(void *cmd, void *mi) = NULL;
static void    (*g_fn_rti_ctor_builtin)(unity_rti_t *rti, int builtin_type, void *mi) = NULL;
static void    (*g_fn_rti_ctor_tex)(unity_rti_t *rti, void *tex, void *mi) = NULL;

static void    (*g_fn_rect_get_world_corners)(void *rect_trans, void *vec3_arr, void *mi) = NULL;
static void   *(*g_fn_ui_image_get_sprite)(void *img, void *mi) = NULL;
static void   *(*g_fn_sprite_get_texture)(void *sprite, void *mi) = NULL;

// IL2CPP 反射缓存（仅 UnityMain）
static void *g_cls_go = NULL;
static void *g_cls_rt = NULL;
static void *g_cls_tex2d = NULL;
static void *g_cls_cmdbuf = NULL;
static void *g_cls_vec3 = NULL;
static void *g_type_camera = NULL;
static void *g_type_ui_image = NULL;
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
static managed_ref_t g_photo_source_rt_ref = {0};
static float         g_present_cam_depth = -999.0f;
static bool          g_present_cam_enabled = false;

// 照相模式状态（仅 UnityMain）
static managed_ref_t g_replay_ui_ref = {0};
static managed_ref_t g_photo_flip_cmd_ref = {0};
static managed_ref_t g_vec3_corners_ref = {0};
static managed_ref_t g_mb_photo_cam_ref = {0};
static managed_ref_t g_mb_gpu_tex_ref = {0};
static void         *g_in_mb_movenext = NULL;
static bool          g_mb_upgraded = false;
static int           g_mb_capture_w = 0;
static int           g_mb_capture_h = 0;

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
    g_cls_go        = find_class_by_name("UnityEngine", "GameObject");
    g_cls_rt        = find_class_by_name("UnityEngine", "RenderTexture");
    g_cls_tex2d     = find_class_by_name("UnityEngine", "Texture2D");
    g_cls_cmdbuf    = find_class_by_name("UnityEngine.Rendering", "CommandBuffer");
    g_cls_vec3      = find_class_by_name("UnityEngine", "Vector3");
    g_type_camera   = class_to_system_type(find_class_by_name("UnityEngine", "Camera"));
    g_type_ui_image = class_to_system_type(find_class_by_name("UnityEngine.UI", "Image"));
}

static inline void call_cam_set_target_tex(void *cam, void *rt) {
    if (g_cam_set_target_tex_orig != NULL) {
        g_cam_set_target_tex_orig(cam, rt, NULL);
    } else if (g_fn_cam_set_target_tex != NULL) {
        g_fn_cam_set_target_tex(cam, rt, NULL);
    }
}

static bool compute_super_res_size(int res_pct, int *out_w, int *out_h) {
    if (!g_fn_screen_get_width || !g_fn_screen_get_height) return false;
    int sw = g_fn_screen_get_width(NULL);
    int sh = g_fn_screen_get_height(NULL);
    if (sw < 64 || sh < 64) return false;

    float scale = (res_pct > 100) ? ((float) res_pct / 100.0f) : 1.0f;
    if (scale > 2.0f) scale = 2.0f;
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
    if (tw < 64 || th < 64) return false;
    *out_w = tw;
    *out_h = th;
    return true;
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
        if (ocam != NULL) {
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(ocam, NULL) == rt_alive) {
                call_cam_set_target_tex(ocam, NULL);
            }
        }
        managed_ref_clear(&g_ssaa_overlay_cam_refs[i]);
    }
}

static void teardown_super_res_on_unity_main(const char *reason) {
    void *bound_cam = managed_ref_get_alive(&g_ssaa_bound_cam_ref);
    void *rt_alive  = managed_ref_get_alive(&g_ssaa_rt_ref);
    unbind_all_overlay_cams(rt_alive);
    if (bound_cam != NULL) {
        if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(bound_cam, NULL) == rt_alive) {
            call_cam_set_target_tex(bound_cam, NULL);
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
        managed_ref_clear(&g_photo_source_rt_ref);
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
    call_cam_set_target_tex(pcam, NULL);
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
    float main_depth = g_fn_cam_get_depth ? g_fn_cam_get_depth(main_cam, NULL) : 0.0f;
    float max_depth = main_depth;
    bool standalone_taa = atomic_load_explicit(&g_force_scene_rt, memory_order_acquire);

    // ⚠️ 独立 DirectTAA（standaloneTAA）路径下，aa_hook 在 main_cam 的 BeforeImageEffects
    // 就把 superResRT 做完 TAA 写进 hist_write，并令 PresentCamera 将 hist_write Blit 至屏幕；
    // 若把车手选择界面等叠加相机（depth=0.0, clear=Nothing）绑进 superResRT，它画在 main_cam
    // 之后的 superResRT 上永远不会被 PresentCamera 呈现（导致选择车手界面车手彻底消失）。
    // 解决：standaloneTAA 时解绑叠加相机让其直绘屏幕，并将 PresentCamera 夹在 main_cam 与
    // 叠加相机之间（如 -1.0 -> Present(-0.5) -> DriverCam(0.0)），既不丢车手也不污染 TAA 历史。
    if (standalone_taa) {
        for (int i = 0; i < RES_MAX_OVERLAY_CAMS; i++) {
            void *ocam = managed_ref_get_alive(&g_ssaa_overlay_cam_refs[i]);
            if (ocam == NULL) continue;
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(ocam, NULL) == cur_rt) {
                call_cam_set_target_tex(ocam, NULL);
                LOGI("res_hook: unbound overlay cam=%p from superResRT for standaloneTAA", ocam);
            }
            managed_ref_clear(&g_ssaa_overlay_cam_refs[i]);
        }

        float min_overlay_depth = 1e9f;
        bool found_overlay = false;
        int all_cnt = g_fn_cam_get_all_count ? g_fn_cam_get_all_count(NULL) : 0;
        if (all_cnt > 2 && g_fn_cam_get_all_cameras && g_fn_cam_get_clear_flags) {
            void *arr = g_fn_cam_get_all_cameras(NULL);
            if (arr != NULL) {
                uint32_t len = *(uint32_t *) ((uintptr_t) arr + OFF_ARRAY_LENGTH);
                void **elems = (void **) ((uintptr_t) arr + OFF_ARRAY_DATA);
                for (uint32_t i = 0; i < len; i++) {
                    void *c = elems[i];
                    if (!is_unity_obj_alive(c) || c == main_cam || c == pcam) continue;
                    int cf = g_fn_cam_get_clear_flags(c, NULL);
                    if (cf != UNITY_CAMERA_CLEAR_DEPTH && cf != UNITY_CAMERA_CLEAR_NOTHING) continue;
                    void *tt = g_fn_cam_get_target_tex ? g_fn_cam_get_target_tex(c, NULL) : NULL;
                    if (tt == cur_rt) {
                        call_cam_set_target_tex(c, NULL);
                        tt = NULL;
                    }
                    if (tt != NULL) continue;
                    float d = g_fn_cam_get_depth ? g_fn_cam_get_depth(c, NULL) : 0.0f;
                    if (d > main_depth && d < min_overlay_depth) {
                        min_overlay_depth = d;
                        found_overlay = true;
                    }
                }
            }
        }

        float want_present_depth = found_overlay
            ? (main_depth + (min_overlay_depth - main_depth) * 0.5f)
            : (main_depth + 0.5f);
        if (pcam != NULL && g_fn_cam_set_depth && fabsf(g_present_cam_depth - want_present_depth) > 0.01f) {
            g_fn_cam_set_depth(pcam, want_present_depth, NULL);
            g_present_cam_depth = want_present_depth;
        }
        return;
    }

    bool has_bound_overlay = false;
    for (int i = 0; i < RES_MAX_OVERLAY_CAMS; i++) {
        void *ocam = managed_ref_get_alive(&g_ssaa_overlay_cam_refs[i]);
        if (ocam == NULL) continue;
        bool active = !g_fn_beh_is_active_enabled || (g_fn_beh_is_active_enabled(ocam, NULL) != 0);
        if (!active) {
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(ocam, NULL) == cur_rt) {
                call_cam_set_target_tex(ocam, NULL);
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
                    call_cam_set_target_tex(c, cur_rt);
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
    bool force_rt = atomic_load_explicit(&g_force_scene_rt, memory_order_acquire);
    if (res_pct <= 100 && !force_rt) {
        if (g_ssaa_rt_ref.ptr != NULL || g_ssaa_bound_cam_ref.ptr != NULL) {
            teardown_super_res_on_unity_main("under_100");
        }
        return;
    }

    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    if (!is_unity_obj_alive(cam) || cam == pcam) {
        set_present_cam_enabled(false);
        return;
    }
    if (!g_fn_rt_ctor_5 || !g_fn_rt_create ||
        !g_fn_cmdbuf_ctor || !g_fn_cmdbuf_blit_rti || !g_fn_rti_ctor_builtin || !g_fn_rti_ctor_tex ||
        !g_fn_cam_add_cmdbuf || !g_il2cpp_object_new) {
        return;
    }

    int tw = 0, th = 0;
    if (!compute_super_res_size(res_pct, &tw, &th)) return;
    int sw = g_fn_screen_get_width(NULL);
    int sh = g_fn_screen_get_height(NULL);
    float scale = (res_pct > 100) ? ((float) res_pct / 100.0f) : 1.0f;
    if (scale > 2.0f) scale = 2.0f;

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
                call_cam_set_target_tex(prev_bound, NULL);
            }
        }
        if (g_fn_cam_set_allow_msaa) g_fn_cam_set_allow_msaa(cam, 0, NULL);
        call_cam_set_target_tex(cam, cur_rt);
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
            call_cam_set_target_tex(cam, cur_rt);
        }
        set_present_cam_enabled(true);
    }

    sync_overlay_cameras(cam, pcam, cur_rt,
                         fmt == UNITY_RT_FORMAT_RGB111110FLOAT || fmt == UNITY_RT_FORMAT_DEFAULT_HDR);
}

// ── 照相模式：右上角 Logo 显隐同步 + >100% 超清出图 & Watermark 精准合成 ───────

static void sync_photo_logo_visibility_on_unity_main(void *ruh_override) {
    if (!g_fn_go_set_active) return;
    void *ruh = ruh_override != NULL ? ruh_override : managed_ref_get_alive(&g_replay_ui_ref);
    if (!is_unity_obj_alive(ruh)) return;

    void *logo_go = *(void **) ((uintptr_t) ruh + OFF_REPLAY_UI_GAME_LOGO);
    if (!is_unity_obj_alive(logo_go)) return;

    bool hide = atomic_load_explicit(&g_hide_photo_logo, memory_order_acquire);
    uint8_t want_active = hide ? 0 : 1;
    if (g_fn_go_get_active_self) {
        uint8_t cur_active = g_fn_go_get_active_self(logo_go, NULL) ? 1 : 0;
        if (cur_active == want_active) return;
    }
    g_fn_go_set_active(logo_go, want_active, NULL);
    LOGI("res_hook: photo logo visibility -> %d (hide=%d)", (int) want_active, hide ? 1 : 0);
}

// 未开启「去除照相模式的 Logo」且 >100% 直读超采 RT 时，将 SafePanelReplay/Watermark 按屏幕
// 真实安全区坐标（RectTransform.GetWorldCorners）与 Image.color 透明度精准合成到输出 Texture2D。
static bool composite_photo_logo_onto_tex2d(void *out_tex, int tw, int th) {
    if (atomic_load_explicit(&g_hide_photo_logo, memory_order_acquire)) return false;
    if (!out_tex || tw < 64 || th < 64) return false;
    if (!g_fn_screen_get_width || !g_fn_screen_get_height ||
        !g_fn_go_get_active_in_hier || !g_fn_go_get_transform || !g_fn_go_get_comp_type ||
        !g_fn_rect_get_world_corners || !g_fn_ui_image_get_sprite || !g_fn_sprite_get_texture ||
        !g_fn_rt_get_temp_5 || !g_fn_rt_release_temp || !g_fn_rt_get_active || !g_fn_rt_set_active ||
        !g_fn_graphics_blit_2 || !g_fn_tex2d_ctor_4 || !g_fn_tex2d_read_pixels_4 ||
        !g_fn_tex2d_get_writable_data || !g_fn_tex2d_get_raw_data_size ||
        !g_il2cpp_object_new || !g_il2cpp_array_new) {
        return false;
    }

    void *ruh = managed_ref_get_alive(&g_replay_ui_ref);
    if (!is_unity_obj_alive(ruh)) return false;
    void *logo_go = *(void **) ((uintptr_t) ruh + OFF_REPLAY_UI_GAME_LOGO);
    if (!is_unity_obj_alive(logo_go)) return false;
    if (!g_fn_go_get_active_in_hier(logo_go, NULL)) return false;

    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_tex2d || !g_cls_vec3 || !g_type_ui_image) return false;

    void *rect_trans = g_fn_go_get_transform(logo_go, NULL);
    void *ui_img = g_fn_go_get_comp_type(logo_go, g_type_ui_image, NULL);
    if (!is_unity_obj_alive(rect_trans) || !is_unity_obj_alive(ui_img)) return false;

    void *sprite = g_fn_ui_image_get_sprite(ui_img, NULL);
    if (!is_unity_obj_alive(sprite)) return false;
    void *logo_tex = g_fn_sprite_get_texture(sprite, NULL);
    if (!is_unity_obj_alive(logo_tex)) return false;

    unity_color_t col = *(unity_color_t *) ((uintptr_t) ui_img + OFF_UI_GRAPHIC_COLOR);
    if (col.a <= 0.001f) return false;

    if (g_vec3_corners_ref.ptr == NULL) {
        void *arr = g_il2cpp_array_new(g_cls_vec3, 4);
        if (!arr) return false;
        managed_ref_set(&g_vec3_corners_ref, arr);
    }
    g_fn_rect_get_world_corners(rect_trans, g_vec3_corners_ref.ptr, NULL);
    const unity_vec3_t *corners = (const unity_vec3_t *) ((uintptr_t) g_vec3_corners_ref.ptr + OFF_ARRAY_DATA);

    int sw = g_fn_screen_get_width(NULL);
    int sh = g_fn_screen_get_height(NULL);
    if (sw < 64 || sh < 64) return false;

    float min_x = corners[0].x, max_x = corners[0].x;
    float min_y = corners[0].y, max_y = corners[0].y;
    for (int i = 1; i < 4; i++) {
        if (corners[i].x < min_x) min_x = corners[i].x;
        if (corners[i].x > max_x) max_x = corners[i].x;
        if (corners[i].y < min_y) min_y = corners[i].y;
        if (corners[i].y > max_y) max_y = corners[i].y;
    }
    int dx0 = (int) lroundf(min_x / (float) sw * (float) tw);
    int dx1 = (int) lroundf(max_x / (float) sw * (float) tw);
    int dy0 = (int) lroundf(min_y / (float) sh * (float) th);
    int dy1 = (int) lroundf(max_y / (float) sh * (float) th);
    if (dx0 < 0) dx0 = 0;
    if (dy0 < 0) dy0 = 0;
    if (dx1 > tw) dx1 = tw;
    if (dy1 > th) dy1 = th;
    int lw = dx1 - dx0;
    int lh = dy1 - dy0;
    if (lw < 4 || lh < 4 || lw > tw || lh > th) return false;

    void *tmp_rt = g_fn_rt_get_temp_5(lw, lh, 0, UNITY_RT_FORMAT_ARGB32, UNITY_RT_READWRITE_SRGB, NULL);
    if (!is_unity_obj_alive(tmp_rt)) return false;

    void *prev_active = g_fn_rt_get_active(NULL);
    g_fn_graphics_blit_2(logo_tex, tmp_rt, NULL);
    g_fn_rt_set_active(tmp_rt, NULL);

    void *tmp_tex = g_il2cpp_object_new(g_cls_tex2d);
    bool blended = false;
    if (tmp_tex != NULL) {
        g_fn_tex2d_ctor_4(tmp_tex, lw, lh, UNITY_TEX_FORMAT_RGBA32, 0, NULL);
        if (is_unity_obj_alive(tmp_tex)) {
            unity_rect_t r = {0.0f, 0.0f, (float) lw, (float) lh};
            g_fn_tex2d_read_pixels_4(tmp_tex, r, 0, 0, 0, NULL);

            uint8_t *src = (uint8_t *) g_fn_tex2d_get_writable_data(tmp_tex, 0, NULL);
            uint64_t src_sz = g_fn_tex2d_get_raw_data_size(tmp_tex, NULL);
            uint8_t *dst = (uint8_t *) g_fn_tex2d_get_writable_data(out_tex, 0, NULL);
            uint64_t dst_sz = g_fn_tex2d_get_raw_data_size(out_tex, NULL);

            if (src != NULL && dst != NULL &&
                src_sz >= (uint64_t) lw * (uint64_t) lh * 4ULL &&
                dst_sz >= (uint64_t) tw * (uint64_t) th * 4ULL) {
                float cr = col.r < 0.0f ? 0.0f : (col.r > 1.0f ? 1.0f : col.r);
                float cg = col.g < 0.0f ? 0.0f : (col.g > 1.0f ? 1.0f : col.g);
                float cb = col.b < 0.0f ? 0.0f : (col.b > 1.0f ? 1.0f : col.b);
                float ca = col.a < 0.0f ? 0.0f : (col.a > 1.0f ? 1.0f : col.a);

                for (int y = 0; y < lh; y++) {
                    const uint8_t *srow = src + (size_t) y * (size_t) lw * 4;
                    uint8_t *drow = dst + ((size_t) (dy0 + y) * (size_t) tw + (size_t) dx0) * 4;
                    for (int x = 0; x < lw; x++) {
                        uint8_t a8 = srow[x * 4 + 3];
                        if (a8 == 0) continue;
                        float sa = ((float) a8 / 255.0f) * ca;
                        float inv = 1.0f - sa;
                        float sr = (float) srow[x * 4 + 0] * cr;
                        float sg = (float) srow[x * 4 + 1] * cg;
                        float sb = (float) srow[x * 4 + 2] * cb;
                        int nr = (int) (sr * sa + (float) drow[x * 4 + 0] * inv + 0.5f);
                        int ng = (int) (sg * sa + (float) drow[x * 4 + 1] * inv + 0.5f);
                        int nb = (int) (sb * sa + (float) drow[x * 4 + 2] * inv + 0.5f);
                        drow[x * 4 + 0] = (uint8_t) (nr > 255 ? 255 : nr);
                        drow[x * 4 + 1] = (uint8_t) (ng > 255 ? 255 : ng);
                        drow[x * 4 + 2] = (uint8_t) (nb > 255 ? 255 : nb);
                        drow[x * 4 + 3] = 255;
                    }
                }
                blended = true;
            }
            if (g_fn_obj_destroy) g_fn_obj_destroy(tmp_tex, NULL);
        }
    }

    g_fn_rt_set_active(prev_active, NULL);
    g_fn_rt_release_temp(tmp_rt, NULL);
    return blended;
}

// 将任意 RenderTexture（HDR Linear 或 sRGB）经 GPU 硬件 Linear→sRGB 转为 tw×th RGBA32 Texture2D。
static void *readback_rt_to_srgb_tex2d(void *src_rt, int tw, int th, bool *out_logo_composited) {
    if (out_logo_composited) *out_logo_composited = false;
    if (!is_unity_obj_alive(src_rt) || tw < 64 || th < 64) return NULL;
    if (!g_fn_rt_get_temp_5 || !g_fn_rt_release_temp || !g_fn_rt_get_active || !g_fn_rt_set_active ||
        !g_fn_graphics_blit_2 || !g_fn_tex2d_ctor_4 || !g_fn_tex2d_read_pixels_4 ||
        !g_il2cpp_object_new) {
        return NULL;
    }

    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_tex2d) return NULL;

    void *tmp_srgb = g_fn_rt_get_temp_5(tw, th, 0, UNITY_RT_FORMAT_ARGB32, UNITY_RT_READWRITE_SRGB, NULL);
    if (!is_unity_obj_alive(tmp_srgb)) return NULL;

    void *prev_active = g_fn_rt_get_active(NULL);
    g_fn_graphics_blit_2(src_rt, tmp_srgb, NULL);
    g_fn_rt_set_active(tmp_srgb, NULL);

    void *tex = g_il2cpp_object_new(g_cls_tex2d);
    bool ok = false;
    if (tex != NULL) {
        g_fn_tex2d_ctor_4(tex, tw, th, UNITY_TEX_FORMAT_RGBA32, 0, NULL);
        if (is_unity_obj_alive(tex)) {
            unity_rect_t rect = {0.0f, 0.0f, (float) tw, (float) th};
            g_fn_tex2d_read_pixels_4(tex, rect, 0, 0, 0, NULL);
            ok = true;
        }
    }

    g_fn_rt_set_active(prev_active, NULL);
    g_fn_rt_release_temp(tmp_srgb, NULL);

    if (!ok) {
        if (tex != NULL && is_unity_obj_alive(tex) && g_fn_obj_destroy) {
            g_fn_obj_destroy(tex, NULL);
        }
        return NULL;
    }

    bool logo_done = composite_photo_logo_onto_tex2d(tex, tw, th);
    if (out_logo_composited) *out_logo_composited = logo_done;

    if (g_fn_tex2d_apply_2) {
        g_fn_tex2d_apply_2(tex, 0, 0, NULL);
    }
    return tex;
}

static bool blit_flip_y_rt(void *src_rt, void *dst_rt) {
    if (!is_unity_obj_alive(src_rt) || !is_unity_obj_alive(dst_rt)) return false;
    if (!g_fn_cmdbuf_ctor || !g_fn_cmdbuf_clear || !g_fn_cmdbuf_blit_tex_inj ||
        !g_fn_graphics_exec_cmdbuf || !g_fn_rti_ctor_tex || !g_il2cpp_object_new) {
        return false;
    }
    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_cmdbuf) return false;

    if (g_photo_flip_cmd_ref.ptr == NULL) {
        void *cmd = g_il2cpp_object_new(g_cls_cmdbuf);
        if (!cmd) return false;
        g_fn_cmdbuf_ctor(cmd, NULL);
        managed_ref_set(&g_photo_flip_cmd_ref, cmd);
    }
    void *cmd = g_photo_flip_cmd_ref.ptr;
    g_fn_cmdbuf_clear(cmd, NULL);

    unity_rti_t dst_rti;
    memset(&dst_rti, 0, sizeof(dst_rti));
    g_fn_rti_ctor_tex(&dst_rti, dst_rt, NULL);
    unity_vec2_t scale  = {1.0f, -1.0f};
    unity_vec2_t offset = {0.0f,  1.0f};
    g_fn_cmdbuf_blit_tex_inj(cmd, src_rt, &dst_rti, NULL, -1, &scale, &offset, 0, 0, NULL);
    g_fn_graphics_exec_cmdbuf(cmd, NULL);
    return true;
}

static void upgrade_motion_blur_rts_on_state0(void *mb_self, int res_pct) {
    if (!mb_self || res_pct <= 100) return;
    if (!g_fn_rt_ctor_5 || !g_fn_rt_create || !g_fn_rt_release ||
        !g_fn_rt_get_temp_5 || !g_fn_rt_release_temp || !g_il2cpp_object_new) {
        return;
    }

    int tw = 0, th = 0;
    if (!compute_super_res_size(res_pct, &tw, &th)) return;

    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_rt) return;

    int rt_fmt = UNITY_RT_FORMAT_ARGBFLOAT;
    if (g_fn_sysinfo_supports_rt_fmt && g_fn_sysinfo_supports_rt_fmt(UNITY_RT_FORMAT_ARGBHALF, NULL)) {
        rt_fmt = UNITY_RT_FORMAT_ARGBHALF;
    }

    void *new_accum = g_il2cpp_object_new(g_cls_rt);
    void *new_temp_scene = g_il2cpp_object_new(g_cls_rt);
    if (!new_accum || !new_temp_scene) return;

    g_fn_rt_ctor_5(new_accum, tw, th, 0, rt_fmt, UNITY_RT_READWRITE_LINEAR, NULL);
    // tempScene 在原版流程中仅被用来借 descriptor 与末尾 Release()，1x1 占位可省一张全分辨率 RT 显存。
    g_fn_rt_ctor_5(new_temp_scene, 1, 1, 0, rt_fmt, UNITY_RT_READWRITE_LINEAR, NULL);
    if (!is_unity_obj_alive(new_accum) || !is_unity_obj_alive(new_temp_scene)) return;

    if (!g_fn_rt_create(new_accum, NULL) || !g_fn_rt_create(new_temp_scene, NULL)) {
        g_fn_rt_release(new_accum, NULL);
        g_fn_rt_release(new_temp_scene, NULL);
        if (g_fn_obj_destroy) {
            g_fn_obj_destroy(new_accum, NULL);
            g_fn_obj_destroy(new_temp_scene, NULL);
        }
        return;
    }

    void *new_rt1 = g_fn_rt_get_temp_5(tw, th, 0, rt_fmt, UNITY_RT_READWRITE_LINEAR, NULL);
    void *new_rt2 = g_fn_rt_get_temp_5(tw, th, 0, rt_fmt, UNITY_RT_READWRITE_LINEAR, NULL);
    void *new_tmp_accum = g_fn_rt_get_temp_5(tw, th, 0, rt_fmt, UNITY_RT_READWRITE_LINEAR, NULL);
    if (!is_unity_obj_alive(new_rt1) || !is_unity_obj_alive(new_rt2) || !is_unity_obj_alive(new_tmp_accum)) {
        if (is_unity_obj_alive(new_rt1)) g_fn_rt_release_temp(new_rt1, NULL);
        if (is_unity_obj_alive(new_rt2)) g_fn_rt_release_temp(new_rt2, NULL);
        if (is_unity_obj_alive(new_tmp_accum)) g_fn_rt_release_temp(new_tmp_accum, NULL);
        g_fn_rt_release(new_accum, NULL);
        g_fn_rt_release(new_temp_scene, NULL);
        if (g_fn_obj_destroy) {
            g_fn_obj_destroy(new_accum, NULL);
            g_fn_obj_destroy(new_temp_scene, NULL);
        }
        return;
    }

    int old_w = *(int32_t *) ((uintptr_t) mb_self + OFF_MB_WIDTH);
    int old_h = *(int32_t *) ((uintptr_t) mb_self + OFF_MB_HEIGHT);

    // 释放原版刚刚建好的 5 张 100% RT
    void *old_accum      = *(void **) ((uintptr_t) mb_self + OFF_MB_ACCUMULATION);
    void *old_temp_scene = *(void **) ((uintptr_t) mb_self + OFF_MB_TEMP_SCENE);
    void *old_rt1        = *(void **) ((uintptr_t) mb_self + OFF_MB_RT1);
    void *old_rt2        = *(void **) ((uintptr_t) mb_self + OFF_MB_RT2);
    void *old_tmp_accum  = *(void **) ((uintptr_t) mb_self + OFF_MB_TEMP_ACCUM);

    if (is_unity_obj_alive(old_rt1)) g_fn_rt_release_temp(old_rt1, NULL);
    if (is_unity_obj_alive(old_rt2)) g_fn_rt_release_temp(old_rt2, NULL);
    if (is_unity_obj_alive(old_tmp_accum)) g_fn_rt_release_temp(old_tmp_accum, NULL);
    if (is_unity_obj_alive(old_accum)) {
        g_fn_rt_release(old_accum, NULL);
        if (g_fn_obj_destroy) g_fn_obj_destroy(old_accum, NULL);
    }
    if (is_unity_obj_alive(old_temp_scene)) {
        g_fn_rt_release(old_temp_scene, NULL);
        if (g_fn_obj_destroy) g_fn_obj_destroy(old_temp_scene, NULL);
    }

    *(int32_t *) ((uintptr_t) mb_self + OFF_MB_WIDTH)       = tw;
    *(int32_t *) ((uintptr_t) mb_self + OFF_MB_HEIGHT)      = th;
    *(void **)   ((uintptr_t) mb_self + OFF_MB_ACCUMULATION) = new_accum;
    *(void **)   ((uintptr_t) mb_self + OFF_MB_TEMP_SCENE)   = new_temp_scene;
    *(void **)   ((uintptr_t) mb_self + OFF_MB_RT1)          = new_rt1;
    *(void **)   ((uintptr_t) mb_self + OFF_MB_RT2)          = new_rt2;
    *(void **)   ((uintptr_t) mb_self + OFF_MB_TEMP_ACCUM)   = new_tmp_accum;

    g_mb_upgraded = true;
    g_mb_capture_w = tw;
    g_mb_capture_h = th;

    void *photo_cam = *(void **) ((uintptr_t) mb_self + OFF_MB_PHOTO_CAM);
    if (is_unity_obj_alive(photo_cam)) {
        managed_ref_set(&g_mb_photo_cam_ref, photo_cam);
        sync_super_res_on_camera(photo_cam, res_pct);
    }
    LOGI("res_hook: photo(shutter=on) upgraded motion-blur RTs %dx%d -> %dx%d (fmt=%d)",
         old_w, old_h, tw, th, rt_fmt);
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

static void proxy_replay_ui_start(void *self, void *mi) {
    g_replay_ui_start_orig(self, mi);
    if (is_unity_obj_alive(self)) {
        managed_ref_set(&g_replay_ui_ref, self);
        sync_photo_logo_visibility_on_unity_main(self);
    }
}

static void proxy_replay_ui_take_picture(void *self, void *mi) {
    if (is_unity_obj_alive(self)) {
        managed_ref_set(&g_replay_ui_ref, self);
        sync_photo_logo_visibility_on_unity_main(self);
    }
    g_replay_ui_take_pic_orig(self, mi);
}

static void *get_photo_capture_source_rt(bool *out_is_taa) {
    void *taa_rt = managed_ref_get_alive(&g_photo_source_rt_ref);
    if (taa_rt != NULL) {
        if (out_is_taa) *out_is_taa = true;
        return taa_rt;
    }
    if (out_is_taa) *out_is_taa = false;
    return managed_ref_get_alive(&g_ssaa_rt_ref);
}

// 快门关闭静态拍照：>100% 时直接从最终呈现 RT（开启独立 DirectTAA 时取融合后的 hist_write，否则取 superResRT）转 sRGB Texture2D。
static void *proxy_capture_as_texture(void *mi) {
    int pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    if (pct > 100) {
        bool from_taa = false;
        void *cur_rt = get_photo_capture_source_rt(&from_taa);
        if (cur_rt != NULL && g_ssaa_rt_w >= 64 && g_ssaa_rt_h >= 64) {
            bool logo_composited = false;
            void *tex = readback_rt_to_srgb_tex2d(cur_rt, g_ssaa_rt_w, g_ssaa_rt_h, &logo_composited);
            if (tex != NULL) {
                LOGI("res_hook: photo(shutter=off) captured %s %dx%d (override=%d%%, logo=%d)",
                     from_taa ? "taaRT" : "superResRT",
                     g_ssaa_rt_w, g_ssaa_rt_h, pct, logo_composited ? 1 : 0);
                return tex;
            }
            LOGW("res_hook: photo(shutter=off) %s readback failed, falling back to Backbuffer",
                 from_taa ? "taaRT" : "superResRT");
        }
    }
    return g_capture_as_tex_orig(mi);
}

// 快门开启运动模糊每帧抓取：>100% 时将最终呈现 RT（独立 DirectTAA 时为 hist_write，否则为 superResRT）
// 做 Y-flip 拷入 rt2，抵消 Hidden/MotionBlur/Apply 中无条件执行的 uv.y = 1.0 - uv.y。
static void proxy_capture_into_rt(void *rt, void *mi) {
    int pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    if (pct > 100 && g_mb_upgraded) {
        bool from_taa = false;
        void *cur_rt = get_photo_capture_source_rt(&from_taa);
        if (cur_rt != NULL && is_unity_obj_alive(rt)) {
            if (blit_flip_y_rt(cur_rt, rt)) {
                return;
            }
            LOGW("res_hook: photo(shutter=on) %s flip-blit failed, falling back to Backbuffer",
                 from_taa ? "taaRT" : "superResRT");
        }
    }
    g_capture_into_rt_orig(rt, mi);
}

// 拦截 CaptureMotionBlurScreenshot 收尾处的 photoCam.targetTexture = null：
// 在游戏分配 RGBAFloat tex1 与执行千万次 GetPixel/powf/SetPixel 之前，直接用 GPU Blit
// 将 accumulation (tw×th, Linear) 转成 sRGB Texture2D 并把 self->width/height 置 1×1 跳过 CPU 循环。
static void proxy_cam_set_target_tex(void *cam, void *rt, void *mi) {
    if (g_in_mb_movenext != NULL && g_mb_upgraded && rt == NULL) {
        void *photo_cam = managed_ref_get_alive(&g_mb_photo_cam_ref);
        if (photo_cam != NULL && cam == photo_cam) {
            g_cam_set_target_tex_orig(cam, NULL, mi);
            if (managed_ref_get_alive(&g_ssaa_bound_cam_ref) == cam) {
                managed_ref_clear(&g_ssaa_bound_cam_ref);
            }
            void *accum = *(void **) ((uintptr_t) g_in_mb_movenext + OFF_MB_ACCUMULATION);
            if (is_unity_obj_alive(accum) && g_mb_capture_w >= 64 && g_mb_capture_h >= 64) {
                bool logo_composited = false;
                void *gpu_tex = readback_rt_to_srgb_tex2d(accum, g_mb_capture_w, g_mb_capture_h, &logo_composited);
                if (gpu_tex != NULL) {
                    if (g_mb_gpu_tex_ref.ptr != NULL) {
                        void *old = managed_ref_get_alive(&g_mb_gpu_tex_ref);
                        if (old && g_fn_obj_destroy) g_fn_obj_destroy(old, NULL);
                        managed_ref_clear(&g_mb_gpu_tex_ref);
                    }
                    managed_ref_set(&g_mb_gpu_tex_ref, gpu_tex);
                    *(int32_t *) ((uintptr_t) g_in_mb_movenext + OFF_MB_WIDTH) = 1;
                    *(int32_t *) ((uintptr_t) g_in_mb_movenext + OFF_MB_HEIGHT) = 1;
                    LOGI("res_hook: photo(shutter=on) finalized GPU sRGB %dx%d (logo=%d)",
                         g_mb_capture_w, g_mb_capture_h, logo_composited ? 1 : 0);
                }
            }
            return;
        }
    }
    g_cam_set_target_tex_orig(cam, rt, mi);
}

static void proxy_ng_save_tex(void *image, void *album, void *filename, void *callback, void *mi) {
    void *gpu_tex = managed_ref_get_alive(&g_mb_gpu_tex_ref);
    if (gpu_tex != NULL) {
        managed_ref_clear(&g_mb_gpu_tex_ref);
        g_ng_save_tex_orig(gpu_tex, album, filename, callback, mi);
        if (is_unity_obj_alive(gpu_tex) && g_fn_obj_destroy) {
            g_fn_obj_destroy(gpu_tex, NULL);
        }
        return;
    }
    g_ng_save_tex_orig(image, album, filename, callback, mi);
}

static uint8_t proxy_mb_movenext(void *self, void *mi) {
    int32_t prev_state = self ? *(int32_t *) ((uintptr_t) self + OFF_MB_STATE) : -1;
    if (self != NULL) {
        void *ruh = *(void **) ((uintptr_t) self + OFF_MB_THIS);
        if (is_unity_obj_alive(ruh)) {
            managed_ref_set(&g_replay_ui_ref, ruh);
        }
        if (prev_state == 0) {
            g_mb_upgraded = false;
            g_mb_capture_w = 0;
            g_mb_capture_h = 0;
            managed_ref_clear(&g_mb_photo_cam_ref);
        }
    }

    void *prev_in = g_in_mb_movenext;
    g_in_mb_movenext = self;
    uint8_t ret = g_mb_movenext_orig(self, mi);
    g_in_mb_movenext = prev_in;

    if (prev_state == 0 && ret != 0) {
        int pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
        if (pct > 100) {
            upgrade_motion_blur_rts_on_state0(self, pct);
        }
    } else if (ret == 0) {
        g_mb_upgraded = false;
        g_mb_capture_w = 0;
        g_mb_capture_h = 0;
        managed_ref_clear(&g_mb_photo_cam_ref);
        void *leftover = managed_ref_get_alive(&g_mb_gpu_tex_ref);
        if (leftover != NULL && g_fn_obj_destroy) {
            g_fn_obj_destroy(leftover, NULL);
        }
        managed_ref_clear(&g_mb_gpu_tex_ref);
    }
    return ret;
}

// ── 公共 API ─────────────────────────────────────────────────────────────────

bool res_install_hooks(const res_hook_config_t *config) {
    if (config != NULL) {
        g_config = *config;
    }
    int pct = sanitize_res_pct(g_config.initial_res_pct);
    atomic_store_explicit(&g_res_override_pct, pct, memory_order_release);
    atomic_store_explicit(&g_hide_photo_logo, g_config.initial_hide_logo, memory_order_release);

    if (atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) {
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        return true;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("res_hook: failed to locate libil2cpp.so base");
        return false;
    }

    g_fn_screen_get_width        = g_config.screen_get_width_offset           ? (int (*)(void *)) (base + g_config.screen_get_width_offset) : NULL;
    g_fn_screen_get_height       = g_config.screen_get_height_offset          ? (int (*)(void *)) (base + g_config.screen_get_height_offset) : NULL;
    g_fn_screen_set_res          = g_config.screen_set_resolution_offset      ? (void (*)(int, int, uint8_t, void *)) (base + g_config.screen_set_resolution_offset) : NULL;
    g_fn_display_get_main        = g_config.display_get_main_offset           ? (void *(*)(void *)) (base + g_config.display_get_main_offset) : NULL;
    g_fn_display_sys_w           = g_config.display_get_system_width_offset   ? (int (*)(void *, void *)) (base + g_config.display_get_system_width_offset) : NULL;
    g_fn_display_sys_h           = g_config.display_get_system_height_offset  ? (int (*)(void *, void *)) (base + g_config.display_get_system_height_offset) : NULL;
    g_fn_sysinfo_max_tex         = g_config.sysinfo_max_tex_size_offset       ? (int (*)(void *)) (base + g_config.sysinfo_max_tex_size_offset) : NULL;
    g_fn_sysinfo_supports_rt_fmt = g_config.sysinfo_supports_rt_fmt_offset    ? (uint8_t (*)(int, void *)) (base + g_config.sysinfo_supports_rt_fmt_offset) : NULL;

    g_fn_camera_get_main         = g_config.camera_get_main_offset            ? (void *(*)(void *)) (base + g_config.camera_get_main_offset) : NULL;
    g_fn_cam_get_target_tex      = g_config.camera_get_target_tex_offset      ? (void *(*)(void *, void *)) (base + g_config.camera_get_target_tex_offset) : NULL;
    g_fn_cam_set_target_tex      = g_config.camera_set_target_tex_offset      ? (void (*)(void *, void *, void *)) (base + g_config.camera_set_target_tex_offset) : NULL;
    g_fn_cam_get_depth           = g_config.camera_get_depth_offset           ? (float (*)(void *, void *)) (base + g_config.camera_get_depth_offset) : NULL;
    g_fn_cam_set_depth           = g_config.camera_set_depth_offset           ? (void (*)(void *, float, void *)) (base + g_config.camera_set_depth_offset) : NULL;
    g_fn_cam_set_culling_mask    = g_config.camera_set_culling_mask_offset    ? (void (*)(void *, int, void *)) (base + g_config.camera_set_culling_mask_offset) : NULL;
    g_fn_cam_get_clear_flags     = g_config.camera_get_clear_flags_offset     ? (int (*)(void *, void *)) (base + g_config.camera_get_clear_flags_offset) : NULL;
    g_fn_cam_set_clear_flags     = g_config.camera_set_clear_flags_offset     ? (void (*)(void *, int, void *)) (base + g_config.camera_set_clear_flags_offset) : NULL;
    g_fn_cam_get_all_count       = g_config.camera_get_all_count_offset       ? (int (*)(void *)) (base + g_config.camera_get_all_count_offset) : NULL;
    g_fn_cam_get_all_cameras     = g_config.camera_get_all_cameras_offset     ? (void *(*)(void *)) (base + g_config.camera_get_all_cameras_offset) : NULL;
    g_fn_cam_set_bg_color        = g_config.camera_set_bg_color_offset        ? (void (*)(void *, float, float, float, float, void *)) (base + g_config.camera_set_bg_color_offset) : NULL;
    g_fn_cam_set_occlusion       = g_config.camera_set_occlusion_offset       ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_occlusion_offset) : NULL;
    g_fn_cam_get_allow_hdr       = g_config.camera_get_allow_hdr_offset       ? (uint8_t (*)(void *, void *)) (base + g_config.camera_get_allow_hdr_offset) : NULL;
    g_fn_cam_set_allow_hdr       = g_config.camera_set_allow_hdr_offset       ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_allow_hdr_offset) : NULL;
    g_fn_cam_set_allow_msaa      = g_config.camera_set_allow_msaa_offset      ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_allow_msaa_offset) : NULL;
    g_fn_cam_add_cmdbuf          = g_config.camera_add_cmdbuf_offset          ? (void (*)(void *, int, void *, void *)) (base + g_config.camera_add_cmdbuf_offset) : NULL;
    g_fn_cam_remove_cmdbuf       = g_config.camera_remove_cmdbuf_offset       ? (void (*)(void *, int, void *, void *)) (base + g_config.camera_remove_cmdbuf_offset) : NULL;

    g_fn_go_ctor_name            = g_config.go_ctor_name_offset               ? (void (*)(void *, void *, void *)) (base + g_config.go_ctor_name_offset) : NULL;
    g_fn_go_add_comp             = g_config.go_add_component_type_offset      ? (void *(*)(void *, void *, void *)) (base + g_config.go_add_component_type_offset) : NULL;
    g_fn_go_set_active           = g_config.go_set_active_offset              ? (void (*)(void *, uint8_t, void *)) (base + g_config.go_set_active_offset) : NULL;
    g_fn_go_get_active_self      = g_config.go_get_active_self_offset         ? (uint8_t (*)(void *, void *)) (base + g_config.go_get_active_self_offset) : NULL;
    g_fn_go_get_active_in_hier   = g_config.go_get_active_in_hier_offset      ? (uint8_t (*)(void *, void *)) (base + g_config.go_get_active_in_hier_offset) : NULL;
    g_fn_go_get_transform        = g_config.go_get_transform_offset           ? (void *(*)(void *, void *)) (base + g_config.go_get_transform_offset) : NULL;
    g_fn_go_get_comp_type        = g_config.go_get_component_type_offset      ? (void *(*)(void *, void *, void *)) (base + g_config.go_get_component_type_offset) : NULL;
    g_fn_beh_set_enabled         = g_config.behaviour_set_enabled_offset      ? (void (*)(void *, uint8_t, void *)) (base + g_config.behaviour_set_enabled_offset) : NULL;
    g_fn_beh_is_active_enabled   = g_config.behaviour_is_active_enabled_offset ? (uint8_t (*)(void *, void *)) (base + g_config.behaviour_is_active_enabled_offset) : NULL;
    g_fn_obj_destroy             = g_config.object_destroy_offset             ? (void (*)(void *, void *)) (base + g_config.object_destroy_offset) : NULL;
    g_fn_obj_dont_destroy        = g_config.object_dont_destroy_offset        ? (void (*)(void *, void *)) (base + g_config.object_dont_destroy_offset) : NULL;

    g_fn_rt_ctor_5               = g_config.rt_ctor_5_offset                  ? (void (*)(void *, int, int, int, int, int, void *)) (base + g_config.rt_ctor_5_offset) : NULL;
    g_fn_rt_create               = g_config.rt_create_offset                  ? (uint8_t (*)(void *, void *)) (base + g_config.rt_create_offset) : NULL;
    g_fn_rt_is_created           = g_config.rt_is_created_offset              ? (uint8_t (*)(void *, void *)) (base + g_config.rt_is_created_offset) : NULL;
    g_fn_rt_release              = g_config.rt_release_offset                 ? (void (*)(void *, void *)) (base + g_config.rt_release_offset) : NULL;
    g_fn_rt_get_active           = g_config.rt_get_active_offset              ? (void *(*)(void *)) (base + g_config.rt_get_active_offset) : NULL;
    g_fn_rt_set_active           = g_config.rt_set_active_offset              ? (void (*)(void *, void *)) (base + g_config.rt_set_active_offset) : NULL;
    g_fn_rt_get_temp_5           = g_config.rt_get_temp_5_offset              ? (void *(*)(int, int, int, int, int, void *)) (base + g_config.rt_get_temp_5_offset) : NULL;
    g_fn_rt_release_temp         = g_config.rt_release_temp_offset            ? (void (*)(void *, void *)) (base + g_config.rt_release_temp_offset) : NULL;
    g_fn_rt_set_aa               = g_config.rt_set_aa_offset                  ? (void (*)(void *, int, void *)) (base + g_config.rt_set_aa_offset) : NULL;
    g_fn_rt_set_use_mipmap       = g_config.rt_set_use_mipmap_offset          ? (void (*)(void *, uint8_t, void *)) (base + g_config.rt_set_use_mipmap_offset) : NULL;
    g_fn_rt_set_auto_mips        = g_config.rt_set_auto_mips_offset           ? (void (*)(void *, uint8_t, void *)) (base + g_config.rt_set_auto_mips_offset) : NULL;
    g_fn_tex_set_filter          = g_config.texture_set_filter_mode_offset    ? (void (*)(void *, int, void *)) (base + g_config.texture_set_filter_mode_offset) : NULL;
    g_fn_tex_set_wrap            = g_config.texture_set_wrap_mode_offset      ? (void (*)(void *, int, void *)) (base + g_config.texture_set_wrap_mode_offset) : NULL;

    g_fn_tex2d_ctor_4            = g_config.tex2d_ctor_4_offset               ? (void (*)(void *, int, int, int, uint8_t, void *)) (base + g_config.tex2d_ctor_4_offset) : NULL;
    g_fn_tex2d_read_pixels_4     = g_config.tex2d_read_pixels_4_offset        ? (void (*)(void *, unity_rect_t, int, int, uint8_t, void *)) (base + g_config.tex2d_read_pixels_4_offset) : NULL;
    g_fn_tex2d_apply_2           = g_config.tex2d_apply_2_offset              ? (void (*)(void *, uint8_t, uint8_t, void *)) (base + g_config.tex2d_apply_2_offset) : NULL;
    g_fn_tex2d_get_writable_data = g_config.tex2d_get_writable_data_offset    ? (void *(*)(void *, int, void *)) (base + g_config.tex2d_get_writable_data_offset) : NULL;
    g_fn_tex2d_get_raw_data_size = g_config.tex2d_get_raw_data_size_offset    ? (uint64_t (*)(void *, void *)) (base + g_config.tex2d_get_raw_data_size_offset) : NULL;

    g_fn_graphics_blit_2         = g_config.graphics_blit_2_offset            ? (void (*)(void *, void *, void *)) (base + g_config.graphics_blit_2_offset) : NULL;
    g_fn_graphics_exec_cmdbuf    = g_config.graphics_exec_cmdbuf_offset       ? (void (*)(void *, void *)) (base + g_config.graphics_exec_cmdbuf_offset) : NULL;
    g_fn_cmdbuf_ctor             = g_config.cmdbuf_ctor_offset                ? (void (*)(void *, void *)) (base + g_config.cmdbuf_ctor_offset) : NULL;
    g_fn_cmdbuf_clear            = g_config.cmdbuf_clear_offset               ? (void (*)(void *, void *)) (base + g_config.cmdbuf_clear_offset) : NULL;
    g_fn_cmdbuf_blit_rti         = g_config.cmdbuf_blit_rti_offset            ? (void (*)(void *, const unity_rti_t *, const unity_rti_t *, void *)) (base + g_config.cmdbuf_blit_rti_offset) : NULL;
    g_fn_cmdbuf_blit_tex_inj     = g_config.cmdbuf_blit_tex_inj_offset        ? (void (*)(void *, void *, const unity_rti_t *, void *, int, const unity_vec2_t *, const unity_vec2_t *, int, int, void *)) (base + g_config.cmdbuf_blit_tex_inj_offset) : NULL;
    g_fn_cmdbuf_release          = g_config.cmdbuf_release_offset             ? (void (*)(void *, void *)) (base + g_config.cmdbuf_release_offset) : NULL;
    g_fn_rti_ctor_builtin        = g_config.rti_ctor_builtin_offset           ? (void (*)(unity_rti_t *, int, void *)) (base + g_config.rti_ctor_builtin_offset) : NULL;
    g_fn_rti_ctor_tex            = g_config.rti_ctor_tex_offset               ? (void (*)(unity_rti_t *, void *, void *)) (base + g_config.rti_ctor_tex_offset) : NULL;

    g_fn_rect_get_world_corners  = g_config.rect_transform_get_world_corners_offset ? (void (*)(void *, void *, void *)) (base + g_config.rect_transform_get_world_corners_offset) : NULL;
    g_fn_ui_image_get_sprite     = g_config.ui_image_get_sprite_offset        ? (void *(*)(void *, void *)) (base + g_config.ui_image_get_sprite_offset) : NULL;
    g_fn_sprite_get_texture      = g_config.sprite_get_texture_offset         ? (void *(*)(void *, void *)) (base + g_config.sprite_get_texture_offset) : NULL;

    g_il2cpp_domain_get            = (il2cpp_domain_get_t) find_il2cpp_export(base, "il2cpp_domain_get");
    g_il2cpp_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export(base, "il2cpp_domain_get_assemblies");
    g_il2cpp_assembly_get_image    = (il2cpp_assembly_get_image_t) find_il2cpp_export(base, "il2cpp_assembly_get_image");
    g_il2cpp_class_from_name       = (il2cpp_class_from_name_t) find_il2cpp_export(base, "il2cpp_class_from_name");
    g_il2cpp_class_get_type        = (il2cpp_class_get_type_t) find_il2cpp_export(base, "il2cpp_class_get_type");
    g_il2cpp_type_get_object       = (il2cpp_type_get_object_t) find_il2cpp_export(base, "il2cpp_type_get_object");
    g_il2cpp_string_new            = (il2cpp_string_new_t) find_il2cpp_export(base, "il2cpp_string_new");
    g_il2cpp_object_new            = (il2cpp_object_new_t) find_il2cpp_export(base, "il2cpp_object_new");
    g_il2cpp_array_new             = (il2cpp_array_new_t) find_il2cpp_export(base, "il2cpp_array_new");
    g_il2cpp_gchandle_new          = (il2cpp_gchandle_new_t) find_il2cpp_export(base, "il2cpp_gchandle_new");
    g_il2cpp_gchandle_free         = (il2cpp_gchandle_free_t) find_il2cpp_export(base, "il2cpp_gchandle_free");

    if (g_config.apply_chosen_resolution_offset != 0) {
        uintptr_t t = base + g_config.apply_chosen_resolution_offset;
        g_apply_chosen_res_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_apply_chosen_resolution, (void **) &g_apply_chosen_res_orig);
        if (g_apply_chosen_res_stub != NULL) {
            crash_hook_register("GlobalVariables.applyChosenResolution", (void *) t);
        }
    }
    if (g_config.replay_ui_start_offset != 0) {
        uintptr_t t = base + g_config.replay_ui_start_offset;
        g_replay_ui_start_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_replay_ui_start, (void **) &g_replay_ui_start_orig);
        if (g_replay_ui_start_stub != NULL) {
            crash_hook_register("ReplayUIHandling.Start", (void *) t);
        }
    }
    if (g_config.replay_ui_take_picture_offset != 0) {
        uintptr_t t = base + g_config.replay_ui_take_picture_offset;
        g_replay_ui_take_pic_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_replay_ui_take_picture, (void **) &g_replay_ui_take_pic_orig);
        if (g_replay_ui_take_pic_stub != NULL) {
            crash_hook_register("ReplayUIHandling.takePicture", (void *) t);
        }
    }
    if (g_config.replay_ui_mb_movenext_offset != 0) {
        uintptr_t t = base + g_config.replay_ui_mb_movenext_offset;
        g_mb_movenext_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_mb_movenext, (void **) &g_mb_movenext_orig);
        if (g_mb_movenext_stub != NULL) {
            crash_hook_register("ReplayUIHandling.CaptureMotionBlurScreenshot.MoveNext", (void *) t);
        }
    }
    if (g_config.screen_capture_as_tex_offset != 0) {
        uintptr_t t = base + g_config.screen_capture_as_tex_offset;
        g_capture_as_tex_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_capture_as_texture, (void **) &g_capture_as_tex_orig);
        if (g_capture_as_tex_stub != NULL) {
            crash_hook_register("ScreenCapture.CaptureScreenshotAsTexture", (void *) t);
        }
    }
    if (g_config.screen_capture_into_rt_offset != 0) {
        uintptr_t t = base + g_config.screen_capture_into_rt_offset;
        g_capture_into_rt_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_capture_into_rt, (void **) &g_capture_into_rt_orig);
        if (g_capture_into_rt_stub != NULL) {
            crash_hook_register("ScreenCapture.CaptureScreenshotIntoRenderTexture", (void *) t);
        }
    }
    if (g_config.camera_set_target_tex_offset != 0) {
        uintptr_t t = base + g_config.camera_set_target_tex_offset;
        g_cam_set_target_tex_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_cam_set_target_tex, (void **) &g_cam_set_target_tex_orig);
        if (g_cam_set_target_tex_stub != NULL) {
            crash_hook_register("Camera.set_targetTexture", (void *) t);
        }
    }
    if (g_config.native_gallery_save_tex_offset != 0) {
        uintptr_t t = base + g_config.native_gallery_save_tex_offset;
        g_ng_save_tex_stub = shadowhook_hook_sym_addr(
                (void *) t, (void *) proxy_ng_save_tex, (void **) &g_ng_save_tex_orig);
        if (g_ng_save_tex_stub != NULL) {
            crash_hook_register("NativeGallery.SaveImageToGallery(Texture2D)", (void *) t);
        }
    }

    atomic_store_explicit(&g_hooks_installed, true, memory_order_release);
    LOGI("res_hook: installed (resPct=%d%%, hidePhotoLogo=%d, hooks=%d/%d/%d/%d/%d/%d/%d/%d)",
         pct, g_config.initial_hide_logo ? 1 : 0,
         g_apply_chosen_res_stub != NULL ? 1 : 0,
         g_replay_ui_start_stub != NULL ? 1 : 0,
         g_replay_ui_take_pic_stub != NULL ? 1 : 0,
         g_mb_movenext_stub != NULL ? 1 : 0,
         g_capture_as_tex_stub != NULL ? 1 : 0,
         g_capture_into_rt_stub != NULL ? 1 : 0,
         g_cam_set_target_tex_stub != NULL ? 1 : 0,
         g_ng_save_tex_stub != NULL ? 1 : 0);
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

void res_set_hide_photo_logo(bool hide) {
    bool prev = atomic_exchange_explicit(&g_hide_photo_logo, hide, memory_order_acq_rel);
    if (prev != hide) {
        LOGI("res_hook: hidePhotoLogo changed %d -> %d", prev ? 1 : 0, hide ? 1 : 0);
    }
}

bool res_get_hide_photo_logo(void) {
    return atomic_load_explicit(&g_hide_photo_logo, memory_order_acquire);
}

void res_on_unity_main_tick(void) {
    if (!atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) return;

    sync_resolution_override_on_unity_main();
    sync_photo_logo_visibility_on_unity_main(NULL);

    int res_pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    bool force_rt = atomic_load_explicit(&g_force_scene_rt, memory_order_acquire);
    void *cam = g_fn_camera_get_main ? g_fn_camera_get_main(NULL) : NULL;
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    bool cam_active = is_unity_obj_alive(cam) && cam != pcam &&
                      (!g_fn_beh_is_active_enabled || g_fn_beh_is_active_enabled(cam, NULL) != 0);
    if (cam_active) {
        sync_super_res_on_camera(cam, res_pct);
    } else if (res_pct <= 100 && !force_rt && g_ssaa_rt_ref.ptr != NULL) {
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

void res_set_force_scene_rt(bool force) {
    atomic_store_explicit(&g_force_scene_rt, force, memory_order_release);
}

void res_ensure_scene_rt_for_camera(void *cam) {
    if (!atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) return;
    int res_pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    sync_super_res_on_camera(cam, res_pct);
}

bool res_get_scene_rt_state(void **out_rt, int *out_w, int *out_h, int *out_fmt,
                            void **out_pcam, void **out_pcmd) {
    void *rt = managed_ref_get_alive(&g_ssaa_rt_ref);
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    void *pcmd = g_ssaa_cmd_ref.ptr;
    if (out_rt)   *out_rt   = rt;
    if (out_w)    *out_w    = g_ssaa_rt_w;
    if (out_h)    *out_h    = g_ssaa_rt_h;
    if (out_fmt)  *out_fmt  = g_ssaa_rt_fmt;
    if (out_pcam) *out_pcam = pcam;
    if (out_pcmd) *out_pcmd = pcmd;
    return (rt != NULL && pcam != NULL && pcmd != NULL && g_ssaa_rt_w >= 64 && g_ssaa_rt_h >= 64);
}

void res_restore_present_blit(void) {
    managed_ref_clear(&g_photo_source_rt_ref);
    void *cur_rt = managed_ref_get_alive(&g_ssaa_rt_ref);
    if (cur_rt != NULL && g_ssaa_cmd_ref.ptr != NULL &&
        g_fn_cmdbuf_clear && g_fn_cmdbuf_blit_rti && g_fn_rti_ctor_tex && g_fn_rti_ctor_builtin) {
        unity_rti_t src_rti, dst_rti;
        memset(&src_rti, 0, sizeof(src_rti));
        memset(&dst_rti, 0, sizeof(dst_rti));
        g_fn_rti_ctor_tex(&src_rti, cur_rt, NULL);
        g_fn_rti_ctor_builtin(&dst_rti, UNITY_BUILTIN_RT_CAMERA_TARGET, NULL);
        g_fn_cmdbuf_clear(g_ssaa_cmd_ref.ptr, NULL);
        g_fn_cmdbuf_blit_rti(g_ssaa_cmd_ref.ptr, &src_rti, &dst_rti, NULL);
    }
}

void res_set_photo_source_rt(void *rt) {
    if (rt != NULL && is_unity_obj_alive(rt)) {
        managed_ref_set(&g_photo_source_rt_ref, rt);
    } else {
        managed_ref_clear(&g_photo_source_rt_ref);
    }
}

bool res_is_present_camera(void *cam) {
    if (cam == NULL) return false;
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    return (pcam != NULL && cam == pcam);
}

void res_get_diag_status(char *buf, size_t buf_size) {
    if (buf == NULL || buf_size == 0) return;
    snprintf(buf, buf_size,
             "resPct=%d%% hideLogo=%d screen=%dx%d native=%dx%d superRT=%dx%d",
             atomic_load_explicit(&g_res_override_pct, memory_order_acquire),
             atomic_load_explicit(&g_hide_photo_logo, memory_order_acquire) ? 1 : 0,
             atomic_load_explicit(&g_diag_screen_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_screen_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_native_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_native_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ssaa_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ssaa_h, memory_order_relaxed));
}
