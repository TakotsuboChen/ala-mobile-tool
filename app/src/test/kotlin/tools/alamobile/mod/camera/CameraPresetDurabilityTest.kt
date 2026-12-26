// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

internal enum class WriteFailure { BEFORE_WRITE, DURING_WRITE }

internal class TestCameraData(private var committed: Map<String, Any> = emptyMap()) : CameraData {
    var failure: WriteFailure? = null

    override fun <T> read(block: (Map<String, Any>) -> T): T = block(document())

    override fun <T> write(block: (MutableMap<String, Any>) -> T): T = transaction(null, block)

    override fun <T> writeReceipt(id: String, block: (MutableMap<String, Any>) -> T): T = transaction(id, block)

    private fun <T> transaction(id: String?, block: (MutableMap<String, Any>) -> T): T {
        if (failure == WriteFailure.BEFORE_WRITE) fail()
        val working = document().toMutableMap()
        val receiptKey = id?.let { CAMERA_RECEIPT_PREFIX + it }
        receiptKey?.let { key -> committed[key]?.let { working[key] = it } }
        val result = block(working)
        val receipts = committed.filterKeys { it.startsWith(CAMERA_RECEIPT_PREFIX) }.toMutableMap()
        receiptKey?.let { key -> working.remove(key)?.let { receipts[key] = it } }
        val next = working + receipts
        // A transaction can stage writes without making them visible to another reader.
        if (next != committed) {
            if (failure == WriteFailure.DURING_WRITE) fail()
            committed = next
        }
        return result
    }

    private fun document() = committed.filterKeys { !it.startsWith(CAMERA_RECEIPT_PREFIX) }

    fun snapshot() = committed.toMap()
    fun reopen() = TestCameraData(snapshot())

    private fun fail(): Nothing = throw CameraStorageException("Injected camera storage failure: $failure")
}

class CameraPresetDurabilityTest {
    private enum class Operation(val before: Int?, val after: Int?) {
        CREATE(null, 66), OVERWRITE(75, 66), DELETE(75, null),
    }

    private enum class Restart { CLIENT, RECEIVER, CLIENT_THEN_RECEIVER, RECEIVER_THEN_CLIENT }

    private fun read(client: CameraPresetSync, receiver: CameraPresetSync) {
        client.reconcile(receiver.serverSnapshot(), receiver.authoritative())
    }

    private inner class Session(val operation: Operation) {
        var gameData = TestCameraData()
        var receiverData = TestCameraData()
        var client = CameraPresetSync(gameData)
        var receiver = CameraPresetSync(receiverData)
        val originalVersion: String?

        init {
            operation.before?.let { assertTrue(receiver.saveServer(NAME, value(it), null)) }
            originalVersion = receiver.serverSnapshot()[NAME]?.version
            read(client, receiver)
            assertTrue(client.editLocal(NAME, operation.after?.let(::value), originalVersion))
            assertEquals(operation.after, fov(client))
        }

        fun freeze(): PresetMutation {
            val request = checkNotNull(client.nextMutation())
            assertEquals(NAME, request.name)
            assertEquals(originalVersion, request.expected)
            assertEquals(operation.after, fov(request.value))
            return request
        }

        fun reopenClient() {
            gameData = gameData.reopen()
            client = CameraPresetSync(gameData)
        }

        fun reopenReceiver() {
            receiverData = receiverData.reopen()
            receiver = CameraPresetSync(receiverData)
        }

        fun restart(order: Restart) {
            when (order) {
                Restart.CLIENT -> reopenClient()
                Restart.RECEIVER -> reopenReceiver()
                Restart.CLIENT_THEN_RECEIVER -> {
                    reopenClient()
                    reopenReceiver()
                }
                Restart.RECEIVER_THEN_CLIENT -> {
                    reopenReceiver()
                    reopenClient()
                }
            }
        }

        fun assertDelivered(request: PresetMutation, receipt: PresetReceipt) {
            assertEquals(request.id.takeIf { operation.after != null }, receipt.version)
            assertTrue(client.acknowledge(request.id, receipt))
            restart(Restart.CLIENT_THEN_RECEIVER)
            read(client, receiver)
            assertNull(client.nextMutation())
            assertNull(client.conflictId(NAME))
            assertEquals(operation.after, fov(client))
            assertEquals(operation.after, fov(receiver))
            assertEquals(receipt.version, receiver.serverSnapshot()[NAME]?.version)
            assertEquals(receipt.version, client.visibleVersion(NAME, true))
        }
    }

