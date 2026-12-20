# DLC_GUARD_NOTES — 修复启动 DLC 更新检查超时卡加载

> 状态：**已归档（退役）** · 最后编纂：2026-12-20（随 `8.1.0 Fix 4` 离线全量内置 DLC 与 `1.0.6 Beta 4` 移除 `enableFixDlcStuck` / `dlc_guard_hook.c/.h` 全面退役）
> 一句话结论：自 `Ala Mobile Pro 8.1.0 Fix 4` 起已通过 [`scripts/coex_bake_offline_dlc.py`](../../scripts/coex_bake_offline_dlc.py) 离线全量内置最新 CDN DLC 并原地清除启动期联网检查，不再存在启动 DLC 超时卡加载问题；模块 `1.0.6 Beta 4` 已彻底删除 `enableFixDlcStuck` 开关与 `native/src/dlc_guard_hook.c/.h`（详见 [`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`](INTRO_FAST_BOOT_AND_OFFLINE_DLC.md)）。下文保留 8.0.6–8.1.0 Fix 3 期的反汇编证据与已否决方案作历史档案。

---

## 1. 结论（发现）

1. **`IntroLogoManager.<LoadSequence>d__15.MoveNext`（`8.1.0`: `0x1AD6D84` / `8.1.0 Beta 2`: `0x1AED788`）机制** [V]：
   - 8.0.6：启动时 `StartCoroutine` 触发 `CarsDLCManager`，同时 `LoadSequence` 每帧轮询 `IsSynchronizing(+0x39)`。
   - 8.1.0：改为在 `state 4..7` 顺序 `yield return` 四个子协程，外层 `LoadSequence` 在子协程完成前被 Unity 调度器挂起、`MoveNext()` 不再每帧运行：
     - `state 4 → 5`: `AddressablesCatalogManager.Instance.SynchronizeCatalogs(false)` (`0x174F60C`)
     - `state 5 → 6`: `DLCNotificationManager.Instance.CheckForNewDLCs()` (`0x185DE70`，自身已设 `uwr.timeout = 10` @ `0x185E5E4`)
     - `state 6 → 7`: `CarsDLCManager.CheckAndUpdateInstalledDLCs()` (`0x174E78C`)
     - `state 7 → 8`: `TracksDLCManager.CheckAndUpdateInstalledDLCs()` (`0x1750890`)
     - `state 8 / 9`: `while (CarsDLCManager.IsSynchronizing)`（字段 `+0x48`，进度 `+0x4C`）循环。
2. **目录请求零超时根因（Beta 2 仍未修复）** [V]：`split_UnityDataAssetPack.apk/assets/aa/settings.json` 中 `m_CatalogRequestsTimeout = 0` 在 Beta 2 (`200153`) 仍然存在；`InitializationOperation.Execute` 直接内联写入 `AddressablesImpl+0x20`。当该值为 `< 1` 时，`TextDataProvider` / `BinaryDataProvider` / `BundledCatalog` 均跳过 `UnityWebRequest.set_timeout`，弱网/被墙 CDN 下永久挂起。
3. **单一汇聚入口** [V]：全 `.so` 所有 Addressables HTTP 请求均且仅经由 `UnityEngine.ResourceManagement.WebRequestQueue.QueueRequest(UnityWebRequest)`（`8.1.0`: `0x322DE78` / `8.1.0 Beta 2`: `0x3261908`）汇入。

---

## 2. 依据（8.1.0 / Beta 2 反汇编实证）

- `IntroLogoManager.<LoadSequence>d__15.MoveNext`（`200151`: `0x1AD6D84` / `200153`: `0x1AED788`）：Beta 2 仍保持 12 态（state `0..11`）与相同字段偏移（`<>1__state +0x10`、`<dlcManager>5__2 +0x28`、`CarsDLCManager.IsSynchronizing +0x48`）[V]。
- `InitializationOperation.Execute` @ `0x31B1500` (`200151`): `ldr w9, [x21, #0x6c]; str w9, [x8, #0x20]` [V]。
- `UnityWebRequest.get_url`（`200151`: `0x35713A8` / `200153`: `0x35A53F4`）与 `set_timeout`（`200151`: `0x3571960` / `200153`: `0x35A59AC`）：均不读取 `MethodInfo` 寄存器，可按 `(req, NULL)` / `(req, 10, NULL)` 安全直调 [V]。

---

## 3. 实现（固化）

