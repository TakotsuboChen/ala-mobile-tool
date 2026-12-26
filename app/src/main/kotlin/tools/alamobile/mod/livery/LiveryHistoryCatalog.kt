package tools.alamobile.mod.livery

import android.content.Context
import org.json.JSONObject
import java.io.InputStream

/**
 * 1950–2026 F1 历年参赛车队与车手官方字典：
 * - 中文名称与历年阵容：`assets/f1_history_zh.json`（与服务端 `constant/f1_history_zh.json` 同源）
 * - 英文名称、国籍 ISO2、逐赛季具体引擎型号、官方车队主副色与车手 3 字母简写：`assets/f1_history_meta.json`
 *   （来源：f1db v2026.23.0 CC-BY 4.0 + FastF1 官方广播配色）
 */
object LiveryHistoryCatalog {

    data class Entry(val id: String, val name: String)

    data class TeamGameMeta(
        val constructorId: String,
        val enName: String,
        val engineName: String,
        val nationality: String,
        val primaryColor: String,
        val secondaryColor: String,
    )

    data class DriverGameMeta(
        val driverId: String,
        val firstName: String,
        val lastName: String,
        val shortName: String,
        val nationality: String,
        val familyFirst: Boolean = false,
    )

    private data class ConstructorMetaRaw(
        val enName: String,
        val nationality: String,
        val primaryColor: String,
        val secondaryColor: String,
    )

    @Volatile
    private var loaded = false
    private var constructors: Map<String, String> = emptyMap()
    private var drivers: Map<String, String> = emptyMap()
    private var seasons: Map<Int, Map<String, List<String>>> = emptyMap()

    @Volatile
    private var metaLoaded = false
    private var constructorMeta: Map<String, ConstructorMetaRaw> = emptyMap()
    private var driverMeta: Map<String, DriverGameMeta> = emptyMap()
    private var seasonEngines: Map<Int, Map<String, String>> = emptyMap()
    private var seasonColors: Map<Int, Map<String, Pair<String, String>>> = emptyMap()
    private var seasonNats: Map<Int, Map<String, String>> = emptyMap()

