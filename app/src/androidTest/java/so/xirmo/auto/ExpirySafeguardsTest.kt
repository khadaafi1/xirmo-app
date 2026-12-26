package so.xirmo.auto

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ExpirySafeguardsTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val tenant = "T110"

    @Before fun setup() {
        org.junit.Assume.assumeTrue("Needs -PexpiryStop=true", BuildConfig.EXPIRY_STOP)
        check(context.packageName.endsWith(".expirytest")) { "Tests require the isolated expiryTest application ID" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        db = Db.get(context)
        prefs = Prefs(context)
        prefs.serverUrl = "http://127.0.0.1:9"
        db.writableDatabase.delete("expiry_reports", null, null)
        db.writableDatabase.delete("expiry_commands", null, null)
        db.writableDatabase.delete("expiry_sending", null, null)
        db.writableDatabase.delete("expiry_legacy_queue", null, null)
        db.writableDatabase.delete("expiry_review", null, null)
        db.writableDatabase.delete("txns", null, null)
        db.writableDatabase.delete("expiry_txn_origin", null, null)
        db.setExpiryTenant(tenant, prefs.authBinding())
    }

    private fun save(expires: Long, blocked: Boolean, clock: String, previous: Long = expires) {
        prefs.saveLicenseSnapshot(expires, blocked, "", "", "", 72, 0, clock, tenant, previous, true, prefs.authBinding())
    }

    private fun row(id: String, status: String, note: String = ""): Long =
        db.insertTxn(id, "", 0.1, null, status, note, "")

    @Test fun expiredQueueNeverCancelsSendingOrReportsInterruptedRetry() {
        val queued = row("Pcommand", Status.QUEUED, "Portal: gacanta")
        val sending = row("sending", Status.SENDING)
        val retry = row("retry", Status.QUEUED, "↻ Retried automatically: a phone call interrupted the USSD")
        val local = row("local", Status.QUEUED)
        db.linkExpiryCommand(queued, tenant, "command")
        save(1, true, "")

        instrumentation.runOnMainSync { assertFalse(License.active(prefs)) }

        assertEquals(Status.WAITING, db.txn(queued)?.status)
        assertEquals(Status.SENDING, db.txn(sending)?.status)
        assertEquals(Status.WAITING, db.txn(retry)?.status)
        assertTrue(db.txn(retry)!!.note.contains("first attempt may have been sent"))
        assertEquals(Status.WAITING, db.txn(local)?.status)
        val reports = db.pendingExpiryReports(tenant)
        assertEquals(listOf("command"), reports.mapNotNull { it.commandId })
        assertEquals(1, reports.count { it.commandId == null })
        db.update(local, Status.QUEUED, "Customer registered (REG test)")
        assertEquals(Status.WAITING, db.txn(local)?.status)
        db.update(local, Status.QUEUED, "Approved by dealer")
        assertEquals(Status.QUEUED, db.txn(local)?.status)
    }

    @Test fun renewalAfterLapseClearsQueueBeforeUnlocking() {
        val now = 1_800_000_000_000L
        val id = row("Plapsed", Status.QUEUED, "Portal: gacanta")
        save(now - 1, false, "", now - 1)
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        assertTrue(boot >= 0)

        License.saveSync(prefs, JSONObject().put("expires", now + 60_000), now, true,
            "", tenant, SystemClock.elapsedRealtime(), boot)

        assertEquals(Status.WAITING, db.txn(id)?.status)
        assertTrue(License.active(prefs))
        assertEquals("lapsed", db.pendingExpiryReports(tenant).single().commandId)
    }

    @Test fun rebootInvalidatesTrustedClock() {
        val elapsed = SystemClock.elapsedRealtime()
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        save(2_000_000_000_000L, false, LicenseClock(1_800_000_000_000L, elapsed, boot + 1).toString())
        assertEquals(License.State.OFFLINE, License.state(prefs))
    }

    @Test fun changedCredentialsCannotUsePreviousCompanyBinding() {
        val now = 1_800_000_000_000L
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), boot).toString()
        prefs.saveLicenseSnapshot(now + 60_000, false, "", "", "", 72, 0, clock, tenant,
            now + 60_000, true, prefs.authBinding("old-session", "old-key"))
        assertEquals(License.State.OFFLINE, License.state(prefs))
        assertEquals("", prefs.boundTenant(prefs.authBinding()))
    }

    @Test fun credentialChangeClearsTenantUntilSync() {
        prefs.token = "session-a"
        val now = 1_800_000_000_000L
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), boot).toString()
        save(now + 60_000, false, clock)
        db.setExpiryTenant(tenant, prefs.authBinding())
        try {
            assertTrue(License.active(prefs))
            prefs.token = "session-b"
            assertEquals(License.State.OFFLINE, License.state(prefs))
            val id = row("new-account-pending", Status.WAITING)
            val origin = db.readableDatabase.rawQuery("SELECT tenant FROM expiry_txn_origin WHERE txn_id=?",
                arrayOf(id.toString())).use { it.moveToFirst(); it.getString(0) }
            assertEquals("", origin)
            License.saveSync(prefs, JSONObject().put("expires", now + 60_000), now, true,
                "", tenant, SystemClock.elapsedRealtime(), boot)
            val verified = db.readableDatabase.rawQuery("SELECT tenant FROM expiry_txn_origin WHERE txn_id=?",
                arrayOf(id.toString())).use { it.moveToFirst(); it.getString(0) }
            assertEquals(tenant, verified)
        } finally {
            prefs.token = ""
        }
    }

    @Test fun logoutKeepsTheVerifiedPhoneKeyActive() {
        prefs.token = "session"
        prefs.deviceKey = "test-key"
        val now = 1_800_000_000_000L
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        save(now + 60_000, false, LicenseClock(now, SystemClock.elapsedRealtime(), boot).toString())
        db.setExpiryTenant(tenant, prefs.authBinding())
        try {
            prefs.logout()
            assertTrue(License.active(prefs))
            assertEquals(tenant, prefs.boundTenant(prefs.authBinding()))
        } finally {
            prefs.deviceKey = ""
        }
    }

    @Test fun renewalBeforeExpiryKeepsQueuedItems() {
        val now = 1_800_000_000_000L
        val id = row("unexpired", Status.QUEUED)
        save(now + 60_000, false, "", now + 60_000)
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        License.saveSync(prefs, JSONObject().put("expires", now + 120_000), now, true,
            "", tenant, SystemClock.elapsedRealtime(), boot)
        assertEquals(Status.QUEUED, db.txn(id)?.status)
        assertTrue(db.pendingExpiryReports(tenant).isEmpty())
    }

    @Test fun missingTenantOnExpiredResponseStillStopsSending() {
        val now = 1_800_000_000_000L
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val elapsed = SystemClock.elapsedRealtime()
        save(now + 60_000, false, LicenseClock(now, elapsed, boot).toString())
        try {
            License.saveSync(prefs, null, now, false, "expired", "", elapsed, boot)
            fail("Missing tenant should fail")
        } catch (_: java.util.concurrent.ExecutionException) {
            assertEquals(License.State.EXPIRED, License.state(prefs))
        }
    }

    @Test fun expiryAcknowledgementsKeepOtherDeviceAndUnreturnedReports() {
        val ids = listOf("acked", "unknown", "other", "unreturned")
        ids.forEach {
            val id = row("P$it", Status.QUEUED, "Portal: gacanta")
            db.linkExpiryCommand(id, tenant, it)
        }
        instrumentation.runOnMainSync { db.holdExpiredQueue(null) }
        val reports = db.pendingExpiryReports(tenant)
        val response = JSONObject()
            .put("notSentAcked", JSONArray().put("acked"))
            .put("notSentUnknown", JSONArray().put("unknown"))
            .put("notSentOther", JSONArray().put("other"))
            .put("notSentRejected", JSONObject.NULL)
        SyncManager.processExpiryReply(context, db, tenant, reports, response)
        assertEquals(listOf("unreturned"), db.pendingExpiryReports(tenant).map { it.commandId })
        assertTrue(db.pendingExpiryReports("another-company").isEmpty())
    }

    @Test fun newQueuedCommandRetainsItsOriginalTenant() {
        val id = row("Pscoped", Status.QUEUED, "Portal: gacanta")
        db.linkExpiryCommand(id, tenant, "scoped")
        db.setExpiryTenant("other-company", prefs.authBinding())
        instrumentation.runOnMainSync { db.holdExpiredQueue(null) }
        assertEquals(listOf("scoped"), db.pendingExpiryReports(tenant).map { it.commandId })
        assertTrue(db.pendingExpiryReports("other-company").isEmpty())
    }

    @Test fun preUpgradeUnknownCompanyIsQuarantined() {
        val id = row("Plegacy", Status.QUEUED, "Portal: gacanta")
        db.writableDatabase.delete("expiry_txn_origin", "txn_id=?", arrayOf(id.toString()))
        db.writableDatabase.execSQL("INSERT INTO expiry_legacy_queue(txn_id, origin) VALUES (?,?)", arrayOf(id, "portal"))
        save(2_000_000_000_000L, false, "")
        instrumentation.runOnMainSync { License.active(prefs) }
        assertEquals(Status.WAITING, db.txn(id)?.status)
        assertEquals("From before the app update — company not known. Not sent automatically. Check, then send or reject by hand.", db.txn(id)?.note)
        assertEquals(LEGACY_UNKNOWN_NOTE, plainReason(LEGACY_UNKNOWN_NOTE))
        assertTrue(db.pendingExpiryReports(tenant).isEmpty())
        assertEquals(1, db.countUnknownExpiryReports())
        db.update(id, Status.QUEUED, "Customer registered (REG test)")
        assertEquals(Status.WAITING, db.txn(id)?.status)
        db.update(id, Status.QUEUED, "Portal: resent (retry)")
        assertEquals(Status.WAITING, db.txn(id)?.status)
        assertEquals(0, db.readableDatabase.rawQuery("SELECT COUNT(*) FROM expiry_txn_origin WHERE txn_id=?", arrayOf(id.toString())).use { it.moveToFirst(); it.getInt(0) })
        db.update(id, Status.REJECTED, "⌛ Cleared from Waiting")
        assertEquals(Status.WAITING, db.txn(id)?.status)
        db.update(id, Status.QUEUED, "Approved by dealer")
        assertEquals(Status.QUEUED, db.txn(id)?.status)
        assertTrue(db.isExpiryReviewBlockedForPortal(id))
        assertTrue(db.txnsUpdatedSinceExcludingUnknown(0).none { it.id == id })
        assertEquals(0, db.readableDatabase.rawQuery("SELECT COUNT(*) FROM expiry_txn_origin WHERE txn_id=?", arrayOf(id.toString())).use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun version10MigrationMovesUnknownQueueToWaiting() {
        val name = "expiry-migration-test.db"
        context.deleteDatabase(name)
        val fixture = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        fixture.execSQL("""CREATE TABLE txns(
            id INTEGER PRIMARY KEY AUTOINCREMENT, txid TEXT NOT NULL UNIQUE,
            phone TEXT NOT NULL, amount REAL NOT NULL, bundle_id INTEGER, status TEXT NOT NULL,
            note TEXT NOT NULL DEFAULT '', sms TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL,
            updated INTEGER NOT NULL, payer TEXT NOT NULL DEFAULT '', attempts INTEGER NOT NULL DEFAULT 0)""")
        fixture.execSQL("INSERT INTO txns(txid,phone,amount,status,note,created,updated) VALUES('Pold','',1,'QUEUED','Portal: gacanta',1,1)")
        fixture.execSQL("INSERT INTO txns(txid,phone,amount,status,note,created,updated) VALUES('started','',1,'SENDING','',1,1)")
        fixture.execSQL("INSERT INTO txns(txid,phone,amount,status,note,created,updated) VALUES('retry','',1,'QUEUED','↻ Retried automatically: a phone call interrupted the USSD',1,1)")
        fixture.version = 10
        fixture.close()
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(dbName: String) = baseContext.getDatabasePath(name)
            override fun openOrCreateDatabase(dbName: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                baseContext.openOrCreateDatabase(name, mode, factory)
            override fun openOrCreateDatabase(dbName: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                              errorHandler: DatabaseErrorHandler?) =
                baseContext.openOrCreateDatabase(name, mode, factory, errorHandler)
        }
        val constructor = Db::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
        val migrated = constructor.newInstance(isolated)
        try {
            assertEquals(2, migrated.holdUnknownLegacyQueue(null))
            assertEquals(Status.WAITING, migrated.txn(1)?.status)
            assertEquals("From before the app update — company not known. Not sent automatically. Check, then send or reject by hand.", migrated.txn(1)?.note)
            assertEquals(Status.SENDING, migrated.txn(2)?.status)
            assertEquals(Status.WAITING, migrated.txn(3)?.status)
            assertTrue(migrated.unknownExpiryWasInterrupted(3))
            assertTrue(migrated.previousExpiryNote(3).startsWith("↻ Retried automatically:"))
            assertEquals(2, migrated.countUnknownExpiryReports())
            assertTrue(migrated.pendingExpiryReports(tenant).isEmpty())
            assertTrue(migrated.txnsUpdatedSinceExcludingUnknown(0).isEmpty())
            migrated.resetStuckSending()
            assertEquals(Status.WAITING, migrated.txn(2)?.status)
            assertEquals(LEGACY_UNKNOWN_NOTE, migrated.txn(2)?.note)
            assertTrue(migrated.unknownExpiryWasInterrupted(2))
            assertEquals(3, migrated.countUnknownExpiryReports())
            assertTrue(migrated.txnsUpdatedSinceExcludingUnknown(0).isEmpty())
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun interruptedJobRequeuedAfterRenewalIsNotRetried() {
        val now = 1_800_000_000_000L
        val id = row("interrupted", Status.SENDING)
        save(now - 1, false, "", now - 1)
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        License.saveSync(prefs, JSONObject().put("expires", now + 60_000), now, true,
            "", tenant, SystemClock.elapsedRealtime(), boot)
        assertEquals(Status.SENDING, db.txn(id)?.status)
        db.update(id, Status.QUEUED, "↻ Retried automatically: a phone call interrupted the USSD")

        instrumentation.runOnMainSync { assertTrue(License.active(prefs)) }

        assertEquals(Status.WAITING, db.txn(id)?.status)
        assertTrue(db.pendingExpiryReports(tenant).isEmpty())
    }

    @Test fun expiredRentUsesEmulatorUssdWithoutPayment() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.READ_PHONE_STATE)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CALL_PHONE)
        var sims = SimHelper.sims(context)
        repeat(20) {
            if (sims.isNotEmpty()) return@repeat
            Thread.sleep(500)
            sims = SimHelper.sims(context)
        }
        assertTrue("The emulator did not expose a test SIM", sims.isNotEmpty())
        val sim = sims.first()
        val operator = sim.carrier.ifBlank { sim.display }
        check(operator.isNotBlank())
        prefs.pin = "0000"
        prefs.ussdMode = "silent"
        prefs.timeoutSec = 10
        save(1, true, "")
        val done = CountDownLatch(1)
        var error: String? = null
        var reply = ""
        var reachedUssd = false
        instrumentation.runOnMainSync {
            error = QueueManager.startRent(context, "*#06#", "", operator, "", 0.0) { _, message, _ ->
                reply = message
                done.countDown()
            }
            reachedUssd = QueueManager.current?.log?.contains("USSD qarsoon") == true
        }
        assertNull(error)
        assertTrue("The rent job did not reach the USSD request", reachedUssd)
        assertTrue("The emulator did not return a USSD result", done.await(20, TimeUnit.SECONDS))
        assertFalse("The rent USSD was not dialled: $reply", reply.contains("Not dialed"))
    }
}
