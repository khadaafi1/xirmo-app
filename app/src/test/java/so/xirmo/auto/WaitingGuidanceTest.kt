package so.xirmo.auto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitingGuidanceTest {
    private fun waiting(note: String) = Txn(1, "tx", "618014498", 3.0, 1, Status.WAITING, note, "", 1, 1)

    @Test
    fun unconfirmedUssdIsTreatedAsAttemptedAndRequiresVerification() {
        val txn = waiting("Timeout\n\n— USSD steps —\nDialled")
        assertTrue(failedSend(txn))
        assertTrue(waitingNextStep(txn).contains("before sending again"))
    }

    @Test
    fun underpaymentNeedsPriceReviewRatherThanRetry() {
        val txn = waiting("Payment \$3 is below the customer bundle price \$5 — review before sending")
        assertFalse(failedSend(txn))
        assertTrue(waitingNextStep(txn).contains("price and payment"))
    }

    @Test
    fun unknownReasonsStillSuggestReview() {
        assertTrue(waitingNextStep(waiting("Needs attention")).contains("Review"))
    }
}
