# HANDOFF — 读全文再开始干活

生成时间: 2027-01-02T21:46:00+08:00 · Git HEAD: `f49a870`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `f49a870`（当前版本号 `1.0.8 Alpha 2` / `108120`，最近正式版 Tag `v1.0.7-Fix-3` @ `a4949a5`，2027-01-02T21:46:00+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `f49a870`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `4bf57c7` `[V]`，**工作区干净**，与 `origin/main` 同步；VPS（`8.134.50.222:4142`）线上运行 `paddock-api:2.0.0-dual-track2` `[V]`（迁移 `0034`/`0035` 已生效，部署前备份 `~/paddock/backups/paddock_20270102_205652_pre_dual_track.dump`）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`（含内置定制本地修改）
- 待重探的 `[?]`: 内测群发布 `1.0.8 Alpha 2`（公告见已忽略文件 `docs/BETA_ANNOUNCEMENT.md`）后收集双轨积分、独立零辅助/车型筛选赛道榜、8 档 Toast、Bot 四类破纪录播报及小米平板 5 Pro（`elish`）复测日志；`MEIZU_20` 计时赛实机验证 8.1.1 原生线性踏板/TC/ABS 围场上报与双轨实跑触发；8.1.1 离线 DLC 与其余赛道「显示赛道边界」实机抽测；远端 `vivo V2312A` / `vivo V1981A`、`UpdateDownloader`、`trial-cdn1` / `cdn-smooth1` 夜间窗口日志；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘；上游 `7723mod/NPatch#179`；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/design/PADDOCK_PLAN.md`、`../ala-mobile-paddock/model/score.go`、`app/src/main/kotlin/tools/alamobile/mod/ui/screen/paddock/LeaderboardScreen.kt`

## 1. 当前目标
将围场计时赛积分与榜单升级为「有辅助 + 零辅助双轨」体系（含补差上限 150、独立零辅助/车型筛选赛道榜、8 档 Toast、4 类 Bot 播报、车手主页 4 组纪录统计及《围场指南》v6），模块升版至 `1.0.8 Alpha 2`（`108120`），完成双端真库/Release 构建验证、VPS 线上部署、`MEIZU_20` 装机与内测公告更新。全部目标已完成。

## 2. 已验证状态 — 工作实际停在哪
- **双仓工作切片与固化切片均已提交并推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20270102214524-handoff.md` 与 `HANDOFF.md`）** `[V]`：
  - 姊妹仓工作切片 `4bf57c7`：`feat(paddock): 实现有辅助与零辅助双轨积分、独立零辅助/车型赛道榜与四事件破纪录播报`（迁移 `0034`/`0035`、`model/score.go`、`controller/mobile_laps.go`、`controller/admin_paddock.go`、`service/bot_core.go`、`web/.../bot-rules.tsx`、`controller/integration_sql_test.go`）
  - 本仓工作切片 `219cb23`：`feat(paddock): 适配双轨计时赛积分与零辅助/车型筛选排行榜并升版至 1.0.8 Alpha 2`（`app/build.gradle.kts`、`PaddockClient.kt`、`PaddockGuide.kt`、`LeaderboardScreen.kt`、`LeaderboardViewModel.kt`、`DriverScreen.kt`）
  - 本仓固化切片 `f49a870`：`docs: 固化双轨计时赛积分与零辅助/车型筛选契约（1.0.8 Alpha 2）`（`CLAUDE.md`、`docs/design/PADDOCK_PLAN.md`、`docs/README.md`）
- **后端测试、VPS 部署与线上接口验收全绿** `[V]`：
  - 临时 Postgres 真库全量 `go test -p 1 -count=1 ./...`（58s，exit 0）及增补 `car_era` 后的 `TestDualTrackZeroAssistScoringAndRecordsPostgres`（2.4s，exit 0）全过；`web` 前端 `bun run build`（5.65s，exit 0）；
  - VPS 已切换 `PADDOCK_IMAGE=paddock-api:2.0.0-dual-track2`，迁移 `0034` 回填 `best_zero_laps=494`、`records(alltime=20, version=61, zero_alltime=20, zero_version=56)`、`configs.bot_message_rules` 7 条（无损追加 2 条零辅助规则），迁移 `0035` 建索引；线上实测 `/v1/health`、`/v1/leaderboard/points`、`/v1/leaderboard/track/1?assist=zero`、`?car_era=1`/`0`、`?car_era=1&assist=zero`、`/v1/driver/{uid}` 均返回预期数据。
- **安卓构建、产物实证、同步安装包、装机与内测公告全绿** `[V]`：
  - `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（热态 7m 8s，exit 0，0 新增 Lint 错误）；DEX 实证含 `1.0.8 Alpha 2 (108120)`、`&car_era=`、`&assist=zero`、`zero_alltime_server`、`zero_record_count`；
  - 顶层 `安装包/` 已清理旧 Alpha 1 并同步为 `安装包/Ala Mobile Tool 1.0.8 Alpha 2.apk`（5.1 MB，SHA-256 `9df71fab80902c5e...`），覆盖安装至 `MEIZU_20`（`192.168.50.142:5555`，0.281s `Success`）；`docs/BETA_ANNOUNCEMENT.md` 已更新为 8 行纯文本增量公告（仅模块更新）。
