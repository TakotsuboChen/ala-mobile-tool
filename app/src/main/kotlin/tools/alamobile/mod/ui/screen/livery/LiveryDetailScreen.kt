package tools.alamobile.mod.ui.screen.livery

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import tools.alamobile.mod.livery.LiveryHistoryCatalog
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.PackDetailResponse
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 涂装详情页 ViewModel（绑定 `Route.LiveryDetail(packId)` 导航条目生命周期）。
 * 防止点击「编辑涂装」进入上传编辑页再返回时，因局部状态清空依赖内存 LRU 或 `localRecord`
 * 为空导致按钮短暂闪烁成「下载涂装」及滚动位置重置隐患。
 */
internal class LiveryDetailViewModel(val packId: String) : ViewModel() {
    var detail by mutableStateOf(LiveryClient.peekPackDetail(packId))
    var localRecord by mutableStateOf<DownloadedPackRecord?>(null)
    var loading by mutableStateOf(detail == null)
    var everLoaded by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)
    var onlyShowIncluded by mutableStateOf(true)
    var lastDownloadsEpoch by mutableLongStateOf(LiveryStore.downloadsEpoch.value)
    var lastRemoteEpoch by mutableLongStateOf(LiveryStore.remoteMutatedEpoch.value)

    suspend fun refreshLocal(context: Context) {
        localRecord = withContext(Dispatchers.IO) {
            LiveryStore.loadDownloads(context).firstOrNull { it.packId == packId }
        }
        lastDownloadsEpoch = LiveryStore.downloadsEpoch.value
    }

    suspend fun loadDetail(context: Context) {
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        if (!everLoaded) {
            LiveryClient.peekPackDetail(packId)?.let { cachedDetail ->
                detail = cachedDetail
                loading = false
            }
        }
        refreshLocal(context)
        if (detail == null) loading = true
        val res = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(packId, context = context) }
        loading = false
        everLoaded = true
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        when (res) {
            is LiveryClient.Result.Ok -> detail = res.data
            is LiveryClient.Result.Err -> if (detail == null) errorMsg = res.message
        }
    }
}

