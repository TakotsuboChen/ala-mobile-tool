// ═══════════════════════════════════════════════════════════════════════════
// dlc_guard_hook.c — 修复 DLC 更新检查超时卡加载（enableFixDlcStuck）
//
// ── 8.1.0 (200151) 完整因果链（反汇编实证）──
//
//   1) IntroLogoManager.<LoadSequence>d__15.MoveNext() @ RVA 0x1AD6D84
//      相比 8.0.6 的 StartCoroutine+轮询，8.1.0 改为在 state 4..7 顺序
//      `yield return` 四个子协程：
//        state 4 → 5 : AddressablesCatalogManager.SynchronizeCatalogs(false)
//        state 5 → 6 : DLCNotificationManager.CheckForNewDLCs()
//        state 6 → 7 : CarsDLCManager.CheckAndUpdateInstalledDLCs()
//        state 7 → 8 : TracksDLCManager.CheckAndUpdateInstalledDLCs()
//        state 8 / 9 : while (CarsDLCManager.IsSynchronizing(+0x48)) yield return null;
//      在 state 4..7 yield 期间外层 LoadSequence.MoveNext() 挂起，仅靠状态 8/9
//      已无法拦截子协程内部 HTTP 请求的无限等待。
//
//   2) split_UnityDataAssetPack/assets/aa/settings.json 中
//      `m_CatalogRequestsTimeout = 0`，InitializationOperation.Execute(0x31b1504)
//      直接内联写入 AddressablesImpl+0x20；而 set_CatalogRequestsTimeout(0x3199A04)
//      函数体仅 8 字节且全 .so 0 调用方（紧邻 get_SceneOperationCount @ +0x8）。
//      所有 Addressables HTTP 请求（TextDataProvider / BinaryDataProvider /
//      BundledCatalog / AssetBundleResource）全部汇入单一静态入口：
//        WebRequestQueue.QueueRequest(UnityWebRequest request) @ RVA 0x322DE78
//      目录 hash/json 等非 `.bundle` 请求因此 timeout==0 永久挂死。
//
// ── 防护策略（两层有效 hook + 安全考量）──
//   ① hook `WebRequestQueue.QueueRequest(UnityWebRequest)` (0x322DE78, 264B)：
//      开关开启时调用 `UnityWebRequest.get_url()` (0x35713A8 ICall thunk)，
//      对非 `.bundle` 元数据请求（如 catalog_*.hash / catalog_*.json）调用
//      `UnityWebRequest.set_timeout(10)` (0x3571960)，防止 CDN/DNS 悬死；
//      大体积 `.bundle` 下载保持原生策略以免慢网下载 110MB 资产包被误掐断。
//   ② hook `IntroLogoManager.<LoadSequence>d__15.MoveNext()` (0x1AD6D84)：
//      保留 state 8 / 9 的 CarsDLCManager.IsSynchronizing(+0x48) >3s 卡死兜底
//      （0x4C progress < 0.3f 时清零 IsSynchronizing 放行主场景）。
//   ⚠️ 不对 8 字节的 AddressablesImpl.set_CatalogRequestsTimeout(0x3199A04) 打
//      inline hook：目标函数过短且全 .so 零调用，inline 覆盖会伤及相邻函数。
// ═══════════════════════════════════════════════════════════════════════════
#include "dlc_guard_hook.h"
#include "native_log.h"
#include "crash_hook.h"
#include <ctype.h>
#include <inttypes.h>
#include <link.h>
#include <pthread.h>
#include <string.h>
#include <time.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

#include "shadowhook.h"

// ── 卡死与网络超时参数 ─────────────────────────────────────────────────────
#define DLC_CATALOG_TIMEOUT_SEC 10
#define DLC_STUCK_TIMEOUT_MS    3000
#define DLC_PROGRESS_CHECK_MAX  0.3f

// ── IL2CPP 字符串布局（用于 UnityWebRequest.get_url）───────────────────────
#define IL2CPP_STRING_LEN_OFF   0x10
#define IL2CPP_STRING_CHARS_OFF 0x14

