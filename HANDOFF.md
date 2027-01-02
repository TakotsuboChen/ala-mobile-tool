# HANDOFF — 读全文再开始干活

生成时间: 2027-01-03T00:18:00+08:00 · Git HEAD: `3040e60`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `3040e60`（当前版本号 `1.0.8 Alpha 3` / `108130`，最近正式版 Tag `v1.0.7-Fix-3` @ `a4949a5`，2027-01-03T00:18:00+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `3040e60`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `9cecb68` `[V]`，**工作区干净**，与 `origin/main` 同步；VPS（`8.134.50.222:4142`）线上运行 `paddock-api:2.0.0-dual-track3` `[V]`（迁移 `0036` 已生效，部署前备份 `~/paddock/backups/paddock_20270102_234905_pre_dual_track3.dump`）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`
- 待重探的 `[?]`: 内测群发布 `1.0.8 Alpha 3`（公告见已忽略文件 `docs/BETA_ANNOUNCEMENT.md`）后收集华为无陀螺仪机型（`CTR-AL00` / `GFY-AL00` 升级 8.1.1+Alpha 3）重力感应与 `GyroProbe:` 隐藏 UI 复测、小米平板 5 Pro（`elish`）热路径优化后弯道与长距离刷圈帧率/主线程 CPU 复测、双轨积分/独立零辅助与车型筛选赛道榜/Bot 四类播报与新人提醒 3 次踢出回复实测；`MEIZU_20` 8.1.1 计时赛实机复测；8.1.1 离线 DLC 与其余赛道「显示赛道边界」抽测；远端 `vivo V2312A`/`V1981A`、`UpdateDownloader`、`trial-cdn1`/`cdn-smooth1` 日志；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘；上游 `7723mod/NPatch#179`；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/design/PADDOCK_PLAN.md`、`native/src/settings_defaults_hook.c`

## 1. 当前目标
修复内测反馈的全部 6 项问题（零辅助播报去重、新人提醒剩余次数 +1/踢出回复/普通消息提示、小米平板 5 Pro 弯道刷圈跳帧热路径优化、涂装审核已通过全新上传误标「更新请求」、无硬件陀螺仪手机无法使用重力感应转向且隐藏设置 UI），模块升版至 `1.0.8 Alpha 3`（`108130`），完成双端测试、VPS 部署、`MEIZU_20` 装机与内测公告更新。全部目标已完成。

## 2. 已验证状态 — 工作实际停在哪
- **双仓工作切片与固化切片均已提交并推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20270103001741-handoff.md` 与 `HANDOFF.md`）** `[V]`：
  - 姊妹仓工作切片 `9cecb68`：`fix(bot): 去除零辅助播报重复表述并修正新人提醒剩余次数、普通消息提示与踢出后回复`（`migrations/0036_bot_zero_template_and_welcome_remaining.sql`、`service/bot_core.go`、`service/bot_welcome.go`、`service/qq_bot.go`、`service/telegram_bot.go`、`service/bot_welcome_audit_test.go`、`controller/integration_sql_test.go`）
  - 本仓工作切片 `0cccbb3`：`fix: 修复无陀螺仪重力感应、涂装更新请求误标并优化踏板/日志热路径（升版 1.0.8 Alpha 3）`（`app/build.gradle.kts`、`OffsetTable.kt`、`NativeBridge.kt`、`AlaMobileModule.kt`、`settings_defaults_hook.h/.c`、`ala_core.c`、`PedalOverlayView.kt`、`SlipFeedbackView.kt`、`Logger.kt`、`pedal_hook.c`、`native_log.c`、`livery_hook.c`、`LiveryModerationScreen.kt`）
  - 本仓固化切片 `3040e60`：`docs: 固化无陀螺仪重力感应闭环、踏板日志热路径优化与审核更新请求判据（1.0.8 Alpha 3）`（`CLAUDE.md`、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/README.md`）
- **服务端测试、VPS 部署与线上核验全绿** `[V]`：
  - `go test -p 1 -count=1 ./service/... ./model/... ./common/...` + 临时 Postgres 真库 `TestDualTrackZeroAssistScoringAndRecordsPostgres`、`TestNewMemberWelcomeThreeStrikesPostgres` 全绿（含迁移 `0036`）；
  - VPS 已切换 `PADDOCK_IMAGE=paddock-api:2.0.0-dual-track3`，迁移 `0036` 生效：线上两条零辅助播报模板无损去重为 `刷新了…零辅助最快圈速！获得金标认证！`，11 位未回应新人的 `remaining` 均 `+1` 至 `3`，`/v1/health` 与 `/v1/leaderboard/points` 返回 HTTP 200。
