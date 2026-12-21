#include "pause_menu_hook.h"
#include "native_log.h"
#include "crash_hook.h"
#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <stddef.h>
#include <string.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

#include "shadowhook.h"

#define RACE_MODE_QUICK_RACE  2
#define RACE_MODE_TIME_ATTACK 3

static pause_menu_hook_config_t g_config = {0};

// 运行时开关单一事实源（install 期从 config 写入初值，此后运行时仅判它）。
static volatile int g_pause_menu_active = 0;
static volatile int g_hooks_installed = 0;

static void *g_start_stub = NULL;
static void *g_start_orig = NULL;
static void *g_main_menu_stub = NULL;
static void *g_main_menu_orig = NULL;
static void *g_to_main_menu_stub = NULL;
static void *g_to_main_menu_orig = NULL;

// 直接调用的目标方法地址（安装时由 base + RVA 解析）。
typedef void (*go_set_active_fn_t)(void *go, int active, void *method_info);
typedef int  (*go_get_active_self_fn_t)(void *go, void *method_info);
typedef void (*oh_check_save_ta_fn_t)(void *oh, void *method_info);
typedef void (*audio_listener_set_vol_fn_t)(float vol, void *method_info);

static go_set_active_fn_t          g_fn_go_set_active = NULL;
static go_get_active_self_fn_t     g_fn_go_get_active_self = NULL;
static oh_check_save_ta_fn_t       g_fn_check_save_ta = NULL;
static audio_listener_set_vol_fn_t g_fn_audio_set_volume = NULL;
static int                         g_btn_field_offset = 0x38;

// 标记当前调用栈是否正处于 `pauseHandler.MainMenu()` 内（仅在 UnityMain 同步执行）。
static _Thread_local int g_in_pause_main_menu = 0;

// ═══════════════════════════════════════════════════════════════════════════
// Module base + ELF dynsym 查找（与 lap_hook.c / hide_pedals_hook.c 同款）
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
            case DT_SYMTAB:   symtab = (Elf64_Sym *) (base + d->d_un.d_ptr); break;
            case DT_STRTAB:   strtab = (const char *) (base + d->d_un.d_ptr); break;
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

// ═══════════════════════════════════════════════════════════════════════════
// IL2CPP 静态字段读写：GlobalVariables.raceMode
// ═══════════════════════════════════════════════════════════════════════════
typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_field_from_name_t)(void *klass, const char *name);
typedef void (*il2cpp_field_static_get_value_t)(void *field, void *value);
typedef void (*il2cpp_field_static_set_value_t)(void *field, void *value);

static il2cpp_domain_get_t                g_domain_get = NULL;
static il2cpp_domain_get_assemblies_t     g_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t        g_assembly_get_image = NULL;
static il2cpp_class_from_name_t           g_class_from_name = NULL;
static il2cpp_class_get_field_from_name_t g_class_get_field = NULL;
static il2cpp_field_static_get_value_t    g_field_static_get = NULL;
static il2cpp_field_static_set_value_t    g_field_static_set = NULL;

static void *g_race_mode_field = NULL;
static int   g_race_mode_resolved = 0;

static void resolve_race_mode_field(void) {
    if (g_race_mode_resolved) return;
    g_race_mode_resolved = 1;

    if (g_domain_get == NULL || g_domain_get_assemblies == NULL ||
        g_assembly_get_image == NULL || g_class_from_name == NULL ||
        g_class_get_field == NULL || g_field_static_get == NULL ||
        g_field_static_set == NULL) {
        LOGW("pause_menu: il2cpp static field API incomplete");
        return;
    }

    void *domain = g_domain_get();
    if (domain == NULL) return;
    size_t n = 0;
    void **asms = g_domain_get_assemblies(domain, &n);
    if (asms == NULL) return;

    for (size_t i = 0; i < n; i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;
        void *klass = g_class_from_name(image, "", "GlobalVariables");
        if (klass != NULL) {
            g_race_mode_field = g_class_get_field(klass, "raceMode");
            LOGI("pause_menu: GlobalVariables.raceMode resolved=%p", g_race_mode_field);
            return;
        }
    }
    LOGW("pause_menu: GlobalVariables class not found");
}

static int read_race_mode(int *out_mode) {
    resolve_race_mode_field();
    if (g_race_mode_field == NULL || g_field_static_get == NULL) return 0;
    int32_t v = -1;
    g_field_static_get(g_race_mode_field, &v);
    *out_mode = (int) v;
    return 1;
}

