package tools.alamobile.mod.ui.screen.paddock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import tools.alamobile.mod.PaddockClient
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import tools.alamobile.mod.util.Logger
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 计时赛排行榜二级页（围场 → 计时赛排行榜 push 进来）。
 * 顶部 tab 切换：积分总榜 / 赛道榜（赛道选择 20 条 + 版本筛选）。
 * 榜单行：排名 圆形头像 用户名 ……… 右对齐圈速/积分（一人一行连排，无分隔）；
 * 内边距对齐 miuix 标准 16dp（与 preference 行左右端一致）。
 *
 * 性能（2026-09-02 定案）：榜单行直接是外层 LazyColumn 的 items——
 * 数据到达帧只组合可见行，几百行不会一次性组合撞上转场/淡入动画导致掉帧。
 * 连体卡视觉由"每行同底色 + 首末行圆角"拼出（Card 源码：surfaceContainer + 16dp 圆角）。
 * 数据替换时整体 alpha 淡入（graphicsLayer 渲染层，不触发重组开销）。
 */
@Composable
fun LeaderboardScreen() {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val blurActive = backdrop != null
    val barColor = if (blurActive) Color.Transparent else colorScheme.surface

    // 0=积分榜 1=赛道榜
    var tabIndex by remember { mutableIntStateOf(0) }
    // 赛道榜参数（gp_index 0..19，与 TRACK_NAMES 索引一致；默认第一个=阿尔伯特公园（旧））
    var selectedTrack by remember { mutableIntStateOf(0) }
    // 版本筛选各自独立记忆（0=全部 1=8.1.0(当前) 2=8.0.6 3=8.0.4(历史)）：
    // 积分榜默认「全部」（总积分榜），赛道榜默认「最新 8.1.0」，切页签保留各自选择。
    var pointsVersion by remember { mutableIntStateOf(0) }
    var trackVersion by remember { mutableIntStateOf(1) }
    val selectedVersion = if (tabIndex == 0) pointsVersion else trackVersion
    // 纯版本码映射表（下标 = spinner 序号-1）；哨兵"所有版本"由 selectedVersion==0 判断，
    // 勿把 0 混进数组——曾致选最新版发 version=0（服务端空榜）后方错位的 bug
    val VERSION_CODES = arrayOf(tools.alamobile.mod.offsets.OffsetTable.PADDOCK_VERSION_CODE, 200150, 200146)

    var points by remember { mutableStateOf<List<PaddockClient.PointsEntry>>(emptyList()) }
    var pointsTotal by remember { mutableIntStateOf(0) }
    var trackBoard by remember { mutableStateOf<PaddockClient.TrackBoard?>(null) }
    // 首次进入（无旧内容可保留）才显示加载中；之后切条件保留旧内容
    var everLoaded by remember { mutableStateOf(false) }
    // 翻页中（底部指示器用）；与首屏 loading 分开，避免翻页时整页闪"加载中…"
    var loadingMore by remember { mutableStateOf(false) }
    // 页面进入转场（miuix NavDriver 程序化转场 500ms tween）结束后才渲染榜单行：
    // 转场中途插行淡入会打断转场动画观感；数据请求与转场并行，转场一结束即显示。
    var enterSettled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(NAV_ENTER_SETTLE_MILLIS)
        enterSettled = true
    }
    // 两阶段切换（榜单内切类型/赛道/版本）：切换发生 → 旧行**立即**显式渐隐（与筛选卡
    // 伸缩动画并行，不排队）→ 淡出完成后换 visibleBoard 数据源 → 新行经 animateItem 淡入。
    // 关键：旧行渐隐必须用显式 alpha（而非 animateItem 的移除淡出）——移除发生在换源帧，
    // 那一刻筛选卡伸缩刚结束，移除+插入同帧竞争布局就是"闪一下"的来源。
    //
    // ⚠️ 2026-10-28 从 `Pair(tab, track)` 扩成 `Triple(tab, track, version)`：
    //    赛道榜点行要按「该行所属的赛道+版本」二次请求圈速详情，
    //    若点击时现读 `selectedTrack/selectedVersion`，在 150ms 淡出窗口内
    //    点到的旧行会被拿去查**新**筛选条件下的圈（名次对不上）。
    //    版本与行同源后，点击用的永远是这一行真正属于的那一组条件。
    var visibleBoard by remember { mutableStateOf(Triple(0, 0, 0)) }  // (tabIndex, track, version) 实际显示的榜单
    var switchSeq by remember { mutableIntStateOf(0) }       // 切换序号，驱动淡出→换数据协程
    val boardAlpha = remember { Animatable(1f) }
    // 下拉刷新序号：自增迫使数据协程重跑（LaunchedEffect key 含它，相同筛选条件也能重拉）
    var refreshSeq by remember { mutableIntStateOf(0) }
    // 下拉刷新指示器（miuix PullToRefresh hoisted 状态）
    var isRefreshing by remember { mutableStateOf(false) }
    // 筛选代次：每次切条件 +1。在途翻页回来时代次不符即丢弃，
    // 否则旧条件的第 2 页会追加到新条件的第 1 页后面（列表混入不匹配行）。
    var filterEpoch by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    // ── 圈速详情弹窗（2026-10-28）──
    // 赛道榜的行只有榜单摘要（TrackEntry：用户名/圈速/金标），完整记录（时间/踏板/
    // TC/ABS/车型/13 项调教）在 laps 全量表里、best_laps 读模型没有 ⇒ 点击时二次请求
    // `/v1/driver?best=1&sort=lap_asc&limit=1` 取那一条（用户 2026-10-28 定案：服务端零改动）。
    var detailMounted by remember { mutableStateOf(false) }
    var detailShow by remember { mutableStateOf(false) }
    var detailUserId by remember { mutableStateOf("") }
    var detailEntry by remember { mutableStateOf<PaddockClient.DriverLap?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    // 「查看主页」先关弹窗、退场动画结束再跳转（用户 2026-10-28 定案）——
    // 直接 push 会让弹窗与页面转场动画重叠。这个变量记住"本次关闭是为了跳转"。
    var detailNavUserId by remember { mutableStateOf<String?>(null) }
    // 请求代次：关掉弹窗立刻点另一行时，前一次的响应可能后到并把内容写到新弹窗上。
    // 只靠 `detailMounted` 判不出来（重新打开后它又是 true），必须用递增序号。
    var detailSeq by remember { mutableIntStateOf(0) }
    val detailScope = rememberCoroutineScope()

    LaunchedEffect(switchSeq) {
        if (switchSeq == 0) return@LaunchedEffect
        boardAlpha.animateTo(0f, tween(BOARD_FADE_OUT_MILLIS.toInt()))
        visibleBoard = Triple(tabIndex, selectedTrack, selectedVersion)
        boardAlpha.snapTo(1f)  // 新行由 animateItem fadeIn 从 0 起；显式 alpha 复位为 1
    }

    LaunchedEffect(tabIndex, selectedTrack, selectedVersion, refreshSeq) {
        filterEpoch++
        val epoch = filterEpoch
        val v = if (selectedVersion == 0) null else VERSION_CODES.getOrNull(selectedVersion - 1)
        if (tabIndex == 0) {
            val page = withContext(Dispatchers.IO) { PaddockClient.fetchPointsBoard(v, offset = 0) }
            if (epoch == filterEpoch && page.ok) {
                points = page.entries
                pointsTotal = page.total
            }
        } else {
            val page = withContext(Dispatchers.IO) { PaddockClient.fetchTrackBoard(selectedTrack, v, offset = 0) }
            if (epoch == filterEpoch && page != null) trackBoard = page
        }
        everLoaded = true
        isRefreshing = false  // 数据到位 → 收起下拉指示器
        // 无在途切换（首次加载）→ 直接显示；有在途切换 → 等淡出协程换源
        if (switchSeq == 0) {
            visibleBoard = Triple(tabIndex, selectedTrack, selectedVersion)
            boardAlpha.snapTo(1f)
        }
        // 筛选变更后把列表滚回顶部（否则新条件的第 1 页会从上次的滚动位置开始）。
        //
        // ⚠️ **必须用 `requestScrollToItem` 而不是 `scrollToItem`**（2026-10-31 实机修复）：
        //    `scrollToItem` 只挪位置、**不清 key 锚点**——而本页榜单行的 key 是
        //    `"t#${userId}"`，A 榜与 B 榜里同一个人的 key 完全相同。Compose 的
        //    `LazyListState` 在数据源替换时按 `lastKnownFirstItemKey` 恢复滚动位置
        //    （这正是"同一个人从 A 榜第 1 名变成 B 榜第 4 名，视口却跟着他跑"的根因）。
        //    位置挪回 0 之后，下一轮测量又把 key 重新记成"当时可见的第一行"，
        //    等新数据到达时再按它把视口拉走 —— 归位被静默撤销。
        //    `requestScrollToItem` 内部调 `requestPositionAndForgetLastKnownKey()`，
        //    同步清空该锚点，数据替换后框架无 key 可依，只能从 index 0 重新测量。
        //    另：它是**非挂起**函数，不会像 `scrollToItem` 那样卡住协程
        //    （DriverScreen.kt:201 记录过 scrollToItem 挂起导致请求永不发出的坑）。
        //    无条件调用（不再判 `firstVisibleItemIndex > 0`）：索引为 0 但向下
        //    偏移了几百像素时旧判据不归位，视觉上同样是"没回到顶部"。
        listState.requestScrollToItem(0)
    }

    // 滚到底部自动翻页（用户定案：一次最多 30 条）。
    // key 含数据条数：每加载一页重新评估一次；distinctUntilChanged 防滚动中重复触发。
    //
    // ⚠️ **`loadingMore` 绝不能放进 key**：在 effect 内把它置 true 会触发重组 →
    //    key 变化 → Compose 取消**当前正在跑的这个协程** → `loadingMore = false`
    //    永不执行 → 底部永远卡在"加载中…"且不再翻页。改用协程内局部变量守卫
    //    （同一次 collect 期间重复触发被 `if (busy) return@collect` 挡掉）。
    val currentSize = if (tabIndex == 0) points.size else trackBoard?.entries?.size ?: 0
    val currentTotal = if (tabIndex == 0) pointsTotal else trackBoard?.total ?: 0
    LaunchedEffect(filterEpoch, currentSize, currentTotal) {
        if (!everLoaded) return@LaunchedEffect
        if (currentSize >= currentTotal) return@LaunchedEffect   // 已到底
        var busy = false
        snapshotFlow {
            val info = listState.layoutInfo
            // ⚠️ **布局尚未完成时不能当成"已到底"**（2026-10-18 实机修复）：
            //    旧写法 `lastOrNull()?.index ?: -1` 在列表还没量出任何 item 时得到 -1，
            //    而 `totalItemsCount` 此时为 0（或仅 footer 的 1）⇒ `-1 >= 0 - 3` 恒真
            //    ⇒ 每次 effect 重启（数据更新会让 key 里的 currentSize 变化）都立即
            //    判定"滚到底了"，把后续所有页一口气拉完。实机日志：进入页面后
            //    182ms 内连发 4 次请求（offset 0/30/60/90）拉完全部 109 条，
            //    用户感知为"下滑一直很顺畅、没有分页停顿"——因为根本没有分页。
            //    现在改为：未见任何可见 item 直接判否。
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            // 基准用**数据条数**而非 `totalItemsCount`：后者含 footer-space 等
            // 装饰 item，且其值本身随 loadingMore 出现/消失而抖动。
            last >= currentSize - LOAD_MORE_THRESHOLD
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (busy) return@collect
                busy = true
                loadingMore = true
                val epoch = filterEpoch
                val v = if (selectedVersion == 0) null else VERSION_CODES.getOrNull(selectedVersion - 1)
                val offset = currentSize
                Logger.i(TAG_BOARD, "load more: offset=$offset size=$currentSize total=$currentTotal")
                if (tabIndex == 0) {
                    val page = withContext(Dispatchers.IO) {
                        PaddockClient.fetchPointsBoard(v, offset = offset)
                    }
                    if (epoch == filterEpoch && page.ok) {
                        // 空页 = 服务端已无更多（total 与实际行数不一致时的兜底），
                        // 用"把 total 压到当前条数"表达"到底"，避免无限请求。
                        if (page.entries.isEmpty()) pointsTotal = points.size else {
                            points = points + page.entries
                            pointsTotal = page.total
                        }
                    }
                } else {
                    val page = withContext(Dispatchers.IO) {
                        PaddockClient.fetchTrackBoard(selectedTrack, v, offset = offset)
                    }
                    if (epoch == filterEpoch && page != null) {
                        val prev = trackBoard?.entries.orEmpty()
                        trackBoard = if (page.entries.isEmpty()) {
                            trackBoard?.copy(total = prev.size)
                        } else {
                            page.copy(entries = prev + page.entries)
                        }
                    }
                }
                loadingMore = false
                busy = false
            }
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "计时赛排行榜",
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            modifier = Modifier
                                .padding(12.dp)
                                .clickable { navigator.pop() },
                            contentDescription = "返回",
                        )
                    },
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Column(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            // ── 筛选卡固定区（在下拉刷新手势区之外）──
            // 刷新指示器出现在筛选卡与榜单行之间（而非大标题下）：下拉新开的空隙
            // 只能开在"不随手势下移"的元素下方——筛选卡必须钉在 PullToRefresh 之外，
            // 否则它随内容一起下移，指示器永远只能出现在它上方。
            Column(
                modifier = Modifier
                    .padding(top = innerPadding.calculateTopPadding())
                    .padding(horizontal = 12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // ── 页签 + 筛选（onSelect 先启动两阶段时序：旧行淡出→换源→新行淡入）──
                    Card(modifier = Modifier.fillMaxWidth()) {
                        TabRowLite(tabIndex, onTab = {
                            if (it != tabIndex) {
                                tabIndex = it
                                switchSeq++
                            }
                        })
                        if (tabIndex == 1) {
                            TrackSpinner(selectedTrack, onPick = {
                                if (it != selectedTrack) {
                                    selectedTrack = it
                                    switchSeq++
                                }
                            })
                        }
                        VersionSpinner(selectedVersion) {
                            if (it != selectedVersion) {
                                if (tabIndex == 0) pointsVersion = it else trackVersion = it
                                switchSeq++
                            }
                        }
                    }
                }
            }
            // ── 下拉刷新区：指示器出现在筛选卡下方、榜单行上方 ──
            PullToRefresh(
                modifier = Modifier.weight(1f),
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    // 与切筛选同一套两阶段时序：旧行淡出 → refreshSeq 驱动重拉 → 新行淡入
                    switchSeq++
                    refreshSeq++
                },
                refreshTexts = REFRESH_TEXTS,
                topAppBarScrollBehavior = scrollBehavior,
            ) {
            // 榜单行直接作为外层 LazyColumn 的 items：数据到达帧只组合可见行，
            // 不会像"Card + 全量 forEach"那样一次性组合几百行导致掉帧。
            // 连体卡视觉 = 每行自带 surfaceContainer 背景 + 首末行圆角拼接。
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp)
                    // 视口顶缘圆角裁切：行滚出视口时顶边仍是圆角（不然被平直截断，
                    // 连体卡"缺角"）。clip 在 padding 之后 = 裁切轮廓与行宽对齐；
                    // 16dp 与卡片圆角一致。
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)),
                // 顶部间隙由外层筛选卡提供；这里只保留系统栏/底栏避让
                contentPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding()),
                overscrollEffect = null,
            ) {
                // ── 榜单行（连排行，无分隔）──
                // 渲染数据 = visibleBoard（淡出完成后才切换），不是当前筛选条件——
                // 这保证"旧内容淡出完成 → 新内容才淡入"的两阶段观感。
                // 行出现/消失用 Modifier.animateItem()（框架在首帧前定初始 alpha，无抢先帧闪现）。
                val (visTab, visTrack, visVersion) = visibleBoard
                val showRows = everLoaded && enterSettled
                if (!showRows) {
                    item(key = "loading") {
                        Text(
                            "加载中…",
                            fontSize = 14.sp,
                            color = colorScheme.onBackground.copy(alpha = 0.5f),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else if (visTab == 0) {
                    val entries = points
                    // key 用 user_id：分页追加时 key 必须全局唯一且稳定。
                    // 旧 key 是 "p#下标+用户名"，翻页后下标连续故仍唯一，但用户名
                    // 可能重复（服务端允许同名？实际 UNIQUE，不过用 id 更稳），
                    // 且用户改名会让整列 key 变化 → 全量重组。
                    itemsIndexed(entries, key = { _, e -> "p#${e.userId}" }) { i, e ->
                        BoardRow(
                            rank = i + 1,
                            avatarUrl = e.avatarUrl,
                            name = e.username,
                            value = "${e.points}",
                            rowShape = boardRowShape(i, entries.size),
                            alpha = boardAlpha.value,
                            // 服务端判定的金标（版本榜：2×零辅助最快圈 ≥ 总数；
                            // 总榜另需至少 1 条零辅助）。客户端不重算。
                            gold = e.gold,
                            // 点行 → 该车手主页（用户定案 2026-10-18）
                            onClick = e.userId.takeIf { it.isNotEmpty() }?.let { uid ->
                                { navigator.push(Route.Driver(uid)) }
                            },
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(250),
                                fadeOutSpec = tween(150),
                            ),
                        )
                    }
                    if (entries.isEmpty()) {
                        item(key = "empty") { BoardEmptyRow(boardAlpha.value) }
                    }
                    // 翻页指示器（底部）：与"加载中…"分开展示，不打断已有行
                    if (loadingMore) {
                        item(key = "more") {
                            Text(
                                "加载中…",
                                fontSize = 13.sp,
                                color = colorScheme.onBackground.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colorScheme.surfaceContainer)
                                    .padding(vertical = 12.dp),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    item(key = "footer-space") { Spacer(Modifier.height(12.dp)) }
                } else {
                    val entries = trackBoard?.entries.orEmpty()
                    itemsIndexed(entries, key = { _, e -> "t#${e.userId}" }) { i, e ->
                        BoardRow(
                            rank = e.rank,
                            avatarUrl = e.avatarUrl,
                            name = e.username,
                            value = e.lapDisplay,
                            rowShape = boardRowShape(i, entries.size),
                            alpha = boardAlpha.value,
                            // 该车手的个人最快圈为零辅助（线性踏板 + 关 TC + 关 ABS）→ 整行金字。
                            // 逐行判定：不要求是全服第一（用户定案：鼓励提升技术，
                            // 即使不在榜首也有含金量）。
                            gold = e.gold,
                            // 点行 → 打开该圈的「圈速详情」弹窗（2026-10-28 用户定案）。
                            // 与积分榜不同：赛道榜点行不再直接跳车手主页，改为看详情，
                            // 主页入口移进弹窗的蓝色「查看主页」按钮。
                            // 条件用 `visibleBoard` 的 (visTrack, visVersion) 而非
                            // `selectedTrack/selectedVersion`：点到的可能是正在淡出的旧行，
                            // 现读筛选条件会拿新条件去查旧行（见 visibleBoard 的注释）。
                            onClick = e.userId.takeIf { it.isNotEmpty() }?.let { uid ->
                                {
                                    detailUserId = uid
                                    detailEntry = null
                                    detailLoading = true
                                    detailNavUserId = null
                                    detailMounted = true
                                    detailShow = true
                                    detailSeq++
                                    val mySeq = detailSeq
                                    // 版本参数：0=全部版本 → null；否则映射成 versionCode。
                                    // 与榜单请求同源，保证查到的是"这一行"那圈。
                                    val ver = if (visVersion == 0) null
                                    else VERSION_CODES.getOrNull(visVersion - 1)
                                    detailScope.launch {
                                        val page = withContext(Dispatchers.IO) {
                                            PaddockClient.fetchDriverPage(
                                                userId = uid,
                                                gpIndex = visTrack,
                                                version = ver,
                                                // best=1 + lap_asc：该车手在该赛道该版本的最快圈，
                                                // 与赛道榜 `DISTINCT ON (user_id) ORDER BY lap_ms ASC`
                                                // 是同一条（服务端 driver.rs 的 best 分支按 lap_ms 相等判）。
                                                bestOnly = true,
                                                sort = "lap_asc",
                                                limit = 1,
                                            )
                                        }
                                        // 弹窗可能已被关掉、或用户又点了别的行 →
                                        // 代次不符即丢弃，不把旧结果写到新弹窗上。
                                        if (!detailMounted || mySeq != detailSeq) return@launch
                                        detailLoading = false
                                        detailEntry = page.entries.firstOrNull()
                                    }
                                }
                            },
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(250),
                                fadeOutSpec = tween(150),
                            ),
                        )
                    }
                    if (entries.isEmpty()) {
                        item(key = "empty") { BoardEmptyRow(boardAlpha.value) }
                    }
                    if (loadingMore) {
                        item(key = "more") {
                            Text(
                                "加载中…",
                                fontSize = 13.sp,
                                color = colorScheme.onBackground.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colorScheme.surfaceContainer)
                                    .padding(vertical = 12.dp),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    item(key = "footer-space") { Spacer(Modifier.height(12.dp)) }
                }
            }
            }
        }
    }

    // ── 圈速详情弹窗（2026-10-28）──
    // 挂在 Scaffold **之后**（与 DriverScreen 的 LapRow 内挂载同一模式）：弹窗是独立
    // 浮层，不参与页面布局。双变量驱动进出动画，两个回调语义必须分开：
    //   - `onDismissRequest`（点窗外/返回键/「关闭」按钮）只翻 show=false → 播放退场动画；
    //   - `onDismissFinished`（动画真正结束）才卸挂载，并在「查看主页」路径上补跳转。
    if (detailMounted) {
        LapDetailDialog(
            entry = detailEntry,
            show = detailShow,
            onDismissRequest = { detailShow = false },
            onDismissFinished = {
                detailMounted = false
                // 若这次关闭来自「查看主页」→ 退场动画播完再跳，避免弹窗与页面转场重叠。
                detailNavUserId?.let { uid ->
                    detailNavUserId = null
                    navigator.push(Route.Driver(uid))
                }
            },
            // 加载中 → 「加载中…」；请求回来了但没有记录（服务端没这条 / 网络失败）
            // → 「加载失败」。两种态都不影响底部按钮（「查看主页」不依赖详情数据）。
            pendingText = if (detailLoading) "加载中…" else "加载失败",
            onSecondary = detailUserId.takeIf { it.isNotEmpty() }?.let { uid ->
                {
                    // 只置标记 + 关弹窗；真正的 push 在 onDismissFinished 里做。
                    detailNavUserId = uid
                    detailShow = false
                }
            },
        )
    }
}

/** 榜单行圆角：首行上圆角、末行下圆角、中间直角，拼接成连体卡（miuix Card = 16dp 圆角）。
 *  `internal` 供 DriverScreen 复用同一套连体卡拼接规则（两页观感必须一致）。 */
internal fun boardRowShape(index: Int, size: Int): Shape = when {
    size == 1 -> RoundedCornerShape(16.dp)
    index == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    index == size - 1 -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
    else -> RectangleShape
}

/** 页面进入转场时长（miuix NavDriverSpec.PROGRAMMATIC_DURATION_MILLIS，契约值勿随意改）。 */
private const val NAV_ENTER_SETTLE_MILLIS = 500L

/** 下拉刷新四状态文案（顺序=miuix RefreshState：下拉中/松手刷新/刷新中/完成），围场页共用。 */
internal val REFRESH_TEXTS = listOf("下拉刷新", "松手刷新", "刷新中…", "刷新完成")

/** 榜单切换旧行淡出时长：与 animateItem fadeOutSpec 一致，保证淡出播完才换源。 */
private const val BOARD_FADE_OUT_MILLIS = 150L

/** 距列表末尾还有 N 项时开始预加载下一页（提前量，避免用户看到空白等待）。 */
private const val LOAD_MORE_THRESHOLD = 3

/** 分页日志 tag：区分「滚动触发的正常翻页」与「effect 重启导致的连发」。 */
private const val TAG_BOARD = "Leaderboard"

/** 榜单行头像：有 URL 异步取（PaddockClient 三级缓存：内存 Lru→磁盘→网络），无 URL/失败显示 Person 占位。 */
@Composable
private fun AvatarOrPlaceholder(avatarUrl: String?) {
    var bmp by remember(avatarUrl) { mutableStateOf(avatarUrl?.let { PaddockClient.fetchAvatarFromCache(it) }) }
    LaunchedEffect(avatarUrl) {
        if (avatarUrl != null && bmp == null) {
            val b = withContext(Dispatchers.IO) { PaddockClient.fetchAvatar(avatarUrl) }
            if (b != null) bmp = b
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp!!.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(36.dp).clip(CircleShape),
        )
    } else {
        Box(
            modifier = Modifier.size(36.dp).clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Person,
                modifier = Modifier.size(22.dp),
                contentDescription = null,
                tint = colorScheme.onBackground.copy(alpha = 0.4f),
            )
        }
    }
}

