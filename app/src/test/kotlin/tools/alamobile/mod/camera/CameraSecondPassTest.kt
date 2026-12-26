package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

internal class CameraSecondPassTest {
    private val mode = profileOf(1, T_CAM)
    private val scope = profileScope(mode)

    @Test fun defaultsEnableStaticAndPreserveExplicitOff() {
        assertTrue(cameraEnabledByDefault(emptyMap()))
        assertFalse(cameraEnabledByDefault(mapOf("enabled" to false)))
        assertEquals(0f, defaults(mode)[CameraField.ENABLED.ordinal])
        assertTrue(CameraAuthority(Memory()).read("module", CameraReplica().origin).state.enabled)
        assertFalse(CameraAuthority(Memory(mutableMapOf("enabled" to false))).read("module", CameraReplica().origin).state.enabled)
    }

    @Test fun storedImplicitOffUsesTheDefaultWithoutAdvancingRevisionAndExplicitOffSurvivesRestart() {
        val origin = CameraReplica().origin
        val legacyState = CameraConfiguration(epoch = origin, revision = 7)
        val key = "configuration-v4.authority"
        val memory = Memory(mutableMapOf(key to configurationJson.encodeToString(legacyState)))
        val enabled = CameraAuthority(memory).read("module", origin).state
        assertTrue(enabled.viewEnabled())
        assertEquals(7L, enabled.revision)
        assertEquals(enabled, CameraAuthority(memory).read("module", origin).state)
        val preserved = legacyState.copy(stamps = mapOf(ENABLED_SCOPE to ConfigStamp(origin, origin)))
        val explicit = Memory(mutableMapOf(key to configurationJson.encodeToString(preserved)))
        assertEquals(preserved, CameraAuthority(explicit).read("module", origin).state)
        assertFalse(CameraAuthority(explicit).read("module", origin).state.viewEnabled())
        val oldSelection = Memory(mutableMapOf(key to configurationJson.encodeToString(legacyState), "enabled" to false))
        assertFalse(CameraAuthority(oldSelection).read("module", origin).state.viewEnabled())
    }

    @Test fun authorizationRejectsStoppedAndSupersededLifecycleCallbacks() {
        val lifecycle = CameraAuthorizationLifecycle()
        val first = lifecycle.start()
        lifecycle.stop()
        assertFalse(lifecycle.offer(first, "first"))
        val second = lifecycle.start()
        assertFalse(lifecycle.offer(first, "first"))
        assertFalse(lifecycle.offer(second, null))
        assertTrue(lifecycle.offer(second, "first"))
        assertFalse(lifecycle.offer(second, "first"))
        assertTrue(lifecycle.offer(second, "new install"))
    }

    @Test fun panelReservesEditorAndRailSpaceAtAllThreeSizes() {
        val min = CameraPanelSizing.widthDp(.72f)
        val normal = CameraPanelSizing.widthDp(.88f)
        val max = CameraPanelSizing.widthDp(1.34f)
        assertEquals(304, min)
        assertEquals(268, CameraPanelSizing.heightDp(.72f))
        assertEquals(300, CameraPanelSizing.heightDp(.88f))
        assertEquals(326, CameraPanelSizing.heightDp(1.34f))
        assertTrue(normal > min && max > normal)
        val inset = CameraPanelSizing.RAIL_WIDTH_DP + CameraPanelSizing.SHELL_INSET_DP
        assertEquals(259, min - inset)
        assertEquals(289, normal - inset)
        assertEquals(464, max - inset)
    }

    @Test fun resetAndInheritRejectAConcurrentSlotChangeAndRetainDraft() {
        checkConflict { it.reset(null) }
        checkConflict(CameraObservedEdit::inherit)
    }

    @Test fun builtinAndNamedFullPresetsRejectAConcurrentSlotChange() {
        checkConflict { it.preset(CameraPreset.COMPETITION, null) }
        val stored = defaults(mode).apply { this[CameraField.Y.ordinal] = .5f }
        checkConflict { it.load(SavedCamera(ALL_FIELDS, stored)) }
    }

