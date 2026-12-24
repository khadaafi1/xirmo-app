package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RentWhatsappTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun requireIsolatedEmulator() {
        check(context.packageName.endsWith(".expirytest")) { "Tests require the isolated expiryTest application ID" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
    }

    @Test fun internationalContactOpensDraftWithTheRequestedGreeting() {
        val uri = requireNotNull(whatsappRentUri("+252 (61) 000-0000"))
        assertEquals("https", uri.scheme)
        assertEquals("wa.me", uri.host)
        assertEquals("/252610000000", uri.path)
        assertEquals("Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?", uri.getQueryParameter("text"))
    }

    @Test fun invalidOrLocalContactsCannotOpenAChat() {
        listOf("", "0610000000", "898", "+252610000000 / 898", "support").forEach {
            assertNull(whatsappRentUri(it))
        }
    }

    @Test fun contactMustComeFromTheCurrentVerifiedCompany() {
        val prefs = Prefs(context)
        val now = 1_800_000_000_000L
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val license = JSONObject().put("expires", now + 60_000).put("contact", "+252610000000")
        License.saveSync(prefs, license, now, true, "", "T110", SystemClock.elapsedRealtime(), boot)
        assertEquals("+252610000000", prefs.whatsappContact())

        License.saveSync(prefs, JSONObject().put("expires", now + 60_000), now, false, "",
            "T110", SystemClock.elapsedRealtime(), boot)
        assertEquals("+252610000000", prefs.whatsappContact())

        License.saveSync(prefs, JSONObject().put("expires", now + 60_000), now, true, "",
            "T111", SystemClock.elapsedRealtime(), boot)
        assertEquals("", prefs.whatsappContact())

        License.saveSync(prefs, JSONObject().put("expires", now + 60_000).put("contact", JSONObject.NULL),
            now, true, "", "T110", SystemClock.elapsedRealtime(), boot)
        assertEquals("", prefs.whatsappContact())
    }
}