- **安卓构建、产物实证、同步安装包、装机与内测公告全绿** `[V]`：
  - `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（8m 13s，exit 0，0 新增 Lint 错误）；DEX / `libala-core.so` 实证含 `1.0.8 Alpha 3`、`GyroProbe:`、`SaveLoadManager.loadPlayerSettings`、`controlAdjustHandler.Start`、`controlAdjustHandler.AndroidUsesGyro`、`hidden androidGyroOption UI`、`blocked AndroidUsesGyro(true)`、`get_supportsGyroscope`、`ala-input`/`ala-nlog`/`ala-livery-dec`，且已移除 `MOVE idx=` / `TCdiag: spd=` / `ABSdiag: spd=` 高频刷屏；
  - 顶层 `安装包/` 已清理旧 Alpha 2 并同步为 `安装包/Ala Mobile Tool 1.0.8 Alpha 3.apk`（5.1 MB，SHA-256 `f7fe1771cbef4abd...`），覆盖安装至 `MEIZU_20`（`192.168.50.142:5555`，`Success`，`versionCode=108130`）；`docs/BETA_ANNOUNCEMENT.md` 已更新为 `2027/1/3` 8 行纯文本增量公告。
- **复盘固化结果** `[V]`：更新项目记忆 `new-install-settings-defaults` 与 `livery-review-history-immutable-events`（`MEMORY.md` 148 行 / 22.9 KB），同步 `CLAUDE.md`、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/README.md`。

### 测试/build 输出（本次交接前完整运行，含退出码）
```
# ../ala-mobile-paddock:
go test -p 1 -count=1 ./service/... ./model/... ./common/... (exit 0)
TEST_DATABASE_URL=... go test -p 1 -count=1 -v -run "TestDualTrackZeroAssistScoringAndRecordsPostgres|TestNewMemberWelcomeThreeStrikesPostgres|TestRecordBroadcastsPostgres" ./controller/... (exit 0, 1.82s)
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, 8m 13s)
BUILD SUCCESSFUL in 8m 13s (87 actionable tasks: 29 executed, 58 up-to-date)
Lint found 57 warnings, 5 hints (2 errors & 14 warnings in baseline; 0 new errors)
APK: 安装包/Ala Mobile Tool 1.0.8 Alpha 3.apk (sha256=f7fe1771cbef4abd...)
adb -s 192.168.50.142:5555 install --no-streaming -r ... -> Success (2.436s)
```

## 3. 决策与理由
- **无硬件陀螺仪设备彻底隐藏设置 UI + 仅新装/Tilt 强制重力感应** `[V]`——见 memory `new-install-settings-defaults` 与 `docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`；双源判定 `SensorManager(TYPE_GYROSCOPE && TYPE_GRAVITY)` + `SystemInfo.supportsGyroscope`，hook `SaveLoadManager.loadPlayerSettings`（覆盖冷启动与设置页双入口且绝不改 `_gameControlLayout`）+ `controlAdjustHandler.Start/AndroidUsesGyro` 彻底隐藏 `androidGyroOption(+0x120)`。
- **涂装审核「更新请求」唯一判据改为 `actionType != "create_pack"`** `[V]`——见 memory `livery-review-history-immutable-events`；审批后后端回填 `target_pack_id`，判 `!targetPackId.isNullOrBlank()` 会把全部已上架全新上传误标为更新请求。
- **踏板/滑移/日志热路径减负与关闭生产标定刷屏** `[V]`——`elish` 日志实证弯道踏板 `MOVE` 与 `lamobileFormula` CPU 强相关（`r = 0.786`）且高频探针 4 分钟洗空 2MB 日志环；改为手势级缓存 `getLocationOnScreen`、像素量化去重+按需 `saveLayer`、整数 alpha 判重、批量落盘+8KB 流式截断、关闭 `SLIPprobe`/`TCdiag`/`ABSdiag` 0.5s 刷屏并命名原生后台线程。
- **Bot 零辅助播报去重与新人提醒 3 次闭环** `[V]`——零辅助播报改为 `刷新了…零辅助最快圈速！获得金标认证！`；新人入群剩余 `3` 次，普通消息前缀 `您尚未对新人提醒作出回应，请注意剩余次数。`，第 3 次未回应先踢出再引用最后一条消息回复 `累计 3 次未回应，已踢出群聊`。
- **前序已拍板决策（继承，详证见 `.handoffs/20270103001741-handoff.md`）** `[?]`：v42 有辅助+零辅助双轨计分与三行筛选排行榜；无马达设备 `HapticMixer.NoOp`；`next_lap_hook.c` `>0.8f` + `2000ms` 限流；`aa_hook.c` 非 TAA 跳过 120Hz `Beautify` 扫描；`overlay_via_sceneRT`；8.1.1 原生线性踏板/TC/ABS 透传；赛道边界 PhysX 静态蓝带；`DirectTAA v1r2`；`Lv0 --injectdex` 直签；`ResilientHttp`；`GameMirror`。

