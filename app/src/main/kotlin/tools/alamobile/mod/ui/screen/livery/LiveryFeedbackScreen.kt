package tools.alamobile.mod.ui.screen.livery

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.MyFeedbackInfo
import java.util.Locale
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 反馈中心 ViewModel（绑定 `Route.LiveryMyFeedbacks` 导航条目生命周期）。
 * 防止点击反馈内涂装跳入详情页再返回时，因局部 `remember` 重置而闪现加载圈并把
 * `LazyColumn` 滚动偏移 clamp 回顶部。
 */
internal class LiveryFeedbackViewModel : ViewModel() {
    var sentFeedbacks by mutableStateOf<List<MyFeedbackInfo>>(emptyList())
    var receivedFeedbacks by mutableStateOf<List<MyFeedbackInfo>>(emptyList())
    var banStatus by mutableStateOf("active")
    var banMessage by mutableStateOf("")
    var loading by mutableStateOf(true)
    var everLoaded by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)
    var lastRemoteEpoch by mutableLongStateOf(LiveryStore.remoteMutatedEpoch.value)

    suspend fun reloadFeedbacks(context: Context, showSpinner: Boolean = true) {
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        if (showSpinner && sentFeedbacks.isEmpty() && receivedFeedbacks.isEmpty()) loading = true
        errorMsg = null
        val res = withContext(Dispatchers.IO) { LiveryClient.fetchMyFeedbacks() }
        loading = false
        everLoaded = true
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        when (res) {
            is LiveryClient.Result.Ok -> {
                sentFeedbacks = res.data.sentItems
                receivedFeedbacks = res.data.receivedItems
                banStatus = res.data.feedbackBanStatus
                banMessage = res.data.feedbackBanMessage
                withContext(Dispatchers.IO) {
                    LiveryStore.markFeedbackNoticesSeen(context, res.data.sentItems, res.data.receivedItems)
                }
            }
            is LiveryClient.Result.Err -> errorMsg = res.message
        }
    }
}

