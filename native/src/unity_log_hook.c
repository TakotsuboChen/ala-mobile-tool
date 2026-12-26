// ═══════════════════════════════════════════════════════════════════════════
// unity_log_hook.c — Unity C# 异常/错误只读捕手（落盘至 ala_tool_native.log）
//
// 仅记录 LogType.Error(0) / Assert(1) / Exception(4)，普通 Log/Warning 零开销直通；
// 全程无堆分配、无浮点运算、带 5s 同错去重 + 单会话 60 条上限 + 异步环形日志输出。
// ═══════════════════════════════════════════════════════════════════════════
#include "unity_log_hook.h"
#include "native_log.h"
#include "crash_hook.h"
#include "shadowhook.h"

#include <inttypes.h>
#include <link.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <string.h>
#include <time.h>

#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

// UnityEngine.LogType 枚举值（dump.cs 实证）
#define UNITY_LOG_ERROR     0
#define UNITY_LOG_ASSERT    1
#define UNITY_LOG_EXCEPTION 4

// Il2CppString (ARM64) 标准布局
#define IL2CPP_STR_LEN_OFF   0x10
#define IL2CPP_STR_CHARS_OFF 0x14

// 限流与截断参数：兼顾排查信息量与日志体积、杜绝每帧异常刷爆日志
#define UNITY_LOG_SESSION_CAP      60
#define UNITY_LOG_DEDUP_WINDOW_MS  5000LL
#define UNITY_MSG_BUF_SIZE         320
#define UNITY_STACK_BUF_SIZE       384

static void *g_has_log_cb_stub = NULL;
static void *g_has_log_cb_orig = NULL;
static void *g_call_log_cb_stub = NULL;
static void *g_call_log_cb_orig = NULL;
static atomic_bool g_hooks_installed = false;

static pthread_mutex_t g_dedup_mu = PTHREAD_MUTEX_INITIALIZER;
static uint32_t g_last_hash = 0;
static int64_t g_last_log_ms = 0;
static int g_suppressed_same = 0;
static int g_logged_count = 0;
static bool g_cap_notified = false;

static _Thread_local int t_in_unity_log_cb = 0;

typedef struct {
    const char *name;
    uintptr_t base;
} find_mod_ctx_t;

static int find_mod_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    find_mod_ctx_t *ctx = (find_mod_ctx_t *) data;
    if (info->dlpi_name != NULL && strstr(info->dlpi_name, ctx->name) != NULL) {
        ctx->base = (uintptr_t) info->dlpi_addr;
        return 1;
    }
    return 0;
}

static uintptr_t get_il2cpp_base(void) {
    find_mod_ctx_t ctx = { .name = "libil2cpp.so", .base = 0 };
    dl_iterate_phdr(find_mod_cb, &ctx);
    return ctx.base;
}

static int64_t monotonic_ms(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return (int64_t) ts.tv_sec * 1000LL + (int64_t) (ts.tv_nsec / 1000000L);
}

static uint32_t fnv1a_32(int32_t type, const char *s) {
    uint32_t h = 2166136261U ^ (uint32_t) type;
    if (s != NULL) {
        while (*s) {
            h ^= (uint8_t) (*s++);
            h *= 16777619U;
        }
    }
    return h;
}

/**
 * 将 Il2CppString (UTF-16LE) 安全转写为单行 UTF-8，自动截断并把换行压缩为 ` ; `。
 */
static void il2cpp_str_to_oneline_utf8(void *il2cpp_str, char *out, size_t out_cap) {
    if (out == NULL || out_cap == 0) return;
    out[0] = '\0';
    if (il2cpp_str == NULL || (uintptr_t) il2cpp_str < 0x10000ULL || out_cap < 2) return;

    int32_t len = *(const int32_t *) ((const uint8_t *) il2cpp_str + IL2CPP_STR_LEN_OFF);
    if (len <= 0 || len > 65536) return;

    const uint16_t *chars = (const uint16_t *) ((const uint8_t *) il2cpp_str + IL2CPP_STR_CHARS_OFF);
    size_t pos = 0;
    bool prev_sep = false;

    for (int32_t i = 0; i < len && pos + 4 < out_cap; i++) {
        uint16_t c = chars[i];
        if (c == '\r') continue;
        if (c == '\n') {
            if (pos > 0 && !prev_sep && pos + 3 < out_cap) {
                out[pos++] = ' ';
                out[pos++] = ';';
                out[pos++] = ' ';
                prev_sep = true;
            }
            continue;
        }
        if (c == '\t') {
            c = ' ';
        }
        prev_sep = false;

        if (c < 0x80) {
            out[pos++] = (char) c;
        } else if (c < 0x800) {
            if (pos + 2 >= out_cap) break;
            out[pos++] = (char) (0xC0 | (c >> 6));
            out[pos++] = (char) (0x80 | (c & 0x3F));
        } else if (c >= 0xD800 && c <= 0xDFFF) {
            // 代理对直接简化为 '?'，日志诊断无需复杂 4 字节解码
            out[pos++] = '?';
            if (c <= 0xDBFF && i + 1 < len) {
                uint16_t next = chars[i + 1];
                if (next >= 0xDC00 && next <= 0xDFFF) i++;
            }
        } else {
            if (pos + 3 >= out_cap) break;
            out[pos++] = (char) (0xE0 | (c >> 12));
            out[pos++] = (char) (0x80 | ((c >> 6) & 0x3F));
            out[pos++] = (char) (0x80 | (c & 0x3F));
        }
    }

    // 去掉尾部残留的 " ; "
    while (pos >= 3 && out[pos - 1] == ' ' && out[pos - 2] == ';' && out[pos - 3] == ' ') {
        pos -= 3;
    }
    out[pos] = '\0';
}

