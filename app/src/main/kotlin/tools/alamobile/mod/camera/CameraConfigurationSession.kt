// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera


import kotlinx.serialization.encodeToString

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** One private store and one durable drain per process. Only the main thread sees staged previews. */
internal class CameraConfigurationSession(
    data: CameraData,
    private val module: Boolean,
    private val transport: (String, (ConfigReply?) -> Unit) -> Unit,
    private val notify: () -> Unit,
    private val unavailable: () -> Unit,
    private val post: (() -> Unit) -> Unit,
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "AlaView-storage").apply { isDaemon = true }
    },
) {
    private val client = CameraClient(data)
    private val authority = CameraAuthority(data)

    private class Staged(
        val command: ConfigCommand,
        val payload: String,
        val resolving: String?,
        val done: (Boolean) -> Unit,
    )
    private val staged = mutableListOf<Staged>()
    private val listeners = mutableSetOf<() -> Unit>()
    private var uiReplica: CameraReplica? = null
    private var durableProjection: ConfigSnapshot? = null

    private var uiLegacy: CameraConfiguration? = null
    private var projected: ConfigSnapshot? = null
    private var storageWarning = false // Storage worker only.

    private val awaiting = ArrayDeque<Staged>() // Storage worker only.
    private val callbacks = mutableMapOf<String, (Boolean) -> Unit>()
    private var durable: CameraReplica? = null
    private var sending = false
    private var compatible = module
    private var retryScheduled = false

    fun listen(listener: () -> Unit) {
        listeners += listener
        if (uiReplica != null) listener()
        worker.execute {
            guarded {
                if (durable == null) load()
                drive()
            }
        }
    }

    private fun load() {
        val loaded = client.read()
        val legacy = if (module) null else client.legacyPreview()
        durable = if (module) client.updateMirror(authority.read("module", loaded.origin)) else loaded
        post { uiLegacy = legacy }
        publish(checkNotNull(durable))
    }

    fun unlisten(listener: () -> Unit) { listeners -= listener }

    fun snapshot() = projected
    fun legacy() = uiLegacy
    fun origin() = uiReplica?.origin
    fun conflicts(): List<ConfigConflict> = uiReplica?.conflicts.orEmpty()
    fun pending() = staged.size + (uiReplica?.let { it.outbox.size + it.legacyPending.size } ?: 0)
    fun busy() = staged.isNotEmpty()
    fun compatible(value: Boolean, snapshot: ConfigSnapshot? = null, published: () -> Unit = {}) {
        worker.execute {
            guarded {
                compatible = value
                if (snapshot != null) {
                    durable = client.updateMirror(snapshot)
                    publish(checkNotNull(durable))
                    post(published)
                }
                drive()
            }
        }
    }

    fun refreshAuthority() {
        if (!module) return
        worker.execute {
            guarded {
                val replica = durable ?: return@guarded
                durable = client.updateMirror(authority.read("module", replica.origin))
                publish(checkNotNull(durable))
                drive()
            }
        }
    }

    fun stage(
        observed: ConfigSnapshot,
        action: ConfigAction,
        resolving: String? = null,
        done: (Boolean) -> Unit = {},
    ): Boolean {
        val replica = uiReplica ?: return false
        val count = pending() + conflicts().count { it.payload != resolving }
        if (count >= MAX_CONFIG_PENDING) return false
        val sequence = replica.nextSequence + staged.count {
            it.command.origin == replica.origin && it.command.epoch == replica.mirror?.state?.epoch
        }
        val (command, preview) = replica.prepare(observed, action, sequence)
        if (preview.code == ConfigResult.INVALID) return false
        val payload = configurationJson.encodeToString(command)
        if (payload.length > MAX_CONFIG_COMMAND_CHARS ||
            replica.queueChars(resolving) + staged.sumOf { it.payload.length } + payload.length > MAX_CONFIG_QUEUE_CHARS) return false
        val item = Staged(command, payload, resolving, done)
        staged += item
        projected = projected?.let { next ->
            if (next === observed) preview.snapshot else CameraConfigurationReducer.apply(next, command).snapshot
        }
        notifyListeners()
        worker.execute {
            awaiting.addLast(item)
            guarded { persist() }
        }
        return true
    }

    fun discard(payload: String) {
        worker.execute {
            guarded {
                durable = client.discardConflict(payload)
                publish(checkNotNull(durable))
                drive()
            }
        }
    }

    private fun persist() {
        while (awaiting.isNotEmpty()) {
            val item = awaiting.first()
            val updated = client.enqueue(item.payload, item.resolving)
            awaiting.removeFirst()
            if (updated == null) {
                post {
                    staged.remove(item)
                    refresh()
                    item.done(false)
                    unavailable()
                }
                continue
            }
            durable = updated
            val queued = updated.outbox.contains(item.payload)
            if (module && queued) callbacks[item.payload] = item.done
            publish(updated, item)
            if (!module || !queued) post { item.done(queued) }
        }
        drive()
    }

    private fun drive() {
        if (!compatible || sending) return
        val payload = durable?.outbox?.firstOrNull() ?: return
        sending = true
        if (module) {
            val reply = try {
                authority.submit("module", payload)
            } catch (failure: CameraStorageException) {
                sending = false
                throw failure
            }
            worker.execute { complete(payload, reply) }
        } else transport(payload) { reply -> worker.execute { complete(payload, reply) } }
    }

    private fun complete(payload: String, reply: ConfigReply?) {
        sending = false
        guarded {
            if (reply == null) {
                scheduleRetry()
                return@guarded
            }
            val updated = client.acknowledge(payload, reply)
            if (updated == null || updated.outbox.firstOrNull() == payload) {
                scheduleRetry()
                return@guarded
            }
            durable = updated
            publish(updated)
            if (module && reply.receipt.code == ConfigResult.APPLIED) notify()
            callbacks.remove(payload)?.let { done ->
                post { done(reply.receipt.code == ConfigResult.APPLIED) }
            }
            drive()
        }
    }

    private fun publish(replica: CameraReplica, item: Staged? = null) {
        val projection = replica.projection()
        post {
            if (item != null) staged.remove(item)
            uiReplica = replica
            durableProjection = projection
            refresh()
        }
    }

    private fun refresh() {
        // Remaining entries have no durable acknowledgement yet. Their command and order
        // were captured on the main thread before the storage worker was scheduled.
        projected = staged.fold(durableProjection) { current, item ->
            if (current == null) null else {
                val command = item.command
                if (command.origin != uiReplica?.origin || command.sequence <= current.settled) current
                else CameraConfigurationReducer.apply(current, command).snapshot
            }
        }
        notifyListeners()
    }

    private fun notifyListeners() = listeners.toList().forEach { it() }


    private inline fun guarded(action: () -> Unit) {
        try {
            action()

            storageWarning = false
        } catch (_: CameraStorageException) {
            if (!storageWarning) post { unavailable() }
            storageWarning = true
            scheduleRetry()
        }
    }

    private fun scheduleRetry() {
        if (retryScheduled) return
        retryScheduled = true
        worker.schedule({
            retryScheduled = false
            guarded {
                if (durable == null) load()
                persist()
            }
        }, 4_500L, TimeUnit.MILLISECONDS)
    }
}
