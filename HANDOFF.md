# HANDOFF — 读全文再开始干活

生成时间: 2026-12-28T01:59:30+08:00 · Git HEAD: `acf9c8d`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `acf9c8d`（当前版本号 `1.0.8 Alpha 1` / `108110`，最近正式版 Tag `v1.0.7-Fix-3` @ `a4949a5`，2026-12-28T01:59:30+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `acf9c8d`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `d85bb72` `[V]`，**工作区干净**，与 `origin/main` 同步（VPS 线上运行镜像 `paddock-api:2.0.0-trial-cdn1` `[?]` 继承）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[?]`（继承）
- 待重探的 `[?]`: 其余 18 条赛道（含 4 条 DLC 赛道与摩纳哥隧道）`track_limits_hook` 蓝带实机目视复核；远端国内无梯子网络下 `UpdateDownloader` 真实测速日志与低速切源；冷启 `cached latest version hit (mailbox)` 命中；`vivo V2312A` 复测第 2 圈弯道顿挫与 `vivo V1981A`（Adreno 650）复测 `DirectTAA v1r2` 黑屏；审核员实测 `paddock-api:2.0.0-trial-cdn1`；`cdn-smooth1` 夜间静默窗口日志；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘；上游 `7723mod/NPatch#179`；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/TRACK_LIMITS_OVERLAY.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`

## 1. 当前目标
在「配置 → 常规 → 辅助」新增「显示赛道边界」开关（默认关闭，用蓝色线条描绘实际赛道边界），升级版本至 `1.0.8 Alpha 1`（`108110`），解决实机复测暴露的选择车手界面车手消失、伊莫拉断线/悬空、红牛环孤立逃生道蓝线与路肩漏面「T 字形」毛刺及小断口，并完成实机验收。全部目标已完成并验证。

## 2. 已验证状态 — 工作实际停在哪
- **工作与固化提交均已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20261228015900-handoff.md` 与 `HANDOFF.md` 自身，姊妹仓工作区干净）** `[V]`：
  - 工作切片 1 `e63835f`：`fix(res): standaloneTAA 路径解绑车手叠加相机防止车手界面消失`（`native/src/res_hook.c`）
  - 工作切片 2 `d9e5480`：`feat(track-limits): 新增「显示赛道边界」实景蓝线并升版至 1.0.8 Alpha 1`（`native/src/track_limits_hook.{h,c}`、`CMakeLists.txt`、`ala_core.c`、`OffsetTable.kt`、`NativeBridge.kt`、`AlaMobileModule.kt`、`ModConfig.kt`、`ConfigReceiver.kt`、`ForceUpdateGate.kt`、`ConfigViewModel.kt`、`ConfigurePagerMiuix.kt`、`app/build.gradle.kts`）
  - 固化切片 `acf9c8d`：`docs: 固化显示赛道边界与 standaloneTAA 叠加相机修复架构（1.0.8 Alpha 1）`（`docs/notes/TRACK_LIMITS_OVERLAY.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/README.md`、`CLAUDE.md`）
- **构建、产物实证、20 赛道仿真与实机验收全绿** `[V]`：
  - 串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（热态 6s，0 新增警告/错误）；
  - APK（5.1 MB，`5280765` 字节，SHA-256 `af0c0dd6...`）`lib/arm64-v8a/libala-core.so` 实证含 `unbound overlay cam=%p from superResRT for standaloneTAA` 与 `bridges=%u` 新指纹；已同步顶层 `安装包/Ala Mobile Tool 1.0.8 Alpha 1.apk` 并无线覆盖安装至 `MEIZU_20`（`192.168.50.142:5555`，`0.224s Success`，`dumpsys` 确认 `108110 / 1.0.8 Alpha 1`）；
  - 全 20 条赛道（内置 16 + DLC 4）离线仿真与 `MEIZU_20` 实机复测（选择车手界面、伊莫拉、红牛环 1/3 号弯与逃生道）均由用户确认通过（`可以了`）；因系 Alpha 测试版，未动 `README.md` 徽章。
- **复盘固化结果** `[V]`：更新项目记忆 `render-resolution-and-aa-findings`、新增项目记忆 `track-limits-overlay-architecture`（同步 `MEMORY.md` 至 147 行 / 22.6 KB），新增 `docs/notes/TRACK_LIMITS_OVERLAY.md` 并同步更新 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/README.md` §5 与 `CLAUDE.md`。

