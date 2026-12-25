# 新安装默认设置覆写（`settings_defaults_hook`）与游戏外部数据镜像恢复（`GameMirror`）

> 状态：**活跃** · 最后编纂：2026-12-25
> 一句话结论：① 游戏无存档时在 `GlobalVariables.initializeSettingValuesForOpenGl/Vulkan` 灌出厂默认值，hook 这两个函数在 orig 后原地覆写 `GlobalVariables.sV` 22 个字段（含 Vulkan 默认为 1 的 `_graphicsShadow`）实现「新安装默认设置」，并同步在 `!PlayerPrefs.HasKey("SelFlag")` 时经 `il2cpp_runtime_invoke` 写入默认国家 `"cn"`（中国）+ `Save()` 跳过首次进赛道选国家弹窗，已有存档零影响；② hook `MenuUIAnimator.ProcessAuthentication` 在未登录态先调原生 `firstConnNo` 置位 `PlayerPrefs("firstConn")=1`，去除新安装主界面首次 Sign in 弹窗；③ 清游戏数据会连 `Android/media/<游戏包>/` 与 `Android/data/<游戏包>/` 一起清掉，模块用私有 `filesDir/game_mirror/` 镜像 + 跨包信箱自动恢复涂装密文、控件位置、待传队列，并清理「索引还在、密文已丢」的孤儿记录。

---

## 1. 结论（发现）

