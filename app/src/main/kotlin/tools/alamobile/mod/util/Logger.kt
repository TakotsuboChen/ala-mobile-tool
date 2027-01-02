package tools.alamobile.mod.util

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 统一日志工具：logcat + 文件写入无条件开启。
 *
 * **两个进程各自写各自的日志文件**：
 * - 模块进程（ConfigActivity）：`filesDir/ala_tool.log`
 * - 游戏进程（AlaMobileModule）：`/sdcard/Android/media/<游戏包>/ala_tool.log`
 *
 * ⚠️ 游戏进程日志 2026-09-14 从 `externalFilesDir`（`Android/data/<pkg>/files/`）
 * 迁到 `Android/media/<pkg>/`：`Android/media` 不在 scoped storage 受限区，
 * 模块 App 持 AFA（MANAGE_EXTERNAL_STORAGE）后可**跨包直读导出**——游戏闪退后
 * 仍能带出日志，不再依赖游戏进程广播推送（旧链路要求游戏活着且广播可达）。
 * 游戏进程写**自己包**的 media 目录 = 同 uid，无需任何权限。
 * 导出由 [LogExporter] 直接读两个路径合并。
 *
 * 历史说明：曾有 logEnabled 开关控制文件写入（2026-09-06 移除）。排查游戏进程
 * 闪退时发现关日志 = 丢现场，且用户不会主动开日志——诊断数据必须默认全量，
 * 2MB 滚动上限已足够控制存储占用。
 *
 * 线程安全：[writeToFile] 只在单写线程（ala-logger HandlerThread）执行，
 * synchronized 仅为滚动窗口内的互斥。文件行序 = 调用序（单写者串行）。
 * 文件滚动：超 [MAX_LOG_SIZE]（2MB）时截断保留后半部分，防无限增长。
 */
object Logger {

    private const val TAG = "AlaMobileTool"
    private const val LOG_FILE_NAME = "ala_tool.log"
    private const val MAX_LOG_SIZE = 2 * 1024 * 1024L  // 2MB

    private var logDir: File? = null
    private val mutex = Object()

    // 文件写入线程（懒创建，init 后首次入队时起）。HandlerThread 单写者：
    // 串行 append 保行序；调用方（含主线程）只做入队，永不阻塞。
    // 主线程 Handler 场景下 quit 会丢队列尾日志——Logger 是进程级单例
    // 无生命周期终点，不 quit，进程退出由系统回收。
    @Volatile private var writeHandler: Handler? = null
    private val writeThreadLock = Any()
    private val pendingLines = ConcurrentLinkedQueue<String>()
    private val drainScheduled = AtomicBoolean(false)

    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private val drainRunnable = Runnable {
        drainScheduled.set(false)
        flushQueueToFile()
    }

    private fun enqueueWrite(priority: Int, tag: String, msg: String) {
        val prioStr = when (priority) {
            Log.VERBOSE -> "V"
            Log.DEBUG -> "D"
            Log.INFO -> "I"
            Log.WARN -> "W"
            Log.ERROR -> "E"
            else -> "?"
        }
        val ts = synchronized(timestampFormat) { timestampFormat.format(Date()) }
        pendingLines.add("$ts pid=${Process.myPid()} tid=${Process.myTid()} [$prioStr/$tag] $msg\n")
        if (drainScheduled.compareAndSet(false, true)) {
            val handler = writeHandler ?: synchronized(writeThreadLock) {
                writeHandler ?: HandlerThread("ala-logger").apply {
                    start()
                }.let { Handler(it.looper) }.also { writeHandler = it }
            }
            handler.post(drainRunnable)
        }
    }

    /**
     * 初始化日志目录。
     *
     * @param context 进程 Context
     * @param isModuleProcess true=模块进程（用 filesDir），false=游戏进程（用
     *   `/sdcard/Android/media/<游戏包>/`，模块 App 持 AFA 后可跨包直读导出）
     */
    fun init(context: Context, isModuleProcess: Boolean) {
        logDir = if (isModuleProcess) {
            context.filesDir
        } else {
            // 游戏进程：优先 /sdcard/Android/media/<游戏包>/（模块 App 持存储权限后可跨包直读）。
            // Android 10 (API 29) 上直接对 Environment.getExternalStorageDirectory() 调 mkdirs()
            // 在未授存储权限时会失败；先触发一次 context.externalMediaDirs 让系统以本包 UID 自动
            // 创建 /sdcard/Android/media/<pkg>/，再兜底回落 externalFilesDir。
            @Suppress("DEPRECATION")
            val systemMediaDir = try {
                context.externalMediaDirs?.firstOrNull()
            } catch (_: Throwable) {
                null
            }
            val mediaDir = gameMediaDir(context)
            if (systemMediaDir != null && (systemMediaDir.isDirectory || systemMediaDir.mkdirs())) {
                systemMediaDir
            } else if (mediaDir.mkdirs() || mediaDir.isDirectory) {
                mediaDir
            } else {
                context.getExternalFilesDir(null) ?: context.filesDir
            }
        }
    }

