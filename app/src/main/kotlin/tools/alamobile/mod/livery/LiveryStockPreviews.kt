package tools.alamobile.mod.livery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache

/**
 * 原厂默认涂装/赛车服/头盔预览图（位于 `assets/livery_stock/` 的 WebP 文件）内存缓存与按需解码器。
 */
object LiveryStockPreviews {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private fun driverKey(teamId: Int): String? = when (teamId) {
        0, 10 -> "mer"
        1, 11 -> "fer"
        2, 12 -> "red"
        3, 13 -> "ast"
        4, 14 -> "wil"
        5, 15 -> "mcl"
        6, 16 -> "alp"
        7, 17 -> "alt"
        8, 19 -> "haa"
        9 -> "alf"
        18 -> "aud"
        20 -> "cad"
        else -> null
    }

    fun assetPath(teamId: Int, slotType: String): String? = when (slotType) {
        LiveryConstants.SLOT_LIVERY ->
            if (teamId in 0..20) "livery_stock/livery_$teamId.webp" else null
        LiveryConstants.SLOT_SUIT ->
            driverKey(teamId)?.let { "livery_stock/suit_$it.webp" }
        LiveryConstants.SLOT_HELMET_1, LiveryConstants.SLOT_HELMET_2 ->
            driverKey(teamId)?.let { "livery_stock/helmet_$it.webp" }
        else -> null
    }

    fun peek(teamId: Int, slotType: String): Bitmap? {
        val path = assetPath(teamId, slotType) ?: return null
        return cache.get(path)
    }

    fun load(context: Context, teamId: Int, slotType: String): Bitmap? {
        val path = assetPath(teamId, slotType) ?: return null
        cache.get(path)?.let { return it }
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = context.assets.open(path).use { input ->
                BitmapFactory.decodeStream(input, null, opts)
            }
            if (bmp != null) {
                cache.put(path, bmp)
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}