1. **无存档（新安装 / 清游戏数据）时游戏走 `initializeSettingValuesForOpenGl/Vulkan`** `[V]`：`MenuUIAnimator.Awake` 与 `GlobalVariables.retrievePlayerSettings`（`0x18F1F84`）在 `SaveLoadManager.loadPlayerSettings()`（`0x1911588`）返回失败后新建 `settingsValues` 并调用 `GlobalVariables.initializeSettingValuesForOpenGl`（`0x18F1D5C`）或 `ForVulkan`（`0x18F1E08`）。已有存档的用户不会走到这两个函数 ⇒ 在此覆写只影响新档，零存档污染。
2. **`settingsValues` 字段偏移（8.1.0 正式版 200155）** `[V]`：`_graphicsQuality` 0x10 / `_graphicsReflection` 0x14 / `_graphicsResolution` 0x18 / `_graphicsOpponents` 0x1C / `_graphicsFramerate` 0x20 / `_graphicsShadow` 0x24 / `_graphicsSpecialFx` 0x28 / `_gameControlLayout` 0x2C / `_gameRacingLine` 0x30 / `_gameAutoBrake` 0x34 / `_gameAutoSteer`(float) 0x38 / `_gamePenalties` 0x3C / `_gameRaceLength` 0x40 / `_gameDamages` 0x44 / `_gameFailures` 0x48 / `_gameDifficulty` 0x4C / `_gameSafetyCar` 0x50 / `_gameDriveMode` 0x54 / `_gameFuelConsumption` 0x58 / `_gameWeather` 0x6C / `_androidUsesGiro` 0x90 / `_cameraTiltEnabled` 0x94。
3. **枚举值映射以反汇编枚举顺序为准，`datapack` 序列化里的 `m_Value` 全为 0 不可信** `[V]`：画质 0..3 Low/Mid/High/Ultra；实时反射 0..2 Off/Basic/Advanced；实时阴影 0..2 Off/Basic/…（Vulkan 原版在 `0x94a650` 常量四元组 `(0, 1, 0, 0)` 中把 `_graphicsShadow` 设为 `1` 基础，OpenGL 用 `xzr` 设为 `0` 关）；特效 0..4 Off/Low/Mid/High/Ultra；玩家数量 0..4 = 6/10/16/20/22；分辨率 0..3 Low/Mid/High/Ultra；帧率 0..1 = 30/60；控制 0..2 Tilt/Touch/Analog；处罚/车损 0..2 Off/…；比赛长度 0..7（`3 laps`=0；`1 laps` 是模块 `race_length_hook` 注入的哨兵 8）；汽车动力学 0/1 Classic/Simulation；天气 0..4 Random/Sunny/Light rain/Heavy rain/Variable；TC/ABS/燃料/安全车/刹车辅助 0/1；难度 slider 0..100。
4. **用户定案的默认设置（22 字段）** `[V]`：画质 高(2)、实时反射 关(0)、分辨率 极致(3)、玩家数量 22(4)、帧率 60(1)、实时阴影 关(0)、特效 关(0)、控制 陀螺仪(0)、赛车线 开(1)、刹车辅助 关(0)、转向辅助 关(0.0f)、处罚 关(0)、比赛长度 3 laps(0)、车损 关(0)、故障 关(0)、难度 100、安全车 开(1)、汽车动力学 模拟(1)、燃料 开(1)、天气 晴天(1)、使用陀螺仪 勾选(1)、摄像机跟随倾斜 不勾选(0)。
5. **新安装主界面首次 Sign in 弹窗机制（2026-12-25 反汇编实证）** `[V]`：`MenuUIAnimator.Start`（`0x1A8DEA0`）调用 `PlayGamesPlatform.Activate()` + `PlayGamesPlatform.Instance.Authenticate(ProcessAuthentication)`。当 `status != SignInStatus.Success (0)` 时，`MenuUIAnimator.ProcessAuthentication`（`0x1A8D670`）检查 `PlayerPrefs.HasKey("firstConn")`（GOT `0x3779228 -> 0x3898570 'firstConn'`）：若未置位，则调用 `GlobalUIHandler.openConnAlertCanvas(true, "Sign in", "Connect to Google Play Games to get leaderboards and other features!", firstConnYes, "SIGN IN", firstConnNo, "Later")`；若已置位，则直走 `ClearAccountUI()`（`0x1A8DA34`）。而 `MenuUIAnimator.firstConnNo`（`0x1A8D530`）仅写 `PlayerPrefs.SetInt("firstConn", 1)`。
6. **新安装首次选国家弹窗与存储机制（2026-12-25 反汇编 + 资源实证）** `[V]`：全游戏玩家的国家唯一存储键为 `UnityEngine.PlayerPrefs` 字符串键 **`"SelFlag"`**（GOT `0x376ce30 -> 0x388dc08 'SelFlag'`，全 SO 共 10 个方法引用）。全游戏触发首次选国家弹窗（`GlobalUIHandler.OpenCountryFlagSelection` `0x190B468`）的 3 个玩家入口——`MenuUIAnimator.CanProceedToLoadingScreen`（`0x1A8F150`，`raceMode == 3` 计时赛进赛道前）、`TemporaryChallengeHandler.GoToTimeAttackPreRun`（`0x193A770`，限时挑战进赛道前）与 `multiNameSaver.saveName`（`0x17B0704`，多人联机起名时）——判据均为 `!PlayerPrefs.HasKey("SelFlag")`。从 `datapack.unity3d` 提取 `TextAsset 'country'` 实证中国条目为索引 `[50]`：`{'capital': 'Beijing', 'code': 'cn', 'continent': 'Asia', 'flag_1x1': 'flags/1x1/cn.svg', 'flag_4x3': 'flags/4x3/cn.svg', 'iso': True, 'name': 'China'}`，**`code` 为全小写 `"cn"`**；游戏各处显示国旗走 `Resources.Load<Sprite>("flags/" + PlayerPrefs.GetString("SelFlag"))`。
7. **清游戏数据会删除 `Android/media/<游戏包>/`、`Android/data/<游戏包>/` 与游戏私有数据** `[V]`（实机 2026-12-25）：涂装密文 `liveries/blobs/*.aliv`、本地涂装 `liveries/local/*.aloc`、试用 `liveries/trial_blobs/*.aliv`、装配/试用清单 `active_equipped.json`/`trial_override.json`、配置/登录信箱、控件位置（只在游戏 externalFilesDir 的 `ala_tool_config.json` 里）、游戏进程待传圈速队列 `paddock_pending_laps.json` 全部丢失；模块私有 `filesDir` 里的索引（`livery_downloads.json`/`livery_equipped.json`）不受影响。
8. **镜像只保护写入之后的数据** `[V]`：在 `GameMirror` 装上之前已被清掉的密文没有副本可恢复，只能清掉孤儿索引后由用户重新下载/重新装配/重新拖位置（实机 2026-12-25：清数据在镜像版本之前，首次打开模块 App 时同步到的只有 `active_equipped.json`，无 blob）。
9. **孤儿索引清理** `[V]`：`LiveryStore.reconcileMissingBlobs` 判断密文是否存在于「游戏媒体目录或模块镜像任一」；都没有则从下载索引与装配表删除（实机 `MEIZU_20` 清数据后首次触发：`dropped 6 pack(s)`、`dropped 84 equipped slot(s)`）。只在模块进程 + 已授 AFA 时执行。

