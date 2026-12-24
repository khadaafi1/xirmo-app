package so.xirmo.auto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMoveTest {
    @Test
    fun warnsAboutUnsyncedAndOtherCompanyReports() {
        val text = PhoneMove.message(PhoneMoveCounts(2, 1, 0, 1, 1), true, true, false, "")
        assertTrue(text.contains("Not yet synced: 3"))
        assertTrue(text.contains("Some updates are not yet acknowledged by the portal. Sync before changing phone."))
        assertTrue(text.contains("review under the original company"))
        assertTrue(text.contains("queued or processing"))
        assertTrue(text.contains("keep sending after logout"))
    }

    @Test
    fun zeroUnsyncedDoesNotHideQueuedWork() {
        val text = PhoneMove.message(PhoneMoveCounts(0, 0, 0, 0, 1), false, false, false, "")
        assertTrue(text.contains("Not yet synced: 0"))
        assertFalse(text.contains("Some updates are not yet acknowledged"))
        assertTrue(text.contains("does not verify that all older records match the portal"))
        assertTrue(text.contains("queued or processing"))
    }
}
