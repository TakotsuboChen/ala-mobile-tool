package tools.alamobile.mod.config

import android.content.Context
import android.content.Intent
import tools.alamobile.mod.BuildConfig
import tools.alamobile.mod.util.AllFilesPermission
import tools.alamobile.mod.util.Logger
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 游戏外部目录镜像（2026-12-25 定案）。
 *
 * 问题：清游戏数据会同时清掉 `/sdcard/Android/media/<游戏包>/`（涂装密文、
 * 装配清单、配置/登录信箱）与 `/sdcard/Android/data/<游戏包>/files/`（控件位置、
 * 游戏进程待传圈速队列），而模块进程的私有 `filesDir` 不受影响。凡是只落在
 * 游戏外部目录的文件，清数据后就没有任何退路。
 *
 * 解法：模块进程（`tools.alamobile.mod`，持 AFA）把写入游戏媒体目录的文件
 * 同时镜像到 `filesDir/game_mirror/<相对路径>`；游戏进程写的小文件（位置、
 * 待传队列）先写到游戏媒体目录的 mailbox 副本，模块进程被唤醒时再拉进镜像。
 * 恢复时机 = 模块 App 打开（[App.syncMailboxAsync]）或游戏启动经
 * `ConfigProvider` 唤醒模块进程（[ConfigProvider.call]）。
 *
 * ⚠️ 只能由模块进程调用（写 `filesDir` 的是模块 App）；游戏进程调用直接 no-op。
 * ⚠️ 位置与待传队列的恢复分两步：模块进程把镜像写回游戏媒体目录的 mailbox，
 *    再由游戏进程（`ModConfig.restorePositionsFromMailbox` /
 *    `PaddockClient.restoreQueueFromMailbox`）合并进自己的 externalFilesDir
 *    ——模块进程写不到别的包的 `Android/data`（AFA 也排除）。
 */
object GameMirror {

    private const val TAG = "GameMirror"
    private const val MIRROR_DIR = "game_mirror"

    /** 控件位置 mailbox 副本（游戏进程写，模块进程同步进镜像）。 */
    const val POSITIONS_MAILBOX_FILE = "ala_tool_positions.json"

    /** 游戏进程待传圈速队列（与 PaddockClient.QUEUE_FILE 同名）。 */
    const val PENDING_QUEUE_FILE = "paddock_pending_laps.json"

    /** 模块进程写到游戏媒体目录的小 JSON 清单（镜像 + 缺失时回填）。 */
    private val MAILBOX_JSON_FILES = listOf(
        "liveries/active_equipped.json",
        "liveries/trial_override.json",
        POSITIONS_MAILBOX_FILE,
        PENDING_QUEUE_FILE,
    )

