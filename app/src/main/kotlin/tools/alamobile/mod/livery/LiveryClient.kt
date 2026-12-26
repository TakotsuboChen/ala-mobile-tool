package tools.alamobile.mod.livery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.content.edit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import tools.alamobile.mod.PaddockClient
import tools.alamobile.mod.config.CrossPkgMailbox
import tools.alamobile.mod.net.ResilientHttp
import tools.alamobile.mod.util.AllFilesPermission
import tools.alamobile.mod.util.Logger
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 涂装系统服务端 HTTP 客户端（OkHttp + PaddockClient 登录态）。
 * 所有网络方法为阻塞 IO，调用方须在 `Dispatchers.IO` 执行。
 */
object LiveryClient {
    private const val TAG = "LiveryClient"
    private const val PREVIEW_DISK_MAX_BYTES = 100L * 1024 * 1024
    private const val PROOF_DISK_MAX_BYTES = 64L * 1024 * 1024
    private const val MARKET_SWR_TTL_MS = 60_000L
    private const val CATALOG_CACHE_PREFS = "livery_catalog_cache"
    private const val KEY_SEASONS_ETAG = "seasons_etag"
    private const val KEY_SEASONS_JSON = "seasons_json"
    private const val KEY_HOME_MARKET_JSON = "home_market_json"
    private const val PREVIEW_TRIM_INTERVAL_MS = 30_000L
    // 3 并发在 HTTP/2 单连接下既可打满手机端常用宽带，又能把偶发 L1→L2 回拉时的单流速率从 69 KB/s 翻倍到 138 KB/s，
    // 配合响应头后起算的 6s / 75 KB/s 判据，彻底避免长尾涂装回拉在 +5.1s 集体误触发 ?proxy=1 回落。
    private const val MAX_PARALLEL_BLOB_DOWNLOADS = 3
    private const val CDN_STALL_CHECK_AFTER_MS = 6_000L
    private const val CDN_MIN_SPEED_BYTES_PER_SEC = 75_000L
    private const val CDN_PREVIEW_STALL_CHECK_AFTER_MS = 4_000L
    private const val CDN_PREVIEW_MIN_SPEED_BYTES_PER_SEC = 32_768L

