// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.concurrent.Executors
import tools.alamobile.mod.ui.theme.LocalColorMode
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.theme.ToolSystemBars
import tools.alamobile.mod.ui.viewmodel.MainActivityViewModel
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class CameraActivity : ComponentActivity() {
    private lateinit var controller: CameraController
    private var editor: CameraEditor? = null
    private var state by mutableStateOf(CameraScreenState())
    private val gameTrust by lazy { GameTrust(applicationContext) }
    private var savingSwitch = false
    private var dialog by mutableStateOf<CameraAppDialog?>(null)
    private val authorization = CameraAuthorizationLifecycle()
    private val files = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = CameraController(this, false)
        savedInstanceState?.getInt("profile")?.let(controller::chooseMode)
        controller.onChanged = ::render
        render()
        setContent {
            val theme by viewModel<MainActivityViewModel>().uiState.collectAsStateWithLifecycle()
            val dark = when (theme.colorMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            val deviceDensity = LocalDensity.current
            val density = remember(deviceDensity, theme.pageScale) {
                Density(deviceDensity.density * theme.pageScale, deviceDensity.fontScale)
            }
            ToolSystemBars(this, dark)
            CompositionLocalProvider(
                LocalDensity provides density,
                LocalColorMode provides theme.colorMode,
                LocalEnableBlur provides theme.enableBlur,
            ) {
                MiuixTheme(colors = if (dark) darkColorScheme() else lightColorScheme()) {
                    CameraSettingsScreen(
                        state, controller, onBack = { onBackPressedDispatcher.onBackPressed() },
                        onEnabled = ::setEnabled, onCurrent = ::useCurrent,
                        onChooseProfile = controller::chooseMode, onBackup = ::openProfileFile,
                        onBindEditor = { editor = it },
                        onUnbindEditor = {
                            it.finishEditing()
                            if (editor === it) editor = null
                        },
                        onDialog = { dialog = it },
                        onConflicts = { editor?.openConfigurationConflicts() },
                    )
                    dialog?.let { request -> androidx.compose.runtime.key(request) { ShowCameraAppDialog(request) } }
                }
            }
        }
    }

    private fun setEnabled(enabled: Boolean) {
        if (savingSwitch || !controller.settingsReady()) return
        savingSwitch = true
        render()
        controller.setEnabled(enabled) {
            savingSwitch = false
            render()
        }
    }

    private fun useCurrent() {
        controller.liveProfile().takeIf { it >= 0 }?.let(controller::chooseMode)
    }

    private fun render() {
        if (isDestroyed) return
        state = CameraScreenState(
            profile = controller.selectedProfile(),
            enabled = controller.enabled(),
            enableAvailable = !savingSwitch && controller.settingsReady(),
            liveMode = controller.liveModeName(),
            scopeStatus = if (!controller.canEdit()) null
                else if (controller.followsDefaults()) "继承默认配置" else "已定制",
            syncStatus = controller.appConfigurationStatus(),
            conflictCount = if (controller.canEdit()) controller.unresolvedConfigurations().size else 0,
        )
        editor?.requestRefresh()
    }

    override fun onStart() {
        super.onStart()
        controller.start()
        refreshGameConnection(authorization.start())
        render()
    }

    override fun onStop() {
        authorization.stop()
        editor?.finishEditing()
        dialog = null
        controller.stop()
        super.onStop()
    }

    override fun onDestroy() {
        controller.onChanged = null
        editor?.finishEditing()
        editor = null
        files.shutdown()
        controller.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("profile", controller.selectedProfile())
    }

    private fun refreshGameConnection(generation: Int) {
        files.execute {
            val candidate = gameTrust.candidateForConfirmation()
            runOnUiThread {
                if (isFinishing || isDestroyed || !authorization.offer(generation, candidate?.identity)) return@runOnUiThread
                candidate?.takeUnless(gameTrust::isApprovedOrPending)?.let(::requestGameAuthorization)
            }
        }
    }

    private fun requestGameAuthorization(candidate: GameInstallation) {
        val signatures = candidate.signers.joinToString("\n") { it.chunked(8).joinToString(" ") }
        val approve = oneCameraConfirmation {
            dialog = null
            gameTrust.beginApproval(candidate)
            files.execute {
                val approved = gameTrust.approve(candidate)
                if (approved) contentResolver.notifyChange(SETTINGS_URI, null)
                runOnUiThread {
                    if (!approved) notice("无法保存连接，请重新打开自定义视角检查游戏和存储状态")
                }
            }
        }
        dialog = CameraAppDialog(
            title = "授权已适配的阿拉 Mobile",
            detail = "确认这是你安装的阿拉 Mobile。授权后，View 会随游戏自动同步镜头参数和命名预设。\n\n签名 SHA-256\n$signatures",
            choices = listOf("授权" to approve),
            onDismiss = { dialog = null },
        )
    }

    @Suppress("DEPRECATION")
    private fun openProfileFile(export: Boolean) {
        val intent = Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(if (export) "application/json" else "*/*")
        if (export) intent.putExtra(Intent.EXTRA_TITLE, "ala-mobile-view-profiles.json")
        if (!guardCamera("open a profile file") { startActivityForResult(intent, if (export) 41 else 42) }) {
            notice("无法打开系统文件选择器")
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || requestCode !in 41..42) return
        val uri = data?.data ?: return
        if (requestCode == 41) {
            controller.exportBackup { snapshot ->
                if (snapshot == null) {
                    notice("导出失败")
                } else files.execute {
                    val result = runCatching {
                        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { file ->
                            file.write(CameraProfileFile.encode(snapshot).toByteArray(Charsets.UTF_8))
                        }
                    }
                    runOnUiThread { notice(if (result.isSuccess) "已导出调校" else "导出失败") }
                }
            }
        } else {
            files.execute {
                val backup = runCatching {
                    checkNotNull(contentResolver.openInputStream(uri)).use(CameraProfileFile::decode)
                }.getOrNull()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (backup == null) notice("无法读取调校文件") else confirmImport(backup)
                }
            }
        }
    }

    private fun confirmImport(backup: CameraBackup) {
        val submit = controller.prepareImport(backup) ?: return
        val affected = (backup.profiles.keys + backup.profilePatches.keys).groupBy(::carOf).entries
            .joinToString("\n") { (car, keys) ->
                CAR_NAMES[car] + " · " + keys.joinToString("、") { VIEW_NAMES[viewOf(it)] }
            }
        val presets = backup.presets.orEmpty().size
        val removed = backup.removedPresets.size
        val summary = listOf(
            affected.takeIf(String::isNotBlank),
            "合并 $presets 个命名预设".takeIf { presets > 0 },
            "移除 ${backup.removedPresets.joinToString("、")}".takeIf { removed > 0 },
        ).filterNotNull().joinToString("\n")
        val confirm = oneCameraConfirmation {
            dialog = null
            submit { committed -> if (committed) notice("已导入调校") }
        }
        dialog = CameraAppDialog("合并调校", summary, choices = listOf("导入" to confirm), onDismiss = { dialog = null })
    }

    private fun notice(message: String) {
        if (!isFinishing && !isDestroyed) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

}
