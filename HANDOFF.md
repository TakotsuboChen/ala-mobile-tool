# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T19:23:15+08:00 · Git HEAD: `60cbb98`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `60cbb98` (2026-12-20T19:23:15+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `60cbb98`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（已推送，clean；线上 VPS 运行 `paddock-api:2.0.0-liveries31`）`[V]`（本轮未动）
- 参考仓: `references/miuix` @ `35646348`（tag `v0.9.5-rc06`）、`references/KernelSU` @ `aa2bf79f`（tag `v3.3.2`）`[V]`；`references/NPatch` 本地 vendored `builtin-alamobile`（**严禁 push**）`[?]`
- 待重探的 `[?]`: `1.0.6 Beta 3` 实机验收（横向转场 / `GlassNavigationBar` / 涂装市场顶栏透出 / `liveries31` 页面）、CI `build.yml` 首次跑 `android-37.2`、群内欢迎语与 `"新人提醒已消除。"` 实发、反馈用户 Xiaomi `M2105K81AC` 升 `Fix 3` 复核、线上 `core-canary-get` 与 R2 `GetObject`、平板 `OPD2413` 状态
- 先读: `CLAUDE.md`（按索引）、`docs/notes/MIUIX_095_UPGRADE.md`、`docs/design/LIVERY_DESIGN.md`、`docs/design/BUILTIN_NPATCH_DESIGN.md`

## 1. 当前目标
拉取最新 MIUIX/KernelSU，将模块全量升级至 `miuix 0.9.5-rc06` + `miuix-nav`（Gradle 9.9.3 / AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / `compileSdk 37.2` / `JVM 21`），全仓切换 `GlassTopAppBar(progressiveBlur = true)` 与官方标准 `GlassNavigationBar`（默认开启、无开关），修复涂装市场顶栏不透卡片与 `Route` `@Serializable` 崩溃，升版 `1.0.6 Beta 3 (106230)` 并更新内测公告、同步 `安装包/` 与装机 `MEIZU_20`。余下为真机验收、CI 复核与其余 3 页顶栏穿透决策。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 工作切片已提交并推送 `origin/main`** `[V]`: `9ef476c`（工具链与 `miuix 0.9.5-rc06`/`miuix-nav` 升级、17 个页面 `GlassTopAppBar`、5 处 `StandardGlassBottomBar`、`LiveryMarketTab` 顶栏穿透、`@Serializable sealed interface Route`、升版 `1.0.6 Beta 3 / 106230`、`.github/workflows/build.yml` 改 `platforms;android-37.2`）。
- **`ala-mobile-tool` 固化切片已提交并推送 `origin/main`** `[V]`: `60cbb98`（新增 `docs/notes/MIUIX_095_UPGRADE.md`，更新 `docs/README.md` §5 索引）。
- **共享记忆已更新** `[V]`: 新增 `miuix-095-upgrade-and-nav.md`；更新 `qq-group-announcement-style.md`（写公告前必查旧公告/git/安装包时间戳/`SUPPORTED_COEX_FIX`）；`MEMORY.md` 现 `152 行 / 20,925 B`。
- **最新模块 APK、顶层拿取区与内测公告** `[V]`:
  - `app/build/outputs/apk/release/app-release.apk`（`1.0.6 Beta 3 / 106230`，`5,004,390 B`，sha256 `271c88938d74e5a22f25dc5ab347c31adfdeb8ed6c0f8c85a4ddf0090d814121`，签名 `e0bc20a5…e574`，zip 内 `xposed`/`npatch` 为 `0`，DEX 含 `top.yukonga.miuix.kmp.nav` 与 `AlaMobileModule`）。
  - `安装包/` 顶层已自动清理旧 `Beta 2`，现仅保留最新一对：`Ala Mobile Tool 1.0.6 Beta 3.apk`（`4.8M`，sha256 一致）+ `Ala Mobile Pro 8.1.0 Fix 3.apk`（`667M`）。
  - `docs/BETA_ANNOUNCEMENT.md`（`.gitignore`）已更新为 9 行纯文本零 MD 双更新版（`1.0.6 Beta 3` + `8.1.0 Fix 3`）；未动 `README.md`。
- **`MEIZU_20`（`192.168.50.142:5555`）已覆盖安装 `1.0.6 Beta 3`** `[V]`: `install -r --no-streaming` → `Success`（`0.260s`）；前序同代码 `Beta 2` 修复包冷启动 `TotalTime: 668ms`、PID `17925` 存活、`logcat -b crash` 空。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries31` 及历史单 `01a28f70`/`01a28f71` 回填；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `ala-mobile-paddock` 均 clean。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease --no-daemon (miuix-nav + GlassNavigationBar + market blur fix)
Command exited with code 0 (4m 59s)
lintReportDebug: 53 warnings, 5 hints (baseline filtered 2 errors, 14 warnings)

# ./gradlew :app:assembleRelease --no-daemon (1.0.6 Beta 3 / 106230, 含 Route @Serializable)
Command exited with code 0 (2m 19s)
lintVitalReportRelease: no errors or warnings (33 baseline items not found)
```

## 3. 决策与理由
- **全量对齐 KernelSU 工具链 + `miuix 0.9.5-rc06` + `miuix-nav`** `[V]`——用户拍板；`miuix-nav` 提供原生横向推拉视差与侧滑返回（细节见 `docs/notes/MIUIX_095_UPGRADE.md`）。
- **底栏用官方标准 `GlassNavigationBar`，全仓顶栏 `GlassTopAppBar(progressiveBlur = true)`，默认常开无开关** `[V]`——用户实测否决自定义 iOS 液态玻璃底栏后定案（见 memory `miuix-095-upgrade-and-nav`）。
- **群公告同时列 `1.0.6 Beta 3` 与 `8.1.0 Fix 3`** `[V]`——证据证实旧公告停留在 `Fix 2` 且 `VersionGate.SUPPORTED_COEX_FIX = 3` 强配套（见 memory `qq-group-announcement-style`）。
- **审核通过合并仅删旧 `.aliv` 保留旧 `256×256` `preview_key`、`LiveryDownloadsScreen` 冻结 `displayOrder`、零清单直载 `8.1.0 Fix 3`** `[?]`（继承）。

