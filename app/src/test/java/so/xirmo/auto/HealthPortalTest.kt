package so.xirmo.auto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthPortalTest {
    @Test
    fun recentSuccessDoesNotHideLaterSyncFailure() {
        val (detail, ok) = Health.portalStatus(1_000L, "Connection failed", 2_000L)
        assertFalse(ok)
        assertTrue(detail.contains("Connection failed"))
    }

    @Test
    fun noSuccessOrOldSuccessNeedsAttention() {
        assertFalse(Health.portalStatus(0L, "", 2_000L).second)
        assertFalse(Health.portalStatus(1_000L, "", 901_000L).second)
        assertTrue(Health.portalStatus(1_000L, "", 2_000L).second)
    }
}
