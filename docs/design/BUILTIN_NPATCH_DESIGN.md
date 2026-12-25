# 内置免管理器 NPatch 框架设计方案（游戏内置定制 Loader + 独立模块 App）

> 状态：**活跃**（已上线：`Ala Mobile Pro 8.1.0 Fix 7` + `1.0.7 Beta 1 (107210)`） · 最后编纂：2026-12-26
> 一句话结论：全面单轨化为 `Ala Mobile Pro 8.1.0 Fix 7`（内置免管理器 `NPatch 875` 零清单直载 + **`sigBypassLevel=0` + `--injectdex` 无 `origin.apk` 零缓存直启** + 移除 `:npatch_splash` + 离线全量最新 DLC 内置/清除联网检查/极速纯白冷启 + `Takotsubo.jks` 原签名覆盖升级）+ 独立模块 App `tools.alamobile.mod`（兼容同签名 `.dev`，已彻底清除 `META-INF/xposed/*` 与 `xposed*` manifest，外部管理器完全不可见）。
> **相关文档**：[`docs/notes/NPATCH_CACHE_CRASH_NOTES.md`](../notes/NPATCH_CACHE_CRASH_NOTES.md)、[`docs/notes/CROSS_PROCESS_CHANNELS.md`](../notes/CROSS_PROCESS_CHANNELS.md)、[`.claude/skills/coex-apk-builder/SKILL.md`](../../.claude/skills/coex-apk-builder/SKILL.md)
> **证据图例**：`[V]` 源码 / 命令实证 · `[?]` 待实测验证 · `[X]` 已证伪 / 已否决方案

---

## 1. 结论（发现与已定案架构）

1. **已拍板最终路线：单轨内置免管理器版 + 独立模块 App** `[V/用户定案]`：
   - **彻底单轨化（2 个 APK，不再分发“原版”裸包，不再适配 Root LSPosed）**：
     - 全员统一安装 **「Ala Mobile Pro 8.1.0 Fix 1」**（内置免配置定制 Loader，使用原 `Takotsubo.jks` 签名 `b3720382...`，与老用户 `8.1.0.apk` 同签名可直接覆盖升级保留存档） + **「Ala Mobile Tool」**（`tools.alamobile.mod`，保持 ~12 MB 独立 APK 与 OTA 更新能力）。
     - 撤销早期「保留 LSPosed 适配 / 保留外置 NPatch 857 兼容 / 保留双包分发」的过渡预设，从模块端清理 `XposedServiceHelper`、作用域确认弹窗、`NPatchCapsule`、外置 `top.nkbe.npatch` 查询及「清除激活标记」入口。
   - **单一模块外部加载与强签名钉扎** `[用户定案]`：定制 Loader（`FixedExternalModuleService`）按 `tools.alamobile.mod` 优先、`tools.alamobile.mod.dev` 兜底的顺序查找外部模块，**强制校验证书 SHA-256 指纹锁定 `CN=AlaMobileTool`（`e0bc20a5...`）**；未安装有效模块时游戏正常启动不崩溃，并在主进程开屏延迟弹一次引导 Toast。
   - **Manifest `<queries>` 与 `ConfigProvider` 多变体共存** `[V]`：游戏 `AndroidManifest.xml` 声明 `<queries>` 包含 `tools.alamobile.mod` 与 `tools.alamobile.mod.dev`；模块 `ConfigProvider` authority 改用 `${applicationId}.config`，彻底消除跨包 `Unknown authority` 与 `.dev` 双装 `INSTALL_FAILED_CONFLICTING_PROVIDER`。
2. **彻底消除现有 NPatch 管理器的全链路痛点** `[V]`：
   - 砍掉外部 `top.nkbe.npatch` 安装、手动勾作用域（**Bug E**）、管理器进程被杀/关联启动拦截（**Bug C**）、`RemoteApplicationService` 启动等待与 `857` 双版本精确卡死。
3. **GPL-3.0 与 Apache-2.0 许可证边界完全隔离** `[V]`：
   - `references/NPatch`（`builtin-alamobile` 分支）全仓 **GPL-3.0**，仅离线构建产出植入游戏包；`ala-mobile-tool` 保持纯净 **Apache-2.0**（并移除了不再需要的 `libxposed-service` 运行时绑定依赖）。
