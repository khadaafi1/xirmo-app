package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class RenewalReminderTest {
    @Test
    fun sendsOnlyOnDayBeforeExpiryAfterFivePm() {
        assertNull(RenewalReminder.targetExpiry(LocalDateTime.of(2026, 12, 31, 16, 59)))
        assertEquals("2027-01-01", RenewalReminder.targetExpiry(LocalDateTime.of(2026, 12, 31, 17, 0)))
        assertEquals("2027-01-01", RenewalReminder.targetExpiry(LocalDateTime.of(2026, 12, 31, 23, 59)))
        assertNull(RenewalReminder.targetExpiry(LocalDateTime.of(2027, 1, 1, 0, 0)))
    }
}
