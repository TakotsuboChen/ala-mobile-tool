package tools.alamobile.mod.ui.screen.overview

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.VolunteerActivism
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.BuildConfig
import tools.alamobile.mod.EulaManager
import tools.alamobile.mod.ui.EulaDialog
import tools.alamobile.mod.ui.LoginGateCoordinator
import tools.alamobile.mod.ui.SupportDialog
import tools.alamobile.mod.ui.UpdateDialog
import tools.alamobile.mod.ui.viewmodel.ConfigViewModel
import tools.alamobile.mod.update.UpdateCheckResult
import tools.alamobile.mod.update.UpdateChecker
import tools.alamobile.mod.update.UpdateInfo
import tools.alamobile.mod.update.UpdatePreferences
import tools.alamobile.mod.util.COEXISTENCE_PKG
import tools.alamobile.mod.util.GameVersionStatus
import tools.alamobile.mod.util.SUPPORTED_COEX_FIX
import tools.alamobile.mod.util.SUPPORTED_GAME_DISPLAY_VERSION
import tools.alamobile.mod.util.SUPPORTED_GAME_FIX_REMINDER
import tools.alamobile.mod.util.SUPPORTED_NPATCH_VERSION_CODE
import tools.alamobile.mod.util.checkGameVersion
import tools.alamobile.mod.util.openExternalUrl
import tools.alamobile.mod.util.MODULE_QQ_GROUP_CODE
import tools.alamobile.mod.util.openQqGroup
import tools.alamobile.mod.util.parseGameVersionName
import tools.alamobile.mod.util.readBuiltinNPatchMeta
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import tools.alamobile.mod.ui.util.overScrollTopAppBar

/**
 * 照搬 KernelSU `HomePagerMiuix`（HomeMiuix.kt:81）结构：
 * Scaffold + BlurredBar + TopAppBar + LazyColumn(overScrollVertical + scrollEndHaptic) + layerBackdrop。
 *
 * 三个 Card 保留 Ala Mobile 业务：ActivationCard / DeviceInfoCard / LinksCard。
 * InfoRow 保留手写（title/value 对齐的 Row），因为它不是 preference 项，
 * 是纯展示信息——KernelSU 的 InfoCard 也是手写 Row+Text。
 */
