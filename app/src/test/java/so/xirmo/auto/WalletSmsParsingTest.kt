package so.xirmo.auto

import org.junit.Assert.*
import org.junit.Test

class WalletSmsParsingTest {
    private fun parse(body: String) = SmsParser.parseBody(
        body, "amount=([0-9.]+)", "payer=([0-9]+)", "txid=([A-Za-z0-9]+)"
    ).first!!

    @Test
    fun distinguishesOperatorTransactionIdFromPhoneFallback() {
        val officialId = parse("amount=1.00 payer=615333444 txid=EVC123")
        val missingId = parse("amount=1.00 payer=615333444")
        assertEquals("EVC123", officialId.operatorTxid)
        assertEquals(officialId.operatorTxid, officialId.txid)
        assertNull(missingId.operatorTxid)
        assertTrue(missingId.txid.startsWith("H"))
    }

    @Test
    fun preservesLegacyBlankMatchButDoesNotTrustItForWallet() {
        val parsed = SmsParser.parseBody("amount=1 payer=615333444 txid=",
            "amount=([0-9.]+)", "payer=([0-9]+)", "txid=([A-Za-z0-9]*)").first!!
        assertEquals("", parsed.txid)
        assertNull(parsed.operatorTxid)
    }

    @Test
    fun trimsOperatorIdWithoutChangingLegacyTransactionId() {
        val parsed = SmsParser.parseBody("amount=1 payer=615333444 txid= EVC123 ",
            "amount=([0-9.]+)", "payer=([0-9]+)", "txid=(.*)").first!!
        assertEquals(" EVC123 ", parsed.txid)
        assertEquals("EVC123", parsed.operatorTxid)
    }
}
