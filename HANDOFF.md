# HANDOFF — 读全文再开始干活

生成时间: 2026-12-21T12:29:04+08:00 · Git HEAD: `b554e3c`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `b554e3c` (2026-12-21T12:29:04+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `b554e3c`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（本轮未动）`[?]`（继承）；线上 VPS 运行 `paddock-api:2.0.0-liveries31` `[?]`（继承）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `a866eaf` / `554114d` / `b554e3c` 对应 GitHub Actions CI 结果；平板 `OPD2413` 与低内存/Android ≤10 机型上 `8.1.0 Fix 5` + 自定义涂装 GPU 池表现；前序待验项（Android 12 及以下实色回退、弱网 `ForceUpdateGate` 250ms 兜底、群内欢迎语与 `"新人提醒已消除。"`、Xiaomi `M2105K81AC` 升新包复核、线上 `core-canary-get` 与 R2 `GetObject`）
- 先读: `CLAUDE.md`（按索引）、`docs/notes/LIVERY_FAST_LOAD.md`、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`.claude/skills/coex-apk-builder/SKILL.md`

## 1. 当前目标
完成 **Ala Mobile 8.1.0 正式版（`versionCode = 200155`）** 全量偏移适配与 `Ala Mobile Pro 8.1.0 Fix 5.apk`（含离线全量最新 DLC + `:npatch_splash` 缓存进度条 + 零清单内置 `NPatch 875`）制作，修复围场页用户卡片右箭头 `>` 过小问题，并解决自定义涂装（`.aliv`/本地图/游戏原生 `.tga`）游戏内切换与进赛道加载慢的问题（同时保证一进主界面 0 卡顿）。三项交付均已在 `MEIZU_20` 真机闭环验证并获用户确认（「可以，非常快速流畅」）。

## 2. 已验证状态 — 工作实际停在哪
- **工作切片 1 已提交并推送 `origin/main`** `[V]`: `a866eaf` — 修复 [PaddockPagerMiuix.kt](file:///home/takotsubo/projects/ala-mobile-tool/app/src/main/kotlin/tools/alamobile/mod/ui/screen/paddock/PaddockPagerMiuix.kt) 用户卡片右箭头，改为与 miuix `0.9.5` `ArrowPreferenceEndAction` 一致的 `MiuixIcons.Symbol.Next` + `SymbolWeights.Light` + `wrapContentSize(unbounded = true).size(12.dp, 32.dp)`，真机截图复核与 `ArrowPreference` 像素级一致。
- **工作切片 2 已提交并推送 `origin/main`** `[V]`: `554114d` — 适配 `8.1.0` 正式版（`SUPPORTED_VERSION_CODE = 200155`、`SUPPORTED_COEX_FIX = 5`，`PADDOCK_VERSION_CODE` 维持 `200151`，59 项既有 RVA + 8 项新增涂装加速 RVA + `IRDS_WHEEL_ROADFORCE_ABS_WRITE` + `unlock_hook.c` 兜底 RVA 全部对齐 `dump.cs`），并落地自定义涂装 v3.1 加速引擎（`AImageDecoder` 低优 3 核开屏预解码 + 1024 赛车服直缩 + 完整 mip 链生成 + `aliv_secure_zero` `memset` 屏障清零 + 帧节流泵入 `DontUnloadUnusedAsset` 常驻 GPU 池 + `Compress`/`GetPixels32`/`ResizeTexture`/`LoadTGA`/`Destroy`/`Apply` 拦截）。
- **固化切片已提交并推送 `origin/main`** `[V]`: `b554e3c` — 新增 `docs/notes/LIVERY_FAST_LOAD.md`、更新 `docs/README.md` §5 索引、更新 `CLAUDE.md`（8.1.0 正式版 `200155` / Fix 5 基线与涂装加速文档指针）、更新 `.claude/skills/coex-apk-builder/SKILL.md` §4.8b（`NPatchSplashActivity` 手动清单补丁，308 行 / 21,003 B）。
- **双端共享记忆已更新** `[V]`: 新增项目记忆 `livery-fast-load-gpu-pool.md`（`MEMORY.md` 现 `156 行 / 21,950 B`）。
- **最新成品 APK 与归档** `[V]`:
  - `安装包/游戏/Ala Mobile 8.1.0 正式版 官方原版.apks`：SHA-256 `6082785a2a1933c65c416c4ae68bea6b06a41b87c68bc1c7c0d734a62b546270`。
  - `安装包/Ala Mobile Pro 8.1.0 Fix 5.apk`（同步归档于 `安装包/游戏/`）：`783M`，SHA-256 `d8280173f0c1ab2be1602fde9869558f7e9141782b651a11c6270997403fb8be`，签名 `Takotsubo.jks`（`b3720382...3a57`），含 `:npatch_splash` 缓存进度条 + 2026-12-21 最新离线全量 DLC + 内置 `NPatch 875`。
  - `安装包/Ala Mobile Tool 1.0.6 Beta 4.apk`（同步自 `app/build/outputs/apk/release/app-release.apk`）：`106240`，SHA-256 `c49b2ca73d25b031dac4b93548a92562d13f693bc11a43156c643b9c6f41afc7`，签名 `CN=AlaMobileTool`（`e0bc20a5...`），zip 内 `xposed`/`npatch` 条目 `0`。
- **`MEIZU_20`（`192.168.50.142:5555`）实机验证通过** `[V]`: 最新一对 APK 已覆盖安装；日志实证开屏 `4.7s` 内即静默完成全年代 40 张预热（`paced GPU pre-warm complete uploaded=40 total_ms=479 max_single_ms=56 pool=40`，早于主界面首帧 1.28s）、赛道 `AssignCorrectMaterials` 从原版 15–30s 降至 `9ms`（默认涂装 `89ms`），用户确认「可以，非常快速流畅」。未动平板 `OPD2413`。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31`；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --no-daemon
Command exited with code 0 (BUILD SUCCESSFUL)
lintReportDebug: 56 warnings, 5 hints, 0 errors (baseline filtered)
Offline verification: apksigner / zip xposed-entry=0 / libala-core.so v3.1 strings all passed
```

## 3. 决策与理由
- **8.1.0 正式版（`200155`）继续走 `"8.1.0 Fix 5"` 且围场 `PADDOCK_VERSION_CODE` 维持 `200151`** `[V]`——保持同 `8.1.0` 赛季榜单连续不分裂，包兼容校验严格对齐 `200155 + Fix 5`。
- **自定义涂装采用「开屏低优 3 核预解码 + 帧节流泵入 `DontUnloadUnusedAsset` 常驻 GPU 池 + `aliv_secure_zero` `memset` 屏障」** `[V]`——在不违反 `.aliv` 绝不落盘红线的前提下，同时做到进主界面 0 卡顿、车库高速切车 0 延迟、进赛道 `9ms` 秒进；详证见 `docs/notes/LIVERY_FAST_LOAD.md` 与 memory `livery-fast-load-gpu-pool`。
- **共存包制作必须手动补写 `NPatchSplashActivity` 的 `:npatch_splash` LAUNCHER 声明** `[V]`——NPatch 875 CLI 只注 `classes.dex` 不改 manifest；已固化至 `.claude/skills/coex-apk-builder/SKILL.md` §4.8b。
- **前序已拍板决策** `[?]`（继承）：离线全量 DLC + 硬件 `SurfaceView` 零卡顿开屏转场（`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`）；概览页 7 态 `ActivationCard` 与面向用户统一 `Ala Mobile Pro` / `Ala Mobile Tool`；非原创涂装无作者概念且审核员必可「编辑涂装」；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`；单 daemon 满速构建不加 `--max-workers=2`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（4 条）** `[V]`：① 制作 Fix 5 时漏写 `AndroidManifest.xml` 的 `NPatchSplashActivity` LAUNCHER 声明（用户反馈「没有开屏缓存重建进度条了」，已补并入 Skill §4.8b）；② v1 仅传 mip 0 给 `Texture2D.LoadRawTextureData(IntPtr, int)`（`mipChain=true` 下必抛 `UnityException` 回落 `ImageConversion.LoadImage` ~350ms/张）；③ v2 仅做 CPU 解码缓存而不做常驻 GPU 池（高速切车 200–390ms、进赛道乱序请求撞背压 3.68s，用户否决）；④ v3 在进主界面后起 6 高优线程每帧连泵 40 张 + `aliv_secure_zero` 逐字节 `volatile uint8_t` 循环阻塞 `UnityMain` 25ms/张（主界面头几秒严重卡顿，用户否决）；⑤ WSL2 下用环境变量 `DOTNET_ROLL_FORWARD=Major` 调 Windows `dotnet.exe` 跑 `Il2CppDumper`（interop 不透传，报缺 .NET 6 退出 150，必须直接传命令行参数 `dotnet.exe --roll-forward Major`）。不要再试。
- **前序已否决（8 条开屏/冷启死路，详证见 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / `LiveryDetailScreen.kt` 将非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`（10×22.4 MB 车身 + 30×5.6 MB 赛车服/头盔），与赛道峰值持平；切年代会淘汰旧年代，但在低内存（6–8 GB）设备上尚未跨机型实测** `[?]`。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）：`livery_v5_integration_test.go` L157 仍有对应用例，待用户决定是否收紧并部署 VPS。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）：下滑顶栏不透内容。
- **其余继承注意项** `[?]`: 所有 `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启会触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6 Beta 4` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落均未真机实测；`01a28f71` 被删旧头盔图无对比；`LiveryEditScreen` 老缓存补 `driverName` 需单次联网；Xiaomi `M2105K81AC` 尚未升新包复核；6 锚点偏华北/山东；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；`rm -rf cache/*` 漏 `.npatch_patch_stamp`；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261221122904-handoff.md`、`.handoffs/20261221012332-handoff.md`、`.handoffs/20261220211357-handoff.md`。

## 6. 下一步（有序）
1. 核查 GitHub Actions 上 `a866eaf` / `554114d` / `b554e3c` 对应 `CI` 结果（确认 `:app:lint` / `:app:testDebugUnitTest` / `:app:assembleRelease` 全绿）。
2. 待用户通过选择题拍板：是否将 `8.1.0 Fix 5` + `1.0.6 Beta 4` 同步安装至平板 `OPD2413` 复测宽屏开屏、涂装零延迟加载与 7 态概览卡片；是否收紧后端 `feedback-author` 并重部署 VPS；是否改造其余 3 页顶栏透出。
3. 按指令跟进群内新包内测反馈（低内存/非 Flyme 机型 GPU 池与开屏转场、`M2105K81AC` 零清单直载复核、欢迎语）、线上 `paddock-app-1` 指标与 R2 `GetObject`，以及 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 是否将最新 `Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6 Beta 4` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
