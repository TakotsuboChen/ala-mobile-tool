// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

private val START = CameraField.FOV_START.ordinal
private val END = CameraField.FOV_END.ordinal
private val RANGE_FIELDS = (1 shl START) or (1 shl END)

/** A bounded composition of ordered field edits. Unmasked array entries carry no intent. */
internal class CameraProfileEdit private constructor(
    val mask: Int,
    private val fields: Int,
    private val values: FloatArray,
    private val range: CameraSpeedEdit?,
    private val rebase: Boolean,
    private val viewportAspect: Double?,
    private val parentBeforeSeed: CameraProfileEdit?,
) {
    constructor(mask: Int, values: FloatArray, viewportAspect: Double? = null) : this(
        mask, mask, values.copyOf(),
        if (mask == INHERIT_PROFILE) null else CameraSpeedEdit.from(mask, values),
        mask == ALL_FIELDS, viewportAspect, null,
    )

    fun following(previous: CameraProfileEdit?): CameraProfileEdit {
        if (previous == null || mask == INHERIT_PROFILE || rebase) return this
        if (previous.mask == INHERIT_PROFILE) {
            return CameraProfileEdit(ALL_FIELDS, fields, values, range, true, viewportAspect, parentBeforeSeed)
        }
        val combined = previous.values.copyOf()
        for (index in combined.indices) {
            if (fields and (1 shl index) != 0) combined[index] = values[index]
        }
        return CameraProfileEdit(mask or previous.mask, fields or previous.fields, combined,
            range?.following(previous.range) ?: previous.range, previous.rebase,
            previous.viewportAspect, previous.parentBeforeSeed)
    }

    /** Called when a child joins a batch. Only the parent's edits before this child matter. */
    fun afterParent(earlierParent: CameraProfileEdit?): CameraProfileEdit {
        if (earlierParent == null || mask == INHERIT_PROFILE) return this
        return CameraProfileEdit(mask, fields, values, range, rebase, viewportAspect,
            parentBeforeSeed?.following(earlierParent) ?: earlierParent)
    }

    fun apply(mode: Int, current: FloatArray?, originalParent: FloatArray?): FloatArray? {
        if (mask == INHERIT_PROFILE) return null
        val base = if (current != null && !rebase) current else {
            val parent = parentBeforeSeed?.let { it.apply(viewOf(mode), originalParent, null) }
                ?: originalParent.takeIf { parentBeforeSeed == null }
            parent ?: defaults(mode, viewportAspect)
        }
        val result = base.copyOf()
        for (field in CameraField.entries) {
            if (fields and (1 shl field.ordinal) != 0) result[field.ordinal] = field.normalize(values[field.ordinal])
        }
        range?.apply(base, result)
        return result
    }
}

/** Each endpoint is an original endpoint clamped to an interval, or a constant. */
private data class SpeedLimit(val source: Int, val offset: Float, val low: Float, val high: Float) {
    fun value(base: FloatArray) = (base[source] + offset).coerceIn(low, high)

    fun through(before: CameraSpeedEdit): SpeedLimit {
        val first = if (source == START) before.start else before.end
        return SpeedLimit(first.source, first.offset + offset,
            (first.low + offset).coerceIn(low, high), (first.high + offset).coerceIn(low, high))
    }

    companion object {
        fun constant(value: Float) = SpeedLimit(START, 0f, value, value)
        fun endpoint(source: Int) = SpeedLimit(source, 0f, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)
    }
}

private data class CameraSpeedEdit(val start: SpeedLimit, val end: SpeedLimit) {
    fun following(previous: CameraSpeedEdit?) =
        if (previous == null) this else CameraSpeedEdit(start.through(previous), end.through(previous))

    fun apply(base: FloatArray, result: FloatArray) {
        result[START] = start.value(base)
        result[END] = end.value(base)
    }

    companion object {
        fun from(mask: Int, values: FloatArray): CameraSpeedEdit? = when (mask and RANGE_FIELDS) {
            1 shl START -> CameraSpeedEdit(
                SpeedLimit(END, -FOV_RANGE_MIN_GAP, Float.NEGATIVE_INFINITY,
                    CameraField.FOV_START.normalize(values[START])),
                SpeedLimit.endpoint(END),
            )
            1 shl END -> CameraSpeedEdit(
                SpeedLimit.endpoint(START),
                SpeedLimit(START, FOV_RANGE_MIN_GAP, CameraField.FOV_END.normalize(values[END]),
                    Float.POSITIVE_INFINITY),
            )
            RANGE_FIELDS -> {
                val start = CameraField.FOV_START.normalize(values[START])
                val end = CameraField.FOV_END.normalize(values[END])
                CameraSpeedEdit(SpeedLimit.constant(start), SpeedLimit.constant(maxOf(end, start + FOV_RANGE_MIN_GAP)))
            }
            else -> null
        }
    }
}

/** The parent prefix belongs to the first effective creation after the last inherit. */
internal fun applyCameraEdits(
    initial: List<FloatArray?>,
    edits: Map<Int, CameraProfileEdit>,
): List<FloatArray?> = initial.toMutableList().apply {
    for ((mode, edit) in edits) {
        val parent = if (mode == viewOf(mode)) null else initial[viewOf(mode)]
        this[mode] = edit.apply(mode, initial[mode], parent)
    }
}

/** The incoming batch already contains its own parent prefixes. Compose at the batch boundary. */
internal fun mergeCameraEdits(
    target: MutableMap<Int, CameraProfileEdit>,
    incoming: Map<Int, CameraProfileEdit>,
) {
    for ((mode, edit) in incoming) {
        if (mode == viewOf(mode)) continue
        target[mode] = edit.afterParent(target[viewOf(mode)]).following(target[mode])
    }
    for ((mode, edit) in incoming) {
        if (mode == viewOf(mode)) target[mode] = edit.following(target[mode])
    }
}
