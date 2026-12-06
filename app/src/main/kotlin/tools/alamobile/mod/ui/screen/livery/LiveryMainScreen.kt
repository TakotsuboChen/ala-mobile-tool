package tools.alamobile.mod.ui.screen.livery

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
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
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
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

private val SORT_LABELS = listOf("相关性", "更新时间", "下载量")
private val SORT_VALUES = listOf("relevance", "updated", "downloads")

private val TYPE_LABELS = listOf("全部", "套装", "车贴", "头盔", "赛车服")
private val TYPE_VALUES = listOf("all", "pack", "livery", "helmet", "suit")

private val ERA_LABELS = listOf("全部", "主动空力车型", "地面效应车型")
private val ERA_VALUES = listOf("all", "1", "0")

private val REAL_PILL_COLOR = Color(0xFF1E88E5).copy(alpha = 0.92f)
private val FICTIONAL_PILL_COLOR = Color(0xFFEC4899).copy(alpha = 0.92f)
private val ORIGINAL_PILL_COLOR = Color(0xFF1B8A4E).copy(alpha = 0.92f)
private val DOWNLOAD_BADGE_BG = Color.Black.copy(alpha = 0.56f)
private val DOWNLOAD_BADGE_SHAPE = RoundedCornerShape(8.dp)
private val CARD_TABULAR_STYLE = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun LiveryMainScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { LiveryBottomTab.entries.size })
    val selectedTab by remember { derivedStateOf { pagerState.currentPage } }

    // Permissions & catalog state.
    var permissions by remember { mutableStateOf(LiveryPermissions()) }
    var activeTrialTitle by remember { mutableStateOf<String?>(null) }
    val badges by LiveryStore.badges.collectAsStateWithLifecycle()
    val quota by LiveryStore.quota.collectAsStateWithLifecycle()
    val quotaFlowState = rememberLiveryQuotaFlowState()

    // Guide dialog (scroll-gated every time, matching PaddockGuideDialog).
    var guideMounted by remember { mutableStateOf(false) }
    var guideShow by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!LiveryStore.hasAcceptedGuide(context)) {
            guideMounted = true
            guideShow = true
        }
        launch {
            delay(180)
            withContext(Dispatchers.IO) { LiveryStore.refreshDownloadBadgeFromLocal(context) }
            withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(context) }
            withContext(Dispatchers.IO) { LiveryStore.refreshDownloadBadgeFromLocal(context) }
        }
        launch {
            activeTrialTitle = withContext(Dispatchers.IO) { LiveryStore.readActiveTrialSummary()?.second }
        }
        launch {
            when (val r = withContext(Dispatchers.IO) { LiveryClient.fetchCatalog(context) }) {
                is LiveryClient.Result.Ok -> {
                    permissions = r.data.permissions
                    withContext(Dispatchers.IO) {
                        LiveryStore.reconcileTrialOverride(
                            isModerator = r.data.permissions.isModerator,
                            activeClaimedSubId = r.data.permissions.activeClaimedSubmissionId,
                            activeClaimExpiresAtMs = r.data.permissions.activeClaimExpiresAtMs,
                        )
                        activeTrialTitle = LiveryStore.readActiveTrialSummary()?.second
                        LiveryStore.updateUploadBadge(context, permissions = r.data.permissions)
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
                        LiveryStore.updateUploadBadge(context, submissions = subRes.data)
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
                        LiveryStore.updateFeedbackBadge(context, fbRes.data.sentItems, fbRes.data.receivedItems)
                    }
                }
                is LiveryClient.Result.Err -> Unit
            }
        }
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "涂装",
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
            BlurredBar(backdrop) {
                NavigationBar(color = barColor) {
                    LiveryBottomTab.entries.forEachIndexed { idx, tab ->
                        val badgeCount = if (tab == LiveryBottomTab.MINE) badges.totalMine else 0
                        NavigationBarItem(
                            modifier = Modifier.weight(1f),
                            icon = tab.icon,
                            label = tab.label,
                            selected = selectedTab == idx,
                            badge = if (badgeCount > 0) {
                                { LiveryNumericBadge(count = badgeCount) }
                            } else {
                                null
                            },
                            onClick = { scope.launch { pagerState.animateScrollToPage(idx) } },
                        )
                    }
                }
            }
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
                        innerPadding = innerPadding,
                        scrollBehavior = scrollBehavior,
                        onOpenDetail = { packId -> navigator.push(Route.LiveryDetail(packId)) },
                    )
                    else -> LiveryMineTab(
                        innerPadding = innerPadding,
                        scrollBehavior = scrollBehavior,
                        permissions = permissions,
                        quota = quota,
                        localDownloadCount = badges.downloadedCount,
                        downloadUpdateCount = badges.downloadUpdates,
                        uploadAlertCount = badges.uploadAlerts,
                        feedbackAlertCount = badges.feedbackAlerts,
                        modPendingCount = badges.modPending,
                        activeTrialTitle = activeTrialTitle,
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
    innerPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onOpenDetail: (String) -> Unit,
) {
    var searchInput by remember { mutableStateOf("") }
    var committedQuery by remember { mutableStateOf("") }
    // sortIdx: 0=相关性(搜索默认), 1=更新时间, 2=下载量(市场默认)
    var sortIdx by remember { mutableIntStateOf(2) }
    var typeIdx by remember { mutableIntStateOf(0) }
    var eraIdx by remember { mutableIntStateOf(0) }
    var userPinnedSort by remember { mutableStateOf(false) }

    val initialWarm = remember { LiveryClient.peekInMemoryHomeMarket() }
    var items by remember { mutableStateOf(initialWarm?.items ?: emptyList()) }
    var total by remember { mutableIntStateOf(initialWarm?.total ?: 0) }
    var loading by remember { mutableStateOf(items.isEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Filter dialog two-variable state + draft state matching DriverScreen.
    var filterMounted by remember { mutableStateOf(false) }
    var filterShow by remember { mutableStateOf(false) }
    var draftSort by remember { mutableIntStateOf(sortIdx) }
    var draftType by remember { mutableIntStateOf(typeIdx) }
    var draftEra by remember { mutableIntStateOf(eraIdx) }

    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    // Debounce search text cleanly and auto-switch sort between 相关性 (query) and 下载量 (browse).
    LaunchedEffect(searchInput) {
        delay(320)
        val trimmed = searchInput.trim()
        if (trimmed != committedQuery) {
            committedQuery = trimmed
            if (!userPinnedSort) {
                sortIdx = if (trimmed.isNotEmpty()) 0 else 2
            }
        }
    }

    suspend fun loadInitial(showSpinner: Boolean = true, forceRefresh: Boolean = false) {
        if (showSpinner && items.isEmpty()) loading = true
        errorMsg = null
        val res = withContext(Dispatchers.IO) {
            LiveryClient.fetchMarket(
                query = committedQuery,
                sort = SORT_VALUES[sortIdx],
                type = TYPE_VALUES[typeIdx],
                era = ERA_VALUES[eraIdx],
                offset = 0,
                limit = 20,
                forceRefresh = forceRefresh,
                context = context,
            )
        }
        loading = false
        when (res) {
            is LiveryClient.Result.Ok -> {
                items = res.data.items
                total = res.data.total
            }
            is LiveryClient.Result.Err -> errorMsg = res.message
        }
    }

    LaunchedEffect(committedQuery, sortIdx, typeIdx, eraIdx) {
        if (items.isEmpty() && committedQuery.isBlank() && sortIdx == 2 && typeIdx == 0 && eraIdx == 0) {
            val cached = withContext(Dispatchers.IO) {
                LiveryClient.peekPersistentHomeMarket(context)?.also { page ->
                    if (page.items.isNotEmpty()) {
                        LiveryClient.prefetchPreviewUrls(context, page.items.map { it.coverUrl })
                    }
                }
            }
            if (cached != null && cached.items.isNotEmpty()) {
                items = cached.items
                total = cached.total
                loading = false
            }
        }
        gridState.requestScrollToItem(0)
        loadInitial(showSpinner = items.isEmpty())
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            !loading && !loadingMore && items.size < total && lastVisible >= items.size - 4
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (!shouldLoadMore) return@LaunchedEffect
        loadingMore = true
        try {
            val res = withContext(Dispatchers.IO) {
                LiveryClient.fetchMarket(
                    query = committedQuery,
                    sort = SORT_VALUES[sortIdx],
                    type = TYPE_VALUES[typeIdx],
                    era = ERA_VALUES[eraIdx],
                    offset = items.size,
                    limit = 20,
                    context = context,
                )
            }
            if (res is LiveryClient.Result.Ok) {
                val existingIds = items.asSequence().map { it.id }.toHashSet()
                items = items + res.data.items.filter { it.id !in existingIds }
                total = res.data.total
            }
        } finally {
            loadingMore = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = innerPadding.calculateTopPadding()),
    ) {
        // 第 1 行：搜索框 + 右侧筛选按钮（钉在 PullToRefresh 之外）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextField(
                value = searchInput,
                onValueChange = { searchInput = it },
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
                    if (searchInput.isNotEmpty()) {
                        IconButton(onClick = { searchInput = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        val trimmed = searchInput.trim()
                        if (trimmed != committedQuery) {
                            committedQuery = trimmed
                            if (!userPinnedSort) {
                                sortIdx = if (trimmed.isNotEmpty()) 0 else 2
                            }
                        }
                    },
                ),
            )
            IconButton(
                onClick = {
                    draftSort = sortIdx
                    draftType = typeIdx
                    draftEra = eraIdx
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

        // 双列涂装市场展示（支持下拉刷新 + 空态/错误页同样支持下拉刷新）
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val emptyMinHeight = (maxHeight - 16.dp).coerceAtLeast(220.dp)
            PullToRefresh(
                modifier = Modifier.fillMaxSize(),
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    scope.launch {
                        try {
                            loadInitial(showSpinner = false, forceRefresh = true)
                        } finally {
                            isRefreshing = false
                        }
                    }
                },
                refreshTexts = LIVERY_REFRESH_TEXTS,
                topAppBarScrollBehavior = scrollBehavior,
            ) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 4.dp,
                        bottom = innerPadding.calculateBottomPadding() + 16.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    overscrollEffect = null,
                ) {
                    if (loading && items.isEmpty()) {
                        item(key = "loading", span = { GridItemSpan(2) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(emptyMinHeight),
                                contentAlignment = Alignment.Center,
                            ) {
                                InfiniteProgressIndicator()
                            }
                        }
                    } else if (errorMsg != null && items.isEmpty()) {
                        item(key = "error", span = { GridItemSpan(2) }) {
                            LiveryEmptyState(
                                message = errorMsg ?: "加载失败",
                                color = colorScheme.error,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(emptyMinHeight),
                            )
                        }
                    } else if (items.isEmpty()) {
                        item(key = "empty", span = { GridItemSpan(2) }) {
                            LiveryEmptyState(
                                message = "暂无匹配的涂装",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(emptyMinHeight),
                            )
                        }
                    } else {
                        items(items, key = { it.id }) { pack ->
                            MarketPackCard(pack = pack, onClick = { onOpenDetail(pack.id) })
                        }
                        if (loadingMore) {
                            item(span = { GridItemSpan(2) }) {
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
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OverlaySpinnerPreference(
                            items = remember { SORT_LABELS.map { DropdownItem(text = it) } },
                            selectedIndex = draftSort,
                            title = "排序方式",
                            onSelectedIndexChange = { draftSort = it },
                            renderInRootScaffold = false,
                        )
                        OverlaySpinnerPreference(
                            items = remember { TYPE_LABELS.map { DropdownItem(text = it) } },
                            selectedIndex = draftType,
                            title = "涂装类型",
                            onSelectedIndexChange = { draftType = it },
                            renderInRootScaffold = false,
                        )
                        OverlaySpinnerPreference(
                            items = remember { ERA_LABELS.map { DropdownItem(text = it) } },
                            selectedIndex = draftEra,
                            title = "车型时代",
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
                                if (draftSort != sortIdx) {
                                    val isResetToAuto = (committedQuery.isBlank() && draftSort == 2) ||
                                        (committedQuery.isNotBlank() && draftSort == 0)
                                    userPinnedSort = !isResetToAuto
                                }
                                sortIdx = draftSort
                                typeIdx = draftType
                                eraIdx = draftEra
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
    onQuotaClick: () -> Unit,
    onOpenEdit: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenUpload: () -> Unit,
    onOpenMyFeedbacks: () -> Unit,
    onOpenModeration: () -> Unit,
    onOpenGuide: () -> Unit,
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
