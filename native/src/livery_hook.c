#include "livery_hook.h"
#include "res_hook.h"
#include "aa_hook.h"
#include "aliv_crypto.h"
#include "crash_hook.h"
#include "native_log.h"
#include "shadowhook.h"

#include <ctype.h>
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <link.h>
#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define MAX_TEAMS               32
#define MAX_DRIVERS             64
#define MAX_JSON_FILE_BYTES     (1024 * 1024)
#define MAX_ALIV_FILE_BYTES     (20 * 1024 * 1024)
#define MAX_RAW_IMG_BYTES       (64 * 1024 * 1024)
#define MAX_DECODE_DIM          8192
#define DECODE_WORKERS          3
#define DECODE_CACHE_SLOTS      48
#define DECODE_QUEUE_SLOTS      128
#define DECODE_CACHE_MAX_BYTES  (192 * 1024 * 1024)
#define RACE_CACHE_MAX_BYTES    (160 * 1024 * 1024)
#define GPU_POOL_SLOTS          128
#define TEX_CORNER_CACHE_SLOTS  192

#define IL2CPP_STRING_LEN_OFF    0x10
#define IL2CPP_STRING_CHARS_OFF  0x14
#define IL2CPP_ARRAY_DATA_OFF    0x20
#define IL2CPP_BOXED_VAL_OFF     0x10
#define MAX_CACHED_CARS          64

typedef enum {
    SLOT_KIND_LIVERY = 0,
    SLOT_KIND_HELMET = 1,
    SLOT_KIND_SUIT   = 2
} slot_kind_t;

typedef enum {
    SLOT_MODE_NONE        = 0,
    SLOT_MODE_CUSTOM      = 1,
    SLOT_MODE_FORCE_STOCK = 2
} slot_mode_t;

typedef struct {
    bool        active;
    slot_mode_t mode;
    bool        is_raw;
    int32_t     id;
    int32_t     paint_metallic;
    int32_t     finish_matte;
    char        blob_rel[256];

    // Real-livery team metadata (for livery slot)
    bool        has_team_meta;
    char        team_en_name[64];
    char        engine_name[64];
    char        team_nat[8];
    bool        has_team_colors;
    uint32_t    primary_rgba;   // Unity Color32 packed RGBA (little-endian: r | g<<8 | b<<16 | a<<24)
    uint32_t    secondary_rgba;

    // Real-livery driver metadata (for helmet_1 / helmet_2 slots)
    bool        has_driver_meta;
    bool        driver_family_first;
    char        driver_first[64];
    char        driver_last[64];
    char        driver_short[8];
    char        driver_nat[8];
} livery_slot_t;

typedef struct {
    livery_slot_t livery[MAX_TEAMS];
    livery_slot_t suit[MAX_TEAMS];
    livery_slot_t helmet[MAX_DRIVERS];
} livery_table_t;

typedef struct {
    bool     last_checked;
    bool     existed;
    uint64_t ino;
    off_t    size;
    int64_t  mtime_sec;
    int64_t  mtime_nsec;
} file_stat_sig_t;

typedef struct {
    int8_t livery[MAX_TEAMS];   // 0 = unchecked, 1 = readable, -1 = unreadable
    int8_t suit[MAX_TEAMS];
    int8_t helmet[MAX_DRIVERS];
} livery_readable_cache_t;

// ═══════════════════════════════════════════════════════════════════════════
// Global State
// ═══════════════════════════════════════════════════════════════════════════

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static bool            g_hooks_installed = false;
static char            g_media_dir[512] = "/sdcard/Android/media/com.Takotsubo.AlamobileFormula";
static bool            g_force_reload = true;

static livery_table_t          g_trial_tbl;
static livery_table_t          g_equip_tbl;
static livery_readable_cache_t g_trial_readable;
static livery_readable_cache_t g_equip_readable;
static uint64_t                g_readable_cache_gen = 1;
static file_stat_sig_t         g_trial_sig;
static file_stat_sig_t         g_equip_sig;

static atomic_bool     g_any_custom_injected = false;

static uintptr_t       g_il2cpp_base = 0;

// Hook stubs & trampolines
static void *g_get_livery_stub = NULL;
static void *(*g_get_livery_orig)(void *self, int32_t team_id, void *mi) = NULL;

static void *g_load_set_livery_stub = NULL;
static void *(*g_load_set_livery_orig)(int32_t which_car, int32_t *paint, int32_t *finish, void *mi) = NULL;

static void *g_load_helmet_stub = NULL;
static void *(*g_load_helmet_orig)(int32_t driver_id, void *mi) = NULL;

static void *g_load_suit_stub = NULL;
static void *(*g_load_suit_orig)(int32_t team_id, void *mi) = NULL;

static void *g_pp_get_int1_stub = NULL;
static int32_t (*g_pp_get_int1_orig)(void *key_str, void *mi) = NULL;

static void *g_pp_get_int2_stub = NULL;
static int32_t (*g_pp_get_int2_orig)(void *key_str, int32_t def_val, void *mi) = NULL;

static void *g_pp_has_key_stub = NULL;
static uint8_t (*g_pp_has_key_orig)(void *key_str, void *mi) = NULL;

static void *g_export_livery_stub = NULL;
static void (*g_export_livery_orig)(void *self, void *mi) = NULL;

static void *g_event_sys_update_stub = NULL;
static void (*g_event_sys_update_orig)(void *self, void *mi) = NULL;

static void *g_input_focus_stub = NULL;
static void (*g_input_focus_orig)(void *self, uint8_t is_focused, void *mi) = NULL;

static void *g_car_mod_start_stub = NULL;
static void (*g_car_mod_start_orig)(void *self, void *mi) = NULL;

static void *g_car_mod_destroy_stub = NULL;
static void (*g_car_mod_destroy_orig)(void *self, void *mi) = NULL;

static void *g_tex2d_compress_stub = NULL;
static void (*g_tex2d_compress_orig)(void *self, uint8_t high_quality, void *mi) = NULL;

static void *g_tex2d_get_pixels32_stub = NULL;
static void *(*g_tex2d_get_pixels32_orig)(void *self, void *mi) = NULL;

static void *g_cls_check_colors_stub = NULL;
static void (*g_cls_check_colors_orig)(void *self, void *tex, void *mi) = NULL;

static void *g_smm_assign_stub = NULL;
static void (*g_smm_assign_orig)(void *self, void *mi) = NULL;

static void *g_smm_resize_stub = NULL;
static void *(*g_smm_resize_orig)(void *self, void *src, int32_t w, int32_t h, void *mi) = NULL;

static void *g_gv_load_tga_stub = NULL;
static void *(*g_gv_load_tga_orig)(void *path_str, void *mi) = NULL;

static void *g_obj_destroy_1_stub = NULL;
static void (*g_obj_destroy_1_orig)(void *obj, void *mi) = NULL;

static void *g_tex2d_apply_2_stub = NULL;
static void (*g_tex2d_apply_2_orig)(void *self, uint8_t upd_mips, uint8_t non_read, void *mi) = NULL;

static void *g_get_resolved_team_stub = NULL;
static void *(*g_get_resolved_team_orig)(void *self, int32_t team_id, void *mi) = NULL;

static void *g_set_team_colors_stub = NULL;
static void (*g_set_team_colors_orig)(int32_t team_id, uint32_t color1, uint32_t color2, void *mi) = NULL;

static void *g_cars_menu_change_car_stub = NULL;
static void (*g_cars_menu_change_car_orig)(void *self, int32_t direction, void *mi) = NULL;

static void *g_cars_menu_refresh_name_stub = NULL;
static void (*g_cars_menu_refresh_name_orig)(void *self, void *mi) = NULL;

static void *g_cars_menu_show_drivers_stub = NULL;
static void (*g_cars_menu_show_drivers_orig)(void *self, void *drv_one, void *drv_two, void *mi) = NULL;

static void *g_name_displayer_show_stub = NULL;
static void (*g_name_displayer_show_orig)(void *self, void *driver_def, uint8_t left, void *mi) = NULL;

static void *g_prerun_retrieve_names_stub = NULL;
static void (*g_prerun_retrieve_names_orig)(void *self, void *mi) = NULL;

static void *g_driver_face_init_stub = NULL;
static void (*g_driver_face_init_orig)(void *self, void *podium_driver, int32_t driver_id, int32_t final_pos, void *mi) = NULL;

static void *g_face_editor_suit_start_stub = NULL;
static void (*g_face_editor_suit_start_orig)(void *self, void *mi) = NULL;

static void *g_standings_populate_stub = NULL;
static void (*g_standings_populate_orig)(void *self, int32_t standing_type, void *standing_entries,
                                         void *back_action, void *next_action, void *session_name,
                                         void *mi) = NULL;

static void *g_local_mp_select_driver_stub = NULL;
static void (*g_local_mp_select_driver_orig)(void *self, int32_t driver_index, void *mi) = NULL;

static _Thread_local int g_family_first_swap_depth = 0;

static bool ensure_unity_scene_api(void);
static void write_obj_field(void *obj, int32_t off, void *val);
static void *read_obj_field(void *obj, int32_t off);
static bool invoke_checked(const char *tag, void *mi, void *obj, void **args, void **out_ret);
static bool unity_is_alive(void *obj);
static void apply_podium_name_font_style(void *driver_face_mgr, int32_t driver_id, int32_t final_pos);
static void apply_standings_name_font_styles(void *standings_mgr, int32_t standing_type);

static atomic_bool     g_refresh_pending = false;
static atomic_bool     g_focus_check_pending = false;
static atomic_bool     g_in_assign_materials = false;
static atomic_bool     g_gpu_pool_prune_pending = false;

static atomic_int      g_stat_compress_skipped = 0;
static atomic_int      g_stat_fast_pixels32 = 0;
static atomic_int      g_stat_fast_resize = 0;
static atomic_int      g_stat_fast_tga = 0;
static atomic_int      g_stat_cache_hits = 0;
static atomic_int      g_stat_gpu_pool_hits = 0;

// ═══════════════════════════════════════════════════════════════════════════
// IL2CPP Dynamic Exports & Reflection
// ═══════════════════════════════════════════════════════════════════════════

typedef void *(*il2cpp_domain_get_t)(void);
typedef const void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(const void *assembly);
typedef void *(*il2cpp_get_corlib_t)(void);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_method_from_name_t)(void *klass, const char *name, int argc);
typedef void *(*il2cpp_class_get_methods_t)(void *klass, void **iter);
typedef const char *(*il2cpp_method_get_name_t)(const void *method);
typedef uint32_t (*il2cpp_method_get_param_count_t)(const void *method);
typedef const void *(*il2cpp_method_get_param_t)(const void *method, uint32_t index);
typedef const void *(*il2cpp_class_get_type_t)(void *klass);
typedef void *(*il2cpp_type_get_object_t)(const void *type);
typedef void *(*il2cpp_type_get_class_or_element_class_t)(const void *type);
typedef uint8_t (*il2cpp_type_equals_t)(const void *t1, const void *t2);
typedef void *(*il2cpp_object_get_class_t)(void *obj);
typedef void *(*il2cpp_object_unbox_t)(void *obj);
typedef uintptr_t (*il2cpp_array_length_t)(void *arr);
typedef void *(*il2cpp_class_get_field_from_name_t)(void *klass, const char *name);
typedef size_t (*il2cpp_field_get_offset_t)(void *field);
typedef void (*il2cpp_field_static_get_value_t)(void *field, void *value);
typedef void (*il2cpp_gc_wbarrier_set_field_t)(void *obj, void **target_addr, void *value);
typedef uint32_t (*il2cpp_gchandle_new_t)(void *obj, uint8_t pinned);
typedef void *(*il2cpp_gchandle_get_target_t)(uint32_t gchandle);
typedef void (*il2cpp_gchandle_free_t)(uint32_t gchandle);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef void *(*il2cpp_array_new_t)(void *element_type_info, uintptr_t length);
typedef void *(*il2cpp_string_new_t)(const char *str);

static il2cpp_domain_get_t                      g_domain_get = NULL;
static il2cpp_domain_get_assemblies_t           g_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t              g_assembly_get_image = NULL;
static il2cpp_get_corlib_t                      g_get_corlib = NULL;
static il2cpp_class_from_name_t                 g_class_from_name = NULL;
static il2cpp_class_get_method_from_name_t      g_class_get_method = NULL;
static il2cpp_class_get_methods_t               g_class_get_methods = NULL;
static il2cpp_method_get_name_t                 g_method_get_name = NULL;
static il2cpp_method_get_param_count_t          g_method_get_param_count = NULL;
static il2cpp_method_get_param_t                g_method_get_param = NULL;
static il2cpp_class_get_type_t                  g_class_get_type = NULL;
static il2cpp_type_get_object_t                 g_type_get_object = NULL;
static il2cpp_type_get_class_or_element_class_t g_type_get_class = NULL;
static il2cpp_type_equals_t                     g_type_equals = NULL;
static il2cpp_object_get_class_t                g_object_get_class = NULL;
static il2cpp_object_unbox_t                    g_object_unbox = NULL;
static il2cpp_array_length_t                    g_array_length = NULL;
static il2cpp_class_get_field_from_name_t       g_class_get_field = NULL;
static il2cpp_field_get_offset_t                g_field_get_offset = NULL;
static il2cpp_field_static_get_value_t          g_field_static_get = NULL;
static il2cpp_gc_wbarrier_set_field_t           g_wbarrier_set_field = NULL;
static il2cpp_gchandle_new_t                    g_gchandle_new = NULL;
static il2cpp_gchandle_get_target_t             g_gchandle_get_target = NULL;
static il2cpp_gchandle_free_t                   g_gchandle_free = NULL;
static il2cpp_runtime_invoke_t                  g_runtime_invoke = NULL;
static il2cpp_object_new_t                      g_object_new = NULL;
static il2cpp_array_new_t                       g_array_new = NULL;
static il2cpp_string_new_t                      g_string_new = NULL;

static void *g_byte_klass = NULL;
static void *g_unity_obj_klass = NULL;
static void *g_tex_klass = NULL;
static void *g_tex2d_klass = NULL;
static void *g_texfmt_klass = NULL;
static void *g_color32_klass = NULL;
static void *g_graphics_klass = NULL;
static void *g_obj_set_hideflags_mi = NULL;
static void *g_tex2d_ctor_wh_mi = NULL;
static void *g_tex2d_ctor_fmt_mi = NULL;
static void *g_tex2d_load_raw_ptr_mi = NULL;
static void *g_tex2d_apply_2_mi = NULL;
static void *g_tex2d_get_pixel_2_mi = NULL;
static void *g_tex2d_get_format_mi = NULL;
static void *g_tex_get_width_mi = NULL;
static void *g_tex_get_height_mi = NULL;
static void *g_graphics_copy_tex_2_mi = NULL;
static void *g_graphics_copy_tex_6_mi = NULL;
static void *g_imgconv_klass = NULL;
static void *g_loadimage_3_mi = NULL;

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
    if (g_string_new != NULL && g_runtime_invoke != NULL && g_object_new != NULL &&
        g_array_new != NULL && g_class_get_methods != NULL && g_type_equals != NULL &&
        g_object_unbox != NULL && g_field_get_offset != NULL) {
        return true;
    }
    uintptr_t base = get_il2cpp_base();
    if (base == 0) return false;

    if (!g_domain_get)            g_domain_get            = (il2cpp_domain_get_t) find_il2cpp_export(base, "il2cpp_domain_get");
    if (!g_domain_get_assemblies) g_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export(base, "il2cpp_domain_get_assemblies");
    if (!g_assembly_get_image)    g_assembly_get_image    = (il2cpp_assembly_get_image_t) find_il2cpp_export(base, "il2cpp_assembly_get_image");
    if (!g_get_corlib)            g_get_corlib            = (il2cpp_get_corlib_t) find_il2cpp_export(base, "il2cpp_get_corlib");
    if (!g_class_from_name)       g_class_from_name       = (il2cpp_class_from_name_t) find_il2cpp_export(base, "il2cpp_class_from_name");
    if (!g_class_get_method)      g_class_get_method      = (il2cpp_class_get_method_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_method_from_name");
    if (!g_class_get_methods)     g_class_get_methods     = (il2cpp_class_get_methods_t) find_il2cpp_export(base, "il2cpp_class_get_methods");
    if (!g_method_get_name)       g_method_get_name       = (il2cpp_method_get_name_t) find_il2cpp_export(base, "il2cpp_method_get_name");
    if (!g_method_get_param_count) g_method_get_param_count = (il2cpp_method_get_param_count_t) find_il2cpp_export(base, "il2cpp_method_get_param_count");
    if (!g_method_get_param)      g_method_get_param      = (il2cpp_method_get_param_t) find_il2cpp_export(base, "il2cpp_method_get_param");
    if (!g_class_get_type)        g_class_get_type        = (il2cpp_class_get_type_t) find_il2cpp_export(base, "il2cpp_class_get_type");
    if (!g_type_get_object)       g_type_get_object       = (il2cpp_type_get_object_t) find_il2cpp_export(base, "il2cpp_type_get_object");
    if (!g_type_get_class)        g_type_get_class        = (il2cpp_type_get_class_or_element_class_t) find_il2cpp_export(base, "il2cpp_type_get_class_or_element_class");
    if (!g_type_equals)           g_type_equals           = (il2cpp_type_equals_t) find_il2cpp_export(base, "il2cpp_type_equals");
    if (!g_object_get_class)      g_object_get_class      = (il2cpp_object_get_class_t) find_il2cpp_export(base, "il2cpp_object_get_class");
    if (!g_object_unbox)          g_object_unbox          = (il2cpp_object_unbox_t) find_il2cpp_export(base, "il2cpp_object_unbox");
    if (!g_array_length)          g_array_length          = (il2cpp_array_length_t) find_il2cpp_export(base, "il2cpp_array_length");
    if (!g_class_get_field)       g_class_get_field       = (il2cpp_class_get_field_from_name_t) find_il2cpp_export(base, "il2cpp_class_get_field_from_name");
    if (!g_field_get_offset)      g_field_get_offset      = (il2cpp_field_get_offset_t) find_il2cpp_export(base, "il2cpp_field_get_offset");
    if (!g_field_static_get)      g_field_static_get      = (il2cpp_field_static_get_value_t) find_il2cpp_export(base, "il2cpp_field_static_get_value");
    if (!g_wbarrier_set_field)    g_wbarrier_set_field    = (il2cpp_gc_wbarrier_set_field_t) find_il2cpp_export(base, "il2cpp_gc_wbarrier_set_field");
    if (!g_gchandle_new)          g_gchandle_new          = (il2cpp_gchandle_new_t) find_il2cpp_export(base, "il2cpp_gchandle_new");
    if (!g_gchandle_get_target)   g_gchandle_get_target   = (il2cpp_gchandle_get_target_t) find_il2cpp_export(base, "il2cpp_gchandle_get_target");
    if (!g_gchandle_free)         g_gchandle_free         = (il2cpp_gchandle_free_t) find_il2cpp_export(base, "il2cpp_gchandle_free");
    if (!g_runtime_invoke)        g_runtime_invoke        = (il2cpp_runtime_invoke_t) find_il2cpp_export(base, "il2cpp_runtime_invoke");
    if (!g_object_new)            g_object_new            = (il2cpp_object_new_t) find_il2cpp_export(base, "il2cpp_object_new");
    if (!g_array_new)             g_array_new             = (il2cpp_array_new_t) find_il2cpp_export(base, "il2cpp_array_new");
    if (!g_string_new)            g_string_new            = (il2cpp_string_new_t) find_il2cpp_export(base, "il2cpp_string_new");

    return g_domain_get != NULL && g_domain_get_assemblies != NULL && g_assembly_get_image != NULL &&
           g_class_from_name != NULL && g_class_get_method != NULL && g_runtime_invoke != NULL &&
           g_object_new != NULL && g_array_new != NULL && g_string_new != NULL;
}

static bool ensure_unity_texture_api(void) {
    if (g_loadimage_3_mi != NULL && g_tex2d_ctor_wh_mi != NULL && g_byte_klass != NULL) {
        return true;
    }
    if (!ensure_il2cpp_exports()) return false;

    if (g_byte_klass == NULL && g_get_corlib != NULL) {
        void *corlib = g_get_corlib();
        if (corlib != NULL) {
            g_byte_klass = g_class_from_name(corlib, "System", "Byte");
        }
    }

    void *domain = g_domain_get();
    if (domain == NULL) return false;

    size_t count = 0;
    const void **assemblies = g_domain_get_assemblies(domain, &count);
    if (assemblies == NULL || count == 0) return false;

    for (size_t i = 0; i < count; i++) {
        void *img = g_assembly_get_image(assemblies[i]);
        if (img == NULL) continue;
        if (g_byte_klass == NULL) {
            g_byte_klass = g_class_from_name(img, "System", "Byte");
        }
        if (g_unity_obj_klass == NULL) {
            g_unity_obj_klass = g_class_from_name(img, "UnityEngine", "Object");
        }
        if (g_tex_klass == NULL) {
            g_tex_klass = g_class_from_name(img, "UnityEngine", "Texture");
        }
        if (g_tex2d_klass == NULL) {
            g_tex2d_klass = g_class_from_name(img, "UnityEngine", "Texture2D");
        }
        if (g_texfmt_klass == NULL) {
            g_texfmt_klass = g_class_from_name(img, "UnityEngine", "TextureFormat");
        }
        if (g_color32_klass == NULL) {
            g_color32_klass = g_class_from_name(img, "UnityEngine", "Color32");
        }
        if (g_graphics_klass == NULL) {
            g_graphics_klass = g_class_from_name(img, "UnityEngine", "Graphics");
        }
        if (g_imgconv_klass == NULL) {
            g_imgconv_klass = g_class_from_name(img, "UnityEngine", "ImageConversion");
        }
        if (g_byte_klass && g_unity_obj_klass && g_tex_klass && g_tex2d_klass && g_texfmt_klass &&
            g_color32_klass && g_graphics_klass && g_imgconv_klass) {
            break;
        }
    }

    if (g_unity_obj_klass != NULL && g_obj_set_hideflags_mi == NULL) {
        g_obj_set_hideflags_mi = g_class_get_method(g_unity_obj_klass, "set_hideFlags", 1);
    }

    if (g_tex2d_klass != NULL && g_tex2d_ctor_wh_mi == NULL) {
        g_tex2d_ctor_wh_mi = g_class_get_method(g_tex2d_klass, ".ctor", 2);
    }
    if (g_tex2d_klass != NULL && g_texfmt_klass != NULL && g_tex2d_ctor_fmt_mi == NULL &&
        g_class_get_methods != NULL && g_method_get_name != NULL &&
        g_method_get_param_count != NULL && g_method_get_param != NULL &&
        g_type_equals != NULL && g_class_get_type != NULL) {
        const void *fmt_type = g_class_get_type(g_texfmt_klass);
        void *iter = NULL;
        void *m = NULL;
        while ((m = g_class_get_methods(g_tex2d_klass, &iter)) != NULL) {
            const char *mname = g_method_get_name(m);
            if (mname == NULL) continue;
            uint32_t pc = g_method_get_param_count(m);
            if (g_tex2d_ctor_fmt_mi == NULL && strcmp(mname, ".ctor") == 0 && pc == 4) {
                const void *p2 = g_method_get_param(m, 2);
                if (p2 != NULL && fmt_type != NULL && g_type_equals(p2, fmt_type)) {
                    g_tex2d_ctor_fmt_mi = m;
                }
            } else if (g_tex2d_load_raw_ptr_mi == NULL && strcmp(mname, "LoadRawTextureData") == 0 && pc == 2) {
                g_tex2d_load_raw_ptr_mi = m;
            } else if (g_tex2d_apply_2_mi == NULL && strcmp(mname, "Apply") == 0 && pc == 2) {
                g_tex2d_apply_2_mi = m;
            } else if (g_tex2d_get_pixel_2_mi == NULL && strcmp(mname, "GetPixel") == 0 && pc == 2) {
                g_tex2d_get_pixel_2_mi = m;
            } else if (g_tex2d_get_format_mi == NULL && strcmp(mname, "get_format") == 0 && pc == 0) {
                g_tex2d_get_format_mi = m;
            }
        }
    }
    if (g_tex_klass != NULL) {
        if (g_tex_get_width_mi == NULL)  g_tex_get_width_mi  = g_class_get_method(g_tex_klass, "get_width", 0);
        if (g_tex_get_height_mi == NULL) g_tex_get_height_mi = g_class_get_method(g_tex_klass, "get_height", 0);
    }
    if (g_graphics_klass != NULL) {
        if (g_graphics_copy_tex_2_mi == NULL) g_graphics_copy_tex_2_mi = g_class_get_method(g_graphics_klass, "CopyTexture", 2);
        if (g_graphics_copy_tex_6_mi == NULL) g_graphics_copy_tex_6_mi = g_class_get_method(g_graphics_klass, "CopyTexture", 6);
    }
    if (g_imgconv_klass != NULL && g_loadimage_3_mi == NULL) {
        g_loadimage_3_mi = g_class_get_method(g_imgconv_klass, "LoadImage", 3);
    }

    bool ok = g_byte_klass != NULL && g_tex2d_klass != NULL && g_tex2d_ctor_wh_mi != NULL &&
              g_imgconv_klass != NULL && g_loadimage_3_mi != NULL;
    if (!ok) {
        NLOGW("livery: Texture2D IL2CPP resolve partial (byte=%p tex=%p ctor=%p imgconv=%p load=%p)",
              g_byte_klass, g_tex2d_klass, g_tex2d_ctor_wh_mi, g_imgconv_klass, g_loadimage_3_mi);
    }
    return ok;
}

// ═══════════════════════════════════════════════════════════════════════════
// Minimal JSON Parser (scans active_equipped.json / trial_override.json)
// ═══════════════════════════════════════════════════════════════════════════

