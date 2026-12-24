package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RentReminderTest {
    @Test
    fun usesTrustedTimeForUpcomingAndExpiredReminders() {
        val day = 86_400_000L
        val expires = 10 * day
        assertNull(RentPay.reminderLevel(false, expires, 3 * day - 1))
        assertEquals(7, RentPay.reminderLevel(false, expires, 3 * day))
        assertEquals(3, RentPay.reminderLevel(false, expires, 7 * day))
        assertEquals(1, RentPay.reminderLevel(false, expires, 9 * day))
        assertNull(RentPay.reminderLevel(false, expires, expires))
        assertEquals(0, RentPay.reminderLevel(true, expires, expires))
    }

    @Test
    fun missingTrustedTimeDoesNotProduceAFictitiousUpcomingReminder() {
        assertNull(RentPay.reminderLevel(false, 1000, null))
        assertNull(RentPay.reminderLevel(false, 0, 100))
        assertEquals(0, RentPay.reminderLevel(true, 0, null))
    }
}