4. **`NPatch-Remote-API`（v1.0.1）定位澄清** `[V]`：
   - 仅封装 `content://top.nkbe.npatch.remote`，无法替代管理器或免装开箱即用，本方案**不引入**。

---

## 2. 依据（研究与源码实证）

### 2.1 现有 8.1.0 基线 `[V]`

实测 `安装包/Ala Mobile Pro 8.1.0.apk`、`安装包/Ala Mobile Pro 8.1.0 原版.apk` 与手机拉取的 `.tools/mt2-keys/Takotsubo.jks`：
- 旧外置修补包 `8.1.0.apk`：`useManager = true`, `VERSION_CODE = 857`, `CORE_VERSION_CODE = 3125`, 签名 `JKS alias=takotsubo`, SHA-256 `b37203824e58bfeb33b62cb92d8a3c744fb011b1562923e0fa4e09f63e583a57`。
- `原版.apk` 与模块 `tools.alamobile.mod`：签名 `CN=AlaMobileTool`, SHA-256 `e0bc20a58d3c499360fd7a6e4de3155042bcb7151ba817507d61ffcac50de574`。

### 2.2 `references/NPatch`（`691a3b8b` / `core` `2d979616`）源码与工具链实证 `[V]`

1. **原生本地与集成模式的局限**：`RemoteApplicationService` 强制依赖管理器；`IntegrApplicationService` 只扫游戏包 `assets/npatch/modules/*.apk` 且缺少原子写/文件锁/只读保护，会锁死独立 OTA 更新。
2. **定制构建工具链需求**：`core/external/lsplant` 与 `dex_builder` 使用 C++20 Modules（`FILE_SET TYPE CXX_MODULES`），强制要求 **CMake >= 3.28**（上游指定 `3.31.6`），本机现有 `cmake/3.22.1` 不可编译，需从 Android SDK `cmake;3.31.6` 与 NDK `29.0.14206865` 对齐；`NPatch.java` 原 `loadCustomKey` 硬编码 `"BKS"`，需扩展支持 `"JKS"` / `"PKCS12"` 以直接加载 `Takotsubo.jks`。
3. **单一游戏入口保留未压缩 Unity 资产**：`NPatch.java:540-569` 单包模式经 `NeoApk` `putNextHostEntry` + `putNextVirtualEntry` 保留 `.bundle`/音视频 `Stored` 属性。

### 2.3 `references/NPatch-Remote-API`（`b79390b3`）源码实证 `[V]`

- 全仓 3 个类仅调用 `content://top.nkbe.npatch.remote`（`RemoteApiProvider.kt:83-90` 需已扫描表记录，`NPatchRemoteClient.java` `MIN_MANAGER_VERSION = 10700` 与 `857/875` 冲突必抛 `IncompatibleManagerException`）。

---

## 3. 实现设计架构

### 3.1 定制 `NPatch` Loader & `8.1.0 Fix 1` 打包链（`references/NPatch` `builtin-alamobile` 分支）

1. **`PatchConfig` 与 `Constants`**：新增 `boolean builtinExternalModule` 字段与 `Constants.PROP_BUILTIN_EXTERNAL = 1L << 30`。
2. **`NPatch.java`（`:patch` / `:jar`）**：新增 `--builtin-external` 参数（互斥 `--manager`/`--embed`）；扩展 `loadCustomKey` 自动兼容 `.jks`/`PKCS12`/`BKS`。
3. **`FixedExternalModuleService`（`:patch-loader`） & `LSPApplication`**：
   - `LSPApplication.onLoad()` 优先匹配 `config.builtinExternalModule`。
   - `FixedExternalModuleService` 依次检查 `tools.alamobile.mod`、`.dev`，通过 `GET_SIGNING_CERTIFICATES` 验证单签名 SHA-256 严格等于 `e0bc20a5...`，加载首个合法外部模块并经 `LocalInjectedModuleService` 注入 `PROP_BUILTIN_EXTERNAL`。
   - 无合法模块时返回空模块列表（游戏正常启动）并在主进程延迟 `2500ms` 弹一次引导 Toast。
4. **`Ala Mobile Pro 8.1.0 Fix 1` 共存底包制作**：
   - 在 `build/v8.1.0-official` 补入 `<queries><package android:name="tools.alamobile.mod"/><package android:name="tools.alamobile.mod.dev"/></queries>`、`apktool.yml` 设 `versionName: 8.1.0 Fix 1`（`versionCode` 保持 `200151`），经 `NPatch --builtin-external` 打包并以 `Takotsubo.jks` 签名输出 `安装包/Ala Mobile Pro 8.1.0 Fix 1.apk`。

