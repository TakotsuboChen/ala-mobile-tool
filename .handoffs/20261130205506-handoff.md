# HANDOFF — 读全文再开始干活

生成时间: 2026-11-29T18:07:18+08:00 · Git HEAD: `6c5b6a0`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` @ `6c5b6a0`（2026-11-29T18:07:18+08:00；功能切片 `24f13f0`、文档固化 `6c5b6a0`、上一归档 `.handoffs/20261129180718-handoff.md`）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `6c5b6a0`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §5
- 先读: [CLAUDE.md](CLAUDE.md)（按需读相关行段）、[docs/notes/HUD_HIDE_NOTES.md](docs/notes/HUD_HIDE_NOTES.md)、[README.md](README.md)

## 1. 当前目标
为工具图标实现「快速三击隐藏/显示游戏内自带 UI 与 HUD」（8.1.0 全 20 条官方赛道单局有效），完成构建验证与 `MEIZU_20` 真机验收，并固化工程笔记、项目记忆与 [README.md](README.md) 现状。**已全部完成并验收通过。**

## 2. 已验证状态 — 工作实际停在哪
- **三击隐藏游戏 UI/HUD 功能实现与推送** [V]：`24f13f0`（`feat(overlay): 新增快速三击工具图标隐藏/显示游戏内 UI 与 HUD`）已推送 `origin/main`（9 files changed）。覆盖 `OffsetTable.kt`（6 个 8.1.0 偏移/字段）、`native/src/hud_hide_hook.h`（46 行）/ `hud_hide_hook.c`（618 行）、`NativeBridge.kt` / `ala_core.c`（`initHudHide`/`toggleGameHud`）、`AlaMobileModule.kt`（15s 延迟块初始化）、`ToolButtonView.kt`（`<= 400ms` 三击且前 2 击保 0ms 响应）与 `OverlayManager.kt`（`CONTEXT_CLICK` 触感 + `hudToast`）。
- **构建、Lint 与真机验收** [V]：代码改动后实跑 `./gradlew :app:lint && ./gradlew :app:assembleRelease` 退出码 `0`（`app/build/outputs/apk/release/app-release.apk` 为 `11,441,707` B，`nm -D` 与 `classes.dex` 已核验新符号/文案），无线 `adb` 安装至 `MEIZU_20` 并由用户真机试跑验收通过；文档收口后在洁净 shell 复跑 `./gradlew :app:lint` 退出码 `0`。
- **工程笔记、文档索引、README 与项目记忆固化** [V]：新建 [docs/notes/HUD_HIDE_NOTES.md](docs/notes/HUD_HIDE_NOTES.md)，同步 [docs/README.md](docs/README.md) §5 索引、[README.md](README.md) 现状表与 [CLAUDE.md](CLAUDE.md) `Files to Know`，随 `6c5b6a0` 推送 `origin/main`；写入项目记忆 `unity-canvasgroup-for-runtime-hud-hide.md`（当前项目索引 [MEMORY.md](~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md) 为 `143 行 / 26,367 B`）。
- **工作区**：除待随下一切片单独提交的 `.handoffs/20261129180718-handoff.md` 与本 `HANDOFF.md` 外完全干净。

### 测试/build 输出（本会话文档收口后实跑，含退出码）
```text
$ ./gradlew :app:lint
Command exited with code 0.
> Task :app:lintReportDebug
Lint found 72 warnings, 4 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 1m 32s
```

## 3. 决策与理由
- **采用 `UnityEngine.CanvasGroup`（`alpha=0, interactable=false, blocksRaycasts=false`）隐藏 HUD** [V]——避免游戏在倒计时/维修站/回放切换时 `SetActive(true)` 刷回控件，不中断仪表与小地图每帧更新，并与管理原生踏板的 `hide_pedals_hook.c` 正交（详见 [HUD_HIDE_NOTES.md](docs/notes/HUD_HIDE_NOTES.md) §1–§3）。
- **`ToolButtonView` 保留 0ms 单击并在第 3 击跳过 `performClick()`** [V]——零单击延迟且三击结束后模块悬浮窗自动回到原始显隐态；手势为内置固定交互（无设置开关），按单局 `odometerHandler` 生命周期重置，不侵入红绿灯/逆行/进站/离合/转向/暂停/结算界面。

## 4. 失败的尝试 — 不要再试
- 对游戏 HUD 调用 `GameObject.SetActive(false)` → 被倒计时唤醒 `PauseButton`/切 `SafePanel` 刷回、中断仪表与小地图更新并与 `hide_pedals_hook` 冲突 [X]（详 [HUD_HIDE_NOTES.md](docs/notes/HUD_HIDE_NOTES.md) §4）。不要再试。
- 仅隐藏 `TrackMap` 节点本身 → 父节点 `SafePanel/Image` 残留空框与 `Mask` 背景 [X]——须检测 `"Image"` 子树含 `TrackMap` 后隐藏父节点。不要再试。
- 用 `il2cpp_class_get_method_from_name(klass, "GetComponent", 1)` 解析组件查询 → 与 `GetComponent(String)` 同为 1 参引发重载歧义 [X]——必须直 bind `GetComponent(System.Type)` RVA（8.1.0: `0x332DFFC`）并校验证明返回值类型（见项目记忆 `unity-canvasgroup-for-runtime-hud-hide`）。不要再试。
- （继承自前序交接，未在本会话复测均标 `[?]`）：
  - 用 `schedule(DurationSeconds=360)` 墙钟定时器盲等 GitHub Actions CI [?]——应改用 `gh run watch <run_id> --exit-status`。不要再试。
  - 对纯文字超长图用 `LANCZOS` 缩分辨率或通用量化 [?]——应按高频 Top-256 精确原色直建调色板。不要再试。
  - 静态硬编码 4 条 DLC 赛道白名单 [?]（见 `docs/notes/DLC_GUARD_NOTES.md` §4）。不要再试。
  - 把重开闪退护栏绑进 `enableFixDlcStuck` 开关 [?]。不要再试。
  - 手写状态机改 `LoadYourAsyncScene` 等待帧数 [?]——应走 Addressables `m_UnloadingBundles` 互锁。不要再试。
  - WSL2 `/usr/local/bin/adb` 省略 `</dev/null` 或对 `install` 用相对路径 + streaming [?]——须加 `</dev/null`、`--no-streaming` 与 `wslpath -w`。不要再试。
  - 仅改 `PaddockGuide` 第 5 节金标未同步改第 4 节；只看 `tc_off && abs_off` 判零辅助 / `MobileDriverDetail` 限 `*latestVer` 查 `records`；`buildIndex`/`GetGPIndex` 用于 `8.1.0` 赛道；单凭 `LoadSequence` 挡 `8.1.0` DLC 卡加载；hook 8 字节 `set_CatalogRequestsTimeout`；WSL2 Linux `Il2CppDumper` 用 `DOTNET_ROLL_FORWARD=Major`（须走 Windows `dotnet`）[?]。

## 5. 已知坑
- 项目记忆索引 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 为 `143 行 / 26,367 字节` [V]（本会话 `wc -l -c` 复测）——已超 25 KB 提醒阈值，后续加载可能截断超限部分。
- `New Layout2` / `New Layout3` 操作按钮及 2026 主动空力车 `OdometerClusterActiveAero` 在多条赛道的三击逐项遮蔽效果尚未真机逐个复核 [?]——依赖默认布局实机验收与 8.1.0 全 20 赛道场景树分析。
- [README.md](README.md) 中的 `docs/images/settings-ui.gif` 仍为旧单页 UI 录屏 [?]——按用户决定暂留，待日后补录替换。
- `8.1.0` 其余 3 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）暂停重开、弱网 `QueueRequest timeout=10s`、`LAPscene` 识别及 `1.0.5` 全页 UI 走查尚未逐条实机覆盖 [?]——依赖后续授权实测。
- 继承待收尾项（详 `.handoffs/20261117152346-handoff.md` & `../ala-mobile-paddock/HANDOFF.md`）[?]：`DriverScreen` 是否同构需要类似 `NavEntry` 级 ViewModel（无需求前不主动动）；`cacheKey=avatarUrl`、`AVATAR_SIDE=256` 双处对齐等。

## 6. 下一步（有序）
1. 如需精简项目记忆索引 [MEMORY.md](~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md)，先核对各主题文件后合并归档陈旧条目，使其回到 25 KB 以内。
2. 如有需要，在用户明确授权下安排真机覆盖：`New Layout2`/`New Layout3` 与 2026 主动空力车三击隐藏、`Singapore`/`NewMelbourne`/`BarcellonaNew` 重开、`LAPscene` 识别、弱网目录 10s 超时与全页 UI 走查。
3. 后续补录新版四页 UI 动图后替换 `docs/images/settings-ui.gif`。

## 7. 留给用户的开放问题
- 项目记忆索引 `MEMORY.md`（当前 `143 行 / 26,367 B`，超 25 KB 上限）是否需要安排一次合并精简？
- `New Layout2`/`New Layout3` 与 2026 空力车三击隐藏，及 `8.1.0` 其余 3 条 DLC 赛道重开/弱网超时是否需要后续安排真机逐项复核？
- 是否已有计划录制新版界面图替换 `docs/images/settings-ui.gif`？
