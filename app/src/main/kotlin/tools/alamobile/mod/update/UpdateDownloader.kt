package tools.alamobile.mod.update

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Request
import tools.alamobile.mod.net.ResilientHttp
import tools.alamobile.mod.util.Logger
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * APK 下载进度回调。
 */
interface DownloadCallback {
    /** 正在并发测速选择最快下载源。 */
    fun onProbing() {}

    /**
     * 下载进度更新。
     *
     * @param downloadedBytes 已下载字节数
     * @param totalBytes 总字节数（-1 表示未知大小）
     * @param progress 进度百分比 0-100
     */
    fun onProgress(downloadedBytes: Long, totalBytes: Long, progress: Int)

    /** 下载成功，返回 APK 文件。 */
    fun onSuccess(file: File)

    /** 下载失败。 */
    fun onError(message: String)
}

/**
 * 下载更新 APK（多源并发真字节测速 + 魔数验真 + 低速/断流自动切次优源）。
 *
 * 2026-12-27 重构根因：
 * - 旧实现把 GitHub 直连排在首位且串行硬试：国内直连 `objects.githubusercontent.com`
 *   往往不断连不超时，而是限速在 10~50 KB/s 龟速下完，永远不会切到加速镜像；
 * - 旧镜像列表中的 `ghproxy.net`、`ghproxy.com` 已失效/停服；
 * - 仅测 HEAD/TTFB 不可靠（实测 `gh-proxy.org` 返回 206 且 TTFB 0.44s 后 0B 卡死，
 *   部分镜像返回 403/200 HTML 拦截页）。
 *
 * 当前策略：
 * 1. **并发 256KB Range 真字节测速**：向全部候选源并发拉取前 256KB，校验 `200`/`206`
 *    与 ZIP/APK 魔数 `PK\x03\x04`，计算有效吞吐（含建连与 TTFB）；一旦收到快源
 *    （>= 300 KB/s）或 3 个有效源，仅额外等待 500ms 收齐同梯队后立即收口并取消慢源 Call。
 * 2. **按测速排名下载 + 低速自动切源**：从最快源开下，写入 `.part` 临时文件并校验
 *    魔数与 `Content-Length`；若仍有次优源可用且持续 5 秒均速 < 30 KB/s，主动取消并切源。
 * 3. **网络客户端统一走 [ResilientHttp]**（`updateProbe` / `updateDownload`），不裸建客户端。
 */
object UpdateDownloader {

    private const val TAG = "UpdateDownload"
    private const val USER_AGENT = "AlaMobileTool"

    /** 单源测速拉取字节上限（256 KB）。 */
    internal const val PROBE_RANGE_BYTES = 256 * 1024

    /** 认为有效测速的最小字节数（小文件读到 EOF 也放行）。 */
    internal const val MIN_VALID_PROBE_BYTES = 16 * 1024

    /** 测速总超时上限（毫秒）。 */
    internal const val PROBE_TOTAL_TIMEOUT_MS = 4_500L

    /** 命中快源或收齐足够有效源后的额外收集宽限期（毫秒）。 */
    internal const val PROBE_GRACE_AFTER_FAST_MS = 500L

    /** 触发提前收口的高速门槛（300 KB/s）。 */
    internal const val FAST_SOURCE_THRESHOLD_BPS = 300L * 1024L

    /** 触发提前收口的有效源数量门槛。 */
    internal const val FAST_ENOUGH_VALID_COUNT = 3

    /** 正式下载建连预热期（毫秒），预热期内不触发低速切源。 */
    internal const val SLOW_WARMUP_MS = 2_000L

    /** 低速切源采样间隔（毫秒）。 */
    internal const val SLOW_SAMPLE_WINDOW_MS = 1_000L

    /** 低速切源速度阈值（30 KB/s）。 */
    internal const val LOW_SPEED_THRESHOLD_BPS = 30L * 1024L

    /** 连续低速多久触发切源（5 秒）。 */
    internal const val LOW_SPEED_DURATION_MS = 5_000L

    internal data class DownloadSourceSpec(
        val label: String,
        val prefix: String,
    )

    internal data class DownloadCandidate(
        val label: String,
        val url: String,
    )

    internal data class ProbeResult(
        val candidate: DownloadCandidate,
        val valid: Boolean,
        val speedBps: Long,
        val bytesRead: Long,
        val elapsedMs: Long,
        val reason: String,
    )

