package so.xirmo.auto

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class LowBalanceResultTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private lateinit var prefs: Prefs

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        db = Db.get(context)
        prefs = Prefs(context)
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T110", 1, true, prefs.authBinding())
        prefs.lenientSuccess = true
    }

    private fun finish(kind: String, silent: Boolean, success: Boolean, reply: String): Txn {
        val id = db.insertTxn("test-low-${System.nanoTime()}", "", 0.1, null, Status.SENDING, "", "")
        val job = QueueManager.Job(id, ArrayDeque(), emptyList(), "", kind, "", silent)
        job.log.append("▸ response\n")
        val field = QueueManager::class.java.getDeclaredField("current").apply { isAccessible = true }
        instrumentation.runOnMainSync {
            check(QueueManager.current == null)
            field.set(null, job)
            QueueManager.finish(context, success, reply)
        }
        instrumentation.waitForIdleSync()
        return requireNotNull(db.txn(id))
    }

    @Test fun lowBalanceOverridesPopupSilentAndFallback() {
        for (silent in listOf(false, true)) {
            val reply = "Transaction failed: success haraaga xisaabtaada kuguma filna"
            val txn = finish("send", silent, true, reply)
            assertEquals(Status.WAITING, txn.status)
            assertTrue(txn.note.contains("Not enough balance"))
        }
        assertEquals(Status.WAITING, finish("send", false, false, "haraaga xisaabtaada kuguma filna").status)
        assertEquals(Status.WAITING, finish("refund", true, true, "sent: insufficient balance").status)
        assertEquals(Status.DONE, finish("send", true, true, "successfully sent; balance is sufficient").status)
        assertEquals(Status.DONE, finish("send", false, true, "successfully sent; haraagaagu waa ku filan").status)
    }

    @Test fun rentLowBalanceOverridesSuccess() {
        var result: Boolean? = null
        val current = QueueManager::class.java.getDeclaredField("current").apply { isAccessible = true }
        val callback = QueueManager::class.java.getDeclaredField("rentDone").apply { isAccessible = true }
        instrumentation.runOnMainSync {
            check(QueueManager.current == null)
            current.set(null, QueueManager.Job(0, ArrayDeque(), emptyList(), "", "rent", "", true))
            callback.set(null, { ok: Boolean, _: String, _: String -> result = ok })
            QueueManager.finish(context, true, "success haraaga xisaabtaada kuguma filna")
        }
        instrumentation.waitForIdleSync()
        assertEquals(false, result)
    }
}
