package tools.alamobile.mod.ui.theme

import android.graphics.Color
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 照搬 KernelSU `Theme.kt` 的 CompositionLocal 定义。
 * Ala Mobile 暂不实现 MaterialKolor / ColorPalette 切换，只保留 dark/light 跟随系统。
 * LocalColorMode: 0=跟随系统, 1=强制浅色, 2=强制深色。
 */
val LocalColorMode = staticCompositionLocalOf { 0 }

/** 是否启用顶栏/底栏毛玻璃与渐进模糊（2026-12-20 定案默认开启，无开关）。 */
val LocalEnableBlur = staticCompositionLocalOf { true }

/** 是否启用浮动液态玻璃底栏（2026-12-20 定案切回 MIUIX 标准 GlassNavigationBar，关闭液态玻璃）。 */
val LocalEnableFloatingBottomBar = staticCompositionLocalOf { false }

/** 浮动底栏是否启用模糊（配合 LocalEnableFloatingBottomBar=false 保持关闭）。 */
val LocalEnableFloatingBottomBarBlur = staticCompositionLocalOf { false }

/** 是否启用底栏角标。照搬 KernelSU。Ala Mobile 无角标需求，默认 false。 */
val LocalEnableNavigationBadge = staticCompositionLocalOf { false }

@Composable
@ReadOnlyComposable
fun isInDarkTheme(): Boolean {
    return when (LocalColorMode.current) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
}

@Composable
internal fun ToolSystemBars(activity: ComponentActivity, dark: Boolean) {
    DisposableEffect(activity, dark) {
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.window.isNavigationBarContrastEnforced = false
        }
        onDispose { }
    }
}
