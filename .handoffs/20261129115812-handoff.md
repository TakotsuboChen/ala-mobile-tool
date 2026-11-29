# HANDOFF.md — 会话交接快照

> 时间：2026-11-29T10:36:23+08:00 ｜ 分支：`main`（最近提交与推送基准作参考：`f5a2646`，含前序代码修复 `5c8dc35`）
> 上一归档：`.handoffs/20261129103623-handoff.md`
> 接手校验：新会话请先运行 `git status --porcelain` 与 `git log --oneline -5`，若与本快照不一致，**以实际 `git` 输出为准**。

## 1. Goal（本次会话核心产出）

定位并修复 Ala Mobile `8.1.0` (`200151`) 新增 4 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`、`Miami`）在暂停菜单点击「重新开始」时必现的原版 `SIGTRAP` 闪退，同时修复模块诊断日志中的两处缺陷，并将全部逆向根因与工程方案固化进仓库 `docs/` 与双端共享记忆。

## 2. Current State（当前已验证状态）

- **代码与构建 [V]**：
  - 核心代码修复已提交并推送（`5c8dc35`）：`OffsetTable.kt`、`NativeBridge.kt`、`ala_core.c`、`dlc_guard_hook.h`、`dlc_guard_hook.c`、`crash_hook.c`、`hide_pedals_hook.c`。
  - 修复后执行 `./gradlew :app:lint :app:assembleRelease` 退出码 `0`（`BUILD SUCCESSFUL in 2m 47s`，80 actionable tasks；72 warnings，4 hints，0 errors）。
  - Release 产物校验 `app/build/outputs/apk/release/app-release.apk`（`11,425,347` 字节）：`libala-core.so` 导出 10 参 `initDlcGuard`（DEX 签名 `ZJJJJJJJ`）及对应 hook 字符串。
  - `app/src/test` 无单元测试文件；本次构建与实机验证均发生在 `5c8dc35` 同批代码定型之后，后续仅修改纯 Markdown 文档（`f5a2646`）。
- **实机验证 [V]**：
  - 已通过 `adb install --no-streaming -r`（`</dev/null`，`0.490s`）装机至 `MEIZU 20`（`192.168.50.142:5555`），冷启动实测后用户反馈「修好了，查看日志」。
  - `ala_tool_native.log`（`pid=29196`）实证：`GameDatabase.RegisterTrackDLC` (`0x72dc2d5864`) 与 `Application.CanStreamedLevelBeLoaded` (`0x72ddb00688`) 挂钩成功；捕获 `Singapore`/`NewMelbourne`/`BarcellonaNew`/`Miami`（`total=1..4`）；`Miami` 暂停重开时命中 `CanStreamedLevelBeLoaded('Miami')=true -> false (route via Addressables)` 并正常加载 `.bundle`；`ala_tool_crash_native.log` 无新增崩溃；`hide_pedals` 打印非空 `invoke=0x72dbe77544`。
- **知识固化与记忆 [V]**：
  - 文档沉淀切片已提交推送（`f5a2646`）：`docs/TECHNICAL_ANALYSIS.md`（追加 §5 及附录 G/H）、`docs/notes/DLC_GUARD_NOTES.md`（追加 DLC 重开常驻防护与顺带诊断修复）、`docs/README.md` §5 索引、`CLAUDE.md`。
  - 全局规则更新 `~/.claude/CLAUDE.md`（WSL2 `</dev/null` + `timeout` adb 约定）；项目记忆新增 `dlc-restart-canstreamed-race.md`（注意：`dual-cli-sync` 提示当前项目 `MEMORY.md` 达 `142 行 / 26109 B`，接近 25KB 上限）。
- **工作区与远端**：无未验证遗留代码改动，仅剩本次交接快照等待收尾提交推送。

## 3. Key Decisions（关键设计与架构依据）

- **引擎根因 `[V]`**（详载 [TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md) §5）：`odometerHandler.ResetRace()` 重载场景后，`loaderHandler.<LoadYourAsyncScene>d__8.MoveNext()` 触发 `Addressables.Release` (`AssetBundle.UnloadAsync(true)`) 却只等一帧 `WaitForEndOfFrame()` 就调用唯一调用点 `Application.CanStreamedLevelBeLoaded` (`0x17F01FC`)；此时旧 bundle 未卸载完仍返 `true`，误分支进 `LoadBuiltInScene()`，与 `Loading.Preload` 卸载竞争导致 `CachedReader` 报 `[Position out of bounds!]` 并 `SIGTRAP`。
- **模块拦截选型 `[V]`**（详载 [DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)）：
  - 在 `AlaMobileModule.kt` 早期 `doPackageReadyDeferred` 无条件安装并常驻开启 `GameDatabase.RegisterTrackDLC` (`0x1AB9864`) + `Application.CanStreamedLevelBeLoaded` (`0x32E4688`)，**独立于 `enableFixDlcStuck` 开关**，确保关掉开屏卡加载保护也不会暴露原版重开闪退。
  - 动态提取 `TrackDLCManifest.tracks` 的 UTF-16 `sceneName`（`DLC_SCENE_MAX=32`）并以原生 `false` 补充兜底，无需硬编码赛道列表即可自动覆盖未来新增 DLC 赛道。
- **诊断修复 `[V]`**：`crash_hook.c` 抽出 `parse_hex_uintptr()` 支持小写 `'a'..'f'`（修复 `/proc/self/maps` `located=0`）；`hide_pedals_hook.c` 将 `crash_hook_register("hidePedals.invoke", ...)` 移至 `resolve_il2cpp_runtime_api()` 获取非空地址后。

## 4. Failed Approaches（已证伪死路，严禁复犯）

- **静态硬编码 4 条 DLC 赛道白名单 `[X]`**：游戏扩充 DLC 赛道即失效；应始终动态采集 `RegisterTrackDLC`。
- **把重开闪退护栏绑进 `enableFixDlcStuck` 开关 `[X]`**：卡加载超时开关关闭时会导致游戏原生重开崩溃回归。
- **手写状态机改 `LoadYourAsyncScene` 等待帧数 `[X]`**：各机型 `UnloadAsync(true)` 耗时不可控，改走 Addressables 自带 `m_UnloadingBundles` 互锁路径才根本解决。
- **WSL2 `/usr/local/bin/adb` 省略 `</dev/null` 或对 `install` 用相对路径 + streaming `[V]`**：不重定 stdin 连 `adb devices -l` / `adb start-server` 也会静默卡死 `>15s`，`install` 用相对路径卡死 `>45s`；必须全命令附 `</dev/null` + `timeout`，`install` 另带 `--no-streaming` + `$(wslpath -w "<绝对路径>")`。
- **继承死路（`.handoffs/20261129022031-handoff.md` §4 & 前序 `[?]`）**：
  - 仅改 `PaddockGuide` 第 5 节金标未同步改紧邻第 4 节「四项全达标」；只看 `tc_off && abs_off` 判零辅助 / `MobileDriverDetail` 限 `*latestVer` 查 `records`；`buildIndex`/`GetGPIndex` 假设用于 `8.1.0` 赛道；单凭 `LoadSequence` 挡 `8.1.0` DLC 卡加载；hook 8 字节 `set_CatalogRequestsTimeout`；WSL2 Linux `Il2CppDumper` 用 `DOTNET_ROLL_FORWARD=Major`（须走 Windows `dotnet`）。

## 5. Open Questions / Unverified Items（待验证与遗留风险）

- **8.1.0 其余 3 条 DLC 赛道实跑验证 `[?]`**：`Singapore`、`NewMelbourne`、`BarcellonaNew` 与 `Miami` 共用同一 `tracksdlc0_scenes_all` bundle 与代码路径且均已被 `RegisterTrackDLC` 捕获（`total=4`），目前实机日志仅单点验证过 `Miami` 暂停重开。
- **继承待验证项 `[?]`**：
  - `1.0.5 Beta 1`（含 `PaddockGuide` v5）实机 UI 走查待用户最后确认；
  - `8.1.0` 4 条 DLC 赛道逐条实跑 `LAPscene` 与弱网 `QueueRequest timeout=10s`；
  - `.handoffs/20261117152346-handoff.md` §6 backlog（`cacheKey=avatarUrl`、`AVATAR_SIDE=256` 等）；
  - 项目记忆索引 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md`（`142 行 / 26109 B`）已超 25KB 警告线，需抽空合并精简归档条目。

## 6. Next Steps（可执行下一步）

1. 按用户指令执行：在实机上依次进入 `Singapore`、`NewMelbourne`、`BarcellonaNew` 验证暂停重开、`LAPscene` 识别与弱网目录超时兜底（如用户确认要测），或推进 `1.0.5 Beta 1` 实机界面走查确认。
2. 如准备合并精简记忆索引，先核对各项目 `.md` 主题后合并陈旧条目使 `MEMORY.md` 回到 25KB 以内。
3. 如用户确认准备发布版本前，另行经用户确认版本号与 Changelog 后走 `/release`（本交接文档不预设任何未授权 git/发版写操作）。
