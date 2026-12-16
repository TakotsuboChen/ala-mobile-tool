package tools.alamobile.mod

import android.content.Context
import tools.alamobile.mod.util.Logger
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/**
 * 异步加载双轨真实 F1 声库至 native：
 *  1) 从模块 APK 加载 `assets/fsb5_vorbis_setups.zbin`（FMOD FSB5 Vorbis 解码词典）；
 *  2) 从共生体游戏包（`Ala Mobile Pro 8.1.0 Fix 2`）加载 `assets/f1_pu_banks.aeng`
 *     （10 大 2023/2026 动力单元真车声浪 AENG v3 包，独立存放于游戏 APK 以避免膨胀模块）；
 *  3) 自动扫描 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/`
 *     下的神力科莎 FMOD `.bank` 声库与可选 `GUIDs.txt`，按车队/年份/全局覆写实机声浪。
 */
object EngineSoundBankLoader {

    private const val TAG = "AlaMobileTool"
    private const val ASSET_SETUPS_PATH = "assets/fsb5_vorbis_setups.zbin"
    private const val GAME_ASSET_BANK_NAME = "f1_pu_banks.aeng"
    private const val MAX_BUILTIN_BANK_BYTES = 220L * 1024L * 1024L
    private const val MAX_EXTERNAL_BANK_BYTES = 96 * 1024 * 1024

    private val loadStarted = AtomicBoolean(false)
    @Volatile
    private var loaded = false

    fun loadAsync(context: Context?) {
        if (loaded || !loadStarted.compareAndSet(false, true)) return
        val appCtx = context?.applicationContext ?: context
        Thread({
            try {
                if (loadSync(appCtx)) {
                    loaded = true
                } else {
                    loadStarted.set(false)
                }
            } catch (e: Throwable) {
                Logger.e(TAG, "EngineSoundBankLoader failed: ${e.message}", e)
                loadStarted.set(false)
            }
        }, "AlaEngineBankLoader").apply {
            isDaemon = true
            start()
        }
    }

    private fun loadSync(context: Context?): Boolean {
        if (!NativeBridge.isAvailable) {
            Logger.w(TAG, "EngineSoundBankLoader: NativeBridge unavailable")
            return false
        }

        // 1. 从模块 APK 加载 FSB5 Vorbis setup 词典（使外部 AC .bank 可直解）
        val setupBytes = readModuleAssetBytes(context, ASSET_SETUPS_PATH, 200_000)
        if (setupBytes != null) {
            val sBuf = ByteBuffer.allocateDirect(setupBytes.size).apply {
                put(setupBytes)
                flip()
            }
            val setupsOk = NativeBridge.loadFsb5VorbisSetups(sBuf, setupBytes.size)
            Logger.i(TAG, "EngineSoundBankLoader: loaded fsb5_vorbis_setups (${setupBytes.size} B) ok=$setupsOk")
        } else {
            Logger.w(TAG, "EngineSoundBankLoader: optional $ASSET_SETUPS_PATH missing")
        }

        // 2. 从游戏 APK 优先以 AssetManager.openFd + read-only mmap 零拷贝映射 10-PU AENG 声库
        //    若资产被压缩则回退至 DirectByteBuffer 流式读取
        val builtinOk = loadBuiltinAengBank(context)

        // 3. 扫描外部神力科莎 .bank 声库目录（支持免 Root 放在 Android/media/<包名>/engine_sounds/）
        val acCount = scanAndRegisterExternalAcBanks(context)
        Logger.i(TAG, "EngineSoundBankLoader: registered $acCount external AC .bank override(s)")
        return builtinOk || acCount > 0
    }

