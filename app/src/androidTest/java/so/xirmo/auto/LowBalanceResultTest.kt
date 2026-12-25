package so.xirmo.auto

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class LowBalanceResultTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val ids = mutableListOf<Long>()
    private val reason = "💰 Not enough balance — top up the SIM, then resend."

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        db = Db.get(context)
        prefs = Prefs(context)
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.deviceRole = "send"
        prefs.userRole = "user"
        prefs.senders = "192,Hormuud"
        prefs.saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T110", 1, true, prefs.authBinding())
        prefs.lenientSuccess = true
    }

    @After fun cleanup() {
        ids.forEach { db.writableDatabase.delete("txns", "id=?", arrayOf(it.toString())) }
    }

    private fun finish(kind: String, silent: Boolean, success: Boolean, reply: String, phone: String = ""): Txn {
        val status = if (kind == "refund") Status.REFUNDING else Status.SENDING
        val id = db.insertTxn("test-low-${System.nanoTime()}", phone, 0.1, null, status, "", "")
        check(id > 0)
        ids.add(id)
        val job = QueueManager.Job(id, ArrayDeque(), emptyList(), "", kind, "", silent)
        job.log.append("▸ response\n")
        val current = QueueManager::class.java.getDeclaredField("current").apply { isAccessible = true }
        instrumentation.runOnMainSync {
            check(QueueManager.current == null)
            current.set(null, job)
            QueueManager.finish(context, success, reply)
        }
        instrumentation.waitForIdleSync()
        return requireNotNull(db.txn(id))
    }

    @Test fun lowBalanceRepliesWaitForManualDecision() {
        val replies = listOf(
            "success; insufficient balance",
            "success; balance is insufficient",
            "success; not enough funds",
            "success; credit not enough",
            "success; insufficient money",
            "success; haraaga xisaabtaada kuguma filna",
            "success; haraaga kuma filna",
            "success; haraagaagu waa yar",
            "success; lacagta xisaabta ma filna",
            "success; balance is low",
            "success; low balance"
        )
        for (silent in listOf(false, true)) {
            for (reply in replies) {
                val txn = finish("send", silent, true, reply)
                assertEquals(reply, Status.WAITING, txn.status)
                assertTrue(reply, txn.note.startsWith(reason))
            }
        }
        val fallback = finish("send", false, false, "haraaga xisaabtaada kuguma filna")
        assertEquals(Status.WAITING, fallback.status)
        assertTrue(fallback.note.startsWith(reason))
    }

    @Test fun recordedOperatorLowBalanceReplyWaits() {
        val reply = "Haraaga xisaabtaadu kuguma filna."
        for (silent in listOf(false, true)) {
            for (success in listOf(false, true)) {
                val txn = finish("send", silent, success, reply)
                assertEquals(Status.WAITING, txn.status)
                assertTrue(txn.note.startsWith(reason))
            }
        }
    }

    @Test fun sixBaselineSuccessCasesAndUnrelatedWordsRemainSent() {
        val replies = listOf("successfully sent; balance is sufficient", "successfully sent; haraagaagu waa ku filan")
        for (silent in listOf(false, true)) {
            for (reply in replies) assertEquals(Status.DONE, finish("send", silent, true, reply).status)
        }
        assertEquals(Status.DONE, finish("send", false, false, "successfully sent").status)
        assertEquals(Status.DONE, finish("send", true, false, "successfully sent").status)
        for (reply in listOf("successfully sent; not enough time to read receipt",
            "successfully sent; insufficient history permissions",
            "successfully sent; not enough", "successfully sent; insufficient",
            "successfully sent; balance" + ".".repeat(26) + "insufficient")) {
            assertEquals(reply, Status.DONE, finish("send", false, true, reply).status)
        }
    }

    @Test fun balanceWordsWithinTwentyFiveCharactersMatch() {
        assertEquals(Status.WAITING, finish("send", false, true,
            "balance" + ".".repeat(25) + "insufficient").status)
    }

    @Test fun refundLowBalanceWaitsInsteadOfRefunded() {
        val txn = finish("refund", true, true, "sent: insufficient balance")
        assertEquals(Status.WAITING, txn.status)
        assertTrue(txn.note.startsWith(reason))
    }

    @Test fun rentResultsKeepBaseBehavior() {
        val current = QueueManager::class.java.getDeclaredField("current").apply { isAccessible = true }
        val callback = QueueManager::class.java.getDeclaredField("rentDone").apply { isAccessible = true }
        fun rent(success: Boolean, reply: String): Boolean? {
            var result: Boolean? = null
            instrumentation.runOnMainSync {
                check(QueueManager.current == null)
                val job = QueueManager.Job(0, ArrayDeque(), emptyList(), "", "rent", "", true)
                job.log.append("▸ response\n")
                current.set(null, job)
                callback.set(null, { ok: Boolean, _: String, _: String -> result = ok })
                QueueManager.finish(context, success, reply)
            }
            instrumentation.waitForIdleSync()
            return result
        }
        assertEquals(true, rent(true, "success: insufficient balance"))
        assertEquals(false, rent(false, "insufficient balance"))
        assertEquals(true, rent(false, "successfully sent"))
    }

    @Test fun existingConfirmationSmsCanChangeWaitingToSent() {
        val phone = "9" + (System.nanoTime() % 100_000_000L).toString().padStart(8, '0')
        val txn = finish("send", false, true, "haraaga xisaabtaada kuguma filna", phone)
        assertEquals(Status.WAITING, txn.status)
        val body = "Bundle successfully sent to $phone"
        Incoming.handle(context, "252700999999", body)
        assertEquals(Status.WAITING, db.txn(txn.id)?.status)
        Incoming.handle(context, "Hormuud", body)
        assertEquals(Status.DONE, db.txn(txn.id)?.status)
    }
}
