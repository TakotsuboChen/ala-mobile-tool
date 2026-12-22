// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CameraPresetStateTest {
    private val field = CameraField.FOV.ordinal
    private val mask = 1 shl field
    private fun value(fov: Int) = SavedCamera(mask, defaults(T_CAM).apply { this[field] = fov.toFloat() })
    private fun fov(store: CameraPresetSync, name: String) = store.load(name)?.values?.get(field)?.toInt()
    private fun fresh() = CameraPresetSync(TestCameraData())
    private fun id() = UUID.randomUUID().toString()

    private fun read(game: CameraPresetSync, server: CameraPresetSync) {
        game.reconcile(server.serverSnapshot(), server.authoritative())
    }

    private fun exchange(game: CameraPresetSync, server: CameraPresetSync): PresetMutation {
        val request = checkNotNull(game.nextMutation())
        assertTrue(game.acknowledge(request.id, server.applyMutation(request)))
        read(game, server)
        return request
    }

    private fun hiddenRoad(game: CameraPresetSync, server: CameraPresetSync) {
        repeat(31) { assertTrue(server.saveServer("remote-$it", value(60), null)) }
        assertTrue(server.saveServer("road", value(75), null))
        repeat(32) { assertTrue(game.editLocal("local-$it", value(60), null)) }
        read(game, server)
        assertEquals(32, game.names().size)
        assertNull(game.visibleVersion("road", true))
        repeat(32) {
            val name = "local-$it"
            assertTrue(game.editLocal(name, null, checkNotNull(game.visibleVersion(name, true))))
        }
        assertNull(game.nextMutation())
    }

    @Test fun hiddenRemoteNameDoesNotAuthorizeOverwrite() {
        val game = fresh()
        val server = fresh()
        hiddenRoad(game, server)
        assertTrue(game.editLocal("road", value(66), null))
        read(game, server)
        assertEquals(listOf("road"), game.conflicts())
        assertNull(game.nextMutation())
        assertEquals(75, fov(server, "road"))
        assertEquals(66, fov(game, "road"))
        assertTrue(game.renameConflict("road", "my-road", checkNotNull(game.conflictId("road"))))
        assertTrue(game.full())
        assertTrue(server.deleteServer("remote-0", checkNotNull(server.visibleVersion("remote-0", false))))
        read(game, server)
        exchange(game, server)
        assertEquals(75, fov(server, "road"))
        assertEquals(66, fov(server, "my-road"))
    }

    @Test fun cancellingUnsentCreateNeverEmitsDelete() {
        val game = fresh()
        val server = fresh()
        hiddenRoad(game, server)
        assertTrue(game.editLocal("road", value(66), null))
        assertTrue(game.editLocal("road", null, checkNotNull(game.visibleVersion("road", true))))
        assertNull(game.nextMutation())
        read(game, server)
        assertEquals(75, fov(server, "road"))
        assertEquals(75, fov(game, "road"))
    }

    @Test fun cancelledInFlightCreateDeletesOnlyItsOwnCommittedVersionAfterRestart() {
        val prefs = TestCameraData()
        var game = CameraPresetSync(prefs)
        val server = fresh()
        assertTrue(game.editLocal("road", value(66), null))
        val create = checkNotNull(game.nextMutation())
        assertEquals(PresetReply.APPLIED, server.applyMutation(create).code)
        assertTrue(game.editLocal("road", null, checkNotNull(game.visibleVersion("road", true))))
        game = CameraPresetSync(prefs)
        read(game, server)
        assertEquals(create.id, game.nextMutation()?.id)
        assertTrue(game.acknowledge(create.id, server.applyMutation(create)))
        val deletion = exchange(game, server)
        assertEquals(create.id, deletion.expected)
        assertNull(fov(server, "road"))
        assertFalse(game.acknowledge(create.id, PresetReceipt(PresetReply.APPLIED, create.id)))
    }

    @Test fun inFlightCreateConflictFollowedByCancelPreservesRemote() {
        val game = fresh()
        val server = fresh()
        assertTrue(game.editLocal("road", value(66), null))
        val pending = checkNotNull(game.nextMutation())
        assertTrue(server.saveServer("road", value(75), null))
        assertTrue(game.editLocal("road", null, checkNotNull(game.visibleVersion("road", true))))
        assertTrue(game.acknowledge(pending.id, server.applyMutation(pending)))
        read(game, server)
        assertNull(game.nextMutation())
        assertEquals(75, fov(server, "road"))
    }

    @Test fun confirmedEditsAndDeletesRejectRemoteABAAndStaleDialog() {
        val game = fresh()
        val server = fresh()
        assertTrue(server.saveServer("road", value(75), null))
        val old = checkNotNull(server.visibleVersion("road", false))
        read(game, server)
        assertTrue(game.editLocal("road", value(66), old))
        val update = checkNotNull(game.nextMutation())
        assertTrue(server.deleteServer("road", old))
        assertTrue(server.saveServer("road", value(75), null))
        assertNotEquals(old, server.visibleVersion("road", false))
        assertEquals(PresetReply.CONFLICT, server.applyMutation(update).code)
        assertTrue(game.acknowledge(update.id, server.applyMutation(update)))
        read(game, server)
        assertTrue(game.useRemote("road", checkNotNull(game.conflictId("road"))))
        read(game, server)
        assertFalse(game.editLocal("road", null, old))
        assertEquals(75, fov(server, "road"))
    }

    @Test fun lostReplyAndContinuousEditsNeverSendAnotherNameBeforeRetry() {
        val prefs = TestCameraData()
        val game = CameraPresetSync(prefs)
        val server = fresh()
        assertTrue(game.editLocal("road", value(60), null))
        val first = checkNotNull(game.nextMutation())
        assertEquals(PresetReply.APPLIED, server.applyMutation(first).code)
        repeat(20) { assertTrue(game.editLocal("road", value(61 + it), game.visibleVersion("road", true))) }
        assertTrue(game.editLocal("other", value(70), null))
        val reopened = CameraPresetSync(prefs)
        assertEquals(first.id, reopened.nextMutation()?.id)
        assertEquals(PresetReply.REPLAYED, server.applyMutation(first).code)
        assertTrue(reopened.acknowledge(first.id, server.applyMutation(first)))
        val next = exchange(reopened, server)
        assertEquals(first.id, next.expected)
        assertEquals(80, fov(server, "road"))
        assertFalse(reopened.acknowledge(first.id, PresetReceipt(PresetReply.REPLAYED, first.id)))
        exchange(reopened, server)
        assertEquals(70, fov(server, "other"))
    }

    @Test fun undoOfUnsentDeleteRetainsTheConfirmedRemoteVersion() {
        val game = fresh()
        val server = fresh()
        assertTrue(server.saveServer("road", value(75), null))
        read(game, server)
        val original = checkNotNull(game.visibleVersion("road", true))
        assertTrue(game.editLocal("road", null, original))
        assertTrue(game.editLocal("road", value(75), null))
        assertTrue(game.conflicts().isEmpty())
        assertEquals(original, exchange(game, server).expected)
        assertTrue(game.editLocal("road", null, checkNotNull(game.visibleVersion("road", true))))
        exchange(game, server)
        assertNull(fov(server, "road"))
    }

    @Test fun deleteUndoAndRedoUseNewVersions() {
        val game = fresh()
        val server = fresh()
        assertTrue(server.saveServer("road", value(75), null))
        read(game, server)
        val original = checkNotNull(game.visibleVersion("road", true))
        assertTrue(game.editLocal("road", null, original))
        val deletion = checkNotNull(game.nextMutation())
        assertTrue(game.editLocal("road", value(75), null))
        assertTrue(game.acknowledge(deletion.id, server.applyMutation(deletion)))
        read(game, server)
        val restored = exchange(game, server)
        assertNotEquals(original, restored.id)
        assertTrue(game.editLocal("road", null, restored.id))
        exchange(game, server)
        assertNull(fov(server, "road"))
    }

    @Test fun replayReceiptCannotAuthorizeAnAlteredRequestOrResurrectDeletedRecord() {
        val server = fresh()
        val creation = PresetMutation("road", id(), null, value(65))
        assertEquals(PresetReply.APPLIED, server.applyMutation(creation).code)
        assertEquals(PresetReply.CONFLICT, server.applyMutation(creation.copy(value = value(69))).code)
        assertEquals(65, fov(server, "road"))
        assertTrue(server.deleteServer("road", creation.id))
        assertEquals(PresetReply.REPLAYED, server.applyMutation(creation).code)
        assertNull(fov(server, "road"))
    }

    @Test fun legacyLocalPresetStillRequiresConfirmationOffline() {
        val prefs = TestCameraData()
        val legacy = CameraStore(prefs)
        assertTrue(legacy.restore(CameraBackup(emptyMap(), mapOf("road" to value(66)))))
        val game = CameraPresetSync(prefs)
        assertFalse(game.editLocal("road", value(69), null))
        val localId = checkNotNull(game.visibleVersion("road", true))
        assertTrue(game.editLocal("road", value(70), localId))
        val server = fresh()
        assertTrue(server.saveServer("road", value(75), null))
        read(game, server)
        assertEquals(listOf("road"), game.conflicts())
        assertNull(game.nextMutation())
        assertEquals(75, fov(server, "road"))
        assertEquals(70, fov(game, "road"))
    }

    @Test fun legacySavesMigrateWithoutInventingOverwriteOrDeletePermission() {
        val prefs = TestCameraData()
        val legacy = CameraStore(prefs)
        assertTrue(legacy.restore(CameraBackup(emptyMap(), mapOf("road" to value(66), "portable" to value(70)))))
        prefs.write {
            it["tuning-v2.saved-pending.road"] = true
            it["tuning-v2.saved-pending.portable"] = true
            it["tuning-v2.saved-pending.do-not-delete"] = false
        }
        val game = CameraPresetSync(prefs)
        val server = fresh()
        assertTrue(server.saveServer("road", value(75), null))
        assertTrue(server.saveServer("do-not-delete", value(76), null))
        read(game, server)
        assertEquals(listOf("road"), game.conflicts())
        assertEquals("portable", exchange(game, server).name)
        assertNull(game.nextMutation())
        assertEquals(75, fov(server, "road"))
        assertEquals(76, fov(server, "do-not-delete"))
        assertEquals(70, fov(server, "portable"))
    }

    @Test fun interleavedOperationsPreserveVersionAndCapacityInvariants() {
        repeat(12) { seed ->
            val random = Random(seed)
            val prefs = TestCameraData()
            var game = CameraPresetSync(prefs)
            val server = fresh()
            var delayed: Pair<PresetMutation, PresetReceipt>? = null
            repeat(120) {
                val name = "slot-${random.nextInt(36)}"
                when (random.nextInt(8)) {
                    0, 1 -> game.editLocal(name, value(55 + random.nextInt(25)), game.visibleVersion(name, true))
                    2 -> game.visibleVersion(name, true)?.let { game.editLocal(name, null, it) }
                    3 -> server.saveServer(name, value(75), server.visibleVersion(name, false))
                    4 -> server.visibleVersion(name, false)?.let { server.deleteServer(name, it) }
                    5 -> read(game, server)
                    6 -> if (delayed == null) game.nextMutation()?.let { request ->
                        val before = server.visibleVersion(request.name, false)
                        val result = server.applyMutation(request)
                        if (result.code == PresetReply.APPLIED) assertEquals(request.expected, before)
                        if (result.code == PresetReply.CONFLICT || result.code == PresetReply.FULL) {
                            assertEquals(before, server.visibleVersion(request.name, false))
                        }
                        delayed = request to result
                    }
                    7 -> {
                        game = CameraPresetSync(prefs)
                        assertFalse(game.acknowledge(id(), PresetReceipt(PresetReply.CONFLICT)))
                        delayed?.let { (request, result) -> assertTrue(game.acknowledge(request.id, result)) }
                        delayed = null
                    }
                }
                assertTrue(game.names().size <= MAX_PRESETS)
                assertTrue(server.names().size <= MAX_PRESETS)
            }
        }
    }
}
