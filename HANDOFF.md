# HANDOFF — 读全文再开始干活

生成时间: 2026-12-30T23:50:00+08:00 · Git HEAD: `b84e164`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `b84e164`（当前版本号 `1.0.8 Alpha 1` / `108110`，最近正式版 Tag `v1.0.7-Fix-3` @ `a4949a5`，2026-12-30T23:50:00+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `b84e164`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `25e6c99` `[V]`，**工作区干净**，与 `origin/main` 同步；VPS（`8.134.50.222:4142`）线上运行 `paddock-api:2.0.0-v811` `[?]`（继承）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`（含内置定制本地修改）
- 待重探的 `[?]`: 远端小米平板 5 Pro（`elish`）内测用户复测本版 APK（确认 `HapticMixer NoOp`、主线程 CPU 回落、`protect_next_lap` 零刷屏及完整赛道加载日志，并 A/B 排查「显示赛道边界」/100% 分辨率与 8.1.1 本体负载）；`MEIZU_20` 复测 `1.0.8 Alpha 1`（`caead642...`）真振幅振感与 `protect_next_lap >0.8` 行为，以及 8.1.1 实机计时赛跑圈验证官版线性踏板（记 `dual`）与原生 TC/ABS 开关（模块「不修改」记 `最高`/`关`）上传围场；8.1.1 离线 DLC 与其余赛道「显示赛道边界」实机抽测；远端 `vivo V2312A`（第 2 圈弯道顿挫）与 `vivo V1981A`（Adreno 650 `DirectTAA v1r2` 黑屏）复测；`UpdateDownloader` 真实测速与 `mailbox` 强更日志；审核员实测 `trial-cdn1` 与 `cdn-smooth1` 夜间静默窗口日志；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘；上游 `7723mod/NPatch#179`；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/overlay/HapticMixer.kt`、`native/src/next_lap_hook.c`、`native/src/aa_hook.c`

## 1. 当前目标
分析内测用户（小米平板 5 Pro `M2105K81AC` / `elish`，无震动马达）反馈 `8.1.1` 较上版更卡顿/跳帧变多的完整日志（`ala_tool_log_20261230_231732.txt`），排除共存包打包退化，定位并修复 3 处实锤模块性能热点，完成 Release 构建、产物实证、同步顶层安装包并装机至 `MEIZU_20`。全部目标已完成。

## 2. 已验证状态 — 工作实际停在哪
- **工作切片与固化切片均已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20261230234823-handoff.md` 与 `HANDOFF.md`，姊妹仓干净同步）** `[V]`：
  - 工作切片 `2b7b89d`：`perf(overlay,native): 修复无马达平板 100Hz 触感空转 IPC 与 120Hz 日志/组件扫描热点`（`HapticMixer.kt` 新增零开销 `NoOp` 与 `!hasVibrator()` 分流、`next_lap_hook.c` 门控收紧为 `> 0.8f` 并加 `2000ms` 日志限流与 `suppressed` 计数、`aa_hook.c` 非 TAA 模式跳过 120Hz `is_beautify_active_on_camera` 扫描）
  - 固化切片 `b84e164`：`docs: 固化无马达平板 NoOp 与 120Hz 日志/组件扫描热点教训`（`CLAUDE.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`）
- **APK 对比、构建、产物实证与装机全绿** `[V]`：
  - 对比 `Ala Mobile Pro 8.1.0 Fix 7.apk` vs `8.1.1.apk`：`boot.config`、ZIP 压缩方式（0 差异）、NPatch 875 `config.json`、`TimeManager`（50Hz）、`PhysicsManager`、`QualitySettings` 8 档全部一致；8.1.1 本体新增 `HybridComponent.ApplyBrakeRegen` / `IRDSWheel.ApplyBrakeSlipCorrection` / `IRDSWheel.get_usesABS`（`RoadForce +228B`）、`IRDSNavigateTWaypoints.EnsureNavigationForPhysicsStep` 与 `libunity.so +12.8KB`；
  - 串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（冷态 5m 13s，exit 0）；DEX 实证含 `hasVibrator=false`/`NoOp`/`noop`，`lib/arm64-v8a/libala-core.so` 实证含 `suppressed=%u` / `overlay_via_sceneRT`；
  - 已同步顶层 `安装包/Ala Mobile Tool 1.0.8 Alpha 1.apk`（5.1 MB，SHA-256 `caead6423c2d41fb...`），并覆盖安装至 `MEIZU_20`（`192.168.50.124:5555`，`Performing Push Install → Success`，未操作游戏进程）。
- **复盘固化结果** `[V]`：更新项目记忆 `protect-next-lap-hook-design`、新增 `haptics-no-vibrator-noop`（`MEMORY.md` 148 行 / 22.8 KB），更新 `CLAUDE.md` 与 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`。

