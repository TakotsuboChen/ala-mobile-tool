# HANDOFF — 读全文再开始干活

生成时间: 2026-12-21T01:23:32+08:00 · Git HEAD: `a7f75ad`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `a7f75ad` (2026-12-21T01:23:32+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `a7f75ad`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（本轮未动）`[?]`（继承）；线上 VPS 运行 `paddock-api:2.0.0-liveries31` `[?]`（继承）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `ea97dc2` / `640310d` / `a7f75ad` 对应 GitHub Actions CI 结果、非 Flyme 机型（含平板 `OPD2413`）上 `8.1.0 Fix 4` + `1.0.6 Beta 4` 的冷启/开屏转场/悬浮窗表现、弱网/断网下 `ForceUpdateGate` 250ms 兜底启动时序、以及前序待验项（Android 12 及以下实色回退、群内欢迎语与 `"新人提醒已消除。"`、反馈用户 Xiaomi `M2105K81AC` 升新包复核、线上 `core-canary-get` 与 R2 `GetObject`）
- 先读: `CLAUDE.md`（按索引）、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`docs/design/BUILTIN_NPATCH_DESIGN.md`、`docs/design/LIVERY_DESIGN.md`

## 1. 当前目标
完成 `Ala Mobile Pro 8.1.0 Fix 4` 离线全量最新 DLC 自动化内置、清除全部联网更新检查、极速纯白冷启（`4.81s → 1.66s`），并配套完成 `Ala Mobile Tool 1.0.6 Beta 4 (106240)` 硬件直出零卡顿开屏与单层全屏平滑转场、全内存 V10 声浪（进主界面立停 + 异步主界面音乐）、`ForceUpdateGate` 即时唤醒、早挂悬浮窗图标及退役 `enableFixDlcStuck` / `dlc_guard_hook.c/.h`。本轮全部代码、APK 与 `MEIZU_20` 真机实测均已通过并获用户确认（「可以了」）；余下为跨机型复测、CI 核查及前序待用户拍板的后端/UI 事项。

## 2. 已验证状态 — 工作实际停在哪
- **工作切片 1 已提交并推送 `origin/main`** `[V]`: `ea97dc2` — 新增 `scripts/coex_bake_offline_dlc.py`（离线全量最新 DLC 内置、7 处 `libil2cpp.so` 原地等长修补、去 Unity 原生开屏、禁用 `level0` 唯一 `VideoPlayer`、`boot.config` `-2.23s` 权限去阻、纯白主题、视频/48kHz 音频重编与 `doNotCompress` 重写）。
- **工作切片 2 已提交并推送 `origin/main`** `[V]`: `640310d` — 模块 `1.0.6 Beta 4 (106240)`（`SUPPORTED_COEX_FIX = 4`，21 文件改动：新增 `IntroVideoOverlay.kt`，重构 `IntroSoundPlayer.kt` / `MusicPlayer.kt` / `intro_hook.c` / `ForceUpdateGate.kt` / `AlaMobileModule.kt` / `OverlayManager.kt`，彻底删除 `enableFixDlcStuck` 与 `native/src/dlc_guard_hook.c/.h`）。
- **固化切片已提交并推送 `origin/main`** `[V]`: `a7f75ad` — 新增 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`，归档 `docs/notes/DLC_GUARD_NOTES.md`，同步 `docs/design/BUILTIN_NPATCH_DESIGN.md`（§5.7）、`docs/README.md`、`.claude/skills/coex-apk-builder/SKILL.md`（`305 行 / 20,575 B`）与 `CLAUDE.md`。
- **双端共享记忆已更新** `[V]`: 新增项目记忆 `offline-dlc-and-fast-boot-architecture.md`（`MEMORY.md` 现 `155 行 / 21,664 B`）；标记项目记忆 `dlc-stuck-rootcause-and-hook-point.md` 已退役；全局记忆 `concurrent-gradle-daemons-oom-wsl.md` 追加「只串行单 daemon，严禁加 `--max-workers=2` 限流」。
- **最新成品 APK 与顶层拿取区** `[V]`:
  - `安装包/Ala Mobile Pro 8.1.0 Fix 4.apk`（同步归档于 `安装包/游戏/`）：`783M`，SHA-256 `32ffc0fe4002ff24bb85ca71eadae9f938426499a4c3e8495d725741c901d3ed`，签名 `Takotsubo.jks`（`b3720382...3a57`），内置 `NPatch 875` 零清单直载。
  - `安装包/Ala Mobile Tool 1.0.6 Beta 4.apk`（同步自 `app/build/outputs/apk/release/app-release.apk`）：`106240`，SHA-256 `3ef173de8c96e28ede9f10b9a2b31f61b95789120648c1598bc92d4b1c5bb109`，签名 `CN=AlaMobileTool`（`e0bc20a5...`），zip 内 `xposed`/`npatch` 条目 `0`。
- **`MEIZU_20`（`192.168.50.142:5555`）实机全链路验证通过** `[V]`: 已覆盖安装上述最新一对 APK；冷启 `IntroLogoManager.Start()` 降至 `1.66s`（原 `4.81s`）、0s 并行加载开屏视频零卡顿、全屏单层黑幕平滑进车库无黑边无闪回、V10 进主界面立即切主界面音乐、悬浮窗早挂且位于视频之上、无偶发丢 V10/Logo；用户确认「可以了」。未动平板 `OPD2413`。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31`；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --no-daemon
Command exited with code 0 (3m 11s)
lintReportDebug: 56 warnings, 5 hints, 0 errors
Offline verification: DEX / libala-core.so / apksigner / zip xposed-entry=0 all passed
```

## 3. 决策与理由
- **离线全量 DLC + 7 处原地等长 `libil2cpp.so` 补丁 + 退役 `dlc_guard_hook`** `[V]`——从根源消除弱网/墙外 CDN 卡死与冷启检查，0 字节漂移保 `OffsetTable` 稳定；详证见 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`。
- **仅禁用 `level0` 唯一 `VideoPlayer` + 硬件 `SurfaceView` 独立合成层 + 单层全屏 `160ms` 淡黑 / `150ms` 车库缓冲刷新 / `220ms` 淡出** `[V]`——0% 占 `UnityMain` 实现 0s 并行加载零卡顿，同时避免双层竞速黑边、`SurfaceView` `CLEAR` 挖穿与切场景闪回加载页；详证见 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §1–§4。
- **全内存 `AudioTrack(MODE_STATIC)` + `48000 Hz` V10 + `ForceUpdateGate.addVerdictListener` 即时唤醒** `[V]`——彻底消除 26ms 启动竞态与软件音频抖动；外放 ~0.33s 极短一顿已用 HAL logcat 实证为 `MEIZU_20` Flyme 游戏助手切 Cirrus SmartPA 场景（`51ms` 硬件静音），不做软件硬补。
- **单 daemon 满速构建不限流** `[V]`——用户明确纠正「不要限流，占用太低了」，见全局记忆 `concurrent-gradle-daemons-oom-wsl.md`。
- **前序已拍板决策** `[?]`（继承）：概览页 7 态 `ActivationCard` 与面向用户统一 `Ala Mobile Pro` / `Ala Mobile Tool`（见 memory `user-facing-ala-mobile-pro-naming`）；非原创涂装无作者概念且审核员必可「编辑涂装」（`livery-nonoriginal-no-author`）；`miuix 0.9.5-rc06` + `miuix-nav` + 官方标准 `GlassNavigationBar`（`miuix-095-upgrade-and-nav`）；零清单直载 `NPatch 875`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（8 条，详证见 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[V]`：① 仅跳过 `videoPlayer.Prepare()` 保留 Unity `VideoPlayer` 启用（仍卡顿且触发解码器重建）；② 裁短 mp4 至 `1.70s` 并回退 Patch 5（白多等 1.6s，用户否决）；③ 只遮 `1920x768` 视频区与 Unity 黑幕双层同步淡黑（露左/右/底三条超大黑边）；④ `Fade(0->0, 0.08s)` 期间 `0ms` 瞬间撤视频（Logo 闪失变白再硬切无过渡）；⑤ 将 `fullBlackFader` 插在 `index 1`（被 `UnityPlayer` `SurfaceView` `PorterDuff.Mode.CLEAR` 挖穿不可见）；⑥ 收到 `isInMainMenu()` 立刻淡出黑幕不等待 `150ms`（闪回 `level0` 旧加载页）；⑦ 给 `AudioTrack(MODE_STATIC)` 填 `120ms` 静音前导试图掩盖 Flyme `+2392ms` Cirrus 51ms 硬件静音（时机错位且属 PA 切换）；⑧ 配置纯白冷启时把 `unity.splash-enable` 设为 `false`（撤掉无图纯白遮罩反而暴露黑 `SurfaceView`）。不要再试。
- **本轮构建被用户纠正** `[V]`：给单 daemon Gradle 加 `--max-workers=2` 限流（用户明确否决）。不要再试。
- **前序失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / `LiveryDetailScreen.kt` 将非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **所有 `IntroVideoOverlay` 视图 Z 序必须经 `findInsertIndexBelowOverlays(root)` 落于 `UnityPlayer` 之上、`ala_tool_toggle` 之下** `[V]`——否则要么被 `SurfaceView` 挖穿、要么盖住悬浮窗图标。
- **首次刷完 `8.1.0 Fix 4` 后第一次冷启会触发 `:npatch_splash` 重建 `origin.apk` 缓存** `[V]`——切勿中途打断，测量冷启耗时需在缓存就绪后的日常冷启中采集。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）：`livery_v5_integration_test.go` L157 仍有对应用例，待用户决定是否收紧并部署 VPS。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）：下滑顶栏不透内容。
- **其余继承注意项** `[?]`: Android 12 及以下实色回退仅源码走查未真机实测；`8.1.0 Fix 4` 与 `1.0.6 Beta 4` 强配套（`SUPPORTED_COEX_FIX = 4`）；`01a28f71` 被删旧头盔图无对比；`LiveryEditScreen` 老缓存补 `driverName` 需单次联网；Xiaomi `M2105K81AC` 尚未升新包复核；6 锚点偏华北/山东；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；`rm -rf cache/*` 漏 `.npatch_patch_stamp`；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261221012332-handoff.md`、`.handoffs/20261220211357-handoff.md`、`.handoffs/20261220205444-handoff.md`。

## 6. 下一步（有序）
1. 核查 GitHub Actions 上 `ea97dc2` / `640310d` / `a7f75ad` 对应 `CI` 结果（确认 `:app:lint` / `:app:testDebugUnitTest` / `:app:assembleRelease` 全绿）。
2. 待用户通过选择题拍板：是否将 `8.1.0 Fix 4` + `1.0.6 Beta 4` 同步安装至平板 `OPD2413` 复测宽屏开屏与 7 态概览卡片；是否收紧后端 `feedback-author` 并重部署 VPS；是否改造其余 3 页顶栏透出。
3. 按指令跟进群内新包内测反馈（非 Flyme 机型开屏/转场、`M2105K81AC` 零清单直载复核、欢迎语）、线上 `paddock-app-1` 指标与 R2 `GetObject`，以及 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 是否将最新 `Ala Mobile Pro 8.1.0 Fix 4` + `Ala Mobile Tool 1.0.6 Beta 4` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
