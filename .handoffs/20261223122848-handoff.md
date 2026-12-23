# HANDOFF — 读全文再开始干活

生成时间: 2026-12-23T00:22:50+08:00 · Git HEAD: `9251516`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `9251516` (2026-12-23T00:22:50+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `9251516`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `79405bb`（工作区 clean `[V]`）；线上 VPS `paddock-api:2.0.0-botmsg1` 已上线并验证 `200 OK` `[V]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（含 `XposedLogPrinter.java` / `LSPApplication.java` Fix 6 启动竞态修复，**严禁 push**）`[V]`；`references/miuix` @ `v0.9.5-rc06-30-g35646348`、`references/KernelSU` @ `v3.3.2-8-gaa2bf79f` `[?]`（继承）
- 待重探的 `[?]`: 关注 `NPatch-Sweep`（`LSPApplication.java:482`）在大盘设备是否偶发 `libc.__openat` 竞态；Android 17 反馈用户（OnePlus PKG110 / ColorOS V17.0.0）复测本地图片涂装与老 `.jpg` 迁移；`paddock-api:2.0.0-botmsg1` 满 24h 运行与 EdgeOne 回落率；OPPO/ColorOS 远端用户反馈；计时赛新最快圈经暂停「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + 最新 Tool）验收；低内存（6–8 GB）/ Android ≤10/12 机型实测；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`native/src/livery_hook.c`、`native/src/race_length_hook.c`、`docs/TECHNICAL_ANALYSIS.md` §6.5–6.6、`docs/notes/RACE_LENGTH_ONE_LAP.md`、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §18

## 1. 当前目标
完成「全游戏车手姓前名后与双 TMP 强调样式对齐」「激活卡片加 QQ 群文件下载提示」「围场机器人入群文案更新并上线」「游戏内比赛长度新增 `1 laps`（默认模块 hook）」「根治 `NPatch-LogFlusher` 与 `libc.__openat` 启动竞态 `SIGILL` 并发布 `Ala Mobile Pro 8.1.0 Fix 6`（同步 `SUPPORTED_COEX_FIX = 6`）」的全量实现、构建、部署、装机与 4 轮冷启压测。本会话全部目标已达成并验收通过。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 实际工作已提交推送（`a83d293`）** `[V]`（版本号维持 `1.0.7 Alpha 1` / `107110` 未动）：
  - **全游戏车手全名与双 TMP 强调样式对齐**：全 `.so` 47 处 `GetResolved*` 调用图补齐 `StandingsManager.PopulateStandings`（`0x181C140`，覆盖赛后/排位/总榜 5 处积分榜）与 `LocalMultiplayerSelectionPlayer.SelectDriver`（`0x17AA89C`）；新增 `apply_tmp_name_font_style()` 经 `TMP_Text.set_fontStyle`（`0x32B59AC`）幂等交换唯二双 TMP 控件的强调位（领奖台 `ZHOU`/`Guanyu`，积分榜粗体 `Zhou`/常规 `Guanyu`），用户实机确认通过。
  - **激活卡片文案更新**：`OverviewPagerMiuix.kt` 全部 5 个异常状态补充「请前往 QQ 群文件下载」提示（点击行为维持 Toast 不变）。
  - **游戏内比赛长度 `1 laps`**：新增 `native/src/race_length_hook.c/.h`（`AlaMobileModule` 默认安装，无模块 UI 开关），在 `settingsHandler.game_laps` 首位插入 `"1 laps"`（存盘哨兵 `8`、全局投影 `0`、`StandingsLogic.Awake` 改写 `lapsCount[0]=1`、`prerunHandler` 补足赛前标签与变动检测）。
  - **Fix 6 门控同步与产物验收**：`VersionGate.SUPPORTED_COEX_FIX = 6`；release 构建与 lint 全绿；顶层 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` 已同步（SHA-256 `9b685237566b7c410785bd914e19f25e9d51f108b0757f4676ad6a0fe4b67bfe`）。
- **`../ala-mobile-paddock` 机器人文案改动已提交推送并上线（`79405bb`）** `[V]`：
  - `service/bot_welcome.go` 及单测将「消除此 @ 消息提醒」改为「消除新人提醒」；VPS 仅改 `~/paddock/.env` 为 `PADDOCK_IMAGE=paddock-api:2.0.0-botmsg1`（`docker-compose.vps.yml` 零漂移，部署前已备份 `~/paddock/backups/pre-botmsg1-20261222232732.dump` `2.7M`），容器二进制串校验 `BIN_VERIFIED_OK`，`/v1/health`、`/api/status`、`/v1/leaderboard/points` 均返回 `200 OK`。
- **NPatch 875 启动竞态修复与 `Ala Mobile Pro 8.1.0 Fix 6.apk` 打包验收** `[V]`：
  - `references/NPatch` 修改 `XposedLogPrinter.java`（`FLUSHER_ALLOWED` 门闩）与 `LSPApplication.java`（`SigBypass.doSigBypass()` 后调 `allowFlusherStart()`），重编 `jar-v1.1.0-875-release.jar` 并直签输出 `安装包/游戏/Ala Mobile Pro 8.1.0 Fix 6.apk`（已同步顶层 `安装包/Ala Mobile Pro 8.1.0 Fix 6.apk` 并移除顶层 Fix 5；`783M`，SHA-256 `fc53cf6f7939eb4400139a9833a49d46faf97bb02b92b207385ac042a944b1ce`，签名证书 SHA-256 `b3720382...3a57`）。
  - `MEIZU_20`（`192.168.50.142:5555`）双装后 4 轮连续冷启压测全部 `0` 崩溃，首启缓存重建 `28s`、后续热缓存 `8s`/`8s`/`7s`，`race_length` 注入 `options=9` 与 `npatch/log/20261223.log` 落盘均实证命中。
- **经验固化已提交推送（`9251516`）** `[V]`：更新项目记忆 `livery-anagraphic-and-stock-mode.md`、`npatch-workflow-and-signing.md`（同步 `MEMORY.md`），更新 `docs/TECHNICAL_ANALYSIS.md` §6.5/附录 I·J、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §18、新建 `docs/notes/RACE_LENGTH_ONE_LAP.md`，同步 `docs/README.md` 与 `CLAUDE.md`。
- **继承状态** `[?]`: 线上 `v1.0.6`（`106300`）已对外发布；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 尚未装 Fix 6。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
go test -v ./service -run 'TestFormatWelcomeMessage|TestFormatLiveryAuditDigest' (ala-mobile-paddock) -> exit 0 (PASS, 0.010s)
./gradlew :app:testDebugUnitTest -> exit 0 (PASS)
./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 3m 41s, 0 new lint errors)
curl -sf https://paddock.takotsubo.cloud/{v1/health,api/status,v1/leaderboard/points} -> 200 OK; container strings BIN_VERIFIED_OK
Ala Mobile Pro 8.1.0 Fix 6.apk 离线核验 -> config.json(useManager=false,builtinExternalModule=true,VERSION_CODE=875,sigBypassLevel=3), Deflate 仅 4×*.dat+config.json+loader.bin, loader.bin 命中 allowFlusherStart
MEIZU_20 4 轮冷启压测 (Pro 8.1.0 Fix 6 + Tool 1.0.7 Alpha 1):
  ActivationCard state=Adapted(versionName=8.1.0 Fix 6); ForceUpdateGate pass
  Boot #1 (含 :npatch_splash 重建): 28s, crashes=0, splash_alive=none
  Boot #2/#3/#4: 8s / 8s / 7s, crashes=0, splash_alive=none
  logs hit: livery hooks installed (live=1,accel=1,gpupool=1,imgdec=1,meta=1), race_length hooks installed (ok=1), injected '1 laps' (options=9), npatch/log/20261223.log (58KB)
