package tools.alamobile.mod.ui.screen.livery

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryPermissions
import tools.alamobile.mod.livery.LiveryQuotaInfo
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.MarketPackSummary
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.GlassBackIconButton
import tools.alamobile.mod.ui.util.StandardGlassBottomBar
import tools.alamobile.mod.ui.util.isContainerLandscape
import tools.alamobile.mod.ui.util.isTabletContainer
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private enum class LiveryBottomTab(val label: String, val icon: ImageVector) {
    MARKET("市场", Icons.Rounded.Storefront),
    MINE("我的", Icons.Rounded.Person),
}

private val SORT_LABELS_BROWSE = listOf("推荐", "下载量", "更新时间")
private val SORT_VALUES_BROWSE = listOf("recommended", "downloads", "updated")

private val SORT_LABELS_SEARCH = listOf("相关性", "下载量", "更新时间")
private val SORT_VALUES_SEARCH = listOf("relevance", "downloads", "updated")

private val TYPE_LABELS = listOf("全部", "现实涂装", "虚构涂装")
private val TYPE_VALUES = listOf("all", "real", "fictional")

private val YEAR_VALUES = listOf("all") + (2026 downTo 1950).map { it.toString() }
private val YEAR_LABELS = listOf("全部") + (2026 downTo 1950).map { it.toString() }

private val ERA_LABELS = listOf("全部", "主动空力", "地面效应")
private val ERA_VALUES = listOf("all", "1", "0")

private val REAL_PILL_COLOR = Color(0xFF1E88E5).copy(alpha = 0.92f)
private val FICTIONAL_PILL_COLOR = Color(0xFFEC4899).copy(alpha = 0.92f)
private val ORIGINAL_PILL_COLOR = Color(0xFF1B8A4E).copy(alpha = 0.92f)
private val DOWNLOAD_BADGE_BG = Color.Black.copy(alpha = 0.56f)
private val DOWNLOAD_BADGE_SHAPE = RoundedCornerShape(8.dp)
private val CARD_TABULAR_STYLE = TextStyle(fontFeatureSettings = "tnum")

/**
 * 涂装主页及市场页 ViewModel（绑定 `Route.Livery` 导航条目生命周期）。
 * 防止点击涂装卡片跳入详情再返回时：
 * - 无条件执行 `gridState.requestScrollToItem(0)` 强制回顶；
 * - 局部 `remember` 被销毁导致搜索词、筛选条件、已翻页结果、审核入口与试用槽横幅闪烁/丢失。
 */
internal class LiveryMainViewModel : ViewModel() {
    var permissions by mutableStateOf(LiveryStore.currentPermissions())
    var activeTrialTitle by mutableStateOf<String?>(null)
    var mainBootstrapped by mutableStateOf(false)
    var lastBootRemoteEpoch by mutableLongStateOf(LiveryStore.remoteMutatedEpoch.value)

    private val initialWarm = LiveryClient.peekInMemoryHomeMarket()
    var searchInput by mutableStateOf("")
    var committedQuery by mutableStateOf("")
    // sortIdx: 无搜索=0推荐/1下载量/2更新时间；有搜索=0相关性/1下载量/2更新时间
    var sortIdx by mutableIntStateOf(0)
    var typeIdx by mutableIntStateOf(0)
    var yearIdx by mutableIntStateOf(0)
    var eraIdx by mutableIntStateOf(0)

