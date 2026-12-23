// ═══════════════════════════════════════════════════════════════════════════
// aa_hook.c — 渲染分辨率覆盖 + 抗锯齿覆盖引擎 v3
//
// 核心修复与架构升级（全部基于 Unity 2022.3.62f3 Built-in Forward + 真机实证）：
//   1) 彻底消灭 GC 复用悬空指针闪退（2026-12-23 SIGSEGV @ libunity.so+0x6f41d8 根治）：
//      所有跨帧持有的 IL2CPP 托管对象指针统一由 managed_ref_t（ptr + GCHandle）保活，
//      Boehm GC 绝不可在仍持有期间回收复用其内存块；一旦 Unity 销毁原生侧（m_CachedPtr==NULL）
//      或解绑切换，立即释放 GCHandle，零泄漏零悬空。
//   2) 彻底修复车手选择界面 SSAA 背景黑屏：
//      每帧核验 Camera.get_main() 存活且 Behaviour.get_isActiveAndEnabled(cam)==true；
//      主相机被禁用/切走（如车手选择界面）时立即关闭 PresentCamera，恢复后自动重新开启。
//   3) 覆盖渲染分辨率（50% ~ 200% 整数百分比，默认不修改）：
//      - 拦截 GlobalVariables.applyChosenResolution（记录游戏原始档位，供切回不修改无损还原）；
//      - 50%..100%：直接覆写 Backbuffer（Screen.SetResolution）直达真 100% 原生（突破游戏 80% 上限）；
//      - 101%..200%：Backbuffer 锁定真 100% 原生 + 持久化 superResRT 按百分比超采样下采样输出。
//   4) 现代工业级 TAA 着色器运行时注入（Vulkan SPIR-V/SMOL-V + GLES3 GLSL 双后端）：
//      通过 AssetBundle.LoadFromFileAsync + 同步阻塞 getter 载入 29KB ala_taa_modern.bundle，
//      将 PostProcessResources.shaders.temporalAntialiasing 替换为 5-tap Catmull-Rom Bicubic +
//      YCoCg 3×3 Variance Clipping + 局部高方差 Anti-Flicker + Karis/Reinhard HDR 加权着色器，
//      同时新增 1.5x SSAA + TAA 档位，切回「不修改」时自动还原原版着色器。
// ═══════════════════════════════════════════════════════════════════════════
#include "aa_hook.h"
#include "crash_hook.h"
#include "native_log.h"
#include "shadowhook.h"

#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <math.h>
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

// Unity 2022.3.62f3 实证对象与字段偏移
#define OFF_UNITY_CACHED_PTR         0x10  // UnityEngine.Object.m_CachedPtr
#define OFF_ARRAY_LENGTH             0x18  // Il2CppArray.max_length
#define OFF_ARRAY_DATA               0x20  // Il2CppArray elements start

// BeautifyEffect.Beautify 实证字段偏移
#define OFF_BEAUTIFY_SHARPEN_CLAMP   0x78  // float _sharpenClamp
#define OFF_BEAUTIFY_MOTION_SENS     0x7C  // float _sharpenMotionSensibility
#define OFF_BEAUTIFY_AA_STRENGTH     0x38C // float _antialiasStrength
#define OFF_BEAUTIFY_FXAA_MATERIAL   0x3A8 // Material _FXAAMaterial
#define OFF_BEAUTIFY_SHOULD_UPDATE   0x470 // bool shouldUpdateMaterialProperties

// PostProcessLayer 实证字段偏移
#define OFF_PPL_VOLUME_LAYER         0x28  // LayerMask volumeLayer (int32)
#define OFF_PPL_STOP_NAN             0x2C  // bool stopNaNPropagation
#define OFF_PPL_FINAL_BLIT_TARGET    0x2D  // bool finalBlitToCameraTarget
#define OFF_PPL_AA_MODE              0x30  // PostProcessLayer.Antialiasing (0=None,1=FXAA,2=SMAA,3=TAA)
#define OFF_PPL_TAA                  0x38  // TemporalAntialiasing
#define OFF_PPL_SMAA                 0x40  // SubpixelMorphologicalAntialiasing
#define OFF_PPL_RESOURCES            0x68  // PostProcessResources m_Resources

// PostProcessResources / Shaders 实证字段偏移
#define OFF_PPR_SHADERS              0x30  // PostProcessResources.Shaders shaders
#define OFF_PPR_SHADERS_TAA          0x60  // Shader temporalAntialiasing

// TemporalAntialiasing 实证字段偏移
#define OFF_TAA_JITTER_SPREAD        0x10  // float jitterSpread
#define OFF_TAA_SHARPNESS            0x14  // float sharpness
#define OFF_TAA_STATIONARY_BLENDING  0x18  // float stationaryBlending
#define OFF_TAA_MOTION_BLENDING      0x1C  // float motionBlending

// SubpixelMorphologicalAntialiasing 实证字段偏移
#define OFF_SMAA_QUALITY             0x10  // Quality (0=Low,1=Medium,2=High)

// Unity 枚举常量（8.1.0 dump.cs 实证）
#define UNITY_CAMERA_CLEAR_SOLID_COLOR   2
#define UNITY_CAMERA_CLEAR_DEPTH         3
#define UNITY_CAMERA_CLEAR_NOTHING       4
#define UNITY_CAMERA_EVENT_BEFORE_IMG_FX 18
#define UNITY_CAMERA_EVENT_AFTER_ALL     20
#define UNITY_BUILTIN_RT_CAMERA_TARGET   2
#define UNITY_RT_FORMAT_ARGB32           0
#define UNITY_RT_FORMAT_DEFAULT_HDR      9
#define UNITY_RT_FORMAT_RGB111110FLOAT   22
#define UNITY_RT_READWRITE_DEFAULT       0
#define UNITY_TEX_WRAP_CLAMP             1
#define UNITY_DEPTH_MODE_NONE            0
#define UNITY_DEPTH_MODE_DEPTH           1
#define UNITY_DEPTH_MODE_DEPTH_MV        5 // Depth (1) | MotionVectors (4)
#define UNITY_RT_SUB_DEPTH               1 // RenderTextureSubElement.Depth
#define UNITY_MV_GEN_CAMERA              0
#define UNITY_MV_GEN_OBJECT              1
#define UNITY_HIDE_FLAGS_HIDE_AND_DONT_SAVE 61 // HideInHierarchy|HideInInspector|DontSaveInEditor|NotEditable|DontSaveInBuild|DontUnloadUnusedAsset
#define OFF_PLANAR_PROBE_CAMERA          0x48  // PlanarReflectionsProbe._probe (Camera)

#define BEAUTIFY_CACHE_SLOTS 16
#define SSAA_MAX_OVERLAY_CAMS 4

// UnityEngine.Matrix4x4（64 字节列主序，m[8]=m02, m[9]=m12）
typedef struct __attribute__((aligned(16))) {
    float m[16];
} unity_mat4_t;

// 16 点 Halton(2, 3) 亚像素抖动序列（满 [-0.5, +0.5] 像素单元，零死区）
static const float kHalton16X[16] = {
     0.000000f, -0.250000f,  0.250000f, -0.375000f,
     0.125000f, -0.125000f,  0.375000f, -0.437500f,
     0.062500f, -0.187500f,  0.312500f, -0.312500f,
     0.187500f, -0.062500f,  0.437500f, -0.468750f
};
static const float kHalton16Y[16] = {
    -0.166667f,  0.166667f, -0.388889f, -0.055556f,
     0.277778f, -0.277778f,  0.055556f,  0.388889f,
    -0.462963f, -0.129630f,  0.203704f, -0.351852f,
    -0.018519f,  0.314815f, -0.240741f,  0.092593f
};

// UnityEngine.Rendering.RenderTargetIdentifier（实证大小 40 字节 = 0x28，8 字节对齐）
typedef struct __attribute__((aligned(8))) {
    int32_t  m_Type;          // 0x00
    int32_t  m_NameID;        // 0x04
    int32_t  m_InstanceID;    // 0x08
    int32_t  _pad0c;          // 0x0C
    void    *m_BufferPointer; // 0x10
    int32_t  m_MipLevel;      // 0x18
    int32_t  m_CubeFace;      // 0x1C
    int32_t  m_DepthSlice;    // 0x20
    int32_t  _pad24;          // 0x24
} unity_rti_t;

typedef struct {
    void    *ptr;
    uint32_t gch;
} managed_ref_t;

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

static inline bool is_unity_obj_alive(void *obj) {
    if (obj == NULL) return false;
    void *cached = *(void **) ((uintptr_t) obj + OFF_UNITY_CACHED_PTR);
    return cached != NULL;
}

static int sanitize_aa_mode(int mode) {
    switch (mode) {
        case AA_MODE_OFF:
        case AA_MODE_SMAA:
        case AA_MODE_TAA:
        case AA_MODE_MSAA_2X:
        case AA_MODE_MSAA_4X:
            return mode;
        default:
            return AA_MODE_UNCHANGED;
    }
}

static int sanitize_res_pct(int pct) {
    if (pct <= 0) return AA_RES_OVERRIDE_UNCHANGED;
    if (pct < AA_RES_OVERRIDE_MIN) return AA_RES_OVERRIDE_MIN;
    if (pct > AA_RES_OVERRIDE_MAX) return AA_RES_OVERRIDE_MAX;
    return pct;
}

static inline int mode_to_msaa_samples(int mode) {
    if (mode == AA_MODE_MSAA_2X) return 2;
    if (mode == AA_MODE_MSAA_4X) return 4;
    return 0;
}

static inline bool mode_uses_ppv2(int mode) {
    // DirectTAA v4 彻底脱离 PostProcessLayer（省掉 4 次全屏拷贝/MRT），PPv2 仅用于 SMAA！
    return mode == AA_MODE_SMAA;
}

static inline bool mode_uses_taa(int mode) {
    return mode == AA_MODE_TAA;
}

static inline bool mode_upgrades_textures(int mode) {
    return mode >= AA_MODE_SMAA;
}

// ── 全局状态 ────────────────────────────────────────────────────────────────
static aa_hook_config_t g_config = {0};
static atomic_bool g_hooks_installed = false;

static atomic_int  g_aa_mode = AA_MODE_UNCHANGED;
static atomic_uint g_aa_gen = 1;
static atomic_bool g_msaa_dirty = false;

static atomic_int  g_res_override_pct = AA_RES_OVERRIDE_UNCHANGED;
static atomic_uint g_res_gen = 1;
static atomic_int  g_last_game_chosen_res = -1;

static atomic_uint g_fxaa_bypass_logged_gen = 0;
static atomic_uint g_depth_aa_suppressed_logged_gen = 0;
static atomic_uint g_sharpen_logged_gen = 0;
static atomic_uint g_transparent_jitter_logged_gen = 0;

// Hook stubs & originals
static void *g_set_ql1_stub = NULL;
static void (*g_set_ql1_orig)(int index, void *mi) = NULL;

static void *g_set_ql2_stub = NULL;
static void (*g_set_ql2_orig)(int index, uint8_t apply_expensive, void *mi) = NULL;

static void *g_set_aa_stub = NULL;
static void (*g_set_aa_orig)(int value, void *mi) = NULL;

static void *g_beautify_render_stub = NULL;
static void (*g_beautify_render_orig)(void *self, void *src, void *dst, void *mi) = NULL;

static void *g_beautify_update_stub = NULL;
static void (*g_beautify_update_orig)(void *self, void *mi) = NULL;

static void *g_beautify_sharpen_stub = NULL;
static void (*g_beautify_sharpen_orig)(void *self, float sharpen, void *mi) = NULL;

static void *g_blit_mat_stub = NULL;
static void (*g_blit_mat_orig)(void *src, void *dst, void *mat, void *mi) = NULL;

static void *g_apply_chosen_res_stub = NULL;
static void (*g_apply_chosen_res_orig)(int chosen_res, void *mi) = NULL;

static void *g_set_jitter_transparent_stub = NULL;
static void (*g_set_jitter_transparent_orig)(void *cam, uint8_t value, void *mi) = NULL;

static void *g_beautify_precull_stub = NULL;
static void (*g_beautify_precull_orig)(void *self, void *mi) = NULL;

static void *g_beautify_postrender_stub = NULL;
static void (*g_beautify_postrender_orig)(void *self, void *mi) = NULL;

static void *g_planar_update_probe_stub = NULL;
static void (*g_planar_update_probe_orig)(void *self, void *cam, void *mi) = NULL;

static void *g_cam_fire_precull_stub = NULL;
static void (*g_cam_fire_precull_orig)(void *cam, void *mi) = NULL;

static void *g_cam_fire_postrender_stub = NULL;
static void (*g_cam_fire_postrender_orig)(void *cam, void *mi) = NULL;

// 直接调用的 Unity API 函数指针
static int     (*g_fn_get_aa)(void *mi) = NULL;
static void    (*g_fn_blit_2)(void *src, void *dst, void *mi) = NULL;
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
static uint8_t (*g_fn_cam_get_allow_msaa)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_allow_msaa)(void *cam, uint8_t on, void *mi) = NULL;
static int     (*g_fn_cam_get_depth_mode)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_depth_mode)(void *cam, int mode, void *mi) = NULL;
static void    (*g_fn_cam_add_cmdbuf)(void *cam, int evt, void *cmd, void *mi) = NULL;
static void    (*g_fn_cam_remove_cmdbuf)(void *cam, int evt, void *cmd, void *mi) = NULL;
static void   *(*g_fn_comp_get_go)(void *comp, void *mi) = NULL;
static void    (*g_fn_go_ctor_name)(void *go, void *name, void *mi) = NULL;
static void   *(*g_fn_go_get_comp)(void *go, void *type, void *mi) = NULL;
static void   *(*g_fn_go_add_comp)(void *go, void *type, void *mi) = NULL;
static uint8_t (*g_fn_beh_get_enabled)(void *beh, void *mi) = NULL;
static void    (*g_fn_beh_set_enabled)(void *beh, uint8_t enabled, void *mi) = NULL;
static uint8_t (*g_fn_beh_is_active_enabled)(void *beh, void *mi) = NULL;
static void    (*g_fn_obj_destroy)(void *obj, void *mi) = NULL;
static void    (*g_fn_obj_dont_destroy)(void *obj, void *mi) = NULL;
static void    (*g_fn_rt_ctor_5)(void *rt, int w, int h, int depth, int fmt, int rw, void *mi) = NULL;
static uint8_t (*g_fn_rt_create)(void *rt, void *mi) = NULL;
static uint8_t (*g_fn_rt_is_created)(void *rt, void *mi) = NULL;
static void    (*g_fn_rt_release)(void *rt, void *mi) = NULL;
static void    (*g_fn_rt_set_aa)(void *rt, int aa, void *mi) = NULL;
static void    (*g_fn_rt_set_use_mipmap)(void *rt, uint8_t on, void *mi) = NULL;
static void    (*g_fn_rt_set_auto_mips)(void *rt, uint8_t on, void *mi) = NULL;
static void    (*g_fn_cmdbuf_ctor)(void *cmd, void *mi) = NULL;
static void    (*g_fn_cmdbuf_blit_rti)(void *cmd, const unity_rti_t *src, const unity_rti_t *dst, void *mi) = NULL;
static void    (*g_fn_cmdbuf_release)(void *cmd, void *mi) = NULL;
static void    (*g_fn_rti_ctor_builtin)(unity_rti_t *rti, int builtin_type, void *mi) = NULL;
static void    (*g_fn_rti_ctor_tex)(unity_rti_t *rti, void *tex, void *mi) = NULL;
static int     (*g_fn_screen_get_width)(void *mi) = NULL;
static int     (*g_fn_screen_get_height)(void *mi) = NULL;
static void    (*g_fn_screen_set_res)(int w, int h, uint8_t fullscreen, void *mi) = NULL;
static void   *(*g_fn_display_get_main)(void *mi) = NULL;
static int     (*g_fn_display_sys_w)(void *disp, void *mi) = NULL;
static int     (*g_fn_display_sys_h)(void *disp, void *mi) = NULL;
static int     (*g_fn_sysinfo_max_tex)(void *mi) = NULL;
static int     (*g_fn_sysinfo_gfx_type)(void *mi) = NULL;
static uint8_t (*g_fn_sysinfo_supports_rt_fmt)(int fmt, void *mi) = NULL;
static void    (*g_fn_ppl_init)(void *ppl, void *resources, void *mi) = NULL;
static void    (*g_fn_ppl_reset_history)(void *ppl, void *mi) = NULL;
static void   *(*g_fn_res_find_all)(void *type, void *mi) = NULL;
static void   *(*g_fn_res_load_type)(void *path, void *type, void *mi) = NULL;
static int     (*g_fn_tex_get_mips)(void *tex, void *mi) = NULL;
static int     (*g_fn_tex_get_filter)(void *tex, void *mi) = NULL;
static void    (*g_fn_tex_set_filter)(void *tex, int mode, void *mi) = NULL;
static void    (*g_fn_tex_set_wrap)(void *tex, int mode, void *mi) = NULL;
static int     (*g_fn_tex_get_aniso)(void *tex, void *mi) = NULL;
static void    (*g_fn_tex_set_aniso)(void *tex, int level, void *mi) = NULL;
static int     (*g_fn_renderer_get_mv)(void *r, void *mi) = NULL;
static void    (*g_fn_renderer_set_mv)(void *r, int mode, void *mi) = NULL;
static void   *(*g_fn_ab_load_file_async)(void *path, void *mi) = NULL;
static void   *(*g_fn_ab_req_get_bundle)(void *req, void *mi) = NULL;
static void   *(*g_fn_ab_load_asset_async)(void *ab, void *name, void *type, void *mi) = NULL;
static void   *(*g_fn_ab_req_get_asset)(void *req, void *mi) = NULL;
static uint8_t (*g_fn_shader_is_supported)(void *shader, void *mi) = NULL;
static void   *(*g_fn_comp_get_transform)(void *comp, void *mi) = NULL;
static void   *(*g_fn_tf_get_root)(void *tf, void *mi) = NULL;
static void   *(*g_fn_obj_get_name)(void *obj, void *mi) = NULL;
static uint8_t (*g_fn_mat_has_prop_str)(void *mat, void *name, void *mi) = NULL;
static float   (*g_fn_mat_get_float_str)(void *mat, void *name, void *mi) = NULL;
static void    (*g_fn_mat_set_float_str)(void *mat, void *name, float val, void *mi) = NULL;
static unity_mat4_t (*g_fn_cam_get_proj)(void *cam, void *mi) = NULL;
static void    (*g_fn_cam_set_proj)(void *cam, unity_mat4_t mat, void *mi) = NULL;
static void    (*g_fn_cam_set_non_jittered_proj)(void *cam, unity_mat4_t mat, void *mi) = NULL;
static void    (*g_fn_cam_reset_proj)(void *cam, void *mi) = NULL;
static int     (*g_fn_cam_get_pixel_w)(void *cam, void *mi) = NULL;
static int     (*g_fn_cam_get_pixel_h)(void *cam, void *mi) = NULL;
static uint8_t (*g_fn_cam_get_ortho)(void *cam, void *mi) = NULL;
static int     (*g_fn_rt_get_width)(void *rt, void *mi) = NULL;
static int     (*g_fn_rt_get_height)(void *rt, void *mi) = NULL;
static int     (*g_fn_rt_get_format)(void *rt, void *mi) = NULL;
static void    (*g_fn_mat_ctor_shader)(void *mat, void *shader, void *mi) = NULL;
static void    (*g_fn_mat_set_vec_str)(void *mat, void *name, float x, float y, float z, float w, void *mi) = NULL;
static void    (*g_fn_shader_set_global_tex_str)(void *name, void *tex, void *mi) = NULL;
static void    (*g_fn_mat_set_tex_str)(void *mat, void *name, void *tex, void *mi) = NULL;
static void    (*g_fn_blit_mat_pass)(void *src, void *dst, void *mat, int pass, void *mi) = NULL;
static void    (*g_fn_obj_set_hide_flags)(void *obj, int flags, void *mi) = NULL;
static void    (*g_fn_copy_texture)(void *src, void *dst, void *mi) = NULL;
static int     (*g_fn_shader_prop_to_id)(void *name, void *mi) = NULL;
static void    (*g_fn_mat_set_tex_id)(void *mat, int id, void *tex, void *mi) = NULL;
static void    (*g_fn_mat_set_float_id)(void *mat, int id, float val, void *mi) = NULL;
static void    (*g_fn_mat_set_vec_id)(void *mat, int id, float x, float y, float z, float w, void *mi) = NULL;
static void    (*g_fn_shader_set_global_tex_id)(int id, void *tex, void *mi) = NULL;
static void    (*g_fn_cmdbuf_clear)(void *cmd, void *mi) = NULL;
static void    (*g_fn_cmdbuf_blit_rti_mat_pass)(void *cmd, const unity_rti_t *src, const unity_rti_t *dst, void *mat, int pass, void *mi) = NULL;
static void    (*g_fn_cmdbuf_set_global_tex_id)(void *cmd, int name_id, const unity_rti_t *rt, void *mi) = NULL;
static unity_mat4_t (*g_fn_cam_get_w2c)(void *cam, void *mi) = NULL;
static unity_mat4_t (*g_fn_gl_get_gpu_proj)(unity_mat4_t proj, uint8_t render_into_tex, void *mi) = NULL;
static void    (*g_fn_cmdbuf_set_global_tex_sub)(void *cmd, int name_id, const unity_rti_t *rt, int sub_elem, void *mi) = NULL;

