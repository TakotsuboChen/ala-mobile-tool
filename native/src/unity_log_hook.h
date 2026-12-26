#ifndef UNITY_LOG_HOOK_H
#define UNITY_LOG_HOOK_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Unity C# 托管异常/错误自捕钩子（只读观测，写入 ala_tool_native.log）。
 *
 * 背景：远端用户没有电脑、无法抓 logcat；游戏发生 C# 异常（如 Addressables 资源
 * 加载失败、CarsMenuHandler 空引用等）时，原本只有 logcat 的 `Unity` tag 可见，
 * 导出日志完全看不到现场。
 *
 * 原理（Ala Mobile 8.1.0 Release / Unity 2022.3 实证）：
 * - `libunity.so` 每次派发日志会调用托管静态方法 `Application.HasLogCallback()`，
 *   返回 true 时继续调用 `Application.CallLogCallback(logString, stackTrace, type, onMainThread)`。
 * - 反汇编实证：`CallLogCallback` 内部对 `s_LogCallbackHandler` 与
 *   `s_LogCallbackHandlerThreaded` 均有判空检查，全为 null 时安全返回，无副作用。
 * - hook `HasLogCallback` 令其返回 true，再 hook `CallLogCallback` 仅对
 *   `Error(0)` / `Assert(1)` / `Exception(4)` 异步写入 `ala_tool_native.log`
 *   （带 5s 同错去重 + 单会话 60 条上限），最后无条件透传原函数，不改变游戏行为。
 */
typedef struct {
    uintptr_t has_log_callback_offset;
    uintptr_t call_log_callback_offset;
} unity_log_hook_config_t;

bool unity_log_install_hooks(const unity_log_hook_config_t *config);

#ifdef __cplusplus
}
#endif

#endif // UNITY_LOG_HOOK_H
