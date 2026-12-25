// ═══════════════════════════════════════════════════════════════════════════
// settings_defaults_hook.c — 游戏「新安装默认设置」覆写
//
// 原理与全部字段映射见 settings_defaults_hook.h 头注释。本文件只做两件事：
//   1. hook GlobalVariables.initializeSettingValuesForOpenGl / ForVulkan；
//   2. orig 之后读 GlobalVariables.sV（静态字段）并覆写默认值。
//
// 为什么只改这两个函数（而不是 hook loadPlayerSettings 返回值）：
//   `MenuUIAnimator.Awake`（0x1A8D178）与 `GlobalVariables.retrievePlayerSettings`
//   在 `loadPlayerSettings()` 失败（= 新安装无存档）后才调这两个初始化函数——
//   这是游戏自己的"新档默认值"唯一入口。已装游戏的老用户有存档，这两个函数
//   不会被调用 ⇒ 零影响、零存档污染（不写任何持久化字段，只见 `sV` 内存对象）。
// ═══════════════════════════════════════════════════════════════════════════
#include "settings_defaults_hook.h"
#include "native_log.h"
#include "shadowhook.h"

#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <stdatomic.h>
#include <stdint.h>
#include <string.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

// settingsValues 8.1.0 字段偏移（dump.cs，与头注释一致）
#define OFF_GRAPHICS_QUALITY        0x10
#define OFF_GRAPHICS_REFLECTION     0x14
#define OFF_GRAPHICS_RESOLUTION     0x18
#define OFF_GRAPHICS_OPPONENTS      0x1C
#define OFF_GRAPHICS_FRAMERATE      0x20
#define OFF_GRAPHICS_SHADOW         0x24
#define OFF_GRAPHICS_SPECIAL_FX     0x28
#define OFF_GAME_CONTROL_LAYOUT     0x2C
#define OFF_GAME_RACING_LINE        0x30
#define OFF_GAME_AUTO_BRAKE         0x34
#define OFF_GAME_AUTO_STEER         0x38
#define OFF_GAME_PENALTIES          0x3C
#define OFF_GAME_RACE_LENGTH        0x40
#define OFF_GAME_DAMAGES            0x44
#define OFF_GAME_FAILURES           0x48
#define OFF_GAME_DIFFICULTY         0x4C
#define OFF_GAME_SAFETY_CAR         0x50
#define OFF_GAME_DRIVE_MODE         0x54
#define OFF_GAME_FUEL_CONSUMPTION   0x58
#define OFF_GAME_WEATHER            0x6C
#define OFF_ANDROID_USES_GIRO       0x90
#define OFF_CAMERA_TILT_ENABLED     0x94

static atomic_bool g_hooks_installed = false;

static void *g_init_gl_stub = NULL;
static void (*g_init_gl_orig)(void *method_info) = NULL;
static void *g_init_vk_stub = NULL;
static void (*g_init_vk_orig)(void *method_info) = NULL;
static void *g_proc_auth_stub = NULL;
static void (*g_proc_auth_orig)(void *self, int32_t status, void *method_info) = NULL;
static void (*g_first_conn_no_fn)(void *self, void *method_info) = NULL;

// ── libil2cpp.so 基址与 ELF 导出解析（与 race_length_hook.c 同款）──
typedef struct {
    const char *target;
    uintptr_t base;
} mod_lookup_t;

static int find_module_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    mod_lookup_t *ctx = (mod_lookup_t *) data;
    if (info->dlpi_name && strstr(info->dlpi_name, ctx->target)) {
        ctx->base = (uintptr_t) info->dlpi_addr;
        return 1;
    }
    return 0;
}

static uintptr_t get_il2cpp_base(void) {
    mod_lookup_t ctx = { "libil2cpp.so", 0 };
    dl_iterate_phdr(find_module_cb, &ctx);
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
    for (Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB:   symtab   = (Elf64_Sym *) (base + d->d_un.d_ptr); break;
            case DT_STRTAB:   strtab   = (const char *) (base + d->d_un.d_ptr); break;
            case DT_GNU_HASH: gnu_hash = (uint32_t *) (base + d->d_un.d_ptr); break;
        }
    }
    if (symtab == NULL || strtab == NULL || gnu_hash == NULL) return NULL;

    uint32_t nbuckets = gnu_hash[0];
    uint32_t symoffset = gnu_hash[1];
    uint32_t bloom_size = gnu_hash[2];
    uint64_t *bloom = (uint64_t *) (gnu_hash + 4);
    uint32_t *buckets = (uint32_t *) (bloom + bloom_size);
    uint32_t *chain = buckets + nbuckets;

    uint32_t max_symidx = 0;
    for (uint32_t i = 0; i < nbuckets; i++) {
        if (buckets[i] > max_symidx) max_symidx = buckets[i];
    }
    if (max_symidx >= symoffset) {
        uint32_t ci = max_symidx - symoffset;
        while ((chain[ci] & 1U) == 0) ci++;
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

// ── IL2CPP 静态字段读取（GlobalVariables.sV）──
typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_field_from_name_t)(void *klass, const char *name);
typedef void (*il2cpp_field_static_get_value_t)(void *field, void *value);