// IL2CPP 反射导出
typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef const void *(*il2cpp_class_get_type_t)(void *klass);
typedef void *(*il2cpp_type_get_object_t)(const void *type);
typedef void *(*il2cpp_string_new_t)(const char *str);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef uint32_t (*il2cpp_gchandle_new_t)(void *obj, bool pinned);
typedef void (*il2cpp_gchandle_free_t)(uint32_t handle);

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

// ── GCHandle 保护的托管引用辅助（根治 Boehm GC 回收复用导致的悬空指针 SIGSEGV）──

static inline void managed_ref_clear(managed_ref_t *ref) {
    if (ref->gch != 0 && g_il2cpp_gchandle_free != NULL) {
        g_il2cpp_gchandle_free(ref->gch);
    }
    ref->ptr = NULL;
    ref->gch = 0;
}

static inline void managed_ref_set(managed_ref_t *ref, void *obj) {
    if (ref->ptr == obj && (obj == NULL || ref->gch != 0)) return;
    managed_ref_clear(ref);
    if (obj != NULL) {
        ref->ptr = obj;
        if (g_il2cpp_gchandle_new != NULL) {
            ref->gch = g_il2cpp_gchandle_new(obj, false);
        }
    }
}

static inline void *managed_ref_get_alive(managed_ref_t *ref) {
    if (ref->ptr == NULL) return NULL;
    if (!is_unity_obj_alive(ref->ptr)) {
        managed_ref_clear(ref);
        return NULL;
    }
    return ref->ptr;
}

// 缓存 Il2CppClass 与 System.Type（全在 UnityMain 访问）
static void *g_cls_go = NULL;
static void *g_cls_rt = NULL;
static void *g_cls_cmdbuf = NULL;
static void *g_cls_mat = NULL;
static void *g_type_camera = NULL;
static void *g_type_ppl = NULL;
static void *g_type_ppr = NULL;
static void *g_type_tex2d = NULL;
static void *g_type_renderer = NULL;
static void *g_type_shader = NULL;
static void *g_type_material = NULL;
static void *g_type_rigidbody = NULL;
static void *g_type_animator = NULL;
static void *g_type_beautify = NULL;
static bool  g_types_resolved = false;

// 方向盘 SDF 材质（BentonSans Bold SDF LCD）_FaceDilate + _OutlineSoftness + _PerspectiveFilter 微调状态
#define SDF_MAT_SLOTS 8
#define STEERING_SDF_TARGET_DILATE   0.18f
#define STEERING_SDF_TARGET_SOFTNESS 0.28f
#define STEERING_SDF_TARGET_PERSP    0.35f
typedef struct {
    managed_ref_t mat_ref;
    float orig_dilate;
    float orig_softness;
    float orig_persp;
    bool has_softness;
    bool has_persp;
    bool applied;
} sdf_mat_entry_t;
static sdf_mat_entry_t g_sdf_mats[SDF_MAT_SLOTS] = {0};

static managed_ref_t g_cached_ppr_ref = {0};

// 现代 TAA 着色器替换状态（仅 UnityMain）
static managed_ref_t g_taa_bundle_ref = {0};
static managed_ref_t g_modern_taa_shader_ref = {0};
static managed_ref_t g_orig_taa_shader_ref = {0};
static int  g_modern_taa_fail_count = 0;
static bool g_modern_taa_active = false;

// DirectTAA v6 零 PostProcessLayer 引擎状态（仅 UnityMain）
static managed_ref_t g_direct_taa_mat_ref = {0};
static managed_ref_t g_taa_hist_rt_refs[2] = {0};
static managed_ref_t g_taa_hist_cam_ref = {0};
static managed_ref_t g_precull_logged_cam_ref = {0};
static managed_ref_t g_dtaa_logged_cam_ref = {0};
static managed_ref_t g_taa_standalone_cmd_ref = {0};
static managed_ref_t g_taa_standalone_cam_ref = {0};
static bool          g_taa_standalone_active = false;
static bool          g_taa_standalone_ran_this_frame = false;
static managed_ref_t g_beautify_check_logged_cam_ref = {0};
static int           g_taa_hist_w = 0;
static int           g_taa_hist_h = 0;
static int           g_taa_hist_fmt = -1;
static int           g_taa_hist_idx = 0;
static bool          g_taa_hist_need_seed = true;
static uint32_t      g_halton_idx = 0;
static float         g_curr_jitter_u = 0.0f;
static float         g_curr_jitter_v = 0.0f;
static managed_ref_t g_jittered_cam_ref = {0};
static bool          g_jitter_applied_this_frame = false;
static managed_ref_t g_str_history_tex = {0};
static managed_ref_t g_str_viewport_scale = {0};
static managed_ref_t g_str_jitter = {0};
static managed_ref_t g_str_blend_params = {0};
static int           g_prop_id_history_tex = 0;
static int           g_prop_id_depth_tex = 0;
static int           g_prop_id_viewport_scale = 0;
static int           g_prop_id_jitter = 0;
static int           g_prop_id_blend_params = 0;
static int           g_prop_id_reproj[4] = {0, 0, 0, 0};
static managed_ref_t g_prev_vp_cam_ref = {0};
static double        g_prev_vp[16] = {0};
static bool          g_prev_vp_valid = false;
static float         g_reproj_rows[4][4] = {
    {1.0f, 0.0f, 0.0f, 0.0f},
    {0.0f, 1.0f, 0.0f, 0.0f},
    {0.0f, 0.0f, 1.0f, 0.0f},
    {0.0f, 0.0f, 0.0f, 1.0f}
};

static void mat4_mul_d(const double a[16], const double b[16], double out[16]) {
    // Unity Matrix4x4 column-major: element(r, c) = m[r + c*4]
    for (int c = 0; c < 4; c++) {
        for (int r = 0; r < 4; r++) {
            out[r + c * 4] =
                a[r + 0] * b[0 + c * 4] +
                a[r + 4] * b[1 + c * 4] +
                a[r + 8] * b[2 + c * 4] +
                a[r + 12] * b[3 + c * 4];
        }
    }
}

static bool mat4_inv_d(const double m[16], double inv[16]) {
    double aug[4][8];
    for (int r = 0; r < 4; r++) {
        for (int c = 0; c < 4; c++) {
            aug[r][c] = m[r + c * 4];
            aug[r][c + 4] = (r == c) ? 1.0 : 0.0;
        }
    }
    for (int col = 0; col < 4; col++) {
        int piv = col;
        double best = fabs(aug[col][col]);
        for (int r = col + 1; r < 4; r++) {
            double v = fabs(aug[r][col]);
            if (v > best) { best = v; piv = r; }
        }
        if (best < 1e-12) return false;
        if (piv != col) {
            for (int j = 0; j < 8; j++) {
                double tmp = aug[col][j];
                aug[col][j] = aug[piv][j];
                aug[piv][j] = tmp;
            }
        }
        double d = aug[col][col];
        for (int j = 0; j < 8; j++) aug[col][j] /= d;
        for (int r = 0; r < 4; r++) {
            if (r == col) continue;
            double f = aug[r][col];
            for (int j = 0; j < 8; j++) aug[r][j] -= f * aug[col][j];
        }
    }
    for (int r = 0; r < 4; r++) {
        for (int c = 0; c < 4; c++) {
            inv[r + c * 4] = aug[r][c + 4];
        }
    }
    return true;
}

static void reset_reproj_identity(void) {
    memset(g_reproj_rows, 0, sizeof(g_reproj_rows));
    g_reproj_rows[0][0] = 1.0f;
    g_reproj_rows[1][1] = 1.0f;
    g_reproj_rows[2][2] = 1.0f;
    g_reproj_rows[3][3] = 1.0f;
}
static atomic_int    g_diag_direct_taa_frames = 0;
static atomic_int    g_diag_precull_frames = 0;
static atomic_int    g_diag_fps_x10 = 0;
static uint64_t      g_fps_window_start_ns = 0;
static int           g_fps_window_frames = 0;
static int           g_fps_logs_for_cam = 0;
static bool          g_planar_strip_logged = false;

static inline uint64_t mono_time_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t) ts.tv_sec * 1000000000ULL + (uint64_t) ts.tv_nsec;
}

static inline void protect_asset_from_unload(void *obj) {
    if (!is_unity_obj_alive(obj)) return;
    if (g_fn_obj_set_hide_flags != NULL) {
        g_fn_obj_set_hide_flags(obj, UNITY_HIDE_FLAGS_HIDE_AND_DONT_SAVE, NULL);
    }
    if (g_fn_obj_dont_destroy != NULL) {
        g_fn_obj_dont_destroy(obj, NULL);
    }
}

// 跨线程只读诊断指纹（UnityMain 定期刷新，Java 侧写入 ala_tool.log 供实证核查）
static atomic_int g_diag_screen_w = 0;
static atomic_int g_diag_screen_h = 0;
static atomic_int g_diag_native_w = 0;
static atomic_int g_diag_native_h = 0;
static atomic_int g_diag_actual_msaa = -1;
static atomic_int g_diag_cam_msaa = -1;
static atomic_int g_diag_cam_hdr = -1;
static atomic_int g_diag_depth_mode = -1;
static atomic_int g_diag_ppl_aa = -1;
static atomic_int g_diag_modern_taa = 0;
static atomic_int g_diag_ssaa_w = 0;
static atomic_int g_diag_ssaa_h = 0;
static atomic_int g_diag_overlay_cnt = 0;
static atomic_int g_diag_tr_jitter = 0;
static atomic_int g_diag_sdf_mats = 0;
static atomic_int g_diag_mv_static = 0;
static atomic_int g_diag_mv_dynamic = 0;

// 当前相机 / PPv2 / 贴图 / MV 同步状态（仅 UnityMain）
static managed_ref_t g_last_cam_ref = {0};
static unsigned int  g_last_ppl_gen = 0;
static managed_ref_t g_managed_ppl_ref = {0};
static managed_ref_t g_last_scene_cam_ref = {0};
static unsigned int  g_last_scene_gen = 0;
static int g_scene_upgrade_countdown = 0;
static int g_scene_recheck_countdown = 0;
static bool g_diag_logged = false;

// 渲染分辨率覆盖状态（仅 UnityMain）
static int  g_native_w = 0;
static int  g_native_h = 0;
static int  g_orig_screen_w = 0;
static int  g_orig_screen_h = 0;
static bool g_res_override_was_applied = false;
static unsigned int g_last_res_gen = 0;
static int  g_res_apply_cooldown = 0;

// 持久化真 SSAA 状态（仅 UnityMain）
static managed_ref_t g_ssaa_rt_ref = {0};
static int           g_ssaa_rt_w = 0;
static int           g_ssaa_rt_h = 0;
static int           g_ssaa_rt_fmt = -1;
static managed_ref_t g_ssaa_present_go_ref = {0};
static managed_ref_t g_ssaa_present_cam_ref = {0};
static managed_ref_t g_ssaa_cmd_ref = {0};
static managed_ref_t g_ssaa_bound_cam_ref = {0};
static managed_ref_t g_ssaa_overlay_cam_refs[SSAA_MAX_OVERLAY_CAMS] = {0};
static float         g_present_cam_depth = -999.0f;
static bool          g_present_cam_enabled = false;

// 线程局部上下文（仅 UnityMain）
static _Thread_local int   g_in_internal_aa_apply = 0;
static _Thread_local void *g_tls_fxaa_mat = NULL;
static _Thread_local bool  g_tls_is_main_cam = false;

// 记录每个 Beautify 实例的原始 _sharpenMotionSensibility 以便切回「不修改」无损恢复
typedef struct {
    void *ptr;
    unsigned int gen;
    float orig_motion_sens;
    bool has_orig_motion_sens;
} beautify_gen_entry_t;

static beautify_gen_entry_t g_beautify_gens[BEAUTIFY_CACHE_SLOTS] = {0};
static int g_beautify_next_evict = 0;

static beautify_gen_entry_t *get_or_alloc_beautify_entry(void *self, bool *is_new) {
    if (self == NULL) return NULL;
    for (int i = 0; i < BEAUTIFY_CACHE_SLOTS; i++) {
        if (g_beautify_gens[i].ptr == self) {
            if (is_new) *is_new = false;
            return &g_beautify_gens[i];
        }
    }
    int slot = -1;
    for (int i = 0; i < BEAUTIFY_CACHE_SLOTS; i++) {
        if (g_beautify_gens[i].ptr == NULL) {
            slot = i;
            break;
        }
    }
    if (slot < 0) {
        slot = g_beautify_next_evict;
        g_beautify_next_evict = (g_beautify_next_evict + 1) % BEAUTIFY_CACHE_SLOTS;
    }
    memset(&g_beautify_gens[slot], 0, sizeof(g_beautify_gens[slot]));
    g_beautify_gens[slot].ptr = self;
    if (is_new) *is_new = true;
    return &g_beautify_gens[slot];
}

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
    g_cls_cmdbuf    = find_class_by_name("UnityEngine.Rendering", "CommandBuffer");
    g_cls_mat       = find_class_by_name("UnityEngine", "Material");
    g_type_camera   = class_to_system_type(find_class_by_name("UnityEngine", "Camera"));
    g_type_ppl      = class_to_system_type(find_class_by_name("UnityEngine.Rendering.PostProcessing", "PostProcessLayer"));
    g_type_ppr      = class_to_system_type(find_class_by_name("UnityEngine.Rendering.PostProcessing", "PostProcessResources"));
    g_type_tex2d    = class_to_system_type(find_class_by_name("UnityEngine", "Texture2D"));
    g_type_renderer = class_to_system_type(find_class_by_name("UnityEngine", "Renderer"));
    g_type_shader   = class_to_system_type(find_class_by_name("UnityEngine", "Shader"));
    g_type_material = class_to_system_type(g_cls_mat);
    g_type_rigidbody = class_to_system_type(find_class_by_name("UnityEngine", "Rigidbody"));
    g_type_animator = class_to_system_type(find_class_by_name("UnityEngine", "Animator"));
    g_type_beautify = class_to_system_type(find_class_by_name("BeautifyEffect", "Beautify"));
    if (g_il2cpp_string_new) {
        managed_ref_set(&g_str_history_tex,    g_il2cpp_string_new("_HistoryTex"));
        managed_ref_set(&g_str_viewport_scale, g_il2cpp_string_new("_RenderViewportScaleFactor"));
        managed_ref_set(&g_str_jitter,         g_il2cpp_string_new("_Jitter"));
        managed_ref_set(&g_str_blend_params,   g_il2cpp_string_new("_FinalBlendParameters"));
        if (g_fn_shader_prop_to_id) {
            if (g_str_history_tex.ptr)    g_prop_id_history_tex    = g_fn_shader_prop_to_id(g_str_history_tex.ptr, NULL);
            if (g_str_viewport_scale.ptr) g_prop_id_viewport_scale = g_fn_shader_prop_to_id(g_str_viewport_scale.ptr, NULL);
            if (g_str_jitter.ptr)         g_prop_id_jitter         = g_fn_shader_prop_to_id(g_str_jitter.ptr, NULL);
            if (g_str_blend_params.ptr)   g_prop_id_blend_params   = g_fn_shader_prop_to_id(g_str_blend_params.ptr, NULL);
            void *s_depth = g_il2cpp_string_new("_CameraDepthTexture");
            if (s_depth) g_prop_id_depth_tex = g_fn_shader_prop_to_id(s_depth, NULL);
            static const char *kReprojNames[4] = {"_AlaReproj0", "_AlaReproj1", "_AlaReproj2", "_AlaReproj3"};
            for (int r = 0; r < 4; r++) {
                void *sr = g_il2cpp_string_new(kReprojNames[r]);
                if (sr) g_prop_id_reproj[r] = g_fn_shader_prop_to_id(sr, NULL);
            }
        }
    }
    LOGI("aa_hook: types go=%p rt=%p cmd=%p matCls=%p cam=%p ppl=%p ppr=%p tex2d=%p rnd=%p sh=%p mat=%p rb=%p anim=%p",
         g_cls_go, g_cls_rt, g_cls_cmdbuf, g_cls_mat, g_type_camera, g_type_ppl, g_type_ppr,
         g_type_tex2d, g_type_renderer, g_type_shader, g_type_material, g_type_rigidbody, g_type_animator);
}

static void *get_post_process_resources_on_unity_main(void) {
    void *cached = managed_ref_get_alive(&g_cached_ppr_ref);
    if (cached != NULL) return cached;
    ensure_il2cpp_types_on_unity_main();
    if (!g_type_ppr) return NULL;

    if (g_fn_res_find_all) {
        void *arr = g_fn_res_find_all(g_type_ppr, NULL);
        if (arr) {
            uint32_t len = *(uint32_t *) ((uintptr_t) arr + OFF_ARRAY_LENGTH);
            void **elems = (void **) ((uintptr_t) arr + OFF_ARRAY_DATA);
            for (uint32_t i = 0; i < len; i++) {
                if (is_unity_obj_alive(elems[i])) {
                    managed_ref_set(&g_cached_ppr_ref, elems[i]);
                    return elems[i];
                }
            }
        }
    }
    if (g_fn_res_load_type && g_il2cpp_string_new) {
        void *s = g_il2cpp_string_new("PostProcessResources");
        if (s) {
            void *obj = g_fn_res_load_type(s, g_type_ppr, NULL);
            if (is_unity_obj_alive(obj)) {
                managed_ref_set(&g_cached_ppr_ref, obj);
                return obj;
            }
        }
    }
    LOGW("aa_hook: PostProcessResources not found");
    return NULL;
}

// ── 现代工业级 TAA 着色器加载与热切换（Vulkan + GLES3 双后端）──────────────────