```

## 3. 决策与理由
- **双 TMP 控件同步幂等交换 `TMP_Text.fontStyle` 强调位** `[V]`——408B 资产 diff 证实全游戏唯二双 TMP（领奖台 `0x10` / 积分榜 `0x01`）仅 `m_fontStyle` 不同，调 `set_fontStyle` 自动置脏重排且严格幂等（详证见 `docs/TECHNICAL_ANALYSIS.md` §6.5 与 memory `livery-anagraphic-and-stock-mode`）。否决方案：只交换字符串（致 `Zhou`/`GUANYU` 大小写/粗细倒置）。
- **比赛长度 `1 laps` 采用「UI 索引 `0` ↔ 存储哨兵 `8` ↔ 全局投影 `0` + `StandingsLogic.Awake` 改 `lapsCount[0]=1`」且默认启用无模块开关** `[V]`——用户定案模块侧默认 Hook、不增模块 UI 开关；该映射保老存档 `0..7` 零漂移并安全复用 3 圈油量/胎耗/策略（详证见 `docs/notes/RACE_LENGTH_ONE_LAP.md`）。否决方案：直接向全部 31 处调用方返回 `8`（越界崩溃 + 0 油量）。
- **以 `FLUSHER_ALLOWED` 门闩把 `NPatch-LogFlusher` 启动延后至 `SigBypass.doSigBypass()` 之后并打包 `8.1.0 Fix 6`** `[V]`——不丢启动早期日志且根治与 `HookInline(__openat)` 并发的 `SIGILL`（详证见 `docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §18 与 memory `npatch-workflow-and-signing`）。否决方案：关掉 `outputLog`（丢失启动诊断日志）。
- **前序已拍板决策** `[?]`（继承）：涂装四态默认「不修改」与「原厂默认」存档隔离 + 1950–2026 现实涂装纯 ASCII 严格两段姓名与官方色（见 memory `livery-anagraphic-and-stock-mode`）；本地图 `.aloc` + `slot_blob_is_readable()` 防白模；禁用 `LocalDisplayCutoutFixEnabled` + 多窗 `cornerClipRadius=0.dp`；`App.syncMailboxAsync` 按需补写信箱；审核历史不可变事件表 + `retained_keys`；EdgeOne L1 热盘保活；暂停菜单三钩与 `AUDIO_SOURCE_SET_VOLUME`=`0x3313DB4`；`ForceUpdateGate` 本地三关秒放行；`PADDOCK_VERSION_CODE=200151` 解耦赛季；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（3 条）** `[V]`：
  1. 在双 TMP 姓名控件（领奖台 `DriverFaceCustomizationManager`、积分榜 `StandingUIEntry`）仅交换 `firstName`/`lastName` 字符串而不交换 `TMP_Text.fontStyle` → 大写/粗体强调位错留在名上（渲染为 `Zhou` / `GUANYU`）。不要再试。
  2. 让 `GlobalVariables.GetRaceLengthSetting()` 直接对全部 31 处调用方返回新索引 `8` → `StandingsLogic.Awake`（`lapsCount[8]`）与 `prerunHandler.setCorrectLabel`（`lapsLabels[8]`）数组越界抛 `IndexOutOfRangeException`，`ComputeFuelToLoad` 落空算得 `0` 油量。不要再试。
  3. 在 `SigBypass.doSigBypass()` 完成 `libc.__openat` inline hook 之前启动 `NPatch-LogFlusher` 后台写盘线程 → 多线程并发踩中 `__openat` 入口指令覆写窗口触发 `SIGILL (ILL_ILLOPC)` 于 `libc.so (__openat+12)`。不要再试。
