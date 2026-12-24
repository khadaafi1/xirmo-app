package so.xirmo.auto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryConfirmationTest {
    private val transfer = "-MYCASH- USD 1.00 ayaad uwareejisay TEST (+252710000111) Tariikhda: 24 Dec 2026 Haraagaagu waa USD9.50."
    private val airtime = "123456789 confirmed. You sell \$+0.25 of airtime to 710000111 on 24-12-2026 New balance is \$+46.64."

    @Test
    fun recognizesOnlyTheConfiguredDeliveryAndMatchingRecipientAndAmount() {
        assertTrue(DeliveryConfirmation.matches(DeliveryType.TRANSFER, transfer, "710000111", 1.0))
        assertTrue(DeliveryConfirmation.matches(DeliveryType.TRANSFER,
            "-MYCASH- USD 1 ayaad u dirtay TEST (710000111) Tar: 2026/12/24", "710000111", 1.0))
        assertTrue(DeliveryConfirmation.matches(DeliveryType.TRANSFER,
            "-MYCASH- USD 1 ayaad u dirtay TEST\nNAME (710000111)\nTar: 2026/12/24", "710000111", 1.0))
        assertTrue(DeliveryConfirmation.matches(DeliveryType.AIRTIME, airtime, "710000111", 0.25))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.DATA, airtime, "710000111", 0.25))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.AIRTIME, transfer, "710000111", 1.0))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER, transfer, "710000112", 1.0))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER, transfer, "710000111", 9.5))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.AIRTIME, airtime, "710000111", 46.64))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER,
            transfer.replace("+252710000111", "+2527100001119"), "710000111", 1.0))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER,
            transfer.replace("Tariikhda:", "unrelated text"), "710000111", 1.0))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.REVIEW, transfer, "710000111", 1.0))
    }

    @Test
    fun rejectsBalanceStatementsAndNegativeReplies() {
        assertFalse(DeliveryConfirmation.matches(DeliveryType.AIRTIME, "Available balance: \$+0.25", "710000111", 0.25))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER, "Not sent. $transfer", "710000111", 1.0))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER, "$transfer lama wareejin", "710000111", 1.0))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.AIRTIME, "Failed. $airtime", "710000111", 0.25))
        assertFalse(DeliveryConfirmation.matches(DeliveryType.TRANSFER, transfer, "", 1.0))
    }
}