    /**
     * 候选下载源（2026-12-27 实测均返回真实 `206` + `PK\x03\x04`）。
     * 仅作为并发测速的候选池与全部测速超时时的保底顺序，实际下载顺序由当次实测吞吐决定。
     */
    internal val DOWNLOAD_SOURCES = listOf(
        DownloadSourceSpec(label = "edgeone.gh-proxy.com", prefix = "https://edgeone.gh-proxy.com/"),
        DownloadSourceSpec(label = "gh-proxy.com", prefix = "https://gh-proxy.com/"),
        DownloadSourceSpec(label = "cdn.gh-proxy.com", prefix = "https://cdn.gh-proxy.com/"),
        DownloadSourceSpec(label = "hk.gh-proxy.com", prefix = "https://hk.gh-proxy.com/"),
        DownloadSourceSpec(label = "fastgit.cc", prefix = "https://fastgit.cc/"),
        DownloadSourceSpec(label = "tvv.tw", prefix = "https://tvv.tw/"),
        DownloadSourceSpec(label = "github.ednovas.xyz", prefix = "https://github.ednovas.xyz/"),
        DownloadSourceSpec(label = "github.com", prefix = ""),
    )

    /** 低速切源专用异常，用于日志区分断流与限速切换。 */
    private class SlowSourceException(message: String) : IOException(message)

    /**
     * 下载 APK：先并发测速选出最快可用源，再按速度由高到低依次下载，断流或持续低速自动切源。
     *
     * @param context 用于获取下载目录
     * @param downloadUrl GitHub Release asset 的 browser_download_url
     * @param fileName 保存的文件名
     * @param callback 进度回调
     */
    suspend fun download(
        context: Context,
        downloadUrl: String,
        fileName: String,
        callback: DownloadCallback
    ) = withContext(Dispatchers.IO) {
        val dir = UpdatePreferences.getDownloadDirectory(context)
        val outputFile = File(dir, fileName)
        val partFile = File(dir, "$fileName.part")

        val candidates = buildCandidateSources(downloadUrl)
        val ranked = if (candidates.size > 1) {
            withContext(Dispatchers.Main) {
                callback.onProbing()
            }
            val probeResults = probeCandidates(candidates)
            rankCandidates(candidates, probeResults)
        } else {
            candidates
        }

        logInfo("download order: ${ranked.joinToString(" -> ") { it.label }}")

        var lastError: String? = null
        for ((index, candidate) in ranked.withIndex()) {
            val hasFallback = index < ranked.lastIndex
            try {
                if (partFile.exists()) partFile.delete()
                downloadFromCandidate(
                    candidate = candidate,
                    partFile = partFile,
                    outputFile = outputFile,
                    allowSlowSwitch = hasFallback,
                    callback = callback,
                )
                return@withContext
            } catch (e: Exception) {
                lastError = e.message ?: "下载失败"
                logWarn("source ${candidate.label} failed (${e.javaClass.simpleName}: $lastError)" +
                    if (hasFallback) ", switching to next source" else ", no fallback left")
                if (partFile.exists()) partFile.delete()
            }
        }

        withContext(Dispatchers.Main) {
            callback.onError(lastError ?: "下载失败")
        }
    }

    /** 根据目标 URL 展开候选下载源；非 `https://github.com/` 直链不强拼代理前缀。 */
    internal fun buildCandidateSources(downloadUrl: String): List<DownloadCandidate> {
        val trimmed = downloadUrl.trim()
        if (!trimmed.startsWith("https://github.com/", ignoreCase = true)) {
            val host = trimmed.substringAfter("://", trimmed).substringBefore('/')
            return listOf(DownloadCandidate(label = host.ifBlank { "direct" }, url = trimmed))
        }
        return DOWNLOAD_SOURCES.map { spec ->
            DownloadCandidate(
                label = spec.label,
                url = if (spec.prefix.isEmpty()) trimmed else "${spec.prefix}$trimmed",
            )
        }
    }

