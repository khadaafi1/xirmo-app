package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RentWhatsappTest {
    @Test fun rentSupportUsesCompanyNumberAndRequestedDraft() {
        val uri = whatsappRentUri()
        assertEquals("https", uri.scheme)
        assertEquals("wa.me", uri.host)
        // the support number itself is not written in tests: country code, 9 digits, last 3
        assertTrue(uri.path!!.matches(Regex("/252\\d{6}594")))
        assertEquals("Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?", uri.getQueryParameter("text"))
    }
}
