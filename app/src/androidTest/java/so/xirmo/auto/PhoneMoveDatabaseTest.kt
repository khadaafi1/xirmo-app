package so.xirmo.auto

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PhoneMoveDatabaseTest {
    private lateinit var context: Context
    private lateinit var name: String
    private var db: Db? = null

    @Before
    fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "phone-move-test-${UUID.randomUUID()}"
        context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("$prefix-$name", mode)
        }
        name = "$prefix.db"
    }

    @After
    fun tearDown() {
        db?.close()
        context.deleteDatabase(name)
    }

    private fun open(): Db = Db(context, name).also { db = it }

    private fun insert(sql: SQLiteDatabase, id: Int, status: String = Status.DONE, synced: Int = 0) {
        sql.execSQL("""INSERT INTO txns(txid,phone,amount,status,created,updated,synced_revision)
            VALUES(?,?,?,?,?,?,?)""", arrayOf("test-$id", "710000111", 1.0, status, 100L, 100L, synced))
    }

    @Test
    fun sameTimestampBeyondBatchIsNotLost() {
        val store = open()
        val sql = store.writableDatabase
        repeat(151) { insert(sql, it) }
        val batch = store.unsyncedTxns()
        assertEquals(150, batch.size)
        store.acknowledgeTxns(batch)
        assertEquals(1, store.pendingPhoneData("company-a").sends)
        assertEquals(1, store.unsyncedTxns().size)
    }

    @Test
    fun modificationDuringSyncRemainsPendingEvenWithSameTimestamp() {
        val store = open()
        insert(store.writableDatabase, 1)
        val sent = store.unsyncedTxns()
        store.writableDatabase.execSQL("UPDATE txns SET note='changed',updated=100 WHERE id=?", arrayOf(sent.single().id))
        assertEquals(101L, store.txn(sent.single().id)?.updated)
        store.acknowledgeTxns(sent)
        assertEquals(1, store.pendingPhoneData("company-a").sends)
        store.acknowledgeTxns(store.unsyncedTxns())
        assertEquals(0, store.pendingPhoneData("company-a").sends)
    }

    @Test
    fun countsUnacknowledgedAndOtherCompanyReportsWithoutMovingThem() {
        val store = open()
        val sql = store.writableDatabase
        insert(sql, 1, Status.QUEUED)
        sql.execSQL("INSERT INTO license_commands VALUES('company-a','one',1,'NOT_SENT',1)")
        sql.execSQL("INSERT INTO license_commands VALUES('company-a','two',1,'NOT_SENT',2)")
        sql.execSQL("INSERT INTO license_commands VALUES('company-b','three',1,'NOT_SENT',1)")
        sql.execSQL("INSERT INTO license_audit(scope,txn_id,details,created) VALUES('company-b',1,'test',100)")
        var counts = store.pendingPhoneData("company-a")
        assertEquals(1, counts.sends)
        assertEquals(4, counts.reports)
        assertEquals(3, counts.reviewReports)
        assertEquals(1, counts.queued)
        store.acknowledgeNotSent("company-a", listOf("one"))
        counts = store.pendingPhoneData("company-a")
        assertEquals(3, counts.reports)
        assertEquals(3, counts.reviewReports)
    }

    @Test
    fun countsPendingChangesAndRejectsUnreadableState() {
        val store = open()
        val prefs = Prefs(context)
        prefs.pendingCustomerOps = "[{},{}]"
        prefs.pendingBundleOps = "[{}]"
        prefs.pendingAcks = "one,two"
        assertEquals(5, PhoneMove.counts(prefs, store).other)
        prefs.pendingBundleOps = "not-json"
        assertThrows(org.json.JSONException::class.java) { PhoneMove.counts(prefs, store) }
    }

    @Test
    fun upgradeUsesExistingWatermarkAndTracksLaterChanges() {
        Prefs(context).lastPushAt = 100
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sql ->
            sql.execSQL("""CREATE TABLE txns(id INTEGER PRIMARY KEY AUTOINCREMENT,txid TEXT NOT NULL UNIQUE,
                phone TEXT NOT NULL,amount REAL NOT NULL,bundle_id INTEGER,status TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '',sms TEXT NOT NULL DEFAULT '',created INTEGER NOT NULL,
                updated INTEGER NOT NULL,payer TEXT NOT NULL DEFAULT '',attempts INTEGER NOT NULL DEFAULT 0,
                queued_at INTEGER NOT NULL DEFAULT 0,queue_origin TEXT NOT NULL DEFAULT '')""")
            sql.execSQL("INSERT INTO txns(txid,phone,amount,status,created,updated) VALUES('old','710000111',1,'DONE',50,100)")
            sql.execSQL("INSERT INTO txns(txid,phone,amount,status,created,updated) VALUES('new','710000111',1,'DONE',50,101)")
            sql.version = 17
        }
        val sql = open().writableDatabase
        sql.rawQuery("SELECT sync_revision,synced_revision FROM txns ORDER BY id", null).use { c ->
            c.moveToFirst()
            assertEquals(1, c.getInt(0))
            assertEquals(1, c.getInt(1))
            c.moveToNext()
            assertEquals(1, c.getInt(0))
            assertEquals(0, c.getInt(1))
        }
        sql.execSQL("UPDATE txns SET note='changed',updated=100 WHERE txid='old'")
        sql.rawQuery("SELECT sync_revision,synced_revision FROM txns WHERE txid='old'", null).use { c ->
            c.moveToFirst()
            assertEquals(2, c.getInt(0))
            assertEquals(1, c.getInt(1))
        }
    }
}
