# HANDOFF — 读全文再开始干活

生成时间: 2026-11-29T02:20:31+08:00 · Git HEAD: `4ef0fb0`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `4ef0fb0`（2026-11-29T02:20:31+08:00；工作切片 `82a4387` + `ebdcbec` → 固化 `4ef0fb0`；姊妹仓 `../ala-mobile-paddock` 为 `836a841` 及其后续交接提交）[V]
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `4ef0fb0`——HEAD 必是本次 handoff 提交，其 parent 才是文档记录的 SHA；权威以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 姊妹仓详情: 服务端修复与部署快照见 `../ala-mobile-paddock/CLAUDE.md` 与 `../ala-mobile-paddock/HANDOFF.md`
- 先读: [CLAUDE.md](CLAUDE.md)、[docs/design/PADDOCK_PLAN.md](docs/design/PADDOCK_PLAN.md)、[PaddockGuide.kt](app/src/main/kotlin/tools/alamobile/mod/PaddockGuide.kt)、[LeaderboardScreen.kt](app/src/main/kotlin/tools/alamobile/mod/ui/screen/paddock/LeaderboardScreen.kt)

## 1. 当前目标
完成模块 `1.0.5 Beta 1 (105210)` 与服务端 `2.0.0` 四项联调修复（单踏板文案、围场指南加成与金标口径双端统一、车手主页全版本纪录统计回归、赛道榜默认最新 `8.1.0`），并完成构建、魅族 20 装机与 VPS 部署。**全部开发、构建、装机与线上验证已完成。**

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片 1（围场契约与模块 UI/指南修复）** `[82a4387]`：
  - `PaddockGuide.kt`：第 4 节改为踏板/TC/ABS 三项设置且明确 ABS 低档（+10%）与关闭（+30%）互斥不叠加、三项取满 +50%；第 5 节明确零辅助金标需同时满足「使用线性踏板（单踏板或双踏板）+ 关闭 TC + 关闭 ABS」；`GUIDE_VERSION` 3 → 5。
  - `LeaderboardScreen.kt`：拆分 `pointsVersion`（默认 `0`=全部）与 `trackVersion`（默认 `1`=8.1.0），切页签各自保留选择且下拉仍保留「全部」。
  - `PaddockClient.kt` 与 `docs/design/PADDOCK_PLAN.md` 同步零辅助三要素与 `record_count` 全版本口径。
- [V] **工作切片 2（模块升版）** `[ebdcbec]`：`app/build.gradle.kts` 与 `module.prop` 同步升为 `1.0.5 Beta 1`（`versionCode = 105210`）；`README.md` 按测试版规范维持 `1.0.4` 对外徽章不变。
- [V] **固化切片** `[4ef0fb0]`：更新 [CLAUDE.md](CLAUDE.md) 赛道榜独立版本记忆、全版本 `record_count` 与零辅助口径；全局 `~/.claude/CLAUDE.md` 新增 WSL2 `adb install --no-streaming` 规避卡死规则；更新全局记忆 `migration-preserve-existing-behavior` 与项目记忆 `fix-only-what-was-asked`。
- [V] **构建、装机与线上联调**：
  - 模块端 `./gradlew :app:lint :app:assembleRelease` 退出码 `0`（`BUILD SUCCESSFUL in 2m 22s`），`app-release.apk`（11MB）DEX 验证命中 `"三项全部取满（线性踏板 + 关闭 TC + 关闭 ABS）"` 与 `"两档互斥，不叠加"`、无 `"四项全达标"`。
  - 魅族 20（`192.168.50.123:5555`）已通过 `--no-streaming` + `wslpath -w` 在 `0.508s` 完成安装，`dumpsys` 确认 `versionCode=105210 / versionName=1.0.5 Beta 1`。
  - 姊妹仓 `../ala-mobile-paddock`（工作 `90bf5a3` / 固化 `836a841`）已通过真库测试并部署上线 `paddock-api:2.0.0-gold-pedal-fix`，线上抽样 `/v1/driver/01a06d14-e57f-7b62-8a0a-1823bd51644d` 实测 `version_points=0` 时仍正确返回跨版本 `record_count=4, record_rank=3`。
- 工作区: 双仓工作切片与固化切片均已 push，仅余本快照与归档待最后独立提交。

