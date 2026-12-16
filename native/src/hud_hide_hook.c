// ═══════════════════════════════════════════════════════════════════════════
// hud_hide_hook.c — 快速三击工具图标隐藏/显示游戏内自带 UI 与 HUD
//
// ── 架构与生命周期 ──
// 1. Hook `odometerHandler.Awake` / `Update` / `OnDestroy`（均跑在 Unity 主线程）：
//    - Awake / OnDestroy 重置 `g_hud_hidden = false` 并清/切 `g_current_odo`，
//      保证「仅当前赛道场景有效」，重开或退回主菜单后新局默认恢复显示。
//    - Update 每次只在收到 Java `hud_hide_toggle()` 置起的 `g_apply_pending`
//      时遍历 `MobileControlManager` 树一次并修改目标 `CanvasGroup`，平时仅做
//      一次锁内布尔检查（零轮询开销）。
// 2. 使用 `UnityEngine.CanvasGroup`（alpha=0, interactable=false,
//    blocksRaycasts=false）而非 `GameObject.SetActive(false)`：
//    - 不改变 `activeSelf`，游戏在倒计时结束唤醒 `PauseButton`、松开离合恢复
//      `clutchReplaceable`、进出维修站切 `SafePanel` 时均不会把已隐藏项刷回来；
//    - 仪表盘 (`HUDCluster`) 与小地图 (`IRDSUIMinimap`) 的 Update/协程后台照常
//      运转，随时三击恢复即显示最新实时数据，零丢状态；
//    - 与 `hide_pedals_hook.c`（管理原生 `Throttle`/`Brake` 的 `SetActive`）
//      彻底正交，绝不误伤原生转向、`Clutch`、发车红灯、逆行警告、进站菜单、
//      暂停菜单及结算/回放界面。
// ═══════════════════════════════════════════════════════════════════════════
#include "hud_hide_hook.h"
#include "native_log.h"
#include "crash_hook.h"
#include "shadowhook.h"
#include <dlfcn.h>
#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <math.h>
#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

#define UNITY_OBJ_CACHED_PTR_OFFSET  0x10
#define IL2CPP_STRING_LENGTH_OFFSET  0x10
#define IL2CPP_STRING_CHARS_OFFSET   0x14

// 仅保留 Unity 透视投影矩阵非奇异区间保护 (0°, 180°)，防止 FOV<=0 或 >=180 除零黑屏；
// 变焦倍率、视角俯仰/偏航与相机三轴位置偏移均不设范围上限。
#define ZOOM_FOV_MIN    0.5f
#define ZOOM_FOV_MAX    178.0f
#define DEG2RAD_F       0.017453292519943295f
#define RAD2DEG_F       57.29577951308232f

// ── 隐藏目标白名单（全部经 8.1.0 全部 20 条官方赛道场景树核验）──
static const char *const k_safe_panel_targets[] = {
    // 左上方按钮
    "PauseButton",
    "Rearview",
    "CamButton",
    // 正赛左上方排位、前后车与车队无线电
    "PlayerName",
    "DriverAhead",
    "DriverBehind",
    "RaceStandings",
    "RadioComm",
    // 上方长条 HUD（地效车 / 2026 主动空力车）
    "OdometerCluster",
    "OdometerClusterActiveAero",
    // 右上方比赛阶段、分段成绩、最快圈速
    "CentralPanel",
    // 右上方车损/自动刹车状态与顶部浮动状态提示
    "CarStatus",
    "Autobrake",
    "AlaEnabled",
    "SectorGap",
    "GenericMessages",
    "CentralMessagesH",
    // 若小地图直接位于 SafePanel 一级子节点下也一并覆盖
    "TrackMap",
    // 靠近其他赛车位置指示（单人 ArrowsParent(Clone) 容器 / 多人 CarSync 直接挂入的 ArrowBackground(Clone)）
    "ArrowsParent(Clone)",
    "ArrowsParent",
    "ArrowBackground(Clone)",
    "ArrowBackground",
};

// 控制布局（Panel/New Layout1..3）下需要隐藏的操作按钮：
// 覆盖 DRS/AA、OTK、功能选择及其加减调节；保留原生转向、离合与油门/刹车（后者归 hide_pedals_hook）。
static const char *const k_layout_button_targets[] = {
    "OvertakeButton",
    "Overtake",
    "ModeButton",
    "SetMode",
    "DRSButton",
    "Ala",
    "Mode+",
    "Mode-",
};

// ── 函数指针与 IL2CPP 运行时符号 ──
typedef void *(*go_get_transform_t)(void *go, void *method_info);
typedef void *(*go_component_type_t)(void *go, void *sys_type, void *method_info);
typedef int (*transform_get_child_count_t)(void *transform, void *method_info);
typedef void *(*transform_get_child_t)(void *transform, int index, void *method_info);
typedef void *(*object_get_name_t)(void *obj, void *method_info);

typedef void *(*il2cpp_domain_get_t)(void);
typedef const void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(const void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef const void *(*il2cpp_class_get_type_t)(void *klass);
typedef void *(*il2cpp_type_get_object_t)(const void *type);
typedef void *(*il2cpp_object_get_class_t)(void *obj);
typedef void *(*il2cpp_class_get_method_from_name_t)(void *klass, const char *name, int argc);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);
typedef void *(*il2cpp_resolve_icall_t)(const char *name);

typedef struct {
    float x, y, z;
} vec3_t;

typedef struct {
    float x, y, z, w;
} quat_t;

typedef struct {
    float zoom_scale;
    float pitch_deg;
    float yaw_deg;
    float offset_x;
    float offset_y;
    float offset_z;
} cam_override_t;

typedef void *(*cam_get_main_t)(void);
typedef float (*cam_get_fov_t)(void *cam);
typedef void (*cam_set_fov_t)(void *cam, float value);
typedef void *(*comp_get_transform_t)(void *comp);
typedef void (*tr_vec3_t)(void *tr, vec3_t *v);
typedef void (*tr_quat_t)(void *tr, quat_t *q);

static hud_hide_hook_config_t g_cfg = {0};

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
static volatile int g_cam_view_index = -1;
static volatile int g_cam_road_mode = 0;
static void *g_replay_tv_stub = NULL;
static void *g_replay_tv_orig = NULL;
static void *g_cm_push_stub = NULL;
static void *g_cm_push_orig = NULL;

