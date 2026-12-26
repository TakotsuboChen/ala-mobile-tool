package tools.alamobile.mod.livery

import tools.alamobile.mod.util.CarCatalog
import java.util.Locale

/**
 * 涂装市场 / 我的 / 上传 / 审核核心领域模型与正式规范文案（1950–2026 赛历见 [LiveryCalendarCatalog]）。
 *
 * 与服务端 `constant/livery.go`、`migrations/0018_liveries.sql` 及游戏原生槽位契约保持严格一致：
 * - 地效 (era=0): 10 支车队 (teamId 0..9)，每队 1 车贴 + 1 赛车服 + 2 头盔 = 40 件
 * - 空力 (era=1): 11 支车队 (teamId 10..20)，每队 1 车贴 + 1 赛车服 + 2 头盔 = 44 件
 */
object LiveryConstants {
    const val ERA_GROUND_EFFECT = 0
    const val ERA_ACTIVE_AERO = 1
    const val MAX_PNG_BYTES = 32 * 1024 * 1024
    const val MAX_FINAL_PNG_BYTES = 2 * 1024 * 1024
    const val LIVERY_GUIDE_VERSION = 1

    const val SLOT_LIVERY = "livery"
    const val SLOT_SUIT = "suit"
    const val SLOT_HELMET_1 = "helmet_1"
    const val SLOT_HELMET_2 = "helmet_2"

    fun eraShortName(era: Int): String = when (era) {
        ERA_GROUND_EFFECT -> "地面效应"
        ERA_ACTIVE_AERO -> "主动空力"
        else -> "未知车型"
    }

    fun eraLongName(era: Int): String = when (era) {
        ERA_GROUND_EFFECT -> "地面效应车型"
        ERA_ACTIVE_AERO -> "主动空力车型"
        else -> "未知车型"
    }

    fun slotLabel(slotType: String): String = when (slotType) {
        SLOT_LIVERY -> "车贴"
        SLOT_SUIT -> "赛车服"
        SLOT_HELMET_1 -> "一号车手头盔"
        SLOT_HELMET_2 -> "二号车手头盔"
        else -> slotType
    }

    /** 主动空力车型头盔槽位对应的 T 架颜色提示（仅上传/编辑与审核预览页使用）。 */
    fun activeAeroHelmetTCamLabel(era: Int, slotType: String): String? {
        if (era != ERA_ACTIVE_AERO) return null
        return when (slotType) {
            SLOT_HELMET_1 -> "黄色 T 架"
            SLOT_HELMET_2 -> "黑色 T 架"
            else -> null
        }
    }

    private val SURNAME_PARTICLES = setOf("德", "迪", "达", "冯", "拉", "范", "圣", "麦克", "奥", "阿")

