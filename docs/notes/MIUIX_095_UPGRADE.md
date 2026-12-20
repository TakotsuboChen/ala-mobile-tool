# MIUIX 0.9.5-rc06 / miuix-nav 升级与毛玻璃底栏笔记

> 状态：**活跃** · 最后编纂：2026-12-20
> 一句话结论：全量对齐 KernelSU 升级至 `miuix 0.9.5-rc06`（`gradle 9.9.3` / `agp 9.5.3` / `kotlin 2.5.0` / `compose-bom 2026.12.00` / `compileSdk 37.2` / `JVM 21`），全仓切换 `GlassTopAppBar(progressiveBlur = true)` + 官方标准 `GlassNavigationBar`（默认开启、无开关）与 `miuix-nav` 横向转场；关键避坑为 `sealed interface Route` 必标 `@Serializable` 且避免外层 `padding(top = innerPadding.calculateTopPadding())` 遮挡顶栏模糊。

---

## 1. 结论（发现）

1. **最终架构与用户定案** `[V]`：
   - 工具链与 UI 依赖全量对齐 `references/KernelSU`（`aa2bf79f`）与 `references/miuix`（`35646348`，tag `v0.9.5-rc06`）：`gradle 9.9.3`、`agp 9.5.3`、`kotlin 2.5.0`、`compose-bom 2026.12.00`、`lifecycle 2.11.1`、`navigationevent 1.2.0`、`kotlinx-serialization-json 1.13.0`、`compileSdk 37.2`、`buildToolsVersion 37.0.0`、`JVM target 21`。
   - **模糊与底栏口径**：默认常开、不设用户开关（`Theme.kt` 与 `MainActivityViewModel.kt` 固定 `enableBlur = true`、`enableFloatingBottomBar = false`、`enableFloatingBottomBarBlur = false`）；全仓 17 个页面文件顶栏统一 `GlassTopAppBar(progressiveBlur = true)`，5 个带 Tab 页面统一使用 MIUIX 0.9.5 官方 `GlassNavigationBar`（`StandardGlassBottomBar` 封装），保留 `BlurredBar` 供审核预览/上传预览的非 Tab 底部操作栏使用。
   - **导航栈**：移除 `androidx.navigation3` 与旧 `miuix-navigation3-ui`，全量迁至 `miuix-nav`（`top.yukonga.miuix.kmp.nav.core.NavDisplay` + `NavTransitions.MiuixDefault` 横向推拉视差与圆角裁剪 + 侧滑返回）。
2. **`miuix 0.9.5-rc06` 破坏性变更清单** `[V]`：
   - `miuix-navigation3-ui` 移除并独立为 `miuix-nav`（JVM target 21）；
   - `miuix-icons` 移除，统一为 `miuix-icons-symbol`（两处旧图标改用 `Icons.Rounded.UnfoldMore` / `ChevronRight`）；
   - `rememberLayerBackdrop` 移除 `onDraw` lambda，改为 `backgroundColor` / `onDrawUnderlay`；
   - `isRenderEffectSupported()` / `isRuntimeShaderSupported()` 由 `miuix.kmp.shader` 迁至 `miuix.kmp.material`。
3. **两处实机故障根因** `[V]`：
   - `miuix-nav` 启动崩溃：基接口 `sealed interface Route` 漏标 `@Serializable`，导致封闭多态序列化崩溃（`Serializer for subclass 'zv2' is not found in the polymorphic scope of 'dw2'`）。
   - 涂装市场页下滑顶栏不透卡片：`LiveryMarketTab` 外层 `Column` 误加 `.padding(top = innerPadding.calculateTopPadding())`，将网格整体限制在顶栏下方。

## 2. 依据（研究）

