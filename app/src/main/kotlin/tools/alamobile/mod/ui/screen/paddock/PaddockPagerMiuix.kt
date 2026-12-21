package tools.alamobile.mod.ui.screen.paddock

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tools.alamobile.mod.PaddockClient
import tools.alamobile.mod.PaddockGuide
import tools.alamobile.mod.ui.PaddockGuideDialog
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.GlassBackIconButton
import tools.alamobile.mod.ui.util.overScrollTopAppBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import tools.alamobile.mod.ui.viewmodel.PaddockViewModel
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 围场页：未登录只显示"通行证核验"（登录/注册并排）；
 * 登录后显示个人信息卡 + 圈速排行榜入口。
 *
 * 注册流（2026-09-01 重设计）：输入用户名+密码 → 点"注册" → 服务端生成申请指令 →
 * 弹窗展示"申请围场通行证#码"（点击复制指令即关弹窗）→ 用户去 CAMDA 群发送 →
 * bot 校验成功即建号（回复车手 ID）→ 用户回模块用同一账号密码直接登录。
 *
 * 提示出口全部走 Toast（uiState.message 卡片已删）；注册弹窗走 OverlayDialog
 * 常驻组合树模式（show 翻 false 触发退出动画，onDismissFinished 清理）。
 */
@Composable
fun PaddockPagerMiuix(
    uiState: tools.alamobile.mod.ui.viewmodel.PaddockViewModel.UiState,
    actions: PaddockViewModel,
    bottomInnerPadding: Dp,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val clipboard = LocalClipboardManager.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    // 下拉刷新（miuix PullToRefresh hoisted 模式）：true → 转圈，refresh 完成回调里收起
    var isRefreshing by remember { mutableStateOf(false) }

    // 一次性提示事件 → Toast
    LaunchedEffect(Unit) {
        actions.toast.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "围场",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            // 列表内容两种模式共用；未登录不挂 PullToRefresh（核验页无数据可刷，
            // 挂着会让下拉手势在内容不满一屏时直接拉出刷新指示器）。
            val paddockList: @Composable () -> Unit = {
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
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PaddockContent(uiState, actions, clipboard, navigator)
                        }
                    }
                }
            }
            if (uiState.loggedIn) {
                // 下拉刷新（miuix PullToRefresh hoisted 模式）：true → 转圈，refresh 完成回调里收起
                PullToRefresh(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        isRefreshing = true
                        actions.refresh { isRefreshing = false }
                    },
                    contentPadding = innerPadding,
                    refreshTexts = REFRESH_TEXTS,
                    topAppBarScrollBehavior = scrollBehavior,
                ) {
                    paddockList()
                }
            } else {
                paddockList()
            }
        }
    }

    // 注册弹窗：常驻组合树（show 驱动），点按钮/外点都走 dismiss → 退出动画后清理
    if (uiState.regDialogCommand.isNotEmpty()) {
        RegisterDialog(
            command = uiState.regDialogCommand,
            onCopy = { clipboard.setText(AnnotatedString(it)) },
            onDismissFinished = { actions.dismissRegDialog() },
        )
    }

    // 围场指南弹窗：常驻组合树（mounted+show 双变量保退出动画）。
    // 手动点卡片 / 已登录主页首次自动弹出，共用 uiState.showGuide。
    // 锁死：弹窗内点外面无操作，必须点「我已了解」（正文读到底才可点）。
    var guideDialogMounted by remember { mutableStateOf(false) }
    if (uiState.showGuide || guideDialogMounted) {
        guideDialogMounted = true
        PaddockGuideDialog(
            show = uiState.showGuide,
            markdown = PaddockGuide.GUIDE_MARKDOWN,
            // 点「我已了解」→ 落「已读」标记（本次会话起不再自动弹，版本更新会重弹）；
            // 关弹窗只翻 show=false 触发退出动画，「已读」判定与"关没关"无关。
            onAccept = {
                PaddockGuide.markSeen(context)
                actions.setShowGuide(false)
            },
            onDismissFinished = { guideDialogMounted = false },
        )
    }
}

