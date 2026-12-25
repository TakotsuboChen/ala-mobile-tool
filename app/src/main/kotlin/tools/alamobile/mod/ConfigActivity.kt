package tools.alamobile.mod

import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import tools.alamobile.mod.ui.AboutScreen
import tools.alamobile.mod.ui.MainScreen
import tools.alamobile.mod.ui.PermissionGateScreen
import tools.alamobile.mod.ui.UiMode
import tools.alamobile.mod.util.AllFilesPermission
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.navigation3.rememberNavigator
import tools.alamobile.mod.ui.theme.LocalColorMode
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.theme.LocalEnableFloatingBottomBar
import tools.alamobile.mod.ui.theme.LocalEnableFloatingBottomBarBlur
import tools.alamobile.mod.ui.theme.LocalEnableNavigationBadge
import tools.alamobile.mod.ui.viewmodel.MainActivityViewModel
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.theme.LocalDisplayCutoutFixEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * 照搬 KernelSU `MainActivity.kt` 的 setContent 块（114-212）：
 * - viewModel + collectAsStateWithLifecycle
 * - enableEdgeToEdge（DisposableEffect + SystemBarStyle.auto）
 * - rememberNavigator(Route.Main)
 * - Density 按 pageScale 缩放
 * - CompositionLocalProvider（LocalNavigator / LocalDensity / LocalColorMode / blur 开关 / LocalUiMode）
 * - MiuixTheme（dark/light 跟随 colorMode）
 * - NavDisplay + entryProvider（Route.Main → MainScreen，Route.About → AboutScreen）
 *
 * 与 KernelSU 差异：
 * - 没有 IntentDispatcher（Ala Mobile 无 deep link / 外部 intent 分发）
 * - 没有 KernelSUTheme wrapper（Ala Mobile 只用 miuix，不切换 Material）
 * - UiMode 始终 Miuix，但保留 dispatch 结构以对齐
 * - EULA 检查移到 MainScreen 内部（由 MainScreen 决定是否渲染 ConfigMainScreen）
 */
class ConfigActivity : ComponentActivity() {

    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AllFilesPermission.bindAppContext(applicationContext)
        tools.alamobile.mod.livery.LiveryStore.bindAppContext(applicationContext)