    @Test fun failedCreateHasNoReplayAndBothCopiesSurviveTheOriginalP1Sequence() {
        val s = Session(Operation.CREATE)
        val request = s.freeze()
        s.receiverData.failure = WriteFailure.DURING_WRITE
        assertThrows(CameraStorageException::class.java) { s.receiver.applyMutation(request) }
        assertNull(CameraPresetSync(s.receiverData.reopen()).load(NAME))
        assertEquals(66, fov(s.client))

        // Recovery on the original receiver instance must perform a real write, not replay memory.
        s.receiverData.failure = null
        val retry = s.receiver.applyMutation(request)
        assertEquals(PresetReply.APPLIED, retry.code)
        assertTrue(s.client.acknowledge(request.id, retry))
        s.restart(Restart.CLIENT_THEN_RECEIVER)
        read(s.client, s.receiver)
        assertEquals(66, fov(s.receiver))
        assertEquals(66, fov(s.client))
        assertNull(s.client.nextMutation())
    }

    @Test fun receiverFailureCannotPublishMutationOrReceiptForAnyOperation() {
        for (operation in Operation.entries) for (point in WriteFailure.entries) context(operation, point) {
            val s = Session(operation)
            val request = s.freeze()
            val clientBefore = s.gameData.snapshot()
            val receiverBefore = s.receiverData.snapshot()
            s.receiverData.failure = point
            repeat(3) {
                assertThrows(CameraStorageException::class.java) { s.receiver.applyMutation(request) }
                assertEquals(receiverBefore, s.receiverData.snapshot())
                assertEquals(operation.before, fov(s.receiver))
                assertEquals(request.id, s.client.nextMutation()?.id)
                assertEquals(clientBefore, s.gameData.snapshot())
            }
            s.restart(Restart.RECEIVER_THEN_CLIENT)
            assertEquals(operation.before, fov(s.receiver))
            assertEquals(operation.after, fov(s.client))
            assertEquals(request.id, s.client.nextMutation()?.id)
            assertEquals(PresetReply.APPLIED, s.receiver.applyMutation(request).code)
            s.reopenReceiver()
            val replay = s.receiver.applyMutation(request)
            assertEquals(PresetReply.REPLAYED, replay.code)
            s.assertDelivered(request, replay)
        }
    }

    @Test fun aLostSuccessReplaysTheSameRequestAcrossEachRestartOrder() {
        for (operation in Operation.entries) for (order in Restart.entries) context(operation, order) {
            val s = Session(operation)
            val request = s.freeze()
            val first = s.receiver.applyMutation(request)
            assertEquals(PresetReply.APPLIED, first.code)
            s.restart(order)
            read(s.client, s.receiver)
            val retried = s.freeze()
            assertEquals(request.id, retried.id)
            val receiverSnapshot = s.receiverData.snapshot()
            val replay = s.receiver.applyMutation(retried)
            assertEquals(PresetReply.REPLAYED, replay.code)
            assertEquals(first.version, replay.version)
            assertEquals(receiverSnapshot, s.receiverData.snapshot())
            s.assertDelivered(retried, replay)
        }
    }

