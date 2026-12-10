package tools.alamobile.mod.ui.screen.livery

import android.content.Context
import android.widget.Toast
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
    var everLoaded by mutableStateOf(false)
    var lastDownloadsEpoch by mutableLongStateOf(LiveryStore.downloadsEpoch.value)

    suspend fun reloadLocal(context: Context) {
        val loaded = withContext(Dispatchers.IO) { LiveryStore.loadDownloads(context) }
        downloads = loaded
        everLoaded = true
        lastDownloadsEpoch = LiveryStore.downloadsEpoch.value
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
    var isRefreshing by remember { mutableStateOf(false) }

    var deleteTarget by remember { mutableStateOf<DownloadedPackRecord?>(null) }
    var deleteMounted by remember { mutableStateOf(false) }
    var deleteShow by remember { mutableStateOf(false) }

    val quotaFlowState = rememberLiveryQuotaFlowState()

    LaunchedEffect(Unit) {
        val curDlEpoch = LiveryStore.downloadsEpoch.value
        if (!vm.everLoaded) {
            vm.reloadLocal(context)
            withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(context) }
            vm.reloadLocal(context)
        } else if (curDlEpoch != vm.lastDownloadsEpoch) {
            vm.reloadLocal(context)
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
        val sortedDownloads = remember(vm.downloads) {
            vm.downloads.sortedWith(compareByDescending { it.remoteVersion > it.downloadedVersion })
        }
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            PullToRefresh(
                modifier = Modifier.fillMaxSize(),
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { LiveryClient.checkDownloadedUpdates(context) }
                            vm.reloadLocal(context)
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        items(sortedDownloads, key = { it.packId }) { pack ->
                            val hasUpdate = pack.remoteVersion > pack.downloadedVersion
                            val sizeLabel = LiveryConstants.formatByteSize(pack.items.sumOf { it.blobSize.toLong() })
                            val isUpdating = updatingPackId == pack.packId
                            val previewUrls = remember(pack.items) {
                                pack.items.map { it.previewUrl }.filter { it.isNotBlank() }
                            }

                            Card(modifier = Modifier.fillMaxWidth()) {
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
                                                if (hasUpdate) {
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
                                            onClick = {
                                                deleteTarget = pack
                                                deleteMounted = true
                                                deleteShow = true
                                            },
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除缓存")
                                        }
                                    }

                                    if (hasUpdate && pack.remoteUpdateNote.isNotBlank()) {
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

                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (hasUpdate) {
                                            TextButton(
                                                text = if (isUpdating) "下载中 $updateProgress" else "下载更新",
                                                enabled = updatingPackId == null,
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
                                                            vm.reloadLocal(context)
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
                                                        }
                                                    }
                                                },
                                            )
                                        } else {
                                            TextButton(
                                                text = "涂装详情",
                                                enabled = updatingPackId == null,
                                                modifier = Modifier.weight(1f),
                                                onClick = { navigator.push(Route.LiveryDetail(pack.packId)) },
                                            )
                                            TextButton(
                                                text = "一键应用",
                                                enabled = updatingPackId == null,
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
