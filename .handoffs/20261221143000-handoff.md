# HANDOFF — 读全文再开始干活

生成时间: 2026-12-21T13:30:00+08:00 · Git HEAD: `350a353`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `350a353` (2026-12-21T13:30:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `350a353`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（本会话核实 clean，未改动）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-liveries31` `[?]`（继承）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `acfb73f` / `350a353` 对应 GitHub Actions `CI` 最终结果；平板 `OPD2413` 与低内存（6–8 GB）/Android ≤10 机型上 `8.1.0 Fix 5` + `1.0.6 Beta 5` 表现；前序待验项（Android 12 及以下实色回退、弱网 2000ms 兜底、群内欢迎语与 `"新人提醒已消除。"`、Xiaomi `M2105K81AC` 升新包复核、线上 `core-canary-get` 与 R2 `GetObject`）
- 先读: `CLAUDE.md`（按索引）、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`docs/notes/LIVERY_FAST_LOAD.md`、`.claude/skills/coex-apk-builder/SKILL.md`

## 1. 当前目标
根治远端 vivo `V2405A` 用户反馈的 `8.1.0 Fix 5` 开屏 V10 背景音丢失问题，并消除门控提速暴露的早期 `fps_unlock` Unity ICall 闪退与后台空壳偷放 V10 隐患，升版发布内测模块 **`1.0.6 Beta 5`（`106250`）** 并更新 QQ 群内测公告。已在 `MEIZU_20` 与反馈用户的 vivo `V2405A` 双机闭环验证通过。

## 2. 已验证状态 — 工作实际停在哪
- **工作切片已提交并推送 `origin/main`** `[V]`: `acfb73f` — 升级模块至 `1.0.6 Beta 5`（`106250`）；改造 [ForceUpdateGate.kt](file:///home/takotsubo/projects/ala-mobile-tool/app/src/main/kotlin/tools/alamobile/mod/update/ForceUpdateGate.kt) 为本地三关（游戏版本 / 内置 NPatch / 已知过期缓存）+ 本地登录态秒放行、公网更新检查纯后台异步（命中过期立即写缓存、弹提示并经 `revokeActiveFeatures()` + `OverlayManager.dismissAll()` + `ConfigReceiver` 拦截实时停用功能）；新增轻量 `NativeBridge.isIl2CppLoadedSafe()`（`ala_core.c` 20ms 轮询 `dl_iterate_phdr`）确保 `libil2cpp.so` 映射后再装 5 组早期 hook 并激活音视频/早挂悬浮窗；移除 [fps_unlock_hook.c](file:///home/takotsubo/projects/ala-mobile-tool/native/src/fps_unlock_hook.c) 早期安装期 `apply_target_fps()`（延后至主初始化由 `g_fps_applied_once` 安全补设）；新增幂等 `IntroSoundPlayer.startFallbackIfIdle()` 接入 `2000ms` 极端兜底并消除 GMS 重复刷屏。
- **固化切片已提交并推送 `origin/main`** `[V]`: `350a353` — 更新 [INTRO_FAST_BOOT_AND_OFFLINE_DLC.md](file:///home/takotsubo/projects/ala-mobile-tool/docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md)（§1/§2/§3/§4 新增 3 条实证死路）、[docs/README.md](file:///home/takotsubo/projects/ala-mobile-tool/docs/README.md) §5 索引与 [CLAUDE.md](file:///home/takotsubo/projects/ala-mobile-tool/CLAUDE.md) 对应说明。
- **双端共享记忆已更新** `[V]`: 更新项目记忆 `offline-dlc-and-fast-boot-architecture.md`（§4 本地秒放行 + `isIl2CppLoaded` + 早期禁调 ICall）与 `qq-group-announcement-style.md`（§6 面向玩家耗时按端到端体感写，禁夸大内部单函数指标）。
- **最新成品 APK 与公告** `[V]`:
  - `安装包/Ala Mobile Tool 1.0.6 Beta 5.apk`（已清理顶层旧 `Beta 4`）：`versionCode=106250`，`versionName='1.0.6 Beta 5'`，SHA-256 `782571e3a47b3470d0bb282480844c4ded0a748a2a2edc3fa0aa17af21d9e6e1`，签名 `CN=AlaMobileTool`（`e0bc20a5...`），zip 内 `xposed`/`npatch` 条目 `0`。
  - `安装包/Ala Mobile Pro 8.1.0 Fix 5.apk`（本轮未动）：`783M`，SHA-256 `d8280173...03fb8be`。
  - `docs/BETA_ANNOUNCEMENT.md`（本地忽略不进 git）已更新为 `2026/12/21` 仅更新模块 `1.0.6 Beta 5`（7 行纯文本）。
- **双机实测闭环通过** `[V]`:
  - `MEIZU_20`（`192.168.50.142:5555`）已装 `1.0.6 Beta 5`（`dumpsys` 实证 `106250`）；连续 2 轮冷启（`pid=16029/16513`）零闪退、零兜底抢跑、`initIntro` 领先 `IntroLogoManager.Start()` **`+995~1,063ms`**、原版 `introSound` 100% 静音、V10/视频/120 FPS/F1 BGM 全部正常。
  - 远端用户 vivo `V2405A`（OriginOS 16）复测日志（`ala_tool_log_20261221_132517.txt`）两轮冷启（`pid=22852/25339`）零闪退零刷屏：本地门控 `69~124ms` 放行、`initIntro` 领先 `Start()` **`+660~893ms`**、V10 与视频精准同步起播、120 FPS 安全补设、GPU 池预热 `uploaded=40 total_ms=222 max_single_ms=26`。
- **前序 CI 状态** `[V]`: `a866eaf` / `554114d` / `b554e3c` / `aed21bd` 对应 GitHub Actions `CI` 全部 `completed / success`。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31`；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` clean。

### 测试/build 输出（本次 1.0.6 Beta 5 实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --no-daemon
Command exited with code 0 (BUILD SUCCESSFUL in 3m 36s)
lintReportDebug: 56 warnings, 5 hints, 0 errors (baseline filtered)
aapt2: versionCode='106250' versionName='1.0.6 Beta 5' | apksigner: CN=AlaMobileTool | xposed/npatch zip entries: 0
```

## 3. 决策与理由
- **`ForceUpdateGate` 本地三关 + 登录态秒放行，公网模块更新检查纯后台异步 + 过期实时停用** `[V]`——在严守「本地门控判定前零 Hook」前提下消除 500–2000ms 公网延迟对 ~630ms 开屏窗口的撞穿；用户拍板选中推荐方案（否决了 30 分钟 TTL 缓存与纯保持阻塞方案）。
- **`isIl2CppLoadedSafe()` 20ms 轮询门控早期 hook，且 `fps_unlock_install_hooks` 早期禁调 Unity ICall** `[V]`——防止门控提速后抢跑 `dlopen("libil2cpp.so")` 报 `base not found`、防止空壳后台进程偷放 V10、防止 Unity 未就绪直调 `set_targetFrameRate(120)` 致静默闪退。
- **前序已拍板决策** `[?]`（继承）：`8.1.0 Fix 5`（`200155`）维持 `PADDOCK_VERSION_CODE = 200151`；自定义涂装开屏 3 低优核预解码 + 常驻 GPU 池（`docs/notes/LIVERY_FAST_LOAD.md`）；共存包必手动补 `NPatchSplashActivity` LAUNCHER（`coex-apk-builder/SKILL.md` §4.8b）；离线全量 DLC + 硬件 `SurfaceView` 零卡顿开屏转场；概览页 7 态 `ActivationCard` 与面向用户统一 `Ala Mobile Pro` / `Ala Mobile Tool`；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（3 条）** `[V]`：① 每次冷启阻塞等公网 `api.github.com` 返回后再装早期 hook（vivo `V2405A` 公网 `752ms` 必漏 `~630ms` 的 `IntroLogoManager.Start()` 导致掉 V10）；② 在 `fps_unlock_install_hooks` 早期安装期直接主动调用 `apply_target_fps()`（`MEIZU_20` 实证 `libil2cpp.so` 刚映射但 Unity 未初始化完时直调 ICall 瞬间无 tombstone 静默闪退）；③ 不检测 `isIl2CppLoaded` 就在 `250ms` 触发开屏兜底（正常冷启抢跑 `Start()` ~0.9s，崩溃后空壳后台进程还会在桌面后台偷放 V10）。不要再试。
- **前序已否决（8.1.0 Fix 5 & 涂装加速 & 开屏冷启死路，详证见 `docs/notes/LIVERY_FAST_LOAD.md` §4 与 `INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：漏写 `NPatchSplashActivity` LAUNCHER 声明 / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / WSL2 环境变量 `DOTNET_ROLL_FORWARD` 调 `dotnet.exe` / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，切年代淘汰旧年代，但在低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6 Beta 5` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落均未真机实测；Xiaomi `M2105K81AC` 尚未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261221132711-handoff.md`、`.handoffs/20261221122904-handoff.md`、`.handoffs/20261221012332-handoff.md`。

## 6. 下一步（有序）
1. 核查 GitHub Actions 上 `acfb73f` / `350a353` 对应 `CI` 结果（确认 `:app:lint` / `:app:testDebugUnitTest` / `:app:assembleRelease` 全绿）。
2. 待用户通过选择题拍板：是否将 `8.1.0 Fix 5` + `1.0.6 Beta 5` 同步安装至平板 `OPD2413` 复测宽屏开屏、涂装零延迟加载与 7 态概览卡片；是否收紧后端 `feedback-author` 并重部署 VPS；是否改造其余 3 页顶栏透出。
3. 按指令跟进群内 `1.0.6 Beta 5` + `8.1.0 Fix 5` 内测反馈（低内存/非 Flyme 机型 GPU 池与开屏转场、`M2105K81AC` 零清单直载复核、欢迎语）、线上 `paddock-app-1` 指标与 R2 `GetObject`，以及 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 是否将最新 `Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6 Beta 5` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
