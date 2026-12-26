// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraExperimentalDefaultsTest {
    private val experimental = CameraField.ENABLED.ordinal
    private val fov = CameraField.FOV.ordinal

    @Test fun freshAndResetSlotsKeepStaticSettingsAndExplicitOnIsInherited() {
        for (profile in 0 until PROFILE_COUNT) {
            val template = focusPreset(viewOf(profile)) ?: CameraPreset.BALANCED
            val explicit = cameraPreset(profile, template)
            val fresh = defaults(profile)
            assertEquals(0f, fresh[experimental])
            for (index in fresh.indices) {
                if (index != experimental) assertEquals(explicit[index], fresh[index])
            }
            if (viewOf(profile) != OTHER) assertEquals(1f, explicit[experimental])
        }
        val system = CameraConfigurationTest.TestSystem()
        val child = profileOf(2, COCKPIT)
        val preset = cameraPreset(COCKPIT, CameraPreset.REAL_COCKPIT)
        val install = ConfigChange.Profile(COCKPIT, ALL_FIELDS, preset.toList())
        system.module(ConfigAction(listOf(install), profileScope(COCKPIT)))
        system.pull()
        assertEquals(1f, system.projected().state.effective(child)[experimental])
        val reset = ConfigChange.Profile(child, ALL_FIELDS, defaults(child).toList())
        val command = system.enqueue(ConfigAction(listOf(reset), profileScope(child)))
        val result = system.deliver(command)
        assertEquals(ConfigResult.APPLIED, result.receipt.code)
        assertEquals(0f, result.snapshot.state.effective(child)[experimental])
        assertEquals(1f, result.snapshot.state.effective(COCKPIT)[experimental])
    }

    @Test fun oldDefaultSeedConflictsAndFreshExplicitNumericEditKeepsExperimentalOff() {
        val system = CameraConfigurationTest.TestSystem()
        val child = profileOf(2, COCKPIT)
        val values = defaults(child).also { it[fov] = 70f }
        val patch = ConfigAction(listOf(ConfigChange.Profile(child, 1 shl fov, values.toList())), profileScope(child))
        val valid = system.replica().command(system.projected(), patch)
        val branch = checkNotNull(valid.dependencies).single() as ConfigDependency.Branch
        val oldDefault = cameraPreset(child, CameraPreset.REAL_COCKPIT)
        val oldSeed = branch.seed.copy(vector = packedCameraValues(ALL_FIELDS, oldDefault::get))
        val oldCommand = valid.copy(dependencies = listOf(branch.copy(seed = oldSeed)))
        val stalePayload = configurationJson.encodeToString(oldCommand)
        checkNotNull(system.client.enqueue(stalePayload))
        val rejected = system.deliver(stalePayload)
        assertEquals(ConfigResult.CONFLICT, rejected.receipt.code)
        assertNull(rejected.snapshot.state.slots[child].values)
        system.restart()
        assertEquals(rejected.receipt, system.deliver(stalePayload).receipt)
        system.ack(stalePayload, rejected)
        val fresh = system.enqueue(patch)
        val accepted = system.deliver(fresh)
        assertEquals(ConfigResult.APPLIED, accepted.receipt.code)
        assertEquals(0f, accepted.snapshot.state.effective(child)[experimental])
        assertEquals(70f, accepted.snapshot.state.effective(child)[fov])
    }
}