## 4. 失败的尝试 — 不要再试
- **新安装无条件写 `sV._androidUsesGiro = 1` 或仅 hook `GlobalVariables.retrievePlayerSettings()` 做自愈** → 华为 `CTR-AL00`/`GFY-AL00` 等无硬件陀螺仪手机永久读死寂 `Input.gyro.gravity` 且设置页隐藏复选框无法关闭；冷启动 `MenuUIAnimator.Awake` 直调 `SaveLoadManager.loadPlayerSettings()` 不走 `retrievePlayerSettings()`，仅 hook 后者首局仍不自愈 `[X]`——已改为双源硬件检测 + hook `SaveLoadManager.loadPlayerSettings` + `controlAdjustHandler.Start/AndroidUsesGyro`。不要再试。
- **审核列表/详情用 `!targetPackId.isNullOrBlank()` 判「更新请求」** → `create_pack` 审批通过后后端回填 `target_pack_id`，导致全部 81 条已上架全新上传误显为「更新请求」 `[X]`——已统一改判 `actionType != "create_pack"`。不要再试。
- **在生产构建常开 30Hz `pedal MOVE`、`0.5s` `SLIPprobe`/`TCdiag`/`ABSdiag` 并在 `PedalOverlayView` 每帧调 `getLocationOnScreen` + 无条件 `saveLayer`** → `elish` 弯道主线程 `lamobileFormula` 升至 4–8%（单核 33–66%），2MB 日志环每 4 分钟被刷空并频繁触发 FUSE 截断重写 `[X]`——已全面收口。不要再试。
- **前序死路（继承，详证见 `.handoffs/20270103001741-handoff.md`）** `[?]`：零辅助/单车型赛道榜点行仅按总 `best_laps` 匹配 `best=1`；无马达设备降级 `Fallback(hfc)` 致 100Hz Binder IPC 拉满 71%；`next_lap_hook.c` `>0.0f` 无节流刷爆日志；`standaloneTAA` 解绑车手叠加相机（`e63835f`）；`0.02` 容差外法向/`3cm` 焊接/`IRDSWPManager`/`Skidmarks`/`3.5cm` 悬浮蓝带；串行直连排第一/HEAD 测速/裸 404 判无更新；把「临时试用」写成「试穿」；涂装热路径 `stat()`/`open()`；`glslc -O`/`CullDistance`/`OpSwitch`/`OpIsNan`/`beautify` `CopyTexture`；审核试用全走 VPS；仅 hook `DebugLogHandler`；单传 `-l 0` 不传 `--injectdex`。不要再试。

## 5. 已知坑
- **无线调试环境注意** `[V]`：`MEIZU_20` 本会话实测 `192.168.50.142:5555`（同网段另有他机，所有 adb 命令必带 `-s <serial>` 且核对 `model:MEIZU_20`）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话已复核确认）。
- **Kotlin 2.5 编译警告（不影响运行与 Lint）** `[V]`：`NativeBridge.kt:1031` `Unused return value of 'runCatching'`。
- **前序未解决坑（继承）** `[?]`：原版伊莫拉（`level5`）三重官方建模缺陷；存量 `1.0.7 Fix 1` 待 `1.0.8` 正式版自然拉起；清数据后密文已丢索引犹存记录不可恢复与 `reconcileMissingBlobs` 异常细分；`LiveryModerationScreen.kt`（L523/L1818）与 `LeaderboardScreen.kt`（L211，本会话已复核确认 `[V]`）外层 `innerPadding.calculateTopPadding()`；镜像仓 `106300-1.0.6` 旧版仍为 `Draft`；`200%` + 开特效 + `DirectTAA v1` 跌至 `6.5–9.4 FPS`。

## 6. 下一步（有序）
1. 将顶层 `安装包/Ala Mobile Tool 1.0.8 Alpha 3.apk` 与 `docs/BETA_ANNOUNCEMENT.md` 公告发到内测群，重点收集三组实测反馈：① 华为无陀螺仪手机（`CTR-AL00` / `GFY-AL00` 同步升至 8.1.1 + Alpha 3）直接进赛道重力感应转向是否生效及设置中「使用陀螺仪」是否已隐藏；② 小米平板 5 Pro（`elish`）热路径优化后弯道/长距离刷圈跳帧与新日志中 `lamobileFormula` / `ala-input` / `ala-nlog` 占用；③ 群内 Bot 零辅助播报去重与新人提醒（初始 3 次、普通消息前缀、第 3 次踢出后回复）以及审核列表「全新上传」标签。
2. 收集 `MEIZU_20` 实跑 `8.1.1` 计时赛反馈（原生线性踏板 `dual`、原生 TC/ABS 开关及双轨实跑触发），并按需跟进 §5 已知坑与其余遗留回归项。

## 7. 留给用户的开放问题
- 内测群升级 `1.0.8 Alpha 3` 后，小米平板 5 Pro 弯道刷圈跳帧、华为无陀螺仪机型重力感应转向与新 Bot 播报/新人提醒是否均达到预期？
