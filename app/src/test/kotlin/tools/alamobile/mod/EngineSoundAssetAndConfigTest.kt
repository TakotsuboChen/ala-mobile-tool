package tools.alamobile.mod

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.util.CarCatalog
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EngineSoundAssetAndConfigTest {

    @Test
    fun `soundbank v4 is decoupled from module assets and vorbis table matches native loader contract`() {
        // Soundbank payload belongs in Ala Mobile Pro 8.1.0 Fix 2 APK, never in the Xposed module APK.
        val moduleAengCandidates = listOf(
            File("src/main/assets/f1_pu_banks.aeng"),
            File("app/src/main/assets/f1_pu_banks.aeng"),
        )
        assertFalse(
            "f1_pu_banks.aeng must NOT be embedded in module assets",
            moduleAengCandidates.any { it.exists() },
        )

        // When Fix 2 staging tree exists locally, validate the AENG v4 (FGR4) header + 10 PU TOCs & <200 MB ceiling.
        val fix2AengCandidates = listOf(
            File("../build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng"),
            File("build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng"),
        )
        fix2AengCandidates.firstOrNull { it.exists() }?.let { aengFile ->
            val fileLen = aengFile.length()
            assertTrue("expected AENG <= 200 MB, got $fileLen", fileLen <= 200L * 1024L * 1024L)
            RandomAccessFile(aengFile, "r").use { raf ->
                val hdr = ByteArray(24)
                raf.readFully(hdr)
                val buf = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4).also { buf.get(it) }
                assertEquals("AENG", String(magic, Charsets.US_ASCII))
                assertEquals(4, buf.int) // version 4 (FGR4 compiled FMOD Studio graphs)
                assertEquals(48000, buf.int)
                val numPu = buf.int
                buf.int // reserved0
                buf.int // reserved1
                assertEquals(10, numPu)

                val tocBytes = ByteArray(numPu * 64)
                raf.readFully(tocBytes)
                val tBuf = ByteBuffer.wrap(tocBytes).order(ByteOrder.LITTLE_ENDIAN)
                val tocEnd = 24L + numPu * 64L
                val blobMagic = ByteArray(4)
                for (pu in 0 until numPu) {
                    val blobOff = tBuf.long
                    val blobSz = tBuf.int.toLong() and 0xFFFF_FFFFL
                    tBuf.position(tBuf.position() + 52) // skip flags(4) + 4 floats(16) + label(32)
                    assertTrue("PU $pu blobOff=$blobOff < tocEnd=$tocEnd", blobOff >= tocEnd)
                    assertTrue("PU $pu blobSz=$blobSz too small", blobSz >= 96L)
                    assertTrue("PU $pu out of bounds ($blobOff + $blobSz > $fileLen)", blobOff + blobSz <= fileLen)
                    raf.seek(blobOff)
                    raf.readFully(blobMagic)
                    assertEquals("FGR4", String(blobMagic, Charsets.US_ASCII))
                }
            }
        }

        // Check FSB5 Vorbis setup lookup asset too (stays in module APK for external .bank decoding)
        val setupsCandidates = listOf(
            File("src/main/assets/fsb5_vorbis_setups.zbin"),
            File("app/src/main/assets/fsb5_vorbis_setups.zbin"),
        )
        val setupFile = setupsCandidates.firstOrNull { it.exists() }
            ?: error("fsb5_vorbis_setups.zbin not found")
        val sBytes = setupFile.readBytes()
        val sBuf = ByteBuffer.wrap(sBytes).order(ByteOrder.LITTLE_ENDIAN)
        val sMagic = ByteArray(4).also { sBuf.get(it) }
        assertEquals("F5VT", String(sMagic, Charsets.US_ASCII))
        assertTrue(sBuf.int >= 100)
    }

    @Test
    fun `external AC bank filenames map cleanly to car teams and eras`() {
        assertEquals(listOf(11), EngineSoundBankLoader.resolveTargetSlotsForFilename("sf26_china.bank"))
        assertEquals(listOf(10), EngineSoundBankLoader.resolveTargetSlotsForFilename("w17_melbourne.bank"))
        assertEquals(listOf(2), EngineSoundBankLoader.resolveTargetSlotsForFilename("rb19.bank"))
        assertEquals(listOf(-2026), EngineSoundBankLoader.resolveTargetSlotsForFilename("2026.bank"))
        assertEquals(listOf(-1), EngineSoundBankLoader.resolveTargetSlotsForFilename("default.bank"))
    }

    @Test
    fun `car catalog covers all 42 cars across 21 teams continuously`() {
        val ids = CarCatalog.all.map { it.carId }.sorted()
        assertEquals((0..41).toList(), ids)
        val teamBuckets = ids.map { it / 2 }.toSet()
        assertEquals((0..20).toSet(), teamBuckets)
    }

    @Test
    fun `modconfig defaults and json serialization preserve real engine sound toggle`() {
        assertTrue(ModConfig.DEFAULT_ENABLE_REAL_ENGINE_SOUND)
        val defaults = ModConfig.defaultSettingsPublic()
        assertTrue(defaults.enableRealEngineSound)

        val jsonEnabled = JSONObject(ModConfig.buildJson(defaults))
        assertTrue(jsonEnabled.getBoolean(ModConfig.KEY_ENABLE_REAL_ENGINE_SOUND))

        val disabled = defaults.copy(enableRealEngineSound = false)
        val jsonDisabled = JSONObject(ModConfig.buildJson(disabled))
        assertFalse(jsonDisabled.getBoolean(ModConfig.KEY_ENABLE_REAL_ENGINE_SOUND))
    }
}