### 测试/build 输出（本次交接前完整运行，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, cold 5m 13s)
BUILD SUCCESSFUL in 5m 13s (87 actionable tasks: 34 executed, 53 up-to-date)
Lint found 57 warnings, 5 hints (2 errors & 14 warnings in baseline; 0 new errors)
APK: 安装包/Ala Mobile Tool 1.0.8 Alpha 1.apk (sha256=caead6423c2d41fb...)
adb -s 192.168.50.124:5555 install --no-streaming -r app-release.apk -> Success (0.233s)
```

## 3. 决策与理由
- **无硬件震动马达设备分流至零开销 `HapticMixer.NoOp`** `[V]`——小米平板 5 Pro 实机日志证实 `hasVibrator()=false` 误入 `Fallback(hfc)` 触发 10ms（100Hz）主线程 `performHapticFeedback` 同步 Binder IPC，将 `lamobileFormula` 主线程拉至单核 71%；仅保留「缺 `VIBRATE` 权限 / `getSystemService` 异常」走 `Fallback`（见 memory `haptics-no-vibrator-noop`）。
- **`next_lap_hook.c` 精确对齐 `> 0.8f` 门槛并加 `2000ms` 日志限流** `[V]`——出界期间 `carModifier.Update` 120Hz 重复调 `InvalidateLap`，旧 `> 0.0f` 无节流在 2.5 分钟刷出 1,930 行冲爆 2MB native 日志（见 memory `protect-next-lap-hook-design`）。
- **`aa_hook.c` 非 TAA 模式仅切相机首帧查 `Beautify`** `[V]`——消除 `UNCHANGED`/`OFF` 下 120Hz `GameObject.GetComponent(typeof(Beautify))` 线性扫描，同时保留切相机首帧诊断指纹，且不改动 TAA 开启路径。
- **前序已拍板决策（继承，详证见 `.handoffs/20261230234823-handoff.md`）** `[?]`：统一普通超分与 `standaloneTAA` 叠加相机合成（`overlay_via_sceneRT`）；8.1.1 原生线性踏板记 `dual` 与原生 TC/ABS「不修改」透传采样；面向用户术语「Ala Mobile Pro / Ala Mobile Tool / 线性踏板」；赛道边界 PhysX 直读静态蓝带；`DirectTAA v1r2` SPIR-V 门禁；`Lv0 --injectdex` 直签；`ResilientHttp`；`GameMirror`。

## 4. 失败的尝试 — 不要再试
- **将 `vibrator.hasVibrator() == false`（无硬件马达）与缺 `VIBRATE` 权限合并降级至 `HapticMixer.Fallback (hfc)`** → 在无马达平板触发 100Hz 主线程 `performHapticFeedback` 同步 Binder IPC，单核 UI 线程飙至 71% 并引发 120Hz 跳帧 `[X]`——已改为分流零开销 `HapticMixer.NoOp`。不要再试。
- **`next_lap_hook.c` 以 `track_percentage > 0.0f` 拦截并无节流打 `LOGI`** → 赛道前 80% 出界也每渲染帧 120Hz 同步打 logcat，2.5 分钟刷出 1,930 行冲爆 2MB native 日志窗口并丢失启动期现场 `[X]`——已改为 `> 0.8f` + `2000ms` 同实例限流。不要再试。
- **在 `standaloneTAA` 下解绑车手叠加相机直绘 Backbuffer 并将 `PresentCamera` 夹在 `depth=-0.5`（`e63835f`），或绑入 `superResRT` 却不回写 `hist_write -> superResRT`** → 分别导致 Unity Vulkan 选车手界面背景与旧 Overlay UI 整帧冻结、以及车手模型消失 `[X]`（继承）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261230234823-handoff.md`）** `[?]`：`0.02` 大容差外法向探测/`3cm` 焊接删短段/`IRDSWPManager`/`Skidmarks`/`3.5cm` 悬浮蓝带；串行直连排第一/HEAD 测速/裸 404 判无更新；把「临时试用」写成「试穿」；涂装热路径 `stat()`/`open()`；`glslc -O`/`CullDistance`/`OpSwitch`/`OpIsNan`/`beautify` `CopyTexture`；审核试用全走 VPS；仅 hook `DebugLogHandler`；单传 `-l 0` 不传 `--injectdex`。不要再试。