/**
 * 前三名奖牌 emoji（其余名次显示数字）。
 *
 * `internal` 供 DriverScreen 的成绩卡复用——用户定案（2026-10-19）：
 * 车手主页的名次也要用排行榜同款奖牌。**不要复制第二份**，否则两处奖牌
 * 配色/名次边界会静默漂移。
 */
internal fun rankLabel(rank: Int): String = when (rank) {
    1 -> "🥇"
    2 -> "🥈"
    3 -> "🥉"
    else -> "$rank"
}

/**
 * 榜单数字列（名次/积分/圈速）的等宽数字样式：只开 OpenType `tnum` 特性，
 * 不动字体、不动字号，叠在主题样式上使用 `MiuixTheme.textStyles.main.merge(TabularDigits)`。
 *
 * ## 为什么不用 `FontFamily.Monospace`
 *
 * 那是 `GenericFontFamily("monospace")`，Compose 解析它时走
 * `Typeface.create("monospace", NORMAL)` —— 一次**运行时按族名查询**，命中哪个文件
 * 由 ROM 的字体配置决定。ColorOS 16 实测：`cmd font dump` 报 `monospace` 指向
 * DroidSansMono，但应用内实际渲染的不是它——榜行数字的相邻字形 advance 实测为
 * `1→15px`、`5→23px`、`4→24px`（DroidSansMono 恒为 0.6em），逐项吻合 ColorOS 的
 * `SysFont-Regular`。即族名被 ROM 重定向到系统 sans，等宽落空（Flyme 12 同样失效）。
 *
 * ## 为什么 tnum 能解决、且只影响这一处
 *
 * `tnum`（tabular numbers）是**字体自带**的数字变体：不换字体，只把数字换成字体里
 * 那套等宽字形。对"ROM 把 monospace 换成哪个 sans"免疫——实测 ColorOS 的
 * SysFont-Regular / OPSans-En-Regular / Roboto-Regular 的 GSUB 表里都带 tnum。
 * 字体不带该特性时静默忽略，退化为今天的比例数字，不会更差。
 *
 * ⚠️ 只在本文件内使用：**不要挂到主题的 textStyles 上**——那会让全模块的数字
 * （版本号、档位、偏移量…）都变等宽，观感突兀（已试过，用户明确否决）。
 * 等宽是**榜单列对齐**的排版需求，不是全局字体风格。
 */