    private fun scanAndRegisterExternalAcBanks(context: Context?): Int {
        val dirs = linkedSetOf<File>()
        if (context != null) {
            runCatching { File(Logger.gameMediaDir(context), "engine_sounds") }.getOrNull()?.let { dirs.add(it) }
            context.getExternalFilesDir(null)?.let { dirs.add(File(it, "engine_sounds")) }
        }
        dirs.add(File("/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds"))

        var count = 0
        val seenPaths = hashSetOf<String>()
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".bank", ignoreCase = true) } ?: continue
            val globalGuids = readTextIfSmall(File(dir, "GUIDs.txt"))
            for (f in files.sortedBy { it.name }) {
                val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                if (!seenPaths.add(canon)) continue
                if (f.name.endsWith(".strings.bank", ignoreCase = true) ||
                    f.name.equals("Master.bank", ignoreCase = true) ||
                    f.name.equals("Master Bank.bank", ignoreCase = true)
                ) {
                    continue
                }
                val size = f.length()
                if (size < 64 || size > MAX_EXTERNAL_BANK_BYTES) {
                    Logger.w(TAG, "Skip oversized/invalid .bank: ${f.name} ($size B)")
                    continue
                }
                val slots = resolveTargetSlotsForFilename(f.name)
                if (slots.isEmpty()) {
                    Logger.w(TAG, "Skip unrecognized .bank filename '${f.name}' (use default.bank, 2023.bank, 2026.bank, car_<id>.bank, or <team>.bank)")
                    continue
                }
                val raw = runCatching { f.readBytes() }.getOrNull() ?: continue
                val siblingGuids = readTextIfSmall(File(dir, f.nameWithoutExtension + ".GUIDs.txt"))
                    ?: readTextIfSmall(File(dir, f.name + ".GUIDs.txt"))
                    ?: globalGuids
                val dBuf = ByteBuffer.allocateDirect(raw.size).apply {
                    put(raw)
                    flip()
                }
                for (slot in slots) {
                    if (NativeBridge.registerExternalAcBank(slot, dBuf, raw.size, siblingGuids, f.name)) {
                        count++
                    }
                }
            }
        }
        return count
    }

    internal fun resolveTargetSlotsForFilename(fileName: String): List<Int> {
        val base = fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
        // 1. Exact carId alias: car_22.bank -> team 11
        Regex("""(?:^|_)car_(\d+)(?:$|_)""").find(base)?.let { m ->
            val cid = m.groupValues[1].toIntOrNull()
            if (cid != null && cid in 0..41) return listOf(cid / 2)
        }
        // 2. Era-specific & generic year override (e.g., 2026.bank, rss_formula_2026.bank)
        if (base == "default") return listOf(-1)
        if (base == "2023" || base == "era_2023" || base == "ground_effect") return listOf(-2023)
        if (base == "2026" || base == "era_2026" || base == "active_aero") return listOf(-2026)

        // 3. Explicit 2023/2026 chassis & team matches (teamIdx 0..20 matching g_team_profiles[])
        val matched = linkedSetOf<Int>()
        val aliases: List<Pair<List<String>, List<Int>>> = listOf(
            // 2023 (0..9)
            listOf("2023_mercedes", "w14", "pu23_mercedes") to listOf(0),
            listOf("2023_ferrari", "sf23", "sf-23", "pu23_ferrari") to listOf(1),
            listOf("2023_redbull", "rb19", "pu23_honda") to listOf(2),
            listOf("2023_aston", "amr23") to listOf(3),
            listOf("2023_williams", "fw45") to listOf(4),
            listOf("2023_mclaren", "mcl60") to listOf(5),
            listOf("2023_alpine", "a523", "pu23_renault", "renault") to listOf(6),
            listOf("2023_alphatauri", "at04", "alphatauri") to listOf(7),
            listOf("2023_haas", "vf23", "vf-23") to listOf(8),
            listOf("2023_alfa", "c43", "alfaromeo") to listOf(9),
            // 2026 (10..20)
            listOf("2026_mercedes", "w17", "pu26_mercedes") to listOf(10),
            listOf("2026_ferrari", "sf26", "sf-26", "pu26_ferrari") to listOf(11),
            listOf("2026_redbull", "rb22", "pu26_redbull", "redbull_ford", "dm01") to listOf(12),
            listOf("2026_aston", "amr26", "pu26_honda", "ra626h") to listOf(13),
            listOf("2026_williams", "fw48") to listOf(14),
            listOf("2026_mclaren", "mcl40") to listOf(15),
            listOf("2026_alpine", "a526") to listOf(16),
            listOf("2026_vcarb", "vcarb", "vcarb03") to listOf(17),
            listOf("2026_audi", "r26", "audi", "pu26_audi", "afr26") to listOf(18),
            listOf("2026_haas", "vf26", "vf-26") to listOf(19),
            listOf("2026_cadillac", "mac26", "mac-26", "cadillac") to listOf(20),
            // Manufacturer-wide convenience shortcuts (override both eras unless prefixed)
            listOf("ferrari") to listOf(1, 8, 9, 11, 19, 20),
            listOf("mercedes") to listOf(0, 3, 4, 5, 10, 14, 15, 16),
            listOf("redbull") to listOf(2, 7, 12, 17),
            listOf("honda") to listOf(2, 7, 13),
            listOf("mclaren") to listOf(5, 15),
            listOf("aston") to listOf(3, 13),
            listOf("williams") to listOf(4, 14),
            listOf("alpine") to listOf(6, 16),
            listOf("haas") to listOf(8, 19),
        )
        for ((keys, slots) in aliases) {
            if (keys.any { k -> base.contains(k) }) {
                matched.addAll(slots)
                if (keys.first().startsWith("202") || keys.first().startsWith("pu")) {
                    return matched.toList()
                }
            }
        }
        if (matched.isNotEmpty()) return matched.toList()
        if (base.contains("2026") || base.contains("f1_26") || base.contains("f1-26")) return listOf(-2026)
        if (base.contains("2023") || base.contains("f1_23") || base.contains("f1-23")) return listOf(-2023)
        return emptyList()
    }

    private fun readTextIfSmall(f: File): String? {
        if (!f.isFile || f.length() > 4 * 1024 * 1024) return null
        return runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun loadBuiltinAengBank(context: Context?): Boolean {
        val overrideFiles = buildList {
            if (context != null) {
                runCatching { File(Logger.gameMediaDir(context), "engine_sounds/$GAME_ASSET_BANK_NAME") }
                    .getOrNull()?.let(::add)
            }
            add(File("/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/$GAME_ASSET_BANK_NAME"))
        }
        for (file in overrideFiles) {
            if (file.isFile && file.length() in 64L..MAX_BUILTIN_BANK_BYTES) {
                val ok = NativeBridge.loadEngineSoundBankFile(file.absolutePath, 0L, file.length())
                Logger.i(TAG, "EngineSoundBankLoader: mmapped media $GAME_ASSET_BANK_NAME (${file.length()} B) ok=$ok")
                if (ok) return true
            }
        }

        val sourceApk = context?.applicationInfo?.sourceDir
        if (context != null && !sourceApk.isNullOrEmpty()) {
            try {
                context.assets.openFd(GAME_ASSET_BANK_NAME).use { afd ->
                    val len = afd.length
                    if (len in 64L..MAX_BUILTIN_BANK_BYTES) {
                        val ok = NativeBridge.loadEngineSoundBankFile(sourceApk, afd.startOffset, len)
                        Logger.i(
                            TAG,
                            "EngineSoundBankLoader: mmapped game $GAME_ASSET_BANK_NAME ($len B @ off=${afd.startOffset}) ok=$ok"
                        )
                        if (ok) return true
                    }
                }
            } catch (e: Throwable) {
                Logger.w(TAG, "EngineSoundBankLoader: openFd($GAME_ASSET_BANK_NAME) skipped: ${e.message}")
            }
        }

        val bBuf = readGameAssetDirectBuffer(context, GAME_ASSET_BANK_NAME)
        if (bBuf != null) {
            val sz = bBuf.remaining()
            return NativeBridge.loadEngineSoundBank(bBuf, sz).also { ok ->
                Logger.i(TAG, "EngineSoundBankLoader: registered buffered $GAME_ASSET_BANK_NAME ($sz B) ok=$ok")
            }
        }
        Logger.w(TAG, "EngineSoundBankLoader: game assets/$GAME_ASSET_BANK_NAME not found (external .bank only)")
        return false
    }

    private fun readGameAssetDirectBuffer(context: Context?, entryName: String): ByteBuffer? {
        val apkEntryPath = "assets/$entryName"
        val sourceApk = context?.applicationInfo?.sourceDir
        if (!sourceApk.isNullOrEmpty()) {
            try {
                ZipFile(sourceApk).use { zf ->
                    val entry = zf.getEntry(apkEntryPath)
                    if (entry != null && entry.size in 64L..MAX_BUILTIN_BANK_BYTES) {
                        val direct = ByteBuffer.allocateDirect(entry.size.toInt())
                        zf.getInputStream(entry).use { stream -> copyToDirectBuffer(stream, direct) }
                        direct.flip()
                        return direct
                    }
                }
            } catch (e: Throwable) {
                Logger.w(TAG, "EngineSoundBankLoader: game ZipFile read failed ($sourceApk/$apkEntryPath): ${e.message}")
            }
        }

        if (context != null) {
            try {
                context.assets.open(entryName).use { stream ->
                    val bytes = readAll(stream, 4 * 1024 * 1024)
                    if (bytes.size in 64..MAX_BUILTIN_BANK_BYTES.toInt()) {
                        return ByteBuffer.allocateDirect(bytes.size).apply {
                            put(bytes)
                            flip()
                        }
                    }
                }
            } catch (e: Throwable) {
                Logger.w(TAG, "EngineSoundBankLoader: game AssetManager read failed ($entryName): ${e.message}")
            }
        }

        val overrideFiles = buildList {
            if (context != null) {
                runCatching { File(Logger.gameMediaDir(context), "engine_sounds/$entryName") }.getOrNull()?.let(::add)
            }
            add(File("/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/$entryName"))
        }
        for (file in overrideFiles) {
            if (file.isFile && file.length() in 64L..MAX_BUILTIN_BANK_BYTES) {
                try {
                    val direct = ByteBuffer.allocateDirect(file.length().toInt())
                    FileInputStream(file).use { stream -> copyToDirectBuffer(stream, direct) }
                    direct.flip()
                    return direct
                } catch (e: Throwable) {
                    Logger.w(TAG, "EngineSoundBankLoader: media bank read failed (${file.absolutePath}): ${e.message}")
                }
            }
        }
        return null
    }

    private fun copyToDirectBuffer(input: InputStream, direct: ByteBuffer) {
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            val take = minOf(n, direct.remaining())
            if (take <= 0) break
            direct.put(buf, 0, take)
        }
    }

    private fun readModuleAssetBytes(context: Context?, entryPath: String, hintSize: Int): ByteArray? {
        val apkPath = if (context != null) {
            NativeBridge.resolveModuleApkPath(context)
        } else {
            NativeBridge.moduleApkPathHint
        }
        if (apkPath != null) {
            try {
                ZipFile(apkPath).use { zf ->
                    val entry = zf.getEntry(entryPath)
                    if (entry != null) {
                        zf.getInputStream(entry).use { return readAll(it, entry.size.toInt()) }
                    }
                }
            } catch (e: Throwable) {
                Logger.w(TAG, "EngineSoundBankLoader: ZipFile read failed ($apkPath/$entryPath): ${e.message}")
            }
        }
        return try {
            val stream = EngineSoundBankLoader::class.java.classLoader
                ?.getResourceAsStream(entryPath) ?: return null
            stream.use { readAll(it, hintSize) }
        } catch (e: Throwable) {
            Logger.w(TAG, "EngineSoundBankLoader: ClassLoader stream failed ($entryPath): ${e.message}")
            null
        }
    }

    private fun readAll(input: InputStream, hintSize: Int): ByteArray {
        val baos = ByteArrayOutputStream(if (hintSize > 0) hintSize else 65536)
        val buf = ByteArray(16384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }
}
