package so.xirmo.auto

import org.junit.Assert.*
import org.junit.Test

class LicenseClockTest {
    @Test
    fun serverTimeAdvancesThroughOfflineExpiryWithoutWallClock() {
        val clock = requireNotNull(LicenseClock.fromResponse(10_000, 1_000, 1_200, 3))
        assertEquals(10_200L, clock.now(1_200, 3))
        assertEquals(10_999L, clock.now(1_999, 3))
        assertEquals(11_000L, clock.now(2_000, 3))
        assertEquals(License.State.OK, License.evaluate(false, 11_000, 24, clock, 1_999, 3))
        assertEquals(License.State.EXPIRED, License.evaluate(false, 11_000, 24, clock, 2_000, 3))
        assertEquals(License.State.EXPIRED, License.evaluate(false, 11_000, 24, clock, 9_000, 3))
        assertEquals(clock, LicenseClock.parse(clock.toString()))
    }

    @Test
    fun rebootMissingClockAndOverflowFailClosed() {
        val clock = LicenseClock(10_000, 1_200, 3)
        assertNull(clock.now(2_000, 4))
        assertEquals(License.State.OFFLINE, License.evaluate(false, 50_000, 24, clock, 2_000, 4))
        assertNull(clock.now(1_000, 3))
        assertNull(LicenseClock.parse(""))
        assertNull(LicenseClock.fromResponse(Long.MAX_VALUE, 0, 1, 3))
        assertNull(LicenseClock(Long.MAX_VALUE, 0, 3).now(1, 3))
    }

    @Test
    fun offlineGraceCannotExtendTheLicenseAndCanEndEarlier() {
        val clock = LicenseClock(10_000, 1_000, 3)
        val oneHour = 3_600_000L

        assertEquals(License.State.OK, License.evaluate(false, 10_000 + 2 * oneHour, 1, clock, 1_000 + oneHour - 1, 3))
        assertEquals(License.State.OFFLINE, License.evaluate(false, 10_000 + 2 * oneHour, 1, clock, 1_000 + oneHour, 3))
        assertEquals(License.State.EXPIRED, License.evaluate(false, 10_000 + 2 * oneHour, 24, clock, 1_000 + 2 * oneHour, 3))
        assertEquals(License.State.EXPIRED, License.evaluate(true, 10_000 + 2 * oneHour, 24, clock, 1_001, 3))
    }

    @Test
    fun invalidSyncTimingCannotCreateATrustedClock() {
        assertNull(LicenseClock.fromResponse(10_000, 2_000, 1_999, 3))
        assertNull(LicenseClock.fromResponse(10_000, 1_000, 1_200, -1))
        assertEquals(License.State.OFFLINE, License.evaluate(false, 50_000, 24, null, 2_000, 3))
    }
}
