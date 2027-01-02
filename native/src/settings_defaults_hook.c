// ═══════════════════════════════════════════════════════════════════════════
// settings_defaults_hook.c — 游戏「新安装默认设置」覆写
//
// 原理与全部字段映射见 settings_defaults_hook.h 头注释。本文件做三件事：
//   1. hook GlobalVariables.initializeSettingValuesForOpenGl / ForVulkan；
//   2. orig 之后读 GlobalVariables.sV（静态字段）并覆写默认值，并在
//      !PlayerPrefs.HasKey("SelFlag") 时写入默认国家 "cn"（中国）+ Save()；
//   3. hook MenuUIAnimator.ProcessAuthentication 抑制新安装首次 Sign in 弹窗。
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
static void *g_load_settings_stub = NULL;
static uint8_t (*g_load_settings_orig)(void *method_info) = NULL;
static void *g_ctrl_adjust_start_stub = NULL;
static void (*g_ctrl_adjust_start_orig)(void *self, void *method_info) = NULL;
static void *g_ctrl_android_gyro_stub = NULL;
static void (*g_ctrl_android_gyro_orig)(void *self, uint8_t val, void *method_info) = NULL;
static uint32_t g_ctrl_gyro_option_field = 0x120;
static atomic_int g_android_hw_gyro = -1; // -1=未检测 0=无硬件陀螺仪/重力传感器 1=可用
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

// ── IL2CPP 静态字段与方法调用（GlobalVariables.sV / UnityEngine.PlayerPrefs）──
typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_field_from_name_t)(void *klass, const char *name);
typedef void (*il2cpp_field_static_get_value_t)(void *field, void *value);
typedef void *(*il2cpp_class_get_method_from_name_t)(void *klass, const char *name, int argc);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);
typedef void *(*il2cpp_string_new_t)(const char *str);
typedef void *(*il2cpp_object_unbox_t)(void *obj);

static il2cpp_domain_get_t g_domain_get = NULL;
static il2cpp_domain_get_assemblies_t g_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t g_assembly_get_image = NULL;
static il2cpp_class_from_name_t g_class_from_name = NULL;
static il2cpp_class_get_field_from_name_t g_class_get_field_from_name = NULL;
static il2cpp_field_static_get_value_t g_field_static_get_value = NULL;
static il2cpp_class_get_method_from_name_t g_class_get_method_from_name = NULL;
static il2cpp_runtime_invoke_t g_runtime_invoke = NULL;
static il2cpp_string_new_t g_string_new = NULL;
static il2cpp_object_unbox_t g_object_unbox = NULL;

static int g_api_resolved = 0;   // 0=未尝试 1=成功 2=失败（防每次重扫）
static void *g_sv_field = NULL;  // GlobalVariables.sV 的 FieldInfo（缓存）
static int g_pp_resolved = 0;    // 0=未尝试 1=成功 2=失败
static void *g_pp_has_key = NULL;
static void *g_pp_set_string = NULL;
static void *g_pp_save = NULL;
static int g_gyro_support_cached = -1; // -1=未查询 0=不支持 1=支持 2=解析失败
static int g_go_set_active_resolved = 0; // 0=未尝试 1=成功 2=失败
static void *g_go_set_active = NULL;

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
    g_class_get_method_from_name = (il2cpp_class_get_method_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_method_from_name");
    g_runtime_invoke = (il2cpp_runtime_invoke_t) find_il2cpp_export(base, "il2cpp_runtime_invoke");
    g_string_new = (il2cpp_string_new_t) find_il2cpp_export(base, "il2cpp_string_new");
    g_object_unbox = (il2cpp_object_unbox_t) find_il2cpp_export(base, "il2cpp_object_unbox");
    if (!g_domain_get || !g_domain_get_assemblies || !g_assembly_get_image ||
        !g_class_from_name || !g_class_get_field_from_name || !g_field_static_get_value) {
        LOGE("settings_defaults: il2cpp exports missing");
        return 0;
    }
    g_api_resolved = 1;
    return 1;
}

static int resolve_player_prefs(void) {
    if (g_pp_resolved) return g_pp_resolved == 1;
    g_pp_resolved = 2;
    if (!resolve_api() || !g_class_get_method_from_name || !g_runtime_invoke ||
        !g_string_new || !g_object_unbox) {
        NLOGW("settings_defaults: il2cpp invoke exports missing for PlayerPrefs");
        return 0;
    }
    size_t n = 0;
    void **asms = g_domain_get_assemblies(g_domain_get(), &n);
    if (asms == NULL) return 0;
    for (size_t i = 0; i < n; i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;
        void *klass = g_class_from_name(image, "UnityEngine", "PlayerPrefs");
        if (klass == NULL) continue;
        g_pp_has_key = g_class_get_method_from_name(klass, "HasKey", 1);
        g_pp_set_string = g_class_get_method_from_name(klass, "SetString", 2);
        g_pp_save = g_class_get_method_from_name(klass, "Save", 0);
        if (g_pp_has_key != NULL && g_pp_set_string != NULL) {
            g_pp_resolved = 1;
            LOGI("settings_defaults: PlayerPrefs methods resolved (hasKey=%p setString=%p save=%p)",
                 g_pp_has_key, g_pp_set_string, g_pp_save);
            return 1;
        }
    }
    NLOGW("settings_defaults: UnityEngine.PlayerPrefs methods not found");
    return 0;
}

