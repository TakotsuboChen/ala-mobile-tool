package tools.alamobile.mod.livery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveryUploadSlotLogicTest {

    private fun makeInherited(
        era: Int = LiveryConstants.ERA_ACTIVE_AERO,
        teamId: Int = 11,
        slotType: String = LiveryConstants.SLOT_HELMET_2,
        paintMetallic: Int = 0,
        finishMatte: Int = 0,
        displayTeamId: String = "",
        driverId: String = "lewis-hamilton",
        driverName: String = "刘易斯·汉密尔顿",
    ) = LiveryItemDetail(
        id = "item-$era-$teamId-$slotType",
        era = era,
        eraName = LiveryConstants.eraShortName(era),
        teamId = teamId,
        teamName = LiveryConstants.findTeam(teamId)?.teamName.orEmpty(),
        slotType = slotType,
        slotLabel = LiveryConstants.slotDisplayLabel(slotType, driverName),
        carOrDriverId = 0,
        paintMetallic = paintMetallic,
        finishMatte = finishMatte,
        canonicalName = "slot.aliv",
        previewUrl = "https://example.com/preview.png",
        blobSha256 = "abc",
        blobSize = 1024,
        itemVersion = 1L,
        authorUserId = "u1",
        authorUsername = "tester",
        updatedAt = "2026-12-26T00:00:00Z",
        displayTeamId = displayTeamId,
        displayTeamName = "",
        driverId = driverId,
        driverName = driverName,
    )

    private fun makeStaged(
        era: Int = LiveryConstants.ERA_ACTIVE_AERO,
        teamId: Int = 11,
        slotType: String = LiveryConstants.SLOT_HELMET_2,
        paintMetallic: Int = 0,
        finishMatte: Int = 0,
        displayTeamId: String = "",
        driverId: String = "",
        driverName: String = "",
    ) = SubmissionSlotPreview(
        slotKey = LiveryConstants.slotKey(era, teamId, slotType),
        era = era,
        teamId = teamId,
        teamName = LiveryConstants.findTeam(teamId)?.teamName.orEmpty(),
        slotType = slotType,
        slotLabel = LiveryConstants.slotDisplayLabel(slotType, driverName),
        paintMetallic = paintMetallic,
        finishMatte = finishMatte,
        width = 1024,
        height = 1024,
        previewUrl = "https://example.com/staged.png",
        displayTeamId = displayTeamId,
        displayTeamName = "",
        driverId = driverId,
        driverName = driverName,
    )

    @Test
    fun resolveEffectiveSlotDriverId_doesNotFallThroughInheritedWhenPickedOrStagedExists() {
        val inherited = makeInherited(driverId = "lewis-hamilton")

        // 本地新选但 driverId 为空：绝不穿透到 inherited，UI 应如实显示「选择车手」
        assertEquals(
            "",
            LiveryUploadSlotLogic.resolveEffectiveSlotDriverId(
                hasPicked = true,
                pickedDriverId = "",
                hasStaged = false,
                stagedDriverId = null,
                flagOverride = null,
                inherited = inherited,
            ),
        )

        // 服务端暂存槽位（例如切网 PATCH 失败或旧草稿恢复）driverId 为空：同样绝不穿透到 inherited
        assertEquals(
            "",
            LiveryUploadSlotLogic.resolveEffectiveSlotDriverId(
                hasPicked = false,
                pickedDriverId = null,
                hasStaged = true,
                stagedDriverId = "",
                flagOverride = null,
                inherited = inherited,
            ),
        )

        // 仅有 inherited 时正常返回原车手
        assertEquals(
            "lewis-hamilton",
            LiveryUploadSlotLogic.resolveEffectiveSlotDriverId(
                hasPicked = false,
                pickedDriverId = null,
                hasStaged = false,
                stagedDriverId = null,
                flagOverride = null,
                inherited = inherited,
            ),
        )

        // 仅有 inherited 且切换了涂装车队导致 flagOverride.driverId 清空时，返回 ""
        val clearedByTeamChange = SlotFlagOverridePayload(
            slotKey = "1:11:helmet_2",
            paintMetallic = 0,
            finishMatte = 0,
            displayTeamId = "mclaren",
            driverId = "",
        )
        assertEquals(
            "",
            LiveryUploadSlotLogic.resolveEffectiveSlotDriverId(
                hasPicked = false,
                pickedDriverId = null,
                hasStaged = false,
                stagedDriverId = null,
                flagOverride = clearedByTeamChange,
                inherited = inherited.copy(displayTeamId = "ferrari"),
            ),
        )
    }

    @Test
    fun resolvePickedSlotMetadata_inheritsDriverOnReplaceAndClearsAfterDeleteOrTeamSwitch() {
        val inherited = makeInherited(
            paintMetallic = 1,
            finishMatte = 1,
            displayTeamId = "ferrari",
            driverId = "lewis-hamilton",
        )

        // 直接替换已有头盔图片：自动继承原车手与漆面
        val replaced = LiveryUploadSlotLogic.resolvePickedSlotMetadata(
            slotType = LiveryConstants.SLOT_HELMET_2,
            hasPrevPicked = false,
            prevPickedMetallic = null,
            prevPickedMatte = null,
            prevPickedDisplayTeamId = null,
            prevPickedDriverId = null,
            prevStaged = null,
            prevOverride = null,
            prevInherited = inherited,
            wasDeletedInherited = false,
            teamDisplayPairing = "ferrari",
            needsDisplayTeamSplit = false,
        )
        assertEquals("lewis-hamilton", replaced.driverId)
        assertEquals("", replaced.displayTeamId)
        assertEquals(1, replaced.paintMetallic)
        assertEquals(1, replaced.finishMatte)

        // 先删除旧头盔再新选：不继承已删旧图的车手
        val pickedAfterDelete = LiveryUploadSlotLogic.resolvePickedSlotMetadata(
            slotType = LiveryConstants.SLOT_HELMET_2,
            hasPrevPicked = false,
            prevPickedMetallic = null,
            prevPickedMatte = null,
            prevPickedDisplayTeamId = null,
            prevPickedDriverId = null,
            prevStaged = null,
            prevOverride = null,
            prevInherited = inherited,
            wasDeletedInherited = true,
            teamDisplayPairing = "ferrari",
            needsDisplayTeamSplit = true,
        )
        assertEquals("", pickedAfterDelete.driverId)
        assertEquals("ferrari", pickedAfterDelete.displayTeamId)

        // 拆分年份且已将模型车队改配到新涂装车队：替换头盔图不继承旧车队的车手
        val switchedTeam = LiveryUploadSlotLogic.resolvePickedSlotMetadata(
            slotType = LiveryConstants.SLOT_HELMET_2,
            hasPrevPicked = false,
            prevPickedMetallic = null,
            prevPickedMatte = null,
            prevPickedDisplayTeamId = null,
            prevPickedDriverId = null,
            prevStaged = null,
            prevOverride = null,
            prevInherited = inherited,
            wasDeletedInherited = false,
            teamDisplayPairing = "mclaren",
            needsDisplayTeamSplit = true,
        )
        assertEquals("mclaren", switchedTeam.displayTeamId)
        assertEquals("", switchedTeam.driverId)

        // 替换已有 staged 头盔：沿用 staged 车手
        val replacedStaged = LiveryUploadSlotLogic.resolvePickedSlotMetadata(
            slotType = LiveryConstants.SLOT_HELMET_1,
            hasPrevPicked = false,
            prevPickedMetallic = null,
            prevPickedMatte = null,
            prevPickedDisplayTeamId = null,
            prevPickedDriverId = null,
            prevStaged = makeStaged(teamId = 10, slotType = LiveryConstants.SLOT_HELMET_1, driverId = "george-russell"),
            prevOverride = null,
            prevInherited = null,
            wasDeletedInherited = false,
            teamDisplayPairing = null,
            needsDisplayTeamSplit = false,
        )
        assertEquals("george-russell", replacedStaged.driverId)
    }

    @Test
    fun hasSlotFlagsChangedDuringUpload_detectsDriverFinishAndDisplayTeamEdits() {
        assertFalse(
            LiveryUploadSlotLogic.hasSlotFlagsChangedDuringUpload(
                sentMetallic = 0,
                sentMatte = 1,
                sentDisplayTeamId = "ferrari",
                sentDriverId = "lewis-hamilton",
                latestMetallic = 0,
                latestMatte = 1,
                latestDisplayTeamId = "ferrari",
                latestDriverId = "lewis-hamilton",
            ),
        )
        assertTrue(
            LiveryUploadSlotLogic.hasSlotFlagsChangedDuringUpload(
                sentMetallic = 0,
                sentMatte = 0,
                sentDisplayTeamId = "",
                sentDriverId = "",
                latestMetallic = 0,
                latestMatte = 0,
                latestDisplayTeamId = "",
                latestDriverId = "charles-leclerc",
            ),
        )
        assertTrue(
            LiveryUploadSlotLogic.hasSlotFlagsChangedDuringUpload(
                sentMetallic = 0,
                sentMatte = 0,
                sentDisplayTeamId = "ferrari",
                sentDriverId = "",
                latestMetallic = 1,
                latestMatte = 0,
                latestDisplayTeamId = "ferrari",
                latestDriverId = "",
            ),
        )
    }

    @Test
    fun findMissingHelmetDrivers_sortsDeterministicallyCoversOverridesAndFormatsCount() {
        val teams = LiveryConstants.teamsForEra(LiveryConstants.ERA_ACTIVE_AERO)
        assertTrue(teams.size >= 2)
        val firstTeam = teams[0]
        val secondTeam = teams[1]

        val snapshots = listOf(
            // 第二支车队二号头盔：staged 缺车手（即使底层 inherited 有车手也必须报缺）
            LiveryUploadSlotLogic.SlotSnapshotForValidation(
                slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, secondTeam.teamId, LiveryConstants.SLOT_HELMET_2),
                era = LiveryConstants.ERA_ACTIVE_AERO,
                teamId = secondTeam.teamId,
                slotType = LiveryConstants.SLOT_HELMET_2,
                hasPicked = false,
                pickedDisplayTeamId = null,
                pickedDriverId = null,
                hasStaged = true,
                stagedDisplayTeamId = "",
                stagedDriverId = "",
                flagOverride = null,
                inherited = makeInherited(teamId = secondTeam.teamId, slotType = LiveryConstants.SLOT_HELMET_2, driverId = "lewis-hamilton"),
            ),
            // 第一支车队一号头盔：仅修改了 flagOverride 导致清空车手，也必须检出且排在最前
            LiveryUploadSlotLogic.SlotSnapshotForValidation(
                slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, firstTeam.teamId, LiveryConstants.SLOT_HELMET_1),
                era = LiveryConstants.ERA_ACTIVE_AERO,
                teamId = firstTeam.teamId,
                slotType = LiveryConstants.SLOT_HELMET_1,
                hasPicked = false,
                pickedDisplayTeamId = null,
                pickedDriverId = null,
                hasStaged = false,
                stagedDisplayTeamId = null,
                stagedDriverId = null,
                flagOverride = SlotFlagOverridePayload(
                    slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, firstTeam.teamId, LiveryConstants.SLOT_HELMET_1),
                    paintMetallic = 0,
                    finishMatte = 0,
                    displayTeamId = "mclaren",
                    driverId = "",
                ),
                inherited = makeInherited(
                    teamId = firstTeam.teamId,
                    slotType = LiveryConstants.SLOT_HELMET_1,
                    displayTeamId = "mercedes",
                    driverId = "george-russell",
                ),
            ),
            // 未改动的历史 inherited 即使原本 driverId 为空，也不应阻塞增量编辑
            LiveryUploadSlotLogic.SlotSnapshotForValidation(
                slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, firstTeam.teamId, LiveryConstants.SLOT_HELMET_2),
                era = LiveryConstants.ERA_ACTIVE_AERO,
                teamId = firstTeam.teamId,
                slotType = LiveryConstants.SLOT_HELMET_2,
                hasPicked = false,
                pickedDisplayTeamId = null,
                pickedDriverId = null,
                hasStaged = false,
                stagedDisplayTeamId = null,
                stagedDriverId = null,
                flagOverride = null,
                inherited = makeInherited(teamId = firstTeam.teamId, slotType = LiveryConstants.SLOT_HELMET_2, driverId = ""),
            ),
        )

        val issues = LiveryUploadSlotLogic.findMissingHelmetDrivers(snapshots)
        assertEquals(2, issues.size)
        assertEquals(firstTeam.teamId, issues[0].teamId)
        assertEquals(LiveryConstants.SLOT_HELMET_1, issues[0].slotType)
        assertEquals(secondTeam.teamId, issues[1].teamId)
        assertEquals(LiveryConstants.SLOT_HELMET_2, issues[1].slotType)

        assertEquals(
            "请为「${firstTeam.teamName}」的一号车手头盔选择对应的车手（另有 1 处未选）",
            LiveryUploadSlotLogic.formatMissingHelmetDriverToast(issues, includeEra = false),
        )
        assertEquals(
            "请为「${secondTeam.teamName}」的二号车手头盔选择对应的车手",
            LiveryUploadSlotLogic.formatMissingHelmetDriverToast(listOf(issues[1]), includeEra = false),
        )
        assertEquals(
            "请为「${firstTeam.teamName}（主动空力）」的一号车手头盔选择对应的车手（另有 1 处未选）",
            LiveryUploadSlotLogic.formatMissingHelmetDriverToast(issues, includeEra = true),
        )
    }

    @Test
    fun findMissingDisplayTeams_deduplicatesByTeamAndFormatsToast() {
        val teams = LiveryConstants.teamsForEra(LiveryConstants.ERA_ACTIVE_AERO)
        val t0 = teams[0]
        val t1 = teams[1]

        val snapshots = listOf(
            LiveryUploadSlotLogic.SlotSnapshotForValidation(
                slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, t1.teamId, LiveryConstants.SLOT_LIVERY),
                era = LiveryConstants.ERA_ACTIVE_AERO,
                teamId = t1.teamId,
                slotType = LiveryConstants.SLOT_LIVERY,
                hasPicked = true,
                pickedDisplayTeamId = "",
                pickedDriverId = "",
                hasStaged = false,
                stagedDisplayTeamId = null,
                stagedDriverId = null,
                flagOverride = null,
                inherited = null,
            ),
            LiveryUploadSlotLogic.SlotSnapshotForValidation(
                slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, t0.teamId, LiveryConstants.SLOT_LIVERY),
                era = LiveryConstants.ERA_ACTIVE_AERO,
                teamId = t0.teamId,
                slotType = LiveryConstants.SLOT_LIVERY,
                hasPicked = true,
                pickedDisplayTeamId = "",
                pickedDriverId = "",
                hasStaged = false,
                stagedDisplayTeamId = null,
                stagedDriverId = null,
                flagOverride = null,
                inherited = null,
            ),
            LiveryUploadSlotLogic.SlotSnapshotForValidation(
                slotKey = LiveryConstants.slotKey(LiveryConstants.ERA_ACTIVE_AERO, t0.teamId, LiveryConstants.SLOT_SUIT),
                era = LiveryConstants.ERA_ACTIVE_AERO,
                teamId = t0.teamId,
                slotType = LiveryConstants.SLOT_SUIT,
                hasPicked = true,
                pickedDisplayTeamId = "",
                pickedDriverId = "",
                hasStaged = false,
                stagedDisplayTeamId = null,
                stagedDriverId = null,
                flagOverride = null,
                inherited = null,
            ),
        )

        val issues = LiveryUploadSlotLogic.findMissingDisplayTeams(snapshots, emptyMap())
        assertEquals(2, issues.size)
        assertEquals(t0.teamId, issues[0].teamId)
        assertEquals(t1.teamId, issues[1].teamId)
        assertEquals(
            "请为「${t0.teamName}」选择对应的涂装车队（另有 1 处未选）",
            LiveryUploadSlotLogic.formatMissingDisplayTeamToast(issues),
        )
    }
}