    /** 游戏模型车队 ID (0..20) → 2023/2026 对应 f1db constructorId。 */
    private val MODEL_TEAM_TO_CONSTRUCTOR_ID = mapOf(
        // 2023 Ground Effect (era 0)
        0 to "mercedes",
        1 to "ferrari",
        2 to "red-bull",
        3 to "aston-martin",
        4 to "williams",
        5 to "mclaren",
        6 to "alpine",
        7 to "alphatauri",
        8 to "haas",
        9 to "alfa-romeo",
        // 2026 Active Aero (era 1)
        10 to "mercedes",
        11 to "ferrari",
        12 to "red-bull",
        13 to "aston-martin",
        14 to "williams",
        15 to "mclaren",
        16 to "alpine",
        17 to "racing-bulls",
        18 to "audi",
        19 to "haas",
        20 to "cadillac",
    )

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val raw = context.assets.open("f1_history_zh.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(raw)
                val cObj = root.optJSONObject("constructors") ?: JSONObject()
                val cMap = HashMap<String, String>(cObj.length())
                cObj.keys().forEach { k -> cMap[k] = cObj.optString(k, k) }

                val dObj = root.optJSONObject("drivers") ?: JSONObject()
                val dMap = HashMap<String, String>(dObj.length())
                dObj.keys().forEach { k -> dMap[k] = dObj.optString(k, k) }

                val sObj = root.optJSONObject("seasons") ?: JSONObject()
                val sMap = HashMap<Int, Map<String, List<String>>>(sObj.length())
                sObj.keys().forEach { yKey ->
                    val year = yKey.toIntOrNull() ?: return@forEach
                    val tObj = sObj.optJSONObject(yKey) ?: return@forEach
                    val tMap = HashMap<String, List<String>>(tObj.length())
                    tObj.keys().forEach { cid ->
                        val arr = tObj.optJSONArray(cid) ?: return@forEach
                        val list = ArrayList<String>(arr.length())
                        for (i in 0 until arr.length()) {
                            arr.optString(i, "").takeIf { it.isNotBlank() }?.let(list::add)
                        }
                        tMap[cid] = list
                    }
                    sMap[year] = tMap
                }

                constructors = cMap
                drivers = dMap
                seasons = sMap
                loaded = true
            }
        }
    }

    fun ensureMetaLoaded(context: Context) {
        if (metaLoaded) return
        synchronized(this) {
            if (metaLoaded) return
            runCatching {
                context.assets.open("f1_history_meta.json").use { stream ->
                    loadMetaFromStreamLocked(stream)
                }
            }
        }
    }

    internal fun loadMetaFromStreamForTest(stream: InputStream) {
        synchronized(this) {
            loadMetaFromStreamLocked(stream)
        }
    }

    private fun loadMetaFromStreamLocked(stream: InputStream) {
        val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(raw)

        val cObj = root.optJSONObject("constructors") ?: JSONObject()
        val cMap = HashMap<String, ConstructorMetaRaw>(cObj.length())
        cObj.keys().forEach { cid ->
            val arr = cObj.optJSONArray(cid) ?: return@forEach
            if (arr.length() >= 4) {
                cMap[cid] = ConstructorMetaRaw(
                    enName = arr.optString(0, ""),
                    nationality = arr.optString(1, ""),
                    primaryColor = arr.optString(2, ""),
                    secondaryColor = arr.optString(3, ""),
                )
            }
        }

        val dObj = root.optJSONObject("drivers") ?: JSONObject()
        val dMap = HashMap<String, DriverGameMeta>(dObj.length())
        dObj.keys().forEach { did ->
            val arr = dObj.optJSONArray(did) ?: return@forEach
            if (arr.length() >= 4) {
                dMap[did] = DriverGameMeta(
                    driverId = did,
                    firstName = arr.optString(0, ""),
                    lastName = arr.optString(1, ""),
                    shortName = arr.optString(2, ""),
                    nationality = arr.optString(3, ""),
                    familyFirst = arr.length() >= 5 && arr.optInt(4, 0) != 0,
                )
            }
        }

        val seObj = root.optJSONObject("season_engines") ?: JSONObject()
        val seMap = HashMap<Int, Map<String, String>>(seObj.length())
        seObj.keys().forEach { yKey ->
            val year = yKey.toIntOrNull() ?: return@forEach
            val tObj = seObj.optJSONObject(yKey) ?: return@forEach
            val tMap = HashMap<String, String>(tObj.length())
            tObj.keys().forEach { cid ->
                val eng = tObj.optString(cid, "")
                if (eng.isNotBlank()) tMap[cid] = eng
            }
            seMap[year] = tMap
        }

        val scObj = root.optJSONObject("season_colors") ?: JSONObject()
        val scMap = HashMap<Int, Map<String, Pair<String, String>>>(scObj.length())
        scObj.keys().forEach { yKey ->
            val year = yKey.toIntOrNull() ?: return@forEach
            val tObj = scObj.optJSONObject(yKey) ?: return@forEach
            val tMap = HashMap<String, Pair<String, String>>(tObj.length())
            tObj.keys().forEach { cid ->
                val arr = tObj.optJSONArray(cid) ?: return@forEach
                if (arr.length() >= 2) {
                    tMap[cid] = arr.optString(0, "") to arr.optString(1, "")
                }
            }
            scMap[year] = tMap
        }

        val snObj = root.optJSONObject("season_nats") ?: JSONObject()
        val snMap = HashMap<Int, Map<String, String>>(snObj.length())
        snObj.keys().forEach { yKey ->
            val year = yKey.toIntOrNull() ?: return@forEach
            val tObj = snObj.optJSONObject(yKey) ?: return@forEach
            val tMap = HashMap<String, String>(tObj.length())
            tObj.keys().forEach { cid ->
                val nat = tObj.optString(cid, "")
                if (nat.isNotBlank()) tMap[cid] = nat
            }
            snMap[year] = tMap
        }

        constructorMeta = cMap
        driverMeta = dMap
        seasonEngines = seMap
        seasonColors = scMap
        seasonNats = snMap
        metaLoaded = true
    }

    fun isRealCategory(category: String): Boolean =
        category == "real_regular" || category == "real_special"

    /** 仅现实涂装且年份 ≠ 2023/2026 时拆分「模型车队 / 涂装车队」。 */
    fun needsDisplayTeamSplit(category: String, seasonYear: Int?): Boolean =
        isRealCategory(category) && seasonYear != null && seasonYear != 2023 && seasonYear != 2026

    fun modelTeamConstructorId(teamId: Int): String? = MODEL_TEAM_TO_CONSTRUCTOR_ID[teamId]

    /**
     * 解析某现实车贴槽位对应的车队英文名、逐赛季具体引擎型号、国籍与 F1 官方主副色。
     * 非现实涂装或缺少有效车队/赛季信息时返回 null（交由游戏保留用户原有配置）。
     */
    fun resolveTeamGameMeta(
        context: Context?,
        category: String,
        seasonYear: Int?,
        modelTeamId: Int,
        displayTeamId: String = "",
    ): TeamGameMeta? {
        if (!isRealCategory(category) || seasonYear == null) return null
        if (context != null) ensureMetaLoaded(context)
        if (!metaLoaded) return null

        val effectiveCid = when {
            displayTeamId.isNotBlank() -> displayTeamId.trim()
            !needsDisplayTeamSplit(category, seasonYear) -> MODEL_TEAM_TO_CONSTRUCTOR_ID[modelTeamId]
            else -> null
        } ?: return null

        val raw = constructorMeta[effectiveCid] ?: return null
        val eng = seasonEngines[seasonYear]?.get(effectiveCid).orEmpty()
        val nat = seasonNats[seasonYear]?.get(effectiveCid)?.takeIf { it.isNotBlank() } ?: raw.nationality
        val colors = seasonColors[seasonYear]?.get(effectiveCid)
        val primary = colors?.first?.takeIf { it.isNotBlank() } ?: raw.primaryColor
        val secondary = colors?.second?.takeIf { it.isNotBlank() } ?: raw.secondaryColor

        if (raw.enName.isBlank()) return null
        return TeamGameMeta(
            constructorId = effectiveCid,
            enName = raw.enName,
            engineName = eng,
            nationality = nat,
            primaryColor = primary,
            secondaryColor = secondary,
        )
    }

    /**
     * 解析某现实头盔槽位对应的车手英文名、官方 3 字母简写与国籍。
     * 非现实涂装或缺少车手 ID 时返回 null（交由游戏保留用户原有配置）。
     */
    fun resolveDriverGameMeta(
        context: Context?,
        category: String,
        driverId: String,
    ): DriverGameMeta? {
        if (!isRealCategory(category) || driverId.isBlank()) return null
        if (context != null) ensureMetaLoaded(context)
        if (!metaLoaded) return null
        return driverMeta[driverId.trim()]
    }

    fun constructorsForYear(context: Context, year: Int): List<Entry> {
        ensureLoaded(context)
        val map = seasons[year] ?: return emptyList()
        return map.keys.map { cid -> Entry(cid, constructors[cid] ?: cid) }
            .sortedWith(compareBy({ it.name }, { it.id }))
    }

    fun driversForYearAndConstructor(context: Context, year: Int, constructorId: String): List<Entry> {
        ensureLoaded(context)
        val list = seasons[year]?.get(constructorId) ?: return emptyList()
        return list.map { did -> Entry(did, drivers[did] ?: did) }
            .sortedBy { it.name }
    }

    fun constructorName(context: Context, constructorId: String): String {
        if (constructorId.isBlank()) return ""
        ensureLoaded(context)
        return constructors[constructorId] ?: constructorId
    }

    fun driverName(context: Context, driverId: String): String {
        if (driverId.isBlank()) return ""
        ensureLoaded(context)
        return drivers[driverId] ?: driverId
    }

    /** 涂装/审核预览页车队标题：`超级亚久里（模型：红牛二队）`。 */
    fun formatTeamPreviewHeader(displayTeamName: String, modelTeamName: String): String {
        val disp = displayTeamName.trim()
        return if (disp.isNotBlank() && disp != modelTeamName) {
            "$disp（模型：$modelTeamName）"
        } else {
            modelTeamName
        }
    }
}
