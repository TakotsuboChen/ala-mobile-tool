package tools.alamobile.mod.ui.screen.livery

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryHistoryCatalog
import tools.alamobile.mod.livery.LiveryQuotaInfo
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.ModFeedbackInfo
import tools.alamobile.mod.livery.ModSubmissionInfo
import tools.alamobile.mod.livery.sortModFeedbacksForDisplay
import tools.alamobile.mod.livery.sortModQueueForDisplay
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.GlassBackIconButton
import tools.alamobile.mod.ui.util.StandardGlassBottomBar
import tools.alamobile.mod.ui.util.isTabletContainer
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private const val RESULT_KEY_MOD_CHANGED = "livery_mod_changed"

/**
 * 涂装审核与反馈处理页 ViewModel（绑定 `Route.LiveryModeration` 导航条目生命周期）。
 * 防止点击条目跳入审核预览或涂装详情再返回时，因局部状态重置触发首帧 `loading` 占位
 * 而将对应 Tab 的 `LazyColumn` 滚动位置 clamp 回顶部。
 */
internal class LiveryModerationViewModel : ViewModel() {
    var queue by mutableStateOf<List<ModSubmissionInfo>>(emptyList())
    var feedbacks by mutableStateOf<List<ModFeedbackInfo>>(emptyList())
    // 0=待审核/待处理, 1=历史记录
    var subListModeIdx by mutableIntStateOf(0)
    var fbListModeIdx by mutableIntStateOf(0)
    var subHistory by mutableStateOf<List<ModSubmissionInfo>>(emptyList())
    var subHistoryTotal by mutableLongStateOf(0L)
    var subHistoryLoading by mutableStateOf(false)
    var subHistoryLoadingMore by mutableStateOf(false)
    var subHistoryLoaded by mutableStateOf(false)
    var subHistoryError by mutableStateOf<String?>(null)

    var fbHistory by mutableStateOf<List<ModFeedbackInfo>>(emptyList())
    var fbHistoryTotal by mutableLongStateOf(0L)
    var fbHistoryLoading by mutableStateOf(false)
    var fbHistoryLoadingMore by mutableStateOf(false)
    var fbHistoryLoaded by mutableStateOf(false)
    var fbHistoryError by mutableStateOf<String?>(null)

    var loading by mutableStateOf(true)
    var everLoaded by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)
    var fbErrorMsg by mutableStateOf<String?>(null)
    var activeTrial by mutableStateOf<Pair<String, String>?>(null)
    var lastRemoteEpoch by mutableLongStateOf(LiveryStore.remoteMutatedEpoch.value)
    var lastClaimedSubId by mutableStateOf<String?>(null)
    var pinScrollSeq by mutableIntStateOf(0)

    private var syncedModEpoch = LiveryStore.modQueueEpoch.value

    init {
        viewModelScope.launch {
            LiveryStore.modQueueEpoch.collect { epoch ->
                if (epoch > 0L && epoch != syncedModEpoch) {
                    syncedModEpoch = epoch
                    val nextQueue = LiveryStore.modQueueSnapshot.value
                    queue = nextQueue
                    val newClaimId = nextQueue.firstOrNull { it.claimedByMe }?.id
                    if (everLoaded && newClaimId != null && newClaimId != lastClaimedSubId) {
                        pinScrollSeq++
                    }
                    lastClaimedSubId = newClaimId
                }
            }
        }
        viewModelScope.launch {
            LiveryStore.activeTrialState.collect { trial ->
                if (everLoaded) {
                    activeTrial = trial
                }
            }
        }
    }

    fun applyFeedbackClaimLocal(feedbackId: String, claimed: Boolean) {
        val updated = feedbacks.map { fb ->
            if (fb.id != feedbackId) {
                fb
            } else if (claimed) {
                fb.copy(status = "claimed", claimedByMe = true)
            } else {
                fb.copy(
                    status = "pending",
                    claimedByMe = false,
                    claimedUsername = "",
                    claimExpiresAt = null,
                )
            }
        }
        val sorted = sortModFeedbacksForDisplay(updated)
        feedbacks = sorted
        LiveryStore.updateModPendingFeedbacksFromQueue(sorted)
    }

    fun removeFeedbackLocal(feedbackId: String) {
        val next = feedbacks.filterNot { it.id == feedbackId }
        feedbacks = next
        LiveryStore.updateModPendingFeedbacksFromQueue(next)
    }

    suspend fun reloadFeedbacksSilent() {
        val fbRes = withContext(Dispatchers.IO) { LiveryClient.fetchModFeedbacks("pending") }
        if (fbRes is LiveryClient.Result.Ok) {
            val sortedFb = sortModFeedbacksForDisplay(fbRes.data)
            feedbacks = sortedFb
            LiveryStore.updateModPendingFeedbacksFromQueue(sortedFb)
        }
    }

    suspend fun loadSubHistory(reset: Boolean) {
        if (reset) {
            if (subHistoryLoading) return
            subHistoryLoading = true
            subHistoryError = null
        } else {
            if (subHistoryLoading || subHistoryLoadingMore || subHistory.size >= subHistoryTotal) return
            subHistoryLoadingMore = true
        }
        val offset = if (reset) 0 else subHistory.size
        try {
            when (val r = withContext(Dispatchers.IO) { LiveryClient.fetchModSubmissionHistory(offset = offset, limit = 30) }) {
                is LiveryClient.Result.Ok -> {
                    subHistory = if (reset) {
                        r.data.items
                    } else {
                        val seen = subHistory.asSequence().map { it.id }.toHashSet()
                        subHistory + r.data.items.filter { it.id !in seen }
                    }
                    subHistoryTotal = if (!reset && r.data.items.isEmpty()) subHistory.size.toLong() else r.data.total
                    subHistoryLoaded = true
                }
                is LiveryClient.Result.Err -> if (reset) subHistoryError = r.message
            }
        } finally {
            subHistoryLoading = false
            subHistoryLoadingMore = false
        }
    }

    suspend fun loadFbHistory(reset: Boolean) {
        if (reset) {
            if (fbHistoryLoading) return
            fbHistoryLoading = true
            fbHistoryError = null
        } else {
            if (fbHistoryLoading || fbHistoryLoadingMore || fbHistory.size >= fbHistoryTotal) return
            fbHistoryLoadingMore = true
        }
        val offset = if (reset) 0 else fbHistory.size
        try {
            when (val r = withContext(Dispatchers.IO) { LiveryClient.fetchModFeedbacksHistory(offset = offset, limit = 30) }) {
                is LiveryClient.Result.Ok -> {
                    fbHistory = if (reset) {
                        r.data.items
                    } else {
                        val seen = fbHistory.asSequence().map { it.id }.toHashSet()
                        fbHistory + r.data.items.filter { it.id !in seen }
                    }
                    fbHistoryTotal = if (!reset && r.data.items.isEmpty()) fbHistory.size.toLong() else r.data.total
                    fbHistoryLoaded = true
                }
                is LiveryClient.Result.Err -> if (reset) fbHistoryError = r.message
            }
        } finally {
            fbHistoryLoading = false
            fbHistoryLoadingMore = false
        }
    }

    suspend fun reloadAll(showSpinner: Boolean = true) {
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        if (showSpinner && queue.isEmpty() && feedbacks.isEmpty()) loading = true
        errorMsg = null
        fbErrorMsg = null
        withContext(Dispatchers.IO) { LiveryStore.purgeExpiredTrialIfLocalExpired() }
        val (subRes, fbRes) = withContext(Dispatchers.IO) {
            kotlinx.coroutines.coroutineScope {
                val sDef = async { LiveryClient.fetchModQueue() }
                val fDef = async { LiveryClient.fetchModFeedbacks("pending") }
                sDef.await() to fDef.await()
            }
        }
        val wasLoaded = everLoaded
        loading = false
        everLoaded = true
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        when (subRes) {
            is LiveryClient.Result.Ok -> {
                val sortedQueue = sortModQueueForDisplay(subRes.data)
                val prevClaimId = lastClaimedSubId
                val newClaimId = sortedQueue.firstOrNull { it.claimedByMe }?.id
                queue = sortedQueue
                lastClaimedSubId = newClaimId
                if (wasLoaded && newClaimId != null && newClaimId != prevClaimId) {
                    pinScrollSeq++
                }
                syncedModEpoch = LiveryStore.cacheModQueue(sortedQueue)
                LiveryStore.updateModPendingFromQueue(sortedQueue)
                withContext(Dispatchers.IO) {
                    LiveryStore.reconcileTrialOverride(
                        isModerator = true,
                        activeClaimedSubId = newClaimId.orEmpty(),
                    )
                    activeTrial = LiveryStore.refreshActiveTrialState()
                }
            }
            is LiveryClient.Result.Err -> {
                activeTrial = withContext(Dispatchers.IO) { LiveryStore.refreshActiveTrialState() }
                errorMsg = subRes.message
            }
        }
        when (fbRes) {
            is LiveryClient.Result.Ok -> {
                val sortedFb = sortModFeedbacksForDisplay(fbRes.data)
                feedbacks = sortedFb
                LiveryStore.updateModPendingFeedbacksFromQueue(sortedFb)
            }
            is LiveryClient.Result.Err -> fbErrorMsg = fbRes.message
        }
    }
}