## 4. 失败的尝试 — 不要再试
- 临时补回 `androidx.navigation3:navigation3-ui:1.1.4` 替代旧 `miuix-navigation3-ui` → 页面切换退化为交叉渐变（fade）`[V]`——已迁至 `miuix-nav`。不要再试。
- 移植自定义 `FloatingBottomBar`（iOS 液态玻璃 AGSL `Lens`/色散/重力高光）→ 用户明确否决「底栏换成标准模糊，不要 iOS 液态玻璃了」`[V]`——已全量删除并改用 `GlassNavigationBar`。不要再试。
- `miuix-nav` 下仅子类标 `@Serializable` 而 `sealed interface Route` 基接口未标 → R8 后冷启动报 `Serializer for subclass 'zv2' is not found in the polymorphic scope of 'dw2'` `[V]`——基接口必须标 `@Serializable`。不要再试。
- `LiveryMarketTab` 外层 `Column` 加 `.padding(top = innerPadding.calculateTopPadding())` → 下滑顶栏不透涂装卡片 `[V]`——改 `contentPadding(top = innerPadding.calculateTopPadding())`。不要再试。
- 未查旧公告/`git log`/`安装包/游戏/`/`VersionGate` 仅因用户反问就盲删公告里的 `Fix 3` → 实际旧公告停在 `Fix 2` 且 `Fix 3` 强配套 `[V]`——先查证据再下结论。不要再试。
- 误将「涂装编辑」当成 `LiveryUploadScreen.kt` / `isApprovedHistory` 错填 `liveItems` 或清空 `old_preview_url` / 问是否同步 `安装包/` 顶层 / `ssh` 未转义 `jsonb_path_query` `$[*]` `[?]`（继承）。不要再试。
- 保留 `META-INF/xposed/*` / 用 `HEAD` 探测刷 L2 / `docker save | gzip | ssh <<'EOF'` / `NPatchSplashActivity` 漏同步 `.npatch_patch_stamp` / `derivedStateOf` 放 `!loadingMore` / `QQ Bot` 读 `member_count` / 管理端密码框漏 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板 `[?]`（继承）。不要再试。

## 5. 已知坑
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层 `.padding(top = innerPadding.calculateTopPadding())`** `[V]`：下滑时顶栏同样不透内容，待用户决定是否一并改造。
- **`.github/workflows/build.yml` 刚改为 `sdkmanager "platforms;android-37.2" "build-tools;37.0.0"`，尚未在 GitHub Actions 实跑** `[?]`：推送后留意 `CI` workflow 结果。
- **Android 12 及以下实色回退仅源码走查未真机实测** `[?]`。
- **新模块 APK（零清单直载）与 `8.1.0 Fix 3` 强配套** `[V]`（`SUPPORTED_COEX_FIX = 3`）；`01a28f71` 被删旧头盔图已由旧版删除无对比；`LiveryEditScreen` 老缓存补 `driverName` 需单次联网 `[?]`（继承）。
- **`CLAUDE.md` L21/L23 仍写旧 `SUPPORTED_COEX_FIX = 2`** `[?]`（继承：本轮未改 `CLAUDE.md`）。
- **feedback 用户 Xiaomi `M2105K81AC` 尚未升 `Fix 3` 复核；6 锚点偏华北/山东；合入 `feat/engine-sound` 与 `feat/camera-adjust` 需切回共享去重 hook；`rm -rf cache/*` 漏 `.npatch_patch_stamp`；WSL2 并发 Gradle OOM；`Takotsubo.jks` 口令禁落盘；认领 SQL `NULLS FIRST`** `[?]`（继承）。
- **归档参考**: `.handoffs/20261220192315-handoff.md`、`.handoffs/20261220165046-handoff.md`。

## 6. 下一步（有序）
1. 在 GitHub Actions 关注本次推送触发的 `CI` workflow 是否顺利安装 `platforms;android-37.2` + `build-tools;37.0.0` 并通过 `lint` 与 `assembleRelease`（含 `1.0.6 Beta 3` 重命名）。
2. 跟进用户在 `MEIZU_20` 上对 `1.0.6 Beta 3` 的目视验收（`miuix-nav` 横向转场、标准 `GlassNavigationBar`、涂装市场顶栏透出、`liveries31` 相关页）以及群内发包后的反馈（含 welcome 文案、`M2105K81AC` 升 `Fix 3`）。
3. 视用户确认决定是否把 `LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen` 也改为顶栏透出内容、是否同步装机平板 `OPD2413`、是否顺手同步 `CLAUDE.md` L21/L23 的 `SUPPORTED_COEX_FIX = 3`。
4. 观察线上 `paddock-app-1` `core-canary-get`/`core-full-get` 指标与 R2 `GetObject` 计数，并视用户指令推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 另外 3 个页面（`LiveryModerationScreen`、`LiveryUploadScreen`、`LeaderboardScreen`）是否也要去掉外层顶部 padding 改成顶栏可透出内容？
- 是否需要将 `1.0.6 Beta 3` 同步安装至平板 `OPD2413`？
- 是否顺手同步 `CLAUDE.md` L21/L23 的 `SUPPORTED_COEX_FIX = 2` → `3`？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
