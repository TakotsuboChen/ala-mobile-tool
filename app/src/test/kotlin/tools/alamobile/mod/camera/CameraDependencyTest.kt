// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

internal class CameraDependencyTest {
    private val x = CameraField.X
    private val y = CameraField.Y
    private val start = CameraField.FOV_START
    private val end = CameraField.FOV_END
    private val angle = CameraField.FOV

    @Test fun observedParentVectorRejectsAliasesAndDependentSuccessorsAcrossBothChildCars() {
        for (car in 1..2) for (parent in listOf(T_CAM, T_CAM_ALT)) for (coupled in listOf(false, true)) {
            val child = profileOf(car, parent)
            val s = CameraConfigurationTest.TestSystem()
            s.module(replace(parent, y to 1f, start to 40f, end to 300f))
            s.pull()
            val first = s.enqueue(if (coupled) field(parent, start, 250f) else field(parent, x, 1f))
            val branch = s.enqueue(field(child, angle, 89f))
            val sameChild = s.enqueue(field(child, x, 3f))
            val independent = s.enqueue(field(CHASE, y, 4f))
            val seen = s.projected().state.effective(child)
            val external = if (coupled) end else y
            val next = if (coupled) 150f else 2f
            assertEquals(if (coupled) 300f else 1f, seen[external.ordinal])
            s.module(field(parent, external, next))
            val parentReply = s.deliver(first)
            assertEquals(ConfigResult.APPLIED, parentReply.receipt.code)
            assertEquals(next, parentReply.snapshot.state.effective(parent)[external.ordinal])
            if (coupled) assertEquals(130f, parentReply.snapshot.state.effective(parent)[start.ordinal])
            s.pull() // Snapshot and authority waterline arrive before the first receipt.
            assertEquals(listOf(first, branch, sameChild, independent), s.replica().outbox)
            assertNull(s.projected().state.slots[child].values)
            s.restart()
            s.ack(first, s.deliver(first))
            val beforeConflicts = s.server().state.revision
            for (raw in listOf(branch, sameChild)) {
                val firstDecision = s.deliver(raw)
                assertEquals(ConfigResult.CONFLICT, firstDecision.receipt.code)
                assertEquals(0, firstDecision.receipt.dependency)
                s.restart()
                assertEquals(firstDecision.receipt, s.deliver(raw).receipt)
                s.ack(raw, s.deliver(raw))
            }
            assertEquals(beforeConflicts, s.server().state.revision)
            assertEquals(listOf(branch, sameChild), s.replica().conflicts.map { it.payload })
            s.ack(independent, s.deliver(independent))
            assertEquals(4f, s.server().state.effective(CHASE)[y.ordinal])
            val retry = s.replica().command(s.projected(), field(child, angle, 89f))
            assertNotEquals(configurationJson.decodeFromString<ConfigCommand>(branch).id, retry.id)
            val explicit = configurationJson.encodeToString(retry)
            checkNotNull(s.client.enqueue(explicit, resolving = branch))
            val applied = s.deliver(explicit)
            assertEquals(ConfigResult.APPLIED, applied.receipt.code)
            s.ack(explicit, applied)
            assertEquals(next, s.server().state.effective(child)[external.ordinal])
            assertEquals(listOf(sameChild), s.replica().conflicts.map { it.payload })
        }
    }

    @Test fun onlySameSeedConcurrentFirstBranchesMergeAndABACannotPass() {
        val mode = profileOf(1, T_CAM)
        for (replaceSeed in listOf(false, true)) {
            val s = CameraConfigurationTest.TestSystem()
            s.module(replace(T_CAM, y to 1f))
            s.pull()
            val child = s.enqueue(field(mode, x, 3f))
            if (replaceSeed) {
                s.module(replace(T_CAM, y to 2f))
                s.module(field(mode, y, 4f))
                s.module(replace(T_CAM, y to 1f))
            } else s.module(field(mode, y, 4f))
            val applied = s.deliver(child)
            assertEquals(if (replaceSeed) ConfigResult.CONFLICT else ConfigResult.APPLIED, applied.receipt.code)
            assertEquals(4f, s.server().state.effective(mode)[y.ordinal])
            if (!replaceSeed) assertEquals(3f, s.server().state.effective(mode)[x.ordinal], .0001f)
        }
    }

