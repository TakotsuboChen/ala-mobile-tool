package tools.alamobile.mod.livery

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.core.content.edit
import androidx.core.graphics.scale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import tools.alamobile.mod.config.ConfigReceiver
import tools.alamobile.mod.config.CrossPkgMailbox
import tools.alamobile.mod.util.AllFilesPermission
import tools.alamobile.mod.util.Logger
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * 涂装本地索引、已下载包缓存、装配槽位表、审核员临时试用槽与 PNG 本地格式校验。
 *
 * 磁盘存储安全模型（防入门玩机党 / Root 查文件提取）：
 * - 下载的所有高清涂装文件均为 `ALIV1`（AES-256-GCM 密文容器 `.aliv`），
 *   保存在 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/liveries/blobs/<itemId>.aliv`。
 * - 磁盘上绝不落地任何明文 `.png` / `.tga` / `.jpg` 原图。
 * - 游戏进程 `libala-core.so` 直接读取 `trial_override.json`（优先）与 `active_equipped.json`，
 *   在内存中完成 AES-GCM 解密并通过 Unity `Texture2D` / `ImageConversion.LoadImage` 注入。
 */
internal fun sortModQueueForDisplay(list: List<ModSubmissionInfo>): List<ModSubmissionInfo> =
    list.sortedWith(
        compareBy<ModSubmissionInfo>(
            {
                when {
                    it.claimedByMe -> 0
                    it.status == "pending" -> 1
                    else -> 2
                }
            },
            { it.createdAt },
        )
    )

internal fun sortModFeedbacksForDisplay(list: List<ModFeedbackInfo>): List<ModFeedbackInfo> =
    list.sortedWith(
        compareBy<ModFeedbackInfo>(
            {
                when {
                    it.claimedByMe -> 0
                    it.status == "pending" -> 1
                    else -> 2
                }
            },
            { it.createdAt },
        )
    )

data class LiveryBadgeCounts(
    val downloadedCount: Int = 0,
    val downloadUpdates: Int = 0,
    val uploadAlerts: Int = 0,
    val feedbackAlerts: Int = 0,
    val modPending: Int = 0,
    val modPendingSubmissions: Int = 0,
    val modPendingFeedbacks: Int = 0,
) {
    val totalMine: Int get() = downloadUpdates + uploadAlerts + feedbackAlerts + modPending
}

object LiveryStore {
    private const val TAG = "LiveryStore"
    private const val PREFS_NAME = "livery_prefs"
    private const val KEY_GUIDE_ACCEPTED_VER = "guide_accepted_ver"
    private const val KEY_SEEN_VIOLATION_TOKENS = "seen_violation_tokens"
    private const val KEY_SEEN_UPLOAD_STATUS_MAP = "seen_upload_status_map"
    private const val KEY_UPLOAD_SEEN_MIGRATED = "upload_seen_migrated"
    private const val KEY_SEEN_FEEDBACK_TOKENS = "seen_feedback_tokens"
    private const val KEY_SEEN_BAN_TOKEN = "seen_ban_token"
    private const val DOWNLOADS_FILE = "livery_downloads.json"
    private const val EQUIPPED_FILE = "livery_equipped.json"

    private const val MAILBOX_ACTIVE_JSON = "liveries/active_equipped.json"
    private const val MAILBOX_TRIAL_JSON = "liveries/trial_override.json"
    private const val MAILBOX_ACTIVE_SCHEMA_VERSION = 4
    private const val KEY_BLOB_INTEGRITY_FP = "livery_blob_integrity_fp_v1"

    private val lock = Any()
    private val _badges = MutableStateFlow(LiveryBadgeCounts())
    val badges: StateFlow<LiveryBadgeCounts> = _badges.asStateFlow()

    private val _quota = MutableStateFlow<LiveryQuotaInfo?>(null)
    val quota: StateFlow<LiveryQuotaInfo?> = _quota.asStateFlow()

    private val _downloadsEpoch = MutableStateFlow(0L)
    val downloadsEpoch: StateFlow<Long> = _downloadsEpoch.asStateFlow()

    private val _remoteMutatedEpoch = MutableStateFlow(0L)
    val remoteMutatedEpoch: StateFlow<Long> = _remoteMutatedEpoch.asStateFlow()

    private val _modQueueSnapshot = MutableStateFlow<List<ModSubmissionInfo>>(emptyList())
    val modQueueSnapshot: StateFlow<List<ModSubmissionInfo>> = _modQueueSnapshot.asStateFlow()

    private val _modQueueEpoch = MutableStateFlow(0L)
    val modQueueEpoch: StateFlow<Long> = _modQueueEpoch.asStateFlow()

    private val _activeTrialState = MutableStateFlow<Pair<String, String>?>(null)
    val activeTrialState: StateFlow<Pair<String, String>?> = _activeTrialState.asStateFlow()

    fun notifyRemoteMutated() {
        _remoteMutatedEpoch.update { it + 1L }
    }

    @Volatile
    private var appContext: Context? = null

    private val trialDownloadInFlight = java.util.concurrent.atomic.AtomicInteger(0)

    fun bindAppContext(context: Context) {
        val resolved = context.applicationContext ?: context
        appContext = resolved
    }

    internal fun boundAppContextOrNull(): Context? = appContext

    internal fun beginTrialDownload() {
        trialDownloadInFlight.incrementAndGet()
    }

    internal fun endTrialDownload() {
        trialDownloadInFlight.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
    }

    internal fun shouldPruneOrphanTrialBlobs(
        hasActiveTrialInfo: Boolean,
        hasActiveClaim: Boolean,
        downloadInFlight: Boolean,
    ): Boolean = !hasActiveTrialInfo && !hasActiveClaim && !downloadInFlight

    private fun notifyLiveriesChanged(context: Context?) {
        val ctx = context?.applicationContext ?: context ?: appContext
        if (ctx == null) {
            Logger.d(TAG, "notifyLiveriesChanged skipped: appContext unavailable")
            return
        }
        appContext = context?.applicationContext ?: appContext ?: ctx
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            try {
                val intent = Intent(ConfigReceiver.ACTION_LIVERY_UPDATE).setPackage(pkg)
                ctx.sendBroadcast(intent)
                Logger.i(TAG, "Livery update broadcast sent to $pkg")
            } catch (e: Throwable) {
                Logger.w(TAG, "Livery update broadcast to $pkg failed: ${e.message}")
            }
        }
    }

    private val NOTABLE_UPLOAD_STATUSES = setOf(
        "approved",
        "deleted_violation",
        "mod_removed",
        "withdrawn",
        "draft_expired",
    )

    private var lastSubmissions: List<MySubmissionInfo> = emptyList()
    private var lastFeedbacks: List<MyFeedbackInfo> = emptyList()
    private var lastPermissions: LiveryPermissions = LiveryPermissions()
    private var cachedModQueue: List<ModSubmissionInfo> = emptyList()
    private val localPreviewCache = object : LruCache<String, Bitmap>(32) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun hasAcceptedGuide(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_GUIDE_ACCEPTED_VER, 0) >= LiveryConstants.LIVERY_GUIDE_VERSION
    }

    fun markGuideAccepted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putInt(KEY_GUIDE_ACCEPTED_VER, LiveryConstants.LIVERY_GUIDE_VERSION)
        }
    }

    // ── 红点角标状态与已读持久化（下载更新 / 打回待编辑 / 违规删除与处罚）──

    private fun violationEventToken(sub: MySubmissionInfo): String =
        "${sub.id}:${sub.reviewedAt ?: sub.updatedAt}"

    private fun uploadStatusToken(sub: MySubmissionInfo): String =
        "${sub.status}:${sub.reviewedAt ?: sub.updatedAt}"

    private fun banEventToken(perms: LiveryPermissions): String? =
        if (perms.banStatus != "active") {
            "${perms.banStatus}|${perms.banUntil.orEmpty()}|${perms.banReason}"
        } else {
            null
        }

    fun updateQuota(info: LiveryQuotaInfo?) {
        if (info != null) {
            _quota.value = info
        }
    }

    fun currentQuota(): LiveryQuotaInfo? = _quota.value

    private fun loadSeenViolationTokensLocked(context: Context): HashSet<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return HashSet(prefs.getStringSet(KEY_SEEN_VIOLATION_TOKENS, emptySet()) ?: emptySet())
    }

    private fun loadOrMigrateSeenUploadStatusMapLocked(
        context: Context,
        submissions: List<MySubmissionInfo>,
        hasFreshSubmissions: Boolean,
    ): HashMap<String, String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SEEN_UPLOAD_STATUS_MAP, "").orEmpty()
        val map = HashMap<String, String>()
        if (raw.isNotBlank()) {
            try {
                val obj = JSONObject(raw)
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) map[k] = v
                }
            } catch (_: Throwable) {
            }
        }
        val migrated = prefs.getBoolean(KEY_UPLOAD_SEEN_MIGRATED, false)
        if (!migrated && hasFreshSubmissions) {
            val oldSeenViolations = loadSeenViolationTokensLocked(context)
            val legacyBaseline = setOf("approved", "withdrawn", "draft_expired")
            for (sub in submissions) {
                if (sub.status in legacyBaseline ||
                    (sub.status == "deleted_violation" && violationEventToken(sub) in oldSeenViolations)
                ) {
                    map[sub.id] = uploadStatusToken(sub)
                }
            }
            saveSeenUploadStatusMapLocked(context, map, markMigrated = true)
        }
        return map
    }

    private fun saveSeenUploadStatusMapLocked(
        context: Context,
        map: Map<String, String>,
        markMigrated: Boolean = true,
    ) {
        val entries = if (map.size > 250) map.entries.toList().takeLast(250) else map.entries.toList()
        val obj = JSONObject()
        for ((k, v) in entries) {
            obj.put(k, v)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_SEEN_UPLOAD_STATUS_MAP, obj.toString())
            if (markMigrated) putBoolean(KEY_UPLOAD_SEEN_MIGRATED, true)
        }
    }

    private fun loadSeenBanTokenLocked(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SEEN_BAN_TOKEN, "") ?: ""
    }

    private fun loadSeenFeedbackTokensLocked(context: Context): HashSet<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return HashSet(prefs.getStringSet(KEY_SEEN_FEEDBACK_TOKENS, emptySet()) ?: emptySet())
    }

    private fun feedbackEventToken(fb: MyFeedbackInfo): String =
        "${fb.id}:${fb.status}:${fb.handledAt ?: fb.updatedAt}"

    fun currentPermissions(): LiveryPermissions = synchronized(lock) { lastPermissions }

    fun refreshDownloadBadgeFromLocal(context: Context) {
        val list = loadDownloads(context)
        val updates = list.count { it.remoteVersion > it.downloadedVersion }
        _badges.update { it.copy(downloadedCount = list.size, downloadUpdates = updates) }
    }

    /**
     * 密文是否存在：游戏媒体目录或模块私有镜像任一有即可（2026-12-25）。
     * 游戏媒体目录会被「清除游戏数据」删掉，镜像不受影响。
     */
    private fun blobExistsInGameOrMirror(context: Context, relPath: String): Boolean {
        if (relPath.isBlank()) return false
        if (CrossPkgMailbox.GAME_PACKAGES.any { CrossPkgMailbox.fileLength(it, relPath) > 0L }) return true
        val mf = tools.alamobile.mod.config.GameMirror.mirrorFile(context, relPath)
        return mf.isFile && mf.length() > 0L
    }

    /**
     * 清理「索引还在、密文已丢」的孤儿记录（2026-12-25 定案）。
     *
     * 清游戏数据会把 `Android/media/<游戏包>/liveries/` 下的密文一起删掉，而模块
     * 私有索引（downloads / equipped）不受影响；镜像功能只保护写入之后的数据，
     * 镜像安装前已丢失的密文无法恢复。这类记录在 UI 里显示"已下载/已装配"，
     * 实际装上会回退原厂 —— 直接清掉索引，不显示。
     *
     * 仅在模块进程 + 已授 AFA 时执行（否则无法判断密文是否真的不存在）。
     */
    fun reconcileMissingBlobs(context: Context): Boolean = synchronized(lock) {
        if (!tools.alamobile.mod.config.GameMirror.isModuleProcess(context)) return false
        if (!AllFilesPermission.isGranted()) return false
        var changed = false

        val downloads = loadDownloads(context)
        val keptDownloads = downloads.filter { p ->
            p.items.all { blobExistsInGameOrMirror(context, it.blobRelPath) }
        }
        if (keptDownloads.size != downloads.size) {
            val removed = downloads.filter { it !in keptDownloads }
            saveDownloadsLocked(context, keptDownloads)
            val updates = keptDownloads.count { it.remoteVersion > it.downloadedVersion }
            _badges.update { it.copy(downloadedCount = keptDownloads.size, downloadUpdates = updates) }
            Logger.i(TAG, "reconcileMissingBlobs: dropped ${removed.size} pack(s) with missing blobs: ${removed.joinToString { it.title }}")
            changed = true
        }

        val equipped = loadEquippedMap(context)
        val keptEquipped = equipped.filter { (_, rec) ->
            if (rec.isStockOverride) true
            else blobExistsInGameOrMirror(context, rec.blobRelPath)
        }
        if (keptEquipped.size != equipped.size) {
            val removed = equipped.filterKeys { it !in keptEquipped.keys }
            saveEquippedMapLocked(context, keptEquipped)
            Logger.i(TAG, "reconcileMissingBlobs: dropped ${removed.size} equipped slot(s) with missing blobs")
            changed = true
        }
        changed
    }

    private fun computeUploadAlertsLocked(
        context: Context,
        submissions: List<MySubmissionInfo>,
        permissions: LiveryPermissions,
        hasFreshSubmissions: Boolean = false,
    ): Int {
        val rejectedCount = submissions.count { it.status == "rejected_editable" }
        val seenMap = loadOrMigrateSeenUploadStatusMapLocked(context, submissions, hasFreshSubmissions)
        val unseenNotable = submissions.filter {
            it.status in NOTABLE_UPLOAD_STATUSES && seenMap[it.id] != uploadStatusToken(it)
        }
        val unseenNotableCount = unseenNotable.size
        val hasUnseenPenalizedViolation = unseenNotable.any {
            (it.status == "deleted_violation" || it.status == "mod_removed") && it.penaltyKind != "none"
        }
        val banToken = banEventToken(permissions)
        val unseenBanCount = if (banToken != null) {
            if (banToken != loadSeenBanTokenLocked(context) && !hasUnseenPenalizedViolation) 1 else 0
        } else {
            if (loadSeenBanTokenLocked(context).isNotEmpty()) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                    putString(KEY_SEEN_BAN_TOKEN, "")
                }
            }
            0
        }
        return rejectedCount + unseenNotableCount + unseenBanCount
    }

    fun updateModPendingFromCatalog(subsCount: Int, feedbacksCount: Int, totalCount: Int? = null) {
        val subs = subsCount.coerceAtLeast(0)
        val fbs = feedbacksCount.coerceAtLeast(0)
        val tot = (totalCount ?: (subs + fbs)).coerceAtLeast(0)
        _badges.update {
            it.copy(
                modPending = tot,
                modPendingSubmissions = subs,
                modPendingFeedbacks = fbs,
            )
        }
    }

    fun updateModPendingBadge(count: Int) {
        val safe = count.coerceAtLeast(0)
        _badges.update { it.copy(modPending = safe) }
    }

    fun updateModPendingFromQueue(queue: List<ModSubmissionInfo>) {
        val subs = queue.count { it.status == "pending" }
        _badges.update {
            it.copy(
                modPendingSubmissions = subs,
                modPending = subs + it.modPendingFeedbacks,
            )
        }
    }

    fun clearModeratorBadges() {
        _badges.update {
            it.copy(
                modPending = 0,
                modPendingSubmissions = 0,
                modPendingFeedbacks = 0,
            )
        }
    }

    fun updateModPendingFeedbacksFromQueue(feedbacks: List<ModFeedbackInfo>) {
        val fbs = feedbacks.count { it.status == "pending" }
        _badges.update {
            it.copy(
                modPendingFeedbacks = fbs,
                modPending = it.modPendingSubmissions + fbs,
            )
        }
    }

    fun cacheModQueue(queue: List<ModSubmissionInfo>): Long {
        val sorted = sortModQueueForDisplay(queue)
        val nextEpoch: Long
        synchronized(lock) {
            cachedModQueue = sorted
            _modQueueSnapshot.value = sorted
            nextEpoch = _modQueueEpoch.value + 1L
            _modQueueEpoch.value = nextEpoch
        }
        return nextEpoch
    }

    fun removeCachedModSubmission(id: String) {
        val sorted: List<ModSubmissionInfo>
        synchronized(lock) {
            sorted = cachedModQueue.filterNot { it.id == id }
            cachedModQueue = sorted
            _modQueueSnapshot.value = sorted
            _modQueueEpoch.value = _modQueueEpoch.value + 1L
        }
        updateModPendingFromQueue(sorted)
    }

    fun findCachedModSubmission(id: String): ModSubmissionInfo? = synchronized(lock) {
        cachedModQueue.firstOrNull { it.id == id }
    }

    fun updateUploadBadge(
        context: Context,
        submissions: List<MySubmissionInfo>? = null,
        permissions: LiveryPermissions? = null,
    ) = synchronized(lock) {
        if (submissions != null) lastSubmissions = submissions
        if (permissions != null) lastPermissions = permissions
        val alerts = computeUploadAlertsLocked(
            context,
            lastSubmissions,
            lastPermissions,
            hasFreshSubmissions = submissions != null,
        )
        _badges.update {
            if (permissions != null && !permissions.isModerator) {
                it.copy(
                    uploadAlerts = alerts,
                    modPending = 0,
                    modPendingSubmissions = 0,
                    modPendingFeedbacks = 0,
                )
            } else {
                it.copy(uploadAlerts = alerts)
            }
        }
    }

    fun updateFeedbackBadge(
        context: Context,
        sentFeedbacks: List<MyFeedbackInfo>,
        receivedFeedbacks: List<MyFeedbackInfo> = emptyList(),
    ) = synchronized(lock) {
        lastFeedbacks = sentFeedbacks
        val seen = loadSeenFeedbackTokensLocked(context)
        val sentTerminal = setOf(
            "resolved",
            "rejected",
            "invalid_punished",
            "forwarded_to_author",
            "author_resolved",
            "author_rejected",
            "author_punished",
            "sponsor_approved",
            "sponsor_unverified",
        )
        val unseenSent = sentFeedbacks.count {
            it.status in sentTerminal && feedbackEventToken(it) !in seen
        }
        val pendingReceived = receivedFeedbacks.count { it.status == "forwarded_to_author" }
        _badges.update { it.copy(feedbackAlerts = unseenSent + pendingReceived) }
    }

    fun markFeedbackNoticesSeen(
        context: Context,
        sentFeedbacks: List<MyFeedbackInfo>,
        receivedFeedbacks: List<MyFeedbackInfo> = emptyList(),
    ) = synchronized(lock) {
        lastFeedbacks = sentFeedbacks
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sentTerminal = setOf(
            "resolved",
            "rejected",
            "invalid_punished",
            "forwarded_to_author",
            "author_resolved",
            "author_rejected",
            "author_punished",
            "sponsor_approved",
            "sponsor_unverified",
        )
        val currentTokens = sentFeedbacks.asSequence()
            .filter { it.status in sentTerminal }
            .map { feedbackEventToken(it) }
            .toList()
        if (currentTokens.isNotEmpty()) {
            val existing = loadSeenFeedbackTokensLocked(context)
            val maxTotal = maxOf(200, currentTokens.size)
            val keepOld = existing
                .filter { it !in currentTokens }
                .takeLast((maxTotal - currentTokens.size).coerceAtLeast(0))
            val merged = LinkedHashSet<String>(keepOld.size + currentTokens.size).apply {
                addAll(keepOld)
                addAll(currentTokens)
            }
            prefs.edit { putStringSet(KEY_SEEN_FEEDBACK_TOKENS, merged) }
        }
        val pendingReceived = receivedFeedbacks.count { it.status == "forwarded_to_author" }
        _badges.update { it.copy(feedbackAlerts = pendingReceived) }
    }

    fun markUploadNoticesSeen(
        context: Context,
        submissions: List<MySubmissionInfo>? = null,
        permissions: LiveryPermissions? = null,
    ) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val effectiveSubmissions = submissions ?: lastSubmissions
        if (submissions != null) {
            lastSubmissions = submissions
        }
        if (effectiveSubmissions.isNotEmpty() || submissions != null) {
            val statusMap = loadOrMigrateSeenUploadStatusMapLocked(
                context,
                effectiveSubmissions,
                hasFreshSubmissions = submissions != null,
            )
            var statusMapChanged = false
            for (sub in effectiveSubmissions) {
                if (sub.status in NOTABLE_UPLOAD_STATUSES) {
                    val tok = uploadStatusToken(sub)
                    if (statusMap[sub.id] != tok) {
                        statusMap[sub.id] = tok
                        statusMapChanged = true
                    }
                }
            }
            if (statusMapChanged || !prefs.getBoolean(KEY_UPLOAD_SEEN_MIGRATED, false)) {
                saveSeenUploadStatusMapLocked(context, statusMap, markMigrated = true)
            }
            val currentViolationTokens = effectiveSubmissions
                .asSequence()
                .filter { it.status == "deleted_violation" }
                .map { violationEventToken(it) }
                .toList()
            if (currentViolationTokens.isNotEmpty()) {
                val existing = loadSeenViolationTokensLocked(context)
                val maxTotal = maxOf(200, currentViolationTokens.size)
                val keepOld = existing
                    .filter { it !in currentViolationTokens }
                    .takeLast((maxTotal - currentViolationTokens.size).coerceAtLeast(0))
                val merged = LinkedHashSet<String>(keepOld.size + currentViolationTokens.size).apply {
                    addAll(keepOld)
                    addAll(currentViolationTokens)
                }
                prefs.edit { putStringSet(KEY_SEEN_VIOLATION_TOKENS, merged) }
            }
        }
        if (permissions != null) {
            lastPermissions = permissions
            prefs.edit { putString(KEY_SEEN_BAN_TOKEN, banEventToken(permissions) ?: "") }
        }
        val alerts = computeUploadAlertsLocked(context, lastSubmissions, lastPermissions)
        _badges.update {
            if (permissions != null && !permissions.isModerator) {
                it.copy(
                    uploadAlerts = alerts,
                    modPending = 0,
                    modPendingSubmissions = 0,
                    modPendingFeedbacks = 0,
                )
            } else {
                it.copy(uploadAlerts = alerts)
            }
        }
    }

    // ── 本地 PNG 校验与自动规范（魔数 + 1:1 比例 + 1024/2048 归一化 + ≤2MB 分级压缩）──

    data class LocalPngCheckResult(
        val bytes: ByteArray?,
        val width: Int = 0,
        val height: Int = 0,
        val previewBitmap: Bitmap? = null,
        val optimizationSummary: String? = null,
        val error: String? = null,
    )

    fun readAndValidateLocalPng(
        context: Context,
        uri: Uri,
        @Suppress("UNUSED_PARAMETER") slotType: String = "",
    ): LocalPngCheckResult {
        val processed = LiveryPngProcessor.processUri(context, uri)
        return LocalPngCheckResult(
            bytes = processed.bytes,
            width = processed.width,
            height = processed.height,
            previewBitmap = processed.previewBitmap,
            optimizationSummary = processed.optimizationSummary,
            error = processed.error,
        )
    }

    // ── 原创作品证明截图本地读取与 256×256 缩略图生成（支持 PNG / JPEG / WebP，上限 10MB）──

    data class LocalProofCheckResult(
        val bytes: ByteArray?,
        val mimeType: String = "image/jpeg",
        val fileName: String = "proof.jpg",
        val previewBitmap: Bitmap? = null,
        val error: String? = null,
    )

    fun readAndValidateSponsorProof(context: Context, uri: Uri): LocalProofCheckResult =
        readAndValidateProofImage(context, uri)

    fun readAndValidateProofImage(context: Context, uri: Uri): LocalProofCheckResult {
        val maxProofBytes = 10 * 1024 * 1024
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            return LocalProofCheckResult(null, error = "无法读取所选截图: ${e.message}")
        } ?: return LocalProofCheckResult(null, error = "无法打开所选截图")

        if (bytes.size < 24) {
            return LocalProofCheckResult(null, error = "截图文件过小或损坏")
        }
        if (bytes.size > maxProofBytes) {
            return LocalProofCheckResult(null, error = "单张工程截图体积超过 10MB 上限")
        }

        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val isJpg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        val isWebp = bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() && bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) {
            return LocalProofCheckResult(null, error = "仅支持 PNG / JPEG / WebP 截图文件")
        }

        val mime = when {
            isPng -> "image/png"
            isJpg -> "image/jpeg"
            isWebp -> "image/webp"
            else -> "image/jpeg"
        }
        val fName = when {
            isPng -> "proof.png"
            isWebp -> "proof.webp"
            else -> "proof.jpg"
        }

        var sample = 1
        while (maxOf(w, h) / (sample * 2) >= 256) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return LocalProofCheckResult(null, error = "截图像素解码失败")

        val side = minOf(decoded.width, decoded.height)
        val x0 = (decoded.width - side) / 2
        val y0 = (decoded.height - side) / 2
        val square = Bitmap.createBitmap(decoded, x0, y0, side, side)
        val thumb = if (square.width != 256 || square.height != 256) {
            square.scale(256, 256, true)
        } else {
            square
        }
        if (square !== decoded && square !== thumb) square.recycle()
        if (decoded !== thumb) decoded.recycle()

        return LocalProofCheckResult(
            bytes = bytes,
            mimeType = mime,
            fileName = fName,
            previewBitmap = thumb,
        )
    }

    // ── .aliv 密文写盘与 SHA256 验证 ──

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(file: File): String? = try {
        if (!file.isFile) {
            null
        } else {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            file.inputStream().use { inp ->
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (_: Throwable) {
        null
    }

    data class CorruptedBlobSlot(
        val packId: String,
        val packTitle: String,
        val slot: DownloadedSlotRecord,
    )

    private fun computeBlobIntegrityFingerprintLocked(downloads: List<DownloadedPackRecord>): String {
        val sb = StringBuilder(2048)
        for (p in downloads) {
            for (it in p.items) {
                val sha = it.blobSha256.trim().lowercase()
                if (sha.isBlank() || it.blobSize <= 0 || it.blobRelPath.isBlank()) continue
                sb.append(it.blobRelPath).append('|').append(it.blobSize).append('|').append(sha)
                for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                    sb.append('|')
                        .append(CrossPkgMailbox.fileLength(pkg, it.blobRelPath))
                        .append(':')
                        .append(CrossPkgMailbox.lastModified(pkg, it.blobRelPath))
                }
                sb.append('\n')
            }
        }
        return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
    }

    fun invalidateBlobIntegrityCache(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                remove(KEY_BLOB_INTEGRITY_FP)
            }
        }
    }

    fun markBlobIntegrityVerified(context: Context) = synchronized(lock) {
        if (!AllFilesPermission.isGranted()) return@synchronized
        val fp = computeBlobIntegrityFingerprintLocked(loadDownloads(context))
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(KEY_BLOB_INTEGRITY_FP, fp)
            }
        }
    }

    /**
     * 巡检本地已下载涂装槽位的磁盘完整性，识别因旧版互换增量复用覆写或异常写入导致的
     * 长度/SHA-256 不符槽位。若上次全量校验指纹与当前磁盘 stat 完全一致则 <1ms 快速跳过。
     */
    fun findCorruptedDownloadedSlots(context: Context, forceFullScan: Boolean = false): List<CorruptedBlobSlot> = synchronized(lock) {
        if (!tools.alamobile.mod.config.GameMirror.isModuleProcess(context)) return emptyList()
        if (!AllFilesPermission.isGranted()) return emptyList()
        val downloads = loadDownloads(context)
        if (downloads.isEmpty()) return emptyList()

        val curFp = computeBlobIntegrityFingerprintLocked(downloads)
        if (!forceFullScan) {
            val savedFp = runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_BLOB_INTEGRITY_FP, "")
            }.getOrDefault("")
            if (savedFp == curFp) return emptyList()
        }

        val shaCache = HashMap<Pair<String, String>, String?>()
        val corrupted = ArrayList<CorruptedBlobSlot>()
        val seenRel = HashSet<String>()
        for (p in downloads) {
            for (slot in p.items) {
                val expectedSha = slot.blobSha256.trim().lowercase()
                if (expectedSha.isBlank() || slot.blobSize <= 0 || slot.blobRelPath.isBlank()) continue
                if (!seenRel.add("${p.packId}:${slot.itemId}:${slot.blobRelPath}")) continue
                val allPackagesValid = CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                    val len = CrossPkgMailbox.fileLength(pkg, slot.blobRelPath)
                    if (len != slot.blobSize.toLong()) {
                        false
                    } else {
                        val actual = shaCache.getOrPut(pkg to slot.blobRelPath) {
                            CrossPkgMailbox.sha256Hex(pkg, slot.blobRelPath)
                        }
                        actual.equals(expectedSha, ignoreCase = true)
                    }
                }
                if (!allPackagesValid) {
                    corrupted.add(CorruptedBlobSlot(p.packId, p.title, slot))
                }
            }
        }
        if (corrupted.isEmpty()) {
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                    putString(KEY_BLOB_INTEGRITY_FP, curFp)
                }
            }
        }
        corrupted
    }

    /** 修复单个已更新远端槽位后同步其本地下载与装配元数据。 */
    fun applyRepairedRemoteSlot(
        context: Context,
        packId: String,
        remoteItem: LiveryItemDetail,
        blobRelPath: String,
        actualSha: String,
        actualSize: Int,
    ): Boolean = synchronized(lock) {
        val downloads = loadDownloads(context).toMutableList()
        var dlChanged = false
        for (pi in downloads.indices) {
            val pack = downloads[pi]
            if (pack.packId != packId) continue
            var packChanged = false
            val updatedItems = pack.items.map { item ->
                if (item.itemId == remoteItem.id) {
                    packChanged = true
                    item.copy(
                        paintMetallic = remoteItem.paintMetallic,
                        finishMatte = remoteItem.finishMatte,
                        blobRelPath = blobRelPath,
                        blobSha256 = actualSha,
                        blobSize = actualSize,
                        itemVersion = remoteItem.itemVersion,
                        previewUrl = remoteItem.previewUrl.ifBlank { item.previewUrl },
                        driverId = remoteItem.driverId,
                        driverName = remoteItem.driverName,
                        displayTeamId = remoteItem.displayTeamId,
                        displayTeamName = remoteItem.displayTeamName,
                    )
                } else {
                    item
                }
            }
            if (packChanged) {
                downloads[pi] = pack.copy(items = updatedItems)
                dlChanged = true
            }
        }
        if (dlChanged) {
            saveDownloadsLocked(context, downloads)
        }

        val equipped = loadEquippedMap(context).toMutableMap()
        var eqChanged = false
        for ((k, rec) in equipped.entries.toList()) {
            if (rec.isLocal || rec.isStockOverride) continue
            if (rec.itemId == remoteItem.id || (rec.packId == packId && rec.blobRelPath == blobRelPath)) {
                equipped[k] = rec.copy(
                    paintMetallic = remoteItem.paintMetallic,
                    finishMatte = remoteItem.finishMatte,
                    itemVersion = remoteItem.itemVersion,
                    blobRelPath = blobRelPath,
                    previewUrl = remoteItem.previewUrl.ifBlank { rec.previewUrl },
                    driverId = remoteItem.driverId,
                    driverName = remoteItem.driverName,
                    displayTeamId = remoteItem.displayTeamId,
                    displayTeamName = remoteItem.displayTeamName,
                )
                eqChanged = true
            }
        }
        if (eqChanged) {
            saveEquippedMapLocked(context, equipped)
        }
        dlChanged || eqChanged
    }

    /** 当磁盘上已被装配的 .aliv 密文原位修复完毕后，主动通知游戏进程清理旧纹理并即时刷新场景。 */
    fun notifyBlobRepairedOnDisk(context: Context, repairedRelPaths: Set<String>) {
        if (repairedRelPaths.isEmpty()) return
        val hitsEquipped = synchronized(lock) {
            loadEquippedMap(context).values.any { !it.isLocal && !it.isStockOverride && it.blobRelPath in repairedRelPaths }
        }
        if (hitsEquipped) {
            notifyLiveriesChanged(context)
        }
    }

    fun writeProductionBlob(itemId: String, encryptedBytes: ByteArray): String? {
        val relPath = "liveries/blobs/$itemId.aliv"
        var allOk = true
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            if (!CrossPkgMailbox.writeBytes(pkg, relPath, encryptedBytes)) {
                allOk = false
            }
        }
        if (allOk) tools.alamobile.mod.config.GameMirror.writeBytes(appContext, relPath, encryptedBytes)
        return if (allOk) relPath else null
    }

    fun deleteUnusedBlobIfUnreferenced(context: Context, relPath: String, skipPackId: String? = null) {
        if (relPath.isBlank()) return
        val downloads = loadDownloads(context)
        val stillUsedInDownload = downloads.any { p ->
            p.packId != skipPackId && p.items.any { it.blobRelPath == relPath }
        }
        val stillEquipped = loadEquippedMap(context).values.any { !it.isLocal && it.blobRelPath == relPath }
        if (!stillUsedInDownload && !stillEquipped) {
            for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                CrossPkgMailbox.clear(pkg, relPath)
            }
            tools.alamobile.mod.config.GameMirror.delete(context, relPath)
        }
    }

    // ── 已下载套装索引 ──

    fun loadDownloads(context: Context): List<DownloadedPackRecord> = synchronized(lock) {
        val f = File(context.filesDir, DOWNLOADS_FILE)
        if (!f.isFile) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { idx -> parseDownloadedPack(arr.optJSONObject(idx)) }
        } catch (e: Throwable) {
            Logger.w(TAG, "loadDownloads failed: ${e.message}")
            emptyList()
        }
    }

    fun upsertDownloadedPack(context: Context, record: DownloadedPackRecord) = synchronized(lock) {
        val existing = loadDownloads(context).toMutableList()
        val idx = existing.indexOfFirst { it.packId == record.packId }
        if (idx >= 0) existing[idx] = record else existing.add(0, record)
        saveDownloadsLocked(context, existing)

        // Sync any currently equipped slots pointing to items inside this pack.
        val equipped = loadEquippedMap(context).toMutableMap()
        var eqChanged = false
        for (it in record.items) {
            val key = LiveryConstants.slotKey(it.era, it.teamId, it.slotType)
            val cur = equipped[key]
            if (cur != null && !cur.isLocal && !cur.isStockOverride && (cur.itemId == it.itemId || (cur.packId == record.packId && cur.slotType == it.slotType && cur.teamId == it.teamId))) {
                equipped[key] = EquippedSlotRecord(
                    era = it.era,
                    teamId = it.teamId,
                    slotType = it.slotType,
                    carOrDriverId = it.carOrDriverId,
                    paintMetallic = it.paintMetallic,
                    finishMatte = it.finishMatte,
                    itemId = it.itemId,
                    packId = record.packId,
                    packTitle = record.title,
                    itemVersion = it.itemVersion,
                    blobRelPath = it.blobRelPath,
                    previewUrl = it.previewUrl,
                    driverId = it.driverId,
                    driverName = it.driverName,
                    category = it.category.ifBlank { record.category },
                    seasonYear = it.seasonYear ?: record.seasonYear,
                    displayTeamId = it.displayTeamId,
                    displayTeamName = it.displayTeamName,
                )
                eqChanged = true
            }
        }
        if (eqChanged) {
            saveEquippedMapLocked(context, equipped)
        }
        val updates = existing.count { it.remoteVersion > it.downloadedVersion }
        _badges.update { it.copy(downloadedCount = existing.size, downloadUpdates = updates) }
    }

    fun updateRemoteVersions(context: Context, remoteByPack: Map<String, RemotePackUpdateInfo>) = synchronized(lock) {
        val list = loadDownloads(context).toMutableList()
        var changed = false
        for (i in list.indices) {
            val info = remoteByPack[list[i].packId]
            if (info != null) {
                val note = if (info.bundleVersion > list[i].downloadedVersion) info.updateNote else ""
                if (list[i].remoteVersion != info.bundleVersion ||
                    list[i].title != info.title ||
                    list[i].remoteUpdateNote != note
                ) {
                    list[i] = list[i].copy(
                        remoteVersion = info.bundleVersion,
                        title = info.title,
                        remoteUpdateNote = note,
                    )
                    changed = true
                }
            }
        }
        if (changed) saveDownloadsLocked(context, list)
        val updates = list.count { it.remoteVersion > it.downloadedVersion }
        _badges.update { it.copy(downloadedCount = list.size, downloadUpdates = updates) }
    }

    fun removeDownloadedPack(context: Context, packId: String, alsoUnequip: Boolean) = synchronized(lock) {
        val list = loadDownloads(context).toMutableList()
        val removed = list.firstOrNull { it.packId == packId }
        list.removeAll { it.packId == packId }
        saveDownloadsLocked(context, list)

        if (alsoUnequip) {
            val equipped = loadEquippedMap(context).toMutableMap()
            val keysToRemove = equipped.filterValues { !it.isLocal && !it.isStockOverride && it.packId == packId }.keys.toList()
            if (keysToRemove.isNotEmpty()) {
                keysToRemove.forEach { equipped.remove(it) }
                saveEquippedMapLocked(context, equipped)
            }
        }
        removed?.items?.forEach { deleteUnusedBlobIfUnreferenced(context, it.blobRelPath, packId) }
        val updates = list.count { it.remoteVersion > it.downloadedVersion }
        _badges.update { it.copy(downloadedCount = list.size, downloadUpdates = updates) }
    }

    fun findDownloadedItemsForSlot(context: Context, era: Int, teamId: Int, slotType: String): List<DownloadedSlotRecord> =
        loadDownloads(context).flatMap { it.items }.filter {
            it.era == era && it.teamId == teamId && it.slotType == slotType
        }

    // ── 本地图片装配、256×256 预览缓存与清理 ──

    fun peekLocalPreview(filePath: String): Bitmap? =
        if (filePath.isBlank()) null else localPreviewCache.get(filePath)

    fun loadLocalPreview(filePath: String): Bitmap? {
        if (filePath.isBlank()) return null
        localPreviewCache.get(filePath)?.let { return it }
        val f = File(filePath)
        if (!f.isFile) return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath)?.also { bmp ->
                localPreviewCache.put(filePath, bmp)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun deleteLocalSlotArtifacts(rec: EquippedSlotRecord?) {
        if (rec == null || !rec.isLocal) return
        if (rec.blobRelPath.startsWith("liveries/local/")) {
            for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                CrossPkgMailbox.clear(pkg, rec.blobRelPath)
            }
            tools.alamobile.mod.config.GameMirror.delete(appContext, rec.blobRelPath)
        }
        if (rec.previewUrl.isNotBlank()) {
            localPreviewCache.remove(rec.previewUrl)
            try {
                val f = File(rec.previewUrl)
                if (f.exists()) f.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveUriFileName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)?.trim().orEmpty()
                            if (name.isNotBlank()) return name
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val segment = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim().orEmpty()
        return segment.ifBlank { "本地图片" }
    }

    /**
     * 为指定槽位直接装配本地图片（不做尺寸/比例/大小/格式门槛校验；非 PNG/JPEG 格式自动转码 PNG 以便游戏 LoadImage）。
     * @param paintMetallic 色漆层：0=实色，1=金属
     * @param finishMatte 清漆层：0=亮面，1=哑光
     * @return null 表示成功；非 null 为面向用户的错误提示。
     */
    fun equipLocalSlot(
        context: Context,
        era: Int,
        teamId: Int,
        slotType: String,
        uri: Uri,
        paintMetallic: Int = 0,
        finishMatte: Int = 0,
    ): String? {
        val rawBytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            Logger.w(TAG, "equipLocalSlot openInputStream failed: ${e.message}")
            null
        }
        if (rawBytes == null || rawBytes.isEmpty()) {
            return "无法读取所选图片"
        }

        val fileName = resolveUriFileName(context, uri)
        val isPng = rawBytes.size >= 8 &&
            rawBytes[0] == 0x89.toByte() && rawBytes[1] == 0x50.toByte() &&
            rawBytes[2] == 0x4E.toByte() && rawBytes[3] == 0x47.toByte() &&
            rawBytes[4] == 0x0D.toByte() && rawBytes[5] == 0x0A.toByte() &&
            rawBytes[6] == 0x1A.toByte() && rawBytes[7] == 0x0A.toByte()
        val isJpg = rawBytes.size >= 3 &&
            rawBytes[0] == 0xFF.toByte() && rawBytes[1] == 0xD8.toByte() && rawBytes[2] == 0xFF.toByte()

        val finalBytes: ByteArray = if (isPng || isJpg) {
            rawBytes
        } else {
            val decoded = try {
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                    ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        ImageDecoder.decodeBitmap(
                            ImageDecoder.createSource(ByteBuffer.wrap(rawBytes))
                        ) { decoder, _, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                    } else {
                        null
                    }
            } catch (_: Throwable) {
                null
            } ?: return "无法解析所选图片"

            try {
                ByteArrayOutputStream().use { baos ->
                    if (!decoded.compress(Bitmap.CompressFormat.PNG, 100, baos)) {
                        return "无法解析所选图片"
                    }
                    baos.toByteArray()
                }
            } finally {
                decoded.recycle()
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(finalBytes, 0, finalBytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) {
            return "无法解析所选图片"
        }

        var sample = 1
        while (minOf(w, h) / (sample * 2) >= 256 || maxOf(w, h) / sample > 4096) {
            sample *= 2
        }
        val sampled = BitmapFactory.decodeByteArray(
            finalBytes,
            0,
            finalBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return "无法解析所选图片"

        val side = minOf(sampled.width, sampled.height).coerceAtLeast(1)
        val x0 = ((sampled.width - side) / 2).coerceAtLeast(0)
        val y0 = ((sampled.height - side) / 2).coerceAtLeast(0)
        val square = Bitmap.createBitmap(sampled, x0, y0, side, side)
        val thumb = if (square.width != 256 || square.height != 256) {
            square.scale(256, 256, true)
        } else {
            square
        }
        if (square !== sampled && square !== thumb) square.recycle()
        if (sampled !== thumb) sampled.recycle()

        val previewBytes = ByteArrayOutputStream().use { baos ->
            if (!thumb.compress(Bitmap.CompressFormat.PNG, 100, baos)) {
                thumb.recycle()
                return "生成本地缩略图失败"
            }
            baos.toByteArray()
        }

        val stamp = System.currentTimeMillis()
        val previewDir = File(context.filesDir, "livery_local_previews").also { if (!it.isDirectory) it.mkdirs() }
        val previewFile = File(previewDir, "${era}_${teamId}_${slotType}_$stamp.png")
        try {
            val tmp = File(previewDir, "${previewFile.name}.tmp")
            tmp.writeBytes(previewBytes)
            if (!tmp.renameTo(previewFile)) {
                previewFile.writeBytes(previewBytes)
                tmp.delete()
            }
        } catch (_: Throwable) {
            thumb.recycle()
            return "保存本地缩略图失败"
        }

        // 必须使用非媒体扩展名（.aloc）：Android 16+/17 MediaProvider 开启 isOwnedPhotosEnabled 后，
        // 即使在游戏自有 Android/media/<game_pkg>/ 目录下，由模块进程创建的 .jpg/.png 也会被判定为
        // MEDIA_TYPE_IMAGE 且 owner_package_name != 游戏包名，游戏无 READ_MEDIA_IMAGES 时 fopen 直接 EACCES。
        // native 侧 AImageDecoder / ImageConversion.LoadImage 均按内存魔数解码，不依赖后缀，且可避免系统相册扫出副本。
        val relPath = "liveries/local/${era}_${teamId}_${slotType}_$stamp.aloc"
        var writeOk = true
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            if (!CrossPkgMailbox.writeBytes(pkg, relPath, finalBytes)) {
                writeOk = false
            }
        }
        if (!writeOk) {
            for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                CrossPkgMailbox.clear(pkg, relPath)
            }
            previewFile.delete()
            thumb.recycle()
            return "写入游戏目录失败，请确认所有文件访问权限"
        }
        tools.alamobile.mod.config.GameMirror.writeBytes(context, relPath, finalBytes)

        synchronized(lock) {
            val map = loadEquippedMap(context).toMutableMap()
            val key = LiveryConstants.slotKey(era, teamId, slotType)
            val prev = map[key]
            map[key] = EquippedSlotRecord(
                era = era,
                teamId = teamId,
                slotType = slotType,
                carOrDriverId = LiveryConstants.carOrDriverId(teamId, slotType),
                paintMetallic = paintMetallic.coerceIn(0, 1),
                finishMatte = finishMatte.coerceIn(0, 1),
                itemId = "local_${era}_${teamId}_${slotType}_$stamp",
                packId = "",
                packTitle = "（本地）$fileName",
                itemVersion = stamp,
                blobRelPath = relPath,
                previewUrl = previewFile.absolutePath,
                isLocal = true,
                localFileName = fileName,
            )
            if (!saveEquippedMapLocked(context, map)) {
                for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                    CrossPkgMailbox.clear(pkg, relPath)
                }
                tools.alamobile.mod.config.GameMirror.delete(context, relPath)
                previewFile.delete()
                thumb.recycle()
                return "写入游戏目录失败，请确认所有文件访问权限"
            }
            localPreviewCache.put(previewFile.absolutePath, thumb)
            if (prev != null && prev.isLocal && prev.blobRelPath != relPath) {
                deleteLocalSlotArtifacts(prev)
            }
        }
        return null
    }

    /**
     * 将旧版已装配的本地图片（`liveries/local/` 下的 `.png` / `.jpg`）原地迁移为非媒体后缀 `.aloc`，
     * 避免 Android 16+/17 MediaProvider FUSE 照片隔离拦截游戏进程读取导致白模。
     * 采用“先新建 .aloc 副本 → 落盘并广播 active_equipped.json → 再清理旧媒体后缀”的顺序，
     * 既防数据丢失，又避免 FUSE rename 沿用旧 MediaStore 记录。
     */
    fun migrateLegacyLocalExtensions(context: Context) {
        if (!AllFilesPermission.isGranted()) return
        synchronized(lock) {
            val map = loadEquippedMap(context).toMutableMap()
            if (map.isEmpty()) return
            var migrated = 0
            val oldRelPathsToClean = mutableListOf<String>()
            for ((key, rec) in map.entries.toList()) {
                if (!rec.isLocal) continue
                val oldRel = rec.blobRelPath
                if (!oldRel.startsWith("liveries/local/")) continue
                if (!oldRel.endsWith(".png") && !oldRel.endsWith(".jpg")) continue
                val newRel = oldRel.substring(0, oldRel.length - 4) + ".aloc"
                var allOk = true
                for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                    val hasNew = CrossPkgMailbox.fileLength(pkg, newRel) > 0L
                    if (!hasNew && !CrossPkgMailbox.copyLocal(pkg, oldRel, newRel)) {
                        allOk = false
                    }
                }
                if (allOk) {
                    map[key] = rec.copy(blobRelPath = newRel)
                    oldRelPathsToClean += oldRel
                    migrated++
                    for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                        tools.alamobile.mod.config.GameMirror.mirrorFromMailbox(context, pkg, newRel)
                    }
                }
            }
            if (migrated > 0 && saveEquippedMapLocked(context, map)) {
                for (oldRel in oldRelPathsToClean) {
                    for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                        CrossPkgMailbox.clear(pkg, oldRel)
                    }
                    tools.alamobile.mod.config.GameMirror.delete(context, oldRel)
                }
                Logger.i(TAG, "Migrated $migrated legacy local livery file(s) to .aloc")
            }
        }
    }

    // ── 当前装配槽位（已下载市场涂装或本地图片）──

    fun loadEquippedMap(context: Context): Map<String, EquippedSlotRecord> = synchronized(lock) {
        val f = File(context.filesDir, EQUIPPED_FILE)
        if (!f.isFile) return emptyMap()
        return try {
            val arr = JSONArray(f.readText())
            val map = LinkedHashMap<String, EquippedSlotRecord>()
            for (i in 0 until arr.length()) {
                val rec = parseEquipped(arr.optJSONObject(i)) ?: continue
                map[LiveryConstants.slotKey(rec.era, rec.teamId, rec.slotType)] = rec
            }
            map
        } catch (e: Throwable) {
            Logger.w(TAG, "loadEquippedMap failed: ${e.message}")
            emptyMap()
        }
    }

    fun equipSlot(context: Context, slot: DownloadedSlotRecord): Boolean = synchronized(lock) {
        val map = loadEquippedMap(context).toMutableMap()
        val key = LiveryConstants.slotKey(slot.era, slot.teamId, slot.slotType)
        val prev = map[key]
        map[key] = EquippedSlotRecord(
            era = slot.era,
            teamId = slot.teamId,
            slotType = slot.slotType,
            carOrDriverId = slot.carOrDriverId,
            paintMetallic = slot.paintMetallic,
            finishMatte = slot.finishMatte,
            itemId = slot.itemId,
            packId = slot.packId,
            packTitle = slot.packTitle,
            itemVersion = slot.itemVersion,
            blobRelPath = slot.blobRelPath,
            previewUrl = slot.previewUrl,
            driverId = slot.driverId,
            driverName = slot.driverName,
            category = slot.category,
            seasonYear = slot.seasonYear,
            displayTeamId = slot.displayTeamId,
            displayTeamName = slot.displayTeamName,
        )
        val ok = saveEquippedMapLocked(context, map)
        if (ok && prev != null && prev.isLocal) {
            deleteLocalSlotArtifacts(prev)
        }
        ok
    }

    /** 将指定槽位设为「原厂默认」（强制显示游戏原厂贴图与原厂队名/引擎/国籍/颜色/车手名，不改游戏存盘）。 */
    fun equipStockDefault(context: Context, era: Int, teamId: Int, slotType: String): Boolean = synchronized(lock) {
        val map = loadEquippedMap(context).toMutableMap()
        val key = LiveryConstants.slotKey(era, teamId, slotType)
        val prev = map[key]
        map[key] = EquippedSlotRecord(
            era = era,
            teamId = teamId,
            slotType = slotType,
            carOrDriverId = LiveryConstants.carOrDriverId(teamId, slotType),
            paintMetallic = 0,
            finishMatte = 0,
            itemId = "stock_${era}_${teamId}_$slotType",
            packId = "",
            packTitle = "原厂默认",
            itemVersion = 0L,
            blobRelPath = "",
            previewUrl = "",
            isLocal = false,
            isStockOverride = true,
        )
        val ok = saveEquippedMapLocked(context, map)
        if (ok && prev != null && prev.isLocal) {
            deleteLocalSlotArtifacts(prev)
        }
        ok
    }

    /** 将指定槽位切回默认「不修改」（透传并恢复用户在游戏内自带涂装编辑器的全部配置）。 */
    fun clearSlot(context: Context, era: Int, teamId: Int, slotType: String): Boolean = synchronized(lock) {
        val map = loadEquippedMap(context).toMutableMap()
        val prev = map.remove(LiveryConstants.slotKey(era, teamId, slotType))
        val ok = saveEquippedMapLocked(context, map)
        if (ok && prev != null && prev.isLocal) {
            deleteLocalSlotArtifacts(prev)
        }
        ok
    }

    fun applyDownloadedPackToAllSlots(context: Context, pack: DownloadedPackRecord): Int = synchronized(lock) {
        val map = loadEquippedMap(context).toMutableMap()
        val replacedLocals = ArrayList<EquippedSlotRecord>()
        var applied = 0
        for (slot in pack.items) {
            val key = LiveryConstants.slotKey(slot.era, slot.teamId, slot.slotType)
            val prev = map[key]
            if (prev != null && prev.isLocal) {
                replacedLocals.add(prev)
            }
            map[key] = EquippedSlotRecord(
                era = slot.era,
                teamId = slot.teamId,
                slotType = slot.slotType,
                carOrDriverId = slot.carOrDriverId,
                paintMetallic = slot.paintMetallic,
                finishMatte = slot.finishMatte,
                itemId = slot.itemId,
                packId = pack.packId,
                packTitle = pack.title,
                itemVersion = slot.itemVersion,
                blobRelPath = slot.blobRelPath,
                previewUrl = slot.previewUrl,
                driverId = slot.driverId,
                driverName = slot.driverName,
                category = slot.category.ifBlank { pack.category },
                seasonYear = slot.seasonYear ?: pack.seasonYear,
                displayTeamId = slot.displayTeamId,
                displayTeamName = slot.displayTeamName,
            )
            applied++
        }
        if (saveEquippedMapLocked(context, map)) {
            replacedLocals.forEach { deleteLocalSlotArtifacts(it) }
        }
        applied
    }

    // ── 审核员「临时试用槽」（不触碰个人装配表，支持 1 小时过期与内容寻址增量复用）──

    data class TrialSlotEntry(
        val slotKey: String,
        val era: Int,
        val teamId: Int,
        val slotType: String,
        val carOrDriverId: Int,
        val paintMetallic: Int,
        val finishMatte: Int,
        val blobRelPath: String,
    )

    data class TrialOverrideInfo(
        val submissionId: String,
        val title: String,
        val expiresAtMs: Long,
        val updatedAtMs: Long,
        val blobRelPaths: List<String>,
    )

    fun trialBlobRelPathBySha(sha256: String): String {
        val clean = sha256.trim().lowercase()
        val key = if (clean.length >= 16) clean.substring(0, 16) else clean.ifBlank { "unknown" }
        return "liveries/trial_blobs/$key.aliv"
    }

    fun hasValidTrialBlob(relPath: String, expectedSize: Int): Boolean {
        if (relPath.isBlank() || expectedSize <= 0) return false
        return CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
            CrossPkgMailbox.fileLength(pkg, relPath) == expectedSize.toLong()
        }
    }

    fun installTrialOverride(
        submissionId: String,
        title: String,
        entries: List<TrialSlotEntry>,
        expiresAtMs: Long = 0L,
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        val effectiveExp = if (expiresAtMs > 0L) expiresAtMs else nowMs + 60L * 60L * 1000L
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject().apply {
                    put("era", e.era)
                    put("team_id", e.teamId)
                    put("slot_type", e.slotType)
                    put("car_or_driver_id", e.carOrDriverId)
                    put("paint_metallic", e.paintMetallic)
                    put("finish_matte", e.finishMatte)
                    put("blob_rel", e.blobRelPath)
                }
            )
        }
        val payload = JSONObject().apply {
            put("submission_id", submissionId)
            put("title", title)
            put("expires_at_ms", effectiveExp)
            put("updated_at", nowMs)
            put("items", arr)
        }.toString()

        var ok = true
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            if (!CrossPkgMailbox.writeAtomic(pkg, MAILBOX_TRIAL_JSON, payload)) ok = false
        }
        if (ok) tools.alamobile.mod.config.GameMirror.writeText(appContext, MAILBOX_TRIAL_JSON, payload)
        pruneUnreferencedTrialBlobs(entries.map { it.blobRelPath }.toSet())
        if (ok) {
            _activeTrialState.value = submissionId to title
            notifyLiveriesChanged(appContext)
        } else {
            refreshActiveTrialState()
        }
        return ok
    }

    fun writeTrialBlob(submissionId: String, slotKeySafe: String, encryptedBytes: ByteArray): String? {
        val relPath = "liveries/trial_blobs/${submissionId}_$slotKeySafe.aliv"
        return writeTrialBlobAtRel(relPath, encryptedBytes)
    }

    fun writeTrialBlobAtRel(relPath: String, encryptedBytes: ByteArray): String? {
        var ok = true
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            if (!CrossPkgMailbox.writeBytes(pkg, relPath, encryptedBytes)) ok = false
        }
        if (ok) tools.alamobile.mod.config.GameMirror.writeBytes(appContext, relPath, encryptedBytes)
        return if (ok) relPath else null
    }

    fun readActiveTrialInfo(): TrialOverrideInfo? {
        val pkg = CrossPkgMailbox.GAME_PACKAGES.firstOrNull() ?: return null
        val txt = CrossPkgMailbox.read(pkg, MAILBOX_TRIAL_JSON) ?: return null
        return try {
            val obj = JSONObject(txt)
            val sid = if (obj.isNull("submission_id")) "" else obj.optString("submission_id", "")
            if (sid.isBlank()) return null
            val title = if (obj.isNull("title")) "" else obj.optString("title", "")
            val expMs = if (obj.isNull("expires_at_ms")) 0L else obj.optLong("expires_at_ms", 0L)
            val updMs = if (obj.isNull("updated_at")) 0L else obj.optLong("updated_at", 0L)
            val itemsArr = obj.optJSONArray("items") ?: JSONArray()
            val rels = ArrayList<String>(itemsArr.length())
            for (i in 0 until itemsArr.length()) {
                val it = itemsArr.optJSONObject(i) ?: continue
                val rel = if (it.isNull("blob_rel")) "" else it.optString("blob_rel", "")
                if (rel.isNotBlank()) rels.add(rel)
            }
            TrialOverrideInfo(
                submissionId = sid,
                title = title,
                expiresAtMs = expMs,
                updatedAtMs = updMs,
                blobRelPaths = rels,
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun readActiveTrialSummary(): Pair<String, String>? {
        val info = readActiveTrialInfo() ?: return null
        return info.submissionId to info.title
    }

    fun refreshActiveTrialState(): Pair<String, String>? {
        val summary = readActiveTrialSummary()
        _activeTrialState.value = summary
        return summary
    }

    fun purgeExpiredTrialIfLocalExpired() {
        val info = readActiveTrialInfo() ?: return
        val now = System.currentTimeMillis()
        val expired = if (info.expiresAtMs > 0L) {
            now >= info.expiresAtMs
        } else {
            info.updatedAtMs > 0L && (now - info.updatedAtMs) >= 60L * 60L * 1000L
        }
        if (expired && trialDownloadInFlight.get() == 0) {
            Logger.i(TAG, "Local trial override expired (sub=${info.submissionId}), clearing trial slot")
            clearTrialOverride()
        }
    }

    fun reconcileTrialOverride(
        isModerator: Boolean,
        activeClaimedSubId: String,
        activeClaimExpiresAtMs: Long = 0L,
    ) {
        purgeExpiredTrialIfLocalExpired()
        val info = readActiveTrialInfo()
        val now = System.currentTimeMillis()
        val hasActiveClaim = isModerator &&
            activeClaimedSubId.isNotBlank() &&
            (activeClaimExpiresAtMs <= 0L || now < activeClaimExpiresAtMs)
        val inFlight = trialDownloadInFlight.get() > 0
        if (info == null) {
            // 仅在无活跃认领且无在途下载时清理孤儿 trial_blobs；
            // 若审核员仍持有有效认领（如下载中途断网待点「重载」），保留已落盘密文用于断点续传。
            if (shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = false, hasActiveClaim = hasActiveClaim, downloadInFlight = inFlight)) {
                pruneUnreferencedTrialBlobs(emptySet())
            }
            return
        }
        val invalid = !hasActiveClaim || activeClaimedSubId != info.submissionId
        if (invalid) {
            if (!inFlight) {
                Logger.i(
                    TAG,
                    "Reconcile trial override cleared (localSub=${info.submissionId}, remoteClaim=$activeClaimedSubId, isMod=$isModerator)",
                )
                clearTrialOverride()
            }
        } else if (!inFlight) {
            pruneUnreferencedTrialBlobs(info.blobRelPaths.toSet())
        }
    }

    fun pruneUnreferencedTrialBlobs(referencedRelPaths: Set<String>? = null) {
        val refs = referencedRelPaths ?: readActiveTrialInfo()?.blobRelPaths?.toSet().orEmpty()
        val keepNames = refs.map { it.substringAfterLast('/') }.filter { it.isNotBlank() }.toSet()
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            val files = CrossPkgMailbox.listSubdirFiles(pkg, "liveries/trial_blobs")
            for (name in files) {
                if (name.endsWith(".tmp")) continue
                if (name !in keepNames) {
                    CrossPkgMailbox.clear(pkg, "liveries/trial_blobs/$name")
                }
            }
        }
        for (name in tools.alamobile.mod.config.GameMirror.listSubdirFiles(appContext, "liveries/trial_blobs")) {
            if (name.endsWith(".tmp")) continue
            if (name !in keepNames) {
                tools.alamobile.mod.config.GameMirror.delete(appContext, "liveries/trial_blobs/$name")
            }
        }
    }

    fun clearTrialOverride() {
        val hadActiveTrial = _activeTrialState.value != null ||
            CrossPkgMailbox.GAME_PACKAGES.any { CrossPkgMailbox.read(it, MAILBOX_TRIAL_JSON) != null }
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            CrossPkgMailbox.clear(pkg, MAILBOX_TRIAL_JSON)
            CrossPkgMailbox.clearSubdir(pkg, "liveries/trial_blobs")
        }
        tools.alamobile.mod.config.GameMirror.delete(appContext, MAILBOX_TRIAL_JSON)
        tools.alamobile.mod.config.GameMirror.deleteSubdir(appContext, "liveries/trial_blobs")
        _activeTrialState.value = null
        if (hadActiveTrial) {
            notifyLiveriesChanged(appContext)
        }
    }

    // ── 持久化与 JSON 编解码 ──

    /**
     * 仅允许在本地与远端槽位对应同一张贴图时同步槽位级元数据（车手名/历史车队名）。
     * 防止服务端互换或换图升版后，本地尚未下载新版 .aliv 却提前把车手元数据覆写成新版导致「名图反转」。
     */
    internal fun shouldSyncSlotMeta(
        localBlobSha256: String,
        remoteBlobSha256: String,
        localDownloadedVersion: Long,
        remoteBundleVersion: Long,
    ): Boolean {
        val lSha = localBlobSha256.trim().lowercase()
        val rSha = remoteBlobSha256.trim().lowercase()
        if (lSha.isNotEmpty() && rSha.isNotEmpty()) {
            return lSha == rSha
        }
        if (remoteBundleVersion > 0L && localDownloadedVersion > 0L) {
            return localDownloadedVersion >= remoteBundleVersion
        }
        return false
    }

    /**
     * 将套装详情接口返回的分类、赛季年份、涂装车队与车手元数据补写到本地已下载与已装配缓存（免重下）。
     * 槽位级元数据（车手/历史车队）严格要求本地与远端 `blobSha256` 一致（或版本不落后），避免跨版本错写。
     */
    fun syncPackMeta(context: Context, detail: PackDetailResponse): Boolean = synchronized(lock) {
        val packId = detail.id
        if (packId.isBlank()) return false
        val bySlotKey = detail.items.associateBy { LiveryConstants.slotKey(it.era, it.teamId, it.slotType) }
        val downloads = loadDownloads(context).toMutableList()
        val downloadedByPackAndSlot = HashMap<Pair<String, String>, Pair<DownloadedPackRecord, DownloadedSlotRecord>>()
        for (p in downloads) {
            for (it in p.items) {
                downloadedByPackAndSlot[p.packId to LiveryConstants.slotKey(it.era, it.teamId, it.slotType)] = p to it
            }
        }
        var dlChanged = false
        for (pi in downloads.indices) {
            val pack = downloads[pi]
            if (pack.packId != packId) continue
            var packChanged = false
            val newCat = pack.category.ifBlank { detail.category }
            val newYear = pack.seasonYear ?: detail.seasonYear
            if (newCat != pack.category || newYear != pack.seasonYear) {
                packChanged = true
            }
            val updatedItems = pack.items.map { item ->
                val d = bySlotKey[LiveryConstants.slotKey(item.era, item.teamId, item.slotType)]
                val itemCat = item.category.ifBlank { newCat }
                val itemYear = item.seasonYear ?: newYear
                val allowSlotMeta = d != null && shouldSyncSlotMeta(
                    localBlobSha256 = item.blobSha256,
                    remoteBlobSha256 = d.blobSha256,
                    localDownloadedVersion = pack.downloadedVersion,
                    remoteBundleVersion = detail.bundleVersion,
                )
                val itemDispId = if (allowSlotMeta) d!!.displayTeamId.ifBlank { item.displayTeamId } else item.displayTeamId
                val itemDispName = if (allowSlotMeta) d!!.displayTeamName.ifBlank { item.displayTeamName } else item.displayTeamName
                val itemDrvId = if (allowSlotMeta) d!!.driverId.ifBlank { item.driverId } else item.driverId
                val itemDrvName = if (allowSlotMeta) d!!.driverName.ifBlank { item.driverName } else item.driverName
                if (item.category != itemCat ||
                    item.seasonYear != itemYear ||
                    item.displayTeamId != itemDispId ||
                    item.displayTeamName != itemDispName ||
                    item.driverId != itemDrvId ||
                    item.driverName != itemDrvName
                ) {
                    packChanged = true
                    item.copy(
                        category = itemCat,
                        seasonYear = itemYear,
                        displayTeamId = itemDispId,
                        displayTeamName = itemDispName,
                        driverId = itemDrvId,
                        driverName = itemDrvName,
                    )
                } else {
                    item
                }
            }
            if (packChanged) {
                downloads[pi] = pack.copy(
                    category = newCat,
                    seasonYear = newYear,
                    items = updatedItems,
                )
                dlChanged = true
            }
        }
        if (dlChanged) {
            saveDownloadsLocked(context, downloads)
        }

        val equipped = loadEquippedMap(context).toMutableMap()
        var eqChanged = false
        for ((k, rec) in equipped.entries.toList()) {
            if (rec.isLocal || rec.isStockOverride || rec.packId != packId) continue
            val d = bySlotKey[k]
            val newCat = rec.category.ifBlank { detail.category }
            val newYear = rec.seasonYear ?: detail.seasonYear
            val dlPair = downloadedByPackAndSlot[packId to k]
            val allowSlotMeta = d != null && (
                if (dlPair != null) {
                    shouldSyncSlotMeta(
                        localBlobSha256 = dlPair.second.blobSha256,
                        remoteBlobSha256 = d.blobSha256,
                        localDownloadedVersion = dlPair.first.downloadedVersion,
                        remoteBundleVersion = detail.bundleVersion,
                    )
                } else {
                    rec.itemVersion > 0L && rec.itemVersion == d.itemVersion
                }
            )
            val newDispId = if (allowSlotMeta) d!!.displayTeamId.ifBlank { rec.displayTeamId } else rec.displayTeamId
            val newDispName = if (allowSlotMeta) d!!.displayTeamName.ifBlank { rec.displayTeamName } else rec.displayTeamName
            val newDrvId = if (allowSlotMeta) d!!.driverId.ifBlank { rec.driverId } else rec.driverId
            val newDrvName = if (allowSlotMeta) d!!.driverName.ifBlank { rec.driverName } else rec.driverName
            if (rec.category != newCat ||
                rec.seasonYear != newYear ||
                rec.displayTeamId != newDispId ||
                rec.displayTeamName != newDispName ||
                rec.driverId != newDrvId ||
                rec.driverName != newDrvName
            ) {
                equipped[k] = rec.copy(
                    category = newCat,
                    seasonYear = newYear,
                    displayTeamId = newDispId,
                    displayTeamName = newDispName,
                    driverId = newDrvId,
                    driverName = newDrvName,
                )
                eqChanged = true
            }
        }
        if (eqChanged) {
            saveEquippedMapLocked(context, equipped)
        }
        dlChanged || eqChanged
    }

    /** 兼容旧调用点：仅补写车手/涂装车队元数据（仅限本地与远端 blob 一致时）。 */
    fun syncPackDriverMeta(context: Context, packId: String, details: List<LiveryItemDetail>): Boolean = synchronized(lock) {
        if (packId.isBlank() || details.isEmpty()) return false
        val bySlotKey = details.associateBy { LiveryConstants.slotKey(it.era, it.teamId, it.slotType) }
        val downloads = loadDownloads(context).toMutableList()
        val dlShaByKey = HashMap<String, String>()
        for (p in downloads) {
            if (p.packId != packId) continue
            for (it in p.items) {
                dlShaByKey[LiveryConstants.slotKey(it.era, it.teamId, it.slotType)] = it.blobSha256
            }
        }
        var dlChanged = false
        for (pi in downloads.indices) {
            val pack = downloads[pi]
            if (pack.packId != packId) continue
            var itemsChanged = false
            val updatedItems = pack.items.map { item ->
                val d = bySlotKey[LiveryConstants.slotKey(item.era, item.teamId, item.slotType)] ?: return@map item
                if (!shouldSyncSlotMeta(item.blobSha256, d.blobSha256, item.itemVersion, d.itemVersion)) {
                    return@map item
                }
                if (item.driverId != d.driverId ||
                    item.driverName != d.driverName ||
                    item.displayTeamId != d.displayTeamId ||
                    item.displayTeamName != d.displayTeamName
                ) {
                    itemsChanged = true
                    item.copy(
                        driverId = d.driverId,
                        driverName = d.driverName,
                        displayTeamId = d.displayTeamId,
                        displayTeamName = d.displayTeamName,
                    )
                } else {
                    item
                }
            }
            if (itemsChanged) {
                downloads[pi] = pack.copy(items = updatedItems)
                dlChanged = true
            }
        }
        if (dlChanged) {
            saveDownloadsLocked(context, downloads)
        }

        val equipped = loadEquippedMap(context).toMutableMap()
        var eqChanged = false
        for ((k, rec) in equipped.entries.toList()) {
            if (rec.isLocal || rec.isStockOverride || rec.packId != packId) continue
            val d = bySlotKey[k] ?: continue
            val localSha = dlShaByKey[k].orEmpty()
            if (!shouldSyncSlotMeta(localSha, d.blobSha256, rec.itemVersion, d.itemVersion)) {
                continue
            }
            if (rec.driverId != d.driverId ||
                rec.driverName != d.driverName ||
                rec.displayTeamId != d.displayTeamId ||
                rec.displayTeamName != d.displayTeamName
            ) {
                equipped[k] = rec.copy(
                    driverId = d.driverId,
                    driverName = d.driverName,
                    displayTeamId = d.displayTeamId,
                    displayTeamName = d.displayTeamName,
                )
                eqChanged = true
            }
        }
        if (eqChanged) {
            saveEquippedMapLocked(context, equipped)
        }
        dlChanged || eqChanged
    }

    /**
     * 离线本地回填：从本地已下载套装继承缺失的 `category`/`seasonYear`/`displayTeamId`/`driverId`，
     * 并在信箱 `active_equipped.json` 版本低于 [MAILBOX_ACTIVE_SCHEMA_VERSION] 时自动重写并广播，
     * 使已下载的现存 2023/2026 现实涂装无需重新下载即可立即附带车队英文名/国籍/颜色/引擎与车手信息。
     */
    fun backfillLocalAndSyncEquippedMeta(context: Context): Boolean {
        if (!AllFilesPermission.isGranted()) return false
        return synchronized(lock) {
            val downloads = loadDownloads(context)
            val packById = downloads.associateBy { it.packId }
            val slotByKey = HashMap<Pair<String, String>, DownloadedSlotRecord>()
            for (p in downloads) {
                for (it in p.items) {
                    slotByKey[p.packId to LiveryConstants.slotKey(it.era, it.teamId, it.slotType)] = it
                }
            }

            val equipped = loadEquippedMap(context).toMutableMap()
            var eqChanged = false
            for ((k, rec) in equipped.entries.toList()) {
                if (rec.isLocal || rec.isStockOverride || rec.packId.isBlank()) continue
                val pack = packById[rec.packId]
                val dlSlot = slotByKey[rec.packId to k]
                val newCat = rec.category.ifBlank { dlSlot?.category.orEmpty().ifBlank { pack?.category.orEmpty() } }
                val newYear = rec.seasonYear ?: dlSlot?.seasonYear ?: pack?.seasonYear
                val newDispId = rec.displayTeamId.ifBlank { dlSlot?.displayTeamId.orEmpty() }
                val newDispName = rec.displayTeamName.ifBlank { dlSlot?.displayTeamName.orEmpty() }
                val newDrvId = rec.driverId.ifBlank { dlSlot?.driverId.orEmpty() }
                val newDrvName = rec.driverName.ifBlank { dlSlot?.driverName.orEmpty() }
                if (rec.category != newCat ||
                    rec.seasonYear != newYear ||
                    rec.displayTeamId != newDispId ||
                    rec.displayTeamName != newDispName ||
                    rec.driverId != newDrvId ||
                    rec.driverName != newDrvName
                ) {
                    equipped[k] = rec.copy(
                        category = newCat,
                        seasonYear = newYear,
                        displayTeamId = newDispId,
                        displayTeamName = newDispName,
                        driverId = newDrvId,
                        driverName = newDrvName,
                    )
                    eqChanged = true
                }
            }

            val needsSchemaUpgrade = equipped.isNotEmpty() && CrossPkgMailbox.GAME_PACKAGES.any { pkg ->
                val raw = CrossPkgMailbox.read(pkg, MAILBOX_ACTIVE_JSON) ?: return@any true
                val ver = runCatching { JSONObject(raw).optInt("schema_ver", 0) }.getOrDefault(0)
                ver < MAILBOX_ACTIVE_SCHEMA_VERSION
            }

            if (eqChanged || needsSchemaUpgrade) {
                val ok = saveEquippedMapLocked(context, equipped)
                if (ok) {
                    Logger.i(TAG, "Backfilled & synced livery mailbox metadata (eqChanged=$eqChanged, schemaUpgrade=$needsSchemaUpgrade)")
                }
                ok
            } else {
                false
            }
        }
    }

    /** 列出已下载/已装配但仍缺历史涂装车队 ID 或头盔车手 ID 的现实套装 ID，供静默拉详情补齐（免重下）。 */
    fun collectPacksNeedingRemoteMeta(context: Context): List<String> = synchronized(lock) {
        val ids = LinkedHashSet<String>()
        val downloads = loadDownloads(context)
        for (p in downloads) {
            if (p.packId.isBlank()) continue
            val isReal = LiveryHistoryCatalog.isRealCategory(p.category)
            if (p.category.isBlank()) {
                ids.add(p.packId)
                continue
            }
            if (!isReal) continue
            val needsSplit = LiveryHistoryCatalog.needsDisplayTeamSplit(p.category, p.seasonYear)
            val missing = p.items.any { it ->
                (needsSplit && it.slotType == LiveryConstants.SLOT_LIVERY && it.displayTeamId.isBlank()) ||
                    ((it.slotType == LiveryConstants.SLOT_HELMET_1 || it.slotType == LiveryConstants.SLOT_HELMET_2) && it.driverId.isBlank())
            }
            if (missing) ids.add(p.packId)
        }
        for (rec in loadEquippedMap(context).values) {
            if (rec.isLocal || rec.isStockOverride || rec.packId.isBlank()) continue
            if (rec.category.isBlank()) {
                ids.add(rec.packId)
                continue
            }
            if (!LiveryHistoryCatalog.isRealCategory(rec.category)) continue
            val needsSplit = LiveryHistoryCatalog.needsDisplayTeamSplit(rec.category, rec.seasonYear)
            val missingTeam = needsSplit && rec.slotType == LiveryConstants.SLOT_LIVERY && rec.displayTeamId.isBlank()
            val missingDriver = (rec.slotType == LiveryConstants.SLOT_HELMET_1 || rec.slotType == LiveryConstants.SLOT_HELMET_2) &&
                rec.driverId.isBlank()
            if (missingTeam || missingDriver) ids.add(rec.packId)
        }
        ids.toList()
    }

    private fun saveDownloadsLocked(context: Context, list: List<DownloadedPackRecord>) {
        val arr = JSONArray()
        for (p in list) {
            val itemsArr = JSONArray()
            for (it in p.items) {
                itemsArr.put(
                    JSONObject().apply {
                        put("item_id", it.itemId)
                        put("pack_id", it.packId)
                        put("pack_title", it.packTitle)
                        put("era", it.era)
                        put("team_id", it.teamId)
                        put("team_name", it.teamName)
                        put("slot_type", it.slotType)
                        put("car_or_driver_id", it.carOrDriverId)
                        put("paint_metallic", it.paintMetallic)
                        put("finish_matte", it.finishMatte)
                        put("canonical_name", it.canonicalName)
                        put("blob_rel_path", it.blobRelPath)
                        put("blob_sha256", it.blobSha256)
                        put("blob_size", it.blobSize)
                        put("item_version", it.itemVersion)
                        put("author_username", it.authorUsername)
                        put("preview_url", it.previewUrl)
                        if (it.driverId.isNotBlank()) put("driver_id", it.driverId)
                        if (it.driverName.isNotBlank()) put("driver_name", it.driverName)
                        val effCat = it.category.ifBlank { p.category }
                        val effYear = it.seasonYear ?: p.seasonYear
                        if (effCat.isNotBlank()) put("category", effCat)
                        if (effYear != null) put("season_year", effYear)
                        if (it.displayTeamId.isNotBlank()) put("display_team_id", it.displayTeamId)
                        if (it.displayTeamName.isNotBlank()) put("display_team_name", it.displayTeamName)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("pack_id", p.packId)
                    put("title", p.title)
                    put("category", p.category)
                    put("pack_kind", p.packKind)
                    if (p.era != null) put("era", p.era) else put("era", JSONObject.NULL)
                    if (p.seasonYear != null) put("season_year", p.seasonYear) else put("season_year", JSONObject.NULL)
                    put("cover_url", p.coverUrl)
                    put("downloaded_version", p.downloadedVersion)
                    put("remote_version", p.remoteVersion)
                    put("remote_update_note", p.remoteUpdateNote)
                    put("downloaded_at_ms", p.downloadedAtMs)
                    put("items", itemsArr)
                }
            )
        }
        writeAtomicLocal(File(context.filesDir, DOWNLOADS_FILE), arr.toString())
        invalidateBlobIntegrityCache(context)
        _downloadsEpoch.update { it + 1L }
    }

    private fun saveEquippedMapLocked(context: Context, map: Map<String, EquippedSlotRecord>): Boolean {
        bindAppContext(context)
        val arr = JSONArray()
        val mailboxArr = JSONArray()
        for (rec in map.values) {
            arr.put(
                JSONObject().apply {
                    put("era", rec.era)
                    put("team_id", rec.teamId)
                    put("slot_type", rec.slotType)
                    put("car_or_driver_id", rec.carOrDriverId)
                    put("paint_metallic", rec.paintMetallic)
                    put("finish_matte", rec.finishMatte)
                    put("item_id", rec.itemId)
                    put("pack_id", rec.packId)
                    put("pack_title", rec.packTitle)
                    put("item_version", rec.itemVersion)
                    put("blob_rel_path", rec.blobRelPath)
                    put("preview_url", rec.previewUrl)
                    put("is_local", rec.isLocal)
                    put("is_stock_override", rec.isStockOverride)
                    put("local_file_name", rec.localFileName)
                    if (rec.driverId.isNotBlank()) put("driver_id", rec.driverId)
                    if (rec.driverName.isNotBlank()) put("driver_name", rec.driverName)
                    if (rec.category.isNotBlank()) put("category", rec.category)
                    if (rec.seasonYear != null) put("season_year", rec.seasonYear)
                    if (rec.displayTeamId.isNotBlank()) put("display_team_id", rec.displayTeamId)
                    if (rec.displayTeamName.isNotBlank()) put("display_team_name", rec.displayTeamName)
                }
            )
            mailboxArr.put(buildMailboxSlotJson(context, rec))
        }
        writeAtomicLocal(File(context.filesDir, EQUIPPED_FILE), arr.toString())

        val mailboxPayload = JSONObject().apply {
            put("schema_ver", MAILBOX_ACTIVE_SCHEMA_VERSION)
            put("updated_at", System.currentTimeMillis())
            put("items", mailboxArr)
        }.toString()
        var syncOk = true
        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
            if (!CrossPkgMailbox.writeAtomic(pkg, MAILBOX_ACTIVE_JSON, mailboxPayload)) {
                syncOk = false
            }
        }
        if (syncOk) {
            tools.alamobile.mod.config.GameMirror.writeText(context, MAILBOX_ACTIVE_JSON, mailboxPayload)
            notifyLiveriesChanged(context)
        }
        return syncOk
    }

    internal fun buildMailboxSlotJson(context: Context?, rec: EquippedSlotRecord): JSONObject =
        JSONObject().apply {
            put("era", rec.era)
            put("team_id", rec.teamId)
            put("slot_type", rec.slotType)
            put("car_or_driver_id", rec.carOrDriverId)
            if (rec.isStockOverride) {
                put("mode", "stock")
            } else {
                put("mode", "custom")
                put("paint_metallic", rec.paintMetallic)
                put("finish_matte", rec.finishMatte)
                put("blob_rel", rec.blobRelPath)
                if (!rec.isLocal) {
                    if (rec.slotType == LiveryConstants.SLOT_LIVERY) {
                        val meta = LiveryHistoryCatalog.resolveTeamGameMeta(
                            context = context,
                            category = rec.category,
                            seasonYear = rec.seasonYear,
                            modelTeamId = rec.teamId,
                            displayTeamId = rec.displayTeamId,
                        )
                        if (meta != null) {
                            put("team_en_name", meta.enName)
                            if (meta.engineName.isNotBlank()) put("engine_name", meta.engineName)
                            if (meta.nationality.isNotBlank()) put("team_nat", meta.nationality)
                            if (meta.primaryColor.isNotBlank()) put("primary_color", meta.primaryColor)
                            if (meta.secondaryColor.isNotBlank()) put("secondary_color", meta.secondaryColor)
                        }
                    } else if (rec.slotType == LiveryConstants.SLOT_HELMET_1 || rec.slotType == LiveryConstants.SLOT_HELMET_2) {
                        val meta = LiveryHistoryCatalog.resolveDriverGameMeta(
                            context = context,
                            category = rec.category,
                            driverId = rec.driverId,
                        )
                        if (meta != null) {
                            put("driver_first", meta.firstName)
                            put("driver_last", meta.lastName)
                            put("driver_short", meta.shortName)
                            if (meta.nationality.isNotBlank()) put("driver_nat", meta.nationality)
                            if (meta.familyFirst) put("driver_family_first", 1)
                        }
                    }
                }
            }
        }

    private fun writeAtomicLocal(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    private fun parseDownloadedPack(obj: JSONObject?): DownloadedPackRecord? {
        if (obj == null) return null
        val packId = obj.optString("pack_id", "")
        if (packId.isBlank()) return null
        val packCategory = if (obj.isNull("category")) "" else obj.optString("category", "")
        val packYear = if (obj.isNull("season_year")) null else obj.optInt("season_year")
        val itemsArr = obj.optJSONArray("items") ?: JSONArray()
        val items = (0 until itemsArr.length()).mapNotNull { i ->
            val it = itemsArr.optJSONObject(i) ?: return@mapNotNull null
            val itemCat = if (it.isNull("category")) "" else it.optString("category", "")
            val itemYear = if (it.isNull("season_year")) null else it.optInt("season_year")
            DownloadedSlotRecord(
                itemId = it.optString("item_id", ""),
                packId = packId,
                packTitle = it.optString("pack_title", obj.optString("title", "")),
                era = it.optInt("era", 0),
                teamId = it.optInt("team_id", 0),
                teamName = it.optString("team_name", ""),
                slotType = it.optString("slot_type", ""),
                carOrDriverId = it.optInt("car_or_driver_id", 0),
                paintMetallic = it.optInt("paint_metallic", 0),
                finishMatte = it.optInt("finish_matte", 0),
                canonicalName = it.optString("canonical_name", ""),
                blobRelPath = it.optString("blob_rel_path", ""),
                blobSha256 = it.optString("blob_sha256", ""),
                blobSize = it.optInt("blob_size", 0),
                itemVersion = it.optLong("item_version", 1L),
                authorUsername = it.optString("author_username", ""),
                previewUrl = it.optString("preview_url", ""),
                driverId = if (it.isNull("driver_id")) "" else it.optString("driver_id", ""),
                driverName = if (it.isNull("driver_name")) "" else it.optString("driver_name", ""),
                category = itemCat.ifBlank { packCategory },
                seasonYear = itemYear ?: packYear,
                displayTeamId = if (it.isNull("display_team_id")) "" else it.optString("display_team_id", ""),
                displayTeamName = if (it.isNull("display_team_name")) "" else it.optString("display_team_name", ""),
            )
        }
        return DownloadedPackRecord(
            packId = packId,
            title = obj.optString("title", ""),
            category = packCategory,
            packKind = obj.optString("pack_kind", ""),
            era = if (obj.isNull("era")) null else obj.optInt("era"),
            seasonYear = packYear,
            coverUrl = obj.optString("cover_url", ""),
            downloadedVersion = obj.optLong("downloaded_version", 1L),
            remoteVersion = obj.optLong("remote_version", obj.optLong("downloaded_version", 1L)),
            remoteUpdateNote = if (obj.isNull("remote_update_note")) "" else obj.optString("remote_update_note", ""),
            downloadedAtMs = obj.optLong("downloaded_at_ms", 0L),
            items = items,
        )
    }

    private fun parseEquipped(obj: JSONObject?): EquippedSlotRecord? {
        if (obj == null) return null
        fun optCleanString(key: String): String = if (obj.isNull(key)) "" else obj.optString(key, "")
        val itemId = optCleanString("item_id")
        if (itemId.isBlank()) return null
        return EquippedSlotRecord(
            era = obj.optInt("era", 0),
            teamId = obj.optInt("team_id", 0),
            slotType = optCleanString("slot_type"),
            carOrDriverId = obj.optInt("car_or_driver_id", 0),
            paintMetallic = obj.optInt("paint_metallic", 0),
            finishMatte = obj.optInt("finish_matte", 0),
            itemId = itemId,
            packId = optCleanString("pack_id"),
            packTitle = optCleanString("pack_title"),
            itemVersion = obj.optLong("item_version", 1L),
            blobRelPath = optCleanString("blob_rel_path"),
            previewUrl = optCleanString("preview_url"),
            isLocal = obj.optBoolean("is_local", false),
            isStockOverride = obj.optBoolean("is_stock_override", false),
            localFileName = optCleanString("local_file_name"),
            driverId = optCleanString("driver_id"),
            driverName = optCleanString("driver_name"),
            category = optCleanString("category"),
            seasonYear = if (obj.isNull("season_year") || !obj.has("season_year")) null else obj.optInt("season_year"),
            displayTeamId = optCleanString("display_team_id"),
            displayTeamName = optCleanString("display_team_name"),
        )
    }
}
