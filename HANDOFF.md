# HANDOFF — 读全文再开始干活

生成时间: 2026-12-10T22:47:00+08:00 · Git HEAD（参考最近提交）: `67ea44a`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `67ea44a`（工作切片 `eabb988` → `cbb8a1a` → 固化切片 `67ea44a`；上一归档 `.handoffs/20261210224634-handoff.md`；联动服务端 `../ala-mobile-paddock` `40cd6b0` → `7fa6e6e` → `46e18c4`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `67ea44a`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md)、`../ala-mobile-paddock/HANDOFF.md`

## 1. 当前目标
已完成涂装系统 v5 全套 13 项内测反馈优化、市场详情「车型时代」展示与现实涂装双时代（`（地效）` / `（空力）`）标题后缀联动、弹窗与下拉高度约束（`0.55f` / `≤360dp`），修复 `LiveryUploadScreen` 正文「色漆层/清漆层」下拉误传 `renderInRootScaffold = false` 致点击高亮不弹出缺陷；魅族 20 与线上 `paddock-api:2.0.0-liveries20` 双端联调实测确认 OK；下一步等待继续收集 `1.0.6 Beta 1`（`106210`）内测反馈并按用户节奏决定是否修服务端 `NULLS FIRST` 排序或后续发版。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** 已提交并推送 `origin/main`：
  - `eabb988`：[LiveryModels.kt](app/src/main/kotlin/tools/alamobile/mod/livery/LiveryModels.kt)、[LiveryClient.kt](app/src/main/kotlin/tools/alamobile/mod/livery/LiveryClient.kt)、[LiveryStore.kt](app/src/main/kotlin/tools/alamobile/mod/livery/LiveryStore.kt)、[LiveryPngProcessor.kt](app/src/main/kotlin/tools/alamobile/mod/livery/LiveryPngProcessor.kt)、[LiveryOptimizationTest.kt](app/src/test/kotlin/tools/alamobile/mod/livery/LiveryOptimizationTest.kt)（编辑锁接口、JPG 质量阶梯压缩、`last_update_note` 透传与缓存、`MatchRealResponse` 双时代与锁字段）。
  - `cbb8a1a`：`ui/screen/livery/*.kt` + [LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)（13 项反馈交互优化：审核直连反馈闭环、分类/编辑全流程锁、多贡献者撤回与他人原创审核裁决弹窗重构及必填原因、累计下载量、PNG/JPG 上传、备注/更新说明区分、色漆层/清漆层下拉、历史「已过期」胶囊、预览「仅显示包含的涂装」开关、市场首页分页+双线程限流预取、超额弹窗「本次下载/更新」、待更新置顶含更新说明、「我的」页下拉刷新、详情页「车型时代」行与双时代标题显示、修复色漆/清漆去掉正文误传 `renderInRootScaffold = false`）。
- [V] **固化切片** `67ea44a` 已提交并推送 `origin/main`：更新 [CLAUDE.md](CLAUDE.md) L262（补齐 `popupHost = { }` 正文禁传 `renderInRootScaffold = false` 对称红线）与 L268（涂装系统 v5 状态）；同步更新全局记忆 `ask-with-guided-options.md` 与项目记忆 `device-gate-hook-deny-not-ask.md`。
- [V] **设备与联动线上状态**：
  - 魅族 20（`192.168.50.142:5555`，`MEIZU 20`）已覆盖安装终版 `app-release.apk`（`12,477,790` 字节，`0.505s` `Success`），用户实测回复 OK；一加平板 2 Pro（`e98a35cb`，`OPD2413`）保留此前误安装的同日稍早版本 APK（未含最后一条色漆/清漆下拉修复，用户选定“平板不动”）。
  - 线上 `https://paddock.takotsubo.cloud` 已升级运行 `paddock-api:2.0.0-liveries20`（应用 `0027` 与 `0028` 迁移）。
- **工作区**：除待随本次交接提交的 `.handoffs/20261210224634-handoff.md` 与本 `HANDOFF.md` 外干净。

### 测试/build 与装机验证输出（终版代码 `cbb8a1a` 后实际执行，exit 0）
```text
$ ./gradlew :app:test :app:lint :app:assembleRelease --console=plain
BUILD SUCCESSFUL in 3m 33s (86 actionable tasks: 24 executed, 62 up-to-date; tests & lint passed)

$ unzip -p app/build/outputs/apk/release/app-release.apk "classes*.dex" | grep -aoE "色漆层|清漆层|实色|金属|亮面|哑光|仅显示包含的涂装|本次下载/更新" | sort -u
-> 本次下载/更新 / 金属 / 仅显示包含的涂装 / 亮面 / 清漆层 / 色漆层 / 实色 / 哑光 (12,477,790 bytes)

$ timeout 60 adb -s 192.168.50.142:5555 install --no-streaming -r "$(wslpath -w /home/takotsubo/projects/ala-mobile-tool/app/build/outputs/apk/release/app-release.apk)" </dev/null
-> RO.PRODUCT.MODEL=MEIZU 20 | 1 file pushed in 0.505s | Success
```