private val TabularDigits = TextStyle(fontFeatureSettings = "tnum")

/** 空榜单行（与数据行同样的底色/圆角，保持连体卡观感）。 */
@Composable
private fun BoardEmptyRow(alpha: Float = 1f) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .squircleRowBackground(RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "暂无成绩",
            fontSize = 14.sp,
            color = colorScheme.onBackground.copy(alpha = 0.5f),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

/**
 * 一行：排名（32dp 等宽槽位居中） 圆形头像 用户名 …… 右对齐数值。行间无分隔，连排。
 * 自带 surfaceContainer 底色 + 拼接圆角（rowShape）代替外层 Card；
 * alpha 为显式渐隐通道（切换时旧行渐隐，与新行 animateItem 淡入分工，见 switchSeq 注释）；
 * 水平内边距 16dp = miuix preference 标准（BasicComponentDefaults.InsideMargin），
 * 与页面上其他 preference 卡的左右端严格对齐。
 */
@Composable
private fun BoardRow(
    rank: Int,
    avatarUrl: String?,
    name: String,
    value: String,
    rowShape: Shape,
    alpha: Float = 1f,
    /** 该行是否"零辅助最快圈"→ username 与数值走金色流光（服务端判定，客户端不重算）。 */
    gold: Boolean = false,
    /** 点击整行（跳转车手主页）；null = 不可点（旧服务端无 user_id 时）。 */
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // 金色流光样式：只对金标行求值（普通行以 null 传入 → 完全走原样式，零开销）。
    // ⚠️ 这里不能传 `color =`——miuix Text 的 color 参数会覆盖 brush（见 goldShimmerStyle 注释）。
    val goldStyle = if (gold) goldShimmerStyle(MiuixTheme.textStyles.main) else null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .squircleRowBackground(rowShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = rankLabel(rank),
            // 前三名声字 emoji 放大 50%（15→22.5sp）；数字名次维持 15sp。
            fontSize = if (rank <= 3) 22.5.sp else 15.sp,
            color = colorScheme.onBackground.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
            // 数字名次也要等宽，让 10 与 11 这类两位数在 32dp 槽位内宽度一致。
            // 前三名是 emoji——tnum 只作用于数字字形，对 emoji 无副作用，故无需分支。
            // 详见 [TabularDigits] 的注释：为何不能用 FontFamily.Monospace。
            style = MiuixTheme.textStyles.main.merge(TabularDigits),
            modifier = Modifier.width(32.dp),
        )
        AvatarOrPlaceholder(avatarUrl)
        Text(
            text = name,
            fontSize = 15.sp,
            maxLines = 1,
            // ⚠️ **`maxLines` 与 `overflow` 是两个正交参数，只写前者得不到省略号**（2026-10-18 实机修复）：
            //    `overflow` 默认是 `TextOverflow.Clip`，超长昵称被**硬裁切**在容器右缘——
            //    实机表现就是"…飞"的「飞」被切掉半截，看不到任何省略标记。
            //    这里必须显式 `Ellipsis`，让末尾整字被"…"替换（与主页卡片
            //    `PaddockPagerMiuix.kt:290`、车手主页 `DriverScreen.kt` 三处保持一致）。
            overflow = TextOverflow.Ellipsis,
            // 金色流光作用于"用户名 + 数值"（用户定案：这一行文字整体金色）。
            // 名次与头像不参与——名次列有 emoji 与数字混排，上渐变会和奖牌色打架。
            // 非金标行传主题样式（与改动前逐字等价）。
            style = goldStyle ?: MiuixTheme.textStyles.main,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            // 分数/圈速右对齐列：数字必须等宽（tabular figures），否则"1"窄"8"宽，
            // 右对齐后整列右缘参差、圈速的秒数位对不上。
            //
            // ⚠️ 不能用 `fontFamily = FontFamily.Monospace`——它是 GenericFontFamily，
            // Compose 走 `Typeface.create("monospace", NORMAL)` 即【运行时按族名查询】，
            // 命中哪个文件由 ROM 决定。ColorOS 16 实测把 monospace 重定向到系统 sans
            // （`cmd font dump` 报 DroidSansMono，但实测 advance 为 15/23/24px 随字形变化，
            // 逐项吻合 SysFont-Regular），等宽诉求落空。
            //
            // tnum 是**字体自带**的数字变体（OpenType feature），不换字体、只换数字字形，
            // 对"ROM 换成哪个 sans"免疫——ColorOS 的 SysFont/OPSans/Roboto 都带 tnum。
            // 字体不带该特性时被静默忽略，退化为今天的行为，不会更差。
            //
            // 金色流光：以 goldStyle 为底再叠 tnum（顺序不能反——merge 后者覆盖前者，
            // 两个 style 的字段无交集，但保持"主题 → 金光 → 等宽"的阅读顺序）。
            style = (goldStyle ?: MiuixTheme.textStyles.main).merge(TabularDigits),
            fontSize = 15.sp,
            color = if (gold) Color.Unspecified else colorScheme.onBackground,
        )
    }
}

