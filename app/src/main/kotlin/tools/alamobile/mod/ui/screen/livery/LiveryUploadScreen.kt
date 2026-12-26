package tools.alamobile.mod.ui.screen.livery

import android.content.Context
import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import tools.alamobile.mod.livery.CatalogSeason
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryHistoryCatalog
import tools.alamobile.mod.livery.LiveryItemDetail
import tools.alamobile.mod.livery.LiveryPermissions
import tools.alamobile.mod.livery.LiveryPngProcessor
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.LiveryTeamMeta
import tools.alamobile.mod.livery.LiveryUploadSlotLogic
import tools.alamobile.mod.livery.MatchRealResponse
import tools.alamobile.mod.livery.MySubmissionInfo
import tools.alamobile.mod.livery.PackDetailResponse
import tools.alamobile.mod.livery.SlotFlagOverridePayload
import tools.alamobile.mod.livery.SubmissionProofImage
import tools.alamobile.mod.livery.SubmissionSlotPreview
import tools.alamobile.mod.util.Logger
import tools.alamobile.mod.ui.SwapHarpoonsIcon
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.GlassBackIconButton
import tools.alamobile.mod.ui.util.isTabletContainer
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
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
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
    val isCompressing: Boolean = false,
    val pickSeq: Long = 0L,
    val displayTeamId: String = "",
    val driverId: String = "",
)

internal data class LocalPickedProofFile(
    val localId: String,
    val bytes: ByteArray,
    val mimeType: String,
    val fileName: String,
    val previewBitmap: Bitmap? = null,
)

