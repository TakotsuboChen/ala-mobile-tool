package tools.alamobile.mod.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import org.json.JSONObject

/**
 * 内置免管理器 NPatch 框架识别与版本门控。
 *
 * 2026-12-02 起全面单轨化：
 * - 游戏 APK（`Ala Mobile Pro 8.1.0 Fix 1`）内置定制 NPatch 框架，直连外部
 *   `tools.alamobile.mod`（兼容 `.dev`），不再依赖外置 `top.nkbe.npatch` 管理器，
 *   也不再适配 Root LSPosed。
 * - 游戏进程内通过 `XposedModule` 注入的进程级属性校验：
 *   1. `frameworkName == "NPatch"`
 *   2. `frameworkVersionCode == SUPPORTED_NPATCH_VERSION_CODE`（875）
 *   3. `frameworkProperties` 含定制位 [PROP_BUILTIN_EXTERNAL]（`1L shl 30`）
 * - 模块进程内通过读游戏包 `<meta-data android:name="npatch">` 解码出 [BuiltinNPatchMeta]
 *   判断当前安装的共存版是否为配套的内置免配置包。
 */

/** 适配的内置定制 NPatch 框架版本（`frameworkVersionCode`）。 */
const val SUPPORTED_NPATCH_VERSION_CODE = 875L

/** 定制 FixedExternalModuleService 在 `frameworkProperties` 中置位的专属能力位。 */
const val PROP_BUILTIN_EXTERNAL = 1L shl 30

// ── 进程级 property 键 ──

const val FRAMEWORK_NAME_FLAG = "tools.alamobile.mod.framework_name"
const val FRAMEWORK_VERSION_CODE_FLAG = "tools.alamobile.mod.framework_version_code"
const val FRAMEWORK_PROPERTIES_FLAG = "tools.alamobile.mod.framework_properties"

/** 游戏 Manifest `npatch` metadata 的解码结果。 */
data class BuiltinNPatchMeta(
    val builtinExternalModule: Boolean,
    val versionCode: Long,
)

enum class FrameworkKind {
    NPATCH,
    OTHER,
    UNKNOWN;

    companion object {
        fun fromName(name: String?): FrameworkKind = when {
            name == null || name.isBlank() -> UNKNOWN
            name == "NPatch" -> NPATCH
            else -> OTHER
        }
    }
}

/** 由 `AlaMobileModule.onModuleLoaded()` 调用，把框架信息存进进程级 property。 */
fun recordFramework(name: String?, versionCode: Long, properties: Long = 0L) {
    try {
        System.setProperty(FRAMEWORK_NAME_FLAG, name ?: "")
        System.setProperty(FRAMEWORK_VERSION_CODE_FLAG, versionCode.toString())
        System.setProperty(FRAMEWORK_PROPERTIES_FLAG, properties.toString())
    } catch (_: Throwable) {
    }
}

fun currentFrameworkName(): String? = try {
    System.getProperty(FRAMEWORK_NAME_FLAG)
} catch (_: Throwable) {
    null
}

fun currentFrameworkKind(): FrameworkKind = FrameworkKind.fromName(currentFrameworkName())

fun currentFrameworkVersionCode(): Long = try {
    System.getProperty(FRAMEWORK_VERSION_CODE_FLAG)?.toLongOrNull() ?: -1L
} catch (_: Throwable) {
    -1L
}

fun currentFrameworkProperties(): Long = try {
    System.getProperty(FRAMEWORK_PROPERTIES_FLAG)?.toLongOrNull() ?: 0L
} catch (_: Throwable) {
    0L
}

fun hasBuiltinExternalFrameworkProperty(): Boolean =
    (currentFrameworkProperties() and PROP_BUILTIN_EXTERNAL) != 0L

/** 读取当前进程名（API 28+ 直调 `Application.getProcessName()`，旧版反射兜底）。 */
fun currentProcessName(): String? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        android.app.Application.getProcessName()
    } else {
        val cls = Class.forName("android.app.ActivityThread")
        cls.getDeclaredMethod("currentProcessName").invoke(null) as? String
    }
} catch (_: Throwable) {
    null
}

/** 仅游戏主进程返回 true；`:npatch_splash` 等子进程与其他应用进程一律 false。 */
fun isGameMainProcess(processName: String?): Boolean =
    processName == COEXISTENCE_PKG

