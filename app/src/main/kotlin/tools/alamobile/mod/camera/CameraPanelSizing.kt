// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlin.math.roundToInt

internal object CameraPanelSizing {
    fun widthDp(scale: Float): Int = (380 * scale).roundToInt().coerceAtLeast(304)
    fun heightDp(scale: Float): Int = if (scale <= .88f)
        (268 + (scale - .72f) / .16f * 32).roundToInt().coerceIn(268, 300)
    else (300 + (scale - .88f) / .46f * 26).roundToInt().coerceIn(300, 326)

    const val RAIL_WIDTH_DP = 40
    const val SHELL_INSET_DP = 5

}