    private val prefetchExecutor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "livery-prefetch").apply { isDaemon = true }
    }

    private val previewMemCache = object : LruCache<String, Bitmap>(160) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    private val proofFullMemCache = object : LruCache<String, Bitmap>(24) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    private data class CachedPackDetail(val etag: String, val fetchedAtMs: Long, val detail: PackDetailResponse)
    private data class CachedHomeMarket(val fetchedAtMs: Long, val page: MarketPage)

    private val packDetailMemCache = object : LruCache<String, CachedPackDetail>(40) {
        override fun sizeOf(key: String, value: CachedPackDetail): Int = 1
    }

    private val inFlightPreviews = ConcurrentHashMap<String, CompletableFuture<Bitmap?>>()
    private val marketCacheLock = Any()
    @Volatile
    private var cachedHomeMarket: CachedHomeMarket? = null
    private val modQueueLock = Any()
    private var cachedModQueueETag: String = ""
    private var cachedModQueueList: List<ModSubmissionInfo>? = null

    @Volatile
    private var legacyPreviewDirCleaned = false
    private val lastPreviewTrimAtMs = AtomicLong(0L)
    private val lastProofTrimAtMs = AtomicLong(0L)

    /** 仅允许对当前围场主域请求附带 Bearer Token，避免外部 CDN URL 携带主站鉴权凭据。 */
    internal fun shouldAttachPaddockAuth(rawUrlOrPath: String, serverBaseUrl: String): Boolean {
        val trimmed = rawUrlOrPath.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("/")) return true
        val targetHost = trimmed.toHttpUrlOrNull()?.host ?: return false
        val baseHost = serverBaseUrl.trimEnd('/').toHttpUrlOrNull()?.host ?: return false
        return targetHost.equals(baseHost, ignoreCase = true)
    }

    internal fun selectPreferredBlobUrls(cdnUrl: String, blobUrl: String): List<String> {
        val candidates = ArrayList<String>(2)
        val c = cdnUrl.trim()
        val b = blobUrl.trim()
        if (c.isNotEmpty() && c != b) candidates.add(c)
        if (b.isNotEmpty()) candidates.add(b)
        return candidates
    }

    sealed class Result<out T> {
        data class Ok<T>(val data: T) : Result<T>()
        data class Err(
            val message: String,
            val code: Int = 0,
            val quotaExceeded: Boolean = false,
            val requiredBytes: Long = 0L,
            val quota: LiveryQuotaInfo? = null,
        ) : Result<Nothing>()
    }

    @Volatile internal var baseUrlOverrideForTest: String? = null
    @Volatile internal var authTokenOverrideForTest: String? = null
    @Volatile internal var cdnStallCheckAfterMsForTest: Long? = null
    @Volatile internal var cdnMinSpeedBpsForTest: Long? = null
    @Volatile internal var binaryRetryBackoffMsForTest: LongArray? = null

    private val DEFAULT_BINARY_RETRY_BACKOFF_MS = longArrayOf(400L, 1_200L)

    internal fun appendProxyBypassQuery(urlOrPath: String): String {
        val t = urlOrPath.trim()
        if (t.isEmpty() || t.contains("proxy=1")) return t
        val sep = if (t.contains('?')) '&' else '?'
        return "$t${sep}proxy=1"
    }

    internal fun resolvePreviewFallbackUrl(rawUrl: String, serverBaseUrl: String = baseUrl()): String? {
        val clean = rawUrl.trim()
        if (clean.isEmpty() || shouldAttachPaddockAuth(clean, serverBaseUrl)) return null
        val path = clean.toHttpUrlOrNull()?.encodedPath ?: return null
        val marker = "/liveries/previews/"
        val idx = path.indexOf(marker)
        if (idx < 0) return null
        val objectKey = path.substring(idx + 1)
        val base = serverBaseUrl.trimEnd('/')
        if (base.isEmpty()) return null
        return appendProxyBypassQuery("$base/api/public/liveries/previews/$objectKey")
    }

    internal fun selectPreferredPreviewUrls(rawUrl: String, serverBaseUrl: String = baseUrl()): List<String> {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return emptyList()
        val fallback = resolvePreviewFallbackUrl(clean, serverBaseUrl)
        return if (!fallback.isNullOrBlank() && fallback != clean) listOf(clean, fallback) else listOf(clean)
    }

    private fun downloadBinaryWithStallGuard(
        urlOrPath: String,
        withAuth: Boolean,
        enableStallGuard: Boolean,
        httpClient: ResilientHttp.RotatableClient = if (enableStallGuard) ResilientHttp.cdnBlob else ResilientHttp.transfer,
        stallCheckMsOverride: Long? = null,
        stallMinBpsOverride: Long? = null,
    ): ByteArray? {
        val curBase = baseUrl()
        val fullUrl = if (urlOrPath.startsWith("http")) urlOrPath else "$curBase$urlOrPath"
        val b = Request.Builder().url(fullUrl).get()
        if (withAuth && shouldAttachPaddockAuth(urlOrPath, curBase)) {
            val tok = token() ?: return null
            b.header("Authorization", "Bearer $tok")
        }
        val req = b.build()
        if (!enableStallGuard) {
            val backoffs = binaryRetryBackoffMsForTest ?: DEFAULT_BINARY_RETRY_BACKOFF_MS
            val maxAttempts = backoffs.size + 1
            var lastErrMsg: String? = null
            for (attempt in 0 until maxAttempts) {
                if (Thread.currentThread().isInterrupted) return null
                val call = httpClient.client().newCall(req)
                var shouldRetry = false
                try {
                    call.execute().use { resp ->
                        if (resp.isSuccessful) {
                            val data = resp.body?.bytes()
                            if (data != null && data.isNotEmpty()) return data
                            lastErrMsg = "empty body (HTTP ${resp.code})"
                            shouldRetry = attempt + 1 < maxAttempts
                        } else if (resp.code >= 500) {
                            lastErrMsg = "HTTP ${resp.code}"
                            shouldRetry = attempt + 1 < maxAttempts
                        } else {
                            Logger.w(TAG, "downloadBinary($urlOrPath) HTTP ${resp.code}")
                            return null
                        }
                    }
                } catch (e: IOException) {
                    if (call.isCanceled() || Thread.currentThread().isInterrupted) return null
                    val errKind = e.javaClass.simpleName.ifBlank { "IOException" }
                    httpClient.rotatePool("io:$errKind:${req.url.host}")
                    lastErrMsg = e.message ?: errKind
                    shouldRetry = attempt + 1 < maxAttempts
                    if (shouldRetry) {
                        Logger.w(
                            TAG,
                            "downloadBinary($urlOrPath) attempt ${attempt + 1}/$maxAttempts failed ($errKind: ${e.message}), retrying",
                        )
                    }
                } catch (e: Throwable) {
                    Logger.w(TAG, "downloadBinary($urlOrPath) failed: ${e.message}")
                    return null
                }
                if (!shouldRetry) break
                val delayMs = backoffs.getOrElse(attempt) { 0L }
                if (delayMs > 0L) {
                    try {
                        Thread.sleep(delayMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return null
                    }
                }
            }
            Logger.w(TAG, "downloadBinary($urlOrPath) failed: $lastErrMsg")
            return null
        }
        val call = httpClient.client().newCall(req)
        return try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null

                val checkAfterMs = stallCheckMsOverride ?: cdnStallCheckAfterMsForTest ?: CDN_STALL_CHECK_AFTER_MS
                val minBps = stallMinBpsOverride ?: cdnMinSpeedBpsForTest ?: CDN_MIN_SPEED_BYTES_PER_SEC
                // 从拿到响应头后起算正文吞吐，避免冷建连/TTFB 抖动被误算成下载卡死；连接与首字节超时由 connect/readTimeout 兜底。
                val startNs = System.nanoTime()
                val buf = ByteArray(64 * 1024)
                val out = ByteArrayOutputStream(maxOf(64 * 1024, body.contentLength().toInt().coerceIn(0, 4 * 1024 * 1024)))
                body.byteStream().use { stream ->
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        if (read > 0) out.write(buf, 0, read)
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        if (elapsedMs >= checkAfterMs && out.size().toLong() * 1000L < elapsedMs * minBps) {
                            call.cancel()
                            Logger.w(TAG, "CDN slow stall ($elapsedMs ms, ${out.size()} B) on $urlOrPath -> fallback")
                            return null
                        }
                    }
                }
                out.toByteArray()
            }
        } catch (e: IOException) {
            if (!call.isCanceled()) {
                httpClient.rotatePool("cdn_io:${e.javaClass.simpleName}:${req.url.host}")
            }
            Logger.w(TAG, "downloadBinary($urlOrPath) failed: ${e.message}")
            null
        } catch (e: Throwable) {
            Logger.w(TAG, "downloadBinary($urlOrPath) failed: ${e.message}")
            null
        }
    }

    internal fun downloadBinary(urlOrPath: String, withAuth: Boolean): ByteArray? =
        downloadBinaryWithStallGuard(urlOrPath, withAuth = withAuth, enableStallGuard = false)

    internal fun downloadPreviewWithFallback(rawUrl: String, requiresAuth: Boolean): ByteArray? {
        val candidates = selectPreferredPreviewUrls(rawUrl)
        val hasFallback = candidates.size > 1
        for ((idx, candidate) in candidates.withIndex()) {
            val isExternalCdn = !shouldAttachPaddockAuth(candidate, baseUrl())
            val useFastGuard = hasFallback && idx == 0 && isExternalCdn
            val bytes = downloadBinaryWithStallGuard(
                urlOrPath = candidate,
                withAuth = requiresAuth && !isExternalCdn,
                enableStallGuard = useFastGuard,
                httpClient = if (useFastGuard) ResilientHttp.cdnPreview else ResilientHttp.transfer,
                stallCheckMsOverride = if (useFastGuard) (cdnStallCheckAfterMsForTest ?: CDN_PREVIEW_STALL_CHECK_AFTER_MS) else null,
                stallMinBpsOverride = if (useFastGuard) (cdnMinSpeedBpsForTest ?: CDN_PREVIEW_MIN_SPEED_BYTES_PER_SEC) else null,
            )
            if (bytes != null && bytes.isNotEmpty()) return bytes
        }
        return null
    }

    internal fun downloadBlobWithFallback(cdnUrl: String, blobUrl: String): ByteArray? {
        val candidates = selectPreferredBlobUrls(cdnUrl, blobUrl)
        val hasFallback = candidates.size > 1
        for ((idx, candidate) in candidates.withIndex()) {
            val isExternalCdn = !shouldAttachPaddockAuth(candidate, baseUrl())
            val useStallGuard = hasFallback && idx == 0 && isExternalCdn
            // 若外部 CDN 已失败或触发低速保护，回退到主站流时强制加 ?proxy=1，防止服务端 302 再踢回故障节点。
            val effectiveTarget = if (idx > 0 && hasFallback && shouldAttachPaddockAuth(candidate, baseUrl())) {
                appendProxyBypassQuery(candidate)
            } else {
                candidate
            }
            val useAuth = shouldAttachPaddockAuth(effectiveTarget, baseUrl())
            val data = downloadBinaryWithStallGuard(effectiveTarget, withAuth = useAuth, enableStallGuard = useStallGuard)
            if (data != null && data.isNotEmpty()) return data
        }
        return null
    }

    /** 免配额单槽直连拉取（先走服务端 302 EdgeOne CDN，失败或卡顿再回落 ?proxy=1 热备流）。 */
    internal fun downloadBlobDirectWithProxyFallback(blobUrl: String): ByteArray? {
        val clean = blobUrl.trim()
        if (clean.isEmpty()) return null
        val proxyUrl = appendProxyBypassQuery(clean)
        val candidates = if (proxyUrl != clean) listOf(clean, proxyUrl) else listOf(clean)
        val hasFallback = candidates.size > 1
        for ((idx, candidate) in candidates.withIndex()) {
            val useAuth = shouldAttachPaddockAuth(candidate, baseUrl())
            val useStallGuard = hasFallback && idx == 0
            val data = downloadBinaryWithStallGuard(candidate, withAuth = useAuth, enableStallGuard = useStallGuard)
            if (data != null && data.isNotEmpty()) return data
        }
        return null
    }

    private fun baseUrl(): String = (baseUrlOverrideForTest ?: PaddockClient.currentServerBase()).trimEnd('/')

    private fun token(): String? = authTokenOverrideForTest?.takeIf { it.isNotBlank() }
        ?: PaddockClient.peekAuthToken()?.takeIf { it.isNotBlank() }

    private fun jsonErr(code: Int, raw: String): String {
        return try {
            val obj = JSONObject(raw)
            if (!obj.isNull("error")) obj.optString("error", "HTTP $code")
            else if (!obj.isNull("message")) obj.optString("message", "HTTP $code")
            else "HTTP $code"
        } catch (_: Throwable) {
            "HTTP $code"
        }
    }

    private fun parseQuotaJson(obj: JSONObject?): LiveryQuotaInfo? {
        if (obj == null) return null
        return LiveryQuotaInfo(
            yearMonth = if (obj.isNull("year_month")) "" else obj.optString("year_month", ""),
            unlimited = obj.optBoolean("unlimited", false),
            baseQuotaMb = obj.optLong("base_quota_mb", 120L),
            contribBonusMb = obj.optLong("contrib_bonus_mb", 20L),
            sponsorBonusMbPerYuan = obj.optLong("sponsor_bonus_mb_per_yuan", 20L),
            baseBytes = obj.optLong("base_bytes", 120L * 1024L * 1024L),
            contribCount = obj.optLong("contrib_count", 0L),
            contribBonusBytes = obj.optLong("contrib_bonus_bytes", 0L),
            sponsorTotalCents = obj.optLong("sponsor_total_cents", 0L),
            sponsorBonusBytes = obj.optLong("sponsor_bonus_bytes", 0L),
            limitBytes = obj.optLong("limit_bytes", 120L * 1024L * 1024L),
            usedBytes = obj.optLong("used_bytes", 0L),
            remainingBytes = obj.optLong("remaining_bytes", 0L),
        )
    }

    private fun parseHttpError(code: Int, raw: String): Result.Err {
        val msg = jsonErr(code, raw)
        if (code == 429) {
            try {
                val obj = JSONObject(raw)
                if (obj.optString("code", "") == "quota_exceeded") {
                    val reqBytes = obj.optLong("required_bytes", 0L)
                    val qObj = parseQuotaJson(obj.optJSONObject("quota"))
                    if (qObj != null) {
                        LiveryStore.updateQuota(qObj)
                    }
                    return Result.Err(
                        message = msg,
                        code = code,
                        quotaExceeded = true,
                        requiredBytes = reqBytes,
                        quota = qObj,
                    )
                }
            } catch (_: Throwable) {
            }
        }
        return Result.Err(msg, code)
    }

    private fun jsonGet(pathAndQuery: String): Result<JSONObject> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val req = Request.Builder()
                .url("${baseUrl()}$pathAndQuery")
                .header("Authorization", "Bearer $tok")
                .get()
                .build()
            ResilientHttp.api.execute(req, retryOnIoError = true).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Result.Err(jsonErr(resp.code, raw), resp.code)
                } else {
                    Result.Ok(JSONObject(raw))
                }
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "GET $pathAndQuery failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    private fun jsonPost(path: String, body: JSONObject, retryOnIoError: Boolean = false): Result<JSONObject> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val rb = body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("${baseUrl()}$path")
                .header("Authorization", "Bearer $tok")
                .post(rb)
                .build()
            ResilientHttp.api.execute(req, retryOnIoError = retryOnIoError).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    parseHttpError(resp.code, raw)
                } else {
                    Result.Ok(if (raw.isBlank()) JSONObject() else JSONObject(raw))
                }
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "POST $path failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    private fun jsonPatch(path: String, body: JSONObject): Result<Unit> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val rb = body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("${baseUrl()}$path")
                .header("Authorization", "Bearer $tok")
                .patch(rb)
                .build()
            ResilientHttp.api.execute(req, retryOnIoError = false).use { resp ->
                if (!resp.isSuccessful) {
                    Result.Err(jsonErr(resp.code, resp.body?.string().orEmpty()), resp.code)
                } else {
                    Result.Ok(Unit)
                }
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "PATCH $path failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    private fun jsonDelete(path: String): Result<Unit> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val req = Request.Builder()
                .url("${baseUrl()}$path")
                .header("Authorization", "Bearer $tok")
                .delete()
                .build()
            ResilientHttp.api.execute(req, retryOnIoError = false).use { resp ->
                if (!resp.isSuccessful) {
                    Result.Err(jsonErr(resp.code, resp.body?.string().orEmpty()), resp.code)
                } else {
                    Result.Ok(Unit)
                }
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "DELETE $path failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    private fun isJpegBytes(bytes: ByteArray): Boolean =
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()

    private fun decodePreview256Bitmap(bytes: ByteArray): Bitmap? {
        val config = if (isJpegBytes(bytes)) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        // 常规 256x256 JPEG 预览体积约 10-60KB：单次直接解码，省去 inJustDecodeBounds 二次扫描。
        if (bytes.size <= 80 * 1024) {
            val bmp = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inPreferredConfig = config },
            ) ?: return null
            if (bmp.width <= 512 && bmp.height <= 512) return bmp
            bmp.recycle()
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        while (opts.outWidth / (sample * 2) >= 256) sample *= 2
        return BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = config
            },
        )
    }

    private fun decodePreview256DiskFile(diskFile: File): Bitmap? {
        val len = diskFile.length()
        if (len in 1..(80L * 1024L)) {
            val bmp = BitmapFactory.decodeFile(
                diskFile.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 },
            ) ?: return null
            if (bmp.width <= 512 && bmp.height <= 512) return bmp
            bmp.recycle()
        }
        val diskOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(diskFile.absolutePath, diskOpts)
        var diskSample = 1
        while (diskOpts.outWidth / (diskSample * 2) >= 256) diskSample *= 2
        return BitmapFactory.decodeFile(
            diskFile.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = diskSample },
        )
    }

    // ── 预览图与证明图缓存（SHA-256 磁盘命名 + 原始字节落盘 + 并发去重，覆盖公开与鉴权 256×256 缩略图）──

    private fun sha256String(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun peekPreviewCache(url: String): Bitmap? = if (url.isBlank()) null else previewMemCache.get(url)

    fun prefetchPreviewUrls(
        context: Context,
        urls: Collection<String>,
        requiresAuth: Boolean = false,
        maxItems: Int = 12,
    ) {
        val appCtx = context.applicationContext ?: context
        for (clean in urls.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && previewMemCache.get(it) == null && !inFlightPreviews.containsKey(it) }
            .distinct()
            .take(maxItems.coerceAtLeast(0))
        ) {
            prefetchExecutor.execute {
                fetchPreviewBitmap(appCtx, clean, requiresAuth = requiresAuth)
            }
        }
    }

    fun seedPreviewCache(context: Context, url: String, bitmap: Bitmap) {
        if (url.isBlank()) return
        previewMemCache.put(url, bitmap)
        try {
            val dir = File(context.cacheDir, "livery_previews_256").also { if (!it.isDirectory) it.mkdirs() }
            val name = sha256String(url) + ".jpg"
            val diskFile = File(dir, name)
            val tmp = File(dir, "$name.tmp")
            val bytes = ByteArrayOutputStream().use { baos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, baos)
                baos.toByteArray()
            }
            tmp.outputStream().use { it.write(bytes) }
            if (!tmp.renameTo(diskFile)) {
                diskFile.writeBytes(bytes)
                tmp.delete()
            }
            maybeTrimDiskCache(dir, PREVIEW_DISK_MAX_BYTES, lastPreviewTrimAtMs)
        } catch (_: Throwable) {
        }
    }

    fun fetchPreviewBitmap(context: Context, rawUrl: String, requiresAuth: Boolean = false): Bitmap? {
        if (rawUrl.isBlank() || (!rawUrl.startsWith("http") && !rawUrl.startsWith("/"))) return null
        previewMemCache.get(rawUrl)?.let { return it }

        val mine = CompletableFuture<Bitmap?>()
        val inFlight = inFlightPreviews.putIfAbsent(rawUrl, mine)
        if (inFlight != null) {
            return try {
                inFlight.get()
            } catch (_: Throwable) {
                null
            }
        }

        var result: Bitmap? = null
        try {
            if (!legacyPreviewDirCleaned) {
                legacyPreviewDirCleaned = true
                try {
                    File(context.cacheDir, "livery_previews").takeIf { it.exists() }?.deleteRecursively()
                } catch (_: Throwable) {
                }
            }
            val dir = File(context.cacheDir, "livery_previews_256").also { if (!it.isDirectory) it.mkdirs() }
            val cacheName = sha256String(rawUrl) + ".jpg"
            val diskFile = File(dir, cacheName)
            if (diskFile.isFile) {
                decodePreview256DiskFile(diskFile)?.let { cachedBmp ->
                    previewMemCache.put(rawUrl, cachedBmp)
                    result = cachedBmp
                    return cachedBmp
                }
                diskFile.delete()
            }

            val bytes = downloadPreviewWithFallback(rawUrl, requiresAuth = requiresAuth) ?: return null
            val bmp = decodePreview256Bitmap(bytes) ?: return null

            // 直接把服务器下发的原始字节写入磁盘（不经二次 JPEG 压缩失真），公开与鉴权 256 图均适用。
            try {
                val tmp = File(dir, "$cacheName.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(diskFile)) {
                    diskFile.writeBytes(bytes)
                    tmp.delete()
                }
                maybeTrimDiskCache(dir, PREVIEW_DISK_MAX_BYTES, lastPreviewTrimAtMs)
            } catch (_: Throwable) {
            }
            previewMemCache.put(rawUrl, bmp)
            result = bmp
            return bmp
        } finally {
            mine.complete(result)
            inFlightPreviews.remove(rawUrl, mine)
        }
    }

    fun fetchFullProofBitmap(
        rawUrl: String,
        context: Context? = PaddockClient.peekContext(),
    ): Bitmap? {
        if (rawUrl.isBlank() || (!rawUrl.startsWith("http") && !rawUrl.startsWith("/"))) return null
        proofFullMemCache.get(rawUrl)?.let { return it }

        val dir = context?.let { File(it.cacheDir, "livery_proofs_full").also { d -> if (!d.isDirectory) d.mkdirs() } }
        val cacheName = sha256String(rawUrl) + ".bin"
        val diskFile = dir?.let { File(it, cacheName) }
        val diskBytes = if (diskFile != null && diskFile.isFile) {
            try {
                diskFile.readBytes().also { diskFile.setLastModified(System.currentTimeMillis()) }
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }

        val bytes = diskBytes ?: (downloadBinary(rawUrl, withAuth = true) ?: return null)
        if (diskBytes == null && diskFile != null) {
            try {
                val tmp = File(dir, "$cacheName.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(diskFile)) {
                    diskFile.writeBytes(bytes)
                    tmp.delete()
                }
                maybeTrimDiskCache(dir, PROOF_DISK_MAX_BYTES, lastProofTrimAtMs)
            } catch (_: Throwable) {
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= 1600) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        proofFullMemCache.put(rawUrl, bmp)
        return bmp
    }

    private fun maybeTrimDiskCache(dir: File, maxBytes: Long, gateMs: AtomicLong) {
        val now = System.currentTimeMillis()
        val prev = gateMs.get()
        if (now - prev < PREVIEW_TRIM_INTERVAL_MS || !gateMs.compareAndSet(prev, now)) return
        trimDiskCache(dir, maxBytes)
    }

    private fun trimDiskCache(dir: File, maxBytes: Long) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files.sortedBy { it.lastModified() }) {
            total -= f.length()
            f.delete()
            if (total <= maxBytes * 8 / 10) break
        }
    }

    // ── 目录 / 权限 / 市场 / 详情 ──

    private fun parseSeasonsJsonArray(seasonsArr: JSONArray): List<CatalogSeason> =
        (0 until seasonsArr.length()).mapNotNull { i ->
            val sObj = seasonsArr.optJSONObject(i) ?: return@mapNotNull null
            val year = sObj.optInt("year", 0)
            val gpsArr = sObj.optJSONArray("gps") ?: JSONArray()
            val gps = (0 until gpsArr.length()).mapNotNull { j ->
                val gObj = gpsArr.optJSONObject(j) ?: return@mapNotNull null
                val slug = gObj.optString("gp_slug", "")
                val rawName = gObj.optString("gp_name", "")
                val gpName = LiveryConstants.formatGpNameSpacing(
                    if (slug == "preseason" && rawName == "季前测试 / 季前发布") "季前涂装" else rawName
                )
                CatalogGP(
                    id = gObj.optInt("id", 0),
                    seasonYear = gObj.optInt("season_year", year),
                    roundOrder = gObj.optInt("round_order", 0),
                    gpSlug = slug,
                    gpName = gpName,
                )
            }
            CatalogSeason(year = year, gps = gps)
        }

    fun fetchCatalog(context: Context? = PaddockClient.peekContext()): Result<LiveryCatalogResponse> {
        val prefs = context?.getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE)
        val cachedETag = prefs?.getString(KEY_SEASONS_ETAG, "").orEmpty()
        val cachedSeasonsRaw = prefs?.getString(KEY_SEASONS_JSON, "").orEmpty()
        val query = if (cachedETag.isNotBlank() && cachedSeasonsRaw.isNotBlank()) {
            "/v1/liveries/catalog?seasons_etag=${java.net.URLEncoder.encode(cachedETag, "UTF-8")}"
        } else {
            "/v1/liveries/catalog"
        }
        return when (val r = jsonGet(query)) {
            is Result.Err -> r
            is Result.Ok -> {
                val obj = r.data
                val unchanged = obj.optBoolean("seasons_unchanged", false)
                val newETag = if (obj.isNull("seasons_etag")) "" else obj.optString("seasons_etag", "")
                val seasons = if (unchanged && cachedSeasonsRaw.isNotBlank()) {
                    try {
                        parseSeasonsJsonArray(JSONArray(cachedSeasonsRaw)).ifEmpty { LiveryConstants.BUILTIN_SEASONS }
                    } catch (_: Throwable) {
                        LiveryConstants.BUILTIN_SEASONS
                    }
                } else {
                    val seasonsArr = obj.optJSONArray("seasons") ?: JSONArray()
                    if (prefs != null && newETag.isNotBlank() && seasonsArr.length() > 0) {
                        prefs.edit {
                            putString(KEY_SEASONS_ETAG, newETag)
                            putString(KEY_SEASONS_JSON, seasonsArr.toString())
                        }
                    }
                    parseSeasonsJsonArray(seasonsArr).ifEmpty { LiveryConstants.BUILTIN_SEASONS }
                }

                val pObj = obj.optJSONObject("permissions") ?: JSONObject()
                val perms = LiveryPermissions(
                    isModerator = pObj.optBoolean("is_moderator", false),
                    modPendingCount = pObj.optInt("mod_pending_count", 0),
                    modPendingSubmissions = pObj.optInt("mod_pending_submissions", 0),
                    modPendingFeedbacks = pObj.optInt("mod_pending_feedbacks", 0),
                    activeClaimedSubmissionId = if (pObj.isNull("active_claimed_submission_id")) "" else pObj.optString("active_claimed_submission_id", ""),
                    activeClaimExpiresAtMs = if (pObj.isNull("active_claim_expires_at_ms")) 0L else pObj.optLong("active_claim_expires_at_ms", 0L),
                    banStatus = pObj.optString("ban_status", "active"),
                    remainingSec = pObj.optLong("remaining_sec", 0L),
                    banUntil = if (pObj.isNull("ban_until")) null else pObj.optString("ban_until", ""),
                    banReason = if (pObj.isNull("ban_reason")) "" else pObj.optString("ban_reason", ""),
                    banMessage = if (pObj.isNull("ban_message")) "" else pObj.optString("ban_message", ""),
                    feedbackBanStatus = pObj.optString("feedback_ban_status", "active"),
                    feedbackRemainingSec = pObj.optLong("feedback_remaining_sec", 0L),
                    feedbackBanUntil = if (pObj.isNull("feedback_ban_until")) null else pObj.optString("feedback_ban_until", ""),
                    feedbackBanReason = if (pObj.isNull("feedback_ban_reason")) "" else pObj.optString("feedback_ban_reason", ""),
                    feedbackBanMessage = if (pObj.isNull("feedback_ban_message")) "" else pObj.optString("feedback_ban_message", ""),
                )
                val quotaInfo = parseQuotaJson(obj.optJSONObject("quota"))
                if (quotaInfo != null) {
                    LiveryStore.updateQuota(quotaInfo)
                }
                Result.Ok(LiveryCatalogResponse(seasons = seasons, permissions = perms, quota = quotaInfo))
            }
        }
    }

    fun fetchQuota(): Result<LiveryQuotaInfo> {
        return when (val r = jsonGet("/v1/liveries/quota")) {
            is Result.Err -> r
            is Result.Ok -> {
                val quotaInfo = parseQuotaJson(r.data.optJSONObject("quota"))
                    ?: return Result.Err("响应缺少 quota 字段")
                LiveryStore.updateQuota(quotaInfo)
                Result.Ok(quotaInfo)
            }
        }
    }

    data class MarketPage(val total: Int, val items: List<MarketPackSummary>)

    fun invalidateMarketCache() {
        cachedHomeMarket = null
    }

    internal fun parseMarketPageJson(root: JSONObject): MarketPage {
        val total = root.optInt("total", 0)
        val arr = root.optJSONArray("items") ?: JSONArray()
        val list = (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val erasArr = o.optJSONArray("eras") ?: JSONArray()
            val eras = (0 until erasArr.length()).map { erasArr.optInt(it) }
            MarketPackSummary(
                id = o.optString("id", ""),
                category = o.optString("category", ""),
                packKind = o.optString("pack_kind", ""),
                isOriginal = o.optBoolean("is_original", false),
                era = if (o.isNull("era")) null else o.optInt("era"),
                seasonYear = if (o.isNull("season_year")) null else o.optInt("season_year"),
                gpId = if (o.isNull("gp_id")) null else o.optInt("gp_id"),
                gpName = if (o.isNull("gp_name")) "" else o.optString("gp_name", ""),
                title = o.optString("title", ""),
                coverUrl = o.optString("cover_url", ""),
                bundleVersion = o.optLong("bundle_version", 1L),
                downloadCount = o.optLong("download_count", 0L),
                ownerUserId = o.optString("owner_user_id", ""),
                ownerUsername = o.optString("owner_username", ""),
                updatedAt = o.optString("updated_at", ""),
                itemCount = o.optInt("item_count", 0),
                hasLivery = o.optBoolean("has_livery", false),
                hasSuit = o.optBoolean("has_suit", false),
                hasHelmet = o.optBoolean("has_helmet", false),
                eras = eras,
            )
        }
        return MarketPage(total = total, items = list)
    }

    fun peekInMemoryHomeMarket(): MarketPage? = cachedHomeMarket?.page

    fun peekPersistentHomeMarket(context: Context): MarketPage? {
        cachedHomeMarket?.page?.let { return it }
        val prefs = context.getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_HOME_MARKET_JSON, "").orEmpty()
        if (raw.isBlank()) return null
        return try {
            parseMarketPageJson(JSONObject(raw))
        } catch (_: Throwable) {
            null
        }
    }

    fun fetchMarket(
        query: String,
        sort: String,
        type: String,
        era: String,
        year: String = "all",
        offset: Int,
        limit: Int = 20,
        forceRefresh: Boolean = false,
        context: Context? = PaddockClient.peekContext(),
    ): Result<MarketPage> {
        val isHomeDefault = query.isBlank() && sort == "recommended" && type == "all" && era == "all" && year == "all" && offset == 0 && limit == 20
        if (isHomeDefault && !forceRefresh) {
            val cached = cachedHomeMarket
            if (cached != null && System.currentTimeMillis() - cached.fetchedAtMs < MARKET_SWR_TTL_MS) {
                return Result.Ok(cached.page)
            }
        }
        val urlBuilder = "${baseUrl()}/v1/liveries/market".toHttpUrlOrNull()?.newBuilder()
            ?: return Result.Err("服务器地址无效")
        if (query.isNotBlank()) urlBuilder.addQueryParameter("q", query.trim())
        urlBuilder.addQueryParameter("sort", sort)
        urlBuilder.addQueryParameter("type", type)
        if (year.isNotBlank() && year != "all") urlBuilder.addQueryParameter("year", year)
        urlBuilder.addQueryParameter("era", era)
        urlBuilder.addQueryParameter("offset", offset.toString())
        urlBuilder.addQueryParameter("limit", limit.toString())

        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $tok")
                .get()
                .build()
            ResilientHttp.api.execute(req, retryOnIoError = true).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return Result.Err(jsonErr(resp.code, raw), resp.code)
                val page = parseMarketPageJson(JSONObject(raw))
                if (context != null && page.items.isNotEmpty()) {
                    prefetchPreviewUrls(context, page.items.map { it.coverUrl }, maxItems = 10)
                }
                if (isHomeDefault) {
                    synchronized(marketCacheLock) {
                        cachedHomeMarket = CachedHomeMarket(System.currentTimeMillis(), page)
                    }
                    context?.getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE)?.edit {
                        putString(KEY_HOME_MARKET_JSON, raw)
                    }
                }
                Result.Ok(page)
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "fetchMarket failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    fun peekPackDetail(packId: String): PackDetailResponse? =
        if (packId.isBlank()) null else packDetailMemCache.get(packId)?.detail

    fun invalidatePackDetail(packId: String) {
        if (packId.isNotBlank()) packDetailMemCache.remove(packId)
    }

    private fun parsePackDetailResponse(packId: String, root: JSONObject): Result<PackDetailResponse> {
        val p = root.optJSONObject("pack") ?: return Result.Err("响应缺少 pack 字段")
        val cArr = p.optJSONArray("contributors") ?: JSONArray()
        val contributors = (0 until cArr.length()).mapNotNull { i -> cArr.optString(i, "").takeIf { it.isNotBlank() } }
        val itemsArr = root.optJSONArray("items") ?: JSONArray()
        val items = (0 until itemsArr.length()).mapNotNull { i ->
            val o = itemsArr.optJSONObject(i) ?: return@mapNotNull null
            LiveryItemDetail(
                id = o.optString("id", ""),
                era = o.optInt("era", 0),
                eraName = o.optString("era_name", ""),
                teamId = o.optInt("team_id", 0),
                teamName = o.optString("team_name", ""),
                slotType = o.optString("slot_type", ""),
                slotLabel = o.optString("slot_label", ""),
                carOrDriverId = o.optInt("car_or_driver_id", 0),
                paintMetallic = o.optInt("paint_metallic", 0),
                finishMatte = o.optInt("finish_matte", 0),
                displayTeamId = if (o.isNull("display_team_id")) "" else o.optString("display_team_id", ""),
                displayTeamName = if (o.isNull("display_team_name")) "" else o.optString("display_team_name", ""),
                driverId = if (o.isNull("driver_id")) "" else o.optString("driver_id", ""),
                driverName = if (o.isNull("driver_name")) "" else o.optString("driver_name", ""),
                canonicalName = o.optString("canonical_name", ""),
                previewUrl = o.optString("preview_url", ""),
                blobSha256 = o.optString("blob_sha256", ""),
                blobSize = o.optInt("blob_size", 0),
                itemVersion = o.optLong("item_version", 1L),
                authorUserId = o.optString("author_user_id", ""),
                authorUsername = o.optString("author_username", ""),
                updatedAt = o.optString("updated_at", ""),
            )
        }
        return Result.Ok(
            PackDetailResponse(
                id = p.optString("id", packId),
                category = p.optString("category", ""),
                packKind = p.optString("pack_kind", ""),
                isOriginal = p.optBoolean("is_original", false),
                era = if (p.isNull("era")) null else p.optInt("era"),
                seasonYear = if (p.isNull("season_year")) null else p.optInt("season_year"),
                gpId = if (p.isNull("gp_id")) null else p.optInt("gp_id"),
                gpName = if (p.isNull("gp_name")) "" else p.optString("gp_name", ""),
                title = p.optString("title", ""),
                description = if (p.isNull("description")) "" else p.optString("description", ""),
                coverUrl = p.optString("cover_url", ""),
                bundleVersion = p.optLong("bundle_version", 1L),
                downloadCount = p.optLong("download_count", 0L),
                lastUpdateNote = if (p.isNull("last_update_note")) "" else p.optString("last_update_note", ""),
                isEditLocked = p.optBoolean("is_edit_locked", false),
                editLockMessage = if (p.isNull("edit_lock_message")) "" else p.optString("edit_lock_message", ""),
                ownerUserId = p.optString("owner_user_id", ""),
                ownerUsername = p.optString("owner_username", ""),
                contributors = contributors,
                updatedAt = p.optString("updated_at", ""),
                myDownloadedVersion = p.optLong("my_downloaded_version", 0L),
                hasUpdate = p.optBoolean("has_update", false),
                canOwnerEdit = p.optBoolean("can_owner_edit", false),
                canCollaborate = p.optBoolean("can_collaborate", false),
                isModerator = p.optBoolean("is_moderator", false),
                hasPendingUpdate = p.optBoolean("has_pending_update", false),
                totalBlobSize = p.optLong("total_blob_size", 0L),
                uniqueContributorCount = p.optInt("unique_contributor_count", 0),
                soleContributorUserId = if (p.isNull("sole_contributor_user_id")) "" else p.optString("sole_contributor_user_id", ""),
                isSoleContributorSelf = p.optBoolean("is_sole_contributor_self", false),
                items = items,
            )
        )
    }

    fun fetchPackDetail(
        packId: String,
        forceRefresh: Boolean = false,
        context: Context? = PaddockClient.peekContext(),
    ): Result<PackDetailResponse> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        val cached = if (forceRefresh) null else packDetailMemCache.get(packId)
        return try {
            val reqB = Request.Builder()
                .url("${baseUrl()}/v1/liveries/packs/$packId")
                .header("Authorization", "Bearer $tok")
            if (cached != null && cached.etag.isNotBlank()) {
                reqB.header("If-None-Match", cached.etag)
            }
            ResilientHttp.api.execute(reqB.get().build(), retryOnIoError = true).use { resp ->
                if (resp.code == 304 && cached != null) {
                    packDetailMemCache.put(packId, cached.copy(fetchedAtMs = System.currentTimeMillis()))
                    if (context != null) {
                        val urls = listOf(cached.detail.coverUrl) + cached.detail.items.take(12).map { it.previewUrl }
                        prefetchPreviewUrls(context, urls, maxItems = 13)
                    }
                    return Result.Ok(cached.detail)
                }
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.Err(jsonErr(resp.code, raw), resp.code)
                }
                val parsed = parsePackDetailResponse(packId, JSONObject(raw))
                if (parsed is Result.Ok) {
                    val etag = resp.header("ETag").orEmpty()
                    packDetailMemCache.put(packId, CachedPackDetail(etag, System.currentTimeMillis(), parsed.data))
                    if (context != null) {
                        val urls = listOf(parsed.data.coverUrl) + parsed.data.items.take(12).map { it.previewUrl }
                        prefetchPreviewUrls(context, urls, maxItems = 13)
                    }
                }
                parsed
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "fetchPackDetail failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    data class DownloadPackOutcome(
        val record: DownloadedPackRecord,
        val downloadedCount: Int,
        val reusedCount: Int,
    )

    data class RepairCorruptedOutcome(
        val inspectedCorrupted: Int,
        val repairedFromMirror: Int,
        val repairedFromLocal: Int,
        val repairedFromRemote: Int,
        val failed: Int,
    ) {
        val repairedTotal: Int get() = repairedFromMirror + repairedFromLocal + repairedFromRemote
    }

    internal data class LocalReusePlanItem(
        val index: Int,
        val targetRelPath: String,
        val expectedSha256: String,
        val expectedSize: Int,
    )

    internal data class TwoPhaseReuseResult(
        val reusedIndices: Set<Int>,
        val committedTargetPaths: List<String>,
        val remoteIndices: List<Int>,
    )

    private val repairRunning = AtomicBoolean(false)

    private fun verifyMailboxBlobSha256(
        relPath: String,
        expectedSha: String,
        expectedSize: Int,
        shaCache: HashMap<Pair<String, String>, String?>,
    ): Boolean {
        if (relPath.isBlank() || expectedSha.isBlank() || expectedSize <= 0) return false
        return CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
            if (CrossPkgMailbox.fileLength(pkg, relPath) != expectedSize.toLong()) {
                false
            } else {
                val actual = shaCache.getOrPut(pkg to relPath) { CrossPkgMailbox.sha256Hex(pkg, relPath) }
                actual.equals(expectedSha, ignoreCase = true)
            }
        }
    }

    private fun buildVerifiedLocalBlobIndex(
        prevPacks: List<DownloadedPackRecord>,
        shaCache: HashMap<Pair<String, String>, String?> = HashMap(),
    ): HashMap<Pair<String, Int>, String> {
        val localBlobIndex = HashMap<Pair<String, Int>, String>()
        for (p in prevPacks) {
            for (slot in p.items) {
                val sha = slot.blobSha256.trim().lowercase()
                if (sha.isBlank() || slot.blobSize <= 0 || slot.blobRelPath.isBlank()) continue
                val key = sha to slot.blobSize
                if (!localBlobIndex.containsKey(key) &&
                    verifyMailboxBlobSha256(slot.blobRelPath, sha, slot.blobSize, shaCache)
                ) {
                    localBlobIndex[key] = slot.blobRelPath
                }
            }
        }
        return localBlobIndex
    }

    /**
     * 两阶段安全增量复用执行器（彻底杜绝 A<->B 头盔互换或 k-环置换更新时的就地覆写自毁）：
     * - 阶段 0：只读判定已在位完好项与待跨路径复制项（绝不写任何目标路径）；
     * - 阶段 1：将全部待复用源文件复制到独立 `.stage` 临时路径并实时校验 SHA-256；校验失败自动降级走网络下载；
     * - 阶段 2：确认全部源文件读取完毕后，统一原子提交所有 `.stage` 到目标路径。
     */
    internal fun executeTwoPhaseLocalReuse(
        items: List<LocalReusePlanItem>,
        localBlobIndex: Map<Pair<String, Int>, String>,
        isTargetAlreadyValid: (targetRelPath: String, expectedSha: String, expectedSize: Int) -> Boolean,
        stageCopyAndVerify: (srcRelPath: String, stageRelPath: String, expectedSha: String) -> Boolean,
        commitStage: (stageRelPath: String, targetRelPath: String) -> Boolean,
        cleanupStage: (stageRelPath: String) -> Unit,
    ): TwoPhaseReuseResult {
        val reused = LinkedHashSet<Int>()
        val committedTargets = ArrayList<String>()
        val remote = ArrayList<Int>()

        data class PendingStage(
            val item: LocalReusePlanItem,
            val srcRelPath: String,
            val stageRelPath: String,
        )

        val toStage = ArrayList<PendingStage>()
        for (item in items) {
            val sha = item.expectedSha256.trim().lowercase()
            if (sha.isBlank() || item.expectedSize <= 0) {
                remote.add(item.index)
                continue
            }
            if (isTargetAlreadyValid(item.targetRelPath, sha, item.expectedSize)) {
                reused.add(item.index)
                continue
            }
            val srcRel = localBlobIndex[sha to item.expectedSize]
            if (srcRel != null && srcRel != item.targetRelPath) {
                toStage.add(
                    PendingStage(
                        item = item,
                        srcRelPath = srcRel,
                        stageRelPath = "${item.targetRelPath}.stage",
                    )
                )
            } else {
                remote.add(item.index)
            }
        }

        val readyToCommit = ArrayList<PendingStage>(toStage.size)
        try {
            // 阶段 1：在覆盖任何目标路径之前，先把所有复用源文件流式暂存并校验真实 SHA-256
            for (op in toStage) {
                val sha = op.item.expectedSha256.trim().lowercase()
                if (stageCopyAndVerify(op.srcRelPath, op.stageRelPath, sha)) {
                    readyToCommit.add(op)
                } else {
                    cleanupStage(op.stageRelPath)
                    remote.add(op.item.index)
                }
            }

            // 阶段 2：所有源文件均已安全读出，此时再统一原子提交替换目标路径
            for (op in readyToCommit) {
                if (commitStage(op.stageRelPath, op.item.targetRelPath)) {
                    reused.add(op.item.index)
                    committedTargets.add(op.item.targetRelPath)
                } else {
                    cleanupStage(op.stageRelPath)
                    remote.add(op.item.index)
                }
            }
        } finally {
            for (op in toStage) {
                cleanupStage(op.stageRelPath)
            }
        }

        remote.sort()
        return TwoPhaseReuseResult(
            reusedIndices = reused,
            committedTargetPaths = committedTargets,
            remoteIndices = remote,
        )
    }

    /** 估算下载/同步某涂装包实际尚缺的字节数（跳过本地实盘 SHA-256 已完整持有的密文）。 */
    fun estimateMissingDownloadBytes(
        context: Context,
        items: List<LiveryItemDetail>,
    ): Long {
        if (items.isEmpty()) return 0L
        val prevPacks = LiveryStore.loadDownloads(context)
        val shaCache = HashMap<Pair<String, String>, String?>()
        val localBlobIndex = buildVerifiedLocalBlobIndex(prevPacks, shaCache)
        var missing = 0L
        for (item in items) {
            val sz = item.blobSize.toLong().coerceAtLeast(0L)
            if (sz <= 0L) continue
            val sha = item.blobSha256.trim().lowercase()
            if (sha.isNotBlank() && localBlobIndex.containsKey(sha to item.blobSize)) continue
            val directRel = "liveries/blobs/${item.id}.aliv"
            val directOk = if (sha.isNotBlank()) {
                verifyMailboxBlobSha256(directRel, sha, item.blobSize, shaCache)
            } else {
                CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                    CrossPkgMailbox.fileLength(pkg, directRel) == sz
                }
            }
            if (!directOk) missing += sz
        }
        return missing
    }

    /** 下载整个涂装包或同步更新到本地密文信箱 (.aliv)，经两阶段暂存与实盘 SHA-256 校验安全复用未变更密文。 */
    fun downloadPackToLocalWithOutcome(
        context: Context,
        packId: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<DownloadPackOutcome> {
        val prevPacks = LiveryStore.loadDownloads(context)
        val oldPack = prevPacks.firstOrNull { it.packId == packId }
        val shaCache = HashMap<Pair<String, String>, String?>()
        val localBlobIndex = buildVerifiedLocalBlobIndex(prevPacks, shaCache)
        val heldShas = localBlobIndex.keys.map { it.first }.distinct()
        val manifestBody = JSONObject().apply {
            if (heldShas.isNotEmpty()) {
                put("have_sha256s", JSONArray().apply { heldShas.forEach { put(it) } })
            }
        }

        val manifestRes = jsonPost("/v1/liveries/packs/$packId/download", manifestBody)
        if (manifestRes is Result.Err) return manifestRes
        val root = (manifestRes as Result.Ok).data
        parseQuotaJson(root.optJSONObject("quota"))?.let { LiveryStore.updateQuota(it) }

        val title = root.optString("title", "")
        val category = root.optString("category", "")
        val packKind = root.optString("pack_kind", "")
        val era = if (root.isNull("era")) null else root.optInt("era")
        val year = if (root.isNull("season_year")) null else root.optInt("season_year")
        val coverUrl = root.optString("cover_url", "")
        val bundleVer = root.optLong("bundle_version", 1L)
        val arr = root.optJSONArray("items") ?: JSONArray()
        val total = arr.length()
        if (total == 0) return Result.Err("该涂装包暂无可用文件")

        val resolvedSlots = arrayOfNulls<DownloadedSlotRecord>(total)
        val itemObjs = arrayOfNulls<JSONObject>(total)
        val planItems = ArrayList<LocalReusePlanItem>(total)
        var reusedCount = 0
        var downloadedCount = 0
        var completedProgress = 0
        onProgress(0, total)

        for (i in 0 until total) {
            val o = arr.optJSONObject(i) ?: continue
            itemObjs[i] = o
            val itemId = o.optString("id", "")
            val expectedSha = o.optString("blob_sha256", "").trim().lowercase()
            val expectedSize = o.optInt("blob_size", 0)
            planItems.add(
                LocalReusePlanItem(
                    index = i,
                    targetRelPath = "liveries/blobs/$itemId.aliv",
                    expectedSha256 = expectedSha,
                    expectedSize = expectedSize,
                )
            )
        }

        val reuseRes = executeTwoPhaseLocalReuse(
            items = planItems,
            localBlobIndex = localBlobIndex,
            isTargetAlreadyValid = { targetRelPath, expectedSha, expectedSize ->
                verifyMailboxBlobSha256(targetRelPath, expectedSha, expectedSize, shaCache)
            },
            stageCopyAndVerify = { srcRelPath, stageRelPath, expectedSha ->
                CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                    val actual = CrossPkgMailbox.copyLocalToStageAndSha256(pkg, srcRelPath, stageRelPath)
                    actual.equals(expectedSha, ignoreCase = true)
                }
            },
            commitStage = { stageRelPath, targetRelPath ->
                val okAll = CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                    CrossPkgMailbox.commitStagedFile(pkg, stageRelPath, targetRelPath)
                }
                if (okAll) {
                    tools.alamobile.mod.config.GameMirror.mirrorFromMailbox(
                        context,
                        CrossPkgMailbox.GAME_PACKAGES.first(),
                        targetRelPath,
                    )
                }
                okAll
            },
            cleanupStage = { stageRelPath ->
                for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                    runCatching { CrossPkgMailbox.file(pkg, stageRelPath).delete() }
                }
            },
        )

        for (idx in reuseRes.reusedIndices) {
            val o = itemObjs[idx] ?: continue
            val itemId = o.optString("id", "")
            val expectedSha = o.optString("blob_sha256", "").trim().lowercase()
            val expectedSize = o.optInt("blob_size", 0)
            resolvedSlots[idx] = DownloadedSlotRecord(
                itemId = itemId,
                packId = packId,
                packTitle = title,
                era = o.optInt("era", 0),
                teamId = o.optInt("team_id", 0),
                teamName = o.optString("team_name", ""),
                slotType = o.optString("slot_type", ""),
                carOrDriverId = o.optInt("car_or_driver_id", 0),
                paintMetallic = o.optInt("paint_metallic", 0),
                finishMatte = o.optInt("finish_matte", 0),
                canonicalName = o.optString("canonical_name", ""),
                blobRelPath = "liveries/blobs/$itemId.aliv",
                blobSha256 = expectedSha,
                blobSize = expectedSize,
                itemVersion = o.optLong("item_version", 1L),
                authorUsername = o.optString("author_username", ""),
                previewUrl = o.optString("preview_url", ""),
                driverId = if (o.isNull("driver_id")) "" else o.optString("driver_id", ""),
                driverName = if (o.isNull("driver_name")) "" else o.optString("driver_name", ""),
                category = category,
                seasonYear = year,
                displayTeamId = if (o.isNull("display_team_id")) "" else o.optString("display_team_id", ""),
                displayTeamName = if (o.isNull("display_team_name")) "" else o.optString("display_team_name", ""),
            )
            reusedCount++
            completedProgress++
            onProgress(completedProgress, total)
        }

        val pendingRemote = reuseRes.remoteIndices.mapNotNull { idx ->
            itemObjs[idx]?.let { idx to it }
        }

        if (pendingRemote.isNotEmpty()) {
            val workers = minOf(MAX_PARALLEL_BLOB_DOWNLOADS, pendingRemote.size)
            val pool = Executors.newFixedThreadPool(workers)
            val ecs = ExecutorCompletionService<Triple<Int, DownloadedSlotRecord?, String?>>(pool)
            val futures = ArrayList<Future<Triple<Int, DownloadedSlotRecord?, String?>>>(pendingRemote.size)
            try {
                for ((slotIdx, o) in pendingRemote) {
                    futures.add(
                        ecs.submit(
                            Callable {
                                val itemId = o.optString("id", "")
                                val itemVer = o.optLong("item_version", 1L)
                                val blobUrl = o.optString("blob_url", "").ifBlank { "/v1/liveries/blobs/$itemId/$itemVer" }
                                val cdnUrl = if (o.isNull("cdn_url")) "" else o.optString("cdn_url", "")
                                val expectedSha = o.optString("blob_sha256", "").trim().lowercase()
                                val teamName = o.optString("team_name", "")

                                val rawBlob = if (cdnUrl.isNotBlank()) {
                                    downloadBlobWithFallback(cdnUrl, blobUrl)
                                } else {
                                    downloadBlobDirectWithProxyFallback(blobUrl)
                                } ?: return@Callable Triple(slotIdx, null, "下载涂装文件失败（$teamName）")
                                if (expectedSha.isNotBlank()) {
                                    val actual = LiveryStore.sha256Hex(rawBlob)
                                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                                        return@Callable Triple(slotIdx, null, "涂装文件完整性校验失败（SHA-256 不匹配）")
                                    }
                                }
                                val relPath = LiveryStore.writeProductionBlob(itemId, rawBlob)
                                    ?: return@Callable Triple(slotIdx, null, "写入本地密文信箱失败，请确认「所有文件访问」权限已开启")
                                val rec = DownloadedSlotRecord(
                                    itemId = itemId,
                                    packId = packId,
                                    packTitle = title,
                                    era = o.optInt("era", 0),
                                    teamId = o.optInt("team_id", 0),
                                    teamName = teamName,
                                    slotType = o.optString("slot_type", ""),
                                    carOrDriverId = o.optInt("car_or_driver_id", 0),
                                    paintMetallic = o.optInt("paint_metallic", 0),
                                    finishMatte = o.optInt("finish_matte", 0),
                                    canonicalName = o.optString("canonical_name", ""),
                                    blobRelPath = relPath,
                                    blobSha256 = expectedSha,
                                    blobSize = rawBlob.size,
                                    itemVersion = itemVer,
                                    authorUsername = o.optString("author_username", ""),
                                    previewUrl = o.optString("preview_url", ""),
                                    driverId = if (o.isNull("driver_id")) "" else o.optString("driver_id", ""),
                                    driverName = if (o.isNull("driver_name")) "" else o.optString("driver_name", ""),
                                    category = category,
                                    seasonYear = year,
                                    displayTeamId = if (o.isNull("display_team_id")) "" else o.optString("display_team_id", ""),
                                    displayTeamName = if (o.isNull("display_team_name")) "" else o.optString("display_team_name", ""),
                                )
                                Triple(slotIdx, rec, null)
                            }
                        )
                    )
                }

                repeat(pendingRemote.size) {
                    val (slotIdx, rec, errMsg) = ecs.take().get()
                    if (errMsg != null || rec == null) {
                        futures.forEach { it.cancel(true) }
                        return Result.Err(errMsg ?: "下载涂装文件失败")
                    }
                    resolvedSlots[slotIdx] = rec
                    downloadedCount++
                    completedProgress++
                    onProgress(completedProgress, total)
                }
            } finally {
                pool.shutdownNow()
            }
        }
        val downloadedItems = resolvedSlots.filterNotNull()

        val rec = DownloadedPackRecord(
            packId = packId,
            title = title,
            category = category,
            packKind = packKind,
            era = era,
            seasonYear = year,
            coverUrl = coverUrl,
            downloadedVersion = bundleVer,
            remoteVersion = bundleVer,
            remoteUpdateNote = "",
            downloadedAtMs = System.currentTimeMillis(),
            items = downloadedItems,
        )
        LiveryStore.upsertDownloadedPack(context, rec)

        // 清理旧版本中有变动/被删减而不再引用的 .aliv 文件
        val keepRels = downloadedItems.map { it.blobRelPath }.toSet()
        oldPack?.items?.forEach { oldItem ->
            if (oldItem.blobRelPath !in keepRels) {
                LiveryStore.deleteUnusedBlobIfUnreferenced(context, oldItem.blobRelPath)
            }
        }
        invalidatePackDetail(packId)
        Logger.i(
            TAG,
            "downloadPack($packId v$bundleVer): total=$total reused=$reusedCount stagedCommit=${reuseRes.committedTargetPaths.size} downloaded=$downloadedCount",
        )
        return Result.Ok(DownloadPackOutcome(record = rec, downloadedCount = downloadedCount, reusedCount = reusedCount))
    }

    /**
     * 零月度配额自愈：巡检本地已下载 .aliv 密文的实盘长度与 SHA-256，对因旧版头盔互换增量复用覆写
     * 导致的损坏槽位按「GameMirror 完好副本 → 本地完好副本 → 免配额直连 GET /v1/liveries/blobs/:id/:ver」
     * 三级自动恢复，不调用 /download、不扣减下载流量、不虚增下载次数。
     */
    fun repairCorruptedBlobs(context: Context): RepairCorruptedOutcome {
        if (!tools.alamobile.mod.config.GameMirror.isModuleProcess(context) || !AllFilesPermission.isGranted()) {
            return RepairCorruptedOutcome(0, 0, 0, 0, 0)
        }
        if (!repairRunning.compareAndSet(false, true)) {
            return RepairCorruptedOutcome(0, 0, 0, 0, 0)
        }
        try {
            LiveryStore.bindAppContext(context)
            val corrupted = LiveryStore.findCorruptedDownloadedSlots(context)
            if (corrupted.isEmpty()) {
                return RepairCorruptedOutcome(0, 0, 0, 0, 0)
            }

            Logger.w(TAG, "repairCorruptedBlobs: detected ${corrupted.size} corrupted blob slot(s), starting zero-quota repair")
            val prevPacks = LiveryStore.loadDownloads(context)
            val localBlobIndex = buildVerifiedLocalBlobIndex(prevPacks)
            val repairedRels = LinkedHashSet<String>()
            val detailCache = HashMap<String, PackDetailResponse?>()
            var fromMirror = 0
            var fromLocal = 0
            var fromRemote = 0
            var failed = 0

            for (entry in corrupted) {
                val slot = entry.slot
                val expectedSha = slot.blobSha256.trim().lowercase()
                val expectedSize = slot.blobSize
                val relPath = slot.blobRelPath

                // 1. 尝试从 GameMirror 完好副本 0 流量恢复
                val mirrorFile = tools.alamobile.mod.config.GameMirror.mirrorFile(context, relPath)
                if (mirrorFile.isFile &&
                    mirrorFile.length() == expectedSize.toLong() &&
                    LiveryStore.sha256Hex(mirrorFile).equals(expectedSha, ignoreCase = true)
                ) {
                    val ok = CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                        CrossPkgMailbox.copyFromFile(pkg, relPath, mirrorFile)
                    }
                    if (ok) {
                        repairedRels.add(relPath)
                        fromMirror++
                        continue
                    }
                }

                // 2. 尝试从本地其他完好槽位 0 流量安全复制恢复
                val srcRel = localBlobIndex[expectedSha to expectedSize]
                if (srcRel != null && srcRel != relPath) {
                    val stageRel = "$relPath.repair_stage"
                    val stagedOk = try {
                        CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                            CrossPkgMailbox.copyLocalToStageAndSha256(pkg, srcRel, stageRel)
                                .equals(expectedSha, ignoreCase = true)
                        } && CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                            CrossPkgMailbox.commitStagedFile(pkg, stageRel, relPath)
                        }
                    } finally {
                        for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                            runCatching { CrossPkgMailbox.file(pkg, stageRel).delete() }
                        }
                    }
                    if (stagedOk) {
                        tools.alamobile.mod.config.GameMirror.mirrorFromMailbox(
                            context,
                            CrossPkgMailbox.GAME_PACKAGES.first(),
                            relPath,
                        )
                        repairedRels.add(relPath)
                        fromLocal++
                        continue
                    }
                }

                // 3. 免月度配额单槽直拉：GET /v1/liveries/blobs/:item_id/:version（不走 /download，不扣下载流量）
                if (token() == null || slot.itemId.isBlank()) {
                    failed++
                    continue
                }
                val ver = slot.itemVersion.coerceAtLeast(1L)
                val rawBlob = downloadBlobDirectWithProxyFallback("/v1/liveries/blobs/${slot.itemId}/$ver")
                if (rawBlob == null || rawBlob.isEmpty()) {
                    failed++
                    continue
                }
                val actualSha = LiveryStore.sha256Hex(rawBlob)
                if (actualSha.equals(expectedSha, ignoreCase = true)) {
                    val written = LiveryStore.writeProductionBlob(slot.itemId, rawBlob)
                    if (written != null) {
                        repairedRels.add(written)
                        fromRemote++
                    } else {
                        failed++
                    }
                } else {
                    // 服务端该槽位可能已发布更新：免配额拉取套装详情核对最新 SHA-256 后再落盘同步
                    val detail = detailCache.getOrPut(entry.packId) {
                        val r = fetchPackDetail(entry.packId, forceRefresh = true, context = context)
                        (r as? Result.Ok)?.data
                    }
                    val remoteItem = detail?.items?.firstOrNull { it.id == slot.itemId }
                    if (remoteItem != null &&
                        remoteItem.blobSha256.trim().equals(actualSha, ignoreCase = true)
                    ) {
                        val written = LiveryStore.writeProductionBlob(slot.itemId, rawBlob)
                        if (written != null) {
                            LiveryStore.applyRepairedRemoteSlot(
                                context = context,
                                packId = entry.packId,
                                remoteItem = remoteItem,
                                blobRelPath = written,
                                actualSha = actualSha,
                                actualSize = rawBlob.size,
                            )
                            repairedRels.add(written)
                            fromRemote++
                        } else {
                            failed++
                        }
                    } else {
                        Logger.w(
                            TAG,
                            "repairCorruptedBlobs: sha mismatch for ${slot.itemId} (expected=${expectedSha.take(12)}, got=${actualSha.take(12)})",
                        )
                        failed++
                    }
                }
            }

            if (repairedRels.isNotEmpty()) {
                LiveryStore.notifyBlobRepairedOnDisk(context, repairedRels)
            }
            if (failed == 0) {
                LiveryStore.markBlobIntegrityVerified(context)
            }
            val outcome = RepairCorruptedOutcome(
                inspectedCorrupted = corrupted.size,
                repairedFromMirror = fromMirror,
                repairedFromLocal = fromLocal,
                repairedFromRemote = fromRemote,
                failed = failed,
            )
            Logger.i(
                TAG,
                "repairCorruptedBlobs done: corrupted=${outcome.inspectedCorrupted} repaired=${outcome.repairedTotal} " +
                    "(mirror=$fromMirror local=$fromLocal remoteFree=$fromRemote) failed=$failed",
            )
            return outcome
        } catch (e: Throwable) {
            Logger.w(TAG, "repairCorruptedBlobs failed: ${e.message}")
            return RepairCorruptedOutcome(0, 0, 0, 0, 1)
        } finally {
            repairRunning.set(false)
        }
    }

    fun downloadPackToLocal(
        context: Context,
        packId: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<DownloadedPackRecord> = when (val r = downloadPackToLocalWithOutcome(context, packId, onProgress)) {
        is Result.Err -> r
        is Result.Ok -> Result.Ok(r.data.record)
    }

    fun checkDownloadedUpdates(context: Context): Result<Unit> {
        val local = LiveryStore.loadDownloads(context)
        if (local.isEmpty()) return Result.Ok(Unit)
        val ids = JSONArray().apply { local.forEach { put(it.packId) } }
        return when (val r = jsonPost("/v1/liveries/downloads/check-updates", JSONObject().put("pack_ids", ids), retryOnIoError = true)) {
            is Result.Err -> r
            is Result.Ok -> {
                val arr = r.data.optJSONArray("packs") ?: JSONArray()
                val map = HashMap<String, RemotePackUpdateInfo>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val note = if (o.isNull("update_note")) "" else o.optString("update_note", "")
                    map[o.optString("pack_id", "")] = RemotePackUpdateInfo(
                        bundleVersion = o.optLong("bundle_version", 1L),
                        title = o.optString("title", ""),
                        updateNote = note,
                    )
                }
                LiveryStore.updateRemoteVersions(context, map)
                Result.Ok(Unit)
            }
        }
    }

    // ── 上传 / 匹配现实唯一套装 / 我的提交 ──

    fun acquireEditLock(
        sessionId: String,
        category: String,
        targetPackId: String? = null,
        submissionId: String? = null,
        era: Int? = null,
        seasonYear: Int? = null,
        gpId: Int? = null,
        title: String = "",
        forNewUpload: Boolean = targetPackId.isNullOrBlank(),
    ): Result<EditLockAcquireResult> {
        val body = JSONObject().apply {
            put("session_id", sessionId)
            put("category", category)
            if (!targetPackId.isNullOrBlank()) put("target_pack_id", targetPackId)
            if (!submissionId.isNullOrBlank()) put("submission_id", submissionId)
            if (era != null) put("era", era)
            if (seasonYear != null) put("season_year", seasonYear)
            if (gpId != null) put("gp_id", gpId)
            if (title.isNotBlank()) put("title", title)
            put("for_new_upload", forNewUpload)
        }
        return when (val r = jsonPost("/v1/liveries/locks/acquire", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(
                EditLockAcquireResult(
                    locked = r.data.optBoolean("locked", false),
                    lockKey = r.data.optString("lock_key", ""),
                    expiresAtMs = r.data.optLong("expires_at_ms", 0L),
                )
            )
        }
    }

    fun releaseEditLock(sessionId: String): Result<Unit> {
        if (sessionId.isBlank()) return Result.Ok(Unit)
        return when (val r = jsonPost("/v1/liveries/locks/release", JSONObject().put("session_id", sessionId))) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun releaseEditLockAsync(sessionId: String) {
        if (sessionId.isBlank()) return
        prefetchExecutor.execute {
            runCatching { releaseEditLock(sessionId) }
        }
    }

    fun matchRealPack(
        category: String,
        year: Int,
        era: Int,
        gpId: Int?,
        sessionId: String? = null,
    ): Result<MatchRealResponse> {
        val ub = "${baseUrl()}/v1/liveries/match-real".toHttpUrlOrNull()?.newBuilder()
            ?: return Result.Err("服务器地址无效")
        ub.addQueryParameter("category", category)
        ub.addQueryParameter("year", year.toString())
        ub.addQueryParameter("era", era.toString())
        if (gpId != null) ub.addQueryParameter("gp_id", gpId.toString())
        if (!sessionId.isNullOrBlank()) ub.addQueryParameter("session_id", sessionId)

        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val req = Request.Builder().url(ub.build()).header("Authorization", "Bearer $tok").get().build()
            ResilientHttp.api.execute(req, retryOnIoError = true).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return Result.Err(jsonErr(resp.code, raw), resp.code)
                val o = JSONObject(raw)
                val arr = o.optJSONArray("occupied_slots") ?: JSONArray()
                val slots = LinkedHashMap<String, OccupiedSlotInfo>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val key = s.optString("slot_key", "")
                    if (key.isNotBlank()) {
                        slots[key] = OccupiedSlotInfo(
                            slotKey = key,
                            era = s.optInt("era", 0),
                            teamId = s.optInt("team_id", 0),
                            slotType = s.optString("slot_type", ""),
                            paintMetallic = s.optInt("paint_metallic", 0),
                            finishMatte = s.optInt("finish_matte", 0),
                            previewUrl = s.optString("preview_url", ""),
                            itemVersion = s.optLong("item_version", 1L),
                            authorUsername = s.optString("author_username", ""),
                        )
                    }
                }
                Result.Ok(
                    MatchRealResponse(
                        exists = o.optBoolean("exists", false),
                        oppositeEraExists = o.optBoolean("opposite_era_exists", false),
                        existingPackId = if (o.isNull("existing_pack_id")) null else o.optString("existing_pack_id", ""),
                        title = o.optString("title", ""),
                        expectedTitle = o.optString("expected_title", ""),
                        bundleVersion = o.optLong("bundle_version", 1L),
                        occupiedSlots = slots,
                        isLocked = o.optBoolean("is_locked", false),
                        lockMessage = if (o.isNull("lock_message")) "" else o.optString("lock_message", ""),
                    )
                )
            }
        } catch (e: Throwable) {
            Result.Err("网络错误: ${e.message}")
        }
    }

    data class DraftCreateResult(val submissionId: String, val actionType: String, val targetPackId: String?, val title: String)

    fun createOrUpdateDraft(
        submissionId: String?,
        actionType: String,
        targetPackId: String?,
        category: String,
        packKind: String,
        era: Int?,
        seasonYear: Int?,
        gpId: Int?,
        title: String,
        description: String,
        descriptionProvided: Boolean = false,
        reviewNote: String = "",
        requireUpdateNote: Boolean = false,
        isOriginal: Boolean = false,
        deletedSlotKeys: List<String> = emptyList(),
        flagOverrides: List<SlotFlagOverridePayload> = emptyList(),
        sessionId: String? = null,
    ): Result<DraftCreateResult> {
        val body = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
            if (!submissionId.isNullOrBlank()) put("submission_id", submissionId)
            put("action_type", actionType)
            if (!targetPackId.isNullOrBlank()) put("target_pack_id", targetPackId)
            put("category", category)
            put("pack_kind", packKind)
            if (era != null) put("era", era)
            if (seasonYear != null) put("season_year", seasonYear)
            if (gpId != null) put("gp_id", gpId)
            put("title", title)
            put("description", description)
            put("description_provided", descriptionProvided)
            put("review_note", reviewNote)
            put("require_update_note", requireUpdateNote)
            put("is_original", isOriginal)
            if (deletedSlotKeys.isNotEmpty()) {
                put("deleted_slot_keys", JSONArray().apply { deletedSlotKeys.forEach { put(it) } })
            }
            if (flagOverrides.isNotEmpty()) {
                put(
                    "slot_flag_overrides",
                    JSONArray().apply {
                        flagOverrides.forEach { fo ->
                            put(
                                JSONObject().apply {
                                    put("slot_key", fo.slotKey)
                                    put("paint_metallic", fo.paintMetallic)
                                    put("finish_matte", fo.finishMatte)
                                    if (fo.displayTeamId.isNotBlank()) put("display_team_id", fo.displayTeamId)
                                    if (fo.displayTeamName.isNotBlank()) put("display_team_name", fo.displayTeamName)
                                    if (fo.driverId.isNotBlank()) put("driver_id", fo.driverId)
                                    if (fo.driverName.isNotBlank()) put("driver_name", fo.driverName)
                                }
                            )
                        }
                    },
                )
            }
        }
        return when (val r = jsonPost("/v1/liveries/submissions", body)) {
            is Result.Err -> r
            is Result.Ok -> {
                val sid = r.data.optString("submission_id", "")
                val act = r.data.optString("action_type", actionType)
                val tpid = if (r.data.isNull("target_pack_id")) null else r.data.optString("target_pack_id", "")
                val metaTitle = r.data.optJSONObject("meta")?.optString("title", title) ?: title
                Result.Ok(DraftCreateResult(sid, act, tpid, metaTitle))
            }
        }
    }

    fun uploadDraftSlotPng(
        submissionId: String,
        era: Int,
        teamId: Int,
        slotType: String,
        paintMetallic: Int,
        finishMatte: Int,
        pngBytes: ByteArray,
        displayTeamId: String = "",
        driverId: String = "",
    ): Result<String> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        val isJpeg = LiveryPngProcessor.isJpegBytes(pngBytes)
        val ext = if (isJpeg) "jpg" else "png"
        val mime = if (isJpeg) "image/jpeg" else "image/png"
        return try {
            val mpBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("era", era.toString())
                .addFormDataPart("team_id", teamId.toString())
                .addFormDataPart("slot_type", slotType)
                .addFormDataPart("paint_metallic", paintMetallic.toString())
                .addFormDataPart("finish_matte", finishMatte.toString())
            if (displayTeamId.isNotBlank()) mpBuilder.addFormDataPart("display_team_id", displayTeamId)
            if (driverId.isNotBlank()) mpBuilder.addFormDataPart("driver_id", driverId)
            val mp = mpBuilder
                .addFormDataPart(
                    "file",
                    "${era}_${teamId}_$slotType.$ext",
                    pngBytes.toRequestBody(mime.toMediaType()),
                )
                .build()
            val req = Request.Builder()
                .url("${baseUrl()}/v1/liveries/submissions/$submissionId/files")
                .header("Authorization", "Bearer $tok")
                .post(mp)
                .build()
            ResilientHttp.transfer.execute(req, retryOnIoError = false).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) Result.Err(jsonErr(resp.code, raw), resp.code)
                else Result.Ok(JSONObject(raw).optString("preview_url", ""))
            }
        } catch (e: Throwable) {
            Result.Err("上传失败: ${e.message}")
        }
    }

    fun updateDraftSlotFlags(
        submissionId: String,
        slotKey: String,
        paintMetallic: Int? = null,
        finishMatte: Int? = null,
        displayTeamId: String? = null,
        driverId: String? = null,
    ): Result<Unit> =
        jsonPatch(
            "/v1/liveries/submissions/$submissionId/files/$slotKey",
            JSONObject().apply {
                if (paintMetallic != null) put("paint_metallic", paintMetallic)
                if (finishMatte != null) put("finish_matte", finishMatte)
                if (displayTeamId != null) put("display_team_id", displayTeamId)
                if (driverId != null) put("driver_id", driverId)
            },
        )

    fun deleteDraftSlot(submissionId: String, slotKey: String): Result<Unit> =
        jsonDelete("/v1/liveries/submissions/$submissionId/files/$slotKey")

    fun swapDraftSlots(
        submissionId: String,
        era: Int,
        teamId: Int,
        slotA: String,
        slotB: String,
    ): Result<SwapDraftSlotsResult> {
        val body = JSONObject().apply {
            put("era", era)
            put("team_id", teamId)
            put("slot_a", slotA)
            put("slot_b", slotB)
        }
        return when (val r = jsonPost("/v1/liveries/submissions/$submissionId/files/swap", body)) {
            is Result.Err -> r
            is Result.Ok -> {
                val data = r.data
                val slotAObj = if (data.isNull("slot_a")) null else data.optJSONObject("slot_a")
                val slotBObj = if (data.isNull("slot_b")) null else data.optJSONObject("slot_b")
                Result.Ok(
                    SwapDraftSlotsResult(
                        slotA = slotAObj?.let { parseSlotPreview(it) },
                        slotB = slotBObj?.let { parseSlotPreview(it) },
                        deletedSlotKeys = parseStringList(data.optJSONArray("deleted_slot_keys")),
                        flagOverrides = parseFlagOverrides(data.optJSONArray("flag_overrides")),
                    )
                )
            }
        }
    }

    fun submitDraft(submissionId: String, sessionId: String? = null): Result<Unit> {
        val body = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        return when (val r = jsonPost("/v1/liveries/submissions/$submissionId/submit", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun reopenSubmission(submissionId: String, sessionId: String? = null): Result<Unit> {
        val body = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        return when (val r = jsonPost("/v1/liveries/submissions/$submissionId/reopen", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun uploadProofImage(
        submissionId: String,
        bytes: ByteArray,
        mimeType: String,
        fileName: String,
    ): Result<SubmissionProofImage> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    fileName,
                    bytes.toRequestBody(mimeType.toMediaType()),
                )
                .build()
            val req = Request.Builder()
                .url("${baseUrl()}/v1/liveries/submissions/$submissionId/proofs")
                .header("Authorization", "Bearer $tok")
                .post(mp)
                .build()
            ResilientHttp.transfer.execute(req, retryOnIoError = false).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Result.Err(jsonErr(resp.code, raw), resp.code)
                } else {
                    val o = JSONObject(raw)
                    Result.Ok(
                        SubmissionProofImage(
                            id = o.optString("id", ""),
                            thumbUrl = o.optString("thumb_url", ""),
                            fullUrl = o.optString("full_url", ""),
                            width = o.optInt("width", 0),
                            height = o.optInt("height", 0),
                        )
                    )
                }
            }
        } catch (e: Throwable) {
            Result.Err("上传证明截图失败: ${e.message}")
        }
    }

    fun deleteProofImage(submissionId: String, proofId: String): Result<Unit> =
        jsonDelete("/v1/liveries/submissions/$submissionId/proofs/$proofId")

    fun deleteSubmission(submissionId: String): Result<Unit> =
        jsonDelete("/v1/liveries/submissions/$submissionId")

    fun beginDraftEdit(submissionId: String, sessionId: String? = null): Result<Unit> {
        val body = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        return when (val r = jsonPost("/v1/liveries/submissions/$submissionId/begin-edit", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun commitDraftEdit(submissionId: String, sessionId: String? = null): Result<Unit> {
        val body = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        return when (val r = jsonPost("/v1/liveries/submissions/$submissionId/commit-edit", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun revertDraftEdit(submissionId: String, sessionId: String? = null): Result<Unit> {
        val body = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        return when (val r = jsonPost("/v1/liveries/submissions/$submissionId/revert-edit", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun discardDraft(submissionId: String): Result<Unit> =
        jsonDelete("/v1/liveries/submissions/$submissionId?discard=1")

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            if (arr.isNull(idx)) null else arr.optString(idx, "").takeIf { it.isNotBlank() }
        }
    }

    fun fetchMySubmissions(): Result<List<MySubmissionInfo>> {
        return when (val r = jsonGet("/v1/liveries/my/submissions")) {
            is Result.Err -> r
            is Result.Ok -> {
                val arr = r.data.optJSONArray("items") ?: JSONArray()
                val out = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val meta = o.optJSONObject("meta") ?: JSONObject()
                    val updatedAtStr = o.optString("updated_at", "")
                    val createdAtStr = if (o.isNull("created_at")) {
                        updatedAtStr
                    } else {
                        o.optString("created_at", "").ifBlank { updatedAtStr }
                    }
                    val delArr = meta.optJSONArray("deleted_slot_keys")
                    val deletedKeys = if (delArr != null) {
                        (0 until delArr.length()).mapNotNull { j -> delArr.optString(j, "").takeIf { it.isNotBlank() } }
                    } else {
                        emptyList()
                    }
                    val flagOverrides = parseFlagOverrides(meta.optJSONArray("slot_flag_overrides"))
                    MySubmissionInfo(
                        id = o.optString("id", ""),
                        actionType = o.optString("action_type", ""),
                        targetPackId = if (o.isNull("target_pack_id")) null else o.optString("target_pack_id", ""),
                        status = o.optString("status", ""),
                        category = meta.optString("category", ""),
                        packKind = meta.optString("pack_kind", ""),
                        isOriginal = if (o.has("is_original")) o.optBoolean("is_original", false) else meta.optBoolean("is_original", false),
                        isLatestVersion = o.optBoolean("is_latest_version", false),
                        era = if (meta.isNull("era")) null else meta.optInt("era"),
                        seasonYear = if (meta.isNull("season_year")) null else meta.optInt("season_year"),
                        gpId = if (meta.isNull("gp_id")) null else meta.optInt("gp_id"),
                        gpName = if (meta.isNull("gp_name")) "" else meta.optString("gp_name", ""),
                        title = meta.optString("title", ""),
                        description = if (meta.isNull("description")) "" else meta.optString("description", ""),
                        reviewNote = if (meta.isNull("review_note")) "" else meta.optString("review_note", ""),
                        deletedSlotKeys = deletedKeys,
                        flagOverrides = flagOverrides,
                        requireUpdateNote = meta.optBoolean("require_update_note", false),
                        skipProofRequirement = o.optBoolean("skip_proof_requirement", false),
                        itemCount = o.optInt("item_count", 0),
                        slots = parseSlotPreviews(o.optJSONArray("slots")),
                        previewUrls = parseStringList(o.optJSONArray("preview_urls")),
                        proofs = parseProofImages(o.optJSONArray("proofs")),
                        reviewReason = if (o.isNull("review_reason")) "" else o.optString("review_reason", ""),
                        penaltyKind = o.optString("penalty_kind", "none"),
                        penaltyDays = o.optInt("penalty_days", 0),
                        updatedAt = updatedAtStr,
                        reviewedAt = if (o.isNull("reviewed_at")) null else o.optString("reviewed_at", ""),
                        createdAt = createdAtStr,
                    )
                }
                Result.Ok(out)
            }
        }
    }

    // ── 指定审核员接口 ──

    fun invalidateModQueueCache() {
        synchronized(modQueueLock) {
            cachedModQueueETag = ""
            cachedModQueueList = null
        }
    }

    data class PagedList<T>(val total: Long, val items: List<T>)

    private fun parseModSubmissionJson(o: JSONObject): ModSubmissionInfo {
        val meta = o.optJSONObject("meta") ?: JSONObject()
        return ModSubmissionInfo(
            id = o.optString("id", ""),
            submitterUsername = o.optString("submitter_username", ""),
            submitterViolations = parseStringList(o.optJSONArray("submitter_violations")),
            actionType = o.optString("action_type", ""),
            targetPackId = if (o.isNull("target_pack_id")) null else o.optString("target_pack_id", ""),
            status = o.optString("status", ""),
            category = meta.optString("category", ""),
            packKind = meta.optString("pack_kind", ""),
            isOriginal = if (o.has("is_original")) o.optBoolean("is_original", false) else meta.optBoolean("is_original", false),
            era = if (meta.isNull("era")) null else meta.optInt("era"),
            seasonYear = if (meta.isNull("season_year")) null else meta.optInt("season_year"),
            gpName = if (meta.isNull("gp_name")) "" else meta.optString("gp_name", ""),
            title = meta.optString("title", ""),
            oldTitle = if (o.isNull("old_title")) "" else o.optString("old_title", ""),
            titleChanged = o.optBoolean("title_changed", false),
            description = if (meta.isNull("description")) "" else meta.optString("description", ""),
            oldDescription = if (o.isNull("old_description")) "" else o.optString("old_description", ""),
            descriptionChanged = if (o.has("description_changed") && !o.isNull("description_changed")) {
                o.optBoolean("description_changed", false)
            } else {
                null
            },
            reviewNote = if (meta.isNull("review_note")) "" else meta.optString("review_note", ""),
            itemCount = o.optInt("item_count", 0),
            slots = parseSlotPreviews(o.optJSONArray("slots")),
            deletedSlots = parseDeletedSlots(o.optJSONArray("deleted_slots")),
            proofs = parseProofImages(o.optJSONArray("proofs")),
            claimedUsername = if (o.isNull("claimed_username")) "" else o.optString("claimed_username", ""),
            claimedByMe = o.optBoolean("claimed_by_me", false),
            claimExpiresAt = if (o.isNull("claim_expires_at")) null else o.optString("claim_expires_at", ""),
            reviewedUsername = if (o.isNull("reviewed_username")) "" else o.optString("reviewed_username", ""),
            reviewReason = if (o.isNull("review_reason")) "" else o.optString("review_reason", ""),
            penaltyKind = if (o.isNull("penalty_kind")) "none" else o.optString("penalty_kind", "none"),
            penaltyDays = o.optInt("penalty_days", 0),
            reviewedAt = if (o.isNull("reviewed_at")) null else o.optString("reviewed_at", "").takeIf { it.isNotBlank() },
            isHistory = o.optBoolean("is_history", false),
            createdAt = o.optString("created_at", ""),
        )
    }

    private fun parseModQueueList(arr: JSONArray): List<ModSubmissionInfo> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            parseModSubmissionJson(o)
        }

    fun fetchModSubmissionHistory(offset: Int = 0, limit: Int = 30): Result<PagedList<ModSubmissionInfo>> {
        return when (val r = jsonGet("/v1/liveries/mod/submissions?scope=history&limit=$limit&offset=$offset")) {
            is Result.Err -> r
            is Result.Ok -> {
                val arr = r.data.optJSONArray("items") ?: JSONArray()
                val total = r.data.optLong("total", arr.length().toLong())
                Result.Ok(PagedList(total = total, items = parseModQueueList(arr)))
            }
        }
    }

    fun fetchModSubmissionDetail(subId: String): Result<ModSubmissionInfo> {
        return when (val r = jsonGet("/v1/liveries/mod/submissions/$subId")) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(parseModSubmissionJson(r.data))
        }
    }

    fun fetchModQueue(forceRefresh: Boolean = false): Result<List<ModSubmissionInfo>> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        val (prevETag, prevList) = synchronized(modQueueLock) { cachedModQueueETag to cachedModQueueList }
        return try {
            val reqB = Request.Builder()
                .url("${baseUrl()}/v1/liveries/mod/submissions")
                .header("Authorization", "Bearer $tok")
            if (!forceRefresh && prevETag.isNotBlank() && prevList != null) {
                reqB.header("If-None-Match", prevETag)
            }
            ResilientHttp.api.execute(reqB.get().build(), retryOnIoError = true).use { resp ->
                if (resp.code == 304 && prevList != null) {
                    return Result.Ok(prevList)
                }
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return Result.Err(jsonErr(resp.code, raw), resp.code)
                val arr = JSONObject(raw).optJSONArray("items") ?: JSONArray()
                val list = parseModQueueList(arr)
                val newETag = resp.header("ETag").orEmpty()
                synchronized(modQueueLock) {
                    cachedModQueueETag = newETag
                    cachedModQueueList = list
                }
                Result.Ok(list)
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "fetchModQueue failed: ${e.message}")
            Result.Err("网络错误: ${e.message}")
        }
    }

    fun claimSubmission(subId: String): Result<Unit> =
        when (val r = jsonPost("/v1/liveries/mod/submissions/$subId/claim", JSONObject())) {
            is Result.Err -> r
            is Result.Ok -> {
                invalidateModQueueCache()
                Result.Ok(Unit)
            }
        }

    fun unclaimSubmission(subId: String): Result<Unit> =
        when (val r = jsonPost("/v1/liveries/mod/submissions/$subId/unclaim", JSONObject())) {
            is Result.Err -> r
            is Result.Ok -> {
                invalidateModQueueCache()
                Result.Ok(Unit)
            }
        }

    fun downloadTrialToSandbox(subId: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): Result<String> {
        LiveryStore.beginTrialDownload()
        try {
            val mRes = jsonGet("/v1/liveries/mod/submissions/$subId/trial-manifest")
            if (mRes is Result.Err) return mRes
            val root = (mRes as Result.Ok).data
            val title = root.optString("title", "")
            val expiresAtMs = if (root.isNull("claim_expires_at_ms")) 0L else root.optLong("claim_expires_at_ms", 0L)
            val arr = root.optJSONArray("items") ?: JSONArray()
            val total = arr.length()
            if (total == 0) return Result.Err("该审核单没有可试用文件")

            val resolvedEntries = arrayOfNulls<LiveryStore.TrialSlotEntry>(total)
            val pendingRemote = ArrayList<Triple<Int, JSONObject, String>>()
            val shaCache = HashMap<Pair<String, String>, String?>()
            val appCtx = LiveryStore.boundAppContextOrNull()
            val localBlobIndex = if (appCtx != null) {
                buildVerifiedLocalBlobIndex(LiveryStore.loadDownloads(appCtx), shaCache)
            } else {
                HashMap()
            }
            var completedProgress = 0
            var reusedTrial = 0
            var reusedLocal = 0
            onProgress(0, total)

            for (i in 0 until total) {
                val o = arr.optJSONObject(i) ?: continue
                val slotKey = o.optString("slot_key", "")
                val expectedSha = (if (o.isNull("blob_sha256")) "" else o.optString("blob_sha256", "")).trim().lowercase()
                val expectedSize = o.optInt("blob_size", 0)
                val relPath = if (expectedSha.isNotBlank() && expectedSize > 0) {
                    LiveryStore.trialBlobRelPathBySha(expectedSha)
                } else {
                    "liveries/trial_blobs/${subId}_${slotKey.replace(':', '_')}.aliv"
                }

                val alreadyInTrial = if (expectedSha.isNotBlank() && expectedSize > 0) {
                    verifyMailboxBlobSha256(relPath, expectedSha, expectedSize, shaCache)
                } else {
                    expectedSize > 0 && LiveryStore.hasValidTrialBlob(relPath, expectedSize)
                }

                var reused = alreadyInTrial
                if (alreadyInTrial) {
                    reusedTrial++
                } else if (expectedSha.isNotBlank() && expectedSize > 0) {
                    val srcRel = localBlobIndex[expectedSha to expectedSize]
                    if (srcRel != null) {
                        val stageRel = "$relPath.trial_stage"
                        val stagedOk = try {
                            CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                                val actual = CrossPkgMailbox.copyLocalToStageAndSha256(pkg, srcRel, stageRel)
                                actual.equals(expectedSha, ignoreCase = true)
                            }
                        } catch (_: Throwable) {
                            false
                        }
                        if (stagedOk) {
                            val committed = CrossPkgMailbox.GAME_PACKAGES.all { pkg ->
                                CrossPkgMailbox.commitStagedFile(pkg, stageRel, relPath)
                            }
                            if (committed) {
                                if (appCtx != null) {
                                    tools.alamobile.mod.config.GameMirror.mirrorFromMailbox(
                                        appCtx,
                                        CrossPkgMailbox.GAME_PACKAGES.first(),
                                        relPath,
                                    )
                                }
                                reused = true
                                reusedLocal++
                            }
                        }
                        if (!reused) {
                            for (pkg in CrossPkgMailbox.GAME_PACKAGES) {
                                runCatching { CrossPkgMailbox.file(pkg, stageRel).delete() }
                            }
                        }
                    }
                }

                if (reused) {
                    resolvedEntries[i] = LiveryStore.TrialSlotEntry(
                        slotKey = slotKey,
                        era = o.optInt("era", 0),
                        teamId = o.optInt("team_id", 0),
                        slotType = o.optString("slot_type", ""),
                        carOrDriverId = o.optInt("car_or_driver_id", 0),
                        paintMetallic = o.optInt("paint_metallic", 0),
                        finishMatte = o.optInt("finish_matte", 0),
                        blobRelPath = relPath,
                    )
                    completedProgress++
                    onProgress(completedProgress, total)
                } else {
                    pendingRemote.add(Triple(i, o, relPath))
                }
            }

            if (pendingRemote.isNotEmpty()) {
                val workers = minOf(MAX_PARALLEL_BLOB_DOWNLOADS, pendingRemote.size)
                val pool = Executors.newFixedThreadPool(workers)
                val ecs = ExecutorCompletionService<Triple<Int, LiveryStore.TrialSlotEntry?, String?>>(pool)
                val futures = ArrayList<Future<Triple<Int, LiveryStore.TrialSlotEntry?, String?>>>(pendingRemote.size)
                try {
                    for ((slotIdx, o, relPath) in pendingRemote) {
                        futures.add(
                            ecs.submit(
                                Callable {
                                    val slotKey = o.optString("slot_key", "")
                                    val cdnUrl = if (o.isNull("cdn_url")) "" else o.optString("cdn_url", "").trim()
                                    val blobUrl = o.optString("trial_blob_url", "")
                                    val expectedSize = o.optInt("blob_size", 0)
                                    var bytes = if (cdnUrl.isNotBlank()) {
                                        downloadBlobWithFallback(cdnUrl, blobUrl)
                                    } else {
                                        downloadBinary(blobUrl, withAuth = true)
                                    }
                                    if (bytes != null && expectedSize > 0 && bytes.size != expectedSize) {
                                        Logger.w(
                                            TAG,
                                            "Trial blob size mismatch ($slotKey: got=${bytes.size} expected=$expectedSize), retrying via proxy",
                                        )
                                        val fallbackUrl = if (cdnUrl.isNotBlank()) appendProxyBypassQuery(blobUrl) else blobUrl
                                        bytes = downloadBinary(fallbackUrl, withAuth = true)
                                            ?.takeIf { it.size == expectedSize }
                                    }
                                    if (bytes == null) {
                                        return@Callable Triple(slotIdx, null, "下载试用密文失败 ($slotKey)")
                                    }
                                    LiveryStore.writeTrialBlobAtRel(relPath, bytes)
                                        ?: return@Callable Triple(slotIdx, null, "写入临时试用槽失败，请检查「所有文件访问」权限")
                                    val entry = LiveryStore.TrialSlotEntry(
                                        slotKey = slotKey,
                                        era = o.optInt("era", 0),
                                        teamId = o.optInt("team_id", 0),
                                        slotType = o.optString("slot_type", ""),
                                        carOrDriverId = o.optInt("car_or_driver_id", 0),
                                        paintMetallic = o.optInt("paint_metallic", 0),
                                        finishMatte = o.optInt("finish_matte", 0),
                                        blobRelPath = relPath,
                                    )
                                    Triple(slotIdx, entry, null)
                                }
                            )
                        )
                    }

                    repeat(pendingRemote.size) {
                        val (slotIdx, entry, errMsg) = ecs.take().get()
                        if (errMsg != null || entry == null) {
                            futures.forEach { it.cancel(true) }
                            return Result.Err(errMsg ?: "下载试用密文失败")
                        }
                        resolvedEntries[slotIdx] = entry
                        completedProgress++
                        onProgress(completedProgress, total)
                    }
                } finally {
                    pool.shutdownNow()
                }
            }
            val entries = resolvedEntries.filterNotNull()
            if (!LiveryStore.installTrialOverride(subId, title, entries, expiresAtMs = expiresAtMs)) {
                return Result.Err("激活临时试用清单失败")
            }
            Logger.i(
                TAG,
                "Trial sandbox ready sub=$subId total=$total reusedTrial=$reusedTrial reusedLocal=$reusedLocal downloaded=${pendingRemote.size}",
            )
            return Result.Ok(title)
        } finally {
            LiveryStore.endTrialDownload()
        }
    }

    fun decideSubmission(
        subId: String,
        decision: String,
        reason: String,
        penaltyKind: String = "none",
        penaltyDays: Int = 0,
        forceMerge: Boolean = false,
    ): Result<Unit> {
        val body = JSONObject().apply {
            put("decision", decision)
            put("reason", reason)
            put("penalty_kind", penaltyKind)
            put("penalty_days", penaltyDays)
            put("force_merge", forceMerge)
        }
        return when (val r = jsonPost("/v1/liveries/mod/submissions/$subId/decide", body)) {
            is Result.Err -> r
            is Result.Ok -> {
                val activeTrial = LiveryStore.readActiveTrialSummary()
                if (activeTrial != null && activeTrial.first == subId) {
                    LiveryStore.clearTrialOverride()
                }
                invalidateModQueueCache()
                val pid = if (r.data.isNull("pack_id")) "" else r.data.optString("pack_id", "")
                if (pid.isNotBlank()) invalidatePackDetail(pid)
                invalidateMarketCache()
                Result.Ok(Unit)
            }
        }
    }

    fun modFeedbackAuthor(packId: String, content: String): Result<String> {
        val body = JSONObject().put("content", content.trim())
        return when (val r = jsonPost("/v1/liveries/mod/packs/$packId/feedback-author", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(r.data.optString("id", ""))
        }
    }

    fun authorWithdrawPack(packId: String, saveToDraft: Boolean): Result<String?> {
        val body = JSONObject().put("save_to_draft", saveToDraft)
        return when (val r = jsonPost("/v1/liveries/packs/$packId/withdraw", body)) {
            is Result.Err -> r
            is Result.Ok -> {
                invalidatePackDetail(packId)
                invalidateMarketCache()
                val draftId = if (r.data.isNull("draft_submission_id")) null
                else r.data.optString("draft_submission_id", "").takeIf { it.isNotBlank() }
                Result.Ok(draftId)
            }
        }
    }

    fun modPackRuling(
        packId: String,
        action: String,
        saveToDraft: Boolean = false,
        reason: String = "",
        penaltyKind: String = "cooldown",
        penaltyDays: Int = 3,
    ): Result<String?> {
        val body = JSONObject().apply {
            put("action", action)
            put("save_to_draft", saveToDraft)
            put("reason", reason.trim())
            if (action == "punish") {
                put("penalty_kind", penaltyKind)
                put("penalty_days", penaltyDays)
            }
        }
        return when (val r = jsonPost("/v1/liveries/mod/packs/$packId/ruling", body)) {
            is Result.Err -> r
            is Result.Ok -> {
                invalidatePackDetail(packId)
                invalidateMarketCache()
                val draftId = if (r.data.isNull("draft_submission_id")) null
                else r.data.optString("draft_submission_id", "").takeIf { it.isNotBlank() }
                Result.Ok(draftId)
            }
        }
    }

    fun submitPackFeedback(packId: String, content: String): Result<String> {
        val body = JSONObject().put("content", content.trim())
        return when (val r = jsonPost("/v1/liveries/packs/$packId/feedback", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(r.data.optString("id", ""))
        }
    }

    private fun parseMyFeedbackItems(arr: JSONArray): List<MyFeedbackInfo> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            MyFeedbackInfo(
                id = o.optString("id", ""),
                packId = if (o.isNull("pack_id")) null else o.optString("pack_id", "").takeIf { it.isNotBlank() },
                packTitle = o.optString("pack_title", ""),
                source = if (o.isNull("source")) "user" else o.optString("source", "user"),
                packIsOriginal = o.optBoolean("pack_is_original", false),
                feedbackType = if (o.isNull("feedback_type")) "pack_issue" else o.optString("feedback_type", "pack_issue").ifBlank { "pack_issue" },
                proofs = parseProofImages(o.optJSONArray("proofs")),
                sponsorAmountCents = o.optInt("sponsor_amount_cents", 0),
                grantedBonusBytes = o.optLong("granted_bonus_bytes", 0L),
                content = o.optString("content", ""),
                status = o.optString("status", "pending"),
                handleNote = if (o.isNull("handle_note")) "" else o.optString("handle_note", ""),
                handledUsername = if (o.isNull("handled_username")) "" else o.optString("handled_username", ""),
                authorReply = if (o.isNull("author_reply")) "" else o.optString("author_reply", ""),
                authorHandledAt = if (o.isNull("author_handled_at")) "" else o.optString("author_handled_at", ""),
                penaltyKind = o.optString("penalty_kind", "none"),
                penaltyDays = o.optInt("penalty_days", 0),
                createdAt = o.optString("created_at", ""),
                updatedAt = o.optString("updated_at", ""),
                handledAt = if (o.isNull("handled_at")) null else o.optString("handled_at", ""),
            )
        }

    fun fetchMyFeedbacks(): Result<MyFeedbacksPayload> {
        return when (val r = jsonGet("/v1/liveries/my/feedbacks")) {
            is Result.Err -> r
            is Result.Ok -> {
                val sentArr = r.data.optJSONArray("sent_items") ?: r.data.optJSONArray("items") ?: JSONArray()
                val recvArr = r.data.optJSONArray("received_items") ?: JSONArray()
                Result.Ok(
                    MyFeedbacksPayload(
                        feedbackBanStatus = r.data.optString("feedback_ban_status", "active"),
                        feedbackBanMessage = if (r.data.isNull("feedback_ban_message")) "" else r.data.optString("feedback_ban_message", ""),
                        sentItems = parseMyFeedbackItems(sentArr),
                        receivedItems = parseMyFeedbackItems(recvArr),
                    )
                )
            }
        }
    }

    fun handleAuthorFeedback(feedbackId: String, status: String, authorReply: String): Result<Unit> {
        val body = JSONObject().apply {
            put("status", status)
            put("author_reply", authorReply.trim())
        }
        return when (val r = jsonPost("/v1/liveries/author/feedbacks/$feedbackId/handle", body)) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }
    }

    fun submitSponsorProof(
        imageBytes: ByteArray,
        mimeType: String = "image/jpeg",
        fileName: String = "sponsor_proof.jpg",
        note: String = "",
    ): Result<String> {
        val tok = token() ?: return Result.Err("请先登录围场账号", 401)
        return try {
            val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    fileName,
                    imageBytes.toRequestBody(mimeType.toMediaType()),
                )
                .addFormDataPart("note", note.trim())
                .build()
            val req = Request.Builder()
                .url("${baseUrl()}/v1/liveries/sponsor-proofs")
                .header("Authorization", "Bearer $tok")
                .post(mp)
                .build()
            ResilientHttp.transfer.execute(req, retryOnIoError = false).use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    parseHttpError(resp.code, raw)
                } else {
                    Result.Ok(JSONObject(raw).optString("id", ""))
                }
            }
        } catch (e: Throwable) {
            Result.Err("提交赞助证明失败: ${e.message}")
        }
    }

    fun claimModFeedback(feedbackId: String): Result<Unit> =
        when (val r = jsonPost("/v1/liveries/mod/feedbacks/$feedbackId/claim", JSONObject())) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }

    fun unclaimModFeedback(feedbackId: String): Result<Unit> =
        when (val r = jsonPost("/v1/liveries/mod/feedbacks/$feedbackId/unclaim", JSONObject())) {
            is Result.Err -> r
            is Result.Ok -> Result.Ok(Unit)
        }

    private fun parseModFeedbackList(arr: JSONArray): List<ModFeedbackInfo> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            ModFeedbackInfo(
                id = o.optString("id", ""),
                packId = if (o.isNull("pack_id")) null else o.optString("pack_id", "").takeIf { it.isNotBlank() },
                packTitle = o.optString("pack_title", ""),
                packIsOriginal = o.optBoolean("pack_is_original", false),
                feedbackType = if (o.isNull("feedback_type")) "pack_issue" else o.optString("feedback_type", "pack_issue").ifBlank { "pack_issue" },
                proofs = parseProofImages(o.optJSONArray("proofs")),
                sponsorAmountCents = o.optInt("sponsor_amount_cents", 0),
                grantedBonusBytes = o.optLong("granted_bonus_bytes", 0L),
                claimedByMe = o.optBoolean("claimed_by_me", false),
                claimedUsername = if (o.isNull("claimed_username")) "" else o.optString("claimed_username", ""),
                claimExpiresAt = if (o.isNull("claim_expires_at")) null else o.optString("claim_expires_at", "").takeIf { it.isNotBlank() },
                reporterId = o.optString("reporter_id", ""),
                reporterUsername = o.optString("reporter_username", ""),
                reporterViolations = parseStringList(o.optJSONArray("reporter_violations")),
                content = o.optString("content", ""),
                status = o.optString("status", "pending"),
                handleNote = if (o.isNull("handle_note")) "" else o.optString("handle_note", ""),
                handledUsername = if (o.isNull("handled_username")) "" else o.optString("handled_username", ""),
                penaltyKind = o.optString("penalty_kind", "none"),
                penaltyDays = o.optInt("penalty_days", 0),
                createdAt = o.optString("created_at", ""),
                updatedAt = o.optString("updated_at", ""),
                handledAt = if (o.isNull("handled_at")) null else o.optString("handled_at", ""),
            )
        }

    fun fetchModFeedbacks(status: String = "pending"): Result<List<ModFeedbackInfo>> {
        return when (val r = jsonGet("/v1/liveries/mod/feedbacks?status=$status")) {
            is Result.Err -> r
            is Result.Ok -> {
                val arr = r.data.optJSONArray("items") ?: JSONArray()
                Result.Ok(parseModFeedbackList(arr))
            }
        }
    }

    fun fetchModFeedbacksHistory(offset: Int = 0, limit: Int = 30): Result<PagedList<ModFeedbackInfo>> {
        return when (val r = jsonGet("/v1/liveries/mod/feedbacks?status=history&limit=$limit&offset=$offset")) {
            is Result.Err -> r
            is Result.Ok -> {
                val arr = r.data.optJSONArray("items") ?: JSONArray()
                val total = r.data.optLong("total", arr.length().toLong())
                Result.Ok(PagedList(total = total, items = parseModFeedbackList(arr)))
            }
        }
    }

    fun handleModFeedback(
        feedbackId: String,
        status: String,
        handleNote: String,
        penaltyKind: String = "none",
        penaltyDays: Int = 0,
        deletePack: Boolean? = null,
        sponsorAmountCents: Int? = null,
    ): Result<Unit> {
        val body = JSONObject().apply {
            put("status", status)
            put("handle_note", handleNote)
            put("penalty_kind", penaltyKind)
            put("penalty_days", penaltyDays)
            if (deletePack != null) {
                put("delete_pack", deletePack)
            }
            if (sponsorAmountCents != null) {
                put("sponsor_amount_cents", sponsorAmountCents)
            }
        }
        return when (val r = jsonPost("/v1/liveries/mod/feedbacks/$feedbackId/handle", body)) {
            is Result.Err -> r
            is Result.Ok -> {
                if (status == "author_punished" && deletePack == true) {
                    invalidateMarketCache()
                }
                Result.Ok(Unit)
            }
        }
    }

    private fun parseFlagOverrides(arr: JSONArray?): List<SlotFlagOverridePayload> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { j ->
            val fo = arr.optJSONObject(j) ?: return@mapNotNull null
            val sk = fo.optString("slot_key", "")
            if (sk.isBlank()) null else SlotFlagOverridePayload(
                slotKey = sk,
                paintMetallic = fo.optInt("paint_metallic", 0),
                finishMatte = fo.optInt("finish_matte", 0),
                displayTeamId = if (fo.isNull("display_team_id")) "" else fo.optString("display_team_id", ""),
                displayTeamName = if (fo.isNull("display_team_name")) "" else fo.optString("display_team_name", ""),
                driverId = if (fo.isNull("driver_id")) "" else fo.optString("driver_id", ""),
                driverName = if (fo.isNull("driver_name")) "" else fo.optString("driver_name", ""),
            )
        }
    }

    private fun parseSlotPreview(o: JSONObject): SubmissionSlotPreview = SubmissionSlotPreview(
        slotKey = o.optString("slot_key", ""),
        era = o.optInt("era", 0),
        teamId = o.optInt("team_id", 0),
        teamName = o.optString("team_name", ""),
        slotType = o.optString("slot_type", ""),
        slotLabel = o.optString("slot_label", ""),
        paintMetallic = o.optInt("paint_metallic", 0),
        finishMatte = o.optInt("finish_matte", 0),
        displayTeamId = if (o.isNull("display_team_id")) "" else o.optString("display_team_id", ""),
        displayTeamName = if (o.isNull("display_team_name")) "" else o.optString("display_team_name", ""),
        oldDisplayTeamName = if (o.isNull("old_display_team_name")) "" else o.optString("old_display_team_name", ""),
        displayTeamChanged = o.optBoolean("display_team_changed", false),
        driverId = if (o.isNull("driver_id")) "" else o.optString("driver_id", ""),
        driverName = if (o.isNull("driver_name")) "" else o.optString("driver_name", ""),
        oldDriverName = if (o.isNull("old_driver_name")) "" else o.optString("old_driver_name", ""),
        driverChanged = o.optBoolean("driver_changed", false),
        width = o.optInt("width", 0),
        height = o.optInt("height", 0),
        previewUrl = if (o.isNull("preview_url")) "" else o.optString("preview_url", ""),
        changeStatus = if (o.isNull("change_status")) "" else o.optString("change_status", ""),
        authorUsername = if (o.isNull("author_username")) "" else o.optString("author_username", ""),
        oldPreviewUrl = if (o.isNull("old_preview_url")) "" else o.optString("old_preview_url", ""),
        oldPaintMetallic = o.optInt("old_paint_metallic", 0),
        oldFinishMatte = o.optInt("old_finish_matte", 0),
    )

    private fun parseSlotPreviews(arr: JSONArray?): List<SubmissionSlotPreview> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            parseSlotPreview(o)
        }
    }

    private fun parseDeletedSlots(arr: JSONArray?): List<ModDeletedSlotInfo> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            ModDeletedSlotInfo(
                slotKey = o.optString("slot_key", ""),
                era = o.optInt("era", 0),
                eraName = o.optString("era_name", ""),
                teamId = o.optInt("team_id", 0),
                teamName = o.optString("team_name", ""),
                slotType = o.optString("slot_type", ""),
                slotLabel = o.optString("slot_label", ""),
                authorUsername = if (o.isNull("author_username")) "" else o.optString("author_username", ""),
                previewUrl = if (o.isNull("preview_url")) "" else o.optString("preview_url", ""),
                paintMetallic = o.optInt("paint_metallic", 0),
                finishMatte = o.optInt("finish_matte", 0),
                displayTeamId = if (o.isNull("display_team_id")) "" else o.optString("display_team_id", ""),
                displayTeamName = if (o.isNull("display_team_name")) "" else o.optString("display_team_name", ""),
                driverId = if (o.isNull("driver_id")) "" else o.optString("driver_id", ""),
                driverName = if (o.isNull("driver_name")) "" else o.optString("driver_name", ""),
            )
        }
    }

    private fun parseProofImages(arr: JSONArray?): List<SubmissionProofImage> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "")
            if (id.isBlank()) return@mapNotNull null
            SubmissionProofImage(
                id = id,
                thumbUrl = o.optString("thumb_url", ""),
                fullUrl = o.optString("full_url", ""),
                width = o.optInt("width", 0),
                height = o.optInt("height", 0),
            )
        }
    }
}