- **复盘固化结果** `[V]`：更新项目记忆 `paddock-leaderboard-phase1` 与 `lap-detail-via-driver-endpoint`（`MEMORY.md` 148 行 / 23.0 KB），同步 `CLAUDE.md`、`docs/design/PADDOCK_PLAN.md`、`docs/README.md`。

### 测试/build 输出（本次交接前完整运行，含退出码）
```
# ../ala-mobile-paddock: TEST_DATABASE_URL=... go test -p 1 -count=1 ./... (exit 0, 58s) + TestDualTrackZeroAssistScoringAndRecordsPostgres (exit 0, 2.40s)
# ../ala-mobile-paddock/web: bun run build (exit 0, 5.65s)
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, warm 7m 8s)
BUILD SUCCESSFUL in 7m 8s (87 actionable tasks: 41 executed, 46 up-to-date)
Lint found 57 warnings, 5 hints (2 errors & 14 warnings in baseline; 0 new errors)
APK: 安装包/Ala Mobile Tool 1.0.8 Alpha 2.apk (sha256=9df71fab80902c5e...)
adb -s 192.168.50.142:5555 install --no-streaming -r ... -> Success (0.281s)
```

## 3. 决策与理由
- **有辅助 + 零辅助双轨计分、金标、纪录与播报定案（v42）** `[V]`——见 memory `paddock-leaderboard-phase1` 与 `docs/design/PADDOCK_PLAN.md`；主最快圈非零辅助时按独立零辅助榜排名补齐 `50 - bonus_pct`（总上限 150），积分榜金标分子按该格有零辅助成绩即计入；同圈破总榜纪录仅发原金标播报，仅破零辅助才发 `record_zero_alltime`/`record_zero_version`；车手主页成绩卡拆为 4 组独立展示零辅助最快圈数量/排名；《围场指南》升至 `v6` 重弹。
- **排行榜筛选卡三行排布与纯筛选 `car_era`** `[V]`——第 1 行「榜单类型 | 版本」、第 2 行（仅赛道榜）「车型（全部/主动空力/地面效应，默认全部）| 辅助（全部/零辅助）」、第 3 行（仅赛道榜）「赛道」；线上 `8.0.6`/`8.0.4` 有 4,369 条 `car_era IS NULL` 早期记录，保留「全部」且默认「全部」确保不丢历史成绩且与总积分排名一致，`car_era` 不参与积分计算。
- **赛道榜点行详情与双轨/车型同源** `[V]`——见 memory `lap-detail-via-driver-endpoint`；`VisibleBoard` 扩为 5 元快照透传 `assist=zero` 与 `car_era`，服务端 `/v1/driver` 对应匹配 `best_zero_laps` 或该车型最快非屏蔽圈。
- **前序已拍板决策（继承，详证见 `.handoffs/20270102214524-handoff.md`）** `[?]`：无马达设备分流 `HapticMixer.NoOp`；`next_lap_hook.c` `>0.8f` + `2000ms` 限流；`aa_hook.c` 非 TAA 跳过 120Hz `Beautify` 扫描；`overlay_via_sceneRT`；8.1.1 原生线性踏板/TC/ABS 透传；赛道边界 PhysX 静态蓝带；`DirectTAA v1r2`；`Lv0 --injectdex` 直签；`ResilientHttp`；`GameMirror`。