    /** 校验前 4 字节是否为 ZIP/APK 本地文件头魔数 `PK\x03\x04`。 */
    internal fun isZipApkMagic(header: ByteArray, length: Int = header.size): Boolean {
        if (length < 4) return false
        return header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    /**
     * 按测速结果重排候选源：有效源按实测吞吐降序排最前，其余源保留原顺序兜底。
     */
    internal fun rankCandidates(
        candidates: List<DownloadCandidate>,
        probeResults: List<ProbeResult>,
    ): List<DownloadCandidate> {
        val byUrl = probeResults.associateBy { it.candidate.url }
        val valid = probeResults
            .filter { it.valid && it.speedBps > 0L }
            .sortedWith(
                compareByDescending<ProbeResult> { it.speedBps }
                    .thenBy { it.elapsedMs }
            )
            .map { it.candidate }
        val validUrls = valid.mapTo(HashSet()) { it.url }
        val fallback = candidates.filter { it.url !in validUrls }
        // 若全部无效，仍保留候选列表尝试下载（按默认顺序）
        if (valid.isEmpty() && byUrl.isNotEmpty()) {
            return candidates
        }
        return valid + fallback
    }

    /**
     * 滑动窗口低速检测器（纯逻辑，便于单元测试）：
     * 跳过建连预热期后，按 1s 窗口采样实时速率；连续低速达到阈值即建议切换次优源。
     */
    internal class LowSpeedMonitor(
        private val startMs: Long,
        private val warmupMs: Long = SLOW_WARMUP_MS,
        private val sampleWindowMs: Long = SLOW_SAMPLE_WINDOW_MS,
        private val thresholdBps: Long = LOW_SPEED_THRESHOLD_BPS,
        private val maxLowDurationMs: Long = LOW_SPEED_DURATION_MS,
    ) {
        private var windowStartMs: Long = startMs
        private var windowStartBytes: Long = 0L
        private var consecutiveLowMs: Long = 0L

        /** 返回 true 表示持续低速已超阈值，应切源。 */
        fun onSample(nowMs: Long, totalDownloadedBytes: Long): Boolean {
            if (nowMs - startMs < warmupMs) {
                windowStartMs = nowMs
                windowStartBytes = totalDownloadedBytes
                consecutiveLowMs = 0L
                return false
            }
            val dt = nowMs - windowStartMs
            if (dt < sampleWindowMs) return false
            val deltaBytes = (totalDownloadedBytes - windowStartBytes).coerceAtLeast(0L)
            val speedBps = deltaBytes * 1000L / dt.coerceAtLeast(1L)
            windowStartMs = nowMs
            windowStartBytes = totalDownloadedBytes
            if (speedBps < thresholdBps) {
                consecutiveLowMs += dt
            } else {
                consecutiveLowMs = 0L
            }
            return consecutiveLowMs >= maxLowDurationMs
        }
    }

    /**
     * 并发探测全部候选下载源：命中高速源或凑齐 3 个有效源后短宽限收口，立即取消慢源 Call。
     */
    private suspend fun probeCandidates(
        candidates: List<DownloadCandidate>,
    ): List<ProbeResult> {
        val probeScope = CoroutineScope(Dispatchers.IO)
        val results = Channel<ProbeResult>(candidates.size)
        val activeCalls = CopyOnWriteArrayList<Call>()
        val probeStartMs = monotonicMs()

        candidates.forEach { candidate ->
            probeScope.launch {
                val res = probeSingleCandidate(candidate, activeCalls)
                results.trySend(res)
            }
        }

        val collected = mutableListOf<ProbeResult>()
        try {
            var graceDeadlineMs = probeStartMs + PROBE_TOTAL_TIMEOUT_MS
            var fastGraceArmed = false
            var validCount = 0

            while (collected.size < candidates.size) {
                val remaining = graceDeadlineMs - monotonicMs()
                if (remaining <= 0L) break
                val item = withTimeoutOrNull(remaining) { results.receive() } ?: break
                collected.add(item)
                if (item.valid) {
                    validCount++
                    if (!fastGraceArmed &&
                        (item.speedBps >= FAST_SOURCE_THRESHOLD_BPS || validCount >= FAST_ENOUGH_VALID_COUNT)
                    ) {
                        fastGraceArmed = true
                        graceDeadlineMs = minOf(
                            graceDeadlineMs,
                            monotonicMs() + PROBE_GRACE_AFTER_FAST_MS
                        )
                    }
                }
            }
        } finally {
            // 立即掐断仍在跑的慢源 socket，避免后台继续偷跑流量
            for (call in activeCalls) {
                try {
                    call.cancel()
                } catch (_: Throwable) {
                }
            }
            probeScope.cancel()
            results.close()
        }

        val totalMs = monotonicMs() - probeStartMs
        val summary = collected
            .sortedByDescending { if (it.valid) it.speedBps else -1L }
            .joinToString(", ") { r ->
                if (r.valid) "${r.candidate.label}=${formatSpeed(r.speedBps)}(${r.elapsedMs}ms)"
                else "${r.candidate.label}=FAIL(${r.reason})"
            }
        logInfo("probe done in ${totalMs}ms (${collected.size}/${candidates.size}): $summary")
        return collected
    }

    private fun probeSingleCandidate(
        candidate: DownloadCandidate,
        activeCalls: CopyOnWriteArrayList<Call>,
    ): ProbeResult {
        val t0 = monotonicMs()
        val request = Request.Builder()
            .url(candidate.url)
            .header("Range", "bytes=0-${PROBE_RANGE_BYTES - 1}")
            .header("User-Agent", USER_AGENT)
            .build()
        val call = ResilientHttp.updateProbe.client().newCall(request)
        activeCalls.add(call)
        return try {
            call.execute().use { response ->
                val code = response.code
                if (code != 200 && code != 206) {
                    return ProbeResult(
                        candidate = candidate,
                        valid = false,
                        speedBps = 0L,
                        bytesRead = 0L,
                        elapsedMs = monotonicMs() - t0,
                        reason = "HTTP $code",
                    )
                }
                val body = response.body ?: return ProbeResult(
                    candidate = candidate,
                    valid = false,
                    speedBps = 0L,
                    bytesRead = 0L,
                    elapsedMs = monotonicMs() - t0,
                    reason = "empty_body",
                )
                val header = ByteArray(4)
                var headerFilled = 0
                var totalRead = 0L
                var hitEof = false
                val buf = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    while (totalRead < PROBE_RANGE_BYTES) {
                        val toRead = minOf(buf.size.toLong(), PROBE_RANGE_BYTES - totalRead).toInt()
                        val n = input.read(buf, 0, toRead)
                        if (n == -1) {
                            hitEof = true
                            break
                        }
                        if (headerFilled < 4) {
                            val copy = minOf(4 - headerFilled, n)
                            System.arraycopy(buf, 0, header, headerFilled, copy)
                            headerFilled += copy
                            if (headerFilled == 4 && !isZipApkMagic(header)) {
                                call.cancel()
                                return ProbeResult(
                                    candidate = candidate,
                                    valid = false,
                                    speedBps = 0L,
                                    bytesRead = totalRead + n,
                                    elapsedMs = monotonicMs() - t0,
                                    reason = "bad_magic",
                                )
                            }
                        }
                        totalRead += n
                    }
                }
                // 部分代理忽略 Range 返回 200 全量流，读满探测字节后主动 cancel 防止继续拉流
                if (!hitEof && code == 200) {
                    call.cancel()
                }
                val elapsedMs = (monotonicMs() - t0).coerceAtLeast(1L)
                val magicOk = isZipApkMagic(header, headerFilled)
                val enoughBytes = totalRead >= MIN_VALID_PROBE_BYTES || (hitEof && totalRead >= 4)
                if (!magicOk) {
                    ProbeResult(candidate, false, 0L, totalRead, elapsedMs, "bad_magic")
                } else if (!enoughBytes) {
                    ProbeResult(candidate, false, 0L, totalRead, elapsedMs, "short_${totalRead}B")
                } else {
                    val speedBps = totalRead * 1000L / elapsedMs
                    ProbeResult(candidate, true, speedBps, totalRead, elapsedMs, "ok")
                }
            }
        } catch (e: Exception) {
            val elapsedMs = (monotonicMs() - t0).coerceAtLeast(1L)
            ProbeResult(
                candidate = candidate,
                valid = false,
                speedBps = 0L,
                bytesRead = 0L,
                elapsedMs = elapsedMs,
                reason = e.javaClass.simpleName.ifBlank { "error" },
            )
        } finally {
            activeCalls.remove(call)
        }
    }

