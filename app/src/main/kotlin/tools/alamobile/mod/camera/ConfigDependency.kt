// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Base64

internal const val DEPENDENCY_VERSION = 1

@Serializable
internal data class BranchSeed(
    val inherited: Boolean,
    val parentVersion: String,
    val parentSource: Int, // -1 for a generic slot, otherwise absent/inherited/custom.
    val vector: String,
)

@Serializable
internal sealed interface ConfigDependency {
    @Serializable
    @SerialName("fields")
    data class Fields(val source: ConfigStamp?, val versions: List<String>, val vector: String) : ConfigDependency

    @Serializable
    @SerialName("branch")
    data class Branch(val source: String, val versions: List<String>, val seed: BranchSeed) : ConfigDependency

    @Serializable
    @SerialName("slot")
    data class StoredSlot(val version: String, val source: Int, val vector: String? = null) : ConfigDependency

    @Serializable
    @SerialName("name")
    data class Name(val version: String, val mask: Int = 0, val vector: String? = null) : ConfigDependency

    @Serializable
    @SerialName("enabled")
    data class Enabled(val version: String, val value: Boolean) : ConfigDependency

    @Serializable
    @SerialName("history")
    data class History(val versions: Map<String, String>, val effects: List<HistoryEffect>?) : ConfigDependency
}

@Serializable
internal data class HistoryEffect(
    val profile: Int? = null,
    val name: String? = null,
    val mask: Int,
    val vector: String? = null,
)

internal val ConfigSlot.sourceType: Int
    get() = if (values != null) 2 else if (inherited) 1 else 0

/** Canonical v1 encoding: mask order, big endian floats, a single representation of zero. */
internal fun packedCameraValues(mask: Int, value: (Int) -> Float): String {
    val bytes = ByteArray(Integer.bitCount(mask) * Float.SIZE_BYTES)
    var offset = 0
    for (i in CameraField.entries.indices) {
        if (mask and (1 shl i) == 0) continue
        val v = value(i)
        val bits = if (v == 0f) 0 else v.toRawBits()
        for (shift in 24 downTo 0 step 8) bytes[offset++] = (bits ushr shift).toByte()
    }
    return Base64.getEncoder().encodeToString(bytes)
}

internal fun validCameraVector(mask: Int, vector: String): Boolean {
    val size = Integer.bitCount(mask) * Float.SIZE_BYTES
    if (vector.length != ((size + 2) / 3) * 4) return false
    val bytes = try { Base64.getDecoder().decode(vector) } catch (_: IllegalArgumentException) { return false }
    if (bytes.size != size || Base64.getEncoder().encodeToString(bytes) != vector) return false
    for (i in bytes.indices step Float.SIZE_BYTES) {
        var bits = 0
        for (j in i until (i + Float.SIZE_BYTES)) bits = (bits shl 8) or (bytes[j].toInt() and 0xff)
        if (bits == Int.MIN_VALUE || !Float.fromBits(bits).isFinite()) return false
    }
    return true
}
