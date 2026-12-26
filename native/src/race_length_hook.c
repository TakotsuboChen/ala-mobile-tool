#include "race_length_hook.h"
#include "native_log.h"
#include "shadowhook.h"

#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <stdatomic.h>
#include <stddef.h>
#include <string.h>

#define RACE_LENGTH_ONE_LAP_SAVED   8
#define RACE_LENGTH_STOCK_COUNT     8
#define RACE_LENGTH_EXTENDED_COUNT  9
#define RACE_LENGTH_ONE_LAP_LABEL   "1 laps"

// Verified 8.1.0 (200155) managed object field offsets
#define OFF_SETTINGS_GAME_LAPS      0xB0  // settingsHandler.game_laps (TMP_Dropdown)
#define OFF_DROPDOWN_VALUE          0x130 // TMP_Dropdown.m_Value (int)
#define OFF_LIST_ITEMS              0x10  // List<T>._items (T[])
#define OFF_LIST_SIZE               0x18  // List<T>._size (int)
#define OFF_OPTION_DATA_TEXT        0x10  // TMP_Dropdown.OptionData.m_Text (string)
#define OFF_STANDINGS_LAPS_COUNT    0x88  // StandingsLogic.lapsCount (int[])
#define OFF_PRERUN_LAPS_LABELS      0x180 // prerunHandler.lapsLabels (string[])
#define OFF_ARRAY_LENGTH            0x18  // Il2CppArray.max_length (lower 32-bit)
#define OFF_ARRAY_DATA              0x20  // Il2CppArray element data start

static atomic_bool g_hooks_installed = false;
static uintptr_t g_il2cpp_base = 0;

// Hook stubs & originals
static void *g_settings_awake_stub = NULL;
static void (*g_settings_awake_orig)(void *self, void *mi) = NULL;

static void *g_settings_load_stub = NULL;
static void (*g_settings_load_orig)(void *self, void *mi) = NULL;

static void *g_settings_accept_stub = NULL;
static void (*g_settings_accept_orig)(void *self, void *mi) = NULL;

static void *g_get_race_length_stub = NULL;
static int32_t (*g_get_race_length_orig)(void *mi) = NULL;

static void *g_standings_awake_stub = NULL;
static void (*g_standings_awake_orig)(void *self, void *mi) = NULL;

static void *g_prerun_set_label_stub = NULL;
static void (*g_prerun_set_label_orig)(void *self, void *mi) = NULL;

static void *g_prerun_check_laps_stub = NULL;
static void (*g_prerun_check_laps_orig)(void *self, void *mi) = NULL;

// Direct managed method pointers (resolved via base + RVA)
typedef void *(*dropdown_get_options_fn_t)(void *dd, void *mi);
typedef void  (*dropdown_set_value_fn_t)(void *dd, int32_t value, void *mi);
typedef void  (*dropdown_refresh_fn_t)(void *dd, void *mi);

static dropdown_get_options_fn_t g_fn_dd_get_options = NULL;
static dropdown_set_value_fn_t   g_fn_dd_set_value   = NULL;
static dropdown_refresh_fn_t     g_fn_dd_refresh     = NULL;

// IL2CPP runtime exports (resolved via ELF dynsym, no dlopen)
typedef void *(*il2cpp_object_get_class_t)(void *obj);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef void *(*il2cpp_class_get_method_from_name_t)(void *klass, const char *name, int argc);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);
typedef void *(*il2cpp_string_new_t)(const char *str);
typedef void  (*il2cpp_gc_wbarrier_set_field_t)(void *obj, void **target_addr, void *value);

static il2cpp_object_get_class_t           g_object_get_class = NULL;
static il2cpp_object_new_t                 g_object_new = NULL;
static il2cpp_class_get_method_from_name_t g_class_get_method = NULL;
static il2cpp_runtime_invoke_t             g_runtime_invoke = NULL;
static il2cpp_string_new_t                 g_string_new = NULL;
static il2cpp_gc_wbarrier_set_field_t      g_wbarrier_set_field = NULL;

// Thread-local call-context markers (UnityMain only)
static _Thread_local void *g_cur_standings_logic = NULL;
static _Thread_local int   g_in_check_changed_laps = 0;

