# HANDOFF — 读全文再开始干活

生成时间: 2026-12-22T20:47:00+08:00 · Git HEAD: `f46f823`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `f46f823` (2026-12-22T20:47:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `f46f823`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `e8d3039`（工作区 clean）`[V]`；线上 VPS `paddock-api:2.0.0-revhist1` 继承自上轮巡检 `[?]`
- 参考仓: `references/NPatch` 本地 vendored `builtin-alamobile`（`691a3b8b`，14 处本地未提交定制改动，**严禁 push**）、`references/miuix` @ `v0.9.5-rc06-30-g35646348`（clean）、`references/KernelSU` @ `v3.3.2-8-gaa2bf79f`（clean）`[V]`
- 待重探的 `[?]`: Android 17 反馈用户（OnePlus PKG110 / ColorOS V17.0.0）安装新 `1.0.7 Alpha 1` 复测本地图片涂装与老 `.jpg` 自动迁移；观察 `paddock-api:2.0.0-revhist1` 满 24h 日间放量期 EdgeOne 日志与后续新打回记录的真机审核历史预览图验收；OPPO/ColorOS 远端用户在后续版本或重登后的实际反馈；计时赛新最快圈经暂停菜单「返回主菜单」写本地 `TimeAttackRecords`；平板 `OPD2413` 同步装机验收；低内存（6–8 GB）/ Android ≤10/12 机型实测；Xiaomi `M2105K81AC` 升新包复核
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/livery/LiveryStore.kt`、`native/src/livery_hook.c`、`app/src/main/kotlin/tools/alamobile/mod/App.kt`、`../ala-mobile-paddock/controller/livery_feedbacks.go`

## 1. 当前目标
定位并修复用户反馈的本地图片涂装在游戏内变全白模问题，完成 release 构建、lint、产物实证、顶层安装包同步与 `MEIZU_20` 实机装机日志闭环验收。本会话目标已达成，待发新 `1.0.7 Alpha 1` 包给反馈用户（Android 17 / OnePlus PKG110）复测确认。

## 2. 已验证状态 — 工作实际停在哪
- **本地涂装白模根因定位、修复与固化已提交推送（工作 `9103d87` / 固化 `f46f823`）** `[V]`:
  - 根因：从 `MEIZU_20` 拉取反馈用户日志（OnePlus PKG110 / Android 17 API 37 / ColorOS V17.0.0）并核对 AOSP Android 16+ `MediaProvider.java` 证实：`shouldBypassFuseRestrictions()` 新增 `isOwnedPhotosEnabled` 照片隔离，模块进程持 AFA 写入游戏 `/sdcard/Android/media/<game_pkg>/liveries/local/` 的 `.jpg`/`.png` 被判为 `MEDIA_TYPE_IMAGE` 且 `owner_package_name != 游戏包名`，游戏无 `READ_MEDIA_IMAGES` 权限，导致 `fopen()` 被 FUSE 返回 `EACCES`（同目录 `.aliv`/`.json` 为 `MEDIA_TYPE_NONE` 直接放行）；`proxy_get_livery` 未校验可读就返回 `"ala_*_custom"`，致 `loadSetLivery` 回落空纹理并呈现全白模 / 抛 `SetLivery` 托管异常。
  - 修复（版本号维持 `1.0.7 Alpha 1` / `107110` 未动）：① `LiveryStore.equipLocalSlot()` 改用非媒体后缀 `.aloc`；② `LiveryStore.migrateLegacyLocalExtensions()` 接入 `App.syncMailboxAsync()`，以「先 `copyLocal` 新建 `.aloc` → 写清单广播 → 再清旧 `.png`/`.jpg`」自动迁移存量；③ `native/src/livery_hook.c` `is_safe_local_img_rel()` 放行 `.aloc` 并兼容旧后缀，`fopen` 失败日志补打 `errno`/`strerror(errno)`，并新增 `slot_blob_is_readable()`（GPU 池命中零开销直过，否则 `open(O_RDONLY)` 实测可读，3s 限频日志）接入 `proxy_get_livery` / `match_player_prefs_slot` / `is_driver_helmet_custom` 防白模兜底。
- **构建、Lint、产物实证与 `MEIZU_20` 实机验收全绿** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk`（`4.9M`，SHA-256 `d2115e12…`，DEX 与 `libala-core.so` 均实证命中 `.aloc` / `migrateLegacyLocalExtensions` / `unreadable (%s, errno=%d` / `open blob failed`）已同步至 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk`（SHA-256 一致）。
  - `MEIZU_20`（`192.168.50.142:5555`）装机成功（`0.269s`），用户选本地图实测正常显示；实机核对 `liveries/local/1_10_livery_1797943425591.aloc`（`2.7M`）、游戏日志 `fast-uploaded 2048x2048 id=10 in 125ms`、`live scene refreshed (cls=1 ...)` 零报错。
- **经验固化** `[V]`: 更新项目共享记忆 `livery-dual-path-aliv-and-local.md` 及 `MEMORY.md` 索引，同步 `docs/design/LIVERY_DESIGN.md`、`docs/notes/CROSS_PROCESS_CHANNELS.md`（§10b）与 `CLAUDE.md`（`f46f823`）。
- **继承状态** `[?]`: 线上 `v1.0.6`（`106300`）已对外发布；`main` 现处于 `1.0.7 Alpha 1`（`107110`，含 `c3f3907` 信箱补写 + `b39fcfa` 魅族横屏小窗修复 + `9103d87` 本地涂装 `.aloc` 防白模修复）；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）`[V]`；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 3m 58s, 0 new lint errors)
unzip -p app/build/outputs/apk/release/app-release.apk 'classes*.dex' | strings -> hit (.aloc, % legacy local livery file(s) to .aloc, migrateLegacyLocalExtensions)
unzip -p app/build/outputs/apk/release/app-release.apk 'lib/arm64-v8a/libala-core.so' | strings -> hit (.aloc, slot id=%d unreadable (%s, errno=%d: %s), open blob failed, decode open failed)
adb -s 192.168.50.142:5555 install -r --no-streaming app-release.apk -> exit 0 (Success in 0.269s, 1.0.7 Alpha 1 / 107110)
MEIZU_20 实机复测 -> liveries/local/1_10_livery_1797943425591.aloc (2.7M) + fast-uploaded 2048x2048 id=10 in 125ms + live scene refreshed (cls=1)
```

## 3. 决策与理由
- **本地图统一非媒体扩展名 `.aloc` + `copyLocal` 新建迁移 + 读前 `open(O_RDONLY)` 防白模兜底** `[V]`——`.aloc` 归属 `MEDIA_TYPE_NONE` 直接绕过 Android 16+/17 `MediaProvider` `isOwnedPhotosEnabled` FUSE 拦截且不被相册扫出；`copyLocal` 建新文件再删旧避免 FUSE `rename` 沿用旧 MediaStore 记录；`slot_blob_is_readable()` 确保任何不可读场景退回原厂不白模，详见记忆 `livery-dual-path-aliv-and-local` 与 `docs/notes/CROSS_PROCESS_CHANNELS.md` §10b。否决方案：给游戏加 `READ_MEDIA_IMAGES` 权限（需重打包共存包且触发敏感照片权限弹窗）、仅靠 `.nomedia`（AOSP `isOwnedPhotosEnabled` 仍可能按后缀校验且不解决已入库旧记录）。
- **前序已拍板决策** `[?]`（继承）：全局禁用 `LocalDisplayCutoutFixEnabled provides false` + 多窗 `NavDisplayEffects.cornerClipRadius = 0.dp`（见记忆 `miuix-095-upgrade-and-nav`）；`App.syncMailboxAsync` 按需原子补写跨包信箱（见记忆 `config-flush-on-service-bind`）；涂装审核历史不可变事件表 `livery_submission_review_events` + `retained_keys` GIN 保护（见记忆 `livery-review-history-immutable-events`）；EdgeOne 全网内地单播 VIP 100% L1 热盘保活 + 无 `Age` 冷 L1 精准抢救；官网文档图 `50svh` + 去 `loading="lazy"` + `React.memo`；暂停菜单三钩协同与 `AUDIO_SOURCE_SET_VOLUME` 绑定 `0x3313DB4`；`ForceUpdateGate` 本地三关+登录态秒放行；`8.1.0 Fix 5` 维持 `PADDOCK_VERSION_CODE = 200151`；涂装开屏 3 低优核预解码 + 常驻 GPU 池；离线全量 DLC + 硬件 `SurfaceView` 开屏转场；`miuix 0.9.5-rc06` + 标准 `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮实证已否决（1 条）** `[V]`：在跨包信箱 `/sdcard/Android/media/<game_pkg>/liveries/local/` 下以 `.jpg`/`.png` 媒体后缀落盘本地涂装，且 `proxy_get_livery` 未校验可读性就返回 `"ala_*_custom"` → Android 16+/17 `MediaProvider` `isOwnedPhotosEnabled` 拦截跨包创建的媒体后缀返回 `EACCES`，导致游戏 `fopen` 失败、材质贴图为空变全白模并抛 `customLiverySetter.SetLivery` 异常；此外 Kotlin KDoc 内写字面 `/*`（如 `liveries/local/*.png`）会打开嵌套块注释致编译失败。不要再试。
- **前序已否决（miuix 小窗/跨包信箱/审核历史/EdgeOne CDN/官网文档/发布/暂停菜单/音乐/门控/开屏/涂装加速死路，详证见 `PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4、`LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：沿用 `MiuixTheme` 默认 `LocalDisplayCutoutFixEnabled = true` 与无条件 `rememberNavSystemCornerRadius()`（Flyme 横屏小窗右偏 +42 dp） / 单轨化删 `App.onServiceBind` 后指望 `ConfigProvider` 必达（ColorOS 13 报 `Unknown authority`） / 拿可变状态表 `livery_submissions` 充当审核历史且无引用保护删 staging 图 / 常态保活仅覆盖 6 个 L2 锚点 / Canary 对有 `Age` 真 L1 HIT 单次 `600ms` 就全库抢救 / 文档图用 `50dvh` + `loading="lazy"` + 内联 `components.img` / 正式版公告漏写配套游戏更新 / 仅在 `pauseHandler.Start` 恢复按钮不接管 `odometerHandler.toMainMenu` / 在 `pauseHandler.MainMenu` 过早改 `raceMode` / 用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `AudioSource` / 冷启阻塞等公网 `api.github.com` / `fps_unlock_install_hooks` 早期直接调 `apply_target_fps()` ICall / 不检测 `isIl2CppLoaded` 在 `250ms` 触发开屏兜底 / 漏写 `NPatchSplashActivity` LAUNCHER / 仅传 mip 0 给 `LoadRawTextureData(mip=true)` / 仅做 CPU 解码缓存不做 GPU 池 / 进主界面后 6 高优核无节流泵入 + `volatile` 逐字节清零 / 仅跳 `Prepare()` 留 Unity `VideoPlayer` / 裁短 mp4 至 `1.70s` / 只遮 `1920x768` 双层同步淡黑 / `0ms` 瞬撤视频 / `fullBlackFader` 放 `index 1` / 不等 `150ms` 淡出黑幕 / 给 `AudioTrack` 塞 `120ms` 静音前导 / 把 `unity.splash-enable` 设为 `false` / 给单 daemon Gradle 加 `--max-workers=2`。不要再试。
- **更早期失败尝试** `[?]`（继承）：商量多状态 UI 用开放式清单或多选双 `(Recommended)` / 非原创单一贡献者并入 `useFeedbackAndRuling` / `git push` 遇 `cannot lock ref` 盲目 force push / 补回 `navigation3-ui` / 移植 iOS 液态玻璃 `FloatingBottomBar` / `miuix-nav` 基接口漏 `@Serializable` / `LiveryMarketTab` 外层加顶部 padding / 盲删公告 Fix / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板。不要再试。

## 5. 已知坑
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`（`isDraft: true`）** `[?]`（继承，`.github/workflows/sync-lsposed-mirror.yml` 仍在仓库）——1.0.6 起已切为零清单直载（无 `META-INF/xposed/`），Xposed 模块仓库校验未自动公开；待决定是否下线该 workflow。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`。
- **`LiveryModerationScreen.kt` (L522)、`LiveryUploadScreen.kt` (L583)、`LeaderboardScreen.kt` (L211) 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）。
- **自定义涂装常驻 GPU 池单年代显存约 `392 MB`，低内存（6–8 GB）设备上尚未跨机型实测** `[?]`（继承）。
- **其余继承注意项** `[?]`: `IntroVideoOverlay` 视图 Z 序须经 `findInsertIndexBelowOverlays(root)`；首次刷完新 Fix 包冷启触发 `:npatch_splash` 缓存重建勿打断；`8.1.0 Fix 5` 与 `1.0.6+` 强配套（`SUPPORTED_COEX_FIX = 5`）；Android 12 及以下实色回退与 Android 10 及以下无 `AImageDecoder` 回落未真机实测；Xiaomi `M2105K81AC` 未升新包复核；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`。
- **归档参考**: `.handoffs/20261222204631-handoff.md`、`.handoffs/20261222200300-handoff.md`、`.handoffs/20261222193000-handoff.md`。

## 6. 下一步（有序）
1. 跟进 Android 17 反馈用户（OnePlus PKG110 / ColorOS V17.0.0）安装最新 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk` 的本地图片涂装复测结果，以及 `paddock-api:2.0.0-revhist1` 满 24h 运行表现（EdgeOne `?proxy=1` 回落率与新打回记录预览图验收）。
2. 待用户决定是否停用/清理 `.github/workflows/sync-lsposed-mirror.yml`、是否同步装机至平板 `OPD2413` 验收、是否收紧后端 `feedback-author` 并部署、是否改造其余 3 页顶栏透出、以及推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- `Xposed-Modules-Repo/tools.alamobile.mod` 镜像已不再兼容零清单直载的 1.0.6+（Release 留在 Draft），后续是否下线 `sync-lsposed-mirror.yml`？
- 是否将 `Ala Mobile Pro 8.1.0 Fix 5` + 最新模块同步安装至平板 `OPD2413` 验收？
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
