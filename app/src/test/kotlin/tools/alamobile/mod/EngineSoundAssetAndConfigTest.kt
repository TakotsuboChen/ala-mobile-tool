package tools.alamobile.mod

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.util.CarCatalog
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EngineSoundAssetAndConfigTest {

    @Test
    fun `soundbank v3 is decoupled from module assets and vorbis table matches native loader contract`() {
        // Soundbank payload belongs in Ala Mobile Pro 8.1.0 Fix 2 APK, never in the Xposed module APK.
        val moduleAengCandidates = listOf(
            File("src/main/assets/f1_pu_banks.aeng"),
            File("app/src/main/assets/f1_pu_banks.aeng"),
        )
        assertFalse(
            "f1_pu_banks.aeng must NOT be embedded in module assets",
            moduleAengCandidates.any { it.exists() },
        )

        // When Fix 2 staging tree exists locally, validate the AENG v3 header contract & <200 MB ceiling.
        val fix2AengCandidates = listOf(
            File("../build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng"),
            File("build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng"),
        )
        fix2AengCandidates.firstOrNull { it.exists() }?.let { aengFile ->
            assertTrue("expected AENG <= 200 MB, got ${aengFile.length()}", aengFile.length() <= 200L * 1024L * 1024L)
            val hdr = ByteArray(24)
            FileInputStream(aengFile).use { fis ->
                var off = 0
                while (off < hdr.size) {
                    val n = fis.read(hdr, off, hdr.size - off)
                    assertTrue("short AENG header read at $off", n > 0)
                    off += n
                }
            }
            val buf = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { buf.get(it) }
            assertEquals("AENG", String(magic, Charsets.US_ASCII))
            assertEquals(3, buf.int) // version 3 (lossless PCM1/PCM2 & Vorbis stems + PU calibration)
            assertEquals(48000, buf.int)
            val numPu = buf.int
            val numEntries = buf.int
            val numMeta = buf.int
            assertEquals(10, numPu)
            assertEquals(10, numMeta)
            assertTrue("expected >= 180 stems across 10 PUs, got $numEntries", numEntries >= 180)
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
