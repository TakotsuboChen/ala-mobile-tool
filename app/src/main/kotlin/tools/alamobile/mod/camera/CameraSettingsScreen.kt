// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import tools.alamobile.mod.ui.screen.configure.ConfigureSubPageScaffold
import tools.alamobile.mod.ui.theme.isInDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.popup.OverlayDropdownPopup
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class CameraScreenState(
    val profile: Int = 0,
    val enabled: Boolean = false,
    val enableAvailable: Boolean = false,
    val liveMode: String? = null,
    val scopeStatus: String? = null,
    val syncStatus: List<String> = emptyList(),
    val conflictCount: Int = 0,
)

@Composable
internal fun CameraSettingsScreen(
    state: CameraScreenState,
    controller: CameraController,
    onBack: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onCurrent: () -> Unit,
    onChooseProfile: (Int) -> Unit,
    onBackup: (export: Boolean) -> Unit,
    onBindEditor: (CameraEditor) -> Unit,
    onUnbindEditor: (CameraEditor) -> Unit,
    onDialog: (CameraAppDialog?) -> Unit,
    onConflicts: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val colors = cameraPalette(isInDarkTheme(), scheme)
    val sliderComposition = rememberCompositionContext()
    val bottom = WindowInsets.navigationBars.add(WindowInsets.displayCutout)
        .asPaddingValues().calculateBottomPadding()
    ConfigureSubPageScaffold(
        title = "自定义视角",
        bottomInnerPadding = bottom,
        onBack = onBack,
        ownsPopupHost = true,
    ) {
        val controls = @Composable {
            Card(modifier = Modifier.fillMaxWidth()) {
                SwitchPreference(
                    title = "在游戏中启用自定义视角",
                    checked = state.enabled,
                    enabled = state.enableAvailable,
                    onCheckedChange = onEnabled,
                )
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                CameraScopeSelector(
                    title = "车型", items = CAR_NAMES, selectedIndex = carOf(state.profile),
                    onSelectedIndexChange = { onChooseProfile(profileOf(it, viewOf(state.profile))) },
                )
                CameraScopeSelector(
                    title = "机位", summary = state.scopeStatus ?: "正在读取配置", items = VIEW_NAMES,
                    selectedIndex = viewOf(state.profile),
                    onSelectedIndexChange = { onChooseProfile(profileOf(carOf(state.profile), it)) },
                )
            }
        }
        val parameters = @Composable {
            Card(modifier = Modifier.fillMaxWidth()) {
                key(colors) {
                    AndroidView(
                        factory = { context ->
                            CameraEditor(
                                context, controller, colors = colors, appDialog = onDialog, onBackup = onBackup,
                                sliderComposition = sliderComposition,
                            ).also(onBindEditor)
                        },
                        onReset = null,
                        onRelease = onUnbindEditor,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        val connectionAndStatus = @Composable {
            Column(Modifier.fillMaxWidth()) {
                state.liveMode?.let { mode ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        ArrowPreference(title = "使用当前机位", summary = "游戏 · $mode", onClick = onCurrent)
                    }
                }
                // Keep transient status outside the editor column on both screen widths.
                val easing = CubicBezierEasing(.2f, .8f, .2f, 1f)
                AnimatedVisibility(
                    visible = state.conflictCount > 0,
                    enter = expandVertically(tween(170, easing = easing)) + fadeIn(tween(170)),
                    exit = shrinkVertically(tween(160, easing = easing)) + fadeOut(tween(140)),
                ) {
                    ArrowPreference(title = "处理配置冲突 · ${state.conflictCount} 项", onClick = onConflicts)
                }
                AnimatedContent(
                    targetState = state.syncStatus,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                    transitionSpec = {
                        (slideInVertically(tween(170, easing = easing)) { it / 5 } + fadeIn(tween(130, delayMillis = 40)))
                            .togetherWith(slideOutVertically(tween(150, easing = easing)) { -it / 5 } + fadeOut(tween(90)))
                            .using(SizeTransform(clip = true))
                    },
                    label = "View status",
                ) { statuses ->
                    Column {
                        statuses.forEach { status ->
                            Text(status, style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceVariantSummary)
                        }
                    }
                }
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            if (maxWidth >= 720.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(.4f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        controls()
                        connectionAndStatus()
                    }
                    Column(Modifier.weight(.6f)) { parameters() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    controls()
                    parameters()
                    connectionAndStatus()
                }
            }
        }
    }
}

@Composable
private fun CameraScopeSelector(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    summary: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val actionColor = MiuixTheme.colorScheme.onSurfaceVariantActions
    BasicComponent(
        title = title,
        summary = summary,
        role = Role.DropdownList,
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            expanded = true
        },
        endActions = {
            Text(
                items[selectedIndex], modifier = Modifier.padding(end = 8.dp).weight(1f, fill = false),
                color = actionColor, fontSize = MiuixTheme.textStyles.body2.fontSize,
            )
            DropdownArrowEndAction(actionColor = actionColor)
            OverlayDropdownPopup(
                entry = DropdownEntry(items.mapIndexed { index, label ->
                    DropdownItem(text = label, selected = index == selectedIndex, onClick = { onSelectedIndexChange(index) })
                }),
                show = expanded,
                onDismiss = { expanded = false },
                onDismissFinished = {}, maxHeight = null, renderInRootScaffold = true,
                dropdownColors = DropdownDefaults.dropdownColors(),
                collapseOnSelection = true,
            )
        },
    )
}
