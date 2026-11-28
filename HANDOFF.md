# HANDOFF — 读全文再开始干活

生成时间: 2026-11-29T01:50:30+08:00 · 最近提交: `7d77d73`（工作切片 `5a0222e` + `8734b90` → 固化切片 `7d77d73`；姊妹仓 `../ala-mobile-paddock` 最近提交 `7882eef`）
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点参考: `main` 最近提交 `7d77d73`（紧随代码 `5a0222e` + 文档 `8734b90`）；姊妹仓 `../ala-mobile-paddock` 为 `7882eef` 及其后续交接提交 [V]
- 漂移检查: 运行 `git status --porcelain`、`git log --oneline -5` 与 `git rev-parse HEAD~1` 比对是否仍为 `7d77d73`（不一致以 git 实际输出为准）
- 姊妹仓详情: 服务端 `8.1.0` + 20 赛道 + 管理端播报修复见 `../ala-mobile-paddock/CLAUDE.md` 与 `../ala-mobile-paddock/HANDOFF.md`
- 先读: [CLAUDE.md](CLAUDE.md)、[docs/README.md](docs/README.md)、[docs/TRACK_IDENTIFICATION.md](docs/TRACK_IDENTIFICATION.md)、[docs/notes/DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)

## 1. 当前目标
**全面完成 Ala Mobile `8.1.0 (versionCode 200151)` + 20 条官方赛道 + `NPatch 857 (1.10.0)` 三端适配并实机/线上验证**（保持模块 `1.0.4` / 服务端 `2.0.0` 版本号不变）。用户实机反馈「测试新赛道记录正常」，本次已完成功能开发、文档沉淀、上线部署与本地构建验签。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片 1（8.1.0 模块端与 native 适配）** `[5a0222e]`：
  - `VersionGate` 切至精确 `8.1.0 (200151)` / `SUPPORTED_COEX_FIX = 0`；`NPatchVersionGate` 升至 `SUPPORTED_NPATCH_VERSION_CODE = 857L`；`OffsetTable.kt` 与 `native/src/*` 全面对齐 8.1.0 RVA 与结构体偏移（含 `odometerHandler` -8 回调、`GlobalVariables.currentCarSetup` +0x20、`currentBrakeBiasFront` 0x3EC）。
  - `lap_hook.c` 全 20 条赛道统一改由 `SceneManagerHelper.get_ActiveSceneName()` 查表；`LeaderboardScreen`/`DriverScreen`/`PaddockClient`/`PaddockGuide(v3, 2000/6000)` 同步扩展 `16–19` 新增赛道及 `0`/`4` 旧版更名与 `200151` 版本键。
  - `dlc_guard_hook.c` + `NativeBridge.initDlcGuard` 升级为 `WebRequestQueue.QueueRequest` 非 `.bundle` 10s 超时 + `IntroLogoManager.<LoadSequence>d__15.MoveNext` 尾段兜底双层协同。
- [V] **工作切片 2（`docs/` 逆向与契约文档）** `[8734b90]`：新建 `docs/notes/DLC_GUARD_NOTES.md`，同步更新 `docs/TRACK_IDENTIFICATION.md`、`docs/design/PADDOCK_PLAN.md`、`docs/TECHNICAL_ANALYSIS.md`、`docs/notes/LAP_HOOK_NOTES.md`、`docs/notes/CAR_SETUP.md`、`docs/README.md`。
- [V] **固化切片** `[7d77d73]`：更新 [CLAUDE.md](CLAUDE.md)、[README.md](README.md) 与 [coex-apk-builder](.claude/skills/coex-apk-builder/SKILL.md) 至 `8.1.0 (200151)` / `NPatch 857` / 20 赛道；更新项目记忆 `game-version-upgrade-playbook.md`；新增全局记忆 `migration-preserve-existing-behavior.md`。
- [V] **构建、装机与联调**：
  - 模块 `./gradlew :app:lint :app:assembleRelease` 通过（`BUILD SUCCESSFUL in 16s`，`exit 0`）；魅族 20（`192.168.50.123:5555`）已安装 8.1.0 共存版（NPatch `1.10.0 (857)` 自签）与 Release 模块，用户反馈「测试新赛道记录正常」。
  - 姊妹仓 `../ala-mobile-paddock` 已全套通过 Postgres 真库测试并部署至 VPS（`paddock-api:2.0.0-ala810-bcast`）。
- 工作区: 仅余待提交的 `HANDOFF.md` 与 `.handoffs/20261129015015-handoff.md`。