static int write_race_mode(int mode) {
    resolve_race_mode_field();
    if (g_race_mode_field == NULL || g_field_static_set == NULL) return 0;
    int32_t v = (int32_t) mode;
    g_field_static_set(g_race_mode_field, &v);
    return 1;
}

static inline int pause_menu_enabled(void) {
    return g_pause_menu_active != 0;
}

// ═══════════════════════════════════════════════════════════════════════════
// Hook 代理实现
// ═══════════════════════════════════════════════════════════════════════════

// IRDS.UI.pauseHandler$$Start()
static void proxy_pause_handler_start(void *self, void *method_info) {
    typedef void (*t)(void *, void *);
    ((t) g_start_orig)(self, method_info);

    if (!pause_menu_enabled() || self == NULL ||
        g_fn_go_set_active == NULL || g_fn_go_get_active_self == NULL) {
        return;
    }

    void *btn = *(void **) ((uint8_t *) self + g_btn_field_offset);
    if (btn == NULL) return;

    int active = g_fn_go_get_active_self(btn, NULL);
    int mode = -1;
    read_race_mode(&mode);
    if (!active) {
        g_fn_go_set_active(btn, 1, NULL);
        LOGI("pause_menu: restored toMainMenuButton active=true (raceMode=%d, btn=%p)",
             mode, btn);
    } else {
        LOGI("pause_menu: toMainMenuButton already active (raceMode=%d, btn=%p)",
             mode, btn);
    }
}

// IRDS.UI.pauseHandler$$MainMenu()
static void proxy_pause_handler_main_menu(void *self, void *method_info) {
    typedef void (*t)(void *, void *);
    if (!pause_menu_enabled()) {
        ((t) g_main_menu_orig)(self, method_info);
        return;
    }
    g_in_pause_main_menu++;
    ((t) g_main_menu_orig)(self, method_info);
    g_in_pause_main_menu--;
}

// IRDS.UI.odometerHandler$$toMainMenu()
static void proxy_odometer_to_main_menu(void *self, void *method_info) {
    typedef void (*t)(void *, void *);

    if (!pause_menu_enabled() || g_in_pause_main_menu <= 0) {
        ((t) g_to_main_menu_orig)(self, method_info);
        return;
    }

    int mode = -1;
    int has_mode = read_race_mode(&mode);

    if (has_mode && mode == RACE_MODE_TIME_ATTACK) {
        // 1. 先保存本局已跑出的计时赛有效最快圈速（0 圈时内部自动早退，安全幂等）。
        if (g_fn_check_save_ta != NULL && self != NULL) {
            g_fn_check_save_ta(self, NULL);
        }
        // 2. 仅在本次 orig 同步调用期间把 raceMode 临时切到 QuickRace(2)，
        //    跳过 GoToResults() 结算页分支，走标准 Garage_Baked + loadingScene 直返主菜单。
        int swapped = write_race_mode(RACE_MODE_QUICK_RACE);
        ((t) g_to_main_menu_orig)(self, method_info);
        if (swapped) {
            write_race_mode(RACE_MODE_TIME_ATTACK);
        }
        // 3. 恢复 PauseCoroutine 暂停前清零的全局音量。
        if (g_fn_audio_set_volume != NULL) {
            g_fn_audio_set_volume(1.0f, NULL);
        }
        LOGI("pause_menu: TimeAttack ToMainMenu -> saved TA lap & returned directly to main menu (swapped=%d)",
             swapped);
        return;
    }

    ((t) g_to_main_menu_orig)(self, method_info);
    if (g_fn_audio_set_volume != NULL) {
        g_fn_audio_set_volume(1.0f, NULL);
    }
    LOGI("pause_menu: ToMainMenu passthrough (raceMode=%d)", mode);
}

