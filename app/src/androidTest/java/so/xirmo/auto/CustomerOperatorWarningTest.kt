package so.xirmo.auto

import org.junit.Assert.*
import org.junit.Test

class CustomerOperatorWarningTest {
    @Test fun warnsOnlyForMismatchWithOneActiveOperator() {
        assertTrue(customerOperatorWarning(listOf("Amtel", "amtel"), "Hormuud")!!.contains("Hormuud"))
        assertNull(customerOperatorWarning(listOf("Amtel"), "AMTEL"))
        assertNull(customerOperatorWarning(listOf("Amtel", "Hormuud"), "Somtel"))
        assertNull(customerOperatorWarning(listOf("Amtel"), null))
        assertNull(customerOperatorWarning(emptyList(), "Somtel"))
    }
}