static const char *skip_ws(const char *p, const char *end) {
    while (p < end && (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n')) p++;
    return p;
}

static const char *skip_json_string(const char *p, const char *end) {
    if (p >= end || *p != '"') return p;
    p++;
    while (p < end) {
        if (*p == '\\' && p + 1 < end) {
            p += 2;
        } else if (*p == '"') {
            return p + 1;
        } else {
            p++;
        }
    }
    return end;
}

static bool find_json_key_value(const char *obj_start, const char *obj_end,
                                const char *key, const char **val_start) {
    size_t key_len = strlen(key);
    const char *p = obj_start;
    while (p < obj_end) {
        if (*p == '"') {
            const char *k_start = p + 1;
            const char *k_end = skip_json_string(p, obj_end);
            if (k_end > k_start && k_end <= obj_end && *(k_end - 1) == '"') {
                size_t raw_len = (size_t) ((k_end - 1) - k_start);
                const char *after = skip_ws(k_end, obj_end);
                if (after < obj_end && *after == ':') {
                    if (raw_len == key_len && memcmp(k_start, key, key_len) == 0) {
                        *val_start = skip_ws(after + 1, obj_end);
                        return true;
                    }
                }
            }
            p = k_end;
            continue;
        }
        p++;
    }
    return false;
}

static bool json_extract_string(const char *obj_start, const char *obj_end,
                                const char *key, char *out, size_t out_cap) {
    const char *val = NULL;
    if (!find_json_key_value(obj_start, obj_end, key, &val)) return false;
    if (val >= obj_end || *val != '"') return false;
    val++;
    size_t idx = 0;
    while (val < obj_end && *val != '"') {
        char ch = *val++;
        if (ch == '\\' && val < obj_end) {
            char esc = *val++;
            switch (esc) {
                case '/': ch = '/'; break;
                case '\\': ch = '\\'; break;
                case '"': ch = '"'; break;
                case 'n': ch = '\n'; break;
                case 'r': ch = '\r'; break;
                case 't': ch = '\t'; break;
                default: ch = esc; break;
            }
        }
        if (idx + 1 < out_cap) {
            out[idx++] = ch;
        }
    }
    out[idx] = '\0';
    return true;
}

static bool json_extract_int(const char *obj_start, const char *obj_end,
                             const char *key, int32_t *out_val) {
    const char *val = NULL;
    if (!find_json_key_value(obj_start, obj_end, key, &val)) return false;
    if (val >= obj_end) return false;
    char *endptr = NULL;
    long parsed = strtol(val, &endptr, 10);
    if (endptr == val) return false;
    *out_val = (int32_t) parsed;
    return true;
}

static bool is_safe_aliv_rel(const char *rel) {
    if (rel == NULL || rel[0] == '\0' || rel[0] == '/') return false;
    if (strstr(rel, "..") != NULL) return false;
    size_t len = strlen(rel);
    if (len < 6 || strcmp(rel + len - 5, ".aliv") != 0) return false;
    return true;
}

static bool is_safe_local_img_rel(const char *rel) {
    if (rel == NULL || rel[0] == '\0' || rel[0] == '/') return false;
    if (strstr(rel, "..") != NULL) return false;
    const char *prefix = "liveries/local/";
    size_t prefix_len = 15;
    if (strncmp(rel, prefix, prefix_len) != 0) return false;
    const char *fname = rel + prefix_len;
    if (fname[0] == '\0' || strchr(fname, '/') != NULL) return false;
    size_t flen = strlen(fname);
    if (flen >= 6 && strcmp(fname + flen - 5, ".aloc") == 0) return true;
    if (flen >= 5 && (strcmp(fname + flen - 4, ".png") == 0 ||
                      strcmp(fname + flen - 4, ".jpg") == 0)) return true;
    return false;
}

static bool parse_hex_rgba(const char *hex, uint32_t *out_rgba) {
    if (hex == NULL || out_rgba == NULL) return false;
    if (*hex == '#') hex++;
    if (strlen(hex) < 6) return false;
    uint32_t rgb = 0;
    for (int i = 0; i < 6; i++) {
        char ch = hex[i];
        uint32_t v;
        if (ch >= '0' && ch <= '9') v = (uint32_t) (ch - '0');
        else if (ch >= 'a' && ch <= 'f') v = (uint32_t) (ch - 'a' + 10);
        else if (ch >= 'A' && ch <= 'F') v = (uint32_t) (ch - 'A' + 10);
        else return false;
        rgb = (rgb << 4) | v;
    }
    uint32_t r = (rgb >> 16) & 0xFFU;
    uint32_t g = (rgb >> 8) & 0xFFU;
    uint32_t b = rgb & 0xFFU;
    *out_rgba = r | (g << 8) | (b << 16) | (0xFFU << 24);
    return true;
}

static void assign_table_slot(livery_table_t *tbl, const char *slot_type, int32_t id, const livery_slot_t *entry) {
    if (strcmp(slot_type, "livery") == 0) {
        if (id >= 0 && id < MAX_TEAMS) tbl->livery[id] = *entry;
    } else if (strcmp(slot_type, "suit") == 0) {
        if (id >= 0 && id < MAX_TEAMS) tbl->suit[id] = *entry;
    } else if (strcmp(slot_type, "helmet_1") == 0 ||
               strcmp(slot_type, "helmet_2") == 0 ||
               strcmp(slot_type, "helmet") == 0) {
        if (id >= 0 && id < MAX_DRIVERS) tbl->helmet[id] = *entry;
    }
}

static void parse_table_from_file(const char *path, livery_table_t *tbl, bool allow_raw) {
    memset(tbl, 0, sizeof(*tbl));
    FILE *f = fopen(path, "rb");
    if (f == NULL) return;

    struct stat st;
    if (fstat(fileno(f), &st) != 0 || st.st_size <= 0 || st.st_size > MAX_JSON_FILE_BYTES) {
        fclose(f);
        return;
    }

    size_t fsize = (size_t) st.st_size;
    char *buf = (char *) malloc(fsize + 1);
    if (buf == NULL) {
        fclose(f);
        return;
    }
    size_t nread = fread(buf, 1, fsize, f);
    fclose(f);
    buf[nread] = '\0';

    const char *end = buf + nread;
    const char *arr_val = NULL;
    if (!find_json_key_value(buf, end, "items", &arr_val) || arr_val >= end || *arr_val != '[') {
        free(buf);
        return;
    }

    const char *p = arr_val + 1;
    int depth = 1;
    while (p < end && depth > 0) {
        if (*p == '"') {
            p = skip_json_string(p, end);
            continue;
        }
        if (*p == '[') { depth++; p++; continue; }
        if (*p == ']') { depth--; p++; continue; }
        if (*p == '{' && depth == 1) {
            const char *obj_start = p;
            int obj_depth = 1;
            p++;
            while (p < end && obj_depth > 0) {
                if (*p == '"') {
                    p = skip_json_string(p, end);
                    continue;
                }
                if (*p == '{') obj_depth++;
                else if (*p == '}') obj_depth--;
                p++;
            }
            const char *obj_end = p;

            char slot_type[32] = {0};
            char mode_str[16] = {0};
            char blob_rel[256] = {0};
            int32_t id = -1;
            int32_t paint = 0;
            int32_t finish = 0;

            if (!json_extract_string(obj_start, obj_end, "slot_type", slot_type, sizeof(slot_type)) ||
                !json_extract_int(obj_start, obj_end, "car_or_driver_id", &id)) {
                continue;
            }

            bool has_mode = json_extract_string(obj_start, obj_end, "mode", mode_str, sizeof(mode_str));
            if (allow_raw && has_mode && strcmp(mode_str, "stock") == 0) {
                livery_slot_t entry;
                memset(&entry, 0, sizeof(entry));
                entry.active = false;
                entry.mode = SLOT_MODE_FORCE_STOCK;
                entry.id = id;
                assign_table_slot(tbl, slot_type, id, &entry);
                continue;
            }

            if (json_extract_string(obj_start, obj_end, "blob_rel", blob_rel, sizeof(blob_rel))) {
                bool is_aliv = is_safe_aliv_rel(blob_rel);
                bool is_raw = allow_raw && is_safe_local_img_rel(blob_rel);
                if (!is_aliv && !is_raw) {
                    continue;
                }
                json_extract_int(obj_start, obj_end, "paint_metallic", &paint);
                json_extract_int(obj_start, obj_end, "finish_matte", &finish);
                paint = (paint != 0) ? 1 : 0;
                finish = (finish != 0) ? 1 : 0;

                livery_slot_t entry;
                memset(&entry, 0, sizeof(entry));
                entry.active = true;
                entry.mode = SLOT_MODE_CUSTOM;
                entry.is_raw = is_raw;
                entry.id = id;
                entry.paint_metallic = paint;
                entry.finish_matte = finish;
                snprintf(entry.blob_rel, sizeof(entry.blob_rel), "%s", blob_rel);

                if (strcmp(slot_type, "livery") == 0) {
                    if (json_extract_string(obj_start, obj_end, "team_en_name", entry.team_en_name, sizeof(entry.team_en_name)) &&
                        entry.team_en_name[0] != '\0') {
                        entry.has_team_meta = true;
                    }
                    json_extract_string(obj_start, obj_end, "engine_name", entry.engine_name, sizeof(entry.engine_name));
                    json_extract_string(obj_start, obj_end, "team_nat", entry.team_nat, sizeof(entry.team_nat));
                    char phex[16] = {0}, shex[16] = {0};
                    if (json_extract_string(obj_start, obj_end, "primary_color", phex, sizeof(phex)) &&
                        parse_hex_rgba(phex, &entry.primary_rgba)) {
                        entry.has_team_colors = true;
                        if (!json_extract_string(obj_start, obj_end, "secondary_color", shex, sizeof(shex)) ||
                            !parse_hex_rgba(shex, &entry.secondary_rgba)) {
                            entry.secondary_rgba = entry.primary_rgba;
                        }
                    }
                } else if (strcmp(slot_type, "helmet_1") == 0 ||
                           strcmp(slot_type, "helmet_2") == 0 ||
                           strcmp(slot_type, "helmet") == 0) {
                    bool has_f = json_extract_string(obj_start, obj_end, "driver_first", entry.driver_first, sizeof(entry.driver_first)) &&
                                 entry.driver_first[0] != '\0';
                    bool has_l = json_extract_string(obj_start, obj_end, "driver_last", entry.driver_last, sizeof(entry.driver_last)) &&
                                 entry.driver_last[0] != '\0';
                    json_extract_string(obj_start, obj_end, "driver_short", entry.driver_short, sizeof(entry.driver_short));
                    json_extract_string(obj_start, obj_end, "driver_nat", entry.driver_nat, sizeof(entry.driver_nat));
                    int32_t ff = 0;
                    if (json_extract_int(obj_start, obj_end, "driver_family_first", &ff) && ff != 0) {
                        entry.driver_family_first = true;
                    }
                    if (has_f || has_l) {
                        entry.has_driver_meta = true;
                    }
                }

                assign_table_slot(tbl, slot_type, id, &entry);
            }
            continue;
        }
        p++;
    }

    free(buf);
}

static bool stat_file_sig(const char *path, file_stat_sig_t *sig) {
    struct stat st;
    if (stat(path, &st) == 0 && S_ISREG(st.st_mode)) {
        sig->last_checked = true;
        sig->existed = true;
        sig->ino = (uint64_t) st.st_ino;
        sig->size = st.st_size;
        sig->mtime_sec = (int64_t) st.st_mtim.tv_sec;
        sig->mtime_nsec = (int64_t) st.st_mtim.tv_nsec;
        return true;
    }
    sig->last_checked = true;
    sig->existed = false;
    sig->ino = 0;
    sig->size = 0;
    sig->mtime_sec = 0;
    sig->mtime_nsec = 0;
    return false;
}

static bool sig_changed(const file_stat_sig_t *a, const file_stat_sig_t *b) {
    if (!a->last_checked) return true;
    return a->existed != b->existed || a->ino != b->ino || a->size != b->size ||
           a->mtime_sec != b->mtime_sec || a->mtime_nsec != b->mtime_nsec;
}

static int count_active_slots(const livery_table_t *tbl) {
    int n = 0;
    for (int i = 0; i < MAX_TEAMS; i++) {
        if (tbl->livery[i].active) n++;
        if (tbl->suit[i].active) n++;
    }
    for (int i = 0; i < MAX_DRIVERS; i++) {
        if (tbl->helmet[i].active) n++;
    }
    return n;
}

static int count_protected_slots(const livery_table_t *tbl) {
    int n = 0;
    for (int i = 0; i < MAX_TEAMS; i++) {
        if (tbl->livery[i].active && !tbl->livery[i].is_raw) n++;
        if (tbl->suit[i].active && !tbl->suit[i].is_raw) n++;
    }
    for (int i = 0; i < MAX_DRIVERS; i++) {
        if (tbl->helmet[i].active && !tbl->helmet[i].is_raw) n++;
    }
    return n;
}

static void invalidate_readable_cache_locked(void) {
    memset(&g_trial_readable, 0, sizeof(g_trial_readable));
    memset(&g_equip_readable, 0, sizeof(g_equip_readable));
    g_readable_cache_gen++;
}

static void invalidate_readable_cache(void) {
    pthread_mutex_lock(&g_lock);
    invalidate_readable_cache_locked();
    pthread_mutex_unlock(&g_lock);
}

static const livery_slot_t *table_slot_ptr_locked(const livery_table_t *tbl, slot_kind_t kind, int32_t id) {
    if (kind == SLOT_KIND_LIVERY && id >= 0 && id < MAX_TEAMS) return &tbl->livery[id];
    if (kind == SLOT_KIND_SUIT && id >= 0 && id < MAX_TEAMS) return &tbl->suit[id];
    if (kind == SLOT_KIND_HELMET && id >= 0 && id < MAX_DRIVERS) return &tbl->helmet[id];
    return NULL;
}

static int8_t *readable_cache_slot_ptr_locked(livery_readable_cache_t *cache, slot_kind_t kind, int32_t id) {
    if (kind == SLOT_KIND_LIVERY && id >= 0 && id < MAX_TEAMS) return &cache->livery[id];
    if (kind == SLOT_KIND_SUIT && id >= 0 && id < MAX_TEAMS) return &cache->suit[id];
    if (kind == SLOT_KIND_HELMET && id >= 0 && id < MAX_DRIVERS) return &cache->helmet[id];
    return NULL;
}

static bool sync_configs_locked(void) {
    char trial_path[600];
    char equip_path[600];
    snprintf(trial_path, sizeof(trial_path), "%s/liveries/trial_override.json", g_media_dir);
    snprintf(equip_path, sizeof(equip_path), "%s/liveries/active_equipped.json", g_media_dir);

    bool changed = false;

    file_stat_sig_t cur_trial;
    memset(&cur_trial, 0, sizeof(cur_trial));
    stat_file_sig(trial_path, &cur_trial);
    bool trial_sig_diff = sig_changed(&g_trial_sig, &cur_trial);
    if (g_force_reload || trial_sig_diff) {
        livery_table_t prev_trial = g_trial_tbl;
        if (cur_trial.existed) {
            parse_table_from_file(trial_path, &g_trial_tbl, false);
        } else {
            memset(&g_trial_tbl, 0, sizeof(g_trial_tbl));
        }
        bool tbl_diff = (memcmp(&prev_trial, &g_trial_tbl, sizeof(g_trial_tbl)) != 0);
        if (tbl_diff) {
            changed = true;
        }
        g_trial_sig = cur_trial;
        memset(&g_trial_readable, 0, sizeof(g_trial_readable));
        g_readable_cache_gen++;
        NLOGI("livery: trial config synced (exists=%d active=%d diff=%d)",
              cur_trial.existed ? 1 : 0, count_active_slots(&g_trial_tbl), tbl_diff ? 1 : 0);
    }

    file_stat_sig_t cur_equip;
    memset(&cur_equip, 0, sizeof(cur_equip));
    stat_file_sig(equip_path, &cur_equip);
    bool equip_sig_diff = sig_changed(&g_equip_sig, &cur_equip);
    if (g_force_reload || equip_sig_diff) {
        livery_table_t prev_equip = g_equip_tbl;
        if (cur_equip.existed) {
            parse_table_from_file(equip_path, &g_equip_tbl, true);
        } else {
            memset(&g_equip_tbl, 0, sizeof(g_equip_tbl));
        }
        bool tbl_diff = (memcmp(&prev_equip, &g_equip_tbl, sizeof(g_equip_tbl)) != 0);
        if (tbl_diff) {
            changed = true;
        }
        g_equip_sig = cur_equip;
        memset(&g_equip_readable, 0, sizeof(g_equip_readable));
        g_readable_cache_gen++;
        NLOGI("livery: equipped config synced (exists=%d active=%d diff=%d)",
              cur_equip.existed ? 1 : 0, count_active_slots(&g_equip_tbl), tbl_diff ? 1 : 0);
    }

    g_force_reload = false;
    return changed;
}

static slot_mode_t find_slot_state(slot_kind_t kind, int32_t id, livery_slot_t *out, char *media_dir_out, size_t media_dir_cap) {
    slot_mode_t mode = SLOT_MODE_NONE;
    pthread_mutex_lock(&g_lock);
    // Hot path (called from GetResolvedTeam / PlayerPrefs during race laps):
    // never stat() config files on UnityMain here; configs are synced on install,
    // live-update broadcast, and OnApplicationFocus(true). Only sync lazily if
    // g_force_reload is still set (e.g. cold boot or media_dir changed).
    if (g_force_reload) {
        sync_configs_locked();
    }

    const livery_slot_t *t = table_slot_ptr_locked(&g_trial_tbl, kind, id);
    const livery_slot_t *e = table_slot_ptr_locked(&g_equip_tbl, kind, id);

    const livery_slot_t *pick = (t != NULL && t->mode != SLOT_MODE_NONE)
        ? t
        : ((e != NULL && e->mode != SLOT_MODE_NONE) ? e : NULL);
    if (pick != NULL) {
        mode = pick->mode;
        if (out != NULL) *out = *pick;
        if (media_dir_out != NULL && media_dir_cap > 0) {
            snprintf(media_dir_out, media_dir_cap, "%s", g_media_dir);
        }
    }
    pthread_mutex_unlock(&g_lock);
    return mode;
}

static bool find_slot(slot_kind_t kind, int32_t id, livery_slot_t *out, char *media_dir_out, size_t media_dir_cap) {
    return find_slot_state(kind, id, out, media_dir_out, media_dir_cap) == SLOT_MODE_CUSTOM;
}

static bool has_any_protected_slot(void) {
    pthread_mutex_lock(&g_lock);
    if (g_force_reload) {
        sync_configs_locked();
    }
    int total = count_protected_slots(&g_trial_tbl) + count_protected_slots(&g_equip_tbl);
    pthread_mutex_unlock(&g_lock);
    return total > 0;
}

// ═══════════════════════════════════════════════════════════════════════════
// Fast Native Image Decoding (Android AImageDecoder + Fast TGA) &
// Bounded Multi-Thread Prefetch Cache + Corner-Pixel Ring Buffer
// ═══════════════════════════════════════════════════════════════════════════

typedef struct {
    void     *tex;
    uint32_t  corners[4]; // RGBA8888 packed Color32[0..3] (bottom-left row 0)
    bool      valid;
    bool      non_readable; // true if already uploaded via Apply(false, makeNoLongerReadable=true)
} tex_corner_entry_t;

static pthread_mutex_t    g_corner_lock = PTHREAD_MUTEX_INITIALIZER;
static tex_corner_entry_t g_tex_corners[TEX_CORNER_CACHE_SLOTS];
static uint32_t           g_tex_corner_next = 0;

static void tex_corners_store_ex(void *tex, const uint32_t corners[4], bool non_readable) {
    if (tex == NULL || corners == NULL) return;
    pthread_mutex_lock(&g_corner_lock);
    for (int i = 0; i < TEX_CORNER_CACHE_SLOTS; i++) {
        if (g_tex_corners[i].valid && g_tex_corners[i].tex == tex) {
            memcpy(g_tex_corners[i].corners, corners, 16);
            if (non_readable) g_tex_corners[i].non_readable = true;
            pthread_mutex_unlock(&g_corner_lock);
            return;
        }
    }
    uint32_t idx = (g_tex_corner_next++) % TEX_CORNER_CACHE_SLOTS;
    g_tex_corners[idx].tex = tex;
    memcpy(g_tex_corners[idx].corners, corners, 16);
    g_tex_corners[idx].valid = true;
    g_tex_corners[idx].non_readable = non_readable;
    pthread_mutex_unlock(&g_corner_lock);
}

static void tex_corners_store(void *tex, const uint32_t corners[4]) {
    tex_corners_store_ex(tex, corners, false);
}

static bool tex_corners_lookup(void *tex, uint32_t out_corners[4]) {
    if (tex == NULL || out_corners == NULL) return false;
    pthread_mutex_lock(&g_corner_lock);
    for (int i = 0; i < TEX_CORNER_CACHE_SLOTS; i++) {
        if (g_tex_corners[i].valid && g_tex_corners[i].tex == tex) {
            memcpy(out_corners, g_tex_corners[i].corners, 16);
            pthread_mutex_unlock(&g_corner_lock);
            return true;
        }
    }
    pthread_mutex_unlock(&g_corner_lock);
    return false;
}

static bool tex_is_uploaded_non_readable(void *tex) {
    if (tex == NULL) return false;
    pthread_mutex_lock(&g_corner_lock);
    for (int i = 0; i < TEX_CORNER_CACHE_SLOTS; i++) {
        if (g_tex_corners[i].valid && g_tex_corners[i].tex == tex) {
            bool nr = g_tex_corners[i].non_readable;
            pthread_mutex_unlock(&g_corner_lock);
            return nr;
        }
    }
    pthread_mutex_unlock(&g_corner_lock);
    return false;
}

static void tex_corners_invalidate(void *tex) {
    if (tex == NULL) return;
    pthread_mutex_lock(&g_corner_lock);
    for (int i = 0; i < TEX_CORNER_CACHE_SLOTS; i++) {
        if (g_tex_corners[i].valid && g_tex_corners[i].tex == tex) {
            g_tex_corners[i].valid = false;
            g_tex_corners[i].non_readable = false;
            g_tex_corners[i].tex = NULL;
        }
    }
    pthread_mutex_unlock(&g_corner_lock);
}

// Android 11+ (API 30+) NDK AImageDecoder dynamic bindings (libjnigraphics.so).
// Runs entirely in native C on background pthreads with Skia/NEON libpng/libjpeg,
// avoiding UnityMain stalls and IL2CPP heap allocations.
typedef struct AImageDecoder AImageDecoder;
typedef struct AImageDecoderHeaderInfo AImageDecoderHeaderInfo;

typedef int (*aimagedecoder_create_from_buffer_t)(const void *buffer, size_t length, AImageDecoder **out);
typedef const AImageDecoderHeaderInfo *(*aimagedecoder_get_header_info_t)(const AImageDecoder *dec);
typedef int32_t (*aimagedecoder_info_get_dim_t)(const AImageDecoderHeaderInfo *info);
typedef int (*aimagedecoder_set_format_t)(AImageDecoder *dec, int32_t format);
typedef int (*aimagedecoder_set_unpremul_t)(AImageDecoder *dec, bool required);
typedef int (*aimagedecoder_set_target_size_t)(AImageDecoder *dec, int32_t width, int32_t height);
typedef int (*aimagedecoder_decode_image_t)(AImageDecoder *dec, void *pixels, size_t stride, size_t size);
typedef void (*aimagedecoder_delete_t)(AImageDecoder *dec);

static struct {
    bool initialized;
    bool available;
    aimagedecoder_create_from_buffer_t create_from_buffer;
    aimagedecoder_get_header_info_t    get_header_info;
    aimagedecoder_info_get_dim_t       get_width;
    aimagedecoder_info_get_dim_t       get_height;
    aimagedecoder_set_format_t         set_format;
    aimagedecoder_set_unpremul_t       set_unpremul;
    aimagedecoder_set_target_size_t    set_target_size;
    aimagedecoder_decode_image_t       decode_image;
    aimagedecoder_delete_t             del;
} g_imgdec;

static pthread_once_t g_imgdec_once = PTHREAD_ONCE_INIT;

static void init_aimagedecoder_once(void) {
    g_imgdec.initialized = true;
    void *h = dlopen("libjnigraphics.so", RTLD_NOW | RTLD_LOCAL);
    if (h == NULL) {
        NLOGW("livery: libjnigraphics.so unavailable, falling back to ImageConversion.LoadImage");
        return;
    }
    g_imgdec.create_from_buffer = (aimagedecoder_create_from_buffer_t) dlsym(h, "AImageDecoder_createFromBuffer");
    g_imgdec.get_header_info    = (aimagedecoder_get_header_info_t) dlsym(h, "AImageDecoder_getHeaderInfo");
    g_imgdec.get_width          = (aimagedecoder_info_get_dim_t) dlsym(h, "AImageDecoderHeaderInfo_getWidth");
    g_imgdec.get_height         = (aimagedecoder_info_get_dim_t) dlsym(h, "AImageDecoderHeaderInfo_getHeight");
    g_imgdec.set_format         = (aimagedecoder_set_format_t) dlsym(h, "AImageDecoder_setAndroidBitmapFormat");
    g_imgdec.set_unpremul       = (aimagedecoder_set_unpremul_t) dlsym(h, "AImageDecoder_setUnpremultipliedRequired");
    g_imgdec.set_target_size    = (aimagedecoder_set_target_size_t) dlsym(h, "AImageDecoder_setTargetSize");
    g_imgdec.decode_image       = (aimagedecoder_decode_image_t) dlsym(h, "AImageDecoder_decodeImage");
    g_imgdec.del                = (aimagedecoder_delete_t) dlsym(h, "AImageDecoder_delete");

    g_imgdec.available = g_imgdec.create_from_buffer && g_imgdec.get_header_info &&
                         g_imgdec.get_width && g_imgdec.get_height &&
                         g_imgdec.set_format && g_imgdec.set_unpremul &&
                         g_imgdec.decode_image && g_imgdec.del;
    NLOGI("livery: AImageDecoder fast native decode available=%d", g_imgdec.available ? 1 : 0);
}

static bool has_aimagedecoder(void) {
    pthread_once(&g_imgdec_once, init_aimagedecoder_once);
    return g_imgdec.available;
}

static int64_t monotonic_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000LL + (int64_t) (ts.tv_nsec / 1000000LL);
}

// Compute exact Unity Texture2D RGBA32 full mipmap chain byte length (mip 0 .. 1x1).
// Unity's LoadRawTextureData(IntPtr, int) requires the full mip chain buffer when mipChain=true.
static size_t calc_full_mip_chain_bytes_rgba32(uint32_t w, uint32_t h) {
    size_t total = 0;
    uint32_t mw = w, mh = h;
    for (;;) {
        total += (size_t) mw * (size_t) mh * 4U;
        if (mw <= 1 && mh <= 1) break;
        mw = (mw > 1) ? (mw >> 1) : 1;
        mh = (mh > 1) ? (mh >> 1) : 1;
    }
    return total;
}

// Generate all mip levels (1..N) in-place inside a preallocated full mipmap buffer whose
// mip 0 occupies the first w*h*4 bytes. Runs on background worker threads so UnityMain
// can call Texture2D.Apply(updateMipmaps=false, makeNoLongerReadable=true) with zero CPU mip cost.
static void generate_mipmaps_rgba32_inplace(uint8_t *buf, uint32_t w, uint32_t h) {
    const uint8_t *src = buf;
    uint32_t sw = w, sh = h;
    uint8_t *dst = buf + (size_t) w * (size_t) h * 4U;

    while (sw > 1 || sh > 1) {
        uint32_t dw = (sw > 1) ? (sw >> 1) : 1;
        uint32_t dh = (sh > 1) ? (sh >> 1) : 1;
        size_t sstride = (size_t) sw * 4U;

        for (uint32_t y = 0; y < dh; y++) {
            uint32_t sy0 = y * 2U;
            uint32_t sy1 = (sy0 + 1U < sh) ? (sy0 + 1U) : (sh - 1U);
            const uint8_t *row0 = src + (size_t) sy0 * sstride;
            const uint8_t *row1 = src + (size_t) sy1 * sstride;
            uint8_t *out_row = dst + (size_t) y * (size_t) dw * 4U;

            for (uint32_t x = 0; x < dw; x++) {
                uint32_t sx0 = x * 2U;
                uint32_t sx1 = (sx0 + 1U < sw) ? (sx0 + 1U) : (sw - 1U);
                const uint8_t *p00 = row0 + (size_t) sx0 * 4U;
                const uint8_t *p01 = row0 + (size_t) sx1 * 4U;
                const uint8_t *p10 = row1 + (size_t) sx0 * 4U;
                const uint8_t *p11 = row1 + (size_t) sx1 * 4U;
                uint8_t *o = out_row + (size_t) x * 4U;
                o[0] = (uint8_t) ((p00[0] + p01[0] + p10[0] + p11[0] + 2U) >> 2);
                o[1] = (uint8_t) ((p00[1] + p01[1] + p10[1] + p11[1] + 2U) >> 2);
                o[2] = (uint8_t) ((p00[2] + p01[2] + p10[2] + p11[2] + 2U) >> 2);
                o[3] = (uint8_t) ((p00[3] + p01[3] + p10[3] + p11[3] + 2U) >> 2);
            }
        }

        src = dst;
        sw = dw;
        sh = dh;
        dst += (size_t) dw * (size_t) dh * 4U;
    }
}

// Decode PNG/JPEG/WebP memory buffer into bottom-left RGBA8888 full mipmap chain buffer
// matching Unity Texture2D.LoadRawTextureData(RGBA32, mipChain=true) exact layout.
// When max_dim > 0 and source exceeds max_dim (e.g. 2048 suit -> 1024), AImageDecoder_setTargetSize
// downsamples directly during decode (4x faster decode + 4x less VRAM + zero ResizeTexture Blit).
static bool decode_image_buf_to_rgba(const uint8_t *img_bytes, size_t img_len,
                                     uint32_t max_dim,
                                     uint8_t **out_rgba, size_t *out_rgba_len,
                                     uint32_t *out_w, uint32_t *out_h,
                                     uint32_t out_corners[4]) {
    if (!has_aimagedecoder() || img_bytes == NULL || img_len == 0) return false;

    AImageDecoder *dec = NULL;
    if (g_imgdec.create_from_buffer(img_bytes, img_len, &dec) != 0 || dec == NULL) {
        return false;
    }

    const AImageDecoderHeaderInfo *info = g_imgdec.get_header_info(dec);
    if (info == NULL) {
        g_imgdec.del(dec);
        return false;
    }
    int32_t w = g_imgdec.get_width(info);
    int32_t h = g_imgdec.get_height(info);
    if (w < 4 || h < 4 || w > MAX_DECODE_DIM || h > MAX_DECODE_DIM) {
        g_imgdec.del(dec);
        return false;
    }

    if (max_dim > 0 && g_imgdec.set_target_size != NULL &&
        ((uint32_t) w > max_dim || (uint32_t) h > max_dim)) {
        int32_t tw = w, th = h;
        if (tw >= th) {
            th = (int32_t) ((int64_t) th * (int64_t) max_dim / tw);
            tw = (int32_t) max_dim;
        } else {
            tw = (int32_t) ((int64_t) tw * (int64_t) max_dim / th);
            th = (int32_t) max_dim;
        }
        if (tw >= 4 && th >= 4 && g_imgdec.set_target_size(dec, tw, th) == 0) {
            w = tw;
            h = th;
        }
    }

    // ANDROID_BITMAP_FORMAT_RGBA_8888 = 1; keep straight alpha (unpremultiplied).
    if (g_imgdec.set_format(dec, 1) != 0) {
        g_imgdec.del(dec);
        return false;
    }
    g_imgdec.set_unpremul(dec, true);

    size_t stride = (size_t) w * 4U;
    size_t mip0_bytes = stride * (size_t) h;
    size_t full_bytes = calc_full_mip_chain_bytes_rgba32((uint32_t) w, (uint32_t) h);
    uint8_t *rgba = (uint8_t *) malloc(full_bytes);
    if (rgba == NULL) {
        g_imgdec.del(dec);
        return false;
    }

    int rc = g_imgdec.decode_image(dec, rgba, stride, mip0_bytes);
    g_imgdec.del(dec);
    if (rc != 0) {
        free(rgba);
        return false;
    }

    // Flip mip 0 vertically in-place: AImageDecoder outputs top-left row 0,
    // while Unity Texture2D raw data & GetPixels32 expect bottom-left row 0.
    uint8_t *row_tmp = (uint8_t *) malloc(stride);
    if (row_tmp == NULL) {
        free(rgba);
        return false;
    }
    for (int32_t y = 0; y < h / 2; y++) {
        uint8_t *top = rgba + (size_t) y * stride;
        uint8_t *bot = rgba + (size_t) (h - 1 - y) * stride;
        memcpy(row_tmp, top, stride);
        memcpy(top, bot, stride);
        memcpy(bot, row_tmp, stride);
    }
    free(row_tmp);

    memcpy(out_corners, rgba, 16);
    generate_mipmaps_rgba32_inplace(rgba, (uint32_t) w, (uint32_t) h);
    *out_rgba = rgba;
    *out_rgba_len = full_bytes;
    *out_w = (uint32_t) w;
    *out_h = (uint32_t) h;
    return true;
}

// Fast native uncompressed TGA (24bpp BGR / 32bpp BGRA) decoder.
// Replaces GlobalVariables.LoadTGA's 16.7M virtual BinaryReader.ReadByte() loop (~50-100x faster).
static bool decode_tga_file_to_rgba(const char *path,
                                    uint8_t **out_rgba, size_t *out_rgba_len,
                                    uint32_t *out_w, uint32_t *out_h,
                                    uint32_t out_corners[4]) {
    if (path == NULL || path[0] == '\0') return false;

    FILE *f = fopen(path, "rb");
    if (f == NULL) return false;

    struct stat st;
    if (fstat(fileno(f), &st) != 0 || st.st_size < 18 || st.st_size > MAX_RAW_IMG_BYTES) {
        fclose(f);
        return false;
    }

    size_t fsize = (size_t) st.st_size;
    uint8_t *raw = (uint8_t *) malloc(fsize);
    if (raw == NULL) {
        fclose(f);
        return false;
    }
    size_t nread = fread(raw, 1, fsize, f);
    fclose(f);
    if (nread != fsize) {
        free(raw);
        return false;
    }

    uint8_t id_len   = raw[0];
    uint8_t cm_type  = raw[1];
    uint8_t img_type = raw[2];
    uint16_t w = (uint16_t) raw[12] | ((uint16_t) raw[13] << 8);
    uint16_t h = (uint16_t) raw[14] | ((uint16_t) raw[15] << 8);
    uint8_t bpp  = raw[16];
    uint8_t desc = raw[17];

    // Only accelerate standard uncompressed true-color TGA (24/32bpp); fallback to orig otherwise.
    if (cm_type != 0 || img_type != 2 || (bpp != 24 && bpp != 32) ||
        w < 4 || h < 4 || w > MAX_DECODE_DIM || h > MAX_DECODE_DIM) {
        free(raw);
        return false;
    }

    size_t px_off = 18U + (size_t) id_len;
    size_t bpp_bytes = (size_t) (bpp / 8);
    size_t needed = (size_t) w * (size_t) h * bpp_bytes;
    if (px_off + needed > fsize) {
        free(raw);
        return false;
    }

    size_t full_bytes = calc_full_mip_chain_bytes_rgba32((uint32_t) w, (uint32_t) h);
    uint8_t *rgba = (uint8_t *) malloc(full_bytes);
    if (rgba == NULL) {
        free(raw);
        return false;
    }

    bool top_origin = (desc & 0x20U) != 0;
    const uint8_t *src_base = raw + px_off;
    size_t src_stride = (size_t) w * bpp_bytes;
    uint32_t *dst32 = (uint32_t *) rgba;

    if (bpp == 32) {
        for (uint32_t y = 0; y < h; y++) {
            uint32_t sy = top_origin ? (h - 1U - y) : y;
            const uint8_t *s = src_base + (size_t) sy * src_stride;
            uint32_t *d = dst32 + (size_t) y * w;
            for (uint32_t x = 0; x < w; x++) {
                uint32_t b = s[0], g = s[1], r = s[2], a = s[3];
                d[x] = r | (g << 8) | (b << 16) | (a << 24);
                s += 4;
            }
        }
    } else {
        for (uint32_t y = 0; y < h; y++) {
            uint32_t sy = top_origin ? (h - 1U - y) : y;
            const uint8_t *s = src_base + (size_t) sy * src_stride;
            uint32_t *d = dst32 + (size_t) y * w;
            for (uint32_t x = 0; x < w; x++) {
                uint32_t b = s[0], g = s[1], r = s[2];
                d[x] = r | (g << 8) | (b << 16) | 0xFF000000U;
                s += 3;
            }
        }
    }

    free(raw);
    memcpy(out_corners, rgba, 16);
    generate_mipmaps_rgba32_inplace(rgba, (uint32_t) w, (uint32_t) h);
    *out_rgba = rgba;
    *out_rgba_len = full_bytes;
    *out_w = (uint32_t) w;
    *out_h = (uint32_t) h;
    return true;
}

// ── Bounded Multi-Thread Decode Pool + Decoupled Job Queue ──
// Job queue holds up to DECODE_QUEUE_SLOTS lightweight path descriptors (no pixels),
// while decoded RGBA buffers live in DECODE_CACHE_SLOTS capped at DECODE_CACHE_MAX_BYTES
// (192 MB in garage for instant neighbor switching; 128 MB streaming backpressure in race
// that drains back to 0 MB as UnityMain consumes each one_shot buffer).

typedef enum {
    DEC_EMPTY    = 0,
    DEC_DECODING = 2,
    DEC_READY    = 3,
    DEC_FAILED   = 4
} dec_state_t;

typedef struct {
    char     full_path[640];
    bool     is_raw;
    bool     is_tga;
    bool     one_shot;
    uint8_t  priority;   // 0=livery (garage-critical), 1=suit, 2=helmet
    uint32_t max_dim;
    int32_t  era;
    off_t    file_size;
    int64_t  mtime_sec;
    int64_t  mtime_nsec;
} dec_job_t;

typedef struct {
    dec_state_t state;
    char        full_path[640];
    bool        is_raw;
    bool        is_tga;
    bool        one_shot;
    uint8_t     priority;
    uint32_t    max_dim;
    int32_t     era;
    off_t       file_size;
    int64_t     mtime_sec;
    int64_t     mtime_nsec;
    uint8_t    *rgba;
    size_t      rgba_len;
    uint32_t    width;
    uint32_t    height;
    uint32_t    corners[4];
    uint64_t    last_use_seq;
} dec_cache_entry_t;

// ── Persistent GPU Texture2D Pool (UnityMain-only mutations, zero-lock O(1) hits) ──
// Holds uploaded UnityEngine.Texture2D objects (HideFlags.DontUnloadUnusedAsset + GCHandle)
// for the active era so Garage team switching & track loading return an existing GPU texture
// in ~0.005ms (matching/beating stock Addressables) with zero duplicate VRAM vs race peak.
typedef struct {
    bool     valid;
    void    *tex;
    uint32_t gch;
    char     full_path[640];
    bool     is_raw;
    bool     is_tga;
    int32_t  era;        // 0=GroundEffect, 1=ActiveAero, -1=native TGA / era-agnostic
    off_t    file_size;
    int64_t  mtime_sec;
    int64_t  mtime_nsec;
    uint32_t width;
    uint32_t height;
    uint32_t corners[4];
} gpu_pool_entry_t;

static gpu_pool_entry_t g_gpu_pool[GPU_POOL_SLOTS];
static atomic_int       g_gpu_pool_count = 0;
static int32_t          g_gpu_active_era = -1;
static uint32_t         g_prewarmed_era_mask = 0;

// Devices with >= 9 GiB total physical RAM (12GB+ phones) safely keep both GE + AA eras
// resident in the 128-slot GPU pool (~780 MB peak), making Grand Festival match single-era
// ~10ms race loads without evicting or re-decoding on mode/era switch. Lower-RAM devices
// (6-8 GB) stay single-era in main menu and rely on dual-era race-load prefetch.
static bool device_supports_dual_era_gpu_pool(void) {
    static int cached = -1;
    if (cached < 0) {
        long pages = sysconf(_SC_PHYS_PAGES);
        long page_sz = sysconf(_SC_PAGESIZE);
        uint64_t total_bytes = (pages > 0 && page_sz > 0)
            ? ((uint64_t) pages * (uint64_t) page_sz) : 0ULL;
        const uint64_t threshold = 9ULL * 1024ULL * 1024ULL * 1024ULL;
        cached = (total_bytes >= threshold) ? 1 : 0;
    }
    return cached == 1;
}

static bool gpu_pool_contains(void *obj) {
    if (obj == NULL || atomic_load_explicit(&g_gpu_pool_count, memory_order_relaxed) == 0) {
        return false;
    }
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        if (g_gpu_pool[i].valid && g_gpu_pool[i].tex == obj) {
            return true;
        }
    }
    return false;
}

