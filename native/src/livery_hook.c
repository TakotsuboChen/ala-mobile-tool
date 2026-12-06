#include "livery_hook.h"
#include "aliv_crypto.h"
#include "crash_hook.h"
#include "native_log.h"
#include "shadowhook.h"

#include <ctype.h>
#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#define MAX_TEAMS            32
#define MAX_DRIVERS          64
#define MAX_JSON_FILE_BYTES  (1024 * 1024)
#define MAX_ALIV_FILE_BYTES  (20 * 1024 * 1024)
#define MAX_RAW_IMG_BYTES    (64 * 1024 * 1024)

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

typedef struct {
    bool    active;
    bool    is_raw;
    int32_t id;
    int32_t paint_metallic;
    int32_t finish_matte;
    char    blob_rel[256];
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

// ═══════════════════════════════════════════════════════════════════════════
// Global State
// ═══════════════════════════════════════════════════════════════════════════

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static bool            g_hooks_installed = false;
static char            g_media_dir[512] = "/sdcard/Android/media/com.Takotsubo.AlamobileFormula";
static bool            g_force_reload = true;

static livery_table_t  g_trial_tbl;
static livery_table_t  g_equip_tbl;
static file_stat_sig_t g_trial_sig;
static file_stat_sig_t g_equip_sig;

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

static atomic_bool     g_refresh_pending = false;
static atomic_bool     g_focus_check_pending = false;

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
static void *g_tex2d_klass = NULL;
static void *g_tex2d_ctor_wh_mi = NULL;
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
        if (g_tex2d_klass == NULL) {
            g_tex2d_klass = g_class_from_name(img, "UnityEngine", "Texture2D");
        }
        if (g_imgconv_klass == NULL) {
            g_imgconv_klass = g_class_from_name(img, "UnityEngine", "ImageConversion");
        }
        if (g_byte_klass && g_tex2d_klass && g_imgconv_klass) break;
    }

    if (g_tex2d_klass != NULL && g_tex2d_ctor_wh_mi == NULL) {
        g_tex2d_ctor_wh_mi = g_class_get_method(g_tex2d_klass, ".ctor", 2);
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
    if (flen < 5) return false;
    return strcmp(fname + flen - 4, ".png") == 0 || strcmp(fname + flen - 4, ".jpg") == 0;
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
            char blob_rel[256] = {0};
            int32_t id = -1;
            int32_t paint = 0;
            int32_t finish = 0;

            if (json_extract_string(obj_start, obj_end, "slot_type", slot_type, sizeof(slot_type)) &&
                json_extract_string(obj_start, obj_end, "blob_rel", blob_rel, sizeof(blob_rel)) &&
                json_extract_int(obj_start, obj_end, "car_or_driver_id", &id)) {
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
                entry.is_raw = is_raw;
                entry.id = id;
                entry.paint_metallic = paint;
                entry.finish_matte = finish;
                snprintf(entry.blob_rel, sizeof(entry.blob_rel), "%s", blob_rel);

                if (strcmp(slot_type, "livery") == 0) {
                    if (id >= 0 && id < MAX_TEAMS) tbl->livery[id] = entry;
                } else if (strcmp(slot_type, "suit") == 0) {
                    if (id >= 0 && id < MAX_TEAMS) tbl->suit[id] = entry;
                } else if (strcmp(slot_type, "helmet_1") == 0 ||
                           strcmp(slot_type, "helmet_2") == 0 ||
                           strcmp(slot_type, "helmet") == 0) {
                    if (id >= 0 && id < MAX_DRIVERS) tbl->helmet[id] = entry;
                }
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
        if ((g_trial_sig.last_checked && trial_sig_diff) || tbl_diff) {
            changed = true;
        }
        g_trial_sig = cur_trial;
        NLOGI("livery: trial config synced (exists=%d active=%d)", cur_trial.existed ? 1 : 0, count_active_slots(&g_trial_tbl));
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
        if ((g_equip_sig.last_checked && equip_sig_diff) || tbl_diff) {
            changed = true;
        }
        g_equip_sig = cur_equip;
        NLOGI("livery: equipped config synced (exists=%d active=%d)", cur_equip.existed ? 1 : 0, count_active_slots(&g_equip_tbl));
    }

    g_force_reload = false;
    return changed;
}

