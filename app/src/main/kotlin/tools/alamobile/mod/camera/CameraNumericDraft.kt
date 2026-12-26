// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import java.math.BigDecimal
import java.util.Locale

internal fun isCameraOffset(field: CameraField): Boolean =
    field == CameraField.X || field == CameraField.Y || field == CameraField.Z

internal fun hasCameraGameDefault(field: CameraField): Boolean =
    field == CameraField.FOV || field == CameraField.NEAR

internal fun cameraNumericUnit(field: CameraField): String = if (isCameraOffset(field)) "mm" else field.unit

internal fun cameraNumericText(field: CameraField, value: Float): String =
    if (hasCameraGameDefault(field) && value == 0f) "跟随游戏"
    else listOf(cameraNumericNumber(field, value), cameraNumericUnit(field)).filter { it.isNotEmpty() }.joinToString(" ")

internal fun cameraNumericNumber(field: CameraField, value: Float): String {
    val places = displayStep(field).stripTrailingZeros().scale().coerceAtLeast(0)
    val scale = if (isCameraOffset(field)) 1000.0 else 1.0
    return String.format(Locale.ROOT, "%." + places + "f", value.toDouble() * scale)
}

/** A transient numeric input buffer. Only [read] returns a candidate in CameraField's internal unit. */
internal class CameraNumericDraft(
    val field: CameraField,
    initial: Float?,
    val aspect: Double? = null,
) {
    var text: String = initial?.let { cameraNumericNumber(field, it) }.orEmpty()
        private set
    var horizontal = false
        private set
    private var replace = true
    private var carriedVertical: Float? = null
    val canSwitchAxis: Boolean get() = this.field == CameraField.FOV && aspect != null
    val canEnterDecimal: Boolean get() = displayStep(this.field).stripTrailingZeros().scale() > 0
    val axisName: String get() = if (horizontal) "水平 FOV" else this.field.label
    val unit: String get() = cameraNumericUnit(this.field)
    val step: String get() = displayStep(this.field).stripTrailingZeros().toPlainString()

    fun bound(value: Float): String = cameraNumericNumber(field, displayed(value))

    fun append(char: Char) {
        if (char !in '0'..'9' && char != '.') return
        if (char == '.' && (!canEnterDecimal || (!replace && '.' in text))) return
        val next = if (replace) char.toString() else text + char
        if (next.length <= 15) update(next)
    }

    fun sign() = update(if (text.startsWith('-')) text.drop(1) else "-$text")
    fun erase() = update(if (replace) "" else text.dropLast(1))
    fun clear() = update("")

    fun replaceInput(value: String) = update(value)

    private fun update(value: String) {
        text = value
        replace = false
        carriedVertical = null
    }

    fun toggleAxis(lower: Float, upper: Float): Boolean {
        if (!canSwitchAxis) return false
        val previous = read(lower, upper)
        if (previous == null && text.isNotBlank()) return false
        horizontal = !horizontal
        text = previous?.let(::bound).orEmpty()
        carriedVertical = previous
        return true
    }

    fun read(lower: Float, upper: Float): Float? {
        carriedVertical?.let { return it.takeIf { it in lower..upper } }
        return parseCameraNumeric(field, text, bound(lower), bound(upper))?.let { entered ->
            if (horizontal && aspect != null) field.normalize(convertFov(entered, 1.0 / aspect))
            else entered
        }
    }

    private fun displayed(value: Float): Float =
        if (horizontal && aspect != null) convertFov(value, aspect) else value
}

private val cameraNumericPattern = Regex("[+-]?(?:[0-9]{1,7}(?:\\.[0-9]{0,6})?|\\.[0-9]{1,6})")

private fun displayStep(field: CameraField) = field.step.toString().toBigDecimal().let {
    if (isCameraOffset(field)) it.movePointRight(3) else it
}

internal fun parseCameraNumeric(field: CameraField, raw: String, lower: String, upper: String): Float? {
    val normalized = raw.trim().replace('−', '-').replace(',', '.').replace('，', '.')
    if (!cameraNumericPattern.matches(normalized)) return null
    val entered = normalized.toBigDecimalOrNull() ?: return null
    val low = BigDecimal(lower)
    val high = BigDecimal(upper)
    if (entered < low || entered > high || (entered - low).remainder(displayStep(field)).signum() != 0) return null
    return (if (isCameraOffset(field)) entered.movePointLeft(3) else entered).toFloat()
}