static void gpu_pool_destroy_slot_on_unity_main(int i) {
    gpu_pool_entry_t *e = &g_gpu_pool[i];
    if (!e->valid) return;
    void *tex = e->tex;
    uint32_t gch = e->gch;
    memset(e, 0, sizeof(*e));
    atomic_fetch_sub(&g_gpu_pool_count, 1);
    if (tex != NULL) {
        tex_corners_invalidate(tex);
        if (g_obj_destroy_1_orig != NULL) {
            g_obj_destroy_1_orig(tex, NULL);
        }
    }
    if (gch != 0 && g_gchandle_free != NULL) {
        g_gchandle_free(gch);
    }
}

// Safe pool detachment: removes slot from pool protection, clears HideFlags.DontUnloadUnusedAsset,
// and releases GCHandle WITHOUT forcing Object.Destroy on a texture that may still be bound to a
// live scene material. Subsequent live-scene refresh Destroy() calls (now unblocked) or scene-unload
// Resources.UnloadUnusedAssets() reclaim VRAM cleanly without ever blackening active vehicles.
static void gpu_pool_detach_slot_on_unity_main(int i) {
    gpu_pool_entry_t *e = &g_gpu_pool[i];
    if (!e->valid) return;
    void *tex = e->tex;
    uint32_t gch = e->gch;
    memset(e, 0, sizeof(*e));
    atomic_fetch_sub(&g_gpu_pool_count, 1);
    if (tex != NULL) {
        tex_corners_invalidate(tex);
        if (g_obj_set_hideflags_mi != NULL) {
            int32_t flags = 0; // HideFlags.None
            void *args[1] = { &flags };
            void *exc = NULL;
            g_runtime_invoke(g_obj_set_hideflags_mi, tex, args, &exc);
        }
    }
    if (gch != 0 && g_gchandle_free != NULL) {
        g_gchandle_free(gch);
    }
}

static bool slot_matches_full_path_locked(const livery_slot_t *s, const char *full_path) {
    if (s == NULL || !s->active || s->blob_rel[0] == '\0' || full_path == NULL) return false;
    size_t dir_len = strlen(g_media_dir);
    if (strncmp(full_path, g_media_dir, dir_len) != 0) return false;
    if (full_path[dir_len] != '/') return false;
    return strcmp(full_path + dir_len + 1, s->blob_rel) == 0;
}

static bool path_is_active_in_tables_locked(const char *full_path) {
    for (int i = 0; i < MAX_TEAMS; i++) {
        if (slot_matches_full_path_locked(&g_trial_tbl.livery[i], full_path)) return true;
        if (slot_matches_full_path_locked(&g_equip_tbl.livery[i], full_path)) return true;
        if (slot_matches_full_path_locked(&g_trial_tbl.suit[i], full_path)) return true;
        if (slot_matches_full_path_locked(&g_equip_tbl.suit[i], full_path)) return true;
    }
    for (int i = 0; i < MAX_DRIVERS; i++) {
        if (slot_matches_full_path_locked(&g_trial_tbl.helmet[i], full_path)) return true;
        if (slot_matches_full_path_locked(&g_equip_tbl.helmet[i], full_path)) return true;
    }
    return false;
}

// Prune only stale/removed/modified entries from GPU pool (detaching safely instead of bulk Destroy).
// Unchanged textures stay resident (zero blackening, zero redundant decode/upload).
// Returns number of detached stale entries.
static int gpu_pool_prune_stale_on_unity_main(void) {
    atomic_store(&g_gpu_pool_prune_pending, false);
    if (atomic_load_explicit(&g_gpu_pool_count, memory_order_relaxed) == 0) {
        return 0;
    }

    bool keep[GPU_POOL_SLOTS];
    memset(keep, 0, sizeof(keep));

    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        gpu_pool_entry_t *e = &g_gpu_pool[i];
        if (!e->valid) continue;
        if (e->is_tga) {
            keep[i] = true;
        } else {
            keep[i] = path_is_active_in_tables_locked(e->full_path);
        }
    }
    pthread_mutex_unlock(&g_lock);

    int detached = 0;
    int kept = 0;
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        gpu_pool_entry_t *e = &g_gpu_pool[i];
        if (!e->valid) continue;
        if (keep[i]) {
            struct stat st;
            if (stat(e->full_path, &st) != 0 ||
                st.st_size != e->file_size ||
                (int64_t) st.st_mtim.tv_sec != e->mtime_sec ||
                (int64_t) st.st_mtim.tv_nsec != e->mtime_nsec) {
                keep[i] = false;
            }
        }
        if (keep[i]) {
            kept++;
        } else {
            gpu_pool_detach_slot_on_unity_main(i);
            detached++;
        }
    }
    if (detached > 0) {
        g_prewarmed_era_mask = 0;
        invalidate_readable_cache();
        NLOGI("livery: GPU texture pool pruned (detached=%d kept=%d)", detached, kept);
    }
    return detached;
}

static void gpu_pool_evict_other_era_on_unity_main(int32_t keep_era) {
    if (keep_era < 0) return;
    int freed = 0;
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        if (g_gpu_pool[i].valid && g_gpu_pool[i].era >= 0 && g_gpu_pool[i].era != keep_era) {
            gpu_pool_destroy_slot_on_unity_main(i);
            freed++;
        }
    }
    g_gpu_active_era = keep_era;
    if (freed > 0) {
        NLOGI("livery: switched GPU pool to era=%d (evicted %d old-era textures)", keep_era, freed);
    }
}

static void *gpu_pool_lookup_on_unity_main(const char *full_path, const struct stat *st) {
    if (atomic_load(&g_gpu_pool_prune_pending)) {
        gpu_pool_prune_stale_on_unity_main();
    }
    if (full_path == NULL || st == NULL || atomic_load_explicit(&g_gpu_pool_count, memory_order_relaxed) == 0) {
        return NULL;
    }
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        gpu_pool_entry_t *e = &g_gpu_pool[i];
        if (e->valid && strcmp(e->full_path, full_path) == 0) {
            if (e->file_size == st->st_size &&
                e->mtime_sec == (int64_t) st->st_mtim.tv_sec &&
                e->mtime_nsec == (int64_t) st->st_mtim.tv_nsec) {
                tex_corners_store_ex(e->tex, e->corners, true);
                if (!e->is_raw && !e->is_tga) {
                    atomic_store(&g_any_custom_injected, true);
                }
                atomic_fetch_add(&g_stat_gpu_pool_hits, 1);
                return e->tex;
            }
            // File modified on disk: safely detach stale entry so live materials never turn black
            gpu_pool_detach_slot_on_unity_main(i);
            return NULL;
        }
    }
    return NULL;
}

static bool gpu_pool_has_path_stat(const char *full_path, const struct stat *st) {
    if (full_path == NULL || st == NULL || atomic_load_explicit(&g_gpu_pool_count, memory_order_relaxed) == 0) {
        return false;
    }
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        gpu_pool_entry_t *e = &g_gpu_pool[i];
        if (e->valid && strcmp(e->full_path, full_path) == 0 &&
            e->file_size == st->st_size &&
            e->mtime_sec == (int64_t) st->st_mtim.tv_sec &&
            e->mtime_nsec == (int64_t) st->st_mtim.tv_nsec) {
            return true;
        }
    }
    return false;
}

static void gpu_pool_store_on_unity_main(void *tex, const char *full_path, const struct stat *st,
                                         bool is_raw, bool is_tga, int32_t era,
                                         uint32_t w, uint32_t h, const uint32_t corners[4]) {
    if (tex == NULL || full_path == NULL || st == NULL || g_gchandle_new == NULL) return;
    if (g_obj_destroy_1_stub == NULL || g_tex2d_apply_2_stub == NULL) return;

    int slot = -1;
    for (int i = 0; i < GPU_POOL_SLOTS; i++) {
        if (g_gpu_pool[i].valid && strcmp(g_gpu_pool[i].full_path, full_path) == 0) {
            gpu_pool_detach_slot_on_unity_main(i);
            slot = i;
            break;
        }
    }
    if (slot < 0) {
        for (int i = 0; i < GPU_POOL_SLOTS; i++) {
            if (!g_gpu_pool[i].valid) { slot = i; break; }
        }
    }
    if (slot < 0) return;

    uint32_t gch = g_gchandle_new(tex, 0);
    if (gch == 0) return;

    // Protect Texture2D from scene-change Resources.UnloadUnusedAssets() only after confirming pool admission.
    if (g_obj_set_hideflags_mi != NULL) {
        int32_t flags = 32; // HideFlags.DontUnloadUnusedAsset
        void *args[1] = { &flags };
        void *exc = NULL;
        g_runtime_invoke(g_obj_set_hideflags_mi, tex, args, &exc);
    }

    gpu_pool_entry_t *e = &g_gpu_pool[slot];
    memset(e, 0, sizeof(*e));
    e->valid      = true;
    e->tex        = tex;
    e->gch        = gch;
    snprintf(e->full_path, sizeof(e->full_path), "%s", full_path);
    e->is_raw     = is_raw;
    e->is_tga     = is_tga;
    e->era        = era;
    e->file_size  = st->st_size;
    e->mtime_sec  = (int64_t) st->st_mtim.tv_sec;
    e->mtime_nsec = (int64_t) st->st_mtim.tv_nsec;
    e->width      = w;
    e->height     = h;
    memcpy(e->corners, corners, 16);
    atomic_fetch_add(&g_gpu_pool_count, 1);
}

static pthread_mutex_t   g_dec_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t    g_dec_job_cv = PTHREAD_COND_INITIALIZER;
static pthread_cond_t    g_dec_done_cv = PTHREAD_COND_INITIALIZER;
static dec_cache_entry_t g_dec_cache[DECODE_CACHE_SLOTS];
static dec_job_t         g_dec_queue[DECODE_QUEUE_SLOTS];
static int               g_dec_q_head = 0;
static int               g_dec_q_count = 0;
static size_t            g_dec_cached_bytes = 0;
static uint64_t          g_dec_use_seq = 1;
static bool              g_dec_workers_started = false;
static atomic_bool       g_race_batch_mode = false;
static atomic_bool       g_race_is_grand_festival = false;
static atomic_int        g_race_era_hint = -1; // -1=unknown, 0=teams 0..9, 1=teams 10..20

static void dec_entry_free_buf_locked(dec_cache_entry_t *e) {
    if (e->rgba != NULL) {
        if (!e->is_raw && !e->is_tga) {
            aliv_secure_zero(e->rgba, e->rgba_len);
        }
        free(e->rgba);
        if (g_dec_cached_bytes >= e->rgba_len) {
            g_dec_cached_bytes -= e->rgba_len;
        } else {
            g_dec_cached_bytes = 0;
        }
        e->rgba = NULL;
        e->rgba_len = 0;
    }
}

static void dec_cache_clear_all(void) {
    pthread_mutex_lock(&g_dec_lock);
    g_dec_q_head = 0;
    g_dec_q_count = 0;
    for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
        dec_cache_entry_t *e = &g_dec_cache[i];
        if (e->state == DEC_READY || e->state == DEC_FAILED) {
            dec_entry_free_buf_locked(e);
            memset(e, 0, sizeof(*e));
        } else if (e->state == DEC_DECODING) {
            e->one_shot = true;
            e->file_size = -1;
        }
    }
    pthread_cond_broadcast(&g_dec_job_cv);
    pthread_cond_broadcast(&g_dec_done_cv);
    pthread_mutex_unlock(&g_dec_lock);
}

static bool dec_evict_lru_locked(size_t target_max_bytes) {
    while (g_dec_cached_bytes > target_max_bytes) {
        int victim = -1;
        uint64_t oldest = UINT64_MAX;
        for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
            dec_cache_entry_t *e = &g_dec_cache[i];
            if ((e->state == DEC_READY || e->state == DEC_FAILED) && e->last_use_seq < oldest) {
                oldest = e->last_use_seq;
                victim = i;
            }
        }
        if (victim < 0) return false;
        dec_entry_free_buf_locked(&g_dec_cache[victim]);
        memset(&g_dec_cache[victim], 0, sizeof(g_dec_cache[victim]));
    }
    return true;
}

static int dec_alloc_slot_locked(void) {
    for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
        if (g_dec_cache[i].state == DEC_EMPTY) return i;
    }
    int victim = -1;
    uint64_t oldest = UINT64_MAX;
    for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
        dec_cache_entry_t *e = &g_dec_cache[i];
        if ((e->state == DEC_READY || e->state == DEC_FAILED) && !e->one_shot && e->last_use_seq < oldest) {
            oldest = e->last_use_seq;
            victim = i;
        }
    }
    if (victim < 0) {
        for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
            dec_cache_entry_t *e = &g_dec_cache[i];
            if ((e->state == DEC_READY || e->state == DEC_FAILED) && e->last_use_seq < oldest) {
                oldest = e->last_use_seq;
                victim = i;
            }
        }
    }
    if (victim >= 0) {
        dec_entry_free_buf_locked(&g_dec_cache[victim]);
        memset(&g_dec_cache[victim], 0, sizeof(g_dec_cache[victim]));
    }
    return victim;
}

static bool dec_queue_remove_locked(const char *full_path) {
    for (int i = 0; i < g_dec_q_count; i++) {
        int idx = (g_dec_q_head + i) % DECODE_QUEUE_SLOTS;
        if (strcmp(g_dec_queue[idx].full_path, full_path) == 0) {
            for (int j = i; j + 1 < g_dec_q_count; j++) {
                int a = (g_dec_q_head + j) % DECODE_QUEUE_SLOTS;
                int b = (g_dec_q_head + j + 1) % DECODE_QUEUE_SLOTS;
                g_dec_queue[a] = g_dec_queue[b];
            }
            g_dec_q_count--;
            return true;
        }
    }
    return false;
}

static bool decode_file_on_thread(const char *full_path, bool is_raw, bool is_tga,
                                  uint32_t max_dim,
                                  uint8_t **out_rgba, size_t *out_rgba_len,
                                  uint32_t *out_w, uint32_t *out_h,
                                  uint32_t out_corners[4]) {
    if (is_tga) {
        return decode_tga_file_to_rgba(full_path, out_rgba, out_rgba_len, out_w, out_h, out_corners);
    }

    FILE *f = fopen(full_path, "rb");
    if (f == NULL) {
        int err = errno;
        NLOGW("livery: decode open failed %s (errno=%d: %s)", full_path, err, strerror(err));
        return false;
    }

    struct stat st;
    off_t max_bytes = is_raw ? (off_t) MAX_RAW_IMG_BYTES : (off_t) MAX_ALIV_FILE_BYTES;
    if (fstat(fileno(f), &st) != 0 || st.st_size <= 0 || st.st_size > max_bytes) {
        fclose(f);
        return false;
    }

    size_t blob_len = (size_t) st.st_size;
    uint8_t *blob = (uint8_t *) malloc(blob_len);
    if (blob == NULL) {
        fclose(f);
        return false;
    }
    size_t nread = fread(blob, 1, blob_len, f);
    fclose(f);
    if (nread != blob_len) {
        free(blob);
        return false;
    }

    uint8_t *img_bytes = NULL;
    size_t img_len = 0;
    uint32_t hdr_w = 0, hdr_h = 0;
    if (is_raw) {
        img_bytes = blob;
        img_len = blob_len;
    } else {
        bool ok_dec = aliv_decrypt_container(blob, blob_len, &img_bytes, &img_len, &hdr_w, &hdr_h);
        free(blob);
        if (!ok_dec || img_bytes == NULL || img_len == 0) {
            return false;
        }
    }

    bool ok = decode_image_buf_to_rgba(img_bytes, img_len, max_dim, out_rgba, out_rgba_len, out_w, out_h, out_corners);
    if (!is_raw) aliv_secure_zero(img_bytes, img_len);
    free(img_bytes);
    return ok;
}

static void *decode_worker_main(void *arg) {
    (void) arg;
    pthread_setname_np(pthread_self(), "ala-livery-dec");
    // Run background image decoders at lower scheduling priority in main menu so UnityMain
    // and UnityGfxDeviceWorker retain big CPU cores for smooth 120fps; temporarily promote
    // to normal priority during race loading screens so Grand Festival dual-era decodes fly.
    int cur_nice = 10;
    setpriority(PRIO_PROCESS, 0, cur_nice);
    for (;;) {
        pthread_mutex_lock(&g_dec_lock);
        int slot = -1;
        dec_job_t job;
        memset(&job, 0, sizeof(job));
        while (slot < 0) {
            size_t cap = atomic_load(&g_race_batch_mode) ? RACE_CACHE_MAX_BYTES : DECODE_CACHE_MAX_BYTES;
            if (g_dec_q_count > 0 && g_dec_cached_bytes < cap) {
                int s = dec_alloc_slot_locked();
                if (s >= 0) {
                    job = g_dec_queue[g_dec_q_head];
                    g_dec_q_head = (g_dec_q_head + 1) % DECODE_QUEUE_SLOTS;
                    g_dec_q_count--;

                    // Skip if already present in cache
                    bool dup = false;
                    for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
                        dec_cache_entry_t *ce = &g_dec_cache[i];
                        if (ce->state != DEC_EMPTY && strcmp(ce->full_path, job.full_path) == 0 &&
                            ce->file_size == job.file_size &&
                            ce->mtime_sec == job.mtime_sec &&
                            ce->mtime_nsec == job.mtime_nsec) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        slot = s;
                        dec_cache_entry_t *e = &g_dec_cache[slot];
                        memset(e, 0, sizeof(*e));
                        snprintf(e->full_path, sizeof(e->full_path), "%s", job.full_path);
                        e->is_raw = job.is_raw;
                        e->is_tga = job.is_tga;
                        e->one_shot = job.one_shot;
                        e->priority = job.priority;
                        e->max_dim = job.max_dim;
                        e->era = job.era;
                        e->file_size = job.file_size;
                        e->mtime_sec = job.mtime_sec;
                        e->mtime_nsec = job.mtime_nsec;
                        e->state = DEC_DECODING;
                        e->last_use_seq = g_dec_use_seq++;
                        break;
                    }
                    continue;
                }
            }
            pthread_cond_wait(&g_dec_job_cv, &g_dec_lock);
        }
        pthread_mutex_unlock(&g_dec_lock);

        int want_nice = atomic_load_explicit(&g_race_batch_mode, memory_order_relaxed) ? 0 : 10;
        if (want_nice != cur_nice) {
            setpriority(PRIO_PROCESS, 0, want_nice);
            cur_nice = want_nice;
        }

        uint8_t *rgba = NULL;
        size_t rgba_len = 0;
        uint32_t w = 0, h = 0;
        uint32_t corners[4] = {0, 0, 0, 0};
        bool ok = decode_file_on_thread(job.full_path, job.is_raw, job.is_tga, job.max_dim,
                                        &rgba, &rgba_len, &w, &h, corners);

        pthread_mutex_lock(&g_dec_lock);
        dec_cache_entry_t *e = &g_dec_cache[slot];
        if (e->file_size != job.file_size || strcmp(e->full_path, job.full_path) != 0) {
            if (rgba != NULL) {
                if (!job.is_raw && !job.is_tga) aliv_secure_zero(rgba, rgba_len);
                free(rgba);
            }
            memset(e, 0, sizeof(*e));
        } else if (ok && rgba != NULL) {
            size_t cap = atomic_load(&g_race_batch_mode) ? RACE_CACHE_MAX_BYTES : DECODE_CACHE_MAX_BYTES;
            if (!e->one_shot && g_dec_cached_bytes + rgba_len > cap) {
                dec_evict_lru_locked(cap > rgba_len ? cap - rgba_len : 0);
            }
            e->rgba = rgba;
            e->rgba_len = rgba_len;
            e->width = w;
            e->height = h;
            memcpy(e->corners, corners, 16);
            e->state = DEC_READY;
            e->last_use_seq = g_dec_use_seq++;
            g_dec_cached_bytes += rgba_len;
        } else {
            if (rgba != NULL) {
                if (!job.is_raw && !job.is_tga) aliv_secure_zero(rgba, rgba_len);
                free(rgba);
            }
            e->state = DEC_FAILED;
            e->last_use_seq = g_dec_use_seq++;
        }
        pthread_cond_broadcast(&g_dec_done_cv);
        pthread_mutex_unlock(&g_dec_lock);
    }
    return NULL;
}

