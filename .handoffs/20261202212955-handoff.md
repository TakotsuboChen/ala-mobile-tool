# HANDOFF — 读全文再开始干活

生成时间: 2026-11-30T20:57:20+08:00 · Git HEAD: `b973f26`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` @ `b973f26`（2026-11-30；功能切片 `f662989`、文档固化 `b973f26`、上一归档 `.handoffs/20261130205506-handoff.md`）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `b973f26`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §5
- 先读: [CLAUDE.md](CLAUDE.md)（按需读行段）、[docs/notes/HUD_HIDE_NOTES.md](docs/notes/HUD_HIDE_NOTES.md)、[README.md](README.md)

## 1. 当前目标
完成 HUD 隐藏态交互扩展：同步隐藏工具图标与近车位置指示箭头、空白 3 击恢复（保留调校） / 5 击切换位移 10× 速度（350ms 消歧、仅 Toast）、无范围上限的双指 3D 变焦与五区自由视角/机位调校、3 秒长按复位及退赛重开同步，完成 `MEIZU_20` 真机验收与全文档/记忆固化。**已全部完成并验收通过。**

## 2. 已验证状态 — 工作实际停在哪
- **功能代码切片实现与推送** [V]：`f662989`（`feat(overlay): 新增隐藏态空白恢复、6自由度相机调校与近车指示隐藏`）已推送 `origin/main`（9 files）。核心覆盖 `OffsetTable.kt`（18 项 `hud_hide` 偏移/字段含 `0x3C8L`）、`hud_hide_hook.h/.c`（Logic Scope + `localPosition`/`localRotation` 还原 + `ArrowsParent(Clone)`/`ArrowBackground(Clone)` 与 `+0x3C8` 增量追踪 + `g_session_epoch`）、`ala_core.c` / `NativeBridge.kt`、`ToolButtonView.kt`、`BlankTripleTapDetector.kt`（3/5 击 `350ms` 消歧）、`HudHiddenTouchDispatcher.kt`（双指无上限缩放、五区滑动、3s 长按、10× 移动倍速、离屏 `POINTER_UP` 护踏板）与 `OverlayManager.kt`。
- **Release 构建、APK 产物实证与真机验收** [V]：代码终稿后实跑 `./gradlew :app:lint && ./gradlew :app:assembleRelease` 退出码 `0`（[app-release.apk](app/build/outputs/apk/release/app-release.apk) 为 `11,441,707` B，`nm -D`/`strings`/`llvm-objdump` 与 `dexdump`/`grep -a` 均实证符号、常量及中文 Toast 已入包），无线 `adb` 安装至 `MEIZU_20`（`192.168.50.142:5555`）并由用户真机试跑全部功能确认「没问题」。
- **文档与项目记忆固化及推送** [V]：同步更新 [HUD_HIDE_NOTES.md](docs/notes/HUD_HIDE_NOTES.md)、[docs/README.md](docs/README.md)、[README.md](README.md) 与 [CLAUDE.md](CLAUDE.md)，随 `b973f26` 推送 `origin/main`；原子更新项目记忆 `unity-canvasgroup-for-runtime-hud-hide.md` 与 `ask-before-any-approach.md`（[MEMORY.md](~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md) 当前 `143 行 / 26,357 B`）。
- **工作区**：除待随本次 handoff 提交的归档 `.handoffs/20261130205506-handoff.md` 与本 `HANDOFF.md` 外干净。

### 测试/build 输出（当前 `b973f26` 全新 shell 实跑，含退出码）
```text
$ ./gradlew :app:lint
Command exited with code 0.
> Task :app:lintReportDebug
Lint found 72 warnings, 4 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 2m 6s
```

## 3. 决策与理由
- **Logic Scope + `localPosition`/`localRotation` 还原（无窄范围限制，FOV 护栏 `[0.5°, 178°]`）** [V]——避免全局改 `get_fieldOfView` 破坏天空/裁剪及 `SurfaceView` 缩放模糊/错位，以局部比对+`fabsf(quat_dot)` 免疫随车父移（详见 `HUD_HIDE_NOTES.md` §2–§3）。
- **近车指示 `ArrowsParent(Clone)` / `ArrowBackground(Clone)` 动态追补与 `+0x3C8` 直读** [V]——静态场景无此节点，须白名单+字段直读+隐藏期子节点数/指针增量监控覆盖赛中/联机创建。
- **空白 3 击（350ms 消歧）与 5 击切 10× 移动（仅 Toast）、长按 3 秒保留倍速、`g_session_epoch` 区分跨局** [V]——经用户 `ask_question` 三项定案：第 4 下落指即撤 3 击防抢断（停在 4 下不触发），仅再 5 击或退赛/重开归 `1×`；并存踏板时以离屏 `-10000f` 合成 `ACTION_POINTER_UP` 防止断油。

## 4. 失败的尝试 — 不要再试
- 对相机变焦/视角/位移硬设窄限幅（`0.6x~4.0x`、`±85°`、`±180°`、`±10m`） → 用户实测否决「不要限制范围啊」 [X]——仅对 FOV 保留 `[0.5°, 178°]` 透视奇点防除零与 `0.001x ~ 1000x` 浮点极值底线，具体经验已更新至 memory `ask-before-any-approach`。不要再试。
- 仅查静态场景树白名单隐藏近车位置指示 → `carModifier`/`CarSync` 运行时才向 `SafePanel` 挂载箭头导致漏隐 [X]——须同时读 `odometerHandler.arrowsParent`（`+0x3C8`）并监控隐藏期增量创建。不要再试。
- 在并存踏板按压时向 `wrapped` 派发整帧 `ACTION_CANCEL` → 切断同时按住的油门/刹车踏板 [X]——须逐指离屏 `ACTION_POINTER_UP` 撤出空白手指；且 `UnityPy` 查多 scene `.bundle` 必须按 `(assets_file, path_id)` 双键找 `RectTransform`（否则 `go.m_Transform` 为 `None` 且跨场景撞 ID）[X]。不要再试。
- 全局拦截 `Camera.get_fieldOfView` 返回逻辑值、对 `SurfaceView` 做 2D 缩放、`SetActive(false)` 隐 HUD、只隐 `TrackMap`、按名取 1 参 `GetComponent` [X]——均已在 `HUD_HIDE_NOTES.md` §4 证伪存档。不要再试。
- （继承自前序 handoff，未在本会话复测均标 `[?]`）：
  - 用 `schedule(DurationSeconds=360)` 墙钟定时器盲等 CI [?]（改 `gh run watch`）；纯文字超长图用 `LANCZOS` 量化 [?]；静态硬编码 4 条 DLC 白名单 / 删重开护栏开关解耦 / 手写帧数等待 `LoadYourAsyncScene` [?]；WSL2 `/usr/local/bin/adb` 省略 `</dev/null` 或 `install` 省略 `--no-streaming` + `wslpath -w` [?]（本会话全用规范命令顺利完成 [V]）；`PaddockGuide` 只改单节 / `tc_off && abs_off` 判金标 / `MobileDriverDetail` 限版本号 / `buildIndex`/`GetGPIndex` 判 8.1.0 / `LoadSequence` 单点挡 8.1.0 DLC / hook `set_CatalogRequestsTimeout` / Linux `DOTNET_ROLL_FORWARD` 跑 `Il2CppDumper` [?]。

## 5. 已知坑
- 项目记忆索引 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 为 `143 行 / 26,357 B` [V]——已超 25 KB 提醒阈值，后续加载有截断风险。
- `New Layout2` / `New Layout3`、2026 空力车 `OdometerClusterActiveAero` 及多人联网 `CarSync` 动态直挂箭头的三击与隐藏效果待后续真机逐项覆盖 [?]。
- [README.md](README.md) 中 `docs/images/settings-ui.gif` 仍为旧单页 UI 录屏 [?]。
- `8.1.0` 其余 3 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）暂停重开、弱网目录 10s 超时、`LAPscene` 识别及 `1.0.5` 全页 UI 走查待覆盖 [?]；其余历史项见 `.handoffs/20261117152346-handoff.md` 与 `../ala-mobile-paddock/HANDOFF.md` [?]。

## 6. 下一步（有序）
1. 如用户需要精简项目记忆索引 [MEMORY.md](~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md)，可核对并合并归档早先陈旧条目，使文件降至 25 KB 以内。
2. 如有需要，在用户授权下补充真机覆盖：`New Layout2..3` 与 2026 空力车隐藏 HUD、多人联机 `CarSync` 近车指示隐藏、`8.1.0` 其余 3 条 DLC 赛道重开与弱网超时测试。
3. 后续补录新版四页 UI 动图并替换 `docs/images/settings-ui.gif`。

## 7. 留给用户的开放问题
- 项目记忆索引 `MEMORY.md`（当前 `143 行 / 26,357 B`，超 25 KB 上限）是否需要安排一次合并精简？
- `New Layout2..3`、2026 空力车、多人 `CarSync` 近车指示及 `8.1.0` 其余 DLC 赛道是否需要后续安排专项真机测试？
- 是否已有计划录制新版界面动图替换 `docs/images/settings-ui.gif`？
