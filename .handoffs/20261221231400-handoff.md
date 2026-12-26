# HANDOFF — 读全文再开始干活

生成时间: 2026-12-21T15:34:00+08:00 · Git HEAD: `d871db4`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `d871db4` (2026-12-21T15:34:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `d871db4`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `90372b7`（已提交推送，工作区 clean）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-docs2`（`/v1/health` 正常，回滚点 `paddock-api:2.0.0-liveries31`）`[V]`
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: 计时赛跑出新最快圈后直接点暂停菜单「返回主菜单」核对本地 `TimeAttackRecords` 写入；平板 `OPD2413` 同步装 `1.0.6` 验收；低内存（6–8 GB）/Android ≤10/12 机型实测；群内发版后用户反馈；Xiaomi `M2105K81AC` 升新包复核；线上 `core-canary-get` 与 R2 `GetObject`
- 先读: `CLAUDE.md`（按索引）、`README.md`、`RELEASE_NOTES.md`、`docs/notes/PAUSE_MENU_AND_MUSIC_FIX.md`、`docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
完成 `Ala Mobile Tool v1.0.6` 正式版全链路发布（README 更新、RELEASE_NOTES、正式版群公告、装机录素材、GitHub Release 与成品回拉），并顺手上线官网文档图片 `50svh` 高度约束与点击查看大图功能。本会话目标已全部达成。

## 2. 已验证状态 — 工作实际停在哪
- **`Ala Mobile Tool v1.0.6` 正式版已发布并推送** `[V]`:
  - 发布提交 `69a37d6`（`chore(release): v1.0.6`）+ Tag `v1.0.6`：同步 [app/build.gradle.kts](file:///home/takotsubo/projects/ala-mobile-tool/app/build.gradle.kts)（`versionCode = 106300` / `versionName = "1.0.6"`）、[README.md](file:///home/takotsubo/projects/ala-mobile-tool/README.md)（1.0.6 现状重写）、[RELEASE_NOTES.md](file:///home/takotsubo/projects/ala-mobile-tool/RELEASE_NOTES.md)（含配套游戏 `Ala Mobile Pro 8.1.0 Fix 5` 完整更新）。
  - GitHub Actions CI Run `50749804661` 全绿（`build` `8m15s` + `sync-lsposed / sync` `13s`）；源 Release `https://github.com/TakotsuboChen/ala-mobile-tool/releases/tag/v1.0.6` 核验 `isPrerelease: false`、资产 `Ala.Mobile.Tool.v1.0.6.apk`（`5,053,526` B）、正文为手工 `RELEASE_NOTES.md`。
  - 镜像仓库 `Xposed-Modules-Repo/tools.alamobile.mod`：`README.md` 已同步为 `1.0.6`，Release `106300-1.0.6` 已同步 APK 与正文但处于 `isDraft: true`（零清单直载无 `META-INF/xposed/` 清单致平台侧留草稿）。
  - 成品已从 GitHub Release 拉取覆盖至 `安装包/Ala Mobile Tool 1.0.6.apk`（SHA-256 `7de83d7cd0933e3f2e6504962c11fe1c86eda79977efe07f4803af59343dae47`，`versionCode=106300`，`CN=AlaMobileTool`，`xposed`/`npatch` zip 条目 `0`），与 `安装包/Ala Mobile Pro 8.1.0 Fix 5.apk`（`783M`）成对就位。
  - `MEIZU_20`（`192.168.50.142:5555`）已安装 `1.0.6`（`106300`，`lastUpdateTime=2026-12-21 14:51:54`）。
  - 正式版群公告草稿落盘于 `docs/RELEASE_ANNOUNCEMENT.md`（已于 `d871db4` 加入 `.gitignore`，不进仓库）。
- **姊妹仓 `../ala-mobile-paddock` 官网文档图片体验修复已提交并上线** `[V]`:
  - 提交推送 `90372b7`（`feat(docs): 限制文档图片最大高度为 50svh 并支持点击查看大图与滑动退出`）：新增 `doc-image-lightbox.tsx`（点击打开，再次点击/跟手滑动/滚轮/Esc 退出），更新 `docs-prose.css`（`max-height: 50vh; max-height: 50svh;`）、`markdown-renderer.tsx`（`React.memo` 隔离正文 + 容器事件委托 + 无 `loading='lazy'`）与 `markdown-wysiwyg-editor.tsx`（点击大图不阻断节点选中）。
  - 已部署 VPS `paddock-api:2.0.0-docs2`（`~/paddock/.env` 已切换，compose 未动），线上 `/v1/health` 返回 `{"status":"ok","version":"2.0.0"}`，用户实测滑动流畅通过。
- **双端共享记忆固化** `[V]`: 新增全局记忆 `web-mobile-scroll-svh-not-dvh.md`（移动端文档流图片用 `svh` 禁 `dvh`/盲加 `lazy`）；更新项目记忆 `qq-group-announcement-style.md`（正式版公告与 Release Notes 须写清游戏端更新 + `docs/RELEASE_ANNOUNCEMENT.md` 规约）。
- **继承状态** `[?]`: 本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ala-mobile-tool
./gradlew :app:assembleRelease --no-daemon  -> exit 0 (2m 56s, lintVitalRelease 0 errors/warnings)
./gradlew :app:testDebugUnitTest :app:lint --no-daemon -> exit 0 (2m 42s, 0 errors, baseline filtered)
GitHub Actions Run 50749804661 -> success (build 8m15s + sync-lsposed 13s)
gh release download v1.0.6 -> aapt2 106300/1.0.6 | apksigner CN=AlaMobileTool | xposed/npatch entries: 0

# ala-mobile-paddock
cd web && bun run typecheck && bun run lint && bun run build && cd .. && go vet ./... -> exit 0 (oxlint 0 errors/warnings, rsbuild 4.14s)
VPS deploy paddock-api:2.0.0-docs2 -> /v1/health {"status":"ok","version":"2.0.0"}
```

## 3. 决策与理由
- **文档正文图片高度约束使用 `50svh` + 移除 `loading='lazy'` + `React.memo` 外层事件委托** `[V]`——见全局记忆 `web-mobile-scroll-svh-not-dvh`，彻底根治移动端 18 图文档滚动时工具栏伸缩引发的数百像素跳动与延迟缩减高度。
- **正式版 `RELEASE_NOTES.md` 与 `docs/RELEASE_ANNOUNCEMENT.md` 同步涵盖配套游戏 `Ala Mobile Pro 8.1.0 Fix 5` 更新** `[V]`——见项目记忆 `qq-group-announcement-style` §7，正式版从 `1.0.5` 升至 `1.0.6` 属于双包更新，玩家需清楚游戏本体（8.1.0 正式版/免管理器/离线全量 DLC/冷启提速）的变动。
- **前序已拍板决策** `[?]`（继承）：暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定真 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行与后台异步更新检查；`8.1.0 Fix 5`（`200155`）维持 `PADDOCK_VERSION_CODE = 200151`；自定义涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 零卡顿开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（2 条）** `[V]`：① 官网文档正文图片使用 `max-height: 50dvh` + `loading="lazy"` + `ReactMarkdown` 内联 `components.img`（`quickstart` 18 张竖图在手机滚动时随地址栏伸缩集体跳高、滑到才加载撑开，根本无法阅读和编辑，已改 `50svh` + 去 `lazy` + `React.memo` 解决）；② 正式版 `RELEASE_NOTES.md` 与群公告初稿只写模块侧改动、遗漏配套游戏 `Ala Mobile Pro 8.1.0 Fix 5` 更新项（被用户纠正，已补齐并固化记忆）。不要再试。
- **前序已否决（暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[V]`——1.0.6 已切为零清单直载（APK 无 `META-INF/xposed/`），Xposed 模块仓库平台校验未自动公开；后续如不再需要该镜像可决定是否下线 `.github/workflows/sync-lsposed-mirror.yml`。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，切年代淘汰旧年代，但在低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261221153300-handoff.md`、`.handoffs/20261221143000-handoff.md`、`.handoffs/20261221132711-handoff.md`。

## 6. 下一步（有序）
1. 跟进 `v1.0.6` 正式版发布后的群内用户反馈与线上 `paddock-app-1`（`paddock-api:2.0.0-docs2`）指标/R2 `GetObject`。
2. 待用户拍板决定：是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml` 镜像同步；是否将 `1.0.6` + `8.1.0 Fix 5` 同步安装至平板 `OPD2413` 验收；是否收紧后端 `feedback-author` 并重部署；是否改造其余 3 页顶栏透出；以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6` 同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