/** 行底色 = miuix Card 默认 surfaceContainer（CardDefaults.defaultColors 的取值）。 */
@Composable
private fun Modifier.squircleRowBackground(shape: Shape): Modifier {
    // miuix Card 内部用 squircleSurface；行级拼接用 background + 同款圆角
    // （视觉一致，行级拆分无 squircle 依赖）。
    return this.background(color = colorScheme.surfaceContainer, shape = shape)
}

// ═══════════════════════════════════════════════════════════════════════════
// 金色流光（"零辅助最快圈"标识）
// ═══════════════════════════════════════════════════════════════════════════

/**
 * 金色渐变的两端：底色 + 扫过的高光带。
 *
 * ️ 底色别选 `darkgoldenrod`(#B8860B) ——实机观感偏暗、像脏铜色（用户反馈"有点黑"）。
 * 这里用标准 `goldenrod`(#DAA520) 起步：色相不变、亮度抬一档，在浅深两主题下
 * 都仍是"金"而不刺眼。高光用更浅的暖黄，保证暗底上仍能看出扫过的光带。
 */
private val GOLD_BASE = Color(0xFFDAA520)
private val GOLD_BRIGHT = Color(0xFFFFE9A3)

/** 金色流光周期（毫秒）。2.4s 是"可察觉地闪耀但不晃眼"的手感值。 */
private const val GOLD_PERIOD_MILLIS = 2400