@Composable
fun LiveryModerationScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    val vm: LiveryModerationViewModel = viewModel { LiveryModerationViewModel() }
    val badges by LiveryStore.badges.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val selectedTab by remember { derivedStateOf { pagerState.targetPage } }
    val subListState = rememberLazyListState()
    val subHistoryListState = rememberLazyListState()
    val fbListState = rememberLazyListState()
    val fbHistoryListState = rememberLazyListState()
    var isRefreshing by remember { mutableStateOf(false) }

    val shouldLoadMoreSubHistory by remember(vm) {
        derivedStateOf {
            val last = subHistoryListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            vm.subListModeIdx == 1 && vm.subHistoryLoaded && !vm.subHistoryLoading &&
                vm.subHistory.size < vm.subHistoryTotal && last >= vm.subHistory.size - 4
        }
    }
    LaunchedEffect(shouldLoadMoreSubHistory, vm.subHistory.size) {
        if (shouldLoadMoreSubHistory) {
            scope.launch { vm.loadSubHistory(reset = false) }
        }
    }

    val shouldLoadMoreFbHistory by remember(vm) {
        derivedStateOf {
            val last = fbHistoryListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            vm.fbListModeIdx == 1 && vm.fbHistoryLoaded && !vm.fbHistoryLoading &&
                vm.fbHistory.size < vm.fbHistoryTotal && last >= vm.fbHistory.size - 4
        }
    }
    LaunchedEffect(shouldLoadMoreFbHistory, vm.fbHistory.size) {
        if (shouldLoadMoreFbHistory) {
            scope.launch { vm.loadFbHistory(reset = false) }
        }
    }

    var handledPinScrollSeq by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(vm.pinScrollSeq) {
        if (vm.pinScrollSeq == handledPinScrollSeq) return@LaunchedEffect
        handledPinScrollSeq = vm.pinScrollSeq
        subListState.requestScrollToItem(0)
    }

    // Handle feedback dialog & claiming state
    var claimingFbId by remember { mutableStateOf<String?>(null) }
    var fbTarget by remember { mutableStateOf<ModFeedbackInfo?>(null) }
    var fbModeIdx by remember { mutableIntStateOf(0) }
    var fbPenaltyIdx by remember { mutableIntStateOf(0) } // 0=feedback_cooldown, 1=feedback_ban
    var fbAuthorPenaltyIdx by remember { mutableIntStateOf(1) } // 1=cooldown
    var fbCooldownDaysIdx by remember { mutableIntStateOf(0) } // default 3 days
    var fbDeletePack by remember { mutableStateOf(true) }
    var fbSponsorAmountText by remember { mutableStateOf("") }
    var fbNote by remember { mutableStateOf("") }
    var fbBusy by remember { mutableStateOf(false) }
    var fbMounted by remember { mutableStateOf(false) }
    var fbShow by remember { mutableStateOf(false) }
    var viewingFbProofUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewingFbProofIdx by remember { mutableIntStateOf(0) }
    var fbProofDialogMounted by remember { mutableStateOf(false) }
    var fbProofDialogShow by remember { mutableStateOf(false) }

    fun claimFeedbackItem(fb: ModFeedbackInfo) {
        scope.launch {
            claimingFbId = fb.id
            val r = withContext(Dispatchers.IO) { LiveryClient.claimModFeedback(fb.id) }
            claimingFbId = null
            when (r) {
                is LiveryClient.Result.Ok -> {
                    val wasNearTop = fbListState.firstVisibleItemIndex == 0 && fbListState.firstVisibleItemScrollOffset < 40
                    vm.applyFeedbackClaimLocal(fb.id, claimed = true)
                    LiveryStore.notifyRemoteMutated()
                    vm.lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
                    launch { vm.reloadFeedbacksSilent() }
                    if (wasNearTop) {
                        fbListState.requestScrollToItem(0)
                    } else {
                        fbListState.animateScrollToItem(0)
                    }
                }
                is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun unclaimFeedbackItem(fb: ModFeedbackInfo) {
        scope.launch {
            claimingFbId = fb.id
            val r = withContext(Dispatchers.IO) { LiveryClient.unclaimModFeedback(fb.id) }
            claimingFbId = null
            when (r) {
                is LiveryClient.Result.Ok -> {
                    val wasNearTop = fbListState.firstVisibleItemIndex == 0 && fbListState.firstVisibleItemScrollOffset < 40
                    vm.applyFeedbackClaimLocal(fb.id, claimed = false)
                    LiveryStore.notifyRemoteMutated()
                    vm.lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
                    launch { vm.reloadFeedbacksSilent() }
                    if (wasNearTop) {
                        fbListState.requestScrollToItem(0)
                    }
                }
                is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        val curEpoch = LiveryStore.remoteMutatedEpoch.value
        if (!vm.everLoaded) {
            vm.reloadAll(showSpinner = true)
        } else if (curEpoch != vm.lastRemoteEpoch) {
            vm.reloadAll(showSpinner = false)
        }
    }

    LaunchedEffect(Unit) {
        navigator.observeResult<Boolean>(RESULT_KEY_MOD_CHANGED).collect { changed ->
            if (changed) {
                navigator.clearResult(RESULT_KEY_MOD_CHANGED)
                vm.reloadAll(showSpinner = false)
            }
        }
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = if (selectedTab == 0) "涂装审核" else "反馈处理",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { navigator.pop() })
                },
            )
        },
        bottomBar = {
            val navItems = remember(badges.modPendingSubmissions, badges.modPendingFeedbacks) {
                listOf(
                    GlassNavigationItem(
                        icon = Icons.Rounded.Gavel,
                        label = "涂装审核",
                        badge = if (badges.modPendingSubmissions > 0) {
                            { LiveryNumericBadge(count = badges.modPendingSubmissions) }
                        } else {
                            null
                        },
                    ),
                    GlassNavigationItem(
                        icon = Icons.Rounded.Feedback,
                        label = "反馈处理",
                        badge = if (badges.modPendingFeedbacks > 0) {
                            { LiveryNumericBadge(count = badges.modPendingFeedbacks) }
                        } else {
                            null
                        },
                    ),
                )
            }
            StandardGlassBottomBar(
                items = navItems,
                selectedIndex = selectedTab,
                onSelect = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
                backdrop = backdrop,
                maxWidth = 260.dp,
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val isSubHistory = page == 0 && vm.subListModeIdx == 1
                val isFbHistory = page == 1 && vm.fbListModeIdx == 1
                val modeItems = remember(page) {
                    if (page == 0) listOf("待审核", "历史记录") else listOf("待处理", "历史记录")
                }
                val modeIdx = if (page == 0) vm.subListModeIdx else vm.fbListModeIdx
                val pageListState = when {
                    page == 0 && !isSubHistory -> subListState
                    page == 0 && isSubHistory -> subHistoryListState
                    page == 1 && !isFbHistory -> fbListState
                    else -> fbHistoryListState
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = innerPadding.calculateTopPadding()),
                ) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                    ) {
                        LiveryWideValueDropdownRow(
                            title = "当前列表",
                            items = modeItems,
                            selectedIndex = modeIdx,
                            onSelectedIndexChange = { nextIdx ->
                                if (page == 0) {
                                    vm.subListModeIdx = nextIdx
                                    if (nextIdx == 1 && !vm.subHistoryLoaded) {
                                        scope.launch { vm.loadSubHistory(reset = true) }
                                    }
                                } else {
                                    vm.fbListModeIdx = nextIdx
                                    if (nextIdx == 1 && !vm.fbHistoryLoaded) {
                                        scope.launch { vm.loadFbHistory(reset = true) }
                                    }
                                }
                            },
                        )
                    }
                    PullToRefresh(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        isRefreshing = isRefreshing,
                        onRefresh = {
                            isRefreshing = true
                            scope.launch {
                                try {
                                    if (page == 0 && vm.subListModeIdx == 1) {
                                        vm.loadSubHistory(reset = true)
                                    } else if (page == 1 && vm.fbListModeIdx == 1) {
                                        vm.loadFbHistory(reset = true)
                                    } else {
                                        vm.reloadAll(showSpinner = false)
                                    }
                                } finally {
                                    isRefreshing = false
                                }
                            }
                        },
                        refreshTexts = LIVERY_REFRESH_TEXTS,
                        topAppBarScrollBehavior = scrollBehavior,
                    ) {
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
                                top = 4.dp,
                                bottom = innerPadding.calculateBottomPadding() + 24.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            overscrollEffect = null,
                        ) {
                        if (page == 0 && isSubHistory) {
                            if (vm.subHistoryLoading && vm.subHistory.isEmpty()) {
                                item(key = "sub_hist_loading") {
                                    Box(modifier = Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                        InfiniteProgressIndicator()
                                    }
                                }
                            } else if (vm.subHistoryError != null && vm.subHistory.isEmpty()) {
                                item(key = "sub_hist_error") {
                                    LiveryEmptyState(
                                        message = vm.subHistoryError ?: "加载历史记录失败",
                                        color = colorScheme.error,
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else if (vm.subHistory.isEmpty()) {
                                item(key = "sub_hist_empty") {
                                    LiveryEmptyState(
                                        message = "暂无涂装审核历史记录",
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else {
                                items(vm.subHistory, key = { "h_${it.id}" }) { sub ->
                                    val (stBadge, stBg, stFg) = resolveModHistorySubPill(sub.status)
                                    val isUpdate = !sub.targetPackId.isNullOrBlank()
                                    val penaltyDesc = formatModPenaltySummary(sub.penaltyKind, sub.penaltyDays)
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { navigator.push(Route.LiveryModerationDetail(sub.id)) },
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
                                                    text = sub.title.ifBlank { "未命名提交" },
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 16.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                LiveryStatusPill(text = stBadge, containerColor = stBg, contentColor = stFg)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                val typeColor = if (isUpdate) Color(0xFF1E88E5) else Color(0xFF1B8A4E)
                                                LiveryStatusPill(
                                                    text = if (isUpdate) "更新请求" else "全新上传",
                                                    containerColor = typeColor.copy(alpha = 0.14f),
                                                    contentColor = typeColor,
                                                )
                                                if (sub.category == "fictional" && sub.isOriginal) {
                                                    LiveryStatusPill(
                                                        text = "原创",
                                                        containerColor = Color(0xFF1B8A4E).copy(alpha = 0.14f),
                                                        contentColor = Color(0xFF1B8A4E),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "上传者：${sub.submitterUsername}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            Text(
                                                text = "提交时间：${sub.createdAt}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            if (sub.reviewedUsername.isNotBlank()) {
                                                Text(
                                                    text = "审核人：${sub.reviewedUsername}",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                            if (!sub.reviewedAt.isNullOrBlank()) {
                                                Text(
                                                    text = "审核时间：${sub.reviewedAt}",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                            if (sub.description.isNotBlank()) {
                                                Text(
                                                    text = "简介：${sub.description}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.onSurface,
                                                )
                                            }
                                            if (penaltyDesc.isNotBlank()) {
                                                Text(
                                                    text = "处罚：$penaltyDesc",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.error,
                                                )
                                            }
                                            if (sub.reviewReason.isNotBlank()) {
                                                Text(
                                                    text = "说明：${sub.reviewReason}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.onSurface,
                                                )
                                            }
                                            val previewUrls = sub.slots.mapNotNull { it.previewUrl.takeIf { u -> u.isNotBlank() } }
                                            if (previewUrls.isNotEmpty()) {
                                                LiveryPurePreviewStrip(urls = previewUrls)
                                            }
                                        }
                                    }
                                }
                                if (vm.subHistoryLoadingMore) {
                                    item(key = "sub_hist_more") {
                                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                            InfiniteProgressIndicator()
                                        }
                                    }
                                }
                            }
                        } else if (page == 0) {
                            if (vm.loading && vm.queue.isEmpty()) {
                                item(key = "loading") {
                                    Box(
                                        modifier = Modifier.fillParentMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        InfiniteProgressIndicator()
                                    }
                                }
                            } else if (vm.errorMsg != null && vm.queue.isEmpty()) {
                                item(key = "error") {
                                    LiveryEmptyState(
                                        message = vm.errorMsg ?: "加载失败",
                                        color = colorScheme.error,
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else if (vm.queue.isEmpty()) {
                                item(key = "empty_queue") {
                                    Column(modifier = Modifier.fillParentMaxSize()) {
                                        vm.activeTrial?.let { (subId, trialTitle) ->
                                            ActiveTrialBannerCard(
                                                subId = subId,
                                                trialTitle = trialTitle,
                                                modifier = Modifier.fillMaxWidth(),
                                                onClearTrial = {
                                                    LiveryStore.clearTrialOverride()
                                                    vm.activeTrial = null
                                                    Toast.makeText(context, "已恢复个人原涂装装配", Toast.LENGTH_SHORT).show()
                                                },
                                            )
                                        }
                                        LiveryEmptyState(
                                            message = "当前待审队列为空",
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth(),
                                        )
                                    }
                                }
                            } else {
                                vm.activeTrial?.let { (subId, trialTitle) ->
                                    item(key = "active_trial") {
                                        ActiveTrialBannerCard(
                                            subId = subId,
                                            trialTitle = trialTitle,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .animateItem(
                                                    fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                    placementSpec = spring(
                                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                                        stiffness = Spring.StiffnessMediumLow,
                                                    ),
                                                    fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                ),
                                            onClearTrial = {
                                                LiveryStore.clearTrialOverride()
                                                vm.activeTrial = null
                                                Toast.makeText(context, "已恢复个人原涂装装配", Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    }
                                }

                                items(vm.queue, key = { it.id }) { sub ->
                                    val (claimBadge, claimBg, claimFg) = resolveModClaimPill(sub.status, sub.claimedByMe)
                                    val isUpdate = !sub.targetPackId.isNullOrBlank()
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                placementSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = Spring.StiffnessMediumLow,
                                                ),
                                                fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                            )
                                            .animateContentSize()
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { navigator.push(Route.LiveryModerationDetail(sub.id)) },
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
                                                    text = sub.title.ifBlank { "未命名提交" },
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 16.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                LiveryStatusPill(
                                                    text = claimBadge,
                                                    containerColor = claimBg,
                                                    contentColor = claimFg,
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                val typeColor = if (isUpdate) Color(0xFF1E88E5) else Color(0xFF1B8A4E)
                                                LiveryStatusPill(
                                                    text = if (isUpdate) "更新请求" else "全新上传",
                                                    containerColor = typeColor.copy(alpha = 0.14f),
                                                    contentColor = typeColor,
                                                )
                                                if (sub.category == "fictional" && sub.isOriginal) {
                                                    LiveryStatusPill(
                                                        text = "原创",
                                                        containerColor = Color(0xFF1B8A4E).copy(alpha = 0.14f),
                                                        contentColor = Color(0xFF1B8A4E),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "上传者：${sub.submitterUsername}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            Text(
                                                text = "提交时间：${sub.createdAt}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            if (sub.description.isNotBlank()) {
                                                Text(
                                                    text = "简介：${sub.description}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.onSurface,
                                                )
                                            }
                                            if (sub.reviewNote.isNotBlank()) {
                                                Text(
                                                    text = if (sub.actionType != "create_pack") "更新说明：${sub.reviewNote}" else "备注：${sub.reviewNote}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.primary,
                                                )
                                            }
                                            if (sub.submitterViolations.isNotEmpty()) {
                                                Text(
                                                    text = "违规记录：${sub.submitterViolations.joinToString("；")}",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.error,
                                                )
                                            }
                                            val previewUrls = sub.slots.mapNotNull { it.previewUrl.takeIf { u -> u.isNotBlank() } }
                                            if (previewUrls.isNotEmpty()) {
                                                LiveryPurePreviewStrip(urls = previewUrls)
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (isFbHistory) {
                            if (vm.fbHistoryLoading && vm.fbHistory.isEmpty()) {
                                item(key = "fb_hist_loading") {
                                    Box(modifier = Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                        InfiniteProgressIndicator()
                                    }
                                }
                            } else if (vm.fbHistoryError != null && vm.fbHistory.isEmpty()) {
                                item(key = "fb_hist_error") {
                                    LiveryEmptyState(
                                        message = vm.fbHistoryError ?: "加载历史记录失败",
                                        color = colorScheme.error,
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else if (vm.fbHistory.isEmpty()) {
                                item(key = "fb_hist_empty") {
                                    LiveryEmptyState(
                                        message = "暂无反馈处理历史记录",
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else {
                                items(vm.fbHistory, key = { "hfb_${it.id}" }) { fb ->
                                    val isSponsor = fb.feedbackType == "sponsor_proof"
                                    val (pillText, pillBg, pillFg) = resolveModHistoryFeedbackPill(fb.status)
                                    val penaltyDesc = formatModPenaltySummary(fb.penaltyKind, fb.penaltyDays)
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
                                                    text = if (isSponsor) "赞助提额审核" else fb.packTitle.ifBlank { "已下架涂装" },
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 16.sp,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                LiveryStatusPill(text = pillText, containerColor = pillBg, contentColor = pillFg)
                                            }
                                            Text(
                                                text = if (isSponsor) "赞助用户：${fb.reporterUsername}" else "反馈者：${fb.reporterUsername}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            Text(
                                                text = "提交时间：${fb.createdAt}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            if (fb.handledUsername.isNotBlank()) {
                                                Text(
                                                    text = "处理人：${fb.handledUsername}",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                            if (!fb.handledAt.isNullOrBlank()) {
                                                Text(
                                                    text = "处理时间：${fb.handledAt}",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                            if (fb.content.isNotBlank()) {
                                                Text(
                                                    text = if (isSponsor) "审核备注：${fb.content}" else "问题描述：${fb.content}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.onSurface,
                                                )
                                            }
                                            if (penaltyDesc.isNotBlank()) {
                                                Text(
                                                    text = "处罚：$penaltyDesc",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.error,
                                                )
                                            }
                                            if (fb.handleNote.isNotBlank()) {
                                                Text(
                                                    text = "处理答复：${fb.handleNote}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.primary,
                                                )
                                            }
                                            if (fb.proofs.isNotEmpty()) {
                                                LiveryPurePreviewStrip(
                                                    urls = fb.proofs.map { it.thumbUrl },
                                                    requiresAuth = true,
                                                    onImageClick = { idx, _ ->
                                                        viewingFbProofUrls = fb.proofs.map { it.fullUrl }
                                                        viewingFbProofIdx = idx
                                                        fbProofDialogMounted = true
                                                        fbProofDialogShow = true
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (vm.fbHistoryLoadingMore) {
                                    item(key = "fb_hist_more") {
                                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                            InfiniteProgressIndicator()
                                        }
                                    }
                                }
                            }
                        } else {
                            if (vm.loading && vm.feedbacks.isEmpty()) {
                                item(key = "fb_loading") {
                                    Box(
                                        modifier = Modifier.fillParentMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        InfiniteProgressIndicator()
                                    }
                                }
                            } else if (vm.fbErrorMsg != null && vm.feedbacks.isEmpty()) {
                                item(key = "fb_error") {
                                    LiveryEmptyState(
                                        message = vm.fbErrorMsg ?: "加载失败",
                                        color = colorScheme.error,
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else if (vm.feedbacks.isEmpty()) {
                                item(key = "fb_empty") {
                                    LiveryEmptyState(
                                        message = "当前待处理问题反馈为空",
                                        modifier = Modifier.fillParentMaxSize(),
                                    )
                                }
                            } else {
                                items(vm.feedbacks, key = { it.id }) { fb ->
                                    val isSponsor = fb.feedbackType == "sponsor_proof"
                                    val isClaimed = fb.status == "claimed"
                                    val isClaimedByOther = isClaimed && !fb.claimedByMe
                                    val (pillText, pillBg, pillFg) = resolveModClaimPill(fb.status, fb.claimedByMe)
                                    val rowBusy = fbBusy || claimingFbId == fb.id

                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateItem(
                                                fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                placementSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = Spring.StiffnessMediumLow,
                                                ),
                                                fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                            )
                                            .animateContentSize(),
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
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 16.sp,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                LiveryStatusPill(
                                                    text = pillText,
                                                    containerColor = pillBg,
                                                    contentColor = pillFg,
                                                )
                                            }
                                            Text(
                                                text = if (isSponsor) "赞助用户：${fb.reporterUsername}" else "反馈人：${fb.reporterUsername}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            Text(
                                                text = "提交时间：${fb.createdAt}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                            if (isSponsor) {
                                                if (fb.content.isNotBlank()) {
                                                    Text(
                                                        text = "审核备注：${fb.content}",
                                                        fontSize = 13.sp,
                                                        color = colorScheme.onSurface,
                                                    )
                                                }
                                                if (fb.proofs.isNotEmpty()) {
                                                    LiveryPurePreviewStrip(
                                                        urls = fb.proofs.map { it.thumbUrl },
                                                        requiresAuth = true,
                                                        onImageClick = { idx, _ ->
                                                            viewingFbProofUrls = fb.proofs.map { it.fullUrl }
                                                            viewingFbProofIdx = idx
                                                            fbProofDialogMounted = true
                                                            fbProofDialogShow = true
                                                        },
                                                    )
                                                }
                                            } else {
                                                Text(
                                                    text = "问题描述：${fb.content}",
                                                    fontSize = 13.sp,
                                                    color = colorScheme.onSurface,
                                                )
                                                if (fb.reporterViolations.isNotEmpty()) {
                                                    Text(
                                                        text = "违规记录：${fb.reporterViolations.joinToString("；")}",
                                                        fontSize = 12.5.sp,
                                                        color = colorScheme.error,
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            when {
                                                fb.status == "pending" -> {
                                                    if (isSponsor) {
                                                        TextButton(
                                                            text = if (claimingFbId == fb.id) "认领中…" else "认领",
                                                            enabled = !rowBusy,
                                                            colors = ButtonDefaults.textButtonColorsPrimary(),
                                                            modifier = Modifier.fillMaxWidth(),
                                                            onClick = { claimFeedbackItem(fb) },
                                                        )
                                                    } else {
                                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                            if (!fb.packId.isNullOrBlank()) {
                                                                TextButton(
                                                                    text = "查看涂装",
                                                                    enabled = !rowBusy,
                                                                    modifier = Modifier.weight(1f),
                                                                    onClick = { navigator.push(Route.LiveryDetail(fb.packId)) },
                                                                )
                                                            }
                                                            TextButton(
                                                                text = if (claimingFbId == fb.id) "认领中…" else "认领",
                                                                enabled = !rowBusy,
                                                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = { claimFeedbackItem(fb) },
                                                            )
                                                        }
                                                    }
                                                }
                                                isClaimed && fb.claimedByMe -> {
                                                    if (!isSponsor && !fb.packId.isNullOrBlank()) {
                                                        TextButton(
                                                            text = "查看涂装",
                                                            enabled = !rowBusy,
                                                            modifier = Modifier.fillMaxWidth(),
                                                            onClick = { navigator.push(Route.LiveryDetail(fb.packId)) },
                                                        )
                                                    }
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        TextButton(
                                                            text = if (claimingFbId == fb.id) "释放中…" else "释放",
                                                            enabled = !rowBusy,
                                                            modifier = Modifier.weight(1f),
                                                            onClick = { unclaimFeedbackItem(fb) },
                                                        )
                                                        TextButton(
                                                            text = "处理",
                                                            enabled = !rowBusy,
                                                            colors = ButtonDefaults.textButtonColorsPrimary(),
                                                            modifier = Modifier.weight(1f),
                                                            onClick = {
                                                                fbTarget = fb
                                                                fbModeIdx = 0
                                                                fbPenaltyIdx = 0
                                                                fbAuthorPenaltyIdx = 1
                                                                fbCooldownDaysIdx = 0
                                                                fbDeletePack = true
                                                                fbSponsorAmountText = ""
                                                                fbNote = ""
                                                                fbMounted = true
                                                                fbShow = true
                                                            },
                                                        )
                                                    }
                                                }
                                                isClaimedByOther -> {
                                                    TextButton(
                                                        text = otherModClaimedLabel(fb.claimedUsername),
                                                        enabled = false,
                                                        modifier = Modifier.fillMaxWidth(),
                                                        onClick = { },
                                                    )
                                                }
                                                else -> Unit
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    if (fbMounted && fbTarget != null) {
        val target = fbTarget!!
        if (target.feedbackType == "sponsor_proof") {
            val sponsorActions = remember {
                listOf(
                    "核实并提额" to "sponsor_approved",
                    "暂无法验证" to "sponsor_unverified",
                )
            }
            val safeModeIdx = fbModeIdx.coerceIn(0, sponsorActions.lastIndex)
            val selectedAction = sponsorActions[safeModeIdx].second
            val rateMb = (LiveryStore.currentQuota()?.sponsorBonusMbPerYuan ?: 20L).coerceAtLeast(1L)
            val parsedCents = LiveryQuotaInfo.parseYuanToCents(fbSponsorAmountText)
            val previewBonusBytes = parsedCents?.let { LiveryQuotaInfo.calcSponsorBonusBytes(it, rateMb) } ?: 0L

            OverlayDialog(
                show = fbShow,
                title = "核实赞助证明",
                onDismissRequest = { if (!fbBusy) fbShow = false },
                onDismissFinished = { fbMounted = false },
                content = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = liveryDialogBodyMaxHeight())
                                .verticalScroll(rememberScrollState())
                                .animateContentSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OverlaySpinnerPreference(
                                items = sponsorActions.map { DropdownItem(it.first) },
                                selectedIndex = safeModeIdx,
                                title = "处理结果",
                                maxHeight = liveryDropdownMaxHeight(),
                                onSelectedIndexChange = { fbModeIdx = it },
                                renderInRootScaffold = false,
                            )
                            if (selectedAction == "sponsor_approved") {
                                TextField(
                                    value = fbSponsorAmountText,
                                    onValueChange = { raw ->
                                        if (raw.length <= 12 && raw.all { ch -> ch in '0'..'9' || ch == '.' }) {
                                            fbSponsorAmountText = raw
                                        }
                                    },
                                    label = "实付赞助金额（元，最多两位小数）",
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (parsedCents != null) {
                                    Text(
                                        text = "预计永久提额：+${LiveryConstants.formatMb2(previewBonusBytes)}/月（每元 +${rateMb}MB）",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.primary,
                                    )
                                } else if (fbSponsorAmountText.isNotBlank()) {
                                    Text(
                                        text = "请输入大于 0 的有效金额（最多两位小数）",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.error,
                                    )
                                }
                                TextField(
                                    value = fbNote,
                                    onValueChange = { fbNote = it },
                                    label = "核验备注（可选）",
                                    singleLine = false,
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                TextField(
                                    value = fbNote,
                                    onValueChange = { fbNote = it },
                                    label = "暂无法验证原因（必填）",
                                    singleLine = false,
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        val canSubmit = !fbBusy && if (selectedAction == "sponsor_approved") {
                            parsedCents != null
                        } else {
                            fbNote.trim().isNotEmpty()
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(
                                text = "取消",
                                enabled = !fbBusy,
                                onClick = { fbShow = false },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(16.dp))
                            TextButton(
                                text = if (fbBusy) "提交中…" else "确认提交",
                                enabled = canSubmit,
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        fbBusy = true
                                        try {
                                            val r = withContext(Dispatchers.IO) {
                                                LiveryClient.handleModFeedback(
                                                    feedbackId = target.id,
                                                    status = selectedAction,
                                                    handleNote = fbNote.trim(),
                                                    sponsorAmountCents = if (selectedAction == "sponsor_approved") parsedCents else null,
                                                )
                                            }
                                            when (r) {
                                                is LiveryClient.Result.Ok -> {
                                                    fbShow = false
                                                    Toast.makeText(context, "赞助证明已处理", Toast.LENGTH_SHORT).show()
                                                    vm.removeFeedbackLocal(target.id)
                                                    LiveryStore.notifyRemoteMutated()
                                                    vm.lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
                                                    launch { vm.reloadFeedbacksSilent() }
                                                }
                                                is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                            }
                                        } finally {
                                            fbBusy = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                },
            )
        } else {
            val actionPairs = remember(target.packIsOriginal) {
                if (target.packIsOriginal) {
                    listOf(
                        "反馈给作者" to "forwarded_to_author",
                        "不予受理" to "rejected",
                        "处罚作者" to "author_punished",
                        "处罚反馈人" to "invalid_punished",
                    )
                } else {
                    listOf(
                        "核实并已处理" to "resolved",
                        "不予受理" to "rejected",
                        "处罚反馈人" to "invalid_punished",
                    )
                }
            }
            val safeModeIdx = fbModeIdx.coerceIn(0, actionPairs.lastIndex)
            val selectedAction = actionPairs[safeModeIdx].second
            OverlayDialog(
                show = fbShow,
                title = "处理问题反馈",
                onDismissRequest = { if (!fbBusy) fbShow = false },
                onDismissFinished = { fbMounted = false },
                content = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = liveryDialogBodyMaxHeight())
                                .verticalScroll(rememberScrollState())
                                .animateContentSize(),
                        ) {
                            val ddMaxHeight = liveryDropdownMaxHeight()
                            OverlaySpinnerPreference(
                                items = actionPairs.map { DropdownItem(it.first) },
                                selectedIndex = safeModeIdx,
                                title = "处理结果",
                                maxHeight = ddMaxHeight,
                                onSelectedIndexChange = { fbModeIdx = it },
                                renderInRootScaffold = false,
                            )
                            AnimatedVisibility(
                                visible = selectedAction == "invalid_punished" || selectedAction == "author_punished",
                                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Spacer(Modifier.height(10.dp))
                                    if (selectedAction == "author_punished") {
                                        OverlaySpinnerPreference(
                                            items = remember { LIVERY_PENALTY_KIND_LABELS.map { DropdownItem(it) } },
                                            selectedIndex = fbAuthorPenaltyIdx,
                                            title = "处罚方式",
                                            maxHeight = ddMaxHeight,
                                            onSelectedIndexChange = { fbAuthorPenaltyIdx = it },
                                            renderInRootScaffold = false,
                                        )
                                        AnimatedVisibility(
                                            visible = LIVERY_PENALTY_KIND_VALUES[fbAuthorPenaltyIdx] == "cooldown",
                                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Spacer(Modifier.height(10.dp))
                                                OverlaySpinnerPreference(
                                                    items = remember { COOLDOWN_DAY_OPTIONS.map { DropdownItem("$it 天") } },
                                                    selectedIndex = fbCooldownDaysIdx,
                                                    title = "冷却天数",
                                                    maxHeight = ddMaxHeight,
                                                    onSelectedIndexChange = { fbCooldownDaysIdx = it },
                                                    renderInRootScaffold = false,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        SwitchPreference(
                                            title = "同时下架该涂装",
                                            checked = fbDeletePack,
                                            onCheckedChange = { fbDeletePack = it },
                                        )
                                    } else {
                                        OverlaySpinnerPreference(
                                            items = remember { FEEDBACK_PENALTY_LABELS.map { DropdownItem(it) } },
                                            selectedIndex = fbPenaltyIdx,
                                            title = "处罚方式",
                                            maxHeight = ddMaxHeight,
                                            onSelectedIndexChange = { fbPenaltyIdx = it },
                                            renderInRootScaffold = false,
                                        )
                                        AnimatedVisibility(
                                            visible = FEEDBACK_PENALTY_VALUES[fbPenaltyIdx] == "feedback_cooldown",
                                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Spacer(Modifier.height(10.dp))
                                                OverlaySpinnerPreference(
                                                    items = remember { COOLDOWN_DAY_OPTIONS.map { DropdownItem("$it 天") } },
                                                    selectedIndex = fbCooldownDaysIdx,
                                                    title = "冷却天数",
                                                    maxHeight = ddMaxHeight,
                                                    onSelectedIndexChange = { fbCooldownDaysIdx = it },
                                                    renderInRootScaffold = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            TextField(
                                value = fbNote,
                                onValueChange = { fbNote = it },
                                label = when (selectedAction) {
                                    "resolved" -> "处理答复（可选）"
                                    "forwarded_to_author" -> "给作者的说明（必填）"
                                    "rejected" -> "不予受理原因（必填）"
                                    else -> "处罚原因（必填）"
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(
                                text = "取消",
                                enabled = !fbBusy,
                                onClick = { fbShow = false },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(16.dp))
                            TextButton(
                                text = if (fbBusy) "提交中…" else "确认提交",
                                enabled = !fbBusy && (selectedAction == "resolved" || fbNote.trim().isNotEmpty()),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val pKind = when (selectedAction) {
                                        "invalid_punished" -> FEEDBACK_PENALTY_VALUES[fbPenaltyIdx]
                                        "author_punished" -> LIVERY_PENALTY_KIND_VALUES[fbAuthorPenaltyIdx]
                                        else -> "none"
                                    }
                                    val pDays = if (pKind == "feedback_cooldown" || pKind == "cooldown") COOLDOWN_DAY_OPTIONS[fbCooldownDaysIdx] else 0
                                    val delPackArg = if (selectedAction == "author_punished") fbDeletePack else null
                                    scope.launch {
                                        fbBusy = true
                                        try {
                                            val r = withContext(Dispatchers.IO) {
                                                LiveryClient.handleModFeedback(
                                                    feedbackId = target.id,
                                                    status = selectedAction,
                                                    handleNote = fbNote.trim(),
                                                    penaltyKind = pKind,
                                                    penaltyDays = pDays,
                                                    deletePack = delPackArg,
                                                )
                                            }
                                            when (r) {
                                                is LiveryClient.Result.Ok -> {
                                                    fbShow = false
                                                    Toast.makeText(context, "问题反馈已处理", Toast.LENGTH_SHORT).show()
                                                    vm.removeFeedbackLocal(target.id)
                                                    LiveryStore.notifyRemoteMutated()
                                                    vm.lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
                                                    launch { vm.reloadFeedbacksSilent() }
                                                }
                                                is LiveryClient.Result.Err -> {
                                                    Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        } finally {
                                            fbBusy = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                },
            )
        }
    }

    if (fbProofDialogMounted && viewingFbProofUrls.isNotEmpty()) {
        LiveryProofFullImageDialog(
            show = fbProofDialogShow,
            urls = viewingFbProofUrls,
            initialIndex = viewingFbProofIdx,
            onDismissRequest = { fbProofDialogShow = false },
            onDismissFinished = { fbProofDialogMounted = false },
        )
    }
}

@Composable
fun LiveryModerationDetailScreen(submissionId: String) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    var sub by remember(submissionId) { mutableStateOf(LiveryStore.findCachedModSubmission(submissionId)) }
    var loading by remember(submissionId) { mutableStateOf(sub == null) }
    var errorMsg by remember(submissionId) { mutableStateOf<String?>(null) }
    var activeTrial by remember { mutableStateOf<Pair<String, String>?>(null) }
    var trialBusy by remember { mutableStateOf(false) }
    var trialProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var mutated by remember(submissionId) { mutableStateOf(false) }

    // Decide dialog two-variable state
    var decideSub by remember { mutableStateOf<ModSubmissionInfo?>(null) }
    var decideModeIdx by remember { mutableIntStateOf(0) } // 0=approve, 1=reject_editable, 2=delete_violation
    var penaltyIdx by remember { mutableIntStateOf(1) } // default cooldown
    var cooldownDaysIdx by remember { mutableIntStateOf(0) } // default 3 days
    var decideReason by remember { mutableStateOf("") }
    var decideMounted by remember { mutableStateOf(false) }
    var decideShow by remember { mutableStateOf(false) }

    var onlyHighlightContent by remember(submissionId) { mutableStateOf(true) }
    var viewingProofUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewingProofIdx by remember { mutableIntStateOf(0) }
    var proofDialogMounted by remember { mutableStateOf(false) }
    var proofDialogShow by remember { mutableStateOf(false) }

    fun navigateBack() {
        if (mutated) {
            navigator.setResult(RESULT_KEY_MOD_CHANGED, true)
        } else {
            navigator.pop()
        }
    }

    BackHandler(enabled = mutated) {
        navigator.setResult(RESULT_KEY_MOD_CHANGED, true)
    }

    suspend fun refreshDetail() {
        withContext(Dispatchers.IO) { LiveryStore.purgeExpiredTrialIfLocalExpired() }
        val qRes = withContext(Dispatchers.IO) { LiveryClient.fetchModQueue() }
        if (qRes is LiveryClient.Result.Ok) {
            val sorted = sortModQueueForDisplay(qRes.data)
            LiveryStore.cacheModQueue(sorted)
            LiveryStore.updateModPendingFromQueue(sorted)
            val fromQueue = sorted.firstOrNull { it.id == submissionId }
            withContext(Dispatchers.IO) {
                val myClaim = sorted.firstOrNull { it.claimedByMe }
                LiveryStore.reconcileTrialOverride(
                    isModerator = true,
                    activeClaimedSubId = myClaim?.id.orEmpty(),
                )
                activeTrial = LiveryStore.refreshActiveTrialState()
            }
            if (fromQueue != null) {
                sub = fromQueue
                loading = false
                errorMsg = null
                return
            }
        } else {
            activeTrial = withContext(Dispatchers.IO) { LiveryStore.refreshActiveTrialState() }
        }
        // Fallback to single submission detail endpoint (supports read-only history items).
        when (val dRes = withContext(Dispatchers.IO) { LiveryClient.fetchModSubmissionDetail(submissionId) }) {
            is LiveryClient.Result.Ok -> {
                sub = dRes.data
                errorMsg = null
            }
            is LiveryClient.Result.Err -> {
                if (sub == null) errorMsg = dRes.message
            }
        }
        loading = false
    }

    LaunchedEffect(submissionId) {
        refreshDetail()
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "审核预览",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { navigateBack() })
                },
            )
        },
        bottomBar = {
            val current = sub
            if (current != null && !current.isHistory) {
                BlurredBar(backdrop) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(barColor)
                            .navigationBarsPadding(),
                    ) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!current.claimedByMe && current.status == "pending") {
                                val claimBtnText = if (trialBusy) {
                                    trialProgress?.let { (done, total) ->
                                        if (total > 0) "载入中 $done/$total" else "载入中…"
                                    } ?: "认领中…"
                                } else {
                                    "认领并下进试用槽"
                                }
                                TextButton(
                                    text = claimBtnText,
                                    enabled = !trialBusy,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        scope.launch {
                                            trialBusy = true
                                            trialProgress = null
                                            try {
                                                val cRes = withContext(Dispatchers.IO) { LiveryClient.claimSubmission(current.id) }
                                                if (cRes is LiveryClient.Result.Ok) {
                                                    mutated = true
                                                    val dlRes = withContext(Dispatchers.IO) {
                                                        LiveryClient.downloadTrialToSandbox(current.id) { done, total ->
                                                            scope.launch { trialProgress = done to total }
                                                        }
                                                    }
                                                    if (dlRes is LiveryClient.Result.Ok) {
                                                        Toast.makeText(context, "已载入临时试用槽，可开游戏验车", Toast.LENGTH_LONG).show()
                                                    } else if (dlRes is LiveryClient.Result.Err) {
                                                        Toast.makeText(context, dlRes.message, Toast.LENGTH_LONG).show()
                                                    }
                                                    refreshDetail()
                                                } else if (cRes is LiveryClient.Result.Err) {
                                                    Toast.makeText(context, cRes.message, Toast.LENGTH_LONG).show()
                                                }
                                            } finally {
                                                trialProgress = null
                                                trialBusy = false
                                            }
                                        }
                                    },
                                )
                            } else if (current.claimedByMe) {
                                val reloadBtnText = if (trialBusy && trialProgress != null) {
                                    val (done, total) = trialProgress!!
                                    if (total > 0) "重载 $done/$total" else "重载中…"
                                } else {
                                    "重载"
                                }
                                TextButton(
                                    text = reloadBtnText,
                                    enabled = !trialBusy,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        scope.launch {
                                            trialBusy = true
                                            trialProgress = 0 to 0
                                            try {
                                                val dlRes = withContext(Dispatchers.IO) {
                                                    LiveryClient.downloadTrialToSandbox(current.id) { done, total ->
                                                        scope.launch { trialProgress = done to total }
                                                    }
                                                }
                                                activeTrial = withContext(Dispatchers.IO) { LiveryStore.readActiveTrialSummary() }
                                                mutated = true
                                                when (dlRes) {
                                                    is LiveryClient.Result.Ok -> Toast.makeText(context, "试用槽已更新，可开游戏验车", Toast.LENGTH_SHORT).show()
                                                    is LiveryClient.Result.Err -> Toast.makeText(context, dlRes.message, Toast.LENGTH_LONG).show()
                                                }
                                            } finally {
                                                trialProgress = null
                                                trialBusy = false
                                            }
                                        }
                                    },
                                )
                                TextButton(
                                    text = "释放",
                                    enabled = !trialBusy,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        scope.launch {
                                            trialBusy = true
                                            try {
                                                val uRes = withContext(Dispatchers.IO) { LiveryClient.unclaimSubmission(current.id) }
                                                if (uRes is LiveryClient.Result.Ok) {
                                                    mutated = true
                                                    if (activeTrial?.first == current.id) LiveryStore.clearTrialOverride()
                                                    Toast.makeText(context, "已释放审核认领", Toast.LENGTH_SHORT).show()
                                                    refreshDetail()
                                                } else if (uRes is LiveryClient.Result.Err) {
                                                    Toast.makeText(context, uRes.message, Toast.LENGTH_LONG).show()
                                                }
                                            } finally {
                                                trialBusy = false
                                            }
                                        }
                                    },
                                )
                                TextButton(
                                    text = "裁决",
                                    enabled = !trialBusy,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        decideSub = current
                                        decideModeIdx = 0
                                        penaltyIdx = 1
                                        cooldownDaysIdx = 0
                                        decideReason = ""
                                        decideMounted = true
                                        decideShow = true
                                    },
                                )
                            } else {
                                TextButton(
                                    text = otherModClaimedLabel(current.claimedUsername),
                                    enabled = false,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {},
                                )
                            }
                        }
                    }
                }
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            val s = sub
            if (loading && s == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    InfiniteProgressIndicator()
                }
            } else if (s == null) {
                LiveryEmptyState(
                    message = errorMsg ?: "该审核单已处理或撤回",
                    color = if (errorMsg != null) colorScheme.error else colorScheme.onBackground.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            } else {
                val isUpdate = !s.targetPackId.isNullOrBlank()
                val slotByKey = remember(s.slots) { s.slots.associateBy { it.slotKey } }
                val deletedByKey = remember(s.deletedSlots) { s.deletedSlots.associateBy { it.slotKey } }
                val presentEras = remember(s.slots, s.deletedSlots) {
                    (s.slots.map { it.era } + s.deletedSlots.map { it.era }).toSet()
                }
                val singleTeamId = remember(s.slots, s.deletedSlots) {
                    s.slots.firstOrNull()?.teamId ?: s.deletedSlots.firstOrNull()?.teamId
                }
                val changedSlotKeys = remember(s.slots, deletedByKey) {
                    s.slots
                        .filter { it.changeStatus in setOf("added", "replaced", "updated_flags", "updated_meta") }
                        .map { it.slotKey }
                        .toSet() + deletedByKey.keys
                }
                val (isCrossEra, previewTeams) = remember(
                    s.packKind,
                    s.era,
                    presentEras,
                    singleTeamId,
                    onlyHighlightContent,
                    isUpdate,
                    s.slots,
                    s.deletedSlots,
                    changedSlotKeys,
                ) {
                    if (!onlyHighlightContent) {
                        resolveLiveryPreviewTeams(
                            packKind = s.packKind,
                            era = s.era,
                            presentEras = presentEras,
                            singleTeamId = singleTeamId,
                        )
                    } else if (!isUpdate) {
                        resolvePopulatedPreviewTeams(
                            s.slots.map { it.era to it.teamId }.toSet(),
                        )
                    } else {
                        val changedPairs = (
                            s.slots.filter { it.slotKey in changedSlotKeys }.map { it.era to it.teamId } +
                                s.deletedSlots.map { it.era to it.teamId }
                            ).toSet()
                        resolvePopulatedPreviewTeams(changedPairs)
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        bottom = innerPadding.calculateBottomPadding() + 12.dp,
                    ),
                    overscrollEffect = null,
                ) {
                    activeTrial?.let { (trialSubId, trialTitle) ->
                        item(key = "active_trial") {
                            ActiveTrialBannerCard(
                                subId = trialSubId,
                                trialTitle = trialTitle,
                                modifier = Modifier.fillMaxWidth(),
                                onClearTrial = {
                                    LiveryStore.clearTrialOverride()
                                    activeTrial = null
                                    mutated = true
                                    Toast.makeText(context, "已恢复个人原涂装装配", Toast.LENGTH_SHORT).show()
                                },
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }

                    item(key = "mod_detail_summary") {
                        val (claimBadge, claimBg, claimFg) = if (s.isHistory) {
                            resolveModHistorySubPill(s.status)
                        } else {
                            resolveModClaimPill(s.status, s.claimedByMe)
                        }
                        val catLabel = when (s.category) {
                            "real_regular" -> "现实涂装 · 常规涂装"
                            "real_special" -> "现实涂装 · 分站特殊涂装"
                            else -> "虚构涂装"
                        }
                        val kindLabel = if (s.packKind == "single") "单张" else "套装"
                        val eraLabel = when {
                            isCrossEra -> "跨车型时代"
                            s.era != null -> LiveryConstants.eraLongName(s.era)
                            previewTeams.firstOrNull() != null -> LiveryConstants.eraLongName(previewTeams.first().era)
                            else -> ""
                        }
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
                                        text = s.title.ifBlank { "未命名提交" },
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    LiveryStatusPill(
                                        text = claimBadge,
                                        containerColor = claimBg,
                                        contentColor = claimFg,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val typeColor = if (isUpdate) Color(0xFF1E88E5) else Color(0xFF1B8A4E)
                                    LiveryStatusPill(
                                        text = if (isUpdate) "更新请求" else "全新上传",
                                        containerColor = typeColor.copy(alpha = 0.14f),
                                        contentColor = typeColor,
                                    )
                                    if (s.category == "fictional" && s.isOriginal) {
                                        LiveryStatusPill(
                                            text = "原创",
                                            containerColor = Color(0xFF1B8A4E).copy(alpha = 0.14f),
                                            contentColor = Color(0xFF1B8A4E),
                                        )
                                    }
                                }
                                Text(
                                    text = listOf(catLabel, kindLabel, eraLabel, "共 ${s.itemCount} 张")
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    fontSize = 12.5.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                Text(
                                    text = "上传者：${s.submitterUsername}",
                                    fontSize = 12.5.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                Text(
                                    text = "提交时间：${s.createdAt}",
                                    fontSize = 12.5.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                if (s.isHistory) {
                                    if (s.reviewedUsername.isNotBlank()) {
                                        Text(
                                            text = "审核人：${s.reviewedUsername}",
                                            fontSize = 12.5.sp,
                                            color = colorScheme.onSurfaceVariantSummary,
                                        )
                                    }
                                    if (!s.reviewedAt.isNullOrBlank()) {
                                        Text(
                                            text = "审核时间：${s.reviewedAt}",
                                            fontSize = 12.5.sp,
                                            color = colorScheme.onSurfaceVariantSummary,
                                        )
                                    }
                                }
                                val titleChanged = isUpdate && (
                                    s.titleChanged ||
                                        (s.oldTitle.isNotBlank() && s.title.isNotBlank() && s.oldTitle != s.title)
                                    )
                                if (titleChanged) {
                                    Text(
                                        text = "原标题：${s.oldTitle.ifBlank { "（无）" }}",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.onSurfaceVariantSummary,
                                    )
                                    Text(
                                        text = "新标题：${s.title.ifBlank { "（无）" }}",
                                        fontSize = 13.sp,
                                        color = colorScheme.primary,
                                    )
                                }
                                val descChanged = isUpdate && (
                                    s.descriptionChanged == true ||
                                        (s.descriptionChanged == null && s.oldDescription.isNotBlank() && s.description.isNotBlank() && s.oldDescription != s.description)
                                    )
                                if (descChanged) {
                                    Text(
                                        text = "原简介：${s.oldDescription.ifBlank { "（无）" }}",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.onSurfaceVariantSummary,
                                    )
                                    Text(
                                        text = "新简介：${s.description.ifBlank { "（无）" }}",
                                        fontSize = 13.sp,
                                        color = colorScheme.primary,
                                    )
                                } else if (s.description.isNotBlank()) {
                                    Text(
                                        text = "简介：${s.description}",
                                        fontSize = 13.sp,
                                        color = colorScheme.onSurface,
                                    )
                                }
                                if (s.reviewNote.isNotBlank()) {
                                    Text(
                                        text = if (isUpdate) "更新说明：${s.reviewNote}" else "备注：${s.reviewNote}",
                                        fontSize = 13.sp,
                                        color = colorScheme.primary,
                                    )
                                }
                                if (s.submitterViolations.isNotEmpty()) {
                                    Text(
                                        text = "违规记录：${s.submitterViolations.joinToString("；")}",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.error,
                                    )
                                }
                                if (s.isHistory) {
                                    val penaltyDesc = formatModPenaltySummary(s.penaltyKind, s.penaltyDays)
                                    if (penaltyDesc.isNotBlank()) {
                                        Text(
                                            text = "处罚：$penaltyDesc",
                                            fontSize = 12.5.sp,
                                            color = colorScheme.error,
                                        )
                                    }
                                    if (s.reviewReason.isNotBlank()) {
                                        Text(
                                            text = "处理说明：${s.reviewReason}",
                                            fontSize = 13.sp,
                                            color = colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    if (s.proofs.isNotEmpty()) {
                        item(key = "mod_detail_proofs") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "原创作品证明（${s.proofs.size} 张，点击查看大图）",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.onSurface,
                                    )
                                    LiveryPurePreviewStrip(
                                        urls = s.proofs.map { it.thumbUrl },
                                        requiresAuth = true,
                                        onImageClick = { idx, _ ->
                                            val allFulls = s.proofs.map { it.fullUrl }.filter { it.isNotBlank() }
                                            if (allFulls.isNotEmpty()) {
                                                viewingProofUrls = allFulls
                                                viewingProofIdx = idx
                                                proofDialogMounted = true
                                                proofDialogShow = true
                                            }
                                        },
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }

                    item(key = "mod_detail_filter_switch") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            SwitchPreference(
                                title = if (isUpdate) "仅显示变更内容" else "仅显示包含的涂装内容",
                                checked = onlyHighlightContent,
                                onCheckedChange = { onlyHighlightContent = it },
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    if (onlyHighlightContent && isUpdate && previewTeams.isEmpty()) {
                        item(key = "mod_no_slot_changes") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "本次更新仅修改了文字信息，无槽位图片变更",
                                    fontSize = 13.5.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    } else {
                        items(previewTeams, key = { "${it.era}_${it.teamId}" }) { team ->
                            val teamSurvivingSlots = remember(team, slotByKey) {
                                LIVERY_SLOT_ORDER.mapNotNull { st ->
                                    slotByKey[LiveryConstants.slotKey(team.era, team.teamId, st)]
                                }
                            }
                            val teamDeletedSlots = remember(team, deletedByKey) {
                                LIVERY_SLOT_ORDER.mapNotNull { st ->
                                    deletedByKey[LiveryConstants.slotKey(team.era, team.teamId, st)]
                                }
                            }
                            val teamDisplayName = remember(teamSurvivingSlots) {
                                teamSurvivingSlots.firstNotNullOfOrNull { slot ->
                                    slot.displayTeamName.takeIf { it.isNotBlank() }
                                }.orEmpty()
                            }
                            val deletedTeamDisplayName = remember(teamDeletedSlots) {
                                teamDeletedSlots.firstNotNullOfOrNull { del ->
                                    del.displayTeamName.takeIf { it.isNotBlank() }
                                }.orEmpty()
                            }
                            val formattedTeamName = remember(teamDisplayName, team.teamName) {
                                LiveryHistoryCatalog.formatTeamPreviewHeader(teamDisplayName, team.teamName)
                            }
                            val headerTitle = if (isCrossEra) {
                                "$formattedTeamName · ${LiveryConstants.eraShortName(team.era)}"
                            } else {
                                formattedTeamName
                            }
                            val visibleSlots = remember(onlyHighlightContent, isUpdate, team, slotByKey, changedSlotKeys) {
                                if (!onlyHighlightContent) {
                                    LIVERY_SLOT_ORDER
                                } else if (!isUpdate) {
                                    LIVERY_SLOT_ORDER.filter { LiveryConstants.slotKey(team.era, team.teamId, it) in slotByKey }
                                } else {
                                    LIVERY_SLOT_ORDER.filter { LiveryConstants.slotKey(team.era, team.teamId, it) in changedSlotKeys }
                                }
                            }
                            val headerSubtitle = remember(isUpdate, team, teamSurvivingSlots, deletedTeamDisplayName) {
                                if (!isUpdate) {
                                    null
                                } else {
                                    val changedSlot = teamSurvivingSlots.firstOrNull { it.displayTeamChanged }
                                    when {
                                        changedSlot != null -> {
                                            val oldLabel = changedSlot.oldDisplayTeamName.ifBlank { "未设置" }
                                            val newLabel = changedSlot.displayTeamName.ifBlank { team.teamName }
                                            "$oldLabel → $newLabel"
                                        }
                                        teamSurvivingSlots.isEmpty() && deletedTeamDisplayName.isNotBlank() && deletedTeamDisplayName != team.teamName -> {
                                            "$deletedTeamDisplayName → 已移除"
                                        }
                                        else -> null
                                    }
                                }
                            }
                            val modSlotColumns = if (isTabletContainer()) 4 else 2
                            val modSlotRows = remember(visibleSlots, modSlotColumns) { visibleSlots.chunked(modSlotColumns) }
                            LiveryTeamSectionHeader(title = headerTitle, subtitle = headerSubtitle)
                            LiveryDynamicSlotGridCard(slotTypes = visibleSlots) { slotType, cellModifier ->
                                val sKey = LiveryConstants.slotKey(team.era, team.teamId, slotType)
                                val slot = slotByKey[sKey]
                                val del = if (slot == null) deletedByKey[sKey] else null
                                val cBadge: String?
                                val cColor: Color
                                val removedDefault: Boolean
                                val cmpUrl: String?
                                val cmpMetallic: Int?
                                val cmpMatte: Int?
                                val enableCompare: Boolean

                                if (isUpdate && del != null) {
                                    cBadge = if (del.previewUrl.isNotBlank()) "移除 | 长按进行对比" else "移除"
                                    cColor = Color(0xFFDC2626)
                                    removedDefault = true
                                    cmpUrl = del.previewUrl.takeIf { it.isNotBlank() }
                                    cmpMetallic = del.paintMetallic
                                    cmpMatte = del.finishMatte
                                    enableCompare = del.previewUrl.isNotBlank()
                                } else if (isUpdate && slot != null) {
                                    removedDefault = false
                                    when (slot.changeStatus) {
                                        "added" -> {
                                            cBadge = "新增"
                                            cColor = Color(0xFF1B8A4E)
                                            cmpUrl = null
                                            cmpMetallic = null
                                            cmpMatte = null
                                            enableCompare = false
                                        }
                                        "replaced" -> {
                                            val hasOld = slot.oldPreviewUrl.isNotBlank()
                                            val hasFinishDiff = hasOld &&
                                                slotType == LiveryConstants.SLOT_LIVERY &&
                                                (slot.oldPaintMetallic != slot.paintMetallic || slot.oldFinishMatte != slot.finishMatte)
                                            val baseLabel = if (hasFinishDiff) "替换+改材质" else "替换"
                                            cBadge = if (hasOld) "$baseLabel | 长按进行对比" else baseLabel
                                            cColor = Color(0xFF1E88E5)
                                            cmpUrl = slot.oldPreviewUrl.takeIf { hasOld }
                                            cmpMetallic = slot.oldPaintMetallic
                                            cmpMatte = slot.oldFinishMatte
                                            enableCompare = hasOld
                                        }
                                        "updated_flags" -> {
                                            val hasFinishDiff = slot.oldPaintMetallic != slot.paintMetallic ||
                                                slot.oldFinishMatte != slot.finishMatte
                                            val cmp = if (hasFinishDiff) slot.oldPreviewUrl.ifBlank { slot.previewUrl } else ""
                                            cBadge = if (cmp.isNotBlank()) "改材质 | 长按进行对比" else "改材质"
                                            cColor = Color(0xFFD97706)
                                            cmpUrl = cmp.takeIf { it.isNotBlank() }
                                            cmpMetallic = slot.oldPaintMetallic
                                            cmpMatte = slot.oldFinishMatte
                                            enableCompare = cmp.isNotBlank()
                                        }
                                        "updated_meta" -> {
                                            // Metadata-only changes (team/driver name) appear on the header/slot details, never on the image itself.
                                            cBadge = null
                                            cColor = Color.Transparent
                                            cmpUrl = null
                                            cmpMetallic = null
                                            cmpMatte = null
                                            enableCompare = false
                                        }
                                        else -> {
                                            cBadge = null
                                            cColor = Color.Transparent
                                            cmpUrl = null
                                            cmpMetallic = null
                                            cmpMatte = null
                                            enableCompare = false
                                        }
                                    }
                                } else {
                                    removedDefault = false
                                    cBadge = null
                                    cColor = Color.Transparent
                                    cmpUrl = null
                                    cmpMetallic = null
                                    cmpMatte = null
                                    enableCompare = false
                                }

                                val isHelmetSlot = slotType == LiveryConstants.SLOT_HELMET_1 || slotType == LiveryConstants.SLOT_HELMET_2
                                val cellChangeDetails = buildList {
                                    if (isUpdate && del != null) {
                                        if (isHelmetSlot && del.driverName.isNotBlank()) {
                                            add("${LiveryConstants.driverShortName(del.driverName)} → 已移除")
                                        }
                                    } else if (isUpdate && slot != null && slot.changeStatus != "added" && slot.driverChanged) {
                                        val oldDrv = LiveryConstants.driverShortName(slot.oldDriverName).ifBlank { "无" }
                                        val newDrv = LiveryConstants.driverShortName(slot.driverName).ifBlank { "无" }
                                        add("$oldDrv → $newDrv")
                                    }
                                }

                                val tCamSubtitle = LiveryConstants.activeAeroHelmetTCamLabel(team.era, slotType)
                                val reserveTCamSpace = team.era == LiveryConstants.ERA_ACTIVE_AERO &&
                                    modSlotRows.any { row ->
                                        slotType in row && row.any {
                                            it == LiveryConstants.SLOT_HELMET_1 || it == LiveryConstants.SLOT_HELMET_2
                                        }
                                    }

                                LiveryPreviewSlotGridCell(
                                    modifier = cellModifier,
                                    slotType = slotType,
                                    hasContent = slot != null,
                                    bitmap = null,
                                    remoteUrl = slot?.previewUrl,
                                    requiresAuth = slot?.previewUrl?.contains("/v1/liveries/submissions/") == true,
                                    paintMetallic = slot?.paintMetallic ?: 0,
                                    finishMatte = slot?.finishMatte ?: 0,
                                    changeBadge = cBadge,
                                    changeBadgeColor = cColor,
                                    isRemovedDefault = removedDefault,
                                    removedLabel = "已移除",
                                    comparePreviewUrl = cmpUrl,
                                    compareRequiresAuth = cmpUrl?.contains("/v1/liveries/submissions/") == true,
                                    comparePaintMetallic = cmpMetallic,
                                    compareFinishMatte = cmpMatte,
                                    enableLongPressCompare = enableCompare,
                                    driverName = slot?.driverName.orEmpty(),
                                    compareDriverName = when {
                                        isUpdate && del != null -> del.driverName
                                        isUpdate && slot != null && slot.driverChanged -> slot.oldDriverName
                                        else -> null
                                    },
                                    titleSubtitle = tCamSubtitle,
                                    reserveTitleSubtitleSpace = reserveTCamSpace,
                                    changeDetails = cellChangeDetails,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }

    if (decideMounted && decideSub != null) {
        val target = decideSub!!
        OverlayDialog(
            show = decideShow,
            title = "提交审核裁决",
            onDismissRequest = { decideShow = false },
            onDismissFinished = { decideMounted = false },
            content = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = liveryDialogBodyMaxHeight())
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(),
                    ) {
                        val ddMaxHeight = liveryDropdownMaxHeight()
                        OverlaySpinnerPreference(
                            items = remember { listOf(DropdownItem("通过上架"), DropdownItem("打回编辑"), DropdownItem("违规删除并处罚")) },
                            selectedIndex = decideModeIdx,
                            title = "裁决结果",
                            maxHeight = ddMaxHeight,
                            onSelectedIndexChange = { decideModeIdx = it },
                            renderInRootScaffold = false,
                        )
                        AnimatedVisibility(
                            visible = decideModeIdx == 2,
                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Spacer(Modifier.height(10.dp))
                                OverlaySpinnerPreference(
                                    items = remember { LIVERY_PENALTY_KIND_LABELS.map { DropdownItem(it) } },
                                    selectedIndex = penaltyIdx,
                                    title = "处罚方式",
                                    maxHeight = ddMaxHeight,
                                    onSelectedIndexChange = { penaltyIdx = it },
                                    renderInRootScaffold = false,
                                )
                                AnimatedVisibility(
                                    visible = LIVERY_PENALTY_KIND_VALUES[penaltyIdx] == "cooldown",
                                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Spacer(Modifier.height(10.dp))
                                        OverlaySpinnerPreference(
                                            items = remember { COOLDOWN_DAY_OPTIONS.map { DropdownItem("$it 天") } },
                                            selectedIndex = cooldownDaysIdx,
                                            title = "冷却天数",
                                            maxHeight = ddMaxHeight,
                                            onSelectedIndexChange = { cooldownDaysIdx = it },
                                            renderInRootScaffold = false,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        TextField(
                            value = decideReason,
                            onValueChange = { decideReason = it },
                            label = if (decideModeIdx == 0) "审核备注（可选）" else "详细打回/处罚原因（必填）",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            onClick = { decideShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(16.dp))
                        TextButton(
                            text = "确认裁决",
                            enabled = decideModeIdx == 0 || decideReason.trim().isNotEmpty(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val decision = when (decideModeIdx) {
                                    0 -> "approve"
                                    1 -> "reject_editable"
                                    else -> "delete_violation"
                                }
                                val pKind = if (decideModeIdx == 2) LIVERY_PENALTY_KIND_VALUES[penaltyIdx] else "none"
                                val pDays = if (pKind == "cooldown") COOLDOWN_DAY_OPTIONS[cooldownDaysIdx] else 0
                                decideShow = false
                                scope.launch {
                                    trialBusy = true
                                    var r = withContext(Dispatchers.IO) {
                                        LiveryClient.decideSubmission(target.id, decision, decideReason.trim(), pKind, pDays, forceMerge = false)
                                    }
                                    if (r is LiveryClient.Result.Err && r.code == 409) {
                                        // Canonical pack created while reviewing; auto confirm merge on moderator approval.
                                        r = withContext(Dispatchers.IO) {
                                            LiveryClient.decideSubmission(target.id, decision, decideReason.trim(), pKind, pDays, forceMerge = true)
                                        }
                                    }
                                    when (r) {
                                        is LiveryClient.Result.Ok -> {
                                            trialBusy = false
                                            val tip = if (decision == "approve") {
                                                "审核通过，正在后台缓存节点"
                                            } else {
                                                "裁决完成，试用槽已自动清理"
                                            }
                                            Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
                                            if (LiveryStore.readActiveTrialSummary()?.first == target.id) {
                                                LiveryStore.clearTrialOverride()
                                            }
                                            LiveryStore.removeCachedModSubmission(target.id)
                                            LiveryStore.notifyRemoteMutated()
                                            navigator.setResult(RESULT_KEY_MOD_CHANGED, true)
                                        }
                                        is LiveryClient.Result.Err -> {
                                            trialBusy = false
                                            Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                        }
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

@Composable
private fun ActiveTrialBannerCard(
    subId: String,
    trialTitle: String,
    modifier: Modifier = Modifier,
    onClearTrial: () -> Unit,
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "临时试用槽已激活：$trialTitle",
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = colorScheme.primary,
            )
            Text(
                text = "请打开 Ala Mobile 进车库/赛道查看实车贴合与材质效果；个人日用涂装未被覆盖。试用编号：$subId",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
            TextButton(
                text = "退出试用并清理试用槽",
                modifier = Modifier.fillMaxWidth(),
                onClick = onClearTrial,
            )
        }
    }
}

@Composable
private fun resolveModClaimPill(status: String, claimedByMe: Boolean): Triple<String, Color, Color> = when {
    claimedByMe -> Triple(
        "我已认领",
        colorScheme.primary.copy(alpha = 0.16f),
        colorScheme.primary,
    )
    status == "claimed" -> Triple(
        "其他审核已认领",
        Color(0xFFD97706).copy(alpha = 0.16f),
        Color(0xFFD97706),
    )
    else -> Triple(
        "待认领",
        colorScheme.error.copy(alpha = 0.16f),
        colorScheme.error,
    )
}

private fun otherModClaimedLabel(claimedUsername: String): String =
    claimedUsername.trim().takeIf { it.isNotEmpty() }?.let { "已被 $it 认领" } ?: "其他审核已认领"

@Composable
private fun resolveModHistorySubPill(status: String): Triple<String, Color, Color> = when (status) {
    "approved" -> Triple("已通过", Color(0xFF1B8A4E).copy(alpha = 0.14f), Color(0xFF1B8A4E))
    "rejected_editable" -> Triple("已打回", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
    "deleted_violation" -> Triple("违规删除", colorScheme.error.copy(alpha = 0.16f), colorScheme.error)
    "mod_removed" -> Triple("已撤回下架", colorScheme.onSurfaceVariantSummary.copy(alpha = 0.16f), colorScheme.onSurfaceVariantSummary)
    else -> Triple(status, colorScheme.onSurfaceVariantSummary.copy(alpha = 0.16f), colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun resolveModHistoryFeedbackPill(status: String): Triple<String, Color, Color> = when (status) {
    "resolved" -> Triple("已修复", Color(0xFF1B8A4E).copy(alpha = 0.14f), Color(0xFF1B8A4E))
    "sponsor_approved" -> Triple("已核实提额", Color(0xFF1B8A4E).copy(alpha = 0.14f), Color(0xFF1B8A4E))
    "sponsor_unverified" -> Triple("暂无法验证", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
    "rejected" -> Triple("已驳回", colorScheme.onSurfaceVariantSummary.copy(alpha = 0.16f), colorScheme.onSurfaceVariantSummary)
    "invalid_punished" -> Triple("恶意反馈已处罚", colorScheme.error.copy(alpha = 0.16f), colorScheme.error)
    "forwarded_to_author" -> Triple("已转作者", Color(0xFF1E88E5).copy(alpha = 0.14f), Color(0xFF1E88E5))
    "author_punished" -> Triple("已处罚作者", colorScheme.error.copy(alpha = 0.16f), colorScheme.error)
    else -> Triple(status, colorScheme.onSurfaceVariantSummary.copy(alpha = 0.16f), colorScheme.onSurfaceVariantSummary)
}

private fun formatModPenaltySummary(penaltyKind: String, penaltyDays: Int): String = when (penaltyKind) {
    "cooldown" -> if (penaltyDays > 0) "上传冷却 $penaltyDays 天" else "上传冷却"
    "livery_ban" -> "永久封禁涂装权限"
    "paddock_ban" -> "永久封禁围场账号"
    "feedback_cooldown" -> if (penaltyDays > 0) "反馈冷却 $penaltyDays 天" else "反馈冷却"
    "feedback_ban" -> "永久封禁反馈权限"
    else -> ""
}