## 4. 失败的尝试 — 不要再试
- **零辅助或单车型赛道榜点行继续仅按总 `best_laps` 匹配 `best=1`** → 当该车手总最快圈是有辅助或另一车型时，弹窗查空或查错圈 `[X]`——已改为 `assist=zero&best=1` 匹配 `best_zero_laps`、带 `car_era` 过滤 `NOT AutoHidden` 按 `lap_ms ASC, zero_assist DESC` 命中。不要再试。
- **将 `vibrator.hasVibrator() == false` 与缺 `VIBRATE` 权限合并降级至 `HapticMixer.Fallback (hfc)`** → 无马达平板 100Hz 主线程 Binder IPC 拉满单核 71% 跳帧 `[X]`（继承）。不要再试。
- **`next_lap_hook.c` 以 `track_percentage > 0.0f` 拦截且无节流打 `LOGI`** → 120Hz 刷屏 1,930 行冲爆 2MB native 日志 `[X]`（继承）。不要再试。
- **在 `standaloneTAA` 下解绑车手叠加相机直绘 Backbuffer（`e63835f`）或不回写 `hist_write -> superResRT`** → 选车手界面卡帧或车手消失 `[X]`（继承）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261230234823-handoff.md`）** `[?]`：`0.02` 容差外法向/`3cm` 焊接/`IRDSWPManager`/`Skidmarks`/`3.5cm` 悬浮蓝带；串行直连排第一/HEAD 测速/裸 404 判无更新；把「临时试用」写成「试穿」；涂装热路径 `stat()`/`open()`；`glslc -O`/`CullDistance`/`OpSwitch`/`OpIsNan`/`beautify` `CopyTexture`；审核试用全走 VPS；仅 hook `DebugLogHandler`；单传 `-l 0` 不传 `--injectdex`。不要再试。

## 5. 已知坑
- **无线调试环境注意** `[V]`：`MEIZU_20` 本会话实测 DHCP IP 已回到 `192.168.50.142:5555`（同网段另有他机，所有 adb 命令必带 `-s <serial>` 且核对 `model:MEIZU_20`）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **Kotlin 2.5 编译警告（不影响运行与 Lint）** `[V]`：`NativeBridge.kt:995` `Unused return value of 'runCatching'`。
- **前序未解决坑（继承）** `[?]`：原版伊莫拉（`level5`）三重官方建模缺陷；存量 `1.0.7 Fix 1` 待 `1.0.8` 正式版自然拉起；清数据后密文已丢索引犹存记录不可恢复与 `reconcileMissingBlobs` 异常细分；`LiveryModerationScreen.kt`（L523/L1818）与 `LeaderboardScreen.kt`（L211）外层 `innerPadding.calculateTopPadding()`；镜像仓 `106300-1.0.6` 旧版仍为 `Draft`；`200%` + 开特效 + `DirectTAA v1` 跌至 `6.5–9.4 FPS`。

## 6. 下一步（有序）
1. 将顶层 `安装包/Ala Mobile Tool 1.0.8 Alpha 2.apk` 与 `docs/BETA_ANNOUNCEMENT.md` 公告发到内测群，跟进群内玩家实测反馈：双轨积分、排行榜三行筛选（「车型 | 辅助」组合与点行详情）、8 档 Toast、Bot 四类播报，以及小米平板 5 Pro（`elish`）新日志中的 `HapticMixer NoOp` / 主线程 CPU / 赛道边界构建日志。
2. 收集 `MEIZU_20` 实跑 `8.1.1` 计时赛反馈（官版原生线性踏板 `dual`、原生 TC/ABS 开关及双轨实跑触发），并按需处理遗留回归项（`vivo V2312A`/`V1981A`、`UpdateDownloader`、`trial-cdn1`/`cdn-smooth1` 及 §5 已知坑）。

## 7. 留给用户的开放问题
- 内测群体验 `1.0.8 Alpha 2` 后，双轨积分、排行榜「车型 | 辅助」筛选与小米平板 5 Pro 帧率是否达到预期，有无需要微调之处？