- **前序已否决（车手名/涂装四态/本地 `.jpg` 白模/miuix 小窗/跨包信箱/审核历史/EdgeOne/官网文档/发布/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `LIVERY_DESIGN.md` §4、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：只交换 `ChangeCar`/`RefreshCarName` 不 hook `ShowTheDriversInSelection`（选车手显示 `Guanyu`） / 注入含变音符号非 ASCII 或超过两段带 `Jr.`/`Sr.` 的车手名 / 在 `Android/media/<game_pkg>/liveries/local/` 落 `.jpg`/`.png` 且 `proxy_get_livery` 不查可读性 / Kotlin KDoc 内写字面 `/*` / 沿用 `LocalDisplayCutoutFixEnabled = true` 与无条件 `rememberNavSystemCornerRadius()` / 删 `App.onServiceBind` 后指望 `ConfigProvider` 必达 / 拿可变状态表 `livery_submissions` 充当审核历史且无引用保护删 staging 图 / 常态保活仅覆盖 6 个 L2 锚点 / Canary 对有 `Age` 真 L1 HIT 单次 `600ms` 就全库抢救 / 文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`——本次 4/4 冷启压测未触发 `SIGILL`，若后续大盘出现非 `NPatch-LogFlusher` 线程在 `libc.__openat` 报 `SIGILL`，须同样延后至 `SigBypass.doSigBypass()` 之后启动。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承，`.github/workflows/sync-lsposed-mirror.yml` 仍在仓库）——1.0.6 起已切为零清单直载（无 `META-INF/xposed/`），待决定是否下线该 workflow。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt` (L522)、`LiveryUploadScreen.kt` (L583)、`LeaderboardScreen.kt` (L211) 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 6` 与当前模块强配套（`SUPPORTED_COEX_FIX = 6`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261223002250-handoff.md`、`.handoffs/20261222230551-handoff.md`、`.handoffs/20261222204631-handoff.md`。

## 6. 下一步（有序）
1. 跟进用户将 `安装包/Ala Mobile Pro 8.1.0 Fix 6.apk` 与最新 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` 发至内测群后的实机反馈（含 Android 17 用户 OnePlus PKG110 本地涂装复测、`Fix 6` 冷启零闪退表现，以及 `paddock-api:2.0.0-botmsg1` 满 24h 运行情况）。
2. 待用户决定是否同步装机至平板 `OPD2413` 验收、是否停用 `.github/workflows/sync-lsposed-mirror.yml`、是否收紧后端 `feedback-author` 并部署、是否改造其余 3 页顶栏透出、以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6+（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 6` + 最新模块同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
