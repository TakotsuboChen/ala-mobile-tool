// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class CameraConfigurationSessionTest {
    @Test fun serialDrainRemainsResponsiveWithSlowCommitsAndBackpressure() {
        val scenarios = Executors.newFixedThreadPool(5)
        try {
            val jobs = listOf(0L, 15L, 45L, 100L, 250L).map { delay ->
                scenarios.submit<String> { imposeDelay(delay, if (delay == 0L) 1024 else 100) }
            }
            jobs.forEach { println(it.get(90, TimeUnit.SECONDS)) }
        } finally {
            scenarios.shutdownNow()
        }
    }

    private fun imposeDelay(delay: Long, count: Int): String {
        val ui = LinkedBlockingQueue<() -> Unit>()
        val storage = Executors.newSingleThreadScheduledExecutor()
        val binder = Executors.newSingleThreadExecutor()
        val tool = DelayData(delay)
        val game = DelayData(0)
        val authority = CameraAuthority(tool)
        val client = CameraClient(game)
        val accepted = Collections.synchronizedList(mutableListOf<Long>())
        val submitted = mutableListOf<Long>()
        val slow = AtomicInteger()
        val session = CameraConfigurationSession(game, false,
            transport = { raw, done ->
                binder.execute {
                    assertEquals(1, slow.incrementAndGet())
                    val start = System.nanoTime()
                    val reply = authority.submit("game", raw)
                    accepted += System.nanoTime() - start
                    assertEquals(0, slow.decrementAndGet())
                    done(reply)
                }
            },
            notify = {},
            unavailable = { throw AssertionError("unexpected storage failure") },
            post = { ui.add(it) },
            worker = storage,
        )
        var queueHigh = 0
        var backpressure = 0
        try {
            session.listen {}
            pump(ui) { session.origin() != null }
            val initial = authority.read("game", checkNotNull(session.origin()))
            session.compatible(true, initial)
            pump(ui) { session.snapshot() != null }
            val modes = intArrayOf(COCKPIT, T_CAM_ALT, profileOf(1, T_CAM), profileOf(2, T_CAM_ALT))
            val field = CameraField.FOV
            val mask = 1 shl field.ordinal
            val watch = System.nanoTime()
            for (index in 0 until count) {
                val mode = modes[index % modes.size]
                val values = defaults(mode).also { it[field.ordinal] = 60f + index % 50 }
                val action = ConfigAction(listOf(ConfigChange.Profile(mode, mask, values.toList())), profileScope(mode))
                if (session.pending() >= MAX_CONFIG_PENDING) {
                    backpressure++
                    assertFalse(session.stage(checkNotNull(session.snapshot()), action))
                    pump(ui) { session.pending() < MAX_CONFIG_PENDING }
                }
                val before = System.nanoTime()
                assertTrue(session.stage(checkNotNull(session.snapshot()), action))
                submitted += System.nanoTime() - before
                queueHigh = maxOf(queueHigh, session.pending())
            }
            pump(ui) { session.pending() == 0 }
            val elapsedMs = (System.nanoTime() - watch) / 1e6
            val committed = authority.read("game", checkNotNull(session.origin()))
            assertEquals(committed, client.read().mirror)
            assertEquals(count.toLong(), committed.state.revision)
            assertEquals(count, accepted.size)
            assertTrue(session.conflicts().isEmpty())
            for (i in modes.indices) {
                val last = (i until count step modes.size).last()
                assertEquals(60f + last % 50, committed.state.effective(modes[i])[field.ordinal], .0001f)
            }
            fun percentile(values: List<Long>, rank: Double) = values.sorted()[((values.size - 1) * rank).toInt()] / 1e6
            return "delayMs=$delay saves=$count uiMedianMs=${percentile(submitted, .50)} " +
                "uiP99Ms=${percentile(submitted, .99)} commitMedianMs=${percentile(accepted, .50)} " +
                "commitP99Ms=${percentile(accepted, .99)} elapsedMs=$elapsedMs maxQueue=$queueHigh " +
                "backpressure=$backpressure moduleWrites=${tool.writes} gameWrites=${game.writes} finalRevision=${committed.state.revision}"
        } finally {
            storage.shutdownNow()
            binder.shutdownNow()
        }
    }

    private fun pump(ui: LinkedBlockingQueue<() -> Unit>, ready: () -> Boolean) {
        while (!ready()) {
            val task = ui.poll(15, TimeUnit.SECONDS) ?: throw AssertionError("storage/IPC worker stopped making progress")
            task()
        }
    }

    private class DelayData(private val delay: Long) : CameraData {
        private val delegate = ConfigMemoryData()
        var writes = 0
            private set

        @Synchronized override fun <T> read(block: (Map<String, Any>) -> T) = delegate.read(block)

        @Synchronized override fun <T> write(block: (MutableMap<String, Any>) -> T): T = delegate.write { state ->
            val previous = state.toMap()
            val result = block(state)
            if (previous != state) {
                if (delay > 0) Thread.sleep(delay)
                writes++
            }
            result
        }
    }
}
