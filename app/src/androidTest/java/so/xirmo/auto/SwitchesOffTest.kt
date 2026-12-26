package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

/** The normal build: Pay rent and the expiry stop are off, licence rules are those of 2.9.4-b167. */
class SwitchesOffTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val now get() = System.currentTimeMillis()

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        assumeFalse(BuildConfig.EXPIRY_STOP || BuildConfig.PAY_RENT)
        db = Db.get(context)
        prefs = Prefs(context)
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.deviceRole = "receive"
        prefs.autoEnabled = false
        prefs.removedMsg = ""
        clearRows()
        prefs.loginAt = 0
        prefs.lastSyncOk = now
        prefs.lastContact = now
    }

    @After fun cleanup() {
        if (::db.isInitialized) clearRows()
        if (::prefs.isInitialized) { prefs.logout(); prefs.rentPayJson = ""; prefs.lastSyncOk = 0; prefs.lastContact = 0 }
    }

    private fun clearRows() = listOf("expiry_reports", "expiry_review", "expiry_sending", "expiry_legacy_queue", "expiry_commands", "txns", "expiry_txn_origin")
        .forEach { db.writableDatabase.delete(it, null, null) }

    private fun license(expires: Long, blocked: Boolean = false) =
        prefs.saveLicenseSnapshot(expires, blocked, "", "", "", 72, 0, "", "T110", expires, true, "")

    private fun active(): Boolean { var a = false; instrumentation.runOnMainSync { a = License.active(prefs) }; return a }

    @Test fun noTrustedClockIsNeededAfterReboot() {
        license(now + 86_400_000)          // empty clock = just rebooted, no sync yet
        assertEquals(License.State.OK, License.state(prefs))
        assertTrue(active())
        assertEquals(1, License.daysLeft(prefs))
    }

    @Test fun baseLicenceStatesStillApply() {
        license(now - 1); assertEquals(License.State.EXPIRED, License.state(prefs))
        license(now + 86_400_000, blocked = true); assertEquals(License.State.EXPIRED, License.state(prefs))
        license(0); assertEquals(License.State.OFFLINE, License.state(prefs))
        license(now + 86_400_000)
        prefs.lastSyncOk = now - 73 * 3_600_000L; prefs.lastContact = 0
        assertEquals(License.State.OFFLINE, License.state(prefs))
        prefs.lastSyncOk = now + 3_600_000L
        assertEquals(License.State.CLOCK, License.state(prefs))
    }

    @Test fun expiryLeavesTheQueueAlone() {
        val queued = db.insertTxn("switch-off", "", 0.1, null, Status.QUEUED, "", "")
        val sending = db.insertTxn("switch-off-2", "", 0.1, null, Status.SENDING, "", "")
        license(1, blocked = true)
        assertFalse(active())
        assertEquals(Status.QUEUED, db.txn(queued)?.status)
        assertEquals(Status.SENDING, db.txn(sending)?.status)
        assertTrue(db.pendingExpiryReports("T110").isEmpty())
    }

    @Test fun syncRenewsWithoutTenantAndKeepsQueue() {
        license(1, blocked = true)
        val queued = db.insertTxn("switch-off-3", "", 0.1, null, Status.QUEUED, "", "")
        License.saveSync(prefs, JSONObject().put("expires", now + 86_400_000), now, true, "", "", 1000, 1)
        assertEquals(License.State.OK, License.state(prefs))
        assertEquals(Status.QUEUED, db.txn(queued)?.status)
        License.saveSync(prefs, null, now, false, "expired", "T110", 1000, 1)
        assertEquals(License.State.EXPIRED, License.state(prefs))
        assertEquals(Status.QUEUED, db.txn(queued)?.status)
    }

    @Test fun rowsAlreadyHeldForReviewStayWaiting() {
        val id = db.insertTxn("switch-off-4", "", 0.1, null, Status.WAITING, "held", "")
        db.writableDatabase.execSQL("INSERT INTO expiry_review(txn_id,note,unknown,legacy) VALUES(?,'held',0,0)", arrayOf<Any>(id))
        license(now + 86_400_000)
        assertTrue(active())
        db.update(id, Status.QUEUED, "Customer registered")
        assertEquals(Status.WAITING, db.txn(id)?.status)
        db.update(id, Status.QUEUED, "Approved by dealer")
        assertEquals(Status.QUEUED, db.txn(id)?.status)
    }

    private fun texts(v: View): List<String> = (if (v is TextView) listOf(v.text.toString()) else emptyList()) +
        (if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList())

    @Test fun payRentCannotBeOpenedFromLockScreenOrSheet() {
        prefs.deviceKey = ""
        prefs.token = "demo"               // debug demo account: routes work without a SIM
        prefs.setupDone = true
        prefs.appLock = false
        prefs.sessionEnds = 0
        prefs.autoUpdate = false
        prefs.lastUpdateCheck = now
        context.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).commit()
        prefs.rentPayJson = JSONObject().put("amount", 10.0).put("cycle", 1).put("routes", JSONArray().put(JSONObject()
            .put("id", "r").put("name", "Test").put("payOp", "Hormuud").put("to", "600000000").put("ussd", "*#06#").put("replies", ""))).toString()
        license(1, blocked = true)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { a ->
                a.refresh()
                val all = texts(a.window.decorView)
                assertTrue(all.toString(), all.any { it.contains("Pay XIRMO DATA directly") })
                assertFalse(all.any { it.contains("Pay rent $") })
                assertEquals(1, RentPay.routes(a, prefs).size)
                RentPay.openSheet(a)
            }
            instrumentation.waitForIdleSync()
            s.onActivity { a -> assertTrue("a sheet opened over the screen", a.hasWindowFocus()) }
            assertNull(QueueManager.current)
        }
    }
}
