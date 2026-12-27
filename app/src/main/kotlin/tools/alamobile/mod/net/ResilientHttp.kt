package tools.alamobile.mod.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.SystemClock
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import tools.alamobile.mod.util.Logger
import java.io.IOException
import java.net.ProxySelector
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 全局抗 TCP 半开黑洞 HTTP 基础设施（2026-12-25）。
 *
 * ## 为什么必须存在（MEIZU_20 实机 `ss -tinp` 铁证）
 *
 * 移动端 Wi-Fi 省电 / 路由 NAT 回收 / PPPoE 瞬断常把空闲 Keep-Alive TCP 变成半开黑洞
 * （服务端已关连接，手机既收不到 FIN 也收不到 RST）。旧实现叠加了四重放大器：
 * 1. `LiveryClient` 默认 HTTP/2 单连接多路复用 + 5 分钟连接池 + 无 `pingInterval`；
 *    OkHttp 单个 HTTP/2 stream 读超时只写 `RST_STREAM`，**不关闭底层死 TCP**，
 *    `ConnectionPool.evictAll()` 也只清理空闲连接而放过挂着在途流的死连接，导致后续所有刷新
 *    继续钻进同一条僵尸连接，每次陪葬 60 秒；
 * 2. 轻量 JSON API 共用了上传/下载的 60s `readTimeout`；
 * 3. `PaddockClient` 用 Android 内置 `HttpURLConnection`（固定 5 分钟保活池），既不能配心跳/
 *    短保活也不能驱逐死连接，踩到半开连接直接失败；
 * 4. 切网（Wi-Fi↔蜂窝）或后台挂起切回后未主动清理陈旧连接。
 *
 * ## 四层自愈机制
 * 1. **短保活池（40s）+ HTTP/2 PING 心跳（15s）**：短于服务端 60s `keepalive_timeout` 与常见 NAT
 *    回收时间，活跃连接每 15s 探活，失联直接掐断底层连接。
 * 2. **原子轮换 `ConnectionPool`（`rotatePool`）**：发生超时/IO 异常时带防抖替换为全新连接池并
 *    异步 `evictAll()` 旧池——即便旧死连接仍有在途流未退出，新请求与重试也 100% 走全新 TCP。
 * 3. **幂等请求透明重试 1 次**：`GET`/`HEAD` 与显式标注只读的 `POST` 撞上死连接后，轮换池并立刻
 *    用新连接重试一次；非幂等写操作只轮换池、绝不盲重试。
 * 4. **网络切换 & 前台恢复清池**：`NetworkCallback` 检测网络/链路变更即轮换全部池；后台停留
 *    超过 20s 回到前台时清掉空闲连接。
 */
object ResilientHttp {
    private const val TAG = "ResilientHttp"
    private const val KEEP_ALIVE_SECONDS = 40L
    private const val PING_INTERVAL_SECONDS = 15L
    private const val DEFAULT_ROTATE_DEBOUNCE_MS = 1_500L
    private const val RESUME_EVICT_THRESHOLD_MS = 20_000L

