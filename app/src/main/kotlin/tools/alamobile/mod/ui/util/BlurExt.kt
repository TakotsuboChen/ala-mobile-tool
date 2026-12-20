package tools.alamobile.mod.ui.util

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 照搬 KernelSU `rememberBlurBackdrop`：创建内容 backdrop（捕获 surface + 内容），
 * 供 `GlassTopAppBar` / `GlassNavigationBar` / `BlurredBar` 做背景采样与模糊。
 * 不支持 RuntimeShader（Android 12 及以下）时返回 null，各组件自动回退实色。
 */
@Composable
fun rememberBlurBackdrop(enableBlur: Boolean): LayerBackdrop? {
    if (!enableBlur || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
}

/**
 * 照搬 KernelSU `AboutMiuix.kt` 玻璃顶栏返回按钮。
 * 放在 [top.yukonga.miuix.kmp.glass.GlassTopAppBar] 的 `navigationIcon` 槽位内，自动继承顶栏材质与动效。
 */
@Composable
fun GlassBackIconButton(
    onClick: () -> Unit,
    contentDescription: String = "返回",
) {
    GlassIconButton(onClick = onClick) {
        val layoutDirection = LocalLayoutDirection.current
        Icon(
            modifier = Modifier
                .size(28.dp)
                .graphicsLayer {
                    if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f
                },
            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
            contentDescription = contentDescription,
            tint = MiuixTheme.colorScheme.onBackground,
        )
    }
}

/**
 * 照搬 KernelSU `BottomBarMiuix.kt` 标准模糊模式（MIUIX 0.9.5 官方 `GlassNavigationBar`）。
 * 自带居中放置、防点击透传以及低版本 Android 实色回退。
 */
@Composable
fun StandardGlassBottomBar(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 400.dp,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        GlassNavigationBar(
            items = items,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            backdrop = backdrop?.takeIf { isRuntimeShaderSupported() },
            modifier = Modifier
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 24.dp)
                .widthIn(max = maxWidth),
        )
    }
}

/**
 * 毛玻璃层包装（保留供审核详情/上传预览等非 Tab 底部操作栏继续使用）。
 */
@Composable
fun BlurredBar(
    backdrop: LayerBackdrop?,
    blurActive: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = if (blurActive && backdrop != null) {
            Modifier.textureBlur(
                backdrop = backdrop,
                shape = RectangleShape,
                blurRadius = 25f,
                colors = BlurColors(
                    blendColors = listOf(
                        BlendColorEntry(color = MiuixTheme.colorScheme.surface.copy(0.87f)),
                    ),
                ),
            )
        } else {
            Modifier
        },
    ) {
        content()
    }
}