    @Test fun freezingFailureCannotSendAnUndurableRequestEvenOnSameInstance() {
        for (operation in Operation.entries) for (point in WriteFailure.entries) context(operation, point) {
            val s = Session(operation)
            val before = s.gameData.snapshot()
            s.gameData.failure = point
            repeat(3) {
                assertNull(s.client.nextMutation())
                assertEquals(before, s.gameData.snapshot())
                assertEquals(operation.after, fov(s.client))
                assertEquals(operation.before, fov(s.receiver))
            }
            s.reopenClient()
            val request = s.freeze()
            s.reopenClient()
            assertEquals(request.id, s.client.nextMutation()?.id)
            val receipt = s.receiver.applyMutation(request)
            assertEquals(PresetReply.APPLIED, receipt.code)
            s.assertDelivered(request, receipt)
        }
    }

    @Test fun failedFreezeAllowsNewerEditBeforeReopenAndReconnect() {
        val s = Session(Operation.CREATE)
        val draftBeforeFailure = checkNotNull(s.client.visibleVersion(NAME, true))
        s.gameData.failure = WriteFailure.DURING_WRITE
        assertNull(s.client.nextMutation())
        assertNull(s.client.nextMutation())
        s.gameData.failure = null
        assertTrue(s.client.editLocal(NAME, value(70), draftBeforeFailure))
        val newer = checkNotNull(s.client.visibleVersion(NAME, true))
        s.restart(Restart.CLIENT_THEN_RECEIVER)
        assertFalse(s.client.acknowledge(draftBeforeFailure, PresetReceipt(PresetReply.APPLIED, draftBeforeFailure)))
        val request = checkNotNull(s.client.nextMutation())
        assertEquals(newer, request.id)
        assertEquals(70, fov(request.value))
        assertTrue(s.client.acknowledge(request.id, s.receiver.applyMutation(request)))
        s.restart(Restart.RECEIVER_THEN_CLIENT)
        read(s.client, s.receiver)
        assertEquals(70, fov(s.client))
        assertEquals(70, fov(s.receiver))
        assertNull(s.client.nextMutation())
    }

    @Test fun failedAcknowledgementRetainsBothFrozenRequestAndNewerDraft() {
        for (operation in Operation.entries) for (point in WriteFailure.entries) context(operation, point) {
            val s = Session(operation)
            val request = s.freeze()
            val first = s.receiver.applyMutation(request)
            assertEquals(PresetReply.APPLIED, first.code)
            assertTrue(s.client.editLocal(NAME, value(69), s.client.visibleVersion(NAME, true)))
            val newer = checkNotNull(s.client.visibleVersion(NAME, true))
            val before = s.gameData.snapshot()
            val closeEnoughVersion = if (first.version == null) request.id else null
            assertFalse(s.client.acknowledge(request.id, PresetReceipt(first.code, closeEnoughVersion)))
            assertFalse(s.client.acknowledge(newer, PresetReceipt(first.code, newer)))
            s.gameData.failure = point
            assertFalse(s.client.acknowledge(request.id, first))
            assertEquals(before, s.gameData.snapshot())
            s.restart(Restart.RECEIVER_THEN_CLIENT)
            assertEquals(before, s.gameData.snapshot())
            assertEquals(69, fov(s.client))
            assertEquals(newer, s.client.visibleVersion(NAME, true))
            assertEquals(request.id, s.client.nextMutation()?.id)
            val replay = s.receiver.applyMutation(request)
            assertEquals(PresetReply.REPLAYED, replay.code)
            assertTrue(s.client.acknowledge(request.id, replay))
            val next = checkNotNull(s.client.nextMutation())
            assertEquals(newer, next.id)
            assertEquals(first.version, next.expected)
            assertFalse(s.client.acknowledge(request.id, first))
            assertEquals(next.id, s.client.nextMutation()?.id)
            assertTrue(s.client.acknowledge(next.id, s.receiver.applyMutation(next)))
            s.restart(Restart.CLIENT_THEN_RECEIVER)
            read(s.client, s.receiver)
            assertEquals(69, fov(s.receiver))
            assertEquals(69, fov(s.client))
            assertNull(s.client.nextMutation())
        }
    }

