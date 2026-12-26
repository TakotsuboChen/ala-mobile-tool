// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Tickets are issued before IPC. Decisions and snapshot merges share the storage worker. */
internal class CameraSnapshotOrder {
    private val sequence = AtomicLong()
    private var floor = 0L

    fun ticket(): Long = sequence.incrementAndGet()
    fun accepts(ticket: Long): Boolean = ticket > floor
    fun applied(ticket: Long) { floor = maxOf(floor, ticket) }
}

/** Serial storage work outlives a controller. The lock guards only the in-memory queue. */
internal class CameraWork(
    private val executor: ScheduledExecutorService,
    private val commit: (Map<Int, CameraProfileEdit>) -> Unit,
    private val saved: () -> Unit,
    private val failure: () -> Unit,
) {
    private class Batch(val edits: MutableMap<Int, CameraProfileEdit> = linkedMapOf())
    private val lock = Any()
    private var tail: Batch? = null
    private var failed = emptyMap<Int, CameraProfileEdit>() // Storage worker only.
    private var retryScheduled = false
    private var failureReported = false
    val snapshots = CameraSnapshotOrder()

    fun save(edits: Map<Int, CameraProfileEdit>) {
        if (edits.isEmpty()) return
        synchronized(lock) {
            val batch = tail ?: Batch().also {
                tail = it
                executor.execute { drain(it) }
            }
            mergeCameraEdits(batch.edits, edits)
        }
    }

    fun execute(action: () -> Unit) {
        synchronized(lock) {
            tail = null
            executor.execute(action)
        }
    }

    private fun drain(batch: Batch) {
        val edits = synchronized(lock) {
            if (tail === batch) tail = null
            batch.edits
        }
        failed = failed.toMutableMap().also { mergeCameraEdits(it, edits) }
        persist()
    }

    /** Used by the worker for actions that need earlier edits durably saved first. */
    fun persist(): Boolean {
        if (failed.isEmpty()) return true
        try {
            commit(failed)
        } catch (_: CameraStorageException) {
            if (!failureReported) {
                failureReported = true
                failure()
            }
            if (!retryScheduled) {
                retryScheduled = true
                executor.schedule({
                    retryScheduled = false
                    persist()
                }, 4_500L, TimeUnit.MILLISECONDS)
            }
            return false
        }
        failed = emptyMap()
        failureReported = false
        saved()
        return true
    }

    /** Reattach may need to preview the latest edits while storage is unavailable. */
    fun unsaved(): Map<Int, CameraProfileEdit> = failed
}
