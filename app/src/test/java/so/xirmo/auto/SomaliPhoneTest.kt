package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SomaliPhoneTest {
    @Test
    fun normalizesLocalAndInternationalSomaliFormats() {
        assertEquals("618014498", SomaliPhone.normalize("618 014 498"))
        assertEquals("618014498", SomaliPhone.normalize("061 801 4498"))
        assertEquals("618014498", SomaliPhone.normalize("+252 61 801 4498"))
        assertEquals("618014498", SomaliPhone.normalize("00252 061 801 4498"))
    }

    @Test
    fun requiresExactlyNineNationalDigits() {
        assertTrue(SomaliPhone.isValid("618014498"))
        assertFalse(SomaliPhone.isValid("6180144"))
        assertFalse(SomaliPhone.isValid("61801449"))
        assertFalse(SomaliPhone.isValid("1618014498"))
    }

    @Test
    fun parsesFormattedOrMultiplePayeeNumbersWithoutTruncating() {
        assertEquals(listOf("618014498"), SomaliPhone.parseList("+252 61 801 4498"))
        assertEquals(listOf("618014498", "688014498"), SomaliPhone.parseList("618014498, 688014498"))
        assertNull(SomaliPhone.parseList("618014498, 12345678"))
    }
}
