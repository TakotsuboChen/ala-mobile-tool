// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test

class CameraSyncTest {
    private val mask = 1 shl CameraField.FOV.ordinal
    private fun values(fov: Float) = defaults(T_CAM).apply { this[CameraField.FOV.ordinal] = fov }

    @Test fun lateAcknowledgmentAfterRemountCannotClearNewEditEvenWithSameMask() {
        val prefs = TestCameraData()
        val old = CameraStore(prefs)
        old.write(T_CAM, mask, values(60f), queued = true)
        val sent = checkNotNull(old.pendingProfile(T_CAM))
        CameraStore(prefs).write(T_CAM, mask, values(80f), queued = true)
        assertFalse(old.acknowledgeProfile(T_CAM, sent.id))
        val restarted = CameraStore(prefs)
        val retry = checkNotNull(restarted.pendingProfile(T_CAM))
        assertEquals(80f, retry.values!![CameraField.FOV.ordinal], 0f)
        assertEquals(mask, retry.mask)
        assertTrue(restarted.acknowledgeProfile(T_CAM, retry.id))
        assertNull(old.pendingProfile(T_CAM))
        restarted.write(T_CAM, mask, values(81f), queued = true)
        assertFalse(old.acknowledgeProfile(T_CAM, retry.id))
    }

    @Test fun legacyPendingMaskIsMigratedAndInheritanceHasItsOwnIdentity() {
        val prefs = TestCameraData()
        val store = CameraStore(prefs)
        store.write(T_CAM, mask, values(60f))
        prefs.write { it["tuning-v2.pending.$T_CAM"] = mask }
        val migrated = checkNotNull(store.pendingProfile(T_CAM))
        assertEquals(mask, migrated.mask)
        assertEquals(migrated.id, CameraStore(prefs).pendingProfile(T_CAM)?.id)
        store.inherit(T_CAM, queued = true)
        val inherit = checkNotNull(CameraStore(prefs).pendingProfile(T_CAM))
        assertEquals(INHERIT_PROFILE, inherit.mask)
        assertNull(inherit.values)
        assertFalse(store.acknowledgeProfile(T_CAM, migrated.id))
        assertTrue(store.acknowledgeProfile(T_CAM, inherit.id))
        assertTrue(store.inherited(T_CAM))
    }

    @Test fun slowWorkerRunsOnlyLatestReplacementAndLeavesFailuresForRetry() {
        val work = ArrayDeque<Runnable>()
        val queue = CameraSyncQueue(Executor { work.addLast(it) })
        val called = mutableListOf<String>()
        val store = CameraStore(TestCameraData())
        store.write(T_CAM, mask, values(60f), queued = true)
        queue.offer("profile") {
            val sent = checkNotNull(store.pendingProfile(T_CAM))
            repeat(100) { value ->
                store.write(T_CAM, mask, values(61f + value / 10f), queued = true)
                queue.offer("profile") { called.add("latest-$value") } // Binder response unavailable
            }
            queue.offer("read") { called.add("read") }
            assertFalse(store.acknowledgeProfile(T_CAM, sent.id))
        }
        assertEquals(1, work.size)
        while (work.isNotEmpty()) work.removeFirst().run()
        assertEquals(listOf("read", "latest-99"), called)
        val retry = checkNotNull(store.pendingProfile(T_CAM))
        queue.offer("profile") { assertTrue(store.acknowledgeProfile(T_CAM, retry.id)) }
        work.removeFirst().run()
        assertNull(store.pendingProfile(T_CAM))
    }
}
