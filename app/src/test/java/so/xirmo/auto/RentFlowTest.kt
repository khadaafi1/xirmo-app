package so.xirmo.auto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RentFlowTest {
    private val route = RentPay.Route("mycash", "MyCash", "Amtel", "710000111", "Owner",
        "*888*{to}*{amount}#", "{pin}|1")

    @Test
    fun routesRequireAConfiguredCodeDestinationAndSafePinPlaceholder() {
        assertTrue(RentPay.validRoute(route))
        assertTrue(RentPay.validRoute(route.copy(ussd = "*888*{to}*{amount}*{pin}#")))
        assertFalse(RentPay.validRoute(route.copy(ussd = "")))
        assertFalse(RentPay.validRoute(route.copy(to = "")))
        assertFalse(RentPay.validRoute(route.copy(id = "")))
        assertFalse(RentPay.validRoute(route.copy(ussd = "*888*{unknown}#")))
        assertFalse(RentPay.validRoute(route.copy(replies = "1|*{pin}#")))
    }

    @Test
    fun claimContainsNoOperatorTextOrPin() {
        val fields = RentPay.claimFields("token", "device-key", "device", "mycash", 1.0)
        assertEquals(setOf("action", "token", "deviceKey", "device", "route", "amount", "ref", "from", "reply"), fields.keys)
        assertEquals("", fields["reply"])
        assertEquals("", fields["ref"])
        assertEquals("", fields["from"])
    }

    @Test
    fun rentJobDoesNotLogStepsAndRequiresAMatchingMyCashReply() {
        val job = QueueManager.Job(-2, ArrayDeque(), emptyList(), "9876", "rent",
            deliveryPhone = "710000111", deliveryAmount = 1.0)
        job.step("PIN 9876", "9876")
        assertTrue(job.log.isEmpty())
        assertTrue(job.isSuccessReply("-MYCASH- USD 1.00 ayaad uwareejisay TEST (710000111) Tariikhda: today"))
        assertFalse(job.isSuccessReply("Success"))
        assertFalse(job.isSuccessReply("-MYCASH- USD 1.00 ayaad uwareejisay TEST (710000112) Tariikhda: today"))
    }
}
