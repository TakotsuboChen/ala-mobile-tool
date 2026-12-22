// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Test

class CameraEditMergeTest {
    @Test fun independentControllerValuesSurviveOneBatch() {
        val mode = COCKPIT
        val db = TestCameraData()
        CameraStore(db).write(mode, ALL_FIELDS, defaults(mode))
        val setX = edit(CameraField.X, .731f, mode)
        val setFov = edit(CameraField.FOV, 89f, mode)
        CameraStore(db).saveEdits(mapOf(mode to setFov.following(setX)), false)
        val actual = requireNotNull(CameraStore(db.reopen()).read(mode))
        assertEquals(.731f, actual[CameraField.X.ordinal], .001f)
        assertEquals(89f, actual[CameraField.FOV.ordinal], .001f)
    }

    @Test fun everyOrderedFieldPairMatchesIndependentSequentialModel() {
        val initial = List<FloatArray?>(PROFILE_COUNT) { defaults(it) }
        for (first in CameraField.entries) for (second in CameraField.entries) {
            val steps = listOf(
                Step(T_CAM, fieldMask(first), stale(first, first.max)),
                Step(T_CAM, fieldMask(second), stale(second, second.min)),
                Step(T_CAM, fieldMask(first), stale(first, first.min + first.step)),
            )
            verify(initial, steps, listOf(3), "$first/$second")
        }
    }

    @Test fun parentPrefixAndInheritanceSurviveEveryBatchBoundary() {
        val parent = T_CAM
        val child = profileOf(1, parent)
        val other = profileOf(2, parent)
        val initial = List<FloatArray?>(PROFILE_COUNT) { null }
        val steps = listOf(
            Step(parent, fieldMask(CameraField.FOV), stale(CameraField.FOV, 70f)),
            Step(child, fieldMask(CameraField.X), stale(CameraField.X, .731f)),
            Step(parent, fieldMask(CameraField.FOV), stale(CameraField.FOV, 89f)),
            Step(other, fieldMask(CameraField.Y), stale(CameraField.Y, 1.4f)),
            Step(child, INHERIT_PROFILE, defaults(child)),
            Step(child, fieldMask(CameraField.Z), stale(CameraField.Z, .67f)),
            Step(parent, INHERIT_PROFILE, defaults(parent)),
            Step(parent, fieldMask(CameraField.FOV), stale(CameraField.FOV, 75f)),
        )
        for (split in 0..steps.size) verify(initial, steps, listOf(split, steps.size - split), "split=$split")
        val projected = verify(initial, steps, listOf(steps.size), "inherit")
        assertEquals(89f, projected[child]!![CameraField.FOV.ordinal], .001f)
        assertEquals(89f, projected[other]!![CameraField.FOV.ordinal], .001f)
        assertEquals(75f, projected[parent]!![CameraField.FOV.ordinal], .001f)
    }

    @Test fun coupledEndpointsMatchOrderedSequentialApplication() {
        val initial = List<FloatArray?>(PROFILE_COUNT) { defaults(it) }
        val base = initial[T_CAM]!!
        base[CameraField.FOV_START.ordinal] = 100f
        base[CameraField.FOV_END.ordinal] = 300f
        val end = Step(T_CAM, fieldMask(CameraField.FOV_END), stale(CameraField.FOV_END, 150f))
        val start = Step(T_CAM, fieldMask(CameraField.FOV_START), stale(CameraField.FOV_START, 200f))
        val result = verify(initial, listOf(end, start), listOf(1, 1), "end then start")
        assertEquals(130f, result[T_CAM]!![CameraField.FOV_START.ordinal], .001f)
        assertEquals(150f, result[T_CAM]!![CameraField.FOV_END.ordinal], .001f)
        val reversed = verify(initial, listOf(start, end), listOf(2), "start then end")
        assertEquals(200f, reversed[T_CAM]!![CameraField.FOV_START.ordinal], .001f)
        assertEquals(220f, reversed[T_CAM]!![CameraField.FOV_END.ordinal], .001f)
    }

    @Test fun seededModelAgreesAcrossIndependentBatchesAndOrderedSlots() {
        for (seed in listOf(1, 42, 731, 8900, 0xC04, 0x5B5)) {
            val random = Random(seed)
            val initial = List<FloatArray?>(PROFILE_COUNT) { if (random.nextBoolean()) defaults(it) else null }
            val steps = List(320) {
                val mode = random.nextInt(PROFILE_COUNT)
                val field = CameraField.entries.random(random)
                val value = if (random.nextBoolean()) field.min else field.max
                when (random.nextInt(9)) {
                    0 -> Step(mode, INHERIT_PROFILE, defaults(mode))
                    1 -> Step(mode, ALL_FIELDS, stale(field, value))
                    2 -> Step(mode, maskFor(CameraPart.DYNAMICS), stale(field, value))
                    else -> Step(mode, fieldMask(field), stale(field, value))
                }
            }
            val sizes = generateSequence { random.nextInt(1, 33) }.take(steps.size).toList()
            verify(initial, steps, sizes, "seed=$seed")
        }
    }