bool pause_menu_install_hooks(const pause_menu_hook_config_t *config) {
    if (config) {
        g_config = *config;
    }
    g_pause_menu_active = g_config.enable_always_show_main_menu ? 1 : 0;

    if (g_hooks_installed) {
        return true;
    }

    if (g_config.pause_handler_start_offset == 0 ||
        g_config.pause_handler_main_menu_offset == 0 ||
        g_config.odometer_to_main_menu_offset == 0 ||
        g_config.game_object_set_active_offset == 0 ||
        g_config.game_object_get_active_self_offset == 0) {
        LOGE("pause_menu: skipped due to missing required offsets");
        return false;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("pause_menu: failed to locate libil2cpp.so base");
        return false;
    }

    g_fn_go_set_active = (go_set_active_fn_t) (base + g_config.game_object_set_active_offset);
    g_fn_go_get_active_self = (go_get_active_self_fn_t) (base + g_config.game_object_get_active_self_offset);
    g_fn_check_save_ta = g_config.odometer_check_and_save_ta_offset != 0
            ? (oh_check_save_ta_fn_t) (base + g_config.odometer_check_and_save_ta_offset)
            : NULL;
    g_fn_audio_set_volume = g_config.audio_listener_set_volume_offset != 0
            ? (audio_listener_set_vol_fn_t) (base + g_config.audio_listener_set_volume_offset)
            : NULL;
    if (g_config.to_main_menu_button_field > 0) {
        g_btn_field_offset = g_config.to_main_menu_button_field;
    }

    // 预解析 IL2CPP 静态字段读写符号（通过 ELF dynsym，不 dlopen）。
    g_domain_get = (il2cpp_domain_get_t) find_il2cpp_export(base, "il2cpp_domain_get");
    g_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export(base, "il2cpp_domain_get_assemblies");
    g_assembly_get_image = (il2cpp_assembly_get_image_t) find_il2cpp_export(base, "il2cpp_assembly_get_image");
    g_class_from_name = (il2cpp_class_from_name_t) find_il2cpp_export(base, "il2cpp_class_from_name");
    g_class_get_field = (il2cpp_class_get_field_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_field_from_name");
    g_field_static_get = (il2cpp_field_static_get_value_t) find_il2cpp_export(base, "il2cpp_field_static_get_value");
    g_field_static_set = (il2cpp_field_static_set_value_t) find_il2cpp_export(base, "il2cpp_field_static_set_value");

    uintptr_t addr_start = base + g_config.pause_handler_start_offset;
    g_start_stub = shadowhook_hook_sym_addr(
            (void *) addr_start,
            (void *) proxy_pause_handler_start,
            (void **) &g_start_orig);
    if (g_start_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("pause_menu: hook pauseHandler.Start failed: %d (%s)",
             err, shadowhook_to_errmsg(err));
        return false;
    }
    crash_hook_register("pauseHandler.Start", (void *) addr_start);

    uintptr_t addr_main_menu = base + g_config.pause_handler_main_menu_offset;
    g_main_menu_stub = shadowhook_hook_sym_addr(
            (void *) addr_main_menu,
            (void *) proxy_pause_handler_main_menu,
            (void **) &g_main_menu_orig);
    if (g_main_menu_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("pause_menu: hook pauseHandler.MainMenu failed: %d (%s)",
             err, shadowhook_to_errmsg(err));
        // pauseHandler.Start 已装上，但未挂 MainMenu 时不中断整体；记日志暴露。
    } else {
        crash_hook_register("pauseHandler.MainMenu", (void *) addr_main_menu);
    }

    uintptr_t addr_to_main_menu = base + g_config.odometer_to_main_menu_offset;
    g_to_main_menu_stub = shadowhook_hook_sym_addr(
            (void *) addr_to_main_menu,
            (void *) proxy_odometer_to_main_menu,
            (void **) &g_to_main_menu_orig);
    if (g_to_main_menu_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("pause_menu: hook odometerHandler.toMainMenu failed: %d (%s)",
             err, shadowhook_to_errmsg(err));
    } else {
        crash_hook_register("odometerHandler.toMainMenu", (void *) addr_to_main_menu);
    }

    g_hooks_installed = 1;
    LOGI("pause_menu: installed hooks (active=%d, start=0x%" PRIxPTR
         ", mainMenu=0x%" PRIxPTR ", toMainMenu=0x%" PRIxPTR
         ", btnField=0x%x, il2cppApi=%d)",
         g_pause_menu_active, addr_start, addr_main_menu, addr_to_main_menu,
         g_btn_field_offset,
         (g_field_static_get != NULL && g_field_static_set != NULL) ? 1 : 0);
    return true;
}

void pause_menu_set_active(bool active) {
    g_pause_menu_active = active ? 1 : 0;
    LOGI("pause_menu: active -> %d", g_pause_menu_active);
}
