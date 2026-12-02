package tools.alamobile.mod

import android.app.Application
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.util.Logger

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
        } catch (_: Throwable) {
        }
    }
}