- **Maven / SDK 约束** `[V]`：`miuix-ui-android:0.9.5-rc06` POM 声明依赖 `kotlin-stdlib:2.5.0`、`foundation-android:1.13.0`、`navigationevent-compose-android:1.2.0`；`:app:checkDebugAarMetadata` 报错明确要求 `compileSdk 37.2`；`:app:compileDebugKotlin` 报错 `INLINE_FROM_HIGHER_PLATFORM` 明确要求 `JVM 21`。
- **崩溃堆栈与 `mapping.txt`** `[V]`：`MEIZU_20` `adb logcat -d -b crash` 报 `c23: Serializer for subclass 'zv2' is not found in the polymorphic scope of 'dw2'`，`mapping.txt` L326793/L328029 映射 `Route -> dw2`、`Route$Main -> zv2`；补上 `@Serializable` 后冷启动 `TotalTime: 668ms`、PID `17925` 存活且 crash 缓冲为空。
- **构建与产物** `[V]`：升级版 `1.0.6 Beta 3 (106230)` 通过 `:app:assembleRelease`（`lintVitalRelease` 0 errors / 0 warnings）、`xposed`/`npatch` zip 条目 `0`、DEX 含 `top.yukonga.miuix.kmp.nav` 与 `AlaMobileModule`。

## 3. 实现（固化）

- 构建与 CI：`gradle/wrapper/gradle-wrapper.properties`、`gradle/libs.versions.toml`、`app/build.gradle.kts`、`.github/workflows/build.yml`（安装 `platforms;android-37.2` 与 `build-tools;37.0.0`）。
- 共享封装：`ui/util/BlurExt.kt`（`rememberBlurBackdrop`、`GlassBackIconButton`、`StandardGlassBottomBar`、`BlurredBar`）、`ui/util/TopAppBarScroll.kt`（`overScrollTopAppBar`）、`ui/util/DeferredContent.kt`（`LocalNavTransitionScope.current.isRunning`）。
- 导航：`ui/navigation3/Routes.kt`（`@Serializable sealed interface Route`）、`ui/navigation3/Navigator.kt`（幂等 `push`：`if (key !in backStack)`）、`ConfigActivity.kt`（`LiveryUploadComposer` / `LiveryUploadPreview` / `LiveryModerationDetail` 设 `swipeDismiss = NavSwipeDirection.None` 防绕过确认与结果回传）。
- 涂装市场顶栏穿透：`ui/screen/livery/LiveryMainScreen.kt` `LiveryMarketTab` 去掉外层 `padding(top = ...)`，将搜索栏移入 `LazyVerticalGrid` 首个全宽 `item(key = "search_bar")`，改用 `PullToRefresh` 与网格的 `contentPadding(top = innerPadding.calculateTopPadding())`。

## 4. 已否决的方案

- **`[X]` 补回 `androidx.navigation3:navigation3-ui:1.1.4` 替代旧 `miuix-navigation3-ui`**：AndroidX 原生 `NavDisplay` 默认只有交叉渐变（fade），丢失 MIUIX 横向推拉视差、圆角裁剪与侧滑返回（2026-12-20 用户实测否决）。不要再试。
- **`[X]` 移植 KernelSU 自定义 `FloatingBottomBar`（iOS 液态玻璃 AGSL `Lens` 折射/色散/重力高光）**：已实现并通过编译验证，但用户实机体验后明确否决「底栏换成标准模糊，不要 iOS 液态玻璃了」（2026-12-20），已彻底删除 `FloatingBottomBar.kt`、`ui/component/liquid/`、`ui/component/miuix/`。不要再试。
- **`[X]` 最小必要升级（仅升 Kotlin/navigationevent/miuix）**：用户明确拍板全量对齐 KernelSU 工具链（2026-12-20）。不要再试。

## 5. 待验证

- **`[?]` 其余 3 个页面外层顶部 padding 问题**：`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存在 `.padding(top = innerPadding.calculateTopPadding())`，滑时顶栏同样不透内容；待用户确认是否一并改造。
- **`[?]` `1.0.6 Beta 3` 实机最终视觉验收**：已在 `MEIZU_20` 安装（待用户复核横向转场、`GlassNavigationBar`、涂装市场顶栏透出效果与平板 `OPD2413` 同步决定）。
- **`[?]` CI runner 实跑验证**：`.github/workflows/build.yml` 已改为 `sdkmanager "platforms;android-37.2" "build-tools;37.0.0"`，待推送到 GitHub Actions 首次实跑确认（`main` push 自动触发）。
- **`[?]` Android 12 及以下回退路径**：仅靠 `isRuntimeShaderSupported()` 源码走查（实色回退），未在低版本真机实测。