@Composable
private fun PaddockContent(
    uiState: tools.alamobile.mod.ui.viewmodel.PaddockViewModel.UiState,
    actions: PaddockViewModel,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    navigator: tools.alamobile.mod.ui.navigation3.Navigator,
) {
    // 退出登录确认弹窗（常驻组合树，show 驱动）——声明在函数级，与 loggedIn 分支解耦
    var showLogoutDialog by remember { mutableStateOf(false) }
    var logoutDialogMounted by remember { mutableStateOf(false) }

    if (uiState.loggedIn) {
        // ── 已登录：用户信息连体卡 + 功能入口 ──
        // 头像：走 PaddockClient 三级缓存（内存 Lru→磁盘→网络）。URL 是 /v1/me
        // 下发的版本化地址（?v=avatar_version）——换头像即换 URL，缓存自动失效。
        // key 绑 avatarUrl：URL 不变（积分刷新等重组）不重复加载。
        val myAvatarUrl = uiState.avatarUrl.takeIf { it.isNotEmpty() }
        var avatar by remember(myAvatarUrl) { mutableStateOf(myAvatarUrl?.let { PaddockClient.fetchAvatarFromCache(it) }) }
        LaunchedEffect(myAvatarUrl) {
            if (myAvatarUrl != null && avatar == null) {
                avatar = withContext(kotlinx.coroutines.Dispatchers.IO) { PaddockClient.fetchAvatar(myAvatarUrl) }
            }
        }

        // 用户信息连体卡：整卡可点 → 进入「我的车手主页」（与二级页卡片一致的指引箭头）
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = uiState.userId.isNotEmpty()) {
                        navigator.push(Route.Driver(uiState.userId))
                    }
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (avatar != null) {
                            androidx.compose.foundation.Image(
                                bitmap = avatar!!.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.Person,
                                    modifier = Modifier.size(32.dp),
                                    contentDescription = null,
                                    tint = colorScheme.onBackground,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.username.ifBlank { "车手" },
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                // 超长昵称从尾部省略（"1234568" → "1234567…"），
                                // 而不是被容器硬裁切到最后一个字。
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (uiState.regSeq > 0) {
                                Text(
                                    text = "${uiState.regSeq} 号车手",
                                    fontSize = 13.sp,
                                    color = colorScheme.onBackground.copy(alpha = 0.6f),
                                )
                            }
                        }
                    }
                }
                // 指引箭头：垂直居中，与 ArrowPreference 内置的 ArrowPreferenceEndAction 完全同款
                // （miuix 0.9.5 使用 MiuixIcons.Symbol.Next + unbounded 12x32 盒子，
                // 避免 24x24 Material ChevronRight 被 10x16 容器压成极小图标）。
                if (uiState.userId.isNotEmpty()) {
                    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    Image(
                        modifier = Modifier
                            .size(width = 10.dp, height = 16.dp)
                            .wrapContentSize(unbounded = true)
                            .size(width = 12.dp, height = 32.dp)
                            .then(if (isRtl) Modifier.graphicsLayer { scaleX = -1f } else Modifier),
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Next, weight = SymbolWeights.Light),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(colorScheme.onSurfaceVariantActions),
                    )
                }
            }
        }

        // 计时赛排行榜（独立卡）+ 大奖赛/娱乐匹配（连体卡）
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "计时赛排行榜",
                startAction = {
                    Icon(Icons.Rounded.Leaderboard, modifier = Modifier.padding(end = 6.dp), contentDescription = null, tint = colorScheme.onBackground)
                },
                onClick = { navigator.push(Route.Paddock) },
            )
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "大奖赛",
                summary = "争夺积分，成为赛季车手冠军",
                startAction = {
                    Icon(Icons.Rounded.EmojiEvents, modifier = Modifier.padding(end = 6.dp), contentDescription = null, tint = colorScheme.onBackground)
                },
                onClick = { actions.toastDev() },
            )
            ArrowPreference(
                title = "娱乐匹配",
                summary = "短程正赛，享受赛道攻防",
                startAction = {
                    Icon(Icons.Rounded.SportsEsports, modifier = Modifier.padding(end = 6.dp), contentDescription = null, tint = colorScheme.onBackground)
                },
                onClick = { actions.toastDev() },
            )
        }

        // 围场指南（独立卡）：随时点开，弹窗锁死需读完点「我已了解」
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "围场指南",
                summary = "了解围场的运作机制",
                startAction = {
                    Icon(Icons.Rounded.MenuBook, modifier = Modifier.padding(end = 6.dp), contentDescription = null, tint = colorScheme.onBackground)
                },
                onClick = { actions.setShowGuide(true) },
            )
        }

        // 账号设置（独立卡，2026-10-20）：更换头像 / 修改用户名（各 30 天一次）
        // + 屏蔽缺失配置的圈速记录（一次性、不可撤销）。三个动作全部在二级页里，
        // 主页只留一个入口——不可逆操作不放在一级页面上。
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "账号设置",
                startAction = {
                    Icon(Icons.Rounded.ManageAccounts, modifier = Modifier.padding(end = 6.dp), contentDescription = null, tint = colorScheme.onBackground)
                },
                onClick = { navigator.push(Route.AccountSettings) },
            )
        }

        // 退出登录：整页最下的独立卡，点击弹确认（防误触）
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "退出登录",
                startAction = {
                    Icon(Icons.Rounded.Logout, modifier = Modifier.padding(end = 6.dp), contentDescription = null, tint = colorScheme.onBackground)
                },
                onClick = { showLogoutDialog = true },
            )
        }
    } else {
        // ── 未登录：通行证核验（唯一一块）──
        SmallTitle(
            text = "通行证核验",
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        )
        VerifyCard(uiState, actions)
    }

    // 退出登录确认弹窗：常驻组合树（show 驱动），确认才真正登出
    if (showLogoutDialog || logoutDialogMounted) {
        logoutDialogMounted = true
        LogoutConfirmDialog(
            show = showLogoutDialog,
            onConfirm = {
                showLogoutDialog = false
                actions.logout()
            },
            onDismiss = { showLogoutDialog = false },
            onDismissFinished = { logoutDialogMounted = false },
        )
    }
}