@Composable
fun OverviewPagerMiuix(
    uiState: tools.alamobile.mod.ui.viewmodel.ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = tools.alamobile.mod.ui.theme.LocalEnableBlur.current
    val backdrop = tools.alamobile.mod.ui.util.rememberBlurBackdrop(enableBlur)

    // EULA 启动门控：未同意当前版本协议时，在概览页 Scaffold popupHost 里先渲染 EULA 弹窗，
    // 优先级高于激活状态弹窗（NonRootConfirmDialog）。点「同意」后才放行激活弹窗。
    var eulaAccepted by remember {
        mutableStateOf(EulaManager.isAccepted(context))
    }
    // 冷启动已同意 → 立即向登录门控协调器汇报（登录门控优先级最低，等所有前置弹窗流程）。
    if (eulaAccepted) {
        LoginGateCoordinator.eulaDone = true
    }
    // OverlayDialog show 驱动退出动画：关闭时先把 eulaDialogVisible 翻 false 触发动画，
    // onDismissFinished 回调里再执行真正的状态变更。
    var eulaDialogVisible by remember { mutableStateOf(true) }
    var pendingEulaAction by remember { mutableStateOf<() -> Unit>({ }) }

    // ── 更新检查状态 ──
    // 弹窗优先级：EULA > 激活 > 更新 > 登录门控。更新弹窗只在 EULA 已同意时才触发。
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateDialogVisible by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 启动时清理旧版本 APK（游戏版本与内置框架状态已统一并入 ActivationCard 检测）
    LaunchedEffect(Unit) {
        // 清理旧版本 APK（用户已安装新版本时）
        UpdatePreferences.cleanupOldApkIfNeeded(context, BuildConfig.VERSION_CODE)

        // 更新检查不在此处跑：EULA 首次未同意时本 LaunchedEffect 跑完即死，若把
        // 检查内联在这里，全新安装路径永远不会触发更新检查（实测 2026-09-13：
        // stored=-1 → 同意后无任何 LaunchedEffect 重启 → updateCheckDone 恒 false
        // → 登录门控弹窗永不出现）。改为独立的 LaunchedEffect(eulaAccepted)，与
        // 激活弹窗（下方）同范式，同意 EULA 后补跑。
    }

    // 启动更新检查（2026-09-13 重构）：EULA 已同意后跑一次，出结果汇报登录门控。
    // 触发条件与「启动时」语义对齐——冷启动已同意时首帧即触发，未同意时等用户同意。
    LaunchedEffect(eulaAccepted) {
        if (!eulaAccepted) return@LaunchedEffect
        // 检查期间挡住登录门控（更新优先于登录），出结果后解锁——与「用户手动检查
        // 到更新」的既有 updateBlocking 语义一致（见 LoginGateCoordinator 注释）。
        LoginGateCoordinator.updateBlocking = true
        runStartupUpdateCheck(
            context = context,
            setChecking = { isCheckingUpdate = it },
            onUpdate = { info ->
                updateInfo = info
                showUpdateDialog = true
                updateDialogVisible = true
                // updateBlocking 已为 true；更新弹窗 onRequestClose 会翻 false。
            },
            onDone = {
                LoginGateCoordinator.updateCheckDone = true
                // 检查完成：只要更新弹窗没在展示（onUpdate 未触发 → 无新版本），
                // 就解除更新阻塞，放行登录门控。有更新时保持 true，由 UpdateDialog
                // 的 onRequestClose 翻 false。
                if (!showUpdateDialog) LoginGateCoordinator.updateBlocking = false
            },
        )
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "Ala Mobile Tool",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = {
            // EULA 弹窗先于 MiuixPopupHost 渲染：zIndex 天然高于激活弹窗，
            // 未同意时盖在激活弹窗之上；点同意后 eulaAccepted=true，EULA 消失放行激活弹窗。
            if (!eulaAccepted) {
                EulaDialog(
                    sections = EulaManager.EULA_SECTIONS,
                    footer = EulaManager.EULA_FOOTER,
                    show = eulaDialogVisible,
                    onAccept = {
                        // 先翻 false 触发退出动画，动画结束后 onDismissFinished 执行真正 accept
                        pendingEulaAction = {
                            EulaManager.accept(context)
                            eulaAccepted = true
                            LoginGateCoordinator.eulaDone = true
                        }
                        eulaDialogVisible = false
                    },
                    onExit = {
                        pendingEulaAction = {
                            (context as? android.app.Activity)?.finish()
                        }
                        eulaDialogVisible = false
                    },
                    onDismissFinished = {
                        pendingEulaAction()
                    }
                )
            }
            MiuixPopupHost()
            // 更新弹窗排最后，zIndex 最低，确保不与 EULA 和激活弹窗打架。
            // 强制升级：弹窗不可关闭（内部不传 onDismissRequest），唯一出路是
            // 「退出模块」(finish) 或完成更新自动安装；跳过版本机制已移除。
            if (showUpdateDialog && updateInfo != null) {
                UpdateDialog(
                    show = updateDialogVisible,
                    updateInfo = updateInfo!!,
                    onRequestClose = {
                        updateDialogVisible = false
                        LoginGateCoordinator.updateBlocking = false
                    },
                    onDismissFinished = {
                        showUpdateDialog = false
                    }
                )
            }
        },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ActivationCard()
                        DeviceInfoCard()
                        LinksCard(
                            onCheckUpdate = {
                                if (!isCheckingUpdate && eulaAccepted) {
                                    isCheckingUpdate = true
                                    android.widget.Toast.makeText(
                                        context,
                                        "正在检查更新...",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                    scope.launch {
                                        val channel = UpdatePreferences.getChannel(context)
                                        val t0 = android.os.SystemClock.elapsedRealtime()
                                        val result = UpdateChecker.checkLatest(channel)
                                        val elapsed = android.os.SystemClock.elapsedRealtime() - t0
                                        isCheckingUpdate = false
                                        when (result) {
                                            is UpdateCheckResult.Failed -> {
                                                tools.alamobile.mod.util.Logger.w(
                                                    "UpdateCheck",
                                                    "manual check channel=$channel → Failed in ${elapsed}ms"
                                                )
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "检查更新失败，请稍后重试",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            is UpdateCheckResult.NoUpdate -> {
                                                tools.alamobile.mod.util.Logger.i(
                                                    "UpdateCheck",
                                                    "manual check channel=$channel → NoUpdate in ${elapsed}ms"
                                                )
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "当前已是最新版本",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            is UpdateCheckResult.HasUpdate -> {
                                                val info = result.info
                                                val outdated = info.latestVersionCode != null &&
                                                    info.latestVersionCode > BuildConfig.VERSION_CODE
                                                tools.alamobile.mod.util.Logger.i(
                                                    "UpdateCheck",
                                                    "manual check channel=$channel → release tag=${info.tagName} " +
                                                        "latest=${info.latestVersionCode} current=${BuildConfig.VERSION_CODE} " +
                                                        "outdated=$outdated in ${elapsed}ms"
                                                )
                                                // 记录已知最新 versionCode（ForceUpdateGate 缓存写入源，同步跨包信箱）
                                                info.latestVersionCode?.let {
                                                    tools.alamobile.mod.update.ForceUpdateGate.recordLatestVersionCode(
                                                        context, it, info.latestVersionName
                                                    )
                                                }
                                                if (!outdated) {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "当前已是最新版本",
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                } else {
                                                    // 手动检查：不管是否跳过，有新版本就弹窗
                                                    updateInfo = info
                                                    showUpdateDialog = true
                                                    updateDialogVisible = true
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

/**
 * 启动自动更新检查的一段共享逻辑（2026-09-13 引入，修复「全新安装后登录弹窗不弹」）：
 * 检查当前渠道的更新，出结果后回调 [onDone] 一次，供登录门控置 updateCheckDone。
 *
 * `UpdateChecker.checkLatest` 内部已并发请求官方 API 与镜像站（gh-proxy），
 * 取先到者，总超时 15s——多镜像源都在这里覆盖，无需在本函数再加通道回落。
 *
 * @param setChecking 更新中标志回调（概览页的「检查更新」按钮态）。
 * @param onUpdate 命中「当前渠道有新版本」时回调（置弹窗状态）。
 * @param onDone 检查彻底出结果时回调一次（无论成功/失败/超时）——登录门控的
 *   updateCheckDone 汇报点，**必须保证恰好调用一次**。
 */
private suspend fun runStartupUpdateCheck(
    context: android.content.Context,
    setChecking: (Boolean) -> Unit,
    onUpdate: (UpdateInfo) -> Unit,
    onDone: () -> Unit,
) {
    setChecking(true)
    val channel = UpdatePreferences.getChannel(context)
    val t0 = android.os.SystemClock.elapsedRealtime()
    val result = UpdateChecker.checkLatest(channel)
    val elapsed = android.os.SystemClock.elapsedRealtime() - t0
    setChecking(false)

    when (result) {
        is UpdateCheckResult.HasUpdate -> {
            val info = result.info
            val outdated = info.latestVersionCode != null && info.latestVersionCode > BuildConfig.VERSION_CODE
            tools.alamobile.mod.util.Logger.i(
                "UpdateCheck",
                "startup check channel=$channel → release tag=${info.tagName} " +
                    "latest=${info.latestVersionCode} current=${BuildConfig.VERSION_CODE} " +
                    "outdated=$outdated in ${elapsed}ms"
            )
            // 记录已知最新 versionCode：游戏进程 ForceUpdateGate 秒判缓存的写入源（同步跨包信箱）
            info.latestVersionCode?.let {
                tools.alamobile.mod.update.ForceUpdateGate.recordLatestVersionCode(
                    context, it, info.latestVersionName
                )
            }
            if (outdated) {
                // 强制升级：不再检查跳过标记，有新版本必弹
                onUpdate(info)
            }
        }
        is UpdateCheckResult.NoUpdate -> tools.alamobile.mod.util.Logger.i(
            "UpdateCheck", "startup check channel=$channel → NoUpdate in ${elapsed}ms"
        )
        is UpdateCheckResult.Failed -> tools.alamobile.mod.util.Logger.w(
            "UpdateCheck", "startup check channel=$channel → Failed (network, fail-open) in ${elapsed}ms"
        )
    }
    onDone()
}

/**
 * 概览页激活卡片的统一状态（合并原顶部版本胶囊与模块激活检测，避免闪红及状态矛盾）。
 */
private sealed interface ActivationCardState {
    data class Adapted(val versionName: String) : ActivationCardState
    data object NotInstalled : ActivationCardState
    data class GameOutdated(val versionName: String) : ActivationCardState
    data class ModuleOutdated(val versionName: String) : ActivationCardState
    data class NotAdapted(val versionName: String) : ActivationCardState
    data class IncompatibleFramework(val versionName: String) : ActivationCardState
}

private data class ActivationCardVisual(
    val bgColor: Color,
    val titleColor: Color,
    val descColor: Color,
    val icon: ImageVector,
    val iconTint: Color,
    val title: String,
    val desc: String,
    val toast: String? = null,
)

private fun resolveActivationState(context: android.content.Context): ActivationCardState {
    val result = when (val version = checkGameVersion(context, COEXISTENCE_PKG)) {
        GameVersionStatus.NotInstalled -> ActivationCardState.NotInstalled
        is GameVersionStatus.NotAdapted -> ActivationCardState.NotAdapted(version.versionName)
        is GameVersionStatus.OutdatedBuild -> {
            val fix = parseGameVersionName(version.versionName)?.fix ?: 0
            if (fix < SUPPORTED_COEX_FIX) {
                ActivationCardState.GameOutdated(version.versionName)
            } else {
                ActivationCardState.ModuleOutdated(version.versionName)
            }
        }
        is GameVersionStatus.Adapted -> {
            val meta = readBuiltinNPatchMeta(context)
            if (meta != null &&
                meta.builtinExternalModule &&
                meta.versionCode == SUPPORTED_NPATCH_VERSION_CODE
            ) {
                ActivationCardState.Adapted(version.versionName)
            } else {
                ActivationCardState.IncompatibleFramework(version.versionName)
            }
        }
    }
    tools.alamobile.mod.util.Logger.i("AlaMobileTool", "ActivationCard state=$result")
    return result
}

private fun displayGameVersion(versionName: String): String =
    versionName.trim().ifEmpty { "未知版本" }

@Composable
private fun activationCardVisual(
    state: ActivationCardState?,
    isDark: Boolean,
): ActivationCardVisual {
    val expectedVersion = SUPPORTED_GAME_DISPLAY_VERSION
    val fixReminder = SUPPORTED_GAME_FIX_REMINDER
    val primaryText = if (isDark) Color.White else MiuixTheme.colorScheme.onSurface
    val secondaryText = if (isDark) Color(0xCCFFFFFF) else MiuixTheme.colorScheme.onSurfaceVariantSummary
    val greenBg = if (isDark) Color(0xFF1A3825) else Color(0xFFDFFAE4)
    val yellowBg = if (isDark) Color(0xFF3D3A1A) else Color(0xFFFAF4D6)
    val redBg = if (isDark) Color(0xFF3D1A1A) else Color(0xFFFAE4E4)

    return when (state) {
        null -> ActivationCardVisual(
            bgColor = MiuixTheme.colorScheme.surfaceContainer,
            titleColor = MiuixTheme.colorScheme.onSurface,
            descColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            icon = Icons.Rounded.Sync,
            iconTint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f),
            title = "检测中...",
            desc = "正在检测游戏版本与框架状态",
        )
        is ActivationCardState.Adapted -> ActivationCardVisual(
            bgColor = greenBg,
            titleColor = primaryText,
            descColor = secondaryText,
            icon = Icons.Rounded.CheckCircleOutline,
            iconTint = Color(0xFF36D167),
            title = "已适配",
            desc = "Ala Mobile Pro ${displayGameVersion(state.versionName)}",
        )
        ActivationCardState.NotInstalled -> {
            val msg = "请前往 QQ 群文件下载 Ala Mobile Pro $expectedVersion$fixReminder"
            ActivationCardVisual(
                bgColor = yellowBg,
                titleColor = primaryText,
                descColor = secondaryText,
                icon = Icons.Rounded.Download,
                iconTint = Color(0xFFFFB300),
                title = "未安装",
                desc = msg,
                toast = msg,
            )
        }
        is ActivationCardState.GameOutdated -> {
            val msg = "当前 ${displayGameVersion(state.versionName)} 过旧，请前往 QQ 群文件下载 Ala Mobile Pro $expectedVersion$fixReminder"
            ActivationCardVisual(
                bgColor = yellowBg,
                titleColor = primaryText,
                descColor = secondaryText,
                icon = Icons.Rounded.Update,
                iconTint = Color(0xFFFFB300),
                title = "游戏需更新",
                desc = msg,
                toast = msg,
            )
        }
        is ActivationCardState.ModuleOutdated -> {
            val msg = "当前游戏 ${displayGameVersion(state.versionName)} 较新，当前模块 ${BuildConfig.VERSION_NAME}，请前往 QQ 群文件下载最新 Ala Mobile Tool（注意看清 Fix 版本号）"
            ActivationCardVisual(
                bgColor = yellowBg,
                titleColor = primaryText,
                descColor = secondaryText,
                icon = Icons.Rounded.Update,
                iconTint = Color(0xFFFFB300),
                title = "模块需更新",
                desc = msg,
                toast = msg,
            )
        }
        is ActivationCardState.NotAdapted -> {
            val msg = "当前 ${displayGameVersion(state.versionName)} 未适配，仅支持 Ala Mobile Pro $expectedVersion，请前往 QQ 群文件下载对应版本$fixReminder"
            ActivationCardVisual(
                bgColor = redBg,
                titleColor = primaryText,
                descColor = secondaryText,
                icon = Icons.Rounded.ErrorOutline,
                iconTint = Color(0xFFFF5252),
                title = "未适配",
                desc = msg,
                toast = msg,
            )
        }
        is ActivationCardState.IncompatibleFramework -> {
            val msg = "当前 ${displayGameVersion(state.versionName)} 非配套内置 NPatch $SUPPORTED_NPATCH_VERSION_CODE，请前往 QQ 群文件下载 Ala Mobile Pro $expectedVersion$fixReminder"
            ActivationCardVisual(
                bgColor = redBg,
                titleColor = primaryText,
                descColor = secondaryText,
                icon = Icons.Rounded.GppBad,
                iconTint = Color(0xFFFF5252),
                title = "框架不兼容",
                desc = msg,
                toast = msg,
            )
        }
    }
}

@Composable
private fun ActivationCard() {
    val context = LocalContext.current
    var state by remember { mutableStateOf<ActivationCardState?>(null) }
    val isDark = isSystemInDarkTheme()

    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.IO) { resolveActivationState(context) }
    }

    val visual = activationCardVisual(state, isDark)
    val isAdapted = state is ActivationCardState.Adapted

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(color = visual.bgColor),
        onClick = {
            visual.toast?.let { msg ->
                android.widget.Toast.makeText(
                    context,
                    msg,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        },
        showIndication = true,
        pressFeedbackType = if (isAdapted) PressFeedbackType.Tilt else PressFeedbackType.Sink
    ) {
        // 用 matchParentSize() 让右下大图标不参与外层 Box 高度测量，
        // 卡片高度只由 minHeight=90.dp 与文案 Column 决定，超长文案自然增高不被裁切。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 90.dp)
        ) {
            Box(modifier = Modifier.matchParentSize()) {
                Icon(
                    imageVector = visual.icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(120.dp)
                        .align(Alignment.BottomEnd)
                        .offset(x = 35.dp, y = 25.dp),
                    tint = visual.iconTint
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 16.dp, end = 72.dp, bottom = 16.dp)
                    .align(Alignment.TopStart)
            ) {
                Text(
                    text = visual.title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = visual.titleColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = visual.desc,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = visual.descColor
                )
            }
        }
    }
}

@Composable
private fun DeviceInfoCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "设备信息",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            InfoRow(title = "版本名称", value = BuildConfig.VERSION_NAME)
            InfoRow(title = "版本号", value = BuildConfig.VERSION_CODE.toString())
            InfoRow(title = "安卓版本", value = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            InfoRow(title = "厂商", value = Build.MANUFACTURER)
            InfoRow(title = "型号", value = Build.MODEL)
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(text = value, fontSize = 15.sp)
    }
}

@Composable
private fun LinksCard(
    onCheckUpdate: () -> Unit
) {
    val context = LocalContext.current

    // 支持开发捐赠弹窗状态
    var showSupportDialog by remember { mutableStateOf(false) }
    var supportDialogVisible by remember { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            BasicComponent(
                title = "检查更新",
                summary = "点击检查 GitHub Releases",
                insideMargin = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                startAction = {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 12.dp),
                        tint = MiuixTheme.colorScheme.onBackground
                    )
                },
                onClick = onCheckUpdate
            )
            BasicComponent(
                title = "QQ 群",
                summary = "点击加入交流群",
                insideMargin = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                startAction = {
                    Icon(
                        imageVector = QqMark,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 12.dp),
                        tint = MiuixTheme.colorScheme.onBackground
                    )
                },
                onClick = {
                    openQqGroup(
                        context = context,
                        groupCode = MODULE_QQ_GROUP_CODE,
                    )
                }
            )
            BasicComponent(
                title = "GitHub 源代码",
                summary = "欢迎 Star、提交 Issue 与 PR",
                insideMargin = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                startAction = {
                    Icon(
                        imageVector = GithubMark,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 12.dp),
                        tint = MiuixTheme.colorScheme.onBackground
                    )
                },
                onClick = { openExternalUrl(context, "https://github.com/TakotsuboChen/ala-mobile-tool") }
            )
            BasicComponent(
                title = "支持开发",
                summary = "向开发者捐赠以表示支持",
                insideMargin = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                startAction = {
                    Icon(
                        imageVector = Icons.Rounded.VolunteerActivism,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 12.dp),
                        tint = MiuixTheme.colorScheme.onBackground
                    )
                },
                onClick = {
                    showSupportDialog = true
                    supportDialogVisible = true
                }
            )
        }
    }

    if (showSupportDialog) {
        SupportDialog(
            show = supportDialogVisible,
            onRequestClose = { supportDialogVisible = false },
            onDismissFinished = {
                showSupportDialog = false
            }
        )
    }
}

// ── 内嵌 SVG path → ImageVector ──
// compose-ui 的 PathParser 直接吃 SVG d 字符串（含 M/m/c/a/z 全命令），转成 PathNode 列表；
// 再在 path() DSL 的 PathBuilder lambda 里按 node 类型分发到对应方法。
// path 数据来自 simple-icons（CC0），24×24 viewBox，与 Material 图标坐标系一致。

private fun svgIcon(name: String, svgPath: String): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            PathParser().parsePathString(svgPath).toNodes().forEach { node ->
                when (node) {
                    is PathNode.MoveTo -> moveTo(node.x, node.y)
                    is PathNode.LineTo -> lineTo(node.x, node.y)
                    is PathNode.RelativeMoveTo -> moveToRelative(node.dx, node.dy)
                    is PathNode.RelativeLineTo -> lineToRelative(node.dx, node.dy)
                    is PathNode.HorizontalTo -> horizontalLineTo(node.x)
                    is PathNode.VerticalTo -> verticalLineTo(node.y)
                    is PathNode.RelativeHorizontalTo -> horizontalLineToRelative(node.dx)
                    is PathNode.RelativeVerticalTo -> verticalLineToRelative(node.dy)
                    is PathNode.CurveTo -> curveTo(node.x1, node.y1, node.x2, node.y2, node.x3, node.y3)
                    is PathNode.RelativeCurveTo -> curveToRelative(node.dx1, node.dy1, node.dx2, node.dy2, node.dx3, node.dy3)
                    is PathNode.QuadTo -> quadTo(node.x1, node.y1, node.x2, node.y2)
                    is PathNode.RelativeQuadTo -> quadToRelative(node.dx1, node.dy1, node.dx2, node.dy2)
                    is PathNode.ReflectiveCurveTo -> reflectiveCurveTo(node.x1, node.y1, node.x2, node.y2)
                    is PathNode.RelativeReflectiveCurveTo -> reflectiveCurveToRelative(node.dx1, node.dy1, node.dx2, node.dy2)
                    is PathNode.ReflectiveQuadTo -> reflectiveQuadTo(node.x, node.y)
                    is PathNode.RelativeReflectiveQuadTo -> reflectiveQuadToRelative(node.dx, node.dy)
                    is PathNode.ArcTo -> arcTo(node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta, node.isMoreThanHalf, node.isPositiveArc, node.arcStartX, node.arcStartY)
                    is PathNode.RelativeArcTo -> arcToRelative(node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta, node.isMoreThanHalf, node.isPositiveArc, node.arcStartDx, node.arcStartDy)
                    is PathNode.Close -> close()
                }
            }
        }
    }.build()

