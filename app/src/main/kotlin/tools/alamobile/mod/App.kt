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

        /**
         * 异步按需把模块端已有登录态与配置同步到跨包信箱（`/sdcard/Android/media/<pkg>/`）。
         *
         * 绕开 ColorOS 等 ROM 拦截 `ConfigProvider` 关联启动导致游戏报
         * `Unknown authority tools.alamobile.mod.config` 的场景；未授 AFA 时直接跳过。
         */
        fun syncMailboxAsync(context: Context) {
            val appCtx = context.applicationContext
            if (appCtx.packageName != BuildConfig.APPLICATION_ID) return
            if (!AllFilesPermission.isGranted()) return
            mailboxSyncExecutor.execute {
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

        tools.alamobile.mod.util.Logger.init(this, isModuleProcess = true)
        tools.alamobile.mod.util.EnvInfo.log(this, isModuleProcess = true)
        tools.alamobile.mod.util.CrashCatcher.install(this)
        try {
            val settings = ModConfig.read(this)
            PaddockClient.init(this, settings.paddockServer.takeIf { it.isNotBlank() })
            syncMailboxAsync(this)
        } catch (_: Throwable) {
        }
    }
}