    private suspend fun downloadFromCandidate(
        candidate: DownloadCandidate,
        partFile: File,
        outputFile: File,
        allowSlowSwitch: Boolean,
        callback: DownloadCallback,
    ) {
        val t0 = monotonicMs()
        val request = Request.Builder()
            .url(candidate.url)
            .header("User-Agent", USER_AGENT)
            .build()
        val call = ResilientHttp.updateDownload.client().newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("响应体为空")
                val totalBytes = body.contentLength()
                val slowMonitor = if (allowSlowSwitch) LowSpeedMonitor(startMs = t0) else null

                val header = ByteArray(4)
                var headerFilled = 0
                var downloadedBytes = 0L
                var lastReportedProgress = 0
                var lastReportedKb = 0L

                // 测速结束并连上下载源后立即刷新为下载态 0%，避免在首个 1% 前停留在“正在测速...”
                withContext(Dispatchers.Main) {
                    callback.onProgress(0L, totalBytes, if (totalBytes > 0) 0 else -1)
                }

                partFile.outputStream().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (headerFilled < 4) {
                                val copy = minOf(4 - headerFilled, read)
                                System.arraycopy(buffer, 0, header, headerFilled, copy)
                                headerFilled += copy
                                if (headerFilled == 4 && !isZipApkMagic(header)) {
                                    call.cancel()
                                    throw IOException("非有效 APK 文件")
                                }
                            }
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            if (slowMonitor != null && slowMonitor.onSample(monotonicMs(), downloadedBytes)) {
                                call.cancel()
                                throw SlowSourceException("下载速度持续低于 ${LOW_SPEED_THRESHOLD_BPS / 1024}KB/s")
                            }

                            if (totalBytes > 0) {
                                val progress = ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
                                if (progress != lastReportedProgress) {
                                    lastReportedProgress = progress
                                    withContext(Dispatchers.Main) {
                                        callback.onProgress(downloadedBytes, totalBytes, progress)
                                    }
                                }
                            } else {
                                val kb = downloadedBytes / 1024
                                if (kb - lastReportedKb >= 64L || lastReportedKb < 0L) {
                                    lastReportedKb = kb
                                    withContext(Dispatchers.Main) {
                                        callback.onProgress(downloadedBytes, totalBytes, -1)
                                    }
                                }
                            }
                        }
                    }
                }

                if (!isZipApkMagic(header, headerFilled)) {
                    throw IOException("APK 文件头校验失败")
                }
                if (totalBytes > 0 && downloadedBytes != totalBytes) {
                    throw IOException("文件下载不完整 ($downloadedBytes/$totalBytes)")
                }
                if (outputFile.exists()) outputFile.delete()
                if (!partFile.renameTo(outputFile)) {
                    partFile.copyTo(outputFile, overwrite = true)
                    partFile.delete()
                }

                val elapsedMs = (monotonicMs() - t0).coerceAtLeast(1L)
                val avgBps = downloadedBytes * 1000L / elapsedMs
                logInfo(
                    "download ok via ${candidate.label}: ${downloadedBytes / 1024}KB in ${elapsedMs}ms " +
                        "(avg ${formatSpeed(avgBps)})"
                )

                withContext(Dispatchers.Main) {
                    callback.onSuccess(outputFile)
                }
            }
        } catch (e: IOException) {
            // 非主动切源导致的 IO 失败：触发 ResilientHttp 连接池轮换，避免半开黑洞复用
            if (e !is SlowSourceException && !call.isCanceled()) {
                val kind = e.javaClass.simpleName.ifBlank { "IOException" }
                ResilientHttp.updateDownload.rotatePool("io:$kind:${candidate.label}")
            }
            throw e
        }
    }

    internal fun formatSpeed(bps: Long): String {
        val kb = bps / 1024.0
        return if (kb >= 1024.0) {
            String.format(java.util.Locale.US, "%.2fMB/s", kb / 1024.0)
        } else {
            String.format(java.util.Locale.US, "%.0fKB/s", kb)
        }
    }

    private fun monotonicMs(): Long {
        val rt = try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            0L
        }
        return if (rt > 0L) rt else (System.nanoTime() / 1_000_000L)
    }

    private fun logInfo(msg: String) {
        try {
            Logger.i(TAG, msg)
        } catch (_: Throwable) {
        }
    }

    private fun logWarn(msg: String) {
        try {
            Logger.w(TAG, msg)
        } catch (_: Throwable) {
        }
    }
}
