package so.xirmo.auto

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlin.math.abs

/** Xirmo (bundle): lacagta (price) + sida USSD-ga loogu diro. */
data class Xirmo(
    val id: Long,
    val name: String,
    val price: Double,
    /** Code-ka la garaacayo, tusaale: *707#  (waxaa la isticmaali karaa {phone} {pin} {amount}) */
    val ussd: String,
    /** Jawaabaha popup kasta, kala saar "|". Tusaale: 1|{phone}|{pin} */
    val replies: String,
    val active: Boolean,
    /** Shirkadda xirmada (tusaale "Somtel") → USSD-ga waxaa lagu dirayaa SIM-kaas. Madhan = SIM default. */
    val operator: String = "",
    /** Qiimaha aad ku iibsato (faa'iidada = price - cost) */
    val cost: Double = 0.0
)

data class Txn(
    val id: Long,
    val txid: String,
    val phone: String,
    val amount: Double,
    val bundleId: Long?,
    val status: String,
    val note: String,
    val sms: String,
    val created: Long,
    val updated: Long,
    /** Number-ka lacagta soo diray (EVC…) — lacag celinta halkan ayay ku noqotaa */
    val payer: String = "",
    /** Imisa jeer ayaa xirmada loo isku dayay */
    val attempts: Int = 0
)

data class IncomingSms(
    val id: Long,
    val address: String,
    val body: String,
    val subscriptionId: Int
)

object Status {
    const val QUEUED = "QUEUED"     // safka ku jira, automatic ayaa loo diri doonaa
    const val PROCESSING = "PROCESSING"
    const val SENDING = "SENDING"   // hadda ayaa la dirayaa
    const val DONE = "DONE"         // waa la diray
    const val UNKNOWN = "UNKNOWN"
    const val WAITING = "WAITING"   // dealer-ka ayaa go'aan ka gaaraya
    const val REJECTED = "REJECTED" // dealer-ku wuu celiyay
    const val REFUND_QUEUED = "REFUND_QUEUED" // lacag celin ayaa safka ku jirta
    const val REFUNDING = "REFUNDING"         // lacagta hadda ayaa la celinayaa (USSD)
    const val REFUNDED = "REFUNDED"           // lacagta macmiilka waa loo celiyay
    const val FORWARD = "FORWARD"   // taleefankan wuu qaataa oo keliya → portal-ka ayaa u gudbinaya taleefanka dira

    /** Taleefanka "qaata oo keliya" xirmo ma diro — dalabka wuu gudbiyaa. */
    fun sendStatus(prefs: Prefs) = if (prefs.deviceRole == "receive") FORWARD else QUEUED

    fun label(s: String) = when (s) {
        QUEUED -> "Safka ku jira"
        PROCESSING -> "Processing"
        SENDING -> "Sending"
        DONE -> "Sent ✅"
        UNKNOWN -> "Unknown — review"
        WAITING -> "Sugaya dealer ⏳"
        REJECTED -> "Rejected ❌"
        else -> s
    }
}

/** Hal saf = hal number lacag. Macmiil (custId) wuxuu yeelan karaa numbaro lacag oo badan → hal number data. */
data class Customer(
    val payPhone: String, val dataPhone: String, val name: String,
    val bundleId: Long? = null, val custId: String = "",
    /** active | inactive | blocked — kaliya "active" ayaa automatic loo diraa */
    val status: String = "active",
    /** Several bundles, one per price: the amount they send picks one (e.g. $0.50 → 1GB, $1 → 3 days). */
    val bundleIds: List<Long> = listOfNotNull(bundleId),
    /** Special prices set by the admin: bundleId → (price they pay, reason). */
    val prices: Map<Long, Pair<Double, String>> = emptyMap()
) {
    /** What this customer pays for this bundle. */
    fun priceOf(b: Xirmo): Double = prices[b.id]?.first ?: b.price
    val key: String get() = custId.ifBlank { "p:$payPhone" }
    /** All the customer's bundles (old rows only have bundleId). */
    val allBundles: List<Long> get() = bundleIds.ifEmpty { listOfNotNull(bundleId) }
}

/** Macmiil oo dhan (numbarada lacagta oo la isku geeyay). */
data class CustomerGroup(val key: String, val custId: String, val name: String, val dataPhone: String,
                         val bundleId: Long?, val payPhones: List<String>, val status: String = "active",
                         val bundleIds: List<Long> = listOfNotNull(bundleId),
                         val prices: Map<Long, Pair<Double, String>> = emptyMap()) {
    fun priceOf(b: Xirmo): Double = prices[b.id]?.first ?: b.price
}

