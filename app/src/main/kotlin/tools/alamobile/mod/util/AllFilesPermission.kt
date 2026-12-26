package tools.alamobile.mod.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * 外部存储跨包访问权限助手：
 * - **Android 11+（API 30+）**：「所有文件访问」（`MANAGE_EXTERNAL_STORAGE` / AFA）；
 * - **Android 10 及以下（API ≤ 29）**：传统存储运行时权限（`READ_EXTERNAL_STORAGE` +
 *   `WRITE_EXTERNAL_STORAGE`），配合 Manifest `android:requestLegacyExternalStorage="true"`
 *   解除 Android 10 分区存储对 `/sdcard/Android/media/<游戏包>/` 的跨包隔离。
 *
 * **为什么模块必须有这个权限**（2026-09-12 定案，2026-12-25 补齐 Android 10 闭环）：
 * 模块要把最新配置/登录态/涂装传给游戏并导出游戏日志，唯一在"模块 App 不运行 +
 * ColorOS 关关联启动 + 游戏 stopped state"三重约束下仍可用的通道，是读写
 * `/sdcard/Android/media/<游戏包>/`。未授权时用满屏不可跳过的
 * [tools.alamobile.mod.ui.PermissionGateScreen] 强制引导。
 */
object AllFilesPermission {

    private const val TAG = "AlaMobileTool"

    val LEGACY_STORAGE_PERMISSIONS = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    @Volatile
    private var appContext: Context? = null

    /** 在模块进程 `App.onCreate` / `ConfigActivity.onCreate` 绑定，供零参 [isGranted] 复用。 */
    fun bindAppContext(context: Context) {
        appContext = context.applicationContext ?: context
    }

    /** 是否已获跨包读写 `/sdcard/Android/media/<游戏包>/` 所需存储权限。 */
    fun isGranted(context: Context? = null): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return try {
                Environment.isExternalStorageManager()
            } catch (e: Throwable) {
                Logger.log(Log.WARN, TAG, "isExternalStorageManager failed: ${e.message}")
                false
            }
        }
        val ctx = context?.applicationContext ?: context ?: appContext
        if (ctx == null) {
            Logger.log(Log.WARN, TAG, "isGranted(<API30): appContext not bound yet")
            return false
        }
        return try {
            val readOk = ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val writeOk = ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            readOk && writeOk
        } catch (e: Throwable) {
            Logger.log(Log.WARN, TAG, "legacy storage permission check failed: ${e.message}")
            false
        }
    }

    /**
     * 跳到**本应用**的「所有文件访问」设置页（API 30+）或应用详情设置页（API ≤ 29 兜底）。
     * API 30+ 用带包名的 `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`；部分 OEM（含 ColorOS）
     * 不认带包名的 action，回落到全局页 `ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION`。
     */
    fun openSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            openAppDetailsSettings(context)
            return
        }
        val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(appIntent)
            return
        } catch (e: Throwable) {
            Logger.log(Log.WARN, TAG, "app-scoped AFA settings unavailable: ${e.message}")
        }
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Throwable) {
            Logger.log(Log.ERROR, TAG, "AFA settings unavailable: ${e.message}")
        }
    }

    /** Android 10 及以下运行时权限被永久拒绝时，跳转本应用详情页引导手动开「存储」权限。 */
    fun openAppDetailsSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Throwable) {
            Logger.log(Log.ERROR, TAG, "app details settings unavailable: ${e.message}")
        }
    }
}
