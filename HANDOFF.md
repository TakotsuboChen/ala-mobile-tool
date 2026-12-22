# HANDOFF — 读全文再开始干活

生成时间: 2026-12-22T23:05:51+08:00 · Git HEAD: `00d7139`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `00d7139` (2026-12-22T23:05:51+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `00d7139`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `e8d3039`（工作区 clean，本次零改动免部署）`[V]`；线上 VPS `paddock-api:2.0.0-revhist1` 继承自上轮巡检 `[?]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（`691a3b8b`，14 处本地未提交定制改动，**严禁 push**）、`references/miuix` @ `v0.9.5-rc06-30-g35646348`、`references/KernelSU` @ `v3.3.2-8-gaa2bf79f` `[?]`（继承）
- 待重探的 `[?]`: Android 17 反馈用户（OnePlus PKG110 / ColorOS V17.0.0）安装新 `1.0.7 Alpha 1` 复测本地图片涂装与老 `.jpg` 自动迁移；观察 `paddock-api:2.0.0-revhist1` 满 24h 日间放量期 EdgeOne 日志与新打回记录审核历史预览图验收；OPPO/ColorOS 远端用户在后续版本或重登后的实际反馈；计时赛新最快圈经暂停菜单「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装机验收；低内存（6–8 GB）/ Android ≤10/12 机型实测；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/livery/LiveryStore.kt`、`app/src/main/kotlin/tools/alamobile/mod/livery/LiveryHistoryCatalog.kt`、`native/src/livery_hook.c`、`docs/design/LIVERY_DESIGN.md`、`docs/TECHNICAL_ANALYSIS.md` §6

## 1. 当前目标
完成「涂装编辑默认『不修改』与『原厂默认』分离」及「1950–2026 现实涂装自动应用车队/车手英文名、按赛季具体引擎型号、国籍与 F1 官方主副色（含存量市场包免重下回填、纯 ASCII 与严格两段车手姓名、Zhou Guanyu `ZHO`/`Zhou`/`Zhou Guanyu` 特例）」并完成单测、release 构建、lint、产物实证、顶层安装包同步与 `MEIZU_20` 实机验收。本会话目标已全部达成并通过实机验收。

## 2. 已验证状态 — 工作实际停在哪
- **涂装四态编辑与现实涂装元数据/官方色自动注入已提交推送（工作 `63a5eac` / 固化 `00d7139`）** `[V]`:
  - **四态下拉顺序与存档隔离**（版本号维持 `1.0.7 Alpha 1` / `107110` 未动）：`LiveryEditScreen.kt` 改为 `选择本地图片` → `（本地）文件名`（如有）→ `不修改（保留你原本在游戏内自行配置的涂装）`（框外仅显示「不修改」，默认态）→ `原厂默认`（`isStockOverride = true` / `mode: "stock"`）→ 已下载市场涂装；`LiveryDownloadsScreen.kt` 删除确认文案同步改为「恢复为不修改」。Native 侧 `slot_mode_t`（`NONE=0`/`CUSTOM=1`/`FORCE_STOCK=2`）与 `entry.active` 解耦，`FORCE_STOCK` 令 `CustomizedLiveries.GetLivery` 返回 `"std"`、PlayerPrefs 返回 `0`/默认、并在 `AnagraphicCustomizationManager.GetResolvedTeam` 从 `GameDatabase.Instance.GetTeamById` 还原原厂文字/引擎/国籍，绝不触碰 `CustomDatabase` / `GetTeamCustomization`（切回「不修改」即时无损复原游戏内置编辑器配置）。
  - **1950–2026 完整历史元数据与官方色**：新增 `app/src/main/assets/f1_history_meta.json`（`91,280 B`，187 车队 / 863 车手 / 1950–2026 按赛季具体引擎型号 / 266 ISO2 国旗 / FastF1+历史官方主副色；100% 纯可打印 ASCII `0x20..0x7E`；863 车手严格两段 `FirstName LastName`，去 `Jr.`/`Sr.`，多词以连字符连接）与单测 `LiveryHistoryMetaTest.kt`。
  - **Native 9 处 8.1.0 Release (`200155`) 新 hook + 存量免重下补全**：`OffsetTable.kt` / `NativeBridge.kt` / `ala_core.c` / `livery_hook.c` 接入 `GetResolvedTeam`、`SetTeamColors`、`CheckCustomTeamColors`、`ShowTheDriversInSelection`（把 `Zhou Guanyu` 按钮从 `"Guanyu"` 映回 `"Zhou"`）及 5 处全名上下文（`ChangeCar`/`RefreshCarName`/`NameDisplayer.ShowNameNow`/`retrieveCarAndDriverName`/`InitializeDriver`/`FaceEditorSuitLoader.Start`），并在 `refresh_live_scene_liveries_on_unity_main()` 同步调 `CarsMenuHandler.RefreshCarName()` 即时刷新车库文字/国旗；`MAILBOX_ACTIVE_SCHEMA_VERSION = 4` + `App.syncMailboxAsync` 本地回填与无配额静默 `fetchPackDetail` 使存量市场下载自动生效。
- **构建、单测、Lint、产物实证与 `MEIZU_20` 实机验收全绿** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk` 与 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` SHA-256 一致（`e5cbd9f4c63011ff0748529ba272c7976e3bbe603206358f29ec1b92537fd6ab`），DEX 与 `libala-core.so`、`assets/f1_history_meta.json` 均实证命中。
  - `MEIZU_20`（`192.168.50.142:5555`）装机成功（`0.264s`），经两轮真机反馈修复选车手 `Guanyu→Zhou`、非 ASCII 变音字母与多段姓名后，用户实机确认「OK，没问题」。
- **经验固化** `[V]`: 写入项目共享记忆 `livery-anagraphic-and-stock-mode.md`（同步 `MEMORY.md`），更新 `docs/TECHNICAL_ANALYSIS.md` §6.5–6.6 与附录 I/J、`docs/design/LIVERY_DESIGN.md`、`docs/README.md` 与 `CLAUDE.md`（`00d7139`）。
- **继承状态** `[?]`: 线上 `v1.0.6`（`106300`）已对外发布；`main` 现处于 `1.0.7 Alpha 1`（`107110`，含 `c3f3907` 信箱补写 + `b39fcfa` 魅族横屏小窗修复 + `9103d87` 本地涂装 `.aloc` 防白模修复 + `63a5eac` 四态编辑与现实涂装元数据/官方色）；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:testDebugUnitTest :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 4m 37s, LiveryHistoryMetaTest 全绿, 0 new lint errors)
APK 产物校验 (SHA-256 e5cbd9f4c63011ff0748529ba272c7976e3bbe603206358f29ec1b92537fd6ab):
  assets/f1_history_meta.json -> 187 constructors / 863 drivers, 100% pure ASCII, 100% strict 2-part driver names
  classes*.dex -> hit (不修改（保留你原本在游戏内自行配置的涂装）, f1_history_meta.json, is_stock_override, team_en_name, driver_family_first)
  lib/arm64-v8a/libala-core.so -> hit (livery.GetResolvedTeam, livery.SetTeamColors, livery.NameDisplayerShow, livery.CarsMenuShowDrivers, CarsMenuHandler.RefreshCarName, GameDatabase.GetTeamById)