## 3. 决策与理由
- **移除「色漆层/清漆层」的 `renderInRootScaffold = false` 走根宿主渲染 `[V]`**——`LiveryUploadScreen` 外层 `Scaffold` 设了 `popupHost = { }`（空宿主），只有嵌套进 `OverlayDialog`（运行于根 `MiuixPopupHost()` 上下文）时 `renderInRootScaffold = false` 才有效；普通页面正文必须沿用默认 `true`（详见 [CLAUDE.md](CLAUDE.md) L262）。
- **版本锁、防重与交互规范 `[V]`**——全流程锁（`acquire`/`release` 90s TTL + 服务端唯一索引）覆盖选定分类/进入编辑至审核出结果；仅当同年份/分站同时存在 `era=0` 与 `era=1` 官方实车涂装时自动附带 `（地效）` / `（空力）` 后缀，单时代保持无后缀，避免多余括号。

## 4. 失败的尝试 — 不要再试
- 在设置 `popupHost = { }` 的页面正文（如 `LiveryUploadScreen` 主体）给 `LiveryWideValueDropdownRow` / `OverlayDropdownPopup` 传 `renderInRootScaffold = false` [X]——PopupState 注册进当前空宿主，表现为点击高亮卡死、列表不弹出且返回键无响应。不要再试。
- 收到「装机」未指定目标设备时看到 `adb devices -l` 仅有平板在线就顺延直接安装 [X]——必须停下用 `ask_question` 选项询问重连魅族 20 或目标设备（见 memory `device-gate-hook-deny-not-ask`）。不要再试。
- （继承自 `.handoffs/20261210224634-handoff.md` §4，未在本会话复测维持原标 `[?]` / `[X]`）：
  - 清 `_MainTex` 不清 `_MainTex1`/`_BumpMap1` 或不保留原厂头盔 `GCHandle` 快照 [X] / hook `EventSystem.OnApplicationFocus` 或 `UnityMain` 轮询 `stat` [X] / 改文案只搜部分词遗漏 `LiveryModerationScreen` [X] / `NavEntry` 局部 `remember`/无条件回顶 [X] / 裸 `widthDp >= 600f` 判平板 [X] / 操作弹窗塞目标信息或裸 PG `(claimed_by = $1) DESC` 或不清锚点置顶 [X] / 仅长文本加 `weight` [X] / 预热 1–2 VIP [X] / `MarkCDNKeysWarmingPending` 导流 VPS [X] / `3.5s/200KBps` 过紧兜底 [X] / 往 git 写生产 IP [X] / DEX 放 `.aliv` 密钥 [X] / `BasicComponent(title=...)` 无省略 [X] / `Navigator.setResult` 再 `pop` [X] / `NPatch-Remote-API` [X]；`LANCZOS` 量化 / `schedule(360)` / WSL2 `adb` 省 `</dev/null` / Linux 跑 `Il2CppDumper` / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 [?]。不要再试。

## 5. 已知坑
- ⚠️ **`../ala-mobile-paddock` 服务端审核/反馈队列 SQL 仍含 `ORDER BY (claimed_by = $1) DESC` `NULLS FIRST` 隐患 `[V]`**：本会话代码检查确认 `controller/mobile_liveries.go` L3358 与 `controller/livery_feedbacks.go` L1244/1248 仍未加 `COALESCE(..., false)`（客户端维持 `sortModQueueForDisplay`/`sortModFeedbacksForDisplay` 兜底置顶）。
- ⚠️ **一加平板 2 Pro（`e98a35cb`）当前运行旧一档日内 APK `[V]`**：当时误安装于修复「色漆层/清漆层」下拉之前，如后续需要在平板实测涂装上传页需先征询许可重新安装终版 APK。
- ⚠️ **继承未闭环项 `[?]`**：EdgeOne 免费版长期风控与 `43.174.*` Anycast 稳定性；内置免管理器 NPatch 三个异常分支；`New Layout2..3`、2026 空力车 `OdometerClusterActiveAero` 与多人 `CarSync` 动态箭头；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版时全量更新）；8.1.0 其余 3 条 DLC 赛道重开与弱网 10s 超时；HEIC 等冷门格式低版本 Android 兼容性。

## 6. 下一步（有序）
1. 观察 `1.0.6 Beta 1`（`106210`）群内测对涂装 v5 锁机制、JPG 上传、双时代后缀与反馈闭环的实际反馈。
2. 如后续需要平板端测试或修整服务端队列排序 `COALESCE(claimed_by = $1, false) DESC`，经选择题确认后再实施。
3. 待用户决定正式发布 `1.0.6` 时，核清 `[?]` 项并按 `release` skill 更新 [README.md](README.md) 与发布版本。

## 7. 留给用户的开放问题
- 一加平板 2 Pro 上先前误装的那一版（无最后材质下拉修复）是否需要抽空同步覆盖成终版或保持暂不动？
- `../ala-mobile-paddock` 审核/反馈排序的 SQL `NULLS FIRST`（当前有客户端兜底）是否需要排入下一次顺手修改部署？
