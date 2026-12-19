package tools.alamobile.mod.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/** 模块官方 QQ 交流群（2 群）群号（OverviewPagerMiuix「QQ 群」入口单源）。 */
const val MODULE_QQ_GROUP_CODE = "595019043"

fun openExternalUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 打开 QQ 群：优先通过 mqqapi 唤起 QQ 群卡片页；
 * 若提供了 [fallbackUrl] 则降级至网页，否则复制群号到剪贴板并 Toast 提示。
 */
fun openQqGroup(
    context: Context,
    groupCode: String,
    fallbackUrl: String? = null,
) {
    val cardScheme = "mqqapi://card/show_pslcard?src_type=internal&version=1" +
        "&uin=$groupCode&card_type=group&source=external"
    if (tryStartActivity(context, cardScheme)) return

    if (!fallbackUrl.isNullOrBlank()) {
        openExternalUrl(context, fallbackUrl)
        return
    }
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("QQ群号", groupCode))
        Toast.makeText(context, "未检测到 QQ，已复制群号 $groupCode", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, "QQ 群号：$groupCode", Toast.LENGTH_LONG).show()
    }
}

private fun tryStartActivity(context: Context, uri: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
    true
} catch (_: Exception) {
    // ActivityNotFoundException = 没装 QQ 或该版本不支持此 scheme
    false
}