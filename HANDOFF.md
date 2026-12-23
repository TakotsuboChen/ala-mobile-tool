# HANDOFF — 读全文再开始干活

生成时间: 2026-12-23T12:29:00+08:00 · Git HEAD: `a6b520b`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `a6b520b` (2026-12-23T12:29:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `a6b520b`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `a20fa26`（工作区 clean `[V]`）；线上 VPS `paddock-api:2.0.0-moddiff1` 已上线并验证 `200 OK` `[V]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（含 Fix 6 启动竞态修复，**严禁 push**）`[?]`（继承）；`references/miuix` @ `v0.9.5-rc06-30-g35646348` `[V]`、`references/KernelSU` @ `v3.3.2-8-gaa2bf79f` `[V]`
- 待重探的 `[?]`: 低内存（6–8 GB RAM，`<9 GiB` 单年代路径）与老系统（Android ≤10/12）在 Grand Festival 与连续重开下的稳定性；`NPatch-Sweep`（`LSPApplication.java:482`）在大盘设备是否偶发 `libc.__openat` 竞态；Android 17 用户（OnePlus PKG110）复测本地图片涂装与老 `.jpg` 迁移；`paddock-api:2.0.0-moddiff1` 满 24h 运行与 EdgeOne 回落率；OPPO/ColorOS 远端用户反馈；计时赛新最快圈经暂停「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + 最新 Tool）验收；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`docs/notes/LIVERY_FAST_LOAD.md`、`native/src/livery_hook.c`、`app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryModerationScreen.kt`、`app/src/main/kotlin/tools/alamobile/mod/livery/LiveryModels.kt`

## 1. 当前目标
完成「涂装市场车手全线改用 Last Name 短名（24 位东亚汉字车手保留全名）」「审核预览全元素变动对齐与简洁展示口径」「根治 Grand Festival 连续重开白模/车队变色」「消除 Grand Festival 进赛道加载比普通模式慢的差距」的双端实现、构建、部署、装机与真机验收。本会话全部目标已达成并经 `MEIZU_20` 实机验收通过。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 实际工作已提交推送（`24c6ed4` + `b152b15`）** `[V]`（版本号维持 `1.0.7 Alpha 1` / `107110` 未动）：
  - **涂装市场车手短名与头盔互换**（`24c6ed4`）：`LiveryConstants.driverShortName` 提取姓氏（含介词回溯如 `德·拉·罗萨`），24 位无间隔号东亚汉字名（`周冠宇`、`角田裕毅` 等）保留全名；覆盖市场详情、审核预览、上传预览、涂装编辑及车手下拉（同车队撞姓回退全名），并同步收尾工作区既有的头盔槽位互换 UI/客户端改动。
  - **审核预览全元素变动对齐**（`24c6ed4`）：被移除槽位标题回退通用槽位名（如「二号车手头盔」），长按对比经 `compareDriverName` 临时切回原车手标题；下方变动仅写简洁 `旧 → 新` / `旧 → 已移除`（禁冒号前缀、新增不写 `无 →`）；材质变动完全走图片胶囊（替换且改材质右上角显示 `替换+改材质 | 长按进行对比`，禁图片框下方画材质文字行）；车队标题显示最新态并在涂装车队修改/整队移除时显示蓝色副标题 `旧 → 新` / `旧 → 已移除`；顶部概要卡支持虚构标题变动与简介新增/修改/清空。
  - **Grand Festival 重开白模变色修复 + 双年代加载加速**（`b152b15`）：`livery_hook.c` 扩 `GPU_POOL_SLOTS` `64→128`、`TEX_CORNER_CACHE_SLOTS` `96→192`、`DECODE_QUEUE_SLOTS` `96→128`；`tex_corner_entry_t.non_readable`（随 `Object.Destroy` 失效）配合 `proxy_tex2d_apply_2` 拦截全部自建不可读纹理，根治未入池纹理在 `AssignCorrectMaterials`（`0x1aaade4`）调 `Texture2D.Apply(true, true)` 抛 `UnityException` 炸穿材质与车队颜色循环；修 `gpu_pool_store` 入池后再设 `DontUnloadUnusedAsset`、`EventSystem.Update` 兜底复位异常残留标志、`era=1` 预热按 `11` 支车队补齐凯迪拉克；`≥9 GiB` 物理内存启用双年代常驻并在主年代预热后节流预热第二年代；`lap_hook.c` 传 `GlobalVariables.isGrandFestival` 至 `livery_notify_race_scene_loading(is_gf)`，加载期 3 核临时提至 `nice(0)` 并行预解缺失年代。
  - **构建与装机验收**：Release 构建 + Lint 全绿，顶层 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` 已同步（SHA-256 `b8e4c25f6f2c0a9341cc8c0dc65c6709f14dd2c560070bf3edbdf3fa681f7210`）并装机至 `MEIZU_20`（`lastUpdateTime=2026-12-23 12:25:16`），用户实机验收全部通过。
- **`../ala-mobile-paddock` 实际工作已提交推送并上线（`3b03c84` + `a20fa26`）** `[V]`：
  - 提交草稿头盔互换接口（`3b03c84`）与 `constant.DriverShortName`、`SlotDisplayLabel`、`old_title`/`title_changed`/`description_changed` 及已通过历史删除槽优先读 `deleted_slot_snapshots` + 通用 `slot_label`（`a20fa26`）。
  - VPS 仅改 `~/paddock/.env` 为 `PADDOCK_IMAGE=paddock-api:2.0.0-moddiff1`（`docker-compose.vps.yml` 零漂移，部署前已备份 `~/paddock/backups/pre-moddiff1-20261223114804.dump` `2.7M`），容器二进制校验 `BIN_VERIFIED_OK`，`/v1/health`、`/api/status`、`/v1/leaderboard/points` 均 `200 OK`。
- **经验固化已提交推送（`a6b520b`）** `[V]`：更新项目记忆 `livery-fast-load-gpu-pool.md`、新增 `livery-mod-preview-and-short-name.md`（同步 `MEMORY.md`），更新 `docs/notes/LIVERY_FAST_LOAD.md`、`docs/README.md` 与 `CLAUDE.md`。
- **继承状态** `[?]`: 线上 `v1.0.6`（`106300`）已对外发布；`Ala Mobile Pro 8.1.0 Fix 6.apk` 已就绪；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 尚未装 Fix 6 与最新 Tool。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
go test -v ./constant/... ./controller -run 'TestBuildModMergedSlots|TestDriverShortName|TestMobileLiverySwap' && go build ./... (ala-mobile-paddock) -> exit 0 (PASS, 0.007s)
./gradlew :app:testDebugUnitTest :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (PASS, 0 lint errors)
最终热态编译 (native 修改后): ./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 6s, 0 lint errors)
APK 产物实证: DEX 命中 '替换+改材质'/' → 已移除'/'原标题：' 且清除 '车手：'/'材质：'/'涂装车队：'/'无 → '；libala-core.so 命中 'dual_era=%d'/'pre-warming secondary era='
VPS 部署验活: paddock-app-1 (paddock-api:2.0.0-moddiff1) BIN_VERIFIED_OK; /v1/health /api/status /v1/leaderboard/points -> 200 OK
MEIZU_20 实机验收: Ala Mobile Tool 1.0.7 Alpha 1 (107110, 2026-12-23 12:25:16) 涂装短名 / 审核预览 / Grand Festival 重开不白模不变色 / Grand Festival 进赛道速度 均确认通过
```

## 3. 决策与理由
- **涂装市场车手短名与审核预览展示口径定案** `[V]`——详见 memory `livery-mod-preview-and-short-name`：欧美取姓（介词回溯）、24 位东亚汉字名留全名；审核预览移除回退通用标题、纯写 `旧 → 新` 禁冒号前缀、新增不写 `无 →`、材质走胶囊（`替换+改材质`）禁文字行。否决方案：加 `车手：`/`材质：`/`涂装车队：` 前缀、在图片框下方画材质文字行、将涂装车队变动合并进主标题一行。
- **128 槽双年代自适应 GPU 池 + `non_readable` 全量 `Apply` 防护 + Grand Festival `nice(0)` 并行预解** `[V]`——详见 `docs/notes/LIVERY_FAST_LOAD.md` 与 memory `livery-fast-load-gpu-pool`：≥9 GiB RAM 设备双年代常驻令 Grand Festival 与普通模式同速，`<9 GiB` 低内存机维持单年代 392 MB 护内存并靠 `Awake` `nice(0)` 双年代并发预解提速。否决方案：全机型强开双年代常驻（低内存 LMK 风险）；仅扩大池不拦截非池 `non_readable` 纹理 `Apply`（溢出仍可炸穿 `AssignCorrectMaterials`）。
- **前序已拍板决策** `[?]`（继承）：双 TMP 幂等交换 `TMP_Text.fontStyle` 强调位；比赛长度 `1 laps` 默认 hook（UI 0 ↔ 存盘哨兵 8 ↔ 全局 0 + `lapsCount[0]=1`）；`FLUSHER_ALLOWED` 门闩根治 `NPatch-LogFlusher` 启动 `SIGILL`（`8.1.0 Fix 6`）；涂装四态默认「不修改」与「原厂默认」存档隔离；本地图 `.aloc` + `slot_blob_is_readable()`；审核历史不可变事件表 + `retained_keys`；EdgeOne L1 热盘保活；`PADDOCK_VERSION_CODE=200151` 解耦赛季；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（4 条）** `[V]`：
  1. 审核预览对被移除槽位沿用 `slot?.driverName ?: del?.driverName.orEmpty()` 作为标题 → 2026 美国大奖赛特殊涂装二号槽位已移除却仍标题显示「皮亚斯特里头盔」。不要再试。
  2. 审核预览在变动副标题加 `车手：`/`材质：`/`涂装车队：` 冒号前缀、在图片框下方画材质变动文字行、或给新增槽位写 `无 → …` → 重复冗余、被用户直接否决（材质走图片内胶囊 + 长按对比）。不要再试。
  3. 仅设 `GPU_POOL_SLOTS=64` 且 `proxy_tex2d_apply_2` 只拦截 `gpu_pool_contains(self)` → 两年代 84 槽在 Grand Festival 重开时溢出，未入池 `make_non_readable=true` 纹理放行进 `Texture2D.Apply(true, true)`（`0x1aaade4`）抛 `UnityException` 炸断 `AssignCorrectMaterials` 致车队颜色与大片车贴变白且 `g_in_assign_materials` 永久卡死。不要再试。
  4. 主菜单切年代无条件驱逐另一年代 GPU 池 + `livery_notify_race_scene_loading` 只预解单年代 → Grand Festival 首次进场 23 张另年代纹理在主线程单核硬解，平白多耗 ~4.8s。不要再试。
- **前序已否决（双 TMP/比赛长度/NPatch Fix 6/车手名/涂装四态/本地 `.jpg`/miuix 小窗/跨包信箱/审核历史/EdgeOne/文档/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `LIVERY_DESIGN.md` §4、`LIVERY_FAST_LOAD.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：双 TMP 只换文案不换 `TMP_Text.fontStyle` / `GetRaceLengthSetting` 直接对全部调用方返回 `8` / `SigBypass.doSigBypass` 前启动 `NPatch-LogFlusher` / 只换 `ChangeCar`/`RefreshCarName` 不 hook `ShowTheDriversInSelection` / 注入非 ASCII 或超两段车手名 / `liveries/local/` 落 `.jpg`/`.png` 且不查可读性 / Kotlin KDoc 写字面 `/*` / 沿用 `LocalDisplayCutoutFixEnabled=true` / 删 `App.onServiceBind` 后指望 `ConfigProvider` 必达 / 可变状态表充当审核历史 / Canary 对有 `Age` 真 HIT 单次 `600ms` 全库抢救 / 文档图用 `50dvh` + `loading="lazy"` / 用 `TweenVolume.set_volume` 静音 `AudioSource` / 冷启阻塞等 `api.github.com` / `fps_unlock` 早期调 `apply_target_fps()` / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / `unity.splash-enable=false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`MEMORY.md` 索引已达 `160 行 / 23.1 KB`，接近 200 行 / 25 KB 加载上限** `[V]`——后续会话宜适时合并/归档过时历史条目，防止尾部记忆被截断不加载。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）——若大盘出现非 `NPatch-LogFlusher` 线程在 `libc.__openat` 报 `SIGILL`，须同样延后。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承）——待决定是否下线 `.github/workflows/sync-lsposed-mirror.yml`。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **低内存（6–8 GB RAM，`<9 GiB` 维持单年代 392 MB 路径）与 Android ≤10/12 机型尚未跨机型实测** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 6` 与当前模块强配套（`SUPPORTED_COEX_FIX = 6`）；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261223122848-handoff.md`、`.handoffs/20261223002250-handoff.md`、`.handoffs/20261222230551-handoff.md`。

## 6. 下一步（有序）
1. 跟进用户将 `安装包/Ala Mobile Pro 8.1.0 Fix 6.apk` 与最新 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` 发至内测群后的实机反馈（含 Grand Festival 跨机型表现、Android 17 OnePlus PKG110 本地涂装复测、`Fix 6` 冷启零闪退以及 `paddock-api:2.0.0-moddiff1` 满 24h 运行情况）。
2. 待用户决定是否同步装机至平板 `OPD2413` 验收、是否停用 `.github/workflows/sync-lsposed-mirror.yml`、是否收紧后端 `feedback-author` 并部署、是否改造其余 3 页顶栏透出、以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6+（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 6` + 最新模块同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
