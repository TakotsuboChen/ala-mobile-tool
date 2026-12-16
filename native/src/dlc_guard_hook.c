// ═══════════════════════════════════════════════════════════════════════════
// dlc_guard_hook.c — 修复 DLC 更新检查超时卡加载（enableFixDlcStuck）
//
// ── 8.1.0 Beta 2 (200153) 完整因果链（反汇编实证）──
//
//   1) IntroLogoManager.<LoadSequence>d__15.MoveNext() @ RVA 0x1AED788
//      相比 8.0.6 的 StartCoroutine+轮询，8.1.0 起改为在 state 4..7 顺序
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
//      `m_CatalogRequestsTimeout = 0`，InitializationOperation.Execute
//      直接内联写入 AddressablesImpl+0x20；而 set_CatalogRequestsTimeout(0x31CD494)
//      函数体仅 8 字节且全 .so 0 调用方。
//      所有 Addressables HTTP 请求（TextDataProvider / BinaryDataProvider /
//      BundledCatalog / AssetBundleResource）全部汇入单一静态入口：
//        WebRequestQueue.QueueRequest(UnityWebRequest request) @ RVA 0x3261908
//      目录 hash/json 等非 `.bundle` 请求因此 timeout==0 永久挂死。
//
// ── 防护策略（两层有效 hook + 安全考量）──
//   ① hook `WebRequestQueue.QueueRequest(UnityWebRequest)` (0x3261908)：
//      开关开启时调用 `UnityWebRequest.get_url()` (0x35A53F4 ICall thunk)，
//      对非 `.bundle` 元数据请求（如 catalog_*.hash / catalog_*.json）调用
//      `UnityWebRequest.set_timeout(10)` (0x35A59AC)，防止 CDN/DNS 悬死；
//      大体积 `.bundle` 下载保持原生策略以免慢网下载 110MB 资产包被误掐断。
//   ② hook `IntroLogoManager.<LoadSequence>d__15.MoveNext()` (0x1AED788)：
//      保留 state 8 / 9 的 CarsDLCManager.IsSynchronizing(+0x48) >3s 卡死兜底
//      （0x4C progress < 0.3f 时清零 IsSynchronizing 放行主场景）。
//   ⚠️ 不对 8 字节的 AddressablesImpl.set_CatalogRequestsTimeout(0x31CD494) 打
//      inline hook：目标函数过短且全 .so 零调用，inline 覆盖会伤及相邻函数。
//   注：Beta 2 (200153) 已移除 Application.CanStreamedLevelBeLoaded 并通过
//   loaderHandler.IsBuiltInScene 原生修复 DLC 赛道重开闪退，相关护栏已退役。
// ═══════════════════════════════════════════════════════════════════════════
#include "dlc_guard_hook.h"
#include "native_log.h"
#include "crash_hook.h"
#include <ctype.h>
#include <inttypes.h>
#include <link.h>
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

// ── IL2CPP 字段偏移（8.1.0 Beta 2 / 200153，来自 dump.cs）──────────────────
// IntroLogoManager.<LoadSequence>d__15
#define OFF_SM_STATE        0x10   // int  <>1__state
#define OFF_SM_DLC_MANAGER  0x28   // CarsDLCManager* <dlcManager>5__2
// CarsDLCManager (TypeDefIndex: 14)
#define OFF_MGR_IS_SYNC     0x48   // bool  <IsSynchronizing>k__BackingField
#define OFF_MGR_PROGRESS    0x4C   // float <SynchronizationProgress>k__BackingField

// 8.1.0 LoadSequence 里 `while (dlcManager.IsSynchronizing)` 对应 state 8 与 9
#define SM_STATE_WAIT_DLC_MIN 8
#define SM_STATE_WAIT_DLC_MAX 9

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
        g_config.web_request_queue_request_offset == 0) {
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
