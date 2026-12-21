# HANDOFF — 读全文再开始干活

生成时间: 2026-12-21T14:30:30+08:00 · Git HEAD: `ec63677`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `ec63677` (2026-12-21T14:30:30+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `ec63677`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（本会话初始化核实 clean，未改动）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-liveries31` `[?]`（继承）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `395b57f` / `ec63677` 对应 GitHub Actions `CI` 最终结果；计时赛跑出新最快圈后直接点暂停菜单「返回主菜单」核对本地 `TimeAttackRecords` 写入；平板 `OPD2413` 与低内存（6–8 GB）/Android ≤10 机型实测；前序待验项（Android 12 及以下实色回退、弱网 2000ms 兜底、群内欢迎语与 `"新人提醒已消除。"`、Xiaomi `M2105K81AC` 升新包复核、线上 `core-canary-get` 与 R2 `GetObject`）
- 先读: `CLAUDE.md`（按索引）、`docs/notes/PAUSE_MENU_AND_MUSIC_FIX.md`、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`docs/notes/LIVERY_FAST_LOAD.md`、`.claude/skills/coex-apk-builder/SKILL.md`

## 1. 当前目标
实现「赛道内所有情况下的暂停菜单都保留返回主菜单选项」（解除计时赛隐藏并确保直返主菜单且自动保存已跑圈速），并根治返回主菜单首帧暴露的 `music_hook.c` 历史类型混淆闪退。已在魅族 20（`MEIZU_20`）实机复测闭环通过。

## 2. 已验证状态 — 工作实际停在哪
- **工作切片已提交并推送 `origin/main`** `[V]`: `395b57f` — 新增 [pause_menu_hook.h](file:///home/takotsubo/projects/ala-mobile-tool/native/src/pause_menu_hook.h) / [pause_menu_hook.c](file:///home/takotsubo/projects/ala-mobile-tool/native/src/pause_menu_hook.c) 三钩协同（`pauseHandler.Start` 恢复被计时赛 `raceMode==3` 隐藏的 `toMainMenuButton`；`pauseHandler.MainMenu` + `odometerHandler.toMainMenu` 仅在暂停点击且 `raceMode==3` 时先调 `CheckAndSaveTimeAttackTime` 保成绩，再窄窗口临时切 `raceMode` 跳过 `GoToResults()` 直返 `Garage_Baked` 并恢复音量）；同步接入 `CMakeLists.txt` / `ala_core.c` / `OffsetTable.kt` / `NativeBridge.kt` / `AlaMobileModule.kt` / `ForceUpdateGate.kt`（过期撤权同步关停）。同步修复 [OffsetTable.kt](file:///home/takotsubo/projects/ala-mobile-tool/app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt) `AUDIO_SOURCE_SET_VOLUME` 历史错绑（`0x188AC9C` `TweenVolume.set_volume` → `0x3313DB4` 真 `UnityEngine.AudioSource.set_volume`）及 [music_hook.c](file:///home/takotsubo/projects/ala-mobile-tool/native/src/music_hook.c) 3 参 ABI，根治返回主菜单首帧堆越界 `SIGSEGV`。
- **固化切片已提交并推送 `origin/main`** `[V]`: `ec63677` — 新增 [PAUSE_MENU_AND_MUSIC_FIX.md](file:///home/takotsubo/projects/ala-mobile-tool/docs/notes/PAUSE_MENU_AND_MUSIC_FIX.md)（完整 `raceMode` 0–4 表、崩溃栈实证、实现与 3 条已否决死路），同步更新 [docs/README.md](file:///home/takotsubo/projects/ala-mobile-tool/docs/README.md) §5 索引与 [CLAUDE.md](file:///home/takotsubo/projects/ala-mobile-tool/CLAUDE.md) 指针。
- **双端共享记忆已更新** `[V]`: 新增项目记忆 `audio-source-vs-tween-volume-type-confusion.md`（已写回 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/` 并更新 `MEMORY.md`）。
- **最新成品 APK（版本号保持现状未改动）与实机验收** `[V]`:
  - `安装包/Ala Mobile Tool 1.0.6 Beta 5.apk`：`versionCode=106250`，`versionName='1.0.6 Beta 5'`，SHA-256 `e6ddb4573879f0905304bb59809db186a2a0b622cb0d3912503d57d0295ab157`，签名 `CN=AlaMobileTool`（`e0bc20a5...`），zip 内 `xposed`/`npatch` 条目 `0`，`classes.dex` 字节实证旧错绑 `0x188AC9C` 出现 `0` 次、真 `0x3313DB4` 出现 `4` 次。
  - `安装包/Ala Mobile Pro 8.1.0 Fix 5.apk`（本轮未动）：`783M`。
  - `MEIZU_20`（`192.168.50.142:5555`）已覆盖安装最新构建（`lastUpdateTime=2026-12-21 14:23:52`），用户实机复测确认计时赛暂停菜单返回主菜单及音量恢复均无问题。
- **前序 CI 状态** `[V]`: 本会话初始化核实 `acfb73f` / `350a353` / `27fbe8c` 对应 GitHub Actions `CI` 全部 `completed / success`。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31`；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --no-daemon
Command exited with code 0 (BUILD SUCCESSFUL in 3m 15s)
lintReportDebug: 56 warnings, 5 hints, 0 errors (baseline filtered)
aapt2: versionCode='106250' versionName='1.0.6 Beta 5' | apksigner: CN=AlaMobileTool | xposed/npatch zip entries: 0
classes.dex: 0x188AC9C=0, 0x3313DB4=4
```

## 3. 决策与理由
- **三钩协同处理计时赛暂停菜单返回主菜单（常驻开启 + 门控撤权可停用）** `[V]`——仅恢复 `toMainMenuButton` 仍会落入 `odometerHandler.toMainMenu` 的 `raceMode==3 -> GoToResults()` 分支跳结算页；用 `_Thread_local g_in_pause_main_menu` 限定仅在暂停菜单点击窗口内先存圈速再窄窗口切 `raceMode` 直返 `Garage_Baked`，既不丢成绩又不影响车房/放弃(Retire)原有逻辑。
- **修正 `OffsetTable.AUDIO_SOURCE_SET_VOLUME` 至真 `UnityEngine.AudioSource.set_volume`（`0x3313DB4`）并改 3 参 ABI** `[V]`——消除对 `AudioSource*` 误调 `TweenVolume.set_volume` 越界读 `+0x80` 导致的切场景回主菜单 `SIGSEGV`。
- **前序已拍板决策** `[?]`（继承）：`ForceUpdateGate` 本地三关+登录态秒放行、公网检查纯后台异步与 `isIl2CppLoaded` 20ms 轮询、`fps_unlock` 早期禁调 ICall；`8.1.0 Fix 5`（`200155`）维持 `PADDOCK_VERSION_CODE = 200151`；自定义涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 零卡顿开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（3 条，详证见 `docs/notes/PAUSE_MENU_AND_MUSIC_FIX.md` §4）** `[V]`：① 仅在 `pauseHandler.Start` 恢复 `toMainMenuButton` 而不接管 `odometerHandler.toMainMenu`（计时赛点击仍跳 `TimeAttackResults` 结算页而非主菜单）；② 在 `pauseHandler.MainMenu` 入口过早改 `GlobalVariables.raceMode`（先于 `raceUIActives` 重激活，可能干扰 HUD `OnEnable`）；③ `OffsetTable.AUDIO_SOURCE_SET_VOLUME` 使用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `handleMusicVolume.asc`（`MEIZU_20` 实证返回主菜单首帧越界读 `+0x80` 撞相邻 UTF-16 字符串当场 `SIGSEGV`）。不要再试。
- **前序已否决（门控/开屏/涂装加速死路，详证见 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4 与 `LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期安装期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，切年代淘汰旧年代，但在低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6 Beta 5` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261221143000-handoff.md`、`.handoffs/20261221132711-handoff.md`、`.handoffs/20261221122904-handoff.md`。

## 6. 下一步（有序）
1. 核查 GitHub Actions 上 `395b57f` / `ec63677` 对应 `CI` 结果（确认 `:app:lint` / `:app:testDebugUnitTest` / `:app:assembleRelease` 全绿）。
2. 待用户拍板决定：是否将最新构建同步安装至平板 `OPD2413` 验收；是否更新内测版本号/公告分发；是否收紧后端 `feedback-author` 并重部署 VPS；是否改造其余 3 页顶栏透出。
3. 按指令跟进群内内测反馈、线上 `paddock-app-1` 指标与 R2 `GetObject`，以及 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 是否将最新 `Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