typedef struct {
    const char *target;
    uintptr_t   base;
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
    if (g_il2cpp_base != 0) return g_il2cpp_base;
    mod_lookup_t ctx = { "libil2cpp.so", 0 };
    dl_iterate_phdr(find_module_cb, &ctx);
    if (ctx.base != 0) g_il2cpp_base = ctx.base;
    return g_il2cpp_base;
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

static bool ensure_il2cpp_exports(void) {
    if (g_object_get_class && g_object_new && g_class_get_method &&
        g_runtime_invoke && g_string_new) {
        return true;
    }
    uintptr_t base = get_il2cpp_base();
    if (base == 0) return false;
    if (!g_object_get_class)   g_object_get_class   = (il2cpp_object_get_class_t) find_il2cpp_export(base, "il2cpp_object_get_class");
    if (!g_object_new)         g_object_new         = (il2cpp_object_new_t) find_il2cpp_export(base, "il2cpp_object_new");
    if (!g_class_get_method)   g_class_get_method   = (il2cpp_class_get_method_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_method_from_name");
    if (!g_runtime_invoke)     g_runtime_invoke     = (il2cpp_runtime_invoke_t) find_il2cpp_export(base, "il2cpp_runtime_invoke");
    if (!g_string_new)         g_string_new         = (il2cpp_string_new_t) find_il2cpp_export(base, "il2cpp_string_new");
    if (!g_wbarrier_set_field) g_wbarrier_set_field = (il2cpp_gc_wbarrier_set_field_t) find_il2cpp_export(base, "il2cpp_gc_wbarrier_set_field");
    return g_object_get_class && g_object_new && g_class_get_method &&
           g_runtime_invoke && g_string_new;
}

static inline void write_ref_field(void *obj, int32_t off, void *val) {
    if (obj == NULL) return;
    void **slot = (void **) ((uint8_t *) obj + off);
    if (g_wbarrier_set_field != NULL) {
        g_wbarrier_set_field(obj, slot, val);
    } else {
        *slot = val;
    }
}

// Idempotently prepend "1 laps" at index 0 of settingsHandler.game_laps (8 -> 9 options).
static bool ensure_one_lap_dropdown_option(void *settings_handler) {
    if (settings_handler == NULL || g_fn_dd_get_options == NULL || g_fn_dd_refresh == NULL) {
        return false;
    }
    void *dd = *(void **) ((uint8_t *) settings_handler + OFF_SETTINGS_GAME_LAPS);
    if (dd == NULL) return false;

    void *opts = g_fn_dd_get_options(dd, NULL);
    if (opts == NULL) return false;

    int32_t size = *(int32_t *) ((uint8_t *) opts + OFF_LIST_SIZE);
    if (size == RACE_LENGTH_EXTENDED_COUNT) return true; // already injected
    if (size != RACE_LENGTH_STOCK_COUNT) return false;

    if (!ensure_il2cpp_exports()) return false;

    void *items_arr = *(void **) ((uint8_t *) opts + OFF_LIST_ITEMS);
    if (items_arr == NULL) return false;
    void *sample_opt = ((void **) ((uint8_t *) items_arr + OFF_ARRAY_DATA))[0];
    if (sample_opt == NULL) return false;

    void *opt_cls = g_object_get_class(sample_opt);
    void *list_cls = g_object_get_class(opts);
    if (opt_cls == NULL || list_cls == NULL) return false;

    void *insert_mi = g_class_get_method(list_cls, "Insert", 2);
    if (insert_mi == NULL) {
        NLOGW("race_length: List<OptionData>.Insert(2) not found");
        return false;
    }

    void *new_opt = g_object_new(opt_cls);
    void *label = g_string_new(RACE_LENGTH_ONE_LAP_LABEL);
    if (new_opt == NULL || label == NULL) return false;
    write_ref_field(new_opt, OFF_OPTION_DATA_TEXT, label);

    int32_t idx = 0;
    void *args[2] = { &idx, new_opt };
    void *exc = NULL;
    g_runtime_invoke(insert_mi, opts, args, &exc);
    if (exc != NULL) {
        NLOGW("race_length: List<OptionData>.Insert threw exception");
        return false;
    }

    g_fn_dd_refresh(dd, NULL);
    NLOGI("race_length: injected '%s' into settingsHandler.game_laps (options=%d)",
          RACE_LENGTH_ONE_LAP_LABEL, *(int32_t *) ((uint8_t *) opts + OFF_LIST_SIZE));
    return true;
}

static void proxy_settings_awake(void *self, void *mi) {
    g_settings_awake_orig(self, mi);
    ensure_one_lap_dropdown_option(self);
}

static void proxy_settings_load_menu(void *self, void *mi) {
    bool extended = ensure_one_lap_dropdown_option(self);
    g_settings_load_orig(self, mi);
    if (!extended || g_get_race_length_orig == NULL ||
        g_fn_dd_set_value == NULL || g_fn_dd_refresh == NULL) {
        return;
    }
    void *dd = *(void **) ((uint8_t *) self + OFF_SETTINGS_GAME_LAPS);
    if (dd == NULL) return;

    int32_t raw = g_get_race_length_orig(NULL);
    int32_t ui_idx = (raw == RACE_LENGTH_ONE_LAP_SAVED) ? 0
                   : ((raw >= 0 && raw < RACE_LENGTH_STOCK_COUNT) ? (raw + 1) : 1);
    g_fn_dd_set_value(dd, ui_idx, NULL);
    g_fn_dd_refresh(dd, NULL);
}

static void proxy_settings_accept_values(void *self, void *mi) {
    void *dd = (self != NULL) ? *(void **) ((uint8_t *) self + OFF_SETTINGS_GAME_LAPS) : NULL;
    bool mapped = false;
    int32_t ui_val = 0;
    int32_t saved_val = 0;

    if (dd != NULL && g_fn_dd_get_options != NULL) {
        void *opts = g_fn_dd_get_options(dd, NULL);
        if (opts != NULL && *(int32_t *) ((uint8_t *) opts + OFF_LIST_SIZE) == RACE_LENGTH_EXTENDED_COUNT) {
            ui_val = *(int32_t *) ((uint8_t *) dd + OFF_DROPDOWN_VALUE);
            saved_val = (ui_val == 0) ? RACE_LENGTH_ONE_LAP_SAVED
                      : ((ui_val >= 1 && ui_val <= RACE_LENGTH_STOCK_COUNT) ? (ui_val - 1) : 0);
            *(int32_t *) ((uint8_t *) dd + OFF_DROPDOWN_VALUE) = saved_val;
            mapped = true;
        }
    }

    g_settings_accept_orig(self, mi);

    if (mapped) {
        *(int32_t *) ((uint8_t *) dd + OFF_DROPDOWN_VALUE) = ui_val;
        NLOGI("race_length: acceptNewValues ui=%d -> saved=%d", ui_val, saved_val);
    }
}

static int32_t proxy_get_race_length_setting(void *mi) {
    int32_t raw = g_get_race_length_orig(mi);
    if (raw != RACE_LENGTH_ONE_LAP_SAVED) {
        return raw;
    }

    // prerunHandler.checkForChangedLaps compares against oldLaps — return 8 so toggling 1 laps <-> 3 laps refreshes UI.
    if (g_in_check_changed_laps > 0) {
        return RACE_LENGTH_ONE_LAP_SAVED;
    }

    // StandingsLogic.Awake stores lapsCount (+0x88) right before calling GetRaceLengthSetting()
    // and then indexes lapsCount[ret] for effLaps. Mutate lapsCount[0] from 3 -> 1 and return 0.
    if (g_cur_standings_logic != NULL) {
        void *laps_arr = *(void **) ((uint8_t *) g_cur_standings_logic + OFF_STANDINGS_LAPS_COUNT);
        if (laps_arr != NULL) {
            int32_t arr_len = *(int32_t *) ((uint8_t *) laps_arr + OFF_ARRAY_LENGTH);
            if (arr_len >= 1) {
                int32_t *data = (int32_t *) ((uint8_t *) laps_arr + OFF_ARRAY_DATA);
                if (data[0] != 1) {
                    data[0] = 1;
                    NLOGI("race_length: StandingsLogic.Awake applied 1-lap override");
                }
            }
        }
    }

    // All other callers (fuel, tyre wear, safety car, pit strategy, weather, RNC, setup) safely reuse 3-lap profile (0).
    return 0;
}

static void proxy_standings_logic_awake(void *self, void *mi) {
    void *prev = g_cur_standings_logic;
    g_cur_standings_logic = self;
    g_standings_awake_orig(self, mi);
    g_cur_standings_logic = prev;
}

static void proxy_prerun_set_correct_label(void *self, void *mi) {
    void *labels_arr = NULL;
    void *orig_label0 = NULL;
    bool swapped = false;

    if (self != NULL && g_get_race_length_orig != NULL &&
        g_get_race_length_orig(NULL) == RACE_LENGTH_ONE_LAP_SAVED &&
        ensure_il2cpp_exports()) {
        labels_arr = *(void **) ((uint8_t *) self + OFF_PRERUN_LAPS_LABELS);
        if (labels_arr != NULL && *(int32_t *) ((uint8_t *) labels_arr + OFF_ARRAY_LENGTH) >= 1) {
            void **elem0 = (void **) ((uint8_t *) labels_arr + OFF_ARRAY_DATA);
            void *one_lap_str = g_string_new(RACE_LENGTH_ONE_LAP_LABEL);
            if (one_lap_str != NULL) {
                orig_label0 = *elem0;
                if (g_wbarrier_set_field != NULL) {
                    g_wbarrier_set_field(labels_arr, elem0, one_lap_str);
                } else {
                    *elem0 = one_lap_str;
                }
                swapped = true;
            }
        }
    }

    g_prerun_set_label_orig(self, mi);

    if (swapped && labels_arr != NULL) {
        void **elem0 = (void **) ((uint8_t *) labels_arr + OFF_ARRAY_DATA);
        if (g_wbarrier_set_field != NULL) {
            g_wbarrier_set_field(labels_arr, elem0, orig_label0);
        } else {
            *elem0 = orig_label0;
        }
    }
}

static void proxy_prerun_check_changed_laps(void *self, void *mi) {
    g_in_check_changed_laps++;
    g_prerun_check_laps_orig(self, mi);
    g_in_check_changed_laps--;
}

static bool install_one(uintptr_t base, uintptr_t offset, void *proxy, void **orig_out,
                        void **stub_out, const char *name) {
    if (offset == 0) return false;
    void *target = (void *) (base + offset);
    void *stub = shadowhook_hook_func_addr(target, proxy, orig_out);
    if (stub == NULL) {
        NLOGE("race_length: hook %s @ 0x%" PRIxPTR " failed (errno=%d)",
              name, offset, shadowhook_get_errno());
        return false;
    }
    *stub_out = stub;
    return true;
}

bool race_length_install_hooks(const race_length_hook_config_t *cfg) {
    if (cfg == NULL) return false;
    if (atomic_load(&g_hooks_installed)) return true;

    uintptr_t base = get_il2cpp_base();
    if (base == 0) {
        NLOGW("race_length: libil2cpp.so base not found yet");
        return false;
    }

    if (cfg->tmp_dropdown_get_options_offset != 0) {
        g_fn_dd_get_options = (dropdown_get_options_fn_t) (base + cfg->tmp_dropdown_get_options_offset);
    }
    if (cfg->tmp_dropdown_set_value_offset != 0) {
        g_fn_dd_set_value = (dropdown_set_value_fn_t) (base + cfg->tmp_dropdown_set_value_offset);
    }
    if (cfg->tmp_dropdown_refresh_shown_offset != 0) {
        g_fn_dd_refresh = (dropdown_refresh_fn_t) (base + cfg->tmp_dropdown_refresh_shown_offset);
    }

    bool ok = true;
    ok &= install_one(base, cfg->settings_handler_awake_offset,
                      (void *) proxy_settings_awake, (void **) &g_settings_awake_orig,
                      &g_settings_awake_stub, "race_length.SettingsAwake");
    ok &= install_one(base, cfg->settings_handler_load_menu_offset,
                      (void *) proxy_settings_load_menu, (void **) &g_settings_load_orig,
                      &g_settings_load_stub, "race_length.SettingsLoad");
    ok &= install_one(base, cfg->settings_handler_accept_values_offset,
                      (void *) proxy_settings_accept_values, (void **) &g_settings_accept_orig,
                      &g_settings_accept_stub, "race_length.SettingsAccept");
    ok &= install_one(base, cfg->global_vars_get_race_length_offset,
                      (void *) proxy_get_race_length_setting, (void **) &g_get_race_length_orig,
                      &g_get_race_length_stub, "race_length.GetRaceLength");
    ok &= install_one(base, cfg->standings_logic_awake_offset,
                      (void *) proxy_standings_logic_awake, (void **) &g_standings_awake_orig,
                      &g_standings_awake_stub, "race_length.StandingsAwake");
    install_one(base, cfg->prerun_set_correct_label_offset,
                (void *) proxy_prerun_set_correct_label, (void **) &g_prerun_set_label_orig,
                &g_prerun_set_label_stub, "race_length.PrerunSetLabel");
    install_one(base, cfg->prerun_check_changed_laps_offset,
                (void *) proxy_prerun_check_changed_laps, (void **) &g_prerun_check_laps_orig,
                &g_prerun_check_laps_stub, "race_length.PrerunCheckLaps");

    atomic_store(&g_hooks_installed, true);
    NLOGI("race_length: hooks installed (ok=%d, base=0x%" PRIxPTR ")", ok ? 1 : 0, base);
    return ok;
}