/** 退出登录确认弹窗：左"取消"右蓝色"退出"。 */
@Composable
private fun LogoutConfirmDialog(
    show: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    OverlayDialog(
        show = show,
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "确定要退出登录吗？",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        text = "取消",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(20.dp))
                    TextButton(
                        text = "退出",
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        },
    )
}

/** 登录/注册并排表单：用户名+密码共用，左"注册"右蓝色"登录"。 */
@Composable
private fun VerifyCard(uiState: tools.alamobile.mod.ui.viewmodel.PaddockViewModel.UiState, actions: PaddockViewModel) {
    var loginName by remember { mutableStateOf(TextFieldValue(uiState.loginName)) }
    var loginPass by remember { mutableStateOf(TextFieldValue(uiState.loginPass)) }
    var passVisible by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = loginName,
                onValueChange = { loginName = it; actions.setLoginName(it.text) },
                label = "用户名",
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = loginPass,
                onValueChange = { loginPass = it; actions.setLoginPass(it.text) },
                label = "密码",
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (passVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    // 显隐切换图标：IconButton 无背景，避免抢 TextField 尾部空间
                    IconButton(onClick = { passVisible = !passVisible }) {
                        Icon(
                            imageVector = if (passVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (passVisible) "隐藏密码" else "显示密码",
                            tint = colorScheme.onBackground.copy(alpha = 0.6f),
                        )
                    }
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    text = if (uiState.loading && uiState.regDialogCommand.isEmpty()) "处理中…" else "注册",
                    onClick = { actions.register() },
                    enabled = !uiState.loading,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = if (uiState.loading && uiState.regDialogCommand.isNotEmpty()) "登录中…" else "登录",
                    onClick = { actions.login() },
                    enabled = !uiState.loading,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
            TextButton(
                text = "忘记用户名？",
                onClick = { actions.setShowQueryName(true) },
                enabled = !uiState.loading,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(
                text = "忘记密码？",
                onClick = { actions.setShowReset(true) },
                enabled = !uiState.loading,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    // 查询用户名弹窗：纯说明（用户在群里发指令，bot 按群身份回用户名），仅一个「我已了解」
    var queryNameDialogMounted by remember { mutableStateOf(false) }
    if (uiState.showQueryName || queryNameDialogMounted) {
        queryNameDialogMounted = true
        QueryUsernameDialog(
            uiState = uiState,
            actions = actions,
            onDismissFinished = { queryNameDialogMounted = false },
        )
    }

    // 重置密码弹窗：常驻组合树（show 驱动），提交成功后由 ViewModel 置 showReset=false 关闭
    var resetDialogMounted by remember { mutableStateOf(false) }
    if (uiState.showReset || resetDialogMounted) {
        resetDialogMounted = true
        ResetPasswordDialog(
            uiState = uiState,
            actions = actions,
            onDismiss = { actions.setShowReset(false) },
            onDismissFinished = { resetDialogMounted = false },
        )
    }
}

/**
 * 查询用户名弹窗：纯说明，无表单。居中粗体标题"查询用户名" + 左对齐正文 +
 * 唯一蓝色全宽按钮"我已了解"（点击即关，播放退出动画）。
 * 弹窗常驻组合树（show 驱动）；dismiss 经 ViewModel 置 showQueryName=false 触发退出。
 */
@Composable
private fun QueryUsernameDialog(
    uiState: tools.alamobile.mod.ui.viewmodel.PaddockViewModel.UiState,
    actions: PaddockViewModel,
    onDismissFinished: () -> Unit,
) {
    OverlayDialog(
        show = uiState.showQueryName,
        onDismissRequest = { actions.setShowQueryName(false) },
        onDismissFinished = onDismissFinished,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "查询用户名",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "请在模块 QQ 交流群内发送「查询用户名」5 个字，" +
                        "智能助理会根据你的群身份自动匹配围场账号回复用户名。",
                    fontSize = 14.sp,
                )
                TextButton(
                    text = "我已了解",
                    onClick = { actions.setShowQueryName(false) },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

/**
 * 重置密码弹窗：居中粗体标题"重置密码" + 说明正文 + 重置码/新密码两输入框
 * （新密码不标条件，格式错误走 Toast），左灰"取消"右蓝"提交重置"。
 */
@Composable
private fun ResetPasswordDialog(
    uiState: tools.alamobile.mod.ui.viewmodel.PaddockViewModel.UiState,
    actions: PaddockViewModel,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    var resetCode by remember { mutableStateOf(TextFieldValue(uiState.resetCode)) }
    var resetPass by remember { mutableStateOf(TextFieldValue(uiState.resetPass)) }
    var passVisible by remember { mutableStateOf(false) }
    OverlayDialog(
        show = uiState.showReset,
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "重置密码",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "请在模块 QQ 交流群内发送「我需要重置密码」7 个字，" +
                            "智能助理会根据你的群身份自动匹配围场账号回复重置码，将其填到此处：",
                        fontSize = 14.sp,
                    )
                    TextField(
                        value = resetCode,
                        onValueChange = { resetCode = it; actions.setResetCode(it.text) },
                        label = "重置码",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = resetPass,
                        onValueChange = { resetPass = it; actions.setResetPass(it.text) },
                        label = "新密码",
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (passVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passVisible = !passVisible }) {
                                Icon(
                                    imageVector = if (passVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (passVisible) "隐藏密码" else "显示密码",
                                    tint = colorScheme.onBackground.copy(alpha = 0.6f),
                                )
                            }
                        },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    TextButton(
                        text = "取消",
                        onClick = onDismiss,
                        enabled = !uiState.loading,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(20.dp))
                    TextButton(
                        text = if (uiState.loading) "提交中…" else "提交重置",
                        onClick = { actions.submitReset() },
                        enabled = !uiState.loading,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    )
}

/**
 * 注册申请弹窗：居中标题"申请围场通行证"，左对齐正文（多群说明，不跳群），
 * 唯一蓝色按钮"复制申请指令"（复制后关弹窗）。
 */
@Composable
private fun RegisterDialog(
    command: String,
    onCopy: (String) -> Unit,
    onDismissFinished: () -> Unit,
) {
    var show by remember { mutableStateOf(true) }
    OverlayDialog(
        show = show,
        onDismissRequest = { show = false },
        onDismissFinished = { onDismissFinished() },
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "申请围场通行证",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "请点击按钮复制申请指令，直接粘贴发送到任一官方 QQ 交流群内" +
                        "（无需更改任何文字，也无需 @ 机器人，各分群均可识别）。" +
                        "若您还未加入 QQ 群，请前往概览页加入交流群并认真回答入群问题，" +
                        "切记不要把申请指令当成入群答案！",
                    fontSize = 14.sp,
                )
                TextButton(
                    text = "复制申请指令",
                    onClick = {
                        onCopy(command)
                        show = false
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}