---

## 2. 依据（研究）

- **反汇编**：`GlobalVariables.initializeSettingValuesForOpenGl` `0x18F1D5C`、`ForVulkan` `0x18F1E08`（`0x949de0`=`(2,1,1,3)`、`0x94a650`=`(0,1,0,0)` 实证 Vulkan 默认 `_graphicsShadow=1`）、`retrievePlayerSettings` `0x18F1F84`、`loadPlayerSettings` `0x1911588`；`MenuUIAnimator.Start` `0x1A8DEA0`、`ProcessAuthentication` `0x1A8D670`、`firstConnNo` `0x1A8D530`、`ClearAccountUI` `0x1A8DA34`（`.rela.dyn` 实证 `0x3779228 -> 'firstConn'`、`0x3779258 -> 'Sign in'`、`0x3779260 -> 'Connect to Google Play Games to get leaderboards and other features!'`、`0x3779250 -> 'SIGN IN'`、`0x3779268 -> 'Later'`）。设置页下拉框顺序与 `RetrieveOpponentsNumber` / `applyChosenResolution`（Ultra=0.8）/ `AndroidUsesGyro(bool)` 写 sV+0x90 / `SetCamTilt.setCase(bool)` 写 sV+0x94 由反汇编核对。
- **静态字段读取**：`GlobalVariables.sV` 是静态字段（8.1.0 静态字段 `+0xB0`），native 经 `il2cpp_domain_get` → `domain_get_assemblies` → `assembly_get_image` → `class_from_name("", "GlobalVariables")` → `class_get_field_from_name("sV")` → `il2cpp_field_static_get_value` 取值并缓存 `FieldInfo`。
- **反汇编与资源实证（默认国家 `SelFlag`）** `[V]`：`GlobalUIHandler.OpenCountryFlagSelection`（`0x190B468`）全 SO 6 个调用方（3 个玩家首次入口 + `editCarsNamesHandler` 车队/双车手旗帜自定义 3 处）；GOT `0x376ce30 -> 0x388dc08 ('SelFlag')` 全 SO 10 个引用方法（`MenuUIAnimator.CanProceedToLoadingScreen`/`StoreFlagInfo`、`TemporaryChallengeHandler.GoToTimeAttackPreRun`/`UpdateFlag`、`multiNameSaver.saveName`/`StoreCountryFlag`、`MultiplayerLobbyManager.Start`/`placePlayerFlag`/`OnJoinedRoom`/`OnEvent`）；UnityPy 解析 `datapack.unity3d` 内 `TextAsset 'country'`（266 项）实证 `[50] China` `code='cn'`。
- **实机日志（`MEIZU_20`，`Ala Mobile Pro 8.1.0 Fix 6` + 模块 `1.0.7 Beta 1`，2026-12-25 `pid=4405`）** `[V]`：
  - `settings_defaults: hooked GlobalVariables.initializeSettingValuesForOpenGl @ 0x72f686cd5c` / `...ForVulkan @ 0x72f686ce08` / `...ProcessAuthentication @ 0x72f6a08670` / `hooks installed (ok=1, ...)`；
  - 清数据后：`settings_defaults: GlobalVariables.sV field resolved: 0x72936b2028` → `settings_defaults: applied custom new-install defaults to sV=0x71483e5840` → `settings_defaults: PlayerPrefs methods resolved (hasKey=0x729374ad80 setString=0x729374ac78 save=0x729374ae30)` → `settings_defaults: applied default country SelFlag=cn` → `settings_defaults: suppressed first-time Sign in popup (status=2)`；用户实测首次进赛道不再弹国家选择窗。
  - 镜像链路：模块进程 `GameMirror: restored 3 small file(s) to game mailbox` → `restored 87 file(s) to game mailbox`（84 个 `.aliv` + 3 个小文件）→ `synced 86 mailbox file(s) into mirror`；游戏进程 `positions restored from mailbox into local config`、native `livery: equipped config synced (exists=1 active=84 diff=1)` → GPU 预热 `uploaded=40` / `uploaded=44` `pool=84`，全程无 `falling back to stock` / `unreadable`。
  - 节流验证：一次拖拽 `position saved` 79 次（每帧），模块 `GameMirror: synced 1 small mailbox file(s)` 仅 3 次（约 3 s 间隔）。

