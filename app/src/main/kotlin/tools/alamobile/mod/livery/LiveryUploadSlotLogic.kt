package tools.alamobile.mod.livery

/**
 * 涂装上传/编辑页槽位状态、元数据继承与校验纯逻辑（单一事实源，便于单元测试锁住回归）。
 */
internal object LiveryUploadSlotLogic {

    internal data class PickedSlotMetadata(
        val paintMetallic: Int,
        val finishMatte: Int,
        val displayTeamId: String,
        val driverId: String,
    )

    internal data class SlotSnapshotForValidation(
        val slotKey: String,
        val era: Int,
        val teamId: Int,
        val slotType: String,
        val hasPicked: Boolean,
        val pickedDisplayTeamId: String?,
        val pickedDriverId: String?,
        val hasStaged: Boolean,
        val stagedDisplayTeamId: String?,
        val stagedDriverId: String?,
        val flagOverride: SlotFlagOverridePayload?,
        val inherited: LiveryItemDetail?,
    )

    internal data class MissingDisplayTeamIssue(
        val era: Int,
        val teamId: Int,
        val teamName: String,
    )

    internal data class MissingHelmetDriverIssue(
        val slotKey: String,
        val era: Int,
        val teamId: Int,
        val teamName: String,
        val slotType: String,
    )

    internal fun isHelmetSlot(slotType: String): Boolean =
        slotType == LiveryConstants.SLOT_HELMET_1 || slotType == LiveryConstants.SLOT_HELMET_2

    /**
     * 解析槽位当前生效的 `driverId`（严格分层遮盖，不穿透已覆盖的 `inherited`）：
     * - 存在本地新选图片（`hasPicked`）时，仅以 `pickedDriverId` 为准；
     * - 存在服务端暂存槽位（`hasStaged`）时，仅以 `stagedDriverId` 为准；
     * - 仅当上述二者皆无、由原套装继承（`inherited != null`）时，才读 `flagOverride` / `inherited.driverId`
     *   （若 `flagOverride` 变更了 `displayTeamId` 且清空了 `driverId`，同样返回 `""`）。
     *
     * 编辑页下拉框显示与点击「校验并预览」必须共用此函数，避免 UI 穿透显示旧车手而校验报空的分裂与锁死。
     */
    internal fun resolveEffectiveSlotDriverId(
        hasPicked: Boolean,
        pickedDriverId: String?,
        hasStaged: Boolean,
        stagedDriverId: String?,
        flagOverride: SlotFlagOverridePayload?,
        inherited: LiveryItemDetail?,
    ): String = when {
        hasPicked -> pickedDriverId.orEmpty().trim()
        hasStaged -> stagedDriverId.orEmpty().trim()
        inherited != null -> {
            if (flagOverride != null &&
                flagOverride.displayTeamId.isNotBlank() &&
                flagOverride.displayTeamId != inherited.displayTeamId &&
                flagOverride.driverId.isBlank()
            ) {
                ""
            } else {
                flagOverride?.driverId?.trim()?.takeIf { it.isNotEmpty() }
                    ?: inherited.driverId.trim()
            }
        }
        else -> ""
    }

    /**
     * 解析槽位当前生效的 `displayTeamId`（优先车队级配对与当前生效层）。
     */
    internal fun resolveEffectiveSlotDisplayTeamId(
        hasPicked: Boolean,
        pickedDisplayTeamId: String?,
        hasStaged: Boolean,
        stagedDisplayTeamId: String?,
        teamDisplayPairing: String?,
        flagOverride: SlotFlagOverridePayload?,
        inherited: LiveryItemDetail?,
    ): String {
        val fromActiveLayer = when {
            hasPicked -> pickedDisplayTeamId.orEmpty().trim()
            hasStaged -> stagedDisplayTeamId.orEmpty().trim()
            inherited != null -> flagOverride?.displayTeamId?.trim()?.takeIf { it.isNotEmpty() }
                ?: inherited.displayTeamId.trim()
            else -> ""
        }
        if (fromActiveLayer.isNotEmpty()) return fromActiveLayer
        return teamDisplayPairing.orEmpty().trim()
    }

