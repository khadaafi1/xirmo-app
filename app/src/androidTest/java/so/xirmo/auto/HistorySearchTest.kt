package so.xirmo.auto

import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class HistorySearchTest {
    @Test fun searchesAllHistoryWithoutChangingTransactions() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        check(context.packageName.endsWith(".expirytest")) { "Tests require the isolated expiryTest application ID" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        val db = Db.get(context)
        val prefix = "history-${UUID.randomUUID()}"
        db.saveBundle(Xirmo(0, "$prefix bundle", 0.1, "", "", true))
        val bundleId = db.bundles().single { it.name == "$prefix bundle" }.id
        val ids = mutableListOf<Long>()
        try {
            val older = db.insertTxn("$prefix-OLD", "000000987", 0.1, bundleId, Status.DONE, "", "", "000000654")
            ids.add(older)
            val newer = db.insertTxn("$prefix-NEW", "000000123", 0.2, null, Status.WAITING, "", "")
            ids.add(newer)
            val before = ids.map { db.txn(it) }

            assertEquals(listOf(older), db.searchTxns("$prefix-old", limit = 1).map { it.id })
            assertEquals(listOf(older), db.searchTxns("000000987").map { it.id })
            assertEquals(listOf(older), db.searchTxns("000000654").map { it.id })
            assertEquals(listOf(older), db.searchTxns("$prefix BUNDLE").map { it.id })
            assertEquals(listOf(newer), db.searchTxns(prefix, listOf(Status.WAITING)).map { it.id })
            assertEquals(listOf(older), db.searchTxns(prefix, listOf(Status.SENDING, Status.DONE)).map { it.id })
            assertTrue(db.searchTxns("$prefix%").isEmpty())
            assertTrue(db.searchTxns("$prefix' OR 1=1 --").isEmpty())
            assertEquals(before, ids.map { db.txn(it) })
        } finally {
            ids.forEach { db.writableDatabase.delete("txns", "id=?", arrayOf(it.toString())) }
            db.writableDatabase.delete("bundles", "id=?", arrayOf(bundleId.toString()))
        }
    }
}
