package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

/**
 * Expiry switch off: an ended rental must still stop the real send queue (QueueManager.kick).
 * The rows have no bundle, so even a queue that is running can only move them to Waiting; nothing is ever dialled.
 */
class LicenceStopsSendingTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val now get() = System.currentTimeMillis()

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        assumeFalse(BuildConfig.EXPIRY_STOP)
        db = Db.get(context)
        prefs = Prefs(context)
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.deviceRole = "both"
        prefs.autoEnabled = true
        prefs.pinBlocked = false
        prefs.removedMsg = ""
        prefs.loginAt = 0
        prefs.lastSyncOk = now
        prefs.lastContact = now
        clearRows()
    }

    @After fun cleanup() {
        if (::prefs.isInitialized) { license(1, blocked = true); clearRows(); prefs.logout(); prefs.lastSyncOk = 0; prefs.lastContact = 0 }
    }

    private fun clearRows() = listOf("expiry_review", "expiry_legacy_queue", "txns", "expiry_txn_origin")
        .forEach { db.writableDatabase.delete(it, null, null) }

    private fun license(expires: Long, blocked: Boolean = false) =
        prefs.saveLicenseSnapshot(expires, blocked, "", "", "", 72, 0, "", "T110", expires, true, "")

    private fun queued(status: String = Status.QUEUED) =
        db.insertTxn("licence-${System.nanoTime()}", "615000111", 0.1, null, status, "", "")

    /** Runs the real queue several times and returns after it had time to act. */
    private fun kick() = repeat(3) {
        QueueManager.kick(context)
        instrumentation.waitForIdleSync()
        SystemClock.sleep(300)
    }

    @Test fun anEndedRentalStopsTheQueueAndRenewingStartsItAgain() {
        val id = queued()
        license(now - 1)                              // the date passed; the portal has not said anything yet
        kick()
        assertEquals("sent although the date has passed", Status.QUEUED, db.txn(id)?.status)
        license(now + 86_400_000, blocked = true)     // the portal stopped the company before its date
        kick()
        assertEquals("sent although the portal stopped the company", Status.QUEUED, db.txn(id)?.status)
        assertNull(QueueManager.current)

        license(now + 86_400_000)                     // same row, same queue: only the rental changed
        kick()
        assertEquals("the queue did not run, so the checks above prove nothing", Status.WAITING, db.txn(id)?.status)
        assertTrue(db.txn(id)!!.note.contains("Bundle not found"))
    }

    private fun aged(hours: Double) = queued().also {
        db.writableDatabase.execSQL("UPDATE txns SET created=? WHERE id=?", arrayOf<Any>(now - (hours * 3_600_000).toLong(), it))
    }

    @Test fun onlyQueuedBundlesOverSixHoursOldAreHeldWhenTheAppUnlocks() {
        for (lock in listOf<() -> Unit>(
            { license(now - 1) },
            { license(now + 86_400_000); prefs.lastSyncOk = now - 73 * 3_600_000L; prefs.lastContact = 0 }
        )) {
            clearRows()
            val old = aged(6.1); val young = aged(5.9); val future = aged(-24.0)
            lock()
            assertEquals(2, License.holdOldQueue(prefs))
            assertEquals(Status.WAITING, db.txn(old)?.status)
            assertTrue(db.txn(old)!!.note.contains("Over 6 hours old when"))
            assertEquals(Status.WAITING, db.txn(future)?.status)
            assertEquals(Status.QUEUED, db.txn(young)?.status)
            license(now + 86_400_000); prefs.lastSyncOk = now
            kick()
            assertTrue("an old bundle went back to the queue", db.txn(old)!!.note.contains("Over 6 hours old when"))
            assertTrue("the young bundle was not processed", db.txn(young)!!.note.contains("Bundle not found"))
        }
    }

    /** One real sync (SyncManager.syncNow) with this portal reply; nothing leaves the emulator. */
    private fun syncReply(reply: JSONObject) {
        FakePortal.reply = reply.toString()
        prefs.token = "licence-test"
        prefs.serverUrl = FakePortal.URL
        val before = FakePortal.hits
        val end = SystemClock.elapsedRealtime() + 20_000
        while (FakePortal.hits == before && SystemClock.elapsedRealtime() < end) { SyncManager.syncNow(context); SystemClock.sleep(50) }
        while (SyncManager.isSyncing && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
        prefs.serverUrl = "http://127.0.0.1:9"
        assertTrue("no sync ran", FakePortal.hits > before)
        assertEquals("", prefs.lastSyncError)
    }

    private fun renewed() = JSONObject().put("ok", true).put("serverTime", now).put("tenantId", "T110")
        .put("license", JSONObject().put("expires", now + 30 * 86_400_000L))

    @Test fun aRealSyncThatRenewsTheRentalHoldsOnlyTheOldQueue() {
        license(now - 1)
        val old = aged(6.1); val young = aged(5.9)
        syncReply(renewed())
        assertEquals(License.State.OK, License.state(prefs))
        kick()
        assertTrue(db.txn(old)!!.note, db.txn(old)!!.note.contains("Over 6 hours old when"))
        assertTrue(db.txn(young)!!.note, db.txn(young)!!.note.contains("Bundle not found"))
    }

    @Test fun aRealSyncAfterDaysOfflineHoldsOnlyTheOldQueue() {
        license(now + 30 * 86_400_000L); prefs.lastSyncOk = now - 73 * 3_600_000L; prefs.lastContact = 0
        val old = aged(72.0); val young = aged(1.0)
        syncReply(renewed())
        kick()
        assertTrue(db.txn(old)!!.note, db.txn(old)!!.note.contains("Over 6 hours old when"))
        assertTrue(db.txn(young)!!.note, db.txn(young)!!.note.contains("Bundle not found"))
    }

    @Test fun aRealSyncWhileStillExpiredSendsNothing() {
        license(now - 1)
        val young = aged(1.0)
        syncReply(JSONObject().put("ok", false).put("error", "license").put("message", "expired").put("serverTime", now).put("tenantId", "T110"))
        kick()
        assertEquals(License.State.EXPIRED, License.state(prefs))
        assertEquals(Status.QUEUED, db.txn(young)?.status)
    }

    @Test fun oldRefundsAreHeldByTheTimeTheyWereOrdered() {
        license(now - 1)
        fun refund(paidHours: Double, orderedHours: Double) = aged(paidHours).also {
            db.writableDatabase.execSQL("UPDATE txns SET status=?, updated=? WHERE id=?",
                arrayOf<Any>(Status.REFUND_QUEUED, now - (orderedHours * 3_600_000).toLong(), it))
        }
        val old = refund(paidHours = 7.0, orderedHours = 6.1)
        val fresh = refund(paidHours = 200.0, orderedHours = 1.0)      // an old payment, refunded just now
        syncReply(renewed())
        assertEquals(Status.WAITING, db.txn(old)?.status)
        assertTrue(db.txn(old)!!.note, db.txn(old)!!.note.contains("Refund NOT sent"))
        kick()
        assertTrue("an old refund was started", db.txn(old)!!.note.contains("Refund NOT sent"))
        // refunds are not set up here, so the queue can only refuse this one: it did pick it up
        assertTrue(db.txn(fresh)!!.note, db.txn(fresh)!!.note.contains("is not set up"))
    }

    @Test fun nothingChangesTheOrderTimeOfAQueuedRefundWhileLocked() {
        license(now - 1)
        val id = queued(Status.REFUND_QUEUED)
        val bundle = 987_654L
        val ordered = now - 5 * 3_600_000L
        db.writableDatabase.execSQL("UPDATE txns SET updated=?, bundle_id=? WHERE id=?", arrayOf<Any>(ordered, bundle, id))
        kick()
        syncReply(JSONObject().put("ok", false).put("error", "license").put("message", "expired").put("serverTime", now).put("tenantId", "T110"))
        Incoming.recheckLocked(context); Incoming.recheckUnregistered(context)
        Incoming.handle(context, "192", "You have successfully sent $0.10 to 615000111")
        db.holdUnknownLegacyQueue(null); db.holdInterruptedExpiredRetries(null); db.timestampLegacyQueue(now)
        db.remapBundles(mapOf(bundle to bundle + 1))
        db.clearOldWaitingExceptExpiryReview(1); db.clearWaiting(false, "cleared")
        XirmoWidget.update(context)
        val t = db.txn(id)!!
        assertEquals(Status.REFUND_QUEUED, t.status)
        assertEquals("the remap did not run, so this proves less than it says", bundle + 1, t.bundleId)
        assertEquals("the order time was changed", ordered, t.updated)
    }

    @Test fun loggingInAgainHoldsTheOldQueueToo() {
        license(now - 1)
        val old = aged(6.1); val young = aged(5.9)
        FakePortal.reply = renewed().put("token", "licence-login").put("user", JSONObject().put("username", "test").put("name", "Test").put("role", "dealer")).toString()
        FakePortal.answerRealAddress = true            // inside this process only: the login screen has a fixed address
        val home = instrumentation.addMonitor(MainActivity::class.java.name, null, true)
        try {
            ActivityScenario.launch(LoginActivity::class.java).use { s ->
                s.onActivity { a ->
                    fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
                    val all = views(a.window.decorView)
                    all.filterIsInstance<EditText>().let { it[0].setText("test"); it[1].setText("not-a-password") }
                    all.filterIsInstance<Button>().single { it.text.toString() == "Log in" }.performClick()
                }
                val end = SystemClock.elapsedRealtime() + 20_000
                while (home.hits == 0 && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
            }
            assertEquals("the login did not finish", 1, home.hits)
            assertEquals("licence-login", prefs.token)
            kick()
            assertTrue(db.txn(old)!!.note, db.txn(old)!!.note.contains("Over 6 hours old when"))
            assertTrue(db.txn(young)!!.note, db.txn(young)!!.note.contains("Bundle not found"))
        } finally {
            prefs.serverUrl = "http://127.0.0.1:9"
            prefs.savedLogin = ""
            FakePortal.answerRealAddress = false
            instrumentation.removeMonitor(home)
        }
    }

    @Test fun aRunningAppKeepsItsOldQueue() {
        var held = -1
        var status: String? = null
        // In one step on the main thread, where the queue runs too: a wake-up left by an earlier test can't take the row.
        instrumentation.runOnMainSync {
            val id = aged(48.0)
            license(now + 86_400_000)
            held = License.holdOldQueue(prefs)
            status = db.txn(id)?.status
        }
        assertEquals(0, held)
        assertEquals(Status.QUEUED, status)
    }

    @Test fun refundsStopToo() {
        val id = queued(Status.REFUND_QUEUED)
        license(now - 1)
        kick()
        assertEquals(Status.REFUND_QUEUED, db.txn(id)?.status)
        assertNull(QueueManager.current)
    }

    @Test fun noInternetForTooLongStopsTheQueue() {
        val id = queued()
        license(now + 30 * 86_400_000L)
        prefs.lastSyncOk = now - 73 * 3_600_000L
        prefs.lastContact = 0
        kick()
        assertEquals(Status.QUEUED, db.txn(id)?.status)
    }

    @Test fun aPaymentThatArrivesAfterExpiryWaits() {
        license(now - 1)
        val decision = Incoming.decide(context, prefs, db, "615000111", 0.1)
        assertEquals(Status.WAITING, decision.status)
        assertTrue(decision.note, decision.note.contains("rental has expired"))
    }
}

/** Answers https://portal.invalid/ inside the test process; every other address keeps its normal handler. */
internal object FakePortal {
    const val URL = "https://portal.invalid/api.php"
    @Volatile var reply = "{}"
    @Volatile var hits = 0
    @Volatile var answerRealAddress = false

    init {
        java.net.URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "https") null else object : java.net.URLStreamHandler() {
                override fun openConnection(u: java.net.URL): java.net.URLConnection {
                    if (u.host != "portal.invalid" && !(answerRealAddress && u.toString() == Config.PORTAL_URL)) throw java.io.IOException("Tests may not reach ${u.host}")
                    return object : java.net.HttpURLConnection(u) {
                        override fun connect() {}
                        override fun disconnect() {}
                        override fun usingProxy() = false
                        override fun getOutputStream() = java.io.ByteArrayOutputStream()
                        override fun getResponseCode() = 200
                        override fun getInputStream(): java.io.InputStream { hits++; return reply.byteInputStream() }
                    }
                }
            }
        }
    }
}
