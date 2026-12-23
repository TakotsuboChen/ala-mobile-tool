# HANDOFF — 读全文再开始干活

生成时间: 2026-12-23T21:31:30+08:00 · Git HEAD: `5b8c538`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `5b8c538` (2026-12-23T21:31:30+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `5b8c538`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `a20fa26` `[V]`（本会话核验 clean，与 `origin/main` 同步）；线上 VPS `paddock-api:2.0.0-moddiff1` `[?]`（继承）
- 本地未推送实验分支: `feat/aa-override` @ `fa2af67` `[V]`、`feat/camera-adjust` @ `5d1f8cc` `[V]`、`feat/engine-sound` @ `b4c0bb1` `[V]`（本会话均经 `git branch -vv` 核验）
- 待重探的 `[?]`: 内测群 `1.0.7 Alpha 2` 实测反馈（含 OnePlus `PJZ110` 复测赛道涂装不黑车 + 覆盖渲染分辨率 50%–200%）；未来切回 `feat/aa-override` 续研 TAA 黄金平衡点 / `CopyTexture` / `SteeringWheelUI` 源头改线；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + `1.0.7 Alpha 2`）与分辨率覆盖验收；低内存（6–8 GB RAM）与 Android ≤10/12 在 Grand Festival 下稳定性；Android 17（OnePlus `PKG110`）本地涂装复测；`NPatch-Sweep` 竞态；`paddock-api:2.0.0-moddiff1` 满 24h 运行；Xiaomi `M2105K81AC` 复核
- 先读: `CLAUDE.md`（按索引）、`docs/notes/LIVERY_FAST_LOAD.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`

## 1. 当前目标
定位并根治用户反馈的「赛道中涂装有时会消失变纯黑」问题，完成 `MEIZU_20` 实机赛道非涂装配置同步与热换装闭环验证，更新内测公告并将模块升版至 `1.0.7 Alpha 2`（`107120`）、构建校验、同步 `安装包/` 与装机。本会话全部目标已达成。

## 2. 已验证状态 — 工作实际停在哪
- **`main` 实际工作已提交推送（`1da4d61` + `9e89b15`）** `[V]`：
  - **赛道涂装变黑根治与赛道热换装打通（`1da4d61`，`native/src/livery_hook.c`）**：
    1. 修复 `ensure_unity_scene_api()` 中 `sharedMaterialsManager` 命名空间缺失（8.1.0 位于 **`IRDS.UI`** 而非 `""`），优先查 `("IRDS.UI", "sharedMaterialsManager")` 回落 `""`，日志输出 `smm=%d`。
    2. 废弃配置同步/广播时的暴力全池 `Object.Destroy`（`gpu_pool_clear_all_on_unity_main`），改为 `gpu_pool_prune_stale_on_unity_main()` + `gpu_pool_detach_slot_on_unity_main()` 精准按需解绑：未变更在用纹理原地保留，变更/移除/磁盘覆写槽位仅移出池、恢复 `HideFlags.None` 并释放 `GCHandle`，交由随后游戏自身 `Destroy` 或切场景 `UnloadUnusedAssets` 回收显存，杜绝把仍在渲染的车体砸黑。
    3. `sync_configs_locked()` 按表 `memcmp` 实际差异判定 `changed`，表未变时仅轻量 `prune` 检测原地覆写。
  - **升版与内测公告（`9e89b15`，经用户明确批准）**：`app/build.gradle.kts` 升版至 `1.0.7 Alpha 2`（`versionCode = 107120`）；本地未入库 `docs/BETA_ANNOUNCEMENT.md` 已同步更新为仅更新模块 `Ala Mobile Tool 1.0.7 Alpha 2`（游戏包维持 `Ala Mobile Pro 8.1.0 Fix 6` 未动）。
  - **`MEIZU_20` 实机日志与视觉验收通过** `[V]`（`pid=22153`）：`scene API resolved (ready=1, smm=1, cm_off=104/480/744)`；赛道内 4 次非涂装配置同步全部 `diff=0` 零清池；赛道中途换装 `LIVERY_UPDATE` 触发 `GPU texture pool pruned (detached=1 kept=83)` → 仅重传 `id=11` → `live scene refreshed (... smm=1 ... cm=1 ...)`，用户确认画面已实时换装且正常。
  - **`1.0.7 Alpha 2` 构建、产物核验与装机实证** `[V]`：Release APK 已替换同步至 `安装包/Ala Mobile Tool 1.0.7 Alpha 2.apk`（SHA-256 `b9749e06a35f9c7484c4771440cd5d548686df84329464c339908c546f4789c6`，已清理旧顶层 `Alpha 1` 包），并已续装至 `MEIZU_20`（`Success`）。
- **经验固化已提交推送（`5b8c538`）** `[V]`：更新 `docs/notes/LIVERY_FAST_LOAD.md`（升级 v3.3 补齐赛道变黑根因/实证/已否决项/升级清单）、`docs/README.md` §5，以及项目记忆 `livery-fast-load-gpu-pool.md`、`dont-invent-user-intent-or-state.md`（同步精简 `MEMORY.md` 钩子，行数维持 161 行不增长）。
- **工作区**: 本文件与归档提交后 `main` 工作区 clean（`docs/BETA_ANNOUNCEMENT.md` 在 `.gitignore` 内）。

### 测试/build 输出（本次实跑，含退出码）
```
./gradlew :app:assembleRelease :app:lint -> exit 0 (BUILD SUCCESSFUL in 6m 3s, 0 errors, 57 warnings / 5 hints)
APK 产物实证: classes.dex 命中 '1.0.7 Alpha 2 (107120)'；libala-core.so 命中 'IRDS.UI' / 'GPU texture pool pruned (detached=%d kept=%d)' / 'scene API resolved (ready=%d, smm=%d, ...)'，零 'GPU texture pool cleared'
MEIZU_20 装机: adb -s 192.168.50.142:5555 install -r --no-streaming -> exit 0 (Success)
```

## 3. 决策与理由
- **GPU 池配置失效采用“按需安全 `detach`”而非“先全池 `Object.Destroy`”** `[V]`——即使未来出现未被 8 个刷新函数覆盖的渲染对象，解除池保护并恢复 `HideFlags.None` 后仍能完好渲染而不黑车，已被替换的纹理则由游戏随后的 `Destroy` 立即回收显存，未变纹理原地复用零卡顿。否决方案：刷新前全池 `Object.Destroy`，已实证导致赛道中车体瞬间变纯黑。
- **升版至 `1.0.7 Alpha 2`（`107120`），内测公告仅通知更新模块** `[V]`——今日 `01:16` 已发布过 `1.0.7 Alpha 1` + `Ala Mobile Pro 8.1.0 Fix 6`，其后仅模块更新 3 项实质内容（`b152b15`、`74ca2fc`、`1da4d61`），游戏包未变。
- **前序已拍板决策** `[?]`（继承）：抗锯齿暂存 `feat/aa-override`、`main` 保留 50%–200% 覆盖渲染分辨率（文案 `分辨率：`）与新杂项图标；同会话首次授权装机/部署/拉日志后默认续装；涂装市场短名与审核预览变动口径；128 槽双年代 GPU 池 + `non_readable` 全拦；双 TMP 强调位交换；比赛长度 `1 laps`；`Fix 6` `FLUSHER_ALLOWED` 门闩；涂装四态默认不修改与 `.aloc`；审核历史不可变事件表；EdgeOne L1 保活；`PADDOCK_VERSION_CODE=200151`；离线 DLC + 硬件 `SurfaceView` 开屏；`miuix 0.9.5-rc06`。

## 4. 失败的尝试 — 不要再试
- **本轮赛道涂装变黑根因已证伪死路（详证见 `docs/notes/LIVERY_FAST_LOAD.md` §4）** `[V]`：
  - 配置更新/广播时在场景刷新前全池 `Object.Destroy` + 用空命名空间 `""` 查找 `sharedMaterialsManager` → `smm=0` 刷新失效且在用车身纹理当场销毁变纯黑。不要再试。
- **前序渲染分辨率与抗锯齿已否决（10 条，详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4）** `[?]`（继承）：裸指针跨帧缓存 RT/Camera（Boehm GC `SIGSEGV`）；`>100%` 超采不绑叠加相机（车手选择黑屏）；借 `PostProcessLayer` / 漏 `HideFlags=61` / 仅 hook `Beautify.OnRenderImage`；Forward 开 `Depth|MotionVectors`（95 FPS / 6.25 W）；64-bit `DefaultHDR` + `PresentCamera Clear SolidColor`；TAA 9× `exp()` / 5-tap Catmull-Rom / `0.94/0.87` 宽锁拖影与 `disocc`+`CAS 0.65` 退化；120 FPS 下企图将 3-Pass TAA 压回原生 1-Pass `4.18 W` 功耗。不要再试。
- **前序涂装/NPatch/UI/音频/开屏/构建死路（详证见 `LIVERY_FAST_LOAD.md` §4、`LIVERY_DESIGN.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：仅 64 槽且只拦池内 `Apply` / 切年代无条件驱逐另一年代 / 双 TMP 不换 `fontStyle` / `GetRaceLengthSetting` 全返回 8 / `SigBypass` 前启 `LogFlusher` / 本地 `.jpg` 不查可读 / `LocalDisplayCutoutFixEnabled=true` / `TweenVolume.set_volume` 静音 `AudioSource` / 早期调 `apply_target_fps()` / 仅传 mip 0 / `unity.splash-enable=false` / 单 daemon `--max-workers=2`。不要再试。

## 5. 已知坑
- **`MEMORY.md` 索引仍处 `161 行 / ~23.3 KB`，紧邻 200 行 / 25 KB 加载上限** `[V]`——后续会话宜适时合并/归档过时历史条目，防止尾部记忆被截断。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **低内存（6–8 GB RAM）与 Android ≤10/12 机型尚未跨机型实测** `[?]`（继承）；其余继承注意项详见 `.handoffs/20261223213116-handoff.md`。
- **归档参考**: `.handoffs/20261223213116-handoff.md`、`.handoffs/20261223205849-handoff.md`、`.handoffs/20261223122848-handoff.md`。

## 6. 下一步（有序）
1. 由用户将 `安装包/Ala Mobile Tool 1.0.7 Alpha 2.apk` 与 `docs/BETA_ANNOUNCEMENT.md` 同步至内测群，跟进群内实测反馈（重点关注赛道切出不再变黑、赛道实时换装与覆盖渲染分辨率 50%–200%）。
2. 待用户决定下一阶段优先级：在 `OPD2413` 同步装机验收、切回 `feat/aa-override` 深挖 TAA 平衡点 / 方向盘 `SteeringWheelUI` 源头改线，或处理前序待定项（下线 `sync-lsposed-mirror.yml`、收紧后端 `feedback-author`、改造其余 3 页顶栏透出、推进 `feat/engine-sound` / `feat/camera-adjust`、整理压缩 `MEMORY.md`）。

## 7. 留给用户的开放问题
- 内测群 `1.0.7 Alpha 2` 发布后，下一步优先推进哪项（抗锯齿分支续研 / `OPD2413` 同步验收 / 清理 `sync-lsposed-mirror.yml` 与后端 `feedback-author` / 其余 3 页顶栏透出 / `MEMORY.md` 归并瘦身）？
