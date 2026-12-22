// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.annotation.StringRes
import tools.alamobile.mod.BuildConfig
import tools.alamobile.mod.util.Logger

internal fun cameraText(context: Context, @StringRes id: Int, fallback: String): String = try {
    val resources = if (context.packageName == BuildConfig.APPLICATION_ID) context.resources
        else context.packageManager.getResourcesForApplication(BuildConfig.APPLICATION_ID)
    resources.getString(id)
} catch (_: PackageManager.NameNotFoundException) {
    fallback
} catch (_: Resources.NotFoundException) {
    fallback
}

internal fun guardCamera(operation: String, action: () -> Unit): Boolean {
    try {
        action()
        return true
    } catch (failure: Exception) {
        Logger.w("AlaMobileTool", "Could not $operation", failure)
    } catch (failure: LinkageError) {
        Logger.w("AlaMobileTool", "Could not $operation", failure)
    }
    return false
}