// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import tools.alamobile.mod.util.COEXISTENCE_PKG
import tools.alamobile.mod.util.SUPPORTED_NPATCH_VERSION_CODE
import tools.alamobile.mod.util.isSupportedVersion
import tools.alamobile.mod.util.readBuiltinNPatchMeta

internal data class GameInstallation(
    val uid: Int,
    val firstInstalled: Long,
    val lastUpdated: Long,
    val signers: List<String>,
) {
    val identity: String get() = "$uid/$firstInstalled/$lastUpdated/${signers.joinToString(",")}"
    val approvalIdentity: String get() = "v2/$uid/$firstInstalled/${signers.joinToString(",")}"

    fun matchesApproval(record: String?): Boolean {
        if (record == null || signers.isEmpty() || signers.any { !it.matches(Regex("[0-9a-f]{64}")) }) return false
        if (record == approvalIdentity) return true
        val legacy = record.split('/')
        return legacy.size == 4 && legacy[0] == uid.toString() && legacy[1] == firstInstalled.toString() &&
            legacy[2].toLongOrNull()?.let { it >= firstInstalled && it <= lastUpdated } == true &&
            legacy[3] == signers.joinToString(",")
    }

}

internal class GameTrust(
    context: Context,
    private val lookup: () -> GameInstallation? = { readGameInstallation(context) },
) {
    private val prefs = context.getSharedPreferences("ala_tool_camera_game_trust", Context.MODE_PRIVATE)

    fun installed() = lookup()

    fun isApproved(candidate: GameInstallation) = candidate.matchesApproval(prefs.getString("approved", null))

    fun isApprovedOrPending(candidate: GameInstallation): Boolean = synchronized(approvalLock) {
        isApproved(candidate) || candidate.approvalIdentity in pendingApprovals
    }

    fun beginApproval(candidate: GameInstallation) = synchronized(approvalLock) {
        pendingApprovals.add(candidate.approvalIdentity)
    }

    fun candidateForConfirmation(): GameInstallation? = synchronized(approvalLock) {
        val candidate = installed() ?: return@synchronized null
        if (candidate.approvalIdentity in pendingApprovals) return@synchronized null
        if (!isApproved(candidate)) return@synchronized candidate
        if (prefs.getString("approved", null) != candidate.approvalIdentity && installed() == candidate) {
            prefs.edit().putString("approved", candidate.approvalIdentity).commit()
        }
        null
    }

    fun trusted(): GameInstallation? = installed()?.takeIf(::isApproved)

    fun trustedCaller(uid: Int) = trusted()?.takeIf { it.uid == uid }

    fun approve(candidate: GameInstallation): Boolean = synchronized(approvalLock) {
        try {
            if (installed() != candidate) return@synchronized false
            prefs.edit().putString("approved", candidate.approvalIdentity).commit()
        } finally {
            pendingApprovals.remove(candidate.approvalIdentity)
        }
    }

    private companion object {
        val approvalLock = Any()
        val pendingApprovals = mutableSetOf<String>()
    }
}

@Suppress("DEPRECATION")
private fun readGameInstallation(context: Context): GameInstallation? {
    val packages = context.packageManager
    return try {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        val info = packages.getPackageInfo(
            COEXISTENCE_PKG,
            if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES,
        )
        val version = if (modern) info.longVersionCode else info.versionCode.toLong()
        if (!isSupportedVersion(COEXISTENCE_PKG, info.versionName, version)) return null
        val framework = readBuiltinNPatchMeta(context) ?: return null
        if (!framework.builtinExternalModule || framework.versionCode != SUPPORTED_NPATCH_VERSION_CODE) return null
        val uid = info.applicationInfo?.uid ?: return null
        val signatures = if (modern) info.signingInfo?.apkContentsSigners else info.signatures
        if (signatures.isNullOrEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val signers = signatures.map { signature ->
            digest.digest(signature.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }.sorted()
        GameInstallation(uid, info.firstInstallTime, info.lastUpdateTime, signers)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