static go_get_transform_t          g_go_get_transform = NULL;
static go_component_type_t         g_go_get_component_type = NULL;
static go_component_type_t         g_go_add_component_type = NULL;
static transform_get_child_count_t g_transform_get_child_count = NULL;
static transform_get_child_t       g_transform_get_child = NULL;
static object_get_name_t           g_object_get_name = NULL;

static il2cpp_domain_get_t                 g_il2cpp_domain_get = NULL;
static il2cpp_domain_get_assemblies_t      g_il2cpp_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t         g_il2cpp_assembly_get_image = NULL;
static il2cpp_class_from_name_t            g_il2cpp_class_from_name = NULL;
static il2cpp_class_get_type_t             g_il2cpp_class_get_type = NULL;
static il2cpp_type_get_object_t            g_il2cpp_type_get_object = NULL;
static il2cpp_object_get_class_t           g_il2cpp_object_get_class = NULL;
static il2cpp_class_get_method_from_name_t g_il2cpp_class_get_method_from_name = NULL;
static il2cpp_runtime_invoke_t             g_il2cpp_runtime_invoke = NULL;
static il2cpp_resolve_icall_t              g_il2cpp_resolve_icall = NULL;

static void *g_get_gameobject_mi = NULL;
static void *g_cg_klass = NULL;
static const void *g_cg_type = NULL;
static void *g_cg_set_alpha_mi = NULL;
static void *g_cg_set_interactable_mi = NULL;
static void *g_cg_set_blocks_raycasts_mi = NULL;
static bool  g_api_resolved = false;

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
static bool  g_hud_hidden = false;
static bool  g_apply_pending = false;
static int   g_session_epoch = 0;
static cam_override_t g_cam_ov = {1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
static volatile int g_hooks_installed = 0;

// 仅在 UnityMain 主线程读写的主相机 Logic Scope 与动态指示器补全缓存
static int    g_scope_depth = 0;
static void  *g_scope_cam = NULL;
static void  *g_zoomed_cam = NULL;
static bool   g_has_logical_state = false;
static float  g_logical_fov = 60.0f;
static float  g_last_applied_fov = 60.0f;
static vec3_t g_logical_local_pos = {0};
static vec3_t g_last_applied_local_pos = {0};
static quat_t g_logical_local_rot = {0, 0, 0, 1};
static quat_t g_last_applied_local_rot = {0, 0, 0, 1};
static void  *g_hidden_safe_panel = NULL;
static void  *g_hidden_arrows_parent = NULL;
static int    g_hidden_sp_child_count = -1;

// ═══════════════════════════════════════════════════════════════════════════
// ELF 与 IL2CPP 符号查找（仅在初始化/首次切换时执行一次）
// ═══════════════════════════════════════════════════════════════════════════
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

static bool resolve_unity_and_il2cpp_api(void) {
    if (g_api_resolved) return true;

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) return false;

    g_go_get_transform = (go_get_transform_t) (base + g_cfg.go_get_transform_offset);
    g_go_get_component_type = (go_component_type_t) (base + g_cfg.go_get_component_type_offset);
    g_go_add_component_type = (go_component_type_t) (base + g_cfg.go_add_component_type_offset);
    g_transform_get_child_count = (transform_get_child_count_t) (base + g_cfg.tr_get_child_count_offset);
    g_transform_get_child = (transform_get_child_t) (base + g_cfg.tr_get_child_offset);
    g_object_get_name = (object_get_name_t) (base + g_cfg.obj_get_name_offset);

    g_il2cpp_domain_get = (il2cpp_domain_get_t) find_il2cpp_export(base, "il2cpp_domain_get");
    g_il2cpp_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export(base, "il2cpp_domain_get_assemblies");
    g_il2cpp_assembly_get_image = (il2cpp_assembly_get_image_t) find_il2cpp_export(base, "il2cpp_assembly_get_image");
    g_il2cpp_class_from_name = (il2cpp_class_from_name_t) find_il2cpp_export(base, "il2cpp_class_from_name");
    g_il2cpp_class_get_type = (il2cpp_class_get_type_t) find_il2cpp_export(base, "il2cpp_class_get_type");
    g_il2cpp_type_get_object = (il2cpp_type_get_object_t) find_il2cpp_export(base, "il2cpp_type_get_object");
    g_il2cpp_object_get_class = (il2cpp_object_get_class_t) find_il2cpp_export(base, "il2cpp_object_get_class");
    g_il2cpp_class_get_method_from_name = (il2cpp_class_get_method_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_method_from_name");
    g_il2cpp_runtime_invoke = (il2cpp_runtime_invoke_t) find_il2cpp_export(base, "il2cpp_runtime_invoke");

    if (!g_il2cpp_domain_get || !g_il2cpp_domain_get_assemblies || !g_il2cpp_assembly_get_image ||
        !g_il2cpp_class_from_name || !g_il2cpp_class_get_type || !g_il2cpp_type_get_object ||
        !g_il2cpp_object_get_class || !g_il2cpp_class_get_method_from_name || !g_il2cpp_runtime_invoke) {
        LOGE("hud_hide: missing il2cpp exports");
        return false;
    }

    crash_hook_register("hudHide.invoke", (void *) g_il2cpp_runtime_invoke);

    // 跨全部 assembly 查找 UnityEngine.CanvasGroup（不硬编码所属 DLL 名）
    void *domain = g_il2cpp_domain_get();
    if (domain == NULL) return false;
    size_t asm_count = 0;
    const void **assemblies = g_il2cpp_domain_get_assemblies(domain, &asm_count);
    if (assemblies == NULL) return false;

    for (size_t i = 0; i < asm_count; i++) {
        void *img = g_il2cpp_assembly_get_image(assemblies[i]);
        if (img == NULL) continue;
        void *k = g_il2cpp_class_from_name(img, "UnityEngine", "CanvasGroup");
        if (k != NULL) {
            g_cg_klass = k;
            break;
        }
    }
    if (g_cg_klass == NULL) {
        LOGE("hud_hide: UnityEngine.CanvasGroup class not found");
        return false;
    }

    g_cg_type = g_il2cpp_class_get_type(g_cg_klass);
    g_cg_set_alpha_mi = g_il2cpp_class_get_method_from_name(g_cg_klass, "set_alpha", 1);
    g_cg_set_interactable_mi = g_il2cpp_class_get_method_from_name(g_cg_klass, "set_interactable", 1);
    g_cg_set_blocks_raycasts_mi = g_il2cpp_class_get_method_from_name(g_cg_klass, "set_blocksRaycasts", 1);
    if (!g_cg_type || !g_cg_set_alpha_mi || !g_cg_set_interactable_mi || !g_cg_set_blocks_raycasts_mi) {
        LOGE("hud_hide: CanvasGroup method resolution failed");
        return false;
    }

    g_api_resolved = true;
    LOGI("hud_hide: CanvasGroup API resolved (klass=%p)", g_cg_klass);
    return true;
}

// ═══════════════════════════════════════════════════════════════════════════
// Unity 对象与字符串辅助
// ═══════════════════════════════════════════════════════════════════════════
static inline bool is_unity_alive(void *obj) {
    if (obj == NULL) return false;
    uintptr_t cached_ptr = *(uintptr_t *) ((uint8_t *) obj + UNITY_OBJ_CACHED_PTR_OFFSET);
    return cached_ptr != 0;
}

static bool il2cpp_string_equals_ascii(void *il2cpp_str, const char *ascii) {
    if (il2cpp_str == NULL || ascii == NULL) return false;
    int32_t length = *(int32_t *) ((uint8_t *) il2cpp_str + IL2CPP_STRING_LENGTH_OFFSET);
    size_t ascii_len = strlen(ascii);
    if (length != (int32_t) ascii_len) return false;
    uint8_t *chars = (uint8_t *) il2cpp_str + IL2CPP_STRING_CHARS_OFFSET;
    for (int32_t i = 0; i < length; i++) {
        if (chars[i * 2] != (uint8_t) ascii[i] || chars[i * 2 + 1] != 0) return false;
    }
    return true;
}

static bool name_matches_any(void *name_str, const char *const *list, size_t count) {
    if (name_str == NULL) return false;
    for (size_t i = 0; i < count; i++) {
        if (il2cpp_string_equals_ascii(name_str, list[i])) return true;
    }
    return false;
}

// 走 il2cpp_runtime_invoke 调用 Component.get_gameObject（与 hide_pedals_hook 同路径）
static void *get_real_gameobject(void *component) {
    if (component == NULL || g_il2cpp_runtime_invoke == NULL) return NULL;
    if (g_get_gameobject_mi == NULL) {
        void *klass = g_il2cpp_object_get_class(component);
        if (klass == NULL) return NULL;
        g_get_gameobject_mi = g_il2cpp_class_get_method_from_name(klass, "get_gameObject", 0);
        if (g_get_gameobject_mi == NULL) return NULL;
    }
    void *exc = NULL;
    return g_il2cpp_runtime_invoke(g_get_gameobject_mi, component, NULL, &exc);
}

static bool subtree_contains_name(void *transform, const char *target_name, int depth_left) {
    if (!is_unity_alive(transform) || depth_left <= 0) return false;
    int count = g_transform_get_child_count(transform, NULL);
    for (int i = 0; i < count; i++) {
        void *ch_tr = g_transform_get_child(transform, i, NULL);
        if (!is_unity_alive(ch_tr)) continue;
        void *ch_go = get_real_gameobject(ch_tr);
        if (is_unity_alive(ch_go)) {
            void *name_str = g_object_get_name(ch_go, NULL);
            if (il2cpp_string_equals_ascii(name_str, target_name)) return true;
        }
        if (subtree_contains_name(ch_tr, target_name, depth_left - 1)) return true;
    }
    return false;
}

// ═══════════════════════════════════════════════════════════════════════════
// CanvasGroup 设置（核心显隐原语）
// ═══════════════════════════════════════════════════════════════════════════
static int apply_canvas_group(void *go, bool hidden) {
    if (!is_unity_alive(go)) return 0;

    void *sys_type = g_il2cpp_type_get_object(g_cg_type);
    if (sys_type == NULL) return 0;

    void *cg = g_go_get_component_type(go, sys_type, NULL);
    bool valid_cg = is_unity_alive(cg) && (g_il2cpp_object_get_class(cg) == g_cg_klass);
    if (!valid_cg) {
        // 恢复显示时若目标本来就没有 CanvasGroup，无需凭空挂组件
        if (!hidden) return 0;
        cg = g_go_add_component_type(go, sys_type, NULL);
        if (!is_unity_alive(cg) || g_il2cpp_object_get_class(cg) != g_cg_klass) {
            LOGW("hud_hide: AddComponent(CanvasGroup) returned invalid obj=%p", cg);
            return 0;
        }
    }

    float alpha = hidden ? 0.0f : 1.0f;
    bool allow = !hidden;
    void *exc = NULL;

    void *p_alpha[] = { &alpha };
    g_il2cpp_runtime_invoke(g_cg_set_alpha_mi, cg, p_alpha, &exc);
    if (exc != NULL) {
        LOGW("hud_hide: set_alpha exc=%p", exc);
        return 0;
    }

    void *p_inter[] = { &allow };
    g_il2cpp_runtime_invoke(g_cg_set_interactable_mi, cg, p_inter, &exc);
    if (exc != NULL) LOGW("hud_hide: set_interactable exc=%p", exc);

    void *p_ray[] = { &allow };
    g_il2cpp_runtime_invoke(g_cg_set_blocks_raycasts_mi, cg, p_ray, &exc);
    if (exc != NULL) LOGW("hud_hide: set_blocksRaycasts exc=%p", exc);

    return 1;
}

static int apply_safe_panel(void *safe_panel_go, bool hidden,
                            void *arrows_parent_go, bool *arrows_parent_handled_out,
                            int *child_count_out) {
    if (!is_unity_alive(safe_panel_go)) {
        if (child_count_out != NULL) *child_count_out = -1;
        return 0;
    }
    void *sp_tr = g_go_get_transform(safe_panel_go, NULL);
    if (!is_unity_alive(sp_tr)) {
        if (child_count_out != NULL) *child_count_out = -1;
        return 0;
    }

    int applied = 0;
    int child_count = g_transform_get_child_count(sp_tr, NULL);
    if (child_count_out != NULL) *child_count_out = child_count;
    const size_t target_cnt = sizeof(k_safe_panel_targets) / sizeof(k_safe_panel_targets[0]);

    for (int i = 0; i < child_count; i++) {
        void *ch_tr = g_transform_get_child(sp_tr, i, NULL);
        if (!is_unity_alive(ch_tr)) continue;
        void *ch_go = get_real_gameobject(ch_tr);
        if (!is_unity_alive(ch_go)) continue;

        void *name_str = g_object_get_name(ch_go, NULL);
        bool match = (arrows_parent_go != NULL && ch_go == arrows_parent_go) ||
                     name_matches_any(name_str, k_safe_panel_targets, target_cnt);
        // 小地图外框在 8.1.0 名为 "Image"（自身是 Mask/背景图），真正挂 IRDSUIMinimap 的
        // 子节点叫 "TrackMap"。找到含 TrackMap 子物体的直接容器一起隐藏，避免留下空框。
        if (!match && il2cpp_string_equals_ascii(name_str, "Image")) {
            if (subtree_contains_name(ch_tr, "TrackMap", 2)) {
                match = true;
            }
        }
        if (match) {
            if (arrows_parent_handled_out != NULL && ch_go == arrows_parent_go) {
                *arrows_parent_handled_out = true;
            }
            applied += apply_canvas_group(ch_go, hidden);
        }
    }
    return applied;
}

static int apply_controls_panel(void *panel_go, bool hidden) {
    if (!is_unity_alive(panel_go)) return 0;
    void *panel_tr = g_go_get_transform(panel_go, NULL);
    if (!is_unity_alive(panel_tr)) return 0;

    int applied = 0;
    int layout_count = g_transform_get_child_count(panel_tr, NULL);
    const size_t btn_cnt = sizeof(k_layout_button_targets) / sizeof(k_layout_button_targets[0]);

    for (int i = 0; i < layout_count; i++) {
        void *layout_tr = g_transform_get_child(panel_tr, i, NULL);
        if (!is_unity_alive(layout_tr)) continue;
        int btn_count = g_transform_get_child_count(layout_tr, NULL);
        for (int j = 0; j < btn_count; j++) {
            void *btn_tr = g_transform_get_child(layout_tr, j, NULL);
            if (!is_unity_alive(btn_tr)) continue;
            void *btn_go = get_real_gameobject(btn_tr);
            if (!is_unity_alive(btn_go)) continue;
            void *name_str = g_object_get_name(btn_go, NULL);
            if (name_matches_any(name_str, k_layout_button_targets, btn_cnt)) {
                applied += apply_canvas_group(btn_go, hidden);
            }
        }
    }
    return applied;
}

static void *get_odo_arrows_parent(void *odo_this) {
    if (!is_unity_alive(odo_this) || g_cfg.odo_arrows_parent_field == 0) return NULL;
    void *ap = *(void **) ((uint8_t *) odo_this + g_cfg.odo_arrows_parent_field);
    return is_unity_alive(ap) ? ap : NULL;
}

static void apply_hud_hidden_to_odo(void *odo_this, bool hidden) {
    if (!is_unity_alive(odo_this)) return;
    if (!resolve_unity_and_il2cpp_api()) return;

    void *mcm_go = get_real_gameobject(odo_this);
    if (!is_unity_alive(mcm_go)) return;
    void *mcm_tr = g_go_get_transform(mcm_go, NULL);
    if (!is_unity_alive(mcm_tr)) return;

    void *safe_panel_go = NULL;
    if (g_cfg.odo_safe_panel_race_field != 0) {
        void *cand = *(void **) ((uint8_t *) odo_this + g_cfg.odo_safe_panel_race_field);
        if (is_unity_alive(cand)) safe_panel_go = cand;
    }
    void *panel_go = NULL;

    int top_count = g_transform_get_child_count(mcm_tr, NULL);
    for (int i = 0; i < top_count; i++) {
        void *ch_tr = g_transform_get_child(mcm_tr, i, NULL);
        if (!is_unity_alive(ch_tr)) continue;
        void *ch_go = get_real_gameobject(ch_tr);
        if (!is_unity_alive(ch_go)) continue;
        void *name_str = g_object_get_name(ch_go, NULL);
        if (safe_panel_go == NULL && il2cpp_string_equals_ascii(name_str, "SafePanel")) {
            safe_panel_go = ch_go;
        } else if (panel_go == NULL && il2cpp_string_equals_ascii(name_str, "Panel")) {
            panel_go = ch_go;
        }
    }

    void *arrows_parent_go = get_odo_arrows_parent(odo_this);
    bool arrows_parent_handled = false;
    int sp_child_count = -1;

    int applied = 0;
    applied += apply_safe_panel(safe_panel_go, hidden, arrows_parent_go,
                                &arrows_parent_handled, &sp_child_count);
    if (arrows_parent_go != NULL && !arrows_parent_handled) {
        applied += apply_canvas_group(arrows_parent_go, hidden);
    }
    applied += apply_controls_panel(panel_go, hidden);

    if (hidden) {
        g_hidden_safe_panel = safe_panel_go;
        g_hidden_arrows_parent = arrows_parent_go;
        g_hidden_sp_child_count = sp_child_count;
    } else {
        g_hidden_safe_panel = NULL;
        g_hidden_arrows_parent = NULL;
        g_hidden_sp_child_count = -1;
    }
    LOGI("hud_hide: applied hidden=%d targets=%d", hidden ? 1 : 0, applied);
}

// 隐藏态下的极轻量级防遗漏检查：若车体 Start() 或联机 CarSync 在三击隐藏之后才
// 实例化近车指示箭头（arrowsParent / ArrowBackground(Clone)），第一时间补套 CanvasGroup。
static void sync_late_proximity_arrows(void *odo_this) {
    if (!resolve_unity_and_il2cpp_api()) return;

    void *ap = get_odo_arrows_parent(odo_this);
    if (ap != NULL && ap != g_hidden_arrows_parent) {
        apply_canvas_group(ap, true);
        g_hidden_arrows_parent = ap;
    }

    if (is_unity_alive(g_hidden_safe_panel)) {
        void *sp_tr = g_go_get_transform(g_hidden_safe_panel, NULL);
        if (is_unity_alive(sp_tr)) {
            int cur_count = g_transform_get_child_count(sp_tr, NULL);
            if (cur_count != g_hidden_sp_child_count) {
                bool dummy = false;
                apply_safe_panel(g_hidden_safe_panel, true, ap, &dummy, &g_hidden_sp_child_count);
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// Unity 主相机 6 自由度调校（Logic Scope 还原-计算-重设）
// ═══════════════════════════════════════════════════════════════════════════
static bool resolve_camera_icalls(void) {
    if (g_cam_api_resolved) return true;
    if (g_cam_api_failed) return false;

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) return false;

    if (g_il2cpp_resolve_icall == NULL) {
        g_il2cpp_resolve_icall = (il2cpp_resolve_icall_t) find_il2cpp_export(base, "il2cpp_resolve_icall");
    }
    if (g_il2cpp_resolve_icall == NULL) {
        LOGE("hud_zoom: missing il2cpp_resolve_icall export");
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
        LOGE("hud_zoom: Camera/Transform icall resolution failed");
        g_cam_api_failed = true;
        return false;
    }

    g_cam_api_resolved = true;
    LOGI("hud_zoom: Camera & Transform icalls resolved");
    return true;
}

static float finite_or(float v, float fallback) {
    return isfinite(v) ? v : fallback;
}

static float pos_finite_or(float v, float fallback) {
    return (isfinite(v) && v > 1e-6f) ? v : fallback;
}

static void cam_override_reset_locked(void) {
    g_cam_ov.zoom_scale = 1.0f;
    g_cam_ov.pitch_deg = 0.0f;
    g_cam_ov.yaw_deg = 0.0f;
    g_cam_ov.offset_x = 0.0f;
    g_cam_ov.offset_y = 0.0f;
    g_cam_ov.offset_z = 0.0f;
}

static bool cam_override_is_active(const cam_override_t *ov) {
    return fabsf(ov->zoom_scale - 1.0f) >= 1e-4f ||
           fabsf(ov->pitch_deg) >= 1e-3f ||
           fabsf(ov->yaw_deg) >= 1e-3f ||
           fabsf(ov->offset_x) >= 1e-4f ||
           fabsf(ov->offset_y) >= 1e-4f ||
           fabsf(ov->offset_z) >= 1e-4f;
}

static float cam_zoom_compute_fov(float base_fov, float scale) {
    if (!(base_fov > 1.0f && base_fov < 179.0f) || !(scale > 0.0f)) return base_fov;
    if (fabsf(scale - 1.0f) < 1e-4f) return base_fov;
    float half_rad = base_fov * 0.5f * DEG2RAD_F;
    float zoomed = 2.0f * atanf(tanf(half_rad) / scale) * RAD2DEG_F;
    if (zoomed < ZOOM_FOV_MIN) zoomed = ZOOM_FOV_MIN;
    if (zoomed > ZOOM_FOV_MAX) zoomed = ZOOM_FOV_MAX;
    return zoomed;
}

static float vec3_dist_sq(vec3_t a, vec3_t b) {
    float dx = a.x - b.x;
    float dy = a.y - b.y;
    float dz = a.z - b.z;
    return dx * dx + dy * dy + dz * dz;
}

static quat_t quat_norm(quat_t q) {
    float len_sq = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w;
    if (len_sq < 1e-12f) {
        quat_t id = {0.0f, 0.0f, 0.0f, 1.0f};
        return id;
    }
    float inv = 1.0f / sqrtf(len_sq);
    quat_t r = {q.x * inv, q.y * inv, q.z * inv, q.w * inv};
    return r;
}

static float quat_dot(quat_t a, quat_t b) {
    return a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w;
}

static quat_t quat_mul(quat_t a, quat_t b) {
    quat_t r = {
        a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z
    };
    return r;
}

static quat_t quat_angle_axis(float deg, float ax, float ay, float az) {
    float half = deg * 0.5f * DEG2RAD_F;
    float s = sinf(half);
    quat_t r = {ax * s, ay * s, az * s, cosf(half)};
    return r;
}

static void quat_basis_axes(quat_t q, vec3_t *right, vec3_t *up, vec3_t *fwd) {
    float xx = q.x * q.x, yy = q.y * q.y, zz = q.z * q.z;
    float xy = q.x * q.y, xz = q.x * q.z, yz = q.y * q.z;
    float wx = q.w * q.x, wy = q.w * q.y, wz = q.w * q.z;

    right->x = 1.0f - 2.0f * (yy + zz);
    right->y = 2.0f * (xy + wz);
    right->z = 2.0f * (xz - wy);

    up->x = 2.0f * (xy - wz);
    up->y = 1.0f - 2.0f * (xx + zz);
    up->z = 2.0f * (yz + wx);

    fwd->x = 2.0f * (xz + wy);
    fwd->y = 2.0f * (yz - wx);
    fwd->z = 1.0f - 2.0f * (xx + yy);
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

static void restore_camera_from_logical(void *cam) {
    if (!is_unity_alive(cam)) return;
    float cur_fov = g_cam_get_fov(cam);
    if (fabsf(cur_fov - g_last_applied_fov) < 0.05f) {
        g_cam_set_fov(cam, g_logical_fov);
    } else {
        g_logical_fov = cur_fov;
    }

    void *tr = g_comp_get_transform(cam);
    if (is_unity_alive(tr)) {
        vec3_t cur_lp = {0};
        g_tr_get_local_pos(tr, &cur_lp);
        if (vec3_dist_sq(cur_lp, g_last_applied_local_pos) < 1e-4f) {
            g_tr_set_local_pos(tr, &g_logical_local_pos);
        } else {
            g_logical_local_pos = cur_lp;
        }

        quat_t cur_lr = {0, 0, 0, 1};
        g_tr_get_local_rot(tr, &cur_lr);
        if (fabsf(quat_dot(cur_lr, g_last_applied_local_rot)) > 0.9998f) {
            g_tr_set_local_rot(tr, &g_logical_local_rot);
        } else {
            g_logical_local_rot = cur_lr;
        }
    }
}

static void cam_zoom_reset_main_thread_state(void) {
    g_scope_depth = 0;
    g_scope_cam = NULL;
    g_zoomed_cam = NULL;
    g_has_logical_state = false;
    g_hidden_safe_panel = NULL;
    g_hidden_arrows_parent = NULL;
    g_hidden_sp_child_count = -1;
}

static bool cam_zoom_begin_logic_scope(bool check_cam_match, void *expected_cam) {
    pthread_mutex_lock(&g_state_lock);
    cam_override_t ov = g_cam_ov;
    void *odo = g_current_odo;
    pthread_mutex_unlock(&g_state_lock);

    bool want_override = (odo != NULL) && cam_override_is_active(&ov);
    if (g_scope_depth == 0 && !want_override && !g_has_logical_state) {
        return false;
    }

    if (g_scope_depth == 0) {
        if (!resolve_camera_icalls()) return false;
        void *cam = cam_zoom_get_main_camera(odo);
        if (check_cam_match && expected_cam != cam) {
            return false;
        }
        if (!is_unity_alive(cam)) {
            if (!want_override && g_has_logical_state) {
                g_has_logical_state = false;
                g_zoomed_cam = NULL;
            }
            return false;
        }

        // 相机实例切换时，先把旧相机恢复回逻辑位姿与 FOV（防残留）
        if (g_has_logical_state && g_zoomed_cam != cam) {
            restore_camera_from_logical(g_zoomed_cam);
            g_has_logical_state = false;
            g_zoomed_cam = NULL;
        }

        if (g_has_logical_state) {
            restore_camera_from_logical(cam);
            if (!want_override) {
                // 已完整还原为逻辑 FOV 与位姿，直接放行原函数
                g_has_logical_state = false;
                g_zoomed_cam = NULL;
                return false;
            }
        }
        g_scope_cam = cam;
    }

    g_scope_depth++;
    return true;
}

static void cam_zoom_end_logic_scope(bool entered) {
    if (!entered) return;
    if (g_scope_depth <= 0) return;
    g_scope_depth--;
    if (g_scope_depth > 0) return;

    void *cam = g_scope_cam;
    g_scope_cam = NULL;
    if (!is_unity_alive(cam)) {
        g_has_logical_state = false;
        g_zoomed_cam = NULL;
        return;
    }

    pthread_mutex_lock(&g_state_lock);
    cam_override_t ov = g_cam_ov;
    void *odo = g_current_odo;
    pthread_mutex_unlock(&g_state_lock);

    if (odo == NULL || !cam_override_is_active(&ov)) {
        g_has_logical_state = false;
        g_zoomed_cam = NULL;
        return;
    }

    void *tr = g_comp_get_transform(cam);
    if (!is_unity_alive(tr)) {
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

    g_logical_fov = base_fov;
    g_logical_local_pos = base_lp;
    g_logical_local_rot = base_lr;
    g_zoomed_cam = cam;
    g_has_logical_state = true;

    if (fabsf(ov.zoom_scale - 1.0f) >= 1e-4f) {
        float zoomed = cam_zoom_compute_fov(base_fov, ov.zoom_scale);
        g_cam_set_fov(cam, zoomed);
        g_last_applied_fov = zoomed;
    } else {
        g_last_applied_fov = base_fov;
    }

    quat_t norm_wr = quat_norm(base_wr);
    if (fabsf(ov.offset_x) >= 1e-4f || fabsf(ov.offset_y) >= 1e-4f || fabsf(ov.offset_z) >= 1e-4f) {
        vec3_t right, up, fwd;
        quat_basis_axes(norm_wr, &right, &up, &fwd);
        vec3_t applied_wp = {
            base_wp.x + right.x * ov.offset_x + up.x * ov.offset_y + fwd.x * ov.offset_z,
            base_wp.y + right.y * ov.offset_x + up.y * ov.offset_y + fwd.y * ov.offset_z,
            base_wp.z + right.z * ov.offset_x + up.z * ov.offset_y + fwd.z * ov.offset_z
        };
        g_tr_set_pos(tr, &applied_wp);
    }

    if (fabsf(ov.yaw_deg) >= 1e-3f || fabsf(ov.pitch_deg) >= 1e-3f) {
        quat_t q_yaw = quat_angle_axis(ov.yaw_deg, 0.0f, 1.0f, 0.0f);
        // Unity 左手系 +X 向右：正角绕 +X 向下俯冲，故抬头取 -pitch_deg
        quat_t q_pitch = quat_angle_axis(-ov.pitch_deg, 1.0f, 0.0f, 0.0f);
        quat_t applied_wr = quat_norm(quat_mul(quat_mul(norm_wr, q_yaw), q_pitch));
        g_tr_set_rot(tr, &applied_wr);
    }

    g_tr_get_local_pos(tr, &g_last_applied_local_pos);
    g_tr_get_local_rot(tr, &g_last_applied_local_rot);
}

// ═══════════════════════════════════════════════════════════════════════════
// odometerHandler & 相机生命周期 Hooks（Unity 主线程）
// ═══════════════════════════════════════════════════════════════════════════
static void proxy_odometer_awake(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    pthread_mutex_lock(&g_state_lock);
    g_current_odo = this;
    g_hud_hidden = false;
    g_apply_pending = false;
    g_session_epoch++;
    cam_override_reset_locked();
    pthread_mutex_unlock(&g_state_lock);
    cam_zoom_reset_main_thread_state();
    ((t) g_awake_orig)(this, method_info);
}

static void proxy_odometer_update(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    bool need_apply = false;
    bool hidden = false;
    bool cur_hidden = false;
    bool instance_switched = false;

    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo != this) {
        // 新赛道实例（或 hook 装得晚于 Awake 时首次看到已有实例）：
        // 统一视为新局默认显示，消除堆地址复用或跨局残留。
        g_current_odo = this;
        g_hud_hidden = false;
        g_apply_pending = false;
        g_session_epoch++;
        cam_override_reset_locked();
        instance_switched = true;
    }
    if (g_apply_pending) {
        g_apply_pending = false;
        need_apply = true;
        hidden = g_hud_hidden;
    }
    cur_hidden = g_hud_hidden;
    pthread_mutex_unlock(&g_state_lock);

    if (instance_switched) {
        cam_zoom_reset_main_thread_state();
    }

    bool scope = cam_zoom_begin_logic_scope(false, NULL);
    ((t) g_update_orig)(this, method_info);
    cam_zoom_end_logic_scope(scope);

    if (need_apply) {
        apply_hud_hidden_to_odo(this, hidden);
    } else if (cur_hidden) {
        sync_late_proximity_arrows(this);
    }
}

static void proxy_odometer_on_destroy(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    bool reset_cam = false;
    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo == this) {
        g_current_odo = NULL;
        g_hud_hidden = false;
        g_apply_pending = false;
        g_session_epoch++;
        cam_override_reset_locked();
        reset_cam = true;
    }
    pthread_mutex_unlock(&g_state_lock);
    if (reset_cam) {
        cam_zoom_reset_main_thread_state();
    }
    ((t) g_destroy_orig)(this, method_info);
}

static void proxy_car_cam_late_update_call(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    void *my_cam = (this != NULL && g_cfg.car_cam_my_camera_field != 0)
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    bool scope = cam_zoom_begin_logic_scope(true, my_cam);
    if (this != NULL) {
        g_cam_road_mode = *(volatile uint8_t *) ((uint8_t *) this + 0x20) ? 1 : 0;
        g_cam_view_index = *(volatile int32_t *) ((uint8_t *) this + 0x64);
    }
    ((t) g_car_cam_late_orig)(this, method_info);
    cam_zoom_end_logic_scope(scope);
}

static void proxy_car_cam_set_box_cam(void *this, bool pit_in, void *method_info) {
    typedef void (*t)(void *, bool, void *);
    void *my_cam = (this != NULL && g_cfg.car_cam_my_camera_field != 0)
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    bool scope = cam_zoom_begin_logic_scope(true, my_cam);
    ((t) g_set_box_cam_orig)(this, pit_in, method_info);
    cam_zoom_end_logic_scope(scope);
}

static void *proxy_car_cam_change_view(void *this, int favourite_camera, void *method_info) {
    typedef void *(*t)(void *, int, void *);
    void *my_cam = (this != NULL && g_cfg.car_cam_my_camera_field != 0)
        ? *(void **) ((uint8_t *) this + g_cfg.car_cam_my_camera_field) : NULL;
    bool scope = cam_zoom_begin_logic_scope(true, my_cam);
    void *ret = ((t) g_change_view_orig)(this, favourite_camera, method_info);
    if (this != NULL) {
        g_cam_road_mode = *(volatile uint8_t *) ((uint8_t *) this + 0x20) ? 1 : 0;
        g_cam_view_index = *(volatile int32_t *) ((uint8_t *) this + 0x64);
    }
    cam_zoom_end_logic_scope(scope);
    return ret;
}

static void proxy_replay_tv_handling(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    bool scope = cam_zoom_begin_logic_scope(false, NULL);
    ((t) g_replay_tv_orig)(this, method_info);
    cam_zoom_end_logic_scope(scope);
}

static void proxy_cm_brain_push_state(void *this, void *state_ref, void *method_info) {
    typedef void (*t)(void *, void *, void *);
    bool scope = cam_zoom_begin_logic_scope(false, NULL);
    ((t) g_cm_push_orig)(this, state_ref, method_info);
    cam_zoom_end_logic_scope(scope);
}

// ═══════════════════════════════════════════════════════════════════════════
// Public API
// ═══════════════════════════════════════════════════════════════════════════
bool hud_hide_install_hooks(const hud_hide_hook_config_t *config) {
    if (config != NULL) g_cfg = *config;
    if (g_hooks_installed) return true;

    if (g_cfg.odo_awake_offset == 0 || g_cfg.odo_update_offset == 0 ||
        g_cfg.odo_on_destroy_offset == 0 || g_cfg.go_get_transform_offset == 0 ||
        g_cfg.go_get_component_type_offset == 0 || g_cfg.go_add_component_type_offset == 0 ||
        g_cfg.tr_get_child_offset == 0 || g_cfg.tr_get_child_count_offset == 0 ||
        g_cfg.obj_get_name_offset == 0) {
        LOGE("hud_hide: missing required offset");
        return false;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("hud_hide: failed to locate libil2cpp.so base");
        return false;
    }

    uintptr_t awake_addr = base + g_cfg.odo_awake_offset;
    g_awake_stub = shadowhook_hook_sym_addr((void *) awake_addr,
                                            (void *) proxy_odometer_awake,
                                            (void **) &g_awake_orig);
    if (g_awake_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("hud_hide: hook Awake failed: %d (%s)", err, shadowhook_to_errmsg(err));
        return false;
    }
    crash_hook_register("hudHide.Awake", (void *) awake_addr);

    uintptr_t update_addr = base + g_cfg.odo_update_offset;
    g_update_stub = shadowhook_hook_sym_addr((void *) update_addr,
                                             (void *) proxy_odometer_update,
                                             (void **) &g_update_orig);
    if (g_update_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("hud_hide: hook Update failed: %d (%s)", err, shadowhook_to_errmsg(err));
        shadowhook_unhook(g_awake_stub);
        g_awake_stub = NULL;
        return false;
    }
    crash_hook_register("hudHide.Update", (void *) update_addr);

    uintptr_t destroy_addr = base + g_cfg.odo_on_destroy_offset;
    g_destroy_stub = shadowhook_hook_sym_addr((void *) destroy_addr,
                                              (void *) proxy_odometer_on_destroy,
                                              (void **) &g_destroy_orig);
    if (g_destroy_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("hud_hide: hook OnDestroy failed: %d (%s)", err, shadowhook_to_errmsg(err));
        shadowhook_unhook(g_update_stub);
        shadowhook_unhook(g_awake_stub);
        g_update_stub = NULL;
        g_awake_stub = NULL;
        return false;
    }
    crash_hook_register("hudHide.OnDestroy", (void *) destroy_addr);

    if (g_cfg.car_cam_late_update_call_offset != 0) {
        uintptr_t addr = base + g_cfg.car_cam_late_update_call_offset;
        g_car_cam_late_stub = shadowhook_hook_sym_addr((void *) addr,
                                                       (void *) proxy_car_cam_late_update_call,
                                                       (void **) &g_car_cam_late_orig);
        if (g_car_cam_late_stub != NULL) {
            crash_hook_register("hudZoom.carCamLate", (void *) addr);
        } else {
            int err = shadowhook_get_errno();
            LOGW("hud_zoom: hook carCamLate failed: %d (%s)", err, shadowhook_to_errmsg(err));
        }
    }
    if (g_cfg.car_cam_set_box_cam_offset != 0) {
        uintptr_t addr = base + g_cfg.car_cam_set_box_cam_offset;
        g_set_box_cam_stub = shadowhook_hook_sym_addr((void *) addr,
                                                      (void *) proxy_car_cam_set_box_cam,
                                                      (void **) &g_set_box_cam_orig);
        if (g_set_box_cam_stub != NULL) {
            crash_hook_register("hudZoom.setBoxCam", (void *) addr);
        } else {
            int err = shadowhook_get_errno();
            LOGW("hud_zoom: hook setBoxCam failed: %d (%s)", err, shadowhook_to_errmsg(err));
        }
    }
    if (g_cfg.car_cam_change_view_offset != 0) {
        uintptr_t addr = base + g_cfg.car_cam_change_view_offset;
        g_change_view_stub = shadowhook_hook_sym_addr((void *) addr,
                                                      (void *) proxy_car_cam_change_view,
                                                      (void **) &g_change_view_orig);
        if (g_change_view_stub != NULL) {
            crash_hook_register("hudZoom.changeView", (void *) addr);
        } else {
            int err = shadowhook_get_errno();
            LOGW("hud_zoom: hook changeView failed: %d (%s)", err, shadowhook_to_errmsg(err));
        }
    }
    if (g_cfg.replay_tv_handling_offset != 0) {
        uintptr_t addr = base + g_cfg.replay_tv_handling_offset;
        g_replay_tv_stub = shadowhook_hook_sym_addr((void *) addr,
                                                    (void *) proxy_replay_tv_handling,
                                                    (void **) &g_replay_tv_orig);
        if (g_replay_tv_stub != NULL) {
            crash_hook_register("hudZoom.replayTv", (void *) addr);
        } else {
            int err = shadowhook_get_errno();
            LOGW("hud_zoom: hook replayTv failed: %d (%s)", err, shadowhook_to_errmsg(err));
        }
    }
    if (g_cfg.cm_brain_push_state_offset != 0) {
        uintptr_t addr = base + g_cfg.cm_brain_push_state_offset;
        g_cm_push_stub = shadowhook_hook_sym_addr((void *) addr,
                                                  (void *) proxy_cm_brain_push_state,
                                                  (void **) &g_cm_push_orig);
        if (g_cm_push_stub != NULL) {
            crash_hook_register("hudZoom.cmPush", (void *) addr);
        } else {
            int err = shadowhook_get_errno();
            LOGW("hud_zoom: hook cmPush failed: %d (%s)", err, shadowhook_to_errmsg(err));
        }
    }

    g_hooks_installed = 1;
    LOGI("hud_hide: hooks installed (Awake=0x%" PRIxPTR " Update=0x%" PRIxPTR " OnDestroy=0x%" PRIxPTR " zoom=%d)",
         awake_addr, update_addr, destroy_addr, g_car_cam_late_stub != NULL ? 1 : 0);
    return true;
}

void hud_hide_uninstall_hooks(void) {
    if (!g_hooks_installed) return;
    if (g_cm_push_stub) { shadowhook_unhook(g_cm_push_stub); g_cm_push_stub = NULL; }
    if (g_replay_tv_stub) { shadowhook_unhook(g_replay_tv_stub); g_replay_tv_stub = NULL; }
    if (g_change_view_stub) { shadowhook_unhook(g_change_view_stub); g_change_view_stub = NULL; }
    if (g_set_box_cam_stub) { shadowhook_unhook(g_set_box_cam_stub); g_set_box_cam_stub = NULL; }
    if (g_car_cam_late_stub) { shadowhook_unhook(g_car_cam_late_stub); g_car_cam_late_stub = NULL; }
    if (g_destroy_stub) { shadowhook_unhook(g_destroy_stub); g_destroy_stub = NULL; }
    if (g_update_stub) { shadowhook_unhook(g_update_stub); g_update_stub = NULL; }
    if (g_awake_stub) { shadowhook_unhook(g_awake_stub); g_awake_stub = NULL; }
    pthread_mutex_lock(&g_state_lock);
    g_current_odo = NULL;
    g_hud_hidden = false;
    g_apply_pending = false;
    g_session_epoch++;
    cam_override_reset_locked();
    pthread_mutex_unlock(&g_state_lock);
    cam_zoom_reset_main_thread_state();
    g_hooks_installed = 0;
}

int hud_hide_toggle(void) {
    if (!g_hooks_installed) return -1;
    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo == NULL) {
        pthread_mutex_unlock(&g_state_lock);
        return -1;
    }
    g_hud_hidden = !g_hud_hidden;
    // 恢复 HUD 时刻意保留 g_cam_ov（缩放/视角/位置），仅在长按 3 秒或退赛/重开复位
    g_apply_pending = true;
    int ret = g_hud_hidden ? 1 : 0;
    pthread_mutex_unlock(&g_state_lock);
    LOGI("hud_hide_toggle -> %d (pending Unity frame)", ret);
    return ret;
}

bool hud_hide_is_hidden(void) {
    if (!g_hooks_installed) return false;
    pthread_mutex_lock(&g_state_lock);
    bool hidden = (g_current_odo != NULL) && g_hud_hidden;
    pthread_mutex_unlock(&g_state_lock);
    return hidden;
}

int hud_hide_restore(void) {
    if (!g_hooks_installed) return -1;
    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo == NULL) {
        pthread_mutex_unlock(&g_state_lock);
        return -1;
    }
    if (!g_hud_hidden) {
        pthread_mutex_unlock(&g_state_lock);
        return 1;
    }
    g_hud_hidden = false;
    // 恢复 HUD 时保留 g_cam_ov（缩放/视角/位置）
    g_apply_pending = true;
    pthread_mutex_unlock(&g_state_lock);
    LOGI("hud_hide_restore -> 0 (pending Unity frame, camera preserved)");
    return 0;
}

void hud_hide_set_camera_params(float zoom_scale, float pitch_deg, float yaw_deg,
                                float offset_x, float offset_y, float offset_z) {
    if (!g_hooks_installed) return;
    float z = pos_finite_or(zoom_scale, 1.0f);
    float p = finite_or(pitch_deg, 0.0f);
    float y = finite_or(yaw_deg, 0.0f);
    float ox = finite_or(offset_x, 0.0f);
    float oy = finite_or(offset_y, 0.0f);
    float oz = finite_or(offset_z, 0.0f);

    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo == NULL || !g_hud_hidden) {
        pthread_mutex_unlock(&g_state_lock);
        return;
    }
    g_cam_ov.zoom_scale = z;
    g_cam_ov.pitch_deg = p;
    g_cam_ov.yaw_deg = y;
    g_cam_ov.offset_x = ox;
    g_cam_ov.offset_y = oy;
    g_cam_ov.offset_z = oz;
    pthread_mutex_unlock(&g_state_lock);
}

void hud_hide_reset_camera(void) {
    if (!g_hooks_installed) return;
    pthread_mutex_lock(&g_state_lock);
    cam_override_reset_locked();
    pthread_mutex_unlock(&g_state_lock);
    LOGI("hud_hide_reset_camera -> default (1.0x, 0 deg, 0 m)");
}

bool hud_hide_has_custom_camera(void) {
    if (!g_hooks_installed) return false;
    pthread_mutex_lock(&g_state_lock);
    bool active = (g_current_odo != NULL) && cam_override_is_active(&g_cam_ov);
    pthread_mutex_unlock(&g_state_lock);
    return active;
}

int hud_hide_get_session_epoch(void) {
    if (!g_hooks_installed) return 0;
    pthread_mutex_lock(&g_state_lock);
    int epoch = g_session_epoch;
    pthread_mutex_unlock(&g_state_lock);
    return epoch;
}

void hud_hide_get_cam_view_state(int *out_view_index, bool *out_road_cam) {
    if (out_view_index) *out_view_index = (int) g_cam_view_index;
    if (out_road_cam) *out_road_cam = (g_cam_road_mode != 0);
}
