package so.xirmo.auto

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** An operator SMS confirms only the send it belongs to. */
class SmsConfirmsOwnSendTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private val ids = mutableListOf<Long>()
    private val current = QueueManager::class.java.getDeclaredField("current").apply { isAccessible = true }
    private val timedOut = "Timed out — no USSD response"

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        db = Db.get(context)
        Prefs(context).apply {
            serverUrl = "http://127.0.0.1:9"; deviceRole = "send"; userRole = "user"; senders = "192,Hormuud"
            saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T110", 1, true, authBinding()); lenientSuccess = true
        }
        inst.runOnMainSync { check(QueueManager.current == null) }
    }

    @After fun cleanup() {
        inst.runOnMainSync { current.set(null, null) }
        ids.forEach { db.writableDatabase.delete("txns", "id=?", arrayOf(it.toString())) }
    }

    private fun phone() = "9" + (System.nanoTime() % 100_000_000L).toString().padStart(8, '0')
    private fun row(phone: String, amount: Double, status: String, note: String = "") =
        db.insertTxn("own-${System.nanoTime()}", phone, amount, null, status, note, "").also { check(it > 0); ids.add(it) }

    private fun sending(phone: String, amount: Double): Long {
        val id = row(phone, amount, Status.SENDING)
        val job = QueueManager.Job(id, ArrayDeque(), emptyList(), "", "send")
        job.log.append("▸ menu\n")
        inst.runOnMainSync { current.set(null, job) }
        Thread.sleep(5)
        return id
    }
    private fun end(reply: String) { inst.runOnMainSync { QueueManager.finish(context, false, reply) }; inst.waitForIdleSync() }
    private fun sms(phone: String, amount: String, at: Long = System.currentTimeMillis()) =
        Incoming.handle(context, "Hormuud", "$amount ayaad u dirtay Test(252$phone), Haraagaagu waa \$5", "", at)
    private fun status(id: Long) = db.txn(id)!!.status

    @Test fun ownSmsDuringTheSendStillConfirmsATimeout() {
        val p = phone(); val id = sending(p, 0.1); sms(p, "\$0.1"); end(timedOut)
        assertEquals(Status.DONE, status(id))
    }
    @Test fun ownSmsAfterATimeoutStillConfirms() {
        val p = phone(); val id = sending(p, 0.1); end(timedOut)
        assertEquals(Status.WAITING, status(id)); sms(p, "\$0.1"); assertEquals(Status.DONE, status(id))
    }
    @Test fun smsForAnotherAmountDoesNotConfirm() {
        val p = phone(); val id = sending(p, 0.3); sms(p, "\$0.1"); end(timedOut)
        assertEquals(Status.WAITING, status(id)); sms(p, "\$0.1"); assertEquals(Status.WAITING, status(id))
    }
    @Test fun smsForAnotherNumberDoesNotConfirm() {
        val p = phone(); val id = sending(p, 0.1); sms("611111111", "\$0.1"); end(timedOut)
        assertEquals(Status.WAITING, status(id))
    }
    @Test fun smsWithoutANumberDoesNotConfirm() {
        val id = sending(phone(), 0.1); end(timedOut)
        Incoming.handle(context, "Hormuud", "\$0.1 ayaad u dirtay Test")
        assertEquals(Status.WAITING, status(id))
    }
    @Test fun smsThatArrivedBeforeTheSendDoesNotConfirm() {
        val p = phone(); val before = System.currentTimeMillis() - 5_000; val id = sending(p, 0.1)
        sms(p, "\$0.1", before); end(timedOut)
        assertEquals(Status.WAITING, status(id))
    }
    @Test fun anEarlierSendsSmsDoesNotConfirmTheNextSend() {
        val p = phone(); val a = sending(p, 0.1); end(timedOut); sms(p, "\$0.1"); assertEquals(Status.DONE, status(a))
        val b = sending(p, 0.1); end(timedOut)
        assertEquals(Status.WAITING, status(b))
    }
    @Test fun oneSmsNeverConfirmsTwoSends() {
        val p = phone(); val a = sending(p, 0.1); end(timedOut); val b = sending(p, 0.1); sms(p, "\$0.1"); end(timedOut)
        assertEquals(Status.WAITING, status(a)); assertEquals(Status.WAITING, status(b))
    }
    @Test fun cancelledSendIsNeverConfirmed() {
        val p = phone(); val id = sending(p, 0.1); sms(p, "\$0.1")
        QueueManager.cancel(context); inst.waitForIdleSync()
        assertEquals(Status.WAITING, status(id)); sms(p, "\$0.1"); assertEquals(Status.WAITING, status(id))
    }
    @Test fun failedRefundIsNotMarkedSent() {
        val p = phone(); val id = row(p, 0.1, Status.WAITING, "Refund not confirmed\n\n— USSD steps —\n↩ *712#\n")
        sms(p, "\$0.1"); assertEquals(Status.WAITING, status(id))
    }
    @Test fun amountAndSizeRules() {
        fun fits(body: String, name: String = "1GB") = Incoming.fitsSend(body, "615000111", listOf(1.0, 1.0, 0.8), name)
        assertEquals(true, fits("1GB sent to 252615000111"))
        assertEquals(true, fits("1024MB sent to 615000111, balance \$16.18"))
        assertEquals(true, fits("\$0.80 sent to 615000111"))
        assertEquals(false, fits("5GB sent to 615000111"))
        assertEquals(false, fits("\$2 sent to 615000111"))
        assertEquals(true, fits("\$1 sent to 615000111", "Jeeb"))
    }
}