static const char *log_type_label(int32_t type) {
    switch (type) {
        case UNITY_LOG_ERROR:     return "ERR";
        case UNITY_LOG_ASSERT:    return "ASSERT";
        case UNITY_LOG_EXCEPTION: return "EXC";
        default:                  return "LOG";
    }
}

// UnityEngine.Application.HasLogCallback() -> bool
// 返回 true 令 libunity.so 触发 CallLogCallback；原函数照常执行以维持类初始化副作用。
static uint8_t proxy_has_log_callback(void *method_info) {
    typedef uint8_t (*t)(void *);
    if (g_has_log_cb_orig != NULL) {
        ((t) g_has_log_cb_orig)(method_info);
    }
    return 1;
}

// UnityEngine.Application.CallLogCallback(string logString, string stackTrace, LogType type, bool invokedOnMainThread)
static void proxy_call_log_callback(void *log_str, void *stack_str, int32_t type,
                                    uint8_t on_main_thread, void *method_info) {
    typedef void (*t)(void *, void *, int32_t, uint8_t, void *);

    if (!t_in_unity_log_cb &&
        (type == UNITY_LOG_ERROR || type == UNITY_LOG_ASSERT || type == UNITY_LOG_EXCEPTION)) {
        t_in_unity_log_cb = 1;

        char msg[UNITY_MSG_BUF_SIZE];
        char stack[UNITY_STACK_BUF_SIZE];
        il2cpp_str_to_oneline_utf8(log_str, msg, sizeof(msg));

        if (msg[0] != '\0') {
            uint32_t h = fnv1a_32(type, msg);
            int64_t now = monotonic_ms();
            bool should_emit = false;
            bool emit_cap = false;
            int prev_suppressed = 0;

            // 非阻塞抢锁：并发极罕见，绝不让诊断日志阻塞 Unity 主线程
            if (pthread_mutex_trylock(&g_dedup_mu) == 0) {
                if (g_logged_count >= UNITY_LOG_SESSION_CAP) {
                    if (!g_cap_notified) {
                        g_cap_notified = true;
                        emit_cap = true;
                    }
                } else if (h == g_last_hash && (now - g_last_log_ms) < UNITY_LOG_DEDUP_WINDOW_MS) {
                    g_suppressed_same++;
                } else {
                    prev_suppressed = g_suppressed_same;
                    g_suppressed_same = 0;
                    g_last_hash = h;
                    g_last_log_ms = now;
                    g_logged_count++;
                    should_emit = true;
                }
                pthread_mutex_unlock(&g_dedup_mu);
            }

            if (emit_cap) {
                LOGI("unity_log: session cap (%d) reached, suppressing further Unity error logs",
                     UNITY_LOG_SESSION_CAP);
            } else if (should_emit) {
                il2cpp_str_to_oneline_utf8(stack_str, stack, sizeof(stack));
                if (prev_suppressed > 0) {
                    LOGE("unity[%s%s] (prev repeated x%d): %s%s%s",
                         log_type_label(type),
                         on_main_thread ? "" : "/bg",
                         prev_suppressed,
                         msg,
                         stack[0] ? " | " : "",
                         stack);
                } else {
                    LOGE("unity[%s%s]: %s%s%s",
                         log_type_label(type),
                         on_main_thread ? "" : "/bg",
                         msg,
                         stack[0] ? " | " : "",
                         stack);
                }
            }
        }

        t_in_unity_log_cb = 0;
    }

    if (g_call_log_cb_orig != NULL) {
        ((t) g_call_log_cb_orig)(log_str, stack_str, type, on_main_thread, method_info);
    }
}

bool unity_log_install_hooks(const unity_log_hook_config_t *config) {
    if (atomic_load(&g_hooks_installed)) {
        return true;
    }
    if (config == NULL ||
        config->has_log_callback_offset == 0 ||
        config->call_log_callback_offset == 0) {
        LOGE("unity_log_hook skipped: invalid offsets");
        return false;
    }

    uintptr_t base = get_il2cpp_base();
    if (base == 0) {
        LOGE("unity_log_hook: libil2cpp.so not found");
        return false;
    }

    uintptr_t call_target = base + config->call_log_callback_offset;
    g_call_log_cb_stub = shadowhook_hook_sym_addr(
            (void *) call_target,
            (void *) proxy_call_log_callback,
            (void **) &g_call_log_cb_orig);
    if (g_call_log_cb_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("unity_log_hook: hook CallLogCallback failed: %d (%s)",
             err, shadowhook_to_errmsg(err));
        return false;
    }
    crash_hook_register("CallLogCallback", (void *) call_target);

    // 先挂好 CallLogCallback 再打开 HasLogCallback，避免半安装窗口
    uintptr_t has_target = base + config->has_log_callback_offset;
    g_has_log_cb_stub = shadowhook_hook_sym_addr(
            (void *) has_target,
            (void *) proxy_has_log_callback,
            (void **) &g_has_log_cb_orig);
    if (g_has_log_cb_stub == NULL) {
        int err = shadowhook_get_errno();
        LOGE("unity_log_hook: hook HasLogCallback failed: %d (%s)",
             err, shadowhook_to_errmsg(err));
        shadowhook_unhook(g_call_log_cb_stub);
        g_call_log_cb_stub = NULL;
        g_call_log_cb_orig = NULL;
        return false;
    }
    crash_hook_register("HasLogCallback", (void *) has_target);

    atomic_store(&g_hooks_installed, true);
    LOGI("unity_log_hook installed: HasLogCallback=0x%" PRIxPTR " CallLogCallback=0x%" PRIxPTR,
         has_target, call_target);
    return true;
}