// ── IL2CPP 字段偏移（8.1.0 / 200151，来自 dump.cs）───────────────────────
// IntroLogoManager.<LoadSequence>d__15
#define OFF_SM_STATE        0x10   // int  <>1__state
#define OFF_SM_DLC_MANAGER  0x28   // CarsDLCManager* <dlcManager>5__2
// CarsDLCManager (TypeDefIndex: 14)
#define OFF_MGR_IS_SYNC     0x48   // bool  <IsSynchronizing>k__BackingField
#define OFF_MGR_PROGRESS    0x4C   // float <SynchronizationProgress>k__BackingField

// 8.1.0 LoadSequence 里 `while (dlcManager.IsSynchronizing)` 对应 state 8 与 9
#define SM_STATE_WAIT_DLC_MIN 8
#define SM_STATE_WAIT_DLC_MAX 9

// ── TrackDLCManifest / List<TrackData> / TrackData（来自 8.1.0 il2cpp.h）───
#define OFF_MANIFEST_TRACKS   0x20   // List<TrackData>* tracks
#define OFF_LIST_ITEMS        0x10   // TrackData[] _items
#define OFF_LIST_SIZE         0x18   // int32_t _size
#define OFF_ARRAY_MAX_LEN     0x18   // il2cpp_array_size_t max_length
#define OFF_ARRAY_ELEMENTS    0x20   // void* elements[0]
#define OFF_TRACK_SCENE_NAME  0x30   // System.String* sceneName

// ── Addressables DLC 场景名登记表（防 8.1.0 暂停重开竞态闪退）──────────────
#define DLC_SCENE_MAX         32
#define DLC_SCENE_NAME_MAX    96

typedef struct {
    int32_t len;
    uint16_t chars[DLC_SCENE_NAME_MAX];
} dlc_scene_entry_t;

static pthread_mutex_t g_dlc_scene_lock = PTHREAD_MUTEX_INITIALIZER;
static dlc_scene_entry_t g_dlc_scenes[DLC_SCENE_MAX];
static int g_dlc_scene_count = 0;
static bool g_dlc_scene_overflow_logged = false;

static dlc_guard_hook_config_t g_config = {0};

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

static void *g_move_next_stub = NULL;
static void *g_move_next_orig = NULL;
static void *g_queue_request_stub = NULL;
static void *g_queue_request_orig = NULL;
static void *g_can_streamed_stub = NULL;
static void *g_can_streamed_orig = NULL;
static void *g_register_track_dlc_stub = NULL;
static void *g_register_track_dlc_orig = NULL;
static volatile int g_hooks_installed = 0;

// UnityWebRequest 辅助函数（仅在 Unity 主线程 QueueRequest 内调用，x2=NULL 安全）
typedef void *(*uwr_get_url_fn_t)(void *request, const void *method_info);
typedef void (*uwr_set_timeout_fn_t)(void *request, int32_t value, const void *method_info);
static uwr_get_url_fn_t g_uwr_get_url = NULL;
static uwr_set_timeout_fn_t g_uwr_set_timeout = NULL;

// 运行时开关（单一事实源，禁止恢复 `|| g_config.*`）
static volatile int g_fix_active = 0;
static int64_t g_stuck_since_ms = 0;
static int g_queue_log_count = 0;