### 测试与构建输出（真实退出码 0）
```text
# 模块 Lint + Release（ala-mobile-tool，exit 0）
./gradlew :app:lint :app:assembleRelease
BUILD SUCCESSFUL in 16s (80 actionable tasks: 4 executed, 76 up-to-date)

# 服务端 Go + Postgres 真库 & 前端验证（../ala-mobile-paddock，exit 0）
TEST_DATABASE_URL=... go test -count=1 -v -p 1 ./... -> common(0.160s) / controller(2.172s) / model(0.005s) / service(0.018s) PASS
cd ../ala-mobile-paddock/web && bun run typecheck && bun run lint && bun run build -> oxlint 138 files 0 err/warn, built in 1.84s
```

## 3. 决策与理由
- **赛道识别弃用 `buildIndex` 主链路、统一走 `get_ActiveSceneName()`** [V]——8.1.0 Addressables DLC 赛道 `tracksdlc0`（`16–19`）不进 `BuildSettings`，导致 `ActiveSceneBuildIndex = -1`、`GetGPIndex(-1) = -3`；仅保留 `GetGPIndex` 作 0–15 交叉校验。
- **DLC 超时防护改为 `WebRequestQueue` 排除 `.bundle` + `LoadSequence` 双层协同** [V]——8.1.0 将启动检查放入子协程且 `settings.json` 配 `m_CatalogRequestsTimeout = 0`，旧单点检测在 `state 4..7` 挂起。详情见 [DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)。

## 4. 失败的尝试 — 不要再试
- **8.1.0 本轮证伪（已固化至 `DLC_GUARD_NOTES.md` §4 / `TRACK_IDENTIFICATION.md`）**：
  - `8.1.0` 用 `buildIndex` / `CommonUtilities.GetGPIndex` 识别 Addressables DLC 赛道（`16–19`）→ 恒得 `-1` / `-3` [V]——走 `get_ActiveSceneName()`，勿退回 `buildIndex`。
  - `8.1.0` 仅 hook `IntroLogoManager.<LoadSequence>d__15.MoveNext` → state 4..7 期间外层不调度 [V]；无差别对 `.bundle` 设 10s 超时 → 掐断 100–110MB DLC 下载 [X]；hook 8 字节 `set_CatalogRequestsTimeout` → 破坏相邻函数且全 `.so` 零调用 [V]——保持双层协同。
  - Windows `dotnet` 无 `.NET 6.0` 运行时直接执行 `Il2CppDumper` 报错 [V]——需传 `DOTNET_ROLL_FORWARD=Major`。
- 继承自 `.handoffs/20261129015015-handoff.md` 与 `.handoffs/20261127123428-handoff.md` §4 `[?]`：服务端迁移漏接管理端播报已修复 [V]；Rust 时代死路随服务端 `2.0.0` 下线作废 [X]。

## 5. 已知坑
- ⚠️ **8.1.0 新增 4 赛道逐条 `LAPscene` 原始日志与弱网 10s 超时日志待按需留档** `[?]`——新赛道记录端到端已由用户实测通过 [V]，但 `16–19` 逐条实机日志及断网/弱网触发 `QueueRequest timeout=10s` 日志尚未单独抓包留档。
- ⚠️ **继承项 `[?]`**：历史待办在 `.handoffs/20261117152346-handoff.md` §6（120FPS 刷新率层 / `LogExporter` 段缺失 / TG 播报提示 / 应用调教回写 / `dev` 与 `staging` 变体）；`cacheKey = avatarUrl`；`AVATAR_SIDE = 256` 双处硬编码；61 个 `avatar_version = 1`；VPS 时钟慢 3 分钟；魅族 20 IP `.142`↔`.123` 会变；`best_laps` 物化快照需重算；线上管理台表单未现场实登。
- （已解决 `[V]`：2.0.0 管理端增改删成绩播报缺失已修复上线；Ala Mobile 8.1.0 / 20 赛道 / NPatch 857 全面适配完成。）

## 6. 下一步（有序）
1. **（待你决定）8.1.0 模块版本发布节奏**：当前模块代码以 `8.1.0 (200151)` + `NPatch 857` 运行在原仓库版本号上；需要发版（如定新版本号 / 写 Release Notes / 打 tag）或分发 `8.1.0` 共存版安装包时按指令推进。
2. **（按需）历史遗留项继续**：从 `.handoffs/20261117152346-handoff.md` §6 选任一项（如应用调教回写、120FPS 刷新率层或导出弱网 DLC 防护日志留档）继续迭代。

## 7. 留给用户的开放问题
- `8.1.0` 适配完后是否准备规划模块与共存版的下一个发版版本号及 Release 时机？
- `ala-mobile-paddock` 的 `2.0.0` 是否需要同步补打 git tag / GitHub Release，还是等模块侧一起联动？
