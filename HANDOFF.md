# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T20:54:44+08:00 · Git HEAD: `2765af6`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `2765af6` (2026-12-20T20:54:44+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `2765af6`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（已核实 clean）`[V]`；线上 VPS 运行 `paddock-api:2.0.0-liveries31` `[?]`（继承）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[?]`（继承）；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `MEIZU_20` 新装包（审核员非原创「处理涂装」弹窗 + `1.0.6 Beta 3` 横向转场/`GlassNavigationBar`/涂装市场顶栏透出/`liveries31`）、`2a378cf`/`2765af6` 对应 CI 结果、Android 12 及以下实色回退、群内欢迎语与 `"新人提醒已消除。"` 实发、反馈用户 Xiaomi `M2105K81AC` 升 `Fix 3` 复核、线上 `core-canary-get` 与 R2 `GetObject`、平板 `OPD2413` 状态
- 先读: `CLAUDE.md`（按索引）、`docs/design/LIVERY_DESIGN.md`、`docs/notes/MIUIX_095_UPGRADE.md`、`docs/design/BUILTIN_NPATCH_DESIGN.md`

## 1. 当前目标
修复涂装详情页审核员查看非原创涂装时「处理涂装」弹窗错误显示「向作者反馈」且缺失「编辑涂装」的问题（见 memory `livery-nonoriginal-no-author`），保持 `1.0.6 Beta 3 (106230)` 原样构建校验、同步 `安装包/` 顶层并覆盖安装至 `MEIZU_20`。余下为真机验收、是否收紧后端 `feedback-author` 接口，以及上轮留存的 3 页顶栏透出与 `CLAUDE.md` 版本号描述同步决策。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 工作切片已提交并推送 `origin/main`** `[V]`: `2a378cf`（`LiveryDetailScreen.kt`：仅原创虚构保留「审核裁决」+「向作者反馈」；所有非原创涂装一律提供「编辑涂装」，单其他贡献者配「审核裁决」、多人/本人配「撤回下架」；非原创处罚 Toast 改为「已下架并处罚该贡献者」）。
- **`ala-mobile-tool` 固化切片已提交并推送 `origin/main`** `[V]`: `2765af6`（更新 `docs/design/LIVERY_DESIGN.md` L25 详情页审核员规则）。
- **共享记忆已更新** `[V]`: 新增 `livery-nonoriginal-no-author.md`；`MEMORY.md` 现 `153 行 / 21,215 B`。
- **前序 CI `android-37.2` 首次实跑已全部通过** `[V]`: `gh run list --limit 5` → `9ef476c`（`50618664081`）、`60cbb98`（`50618709081`）、`968e77a`（`50618750629`）均为 `completed / success`。
- **最新模块 APK 与顶层拿取区** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk`（`1.0.6 Beta 3 / 106230`，`5,004,390 B`，sha256 `f6ee0ff56cf2279c995dd22d2c06ce1b506bdaba53cbc4de97364ea708b8c349`，zip 内 `xposed`/`npatch` 条目 `0`，DEX 校验旧文案 `False`、新文案与新 Toast `True`）。
  - `安装包/` 顶层已自动同步为最新一对：`Ala Mobile Tool 1.0.6 Beta 3.apk`（sha256 一致）+ `Ala Mobile Pro 8.1.0 Fix 3.apk`（`698,789,580 B`）。
- **`MEIZU_20`（`192.168.50.142:5555`）已覆盖安装最新包** `[V]`: `install -r --no-streaming` → `Success`（`0.219s`）；未主动 `am start`。
- **跨会话 `[V]` 复核确认**: `VersionGate.kt:71` 为 `SUPPORTED_COEX_FIX = 3`，`CLAUDE.md` L21/L23 仍写 `2`（且 L207 仍写 `0`、L242 仍写 `1`）；`LiveryModerationScreen.kt` L1328 已按 `packIsOriginal` 严格隔离反馈处理选项。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31` 及历史单 `01a28f70`/`01a28f71` 回填；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --no-daemon
Command exited with code 0 (3m 49s)
lintReportDebug: 53 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
17 errors/warnings were listed in the baseline file but not found in the project
BUILD SUCCESSFUL in 3m 49s (87 actionable tasks: 35 executed, 52 up-to-date)
```

## 3. 决策与理由
- **非原创涂装取消“作者”概念与「向作者反馈」，审核员必可「编辑涂装」** `[V]`——用户明确纠正（见 memory `livery-nonoriginal-no-author`）；单其他贡献者左按钮保留「审核裁决」，多人/本人保留「撤回下架」（因服务端仅允许对原创或单一其他贡献者执行 `punish`）。
- **本轮不擅改后端 `livery_feedbacks.go` 与不升版本号** `[V]`——改动后端涉及集成测试改写与 VPS 生产部署，留待用户确认。
- **全量对齐 KernelSU 工具链 + `miuix 0.9.5-rc06` + `miuix-nav` + 官方标准 `GlassNavigationBar`（常开无开关）** `[?]`（继承，见 `docs/notes/MIUIX_095_UPGRADE.md` 与 memory `miuix-095-upgrade-and-nav`）。
- **群公告同时列 `1.0.6 Beta 3` 与 `8.1.0 Fix 3` / 审核通过合并保留旧 `256×256` `preview_key` / `LiveryDownloadsScreen` 冻结 `displayOrder` / 零清单直载 `8.1.0 Fix 3`** `[?]`（继承）。

## 4. 失败的尝试 — 不要再试
- 在 `LiveryDetailScreen.kt` 将非原创单一其他贡献者并入 `useFeedbackAndRuling` → 审核员看现实涂装误弹「向作者反馈」且没有「编辑涂装」`[V]`——已拆离，仅 `category == "fictional" && isOriginal` 显示「向作者反馈」。不要再试。
- `git push` 遇远端并发/网络锁报 `cannot lock ref 'refs/heads/main': is at 2a378cf... but expected 968e77a...` → 先 `git ls-remote` / `git fetch` 确认实际已落地，不要盲目 force push `[V]`。
- 临时补回 `androidx.navigation3:navigation3-ui:1.1.4` 替代旧 `miuix-navigation3-ui` → 页面切换退化为交叉渐变（fade）`[?]`（继承，已迁 `miuix-nav`）。不要再试。
- 移植自定义 `FloatingBottomBar`（iOS 液态玻璃 AGSL）→ 用户否决「底栏换成标准模糊，不要 iOS 液态玻璃了」`[?]`（继承）。不要再试。
- `miuix-nav` 下仅子类标 `@Serializable` 而 `sealed interface Route` 基接口未标 → R8 后冷启动多态序列化崩溃 `[?]`（继承）。不要再试。
- `LiveryMarketTab` 外层 `Column` 加 `.padding(top = innerPadding.calculateTopPadding())` → 下滑顶栏不透卡片 `[?]`（继承）。不要再试。
- 未查旧公告/`git log`/`安装包/游戏/`/`VersionGate` 仅因用户反问就盲删公告里的 `Fix 3` `[?]`（继承）。不要再试。
- 误将「涂装编辑」当成 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` 或清空 `old_preview_url` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` `$[*]` / 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / `NPatchSplashActivity` 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 管理端密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板 `[?]`（继承）。不要再试。

## 5. 已知坑
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 的 `POST /v1/liveries/mod/packs/:id/feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`：且 `livery_v5_integration_test.go` L157 仍有对应用例；客户端已隐藏入口，待用户决定是否同步收紧并部署 VPS。
- **`CLAUDE.md` L21/L23/L207/L242 的 `SUPPORTED_COEX_FIX`（及旧 `200151`）滞后** `[V]`：`VersionGate.kt:71` 现为 `3`。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[?]`（继承）：下滑时顶栏不透内容，待用户拍板是否一并改造。
- **Android 12 及以下实色回退仅源码走查未真机实测** `[?]`（继承）。
- **新模块 APK（零清单直载）与 `8.1.0 Fix 3` 强配套** `[?]`（继承）；`01a28f71` 被删旧头盔图已无对比；`LiveryEditScreen` 老缓存补 `driverName` 需单次联网；feedback 用户 Xiaomi `M2105K81AC` 尚未升 `Fix 3` 复核；6 锚点偏华北/山东；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；`rm -rf cache/*` 漏 `.npatch_patch_stamp`；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST` `[?]`（继承）。
- **归档参考**: `.handoffs/20261220205444-handoff.md`、`.handoffs/20261220192315-handoff.md`、`.handoffs/20261220165046-handoff.md`。

## 6. 下一步（有序）
1. 跟进用户在 `MEIZU_20` 上对最新 `1.0.6 Beta 3`（含本次修复）的实机验收：审核员查看现实/非原创单贡献者涂装「处理涂装」弹窗（应为「审核裁决」+「编辑涂装」且无“作者”字样）、`miuix-nav` 横向转场、`GlassNavigationBar`、涂装市场顶栏透出及 `liveries31` 页面。
2. 视用户拍板决定：是否同步收紧后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 并重部署 VPS、是否把其余 3 页（`LiveryModerationScreen` / `LiveryUploadScreen` / `LeaderboardScreen`）改为顶栏透出、是否装机平板 `OPD2413`、是否同步 `CLAUDE.md` 中滞后的 `SUPPORTED_COEX_FIX` 与 `200151`。
3. 留意 GitHub Actions 上 `2a378cf`/`2765af6` 对应的 `CI` 结果与线上 `paddock-app-1` 指标 / R2 `GetObject` 计数，并按用户指令跟进群内反馈（欢迎语、`M2105K81AC` 升 `Fix 3`）及 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 后端 `POST /v1/liveries/mod/packs/:id/feedback-author` 是否同步收紧（拒绝非原创涂装）、更新集成测试并部署 VPS？
- 非原创「多位贡献者 / 仅本人」时左按钮目前维持「撤回下架」（服务端禁处罚），是否保留准确表述还是有其他偏好？
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也要去掉外层顶部 padding 改成顶栏可透出内容？
- 是否需要将最新 `1.0.6 Beta 3` 同步安装至平板 `OPD2413`？
- 是否顺手同步 `CLAUDE.md` L21/L23/L207/L242 滞后的 `SUPPORTED_COEX_FIX`（→ `3`）及旧 `200151` 描述？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