@Composable
fun LiveryMyFeedbacksScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val vm: LiveryFeedbackViewModel = viewModel { LiveryFeedbackViewModel() }

    var isRefreshing by remember { mutableStateOf(false) }

    var authorTarget by remember { mutableStateOf<MyFeedbackInfo?>(null) }
    var authorDialogMounted by remember { mutableStateOf(false) }
    var authorDialogShow by remember { mutableStateOf(false) }
    var authorStatus by remember { mutableStateOf("author_resolved") }
    var authorReply by remember { mutableStateOf("") }
    var authorBusy by remember { mutableStateOf(false) }

    var viewingProofUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewingProofIdx by remember { mutableIntStateOf(0) }
    var proofDialogMounted by remember { mutableStateOf(false) }
    var proofDialogShow by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val curEpoch = LiveryStore.remoteMutatedEpoch.value
        if (!vm.everLoaded) {
            vm.reloadFeedbacks(context, showSpinner = true)
        } else if (curEpoch != vm.lastRemoteEpoch) {
            vm.reloadFeedbacks(context, showSpinner = false)
        }
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "反馈中心",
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
        bottomBar = {
            val pendingReceived = vm.receivedFeedbacks.count { it.status == "forwarded_to_author" }
            BlurredBar(backdrop) {
                NavigationBar(color = barColor) {
                    NavigationBarItem(
                        selected = pagerState.currentPage == 0,
                        onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                        icon = Icons.AutoMirrored.Rounded.Send,
                        label = "提交的反馈",
                    )
                    NavigationBarItem(
                        selected = pagerState.currentPage == 1,
                        onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                        icon = Icons.Rounded.Inbox,
                        label = if (pendingReceived > 0) "收到的反馈 ($pendingReceived)" else "收到的反馈",
                    )
                }
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            PullToRefresh(
                modifier = Modifier.fillMaxSize(),
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    scope.launch {
                        try {
                            vm.reloadFeedbacks(context, showSpinner = false)
                        } finally {
                            isRefreshing = false
                        }
                    }
                },
                contentPadding = innerPadding,
                refreshTexts = LIVERY_REFRESH_TEXTS,
                topAppBarScrollBehavior = scrollBehavior,
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val list = if (page == 0) vm.sentFeedbacks else vm.receivedFeedbacks
                    val showBanBanner = page == 0 && vm.banStatus != "active" && vm.banMessage.isNotBlank()
                    val pageListState = rememberLazyListState()

                    LazyColumn(
                        state = pageListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .scrollEndHaptic()
                            .overScrollVertical()
                            .nestedScroll(scrollBehavior.nestedScrollConnection),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = innerPadding.calculateTopPadding() + 8.dp,
                            bottom = innerPadding.calculateBottomPadding() + 16.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        overscrollEffect = null,
                    ) {
                        if (showBanBanner) {
                            item(key = "feedback_ban_banner") {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = "反馈功能受限",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = colorScheme.error,
                                                modifier = Modifier.weight(1f),
                                            )
                                            LiveryStatusPill(
                                                text = if (vm.banStatus == "feedback_ban") "永久封禁" else "冷却中",
                                                containerColor = colorScheme.error.copy(alpha = 0.16f),
                                                contentColor = colorScheme.error,
                                            )
                                        }
                                        Text(
                                            text = vm.banMessage,
                                            fontSize = 13.sp,
                                            color = colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }

                        if (vm.loading && list.isEmpty()) {
                            item(key = "loading_$page") {
                                Box(
                                    modifier = if (showBanBanner) Modifier.fillMaxWidth().padding(vertical = 72.dp) else Modifier.fillParentMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    InfiniteProgressIndicator()
                                }
                            }
                        } else if (vm.errorMsg != null && list.isEmpty()) {
                            item(key = "error_$page") {
                                LiveryEmptyState(
                                    message = vm.errorMsg ?: "加载失败",
                                    color = colorScheme.error,
                                    modifier = if (showBanBanner) Modifier.fillMaxWidth().padding(vertical = 72.dp) else Modifier.fillParentMaxSize(),
                                )
                            }
                        } else if (list.isEmpty()) {
                            item(key = "empty_$page") {
                                LiveryEmptyState(
                                    message = if (page == 0) "暂无提交的问题反馈记录" else "暂未收到用户和审核的反馈",
                                    modifier = if (showBanBanner) Modifier.fillMaxWidth().padding(vertical = 72.dp) else Modifier.fillParentMaxSize(),
                                )
                            }
                        } else {
                            items(list, key = { "${page}_${it.id}" }) { fb ->
                                FeedbackCenterCard(
                                    fb = fb,
                                    isReceivedTab = page == 1,
                                    onOpenPack = { packId -> navigator.push(Route.LiveryDetail(packId)) },
                                    onProofClick = { urls, idx ->
                                        viewingProofUrls = urls
                                        viewingProofIdx = idx
                                        proofDialogMounted = true
                                        proofDialogShow = true
                                    },
                                    onAuthorHandle = { actionStatus ->
                                        authorTarget = fb
                                        authorStatus = actionStatus
                                        authorReply = ""
                                        authorDialogMounted = true
                                        authorDialogShow = true
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (authorDialogMounted && authorTarget != null) {
        val target = authorTarget!!
        val isResolve = authorStatus == "author_resolved"
        OverlayDialog(
            show = authorDialogShow,
            onDismissRequest = { if (!authorBusy) authorDialogShow = false },
            onDismissFinished = { authorDialogMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (isResolve) "核实并已处理" else "不予受理反馈",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = liveryDialogBodyMaxHeight())
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextField(
                            value = authorReply,
                            onValueChange = { authorReply = it },
                            label = if (isResolve) "处理答复（可选）" else "不予受理原因（必填）",
                            singleLine = false,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            enabled = !authorBusy,
                            onClick = { authorDialogShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = if (authorBusy) "提交中…" else "确认提交",
                            enabled = !authorBusy && (isResolve || authorReply.trim().isNotEmpty()),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val effectiveReply = authorReply.trim().ifBlank { "已核实并处理" }
                                scope.launch {
                                    authorBusy = true
                                    try {
                                        val r = withContext(Dispatchers.IO) {
                                            LiveryClient.handleAuthorFeedback(target.id, authorStatus, effectiveReply)
                                        }
                                        when (r) {
                                            is LiveryClient.Result.Ok -> {
                                                authorDialogShow = false
                                                Toast.makeText(context, "已回复处理结果", Toast.LENGTH_SHORT).show()
                                                LiveryStore.notifyRemoteMutated()
                                                vm.reloadFeedbacks(context, showSpinner = false)
                                            }
                                            is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                        }
                                    } finally {
                                        authorBusy = false
                                    }
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    if (proofDialogMounted && viewingProofUrls.isNotEmpty()) {
        LiveryProofFullImageDialog(
            show = proofDialogShow,
            urls = viewingProofUrls,
            initialIndex = viewingProofIdx,
            onDismissRequest = { proofDialogShow = false },
            onDismissFinished = { proofDialogMounted = false },
        )
    }
}

private fun formatFeedbackPenaltyDesc(penaltyKind: String, penaltyDays: Int): String = when (penaltyKind) {
    "feedback_cooldown" -> "处罚：反馈冷却 $penaltyDays 天"
    "feedback_ban" -> "处罚：永久封禁反馈功能"
    "cooldown" -> "处罚：涂装冷却 $penaltyDays 天"
    "livery_ban" -> "处罚：永久封禁涂装功能"
    "paddock_ban" -> "处罚：全站封号"
    else -> ""
}

@Composable
private fun FeedbackCenterCard(
    fb: MyFeedbackInfo,
    isReceivedTab: Boolean,
    onOpenPack: (String) -> Unit,
    onProofClick: (urls: List<String>, idx: Int) -> Unit,
    onAuthorHandle: (status: String) -> Unit,
) {
    val errorCol = colorScheme.error
    val primaryCol = colorScheme.primary
    val isSponsor = fb.feedbackType == "sponsor_proof"
    val (statusLabel, pillBg, pillFg) = remember(fb.status, isSponsor, errorCol, primaryCol) {
        when (fb.status) {
            "resolved" -> Triple("核实并已处理", Color(0xFF1B8A4E).copy(alpha = 0.16f), Color(0xFF1B8A4E))
            "rejected" -> Triple("不予受理", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
            "invalid_punished" -> Triple("已处罚反馈人", errorCol.copy(alpha = 0.16f), errorCol)
            "forwarded_to_author" -> Triple("已反馈给作者", primaryCol.copy(alpha = 0.14f), primaryCol)
            "author_resolved" -> Triple("作者已核实处理", Color(0xFF1B8A4E).copy(alpha = 0.16f), Color(0xFF1B8A4E))
            "author_rejected" -> Triple("作者不予受理", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
            "author_punished" -> Triple("已处罚作者", errorCol.copy(alpha = 0.16f), errorCol)
            "sponsor_approved" -> Triple("已核实提额", Color(0xFF1B8A4E).copy(alpha = 0.16f), Color(0xFF1B8A4E))
            "sponsor_unverified" -> Triple("暂无法验证", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
            "claimed" -> Triple("审核中", primaryCol.copy(alpha = 0.14f), primaryCol)
            else -> Triple(if (isSponsor) "待审核" else "待核查", primaryCol.copy(alpha = 0.14f), primaryCol)
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(
                if (!fb.packId.isNullOrBlank()) {
                    Modifier.clickable { onOpenPack(fb.packId) }
                } else {
                    Modifier
                }
            ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (isSponsor) "赞助提额审核" else fb.packTitle.ifBlank { "已下架涂装" },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                LiveryStatusPill(statusLabel, pillBg, pillFg)
            }
            Text(
                text = "提交时间：${fb.createdAt}",
                fontSize = 12.5.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
            if (isReceivedTab) {
                if (fb.source == "moderator") {
                    Text(
                        text = "审核员直接反馈：${fb.content}",
                        fontSize = 13.sp,
                        color = colorScheme.primary,
                    )
                } else {
                    Text(
                        text = "用户反馈内容：${fb.content}",
                        fontSize = 13.sp,
                        color = colorScheme.onSurface,
                    )
                    if (fb.handleNote.isNotBlank()) {
                        val isAuthorPunished = fb.status == "author_punished"
                        Text(
                            text = if (isAuthorPunished) "审核员处罚说明：${fb.handleNote}" else "审核员说明：${fb.handleNote}",
                            fontSize = 13.sp,
                            color = if (isAuthorPunished) colorScheme.error else colorScheme.primary,
                        )
                    }
                    if (fb.status == "author_punished" && fb.penaltyKind != "none") {
                        val penaltyDesc = formatFeedbackPenaltyDesc(fb.penaltyKind, fb.penaltyDays)
                        if (penaltyDesc.isNotBlank()) {
                            Text(
                                text = penaltyDesc,
                                fontSize = 12.5.sp,
                                color = colorScheme.error,
                            )
                        }
                    }
                }
                if (fb.authorReply.isNotBlank()) {
                    Text(
                        text = "我的答复：${fb.authorReply}",
                        fontSize = 12.5.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                }
                if (fb.status == "forwarded_to_author") {
                    Spacer(Modifier.height(2.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            text = "不予受理",
                            modifier = Modifier.weight(1f),
                            onClick = { onAuthorHandle("author_rejected") },
                        )
                        TextButton(
                            text = "核实并已处理",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = { onAuthorHandle("author_resolved") },
                        )
                    }
                }
            } else if (isSponsor) {
                if (fb.content.isNotBlank()) {
                    Text(
                        text = "我的备注：${fb.content}",
                        fontSize = 13.sp,
                        color = colorScheme.onSurface,
                    )
                }
                if (fb.proofs.isNotEmpty()) {
                    LiveryPurePreviewStrip(
                        urls = fb.proofs.map { it.thumbUrl },
                        requiresAuth = true,
                        onImageClick = { idx, _ -> onProofClick(fb.proofs.map { it.fullUrl }, idx) },
                    )
                }
                if (fb.status == "sponsor_approved" && fb.sponsorAmountCents > 0) {
                    val yuanStr = String.format(Locale.US, "%.2f", fb.sponsorAmountCents / 100.0)
                    Text(
                        text = "已核实赞助 ¥$yuanStr，永久提升 +${LiveryConstants.formatMb2(fb.grantedBonusBytes)}/月",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF1B8A4E),
                    )
                }
                if (fb.handleNote.isNotBlank()) {
                    val noteLabel = if (fb.status == "sponsor_unverified") "暂无法验证原因" else "审核员留言"
                    Text(
                        text = "$noteLabel：${fb.handleNote}",
                        fontSize = 12.5.sp,
                        color = when (fb.status) {
                            "sponsor_unverified" -> Color(0xFFD97706)
                            "sponsor_approved" -> colorScheme.primary
                            else -> colorScheme.onSurfaceVariantSummary
                        },
                    )
                }
            } else {
                val isModDirectFeedback = fb.source == "moderator"
                Text(
                    text = if (isModDirectFeedback) "反馈作者：${fb.content}" else "反馈内容：${fb.content}",
                    fontSize = 13.sp,
                    color = colorScheme.onSurface,
                )
                if (fb.handleNote.isNotBlank() && !(isModDirectFeedback && fb.handleNote.trim() == fb.content.trim())) {
                    val noteText = when (fb.status) {
                        "rejected" -> "不予受理原因：${fb.handleNote}"
                        "invalid_punished" -> "处罚说明：${fb.handleNote}"
                        "forwarded_to_author" -> "审核员转交说明：${fb.handleNote}"
                        "author_punished" -> "作者违规处罚原因：${fb.handleNote}"
                        else -> "处理说明：${fb.handleNote}"
                    }
                    val noteColor = when (fb.status) {
                        "rejected" -> Color(0xFFD97706)
                        "invalid_punished", "author_punished" -> colorScheme.error
                        else -> colorScheme.onSurfaceVariantSummary
                    }
                    Text(
                        text = noteText,
                        fontSize = 12.5.sp,
                        color = noteColor,
                    )
                }
                if (fb.authorReply.isNotBlank()) {
                    Text(
                        text = "原作者答复：${fb.authorReply}",
                        fontSize = 12.5.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                }
                if ((fb.status == "invalid_punished" || fb.status == "author_punished") && fb.penaltyKind != "none") {
                    val penaltyDesc = formatFeedbackPenaltyDesc(fb.penaltyKind, fb.penaltyDays)
                    if (penaltyDesc.isNotBlank()) {
                        Text(
                            text = penaltyDesc,
                            fontSize = 12.5.sp,
                            color = colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