    private val sharedDispatcher: Dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
    }

    private val evictExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "resilient-http-evict").apply { isDaemon = true }
    }

    /**
     * 可原子轮换连接池的 OkHttpClient 包装器。
     * 所有 `newBuilder().connectionPool(newPool).build()` 共享同一 [Dispatcher] 与内部连接路由，
     * 仅切换独立 [ConnectionPool]，开销极小且线程安全。
     */
    class RotatableClient(
        val name: String,
        private val connectTimeoutMs: Long,
        private val readTimeoutMs: Long,
        private val writeTimeoutMs: Long,
        private val callTimeoutMs: Long = 0L,
        private val maxIdleConnections: Int = 16,
        private val keepAliveSeconds: Long = KEEP_ALIVE_SECONDS,
        private val pingIntervalSeconds: Long = PING_INTERVAL_SECONDS,
        private val followRedirects: Boolean = true,
        private val rotateDebounceMs: Long = DEFAULT_ROTATE_DEBOUNCE_MS,
        private val useSystemProxy: Boolean = true,
    ) {
        private val baseClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dispatcher(sharedDispatcher)
                .connectionPool(ConnectionPool(maxIdleConnections, keepAliveSeconds, TimeUnit.SECONDS))
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(writeTimeoutMs, TimeUnit.MILLISECONDS)
                .apply {
                    if (callTimeoutMs > 0L) callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
                    if (pingIntervalSeconds > 0L) pingInterval(pingIntervalSeconds, TimeUnit.SECONDS)
                    if (useSystemProxy) proxySelector(ProxySelector.getDefault())
                }
                .retryOnConnectionFailure(true)
                .followRedirects(followRedirects)
                .build()
        }

        private val activeClient = AtomicReference<OkHttpClient?>()
        private val lastRotateAtMs = AtomicLong(Long.MIN_VALUE)
        private val rotateCounter = AtomicLong(0L)

        fun client(): OkHttpClient {
            activeClient.get()?.let { return it }
            val init = baseClient
            return if (activeClient.compareAndSet(null, init)) init else activeClient.get() ?: init
        }

        /** 当前已触发的连接池轮换次数（供诊断与单测断言）。 */
        fun rotationCount(): Long = rotateCounter.get()

        /**
         * 原子切换到全新连接池，并异步驱逐旧池中的空闲连接。
         * 防抖避免同一波并发超时连环触发多次轮换、误伤刚建好的新连接。
         */
        fun rotatePool(reason: String, force: Boolean = false): Boolean {
            val now = monotonicMs()
            val prev = lastRotateAtMs.get()
            if (!force && prev != Long.MIN_VALUE && rotateDebounceMs > 0L && now - prev < rotateDebounceMs) {
                return false
            }
            if (!lastRotateAtMs.compareAndSet(prev, now)) {
                return false
            }
            val oldClient = activeClient.get()
            val fresh = baseClient.newBuilder()
                .connectionPool(ConnectionPool(maxIdleConnections, keepAliveSeconds, TimeUnit.SECONDS))
                .build()
            activeClient.set(fresh)
            rotateCounter.incrementAndGet()
            if (oldClient != null) {
                val oldPool = oldClient.connectionPool
                evictExecutor.execute {
                    try {
                        oldPool.evictAll()
                    } catch (_: Throwable) {
                    }
                }
            }
            logInfo("[$name] rotated connection pool ($reason)")
            return true
        }

        /** 仅驱逐当前池中的空闲连接（前台恢复等软清理场景，不打断正在进行的正常传输）。 */
        fun evictIdle(reason: String) {
            val cur = activeClient.get() ?: return
            val pool = cur.connectionPool
            evictExecutor.execute {
                try {
                    pool.evictAll()
                } catch (_: Throwable) {
                }
            }
            logInfo("[$name] evicted idle connections ($reason)")
        }

        /**
         * 执行一次请求并在遇到连接/读超时等 [IOException] 时立即轮换连接池；
         * 对幂等请求（[retryOnIoError] = true）在新连接池上透明重试 1 次。
         */
        @Throws(IOException::class)
        fun execute(request: Request, retryOnIoError: Boolean): Response {
            val firstClient = client()
            val firstCall = firstClient.newCall(request)
            try {
                return firstCall.execute()
            } catch (e: IOException) {
                if (firstCall.isCanceled()) throw e
                val errKind = e.javaClass.simpleName.ifBlank { "IOException" }
                rotatePool("io:$errKind:${request.url.host}")
                if (!retryOnIoError) throw e
                logWarn("[$name] ${request.method} ${request.url.encodedPath} failed ($errKind: ${e.message}), retrying on fresh pool")
                val secondClient = client()
                return secondClient.newCall(request).execute()
            }
        }
    }

    /** 轻量 JSON API 与头像下载（快失败 + 轮换自愈，彻底消除 60s 干转圈）。 */
    val api: RotatableClient by lazy {
        RotatableClient(
            name = "api",
            connectTimeoutMs = 8_000L,
            readTimeoutMs = 10_000L,
            writeTimeoutMs = 10_000L,
            callTimeoutMs = 15_000L,
            maxIdleConnections = 16,
        ).also { register(it) }
    }

    /** 大文件上传（涂装贴图/证明图/头像上传）与非 CDN 回源下载。 */
    val transfer: RotatableClient by lazy {
        RotatableClient(
            name = "transfer",
            connectTimeoutMs = 12_000L,
            readTimeoutMs = 45_000L,
            writeTimeoutMs = 90_000L,
            callTimeoutMs = 0L,
            maxIdleConnections = 8,
        ).also { register(it) }
    }

    /** 外部 CDN .aliv 拉取（极短超时，失败直接切主站保底源）。 */
    val cdnBlob: RotatableClient by lazy {
        RotatableClient(
            name = "cdn-blob",
            connectTimeoutMs = 6_000L,
            readTimeoutMs = 10_000L,
            writeTimeoutMs = 30_000L,
            callTimeoutMs = 0L,
            maxIdleConnections = 8,
        ).also { register(it) }
    }

    /** 外部 CDN 256px 预览缩略图拉取（极短超时，失败直接回落源站）。 */
    val cdnPreview: RotatableClient by lazy {
        RotatableClient(
            name = "cdn-preview",
            connectTimeoutMs = 4_000L,
            readTimeoutMs = 5_000L,
            writeTimeoutMs = 10_000L,
            callTimeoutMs = 0L,
            maxIdleConnections = 8,
        ).also { register(it) }
    }

    /** 更新检查多源竞速客户端。 */
    val updateCheck: RotatableClient by lazy {
        RotatableClient(
            name = "update-check",
            connectTimeoutMs = 6_000L,
            readTimeoutMs = 10_000L,
            writeTimeoutMs = 10_000L,
            callTimeoutMs = 12_000L,
            maxIdleConnections = 8,
        ).also { register(it) }
    }

    /** 更新 APK 并发测速客户端（短连接/短调用超时，防止慢源拖垮测速窗口）。 */
    val updateProbe: RotatableClient by lazy {
        RotatableClient(
            name = "update-probe",
            connectTimeoutMs = 3_500L,
            readTimeoutMs = 4_000L,
            writeTimeoutMs = 4_000L,
            callTimeoutMs = 4_500L,
            maxIdleConnections = 8,
        ).also { register(it) }
    }

    /** 更新 APK 下载客户端（超时压短以快速切换下一个镜像）。 */
    val updateDownload: RotatableClient by lazy {
        RotatableClient(
            name = "update-download",
            connectTimeoutMs = 10_000L,
            readTimeoutMs = 15_000L,
            writeTimeoutMs = 15_000L,
            callTimeoutMs = 0L,
            maxIdleConnections = 4,
        ).also { register(it) }
    }

    private val registeredClients = java.util.concurrent.CopyOnWriteArrayList<RotatableClient>()
    private val monitorInstalled = AtomicBoolean(false)
    private val lastBackgroundAtMs = AtomicLong(0L)

    private fun register(client: RotatableClient) {
        registeredClients.add(client)
    }

    /** 轮换全部已初始化客户端的连接池（用于切网/链路变化）。 */
    fun rotateAllPools(reason: String, force: Boolean = false) {
        for (c in registeredClients) {
            c.rotatePool(reason, force = force)
        }
    }

    /** 仅清掉空闲连接（用于 App 久置后台切回前台）。 */
    fun evictAllIdle(reason: String) {
        for (c in registeredClients) {
            c.evictIdle(reason)
        }
    }

    /**
     * 在模块进程安装默认网络变更监听：Wi-Fi ↔ 蜂窝切换、IP/DNS 路由变更或断网恢复时
     * 立即轮换连接池，避免复用到旧链路上的半开黑洞 socket。
     */
    fun installNetworkMonitor(context: Context) {
        if (!monitorInstalled.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        runCatching {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val activeNetRef = AtomicReference<Network?>(null)
            val lastLinkKeyRef = AtomicReference<String?>(null)
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val prev = activeNetRef.getAndSet(network)
                    if (prev != null && prev != network) {
                        rotateAllPools("net_switch", force = true)
                    }
                }

                override fun onLost(network: Network) {
                    if (activeNetRef.get() == network) {
                        rotateAllPools("net_lost", force = true)
                    }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val key = "${linkProperties.interfaceName}:${linkProperties.linkAddresses.joinToString(",") { it.address.hostAddress.orEmpty() }}"
                    val prev = lastLinkKeyRef.getAndSet(key)
                    if (prev != null && prev != key) {
                        rotateAllPools("link_changed", force = true)
                    }
                }
            })
            logInfo("default network callback installed")
        }.onFailure { e ->
            monitorInstalled.set(false)
            logWarn("installNetworkMonitor failed: ${e.message}")
        }
    }

    /** Activity 进入后台时记时。 */
    fun onAppBackgrounded() {
        lastBackgroundAtMs.set(monotonicMs())
    }

    /** Activity 回到前台时：若在后台超过 20s，主动清掉可能半开的空闲连接。 */
    fun onAppResumed() {
        val bgAt = lastBackgroundAtMs.getAndSet(0L)
        if (bgAt > 0L && monotonicMs() - bgAt >= RESUME_EVICT_THRESHOLD_MS) {
            evictAllIdle("app_resume")
        }
    }

    private fun monotonicMs(): Long {
        val rt = try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            0L
        }
        // JVM 单元测试 stub 返回 0L 时回落 System.nanoTime。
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