/**
 * 金色流光样式：给 username / 数值两个 Text 换上带 `brush` 的 TextStyle。
 *
 * 跨文件共用（`internal`）：车手主页的零辅助圈速金标也走这一份，避免第二份
 * 色值/周期副本各自漂移。`LeaderboardScreen` 里是原产地，改这里两边同时生效。
 *
 * ## 为什么用 brush 渐变而不是 `animateColor`
 *
 * 用户要的是"闪耀光泽"——一道高光**扫过**，不是整体明暗呼吸。渐变 + 相位平移
 * 做出的正是带状高光移动；`animateColor` 只能整体变色，观感是"闪烁"不是"流光"。
 *
 * ## 为什么不会带来性能问题
 *
 * 本函数**只对金标行调用**（普通行走原样式，零额外开销）。内部每帧重算 Brush，
 * 会让这些行重组——但金标行在 205 行榜单里通常是个位数。周期 2.4s + Reverse
 * 往复，比单向重头开始的观感更"呼吸"，也更省（无跳变）。
 *
 * ⚠️ miuix `Text` 的 `color` 参数默认为 `Color.Unspecified`，此时它走
 * `style.color.takeOrElse { LocalContentColor }`。故本函数产出的 style 里
 * **不能带 color**（否则覆盖 brush，金光消失）——`.merge(TextStyle(brush = ...))`
 * 不带 color 正好满足；调用处也**不要**再传 `color =`。
 */
