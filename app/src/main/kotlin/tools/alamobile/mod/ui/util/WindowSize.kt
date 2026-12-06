package tools.alamobile.mod.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * 照搬 KernelSU `WindowSize.kt`：宽度 >= 840dp，或 >= 600dp 且高/宽 < 1.2 时显示分栏。
 */
@Composable
fun shouldShowSplitPane(): Boolean {
    val windowInfo = LocalWindowInfo.current
    val deviceDensity = LocalResources.current.displayMetrics.density
    val widthDp = windowInfo.containerSize.width / deviceDensity
    val heightDp = windowInfo.containerSize.height / deviceDensity
    return widthDp >= 840f || (widthDp >= 600f && heightDp / widthDp < 1.2f)
}

/**
 * 是否为平板布局容器（物理最小边 >= 600dp 且当前可用宽度 >= 560dp）。
 * 手机（包括手机横屏）smallestScreenWidthDp < 600，恒返回 false，保证手机原有排版完全不受影响；
 * 平板在极窄分屏下也会安全回退到手机端列数。
 */
@Composable
fun isTabletContainer(): Boolean {
    if (LocalConfiguration.current.smallestScreenWidthDp < 600) return false
    val windowInfo = LocalWindowInfo.current
    val density = LocalResources.current.displayMetrics.density
    val widthDp = windowInfo.containerSize.width / density
    return widthDp >= 560f
}

/**
 * 当前窗口容器是否处于横屏（宽 > 高）。
 */
@Composable
fun isContainerLandscape(): Boolean {
    val windowInfo = LocalWindowInfo.current
    return windowInfo.containerSize.width > windowInfo.containerSize.height
}
