package tools.alamobile.mod.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat

// 适配的版本（与 VersionGate 中 SUPPORTED_VERSION_NAME / SUPPORTED_VERSION_CODE 一致）。
private const val ADAPTED_VERSION_NAME = SUPPORTED_VERSION_NAME
private const val ADAPTED_VERSION_CODE = SUPPORTED_VERSION_CODE.toLong()

/**
 * 单个游戏的版本检测结果。
 */
sealed class GameVersionStatus {
    /** 已安装且版本与适配版本一致。 */
    data class Adapted(val versionName: String) : GameVersionStatus()

    /** 已安装但引擎版本（versionName base 或 versionCode）与适配版本不符。 */
    data class NotAdapted(val versionName: String) : GameVersionStatus()

    /** 引擎版本正确，但打包修订号不是当前适配值（`Fix N != SUPPORTED_COEX_FIX`）。 */
    data class OutdatedBuild(val versionName: String) : GameVersionStatus()

    /** 未安装。 */
    data object NotInstalled : GameVersionStatus()
}

/**
 * 静默查询指定包名的安装版本，判断是否与适配版本一致。
 * 依赖 AndroidManifest <queries> 声明对应包名（API 30+ 包可见性）。
 */
fun checkGameVersion(context: Context, packageName: String): GameVersionStatus {
    return try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        }
        val versionName = info.versionName ?: ""
        val versionCode = PackageInfoCompat.getLongVersionCode(info)

        val gv = parseGameVersionName(versionName)
        if (gv == null ||
            versionCode != ADAPTED_VERSION_CODE ||
            gv.base != ADAPTED_VERSION_NAME
        ) {
            return GameVersionStatus.NotAdapted(versionName)
        }
        if (gv.fix != SUPPORTED_COEX_FIX) {
            return GameVersionStatus.OutdatedBuild(versionName)
        }
        return GameVersionStatus.Adapted(versionName)
    } catch (_: PackageManager.NameNotFoundException) {
        GameVersionStatus.NotInstalled
    } catch (_: Throwable) {
        GameVersionStatus.NotInstalled
    }
}

/**
 * 检测是否已安装配套的「内置免配置版」共存游戏包（8.1.0 Fix 1 + builtin NPatch 875）。
 */
fun isBuiltinNPatchGameInstalled(context: Context): Boolean {
    if (checkGameVersion(context, COEXISTENCE_PKG) !is GameVersionStatus.Adapted) {
        return false
    }
    val meta = readBuiltinNPatchMeta(context) ?: return false
    return meta.builtinExternalModule && meta.versionCode == SUPPORTED_NPATCH_VERSION_CODE
}