static void *ensure_modern_taa_shader_on_unity_main(void) {
    void *sh = managed_ref_get_alive(&g_modern_taa_shader_ref);
    if (sh != NULL) return sh;
    if (g_config.taa_bundle_path[0] == '\0') {
        return NULL;
    }
    if (g_modern_taa_fail_count >= 3) return NULL;
    if (!g_fn_ab_load_file_async || !g_fn_ab_req_get_bundle ||
        !g_fn_ab_load_asset_async || !g_fn_ab_req_get_asset || !g_il2cpp_string_new) {
        LOGW("aa_hook: AssetBundle APIs unavailable, using stock PPv2 TAA shader");
        g_modern_taa_fail_count = 3;
        return NULL;
    }

    ensure_il2cpp_types_on_unity_main();
    if (!g_type_shader) return NULL;

    // 优先复用仍在内存中的 AssetBundle（配合 HideAndDontSave 跨场景永不卸载）
    void *bundle = managed_ref_get_alive(&g_taa_bundle_ref);
    if (bundle == NULL) {
        void *path_str = g_il2cpp_string_new(g_config.taa_bundle_path);
        if (!path_str) { g_modern_taa_fail_count++; return NULL; }
        void *creq = g_fn_ab_load_file_async(path_str, NULL);
        if (!creq) {
            LOGE("aa_hook: AssetBundle.LoadFromFileAsync returned null (%s)", g_config.taa_bundle_path);
            g_modern_taa_fail_count++;
            return NULL;
        }
        bundle = g_fn_ab_req_get_bundle(creq, NULL);
        if (!is_unity_obj_alive(bundle)) {
            LOGE("aa_hook: failed to open modern TAA AssetBundle (%s)", g_config.taa_bundle_path);
            g_modern_taa_fail_count++;
            return NULL;
        }
        protect_asset_from_unload(bundle);
        managed_ref_set(&g_taa_bundle_ref, bundle);
    }

    void *asset_name = g_il2cpp_string_new("ala_modern_taa");
    void *areq = g_fn_ab_load_asset_async(bundle, asset_name, g_type_shader, NULL);
    if (!areq) {
        LOGE("aa_hook: AssetBundle.LoadAssetAsync(ala_modern_taa) returned null");
        g_modern_taa_fail_count++;
        return NULL;
    }
    void *loaded = g_fn_ab_req_get_asset(areq, NULL);
    if (!is_unity_obj_alive(loaded)) {
        LOGE("aa_hook: failed to load Shader 'ala_modern_taa' from bundle");
        g_modern_taa_fail_count++;
        return NULL;
    }
    uint8_t supported = g_fn_shader_is_supported ? g_fn_shader_is_supported(loaded, NULL) : 1;
    if (!supported) {
        LOGE("aa_hook: Modern TAA Shader=%p reported isSupported=0, falling back to stock TAA", loaded);
        g_modern_taa_fail_count = 3;
        return NULL;
    }
    protect_asset_from_unload(loaded);
    managed_ref_set(&g_modern_taa_shader_ref, loaded);
    g_modern_taa_fail_count = 0;
    LOGI("aa_hook: loaded DirectTAA v7 Shader=%p (isSupported=%u, hideFlags=61) from %s",
         loaded, (unsigned) supported, g_config.taa_bundle_path);
    return loaded;
}

static void *ensure_direct_taa_material_on_unity_main(void) {
    void *mat = managed_ref_get_alive(&g_direct_taa_mat_ref);
    if (mat != NULL) {
        g_modern_taa_active = true;
        return mat;
    }
    void *shader = ensure_modern_taa_shader_on_unity_main();
    if (shader == NULL) {
        g_modern_taa_active = false;
        return NULL;
    }
    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_mat || !g_il2cpp_object_new || !g_fn_mat_ctor_shader) {
        g_modern_taa_active = false;
        return NULL;
    }
    void *m = g_il2cpp_object_new(g_cls_mat);
    if (m == NULL) return NULL;
    g_fn_mat_ctor_shader(m, shader, NULL);
    if (!is_unity_obj_alive(m)) {
        LOGE("aa_hook: Material(DirectTAAv7) ctor failed");
        g_modern_taa_active = false;
        return NULL;
    }
    protect_asset_from_unload(m);
    managed_ref_set(&g_direct_taa_mat_ref, m);
    g_modern_taa_active = true;
    LOGI("aa_hook: created DirectTAA v7 Material=%p (hideFlags=61, zero PostProcessLayer)", m);
    return m;
}

static bool is_beautify_active_on_camera(void *cam) {
    if (!is_unity_obj_alive(cam) || !g_fn_comp_get_go || !g_fn_go_get_comp) return false;
    ensure_il2cpp_types_on_unity_main();
    if (!g_type_beautify) return false;
    void *go = g_fn_comp_get_go(cam, NULL);
    if (!is_unity_obj_alive(go)) return false;
    void *btf = g_fn_go_get_comp(go, g_type_beautify, NULL);
    if (!is_unity_obj_alive(btf)) return false;
    if (g_fn_beh_is_active_enabled) {
        return g_fn_beh_is_active_enabled(btf, NULL) != 0;
    }
    return !g_fn_beh_get_enabled || g_fn_beh_get_enabled(btf, NULL) != 0;
}

static void teardown_direct_taa_history_on_unity_main(const char *reason);

static void teardown_standalone_taa_cmd_on_unity_main(const char *reason) {
    void *scam = managed_ref_get_alive(&g_taa_standalone_cam_ref);
    if (scam != NULL && g_taa_standalone_cmd_ref.ptr != NULL && g_fn_cam_remove_cmdbuf) {
        g_fn_cam_remove_cmdbuf(scam, UNITY_CAMERA_EVENT_BEFORE_IMG_FX, g_taa_standalone_cmd_ref.ptr, NULL);
    }
    managed_ref_clear(&g_taa_standalone_cam_ref);
    if (g_taa_standalone_cmd_ref.ptr != NULL) {
        if (g_fn_cmdbuf_release) g_fn_cmdbuf_release(g_taa_standalone_cmd_ref.ptr, NULL);
        managed_ref_clear(&g_taa_standalone_cmd_ref);
        LOGI("aa_hook: standalone DirectTAA CommandBuffer released (reason=%s)", reason);
    }
    // 若仍处于 >100% SSAA 模式，恢复 PresentCamera 直接 Blit(superResRT -> CameraTarget)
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
    g_taa_standalone_active = false;
}

static bool ensure_direct_taa_history_rts_on_unity_main(int w, int h, int fmt, void **out_rt0, void **out_rt1) {
    if (w < 64 || h < 64 || !g_fn_rt_ctor_5 || !g_fn_rt_create || !g_il2cpp_object_new) return false;
    ensure_il2cpp_types_on_unity_main();
    if (!g_cls_rt) return false;

    void *rt0 = managed_ref_get_alive(&g_taa_hist_rt_refs[0]);
    void *rt1 = managed_ref_get_alive(&g_taa_hist_rt_refs[1]);
    bool ok = (rt0 != NULL && rt1 != NULL) &&
              (!g_fn_rt_is_created || (g_fn_rt_is_created(rt0, NULL) && g_fn_rt_is_created(rt1, NULL))) &&
              g_taa_hist_w == w && g_taa_hist_h == h && g_taa_hist_fmt == fmt;

    if (!ok) {
        teardown_direct_taa_history_on_unity_main("resize_or_init");
        for (int i = 0; i < 2; i++) {
            void *rt = g_il2cpp_object_new(g_cls_rt);
            if (rt == NULL) { teardown_direct_taa_history_on_unity_main("oom"); return false; }
            g_fn_rt_ctor_5(rt, w, h, 0, fmt, UNITY_RT_READWRITE_DEFAULT, NULL);
            if (!is_unity_obj_alive(rt)) { teardown_direct_taa_history_on_unity_main("ctor_fail"); return false; }
            if (g_fn_rt_set_aa)         g_fn_rt_set_aa(rt, 1, NULL);
            if (g_fn_rt_set_use_mipmap) g_fn_rt_set_use_mipmap(rt, 0, NULL);
            if (g_fn_rt_set_auto_mips)  g_fn_rt_set_auto_mips(rt, 0, NULL);
            if (g_fn_tex_set_filter)    g_fn_tex_set_filter(rt, 1, NULL); // Bilinear
            if (g_fn_tex_set_wrap)      g_fn_tex_set_wrap(rt, UNITY_TEX_WRAP_CLAMP, NULL);
            if (!g_fn_rt_create(rt, NULL)) {
                if (g_fn_obj_destroy) g_fn_obj_destroy(rt, NULL);
                teardown_direct_taa_history_on_unity_main("create_fail");
                return false;
            }
            protect_asset_from_unload(rt);
            managed_ref_set(&g_taa_hist_rt_refs[i], rt);
        }
        g_taa_hist_w = w;
        g_taa_hist_h = h;
        g_taa_hist_fmt = fmt;
        g_taa_hist_idx = 0;
        g_taa_hist_need_seed = true;
        LOGI("aa_hook: DirectTAA v7 ping-pong history RTs created %dx%d fmt=%d (hideFlags=61)", w, h, fmt);
        rt0 = g_taa_hist_rt_refs[0].ptr;
        rt1 = g_taa_hist_rt_refs[1].ptr;
    }
    *out_rt0 = rt0;
    *out_rt1 = rt1;
    return true;
}

static void tick_direct_taa_perf_telemetry(void *cam, int w, int h, int fmt, const char *path_tag) {
    atomic_fetch_add_explicit(&g_diag_direct_taa_frames, 1, memory_order_relaxed);
    g_fps_window_frames++;
    if (g_fps_window_frames >= 120) {
        uint64_t now = mono_time_ns();
        uint64_t dt_ns = (now > g_fps_window_start_ns) ? (now - g_fps_window_start_ns) : 1;
        double dt_s = (double) dt_ns / 1e9;
        double fps = (double) g_fps_window_frames / dt_s;
        double ms = (dt_s * 1000.0) / (double) g_fps_window_frames;
        atomic_store_explicit(&g_diag_fps_x10, (int) lround(fps * 10.0), memory_order_relaxed);
        if (g_fps_logs_for_cam < 4 || (g_fps_logs_for_cam % 5) == 0) {
            LOGI("aa_hook: DirectTAA v10 perf[%s] cam=%p (%dx%d fmt=%d): %.1f FPS (%.2f ms/frame, preCull=%d dTaa=%d)",
                 path_tag, cam, w, h, fmt, fps, ms,
                 atomic_load_explicit(&g_diag_precull_frames, memory_order_relaxed),
                 atomic_load_explicit(&g_diag_direct_taa_frames, memory_order_relaxed));
        }
        g_fps_logs_for_cam++;
        g_fps_window_start_ns = now;
        g_fps_window_frames = 0;
    }
}

static inline bool can_use_depth_reproj_taa(void) {
    return (g_fn_cam_get_w2c != NULL) && (g_fn_gl_get_gpu_proj != NULL) &&
           (g_fn_mat_set_vec_id != NULL) && (g_prop_id_reproj[0] != 0);
}

static void bind_direct_taa_uniforms(void *taa_mat, void *hist_read, float cockpit_lock) {
    if (g_fn_mat_set_tex_id && g_prop_id_history_tex != 0) {
        g_fn_mat_set_tex_id(taa_mat, g_prop_id_history_tex, hist_read, NULL);
    } else if (g_fn_mat_set_tex_str) {
        g_fn_mat_set_tex_str(taa_mat, g_str_history_tex.ptr, hist_read, NULL);
    }
    if (g_fn_shader_set_global_tex_id && g_prop_id_history_tex != 0) {
        g_fn_shader_set_global_tex_id(g_prop_id_history_tex, hist_read, NULL);
    } else if (g_fn_shader_set_global_tex_str) {
        g_fn_shader_set_global_tex_str(g_str_history_tex.ptr, hist_read, NULL);
    }
    if (g_fn_mat_set_float_id && g_prop_id_viewport_scale != 0) {
        g_fn_mat_set_float_id(taa_mat, g_prop_id_viewport_scale, 1.0f, NULL);
    } else if (g_fn_mat_set_float_str) {
        g_fn_mat_set_float_str(taa_mat, g_str_viewport_scale.ptr, 1.0f, NULL);
    }
    if (g_fn_mat_set_vec_id && g_prop_id_jitter != 0) {
        g_fn_mat_set_vec_id(taa_mat, g_prop_id_jitter, g_curr_jitter_u, g_curr_jitter_v, 0.0f, 0.0f, NULL);
    } else if (g_fn_mat_set_vec_str) {
        g_fn_mat_set_vec_str(taa_mat, g_str_jitter.ptr, g_curr_jitter_u, g_curr_jitter_v, 0.0f, 0.0f, NULL);
    }
    if (g_fn_mat_set_vec_id && g_prop_id_blend_params != 0) {
        g_fn_mat_set_vec_id(taa_mat, g_prop_id_blend_params, 0.86f, 0.50f, cockpit_lock, 0.65f, NULL);
    } else if (g_fn_mat_set_vec_str) {
        g_fn_mat_set_vec_str(taa_mat, g_str_blend_params.ptr, 0.86f, 0.50f, cockpit_lock, 0.65f, NULL);
    }
    if (g_fn_mat_set_vec_id) {
        for (int r = 0; r < 4; r++) {
            if (g_prop_id_reproj[r] != 0) {
                g_fn_mat_set_vec_id(taa_mat, g_prop_id_reproj[r],
                                    g_reproj_rows[r][0], g_reproj_rows[r][1],
                                    g_reproj_rows[r][2], g_reproj_rows[r][3], NULL);
            }
        }
    }
}

static void teardown_direct_taa_history_on_unity_main(const char *reason) {
    bool had_any = false;
    for (int i = 0; i < 2; i++) {
        void *rt = managed_ref_get_alive(&g_taa_hist_rt_refs[i]);
        if (rt != NULL) {
            if (g_fn_rt_release) g_fn_rt_release(rt, NULL);
            if (g_fn_obj_destroy) g_fn_obj_destroy(rt, NULL);
            had_any = true;
        }
        managed_ref_clear(&g_taa_hist_rt_refs[i]);
    }
    managed_ref_clear(&g_taa_hist_cam_ref);
    g_taa_hist_w = 0;
    g_taa_hist_h = 0;
    g_taa_hist_fmt = -1;
    g_taa_hist_idx = 0;
    g_taa_hist_need_seed = true;
    if (had_any) {
        LOGI("aa_hook: DirectTAA history RTs released (reason=%s)", reason);
    }
}

static bool run_direct_taa_blit_on_unity_main(void *src, void *dst) {
    if (src == NULL || !g_fn_rt_get_width || !g_fn_rt_get_height ||
        !g_blit_mat_orig || !g_fn_blit_2) {
        return false;
    }
    void *taa_mat = ensure_direct_taa_material_on_unity_main();
    if (taa_mat == NULL) return false;

    int w = g_fn_rt_get_width(src, NULL);
    int h = g_fn_rt_get_height(src, NULL);
    if (w < 64 || h < 64) return false;
    int fmt = g_fn_rt_get_format ? g_fn_rt_get_format(src, NULL) : UNITY_RT_FORMAT_ARGB32;

    void *rt0 = NULL, *rt1 = NULL;
    if (!ensure_direct_taa_history_rts_on_unity_main(w, h, fmt, &rt0, &rt1)) {
        return false;
    }

    void *main_cam = g_fn_camera_get_main ? g_fn_camera_get_main(NULL) : NULL;
    if (main_cam != managed_ref_get_alive(&g_taa_hist_cam_ref)) {
        managed_ref_set(&g_taa_hist_cam_ref, main_cam);
        g_taa_hist_need_seed = true;
        g_fps_window_start_ns = mono_time_ns();
        g_fps_window_frames = 0;
        g_fps_logs_for_cam = 0;
    }

    void *hist_read  = (g_taa_hist_idx == 0) ? rt0 : rt1;
    void *hist_write = (g_taa_hist_idx == 0) ? rt1 : rt0;

    if (g_taa_hist_need_seed) {
        if (g_fn_copy_texture != NULL) {
            g_fn_copy_texture(src, hist_read, NULL);
        } else {
            g_fn_blit_2(src, hist_read, NULL);
        }
        g_taa_hist_need_seed = false;
    }

    bool use_depth_reproj = can_use_depth_reproj_taa();
    int pass_idx = use_depth_reproj ? 0 : 1;
    bind_direct_taa_uniforms(taa_mat, hist_read, 0.0f);

    // DirectTAA v9 pass=0（直接深度重投影，彻底砍掉车库 MotionVectors Pass 与 RG16F 带宽！）
    if (g_fn_blit_mat_pass) {
        g_fn_blit_mat_pass(src, hist_write, taa_mat, pass_idx, NULL);
    } else {
        g_blit_mat_orig(src, hist_write, taa_mat, NULL);
    }

    // 用 Vulkan vkCmdCopyImage DMA 拷贝替代二次全屏 Fragment Blit
    bool use_copy_tex = false;
    if (g_fn_copy_texture != NULL && is_unity_obj_alive(dst)) {
        int dw = g_fn_rt_get_width(dst, NULL);
        int dh = g_fn_rt_get_height(dst, NULL);
        int df = g_fn_rt_get_format ? g_fn_rt_get_format(dst, NULL) : fmt;
        if (dw == w && dh == h && df == fmt) {
            g_fn_copy_texture(hist_write, dst, NULL);
            use_copy_tex = true;
        }
    }
    if (!use_copy_tex) {
        g_fn_blit_2(hist_write, dst, NULL);
    }
    g_taa_hist_idx ^= 1;

    if (main_cam != managed_ref_get_alive(&g_dtaa_logged_cam_ref)) {
        managed_ref_set(&g_dtaa_logged_cam_ref, main_cam);
        LOGI("aa_hook: DirectTAA v10 active[beautify] on cam=%p (%dx%d fmt=%d pass=%d depthReproj=%d copyTex=%d)",
             main_cam, w, h, fmt, pass_idx, use_depth_reproj ? 1 : 0, use_copy_tex ? 1 : 0);
    }

    tick_direct_taa_perf_telemetry(main_cam, w, h, fmt, "beautify");
    return true;
}

