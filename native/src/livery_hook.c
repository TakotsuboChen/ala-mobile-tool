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

// ═══════════════════════════════════════════════════════════════════════════
// IL2CPP Dynamic Exports & Reflection
// ═══════════════════════════════════════════════════════════════════════════

typedef void *(*il2cpp_domain_get_t)(void);
typedef const void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(const void *assembly);
typedef void *(*il2cpp_get_corlib_t)(void);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_method_from_name_t)(void *klass, const char *name, int argc);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);
typedef void *(*il2cpp_object_new_t)(void *klass);
typedef void *(*il2cpp_array_new_t)(void *element_type_info, uintptr_t length);
typedef void *(*il2cpp_string_new_t)(const char *str);

static il2cpp_domain_get_t                 g_domain_get = NULL;
static il2cpp_domain_get_assemblies_t      g_domain_get_assemblies = NULL;
static il2cpp_assembly_get_image_t         g_assembly_get_image = NULL;
static il2cpp_get_corlib_t                 g_get_corlib = NULL;
static il2cpp_class_from_name_t            g_class_from_name = NULL;
static il2cpp_class_get_method_from_name_t g_class_get_method = NULL;
static il2cpp_runtime_invoke_t             g_runtime_invoke = NULL;
static il2cpp_object_new_t                 g_object_new = NULL;
static il2cpp_array_new_t                  g_array_new = NULL;
static il2cpp_string_new_t                 g_string_new = NULL;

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
    if (g_string_new != NULL && g_runtime_invoke != NULL && g_object_new != NULL && g_array_new != NULL) {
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
        sig->size = st.st_size;
        sig->mtime_sec = (int64_t) st.st_mtim.tv_sec;
        sig->mtime_nsec = (int64_t) st.st_mtim.tv_nsec;
        return true;
    }
    sig->last_checked = true;
    sig->existed = false;
    sig->size = 0;
    sig->mtime_sec = 0;
    sig->mtime_nsec = 0;
    return false;
}

static bool sig_changed(const file_stat_sig_t *a, const file_stat_sig_t *b) {
    if (!a->last_checked) return true;
    return a->existed != b->existed || a->size != b->size ||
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

static void sync_configs_locked(void) {
    char trial_path[600];
    char equip_path[600];
    snprintf(trial_path, sizeof(trial_path), "%s/liveries/trial_override.json", g_media_dir);
    snprintf(equip_path, sizeof(equip_path), "%s/liveries/active_equipped.json", g_media_dir);

    file_stat_sig_t cur_trial;
    memset(&cur_trial, 0, sizeof(cur_trial));
    stat_file_sig(trial_path, &cur_trial);
    if (g_force_reload || sig_changed(&g_trial_sig, &cur_trial)) {
        if (cur_trial.existed) {
            parse_table_from_file(trial_path, &g_trial_tbl, false);
        } else {
            memset(&g_trial_tbl, 0, sizeof(g_trial_tbl));
        }
        g_trial_sig = cur_trial;
        NLOGI("livery: trial config synced (exists=%d active=%d)", cur_trial.existed ? 1 : 0, count_active_slots(&g_trial_tbl));
    }

    file_stat_sig_t cur_equip;
    memset(&cur_equip, 0, sizeof(cur_equip));
    stat_file_sig(equip_path, &cur_equip);
    if (g_force_reload || sig_changed(&g_equip_sig, &cur_equip)) {
        if (cur_equip.existed) {
            parse_table_from_file(equip_path, &g_equip_tbl, true);
        } else {
            memset(&g_equip_tbl, 0, sizeof(g_equip_tbl));
        }
        g_equip_sig = cur_equip;
        NLOGI("livery: equipped config synced (exists=%d active=%d)", cur_equip.existed ? 1 : 0, count_active_slots(&g_equip_tbl));
    }

    g_force_reload = false;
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
    sync_configs_locked();
    pthread_mutex_unlock(&g_lock);
}

bool livery_install_hooks(const livery_hook_config_t *cfg) {
    if (cfg == NULL) return false;

    if (cfg->media_dir != NULL && cfg->media_dir[0] != '\0') {
        livery_set_media_dir(cfg->media_dir);
    }

    pthread_mutex_lock(&g_lock);
    if (g_hooks_installed) {
        g_force_reload = true;
        sync_configs_locked();
        pthread_mutex_unlock(&g_lock);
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

    g_hooks_installed = true;
    g_force_reload = true;
    sync_configs_locked();
    pthread_mutex_unlock(&g_lock);

    NLOGI("livery: hooks installed (base=0x%" PRIxPTR ", mediaDir=%s)", base, g_media_dir);
    return g_load_set_livery_stub != NULL && g_load_helmet_stub != NULL && g_load_suit_stub != NULL;
}
