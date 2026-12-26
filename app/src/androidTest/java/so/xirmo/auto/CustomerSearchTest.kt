package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CustomerSearchTest {
    private fun views(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    @Test fun typingAndPeriodicRefreshKeepTheSameSearchFieldUntilExpiry() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val prefs = Prefs(context)
        prefs.logout()
        prefs.deviceKey = ""
        prefs.token = "customer-search-test"
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.setupDone = true
        prefs.deviceRole = "receive"
        prefs.autoEnabled = false
        prefs.autoUpdate = false
        prefs.waitClearHours = 0
        prefs.lastUpdateCheck = System.currentTimeMillis()
        prefs.sessionEnds = 0
        prefs.removedMsg = ""
        prefs.appLock = false
        context.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).commit()
        val now = System.currentTimeMillis()
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), boot).toString()
        prefs.saveLicenseSnapshot(now + 86_400_000, false, "", "", "", 72, 0, clock, "T110",
            now + 86_400_000, true, prefs.authBinding())
        prefs.lastContact = now
        val db = Db.get(context)
        val phone = "700123987"
        check(db.customerFor(phone) == null)
        val customerId = UUID.randomUUID().toString()
        db.saveCustomerGroup(null, listOf(Customer(phone, phone, "Search Test Customer", custId = customerId)))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var field: EditText
                scenario.onActivity { activity ->
                    activity.selectTab(R.id.nav_customers)
                    field = views(activity.window.decorView).filterIsInstance<EditText>().single()
                    assertTrue(field.requestFocus())
                    phone.forEach { field.text.insert(field.selectionStart, it.toString()) }
                    assertEquals(phone, field.text.toString())
                    assertEquals(phone.length, field.selectionStart)
                    assertEquals(InputType.TYPE_CLASS_TEXT, field.inputType and InputType.TYPE_MASK_CLASS)
                }
                Thread.sleep(400)
                scenario.onActivity { activity ->
                    assertSame(field, views(activity.window.decorView).filterIsInstance<EditText>().single())
                    assertTrue(views(activity.window.decorView).filterIsInstance<TextView>()
                        .any { it.text.toString() == "Search Test Customer" })
                    activity.refresh()
                    assertSame(field, views(activity.window.decorView).filterIsInstance<EditText>().single())
                    assertTrue(field.hasFocus())
                    field.text.replace(0, field.length(), "Search")
                    assertEquals(6, field.selectionStart)
                }
                Thread.sleep(400)
                scenario.onActivity { activity ->
                    assertSame(field, views(activity.window.decorView).filterIsInstance<EditText>().single())
                    assertEquals("Search", field.text.toString())
                    assertTrue(views(activity.window.decorView).filterIsInstance<TextView>()
                        .any { it.text.toString() == "Search Test Customer" })
                    prefs.saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T110", 1, true, prefs.authBinding())
                    activity.refresh()
                    assertFalse(field.isAttachedToWindow)
                }
            }
        } finally {
            db.deleteCustomerGroup(customerId)
            prefs.logout()
            prefs.deviceKey = ""
        }
    }
}