    /**
     * 用户选图 / 替换槽位图片时，计算新建 `LocalPickedSlotFile` 应继承的元数据：
     * - 直接点击已有槽位替换图片（`!wasDeletedInherited` 或已有 `prevPicked`/`prevStaged`）：
     *   自动继承原漆面、`displayTeamId` 与头盔 `driverId`；
     * - 先点击 `×` 删除原继承槽位再新选图（`wasDeletedInherited && !hasPrevPicked && prevStaged == null`）：
     *   不再沿用已删旧图的车手，置空让用户重新确认；
     * - 若需拆分涂装车队且新旧 `displayTeamId` 不一致（先换涂装车队再选图）：不沿用旧车队的 `driverId`。
     */
    internal fun resolvePickedSlotMetadata(
        slotType: String,
        hasPrevPicked: Boolean,
        prevPickedMetallic: Int?,
        prevPickedMatte: Int?,
        prevPickedDisplayTeamId: String?,
        prevPickedDriverId: String?,
        prevStaged: SubmissionSlotPreview?,
        prevOverride: SlotFlagOverridePayload?,
        prevInherited: LiveryItemDetail?,
        wasDeletedInherited: Boolean,
        teamDisplayPairing: String?,
        needsDisplayTeamSplit: Boolean,
    ): PickedSlotMetadata {
        val activeInherited = if (!wasDeletedInherited) prevInherited else null
        val metallic = when {
            hasPrevPicked -> prevPickedMetallic ?: 0
            prevStaged != null -> prevStaged.paintMetallic
            prevOverride != null -> prevOverride.paintMetallic
            activeInherited != null -> activeInherited.paintMetallic
            else -> 0
        }
        val matte = when {
            hasPrevPicked -> prevPickedMatte ?: 0
            prevStaged != null -> prevStaged.finishMatte
            prevOverride != null -> prevOverride.finishMatte
            activeInherited != null -> activeInherited.finishMatte
            else -> 0
        }

        val resolvedDisplayTeamId = if (needsDisplayTeamSplit) {
            teamDisplayPairing?.trim()?.takeIf { it.isNotEmpty() }
                ?: prevPickedDisplayTeamId?.trim()?.takeIf { it.isNotEmpty() }
                ?: prevStaged?.displayTeamId?.trim()?.takeIf { it.isNotEmpty() }
                ?: prevOverride?.displayTeamId?.trim()?.takeIf { it.isNotEmpty() }
                ?: activeInherited?.displayTeamId?.trim().orEmpty()
        } else {
            ""
        }

        val resolvedDriverId = if (isHelmetSlot(slotType)) {
            val prevDriver = resolveEffectiveSlotDriverId(
                hasPicked = hasPrevPicked,
                pickedDriverId = prevPickedDriverId,
                hasStaged = prevStaged != null,
                stagedDriverId = prevStaged?.driverId,
                flagOverride = prevOverride,
                inherited = activeInherited,
            )
            val prevSourceDisplayTeam = when {
                hasPrevPicked -> prevPickedDisplayTeamId.orEmpty().trim()
                prevStaged != null -> prevStaged.displayTeamId.trim()
                activeInherited != null -> prevOverride?.displayTeamId?.trim()?.takeIf { it.isNotEmpty() }
                    ?: activeInherited.displayTeamId.trim()
                else -> ""
            }
            if (needsDisplayTeamSplit &&
                resolvedDisplayTeamId.isNotEmpty() &&
                prevSourceDisplayTeam.isNotEmpty() &&
                resolvedDisplayTeamId != prevSourceDisplayTeam
            ) {
                ""
            } else {
                prevDriver
            }
        } else {
            ""
        }

        return PickedSlotMetadata(
            paintMetallic = metallic,
            finishMatte = matte,
            displayTeamId = resolvedDisplayTeamId,
            driverId = resolvedDriverId,
        )
    }

    /**
     * 判断后台预传 PNG 在途期间，用户是否修改了该槽位的漆面/涂装车队/车手属性。
     * 若有修改，上传成功后需立即补发一次 `PATCH` 同步最新值，防止服务端滞留上传发起时的旧值。
     */
    internal fun hasSlotFlagsChangedDuringUpload(
        sentMetallic: Int,
        sentMatte: Int,
        sentDisplayTeamId: String,
        sentDriverId: String,
        latestMetallic: Int,
        latestMatte: Int,
        latestDisplayTeamId: String,
        latestDriverId: String,
    ): Boolean = sentMetallic != latestMetallic ||
        sentMatte != latestMatte ||
        sentDisplayTeamId.trim() != latestDisplayTeamId.trim() ||
        sentDriverId.trim() != latestDriverId.trim()

    private fun eraSortOrder(era: Int): Int = when (era) {
        LiveryConstants.ERA_ACTIVE_AERO -> 0
        LiveryConstants.ERA_GROUND_EFFECT -> 1
        else -> 2
    }

    private fun teamSortOrder(era: Int, teamId: Int): Int {
        val idx = LiveryConstants.teamsForEra(era).indexOfFirst { it.teamId == teamId }
        return if (idx >= 0) idx else Int.MAX_VALUE
    }

    private fun slotSortOrder(slotType: String): Int = when (slotType) {
        LiveryConstants.SLOT_LIVERY -> 0
        LiveryConstants.SLOT_SUIT -> 1
        LiveryConstants.SLOT_HELMET_1 -> 2
        LiveryConstants.SLOT_HELMET_2 -> 3
        else -> 4
    }

