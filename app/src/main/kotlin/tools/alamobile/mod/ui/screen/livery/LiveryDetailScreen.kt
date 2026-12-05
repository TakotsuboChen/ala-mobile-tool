package tools.alamobile.mod.ui.screen.livery

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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

    // 审核员针对他人原创涂装的“处理涂装”弹窗组：向作者反馈 / 审核裁决（下架并处罚）
    var modChoiceMounted by remember { mutableStateOf(false) }
    var modChoiceShow by remember { mutableStateOf(false) }
    var modAuthorFbMounted by remember { mutableStateOf(false) }
    var modAuthorFbShow by remember { mutableStateOf(false) }
    var modAuthorFbText by remember { mutableStateOf("") }
    var modAuthorFbBusy by remember { mutableStateOf(false) }
    var modRulingMounted by remember { mutableStateOf(false) }
    var modRulingShow by remember { mutableStateOf(false) }
    var modRulingPenaltyIdx by remember { mutableIntStateOf(1) }
    var modRulingDaysIdx by remember { mutableIntStateOf(0) }
    var modRulingReason by remember { mutableStateOf("") }
    var modRulingBusy by remember { mutableStateOf(false) }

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
                                Text(
                                    text = "下载次数：${d.downloadCount}    更新时间：${d.updatedAt}",
                                    fontSize = 12.5.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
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
                                                is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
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
                                        val modProcessOtherOriginal = d.isModerator && isOriginalFictional && !d.canOwnerEdit
                                        val canDirectEdit = (isOriginalFictional && d.canOwnerEdit) || (d.isModerator && !isOriginalFictional)
                                        when {
                                            canDirectEdit -> {
                                                TextButton(
                                                    text = "编辑涂装",
                                                    enabled = !downloading,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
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
                                            modProcessOtherOriginal -> {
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

    if (modChoiceMounted && detail != null) {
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
                        text = "你可以直接向该原创涂装作者发送修改反馈，或对违规涂装进行下架裁决与处罚。",
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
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
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = "审核裁决",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                modChoiceShow = false
                                modRulingPenaltyIdx = 1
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
        OverlayDialog(
            show = modRulingShow,
            onDismissRequest = { if (!modRulingBusy) modRulingShow = false },
            onDismissFinished = { modRulingMounted = false },
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "审核裁决",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "执行裁决将直接下架该涂装，并按所选处罚对作者记录违规：",
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
                    OverlaySpinnerPreference(
                        items = remember { LIVERY_PENALTY_KIND_LABELS.map { DropdownItem(it) } },
                        selectedIndex = modRulingPenaltyIdx,
                        title = "处罚方式",
                        onSelectedIndexChange = { modRulingPenaltyIdx = it },
                        renderInRootScaffold = false,
                    )
                    AnimatedVisibility(
                        visible = LIVERY_PENALTY_KIND_VALUES[modRulingPenaltyIdx] == "cooldown",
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
                            text = if (modRulingBusy) "执行中…" else "确认下架",
                            enabled = !modRulingBusy && modRulingReason.trim().isNotEmpty(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val pKind = LIVERY_PENALTY_KIND_VALUES[modRulingPenaltyIdx]
                                val pDays = if (pKind == "cooldown") COOLDOWN_DAY_OPTIONS[modRulingDaysIdx] else 0
                                scope.launch {
                                    modRulingBusy = true
                                    try {
                                        val r = withContext(Dispatchers.IO) {
                                            LiveryClient.modPackRuling(d.id, modRulingReason.trim(), pKind, pDays)
                                        }
                                        when (r) {
                                            is LiveryClient.Result.Ok -> {
                                                modRulingShow = false
                                                Toast.makeText(context, "已下架该涂装", Toast.LENGTH_SHORT).show()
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
}