@Composable
internal fun goldShimmerStyle(base: TextStyle): TextStyle {
    val transition = rememberInfiniteTransition(label = "gold")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(GOLD_PERIOD_MILLIS, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "gold-phase",
    )
    // 亮带中心在 -0.4..1.4 区间内平移；两侧用暗金兜住（tileMode=Clamp 防越界回绕）。
    // 线性而非 sweep：文字水平排布，斜向扫过的"金属反射"观感更自然。
    val brush = remember(phase) {
        val c = phase * 1.8f - 0.4f
        Brush.linearGradient(
            colorStops = arrayOf(
                (c - 0.28f).coerceIn(0f, 1f) to GOLD_BASE,
                c.coerceIn(0f, 1f) to GOLD_BRIGHT,
                (c + 0.28f).coerceIn(0f, 1f) to GOLD_BASE,
            ),
            start = Offset.Zero,
            end = Offset(180f, 60f),
            tileMode = TileMode.Clamp,
        )
    }
    return base.merge(TextStyle(brush = brush))
}

@Composable
private fun TabRowLite(tab: Int, onTab: (Int) -> Unit) {
    val items = remember { listOf(DropdownItem(text = "积分榜"), DropdownItem(text = "赛道榜")) }
    OverlaySpinnerPreference(
        items = items,
        selectedIndex = tab,
        title = "榜单类型",
        onSelectedIndexChange = onTab,
    )
}

