package so.xirmo.auto

import org.junit.Assert.*
import org.junit.Test

class WalletProtocolTest {
    @Test
    fun walletDialDeadlineExpiresBeforeTenMinutesEvenIfClockRegresses() {
        assertEquals(540_000L, WalletProtocol.dialRemainingMs(1_000L, 1_000L))
        assertEquals(1L, WalletProtocol.dialRemainingMs(1_000L, 540_999L))
        assertEquals(0L, WalletProtocol.dialRemainingMs(1_000L, 541_000L))
        assertEquals(0L, WalletProtocol.dialRemainingMs(1_000L, 600_999L))
        assertEquals(0L, WalletProtocol.dialRemainingMs(1_000L, 999L))
    }

    @Test
    fun timeWindowUsesConservativeRoundTripAndRejectsReboot() {
        val window = WalletProtocol.timeWindow(1_000_000, 1_000_100, 1_002_000, 100, 300, 7)!!
        assertFalse(window.canStart(7, 399))
        assertTrue(window.canStart(7, 400))
        assertTrue(window.canStart(7, 2099))
        assertFalse(window.canStart(7, 2100))
        assertFalse(window.canStart(8, 400))
        assertEquals(1_000_200L, WalletProtocol.serverTimeUpperBound(1_002_000, window, 7, 300))
        assertNull(WalletProtocol.serverTimeUpperBound(1_002_000, window, 8, 300))
    }

    @Test
    fun timeWindowRejectsInvalidOrOverflowingTimes() {
        assertNull(WalletProtocol.timeWindow(0, 1, 2, 0, 1, 1))
        assertNull(WalletProtocol.timeWindow(1, 2, 3, 10, 9, 1))
        assertNull(WalletProtocol.timeWindow(1, Long.MAX_VALUE - 1, Long.MAX_VALUE, 0, 100, 1))
    }

    @Test
    fun uncertainSendNeverBecomesRetryableFailure() {
        assertEquals(WalletProtocol.Result.UNKNOWN, WalletProtocol.resultAfterSend(false, false))
        assertEquals(WalletProtocol.Result.FAILED, WalletProtocol.resultAfterSend(false, true))
        assertEquals(WalletProtocol.Result.UNKNOWN, WalletProtocol.resultAfterSend(true, true))
        assertFalse(WalletProtocol.mayAttemptAgain(listOf(WalletProtocol.AttemptState.UNKNOWN)))
        assertFalse(WalletProtocol.mayAttemptAgain(listOf(WalletProtocol.AttemptState.SENDING)))
        assertTrue(WalletProtocol.mayAttemptAgain(listOf(WalletProtocol.AttemptState.FAILED)))
        assertTrue(WalletProtocol.mayAttemptAgain(listOf(WalletProtocol.AttemptState.BUSY)))
    }

    @Test
    fun manualRetryRequiresDistinctSupersededRenewal() {
        assertTrue(WalletProtocol.validRetry("customer:1", false, ""))
        assertTrue(WalletProtocol.validRetry("customer:1:r1", true, "customer:1"))
        assertFalse(WalletProtocol.validRetry("customer:1", true, "customer:1"))
        assertFalse(WalletProtocol.validRetry("customer:1:r1", true, ""))
        assertFalse(WalletProtocol.validRetry("customer:1:r1", false, "customer:1"))
    }

    @Test
    fun shopResolutionUpdatesHistoryWithoutHidingContradictorySend() {
        assertEquals(Status.DONE, WalletProtocol.resolutionStatus("sent", "UNKNOWN"))
        assertEquals(Status.REJECTED, WalletProtocol.resolutionStatus("not_sent", "UNKNOWN"))
        assertEquals(Status.UNKNOWN, WalletProtocol.resolutionStatus("not_sent", "DONE"))
        assertThrows(IllegalArgumentException::class.java) {
            WalletProtocol.resolutionStatus("invalid", "UNKNOWN")
        }
    }

    @Test
    fun bundleMustMatchTheUssdAmountNotTheWalletCharge() {
        val bundle = Xirmo(13, "Bundle", 1.0, "", "", true)
        assertTrue(WalletProtocol.bundleMatches(bundle, 13, 1.0))
        assertFalse(WalletProtocol.bundleMatches(bundle, 13, 0.9))
        assertFalse(WalletProtocol.bundleMatches(bundle, 14, 1.0))
        assertFalse(WalletProtocol.bundleMatches(bundle.copy(active = false), 13, 1.0))
        assertFalse(WalletProtocol.bundleMatches(bundle, 13, Double.NaN))
    }

    @Test
    fun depositIdentityIsScopedToCompanyAndPayer() {
        val first = WalletProtocol.localDepositId("A", "615333444", "EVC123")
        assertEquals(first, WalletProtocol.localDepositId("A", "615333444", "EVC123"))
        assertNotEquals(first, WalletProtocol.localDepositId("B", "615333444", "EVC123"))
        assertNotEquals(first, WalletProtocol.localDepositId("A", "615333445", "EVC123"))
    }
}
