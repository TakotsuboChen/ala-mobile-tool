package tools.alamobile.mod.livery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.abs

/**
 * 本地涂装图片校验、自动归一化与 ≤2MB 分级压缩处理器（支持 PNG / JPG）。
 *
 * 硬性条件：PNG 或 JPEG 魔数、1:1 正方形比例、边长 256..8192、输入体积 ≤32MB。
 * 统一规格：≤1024px 规范为 1024×1024，>1024px 规范为 2048×2048；
 * - PNG：保留 PNG 编码（满足尺寸与 ≤2MB 时无损直通，否则走真彩 → 6bit/PNG-8 阶梯压缩）
 * - JPG：保留 JPG 编码（满足尺寸与 ≤2MB 时原字节直通，否则按质量阶梯压缩至 ≤2MB）
 */
object LiveryPngProcessor {

    data class Result(
        val bytes: ByteArray? = null,
        val width: Int = 0,
        val height: Int = 0,
        val previewBitmap: Bitmap? = null,
        val optimizationSummary: String? = null,
        val error: String? = null,
    )

    data class QuickInspectResult(
        val rawBytes: ByteArray? = null,
        val fastPassThroughBytes: ByteArray? = null,
        val srcWidth: Int = 0,
        val srcHeight: Int = 0,
        val targetEdge: Int = 0,
        val previewBitmap: Bitmap? = null,
        val error: String? = null,
    )

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val JPEG_SIG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val JPEG_QUALITIES = intArrayOf(95, 92, 88, 84, 78, 72, 65, 55)

    private data class ImageValidation(
        val width: Int = 0,
        val height: Int = 0,
        val isJpeg: Boolean = false,
        val error: String? = null,
    )

    internal fun isJpegBytes(raw: ByteArray): Boolean =
        raw.size >= JPEG_SIG.size && JPEG_SIG.indices.all { raw[it] == JPEG_SIG[it] }

    internal fun isPngBytes(raw: ByteArray): Boolean =
        raw.size >= PNG_SIG.size && PNG_SIG.indices.all { raw[it] == PNG_SIG[it] }
    private val BAYER_4X4 = intArrayOf(
        0, 8, 2, 10,
        12, 4, 14, 6,
        3, 11, 1, 9,
        15, 7, 13, 5,
    )