        setContent {
            val viewModel = viewModel<MainActivityViewModel>()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val selectedMainPage by viewModel.selectedMainPage.collectAsStateWithLifecycle()

            // 「所有文件访问」必要权限门（2026-09-12）：未授权时满屏不可跳过，
            // 用户去设置页开完开关**返回模块**自动进主界面。resumeKey 在每次
            // ON_RESUME 自增，作为下面 remember 的 key 触发重查（LifecycleResumeEffect
            // 在 Compose 里对同一 composable 只在首次进入时跑，无法感知外部设置页归来，
            // 故用 Activity 生命周期回调驱动 key）。
            var allFilesGranted by remember { mutableStateOf(AllFilesPermission.isGranted(applicationContext)) }
            var resumeTick by remember { mutableIntStateOf(0) }
            DisposableEffect(Unit) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    when (event) {
                        androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                            resumeTick++
                            tools.alamobile.mod.net.ResilientHttp.onAppResumed()
                        }
                        androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                            tools.alamobile.mod.net.ResilientHttp.onAppBackgrounded()
                        }
                        else -> Unit
                    }
                }
                val owner = this@ConfigActivity
                owner.lifecycle.addObserver(observer)
                onDispose { owner.lifecycle.removeObserver(observer) }
            }
            LaunchedEffect(resumeTick) {
                allFilesGranted = AllFilesPermission.isGranted(applicationContext)
                if (allFilesGranted) {
                    App.syncMailboxAsync(applicationContext)
                }
            }

            val darkMode = when (uiState.colorMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }

            // 照搬 KernelSU MainActivity.kt:122-135
            // ⚠️ 必须在下面的权限门 return 之前——否则门控页不启用边到边，
            // TopAppBar 的 statusBar inset 会与窗口行为叠加出错位间距。
            DisposableEffect(darkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                onDispose { }
            }

            // 权限门视觉统一（2026-09-12）：不再只包 MiuixTheme（那只能借配色，
            // 借不到毛玻璃/pageScale/导航栏形态），而是和主界面走同一套
            // CompositionLocal + enableEdgeToEdge，见 [PermissionGateScreen]。
            if (!allFilesGranted) {
                val gateSystemDensity = LocalDensity.current
                val gateDensity = remember(gateSystemDensity, uiState.pageScale) {
                    Density(gateSystemDensity.density * uiState.pageScale, gateSystemDensity.fontScale)
                }
                CompositionLocalProvider(
                    LocalDensity provides gateDensity,
                    LocalColorMode provides uiState.colorMode,
                    LocalEnableBlur provides uiState.enableBlur,
                    LocalEnableFloatingBottomBar provides uiState.enableFloatingBottomBar,
                    LocalEnableFloatingBottomBarBlur provides uiState.enableFloatingBottomBarBlur,
                    LocalEnableNavigationBadge provides uiState.enableNavigationBadge,
                    // 禁用 miuix 0.9.5 新增的 ProvideDisplayCutoutFix：其在横屏小窗下会从
                    // WindowManager.currentWindowMetrics 捞出物理横屏挖孔并强行注入小窗 View 树，
                    // 导致顶栏/内容/底栏整体右移（Flyme 实证 +42dp）。恢复系统原生 WindowInsets。
                    LocalDisplayCutoutFixEnabled provides false,
                ) {
                    MiuixTheme(colors = if (darkMode) darkColorScheme() else lightColorScheme()) {
                        PermissionGateScreen(
                            onGranted = {
                                allFilesGranted = AllFilesPermission.isGranted(applicationContext)
                                if (allFilesGranted) {
                                    App.syncMailboxAsync(applicationContext)
                                }
                            },
                        )
                    }
                }
                return@setContent
            }

            val navigator = rememberNavigator(Route.Main)
            val systemDensity = LocalDensity.current
            val density = remember(systemDensity, uiState.pageScale) {
                Density(systemDensity.density * uiState.pageScale, systemDensity.fontScale)
            }

            // navigationevent dispatcher owner：不手动创建，用 ComponentActivity 自带的
            // NavigationEventDispatcherOwner（activity 1.13.0 已实现，已绑定 OnBackPressedDispatcher）。
            // LocalNavigationEventDispatcherOwner 在 Android 端是 ViewTreeLocal，从 ContextWrapper
            // fallback 找到 Activity 的 owner，系统返回键经 Activity dispatcher → 弹窗 NavigationBackHandler。
            // 之前手动 rememberNavigationEventDispatcherOwner(parent=null) 创建了未绑定 OnBackPressedDispatcher
            // 的独立 dispatcher，导致弹窗收不到系统返回事件、直接 finish 退桌面。

            CompositionLocalProvider(
                LocalNavigator provides navigator,
                LocalDensity provides density,
                LocalColorMode provides uiState.colorMode,
                LocalEnableBlur provides uiState.enableBlur,
                LocalEnableFloatingBottomBar provides uiState.enableFloatingBottomBar,
                LocalEnableFloatingBottomBarBlur provides uiState.enableFloatingBottomBarBlur,
                LocalEnableNavigationBadge provides uiState.enableNavigationBadge,
                // 同上：全局禁用 ProvideDisplayCutoutFix，恢复与 v1.0.5 (miuix 0.9.3) 一致的系统原生挖孔派发。
                LocalDisplayCutoutFixEnabled provides false,
                tools.alamobile.mod.ui.LocalUiMode provides uiState.uiMode,
                // 业务配置 VM 提到 Activity 层共享（2026-10-06）：NavEntry 粒度的
                // ViewModelStoreOwner 会让各页面各拿一份实例，导致跨页状态覆盖 +
                // 300ms debounce 写入被导航取消（详见 LocalConfigViewModel 注释）。
                tools.alamobile.mod.ui.viewmodel.LocalConfigViewModel provides
                    viewModel<tools.alamobile.mod.ui.viewmodel.ConfigViewModel>(),
            ) {
                MiuixTheme(
                    colors = if (darkMode) darkColorScheme() else lightColorScheme()
                ) {
                    val mainScreenEntry = @Composable {
                        MainScreen(
                            initialPage = selectedMainPage,
                            onPageChanged = viewModel::setSelectedMainPage,
                        )
                    }

                    val swipeDismiss = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
                        NavSwipeDirection.RightToLeft
                    } else {
                        NavSwipeDirection.LeftToRight
                    }

                    // 对齐 miuix 示例（commit 08376108）：多窗/小窗模式不使用物理屏幕大圆角裁切转场。
                    // 读取 LocalConfiguration.current 确保模式切换时能触发重组。
                    LocalConfiguration.current
                    val navCornerRadius = if (this@ConfigActivity.isInMultiWindowMode) {
                        0.dp
                    } else {
                        rememberNavSystemCornerRadius()
                    }

                    val navDisplay = @Composable {
                        NavDisplay(
                            backStack = navigator.backStack,
                            effects = NavDisplayEffects(cornerClipRadius = navCornerRadius),
                            onBack = { navigator.pop() },
                        ) {
                            entry<Route.Main>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.Overview>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.Configure>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.Settings>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.About>(swipeDismiss = swipeDismiss) { AboutScreen() }
                            entry<Route.Paddock>(swipeDismiss = swipeDismiss) { tools.alamobile.mod.ui.screen.paddock.LeaderboardScreen() }
                            // ⚠️ onUploaded 必须传真实导航：不传就落到默认空 lambda，
                            // 上传成功后页面停在原处，用户以为没传成功（2026-11-14 实测
                            // 连点 4 次「选择图片」）。本页无任何"已上传"视觉状态，
                            // 成功即退出是唯一的正确反馈。
                            entry<Route.Avatar>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.paddock.AvatarScreen(
                                    onUploaded = {
                                        // 用 popUntil 而不是 pop：上传成功后必须确保**离开
                                        // 头像页**。历史上出现过栈里压了两层 Avatar 的情况
                                        // （LaunchedEffect 竞态重复 push），单次 pop 只删一层，
                                        // 页面纹丝不动 = 用户以为没传成功。
                                        // popUntil 保证无论残留几层都一次退到 Main 之上的
                                        // 第一层，语义是"上传完了，回去"。
                                        navigator.popUntil { it is Route.Main }
                                    },
                                )
                            }
                            entry<Route.AccountSettings>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.paddock.AccountSettingsScreen()
                            }
                            entry<Route.Driver>(swipeDismiss = swipeDismiss) { key ->
                                tools.alamobile.mod.ui.screen.paddock.DriverScreen(key.userId)
                            }
                            // 配置 Hub 的四个二级页（2026-10-06）。push 进来后
                            // NavDisplay 只渲染栈顶，MainScreen（含底栏）整页让位，
                            // 故不需要底栏内边距 → bottomInnerPadding = 0.dp。
                            entry<Route.ConfigureGeneral>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.configure.ConfigureGeneralPager(0.dp)
                            }
                            entry<Route.ConfigureControls>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.configure.ConfigureControlsPager(0.dp)
                            }
                            entry<Route.ConfigureOverlay>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.configure.ConfigureOverlayPager(0.dp)
                            }
                            entry<Route.ConfigureCurves>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.configure.ConfigureCurvesPager(0.dp)
                            }
                            entry<Route.Livery>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.livery.LiveryMainScreen()
                            }
                            entry<Route.LiveryDetail>(swipeDismiss = swipeDismiss) { key ->
                                tools.alamobile.mod.ui.screen.livery.LiveryDetailScreen(key.packId)
                            }
                            entry<Route.LiveryEdit>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.livery.LiveryEditScreen()
                            }
                            entry<Route.LiveryEditEra>(swipeDismiss = swipeDismiss) { key ->
                                tools.alamobile.mod.ui.screen.livery.LiveryEditEraScreen(key.era)
                            }
                            entry<Route.LiveryDownloads>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.livery.LiveryDownloadsScreen()
                            }
                            entry<Route.LiveryUpload>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.livery.LiveryUploadScreen()
                            }
                            entry<Route.LiveryUploadComposer>(swipeDismiss = NavSwipeDirection.None) { key ->
                                tools.alamobile.mod.ui.screen.livery.LiveryUploadComposerScreen(
                                    prefillSubmissionId = key.prefillSubmissionId,
                                    prefillTargetPackId = key.prefillTargetPackId,
                                    prefillCategory = key.prefillCategory,
                                    prefillEra = key.prefillEra,
                                    prefillYear = key.prefillYear,
                                    prefillGpId = key.prefillGpId,
                                )
                            }
                            entry<Route.LiveryUploadPreview>(swipeDismiss = NavSwipeDirection.None) {
                                tools.alamobile.mod.ui.screen.livery.LiveryUploadPreviewScreen()
                            }
                            entry<Route.LiveryMyFeedbacks>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.livery.LiveryMyFeedbacksScreen()
                            }
                            entry<Route.LiveryModeration>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.livery.LiveryModerationScreen()
                            }
                            entry<Route.LiveryModerationDetail>(swipeDismiss = NavSwipeDirection.None) { key ->
                                tools.alamobile.mod.ui.screen.livery.LiveryModerationDetailScreen(key.submissionId)
                            }
                            entry<Route.ConfigureMisc>(swipeDismiss = swipeDismiss) {
                                tools.alamobile.mod.ui.screen.configure.ConfigureMiscPager(0.dp)
                            }
                        }
                    }

                    // Ala Mobile 只用 miuix，UiMode 分支保留结构对齐但走同一路径。
                    when (uiState.uiMode) {
                        UiMode.Miuix -> Scaffold { navDisplay() }
                        UiMode.Material -> Scaffold { navDisplay() }
                    }
                }
            }
        }
    }
}
