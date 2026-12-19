package tools.alamobile.mod.livery

import android.content.Context
import org.json.JSONObject

/**
 * 1950–2026 F1 历年参赛车队与车手官方中文字典（来源：f1db v2026.23.0 CC-BY 4.0 + 中文维基百科 zh-cn）。
 * 与服务端 `constant/f1_history_zh.json` 同源，懒加载自模块 `assets/f1_history_zh.json`。
 */
object LiveryHistoryCatalog {

    data class Entry(val id: String, val name: String)

    @Volatile
    private var loaded = false
    private var constructors: Map<String, String> = emptyMap()
    private var drivers: Map<String, String> = emptyMap()
    private var seasons: Map<Int, Map<String, List<String>>> = emptyMap()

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

    /** 仅现实涂装且年份 ≠ 2023/2026 时拆分「模型车队 / 涂装车队」。 */
    fun needsDisplayTeamSplit(category: String, seasonYear: Int?): Boolean =
        (category == "real_regular" || category == "real_special") &&
            seasonYear != null && seasonYear != 2023 && seasonYear != 2026

    fun modelTeamConstructorId(teamId: Int): String? = MODEL_TEAM_TO_CONSTRUCTOR_ID[teamId]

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
