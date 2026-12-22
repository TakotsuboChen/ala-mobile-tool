# HANDOFF — 读全文再开始干活

生成时间: 2026-12-22T20:04:00+08:00 · Git HEAD: `b39fcfa`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `b39fcfa` (2026-12-22T20:04:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `b39fcfa`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `e8d3039`（工作区 clean）`[V]`；线上 VPS `paddock-api:2.0.0-revhist1` 继承自上轮巡检 `[?]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（`691a3b8b`，含本地定制改动，**严禁 push**）、`references/miuix` @ `v0.9.5-rc06-30-g35646348`、`references/KernelSU` @ `v3.3.2-8-gaa2bf79f` `[?]`
- 待重探的 `[?]`: 观察 `paddock-api:2.0.0-revhist1` 满 24h 日间放量期 EdgeOne 日志与后续新打回记录的真机审核历史预览图验收；OPPO/ColorOS 远端用户在后续版本或重登后的实际反馈；计时赛新最快圈经暂停菜单「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装机验收；低内存（6–8 GB）/ Android ≤10/12 机型实测；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/ConfigActivity.kt`、`app/build.gradle.kts`、`app/src/main/kotlin/tools/alamobile/mod/App.kt`、`../ala-mobile-paddock/controller/livery_feedbacks.go`

## 1. 当前目标
定位并修复魅族（Flyme）横屏游戏下小窗打开 Ala Mobile Tool 布局整体右偏错乱问题，按用户指定升版至 `1.0.7 Alpha 1`（`107110`），完成 release 构建、lint、产物同步及 `MEIZU_20` 装机复测。本会话目标已全部达成并经用户实机确认通过。

## 2. 已验证状态 — 工作实际停在哪
- **魅族横屏小窗布局错乱根因定位、修复与升版已提交推送（`b39fcfa`）** `[V]`:
  - 根因：`miuix 0.9.5-rc06`（commit `9ef476c`）在 `MiuixTheme` 根部新增并默认开启 `ProvideDisplayCutoutFix()`（`LocalDisplayCutoutFixEnabled = true`），其在 `OnApplyWindowInsetsListener` 里读取 `WindowManager.currentWindowMetrics.windowInsets.displayCutout` 并无条件 `maxOf` 灌回 View 树的 `WindowInsets.Type.displayCutout()`，未排除小窗/多窗模式。横屏开 Flyme 小窗时物理左侧挖孔（`+42 dp`）被强行注入小窗，致顶栏标题右偏 `+21 dp`、卡片列表与底栏 `GlassNavigationBar` 整体右偏 `+42 dp` 且底栏被挤窄。
  - 修复：在 `ConfigActivity.kt` 权限门与主界面两处 `MiuixTheme` 外层均注入 `LocalDisplayCutoutFixEnabled provides false`（恢复与 `v1.0.5`/`miuix 0.9.3` 一致的系统原生 `WindowInsets` 派发）；同时按 `miuix` 上游示例（commit `08376108`）在多窗模式下将 `NavDisplayEffects.cornerClipRadius` 置为 `0.dp`（读取 `LocalConfiguration.current` 响应模式切换）。
  - 版本号：按用户明确指令由 `1.0.6` (`106300`) 升至 `1.0.7 Alpha 1` (`107110`)（仅改 `app/build.gradle.kts`，测试版未改 README 对外文案）。
- **构建、Lint、产物同步与 `MEIZU_20` 实机复测全绿** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk`（`5,053,534 B`，SHA-256 `7736ca33…`，DEX 命中 `1.0.7 Alpha 1` / `107110` / `isInMultiWindowMode`）已自动同步到 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk`（并清理顶层旧 `1.0.6` 包，SHA-256 一致）。
  - `MEIZU_20`（`192.168.50.142:5555`）装机成功（`0.322s`，`dumpsys package` 确认 `1.0.7 Alpha 1` / `107110`），用户横屏游戏内开小窗复测确认「好了，没问题」。
- **经验固化** `[V]`: 更新双端共享项目记忆 `miuix-095-upgrade-and-nav.md` 及 `MEMORY.md` 索引；本次纯属模块 UI 多窗适配、无新游戏逆向研究，依 `CLAUDE.md` 豁免 `docs/` 更新。
- **继承状态** `[?]`: 线上 `v1.0.6`（`106300`）已对外发布；`main` 现处于 `1.0.7 Alpha 1`（`107110`，含 `c3f3907` 跨包信箱补写修复 + `b39fcfa` 横屏小窗布局修复）；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）`[V]`；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 3m 26s, 0 new lint errors)
unzip -p app/build/outputs/apk/release/app-release.apk 'classes*.dex' | strings | grep -E '1\.0\.7 Alpha 1|isInMultiWindowMode' -> hit (1.0.7 Alpha 1, 107110, isInMultiWindowMode)
adb -s 192.168.50.142:5555 install -r --no-streaming app-release.apk -> exit 0 (Success in 0.322s)
adb -s 192.168.50.142:5555 shell dumpsys package tools.alamobile.mod -> versionCode=107110, versionName=1.0.7 Alpha 1
MEIZU_20 横屏游戏内小窗复测 -> 用户确认「好了，没问题」
```

## 3. 决策与理由
- **全局禁用 `LocalDisplayCutoutFixEnabled provides false` + 多窗 `NavDisplayEffects.cornerClipRadius = 0.dp`** `[V]`——完全恢复与 `v1.0.5`（`miuix 0.9.3`）一致的系统原生 `WindowInsets` 行为，避免依赖各 OEM 小窗 `isInMultiWindowMode` 判定差异，且消除小窗被物理大圆角裁切的问题，详见项目记忆 `miuix-095-upgrade-and-nav`。否决方案：仅在 `!isInMultiWindowMode` 时禁用（存在个别 ROM 小窗不报或延迟报 `isInMultiWindowMode` 的风险，且 `ProvideDisplayCutoutFix` 本就是 0.9.5 为少数横屏平板/折叠屏新增的补丁，本项目之前从未启用）。
- **前序已拍板决策** `[?]`（继承）：`App.syncMailboxAsync` 在 `App.onCreate` + `ConfigActivity ON_RESUME` 按需原子补写跨包信箱（见记忆 `config-flush-on-service-bind`）；涂装审核历史不可变事件表 `livery_submission_review_events` + `retained_keys` GIN 保护（见记忆 `livery-review-history-immutable-events`）；EdgeOne 全网内地单播 VIP 100% L1 热盘保活 + 无 `Age` 冷 L1 精准抢救（见记忆 `livery-cdn-core-shield-architecture`）；官网文档图 `50svh` + 去 `loading="lazy"` + `React.memo`；暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行；`8.1.0 Fix 5` 维持 `PADDOCK_VERSION_CODE = 200151`；涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（1 条）** `[V]`：升级 `miuix 0.9.5` 后沿用 `MiuixTheme` 默认 `LocalDisplayCutoutFixEnabled = true` 与无条件 `rememberNavSystemCornerRadius()` → `ProvideDisplayCutoutFix` 在魅族 Flyme 横屏小窗中将 `WindowManager.currentWindowMetrics` 的物理左侧挖孔（`+42 dp`）强行覆盖进小窗 `WindowInsets.displayCutout`，导致顶栏、卡片和底栏全部右偏且底栏被挤窄。不要再试。
- **前序已否决（跨包信箱/审核历史/EdgeOne CDN/官网文档/发布/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：单轨化删 `App.onServiceBind` 后仅在 `saveAuth()`/`ModConfig.write()` 写信箱指望 `ConfigProvider` 必达（ColorOS 13 关联启动拦截报 `Unknown authority`） / 拿可变状态表 `livery_submissions` 充当审核历史且无引用保护删除 staging 图 / 常态保活仅覆盖 6 个核心 L2 锚点 / Canary 对有 `Age` 真 L1 HIT 单次 `600ms` 就触发全库抢救 / 文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[V]`（`.github/workflows/sync-lsposed-mirror.yml` 仍在仓库）——1.0.6 起已切为零清单直载（无 `META-INF/xposed/`），Xposed 模块仓库校验未自动公开；待决定是否下线该 workflow。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`。
- **`LiveryModerationScreen.kt` (L522)、`LiveryUploadScreen.kt` (L583)、`LeaderboardScreen.kt` (L211) 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[V]`。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6+` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261222200300-handoff.md`、`.handoffs/20261222193000-handoff.md`、`.handoffs/20261222101500-handoff.md`。

## 6. 下一步（有序）
1. 继续跟进 `v1.0.6` / `1.0.7 Alpha 1` 用户反馈与 `paddock-api:2.0.0-revhist1` 满 24h 运行表现（含 EdgeOne `?proxy=1` 回落率与后续新打回记录预览图验收）。
2. 待用户决定是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml`、是否同步装机至平板 `OPD2413` 验收、是否收紧后端 `feedback-author` 并部署、是否改造其余 3 页顶栏透出、以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6+（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + 最新模块同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