    @Test fun failedBatchAnd1024IndependentControllerEditsRetainAllFieldsAfterReopen() {
        val thread = ScheduledThreadPoolExecutor(1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val persisted = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val calls = AtomicInteger()
        val db = TestCameraData()
        val mainMode = T_CAM
        val otherMode = profileOf(2, T_CAM)
        val work = CameraWork(thread, { edits ->
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, SECONDS))
                db.failure = WriteFailure.DURING_WRITE
                try {
                    CameraStore(db).saveEdits(edits, true)
                } finally {
                    db.failure = null
                }
            } else CameraStore(db).saveEdits(edits, true)
        }, { persisted.countDown() }, { failed.countDown() })
        try {
            work.save(mapOf(mainMode to edit(CameraField.X, .731f, mainMode)))
            assertTrue(entered.await(5, SECONDS))
            repeat(1024) { step ->
                val mode = if (step % 2 == 0) mainMode else otherMode
                val field = if (mode == mainMode) CameraField.FOV else CameraField.Z
                val value = if (mode == mainMode) 70f + (step % 100) / 10f else .422f
                work.save(mapOf(mode to edit(field, value, mode)))
            }
            assertEquals(1, thread.queue.size)
            release.countDown()
            assertTrue(failed.await(5, SECONDS))
            assertTrue(persisted.await(5, SECONDS))
            val store = CameraStore(db.reopen())
            assertEquals(2, calls.get())
            assertEquals(.731f, store.read(mainMode)!![CameraField.X.ordinal], .001f)
            assertEquals(72.2f, store.read(mainMode)!![CameraField.FOV.ordinal], .001f)
            assertEquals(.422f, store.read(otherMode)!![CameraField.Z.ordinal], .001f)
            assertEquals(fieldMask(CameraField.X) or fieldMask(CameraField.FOV), store.pendingProfile(mainMode)?.mask)
            assertEquals(fieldMask(CameraField.Z), store.pendingProfile(otherMode)?.mask)
        } finally {
            release.countDown()
            thread.shutdownNow()
        }
    }

    private data class Step(val mode: Int, val mask: Int, val values: FloatArray)

    private fun verify(
        initial: List<FloatArray?>, steps: List<Step>, sizes: List<Int>, label: String,
    ): List<FloatArray?> {
        // Replay original operations in an independent interpreter. The assertion checks every prefix.
        val expected = initial.toMutableList()
        val all = linkedMapOf<Int, CameraProfileEdit>()
        var index = 0
        for (size in sizes) {
            val part = linkedMapOf<Int, CameraProfileEdit>()
            repeat(size.coerceAtMost(steps.size - index)) {
                val step = steps[index++]
                model(expected, step)
                mergeCameraEdits(part, mapOf(step.mode to CameraProfileEdit(step.mask, step.values)))
            }
            mergeCameraEdits(all, part)
            val actual = applyCameraEdits(initial, all)
            for (mode in actual.indices) assertArrayEquals("$label prefix=$index mode=$mode",
                expected[mode], actual[mode], .001f)
            if (index == steps.size) break
        }
        assertEquals(steps.size, index)
        return applyCameraEdits(initial, all)
    }

    private fun model(profiles: MutableList<FloatArray?>, step: Step) {
        val mode = step.mode
        if (step.mask == INHERIT_PROFILE) {
            profiles[mode] = null
            return
        }
        val parent = mode % VIEW_COUNT
        val base = profiles[mode] ?: profiles[parent].takeUnless { parent == mode } ?: defaults(mode)
        val next = base.copyOf()
        for (field in CameraField.entries) {
            if (step.mask and fieldMask(field) != 0) next[field.ordinal] = field.normalize(step.values[field.ordinal])
        }
        val start = CameraField.FOV_START.ordinal
        val end = CameraField.FOV_END.ordinal
        if (next[end] - next[start] < 20f) {
            if (step.mask and (1 shl end) != 0) next[end] = next[start] + 20f
            else next[start] = next[end] - 20f
        }
        profiles[mode] = next
    }

    private fun fieldMask(field: CameraField) = 1 shl field.ordinal
    private fun stale(field: CameraField, value: Float) = defaults(COCKPIT).apply { this[field.ordinal] = value }

    private fun edit(field: CameraField, value: Float, mode: Int) =
        CameraProfileEdit(1 shl field.ordinal, defaults(mode).apply { this[field.ordinal] = value })
}
