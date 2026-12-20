# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T21:13:57+08:00 · Git HEAD: `269ba23`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `269ba23` (2026-12-20T21:13:57+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `269ba23`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（已核实 clean）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-liveries31` `[?]`（继承）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `MEIZU_20` 新装包（概览页新 7 态 `ActivationCard` 与去胶囊顶栏、审核员非原创「处理涂装」弹窗、`1.0.6 Beta 3` 横向转场/`GlassNavigationBar`/涂装市场顶栏透出/`liveries31`）、`1393d89`/`269ba23` 对应 CI 结果、Android 12 及以下实色回退、群内欢迎语与 `"新人提醒已消除。"` 实发、反馈用户 Xiaomi `M2105K81AC` 升 `Fix 3` 复核、线上 `core-canary-get` 与 R2 `GetObject`、平板 `OPD2413` 状态
- 先读: `CLAUDE.md`（按索引）、`docs/design/BUILTIN_NPATCH_DESIGN.md`、`docs/design/LIVERY_DESIGN.md`、`docs/notes/MIUIX_095_UPGRADE.md`

## 1. 当前目标
移除概览页顶部 `VersionCapsule` 并统一合并至 `ActivationCard` 7 态卡片，同时规整游戏内 `ForceUpdateGate` 全部用户可见 Toast 为 `Ala Mobile Pro` / `Ala Mobile Tool`（禁用“共存版/免配置/模块 App”并双向区分 `Fix < / > 3`），保持 `1.0.6 Beta 3 (106230)` 原样构建校验、同步 `安装包/` 顶层并覆盖安装至 `MEIZU_20`。余下为真机验收及多项待用户拍板的后端/UI/文档同步项。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 工作切片已提交并推送 `origin/main`** `[V]`: `1393d89`（修改 `OverviewPagerMiuix.kt` 与 `ForceUpdateGate.kt`，删除 `VersionCapsule.kt`；`3 files changed, 259 insertions(+), 280 deletions(-)`）。
- **`ala-mobile-tool` 固化切片已提交并推送 `origin/main`** `[V]`: `269ba23`（更新 `CLAUDE.md` L232 `ForceUpdateGate` 描述及 `docs/design/BUILTIN_NPATCH_DESIGN.md` L66 卡片说明）。
- **双端共享记忆已更新** `[V]`: 全局 `ask-with-guided-options.md` 追加 2026-12-20 纠正（禁用开放式清单与多选互斥 `(Recommended)`）；新增项目记忆 `user-facing-ala-mobile-pro-naming.md`（`MEMORY.md` 现 `154 行 / 21,404 B`）。
- **代码残留扫描** `[V]`: `rg -n '"[^"]*(共存|免配置|模块 App)[^"]*"' app/src/main/kotlin/ app/src/main/res/` 无面向用户字符串命中（余 3 条在注释、1 条在 `NPatchVersionGate.npatchSummary` 日志）。
- **前序 CI 全部通过** `[V]`: `gh run list --limit 6` → `2a378cf`（`50627762417`）、`2765af6`（`50627810992`）、`ffa9911`（`50627854946`）、`968e77a`（`50618750629`）均为 `completed / success`。新推送 `1393d89`（`50629726550`）`in_progress`、`269ba23`（`50629775070`）`queued` `[?]`。
- **最新模块 APK 与顶层拿取区** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk`（`1.0.6 Beta 3 / 106230`，`5,004,390 B`，SHA-256 `110de17a8cce6701684569942739925262cb215a51904747ad88566da521c882`，zip 内 `xposed`/`npatch` 条目 `0`；DEX 实证 6 条旧文案全 `False`、13 条新文案全 `True`）。
  - `安装包/` 顶层已自动覆盖同步：`Ala Mobile Tool 1.0.6 Beta 3.apk`（SHA-256 一致）+ `Ala Mobile Pro 8.1.0 Fix 3.apk`（`698,789,580 B`）。
- **`MEIZU_20`（`192.168.50.142:5555`）已覆盖安装最新包** `[V]`: `install -r --no-streaming` → `Success`（`0.204s`）；未主动 `am start`，未动平板。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31` 及历史单 `01a28f70`/`01a28f71` 回填；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --no-daemon
Command exited with code 0 (3m 28s)
lintReportDebug: 53 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
17 errors/warnings were listed in the baseline file (/home/takotsubo/projects/ala-mobile-tool/app/lint-baseline.xml) but not found in the project
BUILD SUCCESSFUL in 3m 28s (87 actionable tasks: 25 executed, 62 up-to-date)
```

## 3. 决策与理由
- **概览页 `VersionCapsule` 合并入 `ActivationCard`（极简两行 + 右下大图标，7 态）** `[V]`——单一 IO 查询消除检测瞬间闪红与绿胶囊配红卡片矛盾；`heightIn(min = 90.dp)` 配合 `matchParentSize()` 裁剪 `120.dp` 大图标，防长文案折行裁切及图标撑高卡片；四色分层（检测中中性、已适配绿、未安装/需更新黄、未适配/框架不兼容红）及 7 态文案/Icon 由用户经 `ask_question` 逐项拍板。
- **面向用户统一 `Ala Mobile Pro` / `Ala Mobile Tool`，双向区分 `Fix < / > 3`** `[V]`——详见项目记忆 `user-facing-ala-mobile-pro-naming`；`ForceUpdateGate` 复用 `checkGameVersion` 同源判别，双失配且 `GAME_NEWER` 时直接提示更新 `Ala Mobile Tool`。
- **前序已拍板决策** `[?]`（继承）：非原创涂装无作者概念且审核员必可「编辑涂装」（见 memory `livery-nonoriginal-no-author`）；全量对齐 KernelSU 工具链 + `miuix 0.9.5-rc06` + `miuix-nav` + 官方标准 `GlassNavigationBar`（见 memory `miuix-095-upgrade-and-nav`）；群公告同列 `1.0.6 Beta 3` 与 `8.1.0 Fix 3`；零清单直载 `8.1.0 Fix 3`。

## 4. 失败的尝试 — 不要再试
- 商量概览卡片多状态 Icon/颜色/文案时改发 Markdown 开放式清单，随后在 `ask_question` 同一多选题内同时标注两个互斥 `(Recommended)` → 被用户纠正「问我问题要什么形式了？」并跳过该题 `[V]`——见全局记忆 `ask-with-guided-options`。不要再试。
- 在 `LiveryDetailScreen.kt` 将非原创单一其他贡献者并入 `useFeedbackAndRuling` → 审核员看现实涂装误弹「向作者反馈」且无「编辑涂装」`[?]`（继承，已修复）。不要再试。
- `git push` 遇远端并发/网络锁报 `cannot lock ref` → 先 `git ls-remote`/`git fetch` 确认是否已落地，不要盲目 force push `[?]`（继承）。
- 补回 `androidx.navigation3:navigation3-ui:1.1.4` 退化为交叉渐变 / 移植 iOS 液态玻璃 `FloatingBottomBar`（用户否决）/ `miuix-nav` 基接口漏 `@Serializable` 致 R8 崩溃 / `LiveryMarketTab` 外层加顶部 padding 致顶栏不透卡片 / 盲删公告 `Fix 3` / 误把「涂装编辑」当 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板 `[?]`（继承）。不要再试。

## 5. 已知坑
- **Compose `Card` 改为 `heightIn(min = 90.dp)` 时，右下 `120.dp` 装饰图标若未包 `Box(Modifier.matchParentSize())` 会把卡片硬撑高至 `120.dp+`** `[V]`——已在 `OverviewPagerMiuix.kt` 规避。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）：`livery_v5_integration_test.go` L157 仍有对应用例，待用户决定是否收紧并部署 VPS。
- **`CLAUDE.md` L21/L23/L207/L242 的 `SUPPORTED_COEX_FIX`（及旧 `200151`）仍滞后** `[?]`（继承，未获确认故本轮未擅改）：`VersionGate.kt:71` 现为 `3`。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）：下滑顶栏不透内容。
- **Android 12 及以下实色回退仅源码走查未真机实测** `[?]`（继承）；新模块 APK（零清单直载）与 `8.1.0 Fix 3` 强配套；`01a28f71` 被删旧头盔图无对比；`LiveryEditScreen` 老缓存补 `driverName` 需单次联网；Xiaomi `M2105K81AC` 尚未升 `Fix 3` 复核；6 锚点偏华北/山东；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；`rm -rf cache/*` 漏 `.npatch_patch_stamp`；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST` `[?]`（继承）。
- **归档参考**: `.handoffs/20261220211357-handoff.md`、`.handoffs/20261220205444-handoff.md`、`.handoffs/20261220192315-handoff.md`。

## 6. 下一步（有序）
1. 跟进用户在 `MEIZU_20` 上对最新 `1.0.6 Beta 3`（含本轮概览页改造）的实机验收：顶部无胶囊、新 7 态 `ActivationCard`（已安装 `8.1.0 Fix 3` 下显示绿底「已适配 / Ala Mobile Pro 8.1.0 Fix 3」、冷启动无闪红、右下大图标裁剪与暗亮色对比度）、以及前序待验项（审核员非原创「处理涂装」弹窗、`miuix-nav` 横向转场、`GlassNavigationBar`、涂装市场顶栏透出、`liveries31`）。
2. 待用户通过选择题拍板：是否收紧后端 `feedback-author` 并重部署 VPS、是否改造其余 3 页顶栏透出、是否同步安装至平板 `OPD2413`、是否更新 `CLAUDE.md` 中滞后的 `SUPPORTED_COEX_FIX` 与 `200151`。
3. 核查 GitHub Actions 上 `1393d89`/`269ba23` 对应 `CI` 结果与线上 `paddock-app-1` 指标 / R2 `GetObject`，并按指令跟进群内反馈（欢迎语、`M2105K81AC` 升 `Fix 3`）及 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮维持「撤回下架」（服务端禁处罚），是否保留？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也去掉外层顶部 padding 改为顶栏透出？
- 是否将最新 `1.0.6 Beta 3` 同步安装至平板 `OPD2413`？
- 是否同步 `CLAUDE.md` L21/L23/L207/L242 滞后的 `SUPPORTED_COEX_FIX`（→ `3`）及旧 `200151` 描述？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
