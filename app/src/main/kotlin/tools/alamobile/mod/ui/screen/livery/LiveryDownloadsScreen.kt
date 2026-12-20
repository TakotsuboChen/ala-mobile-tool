package tools.alamobile.mod.ui.screen.livery

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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
import tools.alamobile.mod.livery.DownloadedPackRecord
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 我的下载页 ViewModel（绑定 `Route.LiveryDownloads` 导航条目生命周期）。
 * 防止点击条目进入涂装详情再返回时，因局部 `downloads` 重置为空列表而在首帧闪烁空态
 * 并把 `LazyListState` 滚动位置 clamp 回顶部。
 */
internal class LiveryDownloadsViewModel : ViewModel() {
    var downloads by mutableStateOf<List<DownloadedPackRecord>>(emptyList())
    /**
     * 冻结当前列表展示顺序，避免单个或批量更新完成后把卡片瞬时重排到底部，
     * 导致 Compose `LazyListState` 跟随 `firstVisibleItemKey` 闪现跳到列表下方。
     * 仅在首次加载或下拉刷新时按「待更新优先」重排。
     */
    var displayOrder by mutableStateOf<List<String>>(emptyList())
    var everLoaded by mutableStateOf(false)
    var lastDownloadsEpoch by mutableLongStateOf(LiveryStore.downloadsEpoch.value)

    suspend fun reloadLocal(context: Context, reorder: Boolean = false) {
        val loaded = withContext(Dispatchers.IO) { LiveryStore.loadDownloads(context) }
        downloads = loaded
        val presentIds = loaded.map { it.packId }.toSet()
        displayOrder = if (reorder || displayOrder.isEmpty()) {
            loaded
                .sortedWith(compareByDescending { it.remoteVersion > it.downloadedVersion })
                .map { it.packId }
        } else {
            val kept = displayOrder.filter { it in presentIds }
            val keptSet = kept.toSet()
            val added = loaded
                .filter { it.packId !in keptSet }
                .sortedWith(compareByDescending { it.remoteVersion > it.downloadedVersion })
                .map { it.packId }
            kept + added
        }
        everLoaded = true
        lastDownloadsEpoch = LiveryStore.downloadsEpoch.value
    }

    fun orderedDownloads(): List<DownloadedPackRecord> {
        if (displayOrder.isEmpty()) return downloads
        val byId = downloads.associateBy { it.packId }
        val ordered = displayOrder.mapNotNull { byId[it] }
        if (ordered.size == downloads.size) return ordered
        val seen = ordered.map { it.packId }.toHashSet()
        return ordered + downloads.filter { it.packId !in seen }
    }
}

