# HANDOFF — 读全文再开始干活

生成时间: 2026-12-06T17:08:00+08:00 · Git HEAD（参考最近提交）: `3c241f6`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `3c241f6`（工作切片 `ddcefb7` → 固化切片 `3c241f6`；上一归档 `.handoffs/20261206170748-handoff.md`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `3c241f6`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[LIVERY_CDN_RESEARCH.md](docs/design/LIVERY_CDN_RESEARCH.md)、`../ala-mobile-paddock/HANDOFF.md`

## 1. 当前目标
在 `1.0.6 Alpha 1 (106110)` 完成涂装系统全页面返回防闪现回顶（6 屏 `NavEntry` `ViewModel` + `rememberSaveable` `scrollResetSeq`）、一加平板 2 Pro 横竖屏排版适配（不影响手机端）、审核/反馈处理弹窗零信息净身及本人认领涂装/反馈置顶动画与零闪现后，保持双仓稳定并待用户决定是否同步修复 `../ala-mobile-paddock` 服务端 SQL 排序与推进发版。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** `ddcefb7`（`WindowSize.kt`、`LiveryStore.kt`、`Livery{Components,Detail,Downloads,Edit,Feedback,Main,Moderation,Upload}Screen.kt`、`LiveryOptimizationTest.kt`）已提交并推送 `origin/main`：
  - 6 个涂装 `NavEntry` 页面托管至独立 `ViewModel` + `LiveryStore.downloadsEpoch` / `remoteMutatedEpoch` + `handledScrollResetSeq`，修复详情/子页返回首帧空占位 clamp 与强制回顶；
  - `WindowSize.isTabletContainer()`（`smallestScreenWidthDp >= 600 && widthDp >= 560f`）隔离手机与窄分屏，平板市场页实现横 `6` / 竖 `4` 列（手机保持 `2` 列），并统一 `LiveryDynamicSlotGridCard` 使市场详情、审核预览、涂装编辑、上传/更新编辑及预览共 5 处平板直排一行 4 格；
  - 清理审核与处理反馈操作弹窗内全部目标信息、反馈内容、图片条及引导文本，仅留纯交互控件；
  - 新增 `sortModQueueForDisplay` / `sortModFeedbacksForDisplay`、`LiveryStore` 认领与试用快照流同步、`Modifier.animateItem()` + `animateContentSize()` 与近顶锚点保护 `requestScrollToItem(0)`，消除认领与返页闪现。
- [V] **固化切片** `3c241f6`（[CLAUDE.md](CLAUDE.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)）已提交并推送 `origin/main`；同步更新项目记忆 `dialog-title-center-body-left`（明确第四条操作弹窗零信息铁律）并新增项目记忆 `livery-tablet-and-claim-pinning`（`MEMORY.md` 148 行 / 25,204 B）。[docs/README.md](docs/README.md) 及原理/笔记类 `docs/` 因本轮无新游戏逆向结论豁免改动。
- [V] **构建、单测、Lint 与双端装机实测**：`12,461,398` 字节（`versionCode='106110'`、`versionName='1.0.6 Alpha 1'`）已安装至**一加平板 2 Pro** 与**魅族 20** 并获用户实测 `ok` 确认。
- **工作区**：除待随本次交接提交的 `.handoffs/20261206170748-handoff.md` 与本 `HANDOFF.md` 外干净。

### 测试/build 与双端安装输出（代码定稿后真实执行，exit 0）
```text
$ ./gradlew :app:test :app:lint :app:assembleRelease --console=plain
BUILD SUCCESSFUL in 4m 55s (11/11 LiveryOptimizationTest passed, 0 failed, 0 skipped; lint passed)

$ aapt2 dump badging app/build/outputs/apk/release/app-release.apk
-> package: name='tools.alamobile.mod' versionCode='106110' versionName='1.0.6 Alpha 1'

$ timeout 30 adb -s e98a35cb install --no-streaming -r "...\app-release.apk" </dev/null
-> Success in 0.567s (lastUpdateTime=2026-12-06 17:04:22)
$ timeout 30 adb -s 192.168.50.142:5555 install --no-streaming -r "...\app-release.apk" </dev/null
-> Success in 0.445s (lastUpdateTime=2026-12-06 17:04:23)
```