static int64_t monotonic_ms(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return (int64_t) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void read_il2cpp_ascii(void *str_obj, char *out, size_t out_cap) {
    if (out == NULL || out_cap == 0) return;
    out[0] = '\0';
    if (str_obj == NULL) return;
    int32_t len = *(int32_t *) ((uintptr_t) str_obj + IL2CPP_STRING_LEN_OFF);
    if (len <= 0 || len > 2048) return;
    const uint16_t *chars = (const uint16_t *) ((uintptr_t) str_obj + IL2CPP_STRING_CHARS_OFF);
    size_t n = (size_t) len < (out_cap - 1) ? (size_t) len : (out_cap - 1);
    for (size_t i = 0; i < n; i++) {
        uint16_t ch = chars[i];
        out[i] = (ch >= 0x20 && ch < 0x7F) ? (char) ch : '?';
    }
    out[n] = '\0';
}

static bool read_il2cpp_utf16(void *str_obj, dlc_scene_entry_t *out) {
    if (str_obj == NULL || out == NULL) return false;
    int32_t len = *(int32_t *) ((uintptr_t) str_obj + IL2CPP_STRING_LEN_OFF);
    if (len <= 0 || len > DLC_SCENE_NAME_MAX) return false;
    const void *chars = (const void *) ((uintptr_t) str_obj + IL2CPP_STRING_CHARS_OFF);
    memcpy(out->chars, chars, (size_t) len * sizeof(uint16_t));
    out->len = len;
    return true;
}

static bool find_dlc_scene_locked(const dlc_scene_entry_t *key) {
    for (int i = 0; i < g_dlc_scene_count; i++) {
        const dlc_scene_entry_t *e = &g_dlc_scenes[i];
        if (e->len == key->len &&
            memcmp(e->chars, key->chars, (size_t) key->len * sizeof(uint16_t)) == 0) {
            return true;
        }
    }
    return false;
}

static void record_dlc_scene(void *str_obj, const char *source) {
    dlc_scene_entry_t key;
    if (!read_il2cpp_utf16(str_obj, &key)) return;

    bool added = false;
    bool overflow = false;
    int total = 0;

    pthread_mutex_lock(&g_dlc_scene_lock);
    if (!find_dlc_scene_locked(&key)) {
        if (g_dlc_scene_count < DLC_SCENE_MAX) {
            g_dlc_scenes[g_dlc_scene_count++] = key;
            added = true;
            total = g_dlc_scene_count;
        } else if (!g_dlc_scene_overflow_logged) {
            g_dlc_scene_overflow_logged = true;
            overflow = true;
        }
    }
    pthread_mutex_unlock(&g_dlc_scene_lock);

    if (added) {
        char ascii[128] = {0};
        read_il2cpp_ascii(str_obj, ascii, sizeof(ascii));
        LOGI("dlc_guard: tracked addressable scene '%s' (%s, total=%d)",
             ascii[0] ? ascii : "?", source, total);
    } else if (overflow) {
        LOGW("dlc_guard: addressable scene table full (%d)", DLC_SCENE_MAX);
    }
}

static bool is_dlc_scene(void *str_obj) {
    dlc_scene_entry_t key;
    if (!read_il2cpp_utf16(str_obj, &key)) return false;

    pthread_mutex_lock(&g_dlc_scene_lock);
    bool hit = find_dlc_scene_locked(&key);
    pthread_mutex_unlock(&g_dlc_scene_lock);
    return hit;
}

// GameDatabase.RegisterTrackDLC(TrackDLCManifest manifest)
static bool proxy_register_track_dlc(void *this_db, void *manifest, void *method_info) {
    typedef bool (*t)(void *, void *, void *);
    bool ok = ((t) g_register_track_dlc_orig)(this_db, manifest, method_info);
    if (manifest == NULL) {
        return ok;
    }

    void *list = *(void **) ((uint8_t *) manifest + OFF_MANIFEST_TRACKS);
    if (list == NULL) {
        return ok;
    }

    void *items = *(void **) ((uint8_t *) list + OFF_LIST_ITEMS);
    int32_t size = *(int32_t *) ((uint8_t *) list + OFF_LIST_SIZE);
    if (items == NULL || size <= 0) {
        return ok;
    }

    uint64_t max_len = *(uint64_t *) ((uint8_t *) items + OFF_ARRAY_MAX_LEN);
    int32_t count = ((uint64_t) size <= max_len) ? size : (int32_t) max_len;
    if (count > 256) count = 256;

    for (int32_t i = 0; i < count; i++) {
        void *td = *(void **) ((uint8_t *) items + OFF_ARRAY_ELEMENTS + (size_t) i * sizeof(void *));
        if (td == NULL) continue;
        void *scene_str = *(void **) ((uint8_t *) td + OFF_TRACK_SCENE_NAME);
        record_dlc_scene(scene_str, "RegisterTrackDLC");
    }
    return ok;
}

// UnityEngine.Application.CanStreamedLevelBeLoaded(string levelName)
// 全游戏仅 loaderHandler.<LoadYourAsyncScene>d__8 单点调用：对已登记的
// Addressables DLC 场景强制返回 false，避免热重开竞态时误走 LoadBuiltInScene。
static bool proxy_can_streamed_level_be_loaded(void *level_name, void *method_info) {
    typedef bool (*t)(void *, void *);
    bool native_ok = ((t) g_can_streamed_orig)(level_name, method_info);
    if (level_name == NULL) {
        return native_ok;
    }

    if (!native_ok) {
        record_dlc_scene(level_name, "CanStreamed=false");
        return false;
    }

    if (is_dlc_scene(level_name)) {
        char ascii[128] = {0};
        read_il2cpp_ascii(level_name, ascii, sizeof(ascii));
        LOGI("dlc_guard: CanStreamedLevelBeLoaded('%s')=true -> false (route via Addressables)",
             ascii[0] ? ascii : "?");
        return false;
    }

    return true;
}

// 判定 URL 路径是否以 `.bundle` 结尾（忽略 `?query` / `#fragment`）。
static bool is_bundle_url(const char *url) {
    if (url == NULL || url[0] == '\0') return false;
    const char *end = url;
    while (*end != '\0' && *end != '?' && *end != '#') {
        end++;
    }
    size_t path_len = (size_t) (end - url);
    const char suffix[] = ".bundle";
    size_t suf_len = sizeof(suffix) - 1;
    if (path_len < suf_len) return false;
    const char *tail = end - suf_len;
    for (size_t i = 0; i < suf_len; i++) {
        if (tolower((unsigned char) tail[i]) != suffix[i]) {
            return false;
        }
    }
    return true;
}

// WebRequestQueue.QueueRequest(UnityWebRequest request)
static void *proxy_queue_request(void *request, void *method_info) {
    typedef void *(*t)(void *, void *);
    if (g_fix_active && request != NULL && g_uwr_set_timeout != NULL) {
        char url_buf[192] = {0};
        if (g_uwr_get_url != NULL) {
            void *url_str = g_uwr_get_url(request, NULL);
            read_il2cpp_ascii(url_str, url_buf, sizeof(url_buf));
        }
        bool is_bundle = is_bundle_url(url_buf);
        if (!is_bundle) {
            g_uwr_set_timeout(request, DLC_CATALOG_TIMEOUT_SEC, NULL);
            if (g_queue_log_count < 16) {
                g_queue_log_count++;
                LOGI("dlc_guard: QueueRequest timeout=%ds for metadata url='%s'",
                     DLC_CATALOG_TIMEOUT_SEC, url_buf[0] ? url_buf : "?");
            }
        } else if (g_queue_log_count < 16) {
            g_queue_log_count++;
            LOGI("dlc_guard: QueueRequest pass-through bundle url='%s'",
                 url_buf[0] ? url_buf : "?");
        }
    }
    return ((t) g_queue_request_orig)(request, method_info);
}

// IntroLogoManager.<LoadSequence>d__15.MoveNext()
static bool proxy_move_next(void *this_sm) {
    typedef bool (*t)(void *);
    bool result = ((t) g_move_next_orig)(this_sm);

    if (!result) {
        g_stuck_since_ms = 0;
        return false;
    }

    if (!g_fix_active || this_sm == NULL) {
        g_stuck_since_ms = 0;
        return true;
    }

    int state = *(int *) ((uint8_t *) this_sm + OFF_SM_STATE);
    if (state < SM_STATE_WAIT_DLC_MIN || state > SM_STATE_WAIT_DLC_MAX) {
        g_stuck_since_ms = 0;
        return true;
    }

    void *mgr = *(void **) ((uint8_t *) this_sm + OFF_SM_DLC_MANAGER);
    if (mgr == NULL) {
        g_stuck_since_ms = 0;
        return true;
    }

    bool is_sync = *(volatile bool *) ((uint8_t *) mgr + OFF_MGR_IS_SYNC);
    if (!is_sync) {
        g_stuck_since_ms = 0;
        return true;
    }

    float progress = *(volatile float *) ((uint8_t *) mgr + OFF_MGR_PROGRESS);
    if (progress >= DLC_PROGRESS_CHECK_MAX) {
        g_stuck_since_ms = 0;
        return true;
    }

    int64_t now = monotonic_ms();
    if (g_stuck_since_ms == 0) {
        g_stuck_since_ms = now;
        return true;
    }
    int64_t elapsed = now - g_stuck_since_ms;
    if (elapsed < DLC_STUCK_TIMEOUT_MS) {
        return true;
    }

    *(volatile bool *) ((uint8_t *) mgr + OFF_MGR_IS_SYNC) = false;
    LOGI("dlc_guard: stuck in sync loop for %" PRId64 "ms "
         "(progress=%.3f state=%d) → cleared IsSynchronizing, main scene will load",
         elapsed, progress, state);
    g_stuck_since_ms = 0;
    return true;
}

bool dlc_guard_install_hooks(const dlc_guard_hook_config_t *config) {
    if (config) {
        g_config = *config;
    }
    g_fix_active = g_config.enable_fix_dlc_stuck ? 1 : 0;

    if (g_hooks_installed) {
        return true;
    }

    if (g_config.intro_load_sequence_move_next_offset == 0 &&
        g_config.web_request_queue_request_offset == 0 &&
        g_config.application_can_streamed_level_be_loaded_offset == 0 &&
        g_config.game_database_register_track_dlc_offset == 0) {
        LOGE("DLC guard hook skipped: all offsets are 0");
        return false;
    }

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("Failed to locate libil2cpp.so base address for DLC guard hook");
        return false;
    }

    if (g_config.unity_web_request_get_url_offset != 0) {
        g_uwr_get_url = (uwr_get_url_fn_t) (base + g_config.unity_web_request_get_url_offset);
    }
    if (g_config.unity_web_request_set_timeout_offset != 0) {
        g_uwr_set_timeout = (uwr_set_timeout_fn_t) (base + g_config.unity_web_request_set_timeout_offset);
    }

    bool any_hooked = false;

    if (g_config.web_request_queue_request_offset != 0 && g_uwr_set_timeout != NULL) {
        uintptr_t qr_target = base + g_config.web_request_queue_request_offset;
        g_queue_request_stub = shadowhook_hook_sym_addr(
                (void *) qr_target,
                (void *) proxy_queue_request,
                (void **) &g_queue_request_orig);
        if (g_queue_request_stub != NULL) {
            crash_hook_register("WebRequestQueue.QueueRequest", (void *) qr_target);
            LOGI("Hooked WebRequestQueue.QueueRequest at 0x%" PRIxPTR
                 " (metadata_timeout=%ds, get_url=%p, set_timeout=%p)",
                 qr_target, DLC_CATALOG_TIMEOUT_SEC, g_uwr_get_url, g_uwr_set_timeout);
            any_hooked = true;
        } else {
            int err = shadowhook_get_errno();
            LOGW("shadowhook_hook_sym_addr(WebRequestQueue.QueueRequest) failed: %d (%s)",
                 err, shadowhook_to_errmsg(err));
        }
    }

    if (g_config.intro_load_sequence_move_next_offset != 0) {
        uintptr_t target = base + g_config.intro_load_sequence_move_next_offset;
        g_move_next_stub = shadowhook_hook_sym_addr(
                (void *) target,
                (void *) proxy_move_next,
                (void **) &g_move_next_orig);
        if (g_move_next_stub != NULL) {
            crash_hook_register("IntroLogoManager.LoadSequence.MoveNext", (void *) target);
            LOGI("Hooked IntroLogoManager.<LoadSequence>d__15.MoveNext at 0x%" PRIxPTR
                 " (fix_dlc_stuck=%d timeout=%dms progress_max=%.2f)",
                 target, g_fix_active, DLC_STUCK_TIMEOUT_MS, DLC_PROGRESS_CHECK_MAX);
            any_hooked = true;
        } else {
            int err = shadowhook_get_errno();
            LOGE("shadowhook_hook_sym_addr(LoadSequence.MoveNext) failed: %d (%s)",
                 err, shadowhook_to_errmsg(err));
        }
    }

    if (g_config.game_database_register_track_dlc_offset != 0) {
        uintptr_t reg_target = base + g_config.game_database_register_track_dlc_offset;
        g_register_track_dlc_stub = shadowhook_hook_sym_addr(
                (void *) reg_target,
                (void *) proxy_register_track_dlc,
                (void **) &g_register_track_dlc_orig);
        if (g_register_track_dlc_stub != NULL) {
            crash_hook_register("GameDatabase.RegisterTrackDLC", (void *) reg_target);
            LOGI("Hooked GameDatabase.RegisterTrackDLC at 0x%" PRIxPTR, reg_target);
            any_hooked = true;
        } else {
            int err = shadowhook_get_errno();
            LOGW("shadowhook_hook_sym_addr(GameDatabase.RegisterTrackDLC) failed: %d (%s)",
                 err, shadowhook_to_errmsg(err));
        }
    }

    if (g_config.application_can_streamed_level_be_loaded_offset != 0) {
        uintptr_t cs_target = base + g_config.application_can_streamed_level_be_loaded_offset;
        g_can_streamed_stub = shadowhook_hook_sym_addr(
                (void *) cs_target,
                (void *) proxy_can_streamed_level_be_loaded,
                (void **) &g_can_streamed_orig);
        if (g_can_streamed_stub != NULL) {
            crash_hook_register("CanStreamedLevelBeLoaded", (void *) cs_target);
            LOGI("Hooked Application.CanStreamedLevelBeLoaded at 0x%" PRIxPTR, cs_target);
            any_hooked = true;
        } else {
            int err = shadowhook_get_errno();
            LOGE("shadowhook_hook_sym_addr(CanStreamedLevelBeLoaded) failed: %d (%s)",
                 err, shadowhook_to_errmsg(err));
        }
    }

    if (any_hooked) {
        g_hooks_installed = 1;
    }
    return any_hooked;
}

