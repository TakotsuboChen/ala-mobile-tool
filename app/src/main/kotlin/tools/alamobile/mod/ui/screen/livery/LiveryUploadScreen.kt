package tools.alamobile.mod.ui.screen.livery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import tools.alamobile.mod.livery.CatalogSeason
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryItemDetail
import tools.alamobile.mod.livery.LiveryPermissions
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.LiveryTeamMeta
import tools.alamobile.mod.livery.MatchRealResponse
import tools.alamobile.mod.livery.MySubmissionInfo
import tools.alamobile.mod.livery.PackDetailResponse
import tools.alamobile.mod.livery.SlotFlagOverridePayload
import tools.alamobile.mod.livery.SubmissionProofImage
import tools.alamobile.mod.livery.SubmissionSlotPreview
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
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

private const val RESULT_KEY_UPLOAD_CHANGED = "livery_upload_changed"

internal data class LocalPickedSlotFile(
    val era: Int,
    val teamId: Int,
    val slotType: String,
    val pngBytes: ByteArray,
    val width: Int,
    val height: Int,
    val paintMetallic: Int,
    val finishMatte: Int,
    val previewBitmap: Bitmap? = null,
)

internal data class LocalPickedProofFile(
    val localId: String,
    val bytes: ByteArray,
    val mimeType: String,
    val fileName: String,
    val previewBitmap: Bitmap? = null,
)

internal class LiveryUploadComposerViewModel : ViewModel() {
    var seasons by mutableStateOf(LiveryConstants.BUILTIN_SEASONS)
    var editingSubmissionId by mutableStateOf<String?>(null)
    var targetPackId by mutableStateOf<String?>(null)
    // categoryIdx: -1=请选择, 0=real_regular, 1=real_special, 2=fictional
    var categoryIdx by mutableIntStateOf(-1)
    // copyrightIdx (虚构涂装): -1=请选择, 0=原创, 1=转载或放弃版权
    var copyrightIdx by mutableIntStateOf(-1)
    // fictionalKindIdx: -1=请选择, 0=pack, 1=single
    var fictionalKindIdx by mutableIntStateOf(-1)
    // eraIdx: -1=请选择, 0=主动空力(1), 1=地面效应(0)
    var eraIdx by mutableIntStateOf(-1)
    var yearIdx by mutableIntStateOf(-1)
    var gpIdx by mutableIntStateOf(-1)
    var customTitle by mutableStateOf("")
    var customDesc by mutableStateOf("")
    var reviewNote by mutableStateOf("")
    var editingEraTab by mutableIntStateOf(-1)
    var selectedTeamIdx by mutableIntStateOf(-1)

    var matchReal by mutableStateOf<MatchRealResponse?>(null)
    var existingPackLoaded by mutableStateOf(false)
    var loadedPackSnapshot by mutableStateOf<PackDetailResponse?>(null)
    var promptedExistingKey by mutableStateOf<String?>(null)

    val inheritedSlots = mutableStateMapOf<String, LiveryItemDetail>()
    val deletedInheritedKeys = mutableStateMapOf<String, Boolean>()
    val inheritedFlagOverrides = mutableStateMapOf<String, SlotFlagOverridePayload>()
    val remoteStagedSlots = mutableStateMapOf<String, SubmissionSlotPreview>()
    val localPickedFiles = mutableStateMapOf<String, LocalPickedSlotFile>()
    val localProofFiles = mutableStateListOf<LocalPickedProofFile>()
    val remoteProofFiles = mutableStateListOf<SubmissionProofImage>()
    val deletedRemoteProofIds = mutableStateListOf<String>()

    var prefillApplied by mutableStateOf(false)
    var initialLoaded by mutableStateOf(false)

    // 实时自动保存草稿与退出“是否保存”状态控制
    val draftSaveMutex = Mutex()
    var lastSyncedMetaSignature by mutableStateOf<String?>(null)
    val inFlightUploadJobs = java.util.Collections.synchronizedSet(mutableSetOf<Job>())
    var isPreExistingDraft by mutableStateOf(false)
    var hasLocalEdits by mutableStateOf(false)
    var draftExpiredError by mutableStateOf(false)
    var textAutoSaveJob: Job? = null

    fun syncSeasonIndices(seasonList: List<CatalogSeason>, year: Int?, gpId: Int?) {
        if (year == null) {
            yearIdx = -1
            gpIdx = -1
            return
        }
        val yIdx = seasonList.indexOfFirst { it.year == year }
        yearIdx = yIdx
        val gps = if (yIdx >= 0) seasonList[yIdx].gps else emptyList()
        gpIdx = if (gpId != null && yIdx >= 0) gps.indexOfFirst { it.id == gpId } else -1
    }

    fun ensurePrefill(
        prefillSubmissionId: String?,
        prefillTargetPackId: String?,
        prefillCategory: String?,
        prefillEra: Int?,
        prefillYear: Int?,
        prefillGpId: Int?,
    ) {
        if (prefillApplied) return
        prefillApplied = true
        editingSubmissionId = prefillSubmissionId
        targetPackId = prefillTargetPackId
        if (prefillSubmissionId != null || prefillTargetPackId != null || prefillCategory != null) {
            categoryIdx = when (prefillCategory) {
                "real_regular" -> 0
                "real_special" -> 1
                "fictional" -> 2
                else -> -1
            }
            if (prefillEra != null) {
                val initialEraIdx = if (prefillEra == LiveryConstants.ERA_GROUND_EFFECT) 1 else 0
                eraIdx = initialEraIdx
                editingEraTab = initialEraIdx
            }
            syncSeasonIndices(seasons, prefillYear, prefillGpId)
        }
    }

    fun applyLoadedPack(detail: PackDetailResponse, seasonList: List<CatalogSeason>, preserveUserEdits: Boolean = false) {
        targetPackId = detail.id
        loadedPackSnapshot = detail
        existingPackLoaded = true
        categoryIdx = when (detail.category) {
            "real_regular" -> 0
            "real_special" -> 1
            "fictional" -> 2
            else -> 2
        }
        fictionalKindIdx = if (detail.packKind == "single") 1 else 0
        copyrightIdx = if (detail.category == "fictional") {
            if (detail.isOriginal) 0 else 1
        } else {
            -1
        }
        val detEra = detail.era ?: detail.items.firstOrNull()?.era
        if (detEra != null) {
            val idx = if (detEra == LiveryConstants.ERA_GROUND_EFFECT) 1 else 0
            eraIdx = idx
            editingEraTab = idx
        }
        syncSeasonIndices(seasonList, detail.seasonYear, detail.gpId)

        inheritedSlots.clear()
        detail.items.forEach { item ->
            inheritedSlots[LiveryConstants.slotKey(item.era, item.teamId, item.slotType)] = item
        }

        if (!preserveUserEdits) {
            customTitle = detail.title
            customDesc = detail.description
            reviewNote = ""
            deletedInheritedKeys.clear()
            inheritedFlagOverrides.clear()
            localPickedFiles.clear()
            localProofFiles.clear()
            remoteProofFiles.clear()
            deletedRemoteProofIds.clear()
        }

        val activeEra = if (categoryIdx == 2 && fictionalKindIdx == 0) {
            if (editingEraTab == 1) LiveryConstants.ERA_GROUND_EFFECT else LiveryConstants.ERA_ACTIVE_AERO
        } else {
            if (eraIdx == 1) LiveryConstants.ERA_GROUND_EFFECT else LiveryConstants.ERA_ACTIVE_AERO
        }
        if (editingEraTab < 0) editingEraTab = if (activeEra == LiveryConstants.ERA_GROUND_EFFECT) 1 else 0
        val eraTeams = LiveryConstants.teamsForEra(activeEra)
        val firstPopulatedTeamId = detail.items.firstOrNull { it.era == activeEra }?.teamId
            ?: detail.items.firstOrNull()?.teamId
        if (detail.category == "fictional" && detail.packKind == "pack" && firstPopulatedTeamId != null) {
            val foundItem = detail.items.firstOrNull { it.teamId == firstPopulatedTeamId }
            if (foundItem != null) {
                editingEraTab = if (foundItem.era == LiveryConstants.ERA_GROUND_EFFECT) 1 else 0
            }
        }
        val finalEra = if (categoryIdx == 2 && fictionalKindIdx == 0) {
            if (editingEraTab == 1) LiveryConstants.ERA_GROUND_EFFECT else LiveryConstants.ERA_ACTIVE_AERO
        } else {
            if (eraIdx == 1) LiveryConstants.ERA_GROUND_EFFECT else LiveryConstants.ERA_ACTIVE_AERO
        }
        val finalTeams = LiveryConstants.teamsForEra(finalEra)
        val firstTeamIdx = if (firstPopulatedTeamId != null) {
            finalTeams.indexOfFirst { it.teamId == firstPopulatedTeamId }.let { if (it >= 0) it else 0 }
        } else {
            0
        }
        selectedTeamIdx = firstTeamIdx.coerceIn(0, (finalTeams.size - 1).coerceAtLeast(0))
    }

    override fun onCleared() {
        if (LiveryUploadPreviewBridge.activePayload?.vm === this) {
            LiveryUploadPreviewBridge.activePayload = null
        }
    }
}

internal data class LiveryUploadPreviewPayload(
    val vm: LiveryUploadComposerViewModel,
    val actionType: String,
    val targetPackId: String?,
    val category: String,
    val packKind: String,
    val isOriginal: Boolean,
    val eraForApi: Int?,
    val seasonYear: Int?,
    val gpId: Int?,
    val title: String,
    val description: String,
    val descriptionProvided: Boolean,
    val reviewNote: String,
    val requireUpdateNote: Boolean,
    val deletedSlotKeys: List<String>,
    val flagOverrides: List<SlotFlagOverridePayload>,
    val isCrossEra: Boolean,
    val previewTeams: List<LiveryTeamMeta>,
    val totalSlotCount: Int,
    val localPickedSnapshot: Map<String, LocalPickedSlotFile>,
    val remoteStagedSnapshot: Map<String, SubmissionSlotPreview>,
    val inheritedSnapshot: Map<String, LiveryItemDetail>,
    val localProofSnapshot: List<LocalPickedProofFile>,
    val remoteProofSnapshot: List<SubmissionProofImage>,
    val deletedProofIds: List<String>,
)

internal object LiveryUploadPreviewBridge {
    var activePayload: LiveryUploadPreviewPayload? = null
}

