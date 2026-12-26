# HANDOFF — 读全文再开始干活

生成时间: 2026-12-24T00:31:46+08:00 · Git HEAD: `7a6d7c2`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `7a6d7c2` (2026-12-24T00:31:46+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `7a6d7c2`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `a20fa26` `[V]`（本会话初始化核验 clean，与 `origin/main` 同步）；线上 VPS `paddock-api:2.0.0-moddiff1` `[?]`（继承）
- 本地分支状态: `feat/aa-override` @ `8c2968f` `[V]`（已合并入 `main`，待确认是否删除本地分支）；本地未推送实验分支 `feat/camera-adjust` @ `5d1f8cc` `[V]`、`feat/engine-sound` @ `b4c0bb1` `[V]`
- 待重探的 `[?]`: 内测群 `1.0.7 Alpha 4` 实测反馈（重点关注「抗锯齿覆盖（实验性）」`DirectTAA v1` 车库/赛道/照相模式画质与发热功耗、关闭抗锯齿及旧配置迁移）；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + `1.0.7 Alpha 4`）与分辨率/照相模式/DirectTAA 验收；未来是否进一步优化 DirectTAA 功耗（`CopyTexture` 替 `PresentCamera Blit`）或 `SteeringWheelUI` 源头改线；低内存（6–8 GB RAM）与 Android ≤10/12 在 Grand Festival 下稳定性；Android 17（OnePlus `PKG110`）本地涂装复测；`NPatch-Sweep` 竞态；`paddock-api:2.0.0-moddiff1` 满 24h 运行；Xiaomi `M2105K81AC` 复核
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
将 `feat/aa-override` 与 `main` 双向合并并解耦 `res_hook` / `aa_hook`，定型「抗锯齿覆盖（实验性）」（仅保留不修改 / 关闭抗锯齿 / `DirectTAA v1` 三档，底层还原整体抗锯齿最佳的 `v11 DirectTAAv9` 算法 + 双按钮确认弹窗），修复 `>100%` 照相模式在独立 `DirectTAA` 路径绕过抗锯齿的缺陷，合入 `main`、升版至 `1.0.7 Alpha 4`（`107140`）、更新单版增量内测公告并完成构建校验与 `MEIZU_20` 装机验收。本会话全部目标已达成。

## 2. 已验证状态 — 工作实际停在哪
- **`main` 实际工作已提交推送（`d805664` + `8c2968f` + `d65a94b`）** `[V]`：
  - **解耦合并 `res_hook` 与 `aa_hook`（`d805664`）**：`res_hook` 独占分辨率覆写（`applyChosenResolution`）、`superResRT`、`PresentCamera` 与照相模式拦截，通过 `res_hook.h` 协作接口供 `aa_hook` 共享 `sceneRT` 与 `PresentCamera`，消除重复 hook 与双相机冲突。
  - **定型 `DirectTAA v1`、精简 UI 与修复超采照相模式接管（`8c2968f`）**：
    1. 以 `v11 DirectTAAv9` 算法重编 `app/src/main/assets/ala_taa_modern.bundle`（`29,078 B`，`Hidden/AlaMobile/DirectTAAv1`，解压缓存 `ala_taa_direct_v1.bundle`），`aa_hook.c` 权重恢复为 `0.94 / 0.87`，保留 32-bit `RGB111110Float` + `PresentCamera Clear Nothing` 零画质代价省电优化。
    2. 杂项页标题改为「抗锯齿覆盖（实验性）」，档位仅保留「不修改 / 关闭抗锯齿 / DirectTAA v1」（旧 SMAA/MSAA/SSAA 配置值回落 `UNCHANGED`）；切至 `DirectTAA v1` 时弹出 `⚠️ DirectTAA v1 说明` 双按钮确认弹窗（取消 / 确认开启），说明 Unity 2022.3.62f3 Built-in Forward 局限、自研实现与 ~30% 功耗/拖影代价。
    3. 修复 `>100%` 照相模式在关特效 `standaloneTAA=1` 下直读裸 `superResRT` 绕过抗锯齿的缺陷：新增 `res_set_photo_source_rt` / `get_photo_capture_source_rt`，使快门开/关拍照优先读取融合后的 `hist_write`（日志标 `taaRT`），退出/销毁同步清空。
  - **升版与内测公告（`d65a94b`，经用户明确批准）**：`app/build.gradle.kts` 升版至 `1.0.7 Alpha 4`（`versionCode = 107140`）；本地未入库 `docs/BETA_ANNOUNCEMENT.md` 按单版增量纯文本格式更新为 `2026/12/24` `Alpha 4` 公告。
  - **`1.0.7 Alpha 4` 构建、三链核验与 `MEIZU_20` 装机实测** `[V]`：Release APK 已替换同步至 `安装包/Ala Mobile Tool 1.0.7 Alpha 4.apk`（SHA-256 `ceb9f5a8fcbc299804dcc29cdaab9bb2250de5cab4ba4fcf174718ec16cfc07f`，已清理旧顶层 `Alpha 3` 包），已安装至 `MEIZU_20`（`Success`），用户实机测试照相模式与抗锯齿确认效果通过。
- **经验固化已提交推送（`7a6d7c2`）** `[V]`：更新 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/README.md` §5，以及项目共享记忆 `render-resolution-and-aa-findings.md` 与 `MEMORY.md` 索引行（未增行，`161 行 / 23,270 B`）。
- **工作区**: 本文件与归档提交后 `main` 工作区 clean（`docs/BETA_ANNOUNCEMENT.md` 在 `.gitignore` 内）。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 5m 19s, 0 errors, 57 warnings / 5 hints)
APK 产物实证: classes.dex 命中 '1.0.7 Alpha 4 (107140)' / 'DirectTAA v1' / 'ala_taa_direct_v1.bundle'；
              libala-core.so 命中 'installed DirectTAA v1' / 'taaRT' / 'photo(shutter=off) captured'；
              assets/ala_taa_modern.bundle (29,078 B) UnityPy 回读 Shader = Hidden/AlaMobile/DirectTAAv1
MEIZU_20 装机: adb -s 192.168.50.142:5555 install -r --no-streaming -> exit 0 (Success, 1.367s)
```

## 3. 决策与理由
- **`DirectTAA v1` 选型 `v11 DirectTAAv9` 算法 + 保留零画质代价省电优化（而非 `v12 DirectTAAv10`），并以实验性三档 + 双按钮确认弹窗上线** `[V]`——用户实测确认 `v10` 虽降拖影但抗锯齿退化至接近 MSAA，而 `v9` 整体抗锯齿效果最佳；精简掉高开销/低收益的 SMAA/MSAA 档位并通过双按钮弹窗明示 Unity 管线局限与 ~30% 功耗代价。详见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` 与 memory `render-resolution-and-aa-findings`。
- **`res_hook` 独占分辨率/`superResRT`/`PresentCamera`/照相模式，`aa_hook` 通过协作接口共享并登记 `taaRT`** `[V]`——彻底避免重复 hook 与超采照相模式绕过 `DirectTAA`。
- **前序已拍板决策** `[?]`（继承）：`>100%` 照相模式直取 RT + GPU Linear→sRGB + 预 Y-flip；内测公告严格单版增量；赛道 GPU 池按需安全 `detach` + `IRDS.UI.sharedMaterialsManager`；同会话首次授权装机/部署/拉日志后默认续装；涂装市场短名与审核预览变动口径；128 槽双年代 GPU 池 + `non_readable` 全拦；双 TMP 强调位交换；比赛长度 `1 laps`；`Fix 6` `FLUSHER_ALLOWED` 门闩；涂装四态默认不修改与 `.aloc`；审核历史不可变事件表；EdgeOne L1 保活；`PADDOCK_VERSION_CODE=200151`；离线 DLC + 硬件 `SurfaceView` 开屏；`miuix 0.9.5-rc06`。

## 4. 失败的尝试 — 不要再试
- **本轮解耦与照相模式联动死路（详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4 #12）** `[V]`：
  - 在 `res_hook` 与 `aa_hook` 并存时重复 hook `applyChosenResolution` / 双建 `PresentCamera`，或在独立 `DirectTAA`（`standaloneTAA=1`）下让 `>100%` 照相模式直读裸 `superResRT` → 前者引发双重拦截与相机目标打架，后者拍到 `DirectTAA` 处理前的原始抖动帧导致静态照片几乎无抗锯齿。必须由 `res_hook` 独占并由 `aa_hook` 每帧经 `res_set_photo_source_rt(hist_write)` 登记 `taaRT`。不要再试。
- **前序照相模式与渲染分辨率/抗锯齿已否决（11 条，详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4 #1–#11）** `[?]`（继承）：快门开无翻转 Blit 进 `rt2`（被 `Hidden/MotionBlur/Apply` 翻倒图）或 5 张 `ARGBFloat` + C# 逐像素 `powf` 跑 200%（830 MB 显存+卡主线程）；裸指针跨帧缓存 RT/Camera（Boehm GC `SIGSEGV`）；`>100%` 超采不绑叠加相机（选车手黑屏）；借 `PostProcessLayer` / 漏 `HideFlags=61` / 仅 hook `Beautify.OnRenderImage`；Forward 开 `Depth|MotionVectors`（95 FPS / 6.25 W）；64-bit `DefaultHDR` + `PresentCamera Clear SolidColor`；TAA 9× `exp()` / 5-tap Catmull-Rom / `disocc`+`CAS 0.65` 退化；120 FPS 下企图将 3-Pass TAA 压回原生 1-Pass `4.18 W` 功耗。不要再试。
- **前序赛道涂装/NPatch/UI/音频/开屏/构建死路（详证见 `LIVERY_FAST_LOAD.md` §4、`LIVERY_DESIGN.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：配置更新全池 `Object.Destroy` + 空命名空间查 `sharedMaterialsManager`；仅 64 槽且只拦池内 `Apply` / 切年代无条件驱逐另一年代 / 双 TMP 不换 `fontStyle` / `GetRaceLengthSetting` 全返回 8 / `SigBypass` 前启 `LogFlusher` / 本地 `.jpg` 不查可读 / `LocalDisplayCutoutFixEnabled=true` / `TweenVolume.set_volume` 静音 `AudioSource` / 早期调 `apply_target_fps()` / 仅传 mip 0 / `unity.splash-enable=false` / 单 daemon `--max-workers=2`。不要再试。

## 5. 已知坑
- **`MEMORY.md` 索引处 `161 行 / 23,270 B`，紧邻 200 行 / 25 KB 加载上限** `[V]`（本会话 `wc -lc` 复核）——后续会话宜适时合并/归档过时历史条目，防止尾部记忆被截断。
- **200%（`4800×2160`）+ 游戏内开特效（`beautifyActive=1, dm=1`）+ `DirectTAA v1` 叠加时帧率跌至 `6.5–9.4 FPS`** `[V]`（`MEIZU_20` `pid=3935` 实机日志证实；关特效 `beautifyActive=0` 为 `44.3–50.6 FPS`，属 1037 万像素 + Beautify HDR 全套后处理 + Depth Pre-Pass 硬件负载极限）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[V]`（本会话初始化抽查复核）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **低内存（6–8 GB RAM）与 Android ≤10/12 机型尚未跨机型实测** `[?]`（继承）；其余归档参考：`.handoffs/20261224003146-handoff.md`、`.handoffs/20261223225254-handoff.md`、`.handoffs/20261223213116-handoff.md`。

## 6. 下一步（有序）
1. 由用户将 `安装包/Ala Mobile Tool 1.0.7 Alpha 4.apk` 与 `docs/BETA_ANNOUNCEMENT.md` 同步至内测群，跟进群内实测反馈（重点关注「抗锯齿覆盖（实验性）」`DirectTAA v1` 观感、发热/功耗、弹窗说明清晰度及高低分辨率/照相模式兼容性）。
2. 待用户决定下一阶段优先级：在 `OPD2413` 同步装机验收、删掉已合并的本地 `feat/aa-override` 分支、整理压缩 `MEMORY.md` 索引、收紧后端 `feedback-author`、下线 `sync-lsposed-mirror.yml`、改造其余 3 页顶栏透出，或推进 `DirectTAA v2` / `SteeringWheelUI` / `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 内测群 `1.0.7 Alpha 4` 发布后，下一步优先推进哪项（跟进内测反馈 / `OPD2413` 同步验收 / `MEMORY.md` 归并瘦身 / 清理已合并分支与 `sync-lsposed-mirror.yml` / 其余 3 页顶栏透出 / `feat/engine-sound` / `feat/camera-adjust`）？