/** 16 赛道中文名（契约：PADDOCK_PLAN §5 全称，与服务端 track_display_name 一致）。
 *  ⚠️ `internal` 供 DriverScreen 的筛选下拉复用——**不要复制第二份**，
 *  服务端改名时两处会静默漂移。 */
/** 20 赛道中文名（契约：PADDOCK_PLAN §5 全称，与服务端 track_display_name 一致）。 */
internal val TRACK_NAMES = listOf(
    "🇦🇺 阿尔伯特公园赛道（旧）", "🇨🇳 上海国际赛车场", "🇧🇭 巴林国际赛车场", "🇮🇹 伊莫拉赛道",
    "🇪🇸 加泰罗尼亚赛道（旧）", "🇲🇨 摩纳哥赛道", "🇨🇦 吉尔·维伦纽夫赛道", "🇦🇹 红牛环赛道",
    "🇬🇧 银石赛道", "🇩🇪 霍根海姆赛道", "🇭🇺 亨格罗宁赛道", "🇧🇪 斯帕-弗朗科尔尚赛道",
    "🇮🇹 蒙扎国家赛车场", "🇯🇵 铃鹿赛道", "🇧🇷 英特拉格斯赛道", "🇦🇪 迪拜赛车场",
    "🇸🇬 滨海湾市街赛道", "🇦🇺 阿尔伯特公园赛道（新）", "🇪🇸 加泰罗尼亚赛道（新）", "🇺🇸 迈阿密国际赛道",
)

@Composable
private fun TrackSpinner(selected: Int, onPick: (Int) -> Unit) {
    val items = remember { TRACK_NAMES.map { DropdownItem(text = it) } }
    OverlaySpinnerPreference(
        items = items,
        selectedIndex = selected,
        title = "赛道",
        onSelectedIndexChange = onPick,
    )
}

@Composable
private fun VersionSpinner(selected: Int, onPick: (Int) -> Unit) {
    val items = remember {
        listOf(
            DropdownItem(text = "全部"),
            DropdownItem(text = "8.1.0"),
            DropdownItem(text = "8.0.6"),
            DropdownItem(text = "8.0.4"),
        )
    }
    OverlaySpinnerPreference(
        items = items,
        selectedIndex = selected,
        title = "版本",
        onSelectedIndexChange = onPick,
    )
}