---

## 3. 实现（固化）

- **默认设置、默认国家与去首次 Sign in 弹窗**：
  - `native/src/settings_defaults_hook.c` / `.h`：hook 两个 `initializeSettingValues*`（静态方法 ABI：`x0 = method_info`），orig 后 `apply_defaults()` 覆写 `GlobalVariables.sV` 共 22 个字段（含 `OFF_GRAPHICS_SHADOW = 0x24 -> 0`），并调用 `apply_default_country()` 经 ELF 导出（`il2cpp_class_get_method_from_name` / `il2cpp_runtime_invoke` / `il2cpp_string_new` / `il2cpp_object_unbox`）解析 `UnityEngine.PlayerPrefs` 的 `HasKey(1)` / `SetString(2)` / `Save(0)`（零新增 RVA 偏移，跨版本免疫），仅在 `!HasKey("SelFlag")` 时写入 `"cn"` 并 `Save()`；同时 hook `MenuUIAnimator.ProcessAuthentication(SignInStatus status)`（实例方法 ABI：`x0=self, w1=status, x2=method_info`），`status != 0` 时先调原生 `firstConnNo(self, NULL)` 写 `PlayerPrefs("firstConn")=1` 再放行 orig。
  - `app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt`：`GLOBAL_VARIABLES_INITIALIZE_SETTINGS_OPENGL = 0x18F1D5CL`、`..._VULKAN = 0x18F1E08L`、`MENU_UI_ANIMATOR_PROCESS_AUTHENTICATION = 0x1A8D670L`、`MENU_UI_ANIMATOR_FIRST_CONN_NO = 0x1A8D530L`。
  - `NativeBridge.initSettingsDefaults(initGl, initVk, processAuth, firstConnNo)` / `initSettingsDefaultsSafe()`；`AlaMobileModule` 早期 livery 块和 15s 兜底块各调一次。
  - 日志特征串：`settings_defaults: GlobalVariables.sV field resolved:`、`settings_defaults: applied custom new-install defaults to sV=`、`settings_defaults: PlayerPrefs methods resolved (...)`、`settings_defaults: applied default country SelFlag=cn`（已有值时 `PlayerPrefs SelFlag already set, keeping existing country`）、`settings_defaults: suppressed first-time Sign in popup (status=...)`。
