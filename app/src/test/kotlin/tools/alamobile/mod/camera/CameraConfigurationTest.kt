// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

internal class CameraConfigurationTest {
    private val parent = T_CAM
    private val child = profileOf(1, T_CAM)
    private val child2 = profileOf(2, T_CAM_ALT)
    private val x = 1 shl CameraField.X.ordinal
    private val fov = 1 shl CameraField.FOV.ordinal
    private val start = 1 shl CameraField.FOV_START.ordinal
    private val end = 1 shl CameraField.FOV_END.ordinal

    @Test fun lostReceiptAfterNewerWriteAndOldInheritNeverReapply() {
        val system = TestSystem()
        val first = system.enqueue(profile(child, fov, CameraField.FOV, 89f))
        val lost = system.deliver(first)
        system.module(profile(child, fov, CameraField.FOV, 102f))
        system.restart()
        assertEquals(lost.receipt, system.deliver(first).receipt)
        assertEquals(ConfigResult.INVALID, system.deliver(first.replace("89.0", "91.0")).receipt.code)
        assertEquals(102f, at(system.server().state, child, CameraField.FOV))
        system.ack(first, lost)
        system.pull()
        val inherit = system.enqueue(inherit(child))
        val firstInherit = system.deliver(inherit)
        system.module(profile(child, fov, CameraField.FOV, 109f))
        assertEquals(firstInherit.receipt, system.deliver(inherit).receipt)
        system.ack(inherit, system.deliver(inherit))
        val independent = system.enqueue(profile(child, x, CameraField.X, 1f))
        system.ack(independent, system.deliver(independent))
        assertEquals(ConfigResult.RETIRED, system.deliver(inherit).receipt.code)
        assertEquals(109f, at(system.server().state, child, CameraField.FOV))
        assertEquals(1f, at(system.server().state, child, CameraField.X))
    }

    @Test fun firstChildUsesParentAtItsOrderedPosition() {
        for (parentFirst in listOf(false, true)) for (mode in listOf(child, child2)) {
            val system = TestSystem()
            val base = viewOf(mode)
            system.module(profile(base, x, CameraField.X, 1f))
            system.pull()
            val branch = profile(mode, fov, CameraField.FOV, 89f)
            val parentWrite = profile(base, x, CameraField.X, 2f)
            val pending = (if (parentFirst) listOf(parentWrite, branch) else listOf(branch, parentWrite)).map(system::enqueue)
            system.restart()
            for (payload in pending) {
                val reply = system.deliver(payload)
                assertEquals(ConfigResult.APPLIED, reply.receipt.code)
                system.ack(payload, reply)
            }
            assertEquals(if (parentFirst) 2f else 1f, at(system.server().state, mode, CameraField.X))
            assertEquals(2f, at(system.server().state, base, CameraField.X))
        }
        val system = TestSystem()
        val branch = system.enqueue(profile(child, fov, CameraField.FOV, 89f))
        system.module(profile(parent, x, CameraField.X, 2f))
        val reply = system.deliver(branch)
        assertEquals(ConfigResult.CONFLICT, reply.receipt.code)
        system.ack(branch, reply)
        assertEquals(branch, system.replica().conflicts.single().payload)
        assertNull(system.server().state.slots[child].values)
    }

    @Test fun legitimateSnapshotsCannotRebaseFrozenEndpointCandidate() {
        val system = TestSystem()
        system.module(profile(parent, ALL_FIELDS, CameraField.FOV_START, 100f))
        system.pull()
        val payload = system.enqueue(profile(parent, start, CameraField.FOV_START, 250f))
        system.module(profile(parent, end, CameraField.FOV_END, 150f))
        system.pull()
        assertEquals(130f, at(system.projected().state, parent, CameraField.FOV_START))
        assertEquals(payload, system.replica().outbox.single())
        system.restart()
        system.module(profile(parent, end, CameraField.FOV_END, 300f))
        system.pull()
        assertEquals(payload, system.replica().outbox.single())
        system.ack(payload, system.deliver(payload))
        assertEquals(250f, at(system.server().state, parent, CameraField.FOV_START))
    }

