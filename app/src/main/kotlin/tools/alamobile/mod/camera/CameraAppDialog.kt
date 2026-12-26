// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import tools.alamobile.mod.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class CameraAppDialog(
    val title: String,
    val detail: String? = null,
    val content: View? = null,
    val choices: List<Pair<String, () -> Unit>> = emptyList(),
    val onDismiss: () -> Unit,
)

@Composable
internal fun ShowCameraAppDialog(request: CameraAppDialog) {
    Dialog(onDismissRequest = request.onDismiss) {
        val dialogView = LocalView.current
        SideEffect {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (CameraMotion.enabled(dialogView.context)) window?.setWindowAnimations(R.style.CameraWindowMotion)
        }
        Card {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (request.title.isNotEmpty()) Text(request.title, style = MiuixTheme.textStyles.headline1)
                request.detail?.let { Text(it, color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
                request.content?.let { content ->
                    AndroidView(factory = { content }, modifier = Modifier.fillMaxWidth())
                }
                for ((label, action) in request.choices) {
                    TextButton(text = label, onClick = action, modifier = Modifier.fillMaxWidth())
                }
                if (request.title.isNotEmpty()) {
                    TextButton(text = "取消", onClick = request.onDismiss, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