// 赛道独立 DirectTAA v7 管线（当主相机无 Beautify 或 Beautify 被赛道禁用时自动接管）：
// MainCamera(targetTexture=sceneRT) -> BeforeImageEffects CommandBuffer(DirectTAA v7 pass=1 -> histWrite)
// -> PresentCamera(AfterEverything CommandBuffer: Blit(histWrite -> CameraTarget))。
// 零 Beautify 依赖、零 PostProcessLayer 开销，覆盖 100% 赛道/回放/拍照相机！
static bool prepare_standalone_direct_taa_frame_on_unity_main(void *cam) {
    if (!g_taa_standalone_active) return false;
    void *scene_rt = managed_ref_get_alive(&g_ssaa_rt_ref);
    void *pcam     = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    void *pcmd     = g_ssaa_cmd_ref.ptr;
    void *taa_mat  = ensure_direct_taa_material_on_unity_main();
    if (!scene_rt || !pcam || !pcmd || !taa_mat) return false;
    if (!g_fn_cmdbuf_ctor || !g_fn_cmdbuf_clear || !g_fn_cmdbuf_blit_rti ||
        !g_fn_cmdbuf_blit_rti_mat_pass || !g_fn_rti_ctor_tex || !g_fn_rti_ctor_builtin ||
        !g_fn_cam_add_cmdbuf || !g_il2cpp_object_new) {
        return false;
    }

    int w = g_ssaa_rt_w;
    int h = g_ssaa_rt_h;
    int fmt = (g_ssaa_rt_fmt >= 0) ? g_ssaa_rt_fmt : UNITY_RT_FORMAT_ARGB32;
    void *rt0 = NULL, *rt1 = NULL;
    if (!ensure_direct_taa_history_rts_on_unity_main(w, h, fmt, &rt0, &rt1)) {
        return false;
    }

    if (cam != managed_ref_get_alive(&g_taa_hist_cam_ref)) {
        managed_ref_set(&g_taa_hist_cam_ref, cam);
        g_taa_hist_need_seed = true;
        g_fps_window_start_ns = mono_time_ns();
        g_fps_window_frames = 0;
        g_fps_logs_for_cam = 0;
    }

    // 确保主相机上挂好了 BeforeImageEffects CommandBuffer（_CameraMotionVectorsTexture 在此处 100% 存活）
    void *prev_scam = managed_ref_get_alive(&g_taa_standalone_cam_ref);
    if (g_taa_standalone_cmd_ref.ptr == NULL || prev_scam != cam) {
        if (prev_scam != NULL && g_taa_standalone_cmd_ref.ptr != NULL && g_fn_cam_remove_cmdbuf) {
            g_fn_cam_remove_cmdbuf(prev_scam, UNITY_CAMERA_EVENT_BEFORE_IMG_FX, g_taa_standalone_cmd_ref.ptr, NULL);
        }
        if (g_taa_standalone_cmd_ref.ptr == NULL) {
            ensure_il2cpp_types_on_unity_main();
            if (!g_cls_cmdbuf) return false;
            void *cmd = g_il2cpp_object_new(g_cls_cmdbuf);
            if (!cmd) return false;
            g_fn_cmdbuf_ctor(cmd, NULL);
            managed_ref_set(&g_taa_standalone_cmd_ref, cmd);
        }
        g_fn_cam_add_cmdbuf(cam, UNITY_CAMERA_EVENT_BEFORE_IMG_FX, g_taa_standalone_cmd_ref.ptr, NULL);
        managed_ref_set(&g_taa_standalone_cam_ref, cam);
    }

    void *hist_read  = (g_taa_hist_idx == 0) ? rt0 : rt1;
    void *hist_write = (g_taa_hist_idx == 0) ? rt1 : rt0;

    bool use_depth_reproj = can_use_depth_reproj_taa() &&
                            (g_fn_cmdbuf_set_global_tex_sub != NULL) && (g_prop_id_depth_tex != 0);
    int pass_idx = use_depth_reproj ? 0 : 1;

    bind_direct_taa_uniforms(taa_mat, hist_read, use_depth_reproj ? 1.0f : 0.0f);

    unity_rti_t rti_scene, rti_read, rti_write, rti_target;
    memset(&rti_scene,  0, sizeof(rti_scene));
    memset(&rti_read,   0, sizeof(rti_read));
    memset(&rti_write,  0, sizeof(rti_write));
    memset(&rti_target, 0, sizeof(rti_target));
    g_fn_rti_ctor_tex(&rti_scene, scene_rt, NULL);
    g_fn_rti_ctor_tex(&rti_read,  hist_read, NULL);
    g_fn_rti_ctor_tex(&rti_write, hist_write, NULL);
    g_fn_rti_ctor_builtin(&rti_target, UNITY_BUILTIN_RT_CAMERA_TARGET, NULL);

    void *tcmd = g_taa_standalone_cmd_ref.ptr;
    g_fn_cmdbuf_clear(tcmd, NULL);
    if (g_fn_cmdbuf_set_global_tex_id && g_prop_id_history_tex != 0) {
        g_fn_cmdbuf_set_global_tex_id(tcmd, g_prop_id_history_tex, &rti_read, NULL);
    }
    if (use_depth_reproj) {
        // 直接把 sceneRT 自带的 24-bit 硬件深度绑到 _CameraDepthTexture：
        // 彻底免去 1,939 物体的 Depth Pre-Pass 与 224 物体的 MotionVectors Pass！
        g_fn_cmdbuf_set_global_tex_sub(tcmd, g_prop_id_depth_tex, &rti_scene, UNITY_RT_SUB_DEPTH, NULL);
    }
    if (g_taa_hist_need_seed) {
        g_fn_cmdbuf_blit_rti(tcmd, &rti_scene, &rti_read, NULL);
        g_taa_hist_need_seed = false;
    }
    g_fn_cmdbuf_blit_rti_mat_pass(tcmd, &rti_scene, &rti_write, taa_mat, pass_idx, NULL);

    // PresentCamera 直接将 hist_write 呈现到 Backbuffer（零二次拷贝！）
    g_fn_cmdbuf_clear(pcmd, NULL);
    g_fn_cmdbuf_blit_rti(pcmd, &rti_write, &rti_target, NULL);

    if (cam != managed_ref_get_alive(&g_dtaa_logged_cam_ref)) {
        managed_ref_set(&g_dtaa_logged_cam_ref, cam);
        LOGI("aa_hook: DirectTAA v10 active[standalone] on cam=%p (%dx%d fmt=%d pass=%d zeroPrepass=%d)",
             cam, w, h, fmt, pass_idx, use_depth_reproj ? 1 : 0);
    }
    return true;
}

static bool sync_modern_taa_shader_on_ppr(void *ppr, bool use_modern) {
    if (!is_unity_obj_alive(ppr)) return false;
    void *shaders = *(void **) ((uintptr_t) ppr + OFF_PPR_SHADERS);
    if (shaders == NULL) return false;

    void **taa_slot = (void **) ((uintptr_t) shaders + OFF_PPR_SHADERS_TAA);
    void *cur = *taa_slot;

    if (use_modern) {
        void *modern = ensure_modern_taa_shader_on_unity_main();
        if (modern == NULL) {
            g_modern_taa_active = false;
            return false;
        }
        if (managed_ref_get_alive(&g_orig_taa_shader_ref) == NULL && is_unity_obj_alive(cur) && cur != modern) {
            managed_ref_set(&g_orig_taa_shader_ref, cur);
        }
        if (cur != modern) {
            *taa_slot = modern;
            LOGI("aa_hook: swapped PostProcessResources.shaders.temporalAntialiasing -> ModernTAA (%p)", modern);
        }
        g_modern_taa_active = true;
        return true;
    } else {
        void *orig = managed_ref_get_alive(&g_orig_taa_shader_ref);
        if (orig != NULL && cur != orig) {
            *taa_slot = orig;
            LOGI("aa_hook: restored stock PostProcessResources.shaders.temporalAntialiasing (%p)", orig);
        }
        g_modern_taa_active = false;
        return false;
    }
}

// ── 渲染分辨率覆盖（50%..100% Backbuffer + 101%..200% 原生 Backbuffer + RT 超采）──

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
        // 对齐游戏横屏方向（确保宽 >= 高）
        if (sw >= sh && nw < nh) {
            int tmp = nw; nw = nh; nh = tmp;
        }
        g_native_w = nw;
        g_native_h = nh;
        LOGI("aa_hook: native display resolution=%dx%d (current screen=%dx%d)",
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
                LOGI("aa_hook: restored game resolution via applyChosenResolution(%d)", chosen);
            } else if (g_orig_screen_w >= 64 && g_orig_screen_h >= 64) {
                g_fn_screen_set_res(g_orig_screen_w, g_orig_screen_h, 1, NULL);
                LOGI("aa_hook: restored initial screen resolution %dx%d", g_orig_screen_w, g_orig_screen_h);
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
            LOGI("aa_hook: Screen.SetResolution %dx%d -> %dx%d (override=%d%%, bb=%d%%, native=%dx%d)",
                 cur_w, cur_h, target_w, target_h, pct, bb_pct, g_native_w, g_native_h);
        } else {
            g_res_override_was_applied = true;
        }
    }
}

// ── 持久化真 SSAA（superResRT + PresentCamera + CommandBuffer.Blit）─────────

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

static void unbind_all_ssaa_overlay_cams(void *rt_alive) {
    for (int i = 0; i < SSAA_MAX_OVERLAY_CAMS; i++) {
        void *ocam = managed_ref_get_alive(&g_ssaa_overlay_cam_refs[i]);
        if (ocam != NULL && g_fn_cam_set_target_tex) {
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(ocam, NULL) == rt_alive) {
                g_fn_cam_set_target_tex(ocam, NULL, NULL);
            }
        }
        managed_ref_clear(&g_ssaa_overlay_cam_refs[i]);
    }
}

static void teardown_ssaa_on_unity_main(const char *reason) {
    // 铁律：先解绑所有相机（主相机 + 叠加相机）targetTexture，再 RemoveCommandBuffer，最后 Release/Destroy RT
    // 全部经 managed_ref_get_alive 取回，彻底免疫 Boehm GC 回收复用！
    void *bound_cam = managed_ref_get_alive(&g_ssaa_bound_cam_ref);
    void *rt_alive  = managed_ref_get_alive(&g_ssaa_rt_ref);
    unbind_all_ssaa_overlay_cams(rt_alive);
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
        LOGI("aa_hook: SSAA torn down (reason=%s)", reason);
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
    void *name = g_il2cpp_string_new("__AlaSSAA_PresentCam");
    g_fn_go_ctor_name(go, name, NULL);
    if (!is_unity_obj_alive(go)) return false;
    g_fn_obj_dont_destroy(go, NULL);

    void *pcam = g_fn_go_add_comp(go, g_type_camera, NULL);
    if (!is_unity_obj_alive(pcam)) return false;

    if (g_fn_cam_set_culling_mask) g_fn_cam_set_culling_mask(pcam, 0, NULL);
    if (g_fn_cam_set_target_tex)   g_fn_cam_set_target_tex(pcam, NULL, NULL);
    // ClearFlags=Nothing: 随后 CommandBuffer.Blit 全屏覆写 Backbuffer，省去每帧 1 次无意义全屏 Clear 写带宽！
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
    LOGI("aa_hook: created persistent PresentCamera go=%p cam=%p", go, pcam);
    return true;
}

// 将依赖主相机画面作为底图的叠加相机（clearFlags == Depth(3) / Nothing(4)，如 level1
// 车手选择界面的 AnimatedDriversMenuCluster/Camera，depth=0.0, HDR=True, clear=Nothing）
// 同样绑定到同一张 superResRT，并把 PresentCamera.depth 移至所有叠加相机之后：
// 防止叠加相机在独立空黑 HDR 缓冲上渲染并覆盖掉 PresentCamera 已输出到 Backbuffer 的车库底图！
static void sync_ssaa_overlay_cameras(void *main_cam, void *pcam, void *cur_rt, bool cam_hdr) {
    float max_depth = g_fn_cam_get_depth ? g_fn_cam_get_depth(main_cam, NULL) : 0.0f;

    // 先清理已失效/已禁用的旧叠加相机引用
    bool has_bound_overlay = false;
    for (int i = 0; i < SSAA_MAX_OVERLAY_CAMS; i++) {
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

    // 快速路径：仅有 MainCamera + PresentCamera 时无需分配 Camera[] 数组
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

                // 绑定到同一张 superResRT，并同步 HDR/MSAA 防止 Unity 另开空白 HDR RT
                if (g_fn_cam_set_allow_msaa) g_fn_cam_set_allow_msaa(c, 0, NULL);
                if (g_fn_cam_set_allow_hdr)  g_fn_cam_set_allow_hdr(c, cam_hdr ? 1 : 0, NULL);
                if (tt != cur_rt) {
                    g_fn_cam_set_target_tex(c, cur_rt, NULL);
                    // 记录到 GCHandle 槽位以便退出/卸载时安全解绑
                    bool recorded = false;
                    for (int s = 0; s < SSAA_MAX_OVERLAY_CAMS; s++) {
                        if (g_ssaa_overlay_cam_refs[s].ptr == c) { recorded = true; break; }
                    }
                    if (!recorded) {
                        for (int s = 0; s < SSAA_MAX_OVERLAY_CAMS; s++) {
                            if (g_ssaa_overlay_cam_refs[s].ptr == NULL) {
                                managed_ref_set(&g_ssaa_overlay_cam_refs[s], c);
                                break;
                            }
                        }
                    }
                    LOGI("aa_hook: bound SSAA overlay cam=%p (depth=%.1f clear=%d) to shared superResRT",
                         c, d, cf);
                }
                if (d > max_depth) max_depth = d;
            }
        }
    }

    float want_present_depth = max_depth + 0.5f;
    if (pcam != NULL && g_fn_cam_set_depth && fabsf(g_present_cam_depth - want_present_depth) > 0.01f) {
        g_fn_cam_set_depth(pcam, want_present_depth, NULL);
        g_present_cam_depth = want_present_depth;
        LOGI("aa_hook: updated PresentCamera depth -> %.1f", want_present_depth);
    }
}

static float compute_effective_ssaa_scale(int res_pct) {
    // SSAA RT 仅在「覆盖渲染分辨率 > 100%」时启用；常规 50%~100% 零 SSAA 零开销
    float over100 = (res_pct > 100) ? ((float) res_pct / 100.0f) : 1.0f;
    if (over100 > 2.0f) over100 = 2.0f;
    return over100;
}

static void sync_ssaa_on_camera(void *cam, int res_pct, bool force_scene_rt) {
    float scale = compute_effective_ssaa_scale(res_pct);
    if (scale <= 1.01f && !force_scene_rt) {
        if (g_ssaa_rt_ref.ptr != NULL || g_ssaa_bound_cam_ref.ptr != NULL) {
            teardown_ssaa_on_unity_main("no_ssaa");
        }
        return;
    }
    if (scale < 1.0f) scale = 1.0f;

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

    // 决定 RT 格式：匹配相机 HDR 时优先 32-bit RGB111110Float (fmt=22，带宽比 64-bit DefaultHDR 省一半！)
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
        teardown_ssaa_on_unity_main("rebuild");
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
            LOGE("aa_hook: superResRT.Create() failed (%dx%d fmt=%d)", tw, th, fmt);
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

        unity_rti_t src_rti;
        unity_rti_t dst_rti;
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

        LOGI("aa_hook: SSAA RT ready %dx%d (screen=%dx%d scale=%.2fx fmt=%d maxTex=%d)",
             tw, th, sw, sh, scale, fmt, max_tex);
    }

    // 绑定到当前 3D 主相机（若切换了场景/相机，先安全解绑旧相机）
    void *prev_bound = managed_ref_get_alive(&g_ssaa_bound_cam_ref);
    if (prev_bound != cam) {
        if (prev_bound != NULL) {
            if (!g_fn_cam_get_target_tex || g_fn_cam_get_target_tex(prev_bound, NULL) == cur_rt) {
                g_fn_cam_set_target_tex(prev_bound, NULL, NULL);
            }
        }
        if (g_fn_cam_set_allow_msaa) {
            g_fn_cam_set_allow_msaa(cam, 0, NULL);
        }
        g_fn_cam_set_target_tex(cam, cur_rt, NULL);
        managed_ref_set(&g_ssaa_bound_cam_ref, cam);

        float main_depth = g_fn_cam_get_depth ? g_fn_cam_get_depth(cam, NULL) : 0.0f;
        if (g_fn_cam_set_depth && pcam) {
            g_fn_cam_set_depth(pcam, main_depth + 0.5f, NULL);
            g_present_cam_depth = main_depth + 0.5f;
        }
        set_present_cam_enabled(true);

        LOGI("aa_hook: bound SSAA RT %dx%d to cam=%p (presentDepth=%.1f)",
             g_ssaa_rt_w, g_ssaa_rt_h, cam, main_depth + 0.5f);
    } else {
        if (g_fn_cam_get_target_tex && g_fn_cam_get_target_tex(cam, NULL) != cur_rt) {
            g_fn_cam_set_target_tex(cam, cur_rt, NULL);
        }
        set_present_cam_enabled(true);
    }

    // 同步绑定所有活跃叠加相机（如车手选择界面的 AnimatedDriversMenuCluster/Camera）到同一 superResRT
    sync_ssaa_overlay_cameras(cam, pcam, cur_rt,
                              fmt == UNITY_RT_FORMAT_RGB111110FLOAT || fmt == UNITY_RT_FORMAT_DEFAULT_HDR);
}

// ── PPv2 SMAA / 现代工业 TAA 同步 ────────────────────────────────────────────