    var items by mutableStateOf(initialWarm?.items ?: emptyList())
    var total by mutableIntStateOf(initialWarm?.total ?: 0)
    var loading by mutableStateOf(items.isEmpty())
    var everLoaded by mutableStateOf(false)
    var isRefreshing by mutableStateOf(false)
    var mineRefreshing by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)
    var loadedFilterSig by mutableStateOf<String?>(null)
    var scrollResetSeq by mutableIntStateOf(0)
    var marketEpoch by mutableIntStateOf(0)
    var lastMarketRemoteEpoch by mutableLongStateOf(LiveryStore.remoteMutatedEpoch.value)

    private var bootstrapJob: Job? = null
    private var firstPageJob: Job? = null
    private var loadMoreJob: Job? = null

    fun syncTrialBannerOnly() {
        viewModelScope.launch {
            activeTrialTitle = withContext(Dispatchers.IO) { LiveryStore.readActiveTrialSummary()?.second }
        }
    }

    fun bootstrap(context: Context, checkDownloadUpdates: Boolean) {
        val appContext = context.applicationContext
        lastBootRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        mainBootstrapped = true
        bootstrapJob?.cancel()
        bootstrapJob = viewModelScope.launch {
            if (checkDownloadUpdates) {
                launch {
                    delay(180)
                    withContext(Dispatchers.IO) { LiveryStore.reconcileMissingBlobs(appContext) }
                    withContext(Dispatchers.IO) { LiveryStore.refreshDownloadBadgeFromLocal(appContext) }
                    withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(appContext) }
                    withContext(Dispatchers.IO) { LiveryStore.refreshDownloadBadgeFromLocal(appContext) }
                }
            }
            launch {
                activeTrialTitle = withContext(Dispatchers.IO) { LiveryStore.readActiveTrialSummary()?.second }
            }
            launch {
                when (val r = withContext(Dispatchers.IO) { LiveryClient.fetchCatalog(appContext) }) {
                    is LiveryClient.Result.Ok -> {
                        permissions = r.data.permissions
                        withContext(Dispatchers.IO) {
                            LiveryStore.reconcileTrialOverride(
                                isModerator = r.data.permissions.isModerator,
                                activeClaimedSubId = r.data.permissions.activeClaimedSubmissionId,
                                activeClaimExpiresAtMs = r.data.permissions.activeClaimExpiresAtMs,
                            )
                            activeTrialTitle = LiveryStore.readActiveTrialSummary()?.second
                            LiveryStore.updateUploadBadge(appContext, permissions = r.data.permissions)
                        }
                        if (r.data.permissions.isModerator) {
                            LiveryStore.updateModPendingFromCatalog(
                                subsCount = r.data.permissions.modPendingSubmissions,
                                feedbacksCount = r.data.permissions.modPendingFeedbacks,
                                totalCount = r.data.permissions.modPendingCount,
                            )
                            launch {
                                when (val qRes = withContext(Dispatchers.IO) { LiveryClient.fetchModQueue() }) {
                                    is LiveryClient.Result.Ok -> {
                                        LiveryStore.cacheModQueue(qRes.data)
                                        LiveryStore.updateModPendingFromQueue(qRes.data)
                                    }
                                    is LiveryClient.Result.Err -> Unit
                                }
                            }
                            launch {
                                when (val fbModRes = withContext(Dispatchers.IO) { LiveryClient.fetchModFeedbacks("pending") }) {
                                    is LiveryClient.Result.Ok -> LiveryStore.updateModPendingFeedbacksFromQueue(fbModRes.data)
                                    is LiveryClient.Result.Err -> Unit
                                }
                            }
                        } else {
                            LiveryStore.updateModPendingFromCatalog(0, 0, 0)
                        }
                    }
                    is LiveryClient.Result.Err -> Unit
                }
            }
            launch {
                delay(220)
                when (val subRes = withContext(Dispatchers.IO) { LiveryClient.fetchMySubmissions() }) {
                    is LiveryClient.Result.Ok -> {
                        withContext(Dispatchers.IO) {
                            LiveryStore.updateUploadBadge(appContext, submissions = subRes.data)
                        }
                    }
                    is LiveryClient.Result.Err -> Unit
                }
            }
            launch {
                delay(260)
                when (val fbRes = withContext(Dispatchers.IO) { LiveryClient.fetchMyFeedbacks() }) {
                    is LiveryClient.Result.Ok -> {
                        withContext(Dispatchers.IO) {
                            LiveryStore.updateFeedbackBadge(appContext, fbRes.data.sentItems, fbRes.data.receivedItems)
                        }
                    }
                    is LiveryClient.Result.Err -> Unit
                }
            }
        }
    }

    fun loadInitial(context: Context, showSpinner: Boolean = true, forceRefresh: Boolean = false) {
        val appContext = context.applicationContext
        val epoch = ++marketEpoch
        firstPageJob?.cancel()
        loadMoreJob?.cancel()
        loadingMore = false
        lastMarketRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        if (showSpinner && items.isEmpty()) loading = true
        errorMsg = null

        val querySnap = committedQuery
        val sortSnap = (if (querySnap.isNotBlank()) SORT_VALUES_SEARCH else SORT_VALUES_BROWSE)[sortIdx.coerceIn(0, 2)]
        val typeSnap = TYPE_VALUES[typeIdx.coerceIn(0, TYPE_VALUES.lastIndex)]
        val yearSnap = if (typeSnap != "fictional") YEAR_VALUES[yearIdx.coerceIn(0, YEAR_VALUES.lastIndex)] else "all"
        val eraSnap = ERA_VALUES[eraIdx.coerceIn(0, ERA_VALUES.lastIndex)]

        firstPageJob = viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    LiveryClient.fetchMarket(
                        query = querySnap,
                        sort = sortSnap,
                        type = typeSnap,
                        era = eraSnap,
                        year = yearSnap,
                        offset = 0,
                        limit = 20,
                        forceRefresh = forceRefresh,
                        context = appContext,
                    )
                }
                if (epoch != marketEpoch) return@launch
                everLoaded = true
                when (res) {
                    is LiveryClient.Result.Ok -> {
                        items = res.data.items
                        total = res.data.total
                    }
                    is LiveryClient.Result.Err -> errorMsg = res.message
                }
            } finally {
                if (epoch == marketEpoch) {
                    loading = false
                    isRefreshing = false
                }
            }
        }
    }

    fun refresh(context: Context) {
        isRefreshing = true
        loadInitial(context = context, showSpinner = false, forceRefresh = true)
    }

    fun refreshMine(context: Context) {
        if (mineRefreshing) return
        val appContext = context.applicationContext
        mineRefreshing = true
        viewModelScope.launch {
            try {
                coroutineScope {
                    launch {
                        withContext(Dispatchers.IO) { LiveryClient.fetchQuota() }
                    }
                    launch {
                        withContext(Dispatchers.IO) { LiveryStore.reconcileMissingBlobs(appContext) }
                        withContext(Dispatchers.IO) { LiveryStore.refreshDownloadBadgeFromLocal(appContext) }
                        withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(appContext) }
                        withContext(Dispatchers.IO) { LiveryStore.refreshDownloadBadgeFromLocal(appContext) }
                    }
                    launch {
                        activeTrialTitle = withContext(Dispatchers.IO) { LiveryStore.readActiveTrialSummary()?.second }
                    }
                    launch {
                        when (val r = withContext(Dispatchers.IO) { LiveryClient.fetchCatalog(appContext) }) {
                            is LiveryClient.Result.Ok -> {
                                permissions = r.data.permissions
                                withContext(Dispatchers.IO) {
                                    LiveryStore.reconcileTrialOverride(
                                        isModerator = r.data.permissions.isModerator,
                                        activeClaimedSubId = r.data.permissions.activeClaimedSubmissionId,
                                        activeClaimExpiresAtMs = r.data.permissions.activeClaimExpiresAtMs,
                                    )
                                    activeTrialTitle = LiveryStore.readActiveTrialSummary()?.second
                                    LiveryStore.updateUploadBadge(appContext, permissions = r.data.permissions)
                                }
                                if (r.data.permissions.isModerator) {
                                    LiveryStore.updateModPendingFromCatalog(
                                        subsCount = r.data.permissions.modPendingSubmissions,
                                        feedbacksCount = r.data.permissions.modPendingFeedbacks,
                                        totalCount = r.data.permissions.modPendingCount,
                                    )
                                    launch {
                                        when (val qRes = withContext(Dispatchers.IO) { LiveryClient.fetchModQueue(forceRefresh = true) }) {
                                            is LiveryClient.Result.Ok -> {
                                                LiveryStore.cacheModQueue(qRes.data)
                                                LiveryStore.updateModPendingFromQueue(qRes.data)
                                            }
                                            is LiveryClient.Result.Err -> Unit
                                        }
                                    }
                                    launch {
                                        when (val fbModRes = withContext(Dispatchers.IO) { LiveryClient.fetchModFeedbacks("pending") }) {
                                            is LiveryClient.Result.Ok -> LiveryStore.updateModPendingFeedbacksFromQueue(fbModRes.data)
                                            is LiveryClient.Result.Err -> Unit
                                        }
                                    }
                                } else {
                                    LiveryStore.updateModPendingFromCatalog(0, 0, 0)
                                }
                            }
                            is LiveryClient.Result.Err -> Unit
                        }
                    }
                    launch {
                        when (val subRes = withContext(Dispatchers.IO) { LiveryClient.fetchMySubmissions() }) {
                            is LiveryClient.Result.Ok -> {
                                withContext(Dispatchers.IO) {
                                    LiveryStore.updateUploadBadge(appContext, submissions = subRes.data)
                                }
                            }
                            is LiveryClient.Result.Err -> Unit
                        }
                    }
                    launch {
                        when (val fbRes = withContext(Dispatchers.IO) { LiveryClient.fetchMyFeedbacks() }) {
                            is LiveryClient.Result.Ok -> {
                                withContext(Dispatchers.IO) {
                                    LiveryStore.updateFeedbackBadge(appContext, fbRes.data.sentItems, fbRes.data.receivedItems)
                                }
                            }
                            is LiveryClient.Result.Err -> Unit
                        }
                    }
                }
            } finally {
                mineRefreshing = false
            }
        }
    }

    fun loadMore(context: Context) {
        if (!everLoaded || loading || loadingMore || items.size >= total) return
        val appContext = context.applicationContext
        val epoch = marketEpoch
        val offset = items.size
        val querySnap = committedQuery
        val sortSnap = (if (querySnap.isNotBlank()) SORT_VALUES_SEARCH else SORT_VALUES_BROWSE)[sortIdx.coerceIn(0, 2)]
        val typeSnap = TYPE_VALUES[typeIdx.coerceIn(0, TYPE_VALUES.lastIndex)]
        val yearSnap = if (typeSnap != "fictional") YEAR_VALUES[yearIdx.coerceIn(0, YEAR_VALUES.lastIndex)] else "all"
        val eraSnap = ERA_VALUES[eraIdx.coerceIn(0, ERA_VALUES.lastIndex)]

        loadingMore = true
        loadMoreJob = viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    LiveryClient.fetchMarket(
                        query = querySnap,
                        sort = sortSnap,
                        type = typeSnap,
                        era = eraSnap,
                        year = yearSnap,
                        offset = offset,
                        limit = 20,
                        context = appContext,
                    )
                }
                if (epoch != marketEpoch) return@launch
                if (res is LiveryClient.Result.Ok) {
                    val existingIds = items.asSequence().map { it.id }.toHashSet()
                    items = items + res.data.items.filter { it.id !in existingIds }
                    total = res.data.total
                }
            } finally {
                if (epoch == marketEpoch) loadingMore = false
            }
        }
    }
}

