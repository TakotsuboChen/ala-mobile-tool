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

fun currentFrameworkKind(): FrameworkKind = FrameworkKind.fromName(
    try { System.getProperty(FRAMEWORK_NAME_FLAG) } catch (_: Throwable) { null }
)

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
 */
fun evaluateNPatchGate(context: Context?): NPatchVerdict {
    val kind = currentFrameworkKind()
    val fwCode = currentFrameworkVersionCode()
    val meta = readBuiltinNPatchMeta(context)
    val builtinOk = hasBuiltinExternalFrameworkProperty() &&
        (meta == null || meta.builtinExternalModule)
    return if (kind == FrameworkKind.NPATCH &&
        fwCode == SUPPORTED_NPATCH_VERSION_CODE &&
        builtinOk
    ) {
        NPatchVerdict.Pass
    } else {
        NPatchVerdict.VersionMismatch(kind, fwCode, builtinOk)
    }
}

/** 供日志：模块进程/游戏进程分别打印内置 NPatch 状态摘要。 */
fun npatchSummary(context: Context?): String {
    val kind = currentFrameworkKind()
    if (kind != FrameworkKind.UNKNOWN) {
        val fw = currentFrameworkVersionCode()
        return "${kind.name} 框架=$fw (builtin=${hasBuiltinExternalFrameworkProperty()})"
    }
    val meta = readBuiltinNPatchMeta(context) ?: return "未检测到内置 NPatch 元数据"
    return if (meta.builtinExternalModule) {
        "内置免配置框架 (NPatch ${meta.versionCode})"
    } else {
        "非内置 NPatch (${meta.versionCode})"
    }
}