static void sync_ppv2_on_camera(void *cam, int mode, int res_pct, unsigned int gen) {
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    if (!is_unity_obj_alive(cam) || cam == pcam) return;
    if (!g_fn_comp_get_go || !g_fn_go_get_comp || !g_fn_beh_set_enabled) return;

    bool want_ppv2 = mode_uses_ppv2(mode);
    int want_msaa = mode_to_msaa_samples(mode);
    bool allow_hw_msaa = (want_msaa > 0) && (compute_effective_ssaa_scale(res_pct) <= 1.01f);

    void *last_cam = managed_ref_get_alive(&g_last_cam_ref);
    if (cam == last_cam && gen == g_last_ppl_gen) {
        // 每帧守护 depthTextureMode 与 allowMSAA：
        // DirectTAA v9 走零 Depth Pre-Pass + 零 MotionVectors Pass 深度重投影：
        // 赛道(standalone)强制 depthMode=0，车库(beautify)仅保留 Depth(1) 并剥离 MotionVectors(4)！
        if (mode_uses_taa(mode) && g_fn_cam_get_depth_mode && g_fn_cam_set_depth_mode) {
            int dm = g_fn_cam_get_depth_mode(cam, NULL);
            if (can_use_depth_reproj_taa()) {
                int want_dm = g_taa_standalone_active ? UNITY_DEPTH_MODE_NONE : UNITY_DEPTH_MODE_DEPTH;
                if (dm != want_dm) {
                    g_fn_cam_set_depth_mode(cam, want_dm, NULL);
                }
            } else if ((dm & UNITY_DEPTH_MODE_DEPTH_MV) != UNITY_DEPTH_MODE_DEPTH_MV) {
                g_fn_cam_set_depth_mode(cam, dm | UNITY_DEPTH_MODE_DEPTH_MV, NULL);
            }
        }
        if (want_ppv2 && g_fn_cam_get_allow_msaa && g_fn_cam_set_allow_msaa) {
            uint8_t cur_msaa = g_fn_cam_get_allow_msaa(cam, NULL);
            uint8_t target_msaa = allow_hw_msaa ? 1 : 0;
            if (cur_msaa != target_msaa) {
                g_fn_cam_set_allow_msaa(cam, target_msaa, NULL);
            }
        }
        return;
    }

    ensure_il2cpp_types_on_unity_main();
    if (!g_type_ppl) {
        managed_ref_set(&g_last_cam_ref, cam);
        g_last_ppl_gen = gen;
        return;
    }

    void *go = g_fn_comp_get_go(cam, NULL);
    if (!is_unity_obj_alive(go)) return;

    void *ppl = g_fn_go_get_comp(go, g_type_ppl, NULL);
    bool ppl_alive = is_unity_obj_alive(ppl);

    if (want_ppv2) {
        if (!ppl_alive) {
            if (!g_fn_go_add_comp) {
                managed_ref_set(&g_last_cam_ref, cam);
                g_last_ppl_gen = gen;
                return;
            }
            ppl = g_fn_go_add_comp(go, g_type_ppl, NULL);
            ppl_alive = is_unity_obj_alive(ppl);
            if (!ppl_alive) {
                LOGW("aa_hook: AddComponent(PostProcessLayer) failed on cam=%p", cam);
                managed_ref_set(&g_last_cam_ref, cam);
                g_last_ppl_gen = gen;
                return;
            }
            LOGI("aa_hook: attached PostProcessLayer=%p to main camera=%p", ppl, cam);
        }

        void *ppr = *(void **) ((uintptr_t) ppl + OFF_PPL_RESOURCES);
        if (!is_unity_obj_alive(ppr)) {
            ppr = get_post_process_resources_on_unity_main();
            if (ppr && g_fn_ppl_init) {
                g_fn_ppl_init(ppl, ppr, NULL);
            } else {
                LOGW("aa_hook: cannot init PostProcessLayer without PostProcessResources");
                managed_ref_set(&g_last_cam_ref, cam);
                g_last_ppl_gen = gen;
                return;
            }
        }

        // 切入 TAA 时注入现代工业 TAA Shader；非 TAA 时还原原版着色器
        bool using_modern = sync_modern_taa_shader_on_ppr(ppr, mode_uses_taa(mode));

        *(int32_t *) ((uintptr_t) ppl + OFF_PPL_VOLUME_LAYER) = 0;
        *(uint8_t *) ((uintptr_t) ppl + OFF_PPL_STOP_NAN) = 1;
        *(uint8_t *) ((uintptr_t) ppl + OFF_PPL_FINAL_BLIT_TARGET) = 0;

        if (mode_uses_taa(mode)) {
            // 低开销纯 ModernTAA v3（1x 无 MSAA，零离屏 MSAA DRAM Resolve）+ 透明物体抖动：
            // 配合静态网格 Camera MV 瘦身，以极低 GPU 带宽开销实现 8 帧 Halton 亚像素超采。
            if (g_fn_cam_set_allow_msaa) {
                g_fn_cam_set_allow_msaa(cam, 0, NULL);
            }
            if (g_fn_cam_get_depth_mode && g_fn_cam_set_depth_mode) {
                int dm = g_fn_cam_get_depth_mode(cam, NULL);
                g_fn_cam_set_depth_mode(cam, dm | UNITY_DEPTH_MODE_DEPTH_MV, NULL);
            }
            *(int32_t *) ((uintptr_t) ppl + OFF_PPL_AA_MODE) = 3; // TemporalAntialiasing
            void *taa = *(void **) ((uintptr_t) ppl + OFF_PPL_TAA);
            if (taa != NULL) {
                if (using_modern) {
                    *(float *) ((uintptr_t) taa + OFF_TAA_JITTER_SPREAD) = 0.75f;
                    *(float *) ((uintptr_t) taa + OFF_TAA_SHARPNESS) = 0.0f;
                    *(float *) ((uintptr_t) taa + OFF_TAA_STATIONARY_BLENDING) = 0.95f;
                    *(float *) ((uintptr_t) taa + OFF_TAA_MOTION_BLENDING) = 0.74f;
                } else {
                    *(float *) ((uintptr_t) taa + OFF_TAA_JITTER_SPREAD) = 0.65f;
                    *(float *) ((uintptr_t) taa + OFF_TAA_SHARPNESS) = 0.0f;
                    *(float *) ((uintptr_t) taa + OFF_TAA_STATIONARY_BLENDING) = 0.90f;
                    *(float *) ((uintptr_t) taa + OFF_TAA_MOTION_BLENDING) = 0.55f;
                }
            }
        } else {
            if (g_fn_cam_set_allow_msaa) {
                g_fn_cam_set_allow_msaa(cam, allow_hw_msaa ? 1 : 0, NULL);
            }
            *(int32_t *) ((uintptr_t) ppl + OFF_PPL_AA_MODE) = 2; // SMAA
            void *smaa = *(void **) ((uintptr_t) ppl + OFF_PPL_SMAA);
            if (smaa != NULL) {
                *(int32_t *) ((uintptr_t) smaa + OFF_SMAA_QUALITY) = 2; // High
            }
        }

        if (g_fn_beh_get_enabled && g_fn_beh_get_enabled(ppl, NULL)) {
            g_fn_beh_set_enabled(ppl, 0, NULL);
        }
        g_fn_beh_set_enabled(ppl, 1, NULL);
        if (mode_uses_taa(mode) && g_fn_ppl_reset_history) {
            g_fn_ppl_reset_history(ppl, NULL);
        }
        managed_ref_set(&g_managed_ppl_ref, ppl);

        LOGI("aa_hook: configured PPv2 on cam=%p ppl=%p mode=%d (aa=%d, hwMSAA=%d, modernTAA=%d)",
             cam, ppl, mode, *(int32_t *) ((uintptr_t) ppl + OFF_PPL_AA_MODE),
             allow_hw_msaa ? want_msaa : 0, using_modern ? 1 : 0);
    } else {
        void *ppr = managed_ref_get_alive(&g_cached_ppr_ref);
        if (ppr != NULL && g_modern_taa_active && !mode_uses_taa(mode)) {
            sync_modern_taa_shader_on_ppr(ppr, false);
        }
        if (mode_uses_taa(mode)) {
            if (g_fn_cam_set_allow_msaa) g_fn_cam_set_allow_msaa(cam, 0, NULL);
            if (g_fn_cam_get_depth_mode && g_fn_cam_set_depth_mode) {
                int dm = g_fn_cam_get_depth_mode(cam, NULL);
                if (can_use_depth_reproj_taa()) {
                    int want_dm = g_taa_standalone_active ? UNITY_DEPTH_MODE_NONE : UNITY_DEPTH_MODE_DEPTH;
                    if (dm != want_dm) g_fn_cam_set_depth_mode(cam, want_dm, NULL);
                } else {
                    g_fn_cam_set_depth_mode(cam, dm | UNITY_DEPTH_MODE_DEPTH_MV, NULL);
                }
            }
            ensure_direct_taa_material_on_unity_main();
        } else {
            teardown_standalone_taa_cmd_on_unity_main("non_taa");
            teardown_direct_taa_history_on_unity_main("non_taa");
            g_modern_taa_active = false;
            if (g_fn_cam_set_allow_msaa) {
                bool allow_msaa = (compute_effective_ssaa_scale(res_pct) <= 1.01f);
                g_fn_cam_set_allow_msaa(cam, allow_msaa ? 1 : 0, NULL);
            }
        }
        void *prev_ppl = managed_ref_get_alive(&g_managed_ppl_ref);
        if (ppl_alive && (ppl == prev_ppl || (g_fn_beh_get_enabled && g_fn_beh_get_enabled(ppl, NULL)))) {
            *(int32_t *) ((uintptr_t) ppl + OFF_PPL_AA_MODE) = 0;
            g_fn_beh_set_enabled(ppl, 0, NULL);
            LOGI("aa_hook: disabled PPv2 on cam=%p ppl=%p (mode=%d)", cam, ppl, mode);
        }
        if (prev_ppl != NULL && prev_ppl != ppl) {
            *(int32_t *) ((uintptr_t) prev_ppl + OFF_PPL_AA_MODE) = 0;
            g_fn_beh_set_enabled(prev_ppl, 0, NULL);
        }
        managed_ref_clear(&g_managed_ppl_ref);
    }

    managed_ref_set(&g_last_cam_ref, cam);
    g_last_ppl_gen = gen;
}

// ── 场景贴图过滤（Trilinear + Aniso16）+ 方向盘 SDF 微调 + 静态网格 Camera MV 瘦身 ──

static bool il2cpp_str_contains_ascii(void *il2cpp_str, const char *needle) {
    if (il2cpp_str == NULL || needle == NULL) return false;
    int32_t len = *(int32_t *) ((uintptr_t) il2cpp_str + 0x10);
    if (len <= 0 || len > 512) return false;
    const uint16_t *chars = (const uint16_t *) ((uintptr_t) il2cpp_str + 0x14);
    size_t nlen = strlen(needle);
    if (nlen == 0 || (size_t) len < nlen) return false;
    for (int32_t i = 0; i <= len - (int32_t) nlen; i++) {
        bool match = true;
        for (size_t j = 0; j < nlen; j++) {
            uint16_t c = chars[i + (int32_t) j];
            if (c != (uint16_t) (unsigned char) needle[j]) {
                match = false;
                break;
            }
        }
        if (match) return true;
    }
    return false;
}

static void sync_steering_sdf_dilate_on_unity_main(bool enable) {
    if (!g_fn_mat_has_prop_str || !g_fn_mat_get_float_str || !g_fn_mat_set_float_str || !g_il2cpp_string_new) {
        return;
    }
    void *prop_str = g_il2cpp_string_new("_FaceDilate");
    void *soft_str = g_il2cpp_string_new("_OutlineSoftness");
    void *persp_str = g_il2cpp_string_new("_PerspectiveFilter");
    if (prop_str == NULL) return;

    if (!enable) {
        int restored = 0;
        for (int i = 0; i < SDF_MAT_SLOTS; i++) {
            void *mat = managed_ref_get_alive(&g_sdf_mats[i].mat_ref);
            if (mat != NULL && g_sdf_mats[i].applied) {
                g_fn_mat_set_float_str(mat, prop_str, g_sdf_mats[i].orig_dilate, NULL);
                if (g_sdf_mats[i].has_softness && soft_str != NULL) {
                    g_fn_mat_set_float_str(mat, soft_str, g_sdf_mats[i].orig_softness, NULL);
                }
                if (g_sdf_mats[i].has_persp && persp_str != NULL) {
                    g_fn_mat_set_float_str(mat, persp_str, g_sdf_mats[i].orig_persp, NULL);
                }
                restored++;
            }
            managed_ref_clear(&g_sdf_mats[i].mat_ref);
            g_sdf_mats[i].applied = false;
            g_sdf_mats[i].has_softness = false;
            g_sdf_mats[i].has_persp = false;
        }
        atomic_store_explicit(&g_diag_sdf_mats, 0, memory_order_relaxed);
        if (restored > 0) {
            LOGI("aa_hook: restored steering wheel SDF params on %d material(s)", restored);
        }
        return;
    }

    ensure_il2cpp_types_on_unity_main();
    if (!g_type_material || !g_fn_res_find_all || !g_fn_obj_get_name) return;

    void *arr = g_fn_res_find_all(g_type_material, NULL);
    if (arr == NULL) return;
    uint32_t len = *(uint32_t *) ((uintptr_t) arr + OFF_ARRAY_LENGTH);
    void **elems = (void **) ((uintptr_t) arr + OFF_ARRAY_DATA);
    int active_cnt = 0;
    int newly_touched = 0;

    for (uint32_t i = 0; i < len; i++) {
        void *mat = elems[i];
        if (!is_unity_obj_alive(mat)) continue;
        void *name = g_fn_obj_get_name(mat, NULL);
        if (!il2cpp_str_contains_ascii(name, "BentonSans") ||
            !il2cpp_str_contains_ascii(name, "LCD")) {
            continue;
        }
        if (!g_fn_mat_has_prop_str(mat, prop_str, NULL)) continue;

        int slot = -1;
        for (int s = 0; s < SDF_MAT_SLOTS; s++) {
            void *existing = managed_ref_get_alive(&g_sdf_mats[s].mat_ref);
            if (existing == mat) { slot = s; break; }
            if (existing == NULL && slot < 0) slot = s;
        }
        if (slot < 0) continue;

        if (g_sdf_mats[slot].mat_ref.ptr != mat) {
            managed_ref_set(&g_sdf_mats[slot].mat_ref, mat);
            g_sdf_mats[slot].orig_dilate = g_fn_mat_get_float_str(mat, prop_str, NULL);
            g_sdf_mats[slot].has_softness = (soft_str != NULL && g_fn_mat_has_prop_str(mat, soft_str, NULL));
            g_sdf_mats[slot].orig_softness = g_sdf_mats[slot].has_softness
                                             ? g_fn_mat_get_float_str(mat, soft_str, NULL) : 0.0f;
            g_sdf_mats[slot].has_persp = (persp_str != NULL && g_fn_mat_has_prop_str(mat, persp_str, NULL));
            g_sdf_mats[slot].orig_persp = g_sdf_mats[slot].has_persp
                                          ? g_fn_mat_get_float_str(mat, persp_str, NULL) : 0.875f;
            g_sdf_mats[slot].applied = false;
        }
        bool changed = false;
        float target = (g_sdf_mats[slot].orig_dilate < STEERING_SDF_TARGET_DILATE)
                       ? STEERING_SDF_TARGET_DILATE : g_sdf_mats[slot].orig_dilate;
        float cur = g_fn_mat_get_float_str(mat, prop_str, NULL);
        if (fabsf(cur - target) > 0.001f) {
            g_fn_mat_set_float_str(mat, prop_str, target, NULL);
            changed = true;
        }
        if (g_sdf_mats[slot].has_softness && soft_str != NULL) {
            float target_s = (g_sdf_mats[slot].orig_softness < STEERING_SDF_TARGET_SOFTNESS)
                             ? STEERING_SDF_TARGET_SOFTNESS : g_sdf_mats[slot].orig_softness;
            float cur_s = g_fn_mat_get_float_str(mat, soft_str, NULL);
            if (fabsf(cur_s - target_s) > 0.001f) {
                g_fn_mat_set_float_str(mat, soft_str, target_s, NULL);
                changed = true;
            }
        }
        if (g_sdf_mats[slot].has_persp && persp_str != NULL) {
            float target_p = (g_sdf_mats[slot].orig_persp > STEERING_SDF_TARGET_PERSP)
                             ? STEERING_SDF_TARGET_PERSP : g_sdf_mats[slot].orig_persp;
            float cur_p = g_fn_mat_get_float_str(mat, persp_str, NULL);
            if (fabsf(cur_p - target_p) > 0.001f) {
                g_fn_mat_set_float_str(mat, persp_str, target_p, NULL);
                changed = true;
            }
        }
        if (changed) newly_touched++;
        g_sdf_mats[slot].applied = true;
        active_cnt++;
    }
    atomic_store_explicit(&g_diag_sdf_mats, active_cnt, memory_order_relaxed);
    if (newly_touched > 0) {
        LOGI("aa_hook: steering wheel SDF tuned -> dilate=%.2f softness=%.2f persp=%.2f on %d/%d LCD material(s)",
             STEERING_SDF_TARGET_DILATE, STEERING_SDF_TARGET_SOFTNESS, STEERING_SDF_TARGET_PERSP,
             newly_touched, active_cnt);
    }
}

static void upgrade_scene_textures_and_mv_on_unity_main(int mode) {
    ensure_il2cpp_types_on_unity_main();

    if (mode_upgrades_textures(mode) && g_type_tex2d &&
        g_fn_res_find_all && g_fn_tex_get_mips && g_fn_tex_set_filter && g_fn_tex_set_aniso) {
        void *arr = g_fn_res_find_all(g_type_tex2d, NULL);
        if (arr) {
            uint32_t len = *(uint32_t *) ((uintptr_t) arr + OFF_ARRAY_LENGTH);
            void **elems = (void **) ((uintptr_t) arr + OFF_ARRAY_DATA);
            int mip_total = 0;
            int upgraded = 0;
            for (uint32_t i = 0; i < len; i++) {
                void *tex = elems[i];
                if (!is_unity_obj_alive(tex)) continue;
                int mips = g_fn_tex_get_mips(tex, NULL);
                if (mips <= 1) continue;
                mip_total++;
                bool touched = false;
                int fm = g_fn_tex_get_filter ? g_fn_tex_get_filter(tex, NULL) : 1;
                if (fm == 1) {
                    g_fn_tex_set_filter(tex, 2, NULL);
                    touched = true;
                }
                int aniso = g_fn_tex_get_aniso ? g_fn_tex_get_aniso(tex, NULL) : 1;
                if (aniso > 0 && aniso < 4) {
                    g_fn_tex_set_aniso(tex, 4, NULL);
                    touched = true;
                }
                if (touched) upgraded++;
            }
            LOGI("aa_hook: upgraded %d/%d mipmapped textures (total=%u) to Trilinear+Aniso4",
                 upgraded, mip_total, len);
        }
    }

    // 方向盘 TextMeshPro SDF 细线增强（BentonSans Bold SDF LCD: _FaceDilate 0.0 -> 0.08）
    sync_steering_sdf_dilate_on_unity_main(mode_upgrades_textures(mode));

    // 低开销核心优化：Ala Mobile 场景里全部 ~1,270 个静态网格默认都是 MotionVectorGenerationMode.Object(1)，
    // 开启 TAA 后 Unity 会把全图静态物体重绘第 3 遍！这里将无 Rigidbody/Animator 根节点的静态网格
    // 批量改为 Camera(0)（由 1 次极轻全屏 Camera MV Pass 计算），只保留动态车辆/车手为 Object(1)。
    if (mode_uses_taa(mode) && !can_use_depth_reproj_taa() && g_type_renderer && g_fn_res_find_all &&
        g_fn_renderer_get_mv && g_fn_renderer_set_mv) {
        void *arr = g_fn_res_find_all(g_type_renderer, NULL);
        if (arr) {
            uint32_t len = *(uint32_t *) ((uintptr_t) arr + OFF_ARRAY_LENGTH);
            void **elems = (void **) ((uintptr_t) arr + OFF_ARRAY_DATA);
            int static_cnt = 0;
            int dynamic_cnt = 0;
            for (uint32_t i = 0; i < len; i++) {
                void *r = elems[i];
                if (!is_unity_obj_alive(r)) continue;
                bool is_dynamic = false;
                if (g_fn_comp_get_transform && g_fn_tf_get_root && g_fn_comp_get_go && g_fn_go_get_comp) {
                    void *tf = g_fn_comp_get_transform(r, NULL);
                    void *root = is_unity_obj_alive(tf) ? g_fn_tf_get_root(tf, NULL) : NULL;
                    void *root_go = is_unity_obj_alive(root) ? g_fn_comp_get_go(root, NULL) : NULL;
                    if (is_unity_obj_alive(root_go)) {
                        if (g_type_rigidbody && is_unity_obj_alive(g_fn_go_get_comp(root_go, g_type_rigidbody, NULL))) {
                            is_dynamic = true;
                        } else if (g_type_animator && is_unity_obj_alive(g_fn_go_get_comp(root_go, g_type_animator, NULL))) {
                            is_dynamic = true;
                        }
                    }
                }
                int cur_mv = g_fn_renderer_get_mv(r, NULL);
                if (is_dynamic) {
                    if (cur_mv != UNITY_MV_GEN_OBJECT) {
                        g_fn_renderer_set_mv(r, UNITY_MV_GEN_OBJECT, NULL);
                    }
                    dynamic_cnt++;
                } else {
                    if (cur_mv == UNITY_MV_GEN_OBJECT) {
                        g_fn_renderer_set_mv(r, UNITY_MV_GEN_CAMERA, NULL);
                    }
                    static_cnt++;
                }
            }
            atomic_store_explicit(&g_diag_mv_static, static_cnt, memory_order_relaxed);
            atomic_store_explicit(&g_diag_mv_dynamic, dynamic_cnt, memory_order_relaxed);
            LOGI("aa_hook: MotionVectors optimized: static->Camera=%d, dynamic->Object=%d (total=%u)",
                 static_cnt, dynamic_cnt, len);
        }
    }
}

static void log_diag_once_on_unity_main(void *cam) {
    if (g_diag_logged || !is_unity_obj_alive(cam)) return;
    g_diag_logged = true;
    int sw = g_fn_screen_get_width ? g_fn_screen_get_width(NULL) : -1;
    int sh = g_fn_screen_get_height ? g_fn_screen_get_height(NULL) : -1;
    int gfx = g_fn_sysinfo_gfx_type ? g_fn_sysinfo_gfx_type(NULL) : -1;
    int max_tex = g_fn_sysinfo_max_tex ? g_fn_sysinfo_max_tex(NULL) : -1;
    int hdr = g_fn_cam_get_allow_hdr ? (int) g_fn_cam_get_allow_hdr(cam, NULL) : -1;
    int dm = g_fn_cam_get_depth_mode ? g_fn_cam_get_depth_mode(cam, NULL) : -1;
    int hdr_rt = g_fn_sysinfo_supports_rt_fmt ? (int) g_fn_sysinfo_supports_rt_fmt(UNITY_RT_FORMAT_DEFAULT_HDR, NULL) : -1;
    LOGI("aa_hook: diag screen=%dx%d native=%dx%d gfxDeviceType=%d maxTex=%d camHDR=%d depthMode=%d supportsDefaultHDR=%d",
         sw, sh, g_native_w, g_native_h, gfx, max_tex, hdr, dm, hdr_rt);
}

static void apply_msaa_on_unity_main(int mode, const char *reason) {
    if (g_set_aa_orig == NULL) return;
    int target = mode_to_msaa_samples(mode);
    g_in_internal_aa_apply = 1;
    g_set_aa_orig(target, NULL);
    g_in_internal_aa_apply = 0;

    int actual = (g_fn_get_aa != NULL) ? g_fn_get_aa(NULL) : -1;
    LOGI("aa_hook: applied QualitySettings.antiAliasing=%d (actual=%d, mode=%d, reason=%s)",
         target, actual, mode, reason);
}

static void flush_pending_msaa_on_unity_main(const char *reason) {
    if (!atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) return;
    if (!atomic_exchange_explicit(&g_msaa_dirty, false, memory_order_acq_rel)) return;
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    apply_msaa_on_unity_main(mode, reason);
}

