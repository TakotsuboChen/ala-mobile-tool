package tools.alamobile.mod.livery

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LiverySwapReuseAndMetaTest {

    private fun runTwoPhaseOnTempDir(
        rootDir: File,
        items: List<LiveryClient.LocalReusePlanItem>,
        localBlobIndex: Map<Pair<String, Int>, String>,
    ): LiveryClient.TwoPhaseReuseResult = LiveryClient.executeTwoPhaseLocalReuse(
        items = items,
        localBlobIndex = localBlobIndex,
        isTargetAlreadyValid = { rel, expectedSha, expectedSize ->
            val f = File(rootDir, rel)
            f.isFile && f.length() == expectedSize.toLong() &&
                LiveryStore.sha256Hex(f).equals(expectedSha, ignoreCase = true)
        },
        stageCopyAndVerify = { srcRel, stageRel, expectedSha ->
            val src = File(rootDir, srcRel)
            if (!src.isFile) {
                false
            } else {
                val stage = File(rootDir, stageRel)
                stage.parentFile?.mkdirs()
                src.copyTo(stage, overwrite = true)
                LiveryStore.sha256Hex(stage).equals(expectedSha, ignoreCase = true)
            }
        },
        commitStage = { stageRel, dstRel ->
            val stage = File(rootDir, stageRel)
            val dst = File(rootDir, dstRel)
            dst.parentFile?.mkdirs()
            stage.isFile && (stage.renameTo(dst) || run {
                stage.copyTo(dst, overwrite = true)
                stage.delete()
                true
            })
        },
        cleanupStage = { stageRel ->
            File(rootDir, stageRel).delete()
        },
    )

    @Test
    fun twoPhaseReuse_swappedHelmetsWithSameItemIds_preservesBothContents() {
        val dir = Files.createTempDirectory("livery-swap-2").toFile()
        try {
            val norrisBytes = "ALIV1-NORRIS-HELMET-DATA-187194".toByteArray()
            val piastriBytes = "ALIV1-PIASTRI-HELMET-DATA-753007-LONGER-PAYLOAD".toByteArray()
            val shaNorris = LiveryStore.sha256Hex(norrisBytes)
            val shaPiastri = LiveryStore.sha256Hex(piastriBytes)

            val relA = "liveries/blobs/item-helmet-1.aliv"
            val relB = "liveries/blobs/item-helmet-2.aliv"
            File(dir, relA).apply { parentFile.mkdirs(); writeBytes(norrisBytes) }
            File(dir, relB).apply { parentFile.mkdirs(); writeBytes(piastriBytes) }

            val localIndex = mapOf(
                (shaNorris to norrisBytes.size) to relA,
                (shaPiastri to piastriBytes.size) to relB,
            )

            // 服务端互换 helmet_1 / helmet_2，itemId 保持不变，且 helmet_1 排在 helmet_2 前面
            val plan = listOf(
                LiveryClient.LocalReusePlanItem(0, relA, shaPiastri, piastriBytes.size),
                LiveryClient.LocalReusePlanItem(1, relB, shaNorris, norrisBytes.size),
            )

            val res = runTwoPhaseOnTempDir(dir, plan, localIndex)

            assertEquals(setOf(0, 1), res.reusedIndices)
            assertTrue(res.remoteIndices.isEmpty())
            assertArrayEquals(piastriBytes, File(dir, relA).readBytes())
            assertArrayEquals(norrisBytes, File(dir, relB).readBytes())
            assertFalse(File(dir, "$relA.stage").exists())
            assertFalse(File(dir, "$relB.stage").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun twoPhaseReuse_threeWayCycle_rotatesAllFilesCleanly() {
        val dir = Files.createTempDirectory("livery-swap-3").toFile()
        try {
            val bytesA = "BLOB-AAA-111".toByteArray()
            val bytesB = "BLOB-BBB-2222".toByteArray()
            val bytesC = "BLOB-CCC-33333".toByteArray()
            val shaA = LiveryStore.sha256Hex(bytesA)
            val shaB = LiveryStore.sha256Hex(bytesB)
            val shaC = LiveryStore.sha256Hex(bytesC)

            val relA = "liveries/blobs/a.aliv"
            val relB = "liveries/blobs/b.aliv"
            val relC = "liveries/blobs/c.aliv"
            File(dir, relA).apply { parentFile.mkdirs(); writeBytes(bytesA) }
            File(dir, relB).apply { parentFile.mkdirs(); writeBytes(bytesB) }
            File(dir, relC).apply { parentFile.mkdirs(); writeBytes(bytesC) }

            val localIndex = mapOf(
                (shaA to bytesA.size) to relA,
                (shaB to bytesB.size) to relB,
                (shaC to bytesC.size) to relC,
            )
            // A <- B, B <- C, C <- A
            val plan = listOf(
                LiveryClient.LocalReusePlanItem(0, relA, shaB, bytesB.size),
                LiveryClient.LocalReusePlanItem(1, relB, shaC, bytesC.size),
                LiveryClient.LocalReusePlanItem(2, relC, shaA, bytesA.size),
            )

            val res = runTwoPhaseOnTempDir(dir, plan, localIndex)

            assertEquals(setOf(0, 1, 2), res.reusedIndices)
            assertTrue(res.remoteIndices.isEmpty())
            assertArrayEquals(bytesB, File(dir, relA).readBytes())
            assertArrayEquals(bytesC, File(dir, relB).readBytes())
            assertArrayEquals(bytesA, File(dir, relC).readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun twoPhaseReuse_corruptedSourceOnDisk_fallsBackToRemoteDownload() {
        val dir = Files.createTempDirectory("livery-swap-corrupt").toFile()
        try {
            val expectedNorris = "EXPECTED-NORRIS-BYTES".toByteArray()
            val corruptedSameLen = "CORRUPT!-NORRIS-BYTES".toByteArray()
            assertEquals(expectedNorris.size, corruptedSameLen.size)
            val shaNorris = LiveryStore.sha256Hex(expectedNorris)

            val relSrc = "liveries/blobs/old.aliv"
            val relDst = "liveries/blobs/new.aliv"
            File(dir, relSrc).apply { parentFile.mkdirs(); writeBytes(corruptedSameLen) }

            val plan = listOf(
                LiveryClient.LocalReusePlanItem(0, relDst, shaNorris, expectedNorris.size),
            )
            // 即使索引谎称 relSrc 拥有 shaNorris，暂存阶段 SHA-256 校验必须识破并回退网络下载
            val res = runTwoPhaseOnTempDir(dir, plan, mapOf((shaNorris to expectedNorris.size) to relSrc))

            assertTrue(res.reusedIndices.isEmpty())
            assertEquals(listOf(0), res.remoteIndices)
            assertFalse(File(dir, relDst).exists())
            assertFalse(File(dir, "$relDst.stage").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun shouldSyncSlotMeta_blocksCrossVersionMetadataOverwriteOnSwappedBlobs() {
        val shaNorris = "9612bbe52db0ddfb000000000000000000000000000000000000000000000000"
        val shaPiastri = "641424157d9c56e6000000000000000000000000000000000000000000000000"

        // 本地仍是旧版 Norris 贴图，远端该槽位已互换为 Piastri 贴图：严禁覆写车手名
        assertFalse(LiveryStore.shouldSyncSlotMeta(shaNorris, shaPiastri, 15L, 16L))
        // 同贴图 SHA-256（含大小写差异）：允许补写元数据
        assertTrue(LiveryStore.shouldSyncSlotMeta(shaPiastri, shaPiastri.uppercase(), 15L, 16L))
        // 缺少 SHA-256 时按版本门控：旧版本不允许、同/新版本允许
        assertFalse(LiveryStore.shouldSyncSlotMeta("", shaPiastri, 15L, 16L))
        assertTrue(LiveryStore.shouldSyncSlotMeta("", shaPiastri, 16L, 16L))
    }

    @Test
    fun activeAeroHelmetTCamLabel_onlyAppliesToActiveAeroHelmets() {
        assertEquals("黄色 T 架", LiveryConstants.activeAeroHelmetTCamLabel(LiveryConstants.ERA_ACTIVE_AERO, LiveryConstants.SLOT_HELMET_1))
        assertEquals("黑色 T 架", LiveryConstants.activeAeroHelmetTCamLabel(LiveryConstants.ERA_ACTIVE_AERO, LiveryConstants.SLOT_HELMET_2))
        assertNull(LiveryConstants.activeAeroHelmetTCamLabel(LiveryConstants.ERA_ACTIVE_AERO, LiveryConstants.SLOT_LIVERY))
        assertNull(LiveryConstants.activeAeroHelmetTCamLabel(LiveryConstants.ERA_ACTIVE_AERO, LiveryConstants.SLOT_SUIT))
        assertNull(LiveryConstants.activeAeroHelmetTCamLabel(LiveryConstants.ERA_GROUND_EFFECT, LiveryConstants.SLOT_HELMET_1))
        assertNull(LiveryConstants.activeAeroHelmetTCamLabel(LiveryConstants.ERA_GROUND_EFFECT, LiveryConstants.SLOT_HELMET_2))
    }
}
