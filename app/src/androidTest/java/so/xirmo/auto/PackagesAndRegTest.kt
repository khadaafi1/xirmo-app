package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Made-up numbers only. The phone is "receive": a payment that would be sent becomes FORWARD and nothing is dialled. */
class PackagesAndRegTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val payer = "615000001"
    private val data = "711000001"
    private val thief = "711000002"
    private var small = 0L
    private var big = 0L

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        db = Db.get(context); prefs = Prefs(context)
        clean()
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.token = "packages-test"; prefs.userRole = "user"; prefs.deviceRole = "receive"
        prefs.autoEnabled = true; prefs.autoUpdate = false; prefs.waitClearHours = 0
        prefs.lastUpdateCheck = System.currentTimeMillis()
        prefs.sessionEnds = 0; prefs.removedMsg = ""; prefs.appLock = false; prefs.setupDone = true
        prefs.txidRegex = "(pkg-sms-\\d+)"
        context.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).commit()
        val now = System.currentTimeMillis()
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)).toString()
        prefs.saveLicenseSnapshot(now + 86_400_000, false, "", "", "", 72, 0, clock, "T110", now + 86_400_000, true, prefs.authBinding())
        prefs.lastContact = now
        small = bundle("Pkg Test Small", 0.5); big = bundle("Pkg Test Big", 1.0)
    }

    private fun bundle(name: String, price: Double): Long { db.saveBundle(Xirmo(0, name, price, "*#06#", "", true, "Amtel")); return db.bundles().first { it.name == name }.id }

    @After fun clean() {
        db.writableDatabase.delete("txns", "txid LIKE 'pkg-sms-%'", null)
        db.writableDatabase.delete("bundles", "name LIKE 'Pkg Test%'", null)
        listOf(payer, data, thief).forEach { db.writableDatabase.delete("customers", "pay_phone=?", arrayOf(it)) }
        sp.edit().remove("onlyReg").remove("askOnlyReg").remove("amtelRuleSeen").remove("regRequests").remove("packages").remove("custPackages").remove("txid").commit()
        prefs.logout(); prefs.deviceKey = ""; prefs.deviceRole = "both"; prefs.pendingCustomerOps = "[]"; prefs.pendingCustomers = ""
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts() = android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap { views(it) }.filterIsInstance<TextView>().filter { it.isShown }
    private fun find(start: String) = texts().filter { it.isClickable && it.isEnabled && it.text.toString().startsWith(start) }
    private fun shows(part: String) = texts().any { it.text.toString().contains(part) }
    private fun tap(s: ActivityScenario<MainActivity>, start: String) = s.onActivity { assertTrue("no button $start", find(start).isNotEmpty()); find(start).last().performClick() }
    /** A save is refused while a sync runs: tap again, as its message says. */
    private fun tapUntil(s: ActivityScenario<MainActivity>, start: String, done: () -> Boolean) {
        for (i in 1..40) { if (done()) return; s.onActivity { find(start).lastOrNull()?.performClick() }; Thread.sleep(250) }
        assertTrue("no result after tapping $start", done())
    }
    private fun paid(n: Int, from: String): Txn {
        val r = Incoming.handle(context, prefs.senderList().first(), "Waxaad $0.50 ka heshay $from, pkg-sms-$n Haraagaagu waa $5.")
        return db.txns(null, 50).firstOrNull { it.txid == "pkg-sms-$n" } ?: throw AssertionError(r)
    }
    // ---------- REG ----------

    @Test fun regSavesAndSendsNothing() {
        val t = paid(1, payer)
        assertEquals(Status.WAITING, t.status)
        val r = Incoming.handle(context, thief, "REG $payer")
        assertTrue(r, r.startsWith("REG request"))
        repeat(2) { Incoming.recheckUnregistered(context) }
        assertNull(db.customerFor(payer)); assertNull(db.customerFor(thief))
        assertEquals("the payment is untouched", t, db.txn(t.id))
        assertEquals("", prefs.pendingCustomers); assertEquals("[]", prefs.pendingCustomerOps)
        assertEquals(listOf(payer to thief), prefs.regRequestList())
        Incoming.handle(context, thief, "REG $payer")
        assertEquals("the same request is kept once", 1, prefs.regRequestList().size)
    }

    @Test fun regWithoutAWaitingPaymentOrForASavedPayerIsRefused() {
        Incoming.handle(context, thief, "REG $payer")
        assertTrue(prefs.regRequestList().isEmpty())
        paid(1, payer); db.saveCustomer(Customer(payer, data, "Saved"))
        Incoming.handle(context, thief, "REG $payer")
        assertTrue(prefs.regRequestList().isEmpty()); assertEquals(data, db.customerFor(payer)!!.dataPhone)
    }

    @Test fun regRequestsExpire() {
        prefs.regRequests = "$payer:$data:${System.currentTimeMillis() - 90_000_000L}"
        assertTrue(prefs.regRequestList().isEmpty())
    }

    @Test fun rejectRemovesOnlyThatRequest() {
        val t = paid(1, payer)
        Incoming.handle(context, data, "REG $payer"); Incoming.handle(context, thief, "REG $payer")
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.selectTab(R.id.nav_waiting); it.refresh(); assertTrue(shows("REG request: $payer → $thief")); assertTrue(shows("REG request: $payer → $data")) }
            s.onActivity { find("Reject").first().performClick() }      // newest first: the thief's
            assertEquals(listOf(payer to data), prefs.regRequestList())
        }
        assertNull(db.customerFor(payer)); assertEquals(Status.WAITING, db.txn(t.id)!!.status)
    }

    @Test fun confirmSavesAndSendsOnlyBySendNow() {
        val t = paid(1, payer)
        Incoming.handle(context, data, "REG $payer")
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.selectTab(R.id.nav_waiting); it.refresh(); find("Confirm").first().performClick() }
            tapUntil(s, "Confirm — save") { db.customerFor(payer) != null }
            Incoming.recheckUnregistered(context)
            assertEquals(data, db.customerFor(payer)!!.dataPhone); assertEquals("SMS REG", db.customerFor(payer)!!.name)
            assertEquals("Confirm alone never sends", Status.WAITING, db.txn(t.id)!!.status)
            tapUntil(s, "Send now — Pkg Test Small") { db.txn(t.id)!!.status == Status.FORWARD }
            assertEquals(data, db.txn(t.id)!!.phone)
        }
    }
}