@Composable
fun LiveryMainScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    val vm: LiveryMainViewModel = viewModel { LiveryMainViewModel() }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { LiveryBottomTab.entries.size })
    val selectedTab by remember { derivedStateOf { pagerState.currentPage } }

    // Permissions & catalog state.
    val badges by LiveryStore.badges.collectAsStateWithLifecycle()
    val quota by LiveryStore.quota.collectAsStateWithLifecycle()
    val quotaFlowState = rememberLiveryQuotaFlowState()

    // Guide dialog (scroll-gated every time, matching PaddockGuideDialog).
    var guideMounted by remember { mutableStateOf(false) }
    var guideShow by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val curRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        if (!vm.mainBootstrapped) {
            if (!LiveryStore.hasAcceptedGuide(context)) {
                guideMounted = true
                guideShow = true
            }
            vm.bootstrap(context, checkDownloadUpdates = true)
        } else {
            vm.syncTrialBannerOnly()
            if (curRemoteEpoch != vm.lastBootRemoteEpoch) {
                vm.bootstrap(context, checkDownloadUpdates = false)
            }
        }
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "涂装",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { navigator.pop() })
                },
            )
        },
        bottomBar = {
            val navItems = remember(badges.totalMine) {
                LiveryBottomTab.entries.map { tab ->
                    val badgeCount = if (tab == LiveryBottomTab.MINE) badges.totalMine else 0
                    GlassNavigationItem(
                        icon = tab.icon,
                        label = tab.label,
                        badge = if (badgeCount > 0) {
                            { LiveryNumericBadge(count = badgeCount) }
                        } else {
                            null
                        },
                    )
                }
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
                when (page) {
                    0 -> LiveryMarketTab(
                        vm = vm,
                        innerPadding = innerPadding,
                        scrollBehavior = scrollBehavior,
                        onOpenDetail = { packId -> navigator.push(Route.LiveryDetail(packId)) },
                    )
                    else -> LiveryMineTab(
                        innerPadding = innerPadding,
                        scrollBehavior = scrollBehavior,
                        permissions = vm.permissions,
                        quota = quota,
                        localDownloadCount = badges.downloadedCount,
                        downloadUpdateCount = badges.downloadUpdates,
                        uploadAlertCount = badges.uploadAlerts,
                        feedbackAlertCount = badges.feedbackAlerts,
                        modPendingCount = badges.modPending,
                        activeTrialTitle = vm.activeTrialTitle,
                        mineRefreshing = vm.mineRefreshing,
                        onRefreshMine = { vm.refreshMine(context) },
                        onQuotaClick = {
                            quotaFlowState.openQuotaInfo(quota)
                            scope.launch {
                                withContext(Dispatchers.IO) { LiveryClient.fetchQuota() }
                            }
                        },
                        onOpenEdit = { navigator.push(Route.LiveryEdit) },
                        onOpenDownloads = { navigator.push(Route.LiveryDownloads) },
                        onOpenUpload = { navigator.push(Route.LiveryUpload) },
                        onOpenMyFeedbacks = { navigator.push(Route.LiveryMyFeedbacks) },
                        onOpenModeration = { navigator.push(Route.LiveryModeration) },
                        onOpenGuide = {
                            guideMounted = true
                            guideShow = true
                        },
                    )
                }
            }
        }
    }

    if (guideMounted) {
        LiveryGuideDialog(
            show = guideShow,
            onAccept = {
                LiveryStore.markGuideAccepted(context)
                guideShow = false
            },
            onDismissFinished = { guideMounted = false },
        )
    }

    LiveryQuotaFlowHost(
        state = quotaFlowState,
        fallbackQuota = quota,
        onSubmittedSuccess = {
            scope.launch { withContext(Dispatchers.IO) { LiveryClient.fetchQuota() } }
        },
    )
}

