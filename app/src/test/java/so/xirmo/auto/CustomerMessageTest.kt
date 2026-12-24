package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerMessageTest {
    private fun txn(payer: String, phone: String) =
        Txn(1, "test", phone, 1.0, null, Status.DONE, "", "", 1, 1, payer)

    @Test
    fun offersBothNumbersWithoutChoosingOne() {
        assertEquals(
            listOf("Payment number" to "611111111", "Bundle number" to "622222222"),
            CustomerMessage.recipients(txn("611111111", "622222222"))
        )
    }

    @Test
    fun combinesMatchingNumbersAndExcludesInvalidOnes() {
        assertEquals(
            listOf("Payment / bundle number" to "611111111"),
            CustomerMessage.recipients(txn("+252611111111", "0611111111"))
        )
        assertEquals(emptyList<Pair<String, String>>(), CustomerMessage.recipients(txn("", "123")))
    }

    @Test
    fun messageDescribesRecordedStatusWithoutClaimingDelivery() {
        val message = CustomerMessage.body("Example", "611111111")
        assertTrue(message.contains("Example"))
        assertTrue(message.contains("611111111"))
        assertTrue(message.contains("marked sent"))
        assertFalse(message.contains("delivered", ignoreCase = true))
    }
}