    @Test fun wholeOperationsBindStoredStateButExplicitReplaceDoesNotDependOnParent() {
        val key = profileOf(1, T_CAM)
        for (mask in listOf(ALL_FIELDS, INHERIT_PROFILE)) for (concurrent in listOf(false, true)) {
            val s = CameraConfigurationTest.TestSystem()
            s.module(replace(key, y to 1f))
            s.pull()
            val patch = s.enqueue(field(key, x, 1f))
            val whole = s.enqueue(action(ConfigChange.Profile(key, mask,
                if (mask == ALL_FIELDS) defaults(key).toList() else emptyList())))
            if (concurrent) s.module(field(key, y, 2f))
            s.ack(patch, s.deliver(patch))
            val second = s.deliver(whole)
            assertEquals(if (concurrent) ConfigResult.CONFLICT else ConfigResult.APPLIED, second.receipt.code)
            if (concurrent) assertEquals(2f, s.server().state.effective(key)[y.ordinal])
            else assertEquals(mask == ALL_FIELDS, s.server().state.slots[key].values != null)
        }
        val s = CameraConfigurationTest.TestSystem()
        val whole = s.enqueue(replace(key, y to 1f))
        s.module(field(T_CAM, y, 2f))
        assertEquals(ConfigResult.APPLIED, s.deliver(whole).receipt.code)
        assertEquals(1f, s.server().state.effective(key)[y.ordinal])
    }

    @Test fun wholeOperationRejectsSameValuesAfterIndependentABA() {
        val mode = T_CAM
        val s = CameraConfigurationTest.TestSystem()
        s.module(replace(mode, y to 1f))
        s.pull()
        val second = s.enqueue(replace(mode, y to 4f))
        s.module(field(mode, y, 2f))
        s.module(field(mode, y, 1f))
        assertEquals(1f, s.server().state.effective(mode)[y.ordinal])
        assertEquals(ConfigResult.CONFLICT, s.deliver(second).receipt.code)
    }

    @Test fun pendingRedoChecksEffectButAcceptedHistoryCanRedoItsActualValue() {
        val mode = T_CAM
        val s = CameraConfigurationTest.TestSystem()
        s.module(replace(mode, start to 40f, end to 300f))
        s.pull()
        val change = s.enqueue(field(mode, start, 250f))
        val historyId = checkNotNull(s.projected().history.entry(profileScope(mode), false)).id
        val undo = s.enqueue(ConfigAction(scope = profileScope(mode), historyTarget = historyId))
        val redoAction = ConfigAction(scope = profileScope(mode), historyTarget = historyId, redo = true)
        val predicted = s.enqueue(redoAction)
        assertEquals(250f, s.projected().state.effective(mode)[start.ordinal])
        s.module(field(mode, end, 150f))
        val accepted = s.deliver(change)
        assertEquals(130f, accepted.snapshot.state.effective(mode)[start.ordinal])
        s.ack(change, accepted)
        val compensated = s.deliver(undo)
        assertEquals(ConfigResult.APPLIED, compensated.receipt.code)
        s.ack(undo, compensated)
        s.module(field(mode, end, 300f))
        s.restart()
        val conflict = s.deliver(predicted)
        assertEquals(ConfigResult.CONFLICT, conflict.receipt.code)
        s.ack(predicted, conflict)
        assertEquals(40f, s.server().state.effective(mode)[start.ordinal])
        s.editHistory(profileScope(mode), true)
        assertEquals(130f, s.server().state.effective(mode)[start.ordinal])
    }

    @Test fun orderedImportReadsIntermediateSeedAndRollsBackEarlierWrites() {
        val parent = T_CAM
        val child = profileOf(1, parent)
        for (parentFirst in listOf(false, true)) {
            val s = CameraConfigurationTest.TestSystem()
            s.module(replace(parent, y to 1f))
            val parentWrite = field(parent, y, 2f).changes.single()
            val childWrite = field(child, x, 1f).changes.single()
            val changes = if (parentFirst) listOf(parentWrite, childWrite) else listOf(childWrite, parentWrite)
            s.module(ConfigAction(changes, IMPORT_SCOPE))
            assertEquals(if (parentFirst) 2f else 1f, s.server().state.effective(child)[y.ordinal])
        }

        val s = CameraConfigurationTest.TestSystem()
        s.module(replace(parent, y to 1f))
        val importer = CameraReplica()
        val observed = s.authority.read("module", importer.origin)
        val unrelated = field(CHASE, x, 4f).changes.single()
        val import = ConfigAction(listOf(unrelated, field(child, x, 1f).changes.single()), IMPORT_SCOPE)
        val raw = configurationJson.encodeToString(importer.command(observed, import))
        s.module(field(parent, y, 2f))
        val conflict = checkNotNull(s.authority.submit("module", raw))
        assertEquals(ConfigResult.CONFLICT, conflict.receipt.code)
        assertEquals(1, conflict.receipt.dependency)
        assertNull(conflict.snapshot.state.slots[CHASE].values)
        assertNull(conflict.snapshot.state.slots[child].values)
    }

