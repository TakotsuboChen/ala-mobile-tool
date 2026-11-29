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

static hud_hide_hook_config_t g_cfg = {0};

static void *g_awake_stub = NULL;
static void *g_awake_orig = NULL;
static void *g_update_stub = NULL;
static void *g_update_orig = NULL;
static void *g_destroy_stub = NULL;
static void *g_destroy_orig = NULL;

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

static void *g_get_gameobject_mi = NULL;
static void *g_cg_klass = NULL;
static const void *g_cg_type = NULL;
static void *g_cg_set_alpha_mi = NULL;
static void *g_cg_set_interactable_mi = NULL;
static void *g_cg_set_blocks_raycasts_mi = NULL;
static bool  g_api_resolved = false;

static pthread_mutex_t g_state_lock = PTHREAD_MUTEX_INITIALIZER;
static void *g_current_odo = NULL;
static bool  g_hud_hidden = false;
static bool  g_apply_pending = false;
static volatile int g_hooks_installed = 0;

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

static int apply_safe_panel(void *safe_panel_go, bool hidden) {
    if (!is_unity_alive(safe_panel_go)) return 0;
    void *sp_tr = g_go_get_transform(safe_panel_go, NULL);
    if (!is_unity_alive(sp_tr)) return 0;

    int applied = 0;
    int child_count = g_transform_get_child_count(sp_tr, NULL);
    const size_t target_cnt = sizeof(k_safe_panel_targets) / sizeof(k_safe_panel_targets[0]);

    for (int i = 0; i < child_count; i++) {
        void *ch_tr = g_transform_get_child(sp_tr, i, NULL);
        if (!is_unity_alive(ch_tr)) continue;
        void *ch_go = get_real_gameobject(ch_tr);
        if (!is_unity_alive(ch_go)) continue;

        void *name_str = g_object_get_name(ch_go, NULL);
        bool match = name_matches_any(name_str, k_safe_panel_targets, target_cnt);
        // 小地图外框在 8.1.0 名为 "Image"（自身是 Mask/背景图），真正挂 IRDSUIMinimap 的
        // 子节点叫 "TrackMap"。找到含 TrackMap 子物体的直接容器一起隐藏，避免留下空框。
        if (!match && il2cpp_string_equals_ascii(name_str, "Image")) {
            if (subtree_contains_name(ch_tr, "TrackMap", 2)) {
                match = true;
            }
        }
        if (match) {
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

    int applied = 0;
    applied += apply_safe_panel(safe_panel_go, hidden);
    applied += apply_controls_panel(panel_go, hidden);
    LOGI("hud_hide: applied hidden=%d targets=%d", hidden ? 1 : 0, applied);
}

// ═══════════════════════════════════════════════════════════════════════════
// odometerHandler 生命周期 Hooks（Unity 主线程）
// ═══════════════════════════════════════════════════════════════════════════
static void proxy_odometer_awake(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    pthread_mutex_lock(&g_state_lock);
    g_current_odo = this;
    g_hud_hidden = false;
    g_apply_pending = false;
    pthread_mutex_unlock(&g_state_lock);
    ((t) g_awake_orig)(this, method_info);
}

static void proxy_odometer_update(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    ((t) g_update_orig)(this, method_info);

    bool need_apply = false;
    bool hidden = false;

    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo != this) {
        // 新赛道实例（或 hook 装得晚于 Awake 时首次看到已有实例）：
        // 统一视为新局默认显示，消除堆地址复用或跨局残留。
        g_current_odo = this;
        g_hud_hidden = false;
        g_apply_pending = false;
    }
    if (g_apply_pending) {
        g_apply_pending = false;
        need_apply = true;
        hidden = g_hud_hidden;
    }
    pthread_mutex_unlock(&g_state_lock);

    if (need_apply) {
        apply_hud_hidden_to_odo(this, hidden);
    }
}

static void proxy_odometer_on_destroy(void *this, void *method_info) {
    typedef void (*t)(void *, void *);
    pthread_mutex_lock(&g_state_lock);
    if (g_current_odo == this) {
        g_current_odo = NULL;
        g_hud_hidden = false;
        g_apply_pending = false;
    }
    pthread_mutex_unlock(&g_state_lock);
    ((t) g_destroy_orig)(this, method_info);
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

    g_hooks_installed = 1;
    LOGI("hud_hide: hooks installed (Awake=0x%" PRIxPTR " Update=0x%" PRIxPTR " OnDestroy=0x%" PRIxPTR ")",
         awake_addr, update_addr, destroy_addr);
    return true;
}

void hud_hide_uninstall_hooks(void) {
    if (!g_hooks_installed) return;
    if (g_destroy_stub) { shadowhook_unhook(g_destroy_stub); g_destroy_stub = NULL; }
    if (g_update_stub) { shadowhook_unhook(g_update_stub); g_update_stub = NULL; }
    if (g_awake_stub) { shadowhook_unhook(g_awake_stub); g_awake_stub = NULL; }
    pthread_mutex_lock(&g_state_lock);
    g_current_odo = NULL;
    g_hud_hidden = false;
    g_apply_pending = false;
    pthread_mutex_unlock(&g_state_lock);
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
    g_apply_pending = true;
    int ret = g_hud_hidden ? 1 : 0;
    pthread_mutex_unlock(&g_state_lock);
    LOGI("hud_hide_toggle -> %d (pending Unity frame)", ret);
    return ret;
}
