package tools.alamobile.mod.ui.screen.configure

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.BorderOuter
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.ui.MarkdownText
import tools.alamobile.mod.ui.FrameRateIcon
import tools.alamobile.mod.ui.MiscIcon
import tools.alamobile.mod.ui.OverlayIcon
import tools.alamobile.mod.ui.ResponseCurveIcon
import tools.alamobile.mod.ui.SteeringWheelIcon
import tools.alamobile.mod.ui.ToggleSettingsIcon
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.GlassBackIconButton
import tools.alamobile.mod.ui.util.LocalGestureDirectionLock
import tools.alamobile.mod.ui.util.blockScrollAxis
import tools.alamobile.mod.ui.util.isTabletContainer
import tools.alamobile.mod.ui.util.overScrollTopAppBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import tools.alamobile.mod.ui.viewmodel.ConfigUiState
import tools.alamobile.mod.ui.viewmodel.ConfigViewModel
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 配置页 Hub（2026-10-06 改版）：原本一页到底的四个区块（原生特性控制 / Overlay 控件 /
 * 响应曲线 / 杂项）拆成四张互不相连的入口卡片，点进去各是一个独立二级页。
 *
 * 结构照搬 KernelSU 的 "设置页 → ColorPalette/About 二级页" 模式：Hub 用
 * [ArrowPreference]（标题 + 右侧箭头 + 点击），二级页由 [Route] 驱动 push，
 * 页面骨架统一走 [ConfigureSubPageScaffold]。
 *
 * ⚠️ **不要给 Hub 卡片传 summary**（用户规格：无需描述文字）；卡片高度靠
 * [CONFIGURE_HUB_CARD_MIN_HEIGHT] 撑到"两行高度"，而不是靠空描述行凑。
 */
@Composable
fun ConfigurePagerMiuix(
    uiState: ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    val navigator = LocalNavigator.current
    val liveryBadges by tools.alamobile.mod.livery.LiveryStore.badges.collectAsStateWithLifecycle()
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "配置",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    // 方向锁为横向（正在横滑切页）时吃掉本页竖向增量——
                    // AwaitGesturePickup 复活接管也滚不动（见 GestureDirectionLock.kt）。
                    .blockScrollAxis(LocalGestureDirectionLock.current, Orientation.Vertical)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                // 底部额外留出底栏高度，避免底栏挡住页面底部内容。
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding() + bottomInnerPadding,
                    start = innerPadding.calculateStartPadding(LayoutDirection.Ltr),
                    end = innerPadding.calculateEndPadding(LayoutDirection.Ltr),
                ),
                overscrollEffect = null,
            ) {
                item {
                    val isTablet = isTabletContainer()
                    val hubEntries = listOf(
                        ConfigureHubEntry(ToggleSettingsIcon, "常规") { navigator.push(Route.ConfigureGeneral) },
                        ConfigureHubEntry(OverlayIcon, "叠加层") { navigator.push(Route.ConfigureOverlay) },
                        ConfigureHubEntry(SteeringWheelIcon, "操控") { navigator.push(Route.ConfigureControls) },
                        ConfigureHubEntry(ResponseCurveIcon, "响应曲线") { navigator.push(Route.ConfigureCurves) },
                        ConfigureHubEntry(Icons.Rounded.Palette, "涂装", liveryBadges.totalMine) { navigator.push(Route.Livery) },
                        ConfigureHubEntry(MiscIcon, "杂项") { navigator.push(Route.ConfigureMisc) },
                    )
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp),
                    ) {
                        if (isTablet) {
                            // 平板保持原有单列行式入口卡片。
                            hubEntries.forEach { entry ->
                                ConfigureHubCard(
                                    icon = entry.icon,
                                    title = entry.title,
                                    badgeCount = entry.badgeCount,
                                    square = false,
                                    onClick = entry.onClick,
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        } else {
                            // 手机：正方形两列入口卡片（图标 + 标题居中）。
                            hubEntries.chunked(2).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    row.forEach { entry ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            ConfigureHubCard(
                                                icon = entry.icon,
                                                title = entry.title,
                                                badgeCount = entry.badgeCount,
                                                square = true,
                                                onClick = entry.onClick,
                                            )
                                        }
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Hub 入口卡片高度。**= 一行普通 preference 项的"两行高度"**（标题 17sp + 描述 14sp
 * + 上下各 16dp 内边距 ≈ 72dp）。Hub 卡片只有标题一行，若不设下限会比普通设置项
 * 明显矮一截（BasicComponent 自身下限只有 56dp），观感不统一（用户 2026-10-06 明确
 * 要求"维持两行的高度"）。
 */
private val CONFIGURE_HUB_CARD_MIN_HEIGHT = 72.dp

private data class ConfigureHubEntry(
    val icon: ImageVector,
    val title: String,
    val badgeCount: Int = 0,
    val onClick: () -> Unit,
)

/**
 * Hub 入口卡片。
 * - 平板（[square] = false）：Card 包裹的 ArrowPreference（标题 + 图标 + 右侧箭头 + 点击），单列。
 * - 手机（[square] = true）：正方形卡片，图标与标题居中（两列网格；2026-12-24 用户定案）。
 */
@Composable
private fun ConfigureHubCard(
    icon: ImageVector,
    title: String,
    badgeCount: Int = 0,
    square: Boolean = false,
    onClick: () -> Unit,
) {
    if (square) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = onClick,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        modifier = Modifier.size(40.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(10.dp))
                    top.yukonga.miuix.kmp.basic.Text(
                        text = title,
                        fontSize = MiuixTheme.textStyles.headline1.fontSize,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        color = colorScheme.onBackground,
                        maxLines = 2,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                if (badgeCount > 0) {
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                        tools.alamobile.mod.ui.screen.livery.LiveryNumericBadge(count = badgeCount)
                    }
                }
            }
        }
    } else {
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = title,
                modifier = Modifier.heightIn(min = CONFIGURE_HUB_CARD_MIN_HEIGHT),
                startAction = {
                    Icon(
                        imageVector = icon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground,
                    )
                },
                endActions = {
                    if (badgeCount > 0) {
                        tools.alamobile.mod.ui.screen.livery.LiveryNumericBadge(count = badgeCount)
                    }
                },
                onClick = onClick,
            )
        }
    }
}

/**
 * 配置二级页共用的骨架：TopAppBar（标题 + 返回箭头）+ 毛玻璃 + LazyColumn。
 *
 * 与 Hub 页外壳一致（同 12dp 页边距 / 12dp 卡间距 / 同 blur backdrop / 同边到边
 * inset 处理），差别只有：标题可变、多一个返回箭头、内容由调用方传入。
 */
