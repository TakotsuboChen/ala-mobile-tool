# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T20:43:30+08:00 · Git HEAD: `d05a14c`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `d05a14c`（最近发版 Tag `v1.0.7-Fix-2` @ `b9de3e6`，2026-12-26T20:43:30+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `d05a14c`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `d85bb72` `[V]`，**工作区干净**，与 `origin/main` 同步；VPS 线上运行镜像 `paddock-api:2.0.0-trial-cdn1`（`2026-12-26 19:53:54 CST` 启动，`/v1/health` 200 OK）`[V]`
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`
- 待重探的 `[?]`: 审核员实测 `paddock-api:2.0.0-trial-cdn1` 与新装 `MEIZU_20` 模块 APK 试用下载体验（进度显示、本地复用、断网重载续传）；`cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口线上日志实证（次日晨间抽查）；玩家群对 `1.0.7 Fix 2` 涂装编辑车手修复与 `1.0.7 Fix 1` 涂装自愈的反馈；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘格式；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/design/LIVERY_DESIGN.md`、`docs/design/LIVERY_CDN_RESEARCH.md`

## 1. 当前目标
定位并全链路根治审核员反馈「下载不到试用槽位（`下载试用密文失败 (1:17:suit)`）」问题：双端同步改造（服务端原包槽位 CDN 302 加速上线 + 客户端本地复用/断点续传保活/读流退避重试/进度展示）、双端单测与 Release 构建验证、以及 `MEIZU_20` 装机。全部目标已完成并验证。

## 2. 已验证状态 — 工作实际停在哪
- **双仓工作与固化提交均已推送至 `origin/main`（提交 HANDOFF 前主仓仅剩归档 `.handoffs/20261226204304-handoff.md` 与 `HANDOFF.md` 自身，姊妹仓工作区干净）** `[V]`：
  - 姊妹仓 `../ala-mobile-paddock` `d85bb72`：`feat(livery): 审核试用原包槽位下发 CDN 地址并放行 302 跳转与 proxy 回退`（`controller/mobile_liveries.go`、`controller/livery_r2_integration_test.go`）
  - 主仓 `ala-mobile-tool` `e4c9dac`：`fix(livery): 审核试用支持本地复用、CDN 回退、断点续传保活、读流退避重试与进度展示`（`LiveryStore.kt`、`LiveryClient.kt`、`LiveryModerationScreen.kt`、`LiveryOptimizationTest.kt`）
  - 主仓固化提交 `d05a14c`：`docs: 固化审核试用 CDN 加速、本地复用与断点续传保活设计契约`（`docs/design/LIVERY_DESIGN.md`、`docs/README.md`）
- **服务端上线验收全绿** `[V]`：`paddock-api:2.0.0-trial-cdn1` 已部署广州 VPS（仅改 `~/paddock/.env` 的 `PADDOCK_IMAGE`，未动 compose），`paddock-app-1` 正常启动，`/v1/health`、`/api/status`、`/v1/leaderboard/points` 均 `200 OK`。
- **客户端构建与装机验收全绿** `[V]`：当前版本号原样 `1.0.7 Fix 2` 构建 Release APK（5.1 MB），`unzip -p` 确认 `Trial sandbox ready sub=` / `Trial blob size mismatch (` 进包，已自动拷贝至 `安装包/Ala Mobile Tool 1.0.7 Fix 2.apk` 并经无线 `adb`（`192.168.50.142:5555`）安装到 `MEIZU_20`（`0.254s Success`）。
- **复盘固化结果** `[V]`：新增项目记忆 `livery-trial-download-resume-and-cdn`（已更新 `MEMORY.md`），同步更新 `docs/design/LIVERY_DESIGN.md` §4/§5 与 `docs/README.md` §5。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ../ala-mobile-paddock: go vet ./... && TEST_DATABASE_URL=... go test -v -count=1 -p 1 -run 'TestLiveryModTrial_InheritedSlotUsesCDNAndProxyFallback|TestLiveryEndToEnd' ./controller/... (exit 0)
--- PASS: TestLiveryModTrial_InheritedSlotUsesCDNAndProxyFallback (0.87s)
PASS
ok  	github.com/TakotsuboChen/ala-mobile-paddock/controller	0.883s

# ala-mobile-tool: ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, 冷态 daemon)
BUILD SUCCESSFUL in 3m 36s (87 actionable tasks: 30 executed, 57 up-to-date)
Lint found 57 warnings, 5 hints (0 unbaselined errors)
DEX verify: Trial blob size mismatch ( / Trial sandbox ready sub=
adb install -r --no-streaming (MEIZU_20 192.168.50.142:5555): Success (5245133 bytes in 0.254s)
```

## 3. 决策与理由
- **审核试用更新单双端全链路根治 + 服务端先上线放行原包 `302` CDN** `[V]`——44 槽更新单（仅改 7 槽，37 槽继承原包约 39.4 MB）此前全走 VPS 代理耗时 ~80s，极易被系统后台掐网打断；服务端对原包 R2/OSS 槽位下发 `cdn_url` 且 `trial-blob` 按 `proxy!=1` 放行 `302` 跳 EdgeOne CDN（`Cache-Control: no-store`）让现网老版审核客户端立刻提速，`staged` 槽位仍严格走 VPS 鉴权流；客户端同步补齐本地市场 0 流量复用、断点续传保活、读体 3 次退避重试与进度显示（详见 memory `livery-trial-download-resume-and-cdn` 与 `docs/design/LIVERY_DESIGN.md`）。否决方案：仅改单端或保守保留老客户端走 VPS 代理（无法立刻缓解现网审核员 80s 断连痛点）。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226204304-handoff.md` 与 `.handoffs/20261226182534-handoff.md`）** `[?]`：`/handoff` 强制双仓同步提交、`cdn-smooth1` 冷热分层保活、`LiveryUploadSlotLogic` 三层槽位遮盖与断网补传、主动空力一号黑 T / 二号黄 T、`unity_log_hook`、免配额 blobs 自愈、两阶段 `.stage` 复用、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **审核试用更新单将原包已上架 R2 槽位全部经 VPS 代理串流（`allowRedirect=false`）且客户端不复用本地市场 `.aliv`** → 44 槽拉取 ~80s、反复撞 HyperOS 后台掐网报 `下载试用密文失败` `[X]`——已改为原包走 CDN 302 + 本地市场两阶段 0 流量复用（详见 memory `livery-trial-download-resume-and-cdn`）。不要再试。
- **`purgeExpiredTrialIfLocalExpired()` 在 `readActiveTrialInfo() == null` 时无条件 `pruneUnreferencedTrialBlobs(emptySet())`** → 中途断网刷新页面直接把刚下好的 20–30 个 `.aliv` 删光，每次「重载」从 0/44 重下 `[X]`——已改为仅在 `reconcileTrialOverride` 确认无活跃认领且 `trialDownloadInFlight == 0` 时清孤儿文件。不要再试。
- **二进制下载仅对建连/拿响应头做 0ms 重试、读 `resp.body?.bytes()` 抛 `SocketException` 直接中止整批 44 槽** → 瞬断 `Software caused connection abort` + 8ms 内 `UnknownHostException` 秒挂 `[X]`——已将读正文纳入 3 次退避重试（`400ms / 1200ms` + `rotatePool`）。不要再试。
- **在 `ala-mobile-tool` 执行 `/handoff` 时跳过 `../ala-mobile-paddock` 脏工作区 / 查看运行状况时不按最近部署时间切窗口** `[?]`（继承，已固化至 `CLAUDE.md` 与 memory `post-deploy-status-window`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226204304-handoff.md` 与 `.handoffs/20261226182534-handoff.md`）** `[?]`：编辑页穿透 `inherited` 读车手与丢 `PATCH`；仅 hook `DebugLogHandler` 捕 Unity 异常；就地 `copyLocal` 复用与 `syncPackMeta` 不验 SHA；R8 `transforms` JAR 损坏仅清 `dex/release`；单传 `-l 0` 不传 `--injectdex`；强制 `.so` `STORED`；仅 `evictAll()` 救 HTTP/2 黑洞。不要再试。

## 5. 已知坑
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[V]`（本会话开头 `rg` 重探确认）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话开头读码重探确认）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft` 状态** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。

## 6. 下一步（有序）
1. 等待用户在 `MEIZU_20` 上实测新装模块 APK 的审核试用进度/本地复用/断点续传表现，以及远端审核员对 `paddock-api:2.0.0-trial-cdn1` 的反馈，决定是否发客户端补丁版或继续调整。
2. 次日晨间（经过 `03:00–06:59 CST` 后）抽查 VPS `paddock-app-1` 日志，实证 `cdn-smooth1` 夜间静默窗口是否按预期工作。
3. 按用户排期处理 §5 遗留项（后端 `feedback-author` 校验收紧、顶栏 `innerPadding` 清理、镜像仓 `106300-1.0.6` Draft 处理）或 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- `MEIZU_20` 实测审核试用下载体验后，本次客户端改动是否需要单独发版，或先随下一批改动合并发布？
- §5 遗留项（后端 `feedback-author` 校验收紧、顶栏 `innerPadding` 清理、镜像仓 `106300-1.0.6` Draft）及 `OPD2413` 平板装机是否安排在后续会话处理？
