// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

internal class CameraConfigurationReferenceTest {
    private val parent = T_CAM
    private val child = profileOf(2, T_CAM)
    private val baseline = listOf(
        70f, 0f, 0f, 0f, 0f, 0f, 0f, .1f, 1f, 100f, 10f, 0f,
        0f, 0f, 0f, 0f, 0f, 300f, 140f, 300f, 5f, 100f, 0f, 0f,
    )

    private data class Rule(val min: Float, val max: Float, val step: Float)
    private val rules = listOf(
        Rule(10f, 150f, .1f), Rule(-5f, 5f, .001f), Rule(-5f, 5f, .001f), Rule(-5f, 5f, .001f),
        Rule(-45f, 45f, .1f), Rule(-90f, 90f, .1f), Rule(-30f, 30f, .1f), Rule(.02f, 1f, .01f),
        Rule(0f, 1f, 1f), Rule(0f, 200f, 1f), Rule(0f, 30f, .5f), Rule(0f, 100f, 1f),
        Rule(0f, 100f, 1f), Rule(0f, 100f, 1f), Rule(0f, 100f, 1f), Rule(0f, 100f, 1f),
        Rule(0f, 100f, 1f), Rule(100f, 900f, 10f), Rule(30f, 280f, 5f), Rule(60f, 380f, 5f),
        Rule(0f, 20f, .1f), Rule(60f, 500f, 10f), Rule(0f, 100f, 1f), Rule(0f, 100f, 1f),
    )

    private data class Round(val field: Int, val raw: Float, val delivery: Int)
    private data class Branch(val values: List<Float>? = null, val inherited: Boolean = false)
    private data class State(
        val parent: List<Float>,
        val branch: Branch = Branch(),
        val records: Map<String, List<Float>> = emptyMap(),
    )
    private enum class Kind { PATCH, REPLACE, INHERIT, PUT, DELETE, UNDO, REDO }
    private data class Intent(val kind: Kind, val field: Int = 0, val raw: Float = 0f, val preset: Boolean = false)
    private data class Pending(val sequence: Long, val intent: Intent, val payload: String)
    private data class Frame(val before: State, val after: State, val preset: Boolean)
    private data class Spec(
        val state: State,
        val revision: Long,
        val settled: Long = 0,
        val undo: List<Frame> = emptyList(),
        val redo: List<Frame> = emptyList(),
    )

    @Test fun allFieldReferenceComparesLocalProjectionBothStoresReceiptsAndHistory() {
        val seed = 560624
        val random = Random(seed)
        val rounds = rules.mapIndexed { field, rule ->
            Round(field, rule.min + random.nextFloat() * (rule.max - rule.min), random.nextInt(4))
        }.shuffled(random)
        try {
            run(rounds)
        } catch (failure: AssertionError) {
            var minimal = rounds
            var index = 0
            while (index < minimal.size) {
                val reduced = minimal.filterIndexed { i, _ -> i != index }
                val stillFails = try { run(reduced); false } catch (_: AssertionError) { true }
                if (stillFails) {
                    minimal = reduced
                    index = 0
                } else index++
            }
            throw AssertionError("seed=$seed deletion-minimal rounds=$minimal", failure)
        }
    }

    private fun run(rounds: List<Round>) {
        val real = CameraConfigurationTest.TestSystem()
        real.module(ConfigAction(listOf(ConfigChange.Profile(parent, ALL_FIELDS, baseline)), profileScope(parent)))
        real.pull()
        var authority = Spec(State(baseline), revision = 1)
        var mirror = authority
        var nextSequence = 1L
        val outbox = ArrayDeque<Pending>()

        fun projected(): Spec = outbox.fold(mirror) { view, operation ->
            if (operation.sequence <= mirror.settled) view else reduce(view, operation.intent)
        }

        fun compare() {
            verify(authority, real.server())
            verify(mirror, checkNotNull(real.replica().mirror))
            verify(projected(), real.projected(), projected = true)
            assertEquals(outbox.map { it.payload }, real.replica().outbox)
        }

        fun operation(intent: Intent, schedule: Int) {
            val action = when (intent.kind) {
                Kind.PATCH -> ConfigAction(listOf(ConfigChange.Profile(child, 1 shl intent.field,
                    baseline.mapIndexed { i, value -> if (i == intent.field) intent.raw else value })), profileScope(child))
                Kind.REPLACE -> ConfigAction(listOf(ConfigChange.Profile(child, ALL_FIELDS, baseline)), profileScope(child))
                Kind.INHERIT -> ConfigAction(listOf(ConfigChange.Profile(child, INHERIT_PROFILE)), profileScope(child))
                Kind.PUT, Kind.DELETE -> ConfigAction(listOf(ConfigChange.Preset("ref",
                    if (intent.kind == Kind.DELETE) null else ConfigPreset(ALL_FIELDS, baseline))), PRESET_SCOPE)
                Kind.UNDO, Kind.REDO -> {
                    val scope = if (intent.preset) PRESET_SCOPE else profileScope(child)
                    val entry = checkNotNull(real.projected().history.entry(scope, intent.kind == Kind.REDO))
                    ConfigAction(scope = scope, historyTarget = entry.id, redo = intent.kind == Kind.REDO)
                }
            }
            val raw = real.enqueue(action)
            outbox.addLast(Pending(nextSequence++, intent, raw))
            compare()

            if (schedule == 0) {
                real.moduleData.fail = true
                assertThrows(CameraStorageException::class.java) { real.deliver(raw) }
                real.restart()
                compare()
            }

            val first = real.deliver(raw)
            authority = reduce(authority, intent).copy(settled = authority.settled + 1)
            assertEquals(ConfigResult.APPLIED, first.receipt.code)
            assertEquals(authority.revision, first.receipt.revision)
            compare()
            if (schedule and 1 != 0) {
                real.pull()
                mirror = authority
                compare()
            }
            if (schedule and 2 != 0) {
                real.gameData.fail = true
                assertThrows(CameraStorageException::class.java) { real.ack(raw, first) }
                real.restart()
                compare()
            }
            val retry = real.deliver(raw)
            assertEquals(first.receipt, retry.receipt)
            real.ack(raw, retry)
            outbox.removeFirst()
            mirror = authority
            compare()
        }

        for (round in rounds) {
            operation(Intent(Kind.REPLACE), round.delivery)
            operation(Intent(Kind.PATCH, round.field, round.raw), round.delivery xor 1)
            operation(Intent(Kind.UNDO), round.delivery)
            operation(Intent(Kind.REDO), round.delivery)
            operation(Intent(Kind.INHERIT), round.delivery xor 2)
            operation(Intent(Kind.PATCH, round.field, round.raw), round.delivery)
            operation(Intent(Kind.UNDO), round.delivery)
            operation(Intent(Kind.REDO), round.delivery xor 3)
            operation(Intent(Kind.PUT, preset = true), round.delivery)
            operation(Intent(Kind.DELETE, preset = true), round.delivery)
            operation(Intent(Kind.UNDO, preset = true), round.delivery)
            operation(Intent(Kind.REDO, preset = true), round.delivery)
        }
    }