static void ensure_decode_workers_started(void) {
    pthread_mutex_lock(&g_dec_lock);
    if (!g_dec_workers_started) {
        g_dec_workers_started = true;
        for (int i = 0; i < DECODE_WORKERS; i++) {
            pthread_t tid;
            pthread_attr_t attr;
            pthread_attr_init(&attr);
            pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
            if (pthread_create(&tid, &attr, decode_worker_main, NULL) != 0) {
                NLOGW("livery: failed to spawn decode worker %d", i);
            }
            pthread_attr_destroy(&attr);
        }
    }
    pthread_mutex_unlock(&g_dec_lock);
}

static void prefetch_file_async(const char *full_path, bool is_raw, bool is_tga,
                                uint32_t max_dim, int32_t era, uint8_t priority, bool one_shot) {
    if (!is_tga && !has_aimagedecoder()) return;
    if (full_path == NULL || full_path[0] == '\0') return;

    struct stat st;
    if (stat(full_path, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0) return;

    // Already resident in GPU pool: no need to re-decode
    if (gpu_pool_has_path_stat(full_path, &st)) return;

    ensure_decode_workers_started();

    pthread_mutex_lock(&g_dec_lock);
    for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
        dec_cache_entry_t *e = &g_dec_cache[i];
        if (e->state != DEC_EMPTY && strcmp(e->full_path, full_path) == 0 &&
            e->file_size == st.st_size &&
            e->mtime_sec == (int64_t) st.st_mtim.tv_sec &&
            e->mtime_nsec == (int64_t) st.st_mtim.tv_nsec) {
            e->last_use_seq = g_dec_use_seq++;
            pthread_mutex_unlock(&g_dec_lock);
            return;
        }
    }
    for (int i = 0; i < g_dec_q_count; i++) {
        int idx = (g_dec_q_head + i) % DECODE_QUEUE_SLOTS;
        if (strcmp(g_dec_queue[idx].full_path, full_path) == 0) {
            pthread_mutex_unlock(&g_dec_lock);
            return;
        }
    }
    if (g_dec_q_count < DECODE_QUEUE_SLOTS) {
        int tail = (g_dec_q_head + g_dec_q_count) % DECODE_QUEUE_SLOTS;
        dec_job_t *j = &g_dec_queue[tail];
        memset(j, 0, sizeof(*j));
        snprintf(j->full_path, sizeof(j->full_path), "%s", full_path);
        j->is_raw = is_raw;
        j->is_tga = is_tga;
        j->one_shot = one_shot;
        j->priority = priority;
        j->max_dim = max_dim;
        j->era = era;
        j->file_size = st.st_size;
        j->mtime_sec = (int64_t) st.st_mtim.tv_sec;
        j->mtime_nsec = (int64_t) st.st_mtim.tv_nsec;
        g_dec_q_count++;
        pthread_cond_signal(&g_dec_job_cv);
    }
    pthread_mutex_unlock(&g_dec_lock);
}

static void prefetch_slot_async(slot_kind_t kind, int32_t id, int32_t era, bool one_shot) {
    livery_slot_t slot;
    char dir[512];
    if (!find_slot(kind, id, &slot, dir, sizeof(dir))) return;
    char path[640];
    snprintf(path, sizeof(path), "%s/%s", dir, slot.blob_rel);
    // Suits match the game's 1024x1024 standard suit resolution (4x faster decode + 4x less VRAM)
    uint32_t max_dim = (kind == SLOT_KIND_SUIT) ? 1024U : 0U;
    uint8_t prio = (kind == SLOT_KIND_LIVERY) ? 0U : ((kind == SLOT_KIND_SUIT) ? 1U : 2U);
    prefetch_file_async(path, slot.is_raw, false, max_dim, era, prio, one_shot);
}

static int count_era_active_slots(int32_t era) {
    int32_t base = (era == 1) ? 10 : 0;
    int32_t team_count = (era == 1) ? 11 : 10;
    int n = 0;
    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < team_count; i++) {
        int32_t t = base + i;
        if (g_trial_tbl.livery[t].active || g_equip_tbl.livery[t].active) n++;
        if (g_trial_tbl.suit[t].active || g_equip_tbl.suit[t].active) n++;
        if (g_trial_tbl.helmet[t * 2].active || g_equip_tbl.helmet[t * 2].active) n++;
        if (g_trial_tbl.helmet[t * 2 + 1].active || g_equip_tbl.helmet[t * 2 + 1].active) n++;
    }
    pthread_mutex_unlock(&g_lock);
    return n;
}

// Start low-priority CPU pre-decoding during the app's splash/intro window (~5-7s idle time
// before main menu appears), so team 0 and adjacent liveries are already decoded before frame 1.
static void boot_predecode_initial_era(void) {
    if (!has_aimagedecoder()) return;
    int32_t era = -1;
    if (count_era_active_slots(0) > 0) era = 0;
    else if (count_era_active_slots(1) > 0) era = 1;
    if (era < 0) return;

    int32_t base = (era == 1) ? 10 : 0;
    int32_t team_count = (era == 1) ? 11 : 10;
    // Focus team 0 FIRST so first main-menu frame hits RAM decode cache in ~5ms instead of 220ms
    prefetch_slot_async(SLOT_KIND_LIVERY, base, era, true);
    int32_t half = team_count / 2;
    for (int step = 1; step <= half; step++) {
        prefetch_slot_async(SLOT_KIND_LIVERY, base + (step % team_count), era, true);
        int32_t rev = (team_count - step) % team_count;
        if (rev != (step % team_count)) {
            prefetch_slot_async(SLOT_KIND_LIVERY, base + rev, era, true);
        }
    }
    for (int i = 0; i < team_count; i++) {
        prefetch_slot_async(SLOT_KIND_SUIT, base + i, era, true);
    }
    for (int i = 0; i < team_count; i++) {
        int32_t t = base + i;
        prefetch_slot_async(SLOT_KIND_HELMET, t * 2, era, true);
        prefetch_slot_async(SLOT_KIND_HELMET, t * 2 + 1, era, true);
    }
    NLOGI("livery: boot pre-decode queued for era=%d on %d low-prio workers", era, DECODE_WORKERS);
}

static void queue_era_prewarm_jobs(int32_t era, int32_t focus_team) {
    int32_t base = (era == 1) ? 10 : 0;
    int32_t team_count = (era == 1) ? 11 : 10;
    int32_t rel = (focus_team >= base && focus_team < base + team_count) ? (focus_team - base) : 0;

    // 1. Liveries outward from focus_team (+1, -1, +2, -2, ...)
    int32_t half = team_count / 2;
    for (int step = 1; step <= half; step++) {
        int32_t fwd = (rel + step) % team_count;
        int32_t bwd = (rel + team_count - step) % team_count;
        prefetch_slot_async(SLOT_KIND_LIVERY, base + fwd, era, true);
        if (bwd != fwd) {
            prefetch_slot_async(SLOT_KIND_LIVERY, base + bwd, era, true);
        }
    }
    prefetch_slot_async(SLOT_KIND_LIVERY, base + rel, era, true);

    // 2. Suits (1024x1024)
    for (int i = 0; i < team_count; i++) {
        prefetch_slot_async(SLOT_KIND_SUIT, base + ((rel + i) % team_count), era, true);
    }

    // 3. Helmets (1024x1024)
    for (int i = 0; i < team_count; i++) {
        int32_t t = base + ((rel + i) % team_count);
        prefetch_slot_async(SLOT_KIND_HELMET, t * 2, era, true);
        prefetch_slot_async(SLOT_KIND_HELMET, t * 2 + 1, era, true);
    }
}

// Pre-warm the active era into GPU VRAM:
//   Priority 0: all 10/11 liveries (0.005ms instant Garage team switching!)
//   Priority 1/2: all 10/11 suits (1024x1024) + 20/22 helmets (0.01ms instant track loading!)
// On >=9 GiB RAM devices, switching eras retains the previous era in the 128-slot GPU pool
// and gently pre-warms the secondary era once the active era finishes (Grand Festival parity).
static void prewarm_era_all_on_unity_main(int32_t era, int32_t focus_team) {
    if (!has_aimagedecoder()) return;
    if (era != 0 && era != 1) era = 0;

    bool dual_era = device_supports_dual_era_gpu_pool();
    if (!dual_era && g_gpu_active_era >= 0 && g_gpu_active_era != era) {
        dec_cache_clear_all();
        gpu_pool_evict_other_era_on_unity_main(era);
        g_prewarmed_era_mask = 0;
    }
    g_gpu_active_era = era;
    uint32_t bit = 1U << (uint32_t) era;
    if ((g_prewarmed_era_mask & bit) != 0) return;
    g_prewarmed_era_mask |= bit;

    queue_era_prewarm_jobs(era, focus_team);
    NLOGI("livery: pre-warming full era=%d (focus_team=%d, dual_era=%d) on %d low-prio workers",
          era, focus_team, dual_era ? 1 : 0, DECODE_WORKERS);
}

static void maybe_prewarm_secondary_era_on_unity_main(void) {
    if (!device_supports_dual_era_gpu_pool()) return;
    if (atomic_load(&g_race_batch_mode) || atomic_load(&g_in_assign_materials)) return;
    if (g_gpu_active_era != 0 && g_gpu_active_era != 1) return;
    int32_t other = (g_gpu_active_era == 1) ? 0 : 1;
    uint32_t bit = 1U << (uint32_t) other;
    if ((g_prewarmed_era_mask & bit) != 0) return;
    if (count_era_active_slots(other) <= 0) {
        g_prewarmed_era_mask |= bit;
        return;
    }
    g_prewarmed_era_mask |= bit;
    int32_t base = (other == 1) ? 10 : 0;
    queue_era_prewarm_jobs(other, base);
    NLOGI("livery: pre-warming secondary era=%d in background for Grand Festival / instant era switch", other);
}

static void prefetch_era_race_slots(int32_t era, bool include_helmets, bool include_body) {
    int32_t t_start = (era == 1) ? 10 : 0;
    int32_t team_count = (era == 1) ? 11 : 10;
    if (include_helmets) {
        for (int32_t t = t_start; t < t_start + team_count; t++) {
            prefetch_slot_async(SLOT_KIND_HELMET, t * 2, era, true);
            prefetch_slot_async(SLOT_KIND_HELMET, t * 2 + 1, era, true);
        }
    }
    if (include_body) {
        for (int32_t t = t_start; t < t_start + team_count; t++) {
            prefetch_slot_async(SLOT_KIND_LIVERY, t, era, true);
            prefetch_slot_async(SLOT_KIND_SUIT, t, era, true);
        }
    }
}

static void prefetch_race_batch(bool include_helmets) {
    if (!has_aimagedecoder()) return;
    atomic_store(&g_race_batch_mode, true);
    int32_t hint = atomic_load(&g_race_era_hint);
    int32_t primary_era = (hint == 1) ? 1 : 0;
    bool is_gf = atomic_load(&g_race_is_grand_festival);
    if (is_gf) {
        int32_t other_era = 1 - primary_era;
        // Grand Festival mixes GE + AA cars: prioritize missing-era helmets first (loaded during
        // carModifier.Awake), then liveries + suits (loaded during AssignCorrectMaterials).
        if (include_helmets) {
            prefetch_era_race_slots(other_era, true, false);
            prefetch_era_race_slots(primary_era, true, false);
        }
        prefetch_era_race_slots(other_era, false, true);
        prefetch_era_race_slots(primary_era, false, true);
    } else {
        prefetch_era_race_slots(primary_era, include_helmets, true);
    }
}

// Acquire decoded RGBA full-mipmap buffer (from prefetch cache hit / in-flight join,
// or synchronous fast decode). Caller receives ownership if `*out_owned` is true.
static bool acquire_decoded_rgba(const char *full_path, bool is_raw, bool is_tga,
                                 uint32_t max_dim, bool consume_one_shot,
                                 uint8_t **out_rgba, size_t *out_rgba_len,
                                 uint32_t *out_w, uint32_t *out_h,
                                 uint32_t out_corners[4], bool *out_owned) {
    *out_rgba = NULL;
    *out_rgba_len = 0;
    *out_owned = false;

    if (!is_tga && !has_aimagedecoder()) return false;

    struct stat st;
    if (stat(full_path, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0) return false;

    pthread_mutex_lock(&g_dec_lock);
    for (;;) {
        int found = -1;
        for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
            dec_cache_entry_t *e = &g_dec_cache[i];
            if (e->state != DEC_EMPTY && strcmp(e->full_path, full_path) == 0 &&
                e->file_size == st.st_size &&
                e->mtime_sec == (int64_t) st.st_mtim.tv_sec &&
                e->mtime_nsec == (int64_t) st.st_mtim.tv_nsec) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            dec_queue_remove_locked(full_path);
            break;
        }

        dec_cache_entry_t *e = &g_dec_cache[found];
        if (e->state == DEC_DECODING) {
            pthread_cond_wait(&g_dec_done_cv, &g_dec_lock);
            continue;
        }
        if (e->state == DEC_READY && e->rgba != NULL) {
            atomic_fetch_add(&g_stat_cache_hits, 1);
            *out_w = e->width;
            *out_h = e->height;
            memcpy(out_corners, e->corners, 16);
            // Always transfer ownership straight to caller -> immediately uploaded to GPU pool
            // and freed, freeing CPU RAM and waking workers.
            (void) consume_one_shot;
            *out_rgba = e->rgba;
            *out_rgba_len = e->rgba_len;
            *out_owned = true;
            if (g_dec_cached_bytes >= e->rgba_len) g_dec_cached_bytes -= e->rgba_len;
            else g_dec_cached_bytes = 0;
            e->rgba = NULL;
            e->rgba_len = 0;
            memset(e, 0, sizeof(*e));
            pthread_cond_broadcast(&g_dec_job_cv);
            pthread_mutex_unlock(&g_dec_lock);
            return true;
        }
        memset(e, 0, sizeof(*e));
        break;
    }
    pthread_mutex_unlock(&g_dec_lock);

    uint8_t *rgba = NULL;
    size_t rgba_len = 0;
    uint32_t w = 0, h = 0;
    if (!decode_file_on_thread(full_path, is_raw, is_tga, max_dim, &rgba, &rgba_len, &w, &h, out_corners)) {
        return false;
    }

    *out_rgba = rgba;
    *out_rgba_len = rgba_len;
    *out_w = w;
    *out_h = h;
    *out_owned = true;
    return true;
}

static void *upload_rgba_to_texture2d(const uint8_t *rgba, size_t rgba_len,
                                      uint32_t width, uint32_t height,
                                      const uint32_t corners[4],
                                      bool defer_apply, bool make_non_readable) {
    if (rgba == NULL || rgba_len == 0 || !ensure_unity_texture_api()) return NULL;
    if (g_tex2d_ctor_fmt_mi == NULL || g_tex2d_load_raw_ptr_mi == NULL || g_tex2d_apply_2_mi == NULL) {
        return NULL;
    }

    void *tex = g_object_new(g_tex2d_klass);
    if (tex == NULL) return NULL;

    int32_t iw = (int32_t) width;
    int32_t ih = (int32_t) height;
    int32_t fmt = 4; // UnityEngine.TextureFormat.RGBA32
    uint8_t mip_chain = 1;
    void *ctor_args[4] = { &iw, &ih, &fmt, &mip_chain };
    void *exc = NULL;
    g_runtime_invoke(g_tex2d_ctor_fmt_mi, tex, ctor_args, &exc);
    if (exc != NULL) {
        NLOGW("livery: Texture2D..ctor(w,h,RGBA32,mip) exception exc=%p", exc);
        return NULL;
    }

    void *data_ptr = (void *) rgba;
    int32_t data_size = (int32_t) rgba_len;
    void *raw_args[2] = { &data_ptr, &data_size };
    exc = NULL;
    g_runtime_invoke(g_tex2d_load_raw_ptr_mi, tex, raw_args, &exc);
    if (exc != NULL) {
        NLOGW("livery: Texture2D.LoadRawTextureData(IntPtr,int) exception exc=%p", exc);
        return NULL;
    }

    if (!defer_apply) {
        // Mipmaps were already computed on the worker thread; updateMipmaps=0 avoids redundant CPU work on UnityMain!
        uint8_t upd_mips = 0;
        uint8_t non_read = make_non_readable ? 1 : 0;
        void *apply_args[2] = { &upd_mips, &non_read };
        exc = NULL;
        g_runtime_invoke(g_tex2d_apply_2_mi, tex, apply_args, &exc);
        if (exc != NULL) {
            NLOGW("livery: Texture2D.Apply exception exc=%p", exc);
            return NULL;
        }
    }

    tex_corners_store_ex(tex, corners, !defer_apply && make_non_readable);
    return tex;
}

