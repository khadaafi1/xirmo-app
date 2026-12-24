package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class PortalCompatibilityTest {
    @Test
    fun repeatedPortalRowsProduceOneOrderedEntryPerPayer() {
        val payers = listOf("615333444", "905111222", "617111222")
        val rows = payers.map { payer ->
            Customer(payer, "617111222", "Axmed", 1, "617d3a68", "active", listOf(1, 2))
        }
        val result = distinctCustomerRows((rows + rows + rows).asSequence())
        assertEquals(payers, result.map { it.payPhone })
        val bundle = Xirmo(1, "Main", 5.0, "", "", true)
        result.forEach { assertEquals(bundle to 1, Incoming.customerBundle(it) { id -> if (id == 1L) bundle else null }) }
    }

    @Test
    fun conflictingPayerRecordsDoNotReplaceEachOther() {
        val first = Customer("615333444", "617111222", "Axmed", custId = "one")
        val second = first.copy(custId = "two")
        assertThrows(IllegalArgumentException::class.java) {
            distinctCustomerRows(sequenceOf(first, second))
        }
    }

    @Test
    fun sensitiveRequestsNeverFallBackAfterNetworkFailure() {
        for (action in listOf("login", "sync", "rentPaid")) {
            val calls = mutableListOf<String>()
            val error = IOException("primary unavailable")
            val caught = assertThrows(IOException::class.java) {
                Api.withFallback(Config.PORTAL_URL, action) { url ->
                    calls += url
                    throw error
                }
            }
            assertSame(error, caught)
            assertEquals(listOf(Config.PORTAL_URL), calls)
        }
    }

    @Test
    fun otherRequestsRetainExistingFallback() {
        val calls = mutableListOf<String>()
        val response = Api.withFallback(Config.PORTAL_URL, "other") { url ->
            calls += url
            if (url == Config.PORTAL_URL) throw IOException("primary unavailable")
            "ok"
        }
        assertEquals("ok", response)
        assertEquals(listOf(Config.PORTAL_URL, Config.LEGACY_URL), calls)
    }
}
