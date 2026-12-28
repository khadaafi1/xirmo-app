package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Payment SMS found later in the phone's inbox. Made-up numbers only; nothing is dialled ("receive" phone). */
class MissedSmsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val payer = "615000071"
    private val now = System.currentTimeMillis()
    private val min = 60_000L

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        db = Db.get(context); prefs = Prefs(context); clean()
        prefs.serverUrl = "http://127.0.0.1:9"; prefs.token = "missed-test"; prefs.userRole = "user"; prefs.deviceRole = "receive"
        prefs.autoEnabled = true; prefs.autoUpdate = false; prefs.waitClearHours = 0
        prefs.sessionEnds = 0; prefs.removedMsg = ""; prefs.setupDone = true
        prefs.txidRegex = "(miss-sms-\\d+)"
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)).toString()
        prefs.saveLicenseSnapshot(now + 86_400_000, false, "", "", "", 72, 0, clock, "T110", now + 86_400_000, true, prefs.authBinding())
        prefs.lastContact = now
        db.saveBundle(Xirmo(0, "Miss Test", 0.5, "*#06#", "", true, "Amtel"))
        db.saveCustomer(Customer(payer, "711000071", "Made-up"))
        // the app was already in use yesterday, and was installed before these texts
        db.insertTxn("miss-sms-0", payer, 0.5, null, Status.DONE, "", "")
        db.writableDatabase.execSQL("UPDATE txns SET created=${now - 20 * 3600_000L} WHERE txid='miss-sms-0'")
    }

    @After fun clean() {
        db.writableDatabase.delete("txns", "txid LIKE 'miss-sms-%'", null)
        db.writableDatabase.delete("incoming_sms", null, null)
        db.writableDatabase.delete("bundles", "name='Miss Test'", null)
        db.writableDatabase.delete("customers", "pay_phone=?", arrayOf(payer))
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("txid").commit()
        prefs.logout(); prefs.deviceKey = ""; prefs.deviceRole = "both"
    }

    private val sender get() = prefs.senderList().first()
    private fun text(n: Int, ageMin: Long, from: String = sender, sub: Int = 1) =
        MissedSms.InboxSms(from, "[-EVCPLUS-] \$0.5 ayaad ka heshay $payer, Ref miss-sms-$n", sub, now - ageMin * min)
    private fun installedAt() = context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
    private fun add(vararg s: MissedSms.InboxSms, at: Long = now) = MissedSms.add(context, s.toList(), at)
    private fun row(n: Int) = db.txns(null, 500).firstOrNull { it.txid == "miss-sms-$n" }

    /** The test app may be only a minute old: move the clock on instead of using texts from before the install. */
    private val later = now + 60 * min
    private fun recent(n: Int, sub: Int = 1, from: String = sender) = text(n, 0, from, sub).copy(date = maxOf(now, installedAt()) + 1000)

    @Test fun missedPaymentGoesToWaitingOnly_andNoRecheckSendsIt() {
        assertEquals(1, add(recent(1), at = later))
        val t = row(1)!!
        assertEquals(Status.WAITING, t.status); assertEquals(0.5, t.amount, 0.0); assertEquals(payer, t.payer); assertEquals("711000071", t.phone)
        assertTrue(t.note, t.note.startsWith("📩 Missed SMS from"))
        // the same payment, read normally, would have been forwarded: only the missed one is held
        assertEquals(Status.FORWARD, Incoming.decide(context, prefs, db, payer, 0.5).status)
        Incoming.recheckUnregistered(context); Incoming.recheckLocked(context)
        assertEquals(Status.WAITING, row(1)!!.status)
    }

    @Test fun foundOnce_andALateTextIsIgnored() {
        val s = recent(2)
        assertEquals(1, add(s, at = later)); assertEquals(0, add(s, at = later))
        db.storeIncomingSms(s.address, s.body, s.subId)
        assertTrue("the receiver must not handle it again", db.pendingIncomingSms().isEmpty())
        assertTrue(Incoming.handle(context, s.address, s.body).contains("already recorded"))
        assertEquals(Status.WAITING, row(2)!!.status)
    }

    @Test fun textTheAppAlreadyReadIsSkipped_alsoWithAnotherSimNumber_evenIfThePaymentWasDeleted() {
        val s = recent(3, sub = 2)
        db.completeIncomingSms(db.storeIncomingSms(s.address, s.body, 1))
        assertEquals(0, add(s, at = later)); assertNull(row(3))
        val p = recent(4)   // stored but not handled yet
        db.storeIncomingSms(p.address, p.body, -1)
        assertEquals(0, add(p, at = later)); assertNull(row(4))
    }

    @Test fun recordedPaymentKeepsItsStatus() {
        db.insertTxn("miss-sms-5", payer, 0.5, null, Status.DONE, "sent", "")
        assertEquals(0, add(recent(5), at = later)); assertEquals(Status.DONE, row(5)!!.status)
    }

    @Test fun freshOldFakeAndOtherTextsAreLeftAlone() {
        val r = recent(6)
        assertEquals("on its way", 0, add(r, at = r.date + min))
        assertEquals("over 24 h", 0, add(r, at = r.date + 25 * 60 * min))
        assertEquals("before the install", 0, add(r.copy(date = installedAt() - 1), at = later))
        assertEquals("a person", 0, add(recent(6, from = "615000099"), at = later))
        assertEquals("not a payment", 0, add(r.copy(body = "Your code is 1234"), at = later))
        assertNull(row(6))
    }

    @Test fun phoneThatNeverHadAPayment_andSendOnlyPhone_addNothing() {
        prefs.deviceRole = "send"; assertEquals(0, add(recent(7), at = later)); prefs.deviceRole = "receive"
        val kept = db.writableDatabase
        kept.beginTransaction()
        try { kept.delete("txns", null, null); kept.delete("incoming_sms", null, null); assertEquals(0, add(recent(7), at = later)) }
        finally { kept.endTransaction() }
        assertNull(row(7))
    }

    @Test fun setupCheckIsHonest_andThePortalGetsNoNewField() {
        val items = Health.check(context).associateBy { it.key }
        assertFalse(items["missed"]!!.required)
        assertFalse(Health.report(context).has("missed"))
        prefs.deviceRole = "both"
        while (SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() < 15_500) Thread.sleep(250)
        assertEquals(QueueManager.serviceAlive, Health.a11yOn(context))
    }
}
