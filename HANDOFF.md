# HANDOFF — 读全文再开始干活

生成时间: 2026-12-30T22:24:13+08:00 · Git HEAD: `c3f58eb`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `c3f58eb`（当前版本号 `1.0.8 Alpha 1` / `108110`，最近正式版 Tag `v1.0.7-Fix-3` @ `a4949a5`，2026-12-30T22:24:13+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `c3f58eb`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `25e6c99` `[V]`，**工作区干净**，与 `origin/main` 同步；VPS（`8.134.50.222:4142`）线上已部署 `paddock-api:2.0.0-v811`（回滚镜像 `paddock-api:2.0.0-trial-cdn1`，部署前 Postgres 备份 `~/paddock/backups/paddock-pre-v811-20261230-214433.dump`）`[V]`
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[?]`（继承）
- 待重探的 `[?]`: 8.1.1 实机计时赛跑圈验证官版线性踏板（记 `dual`）与原生 TC/ABS 开关（模块「不修改」记 `最高`/`关`）上传围场；8.1.1 离线 DLC 与其余赛道「显示赛道边界」实机抽测；远端 `vivo V2312A`（第 2 圈弯道顿挫）与 `vivo V1981A`（Adreno 650 `DirectTAA v1r2` 黑屏）复测；`UpdateDownloader` 真实测速与 `mailbox` 强更日志；审核员实测 `trial-cdn1` 与 `cdn-smooth1` 夜间静默窗口日志；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘；上游 `7723mod/NPatch#179`；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/notes/MODULE_ABS_NOTES.md`、`docs/notes/LAP_HOOK_NOTES.md`

## 1. 当前目标
完成 **Ala Mobile 8.1.1 测试版（`versionCode = 200156`）** 三端完整适配（模块 `1.0.8 Alpha 1`、共存版 `Ala Mobile Pro 8.1.1.apk`、围场服务端 `paddock-api:2.0.0-v811`），接入 8.1.1 原生线性踏板与原生 TC/ABS 开关围场上报，核对赛道边界外缘对齐，修复实机测试暴露的 `DirectTAA v1` 选车手界面 Backbuffer 冻结/旧 UI 残影，并更新内测公告。全部目标已完成并验收。

## 2. 已验证状态 — 工作实际停在哪
- **双仓工作与固化提交均已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20261230222413-handoff.md` 与 `HANDOFF.md` 自身，姊妹仓工作区干净）** `[V]`：
  - `ala-mobile-tool` 工作切片 1 `3db1757`：`feat(v8.1.1): 适配 Ala Mobile 8.1.1 测试版与原生线性踏板/TC/ABS 围场记录`（236 项 RVA 迁移与 0/236 签名校验、`VersionGate` 升至 `8.1.1/200156/Fix 0`、`IRDSWheel +0x8` 字段平移、`usesABS` 迁移至 `carModifier.get_PlayerUsesABS`、`bestLapTimeInfo 0x240->0x248`、原生线性踏板/TC/ABS 逐帧采样上报、UI「不修改」/「最高」调整、围场 8.1.1 选项）
  - `ala-mobile-tool` 工作切片 2 `2177007`：`fix(aa): 修复 DirectTAA 独立路径叠加相机直绘 Backbuffer 致选车手界面卡帧`（`native/src/{aa_hook.c,res_hook.h,res_hook.c}`）
  - `ala-mobile-tool` 固化切片 `c3f58eb`：`docs: 固化 8.1.1 适配结论与 DirectTAA 叠加相机统一合成架构`（`CLAUDE.md`、`docs/README.md`、`docs/notes/{RENDER_RESOLUTION_AND_AA_RESEARCH,MODULE_ABS_NOTES,LAP_HOOK_NOTES}.md`、`docs/design/PADDOCK_PLAN.md`）
  - `../ala-mobile-paddock` 工作切片 `25e6c99`：`feat(paddock): 新增 Ala Mobile 8.1.1（200156）赛季版本支持`（`constant/paddock.go`、`controller/integration_sql_test.go`、`web/src/features/laps/index.tsx`）
- **构建、产物实证、VPS 部署与实机验收全绿** `[V]`：
  - 串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（热态 3s，0 errors）；APK 内 `lib/arm64-v8a/libala-core.so` 实证含 `overlay_via_sceneRT` / `direct_hist_write` 指纹，已同步顶层 `安装包/Ala Mobile Tool 1.0.8 Alpha 1.apk`（SHA-256 `c4e498e5...`）并安装至 `MEIZU_20`（`192.168.50.124:5555`）；
  - 共存版 `Ala Mobile Pro 8.1.1.apk`（784 MB，SHA-256 `8507b738...`，Fix 0 + 离线全量 DLC + Lv0 `--injectdex` NPatch 875 + `Takotsubo.jks` 直签）已归档 `安装包/游戏/`、同步顶层 `安装包/` 并安装至 `MEIZU_20`；
  - 姊妹仓 `go test -p 1 -count=1 ./...` 全绿，VPS 已上线 `paddock-api:2.0.0-v811`（`/v1/health`、`/api/status`、`/v1/leaderboard/points?version=200156` 均 200）；
  - `track_limits_hook.c` 已源码核实蓝带外缘（`q0/q1`）直接对齐碰撞边界并严格向内挤出 `0.22m`；`DirectTAA v1` 选车队、选车手装备、选赛道退回三条路径经用户在 `MEIZU_20` 实机复测确认正常（`可以了，正常了`）；gitignored `docs/BETA_ANNOUNCEMENT.md` 已同步更新为 `2026/12/30`（全部「滑动」改为「线性」）。
- **复盘固化结果** `[V]`：更新项目记忆 `render-resolution-and-aa-findings`、`game-version-upgrade-playbook`、`user-facing-ala-mobile-pro-naming`（同步 `MEMORY.md` 147 行 / 22.7 KB），更新 `CLAUDE.md` 与 `docs/` 四篇文档及索引。

### 测试/build 输出（本次交接前最新完整运行，含退出码）
```
# ala-mobile-tool: ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, warm 3s)
BUILD SUCCESSFUL in 3s (87 actionable tasks: 4 executed, 83 up-to-date)
APK: 安装包/Ala Mobile Tool 1.0.8 Alpha 1.apk (sha256=c4e498e5...) | .so: overlay_via_sceneRT, direct_hist_write

