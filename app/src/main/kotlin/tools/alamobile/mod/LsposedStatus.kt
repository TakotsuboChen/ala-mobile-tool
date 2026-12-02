package tools.alamobile.mod

import android.content.Context
import tools.alamobile.mod.util.Logger
import tools.alamobile.mod.util.isBuiltinNPatchGameInstalled

/**
 * 模块激活状态判定（内置免管理器 NPatch 单轨）。
 *
 * - 游戏进程：`onModuleLoaded` 置位 `MODULE_LOADED_FLAG` → [Status.NONROOT]
 * - 模块进程：直接检测已安装的共存版游戏是否为配套的内置免配置版（[isBuiltinNPatchGameInstalled]），
 *   命中即自动激活 [Status.NONROOT]，彻底省去作用域弹窗与手动确认。
 */
object LsposedStatus {

    private const val TAG = "AlaMobileTool"

    enum class Status {
        /** 模块已通过游戏内置 NPatch 免 Root 框架就绪/加载。 */
        NONROOT,
        /** 未检测到适配的内置免配置版游戏包。 */
        INACTIVE
    }

    fun evaluate(context: Context): Status {
        if (System.getProperty(AlaMobileModule.MODULE_LOADED_FLAG) == "true") {
            return Status.NONROOT
        }
        val ready = isBuiltinNPatchGameInstalled(context)
        Logger.i(TAG, "LsposedStatus.evaluate: builtinNPatchReady=$ready")
        return if (ready) Status.NONROOT else Status.INACTIVE
    }

    fun isActivated(context: Context): Boolean = evaluate(context) != Status.INACTIVE
}
