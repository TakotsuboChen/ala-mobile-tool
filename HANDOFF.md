# HANDOFF — 读全文再开始干活

生成时间: 2026-12-23T22:53:00+08:00 · Git HEAD: `184df22`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `184df22` (2026-12-23T22:53:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `184df22`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `a20fa26` `[V]`（本会话开头核验 clean，与 `origin/main` 同步）；线上 VPS `paddock-api:2.0.0-moddiff1` `[?]`（继承）
- 本地未推送实验分支: `feat/aa-override` @ `fa2af67` `[V]`、`feat/camera-adjust` @ `5d1f8cc` `[V]`、`feat/engine-sound` @ `b4c0bb1` `[V]`（本会话均经 `git branch -vv` 核验）
- 待重探的 `[?]`: 内测群 `1.0.7 Alpha 3` 实测反馈（含照相模式快门开/关高分辨率输出、去除照相模式 Logo、赛道涂装不黑车与覆盖渲染分辨率 50%–200%）；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + `1.0.7 Alpha 3`）与分辨率/照相模式验收；未来切回 `feat/aa-override` 续研 TAA 黄金平衡点 / `CopyTexture` / `SteeringWheelUI` 源头改线；低内存（6–8 GB RAM）与 Android ≤10/12 在 Grand Festival 下稳定性；Android 17（OnePlus `PKG110`）本地涂装复测；`NPatch-Sweep` 竞态；`paddock-api:2.0.0-moddiff1` 满 24h 运行；Xiaomi `M2105K81AC` 复核
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
逆向定位照相模式输出分辨率与覆盖渲染分辨率在 `>100%` 下脱节的根因，完成快门开/关全量对齐覆盖渲染分辨率与杂项「去除照相模式的 Logo」开关，升版至 `1.0.7 Alpha 3`（`107130`）、更新单版增量内测公告、构建校验并装机验收。本会话全部目标已达成，用户实测确认功能正常。

## 2. 已验证状态 — 工作实际停在哪
- **`main` 实际工作已提交推送（`b6ec287` + `596ac3b`）** `[V]`：
  - **照相模式输出分辨率对齐 & 去除右上角 Logo（`b6ec287`，`native/src/res_hook.c/.h` + `ala_core.c` + Kotlin 7 文件）**：
    1. `50%–100%` 沿用 `Screen.SetResolution` 透传；`101%–200%` 快门关（`CaptureScreenshotAsTexture` `0x33D42B8`）直取 `superResRT` 经 GPU Linear→sRGB 输出同等超采分辨率 `RGBA32` `Texture2D`。
    2. `101%–200%` 快门开（`CaptureMotionBlurScreenshot.MoveNext` `0x18D54C4`）在 State 0 将 RT 升级至超采尺寸（优先 `ARGBHalf`、`tempScene` `1×1` 占位），`CaptureScreenshotIntoRenderTexture`（`0x33D4330`）以 `CommandBuffer.Blit_Texture_Injected(scale=(1,-1), offset=(0,1))` 预翻 Y 轴抵消 `Hidden/MotionBlur/Apply` 的 `uv.y = 1.0 - uv.y`，收尾处拦截 `Camera.set_targetTexture` + `NativeGallery.SaveImageToGallery` 以 GPU Linear→sRGB 取代千万次 CPU `GetPixel`/`powf`/`SetPixel`。
    3. 杂项页「覆盖渲染分辨率」下方新增「去除照相模式的 Logo」（`隐藏右上角的 ALA MOBILE 标志`，默认关，`hide_photo_mode_logo`），实时控制 `ReplayUIHandling.gameLogo`（`SafePanelReplay/Watermark`，`+0x58`）显隐；未开启且 `>100%` 时按 `RectTransform.GetWorldCorners` 与 `Graphic.m_Color` 合成右上角标志。
  - **升版与内测公告（`596ac3b`，经用户明确批准）**：`app/build.gradle.kts` 升版至 `1.0.7 Alpha 3`（`versionCode = 107130`）；本地未入库 `docs/BETA_ANNOUNCEMENT.md` 已按单版增量写法更新为仅列 `Alpha 3` 两项改动。
  - **`1.0.7 Alpha 3` 构建、产物核验与 `MEIZU_20` 装机实测** `[V]`：Release APK 已替换同步至 `安装包/Ala Mobile Tool 1.0.7 Alpha 3.apk`（SHA-256 `3c463f23873c0f98ce8ec207279477b7158ddc993eec04fb35a120f48b4ea52b`，已清理旧顶层 `Alpha 2` 包），已安装至 `MEIZU_20`（`Success`），用户实机测试确认功能正常。
- **经验固化已提交推送（`184df22`）** `[V]`：更新 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/README.md` §5，以及项目记忆 `render-resolution-and-aa-findings.md`、`qq-group-announcement-style.md`（追加第 8 条单版增量口径，未增加 `MEMORY.md` 行数）。
- **工作区**: 本文件与归档提交后 `main` 工作区 clean（`docs/BETA_ANNOUNCEMENT.md` 在 `.gitignore` 内）。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 7m 1s, 0 errors, 57 warnings / 5 hints)
APK 产物实证: classes.dex 命中 '1.0.7 Alpha 3 (107130)' / 'hide_photo_mode_logo'；libala-core.so 命中全部 7 条照相模式与去 Logo 日志指纹
MEIZU_20 装机: adb -s 192.168.50.142:5555 install -r --no-streaming -> exit 0 (Success, 0.249s)，用户实机验收通过
```

## 3. 决策与理由
- **`>100%` 照相模式直取 `superResRT` + GPU Linear→sRGB + 预 Y-flip（而非放任走 Backbuffer 或跑原版 C# 千万次循环）** `[V]`——支持 50%–200% 任意连续倍率精确对齐，同时避免 200% 快门拍照 830 MB 显存尖峰与主线程十几秒卡顿。详情见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` 与 memory `render-resolution-and-aa-findings`。
- **内测公告严格按单版增量撰写（不合并上一已发版本条目）** `[V]`——用户纠正 Alpha 3 公告仅写 Alpha 3 相对 Alpha 2 的变更；已固化至 memory `qq-group-announcement-style`。
- **前序已拍板决策** `[?]`（继承）：赛道 GPU 池按需安全 `detach` + `IRDS.UI.sharedMaterialsManager`；抗锯齿暂存 `feat/aa-override`、`main` 保留 50%–200% 覆盖渲染分辨率与新杂项图标；同会话首次授权装机/部署/拉日志后默认续装；涂装市场短名与审核预览变动口径；128 槽双年代 GPU 池 + `non_readable` 全拦；双 TMP 强调位交换；比赛长度 `1 laps`；`Fix 6` `FLUSHER_ALLOWED` 门闩；涂装四态默认不修改与 `.aloc`；审核历史不可变事件表；EdgeOne L1 保活；`PADDOCK_VERSION_CODE=200151`；离线 DLC + 硬件 `SurfaceView` 开屏；`miuix 0.9.5-rc06`。

## 4. 失败的尝试 — 不要再试
- **本轮照相模式超清死路（详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4 #11）** `[V]`：
  - 快门开启路径直接把 `superResRT` 无翻转 `Graphics.Blit` 进 `rt2`，或保留原版 5 张 `ARGBFloat` RT + C# 逐像素 `GetPixel`/`powf`/`SetPixel` 跑 200% → 前者会被 `Hidden/MotionBlur/Apply` 无条件 `uv.y = 1.0 - uv.y` 翻成倒图，后者 200% 下占 ~830 MB 显存并卡死主线程。不要再试。
- **前序赛道涂装变黑根因已证伪死路（详证见 `docs/notes/LIVERY_FAST_LOAD.md` §4）** `[?]`（继承）：配置更新/广播时在场景刷新前全池 `Object.Destroy` + 用空命名空间 `""` 查找 `sharedMaterialsManager` → `smm=0` 且在用车身纹理当场销毁变纯黑。不要再试。
- **前序渲染分辨率与抗锯齿已否决（10 条，详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4）** `[?]`（继承）：裸指针跨帧缓存 RT/Camera（Boehm GC `SIGSEGV`）；`>100%` 超采不绑叠加相机（车手选择黑屏）；借 `PostProcessLayer` / 漏 `HideFlags=61` / 仅 hook `Beautify.OnRenderImage`；Forward 开 `Depth|MotionVectors`（95 FPS / 6.25 W）；64-bit `DefaultHDR` + `PresentCamera Clear SolidColor`；TAA 9× `exp()` / 5-tap Catmull-Rom / `0.94/0.87` 宽锁拖影与 `disocc`+`CAS 0.65` 退化；120 FPS 下企图将 3-Pass TAA 压回原生 1-Pass `4.18 W` 功耗。不要再试。
- **前序涂装/NPatch/UI/音频/开屏/构建死路（详证见 `LIVERY_FAST_LOAD.md` §4、`LIVERY_DESIGN.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：仅 64 槽且只拦池内 `Apply` / 切年代无条件驱逐另一年代 / 双 TMP 不换 `fontStyle` / `GetRaceLengthSetting` 全返回 8 / `SigBypass` 前启 `LogFlusher` / 本地 `.jpg` 不查可读 / `LocalDisplayCutoutFixEnabled=true` / `TweenVolume.set_volume` 静音 `AudioSource` / 早期调 `apply_target_fps()` / 仅传 mip 0 / `unity.splash-enable=false` / 单 daemon `--max-workers=2`。不要再试。

## 5. 已知坑
- **`MEMORY.md` 索引仍处 `161 行 / 23,285 B`，紧邻 200 行 / 25 KB 加载上限** `[V]`（本会话 `wc -lc` 复核）——后续会话宜适时合并/归档过时历史条目，防止尾部记忆被截断。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话开头读源码复核）。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **低内存（6–8 GB RAM）与 Android ≤10/12 机型尚未跨机型实测** `[?]`（继承）；其余继承注意项详见 `.handoffs/20261223225254-handoff.md`。
- **归档参考**: `.handoffs/20261223225254-handoff.md`、`.handoffs/20261223213116-handoff.md`、`.handoffs/20261223205849-handoff.md`。

## 6. 下一步（有序）
1. 由用户将 `安装包/Ala Mobile Tool 1.0.7 Alpha 3.apk` 与 `docs/BETA_ANNOUNCEMENT.md` 同步至内测群，跟进群内实测反馈（重点关注照相模式快门开/关高分辨率输出、去除照相模式 Logo、赛道涂装稳定性与覆盖渲染分辨率 50%–200%）。
2. 待用户决定下一阶段优先级：在 `OPD2413` 同步装机验收、切回 `feat/aa-override` 深挖 TAA 平衡点 / 方向盘 `SteeringWheelUI` 源头改线，或处理前序待定项（整理压缩 `MEMORY.md` 索引、收紧后端 `feedback-author`、下线 `sync-lsposed-mirror.yml`、改造其余 3 页顶栏透出、推进 `feat/engine-sound` / `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 内测群 `1.0.7 Alpha 3` 发布后，下一步优先推进哪项（抗锯齿分支续研 / `OPD2413` 同步验收 / `MEMORY.md` 归并瘦身 / 收紧后端 `feedback-author` 与清理 `sync-lsposed-mirror.yml` / 其余 3 页顶栏透出）？