    @Test fun laterFieldReadChecksActualValueEvenWithSameProducerAndVersion() {
        val mode = T_CAM
        val s = CameraConfigurationTest.TestSystem()
        s.module(replace(mode, start to 40f, end to 300f))
        s.pull()
        val first = s.enqueue(field(mode, start, 250f))
        val second = s.enqueue(field(mode, start, 200f))
        s.module(field(mode, end, 150f))
        s.ack(first, s.deliver(first))
        assertEquals(130f, s.server().state.effective(mode)[start.ordinal])
        s.module(field(mode, end, 300f))
        val reply = s.deliver(second)
        assertEquals(ConfigResult.CONFLICT, reply.receipt.code)
        assertEquals(130f, reply.snapshot.state.effective(mode)[start.ordinal])
    }

    @Test fun largestMergeStaysWithinWireLimitsAndPreservesAllDeclaredSlots() {
        val s = CameraConfigurationTest.TestSystem()
        val value = ConfigPreset(ALL_FIELDS, defaults(T_CAM).toList())
        val old = (0 until MAX_PRESETS).map { ConfigChange.Preset("旧版预设-$it", value) }
        s.module(ConfigAction(old, IMPORT_SCOPE))
        val additions = (0 until MAX_PRESETS).map { ConfigChange.Preset("新增预设-$it", value) }
        val modeEdits = (0 until PROFILE_COUNT).map { replace(it, y to 2f).changes.single() }
        val importer = CameraReplica()
        val view = s.authority.read("module", importer.origin)
        val command = importer.command(view, ConfigAction(modeEdits + additions + old.map { it.copy(value = null) }, IMPORT_SCOPE))
        val payload = configurationJson.encodeToString(command)
        assertTrue(payload.length < MAX_CONFIG_COMMAND_CHARS)
        val reply = checkNotNull(s.authority.submit("module", payload))
        assertEquals(ConfigResult.APPLIED, reply.receipt.code)
        assertTrue(configurationJson.encodeToString(reply).length < MAX_CONFIG_RESPONSE_CHARS)
        assertEquals(additions.map { it.name }.toSet(), reply.snapshot.state.presets.keys)
        assertTrue(reply.snapshot.state.slots.all { it.values?.get(y.ordinal) == 2f })
    }

    @Test fun malformedDependencyConsumesTheSequenceWithoutAnEdit() {
        val s = CameraConfigurationTest.TestSystem()
        val command = s.replica().command(s.projected(), field(T_CAM, x, 1f))
        val raw = configurationJson.encodeToString(command.copy(dependencies = emptyList()))
        val invalid = s.deliver(raw)
        assertEquals(ConfigResult.INVALID, invalid.receipt.code)
        assertEquals(0L, invalid.receipt.revision)
        assertEquals(1L, invalid.snapshot.settled)
        assertEquals(invalid.receipt, s.deliver(raw).receipt)
        assertEquals(ConfigResult.INVALID, s.deliver(configurationJson.encodeToString(command)).receipt.code)
    }

    private fun field(mode: Int, field: CameraField, value: Float) = action(ConfigChange.Profile(
        mode, 1 shl field.ordinal, defaults(mode).also { it[field.ordinal] = value }.toList(),
    ))

    private fun replace(mode: Int, vararg fields: Pair<CameraField, Float>) = action(ConfigChange.Profile(
        mode, ALL_FIELDS, defaults(mode).also { values -> fields.forEach { values[it.first.ordinal] = it.second } }.toList(),
    ))

    private fun action(change: ConfigChange.Profile) = ConfigAction(listOf(change), profileScope(change.mode))
}