### 3.2 模块侧（`ala-mobile-tool`）单轨化改造

| 模块文件 | 改造内容 |
|---|---|
| `VersionGate.kt` & `NPatchVersionGate.kt` | `SUPPORTED_COEX_FIX = 1`；`SUPPORTED_NPATCH_VERSION_CODE = 875L`；`evaluateNPatchGate` 校验 `frameworkName=="NPatch"` + `875` + `PROP_BUILTIN_EXTERNAL` + 游戏 Manifest `npatch` meta `builtinExternalModule`；移除 `top.nkbe.npatch` 查询与 `ManagerVerdict` |
| `GameVersionChecker.kt` & `LsposedStatus.kt` | 删除 `NPatchManagerStatus`/`checkNPatchManagerStatus`；新增 `isBuiltinNPatchGameInstalled(context)` 结合 `VersionGate` 与 `readBuiltinNPatchMeta` 自动判定 `Status.NONROOT`；移除 `LSPOSED`、service 绑定、`confirmNonRoot` 及 `nonroot_confirmed.flag` |
| `OverviewPagerMiuix.kt` & `SettingsPagerMiuix.kt` & `LoginGateCoordinator.kt` | 删除 `NPatchCapsule`、`NonRootConfirmDialog`、`activationPending` 及设置页「清除激活标记」；**2026-12-20 更新**：顶部 `VersionCapsule`（原 `VersionCapsule.kt`）已移除并统一合并至 `ActivationCard` 7 态卡片（检测中 / 已适配 / 未安装 / 游戏需更新 / 模块需更新 / 未适配 / 框架不兼容） |
| `App.kt` & `ModConfig.kt` & `PaddockClient.kt` & `AlaMobileModule.kt` & `AndroidManifest.xml` & `ConfigProvider.kt` & `NativeBridge.kt` | 移除 `libxposed-service`、`App.xposedService`/`liveServices`/`bindNpatchRemoteService`、`remoteConfigReader`/`remoteTokenReader` 与 `top.nkbe.npatch` `<queries>`；`ConfigProvider` 使用 `${applicationId}.config` 实现 release/.dev 共存；`NativeBridge.resolveModuleApkPath` 增加 `moduleApkPathHint` 兜底并统一 `forceLoad` 路径解析 |

---

## 4. 已否决的方案（保留资产，不要再试）

- **[X] 仅接入 `NPatch-Remote-API` SDK 实现免配置**：不能免装管理器，且硬编码 `MIN_MANAGER_VERSION = 10700` 必抛 `IncompatibleManagerException`。不要再试。
- **[X] 直接使用原生 `NPatch --embed` + 保留独立模块 App**：锁死在包内副本，无法加载外部 OTA 更新的 `tools.alamobile.mod`，且缺少文件锁/原子写/只读保护。不要再试。
- **[X] 纯单包全集成**：Unity 与 Compose/Miuix 资源合并脆弱且每次 UI 改动需重下 ~686 MB。不要再试。
- **[X] 将 `NPatch:patch` 静态集成进 `ala-mobile-tool`**：缺乏 split 合并与 `doNotCompress`/Play Protect 处理能力，且有 GPL-3.0 传染风险。不要再试。
- **[X] 在内置 Loader 中同时 `--embed` 基线模块或保留双胶囊/LSPosed/外置 NPatch 适配**：均已按用户裁决明确否决/单轨剔除。不要再试。
- **[X] 保留 `META-INF/xposed/*` 或仅靠 `context.packageName` 拦截外部框架**：2026-12-20 用户 logs 实证外置框架（如 LSPosed/Vector `7954`）仍会在管理器里发现模块并注入 `:npatch_splash` 空壳子进程与主进程（引发 2.5s 死循环误报 Toast 与双份 `ShadowHook errno=2`）。已彻底删除 `META-INF/xposed/*`、`xposed*` manifest 与 `arrays.xml`，切为零清单直载 + 实例级 `InstanceMode` 隔离。不要再试。

---

## 5. 验证结果与待实机验证清单

