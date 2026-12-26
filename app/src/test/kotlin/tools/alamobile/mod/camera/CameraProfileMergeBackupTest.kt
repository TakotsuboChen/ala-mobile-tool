// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.junit.Assert.*
import org.junit.Test

internal class CameraProfileMergeBackupTest {
    @Test fun v4DistinguishesPatchInheritAndExplicitPresetRemoval() {
        val text = """
            {
              "format": "ala-mobile-view", "version": 4,
              "profiles": [
                {"car":"2022","view":1,"custom":true,"fields":{"X":1.25}},
                {"car":"2026","view":4,"custom":false}
              ],
              "removePresets":["remove-me"]
            }
        """.trimIndent()
        val backup = CameraProfileFile.decode(text.byteInputStream())
        val first = profileOf(1, T_CAM)
        val second = profileOf(2, T_CAM_ALT)
        val patch = backup.profilePatches.getValue(first)
        assertEquals(1 shl CameraField.X.ordinal, patch.mask)
        assertEquals(1.25f, patch.values[CameraField.X.ordinal], .0001f)
        assertFalse(backup.profiles.getValue(second).custom)
        assertNull(backup.presets)
        assertEquals(setOf("remove-me"), backup.removedPresets)
        val roundTrip = CameraProfileFile.decode(CameraProfileFile.encode(backup).byteInputStream())
        assertEquals(backup.profiles.keys, roundTrip.profiles.keys)
        assertEquals(backup.profilePatches.keys, roundTrip.profilePatches.keys)
        assertEquals(backup.removedPresets, roundTrip.removedPresets)
    }

    @Test fun v3BackupKeepsAbsentPresetSectionAbsent() {
        val backup = CameraBackup(mapOf(0 to CameraProfile(true, defaults(0))))
        val roundTrip = CameraProfileFile.decode(CameraProfileFile.encode(backup).byteInputStream())
        assertNull(roundTrip.presets)
        assertTrue(roundTrip.profilePatches.isEmpty())
        assertTrue(roundTrip.removedPresets.isEmpty())
    }
}
