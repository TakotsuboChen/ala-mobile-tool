# Unity C# 异常/错误只读捕手（`unity_log_hook`）

> 状态：**活跃** · 最后编纂：2026-12-26
> 一句话结论：Unity 2022.3 `libunity.so` 通过托管静态方法 `Application.HasLogCallback()` 与 `CallLogCallback` 派发全部日志；hook 前者恒返回 `true`、后者只读采样 `Error/Assert/Exception` 异步落盘至 `ala_tool_native.log`，可零副作用捕获此前仅存于 logcat 的 C# 异常与堆栈。

## 1. 结论（发现）

- **Unity 2022.3.62f3 日志派发机制** `[V]`：`libunity.so` 中不存在旧版 `SetLogCallbackDefined` / `logMessageReceived` 符号，仅引用托管方法名 `HasLogCallback` 与 `CallLogCallback`。引擎每次输出日志/异常时先调用 `UnityEngine.Application.HasLogCallback()`，返回 `true` 时再调用 `Application.CallLogCallback(string logString, string stackTrace, LogType type, bool invokedOnMainThread)`。
- **无委托时调用 `CallLogCallback` 100% 安全** `[V]`：反汇编实证 `CallLogCallback` 对 `s_LogCallbackHandler`（`+0x10`）与 `s_LogCallbackHandlerThreaded`（`+0x18`）均做 `cbz` 判空，两者皆为 `null` 时直接 `ret`，不会触发 `NullReferenceException`。
- **8.1.0 Release (`200155`) 偏移** `[V]`：
  - `UnityEngine.Application.HasLogCallback()`：RVA `0x3319F78`（文件偏移 `0x3315F78`）
  - `UnityEngine.Application.CallLogCallback(string, string, LogType, bool)`：RVA `0x3319FFC`（文件偏移 `0x3315FFC`）
- **实机验证** `[V]`：`MEIZU_20`（`pid=25712`，2026-12-26）冷启挂载成功，开屏/主菜单/双时代 84 槽涂装预热全程零崩溃、零性能回退、零误报刷屏。

## 2. 依据（研究）

1. **`libunity.so` 字符串检索**（`build/v8.1.0-release-coex-dec/lib/arm64-v8a/libunity.so`）：
   - `HasLogCallback`：1 处命中（`0x1549cc`）
   - `CallLogCallback`：1 处命中（`0xcc9a9`）
   - `SetLogCallbackDefined`：0 处命中；`logMessageReceived`：0 处命中
2. **`libil2cpp.so` ARM64 反汇编**（`llvm-objdump -d --start-address=0x3319f70 --stop-address=0x331a120`）：
   - `0x3319f78`（`HasLogCallback`）：初始化静态类后读 `static_fields+0x10`（`s_LogCallbackHandler`）与 `+0x18`（`s_LogCallbackHandlerThreaded`），任一非空返回 `w0=1`，否则返回 `0`。
   - `0x3319ffc`（`CallLogCallback`）：标准 ARM64 ABI `x0=logString, x1=stackTrace, w2=type, w3=invokedOnMainThread, x4=method_info`；`0x331a060: cbz x8, 0x331a080` 与 `0x331a09c: cbz x8, 0x331a0c8` 均在委托为空时直接跳过并返回。
3. **实机挂载日志**（`MEIZU_20`，2026-12-26）：
   - `ala_tool_native.log`：`[2026-12-26T17:03:50.424 pid=25712 tid=25712][I/AlaMobileTool] unity_log_hook installed: HasLogCallback=0x72f862cf78 CallLogCallback=0x72f862cffc`
   - `ala_tool.log`：`2026-12-26 17:03:50.532 pid=25712 tid=25728 [I/AlaMobileTool] Early unity-log hook installed (ready=true)`

## 3. 实现（固化）

- **Native 实现**：`native/src/unity_log_hook.h`、`native/src/unity_log_hook.c`（注册于 `native/CMakeLists.txt`、`native/src/ala_core.c`）。
- **偏移与桥接**：`OffsetTable.UNITY_APPLICATION_HAS_LOG_CALLBACK`（`0x3319F78L`）、`UNITY_APPLICATION_CALL_LOG_CALLBACK`（`0x3319FFCL`），`NativeBridge.initUnityLogHookSafe()`。
- **安装时机**：`AlaMobileModule.installEarlyHooksAndStart` 中紧跟 `initIntro` 之后早期安装，确保覆盖开屏与主菜单初始化阶段的 `Addressables` / `CarsMenuHandler` 异常。
- **防护与开销控制**：
  - 安装顺序：先挂 `CallLogCallback`，再挂 `HasLogCallback`（失败则反挂前者），并调用 `crash_hook_register` 登记；
  - `proxy_has_log_callback` 仍调用原函数以保留类静态初始化副作用，再返回 `1`；
  - `proxy_call_log_callback` 仅处理 `LogType.Error(0)` / `Assert(1)` / `Exception(4)`，普通 `Log(3)` / `Warning(2)` 零额外开销直通原函数；
  - 线程局部重入守卫 `_Thread_local t_in_unity_log_cb` + `pthread_mutex_trylock` 非阻塞锁（永不阻塞 Unity 主线程）+ 5s FNV-1a 同错去重 + 单会话 60 条上限 + 单行 UTF-8 截断 + `NLOGE` 异步环形队列落盘，全程零堆分配、零浮点运算。
- **日志特征串**：`unity_log_hook installed:`、`unity[ERR]:`、`unity[EXC]:`、`unity[ASSERT]:`。

## 4. 已否决的方案

- **仅 hook `DebugLogHandler.Internal_Log` / `Internal_LogException`（`0x3322888` / `0x33228E4`）** `[X]`：`LogFormat`/`LogException` 在编译后直接内联缓存的 ICall 函数指针，且 Unity 原生层未捕获的 C# 回调异常（如 `Awake`/`Start` 抛 `NullReferenceException`）走 `Scripting::LogException` → `Application.CallLogCallback`，会绕过 `DebugLogHandler`，覆盖不全。

## 5. 待验证

- `[?]` 真实 C# 异常/Addressables 错误发生时的 `unity[EXC]: ... | ...` 端到端落盘格式与堆栈可读性（依赖后续实际触发 C# 异常或注入测试异常验证）。

## 6. 升级检查清单

- 游戏引擎升版后，从新版 `dump.cs` 重新核对 `UnityEngine.Application.HasLogCallback` 与 `CallLogCallback` 的 RVA 及反汇编判空结构，更新 `OffsetTable.kt`。