@Composable
private fun ConfigureSubPageScaffold(
    title: String,
    bottomInnerPadding: Dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(12.dp),
    content: @Composable () -> Unit,
) {
    val navigator = LocalNavigator.current
    val liveryBadges by tools.alamobile.mod.livery.LiveryStore.badges.collectAsStateWithLifecycle()
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = title,
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { navigator.pop() })
                },
            )
        },
        popupHost = { },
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
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding() + bottomInnerPadding,
                    start = innerPadding.calculateStartPadding(LayoutDirection.Ltr),
                    end = innerPadding.calculateEndPadding(LayoutDirection.Ltr),
                ),
                overscrollEffect = null,
            ) {
                item {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp),
                        verticalArrangement = verticalArrangement
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

// ── 二级页 1：常规（解锁 / 界面 / 图形 / 辅助 四个分组）──

/** 二级页分组小标题（miuix SmallTitle）；上远下近由各元素自身 padding 表达，不用 spacedBy。 */
@Composable
private fun ConfigureGroupTitle(text: String) {
    SmallTitle(
        text = text,
        textColor = colorScheme.onBackground.copy(alpha = 0.6f),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun ConfigureGeneralScreen(
    uiState: ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    // 强制全局 120 FPS 锁帧说明弹窗：每次从「关」切到「开」时立即生效并弹（同下）。
    var showForce120FpsWarnDialog by remember { mutableStateOf(false) }
    // DirectTAA v1 实验性抗锯齿开启确认弹窗：从其他档位切到 DirectTAA v1 时弹，点确认后才生效。
    var showDirectTaaWarnDialog by remember { mutableStateOf(false) }

    // 物理横屏原生分辨率（宽 × 高），与游戏侧 Display.main.systemWidth/Height 对齐。
    val generalContext = androidx.compose.ui.platform.LocalContext.current
    val (nativeScreenW, nativeScreenH) = remember(generalContext) {
        val wm = generalContext.getSystemService(android.view.WindowManager::class.java)
        val bounds = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && wm != null) {
            wm.maximumWindowMetrics.bounds
        } else {
            val dm = generalContext.resources.displayMetrics
            android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
        val w = maxOf(bounds.width(), bounds.height()).coerceAtLeast(640)
        val h = minOf(bounds.width(), bounds.height()).coerceAtLeast(360)
        Pair(w, h)
    }

    ConfigureSubPageScaffold("常规", bottomInnerPadding, verticalArrangement = Arrangement.Top) {
        ConfigureGroupTitle("解锁")
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            SwitchPreference(
                title = "解锁付费内容",
                summary = "强制解锁 DLC 和 IAP",
                startAction = {
                    Icon(
                        Icons.Rounded.LockOpen,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableUnlock,
                onCheckedChange = actions::setEnableUnlock
            )
        }

        ConfigureGroupTitle("界面")
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            SwitchPreference(
                title = "隐藏油门和刹车按键",
                summary = "隐藏原生油门和刹车，保留离合",
                startAction = {
                    Icon(
                        Icons.Rounded.VisibilityOff,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.hideGamePedals,
                onCheckedChange = actions::setHideGamePedals
            )
        }

        ConfigureGroupTitle("图形")
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            // 强制全局 120 FPS：移动端设置页「画面 → 帧率」只有 30 / 60 两项，
            // 玩家够不到 120（引擎本身支持三档，120 那一支只存在于 PC 版画布）。
            // 开启后模块 hook Application.set_targetFrameRate，把入参 30/60 改写
            // 为 120 —— 不写游戏字段，故不改动用户存档、不影响设置页显示。
            // 默认关：本作 DynamicResolution 是禁用状态，没有自动降分辨率兜底，
            // 性能不足的机型强推 120 可能反而更不稳。
            SwitchPreference(
                title = "强制全局 120 FPS",
                summary = "可能增加发热与耗电",
                startAction = {
                    Icon(
                        FrameRateIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableForce120Fps,
                // 从「关」切到「开」时先让开关生效（立即开启），再弹锁帧说明弹窗。
                // 关方向不弹；已经是开的时候重复回调也不弹（`!uiState.…` 拦住）。
                onCheckedChange = { on ->
                    if (on && !uiState.enableForce120Fps) {
                        showForce120FpsWarnDialog = true
                    }
                    actions.setEnableForce120Fps(on)
                }
            )
            AnimatedVisibility(
                visible = uiState.renderResolutionMode == ModConfig.RenderResolutionMode.CUSTOM,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                top.yukonga.miuix.kmp.basic.HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            OverlayDropdownPreference(
                title = "覆盖渲染分辨率",
                summary = "覆写游戏渲染分辨率，支持突破原生 80% 上限",
                items = ModConfig.RenderResolutionMode.entries.map {
                    renderResolutionModeName(it)
                },
                startAction = {
                    Icon(
                        Icons.Rounded.AspectRatio,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.RenderResolutionMode.entries.indexOf(
                    uiState.renderResolutionMode
                ),
                onSelectedIndexChange = { index ->
                    actions.setRenderResolutionMode(
                        ModConfig.RenderResolutionMode.entries[index]
                    )
                },
            )
            AnimatedVisibility(
                visible = uiState.renderResolutionMode == ModConfig.RenderResolutionMode.CUSTOM,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    SliderPreference(
                        title = "分辨率",
                        value = uiState.renderResolutionPercent.toFloat(),
                        onValueChange = { v ->
                            actions.setRenderResolutionPercent(v.roundToInt())
                        },
                        valueRange = ModConfig.RENDER_RESOLUTION_MIN_PERCENT.toFloat()..ModConfig.RENDER_RESOLUTION_MAX_PERCENT.toFloat(),
                        displayFormat = { v ->
                            val pct = v.roundToInt()
                            val rw = ((nativeScreenW * pct / 100.0).roundToInt()) and -2
                            val rh = ((nativeScreenH * pct / 100.0).roundToInt()) and -2
                            "$pct% ($rw × $rh)"
                        },
                        icon = Icons.Rounded.Tune
                    )
                    top.yukonga.miuix.kmp.basic.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
            OverlayDropdownPreference(
                title = "覆盖抗锯齿（实验性）",
                summary = "替换游戏原生的软件抗锯齿",
                items = ModConfig.HardwareAaMode.entries.map {
                    hardwareAaModeName(it)
                },
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.AntiAliasingIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.HardwareAaMode.entries.indexOf(
                    uiState.hardwareAaMode
                ),
                onSelectedIndexChange = { index ->
                    val target = ModConfig.HardwareAaMode.entries[index]
                    if (target == ModConfig.HardwareAaMode.TAA && uiState.hardwareAaMode != ModConfig.HardwareAaMode.TAA) {
                        showDirectTaaWarnDialog = true
                    } else {
                        actions.setHardwareAaMode(target)
                    }
                },
            )
        }

        ConfigureGroupTitle("辅助")
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            SwitchPreference(
                title = "自动 DRS 与 AA",
                summary = "在规定的区域自动打开减阻系统与主动空力套件",
                startAction = {
                    Icon(
                        Icons.Rounded.Air,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableAutoDrs,
                onCheckedChange = actions::setEnableAutoDrs
            )
            SwitchPreference(
                title = "自锁式超车按键",
                summary = "恢复老版的点按切换形式",
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.BoostIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableOvertakeLatch,
                onCheckedChange = actions::setEnableOvertakeLatch
            )
            SwitchPreference(
                title = "禁止删除下一圈成绩",
                summary = "冲出赛道限制时只删除本圈成绩，大幅提升刷圈效率",
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.ForbidIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableProtectNextLap,
                onCheckedChange = actions::setEnableProtectNextLap
            )
        }
    }

    // 强制全局 120 FPS 锁帧说明（每次从「关」切到「开」时立即生效并弹出）：
    // 告知部分机型锁 60 帧为系统调度所致，并给出已知 ColorOS 应用增强服务排查路径。
    NativeFeatureNoticeDialog(
        show = showForce120FpsWarnDialog,
        title = "⚠️部分机型锁帧说明",
        text = "部分机型仍然会锁 60 帧，这是系统调度所致，并非模块问题。" +
            "目前已知 OPPO/一加的 ColorOS 系统可通过关闭「系统与更新 - 增强服务 - 应用增强服务」" +
            "解除锁帧（不保证 100% 成功，已有失败案例），其他机型若存在锁帧情况请自行排查解决。",
        onDismiss = { showForce120FpsWarnDialog = false },
    )

    // DirectTAA v1 实验性抗锯齿确认弹窗：标题居中，正文左对齐可滚动，确认后才切换。
    OverlayDialog(
        show = showDirectTaaWarnDialog,
        title = "⚠️ DirectTAA v1 说明",
        onDismissRequest = { showDirectTaaWarnDialog = false },
        onDismissFinished = { },
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                MarkdownText(
                    markdown = DIRECT_TAA_V1_WARN_MARKDOWN,
                    modifier = Modifier.weight(1f, fill = false),
                    maxHeightFraction = 0.55f,
                    textSizeSp = 14f,
                )
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { showDirectTaaWarnDialog = false },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(20.dp))
                    TextButton(
                        text = "确认开启",
                        onClick = {
                            showDirectTaaWarnDialog = false
                            actions.setHardwareAaMode(ModConfig.HardwareAaMode.TAA)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    )
}

// ── 二级页 1b：操控 ──

@Composable
fun ConfigureControlsScreen(
    uiState: ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    // ABS 自定义切换警示弹窗：每次从默认切到自定义时弹（不是只弹首次）。
    var showAbsWarnDialog by remember { mutableStateOf(false) }
    // 解除转向限制警示弹窗：每次从「关」切到「开」时弹（不是只弹首次）。
    // 语义 = **立即开启 + 仅告知**（用户 2026-10-25 定案）：开关先落库、功能
    // 已生效，弹窗只是把「为什么会觉得车变得不一样」讲清楚，不给「取消」。
    // 与 ABS 警示同模式（单按钮「我已了解」），但正文长得多 ⇒ 走 MarkdownText
    // + 阅读门控（见页面末尾的弹窗实现）。
    var showSteerUnlockWarnDialog by remember { mutableStateOf(false) }

    ConfigureSubPageScaffold("操控", bottomInnerPadding) {
        Card(modifier = Modifier.fillMaxWidth()) {
            // 解除最大转向角度限制：游戏按车速把每只轮子的最大转向角往下压
            //（车速越高能打的角度越小）。开启后丢弃 SetMaxSteeringAngle 的入参、
            // 改用静态基础转角，轮子始终保有 prefab 里的原始最大转向角。
            // 默认关 —— 改变游戏原生转向手感，由用户主动选择。
            SwitchPreference(
                title = "解除最大转向角度限制",
                summary = "允许的最大转向角度随车速增大而减小，开启后解除该限制",
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.SteeringWheelIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableUnlockSteerAngle,
                // 从「关」切到「开」时先让开关生效（立即开启），再弹告知弹窗。
                // 关方向不弹；已经是开的时候重复回调也不弹（`!uiState.…` 拦住）。
                onCheckedChange = { on ->
                    if (on && !uiState.enableUnlockSteerAngle) {
                        showSteerUnlockWarnDialog = true
                    }
                    actions.setEnableUnlockSteerAngle(on)
                }
            )
            // TC 调节：游戏设置没有任何 TC 参数可调（仅手柄生效的
            // 开关且被游戏每帧覆写），模块档位是移动端唯一调节途径。
            // 游戏默认 = 纯透传；自定义展开强度/时机两个滑条。
            // 分隔线成组逻辑：游戏默认（子卡片全收）时 TC 行与前后
            // 行无分隔线，完全融入卡片；自定义时整块上下各一条线
            //（下线在 Column 内部，跟随内层收回动画——TC 关闭时
            // 贴削减强度下边缘，不关时贴介入时机下边缘）。
            AnimatedVisibility(
                visible = uiState.tcMode == ModConfig.TcMode.CUSTOM,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                top.yukonga.miuix.kmp.basic.HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            OverlayDropdownPreference(
                title = "牵引力控制",
                summary = "调整游戏原生 TC",
                items = ModConfig.TcMode.entries.map { tcModeName(it) },
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.TcIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.TcMode.entries.indexOf(uiState.tcMode),
                onSelectedIndexChange = { index ->
                    actions.setTcMode(ModConfig.TcMode.entries[index])
                },
            )
            AnimatedVisibility(
                visible = uiState.tcMode == ModConfig.TcMode.CUSTOM,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    // 强度档 = TractionFilter 返回值插值 mix
                    //（等价于把游戏削减系数 0.85 缩放为 0.85×mix）。
                    SliderPreference(
                        title = "削减强度",
                        summary = "修改 TractionFilter 返回值",
                        value = ModConfig.TcStrength.entries.indexOf(uiState.tcStrength).toFloat(),
                        onValueChange = { v ->
                            actions.setTcStrength(
                                ModConfig.TcStrength.entries[
                                    v.roundToInt().coerceIn(0, ModConfig.TcStrength.entries.lastIndex)
                                ]
                            )
                        },
                        valueRange = 0f..(ModConfig.TcStrength.entries.lastIndex).toFloat(),
                        displayFormat = { v ->
                            tcStrengthName(
                                ModConfig.TcStrength.entries[
                                    v.roundToInt().coerceIn(0, ModConfig.TcStrength.entries.lastIndex)
                                ]
                            )
                        },
                        icon = Icons.Rounded.Tune
                    )
                    // 强度=关闭时 TC 整体不介入，时机无意义 → 卡片收回，
                    // 走既有 enableTc=false 的 return accel 关闭路径。
                    AnimatedVisibility(
                        visible = uiState.tcStrength != ModConfig.TcStrength.OFF,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SliderPreference(
                            title = "介入时机",
                            summary = "修改介入的滑移指标条件",
                            value = ModConfig.TcTiming.entries.indexOf(uiState.tcTiming).toFloat(),
                            onValueChange = { v ->
                                actions.setTcTiming(
                                    ModConfig.TcTiming.entries[
                                        v.roundToInt().coerceIn(0, ModConfig.TcTiming.entries.lastIndex)
                                    ]
                                )
                            },
                            valueRange = 0f..(ModConfig.TcTiming.entries.lastIndex).toFloat(),
                            displayFormat = { v ->
                                tcTimingName(
                                    ModConfig.TcTiming.entries[
                                        v.roundToInt().coerceIn(0, ModConfig.TcTiming.entries.lastIndex)
                                    ]
                                )
                            },
                            icon = Icons.Rounded.Bolt
                        )
                    }
                    // TC 区域下分隔线：放 Column 末尾使其跟随内层
                    // 收回动画，下边缘自动贴住最后可见项。
                    top.yukonga.miuix.kmp.basic.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
            // ABS 调节：游戏默认 ABS 方波泄压（b=0）过度保护——
            // 全段几乎不锁死；且制动基数病态地强（关 ABS 100% 重刹
            // 秒锁死）。游戏默认 = 纯透传；自定义展开干预强度滑条。
            // "最大制动压力"是 ABS 下方独立项：制动基数修复与 ABS
            // 模式正交（默认/关闭档下也生效）。分隔线成组逻辑同 TC 区，
            // 上分隔线与 TC 区下分隔线条件互斥（TC 自定义时其内层
            // Column 末尾已有下线，两条背靠背会叠成一条粗线）。
            AnimatedVisibility(
                visible = uiState.absMode == ModConfig.AbsMode.CUSTOM &&
                    uiState.tcMode != ModConfig.TcMode.CUSTOM,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                top.yukonga.miuix.kmp.basic.HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            OverlayDropdownPreference(
                title = "防抱死制动系统",
                summary = "调整游戏原生 ABS",
                items = ModConfig.AbsMode.entries.map { absModeName(it) },
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.AbsIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.AbsMode.entries.indexOf(uiState.absMode),
                onSelectedIndexChange = { index ->
                    val newMode = ModConfig.AbsMode.entries[index]
                    // 每次从默认切到自定义：弹警示——减弱干预后重刹
                    // 易锁死，提醒配合下调最大制动压力。
                    if (uiState.absMode == ModConfig.AbsMode.DEFAULT &&
                        newMode == ModConfig.AbsMode.CUSTOM
                    ) {
                        showAbsWarnDialog = true
                    }
                    actions.setAbsMode(newMode)
                },
            )
            AnimatedVisibility(
                visible = uiState.absMode == ModConfig.AbsMode.CUSTOM,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    // 干预强度 = pulse 释放深度 b(0x3E0) 覆写：
                    // 游戏默认配平下 b=0，pulse 帧完全泄压，方波
                    // [F_base·Ω, 0] 平均 0.5；抬 b 抬方波平均 (1+b)/2。
                    SliderPreference(
                        title = "干预强度",
                        summary = "修改干预制动偏置",
                        value = ModConfig.AbsStrength.entries.indexOf(uiState.absStrength).toFloat(),
                        onValueChange = { v ->
                            actions.setAbsStrength(
                                ModConfig.AbsStrength.entries[
                                    v.roundToInt().coerceIn(0, ModConfig.AbsStrength.entries.lastIndex)
                                ]
                            )
                        },
                        valueRange = 0f..(ModConfig.AbsStrength.entries.lastIndex).toFloat(),
                        displayFormat = { v ->
                            absStrengthName(
                                ModConfig.AbsStrength.entries[
                                    v.roundToInt().coerceIn(0, ModConfig.AbsStrength.entries.lastIndex)
                                ]
                            )
                        },
                        icon = Icons.Rounded.Tune
                    )
                    // ABS 区域下分隔线：放 Column 末尾跟随收回
                    // 动画，下边缘自动贴住最后可见项（同 TC 区）。
                    top.yukonga.miuix.kmp.basic.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
            // 最大制动压力（v6，2026-08-29）：踏板行程标尺等比映射
            // 0-100% → 0-s·T_b，任何车速下允许的压力上限封顶保持在
            // 原生 F_base(v)（输出 = min(s·T_b·p, F_base)），与 ABS
            // 档位/开关完全无关（native abs_remap_brake_request，
            // 0xF0 饱和重映射）。50-100% 无级（下限 50% 防呆保留）。
            SliderPreference(
                title = "最大制动压力",
                summary = "调整游戏制动摩擦扭矩上限",
                value = uiState.absPressure,
                onValueChange = { v ->
                    actions.setAbsPressure((v * 100).roundToInt() / 100f)
                },
                valueRange = 0.5f..1.0f,
                displayFormat = { v -> "${(v * 100).roundToInt()}%" },
                icon = tools.alamobile.mod.ui.BrakeCurveIcon
            )
        }
    }

    // ABS 自定义切换警示（每次从默认切到自定义时弹出）。标题居中（OverlayDialog
    // 自带）、正文左对齐、单按钮"我已了解"。文案说明制动基数与锁死风险的
    // 因果关系——减弱干预档 + 原厂病态强制动基数 = 重刹严重锁死。
    // 常驻组合树 + show 驱动进出动画（与 SupportDialog/EulaDialog 同模式）：
    // 不能用 if 条件挂载——关闭时组件被直接移出组合树，退出动画没有机会播放
    //（表现为闪现消失）。
    NativeFeatureNoticeDialog(
        show = showAbsWarnDialog,
        title = "⚠️建议调整最大制动压力",
        text = "由于 Ala Mobile 的制动摩擦扭矩上限显著超出最大垂直载荷下的抓地力极限，" +
            "若调低 ABS 档位，重刹可能将会出现严重锁死情况，" +
            "强烈建议您适当下调最大制动压力",
        onDismiss = { showAbsWarnDialog = false },
    )

    // 解除转向限制警示（每次从「关」切到「开」时弹）。**开关已生效**，本弹窗
    // 只解释驾驶特性的变化，不给「取消」——「取消」会与"已生效"自相矛盾。
    //
    // 为什么正文需要滚动 + 阅读门控：全文约 350 字，必然超出 `DialogContentLayout`
    // 的 2/3 屏硬上限 ⇒ 正文必须 `weight(1f, fill = false)` 成为可让渡空间的一方，
    // 否则 Column 会把「我已了解」按钮从 40dp 最小高压成十几 dp 的窄条（平板实测
    // 14.5dp，见 CLAUDE.md 弹窗条目）。门控与 [PaddockGuideDialog] 同模式：
    // `maxValue == 0`（视口容得下、无需滚动）也算已读。
    //
    // 正文用 MarkdownText 而非裸 Text：中间那句「**并非是因为修改了物理特性导致的**」
    // 是本条提示的落点，必须真正加粗才立得住。
    val steerWarnScrollState = rememberScrollState()
    val steerWarnHasRead by remember(steerWarnScrollState) {
        derivedStateOf {
            steerWarnScrollState.maxValue == 0 ||
                steerWarnScrollState.value >= steerWarnScrollState.maxValue
        }
    }
    OverlayDialog(
        show = showSteerUnlockWarnDialog,
        title = "⚠️开启后将显著改变驾驶特性",
        onDismissRequest = { showSteerUnlockWarnDialog = false },
        onDismissFinished = { },
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                MarkdownText(
                    markdown = STEER_UNLOCK_WARN_MARKDOWN,
                    modifier = Modifier.weight(1f, fill = false),
                    maxHeightFraction = 0.55f,
                    textSizeSp = 14f,
                    scrollState = steerWarnScrollState,
                )
                Spacer(modifier = Modifier.height(20.dp))
                TextButton(
                    text = if (steerWarnHasRead) "我已了解" else "请先阅读说明",
                    onClick = { showSteerUnlockWarnDialog = false },
                    enabled = steerWarnHasRead,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    )
}

/**
 * 单按钮告知弹窗：标题居中（OverlayDialog 自带）、正文左对齐、底部单按钮「我已了解」。
 *
 * 常驻组合树 + [show] 驱动进出动画（禁止 `if` 卸载以免丢退出动画）；正文加
 * `weight(1f, fill = false) + verticalScroll`，防止横屏或超大字体下按钮被
 * `DialogContentLayout` 2/3 屏高上限压扁。
 */
@Composable
private fun NativeFeatureNoticeDialog(
    show: Boolean,
    title: String,
    text: String,
    onDismiss: () -> Unit,
) {
    OverlayDialog(
        show = show,
        title = title,
        onDismissRequest = onDismiss,
        onDismissFinished = { },
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = text,
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                )
                Spacer(modifier = Modifier.height(20.dp))
                TextButton(
                    text = "我已了解",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    )
}

/**
 * 「解除最大转向角度限制」开启时的说明正文（Markdown）。
 *
 * 结构是三段论：① 现象成因（游戏按车速削减转角上限）→ ② 两种可预期的变化
 * 及各自的真实原因（低速推头 = 输入角度过大；高速"轨道车" = 原先被压得太小，
 * **不是改了物理**）→ ③ 两条解法（改操控习惯 / 调低灵敏度）。
 *
 * ⚠️ 段落之间必须留空行——[MarkdownText] 的解析器把**连续非空行合并成一段**
 * （段内以空格拼接），不留空行会整篇糊成一大坨。
 * ⚠️ 弹窗里不要再加 `##` 标题：OverlayDialog 自带居中粗体标题，正文再出标题
 * 会出现两级标题打架。
 */
private const val STEER_UNLOCK_WARN_MARKDOWN = """由于 Ala Mobile 会随着车速度的增大而大幅削减转向角度上限，因此打开此开关后，无论是低速弯还是高速弯，如果你仍保持原来的操控习惯不变，实际的转向输入会远远大于先前的原生状态。

你可能会注意到低速弯推头与高速弯“轨道车”两种显著变化，其根本原因是解除转向限制之后，你用原来的习惯会不自觉地比之前输入的转向角度大得多，而转向角度过大不仅会导致低速弯推头，而且是低速弯、发卡弯中最典型的人为推头诱因之一。

高速弯则因为原生状态下转向角度被限制得太小，解除限制之后反而能更加充分利用抓地力，**并非是因为修改了物理特性导致的**。

要解决解除限制后的低速弯推头的问题，一种方法是改变操控习惯，人为减小陀螺仪偏转角度，从而使实际输入的转向角度尽可能向原生状态下靠拢。另一种方法是在游戏设置中大幅调低灵敏度，从而在同样的陀螺仪偏转角度下获得与原生状态相似的实际转向角度。"""

// ── 二级页 2：Overlay 控件 ──

@Composable
fun ConfigureOverlayScreen(
    uiState: ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    ConfigureSubPageScaffold("叠加层", bottomInnerPadding) {
        Card(modifier = Modifier.fillMaxWidth()) {
            OverlayDropdownPreference(
                title = "线性踏板",
                summary = "悬浮窗踏板覆盖游戏输入",
                items = ModConfig.PedalMode.entries.map { modeName(it) },
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.PedalsIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.PedalMode.entries.indexOf(uiState.pedalMode),
                onSelectedIndexChange = { index ->
                    actions.setPedalMode(ModConfig.PedalMode.entries[index])
                },
            )
            // 死区和过渡点只在单踏板模式下有意义。
            AnimatedVisibility(
                visible = uiState.pedalMode == ModConfig.PedalMode.SINGLE,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    SliderPreference(
                        title = "死区",
                        summary = "踏板中间过渡区域的无效范围",
                        value = uiState.pedalDeadzone,
                        onValueChange = actions::setPedalDeadzone,
                        valueRange = 0f..0.2f,
                        displayFormat = { String.format("%.0f%%", it * 100) },
                        icon = Icons.Rounded.Straighten
                    )
                    SliderPreference(
                        title = "过渡点",
                        summary = "油门和刹车的分界位置",
                        value = uiState.pedalTransition,
                        onValueChange = actions::setPedalTransition,
                        valueRange = 0.2f..0.8f,
                        displayFormat = { String.format("%.0f%%", it * 100) },
                        icon = Icons.Rounded.SwapVert
                    )
                }
            }
            // 双踏板模式专属配置。
            AnimatedVisibility(
                visible = uiState.pedalMode == ModConfig.PedalMode.DUAL,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    OverlayDropdownPreference(
                        title = "踏板优先级",
                        summary = "双踏板同时按下时的优先策略",
                        items = ModConfig.PedalPriority.entries.map { priorityName(it) },
                        startAction = {
                            Icon(
                                Icons.Rounded.PriorityHigh,
                                modifier = Modifier.padding(end = 6.dp),
                                contentDescription = null,
                                tint = colorScheme.onBackground
                            )
                        },
                        selectedIndex = ModConfig.PedalPriority.entries.indexOf(uiState.pedalPriority),
                        onSelectedIndexChange = { index ->
                            actions.setPedalPriority(ModConfig.PedalPriority.entries[index])
                        },
                    )
                    // 根据油门数值判断 → 显示油门过渡点滑块
                    AnimatedVisibility(
                        visible = uiState.pedalPriority == ModConfig.PedalPriority.THROTTLE_VALUE,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SliderPreference(
                            title = "油门过渡点",
                            summary = "油门值超过此点则油门优先，否则刹车优先",
                            value = uiState.throttleTransition,
                            onValueChange = actions::setThrottleTransition,
                            valueRange = 0.01f..0.99f,
                            displayFormat = { String.format("%.0f%%", it * 100) },
                            icon = Icons.Rounded.SwapVert
                        )
                    }
                    // 根据刹车数值判断 → 显示刹车过渡点滑块
                    AnimatedVisibility(
                        visible = uiState.pedalPriority == ModConfig.PedalPriority.BRAKE_VALUE,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SliderPreference(
                            title = "刹车过渡点",
                            summary = "刹车值超过此点则刹车优先，否则油门优先",
                            value = uiState.brakeTransition,
                            onValueChange = actions::setBrakeTransition,
                            valueRange = 0.01f..0.99f,
                            displayFormat = { String.format("%.0f%%", it * 100) },
                            icon = Icons.Rounded.SwapVert
                        )
                    }
                    OverlayDropdownPreference(
                        title = "踏板方向反转",
                        summary = "反转踏板的行程填充方向",
                        items = ModConfig.PedalInvert.entries.map { invertName(it) },
                        startAction = {
                            Icon(
                                Icons.Rounded.Flip,
                                modifier = Modifier.padding(end = 6.dp),
                                contentDescription = null,
                                tint = colorScheme.onBackground
                            )
                        },
                        selectedIndex = ModConfig.PedalInvert.entries.indexOf(uiState.pedalInvert),
                        onSelectedIndexChange = { index ->
                            actions.setPedalInvert(ModConfig.PedalInvert.entries[index])
                        },
                    )
                }
            }

            // ── Overlay 视觉属性（所有踏板模式通用）──
            SliderPreference(
                title = "控件透明度",
                summary = "整个控件的透明度",
                value = uiState.overlayAlpha,
                onValueChange = actions::setOverlayAlpha,
                valueRange = 0f..1f,
                displayFormat = { String.format("%.0f%%", it * 100) },
                icon = Icons.Rounded.Opacity
            )
            SliderPreference(
                title = "边框粗细",
                summary = "控件边框宽度，0 表示不显示边框",
                value = uiState.overlayBorderWidth,
                onValueChange = actions::setOverlayBorderWidth,
                valueRange = 0f..10f,
                displayFormat = { String.format("%.1f dp", it) },
                icon = Icons.Rounded.BorderOuter
            )
            SliderPreference(
                title = "边框圆角",
                summary = "圆角半径 = 比例 × 短边/2，0% 时为直角",
                value = uiState.overlayCornerRadius,
                onValueChange = actions::setOverlayCornerRadius,
                valueRange = 0f..1f,
                displayFormat = { String.format("%.0f%%", it * 100) },
                icon = Icons.Rounded.RoundedCorner
            )
            // TC/ABS 介入指示灯——Overlay 控件区最后一项。
            // 开关只控制 Java 层 view 创建，广播重建即生效。
            SwitchPreference(
                title = "TC/ABS 介入指示灯",
                summary = "在牵引力控制和防抱死制动系统干预时显示闪烁的指示灯",
                startAction = {
                    Icon(
                        Icons.Rounded.Lightbulb,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableTcAbsIndicator,
                onCheckedChange = actions::setEnableTcAbsIndicator
            )
        }
    }
}

// ── 二级页 3：响应曲线 ──
//
// ⚠️ 拆成独立页后**不再按踏板模式收起**（2026-10-06 用户定案）：旧配置页把整块
// 响应曲线包在 `pedalMode != OFF` 的 AnimatedVisibility 里（"没有踏板就没有曲线
// 可调"），但独立页面上该条件会让整页变空白——用户点进来只看到标题栏。曲线设置在
// 踏板关闭时确实无作用，但保留可见性比"点进去什么都没有"更好。

@Composable
fun ConfigureCurvesScreen(
    uiState: ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    ConfigureSubPageScaffold("响应曲线", bottomInnerPadding) {
        Card(modifier = Modifier.fillMaxWidth()) {
            OverlayDropdownPreference(
                title = "油门响应曲线",
                summary = "油门踏板控件行程到游戏原生油门的映射方式",
                items = ModConfig.PedalCurve.entries.map { curveName(it) },
                startAction = {
                    Icon(
                        Icons.Rounded.Speed,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.PedalCurve.entries.indexOf(uiState.throttleCurve),
                onSelectedIndexChange = { index ->
                    actions.setThrottleCurve(ModConfig.PedalCurve.entries[index])
                },
            )
            AnimatedVisibility(
                visible = uiState.throttleCurve == ModConfig.PedalCurve.CUSTOM,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    // 油门响应曲线 与 图表 之间的分隔线。
                    top.yukonga.miuix.kmp.basic.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    CurveEditor(
                        points = uiState.throttleCurvePoints,
                        onPointsChange = actions::setThrottleCurvePoints,
                    )
                    // 图表 与 刹车响应曲线 之间的分隔线。
                    top.yukonga.miuix.kmp.basic.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
            OverlayDropdownPreference(
                title = "刹车响应曲线",
                summary = "刹车踏板控件行程到游戏原生刹车的映射方式",
                items = ModConfig.PedalCurve.entries.map { curveName(it) },
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.BrakeCurveIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.PedalCurve.entries.indexOf(uiState.brakeCurve),
                onSelectedIndexChange = { index ->
                    actions.setBrakeCurve(ModConfig.PedalCurve.entries[index])
                },
            )
            AnimatedVisibility(
                visible = uiState.brakeCurve == ModConfig.PedalCurve.CUSTOM,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    // 刹车响应曲线 与 图表 之间的分隔线。
                    top.yukonga.miuix.kmp.basic.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    CurveEditor(
                        points = uiState.brakeCurvePoints,
                        onPointsChange = actions::setBrakeCurvePoints,
                    )
                }
            }
        }
    }
}

// ── 二级页 4：杂项 ──

@Composable
fun ConfigureMiscScreen(
    uiState: ConfigUiState,
    actions: ConfigViewModel,
    bottomInnerPadding: Dp,
) {
    // 路肩振感开启确认弹窗：打开路肩开关且抓地力反馈含振感时弹（每次都要确认）。
    var showKerbWarnDialog by remember { mutableStateOf(false) }

    ConfigureSubPageScaffold("杂项", bottomInnerPadding) {
        Card(modifier = Modifier.fillMaxWidth()) {
            SwitchPreference(
                title = "替换主菜单音乐",
                summary = "更改为 Hans Zimmer - F1",
                startAction = {
                    Icon(
                        Icons.Rounded.MusicNote,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableMusicReplace,
                onCheckedChange = actions::setEnableMusicReplace
            )
            SwitchPreference(
                title = "替换开场动画背景音",
                summary = "更改为 V10 引擎声浪",
                startAction = {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.enableV10Sound,
                onCheckedChange = actions::setEnableV10Sound
            )
            SwitchPreference(
                title = "去除照相模式的 Logo",
                summary = "隐藏右上角的 ALA MOBILE 标志",
                startAction = {
                    Icon(
                        Icons.Rounded.HideImage,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.hidePhotoModeLogo,
                onCheckedChange = actions::setHidePhotoModeLogo
            )
            // ── 路肩振感反馈（抓地力反馈上方）──
            // 信号源**不是模块自造的判据**：`IRDSWheel.materialIndex
            // (0x2E8) == -5` 就是游戏自己判定"在路肩上"的那一条
            //（反汇编 IRDSCarVisuals.TireModelVisuals 0x1A68B4C 实证：
            // 游戏用同一个判断置 carController.kerbSound，而
            // IRDSSoundController.kerbSoundUpdate 读它播路肩音）。
            // 所以本功能与游戏路肩音逐帧同步，模块不分析赛道区域。
            //
            // ⚠️ **不再画任何分隔线**（2026-10-05 用户定案）：路肩
            // 原先"开关 + 强度滑条"两行，需要上下沿各一条线分组；滑条
            // 删除后只剩一行开关，分隔线已无意义 ⇒ 整块融入卡片，与
            // 上下项之间不再画线。同理抓地力反馈的上沿分隔线也**不再
            // 因路肩而抑制**（去掉 `&& !kerbHapticEnabled`）。
            SwitchPreference(
                title = "路肩振感反馈（实验性）",
                summary = "压过路肩时的粗粒度振动",
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.KerbIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                checked = uiState.kerbHapticEnabled,
                // 打开时若抓地力反馈含振感（振感 / 全部）→ 先弹确认：
                // 路肩会覆盖抓地力振感，可能影响抓地力判断（用户 2026-10-05 定案）。
                // 关闭 / 抓地力无振感 → 直接生效。
                onCheckedChange = { on ->
                    if (on && uiState.slipFeedbackMode.hasHaptic) {
                        showKerbWarnDialog = true
                    } else {
                        actions.setKerbHapticEnabled(on)
                    }
                }
            )
            // ── 抓地力反馈（杂项区最下方）──
            // 把「当前滑移率离抓地力峰值有多远」变成可感知的反馈。
            // 起振锚点是轮胎真实峰值 maxSlip（u = |σ|/maxSlip），
            // 不是游戏 ABS 的固定阈值 0.15——后者在实测 maxSlip≈0.094 下
            // 对应 u≈1.6，即"已越过峰值 60%"才起振，方向相反。
            // 视觉条与指示灯同形（贴边横条），但走连续不透明度而非闪烁。
            //
            // 上方分隔线成组逻辑（与 TC/ABS 区同构）：模式 = 关闭时
            // 下方展开区全收，本行与上方无分隔线、完全融入卡片；
            // 模式 ≠ 关闭（下方弹出折叠滑条卡片）时补一条上分隔线。
            // ⚠️ 2026-10-05：路肩反馈已无分隔线，此处**不再**抑制
            //（旧条件 `&& !kerbHapticEnabled` 是为避免与路肩下沿线
            // 重合变粗，现已无对象）。
            AnimatedVisibility(
                visible = uiState.slipFeedbackMode != ModConfig.SlipFeedbackMode.OFF,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                top.yukonga.miuix.kmp.basic.HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            OverlayDropdownPreference(
                title = "抓地力反馈（实验性）",
                summary = "1/4 强度为最佳抓地力，打滑、空转和锁死达到最大强度",
                items = ModConfig.SlipFeedbackMode.entries.map {
                    slipFeedbackModeName(it)
                },
                startAction = {
                    Icon(
                        tools.alamobile.mod.ui.DriftIcon,
                        modifier = Modifier.padding(end = 6.dp),
                        contentDescription = null,
                        tint = colorScheme.onBackground
                    )
                },
                selectedIndex = ModConfig.SlipFeedbackMode.entries.indexOf(
                    uiState.slipFeedbackMode
                ),
                onSelectedIndexChange = { index ->
                    actions.setSlipFeedbackMode(
                        ModConfig.SlipFeedbackMode.entries[index]
                    )
                },
            )
            // 起振时机滑条已移除（2026-09-21）：锚点换成逐轮轮胎
            // 利用率后，起振点 = 轮胎峰值的 70%（u=0.70）是用户
            // 规格定死的，不是可调参数——"接近极限往前一点点"是
            // 这条反馈的定义。留一个滑条只会诱导用户把它调丢。
            // 见 native/src/slip_feedback.h 的映射表。
            AnimatedVisibility(
                visible = uiState.slipFeedbackMode != ModConfig.SlipFeedbackMode.OFF,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    // 最大振动强度：只在选了振感时才有意义。范围 20-100%，
                    // 默认 50%（用户 2026-10-04 定案）。落到 native 之外——
                    // 它作用于 Java 侧振幅/时长，native 只出 0..1 电平。
                    AnimatedVisibility(
                        visible = uiState.slipFeedbackMode.hasHaptic,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SliderPreference(
                            title = "最大振动强度",
                            // 用户规格：本项无描述。
                            value = uiState.slipHapticIntensity.toFloat(),
                            onValueChange = { v ->
                                actions.setSlipHapticIntensity(v.roundToInt())
                            },
                            valueRange = 20f..100f,
                            displayFormat = { v -> "${v.roundToInt()}%" },
                            icon = tools.alamobile.mod.ui.VibrationIntensityIcon

                        )
                    }
                    // 最大不透明度：与上一项同构（视觉路的封顶旋钮），
                    // 只在选了视觉时出现。键与振感强度**独立**——两路都开
                    // 时各自有各自的"满格"，见 ModConfig.KEY_SLIP_VISUAL_OPACITY。
                    AnimatedVisibility(
                        visible = uiState.slipFeedbackMode.hasVisual,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SliderPreference(
                            title = "最大不透明度",
                            value = uiState.slipVisualOpacity.toFloat(),
                            onValueChange = { v ->
                                actions.setSlipVisualOpacity(v.roundToInt())
                            },
                            valueRange = 20f..100f,
                            displayFormat = { v -> "${v.roundToInt()}%" },
                            icon = Icons.Rounded.Opacity

                        )
                    }
                }
            }
        }
    }

    // 路肩振感开启确认（用户 2026-10-05 定案）：打开路肩开关且抓地力反馈含振感时
    // 弹一次。左灰「取消」= 不改变开关；右蓝「确认」= 真正打开。
    // 常驻组合树 + show 驱动（与 ABS 警示同模式，禁用 if 挂载以免丢退出动画）。
    // 标题由 OverlayDialog 自带（居中粗体），正文左对齐 —— 2026-10-31 用户补标题。
    OverlayDialog(
        show = showKerbWarnDialog,
        title = "⚠️振感冲突提示",
        onDismissRequest = { showKerbWarnDialog = false },
        onDismissFinished = { },
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                top.yukonga.miuix.kmp.basic.Text(
                    text = "开启路肩振感反馈后，在路肩上会覆盖抓地力振感反馈，可能会影响抓地力判断，确定要打开吗？",
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(20.dp))
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { showKerbWarnDialog = false },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(20.dp))
                    TextButton(
                        text = "确认",
                        onClick = {
                            showKerbWarnDialog = false
                            actions.setKerbHapticEnabled(true)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    )

}

/**
 * DirectTAA v1 开启前说明正文（Markdown）。
 * 段落间留空行供 [MarkdownText] 分段渲染，正文内不写 `##` 标题避免与 OverlayDialog 标题冲突。
 */
private const val DIRECT_TAA_V1_WARN_MARKDOWN = """**为什么需要自研抗锯齿**

Ala Mobile 基于较旧的 Unity 2022.3.62f3 Built-in Forward 渲染管线。游戏原生仅在车库启用基础软件 FXAA3，进入赛道后会直接关闭全部后处理并直绘屏幕，既没有原生 TAA，也无法通过常规参数获得高质量抗锯齿。

**DirectTAA v1 如何实现**

该模式完全绕过游戏缺失的后处理管线，由模块自研并注入原生着色器：为主相机施加 16 点亚像素抖动，直接复用硬件深度缓冲进行跨帧相机重投影（跳过高开销的 Depth 与 MotionVectors 预处理 Pass），并结合驾驶舱双假设运动锁定与亚像素细线保留机制，在车库与赛道全程完成多帧时域融合抗锯齿。

**效果与代价**

开启后可明显抑制赛道护墙、铁丝网、路肩边缘与车身斜线的锯齿和闪烁。但受限于 Built-in 管线机制，必须引入离屏渲染目标、双历史缓冲与额外后处理 Pass，120 FPS 下实测整机功耗会增加 **约 30%**（发热与耗电上升明显），同时在高速运动或镜头快速切换时可能出现一定程度的画面软化与拖影残影。请结合设备散热与续航按需启用。"""

/**
 * Slider 包装组件。miuix 没有 SliderPreference，所以用 Card 内 Column+Text+Slider 手写
 * ——这与 KernelSU 的 UpdateCard Slider 项做法一致。Switch 类已全部换成 SwitchPreference，
 * 这部分 Slider 不可避免要手写，但它的 RenderNode 开销远小于之前的 SwitchRow
 * （Slider 只一个 RenderNode，SwitchRow 是 5 个）。
 */
@Composable
private fun SliderPreference(
    title: String,
    // 空串 = 不渲染描述行（用户规格："最大振动强度" 项没有描述）。
    // miuix 原生组件用 null 表达同一语义；本函数是手写的，用空串更省一层
    // 可空判断——渲染一个空 Text 会留下一行无意义的高度。
    summary: String = "",
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    displayFormat: (Float) -> String,
    icon: ImageVector,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(end = 12.dp),
                tint = colorScheme.onBackground
            )
            Column(modifier = Modifier.weight(1f)) {
                // 标题/描述样式对齐 miuix BasicComponent 标准（headline1 17sp +
                // Medium / body2 14sp）——与 SwitchPreference/OverlayDropdownPreference
                // 等 miuix preference 组件完全一致，不靠字号字重区分层级。
                top.yukonga.miuix.kmp.basic.Text(
                    text = "$title：${displayFormat(value)}",
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                )
                if (summary.isNotEmpty()) {
                    top.yukonga.miuix.kmp.basic.Text(
                        text = summary,
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }
        }
        SliderGestureBox(
            valueRange = valueRange,
            onValueChange = onValueChange,
        ) {
            top.yukonga.miuix.kmp.basic.Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
            )
        }
    }
}

/**
 * 滑块手势独占层 v3（横向主导裁决）：起点在本区域的手势，越过 touch slop 时
 * 按 |dx| vs |dy| 裁决方向——横向主导才独占（消费全部后续事件并自行驱动
 * 取值），竖向主导整体让位（不消费任何事件，页面正常滚动）。
 *
 * v2 教训（冷启动滚动回归）：v2 从 DOWN 起无差别独占，而配置页滑块条是
 * 全宽的且密度极高——起点落在滑块条上的竖滑全部被吞（帧数掉到基线 1/6，
 * 用户感知"滑动触发不了"）。v3 只在横向主导时消费，竖向手势完全放行，
 * 恢复标准方向消歧的滚动体验；横向独占仍挡住 pager 翻页与 LazyColumn
 * 竖向漂移抢手势。
 *
 * 为什么独占时必须同时接管取值（v2 已证）：Compose 的 slop 竞争是自由
 * 竞争——awaitPointerSlopOrCancellation 在每个未跨阈事件后走 Final pass
 * 复核，只要本事件被"任何人"消费过就取消检测。独占层的消费会连带取消
 * miuix Slider 内部的 draggable，所以取值由本层换算：越过水平 slop 后按
 * 手指绝对 x 映射 value（对齐 miuix onDragStarted 的"抓取跳到手指处"），
 * 并复刻 Edge 档触边震动。内部 draggable 先抢到横向时与本层双重驱动，
 * 但两者换算路径相同（绝对 x → fraction → lerp），取值收敛一致。
 *
 * 结构约定：必须是 Slider 的祖先节点（本 Box），不能是同节点 modifier。
 *
 * 已知代价：独占期间内部 isDragging 失效，取值动画走常态慢弹簧
 *（stiffness 322），快速拖动时拇指视觉跟随有轻微滞后。
 */
@Composable
private fun SliderGestureBox(
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val onValueChangeState by rememberUpdatedState(onValueChange)
    val hapticFeedbackState by rememberUpdatedState(LocalHapticFeedback.current)
    var widthPx by remember { mutableIntStateOf(0) }
    var heightPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .onSizeChanged { widthPx = it.width; heightPx = it.height }
            .pointerInput(valueRange) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerSlop = viewConfiguration.touchSlop
                    var pointerId = down.id
                    var claimed = false
                    var edgeFeedback = false
                    var total = Offset.Zero

                    // 手指 x → value：与 miuix horizontalVisualFraction /
                    // resolveValueFromFraction（无 steps、无 keyPoints 路径）
                    // 完全一致——拇指半径内缩 + lerp。
                    fun updateValue(x: Float) {
                        if (widthPx == 0) return
                        val thumbRadius = heightPx / 2f
                        val availableWidth = (widthPx - 2f * thumbRadius).coerceAtLeast(0f)
                        val fraction = if (availableWidth == 0f) 0f
                        else ((x - thumbRadius) / availableWidth).coerceIn(0f, 1f)
                        val newValue = lerp(valueRange.start, valueRange.endInclusive, fraction)
                        onValueChangeState(newValue)
                        // Edge 档触边震动（对齐 miuix SliderHapticState.handleEdgeHaptic）。
                        val atEdge = newValue == valueRange.start || newValue == valueRange.endInclusive
                        if (atEdge && !edgeFeedback) {
                            hapticFeedbackState.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            edgeFeedback = true
                        } else if (!atEdge) {
                            edgeFeedback = false
                        }
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val tracked = event.changes.firstOrNull { it.id == pointerId && it.pressed }
                            ?: event.changes.firstOrNull { it.pressed }
                        if (tracked == null) break
                        pointerId = tracked.id
                        if (claimed) {
                            // 已独占：全量消费挡父级（pager/LazyColumn），并驱动取值。
                            event.changes.forEach { it.consume() }
                            updateValue(tracked.position.x)
                        } else {
                            // 待裁决：不消费——竖向手势必须完整放行给页面滚动。
                            total += tracked.positionChangeIgnoreConsumed()
                            val dx = abs(total.x)
                            val dy = abs(total.y)
                            if (dx > pointerSlop || dy > pointerSlop) {
                                if (dx >= dy) {
                                    // 横向主导：独占 + 抓取跳变（对齐 miuix onDragStarted）。
                                    claimed = true
                                    event.changes.forEach { it.consume() }
                                    updateValue(tracked.position.x)
                                } else {
                                    // 竖向主导：整体让位，退出观察，页面正常滚动。
                                    break
                                }
                            }
                        }
                        if (event.changes.none { it.pressed }) break
                    }
                }
            }
            .padding(top = 8.dp),
        content = content,
    )
}

private fun curveName(curve: ModConfig.PedalCurve): String = when (curve) {
    ModConfig.PedalCurve.LINEAR -> "不修改（线性）"
    ModConfig.PedalCurve.CUSTOM -> "自定义"
}

private fun tcModeName(mode: ModConfig.TcMode): String = when (mode) {
    ModConfig.TcMode.DEFAULT -> "默认"
    ModConfig.TcMode.CUSTOM -> "自定义"
}

private fun tcStrengthName(strength: ModConfig.TcStrength): String = when (strength) {
    ModConfig.TcStrength.OFF -> "关闭 TC"
    ModConfig.TcStrength.LOW -> "低"
    ModConfig.TcStrength.MEDIUM -> "中"
    ModConfig.TcStrength.HIGH -> "高"
    ModConfig.TcStrength.MAX -> "最高（默认）"
}

private fun tcTimingName(timing: ModConfig.TcTiming): String = when (timing) {
    ModConfig.TcTiming.LATE -> "较晚（默认）"
    ModConfig.TcTiming.EARLY -> "较早"
    ModConfig.TcTiming.VERY_EARLY -> "非常早"
    ModConfig.TcTiming.REALTIME -> "实时"
}

private fun absModeName(mode: ModConfig.AbsMode): String = when (mode) {
    ModConfig.AbsMode.DEFAULT -> "默认"
    ModConfig.AbsMode.CUSTOM -> "自定义"
}

private fun absStrengthName(strength: ModConfig.AbsStrength): String = when (strength) {
    ModConfig.AbsStrength.OFF -> "关闭 ABS"
    ModConfig.AbsStrength.LOW -> "低"
    ModConfig.AbsStrength.MEDIUM -> "中"
    ModConfig.AbsStrength.HIGH -> "高"
    ModConfig.AbsStrength.MAX -> "最高（默认）"
}

private fun slipFeedbackModeName(mode: ModConfig.SlipFeedbackMode): String = when (mode) {
    ModConfig.SlipFeedbackMode.OFF -> "关闭"
    ModConfig.SlipFeedbackMode.HAPTIC -> "振感"
    ModConfig.SlipFeedbackMode.VISUAL -> "视觉"
    ModConfig.SlipFeedbackMode.BOTH -> "全部"
}

/**
 * 自定义响应曲线编辑器：多控制点曲线图。
 *
 * 默认无控制点 = 线性（只有两端点 (0,0)、(1,1)）。交互：
 * - 单击图表空白处 → 添加控制点
 * - 单击控制点 → 删除该点
 * - 长按控制点 → 拖拽移动
 * 曲线是过 (0,0)、各控制点、(1,1) 的分段线性插值。
 *
 * 坐标约定：Canvas 原点在左上、y 向下。曲线图把"行程 x"映射到"输出 y"，
 * 视觉上 x 轴向右、y 轴向上（输出越大越高），所以绘制时 y 取反。
 */
@Composable
private fun CurveEditor(
    points: List<ModConfig.CurvePoint>,
    onPointsChange: (List<ModConfig.CurvePoint>) -> Unit,
) {
    // 拖拽期间用本地 state 跟手，松手后才 by onPointsChange 落盘。
    // 直接写 ViewModel 会触发 300ms debounce 的 ModConfig.write（Binder IPC + 文件写），
    // 拖拽高频触发会卡顿；本地 state 只重绘 Canvas。
    var localPoints by remember { mutableStateOf(points) }
    // 手指按下时，是否已命中某个控制点（用于拖拽）；未命中则可能是"单击添加/删除"。
    var draggingIndex by remember { mutableStateOf(-1) }
    // 手指按下位置（用于区分单击 vs 长按拖拽）。
    var pressDown by remember { mutableStateOf<Offset?>(null) }
    // 正在拖拽的点，用于绘制引线+坐标数值。
    var activePoint by remember { mutableStateOf<ModConfig.CurvePoint?>(null) }

    // 控制点列表变化时同步本地 state（外部重置/加载配置时）。
    androidx.compose.runtime.LaunchedEffect(points) {
        localPoints = points
    }

    val gridColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.2f)
    val diagColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.3f)
    val curveColor = MiuixTheme.colorScheme.primary
    val surfaceColor = MiuixTheme.colorScheme.surface
    val axisColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f)
    val textColor = MiuixTheme.colorScheme.onSurfaceVariantSummary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        top.yukonga.miuix.kmp.basic.Text(
            text = "单击添加/删除控制点，长按拖拽调整曲线形状",
            fontSize = MiuixTheme.textStyles.body2.fontSize,
            color = textColor
        )
        // 图表容器：ChartCanvas 占一个正方形（含留白），外面用 Box 包住并在
        // 四周标注"行程/输出"文字，不随拖拽刷新。
        // 在平板/横屏上父容器宽度可能很大，正方形边长 = 宽度会撑爆屏幕一半。
        // 这里加 heightIn(max = 屏幕高度 50%)：aspectRatio(1f) 会让边长取
        // min(可用宽度, 高度上限)，宽屏时边长 = 屏幕高度 50%，仍是正方形、
        // 居中显示；内部文字/线宽/padding 全部保持原 dp 不缩放。
        val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            // 坐标轴标签（绘制在 Canvas 上，避免额外节点）。
            ChartCanvas(
                modifier = Modifier
                    .heightIn(max = screenHeightDp * 0.5f)
                    .aspectRatio(1f)
                    .pointerInput(localPoints) {
                        // pointerInput scope 里 this.size 是 IntSize，转成 Float Size。
                        val floatSize = Size(size.width.toFloat(), size.height.toFloat())
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                // 与 ChartCanvas 的 pad 保持一致（36dp），命中检测和坐标换算才对齐。
                                val padPx = 36.dp.toPx()
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.changedToDownIgnoreConsumed()) {
                                    // 命中检测：靠近某控制点 → 记下 index（供单击删除/长按拖拽）。
                                    // 未命中（空白区）→ 不消费，让父级 LazyColumn/HorizontalPager 正常滚动。
                                    val hit = hitControlPoint(change.position, localPoints, floatSize, padPx, 24.dp.toPx())
                                    draggingIndex = hit
                                    // 无论命中与否都记录按下位置，用于抬起时区分"单击"vs"拖动（页面滚动）"。
                                    pressDown = change.position
                                    if (hit >= 0) {
                                        // 命中控制点：消费按下，独占手势（拖拽/删除）。
                                        change.consume()
                                    }
                                }
                                if (change.pressed) {
                                    if (draggingIndex >= 0) {
                                        // 长按拖拽移动中：消费位移（阻止页面滚动），更新该点坐标。
                                        change.consume()
                                        localPoints = movePoint(localPoints, draggingIndex, change.position, floatSize, padPx)
                                        if (draggingIndex < localPoints.size) {
                                            activePoint = localPoints[draggingIndex]
                                        }
                                    }
                                    // 空白区：不消费，页面可正常滚动。
                                } else {
                                    // 手指抬起。
                                    val down = pressDown
                                    val moved = down != null &&
                                        (change.position - down).getDistance() > 12.dp.toPx()
                                    if (draggingIndex >= 0) {
                                        if (!moved) {
                                            // 单击控制点 → 删除。
                                            localPoints = removePoint(localPoints, draggingIndex)
                                        }
                                        onPointsChange(localPoints)
                                    } else if (!moved) {
                                        // 空白区单击（无位移）→ 添加；拖动（页面滚动）不添加。
                                        localPoints = addPoint(localPoints, change.position, floatSize, padPx)
                                        onPointsChange(localPoints)
                                    }
                                    activePoint = null
                                    draggingIndex = -1
                                    pressDown = null
                                }
                            }
                        }
                    },
                localPoints = localPoints,
                activePoint = activePoint,
                gridColor = gridColor,
                diagColor = diagColor,
                curveColor = curveColor,
                surfaceColor = surfaceColor,
                axisColor = axisColor,
                textColor = textColor,
            )
        }
    }
}

/** 曲线图本体：网格 + 对角线 + 曲线 + 控制点 + 引线/数值 + 轴标签。 */
@Composable
private fun ChartCanvas(
    modifier: Modifier,
    localPoints: List<ModConfig.CurvePoint>,
    activePoint: ModConfig.CurvePoint?,
    gridColor: Color,
    diagColor: Color,
    curveColor: Color,
    surfaceColor: Color,
    axisColor: Color,
    textColor: Color,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // 加大留白，让"输出/行程"标签和坐标数值能画在图表外、Canvas 内，不被裁剪。
        val pad = 36.dp.toPx()
        val plotLeft = pad
        val plotRight = w - pad
        val plotTop = pad
        val plotBottom = h - pad
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        // 辅助函数：归一化 (0..1) → 像素坐标。
        fun px(x: Float) = plotLeft + plotW * x.coerceIn(0f, 1f)
        fun py(y: Float) = plotBottom - plotH * y.coerceIn(0f, 1f)

        // 网格背景。
        for (i in 1..4) {
            val fx = plotLeft + plotW * i / 4f
            drawLine(gridColor, Offset(fx, plotTop), Offset(fx, plotBottom), strokeWidth = 1f)
        }
        for (i in 1..4) {
            val fy = plotTop + plotH * i / 4f
            drawLine(gridColor, Offset(plotLeft, fy), Offset(plotRight, fy), strokeWidth = 1f)
        }

        // 对角线（线性参考）。
        drawLine(
            diagColor,
            Offset(plotLeft, plotBottom),
            Offset(plotRight, plotTop),
            strokeWidth = 1f
        )

        // 坐标轴边框（四边：底、左、右、上）。
        drawLine(axisColor, Offset(plotLeft, plotBottom), Offset(plotRight, plotBottom), strokeWidth = 1f)
        drawLine(axisColor, Offset(plotLeft, plotTop), Offset(plotLeft, plotBottom), strokeWidth = 1f)
        drawLine(axisColor, Offset(plotRight, plotTop), Offset(plotRight, plotBottom), strokeWidth = 1f)
        drawLine(axisColor, Offset(plotLeft, plotTop), Offset(plotRight, plotTop), strokeWidth = 1f)

        // 轴标签：沿对角线从角延伸出去，竖直/水平都不与图表重叠。
        // "输出"在左上角外（左上方），"行程"在右下角外（右下方）。
        drawText("输出", Offset(plotLeft - 30.dp.toPx(), plotTop - 20.dp.toPx()), textColor, 11.dp.toPx())
        drawText("行程", Offset(plotRight + 4.dp.toPx(), plotBottom + 8.dp.toPx()), textColor, 11.dp.toPx())

        // 曲线：保单调三次样条（Fritsch–Carlson），过 (0,0)、各控制点、(1,1)。
        // 均匀采样 + 控制点 x 位置，确保曲线精确经过每个控制点圆心
        // （极端曲线下均匀网格采样点可能跳过控制点 x，导致附近线段偏离圆心）。
        val points = localPoints.sortedBy { it.x }
        val sampleXs = ((0..128).map { it / 128f } + points.map { it.x }).sorted()
        val curvePath = Path().apply {
            var prevX = -1f
            var first = true
            for (x in sampleXs) {
                if (x - prevX < 0.0001f) continue // 去重，避免零长度线段
                prevX = x
                val y = ModConfig.monotoneCubic(points, x)
                val pxv = px(x)
                val pyv = py(y)
                if (first) { moveTo(pxv, pyv); first = false } else lineTo(pxv, pyv)
            }
        }
        drawPath(curvePath, curveColor, style = Stroke(width = 2.dp.toPx()))

        // 引线 + 坐标数值（仅当有点被按下/拖拽时显示）。
        val active = activePoint
        if (active != null) {
            // 水平引线到 Y 轴、垂直引线到 X 轴。
            drawLine(
                axisColor,
                Offset(plotLeft, py(active.y)),
                Offset(px(active.x), py(active.y)),
                strokeWidth = 1f
            )
            drawLine(
                axisColor,
                Offset(px(active.x), py(active.y)),
                Offset(px(active.x), plotBottom),
                strokeWidth = 1f
            )
            // 坐标数值：
            // - Y 轴数值：在 Y 轴左边、不碰 Y 轴线，中心高度对齐 Y 坐标（与"输出"同列）。
            // - X 轴数值：在 X 轴正下方、居中，与"行程"同行。
            drawText(
                "${(active.y * 100).toInt()}%",
                Offset(plotLeft - 32.dp.toPx(), py(active.y) - 8.dp.toPx()),
                textColor,
                11.dp.toPx()
            )
            drawText(
                "${(active.x * 100).toInt()}%",
                Offset(px(active.x) - 16.dp.toPx(), plotBottom + 8.dp.toPx()),
                textColor,
                11.dp.toPx()
            )
        }

        // 控制点。
        for (p in points) {
            val cpx = px(p.x)
            val cpy = py(p.y)
            drawCircle(curveColor, radius = 8.dp.toPx(), center = Offset(cpx, cpy))
            drawCircle(surfaceColor, radius = 4.dp.toPx(), center = Offset(cpx, cpy))
        }
    }
}

// ── CurveEditor 辅助（纯函数，在 pointer scope 之外）──

private fun Offset.getDistance() = kotlin.math.sqrt(x * x + y * y)

/**
 * 命中检测：返回离 [pos] 最近且距离 < 阈值（24dp）的控制点 index，否则 -1。
 */
private fun hitControlPoint(
    pos: Offset,
    points: List<ModConfig.CurvePoint>,
    size: androidx.compose.ui.geometry.Size,
    padPx: Float,
    thresholdPx: Float
): Int {
    val w = size.width
    val h = size.height
    val plotLeft = padPx
    val plotRight = w - padPx
    val plotTop = padPx
    val plotBottom = h - padPx
    val plotW = plotRight - plotLeft
    val plotH = plotBottom - plotTop
    val threshold = thresholdPx
    var best = -1
    var bestDist = threshold
    for (i in points.indices) {
        val p = points[i]
        val cpx = plotLeft + plotW * p.x
        val cpy = plotBottom - plotH * p.y
        val dx = pos.x - cpx
        val dy = pos.y - cpy
        val d = kotlin.math.sqrt(dx * dx + dy * dy)
        if (d < bestDist) {
            bestDist = d
            best = i
        }
    }
    return best
}

/** 在 [pos] 处添加控制点，保持按 x 排序。 */
private fun addPoint(
    points: List<ModConfig.CurvePoint>,
    pos: Offset,
    size: androidx.compose.ui.geometry.Size,
    padPx: Float
): List<ModConfig.CurvePoint> {
    val w = size.width
    val h = size.height
    val x = ((pos.x - padPx) / (w - 2 * padPx)).coerceIn(0f, 1f)
    val y = (1f - (pos.y - padPx) / (h - 2 * padPx)).coerceIn(0f, 1f)
    return (points + ModConfig.CurvePoint(x, y)).sortedBy { it.x }
}

/** 删除指定 index 的控制点。 */
private fun removePoint(points: List<ModConfig.CurvePoint>, index: Int): List<ModConfig.CurvePoint> {
    if (index < 0 || index >= points.size) return points
    return points.filterIndexed { i, _ -> i != index }
}

/**
 * 把 index 处的控制点移动到 [pos]。
 * x 被约束在相邻控制点之间：向左不能 ≤ 左边相邻点，向右不能 ≥ 右边相邻点。
 * epsilon 保证严格不等，防止两点 x 完全相同导致 sortedBy 交换顺序（瞬移重合）。
 */
private fun movePoint(
    points: List<ModConfig.CurvePoint>,
    index: Int,
    pos: Offset,
    size: androidx.compose.ui.geometry.Size,
    padPx: Float
): List<ModConfig.CurvePoint> {
    if (index < 0 || index >= points.size) return points
    val w = size.width
    val h = size.height
    val rawX = ((pos.x - padPx) / (w - 2 * padPx)).coerceIn(0f, 1f)
    val y = (1f - (pos.y - padPx) / (h - 2 * padPx)).coerceIn(0f, 1f)
    // 约束 x 不超过相邻控制点：向左不能 ≤ 左边相邻点，向右不能 ≥ 右边相邻点。
    val epsilon = 0.001f
    val minX = if (index > 0) points[index - 1].x + epsilon else 0f
    val maxX = if (index < points.size - 1) points[index + 1].x - epsilon else 1f
    if (minX > maxX) return points // 相邻点间距过小，不移动
    val x = rawX.coerceIn(minX, maxX)
    return points.mapIndexed { i, p -> if (i == index) ModConfig.CurvePoint(x, y) else p }
        .sortedBy { it.x }
}

/** 在 Canvas 上绘制文字（简化版，用 native Canvas drawText）。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawText(
    text: String,
    topLeft: Offset,
    color: Color,
    textSizePx: Float,
) {
    drawContext.canvas.nativeCanvas.drawText(
        text,
        topLeft.x,
        topLeft.y + textSizePx,
        android.graphics.Paint().apply {
            this.color = color.toArgb()
            textSize = textSizePx
            isAntiAlias = true
        }
    )
}

private fun modeName(mode: ModConfig.PedalMode): String = when (mode) {
    ModConfig.PedalMode.OFF -> "关闭"
    ModConfig.PedalMode.SINGLE -> "单踏板模式"
    ModConfig.PedalMode.DUAL -> "双踏板模式"
}

private fun invertName(invert: ModConfig.PedalInvert): String = when (invert) {
    ModConfig.PedalInvert.OFF -> "关闭"
    ModConfig.PedalInvert.THROTTLE -> "仅油门踏板"
    ModConfig.PedalInvert.BRAKE -> "仅刹车踏板"
    ModConfig.PedalInvert.BOTH -> "全部"
}

private fun priorityName(priority: ModConfig.PedalPriority): String = when (priority) {
    ModConfig.PedalPriority.FIRST_PRESSED -> "最早按住的踏板优先"
    ModConfig.PedalPriority.LAST_TOUCHED -> "最新触摸的踏板优先"
    ModConfig.PedalPriority.ALWAYS_THROTTLE -> "始终油门优先"
    ModConfig.PedalPriority.ALWAYS_BRAKE -> "始终刹车优先"
    ModConfig.PedalPriority.THROTTLE_VALUE -> "根据油门数值判断"
    ModConfig.PedalPriority.BRAKE_VALUE -> "根据刹车数值判断"
}

private fun renderResolutionModeName(mode: ModConfig.RenderResolutionMode): String = when (mode) {
    ModConfig.RenderResolutionMode.UNCHANGED -> "不修改"
    ModConfig.RenderResolutionMode.CUSTOM -> "自定义"
}

private fun hardwareAaModeName(mode: ModConfig.HardwareAaMode): String = when (mode) {
    ModConfig.HardwareAaMode.UNCHANGED -> "不修改"
    ModConfig.HardwareAaMode.OFF -> "关闭抗锯齿"
    ModConfig.HardwareAaMode.TAA -> "DirectTAA v1"
}