// Gently pace decoded RGBA -> GPU uploads on UnityMain so main menu stays silky 120fps:
//   - Wait 400ms after first EventSystem.Update so initial scene fade-in/3D warmup is untouched.
//   - Yield whenever the previous frame took >14ms (scene transition / heavy UI animation).
//   - Always prioritize liveries (priority 0) before suits (1) and helmets (2).
//   - Space uploads out (>=100ms / 10x cost for 2048px, >=50ms / 8x cost for 1024px) so
//     Unity's GfxDeviceWorker command ring buffer never saturates or triggers a main-thread flush.
static void gpu_pool_pump_one_ready_on_unity_main(void) {
    if (atomic_load(&g_in_assign_materials) || atomic_load(&g_gpu_pool_prune_pending)) return;
    if (!ensure_unity_texture_api() || g_tex2d_ctor_fmt_mi == NULL ||
        g_tex2d_load_raw_ptr_mi == NULL || g_tex2d_apply_2_mi == NULL) {
        return;
    }

    static int64_t s_first_update_ms = 0;
    static int64_t s_prev_frame_ms = 0;
    static int64_t s_next_upload_ms = 0;
    static int64_t s_batch_start_ms = 0;
    static int64_t s_batch_upload_ms = 0;
    static int64_t s_batch_max_ms = 0;
    static int     s_batch_count = 0;

    int64_t now = monotonic_ms();
    if (s_first_update_ms == 0) {
        s_first_update_ms = now;
        s_prev_frame_ms = now;
        return;
    }
    int64_t frame_dt = now - s_prev_frame_ms;
    s_prev_frame_ms = now;

    // Wait 400ms after entering main menu, respect pacing interval, and yield on any slow frame.
    if (now - s_first_update_ms < 400) return;
    if (now < s_next_upload_ms) return;
    if (frame_dt > 14) return;

    char path[640] = {0};
    bool is_raw = false, is_tga = false;
    int32_t era = -1;
    struct stat fake_st;
    memset(&fake_st, 0, sizeof(fake_st));
    uint8_t *rgba = NULL;
    size_t rgba_len = 0;
    uint32_t w = 0, h = 0;
    uint32_t corners[4] = {0, 0, 0, 0};
    bool any_remaining = false;

    pthread_mutex_lock(&g_dec_lock);
    int pick = -1;
    uint8_t best_prio = 255;
    uint64_t oldest = UINT64_MAX;
    int active_decoding = 0;
    int ready_cnt = 0;
    for (int i = 0; i < DECODE_CACHE_SLOTS; i++) {
        dec_cache_entry_t *e = &g_dec_cache[i];
        if (e->state == DEC_DECODING) {
            active_decoding++;
        } else if (e->state == DEC_READY && e->rgba != NULL) {
            ready_cnt++;
            if (e->priority < best_prio || (e->priority == best_prio && e->last_use_seq < oldest)) {
                best_prio = e->priority;
                oldest = e->last_use_seq;
                pick = i;
            }
        }
    }
    if (pick >= 0) {
        dec_cache_entry_t *e = &g_dec_cache[pick];
        snprintf(path, sizeof(path), "%s", e->full_path);
        is_raw = e->is_raw;
        is_tga = e->is_tga;
        era = e->era;
        fake_st.st_size = e->file_size;
        fake_st.st_mtim.tv_sec = (time_t) e->mtime_sec;
        fake_st.st_mtim.tv_nsec = (long) e->mtime_nsec;
        rgba = e->rgba;
        rgba_len = e->rgba_len;
        w = e->width;
        h = e->height;
        memcpy(corners, e->corners, 16);
        if (g_dec_cached_bytes >= e->rgba_len) g_dec_cached_bytes -= e->rgba_len;
        else g_dec_cached_bytes = 0;
        e->rgba = NULL;
        e->rgba_len = 0;
        memset(e, 0, sizeof(*e));
        pthread_cond_broadcast(&g_dec_job_cv);
        ready_cnt--;
    }
    any_remaining = (g_dec_q_count > 0 || active_decoding > 0 || ready_cnt > 0);
    pthread_mutex_unlock(&g_dec_lock);

    if (rgba == NULL) {
        if (s_batch_count > 0 && !any_remaining) {
            NLOGI("livery: paced GPU pre-warm complete (uploaded=%d total_ms=%" PRId64 " max_single_ms=%" PRId64 " wall_ms=%" PRId64 " pool=%d)",
                  s_batch_count, s_batch_upload_ms, s_batch_max_ms, now - s_batch_start_ms,
                  atomic_load(&g_gpu_pool_count));
            s_batch_count = 0;
            s_batch_upload_ms = 0;
            s_batch_max_ms = 0;
            s_batch_start_ms = 0;
            maybe_prewarm_secondary_era_on_unity_main();
        } else if (!any_remaining) {
            maybe_prewarm_secondary_era_on_unity_main();
        }
        return;
    }

    int64_t up_ms = 0;
    bool dual_era = device_supports_dual_era_gpu_pool();
    if (!gpu_pool_has_path_stat(path, &fake_st) &&
        (dual_era || g_gpu_active_era < 0 || era < 0 || era == g_gpu_active_era)) {
        int64_t t0 = monotonic_ms();
        void *tex = upload_rgba_to_texture2d(rgba, rgba_len, w, h, corners,
                                             false /*defer_apply*/, true /*non_readable*/);
        if (tex != NULL) {
            gpu_pool_store_on_unity_main(tex, path, &fake_st, is_raw, is_tga, era, w, h, corners);
        }
        if (!is_raw && !is_tga) aliv_secure_zero(rgba, rgba_len);
        free(rgba);
        up_ms = monotonic_ms() - t0;

        if (s_batch_count == 0) s_batch_start_ms = t0;
        s_batch_count++;
        s_batch_upload_ms += up_ms;
        if (up_ms > s_batch_max_ms) s_batch_max_ms = up_ms;
    } else {
        if (!is_raw && !is_tga) aliv_secure_zero(rgba, rgba_len);
        free(rgba);
    }

    // Pace next upload so GPU worker ring buffer stays drained and frame rate stays rock-solid
    int64_t min_gap = (w >= 2048 || h >= 2048) ? 100 : 50;
    int64_t mult_gap = (w >= 2048 || h >= 2048) ? (up_ms * 10) : (up_ms * 8);
    int64_t gap = (mult_gap > min_gap) ? mult_gap : min_gap;
    if (gap > 250) gap = 250;
    s_next_upload_ms = monotonic_ms() + gap;

    if (s_batch_count > 0 && !any_remaining) {
        NLOGI("livery: paced GPU pre-warm complete (uploaded=%d total_ms=%" PRId64 " max_single_ms=%" PRId64 " wall_ms=%" PRId64 " pool=%d)",
              s_batch_count, s_batch_upload_ms, s_batch_max_ms, monotonic_ms() - s_batch_start_ms,
              atomic_load(&g_gpu_pool_count));
        s_batch_count = 0;
        s_batch_upload_ms = 0;
        s_batch_max_ms = 0;
        s_batch_start_ms = 0;
        maybe_prewarm_secondary_era_on_unity_main();
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// .aliv Decrypt & Local Raw Image -> UnityEngine.Texture2D Construction
// ═══════════════════════════════════════════════════════════════════════════

static void *load_slot_as_texture(const char *media_dir, const livery_slot_t *slot,
                                  uint32_t max_dim, int32_t era) {
    if (media_dir == NULL || slot == NULL || !slot->active) return NULL;

    char full_path[800];
    snprintf(full_path, sizeof(full_path), "%s/%s", media_dir, slot->blob_rel);

    struct stat st_fast;
    if (stat(full_path, &st_fast) == 0 && S_ISREG(st_fast.st_mode) && st_fast.st_size > 0) {
        // Tier 0 (0.005ms): Instant hit from persistent GPU Texture2D pool!
        void *pooled = gpu_pool_lookup_on_unity_main(full_path, &st_fast);
        if (pooled != NULL) {
            return pooled;
        }
    }

    // Tier 1: Fast native AImageDecoder + multi-thread prefetch + zero-copy LoadRawTextureData -> store in GPU pool
    if (has_aimagedecoder() && ensure_unity_texture_api() &&
        g_tex2d_ctor_fmt_mi != NULL && g_tex2d_load_raw_ptr_mi != NULL && g_tex2d_apply_2_mi != NULL) {
        int64_t t0 = monotonic_ms();
        uint8_t *rgba = NULL;
        size_t rgba_len = 0;
        uint32_t w = 0, h = 0;
        uint32_t corners[4] = {0, 0, 0, 0};
        bool owned = false;
        bool in_race = atomic_load(&g_in_assign_materials);
        int hits_before = atomic_load(&g_stat_cache_hits);
        if (acquire_decoded_rgba(full_path, slot->is_raw, false, max_dim, true,
                                 &rgba, &rgba_len, &w, &h, corners, &owned) && rgba != NULL) {
            void *tex = upload_rgba_to_texture2d(rgba, rgba_len, w, h, corners,
                                                 false /*defer_apply*/, true /*non_readable*/);
            if (owned) {
                if (!slot->is_raw) aliv_secure_zero(rgba, rgba_len);
                free(rgba);
            }
            if (tex != NULL) {
                if (!slot->is_raw) {
                    atomic_store(&g_any_custom_injected, true);
                }
                if (stat(full_path, &st_fast) == 0) {
                    gpu_pool_store_on_unity_main(tex, full_path, &st_fast, slot->is_raw, false, era, w, h, corners);
                }
                int64_t dt = monotonic_ms() - t0;
                bool hit = atomic_load(&g_stat_cache_hits) > hits_before;
                NLOGI("livery: fast-uploaded %ux%u id=%d in %" PRId64 "ms (dec_hit=%d race=%d pool=%d)",
                      w, h, slot->id, dt, hit ? 1 : 0, in_race ? 1 : 0, atomic_load(&g_gpu_pool_count));
                return tex;
            }
        }
    }

    // Fallback path (Android < 11 or unexpected decoder error): Unity ImageConversion.LoadImage
    FILE *f = fopen(full_path, "rb");
    if (f == NULL) {
        int err = errno;
        NLOGW("livery: open blob failed %s (errno=%d: %s)", full_path, err, strerror(err));
        return NULL;
    }

    struct stat st;
    off_t max_bytes = slot->is_raw ? (off_t) MAX_RAW_IMG_BYTES : (off_t) MAX_ALIV_FILE_BYTES;
    if (fstat(fileno(f), &st) != 0 || st.st_size <= 0 || st.st_size > max_bytes) {
        fclose(f);
        NLOGW("livery: invalid blob size %s", full_path);
        return NULL;
    }

    size_t blob_len = (size_t) st.st_size;
    uint8_t *blob = (uint8_t *) malloc(blob_len);
    if (blob == NULL) {
        fclose(f);
        return NULL;
    }
    size_t nread = fread(blob, 1, blob_len, f);
    fclose(f);
    if (nread != blob_len) {
        free(blob);
        return NULL;
    }

    uint8_t *img_bytes = NULL;
    size_t img_len = 0;
    uint32_t width = 0, height = 0;
    if (slot->is_raw) {
        img_bytes = blob;
        img_len = blob_len;
    } else {
        bool ok_dec = aliv_decrypt_container(blob, blob_len, &img_bytes, &img_len, &width, &height);
        free(blob);
        if (!ok_dec || img_bytes == NULL || img_len == 0) {
            NLOGE("livery: AES-GCM decrypt/verify failed for %s", slot->blob_rel);
            return NULL;
        }
    }

    if (!ensure_unity_texture_api()) {
        if (!slot->is_raw) aliv_secure_zero(img_bytes, img_len);
        free(img_bytes);
        return NULL;
    }

    void *tex = g_object_new(g_tex2d_klass);
    if (tex == NULL) {
        if (!slot->is_raw) aliv_secure_zero(img_bytes, img_len);
        free(img_bytes);
        return NULL;
    }

    int32_t iw = 2;
    int32_t ih = 2;
    void *ctor_args[2] = { &iw, &ih };
    void *exc = NULL;
    g_runtime_invoke(g_tex2d_ctor_wh_mi, tex, ctor_args, &exc);
    if (exc != NULL) {
        NLOGW("livery: Texture2D..ctor exception exc=%p", exc);
        if (!slot->is_raw) aliv_secure_zero(img_bytes, img_len);
        free(img_bytes);
        return NULL;
    }

    void *byte_arr = g_array_new(g_byte_klass, (uintptr_t) img_len);
    if (byte_arr == NULL) {
        if (!slot->is_raw) aliv_secure_zero(img_bytes, img_len);
        free(img_bytes);
        return NULL;
    }
    memcpy((uint8_t *) byte_arr + IL2CPP_ARRAY_DATA_OFF, img_bytes, img_len);
    if (!slot->is_raw) aliv_secure_zero(img_bytes, img_len);
    free(img_bytes);

    // Fallback path does not populate g_tex_corners beforehand, so keep readable for GetPixel/GetPixels32.
    uint8_t mark_non_readable = 0;
    void *load_args[3] = { tex, byte_arr, &mark_non_readable };
    exc = NULL;
    void *ret_box = g_runtime_invoke(g_loadimage_3_mi, NULL, load_args, &exc);

    if (!slot->is_raw) {
        aliv_secure_zero((uint8_t *) byte_arr + IL2CPP_ARRAY_DATA_OFF, img_len);
    }

    bool loaded = (exc == NULL && ret_box != NULL && *((uint8_t *) ret_box + IL2CPP_BOXED_VAL_OFF) != 0);
    if (!loaded) {
        NLOGW("livery: ImageConversion.LoadImage failed exc=%p ret=%p for %s", exc, ret_box, slot->blob_rel);
        return NULL;
    }

    if (slot->is_raw) {
        NLOGI("livery: injected local raw texture for id=%d blob=%s (%zuB)", slot->id, slot->blob_rel, img_len);
    } else {
        atomic_store(&g_any_custom_injected, true);
        NLOGI("livery: injected %ux%u texture for id=%d blob=%s", width, height, slot->id, slot->blob_rel);
    }
    return tex;
}

// ═══════════════════════════════════════════════════════════════════════════
// PlayerPrefs Key Matching ("helmet<id>" / "suit<id>")
// ═══════════════════════════════════════════════════════════════════════════

// Verify that a slot's backing file can actually be opened for reading by the game process
// (catches FUSE EACCES on legacy .jpg/.png files or missing blobs) before telling Unity to
// switch to custom livery/suit/helmet mode — prevents blank-white models and SetLivery exceptions.
// Result is cached per (table, kind, id) and invalidated on config reload / focus regain / pool prune,
// so hot paths like GetResolvedTeam() execute zero FUSE syscalls on UnityMain during race laps.
static bool slot_blob_is_readable(slot_kind_t kind, const char *media_dir, const livery_slot_t *slot) {
    if (media_dir == NULL || slot == NULL || !slot->active) return false;

    uint64_t cache_gen = 0;
    bool from_trial = false;
    bool can_cache = false;

    pthread_mutex_lock(&g_lock);
    const livery_slot_t *t = table_slot_ptr_locked(&g_trial_tbl, kind, slot->id);
    const livery_slot_t *e = table_slot_ptr_locked(&g_equip_tbl, kind, slot->id);
    const livery_slot_t *pick = (t != NULL && t->mode != SLOT_MODE_NONE)
        ? t
        : ((e != NULL && e->mode != SLOT_MODE_NONE) ? e : NULL);
    if (pick != NULL && pick->active && strcmp(pick->blob_rel, slot->blob_rel) == 0) {
        from_trial = (pick == t);
        int8_t *cell = readable_cache_slot_ptr_locked(
            from_trial ? &g_trial_readable : &g_equip_readable, kind, slot->id);
        if (cell != NULL) {
            int8_t cached = *cell;
            if (cached != 0) {
                pthread_mutex_unlock(&g_lock);
                return cached > 0;
            }
            cache_gen = g_readable_cache_gen;
            can_cache = true;
        }
    }
    pthread_mutex_unlock(&g_lock);

    char full_path[800];
    snprintf(full_path, sizeof(full_path), "%s/%s", media_dir, slot->blob_rel);

    bool readable = false;
    int fd = open(full_path, O_RDONLY);
    if (fd >= 0) {
        close(fd);
        readable = true;
    } else {
        int err = errno;
        static char s_last_warn_path[256] = {0};
        static int64_t s_last_warn_ms = 0;
        int64_t now = monotonic_ms();
        if (strcmp(s_last_warn_path, slot->blob_rel) != 0 || now - s_last_warn_ms >= 3000) {
            snprintf(s_last_warn_path, sizeof(s_last_warn_path), "%s", slot->blob_rel);
            s_last_warn_ms = now;
            NLOGW("livery: slot id=%d unreadable (%s, errno=%d: %s), falling back to stock",
                  slot->id, full_path, err, strerror(err));
        }
    }

    if (can_cache) {
        pthread_mutex_lock(&g_lock);
        if (g_readable_cache_gen == cache_gen) {
            const livery_slot_t *cur = table_slot_ptr_locked(
                from_trial ? &g_trial_tbl : &g_equip_tbl, kind, slot->id);
            int8_t *cell = readable_cache_slot_ptr_locked(
                from_trial ? &g_trial_readable : &g_equip_readable, kind, slot->id);
            if (cur != NULL && cur->active && strcmp(cur->blob_rel, slot->blob_rel) == 0 && cell != NULL) {
                *cell = readable ? 1 : -1;
            }
        }
        pthread_mutex_unlock(&g_lock);
    }

    return readable;
}

// Returns: 0 = pass-through (不修改), 1 = custom override (可读自定义), 2 = force stock (原厂默认)
static int match_player_prefs_slot(void *il2cpp_str) {
    if (il2cpp_str == NULL) return 0;
    int32_t len = *(int32_t *) ((uint8_t *) il2cpp_str + IL2CPP_STRING_LEN_OFF);
    if (len < 5 || len > 12) return 0;

    const uint16_t *chars = (const uint16_t *) ((const uint8_t *) il2cpp_str + IL2CPP_STRING_CHARS_OFF);
    char ascii[16];
    for (int32_t i = 0; i < len; i++) {
        uint16_t ch = chars[i];
        if (ch > 0x7F) return 0;
        ascii[i] = (char) ch;
    }
    ascii[len] = '\0';

    if (strncmp(ascii, "helmet", 6) == 0 && ascii[6] != '\0') {
        const char *num = ascii + 6;
        for (const char *p = num; *p; p++) {
            if (!isdigit((unsigned char) *p)) return 0;
        }
        int32_t driver_id = (int32_t) strtol(num, NULL, 10);
        livery_slot_t slot;
        char media_dir[512];
        slot_mode_t mode = find_slot_state(SLOT_KIND_HELMET, driver_id, &slot, media_dir, sizeof(media_dir));
        if (mode == SLOT_MODE_FORCE_STOCK) return 2;
        if (mode == SLOT_MODE_CUSTOM && slot_blob_is_readable(SLOT_KIND_HELMET, media_dir, &slot)) return 1;
        return 0;
    }

    if (strncmp(ascii, "suit", 4) == 0 && ascii[4] != '\0') {
        const char *num = ascii + 4;
        for (const char *p = num; *p; p++) {
            if (!isdigit((unsigned char) *p)) return 0;
        }
        int32_t team_id = (int32_t) strtol(num, NULL, 10);
        livery_slot_t slot;
        char media_dir[512];
        slot_mode_t mode = find_slot_state(SLOT_KIND_SUIT, team_id, &slot, media_dir, sizeof(media_dir));
        if (mode == SLOT_MODE_FORCE_STOCK) return 2;
        if (mode == SLOT_MODE_CUSTOM && slot_blob_is_readable(SLOT_KIND_SUIT, media_dir, &slot)) return 1;
        return 0;
    }

    return 0;
}

// ═══════════════════════════════════════════════════════════════════════════
// Hook Proxies
// ═══════════════════════════════════════════════════════════════════════════

static void *proxy_get_livery(void *self, int32_t team_id, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    slot_mode_t mode = find_slot_state(SLOT_KIND_LIVERY, team_id, &slot, media_dir, sizeof(media_dir));
    if (mode == SLOT_MODE_FORCE_STOCK && ensure_il2cpp_exports() && g_string_new != NULL) {
        // Exact stock sentinel verified in v8.1.0 CustomizedLiveries.GetLivery / customLiverySetter.SetLivery: "std"
        void *s = g_string_new("std");
        if (s != NULL) return s;
    }
    if (mode == SLOT_MODE_CUSTOM &&
        slot_blob_is_readable(SLOT_KIND_LIVERY, media_dir, &slot) &&
        ensure_il2cpp_exports() && g_string_new != NULL) {
        char buf[32];
        snprintf(buf, sizeof(buf), "ala_%d_%d_custom", slot.paint_metallic, slot.finish_matte);
        void *s = g_string_new(buf);
        if (s != NULL) return s;
    }
    return g_get_livery_orig(self, team_id, mi);
}

static void *proxy_load_set_livery(int32_t which_car, int32_t *paint, int32_t *finish, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    bool in_race = atomic_load(&g_in_assign_materials);
    int32_t era = (which_car >= 10) ? 1 : 0;
    if (!in_race) {
        atomic_store(&g_race_era_hint, era);
    }
    if (find_slot(SLOT_KIND_LIVERY, which_car, &slot, media_dir, sizeof(media_dir))) {
        void *tex = load_slot_as_texture(media_dir, &slot, 0U /*keep 2048*/, era);
        if (tex != NULL) {
            if (paint != NULL) *paint = slot.paint_metallic;
            if (finish != NULL) *finish = slot.finish_matte;
            if (!in_race) {
                prewarm_era_all_on_unity_main(era, which_car);
            }
            return tex;
        }
    }
    if (!in_race) {
        prewarm_era_all_on_unity_main(era, which_car);
    }
    return g_load_set_livery_orig(which_car, paint, finish, mi);
}

static void *proxy_load_custom_helmet(int32_t driver_id, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    int32_t era = (driver_id >= 20) ? 1 : 0;
    if (find_slot(SLOT_KIND_HELMET, driver_id, &slot, media_dir, sizeof(media_dir))) {
        void *tex = load_slot_as_texture(media_dir, &slot, 1024U, era);
        if (tex != NULL) return tex;
    }
    return g_load_helmet_orig(driver_id, mi);
}

static void *proxy_load_custom_suit(int32_t team_id, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    int32_t era = (team_id >= 10) ? 1 : 0;
    if (find_slot(SLOT_KIND_SUIT, team_id, &slot, media_dir, sizeof(media_dir))) {
        void *tex = load_slot_as_texture(media_dir, &slot, 1024U, era);
        if (tex != NULL) return tex;
    }
    return g_load_suit_orig(team_id, mi);
}

// ── Performance Acceleration Hooks (for both native-imported & mod liveries) ──

static bool il2cpp_string_to_utf8(void *il2cpp_str, char *out, size_t out_cap) {
    if (il2cpp_str == NULL || out == NULL || out_cap < 2) return false;
    int32_t len = *(const int32_t *) ((const uint8_t *) il2cpp_str + IL2CPP_STRING_LEN_OFF);
    if (len <= 0 || len > 1024) return false;
    const uint16_t *chars = (const uint16_t *) ((const uint8_t *) il2cpp_str + IL2CPP_STRING_CHARS_OFF);
    size_t pos = 0;
    for (int32_t i = 0; i < len; i++) {
        uint32_t cp = chars[i];
        if (cp < 0x80) {
            if (pos + 1 >= out_cap) return false;
            out[pos++] = (char) cp;
        } else if (cp < 0x800) {
            if (pos + 2 >= out_cap) return false;
            out[pos++] = (char) (0xC0 | (cp >> 6));
            out[pos++] = (char) (0x80 | (cp & 0x3F));
        } else {
            if (pos + 3 >= out_cap) return false;
            out[pos++] = (char) (0xE0 | (cp >> 12));
            out[pos++] = (char) (0x80 | ((cp >> 6) & 0x3F));
            out[pos++] = (char) (0x80 | (cp & 0x3F));
        }
    }
    out[pos] = '\0';
    return true;
}

static bool query_tex_dims_fmt(void *tex, int32_t *out_w, int32_t *out_h, int32_t *out_fmt) {
    if (tex == NULL || !ensure_unity_texture_api()) return false;
    if (g_tex_get_width_mi == NULL || g_tex_get_height_mi == NULL || g_object_unbox == NULL) return false;
    void *exc = NULL;
    void *bw = g_runtime_invoke(g_tex_get_width_mi, tex, NULL, &exc);
    if (exc != NULL || bw == NULL) return false;
    void *bh = g_runtime_invoke(g_tex_get_height_mi, tex, NULL, &exc);
    if (exc != NULL || bh == NULL) return false;
    *out_w = *(const int32_t *) g_object_unbox(bw);
    *out_h = *(const int32_t *) g_object_unbox(bh);
    if (out_fmt != NULL) {
        *out_fmt = -1;
        if (g_tex2d_get_format_mi != NULL) {
            void *bf = g_runtime_invoke(g_tex2d_get_format_mi, tex, NULL, &exc);
            if (exc == NULL && bf != NULL) {
                *out_fmt = *(const int32_t *) g_object_unbox(bf);
            }
        }
    }
    return true;
}

static bool read_tex_corners_4px(void *tex, uint32_t out_c4[4]) {
    if (tex_corners_lookup(tex, out_c4)) return true;
    if (!ensure_unity_texture_api() || g_tex2d_get_pixel_2_mi == NULL || g_object_unbox == NULL) return false;
    typedef struct { float r, g, b, a; } unity_color_t;
    for (int32_t x = 0; x < 4; x++) {
        int32_t y = 0;
        void *args[2] = { &x, &y };
        void *exc = NULL;
        void *box = g_runtime_invoke(g_tex2d_get_pixel_2_mi, tex, args, &exc);
        if (exc != NULL || box == NULL) return false;
        const unity_color_t *c = (const unity_color_t *) g_object_unbox(box);
        uint32_t r = (uint32_t) lroundf(fminf(fmaxf(c->r, 0.0f), 1.0f) * 255.0f);
        uint32_t g = (uint32_t) lroundf(fminf(fmaxf(c->g, 0.0f), 1.0f) * 255.0f);
        uint32_t b = (uint32_t) lroundf(fminf(fmaxf(c->b, 0.0f), 1.0f) * 255.0f);
        uint32_t a = (uint32_t) lroundf(fminf(fmaxf(c->a, 0.0f), 1.0f) * 255.0f);
        out_c4[x] = (r & 0xFFU) | ((g & 0xFFU) << 8) | ((b & 0xFFU) << 16) | ((a & 0xFFU) << 24);
    }
    tex_corners_store(tex, out_c4);
    return true;
}

static bool color32_approx(uint32_t c, uint8_t tr, uint8_t tg, uint8_t tb, uint8_t ta, int tol) {
    int dr = (int) (c & 0xFFU) - (int) tr;
    int dg = (int) ((c >> 8) & 0xFFU) - (int) tg;
    int db = (int) ((c >> 16) & 0xFFU) - (int) tb;
    int da = (int) ((c >> 24) & 0xFFU) - (int) ta;
    return abs(dr) <= tol && abs(dg) <= tol && abs(db) <= tol && abs(da) <= tol;
}

// 1. Eliminate Unity Android single-threaded CPU ETC2 high-quality compression (~1.5-3s per team!)
static void proxy_texture2d_compress(void *self, uint8_t high_quality, void *mi) {
    if (self != NULL) {
        int32_t w = 0, h = 0;
        if (query_tex_dims_fmt(self, &w, &h, NULL) && w > 0 && h > 0) {
            if (w <= 2048 && h <= 2048) {
                atomic_fetch_add(&g_stat_compress_skipped, 1);
                return;
            }
            // Oversized >2K textures (e.g. 4096^2): downgrade to fast ETC2 instead of slow highQuality=true
            high_quality = 0;
        }
    }
    g_tex2d_compress_orig(self, high_quality, mi);
}

// 2. Eliminate 16-64MB managed Color32[] allocation in AssignCorrectMaterials (only reads pixels[0..3])
static void *proxy_texture2d_get_pixels32(void *self, void *mi) {
    if (atomic_load(&g_in_assign_materials) && self != NULL &&
        ensure_unity_texture_api() && g_color32_klass != NULL && g_array_new != NULL) {
        uint32_t c4[4];
        if (read_tex_corners_4px(self, c4)) {
            void *arr = g_array_new(g_color32_klass, 4);
            if (arr != NULL) {
                memcpy((uint8_t *) arr + IL2CPP_ARRAY_DATA_OFF, c4, 16);
                atomic_fetch_add(&g_stat_fast_pixels32, 1);
                return arr;
            }
        }
    }
    return g_tex2d_get_pixels32_orig(self, mi);
}

static void write_color32_pair_to_team_colors(void *custom_livery_setter, uint32_t c1, uint32_t c2) {
    if (custom_livery_setter == NULL) return;
    void *team_colors = *(void **) ((uint8_t *) custom_livery_setter + 0x58);
    if (team_colors == NULL) return;
    uint32_t len = *(const uint32_t *) ((const uint8_t *) team_colors + 0x18);
    if (len < 2) return;
    float *dst = (float *) ((uint8_t *) team_colors + IL2CPP_ARRAY_DATA_OFF);
    uint32_t pair[2] = { c1, c2 };
    for (int k = 0; k < 2; k++) {
        uint32_t px = pair[k];
        dst[k * 4 + 0] = (float) (px & 0xFFU) / 255.0f;
        dst[k * 4 + 1] = (float) ((px >> 8) & 0xFFU) / 255.0f;
        dst[k * 4 + 2] = (float) ((px >> 16) & 0xFFU) / 255.0f;
        dst[k * 4 + 3] = (float) ((px >> 24) & 0xFFU) / 255.0f;
    }
}

// 3. Eliminate 16-64MB managed Color32[] allocation in Garage customLiverySetter.CheckCustomTeamColors
//    and enforce official F1 team colors for real-livery slots (taking priority over 4px texture tags).
static void proxy_check_custom_team_colors(void *self, void *tex, void *mi) {
    if (self == NULL || tex == NULL) return;

    // Resolve teamId via customLiverySetter.carDefinition(+0x20).teamReference(+0x30).teamId(+0x18)
    void *car_def = *(void **) ((uint8_t *) self + 0x20);
    if (car_def != NULL) {
        void *team_ref = *(void **) ((uint8_t *) car_def + 0x30);
        if (team_ref != NULL) {
            int32_t team_id = *(const int32_t *) ((const uint8_t *) team_ref + 0x18);
            livery_slot_t slot;
            char media_dir[512];
            if (find_slot_state(SLOT_KIND_LIVERY, team_id, &slot, media_dir, sizeof(media_dir)) == SLOT_MODE_CUSTOM &&
                slot.has_team_colors &&
                slot_blob_is_readable(SLOT_KIND_LIVERY, media_dir, &slot)) {
                write_color32_pair_to_team_colors(self, slot.primary_rgba, slot.secondary_rgba);
                return;
            }
        }
    }

    uint32_t c4[4];
    if (read_tex_corners_4px(tex, c4)) {
        // Exact mirror of customLiverySetter.CheckCustomTeamColors (0x18EB1E8):
        // if IsApproximately(px[0], White, 2) && IsApproximately(px[3], Black, 2) -> teamColors[0..1] = px[1..2]
        if (color32_approx(c4[0], 255, 255, 255, 255, 2) &&
            color32_approx(c4[3], 0, 0, 0, 255, 2)) {
            write_color32_pair_to_team_colors(self, c4[1], c4[2]);
        }
        return;
    }
    g_cls_check_colors_orig(self, tex, mi);
}

// 4. Wrap AssignCorrectMaterials: enable batch parallel prefetch + zero-copy GetPixels32 + timing log
static void proxy_smm_assign_correct_materials(void *self, void *mi) {
    int64_t t0 = monotonic_ms();
    atomic_store(&g_stat_compress_skipped, 0);
    atomic_store(&g_stat_fast_pixels32, 0);
    atomic_store(&g_stat_fast_resize, 0);
    atomic_store(&g_stat_fast_tga, 0);
    atomic_store(&g_stat_cache_hits, 0);
    atomic_store(&g_stat_gpu_pool_hits, 0);

    prefetch_race_batch(false /*helmets already loaded by carModifier.Awake*/);
    atomic_store(&g_in_assign_materials, true);
    g_smm_assign_orig(self, mi);
    atomic_store(&g_in_assign_materials, false);
    atomic_store(&g_race_batch_mode, false);
    atomic_store(&g_race_is_grand_festival, false);

    int64_t elapsed = monotonic_ms() - t0;
    NLOGI("livery: AssignCorrectMaterials done in %" PRId64 "ms (gpu_hits=%d dec_hits=%d compress_skip=%d fast_px32=%d fast_resize=%d fast_tga=%d pool=%d)",
          elapsed,
          atomic_load(&g_stat_gpu_pool_hits),
          atomic_load(&g_stat_cache_hits),
          atomic_load(&g_stat_compress_skipped),
          atomic_load(&g_stat_fast_pixels32),
          atomic_load(&g_stat_fast_resize),
          atomic_load(&g_stat_fast_tga),
          atomic_load(&g_gpu_pool_count));
}

// 5. Eliminate GPU-CPU ReadPixels pipeline stall in sharedMaterialsManager.ResizeTexture:
//    - If src is already in our destroy-protected GPU pool and <= (w, h): return src directly (0.001ms)!
//      Caller's subsequent Object.Destroy(src) is safely suppressed by proxy_object_destroy_1.
//    - Otherwise fall back to GPU CopyTexture or original ResizeTexture.
static void *proxy_smm_resize_texture(void *self, void *src, int32_t w, int32_t h, void *mi) {
    if (src != NULL && ensure_unity_texture_api()) {
        int32_t sw = 0, sh = 0, sfmt = -1;
        if (query_tex_dims_fmt(src, &sw, &sh, &sfmt) && w > 0 && h > 0) {
            if (gpu_pool_contains(src) && sw <= w && sh <= h) {
                atomic_fetch_add(&g_stat_fast_resize, 1);
                return src;
            }
            if (sfmt == 4 && g_tex2d_ctor_fmt_mi != NULL && g_tex2d_apply_2_mi != NULL &&
                (g_graphics_copy_tex_2_mi != NULL || g_graphics_copy_tex_6_mi != NULL)) {
                int32_t mip_shift = -1;
                if (sw == w && sh == h) mip_shift = 0;
                else if (sw == w * 2 && sh == h * 2) mip_shift = 1;
                else if (sw == w * 4 && sh == h * 4) mip_shift = 2;

                if (mip_shift == 0 && g_graphics_copy_tex_2_mi != NULL) {
                    void *dst = g_object_new(g_tex2d_klass);
                    if (dst != NULL) {
                        int32_t fmt = 4;
                        uint8_t mip = 1;
                        void *ctor_args[4] = { &w, &h, &fmt, &mip };
                        void *exc = NULL;
                        g_runtime_invoke(g_tex2d_ctor_fmt_mi, dst, ctor_args, &exc);
                        if (exc == NULL) {
                            uint8_t upd_mips = 0, non_read = 1;
                            void *apply_args[2] = { &upd_mips, &non_read };
                            g_runtime_invoke(g_tex2d_apply_2_mi, dst, apply_args, &exc);
                            if (exc == NULL) {
                                void *copy_args[2] = { src, dst };
                                g_runtime_invoke(g_graphics_copy_tex_2_mi, NULL, copy_args, &exc);
                                if (exc == NULL) {
                                    atomic_fetch_add(&g_stat_fast_resize, 1);
                                    return dst;
                                }
                            }
                        }
                    }
                } else if (mip_shift > 0 && g_graphics_copy_tex_6_mi != NULL) {
                    void *dst = g_object_new(g_tex2d_klass);
                    if (dst != NULL) {
                        int32_t fmt = 4;
                        uint8_t mip = 1;
                        void *ctor_args[4] = { &w, &h, &fmt, &mip };
                        void *exc = NULL;
                        g_runtime_invoke(g_tex2d_ctor_fmt_mi, dst, ctor_args, &exc);
                        if (exc == NULL) {
                            uint8_t upd_mips = 0, non_read = 1;
                            void *apply_args[2] = { &upd_mips, &non_read };
                            g_runtime_invoke(g_tex2d_apply_2_mi, dst, apply_args, &exc);
                            if (exc == NULL) {
                                bool ok = true;
                                int32_t cw = w, ch = h, dm = 0;
                                int32_t elem = 0;
                                for (;;) {
                                    int32_t sm = dm + mip_shift;
                                    void *cargs[6] = { src, &elem, &sm, dst, &elem, &dm };
                                    g_runtime_invoke(g_graphics_copy_tex_6_mi, NULL, cargs, &exc);
                                    if (exc != NULL) { ok = false; break; }
                                    if (cw <= 1 && ch <= 1) break;
                                    cw = (cw > 1) ? (cw >> 1) : 1;
                                    ch = (ch > 1) ? (ch >> 1) : 1;
                                    dm++;
                                }
                                if (ok) {
                                    atomic_fetch_add(&g_stat_fast_resize, 1);
                                    return dst;
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    return g_smm_resize_orig(self, src, w, h, mi);
}

// 6. Accelerate game-native TGA custom liveries/suits/helmets (~50-100x faster + GPU pool reuse!)
static void *proxy_gv_load_tga_path(void *path_str, void *mi) {
    char path[640];
    if (il2cpp_string_to_utf8(path_str, path, sizeof(path)) &&
        ensure_unity_texture_api() &&
        g_tex2d_ctor_fmt_mi != NULL && g_tex2d_load_raw_ptr_mi != NULL && g_tex2d_apply_2_mi != NULL) {
        struct stat st_tga;
        if (stat(path, &st_tga) == 0 && S_ISREG(st_tga.st_mode) && st_tga.st_size > 0) {
            void *pooled = gpu_pool_lookup_on_unity_main(path, &st_tga);
            if (pooled != NULL) {
                atomic_fetch_add(&g_stat_fast_tga, 1);
                return pooled;
            }
        }
        uint8_t *rgba = NULL;
        size_t rgba_len = 0;
        uint32_t w = 0, h = 0;
        uint32_t corners[4] = {0, 0, 0, 0};
        bool owned = false;
        if (acquire_decoded_rgba(path, true /*is_raw*/, true /*is_tga*/, 0U, true,
                                 &rgba, &rgba_len, &w, &h, corners, &owned) && rgba != NULL) {
            void *tex = upload_rgba_to_texture2d(rgba, rgba_len, w, h, corners, false /*defer_apply*/, true /*non_readable*/);
            if (owned) free(rgba);
            if (tex != NULL) {
                if (stat(path, &st_tga) == 0) {
                    gpu_pool_store_on_unity_main(tex, path, &st_tga, true, true, -1, w, h, corners);
                }
                atomic_fetch_add(&g_stat_fast_tga, 1);
                return tex;
            }
        }
    }
    return g_gv_load_tga_orig(path_str, mi);
}

// 7. Protect pooled GPU Texture2D instances from transient Unity Destroy() calls (team switch / scene unload)
static void proxy_object_destroy_1(void *obj, void *mi) {
    if (gpu_pool_contains(obj)) {
        return;
    }
    tex_corners_invalidate(obj);
    g_obj_destroy_1_orig(obj, mi);
}

// 8. Suppress redundant Apply(true, true) on already-uploaded non-readable textures (pooled or overflowed)
//    so Unity never throws UnityException("Texture is not readable") mid-AssignCorrectMaterials.
static void proxy_tex2d_apply_2(void *self, uint8_t upd_mips, uint8_t non_read, void *mi) {
    if (gpu_pool_contains(self) || tex_is_uploaded_non_readable(self)) {
        return;
    }
    g_tex2d_apply_2_orig(self, upd_mips, non_read, mi);
}

static uint8_t proxy_player_prefs_has_key(void *key_str, void *mi) {
    int m = match_player_prefs_slot(key_str);
    if (m == 1) return 1;
    if (m == 2) return 0;
    return g_pp_has_key_orig(key_str, mi);
}

static int32_t proxy_player_prefs_get_int1(void *key_str, void *mi) {
    int m = match_player_prefs_slot(key_str);
    if (m == 1) return 2;
    if (m == 2) return 0;
    return g_pp_get_int1_orig(key_str, mi);
}

static int32_t proxy_player_prefs_get_int2(void *key_str, int32_t def_val, void *mi) {
    int m = match_player_prefs_slot(key_str);
    if (m == 1) return 2;
    if (m == 2) return def_val;
    return g_pp_get_int2_orig(key_str, def_val, mi);
}

static void proxy_set_team_colors(int32_t team_id, uint32_t color1, uint32_t color2, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    if (find_slot_state(SLOT_KIND_LIVERY, team_id, &slot, media_dir, sizeof(media_dir)) == SLOT_MODE_CUSTOM &&
        slot.has_team_colors &&
        slot_blob_is_readable(SLOT_KIND_LIVERY, media_dir, &slot)) {
        color1 = slot.primary_rgba;
        color2 = slot.secondary_rgba;
    }
    g_set_team_colors_orig(team_id, color1, color2, mi);
}

static bool is_matching_family_first_pair(void *fn_str, void *ln_str) {
    if (fn_str == NULL || ln_str == NULL) return false;
    char fn[64], ln[64];
    if (!il2cpp_string_to_utf8(fn_str, fn, sizeof(fn)) ||
        !il2cpp_string_to_utf8(ln_str, ln, sizeof(ln))) {
        return false;
    }
    bool match = false;
    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < MAX_DRIVERS; i++) {
        const livery_slot_t *s = (g_trial_tbl.helmet[i].mode != SLOT_MODE_NONE)
            ? &g_trial_tbl.helmet[i] : &g_equip_tbl.helmet[i];
        if (s->mode == SLOT_MODE_CUSTOM && s->has_driver_meta && s->driver_family_first) {
            if (strcmp(s->driver_first, fn) == 0 && strcmp(s->driver_last, ln) == 0) {
                match = true;
                break;
            }
        }
    }
    pthread_mutex_unlock(&g_lock);
    return match;
}

static bool has_matching_family_first_driver(void *rdd) {
    if (rdd == NULL) return false;
    return is_matching_family_first_pair(read_obj_field(rdd, 0x10), read_obj_field(rdd, 0x18));
}

static void proxy_cars_menu_change_car(void *self, int32_t direction, void *mi) {
    g_family_first_swap_depth++;
    g_cars_menu_change_car_orig(self, direction, mi);
    g_family_first_swap_depth--;
}

static void proxy_cars_menu_refresh_name(void *self, void *mi) {
    g_family_first_swap_depth++;
    g_cars_menu_refresh_name_orig(self, mi);
    g_family_first_swap_depth--;
}

// CarsMenuHandler.ChangeCar / RefreshCarName passes swapped driver.lastName (e.g. "Guanyu")
// into ShowTheDriversInSelection(drvOne, drvTwo); map it back to family surname (e.g. "Zhou").
static void *remap_family_first_selection_label(void *il2cpp_str) {
    if (il2cpp_str == NULL || !ensure_il2cpp_exports() || g_string_new == NULL) return il2cpp_str;
    char cur[64];
    if (!il2cpp_string_to_utf8(il2cpp_str, cur, sizeof(cur))) return il2cpp_str;
    char replacement[64] = {0};
    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < MAX_DRIVERS; i++) {
        const livery_slot_t *s = (g_trial_tbl.helmet[i].mode != SLOT_MODE_NONE)
            ? &g_trial_tbl.helmet[i] : &g_equip_tbl.helmet[i];
        if (s->mode == SLOT_MODE_CUSTOM && s->has_driver_meta && s->driver_family_first &&
            s->driver_first[0] != '\0' && s->driver_last[0] != '\0' &&
            strcmp(s->driver_first, cur) == 0) {
            snprintf(replacement, sizeof(replacement), "%s", s->driver_last);
            break;
        }
    }
    pthread_mutex_unlock(&g_lock);
    if (replacement[0] != '\0') {
        void *s = g_string_new(replacement);
        if (s != NULL) return s;
    }
    return il2cpp_str;
}

static void proxy_cars_menu_show_drivers(void *self, void *drv_one, void *drv_two, void *mi) {
    drv_one = remap_family_first_selection_label(drv_one);
    drv_two = remap_family_first_selection_label(drv_two);
    g_cars_menu_show_drivers_orig(self, drv_one, drv_two, mi);
}

static void proxy_prerun_retrieve_names(void *self, void *mi) {
    g_family_first_swap_depth++;
    g_prerun_retrieve_names_orig(self, mi);
    g_family_first_swap_depth--;
}

static void proxy_driver_face_init(void *self, void *podium_driver, int32_t driver_id, int32_t final_pos, void *mi) {
    g_family_first_swap_depth++;
    g_driver_face_init_orig(self, podium_driver, driver_id, final_pos, mi);
    g_family_first_swap_depth--;
    apply_podium_name_font_style(self, driver_id, final_pos);
}

static void proxy_face_editor_suit_start(void *self, void *mi) {
    g_family_first_swap_depth++;
    g_face_editor_suit_start_orig(self, mi);
    g_family_first_swap_depth--;
}

static void proxy_local_mp_select_driver(void *self, int32_t driver_index, void *mi) {
    g_family_first_swap_depth++;
    g_local_mp_select_driver_orig(self, driver_index, mi);
    g_family_first_swap_depth--;
}

// StandingsManager.PopulateStandings is the single UI entry point for all 5 standings/results screens
// (raceResults=0, qualiResults=1, driversStandings=2, exhibitionResults=4). Temporarily swap
// StandingEntry.firstName (+0x20) / lastName (+0x28) for family-first drivers, then restore for idempotency.
static void proxy_standings_populate(void *self, int32_t standing_type, void *standing_entries,
                                     void *back_action, void *next_action, void *session_name,
                                     void *mi) {
    typedef struct {
        void *entry;
        void *orig_first;
        void *orig_last;
    } swapped_entry_t;

    swapped_entry_t swapped[64];
    size_t swapped_cnt = 0;

    if (standing_entries != NULL &&
        (standing_type == 0 || standing_type == 1 || standing_type == 2 || standing_type == 4) &&
        ensure_il2cpp_exports() && g_array_length != NULL) {
        uintptr_t len = g_array_length(standing_entries);
        if (len > 0 && len <= 256) {
            void **items = (void **) ((uint8_t *) standing_entries + IL2CPP_ARRAY_DATA_OFF);
            for (uintptr_t i = 0; i < len && swapped_cnt < 64; i++) {
                void *entry = items[i];
                if (entry == NULL) continue;
                void *fn = read_obj_field(entry, 0x20);
                void *ln = read_obj_field(entry, 0x28);
                if (is_matching_family_first_pair(fn, ln)) {
                    write_obj_field(entry, 0x20, ln);
                    write_obj_field(entry, 0x28, fn);
                    swapped[swapped_cnt].entry = entry;
                    swapped[swapped_cnt].orig_first = fn;
                    swapped[swapped_cnt].orig_last = ln;
                    swapped_cnt++;
                }
            }
        }
    }

    g_standings_populate_orig(self, standing_type, standing_entries, back_action, next_action, session_name, mi);

    for (size_t i = 0; i < swapped_cnt; i++) {
        write_obj_field(swapped[i].entry, 0x20, swapped[i].orig_first);
        write_obj_field(swapped[i].entry, 0x28, swapped[i].orig_last);
    }

    if (standing_type == 0 || standing_type == 1 || standing_type == 2 || standing_type == 4) {
        apply_standings_name_font_styles(self, standing_type);
    }
}

static void proxy_name_displayer_show(void *self, void *driver_def, uint8_t left, void *mi) {
    if (driver_def != NULL && has_matching_family_first_driver(driver_def)) {
        void *orig_first = *(void **) ((uint8_t *) driver_def + 0x10);
        void *orig_last  = *(void **) ((uint8_t *) driver_def + 0x18);
        write_obj_field(driver_def, 0x10, orig_last);
        write_obj_field(driver_def, 0x18, orig_first);
        g_name_displayer_show_orig(self, driver_def, left, mi);
        write_obj_field(driver_def, 0x10, orig_first);
        write_obj_field(driver_def, 0x18, orig_last);
        return;
    }
    g_name_displayer_show_orig(self, driver_def, left, mi);
}

static void proxy_export_livery(void *self, void *mi) {
    if (atomic_load(&g_any_custom_injected) || has_any_protected_slot()) {
        NLOGW("livery: blocked native ExportLivery while custom/trial livery active");
        return;
    }
    g_export_livery_orig(self, mi);
}

// ═══════════════════════════════════════════════════════════════════════════
// Live Scene Object Refresh on UnityMain
// ═══════════════════════════════════════════════════════════════════════════

typedef struct {
    float x;
    float y;
    float z;
} il2cpp_vec3_t;

typedef struct {
    void         *car_mod;
    uint32_t      orig_mesh_gch;
    uint32_t      orig_mat_gch;
    il2cpp_vec3_t orig_euler;
    bool          valid;
} car_helmet_cache_entry_t;

static car_helmet_cache_entry_t g_car_helmet_cache[MAX_CACHED_CARS];

static struct {
    bool     attempted;
    bool     ready;
    void    *type_cls;
    void    *string_cls;
    void    *obj_cls;
    void    *go_cls;
    void    *comp_cls;
    void    *tr_cls;
    void    *ren_cls;
    void    *mf_cls;
    void    *mat_cls;
    void    *mesh_cls;
    void    *res_cls;

    void    *custom_livery_cls;
    void    *drivers_updater_cls;
    void    *enable_car_cls;
    void    *driver_app_cls;
    void    *smm_cls;
    void    *rlc_cls;
    void    *set_helmet_cls;
    void    *car_mod_cls;
    void    *global_vars_cls;
    void    *champ_data_cls;
    void    *save_load_cls;
    void    *game_db_cls;
    void    *cars_menu_cls;
    void    *tmp_text_cls;
    void    *standing_ui_entry_cls;
    void    *standings_mgr_cls;
    void    *driver_face_mgr_cls;

    void    *obj_find_objects_mi;
    void    *obj_destroy_mi;
    void    *obj_op_implicit_mi;
    void    *go_set_active_mi;
    void    *go_active_hier_mi;
    void    *go_get_component_mi;
    void    *comp_get_go_mi;
    void    *comp_get_tr_mi;
    void    *comp_get_in_parent_mi;
    void    *tr_get_euler_mi;
    void    *tr_set_euler_mi;
    void    *tr_get_child_count_mi;
    void    *tr_get_child_mi;
    void    *tmp_get_font_style_mi;
    void    *tmp_set_font_style_mi;
    void    *tmp_get_text_mi;
    void    *ren_get_shared_mat_mi;
    void    *ren_set_shared_mat_mi;
    void    *ren_get_mat_mi;
    void    *ren_set_mat_mi;
    void    *mf_get_shared_mesh_mi;
    void    *mf_set_shared_mesh_mi;
    void    *mat_set_texture_mi;
    void    *res_load_mi;

    void    *cls_set_livery_mi;
    void    *du_update_mats_mi;
    void    *ec_init_mats_mi;
    void    *da_init_mats_mi;
    void    *smm_assign_mats_mi;
    void    *sch_set_proper_mi;
    void    *slm_load_helmet_mi;
    void    *gd_get_team_by_id_mi;
    void    *cmh_refresh_name_mi;

    void    *list_cls_cached;
    void    *list_get_count_mi;
    void    *list_get_item_mi;
    void    *list_clear_mi;

    int32_t  off_cls_car_def;
    int32_t  off_du_current_team;
    int32_t  off_du_drivers_bodies;
    int32_t  off_ec_driver_num;
    int32_t  off_ec_helmets;
    int32_t  off_ec_custom_suit;
    int32_t  off_ec_custom_helmet;
    int32_t  off_da_custom_suit;
    int32_t  off_da_custom_helmet;
    int32_t  off_smm_custom_suits;
    int32_t  off_smm_custom_liveries;
    int32_t  off_rlc_livery_parts;
    int32_t  off_rlc_driver_parts;
    int32_t  off_sch_std_helmet;
    int32_t  off_sch_cust_helmet;
    int32_t  off_sch_switch_helmet;
    int32_t  off_sch_cust_tex;
    int32_t  off_cm_safety_car;
    int32_t  off_cm_car_number;
    int32_t  off_cm_playercar;
    int32_t  off_cm_helmet_go;
    int32_t  off_cm_cust_tex;
    int32_t  off_cm_switch_helmet;
    int32_t  off_cd_current_driver;
    int32_t  off_sue_first_txt;
    int32_t  off_sue_last_txt;
    int32_t  off_sm_scroll_content;
    int32_t  off_dfm_first_names;
    int32_t  off_dfm_last_names;

    void    *fld_gv_race_mode;
    void    *fld_gv_current_driver;
    void    *fld_gv_champ_data;
    void    *fld_gd_instance;

    uint32_t str_main_tex1_gch;
    uint32_t str_bump_map1_gch;
    uint32_t str_custom_mesh_gch;
    uint32_t str_custom_mat_gch;
    uint32_t type_ren_gch;
    uint32_t type_mf_gch;
    uint32_t type_mat_gch;
    uint32_t type_mesh_gch;
    uint32_t type_cm_gch;
    uint32_t type_cls_gch;
    uint32_t type_du_gch;
    uint32_t type_ec_gch;
    uint32_t type_da_gch;
    uint32_t type_smm_gch;
    uint32_t type_rlc_gch;
    uint32_t type_sch_gch;
    uint32_t type_cmh_gch;
    uint32_t type_sue_gch;
} g_u = { .off_cls_car_def = -1, .off_du_current_team = -1, .off_du_drivers_bodies = -1,
          .off_ec_driver_num = -1, .off_ec_helmets = -1, .off_ec_custom_suit = -1, .off_ec_custom_helmet = -1,
          .off_da_custom_suit = -1, .off_da_custom_helmet = -1,
          .off_smm_custom_suits = -1, .off_smm_custom_liveries = -1,
          .off_rlc_livery_parts = -1, .off_rlc_driver_parts = -1,
          .off_sch_std_helmet = -1, .off_sch_cust_helmet = -1, .off_sch_switch_helmet = -1, .off_sch_cust_tex = -1,
          .off_cm_safety_car = -1, .off_cm_car_number = -1, .off_cm_playercar = -1,
          .off_cm_helmet_go = -1, .off_cm_cust_tex = -1, .off_cm_switch_helmet = -1,
          .off_cd_current_driver = -1, .off_sue_first_txt = -1, .off_sue_last_txt = -1,
          .off_sm_scroll_content = -1, .off_dfm_first_names = -1, .off_dfm_last_names = -1 };

static void *find_method_exact(void *klass, const char *name, int argc,
                               void *param0_cls, void *param1_cls) {
    if (klass == NULL || g_class_get_methods == NULL || g_method_get_name == NULL ||
        g_method_get_param_count == NULL) {
        return NULL;
    }
    void *iter = NULL;
    void *m = NULL;
    while ((m = g_class_get_methods(klass, &iter)) != NULL) {
        const char *mname = g_method_get_name(m);
        if (mname == NULL || strcmp(mname, name) != 0) continue;
        if ((int) g_method_get_param_count(m) != argc) continue;
        if (param0_cls != NULL) {
            if (g_method_get_param == NULL || g_type_equals == NULL || g_class_get_type == NULL) continue;
            const void *t0 = g_method_get_param(m, 0);
            const void *e0 = g_class_get_type(param0_cls);
            if (t0 == NULL || e0 == NULL || !g_type_equals(t0, e0)) continue;
        }
        if (param1_cls != NULL) {
            if (g_method_get_param == NULL || g_type_equals == NULL || g_class_get_type == NULL) continue;
            const void *t1 = g_method_get_param(m, 1);
            const void *e1 = g_class_get_type(param1_cls);
            if (t1 == NULL || e1 == NULL || !g_type_equals(t1, e1)) continue;
        }
        return m;
    }
    return NULL;
}

static int32_t find_field_offset(void *klass, const char *name) {
    if (klass == NULL || g_class_get_field == NULL || g_field_get_offset == NULL) return -1;
    void *fld = g_class_get_field(klass, name);
    if (fld == NULL) return -1;
    return (int32_t) g_field_get_offset(fld);
}

static uint32_t pin_string_literal(const char *s) {
    if (s == NULL || g_string_new == NULL || g_gchandle_new == NULL) return 0;
    void *str = g_string_new(s);
    if (str == NULL) return 0;
    return g_gchandle_new(str, 0);
}

static uint32_t pin_type_object(void *klass) {
    if (klass == NULL || g_class_get_type == NULL || g_type_get_object == NULL || g_gchandle_new == NULL) return 0;
    const void *t = g_class_get_type(klass);
    if (t == NULL) return 0;
    void *tobj = g_type_get_object(t);
    if (tobj == NULL) return 0;
    return g_gchandle_new(tobj, 0);
}

static void *get_pinned(uint32_t gch) {
    if (gch == 0 || g_gchandle_get_target == NULL) return NULL;
    return g_gchandle_get_target(gch);
}

static bool invoke_checked(const char *tag, void *mi, void *obj, void **args, void **out_ret) {
    if (mi == NULL || g_runtime_invoke == NULL) return false;
    void *exc = NULL;
    void *ret = g_runtime_invoke(mi, obj, args, &exc);
    if (exc != NULL) {
        NLOGW("livery: %s threw managed exception", tag);
        return false;
    }
    if (out_ret != NULL) *out_ret = ret;
    return true;
}

static bool ensure_unity_scene_api(void) {
    if (g_u.ready) return true;
    if (g_u.attempted) return false;
    if (!ensure_il2cpp_exports()) return false;
    if (!g_class_get_type || !g_type_get_object || !g_type_equals || !g_object_get_class ||
        !g_object_unbox || !g_array_length || !g_class_get_field || !g_field_get_offset ||
        !g_field_static_get || !g_gchandle_new || !g_gchandle_get_target || !g_gchandle_free) {
        g_u.attempted = true;
        NLOGW("livery: missing required il2cpp scene refresh exports");
        return false;
    }

    void *corlib = g_get_corlib ? g_get_corlib() : NULL;
    if (corlib != NULL) {
        g_u.type_cls   = g_class_from_name(corlib, "System", "Type");
        g_u.string_cls = g_class_from_name(corlib, "System", "String");
    }

    void *domain = g_domain_get();
    if (domain == NULL) return false;
    size_t count = 0;
    const void **assemblies = g_domain_get_assemblies(domain, &count);
    if (assemblies == NULL || count == 0) return false;

    for (size_t i = 0; i < count; i++) {
        void *img = g_assembly_get_image(assemblies[i]);
        if (img == NULL) continue;
        if (!g_u.type_cls)          g_u.type_cls          = g_class_from_name(img, "System", "Type");
        if (!g_u.string_cls)        g_u.string_cls        = g_class_from_name(img, "System", "String");
        if (!g_u.obj_cls)           g_u.obj_cls           = g_class_from_name(img, "UnityEngine", "Object");
        if (!g_u.go_cls)            g_u.go_cls            = g_class_from_name(img, "UnityEngine", "GameObject");
        if (!g_u.comp_cls)          g_u.comp_cls          = g_class_from_name(img, "UnityEngine", "Component");
        if (!g_u.tr_cls)            g_u.tr_cls            = g_class_from_name(img, "UnityEngine", "Transform");
        if (!g_u.ren_cls)           g_u.ren_cls           = g_class_from_name(img, "UnityEngine", "Renderer");
        if (!g_u.mf_cls)            g_u.mf_cls            = g_class_from_name(img, "UnityEngine", "MeshFilter");
        if (!g_u.mat_cls)           g_u.mat_cls           = g_class_from_name(img, "UnityEngine", "Material");
        if (!g_u.mesh_cls)          g_u.mesh_cls          = g_class_from_name(img, "UnityEngine", "Mesh");
        if (!g_u.res_cls)           g_u.res_cls           = g_class_from_name(img, "UnityEngine", "Resources");
        if (!g_u.custom_livery_cls) g_u.custom_livery_cls = g_class_from_name(img, "", "customLiverySetter");
        if (!g_u.drivers_updater_cls) g_u.drivers_updater_cls = g_class_from_name(img, "", "DriversUpdater");
        if (!g_u.enable_car_cls)    g_u.enable_car_cls    = g_class_from_name(img, "", "EnableCar");
        if (!g_u.driver_app_cls)    g_u.driver_app_cls    = g_class_from_name(img, "", "DriverAppearance");
        if (!g_u.smm_cls) {
            g_u.smm_cls = g_class_from_name(img, "IRDS.UI", "sharedMaterialsManager");
            if (!g_u.smm_cls) g_u.smm_cls = g_class_from_name(img, "", "sharedMaterialsManager");
        }
        if (!g_u.rlc_cls)           g_u.rlc_cls           = g_class_from_name(img, "", "raceLiveryCustomizer");
        if (!g_u.set_helmet_cls)    g_u.set_helmet_cls    = g_class_from_name(img, "", "SetCustomHelmet");
        if (!g_u.car_mod_cls)       g_u.car_mod_cls       = g_class_from_name(img, "", "carModifier");
        if (!g_u.global_vars_cls)   g_u.global_vars_cls   = g_class_from_name(img, "", "GlobalVariables");
        if (!g_u.champ_data_cls)    g_u.champ_data_cls    = g_class_from_name(img, "", "ChampionshipData");
        if (!g_u.save_load_cls)     g_u.save_load_cls     = g_class_from_name(img, "", "SaveLoadManager");
        if (!g_u.game_db_cls)       g_u.game_db_cls       = g_class_from_name(img, "", "GameDatabase");
        if (!g_u.cars_menu_cls)     g_u.cars_menu_cls     = g_class_from_name(img, "", "CarsMenuHandler");
        if (!g_u.tmp_text_cls)      g_u.tmp_text_cls      = g_class_from_name(img, "TMPro", "TMP_Text");
        if (!g_u.standing_ui_entry_cls) g_u.standing_ui_entry_cls = g_class_from_name(img, "", "StandingUIEntry");
        if (!g_u.standings_mgr_cls) g_u.standings_mgr_cls = g_class_from_name(img, "", "StandingsManager");
        if (!g_u.driver_face_mgr_cls) g_u.driver_face_mgr_cls = g_class_from_name(img, "", "DriverFaceCustomizationManager");
    }

    if (!g_u.type_cls || !g_u.string_cls || !g_u.obj_cls || !g_u.go_cls || !g_u.comp_cls ||
        !g_u.tr_cls || !g_u.ren_cls || !g_u.mf_cls || !g_u.mat_cls || !g_u.mesh_cls || !g_u.res_cls) {
        g_u.attempted = true;
        NLOGW("livery: Unity core classes resolve failed");
        return false;
    }

    g_u.obj_find_objects_mi   = find_method_exact(g_u.obj_cls, "FindObjectsOfType", 2, g_u.type_cls, NULL);
    g_u.obj_destroy_mi        = find_method_exact(g_u.obj_cls, "Destroy", 1, g_u.obj_cls, NULL);
    g_u.obj_op_implicit_mi    = find_method_exact(g_u.obj_cls, "op_Implicit", 1, g_u.obj_cls, NULL);
    g_u.go_set_active_mi      = find_method_exact(g_u.go_cls, "SetActive", 1, NULL, NULL);
    g_u.go_active_hier_mi     = find_method_exact(g_u.go_cls, "get_activeInHierarchy", 0, NULL, NULL);
    g_u.go_get_component_mi   = find_method_exact(g_u.go_cls, "GetComponent", 1, g_u.type_cls, NULL);
    g_u.comp_get_go_mi        = find_method_exact(g_u.comp_cls, "get_gameObject", 0, NULL, NULL);
    g_u.comp_get_tr_mi        = find_method_exact(g_u.comp_cls, "get_transform", 0, NULL, NULL);
    g_u.comp_get_in_parent_mi = find_method_exact(g_u.comp_cls, "GetComponentInParent", 2, g_u.type_cls, NULL);
    g_u.tr_get_euler_mi       = find_method_exact(g_u.tr_cls, "get_localEulerAngles", 0, NULL, NULL);
    g_u.tr_set_euler_mi       = find_method_exact(g_u.tr_cls, "set_localEulerAngles", 1, NULL, NULL);
    g_u.tr_get_child_count_mi = find_method_exact(g_u.tr_cls, "get_childCount", 0, NULL, NULL);
    g_u.tr_get_child_mi       = find_method_exact(g_u.tr_cls, "GetChild", 1, NULL, NULL);
    g_u.ren_get_shared_mat_mi = find_method_exact(g_u.ren_cls, "get_sharedMaterial", 0, NULL, NULL);
    g_u.ren_set_shared_mat_mi = find_method_exact(g_u.ren_cls, "set_sharedMaterial", 1, g_u.mat_cls, NULL);
    g_u.ren_get_mat_mi        = find_method_exact(g_u.ren_cls, "get_material", 0, NULL, NULL);
    g_u.ren_set_mat_mi        = find_method_exact(g_u.ren_cls, "set_material", 1, g_u.mat_cls, NULL);
    g_u.mf_get_shared_mesh_mi = find_method_exact(g_u.mf_cls, "get_sharedMesh", 0, NULL, NULL);
    g_u.mf_set_shared_mesh_mi = find_method_exact(g_u.mf_cls, "set_sharedMesh", 1, g_u.mesh_cls, NULL);
    g_u.mat_set_texture_mi    = find_method_exact(g_u.mat_cls, "SetTexture", 2, g_u.string_cls, NULL);
    g_u.res_load_mi           = find_method_exact(g_u.res_cls, "Load", 2, g_u.string_cls, g_u.type_cls);

    if (g_u.custom_livery_cls) {
        g_u.cls_set_livery_mi = find_method_exact(g_u.custom_livery_cls, "SetLivery", 0, NULL, NULL);
        g_u.off_cls_car_def   = find_field_offset(g_u.custom_livery_cls, "carDefinition");
    }
    if (g_u.drivers_updater_cls) {
        g_u.du_update_mats_mi     = find_method_exact(g_u.drivers_updater_cls, "UpdateDriversMaterials", 1, NULL, NULL);
        g_u.off_du_current_team   = find_field_offset(g_u.drivers_updater_cls, "currentTeam");
        g_u.off_du_drivers_bodies = find_field_offset(g_u.drivers_updater_cls, "driversBodies");
    }
    if (g_u.enable_car_cls) {
        g_u.ec_init_mats_mi      = find_method_exact(g_u.enable_car_cls, "InitializeDriverMaterials", 0, NULL, NULL);
        g_u.off_ec_driver_num    = find_field_offset(g_u.enable_car_cls, "driverNumber");
        g_u.off_ec_helmets       = find_field_offset(g_u.enable_car_cls, "driverHelmets");
        g_u.off_ec_custom_suit   = find_field_offset(g_u.enable_car_cls, "customSuitTexture");
        g_u.off_ec_custom_helmet = find_field_offset(g_u.enable_car_cls, "customHelmetTexture");
    }
    if (g_u.driver_app_cls) {
        g_u.da_init_mats_mi      = find_method_exact(g_u.driver_app_cls, "InitializeDriverMaterials", 0, NULL, NULL);
        g_u.off_da_custom_suit   = find_field_offset(g_u.driver_app_cls, "customSuitTexture");
        g_u.off_da_custom_helmet = find_field_offset(g_u.driver_app_cls, "customHelmetTexture");
    }
    if (g_u.smm_cls) {
        g_u.smm_assign_mats_mi      = find_method_exact(g_u.smm_cls, "AssignCorrectMaterials", 0, NULL, NULL);
        g_u.off_smm_custom_suits    = find_field_offset(g_u.smm_cls, "customizedDriverSuitesList");
        g_u.off_smm_custom_liveries = find_field_offset(g_u.smm_cls, "customizedLiveriesList");
    }
    if (g_u.rlc_cls) {
        g_u.off_rlc_livery_parts = find_field_offset(g_u.rlc_cls, "liveryParts");
        g_u.off_rlc_driver_parts = find_field_offset(g_u.rlc_cls, "driverParts");
    }
    if (g_u.set_helmet_cls) {
        g_u.sch_set_proper_mi     = find_method_exact(g_u.set_helmet_cls, "SetProperHelmet", 1, NULL, NULL);
        g_u.off_sch_std_helmet    = find_field_offset(g_u.set_helmet_cls, "standardHelmet");
        g_u.off_sch_cust_helmet   = find_field_offset(g_u.set_helmet_cls, "customHelmet");
        g_u.off_sch_switch_helmet = find_field_offset(g_u.set_helmet_cls, "switchHelmet");
        g_u.off_sch_cust_tex      = find_field_offset(g_u.set_helmet_cls, "customHelmetTex");
    }
    if (g_u.car_mod_cls) {
        g_u.off_cm_safety_car    = find_field_offset(g_u.car_mod_cls, "isSafetyCar");
        g_u.off_cm_car_number    = find_field_offset(g_u.car_mod_cls, "carNumber");
        g_u.off_cm_playercar     = find_field_offset(g_u.car_mod_cls, "playercar");
        g_u.off_cm_helmet_go     = find_field_offset(g_u.car_mod_cls, "helmetGo");
        g_u.off_cm_cust_tex      = find_field_offset(g_u.car_mod_cls, "customHelmetTex");
        g_u.off_cm_switch_helmet = find_field_offset(g_u.car_mod_cls, "switchHelmet");
    }
    if (g_u.global_vars_cls) {
        g_u.fld_gv_race_mode      = g_class_get_field(g_u.global_vars_cls, "raceMode");
        g_u.fld_gv_current_driver = g_class_get_field(g_u.global_vars_cls, "currentDriver");
        g_u.fld_gv_champ_data     = g_class_get_field(g_u.global_vars_cls, "championshipData");
    }
    if (g_u.champ_data_cls) {
        g_u.off_cd_current_driver = find_field_offset(g_u.champ_data_cls, "currentDriver");
    }
    if (g_u.save_load_cls) {
        g_u.slm_load_helmet_mi = find_method_exact(g_u.save_load_cls, "loadCustomHelmet", 1, NULL, NULL);
    }
    if (g_u.game_db_cls) {
        g_u.fld_gd_instance     = g_class_get_field(g_u.game_db_cls, "Instance");
        g_u.gd_get_team_by_id_mi = find_method_exact(g_u.game_db_cls, "GetTeamById", 1, NULL, NULL);
    }
    if (g_u.cars_menu_cls) {
        g_u.cmh_refresh_name_mi = find_method_exact(g_u.cars_menu_cls, "RefreshCarName", 0, NULL, NULL);
    }
    if (g_u.tmp_text_cls) {
        g_u.tmp_get_font_style_mi = find_method_exact(g_u.tmp_text_cls, "get_fontStyle", 0, NULL, NULL);
        g_u.tmp_set_font_style_mi = find_method_exact(g_u.tmp_text_cls, "set_fontStyle", 1, NULL, NULL);
        g_u.tmp_get_text_mi       = find_method_exact(g_u.tmp_text_cls, "get_text", 0, NULL, NULL);
    }
    if (g_u.standing_ui_entry_cls) {
        g_u.off_sue_first_txt = find_field_offset(g_u.standing_ui_entry_cls, "firstNameTxt");
        g_u.off_sue_last_txt  = find_field_offset(g_u.standing_ui_entry_cls, "lastNameTxt");
    }
    if (g_u.standings_mgr_cls) {
        g_u.off_sm_scroll_content = find_field_offset(g_u.standings_mgr_cls, "scrollContent");
    }
    if (g_u.driver_face_mgr_cls) {
        g_u.off_dfm_first_names = find_field_offset(g_u.driver_face_mgr_cls, "driversFirstNames");
        g_u.off_dfm_last_names  = find_field_offset(g_u.driver_face_mgr_cls, "driversLastNames");
    }

    g_u.str_main_tex1_gch   = pin_string_literal("_MainTex1");
    g_u.str_bump_map1_gch   = pin_string_literal("_BumpMap1");
    g_u.str_custom_mesh_gch = pin_string_literal("customRaceHelmet");
    g_u.str_custom_mat_gch  = pin_string_literal("helmetCustomRace");
    g_u.type_ren_gch        = pin_type_object(g_u.ren_cls);
    g_u.type_mf_gch         = pin_type_object(g_u.mf_cls);
    g_u.type_mat_gch        = pin_type_object(g_u.mat_cls);
    g_u.type_mesh_gch       = pin_type_object(g_u.mesh_cls);
    g_u.type_cm_gch         = pin_type_object(g_u.car_mod_cls);
    g_u.type_cls_gch        = pin_type_object(g_u.custom_livery_cls);
    g_u.type_du_gch         = pin_type_object(g_u.drivers_updater_cls);
    g_u.type_ec_gch         = pin_type_object(g_u.enable_car_cls);
    g_u.type_da_gch         = pin_type_object(g_u.driver_app_cls);
    g_u.type_smm_gch        = pin_type_object(g_u.smm_cls);
    g_u.type_rlc_gch        = pin_type_object(g_u.rlc_cls);
    g_u.type_sch_gch        = pin_type_object(g_u.set_helmet_cls);
    g_u.type_cmh_gch        = pin_type_object(g_u.cars_menu_cls);
    g_u.type_sue_gch        = pin_type_object(g_u.standing_ui_entry_cls);

    g_u.attempted = true;
    g_u.ready = g_u.obj_find_objects_mi && g_u.obj_destroy_mi && g_u.obj_op_implicit_mi &&
                g_u.go_set_active_mi && g_u.go_active_hier_mi && g_u.go_get_component_mi &&
                g_u.comp_get_go_mi && g_u.comp_get_tr_mi && g_u.mat_set_texture_mi;

    NLOGI("livery: scene API resolved (ready=%d, smm=%d, cm_off=%d/%d/%d)",
          g_u.ready ? 1 : 0,
          (g_u.smm_assign_mats_mi != NULL && g_u.type_smm_gch != 0) ? 1 : 0,
          g_u.off_cm_car_number, g_u.off_cm_helmet_go, g_u.off_cm_switch_helmet);
    return g_u.ready;
}

static bool unity_is_alive(void *obj) {
    if (obj == NULL || g_u.obj_op_implicit_mi == NULL) return false;
    void *args[1] = { obj };
    void *boxed = NULL;
    if (!invoke_checked("op_Implicit", g_u.obj_op_implicit_mi, NULL, args, &boxed) || boxed == NULL) {
        return false;
    }
    return (*(const uint8_t *) g_object_unbox(boxed)) != 0;
}

static void unity_destroy(void *obj) {
    if (!unity_is_alive(obj)) return;
    void *args[1] = { obj };
    invoke_checked("Destroy", g_u.obj_destroy_mi, NULL, args, NULL);
}

static void *read_obj_field(void *obj, int32_t off) {
    if (obj == NULL || off < 0) return NULL;
    return *(void **) ((uint8_t *) obj + off);
}

static void write_obj_field(void *obj, int32_t off, void *val) {
    if (obj == NULL || off < 0) return;
    void **slot = (void **) ((uint8_t *) obj + off);
    if (g_wbarrier_set_field != NULL) {
        g_wbarrier_set_field(obj, slot, val);
    } else {
        *slot = val;
    }
}

static int32_t read_i32_field(void *obj, int32_t off, int32_t fallback) {
    if (obj == NULL || off < 0) return fallback;
    return *(const int32_t *) ((const uint8_t *) obj + off);
}

static uint8_t read_u8_field(void *obj, int32_t off) {
    if (obj == NULL || off < 0) return 0;
    return *(const uint8_t *) ((const uint8_t *) obj + off);
}

static void write_u8_field(void *obj, int32_t off, uint8_t val) {
    if (obj == NULL || off < 0) return;
    *(uint8_t *) ((uint8_t *) obj + off) = val;
}

static void destroy_and_clear_obj_field(void *obj, int32_t off) {
    void *old_val = read_obj_field(obj, off);
    if (old_val != NULL) {
        unity_destroy(old_val);
        write_obj_field(obj, off, NULL);
    }
}

static void **find_objects_array(uint32_t type_gch, bool include_inactive, size_t *out_len) {
    *out_len = 0;
    void *tobj = get_pinned(type_gch);
    if (tobj == NULL || g_u.obj_find_objects_mi == NULL) return NULL;
    uint8_t inc = include_inactive ? 1 : 0;
    void *args[2] = { tobj, &inc };
    void *arr = NULL;
    if (!invoke_checked("FindObjectsOfType", g_u.obj_find_objects_mi, NULL, args, &arr) || arr == NULL) {
        return NULL;
    }
    *out_len = (size_t) g_array_length(arr);
    return (void **) ((uint8_t *) arr + IL2CPP_ARRAY_DATA_OFF);
}

static void *comp_get_gameobject(void *comp) {
    if (comp == NULL || g_u.comp_get_go_mi == NULL) return NULL;
    void *go = NULL;
    if (!invoke_checked("get_gameObject", g_u.comp_get_go_mi, comp, NULL, &go)) return NULL;
    return go;
}

static void *comp_get_transform(void *comp) {
    if (comp == NULL || g_u.comp_get_tr_mi == NULL) return NULL;
    void *tr = NULL;
    if (!invoke_checked("get_transform", g_u.comp_get_tr_mi, comp, NULL, &tr)) return NULL;
    return tr;
}

static void *go_get_component(void *go, uint32_t type_gch) {
    void *tobj = get_pinned(type_gch);
    if (!unity_is_alive(go) || tobj == NULL || g_u.go_get_component_mi == NULL) return NULL;
    void *args[1] = { tobj };
    void *ret = NULL;
    if (!invoke_checked("GetComponent", g_u.go_get_component_mi, go, args, &ret)) return NULL;
    return ret;
}

// Keep surname emphasis (UpperCase=0x10 on Podium, Bold=0x01 on Standings) paired with the surname slot:
// family_first=true puts emphasis on first_tmp (e.g. "ZHOU" / "Guanyu", bold "Zhou" / normal "Guanyu"),
// family_first=false keeps emphasis on last_tmp (e.g. "Charles" / "LECLERC"). Strictly idempotent.
static bool apply_tmp_name_font_style(void *first_tmp, void *last_tmp, bool family_first) {
    if (first_tmp == NULL || last_tmp == NULL) return false;
    if (!ensure_unity_scene_api() ||
        g_u.tmp_get_font_style_mi == NULL || g_u.tmp_set_font_style_mi == NULL) {
        return false;
    }
    void *r1 = NULL, *r2 = NULL;
    if (!invoke_checked("TMP.get_fontStyle(1)", g_u.tmp_get_font_style_mi, first_tmp, NULL, &r1) || r1 == NULL) {
        return false;
    }
    if (!invoke_checked("TMP.get_fontStyle(2)", g_u.tmp_get_font_style_mi, last_tmp, NULL, &r2) || r2 == NULL) {
        return false;
    }
    int32_t s1 = *(const int32_t *) g_object_unbox(r1);
    int32_t s2 = *(const int32_t *) g_object_unbox(r2);
    // TMPro.FontStyles: Bold=0x01, UpperCase=0x10, SmallCaps=0x20
    const int32_t EMPHASIS_MASK = 0x01 | 0x10 | 0x20;
    bool need_swap = family_first
        ? ((s2 & EMPHASIS_MASK) != 0 && (s1 & EMPHASIS_MASK) == 0)
        : ((s1 & EMPHASIS_MASK) != 0 && (s2 & EMPHASIS_MASK) == 0);
    if (!need_swap) return false;

    void *a1[1] = { &s2 };
    void *a2[1] = { &s1 };
    invoke_checked("TMP.set_fontStyle(1)", g_u.tmp_set_font_style_mi, first_tmp, a1, NULL);
    invoke_checked("TMP.set_fontStyle(2)", g_u.tmp_set_font_style_mi, last_tmp,  a2, NULL);
    return true;
}

static void apply_podium_name_font_style(void *driver_face_mgr, int32_t driver_id, int32_t final_pos) {
    if (driver_face_mgr == NULL || final_pos < 0) return;
    if (!ensure_unity_scene_api() || g_array_length == NULL) return;

    livery_slot_t hslot;
    char hdir[512];
    slot_mode_t hmode = find_slot_state(SLOT_KIND_HELMET, driver_id, &hslot, hdir, sizeof(hdir));
    bool ff = (hmode == SLOT_MODE_CUSTOM && hslot.has_driver_meta &&
               hslot.driver_family_first && slot_blob_is_readable(SLOT_KIND_HELMET, hdir, &hslot));

    int32_t off_first = (g_u.off_dfm_first_names >= 0) ? g_u.off_dfm_first_names : 0x38;
    int32_t off_last  = (g_u.off_dfm_last_names  >= 0) ? g_u.off_dfm_last_names  : 0x40;
    void *arr_first = read_obj_field(driver_face_mgr, off_first);
    void *arr_last  = read_obj_field(driver_face_mgr, off_last);
    if (arr_first == NULL || arr_last == NULL) return;

    uintptr_t n1 = g_array_length(arr_first);
    uintptr_t n2 = g_array_length(arr_last);
    if ((uintptr_t) final_pos >= n1 || (uintptr_t) final_pos >= n2) return;

    void *first_tmp = ((void **) ((uint8_t *) arr_first + IL2CPP_ARRAY_DATA_OFF))[final_pos];
    void *last_tmp  = ((void **) ((uint8_t *) arr_last  + IL2CPP_ARRAY_DATA_OFF))[final_pos];
    if (apply_tmp_name_font_style(first_tmp, last_tmp, ff)) {
        NLOGI("livery: podium fontStyle swapped (pos=%d driver=%d family_first=%d)",
              final_pos, driver_id, ff ? 1 : 0);
    }
}

static void apply_standings_name_font_styles(void *standings_mgr, int32_t standing_type) {
    if (standings_mgr == NULL) return;
    if (!ensure_unity_scene_api() ||
        g_u.tr_get_child_count_mi == NULL || g_u.tr_get_child_mi == NULL ||
        g_u.tmp_get_text_mi == NULL || g_u.type_sue_gch == 0) {
        return;
    }

    int32_t off_scroll = (g_u.off_sm_scroll_content >= 0) ? g_u.off_sm_scroll_content : 0x28;
    int32_t off_first  = (g_u.off_sue_first_txt >= 0) ? g_u.off_sue_first_txt : 0x28;
    int32_t off_last   = (g_u.off_sue_last_txt  >= 0) ? g_u.off_sue_last_txt  : 0x38;

    void *scroll_tr = read_obj_field(standings_mgr, off_scroll);
    if (!unity_is_alive(scroll_tr)) return;

    void *cnt_boxed = NULL;
    if (!invoke_checked("Transform.get_childCount", g_u.tr_get_child_count_mi, scroll_tr, NULL, &cnt_boxed) ||
        cnt_boxed == NULL) {
        return;
    }
    int32_t child_cnt = *(const int32_t *) g_object_unbox(cnt_boxed);
    if (child_cnt <= 0 || child_cnt > 256) return;

    int32_t styled_cnt = 0;
    for (int32_t i = 0; i < child_cnt; i++) {
        void *idx_args[1] = { &i };
        void *child_tr = NULL;
        if (!invoke_checked("Transform.GetChild", g_u.tr_get_child_mi, scroll_tr, idx_args, &child_tr) ||
            child_tr == NULL) {
            continue;
        }
        void *child_go = comp_get_gameobject(child_tr);
        if (child_go == NULL) continue;
        void *sue = go_get_component(child_go, g_u.type_sue_gch);
        if (sue == NULL) continue;

        void *first_tmp = read_obj_field(sue, off_first);
        void *last_tmp  = read_obj_field(sue, off_last);
        if (first_tmp == NULL || last_tmp == NULL) continue;

        void *first_str = NULL, *last_str = NULL;
        if (!invoke_checked("TMP.get_text(1)", g_u.tmp_get_text_mi, first_tmp, NULL, &first_str) ||
            !invoke_checked("TMP.get_text(2)", g_u.tmp_get_text_mi, last_tmp,  NULL, &last_str)) {
            continue;
        }
        // Swapped family-first entries hold surname in firstNameTxt and given name in lastNameTxt
        bool is_ff = is_matching_family_first_pair(last_str, first_str);
        if (apply_tmp_name_font_style(first_tmp, last_tmp, is_ff)) {
            styled_cnt++;
        }
    }
    if (styled_cnt > 0) {
        NLOGI("livery: standings fontStyle updated (type=%d children=%d styled=%d)",
              standing_type, child_cnt, styled_cnt);
    }
}

static void go_set_active(void *go, bool active) {
    if (!unity_is_alive(go) || g_u.go_set_active_mi == NULL) return;
    uint8_t val = active ? 1 : 0;
    void *args[1] = { &val };
    invoke_checked("SetActive", g_u.go_set_active_mi, go, args, NULL);
}

static bool go_active_in_hierarchy(void *go) {
    if (!unity_is_alive(go) || g_u.go_active_hier_mi == NULL) return false;
    void *boxed = NULL;
    if (!invoke_checked("get_activeInHierarchy", g_u.go_active_hier_mi, go, NULL, &boxed) || boxed == NULL) {
        return false;
    }
    return (*(const uint8_t *) g_object_unbox(boxed)) != 0;
}

static void mat_set_texture(void *mat, uint32_t prop_str_gch, void *tex) {
    void *pstr = get_pinned(prop_str_gch);
    if (!unity_is_alive(mat) || pstr == NULL || g_u.mat_set_texture_mi == NULL) return;
    void *args[2] = { pstr, tex };
    invoke_checked("Material.SetTexture", g_u.mat_set_texture_mi, mat, args, NULL);
}

static void *lookup_stock_team_def(int32_t team_id) {
    if (!ensure_unity_scene_api() || g_u.fld_gd_instance == NULL || g_u.gd_get_team_by_id_mi == NULL) {
        return NULL;
    }
    void *gd_inst = NULL;
    g_field_static_get(g_u.fld_gd_instance, &gd_inst);
    if (!unity_is_alive(gd_inst)) return NULL;
    void *args[1] = { &team_id };
    void *td = NULL;
    if (!invoke_checked("GameDatabase.GetTeamById", g_u.gd_get_team_by_id_mi, gd_inst, args, &td) ||
        !unity_is_alive(td)) {
        return NULL;
    }
    return td;
}

static void *proxy_get_resolved_team(void *self, int32_t team_id, void *mi) {
    void *rtd = g_get_resolved_team_orig(self, team_id, mi);
    if (rtd == NULL || !ensure_il2cpp_exports() || g_string_new == NULL) return rtd;

    void *stock_td = NULL;
    bool stock_td_loaded = false;

    // 1. Apply team metadata (teamName +0x18, engineName +0x20, nationality +0x28) from livery slot
    livery_slot_t lslot;
    char ldir[512];
    slot_mode_t lmode = find_slot_state(SLOT_KIND_LIVERY, team_id, &lslot, ldir, sizeof(ldir));
    if (lmode == SLOT_MODE_FORCE_STOCK) {
        stock_td = lookup_stock_team_def(team_id);
        stock_td_loaded = true;
        if (stock_td != NULL) {
            void *s_name = read_obj_field(stock_td, 0x20);
            void *s_eng  = read_obj_field(stock_td, 0x48);
            void *s_nat  = read_obj_field(stock_td, 0x50);
            if (s_name != NULL) write_obj_field(rtd, 0x18, s_name);
            if (s_eng  != NULL) write_obj_field(rtd, 0x20, s_eng);
            if (s_nat  != NULL) write_obj_field(rtd, 0x28, s_nat);
        }
    } else if (lmode == SLOT_MODE_CUSTOM && lslot.has_team_meta && slot_blob_is_readable(SLOT_KIND_LIVERY, ldir, &lslot)) {
        if (lslot.team_en_name[0] != '\0') {
            void *s = g_string_new(lslot.team_en_name);
            if (s != NULL) write_obj_field(rtd, 0x18, s);
        }
        if (lslot.engine_name[0] != '\0') {
            void *s = g_string_new(lslot.engine_name);
            if (s != NULL) write_obj_field(rtd, 0x20, s);
        }
        if (lslot.team_nat[0] != '\0') {
            void *s = g_string_new(lslot.team_nat);
            if (s != NULL) write_obj_field(rtd, 0x28, s);
        }
    }

    // 2. Apply driver metadata (firstName +0x10, lastName +0x18, shortName +0x20, nationality +0x28) from helmet slots
    void *drv_list = read_obj_field(rtd, 0x30);
    if (drv_list != NULL) {
        void *items_arr = read_obj_field(drv_list, 0x10);
        int32_t list_sz = read_i32_field(drv_list, 0x18, 0);
        if (items_arr != NULL && list_sz > 0) {
            void **rdds = (void **) ((uint8_t *) items_arr + IL2CPP_ARRAY_DATA_OFF);
            int32_t count = (list_sz < 2) ? list_sz : 2;
            for (int32_t di = 0; di < count; di++) {
                void *rdd = rdds[di];
                if (rdd == NULL) continue;
                int32_t driver_id = team_id * 2 + di;
                livery_slot_t hslot;
                char hdir[512];
                slot_mode_t hmode = find_slot_state(SLOT_KIND_HELMET, driver_id, &hslot, hdir, sizeof(hdir));
                if (hmode == SLOT_MODE_FORCE_STOCK) {
                    if (!stock_td_loaded) {
                        stock_td = lookup_stock_team_def(team_id);
                        stock_td_loaded = true;
                    }
                    if (stock_td != NULL) {
                        void *base_drvs = read_obj_field(stock_td, 0x60);
                        if (base_drvs != NULL) {
                            void *base_arr = read_obj_field(base_drvs, 0x10);
                            int32_t base_sz = read_i32_field(base_drvs, 0x18, 0);
                            if (base_arr != NULL && di < base_sz) {
                                void *dd = ((void **) ((uint8_t *) base_arr + IL2CPP_ARRAY_DATA_OFF))[di];
                                if (dd != NULL) {
                                    void *bf = read_obj_field(dd, 0x18);
                                    void *bl = read_obj_field(dd, 0x20);
                                    void *bs = read_obj_field(dd, 0x28);
                                    void *bn = read_obj_field(dd, 0x30);
                                    if (bf != NULL) write_obj_field(rdd, 0x10, bf);
                                    if (bl != NULL) write_obj_field(rdd, 0x18, bl);
                                    if (bs != NULL) write_obj_field(rdd, 0x20, bs);
                                    if (bn != NULL) write_obj_field(rdd, 0x28, bn);
                                }
                            }
                        }
                    }
                } else if (hmode == SLOT_MODE_CUSTOM && hslot.has_driver_meta && slot_blob_is_readable(SLOT_KIND_HELMET, hdir, &hslot)) {
                    const char *first_out = hslot.driver_first;
                    const char *last_out  = hslot.driver_last;
                    if (hslot.driver_family_first && g_family_first_swap_depth > 0 &&
                        hslot.driver_first[0] != '\0' && hslot.driver_last[0] != '\0') {
                        first_out = hslot.driver_last;
                        last_out  = hslot.driver_first;
                    }
                    if (first_out[0] != '\0') {
                        void *s = g_string_new(first_out);
                        if (s != NULL) write_obj_field(rdd, 0x10, s);
                    }
                    if (last_out[0] != '\0') {
                        void *s = g_string_new(last_out);
                        if (s != NULL) write_obj_field(rdd, 0x18, s);
                    }
                    if (hslot.driver_short[0] != '\0') {
                        void *s = g_string_new(hslot.driver_short);
                        if (s != NULL) write_obj_field(rdd, 0x20, s);
                    }
                    if (hslot.driver_nat[0] != '\0') {
                        void *s = g_string_new(hslot.driver_nat);
                        if (s != NULL) write_obj_field(rdd, 0x28, s);
                    }
                }
            }
        }
    }

    return rtd;
}

static bool is_driver_helmet_custom(int32_t driver_id) {
    livery_slot_t slot;
    char media_dir[512];
    slot_mode_t mode = find_slot_state(SLOT_KIND_HELMET, driver_id, &slot, media_dir, sizeof(media_dir));
    if (mode == SLOT_MODE_FORCE_STOCK) {
        return false;
    }
    if (mode == SLOT_MODE_CUSTOM && slot_blob_is_readable(SLOT_KIND_HELMET, media_dir, &slot)) {
        return true;
    }
    if (g_pp_has_key_orig == NULL || g_pp_get_int1_orig == NULL || g_string_new == NULL) {
        return false;
    }
    char key[32];
    snprintf(key, sizeof(key), "helmet%d", driver_id);
    void *kstr = g_string_new(key);
    if (kstr == NULL) return false;
    if (g_pp_has_key_orig(kstr, NULL) == 0) return false;
    return g_pp_get_int1_orig(kstr, NULL) == 2;
}

static void destroy_and_clear_tex_list(void *list_obj) {
    if (list_obj == NULL) return;
    void *cls = g_object_get_class(list_obj);
    if (cls == NULL) return;
    if (g_u.list_cls_cached != cls) {
        g_u.list_get_count_mi = find_method_exact(cls, "get_Count", 0, NULL, NULL);
        g_u.list_get_item_mi  = find_method_exact(cls, "get_Item", 1, NULL, NULL);
        g_u.list_clear_mi     = find_method_exact(cls, "Clear", 0, NULL, NULL);
        g_u.list_cls_cached   = cls;
    }
    if (g_u.list_get_count_mi == NULL || g_u.list_get_item_mi == NULL || g_u.list_clear_mi == NULL) {
        return;
    }
    void *cnt_box = NULL;
    if (!invoke_checked("List.get_Count", g_u.list_get_count_mi, list_obj, NULL, &cnt_box) || cnt_box == NULL) {
        return;
    }
    int32_t n = *(const int32_t *) g_object_unbox(cnt_box);
    for (int32_t i = 0; i < n; i++) {
        void *item = NULL;
        void *args[1] = { &i };
        if (invoke_checked("List.get_Item", g_u.list_get_item_mi, list_obj, args, &item) && item != NULL) {
            unity_destroy(item);
        }
    }
    invoke_checked("List.Clear", g_u.list_clear_mi, list_obj, NULL, NULL);
}

static car_helmet_cache_entry_t *car_helmet_cache_find(void *cm) {
    if (cm == NULL) return NULL;
    for (int i = 0; i < MAX_CACHED_CARS; i++) {
        if (g_car_helmet_cache[i].valid && g_car_helmet_cache[i].car_mod == cm) {
            return &g_car_helmet_cache[i];
        }
    }
    return NULL;
}

static void car_helmet_cache_remove(void *cm) {
    if (cm == NULL) return;
    for (int i = 0; i < MAX_CACHED_CARS; i++) {
        if (g_car_helmet_cache[i].valid && g_car_helmet_cache[i].car_mod == cm) {
            if (g_car_helmet_cache[i].orig_mesh_gch && g_gchandle_free) {
                g_gchandle_free(g_car_helmet_cache[i].orig_mesh_gch);
            }
            if (g_car_helmet_cache[i].orig_mat_gch && g_gchandle_free) {
                g_gchandle_free(g_car_helmet_cache[i].orig_mat_gch);
            }
            memset(&g_car_helmet_cache[i], 0, sizeof(g_car_helmet_cache[i]));
            return;
        }
    }
}

static void car_helmet_cache_capture(void *cm, void *helmet_go) {
    if (cm == NULL || !ensure_unity_scene_api()) return;
    if (car_helmet_cache_find(cm) != NULL) return;
    if (!unity_is_alive(helmet_go)) return;

    void *mf  = go_get_component(helmet_go, g_u.type_mf_gch);
    void *ren = go_get_component(helmet_go, g_u.type_ren_gch);
    void *tr  = comp_get_transform(mf != NULL ? mf : ren);
    if (!unity_is_alive(mf) || !unity_is_alive(ren) || !unity_is_alive(tr)) return;

    void *mesh = NULL;
    void *mat  = NULL;
    void *euler_box = NULL;
    if (!invoke_checked("MeshFilter.get_sharedMesh", g_u.mf_get_shared_mesh_mi, mf, NULL, &mesh) || !unity_is_alive(mesh)) return;
    if (!invoke_checked("Renderer.get_sharedMaterial", g_u.ren_get_shared_mat_mi, ren, NULL, &mat) || !unity_is_alive(mat)) return;
    if (!invoke_checked("Transform.get_localEulerAngles", g_u.tr_get_euler_mi, tr, NULL, &euler_box) || euler_box == NULL) return;

    int slot_idx = -1;
    for (int i = 0; i < MAX_CACHED_CARS; i++) {
        if (!g_car_helmet_cache[i].valid) {
            slot_idx = i;
            break;
        }
        if (!unity_is_alive(g_car_helmet_cache[i].car_mod)) {
            car_helmet_cache_remove(g_car_helmet_cache[i].car_mod);
            slot_idx = i;
            break;
        }
    }
    if (slot_idx < 0) return;

    car_helmet_cache_entry_t *e = &g_car_helmet_cache[slot_idx];
    e->car_mod       = cm;
    e->orig_mesh_gch = g_gchandle_new(mesh, 0);
    e->orig_mat_gch  = g_gchandle_new(mat, 0);
    e->orig_euler    = *(const il2cpp_vec3_t *) g_object_unbox(euler_box);
    e->valid         = (e->orig_mesh_gch != 0 && e->orig_mat_gch != 0);
    if (!e->valid) {
        car_helmet_cache_remove(cm);
    }
}

static int refresh_custom_livery_setters(void) {
    if (g_u.cls_set_livery_mi == NULL || g_u.type_cls_gch == 0) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_cls_gch, false, &len);
    int updated = 0;
    for (size_t i = 0; i < len; i++) {
        void *obj = arr[i];
        if (!unity_is_alive(obj)) continue;
        if (g_u.off_cls_car_def >= 0 && read_obj_field(obj, g_u.off_cls_car_def) == NULL) continue;
        if (invoke_checked("customLiverySetter.SetLivery", g_u.cls_set_livery_mi, obj, NULL, NULL)) {
            updated++;
        }
    }
    return updated;
}

static int refresh_drivers_updaters(void) {
    if (g_u.du_update_mats_mi == NULL || g_u.type_du_gch == 0) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_du_gch, false, &len);
    int updated = 0;
    for (size_t i = 0; i < len; i++) {
        void *obj = arr[i];
        if (!unity_is_alive(obj)) continue;
        void *go = comp_get_gameobject(obj);
        if (!go_active_in_hierarchy(go)) continue;
        int32_t team = read_i32_field(obj, g_u.off_du_current_team, -1);
        if (team < 0 || read_obj_field(obj, g_u.off_du_drivers_bodies) == NULL) continue;
        void *args[1] = { &team };
        if (invoke_checked("DriversUpdater.UpdateDriversMaterials", g_u.du_update_mats_mi, obj, args, NULL)) {
            updated++;
        }
    }
    return updated;
}

static int refresh_enable_cars(void) {
    if (g_u.ec_init_mats_mi == NULL || g_u.type_ec_gch == 0) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_ec_gch, false, &len);
    int updated = 0;
    for (size_t i = 0; i < len; i++) {
        void *obj = arr[i];
        if (!unity_is_alive(obj)) continue;
        if (!go_active_in_hierarchy(comp_get_gameobject(obj))) continue;
        int32_t drv = read_i32_field(obj, g_u.off_ec_driver_num, -1);
        destroy_and_clear_obj_field(obj, g_u.off_ec_custom_suit);
        destroy_and_clear_obj_field(obj, g_u.off_ec_custom_helmet);
        if (drv >= 0 && !is_driver_helmet_custom(drv)) {
            void *helmets = read_obj_field(obj, g_u.off_ec_helmets);
            if (helmets != NULL && g_array_length(helmets) >= 2) {
                void **h = (void **) ((uint8_t *) helmets + IL2CPP_ARRAY_DATA_OFF);
                go_set_active(h[0], true);
                go_set_active(h[1], false);
            }
        }
        if (invoke_checked("EnableCar.InitializeDriverMaterials", g_u.ec_init_mats_mi, obj, NULL, NULL)) {
            updated++;
        }
    }
    return updated;
}

static int refresh_driver_appearances(void) {
    if (g_u.da_init_mats_mi == NULL || g_u.type_da_gch == 0) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_da_gch, false, &len);
    int updated = 0;
    for (size_t i = 0; i < len; i++) {
        void *obj = arr[i];
        if (!unity_is_alive(obj)) continue;
        if (!go_active_in_hierarchy(comp_get_gameobject(obj))) continue;
        destroy_and_clear_obj_field(obj, g_u.off_da_custom_suit);
        destroy_and_clear_obj_field(obj, g_u.off_da_custom_helmet);
        if (invoke_checked("DriverAppearance.InitializeDriverMaterials", g_u.da_init_mats_mi, obj, NULL, NULL)) {
            updated++;
        }
    }
    return updated;
}

static void clear_renderer_array_mats(void *arr_obj, uint32_t prop1, uint32_t prop2,
                                      void **seen, int *seen_cnt, int seen_cap) {
    if (arr_obj == NULL || g_u.ren_get_shared_mat_mi == NULL) return;
    size_t n = (size_t) g_array_length(arr_obj);
    void **rens = (void **) ((uint8_t *) arr_obj + IL2CPP_ARRAY_DATA_OFF);
    for (size_t i = 0; i < n; i++) {
        void *ren = rens[i];
        if (!unity_is_alive(ren)) continue;
        void *mat = NULL;
        if (!invoke_checked("get_sharedMaterial", g_u.ren_get_shared_mat_mi, ren, NULL, &mat) || !unity_is_alive(mat)) {
            continue;
        }
        bool dup = false;
        for (int s = 0; s < *seen_cnt; s++) {
            if (seen[s] == mat) { dup = true; break; }
        }
        if (dup) continue;
        if (*seen_cnt < seen_cap) {
            seen[(*seen_cnt)++] = mat;
        }
        if (prop1 != 0) mat_set_texture(mat, prop1, NULL);
        if (prop2 != 0) mat_set_texture(mat, prop2, NULL);
    }
}

static int refresh_shared_materials_managers(void) {
    if (g_u.smm_assign_mats_mi == NULL || g_u.type_smm_gch == 0) return 0;
    size_t smm_len = 0;
    void **smms = find_objects_array(g_u.type_smm_gch, false, &smm_len);
    if (smm_len == 0) return 0;

    void *cleared_mats[128];
    int cleared_cnt = 0;
    if (g_u.type_rlc_gch != 0) {
        size_t rlc_len = 0;
        void **rlcs = find_objects_array(g_u.type_rlc_gch, true, &rlc_len);
        for (size_t i = 0; i < rlc_len; i++) {
            void *rlc = rlcs[i];
            if (!unity_is_alive(rlc)) continue;
            clear_renderer_array_mats(read_obj_field(rlc, g_u.off_rlc_livery_parts),
                                      g_u.str_main_tex1_gch, g_u.str_bump_map1_gch,
                                      cleared_mats, &cleared_cnt, 128);
            clear_renderer_array_mats(read_obj_field(rlc, g_u.off_rlc_driver_parts),
                                      g_u.str_main_tex1_gch, 0,
                                      cleared_mats, &cleared_cnt, 128);
        }
    }

    int updated = 0;
    for (size_t i = 0; i < smm_len; i++) {
        void *smm = smms[i];
        if (!unity_is_alive(smm)) continue;
        destroy_and_clear_tex_list(read_obj_field(smm, g_u.off_smm_custom_suits));
        destroy_and_clear_tex_list(read_obj_field(smm, g_u.off_smm_custom_liveries));
        if (invoke_checked("sharedMaterialsManager.AssignCorrectMaterials", g_u.smm_assign_mats_mi, smm, NULL, NULL)) {
            updated++;
        }
    }
    return updated;
}

static int32_t resolve_set_custom_helmet_driver_id(void *sch) {
    if (g_u.fld_gv_race_mode != NULL) {
        int32_t race_mode = -1;
        g_field_static_get(g_u.fld_gv_race_mode, &race_mode);
        if (race_mode == 2 && g_u.fld_gv_current_driver != NULL) {
            int32_t drv = -1;
            g_field_static_get(g_u.fld_gv_current_driver, &drv);
            if (drv >= 0) return drv;
        }
        if (race_mode == 0 && g_u.fld_gv_champ_data != NULL && g_u.off_cd_current_driver >= 0) {
            void *cd = NULL;
            g_field_static_get(g_u.fld_gv_champ_data, &cd);
            if (cd != NULL) {
                int32_t drv = read_i32_field(cd, g_u.off_cd_current_driver, -1);
                if (drv >= 0) return drv;
            }
        }
    }
    if (g_u.comp_get_in_parent_mi != NULL && g_u.type_cm_gch != 0) {
        void *tobj = get_pinned(g_u.type_cm_gch);
        if (tobj != NULL) {
            uint8_t inc = 1;
            void *args[2] = { tobj, &inc };
            void *cm = NULL;
            if (invoke_checked("GetComponentInParent<carModifier>", g_u.comp_get_in_parent_mi, sch, args, &cm) &&
                unity_is_alive(cm)) {
                return read_i32_field(cm, g_u.off_cm_car_number, -1);
            }
        }
    }
    return -1;
}

static int refresh_set_custom_helmets(void) {
    if (g_u.sch_set_proper_mi == NULL || g_u.type_sch_gch == 0) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_sch_gch, false, &len);
    int updated = 0;
    for (size_t i = 0; i < len; i++) {
        void *sch = arr[i];
        if (!unity_is_alive(sch)) continue;
        int32_t drv = resolve_set_custom_helmet_driver_id(sch);
        if (drv < 0) continue;
        destroy_and_clear_obj_field(sch, g_u.off_sch_cust_tex);
        if (is_driver_helmet_custom(drv)) {
            void *args[1] = { &drv };
            if (invoke_checked("SetCustomHelmet.SetProperHelmet", g_u.sch_set_proper_mi, sch, args, NULL)) {
                updated++;
            }
        } else {
            write_u8_field(sch, g_u.off_sch_switch_helmet, 0);
            go_set_active(read_obj_field(sch, g_u.off_sch_cust_helmet), false);
            go_set_active(read_obj_field(sch, g_u.off_sch_std_helmet), true);
            updated++;
        }
    }
    return updated;
}

static int refresh_car_modifiers(void) {
    if (g_u.type_cm_gch == 0 || g_u.res_load_mi == NULL || g_u.slm_load_helmet_mi == NULL) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_cm_gch, false, &len);
    if (len == 0) return 0;

    void *custom_mesh = NULL;
    void *custom_mat  = NULL;
    int updated = 0;

    for (size_t i = 0; i < len; i++) {
        void *cm = arr[i];
        if (!unity_is_alive(cm)) continue;
        if (read_u8_field(cm, g_u.off_cm_safety_car) != 0) continue;
        void *helmet_go = read_obj_field(cm, g_u.off_cm_helmet_go);
        if (!unity_is_alive(helmet_go)) continue;

        uint8_t was_switch = read_u8_field(cm, g_u.off_cm_switch_helmet);
        if (was_switch == 0) {
            car_helmet_cache_capture(cm, helmet_go);
        }

        int32_t drv = read_i32_field(cm, g_u.off_cm_car_number, -1);
        if (drv < 0) continue;

        void *mf  = go_get_component(helmet_go, g_u.type_mf_gch);
        void *ren = go_get_component(helmet_go, g_u.type_ren_gch);
        void *tr  = comp_get_transform(mf != NULL ? mf : ren);
        if (!unity_is_alive(mf) || !unity_is_alive(ren) || !unity_is_alive(tr)) continue;

        if (is_driver_helmet_custom(drv)) {
            if (custom_mesh == NULL) {
                void *args_m[2] = { get_pinned(g_u.str_custom_mesh_gch), get_pinned(g_u.type_mesh_gch) };
                if (args_m[0] && args_m[1]) invoke_checked("Resources.Load<Mesh>", g_u.res_load_mi, NULL, args_m, &custom_mesh);
            }
            if (custom_mat == NULL) {
                void *args_mat[2] = { get_pinned(g_u.str_custom_mat_gch), get_pinned(g_u.type_mat_gch) };
                if (args_mat[0] && args_mat[1]) invoke_checked("Resources.Load<Material>", g_u.res_load_mi, NULL, args_mat, &custom_mat);
            }
            void *tex = NULL;
            void *args_h[1] = { &drv };
            if (!invoke_checked("SaveLoadManager.loadCustomHelmet", g_u.slm_load_helmet_mi, NULL, args_h, &tex) ||
                !unity_is_alive(tex)) {
                continue;
            }
            destroy_and_clear_obj_field(cm, g_u.off_cm_cust_tex);
            write_obj_field(cm, g_u.off_cm_cust_tex, tex);
            write_u8_field(cm, g_u.off_cm_switch_helmet, 1);

            if (unity_is_alive(custom_mesh)) {
                void *args_sm[1] = { custom_mesh };
                invoke_checked("set_sharedMesh", g_u.mf_set_shared_mesh_mi, mf, args_sm, NULL);
            }
            if (was_switch == 0 && unity_is_alive(custom_mat) && g_u.ren_set_mat_mi != NULL) {
                void *args_rm[1] = { custom_mat };
                invoke_checked("set_material", g_u.ren_set_mat_mi, ren, args_rm, NULL);
            }
            void *inst_mat = NULL;
            if (invoke_checked("get_material", g_u.ren_get_mat_mi, ren, NULL, &inst_mat) && unity_is_alive(inst_mat)) {
                mat_set_texture(inst_mat, g_u.str_main_tex1_gch, tex);
            }
            bool is_player = read_u8_field(cm, g_u.off_cm_playercar) != 0;
            il2cpp_vec3_t rot = { is_player ? 90.0f : -90.0f, 0.0f, 0.0f };
            void *args_rot[1] = { &rot };
            invoke_checked("set_localEulerAngles", g_u.tr_set_euler_mi, tr, args_rot, NULL);
            updated++;
        } else {
            destroy_and_clear_obj_field(cm, g_u.off_cm_cust_tex);
            write_u8_field(cm, g_u.off_cm_switch_helmet, 0);
            car_helmet_cache_entry_t *e = car_helmet_cache_find(cm);
            if (e != NULL && e->valid) {
                void *orig_mesh = get_pinned(e->orig_mesh_gch);
                void *orig_mat  = get_pinned(e->orig_mat_gch);
                if (unity_is_alive(orig_mesh)) {
                    void *args_sm[1] = { orig_mesh };
                    invoke_checked("restore sharedMesh", g_u.mf_set_shared_mesh_mi, mf, args_sm, NULL);
                }
                if (unity_is_alive(orig_mat)) {
                    void *args_rm[1] = { orig_mat };
                    invoke_checked("restore sharedMaterial", g_u.ren_set_shared_mat_mi, ren, args_rm, NULL);
                }
                il2cpp_vec3_t rot = e->orig_euler;
                void *args_rot[1] = { &rot };
                invoke_checked("restore localEulerAngles", g_u.tr_set_euler_mi, tr, args_rot, NULL);
                updated++;
            }
        }
    }
    return updated;
}

static int refresh_cars_menu_handlers(void) {
    if (g_u.cmh_refresh_name_mi == NULL || g_u.type_cmh_gch == 0) return 0;
    size_t len = 0;
    void **arr = find_objects_array(g_u.type_cmh_gch, false, &len);
    int updated = 0;
    for (size_t i = 0; i < len; i++) {
        void *obj = arr[i];
        if (!unity_is_alive(obj)) continue;
        if (!go_active_in_hierarchy(comp_get_gameobject(obj))) continue;
        if (invoke_checked("CarsMenuHandler.RefreshCarName", g_u.cmh_refresh_name_mi, obj, NULL, NULL)) {
            updated++;
        }
    }
    return updated;
}

static void refresh_live_scene_liveries_on_unity_main(void) {
    gpu_pool_prune_stale_on_unity_main();
    if (!ensure_unity_scene_api()) return;
    int n_cls = refresh_custom_livery_setters();
    int n_du  = refresh_drivers_updaters();
    int n_ec  = refresh_enable_cars();
    int n_da  = refresh_driver_appearances();
    int n_smm = refresh_shared_materials_managers();
    int n_sch = refresh_set_custom_helmets();
    int n_cm  = refresh_car_modifiers();
    int n_cmh = refresh_cars_menu_handlers();
    NLOGI("livery: live scene refreshed (cls=%d du=%d ec=%d da=%d smm=%d sch=%d cm=%d cmh=%d)",
          n_cls, n_du, n_ec, n_da, n_smm, n_sch, n_cm, n_cmh);
}

static void proxy_event_system_update(void *self, void *mi) {
    // EventSystem.Update and AssignCorrectMaterials both execute serially on UnityMain;
    // reset stuck flags if AssignCorrectMaterials ever unwound via a managed exception.
    if (atomic_load_explicit(&g_in_assign_materials, memory_order_relaxed)) {
        atomic_store(&g_in_assign_materials, false);
        atomic_store(&g_race_batch_mode, false);
        atomic_store(&g_race_is_grand_festival, false);
    }

    g_event_sys_update_orig(self, mi);

    // 渲染分辨率覆盖与抗锯齿覆盖主线程同步点（先同步分辨率/超采 RT，再同步 AA 与独立赛道 DirectTAA）
    res_on_unity_main_tick();
    aa_on_unity_main_tick();

    static bool s_in_refresh = false;
    if (s_in_refresh) return;

    if (atomic_load(&g_gpu_pool_prune_pending)) {
        int detached = gpu_pool_prune_stale_on_unity_main();
        if (detached > 0) {
            dec_cache_clear_all();
            atomic_store(&g_refresh_pending, true);
        }
    }

    if (atomic_exchange(&g_focus_check_pending, false)) {
        pthread_mutex_lock(&g_lock);
        bool changed = sync_configs_locked();
        invalidate_readable_cache_locked();
        pthread_mutex_unlock(&g_lock);
        if (changed) {
            dec_cache_clear_all();
            atomic_store(&g_gpu_pool_prune_pending, true);
            atomic_store(&g_refresh_pending, true);
        } else {
            // Check for in-place disk file replacement (e.g. overwritten .aloc) without full refresh
            int detached = gpu_pool_prune_stale_on_unity_main();
            if (detached > 0) {
                dec_cache_clear_all();
                atomic_store(&g_refresh_pending, true);
            }
        }
    }

    if (atomic_exchange(&g_refresh_pending, false)) {
        s_in_refresh = true;
        refresh_live_scene_liveries_on_unity_main();
        s_in_refresh = false;
        return;
    }

    // Time-sliced pre-upload: upload at most 1 already-decoded RGBA buffer into GPU VRAM per frame
    gpu_pool_pump_one_ready_on_unity_main();
}

static void proxy_input_mgr_focus(void *self, uint8_t is_focused, void *mi) {
    g_input_focus_orig(self, is_focused, mi);
    if ((is_focused & 1) != 0) {
        atomic_store(&g_focus_check_pending, true);
    }
}

static void proxy_car_modifier_start(void *self, void *mi) {
    if (self != NULL && ensure_unity_scene_api()) {
        void *helmet_go = read_obj_field(self, g_u.off_cm_helmet_go);
        car_helmet_cache_capture(self, helmet_go);
    }
    g_car_mod_start_orig(self, mi);
}

static void proxy_car_modifier_on_destroy(void *self, void *mi) {
    car_helmet_cache_remove(self);
    g_car_mod_destroy_orig(self, mi);
}

// ═══════════════════════════════════════════════════════════════════════════
// Install / Control API
// ═══════════════════════════════════════════════════════════════════════════

static void install_one(uintptr_t base, uintptr_t rva, void *proxy, void **orig_out,
                        void **stub_out, const char *crash_name) {
    if (rva == 0) return;
    uintptr_t addr = base + rva;
    void *stub = shadowhook_hook_sym_addr((void *) addr, proxy, orig_out);
    if (stub == NULL) {
        int err = shadowhook_get_errno();
        NLOGE("livery: hook %s (0x%" PRIxPTR ") failed: %d (%s)",
              crash_name, rva, err, shadowhook_to_errmsg(err));
        return;
    }
    *stub_out = stub;
    crash_hook_register(crash_name, (void *) addr);
}

void livery_set_media_dir(const char *media_dir) {
    if (media_dir == NULL || media_dir[0] == '\0') return;
    pthread_mutex_lock(&g_lock);
    snprintf(g_media_dir, sizeof(g_media_dir), "%s", media_dir);
    size_t len = strlen(g_media_dir);
    while (len > 1 && g_media_dir[len - 1] == '/') {
        g_media_dir[--len] = '\0';
    }
    g_force_reload = true;
    invalidate_readable_cache_locked();
    pthread_mutex_unlock(&g_lock);
}

void livery_reload_configs(void) {
    pthread_mutex_lock(&g_lock);
    g_force_reload = true;
    bool changed = sync_configs_locked();
    pthread_mutex_unlock(&g_lock);
    if (changed) {
        dec_cache_clear_all();
        atomic_store(&g_gpu_pool_prune_pending, true);
        atomic_store(&g_refresh_pending, true);
    } else {
        atomic_store(&g_gpu_pool_prune_pending, true);
    }
}

void livery_notify_live_update(void) {
    pthread_mutex_lock(&g_lock);
    g_force_reload = true;
    bool changed = sync_configs_locked();
    pthread_mutex_unlock(&g_lock);
    if (changed) {
        dec_cache_clear_all();
        atomic_store(&g_gpu_pool_prune_pending, true);
        atomic_store(&g_refresh_pending, true);
    } else {
        // Table unchanged: still prune on UnityMain in case an in-place local file was overwritten;
        // if any slot detaches, EventSystem.Update automatically triggers live scene refresh.
        atomic_store(&g_gpu_pool_prune_pending, true);
    }
}

void livery_notify_race_scene_loading(bool is_grand_festival) {
    if (!g_hooks_installed) return;
    atomic_store(&g_race_is_grand_festival, is_grand_festival);
    // Queue any not-yet-resident textures (both eras when Grand Festival mixes GE + AA)
    prefetch_race_batch(true /*helmets first, then liveries+suits*/);
}

bool livery_install_hooks(const livery_hook_config_t *cfg) {
    if (cfg == NULL) return false;

    if (cfg->media_dir != NULL && cfg->media_dir[0] != '\0') {
        livery_set_media_dir(cfg->media_dir);
    }

    pthread_mutex_lock(&g_lock);
    if (g_hooks_installed) {
        g_force_reload = true;
        bool changed = sync_configs_locked();
        pthread_mutex_unlock(&g_lock);
        if (changed) {
            dec_cache_clear_all();
            atomic_store(&g_gpu_pool_prune_pending, true);
            atomic_store(&g_refresh_pending, true);
        }
        return true;
    }

    uintptr_t base = get_il2cpp_base();
    if (base == 0) {
        pthread_mutex_unlock(&g_lock);
        NLOGE("livery: libil2cpp.so base not found");
        return false;
    }

    install_one(base, cfg->customized_liveries_get_livery_offset,
                (void *) proxy_get_livery, (void **) &g_get_livery_orig,
                &g_get_livery_stub, "livery.GetLivery");
    install_one(base, cfg->save_load_load_set_livery_offset,
                (void *) proxy_load_set_livery, (void **) &g_load_set_livery_orig,
                &g_load_set_livery_stub, "livery.loadSetLivery");
    install_one(base, cfg->save_load_load_custom_helmet_offset,
                (void *) proxy_load_custom_helmet, (void **) &g_load_helmet_orig,
                &g_load_helmet_stub, "livery.loadCustomHelmet");
    install_one(base, cfg->save_load_load_custom_suit_offset,
                (void *) proxy_load_custom_suit, (void **) &g_load_suit_orig,
                &g_load_suit_stub, "livery.loadCustomSuit");
    install_one(base, cfg->player_prefs_has_key_offset,
                (void *) proxy_player_prefs_has_key, (void **) &g_pp_has_key_orig,
                &g_pp_has_key_stub, "livery.ppHasKey");
    install_one(base, cfg->player_prefs_get_int1_offset,
                (void *) proxy_player_prefs_get_int1, (void **) &g_pp_get_int1_orig,
                &g_pp_get_int1_stub, "livery.ppGetInt1");
    install_one(base, cfg->player_prefs_get_int2_offset,
                (void *) proxy_player_prefs_get_int2, (void **) &g_pp_get_int2_orig,
                &g_pp_get_int2_stub, "livery.ppGetInt2");
    install_one(base, cfg->import_export_export_livery_offset,
                (void *) proxy_export_livery, (void **) &g_export_livery_orig,
                &g_export_livery_stub, "livery.ExportLivery");
    install_one(base, cfg->event_system_update_offset,
                (void *) proxy_event_system_update, (void **) &g_event_sys_update_orig,
                &g_event_sys_update_stub, "livery.EventSystemUpdate");
    install_one(base, cfg->input_mgr_focus_offset,
                (void *) proxy_input_mgr_focus, (void **) &g_input_focus_orig,
                &g_input_focus_stub, "livery.InputMgrFocus");
    install_one(base, cfg->car_modifier_start_offset,
                (void *) proxy_car_modifier_start, (void **) &g_car_mod_start_orig,
                &g_car_mod_start_stub, "livery.carModStart");
    install_one(base, cfg->car_modifier_on_destroy_offset,
                (void *) proxy_car_modifier_on_destroy, (void **) &g_car_mod_destroy_orig,
                &g_car_mod_destroy_stub, "livery.carModDestroy");

    // Performance acceleration + persistent GPU pool hooks
    install_one(base, cfg->texture2d_compress_offset,
                (void *) proxy_texture2d_compress, (void **) &g_tex2d_compress_orig,
                &g_tex2d_compress_stub, "livery.Tex2DCompress");
    install_one(base, cfg->texture2d_get_pixels32_offset,
                (void *) proxy_texture2d_get_pixels32, (void **) &g_tex2d_get_pixels32_orig,
                &g_tex2d_get_pixels32_stub, "livery.Tex2DGetPixels32");
    install_one(base, cfg->custom_livery_setter_check_team_colors_offset,
                (void *) proxy_check_custom_team_colors, (void **) &g_cls_check_colors_orig,
                &g_cls_check_colors_stub, "livery.CheckTeamColors");
    install_one(base, cfg->smm_assign_correct_materials_offset,
                (void *) proxy_smm_assign_correct_materials, (void **) &g_smm_assign_orig,
                &g_smm_assign_stub, "livery.AssignCorrectMaterials");
    install_one(base, cfg->smm_resize_texture_offset,
                (void *) proxy_smm_resize_texture, (void **) &g_smm_resize_orig,
                &g_smm_resize_stub, "livery.ResizeTexture");
    install_one(base, cfg->global_vars_load_tga_path_offset,
                (void *) proxy_gv_load_tga_path, (void **) &g_gv_load_tga_orig,
                &g_gv_load_tga_stub, "livery.LoadTGA");
    install_one(base, cfg->unity_object_destroy_1_offset,
                (void *) proxy_object_destroy_1, (void **) &g_obj_destroy_1_orig,
                &g_obj_destroy_1_stub, "livery.ObjDestroy1");
    install_one(base, cfg->unity_texture2d_apply_2_offset,
                (void *) proxy_tex2d_apply_2, (void **) &g_tex2d_apply_2_orig,
                &g_tex2d_apply_2_stub, "livery.Tex2DApply2");

    // Team/driver metadata, official F1 team colors & family-first full-name hooks
    install_one(base, cfg->anagraphic_get_resolved_team_offset,
                (void *) proxy_get_resolved_team, (void **) &g_get_resolved_team_orig,
                &g_get_resolved_team_stub, "livery.GetResolvedTeam");
    install_one(base, cfg->livery_color_mgr_set_team_colors_offset,
                (void *) proxy_set_team_colors, (void **) &g_set_team_colors_orig,
                &g_set_team_colors_stub, "livery.SetTeamColors");
    install_one(base, cfg->cars_menu_change_car_offset,
                (void *) proxy_cars_menu_change_car, (void **) &g_cars_menu_change_car_orig,
                &g_cars_menu_change_car_stub, "livery.CarsMenuChangeCar");
    install_one(base, cfg->cars_menu_refresh_car_name_offset,
                (void *) proxy_cars_menu_refresh_name, (void **) &g_cars_menu_refresh_name_orig,
                &g_cars_menu_refresh_name_stub, "livery.CarsMenuRefreshName");
    install_one(base, cfg->cars_menu_show_drivers_offset,
                (void *) proxy_cars_menu_show_drivers, (void **) &g_cars_menu_show_drivers_orig,
                &g_cars_menu_show_drivers_stub, "livery.CarsMenuShowDrivers");
    install_one(base, cfg->name_displayer_show_name_now_offset,
                (void *) proxy_name_displayer_show, (void **) &g_name_displayer_show_orig,
                &g_name_displayer_show_stub, "livery.NameDisplayerShow");
    install_one(base, cfg->prerun_retrieve_names_offset,
                (void *) proxy_prerun_retrieve_names, (void **) &g_prerun_retrieve_names_orig,
                &g_prerun_retrieve_names_stub, "livery.PrerunRetrieveNames");
    install_one(base, cfg->driver_face_init_driver_offset,
                (void *) proxy_driver_face_init, (void **) &g_driver_face_init_orig,
                &g_driver_face_init_stub, "livery.DriverFaceInit");
    install_one(base, cfg->face_editor_suit_start_offset,
                (void *) proxy_face_editor_suit_start, (void **) &g_face_editor_suit_start_orig,
                &g_face_editor_suit_start_stub, "livery.FaceEditorSuitStart");
    install_one(base, cfg->standings_populate_offset,
                (void *) proxy_standings_populate, (void **) &g_standings_populate_orig,
                &g_standings_populate_stub, "livery.StandingsPopulate");
    install_one(base, cfg->local_mp_select_driver_offset,
                (void *) proxy_local_mp_select_driver, (void **) &g_local_mp_select_driver_orig,
                &g_local_mp_select_driver_stub, "livery.LocalMpSelectDriver");

    g_hooks_installed = true;
    g_force_reload = true;
    sync_configs_locked();
    pthread_mutex_unlock(&g_lock);

    NLOGI("livery: hooks installed (base=0x%" PRIxPTR ", mediaDir=%s, live=%d, accel=%d, gpupool=%d, dual_era=%d, imgdec=%d, meta=%d)",
          base, g_media_dir,
          g_event_sys_update_stub != NULL ? 1 : 0,
          (g_tex2d_compress_stub != NULL && g_smm_assign_stub != NULL && g_gv_load_tga_stub != NULL) ? 1 : 0,
          (g_obj_destroy_1_stub != NULL && g_tex2d_apply_2_stub != NULL) ? 1 : 0,
          device_supports_dual_era_gpu_pool() ? 1 : 0,
          has_aimagedecoder() ? 1 : 0,
          (g_get_resolved_team_stub != NULL && g_set_team_colors_stub != NULL) ? 1 : 0);

    // Kick off low-priority CPU pre-decoding during splash/intro animation (idle window before main menu)
    boot_predecode_initial_era();
    return g_load_set_livery_stub != NULL && g_load_helmet_stub != NULL && g_load_suit_stub != NULL;
}