    @Test fun failedRequestsCannotBypassNewNameAndVersionConflictsWhenReconnected() {
        for (operation in Operation.entries) context(operation) {
            val s = Session(operation)
            val request = s.freeze()
            s.receiverData.failure = WriteFailure.DURING_WRITE
            assertThrows(CameraStorageException::class.java) { s.receiver.applyMutation(request) }
            s.reopenReceiver()
            assertTrue(s.receiver.saveServer(NAME, value(79), s.originalVersion))
            val changedVersion = s.receiver.serverSnapshot()[NAME]?.version
            s.reopenClient()
            val conflict = s.receiver.applyMutation(checkNotNull(s.client.nextMutation()))
            assertEquals(PresetReply.CONFLICT, conflict.code)
            assertTrue(s.client.acknowledge(request.id, conflict))
            read(s.client, s.receiver)
            assertNull(s.client.nextMutation())
            assertEquals(79, fov(s.receiver))
            assertEquals(changedVersion, s.receiver.serverSnapshot()[NAME]?.version)
            assertEquals(operation.after, fov(s.client))
            val conflictId = checkNotNull(s.client.conflictId(NAME))
            if (operation == Operation.DELETE) assertTrue(s.client.useRemote(NAME, conflictId))
            else assertTrue(s.client.renameConflict(NAME, "my-road", conflictId))
            read(s.client, s.receiver)
            assertEquals(79, fov(s.client))
            if (operation != Operation.DELETE) {
                val renamed = checkNotNull(s.client.nextMutation())
                assertEquals("my-road", renamed.name)
                assertTrue(s.client.acknowledge(renamed.id, s.receiver.applyMutation(renamed)))
                assertEquals(operation.after, fov(s.receiver.load("my-road")))
            }
        }
    }

    @Test fun cancelledCreateStaysCancelledWhenAnEarlierConflictDoesNotArrive() {
        val s = Session(Operation.CREATE)
        val request = s.freeze()
        assertTrue(s.receiver.saveServer(NAME, value(75), null))
        val blockedBy = checkNotNull(s.receiver.visibleVersion(NAME, false))
        s.receiverData.failure = WriteFailure.DURING_WRITE
        assertThrows(CameraStorageException::class.java) { s.receiver.applyMutation(request) }
        s.receiverData.failure = null
        val conflict = s.receiver.applyMutation(request)
        assertEquals(PresetReply.CONFLICT, conflict.code)
        assertTrue(s.client.editLocal(NAME, null, s.client.visibleVersion(NAME, true)))
        assertTrue(s.receiver.deleteServer(NAME, blockedBy))
        s.restart(Restart.RECEIVER_THEN_CLIENT)

        val replay = s.receiver.applyMutation(checkNotNull(s.client.nextMutation()))
        assertEquals(conflict, replay)
        assertTrue(s.client.acknowledge(request.id, replay))
        assertFalse(s.client.acknowledge(request.id, conflict))
        read(s.client, s.receiver)
        assertNull(s.client.nextMutation())
        assertNull(s.client.load(NAME))
        assertNull(s.receiver.load(NAME))
    }