    /**
     * 极速预检（<30ms）：校验体积、PNG 魔数、1:1 正方形与边长，并仅抽样解码 256×256 预览图。
     * 若原图已满足目标规格且 ≤2MB，直接填充 [QuickInspectResult.fastPassThroughBytes] 实现零等待直通；
     * 否则返回 [QuickInspectResult.rawBytes] 交由后台协程并行压缩，不阻塞下一张图选择。
     */
    fun quickInspectAndThumbnail(context: Context, uri: Uri): QuickInspectResult {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            return QuickInspectResult(error = "无法读取所选文件: ${e.message}")
        } ?: return QuickInspectResult(error = "无法打开所选文件")
        return quickInspectBytes(raw)
    }

    fun quickInspectBytes(raw: ByteArray): QuickInspectResult {
        val v = validateImageHeader(raw)
        if (v.error != null) {
            return QuickInspectResult(srcWidth = v.width, srcHeight = v.height, error = v.error)
        }
        val targetEdge = if (v.width <= 1024) 1024 else 2048
        val preview = buildFastPreview256(raw, v.width)
            ?: return QuickInspectResult(srcWidth = v.width, srcHeight = v.height, error = "图片像素解码失败，请检查文件是否完整")
        val fastBytes = if (v.width == targetEdge && raw.size <= LiveryConstants.MAX_FINAL_PNG_BYTES) raw else null
        return QuickInspectResult(
            rawBytes = if (fastBytes == null) raw else null,
            fastPassThroughBytes = fastBytes,
            srcWidth = v.width,
            srcHeight = v.height,
            targetEdge = targetEdge,
            previewBitmap = preview,
        )
    }

    fun processUri(context: Context, uri: Uri): Result {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            return Result(error = "无法读取所选文件: ${e.message}")
        } ?: return Result(error = "无法打开所选文件")
        return processBytes(raw)
    }

    fun processBytes(raw: ByteArray, generatePreview: Boolean = true): Result {
        val v = validateImageHeader(raw)
        if (v.error != null) {
            val boundsW = if (raw.size >= 24) v.width else 0
            return Result(width = boundsW, height = boundsW, error = v.error)
        }
        val srcW = v.width
        val targetEdge = if (srcW <= 1024) 1024 else 2048

        // 快速直通：已为标准 1024/2048 且 ≤2MB 时保留原 PNG / JPG 字节，仅按需生成 256×256 缩略图。
        if (srcW == targetEdge && raw.size <= LiveryConstants.MAX_FINAL_PNG_BYTES) {
            val preview = if (generatePreview) {
                buildFastPreview256(raw, srcW)
                    ?: return Result(error = "图片像素解码失败，请检查文件是否完整")
            } else {
                null
            }
            return Result(
                bytes = raw,
                width = srcW,
                height = srcW,
                previewBitmap = preview,
                optimizationSummary = null,
            )
        }

        var sample = 1
        while (srcW / (sample * 2) >= targetEdge) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            raw,
            0,
            raw.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return Result(error = "图片像素解码失败，请检查图片是否损坏")

        var normalizedBitmap: Bitmap? = null
        var preview256: Bitmap? = null
        try {
            val scaled = if (decoded.width != targetEdge || decoded.height != targetEdge) {
                decoded.scale(targetEdge, targetEdge, true)
            } else {
                decoded
            }
            normalizedBitmap = scaled
            preview256 = if (generatePreview) scaled.scale(256, 256, true) else null

            if (v.isJpeg) {
                val (finalJpg, finalEdge) = compressJpegToLimit(scaled, targetEdge)
                    ?: run {
                        preview256?.recycle()
                        preview256 = null
                        return Result(error = "JPG 压缩后仍无法满足 2 MB 上限")
                    }
                if (scaled !== decoded) decoded.recycle()
                if (!scaled.isRecycled) scaled.recycle()
                normalizedBitmap = null

                val summary = buildSummary(srcW, raw.size, finalEdge, finalJpg.size)
                val readyPreview = preview256
                preview256 = null
                return Result(
                    bytes = finalJpg,
                    width = finalEdge,
                    height = finalEdge,
                    previewBitmap = readyPreview,
                    optimizationSummary = summary,
                )
            }

            // PNG 分级压缩路径保持原生 PNG 编码：先尝试 Skia 原生，超 2MB 再剥 Alpha / 降熵 / PNG-8
            var fastPng = tryNativePngEncodeRaw(scaled)
            var pixels: IntArray? = null
            var detectedAlpha: Boolean? = null
            if (fastPng == null || fastPng.size > LiveryConstants.MAX_FINAL_PNG_BYTES) {
                val p = IntArray(targetEdge * targetEdge)
                scaled.getPixels(p, 0, targetEdge, 0, 0, targetEdge, targetEdge)
                pixels = p
                val hasAlpha = p.any { (it ushr 24) != 0xFF }
                detectedAlpha = hasAlpha
                if (!hasAlpha) {
                    scaled.setHasAlpha(false)
                    fastPng = tryNativePngEncodeRaw(scaled)
                }
                if (fastPng != null &&
                    fastPng.size > LiveryConstants.MAX_FINAL_PNG_BYTES &&
                    fastPng.size <= 2560 * 1024 &&
                    LiveryNativePng.isAvailable
                ) {
                    val qBytes = encodeBitmap6BitViaSkia(p, targetEdge, hasAlpha)
                    if (qBytes != null && qBytes.size <= LiveryConstants.MAX_FINAL_PNG_BYTES) {
                        fastPng = qBytes
                    }
                }
            }
            if (scaled !== decoded) {
                decoded.recycle()
            }
            if (!scaled.isRecycled) scaled.recycle()
            normalizedBitmap = null

            if (fastPng != null && fastPng.size <= LiveryConstants.MAX_FINAL_PNG_BYTES) {
                val readyPreview = preview256
                preview256 = null
                return Result(
                    bytes = fastPng,
                    width = targetEdge,
                    height = targetEdge,
                    previewBitmap = readyPreview,
                    optimizationSummary = buildSummary(srcW, raw.size, targetEdge, fastPng.size),
                )
            }

            val finalPixels = pixels ?: IntArray(targetEdge * targetEdge)
            val hasAlpha = detectedAlpha ?: finalPixels.any { (it ushr 24) != 0xFF }
            val (finalBytes, finalEdge) = compressToLimit(finalPixels, targetEdge, hasAlpha)
                ?: run {
                    preview256?.recycle()
                    return Result(error = "图片细节过于复杂，压缩后仍无法满足 2 MB 上限")
                }

            val summary = buildSummary(srcW, raw.size, finalEdge, finalBytes.size)
            val readyPreview = preview256
            preview256 = null
            return Result(
                bytes = finalBytes,
                width = finalEdge,
                height = finalEdge,
                previewBitmap = readyPreview,
                optimizationSummary = summary,
            )
        } catch (t: Throwable) {
            preview256?.recycle()
            normalizedBitmap?.recycle()
            if (!decoded.isRecycled) decoded.recycle()
            return Result(error = "处理图片失败: ${t.message}")
        }
    }

    private fun buildFastPreview256(raw: ByteArray, srcEdge: Int): Bitmap? {
        var sample = 1
        while (srcEdge / (sample * 2) >= 256) sample *= 2
        val sampled = BitmapFactory.decodeByteArray(
            raw,
            0,
            raw.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        if (sampled.width == 256 && sampled.height == 256) return sampled
        val out = sampled.scale(256, 256, true)
        if (out !== sampled) sampled.recycle()
        return out
    }

    private fun compressToLimit(pixels: IntArray, edge: Int, hasAlpha: Boolean): Pair<ByteArray, Int>? {
        val primary = tryTiersForEdge(pixels, edge, hasAlpha)
        if (primary != null) return primary to edge

        if (edge == 2048) {
            val down = downsample2x(pixels, 2048)
            val fallback = tryTiersForEdge(down, 1024, hasAlpha)
            if (fallback != null) return fallback to 1024
        }
        return null
    }

    /** 使用 Skia/libpng 原生 C++ 编码；若体积已满足 ≤2MB 立即返回，比纯 Kotlin 编码快 10-20 倍。 */
    private fun tryNativePngEncodeRaw(bmp: Bitmap): ByteArray? = try {
        ByteArrayOutputStream(256 * 1024).use { baos ->
            if (bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)) baos.toByteArray() else null
        }
    } catch (_: Throwable) {
        null
    }

    private fun encodeBitmap6BitViaSkia(srcPixels: IntArray, edge: Int, hasAlpha: Boolean): ByteArray? {
        val work = srcPixels.copyOf()
        if (!LiveryNativePng.quantize6Bit(work)) return null
        var qBmp: Bitmap? = null
        return try {
            qBmp = Bitmap.createBitmap(work, edge, edge, Bitmap.Config.ARGB_8888).apply {
                if (!hasAlpha) setHasAlpha(false)
            }
            tryNativePngEncodeRaw(qBmp)
        } catch (_: Throwable) {
            null
        } finally {
            qBmp?.recycle()
        }
    }

    private fun compressJpegToLimit(bmp: Bitmap, edge: Int): Pair<ByteArray, Int>? {
        fun tryEdge(target: Bitmap): ByteArray? {
            for (q in JPEG_QUALITIES) {
                val encoded = ByteArrayOutputStream(256 * 1024).use { baos ->
                    if (target.compress(Bitmap.CompressFormat.JPEG, q, baos)) baos.toByteArray() else null
                }
                if (encoded != null && encoded.size <= LiveryConstants.MAX_FINAL_PNG_BYTES) {
                    return encoded
                }
            }
            return null
        }

        tryEdge(bmp)?.let { return it to edge }
        if (edge == 2048) {
            val down = bmp.scale(1024, 1024, true)
            try {
                tryEdge(down)?.let { return it to 1024 }
            } finally {
                if (down !== bmp && !down.isRecycled) down.recycle()
            }
        }
        return null
    }

    private fun validateImageHeader(raw: ByteArray): ImageValidation {
        if (raw.size < 24) {
            return ImageValidation(error = "文件过小或损坏")
        }
        if (raw.size > LiveryConstants.MAX_PNG_BYTES) {
            return ImageValidation(error = "原图体积超过 32 MB 上限（当前 ${formatSize(raw.size)}）")
        }
        val isPng = isPngBytes(raw)
        val isJpeg = !isPng && isJpegBytes(raw)
        if (!isPng && !isJpeg) {
            return ImageValidation(error = "仅支持 PNG / JPG 图片（拒绝 WebP / TGA 等其他格式）")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) {
            return ImageValidation(error = "图片文件头损坏，无法解析图片尺寸")
        }
        if (srcW != srcH) {
            return ImageValidation(width = srcW, height = srcH, isJpeg = isJpeg, error = "图片比例必须为 1:1 正方形（当前为 ${srcW}×${srcH}）")
        }
        if (srcW < 256 || srcW > 8192) {
            return ImageValidation(width = srcW, height = srcH, isJpeg = isJpeg, error = "图片边长需在 256–8192 px 之间（当前为 ${srcW}×${srcH}）")
        }
        return ImageValidation(width = srcW, height = srcH, isJpeg = isJpeg, error = null)
    }

    private fun verifyPngBounds(encoded: ByteArray, edge: Int): Boolean {
        val verifyOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, verifyOpts)
        return verifyOpts.outWidth == edge && verifyOpts.outHeight == edge
    }

    private fun tryTiersForEdge(pixels: IntArray, edge: Int, hasAlpha: Boolean): ByteArray? {
        val limit = LiveryConstants.MAX_FINAL_PNG_BYTES

        // 阶梯 1（极速 C JNI）：Median-Cut 256 色 PNG-8 + Bayer 4×4 抖动 + zlib level 5，耗时 ~100ms
        val nativePng = LiveryNativePng.encodeFastPng8(pixels, edge, hasAlpha)
        if (nativePng != null && nativePng.size <= limit && verifyPngBounds(nativePng, edge)) {
            return nativePng
        }

        // 阶梯 2（JNI 不可用或单元测试兜底）：采样直方图 + Kotlin PNG-8（Deflater level 4 提速）
        val tierC = encodeIndexedPng8(pixels, edge, hasAlpha)
        if (tierC != null && tierC.size <= limit) return tierC

        return null
    }

    private fun downsample2x(src: IntArray, srcEdge: Int): IntArray {
        val dstEdge = srcEdge / 2
        val dst = IntArray(dstEdge * dstEdge)
        for (y in 0 until dstEdge) {
            val sy = y * 2
            val r0 = sy * srcEdge
            val r1 = (sy + 1) * srcEdge
            val dy = y * dstEdge
            for (x in 0 until dstEdge) {
                val sx = x * 2
                val c00 = src[r0 + sx]
                val c01 = src[r0 + sx + 1]
                val c10 = src[r1 + sx]
                val c11 = src[r1 + sx + 1]
                val a = ((c00 ushr 24) + (c01 ushr 24) + (c10 ushr 24) + (c11 ushr 24) + 2) ushr 2
                val r = (((c00 ushr 16) and 0xFF) + ((c01 ushr 16) and 0xFF) + ((c10 ushr 16) and 0xFF) + ((c11 ushr 16) and 0xFF) + 2) ushr 2
                val g = (((c00 ushr 8) and 0xFF) + ((c01 ushr 8) and 0xFF) + ((c10 ushr 8) and 0xFF) + ((c11 ushr 8) and 0xFF) + 2) ushr 2
                val b = ((c00 and 0xFF) + (c01 and 0xFF) + (c10 and 0xFF) + (c11 and 0xFF) + 2) ushr 2
                dst[dy + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return dst
    }

    // ── Median-Cut 256 色 PNG-8（PLTE + 可选 tRNS + 4×4 Bayer 抖动 + LUT 映射）──

    private class ColorBin(
        val r: Int,
        val g: Int,
        val b: Int,
        val a: Int,
        val weight: Int,
    )

    private class ColorBox(val bins: List<ColorBin>) {
        var rMin = 255; var rMax = 0
        var gMin = 255; var gMax = 0
        var bMin = 255; var bMax = 0
        var aMin = 255; var aMax = 0
        var totalWeight = 0

        init {
            for (bn in bins) {
                if (bn.r < rMin) rMin = bn.r
                if (bn.r > rMax) rMax = bn.r
                if (bn.g < gMin) gMin = bn.g
                if (bn.g > gMax) gMax = bn.g
                if (bn.b < bMin) bMin = bn.b
                if (bn.b > bMax) bMax = bn.b
                if (bn.a < aMin) aMin = bn.a
                if (bn.a > aMax) aMax = bn.a
                totalWeight += bn.weight
            }
        }

        fun spanScore(hasAlpha: Boolean): Int {
            val dr = rMax - rMin
            val dg = gMax - gMin
            val db = bMax - bMin
            val da = if (hasAlpha) (aMax - aMin) * 2 else 0
            return maxOf(dr, dg, db, da)
        }

        fun averageArgb(hasAlpha: Boolean): Int {
            var sr = 0L; var sg = 0L; var sb = 0L; var sa = 0L; var sw = 0L
            for (bn in bins) {
                val w = bn.weight.toLong()
                sr += bn.r * w
                sg += bn.g * w
                sb += bn.b * w
                sa += bn.a * w
                sw += w
            }
            if (sw <= 0L) return 0
            val a = if (hasAlpha) ((sa + sw / 2) / sw).toInt().coerceIn(0, 255) else 255
            val r = ((sr + sw / 2) / sw).toInt().coerceIn(0, 255)
            val g = ((sg + sw / 2) / sw).toInt().coerceIn(0, 255)
            val b = ((sb + sw / 2) / sw).toInt().coerceIn(0, 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun encodeIndexedPng8(pixels: IntArray, edge: Int, hasAlpha: Boolean): ByteArray? {
        val bucketSize = if (hasAlpha) 65536 else 32768
        val counts = IntArray(bucketSize)
        val sumR = LongArray(bucketSize)
        val sumG = LongArray(bucketSize)
        val sumB = LongArray(bucketSize)
        val sumA = LongArray(bucketSize)

        val step = if (edge > 1024) 2 else 1
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val a = c ushr 24
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val key = if (hasAlpha) {
                ((a ushr 4) shl 12) or ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            } else {
                ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
            }
            counts[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
            sumA[key] += a.toLong()
            i += step
        }

        val initialBins = ArrayList<ColorBin>(4096)
        for (key in 0 until bucketSize) {
            val w = counts[key]
            if (w <= 0) continue
            initialBins.add(
                ColorBin(
                    r = (sumR[key] / w).toInt().coerceIn(0, 255),
                    g = (sumG[key] / w).toInt().coerceIn(0, 255),
                    b = (sumB[key] / w).toInt().coerceIn(0, 255),
                    a = (sumA[key] / w).toInt().coerceIn(0, 255),
                    weight = w,
                ),
            )
        }
        if (initialBins.isEmpty()) return null

        val boxes = ArrayList<ColorBox>(256)
        boxes.add(ColorBox(initialBins))
        while (boxes.size < 256) {
            var bestIdx = -1
            var bestScore = -1L
            for (i in boxes.indices) {
                val bx = boxes[i]
                if (bx.bins.size <= 1) continue
                val span = bx.spanScore(hasAlpha)
                if (span <= 0) continue
                val score = span.toLong() * bx.totalWeight.toLong()
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val target = boxes.removeAt(bestIdx)
            val dr = target.rMax - target.rMin
            val dg = target.gMax - target.gMin
            val db = target.bMax - target.bMin
            val da = if (hasAlpha) (target.aMax - target.aMin) * 2 else -1
            val sorted = when {
                da >= dr && da >= dg && da >= db -> target.bins.sortedBy { it.a }
                dg >= dr && dg >= db -> target.bins.sortedBy { it.g }
                dr >= db -> target.bins.sortedBy { it.r }
                else -> target.bins.sortedBy { it.b }
            }
            val halfWeight = target.totalWeight / 2
            var acc = 0
            var split = 1
            while (split < sorted.size - 1) {
                acc += sorted[split - 1].weight
                if (acc >= halfWeight) break
                split++
            }
            boxes.add(ColorBox(sorted.subList(0, split)))
            boxes.add(ColorBox(sorted.subList(split, sorted.size)))
        }

        val palSize = boxes.size.coerceIn(1, 256)
        val palette = IntArray(palSize)
        val palR = IntArray(palSize)
        val palG = IntArray(palSize)
        val palB = IntArray(palSize)
        val palA = IntArray(palSize)
        for (i in 0 until palSize) {
            val argb = boxes[i].averageArgb(hasAlpha)
            palette[i] = argb
            palA[i] = argb ushr 24
            palR[i] = (argb ushr 16) and 0xFF
            palG[i] = (argb ushr 8) and 0xFF
            palB[i] = argb and 0xFF
        }

        // Memoized LUT：RGB555 (32K) 或 RGBA4444 (64K)，首次命中查表并缓存，避免每像素全调色板遍历。
        val lut = IntArray(bucketSize) { -1 }
        val rowBytes = edge
        val currRow = ByteArray(rowBytes)
        var prevRow = ByteArray(rowBytes)

        val idatBytes = encodeScanlinesToZlib(edge, rowBytesEstimate = rowBytes, compressionLevel = 4) { y, filterScratch ->
            val base = y * edge
            val bayerRow = (y and 3) * 4
            for (x in 0 until edge) {
                val p = pixels[base + x]
                val a = p ushr 24
                val dither = if (a > 0) (BAYER_4X4[bayerRow + (x and 3)] - 8) else 0
                val r = (((p ushr 16) and 0xFF) + dither).coerceIn(0, 255)
                val g = (((p ushr 8) and 0xFF) + dither).coerceIn(0, 255)
                val b = ((p and 0xFF) + dither).coerceIn(0, 255)

                val key = if (hasAlpha) {
                    ((a ushr 4) shl 12) or ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
                } else {
                    ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
                }
                var mapped = lut[key]
                if (mapped < 0) {
                    var best = 0
                    var bestDist = Long.MAX_VALUE
                    for (i in 0 until palSize) {
                        val dr = r - palR[i]
                        val dg = g - palG[i]
                        val db = b - palB[i]
                        val da = if (hasAlpha) (a - palA[i]) * 2 else 0
                        val dist = dr.toLong() * dr + dg.toLong() * dg + db.toLong() * db + da.toLong() * da
                        if (dist < bestDist) {
                            bestDist = dist
                            best = i
                            if (dist == 0L) break
                        }
                    }
                    lut[key] = best
                    mapped = best
                }
                currRow[x] = mapped.toByte()
            }
            val filterId = chooseBestRowFilter(currRow, prevRow, bpp = 1, filterScratch)
            currRow.copyInto(prevRow)
            filterId
        }

        val plte = ByteArray(palSize * 3)
        for (i in 0 until palSize) {
            val o = i * 3
            plte[o] = palR[i].toByte()
            plte[o + 1] = palG[i].toByte()
            plte[o + 2] = palB[i].toByte()
        }

        val out = ByteArrayOutputStream(idatBytes.size + 1024)
        out.write(PNG_SIG)
        writeChunk(out, "IHDR", buildIhdr(edge, edge, bitDepth = 8, colorType = 3))
        writeChunk(out, "PLTE", plte)
        if (hasAlpha) {
            val trns = ByteArray(palSize) { i -> palA[i].toByte() }
            writeChunk(out, "tRNS", trns)
        }
        writeChunk(out, "IDAT", idatBytes)
        writeChunk(out, "IEND", ByteArray(0))
        val encoded = out.toByteArray()
        if (!verifyPngBounds(encoded, edge)) return null
        return encoded
    }

    private fun encodeScanlinesToZlib(
        edge: Int,
        rowBytesEstimate: Int = edge * 4,
        compressionLevel: Int = Deflater.BEST_COMPRESSION,
        produceRow: (y: Int, outWithFilterByte: ByteArray) -> Int,
    ): ByteArray {
        val deflater = Deflater(compressionLevel)
        val out = ByteArrayOutputStream(edge * edge / 2)
        val zlibBuf = ByteArray(32768)
        // 根据首行真实长度按需复用 scratch；为了兼容 1/3/4 bpp，在 produceRow 里以最大值分配并切片。
        val rowBuf = ByteArray(rowBytesEstimate + 1)
        try {
            for (y in 0 until edge) {
                val actualLen = produceRow(y, rowBuf)
                deflater.setInput(rowBuf, 0, actualLen)
                while (!deflater.needsInput()) {
                    val n = deflater.deflate(zlibBuf)
                    if (n > 0) out.write(zlibBuf, 0, n)
                }
            }
            deflater.finish()
            while (!deflater.finished()) {
                val n = deflater.deflate(zlibBuf)
                if (n > 0) out.write(zlibBuf, 0, n) else break
            }
        } finally {
            deflater.end()
        }
        return out.toByteArray()
    }

    internal fun chooseBestRowFilter(
        curr: ByteArray,
        prev: ByteArray,
        bpp: Int,
        outWithFilterByte: ByteArray,
    ): Int {
        val n = curr.size
        // 单遍扫描同时计算 Filter 0 (None) / Filter 1 (Sub) / Filter 2 (Up) 的 SAD，减少 3 倍数组遍历。
        var sad0 = 0L
        var sad1 = 0L
        var sad2 = 0L
        for (i in 0 until n) {
            val raw = curr[i].toInt()
            val curVal = raw and 0xFF
            sad0 += abs(raw)
            val left = if (i >= bpp) (curr[i - bpp].toInt() and 0xFF) else 0
            sad1 += abs(((curVal - left) and 0xFF).toByte().toInt())
            val up = prev[i].toInt() and 0xFF
            sad2 += abs(((curVal - up) and 0xFF).toByte().toInt())
        }

        when {
            sad1 <= sad0 && sad1 <= sad2 -> {
                outWithFilterByte[0] = 1
                val limit = minOf(bpp, n)
                for (i in 0 until limit) {
                    outWithFilterByte[1 + i] = curr[i]
                }
                for (i in limit until n) {
                    outWithFilterByte[1 + i] = ((curr[i].toInt() and 0xFF) - (curr[i - bpp].toInt() and 0xFF)).toByte()
                }
            }
            sad2 <= sad0 -> {
                outWithFilterByte[0] = 2
                for (i in 0 until n) {
                    outWithFilterByte[1 + i] = ((curr[i].toInt() and 0xFF) - (prev[i].toInt() and 0xFF)).toByte()
                }
            }
            else -> {
                outWithFilterByte[0] = 0
                curr.copyInto(outWithFilterByte, destinationOffset = 1)
            }
        }
        return 1 + n
    }

    private fun buildIhdr(width: Int, height: Int, bitDepth: Int, colorType: Int): ByteArray =
        ByteBuffer.allocate(13).apply {
            putInt(width)
            putInt(height)
            put(bitDepth.toByte())
            put(colorType.toByte())
            put(0.toByte()) // compression
            put(0.toByte()) // filter
            put(0.toByte()) // interlace
        }.array()

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val lenBuf = ByteBuffer.allocate(4).putInt(data.size).array()
        out.write(lenBuf)
        out.write(typeBytes)
        if (data.isNotEmpty()) out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            if (data.isNotEmpty()) update(data)
        }.value.toInt()
        out.write(ByteBuffer.allocate(4).putInt(crc).array())
    }

    private fun buildSummary(srcW: Int, srcBytes: Int, finalEdge: Int, finalBytes: Int): String? {
        if (srcW == finalEdge && srcBytes <= LiveryConstants.MAX_FINAL_PNG_BYTES && finalBytes >= srcBytes) {
            return null
        }
        val dimChanged = srcW != finalEdge
        val sizeChanged = srcBytes > LiveryConstants.MAX_FINAL_PNG_BYTES || finalBytes < srcBytes
        return when {
            dimChanged && sizeChanged -> "已自动规范为 ${finalEdge}×${finalEdge} 并压缩至 ${formatSize(finalBytes)}"
            dimChanged -> "已自动规范尺寸为 ${finalEdge}×${finalEdge}"
            else -> "已自动压缩至 ${formatSize(finalBytes)}"
        }
    }

    private fun formatSize(bytes: Int): String =
        if (bytes >= 1024 * 1024) {
            String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        } else {
            "${((bytes + 1023) / 1024).coerceAtLeast(1)} KB"
        }
}