@Composable
private fun LiveryMarketTab(
    vm: LiveryMainViewModel,
    innerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onOpenDetail: (String) -> Unit,
) {
    // Filter dialog two-variable state + draft state matching DriverScreen.
    var filterMounted by remember { mutableStateOf(false) }
    var filterShow by remember { mutableStateOf(false) }
    var draftSort by remember { mutableIntStateOf(vm.sortIdx) }
    var draftType by remember { mutableIntStateOf(vm.typeIdx) }
    var draftYear by remember { mutableIntStateOf(vm.yearIdx) }
    var draftEra by remember { mutableIntStateOf(vm.eraIdx) }

    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val isTablet = isTabletContainer()
    val isLandscape = isContainerLandscape()
    val gridColumns = if (isTablet) {
        if (isLandscape) 6 else 4
    } else {
        2
    }
    val prefetchTail = maxOf(4, gridColumns)

    // 仅在主动切换搜索/筛选条件时把网格滚回顶部；从详情返回时 handledScrollResetSeq == vm.scrollResetSeq，不回顶。
    var handledScrollResetSeq by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(vm.scrollResetSeq) {
        if (vm.scrollResetSeq == handledScrollResetSeq) return@LaunchedEffect
        handledScrollResetSeq = vm.scrollResetSeq
        gridState.requestScrollToItem(0)
    }

    // Debounce search text; switching between empty <-> non-empty resets sortIdx to 0 (推荐 / 相关性).
    LaunchedEffect(vm.searchInput) {
        if (vm.searchInput.trim() == vm.committedQuery) return@LaunchedEffect
        delay(320)
        val trimmed = vm.searchInput.trim()
        if (trimmed != vm.committedQuery) {
            val wasSearching = vm.committedQuery.isNotBlank()
            val nowSearching = trimmed.isNotBlank()
            vm.committedQuery = trimmed
            if (wasSearching != nowSearching) {
                vm.sortIdx = 0
            }
        }
    }

    val effectiveYearIdx = if (vm.typeIdx != 2) vm.yearIdx else 0
    val filterSig = "${vm.committedQuery}|${vm.sortIdx}|${vm.typeIdx}|$effectiveYearIdx|${vm.eraIdx}"
    LaunchedEffect(filterSig) {
        val curRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        val alreadyLoadedSameFilter = vm.everLoaded && vm.loadedFilterSig == filterSig
        if (alreadyLoadedSameFilter) {
            if (curRemoteEpoch != vm.lastMarketRemoteEpoch) {
                vm.loadInitial(context, showSpinner = false, forceRefresh = true)
            }
            return@LaunchedEffect
        }
        val isFilterChangeAfterInit = vm.loadedFilterSig != null && vm.loadedFilterSig != filterSig
        vm.loadedFilterSig = filterSig
        if (isFilterChangeAfterInit) {
            vm.scrollResetSeq++
        }
        if (vm.items.isEmpty() && vm.committedQuery.isBlank() && vm.sortIdx == 0 && vm.typeIdx == 0 && effectiveYearIdx == 0 && vm.eraIdx == 0) {
            val cached = withContext(Dispatchers.IO) {
                LiveryClient.peekPersistentHomeMarket(context)?.also { page ->
                    if (page.items.isNotEmpty()) {
                        LiveryClient.prefetchPreviewUrls(context, page.items.map { it.coverUrl }, maxItems = 10)
                    }
                }
            }
            if (cached != null && cached.items.isNotEmpty()) {
                vm.items = cached.items
                vm.total = cached.total
                vm.loading = false
            }
        }
        vm.loadInitial(context, showSpinner = vm.items.isEmpty())
    }

    val shouldLoadMore by remember(vm, prefetchTail) {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            vm.everLoaded && !vm.loading && !vm.loadingMore && vm.items.size < vm.total && lastVisible >= vm.items.size - prefetchTail
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (!shouldLoadMore) return@LaunchedEffect
        vm.loadMore(context)
    }

    // 网格铺满顶栏与底栏背后，使涂装卡片滑动时能穿透进入 GlassTopAppBar 渐进模糊与 GlassNavigationBar 模糊层。
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val emptyMinHeight = (maxHeight - innerPadding.calculateTopPadding() - innerPadding.calculateBottomPadding() - 80.dp)
            .coerceAtLeast(220.dp)
        PullToRefresh(
            modifier = Modifier.fillMaxSize(),
            isRefreshing = vm.isRefreshing,
            onRefresh = { vm.refresh(context) },
            refreshTexts = LIVERY_REFRESH_TEXTS,
            contentPadding = PaddingValues(top = innerPadding.calculateTopPadding()),
            topAppBarScrollBehavior = scrollBehavior,
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(gridColumns),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = innerPadding.calculateTopPadding() + 4.dp,
                    bottom = innerPadding.calculateBottomPadding() + 16.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                overscrollEffect = null,
            ) {
                // 第 1 行：搜索框 + 右侧筛选按钮（随网格滚动收进顶栏模糊背面，让涂装卡片直接透出顶栏）。
                item(key = "search_bar", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextField(
                            value = vm.searchInput,
                            onValueChange = { vm.searchInput = it },
                            modifier = Modifier.weight(1f),
                            label = "搜索涂装",
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    modifier = Modifier.padding(start = 12.dp, end = 6.dp).size(18.dp),
                                )
                            },
                            trailingIcon = {
                                if (vm.searchInput.isNotEmpty()) {
                                    IconButton(onClick = { vm.searchInput = "" }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val trimmed = vm.searchInput.trim()
                                    if (trimmed != vm.committedQuery) {
                                        val wasSearching = vm.committedQuery.isNotBlank()
                                        val nowSearching = trimmed.isNotBlank()
                                        vm.committedQuery = trimmed
                                        if (wasSearching != nowSearching) {
                                            vm.sortIdx = 0
                                        }
                                    }
                                },
                            ),
                        )
                        IconButton(
                            onClick = {
                                draftSort = vm.sortIdx
                                draftType = vm.typeIdx
                                draftYear = vm.yearIdx
                                draftEra = vm.eraIdx
                                filterMounted = true
                                filterShow = true
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colorScheme.surfaceContainer),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = "筛选条件",
                                tint = colorScheme.onSurface,
                            )
                        }
                    }
                }
                if (vm.loading && vm.items.isEmpty()) {
                    item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(emptyMinHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            InfiniteProgressIndicator()
                        }
                    }
                } else if (vm.errorMsg != null && vm.items.isEmpty()) {
                    item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                        LiveryEmptyState(
                            message = vm.errorMsg ?: "加载失败",
                            color = colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(emptyMinHeight),
                        )
                    }
                } else if (vm.items.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        LiveryEmptyState(
                            message = "暂无匹配的涂装",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(emptyMinHeight),
                        )
                    }
                } else {
                    items(vm.items, key = { it.id }) { pack ->
                        MarketPackCard(pack = pack, onClick = { onOpenDetail(pack.id) })
                    }
                    if (vm.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                InfiniteProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }

    if (filterMounted) {
        OverlayDialog(
            show = filterShow,
            title = "筛选条件",
            onDismissRequest = { filterShow = false },
            onDismissFinished = { filterMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = liveryDialogBodyMaxHeight())
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val ddMaxHeight = liveryDropdownMaxHeight()
                        val sortLabels = if (vm.committedQuery.isNotBlank()) SORT_LABELS_SEARCH else SORT_LABELS_BROWSE
                        OverlaySpinnerPreference(
                            items = remember(sortLabels) { sortLabels.map { DropdownItem(text = it) } },
                            selectedIndex = draftSort.coerceIn(0, sortLabels.lastIndex),
                            title = "排序方式",
                            maxHeight = ddMaxHeight,
                            onSelectedIndexChange = { draftSort = it },
                            renderInRootScaffold = false,
                        )
                        OverlaySpinnerPreference(
                            items = remember { TYPE_LABELS.map { DropdownItem(text = it) } },
                            selectedIndex = draftType,
                            title = "涂装类型",
                            maxHeight = ddMaxHeight,
                            onSelectedIndexChange = {
                                draftType = it
                                if (it == 2) draftYear = 0
                            },
                            renderInRootScaffold = false,
                        )
                        AnimatedVisibility(
                            visible = draftType != 2,
                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                        ) {
                            OverlaySpinnerPreference(
                                items = remember { YEAR_LABELS.map { DropdownItem(text = it) } },
                                selectedIndex = draftYear.coerceIn(0, YEAR_LABELS.lastIndex),
                                title = "赛季年份",
                                maxHeight = ddMaxHeight,
                                onSelectedIndexChange = { draftYear = it },
                                renderInRootScaffold = false,
                            )
                        }
                        OverlaySpinnerPreference(
                            items = remember { ERA_LABELS.map { DropdownItem(text = it) } },
                            selectedIndex = draftEra,
                            title = "车型时代",
                            maxHeight = ddMaxHeight,
                            onSelectedIndexChange = { draftEra = it },
                            renderInRootScaffold = false,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            onClick = { filterShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(20.dp))
                        TextButton(
                            text = "确认",
                            onClick = {
                                vm.sortIdx = draftSort
                                vm.typeIdx = draftType
                                vm.yearIdx = if (draftType != 2) draftYear else 0
                                vm.eraIdx = draftEra
                                filterShow = false
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun MarketPackCard(
    pack: MarketPackSummary,
    onClick: () -> Unit,
) {
    val isReal = pack.category == "real_regular" || pack.category == "real_special"
    val pillBg = if (isReal) REAL_PILL_COLOR else FICTIONAL_PILL_COLOR
    val pillLabel = if (isReal) "现实涂装" else "虚构涂装"
    val titleLineHeight = 20.sp
    val titleBoxMinHeight = with(LocalDensity.current) { (titleLineHeight * 2).toDp() } + 16.dp

    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        ) {
            LiveryPreviewImage(
                url = pack.coverUrl,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 14.dp,
                bottomCornerRadius = 0.dp,
                contentDescription = pack.title,
            )
            // 右上角：现实涂装 / 原创 + 虚构涂装 胶囊标签
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isReal && pack.isOriginal) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ORIGINAL_PILL_COLOR)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "原创",
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(pillBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = pillLabel,
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            // 左下角：下载图标 + 下载量
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(DOWNLOAD_BADGE_SHAPE)
                    .background(DOWNLOAD_BADGE_BG)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = pack.downloadCount.toString(),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    style = CARD_TABULAR_STYLE,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = titleBoxMinHeight)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = pack.title,
                modifier = Modifier.fillMaxWidth(),
                fontSize = 15.sp,
                lineHeight = titleLineHeight,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LiveryMineTab(
    innerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    permissions: LiveryPermissions,
    quota: LiveryQuotaInfo?,
    localDownloadCount: Int,
    downloadUpdateCount: Int,
    uploadAlertCount: Int,
    feedbackAlertCount: Int,
    modPendingCount: Int,
    activeTrialTitle: String?,
    mineRefreshing: Boolean,
    onRefreshMine: () -> Unit,
    onQuotaClick: () -> Unit,
    onOpenEdit: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenUpload: () -> Unit,
    onOpenMyFeedbacks: () -> Unit,
    onOpenModeration: () -> Unit,
    onOpenGuide: () -> Unit,
) {
    PullToRefresh(
        modifier = Modifier.fillMaxSize(),
        isRefreshing = mineRefreshing,
        onRefresh = onRefreshMine,
        contentPadding = innerPadding,
        refreshTexts = LIVERY_REFRESH_TEXTS,
        topAppBarScrollBehavior = scrollBehavior,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 12.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            overscrollEffect = null,
        ) {
        item(key = "quota_card") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onQuotaClick)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = colorScheme.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "本月下载流量",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp,
                                color = colorScheme.onSurface,
                            )
                            Text(
                                text = "提额说明",
                                color = colorScheme.primary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        val progress: Float? = when {
                            quota == null -> null
                            quota.unlimited -> 1f
                            else -> (quota.remainingBytes.toDouble() / quota.limitBytes.coerceAtLeast(1L).toDouble())
                                .toFloat()
                                .coerceIn(0f, 1f)
                        }
                        val barColors = if (quota != null && !quota.unlimited && quota.remainingBytes <= 0L) {
                            ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = colorScheme.error)
                        } else {
                            ProgressIndicatorDefaults.progressIndicatorColors()
                        }
                        LinearProgressIndicator(
                            progress = progress,
                            colors = barColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val amountText = when {
                            quota == null -> "加载中…"
                            quota.unlimited -> "无限制（审核员）"
                            else -> "${LiveryConstants.formatMb2(quota.remainingBytes)}/${LiveryConstants.formatMb2(quota.limitBytes)}"
                        }
                        Text(
                            text = amountText,
                            fontSize = 12.5.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            style = CARD_TABULAR_STYLE,
                        )
                    }
                }
            }
        }

        if (!activeTrialTitle.isNullOrBlank()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenModeration)
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Gavel, contentDescription = null, tint = colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text("临时试用槽生效中", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                activeTrialTitle,
                                fontSize = 12.sp,
                                color = colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("去裁决", color = colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        if (permissions.banStatus != "active" && permissions.banMessage.isNotBlank()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = permissions.banMessage,
                        color = colorScheme.error,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = "涂装编辑",
                    summary = "为各车队槽位装配涂装",
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp),
                            tint = colorScheme.onBackground,
                        )
                    },
                    onClick = onOpenEdit,
                )
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = "我的下载",
                    summary = if (localDownloadCount > 0) "已缓存 $localDownloadCount 套涂装" else "查看已下载涂装与版本同步更新",
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.Folder,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp),
                            tint = colorScheme.onBackground,
                        )
                    },
                    endActions = {
                        if (downloadUpdateCount > 0) {
                            LiveryNumericBadge(count = downloadUpdateCount)
                        }
                    },
                    onClick = onOpenDownloads,
                )
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = "上传涂装",
                    summary = "上传涂装、查看审核状态或重新编辑",
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp),
                            tint = colorScheme.onBackground,
                        )
                    },
                    endActions = {
                        if (uploadAlertCount > 0) {
                            LiveryNumericBadge(count = uploadAlertCount)
                        }
                    },
                    onClick = onOpenUpload,
                )
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = "反馈中心",
                    summary = "查看问题反馈进度",
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.Feedback,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp),
                            tint = colorScheme.onBackground,
                        )
                    },
                    endActions = {
                        if (feedbackAlertCount > 0) {
                            LiveryNumericBadge(count = feedbackAlertCount)
                        }
                    },
                    onClick = onOpenMyFeedbacks,
                )
            }
        }

        if (permissions.isModerator) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "涂装审核与反馈处理",
                        summary = "处理上传的涂装与反馈的问题",
                        startAction = {
                            Icon(
                                imageVector = Icons.Rounded.Gavel,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp),
                                tint = colorScheme.onBackground,
                            )
                        },
                        endActions = {
                            if (modPendingCount > 0) {
                                LiveryNumericBadge(count = modPendingCount)
                            }
                        },
                        onClick = onOpenModeration,
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = "免责声明与创作规范",
                    summary = "免费声明、严禁内容红线与质量归档标准",
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp),
                            tint = colorScheme.onBackground,
                        )
                    },
                    onClick = onOpenGuide,
                )
            }
        }
    }
    }
}