- **游戏外部目录镜像**：
  - `app/src/main/kotlin/tools/alamobile/mod/config/GameMirror.kt`：模块私有镜像目录 `filesDir/game_mirror/<相对路径>`；写入时同步（`writeBytes`/`writeText`/`delete`/`deleteSubdir`/`mirrorFromMailbox`）；全量同步 `syncAllMailboxToMirror`（小 JSON + `liveries/{blobs,local,trial_blobs}`）与回填 `restoreAllToMailbox`（只在目标缺失/为空时写）；小文件 `syncSmallMailboxToMirror`/`restoreSmallToMailbox`；`scheduleRestoreAll` 5 s 节流异步。
  - 写入镜像的调用点：`LiveryStore`（`writeProductionBlob`、`equipLocalSlot`、`migrateLegacyLocalExtensions`、`installTrialOverride`、`writeTrialBlobAtRel`、`pruneUnreferencedTrialBlobs`、`clearTrialOverride`、`saveEquippedMapLocked`、`deleteLocalSlotArtifacts`、`deleteUnusedBlobIfUnreferenced`）与 `LiveryClient.downloadPackToLocalWithOutcome` 的增量复用分支。
  - 游戏进程写的文件：`ModConfig.saveOverlayPosition` 额外写 `Android/media/<游戏包>/ala_tool_positions.json` 并 `GameMirror.requestSyncFromGameProcess`（3 s 节流 ping `ConfigProvider.SYNC_MIRROR_METHOD`）；`PaddockClient` 的 `enqueue`/`drainQueue` 写 `paddock_pending_laps.json` 到媒体目录并 ping。
  - 恢复入口：模块 App 打开（`App.syncMailboxAsync` 先全量同步再全量回填，最后 `reconcileMissingBlobs`）；游戏启动经 `ConfigProvider.call`（任何 method 都先同步小文件 + 异步全量恢复）；游戏进程侧 `ModConfig.restorePositionsFromMailbox`（`readFromTargetProcess` 时把位置信箱合并进本地配置）与 `PaddockClient.restoreQueueFromMailbox`（`readQueue` 本地缺失时从信箱恢复）。
  - `CrossPkgMailbox.copyFromFile(pkg, name, src)`：把本地文件原子复制回信箱。
  - 日志特征串：`GameMirror: synced N ... into mirror`、`GameMirror: restored N ... to game mailbox`、`positions restored from mailbox into local config`、`pending queue restored from mailbox`、`reconcileMissingBlobs: dropped ...`。
- **漆面材质**（`LiveryEditScreen.kt` + `LiveryStore.equipLocalSlot(paintMetallic, finishMatte)`）：车贴槽位选完本地图片先弹「漆面材质」`OverlayDialog`（色漆层 实色/金属、清漆层 亮面/哑光，下拉 `renderInRootScaffold=false`），确认后落盘；`EquippedSlotRecord.paintMetallic/finishMatte` 已有字段与 native `livery_hook.c` 消费，无需改 native。
- **配置页**：六张单列列表入口卡片（常规/叠加层/操控/响应曲线/涂装/杂项，手机与平板统一 `ArrowPreference`；操控用裁切 21×21 的 Material Symbols `JoystickIcon`）；新增 `ConfigureGeneral`、`ConfigureControls` 两个二级页，删除 `ConfigureNativeFeatures`；「叠加层」页外观样式三项（控件透明度/边框粗细/边框圆角）在线性踏板关闭时自动折叠。

---

## 4. 已否决的方案

- **[X] hook `loadPlayerSettings` 返回值或写持久化字段改默认设置**：写 `sV` 字段会被 `odometerHandler.OnDestroy` → `savePlayerSettings` 落盘污染存档；hook 返回值影响面不可控。改用 hook `initializeSettingValues*` orig 后原地写内存。
- **[X] 让模块进程直接写游戏 `Android/data/<游戏包>/`**：AFA 也排除他包 ASD（官方明文，实测 `ENOENT`），只能经 `Android/media/<游戏包>/` 信箱间接转交，由游戏进程合并进自己的 externalFilesDir。
- **[X] 每次拖拽都 ping 模块进程同步镜像**：每帧一次 `saveOverlayPosition`，实机 00:41 一次拖拽打出 103 条 `synced 1 small mailbox file(s)`；改为 3 s 节流（数据仍每帧写信箱，只节流 ping）。
- **[X] 把位置保存改为仅在 ACTION_UP 时写**：旧代码故意每帧写本地，防止拖拽过程中进程被杀丢位置；只节流通知不改写盘节奏。

---

## 5. 待验证

- [?] 已有存档用户升级后 `initializeSettingValues*` 不被调用，默认设置不生效——逻辑上成立，待用户用已有存档实测确认无副作用。
- [?] 镜像恢复在「清数据后直接开游戏（不先开模块 App）」时依赖 `ConfigProvider` 可达；若机型/ROM 拦截 provider，需先开模块 App 才能恢复（当前 `MEIZU_20` 实测直接开游戏可恢复）。
- [?] `reconcileMissingBlobs` 会删掉密文缺失的下载包与装配槽，若某次清数据只清了一半（如 blob 还在但目录权限异常）可能误删——当前判据是 `fileLength > 0` 或镜像文件存在。