    private fun resolveModelTeamName(era: Int, teamId: Int): String =
        LiveryConstants.teamsForEra(era).firstOrNull { it.teamId == teamId }?.teamName
            ?: LiveryConstants.findTeam(teamId)?.teamName
            ?: "车队#$teamId"

    /**
     * 按固定顺序（时代 → 车队列表顺序）收集所有缺失「涂装车队」配对的新增/修改车队（按 `(era, teamId)` 去重）。
     */
    internal fun findMissingDisplayTeams(
        snapshots: Collection<SlotSnapshotForValidation>,
        teamDisplayPairings: Map<Int, String>,
    ): List<MissingDisplayTeamIssue> {
        val sorted = snapshots.sortedWith(
            compareBy<SlotSnapshotForValidation>(
                { eraSortOrder(it.era) },
                { teamSortOrder(it.era, it.teamId) },
                { slotSortOrder(it.slotType) },
            ),
        )
        val seen = LinkedHashSet<Pair<Int, Int>>()
        val result = ArrayList<MissingDisplayTeamIssue>()
        for (snap in sorted) {
            if (!snap.hasPicked && !snap.hasStaged) continue
            val dispId = resolveEffectiveSlotDisplayTeamId(
                hasPicked = snap.hasPicked,
                pickedDisplayTeamId = snap.pickedDisplayTeamId,
                hasStaged = snap.hasStaged,
                stagedDisplayTeamId = snap.stagedDisplayTeamId,
                teamDisplayPairing = teamDisplayPairings[snap.teamId],
                flagOverride = snap.flagOverride,
                inherited = snap.inherited,
            )
            if (dispId.isBlank() && seen.add(snap.era to snap.teamId)) {
                result.add(
                    MissingDisplayTeamIssue(
                        era = snap.era,
                        teamId = snap.teamId,
                        teamName = resolveModelTeamName(snap.era, snap.teamId),
                    ),
                )
            }
        }
        return result
    }

    /**
     * 按固定顺序（时代 → 车队列表顺序 → 一号头盔先于二号头盔）收集所有缺失车手的头盔槽位。
     * 覆盖范围：本次新增/改图的头盔（`hasPicked || hasStaged`），以及通过 `flagOverride` 改过元数据的继承头盔
     * （例如切换涂装车队后被清空车手的继承头盔）。
     */
    internal fun findMissingHelmetDrivers(
        snapshots: Collection<SlotSnapshotForValidation>,
    ): List<MissingHelmetDriverIssue> {
        val sorted = snapshots.sortedWith(
            compareBy<SlotSnapshotForValidation>(
                { eraSortOrder(it.era) },
                { teamSortOrder(it.era, it.teamId) },
                { slotSortOrder(it.slotType) },
            ),
        )
        val result = ArrayList<MissingHelmetDriverIssue>()
        for (snap in sorted) {
            if (!isHelmetSlot(snap.slotType)) continue
            val shouldCheck = snap.hasPicked || snap.hasStaged || (snap.inherited != null && snap.flagOverride != null)
            if (!shouldCheck) continue
            val drvId = resolveEffectiveSlotDriverId(
                hasPicked = snap.hasPicked,
                pickedDriverId = snap.pickedDriverId,
                hasStaged = snap.hasStaged,
                stagedDriverId = snap.stagedDriverId,
                flagOverride = snap.flagOverride,
                inherited = snap.inherited,
            )
            if (drvId.isBlank()) {
                result.add(
                    MissingHelmetDriverIssue(
                        slotKey = snap.slotKey,
                        era = snap.era,
                        teamId = snap.teamId,
                        teamName = resolveModelTeamName(snap.era, snap.teamId),
                        slotType = snap.slotType,
                    ),
                )
            }
        }
        return result
    }

    internal fun formatMissingDisplayTeamToast(
        issues: List<MissingDisplayTeamIssue>,
        includeEra: Boolean = false,
    ): String {
        val first = issues.firstOrNull() ?: return ""
        val teamLabel = if (includeEra) "${first.teamName}（${LiveryConstants.eraShortName(first.era)}）" else first.teamName
        val base = "请为「$teamLabel」选择对应的涂装车队"
        val extra = issues.size - 1
        return if (extra > 0) "$base（另有 $extra 处未选）" else base
    }

    internal fun formatMissingHelmetDriverToast(
        issues: List<MissingHelmetDriverIssue>,
        includeEra: Boolean = false,
    ): String {
        val first = issues.firstOrNull() ?: return ""
        val teamLabel = if (includeEra) "${first.teamName}（${LiveryConstants.eraShortName(first.era)}）" else first.teamName
        val base = "请为「$teamLabel」的${LiveryConstants.slotLabel(first.slotType)}选择对应的车手"
        val extra = issues.size - 1
        return if (extra > 0) "$base（另有 $extra 处未选）" else base
    }
}