    /**
     * 涂装市场车手短名：欧美车手只显示 Last Name（如「马克斯·维斯塔潘」→「维斯塔潘」、「佩德罗·德·拉·罗萨」→「德·拉·罗萨」），
     * 东亚汉字全名无间隔号（如「周冠宇」、「角田裕毅」、「小林可梦伟」）保留全名。
     */
    fun driverShortName(driverName: String): String {
        val s = driverName.trim()
        if (s.isEmpty()) return ""
        if ('·' in s) {
            val parts = s.split('·').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size <= 1) return s
            var idx = parts.lastIndex
            while (idx > 1 && parts[idx - 1] in SURNAME_PARTICLES) {
                idx--
            }
            return parts.subList(idx, parts.size).joinToString("·")
        }
        if (s.any { it in '\u4E00'..'\u9FFF' }) {
            return s
        }
        var clean = s
        for (suffix in listOf(", Sr.", ", Jr.", " Sr.", " Jr.")) {
            if (clean.endsWith(suffix)) {
                clean = clean.removeSuffix(suffix).trim()
            }
        }
        val tokens = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (tokens.size > 1) tokens.last() else clean
    }

    fun finishDisplayLabel(paintMetallic: Int, finishMatte: Int): String =
        "${if (paintMetallic == 1) "金属" else "实色"}/${if (finishMatte == 1) "哑光" else "亮面"}"

    /** 选择了车手的头盔直接显示「{车手短名}头盔」（如「拉塞尔头盔」「周冠宇头盔」），未选则兜底「一号/二号车手头盔」。 */
    fun slotDisplayLabel(slotType: String, driverName: String = ""): String {
        val clean = driverShortName(driverName)
        if ((slotType == SLOT_HELMET_1 || slotType == SLOT_HELMET_2) && clean.isNotEmpty()) {
            return "${clean}头盔"
        }
        return slotLabel(slotType)
    }

    fun slotRequirement(@Suppress("UNUSED_PARAMETER") slotType: String = ""): String =
        "1:1 PNG / JPG，自动规范为 1024/2048 且 ≤2MB"

    fun slotKey(era: Int, teamId: Int, slotType: String): String = "$era:$teamId:$slotType"

    fun carOrDriverId(teamId: Int, slotType: String): Int = when (slotType) {
        SLOT_LIVERY, SLOT_SUIT -> teamId
        SLOT_HELMET_1 -> teamId * 2
        SLOT_HELMET_2 -> teamId * 2 + 1
        else -> -1
    }

    fun formatGpNameSpacing(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val spaced = buildString(trimmed.length + 4) {
            for (i in trimmed.indices) {
                val ch = trimmed[i]
                if (i > 0) {
                    val prev = trimmed[i - 1]
                    val prevCjk = prev in '\u4E00'..'\u9FFF'
                    val curCjk = ch in '\u4E00'..'\u9FFF'
                    val prevAlnum = prev in '0'..'9' || prev in 'A'..'Z' || prev in 'a'..'z'
                    val curAlnum = ch in '0'..'9' || ch in 'A'..'Z' || ch in 'a'..'z'
                    if ((prevCjk && curAlnum) || (prevAlnum && curCjk)) {
                        append(' ')
                    }
                }
                append(ch)
            }
        }
        return spaced.replace(Regex("\\s+"), " ").trim()
    }

    fun realEraTitleSuffix(era: Int?): String = when (era) {
        ERA_GROUND_EFFECT -> "（地效）"
        ERA_ACTIVE_AERO -> "（空力）"
        else -> ""
    }

    fun standardRealTitle(
        category: String,
        year: Int,
        gpName: String = "",
        era: Int? = null,
        includeEraSuffix: Boolean = false,
    ): String {
        val base = when (category) {
            "real_regular" -> "$year 常规涂装"
            "real_special" -> {
                val trimmed = formatGpNameSpacing(gpName)
                if (trimmed == "季前涂装" || trimmed == "季前测试 / 季前发布") {
                    "$year 季前涂装"
                } else {
                    val last = trimmed.lastOrNull()
                    val endsAlnum = last != null && (last in '0'..'9' || last in 'A'..'Z' || last in 'a'..'z')
                    if (endsAlnum) "$year $trimmed 特殊涂装" else "$year ${trimmed}特殊涂装"
                }
            }
            else -> ""
        }
        if (!includeEraSuffix || base.isBlank()) return base
        return base + realEraTitleSuffix(era)
    }

    /** 基于 CarCatalog 真源构造官方 21 支车队映射（GE 0..9 + AA 10..20）。 */
    val TEAMS: List<LiveryTeamMeta> by lazy {
        val byTeam = CarCatalog.all.groupBy { it.carId / 2 }
        byTeam.entries.sortedBy { it.key }.map { (teamId, cars) ->
            val first = cars.first()
            val era = if (first.era == CarCatalog.Era.DOUBLE_DRS) ERA_ACTIVE_AERO else ERA_GROUND_EFFECT
            LiveryTeamMeta(
                teamId = teamId,
                era = era,
                assetName = first.teamAssetName,
                teamName = first.realTeamName ?: first.teamName,
                car1Id = first.carId,
                car2Id = cars.getOrNull(1)?.carId ?: (first.carId + 1),
            )
        }
    }

    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return if (safe >= 1024L * 1024L) {
            String.format(Locale.US, "%.1fMB", safe / (1024.0 * 1024.0))
        } else {
            "${safe / 1024L}KB"
        }
    }

    fun formatMb2(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return String.format(Locale.US, "%.2fMB", safe / (1024.0 * 1024.0))
    }

    fun teamsForEra(era: Int): List<LiveryTeamMeta> = TEAMS.filter { it.era == era }

    fun findTeam(teamId: Int): LiveryTeamMeta? = TEAMS.firstOrNull { it.teamId == teamId }

    /** 内置 1950–2026 F1 官方赛历（严格仅官方大奖赛唯一名称，启动或弱网立即可用；在线会同步服务端 catalog）。 */
    val BUILTIN_SEASONS: List<CatalogSeason>
        get() = LiveryCalendarCatalog.SEASONS

    /** 《涂装市场免责声明与创作审核规范》正式全文（遵循 MarkdownText 子集语法）。 */
    const val LIVERY_GUIDE_MARKDOWN = """### 一、免费共享与版权声明

1. 本模块涂装市场的所有自制涂装资源均**完全免费共享**，作者与平台**不会以任何形式收取费用**。如在任何渠道发现倒卖收费、付费解锁或恶意盗图行为，请保留截图证据并及时向 **QQ 群管理员或群主** 反馈核查。

2. 社区涂装多为作者个人利用业余时间纯手工绘制，所用软件工具、风格偏好与投入时长各不相同，细节上难免存在微小瑕疵，也可能与个人审美口味有差异。请大家**友善交流、尊重每一份手工创作**，严禁对涂装作者进行人身攻击、嘲讽或恶意谩骂。您的鼓励与正向反馈是创作者持续产出的最大动力。

### 二、严禁内容红线

提交或更新的任何涂装及封面均不得包含以下内容，违者将直接删除作品并**永久封禁涂装权限或全站通行证账号**：

1. **政治敏感内容**：涉及任何政治敏感人物、事件、口号、符号或影射内容。
2. **暴力、恐吓与色情低俗内容**：包含血腥暴力、威胁恐吓、裸露及色情擦边元素（**正常二次元、动漫游戏角色涂装允许上传**）。
3. **现实人物与实景隐私**：真人表情包、真人姓名与真实头像照片，以及真实学校名称、校园或现实生活实景照片。
4. **现实车手与公众人物**：未经授权使用现实赛车手、各界名人及品牌创始人真实肖像或姓名相关恶搞攻击内容（**轻松向车手梗图、非恶意鬼畜可酌情仅作打回处理，不予封禁**）。
5. **禁止题材**：任何军事战争题材（武器、军徽、部队标识等），以及**腾讯系游戏相关内容**（包括但不限于《三角洲行动》《和平精英》《王者荣耀》《使命召唤手游》等）。

### 三、质量与规范要求

1. **严禁盗用他人作品**：未经原作者许可直接搬运、涂改署名或冒充原创提交他人的涂装，一经核实直接删除并处以 **上传冷却（7–30 天）或永久封禁**。
2. **禁止低质敷衍作品**：明显模糊、严重拉伸变形、大面积马赛克级别或未贴合车体 UV 的半成品，将予以**打回待编辑或删除冷却**。
3. **模型与时代必须匹配**：主动空力车型与地面效应车型 UV 结构不同，请务必确认车贴、赛车服、头盔与所选时代/车队一一对应，选错车型将予打回或冷却处理。
4. **现实涂装归档规范**：现实常规涂装与分站特殊涂装由系统按年份、分站与时代统一归档，向已有套装提交补充或优化时请尊重先行贡献者成果，勿恶意刷屏覆盖。"""
}