// ── GlobalVariables.applyChosenResolution + QualitySettings hooks ──────────

static void proxy_set_jitter_transparent(void *cam, uint8_t value, void *mi) {
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    uint8_t out = value;
    if (mode_uses_taa(mode)) {
        // PPv2 TemporalAntialiasing.ConfigureJitteredProjectionMatrix 默认写死 false，
        // 导致透明队列的方向盘 TextMeshPro SDF 屏幕（NewHud）完全失去亚像素抖动而断成虚线；
        // 强制改写为 true 让透明物体同样享受 8 帧 Halton 亚像素超采！
        out = 1;
        atomic_store_explicit(&g_diag_tr_jitter, 1, memory_order_relaxed);
        unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);
        unsigned int prev = atomic_exchange_explicit(&g_transparent_jitter_logged_gen, gen, memory_order_relaxed);
        if (prev != gen) {
            LOGI("aa_hook: forced Camera.useJitteredProjectionMatrixForTransparentRendering=true (orig=%u, mode=%d)",
                 (unsigned) value, mode);
        }
    } else {
        atomic_store_explicit(&g_diag_tr_jitter, (int) value, memory_order_relaxed);
    }
    g_set_jitter_transparent_orig(cam, out, mi);
}

static void proxy_apply_chosen_resolution(int chosen_res, void *mi) {
    atomic_store_explicit(&g_last_game_chosen_res, chosen_res, memory_order_release);
    int pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    if (pct > 0) {
        LOGI("aa_hook: intercepted GlobalVariables.applyChosenResolution(%d) (override=%d%%)", chosen_res, pct);
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        return;
    }
    g_apply_chosen_res_orig(chosen_res, mi);
}

static void proxy_set_quality_level_1(int index, void *mi) {
    g_set_ql1_orig(index, mi);
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    if (mode != AA_MODE_UNCHANGED) {
        atomic_store_explicit(&g_msaa_dirty, false, memory_order_release);
        apply_msaa_on_unity_main(mode, "SetQualityLevel(1)");
    } else {
        flush_pending_msaa_on_unity_main("SetQualityLevel(1)-restore");
    }
}

static void proxy_set_quality_level_2(int index, uint8_t apply_expensive, void *mi) {
    g_set_ql2_orig(index, apply_expensive, mi);
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    if (mode != AA_MODE_UNCHANGED) {
        atomic_store_explicit(&g_msaa_dirty, false, memory_order_release);
        apply_msaa_on_unity_main(mode, "SetQualityLevel(2)");
    } else {
        flush_pending_msaa_on_unity_main("SetQualityLevel(2)-restore");
    }
}

static void proxy_set_anti_aliasing(int value, void *mi) {
    int out = value;
    if (!g_in_internal_aa_apply) {
        int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
        if (mode != AA_MODE_UNCHANGED) {
            int target = mode_to_msaa_samples(mode);
            if (value != target) {
                LOGI("aa_hook: intercepted set_antiAliasing(%d) -> %d (mode=%d)", value, target, mode);
                out = target;
            }
        }
    }
    g_set_aa_orig(out, mi);
}

// ── Beautify + Graphics.Blit hooks ─────────────────────────────────────────

static void apply_direct_taa_precull_for_cam(void *cam) {
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    if (!mode_uses_taa(mode) || !is_unity_obj_alive(cam)) return;
    if (g_jitter_applied_this_frame) return;
    if (!g_fn_camera_get_main || !g_fn_cam_get_proj || !g_fn_cam_set_proj ||
        !g_fn_cam_set_non_jittered_proj || !g_fn_cam_reset_proj ||
        !g_fn_cam_get_pixel_w || !g_fn_cam_get_pixel_h) {
        return;
    }

    void *main_cam = g_fn_camera_get_main(NULL);
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    if (cam != main_cam || cam == pcam) return;
    if (g_fn_cam_get_ortho && g_fn_cam_get_ortho(cam, NULL)) return;
    if (ensure_direct_taa_material_on_unity_main() == NULL) return;

    int pw = g_fn_cam_get_pixel_w(cam, NULL);
    int ph = g_fn_cam_get_pixel_h(cam, NULL);
    if (pw < 64 || ph < 64) return;

    if (g_fn_cam_get_depth_mode && g_fn_cam_set_depth_mode) {
        int dm = g_fn_cam_get_depth_mode(cam, NULL);
        if (can_use_depth_reproj_taa()) {
            int want_dm = g_taa_standalone_active ? UNITY_DEPTH_MODE_NONE : UNITY_DEPTH_MODE_DEPTH;
            if (dm != want_dm) {
                g_fn_cam_set_depth_mode(cam, want_dm, NULL);
            }
        } else if ((dm & UNITY_DEPTH_MODE_DEPTH_MV) != UNITY_DEPTH_MODE_DEPTH_MV) {
            g_fn_cam_set_depth_mode(cam, dm | UNITY_DEPTH_MODE_DEPTH_MV, NULL);
        }
    }

    // 16 点 Halton(2, 3) 满 [-0.5, +0.5] 亚像素抖动 + 计算精确 prevVP * inv(currVP) 重投影矩阵
    g_fn_cam_reset_proj(cam, NULL);
    unity_mat4_t proj = g_fn_cam_get_proj(cam, NULL);
    g_fn_cam_set_non_jittered_proj(cam, proj, NULL);

    if (can_use_depth_reproj_taa()) {
        unity_mat4_t view = g_fn_cam_get_w2c(cam, NULL);
        unity_mat4_t gpu_proj = g_fn_gl_get_gpu_proj(proj, 1, NULL);
        double d_proj[16], d_view[16], curr_vp[16], inv_curr_vp[16], reproj[16];
        for (int i = 0; i < 16; i++) {
            d_proj[i] = (double) gpu_proj.m[i];
            d_view[i] = (double) view.m[i];
        }
        mat4_mul_d(d_proj, d_view, curr_vp);
        if (g_prev_vp_valid && cam == managed_ref_get_alive(&g_prev_vp_cam_ref) &&
            mat4_inv_d(curr_vp, inv_curr_vp)) {
            mat4_mul_d(g_prev_vp, inv_curr_vp, reproj);
            for (int r = 0; r < 4; r++) {
                g_reproj_rows[r][0] = (float) reproj[r + 0];
                g_reproj_rows[r][1] = (float) reproj[r + 4];
                g_reproj_rows[r][2] = (float) reproj[r + 8];
                g_reproj_rows[r][3] = (float) reproj[r + 12];
            }
        } else {
            reset_reproj_identity();
        }
        memcpy(g_prev_vp, curr_vp, sizeof(g_prev_vp));
        g_prev_vp_valid = true;
        managed_ref_set(&g_prev_vp_cam_ref, cam);
    }

    g_halton_idx = (g_halton_idx + 1u) & 15u;
    float jx = kHalton16X[g_halton_idx];
    float jy = kHalton16Y[g_halton_idx];
    proj.m[8] += (jx * 2.0f) / (float) pw; // m02
    proj.m[9] += (jy * 2.0f) / (float) ph; // m12
    g_fn_cam_set_proj(cam, proj, NULL);

    if (g_set_jitter_transparent_orig != NULL) {
        g_set_jitter_transparent_orig(cam, 1, NULL);
        atomic_store_explicit(&g_diag_tr_jitter, 1, memory_order_relaxed);
    }
    g_curr_jitter_u = jx / (float) pw;
    g_curr_jitter_v = jy / (float) ph;
    managed_ref_set(&g_jittered_cam_ref, cam);
    g_jitter_applied_this_frame = true;
    atomic_fetch_add_explicit(&g_diag_precull_frames, 1, memory_order_relaxed);
    if (cam != managed_ref_get_alive(&g_precull_logged_cam_ref)) {
        managed_ref_set(&g_precull_logged_cam_ref, cam);
        int dm = g_fn_cam_get_depth_mode ? g_fn_cam_get_depth_mode(cam, NULL) : -1;
        LOGI("aa_hook: DirectTAA v10 preCull jitter active on cam=%p (%dx%d dm=%d standalone=%d depthReproj=%d)",
             cam, pw, ph, dm, g_taa_standalone_active ? 1 : 0, can_use_depth_reproj_taa() ? 1 : 0);
    }

    // 若当前相机无活跃 Beautify（全部赛道场景），通过独立 CommandBuffer 管线执行 DirectTAA v7
    g_taa_standalone_ran_this_frame = false;
    if (g_taa_standalone_active) {
        g_taa_standalone_ran_this_frame = prepare_standalone_direct_taa_frame_on_unity_main(cam);
    }
}

static void finish_direct_taa_postrender_for_cam(void *cam) {
    if (!g_jitter_applied_this_frame) return;
    void *jcam = managed_ref_get_alive(&g_jittered_cam_ref);
    if (cam != NULL && jcam != NULL && cam != jcam) return;
    if (jcam != NULL && g_fn_cam_reset_proj != NULL) {
        g_fn_cam_reset_proj(jcam, NULL);
    }
    g_jitter_applied_this_frame = false;
    if (g_taa_standalone_ran_this_frame) {
        g_taa_standalone_ran_this_frame = false;
        g_taa_hist_idx ^= 1;
        tick_direct_taa_perf_telemetry(jcam, g_taa_hist_w, g_taa_hist_h, g_taa_hist_fmt, "standalone");
    }
}

static void proxy_camera_fire_on_pre_cull(void *cam, void *mi) {
    g_cam_fire_precull_orig(cam, mi);
    apply_direct_taa_precull_for_cam(cam);
}

static void proxy_camera_fire_on_post_render(void *cam, void *mi) {
    g_cam_fire_postrender_orig(cam, mi);
    finish_direct_taa_postrender_for_cam(cam);
}

static void proxy_beautify_on_pre_cull(void *self, void *mi) {
    g_beautify_precull_orig(self, mi);
    if (g_cam_fire_precull_stub != NULL) return; // Camera.FireOnPreCull 已全局接管
    if (self == NULL || !g_fn_camera_get_main || !g_fn_comp_get_go) return;
    void *cam = g_fn_camera_get_main(NULL);
    if (!is_unity_obj_alive(cam)) return;
    if (g_fn_comp_get_go(self, NULL) == g_fn_comp_get_go(cam, NULL)) {
        apply_direct_taa_precull_for_cam(cam);
    }
}

static void proxy_beautify_on_post_render(void *self, void *mi) {
    g_beautify_postrender_orig(self, mi);
    if (g_cam_fire_postrender_stub != NULL) return; // Camera.FireOnPostRender 已全局接管
    finish_direct_taa_postrender_for_cam(NULL);
}

static void proxy_planar_update_probe_settings(void *self, void *cam, void *mi) {
    g_planar_update_probe_orig(self, cam, mi);
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    if (!mode_uses_taa(mode) || self == NULL) return;
    void *probe_cam = *(void **) ((uintptr_t) self + OFF_PLANAR_PROBE_CAMERA);
    if (!is_unity_obj_alive(probe_cam)) return;

    int prev_dm = g_fn_cam_get_depth_mode ? g_fn_cam_get_depth_mode(probe_cam, NULL) : 0;
    if (prev_dm != 0 && g_fn_cam_set_depth_mode) {
        g_fn_cam_set_depth_mode(probe_cam, 0, NULL);
    }
    if (g_fn_cam_reset_proj) {
        g_fn_cam_reset_proj(probe_cam, NULL);
    }
    if (!g_planar_strip_logged) {
        g_planar_strip_logged = true;
        LOGI("aa_hook: PlanarReflectionsProbe probeCam=%p stripped depthMode %d->0 & reset jittered proj",
             probe_cam, prev_dm);
    }
}

static void proxy_beautify_on_render_image(void *self, void *src, void *dst, void *mi) {
    flush_pending_msaa_on_unity_main("Beautify.OnRenderImage");

    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);

    if (self != NULL) {
        bool is_new = false;
        beautify_gen_entry_t *entry = get_or_alloc_beautify_entry(self, &is_new);
        if (entry != NULL) {
            float *motion_sens_ptr = (float *) ((uintptr_t) self + OFF_BEAUTIFY_MOTION_SENS);
            if (!entry->has_orig_motion_sens) {
                entry->orig_motion_sens = *motion_sens_ptr;
                entry->has_orig_motion_sens = true;
            }
            if (is_new || entry->gen != gen) {
                entry->gen = gen;
                if (mode_uses_taa(mode)) {
                    *motion_sens_ptr = 0.0f;
                } else {
                    *motion_sens_ptr = entry->orig_motion_sens;
                }
                if (mode != AA_MODE_UNCHANGED || gen > 1) {
                    *(uint8_t *) ((uintptr_t) self + OFF_BEAUTIFY_SHOULD_UPDATE) = 1;
                }
            }
        }
    }

    void *prev_fxaa = g_tls_fxaa_mat;
    bool prev_is_main = g_tls_is_main_cam;
    g_tls_is_main_cam = false;
    if (mode != AA_MODE_UNCHANGED && self != NULL && g_fn_blit_2 != NULL) {
        g_tls_fxaa_mat = *(void **) ((uintptr_t) self + OFF_BEAUTIFY_FXAA_MATERIAL);
        if (g_fn_camera_get_main && g_fn_comp_get_go) {
            void *cam = g_fn_camera_get_main(NULL);
            if (is_unity_obj_alive(cam) &&
                g_fn_comp_get_go(self, NULL) == g_fn_comp_get_go(cam, NULL)) {
                g_tls_is_main_cam = true;
            }
        }
    } else {
        g_tls_fxaa_mat = NULL;
    }

    g_beautify_render_orig(self, src, dst, mi);
    g_tls_fxaa_mat = prev_fxaa;
    g_tls_is_main_cam = prev_is_main;
}

static void proxy_beautify_update_props(void *self, void *mi) {
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    if (mode != AA_MODE_UNCHANGED && self != NULL) {
        float *strength_ptr = (float *) ((uintptr_t) self + OFF_BEAUTIFY_AA_STRENGTH);
        float saved = *strength_ptr;
        *strength_ptr = 0.0f;
        g_beautify_update_orig(self, mi);
        *strength_ptr = saved;

        unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);
        unsigned int prev = atomic_exchange_explicit(&g_depth_aa_suppressed_logged_gen, gen, memory_order_relaxed);
        if (prev != gen) {
            LOGI("aa_hook: suppressed Beautify depth AA (saved_strength=%.2f -> 0, mode=%d)",
                 saved, mode);
        }
        return;
    }
    g_beautify_update_orig(self, mi);
}

static void proxy_beautify_update_sharpen(void *self, float sharpen, void *mi) {
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    if (mode >= AA_MODE_SMAA && self != NULL) {
        // 全部抗锯齿覆盖档位（含 ModernTAA v3）统一关闭 Beautify 高通锐化，
        // 避免二次放大细斜线与车库地板法线的闪烁；ModernTAA v3 已在着色器输出端内置
        // 零额外采样的对比度门控微锐化（仅作用低/中对比度纹理，绝不放大高对比度细线）。
        float out_sharpen = 0.0f;
        g_beautify_sharpen_orig(self, out_sharpen, mi);

        unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);
        unsigned int prev = atomic_exchange_explicit(&g_sharpen_logged_gen, gen, memory_order_relaxed);
        if (prev != gen) {
            LOGI("aa_hook: Beautify sharpen %.2f -> %.2f (mode=%d)", sharpen, out_sharpen, mode);
        }
        return;
    }
    g_beautify_sharpen_orig(self, sharpen, mi);
}

static void proxy_graphics_blit_mat(void *src, void *dst, void *mat, void *mi) {
    if (g_tls_fxaa_mat != NULL && mat == g_tls_fxaa_mat && g_fn_blit_2 != NULL) {
        g_tls_fxaa_mat = NULL;
        int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
        if (mode_uses_taa(mode) && g_tls_is_main_cam && run_direct_taa_blit_on_unity_main(src, dst)) {
            unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);
            unsigned int prev = atomic_exchange_explicit(&g_fxaa_bypass_logged_gen, gen, memory_order_relaxed);
            if (prev != gen) {
                LOGI("aa_hook: DirectTAA v4 active in Beautify FXAA3 slot (zero PostProcessLayer, mode=%d)", mode);
            }
            return;
        }

        g_fn_blit_2(src, dst, NULL);
        unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);
        unsigned int prev = atomic_exchange_explicit(&g_fxaa_bypass_logged_gen, gen, memory_order_relaxed);
        if (prev != gen) {
            LOGI("aa_hook: bypassed Beautify FXAA3 pass via Graphics.Blit(src, dst) (mode=%d)", mode);
        }
        return;
    }
    g_blit_mat_orig(src, dst, mat, mi);
}

// ── Public API ──────────────────────────────────────────────────────────────