    /** 涂装密文/本地图子目录（镜像 + 缺失时回填）。 */
    private val BLOB_SUBDIRS = listOf(
        "liveries/blobs",
        "liveries/local",
        "liveries/trial_blobs",
    )

    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ala-game-mirror").apply { isDaemon = true }
    }
    private val restoreScheduled = AtomicBoolean(false)
    @Volatile private var lastFullRestoreMs = 0L
    private const val FULL_RESTORE_MIN_INTERVAL_MS = 5_000L

    fun isModuleProcess(context: Context): Boolean =
        context.packageName == BuildConfig.APPLICATION_ID

    fun mirrorDir(context: Context): File = File(context.filesDir, MIRROR_DIR)

    fun mirrorFile(context: Context, relPath: String): File = File(mirrorDir(context), relPath)

    // ── 写镜像（模块进程写入游戏媒体目录时同步调用）──

    fun writeBytes(context: Context?, relPath: String, bytes: ByteArray): Boolean {
        val ctx = context ?: return false
        if (!isModuleProcess(ctx)) return false
        return try {
            val dst = mirrorFile(ctx, relPath)
            if (!copyBytesToFile(bytes, dst)) {
                Logger.w(TAG, "writeBytes failed: $relPath")
                false
            } else true
        } catch (e: Throwable) {
            Logger.w(TAG, "writeBytes failed: $relPath: ${e.message}")
            false
        }
    }

    fun writeText(context: Context?, relPath: String, text: String): Boolean =
        writeBytes(context, relPath, text.toByteArray(Charsets.UTF_8))

    /** 把游戏媒体目录里的文件复制进镜像（模块进程写完后补一份，或同步游戏写的小文件）。 */
    fun mirrorFromMailbox(context: Context?, pkg: String, relPath: String): Boolean {
        val ctx = context ?: return false
        if (!isModuleProcess(ctx)) return false
        return try {
            val src = CrossPkgMailbox.file(pkg, relPath)
            if (!src.isFile || src.length() == 0L) return false
            copyFileToFile(src, mirrorFile(ctx, relPath))
        } catch (e: Throwable) {
            Logger.w(TAG, "mirrorFromMailbox failed: $relPath: ${e.message}")
            false
        }
    }

    fun delete(context: Context?, relPath: String): Boolean {
        val ctx = context ?: return false
        if (!isModuleProcess(ctx)) return false
        return try {
            val f = mirrorFile(ctx, relPath)
            !f.exists() || f.delete()
        } catch (_: Throwable) {
            false
        }
    }

    fun deleteSubdir(context: Context?, subdir: String): Boolean {
        val ctx = context ?: return false
        if (!isModuleProcess(ctx)) return false
        return try {
            val dir = File(mirrorDir(ctx), subdir)
            if (dir.isDirectory) dir.listFiles()?.forEach { it.deleteRecursively() }
            true
        } catch (_: Throwable) {
            false
        }
    }

    // ── 同步：游戏媒体目录 → 镜像（拉取游戏进程写的 mailbox 文件）──

    /** 只同步小 JSON 文件（provider 调用路径同步执行，快）。 */
    fun syncSmallMailboxToMirror(context: Context): Int {
        if (!isModuleProcess(context)) return 0
        if (!AllFilesPermission.isGranted()) return 0
        val pkg = CrossPkgMailbox.GAME_PACKAGES.firstOrNull() ?: return 0
        var synced = 0
        synchronized(lock) {
            for (rel in MAILBOX_JSON_FILES) {
                if (syncOneFromMailbox(context, pkg, rel)) synced++
            }
        }
        if (synced > 0) Logger.i(TAG, "synced $synced small mailbox file(s) into mirror")
        return synced
    }

    /** 同步全部：小 JSON + 涂装密文/本地图子目录。 */
    fun syncAllMailboxToMirror(context: Context): Int {
        if (!isModuleProcess(context)) return 0
        if (!AllFilesPermission.isGranted()) return 0
        val pkg = CrossPkgMailbox.GAME_PACKAGES.firstOrNull() ?: return 0
        var synced = 0
        synchronized(lock) {
            for (rel in MAILBOX_JSON_FILES) {
                if (syncOneFromMailbox(context, pkg, rel)) synced++
            }
            for (sub in BLOB_SUBDIRS) {
                for (name in CrossPkgMailbox.listSubdirFiles(pkg, sub)) {
                    if (name.endsWith(".tmp")) continue
                    if (syncOneFromMailbox(context, pkg, "$sub/$name")) synced++
                }
            }
        }
        if (synced > 0) Logger.i(TAG, "synced $synced mailbox file(s) into mirror")
        return synced
    }

    private fun syncOneFromMailbox(context: Context, pkg: String, rel: String): Boolean {
        val mbLen = CrossPkgMailbox.fileLength(pkg, rel)
        if (mbLen <= 0L) return false
        val dst = mirrorFile(context, rel)
        val mbFile = CrossPkgMailbox.file(pkg, rel)
        val sameLen = dst.isFile && dst.length() == mbLen
        if (sameLen && dst.lastModified() >= mbFile.lastModified()) return false
        return mirrorFromMailbox(context, pkg, rel)
    }

    // ── 恢复：镜像 → 游戏媒体目录（仅在目标缺失/为空时回填，不覆盖现场）──

    /** 只回填小 JSON + 配置/登录信箱（provider 调用路径同步执行）。 */
    fun restoreSmallToMailbox(context: Context): Int {
        if (!isModuleProcess(context)) return 0
        if (!AllFilesPermission.isGranted()) return 0
        val pkg = CrossPkgMailbox.GAME_PACKAGES.firstOrNull() ?: return 0
        var restored = 0
        synchronized(lock) {
            for (rel in MAILBOX_JSON_FILES) {
                if (restoreOneToMailbox(context, pkg, rel)) restored++
            }
        }
        restored += restoreConfigAndAuth(context, pkg)
        if (restored > 0) Logger.i(TAG, "restored $restored small file(s) to game mailbox")
        return restored
    }

    /** 回填全部：小 JSON + 涂装密文/本地图。 */
    fun restoreAllToMailbox(context: Context): Int {
        if (!isModuleProcess(context)) return 0
        if (!AllFilesPermission.isGranted()) return 0
        val pkg = CrossPkgMailbox.GAME_PACKAGES.firstOrNull() ?: return 0
        var restored = restoreSmallToMailbox(context)
        var liveryRestored = false
        synchronized(lock) {
            for (sub in BLOB_SUBDIRS) {
                for (name in listMirrorSubdirFiles(context, sub)) {
                    if (name.endsWith(".tmp")) continue
                    val rel = "$sub/$name"
                    val src = mirrorFile(context, rel)
                    val mbLen = CrossPkgMailbox.fileLength(pkg, rel)
                    if (mbLen == src.length() && mbLen > 0L) continue
                    if (CrossPkgMailbox.copyFromFile(pkg, rel, src)) {
                        restored++
                        liveryRestored = true
                    }
                }
            }
        }
        if (liveryRestored) {
            try {
                context.sendBroadcast(
                    Intent(ConfigReceiver.ACTION_LIVERY_UPDATE).setPackage(pkg)
                )
            } catch (_: Throwable) {
            }
        }
        if (restored > 0) Logger.i(TAG, "restored $restored file(s) to game mailbox")
        return restored
    }

    private fun restoreOneToMailbox(context: Context, pkg: String, rel: String): Boolean {
        val src = mirrorFile(context, rel)
        if (!src.isFile || src.length() == 0L) return false
        val mbLen = CrossPkgMailbox.fileLength(pkg, rel)
        if (mbLen > 0L) return false
        return CrossPkgMailbox.copyFromFile(pkg, rel, src)
    }

    /** 配置与登录态信箱：从模块侧权威副本回填（只在信箱缺失时写，不覆盖权威"已登出"空 token）。 */
    private fun restoreConfigAndAuth(context: Context, pkg: String): Int {
        var restored = 0
        try {
            ModConfig.flushToMailbox(context)
        } catch (_: Throwable) {
        }
        try {
            val ext = context.getExternalFilesDir(null)
            val authSrc = if (ext != null) {
                File(ext, CrossPkgMailbox.AUTH_FILE)
            } else {
                File(context.filesDir, CrossPkgMailbox.AUTH_FILE)
            }
            if (authSrc.isFile && authSrc.length() > 0L) {
                val mbLen = CrossPkgMailbox.fileLength(pkg, CrossPkgMailbox.AUTH_FILE)
                if (mbLen <= 0L) {
                    if (CrossPkgMailbox.writeAtomic(pkg, CrossPkgMailbox.AUTH_FILE, authSrc.readText())) {
                        restored++
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return restored
    }

    /** 异步执行全量同步 + 回填（ConfigProvider 调用路径用，不阻塞 Binder 线程）。 */
    fun scheduleRestoreAll(context: Context) {
        if (!isModuleProcess(context)) return
        val now = System.currentTimeMillis()
        if (now - lastFullRestoreMs < FULL_RESTORE_MIN_INTERVAL_MS) return
        if (!restoreScheduled.compareAndSet(false, true)) return
        lastFullRestoreMs = now
        val appCtx = context.applicationContext ?: context
        executor.execute {
            try {
                syncAllMailboxToMirror(appCtx)
                restoreAllToMailbox(appCtx)
            } catch (e: Throwable) {
                Logger.w(TAG, "async sync/restore failed: ${e.message}")
            } finally {
                restoreScheduled.set(false)
            }
        }
    }

    /**
     * 游戏进程写完小文件（位置/待传队列）的信箱副本后调用：异步 ping 模块进程
     * 的 ConfigProvider，让模块进程把信箱同步进私有镜像（provider 不可达时静默
     * 失败，下次模块 App 打开时 syncAllMailboxToMirror 兜底）。
     *
     * ⚠️ 节流（2026-12-25）：拖拽位置时 `saveOverlayPosition` 是每帧调用的
     * （OverlayEditView.updateTarget → onChanged），未节流会每帧起一个线程 +
     * 一次 Binder 调用，实机日志 00:41 一段里打了 103 次 `synced 1 small
     * mailbox file(s)`。这里按 [SYNC_PING_MIN_INTERVAL_MS] 节流：信箱内容
     * 每次仍会写（游戏本地文件一致），只是不必每帧通知模块进程。
     */
    @Volatile private var lastSyncPingMs = 0L
    private const val SYNC_PING_MIN_INTERVAL_MS = 3_000L

    fun requestSyncFromGameProcess(context: Context) {
        if (isModuleProcess(context)) return
        val now = System.currentTimeMillis()
        if (now - lastSyncPingMs < SYNC_PING_MIN_INTERVAL_MS) return
        lastSyncPingMs = now
        val appCtx = context.applicationContext ?: context
        try {
            Thread({
                try {
                    appCtx.contentResolver.call(
                        ConfigProvider.uri(),
                        ConfigProvider.SYNC_MIRROR_METHOD,
                        null,
                        null,
                    )
                } catch (_: Throwable) {
                }
            }, "ala-mirror-ping").apply { isDaemon = true }.start()
        } catch (_: Throwable) {
        }
    }

    // ── 文件工具 ──

    fun listSubdirFiles(context: Context?, subdir: String): List<String> {
        val ctx = context ?: return emptyList()
        if (!isModuleProcess(ctx)) return emptyList()
        val dir = File(mirrorDir(ctx), subdir)
        return if (!dir.isDirectory) emptyList()
        else dir.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
    }

    private fun listMirrorSubdirFiles(context: Context, subdir: String): List<String> =
        listSubdirFiles(context, subdir)

    private fun copyBytesToFile(bytes: ByteArray, dst: File): Boolean {
        return try {
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, dst.name + ".tmp")
            tmp.outputStream().use { it.write(bytes) }
            if (!tmp.renameTo(dst)) {
                dst.writeBytes(bytes)
                tmp.delete()
            }
            true
        } catch (e: Throwable) {
            Logger.w(TAG, "copyBytesToFile failed ${dst.name}: ${e.message}")
            false
        }
    }

    private fun copyFileToFile(src: File, dst: File): Boolean {
        return try {
            dst.parentFile?.mkdirs()
            val tmp = File(dst.parentFile, dst.name + ".tmp")
            src.inputStream().use { inp ->
                tmp.outputStream().use { out -> inp.copyTo(out) }
            }
            if (!tmp.renameTo(dst)) {
                src.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            true
        } catch (e: Throwable) {
            Logger.w(TAG, "copyFileToFile failed ${dst.name}: ${e.message}")
            false
        }
    }
}