adb -s 192.168.50.142:5555 install -r --no-streaming app-release.apk -> exit 0 (Success in 0.264s)
MEIZU_20 实机复测 -> 用户确认「OK，没问题」
```

## 3. 决策与理由
- **四态编辑与 `GetResolvedTeam` 存档隔离 + 官方色压过 4px 色标 + 纯 ASCII 严格两段姓名** `[V]`——「原厂默认」经 `"std"` + `GameDatabase.GetTeamById` 强制还原全部材质与文字而不动 `CustomDatabase`，确保切回「不修改」无损恢复；现实涂装按赛季提供具体引擎型号（非仅厂商名），官方主副色在 `SetTeamColors`+`CheckCustomTeamColors` 压过 4px 色标；全量名称纯 ASCII 且车手严格两段以适配 Ala Mobile TMP 字体与 UI 布局；细节见 memory `livery-anagraphic-and-stock-mode`、`docs/design/LIVERY_DESIGN.md` 与 `docs/TECHNICAL_ANALYSIS.md` §6.5–6.6。否决方案：改写 `CustomDatabase`（污染存档致无法恢复「不修改」）、仅厂商名作引擎、保留拉丁变音符号或多段车手名。
- **前序已拍板决策** `[?]`（继承）：本地图统一非媒体扩展名 `.aloc` + `copyLocal` 迁移 + `slot_blob_is_readable()` 防白模（见 memory `livery-dual-path-aliv-and-local`）；全局禁用 `LocalDisplayCutoutFixEnabled` + 多窗 `cornerClipRadius = 0.dp`（见 memory `miuix-095-upgrade-and-nav`）；`App.syncMailboxAsync` 按需原子补写跨包信箱；涂装审核历史不可变事件表 `livery_submission_review_events` + `retained_keys` 保护；EdgeOne 100% L1 热盘保活；官网文档图 `50svh` + 去 `loading="lazy"` + `React.memo`；暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行；`8.1.0 Fix 5` 维持 `PADDOCK_VERSION_CODE = 200151`；涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（3 条）** `[V]`：
  1. 为 `Zhou Guanyu` 仅在 `CarsMenuHandler.ChangeCar` / `RefreshCarName` 用 `_Thread_local` 交换 `firstName`/`lastName` 而不 hook `CarsMenuHandler.ShowTheDriversInSelection`（`0x17C962C`）→ 同一方法把被交换后的 `rdd.lastName`（`"Guanyu"`）传给选车手按钮，导致选车手界面显示 `Guanyu` 而非 `Zhou`。不要再试。
  2. 向 Ala Mobile 注入含变音符号的非 ASCII 拉丁字符（如 `Pérez`、`Hülkenberg`、`Räikkönen`、`Ryō`）→ 游戏内置 TMP 字体图集缺字且渲染适配极差，必须 100% 纯可打印 ASCII（`0x20..0x7E`）。不要再试。
  3. 注入超过两段或带 `Jr.`/`Sr.` 的车手姓名（如 `Carlos Sainz Jr.`、`Nyck De Vries`）→ 与游戏两段 `FirstName LastName` 拆分/显示逻辑不兼容，必须去后缀并用连字符合成为严格两段（`Carlos Sainz`、`Nyck De-Vries`）。不要再试。
- **前序已否决（本地涂装 `.jpg`/`.png` 白模 / miuix 小窗 / 跨包信箱 / 审核历史 / EdgeOne CDN / 官网文档 / 发布 / 暂停菜单 / 音乐 / 门控 / 开屏 / 涂装加速死路，详证见 `LIVERY_DESIGN.md` §4、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：在 `Android/media/<game_pkg>/liveries/local/` 落 `.jpg`/`.png` 且 `proxy_get_livery` 不查可读性（Android 16+/17 `isOwnedPhotosEnabled` 返 `EACCES` 变白模） / Kotlin KDoc 内写字面 `/*`（嵌套注释编译失败） / 沿用 `LocalDisplayCutoutFixEnabled = true` 与无条件 `rememberNavSystemCornerRadius()` / 删 `App.onServiceBind` 后指望 `ConfigProvider` 必达 / 拿可变状态表 `livery_submissions` 充当审核历史且无引用保护删 staging 图 / 常态保活仅覆盖 6 个 L2 锚点 / Canary 对有 `Age` 真 L1 HIT 单次 `600ms` 就全库抢救 / 文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承，`.github/workflows/sync-lsposed-mirror.yml` 仍在仓库）——1.0.6 起已切为零清单直载（无 `META-INF/xposed/`），Xposed 模块仓库校验未自动公开；待决定是否下线该 workflow。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt` (L522)、`LiveryUploadScreen.kt` (L583)、`LeaderboardScreen.kt` (L211) 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6+` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261222230551-handoff.md`、`.handoffs/20261222204631-handoff.md`、`.handoffs/20261222200300-handoff.md`。

## 6. 下一步（有序）
1. 跟进 Android 17 反馈用户（OnePlus PKG110 / ColorOS V17.0.0）安装最新 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` 的本地图片涂装与新四态/元数据复测结果，以及 `paddock-api:2.0.0-revhist1` 满 24h 运行表现（EdgeOne `?proxy=1` 回落率与新打回记录预览图验收）。
2. 待用户决定是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml`、是否同步装机至平板 `OPD2413` 验收、是否收紧后端 `feedback-author` 并部署、是否改造其余 3 页顶栏透出、以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6+（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + 最新模块同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
