package so.xirmo.auto

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** "The sender and receiver numbers must be different" means nothing was sent. */
class SameNumberReplyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private val ids = mutableListOf<Long>()
    private val reply = "numberka diraha iyo loo diraha waa in ay kala duwanaadaan"   // as seen on T110

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        db = Db.get(context)
        Prefs(context).apply {
            serverUrl = "http://127.0.0.1:9"; deviceRole = "send"; userRole = "user"
            saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T110", 1, true, authBinding()); lenientSuccess = true
        }
    }

    @After fun cleanup() { ids.forEach { db.writableDatabase.delete("txns", "id=?", arrayOf(it.toString())) } }

    private fun finish(kind: String, message: String): Txn {
        val id = db.insertTxn("same-${System.nanoTime()}", "", 0.2, null, if (kind == "refund") Status.REFUNDING else Status.SENDING, "", "")
        check(id > 0); ids.add(id)
        val job = QueueManager.Job(id, ArrayDeque(), Prefs(context).successList(), "", kind)
        job.log.append("▸ menu\n")
        val current = QueueManager::class.java.getDeclaredField("current").apply { isAccessible = true }
        inst.runOnMainSync {
            check(QueueManager.current == null)
            current.set(null, job)
            // the same check UssdService makes before it calls finish
            QueueManager.finish(context, job.successWords.any { message.lowercase().contains(it) }, message)
        }
        inst.waitForIdleSync()
        return requireNotNull(db.txn(id))
    }

    @Test fun sendToTheSameNumberWaits() {
        for (r in listOf(reply, reply.uppercase(), "[-JEEB-] $reply.", reply.replace(" iyo ", "\niyo "))) {
            val t = finish("send", r)
            assertEquals(r, Status.WAITING, t.status)
            assertTrue(t.note, t.note.contains("NOT sent") && t.note.contains(r))
        }
    }
    @Test fun refundToTheSameNumberIsNotRefunded() = assertEquals(Status.WAITING, finish("refund", reply).status)
    @Test fun realJeebReplyIsStillSent() =
        assertEquals(Status.DONE, finish("send", "[-JEEB-] \$0.2 ayaad u dirtay Test(600000000),Tar: 26/12/2026 21:20:42:731 haraagaagu waa \$0.35.").status)
    @Test fun otherUnknownRepliesKeepTheOldRule() {
        for (r in listOf("numberka loo diraha waa 600000000", "diraha iyo loo diraha waa la helay", "Mahadsanid"))
            assertEquals(r, Status.DONE, finish("send", r).status)
    }
}