## 3. 决策与理由
- **平板适配以 `smallestScreenWidthDp >= 600` 双重门控而非裸 `widthDp`** [V]——手机横屏 `widthDp` 同样超 `800dp`，仅判宽会把手机端误切成多列与一排 4 格；门控后手机横竖屏 UI 零改动。见 memory `livery-tablet-and-claim-pinning`。
- **认领置顶优先在客户端确定性重排 + `LiveryStore` 快照直驱** [V]——既可立即绕过服务端 PostgreSQL `NULLS FIRST` 缺陷并保证详情认领/裁决返回第 0 帧零闪现，也配合 `animateItem()` 实现同页认领/释放平滑动画（见 [CLAUDE.md](CLAUDE.md) 涂装节）。

## 4. 失败的尝试 — 不要再试
- `NavEntry` 内仅靠局部 `remember` 存列表态或无条件 `LaunchedEffect { requestScrollToItem(0) }` → 子页返回首帧空占位 clamp 回顶或无条件拍回顶部 [X]——必须由 `NavEntry` `ViewModel` 持状态并配 `rememberSaveable` 已消费序号。不要再试。
- 仅用 `widthDp >= 600f` 判定平板布局 → 破坏手机横屏排版 [X]——必须叠加 `smallestScreenWidthDp >= 600`。不要再试。
- 把“备注全链路透传”理解成塞进审核/处理反馈操作弹窗、或用裸 PostgreSQL `(claimed_by = $1) DESC` / 不清 `LazyColumn` 首项锚点就做置顶 [X]——操作弹窗仅保留纯交互控件，PG `DESC` 默认 `NULLS FIRST` 把 `pending` 排在自己认领前，且 `LazyColumn` 默认追随旧首项 key 锚点会把新置顶卡片推出屏外。不要再试。
- （继承自 `.handoffs/20261206170748-handoff.md` §4，未在本会话复测均标 `[?]`，已证伪维持 `[X]`）：
  - 仅在长文本弹窗加 `weight` 而放过短输入框弹窗 [X] / 审核同步预热 1–2 个电信 VIP [X] / `MarkCDNKeysWarmingPending` 导流 VPS [X] / `3.5s/200KBps` 过紧兜底 [X] / 往 git 写生产 IP [X] / DEX 放 `.aliv` 密钥 [X] / `BasicComponent(title=...)` 无省略 [X] / `Navigator.setResult` 再 `pop` [X] / `NPatch-Remote-API` [X]；`LANCZOS` 量化 / `schedule(360)` / WSL2 `adb` 省 `</dev/null` / Linux 跑 `Il2CppDumper` / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 [?]。不要再试。

## 5. 已知坑
- ⚠️ **`../ala-mobile-paddock` 服务端审核/反馈队列 SQL 仍含 `ORDER BY (claimed_by = $1) DESC` `NULLS FIRST` 隐患** [?]：`controller/mobile_liveries.go` 与 `controller/livery_feedbacks.go` 在 `claimed_by IS NULL` 时三值逻辑求值为 `NULL` 排在 `TRUE` 前；客户端已兜底，服务端尚未改代码与部署（待用户确认是否一并处理）。
- ⚠️ **EdgeOne 免费版高比例图片/`.aliv` 长期风控阈值与 `43.174.*` Anycast 路由稳定性** [?]：`liveries19` 已通过 20 个国内单播 VIP `t=0s` 实测，长期大流量需线上观测。
- ⚠️ **继承未闭环项 [?]**：内置免管理器 NPatch 三个异常分支；`New Layout2..3`、2026 空力车 `OdometerClusterActiveAero` 与多人 `CarSync` 动态箭头；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版时全量更新）；8.1.0 其余 3 条 DLC 赛道重开与弱网 10s 超时；HEIC 等冷门格式低版本 Android 兼容性。

## 6. 下一步（有序）
1. 确认用户是否需要同步修复 `../ala-mobile-paddock`（`mobile_liveries.go`、`livery_feedbacks.go` 将 `(claimed_by = $1) DESC` 改为 `COALESCE(claimed_by = $1, false) DESC` 并增补集成测试后部署）。
2. 待用户后续决定正式发布 `1.0.6` 时，核清剩余 `[?]` 项并按 `release` skill 与 [README.md](README.md) 流程执行发版。

## 7. 留给用户的开放问题
- 是否需要我接下来顺手把姐妹仓 `../ala-mobile-paddock` 的审核与反馈列表 SQL `ORDER BY (claimed_by = $1) DESC` `NULLS FIRST` 一并修正并测试部署？