data class LiveryTeamMeta(
    val teamId: Int,
    val era: Int,
    val assetName: String,
    val teamName: String,
    val car1Id: Int,
    val car2Id: Int,
)

data class CatalogGP(
    val id: Int,
    val seasonYear: Int,
    val roundOrder: Int,
    val gpSlug: String,
    val gpName: String,
)

data class CatalogSeason(
    val year: Int,
    val gps: List<CatalogGP>,
)

data class LiveryPermissions(
    val isModerator: Boolean = false,
    val modPendingCount: Int = 0,
    val modPendingSubmissions: Int = 0,
    val modPendingFeedbacks: Int = 0,
    val activeClaimedSubmissionId: String = "",
    val activeClaimExpiresAtMs: Long = 0L,
    val banStatus: String = "active",
    val remainingSec: Long = 0,
    val banUntil: String? = null,
    val banReason: String = "",
    val banMessage: String = "",
    val feedbackBanStatus: String = "active",
    val feedbackRemainingSec: Long = 0,
    val feedbackBanUntil: String? = null,
    val feedbackBanReason: String = "",
    val feedbackBanMessage: String = "",
)

data class LiveryQuotaInfo(
    val yearMonth: String = "",
    val unlimited: Boolean = false,
    val baseQuotaMb: Long = 120L,
    val contribBonusMb: Long = 20L,
    val sponsorBonusMbPerYuan: Long = 20L,
    val baseBytes: Long = 120L * 1024L * 1024L,
    val contribCount: Long = 0L,
    val contribBonusBytes: Long = 0L,
    val sponsorTotalCents: Long = 0L,
    val sponsorBonusBytes: Long = 0L,
    val limitBytes: Long = 120L * 1024L * 1024L,
    val usedBytes: Long = 0L,
    val remainingBytes: Long = 120L * 1024L * 1024L,
) {
    companion object {
        private val AMOUNT_REGEX = Regex("^\\d+(?:\\.\\d{1,2})?$")

        /** 按分计算永久每月流量提升字节数（与服务端 Service CalcSponsorBonusBytes 完全一致）。 */
        fun calcSponsorBonusBytes(amountCents: Int, bonusMbPerYuan: Long): Long {
            if (amountCents <= 0 || bonusMbPerYuan <= 0L) return 0L
            return (amountCents.toLong() * bonusMbPerYuan * 1024L * 1024L + 50L) / 100L
        }

        /** 解析最多两位小数的正人民币金额为分（上限 100,000 元），非法或 <=0 返回 null。 */
        fun parseYuanToCents(input: String): Int? {
            val trimmed = input.trim()
            if (!AMOUNT_REGEX.matches(trimmed)) return null
            val parts = trimmed.split('.')
            val yuan = parts[0].toLongOrNull() ?: return null
            if (yuan > 100_000L) return null
            val frac = when {
                parts.size == 1 -> 0L
                parts[1].length == 1 -> (parts[1].toLongOrNull() ?: return null) * 10L
                else -> parts[1].toLongOrNull() ?: return null
            }
            val totalCents = yuan * 100L + frac
            if (totalCents <= 0L || totalCents > 10_000_000L) return null
            return totalCents.toInt()
        }
    }
}