// 新安装时默认选择中国（Resources/country 中 China 的 code 为全小写 "cn"）。
// 仅在 PlayerPrefs 尚无 "SelFlag" 键时写入，避免覆盖已有选择。
static void apply_default_country(void) {
    if (!resolve_player_prefs()) return;
    void *key = g_string_new("SelFlag");
    if (key == NULL) return;

    void *has_args[1] = { key };
    void *exc = NULL;
    void *ret = g_runtime_invoke(g_pp_has_key, NULL, has_args, &exc);
    if (exc != NULL || ret == NULL) {
        NLOGW("settings_defaults: PlayerPrefs.HasKey(SelFlag) failed (exc=%p ret=%p)", exc, ret);
        return;
    }
    uint8_t has_key = *(uint8_t *) g_object_unbox(ret);
    if (has_key != 0) {
        LOGI("settings_defaults: PlayerPrefs SelFlag already set, keeping existing country");
        return;
    }

    void *val = g_string_new("cn");
    if (val == NULL) return;
    void *set_args[2] = { key, val };
    exc = NULL;
    g_runtime_invoke(g_pp_set_string, NULL, set_args, &exc);
    if (exc != NULL) {
        NLOGW("settings_defaults: PlayerPrefs.SetString(SelFlag, cn) threw (exc=%p)", exc);
        return;
    }
    if (g_pp_save != NULL) {
        exc = NULL;
        g_runtime_invoke(g_pp_save, NULL, NULL, &exc);
        if (exc != NULL) {
            NLOGW("settings_defaults: PlayerPrefs.Save() threw (exc=%p)", exc);
        }
    }
    LOGI("settings_defaults: applied default country SelFlag=cn");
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

// 通过 UnityEngine.SystemInfo.get_supportsGyroscope() 查询当前设备是否具备硬件陀螺仪。
// 返回值：1=支持硬件陀螺仪，0=不支持（仅重力加速度计），-1=查询失败。
// 无硬件陀螺仪的手机（如华为畅享 50 Pro CTR-AL00 / 畅享 70S GFY-AL00）若被置位
// sV._androidUsesGiro=1，IRDSPlayerControls 会走 Input.gyro.gravity（恒 0）且设置页
// 因 !supportsGyroscope 隐藏复选框导致用户无法自行关闭，彻底锁死重力感应转向。
static int query_supports_gyroscope(void) {
    if (g_gyro_support_cached == 0 || g_gyro_support_cached == 1) {
        return g_gyro_support_cached;
    }
    if (g_gyro_support_cached == 2) return -1;
    if (!resolve_api() || !g_class_get_method_from_name || !g_runtime_invoke || !g_object_unbox) {
        g_gyro_support_cached = 2;
        NLOGW("settings_defaults: il2cpp invoke exports missing for SystemInfo.supportsGyroscope");
        return -1;
    }
    size_t n = 0;
    void **asms = g_domain_get_assemblies(g_domain_get(), &n);
    if (asms == NULL) {
        g_gyro_support_cached = 2;
        return -1;
    }
    void *getter = NULL;
    for (size_t i = 0; i < n; i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;
        void *klass = g_class_from_name(image, "UnityEngine", "SystemInfo");
        if (klass == NULL) continue;
        getter = g_class_get_method_from_name(klass, "get_supportsGyroscope", 0);
        if (getter != NULL) break;
    }
    if (getter == NULL) {
        g_gyro_support_cached = 2;
        NLOGW("settings_defaults: UnityEngine.SystemInfo.get_supportsGyroscope not found");
        return -1;
    }
    void *exc = NULL;
    void *ret = g_runtime_invoke(getter, NULL, NULL, &exc);
    if (exc != NULL || ret == NULL) {
        g_gyro_support_cached = 2;
        NLOGW("settings_defaults: SystemInfo.get_supportsGyroscope() failed (exc=%p ret=%p)", exc, ret);
        return -1;
    }
    uint8_t supported = *(uint8_t *) g_object_unbox(ret);
    g_gyro_support_cached = supported != 0 ? 1 : 0;
    LOGI("settings_defaults: SystemInfo.supportsGyroscope=%d", g_gyro_support_cached);
    return g_gyro_support_cached;
}

// 综合判定当前设备是否具备可用的硬件陀螺仪：
// 1) Android SensorManager 已确认缺失 TYPE_GYROSCOPE 或 TYPE_GRAVITY（hw==0）→ 直接判不可用
//    （防止部分无实体陀螺仪手机靠磁力计虚拟传感器让 Unity supportsGyroscope 误返 true，而 Input.gyro.gravity 恒 0）；
// 2) 否则再查 UnityEngine.SystemInfo.get_supportsGyroscope()，仅明确为 1 时才判可用。
static int is_gyro_usable(void) {
    int hw = atomic_load(&g_android_hw_gyro);
    if (hw == 0) return 0;
    int unity = query_supports_gyroscope();
    if (unity == 0) return 0;
    if (unity == 1) return 1;
    return (hw == 1) ? 1 : 0;
}

static void hide_game_object(void *go) {
    if (go == NULL) return;
    if (!g_go_set_active_resolved) {
        g_go_set_active_resolved = 2;
        if (resolve_api() && g_class_get_method_from_name && g_runtime_invoke) {
            size_t n = 0;
            void **asms = g_domain_get_assemblies(g_domain_get(), &n);
            for (size_t i = 0; asms != NULL && i < n; i++) {
                void *image = g_assembly_get_image(asms[i]);
                if (image == NULL) continue;
                void *klass = g_class_from_name(image, "UnityEngine", "GameObject");
                if (klass == NULL) continue;
                void *m = g_class_get_method_from_name(klass, "SetActive", 1);
                if (m != NULL) {
                    g_go_set_active = m;
                    g_go_set_active_resolved = 1;
                    break;
                }
            }
        }
    }
    if (g_go_set_active_resolved != 1 || g_go_set_active == NULL) {
        NLOGW("settings_defaults: UnityEngine.GameObject.SetActive(bool) not resolved");
        return;
    }
    uint8_t active = 0;
    void *args[1] = { &active };
    void *exc = NULL;
    g_runtime_invoke(g_go_set_active, go, args, &exc);
    if (exc != NULL) {
        NLOGW("settings_defaults: GameObject.SetActive(false) threw (exc=%p)", exc);
    } else {
        LOGI("settings_defaults: hidden androidGyroOption UI (%p) on non-gyro device", go);
    }
}

static void sanitize_gyro_setting_if_unsupported(const char *reason) {
    if (is_gyro_usable()) return;
    void *field = resolve_sv_field();
    if (field == NULL) return;
    void *sv = NULL;
    g_field_static_get_value(field, &sv);
    if (sv == NULL) return;
    int32_t *gyro_ptr = (int32_t *) ((uint8_t *) sv + OFF_ANDROID_USES_GIRO);
    if (*gyro_ptr != 0) {
        *gyro_ptr = 0;
        LOGI("settings_defaults: no usable gyroscope (%s), forced sV._androidUsesGiro -> 0 (sV=%p, layout=%d)",
             reason, sv, *(int32_t *) ((uint8_t *) sv + OFF_GAME_CONTROL_LAYOUT));
    }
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

    int usable_gyro = is_gyro_usable();
    uint8_t *p = (uint8_t *) sv;
    *(int32_t *) (p + OFF_GRAPHICS_QUALITY)      = 2;   // 高
    *(int32_t *) (p + OFF_GRAPHICS_REFLECTION)   = 0;   // 关
    *(int32_t *) (p + OFF_GRAPHICS_RESOLUTION)   = 3;   // 极致
    *(int32_t *) (p + OFF_GRAPHICS_OPPONENTS)    = 4;   // 22 人
    *(int32_t *) (p + OFF_GRAPHICS_FRAMERATE)    = 1;   // 60
    *(int32_t *) (p + OFF_GRAPHICS_SHADOW)       = 0;   // 实时阴影：关
    *(int32_t *) (p + OFF_GRAPHICS_SPECIAL_FX)   = 0;   // 关
    *(int32_t *) (p + OFF_GAME_CONTROL_LAYOUT)   = 0;   // 倾斜（有陀螺仪走陀螺仪，无陀螺仪强制重力感应）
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
    *(int32_t *) (p + OFF_ANDROID_USES_GIRO)     = usable_gyro ? 1 : 0; // 仅硬件陀螺仪可用时勾选
    *(int32_t *) (p + OFF_CAMERA_TILT_ENABLED)   = 0;   // 摄像机跟随倾斜：不勾选

    LOGI("settings_defaults: applied custom new-install defaults to sV=%p (usableGyro=%d hwGyro=%d)",
         sv, usable_gyro, atomic_load(&g_android_hw_gyro));
    apply_default_country();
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

// SaveLoadManager.loadPlayerSettings()
//   覆盖冷启动 MenuUIAnimator.Awake 与设置页 GlobalVariables.retrievePlayerSettings 全部读档入口。
//   不改动 _gameControlLayout（不干扰方向键/方向盘模式用户），仅在无可用陀螺仪时
//   强制 _androidUsesGiro=0，使 Tilt 模式走重力感应（Input.acceleration）且旧存档启动即自愈。
static uint8_t proxy_load_player_settings(void *method_info) {
    uint8_t loaded = ((uint8_t (*)(void *)) g_load_settings_orig)(method_info);
    if (loaded != 0) {
        sanitize_gyro_setting_if_unsupported("loadPlayerSettings");
    }
    return loaded;
}

// controlAdjustHandler.Start()
//   无可用陀螺仪时彻底隐藏控制自定义页的「使用陀螺仪」UI 选项（androidGyroOption），
//   并再次兜底把 _androidUsesGiro 归零。
static void proxy_ctrl_adjust_start(void *self, void *method_info) {
    ((void (*)(void *, void *)) g_ctrl_adjust_start_orig)(self, method_info);
    if (!is_gyro_usable() && self != NULL) {
        sanitize_gyro_setting_if_unsupported("controlAdjustHandler.Start");
        if (g_ctrl_gyro_option_field != 0) {
            void *gyro_opt = *(void **) ((uint8_t *) self + g_ctrl_gyro_option_field);
            hide_game_object(gyro_opt);
        }
    }
}

// controlAdjustHandler.AndroidUsesGyro(bool val)
//   无可用陀螺仪时强制入参为 false，防止任何路径把 _androidUsesGiro 写回 1。
static void proxy_ctrl_android_uses_gyro(void *self, uint8_t val, void *method_info) {
    if (!is_gyro_usable() && val != 0) {
        LOGI("settings_defaults: blocked AndroidUsesGyro(true) on non-gyro device -> forced false");
        val = 0;
    }
    ((void (*)(void *, uint8_t, void *)) g_ctrl_android_gyro_orig)(self, val, method_info);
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
    // 允许晚到的 Context 刷新 Android 硬件陀螺仪检测结果（即使 hooks 已装好）
    if (cfg->android_hw_gyro == 0 || cfg->android_hw_gyro == 1) {
        atomic_store(&g_android_hw_gyro, cfg->android_hw_gyro);
    }
    if (cfg->control_adjust_gyro_option_field != 0) {
        g_ctrl_gyro_option_field = cfg->control_adjust_gyro_option_field;
    }
    if (atomic_load(&g_hooks_installed)) {
        // 若 Context 较晚才到达并判出无硬件陀螺仪，立即补清一次内存中的 sV._androidUsesGiro
        if (cfg->android_hw_gyro == 0) {
            sanitize_gyro_setting_if_unsupported("late_hw_gyro_sync");
        }
        return true;
    }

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
    if (cfg->load_player_settings_offset != 0) {
        ok &= install_one(base, cfg->load_player_settings_offset,
                          (void *) proxy_load_player_settings, (void **) &g_load_settings_orig,
                          &g_load_settings_stub, "SaveLoadManager.loadPlayerSettings");
    }
    if (cfg->control_adjust_start_offset != 0) {
        ok &= install_one(base, cfg->control_adjust_start_offset,
                          (void *) proxy_ctrl_adjust_start, (void **) &g_ctrl_adjust_start_orig,
                          &g_ctrl_adjust_start_stub, "controlAdjustHandler.Start");
    }
    if (cfg->control_adjust_android_uses_gyro_offset != 0) {
        ok &= install_one(base, cfg->control_adjust_android_uses_gyro_offset,
                          (void *) proxy_ctrl_android_uses_gyro, (void **) &g_ctrl_android_gyro_orig,
                          &g_ctrl_android_gyro_stub, "controlAdjustHandler.AndroidUsesGyro");
    }
    if (cfg->menu_first_conn_no_offset != 0) {
        g_first_conn_no_fn = (void (*)(void *, void *)) (base + cfg->menu_first_conn_no_offset);
    }
    if (cfg->menu_process_auth_offset != 0) {
        ok &= install_one(base, cfg->menu_process_auth_offset,
                          (void *) proxy_process_auth, (void **) &g_proc_auth_orig,
                          &g_proc_auth_stub, "MenuUIAnimator.ProcessAuthentication");
    }

    atomic_store(&g_hooks_installed, true);
    LOGI("settings_defaults: hooks installed (ok=%d, base=0x%" PRIxPTR ", hwGyro=%d)",
         ok ? 1 : 0, base, atomic_load(&g_android_hw_gyro));
    return ok;
}