static il2cpp_domain_get_t g_domain_get = NULL;
static il2cpp_domain_get_assemblies_t g_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t g_assembly_get_image = NULL;
static il2cpp_class_from_name_t g_class_from_name = NULL;
static il2cpp_class_get_field_from_name_t g_class_get_field_from_name = NULL;
static il2cpp_field_static_get_value_t g_field_static_get_value = NULL;

static int g_api_resolved = 0;   // 0=未尝试 1=成功 2=失败（防每次重扫）
static void *g_sv_field = NULL;  // GlobalVariables.sV 的 FieldInfo（缓存）

static int resolve_api(void) {
    if (g_api_resolved) return g_api_resolved == 1;
    g_api_resolved = 2;
    uintptr_t base = get_il2cpp_base();
    if (base == 0) return 0;
    g_domain_get = (il2cpp_domain_get_t) find_il2cpp_export(base, "il2cpp_domain_get");
    g_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export(base, "il2cpp_domain_get_assemblies");
    g_assembly_get_image = (il2cpp_assembly_get_image_t) find_il2cpp_export(base, "il2cpp_assembly_get_image");
    g_class_from_name = (il2cpp_class_from_name_t) find_il2cpp_export(base, "il2cpp_class_from_name");
    g_class_get_field_from_name = (il2cpp_class_get_field_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_field_from_name");
    g_field_static_get_value = (il2cpp_field_static_get_value_t) find_il2cpp_export(base, "il2cpp_field_static_get_value");
    if (!g_domain_get || !g_domain_get_assemblies || !g_assembly_get_image ||
        !g_class_from_name || !g_class_get_field_from_name || !g_field_static_get_value) {
        LOGE("settings_defaults: il2cpp exports missing");
        return 0;
    }
    g_api_resolved = 1;
    return 1;
}

static void *resolve_sv_field(void) {
    if (g_sv_field != NULL) return g_sv_field;
    if (!resolve_api()) return NULL;
    size_t n = 0;
    void **asms = g_domain_get_assemblies(g_domain_get(), &n);
    if (asms == NULL) return NULL;
    for (size_t i = 0; i < n; i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;
        void *klass = g_class_from_name(image, "", "GlobalVariables");
        if (klass == NULL) continue;
        void *field = g_class_get_field_from_name(klass, "sV");
        if (field != NULL) {
            g_sv_field = field;
            LOGI("settings_defaults: GlobalVariables.sV field resolved: %p", field);
            return field;
        }
    }
    return NULL;
}

// orig 之后把 sV 的新档默认值覆写为模块期望值。
// sV 可能在两次初始化间被重建（每次 initialize 后 sV 非空），故每次现取。
static void apply_defaults(void) {
    void *field = resolve_sv_field();
    if (field == NULL) {
        NLOGW("settings_defaults: GlobalVariables.sV field not resolved");
        return;
    }
    void *sv = NULL;
    g_field_static_get_value(field, &sv);
    if (sv == NULL) {
        NLOGW("settings_defaults: sV is null after initialize");
        return;
    }

    uint8_t *p = (uint8_t *) sv;
    *(int32_t *) (p + OFF_GRAPHICS_QUALITY)      = 2;   // 高
    *(int32_t *) (p + OFF_GRAPHICS_REFLECTION)   = 0;   // 关
    *(int32_t *) (p + OFF_GRAPHICS_RESOLUTION)   = 3;   // 极致
    *(int32_t *) (p + OFF_GRAPHICS_OPPONENTS)    = 4;   // 22 人
    *(int32_t *) (p + OFF_GRAPHICS_FRAMERATE)    = 1;   // 60
    *(int32_t *) (p + OFF_GRAPHICS_SHADOW)       = 0;   // 实时阴影：关
    *(int32_t *) (p + OFF_GRAPHICS_SPECIAL_FX)   = 0;   // 关
    *(int32_t *) (p + OFF_GAME_CONTROL_LAYOUT)   = 0;   // 陀螺仪
    *(int32_t *) (p + OFF_GAME_RACING_LINE)      = 1;   // 开
    *(int32_t *) (p + OFF_GAME_AUTO_BRAKE)       = 0;   // 关
    *(float *)   (p + OFF_GAME_AUTO_STEER)       = 0.0f; // 关（转向辅助）
    *(int32_t *) (p + OFF_GAME_PENALTIES)        = 0;   // 关
    *(int32_t *) (p + OFF_GAME_RACE_LENGTH)      = 0;   // 3 laps
    *(int32_t *) (p + OFF_GAME_DAMAGES)          = 0;   // 关
    *(int32_t *) (p + OFF_GAME_FAILURES)         = 0;   // 关
    *(int32_t *) (p + OFF_GAME_DIFFICULTY)       = 100; // 100
    *(int32_t *) (p + OFF_GAME_SAFETY_CAR)       = 1;   // 开
    *(int32_t *) (p + OFF_GAME_DRIVE_MODE)       = 1;   // 模拟
    *(int32_t *) (p + OFF_GAME_FUEL_CONSUMPTION) = 1;   // 开
    *(int32_t *) (p + OFF_GAME_WEATHER)          = 1;   // 晴天
    *(int32_t *) (p + OFF_ANDROID_USES_GIRO)     = 1;   // 使用陀螺仪：勾选
    *(int32_t *) (p + OFF_CAMERA_TILT_ENABLED)   = 0;   // 摄像机跟随倾斜：不勾选

    LOGI("settings_defaults: applied custom new-install defaults to sV=%p", sv);
}

// GlobalVariables.initializeSettingValuesForOpenGl() / ForVulkan()
//   静态方法 ABI：x0 = method_info（无 this）
static void proxy_init_gl(void *method_info) {
    ((void (*)(void *)) g_init_gl_orig)(method_info);
    apply_defaults();
}

static void proxy_init_vk(void *method_info) {
    ((void (*)(void *)) g_init_vk_orig)(method_info);
    apply_defaults();
}

// MenuUIAnimator.ProcessAuthentication(SignInStatus status)
//   实例方法 ABI：x0 = this, w1 = status (0 = Success), x2 = method_info
//   登录失败且未写 PlayerPrefs("firstConn") 时游戏会弹首次 "Sign in" 提示窗；
//   先调原生 firstConnNo() 置位 PlayerPrefs("firstConn")=1 再放行 orig，使游戏直走 ClearAccountUI()。
static void proxy_process_auth(void *self, int32_t status, void *method_info) {
    if (status != 0 && g_first_conn_no_fn != NULL) {
        g_first_conn_no_fn(self, NULL);
        LOGI("settings_defaults: suppressed first-time Sign in popup (status=%d)", status);
    }
    ((void (*)(void *, int32_t, void *)) g_proc_auth_orig)(self, status, method_info);
}

static bool install_one(uintptr_t base, uintptr_t offset, void *proxy, void **orig_out,
                        void **stub_out, const char *name) {
    if (offset == 0) return false;
    void *target = (void *) (base + offset);
    void *stub = shadowhook_hook_func_addr(target, proxy, orig_out);
    if (stub == NULL) {
        LOGE("settings_defaults: hook %s @ 0x%" PRIxPTR " failed (errno=%d)",
             name, offset, shadowhook_get_errno());
        return false;
    }
    *stub_out = stub;
    LOGI("settings_defaults: hooked %s @ 0x%" PRIxPTR, name, (uintptr_t) target);
    return true;
}

bool settings_defaults_install_hooks(const settings_defaults_config_t *cfg) {
    if (cfg == NULL) return false;
    if (atomic_load(&g_hooks_installed)) return true;

    uintptr_t base = get_il2cpp_base();
    if (base == 0) {
        NLOGW("settings_defaults: libil2cpp.so base not found yet");
        return false;
    }

    bool ok = true;
    ok &= install_one(base, cfg->initialize_settings_opengl_offset,
                      (void *) proxy_init_gl, (void **) &g_init_gl_orig,
                      &g_init_gl_stub, "GlobalVariables.initializeSettingValuesForOpenGl");
    ok &= install_one(base, cfg->initialize_settings_vulkan_offset,
                      (void *) proxy_init_vk, (void **) &g_init_vk_orig,
                      &g_init_vk_stub, "GlobalVariables.initializeSettingValuesForVulkan");
    if (cfg->menu_first_conn_no_offset != 0) {
        g_first_conn_no_fn = (void (*)(void *, void *)) (base + cfg->menu_first_conn_no_offset);
    }
    if (cfg->menu_process_auth_offset != 0) {
        ok &= install_one(base, cfg->menu_process_auth_offset,
                          (void *) proxy_process_auth, (void **) &g_proc_auth_orig,
                          &g_proc_auth_stub, "MenuUIAnimator.ProcessAuthentication");
    }

    atomic_store(&g_hooks_installed, true);
    LOGI("settings_defaults: hooks installed (ok=%d, base=0x%" PRIxPTR ")", ok ? 1 : 0, base);
    return ok;
}