1. **定制 `NPatch` Loader 编译与重打包验证 `[V]`**：
   - 已安装 SDK `cmake;3.31.6`，于 `references/NPatch`（`builtin-alamobile` 分支）成功编译 `jar-v1.1.0-875-release.jar`，并以 `Takotsubo.jks` 签名打包产出 `安装包/Ala Mobile Pro 8.1.0 Fix 1.apk`（`versionCode=200151`、`versionName="8.1.0 Fix 1"`、`builtinExternalModule=true`、`useManager=false`、`VERSION_CODE=875`、`sigBypassLevel=3`）；已实证 `apksigner` 指纹 `b3720382...3a57`、`<queries>` 含 `tools.alamobile.mod` 与 `.dev`、且所有 Unity `.bundle`/媒体资产维持 `Stored`。
2. **模块侧单轨构建与产物核验 `[V]`**：
   - 已执行 `./gradlew :app:lint :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease`（0 错误），并实证 `app/build/outputs/apk/release/app-release.apk`（`1.0.6 Alpha 1` / `106110`，签名 `CN=AlaMobileTool`）已去掉 `top.nkbe.npatch` 查询、ConfigProvider 改用 `tools.alamobile.mod.config`，dex 含新版内置框架提示文案与新版本号。
3. **定制 Loader 实机全链路验证（`MEIZU 20` / Android 16） `[V]`**：
   - 覆盖安装 `Ala Mobile Pro 8.1.0 Fix 1.apk`（`Takotsubo.jks` 原签名，保留存档与 `paddock_auth.json`）+ `app-release.apk`（`106110`），无外置 `top.nkbe.npatch` 冷启动：
   - 框架日志 `npatch/log/20261202.log` 实证 `useManager=false, builtinExternalModule=true`、`Using Fixed External Module Service` 与 `Loaded pinned external module: tools.alamobile.mod`；
   - 游戏日志 `ala_tool.log` / `ala_tool_native.log` 实证 `game version verified ok (8.1.0/200151)`、`npatch gate pass: NPATCH 框架=875 (builtin=true)`、`ConfigProvider` 读写与围场自动登录通过、全量 native hook 与强制解锁正常，无崩溃记录；
   - 模块日志实证 `框架: 内置免配置框架 (NPatch 875)` 与 `LsposedStatus.evaluate: builtinNPatchReady=true`。
4. **以下分支边界场景暂未单独实测 `[?]`**（仅源码走查）：
   - 未装模块时 `2500ms` 延迟引导 Toast 触发表现、重签假包指纹拒绝拦截、仅安装 `.dev` 变体时的包名兜底切换。
5. **`8.1.0 Fix 2` 增量更新（2026-12-20）** `[V]`：
   - 将开屏背景音 `f1_music.mp3` 与 `f1_v10_sound.mp3` 从模块 APK 移入游戏包 `assets/`（`Stored 0%`），减小模块体积；
   - 新增独立进程 `:npatch_splash` 的 `NPatchSplashActivity` 重建进度条，修复 `SPLASH_PROCESS` `instantiateApplication` 闪退及 `.npatch_patch_stamp` 缺失导致的 14–15s 二次解压黑屏（详情见 [`NPATCH_CACHE_CRASH_NOTES.md` §16](../notes/NPATCH_CACHE_CRASH_NOTES.md)）。
6. **`8.1.0 Fix 3` 零清单直载与瘦身（2026-12-20）** `[V]`：
   - **彻底脱离标准 Xposed/LSPosed 协议**：删除模块 `app/src/main/resources/META-INF/xposed/*`、`AndroidManifest.xml` 中 `xposedmodule`/`xposedminversion`/`xposedscope`、`res/values/arrays.xml` 及 `app/build.gradle.kts` `merges += "META-INF/xposed/*"`；`app/proguard-rules.pro` 改直接 `-keep public class tools.alamobile.mod.AlaMobileModule { public <init>(); }`。实证 `app-release.apk`（`4,804,418 B`）内含 `xposed`/`npatch` 字样的 zip 条目数为 `0`，外部 LSPosed/Vector/NPatch 管理器完全不可见。
   - **定制 Loader 零清单直载**：`ModuleLoader.loadPinnedModernModule()` + `FixedExternalModuleService` 校验签名 SHA-256（`e0bc20a5...e574`）后直载 `tools.alamobile.mod.AlaMobileModule`（API `102`），并保留 `InstanceMode` 实例隔离（非主进程与非内置框架 100% 静默零副作用，不污染进程级 `System.setProperty`）。
   - **`:npatch_splash` 自退出与瘦身**：`NPatchSplashActivity.launchGameAndFinish()` 交接 `UnityPlayerActivity` `1s` 后 `Process.killProcess(Process.myPid())`；从 `build/v8.1.0-beta2-coex-dec/` 移除 `assets/f1_pu_banks.aeng`（`159M`，备份仍在 `build/v8.1.0-official/v8.1.0-fix2-dec/`），成品 `667M`（`versionName="8.1.0 Fix 3"`、`versionCode="200153"`、`SUPPORTED_COEX_FIX = 3`，签名 `b3720382...3a57`）。
   - **`MEIZU_20` 端到端实机验证**：热启与全清缓存（含 `.npatch_patch_stamp`）实测均通过（详见 [`NPATCH_CACHE_CRASH_NOTES.md` §16.5 / §17](../notes/NPATCH_CACHE_CRASH_NOTES.md)）。
   - **待测边界 `[?]`**：未在真实外置 LSPosed `7954` 共存设备（如反馈用户 Xiaomi `M2105K81AC` / Android 17）上实机复核管理器列表消失效果（依赖新包分发后用户反馈）。
