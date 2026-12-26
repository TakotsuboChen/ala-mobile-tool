package tools.alamobile.mod.livery

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class LiveryHistoryMetaTest {

    companion object {
        private lateinit var zhRoot: JSONObject
        private lateinit var metaRoot: JSONObject

        @JvmStatic
        @BeforeClass
        fun loadAssets() {
            val assetsDir = listOf(
                File("src/main/assets"),
                File("app/src/main/assets"),
            ).first { File(it, "f1_history_meta.json").isFile }
            zhRoot = JSONObject(File(assetsDir, "f1_history_zh.json").readText(Charsets.UTF_8))
            val metaFile = File(assetsDir, "f1_history_meta.json")
            metaRoot = JSONObject(metaFile.readText(Charsets.UTF_8))
            metaFile.inputStream().use { LiveryHistoryCatalog.loadMetaFromStreamForTest(it) }
        }
    }

    @Test
    fun `f1_history_meta covers all constructors, drivers, and season engines with model names`() {
        val zhConstructors = zhRoot.getJSONObject("constructors")
        val zhDrivers = zhRoot.getJSONObject("drivers")
        val zhSeasons = zhRoot.getJSONObject("seasons")

        val metaConstructors = metaRoot.getJSONObject("constructors")
        val metaDrivers = metaRoot.getJSONObject("drivers")
        val metaEngines = metaRoot.getJSONObject("season_engines")

        assertEquals(zhConstructors.length(), metaConstructors.length())
        assertEquals(zhDrivers.length(), metaDrivers.length())

        val hexRegex = Regex("^#[0-9A-F]{6}$")
        val isoRegex = Regex("^[a-z]{2}(-[a-z]{2,3})?$")
        fun isPureAscii(s: String): Boolean = s.all { it.code in 0x20..0x7E }

        zhConstructors.keys().forEach { cid ->
            val arr = metaConstructors.optJSONArray(cid)
            assertNotNull("Missing constructor meta: $cid", arr)
            assertTrue("enName blank for $cid", arr!!.getString(0).isNotBlank())
            assertTrue("Non-ASCII enName for $cid: ${arr.getString(0)}", isPureAscii(arr.getString(0)))
            assertTrue("Invalid nat for $cid: ${arr.getString(1)}", isoRegex.matches(arr.getString(1)))
            assertTrue("Invalid primary hex for $cid: ${arr.getString(2)}", hexRegex.matches(arr.getString(2)))
            assertTrue("Invalid secondary hex for $cid: ${arr.getString(3)}", hexRegex.matches(arr.getString(3)))
        }

        zhDrivers.keys().forEach { did ->
            val arr = metaDrivers.optJSONArray(did)
            assertNotNull("Missing driver meta: $did", arr)
            val fn = arr!!.getString(0)
            val ln = arr.getString(1)
            val abbr = arr.getString(2)
            assertTrue("firstName blank for $did", fn.isNotBlank())
            assertTrue("Non-ASCII firstName for $did: $fn", isPureAscii(fn))
            assertFalse("firstName must be single token without space/dot/comma for $did: $fn", fn.any { it == ' ' || it == '.' || it == ',' })
            assertTrue("lastName blank for $did", ln.isNotBlank())
            assertTrue("Non-ASCII lastName for $did: $ln", isPureAscii(ln))
            assertFalse("lastName must be single token without space/dot/comma for $did: $ln", ln.any { it == ' ' || it == '.' || it == ',' })
            assertEquals("Full name must be strictly 2 parts for $did", 2, "$fn $ln".split(' ').size)
            assertEquals("shortName must be 3 chars for $did", 3, abbr.length)
            assertTrue("Non-ASCII shortName for $did: $abbr", isPureAscii(abbr))
            assertTrue("Invalid driver nat for $did: ${arr.getString(3)}", isoRegex.matches(arr.getString(3)))
        }

        zhSeasons.keys().forEach { yKey ->
            val yTeams = zhSeasons.getJSONObject(yKey)
            val yEngs = metaEngines.optJSONObject(yKey)
            assertNotNull("Missing season_engines for $yKey", yEngs)
            yTeams.keys().forEach { cid ->
                val eng = yEngs!!.optString(cid, "")
                assertTrue("Missing engine for $yKey/$cid", eng.isNotBlank())
                assertTrue("Non-ASCII engine for $yKey/$cid: $eng", isPureAscii(eng))
                assertTrue("Engine lacks specific model for $yKey/$cid: $eng", eng.contains(' ') || eng.any { it.isDigit() })
            }
        }

        // Verify diacritics were cleanly transliterated to pure ASCII & strict two-part names
        assertEquals("Perez", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "sergio-perez")!!.lastName)
        assertEquals("Hulkenberg", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "nico-hulkenberg")!!.lastName)
        assertEquals("Raikkonen", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "kimi-raikkonen")!!.lastName)
        assertEquals("Ryo", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "ryo-hirakawa")!!.firstName)
        assertEquals("Sainz", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "carlos-sainz-jr")!!.lastName)
        assertEquals("De-Vries", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "nyck-de-vries")!!.lastName)
        assertEquals("Juan-Pablo", LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "juan-pablo-montoya")!!.firstName)
    }

    @Test
    fun `2026 and 2023 teams resolve official English names, specific engines, nats, and colors`() {
        val ferrari2026 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2026, 11)
        assertNotNull(ferrari2026)
        assertEquals("Ferrari", ferrari2026!!.enName)
        assertEquals("Ferrari 067/6", ferrari2026.engineName)
        assertEquals("it", ferrari2026.nationality)
        assertEquals("#E80020", ferrari2026.primaryColor)

        val redBull2026 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_special", 2026, 12)
        assertNotNull(redBull2026)
        assertEquals("Red Bull Racing", redBull2026!!.enName)
        assertEquals("Red Bull Ford DM01", redBull2026.engineName)
        assertEquals("at", redBull2026.nationality)
        assertEquals("#3671C6", redBull2026.primaryColor)

        val aston2026 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2026, 13)
        assertEquals("Honda RA626H", aston2026!!.engineName)

        val audi2026 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2026, 18)
        assertEquals("Audi", audi2026!!.enName)
        assertEquals("Audi AFR 26 Hybrid", audi2026.engineName)
        assertEquals("#FF2D00", audi2026.primaryColor)

        val alfa2023 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2023, 9)
        assertEquals("Alfa Romeo", alfa2023!!.enName)
        assertEquals("Ferrari 066/10", alfa2023.engineName)
        assertEquals("ch", alfa2023.nationality)
        assertEquals("#C92D4B", alfa2023.primaryColor)

        val redBull2023 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2023, 2)
        assertEquals("Honda RBPTH001", redBull2023!!.engineName)

        // Non-2023/2026 without displayTeamId falls back to null (preserve user game config)
        assertNull(LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2004, 1, ""))
        val ferrari2004 = LiveryHistoryCatalog.resolveTeamGameMeta(null, "real_regular", 2004, 1, "ferrari")
        assertNotNull(ferrari2004)
        assertEquals("Ferrari", ferrari2004!!.enName)
        assertTrue(ferrari2004.engineName.startsWith("Ferrari "))

        // Fictional livery returns null
        assertNull(LiveryHistoryCatalog.resolveTeamGameMeta(null, "fictional", 2026, 11))
    }

    @Test
    fun `Zhou Guanyu keeps official ZHO abbreviation with familyFirst flag`() {
        val zhou = LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", "guanyu-zhou")
        assertNotNull(zhou)
        assertEquals("Guanyu", zhou!!.firstName)
        assertEquals("Zhou", zhou.lastName)
        assertEquals("ZHO", zhou.shortName)
        assertEquals("cn", zhou.nationality)
        assertTrue(zhou.familyFirst)

        val max = LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_special", "max-verstappen")
        assertNotNull(max)
        assertEquals("Max", max!!.firstName)
        assertEquals("Verstappen", max.lastName)
        assertEquals("VER", max.shortName)
        assertEquals("nl", max.nationality)
        assertFalse(max.familyFirst)

        // Fictional / missing driverId returns null
        assertNull(LiveryHistoryCatalog.resolveDriverGameMeta(null, "fictional", "guanyu-zhou"))
        assertNull(LiveryHistoryCatalog.resolveDriverGameMeta(null, "real_regular", ""))
    }

    @Test
    fun `buildMailboxSlotJson serializes stock override, real metadata, and fictional pass-through`() {
        val stockRec = EquippedSlotRecord(
            era = 1,
            teamId = 11,
            slotType = LiveryConstants.SLOT_LIVERY,
            carOrDriverId = 11,
            paintMetallic = 0,
            finishMatte = 0,
            itemId = "stock_1_11_livery",
            packId = "",
            packTitle = "原厂默认",
            itemVersion = 0L,
            blobRelPath = "",
            previewUrl = "",
            isStockOverride = true,
        )
        val stockJson = LiveryStore.buildMailboxSlotJson(null, stockRec)
        assertEquals("stock", stockJson.getString("mode"))
        assertFalse(stockJson.has("blob_rel"))
        assertFalse(stockJson.has("team_en_name"))

        val realLiveryRec = EquippedSlotRecord(
            era = 1,
            teamId = 11,
            slotType = LiveryConstants.SLOT_LIVERY,
            carOrDriverId = 11,
            paintMetallic = 1,
            finishMatte = 0,
            itemId = "item1",
            packId = "pack1",
            packTitle = "2026 常规涂装",
            itemVersion = 1L,
            blobRelPath = "liveries/blobs/item1.aliv",
            previewUrl = "",
            category = "real_regular",
            seasonYear = 2026,
        )
        val liveryJson = LiveryStore.buildMailboxSlotJson(null, realLiveryRec)
        assertEquals("custom", liveryJson.getString("mode"))
        assertEquals("Ferrari", liveryJson.getString("team_en_name"))
        assertEquals("Ferrari 067/6", liveryJson.getString("engine_name"))
        assertEquals("it", liveryJson.getString("team_nat"))
        assertEquals("#E80020", liveryJson.getString("primary_color"))

        val zhouHelmetRec = EquippedSlotRecord(
            era = 0,
            teamId = 9,
            slotType = LiveryConstants.SLOT_HELMET_2,
            carOrDriverId = 19,
            paintMetallic = 0,
            finishMatte = 0,
            itemId = "item2",
            packId = "pack2",
            packTitle = "2023 常规涂装",
            itemVersion = 1L,
            blobRelPath = "liveries/blobs/item2.aliv",
            previewUrl = "",
            driverId = "guanyu-zhou",
            driverName = "周冠宇",
            category = "real_regular",
            seasonYear = 2023,
        )
        val helmetJson = LiveryStore.buildMailboxSlotJson(null, zhouHelmetRec)
        assertEquals("Guanyu", helmetJson.getString("driver_first"))
        assertEquals("Zhou", helmetJson.getString("driver_last"))
        assertEquals("ZHO", helmetJson.getString("driver_short"))
        assertEquals("cn", helmetJson.getString("driver_nat"))
        assertEquals(1, helmetJson.getInt("driver_family_first"))

        val fictionalRec = realLiveryRec.copy(category = "fictional", seasonYear = null)
        val fictionalJson = LiveryStore.buildMailboxSlotJson(null, fictionalRec)
        assertEquals("custom", fictionalJson.getString("mode"))
        assertFalse(fictionalJson.has("team_en_name"))
        assertFalse(fictionalJson.has("primary_color"))
    }

    @Test
    fun `driverShortName extracts last name while keeping East Asian full names`() {
        assertEquals("维斯塔潘", LiveryConstants.driverShortName("马克斯·维斯塔潘"))
        assertEquals("勒克莱尔", LiveryConstants.driverShortName("夏尔·勒克莱尔"))
        assertEquals("皮亚斯特里", LiveryConstants.driverShortName("奥斯卡·皮亚斯特里"))
        assertEquals("阿尔本", LiveryConstants.driverShortName("亚历山大·阿尔本"))
        assertEquals("德·拉·罗萨", LiveryConstants.driverShortName("佩德罗·德·拉·罗萨"))
        assertEquals("迪·雷斯塔", LiveryConstants.driverShortName("保罗·迪·雷斯塔"))
        assertEquals("蒙托亚", LiveryConstants.driverShortName("胡安·帕布罗·蒙托亚"))
        assertEquals("周冠宇", LiveryConstants.driverShortName("周冠宇"))
        assertEquals("角田裕毅", LiveryConstants.driverShortName("角田裕毅"))
        assertEquals("小林可梦伟", LiveryConstants.driverShortName("小林可梦伟"))
        assertEquals("熊龙", LiveryConstants.driverShortName("熊龙"))
        assertEquals("Beltoise", LiveryConstants.driverShortName("Jean-Pierre Beltoise"))
        assertEquals("Villeneuve", LiveryConstants.driverShortName("Jacques Villeneuve, Sr."))

        assertEquals("维斯塔潘头盔", LiveryConstants.slotDisplayLabel(LiveryConstants.SLOT_HELMET_1, "马克斯·维斯塔潘"))
        assertEquals("周冠宇头盔", LiveryConstants.slotDisplayLabel(LiveryConstants.SLOT_HELMET_2, "周冠宇"))
        assertEquals("角田裕毅头盔", LiveryConstants.slotDisplayLabel(LiveryConstants.SLOT_HELMET_2, "角田裕毅"))
        assertEquals("二号车手头盔", LiveryConstants.slotDisplayLabel(LiveryConstants.SLOT_HELMET_2, ""))
    }
}