    private fun reduce(before: Spec, intent: Intent): Spec {
        val state = before.state
        if (intent.kind == Kind.UNDO || intent.kind == Kind.REDO) {
            val redo = intent.kind == Kind.REDO
            val from = if (redo) before.redo else before.undo
            val index = from.indexOfLast { it.preset == intent.preset }
            val frame = from[index]
            val desired = if (redo) frame.after else frame.before
            val applied = if (frame.preset) state.copy(records = desired.records)
            else state.copy(branch = if (desired.branch.values == null) Branch(inherited = true) else desired.branch)
            val remaining = from.filterIndexed { i, _ -> i != index }
            return if (redo) before.copy(state = applied, revision = before.revision + 1,
                undo = (before.undo + frame).takeLast(24), redo = remaining)
            else before.copy(state = applied, revision = before.revision + 1,
                undo = remaining, redo = (before.redo + frame).takeLast(24))
        }
        val next = when (intent.kind) {
            Kind.REPLACE -> state.copy(branch = Branch(baseline))
            Kind.INHERIT -> state.copy(branch = Branch(inherited = true))
            Kind.PUT -> state.copy(records = state.records + ("ref" to baseline))
            Kind.DELETE -> state.copy(records = state.records - "ref")
            Kind.PATCH -> {
                val values = (state.branch.values ?: state.parent).toMutableList()
                val field = intent.field
                val scale = rules[field]
                val raw = intent.raw
                val rounded = ((raw.coerceIn(scale.min, scale.max) / scale.step).roundToInt() * scale.step)
                    .coerceIn(scale.min, scale.max)
                values[field] = when (field) {
                    18 -> minOf(rounded, values[19] - 20f)
                    19 -> maxOf(rounded, values[18] + 20f)
                    else -> rounded
                }
                state.copy(branch = Branch(values))
            }
            else -> error("history handled above")
        }
        val frame = Frame(state, next, intent.preset)
        return before.copy(state = next, revision = before.revision + 1,
            undo = (before.undo + frame).takeLast(24), redo = before.redo.filterNot { it.preset == intent.preset })
    }

    private fun verify(expected: Spec, actual: ConfigSnapshot, projected: Boolean = false) {
        assertEquals(expected.revision, actual.state.revision)
        if (!projected) assertEquals(expected.settled, actual.settled)
        assertEquals(expected.state.branch.inherited, actual.state.slots[child].inherited)
        assertEquals(expected.state.branch.values == null, actual.state.slots[child].values == null)
        assertArrayEquals((expected.state.branch.values ?: expected.state.parent).toFloatArray(),
            actual.state.effective(child), .0001f)
        assertEquals(expected.state.records.keys, actual.state.presets.keys)
        for ((name, fields) in expected.state.records) {
            assertArrayEquals(fields.toFloatArray(), actual.state.presets.getValue(name).values.toFloatArray(), .0001f)
        }
        for ((preset, scope) in listOf(false to profileScope(child), true to PRESET_SCOPE)) {
            assertEquals(expected.undo.any { it.preset == preset }, actual.history.entry(scope, false) != null)
            assertEquals(expected.redo.any { it.preset == preset }, actual.history.entry(scope, true) != null)
        }
    }
}