    @Test fun fullReplyCannotTurnIntoSuccessAfterSpaceFreesOrUndo() {
        for (cancel in listOf(false, true)) context(cancel) {
            val s = Session(Operation.CREATE)
            val request = s.freeze()
            repeat(MAX_PRESETS) { assertTrue(s.receiver.saveServer("existing-$it", value(75), null)) }
            val occupied = checkNotNull(s.receiver.visibleVersion("existing-0", false))
            s.receiverData.failure = WriteFailure.DURING_WRITE
            assertThrows(CameraStorageException::class.java) { s.receiver.applyMutation(request) }
            s.receiverData.failure = null
            val full = s.receiver.applyMutation(request)
            assertEquals(PresetReply.FULL, full.code)
            if (cancel) assertTrue(s.client.editLocal(NAME, null, s.client.visibleVersion(NAME, true)))
            assertTrue(s.receiver.deleteServer("existing-0", occupied))
            s.restart(Restart.CLIENT_THEN_RECEIVER)

            val replay = s.receiver.applyMutation(checkNotNull(s.client.nextMutation()))
            assertEquals(full, replay)
            assertTrue(s.client.acknowledge(request.id, replay))
            assertFalse(s.client.acknowledge(request.id, full))
            read(s.client, s.receiver)
            assertNull(s.receiver.load(NAME))
            if (cancel) {
                assertNull(s.client.nextMutation())
                assertNull(s.client.load(NAME))
            } else {
                assertEquals(66, fov(s.client))
                val retry = checkNotNull(s.client.nextMutation())
                assertNotEquals(request.id, retry.id)
                assertEquals(66, fov(retry.value))
                assertEquals(PresetReply.FULL, s.receiver.applyMutation(request).code)
                val applied = s.receiver.applyMutation(retry)
                assertEquals(PresetReply.APPLIED, applied.code)
                s.assertDelivered(retry, applied)
            }
        }
    }

    @Test fun oldRequestsCannotReapplyAcrossLaterCommitsOrReceiverRestart() {
        val s = Session(Operation.CREATE)
        val created = s.freeze()
        assertTrue(s.client.acknowledge(created.id, s.receiver.applyMutation(created)))
        assertTrue(s.client.editLocal(NAME, value(71), created.id))
        val overwritten = checkNotNull(s.client.nextMutation())
        assertTrue(s.client.acknowledge(overwritten.id, s.receiver.applyMutation(overwritten)))
        assertTrue(s.client.editLocal(NAME, null, overwritten.id))
        val deleted = checkNotNull(s.client.nextMutation())
        assertTrue(s.client.acknowledge(deleted.id, s.receiver.applyMutation(deleted)))
        assertTrue(s.client.editLocal("second", value(62), null))
        val unrelated = checkNotNull(s.client.nextMutation())
        assertTrue(s.client.acknowledge(unrelated.id, s.receiver.applyMutation(unrelated)))
        s.restart(Restart.RECEIVER_THEN_CLIENT)
        for (old in listOf(deleted, created, overwritten)) {
            val replay = s.receiver.applyMutation(old)
            assertEquals(PresetReply.REPLAYED, replay.code)
            assertFalse(s.client.acknowledge(old.id, replay))
            assertEquals(PresetReply.CONFLICT, s.receiver.applyMutation(old.copy(name = "altered")).code)
            assertNull(s.receiver.load("altered"))
            assertNull(s.receiver.load(NAME))
        }
        assertEquals(62, fov(s.receiver.load("second")))
    }

    @Test fun directCameraEditsAndImportReportFailureWithoutPartialChanges() {
        for (point in WriteFailure.entries) context(point) {
            val s = Session(Operation.OVERWRITE)
            val original = checkNotNull(s.originalVersion)
            val store = CameraStore(s.receiverData)
            val baseline = s.receiverData.snapshot()
            val camera = value(68)
            val backup = CameraBackup(mapOf(T_CAM to CameraProfile(true, camera.values)),
                mapOf("imported" to camera))
            s.receiverData.failure = point
            assertFalse(s.receiver.saveServer(NAME, value(72), original))
            assertFalse(s.receiver.deleteServer(NAME, original))
            assertFalse(store.restore(backup))
            assertEquals(baseline, s.receiverData.snapshot())
            assertEquals(75, fov(s.receiver))
            assertNull(store.read(T_CAM))

            val gameBefore = s.gameData.snapshot()
            val draft = checkNotNull(s.client.visibleVersion(NAME, true))
            s.gameData.failure = point
            assertFalse(s.client.editLocal(NAME, value(76), draft))
            assertEquals(gameBefore, s.gameData.snapshot())
            s.restart(Restart.CLIENT_THEN_RECEIVER)
            assertEquals(draft, s.client.visibleVersion(NAME, true))
            assertEquals(66, fov(s.client))
            val restored = CameraStore(s.receiverData)
            assertTrue(restored.restore(backup))
            s.reopenReceiver()
            assertEquals(68, fov(s.receiver.load("imported")))
            assertNull(s.receiver.load(NAME))
            assertEquals(68f, CameraStore(s.receiverData).read(T_CAM)!![FIELD], 0f)
        }
    }

