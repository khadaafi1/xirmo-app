package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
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