/** 是否为内置免管理器定制 NPatch 框架（携带 [PROP_BUILTIN_EXTERNAL]）。 */
fun isBuiltinNPatchFramework(frameworkName: String?, properties: Long): Boolean =
    FrameworkKind.fromName(frameworkName) == FrameworkKind.NPATCH &&
        (properties and PROP_BUILTIN_EXTERNAL) != 0L

internal fun evaluateNPatchVerdict(
    frameworkName: String?,
    frameworkCode: Long,
    frameworkProps: Long,
    metaBuiltinExternal: Boolean?,
): NPatchVerdict {
    val kind = FrameworkKind.fromName(frameworkName)
    val propBuiltin = (frameworkProps and PROP_BUILTIN_EXTERNAL) != 0L
    val builtinOk = propBuiltin && (metaBuiltinExternal == null || metaBuiltinExternal)
    return if (kind == FrameworkKind.NPATCH &&
        frameworkCode == SUPPORTED_NPATCH_VERSION_CODE &&
        builtinOk
    ) {
        NPatchVerdict.Pass
    } else {
        NPatchVerdict.VersionMismatch(kind, frameworkCode, builtinOk)
    }
}

fun formatFrameworkSummary(
    frameworkName: String?,
    frameworkCode: Long,
    properties: Long,
): String {
    val kind = FrameworkKind.fromName(frameworkName)
    val builtin = (properties and PROP_BUILTIN_EXTERNAL) != 0L
    val label = if (kind == FrameworkKind.OTHER && !frameworkName.isNullOrBlank()) {
        "${kind.name}($frameworkName)"
    } else {
        kind.name
    }
    return "$label 框架=$frameworkCode (builtin=$builtin)"
}

/**
 * 读取并解析共存版游戏 APK 的 `npatch` manifest metadata。
 * 未安装、未打 NPatch 壳或解析失败均返回 null。
 */
fun readBuiltinNPatchMeta(context: Context?): BuiltinNPatchMeta? {
    if (context == null) return null
    return try {
        val pm = context.packageManager
        val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(
                COEXISTENCE_PKG,
                PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(COEXISTENCE_PKG, PackageManager.GET_META_DATA)
        }
        val encoded = appInfo.metaData?.getString("npatch") ?: return null
        val jsonStr = String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        val json = JSONObject(jsonStr)
        val builtin = json.optBoolean("builtinExternalModule", false)
        val verCode = json.optJSONObject("lspConfig")?.optLong("VERSION_CODE", -1L) ?: -1L
        BuiltinNPatchMeta(builtinExternalModule = builtin, versionCode = verCode)
    } catch (_: Throwable) {
        null
    }
}

sealed class NPatchVerdict {
    data object Pass : NPatchVerdict()

    data class VersionMismatch(
        val frameworkKind: FrameworkKind,
        val frameworkCode: Long,
        val isBuiltinExternal: Boolean,
    ) : NPatchVerdict()
}

/**
 * 游戏进程内置框架门控：必须为内置定制 NPatch 875，且携带 [PROP_BUILTIN_EXTERNAL]。
 * 优先使用调用实例直接持有的框架参数，避免外部框架污染进程级 property。
 */
fun evaluateNPatchGate(
    context: Context?,
    frameworkName: String? = currentFrameworkName(),
    frameworkCode: Long = currentFrameworkVersionCode(),
    frameworkProps: Long = currentFrameworkProperties(),
): NPatchVerdict {
    val meta = readBuiltinNPatchMeta(context)
    return evaluateNPatchVerdict(
        frameworkName = frameworkName,
        frameworkCode = frameworkCode,
        frameworkProps = frameworkProps,
        metaBuiltinExternal = meta?.builtinExternalModule,
    )
}

/** 供日志：模块进程/游戏进程分别打印内置 NPatch 状态摘要。 */
fun npatchSummary(context: Context?): String {
    val fwName = currentFrameworkName()
    val kind = FrameworkKind.fromName(fwName)
    if (kind != FrameworkKind.UNKNOWN) {
        return formatFrameworkSummary(fwName, currentFrameworkVersionCode(), currentFrameworkProperties())
    }
    val meta = readBuiltinNPatchMeta(context) ?: return "未检测到内置 NPatch 元数据"
    return if (meta.builtinExternalModule) {
        "内置免配置框架 (NPatch ${meta.versionCode})"
    } else {
        "非内置 NPatch (${meta.versionCode})"
    }
}