7. **`8.1.0 Fix 4` 离线全量 DLC 与极速零卡顿开屏（2026-12-20）** `[V]`：
   - 新增自动化烘焙脚本 `scripts/coex_bake_offline_dlc.py`：离线内置最新全量 CDN DLC（清理未引用旧包）、7 处 `libil2cpp.so` 原地等长修补（0 字节漂移）、关闭 `boot.config` 开机权限弹窗（冷启 `4.81s → 1.66s`）、禁用 Unity 原生开屏与 `level0` 唯一 `VideoPlayer`、纯白 `#ffffffff` 冷启主题（保留 `unity.splash-enable=true`）、`1920x768` 柔边无音轨 Baseline mp4 与 `48000 Hz` `f1_v10_sound.mp3`。
   - 模块 `1.0.6 Beta 4 (106240)` 升级 `SUPPORTED_COEX_FIX = 4`，配套硬件直出 `IntroVideoOverlay`（单层全屏淡黑 + `150ms` 车库缓冲刷新）、全内存 `AudioTrack(MODE_STATIC)` V10 声浪、`ForceUpdateGate` 即时唤醒与早挂悬浮窗，并全面退役移除 `enableFixDlcStuck` / `dlc_guard_hook.c/.h`。成品 `Ala Mobile Pro 8.1.0 Fix 4.apk`（`783M`，签名 `b3720382...3a57`）已在 `MEIZU_20` 全链路验证通过（详见 [`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`](../notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md)）。
8. **`8.1.0 Fix 7` 切换至 `sigBypassLevel=0`（Lv0 None）+ `--injectdex` 零 `origin.apk` 单轨直启（2026-12-26）** `[V]`：
   - 根治 Android 9/10 `bypass_sig.cpp` `syscall(__NR_statx)` 触发 `SIGSYS (SYS_SECCOMP)`（本地已改为 `__NR_newfstatat` 并提报上游 `7723mod/NPatch#179`）；同时实机证实 Ala Mobile 8.1.0 本体无运行期 APK 签名校验，改用 `--builtin-external -l 0 --injectdex` 打包。
   - `NPatch.java` 在 `-l 0 --injectdex` 时跳过 `assets/npatch/origin.apk` 嵌入且 `copyEntry` 保留源 `lib/*.so` 压缩方式；底包 `AndroidManifest.xml` 移除不再需要的 `:npatch_splash`（`NPatchSplashActivity`），桌面图标一步直启 `UnityPlayerActivity`。
   - 模块同步升级 `SUPPORTED_COEX_FIX = 7` 并补齐 Android 10 `requestLegacyExternalStorage`、动态存储权限门控、`Logger` 媒体目录自建与 `LogExporter` 缺失诊断。成品 `Ala Mobile Pro 8.1.0 Fix 7.apk`（`783M`，SHA-256 `3e775519...558bd`，签名 `b3720382...3a57`）在 `Android10_API29` 模拟器与 `MEIZU_20` 覆盖/清数据冷启均验收通过：`cache/` 从 `~780 MB` 降至 `863 KB`，`NPatch bootstrap` 仅 `150 ms`（详见 [`NPATCH_CACHE_CRASH_NOTES.md` §19](../notes/NPATCH_CACHE_CRASH_NOTES.md)）。
