package tools.alamobile.mod.ui.screen.livery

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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.livery.DownloadedPackRecord
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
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
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun LiveryDetailScreen(packId: String) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    var detail by remember(packId) { mutableStateOf(LiveryClient.peekPackDetail(packId)) }
    var localRecord by remember(packId) { mutableStateOf<DownloadedPackRecord?>(null) }
    var loading by remember(packId) { mutableStateOf(detail == null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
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

    suspend fun refreshLocal() {
        localRecord = withContext(Dispatchers.IO) {
            LiveryStore.loadDownloads(context).firstOrNull { it.packId == packId }
        }
    }

    LaunchedEffect(packId) {
        LiveryClient.peekPackDetail(packId)?.let { cachedDetail ->
            detail = cachedDetail
            loading = false
        }
        refreshLocal()
        if (detail == null) loading = true
        val res = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(packId, context = context) }
        loading = false
        when (res) {
            is LiveryClient.Result.Ok -> detail = res.data
            is LiveryClient.Result.Err -> if (detail == null) errorMsg = res.message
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
            val d = detail
            if (loading && d == null) {
                Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                    InfiniteProgressIndicator()
                }
            } else if (d == null) {
                LiveryEmptyState(
                    message = errorMsg ?: "加载详情失败",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            } else {
                val local = localRecord
                val needsUpdate = local != null && d.bundleVersion > local.downloadedVersion
                val isOriginalFictional = d.category == "fictional" && d.isOriginal
                val itemByKey = remember(d.items) {
                    d.items.associateBy { LiveryConstants.slotKey(it.era, it.teamId, it.slotType) }
                }
                val (isCrossEra, previewTeams) = remember(d.items) {
                    resolvePopulatedPreviewTeams(
                        d.items.map { it.era to it.teamId }.toSet(),
                    )
                }
                val contributorsText = d.contributors.ifEmpty { listOf(d.ownerUsername) }.joinToString("、")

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
                                                    localRecord = r.data.record
                                                    detail = detail?.copy(
                                                        bundleVersion = maxOf(detail?.bundleVersion ?: 1L, r.data.record.downloadedVersion),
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

                    items(previewTeams, key = { "${it.era}_${it.teamId}" }) { team ->
                        val headerTitle = if (isCrossEra) {
                            "${team.teamName} · ${LiveryConstants.eraShortName(team.era)}"
                        } else {
                            team.teamName
                        }
                        val teamSlotTypes = remember(d.items, team) {
                            LIVERY_SLOT_ORDER.filter {
                                itemByKey.containsKey(LiveryConstants.slotKey(team.era, team.teamId, it))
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
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    if (feedbackChoiceMounted && detail != null) {
        val d = detail!!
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
                    Text(
                        text = "如果你发现涂装存在异常问题，或者需要补充、更新，你可以在此反馈给审核员。请先仔细核对问题或确认对应资源真实存在，否则无效反馈将会面临处罚。若你拥有对应的涂装资源，建议直接编辑涂装，提交审核通过后你将成为贡献者。",
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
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
                            },
                        )
                    }
                }
            },
        )
    }

    if (feedbackInputMounted && detail != null) {
        val d = detail!!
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

    if (ownChoiceMounted && detail != null) {
        val d = detail!!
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
                    Text(
                        text = "您可以继续编辑并更新这套原创涂装，或直接将其从市场撤回下架（可选择保存到草稿或彻底删除）。",
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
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
                            },
                        )
                    }
                }
            },
        )
    }

    if (ownWithdrawMounted && detail != null) {
        val d = detail!!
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

    if (modChoiceMounted && detail != null) {
        val d = detail!!
        val isOrigChoice = d.category == "fictional" && d.isOriginal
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
                    Text(
                        text = if (isOrigChoice) {
                            "你可以直接向该原创涂装作者发送修改反馈，或对违规涂装进行审核裁决。"
                        } else {
                            "你可以直接编辑修改此常规/特殊涂装，或对其执行审核裁决（撤回下架 / 处罚）。"
                        },
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (isOrigChoice) {
                            TextButton(
                                text = "向作者反馈",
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
                                text = "编辑涂装",
                                modifier = Modifier.weight(1f),
                                onClick = {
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
                                },
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = "审核裁决",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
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
                    }
                }
            },
        )
    }

    if (modAuthorFbMounted && detail != null) {
        val d = detail!!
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
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "请说明需要作者核查或修改的内容（将直达原作者反馈中心）：",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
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

    if (modRulingMounted && detail != null) {
        val d = detail!!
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
                        text = "审核裁决",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (canPunish) {
                            OverlaySpinnerPreference(
                                items = remember { listOf("撤回下架", "违规处罚并下架").map { DropdownItem(it) } },
                                selectedIndex = modRulingActionIdx,
                                title = "处理方式",
                                onSelectedIndexChange = { modRulingActionIdx = it },
                                renderInRootScaffold = false,
                            )
                        } else {
                            Text(
                                text = if (!isOrigPack && d.isSoleContributorSelf) {
                                    "当前常规/特殊涂装全部槽位由您本人贡献，仅可执行撤回下架。"
                                } else {
                                    "该常规/特殊涂装包含多位贡献者（当前 ${d.uniqueContributorCount} 人），按规则仅可执行撤回下架，不对单一账号记罚。"
                                },
                                fontSize = 12.5.sp,
                                color = colorScheme.onSurfaceVariantSummary,
                            )
                        }

                        if (effectiveAction == "withdraw") {
                            if (!isOrigPack) {
                                Text(
                                    text = "选择撤回下架后槽位处理方式：",
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurface,
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(true to "保存到我的草稿", false to "彻底删除").forEach { (saveDraft, label) ->
                                        val selected = modRulingSaveToDraft == saveDraft
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (selected) colorScheme.primary.copy(alpha = 0.12f)
                                                    else colorScheme.secondaryContainer,
                                                )
                                                .clickable(enabled = !modRulingBusy) { modRulingSaveToDraft = saveDraft }
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = label,
                                                fontSize = 13.5.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (saveDraft) colorScheme.onSurface else Color(0xFFE53935),
                                            )
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = colorScheme.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = "撤回下架将直接移除该原创涂装并通知作者。",
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            TextField(
                                value = modRulingReason,
                                onValueChange = { modRulingReason = it },
                                label = "撤回说明（可选）",
                                singleLine = false,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            OverlaySpinnerPreference(
                                items = remember { LIVERY_PACK_RULING_PENALTY_LABELS.map { DropdownItem(it) } },
                                selectedIndex = modRulingPenaltyIdx,
                                title = "处罚方式",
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
                                    onSelectedIndexChange = { modRulingDaysIdx = it },
                                    renderInRootScaffold = false,
                                )
                            }
                            TextField(
                                value = modRulingReason,
                                onValueChange = { modRulingReason = it },
                                label = "下架及处罚原因（必填）",
                                singleLine = false,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    val canConfirm = !modRulingBusy && (effectiveAction == "withdraw" || modRulingReason.trim().isNotEmpty())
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
