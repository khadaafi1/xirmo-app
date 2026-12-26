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

class SavedCustomersOnlyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val payer = "610000987"
    private val amtel = "710000123"
    // made-up numbers for the owner's rule (26 Dec 2026): pays by EVC from the Hormuud number, the data goes to the Amtel number
    private val evc = "615000001"
    private val amtelData = "711000001"

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        db = Db.get(context); prefs = Prefs(context)
        clean()
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.token = "saved-customers-test"; prefs.userRole = "user"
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
        db.writableDatabase.delete("txns", "txid LIKE 'saved-only-%'", null)
        db.writableDatabase.delete("bundles", "name='Saved Only Test'", null)
        listOf(payer, amtel, evc, amtelData).forEach { p -> db.writableDatabase.delete("customers", "pay_phone=?", arrayOf(p)) }
        sp.edit().remove("onlyReg").remove("askOnlyReg").remove("amtelRuleSeen").putBoolean("setupDone", true).commit()
        prefs.logout(); prefs.deviceKey = ""; prefs.deviceRole = "both"; prefs.pendingCustomerOps = "[]"
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun button(root: View, label: String) = views(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == label }

    @Test fun onlyAFirstSetupIsAsked() {
        prefs.setupDone = true                       // already set up (an updated phone, or a new login on it)
        assertFalse(prefs.askOnlyRegistered); assertFalse(prefs.onlyRegistered)

        sp.edit().remove("setupDone").commit()
        prefs.setupDone = true                       // first setup finished
        assertTrue(prefs.askOnlyRegistered); assertFalse(prefs.onlyRegistered)
        prefs.deviceRole = "send"; assertFalse(prefs.askOnlyRegistered); prefs.deviceRole = "receive"
        prefs.onlyRegistered = false                 // "No" is an answer too
        assertFalse(prefs.askOnlyRegistered)
        sp.edit().remove("setupDone").commit(); prefs.setupDone = true
        assertFalse(prefs.askOnlyRegistered)

        sp.edit().remove("setupDone").putBoolean("onlyReg", true).commit(); prefs.setupDone = true
        assertFalse(prefs.askOnlyRegistered); assertTrue(prefs.onlyRegistered)
    }

    @Test fun theSavedCustomersTextsAreShownAsWritten() {
        for (s in listOf(I18n.ONLY_SAVED_ASK, I18n.ONLY_SAVED_WHY, I18n.ONLY_SAVED_YES, I18n.ONLY_SAVED_NO, I18n.ONLY_SAVED_TITLE, I18n.ONLY_SAVED_SUB, I18n.ONLY_SAVED_AMTEL, I18n.AMTEL_RULE))
            assertEquals(s, L(s))
        assertEquals("not registered", L("aan diiwaan gashnayn"))
    }

    @Test fun homeAsksOnceAndStoresTheAnswer() {
        sp.edit().remove("setupDone").commit(); prefs.setupDone = true
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { a ->
            a.refresh()
            assertNotNull(button(a.window.decorView, I18n.ONLY_SAVED_ASK))
            button(a.window.decorView, I18n.ONLY_SAVED_YES)!!.performClick()
            assertTrue(prefs.onlyRegistered)
            assertNull(button(a.window.decorView, I18n.ONLY_SAVED_ASK))
        } }
    }

    private fun held(n: Int, d: Incoming.Decision, note: String = d.note) =
        db.insertTxn("saved-only-$n", d.dataPhone, 0.5, d.bundle?.id, Status.WAITING, note, "", payer)

    /** Opens the form for payment [id], types the Amtel number and taps the button that starts with [label]. */
    private fun saveWith(id: Long, label: String) {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            lateinit var f: FormSheet
            fun root() = f.dlg.window!!.decorView
            fun tap(start: String) = views(root()).filterIsInstance<TextView>().single { it.isClickable && it.text.toString().startsWith(start) }.performClick()
            s.onActivity { a ->
                a.selectTab(R.id.nav_waiting)
                f = a.addAsCustomer(db.txn(id)!!)
                val data = views(root()).filterIsInstance<EditText>().single()
                assertEquals("", data.text.toString())
                assertTrue(views(root()).filterIsInstance<TextView>().any { it.text.toString().contains(payer) })
                tap("Save only")
                assertNull("an empty number is refused", db.customerFor(payer))
                data.setText(amtel.dropLast(1))
                assertFalse("no send button for an incomplete number", views(root()).filterIsInstance<TextView>().any { it.text.toString().startsWith("Save and send") })
                data.setText("0$amtel")
                assertNotNull(button(root(), "Save and send $0.50 — Saved Only Test → 710•••123"))
            }
            // refused while a sync runs → tap again, as the message says
            for (i in 1..40) { if (db.customerFor(payer) != null) break; s.onActivity { tap(label) }; Thread.sleep(250) }
        }
        assertEquals(amtel, db.customerFor(payer)?.dataPhone)
        // exactly what every portal sync, and saving any other customer, does
        repeat(2) { Incoming.recheckUnregistered(context) }
        assertNull(QueueManager.current)
    }

    private fun bundleAndDecision(): Incoming.Decision {
        prefs.setupDone = true; prefs.onlyRegistered = true
        db.saveBundle(Xirmo(0, "Saved Only Test", 0.5, "*#06#", "", true, "Amtel"))
        return Incoming.decide(context, prefs, db, payer, 0.5).also { assertEquals(Status.WAITING, it.status) }
    }

    @Test fun savingAloneNeverSends() {
        val d = bundleAndDecision()
        val ids = listOf(held(1, d), held(2, d), held(3, d, "No bundle costs $0.5"), held(4, d, "2 bundles have this price ($0.5): A, B — choose one"))
        saveWith(ids[0], "Save only")
        for (id in ids) { assertEquals(Status.WAITING, db.txn(id)!!.status); assertTrue(db.txn(id)!!.note.startsWith("Customer saved. Not sent yet")) }
        assertEquals("the customer's next payment is automatic", Status.FORWARD, Incoming.decide(context, prefs, db, payer, 0.5).status)
    }

    @Test fun onlyTheTappedPaymentIsSent() {
        val d = bundleAndDecision()
        val first = held(1, d); val other = held(2, d)
        saveWith(first, "Save and send")
        val t = db.txn(first)!!
        assertEquals(Status.FORWARD, t.status); assertEquals(amtel, t.phone); assertEquals(payer, t.payer)
        assertEquals(Status.WAITING, db.txn(other)!!.status)
    }

    @Test fun buttonIsOnlyOnUntriedPayments() {
        val d = bundleAndDecision()
        held(1, d); db.bumpAttempts(held(2, d))
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { a ->
            a.selectTab(R.id.nav_waiting)
            assertEquals(1, views(a.window.decorView).filterIsInstance<TextView>().count { it.text.toString() == "＋ Add as customer" })
        } }
    }

    /** A payment SMS through the app's real receive path. Returns the stored payment. */
    private fun paid(n: Int, from: String): Txn {
        val txid = "saved-only-sms-$n"
        prefs.txidRegex = "(saved-only-sms-\\d+)"
        val r = Incoming.handle(context, prefs.senderList().first(), "Waxaad $0.50 ka heshay $from, $txid Haraagaagu waa $5.")
        return db.txns(null, 50).firstOrNull { it.txid == txid } ?: throw AssertionError(r)
    }

    private fun ownerRule(paysFrom: String) {
        val txid = prefs.txidRegex
        try {
            prefs.setupDone = true; prefs.onlyRegistered = true
            db.saveBundle(Xirmo(0, "Saved Only Test", 0.5, "*#06#", "", true, "Amtel"))
            val first = paid(1, paysFrom)
            assertEquals(paysFrom, first.payer); assertEquals(Status.WAITING, first.status)
            assertTrue(first.note, first.note.contains("Customer not registered"))
            Incoming.recheckUnregistered(context)
            assertEquals("still not registered", Status.WAITING, db.txn(first.id)!!.status)

            ActivityScenario.launch(MainActivity::class.java).use { s ->
                lateinit var f: FormSheet
                s.onActivity { a ->
                    f = a.addAsCustomer(db.txn(first.id)!!)
                    val form = views(f.dlg.window!!.decorView)
                    assertTrue(form.filterIsInstance<TextView>().any { it.text.toString() == "Pays from $paysFrom" })
                    form.filterIsInstance<EditText>().single().setText(amtelData)
                }
                for (i in 1..40) {
                    if (db.customerFor(paysFrom) != null) break
                    s.onActivity { views(f.dlg.window!!.decorView).filterIsInstance<TextView>().single { it.isClickable && it.text.toString().startsWith("Save only") }.performClick() }
                    Thread.sleep(250)
                }
            }
            assertEquals(amtelData, db.customerFor(paysFrom)?.dataPhone)
            Incoming.recheckUnregistered(context)
            assertEquals("saving alone never sends", Status.WAITING, db.txn(first.id)!!.status)

            val next = paid(2, paysFrom)
            assertEquals(next.note, Status.FORWARD, next.status)
            assertEquals(amtelData, next.phone); assertEquals(paysFrom, next.payer)
            assertNull(QueueManager.current)
        } finally { prefs.txidRegex = txid }
    }

    @Test fun payerOnAnotherNumberMustBeLinkedToTheDataNumberFirst() = ownerRule(evc)

    @Test fun payerOnTheSameNumberMustBeRegisteredFirst() = ownerRule(amtelData)

    private fun bundle(operator: String, active: Boolean = true) = db.saveBundle(Xirmo(0, "Saved Only Test", 0.5, "*#06#", "", active, operator))

    @Test fun amtelShopsAlwaysWaitForASavedPayer() {
        val txid = prefs.txidRegex
        try {
            prefs.setupDone = true; prefs.onlyRegistered = false; bundle("Amtel")
            assertTrue("can't be turned off", prefs.onlyRegistered)
            for ((n, from) in listOf(1 to amtelData, 2 to evc)) {
                val t = paid(n, from)
                assertEquals(Status.WAITING, t.status); assertTrue(t.note, t.note.contains("Customer not registered"))
            }
        } finally { prefs.txidRegex = txid }
    }

    @Test fun otherShopsKeepTheirOwnChoice() {
        val txid = prefs.txidRegex
        try {
            prefs.setupDone = true; prefs.onlyRegistered = false; bundle("Hormuud"); bundle("Amtel", active = false)
            assertFalse(prefs.onlyRegistered); assertFalse(prefs.showAmtelRule)
            assertEquals(Status.FORWARD, paid(1, evc).status)
            prefs.onlyRegistered = true
            assertEquals(Status.WAITING, paid(2, evc).status)
        } finally { prefs.txidRegex = txid }
    }

    @Test fun theNoticeIsShownUntilOkAndOnlyWhereTheRuleWasOff() {
        prefs.setupDone = true; bundle("Amtel")
        assertTrue(prefs.showAmtelRule); assertFalse(prefs.askOnlyRegistered)
        prefs.deviceRole = "send"; assertFalse(prefs.showAmtelRule); prefs.deviceRole = "receive"
        prefs.onlyRegistered = true; assertFalse("nothing changed for this shop", prefs.showAmtelRule); prefs.onlyRegistered = false
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { a ->
            a.refresh()
            assertNotNull(button(a.window.decorView, I18n.AMTEL_RULE))
            button(a.window.decorView, "OK")!!.performClick()
            assertNull(button(a.window.decorView, I18n.AMTEL_RULE))
            assertFalse(prefs.showAmtelRule)
        } }
    }
}