static bool find_slot(slot_kind_t kind, int32_t id, livery_slot_t *out, char *media_dir_out, size_t media_dir_cap) {
    bool found = false;
    pthread_mutex_lock(&g_lock);
    sync_configs_locked();

    const livery_slot_t *t = NULL;
    const livery_slot_t *e = NULL;
    if (kind == SLOT_KIND_LIVERY && id >= 0 && id < MAX_TEAMS) {
        t = &g_trial_tbl.livery[id];
        e = &g_equip_tbl.livery[id];
    } else if (kind == SLOT_KIND_SUIT && id >= 0 && id < MAX_TEAMS) {
        t = &g_trial_tbl.suit[id];
        e = &g_equip_tbl.suit[id];
    } else if (kind == SLOT_KIND_HELMET && id >= 0 && id < MAX_DRIVERS) {
        t = &g_trial_tbl.helmet[id];
        e = &g_equip_tbl.helmet[id];
    }

    const livery_slot_t *pick = (t != NULL && t->active) ? t : ((e != NULL && e->active) ? e : NULL);
    if (pick != NULL) {
        found = true;
        if (out != NULL) *out = *pick;
        if (media_dir_out != NULL && media_dir_cap > 0) {
            snprintf(media_dir_out, media_dir_cap, "%s", g_media_dir);
        }
    }
    pthread_mutex_unlock(&g_lock);
    return found;
}

static bool has_any_protected_slot(void) {
    pthread_mutex_lock(&g_lock);
    sync_configs_locked();
    int total = count_protected_slots(&g_trial_tbl) + count_protected_slots(&g_equip_tbl);
    pthread_mutex_unlock(&g_lock);
    return total > 0;
}

// ═══════════════════════════════════════════════════════════════════════════
// .aliv Decrypt & Local Raw Image -> UnityEngine.Texture2D Construction
// ═══════════════════════════════════════════════════════════════════════════