### 测试与 build 输出（真实退出码 0）
```text
# 模块 Lint + Release（ala-mobile-tool，exit 0）
./gradlew :app:lint :app:assembleRelease
BUILD SUCCESSFUL in 2m 22s (80 actionable tasks: 22 executed, 58 up-to-date)
APK DEX wanted: ['classes.dex'] mutex: ['classes.dex'] forbidden: []

# 服务端 Web + Go 真库测试（../ala-mobile-paddock，exit 0）
bun run typecheck && bun run lint && bun run build -> oxlint 138 files 0 err/warn, built in 1.93s
TEST_DATABASE_URL=... go test -p 1 -count=1 -v ./... -> common(0.162s) / controller(2.042s) / model(0.005s) / service(0.020s) PASS
```

## 3. 决策与理由
- **零辅助/金标双端同步加上 `pedal_linear` 条件** [V]——单纯改指南文案会令文案与服务端不一致；改由双端统一为 `pedal_linear && tc_off && abs_off`（`best_laps` 已有 `pedal_linear` 列），仅 `buildRecordBroadcastEvent` 补选 `l.pedal_mode` 即可平滑对齐。否决方案：只改指南文案不动服务端。
- **`GUIDE_VERSION` 升至 `5` 且赛道榜独立记忆版本** [V]——递增使刚点掉 v4 的测试机也能重弹验证新文案；独立记忆 `pointsVersion`/`trackVersion` 避免在总积分榜与赛道榜互切时丢失用户筛选。

## 4. 失败的尝试 — 不要再试
- **仅改 `PaddockGuide` 第 5 节金标、未同步修正紧邻第 4 节“四项全达标”** → 将互斥的 ABS 低档/关闭与线性踏板/关 TC 并列引发“重复计数”歧义并触发二次返工 [V]——同文档规则须全篇消歧，见 memory `fix-only-what-was-asked`。不要再试。
- **WSL2 `/usr/local/bin/adb` 用相对路径 + 默认 streaming `adb install`** → 透传 Windows `adb.exe` 在无线调试下静默卡死 >45s [V]——已固化至全局 `~/.claude/CLAUDE.md`，固定改用 `--no-streaming` + `$(wslpath -w "<绝对路径>")` + `</dev/null`。不要再试。
- **只看 `tc_off && abs_off` 判零辅助 / `MobileDriverDetail` 限 `*latestVer` 查 `records`** → 已被用户与旧 Rust 对照证伪 [V]——勿退回。
- **继承死路（`.handoffs/20261129022031-handoff.md` §4）** `[?]`：`8.1.0` 赛道路线不可退回 `buildIndex`/`GetGPIndex`（DLC 赛道得 `-1/-3`）；DLC 防护不可丢 `WebRequestQueue`+`LoadSequence` 双层协同或掐 `.bundle` 或 hook 8B `set_CatalogRequestsTimeout`；`Il2CppDumper` 须加 `DOTNET_ROLL_FORWARD=Major`。

## 5. 已知坑
- ⚠️ **`1.0.5 Beta 1`（含 `PaddockGuide v5`）实机界面走查待用户最后确认** `[?]`——已装入魅族 20（`192.168.50.123:5555`），指南重弹、赛道榜默认 `8.1.0` 及车手主页界面需由用户在手机确认体验（依赖：打开模块查看围场与车手主页）。
- ⚠️ **继承项 `[?]`**：`8.1.0` 新 4 赛道逐条 `LAPscene` 与弱网 `QueueRequest timeout=10s` 日志待按需留档；历史待办在 `.handoffs/20261117152346-handoff.md` §6（120FPS 刷新率层 / `LogExporter` 段缺失 / TG 播报提示 / 应用调教回写；`dev/staging` 变体已证实 `[V]` 存在）；`cacheKey = avatarUrl` `[V]`；`AVATAR_SIDE = 256` 双处硬编码 `[V]`；61 个 `avatar_version = 1` `[?]`；VPS 时钟慢 3 分钟 `[?]`；魅族 20 IP `.142`↔`.123` 会变 `[V]`；`best_laps` 物化快照需重算 `[?]`；线上管理台完整表单实登 `[?]`。

## 6. 下一步（有序）
1. **用户实机复核 `1.0.5 Beta 1` 与线上围场表现**：确认《围场指南》v5、赛道榜默认 `8.1.0` 独立记忆、车手主页全版本最快圈数与排名及管理端「单踏板」标签均符合预期。
2. **（待你决定）发版节奏与历史待办**：由用户决定何时为 `1.0.5 Beta 1` / `ala-mobile-paddock 2.0.0` 打 tag 发布，或从历史待办中继续推进。

## 7. 留给用户的开放问题
- 手机实测 `1.0.5 Beta 1` 的《围场指南》第 4/5 节、赛道榜默认 `8.1.0`、车手主页全版本最快圈数与排名是否完全符合预期？
- 本轮是否准备发布内测/正式 Release，或同步为 `ala-mobile-paddock` 补打 `v2.0.0` tag？