data class LiveryCatalogResponse(
    val seasons: List<CatalogSeason>,
    val permissions: LiveryPermissions,
    val quota: LiveryQuotaInfo? = null,
)

data class MarketPackSummary(
    val id: String,
    val category: String,
    val packKind: String,
    val isOriginal: Boolean,
    val era: Int?,
    val seasonYear: Int?,
    val gpId: Int?,
    val gpName: String,
    val title: String,
    val coverUrl: String,
    val bundleVersion: Long,
    val downloadCount: Long,
    val lastUpdateNote: String = "",
    val isEditLocked: Boolean = false,
    val editLockMessage: String = "",
    val ownerUserId: String,
    val ownerUsername: String,
    val updatedAt: String,
    val itemCount: Int,
    val hasLivery: Boolean,
    val hasSuit: Boolean,
    val hasHelmet: Boolean,
    val eras: List<Int>,
)

data class LiveryItemDetail(
    val id: String,
    val era: Int,
    val eraName: String,
    val teamId: Int,
    val teamName: String,
    val slotType: String,
    val slotLabel: String,
    val carOrDriverId: Int,
    val paintMetallic: Int,
    val finishMatte: Int,
    val canonicalName: String,
    val previewUrl: String,
    val blobSha256: String,
    val blobSize: Int,
    val itemVersion: Long,
    val authorUserId: String,
    val authorUsername: String,
    val updatedAt: String,
    val displayTeamId: String = "",
    val displayTeamName: String = "",
    val driverId: String = "",
    val driverName: String = "",
)

data class PackDetailResponse(
    val id: String,
    val category: String,
    val packKind: String,
    val isOriginal: Boolean,
    val era: Int?,
    val seasonYear: Int?,
    val gpId: Int?,
    val gpName: String,
    val title: String,
    val description: String,
    val coverUrl: String,
    val bundleVersion: Long,
    val downloadCount: Long,
    val lastUpdateNote: String = "",
    val isEditLocked: Boolean = false,
    val editLockMessage: String = "",
    val ownerUserId: String,
    val ownerUsername: String,
    val contributors: List<String>,
    val updatedAt: String,
    val myDownloadedVersion: Long,
    val hasUpdate: Boolean,
    val canOwnerEdit: Boolean,
    val canCollaborate: Boolean,
    val isModerator: Boolean = false,
    val hasPendingUpdate: Boolean = false,
    val totalBlobSize: Long = 0L,
    val uniqueContributorCount: Int = 0,
    val soleContributorUserId: String = "",
    val isSoleContributorSelf: Boolean = false,
    val items: List<LiveryItemDetail>,
)