- `OffsetTable.kt`：维护 `INTRO_LOGO_MANAGER_LOAD_SEQUENCE_MOVE_NEXT`、`WEB_REQUEST_QUEUE_QUEUE_REQUEST`、`UNITY_WEB_REQUEST_GET_URL`、`UNITY_WEB_REQUEST_SET_TIMEOUT`（另登记 `ADDRESSABLES_SET_CATALOG_REQUESTS_TIMEOUT = 0x31CD494L` 供参考）。
- `native/src/dlc_guard_hook.c`：
  1. hook `WebRequestQueue.QueueRequest`（`200153`: `0x3261908`）：开关开启时取 URL，若非 `.bundle` 结尾则强制 `set_timeout(10)`（避免误掐断大体积 DLC `.bundle` 下载）。
  2. hook `IntroLogoManager.<LoadSequence>d__15.MoveNext`（`200153`: `0x1AED788`）：保留 `state 8 / 9` 且 `progress < 0.3f` 停滞超过 3s 时清 `IsSynchronizing(+0x48)`。

---

## 4. 已否决的方案

- **`[X]` 8.1.0 仅 hook `LoadSequence.MoveNext()`**：外层协程在 `state 4..7` `yield return` 子协程期间根本不被调度，超时计时器跑不起来。
- **`[X]` 对所有 `WebRequestQueue.QueueRequest` 无差别强制 10s**：会误杀 `tracksdlc0_scenes_all.bundle`（100MB）与 `activeaerocars_assets_all.bundle`（110MB）在移动网络下的合法大文件下载。
- **`[X]` 对 `AddressablesImpl.set_CatalogRequestsTimeout` (`0x3199A04`) 打 inline hook**：反汇编确认函数体仅 8 字节（`str w1, [x0, #0x20]; ret`，紧邻 `get_SceneOperationCount @ +0x8`）且全 `.so` 零调用方，inline hook 有覆盖相邻函数风险且无实际拦截收益。
- **`[X]` 8.0.6 期已否决方案**：hook `IsActiveAeroInstalled` 无条件跳过（无法区分卡死与正常下载）、hook getter（读取走裸字段绕过）、直接置位 `<>1__state`（跳过 Dispose）、改 `PlayerPrefs`（破坏已安装标记）。

---

## 5. 待验证

- `[?]` 8.1.0 弱网 / 断网 / 黑洞 DNS 下真机实测 `QueueRequest timeout=10s` 日志与主界面按时进入（需授权装机后实测）。
- `[?]` `8.1.0 Beta 2`（`200153`）移除模块侧重开双 hook 后，官方 `loaderHandler.IsBuiltInScene` 原生修复在 `MEIZU_20` 实机 `4` 条 DLC 赛道的暂停重开实跑验收（待用户实机反馈）。

---

# 二、8.1.0 DLC 赛道暂停重开闪退防护（已于 8.1.0 Beta 2 `200153` 退役移除）

> **退役结论（2026-12-13）**：8.1.0 Beta 2（`200153`）官方已从 `libil2cpp.so` 移除 `UnityEngine.Application.CanStreamedLevelBeLoaded`，并在 `loaderHandler.<LoadYourAsyncScene>d__8.MoveNext`（`0x180794C`）中于 `Addressables.Release<SceneInstance>` + `WaitForEndOfFrame` 之后改调新增的 `loaderHandler.IsBuiltInScene`（`0x18072E8`，遍历 `SceneManager.sceneCountInBuildSettings` 与 `SceneUtility.GetScenePathByBuildIndex` 判定）。Addressables DLC 赛道不在 BuildSettings 内，因此恒走 `LoadAddressableScene`（`0x1807254`），不再误走 `LoadBuiltInScene` 竞态崩溃 [V]。模块侧已在 [OffsetTable.kt](../../app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt)、[NativeBridge.kt](../../app/src/main/kotlin/tools/alamobile/mod/NativeBridge.kt)、[ala_core.c](../../native/src/ala_core.c) 与 [dlc_guard_hook.c](../../native/src/dlc_guard_hook.c) 彻底移除 `RegisterTrackDLC` + `CanStreamedLevelBeLoaded` 双 hook，恢复为 8 参 JNI（6 个 Kotlin 参数）`initDlcGuard` 接口（原 8.1.0 `200151` 工程记录归档于下）。

## 1. 结论（历史 `8.1.0 / 200151`）

模块通过双 hook 联动在不改动游戏场景资源的前提下修复 8.1.0 原版 DLC 赛道暂停重开必现的 `SIGTRAP` 崩溃，且该防闪退护栏**恒开、不随 `enableFixDlcStuck` 开关关闭**：

1. Hook `GameDatabase.RegisterTrackDLC(TrackDLCManifest)`（`0x1AB9864`）：从 `TrackDLCManifest.tracks` 动态采集所有 DLC 赛道 UTF-16 `sceneName` 写入互斥锁保护表（`DLC_SCENE_MAX=32`）。
2. Hook `UnityEngine.Application.CanStreamedLevelBeLoaded(string)`（`0x32E4688`）：记录任何原生返回 `false` 的场景名兜底，同时对已登记 DLC 场景名把 `true` 强制改写为 `false`，使全游戏唯一调用点 `loaderHandler.<LoadYourAsyncScene>d__8.MoveNext()` 走回带 `m_UnloadingBundles` 串行排队的 `LoadAddressableScene()` 路径。

