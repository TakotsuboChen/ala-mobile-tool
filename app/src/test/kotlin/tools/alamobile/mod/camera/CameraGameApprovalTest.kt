package tools.alamobile.mod.camera

import org.junit.Assert.*
import org.junit.Test

internal class CameraGameApprovalTest {
    private val signer = "a".repeat(64)
    private val original = GameInstallation(10042, 1000L, 2000L, listOf(signer))

    @Test fun persistentApprovalSurvivesSameSignerUpdateAndLegacyMigration() {
        val updated = original.copy(lastUpdated = 3000L)
        assertNotEquals(original.identity, updated.identity)
        assertTrue(updated.matchesApproval(original.identity))
        assertTrue(updated.matchesApproval(original.approvalIdentity))
        assertEquals(original.approvalIdentity, updated.approvalIdentity)
    }

    @Test fun approvalRejectsNewInstallUnknownSignerAndMalformedRecords() {
        assertFalse(original.copy(uid = 10043).matchesApproval(original.approvalIdentity))
        assertFalse(original.copy(firstInstalled = 1001L).matchesApproval(original.identity))
        assertFalse(original.copy(signers = listOf("b".repeat(64))).matchesApproval(original.approvalIdentity))
        assertFalse(original.copy(signers = listOf(signer, "b".repeat(64))).matchesApproval(original.identity))
        assertFalse(original.matchesApproval(null))
        assertFalse(original.matchesApproval("10042/1000/not-a-time/$signer"))
        assertFalse(original.matchesApproval("10042/1000/9999/$signer"))
    }
}
