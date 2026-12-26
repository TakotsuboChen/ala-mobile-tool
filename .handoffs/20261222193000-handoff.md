# HANDOFF — 读全文再开始干活

生成时间: 2026-12-22T10:15:00+08:00 · Git HEAD: `bde1624`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `bde1624` (2026-12-22T10:15:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `bde1624`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `e8d3039`（已提交推送，工作区 clean）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-revhist1`（`/v1/health` 200，已应用迁移 `0033_livery_review_history.sql`，回滚点 `paddock-api:2.0.0-l1full1`，部署前库备 `~/paddock/backups/pre-revhist1-20261222100742.dump`）`[V]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（`691a3b8b`，含本地定制改动，**严禁 push**）`[V]`；`references/miuix` @ `v0.9.5-rc06`、`references/KernelSU` @ `v3.3.2` `[?]`（继承）
- 待重探的 `[?]`: 观察 `paddock-api:2.0.0-l1full1`/`2.0.0-revhist1` 满 24h 日间放量期 EdgeOne 日志与 `?proxy=1` 回落率（截至 10:00 的 11h 阶段实测 `0` 次回落 `[V]`）；新打回记录经撤回/重提后的真机审核历史预览图验收；计时赛新最快圈经暂停菜单「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装 `1.0.6` 验收；低内存（6–8 GB）/Android ≤10/12 机型实测；群内发版反馈；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`README.md`、`RELEASE_NOTES.md`、`../ala-mobile-paddock/migrations/0033_livery_review_history.sql`、`../ala-mobile-paddock/service/cdn_warmup.go`、`docs/notes/PAUSE_MENU_AND_MUSIC_FIX.md`、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
根治涂装审核历史中「打回记录在投稿人撤回/修改重提/草稿过期后消失，以及历史预览图被删」问题并部署上线，同时回填历史丢失的打回记录（无需更新已发版 `v1.0.6` App）。本会话目标已全部达成。

## 2. 已验证状态 — 工作实际停在哪
- **涂装审核历史不可变事件表与 staging 预览图保护已修复、提交并部署上线** `[V]`:
  - 根因查明：原 `GET /v1/liveries/mod/submissions?scope=history` 直接查可变表 `livery_submissions`，导致 `rejected_editable`（及原创可重编 `mod_removed`）在投稿人撤回（`withdrawn`）、修改重提（覆写为 `pending`/`approved`）或过期（`draft_expired`）后从审核历史消失；且旧版撤回时直接从 Garage 物理删除了 staging 预览图。
  - 姊妹仓 `../ala-mobile-paddock` 已提交推送 `e8d3039`（`fix(livery): 引入不可变审核历史事件表永久保留打回记录与预览图`）：新增迁移 [0033_livery_review_history.sql](file:///home/takotsubo/projects/ala-mobile-paddock/migrations/0033_livery_review_history.sql)、[livery_review_history_test.go](file:///home/takotsubo/projects/ala-mobile-paddock/controller/livery_review_history_test.go)，改造 `livery_draft_helpers.go`、`mobile_liveries.go`、`livery_feedbacks.go`、`livery_storage.go`，详见项目记忆 `livery-review-history-immutable-events`。
  - 本地构建并部署 `paddock-api:2.0.0-revhist1`（仅改 `~/paddock/.env`，compose diff 逐字一致）；线上迁移成功回填全部 `6` 条历史打回记录（审核历史共 `101` 通过 + `6` 打回 = `107` 条）。
  - 实查 VPS Garage `avatars` 桶 `liveries/staging/`（仅余 16 个文件：草稿 `01a24f15` ×12 + 赞助凭证 ×4）：此前 5 条历史已撤回打回单的旧图已在旧版撤回时物理删除，客观上无法恢复；自 `2.0.0-revhist1` 上线起，新打回记录的预览图与凭证图经 `retained_keys` 保护永久留存。
- **EdgeOne CDN 全网 L1 保活 11h 阶段性验收全绿** `[V]`:
  - `2026-12-21 22:50 ~ 2026-12-22 09:58 CST` 期间 `boot-all-full-get` ×1、`vip-batch-full-get` ×10、`all-canary-get` ×33（覆盖 21–24 个内地 VIP，`failed=0`，自动抢救 `36.249.95.107` 与 `124.72.129.118`），`5xx = 0`，`?proxy=1` 回落 `0` 次。
- **项目记忆固化** `[V]`: 新增项目记忆 `livery-review-history-immutable-events.md`；本次无新游戏逆向研究，依 `CLAUDE.md` 豁免 `docs/` 更新。
- **继承状态** `[?]`: `v1.0.6`（`106300`）已发布且成品在 `安装包/`，`MEIZU_20` 已装机；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）`[V]`；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ala-mobile-paddock (temp Postgres 17 container)
go vet ./... && go test -v -count=1 -p 1 -run "TestLiveryReviewHistorySurvivesWithdrawAndResubmitPostgres|TestLiveryV5...|TestLiveryV4|TestLiveryMarketWorkflow...|TestLiveryR2" ./controller/... -> exit 0 (PASS, 9.590s)
DOCKER_BUILDKIT=1 docker build --network=host -t paddock-api:2.0.0-revhist1 -f Dockerfile . -> exit 0 (10.7s, tarball 18M)
VPS deploy paddock-api:2.0.0-revhist1 -> applied 0033_livery_review_history.sql | /v1/health 200 | /api/status 200 | /v1/leaderboard/points 200
VPS DB check -> livery_submission_review_events = 6 rows backfilled, sub_hist_cnt = 101 (total 107)
```

## 3. 决策与理由
- **用不可变事件表 `livery_submission_review_events` + `retained_keys` GIN 拦截保护承载打回/可重编撤回下架历史，且保持原 API 契约不变（独立事件 `id` + `status="rejected_editable"`）** `[V]`——既永久防止撤回/重提/过期丢记录和裂图，又让已发版 `v1.0.6` App 零更新直接生效，详见项目记忆 `livery-review-history-immutable-events`。否决方案：仅把 `withdrawn` 加进 `scope=history`（仍会被修改重提原地覆盖，且无法区分普通撤回与打回后撤回，也无法保护预览图）。
- **剥离快照中的 `.aliv` 仅保留 `.jpg` 预览图与凭证图** `[V]`——大体积加密包仍可在撤回/替换时正常回收，只留几十 KB 预览/凭证图不浪费 VPS 磁盘。
- **前序已拍板决策** `[?]`（继承）：EdgeOne 全网内地单播 VIP 100% L1 热盘保活 + 无 `Age` 冷 L1 精准抢救（见记忆 `livery-cdn-core-shield-architecture`）；官网文档图 `50svh` + 去 `loading="lazy"` + `React.memo`；暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行；`8.1.0 Fix 5` 维持 `PADDOCK_VERSION_CODE = 200151`；涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（1 条）** `[V]`：直接拿可变状态表 `livery_submissions` 充当审核历史且撤回/重提无引用保护删除 staging 对象 → 投稿人撤回（变 `withdrawn` + 物理删图）、修改重提（覆写原行）、草稿过期（变 `draft_expired`）全部吞掉打回记录并永久销毁旧预览图。不要再试。
- **前序已否决（EdgeOne CDN/官网文档/发布/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：常态保活仅覆盖 6 个核心 L2 锚点 / Canary 对有 `Age` 真 L1 HIT 单次 `600ms` 就触发全库抢救 / 文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承）——1.0.6 已切为零清单直载（无 `META-INF/xposed/`），Xposed 模块仓库校验未自动公开；待决定是否下线 `.github/workflows/sync-lsposed-mirror.yml`。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261222101500-handoff.md`、`.handoffs/20261221231400-handoff.md`、`.handoffs/20261221153300-handoff.md`。

## 6. 下一步（有序）
1. 跟进 `v1.0.6` 正式版群内用户反馈与 `paddock-api:2.0.0-revhist1` 运行表现（含日间放量期 EdgeOne `?proxy=1` 回落率与后续新打回记录的预览图展示）。
2. 待用户拍板决定：是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml`；是否将 `1.0.6` + `8.1.0 Fix 5` 同步安装至平板 `OPD2413` 验收；是否收紧后端 `feedback-author` 并重部署；是否改造其余 3 页顶栏透出；以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
