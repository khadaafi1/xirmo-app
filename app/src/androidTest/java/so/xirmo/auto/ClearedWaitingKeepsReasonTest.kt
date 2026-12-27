package so.xirmo.auto

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Clearing the Waiting list keeps why a payment waited, and never says "not sent" when a USSD was tried. */
class ClearedWaitingKeepsReasonTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: Db
    private val ids = mutableListOf<Long>()
    private val old = System.currentTimeMillis() - 4 * 3_600_000L
    private val steps = "Failed or unconfirmed — read the reply:\nTimed out — no USSD response\n\n— USSD steps —\n☎ •••\n▸ Enter PIN"

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        db = Db.get(context)
        db.writableDatabase.delete("txns", "status=?", arrayOf(Status.WAITING))
    }
    @After fun cleanup() { ids.forEach { db.writableDatabase.delete("txns", "id=?", arrayOf(it.toString())) } }

    private fun waiting(note: String, attempts: Int = 0, updated: Long = old, amount: Double = 0.1, status: String = Status.WAITING): Long {
        val id = db.insertTxn("test-clear-${System.nanoTime()}", "600000111", amount, null, status, note, "")
        check(id > 0); ids.add(id)
        db.writableDatabase.execSQL("UPDATE txns SET updated=?, attempts=? WHERE id=?", arrayOf<Any>(updated, attempts, id))
        return id
    }

    @Test fun aTriedSendIsNeverCalledNotSent() {
        val tried = waiting(steps)
        val again = waiting("Balance is low", attempts = 1)
        val stopped = waiting("The app stopped while sending — check whether it was sent before resending")
        val refund = waiting("Refund stopped midway — check that the customer did not get the money before you Refund again")
        assertEquals(setOf(tried, again, stopped, refund), db.clearOldWaitingExceptExpiryReview(3).toSet())
        listOf(tried, again, stopped, refund).forEach {
            val t = db.txn(it)!!
            assertEquals(Status.REJECTED, t.status)
            assertFalse(t.note, t.note.contains("No bundle was sent"))
            assertTrue(t.note, t.note.contains("may have gone through"))
        }
        assertTrue(db.txn(tried)!!.note.endsWith("\n\n— earlier —\n$steps"))
    }

    @Test fun aSendThatWasNeverTriedKeepsItsReason() {
        val id = waiting("Received on SIM 2 (Test) • No bundle costs $0.10")
        db.clearOldWaitingExceptExpiryReview(3)
        val t = db.txn(id)!!
        assertTrue(t.note, t.note.startsWith("⌛ Cleared from Waiting: no decision in 3 h. No bundle was sent and the money was NOT refunded"))
        assertTrue(t.note, t.note.endsWith("— earlier —\nReceived on SIM 2 (Test) • No bundle costs $0.10"))
    }

    @Test fun clearingByHandKeepsTheReasonToo() {
        val tried = waiting(steps); val empty = waiting(""); val zero = waiting("SMS not fully understood", amount = 0.0)
        assertEquals(1, db.clearWaiting(true, "Dealer: waiting list cleared"))
        assertEquals("Dealer: waiting list cleared\n\n— earlier —\nSMS not fully understood", db.txn(zero)!!.note)
        assertEquals(Status.WAITING, db.txn(tried)!!.status)
        assertEquals(2, db.clearWaiting(false, "Dealer: waiting list cleared"))
        assertEquals("Dealer: waiting list cleared\n\n— earlier —\n$steps", db.txn(tried)!!.note)
        assertEquals("Dealer: waiting list cleared", db.txn(empty)!!.note)
    }

    @Test fun nothingElseIsCleared() {
        val fresh = waiting("new", updated = System.currentTimeMillis())
        val others = listOf(Status.QUEUED, Status.SENDING, Status.DONE, Status.REFUND_QUEUED).map { waiting("keep", status = it) }
        assertTrue(db.clearOldWaitingExceptExpiryReview(3).isEmpty())
        assertTrue(db.clearOldWaitingExceptExpiryReview(0).isEmpty())
        assertEquals("new", db.txn(fresh)!!.note)
        others.forEach { assertEquals("keep", db.txn(it)!!.note); assertEquals(old, db.txn(it)!!.updated) }
    }
}
