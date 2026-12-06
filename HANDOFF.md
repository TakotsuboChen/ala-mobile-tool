# HANDOFF — 读全文再开始干活

生成时间: 2026-12-06T16:23:36+08:00 · Git HEAD（参考最近提交）: `e0c7a98`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `e0c7a98`（工作切片 `ac291b4` → `33ede0f` → `b7aa950` → 固化切片 `e0c7a98`；上一归档 `.handoffs/20261206162336-handoff.md`；联动姐妹仓 `../ala-mobile-paddock` `a533a5b` → `c7f894b` → `f7e77d0`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `e0c7a98`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[LIVERY_CDN_RESEARCH.md](docs/design/LIVERY_CDN_RESEARCH.md)、`../ala-mobile-paddock/HANDOFF.md`

## 1. 当前目标
在 `1.0.6 Alpha 1 (106110)` + 姐妹仓 `2.0.0`（线上 `paddock-api:2.0.0-liveries19`）下完成涂装 v4 全体验与高并发 CDN 分发升级：**原生 C `liblivery-png.so` 极速预检压缩 + 月度流量配额与赞助证明提额 + `publishing`（「审核通过，正在缓存」）全网 25-VIP 预热后再上架 + 审核备注全链路透传 + 全部 18 个 `OverlayDialog` 输入法零压缩自适应滚动**；两仓已高强实测通过并完成 `MEIZU_20` 装机与 VPS 部署。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片 1** `ac291b4`（`native/CMakeLists.txt`、`native/src/livery_png_fast.c`、`app/proguard-rules.pro`、`LiveryNativePng.kt`、`LiveryPngProcessor.kt`：新增原生 C PNG-8 量化压缩库与 `quickInspectBytes` 极速无感预检）已推送 `origin/main`。
- [V] **工作切片 2** `33ede0f`（`EulaDialog.kt`、`SupportDialog.kt`、`UpdateDialog.kt`、`AccountSettingsScreen.kt`、`DriverScreen.kt`、`PaddockPagerMiuix.kt`：全非涂装 `OverlayDialog` 补齐 `weight(1f, fill = false).verticalScroll(...)` 防输入法/长文挤压按钮，并扩展 `SupportDialog` 二次按钮回调）已推送 `origin/main`。
- [V] **工作切片 3** `b7aa950`（`LiveryModels.kt`、`LiveryClient.kt`、`LiveryStore.kt`、`LiveryQuotaDialogs.kt`、`Livery{Components,Detail,Downloads,Feedback,Main,Moderation,Upload}Screen.kt`、`LiveryOptimizationTest.kt`：涂装 v4 配额/赞助流、`publishing` 状态与 `review_note` 全链路透传、撤回重编与审核裁决、下拉退大图及涂装弹窗键盘滚动修复）已推送 `origin/main`。
- [V] **固化切片** `e0c7a98`（[CLAUDE.md](CLAUDE.md)、[docs/README.md](docs/README.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[LIVERY_CDN_RESEARCH.md](docs/design/LIVERY_CDN_RESEARCH.md)）已推送 `origin/main`；同步更新项目记忆 `livery-cdn-core-shield-architecture`、`dialog-title-center-body-left`，新增项目记忆 `pgxpool-tx-nested-pool-deadlock`（`MEMORY.md` 147 行 / 25,221 B）。
- [V] **构建、单测、Lint 与 `MEIZU_20` 安装**：`:app:test`（`10/10 LiveryOptimizationTest` 通过）、`:app:lint` 与 `:app:assembleRelease` 通过（`4m53s`），`aapt2` 核验 `106110` / `1.0.6 Alpha 1` 并装入 `MEIZU_20`（`192.168.50.142:5555`）。
- **工作区**：除待随本次交接提交的 `.handoffs/20261206162336-handoff.md` 与本 `HANDOFF.md` 外干净（`.gitignore` 忽略项除外）。

### 测试/build 与真链实测输出（本轮代码定稿后运行，exit 0）
```text
$ ./gradlew :app:test :app:lint :app:assembleRelease --console=plain
BUILD SUCCESSFUL in 4m 53s (10/10 LiveryOptimizationTest passed, 0 failed, 0 skipped; lint passed)

$ aapt2 dump badging app/build/outputs/apk/release/app-release.apk -> versionCode='106110' versionName='1.0.6 Alpha 1'
$ timeout 30 adb -s 192.168.50.142:5555 install --no-streaming -r "$(wslpath -w app/build/outputs/apk/release/app-release.apk)" </dev/null
-> Installed in 0.494s (lastUpdateTime=2026-12-06 15:27:42)

Live server stress (liveries19): 4 authors 12 slots upload 0.91s | 600/600 EdgeOne prewarm (0 failed)
-> 20 mainland unicast VIPs t=0s: 240/240 previews HIT, 125/126 .aliv HIT (0 DB/R2 residue)
```

## 3. 决策与理由
- **全 `OverlayDialog` 正文/表单区强制包进 `weight(1f, fill = false).verticalScroll(...)`** [V] —— 不只长文本弹窗，任何含 `TextField` 的短表单在输入法弹出挤压 `DialogContentLayout` `2/3` 高度上限时同样会按比例压扁底部 `TextButton`，必须把按钮行留在外层、正文区成为可收缩滚动方；见 memory `dialog-title-center-body-left` 与 [CLAUDE.md](CLAUDE.md)。
- **审批异步状态 `publishing`（「审核通过，正在缓存」）+ 原生 C `liblivery-png.so`** [V] —— 客户端本地预检合格图毫秒直通，复杂大图走 C Median-Cut/6-bit 量化；服务端先将过审单置 `publishing` 走完 `NationwidePublishWarmSession` 25-VIP 预热再对市场上架，解决同步只打 1–2 个 VIP 时立刻预览下载仍有节点 `MISS` 龟速的问题。

## 4. 失败的尝试 — 不要再试
- 审核 `Approve` 同步只预热 1–2 个电信核心 VIP 即对外上架 → 2026-12-06 实测 4 张过审后立刻进市场仍有 2 张预览/下载龟速 `MISS` [X]——已改为 `publishing` 异步状态推进全网 25-VIP 预热后再置 `'approved'`。不要退回单/双 VIP 闸门。
- 只在“长文本弹窗”加 `Modifier.weight(1f, fill = false)` 而放过含输入框的短 `OverlayDialog` → 实机弹起输入法后按钮文字被压扁裁切 [X]——已全面覆盖全仓 18 个 `OverlayDialog` 且加 `verticalScroll`。不要再试。
- 在输入标签/按钮占位里写大段括号补充说明，或漏传 `review_note`/`handle_note` [X]——用户明确要求简洁短文案，且所有备注类字段必须全链路展示。
- （继承自 `.handoffs/20261206162336-handoff.md` §4，未在本会话复测均标 `[?]`，已证伪维持 `[X]`）：
  - `MarkCDNKeysWarmingPending` 屏蔽 `cdn_url` 导回 VPS [X] / `3.5s/200KBps` 过紧兜底 [X] / 往 git 写生产 IP [X] / `BasicComponent(title=...)` 无省略 / `Navigator.setResult` 再 `pop` / DEX 放 `.aliv` 密钥 / `NPatch-Remote-API` / `cmake/3.22.1` / `--embed` [X]；`LANCZOS` 量化 / `schedule(360)` / WSL2 `adb` 省 `</dev/null` / Linux 跑 `Il2CppDumper` / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 [?]。不要再试。

## 5. 已知坑
- ⚠️ **最新版 Release（`106110`，含全仓 18 个 `OverlayDialog` 输入法修复及 C `liblivery-png.so`）实机弹输入法与赞助流体感待用户终验** [?]：已完成构建、单测与 `MEIZU_20` 装机，尚待用户在手机实操确认全部输入弹窗（尤其「核实赞助证明」「审核裁决」）弹出输入法时不压缩按钮且上传/下载全程高速。
- ⚠️ **EdgeOne 免费版高比例图片/`.aliv` 长期风控阈值与 `43.174.*` Anycast 节点路由稳定性** [?]：`liveries19` 已通过 20 个国内单播 VIP `t=0s` 实测，长期数百 GB 流量需线上持续观测。
- ⚠️ **继承未闭环项 [?]**：内置免管理器 NPatch 三个异常分支；`New Layout2..3`、2026 空力车 `OdometerClusterActiveAero` 与多人 `CarSync` 动态箭头；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版时全量更新）；8.1.0 其余 3 条 DLC 赛道重开与弱网 10s 超时；HEIC 等冷门图格式在低于 API 28 的兼容性。

## 6. 下一步（有序）
1. 请用户在已装好最新版 `1.0.6 Alpha 1 (106110)` 的 `MEIZU_20` 上实操核验：长表单弹窗弹出输入法后按钮是否完整无挤压、上传大图预检与 C 压缩速度、审核备注展示及市场即刻预览/下载是否稳定高速。
2. 观察线上 `paddock-api:2.0.0-liveries19` 试跑期间 EdgeOne 命中率与冷备域名切换需求。
3. 待用户后续决定正式发布 `1.0.6` 时，核清剩余 `[?]` 项并按 `release` 与 [README.md](README.md) 流程执行发版。

## 7. 留给用户的开放问题
- 刚刚装上 `MEIZU_20` 的最新包，开启输入法后所有弹窗按钮及排版是否已完全保持原样、不再被压缩？
- 涂装配额赞助流水线、审核备注回显及市场过审后的即刻预览/下载体感是否已完全达到预期？