## 5. 已知坑
- **无线调试环境注意** `[V]`：`MEIZU_20` 当前固定端口 `192.168.50.124:5555`（同网段另有他机 `OPD2415`），所有 adb 命令必带 `-s 192.168.50.124:5555`；APK 内原生库名为 `lib/arm64-v8a/libala-core.so`；Unity `globalgamemanagers` 在 `assets/bin/Data/data.unity3d` 内而非独立文件。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话已复核确认）。
- **Kotlin 2.5 编译警告（2 条，不影响运行与 Lint）** `[V]`：`NativeBridge.kt:995` 与 `HapticMixer.kt:1525` `Unused return value of 'runCatching'`（原 `CrossPkgMailbox.kt:165` 本次未出现）。
- **前序未解决坑（继承）** `[?]`：原版伊莫拉（`level5`）三重官方建模缺陷；存量 `1.0.7 Fix 1` 待 `1.0.8` 正式版自然拉起；清数据后密文已丢索引犹存记录不可恢复与 `reconcileMissingBlobs` 异常细分；`LiveryModerationScreen.kt`（L523/L1818）与 `LeaderboardScreen.kt`（L211）外层 `innerPadding.calculateTopPadding()`；镜像仓 `106300-1.0.6` 旧版仍为 `Draft`；`200%` + 开特效 + `DirectTAA v1` 跌至 `6.5–9.4 FPS`。

## 6. 下一步（有序）
1. 用户在 `MEIZU_20` 实测刚安装的 `1.0.8 Alpha 1`（`caead642...`）：复核真振幅振感正常、`protect_next_lap` 仅 `>0.8` 生效且不刷屏，并跑一圈 `8.1.1` 计时赛核实官版原生线性踏板（`dual`）与原生 TC/ABS（「不修改」→ `最高`/`关`/圈中切换判 `无效`）围场上报。
2. 将同步好的 `安装包/Ala Mobile Tool 1.0.8 Alpha 1.apk` 发给小米平板 5 Pro（`elish`）内测用户复测，观察新日志是否出现 `HapticMixer: ... NoOp`、主线程 `lamobileFormula` CPU 是否回落，以及完整保留的 `track_limits` 构建日志；若仍有 8.1.1 跳帧，结合关闭「显示赛道边界」与切回 80% 分辨率做 A/B。
3. 持续跟进 `8.1.1` 正式版上架动态、远端回归项（`vivo V2312A`/`vivo V1981A`/`UpdateDownloader`/`trial-cdn1`/`cdn-smooth1`）与 §5 遗留项。

## 7. 留给用户的开放问题
- `MEIZU_20` 实测本版振感、`protect_next_lap` 及 `8.1.1` 计时赛围场上报是否均符合预期？
- 小米平板 5 Pro 用户复测后，卡顿/跳帧是否明显缓解，还是需要继续深挖 `8.1.1` 赛道渲染/物理或 `track_limits` 蓝带负载？