    @Test fun equalFullPresetAndFirstEditUndoRespectSource() {
        val system = TestSystem()
        val inherited = system.projected().state.effective(child)
        val same = system.enqueue(ConfigAction(listOf(ConfigChange.Profile(child, ALL_FIELDS, inherited.toList())), profileScope(child)))
        system.ack(same, system.deliver(same))
        assertNotNull(system.server().state.slots[child].values)
        system.editHistory(profileScope(child), false)
        assertTrue(system.server().state.slots[child].inherited)
        system.editHistory(profileScope(child), true)
        assertArrayEquals(inherited, system.server().state.effective(child), .001f)
        system.editHistory(profileScope(child), false)
        val edit = system.enqueue(profile(child, x, CameraField.X, 1f))
        system.ack(edit, system.deliver(edit))
        system.editHistory(profileScope(child), false)
        system.module(profile(parent, fov, CameraField.FOV, 98f))
        assertEquals(98f, at(system.server().state, child, CameraField.FOV))
        system.editHistory(profileScope(child), true)
        assertEquals(1f, at(system.server().state, child, CameraField.X))
        val explicit = system.enqueue(inherit(child))
        system.ack(explicit, system.deliver(explicit))
        assertEquals(98f, at(system.server().state, child, CameraField.FOV))
    }

    @Test fun undoFirstBranchProtectsAnotherControllersIndependentCustomization() {
        val system = TestSystem()
        system.module(profile(parent, fov, CameraField.FOV, 70f))
        system.pull()
        val edit = system.enqueue(profile(child, fov, CameraField.FOV, 89f))
        system.ack(edit, system.deliver(edit))
        system.module(profile(child, x, CameraField.X, 2f))
        system.pull()
        system.editHistory(profileScope(child), false)
        assertNotNull(system.server().state.slots[child].values)
        assertEquals(70f, at(system.server().state, child, CameraField.FOV))
        assertEquals(2f, at(system.server().state, child, CameraField.X))
        system.editHistory(profileScope(child), true)
        assertEquals(89f, at(system.server().state, child, CameraField.FOV))
        assertEquals(2f, at(system.server().state, child, CameraField.X))
    }

    @Test fun migrationRetainsLegacyCommittedDataAndQuarantinesOldPendingMasks() {
        val data = ConfigMemoryData()
        val legacy = CameraStore(data)
        legacy.write(parent, ALL_FIELDS, defaults(parent).also { it[CameraField.FOV.ordinal] = 89f })
        legacy.inherit(child, queued = true)
        assertTrue(legacy.named.saveServer("old", SavedCamera(ALL_FIELDS, defaults(parent)), null))
        val upgraded = CameraAuthority(data).read("game", "53e5cc13-235b-4142-95bb-9b643c9647c9")
        assertEquals(89f, at(upgraded.state, parent, CameraField.FOV))
        assertTrue(upgraded.state.slots[child].inherited)
        assertTrue("old" in upgraded.state.presets)
        assertTrue(CameraClient(data).read().outbox.isEmpty())
        assertEquals(INHERIT_PROFILE, legacy.pending(child))
        assertEquals(upgraded, CameraAuthority(data).read("game", "53e5cc13-235b-4142-95bb-9b643c9647c9"))
    }

    @Test fun namedHistorySurvivesRestartAndProtectsSameName() {
        val system = TestSystem()
        fun commit(action: ConfigAction) = system.enqueue(action).let { system.ack(it, system.deliver(it)) }
        commit(preset("one", 89f))
        commit(preset("one", 98f))
        commit(preset("one", null))
        system.module(preset("two", 106f))
        system.restart()
        system.editHistory(PRESET_SCOPE, false)
        assertEquals(98f, fieldValue(system.server().state.presets.getValue("one").saved().values, CameraField.FOV))
        system.editHistory(PRESET_SCOPE, false)
        assertEquals(89f, fieldValue(system.server().state.presets.getValue("one").saved().values, CameraField.FOV))
        system.editHistory(PRESET_SCOPE, true)
        assertTrue("two" in system.server().state.presets)
        system.module(preset("one", 109f))
        system.pull()
        val action = ConfigAction(scope = PRESET_SCOPE, historyTarget = system.projected().history.undo.last().id)
        val undo = system.enqueue(action)
        val reply = system.deliver(undo)
        assertEquals(ConfigResult.CONFLICT, reply.receipt.code)
        system.ack(undo, reply)
        assertEquals(109f, fieldValue(system.server().state.presets.getValue("one").saved().values, CameraField.FOV))
    }

