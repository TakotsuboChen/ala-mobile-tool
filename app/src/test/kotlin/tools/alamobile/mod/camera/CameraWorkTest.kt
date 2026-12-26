// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

class CameraWorkTest {
    @Test fun slowCommitLeavesCallerFreeAndCoalescesOneHundredSavesIncludingDifferentFields() {
        val thread = ScheduledThreadPoolExecutor(1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val saved = CountDownLatch(2)
        val calls = AtomicInteger()
        val store = CameraStore(TestCameraData())
        val work = CameraWork(thread, { edits ->
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, SECONDS))
            }
            store.saveEdits(edits, true)
        }, { saved.countDown() }, { error("Storage unexpectedly failed") })
        try {
            work.save(mapOf(T_CAM to edit(CameraField.FOV, 60f)))
            assertTrue(entered.await(5, SECONDS))
            val fovBit = 1 shl CameraField.FOV.ordinal
            val xBit = 1 shl CameraField.X.ordinal
            repeat(100) { step ->
                val values = defaults(T_CAM)
                values[CameraField.FOV.ordinal] = 61f + step / 10f
                values[CameraField.X.ordinal] = .25f
                val mask = if (step == 0) xBit else fovBit
                work.save(mapOf(T_CAM to CameraProfileEdit(mask, values)))
            }
            assertEquals(1, calls.get())
            assertEquals(1, thread.queue.size)
            release.countDown()
            assertTrue(saved.await(5, SECONDS))
            assertEquals(2, calls.get())
            assertEquals(70.9f, store.read(T_CAM)!![CameraField.FOV.ordinal], .001f)
            assertEquals(.25f, store.read(T_CAM)!![CameraField.X.ordinal], .001f)
            assertEquals(fovBit or xBit, store.pendingProfile(T_CAM)?.mask)
        } finally {
            release.countDown()
            thread.shutdownNow()
        }
    }

    @Test fun failedBatchDoesNotReplaceDurableStateAndRetriesTogetherWithNewerEdit() {
        val thread = ScheduledThreadPoolExecutor(1)
        val failed = CountDownLatch(1)
        val succeeded = CountDownLatch(1)
        val calls = AtomicInteger()
        val db = TestCameraData()
        val store = CameraStore(db)
        var committed = emptyMap<Int, CameraProfileEdit>()
        val work = CameraWork(thread, { edits ->
            if (calls.incrementAndGet() == 1) throw CameraStorageException("injected")
            store.saveEdits(edits, true)
            committed = edits
        }, { succeeded.countDown() }, { failed.countDown() })
        try {
            work.save(mapOf(T_CAM to edit(CameraField.FOV, 79f)))
            assertTrue(failed.await(5, SECONDS))
            assertNull(CameraStore(db.reopen()).read(T_CAM))
            val values = defaults(T_CAM)
            values[CameraField.FOV.ordinal] = 79f
            values[CameraField.X.ordinal] = .23f
            work.save(mapOf(T_CAM to CameraProfileEdit(1 shl CameraField.X.ordinal, values)))
            assertTrue(succeeded.await(5, SECONDS))
            val reopened = CameraStore(db.reopen())
            assertEquals(79f, reopened.read(T_CAM)!![CameraField.FOV.ordinal], .001f)
            assertEquals(.23f, reopened.read(T_CAM)!![CameraField.X.ordinal], .001f)
            assertEquals((1 shl CameraField.FOV.ordinal) or (1 shl CameraField.X.ordinal), committed.getValue(T_CAM).mask)
            assertNotNull(reopened.pendingProfile(T_CAM))
        } finally {
            thread.shutdownNow()
        }
    }

    @Test fun isolatedFailedSaveAutomaticallyRetriesWithoutAnyControllerCallback() {
        val thread = ScheduledThreadPoolExecutor(1)
        val rejected = CountDownLatch(1)
        val saved = CountDownLatch(1)
        val calls = AtomicInteger()
        val db = TestCameraData()
        val work = CameraWork(thread, {
            if (calls.incrementAndGet() == 1) throw CameraStorageException("injected")
            CameraStore(db).saveEdits(it, false)
        }, { saved.countDown() }, { rejected.countDown() })
        try {
            work.save(mapOf(T_CAM to edit(CameraField.FOV, 93f)))
            assertTrue(rejected.await(5, SECONDS))
            assertNull(CameraStore(db.reopen()).read(T_CAM))
            assertTrue(saved.await(8, SECONDS))
            assertEquals(2, calls.get())
            assertEquals(93f, CameraStore(db.reopen()).read(T_CAM)!![CameraField.FOV.ordinal], .001f)
        } finally {
            thread.shutdownNow()
        }
    }

    @Test fun inheritTransformsCoalescedMaskAndBarrierPreservesSubmissionOrder() {
        val thread = ScheduledThreadPoolExecutor(1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val results = mutableListOf<Int>()
        val work = CameraWork(thread, { results += it.getValue(T_CAM).mask }, {}, {})
        try {
            work.execute { entered.countDown(); check(release.await(5, SECONDS)) }
            assertTrue(entered.await(5, SECONDS))
            work.save(mapOf(T_CAM to CameraProfileEdit(INHERIT_PROFILE, defaults(T_CAM))))
            work.save(mapOf(T_CAM to edit(CameraField.FOV, 76f)))
            work.execute { results += 0 }
            work.save(mapOf(T_CAM to CameraProfileEdit(INHERIT_PROFILE, defaults(T_CAM))))
            work.execute { done.countDown() }
            release.countDown()
            assertTrue(done.await(5, SECONDS))
            assertEquals(listOf(ALL_FIELDS, 0, INHERIT_PROFILE), results)
        } finally {
            release.countDown()
            thread.shutdownNow()
        }
    }

    @Test fun acknowledgedAndReorderedSnapshotsCannotRestoreOlderPresetStates() {
        val clientDb = TestCameraData()
        val serverDb = TestCameraData()
        var client = CameraPresetSync(clientDb)
        var server = CameraPresetSync(serverDb)
        var order = CameraSnapshotOrder()

        fun receive(ticket: Long, snapshot: Map<String, RemotePreset>): Boolean {
            if (!order.accepts(ticket)) return false
            client.reconcile(snapshot, true)
            order.applied(ticket)
            return true
        }
        for (angle in listOf(73f, 82f, null)) {
            val ticket = order.ticket()
            val old = server.serverSnapshot()
            assertTrue(client.editLocal("road", angle?.let(::preset), client.visibleVersion("road", true)))
            val mutation = checkNotNull(client.nextMutation())
            val result = server.applyMutation(mutation)
            assertTrue(client.acknowledge(mutation.id, result))
            order.applied(order.ticket())
            assertFalse(receive(ticket, old))
            assertFalse(client.acknowledge(mutation.id, result))
            assertEquals(angle, client.load("road")?.values?.get(CameraField.FOV.ordinal))
            val newerTicket = order.ticket()
            val beforeRemoteEdit = server.serverSnapshot()
            assertTrue(server.saveServer("track", preset(66f), server.visibleVersion("track", false)))
            assertTrue(receive(order.ticket(), server.serverSnapshot()))
            assertFalse(receive(newerTicket, beforeRemoteEdit))
            assertNotNull(client.load("track"))
        }
        // Reopened stores retain the committed state but in-flight read tickets belong to their old process.
        client = CameraPresetSync(clientDb.reopen())
        server = CameraPresetSync(serverDb.reopen())
        order = CameraSnapshotOrder()
        assertTrue(receive(order.ticket(), server.serverSnapshot()))
        assertNull(client.load("road"))
        assertNotNull(client.load("track"))
    }

    private fun edit(field: CameraField, value: Float) =
        CameraProfileEdit(1 shl field.ordinal, defaults(T_CAM).apply { this[field.ordinal] = value })

    private fun preset(angle: Float) = SavedCamera(1 shl CameraField.FOV.ordinal,
        defaults(T_CAM).apply { this[CameraField.FOV.ordinal] = angle })
}
