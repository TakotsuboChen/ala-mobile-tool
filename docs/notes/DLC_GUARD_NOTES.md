# DLC_GUARD_NOTES — 修复启动 DLC 更新检查超时卡加载

> 状态：**活跃** · 最后编纂：2026-11-29（8.1.0 Addressables 迁移重构）
> 一句话结论：8.1.0 将启动期 DLC 检查迁入 Addressables 子协程并在 `settings.json` 配了 `m_CatalogRequestsTimeout = 0`，外层协程挂起令旧单点 loop 检测失效；现由 `WebRequestQueue.QueueRequest`（全 Addressables HTTP 唯一入口，对非 `.bundle` 元数据强制 `UnityWebRequest.set_timeout(10)`）+ `IntroLogoManager.<LoadSequence>d__15.MoveNext`（state 8/9 尾段兜底）双层协同。

---

## 1. 结论（发现）

1. **8.1.0 `IntroLogoManager.<LoadSequence>d__15.MoveNext` (`0x1AD6D84`) 机制变化** [V]：
   - 8.0.6：启动时 `StartCoroutine` 触发 `CarsDLCManager`，同时 `LoadSequence` 每帧轮询 `IsSynchronizing(+0x39)`。
   - 8.1.0：改为在 `state 4..7` 顺序 `yield return` 四个子协程，外层 `LoadSequence` 在子协程完成前被 Unity 调度器挂起、`MoveNext()` 不再每帧运行：
     - `state 4 → 5`: `AddressablesCatalogManager.Instance.SynchronizeCatalogs(false)` (`0x174F60C`)
     - `state 5 → 6`: `DLCNotificationManager.Instance.CheckForNewDLCs()` (`0x185DE70`，自身已设 `uwr.timeout = 10` @ `0x185E5E4`)
     - `state 6 → 7`: `CarsDLCManager.CheckAndUpdateInstalledDLCs()` (`0x174E78C`)
     - `state 7 → 8`: `TracksDLCManager.CheckAndUpdateInstalledDLCs()` (`0x1750890`)
     - `state 8 / 9`: `while (CarsDLCManager.IsSynchronizing)`（字段 `+0x48`，进度 `+0x4C`）循环。
2. **目录请求零超时根因** [V]：`split_UnityDataAssetPack.apk/assets/aa/settings.json` 中 `m_CatalogRequestsTimeout = 0`；`InitializationOperation.Execute` (`0x31B1500..0x31B1504`) 直接内联写入 `AddressablesImpl+0x20`。当该值为 `< 1` 时，`TextDataProvider` / `BinaryDataProvider` / `BundledCatalog` 均跳过 `UnityWebRequest.set_timeout`，弱网/被墙 CDN 下永久挂起。
3. **单一汇聚入口** [V]：全 `.so` 所有 Addressables HTTP 请求均且仅经由 `UnityEngine.ResourceManagement.WebRequestQueue.QueueRequest(UnityWebRequest)` (`0x322DE78`，共 4 个调用点：`BundledCatalog`、`AssetBundleResource`、`BinaryDataProvider`、`TextDataProvider`)。

---

## 2. 依据（8.1.0 反汇编实证）

- `IntroLogoManager.<LoadSequence>d__15.MoveNext` @ `0x1AD6D84`：跳表 `0x98346F`（state `0..11`）实测 state `8` 与 `9` 指向 `0x1AD6E48`（读取 `<dlcManager>5__2` @ `+0x28` 的 `IsSynchronizing` `+0x48` 与 `SynchronizationProgress` `+0x4C`）[V]。
- `InitializationOperation.Execute` @ `0x31B1500`: `ldr w9, [x21, #0x6c]; 0x31B1504: str w9, [x8, #0x20]` [V]。
- `UnityWebRequest.get_url` @ `0x35713A8` 与 `set_timeout` @ `0x3571960`：均不读取 `MethodInfo` 寄存器，可按 `(req, NULL)` / `(req, 10, NULL)` 安全直调 [V]。

---

## 3. 实现（固化）

- `OffsetTable.kt`：维护 `INTRO_LOGO_MANAGER_LOAD_SEQUENCE_MOVE_NEXT`、`WEB_REQUEST_QUEUE_QUEUE_REQUEST`、`UNITY_WEB_REQUEST_GET_URL`、`UNITY_WEB_REQUEST_SET_TIMEOUT`（另登记 `ADDRESSABLES_SET_CATALOG_REQUESTS_TIMEOUT` 供参考）。
- `native/src/dlc_guard_hook.c`：
  1. hook `WebRequestQueue.QueueRequest(0x322DE78, 264B)`：开关开启时取 URL，若非 `.bundle` 结尾则强制 `set_timeout(10)`（避免误掐断 100–110MB 的 DLC `.bundle` 下载）。
  2. hook `IntroLogoManager.<LoadSequence>d__15.MoveNext(0x1AD6D84)`：保留 `state 8 / 9` 且 `progress < 0.3f` 停滞超过 3s 时清 `IsSynchronizing(+0x48)`。

---

## 4. 已否决的方案

- **`[X]` 8.1.0 仅 hook `LoadSequence.MoveNext()`**：外层协程在 `state 4..7` `yield return` 子协程期间根本不被调度，超时计时器跑不起来。
- **`[X]` 对所有 `WebRequestQueue.QueueRequest` 无差别强制 10s**：会误杀 `tracksdlc0_scenes_all.bundle`（100MB）与 `activeaerocars_assets_all.bundle`（110MB）在移动网络下的合法大文件下载。
- **`[X]` 对 `AddressablesImpl.set_CatalogRequestsTimeout` (`0x3199A04`) 打 inline hook**：反汇编确认函数体仅 8 字节（`str w1, [x0, #0x20]; ret`，紧邻 `get_SceneOperationCount @ +0x8`）且全 `.so` 零调用方，inline hook 有覆盖相邻函数风险且无实际拦截收益。
- **`[X]` 8.0.6 期已否决方案**：hook `IsActiveAeroInstalled` 无条件跳过（无法区分卡死与正常下载）、hook getter（读取走裸字段绕过）、直接置位 `<>1__state`（跳过 Dispose）、改 `PlayerPrefs`（破坏已安装标记）。

---

## 5. 待验证

- `[?]` 8.1.0 弱网 / 断网 / 黑洞 DNS 下真机实测 `QueueRequest timeout=10s` 日志与主界面按时进入（需授权装机后实测）。