    @Test fun ackFailureOldSnapshotAndEpochReplacementPreservePending() {
        val system = TestSystem()
        val old = system.server()
        val first = system.enqueue(profile(parent, fov, CameraField.FOV, 89f))
        system.moduleData.fail = true
        assertThrows(CameraStorageException::class.java) { system.deliver(first) }
        assertEquals(old, system.server())
        val receipt = system.deliver(first)
        system.gameData.fail = true
        assertThrows(CameraStorageException::class.java) { system.ack(first, receipt) }
        system.restart()
        assertEquals(first, system.replica().outbox.single())
        system.ack(first, system.deliver(first))
        system.client.updateMirror(old)
        assertEquals(receipt.snapshot, system.replica().mirror)

        val queued = system.enqueue(profile(parent, x, CameraField.X, 1f))
        val replacement = CameraAuthority(ConfigMemoryData()).read("game", system.replica().origin)
        system.client.updateMirror(replacement)
        assertTrue(system.replica().outbox.isEmpty())
        assertEquals(queued, system.replica().conflicts.single().payload)
        system.client.updateMirror(receipt.snapshot)
        assertEquals(replacement, system.replica().mirror)
    }

    @Test fun mergeImportAndSlotIsolation() {
        val system = TestSystem()
        system.module(preset("retain", 81f))
        system.module(profile(child2, fov, CameraField.FOV, 111f))
        val update = preset("imported", 87f).changes + listOf(ConfigChange.Profile(child, INHERIT_PROFILE))
        system.module(ConfigAction(update, IMPORT_SCOPE))
        assertEquals(setOf("imported", "retain"), system.server().state.presets.keys)
        assertEquals(111f, at(system.server().state, child2, CameraField.FOV))
        assertTrue(system.server().state.slots[child].inherited)
    }

    @Test fun capacityRetainsConflictsAndDoesNotAcceptUnsequencedWrites() {
        val system = TestSystem()
        val drafts = List(MAX_CONFIG_PENDING) { index ->
            system.enqueue(profile(parent, fov, CameraField.FOV, 60f + index % 30))
        }
        val replica = system.replica()
        val extra = replica.command(system.projected(), inherit(parent))
        assertNull(system.client.enqueue(configurationJson.encodeToString(extra)))
        assertEquals(ConfigResult.OUT_OF_ORDER, system.deliver(drafts[1]).receipt.code)
        assertEquals(drafts, system.replica().outbox)
    }

    @Test fun seededDualReplicaFieldAndReceiptDifferential() {
        val seed = 560619
        val random = Random(seed)
        val system = TestSystem()
        val model = ConfigurationReference()
        val trace = ArrayDeque<String>()
        repeat(10_240) { step ->
            val mode = random.nextInt(PROFILE_COUNT)
            val field = if (random.nextBoolean()) CameraField.X else CameraField.FOV
            val raw = if (field == CameraField.X) random.nextInt(-4, 5).toFloat() else random.nextInt(55, 125).toFloat()
            val game = profile(mode, 1 shl field.ordinal, field, raw)
            val competing = random.nextBoolean()
            val same = random.nextBoolean()
            val other = if (same) field else if (field == CameraField.X) CameraField.FOV else CameraField.X
            val otherValue = if (other == CameraField.X) 2f else 133f
            trace.addLast("$step:$mode/$field=$raw local=$competing/$other=$otherValue")
            if (trace.size > 14) trace.removeFirst()
            try {
                // Start each profile as custom so independent field edits can commute.
                if (!model.custom.contains(mode)) {
                    val initial = defaults(mode)
                    system.module(ConfigAction(listOf(ConfigChange.Profile(mode, ALL_FIELDS, initial.toList())), profileScope(mode)))
                    model.seed(mode, initial[CameraField.X.ordinal], initial[CameraField.FOV.ordinal])
                }
                system.pull()
                val pending = system.enqueue(game)
                if (competing) {
                    system.module(profile(mode, 1 shl other.ordinal, other, otherValue))
                    model.write(mode, other, otherValue)
                }
                val expect = if (competing && same) ConfigResult.CONFLICT else ConfigResult.APPLIED
                val accepted = system.deliver(pending)
                assertEquals(expect, accepted.receipt.code)
                if (expect == ConfigResult.APPLIED) model.write(mode, field, raw)
                if (random.nextBoolean()) system.restart()
                if (random.nextBoolean()) system.pull() // A snapshot is allowed to beat the reply.
                val repeated = system.deliver(pending)
                assertEquals(accepted.receipt, repeated.receipt)
                system.ack(pending, repeated)
                if (expect == ConfigResult.CONFLICT) system.client.discardConflict(pending)
                val authoritative = system.server().state
                val projected = system.projected().state
                assertEquals(model.revision, authoritative.revision)
                for ((key, value) in model.values) {
                    assertEquals(value, at(authoritative, key.first, key.second), .0001f)
                    assertEquals(value, at(projected, key.first, key.second), .0001f)
                }
            } catch (failure: AssertionError) {
                throw AssertionError("seed=$seed step=$step recent=$trace", failure)
            }
        }
    }