/** {"13":{"p":9,"r":"Family"}} ⇄ map */
fun pricesFromJson(s: String?): Map<Long, Pair<Double, String>> = try {
    val o = org.json.JSONObject(s ?: "")
    o.keys().asSequence().mapNotNull { k -> val v = o.optJSONObject(k) ?: return@mapNotNull null
        val id = k.toLongOrNull() ?: return@mapNotNull null; val p = v.optDouble("p", 0.0)
        if (p > 0) id to (p to v.optString("r")) else null }.toMap()
} catch (e: Exception) { emptyMap() }
fun pricesToJson(m: Map<Long, Pair<Double, String>>): org.json.JSONObject = org.json.JSONObject().apply {
    m.forEach { (id, v) -> put(id.toString(), org.json.JSONObject().put("p", v.first).put("r", v.second)) }
}

internal const val LEGACY_UNKNOWN_NOTE =
    "From before the app update — company not known. Not sent automatically. Check, then send or reject by hand."

class Db private constructor(private val appCtx: Context) : SQLiteOpenHelper(appCtx, "xirmo.db", null, 11) {

    class HistoricalBundleConflictException : IllegalStateException(
        "A bundle used by existing payment history has different details in this backup."
    )

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db =
            inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE bundles(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL, price REAL NOT NULL,
                ussd TEXT NOT NULL, replies TEXT NOT NULL,
                active INTEGER NOT NULL DEFAULT 1, operator TEXT NOT NULL DEFAULT '', cost REAL NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE txns(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                txid TEXT NOT NULL UNIQUE,
                phone TEXT NOT NULL, amount REAL NOT NULL,
                bundle_id INTEGER, status TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '', sms TEXT NOT NULL DEFAULT '',
                created INTEGER NOT NULL, updated INTEGER NOT NULL,
                payer TEXT NOT NULL DEFAULT '', attempts INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE INDEX idx_txn_status ON txns(status)")
        createCustomers(db)
        createIncomingSms(db)
        createExpiryTables(db)
    }

    /** Same as 2.9.5: this version does not use them, but a phone must keep them for the versions after this one. */
    private fun createExpiryTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_commands(txn_id INTEGER PRIMARY KEY, tenant TEXT NOT NULL, command_id TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_reports(id INTEGER PRIMARY KEY AUTOINCREMENT, tenant TEXT NOT NULL, command_id TEXT, details TEXT NOT NULL, created INTEGER NOT NULL, state INTEGER NOT NULL DEFAULT 0, rejected_login INTEGER NOT NULL DEFAULT 0, UNIQUE(tenant, command_id))")
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_sending(txn_id INTEGER PRIMARY KEY)")
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_legacy_queue(txn_id INTEGER PRIMARY KEY, queued_at INTEGER, origin TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_review(txn_id INTEGER PRIMARY KEY, note TEXT NOT NULL, previous_note TEXT NOT NULL DEFAULT '', unknown INTEGER NOT NULL, legacy INTEGER NOT NULL, resolved INTEGER NOT NULL DEFAULT 0, interrupted INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_context(id INTEGER PRIMARY KEY, tenant TEXT NOT NULL, auth_binding TEXT NOT NULL)")
        db.execSQL("INSERT OR IGNORE INTO expiry_context(id,tenant,auth_binding) VALUES(1,'','')")
        db.execSQL("CREATE TABLE IF NOT EXISTS expiry_txn_origin(txn_id INTEGER PRIMARY KEY, tenant TEXT NOT NULL, command_id TEXT, auth_binding TEXT NOT NULL)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS expiry_origin_insert AFTER INSERT ON txns
            BEGIN INSERT INTO expiry_txn_origin(txn_id,tenant,command_id,auth_binding)
            SELECT NEW.id,tenant,NULL,auth_binding FROM expiry_context WHERE id=1; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS expiry_origin_requeue AFTER UPDATE OF status ON txns
            WHEN OLD.status<>'QUEUED' AND NEW.status='QUEUED'
            AND NOT EXISTS(SELECT 1 FROM expiry_review WHERE txn_id=NEW.id AND (resolved=0 OR unknown=1))
            BEGIN INSERT OR REPLACE INTO expiry_txn_origin(txn_id,tenant,command_id,auth_binding)
            SELECT NEW.id,tenant,NULL,auth_binding FROM expiry_context WHERE id=1; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS expiry_legacy_dequeue AFTER UPDATE OF status ON txns
            WHEN OLD.status='QUEUED' AND NEW.status<>'QUEUED'
            BEGIN DELETE FROM expiry_legacy_queue WHERE txn_id=OLD.id; END""")
        val manualDecision = """(NEW.status IN ('QUEUED','FORWARD') AND
            (NEW.note LIKE 'Approved by dealer%' OR NEW.note LIKE 'Dealer: resent%')) OR
            (NEW.status='REJECTED' AND NEW.note LIKE 'Rejected by dealer%') OR
            (NEW.status='REFUND_QUEUED' AND NEW.note='Dealer: refund')"""
        val reviewNote = "(SELECT note FROM expiry_review WHERE txn_id=NEW.id)"
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS expiry_review_hold AFTER UPDATE ON txns
            WHEN EXISTS(SELECT 1 FROM expiry_review WHERE txn_id=NEW.id AND resolved=0)
            AND NOT ($manualDecision) AND (NEW.status<>'WAITING' OR NEW.note<>$reviewNote)
            BEGIN UPDATE txns SET status='WAITING',note=$reviewNote WHERE id=NEW.id; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS expiry_review_resolve AFTER UPDATE ON txns
            WHEN EXISTS(SELECT 1 FROM expiry_review WHERE txn_id=NEW.id AND resolved=0) AND ($manualDecision)
            BEGIN UPDATE expiry_review SET resolved=1 WHERE txn_id=NEW.id; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS expiry_legacy_sending_stopped AFTER UPDATE OF status ON txns
            WHEN OLD.status='SENDING' AND NEW.status='WAITING'
            AND EXISTS(SELECT 1 FROM expiry_legacy_queue WHERE txn_id=NEW.id)
            BEGIN
                INSERT OR IGNORE INTO expiry_review(txn_id,note,previous_note,unknown,legacy,interrupted)
                    VALUES(NEW.id,'$LEGACY_UNKNOWN_NOTE',OLD.note,1,1,1);
                UPDATE txns SET note='$LEGACY_UNKNOWN_NOTE' WHERE id=NEW.id;
                DELETE FROM expiry_legacy_queue WHERE txn_id=NEW.id;
            END""")
    }

    private fun createIncomingSms(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS incoming_sms(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                fingerprint TEXT NOT NULL UNIQUE,
                address TEXT NOT NULL,
                body TEXT NOT NULL,
                subscription_id INTEGER NOT NULL DEFAULT -1,
                status TEXT NOT NULL DEFAULT 'PENDING',
                created INTEGER NOT NULL,
                updated INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_incoming_sms_status ON incoming_sms(status, id)")
    }

    private fun createCustomers(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS customers(pay_phone TEXT PRIMARY KEY, data_phone TEXT NOT NULL, name TEXT NOT NULL DEFAULT '', " +
            "bundle_id INTEGER, cust_id TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'active', bundle_ids TEXT NOT NULL DEFAULT '', prices TEXT NOT NULL DEFAULT '')")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createCustomers(db)
        if (oldVersion < 3) db.execSQL("ALTER TABLE bundles ADD COLUMN operator TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 4) db.execSQL("ALTER TABLE bundles ADD COLUMN cost REAL NOT NULL DEFAULT 0")
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE txns ADD COLUMN payer TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE txns ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 6) {
            val cols = db.rawQuery("PRAGMA table_info(customers)", null).use { c ->
                val out = HashSet<String>(); while (c.moveToNext()) out.add(c.getString(1)); out }
            if ("bundle_id" !in cols) db.execSQL("ALTER TABLE customers ADD COLUMN bundle_id INTEGER")
            if ("cust_id" !in cols) db.execSQL("ALTER TABLE customers ADD COLUMN cust_id TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 7) {
            val cols = db.rawQuery("PRAGMA table_info(customers)", null).use { c ->
                val out = HashSet<String>(); while (c.moveToNext()) out.add(c.getString(1)); out }
            if ("status" !in cols) db.execSQL("ALTER TABLE customers ADD COLUMN status TEXT NOT NULL DEFAULT 'active'")
        }
        if (oldVersion < 8) {
            val cols = db.rawQuery("PRAGMA table_info(customers)", null).use { c ->
                val out = HashSet<String>(); while (c.moveToNext()) out.add(c.getString(1)); out }
            if ("bundle_ids" !in cols) db.execSQL("ALTER TABLE customers ADD COLUMN bundle_ids TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE customers SET bundle_ids=CAST(bundle_id AS TEXT) WHERE bundle_id IS NOT NULL AND bundle_ids=''")
        }
        if (oldVersion < 9) {
            val cols = db.rawQuery("PRAGMA table_info(customers)", null).use { c ->
                val out = HashSet<String>(); while (c.moveToNext()) out.add(c.getString(1)); out }
            if ("prices" !in cols) db.execSQL("ALTER TABLE customers ADD COLUMN prices TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 10) createIncomingSms(db)
        if (oldVersion < 11) {
            createExpiryTables(db)
            db.execSQL("INSERT INTO expiry_legacy_queue(txn_id,origin) SELECT id, CASE WHEN (txid LIKE 'P%' AND note LIKE 'Portal: gacanta%') OR (txid LIKE 'B%' AND note LIKE '🎁 Bonus%') THEN 'portal' ELSE 'legacy' END FROM txns WHERE status IN ('QUEUED','SENDING')")
        }
    }

    fun storeIncomingSms(address: String, body: String, subscriptionId: Int): Long {
        val now = System.currentTimeMillis()
        val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$subscriptionId\u0000$address\u0000$body".toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val db = writableDatabase
        db.delete("incoming_sms", "status=? AND created<?", arrayOf("DONE", (now - 30L * 24 * 3600_000).toString()))
        val inserted = db.insertWithOnConflict("incoming_sms", null, ContentValues().apply {
            put("fingerprint", fingerprint)
            put("address", address)
            put("body", body)
            put("subscription_id", subscriptionId)
            put("status", "PENDING")
            put("created", now)
            put("updated", now)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        if (inserted != -1L) return inserted
        return db.rawQuery("SELECT id FROM incoming_sms WHERE fingerprint=?", arrayOf(fingerprint)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else error("Stored SMS fingerprint disappeared")
        }
    }

    fun pendingIncomingSms(): List<IncomingSms> =
        readableDatabase.rawQuery(
            "SELECT id,address,body,subscription_id FROM incoming_sms WHERE status!='DONE' ORDER BY id",
            null
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(IncomingSms(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3)))
            }
        }

    fun incomingSmsStats(): Pair<Int, Long> =
        readableDatabase.rawQuery(
            "SELECT COUNT(CASE WHEN status!='DONE' THEN 1 END), COALESCE(MAX(created), 0) FROM incoming_sms",
            null
        ).use { c -> if (c.moveToFirst()) c.getInt(0) to c.getLong(1) else 0 to 0L }

    fun completeIncomingSms(id: Long) {
        writableDatabase.update("incoming_sms", ContentValues().apply {
            put("status", "DONE")
            put("address", "")
            put("body", "")
            put("updated", System.currentTimeMillis())
        }, "id=?", arrayOf(id.toString()))
    }

    // ---------- Macaamiisha: number-ka lacagta → number-ka datada ----------

    private fun android.database.Cursor.toCustomer() = Customer(
        getString(0), getString(1), getString(2), if (isNull(3)) null else getLong(3), getString(4) ?: "",
        (if (columnCount > 5) getString(5) else null) ?: "active",
        ((if (columnCount > 6) getString(6) else null) ?: "").split(",").mapNotNull { it.trim().toLongOrNull() }
            .ifEmpty { if (isNull(3)) emptyList() else listOf(getLong(3)) },
        pricesFromJson(if (columnCount > 7) getString(7) else null))

    private val custCols = "pay_phone,data_phone,name,bundle_id,cust_id,status,bundle_ids,prices"

    fun customerFor(payPhone: String): Customer? =
        readableDatabase.rawQuery(
            "SELECT $custCols FROM customers WHERE pay_phone=?", arrayOf(payPhone)
        ).use { c -> if (c.moveToFirst()) c.toCustomer() else null }

    fun customers(): List<Customer> =
        readableDatabase.rawQuery("SELECT $custCols FROM customers ORDER BY name, data_phone", null)
            .use { c -> val out = ArrayList<Customer>(); while (c.moveToNext()) out.add(c.toCustomer()); out }

    fun customerGroups(): List<CustomerGroup> = customers().groupBy { it.key }.map { (k, rows) ->
        val f = rows.first()
        CustomerGroup(k, f.custId, f.name, f.dataPhone, f.allBundles.firstOrNull(), rows.map { it.payPhone }, f.status, f.allBundles, f.prices)
    }.sortedWith(compareBy({ it.name.ifBlank { "~" }.lowercase() }, { it.dataPhone }))

    private fun ContentValues.putCustomer(c: Customer) {
        put("pay_phone", c.payPhone); put("data_phone", c.dataPhone); put("name", c.name)
        val ids = c.allBundles
        if (ids.isNotEmpty()) put("bundle_id", ids.first()) else putNull("bundle_id")
        put("bundle_ids", ids.joinToString(","))
        put("prices", if (c.prices.isEmpty()) "" else pricesToJson(c.prices).toString())
        put("cust_id", c.custId); put("status", c.status)
    }

    /** Macmiil oo dhan beddel (numbaradii hore ee isaga ahaa waa la tirtiraa). */
    fun saveCustomerGroup(oldKey: String?, rows: List<Customer>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (oldKey != null) deleteGroupRows(db, oldKey)
            for (c in rows) db.insertWithOnConflict("customers", null, ContentValues().apply { putCustomer(c) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun deleteCustomerGroup(key: String) = deleteGroupRows(writableDatabase, key)

    private fun deleteGroupRows(db: SQLiteDatabase, key: String) {
        if (key.startsWith("p:")) db.delete("customers", "pay_phone=?", arrayOf(key.removePrefix("p:")))
        else db.delete("customers", "cust_id=?", arrayOf(key))
    }

    fun replaceCustomers(list: List<Customer>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("customers", null, null)
            for (c in list) db.insertWithOnConflict("customers", null, ContentValues().apply { putCustomer(c) },
                SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveCustomer(c: Customer) {
        writableDatabase.insertWithOnConflict("customers", null, ContentValues().apply { putCustomer(c) },
            SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun waitingFrom(phone: String, since: Long): List<Txn> =
        readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE status=? AND phone=? AND created>=? ORDER BY id",
            arrayOf(Status.WAITING, phone, since.toString())
        ).use { c ->
            val out = ArrayList<Txn>()
            while (c.moveToNext()) out.add(c.toTxn())
            out
        }

    /** Khiyaano: imisa jeer / intee lacag ah ayuu number-kan soo diray tan iyo [since] (la celiyay mooyee). */
    fun countFrom(phone: String, since: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM txns WHERE phone=? AND created>=? AND status<>? AND amount>0",
            arrayOf(phone, since.toString(), Status.REJECTED)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** The bundle this number last RECEIVED for exactly this amount (last 90 days) — "same as last time". */
    fun lastBundleFor(phone: String, amount: Double): Long? =
        readableDatabase.rawQuery("SELECT bundle_id FROM txns WHERE phone=? AND status=? AND bundle_id IS NOT NULL AND ABS(amount-?)<0.001 AND created>=? ORDER BY updated DESC LIMIT 1",
            arrayOf(phone, Status.DONE, amount.toString(), (System.currentTimeMillis() - 90L * 86_400_000L).toString()))
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun sumFrom(phone: String, since: Long): Double =
        readableDatabase.rawQuery("SELECT COALESCE(SUM(amount),0) FROM txns WHERE phone=? AND created>=? AND status<>?",
            arrayOf(phone, since.toString(), Status.REJECTED)).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    /** Faa'iidada: lacagta - cost-ka xirmada, inta u dhaxaysa [from, to). */
    /** Lacagta la helay (SMS, ma aha gacanta "M…") muddadan — xaalad kasta */
    fun receivedBetween(from: Long, to: Long): Pair<Double, Int> =
        readableDatabase.rawQuery("SELECT COALESCE(SUM(amount),0), COUNT(*) FROM txns WHERE txid NOT LIKE 'M%' AND amount>0 AND created>=? AND created<?",
            arrayOf(from.toString(), to.toString())).use { c -> if (c.moveToFirst()) c.getDouble(0) to c.getInt(1) else 0.0 to 0 }

    /** Kharashka xirmooyinka la diray (qiimaha iibsiga) muddadan */
    fun costBetween(from: Long, to: Long): Double =
        readableDatabase.rawQuery("""SELECT COALESCE(SUM(COALESCE(b.cost,0)),0) FROM txns t LEFT JOIN bundles b ON b.id=t.bundle_id
               WHERE t.status=? AND t.updated>=? AND t.updated<?""", arrayOf(Status.DONE, from.toString(), to.toString()))
            .use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    fun profitBetween(from: Long, to: Long): Double =
        readableDatabase.rawQuery(
            """SELECT COALESCE(SUM(t.amount - COALESCE(b.cost,0)),0) FROM txns t LEFT JOIN bundles b ON b.id=t.bundle_id
               WHERE t.status=? AND t.updated>=? AND t.updated<?""",
            arrayOf(Status.DONE, from.toString(), to.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    fun customerCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(DISTINCT CASE WHEN cust_id='' THEN 'p:'||pay_phone ELSE cust_id END) FROM customers", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    // ---------- Xirmooyinka ----------

    private fun Cursor.toXirmo() = Xirmo(
        getLong(0), getString(1), getDouble(2), getString(3), getString(4), getInt(5) == 1, getString(6) ?: "", getDouble(7)
    )

    fun bundles(activeOnly: Boolean = false): List<Xirmo> {
        val where = if (activeOnly) "WHERE active=1" else ""
        readableDatabase.rawQuery(
            "SELECT id,name,price,ussd,replies,active,operator,cost FROM bundles $where ORDER BY operator, price", null
        ).use { c ->
            val out = ArrayList<Xirmo>()
            while (c.moveToNext()) out.add(c.toXirmo())
            return BundleSort.sortPerOperator(out)
        }
    }

    fun bundle(id: Long): Xirmo? =
        readableDatabase.rawQuery(
            "SELECT id,name,price,ussd,replies,active,operator,cost FROM bundles WHERE id=?", arrayOf(id.toString())
        ).use { c -> if (c.moveToFirst()) c.toXirmo() else null }

    fun findBundleByPrice(amount: Double): Xirmo? = findBundle(amount, null)

    /** Dhammaan xirmooyinka firfircoon ee lacagtan (shirkaddan haddii la yaqaan). Shirkad isku qiimo leh way badan karaan. */
    fun bundlesByPrice(amount: Double, operator: String?): List<Xirmo> {
        val c = bundles(activeOnly = true).filter { abs(it.price - amount) < 0.001 }
        if (operator == null) return c
        val same = c.filter { it.operator.equals(operator, ignoreCase = true) }
        return same.ifEmpty { c.filter { it.operator.isBlank() } }
    }

    /**
     * Xirmada lacagtan: haddii shirkadda number-ka datada la yaqaan → xirmada shirkaddaas.
     * Haddii kale → hal xirmo oo keliya haddii ay jirto (haddii ay badan yihiin, lama kala garan karo → null).
     */
    fun findBundle(amount: Double, operator: String?): Xirmo? {
        val c = bundles(activeOnly = true).filter { abs(it.price - amount) < 0.001 }
        if (c.isEmpty()) return null
        if (operator != null) {
            c.firstOrNull { it.operator.equals(operator, ignoreCase = true) }?.let { return it }
        }
        return c.singleOrNull() ?: c.firstOrNull { it.operator.isBlank() } ?: c.first()
    }

    private fun ContentValues.putBundle(b: Xirmo) {
        put("name", b.name); put("price", b.price); put("ussd", b.ussd)
        put("replies", b.replies); put("active", if (b.active) 1 else 0); put("operator", b.operator); put("cost", b.cost)
    }

    fun saveBundle(b: Xirmo) {
        val v = ContentValues().apply { putBundle(b) }
        if (b.id == 0L) writableDatabase.insert("bundles", null, v)
        else if (bundle(b.id) == null) writableDatabase.insert("bundles", null, v.apply { put("id", b.id) })
        else writableDatabase.update("bundles", v, "id=?", arrayOf(b.id.toString()))
    }

    fun deleteBundle(id: Long) {
        writableDatabase.delete("bundles", "id=?", arrayOf(id.toString()))
    }

    // ---------- Dhaqdhaqaaqa (transactions) ----------

    private val txnCols = "id,txid,phone,amount,bundle_id,status,note,sms,created,updated,payer,attempts"

    private fun Cursor.toTxn() = Txn(
        getLong(0), getString(1), getString(2), getDouble(3),
        if (isNull(4)) null else getLong(4),
        getString(5), getString(6), getString(7), getLong(8), getLong(9), getString(10) ?: "", getInt(11)
    )

    /** Wuxuu soo celiyaa -1 haddii transaction ID-gan horey loo diiwaangeliyay (SMS labaad). */
    fun insertTxn(
        txid: String, phone: String, amount: Double, bundleId: Long?,
        status: String, note: String, sms: String, payer: String = ""
    ): Long {
        val now = System.currentTimeMillis()
        val v = ContentValues().apply {
            put("txid", txid); put("phone", phone); put("amount", amount); put("payer", payer)
            if (bundleId != null) put("bundle_id", bundleId) else putNull("bundle_id")
            put("status", status); put("note", note); put("sms", sms)
            put("created", now); put("updated", now)
        }
        return writableDatabase.insertWithOnConflict("txns", null, v, SQLiteDatabase.CONFLICT_IGNORE)
            .also { try { XirmoWidget.update(appCtx) } catch (_: Throwable) {} }
    }

    /** All-time sales per phone (payer and data number): count, sum, last time. */
    fun buyStats(): Map<String, Triple<Int, Double, Long>> {
        val out = HashMap<String, Triple<Int, Double, Long>>()
        readableDatabase.rawQuery("SELECT phone, payer, amount, created FROM txns WHERE status = ?", arrayOf(Status.DONE)).use { c ->
            while (c.moveToNext()) {
                val a = c.getDouble(2); val t = c.getLong(3)
                setOf(c.getString(0) ?: "", c.getString(1) ?: "").filter { it.isNotBlank() }.forEach { p ->
                    val o = out[p]; out[p] = if (o == null) Triple(1, a, t) else Triple(o.first + 1, o.second + a, maxOf(o.third, t))
                }
            }
        }
        return out
    }

    fun txns(status: String? = null, limit: Int = 300): List<Txn> {
        val (where, args) = if (status != null) "WHERE status=?" to arrayOf(status) else "" to null
        readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns $where ORDER BY id DESC LIMIT $limit", args
        ).use { c ->
            val out = ArrayList<Txn>()
            while (c.moveToNext()) out.add(c.toTxn())
            return out
        }
    }

    fun txns(statuses: List<String>, limit: Int = 300): List<Txn> {
        if (statuses.isEmpty()) return emptyList()
        val placeholders = statuses.joinToString(",") { "?" }
        readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE status IN ($placeholders) ORDER BY id DESC LIMIT $limit",
            statuses.toTypedArray()
        ).use { c ->
            val out = ArrayList<Txn>()
            while (c.moveToNext()) out.add(c.toTxn())
            return out
        }
    }

    fun next(status: String): Txn? =
        readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE status=? ORDER BY id ASC LIMIT 1", arrayOf(status)
        ).use { c -> if (c.moveToFirst()) c.toTxn() else null }

    /** Retry: tirada isku dayga +1 */
    fun bumpAttempts(id: Long) {
        writableDatabase.execSQL("UPDATE txns SET attempts=attempts+1, updated=? WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id))
    }

    /** Same number + same bundle sent (or being sent) in the last [windowMs] — protects against sending twice. */
    fun recentSendTo(phone: String, bundleId: Long, excludeId: Long, windowMs: Long = 60_000L): Txn? {
        val p = phone.filter { it.isDigit() }.takeLast(9)
        if (p.length < 7) return null
        return readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE id<>? AND bundle_id=? AND phone LIKE ? AND status IN (?,?,?) AND updated>=? ORDER BY updated DESC LIMIT 1",
            arrayOf(excludeId.toString(), bundleId.toString(), "%$p", Status.DONE, Status.SENDING, Status.FORWARD, (System.currentTimeMillis() - windowMs).toString())
        ).use { c -> if (c.moveToFirst()) c.toTxn() else null }
    }

    fun nextQueued(): Txn? =
        readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE status=? ORDER BY id ASC LIMIT 1", arrayOf(Status.QUEUED)
        ).use { c -> if (c.moveToFirst()) c.toTxn() else null }

    fun update(id: Long, status: String, note: String? = null, bundleId: Long? = null, phone: String? = null) {
        val v = ContentValues().apply {
            put("status", status); put("updated", System.currentTimeMillis())
            if (note != null) put("note", note)
            if (bundleId != null) put("bundle_id", bundleId)
            if (phone != null) put("phone", phone)
        }
        writableDatabase.update("txns", v, "id=?", arrayOf(id.toString()))
        try { XirmoWidget.update(appCtx) } catch (_: Throwable) {}
    }

    /** Waiting-ka nadiifi: dhammaan (ama kuwa $0 ah) → REJECTED. Wuxuu soo celiyaa tirada. */
    fun clearWaiting(onlyZero: Boolean, note: String): Int {
        val v = ContentValues().apply { put("status", Status.REJECTED); put("updated", System.currentTimeMillis()); put("note", note) }
        return if (onlyZero) writableDatabase.update("txns", v, "status=? AND amount<=0", arrayOf(Status.WAITING))
        else writableDatabase.update("txns", v, "status=?", arrayOf(Status.WAITING))
    }

    fun countSince(status: String, since: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM txns WHERE status=? AND created>=?", arrayOf(status, since.toString()))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun count(status: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM txns WHERE status=?", arrayOf(status))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun txn(id: Long): Txn? =
        readableDatabase.rawQuery("SELECT $txnCols FROM txns WHERE id=?", arrayOf(id.toString()))
            .use { c -> if (c.moveToFirst()) c.toTxn() else null }

    /** Dhaqdhaqaaqa isbeddelay tan iyo [since] — portal-ka ayaa loo dirayaa. */
    fun txnsUpdatedSince(since: Long, limit: Int = 150): List<Txn> =
        readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE updated>? ORDER BY updated ASC LIMIT $limit",
            arrayOf(since.toString())
        ).use { c ->
            val out = ArrayList<Txn>()
            while (c.moveToNext()) out.add(c.toTxn())
            out
        }

    /** Xirmooyinka portal-ka ayaa beddelaya kuwa taleefanka (id-yadu waa kuwa portal-ka). */
    fun replaceBundles(list: List<Xirmo>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("bundles", null, null)
            for (b in list) {
                db.insert("bundles", null, ContentValues().apply { put("id", b.id); putBundle(b) })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun restoreSetupData(bundles: List<Xirmo>, customers: List<Customer>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val historicalIds = db.rawQuery(
                "SELECT DISTINCT bundle_id FROM txns WHERE bundle_id IS NOT NULL", null
            ).use { c ->
                buildSet { while (c.moveToNext()) add(c.getLong(0)) }
            }
            val localBundles = this.bundles().associateBy { it.id }
            val incomingBundles = bundles.associateBy { it.id }
            for (id in historicalIds) {
                val old = localBundles[id] ?: continue
                val incoming = incomingBundles[id] ?: continue
                if (old.name != incoming.name || old.price != incoming.price ||
                    old.operator != incoming.operator || old.cost != incoming.cost) {
                    throw HistoricalBundleConflictException()
                }
            }
            val retainedHistoryBundles = historicalIds
                .filter { it !in incomingBundles }
                .mapNotNull { localBundles[it] }
                .map { it.copy(active = false) }

            db.delete("customers", null, null)
            db.delete("bundles", null, null)
            for (bundle in bundles + retainedHistoryBundles) {
                check(db.insert("bundles", null, ContentValues().apply {
                    put("id", bundle.id)
                    putBundle(bundle)
                }) != -1L) { "Could not restore a bundle." }
            }
            for (customer in customers) {
                check(db.insert("customers", null, ContentValues().apply { putCustomer(customer) }) != -1L) {
                    "Could not restore a customer."
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Marka portal-ku xirmooyinka id cusub siiyo: txns-ka u beddel id-yada cusub. */
    fun remapBundles(map: Map<Long, Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((old, new) in map) {
                db.execSQL("UPDATE txns SET bundle_id=? WHERE bundle_id=?", arrayOf<Any>(-new, old))
                db.execSQL("UPDATE customers SET bundle_id=? WHERE bundle_id=?", arrayOf<Any>(-new, old))
            }
            db.execSQL("UPDATE txns SET bundle_id=-bundle_id WHERE bundle_id<0")
            db.execSQL("UPDATE customers SET bundle_id=-bundle_id WHERE bundle_id<0")
            // several bundles per customer: remap inside the list too
            val rows = db.rawQuery("SELECT pay_phone,bundle_ids FROM customers WHERE bundle_ids<>''", null).use { c ->
                val out = ArrayList<Pair<String, String>>(); while (c.moveToNext()) out.add(c.getString(0) to c.getString(1)); out }
            for ((pay, ids) in rows) {
                val n = ids.split(",").mapNotNull { it.trim().toLongOrNull() }.map { map[it] ?: it }.joinToString(",")
                if (n != ids) db.execSQL("UPDATE customers SET bundle_ids=? WHERE pay_phone=?", arrayOf<Any>(n, pay))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- Tirakoob (dashboard) ----------

    /** Lacagta iyo tirada xirmooyinka la diray inta u dhaxaysa [from, to). */
    fun doneBetween(from: Long, to: Long): Pair<Double, Int> =
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(amount),0), COUNT(*) FROM txns WHERE status IN (?,?) AND updated>=? AND updated<?",
            arrayOf(Status.DONE, Status.FORWARD, from.toString(), to.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) to c.getInt(1) else 0.0 to 0 }

    /** Xirmooyinka ugu badan ee la diray: (magac, tiro, lacag) */
    /** Iibka shirkad kasta: (shirkad, tiro, lacag) — DONE laga bilaabo [from] */
    fun doneByOperator(from: Long): List<Triple<String, Int, Double>> =
        readableDatabase.rawQuery(
            """SELECT COALESCE(NULLIF(b.operator,''),'Kale'), COUNT(*), SUM(t.amount) FROM txns t LEFT JOIN bundles b ON b.id=t.bundle_id
               WHERE t.status IN (?,?) AND t.updated>=? GROUP BY 1 ORDER BY 3 DESC""",
            arrayOf(Status.DONE, Status.FORWARD, from.toString())
        ).use { c ->
            val out = ArrayList<Triple<String, Int, Double>>()
            while (c.moveToNext()) out.add(Triple(c.getString(0), c.getInt(1), c.getDouble(2)))
            out
        }

    fun topBundles(from: Long, limit: Int = 4): List<Triple<String, Int, Double>> =
        readableDatabase.rawQuery(
            """SELECT b.name, COUNT(*), SUM(t.amount) FROM txns t JOIN bundles b ON b.id=t.bundle_id
               WHERE t.status=? AND t.updated>=? GROUP BY t.bundle_id ORDER BY COUNT(*) DESC LIMIT $limit""",
            arrayOf(Status.DONE, from.toString())
        ).use { c ->
            val out = ArrayList<Triple<String, Int, Double>>()
            while (c.moveToNext()) out.add(Triple(c.getString(0), c.getInt(1), c.getDouble(2)))
            out
        }

    /**
     * Haddii app-ku istaagay inta xirmo la dirayay, si automatic ah dib ugama dirno
     * (si aan labo jeer loo dirin) — waiting list ayay galaysaa, dealer-ka ayaa hubinaya.
     */
    /** Waiting longer than [hours] with no decision → cleared (kept in History as Not sent, money NOT refunded). Returns the ids. */
    fun clearOldWaiting(hours: Int): List<Long> {
        if (hours <= 0) return emptyList()
        val cut = System.currentTimeMillis() - hours * 3_600_000L
        val ids = readableDatabase.rawQuery("SELECT id FROM txns WHERE status=? AND updated<?", arrayOf(Status.WAITING, cut.toString()))
            .use { c -> val o = ArrayList<Long>(); while (c.moveToNext()) o.add(c.getLong(0)); o }
        ids.forEach { id -> update(id, Status.REJECTED, "⌛ Cleared from Waiting: no decision in $hours h. No bundle was sent and the money was NOT refunded — open it in History if the customer asks.") }
        return ids
    }

    fun resetStuckSending() {
        val v = ContentValues().apply {
            put("status", Status.WAITING)
            put("note", "The app stopped while sending — check whether it was sent before resending")
            put("updated", System.currentTimeMillis())
        }
        writableDatabase.update("txns", v, "status=?", arrayOf(Status.SENDING))
        // a refund that stopped midway (app closed / phone restarted) must not say "Refunding…" forever
        writableDatabase.update("txns", ContentValues().apply {
            put("status", Status.WAITING)
            put("note", "Refund stopped midway — check that the customer did not get the money before you Refund again")
            put("updated", System.currentTimeMillis())
        }, "status=?", arrayOf(Status.REFUNDING))
        val r = ContentValues().apply {
            put("status", Status.WAITING)
            put("note", "The app stopped while refunding — check (EVC) before refunding again")
            put("updated", System.currentTimeMillis())
        }
        writableDatabase.update("txns", r, "status=?", arrayOf(Status.REFUNDING))
    }
}