data class OccupiedSlotInfo(
    val slotKey: String,
    val era: Int,
    val teamId: Int,
    val slotType: String,
    val paintMetallic: Int,
    val finishMatte: Int,
    val previewUrl: String,
    val itemVersion: Long,
    val authorUsername: String,
)

data class MatchRealResponse(
    val exists: Boolean,
    val oppositeEraExists: Boolean = false,
    val existingPackId: String?,
    val title: String,
    val expectedTitle: String,
    val bundleVersion: Long,
    val occupiedSlots: Map<String, OccupiedSlotInfo>,
    val isLocked: Boolean = false,
    val lockMessage: String = "",
)

data class EditLockAcquireResult(
    val locked: Boolean,
    val lockKey: String,
    val expiresAtMs: Long,
)

data class RemotePackUpdateInfo(
    val bundleVersion: Long,
    val title: String,
    val updateNote: String = "",
)

data class SlotFlagOverridePayload(
    val slotKey: String,
    val paintMetallic: Int,
    val finishMatte: Int,
    val displayTeamId: String = "",
    val displayTeamName: String = "",
    val driverId: String = "",
    val driverName: String = "",
)

data class SubmissionProofImage(
    val id: String,
    val thumbUrl: String,
    val fullUrl: String,
    val width: Int = 0,
    val height: Int = 0,
)

data class SubmissionSlotPreview(
    val slotKey: String,
    val era: Int,
    val teamId: Int,
    val teamName: String,
    val slotType: String,
    val slotLabel: String,
    val paintMetallic: Int,
    val finishMatte: Int,
    val width: Int,
    val height: Int,
    val previewUrl: String,
    val changeStatus: String = "",
    val authorUsername: String = "",
    val oldPreviewUrl: String = "",
    val oldPaintMetallic: Int = 0,
    val oldFinishMatte: Int = 0,
    val displayTeamId: String = "",
    val displayTeamName: String = "",
    val oldDisplayTeamName: String = "",
    val displayTeamChanged: Boolean = false,
    val driverId: String = "",
    val driverName: String = "",
    val oldDriverName: String = "",
    val driverChanged: Boolean = false,
)

data class ModDeletedSlotInfo(
    val slotKey: String,
    val era: Int,
    val eraName: String,
    val teamId: Int,
    val teamName: String,
    val slotType: String,
    val slotLabel: String,
    val authorUsername: String = "",
    val previewUrl: String = "",
    val paintMetallic: Int = 0,
    val finishMatte: Int = 0,
    val displayTeamId: String = "",
    val displayTeamName: String = "",
    val driverId: String = "",
    val driverName: String = "",
)

data class MySubmissionInfo(
    val id: String,
    val actionType: String,
    val targetPackId: String?,
    val status: String,
    val category: String,
    val packKind: String,
    val isOriginal: Boolean = false,
    val isLatestVersion: Boolean = false,
    val era: Int?,
    val seasonYear: Int?,
    val gpId: Int?,
    val gpName: String,
    val title: String,
    val description: String,
    val reviewNote: String = "",
    val deletedSlotKeys: List<String> = emptyList(),
    val flagOverrides: List<SlotFlagOverridePayload> = emptyList(),
    val requireUpdateNote: Boolean = false,
    val skipProofRequirement: Boolean = false,
    val itemCount: Int,
    val slots: List<SubmissionSlotPreview>,
    val previewUrls: List<String> = emptyList(),
    val proofs: List<SubmissionProofImage> = emptyList(),
    val reviewReason: String,
    val penaltyKind: String,
    val penaltyDays: Int,
    val updatedAt: String,
    val reviewedAt: String?,
    val createdAt: String = "",
)

data class ModSubmissionInfo(
    val id: String,
    val submitterUsername: String,
    val submitterViolations: List<String> = emptyList(),
    val actionType: String,
    val targetPackId: String?,
    val status: String,
    val category: String,
    val packKind: String,
    val isOriginal: Boolean = false,
    val era: Int?,
    val seasonYear: Int?,
    val gpName: String,
    val title: String,
    val oldTitle: String = "",
    val titleChanged: Boolean = false,
    val description: String = "",
    val oldDescription: String = "",
    val descriptionChanged: Boolean? = null,
    val reviewNote: String = "",
    val itemCount: Int,
    val slots: List<SubmissionSlotPreview>,
    val deletedSlots: List<ModDeletedSlotInfo> = emptyList(),
    val proofs: List<SubmissionProofImage> = emptyList(),
    val claimedUsername: String,
    val claimedByMe: Boolean,
    val claimExpiresAt: String?,
    val reviewedUsername: String = "",
    val reviewReason: String = "",
    val penaltyKind: String = "none",
    val penaltyDays: Int = 0,
    val reviewedAt: String? = null,
    val isHistory: Boolean = false,
    val createdAt: String,
)