    @Test fun legacyVersionIsNeverAdvertisedBeforeItIsDurable() {
        for (point in WriteFailure.entries) context(point) {
            val data = TestCameraData()
            val receiver = CameraPresetSync(data)
            assertTrue(receiver.saveServer(NAME, value(75), null))
            data.write { it.remove("tuning-v3.saved-version." + NAME) }
            val legacy = data.snapshot()
            data.failure = point
            assertThrows(CameraStorageException::class.java) { receiver.serverSnapshot() }
            assertEquals(legacy, data.snapshot())
            val reopened = data.reopen()
            val version = checkNotNull(CameraPresetSync(reopened).serverSnapshot()[NAME]?.version)
            assertEquals(version, CameraPresetSync(reopened.reopen()).serverSnapshot()[NAME]?.version)
            assertEquals(75, fov(CameraPresetSync(reopened)))
        }
    }

    @Test fun conflictResolutionAndSnapshotMergeCanRetryAfterStorageFailure() {
        for (point in WriteFailure.entries) context(point) {
            val s = Session(Operation.CREATE)
            assertTrue(s.receiver.saveServer(NAME, value(75), null))
            val before = s.gameData.snapshot()
            s.gameData.failure = point
            assertThrows(CameraStorageException::class.java) { read(s.client, s.receiver) }
            assertEquals(before, s.gameData.snapshot())
            assertEquals(66, fov(s.client))
            s.reopenClient()
            read(s.client, s.receiver)
            val draft = checkNotNull(s.client.conflictId(NAME))
            val conflictBefore = s.gameData.snapshot()
            s.gameData.failure = point
            assertFalse(s.client.renameConflict(NAME, "kept", draft))
            assertFalse(s.client.useRemote(NAME, draft))
            assertEquals(conflictBefore, s.gameData.snapshot())
            s.reopenClient()
            assertEquals(draft, s.client.conflictId(NAME))
            assertTrue(s.client.renameConflict(NAME, "kept", draft))
            read(s.client, s.receiver)
            assertEquals(75, fov(s.client))
            assertEquals(66, fov(s.client.load("kept")))
        }
    }

    @Test fun replayDoesNotOverwriteAReceiverEditMadeAfterAnEarlierCommit() {
        val s = Session(Operation.OVERWRITE)
        val first = s.freeze()
        assertEquals(PresetReply.APPLIED, s.receiver.applyMutation(first).code)
        assertTrue(s.receiver.saveServer(NAME, value(79), first.id))
        val changedVersion = s.receiver.serverSnapshot()[NAME]?.version
        assertTrue(s.client.editLocal(NAME, value(69), s.client.visibleVersion(NAME, true)))
        s.restart(Restart.RECEIVER_THEN_CLIENT)
        val replay = s.receiver.applyMutation(first)
        assertEquals(PresetReply.REPLAYED, replay.code)
        assertTrue(s.client.acknowledge(first.id, replay))
        val newer = checkNotNull(s.client.nextMutation())
        assertEquals(first.id, newer.expected)
        val rejected = s.receiver.applyMutation(newer)
        assertEquals(PresetReply.CONFLICT, rejected.code)
        s.gameData.failure = WriteFailure.DURING_WRITE
        assertFalse(s.client.acknowledge(newer.id, rejected))
        s.reopenClient()
        assertEquals(newer.id, s.client.nextMutation()?.id)
        assertTrue(s.client.acknowledge(newer.id, rejected))
        read(s.client, s.receiver)
        assertNull(s.client.nextMutation())
        assertNotNull(s.client.conflictId(NAME))
        assertEquals(69, fov(s.client))
        assertEquals(79, fov(s.receiver))
        assertEquals(changedVersion, s.receiver.serverSnapshot()[NAME]?.version)
    }

