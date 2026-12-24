package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomerBundleSelectionTest {
    private val first = Xirmo(1, "Main", 5.0, "", "", true)
    private val second = Xirmo(2, "Backup", 10.0, "", "", true)
    private fun customer(ids: List<Long>, status: String = "active") =
        Customer("618014498", "618014498", "Customer", status = status, bundleIds = ids)

    @Test
    fun selectsMainBundleInCustomerOrder() {
        val bundles = listOf(first, second).associateBy { it.id }
        assertEquals(first to 1, Incoming.customerBundle(customer(listOf(1)), bundles::get))
        assertEquals(second to 1, Incoming.customerBundle(customer(listOf(2, 1)), bundles::get))
    }

    @Test
    fun skipsUnavailableBundlesWithoutChangingTheirPosition() {
        val bundles = listOf(first.copy(active = false), second).associateBy { it.id }
        assertEquals(second to 3, Incoming.customerBundle(customer(listOf(99, 1, 2)), bundles::get))
        assertNull(Incoming.customerBundle(customer(listOf(99, 1)), bundles::get))
        assertNull(Incoming.customerBundle(customer(emptyList()), bundles::get))
    }

    @Test
    fun inactiveOrBlockedCustomersCannotSelectBundle() {
        for (status in listOf("inactive", "blocked", "unknown")) {
            assertNull(Incoming.customerBundle(customer(listOf(1), status)) { first })
        }
    }

    @Test
    fun detectsUnderpaymentUsingCustomerSpecificPrice() {
        val c = customer(listOf(1)).copy(prices = mapOf(1L to (4.0 to "discount")))
        assertEquals(true, Incoming.underpaid(3.99, c.priceOf(first)))
        assertEquals(false, Incoming.underpaid(4.0, c.priceOf(first)))
        assertEquals(false, Incoming.underpaid(5.0, c.priceOf(first)))
        assertEquals(false, Incoming.underpaid(3.9999, c.priceOf(first)))
    }
}