### 测试/build 输出（本次交接前最新完整运行，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, warm 6s)
BUILD SUCCESSFUL in 6s (87 actionable tasks: 9 executed, 78 up-to-date)
APK: 5.1M (5280765B) sha256=af0c0dd6... | .so strings: unbound overlay cam=%p from superResRT for standaloneTAA, xbars=%u stems=%u bridges=%u
adb -s 192.168.50.142:5555 install -r --no-streaming: Success (0.224s) | dumpsys: versionCode=108110, versionName=1.0.8 Alpha 1
```

## 3. 决策与理由
- **赛道边界直接以 PhysX `Gu::TriangleMesh` 直读 `multithreadWheelManager.trackColliderIds`（`TrackMaterial`）生成单张静态 3D 蓝带 Mesh（宽 `22cm`、随三角形坡度 `in_dy`、离地 `1.0cm`、`#29E3FF`、`Sprites/Default` `renderQueue=3100`）** `[V]`——全 `libil2cpp.so` 反汇编确认其为删成绩/罚时唯一碰撞源（4 轮 OR 合并），单 DrawCall 构网 ~8ms 且支持赛道内热开关（详见 `docs/notes/TRACK_LIMITS_OVERLAY.md` 与 memory `track-limits-overlay-architecture`）。否决方案：`IRDSWPManager` 路点（偏差达 1.82m 且忽略合法路肩）、`Skidmarks` 光照 Shader、`3.5cm` 悬浮高度。
- **采用主赛道连通分量过滤 + 漏面短边/切向双侧探针 + 开放端点自动桥接（`bridge_small_open_gaps`）** `[V]`——用户选定方案 1，过滤红牛环北环逃生道与全 20 赛道孤立车库块，同时清除原版路肩缺面 T 字毛刺并无缝桥接 0.1–1.6m 断口（详见 `docs/notes/TRACK_LIMITS_OVERLAY.md`）。否决方案：按 `<1.5m` 链长删孤立短段（误删红牛环 611 段有效路肩）。
- **`standaloneTAA` 路径解绑叠加相机并把 `PresentCamera.depth` 夹在主相机与叠加相机之间** `[V]`——修复选择车手界面车手模型消失且不污染 TAA 历史帧（详见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` 与 memory `render-resolution-and-aa-findings`）。
- **前序已拍板决策（继承，详证见 `.handoffs/20261228015900-handoff.md`）** `[?]`：存量 `1.0.7 Fix 1` 待升 `1.0.8` 自然拉起、APK 并发 256KB `Range` 测速与低速切源、涂装热路径零 FUSE 与 16KB 批写、`DirectTAA v1r2` SPIR-V 门禁、审核试用原包 CDN 302、`/handoff` 双仓同步提交、`cdn-smooth1`、`Fix 7` Lv0 + `--injectdex`、`ResilientHttp`、`GameMirror`。

## 4. 失败的尝试 — 不要再试
- **用 `0.02` 大相对重心容差且不排除源三角形做外法向接缝探测** → 伊莫拉 15.2m 宽三角形上 `0.02 = 30.4cm > 20cm` 探针，自杀 `4.3km` 正常外边界成虚线与大段空白 `[X]`——必须传 `skip_tri_idx` 并收紧容差至 `1e-4f`。不要再试。
- **在 `standaloneTAA`（`g_force_scene_rt=true`）下仍将车手叠加相机绑进 `superResRT`** → `aa_hook` 在 `MainCamera` `BeforeImageEffects` 就将融合帧写入 `hist_write` 交 `PresentCamera` 上屏，导致车手画在不再上屏的 `superResRT` 上彻底消失 `[X]`——必须解绑直绘 Backbuffer 并将 `PresentCamera` 夹在中间深度。不要再试。
- **用全局 `3cm` 焊接后按 `<1.5m` 链长删除短段来清路肩漏面毛刺** → 合法路肩 0.5m 块间存在 2–4cm 微缝，误删红牛环 611 段、银石 317 段有效边界 `[X]`——已改为短边两端探针 + 切向双侧探针 + `8cm` 邻域开放端点桥接。不要再试。
- **用 `IRDSWPManager.waypointsLeft/Right` 或 `Skidmarks` Shader 或 `3.5cm` 悬浮蓝带** → 分别存在 1.82m 物理偏差、阴影变暗与侧视悬空透视错位 `[X]`。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261228015900-handoff.md`）** `[?]`：串行直连排第一/HEAD 测速/裸 404 判无更新；面向用户文档把「临时试用」写成「试穿」；涂装热路径 `stat()`/`open()`；`glslc -O`/保留 `CullDistance`/`OpSwitch`/`OpIsNan`/`beautify` `CopyTexture`；审核试用全走 VPS；仅 hook `DebugLogHandler`；单传 `-l 0` 不传 `--injectdex`。不要再试。

## 5. 已知坑
- **原版伊莫拉（`level5`）地图存在三重官方建模缺陷（游戏本体问题，非模块 bug）** `[V]`：13 处 `Kerbs_Legal` 错留 `kerbMaterial`、`Asphalt` 较视觉白线内缩 30–50cm、285 个 `Moquette` 三角形浮高 `+1.0~1.8cm` 侵入 `Asphalt` 最多 22cm（详见 `docs/notes/TRACK_LIMITS_OVERLAY.md`）。
- **`NativeBridge.kt` L997 与 `CrossPkgMailbox.kt` L165 `runCatching { ... }` 触发 2 条 Kotlin 2.5 编译警告（Unused return value）** `[?]`（继承，不影响运行与 Lint）。
- **存量 `1.0.7 Fix 1` 客户端因旧版 `parseVersionCode` 不认 `Fix` 后缀，需待 `1.0.8` 正式版发布后自动强更拉起** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」旧记录无法恢复；`LiveryStore.reconcileMissingBlobs` 异常与真实缺失未细分** `[?]`（继承）。
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft`；`200%` + 开特效 + `DirectTAA v1` 帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。

## 6. 下一步（有序）
1. 在其余赛道（含 4 条 DLC 赛道与摩纳哥隧道）抽测 `1.0.8 Alpha 1`「显示赛道边界」实机观感，按需收集内测群反馈。
2. 持续跟踪 `1.0.7 Fix 3` / `1.0.8 Alpha 1` 远端反馈：`vivo V2312A`（第 2 圈弯道卡顿）、`vivo V1981A`（Adreno 650 `DirectTAA v1r2` 黑屏）、审核员 `paddock-api:2.0.0-trial-cdn1` 体验、`UpdateDownloader` 真实测速与 `mailbox` 强更日志，以及抽查 VPS `paddock-app-1` `cdn-smooth1` 夜间静默窗口日志。
3. 按用户排期推进 `1.0.8` 后续功能、§5 遗留项或 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- `1.0.8 Alpha 1` 是否还有其他计划纳入 `1.0.8` 的新功能或微调项，或者是否需要优先排查其他赛道上的蓝线细节？
- §5 遗留项及 `OPD2413` 平板装机是否安排在后续会话处理？