private fun decodePreviewThumbnail(
    bytes: ByteArray,
    width: Int,
    height: Int,
    maxDim: Int = 256,
): Bitmap? = try {
    var sampleSize = 1
    var curMax = maxOf(width, height)
    while (curMax / 2 >= maxDim) {
        sampleSize *= 2
        curMax /= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
} catch (_: Throwable) {
    null
}

private val UPLOAD_FILTER_LABELS = listOf("全部", "待审核", "审核中", "已上架", "打回待编辑", "草稿待提交", "草稿已失效", "违规已删除", "已撤回")
private val UPLOAD_FILTER_VALUES = listOf("all", "pending", "claimed", "approved", "rejected_editable", "draft", "draft_expired", "deleted_violation", "withdrawn")

@Composable
fun LiveryUploadScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    var permissions by remember { mutableStateOf(LiveryStore.currentPermissions()) }
    var submissions by remember { mutableStateOf<List<MySubmissionInfo>>(emptyList()) }
    var statusFilterIdx by remember { mutableIntStateOf(0) }
    var loadingList by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var actionBusyId by remember { mutableStateOf<String?>(null) }

    val filteredSubmissions = remember(submissions, statusFilterIdx) {
        val code = UPLOAD_FILTER_VALUES[statusFilterIdx]
        if (code == "all") submissions else submissions.filter { it.status == code }
    }

    suspend fun refreshList(showSpinner: Boolean = true) {
        if (showSpinner && submissions.isEmpty()) loadingList = true
        val catRes = withContext(Dispatchers.IO) { LiveryClient.fetchCatalog() }
        val loadedPerms = if (catRes is LiveryClient.Result.Ok) {
            permissions = catRes.data.permissions
            catRes.data.permissions
        } else {
            null
        }
        val subRes = withContext(Dispatchers.IO) { LiveryClient.fetchMySubmissions() }
        val loadedSubs = if (subRes is LiveryClient.Result.Ok) {
            submissions = subRes.data
            subRes.data
        } else {
            null
        }
        if (loadedPerms != null || loadedSubs != null) {
            withContext(Dispatchers.IO) {
                LiveryStore.markUploadNoticesSeen(
                    context = context,
                    submissions = loadedSubs,
                    permissions = loadedPerms ?: permissions.takeIf { it.banStatus != "active" },
                )
            }
        }
        loadingList = false
    }

    LaunchedEffect(Unit) {
        refreshList(showSpinner = true)
    }

    LaunchedEffect(Unit) {
        navigator.observeResult<Boolean>(RESULT_KEY_UPLOAD_CHANGED).collect { changed ->
            if (changed) {
                navigator.clearResult(RESULT_KEY_UPLOAD_CHANGED)
                refreshList(showSpinner = false)
            }
        }
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "上传涂装",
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
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (permissions.banStatus != "active") {
                        Toast.makeText(context, permissions.banMessage.ifBlank { "当前账号涂装上传权限受限" }, Toast.LENGTH_LONG).show()
                    } else {
                        navigator.push(Route.LiveryUploadComposer())
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "新增上传",
                    tint = colorScheme.onPrimary,
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Column(
            modifier = (if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    OverlaySpinnerPreference(
                        items = remember { UPLOAD_FILTER_LABELS.map { DropdownItem(text = it) } },
                        selectedIndex = statusFilterIdx,
                        title = "上传状态",
                        dialogButtonString = "取消",
                        onSelectedIndexChange = { statusFilterIdx = it },
                    )
                }
            }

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
                            refreshList(showSpinner = false)
                            isRefreshing = false
                        }
                    },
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
                            top = 4.dp,
                            bottom = innerPadding.calculateBottomPadding() + 88.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        overscrollEffect = null,
                    ) {
                        if (permissions.banStatus != "active" && permissions.banMessage.isNotBlank()) {
                            item(key = "ban_notice") {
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

                        if (loadingList && submissions.isEmpty()) {
                            item(key = "loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(emptyMinHeight),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    InfiniteProgressIndicator()
                                }
                            }
                        } else if (filteredSubmissions.isEmpty()) {
                            item(key = "empty") {
                                LiveryEmptyState(
                                    message = if (submissions.isEmpty()) {
                                        "暂无上传记录，点击右下角 + 发布作品"
                                    } else {
                                        "当前筛选条件下暂无上传记录"
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(emptyMinHeight),
                                )
                            }
                        } else {
                            items(filteredSubmissions, key = { it.id }) { sub ->
                                val (statusLabel, pillBg, pillFg) = when (sub.status) {
                                    "approved" -> Triple("已上架", Color(0xFF1B8A4E).copy(alpha = 0.16f), Color(0xFF1B8A4E))
                                    "pending" -> Triple("待审核", colorScheme.primary.copy(alpha = 0.14f), colorScheme.primary)
                                    "claimed" -> Triple("审核中", colorScheme.primary.copy(alpha = 0.14f), colorScheme.primary)
                                    "rejected_editable" -> Triple("打回待编辑", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
                                    "draft_expired" -> Triple("草稿已失效", colorScheme.error.copy(alpha = 0.14f), colorScheme.error)
                                    "deleted_violation" -> Triple("违规已删除", colorScheme.error.copy(alpha = 0.16f), colorScheme.error)
                                    "withdrawn" -> Triple("已撤回", colorScheme.surfaceVariant, colorScheme.onSurfaceVariantSummary)
                                    else -> Triple("草稿待提交", colorScheme.surfaceVariant, colorScheme.onSurfaceVariantSummary)
                                }
                                val targetPackIdVal = sub.targetPackId
                                val canTapDetail = sub.status == "approved" && !targetPackIdVal.isNullOrBlank()
                                val showThumbs = sub.status in setOf("draft", "rejected_editable", "pending", "claimed") ||
                                    (sub.status == "approved" && sub.isLatestVersion)
                                val previewUrls = if (showThumbs) {
                                    sub.previewUrls.ifEmpty {
                                        sub.slots.mapNotNull { it.previewUrl.takeIf { u -> u.isNotBlank() } }
                                    }
                                } else {
                                    emptyList()
                                }
                                val canWithdraw = sub.status == "draft" || sub.status == "pending" || sub.status == "rejected_editable"
                                val canReedit = sub.status == "draft" || sub.status == "pending" || sub.status == "rejected_editable"
                                val canUpdateOriginal = sub.status == "approved" &&
                                    sub.category == "fictional" &&
                                    sub.isOriginal &&
                                    sub.isLatestVersion &&
                                    !targetPackIdVal.isNullOrBlank()
                                val rowBusy = actionBusyId == sub.id

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (canTapDetail && !targetPackIdVal.isNullOrBlank()) {
                                                Modifier
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .clickable { navigator.push(Route.LiveryDetail(targetPackIdVal)) }
                                            } else {
                                                Modifier
                                            }
                                        ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = sub.title.ifBlank { "未命名涂装草稿" },
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f),
                                            )
                                            LiveryStatusPill(statusLabel, pillBg, pillFg)
                                        }
                                        Text(
                                            text = "提交时间：${sub.createdAt.ifBlank { sub.updatedAt }}",
                                            fontSize = 12.5.sp,
                                            color = colorScheme.onSurfaceVariantSummary,
                                        )
                                        if (previewUrls.isNotEmpty()) {
                                            LiveryPurePreviewStrip(urls = previewUrls)
                                        }
                                        if (sub.status == "rejected_editable" || sub.status == "deleted_violation") {
                                            if (sub.reviewReason.isNotBlank()) {
                                                val reasonLabel = if (sub.status == "deleted_violation") "违规原因" else "打回原因"
                                                Text(
                                                    text = "$reasonLabel：${sub.reviewReason}",
                                                    fontSize = 12.5.sp,
                                                    color = if (sub.status == "deleted_violation") colorScheme.error else colorScheme.onSurface,
                                                )
                                            }
                                            if (sub.status == "deleted_violation" && sub.penaltyKind != "none") {
                                                val penaltyDesc = when (sub.penaltyKind) {
                                                    "cooldown" -> "处罚：上传冷却 ${sub.penaltyDays} 天"
                                                    "livery_ban" -> "处罚：永久封禁涂装功能"
                                                    "paddock_ban" -> "处罚：全站封号"
                                                    else -> ""
                                                }
                                                if (penaltyDesc.isNotBlank()) {
                                                    Text(
                                                        text = penaltyDesc,
                                                        fontSize = 12.5.sp,
                                                        color = colorScheme.error,
                                                    )
                                                }
                                            }
                                        }
                                        if (canWithdraw || canReedit || canUpdateOriginal) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (canWithdraw) {
                                                    TextButton(
                                                        text = "撤回删除",
                                                        enabled = !rowBusy,
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            scope.launch {
                                                                actionBusyId = sub.id
                                                                val r = withContext(Dispatchers.IO) { LiveryClient.deleteSubmission(sub.id) }
                                                                actionBusyId = null
                                                                if (r is LiveryClient.Result.Ok) {
                                                                    Toast.makeText(context, "已撤回上传", Toast.LENGTH_SHORT).show()
                                                                    refreshList(showSpinner = false)
                                                                } else if (r is LiveryClient.Result.Err) {
                                                                    Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                                                    refreshList(showSpinner = false)
                                                                }
                                                            }
                                                        },
                                                    )
                                                }
                                                if (canReedit) {
                                                    TextButton(
                                                        text = "重新编辑",
                                                        enabled = !rowBusy,
                                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            if (permissions.banStatus != "active") {
                                                                Toast.makeText(context, permissions.banMessage.ifBlank { "当前账号涂装上传权限受限" }, Toast.LENGTH_LONG).show()
                                                                return@TextButton
                                                            }
                                                            if (sub.status == "pending") {
                                                                scope.launch {
                                                                    actionBusyId = sub.id
                                                                    val r = withContext(Dispatchers.IO) { LiveryClient.reopenSubmission(sub.id) }
                                                                    actionBusyId = null
                                                                    when (r) {
                                                                        is LiveryClient.Result.Ok -> {
                                                                            refreshList(showSpinner = false)
                                                                            navigator.push(
                                                                                Route.LiveryUploadComposer(
                                                                                    prefillSubmissionId = sub.id,
                                                                                    prefillTargetPackId = sub.targetPackId,
                                                                                    prefillCategory = sub.category,
                                                                                    prefillEra = sub.era,
                                                                                    prefillYear = sub.seasonYear,
                                                                                    prefillGpId = sub.gpId,
                                                                                )
                                                                            )
                                                                        }
                                                                        is LiveryClient.Result.Err -> {
                                                                            Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                                                            refreshList(showSpinner = false)
                                                                        }
                                                                    }
                                                                }
                                                            } else {
                                                                navigator.push(
                                                                    Route.LiveryUploadComposer(
                                                                        prefillSubmissionId = sub.id,
                                                                        prefillTargetPackId = sub.targetPackId,
                                                                        prefillCategory = sub.category,
                                                                        prefillEra = sub.era,
                                                                        prefillYear = sub.seasonYear,
                                                                        prefillGpId = sub.gpId,
                                                                    )
                                                                )
                                                            }
                                                        },
                                                    )
                                                }
                                                if (canUpdateOriginal) {
                                                    TextButton(
                                                        text = "编辑更新",
                                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            if (permissions.banStatus != "active") {
                                                                Toast.makeText(context, permissions.banMessage.ifBlank { "当前账号涂装上传权限受限" }, Toast.LENGTH_LONG).show()
                                                            } else {
                                                                navigator.push(
                                                                    Route.LiveryUploadComposer(
                                                                        prefillTargetPackId = sub.targetPackId,
                                                                        prefillCategory = sub.category,
                                                                        prefillEra = sub.era,
                                                                    )
                                                                )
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
}

@Composable
fun LiveryUploadComposerScreen(
    prefillSubmissionId: String? = null,
    prefillTargetPackId: String? = null,
    prefillCategory: String? = null,
    prefillEra: Int? = null,
    prefillYear: Int? = null,
    prefillGpId: Int? = null,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    val vm: LiveryUploadComposerViewModel = viewModel { LiveryUploadComposerViewModel() }
    vm.ensurePrefill(
        prefillSubmissionId = prefillSubmissionId,
        prefillTargetPackId = prefillTargetPackId,
        prefillCategory = prefillCategory,
        prefillEra = prefillEra,
        prefillYear = prefillYear,
        prefillGpId = prefillGpId,
    )

    var pickerTrigger by remember { mutableIntStateOf(0) }
    var pendingPickTarget by remember { mutableStateOf<Triple<Int, Int, String>?>(null) }
    var proofPickerTrigger by remember { mutableIntStateOf(0) }
    var viewingProofUrl by remember { mutableStateOf<String?>(null) }
    var proofDialogMounted by remember { mutableStateOf(false) }
    var proofDialogShow by remember { mutableStateOf(false) }

    var existingDialogMounted by remember { mutableStateOf(false) }
    var existingDialogShow by remember { mutableStateOf(false) }
    var existingDialogBtnText by remember { mutableStateOf("载入套装") }
    var existingDialogNeedsDownload by remember { mutableStateOf(false) }
    var loadingExistingPack by remember { mutableStateOf(false) }
    var loadExistingProgress by remember { mutableStateOf("") }
    var exitDialogMounted by remember { mutableStateOf(false) }
    var exitDialogShow by remember { mutableStateOf(false) }
    var exitBusy by remember { mutableStateOf(false) }

    fun selectedCategory(): String = when (vm.categoryIdx) {
        0 -> "real_regular"
        1 -> "real_special"
        2 -> "fictional"
        else -> ""
    }

    fun selectedEra(): Int? = when (vm.eraIdx) {
        0 -> LiveryConstants.ERA_ACTIVE_AERO
        1 -> LiveryConstants.ERA_GROUND_EFFECT
        else -> null
    }

    suspend fun loadAndApplyExistingPack(packId: String, needDownload: Boolean): Boolean {
        loadingExistingPack = true
        loadExistingProgress = ""
        if (needDownload) {
            val dlRes = withContext(Dispatchers.IO) {
                LiveryClient.downloadPackToLocal(context, packId) { done, tot ->
                    loadExistingProgress = "$done/$tot"
                }
            }
            if (dlRes is LiveryClient.Result.Err) {
                loadingExistingPack = false
                loadExistingProgress = ""
                Toast.makeText(context, dlRes.message, Toast.LENGTH_LONG).show()
                return false
            }
        }
        val detailRes = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(packId) }
        loadingExistingPack = false
        loadExistingProgress = ""
        return when (detailRes) {
            is LiveryClient.Result.Ok -> {
                vm.applyLoadedPack(detailRes.data, vm.seasons, preserveUserEdits = false)
                true
            }
            is LiveryClient.Result.Err -> {
                Toast.makeText(context, detailRes.message, Toast.LENGTH_LONG).show()
                false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (vm.initialLoaded) return@LaunchedEffect
        val catRes = withContext(Dispatchers.IO) { LiveryClient.fetchCatalog() }
        val loadedSeasons = if (catRes is LiveryClient.Result.Ok) {
            vm.seasons = catRes.data.seasons
            catRes.data.seasons
        } else {
            vm.seasons
        }
        vm.syncSeasonIndices(loadedSeasons, prefillYear, prefillGpId)

        if (prefillSubmissionId != null) {
            val subRes = withContext(Dispatchers.IO) { LiveryClient.fetchMySubmissions() }
            if (subRes is LiveryClient.Result.Ok) {
                val found = subRes.data.firstOrNull { it.id == prefillSubmissionId }
                if (found == null || found.status == "draft_expired") {
                    Toast.makeText(context, "该涂装在市场已发生变更，草稿已失效", Toast.LENGTH_LONG).show()
                    navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                    return@LaunchedEffect
                }
                val begRes = withContext(Dispatchers.IO) { LiveryClient.beginDraftEdit(found.id) }
                if (begRes is LiveryClient.Result.Err) {
                    Toast.makeText(context, begRes.message, Toast.LENGTH_LONG).show()
                    navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                    return@LaunchedEffect
                }
                vm.isPreExistingDraft = true
                if (!found.targetPackId.isNullOrBlank()) {
                    val packRes = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(found.targetPackId) }
                    if (packRes is LiveryClient.Result.Ok) {
                        vm.applyLoadedPack(packRes.data, loadedSeasons, preserveUserEdits = true)
                    }
                }
                vm.editingSubmissionId = found.id
                vm.targetPackId = found.targetPackId
                vm.categoryIdx = when (found.category) {
                    "real_regular" -> 0
                    "real_special" -> 1
                    else -> 2
                }
                vm.fictionalKindIdx = if (found.packKind == "single") 1 else 0
                vm.copyrightIdx = if (found.category == "fictional") {
                    if (found.isOriginal) 0 else 1
                } else {
                    -1
                }
                vm.localProofFiles.clear()
                vm.remoteProofFiles.clear()
                vm.remoteProofFiles.addAll(found.proofs)
                vm.deletedRemoteProofIds.clear()
                val fEra = found.era ?: found.slots.firstOrNull()?.era
                if (fEra != null) {
                    val idx = if (fEra == LiveryConstants.ERA_GROUND_EFFECT) 1 else 0
                    vm.eraIdx = idx
                    vm.editingEraTab = idx
                }
                vm.syncSeasonIndices(loadedSeasons, found.seasonYear, found.gpId)
                vm.customTitle = found.title
                vm.customDesc = found.description
                vm.reviewNote = found.reviewNote
                vm.deletedInheritedKeys.clear()
                found.deletedSlotKeys.forEach { vm.deletedInheritedKeys[it] = true }
                vm.inheritedFlagOverrides.clear()
                found.flagOverrides.forEach { vm.inheritedFlagOverrides[it.slotKey] = it }
                vm.remoteStagedSlots.clear()
                found.slots.forEach {
                    vm.remoteStagedSlots[it.slotKey] = it
                    vm.deletedInheritedKeys.remove(it.slotKey)
                }
                val firstTeamId = found.slots.firstOrNull()?.teamId
                    ?: vm.loadedPackSnapshot?.items?.firstOrNull()?.teamId
                val activeEra = if (vm.categoryIdx == 2 && vm.fictionalKindIdx == 0) {
                    if (vm.editingEraTab == 1) LiveryConstants.ERA_GROUND_EFFECT else LiveryConstants.ERA_ACTIVE_AERO
                } else {
                    if (vm.eraIdx == 1) LiveryConstants.ERA_GROUND_EFFECT else LiveryConstants.ERA_ACTIVE_AERO
                }
                val eTeams = LiveryConstants.teamsForEra(activeEra)
                vm.selectedTeamIdx = if (firstTeamId != null) {
                    eTeams.indexOfFirst { it.teamId == firstTeamId }.let { if (it >= 0) it else 0 }
                } else {
                    0
                }
                vm.existingPackLoaded = found.targetPackId != null
            }
        } else if (prefillTargetPackId != null) {
            val packRes = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(prefillTargetPackId) }
            if (packRes is LiveryClient.Result.Ok) {
                vm.applyLoadedPack(packRes.data, loadedSeasons, preserveUserEdits = false)
            }
        }
        vm.initialLoaded = true
    }

    // Re-query canonical real pack state whenever category/year/gp/era changes.
    val curSeason: CatalogSeason? = vm.seasons.getOrNull(vm.yearIdx)
    val curGp = curSeason?.gps?.getOrNull(vm.gpIdx)

    fun refreshExistingPromptButton(m: MatchRealResponse?, localDownloads: List<tools.alamobile.mod.livery.DownloadedPackRecord>? = null) {
        val existingId = m?.existingPackId
        if (m == null || !m.exists || existingId.isNullOrBlank()) return
        val local = (localDownloads ?: LiveryStore.loadDownloads(context)).firstOrNull { it.packId == existingId }
        when {
            local == null -> {
                existingDialogBtnText = "下载并载入"
                existingDialogNeedsDownload = true
            }
            m.bundleVersion > local.downloadedVersion -> {
                existingDialogBtnText = "更新并载入"
                existingDialogNeedsDownload = true
            }
            else -> {
                existingDialogBtnText = "载入套装"
                existingDialogNeedsDownload = false
            }
        }
    }

    fun openExistingPackDialog() {
        val m = vm.matchReal
        scope.launch {
            val localList = withContext(Dispatchers.IO) { LiveryStore.loadDownloads(context) }
            refreshExistingPromptButton(m, localList)
            existingDialogMounted = true
            existingDialogShow = true
        }
    }

    LaunchedEffect(vm.categoryIdx, vm.eraIdx, vm.yearIdx, vm.gpIdx, vm.seasons, vm.initialLoaded) {
        if (!vm.initialLoaded) return@LaunchedEffect
        val catNow = selectedCategory()
        val eraNow = selectedEra()
        if ((catNow != "real_regular" && catNow != "real_special") || eraNow == null || curSeason == null) {
            vm.matchReal = null
            if (prefillTargetPackId == null && vm.editingSubmissionId == null && !vm.existingPackLoaded) {
                vm.targetPackId = null
            }
            return@LaunchedEffect
        }
        if (catNow == "real_special" && (curGp == null || curGp.id <= 0)) {
            vm.matchReal = null
            return@LaunchedEffect
        }
        if (vm.existingPackLoaded || prefillTargetPackId != null || vm.editingSubmissionId != null) {
            return@LaunchedEffect
        }

        val classKey = "$catNow:$eraNow:${curSeason.year}:${if (catNow == "real_special") curGp?.id ?: 0 else 0}"
        val (r, localList) = withContext(Dispatchers.IO) {
            val matchRes = LiveryClient.matchRealPack(
                category = catNow,
                year = curSeason.year,
                era = eraNow,
                gpId = if (catNow == "real_special") curGp?.id else null,
            )
            matchRes to LiveryStore.loadDownloads(context)
        }
        if (r is LiveryClient.Result.Ok) {
            vm.matchReal = r.data
            if (r.data.exists && !r.data.existingPackId.isNullOrBlank()) {
                refreshExistingPromptButton(r.data, localList)
                if (vm.promptedExistingKey != classKey) {
                    vm.promptedExistingKey = classKey
                    existingDialogMounted = true
                    existingDialogShow = true
                }
            }
        } else {
            vm.matchReal = null
        }
    }

    val cat = selectedCategory()
    val lockedEra = selectedEra()
    val allowMixEra = cat == "fictional" && vm.fictionalKindIdx == 0
    val metadataLocked = prefillSubmissionId != null || prefillTargetPackId != null || vm.existingPackLoaded
    val classificationComplete = when (cat) {
        "real_regular" -> lockedEra != null && curSeason != null
        "real_special" -> lockedEra != null && curSeason != null && curGp != null && curGp.id > 0
        "fictional" -> vm.copyrightIdx in 0..1 && (vm.fictionalKindIdx == 0 || (vm.fictionalKindIdx == 1 && lockedEra != null))
        else -> false
    }
    val blockedByExistingPack = vm.matchReal?.exists == true &&
        !vm.existingPackLoaded &&
        vm.editingSubmissionId == null &&
        prefillTargetPackId == null

    val activeEditEra: Int? = if (allowMixEra) {
        when (vm.editingEraTab) {
            0 -> LiveryConstants.ERA_ACTIVE_AERO
            1 -> LiveryConstants.ERA_GROUND_EFFECT
            else -> null
        }
    } else {
        lockedEra
    }
    val teams = remember(activeEditEra) {
        if (activeEditEra != null) LiveryConstants.teamsForEra(activeEditEra) else emptyList()
    }
    val safeTeamIdx = if (vm.selectedTeamIdx in teams.indices) vm.selectedTeamIdx else -1
    val curTeam = teams.getOrNull(safeTeamIdx)

    val autoRealTitle = if ((cat == "real_regular" || cat == "real_special") && curSeason != null && (cat == "real_regular" || curGp != null)) {
        LiveryConstants.standardRealTitle(
            category = cat,
            year = curSeason.year,
            gpName = curGp?.gpName ?: "",
        )
    } else {
        ""
    }
    val activeInheritedKeys = vm.inheritedSlots.keys.filter { it !in vm.deletedInheritedKeys }
    val allKeys = (activeInheritedKeys + vm.remoteStagedSlots.keys + vm.localPickedFiles.keys).toSet()
    val awaitingPrefill = !vm.initialLoaded && (prefillSubmissionId != null || prefillTargetPackId != null)

    suspend fun saveDraftMetadataLocked(skipIfUnchanged: Boolean = false): String? {
        val catNow = selectedCategory()
        val eraNow = selectedEra()
        val allowMix = catNow == "fictional" && vm.fictionalKindIdx == 0
        val clsComplete = when (catNow) {
            "real_regular" -> eraNow != null && curSeason != null
            "real_special" -> eraNow != null && curSeason != null && curGp != null && curGp.id > 0
            "fictional" -> vm.copyrightIdx in 0..1 && (vm.fictionalKindIdx == 0 || (vm.fictionalKindIdx == 1 && eraNow != null))
            else -> false
        }
        if (!clsComplete || blockedByExistingPack) return vm.editingSubmissionId

        val effTitle = if (catNow == "fictional") vm.customTitle.trim() else autoRealTitle
        val effAction = when {
            vm.targetPackId != null -> if (catNow == "fictional") "update_item" else "merge_pack"
            else -> "create_pack"
        }
        val effPackKind = when (catNow) {
            "real_regular", "real_special" -> "pack"
            else -> if (vm.fictionalKindIdx == 0) "pack" else "single"
        }
        val activeSnap = vm.inheritedSlots.filterKeys {
            it !in vm.deletedInheritedKeys &&
                it !in vm.localPickedFiles &&
                it !in vm.remoteStagedSlots
        }
        val cleanDeletes = vm.deletedInheritedKeys.keys.filter {
            it in vm.inheritedSlots &&
                it !in vm.localPickedFiles &&
                it !in vm.remoteStagedSlots
        }
        val cleanFlags = vm.inheritedFlagOverrides.values.filter { it.slotKey in activeSnap }

        val metaSig = buildString(128) {
            append(vm.targetPackId ?: "").append('|')
            append(effAction).append('|').append(effPackKind).append('|')
            append(catNow).append('|').append(eraNow ?: -1).append('|')
            append(curSeason?.year ?: -1).append('|').append(curGp?.id ?: -1).append('|')
            append(vm.copyrightIdx).append('|').append(effTitle).append('|')
            append(vm.customDesc.trim()).append('|').append(vm.reviewNote.trim()).append('|')
            append(cleanDeletes.sorted().joinToString(",")).append('|')
            append(cleanFlags.sortedBy { it.slotKey }.joinToString(",") { "${it.slotKey}:${it.paintMetallic}:${it.finishMatte}" })
        }
        if (skipIfUnchanged && vm.editingSubmissionId != null && vm.lastSyncedMetaSignature == metaSig) {
            return vm.editingSubmissionId
        }

        val res = withContext(Dispatchers.IO) {
            LiveryClient.createOrUpdateDraft(
                submissionId = vm.editingSubmissionId,
                actionType = effAction,
                targetPackId = vm.targetPackId,
                category = catNow,
                packKind = effPackKind,
                era = if (allowMix) null else eraNow,
                seasonYear = if (catNow != "fictional") curSeason?.year else null,
                gpId = if (catNow == "real_special") curGp?.id else null,
                title = effTitle,
                description = vm.customDesc.trim(),
                descriptionProvided = true,
                reviewNote = vm.reviewNote.trim(),
                requireUpdateNote = vm.targetPackId != null,
                isOriginal = catNow == "fictional" && vm.copyrightIdx == 0,
                deletedSlotKeys = cleanDeletes,
                flagOverrides = cleanFlags,
            )
        }
        return when (res) {
            is LiveryClient.Result.Ok -> {
                vm.editingSubmissionId = res.data.submissionId
                vm.lastSyncedMetaSignature = metaSig
                res.data.submissionId
            }
            is LiveryClient.Result.Err -> {
                if (res.code == 409 || res.code == 410 || res.message.contains("失效")) {
                    vm.draftExpiredError = true
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                }
                null
            }
        }
    }

    fun triggerImmediateDraftSync(
        skipMetaIfUnchanged: Boolean = false,
        block: suspend (sid: String) -> Unit = {},
    ) {
        vm.hasLocalEdits = true
        vm.textAutoSaveJob?.cancel()
        val job = scope.launch {
            // 仅序列化草稿创建与元数据同步；若 sid 已存在且元数据未改则零延迟跳过元数据网络请求，立即并发传图。
            val sid = vm.draftSaveMutex.withLock { saveDraftMetadataLocked(skipIfUnchanged = skipMetaIfUnchanged) }
            if (sid != null) {
                block(sid)
            }
            if (vm.draftExpiredError) {
                navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
            }
        }
        vm.inFlightUploadJobs.add(job)
        job.invokeOnCompletion { vm.inFlightUploadJobs.remove(job) }
    }

    fun scheduleTextDraftSync() {
        vm.hasLocalEdits = true
        vm.textAutoSaveJob?.cancel()
        vm.textAutoSaveJob = scope.launch {
            delay(700)
            vm.draftSaveMutex.withLock {
                saveDraftMetadataLocked()
            }
            if (vm.draftExpiredError) {
                navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
            }
        }
    }

    fun handleComposerExit() {
        if (exitBusy) return
        if (vm.hasLocalEdits || (!vm.isPreExistingDraft && vm.editingSubmissionId != null)) {
            exitDialogMounted = true
            exitDialogShow = true
        } else if (vm.isPreExistingDraft && vm.editingSubmissionId != null) {
            val sid = vm.editingSubmissionId!!
            scope.launch {
                exitBusy = true
                try {
                    withContext(Dispatchers.IO) { LiveryClient.commitDraftEdit(sid) }
                } finally {
                    exitBusy = false
                }
                navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
            }
        } else {
            navigator.pop()
        }
    }

    BackHandler(enabled = !exitBusy) {
        handleComposerExit()
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = if (vm.targetPackId != null) "编辑涂装" else "上传涂装",
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            modifier = Modifier
                                .padding(12.dp)
                                .clickable { handleComposerExit() },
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
            if (awaitingPrefill) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    InfiniteProgressIndicator()
                }
            } else {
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
                        bottom = innerPadding.calculateBottomPadding() + 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    overscrollEffect = null,
                ) {
                    item {
                        SmallTitle(
                            text = "分类与规范配置",
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        )
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                LiveryWideValueDropdownRow(
                                    title = "涂装分类",
                                    items = listOf("现实涂装 · 常规涂装", "现实涂装 · 分站特殊涂装", "虚构涂装"),
                                    selectedIndex = vm.categoryIdx,
                                    placeholder = "请选择",
                                    enabled = !metadataLocked,
                                    onSelectedIndexChange = {
                                        if (vm.categoryIdx != it) {
                                            vm.categoryIdx = it
                                            vm.copyrightIdx = -1
                                            vm.fictionalKindIdx = -1
                                            vm.eraIdx = -1
                                            vm.yearIdx = -1
                                            vm.gpIdx = -1
                                            vm.editingEraTab = -1
                                            vm.selectedTeamIdx = -1
                                            vm.matchReal = null
                                            vm.promptedExistingKey = null
                                            vm.localPickedFiles.clear()
                                            vm.localProofFiles.clear()
                                            vm.remoteProofFiles.clear()
                                            vm.deletedRemoteProofIds.clear()
                                        }
                                    },
                                )
                                AnimatedVisibility(
                                    visible = cat == "fictional",
                                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        LiveryWideValueDropdownRow(
                                            title = "上传形态",
                                            items = listOf("套装", "单张"),
                                            selectedIndex = vm.fictionalKindIdx,
                                            placeholder = "请选择",
                                            enabled = !metadataLocked,
                                            onSelectedIndexChange = {
                                                if (vm.fictionalKindIdx != it) {
                                                    vm.fictionalKindIdx = it
                                                    vm.eraIdx = -1
                                                    vm.editingEraTab = -1
                                                    vm.selectedTeamIdx = -1
                                                    vm.localPickedFiles.clear()
                                                }
                                            },
                                        )
                                        LiveryWideValueDropdownRow(
                                            title = "版权声明",
                                            items = listOf("原创", "转载或放弃版权"),
                                            selectedIndex = vm.copyrightIdx,
                                            placeholder = "请选择",
                                            enabled = !metadataLocked,
                                            onSelectedIndexChange = {
                                                if (vm.copyrightIdx != it) {
                                                    vm.copyrightIdx = it
                                                    if (it == 1) {
                                                        vm.remoteProofFiles.forEach { rp ->
                                                            if (rp.id !in vm.deletedRemoteProofIds) {
                                                                vm.deletedRemoteProofIds.add(rp.id)
                                                            }
                                                        }
                                                        vm.remoteProofFiles.clear()
                                                        vm.localProofFiles.clear()
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                                AnimatedVisibility(
                                    visible = cat == "real_regular" || cat == "real_special" || (cat == "fictional" && vm.fictionalKindIdx == 1),
                                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                ) {
                                    LiveryWideValueDropdownRow(
                                        title = "车型时代",
                                        items = listOf("主动空力车型", "地面效应车型"),
                                        selectedIndex = vm.eraIdx,
                                        placeholder = "请选择",
                                        enabled = !metadataLocked,
                                        onSelectedIndexChange = {
                                            if (vm.eraIdx != it) {
                                                vm.eraIdx = it
                                                vm.editingEraTab = it
                                                vm.selectedTeamIdx = -1
                                                vm.localPickedFiles.clear()
                                            }
                                        },
                                    )
                                }
                                AnimatedVisibility(
                                    visible = cat == "real_regular" || cat == "real_special",
                                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        LiveryWideValueDropdownRow(
                                            title = "赛季年份",
                                            items = vm.seasons.map { "${it.year} 赛季" },
                                            selectedIndex = if (vm.yearIdx in vm.seasons.indices) vm.yearIdx else -1,
                                            placeholder = "请选择",
                                            maxHeight = 360.dp,
                                            enabled = !metadataLocked,
                                            onSelectedIndexChange = {
                                                if (vm.yearIdx != it) {
                                                    vm.yearIdx = it
                                                    vm.gpIdx = -1
                                                }
                                            },
                                        )
                                        AnimatedVisibility(
                                            visible = cat == "real_special" && curSeason != null,
                                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                        ) {
                                            curSeason?.let { season ->
                                                LiveryWideValueDropdownRow(
                                                    title = "官方大奖赛",
                                                    items = season.gps.map { it.gpName },
                                                    selectedIndex = if (vm.gpIdx in season.gps.indices) vm.gpIdx else -1,
                                                    placeholder = "请选择",
                                                    maxHeight = 360.dp,
                                                    enabled = !metadataLocked,
                                                    onSelectedIndexChange = { vm.gpIdx = it },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Auto title or custom fictional title + description & note / update note
                    item {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .padding(14.dp)
                                        .animateContentSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (cat == "real_regular" || cat == "real_special") {
                                        Text("自动生成标题", fontSize = 12.sp, color = colorScheme.onSurfaceVariantSummary)
                                        Text(
                                            text = autoRealTitle.ifBlank { "请先完成上方分类选择" },
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (autoRealTitle.isNotBlank()) colorScheme.onSurface else colorScheme.onSurfaceVariantSummary,
                                        )
                                    } else if (cat == "fictional") {
                                        TextField(
                                            value = vm.customTitle,
                                            onValueChange = {
                                                vm.customTitle = it
                                                scheduleTextDraftSync()
                                            },
                                            label = "自定义标题（2–48 字）",
                                            singleLine = true,
                                            enabled = !blockedByExistingPack,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    TextField(
                                        value = vm.customDesc,
                                        onValueChange = {
                                            vm.customDesc = it
                                            scheduleTextDraftSync()
                                        },
                                        label = "简介（可选）",
                                        enabled = !blockedByExistingPack,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    TextField(
                                        value = vm.reviewNote,
                                        onValueChange = {
                                            vm.reviewNote = it
                                            scheduleTextDraftSync()
                                        },
                                        label = if (vm.targetPackId != null) "更新说明（必填）" else "备注（可选，仅用于审核）",
                                        enabled = !blockedByExistingPack,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            if (blockedByExistingPack) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { openExistingPackDialog() },
                                        ),
                                )
                            }
                        }
                    }

                    item {
                        AnimatedVisibility(
                            visible = cat == "fictional" && vm.copyrightIdx == 0 && vm.targetPackId == null,
                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                        ) {
                            val totalProofCount = vm.remoteProofFiles.size + vm.localProofFiles.size
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = "原创作品证明",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colorScheme.onSurface,
                                            )
                                            Text(
                                                text = if (vm.targetPackId == null) {
                                                    "请提供工程文件截图（1–6 张）"
                                                } else {
                                                    "可补充工程文件截图（更新时可选，最多 6 张）"
                                                },
                                                fontSize = 12.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                        }
                                        TextButton(
                                            text = "添加图片",
                                            enabled = totalProofCount < 6,
                                            minWidth = 0.dp,
                                            minHeight = 36.dp,
                                            insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            colors = ButtonDefaults.textButtonColorsPrimary(),
                                            onClick = { proofPickerTrigger++ },
                                        )
                                    }
                                    if (vm.remoteProofFiles.isNotEmpty() || vm.localProofFiles.isNotEmpty()) {
                                        Spacer(Modifier.height(10.dp))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            vm.remoteProofFiles.forEach { rp ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(76.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(colorScheme.secondaryContainer)
                                                        .clickable {
                                                            viewingProofUrl = rp.fullUrl
                                                            proofDialogMounted = true
                                                            proofDialogShow = true
                                                        },
                                                ) {
                                                    LiveryPreviewImage(
                                                        url = rp.thumbUrl,
                                                        requiresAuth = true,
                                                        modifier = Modifier.fillMaxSize(),
                                                        cornerRadius = 10.dp,
                                                        contentDescription = "原创证明",
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(4.dp)
                                                            .size(20.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.Black.copy(alpha = 0.62f))
                                                            .clickable {
                                                                vm.remoteProofFiles.removeAll { it.id == rp.id }
                                                                if (rp.id !in vm.deletedRemoteProofIds) {
                                                                    vm.deletedRemoteProofIds.add(rp.id)
                                                                }
                                                                triggerImmediateDraftSync { sid ->
                                                                    val delRes = withContext(Dispatchers.IO) { LiveryClient.deleteProofImage(sid, rp.id) }
                                                                    if (delRes is LiveryClient.Result.Ok || (delRes is LiveryClient.Result.Err && delRes.code == 404)) {
                                                                        vm.deletedRemoteProofIds.remove(rp.id)
                                                                    }
                                                                }
                                                            },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Close,
                                                            contentDescription = "移除",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(12.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            vm.localProofFiles.forEach { lp ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(76.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(colorScheme.secondaryContainer),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    val bmp = lp.previewBitmap
                                                    if (bmp != null) {
                                                        Image(
                                                            bitmap = bmp.asImageBitmap(),
                                                            contentDescription = "原创证明",
                                                            modifier = Modifier.fillMaxSize(),
                                                            contentScale = ContentScale.Crop,
                                                        )
                                                    } else {
                                                        Text(
                                                            text = "已选择",
                                                            fontSize = 11.sp,
                                                            color = colorScheme.onSurfaceVariantSummary,
                                                        )
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(4.dp)
                                                            .size(20.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.Black.copy(alpha = 0.62f))
                                                            .clickable {
                                                                vm.localProofFiles.removeAll { it.localId == lp.localId }
                                                            },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Close,
                                                            contentDescription = "移除",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(12.dp),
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

                    // Team & slot selection
                    item {
                        SmallTitle(
                            text = "选择车队与对应槽位图片",
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        )
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    AnimatedVisibility(
                                        visible = allowMixEra,
                                        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                    ) {
                                        LiveryWideValueDropdownRow(
                                            title = "车型时代",
                                            items = listOf("主动空力车型", "地面效应车型"),
                                            selectedIndex = vm.editingEraTab,
                                            placeholder = "请选择",
                                            onSelectedIndexChange = {
                                                if (vm.editingEraTab != it) {
                                                    vm.editingEraTab = it
                                                    vm.selectedTeamIdx = -1
                                                }
                                            },
                                        )
                                    }
                                    val resolvedEraForCount = activeEditEra ?: LiveryConstants.ERA_ACTIVE_AERO
                                    LiveryWideValueDropdownRow(
                                        title = "车队",
                                        items = teams.map { t ->
                                            val teamCount = listOf(
                                                LiveryConstants.SLOT_LIVERY,
                                                LiveryConstants.SLOT_SUIT,
                                                LiveryConstants.SLOT_HELMET_1,
                                                LiveryConstants.SLOT_HELMET_2,
                                            ).count { s -> LiveryConstants.slotKey(resolvedEraForCount, t.teamId, s) in allKeys }
                                            if (teamCount > 0) "${t.teamName}（已选 $teamCount/4）" else t.teamName
                                        },
                                        selectedIndex = safeTeamIdx,
                                        placeholder = "请选择",
                                        enabled = teams.isNotEmpty() && !blockedByExistingPack,
                                        onSelectedIndexChange = { vm.selectedTeamIdx = it },
                                    )
                                }
                            }
                            if (blockedByExistingPack) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { openExistingPackDialog() },
                                        ),
                                )
                            }
                        }
                    }

                    if (curTeam != null && activeEditEra != null) {
                        val slotRows = listOf(
                            listOf(LiveryConstants.SLOT_LIVERY, LiveryConstants.SLOT_SUIT),
                            listOf(LiveryConstants.SLOT_HELMET_1, LiveryConstants.SLOT_HELMET_2),
                        )
                        item(key = "team_slots_${activeEditEra}_${curTeam.teamId}") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    slotRows.forEach { rowSlots ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            rowSlots.forEach { slotType ->
                                                val sKey = LiveryConstants.slotKey(activeEditEra, curTeam.teamId, slotType)
                                                val picked = vm.localPickedFiles[sKey]
                                                val staged = vm.remoteStagedSlots[sKey]
                                                val inherited = if (sKey !in vm.deletedInheritedKeys) vm.inheritedSlots[sKey] else null
                                                LiveryUploadSlotGridCell(
                                                    modifier = Modifier.weight(1f),
                                                    slotType = slotType,
                                                    picked = picked,
                                                    staged = staged,
                                                    inherited = inherited,
                                                    onPick = {
                                                        if (blockedByExistingPack) {
                                                            openExistingPackDialog()
                                                        } else if (cat == "fictional" && vm.fictionalKindIdx == 1 && allKeys.isNotEmpty() && sKey !in allKeys) {
                                                            Toast.makeText(
                                                                context,
                                                                "虚构单张涂装每次只能选择 1 个槽位，请先移除已选槽位",
                                                                Toast.LENGTH_LONG,
                                                            ).show()
                                                        } else {
                                                            pendingPickTarget = Triple(activeEditEra, curTeam.teamId, slotType)
                                                            pickerTrigger++
                                                        }
                                                    },
                                                    onRemove = {
                                                        if (blockedByExistingPack) {
                                                            openExistingPackDialog()
                                                        } else if (picked != null) {
                                                            vm.localPickedFiles.remove(sKey)
                                                            if (staged == null && inherited == null) {
                                                                vm.inheritedFlagOverrides.remove(sKey)
                                                            }
                                                            triggerImmediateDraftSync()
                                                        } else if (staged != null) {
                                                            vm.remoteStagedSlots.remove(sKey)
                                                            triggerImmediateDraftSync { sid ->
                                                                withContext(Dispatchers.IO) { LiveryClient.deleteDraftSlot(sid, sKey) }
                                                            }
                                                        } else if (inherited != null) {
                                                            vm.deletedInheritedKeys[sKey] = true
                                                            vm.inheritedFlagOverrides.remove(sKey)
                                                            triggerImmediateDraftSync()
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val liveryKey = LiveryConstants.slotKey(activeEditEra, curTeam.teamId, LiveryConstants.SLOT_LIVERY)
                        val liveryPicked = vm.localPickedFiles[liveryKey]
                        val liveryStaged = vm.remoteStagedSlots[liveryKey]
                        val liveryInherited = if (liveryKey !in vm.deletedInheritedKeys) vm.inheritedSlots[liveryKey] else null
                        val liveryOverride = vm.inheritedFlagOverrides[liveryKey]
                        item(key = "livery_finish_${activeEditEra}_${curTeam.teamId}") {
                            AnimatedVisibility(
                                visible = liveryPicked != null || liveryStaged != null || liveryInherited != null,
                                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                            ) {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    val metallic = (liveryPicked?.paintMetallic ?: liveryStaged?.paintMetallic ?: liveryOverride?.paintMetallic ?: liveryInherited?.paintMetallic ?: 0) == 1
                                    val matte = (liveryPicked?.finishMatte ?: liveryStaged?.finishMatte ?: liveryOverride?.finishMatte ?: liveryInherited?.finishMatte ?: 0) == 1
                                    SwitchPreference(
                                        title = "金属漆质感（Metallic）",
                                        checked = metallic,
                                        onCheckedChange = { checked ->
                                            val nv = if (checked) 1 else 0
                                            if (liveryPicked != null) {
                                                vm.localPickedFiles[liveryKey] = liveryPicked.copy(paintMetallic = nv)
                                                triggerImmediateDraftSync()
                                            } else if (liveryStaged != null) {
                                                vm.remoteStagedSlots[liveryKey] = liveryStaged.copy(paintMetallic = nv)
                                                triggerImmediateDraftSync { sid ->
                                                    withContext(Dispatchers.IO) {
                                                        LiveryClient.updateDraftSlotFlags(sid, liveryKey, nv, if (matte) 1 else 0)
                                                    }
                                                }
                                            } else if (liveryInherited != null) {
                                                val curMatte = if (matte) 1 else 0
                                                if (nv == liveryInherited.paintMetallic && curMatte == liveryInherited.finishMatte) {
                                                    vm.inheritedFlagOverrides.remove(liveryKey)
                                                } else {
                                                    vm.inheritedFlagOverrides[liveryKey] = SlotFlagOverridePayload(
                                                        slotKey = liveryKey,
                                                        paintMetallic = nv,
                                                        finishMatte = curMatte,
                                                    )
                                                }
                                                triggerImmediateDraftSync()
                                            }
                                        },
                                    )
                                    SwitchPreference(
                                        title = "哑光清漆（Matte）",
                                        checked = matte,
                                        onCheckedChange = { checked ->
                                            val nv = if (checked) 1 else 0
                                            if (liveryPicked != null) {
                                                vm.localPickedFiles[liveryKey] = liveryPicked.copy(finishMatte = nv)
                                                triggerImmediateDraftSync()
                                            } else if (liveryStaged != null) {
                                                vm.remoteStagedSlots[liveryKey] = liveryStaged.copy(finishMatte = nv)
                                                triggerImmediateDraftSync { sid ->
                                                    withContext(Dispatchers.IO) {
                                                        LiveryClient.updateDraftSlotFlags(sid, liveryKey, if (metallic) 1 else 0, nv)
                                                    }
                                                }
                                            } else if (liveryInherited != null) {
                                                val curMetallic = if (metallic) 1 else 0
                                                if (curMetallic == liveryInherited.paintMetallic && nv == liveryInherited.finishMatte) {
                                                    vm.inheritedFlagOverrides.remove(liveryKey)
                                                } else {
                                                    vm.inheritedFlagOverrides[liveryKey] = SlotFlagOverridePayload(
                                                        slotKey = liveryKey,
                                                        paintMetallic = curMetallic,
                                                        finishMatte = nv,
                                                    )
                                                }
                                                triggerImmediateDraftSync()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Validate & enter preview screen
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    text = "校验并预览（共 ${allKeys.size} 个槽位）",
                                    enabled = allKeys.isNotEmpty() && classificationComplete && !blockedByExistingPack,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        if (blockedByExistingPack) {
                                            openExistingPackDialog()
                                            return@TextButton
                                        }
                                        if (!classificationComplete) {
                                            Toast.makeText(context, "请先完成涂装分类配置", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
                                        if (allKeys.isEmpty()) {
                                            Toast.makeText(context, "改后套装至少需保留 1 个涂装槽位", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
                                        val isEditingExisting = vm.targetPackId != null
                                        if (isEditingExisting && vm.reviewNote.trim().isEmpty()) {
                                            Toast.makeText(context, "请填写更新说明", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
                                        if (vm.targetPackId == null && cat == "fictional" && vm.copyrightIdx == 0 && vm.localProofFiles.isEmpty() && vm.remoteProofFiles.isEmpty()) {
                                            Toast.makeText(context, "原创虚构涂装请至少添加 1 张工程文件截图作为原创证明", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
                                        val resolvedTitle = if (cat == "fictional") {
                                            val clean = vm.customTitle.trim().replace(Regex("\\s+"), " ")
                                            val runeCount = clean.codePointCount(0, clean.length)
                                            if (vm.targetPackId == null || clean.isNotEmpty()) {
                                                if (runeCount !in 2..48) {
                                                    Toast.makeText(context, "标题长度需为 2–48 个字符", Toast.LENGTH_LONG).show()
                                                    return@TextButton
                                                }
                                            }
                                            clean
                                        } else {
                                            autoRealTitle
                                        }
                                        if (cat == "fictional" && vm.fictionalKindIdx == 1 && allKeys.size != 1) {
                                            Toast.makeText(context, "虚构单张涂装只能包含 1 个槽位，请先移除多余槽位", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
                                        if (cat == "real_special" && (curGp == null || curGp.id <= 0)) {
                                            Toast.makeText(context, "请选择官方大奖赛", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
                                        val effectiveSlotEras = allKeys.mapNotNull { k ->
                                            vm.localPickedFiles[k]?.era
                                                ?: vm.remoteStagedSlots[k]?.era
                                                ?: vm.inheritedSlots[k]?.era
                                        }
                                        if (!allowMixEra && (lockedEra == null || effectiveSlotEras.any { it != lockedEra })) {
                                            Toast.makeText(context, "所选槽位与车型时代不一致，请检查", Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }

                                        val activeInheritedSnapshot = vm.inheritedSlots.filterKeys {
                                            it !in vm.deletedInheritedKeys &&
                                                it !in vm.localPickedFiles &&
                                                it !in vm.remoteStagedSlots
                                        }
                                        val cleanDeletes = vm.deletedInheritedKeys.keys.filter {
                                            it in vm.inheritedSlots &&
                                                it !in vm.localPickedFiles &&
                                                it !in vm.remoteStagedSlots
                                        }
                                        val cleanFlags = vm.inheritedFlagOverrides.values.filter {
                                            it.slotKey in activeInheritedSnapshot
                                        }

                                        if (isEditingExisting && vm.editingSubmissionId == null) {
                                            val snap = vm.loadedPackSnapshot
                                            val descChanged = snap == null || vm.customDesc.trim() != snap.description.trim()
                                            val titleChanged = cat == "fictional" && (snap == null || resolvedTitle != snap.title.trim())
                                            val hasAnyChange = vm.localPickedFiles.isNotEmpty() ||
                                                vm.remoteStagedSlots.isNotEmpty() ||
                                                cleanDeletes.isNotEmpty() ||
                                                cleanFlags.isNotEmpty() ||
                                                vm.localProofFiles.isNotEmpty() ||
                                                vm.deletedRemoteProofIds.isNotEmpty() ||
                                                descChanged ||
                                                titleChanged
                                            if (!hasAnyChange) {
                                                Toast.makeText(context, "未检测到任何改动内容", Toast.LENGTH_LONG).show()
                                                return@TextButton
                                            }
                                        }

                                        val effectiveAction = when {
                                            vm.targetPackId != null -> if (cat == "fictional") "update_item" else "merge_pack"
                                            else -> "create_pack"
                                        }
                                        val effectivePackKind = when (cat) {
                                            "real_regular", "real_special" -> "pack"
                                            else -> if (vm.fictionalKindIdx == 0) "pack" else "single"
                                        }
                                        val presentEras = effectiveSlotEras.toSet()
                                        val firstTeamId = allKeys.firstOrNull()?.let { k ->
                                            vm.localPickedFiles[k]?.teamId
                                                ?: vm.remoteStagedSlots[k]?.teamId
                                                ?: vm.inheritedSlots[k]?.teamId
                                        }
                                        val (isCrossEra, previewTeams) = resolveLiveryPreviewTeams(
                                            packKind = effectivePackKind,
                                            era = if (allowMixEra) null else lockedEra,
                                            presentEras = presentEras,
                                            singleTeamId = firstTeamId,
                                        )

                                        LiveryUploadPreviewBridge.activePayload = LiveryUploadPreviewPayload(
                                            vm = vm,
                                            actionType = effectiveAction,
                                            targetPackId = vm.targetPackId,
                                            category = cat,
                                            packKind = effectivePackKind,
                                            isOriginal = (cat == "fictional" && vm.copyrightIdx == 0),
                                            eraForApi = if (allowMixEra) null else lockedEra,
                                            seasonYear = if (cat != "fictional") curSeason?.year else null,
                                            gpId = if (cat == "real_special") curGp?.id else null,
                                            title = resolvedTitle,
                                            description = vm.customDesc.trim(),
                                            descriptionProvided = true,
                                            reviewNote = vm.reviewNote.trim(),
                                            requireUpdateNote = isEditingExisting,
                                            deletedSlotKeys = cleanDeletes,
                                            flagOverrides = cleanFlags,
                                            isCrossEra = isCrossEra,
                                            previewTeams = previewTeams,
                                            totalSlotCount = allKeys.size,
                                            localPickedSnapshot = vm.localPickedFiles.toMap(),
                                            remoteStagedSnapshot = vm.remoteStagedSlots.toMap(),
                                            inheritedSnapshot = activeInheritedSnapshot.mapValues { (k, item) ->
                                                val ov = vm.inheritedFlagOverrides[k]
                                                if (ov != null) {
                                                    item.copy(paintMetallic = ov.paintMetallic, finishMatte = ov.finishMatte)
                                                } else {
                                                    item
                                                }
                                            },
                                            localProofSnapshot = vm.localProofFiles.toList(),
                                            remoteProofSnapshot = vm.remoteProofFiles.toList(),
                                            deletedProofIds = vm.deletedRemoteProofIds.toList(),
                                        )
                                        navigator.push(Route.LiveryUploadPreview)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (existingDialogMounted) {
        OverlayDialog(
            show = existingDialogShow,
            onDismissRequest = { if (!loadingExistingPack) existingDialogShow = false },
            onDismissFinished = { existingDialogMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "编辑已有套装",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "你选择的套装已在市场上架，不允许重复上传，是否加载已有套装并编辑更新？",
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "取消",
                            enabled = !loadingExistingPack,
                            onClick = { existingDialogShow = false },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = if (loadingExistingPack) {
                                if (loadExistingProgress.isNotBlank()) "载入中 $loadExistingProgress" else "载入中…"
                            } else {
                                existingDialogBtnText
                            },
                            enabled = !loadingExistingPack,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val packId = vm.matchReal?.existingPackId ?: return@TextButton
                                scope.launch {
                                    val ok = loadAndApplyExistingPack(packId, existingDialogNeedsDownload)
                                    if (ok) {
                                        existingDialogShow = false
                                    }
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    if (exitDialogMounted) {
        OverlayDialog(
            show = exitDialogShow,
            onDismissRequest = { if (!exitBusy) exitDialogShow = false },
            onDismissFinished = { exitDialogMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "是否要保存到草稿？",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "你可以在上传涂装列表中继续编辑草稿，若该涂装在市场有变更，草稿会自动失效且不可再编辑。",
                        fontSize = 13.5.sp,
                        color = colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = "不保存",
                            enabled = !exitBusy,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                vm.textAutoSaveJob?.cancel()
                                scope.launch {
                                    exitBusy = true
                                    try {
                                        vm.draftSaveMutex.withLock {
                                            val sid = vm.editingSubmissionId
                                            if (sid != null) {
                                                withContext(Dispatchers.IO) {
                                                    if (!vm.isPreExistingDraft) {
                                                        LiveryClient.discardDraft(sid)
                                                    } else {
                                                        LiveryClient.revertDraftEdit(sid)
                                                    }
                                                }
                                            }
                                        }
                                    } finally {
                                        exitBusy = false
                                    }
                                    exitDialogShow = false
                                    navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                                }
                            },
                        )
                        Spacer(Modifier.width(14.dp))
                        TextButton(
                            text = if (exitBusy) "保存中…" else "保存草稿",
                            enabled = !exitBusy,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                vm.textAutoSaveJob?.cancel()
                                scope.launch {
                                    exitBusy = true
                                    try {
                                        vm.draftSaveMutex.withLock {
                                            val sid = saveDraftMetadataLocked()
                                            if (sid != null) {
                                                withContext(Dispatchers.IO) { LiveryClient.commitDraftEdit(sid) }
                                            }
                                        }
                                    } finally {
                                        exitBusy = false
                                    }
                                    exitDialogShow = false
                                    navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    LiveryPngPickerHost(
        requestTrigger = pickerTrigger,
        onPicked = { uri ->
            val target = pendingPickTarget ?: return@LiveryPngPickerHost
            scope.launch {
                val (checked, thumb) = withContext(Dispatchers.IO) {
                    val res = LiveryStore.readAndValidateLocalPng(context, uri, target.third)
                    val bmp = res.previewBitmap ?: if (res.error == null && res.bytes != null) {
                        decodePreviewThumbnail(res.bytes, res.width, res.height)
                    } else {
                        null
                    }
                    res to bmp
                }
                if (checked.error != null || checked.bytes == null) {
                    Toast.makeText(context, checked.error ?: "图片校验失败", Toast.LENGTH_LONG).show()
                } else {
                    val key = LiveryConstants.slotKey(target.first, target.second, target.third)
                    val prevPicked = vm.localPickedFiles[key]
                    val prevStaged = vm.remoteStagedSlots[key]
                    val prevOverride = vm.inheritedFlagOverrides[key]
                    val prevInherited = vm.inheritedSlots[key]
                    vm.deletedInheritedKeys.remove(key)
                    val pickedObj = LocalPickedSlotFile(
                        era = target.first,
                        teamId = target.second,
                        slotType = target.third,
                        pngBytes = checked.bytes,
                        width = checked.width,
                        height = checked.height,
                        paintMetallic = prevPicked?.paintMetallic ?: prevStaged?.paintMetallic ?: prevOverride?.paintMetallic ?: prevInherited?.paintMetallic ?: 0,
                        finishMatte = prevPicked?.finishMatte ?: prevStaged?.finishMatte ?: prevOverride?.finishMatte ?: prevInherited?.finishMatte ?: 0,
                        previewBitmap = thumb,
                    )
                    vm.localPickedFiles[key] = pickedObj
                    Toast.makeText(
                        context,
                        checked.optimizationSummary ?: "图片校验通过",
                        Toast.LENGTH_SHORT,
                    ).show()
                    triggerImmediateDraftSync(skipMetaIfUnchanged = true) { sid ->
                        val upRes = withContext(Dispatchers.IO) {
                            LiveryClient.uploadDraftSlotPng(
                                submissionId = sid,
                                era = pickedObj.era,
                                teamId = pickedObj.teamId,
                                slotType = pickedObj.slotType,
                                paintMetallic = pickedObj.paintMetallic,
                                finishMatte = pickedObj.finishMatte,
                                pngBytes = pickedObj.pngBytes,
                            )
                        }
                        if (upRes is LiveryClient.Result.Ok) {
                            val latest = vm.localPickedFiles[key]
                            if (latest === pickedObj) {
                                if (upRes.data.isNotBlank() && thumb != null) {
                                    withContext(Dispatchers.IO) { LiveryClient.seedPreviewCache(context, upRes.data, thumb) }
                                }
                                vm.remoteStagedSlots[key] = SubmissionSlotPreview(
                                    slotKey = key,
                                    era = latest.era,
                                    teamId = latest.teamId,
                                    teamName = LiveryConstants.teamsForEra(latest.era).firstOrNull { it.teamId == latest.teamId }?.teamName.orEmpty(),
                                    slotType = latest.slotType,
                                    slotLabel = LiveryConstants.slotLabel(latest.slotType),
                                    paintMetallic = latest.paintMetallic,
                                    finishMatte = latest.finishMatte,
                                    width = latest.width,
                                    height = latest.height,
                                    previewUrl = upRes.data,
                                )
                                vm.localPickedFiles.remove(key)
                            }
                        } else if (upRes is LiveryClient.Result.Err && (upRes.code == 409 || upRes.code == 410)) {
                            vm.draftExpiredError = true
                            Toast.makeText(context, upRes.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        },
    )

    LiveryPngPickerHost(
        requestTrigger = proofPickerTrigger,
        title = "选择工程文件截图",
        onPicked = { uri ->
            if (vm.targetPackId != null) return@LiveryPngPickerHost
            if (vm.localProofFiles.size + vm.remoteProofFiles.size >= 6) {
                Toast.makeText(context, "最多上传 6 张原创作品证明截图", Toast.LENGTH_LONG).show()
                return@LiveryPngPickerHost
            }
            scope.launch {
                val checked = withContext(Dispatchers.IO) {
                    LiveryStore.readAndValidateProofImage(context, uri)
                }
                if (checked.error != null || checked.bytes == null) {
                    Toast.makeText(context, checked.error ?: "截图读取失败", Toast.LENGTH_LONG).show()
                } else if (vm.localProofFiles.size + vm.remoteProofFiles.size >= 6) {
                    Toast.makeText(context, "最多上传 6 张原创作品证明截图", Toast.LENGTH_LONG).show()
                } else {
                    val pf = LocalPickedProofFile(
                        localId = java.util.UUID.randomUUID().toString(),
                        bytes = checked.bytes,
                        mimeType = checked.mimeType,
                        fileName = checked.fileName,
                        previewBitmap = checked.previewBitmap,
                    )
                    vm.localProofFiles.add(pf)
                    triggerImmediateDraftSync(skipMetaIfUnchanged = true) { sid ->
                        if (pf !in vm.localProofFiles) return@triggerImmediateDraftSync
                        val pfRes = withContext(Dispatchers.IO) {
                            LiveryClient.uploadProofImage(sid, pf.bytes, pf.mimeType, pf.fileName)
                        }
                        if (pfRes is LiveryClient.Result.Ok) {
                            pf.previewBitmap?.let { bmp ->
                                if (pfRes.data.thumbUrl.isNotBlank()) {
                                    withContext(Dispatchers.IO) { LiveryClient.seedPreviewCache(context, pfRes.data.thumbUrl, bmp) }
                                }
                            }
                            vm.localProofFiles.removeAll { it.localId == pf.localId }
                            vm.remoteProofFiles.add(pfRes.data)
                        } else if (pfRes is LiveryClient.Result.Err && (pfRes.code == 409 || pfRes.code == 410)) {
                            vm.draftExpiredError = true
                            Toast.makeText(context, pfRes.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        },
    )

    if (proofDialogMounted && !viewingProofUrl.isNullOrBlank()) {
        LiveryProofFullImageDialog(
            show = proofDialogShow,
            fullUrl = viewingProofUrl!!,
            onDismissRequest = { proofDialogShow = false },
            onDismissFinished = { proofDialogMounted = false },
        )
    }
}

@Composable
fun LiveryUploadPreviewScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    val payload = remember { LiveryUploadPreviewBridge.activePayload }
    if (payload == null) {
        LaunchedEffect(Unit) {
            navigator.pop()
        }
        return
    }

    var submitting by remember { mutableStateOf(false) }
    var uploadStatusText by remember { mutableStateOf("") }
    var hasReachedBottom by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val atBottomNow by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()
            info.totalItemsCount > 0 &&
                lastVisible != null &&
                lastVisible.index >= info.totalItemsCount - 1 &&
                !listState.canScrollForward
        }
    }
    LaunchedEffect(atBottomNow) {
        if (atBottomNow) hasReachedBottom = true
    }

    BackHandler(enabled = submitting) {}

    val slotRows = remember {
        listOf(
            listOf(LiveryConstants.SLOT_LIVERY, LiveryConstants.SLOT_SUIT),
            listOf(LiveryConstants.SLOT_HELMET_1, LiveryConstants.SLOT_HELMET_2),
        )
    }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "涂装预览",
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            modifier = Modifier
                                .padding(12.dp)
                                .clickable { if (!submitting) navigator.pop() },
                            contentDescription = "返回",
                        )
                    },
                )
            }
        },
        bottomBar = {
            BlurredBar(backdrop) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(barColor)
                        .navigationBarsPadding(),
                ) {
                    HorizontalDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (uploadStatusText.isNotBlank()) {
                            Text(
                                text = uploadStatusText,
                                fontSize = 12.5.sp,
                                color = colorScheme.primary,
                            )
                        }
                        TextButton(
                            text = when {
                                submitting -> "提交中…"
                                !hasReachedBottom -> "请滑到底部预览后再提交"
                                else -> "确认提交审核（共 ${payload.totalSlotCount} 个槽位）"
                            },
                            enabled = !submitting && hasReachedBottom,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    payload.vm.textAutoSaveJob?.cancel()
                                    submitting = true
                                    try {
                                        val pendingBgJobs = synchronized(payload.vm.inFlightUploadJobs) {
                                            payload.vm.inFlightUploadJobs.toList()
                                        }
                                        if (pendingBgJobs.isNotEmpty()) {
                                            uploadStatusText = "正在汇合后台预传进度…"
                                            pendingBgJobs.joinAll()
                                        }
                                        payload.vm.draftSaveMutex.withLock {
                                            uploadStatusText = "正在同步审核草稿…"
                                            val draftRes = withContext(Dispatchers.IO) {
                                                LiveryClient.createOrUpdateDraft(
                                                    submissionId = payload.vm.editingSubmissionId,
                                                    actionType = payload.actionType,
                                                    targetPackId = payload.targetPackId,
                                                    category = payload.category,
                                                    packKind = payload.packKind,
                                                    era = payload.eraForApi,
                                                    seasonYear = payload.seasonYear,
                                                    gpId = payload.gpId,
                                                    title = payload.title,
                                                    description = payload.description,
                                                    descriptionProvided = payload.descriptionProvided,
                                                    reviewNote = payload.reviewNote,
                                                    requireUpdateNote = payload.requireUpdateNote,
                                                    isOriginal = payload.isOriginal,
                                                    deletedSlotKeys = payload.deletedSlotKeys,
                                                    flagOverrides = payload.flagOverrides,
                                                )
                                            }
                                            if (draftRes is LiveryClient.Result.Err) {
                                                Toast.makeText(context, draftRes.message, Toast.LENGTH_LONG).show()
                                                return@withLock
                                            }
                                            val sid = (draftRes as LiveryClient.Result.Ok).data.submissionId
                                            payload.vm.editingSubmissionId = sid

                                            val pendingDelProofs = if (payload.targetPackId == null) payload.vm.deletedRemoteProofIds.toList() else emptyList()
                                            val pendingLocalProofs = if (payload.targetPackId == null) payload.vm.localProofFiles.toList() else emptyList()
                                            val toUpload = payload.vm.localPickedFiles.entries.toList()
                                            val totalUploads = pendingLocalProofs.size + toUpload.size

                                            if (pendingDelProofs.isNotEmpty() || totalUploads > 0) {
                                                val doneCnt = AtomicInteger(0)
                                                if (totalUploads > 0) {
                                                    uploadStatusText = "正在 5 路并发上传 $totalUploads 个待传文件…"
                                                }
                                                val batchOk = coroutineScope {
                                                    val sem = Semaphore(5)
                                                    val delJob = async(Dispatchers.IO) {
                                                        for (pid in pendingDelProofs) {
                                                            val delRes = LiveryClient.deleteProofImage(sid, pid)
                                                            if (delRes is LiveryClient.Result.Err && delRes.code != 404) {
                                                                return@async delRes.message
                                                            }
                                                            withContext(Dispatchers.Main.immediate) {
                                                                payload.vm.deletedRemoteProofIds.remove(pid)
                                                            }
                                                        }
                                                        null
                                                    }
                                                    val proofJobs = pendingLocalProofs.map { pf ->
                                                        async(Dispatchers.IO) {
                                                            sem.withPermit {
                                                                val res = LiveryClient.uploadProofImage(sid, pf.bytes, pf.mimeType, pf.fileName)
                                                                if (res is LiveryClient.Result.Ok) {
                                                                    val d = doneCnt.incrementAndGet()
                                                                    withContext(Dispatchers.Main.immediate) {
                                                                        uploadStatusText = "已完成并发上传 $d/$totalUploads…"
                                                                    }
                                                                }
                                                                res to pf
                                                            }
                                                        }
                                                    }
                                                    val slotJobs = toUpload.map { (sKey, itemFile) ->
                                                        async(Dispatchers.IO) {
                                                            sem.withPermit {
                                                                val res = LiveryClient.uploadDraftSlotPng(
                                                                    submissionId = sid,
                                                                    era = itemFile.era,
                                                                    teamId = itemFile.teamId,
                                                                    slotType = itemFile.slotType,
                                                                    paintMetallic = itemFile.paintMetallic,
                                                                    finishMatte = itemFile.finishMatte,
                                                                    pngBytes = itemFile.pngBytes,
                                                                )
                                                                if (res is LiveryClient.Result.Ok) {
                                                                    val d = doneCnt.incrementAndGet()
                                                                    withContext(Dispatchers.Main.immediate) {
                                                                        uploadStatusText = "已完成并发上传 $d/$totalUploads…"
                                                                    }
                                                                }
                                                                sKey to res
                                                            }
                                                        }
                                                    }
                                                    val delErr = delJob.await()
                                                    if (delErr != null) {
                                                        Toast.makeText(context, delErr, Toast.LENGTH_LONG).show()
                                                        return@coroutineScope false
                                                    }
                                                    val pfResults = proofJobs.awaitAll()
                                                    for ((pfRes, pf) in pfResults) {
                                                        when (pfRes) {
                                                            is LiveryClient.Result.Ok -> {
                                                                payload.vm.localProofFiles.removeAll { it.localId == pf.localId }
                                                                payload.vm.remoteProofFiles.add(pfRes.data)
                                                            }
                                                            is LiveryClient.Result.Err -> {
                                                                Toast.makeText(context, pfRes.message, Toast.LENGTH_LONG).show()
                                                                return@coroutineScope false
                                                            }
                                                        }
                                                    }
                                                    val slotResults = slotJobs.awaitAll()
                                                    for ((sKey, upRes) in slotResults) {
                                                        if (upRes is LiveryClient.Result.Err) {
                                                            Toast.makeText(context, upRes.message, Toast.LENGTH_LONG).show()
                                                            return@coroutineScope false
                                                        } else if (upRes is LiveryClient.Result.Ok) {
                                                            payload.vm.localPickedFiles.remove(sKey)
                                                        }
                                                    }
                                                    true
                                                }
                                                if (!batchOk) return@withLock
                                            }

                                            uploadStatusText = "正在提交审核队列…"
                                            val subRes = withContext(Dispatchers.IO) { LiveryClient.submitDraft(sid) }
                                            if (subRes is LiveryClient.Result.Ok) {
                                                withContext(Dispatchers.IO) {
                                                    LiveryClient.commitDraftEdit(sid)
                                                    val subsRes = LiveryClient.fetchMySubmissions()
                                                    if (subsRes is LiveryClient.Result.Ok) {
                                                        LiveryStore.updateUploadBadge(context, submissions = subsRes.data)
                                                    }
                                                }
                                                LiveryUploadPreviewBridge.activePayload = null
                                                Toast.makeText(context, "已提交涂装审核队列", Toast.LENGTH_SHORT).show()
                                                navigator.pop()
                                                navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                                            } else if (subRes is LiveryClient.Result.Err) {
                                                Toast.makeText(context, subRes.message, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    } finally {
                                        submitting = false
                                        uploadStatusText = ""
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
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
                    bottom = innerPadding.calculateBottomPadding() + 12.dp,
                ),
                overscrollEffect = null,
            ) {
                item(key = "preview_summary") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = payload.title.ifBlank { "更新已有涂装" },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            val catLabel = when (payload.category) {
                                "real_regular" -> "现实涂装 · 常规涂装"
                                "real_special" -> "现实涂装 · 分站特殊涂装"
                                else -> "虚构涂装"
                            }
                            val kindLabel = if (payload.packKind == "single") "单张" else "套装"
                            val copyrightLabel = if (payload.category == "fictional") {
                                if (payload.isOriginal) "原创" else "转载或放弃版权"
                            } else {
                                ""
                            }
                            val eraLabel = when {
                                payload.isCrossEra -> "跨车型时代"
                                payload.previewTeams.firstOrNull() != null -> LiveryConstants.eraLongName(payload.previewTeams.first().era)
                                else -> ""
                            }
                            Text(
                                text = listOf(catLabel, kindLabel, copyrightLabel, eraLabel, "共 ${payload.totalSlotCount} 个槽位")
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                fontSize = 12.5.sp,
                                color = colorScheme.onSurfaceVariantSummary,
                            )
                            if (payload.description.isNotBlank()) {
                                Text(
                                    text = "简介：${payload.description}",
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurface,
                                )
                            }
                            if (payload.reviewNote.isNotBlank()) {
                                Text(
                                    text = if (payload.targetPackId != null) "更新说明：${payload.reviewNote}" else "审核备注：${payload.reviewNote}",
                                    fontSize = 12.5.sp,
                                    color = colorScheme.primary,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (payload.targetPackId == null && (payload.remoteProofSnapshot.isNotEmpty() || payload.localProofSnapshot.isNotEmpty())) {
                    item(key = "preview_proofs") {
                        val totalProofs = payload.remoteProofSnapshot.size + payload.localProofSnapshot.size
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "原创作品证明（共 $totalProofs 张）",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    payload.remoteProofSnapshot.forEach { rp ->
                                        LiveryPreviewImage(
                                            url = rp.thumbUrl,
                                            requiresAuth = true,
                                            modifier = Modifier.size(72.dp),
                                            cornerRadius = 10.dp,
                                            contentDescription = "原创证明",
                                        )
                                    }
                                    payload.localProofSnapshot.forEach { lp ->
                                        Box(
                                            modifier = Modifier
                                                .size(72.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(colorScheme.secondaryContainer),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            val bmp = lp.previewBitmap
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "原创证明",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop,
                                                )
                                            } else {
                                                Text(
                                                    text = "已选择",
                                                    fontSize = 11.sp,
                                                    color = colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }

                items(payload.previewTeams, key = { "${it.era}_${it.teamId}" }) { team ->
                    val headerTitle = if (payload.isCrossEra) {
                        "${team.teamName} · ${LiveryConstants.eraShortName(team.era)}"
                    } else {
                        team.teamName
                    }
                    LiveryTeamSectionHeader(title = headerTitle)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            slotRows.forEach { rowSlots ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    rowSlots.forEach { slotType ->
                                        val sKey = LiveryConstants.slotKey(team.era, team.teamId, slotType)
                                        val picked = payload.localPickedSnapshot[sKey]
                                        val staged = payload.remoteStagedSnapshot[sKey]
                                        val inherited = payload.inheritedSnapshot[sKey]
                                        val remoteUrl = when {
                                            picked != null -> null
                                            staged != null -> staged.previewUrl
                                            inherited != null -> inherited.previewUrl
                                            else -> null
                                        }
                                        val reqAuth = picked == null && staged != null
                                        LiveryPreviewSlotGridCell(
                                            modifier = Modifier.weight(1f),
                                            slotType = slotType,
                                            hasContent = picked != null || staged != null || inherited != null,
                                            bitmap = picked?.previewBitmap,
                                            remoteUrl = remoteUrl,
                                            requiresAuth = reqAuth,
                                            paintMetallic = picked?.paintMetallic ?: staged?.paintMetallic ?: inherited?.paintMetallic ?: 0,
                                            finishMatte = picked?.finishMatte ?: staged?.finishMatte ?: inherited?.finishMatte ?: 0,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun LiveryUploadSlotGridCell(
    slotType: String,
    picked: LocalPickedSlotFile?,
    staged: SubmissionSlotPreview?,
    inherited: LiveryItemDetail?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = LiveryConstants.slotLabel(slotType),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(colorScheme.secondaryContainer)
                .clickable(onClick = onPick),
            contentAlignment = Alignment.Center,
        ) {
            if (picked != null) {
                val bmp = picked.previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = LiveryConstants.slotLabel(slotType),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text = "已选择",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                }
            } else if (staged != null) {
                LiveryPreviewImage(
                    url = staged.previewUrl,
                    requiresAuth = true,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp,
                    contentDescription = LiveryConstants.slotLabel(slotType),
                )
            } else if (inherited != null) {
                LiveryPreviewImage(
                    url = inherited.previewUrl,
                    requiresAuth = false,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp,
                    contentDescription = LiveryConstants.slotLabel(slotType),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "选择图片",
                    tint = colorScheme.onSurfaceVariantSummary.copy(alpha = 0.65f),
                    modifier = Modifier.size(32.dp),
                )
            }

            if (picked != null || staged != null || inherited != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "移除",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}