## 2. 依据

- 引擎竞态根因见 [TECHNICAL_ANALYSIS.md](../TECHNICAL_ANALYSIS.md) §5 [V]。
- `MEIZU 20` 实机 `ala_tool_native.log`（`pid=29196`）实证 [V]：
  - `10:29:58.203` 成功挂载 `GameDatabase.RegisterTrackDLC`（`0x72dc2d5864`）与 `Application.CanStreamedLevelBeLoaded`（`0x72ddb00688`）；
  - `10:30:11.449` 捕获到 4 个 DLC 场景名 `Singapore` / `NewMelbourne` / `BarcellonaNew` / `Miami`（`total=1..4`）；
  - `10:31:09.279` 命中 `dlc_guard: CanStreamedLevelBeLoaded('Miami')=true -> false (route via Addressables)`，随后 `10:31:09.367` 正常放行 `.bundle` 加载；
  - `ala_tool_crash_native.log` 维持在旧时间戳零新增。

## 3. 实现

- **偏移表与 JNI**：
  - [OffsetTable.kt](../../app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt)：新增 `GAME_DATABASE_REGISTER_TRACK_DLC = 0x1AB9864L` 与 `APPLICATION_CAN_STREAMED_LEVEL_BE_LOADED = 0x32E4688L`。
  - [NativeBridge.kt](../../app/src/main/kotlin/tools/alamobile/mod/NativeBridge.kt) 与 [ala_core.c](../../native/src/ala_core.c)：`initDlcGuard` 扩展为 10 参接口传递两处 RVA；[AlaMobileModule.kt](../../app/src/main/kotlin/tools/alamobile/mod/AlaMobileModule.kt) 在 `doPackageReadyDeferred` 无条件调用 `initDlcGuardSafe(enableFixDlcStuck)`。
- **Native 侧**：[dlc_guard_hook.h](../../native/src/dlc_guard_hook.h) 与 [dlc_guard_hook.c](../../native/src/dlc_guard_hook.c)
  - `proxy_register_track_dlc` 读取 `manifest + 0x20`（`List<TrackData>*`）→ `_items` (`+0x10`) / `_size` (`+0x18`) → 每项 `+0x30` (`sceneName` UTF-16 字符串)，逐一登记至 `g_dlc_scenes`。
  - `proxy_can_streamed_level_be_loaded` 先调用原函数：若原生已返 `false` 则补登记该场景并返 `false`；若原生返 `true` 且命中 `g_dlc_scenes`，打日志并改写返回 `false`。
  - 卸载清理（`dlc_guard_uninstall_hooks`）同步 unhook 并清零场景表。

## 4. 已否决方案

- **静态硬编码 4 条 DLC 赛道名白名单 `[X]`**：游戏后续新增 DLC 赛道时模块必须重发版才能覆盖；走 `RegisterTrackDLC` + 原生 `false` 兜底可自动适配任意新增 Addressables 赛道。
- **把重开护栏绑定进 `enableFixDlcStuck` 开关 `[X]`**：`enableFixDlcStuck` 管的是开屏目录请求 10s 超时/3s 兜底；若重开护栏跟它联动，用户关掉卡加载修复时原版必现的赛道重开 `SIGTRAP` 会重新暴露。
- **Hook `LoadYourAsyncScene` 状态机硬改等待帧数 `[X]`**：不同设备异步卸载落盘耗时不确定，纯增加帧等待仍可能在慢存储机型竞态崩溃，且不如直接走 Addressables 自带 `m_UnloadingBundles` 互锁可靠。

## 5. 待验证

- 其余 3 条 8.1.0 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）的逐一暂停重开虽共用同一 `tracksdlc0_scenes_all` bundle 与代码路径，实机仅 `Miami` 有单条日志全链确认，余下 3 条待日常实跑顺手覆盖确认 `[?]`。

---

# 三、附：模块崩溃诊断与地址解析顺带修复（2026-11-29）

1. **`native/src/crash_hook.c`（`/proc/self/maps` 解析漏小写十六进制）[V]**：手写无信号不安全依赖解析器原漏掉 `'a'..'f'`，而 Android `/proc/self/maps` 地址全为小写十六进制，导致崩溃落盘 `located=0`。现抽出 `parse_hex_uintptr()` 同时支持 `'0'..'9'`、`'a'..'f'`、`'A'..'F'`。
2. **`native/src/hide_pedals_hook.c`（`hidePedals.invoke@0x0` 假阳性）[V]**：原 `crash_hook_register("hidePedals.invoke", ...)` 位于获取 `g_il2cpp_runtime_invoke` 之前而登记了 `0x0`。现移入 `resolve_il2cpp_runtime_api()` 拿到非空导出后登记，实机日志确认 `invoke=0x72dbe77544`。