    @Test fun numericChangeRejectsAnOverwrittenFieldButMergesAnIndependentField() {
        checkConflict { checkNotNull(it.numeric(CameraField.Y, 3f)) }
        val scenario = Scenario()
        val view = scenario.observe()
        scenario.module(CameraField.X, 2f)
        val (reply, _) = scenario.confirm(view, checkNotNull(view.numeric(CameraField.Y, 3f)))
        assertEquals(ConfigResult.APPLIED, reply.receipt.code)
        assertEquals(2f, reply.snapshot.state.effective(mode)[CameraField.X.ordinal])
        assertEquals(3f, reply.snapshot.state.effective(mode)[CameraField.Y.ordinal], .0001f)
    }

    @Test fun cancelIsIdleReopenObservesNewStateAndConfirmationOnlyRunsOnce() {
        val scenario = Scenario()
        var sent = 0
        val first = scenario.observe()
        val abandoned = oneCameraConfirmation { sent++ }
        scenario.module(CameraField.Y, 2f)
        assertEquals(0, sent)
        assertNull(first.numeric(CameraField.Y, 1f))
        val next = scenario.observe()
        assertNull(next.numeric(CameraField.Y, 2f))
        val accepted = oneCameraConfirmation {
            sent++
            assertEquals(ConfigResult.APPLIED, scenario.confirm(next, next.reset(null)).first.receipt.code)
        }
        accepted()
        accepted()
        assertEquals(1, sent)
        assertNotSame(abandoned, accepted)
    }

    private fun checkConflict(change: (CameraObservedEdit) -> ConfigChange.Profile) {
        val scenario = Scenario()
        val opened = scenario.observe()
        scenario.module(CameraField.Y, 2f)
        val (reply, payload) = scenario.confirm(opened, change(opened))
        assertEquals(ConfigResult.CONFLICT, reply.receipt.code)
        assertEquals(2f, reply.snapshot.state.effective(mode)[CameraField.Y.ordinal])
        assertEquals(payload, scenario.client.read().conflicts.single().payload)
    }

    private inner class Scenario {
        val authority = CameraAuthority(Memory())
        val client = CameraClient(Memory())
        val moduleReplica = CameraReplica()
        private val gameOrigin = client.read().origin
        private var sequence = 0L

        init { module(CameraField.Y, 1f, whole = true) }

        fun module(field: CameraField, value: Float, whole: Boolean = false) {
            val base = authority.read("module", moduleReplica.origin)
            val values = base.state.effective(mode).also { it[field.ordinal] = value }
            val mask = if (whole) ALL_FIELDS else 1 shl field.ordinal
            val action = ConfigAction(listOf(ConfigChange.Profile(mode, mask, values.toList())), scope)
            val payload = configurationJson.encodeToString(moduleReplica.command(base, action, ++sequence))
            assertEquals(ConfigResult.APPLIED, authority.submit("module", payload)?.receipt?.code)
        }

        fun observe(): CameraObservedEdit {
            val shown = checkNotNull(client.updateMirror(authority.read("game", gameOrigin)).mirror)
            return CameraObservedEdit(shown, mode, null, shown.state.effective(mode).toList())
        }

        fun confirm(observation: CameraObservedEdit, change: ConfigChange.Profile): Pair<ConfigReply, String> {
            val latest = client.updateMirror(authority.read("game", gameOrigin))
            val action = ConfigAction(listOf(change), scope)
            val payload = configurationJson.encodeToString(latest.command(checkNotNull(observation.snapshot), action))
            checkNotNull(client.enqueue(payload))
            val reply = checkNotNull(authority.submit("game", payload))
            assertEquals(reply.receipt, authority.submit("game", payload)?.receipt)
            checkNotNull(client.acknowledge(payload, reply))
            return reply to payload
        }
    }

    private class Memory(private val data: MutableMap<String, Any> = mutableMapOf()) : CameraData {
        override fun <T> read(block: (Map<String, Any>) -> T): T = block(data)
        override fun <T> write(block: (MutableMap<String, Any>) -> T): T = block(data)
    }
}