static void *load_slot_as_texture(const char *media_dir, const livery_slot_t *slot) {
    if (media_dir == NULL || slot == NULL || !slot->active) return NULL;

    char full_path[800];
    snprintf(full_path, sizeof(full_path), "%s/%s", media_dir, slot->blob_rel);

    FILE *f = fopen(full_path, "rb");
    if (f == NULL) {
        NLOGW("livery: missing blob file %s", full_path);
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

    // markNonReadable = false，确保后续 AssignCorrectMaterials.GetPixels32() 可读。
    uint8_t mark_non_readable = 0;
    void *load_args[3] = { tex, byte_arr, &mark_non_readable };
    exc = NULL;
    void *ret_box = g_runtime_invoke(g_loadimage_3_mi, NULL, load_args, &exc);

    // 仅对 .aliv 加密资源擦除托管 byte[] 内的 PNG 明文字节流。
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

static bool match_player_prefs_slot(void *il2cpp_str) {
    if (il2cpp_str == NULL) return false;
    int32_t len = *(int32_t *) ((uint8_t *) il2cpp_str + IL2CPP_STRING_LEN_OFF);
    if (len < 5 || len > 12) return false;

    const uint16_t *chars = (const uint16_t *) ((const uint8_t *) il2cpp_str + IL2CPP_STRING_CHARS_OFF);
    char ascii[16];
    for (int32_t i = 0; i < len; i++) {
        uint16_t ch = chars[i];
        if (ch > 0x7F) return false;
        ascii[i] = (char) ch;
    }
    ascii[len] = '\0';

    if (strncmp(ascii, "helmet", 6) == 0 && ascii[6] != '\0') {
        const char *num = ascii + 6;
        for (const char *p = num; *p; p++) {
            if (!isdigit((unsigned char) *p)) return false;
        }
        int32_t driver_id = (int32_t) strtol(num, NULL, 10);
        return find_slot(SLOT_KIND_HELMET, driver_id, NULL, NULL, 0);
    }

    if (strncmp(ascii, "suit", 4) == 0 && ascii[4] != '\0') {
        const char *num = ascii + 4;
        for (const char *p = num; *p; p++) {
            if (!isdigit((unsigned char) *p)) return false;
        }
        int32_t team_id = (int32_t) strtol(num, NULL, 10);
        return find_slot(SLOT_KIND_SUIT, team_id, NULL, NULL, 0);
    }

    return false;
}

// ═══════════════════════════════════════════════════════════════════════════
// Hook Proxies
// ═══════════════════════════════════════════════════════════════════════════

static void *proxy_get_livery(void *self, int32_t team_id, void *mi) {
    livery_slot_t slot;
    if (find_slot(SLOT_KIND_LIVERY, team_id, &slot, NULL, 0) &&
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
    if (find_slot(SLOT_KIND_LIVERY, which_car, &slot, media_dir, sizeof(media_dir))) {
        void *tex = load_slot_as_texture(media_dir, &slot);
        if (tex != NULL) {
            if (paint != NULL) *paint = slot.paint_metallic;
            if (finish != NULL) *finish = slot.finish_matte;
            return tex;
        }
    }
    return g_load_set_livery_orig(which_car, paint, finish, mi);
}

static void *proxy_load_custom_helmet(int32_t driver_id, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    if (find_slot(SLOT_KIND_HELMET, driver_id, &slot, media_dir, sizeof(media_dir))) {
        void *tex = load_slot_as_texture(media_dir, &slot);
        if (tex != NULL) return tex;
    }
    return g_load_helmet_orig(driver_id, mi);
}

static void *proxy_load_custom_suit(int32_t team_id, void *mi) {
    livery_slot_t slot;
    char media_dir[512];
    if (find_slot(SLOT_KIND_SUIT, team_id, &slot, media_dir, sizeof(media_dir))) {
        void *tex = load_slot_as_texture(media_dir, &slot);
        if (tex != NULL) return tex;
    }
    return g_load_suit_orig(team_id, mi);
}

static uint8_t proxy_player_prefs_has_key(void *key_str, void *mi) {
    if (match_player_prefs_slot(key_str)) return 1;
    return g_pp_has_key_orig(key_str, mi);
}

static int32_t proxy_player_prefs_get_int1(void *key_str, void *mi) {
    if (match_player_prefs_slot(key_str)) return 2;
    return g_pp_get_int1_orig(key_str, mi);
}

static int32_t proxy_player_prefs_get_int2(void *key_str, int32_t def_val, void *mi) {
    if (match_player_prefs_slot(key_str)) return 2;
    return g_pp_get_int2_orig(key_str, def_val, mi);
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

    void    *fld_gv_race_mode;
    void    *fld_gv_current_driver;
    void    *fld_gv_champ_data;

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
} g_u = { .off_cls_car_def = -1, .off_du_current_team = -1, .off_du_drivers_bodies = -1,
          .off_ec_driver_num = -1, .off_ec_helmets = -1, .off_ec_custom_suit = -1, .off_ec_custom_helmet = -1,
          .off_da_custom_suit = -1, .off_da_custom_helmet = -1,
          .off_smm_custom_suits = -1, .off_smm_custom_liveries = -1,
          .off_rlc_livery_parts = -1, .off_rlc_driver_parts = -1,
          .off_sch_std_helmet = -1, .off_sch_cust_helmet = -1, .off_sch_switch_helmet = -1, .off_sch_cust_tex = -1,
          .off_cm_safety_car = -1, .off_cm_car_number = -1, .off_cm_playercar = -1,
          .off_cm_helmet_go = -1, .off_cm_cust_tex = -1, .off_cm_switch_helmet = -1,
          .off_cd_current_driver = -1 };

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
        if (!g_u.smm_cls)           g_u.smm_cls           = g_class_from_name(img, "", "sharedMaterialsManager");
        if (!g_u.rlc_cls)           g_u.rlc_cls           = g_class_from_name(img, "", "raceLiveryCustomizer");
        if (!g_u.set_helmet_cls)    g_u.set_helmet_cls    = g_class_from_name(img, "", "SetCustomHelmet");
        if (!g_u.car_mod_cls)       g_u.car_mod_cls       = g_class_from_name(img, "", "carModifier");
        if (!g_u.global_vars_cls)   g_u.global_vars_cls   = g_class_from_name(img, "", "GlobalVariables");
        if (!g_u.champ_data_cls)    g_u.champ_data_cls    = g_class_from_name(img, "", "ChampionshipData");
        if (!g_u.save_load_cls)     g_u.save_load_cls     = g_class_from_name(img, "", "SaveLoadManager");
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

    g_u.attempted = true;
    g_u.ready = g_u.obj_find_objects_mi && g_u.obj_destroy_mi && g_u.obj_op_implicit_mi &&
                g_u.go_set_active_mi && g_u.go_active_hier_mi && g_u.go_get_component_mi &&
                g_u.comp_get_go_mi && g_u.comp_get_tr_mi && g_u.mat_set_texture_mi;

    NLOGI("livery: scene API resolved (ready=%d, cm_off=%d/%d/%d)",
          g_u.ready ? 1 : 0, g_u.off_cm_car_number, g_u.off_cm_helmet_go, g_u.off_cm_switch_helmet);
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

static bool is_driver_helmet_custom(int32_t driver_id) {
    if (find_slot(SLOT_KIND_HELMET, driver_id, NULL, NULL, 0)) {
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

static void refresh_live_scene_liveries_on_unity_main(void) {
    if (!ensure_unity_scene_api()) return;
    int n_cls = refresh_custom_livery_setters();
    int n_du  = refresh_drivers_updaters();
    int n_ec  = refresh_enable_cars();
    int n_da  = refresh_driver_appearances();
    int n_smm = refresh_shared_materials_managers();
    int n_sch = refresh_set_custom_helmets();
    int n_cm  = refresh_car_modifiers();
    NLOGI("livery: live scene refreshed (cls=%d du=%d ec=%d da=%d smm=%d sch=%d cm=%d)",
          n_cls, n_du, n_ec, n_da, n_smm, n_sch, n_cm);
}

static void proxy_event_system_update(void *self, void *mi) {
    g_event_sys_update_orig(self, mi);

    static bool s_in_refresh = false;
    if (s_in_refresh) return;

    if (atomic_exchange(&g_focus_check_pending, false)) {
        pthread_mutex_lock(&g_lock);
        bool changed = sync_configs_locked();
        pthread_mutex_unlock(&g_lock);
        if (changed) {
            atomic_store(&g_refresh_pending, true);
        }
    }

    if (atomic_exchange(&g_refresh_pending, false)) {
        s_in_refresh = true;
        refresh_live_scene_liveries_on_unity_main();
        s_in_refresh = false;
    }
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
    pthread_mutex_unlock(&g_lock);
}

void livery_reload_configs(void) {
    pthread_mutex_lock(&g_lock);
    g_force_reload = true;
    bool changed = sync_configs_locked();
    pthread_mutex_unlock(&g_lock);
    if (changed) {
        atomic_store(&g_refresh_pending, true);
    }
}

void livery_notify_live_update(void) {
    pthread_mutex_lock(&g_lock);
    g_force_reload = true;
    sync_configs_locked();
    pthread_mutex_unlock(&g_lock);
    atomic_store(&g_refresh_pending, true);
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

    g_hooks_installed = true;
    g_force_reload = true;
    sync_configs_locked();
    pthread_mutex_unlock(&g_lock);

    NLOGI("livery: hooks installed (base=0x%" PRIxPTR ", mediaDir=%s, live=%d)",
          base, g_media_dir, g_event_sys_update_stub != NULL ? 1 : 0);
    return g_load_set_livery_stub != NULL && g_load_helmet_stub != NULL && g_load_suit_stub != NULL;
}