# ../ala-mobile-paddock: go test -p 1 -count=1 ./... (exit 0)
ok  github.com/TakotsuboChen/ala-mobile-paddock            0.008s
ok  github.com/TakotsuboChen/ala-mobile-paddock/common     0.154s
ok  github.com/TakotsuboChen/ala-mobile-paddock/controller 0.337s
ok  github.com/TakotsuboChen/ala-mobile-paddock/model      0.005s
ok  github.com/TakotsuboChen/ala-mobile-paddock/service    11.583s
```

## 3. 决策与理由
- **统一普通超分与 `standaloneTAA` 的叠加相机合成架构（取代 2026-12-28 `e63835f`）** `[V]`——所有活跃叠加相机始终绑入共享 `superResRT`，`PresentCamera` 恒居 `max_depth + 0.5` 作唯一 Backbuffer 相机；`standaloneTAA` 仅在 `res_has_active_overlay_cam()` 为真时于 `BeforeImageEffects` 末追加 `Blit(hist_write -> superResRT)`（`hist_write` 零污染），无叠加相机时零额外 Blit（详见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` 与 memory `render-resolution-and-aa-findings`）。否决方案：解绑叠加相机直绘 Backbuffer 并把 `PresentCamera` 夹在 `depth=-0.5`。
- **8.1.1 原生线性踏板与原生 TC/ABS 围场记录口径** `[V]`——用户定案：模块 TC/ABS 默认项改名「不修改」（「最高」去括号），透传游戏原生开关并按帧占比记录（开→最高 `1,5`、关→关 `2,1`、圈中切换→无效 `-1,-1`），模块自定义档位继续覆盖游戏设置；官版原生线性踏板记为双踏板（`dual=3`）；ABS 改由 hook `carModifier.get_PlayerUsesABS (0x17C91F0)` 接管（详证见 `docs/notes/MODULE_ABS_NOTES.md`、`docs/notes/LAP_HOOK_NOTES.md` 与 `docs/design/PADDOCK_PLAN.md`）。
- **面向用户术语红线** `[V]`——公告与界面面向用户称「线性踏板」（不称「滑动踏板」），且不把主界面背景称作「车库功能」（见 memory `user-facing-ala-mobile-pro-naming`）。
- **前序已拍板决策（继承，详证见 `.handoffs/20261230222413-handoff.md`）** `[?]`：赛道边界 PhysX 直读单 DrawCall 静态蓝带 + 主赛道连通分量/漏面毛刺/断口桥接；存量 `1.0.7 Fix 1` 待升 `1.0.8` 自然拉起；APK 并发 256KB `Range` 测速与低速切源；涂装热路径零 FUSE；`DirectTAA v1r2` SPIR-V 门禁；审核试用原包 CDN 302；`/handoff` 双仓同步提交；`cdn-smooth1`；`Lv0 --injectdex` 直签；`ResilientHttp`；`GameMirror`。

