# HANDOFF — 读全文再开始干活

生成时间: 2026-12-22T19:31:00+08:00 · Git HEAD: `c3f3907`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `c3f3907` (2026-12-22T19:31:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `c3f3907`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `e8d3039`（工作区 clean）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-revhist1`（Up 9h，`/v1/health` 200，`livery_submission_review_events` 6 行，10:00–19:10 CST `?proxy=1` 回落 `0` 次、`5xx=0`）`[V]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（`691a3b8b`，含本地定制改动，**严禁 push**）、`references/miuix` @ `v0.9.5-rc06-30-g35646348`、`references/KernelSU` @ `v3.3.2-8-gaa2bf79f` `[V]`
- 待重探的 `[?]`: 观察 `paddock-api:2.0.0-revhist1` 满 24h 日间放量期 EdgeOne 日志与后续新打回记录的真机审核历史预览图验收；OPPO/ColorOS 远端用户在后续版本或重登后的实际反馈；计时赛新最快圈经暂停菜单「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装机验收；低内存（6–8 GB）/ Android ≤10/12 机型实测；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/App.kt`、`app/src/main/kotlin/tools/alamobile/mod/PaddockClient.kt`、`app/src/main/kotlin/tools/alamobile/mod/config/ModConfig.kt`、`app/src/main/kotlin/tools/alamobile/mod/ConfigActivity.kt`、`../ala-mobile-paddock/migrations/0033_livery_review_history.sql`、`../ala-mobile-paddock/service/cdn_warmup.go`

## 1. 当前目标
定位并根治用户反馈的「更新 `1.0.6` 后模块端已登录，但启动游戏仍提示未登录」回归问题，完成 release 构建、lint、产物同步与 `MEIZU_20` 实机三场景闭环验证（未改版本号）。本会话目标已全部达成。

## 2. 已验证状态 — 工作实际停在哪
- **「已登录但游戏提示未登录」根因定位与代码修复已提交推送（`c3f3907`）** `[V]`:
  - 拉取并分析用户日志（OPPO PEMM20 / ColorOS V13.0.0 / Android 13）：游戏启动时 `ConfigProvider` 被 ColorOS 关联启动（`OplusAppStartupManager`）拦截报 `Unknown authority tools.alamobile.mod.config`，而 `2026-12-02` 单轨化提交 `4469416` 删掉 `App.onServiceBind` 时连带移除了 `PaddockClient.flushAuthToMailbox()` 的唯一调用方（配置亦无冷启补写）。用户重装游戏 `8.1.0 Fix 5` 清空 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/` 信箱与游戏私有 `paddock_gate_token` 缓存后，因模块端已登录未重新点登录/改配置，信箱持续为空 → 误判未登录且配置回落默认。
  - 修复：新增 `App.syncMailboxAsync(context)` 单线程串行入口（在 `App.onCreate()` 与 `ConfigActivity` `ON_RESUME` 且 `allFilesGranted == true` 两处触发），增强 `PaddockClient.flushAuthToMailbox()` 并新增 `ModConfig.flushToMailbox(context)`——按需原子补写缺失或过期的 `paddock_auth.json` / `ala_tool_config.json`（不刷新 `saved_at`，空 token no-op，已一致零写盘/零刷日志）。
- **构建、Lint、产物同步与实机闭环全绿** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk`（`5,053,526 B`，SHA-256 `4884173b…`）已自动同步到 `安装包/Ala Mobile Tool 1.0.6.apk`（SHA-256 一致，未改版本号）。
  - `MEIZU_20`（`192.168.50.142:5555`）装机实测：冷启动删信箱自动补回、热 `ON_RESUME` 删信箱自动补回、不删信箱幂等零写盘三场景全绿，两文件 SHA-256 与删除前逐字节一致（`paddock_auth.json` `60B`、`ala_tool_config.json` `1238B`，`saved_at` 未刷新）。
- **线上 `paddock-api:2.0.0-revhist1` 与 EdgeOne 日间放量期巡检全绿** `[V]`:
  - 截至 `19:10 CST`（叠加昨晚已近 20h）：`/v1/health=200`、`?proxy=1` 回落 `0` 次、`5xx=0`、`[cdn-keepwarm]` 零失败（18:40 自动抢救 `123.125.246.68`，`warmed=16, failed=0`）、`livery_submission_review_events` 仍 6 行。
- **经验固化** `[V]`: 更新项目记忆 `config-flush-on-service-bind.md` 及 `MEMORY.md` 索引；本次无新游戏逆向研究，依 `CLAUDE.md` 豁免 `docs/` 更新。
- **继承状态** `[?]`: `v1.0.6`（`106300`）已对外发布（注：`c3f3907` 尚在 `main` 未另行升版发版）；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）`[V]`；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 3m 10s, 0 new lint errors)
unzip -p app/build/outputs/apk/release/app-release.apk classes*.dex | grep -ac 'flushAuthToMailbox: synced' -> 1
unzip -p app/build/outputs/apk/release/app-release.apk classes*.dex | grep -ac 'flushToMailbox: synced' -> 1
adb -s 192.168.50.142:5555 install -r --no-streaming app-release.apk -> exit 0 (Success in 0.274s)
MEIZU_20 cold+hot ON_RESUME+idempotency mailbox sync test -> exit 0 (SHA-256 940f21f8... & 029fcc0b... exact match, 2 synced pairs + 0 extra on idempotent resume)
```

## 3. 决策与理由
- **用 `App.syncMailboxAsync` 单线程串行入口在 `App.onCreate` + `ConfigActivity ON_RESUME` 按需原子补写 `paddock_auth.json` 与 `ala_tool_config.json`** `[V]`——同时覆盖冷启、首次授完 AFA 返回、游戏重装后热切回三种场景，且保留原 `saved_at`、空 token no-op、一致跳过避免写盘与日志刷屏，详见项目记忆 `config-flush-on-service-bind`。否决方案：仅在 `App.onCreate` 补写（无法覆盖首装刚授完 AFA 返回或模块存活期间重装游戏）；或每次全量覆盖写盘并刷新 `saved_at`（污染新鲜度仲裁且每次 `ON_RESUME` 刷盘）。
- **前序已拍板决策** `[?]`（继承）：涂装审核历史不可变事件表 `livery_submission_review_events` + `retained_keys` GIN 保护（见记忆 `livery-review-history-immutable-events`）；EdgeOne 全网内地单播 VIP 100% L1 热盘保活 + 无 `Age` 冷 L1 精准抢救（见记忆 `livery-cdn-core-shield-architecture`）；官网文档图 `50svh` + 去 `loading="lazy"` + `React.memo`；暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行；`8.1.0 Fix 5` 维持 `PADDOCK_VERSION_CODE = 200151`；涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（1 条）** `[V]`：单轨化删除 `App.onServiceBind` 后把跨包信箱写入仅留在 `saveAuth()` / `ModConfig.write()`，指望 `<queries>` 下 `ConfigProvider` 必达 → ColorOS 13 关联启动管控拦截未存活模块进程的 `ConfigProvider` 报 `Unknown authority`，重装游戏清信箱后已登录用户必被锁未登录。不要再试。
- **前序已否决（审核历史/EdgeOne CDN/官网文档/发布/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：拿可变状态表 `livery_submissions` 充当审核历史且无引用保护删除 staging 图 / 常态保活仅覆盖 6 个核心 L2 锚点 / Canary 对有 `Age` 真 L1 HIT 单次 `600ms` 就触发全库抢救 / 文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承）——1.0.6 已切为零清单直载（无 `META-INF/xposed/`），Xposed 模块仓库校验未自动公开；待决定是否下线 `.github/workflows/sync-lsposed-mirror.yml`。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261222193000-handoff.md`、`.handoffs/20261222101500-handoff.md`、`.handoffs/20261221231400-handoff.md`。

## 6. 下一步（有序）
1. 继续跟进 `v1.0.6` 群内用户反馈与 `paddock-api:2.0.0-revhist1` 满 24h 运行表现（含 EdgeOne `?proxy=1` 回落率与后续新打回记录预览图验收）。
2. 待用户决定是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml`、是否同步装机至平板 `OPD2413` 验收、是否收紧后端 `feedback-author` 并部署、是否改造其余 3 页顶栏透出、以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + 最新模块同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
