package tools.alamobile.mod

import android.app.Application
import android.content.Context
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.util.AllFilesPermission
import tools.alamobile.mod.util.Logger
import java.util.concurrent.Executors

/**
 * 模块进程的 Application。
 *
 * 2026-12-02 单轨化后不再绑定外部 LSPosed daemon 或 NPatch Manager service，
 * 模块端仅负责配置持久化、日志与围场初始化；游戏端经内置免配置 Loader 直接加载
 * 本模块并使用 ConfigProvider + 跨包信箱 + 定向广播通信。
 */
class App : Application() {

    companion object {
        private const val TAG = "AlaMobileTool"

        /** 跨包信箱补写单线程串行执行器，避免冷启与 ON_RESUME 并发写同一 .tmp 文件。 */
        private val mailboxSyncExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "ala-mailbox-sync").apply { isDaemon = true }
        }

        /** 进程内已尝试静默拉详情补齐元数据的涂装包 ID，避免每次 ON_RESUME 重复请求。 */
        private val remoteMetaSyncedPackIds = java.util.Collections.synchronizedSet(HashSet<String>())

        /**
         * 异步按需把模块端已有登录态与配置同步到跨包信箱（`/sdcard/Android/media/<pkg>/`）。
         *
         * 绕开 ColorOS 等 ROM 拦截 `ConfigProvider` 关联启动导致游戏报
         * `Unknown authority tools.alamobile.mod.config` 的场景；未授 AFA 时直接跳过。
         */
        fun syncMailboxAsync(context: Context) {
            val appCtx = context.applicationContext
            if (appCtx.packageName != BuildConfig.APPLICATION_ID) return
            AllFilesPermission.bindAppContext(appCtx)
            if (!AllFilesPermission.isGranted(appCtx)) return
            tools.alamobile.mod.livery.LiveryStore.bindAppContext(appCtx)
            mailboxSyncExecutor.execute {
                try {
                    // 游戏外部目录镜像：先拉取游戏侧小文件进镜像，再回填缺失文件
                    // （清游戏数据后涂装密文/位置/待传队列靠这里恢复）。
                    tools.alamobile.mod.config.GameMirror.syncAllMailboxToMirror(appCtx)
                    tools.alamobile.mod.config.GameMirror.restoreAllToMailbox(appCtx)
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: game mirror sync/restore failed: ${e.message}")
                }
                try {
                    PaddockClient.flushAuthToMailbox()
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: flushAuthToMailbox failed: ${e.message}")
                }
                try {
                    ModConfig.flushToMailbox(appCtx)
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: flushToMailbox failed: ${e.message}")
                }
                try {
                    tools.alamobile.mod.livery.LiveryStore.migrateLegacyLocalExtensions(appCtx)
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: migrateLegacyLocalExtensions failed: ${e.message}")
                }
                try {
                    // 清理「索引还在、密文已丢」的孤儿记录（清数据后无处恢复的旧数据）。
                    tools.alamobile.mod.livery.LiveryStore.reconcileMissingBlobs(appCtx)
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: reconcileMissingBlobs failed: ${e.message}")
                }
                try {
                    // 巡检并免月度下载配额自动修复磁盘 SHA-256 异常的 .aliv 密文（如旧版互换增量复用覆写损坏）。
                    tools.alamobile.mod.livery.LiveryClient.repairCorruptedBlobs(appCtx)
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: repairCorruptedBlobs failed: ${e.message}")
                }
                try {
                    tools.alamobile.mod.livery.LiveryStore.backfillLocalAndSyncEquippedMeta(appCtx)
                    val pending = tools.alamobile.mod.livery.LiveryStore.collectPacksNeedingRemoteMeta(appCtx)
                    for (packId in pending) {
                        if (!remoteMetaSyncedPackIds.add(packId)) continue
                        val res = tools.alamobile.mod.livery.LiveryClient.fetchPackDetail(packId, context = appCtx)
                        if (res is tools.alamobile.mod.livery.LiveryClient.Result.Ok) {
                            tools.alamobile.mod.livery.LiveryStore.syncPackMeta(appCtx, res.data)
                        } else {
                            remoteMetaSyncedPackIds.remove(packId)
                        }
                    }
                } catch (e: Throwable) {
                    Logger.w(TAG, "syncMailboxAsync: livery meta backfill failed: ${e.message}")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val isModuleProcess = packageName == BuildConfig.APPLICATION_ID
        if (!isModuleProcess) {
            Logger.i(TAG, "App: game process detected ($packageName), skipping module UI init")
            return
        }

        AllFilesPermission.bindAppContext(this)
        tools.alamobile.mod.util.Logger.init(this, isModuleProcess = true)
        tools.alamobile.mod.util.EnvInfo.log(this, isModuleProcess = true)
        tools.alamobile.mod.util.CrashCatcher.install(this)
        tools.alamobile.mod.net.ResilientHttp.installNetworkMonitor(this)
        try {
            val settings = ModConfig.read(this)
            PaddockClient.init(this, settings.paddockServer.takeIf { it.isNotBlank() })
            syncMailboxAsync(this)
        } catch (_: Throwable) {
        }
    }
}
