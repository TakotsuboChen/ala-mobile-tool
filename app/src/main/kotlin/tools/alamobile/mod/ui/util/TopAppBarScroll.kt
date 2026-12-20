package tools.alamobile.mod.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 照搬 KernelSU `TopAppBarScroll.kt`：将竖向越界滚动偏移写入 [ScrollBehavior.state.overscrollOffset]，
 * 让 `GlassTopAppBar` 在弹性拉动时也能同步驱动渐进模糊与按钮浮动材质。
 */
@Composable
fun Modifier.overScrollTopAppBar(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    val onOffsetChanged: (Float) -> Unit = remember(state) { { state.overscrollOffset = it } }
    return overScrollVertical(onOffsetChanged = onOffsetChanged)
}
