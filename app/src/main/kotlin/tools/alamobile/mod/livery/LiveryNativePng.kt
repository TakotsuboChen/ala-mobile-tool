package tools.alamobile.mod.livery

/**
 * 原生 C PNG-8 量化与压缩加速库 (`liblivery-png.so`)。
 * 在本地 JVM 单元测试环境未加载 `.so` 时安全降级返回 `isAvailable == false`。
 */
object LiveryNativePng {
    @Volatile
    private var loaded: Boolean = false

    init {
        loaded = try {
            System.loadLibrary("livery-png")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    val isAvailable: Boolean get() = loaded

    fun quantize6Bit(pixels: IntArray): Boolean {
        if (!loaded) return false
        return try {
            nativeQuantize6Bit(pixels)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun encodeFastPng8(pixels: IntArray, edge: Int, hasAlpha: Boolean): ByteArray? {
        if (!loaded) return null
        return try {
            nativeEncodeFastPng8(pixels, edge, hasAlpha)
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    private external fun nativeQuantize6Bit(pixels: IntArray)

    @JvmStatic
    private external fun nativeEncodeFastPng8(pixels: IntArray, edge: Int, hasAlpha: Boolean): ByteArray?
}