@Composable
fun LiveryDownloadsScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    val vm: LiveryDownloadsViewModel = viewModel { LiveryDownloadsViewModel() }
    val listState = rememberLazyListState()
    var updatingPackId by remember { mutableStateOf<String?>(null) }
    var updateProgress by remember { mutableStateOf("") }
    var batchUpdating by remember { mutableStateOf(false) }
    var batchStatusText by remember { mutableStateOf("全部更新") }
    var isRefreshing by remember { mutableStateOf(false) }

    var deleteTarget by remember { mutableStateOf<DownloadedPackRecord?>(null) }
    var deleteMounted by remember { mutableStateOf(false) }
    var deleteShow by remember { mutableStateOf(false) }

    val quotaFlowState = rememberLiveryQuotaFlowState()
    val isAnyUpdating = updatingPackId != null || batchUpdating

    LaunchedEffect(Unit) {
        val curDlEpoch = LiveryStore.downloadsEpoch.value
        if (!vm.everLoaded) {
            vm.reloadLocal(context, reorder = true)
            withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(context) }
            vm.reloadLocal(context, reorder = true)
        } else if (curDlEpoch != vm.lastDownloadsEpoch) {
            vm.reloadLocal(context, reorder = false)
        }
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "我的下载",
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
        val orderedDownloads = remember(vm.downloads, vm.displayOrder) { vm.orderedDownloads() }
        val updatablePacks = remember(orderedDownloads) {
            orderedDownloads.filter { it.remoteVersion > it.downloadedVersion }
        }
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            PullToRefresh(
                modifier = Modifier.fillMaxSize(),
                isRefreshing = isRefreshing,
                onRefresh = {
                    if (isAnyUpdating) return@PullToRefresh
                    isRefreshing = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(context) }
                            vm.reloadLocal(context, reorder = true)
                        } finally {
                            isRefreshing = false
                        }
                    }
                },
                contentPadding = innerPadding,
                refreshTexts = LIVERY_REFRESH_TEXTS,
                topAppBarScrollBehavior = scrollBehavior,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical()
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        bottom = innerPadding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    overscrollEffect = null,
                ) {
                    if (!vm.everLoaded) {
                        // 等待首帧本地 JSON 读取完成，避免先渲染空态占位再切列表。
                    } else if (vm.downloads.isEmpty()) {
                        item(key = "empty") {
                            LiveryEmptyState(
                                message = "暂无已下载涂装，前往「市场」浏览下载吧",
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                    } else {
                        item(key = "update_all_bar") {
                            AnimatedVisibility(
                                visible = updatablePacks.isNotEmpty() || batchUpdating,
                                enter = expandVertically(
                                    expandFrom = Alignment.Top,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                ) + fadeIn(tween(200)),
                                exit = shrinkVertically(
                                    shrinkTowards = Alignment.Top,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                ) + fadeOut(tween(180)),
                            ) {
                                Box(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                                    TextButton(
                                        text = if (batchUpdating) batchStatusText else "全部更新",
                                        enabled = !isAnyUpdating && updatablePacks.isNotEmpty(),
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            val targets = updatablePacks.toList()
                                            if (targets.isEmpty() || isAnyUpdating) return@TextButton
                                            scope.launch {
                                                batchUpdating = true
                                                batchStatusText = "正在校验额度…"
                                                try {
                                                    val curQuota = LiveryStore.currentQuota()
                                                        ?: (withContext(Dispatchers.IO) { LiveryClient.fetchQuota() } as? LiveryClient.Result.Ok)?.data
                                                    if (curQuota != null && !curQuota.unlimited) {
                                                        var totalNeeded = 0L
                                                        for (tPack in targets) {
                                                            val detailRes = withContext(Dispatchers.IO) {
                                                                LiveryClient.fetchPackDetail(tPack.packId, context = context)
                                                            }
                                                            if (detailRes is LiveryClient.Result.Ok) {
                                                                totalNeeded += withContext(Dispatchers.IO) {
                                                                    LiveryClient.estimateMissingDownloadBytes(context, detailRes.data.items)
                                                                }
                                                            }
                                                        }
                                                        if (totalNeeded > 0L && totalNeeded > curQuota.remainingBytes) {
                                                            quotaFlowState.openInsufficient(totalNeeded, curQuota)
                                                            return@launch
                                                        }
                                                    }

                                                    var doneCount = 0
                                                    for ((idx, tPack) in targets.withIndex()) {
                                                        updatingPackId = tPack.packId
                                                        updateProgress = ""
                                                        batchStatusText = "更新中 ${idx + 1}/${targets.size}"
                                                        val res = withContext(Dispatchers.IO) {
                                                            LiveryClient.downloadPackToLocalWithOutcome(context, tPack.packId) { d, t ->
                                                                updateProgress = "$d/$t"
                                                                batchStatusText = "更新中 ${idx + 1}/${targets.size}（$d/$t）"
                                                            }
                                                        }
                                                        vm.reloadLocal(context, reorder = false)
                                                        when (res) {
                                                            is LiveryClient.Result.Ok -> {
                                                                doneCount++
                                                            }
                                                            is LiveryClient.Result.Err -> {
                                                                if (res.quotaExceeded) {
                                                                    quotaFlowState.openInsufficient(res.requiredBytes, res.quota ?: curQuota)
                                                                } else {
                                                                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                                                }
                                                                return@launch
                                                            }
                                                        }
                                                    }
                                                    if (doneCount > 0) {
                                                        Toast.makeText(context, "已全部更新（$doneCount 套）", Toast.LENGTH_SHORT).show()
                                                    }
                                                } finally {
                                                    updatingPackId = null
                                                    updateProgress = ""
                                                    batchUpdating = false
                                                    batchStatusText = "全部更新"
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        items(orderedDownloads, key = { it.packId }) { pack ->
                            val hasUpdate = pack.remoteVersion > pack.downloadedVersion
                            val sizeLabel = LiveryConstants.formatByteSize(pack.items.sumOf { it.blobSize.toLong() })
                            val isUpdating = updatingPackId == pack.packId
                            val previewUrls = remember(pack.items) {
                                pack.items.map { it.previewUrl }.filter { it.isNotBlank() }
                            }

                            Box(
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
                                    .padding(bottom = 10.dp),
                            ) {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateContentSize(
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                            ),
                                        ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable { navigator.push(Route.LiveryDetail(pack.packId)) },
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = pack.title,
                                                        fontSize = 15.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false),
                                                    )
                                                    AnimatedVisibility(
                                                        visible = hasUpdate,
                                                        enter = fadeIn(tween(180)) + expandHorizontally(expandFrom = Alignment.Start),
                                                        exit = fadeOut(tween(180)) + shrinkHorizontally(shrinkTowards = Alignment.Start),
                                                    ) {
                                                        LiveryStatusPill(
                                                            text = "待更新",
                                                            containerColor = Color(0xFFD97706).copy(alpha = 0.16f),
                                                            contentColor = Color(0xFFD97706),
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "${pack.items.size} 张    $sizeLabel",
                                                    fontSize = 12.5.sp,
                                                    color = colorScheme.onSurfaceVariantSummary,
                                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                                )
                                            }
                                            IconButton(
                                                enabled = !isAnyUpdating,
                                                onClick = {
                                                    deleteTarget = pack
                                                    deleteMounted = true
                                                    deleteShow = true
                                                },
                                            ) {
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除缓存")
                                            }
                                        }

                                        AnimatedVisibility(
                                            visible = hasUpdate && pack.remoteUpdateNote.isNotBlank(),
                                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(tween(180)),
                                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(tween(180)),
                                        ) {
                                            Text(
                                                text = "更新说明：${pack.remoteUpdateNote}",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.primary,
                                            )
                                        }

                                        if (previewUrls.isNotEmpty()) {
                                            LiveryPurePreviewStrip(
                                                urls = previewUrls,
                                                itemSize = 72.dp,
                                                requiresAuth = false,
                                                onImageClick = { _, _ -> navigator.push(Route.LiveryDetail(pack.packId)) },
                                            )
                                        }

                                        AnimatedContent(
                                            targetState = hasUpdate,
                                            transitionSpec = {
                                                fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                                            },
                                            label = "download_card_actions",
                                        ) { showUpdateBtn ->
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (showUpdateBtn) {
                                                    TextButton(
                                                        text = if (isUpdating) "下载中 $updateProgress" else "下载更新",
                                                        enabled = !isAnyUpdating,
                                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                                        modifier = Modifier.fillMaxWidth(),
                                                        onClick = {
                                                            scope.launch {
                                                                val curQuota = LiveryStore.currentQuota()
                                                                    ?: (withContext(Dispatchers.IO) { LiveryClient.fetchQuota() } as? LiveryClient.Result.Ok)?.data
                                                                if (curQuota != null && !curQuota.unlimited) {
                                                                    val detailRes = withContext(Dispatchers.IO) {
                                                                        LiveryClient.fetchPackDetail(pack.packId, context = context)
                                                                    }
                                                                    if (detailRes is LiveryClient.Result.Ok) {
                                                                        val neededBytes = withContext(Dispatchers.IO) {
                                                                            LiveryClient.estimateMissingDownloadBytes(context, detailRes.data.items)
                                                                        }
                                                                        if (neededBytes > 0L && neededBytes > curQuota.remainingBytes) {
                                                                            quotaFlowState.openInsufficient(neededBytes, curQuota)
                                                                            return@launch
                                                                        }
                                                                    }
                                                                }
                                                                updatingPackId = pack.packId
                                                                updateProgress = ""
                                                                try {
                                                                    val res = withContext(Dispatchers.IO) {
                                                                        LiveryClient.downloadPackToLocalWithOutcome(context, pack.packId) { d, t ->
                                                                            updateProgress = "$d/$t"
                                                                        }
                                                                    }
                                                                    vm.reloadLocal(context, reorder = false)
                                                                    when (res) {
                                                                        is LiveryClient.Result.Ok -> {
                                                                            val reused = res.data.reusedCount
                                                                            val dl = res.data.downloadedCount
                                                                            val tip = if (reused > 0) "已更新（下载 $dl 个，复用 $reused 个）" else "已同步最新版本，已装配槽位自动生效"
                                                                            Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
                                                                        }
                                                                        is LiveryClient.Result.Err -> {
                                                                            if (res.quotaExceeded) {
                                                                                quotaFlowState.openInsufficient(res.requiredBytes, res.quota ?: curQuota)
                                                                            } else {
                                                                                Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                                                            }
                                                                        }
                                                                    }
                                                                } finally {
                                                                    updatingPackId = null
                                                                    updateProgress = ""
                                                                }
                                                            }
                                                        },
                                                    )
                                                } else {
                                                    TextButton(
                                                        text = "涂装详情",
                                                        enabled = !isAnyUpdating,
                                                        modifier = Modifier.weight(1f),
                                                        onClick = { navigator.push(Route.LiveryDetail(pack.packId)) },
                                                    )
                                                    TextButton(
                                                        text = "一键应用",
                                                        enabled = !isAnyUpdating,
                                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            scope.launch {
                                                                val n = withContext(Dispatchers.IO) {
                                                                    LiveryStore.applyDownloadedPackToAllSlots(context, pack)
                                                                }
                                                                Toast.makeText(context, "已应用本套 $n 个槽位", Toast.LENGTH_SHORT).show()
                                                            }
                                                        },
                                                    )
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

    if (deleteMounted && deleteTarget != null) {
        val target = deleteTarget!!
        OverlayDialog(
            show = deleteShow,
            onDismissRequest = { deleteShow = false },
            onDismissFinished = { deleteMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "删除已下载涂装",
                        fontSize = 16.sp,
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
                    ) {
                        Text(
                            text = "将移除「${target.title}」的本地加密文件，并自动卸下该套装正在使用的车队槽位（恢复原厂默认）。",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            onClick = { deleteShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(16.dp))
                        TextButton(
                            text = "确认删除",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        LiveryStore.removeDownloadedPack(context, target.packId, alsoUnequip = true)
                                    }
                                    vm.reloadLocal(context)
                                    deleteShow = false
                                    Toast.makeText(context, "已删除缓存", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    LiveryQuotaFlowHost(
        state = quotaFlowState,
        onSubmittedSuccess = {
            scope.launch { withContext(Dispatchers.IO) { LiveryClient.fetchQuota() } }
        },
    )
}