## 4. 失败的尝试 — 不要再试
- **在 `standaloneTAA` 下解绑车手叠加相机直绘 Backbuffer 并将 `PresentCamera` 夹在 `depth=-0.5`（2026-12-28 `e63835f`）** → 在 Unity 2022.3 Vulkan 下阻断 `PresentCamera` 更新 Swapchain，导致选车队、选车手装备、选赛道退回选车手界面时背景赛车与上一页 Screen Space Overlay UI 全部冻结在 3D 车手身后 `[X]`——已改为全路径叠加相机统一绑 `superResRT` + 条件 `hist_write -> superResRT` 回写 + 唯一顶层 `PresentCamera`。不要再试。
- **在 `standaloneTAA` 下把车手叠加相机绑进 `superResRT` 但不回写 `hist_write -> superResRT` 且 `PresentCamera` 直取 `hist_write`** → 车手画在不被呈现的 `superResRT` 上导致车手模型彻底消失 `[X]`——必须同步配合 `overlay_via_sceneRT` 条件回写并将 `PresentCamera` 切至 `superResRT`。不要再试。
- **用 `0.02` 大相对重心容差且不排除源三角形做外法向接缝探测，或用 `3cm` 焊接按 `<1.5m` 链长删短段清路肩毛刺，或用 `IRDSWPManager` / `Skidmarks` / `3.5cm` 悬浮蓝带** → 分别造成伊莫拉自杀 4.3km 边界、红牛环/银石误删数百段有效路肩、1.82m 物理偏差与悬浮错位 `[X]`。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261230222413-handoff.md`）** `[?]`：串行直连排第一/HEAD 测速/裸 404 判无更新；面向用户把「临时试用」写成「试穿」；涂装热路径 `stat()`/`open()`；`glslc -O`/保留 `CullDistance`/`OpSwitch`/`OpIsNan`/`beautify` `CopyTexture`；审核试用全走 VPS；仅 hook `DebugLogHandler`；单传 `-l 0` 不传 `--injectdex`。不要再试。

## 5. 已知坑
- **无线调试环境注意（本会话实测）** `[V]`：`MEIZU_20` DHCP IP 已变更至 `192.168.50.124:5555`（同网段另有 `OPD2415` 在 `192.168.50.123:38897`），所有 adb 操作务必显式 `-s 192.168.50.124:5555`、严禁误操作他机；本机 Python 3.13 正则处理大文件 `dump.cs` 易触发 segfault（改用 `str.rsplit`），无 `elftools` 包；APK 内原生库名为 `lib/arm64-v8a/libala-core.so`（连字符）。
- **原版伊莫拉（`level5`）地图三重官方建模缺陷（游戏本体问题，非模块 bug）** `[?]`（继承）：13 处 `Kerbs_Legal` 错留 `kerbMaterial`、`Asphalt` 内缩白线 30–50cm、285 个 `Moquette` 浮高侵入。
- **`NativeBridge.kt` L997 与 `CrossPkgMailbox.kt` L165 `runCatching { ... }` 触发 2 条 Kotlin 2.5 编译警告（Unused return value）** `[?]`（继承，不影响运行与 Lint）。
- **存量 `1.0.7 Fix 1` 客户端因旧版 `parseVersionCode` 不认 `Fix` 后缀，需待 `1.0.8` 正式版发布后自动强更拉起** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」旧记录无法恢复；`LiveryStore.reconcileMissingBlobs` 异常与真实缺失未细分** `[?]`（继承）。
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft`；`200%` + 开特效 + `DirectTAA v1` 帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。

## 6. 下一步（有序）
1. 在 `8.1.1` 测试版实机验证计时赛跑圈：核实官版原生线性踏板上传记为 `dual`，以及模块 TC/ABS 设为「不修改」时随游戏原生开关正确记录「最高 / 关」与圈中切换判「无效」。
2. 收集内测群对 `Ala Mobile Pro 8.1.1` + `Ala Mobile Tool 1.0.8 Alpha 1` 的反馈，并跟踪 `8.1.1` 正式版上架动态（若正式版 `versionCode` 或 RVA 有变动再做增量迁移）。
3. 持续跟踪远端回归项：`vivo V2312A`（第 2 圈弯道顿挫）、`vivo V1981A`（Adreno 650 `DirectTAA v1r2` 黑屏）、`UpdateDownloader` 真实测速与 `mailbox` 强更日志、审核员 `trial-cdn1` 与 `cdn-smooth1` 夜间静默日志。
4. 按用户排期推进 `1.0.8` 后续功能、§5 遗留项或 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- `8.1.1` 计时赛实测原生线性踏板与原生 TC/ABS 围场记录是否符合预期？
- 待 `8.1.1` 正式版发布前，`1.0.8 Alpha 1` 是否还有其他计划纳入的功能或修复，以及 §5 遗留项是否安排在后续会话处理？