internal data class PreSwapSlotSnapshot(
    val picked: LocalPickedSlotFile?,
    val staged: SubmissionSlotPreview?,
    val wasDeletedInherited: Boolean,
    val flagOverride: SlotFlagOverridePayload?,
    val wasDirtyStagedFlags: Boolean = false,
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
    var rejectedReviewReason by mutableStateOf("")
    var rejectedReasonLabel by mutableStateOf("审核员打回原因")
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
    val teamDisplayPairings = mutableStateMapOf<Int, String>() // modelTeamId -> displayConstructorId
    val localProofFiles = mutableStateListOf<LocalPickedProofFile>()
    val remoteProofFiles = mutableStateListOf<SubmissionProofImage>()
    val deletedRemoteProofIds = mutableStateListOf<String>()

    var prefillApplied by mutableStateOf(false)
    var initialLoaded by mutableStateOf(false)

    // 实时自动保存草稿与退出“是否保存”状态控制
    val draftSaveMutex = Mutex()
    var lastSyncedMetaSignature by mutableStateOf<String?>(null)
    val inFlightUploadJobs = java.util.Collections.synchronizedSet(mutableSetOf<Job>())
    val compressSemaphore = Semaphore(4)
    val slotCompressJobs = ConcurrentHashMap<String, Job>()
    private val pickSeqCounter = AtomicLong(0L)
    var skipProofRequirement by mutableStateOf(false)
    var isPreExistingDraft by mutableStateOf(false)
    var hasLocalEdits by mutableStateOf(false)
    var draftExpiredError by mutableStateOf(false)
    val pendingHelmetSwaps = mutableStateMapOf<Pair<Int, Int>, Boolean>()
    val preSwapSnapshots = HashMap<Pair<Int, Int>, Pair<PreSwapSlotSnapshot, PreSwapSlotSnapshot>>()
    val swapFlushMutex = Mutex()
    val uploadedPickSeqs = ConcurrentHashMap<Long, String>()
    /** 记录本地已改但尚未确认同步至服务端的 staged 槽位键（防切网/断网时 PATCH 静默丢失）。 */
    val dirtyStagedFlagKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val stagedFlagEditSeq = ConcurrentHashMap<String, AtomicLong>()
    var textAutoSaveJob: Job? = null

    fun markStagedFlagsDirty(slotKey: String): Long {
        val seq = stagedFlagEditSeq.computeIfAbsent(slotKey) { AtomicLong(0L) }.incrementAndGet()
        dirtyStagedFlagKeys.add(slotKey)
        return seq
    }

    fun clearStagedFlagsDirty(slotKey: String) {
        stagedFlagEditSeq.computeIfAbsent(slotKey) { AtomicLong(0L) }.incrementAndGet()
        dirtyStagedFlagKeys.remove(slotKey)
    }

    /**
     * 向服务端同步单个 staged 槽位属性（漆面/涂装车队/车手）。
     * 仅在请求成功且期间未被更新版本覆盖时清除脏标记；失败则保留脏标记并在保存草稿/提交前自动补传。
     */
    suspend fun syncStagedSlotFlags(
        sid: String,
        slotKey: String,
        expectedSeq: Long,
        paintMetallic: Int? = null,
        finishMatte: Int? = null,
        displayTeamId: String? = null,
        driverId: String? = null,
    ): String? {
        val res = withContext(Dispatchers.IO) {
            LiveryClient.updateDraftSlotFlags(
                submissionId = sid,
                slotKey = slotKey,
                paintMetallic = paintMetallic,
                finishMatte = finishMatte,
                displayTeamId = displayTeamId,
                driverId = driverId,
            )
        }
        return when (res) {
            is LiveryClient.Result.Ok -> {
                if (stagedFlagEditSeq[slotKey]?.get() == expectedSeq) {
                    dirtyStagedFlagKeys.remove(slotKey)
                }
                null
            }
            is LiveryClient.Result.Err -> {
                if (res.code == 409 || res.code == 410 || res.message.contains("失效")) {
                    draftExpiredError = true
                }
                Logger.w(
                    "LiveryUpload",
                    "syncStagedSlotFlags deferred for retry (slot=$slotKey code=${res.code}): ${res.message}",
                )
                res.message
            }
        }
    }

    /**
     * 在保存草稿或正式提交前，将所有因网络抖动/预传竞态滞留的脏 staged 槽位属性全量补同步至服务端。
     */
    suspend fun flushDirtyStagedSlotFlags(sid: String): String? {
        val keys = dirtyStagedFlagKeys.toList().sorted()
        for (slotKey in keys) {
            if (slotKey in localPickedFiles) {
                dirtyStagedFlagKeys.remove(slotKey)
                continue
            }
            val rs = remoteStagedSlots[slotKey]
            if (rs == null) {
                dirtyStagedFlagKeys.remove(slotKey)
                continue
            }
            val expectedSeq = stagedFlagEditSeq.computeIfAbsent(slotKey) { AtomicLong(0L) }.get()
            val err = syncStagedSlotFlags(
                sid = sid,
                slotKey = slotKey,
                expectedSeq = expectedSeq,
                paintMetallic = rs.paintMetallic,
                finishMatte = rs.finishMatte,
                displayTeamId = rs.displayTeamId,
                driverId = rs.driverId,
            )
            if (err != null) {
                return err
            }
        }
        return null
    }

    /**
     * 计算与服务端当前顺序严格对齐的 (deletedSlotKeys, flagOverrides)。
     * 对于尚在本地 pendingHelmetSwaps 未 flush 的车队，回退使用互换前快照中的服务端状态，
     * 防止编辑期顺带的文字/其他槽位保存把乐观互换后的 deleted 状态提前写进服务端。
     */
    fun computeServerAlignedDraftEdits(): Pair<List<String>, List<SlotFlagOverridePayload>> {
        val pendingSlotKeys = HashSet<String>(pendingHelmetSwaps.size * 2)
        val serverDeletes = LinkedHashSet<String>()
        val serverFlags = LinkedHashMap<String, SlotFlagOverridePayload>()

        pendingHelmetSwaps.keys.forEach { pair ->
            val k1 = LiveryConstants.slotKey(pair.first, pair.second, LiveryConstants.SLOT_HELMET_1)
            val k2 = LiveryConstants.slotKey(pair.first, pair.second, LiveryConstants.SLOT_HELMET_2)
            pendingSlotKeys.add(k1)
            pendingSlotKeys.add(k2)
            val snaps = preSwapSnapshots[pair]
            if (snaps != null) {
                val (s1, s2) = snaps
                if (s1.wasDeletedInherited && k1 in inheritedSlots && s1.picked == null && s1.staged == null) {
                    serverDeletes.add(k1)
                }
                if (s2.wasDeletedInherited && k2 in inheritedSlots && s2.picked == null && s2.staged == null) {
                    serverDeletes.add(k2)
                }
                if (!s1.wasDeletedInherited && k1 in inheritedSlots && s1.picked == null && s1.staged == null && s1.flagOverride != null) {
                    serverFlags[k1] = s1.flagOverride
                }
                if (!s2.wasDeletedInherited && k2 in inheritedSlots && s2.picked == null && s2.staged == null && s2.flagOverride != null) {
                    serverFlags[k2] = s2.flagOverride
                }
            }
        }

        val activeSnap = inheritedSlots.filterKeys {
            it !in pendingSlotKeys &&
                it !in deletedInheritedKeys &&
                it !in localPickedFiles &&
                it !in remoteStagedSlots
        }
        deletedInheritedKeys.keys.forEach { k ->
            if (k !in pendingSlotKeys && k in inheritedSlots && k !in localPickedFiles && k !in remoteStagedSlots) {
                serverDeletes.add(k)
            }
        }
        inheritedFlagOverrides.values.forEach { fo ->
            if (fo.slotKey !in pendingSlotKeys && fo.slotKey in activeSnap) {
                serverFlags[fo.slotKey] = fo
            }
        }
        return serverDeletes.sorted() to serverFlags.values.sortedBy { it.slotKey }
    }

    /**
     * 在落盘边界（确认提交 / 保存草稿 / 互换后继续操作同队头盔前）将待互换车队原子同步到服务端。
     * 返回 null 表示全部成功，非空为错误提示文案。
     */
    suspend fun flushPendingHelmetSwaps(
        context: Context,
        sid: String,
        onlyTeam: Pair<Int, Int>? = null,
        updateUi: Boolean = true,
    ): String? = swapFlushMutex.withLock {
        val targets = if (onlyTeam != null) {
            if (pendingHelmetSwaps[onlyTeam] == true) listOf(onlyTeam) else emptyList()
        } else {
            pendingHelmetSwaps.keys.toList()
        }
        if (targets.isEmpty()) return@withLock null

        for (pair in targets) {
            if (pendingHelmetSwaps[pair] != true) continue
            val (era, teamId) = pair
            val k1 = LiveryConstants.slotKey(era, teamId, LiveryConstants.SLOT_HELMET_1)
            val k2 = LiveryConstants.slotKey(era, teamId, LiveryConstants.SLOT_HELMET_2)

            // 汇合该队在途的旧槽位压缩/上传任务，保证服务端已有对应槽位
            slotCompressJobs[k1]?.join()
            slotCompressJobs[k2]?.join()

            val snaps = preSwapSnapshots[pair]
            val lp1 = localPickedFiles[k1]
            val lp2 = localPickedFiles[k2]
            val uploaded1 = lp1 != null && uploadedPickSeqs.containsKey(lp1.pickSeq)
            val uploaded2 = lp2 != null && uploadedPickSeqs.containsKey(lp2.pickSeq)
            val unuploaded1 = lp1 != null && !uploaded1
            val unuploaded2 = lp2 != null && !uploaded2

            val hadAnyServerOrigin = snaps == null ||
                snaps.first.staged != null || snaps.second.staged != null ||
                (!snaps.first.wasDeletedInherited && k1 in inheritedSlots) ||
                (!snaps.second.wasDeletedInherited && k2 in inheritedSlots) ||
                uploaded1 || uploaded2

            if (!hadAnyServerOrigin) {
                pendingHelmetSwaps.remove(pair)
                preSwapSnapshots.remove(pair)
                continue
            }

            val curUrl1 = remoteStagedSlots[k1]?.previewUrl
            val curUrl2 = remoteStagedSlots[k2]?.previewUrl
            val bmp1 = lp1?.previewBitmap ?: curUrl1?.let { LiveryClient.peekPreviewCache(it) }
            val bmp2 = lp2?.previewBitmap ?: curUrl2?.let { LiveryClient.peekPreviewCache(it) }

            val swapRes = withContext(Dispatchers.IO) {
                LiveryClient.swapDraftSlots(
                    submissionId = sid,
                    era = era,
                    teamId = teamId,
                    slotA = LiveryConstants.SLOT_HELMET_1,
                    slotB = LiveryConstants.SLOT_HELMET_2,
                )
            }
            when (swapRes) {
                is LiveryClient.Result.Ok -> {
                    val data = swapRes.data
                    val newSlotA = data.slotA
                    val newSlotB = data.slotB
                    withContext(Dispatchers.IO) {
                        if (bmp1 != null && newSlotA != null && newSlotA.previewUrl.isNotBlank()) {
                            LiveryClient.seedPreviewCache(context, newSlotA.previewUrl, bmp1)
                        }
                        if (bmp2 != null && newSlotB != null && newSlotB.previewUrl.isNotBlank()) {
                            LiveryClient.seedPreviewCache(context, newSlotB.previewUrl, bmp2)
                        }
                    }
                    pendingHelmetSwaps.remove(pair)
                    preSwapSnapshots.remove(pair)
                    lastSyncedMetaSignature = null
                    if (updateUi) {
                        fun mergePendingDirtyFlags(slotKey: String, serverSlot: SubmissionSlotPreview): SubmissionSlotPreview {
                            if (slotKey !in dirtyStagedFlagKeys) return serverSlot
                            val local = remoteStagedSlots[slotKey] ?: return serverSlot
                            return serverSlot.copy(
                                paintMetallic = local.paintMetallic,
                                finishMatte = local.finishMatte,
                                displayTeamId = local.displayTeamId,
                                displayTeamName = local.displayTeamName,
                                driverId = local.driverId,
                                driverName = local.driverName,
                                slotLabel = LiveryConstants.slotDisplayLabel(serverSlot.slotType, local.driverName),
                            )
                        }
                        if (!unuploaded1) {
                            if (uploaded1) localPickedFiles.remove(k1)
                            if (newSlotA != null) {
                                remoteStagedSlots[k1] = mergePendingDirtyFlags(k1, newSlotA)
                            } else {
                                remoteStagedSlots.remove(k1)
                                clearStagedFlagsDirty(k1)
                            }
                        }
                        if (!unuploaded2) {
                            if (uploaded2) localPickedFiles.remove(k2)
                            if (newSlotB != null) {
                                remoteStagedSlots[k2] = mergePendingDirtyFlags(k2, newSlotB)
                            } else {
                                remoteStagedSlots.remove(k2)
                                clearStagedFlagsDirty(k2)
                            }
                        }
                        val delSet = data.deletedSlotKeys.toSet()
                        if (k1 in delSet) deletedInheritedKeys[k1] = true else deletedInheritedKeys.remove(k1)
                        if (k2 in delSet) deletedInheritedKeys[k2] = true else deletedInheritedKeys.remove(k2)
                        inheritedFlagOverrides.remove(k1)
                        inheritedFlagOverrides.remove(k2)
                    }
                }
                is LiveryClient.Result.Err -> {
                    if (swapRes.code == 409 || swapRes.code == 410 || swapRes.message.contains("失效")) {
                        draftExpiredError = true
                    }
                    return@withLock swapRes.message
                }
            }
        }
        null
    }

    val lockSessionId: String = UUID.randomUUID().toString()
    var activeLockKey by mutableStateOf<String?>(null)
    var fictionalLockError by mutableStateOf<String?>(null)
    var submittedSuccessfully by mutableStateOf(false)
    private var lockReleasedExplicitly by mutableStateOf(false)
    private var lockHeartbeatJob: Job? = null

    fun stopLockHeartbeat() {
        lockHeartbeatJob?.cancel()
        lockHeartbeatJob = null
    }

    fun startLockHeartbeat(
        category: String,
        targetPackId: String? = null,
        submissionId: String? = null,
        era: Int? = null,
        seasonYear: Int? = null,
        gpId: Int? = null,
        title: String = "",
        forNewUpload: Boolean = targetPackId.isNullOrBlank(),
    ) {
        lockHeartbeatJob?.cancel()
        if (submittedSuccessfully) return
        lockReleasedExplicitly = false
        lockHeartbeatJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(25_000L)
                if (submittedSuccessfully || lockReleasedExplicitly) break
                LiveryClient.acquireEditLock(
                    sessionId = lockSessionId,
                    category = category,
                    targetPackId = targetPackId,
                    submissionId = submissionId ?: editingSubmissionId,
                    era = era,
                    seasonYear = seasonYear,
                    gpId = gpId,
                    title = title,
                    forNewUpload = forNewUpload,
                )
            }
        }
    }

    fun releaseLockOnExit(alreadyReleasedOnServer: Boolean = false) {
        stopLockHeartbeat()
        activeLockKey = null
        if (submittedSuccessfully) return
        if (alreadyReleasedOnServer) {
            lockReleasedExplicitly = true
            return
        }
        if (!lockReleasedExplicitly) {
            lockReleasedExplicitly = true
            LiveryClient.releaseEditLockAsync(lockSessionId)
        }
    }

    fun nextPickSeq(): Long = pickSeqCounter.incrementAndGet()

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
        teamDisplayPairings.clear()
        detail.items.forEach { item ->
            inheritedSlots[LiveryConstants.slotKey(item.era, item.teamId, item.slotType)] = item
            if (item.displayTeamId.isNotBlank()) {
                teamDisplayPairings[item.teamId] = item.displayTeamId
            }
        }

        if (!preserveUserEdits) {
            customTitle = detail.title
            customDesc = detail.description
            reviewNote = ""
            rejectedReviewReason = ""
            skipProofRequirement = false
            deletedInheritedKeys.clear()
            inheritedFlagOverrides.clear()
            pendingHelmetSwaps.clear()
            preSwapSnapshots.clear()
            dirtyStagedFlagKeys.clear()
            stagedFlagEditSeq.clear()
            slotCompressJobs.values.forEach { it.cancel() }
            slotCompressJobs.clear()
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
        releaseLockOnExit(alreadyReleasedOnServer = false)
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

private val UPLOAD_FILTER_LABELS = listOf("全部", "待审核", "审核中", "审核通过，正在缓存", "已上架", "已过期", "打回待编辑", "草稿待提交", "草稿已失效", "审核下架", "违规已删除", "已撤回")
private val UPLOAD_FILTER_VALUES = listOf("all", "pending", "claimed", "publishing", "approved", "expired_version", "rejected_editable", "draft", "draft_expired", "mod_removed", "deleted_violation", "withdrawn")

/**
 * 上传涂装管理页 ViewModel（绑定 `Route.LiveryUpload` 导航条目生命周期）。
 * 防止点击「已上架」卡片跳入涂装详情或编辑页再返回时，因局部 `remember` 重置触发首帧
 * `loading` 占位将 `LazyListState` 滚动偏移 clamp 回 0 并丢失筛选条件。
 */
internal class LiveryUploadViewModel : ViewModel() {
    var permissions by mutableStateOf(LiveryStore.currentPermissions())
    var submissions by mutableStateOf<List<MySubmissionInfo>>(emptyList())
    var statusFilterIdx by mutableIntStateOf(0)
    var loadingList by mutableStateOf(true)
    var everLoaded by mutableStateOf(false)
    var isRefreshing by mutableStateOf(false)
    var scrollResetSeq by mutableIntStateOf(0)
    var lastRemoteEpoch by mutableLongStateOf(LiveryStore.remoteMutatedEpoch.value)

    suspend fun refreshList(context: Context, showSpinner: Boolean = true) {
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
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
        everLoaded = true
        lastRemoteEpoch = LiveryStore.remoteMutatedEpoch.value
    }
}

@Composable
fun LiveryUploadScreen() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    val vm: LiveryUploadViewModel = viewModel { LiveryUploadViewModel() }
    val listState = rememberLazyListState()
    var actionBusyId by remember { mutableStateOf<String?>(null) }
    var withdrawTargetSub by remember { mutableStateOf<MySubmissionInfo?>(null) }
    var withdrawMounted by remember { mutableStateOf(false) }
    var withdrawShow by remember { mutableStateOf(false) }
    var withdrawBusy by remember { mutableStateOf(false) }

    val filteredSubmissions = remember(vm.submissions, vm.statusFilterIdx) {
        val code = UPLOAD_FILTER_VALUES[vm.statusFilterIdx]
        when (code) {
            "all" -> vm.submissions
            "approved" -> vm.submissions.filter { it.status == "approved" && it.isLatestVersion }
            "expired_version" -> vm.submissions.filter { it.status == "approved" && !it.isLatestVersion }
            else -> vm.submissions.filter { it.status == code }
        }
    }

    var handledScrollResetSeq by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(vm.scrollResetSeq) {
        if (vm.scrollResetSeq == handledScrollResetSeq) return@LaunchedEffect
        handledScrollResetSeq = vm.scrollResetSeq
        listState.requestScrollToItem(0)
    }

    LaunchedEffect(Unit) {
        val curEpoch = LiveryStore.remoteMutatedEpoch.value
        if (!vm.everLoaded) {
            vm.refreshList(context, showSpinner = true)
        } else if (curEpoch != vm.lastRemoteEpoch) {
            vm.refreshList(context, showSpinner = false)
        }
    }

    val hasPublishing = remember(vm.submissions) { vm.submissions.any { it.status == "publishing" } }
    LaunchedEffect(hasPublishing) {
        if (!hasPublishing) return@LaunchedEffect
        while (true) {
            delay(5_000L)
            vm.refreshList(context, showSpinner = false)
        }
    }

    LaunchedEffect(Unit) {
        navigator.observeResult<Boolean>(RESULT_KEY_UPLOAD_CHANGED).collect { changed ->
            if (changed) {
                navigator.clearResult(RESULT_KEY_UPLOAD_CHANGED)
                vm.refreshList(context, showSpinner = false)
            }
        }
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "上传涂装",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { navigator.pop() })
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (vm.permissions.banStatus != "active") {
                        Toast.makeText(context, vm.permissions.banMessage.ifBlank { "当前账号涂装上传权限受限" }, Toast.LENGTH_LONG).show()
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
                        selectedIndex = vm.statusFilterIdx,
                        title = "上传状态",
                        maxHeight = liveryDropdownMaxHeight(),
                        onSelectedIndexChange = {
                            if (vm.statusFilterIdx != it) {
                                vm.statusFilterIdx = it
                                vm.scrollResetSeq++
                            }
                        },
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
                    isRefreshing = vm.isRefreshing,
                    onRefresh = {
                        vm.isRefreshing = true
                        scope.launch {
                            try {
                                vm.refreshList(context, showSpinner = false)
                            } finally {
                                vm.isRefreshing = false
                            }
                        }
                    },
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
                            top = 4.dp,
                            bottom = innerPadding.calculateBottomPadding() + 88.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        overscrollEffect = null,
                    ) {
                        if (vm.permissions.banStatus != "active" && vm.permissions.banMessage.isNotBlank()) {
                            item(key = "ban_notice") {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = vm.permissions.banMessage,
                                        color = colorScheme.error,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(14.dp),
                                    )
                                }
                            }
                        }

                        if (vm.loadingList && vm.submissions.isEmpty()) {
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
                                    message = if (vm.submissions.isEmpty()) {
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
                                val isExpiredApproved = sub.status == "approved" && !sub.isLatestVersion
                                val (statusLabel, pillBg, pillFg) = when {
                                    isExpiredApproved -> Triple("已过期", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
                                    sub.status == "approved" -> Triple("已上架", Color(0xFF1B8A4E).copy(alpha = 0.16f), Color(0xFF1B8A4E))
                                    sub.status == "publishing" -> Triple("审核通过，正在缓存", colorScheme.primary.copy(alpha = 0.14f), colorScheme.primary)
                                    sub.status == "pending" -> Triple("待审核", colorScheme.primary.copy(alpha = 0.14f), colorScheme.primary)
                                    sub.status == "claimed" -> Triple("审核中", colorScheme.primary.copy(alpha = 0.14f), colorScheme.primary)
                                    sub.status == "rejected_editable" -> Triple("打回待编辑", Color(0xFFD97706).copy(alpha = 0.16f), Color(0xFFD97706))
                                    sub.status == "draft_expired" -> Triple("草稿已失效", colorScheme.error.copy(alpha = 0.14f), colorScheme.error)
                                    sub.status == "mod_removed" -> Triple("审核下架", colorScheme.error.copy(alpha = 0.16f), colorScheme.error)
                                    sub.status == "deleted_violation" -> Triple("违规已删除", colorScheme.error.copy(alpha = 0.16f), colorScheme.error)
                                    sub.status == "withdrawn" -> Triple("已撤回", colorScheme.surfaceVariant, colorScheme.onSurfaceVariantSummary)
                                    else -> Triple("草稿待提交", colorScheme.surfaceVariant, colorScheme.onSurfaceVariantSummary)
                                }
                                val targetPackIdVal = sub.targetPackId
                                val canReeditOrigModRemoved = sub.status == "mod_removed" && sub.penaltyKind == "none" &&
                                    (sub.skipProofRequirement || sub.itemCount > 0 || sub.slots.isNotEmpty())
                                val canTapDetail = sub.status == "approved" && !targetPackIdVal.isNullOrBlank()
                                val showThumbs = sub.status in setOf("draft", "rejected_editable", "pending", "claimed", "publishing") ||
                                    (sub.status == "approved" && sub.isLatestVersion) ||
                                    canReeditOrigModRemoved
                                val previewUrls = if (showThumbs) {
                                    sub.previewUrls.ifEmpty {
                                        sub.slots.mapNotNull { it.previewUrl.takeIf { u -> u.isNotBlank() } }
                                    }
                                } else {
                                    emptyList()
                                }
                                val canWithdraw = sub.status == "draft" || sub.status == "pending" || sub.status == "rejected_editable" || canReeditOrigModRemoved
                                val canReedit = sub.status == "draft" || sub.status == "pending" || sub.status == "rejected_editable" || canReeditOrigModRemoved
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
                                        val ownNote = sub.reviewNote.trim()
                                        if (ownNote.isNotBlank()) {
                                            Text(
                                                text = if (sub.actionType != "create_pack") "我的更新说明：$ownNote" else "我的备注：$ownNote",
                                                fontSize = 12.5.sp,
                                                color = colorScheme.onSurfaceVariantSummary,
                                            )
                                        }
                                        val reason = sub.reviewReason.trim()
                                        val reasonDisplay: Pair<String, Color>? = when (sub.status) {
                                            "approved", "publishing" -> if (reason.isNotBlank() && reason != "审核通过已上架") {
                                                "审核员留言：$reason" to colorScheme.primary
                                            } else {
                                                null
                                            }
                                            "rejected_editable" -> if (reason.isNotBlank()) {
                                                "打回原因：$reason" to Color(0xFFD97706)
                                            } else {
                                                null
                                            }
                                            "deleted_violation" -> if (reason.isNotBlank()) {
                                                "违规原因：$reason" to colorScheme.error
                                            } else {
                                                null
                                            }
                                            "mod_removed" -> if (reason.isNotBlank()) {
                                                "撤回原因：$reason" to colorScheme.error
                                            } else {
                                                null
                                            }
                                            else -> if (reason.isNotBlank() && reason != "作者已主动撤回下架") {
                                                "审核员留言：$reason" to colorScheme.onSurfaceVariantSummary
                                            } else {
                                                null
                                            }
                                        }
                                        if (reasonDisplay != null) {
                                            Text(
                                                text = reasonDisplay.first,
                                                fontSize = 12.5.sp,
                                                color = reasonDisplay.second,
                                            )
                                        }
                                        if ((sub.status == "deleted_violation" || sub.status == "mod_removed") && sub.penaltyKind != "none") {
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
                                                                    LiveryStore.notifyRemoteMutated()
                                                                    vm.refreshList(context, showSpinner = false)
                                                                } else if (r is LiveryClient.Result.Err) {
                                                                    Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                                                                    vm.refreshList(context, showSpinner = false)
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
                                                            if (vm.permissions.banStatus != "active") {
                                                                Toast.makeText(context, vm.permissions.banMessage.ifBlank { "当前账号涂装上传权限受限" }, Toast.LENGTH_LONG).show()
                                                                return@TextButton
                                                            }
                                                            if (sub.status == "pending") {
                                                                scope.launch {
                                                                    actionBusyId = sub.id
                                                                    val r = withContext(Dispatchers.IO) { LiveryClient.reopenSubmission(sub.id) }
                                                                    actionBusyId = null
                                                                    when (r) {
                                                                        is LiveryClient.Result.Ok -> {
                                                                            LiveryStore.notifyRemoteMutated()
                                                                            vm.refreshList(context, showSpinner = false)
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
                                                                            vm.refreshList(context, showSpinner = false)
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
                                                        text = "撤回下架",
                                                        enabled = !rowBusy,
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            withdrawTargetSub = sub
                                                            withdrawMounted = true
                                                            withdrawShow = true
                                                        },
                                                    )
                                                    TextButton(
                                                        text = "编辑更新",
                                                        enabled = !rowBusy,
                                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            if (vm.permissions.banStatus != "active") {
                                                                Toast.makeText(context, vm.permissions.banMessage.ifBlank { "当前账号涂装上传权限受限" }, Toast.LENGTH_LONG).show()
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

    if (withdrawMounted && withdrawTargetSub != null) {
        val target = withdrawTargetSub!!
        val targetPackId = target.targetPackId.orEmpty()
        LiveryWithdrawPackDialog(
            show = withdrawShow,
            packTitle = target.title,
            draftOptionLabel = "保存到草稿",
            submitting = withdrawBusy,
            onDismissRequest = { if (!withdrawBusy) withdrawShow = false },
            onDismissFinished = { withdrawMounted = false },
            onConfirm = { saveToDraft ->
                if (targetPackId.isBlank()) return@LiveryWithdrawPackDialog
                scope.launch {
                    withdrawBusy = true
                    try {
                        val r = withContext(Dispatchers.IO) {
                            LiveryClient.authorWithdrawPack(targetPackId, saveToDraft)
                        }
                        when (r) {
                            is LiveryClient.Result.Ok -> {
                                withdrawShow = false
                                val tip = if (saveToDraft) "已撤回下架并保存至草稿" else "已彻底下架删除"
                                Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
                                LiveryStore.notifyRemoteMutated()
                                vm.refreshList(context, showSpinner = false)
                            }
                            is LiveryClient.Result.Err -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        withdrawBusy = false
                    }
                }
            },
        )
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
    var viewingProofUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewingProofIdx by remember { mutableIntStateOf(0) }
    var proofDialogMounted by remember { mutableStateOf(false) }
    var proofDialogShow by remember { mutableStateOf(false) }
    val quotaFlowState = rememberLiveryQuotaFlowState()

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
        val prefetchedDetail = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(packId) }
        val seasonNow = vm.seasons.getOrNull(vm.yearIdx)
        val gpNow = seasonNow?.gps?.getOrNull(vm.gpIdx)
        val lockCategory = (prefetchedDetail as? LiveryClient.Result.Ok)?.data?.category ?: selectedCategory().ifBlank { "fictional" }
        val lockEra = (prefetchedDetail as? LiveryClient.Result.Ok)?.data?.era ?: selectedEra()
        val lockYear = (prefetchedDetail as? LiveryClient.Result.Ok)?.data?.seasonYear ?: seasonNow?.year
        val lockGpId = (prefetchedDetail as? LiveryClient.Result.Ok)?.data?.gpId ?: gpNow?.id
        val lockTitle = (prefetchedDetail as? LiveryClient.Result.Ok)?.data?.title.orEmpty()
        val lockRes = withContext(Dispatchers.IO) {
            LiveryClient.acquireEditLock(
                sessionId = vm.lockSessionId,
                category = lockCategory,
                targetPackId = packId,
                era = lockEra,
                seasonYear = lockYear,
                gpId = lockGpId,
                title = lockTitle,
                forNewUpload = false,
            )
        }
        if (lockRes is LiveryClient.Result.Err) {
            loadingExistingPack = false
            loadExistingProgress = ""
            Toast.makeText(context, lockRes.message, Toast.LENGTH_LONG).show()
            return false
        }
        if (needDownload) {
            val curQuota = withContext(Dispatchers.IO) {
                LiveryStore.currentQuota()
                    ?: (LiveryClient.fetchQuota() as? LiveryClient.Result.Ok)?.data
            }
            if (curQuota != null && !curQuota.unlimited && prefetchedDetail is LiveryClient.Result.Ok) {
                val neededBytes = withContext(Dispatchers.IO) {
                    LiveryClient.estimateMissingDownloadBytes(context, prefetchedDetail.data.items)
                }
                if (neededBytes > 0L && neededBytes > curQuota.remainingBytes) {
                    withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
                    loadingExistingPack = false
                    loadExistingProgress = ""
                    quotaFlowState.openInsufficient(neededBytes, curQuota)
                    return false
                }
            }
            val dlRes = withContext(Dispatchers.IO) {
                LiveryClient.downloadPackToLocal(context, packId) { done, tot ->
                    loadExistingProgress = "$done/$tot"
                }
            }
            if (dlRes is LiveryClient.Result.Err) {
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
                loadingExistingPack = false
                loadExistingProgress = ""
                if (dlRes.quotaExceeded) {
                    quotaFlowState.openInsufficient(dlRes.requiredBytes, dlRes.quota ?: curQuota)
                } else {
                    Toast.makeText(context, dlRes.message, Toast.LENGTH_LONG).show()
                }
                return false
            }
        }
        val detailRes = if (prefetchedDetail is LiveryClient.Result.Ok) {
            prefetchedDetail
        } else {
            withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(packId) }
        }
        loadingExistingPack = false
        loadExistingProgress = ""
        return when (detailRes) {
            is LiveryClient.Result.Ok -> {
                val det = detailRes.data
                vm.applyLoadedPack(det, vm.seasons, preserveUserEdits = false)
                vm.activeLockKey = (lockRes as? LiveryClient.Result.Ok)?.data?.lockKey
                vm.startLockHeartbeat(
                    category = det.category,
                    targetPackId = det.id,
                    era = det.era,
                    seasonYear = det.seasonYear,
                    gpId = det.gpId,
                    title = det.title,
                    forNewUpload = false,
                )
                true
            }
            is LiveryClient.Result.Err -> {
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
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
                val begRes = withContext(Dispatchers.IO) { LiveryClient.beginDraftEdit(found.id, sessionId = vm.lockSessionId) }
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
                vm.skipProofRequirement = found.skipProofRequirement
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
                vm.rejectedReviewReason = if (found.status == "rejected_editable" || found.status == "mod_removed") found.reviewReason.trim() else ""
                vm.rejectedReasonLabel = if (found.status == "mod_removed") "审核员撤回原因" else "审核员打回原因"
                vm.deletedInheritedKeys.clear()
                found.deletedSlotKeys.forEach { vm.deletedInheritedKeys[it] = true }
                vm.inheritedFlagOverrides.clear()
                found.flagOverrides.forEach { vm.inheritedFlagOverrides[it.slotKey] = it }
                vm.remoteStagedSlots.clear()
                vm.dirtyStagedFlagKeys.clear()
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
                vm.startLockHeartbeat(
                    category = found.category,
                    targetPackId = found.targetPackId,
                    submissionId = found.id,
                    era = fEra,
                    seasonYear = found.seasonYear,
                    gpId = found.gpId,
                    title = found.title,
                    forNewUpload = found.targetPackId == null,
                )
            }
        } else if (prefillTargetPackId != null) {
            val lockRes = withContext(Dispatchers.IO) {
                LiveryClient.acquireEditLock(
                    sessionId = vm.lockSessionId,
                    category = prefillCategory ?: "fictional",
                    targetPackId = prefillTargetPackId,
                    era = prefillEra,
                    seasonYear = prefillYear,
                    gpId = prefillGpId,
                    forNewUpload = false,
                )
            }
            if (lockRes is LiveryClient.Result.Err) {
                Toast.makeText(context, lockRes.message, Toast.LENGTH_LONG).show()
                navigator.pop()
                return@LaunchedEffect
            }
            val packRes = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(prefillTargetPackId) }
            if (packRes is LiveryClient.Result.Ok) {
                val det = packRes.data
                vm.applyLoadedPack(det, loadedSeasons, preserveUserEdits = false)
                vm.activeLockKey = (lockRes as? LiveryClient.Result.Ok)?.data?.lockKey
                vm.startLockHeartbeat(
                    category = det.category,
                    targetPackId = det.id,
                    era = det.era,
                    seasonYear = det.seasonYear,
                    gpId = det.gpId,
                    title = det.title,
                    forNewUpload = false,
                )
            } else if (packRes is LiveryClient.Result.Err) {
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
                Toast.makeText(context, packRes.message, Toast.LENGTH_LONG).show()
                navigator.pop()
                return@LaunchedEffect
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
            val matchRes = withContext(Dispatchers.IO) {
                LiveryClient.matchRealPack(
                    category = catNow,
                    year = curSeason.year,
                    era = eraNow,
                    gpId = if (catNow == "real_special") curGp?.id else null,
                    sessionId = vm.lockSessionId,
                )
            }
            if (matchRes is LiveryClient.Result.Ok) {
                vm.matchReal = matchRes.data
            }
            return@LaunchedEffect
        }

        val classKey = "$catNow:$eraNow:${curSeason.year}:${if (catNow == "real_special") curGp?.id ?: 0 else 0}"
        val (r, localList) = withContext(Dispatchers.IO) {
            val matchRes = LiveryClient.matchRealPack(
                category = catNow,
                year = curSeason.year,
                era = eraNow,
                gpId = if (catNow == "real_special") curGp?.id else null,
                sessionId = vm.lockSessionId,
            )
            matchRes to LiveryStore.loadDownloads(context)
        }
        if (r is LiveryClient.Result.Ok) {
            if (r.data.isLocked) {
                vm.matchReal = null
                vm.stopLockHeartbeat()
                vm.activeLockKey = null
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
                Toast.makeText(
                    context,
                    r.data.lockMessage.ifBlank { "该涂装当前已有提交正在审核或正由其他车手编辑中，请稍后再试" },
                    Toast.LENGTH_LONG,
                ).show()
                vm.eraIdx = -1
            } else {
                vm.matchReal = r.data
                if (r.data.exists && !r.data.existingPackId.isNullOrBlank()) {
                    vm.stopLockHeartbeat()
                    vm.activeLockKey = null
                    withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
                    refreshExistingPromptButton(r.data, localList)
                    if (vm.promptedExistingKey != classKey) {
                        vm.promptedExistingKey = classKey
                        existingDialogMounted = true
                        existingDialogShow = true
                    }
                } else {
                    val lockRes = withContext(Dispatchers.IO) {
                        LiveryClient.acquireEditLock(
                            sessionId = vm.lockSessionId,
                            category = catNow,
                            seasonYear = curSeason.year,
                            era = eraNow,
                            gpId = if (catNow == "real_special") curGp?.id else null,
                            forNewUpload = true,
                        )
                    }
                    when (lockRes) {
                        is LiveryClient.Result.Ok -> {
                            vm.activeLockKey = lockRes.data.lockKey
                            vm.startLockHeartbeat(
                                category = catNow,
                                era = eraNow,
                                seasonYear = curSeason.year,
                                gpId = if (catNow == "real_special") curGp?.id else null,
                                forNewUpload = true,
                            )
                        }
                        is LiveryClient.Result.Err -> {
                            vm.stopLockHeartbeat()
                            vm.activeLockKey = null
                            Toast.makeText(context, lockRes.message, Toast.LENGTH_LONG).show()
                            vm.eraIdx = -1
                        }
                    }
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

    LaunchedEffect(cat, classificationComplete, vm.customTitle, vm.targetPackId, vm.existingPackLoaded, vm.initialLoaded, lockedEra, curSeason, curGp) {
        if (!vm.initialLoaded || vm.targetPackId != null || vm.existingPackLoaded) return@LaunchedEffect
        if (cat != "fictional") {
            vm.fictionalLockError = null
            if (!classificationComplete && vm.activeLockKey != null) {
                vm.stopLockHeartbeat()
                vm.activeLockKey = null
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
            }
            return@LaunchedEffect
        }
        if (!classificationComplete) {
            vm.fictionalLockError = null
            if (vm.activeLockKey != null) {
                vm.stopLockHeartbeat()
                vm.activeLockKey = null
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
            }
            return@LaunchedEffect
        }
        val clean = vm.customTitle.trim().replace(Regex("\\s+"), " ")
        val runes = clean.codePointCount(0, clean.length)
        if (runes < 2) {
            vm.fictionalLockError = null
            if (vm.activeLockKey != null) {
                vm.stopLockHeartbeat()
                vm.activeLockKey = null
                withContext(Dispatchers.IO) { LiveryClient.releaseEditLock(vm.lockSessionId) }
            }
            return@LaunchedEffect
        }
        delay(350L)
        val lRes = withContext(Dispatchers.IO) {
            LiveryClient.acquireEditLock(
                sessionId = vm.lockSessionId,
                category = "fictional",
                era = if (allowMixEra) null else lockedEra,
                title = clean,
                forNewUpload = true,
            )
        }
        when (lRes) {
            is LiveryClient.Result.Ok -> {
                vm.fictionalLockError = null
                vm.activeLockKey = lRes.data.lockKey
                vm.startLockHeartbeat(
                    category = "fictional",
                    era = if (allowMixEra) null else lockedEra,
                    title = clean,
                    forNewUpload = true,
                )
            }
            is LiveryClient.Result.Err -> {
                vm.fictionalLockError = lRes.message
                vm.stopLockHeartbeat()
                vm.activeLockKey = null
            }
        }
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

    val baseAutoRealTitle = if ((cat == "real_regular" || cat == "real_special") && curSeason != null && (cat == "real_regular" || curGp != null)) {
        LiveryConstants.standardRealTitle(
            category = cat,
            year = curSeason.year,
            gpName = curGp?.gpName ?: "",
        )
    } else {
        ""
    }
    val autoRealTitle = when {
        cat != "real_regular" && cat != "real_special" -> ""
        vm.matchReal?.expectedTitle?.isNotBlank() == true -> vm.matchReal!!.expectedTitle
        (vm.existingPackLoaded || prefillTargetPackId != null || prefillSubmissionId != null) && vm.customTitle.isNotBlank() -> vm.customTitle
        else -> baseAutoRealTitle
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
        val (cleanDeletes, cleanFlags) = vm.computeServerAlignedDraftEdits()

        val metaSig = buildString(128) {
            append(vm.targetPackId ?: "").append('|')
            append(effAction).append('|').append(effPackKind).append('|')
            append(catNow).append('|').append(eraNow ?: -1).append('|')
            append(curSeason?.year ?: -1).append('|').append(curGp?.id ?: -1).append('|')
            append(vm.copyrightIdx).append('|').append(effTitle).append('|')
            append(vm.customDesc.trim()).append('|').append(vm.reviewNote.trim()).append('|')
            append(cleanDeletes.sorted().joinToString(",")).append('|')
            append(cleanFlags.sortedBy { it.slotKey }.joinToString(",") { "${it.slotKey}:${it.paintMetallic}:${it.finishMatte}:${it.displayTeamId}:${it.driverId}" })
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
                sessionId = vm.lockSessionId,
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
        if (vm.hasLocalEdits || vm.pendingHelmetSwaps.isNotEmpty() || (!vm.isPreExistingDraft && vm.editingSubmissionId != null)) {
            exitDialogMounted = true
            exitDialogShow = true
        } else if (vm.isPreExistingDraft && vm.editingSubmissionId != null) {
            val sid = vm.editingSubmissionId!!
            scope.launch {
                exitBusy = true
                try {
                    withContext(Dispatchers.IO) { LiveryClient.commitDraftEdit(sid, sessionId = vm.lockSessionId) }
                    vm.releaseLockOnExit(alreadyReleasedOnServer = true)
                } finally {
                    exitBusy = false
                }
                navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
            }
        } else {
            vm.releaseLockOnExit(alreadyReleasedOnServer = false)
            navigator.pop()
        }
    }

    BackHandler(enabled = !exitBusy) {
        handleComposerExit()
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = if (vm.targetPackId != null) "编辑涂装" else "上传涂装",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { handleComposerExit() })
                },
            )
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
                    if (vm.rejectedReviewReason.isNotBlank()) {
                        item(key = "rejected_reason_banner") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "${vm.rejectedReasonLabel}：${vm.rejectedReviewReason}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (vm.rejectedReasonLabel.contains("撤回")) colorScheme.error else Color(0xFFD97706),
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                    }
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
                                                    vm.teamDisplayPairings.clear()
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
                                        if (!vm.fictionalLockError.isNullOrBlank()) {
                                            Text(
                                                text = vm.fictionalLockError!!,
                                                fontSize = 12.sp,
                                                color = colorScheme.error,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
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
                                                text = when {
                                                    vm.skipProofRequirement -> "该涂装已通过原创核验，重新提交无需再次上传工程截图（可选补充，最多 6 张）"
                                                    vm.targetPackId == null -> "请提供工程文件截图（1–6 张）"
                                                    else -> "可补充工程文件截图（更新时可选，最多 6 张）"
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
                                            vm.remoteProofFiles.forEachIndexed { rIdx, rp ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(76.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(colorScheme.secondaryContainer)
                                                        .clickable {
                                                            viewingProofUrls = vm.remoteProofFiles.map { it.fullUrl }
                                                            viewingProofIdx = rIdx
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
                                    val selectedYearVal = curSeason?.year
                                    val needsTeamSplit = LiveryHistoryCatalog.needsDisplayTeamSplit(cat, selectedYearVal)
                                    LiveryWideValueDropdownRow(
                                        title = if (needsTeamSplit) "模型车队" else "车队",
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
                                    if (needsTeamSplit && curTeam != null && selectedYearVal != null) {
                                        val allYearCtors = remember(selectedYearVal) {
                                            LiveryHistoryCatalog.constructorsForYear(context, selectedYearVal)
                                        }
                                        // Hide display teams already paired with OTHER model teams that have >=1 image slot.
                                        val usedByOtherTeams = remember(
                                            allKeys.toSet(),
                                            vm.teamDisplayPairings.toMap(),
                                            curTeam.teamId,
                                            resolvedEraForCount,
                                        ) {
                                            val taken = mutableSetOf<String>()
                                            vm.teamDisplayPairings.forEach { (otherTid, cid) ->
                                                if (otherTid != curTeam.teamId && cid.isNotBlank()) {
                                                    val hasAny = LIVERY_SLOT_ORDER.any { st ->
                                                        LiveryConstants.slotKey(resolvedEraForCount, otherTid, st) in allKeys
                                                    }
                                                    if (hasAny) taken.add(cid)
                                                }
                                            }
                                            taken
                                        }
                                        val availCtors = remember(allYearCtors, usedByOtherTeams) {
                                            allYearCtors.filter { it.id !in usedByOtherTeams }
                                        }
                                        val currentDispId = vm.teamDisplayPairings[curTeam.teamId]
                                            ?: LIVERY_SLOT_ORDER.firstNotNullOfOrNull { st ->
                                                val sk = LiveryConstants.slotKey(resolvedEraForCount, curTeam.teamId, st)
                                                vm.localPickedFiles[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                                    ?: vm.remoteStagedSlots[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                                    ?: vm.inheritedFlagOverrides[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                                    ?: vm.inheritedSlots[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                            }.orEmpty()
                                        val dispIdx = availCtors.indexOfFirst { it.id == currentDispId }
                                        LiveryWideValueDropdownRow(
                                            title = "涂装车队",
                                            items = availCtors.map { it.name },
                                            selectedIndex = dispIdx,
                                            placeholder = "待选择",
                                            enabled = availCtors.isNotEmpty() && !blockedByExistingPack,
                                            onSelectedIndexChange = { nextIdx ->
                                                val chosen = availCtors.getOrNull(nextIdx) ?: return@LiveryWideValueDropdownRow
                                                if (chosen.id == currentDispId) return@LiveryWideValueDropdownRow
                                                vm.teamDisplayPairings[curTeam.teamId] = chosen.id
                                                LIVERY_SLOT_ORDER.forEach { st ->
                                                    val sk = LiveryConstants.slotKey(resolvedEraForCount, curTeam.teamId, st)
                                                    vm.localPickedFiles[sk]?.let { lp ->
                                                        vm.localPickedFiles[sk] = lp.copy(displayTeamId = chosen.id, driverId = "")
                                                    }
                                                    vm.remoteStagedSlots[sk]?.let { rs ->
                                                        vm.remoteStagedSlots[sk] = rs.copy(
                                                            displayTeamId = chosen.id,
                                                            displayTeamName = chosen.name,
                                                            driverId = "",
                                                            driverName = "",
                                                        )
                                                        val pairForTeam = resolvedEraForCount to curTeam.teamId
                                                        val isHelmetForTeam = st == LiveryConstants.SLOT_HELMET_1 || st == LiveryConstants.SLOT_HELMET_2
                                                        val flagSeq = vm.markStagedFlagsDirty(sk)
                                                        triggerImmediateDraftSync { sid ->
                                                            if (isHelmetForTeam) {
                                                                vm.flushPendingHelmetSwaps(context, sid, onlyTeam = pairForTeam, updateUi = false)
                                                            }
                                                            vm.syncStagedSlotFlags(
                                                                sid = sid,
                                                                slotKey = sk,
                                                                expectedSeq = flagSeq,
                                                                displayTeamId = chosen.id,
                                                                driverId = "",
                                                            )
                                                        }
                                                    }
                                                    if (sk !in vm.deletedInheritedKeys) {
                                                        vm.inheritedSlots[sk]?.let { inh ->
                                                            val prevOv = vm.inheritedFlagOverrides[sk]
                                                            vm.inheritedFlagOverrides[sk] = SlotFlagOverridePayload(
                                                                slotKey = sk,
                                                                paintMetallic = prevOv?.paintMetallic ?: inh.paintMetallic,
                                                                finishMatte = prevOv?.finishMatte ?: inh.finishMatte,
                                                                displayTeamId = chosen.id,
                                                                displayTeamName = chosen.name,
                                                                driverId = "",
                                                                driverName = "",
                                                            )
                                                        }
                                                    }
                                                }
                                                triggerImmediateDraftSync()
                                            },
                                        )
                                    }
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
                        val isRealForHelmet = cat == "real_regular" || cat == "real_special"
                        val yearForHelmet = curSeason?.year
                        val needsSplitHelmet = if (yearForHelmet != null) LiveryHistoryCatalog.needsDisplayTeamSplit(cat, yearForHelmet) else false
                        val effectiveCtorId = if (isRealForHelmet && yearForHelmet != null) {
                            if (needsSplitHelmet) {
                                vm.teamDisplayPairings[curTeam.teamId]
                                    ?: LIVERY_SLOT_ORDER.firstNotNullOfOrNull { st ->
                                        val sk = LiveryConstants.slotKey(activeEditEra, curTeam.teamId, st)
                                        vm.localPickedFiles[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                            ?: vm.remoteStagedSlots[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                            ?: vm.inheritedFlagOverrides[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                            ?: vm.inheritedSlots[sk]?.displayTeamId?.takeIf { it.isNotBlank() }
                                    }.orEmpty()
                            } else {
                                LiveryHistoryCatalog.modelTeamConstructorId(curTeam.teamId).orEmpty()
                            }
                        } else {
                            ""
                        }
                        item(key = "team_slots_${activeEditEra}_${curTeam.teamId}") {
                            val driverOpts = remember(yearForHelmet, effectiveCtorId) {
                                if (yearForHelmet != null && effectiveCtorId.isNotBlank()) {
                                    LiveryHistoryCatalog.driversForYearAndConstructor(context, yearForHelmet, effectiveCtorId)
                                } else {
                                    emptyList()
                                }
                            }
                            val helmet1Key = LiveryConstants.slotKey(activeEditEra, curTeam.teamId, LiveryConstants.SLOT_HELMET_1)
                            val helmet2Key = LiveryConstants.slotKey(activeEditEra, curTeam.teamId, LiveryConstants.SLOT_HELMET_2)
                            val hasHelmet1 = vm.localPickedFiles.containsKey(helmet1Key) ||
                                vm.remoteStagedSlots.containsKey(helmet1Key) ||
                                (helmet1Key !in vm.deletedInheritedKeys && vm.inheritedSlots.containsKey(helmet1Key))
                            val hasHelmet2 = vm.localPickedFiles.containsKey(helmet2Key) ||
                                vm.remoteStagedSlots.containsKey(helmet2Key) ||
                                (helmet2Key !in vm.deletedInheritedKeys && vm.inheritedSlots.containsKey(helmet2Key))
                            val canSwapHelmets = hasHelmet1 || hasHelmet2

                            fun onSwapHelmetsClick() {
                                if (blockedByExistingPack) {
                                    openExistingPackDialog()
                                    return
                                }
                                if (!hasHelmet1 && !hasHelmet2) return
                                val targetEra = activeEditEra
                                val targetTeamId = curTeam.teamId
                                val targetTeamName = curTeam.teamName
                                val pair = targetEra to targetTeamId
                                val k1 = helmet1Key
                                val k2 = helmet2Key

                                val lp1 = vm.localPickedFiles[k1]
                                val lp2 = vm.localPickedFiles[k2]
                                if (lp1?.isCompressing == true || lp2?.isCompressing == true) {
                                    Toast.makeText(context, "图片处理中，请稍候片刻再互换", Toast.LENGTH_SHORT).show()
                                    return
                                }

                                // 偶数次点击：直接从互换前快照字节级还原，0 网络请求且完全可逆
                                if (vm.pendingHelmetSwaps[pair] == true) {
                                    val snaps = vm.preSwapSnapshots.remove(pair)
                                    vm.pendingHelmetSwaps.remove(pair)
                                    if (snaps != null) {
                                        fun restoreSlot(k: String, snap: PreSwapSlotSnapshot) {
                                            if (snap.picked != null) vm.localPickedFiles[k] = snap.picked else vm.localPickedFiles.remove(k)
                                            if (snap.staged != null) vm.remoteStagedSlots[k] = snap.staged else vm.remoteStagedSlots.remove(k)
                                            if (snap.wasDeletedInherited) vm.deletedInheritedKeys[k] = true else vm.deletedInheritedKeys.remove(k)
                                            if (snap.flagOverride != null) vm.inheritedFlagOverrides[k] = snap.flagOverride else vm.inheritedFlagOverrides.remove(k)
                                            if (snap.wasDirtyStagedFlags) vm.markStagedFlagsDirty(k) else vm.clearStagedFlagsDirty(k)
                                        }
                                        restoreSlot(k1, snaps.first)
                                        restoreSlot(k2, snaps.second)
                                        return
                                    }
                                }

                                val rs1 = vm.remoteStagedSlots[k1]
                                val rs2 = vm.remoteStagedSlots[k2]
                                val inh1 = if (k1 !in vm.deletedInheritedKeys) vm.inheritedSlots[k1] else null
                                val inh2 = if (k2 !in vm.deletedInheritedKeys) vm.inheritedSlots[k2] else null
                                val ov1 = vm.inheritedFlagOverrides[k1]
                                val ov2 = vm.inheritedFlagOverrides[k2]
                                if (lp1 == null && lp2 == null && rs1 == null && rs2 == null && inh1 == null && inh2 == null) {
                                    return
                                }
                                val wasDirty1 = k1 in vm.dirtyStagedFlagKeys
                                val wasDirty2 = k2 in vm.dirtyStagedFlagKeys

                                // 拍下互换前快照（用于偶数次还原 & 防止草稿元数据保存泄漏乐观删除状态）
                                vm.preSwapSnapshots[pair] = Pair(
                                    PreSwapSlotSnapshot(
                                        picked = lp1,
                                        staged = rs1,
                                        wasDeletedInherited = k1 in vm.deletedInheritedKeys,
                                        flagOverride = ov1,
                                        wasDirtyStagedFlags = wasDirty1,
                                    ),
                                    PreSwapSlotSnapshot(
                                        picked = lp2,
                                        staged = rs2,
                                        wasDeletedInherited = k2 in vm.deletedInheritedKeys,
                                        flagOverride = ov2,
                                        wasDirtyStagedFlags = wasDirty2,
                                    ),
                                )

                                fun inheritedToPreview(
                                    inh: LiveryItemDetail,
                                    ov: SlotFlagOverridePayload?,
                                    dstSlotType: String,
                                    dstKey: String,
                                ): SubmissionSlotPreview {
                                    val dispId = ov?.displayTeamId?.takeIf { it.isNotBlank() } ?: inh.displayTeamId
                                    val dispName = ov?.displayTeamName?.takeIf { it.isNotBlank() }
                                        ?: if (dispId.isNotBlank()) LiveryHistoryCatalog.constructorName(context, dispId) else inh.displayTeamName
                                    val drvId = LiveryUploadSlotLogic.resolveEffectiveSlotDriverId(
                                        hasPicked = false,
                                        pickedDriverId = null,
                                        hasStaged = false,
                                        stagedDriverId = null,
                                        flagOverride = ov,
                                        inherited = inh,
                                    )
                                    val drvName = if (drvId.isBlank()) {
                                        ""
                                    } else {
                                        ov?.driverName?.takeIf { it.isNotBlank() }
                                            ?: LiveryHistoryCatalog.driverName(context, drvId).ifBlank { inh.driverName }
                                    }
                                    return SubmissionSlotPreview(
                                        slotKey = dstKey,
                                        era = inh.era,
                                        teamId = inh.teamId,
                                        teamName = targetTeamName,
                                        slotType = dstSlotType,
                                        slotLabel = LiveryConstants.slotDisplayLabel(dstSlotType, drvName),
                                        paintMetallic = ov?.paintMetallic ?: inh.paintMetallic,
                                        finishMatte = ov?.finishMatte ?: inh.finishMatte,
                                        width = 1024,
                                        height = 1024,
                                        previewUrl = inh.previewUrl,
                                        displayTeamId = dispId,
                                        displayTeamName = dispName,
                                        driverId = drvId,
                                        driverName = drvName,
                                    )
                                }

                                // 0ms 纯本地互换（不发任何网络请求；留到提交 / 保存草稿 / 后续单槽操作时再按需 flush 一次）
                                val newStaged1: SubmissionSlotPreview? = when {
                                    lp2 != null -> null
                                    rs2 != null -> rs2.copy(
                                        slotKey = k1,
                                        slotType = LiveryConstants.SLOT_HELMET_1,
                                        slotLabel = LiveryConstants.slotDisplayLabel(LiveryConstants.SLOT_HELMET_1, rs2.driverName),
                                    )
                                    inh2 != null -> inheritedToPreview(inh2, ov2, LiveryConstants.SLOT_HELMET_1, k1)
                                    else -> null
                                }
                                val newStaged2: SubmissionSlotPreview? = when {
                                    lp1 != null -> null
                                    rs1 != null -> rs1.copy(
                                        slotKey = k2,
                                        slotType = LiveryConstants.SLOT_HELMET_2,
                                        slotLabel = LiveryConstants.slotDisplayLabel(LiveryConstants.SLOT_HELMET_2, rs1.driverName),
                                    )
                                    inh1 != null -> inheritedToPreview(inh1, ov1, LiveryConstants.SLOT_HELMET_2, k2)
                                    else -> null
                                }

                                if (lp2 != null) {
                                    vm.localPickedFiles[k1] = lp2.copy(slotType = LiveryConstants.SLOT_HELMET_1)
                                } else {
                                    vm.localPickedFiles.remove(k1)
                                }
                                if (lp1 != null) {
                                    vm.localPickedFiles[k2] = lp1.copy(slotType = LiveryConstants.SLOT_HELMET_2)
                                } else {
                                    vm.localPickedFiles.remove(k2)
                                }

                                if (newStaged1 != null) {
                                    vm.remoteStagedSlots[k1] = newStaged1
                                } else {
                                    vm.remoteStagedSlots.remove(k1)
                                }
                                if (newStaged2 != null) {
                                    vm.remoteStagedSlots[k2] = newStaged2
                                } else {
                                    vm.remoteStagedSlots.remove(k2)
                                }
                                if (newStaged1 != null && wasDirty2) vm.markStagedFlagsDirty(k1) else vm.clearStagedFlagsDirty(k1)
                                if (newStaged2 != null && wasDirty1) vm.markStagedFlagsDirty(k2) else vm.clearStagedFlagsDirty(k2)

                                val nowHas1 = lp2 != null || newStaged1 != null
                                val nowHas2 = lp1 != null || newStaged2 != null
                                if (nowHas1) {
                                    vm.deletedInheritedKeys.remove(k1)
                                } else if (k1 in vm.inheritedSlots) {
                                    vm.deletedInheritedKeys[k1] = true
                                }
                                if (nowHas2) {
                                    vm.deletedInheritedKeys.remove(k2)
                                } else if (k2 in vm.inheritedSlots) {
                                    vm.deletedInheritedKeys[k2] = true
                                }
                                vm.inheritedFlagOverrides.remove(k1)
                                vm.inheritedFlagOverrides.remove(k2)
                                vm.pendingHelmetSwaps[pair] = true
                            }

                            val isActiveAeroEdit = activeEditEra == LiveryConstants.ERA_ACTIVE_AERO
                            val isTabletGrid = isTabletContainer()
                            LiveryDynamicSlotGridCard(
                                slotTypes = LIVERY_SLOT_ORDER,
                                rowOverlay = { rowSlots, slotColumns ->
                                    val idx1 = rowSlots.indexOf(LiveryConstants.SLOT_HELMET_1)
                                    val idx2 = rowSlots.indexOf(LiveryConstants.SLOT_HELMET_2)
                                    if (idx1 >= 0 && idx2 == idx1 + 1) {
                                        val isActive = hasHelmet1 || hasHelmet2
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .layout { measurable, constraints ->
                                                    val placeable = measurable.measure(
                                                        constraints.copy(minWidth = 0, minHeight = 0),
                                                    )
                                                    val rowWidth = constraints.maxWidth
                                                    val gapPx = 10.dp.roundToPx()
                                                    val cellW = (rowWidth - gapPx * (slotColumns - 1)) / slotColumns.toFloat()
                                                    val seamCenterX = ((idx1 + 1) * cellW + idx1 * gapPx + gapPx / 2f).toInt()
                                                    val headerHeightPx = (if (isActiveAeroEdit) 38.dp else 24.dp).roundToPx()
                                                    val offsetY = ((headerHeightPx - placeable.height) / 2).coerceAtLeast(0)
                                                    layout(rowWidth, headerHeightPx.coerceAtLeast(placeable.height)) {
                                                        placeable.placeRelative(
                                                            x = seamCenterX - placeable.width / 2,
                                                            y = offsetY,
                                                        )
                                                    }
                                                },
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(width = 40.dp, height = 24.dp)
                                                    .clip(CircleShape)
                                                    .clickable(
                                                        enabled = canSwapHelmets,
                                                        role = Role.Button,
                                                        onClick = { onSwapHelmetsClick() },
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(24.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            if (isActive) {
                                                                colorScheme.primary
                                                            } else {
                                                                colorScheme.secondaryContainer
                                                            },
                                                        ),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        imageVector = SwapHarpoonsIcon,
                                                        contentDescription = "互换一号与二号车手头盔",
                                                        tint = if (isActive) {
                                                            Color.White
                                                        } else {
                                                            colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f)
                                                        },
                                                        modifier = Modifier.size(15.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                },
                            ) { slotType, cellModifier ->
                                val sKey = LiveryConstants.slotKey(activeEditEra, curTeam.teamId, slotType)
                                val picked = vm.localPickedFiles[sKey]
                                val staged = vm.remoteStagedSlots[sKey]
                                val inherited = if (sKey !in vm.deletedInheritedKeys) vm.inheritedSlots[sKey] else null
                                val hasSlotImage = picked != null || staged != null || inherited != null
                                val isHelmetSlot = slotType == LiveryConstants.SLOT_HELMET_1 || slotType == LiveryConstants.SLOT_HELMET_2
                                val showDriverDropdown = isHelmetSlot && isRealForHelmet && yearForHelmet != null &&
                                    hasSlotImage && effectiveCtorId.isNotBlank() && driverOpts.isNotEmpty()
                                val driverFooter: (@Composable () -> Unit)? = if (showDriverDropdown) {
                                    {
                                        val hOv = vm.inheritedFlagOverrides[sKey]
                                        val curDriverId = LiveryUploadSlotLogic.resolveEffectiveSlotDriverId(
                                            hasPicked = picked != null,
                                            pickedDriverId = picked?.driverId,
                                            hasStaged = staged != null,
                                            stagedDriverId = staged?.driverId,
                                            flagOverride = hOv,
                                            inherited = inherited,
                                        )
                                        val selIdx = driverOpts.indexOfFirst { it.id == curDriverId }
                                        val shortNameCounts = driverOpts.groupingBy { LiveryConstants.driverShortName(it.name) }.eachCount()
                                        val driverDisplayItems = driverOpts.map { opt ->
                                            val short = LiveryConstants.driverShortName(opt.name)
                                            if ((shortNameCounts[short] ?: 0) > 1) opt.name else short
                                        }
                                        LiveryCompactSlotDropdown(
                                            items = driverDisplayItems,
                                            selectedIndex = selIdx,
                                            placeholder = "选择车手",
                                            enabled = !blockedByExistingPack,
                                            onSelectedIndexChange = { nextIdx ->
                                                val drv = driverOpts.getOrNull(nextIdx) ?: return@LiveryCompactSlotDropdown
                                                if (drv.id == curDriverId) return@LiveryCompactSlotDropdown
                                                val dispCtorName = if (needsSplitHelmet && effectiveCtorId.isNotBlank()) {
                                                    LiveryHistoryCatalog.constructorName(context, effectiveCtorId)
                                                } else {
                                                    ""
                                                }
                                                if (picked != null) {
                                                    vm.localPickedFiles[sKey] = picked.copy(
                                                        displayTeamId = if (needsSplitHelmet) effectiveCtorId else "",
                                                        driverId = drv.id,
                                                    )
                                                    triggerImmediateDraftSync()
                                                } else if (staged != null) {
                                                    vm.remoteStagedSlots[sKey] = staged.copy(
                                                        displayTeamId = if (needsSplitHelmet) effectiveCtorId else "",
                                                        displayTeamName = dispCtorName,
                                                        driverId = drv.id,
                                                        driverName = drv.name,
                                                        slotLabel = LiveryConstants.slotDisplayLabel(staged.slotType, drv.name),
                                                    )
                                                    val teamPairForSync = activeEditEra to curTeam.teamId
                                                    val flagSeq = vm.markStagedFlagsDirty(sKey)
                                                    triggerImmediateDraftSync(skipMetaIfUnchanged = true) { sid ->
                                                        vm.flushPendingHelmetSwaps(context, sid, onlyTeam = teamPairForSync, updateUi = false)
                                                        vm.syncStagedSlotFlags(
                                                            sid = sid,
                                                            slotKey = sKey,
                                                            expectedSeq = flagSeq,
                                                            displayTeamId = if (needsSplitHelmet) effectiveCtorId else null,
                                                            driverId = drv.id,
                                                        )
                                                    }
                                                } else if (inherited != null) {
                                                    vm.inheritedFlagOverrides[sKey] = SlotFlagOverridePayload(
                                                        slotKey = sKey,
                                                        paintMetallic = hOv?.paintMetallic ?: inherited.paintMetallic,
                                                        finishMatte = hOv?.finishMatte ?: inherited.finishMatte,
                                                        displayTeamId = if (needsSplitHelmet) effectiveCtorId else hOv?.displayTeamId.orEmpty(),
                                                        displayTeamName = if (needsSplitHelmet) dispCtorName else hOv?.displayTeamName.orEmpty(),
                                                        driverId = drv.id,
                                                        driverName = drv.name,
                                                    )
                                                    triggerImmediateDraftSync()
                                                }
                                            },
                                        )
                                    }
                                } else {
                                    null
                                }
                                val tCamSubtitle = LiveryConstants.activeAeroHelmetTCamLabel(activeEditEra, slotType)
                                val reserveTCamSpace = isActiveAeroEdit && (isHelmetSlot || isTabletGrid)
                                LiveryUploadSlotGridCell(
                                    modifier = cellModifier,
                                    slotType = slotType,
                                    picked = picked,
                                    staged = staged,
                                    inherited = inherited,
                                    subtitle = tCamSubtitle,
                                    reserveSubtitleSpace = reserveTCamSpace,
                                    footerContent = driverFooter,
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
                                            vm.slotCompressJobs.remove(sKey)?.cancel()
                                            vm.localPickedFiles.remove(sKey)
                                            vm.clearStagedFlagsDirty(sKey)
                                            if (staged == null && inherited == null) {
                                                vm.inheritedFlagOverrides.remove(sKey)
                                            }
                                            triggerImmediateDraftSync()
                                        } else if (staged != null) {
                                            vm.remoteStagedSlots.remove(sKey)
                                            vm.clearStagedFlagsDirty(sKey)
                                            if (sKey in vm.inheritedSlots) {
                                                vm.deletedInheritedKeys[sKey] = true
                                                vm.inheritedFlagOverrides.remove(sKey)
                                            }
                                            val teamPairForDel = activeEditEra to curTeam.teamId
                                            val isHelmetForDel = isHelmetSlot
                                            triggerImmediateDraftSync { sid ->
                                                if (isHelmetForDel) {
                                                    vm.flushPendingHelmetSwaps(context, sid, onlyTeam = teamPairForDel, updateUi = false)
                                                }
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
                                    val metallicVal = if ((liveryPicked?.paintMetallic ?: liveryStaged?.paintMetallic ?: liveryOverride?.paintMetallic ?: liveryInherited?.paintMetallic ?: 0) == 1) 1 else 0
                                    val matteVal = if ((liveryPicked?.finishMatte ?: liveryStaged?.finishMatte ?: liveryOverride?.finishMatte ?: liveryInherited?.finishMatte ?: 0) == 1) 1 else 0
                                    // 本页 Scaffold 设置了 popupHost = { }，下拉框必须走默认 renderInRootScaffold = true 渲染到根宿主
                                    LiveryWideValueDropdownRow(
                                        items = remember { listOf("实色", "金属") },
                                        selectedIndex = metallicVal,
                                        title = "色漆层",
                                        onSelectedIndexChange = { nv ->
                                            if (nv == metallicVal) return@LiveryWideValueDropdownRow
                                            if (liveryPicked != null) {
                                                vm.localPickedFiles[liveryKey] = liveryPicked.copy(paintMetallic = nv)
                                                triggerImmediateDraftSync()
                                            } else if (liveryStaged != null) {
                                                vm.remoteStagedSlots[liveryKey] = liveryStaged.copy(paintMetallic = nv)
                                                val flagSeq = vm.markStagedFlagsDirty(liveryKey)
                                                triggerImmediateDraftSync { sid ->
                                                    vm.syncStagedSlotFlags(
                                                        sid = sid,
                                                        slotKey = liveryKey,
                                                        expectedSeq = flagSeq,
                                                        paintMetallic = nv,
                                                        finishMatte = matteVal,
                                                    )
                                                }
                                            } else if (liveryInherited != null) {
                                                if (nv == liveryInherited.paintMetallic && matteVal == liveryInherited.finishMatte) {
                                                    vm.inheritedFlagOverrides.remove(liveryKey)
                                                } else {
                                                    vm.inheritedFlagOverrides[liveryKey] = SlotFlagOverridePayload(
                                                        slotKey = liveryKey,
                                                        paintMetallic = nv,
                                                        finishMatte = matteVal,
                                                    )
                                                }
                                                triggerImmediateDraftSync()
                                            }
                                        },
                                    )
                                    LiveryWideValueDropdownRow(
                                        items = remember { listOf("亮面", "哑光") },
                                        selectedIndex = matteVal,
                                        title = "清漆层",
                                        onSelectedIndexChange = { nv ->
                                            if (nv == matteVal) return@LiveryWideValueDropdownRow
                                            if (liveryPicked != null) {
                                                vm.localPickedFiles[liveryKey] = liveryPicked.copy(finishMatte = nv)
                                                triggerImmediateDraftSync()
                                            } else if (liveryStaged != null) {
                                                vm.remoteStagedSlots[liveryKey] = liveryStaged.copy(finishMatte = nv)
                                                val flagSeq = vm.markStagedFlagsDirty(liveryKey)
                                                triggerImmediateDraftSync { sid ->
                                                    vm.syncStagedSlotFlags(
                                                        sid = sid,
                                                        slotKey = liveryKey,
                                                        expectedSeq = flagSeq,
                                                        paintMetallic = metallicVal,
                                                        finishMatte = nv,
                                                    )
                                                }
                                            } else if (liveryInherited != null) {
                                                val prevOv = vm.inheritedFlagOverrides[liveryKey]
                                                val hasMetaOv = !prevOv?.displayTeamId.isNullOrBlank() || !prevOv?.driverId.isNullOrBlank()
                                                if (!hasMetaOv && metallicVal == liveryInherited.paintMetallic && nv == liveryInherited.finishMatte) {
                                                    vm.inheritedFlagOverrides.remove(liveryKey)
                                                } else {
                                                    vm.inheritedFlagOverrides[liveryKey] = SlotFlagOverridePayload(
                                                        slotKey = liveryKey,
                                                        paintMetallic = metallicVal,
                                                        finishMatte = nv,
                                                        displayTeamId = prevOv?.displayTeamId.orEmpty(),
                                                        displayTeamName = prevOv?.displayTeamName.orEmpty(),
                                                        driverId = prevOv?.driverId.orEmpty(),
                                                        driverName = prevOv?.driverName.orEmpty(),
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
                                    enabled = allKeys.isNotEmpty() && classificationComplete && !blockedByExistingPack && vm.fictionalLockError == null,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        if (vm.fictionalLockError != null) {
                                            Toast.makeText(context, vm.fictionalLockError!!, Toast.LENGTH_LONG).show()
                                            return@TextButton
                                        }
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
                                        if (vm.localPickedFiles.values.any { it.isCompressing }) {
                                            Toast.makeText(context, "图片正在后台极速处理中，请稍候 1–2 秒…", Toast.LENGTH_SHORT).show()
                                            return@TextButton
                                        }
                                        if (vm.targetPackId == null && !vm.skipProofRequirement && cat == "fictional" && vm.copyrightIdx == 0 && vm.localProofFiles.isEmpty() && vm.remoteProofFiles.isEmpty()) {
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

                                        // Validate display team pairing and helmet driver selections for newly uploaded/modified real-livery slots.
                                        val isRealSubmit = cat == "real_regular" || cat == "real_special"
                                        val submitYear = curSeason?.year
                                        if (isRealSubmit && submitYear != null) {
                                            fun focusTeam(targetEra: Int, targetTeamId: Int) {
                                                if (allowMixEra) {
                                                    vm.editingEraTab = if (targetEra == LiveryConstants.ERA_GROUND_EFFECT) 1 else 0
                                                }
                                                val targetTeams = LiveryConstants.teamsForEra(targetEra)
                                                val targetIdx = targetTeams.indexOfFirst { it.teamId == targetTeamId }
                                                if (targetIdx >= 0) {
                                                    vm.selectedTeamIdx = targetIdx
                                                }
                                            }

                                            val validationSnapshots = allKeys.mapNotNull { k ->
                                                val lp = vm.localPickedFiles[k]
                                                val rs = vm.remoteStagedSlots[k]
                                                val inh = if (k !in vm.deletedInheritedKeys) vm.inheritedSlots[k] else null
                                                val eraVal = lp?.era ?: rs?.era ?: inh?.era ?: return@mapNotNull null
                                                val tidVal = lp?.teamId ?: rs?.teamId ?: inh?.teamId ?: return@mapNotNull null
                                                val sTypeVal = lp?.slotType ?: rs?.slotType ?: inh?.slotType ?: return@mapNotNull null
                                                LiveryUploadSlotLogic.SlotSnapshotForValidation(
                                                    slotKey = k,
                                                    era = eraVal,
                                                    teamId = tidVal,
                                                    slotType = sTypeVal,
                                                    hasPicked = lp != null,
                                                    pickedDisplayTeamId = lp?.displayTeamId,
                                                    pickedDriverId = lp?.driverId,
                                                    hasStaged = rs != null,
                                                    stagedDisplayTeamId = rs?.displayTeamId,
                                                    stagedDriverId = rs?.driverId,
                                                    flagOverride = vm.inheritedFlagOverrides[k],
                                                    inherited = inh,
                                                )
                                            }

                                            val needsSplit = LiveryHistoryCatalog.needsDisplayTeamSplit(cat, submitYear)
                                            if (needsSplit) {
                                                val missingDisplayTeams = LiveryUploadSlotLogic.findMissingDisplayTeams(
                                                    snapshots = validationSnapshots,
                                                    teamDisplayPairings = vm.teamDisplayPairings,
                                                )
                                                if (missingDisplayTeams.isNotEmpty()) {
                                                    val first = missingDisplayTeams.first()
                                                    focusTeam(first.era, first.teamId)
                                                    Toast.makeText(
                                                        context,
                                                        LiveryUploadSlotLogic.formatMissingDisplayTeamToast(
                                                            issues = missingDisplayTeams,
                                                            includeEra = allowMixEra,
                                                        ),
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                    return@TextButton
                                                }
                                                val m2d = mutableMapOf<Int, String>()
                                                val d2m = mutableMapOf<String, Int>()
                                                for (snap in validationSnapshots) {
                                                    val tid = snap.teamId
                                                    val dispId = LiveryUploadSlotLogic.resolveEffectiveSlotDisplayTeamId(
                                                        hasPicked = snap.hasPicked,
                                                        pickedDisplayTeamId = snap.pickedDisplayTeamId,
                                                        hasStaged = snap.hasStaged,
                                                        stagedDisplayTeamId = snap.stagedDisplayTeamId,
                                                        teamDisplayPairing = vm.teamDisplayPairings[tid],
                                                        flagOverride = snap.flagOverride,
                                                        inherited = snap.inherited,
                                                    )
                                                    if (dispId.isNotBlank()) {
                                                        if (m2d[tid] != null && m2d[tid] != dispId) {
                                                            focusTeam(snap.era, tid)
                                                            Toast.makeText(context, "同一模型车队的槽位必须对应同一涂装车队", Toast.LENGTH_LONG).show()
                                                            return@TextButton
                                                        }
                                                        if (d2m[dispId] != null && d2m[dispId] != tid) {
                                                            focusTeam(snap.era, tid)
                                                            Toast.makeText(context, "同一涂装包内不同模型车队不能配对同一涂装车队", Toast.LENGTH_LONG).show()
                                                            return@TextButton
                                                        }
                                                        m2d[tid] = dispId
                                                        d2m[dispId] = tid
                                                    }
                                                }
                                            }
                                            val missingDrivers = LiveryUploadSlotLogic.findMissingHelmetDrivers(validationSnapshots)
                                            if (missingDrivers.isNotEmpty()) {
                                                val first = missingDrivers.first()
                                                focusTeam(first.era, first.teamId)
                                                Toast.makeText(
                                                    context,
                                                    LiveryUploadSlotLogic.formatMissingHelmetDriverToast(
                                                        issues = missingDrivers,
                                                        includeEra = allowMixEra,
                                                    ),
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                                return@TextButton
                                            }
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
                                                vm.pendingHelmetSwaps.isNotEmpty() ||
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
                                                    item.copy(
                                                        paintMetallic = ov.paintMetallic,
                                                        finishMatte = ov.finishMatte,
                                                        displayTeamId = ov.displayTeamId.ifBlank { item.displayTeamId },
                                                        displayTeamName = ov.displayTeamName.ifBlank { item.displayTeamName },
                                                        driverId = ov.driverId.ifBlank { item.driverId },
                                                        driverName = ov.driverName.ifBlank { item.driverName },
                                                    )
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = liveryDialogBodyMaxHeight())
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = "你选择的套装已在市场上架，不允许重复上传，是否加载已有套装并编辑更新？",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
                    }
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = liveryDialogBodyMaxHeight())
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = "你可以在上传涂装列表中继续编辑草稿，若该涂装在市场有变更，草稿会自动失效且不可再编辑。",
                            fontSize = 13.5.sp,
                            color = colorScheme.onSurface,
                        )
                    }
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
                                        vm.pendingHelmetSwaps.clear()
                                        vm.preSwapSnapshots.clear()
                                        vm.draftSaveMutex.withLock {
                                            val sid = vm.editingSubmissionId
                                            if (sid != null) {
                                                withContext(Dispatchers.IO) {
                                                    if (!vm.isPreExistingDraft) {
                                                        LiveryClient.discardDraft(sid)
                                                    } else {
                                                        LiveryClient.revertDraftEdit(sid, sessionId = vm.lockSessionId)
                                                    }
                                                }
                                            }
                                        }
                                        vm.releaseLockOnExit(alreadyReleasedOnServer = false)
                                    } finally {
                                        exitBusy = false
                                    }
                                    exitDialogShow = false
                                    LiveryStore.notifyRemoteMutated()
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
                                    var saveOk = true
                                    try {
                                        val pendingBg = synchronized(vm.inFlightUploadJobs) { vm.inFlightUploadJobs.toList() }
                                        if (pendingBg.isNotEmpty()) pendingBg.joinAll()
                                        vm.draftSaveMutex.withLock {
                                            val existingSid = vm.editingSubmissionId
                                            if (existingSid != null && vm.pendingHelmetSwaps.isNotEmpty()) {
                                                val swapErr = vm.flushPendingHelmetSwaps(context, existingSid, updateUi = true)
                                                if (swapErr != null) {
                                                    Toast.makeText(context, "保存互换状态失败：$swapErr", Toast.LENGTH_LONG).show()
                                                    saveOk = false
                                                    return@withLock
                                                }
                                            }
                                            val sid = saveDraftMetadataLocked()
                                            if (sid != null) {
                                                if (vm.pendingHelmetSwaps.isNotEmpty()) {
                                                    val swapErr = vm.flushPendingHelmetSwaps(context, sid, updateUi = true)
                                                    if (swapErr != null) {
                                                        Toast.makeText(context, "保存互换状态失败：$swapErr", Toast.LENGTH_LONG).show()
                                                        saveOk = false
                                                        return@withLock
                                                    }
                                                }
                                                if (vm.dirtyStagedFlagKeys.isNotEmpty()) {
                                                    val flagErr = vm.flushDirtyStagedSlotFlags(sid)
                                                    if (flagErr != null) {
                                                        Toast.makeText(context, "保存槽位属性失败：$flagErr", Toast.LENGTH_LONG).show()
                                                        saveOk = false
                                                        return@withLock
                                                    }
                                                }
                                                withContext(Dispatchers.IO) { LiveryClient.commitDraftEdit(sid, sessionId = vm.lockSessionId) }
                                            }
                                        }
                                        if (saveOk) {
                                            vm.releaseLockOnExit(alreadyReleasedOnServer = false)
                                        }
                                    } finally {
                                        exitBusy = false
                                    }
                                    if (saveOk) {
                                        exitDialogShow = false
                                        LiveryStore.notifyRemoteMutated()
                                        navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                                    }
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
                val quick = withContext(Dispatchers.IO) {
                    LiveryPngProcessor.quickInspectAndThumbnail(context, uri)
                }
                if (quick.error != null) {
                    Toast.makeText(context, quick.error, Toast.LENGTH_LONG).show()
                    return@launch
                }
                val key = LiveryConstants.slotKey(target.first, target.second, target.third)
                val isHelmetTarget = target.third == LiveryConstants.SLOT_HELMET_1 || target.third == LiveryConstants.SLOT_HELMET_2
                val seq = vm.nextPickSeq()
                vm.slotCompressJobs.remove(key)?.cancel()

                val prevPicked = vm.localPickedFiles[key]
                val prevStaged = vm.remoteStagedSlots[key]
                val prevOverride = vm.inheritedFlagOverrides[key]
                val prevInherited = vm.inheritedSlots[key]
                val wasDeletedInherited = key in vm.deletedInheritedKeys
                vm.deletedInheritedKeys.remove(key)
                vm.clearStagedFlagsDirty(key)

                val pickCat = selectedCategory()
                val pickYear = vm.seasons.getOrNull(vm.yearIdx)?.year
                val pickNeedsSplit = (pickCat == "real_regular" || pickCat == "real_special") &&
                    LiveryHistoryCatalog.needsDisplayTeamSplit(pickCat, pickYear)
                val inheritedMeta = LiveryUploadSlotLogic.resolvePickedSlotMetadata(
                    slotType = target.third,
                    hasPrevPicked = prevPicked != null,
                    prevPickedMetallic = prevPicked?.paintMetallic,
                    prevPickedMatte = prevPicked?.finishMatte,
                    prevPickedDisplayTeamId = prevPicked?.displayTeamId,
                    prevPickedDriverId = prevPicked?.driverId,
                    prevStaged = prevStaged,
                    prevOverride = prevOverride,
                    prevInherited = prevInherited,
                    wasDeletedInherited = wasDeletedInherited,
                    teamDisplayPairing = vm.teamDisplayPairings[target.second],
                    needsDisplayTeamSplit = pickNeedsSplit,
                )

                val fastBytes = quick.fastPassThroughBytes
                val pickedObj = LocalPickedSlotFile(
                    era = target.first,
                    teamId = target.second,
                    slotType = target.third,
                    pngBytes = fastBytes ?: ByteArray(0),
                    width = quick.targetEdge,
                    height = quick.targetEdge,
                    paintMetallic = inheritedMeta.paintMetallic,
                    finishMatte = inheritedMeta.finishMatte,
                    previewBitmap = quick.previewBitmap,
                    isCompressing = fastBytes == null,
                    pickSeq = seq,
                    displayTeamId = inheritedMeta.displayTeamId,
                    driverId = inheritedMeta.driverId,
                )
                vm.localPickedFiles[key] = pickedObj

                lateinit var slotJob: Job
                slotJob = scope.launch {
                    val readyObj = if (fastBytes != null) {
                        pickedObj
                    } else {
                        val compressed = vm.compressSemaphore.withPermit {
                            withContext(Dispatchers.Default) {
                                LiveryPngProcessor.processBytes(quick.rawBytes!!, generatePreview = false)
                            }
                        }
                        if (compressed.error != null || compressed.bytes == null) {
                            if (vm.localPickedFiles[key]?.pickSeq == seq) {
                                vm.localPickedFiles.remove(key)
                            }
                            Toast.makeText(context, compressed.error ?: "图片压缩失败", Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        val latest = vm.localPickedFiles[key]
                        if (latest == null || latest.pickSeq != seq) {
                            return@launch
                        }
                        val updated = latest.copy(
                            pngBytes = compressed.bytes,
                            width = compressed.width,
                            height = compressed.height,
                            isCompressing = false,
                        )
                        vm.localPickedFiles[key] = updated
                        if (!compressed.optimizationSummary.isNullOrBlank()) {
                            Toast.makeText(context, compressed.optimizationSummary, Toast.LENGTH_SHORT).show()
                        }
                        updated
                    }
                    vm.hasLocalEdits = true
                    vm.textAutoSaveJob?.cancel()
                    val sid = vm.draftSaveMutex.withLock { saveDraftMetadataLocked(skipIfUnchanged = true) }
                    if (sid == null) {
                        if (vm.draftExpiredError) {
                            navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                        }
                        return@launch
                    }
                    if (isHelmetTarget) {
                        vm.flushPendingHelmetSwaps(context, sid, onlyTeam = target.first to target.second, updateUi = false)
                    }
                    val currentPicked = vm.localPickedFiles[key]
                    if (currentPicked == null || currentPicked.pickSeq != seq) return@launch
                    val effDispTeamId = currentPicked.displayTeamId.ifBlank {
                        vm.teamDisplayPairings[currentPicked.teamId].orEmpty()
                    }
                    val upRes = withContext(Dispatchers.IO) {
                        LiveryClient.uploadDraftSlotPng(
                            submissionId = sid,
                            era = currentPicked.era,
                            teamId = currentPicked.teamId,
                            slotType = currentPicked.slotType,
                            paintMetallic = currentPicked.paintMetallic,
                            finishMatte = currentPicked.finishMatte,
                            pngBytes = readyObj.pngBytes,
                            displayTeamId = effDispTeamId,
                            driverId = currentPicked.driverId,
                        )
                    }
                    if (upRes is LiveryClient.Result.Ok) {
                        vm.uploadedPickSeqs[seq] = key
                        val latestAfterUp = vm.localPickedFiles[key]
                        if (latestAfterUp != null && latestAfterUp.pickSeq == seq) {
                            val bmp = latestAfterUp.previewBitmap
                            if (upRes.data.isNotBlank() && bmp != null) {
                                withContext(Dispatchers.IO) { LiveryClient.seedPreviewCache(context, upRes.data, bmp) }
                            }
                            val resolvedDispId = latestAfterUp.displayTeamId.ifBlank {
                                vm.teamDisplayPairings[latestAfterUp.teamId].orEmpty()
                            }
                            val resolvedDispName = LiveryHistoryCatalog.constructorName(context, resolvedDispId)
                            val resolvedDrvName = LiveryHistoryCatalog.driverName(context, latestAfterUp.driverId)
                            vm.remoteStagedSlots[key] = SubmissionSlotPreview(
                                slotKey = key,
                                era = latestAfterUp.era,
                                teamId = latestAfterUp.teamId,
                                teamName = LiveryConstants.teamsForEra(latestAfterUp.era).firstOrNull { it.teamId == latestAfterUp.teamId }?.teamName.orEmpty(),
                                slotType = latestAfterUp.slotType,
                                slotLabel = LiveryConstants.slotDisplayLabel(latestAfterUp.slotType, resolvedDrvName),
                                paintMetallic = latestAfterUp.paintMetallic,
                                finishMatte = latestAfterUp.finishMatte,
                                width = latestAfterUp.width,
                                height = latestAfterUp.height,
                                previewUrl = upRes.data,
                                displayTeamId = resolvedDispId,
                                displayTeamName = resolvedDispName,
                                driverId = latestAfterUp.driverId,
                                driverName = resolvedDrvName,
                            )
                            vm.localPickedFiles.remove(key)
                            if (LiveryUploadSlotLogic.hasSlotFlagsChangedDuringUpload(
                                    sentMetallic = currentPicked.paintMetallic,
                                    sentMatte = currentPicked.finishMatte,
                                    sentDisplayTeamId = effDispTeamId,
                                    sentDriverId = currentPicked.driverId,
                                    latestMetallic = latestAfterUp.paintMetallic,
                                    latestMatte = latestAfterUp.finishMatte,
                                    latestDisplayTeamId = resolvedDispId,
                                    latestDriverId = latestAfterUp.driverId,
                                )
                            ) {
                                val flagSeq = vm.markStagedFlagsDirty(key)
                                vm.syncStagedSlotFlags(
                                    sid = sid,
                                    slotKey = key,
                                    expectedSeq = flagSeq,
                                    paintMetallic = latestAfterUp.paintMetallic,
                                    finishMatte = latestAfterUp.finishMatte,
                                    displayTeamId = resolvedDispId,
                                    driverId = latestAfterUp.driverId,
                                )
                            }
                        }
                    } else if (upRes is LiveryClient.Result.Err && (upRes.code == 409 || upRes.code == 410)) {
                        vm.draftExpiredError = true
                        Toast.makeText(context, upRes.message, Toast.LENGTH_LONG).show()
                        navigator.setResult(RESULT_KEY_UPLOAD_CHANGED, true)
                    }
                }
                vm.slotCompressJobs[key] = slotJob
                vm.inFlightUploadJobs.add(slotJob)
                slotJob.invokeOnCompletion {
                    vm.inFlightUploadJobs.remove(slotJob)
                    vm.slotCompressJobs.remove(key, slotJob)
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

    if (proofDialogMounted && viewingProofUrls.isNotEmpty()) {
        LiveryProofFullImageDialog(
            show = proofDialogShow,
            urls = viewingProofUrls,
            initialIndex = viewingProofIdx,
            onDismissRequest = { proofDialogShow = false },
            onDismissFinished = { proofDialogMounted = false },
        )
    }

    LiveryQuotaFlowHost(
        state = quotaFlowState,
        onSubmittedSuccess = {
            scope.launch { withContext(Dispatchers.IO) { LiveryClient.fetchQuota() } }
        },
    )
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
    var onlyShowIncluded by rememberSaveable { mutableStateOf(true) }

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

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "涂装预览",
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    GlassBackIconButton(onClick = { if (!submitting) navigator.pop() })
                },
            )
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
                                            val existingSid = payload.vm.editingSubmissionId
                                            if (existingSid != null && payload.vm.pendingHelmetSwaps.isNotEmpty()) {
                                                uploadStatusText = "正在同步互换的头盔槽位…"
                                                val swapErr = payload.vm.flushPendingHelmetSwaps(context, existingSid, updateUi = true)
                                                if (swapErr != null) {
                                                    Toast.makeText(context, swapErr, Toast.LENGTH_LONG).show()
                                                    return@withLock
                                                }
                                            }
                                            val (syncedDeletes, syncedFlags) = payload.vm.computeServerAlignedDraftEdits()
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
                                                    deletedSlotKeys = syncedDeletes,
                                                    flagOverrides = syncedFlags,
                                                    sessionId = payload.vm.lockSessionId,
                                                )
                                            }
                                            if (draftRes is LiveryClient.Result.Err) {
                                                Toast.makeText(context, draftRes.message, Toast.LENGTH_LONG).show()
                                                return@withLock
                                            }
                                            val sid = (draftRes as LiveryClient.Result.Ok).data.submissionId
                                            payload.vm.editingSubmissionId = sid
                                            if (payload.vm.pendingHelmetSwaps.isNotEmpty()) {
                                                uploadStatusText = "正在同步互换的头盔槽位…"
                                                val swapErr = payload.vm.flushPendingHelmetSwaps(context, sid, updateUi = true)
                                                if (swapErr != null) {
                                                    Toast.makeText(context, swapErr, Toast.LENGTH_LONG).show()
                                                    return@withLock
                                                }
                                            }

                                            val pendingDelProofs = if (payload.targetPackId == null) payload.vm.deletedRemoteProofIds.toList() else emptyList()
                                            val pendingLocalProofs = if (payload.targetPackId == null) payload.vm.localProofFiles.toList() else emptyList()
                                            val toUpload = payload.vm.localPickedFiles.entries.filter {
                                                !it.value.isCompressing && it.value.pngBytes.isNotEmpty()
                                            }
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
                                                                    displayTeamId = itemFile.displayTeamId.ifBlank {
                                                                        payload.vm.teamDisplayPairings[itemFile.teamId].orEmpty()
                                                                    },
                                                                    driverId = itemFile.driverId,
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

                                            if (payload.vm.dirtyStagedFlagKeys.isNotEmpty()) {
                                                uploadStatusText = "正在同步槽位属性变更…"
                                                val flagErr = payload.vm.flushDirtyStagedSlotFlags(sid)
                                                if (flagErr != null) {
                                                    Toast.makeText(context, "同步槽位属性失败：$flagErr", Toast.LENGTH_LONG).show()
                                                    return@withLock
                                                }
                                            }

                                            uploadStatusText = "正在提交审核队列…"
                                            val subRes = withContext(Dispatchers.IO) { LiveryClient.submitDraft(sid, sessionId = payload.vm.lockSessionId) }
                                            if (subRes is LiveryClient.Result.Ok) {
                                                payload.vm.submittedSuccessfully = true
                                                payload.vm.stopLockHeartbeat()
                                                withContext(Dispatchers.IO) {
                                                    LiveryClient.commitDraftEdit(sid, sessionId = payload.vm.lockSessionId)
                                                    val subsRes = LiveryClient.fetchMySubmissions()
                                                    if (subsRes is LiveryClient.Result.Ok) {
                                                        LiveryStore.updateUploadBadge(context, submissions = subsRes.data)
                                                    }
                                                }
                                                LiveryUploadPreviewBridge.activePayload = null
                                                Toast.makeText(context, "已提交涂装审核队列", Toast.LENGTH_SHORT).show()
                                                LiveryStore.notifyRemoteMutated()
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
            fun hasSlotContent(key: String): Boolean =
                payload.localPickedSnapshot.containsKey(key) ||
                    payload.remoteStagedSnapshot.containsKey(key) ||
                    payload.inheritedSnapshot.containsKey(key)
            val displayedTeams = remember(payload, onlyShowIncluded) {
                if (!onlyShowIncluded) {
                    payload.previewTeams
                } else {
                    payload.previewTeams.filter { team ->
                        LIVERY_SLOT_ORDER.any { st ->
                            hasSlotContent(LiveryConstants.slotKey(team.era, team.teamId, st))
                        }
                    }
                }
            }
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
                                    text = if (payload.actionType != "create_pack") "更新说明：${payload.reviewNote}" else "我的备注：${payload.reviewNote}",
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

                item(key = "preview_only_included_toggle") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        SwitchPreference(
                            title = "仅显示包含的涂装",
                            summary = if (onlyShowIncluded) "仅展示待提交作品包含的车队与槽位" else "展示全部车队与槽位以便对照",
                            checked = onlyShowIncluded,
                            onCheckedChange = { onlyShowIncluded = it },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                items(displayedTeams, key = { "${it.era}_${it.teamId}" }) { team ->
                    val teamDispName = remember(payload, team) {
                        LIVERY_SLOT_ORDER.firstNotNullOfOrNull { st ->
                            val k = LiveryConstants.slotKey(team.era, team.teamId, st)
                            payload.localPickedSnapshot[k]?.displayTeamId?.takeIf { it.isNotBlank() }?.let { LiveryHistoryCatalog.constructorName(context, it) }
                                ?: payload.remoteStagedSnapshot[k]?.displayTeamName?.takeIf { it.isNotBlank() }
                                ?: payload.inheritedSnapshot[k]?.displayTeamName?.takeIf { it.isNotBlank() }
                                ?: payload.vm.teamDisplayPairings[team.teamId]?.takeIf { it.isNotBlank() }?.let { LiveryHistoryCatalog.constructorName(context, it) }
                        }.orEmpty()
                    }
                    val formattedTeamName = remember(teamDispName, team.teamName) {
                        LiveryHistoryCatalog.formatTeamPreviewHeader(teamDispName, team.teamName)
                    }
                    val headerTitle = if (payload.isCrossEra) {
                        "$formattedTeamName · ${LiveryConstants.eraShortName(team.era)}"
                    } else {
                        formattedTeamName
                    }
                    val teamSlotTypes = remember(payload, team, onlyShowIncluded) {
                        if (onlyShowIncluded) {
                            LIVERY_SLOT_ORDER.filter { st -> hasSlotContent(LiveryConstants.slotKey(team.era, team.teamId, st)) }
                        } else {
                            LIVERY_SLOT_ORDER
                        }
                    }
                    LiveryTeamSectionHeader(title = headerTitle)
                    LiveryDynamicSlotGridCard(slotTypes = teamSlotTypes) { slotType, cellModifier ->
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
                        val slotDriverName = when {
                            picked != null -> LiveryHistoryCatalog.driverName(context, picked.driverId)
                            staged != null -> staged.driverName
                            inherited != null -> inherited.driverName
                            else -> ""
                        }
                        LiveryPreviewSlotGridCell(
                            modifier = cellModifier,
                            slotType = slotType,
                            hasContent = picked != null || staged != null || inherited != null,
                            bitmap = picked?.previewBitmap,
                            remoteUrl = remoteUrl,
                            requiresAuth = reqAuth,
                            paintMetallic = picked?.paintMetallic ?: staged?.paintMetallic ?: inherited?.paintMetallic ?: 0,
                            finishMatte = picked?.finishMatte ?: staged?.finishMatte ?: inherited?.finishMatte ?: 0,
                            driverName = slotDriverName,
                        )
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
    subtitle: String? = null,
    reserveSubtitleSpace: Boolean = false,
    footerContent: (@Composable () -> Unit)? = null,
) {
    val twoLineHeader = !subtitle.isNullOrBlank() || reserveSubtitleSpace
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (twoLineHeader) 38.dp else 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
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
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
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
                if (picked.isCompressing) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "处理中…",
                            fontSize = 10.sp,
                            color = Color.White,
                        )
                    }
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
        if (footerContent != null) {
            footerContent()
        }
    }
}