    /**
     * 游戏进程日志目录：`/sdcard/Android/media/<游戏包>/`。
     * 模块 App 导出时用同一路径跨包读取（需 AFA）。
     */
    fun gameMediaDir(context: Context): File =
        File(Environment.getExternalStorageDirectory(), "Android/media/${context.packageName}")

    /**
     * 核心日志方法：同时打 logcat + 写文件。
     *
     * logcat（Log.println，内核环形缓冲）同步执行——崩溃现场最后几条日志
     * 必须在进程死前进 logcat。文件写入经单线程 HandlerThread 异步落盘
     * （2026-09-09 卡顿排查）：旧实现主线程逐条 open/write/close FUSE 文件，
     * 触摸诊断日志随 MOVE 事件率放大时成为游戏进程主线程热点（反馈用户
     * 设备踏板开启才卡的主因之一）。异步化后主线程成本 = 格式化 + 入队。
     *
     * 顺序保证：单写线程 + append 串行，文件内行序与调用序一致。
     * 崩溃丢尾：进程被杀时队列中未落盘的日志会丢（最多积压若干行）——
     * logcat 侧仍有完整现场（见上），导出日志以文件为主时接受此边界。
     *
     * 保留 [AlaMobileModule.logX] 的签名兼容性：
     * `logX(priority, tag, msg)` → `Logger.log(priority, tag, msg)`。
     */
    fun log(priority: Int, tag: String, msg: String) {
        android.util.Log.println(priority, tag, msg)
        enqueueWrite(priority, tag, msg)
    }

    fun i(msg: String) = log(Log.INFO, TAG, msg)
    fun w(msg: String) = log(Log.WARN, TAG, msg)
    fun e(msg: String, t: Throwable? = null) {
        val full = if (t != null) "$msg: ${Log.getStackTraceString(t)}" else msg
        log(Log.ERROR, TAG, full)
    }

    // ── 带 tag 的重载：供直用 android.util.Log 的调用点迁移（2026-09-07 收编，
    // 全部日志必须双写 logcat+文件，见 CLAUDE.md「日志红线」）。签名对齐
    // android.util.Log.x(tag, msg)，机械替换 Log.x( → Logger.x( 即可。
    fun v(tag: String, msg: String) = log(Log.VERBOSE, tag, msg)
    fun d(tag: String, msg: String) = log(Log.DEBUG, tag, msg)
    fun i(tag: String, msg: String) = log(Log.INFO, tag, msg)
    fun w(tag: String, msg: String) = log(Log.WARN, tag, msg)
    fun e(tag: String, msg: String) = log(Log.ERROR, tag, msg)
    fun w(tag: String, msg: String, t: Throwable) = log(Log.WARN, tag, "$msg: ${Log.getStackTraceString(t)}")
    fun e(tag: String, msg: String, t: Throwable) = log(Log.ERROR, tag, "$msg: ${Log.getStackTraceString(t)}")

    /**
     * 批量排空待写日志队列：单次 open / write / close 落盘，避免每行往返一次 FUSE。
     * 超 MAX_LOG_SIZE 时流式截断保留后半部分（固定 8KB 缓冲，避免整文件读入堆触发 ART GC）。
     */
    private fun flushQueueToFile() {
        val dir = logDir ?: run {
            pendingLines.clear()
            return
        }
        if (pendingLines.isEmpty()) return
        val file = File(dir, LOG_FILE_NAME)

        synchronized(mutex) {
            try {
                if (file.exists() && file.length() > MAX_LOG_SIZE) {
                    truncateFile(file)
                }
                val sb = StringBuilder(4096)
                while (true) {
                    val line = pendingLines.poll() ?: break
                    sb.append(line)
                    if (sb.length >= 16384) break
                }
                if (sb.isNotEmpty()) {
                    FileOutputStream(file, true).use { fos ->
                        fos.write(sb.toString().toByteArray(Charsets.UTF_8))
                    }
                }
            } catch (_: Throwable) {
                // 文件写入失败不影响功能
            }
        }
        if (pendingLines.isNotEmpty() && drainScheduled.compareAndSet(false, true)) {
            writeHandler?.post(drainRunnable)
        }
    }

    /**
     * 截断文件保留后半部分：用 8KB 固定缓冲流式拷贝到 .tmp 再 rename，
     * 避免将 2MB 日志整块读入 Java String 堆引发 ART GC 停顿。
     */
    private fun truncateFile(file: File) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            val len = file.length()
            if (len <= 0L) return
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(len / 2L)
                // 对齐到下一行开头，避免半行截断
                while (true) {
                    val b = raf.read()
                    if (b == -1 || b == '\n'.code) break
                }
                val buf = ByteArray(8192)
                FileOutputStream(tmp, false).use { out ->
                    while (true) {
                        val n = raf.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!tmp.renameTo(file)) {
                tmp.delete()
            }
        } catch (_: Throwable) {
            tmp.delete()
        }
    }
}