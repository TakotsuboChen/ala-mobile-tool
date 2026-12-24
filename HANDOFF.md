# HANDOFF — 读全文再开始干活

生成时间: 2026-12-25T01:04:41+08:00 · Git HEAD: `fbae132`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `fbae132` (2026-12-25T01:04:41+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `fbae132`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -6`
- 姊妹仓 `../ala-mobile-paddock`: 上次交接 `main` @ `0e73f37` `[?]`（本会话未动姊妹仓）；线上 `paddock-api:2.0.0-welcome-msg` `[?]`
- 待重探的 `[?]`: 内测群 `1.0.7 Alpha 4` 实测反馈（`DirectTAA v1`、配置页六卡、默认设置、漆面材质）；已有存档用户升级后默认设置不生效确认；`OPD2413` 平板 6 卡单列；`ConfigProvider` 被拦机型清数据恢复路径；Android 17 本地涂装复测；`NPatch-Sweep` 竞态
- 先读: `CLAUDE.md`（按索引）、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`

## 1. 当前目标
本会话完成三项用户需求并修复「清游戏数据后涂装/位置丢失」问题：① 本地车贴装配前「漆面材质」弹窗（色漆层/清漆层）；② 游戏新安装默认设置覆写（`settings_defaults_hook`）；③ 配置页改六张入口卡片（手机两列正方形/平板单列）并拆分「常规」「操控」二级页；④ `GameMirror` 游戏外部目录镜像与清数据自动恢复 + 孤儿索引清理 + 同步节流。全部已提交推送并实机装机。

## 2. 已验证状态 — 工作实际停在哪
- **工作区干净**，`main` @ `fbae132`，本会话 5 个工作切片 + 1 个固化切片已推送 `[V]`（`git status --short --branch` → 无改动；`git log --oneline -6` → `fbae132` docs → `fd8afcf` mirror → `1141201` configure → `dda713e` settings → `b6d2630` livery paint）：
  - `b6d2630` feat(livery): 漆面材质弹窗（`LiveryEditScreen.kt` 车贴槽位选完本地图弹「漆面材质」`OverlayDialog`，`LiveryStore.equipLocalSlot` 加 `paintMetallic/finishMatte`）。
  - `dda713e` feat(settings): `native/src/settings_defaults_hook.c/.h` + `OffsetTable` 两偏移 + `NativeBridge.initSettingsDefaultsSafe()` + `AlaMobileModule` 早期与 15s 块接线。
  - `1141201` refactor(configure): 六张卡片（`ConfigureHubCard` 手机两列 `aspectRatio(1f)` / 平板单列 `ArrowPreference`）、新增 `ConfigureGeneral`/`ConfigureControls`、删 `ConfigureNativeFeatures`、`ToggleSettingsIcon`、`README.md` 配置页行。
  - `fd8afcf` feat(mirror): 新增 `config/GameMirror.kt`；`LiveryStore`/`LiveryClient`/`ModConfig`/`PaddockClient`/`App`/`ConfigProvider`/`CrossPkgMailbox`/`OverlayManager`/`LiveryMainScreen` 接线；`reconcileMissingBlobs`；`requestSyncFromGameProcess` 3s 节流。
  - `fbae132` docs: `CLAUDE.md`（dev 只做本地检查不装真机、配置页六卡、清数据行为、默认设置 hook）+ `docs/README.md` 索引 + 新增 `docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`。项目记忆新增 `game-data-clear-mirror-recovery.md`、`new-install-settings-defaults.md`。
- **实机验证（`MEIZU_20`，`1.0.7 Alpha 4` release 构建 `2026-12-24 20:56:14` / `9958805`）** `[V]`：
  - 默认设置：清数据后 native 日志 `settings_defaults: hooked ...OpenGl @ 0x72f71b2d5c` / `...Vulkan @ 0x72f71b2e08` → `GlobalVariables.sV field resolved` → `applied custom new-install defaults to sV=0x...`。
  - 清数据恢复：模块日志 `GameMirror: restored 3 small file(s) to game mailbox` + `restored 87 file(s)` + `synced 86 mailbox file(s) into mirror`；游戏日志 `positions restored from mailbox into local config`；native `livery: equipped config synced (exists=1 active=84 diff=1)` + GPU 预热 `pool=84`，无 `falling back to stock`。
  - 孤儿清理：`reconcileMissingBlobs: dropped 6 pack(s) with missing blobs` / `dropped 84 equipped slot(s)`（清数据前已丢密文的旧索引）。
  - 节流：一次拖拽 `position saved` 79 次、模块 `synced 1 small mailbox` 仅 3 次（~3s 间隔）。
  - 构建：`:app:compileDevKotlin` 0 ✅、`:app:lint` 无新增 error（57 warnings/5 hints 同基线）✅、`:app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease` ✅、`adb install -r --no-streaming` Success ✅；APK dex 含 `game_mirror`/`ala_tool_positions.json`/`sync_mirror`/`reconcileMissingBlobs`，native 含 `settings_defaults`。
- **磁盘现状**（交接时只读检查）`[V]`：媒体目录 `liveries/blobs/` 84 个 `.aliv`，`ala_tool_positions.json` 259B（single_pedal x≈0.7958 y≈0.0574 w≈0.1392 h≈0.6398，tool_button 原值），镜像 `game_mirror/liveries/blobs/` 84 个、`game_mirror/ala_tool_positions.json` 与媒体目录 md5 一致（`5edf5acd...`）；游戏外部 `Android/data/.../files/ala_tool_config.json` 322B 含恢复后的 position。
- ⚠️ **未验证/遗留**：配置页 UI（六卡正方形、常规/操控页）与「漆面材质」弹窗本会话未在手机上点过（用户未反馈 UI 异常）；已有存档用户升级后默认设置不生效未专门实测；`reconcileMissingBlobs` 在「密文只丢一半/权限异常」时可能误删（判据为 `fileLength>0` 或镜像存在）。

## 3. 决策与理由
- **默认设置 hook `initializeSettingValuesForOpenGl/Vulkan`，orig 后原地写 `GlobalVariables.sV`** `[V]`——该函数只在无存档时被调用，老存档零影响；不 hook `loadPlayerSettings` 返回值、不写持久化字段（后者会被 `odometerHandler.OnDestroy → savePlayerSettings` 污染存档）。
- **`GameMirror` 备份放模块私有 `filesDir/game_mirror/`，恢复时机 = 模块 App 打开 + 游戏启动经 `ConfigProvider` 唤醒** `[V]`（用户 AskUserQuestion 确认四项：模块私有目录 / 游戏启动+模块打开 / 游戏写信箱+模块同步 / 涂装全部镜像）。
- **镜像只保护写入之后的数据** `[V]`——装镜像版本前已清掉的密文无副本；用户定案：当前状态「直接等于删除清空不显示在模块里，但以后必须清除游戏数据不影响」⇒ 加 `reconcileMissingBlobs` 清孤儿索引。
- **位置/待传队列走「游戏进程写信箱（`Android/media/<游戏包>/ala_tool_positions.json`、`paddock_pending_laps.json`）+ ping 模块同步」** `[V]`——模块进程 AFA 也写不到他包 `Android/data`，只能经媒体目录中转。
- **3 s 节流 `requestSyncFromGameProcess`** `[V]`——位置每帧保存，不节流实机一次拖拽 103 条 `synced` 日志。
- **装真机一律 release；`dev` 仅本地编译检查** `[V]`（本会话用户质问 `app-dev.apk` 事故）。
- 前序已拍板决策 `[?]`（继承，见 `.handoffs/20261224205436-handoff.md`）：`>100%` 照相模式直取 RT + GPU Linear→sRGB + 预 Y-flip；内测公告严格单版增量；涂装 GPU 池 128 槽按需 detach；涂装市场短名与审核预览口径；双 TMP 强调位交换；比赛长度 `1 laps`；`Fix 6` `FLUSHER_ALLOWED` 门闩；涂装四态默认不修改与 `.aloc`；审核历史不可变事件表；`PADDOCK_VERSION_CODE=200151`；离线 DLC + 硬件 `SurfaceView` 开屏；`miuix 0.9.5-rc06`。

## 4. 失败的尝试 — 不要再试
- **装真机用 `app-dev.apk`（`dev` 变体、包名带 `.dev`）** `[X]`——用户质问「什么 app-dev.apk？谁教你的，什么时候这样装机过」并自行卸载。`dev` 只用于本地编译检查；实机装机一律 `assembleRelease`。见 memory `device-test-release-build`。
- **每帧 ping 模块进程同步镜像** `[X]`——实机 00:41 一次拖拽打 103 条 `GameMirror: synced 1 small mailbox file(s)`；已改 3 s 节流（数据仍每帧写信箱）。
- **把位置保存改成仅在 ACTION_UP 写** `[X]`——旧代码故意每帧写本地，防拖拽中被杀丢位置；只节流通知不改写盘节奏。
- **让模块进程直接写游戏 `Android/data/<游戏包>/`** `[X]`——AFA 也排除他包 ASD（官方明文，实测 `ENOENT`），只能经 `Android/media/<游戏包>/` 信箱由游戏进程合并。
- **hook `loadPlayerSettings` 返回值 / 写 `sV` 字段到存档改默认设置** `[X]`——会被 `savePlayerSettings` 落盘污染存档。
- **本轮配置页批量替换 Python 脚本 `s.index('AnimatedVisibility(visible = uiState.renderResolutionMode ...')` 误匹配到 General 页同名代码导致 `ConfigurePagerMiuix.kt` 被截断到 1324 行** `[X]`——已 `git checkout` 回滚改分步替换；批量替换前先 `git checkout -- <file>` 留回滚点、用唯一锚点。
- **前序死路（详证见 `.handoffs/20261224205436-handoff.md` §4 与引用的 docs）** `[?]`（继承）：`<pasted_content>` 的 `\n\n\n` 当两个空行；`docker exec ... strings /app/paddock-api` 猜镜像内路径；`res_hook`/`aa_hook` 重复 hook `applyChosenResolution` 或双建 `PresentCamera`；`standaloneTAA=1` 下 `>100%` 照相直读裸 `superResRT`；照相模式与渲染分辨率/抗锯齿 11 条；赛道涂装/NPatch/UI/音频/开屏/构建死路（`LIVERY_FAST_LOAD.md` §4、`LIVERY_DESIGN.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）。不要再试。

## 5. 已知坑
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承，`MEIZU_20` 实机日志）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复** `[V]`——只能由 `reconcileMissingBlobs` 清掉索引后重新下载/装配/拖位置（镜像只保护写入之后的数据）。见 memory `game-data-clear-mirror-recovery`。
- **`reconcileMissingBlobs` 可能误删** `[?]`——判据是游戏媒体目录 `fileLength>0` 或镜像文件存在；若某次清数据只清了一半（权限异常等）可能误删索引；且只在模块进程 + 已授 AFA 执行。

## 6. 下一步（有序）
1. 实机点验本会话 UI 改动：配置页六张正方形卡片（手机两列/平板单列、「常规」四组、「操控」含转向/TC/ABS）、车贴选本地图片弹「漆面材质」弹窗并确认材质生效；再清一次游戏数据冷启验证涂装与位置自动恢复。
2. 跟进内测群 `1.0.7 Alpha 4` 实测反馈（`DirectTAA v1` 观感/发热/功耗、默认设置、新配置页）；`OPD2413` 同步装机验收。
3. 待用户决定下一阶段优先级（`MEMORY.md` 其余候选：清理已合并 `feat/aa-override`、收紧后端 `feedback-author`、下线 `sync-lsposed-mirror.yml`、`DirectTAA v2`、`feat/engine-sound` / `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 下一步优先哪项（新增功能 / 遗留收尾 / 内测反馈跟进）？
- 是否需要为 `reconcileMissingBlobs` 增加“密文缺失但下载索引存在”时的用户提示（当前直接静默清索引）？
