# HANDOFF — 读全文再开始干活

生成时间: 2026-12-21T23:14:00+08:00 · Git HEAD: `319e5d2`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `319e5d2` (2026-12-21T23:14:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `319e5d2`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `20794bd`（已提交推送，工作区 clean）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-l1full1`（`/v1/health` 正常，回滚点 `paddock-api:2.0.0-docs2`，部署前库备 `~/paddock/backups/pre-l1full1-20261221224633.dump`）`[V]`
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[V]`；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`（继承）
- 待重探的 `[?]`: 次日复核 `paddock-api:2.0.0-l1full1` 24h `boot-all-full-get`/`vip-batch-full-get`/`all-canary-get` 日志与 `?proxy=1` 回落率；计时赛跑出新最快圈后直接点暂停菜单「返回主菜单」核对本地 `TimeAttackRecords` 写入；平板 `OPD2413` 同步装 `1.0.6` 验收；低内存（6–8 GB）/Android ≤10/12 机型实测；群内发版后用户反馈；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`README.md`、`RELEASE_NOTES.md`、`../ala-mobile-paddock/service/cdn_warmup.go`、`docs/notes/PAUSE_MENU_AND_MUSIC_FIX.md`、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
核查 `Ala Mobile Tool v1.0.6` 正式版上线后涂装市场运行表现，根治 EdgeOne CDN 仅 ~94.5% 承载（5.5% 触发 `?proxy=1` 回落）问题并部署上线实现全网内地单播 VIP 100% L1 热盘覆盖。本会话目标已全部达成。

## 2. 已验证状态 — 工作实际停在哪
- **正式版首日涂装市场运行体检完成（14:30~22:24 CST）** `[V]`:
  - 基础设施全绿：5,188 次涂装路由请求（73 独立 IP）`0` 个 5xx；`paddock-garage-1` 热备池仅占 `360.6 MiB`（远低于 `3 GiB` 上限）；35 套上架涂装（298 个 `.aliv`、`289.84 MiB`）100% `r2` 存储；0 卡死 `publishing`/`pending` 投稿与活跃锁。
  - 业务放量明显：32 名独立用户（34 IP）触发 84 次套装下载（估算 `1,865` 个 `.aliv` / `1,682 MiB`），40 名独立用户浏览 235 组详情；Top 热门为 `2026 常规涂装`（25 人）、`2025 常规涂装`（10 人）。
  - 定位出 5.5% 回落根因：线上原保活只扫 `6` 个核心锚点，漏掉广东电信 `124.72.129.118`、移动 `36.150.72.68` / `111.42.114.71` 等 9~18 个边缘 L1 VIP；冷 L1 报 `EO-Cache-Status: HIT` 但缺失 `Age` 头（实测 `124.72.129.118` 冷 L1 单流仅 `414 KB/s`，6 并发跌破 `70 KB/s` 在 `+5.11s` 集体触发 `LiveryClient` `5s/100KB/s` 断流保护），完整 GET 落盘后现 `Age` 并飙至 `3,398 KB/s`（8.2×）。
- **姊妹仓 `../ala-mobile-paddock` 全网内地单播 VIP 100% L1 热盘保活已提交、部署并实测验收** `[V]`:
  - 提交推送 `20794bd`（`feat(cdn): 全网内地单播 VIP 100% L1 热盘保活与无 Age 冷节点精准抢救`）：改动 [cdn_warmup.go](file:///home/takotsubo/projects/ala-mobile-paddock/service/cdn_warmup.go) 与 [r2_test.go](file:///home/takotsubo/projects/ala-mobile-paddock/service/r2_test.go)，完整策略与实证见项目记忆 `livery-cdn-core-shield-architecture`。
  - 本地构建并部署 `paddock-api:2.0.0-l1full1`（仅改 `~/paddock/.env`，compose 逐字一致）；上线 25 分钟后实测全国 24 个三网 ECS 子网解析出的 **全部 `18/18` 内地单播 VIP 达成 `100.0% L1-HOT`**（全带有效 `Age`、`0.16s~0.53s`、`1,161~3,943 KB/s`，`L1-COLD=0, MISS=0, ERR=0`）；`22:51~23:11` 期间 6 次线上用户套装下载 `.aliv` `?proxy=1` 回落归零（`0` 次）。
- **项目记忆固化** `[V]`: 已更新项目记忆 `livery-cdn-core-shield-architecture.md`（取代 2026-12-20 仅保 6 锚点定案）；本次无新游戏逆向研究，依 `CLAUDE.md` 豁免 `docs/` 更新。
- **继承状态** `[?]`: `v1.0.6`（`106300`）已发布且成品在 `安装包/`，`MEIZU_20` 已装机；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）`[V]`；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ala-mobile-paddock
go vet ./... && go test -v -count=1 -run "Test|Canary|SelectCore|SelectVIP|L1Cold" ./service/... -> exit 0 (PASS, 10.890s)
DOCKER_BUILDKIT=1 docker build -t paddock-api:2.0.0-l1full1 -f Dockerfile . -> exit 0 (20.9s, tarball 18M)
VPS deploy paddock-api:2.0.0-l1full1 -> /v1/health 200 | /api/status 200 | /v1/leaderboard/points 200
Live probe 18 mainland EdgeOne VIPs (untouched 2024 blob) -> total=18 L1-HOT=18 (100.0%), L1-COLD=0, MISS=0, ERR=0
```

## 3. 决策与理由
- **服务端升级为全网内地单播 VIP 100% L1 热盘保活（启动全扫 + 1h 分批 1/4 轮转 4h 全覆盖 + 15m 全网轻探 + 无 `Age` 冷 L1 精准抢救），保留 `?proxy=1` 作为极少数弱网安全网** `[V]`——详见项目记忆 `livery-cdn-core-shield-architecture`。否决方案：强行下线 `?proxy=1`（会导致极少数断网/劣质代理用户下载直接失败）。
- **带有效 `Age` 头的真 L1 `HIT` 不再因单次 `600ms` 抖动触发全库抢救，改为同 VIP ≥2 次 `>=1200ms`（或单次 `>=2400ms`）** `[V]`——消除 `61.170.82.52` 等节点偶发跨省抖动反复浪费 330 MiB 抢救流量的问题。
- **前序已拍板决策** `[?]`（继承）：官网文档图 `50svh` + 去 `loading="lazy"` + `React.memo`；正式版 `RELEASE_NOTES.md` 与群公告同步覆盖游戏端 `8.1.0 Fix 5` 更新；暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行；`8.1.0 Fix 5` 维持 `PADDOCK_VERSION_CODE = 200151`；涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（2 条）** `[V]`：① 常态保活仅覆盖 `6` 个核心 L2 锚点、寄望其余内地边缘 L1 靠共享 L2 秒拉（EdgeOne L1 各自 LRU 淘汰，冷 L1 报 `EO-Cache-Status: HIT` 但缺 `Age`，实测单流仅 `414 KB/s`，6 并发精确在 `+5.1s` 批量触发客户端断流保护回落 `?proxy=1`）；② Canary 对有 `Age` 的真 L1 `HIT` 仅凭单次 `ttfb >= 600ms` 就触发全库抢救（实测 `61.170.82.52` 连续两轮 `644/644 HIT, miss=0` 仍被反复抢救）。不要再试。
- **前序已否决（官网文档/发布/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承）——1.0.6 已切为零清单直载（无 `META-INF/xposed/`），Xposed 模块仓库校验未自动公开；待决定是否下线 `.github/workflows/sync-lsposed-mirror.yml`。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261221231400-handoff.md`、`.handoffs/20261221153300-handoff.md`、`.handoffs/20261221143000-handoff.md`。

## 6. 下一步（有序）
1. 观察 `paddock-api:2.0.0-l1full1` 运行 24h 后的 `boot-all-full-get` / `vip-batch-full-get` / `all-canary-get` 日志与 `?proxy=1` 回落率，并跟进 `v1.0.6` 正式版群内用户反馈。
2. 待用户拍板决定：是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml`；是否将 `1.0.6` + `8.1.0 Fix 5` 同步安装至平板 `OPD2413` 验收；是否收紧后端 `feedback-author` 并重部署；是否改造其余 3 页顶栏透出；以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
