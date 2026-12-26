package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CustomersSendNowTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val payer = "610000987"
    private val amtel = "710000123"

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        db = Db.get(context); prefs = Prefs(context)
        clean()
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.token = "send-now-test"; prefs.userRole = "user"
        prefs.deviceRole = "receive"                 // a matched payment becomes FORWARD: nothing is dialled
        prefs.autoEnabled = true; prefs.autoUpdate = false; prefs.waitClearHours = 0
        prefs.lastUpdateCheck = System.currentTimeMillis()
        prefs.sessionEnds = 0; prefs.removedMsg = ""; prefs.appLock = false
        context.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).commit()
        val now = System.currentTimeMillis()
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)).toString()
        prefs.saveLicenseSnapshot(now + 86_400_000, false, "", "", "", 72, 0, clock, "T110", now + 86_400_000, true, prefs.authBinding())
        prefs.lastContact = now
    }

    @After fun clean() {
        db.writableDatabase.delete("txns", "txid LIKE 'send-now-%'", null)
        db.writableDatabase.delete("bundles", "name LIKE 'Send Now Test%'", null)
        listOf(payer, amtel).forEach { p -> db.writableDatabase.delete("customers", "pay_phone=?", arrayOf(p)) }
        sp.edit().remove("onlyReg").remove("askOnlyReg").putBoolean("setupDone", true).commit()
        prefs.logout(); prefs.deviceKey = ""; prefs.deviceRole = "both"; prefs.pendingCustomerOps = "[]"
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun button(root: View, label: String) = views(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == label }

    private fun roots() = android.view.inspector.WindowInspector.getGlobalWindowViews()
    private fun find(start: String) = roots().flatMap { views(it) }.filterIsInstance<TextView>().filter { it.isClickable && it.isEnabled && it.text.toString().startsWith(start) }
    private fun held(n: Int, note: String, ageHours: Int = 0): Long {
        val id = db.insertTxn("send-now-$n", payer, 0.5, null, Status.WAITING, note, "", payer)
        if (ageHours > 0) db.writableDatabase.execSQL("UPDATE txns SET created=created-? WHERE id=?", arrayOf<Any>(ageHours * 3_600_000L, id))
        return id
    }
    private val missing = "👤 Customer not registered (610000987) — send manually or add them in Customers"
    private fun addBundle(name: String = "Send Now Test") = db.saveBundle(Xirmo(0, name, 0.5, "*#06#", "", true, "Amtel"))
    private fun recheck() { repeat(2) { Incoming.recheckUnregistered(context) }; assertNull(QueueManager.current) }

    /** Tap until [done]: a tap is refused while a sync runs, as its message says. */
    private fun tap(s: ActivityScenario<MainActivity>, start: String, done: () -> Boolean) {
        for (i in 1..40) { if (done()) return; s.onActivity { find(start).firstOrNull()?.performClick() }; Thread.sleep(250) }
        assertTrue("no result after tapping $start", done())
    }

    private fun saveNew(s: ActivityScenario<MainActivity>) {
        s.onActivity { a ->
            a.selectTab(R.id.nav_customers)
            a.editCustomer(CustomerGroup("", "send-now-id", "Send Now", amtel, null, listOf(payer, amtel)))
        }
        tap(s, "Save customer") { db.customerFor(payer) != null }
        assertEquals(amtel, db.customerFor(payer)?.dataPhone)
    }

    @Test fun savingInCustomersNeverSendsAndSendNowSendsOnlyOne() {
        prefs.setupDone = true; addBundle()
        val a = held(1, missing); val b = held(2, "No bundle costs $0.5"); val c = held(3, "2 bundles have this price ($0.5): A, B — choose one")
        val old = held(4, missing, ageHours = 7)
        val tried = held(5, "Failed. USSD steps: x 👤"); db.bumpAttempts(tried)
        val before = listOf(old, tried).map { db.txn(it) }
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            saveNew(s)
            recheck()
            for (id in listOf(a, b, c)) { assertEquals(Status.WAITING, db.txn(id)!!.status); assertTrue(db.txn(id)!!.note.startsWith("Customer saved. Not sent yet")) }
            assertEquals("older or already tried payments are not touched", before, listOf(old, tried).map { db.txn(it) })
            s.onActivity { assertEquals(3, find("Send now — Send Now Test → 710•••123").size) }
            tap(s, "Send now") { listOf(a, b, c).any { db.txn(it)!!.status != Status.WAITING } }
            val after = listOf(a, b, c).map { db.txn(it)!! }
            assertEquals(1, after.count { it.status == Status.FORWARD && it.phone == amtel && it.payer == payer })
            assertEquals(2, after.count { it.status == Status.WAITING })
            recheck()
            assertEquals(after.map { it.status }, listOf(a, b, c).map { db.txn(it)!!.status })
        }
    }

    @Test fun automaticOffStillAllowsAnExplicitSend() {
        prefs.setupDone = true; prefs.autoEnabled = false; addBundle()
        val a = held(1, missing)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            saveNew(s); recheck()
            assertEquals(Status.WAITING, db.txn(a)!!.status)
            tap(s, "Send now") { db.txn(a)!!.status == Status.FORWARD }
        }
    }

    @Test fun paymentWithoutAMatchingBundleHasNoSendButton() {
        prefs.setupDone = true
        val a = held(1, missing)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            saveNew(s)
            s.onActivity {
                assertTrue(find("Send now").isEmpty())
                assertEquals(listOf("Stays in Waiting: No bundle costs $" + fmt(0.5)), reasons())
            }
            addBundle(); recheck()               // a bundle added later must not release it either
            assertEquals(Status.WAITING, db.txn(a)!!.status)
        }
    }

    private fun reasons() = roots().flatMap { views(it) }.filterIsInstance<TextView>().map { it.text.toString() }.filter { it.startsWith("Stays in Waiting") }

    @Test fun twoBundlesAtOnePriceMustBeChosenInWaiting() {
        prefs.setupDone = true; addBundle(); addBundle("Send Now Test 2")
        val a = held(1, missing)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            saveNew(s)
            s.onActivity { assertTrue(find("Send now").isEmpty()); assertEquals(listOf("Stays in Waiting: 2 bundles cost $" + fmt(0.5) + " — choose one"), reasons()) }
            recheck()
            assertEquals(Status.WAITING, db.txn(a)!!.status)
        }
    }

    @Test fun nothingHeldShowsNoSheet() {
        prefs.setupDone = true
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            saveNew(s)
            s.onActivity { assertTrue(find("Close — keep the rest").isEmpty()) }
        }
    }

    private fun texts() = roots().flatMap { views(it) }.filterIsInstance<TextView>().map { it.text.toString() }
    private fun heldTo(n: Int, amount: Double, from: String, phone: String = from) =
        db.insertTxn("send-now-$n", phone, amount, null, Status.WAITING, "👤 Customer not registered ($from) — send manually or add them in Customers", "", from)

    @Test fun approveAndRegisterSendsOnlyThatPayment() {
        prefs.setupDone = true; addBundle(); db.saveBundle(Xirmo(0, "Send Now Test 1", 1.0, "*#06#", "", true, "Amtel"))
        val t = heldTo(1, 0.5, payer, amtel)
        val others = listOf(heldTo(2, 0.5, payer), heldTo(3, 1.0, amtel))     // same payer, and paid from the data number
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.decide(db.txn(t)!!) }
            tap(s, "✓  Register & send") { db.txn(t)!!.status != Status.WAITING }
            recheck()
            assertEquals(Status.FORWARD, db.txn(t)!!.status); assertEquals(amtel, db.customerFor(payer)?.dataPhone)
            assertEquals(listOf(Status.WAITING, Status.WAITING), others.map { db.txn(it)!!.status })
            s.onActivity { assertTrue(texts().toString(), texts().any { it.startsWith("Only this payment is sent. 2 more held payments stay in Waiting: $0.50, $1.00") }) }
        }
    }

    @Test fun saveOnlyAlsoHoldsPaymentsFromTheDataNumber() {
        prefs.setupDone = true; addBundle()
        val t = heldTo(1, 0.5, payer); val other = heldTo(2, 0.5, amtel)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a -> views(a.addAsCustomer(db.txn(t)!!).body).filterIsInstance<android.widget.EditText>().first().setText(amtel) }
            tap(s, "Save only") { db.customerFor(payer) != null }
            recheck()
            assertEquals(listOf(Status.WAITING, Status.WAITING), listOf(t, other).map { db.txn(it)!!.status })
        }
    }
}