data class MyFeedbackInfo(
    val id: String,
    val packId: String?,
    val packTitle: String,
    val source: String = "user",
    val packIsOriginal: Boolean = false,
    val feedbackType: String = "pack_issue",
    val proofs: List<SubmissionProofImage> = emptyList(),
    val sponsorAmountCents: Int = 0,
    val grantedBonusBytes: Long = 0L,
    val content: String,
    val status: String,
    val handleNote: String,
    val handledUsername: String,
    val authorReply: String = "",
    val authorHandledAt: String = "",
    val penaltyKind: String,
    val penaltyDays: Int,
    val createdAt: String,
    val updatedAt: String,
    val handledAt: String?,
)

data class MyFeedbacksPayload(
    val feedbackBanStatus: String = "active",
    val feedbackBanMessage: String = "",
    val sentItems: List<MyFeedbackInfo> = emptyList(),
    val receivedItems: List<MyFeedbackInfo> = emptyList(),
)

data class ModFeedbackInfo(
    val id: String,
    val packId: String?,
    val packTitle: String,
    val packIsOriginal: Boolean = false,
    val feedbackType: String = "pack_issue",
    val proofs: List<SubmissionProofImage> = emptyList(),
    val sponsorAmountCents: Int = 0,
    val grantedBonusBytes: Long = 0L,
    val claimedByMe: Boolean = false,
    val claimedUsername: String = "",
    val claimExpiresAt: String? = null,
    val reporterId: String,
    val reporterUsername: String,
    val reporterViolations: List<String> = emptyList(),
    val content: String,
    val status: String,
    val handleNote: String,
    val handledUsername: String,
    val penaltyKind: String,
    val penaltyDays: Int,
    val createdAt: String,
    val updatedAt: String,
    val handledAt: String?,
)

data class DownloadedSlotRecord(
    val itemId: String,
    val packId: String,
    val packTitle: String,
    val era: Int,
    val teamId: Int,
    val teamName: String,
    val slotType: String,
    val carOrDriverId: Int,
    val paintMetallic: Int,
    val finishMatte: Int,
    val canonicalName: String,
    val blobRelPath: String,
    val blobSha256: String,
    val blobSize: Int,
    val itemVersion: Long,
    val authorUsername: String,
    val previewUrl: String,
    val driverId: String = "",
    val driverName: String = "",
    val category: String = "",
    val seasonYear: Int? = null,
    val displayTeamId: String = "",
    val displayTeamName: String = "",
)

data class DownloadedPackRecord(
    val packId: String,
    val title: String,
    val category: String,
    val packKind: String,
    val era: Int?,
    val seasonYear: Int?,
    val coverUrl: String,
    val downloadedVersion: Long,
    val remoteVersion: Long,
    val remoteUpdateNote: String = "",
    val downloadedAtMs: Long,
    val items: List<DownloadedSlotRecord>,
)

data class EquippedSlotRecord(
    val era: Int,
    val teamId: Int,
    val slotType: String,
    val carOrDriverId: Int,
    val paintMetallic: Int,
    val finishMatte: Int,
    val itemId: String,
    val packId: String,
    val packTitle: String,
    val itemVersion: Long,
    val blobRelPath: String,
    val previewUrl: String,
    val isLocal: Boolean = false,
    val isStockOverride: Boolean = false,
    val localFileName: String = "",
    val driverId: String = "",
    val driverName: String = "",
    val category: String = "",
    val seasonYear: Int? = null,
    val displayTeamId: String = "",
    val displayTeamName: String = "",
) {
    val displayTitle: String
        get() = when {
            isStockOverride -> "原厂默认"
            isLocal -> "（本地）${localFileName.ifBlank { "本地图片" }}"
            else -> packTitle
        }
}

data class SwapDraftSlotsResult(
    val slotA: SubmissionSlotPreview?,
    val slotB: SubmissionSlotPreview?,
    val deletedSlotKeys: List<String>,
    val flagOverrides: List<SlotFlagOverridePayload>,
)
