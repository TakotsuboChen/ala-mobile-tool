# HANDOFF — 读全文再开始干活

生成时间: 2026-12-23T20:59:00+08:00 · Git HEAD: `b4851d0`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `b4851d0` (2026-12-23T20:59:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `b4851d0`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `a20fa26` `[?]`（继承）；线上 VPS `paddock-api:2.0.0-moddiff1` `[?]`（继承）
- 本地未推送实验分支: `feat/aa-override` @ `fa2af67` `[V]`（完整暂存抗锯齿覆盖与 `DirectTAA v10` 实验改动，后续随时可切回续研）；`feat/camera-adjust`、`feat/engine-sound` `[?]`（继承）
- 待重探的 `[?]`: 未来切回 `feat/aa-override` 续研 TAA 黄金平衡点 / `CopyTexture` 呈现 / `SteeringWheelUI` 源头改线；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + 最新 Tool）与分辨率覆盖验收；低内存（6–8 GB RAM）与 Android ≤10/12 在 Grand Festival 下稳定性；Android 17（OnePlus PKG110）本地涂装复测；`NPatch-Sweep` 大盘竞态；`paddock-api:2.0.0-moddiff1` 满 24h 运行；Xiaomi `M2105K81AC` 复核
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`native/src/res_hook.c`

## 1. 当前目标
完成 Ala Mobile 8.1.0（Unity 2022.3.62f3）原生抗锯齿与渲染管线调研、将「抗锯齿覆盖与 DirectTAA v4–v10」全部实验暂存至独立本地分支 `feat/aa-override`，并在 `main` 上干净保留「覆盖渲染分辨率（50%–200%，滑条文案 `分辨率：`）」功能与新版「杂项」图标（`Miscellaneous.svg`），完成构建、Lint、产物核验与 `MEIZU_20` 装机。本会话全部目标已达成。

## 2. 已验证状态 — 工作实际停在哪
- **`main` 实际工作已提交推送（`74ca2fc`）** `[V]`（版本号维持 `1.0.7 Alpha 1` / `107110` 未动）：
  - **覆盖渲染分辨率（50%–200%，默认不修改）**：独立精简为 `native/src/res_hook.h` / `native/src/res_hook.c`（`GlobalVariables.applyChosenResolution` `0x18F1EAC` 单点拦截；`50%–100%` 走 `Screen.SetResolution`；`101%–200%` 走持久化 `superResRT` 优先 32-bit `RGB111110Float` + `PresentCamera` `Clear Nothing` + 车手界面叠加相机防黑屏同步 + `GCHandle` 防 Boehm GC 回收 `SIGSEGV`），全套接入 `ala_core.c`、`livery_hook.c`、`OffsetTable.kt`、`NativeBridge.kt`、`ModConfig.kt`、`ConfigViewModel.kt`、`ConfigReceiver.kt`、`AlaMobileModule.kt` 与 `ConfigurePagerMiuix.kt`（滑条标题改为 `分辨率`，显示如 `分辨率：100% (2400 × 1080)`），零 AA/TAA 死代码与 Bundle 残留。
  - **杂项图标更新**：`CustomIcons.kt` 中 `MiscIcon` 已更新为 `Miscellaneous.svg`。
  - **构建与装机实证**：Release APK 已复制至 `安装包/Ala Mobile Tool 1.0.7 Alpha 1.apk`（SHA-256 `bafb33c772f7f43ebda75a7b05c4f20ef4972c0dada601eb017417a1e8ef685d`），`unzip -p` 实证 `libala-core.so` 含 `res_hook`、不含 `aa_hook` 与 `ala_taa_modern.bundle`，并已通过 `adb install -r --no-streaming` 装机至 `MEIZU_20`（`Success`, `0.326s`）。
- **抗锯齿实验分支已保留（`feat/aa-override` @ `fa2af67`，本地未推送）** `[V]`：完整保存 `aa_hook.c/.h`、`ala_taa_modern.bundle`（`Hidden/AlaMobile/DirectTAAv10`）、`AntiAliasingIcon` 与 117 项偏移，以及 `MEIZU_20` 四轮 Scene 硬件遥测数据（详记 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`）。
- **经验固化已提交推送（`b4851d0`）** `[V]`：新增 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`，同步 `docs/README.md` §5、`CLAUDE.md`、项目记忆 `render-resolution-and-aa-findings.md`（同步 `MEMORY.md`）以及全局 `~/.claude/CLAUDE.md`（会话级首次授权后默认续装/续部署规则）。
- **工作区**: 本文件与归档提交后 `main` 工作区 clean。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease -> exit 0 (BUILD SUCCESSFUL in 3m 16s)
./gradlew :app:lint -> exit 0 (BUILD SUCCESSFUL in 3m 28s, 0 errors, 57 warnings / 5 hints)
APK 产物实证: libala-core.so 命中 'res_hook: installed' / 'res_hook: Screen.SetResolution'，零 'aa_hook:'，零 'ala_taa_modern.bundle'
MEIZU_20 装机: adb install -r --no-streaming -> exit 0 (Success, 0.326s)
```

## 3. 决策与理由
- **抗锯齿暂存独立分支 `feat/aa-override`，`main` 仅保留低开销「覆盖渲染分辨率」与新杂项图标** `[V]`——`MEIZU_20`（Adreno 740）Scene 硬件实测证实：原生 80% 赛道在最低频 `220 MHz` 占用已达 `72.8%`（`4.18 W`），任何 3-Pass TAA（哪怕零 Depth/MV PrePass）在 120 FPS 下物理上必顶至 `295–348 MHz`（`5.29–5.56 W`），且清晰零拖影与强抗闪烁难以同时满足；故先将抗锯齿整体暂存 `feat/aa-override`，`main` 保留用户明确需要且零副作用的 50%–200% 分辨率覆盖（并将滑条文案精简为 `分辨率：`）。
- **同一会话首次授权装机/部署/拉日志后默认自动续装/续部署** `[V]`——见全局 `~/.claude/CLAUDE.md` 与项目记忆 `no-autonomous-device-control.md`（用户原话：「每个会话第一次授权之后后面都默认直接安装+部署明白吗？」）。
- **前序已拍板决策** `[?]`（继承）：涂装市场短名（24 位东亚汉字留全名）与审核预览简洁变动口径；128 槽双年代自适应 GPU 池 + `non_readable` 全量 `Apply` 防护；双 TMP 幂等交换 `fontStyle`；比赛长度 `1 laps` 默认 hook；`FLUSHER_ALLOWED` 门闩（`8.1.0 Fix 6`）；涂装四态默认不修改与 `.aloc` 直读；审核历史不可变事件表；EdgeOne L1 保活；`PADDOCK_VERSION_CODE=200151`；离线 DLC + 硬件 `SurfaceView` 开屏；`miuix 0.9.5-rc06` + `GlassNavigationBar`。

## 4. 失败的尝试 — 不要再试
- **本轮渲染分辨率与抗锯齿探索已否决（10 条，详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4）** `[V]`：
  1. 托管 `RenderTexture`/`Camera` 裸指针跨帧缓存 → Boehm GC 回收复用致 `libunity.so+0x6f41d8` `SIGSEGV`（必须 `il2cpp_gchandle_new` + `m_CachedPtr` 判活）。不要再试。
  2. `>100%` 超采仅绑主相机不绑叠加相机 → 车手选择界面背景全黑（必须 `sync_overlay_cameras` 共绑 `superResRT` 并抬高 `PresentCamera.depth`）。不要再试。
  3. 用 `PostProcessLayer` 承载 TAA / 未给自建 AssetBundle·Shader·RT 设 `HideFlags.HideAndDontSave (61)` / 仅 hook `Beautify.OnRenderImage` → 分别导致 4 次多余拷贝、切赛道回车库 TAA 永久死亡、赛道完全不生效（赛道运行时禁用 Beautify）。不要再试。
  4. Built-in Forward 开启 `DepthTextureMode.Depth | MotionVectors (5)` → 100% 分辨率暴跌至 `95 FPS`、`6.25 W`（额外 2,163 几何重绘 + `41 MB/帧` MV 带宽）。不要再试。
  5. HDR `superResRT` 用 64-bit `DefaultHDR (9)` + `PresentCamera` 开 `Clear SolidColor` → 带宽翻倍且多一次全屏清零（应优先 32-bit `RGB111110Float (22)` + `Clear Nothing`）。不要再试。
  6. TAA Shader 用 9× `exp()` / 5-tap Catmull-Rom / `thinPad=0.42` + `0.94/0.87` + `d>0.02` 宽座舱锁 → 分别导致掉至 51 FPS 与 ~48 帧长拖影/发糊；反之 `disocc` 把边缘 `blend` 打 3.5 折 + `CAS 0.65` 则令抗锯齿退化至接近 MSAA。不要再试。
  7. 试图在 120 FPS 下把 3-Pass TAA 压回与原生 1-Pass（`4.18 W @ 220 MHz`）零差值 → Adreno 740 物理不可达。不要再试。
- **前序已否决（涂装审核/Grand Festival GPU 池/双 TMP/比赛长度/NPatch Fix 6/车手名/本地 `.jpg`/miuix 小窗/跨包信箱/审核历史/EdgeOne/文档/暂停菜单/音乐/门控/开屏/涂装加速等死路，详证见 `LIVERY_FAST_LOAD.md` §4、`LIVERY_DESIGN.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：移除槽位仍用原车手名作标题 / 审核预览加冒号前缀或图片下方画材质文字行 / 仅 64 槽且只拦池内 `Apply` / 主菜单切年代驱逐另年代池 / 双 TMP 不换 `fontStyle` / `GetRaceLengthSetting` 全返回 8 / `SigBypass` 前启 `LogFlusher` / 本地 `.jpg` 不查可读 / `LocalDisplayCutoutFixEnabled=true` / `TweenVolume.set_volume` 静音 `AudioSource` / 早期调 `apply_target_fps()` / 仅传 mip 0 / `unity.splash-enable=false` / 单 daemon `--max-workers=2`。不要再试。

## 5. 已知坑
- **`MEMORY.md` 索引已达 `161 行 / 23.3 KB`，紧邻 200 行 / 25 KB 加载上限** `[V]`——后续会话宜适时合并/归档过时历史条目，防止尾部记忆被截断。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **低内存（6–8 GB RAM）与 Android ≤10/12 机型尚未跨机型实测** `[?]`（继承）；其余继承注意项（`IntroVideoOverlay` Z 序、`Fix 6` 强配套、WSL2 并发 Gradle OOM、认领 SQL `NULLS FIRST`）详见 `.handoffs/20261223205849-handoff.md`。
- **归档参考**: `.handoffs/20261223205849-handoff.md`、`.handoffs/20261223122848-handoff.md`、`.handoffs/20261223002250-handoff.md`。

## 6. 下一步（有序）
1. 在 `MEIZU_20`（及按需同步至平板 `OPD2413`）验证精简后的纯「覆盖渲染分辨率」功能（50%–200% 切换、滑条 `分辨率：` 文案、车手选择界面无黑屏、切回「不修改」无损恢复与原生同等功耗）。
2. 待用户决定后续优先级：继续切回 `feat/aa-override` 深挖抗锯齿，或跟进内测群反馈与前序待定项（`OPD2413` 同步装机、停用 `sync-lsposed-mirror.yml`、收紧后端 `feedback-author`、改造其余 3 页顶栏透出、推进 `feat/engine-sound` / `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 后续是否继续切回 `feat/aa-override` 探索 TAA 黄金平衡点（去 `disocc` 误杀 + `0.90/0.78` + 轻 CAS + `CopyTexture`）或方向盘 `SteeringWheelUI` 源头改线？
- 其余沿用开放项：`sync-lsposed-mirror.yml` 是否下线、`OPD2413` 是否同步装机、后端 `feedback-author` 是否收紧并部署、其余 3 页是否改顶栏透出。