    private class ConfigurationReference {
        var revision = 0L
        val custom = mutableSetOf<Int>()
        val values = mutableMapOf<Pair<Int, CameraField>, Float>()
        fun seed(mode: Int, x: Float, fov: Float) {
            custom.add(mode)
            values[mode to CameraField.X] = x
            values[mode to CameraField.FOV] = fov
            revision++
        }
        fun write(mode: Int, field: CameraField, value: Float) {
            values[mode to field] = value
            revision++
        }
    }

    internal class TestSystem(val moduleData: ConfigMemoryData = ConfigMemoryData(), val gameData: ConfigMemoryData = ConfigMemoryData()) {
        var authority = CameraAuthority(moduleData)
        var client = CameraClient(gameData)
        private val moduleOrigin = "72d9bce9-b3dd-43b8-a55d-fe9a4ee486b7"

        init { pull() }

        fun replica() = client.read()
        fun server() = authority.read("game", replica().origin)
        fun projected() = checkNotNull(replica().projection())
        fun pull() = client.updateMirror(server())
        fun restart() { authority = CameraAuthority(moduleData); client = CameraClient(gameData) }
        fun enqueue(action: ConfigAction): String {
            val payload = configurationJson.encodeToString(replica().command(projected(), action))
            checkNotNull(client.enqueue(payload))
            return payload
        }

        fun deliver(payload: String) = checkNotNull(authority.submit("game", payload))
        fun ack(payload: String, reply: ConfigReply) = checkNotNull(client.acknowledge(payload, reply))

        fun module(action: ConfigAction) {
            val view = authority.read("module", moduleOrigin)
            val command = CameraReplica(origin = moduleOrigin).command(view, action, view.settled + 1)
            val reply = checkNotNull(authority.submit("module", configurationJson.encodeToString(command)))
            assertEquals(ConfigResult.APPLIED, reply.receipt.code)
        }

        fun editHistory(scope: String, redo: Boolean) {
            val entry = checkNotNull(projected().history.entry(scope, redo))
            val payload = enqueue(ConfigAction(scope = scope, historyTarget = entry.id, redo = redo))
            val reply = deliver(payload)
            assertEquals(ConfigResult.APPLIED, reply.receipt.code)
            ack(payload, reply)
        }
    }

    private fun profile(mode: Int, mask: Int, field: CameraField, value: Float): ConfigAction {
        val values = defaults(mode).also { it[field.ordinal] = value }
        return ConfigAction(listOf(ConfigChange.Profile(mode, mask, values.toList())), profileScope(mode))
    }

    private fun inherit(mode: Int) = ConfigAction(listOf(ConfigChange.Profile(mode, INHERIT_PROFILE)), profileScope(mode))
    private fun preset(name: String, value: Float?) = ConfigAction(listOf(ConfigChange.Preset(name,
        value?.let { ConfigPreset(ALL_FIELDS, defaults(parent).also { a -> a[CameraField.FOV.ordinal] = value }.toList()) })), PRESET_SCOPE)
    private fun at(state: CameraConfiguration, mode: Int, field: CameraField) = state.effective(mode)[field.ordinal]
}

internal class ConfigMemoryData : CameraData {
    private var persisted: Map<String, Any> = emptyMap()
    var fail = false
    override fun <T> read(block: (Map<String, Any>) -> T): T = block(persisted)
    override fun <T> write(block: (MutableMap<String, Any>) -> T): T {
        val copy = persisted.toMutableMap()
        val result = block(copy)
        if (fail) {
            fail = false
            throw CameraStorageException("simulated write failure")
        }
        persisted = copy
        return result
    }
}
