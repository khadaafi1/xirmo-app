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
import org.json.JSONArray
import org.json.JSONObject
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
    private var other = 0L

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
    private fun paid(n: Int, from: String, amount: String = "0.50"): Txn {
        val r = Incoming.handle(context, prefs.senderList().first(), "Waxaad $$amount ka heshay $from, pkg-sms-$n Haraagaagu waa $5.")
        return db.txns(null, 50).firstOrNull { it.txid == "pkg-sms-$n" } ?: throw AssertionError(r)
    }
    /** Also adds a second $0.50 bundle, so only the package can decide between them. */
    private fun packages() {
        other = bundle("Pkg Test Other", 0.5)
        Packages.saveList(prefs, JSONObject().put("packages", JSONArray()
            .put(JSONObject().put("id", "K1").put("name", "Tanaad").put("bundleIds", JSONArray(listOf(small, big))))))
    }
    private fun ops() = JSONArray(prefs.pendingCustomerOps).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun group() = db.customerGroups().single { payer in it.payPhones || data in it.payPhones }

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
            assertEquals(data, db.customerFor(payer)!!.dataPhone)
            assertTrue("older portal: this phone gives the name", db.customerFor(payer)!!.name.matches(Regex("Customer \\d+")))
            assertEquals("Confirm alone never sends", Status.WAITING, db.txn(t.id)!!.status)
            tapUntil(s, "Send now — Pkg Test Small") { db.txn(t.id)!!.status == Status.FORWARD }
            assertEquals(data, db.txn(t.id)!!.phone)
        }
    }

    @Test fun confirmSavesWithThePackageAndSendsOnlyBySendNow() {
        packages()
        val t = paid(1, payer)
        Incoming.handle(context, thief, "REG $payer"); Incoming.handle(context, data, "REG $payer")
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.selectTab(R.id.nav_waiting); it.refresh(); find("Confirm").first().performClick() }
            tap(s, "📦 Package"); tap(s, "Tanaad")
            tapUntil(s, "Confirm — save") { db.customerFor(payer) != null }
            Incoming.recheckUnregistered(context)
            val c = db.customerFor(payer)!!
            assertEquals(data, c.dataPhone); assertEquals(listOf(small, big), c.allBundles)
            assertEquals("empty name: the portal gives it", "", ops().single().getString("name"))
            assertEquals("Tanaad", Packages.of(prefs, c.custId)!!.name)
            assertEquals("K1", ops().single().getString("packageId"))
            assertEquals("Confirm alone never sends", Status.WAITING, db.txn(t.id)!!.status)
            assertTrue("other requests for this payer are gone", prefs.regRequestList().isEmpty())
            tapUntil(s, "Send now — Pkg Test Small") { db.txn(t.id)!!.status == Status.FORWARD }
            assertEquals(data, db.txn(t.id)!!.phone); assertEquals(small, db.txn(t.id)!!.bundleId)
        }
    }

    @Test fun confirmWithATypedNameAndOneByOne() {
        packages()
        val t = paid(1, payer)
        Incoming.handle(context, data, "REG $payer")
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.selectTab(R.id.nav_waiting); it.refresh(); find("Confirm").first().performClick() }
            tap(s, "📦 Package")
            tapUntil(s, "Confirm — save") { var asked = false; s.onActivity { asked = shows("Choose a package") }; asked }   // a package must be chosen
            assertNull(db.customerFor(payer))
            tap(s, "One by one")
            s.onActivity { texts().filterIsInstance<EditText>().last().setText("  Test Name ") }
            tapUntil(s, "Confirm — save") { db.customerFor(payer) != null }
            assertEquals("Test Name", db.customerFor(payer)!!.name); assertEquals("Test Name", ops().single().getString("name"))
            assertFalse(ops().single().has("packageId")); assertNull(Packages.of(prefs, db.customerFor(payer)!!.custId))
            assertEquals(Status.WAITING, db.txn(t.id)!!.status)
        }
    }

    // ---------- packages ----------

    @Test fun syncReplyIsReadAndOlderPortalsMeanNone() {
        packages()
        assertEquals(BundlePackage("K1", "Tanaad", listOf(small, big)), Packages.all(prefs).single())
        Packages.saveCustomers(prefs, JSONArray().put(JSONObject().put("id", "c1").put("packageId", "K1").put("packageName", "Tanaad"))
            .put(JSONObject().put("id", "c2").put("packageId", "").put("packageName", "")).put(JSONObject().put("id", "c3")))
        assertEquals("K1", Packages.of(prefs, "c1")!!.id); assertNull(Packages.of(prefs, "c2")); assertNull(Packages.of(prefs, "c3")); assertNull(Packages.of(prefs, ""))
        Packages.saveList(prefs, JSONObject()); Packages.saveCustomers(prefs, JSONArray().put(JSONObject().put("id", "c1")))
        assertTrue(Packages.all(prefs).isEmpty()); assertNull(Packages.of(prefs, "c1"))
    }

    @Test fun formPutsACustomerOnAPackageAndBack() {
        packages()
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a -> a.selectTab(R.id.nav_customers); a.editCustomer(null)
                texts().filterIsInstance<EditText>().first { it.isShown && it.hint?.toString() != "Search name or number…" }.setText(data) }
            tap(s, "📦 Package"); tap(s, "Save customer")
            s.onActivity { assertTrue("a package must be chosen", shows("Choose a package")) }
            assertNull(db.customerFor(data))
            tap(s, "Tanaad"); s.onActivity { assertTrue(shows("$0.50 → Pkg Test Small")) }
            tapUntil(s, "Save customer") { db.customerFor(data) != null }
            var op = ops().last()
            assertEquals("K1", op.getString("packageId"))
            assertEquals(listOf(small, big), db.customerFor(data)!!.allBundles)
            assertEquals("the package decides between two $0.50 bundles", small, Incoming.decide(context, prefs, db, data, 0.5).bundle!!.id)
            Thread.sleep(500)
            s.onActivity { it.refresh(); assertTrue("shown in the list", shows("📦 Tanaad")) }

            s.onActivity { it.editCustomer(group()) }
            tap(s, "One by one")
            tapUntil(s, "Save customer") { ops().size == 2 }
            op = ops().last()
            assertTrue(op.has("packageId")); assertEquals("", op.getString("packageId"))
            assertNull(Packages.of(prefs, group().custId))
        }
    }

    @Test fun olderPortalKeepsTheOldFormAndNames() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a -> a.selectTab(R.id.nav_customers)
                a.editCustomer(CustomerGroup("", "pkg-old", "", data, null, listOf(data)))
                assertTrue(find("📦 Package").isEmpty()) }
            tapUntil(s, "Save customer") { db.customerFor(data) != null }
        }
        val op = ops().single()
        assertFalse(op.has("packageId")); assertTrue(op.getString("name").matches(Regex("Customer \\d+")))
    }

    @Test fun rememberOneBundleDoesNotBreakThePackage() {
        packages()
        db.saveCustomerGroup(null, listOf(Customer(payer, data, "Test", small, "pkg-c", "active", listOf(small, big))))
        Packages.set(prefs, "pkg-c", Packages.all(prefs).single())
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { it.registerCustomer(payer, data, other) } }
        assertEquals(listOf(small, big), db.customerFor(payer)!!.allBundles); assertTrue(ops().isEmpty())
    }

    // ---------- automatic name ----------

    @Test fun anEmptyNameIsLeftForThePortal() {
        Packages.saveList(prefs, JSONObject().put("packages", JSONArray()))     // a new portal without packages yet
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a -> a.selectTab(R.id.nav_customers); a.editCustomer(CustomerGroup("", "pkg-name", "", data, null, listOf(data)))
                assertTrue(find("📦 Package").isEmpty()); assertTrue(shows("Name: automatic")) }
            tapUntil(s, "Save customer") { db.customerFor(data) != null }
            assertEquals("", ops().single().getString("name")); assertFalse(ops().single().has("packageId"))
            s.onActivity { it.editCustomer(group().copy(name = "Test Name")) }
            tapUntil(s, "Save customer") { ops().size == 2 }
            assertEquals("a name is never emptied", "Test Name", ops().last().getString("name"))
        }
    }

    @Test fun addingFromWaitingLeavesTheNameToANewPortalOnly() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.registerCustomer(payer, data, null) }
            assertTrue(ops().last().getString("name").matches(Regex("Customer \\d+")))
            db.deleteCustomerGroup(group().key)
            Packages.saveList(prefs, JSONObject().put("packages", JSONArray()))
            s.onActivity { it.registerCustomer(payer, data, null) }
            assertEquals("", ops().last().getString("name"))
        }
    }

    // ---------- an amount that is not in the customer's package ----------

    private fun saved(onPackage: Boolean) {
        packages(); bundle("Pkg Test Outside", 0.25)
        db.saveCustomerGroup(null, listOf(payer, data).map { Customer(it, data, "Test", small, "pkg-c", "active", listOf(small, big)) })
        if (onPackage) Packages.set(prefs, "pkg-c", Packages.all(prefs).single())
    }
    private fun staysInWaiting(t: Txn) {
        assertEquals(t.note, Status.WAITING, t.status); assertTrue(t.note, t.note.contains("is not in this customer's package (Tanaad)"))
        repeat(3) { Incoming.recheckUnregistered(context); Incoming.recheckLocked(context) }     // what every sync does
        assertEquals("a sync never releases or changes it", t, db.txn(t.id))
    }

    @Test fun packageCustomerWithAnotherAmountWaitsForTheShop() {
        saved(onPackage = true)
        for ((n, amount, id) in listOf(Triple(1, "0.50", small), Triple(2, "1.00", big))) {
            val t = paid(n, payer, amount); assertEquals(t.note, Status.FORWARD, t.status); assertEquals(id, t.bundleId)
        }
        staysInWaiting(paid(3, payer, "0.25"))        // a bundle has this price, but not in the package
        val t = paid(4, payer, "0.30"); staysInWaiting(t)     // no bundle has this price
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.decide(db.txns(null, 50).first { x -> x.txid == "pkg-sms-3" }) }
            tap(s, "✓  Send")
        }
        val sent = db.txns(null, 50).first { it.txid == "pkg-sms-3" }
        assertEquals("the shop can still send it", Status.FORWARD, sent.status); assertEquals(data, sent.phone)
        assertEquals("the package is kept", listOf(small, big), db.customerFor(payer)!!.allBundles)
        assertEquals("only that one", Status.WAITING, db.txn(t.id)!!.status)
    }

    @Test fun customersWithoutAPackageAreUnchanged() {
        saved(onPackage = false)
        val t = paid(1, payer, "0.25")
        assertEquals(t.note, Status.FORWARD, t.status); assertEquals("Pkg Test Outside", db.bundle(t.bundleId!!)!!.name)
    }

    @Test fun aSwitchedOffPackageBundleWaitsInsteadOfSendingAnotherOne() {
        saved(onPackage = true)
        db.saveBundle(db.bundle(small)!!.copy(active = false))        // "Pkg Test Other" also costs $0.50 and is still active
        staysInWaiting(paid(1, payer))
    }

    // ---------- no suggestion outside the package ----------

    /** Swipes the Waiting card whose text contains [part] to the right, like a finger. */
    private fun swipeRight(s: ActivityScenario<MainActivity>, part: String) = s.onActivity {
        var v: View = texts().first { it.text.toString().contains(part) }
        while (!v.isClickable) v = v.parent as View
        val t0 = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float) = android.view.MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, 20f, 0).let { e -> v.dispatchTouchEvent(e); e.recycle() }
        send(android.view.MotionEvent.ACTION_DOWN, 10f); send(android.view.MotionEvent.ACTION_MOVE, 200f)
        send(android.view.MotionEvent.ACTION_MOVE, 950f); send(android.view.MotionEvent.ACTION_UP, 950f)
    }
    private fun notifSend(t: Txn, bundleId: Long) = NotifAction().onReceive(context, android.content.Intent(NotifAction.SEND)
        .putExtra("txn", t.id).putExtra("bundle", bundleId).putExtra("phone", data))

    @Test fun outsideThePackageThereIsNoSuggestionAndNoSwipeSend() {
        saved(onPackage = true)
        val t = paid(1, payer, "0.25"); assertEquals(Status.WAITING, t.status)
        val outside = db.bundles(true).single { it.name == "Pkg Test Outside" }
        assertNull("no Send button in the notification", Notif.suggest(context, t))
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a ->
                a.selectTab(R.id.nav_waiting); a.refresh()
                assertNull(a.autoChoice(t)); assertTrue(shows("Not in package Tanaad")); assertFalse(shows("Pkg Test Outside"))
                notifSend(t, outside.id)              // a notification from before
                assertEquals(Status.WAITING, db.txn(t.id)!!.status)
            }
            swipeRight(s, "Not in package Tanaad")
            assertEquals("a swipe never sends it", Status.WAITING, db.txn(t.id)!!.status)
            s.onActivity { assertTrue("the swipe opens the chooser", shows("Data number to load") || shows("Choose the bundle yourself")) }
            tap(s, "Send bundle")
            s.onActivity { assertTrue("nothing is chosen for the shop", shows("Choose a bundle")); assertFalse(shows("Yes, send")) }

            s.onActivity { a -> val f = a.chooseOutsidePackage(t, Packages.all(prefs).single()); f.pickBundle!!(db.bundles(true).indexOfFirst { it.id == outside.id }) }
            tap(s, "Send bundle")
            assertEquals("not before the confirm", Status.WAITING, db.txn(t.id)!!.status)
            Thread.sleep(300); tap(s, "Yes, send")
            Thread.sleep(300); assertEquals(Status.FORWARD, db.txn(t.id)!!.status)
            assertEquals(outside.id, db.txn(t.id)!!.bundleId); assertEquals(data, db.txn(t.id)!!.phone)
        }
    }

    @Test fun insideThePackageOnlyThePackageBundleIsSuggested() {
        saved(onPackage = true)
        // it arrived before the customer got the package, with the other $0.50 bundle
        val id = db.insertTxn("pkg-sms-9", data, 0.5, other, Status.WAITING, "Automatic is OFF", "", payer)
        val t = db.txn(id)!!
        assertEquals(small, Notif.suggest(context, t)!!.first.id)
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { assertEquals(small, it.autoChoice(t)!!.first.id); notifSend(t, other) } }
        assertEquals(Status.WAITING, db.txn(id)!!.status)
    }

    @Test fun withoutAPackageSuggestionAndSwipeAreAsBefore() {
        saved(onPackage = false); prefs.autoEnabled = false
        val t = paid(1, payer, "0.25"); assertEquals(Status.WAITING, t.status)
        assertEquals("Pkg Test Outside", Notif.suggest(context, t)!!.first.name)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { it.selectTab(R.id.nav_waiting); it.refresh() }
            swipeRight(s, "Pkg Test Outside")
            assertEquals(Status.FORWARD, db.txn(t.id)!!.status)
        }
    }
}
