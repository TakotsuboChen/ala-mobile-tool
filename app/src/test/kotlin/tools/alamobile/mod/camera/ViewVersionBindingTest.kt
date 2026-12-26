package tools.alamobile.mod.camera

import org.junit.Assert.assertNull
import org.junit.Test
import tools.alamobile.mod.offsets.OffsetTable

internal class ViewVersionBindingTest {
    @Test fun unverifiedBindingDoesNotSupplyViewHookAddresses() {
        assertNull(OffsetTable.verifiedViewBinding())
    }
}