void dlc_guard_uninstall_hooks(void) {
    if (!g_hooks_installed) {
        return;
    }
    if (g_queue_request_stub != NULL) {
        shadowhook_unhook(g_queue_request_stub);
        g_queue_request_stub = NULL;
        g_queue_request_orig = NULL;
    }
    if (g_move_next_stub != NULL) {
        shadowhook_unhook(g_move_next_stub);
        g_move_next_stub = NULL;
        g_move_next_orig = NULL;
    }
    if (g_register_track_dlc_stub != NULL) {
        shadowhook_unhook(g_register_track_dlc_stub);
        g_register_track_dlc_stub = NULL;
        g_register_track_dlc_orig = NULL;
    }
    if (g_can_streamed_stub != NULL) {
        shadowhook_unhook(g_can_streamed_stub);
        g_can_streamed_stub = NULL;
        g_can_streamed_orig = NULL;
    }
    pthread_mutex_lock(&g_dlc_scene_lock);
    g_dlc_scene_count = 0;
    g_dlc_scene_overflow_logged = false;
    pthread_mutex_unlock(&g_dlc_scene_lock);
    g_uwr_get_url = NULL;
    g_uwr_set_timeout = NULL;
    g_fix_active = 0;
    g_stuck_since_ms = 0;
    g_queue_log_count = 0;
    g_hooks_installed = 0;
    g_config.enable_fix_dlc_stuck = false;
}

void dlc_guard_set_active(int active) {
    g_fix_active = active ? 1 : 0;
    if (!active) {
        g_stuck_since_ms = 0;
    }
}
