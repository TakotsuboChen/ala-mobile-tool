// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

/** The immutable view that a confirmation or numeric draft was opened against. */
internal class CameraObservedEdit(
    val snapshot: ConfigSnapshot?,
    val mode: Int,
    val aspect: Double?,
    private val values: List<Float>,
) {
    fun reset(presetAspect: Double?) = full(defaults(mode, presetAspect))
    fun inherit() = ConfigChange.Profile(mode, INHERIT_PROFILE)
    fun preset(preset: CameraPreset, presetAspect: Double?) = full(cameraPreset(mode, preset, presetAspect))

    fun numeric(field: CameraField, value: Float): ConfigChange.Profile? {
        val normalized = field.normalize(value)
        if (values[field.ordinal] == normalized) return null
        val next = values.toMutableList()
        next[field.ordinal] = normalized
        return ConfigChange.Profile(mode, 1 shl field.ordinal, next, aspect)
    }

    fun load(preset: SavedCamera) = ConfigChange.Profile(mode, preset.mask, preset.values.toList(), aspect)

    fun save(name: String, part: CameraPart) =
        ConfigChange.Preset(name, ConfigPreset(maskFor(part), values))

    private fun full(next: FloatArray) = ConfigChange.Profile(mode, ALL_FIELDS, next.toList(), aspect)
}

internal fun oneCameraConfirmation(submit: () -> Unit): () -> Unit {
    var used = false
    return {
        if (!used) {
            used = true
            submit()
        }
    }
}
