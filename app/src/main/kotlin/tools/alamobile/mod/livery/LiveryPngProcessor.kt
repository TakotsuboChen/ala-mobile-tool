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
 * 本地涂装 PNG 校验、自动归一化与 ≤2MB 分级压缩处理器。
 *
 * 硬性条件：PNG 魔数、1:1 正方形比例、边长 256..8192、输入体积 ≤32MB。
 * 统一规格：≤1024px 规范为 1024×1024，>1024px 规范为 2048×2048；
 * 若已满足目标尺寸且 ≤2MB 则无损直通，否则按“纯真彩 → 6/5bit 降熵 → Median-Cut 256 色 PNG-8
 * → 仅极端噪点降档至 1024×1024”阶梯压缩至 ≤2MB，并同步输出 256×256 预览图。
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

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val BAYER_4X4 = intArrayOf(
        0, 8, 2, 10,
        12, 4, 14, 6,
        3, 11, 1, 9,
        15, 7, 13, 5,
    )

    fun processUri(context: Context, uri: Uri): Result {
        val raw = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Throwable) {
            return Result(error = "无法读取所选文件: ${e.message}")
        } ?: return Result(error = "无法打开所选文件")
        return processBytes(raw)
    }

    fun processBytes(raw: ByteArray): Result {
        if (raw.size < 24) {
            return Result(error = "文件过小或损坏")
        }
        if (raw.size > LiveryConstants.MAX_PNG_BYTES) {
            return Result(error = "PNG 原图体积超过 32 MB 上限（当前 ${formatSize(raw.size)}）")
        }
        for (i in PNG_SIG.indices) {
            if (raw[i] != PNG_SIG[i]) {
                return Result(error = "仅支持标准 PNG 图片（拒绝 JPG / WebP / TGA 等格式）")
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) {
            return Result(error = "PNG 文件头损坏，无法解析图片尺寸")
        }
        if (srcW != srcH) {
            return Result(
                width = srcW,
                height = srcH,
                error = "图片比例必须为 1:1 正方形（当前为 ${srcW}×${srcH}）",
            )
        }
        if (srcW < 256 || srcW > 8192) {
            return Result(
                width = srcW,
                height = srcH,
                error = "图片边长需在 256–8192 px 之间（当前为 ${srcW}×${srcH}）",
            )
        }

        val targetEdge = if (srcW <= 1024) 1024 else 2048

        // 快速无损直通：已为标准 1024/2048 且 ≤2MB 时保留原文件字节，仅抽样生成 256×256 缩略图。
        if (srcW == targetEdge && raw.size <= LiveryConstants.MAX_FINAL_PNG_BYTES) {
            val preview = buildFastPreview256(raw, srcW)
                ?: return Result(error = "PNG 像素解码失败，请检查文件是否完整")
            return Result(
                bytes = raw,
                width = srcW,
                height = srcH,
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
        ) ?: return Result(error = "PNG 像素解码失败，请检查图片是否损坏")

        var normalizedBitmap: Bitmap? = null
        var preview256: Bitmap? = null
        try {
            val scaled = if (decoded.width != targetEdge || decoded.height != targetEdge) {
                decoded.scale(targetEdge, targetEdge, true)
            } else {
                decoded
            }
            normalizedBitmap = scaled
            preview256 = scaled.scale(256, 256, true)

            // 先直接调用 Skia 原生 C++ PNG 编码（免去 16MB IntArray 分配与 419 万像素循环）；
            // 仅当超 2MB 上限时才扫一次 Alpha 决定是否可原生剥 Alpha 重编，最后再落 Kotlin 压缩。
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
                    preview256.recycle()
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
            return Result(error = "处理 PNG 图片失败: ${t.message}")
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

    private fun tryTiersForEdge(pixels: IntArray, edge: Int, hasAlpha: Boolean): ByteArray? {
        val limit = LiveryConstants.MAX_FINAL_PNG_BYTES
        val retryBestThreshold = limit + 256 * 1024

        // 阶梯 A：纯真彩无损重编码（先用 level 6 快速试压，仅逼近阈值时升 BEST_COMPRESSION）
        val tierA = encodeTruecolorPng(pixels, edge, hasAlpha, Deflater.DEFAULT_COMPRESSION)
        if (tierA.size <= limit) return tierA
        if (tierA.size <= retryBestThreshold) {
            val tierABest = encodeTruecolorPng(pixels, edge, hasAlpha, Deflater.BEST_COMPRESSION)
            if (tierABest.size <= limit) return tierABest
        }

        // 阶梯 B：轻量通道量化（6-bit 再 5-bit）保留完整 Alpha
        val q6 = quantizeChannels(pixels, shift = 2)
        val tierB6 = encodeTruecolorPng(q6, edge, hasAlpha, Deflater.DEFAULT_COMPRESSION)
        if (tierB6.size <= limit) return tierB6
        if (tierB6.size <= retryBestThreshold) {
            val tierB6Best = encodeTruecolorPng(q6, edge, hasAlpha, Deflater.BEST_COMPRESSION)
            if (tierB6Best.size <= limit) return tierB6Best
        }

        val q5 = quantizeChannels(pixels, shift = 3)
        val tierB5 = encodeTruecolorPng(q5, edge, hasAlpha, Deflater.DEFAULT_COMPRESSION)
        if (tierB5.size <= limit) return tierB5
        if (tierB5.size <= retryBestThreshold) {
            val tierB5Best = encodeTruecolorPng(q5, edge, hasAlpha, Deflater.BEST_COMPRESSION)
            if (tierB5Best.size <= limit) return tierB5Best
        }

        // 阶梯 C：Median-Cut 256 色调色板 + 4×4 Bayer 有序抖动 PNG-8
        val tierC = encodeIndexedPng8(pixels, edge, hasAlpha)
        if (tierC != null && tierC.size <= limit) return tierC

        return null
    }

    private fun quantizeChannels(pixels: IntArray, shift: Int): IntArray {
        val mask = (0xFF shl shift) and 0xFF
        val lowShift = 8 - shift
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c ushr 24
            val r0 = (c ushr 16) and 0xFF
            val g0 = (c ushr 8) and 0xFF
            val b0 = c and 0xFF
            val r = (r0 and mask) or (r0 ushr lowShift)
            val g = (g0 and mask) or (g0 ushr lowShift)
            val b = (b0 and mask) or (b0 ushr lowShift)
            out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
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

    // ── Truecolor PNG 编码器（ColorType 2 RGB24 / ColorType 6 RGBA32，流式自适应滤波器）──

    private fun encodeTruecolorPng(
        pixels: IntArray,
        edge: Int,
        hasAlpha: Boolean,
        compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
    ): ByteArray {
        val bpp = if (hasAlpha) 4 else 3
        val colorType = if (hasAlpha) 6 else 2
        val rowBytes = edge * bpp
        val currRow = ByteArray(rowBytes)
        var prevRow = ByteArray(rowBytes)

        val idatStream = encodeScanlinesToZlib(edge, rowBytesEstimate = rowBytes, compressionLevel = compressionLevel) { y, filterScratch ->
            val base = y * edge
            if (hasAlpha) {
                for (x in 0 until edge) {
                    val p = pixels[base + x]
                    val o = x * 4
                    currRow[o] = ((p ushr 16) and 0xFF).toByte()
                    currRow[o + 1] = ((p ushr 8) and 0xFF).toByte()
                    currRow[o + 2] = (p and 0xFF).toByte()
                    currRow[o + 3] = ((p ushr 24) and 0xFF).toByte()
                }
            } else {
                for (x in 0 until edge) {
                    val p = pixels[base + x]
                    val o = x * 3
                    currRow[o] = ((p ushr 16) and 0xFF).toByte()
                    currRow[o + 1] = ((p ushr 8) and 0xFF).toByte()
                    currRow[o + 2] = (p and 0xFF).toByte()
                }
            }
            val filterLen = chooseBestRowFilter(currRow, prevRow, bpp, filterScratch)
            val tmp = prevRow
            prevRow = currRow.copyInto(tmp)
            filterLen
        }

        val out = ByteArrayOutputStream(idatStream.size + 128)
        out.write(PNG_SIG)
        writeChunk(out, "IHDR", buildIhdr(edge, edge, bitDepth = 8, colorType = colorType))
        writeChunk(out, "IDAT", idatStream)
        writeChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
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

        for (c in pixels) {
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

        val idatBytes = encodeScanlinesToZlib(edge, rowBytesEstimate = rowBytes, compressionLevel = Deflater.BEST_COMPRESSION) { y, filterScratch ->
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

        val verifyOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, verifyOpts)
        if (verifyOpts.outWidth != edge || verifyOpts.outHeight != edge) {
            return null
        }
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