    @Test fun mixedOperationsWithInjectedFailuresPreserveOnlyCommittedReceiverTransitions() {
        repeat(8) { seed ->
            val random = Random(seed)
            val s = Session(Operation.CREATE)
            val delivered = mutableMapOf<String, PresetReceipt>()
            val requests = mutableListOf<PresetMutation>()
            repeat(160) { step ->
                context(seed, step) scenario@ {
                    val name = "slot-${random.nextInt(8)}"
                    when (random.nextInt(7)) {
                        0 -> s.client.editLocal(name, value(60 + random.nextInt(20)), s.client.visibleVersion(name, true))
                        1 -> s.client.visibleVersion(name, true)?.let { s.client.editLocal(name, null, it) }
                        2 -> read(s.client, s.receiver)
                        3 -> s.restart(Restart.entries.random(random))
                        4 -> {
                            val before = s.gameData.snapshot()
                            s.gameData.failure = WriteFailure.BEFORE_WRITE
                            assertNull(s.client.nextMutation())
                            assertEquals(before, s.gameData.snapshot())
                            s.gameData.failure = null
                        }
                        5, 6 -> {
                            val request = s.client.nextMutation() ?: return@scenario
                            val selected = if (requests.isNotEmpty() && random.nextBoolean()) requests.random(random) else request
                            val before = s.receiverData.snapshot()
                            val previousVersion = s.receiver.serverSnapshot()[selected.name]?.version
                            if (random.nextBoolean()) s.receiverData.failure = WriteFailure.entries.random(random)
                            val receipt = try {
                                s.receiver.applyMutation(selected)
                            } catch (_: CameraStorageException) {
                                assertEquals(before, s.receiverData.snapshot())
                                return@scenario
                            } finally {
                                s.receiverData.failure = null
                            }
                            if (receipt.code == PresetReply.APPLIED) {
                                assertEquals(previousVersion, selected.expected)
                                assertEquals(fov(selected.value), fov(s.receiver.load(selected.name)))
                                assertEquals(receipt.version, s.receiver.serverSnapshot()[selected.name]?.version)
                                assertNull(delivered.put(selected.id, receipt))
                                requests.add(selected)
                            } else {
                                assertEquals(previousVersion, s.receiver.serverSnapshot()[selected.name]?.version)
                                if (receipt.code == PresetReply.REPLAYED) {
                                    assertEquals(before, s.receiverData.snapshot())
                                    assertEquals(delivered.getValue(selected.id).version, receipt.version)
                                }
                            }
                            if (random.nextBoolean()) {
                                assertEquals(request.id == selected.id, s.client.acknowledge(selected.id, receipt))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun context(vararg scenario: Any, run: () -> Unit) {
        try {
            run()
        } catch (failure: AssertionError) {
            throw AssertionError(scenario.joinToString(), failure)
        }
    }

    companion object {
        private const val NAME = "road"
        private val FIELD = CameraField.FOV.ordinal
        private fun value(fov: Int) = SavedCamera(1 shl FIELD,
            defaults(T_CAM).apply { this[FIELD] = fov.toFloat() })
        private fun fov(value: SavedCamera?) = value?.values?.get(FIELD)?.toInt()
        private fun fov(store: CameraPresetSync) = fov(store.load(NAME))
    }
}
