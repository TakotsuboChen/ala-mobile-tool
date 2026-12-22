// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraNumericDraftTest {
    @Test fun everyWholeMillimeterRoundTripsThroughTheExistingInternalGrid() {
        for (field in listOf(CameraField.X, CameraField.Y, CameraField.Z)) {
            for (millimeters in -5000..5000) {
                val internal = millimeters / 1000f
                val text = cameraNumericNumber(field, field.normalize(internal))
                assertEquals(millimeters.toString(), text)
                val entered = parseCameraNumeric(field, text, "-5000", "5000")
                assertEquals(internal, checkNotNull(entered), 0f)
            }
            assertNull(parseCameraNumeric(field, "12.5", "-5000", "5000"))
            assertNull(parseCameraNumeric(field, "5001", "-5000", "5000"))
            assertEquals("-40 mm", cameraNumericText(field, -.04f))
        }
    }

    @Test fun editingAndClearingAreLocalUntilACompleteCandidateExists() {
        val draft = CameraNumericDraft(CameraField.PITCH, -2.1f)
        draft.append('1')
        draft.append('.')
        draft.append('.')
        draft.append('2')
        draft.sign()
        assertEquals("-1.2", draft.text)
        assertEquals(-1.2f, checkNotNull(draft.read(-45f,45f)), 0f)
        draft.erase()
        assertEquals("-1.", draft.text)
        draft.clear()
        draft.sign()
        assertNull(draft.read(-45f,45f))
        assertEquals(-1.2f, parseCameraNumeric(CameraField.PITCH, "−1，2", "-45", "45"))
        for (invalid in listOf("1e0", "NaN", "Infinity", "0.15", "-45.1", "", ".")) {
            assertNull(invalid, parseCameraNumeric(CameraField.PITCH, invalid, "-45", "45"))
        }
    }

    @Test fun changingAxisPreservesTheVerticalCandidateAndValidatesNewInput() {
        val draft = CameraNumericDraft(CameraField.FOV, 51.5f, 16.0 / 9.0)
        repeat(8) {
            assertTrue(draft.toggleAxis(10f,150f))
            assertEquals(51.5f, checkNotNull(draft.read(10f,150f)), 0f)
        }
        assertFalse(draft.horizontal)
        assertTrue(draft.toggleAxis(10f,150f))
        draft.clear()
        "100.0".forEach(draft::append)
        assertEquals(CameraField.FOV.normalize(convertFov(100f,9.0/16.0)),
            checkNotNull(draft.read(10f,150f)), 0f)
    }

    @Test fun sentinelAndLiveSpeedBoundsHaveSeparateSemantics() {
        val near = CameraNumericDraft(CameraField.NEAR, null)
        near.append('0')
        assertNull(near.read(.02f,1f))
        assertEquals("跟随游戏", cameraNumericText(CameraField.NEAR, 0f))
        near.clear()
        "0.02".forEach(near::append)
        assertEquals(.02f, checkNotNull(near.read(.02f,1f)), 0f)
        val speed = CameraNumericDraft(CameraField.FOV_END, 130f)
        assertEquals(130f, checkNotNull(speed.read(125f,380f)), 0f)
        assertNull(speed.read(135f,380f))
    }
}