// GitHub mark（Octocat）。simple-icons GitHub path（24×24）。
val GithubMark: ImageVector = svgIcon(
    "GithubMark",
    "M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23.96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23.645 1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92.42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 22.092 24 17.592 24 12.297c0-6.627-5.373-12-12-12"
)

// QQ 企鹅 logo。simple-icons QQ path（24×24）。
val QqMark: ImageVector = svgIcon(
    "QqMark",
    "M21.395 15.035a40 40 0 0 0-.803-2.264l-1.079-2.695c.001-.032.014-.562.014-.836C19.526 4.632 17.351 0 12 0S4.474 4.632 4.474 9.241c0 .274.013.804.014.836l-1.08 2.695a39 39 0 0 0-.802 2.264c-1.021 3.283-.69 4.643-.438 4.673.54.065 2.103-2.472 2.103-2.472 0 1.469.756 3.387 2.394 4.771-.612.188-1.363.479-1.845.835-.434.32-.379.646-.301.778.343.578 5.883.369 7.482.189 1.6.18 7.14.389 7.483-.189.078-.132.132-.458-.301-.778-.483-.356-1.233-.646-1.846-.836 1.637-1.384 2.393-3.302 2.393-4.771 0 0 1.563 2.537 2.103 2.472.251-.03.581-1.39-.438-4.673"
)
