package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Test

class RentWhatsappTest {
    @Test fun rentSupportUsesCompanyNumberAndRequestedDraft() {
        val uri = whatsappRentUri()
        assertEquals("https", uri.scheme)
        assertEquals("wa.me", uri.host)
        assertEquals("/252710000594", uri.path)
        assertEquals("Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?", uri.getQueryParameter("text"))
    }
}