bool aa_install_hooks(const aa_hook_config_t *config) {
    bool new_bundle_arrived = false;
    if (config != NULL) {
        if (config->taa_bundle_path[0] != '\0' &&
            strcmp(config->taa_bundle_path, g_config.taa_bundle_path) != 0) {
            new_bundle_arrived = true;
        }
        g_config = *config;
    }
    int mode = sanitize_aa_mode(g_config.initial_mode);
    int res_pct = sanitize_res_pct(g_config.initial_res_pct);
    atomic_store_explicit(&g_aa_mode, mode, memory_order_release);
    atomic_store_explicit(&g_res_override_pct, res_pct, memory_order_release);

    if (atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) {
        if (new_bundle_arrived) {
            g_modern_taa_fail_count = 0;
            atomic_fetch_add_explicit(&g_aa_gen, 1, memory_order_acq_rel);
        }
        if (mode != AA_MODE_UNCHANGED) {
            atomic_store_explicit(&g_msaa_dirty, true, memory_order_release);
        }
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        return true;
    }

    if (g_config.set_quality_level_1_offset == 0 ||
        g_config.set_anti_aliasing_offset == 0 ||
        g_config.beautify_on_render_image_offset == 0 ||
        g_config.beautify_update_props_offset == 0 ||
        g_config.graphics_blit_2_offset == 0 ||
        g_config.graphics_blit_mat_offset == 0) {
        LOGE("aa_hook: skipped due to missing offsets");
        return false;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("aa_hook: failed to locate libil2cpp.so base");
        return false;
    }

    // 绑定直接调用的 Unity API
    g_fn_get_aa                = g_config.get_anti_aliasing_offset       ? (int (*)(void *)) (base + g_config.get_anti_aliasing_offset) : NULL;
    g_fn_blit_2                = (void (*)(void *, void *, void *)) (base + g_config.graphics_blit_2_offset);
    g_fn_camera_get_main       = g_config.camera_get_main_offset         ? (void *(*)(void *)) (base + g_config.camera_get_main_offset) : NULL;
    g_fn_cam_get_target_tex    = g_config.camera_get_target_tex_offset   ? (void *(*)(void *, void *)) (base + g_config.camera_get_target_tex_offset) : NULL;
    g_fn_cam_set_target_tex    = g_config.camera_set_target_tex_offset   ? (void (*)(void *, void *, void *)) (base + g_config.camera_set_target_tex_offset) : NULL;
    g_fn_cam_get_depth         = g_config.camera_get_depth_offset        ? (float (*)(void *, void *)) (base + g_config.camera_get_depth_offset) : NULL;
    g_fn_cam_set_depth         = g_config.camera_set_depth_offset        ? (void (*)(void *, float, void *)) (base + g_config.camera_set_depth_offset) : NULL;
    g_fn_cam_set_culling_mask  = g_config.camera_set_culling_mask_offset ? (void (*)(void *, int, void *)) (base + g_config.camera_set_culling_mask_offset) : NULL;
    g_fn_cam_get_clear_flags   = g_config.camera_get_clear_flags_offset  ? (int (*)(void *, void *)) (base + g_config.camera_get_clear_flags_offset) : NULL;
    g_fn_cam_set_clear_flags   = g_config.camera_set_clear_flags_offset  ? (void (*)(void *, int, void *)) (base + g_config.camera_set_clear_flags_offset) : NULL;
    g_fn_cam_get_all_count     = g_config.camera_get_all_count_offset    ? (int (*)(void *)) (base + g_config.camera_get_all_count_offset) : NULL;
    g_fn_cam_get_all_cameras   = g_config.camera_get_all_cameras_offset  ? (void *(*)(void *)) (base + g_config.camera_get_all_cameras_offset) : NULL;
    g_fn_cam_set_bg_color      = g_config.camera_set_bg_color_offset     ? (void (*)(void *, float, float, float, float, void *)) (base + g_config.camera_set_bg_color_offset) : NULL;
    g_fn_cam_set_occlusion     = g_config.camera_set_occlusion_offset    ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_occlusion_offset) : NULL;
    g_fn_cam_get_allow_hdr     = g_config.camera_get_allow_hdr_offset    ? (uint8_t (*)(void *, void *)) (base + g_config.camera_get_allow_hdr_offset) : NULL;
    g_fn_cam_set_allow_hdr     = g_config.camera_set_allow_hdr_offset    ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_allow_hdr_offset) : NULL;
    g_fn_cam_get_allow_msaa    = g_config.camera_get_allow_msaa_offset   ? (uint8_t (*)(void *, void *)) (base + g_config.camera_get_allow_msaa_offset) : NULL;
    g_fn_cam_set_allow_msaa    = g_config.camera_set_allow_msaa_offset   ? (void (*)(void *, uint8_t, void *)) (base + g_config.camera_set_allow_msaa_offset) : NULL;
    g_fn_cam_get_depth_mode    = g_config.camera_get_depth_mode_offset   ? (int (*)(void *, void *)) (base + g_config.camera_get_depth_mode_offset) : NULL;
    g_fn_cam_set_depth_mode    = g_config.camera_set_depth_mode_offset   ? (void (*)(void *, int, void *)) (base + g_config.camera_set_depth_mode_offset) : NULL;
    g_fn_cam_add_cmdbuf        = g_config.camera_add_cmdbuf_offset       ? (void (*)(void *, int, void *, void *)) (base + g_config.camera_add_cmdbuf_offset) : NULL;
    g_fn_cam_remove_cmdbuf     = g_config.camera_remove_cmdbuf_offset    ? (void (*)(void *, int, void *, void *)) (base + g_config.camera_remove_cmdbuf_offset) : NULL;
    g_fn_comp_get_go           = g_config.component_get_game_object_offset ? (void *(*)(void *, void *)) (base + g_config.component_get_game_object_offset) : NULL;
    g_fn_go_ctor_name          = g_config.go_ctor_name_offset            ? (void (*)(void *, void *, void *)) (base + g_config.go_ctor_name_offset) : NULL;
    g_fn_go_get_comp           = g_config.go_get_component_type_offset   ? (void *(*)(void *, void *, void *)) (base + g_config.go_get_component_type_offset) : NULL;
    g_fn_go_add_comp           = g_config.go_add_component_type_offset   ? (void *(*)(void *, void *, void *)) (base + g_config.go_add_component_type_offset) : NULL;
    g_fn_beh_get_enabled       = g_config.behaviour_get_enabled_offset   ? (uint8_t (*)(void *, void *)) (base + g_config.behaviour_get_enabled_offset) : NULL;
    g_fn_beh_set_enabled       = g_config.behaviour_set_enabled_offset   ? (void (*)(void *, uint8_t, void *)) (base + g_config.behaviour_set_enabled_offset) : NULL;
    g_fn_beh_is_active_enabled = g_config.behaviour_is_active_enabled_offset ? (uint8_t (*)(void *, void *)) (base + g_config.behaviour_is_active_enabled_offset) : NULL;
    g_fn_obj_destroy           = g_config.object_destroy_offset          ? (void (*)(void *, void *)) (base + g_config.object_destroy_offset) : NULL;
    g_fn_obj_dont_destroy      = g_config.object_dont_destroy_offset     ? (void (*)(void *, void *)) (base + g_config.object_dont_destroy_offset) : NULL;
    g_fn_rt_ctor_5             = g_config.rt_ctor_5_offset               ? (void (*)(void *, int, int, int, int, int, void *)) (base + g_config.rt_ctor_5_offset) : NULL;
    g_fn_rt_create             = g_config.rt_create_offset               ? (uint8_t (*)(void *, void *)) (base + g_config.rt_create_offset) : NULL;
    g_fn_rt_is_created         = g_config.rt_is_created_offset           ? (uint8_t (*)(void *, void *)) (base + g_config.rt_is_created_offset) : NULL;
    g_fn_rt_release            = g_config.rt_release_offset              ? (void (*)(void *, void *)) (base + g_config.rt_release_offset) : NULL;
    g_fn_rt_set_aa             = g_config.rt_set_aa_offset               ? (void (*)(void *, int, void *)) (base + g_config.rt_set_aa_offset) : NULL;
    g_fn_rt_set_use_mipmap     = g_config.rt_set_use_mipmap_offset       ? (void (*)(void *, uint8_t, void *)) (base + g_config.rt_set_use_mipmap_offset) : NULL;
    g_fn_rt_set_auto_mips      = g_config.rt_set_auto_mips_offset        ? (void (*)(void *, uint8_t, void *)) (base + g_config.rt_set_auto_mips_offset) : NULL;
    g_fn_cmdbuf_ctor           = g_config.cmdbuf_ctor_offset             ? (void (*)(void *, void *)) (base + g_config.cmdbuf_ctor_offset) : NULL;
    g_fn_cmdbuf_blit_rti       = g_config.cmdbuf_blit_rti_offset         ? (void (*)(void *, const unity_rti_t *, const unity_rti_t *, void *)) (base + g_config.cmdbuf_blit_rti_offset) : NULL;
    g_fn_cmdbuf_release        = g_config.cmdbuf_release_offset          ? (void (*)(void *, void *)) (base + g_config.cmdbuf_release_offset) : NULL;
    g_fn_rti_ctor_builtin      = g_config.rti_ctor_builtin_offset        ? (void (*)(unity_rti_t *, int, void *)) (base + g_config.rti_ctor_builtin_offset) : NULL;
    g_fn_rti_ctor_tex          = g_config.rti_ctor_tex_offset            ? (void (*)(unity_rti_t *, void *, void *)) (base + g_config.rti_ctor_tex_offset) : NULL;
    g_fn_screen_get_width      = g_config.screen_get_width_offset        ? (int (*)(void *)) (base + g_config.screen_get_width_offset) : NULL;
    g_fn_screen_get_height     = g_config.screen_get_height_offset       ? (int (*)(void *)) (base + g_config.screen_get_height_offset) : NULL;
    g_fn_screen_set_res        = g_config.screen_set_resolution_offset   ? (void (*)(int, int, uint8_t, void *)) (base + g_config.screen_set_resolution_offset) : NULL;
    g_fn_display_get_main      = g_config.display_get_main_offset        ? (void *(*)(void *)) (base + g_config.display_get_main_offset) : NULL;
    g_fn_display_sys_w         = g_config.display_get_system_width_offset ? (int (*)(void *, void *)) (base + g_config.display_get_system_width_offset) : NULL;
    g_fn_display_sys_h         = g_config.display_get_system_height_offset ? (int (*)(void *, void *)) (base + g_config.display_get_system_height_offset) : NULL;
    g_fn_sysinfo_max_tex       = g_config.sysinfo_max_tex_size_offset    ? (int (*)(void *)) (base + g_config.sysinfo_max_tex_size_offset) : NULL;
    g_fn_sysinfo_gfx_type      = g_config.sysinfo_gfx_type_offset        ? (int (*)(void *)) (base + g_config.sysinfo_gfx_type_offset) : NULL;
    g_fn_sysinfo_supports_rt_fmt = g_config.sysinfo_supports_rt_fmt_offset ? (uint8_t (*)(int, void *)) (base + g_config.sysinfo_supports_rt_fmt_offset) : NULL;
    g_fn_ppl_init              = g_config.ppl_init_offset                ? (void (*)(void *, void *, void *)) (base + g_config.ppl_init_offset) : NULL;
    g_fn_ppl_reset_history     = g_config.ppl_reset_history_offset       ? (void (*)(void *, void *)) (base + g_config.ppl_reset_history_offset) : NULL;
    g_fn_res_find_all          = g_config.resources_find_all_offset      ? (void *(*)(void *, void *)) (base + g_config.resources_find_all_offset) : NULL;
    g_fn_res_load_type         = g_config.resources_load_type_offset     ? (void *(*)(void *, void *, void *)) (base + g_config.resources_load_type_offset) : NULL;
    g_fn_tex_get_mips          = g_config.texture_get_mipmap_count_offset ? (int (*)(void *, void *)) (base + g_config.texture_get_mipmap_count_offset) : NULL;
    g_fn_tex_get_filter        = g_config.texture_get_filter_mode_offset ? (int (*)(void *, void *)) (base + g_config.texture_get_filter_mode_offset) : NULL;
    g_fn_tex_set_filter        = g_config.texture_set_filter_mode_offset ? (void (*)(void *, int, void *)) (base + g_config.texture_set_filter_mode_offset) : NULL;
    g_fn_tex_set_wrap          = g_config.texture_set_wrap_mode_offset   ? (void (*)(void *, int, void *)) (base + g_config.texture_set_wrap_mode_offset) : NULL;
    g_fn_tex_get_aniso         = g_config.texture_get_aniso_level_offset ? (int (*)(void *, void *)) (base + g_config.texture_get_aniso_level_offset) : NULL;
    g_fn_tex_set_aniso         = g_config.texture_set_aniso_level_offset ? (void (*)(void *, int, void *)) (base + g_config.texture_set_aniso_level_offset) : NULL;
    g_fn_renderer_get_mv       = g_config.renderer_get_mv_mode_offset    ? (int (*)(void *, void *)) (base + g_config.renderer_get_mv_mode_offset) : NULL;
    g_fn_renderer_set_mv       = g_config.renderer_set_mv_mode_offset    ? (void (*)(void *, int, void *)) (base + g_config.renderer_set_mv_mode_offset) : NULL;
    g_fn_ab_load_file_async    = g_config.ab_load_from_file_async_offset ? (void *(*)(void *, void *)) (base + g_config.ab_load_from_file_async_offset) : NULL;
    g_fn_ab_req_get_bundle     = g_config.ab_create_req_get_bundle_offset ? (void *(*)(void *, void *)) (base + g_config.ab_create_req_get_bundle_offset) : NULL;
    g_fn_ab_load_asset_async   = g_config.ab_load_asset_async_offset     ? (void *(*)(void *, void *, void *, void *)) (base + g_config.ab_load_asset_async_offset) : NULL;
    g_fn_ab_req_get_asset      = g_config.ab_req_get_asset_offset        ? (void *(*)(void *, void *)) (base + g_config.ab_req_get_asset_offset) : NULL;
    g_fn_shader_is_supported   = g_config.shader_get_is_supported_offset ? (uint8_t (*)(void *, void *)) (base + g_config.shader_get_is_supported_offset) : NULL;
    g_fn_comp_get_transform    = g_config.component_get_transform_offset ? (void *(*)(void *, void *)) (base + g_config.component_get_transform_offset) : NULL;
    g_fn_tf_get_root           = g_config.transform_get_root_offset      ? (void *(*)(void *, void *)) (base + g_config.transform_get_root_offset) : NULL;
    g_fn_obj_get_name          = g_config.object_get_name_offset         ? (void *(*)(void *, void *)) (base + g_config.object_get_name_offset) : NULL;
    g_fn_mat_has_prop_str      = g_config.material_has_property_str_offset ? (uint8_t (*)(void *, void *, void *)) (base + g_config.material_has_property_str_offset) : NULL;
    g_fn_mat_get_float_str     = g_config.material_get_float_str_offset  ? (float (*)(void *, void *, void *)) (base + g_config.material_get_float_str_offset) : NULL;
    g_fn_mat_set_float_str     = g_config.material_set_float_str_offset  ? (void (*)(void *, void *, float, void *)) (base + g_config.material_set_float_str_offset) : NULL;
    g_fn_cam_get_proj          = g_config.camera_get_proj_offset         ? (unity_mat4_t (*)(void *, void *)) (base + g_config.camera_get_proj_offset) : NULL;
    g_fn_cam_set_proj          = g_config.camera_set_proj_offset         ? (void (*)(void *, unity_mat4_t, void *)) (base + g_config.camera_set_proj_offset) : NULL;
    g_fn_cam_set_non_jittered_proj = g_config.camera_set_non_jittered_proj_offset ? (void (*)(void *, unity_mat4_t, void *)) (base + g_config.camera_set_non_jittered_proj_offset) : NULL;
    g_fn_cam_reset_proj        = g_config.camera_reset_proj_offset       ? (void (*)(void *, void *)) (base + g_config.camera_reset_proj_offset) : NULL;
    g_fn_cam_get_pixel_w       = g_config.camera_get_pixel_w_offset      ? (int (*)(void *, void *)) (base + g_config.camera_get_pixel_w_offset) : NULL;
    g_fn_cam_get_pixel_h       = g_config.camera_get_pixel_h_offset      ? (int (*)(void *, void *)) (base + g_config.camera_get_pixel_h_offset) : NULL;
    g_fn_cam_get_ortho         = g_config.camera_get_ortho_offset        ? (uint8_t (*)(void *, void *)) (base + g_config.camera_get_ortho_offset) : NULL;
    g_fn_rt_get_width          = g_config.rt_get_width_offset            ? (int (*)(void *, void *)) (base + g_config.rt_get_width_offset) : NULL;
    g_fn_rt_get_height         = g_config.rt_get_height_offset           ? (int (*)(void *, void *)) (base + g_config.rt_get_height_offset) : NULL;
    g_fn_rt_get_format         = g_config.rt_get_format_offset           ? (int (*)(void *, void *)) (base + g_config.rt_get_format_offset) : NULL;
    g_fn_mat_ctor_shader       = g_config.mat_ctor_shader_offset         ? (void (*)(void *, void *, void *)) (base + g_config.mat_ctor_shader_offset) : NULL;
    g_fn_mat_set_vec_str       = g_config.mat_set_vector_str_offset      ? (void (*)(void *, void *, float, float, float, float, void *)) (base + g_config.mat_set_vector_str_offset) : NULL;
    g_fn_shader_set_global_tex_str = g_config.shader_set_global_tex_str_offset ? (void (*)(void *, void *, void *)) (base + g_config.shader_set_global_tex_str_offset) : NULL;
    g_fn_mat_set_tex_str       = g_config.mat_set_texture_str_offset     ? (void (*)(void *, void *, void *, void *)) (base + g_config.mat_set_texture_str_offset) : NULL;
    g_fn_blit_mat_pass         = g_config.graphics_blit_mat_pass_offset  ? (void (*)(void *, void *, void *, int, void *)) (base + g_config.graphics_blit_mat_pass_offset) : NULL;
    g_fn_obj_set_hide_flags    = g_config.object_set_hide_flags_offset   ? (void (*)(void *, int, void *)) (base + g_config.object_set_hide_flags_offset) : NULL;
    g_fn_copy_texture          = g_config.graphics_copy_texture_offset   ? (void (*)(void *, void *, void *)) (base + g_config.graphics_copy_texture_offset) : NULL;
    g_fn_shader_prop_to_id     = g_config.shader_property_to_id_offset   ? (int (*)(void *, void *)) (base + g_config.shader_property_to_id_offset) : NULL;
    g_fn_mat_set_tex_id        = g_config.mat_set_texture_id_offset      ? (void (*)(void *, int, void *, void *)) (base + g_config.mat_set_texture_id_offset) : NULL;
    g_fn_mat_set_float_id      = g_config.mat_set_float_id_offset        ? (void (*)(void *, int, float, void *)) (base + g_config.mat_set_float_id_offset) : NULL;
    g_fn_mat_set_vec_id        = g_config.mat_set_vector_id_offset       ? (void (*)(void *, int, float, float, float, float, void *)) (base + g_config.mat_set_vector_id_offset) : NULL;
    g_fn_shader_set_global_tex_id = g_config.shader_set_global_tex_id_offset ? (void (*)(int, void *, void *)) (base + g_config.shader_set_global_tex_id_offset) : NULL;
    g_fn_cmdbuf_clear             = g_config.cmdbuf_clear_offset             ? (void (*)(void *, void *)) (base + g_config.cmdbuf_clear_offset) : NULL;
    g_fn_cmdbuf_blit_rti_mat_pass = g_config.cmdbuf_blit_rti_mat_pass_offset ? (void (*)(void *, const unity_rti_t *, const unity_rti_t *, void *, int, void *)) (base + g_config.cmdbuf_blit_rti_mat_pass_offset) : NULL;
    g_fn_cmdbuf_set_global_tex_id = g_config.cmdbuf_set_global_tex_id_offset ? (void (*)(void *, int, const unity_rti_t *, void *)) (base + g_config.cmdbuf_set_global_tex_id_offset) : NULL;
    g_fn_cam_get_w2c              = g_config.camera_get_w2c_matrix_offset    ? (unity_mat4_t (*)(void *, void *)) (base + g_config.camera_get_w2c_matrix_offset) : NULL;
    g_fn_gl_get_gpu_proj          = g_config.gl_get_gpu_proj_offset          ? (unity_mat4_t (*)(unity_mat4_t, uint8_t, void *)) (base + g_config.gl_get_gpu_proj_offset) : NULL;
    g_fn_cmdbuf_set_global_tex_sub = g_config.cmdbuf_set_global_tex_sub_offset ? (void (*)(void *, int, const unity_rti_t *, int, void *)) (base + g_config.cmdbuf_set_global_tex_sub_offset) : NULL;

    // 绑定 IL2CPP 反射导出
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

    uintptr_t t_ql1 = base + g_config.set_quality_level_1_offset;
    g_set_ql1_stub = shadowhook_hook_sym_addr(
            (void *) t_ql1, (void *) proxy_set_quality_level_1, (void **) &g_set_ql1_orig);
    if (g_set_ql1_stub == NULL) {
        LOGE("aa_hook: hook SetQualityLevel(int) failed: %d", shadowhook_get_errno());
        goto fail;
    }
    crash_hook_register("QualitySettings.SetQualityLevel(int)", (void *) t_ql1);

    if (g_config.set_quality_level_2_offset != 0) {
        uintptr_t t_ql2 = base + g_config.set_quality_level_2_offset;
        g_set_ql2_stub = shadowhook_hook_sym_addr(
                (void *) t_ql2, (void *) proxy_set_quality_level_2, (void **) &g_set_ql2_orig);
        if (g_set_ql2_stub != NULL) {
            crash_hook_register("QualitySettings.SetQualityLevel(int,bool)", (void *) t_ql2);
        }
    }

    uintptr_t t_set_aa = base + g_config.set_anti_aliasing_offset;
    g_set_aa_stub = shadowhook_hook_sym_addr(
            (void *) t_set_aa, (void *) proxy_set_anti_aliasing, (void **) &g_set_aa_orig);
    if (g_set_aa_stub == NULL) {
        LOGE("aa_hook: hook set_antiAliasing failed: %d", shadowhook_get_errno());
        goto fail;
    }
    crash_hook_register("QualitySettings.set_antiAliasing", (void *) t_set_aa);

    uintptr_t t_btf_render = base + g_config.beautify_on_render_image_offset;
    g_beautify_render_stub = shadowhook_hook_sym_addr(
            (void *) t_btf_render, (void *) proxy_beautify_on_render_image, (void **) &g_beautify_render_orig);
    if (g_beautify_render_stub == NULL) {
        LOGE("aa_hook: hook Beautify.OnRenderImage failed: %d", shadowhook_get_errno());
        goto fail;
    }
    crash_hook_register("Beautify.OnRenderImage", (void *) t_btf_render);

    uintptr_t t_btf_update = base + g_config.beautify_update_props_offset;
    g_beautify_update_stub = shadowhook_hook_sym_addr(
            (void *) t_btf_update, (void *) proxy_beautify_update_props, (void **) &g_beautify_update_orig);
    if (g_beautify_update_stub == NULL) {
        LOGE("aa_hook: hook Beautify.UpdateMaterialPropertiesNow failed: %d", shadowhook_get_errno());
        goto fail;
    }
    crash_hook_register("Beautify.UpdateMaterialPropertiesNow", (void *) t_btf_update);

    if (g_config.beautify_update_sharpen_offset != 0) {
        uintptr_t t_btf_sharpen = base + g_config.beautify_update_sharpen_offset;
        g_beautify_sharpen_stub = shadowhook_hook_sym_addr(
                (void *) t_btf_sharpen, (void *) proxy_beautify_update_sharpen, (void **) &g_beautify_sharpen_orig);
        if (g_beautify_sharpen_stub != NULL) {
            crash_hook_register("Beautify.UpdateSharpenParams", (void *) t_btf_sharpen);
        }
    }

    uintptr_t t_blit_mat = base + g_config.graphics_blit_mat_offset;
    g_blit_mat_stub = shadowhook_hook_sym_addr(
            (void *) t_blit_mat, (void *) proxy_graphics_blit_mat, (void **) &g_blit_mat_orig);
    if (g_blit_mat_stub == NULL) {
        LOGE("aa_hook: hook Graphics.Blit(Tex,RT,Mat) failed: %d", shadowhook_get_errno());
        goto fail;
    }
    crash_hook_register("Graphics.Blit(Tex,RT,Mat)", (void *) t_blit_mat);

    if (g_config.apply_chosen_resolution_offset != 0) {
        uintptr_t t_res = base + g_config.apply_chosen_resolution_offset;
        g_apply_chosen_res_stub = shadowhook_hook_sym_addr(
                (void *) t_res, (void *) proxy_apply_chosen_resolution, (void **) &g_apply_chosen_res_orig);
        if (g_apply_chosen_res_stub != NULL) {
            crash_hook_register("GlobalVariables.applyChosenResolution", (void *) t_res);
        }
    }

    if (g_config.camera_set_use_jittered_transparent_offset != 0) {
        uintptr_t t_jit = base + g_config.camera_set_use_jittered_transparent_offset;
        g_set_jitter_transparent_stub = shadowhook_hook_sym_addr(
                (void *) t_jit, (void *) proxy_set_jitter_transparent, (void **) &g_set_jitter_transparent_orig);
        if (g_set_jitter_transparent_stub != NULL) {
            crash_hook_register("Camera.set_useJitteredProjectionMatrixForTransparentRendering", (void *) t_jit);
        }
    }

    if (g_config.beautify_on_pre_cull_offset != 0) {
        uintptr_t t_pc = base + g_config.beautify_on_pre_cull_offset;
        g_beautify_precull_stub = shadowhook_hook_sym_addr(
                (void *) t_pc, (void *) proxy_beautify_on_pre_cull, (void **) &g_beautify_precull_orig);
        if (g_beautify_precull_stub != NULL) {
            crash_hook_register("Beautify.OnPreCull", (void *) t_pc);
        }
    }

    if (g_config.beautify_on_post_render_offset != 0) {
        uintptr_t t_pr = base + g_config.beautify_on_post_render_offset;
        g_beautify_postrender_stub = shadowhook_hook_sym_addr(
                (void *) t_pr, (void *) proxy_beautify_on_post_render, (void **) &g_beautify_postrender_orig);
        if (g_beautify_postrender_stub != NULL) {
            crash_hook_register("Beautify.OnPostRender", (void *) t_pr);
        }
    }

    if (g_config.planar_update_probe_settings_offset != 0) {
        uintptr_t t_pl = base + g_config.planar_update_probe_settings_offset;
        g_planar_update_probe_stub = shadowhook_hook_sym_addr(
                (void *) t_pl, (void *) proxy_planar_update_probe_settings, (void **) &g_planar_update_probe_orig);
        if (g_planar_update_probe_stub != NULL) {
            crash_hook_register("PlanarReflectionsProbe.UpdateProbeSettings", (void *) t_pl);
        }
    }

    if (g_config.camera_fire_on_pre_cull_offset != 0) {
        uintptr_t t_fpc = base + g_config.camera_fire_on_pre_cull_offset;
        g_cam_fire_precull_stub = shadowhook_hook_sym_addr(
                (void *) t_fpc, (void *) proxy_camera_fire_on_pre_cull, (void **) &g_cam_fire_precull_orig);
        if (g_cam_fire_precull_stub != NULL) {
            crash_hook_register("Camera.FireOnPreCull", (void *) t_fpc);
        }
    }

    if (g_config.camera_fire_on_post_render_offset != 0) {
        uintptr_t t_fpr = base + g_config.camera_fire_on_post_render_offset;
        g_cam_fire_postrender_stub = shadowhook_hook_sym_addr(
                (void *) t_fpr, (void *) proxy_camera_fire_on_post_render, (void **) &g_cam_fire_postrender_orig);
        if (g_cam_fire_postrender_stub != NULL) {
            crash_hook_register("Camera.FireOnPostRender", (void *) t_fpr);
        }
    }

    memset(g_beautify_gens, 0, sizeof(g_beautify_gens));
    g_beautify_next_evict = 0;

    if (mode != AA_MODE_UNCHANGED) {
        atomic_store_explicit(&g_msaa_dirty, true, memory_order_release);
    }
    atomic_store_explicit(&g_hooks_installed, true, memory_order_release);

    LOGI("aa_hook: installed v12 DirectTAAv10 (mode=%d, resPct=%d, bundle=%s, firePC=%d, firePR=%d, planar=%d, depthReproj=%d, hideFlags=%d)",
         mode, res_pct,
         g_config.taa_bundle_path[0] ? g_config.taa_bundle_path : "(none)",
         (g_cam_fire_precull_stub != NULL) ? 1 : 0,
         (g_cam_fire_postrender_stub != NULL) ? 1 : 0,
         (g_planar_update_probe_stub != NULL) ? 1 : 0,
         (g_fn_cam_get_w2c != NULL && g_fn_gl_get_gpu_proj != NULL && g_fn_cmdbuf_set_global_tex_sub != NULL) ? 1 : 0,
         (g_fn_obj_set_hide_flags != NULL) ? 1 : 0);
    return true;