@Composable
fun LiveryDetailScreen(packId: String) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    val vm: LiveryDetailViewModel = viewModel(key = packId) { LiveryDetailViewModel(packId) }
    val listState = rememberLazyListState()
    var downloading by remember { mutableStateOf(false) }
    var dlProgress by remember { mutableStateOf("") }

    var feedbackChoiceMounted by remember { mutableStateOf(false) }
    var feedbackChoiceShow by remember { mutableStateOf(false) }
    var feedbackInputMounted by remember { mutableStateOf(false) }
    var feedbackInputShow by remember { mutableStateOf(false) }
    var feedbackText by remember { mutableStateOf("") }
    var submittingFeedback by remember { mutableStateOf(false) }

    // 作者/审核员“处理涂装”弹窗组：撤回下架 / 向作者反馈 / 审核裁决
    var ownChoiceMounted by remember { mutableStateOf(false) }
    var ownChoiceShow by remember { mutableStateOf(false) }
    var ownWithdrawMounted by remember { mutableStateOf(false) }
    var ownWithdrawShow by remember { mutableStateOf(false) }
    var ownWithdrawBusy by remember { mutableStateOf(false) }

    var modChoiceMounted by remember { mutableStateOf(false) }
    var modChoiceShow by remember { mutableStateOf(false) }
    var modAuthorFbMounted by remember { mutableStateOf(false) }
    var modAuthorFbShow by remember { mutableStateOf(false) }
    var modAuthorFbText by remember { mutableStateOf("") }
    var modAuthorFbBusy by remember { mutableStateOf(false) }
    var modRulingMounted by remember { mutableStateOf(false) }
    var modRulingShow by remember { mutableStateOf(false) }
    var modRulingActionIdx by remember { mutableIntStateOf(0) } // 0=withdraw, 1=punish
    var modRulingSaveToDraft by remember { mutableStateOf(true) }
    var modRulingPenaltyIdx by remember { mutableIntStateOf(0) }
    var modRulingDaysIdx by remember { mutableIntStateOf(0) }
    var modRulingReason by remember { mutableStateOf("") }
    var modRulingBusy by remember { mutableStateOf(false) }

    val quotaFlowState = rememberLiveryQuotaFlowState()

    LaunchedEffect(packId) {
        val curDlEpoch = LiveryStore.downloadsEpoch.value
        val curRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
        if (!vm.everLoaded) {
            vm.loadDetail(context)
        } else {
            if (curDlEpoch != vm.lastDownloadsEpoch) {
                vm.refreshLocal(context)
            }
            if (curRemoteEpoch != vm.lastRemoteEpoch) {
                vm.loadDetail(context)
            }
        }
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "涂装详情",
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
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            val d = vm.detail
            if (vm.loading && d == null) {
                Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                    InfiniteProgressIndicator()
                }
            } else if (d == null) {
                LiveryEmptyState(
                    message = vm.errorMsg ?: "加载详情失败",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            } else {
                val local = vm.localRecord
                val needsUpdate = local != null && d.bundleVersion > local.downloadedVersion
                val isOriginalFictional = d.category == "fictional" && d.isOriginal
                val itemByKey = remember(d.items) {
                    d.items.associateBy { LiveryConstants.slotKey(it.era, it.teamId, it.slotType) }
                }
                val presentEras = remember(d.items, d.era) {
                    d.items.map { it.era }.filter { it == 0 || it == 1 }.toSet().ifEmpty { setOfNotNull(d.era) }
                }
                val isSingleSlotPack = d.packKind == "single" || d.items.size <= 1
                val isAllSlotsFull = remember(itemByKey, presentEras) {
                    presentEras.isNotEmpty() && presentEras.all { eraVal ->
                        LiveryConstants.teamsForEra(eraVal).all { team ->
                            LIVERY_SLOT_ORDER.all { slotType ->
                                itemByKey.containsKey(LiveryConstants.slotKey(eraVal, team.teamId, slotType))
                            }
                        }
                    }
                }
                val hideOnlyIncludedToggle = isSingleSlotPack || isAllSlotsFull
                val effectiveOnlyShowIncluded = if (hideOnlyIncludedToggle) true else vm.onlyShowIncluded
                val (isCrossEra, previewTeams) = remember(d.items, d.packKind, d.era, effectiveOnlyShowIncluded) {
                    if (effectiveOnlyShowIncluded) {
                        resolvePopulatedPreviewTeams(
                            d.items.map { it.era to it.teamId }.toSet(),
                        )
                    } else {
                        resolveLiveryPreviewTeams(
                            packKind = d.packKind,
                            era = d.era,
                            presentEras = d.items.map { it.era }.toSet(),
                            singleTeamId = d.items.firstOrNull()?.teamId,
                        )
                    }
                }
                val contributorsText = d.contributors.ifEmpty { listOf(d.ownerUsername) }.joinToString("、")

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
                    overscrollEffect = null,
                ) {
                    item(key = "detail_info_card") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(d.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                val totalPackBytes = if (d.totalBlobSize > 0L) {
                                    d.totalBlobSize
                                } else {
                                    d.items.sumOf { it.blobSize.toLong() }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "更新时间：${d.updatedAt}",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.onSurfaceVariantSummary,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                    Text(
                                        text = "大小：${LiveryConstants.formatMb2(totalPackBytes)}    下载次数：${d.downloadCount}",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.onSurfaceVariantSummary,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                    val detailEras = remember(d.items, d.era) {
                                        val s = d.items.map { it.era }.filter { it == 0 || it == 1 }.toSet()
                                        if (s.isNotEmpty()) s else setOfNotNull(d.era)
                                    }
                                    val eraLineText = remember(detailEras) {
                                        buildList {
                                            if (LiveryConstants.ERA_GROUND_EFFECT in detailEras) add("地面效应")
                                            if (LiveryConstants.ERA_ACTIVE_AERO in detailEras) add("主动空力")
                                        }.joinToString("、")
                                    }
                                    if (eraLineText.isNotBlank()) {
                                        Text(
                                            text = "车型时代：$eraLineText",
                                            fontSize = 12.5.sp,
                                            color = colorScheme.onSurfaceVariantSummary,
                                        )
                                    }
                                }
                                Text(
                                    text = "简介：${d.description.ifBlank { "暂无" }}",
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurface,
                                )
                                Text(
                                    text = if (isOriginalFictional) "作者：${d.ownerUsername}" else "贡献者：$contributorsText",
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                if (needsUpdate && d.lastUpdateNote.isNotBlank()) {
                                    Text(
                                        text = "更新说明：${d.lastUpdateNote}",
                                        fontSize = 13.sp,
                                        color = colorScheme.primary,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                Spacer(Modifier.height(2.dp))

                                val triggerDownload: () -> Unit = {
                                    scope.launch {
                                        val curQuota = LiveryStore.currentQuota()
                                            ?: (withContext(Dispatchers.IO) { LiveryClient.fetchQuota() } as? LiveryClient.Result.Ok)?.data
                                        val neededBytes = withContext(Dispatchers.IO) {
                                            LiveryClient.estimateMissingDownloadBytes(context, d.items)
                                        }
                                        if (curQuota != null && !curQuota.unlimited && neededBytes > 0L && neededBytes > curQuota.remainingBytes) {
                                            quotaFlowState.openInsufficient(neededBytes, curQuota)
                                            return@launch
                                        }
                                        downloading = true
                                        dlProgress = ""
                                        try {
                                            val r = withContext(Dispatchers.IO) {
                                                LiveryClient.downloadPackToLocalWithOutcome(context, packId) { done, tot ->
                                                    dlProgress = "$done/$tot"
                                                }
                                            }
                                            when (r) {
                                                is LiveryClient.Result.Ok -> {
                                                    vm.localRecord = r.data.record
                                                    vm.lastDownloadsEpoch = LiveryStore.downloadsEpoch.value
                                                    vm.detail = vm.detail?.copy(
                                                        bundleVersion = maxOf(vm.detail?.bundleVersion ?: 1L, r.data.record.downloadedVersion),
                                                        myDownloadedVersion = r.data.record.downloadedVersion,
                                                        hasUpdate = false,
                                                    )
                                                    val msg = if (r.data.reusedCount > 0) {
                                                        "已同步（下载 ${r.data.downloadedCount} 个，复用 ${r.data.reusedCount} 个）"
                                                    } else {
                                                        "已下载 ${r.data.record.items.size} 个涂装文件"
                                                    }
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                }
                                                is LiveryClient.Result.Err -> {
                                                    if (r.quotaExceeded) {
                                                        quotaFlowState.openInsufficient(r.requiredBytes, r.quota ?: curQuota)
                                                    } else {
                                                        Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            }
                                        } finally {
                                            downloading = false
                                        }
                                    }
                                }

                                if (local == null) {
                                    TextButton(
                                        text = if (downloading) "下载中 $dlProgress" else "下载涂装",
                                        enabled = !downloading,
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = triggerDownload,
                                    )
                                } else if (needsUpdate) {
                                    TextButton(
                                        text = if (downloading) "下载中 $dlProgress" else "下载更新",
                                        enabled = !downloading,
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = triggerDownload,
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        val isOwnOriginal = isOriginalFictional && d.canOwnerEdit
                                        when {
                                            isOwnOriginal -> {
                                                TextButton(
                                                    text = "处理涂装",
                                                    enabled = !downloading,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        ownChoiceMounted = true
                                                        ownChoiceShow = true
                                                    },
                                                )
                                            }
                                            d.isModerator -> {
                                                TextButton(
                                                    text = "处理涂装",
                                                    enabled = !downloading,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        modChoiceMounted = true
                                                        modChoiceShow = true
                                                    },
                                                )
                                            }
                                            else -> {
                                                TextButton(
                                                    text = "反馈问题",
                                                    enabled = !downloading,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        if (!isOriginalFictional && (d.canCollaborate || d.canOwnerEdit)) {
                                                            feedbackChoiceMounted = true
                                                            feedbackChoiceShow = true
                                                        } else {
                                                            feedbackText = ""
                                                            feedbackInputMounted = true
                                                            feedbackInputShow = true
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                        TextButton(
                                            text = "一键应用",
                                            enabled = !downloading,
                                            colors = ButtonDefaults.textButtonColorsPrimary(),
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                scope.launch {
                                                    val count = withContext(Dispatchers.IO) {
                                                        LiveryStore.applyDownloadedPackToAllSlots(context, local)
                                                    }
                                                    Toast.makeText(context, "已将本套 $count 个槽位应用到对应车型", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    if (!hideOnlyIncludedToggle) {
                        item(key = "only_show_included_toggle") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                SwitchPreference(
                                    title = "仅显示包含的涂装",
                                    summary = if (vm.onlyShowIncluded) "仅展示当前涂装实际包含的车队与槽位" else "展示全部车队与槽位以便对照",
                                    checked = vm.onlyShowIncluded,
                                    onCheckedChange = { vm.onlyShowIncluded = it },
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }

                    items(previewTeams, key = { "${it.era}_${it.teamId}" }) { team ->
                        val teamDisplayName = remember(d.items, team) {
                            LIVERY_SLOT_ORDER.firstNotNullOfOrNull { st ->
                                itemByKey[LiveryConstants.slotKey(team.era, team.teamId, st)]?.displayTeamName?.takeIf { it.isNotBlank() }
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
                        val teamSlotTypes = remember(d.items, team, effectiveOnlyShowIncluded) {
                            if (effectiveOnlyShowIncluded) {
                                LIVERY_SLOT_ORDER.filter {
                                    itemByKey.containsKey(LiveryConstants.slotKey(team.era, team.teamId, it))
                                }
                            } else {
                                LIVERY_SLOT_ORDER
                            }
                        }
                        LiveryTeamSectionHeader(title = headerTitle)
                        LiveryDynamicSlotGridCard(slotTypes = teamSlotTypes) { slotType, cellMod ->
                            val sKey = LiveryConstants.slotKey(team.era, team.teamId, slotType)
                            val item = itemByKey[sKey]
                            LiveryPreviewSlotGridCell(
                                modifier = cellMod,
                                slotType = slotType,
                                hasContent = item != null,
                                bitmap = null,
                                remoteUrl = item?.previewUrl,
                                requiresAuth = false,
                                paintMetallic = item?.paintMetallic ?: 0,
                                finishMatte = item?.finishMatte ?: 0,
                                driverName = item?.driverName.orEmpty(),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    if (feedbackChoiceMounted && vm.detail != null) {
        val d = vm.detail!!
        OverlayDialog(
            show = feedbackChoiceShow,
            onDismissRequest = { feedbackChoiceShow = false },
            onDismissFinished = { feedbackChoiceMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "问题反馈",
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
                    ) {
                        Text(
                            text = "如果你发现涂装存在异常问题，或者需要补充、更新，你可以在此反馈给审核员。请先仔细核对问题或确认对应资源真实存在，否则无效反馈将会面临处罚。若你拥有对应的涂装资源，建议直接编辑涂装，提交审核通过后你将成为贡献者。",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "仅文字反馈",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                feedbackChoiceShow = false
                                feedbackText = ""
                                feedbackInputMounted = true
                                feedbackInputShow = true
                            },
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = "编辑涂装",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (d.isEditLocked || d.hasPendingUpdate) {
                                    Toast.makeText(
                                        context,
                                        d.editLockMessage.ifBlank { "当前已有更新请求或正由其他车手编辑中，请等待审核结果或退出后再试" },
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    feedbackChoiceShow = false
                                    navigator.push(
                                        Route.LiveryUploadComposer(
                                            prefillTargetPackId = d.id,
                                            prefillCategory = d.category,
                                            prefillEra = d.era,
                                            prefillYear = d.seasonYear,
                                            prefillGpId = d.gpId,
                                        )
                                    )
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    if (feedbackInputMounted && vm.detail != null) {
        val d = vm.detail!!
        OverlayDialog(
            show = feedbackInputShow,
            onDismissRequest = { if (!submittingFeedback) feedbackInputShow = false },
            onDismissFinished = { feedbackInputMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "问题反馈",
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
                        Text(
                            text = "请详细描述您发现的问题：",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
                        TextField(
                            value = feedbackText,
                            onValueChange = { feedbackText = it },
                            label = "问题描述（2–500 字）",
                            singleLine = false,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TextButton(
                        text = if (submittingFeedback) "提交中…" else "提交反馈",
                        enabled = !submittingFeedback && feedbackText.trim().length >= 2,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            scope.launch {
                                submittingFeedback = true
                                val r = withContext(Dispatchers.IO) {
                                    LiveryClient.submitPackFeedback(d.id, feedbackText.trim())
                                }
                                submittingFeedback = false
                                when (r) {
                                    is LiveryClient.Result.Ok -> {
                                        feedbackInputShow = false
                                        LiveryStore.notifyRemoteMutated()
                                        Toast.makeText(context, "反馈已提交，审核员将尽快核查", Toast.LENGTH_SHORT).show()
                                    }
                                    is LiveryClient.Result.Err -> {
                                        Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                    )
                }
            },
        )
    }

    if (ownChoiceMounted && vm.detail != null) {
        val d = vm.detail!!
        OverlayDialog(
            show = ownChoiceShow,
            onDismissRequest = { ownChoiceShow = false },
            onDismissFinished = { ownChoiceMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "处理涂装",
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
                    ) {
                        Text(
                            text = "您可以继续编辑并更新这套原创涂装，或直接将其从市场撤回下架（可选择保存到草稿或彻底删除）。",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "撤回下架",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                ownChoiceShow = false
                                ownWithdrawMounted = true
                                ownWithdrawShow = true
                            },
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = "编辑涂装",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (d.isEditLocked || d.hasPendingUpdate) {
                                    Toast.makeText(
                                        context,
                                        d.editLockMessage.ifBlank { "当前已有更新请求或正由其他车手编辑中，请等待审核结果或退出后再试" },
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    ownChoiceShow = false
                                    navigator.push(
                                        Route.LiveryUploadComposer(
                                            prefillTargetPackId = d.id,
                                            prefillCategory = d.category,
                                            prefillEra = d.era,
                                            prefillYear = d.seasonYear,
                                            prefillGpId = d.gpId,
                                        )
                                    )
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    if (ownWithdrawMounted && vm.detail != null) {
        val d = vm.detail!!
        LiveryWithdrawPackDialog(
            show = ownWithdrawShow,
            packTitle = d.title,
            draftOptionLabel = "保存到草稿",
            submitting = ownWithdrawBusy,
            onDismissRequest = { if (!ownWithdrawBusy) ownWithdrawShow = false },
            onDismissFinished = { ownWithdrawMounted = false },
            onConfirm = { saveToDraft ->
                scope.launch {
                    ownWithdrawBusy = true
                    try {
                        val r = withContext(Dispatchers.IO) {
                            LiveryClient.authorWithdrawPack(d.id, saveToDraft)
                        }
                        when (r) {
                            is LiveryClient.Result.Ok -> {
                                ownWithdrawShow = false
                                val tip = if (saveToDraft) "已撤回下架并保存至草稿" else "已彻底下架删除该涂装"
                                Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
                                LiveryClient.invalidatePackDetail(d.id)
                                LiveryStore.notifyRemoteMutated()
                                navigator.pop()
                            }
                            is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        ownWithdrawBusy = false
                    }
                }
            },
        )
    }

    if (modChoiceMounted && vm.detail != null) {
        val d = vm.detail!!
        val isOrigChoice = d.category == "fictional" && d.isOriginal
        val isSingleOtherContributor = !isOrigChoice && d.uniqueContributorCount == 1 && !d.isSoleContributorSelf
        val useFeedbackAndRuling = isOrigChoice || isSingleOtherContributor
        OverlayDialog(
            show = modChoiceShow,
            onDismissRequest = { modChoiceShow = false },
            onDismissFinished = { modChoiceMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "处理涂装",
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
                    ) {
                        Text(
                            text = when {
                                isOrigChoice -> "你可以对该原创涂装执行审核裁决（仅撤回下架退回作者编辑 / 违规处罚并彻底删除），或直接向作者发送修改反馈。"
                                isSingleOtherContributor -> "当前仅有一位其他贡献者参与该涂装，你可以执行审核裁决或直接向作者反馈。"
                                else -> "当前包含多位贡献者（或仅你本人贡献），你可以将涂装撤回下架，或直接编辑更新该涂装。"
                            },
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (useFeedbackAndRuling) {
                            TextButton(
                                text = "审核裁决",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    modChoiceShow = false
                                    modRulingActionIdx = 0
                                    modRulingSaveToDraft = !isOrigChoice
                                    modRulingPenaltyIdx = 0
                                    modRulingDaysIdx = 0
                                    modRulingReason = ""
                                    modRulingMounted = true
                                    modRulingShow = true
                                },
                            )
                            Spacer(Modifier.width(14.dp))
                            TextButton(
                                text = "向作者反馈",
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    modChoiceShow = false
                                    modAuthorFbText = ""
                                    modAuthorFbMounted = true
                                    modAuthorFbShow = true
                                },
                            )
                        } else {
                            TextButton(
                                text = "撤回下架",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    modChoiceShow = false
                                    modRulingActionIdx = 0
                                    modRulingSaveToDraft = true
                                    modRulingPenaltyIdx = 0
                                    modRulingDaysIdx = 0
                                    modRulingReason = ""
                                    modRulingMounted = true
                                    modRulingShow = true
                                },
                            )
                            Spacer(Modifier.width(14.dp))
                            TextButton(
                                text = "编辑涂装",
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (d.isEditLocked || d.hasPendingUpdate) {
                                        Toast.makeText(
                                            context,
                                            d.editLockMessage.ifBlank { "当前已有更新请求或正由其他车手编辑中，请等待审核结果或退出后再试" },
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    } else {
                                        modChoiceShow = false
                                        navigator.push(
                                            Route.LiveryUploadComposer(
                                                prefillTargetPackId = d.id,
                                                prefillCategory = d.category,
                                                prefillEra = d.era,
                                                prefillYear = d.seasonYear,
                                                prefillGpId = d.gpId,
                                            )
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            },
        )
    }

    if (modAuthorFbMounted && vm.detail != null) {
        val d = vm.detail!!
        OverlayDialog(
            show = modAuthorFbShow,
            onDismissRequest = { if (!modAuthorFbBusy) modAuthorFbShow = false },
            onDismissFinished = { modAuthorFbMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "向作者反馈",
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
                            value = modAuthorFbText,
                            onValueChange = { modAuthorFbText = it },
                            label = "给作者的反馈说明（2–500 字）",
                            singleLine = false,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            enabled = !modAuthorFbBusy,
                            onClick = { modAuthorFbShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = if (modAuthorFbBusy) "发送中…" else "发送反馈",
                            enabled = !modAuthorFbBusy && modAuthorFbText.trim().length >= 2,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                scope.launch {
                                    modAuthorFbBusy = true
                                    try {
                                        val r = withContext(Dispatchers.IO) {
                                            LiveryClient.modFeedbackAuthor(d.id, modAuthorFbText.trim())
                                        }
                                        when (r) {
                                            is LiveryClient.Result.Ok -> {
                                                modAuthorFbShow = false
                                                LiveryStore.notifyRemoteMutated()
                                                Toast.makeText(context, "已发送给作者处理", Toast.LENGTH_SHORT).show()
                                            }
                                            is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                        }
                                    } finally {
                                        modAuthorFbBusy = false
                                    }
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    if (modRulingMounted && vm.detail != null) {
        val d = vm.detail!!
        val isOrigPack = d.category == "fictional" && d.isOriginal
        val canPunish = isOrigPack || (d.uniqueContributorCount == 1 && !d.isSoleContributorSelf)
        val effectiveAction = if (canPunish && modRulingActionIdx == 1) "punish" else "withdraw"

        OverlayDialog(
            show = modRulingShow,
            onDismissRequest = { if (!modRulingBusy) modRulingShow = false },
            onDismissFinished = { modRulingMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (canPunish) "审核裁决" else "撤回下架",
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
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val ddMaxHeight = liveryDropdownMaxHeight()
                        if (canPunish) {
                            OverlaySpinnerPreference(
                                items = remember { listOf("仅撤回下架", "违规处罚并彻底删除").map { DropdownItem(it) } },
                                selectedIndex = modRulingActionIdx,
                                title = "处理方式",
                                maxHeight = ddMaxHeight,
                                onSelectedIndexChange = { modRulingActionIdx = it },
                                renderInRootScaffold = false,
                            )
                        }

                        if (effectiveAction == "withdraw") {
                            if (!isOrigPack) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    listOf(true to "保存到我的草稿", false to "彻底删除").forEach { (saveDraft, label) ->
                                        val selected = modRulingSaveToDraft == saveDraft
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 56.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(
                                                    if (selected) colorScheme.primary.copy(alpha = 0.12f)
                                                    else colorScheme.secondaryContainer,
                                                )
                                                .clickable(enabled = !modRulingBusy) { modRulingSaveToDraft = saveDraft }
                                                .padding(horizontal = 16.dp, vertical = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = label,
                                                fontSize = 15.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (saveDraft) colorScheme.onSurface else Color(0xFFE53935),
                                            )
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = colorScheme.primary,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = "仅撤回下架将保留全套贴图回到作者的「上传涂装」列表并展示撤回原因，作者无需重传证明截图即可重新编辑提交。",
                                    fontSize = 12.5.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            TextField(
                                value = modRulingReason,
                                onValueChange = { modRulingReason = it },
                                label = "撤回原因（必填）",
                                singleLine = false,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            OverlaySpinnerPreference(
                                items = remember { LIVERY_PACK_RULING_PENALTY_LABELS.map { DropdownItem(it) } },
                                selectedIndex = modRulingPenaltyIdx,
                                title = "处罚方式",
                                maxHeight = ddMaxHeight,
                                onSelectedIndexChange = { modRulingPenaltyIdx = it },
                                renderInRootScaffold = false,
                            )
                            AnimatedVisibility(
                                visible = LIVERY_PACK_RULING_PENALTY_VALUES[modRulingPenaltyIdx] == "cooldown",
                                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                            ) {
                                OverlaySpinnerPreference(
                                    items = remember { COOLDOWN_DAY_OPTIONS.map { DropdownItem("$it 天") } },
                                    selectedIndex = modRulingDaysIdx,
                                    title = "冷却天数",
                                    maxHeight = ddMaxHeight,
                                    onSelectedIndexChange = { modRulingDaysIdx = it },
                                    renderInRootScaffold = false,
                                )
                            }
                            TextField(
                                value = modRulingReason,
                                onValueChange = { modRulingReason = it },
                                label = "处罚原因（必填）",
                                singleLine = false,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    val canConfirm = !modRulingBusy && modRulingReason.trim().isNotEmpty()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            enabled = !modRulingBusy,
                            onClick = { modRulingShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = if (modRulingBusy) "执行中…" else "确认执行",
                            enabled = canConfirm,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val pKind = if (effectiveAction == "punish") LIVERY_PACK_RULING_PENALTY_VALUES[modRulingPenaltyIdx] else "cooldown"
                                val pDays = if (effectiveAction == "punish" && pKind == "cooldown") COOLDOWN_DAY_OPTIONS[modRulingDaysIdx] else 0
                                val saveDraft = effectiveAction == "withdraw" && !isOrigPack && modRulingSaveToDraft
                                scope.launch {
                                    modRulingBusy = true
                                    try {
                                        val r = withContext(Dispatchers.IO) {
                                            LiveryClient.modPackRuling(
                                                packId = d.id,
                                                action = effectiveAction,
                                                saveToDraft = saveDraft,
                                                reason = modRulingReason.trim(),
                                                penaltyKind = pKind,
                                                penaltyDays = pDays,
                                            )
                                        }
                                        when (r) {
                                            is LiveryClient.Result.Ok -> {
                                                modRulingShow = false
                                                val msg = when {
                                                    effectiveAction == "punish" -> "已下架并处罚作者"
                                                    saveDraft -> "已撤回下架并保存至我的草稿"
                                                    else -> "已撤回下架该涂装"
                                                }
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                LiveryClient.invalidatePackDetail(d.id)
                                                LiveryStore.notifyRemoteMutated()
                                                navigator.pop()
                                            }
                                            is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                        }
                                    } finally {
                                        modRulingBusy = false
                                    }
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