fail:
    aa_uninstall_hooks();
    return false;
}

void aa_uninstall_hooks(void) {
    atomic_store_explicit(&g_hooks_installed, false, memory_order_release);
    if (g_cam_fire_postrender_stub != NULL) { shadowhook_unhook(g_cam_fire_postrender_stub); g_cam_fire_postrender_stub = NULL; g_cam_fire_postrender_orig = NULL; }
    if (g_cam_fire_precull_stub != NULL) { shadowhook_unhook(g_cam_fire_precull_stub); g_cam_fire_precull_stub = NULL; g_cam_fire_precull_orig = NULL; }
    if (g_planar_update_probe_stub != NULL) { shadowhook_unhook(g_planar_update_probe_stub); g_planar_update_probe_stub = NULL; g_planar_update_probe_orig = NULL; }
    if (g_beautify_postrender_stub != NULL) { shadowhook_unhook(g_beautify_postrender_stub); g_beautify_postrender_stub = NULL; g_beautify_postrender_orig = NULL; }
    if (g_beautify_precull_stub != NULL) { shadowhook_unhook(g_beautify_precull_stub); g_beautify_precull_stub = NULL; g_beautify_precull_orig = NULL; }
    if (g_set_jitter_transparent_stub != NULL) { shadowhook_unhook(g_set_jitter_transparent_stub); g_set_jitter_transparent_stub = NULL; g_set_jitter_transparent_orig = NULL; }
    if (g_apply_chosen_res_stub != NULL) { shadowhook_unhook(g_apply_chosen_res_stub); g_apply_chosen_res_stub = NULL; g_apply_chosen_res_orig = NULL; }
    if (g_blit_mat_stub != NULL) { shadowhook_unhook(g_blit_mat_stub); g_blit_mat_stub = NULL; g_blit_mat_orig = NULL; }
    if (g_beautify_sharpen_stub != NULL) { shadowhook_unhook(g_beautify_sharpen_stub); g_beautify_sharpen_stub = NULL; g_beautify_sharpen_orig = NULL; }
    if (g_beautify_update_stub != NULL) { shadowhook_unhook(g_beautify_update_stub); g_beautify_update_stub = NULL; g_beautify_update_orig = NULL; }
    if (g_beautify_render_stub != NULL) { shadowhook_unhook(g_beautify_render_stub); g_beautify_render_stub = NULL; g_beautify_render_orig = NULL; }
    if (g_set_aa_stub != NULL) { shadowhook_unhook(g_set_aa_stub); g_set_aa_stub = NULL; g_set_aa_orig = NULL; }
    if (g_set_ql2_stub != NULL) { shadowhook_unhook(g_set_ql2_stub); g_set_ql2_stub = NULL; g_set_ql2_orig = NULL; }
    if (g_set_ql1_stub != NULL) { shadowhook_unhook(g_set_ql1_stub); g_set_ql1_stub = NULL; g_set_ql1_orig = NULL; }
    g_fn_get_aa = NULL;
    g_fn_blit_2 = NULL;
    atomic_store_explicit(&g_aa_mode, AA_MODE_UNCHANGED, memory_order_release);
    atomic_store_explicit(&g_res_override_pct, AA_RES_OVERRIDE_UNCHANGED, memory_order_release);
    atomic_store_explicit(&g_msaa_dirty, false, memory_order_release);
}

void aa_set_mode(int mode) {
    int clean = sanitize_aa_mode(mode);
    int prev = atomic_exchange_explicit(&g_aa_mode, clean, memory_order_acq_rel);
    if (prev != clean) {
        atomic_fetch_add_explicit(&g_aa_gen, 1, memory_order_acq_rel);
        atomic_store_explicit(&g_msaa_dirty, true, memory_order_release);
        LOGI("aa_hook: mode changed %d -> %d (queued for UnityMain)", prev, clean);
    } else if (clean != AA_MODE_UNCHANGED) {
        atomic_store_explicit(&g_msaa_dirty, true, memory_order_release);
    }
}

void aa_set_resolution_override(int pct) {
    int clean = sanitize_res_pct(pct);
    int prev = atomic_exchange_explicit(&g_res_override_pct, clean, memory_order_acq_rel);
    if (prev != clean) {
        atomic_fetch_add_explicit(&g_res_gen, 1, memory_order_acq_rel);
        LOGI("aa_hook: resolution override changed %d%% -> %d%% (queued for UnityMain)", prev, clean);
    }
}

void aa_on_unity_main_tick(void) {
    if (!atomic_load_explicit(&g_hooks_installed, memory_order_acquire)) return;

    flush_pending_msaa_on_unity_main("EventSystem.Update");

    // 0) 渲染分辨率覆盖（50%..100% Backbuffer，101%..200% 锁真 100% Backbuffer）
    sync_resolution_override_on_unity_main();

    if (!g_fn_camera_get_main) return;
    void *cam = g_fn_camera_get_main(NULL);
    void *pcam = managed_ref_get_alive(&g_ssaa_present_cam_ref);
    bool cam_active = is_unity_obj_alive(cam) && cam != pcam &&
                      (!g_fn_beh_is_active_enabled || g_fn_beh_is_active_enabled(cam, NULL) != 0);

    // 关键修复：车手选择等界面会禁用 Main Camera，此时必须立刻关闭 PresentCamera，
    // 防止其 SolidColor(黑) 覆盖在 Layer 27 车手相机下方造成背景纯黑！
    if (!cam_active) {
        set_present_cam_enabled(false);
        return;
    }

    log_diag_once_on_unity_main(cam);

    int mode = atomic_load_explicit(&g_aa_mode, memory_order_acquire);
    int res_pct = atomic_load_explicit(&g_res_override_pct, memory_order_acquire);
    unsigned int gen = atomic_load_explicit(&g_aa_gen, memory_order_acquire);

    // 1) 判断主相机是否有活跃 Beautify；赛道禁用 Beautify 时自动启用独立 DirectTAA v7 管线（复用 sceneRT + PresentCamera）
    bool beautify_active = is_beautify_active_on_camera(cam);
    bool want_standalone_taa = mode_uses_taa(mode) && !beautify_active &&
                               (g_cam_fire_precull_stub != NULL) &&
                               (ensure_direct_taa_material_on_unity_main() != NULL);
    if (cam != managed_ref_get_alive(&g_beautify_check_logged_cam_ref)) {
        managed_ref_set(&g_beautify_check_logged_cam_ref, cam);
        LOGI("aa_hook: main cam=%p beautifyActive=%d standaloneTAA=%d (mode=%d resPct=%d)",
             cam, beautify_active ? 1 : 0, want_standalone_taa ? 1 : 0, mode, res_pct);
    }
    if (!want_standalone_taa && g_taa_standalone_active) {
        teardown_standalone_taa_cmd_on_unity_main("switch_to_beautify_or_off");
    }
    g_taa_standalone_active = want_standalone_taa;

    // 1b) 持久化真 SSAA / 独立赛道 DirectTAA sceneRT（仅 resPct > 100% 或赛道无 Beautify 时启用）
    sync_ssaa_on_camera(cam, res_pct, want_standalone_taa);

    // 2) PPv2 SMAA / 现代工业 TAA（含 4x/8x 硬件 MSAA + 现代 TAA 同开）
    if (mode_uses_ppv2(mode) || g_managed_ppl_ref.ptr != NULL ||
        gen != g_last_ppl_gen || cam != managed_ref_get_alive(&g_last_cam_ref)) {
        sync_ppv2_on_camera(cam, mode, res_pct, gen);
    }

    // 2b) 更新跨线程只读诊断指纹（供 Java 侧记入 ala_tool.log）
    static int diag_tick = 0;
    if ((diag_tick++ & 31) == 0) {
        int sw = g_fn_screen_get_width ? g_fn_screen_get_width(NULL) : 0;
        int sh = g_fn_screen_get_height ? g_fn_screen_get_height(NULL) : 0;
        int actual_msaa = g_fn_get_aa ? g_fn_get_aa(NULL) : -1;
        int cam_msaa = g_fn_cam_get_allow_msaa ? (int) g_fn_cam_get_allow_msaa(cam, NULL) : -1;
        int cam_hdr = g_fn_cam_get_allow_hdr ? (int) g_fn_cam_get_allow_hdr(cam, NULL) : -1;
        int dm = g_fn_cam_get_depth_mode ? g_fn_cam_get_depth_mode(cam, NULL) : -1;
        void *ppl_alive = managed_ref_get_alive(&g_managed_ppl_ref);
        int ppl_aa = ppl_alive ? *(int32_t *) ((uintptr_t) ppl_alive + OFF_PPL_AA_MODE) : 0;
        int ov_cnt = 0;
        for (int i = 0; i < SSAA_MAX_OVERLAY_CAMS; i++) {
            if (g_ssaa_overlay_cam_refs[i].ptr != NULL) ov_cnt++;
        }
        atomic_store_explicit(&g_diag_screen_w, sw, memory_order_relaxed);
        atomic_store_explicit(&g_diag_screen_h, sh, memory_order_relaxed);
        atomic_store_explicit(&g_diag_native_w, g_native_w, memory_order_relaxed);
        atomic_store_explicit(&g_diag_native_h, g_native_h, memory_order_relaxed);
        atomic_store_explicit(&g_diag_actual_msaa, actual_msaa, memory_order_relaxed);
        atomic_store_explicit(&g_diag_cam_msaa, cam_msaa, memory_order_relaxed);
        atomic_store_explicit(&g_diag_cam_hdr, cam_hdr, memory_order_relaxed);
        atomic_store_explicit(&g_diag_depth_mode, dm, memory_order_relaxed);
        atomic_store_explicit(&g_diag_ppl_aa, ppl_aa, memory_order_relaxed);
        atomic_store_explicit(&g_diag_modern_taa, g_modern_taa_active ? 1 : 0, memory_order_relaxed);
        atomic_store_explicit(&g_diag_ssaa_w, g_ssaa_rt_w, memory_order_relaxed);
        atomic_store_explicit(&g_diag_ssaa_h, g_ssaa_rt_h, memory_order_relaxed);
        atomic_store_explicit(&g_diag_overlay_cnt, ov_cnt, memory_order_relaxed);
    }

    // 3) 赛道/场景贴图过滤升级 + 方向盘 SDF 微调 + 静态网格 Camera MV 瘦身
    if (mode_upgrades_textures(mode)) {
        void *last_scene_cam = managed_ref_get_alive(&g_last_scene_cam_ref);
        if (cam != last_scene_cam || gen != g_last_scene_gen) {
            managed_ref_set(&g_last_scene_cam_ref, cam);
            g_last_scene_gen = gen;
            g_scene_upgrade_countdown = 30;
            g_scene_recheck_countdown = 150;
        } else if (g_scene_upgrade_countdown > 0) {
            g_scene_upgrade_countdown--;
            if (g_scene_upgrade_countdown == 0) {
                upgrade_scene_textures_and_mv_on_unity_main(mode);
            }
        } else if (g_scene_recheck_countdown > 0) {
            g_scene_recheck_countdown--;
            if (g_scene_recheck_countdown == 0) {
                upgrade_scene_textures_and_mv_on_unity_main(mode);
            }
        }
    } else {
        g_scene_upgrade_countdown = 0;
        g_scene_recheck_countdown = 0;
        if (atomic_load_explicit(&g_diag_sdf_mats, memory_order_relaxed) > 0) {
            sync_steering_sdf_dilate_on_unity_main(false);
        }
    }
}

void aa_format_diag_status(char *buf, unsigned long buf_size) {
    if (buf == NULL || buf_size == 0) return;
    int mode = atomic_load_explicit(&g_aa_mode, memory_order_relaxed);
    int res_pct = atomic_load_explicit(&g_res_override_pct, memory_order_relaxed);
    snprintf(buf, buf_size,
             "mode=%d resPct=%d screen=%dx%d native=%dx%d ssaa=%dx%d(ov=%d) "
             "msaa=%d(camMSAA=%d) camHDR=%d dm=%d pplAA=%d modernTAA=%d dTaa=%d pc=%d fps=%.1f trJit=%d sdfMat=%d mvS=%d mvD=%d",
             mode, res_pct,
             atomic_load_explicit(&g_diag_screen_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_screen_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_native_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_native_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ssaa_w, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ssaa_h, memory_order_relaxed),
             atomic_load_explicit(&g_diag_overlay_cnt, memory_order_relaxed),
             atomic_load_explicit(&g_diag_actual_msaa, memory_order_relaxed),
             atomic_load_explicit(&g_diag_cam_msaa, memory_order_relaxed),
             atomic_load_explicit(&g_diag_cam_hdr, memory_order_relaxed),
             atomic_load_explicit(&g_diag_depth_mode, memory_order_relaxed),
             atomic_load_explicit(&g_diag_ppl_aa, memory_order_relaxed),
             atomic_load_explicit(&g_diag_modern_taa, memory_order_relaxed),
             atomic_load_explicit(&g_diag_direct_taa_frames, memory_order_relaxed),
             atomic_load_explicit(&g_diag_precull_frames, memory_order_relaxed),
             (double) atomic_load_explicit(&g_diag_fps_x10, memory_order_relaxed) / 10.0,
             atomic_load_explicit(&g_diag_tr_jitter, memory_order_relaxed),
             atomic_load_explicit(&g_diag_sdf_mats, memory_order_relaxed),
             atomic_load_explicit(&g_diag_mv_static, memory_order_relaxed),
             atomic_load_explicit(&g_diag_mv_dynamic, memory_order_relaxed));
}
