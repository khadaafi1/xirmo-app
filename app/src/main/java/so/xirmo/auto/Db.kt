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
    val attempts: Int = 0,
    val syncRevision: Long = 1
)

data class IncomingSms(
    val id: Long,
    val address: String,
    val body: String,
    val subscriptionId: Int,
    val receivedAt: Long,
    val walletTenant: String
)

object Status {
    const val QUEUED = "QUEUED"     // safka ku jira, automatic ayaa loo diri doonaa
    const val PROCESSING = "PROCESSING"
    const val SENDING = "SENDING"   // hadda ayaa la dirayaa
    const val DONE = "DONE"         // waa la diray
    const val DEPOSIT = "DEPOSIT"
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
        DEPOSIT -> "Wallet deposit"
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
    /** Ordered bundles: the first available one is the customer's main bundle. */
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

class Db internal constructor(private val appCtx: Context, databaseName: String = "xirmo.db") :
    SQLiteOpenHelper(appCtx, databaseName, null, 18) {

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
                payer TEXT NOT NULL DEFAULT '', attempts INTEGER NOT NULL DEFAULT 0,
                queued_at INTEGER NOT NULL DEFAULT 0, queue_origin TEXT NOT NULL DEFAULT '',
                sync_revision INTEGER NOT NULL DEFAULT 1, synced_revision INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE INDEX idx_txn_status ON txns(status)")
        createCustomers(db)
        createIncomingSms(db)
        createReminders(db)
        createWalletTables(db)
        createLicenseTables(db)
        createDeliveryTypes(db)
        createTxnSyncTrigger(db)
    }

    private fun createTxnSyncTrigger(db: SQLiteDatabase) {
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS txns_sync_revision
            AFTER UPDATE OF txid,phone,amount,bundle_id,status,note,sms,created,updated,payer,attempts ON txns
            WHEN NEW.sync_revision=OLD.sync_revision
            BEGIN UPDATE txns SET sync_revision=OLD.sync_revision+1,
                updated=CASE WHEN NEW.updated<=OLD.updated THEN OLD.updated+1 ELSE NEW.updated END
                WHERE id=NEW.id; END""")
    }

    private fun createDeliveryTypes(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS delivery_types(
            tenant TEXT NOT NULL, bundle_id INTEGER NOT NULL, type TEXT NOT NULL, bundle_config TEXT NOT NULL,
            sms_sender TEXT NOT NULL DEFAULT '',
            PRIMARY KEY(tenant,bundle_id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS delivery_attempts(
            txn_id INTEGER PRIMARY KEY, type TEXT NOT NULL)""")
    }

    private fun createLicenseTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS license_commands(
            scope TEXT NOT NULL, command_id TEXT NOT NULL, txn_id INTEGER NOT NULL,
            state TEXT NOT NULL, pending INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(scope,command_id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS license_audit(
            id INTEGER PRIMARY KEY AUTOINCREMENT, scope TEXT NOT NULL, txn_id INTEGER NOT NULL,
            details TEXT NOT NULL, created INTEGER NOT NULL)""")
    }

    private fun createWalletTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS wallet_customers(
            tenant TEXT NOT NULL, payer TEXT NOT NULL, customer_id TEXT NOT NULL,
            PRIMARY KEY(tenant,payer))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS wallet_deposits(
            txn_id INTEGER PRIMARY KEY, tenant TEXT NOT NULL, customer_id TEXT NOT NULL,
            payer TEXT NOT NULL, operator_txid TEXT NOT NULL, state TEXT NOT NULL,
            last_sent_updated INTEGER NOT NULL DEFAULT 0, UNIQUE(tenant,payer,operator_txid))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS wallet_commands(
            tenant TEXT NOT NULL, id TEXT NOT NULL, renewal_id TEXT NOT NULL, customer_id TEXT NOT NULL,
            txn_id INTEGER, bundle_id INTEGER NOT NULL, phone TEXT NOT NULL,
            charge_amount REAL NOT NULL, ussd_amount REAL NOT NULL, attempt INTEGER NOT NULL,
            not_before INTEGER NOT NULL, expires_at INTEGER NOT NULL, boot_count INTEGER NOT NULL,
            start_elapsed INTEGER NOT NULL, expiry_elapsed INTEGER NOT NULL, state TEXT NOT NULL,
            finished_at INTEGER NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '',
            result_pending INTEGER NOT NULL DEFAULT 0, manual_retry INTEGER NOT NULL DEFAULT 0,
            supersedes TEXT NOT NULL DEFAULT '', PRIMARY KEY(tenant,id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS wallet_resolutions(
            tenant TEXT NOT NULL, order_id TEXT NOT NULL, renewal_id TEXT NOT NULL,
            outcome TEXT NOT NULL, resolved_at INTEGER NOT NULL, PRIMARY KEY(tenant,order_id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS wallet_attempt_sims(
            tenant TEXT NOT NULL, command_id TEXT NOT NULL, subscription_id INTEGER NOT NULL,
            started_at INTEGER NOT NULL, unknown_at INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(tenant,command_id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS wallet_sms_evidence(
            tenant TEXT NOT NULL, command_id TEXT NOT NULL, incoming_id INTEGER NOT NULL,
            sender TEXT NOT NULL, body TEXT NOT NULL, received_at INTEGER NOT NULL,
            PRIMARY KEY(tenant,command_id,incoming_id))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_wallet_renewal ON wallet_commands(tenant,renewal_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_wallet_command_txn ON wallet_commands(txn_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_wallet_deposit_pending ON wallet_deposits(tenant,state,txn_id)")
    }

    private fun createReminders(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS renewal_reminders(
            owner TEXT NOT NULL, customer_key TEXT NOT NULL, payer TEXT NOT NULL, expiry TEXT NOT NULL,
            enabled INTEGER NOT NULL, PRIMARY KEY(owner,customer_key))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS renewal_attempts(
            owner TEXT NOT NULL, customer_key TEXT NOT NULL, expiry TEXT NOT NULL, status TEXT NOT NULL,
            PRIMARY KEY(owner,customer_key,expiry))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS renewal_parts(
            owner TEXT NOT NULL, customer_key TEXT NOT NULL, expiry TEXT NOT NULL, part INTEGER NOT NULL, status TEXT NOT NULL,
            PRIMARY KEY(owner,customer_key,expiry,part))""")
    }

    private fun createIncomingSms(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS incoming_sms(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                fingerprint TEXT NOT NULL UNIQUE,
                address TEXT NOT NULL,
                body TEXT NOT NULL,
                subscription_id INTEGER NOT NULL DEFAULT -1,
                wallet_tenant TEXT NOT NULL DEFAULT '',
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
        if (oldVersion < 17) createDeliveryTypes(db)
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
        if (oldVersion < 11) createReminders(db)
        if (oldVersion < 12) createWalletTables(db)
        if (oldVersion == 12) {
            createWalletTables(db)
            val columns = db.rawQuery("PRAGMA table_info(wallet_deposits)", null).use { c ->
                val names = mutableSetOf<String>()
                while (c.moveToNext()) names.add(c.getString(1))
                names
            }
            if ("payer" !in columns || "operator_txid" !in columns) {
                check(db.rawQuery("SELECT 1 FROM wallet_deposits LIMIT 1", null).use { !it.moveToFirst() }) {
                    "Wallet deposit migration requires manual review"
                }
                if ("payer" !in columns) db.execSQL("ALTER TABLE wallet_deposits ADD COLUMN payer TEXT NOT NULL DEFAULT ''")
                if ("operator_txid" !in columns) db.execSQL("ALTER TABLE wallet_deposits ADD COLUMN operator_txid TEXT NOT NULL DEFAULT ''")
            }
            if ("last_sent_updated" !in columns)
                db.execSQL("ALTER TABLE wallet_deposits ADD COLUMN last_sent_updated INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_wallet_deposit_identity ON wallet_deposits(tenant,payer,operator_txid)")
        }
        if (oldVersion < 14) {
            createWalletTables(db)
            val columns = db.rawQuery("PRAGMA table_info(wallet_commands)", null).use { c ->
                val names = mutableSetOf<String>()
                while (c.moveToNext()) names.add(c.getString(1))
                names
            }
            if ("manual_retry" !in columns)
                db.execSQL("ALTER TABLE wallet_commands ADD COLUMN manual_retry INTEGER NOT NULL DEFAULT 0")
            if ("supersedes" !in columns)
                db.execSQL("ALTER TABLE wallet_commands ADD COLUMN supersedes TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 15) {
            createWalletTables(db)
            val columns = db.rawQuery("PRAGMA table_info(incoming_sms)", null).use { c ->
                val names = mutableSetOf<String>()
                while (c.moveToNext()) names.add(c.getString(1))
                names
            }
            if ("wallet_tenant" !in columns)
                db.execSQL("ALTER TABLE incoming_sms ADD COLUMN wallet_tenant TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 16) {
            createLicenseTables(db)
            db.execSQL("ALTER TABLE txns ADD COLUMN queued_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE txns ADD COLUMN queue_origin TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE txns SET queue_origin='legacy' WHERE status='QUEUED'")
        }
        if (oldVersion < 18) {
            db.execSQL("ALTER TABLE txns ADD COLUMN sync_revision INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE txns ADD COLUMN synced_revision INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE txns SET synced_revision=1 WHERE updated<=?", arrayOf(Prefs(appCtx).lastPushAt))
            createTxnSyncTrigger(db)
        }
    }

    fun storeIncomingSms(address: String, body: String, subscriptionId: Int, walletTenant: String = ""): Long {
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
            put("wallet_tenant", walletTenant)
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
            "SELECT id,address,body,subscription_id,created,wallet_tenant FROM incoming_sms WHERE status!='DONE' ORDER BY id",
            null
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(IncomingSms(c.getLong(0), c.getString(1), c.getString(2),
                    c.getInt(3), c.getLong(4), c.getString(5)))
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
            put("wallet_tenant", "")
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
        readableDatabase.rawQuery("SELECT $custCols FROM customers ORDER BY name, data_phone, rowid", null)
            .use { c -> val out = ArrayList<Customer>(); while (c.moveToNext()) out.add(c.toCustomer()); out }

    fun customerGroups(): List<CustomerGroup> = customers().groupBy { it.key }.map { (k, rows) ->
        val f = rows.first()
        CustomerGroup(k, f.custId, f.name, f.dataPhone, f.allBundles.firstOrNull(), rows.map { it.payPhone }, f.status, f.allBundles, f.prices)
    }.sortedWith(compareBy({ it.name.ifBlank { "~" }.lowercase() }, { it.dataPhone }))

    data class Renewal(val key: String, val payer: String, val expiry: String, val enabled: Boolean)

    fun renewal(owner: String, key: String): Renewal? =
        readableDatabase.rawQuery("SELECT customer_key,payer,expiry,enabled FROM renewal_reminders WHERE owner=? AND customer_key=?",
            arrayOf(owner, key)).use { c -> if (c.moveToFirst()) Renewal(c.getString(0), c.getString(1), c.getString(2), c.getInt(3) != 0) else null }

    fun dueRenewals(owner: String, expiry: String): List<Renewal> =
        readableDatabase.rawQuery("SELECT customer_key,payer,expiry,enabled FROM renewal_reminders WHERE owner=? AND expiry=? AND enabled=1",
            arrayOf(owner, expiry)).use { c -> buildList {
                while (c.moveToNext()) add(Renewal(c.getString(0), c.getString(1), c.getString(2), c.getInt(3) != 0))
            } }

    fun claimRenewal(owner: String, reminder: Renewal, parts: Int): Boolean {
        require(parts > 0)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val inserted = db.insertWithOnConflict("renewal_attempts", null, ContentValues().apply {
                put("owner", owner); put("customer_key", reminder.key); put("expiry", reminder.expiry); put("status", "SENDING")
            }, SQLiteDatabase.CONFLICT_IGNORE) != -1L
            if (inserted) for (part in 0 until parts) {
                check(db.insert("renewal_parts", null, ContentValues().apply {
                    put("owner", owner); put("customer_key", reminder.key); put("expiry", reminder.expiry)
                    put("part", part); put("status", "PENDING")
                }) != -1L) { "Could not record reminder part" }
            }
            db.setTransactionSuccessful()
            return inserted
        } finally { db.endTransaction() }
    }

    fun renewalStatus(owner: String, key: String, expiry: String): String? =
        readableDatabase.rawQuery("SELECT status FROM renewal_attempts WHERE owner=? AND customer_key=? AND expiry=?",
            arrayOf(owner, key, expiry)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    fun renewalResult(owner: String, key: String, expiry: String, status: String) {
        writableDatabase.update("renewal_attempts", ContentValues().apply { put("status", status) },
            "owner=? AND customer_key=? AND expiry=? AND status='SENDING'", arrayOf(owner, key, expiry))
    }

    fun renewalPartResult(owner: String, key: String, expiry: String, part: Int, success: Boolean): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val args = arrayOf(owner, key, expiry)
            val changed = db.update("renewal_parts", ContentValues().apply { put("status", if (success) "SENT" else "FAILED") },
                "owner=? AND customer_key=? AND expiry=? AND part=? AND status='PENDING'", args + part.toString())
            if (changed > 0) {
                val remaining = db.rawQuery("SELECT COUNT(*) FROM renewal_parts WHERE owner=? AND customer_key=? AND expiry=? AND status='PENDING'", args)
                    .use { c -> c.moveToFirst(); c.getInt(0) }
                if (!success || remaining == 0) {
                    db.update("renewal_attempts", ContentValues().apply { put("status", if (success) "SENT" else "FAILED") },
                        "owner=? AND customer_key=? AND expiry=? AND status='SENDING'", args)
                }
            }
            db.setTransactionSuccessful()
            return changed > 0
        } finally { db.endTransaction() }
    }

    private fun ContentValues.putCustomer(c: Customer) {
        put("pay_phone", c.payPhone); put("data_phone", c.dataPhone); put("name", c.name)
        val ids = c.allBundles
        if (ids.isNotEmpty()) put("bundle_id", ids.first()) else putNull("bundle_id")
        put("bundle_ids", ids.joinToString(","))
        put("prices", if (c.prices.isEmpty()) "" else pricesToJson(c.prices).toString())
        put("cust_id", c.custId); put("status", c.status)
    }

    /** Macmiil oo dhan beddel (numbaradii hore ee isaga ahaa waa la tirtiraa). */
    fun saveCustomerGroup(oldKey: String?, rows: List<Customer>, renewalOwner: String? = null, renewal: Renewal? = null) = synchronized(RenewalReminder) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (oldKey != null) deleteGroupRows(db, oldKey)
            for (c in rows) db.insertWithOnConflict("customers", null, ContentValues().apply { putCustomer(c) }, SQLiteDatabase.CONFLICT_REPLACE)
            if (renewalOwner != null && renewal != null) {
                if (oldKey != null && oldKey != renewal.key)
                    db.delete("renewal_reminders", "owner=? AND customer_key=?", arrayOf(renewalOwner, oldKey))
                check(db.insertWithOnConflict("renewal_reminders", null, ContentValues().apply {
                    put("owner", renewalOwner); put("customer_key", renewal.key); put("payer", renewal.payer)
                    put("expiry", renewal.expiry); put("enabled", if (renewal.enabled) 1 else 0)
                }, SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "Could not save renewal reminder" }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun deleteCustomerGroup(key: String) = synchronized(RenewalReminder) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            deleteGroupRows(db, key)
            RenewalReminder.owner(Prefs(appCtx))?.let { owner ->
                db.update("renewal_reminders", ContentValues().apply { put("enabled", 0) },
                    "owner=? AND customer_key=?", arrayOf(owner, key))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun deleteGroupRows(db: SQLiteDatabase, key: String) {
        if (key.startsWith("p:")) db.delete("customers", "pay_phone=?", arrayOf(key.removePrefix("p:")))
        else db.delete("customers", "cust_id=?", arrayOf(key))
    }

    internal fun replaceCustomers(list: List<Customer>, wallet: WalletStore.Snapshot? = null) = synchronized(RenewalReminder) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("customers", null, null)
            for (c in list) db.insertWithOnConflict("customers", null, ContentValues().apply { putCustomer(c) },
                SQLiteDatabase.CONFLICT_REPLACE)
            if (wallet != null) WalletStore.replaceSnapshot(db, wallet)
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

    internal fun deliveryType(tenant: String, bundleId: Long): DeliveryType {
        if (tenant.isBlank()) return DeliveryType.LEGACY
        return readableDatabase.rawQuery("SELECT type,bundle_config FROM delivery_types WHERE tenant=? AND bundle_id=?",
            arrayOf(tenant, bundleId.toString())).use { c ->
            if (!c.moveToFirst()) DeliveryType.LEGACY
            else if (bundle(bundleId)?.let(::deliveryConfig) != c.getString(1)) DeliveryType.REVIEW
            else DeliveryType.valueOf(c.getString(0))
        }
    }

    private fun deliveryConfig(bundle: Xirmo): String =
        org.json.JSONArray().put(bundle.operator).put(bundle.ussd).put(bundle.replies).toString()

    internal fun deliverySmsSender(tenant: String, bundleId: Long): String =
        readableDatabase.rawQuery("SELECT sms_sender FROM delivery_types WHERE tenant=? AND bundle_id=?",
            arrayOf(tenant, bundleId.toString())).use { c -> if (c.moveToFirst()) c.getString(0) else "" }

    internal fun deliveryAttemptType(txnId: Long): DeliveryType =
        readableDatabase.rawQuery("SELECT type FROM delivery_attempts WHERE txn_id=?",
            arrayOf(txnId.toString())).use { c ->
            if (c.moveToFirst()) DeliveryType.valueOf(c.getString(0)) else DeliveryType.LEGACY
        }

    internal fun recordDeliveryAttempt(txnId: Long, type: DeliveryType) {
        writableDatabase.insertWithOnConflict("delivery_attempts", null, ContentValues().apply {
            put("txn_id", txnId); put("type", type.name)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) { "Could not record delivery type." } }
    }

    internal fun hasSimilarRecentTxn(job: QueueManager.Job): Boolean =
        readableDatabase.rawQuery(
            """SELECT phone FROM txns WHERE id<>? AND ABS(amount-?)<0.001
                AND (created>=? OR updated>=?)""",
            arrayOf(job.txnId.toString(), job.deliveryAmount.toString(),
                (job.startedAt - 20 * 60_000L).toString(), (job.startedAt - 20 * 60_000L).toString())
        ).use { c ->
            val phone = SomaliPhone.normalize(job.deliveryPhone)
            var found = false
            while (c.moveToNext() && !found) found = SomaliPhone.normalize(c.getString(0)) == phone
            found
        }

    internal fun setDeliveryType(tenant: String, bundleId: Long, type: DeliveryType, sender: String) {
        require(tenant.isNotBlank()) { "Connect to the portal before setting the delivery type." }
        require(type != DeliveryType.REVIEW) { "Choose a delivery type to finish reviewing this bundle." }
        val db = writableDatabase
        if (type == DeliveryType.LEGACY) {
            db.delete("delivery_types", "tenant=? AND bundle_id=?", arrayOf(tenant, bundleId.toString()))
        } else {
            db.insertWithOnConflict("delivery_types", null, ContentValues().apply {
                put("tenant", tenant); put("bundle_id", bundleId); put("type", type.name)
                put("bundle_config", deliveryConfig(checkNotNull(bundle(bundleId)) { "Save the bundle before setting its delivery type." }))
                put("sms_sender", sender)
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) { "Could not save delivery type." } }
        }
    }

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
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("bundles", "id=?", arrayOf(id.toString()))
            db.delete("delivery_types", "tenant=? AND bundle_id=?", arrayOf(Prefs(appCtx).licenseTenant, id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // ---------- Dhaqdhaqaaqa (transactions) ----------

    private val txnCols = "id,txid,phone,amount,bundle_id,status,note,sms,created,updated,payer,attempts,sync_revision"

    private fun Cursor.toTxn() = Txn(
        getLong(0), getString(1), getString(2), getDouble(3),
        if (isNull(4)) null else getLong(4),
        getString(5), getString(6), getString(7), getLong(8), getLong(9), getString(10) ?: "", getInt(11), getLong(12)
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
            if (status == Status.QUEUED) {
                put("queued_at", License.trustedNow(Prefs(appCtx)) ?: 0L)
                put("queue_origin", "local")
            }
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

    fun searchHistory(statuses: List<String>?, query: String, from: Long?, to: Long?, limit: Int = 300): List<Txn> {
            require(limit > 0)
            val clauses = mutableListOf<String>()
            val args = mutableListOf<String>()
            if (statuses != null) {
                require(statuses.isNotEmpty())
                clauses += "status IN (${statuses.joinToString(",") { "?" }})"
                args += statuses
            }
            fun pattern(value: String) = "%" + value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            if (query.isNotBlank()) {
                val normalized = if (query.all { it.isDigit() || it in "+ ()-" }) SomaliPhone.normalize(query) else ""
                clauses += """(txid LIKE ? ESCAPE '\' OR phone LIKE ? ESCAPE '\' OR payer LIKE ? ESCAPE '\'
                    OR EXISTS (SELECT 1 FROM wallet_deposits wd WHERE wd.txn_id=txns.id AND wd.operator_txid LIKE ? ESCAPE '\'))"""
                args += pattern(query.trim())
                args += pattern(normalized.ifBlank { query.trim() })
                args += pattern(normalized.ifBlank { query.trim() })
                args += pattern(query.trim())
            }
            from?.let { clauses += "created>=?"; args += it.toString() }
            to?.let { clauses += "created<?"; args += it.toString() }
            val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
            return readableDatabase.rawQuery("SELECT $txnCols FROM txns $where ORDER BY id DESC LIMIT $limit", args.toTypedArray())
                .use { c -> buildList { while (c.moveToNext()) add(c.toTxn()) } }
    }

    fun failedWaitingUpdatedSince(since: Long): Int =
            readableDatabase.rawQuery(
                """SELECT COUNT(*) FROM txns WHERE status=? AND updated>=? AND
                    (attempts>0 OR note LIKE '%Reply:%' OR note LIKE '%Jawaabta:%' OR
                     note LIKE '%USSD steps%' OR note LIKE '%Tallaabooyinka USSD%' OR
                     note LIKE 'Failed%' OR note LIKE 'Fashil%')""",
                arrayOf(Status.WAITING, since.toString())
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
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
        val p = SomaliPhone.normalize(phone)
        if (!SomaliPhone.isValid(p)) return null
        return readableDatabase.rawQuery(
            "SELECT $txnCols FROM txns WHERE id<>? AND bundle_id=? AND phone=? AND status IN (?,?,?) AND updated>=? ORDER BY updated DESC LIMIT 1",
            arrayOf(excludeId.toString(), bundleId.toString(), p, Status.DONE, Status.SENDING, Status.FORWARD, (System.currentTimeMillis() - windowMs).toString())
        ).use { c -> if (c.moveToFirst()) c.toTxn() else null }
    }

    fun nextQueued(): Txn? {
        val tenant = if (WalletProtocol.ENABLED) Prefs(appCtx).walletTenantId else ""
        val boot = if (tenant.isNotBlank()) WalletProtocol.bootCount(appCtx) else -1
        val elapsed = android.os.SystemClock.elapsedRealtime()
        return readableDatabase.rawQuery(
            """SELECT $txnCols FROM txns WHERE status=? AND
                (NOT EXISTS (SELECT 1 FROM wallet_commands WHERE txn_id=txns.id) OR EXISTS
                 (SELECT 1 FROM wallet_commands WHERE txn_id=txns.id AND tenant=? AND state='QUEUED'
                  AND boot_count=? AND boot_count>=0 AND start_elapsed<=? AND expiry_elapsed>?))
                ORDER BY id ASC LIMIT 1""",
            arrayOf(Status.QUEUED, tenant, boot.toString(), elapsed.toString(), elapsed.toString())
        ).use { c -> if (c.moveToFirst()) c.toTxn() else null }
    }

    data class ExpiryAudit(val id: Long, val details: String, val created: Long)

    fun commandKnown(scope: String, id: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM license_commands WHERE scope=? AND command_id=?",
            arrayOf(scope, id)).use { it.moveToFirst() }

    fun recordQueuedCommand(scope: String, id: String, txnId: Long) {
        require(scope.isNotBlank() && id.isNotBlank())
        writableDatabase.insertOrThrow("license_commands", null, ContentValues().apply {
            put("scope", scope); put("command_id", id); put("txn_id", txnId)
            put("state", "QUEUED"); put("pending", 0)
        })
        writableDatabase.execSQL("UPDATE txns SET queue_origin='portal' WHERE id=? AND status=?",
            arrayOf(txnId, Status.QUEUED))
    }

    fun timestampLegacyQueue(serverTime: Long) {
        require(serverTime > 0)
        writableDatabase.execSQL("UPDATE txns SET queued_at=? WHERE status=? AND queued_at=0",
            arrayOf(serverTime, Status.QUEUED))
    }

    fun commandTransaction(block: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try { block(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    fun markCommandsStarted(scope: String, txnId: Long) {
        writableDatabase.execSQL("UPDATE license_commands SET state='DIALING' WHERE scope=? AND txn_id=? AND state='QUEUED'",
            arrayOf(scope, txnId))
    }

    fun finishCommandDial(scope: String, txnId: Long, started: Boolean) {
        writableDatabase.execSQL("UPDATE license_commands SET state=? WHERE scope=? AND txn_id=? AND state='DIALING'",
            arrayOf(if (started) "STARTED" else "QUEUED", scope, txnId))
    }

    fun holdExpiredQueue(beforeDialId: Long? = null, onlyBeforeDial: Boolean = false) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val query = if (onlyBeforeDial) "status=? AND id=?" else "status=? OR (id=? AND status=?)"
            val args = if (onlyBeforeDial) arrayOf(Status.SENDING, (beforeDialId ?: -1).toString())
                else arrayOf(Status.QUEUED, (beforeDialId ?: -1).toString(), Status.SENDING)
            val rows = db.rawQuery("SELECT $txnCols FROM txns WHERE $query ORDER BY id", args)
                .use { c -> buildList { while (c.moveToNext()) add(c.toTxn()) } }
            val prefs = Prefs(appCtx)
            val scope = prefs.licenseTenant
            var updated = maxOf(System.currentTimeMillis(), prefs.lastPushAt,
                db.rawQuery("SELECT COALESCE(MAX(updated),0) FROM txns", null).use { it.moveToFirst(); it.getLong(0) })
            rows.forEach { t ->
                val commands = db.rawQuery(
                    "SELECT command_id FROM license_commands WHERE scope=? AND txn_id=? AND state='QUEUED'",
                    arrayOf(scope, t.id.toString())
                ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
                val legacyId = when {
                    t.attempts != 0 -> null
                    t.txid.startsWith("P") && t.note.startsWith("Portal: gacanta") -> t.txid.drop(1)
                    t.txid.startsWith("B") && t.note.startsWith("🎁 Bonus") -> t.txid.drop(1)
                    else -> null
                }?.takeIf { it.isNotBlank() && scope.isNotBlank() }
                if (commands.isEmpty() && legacyId != null) {
                    db.insertWithOnConflict("license_commands", null, ContentValues().apply {
                        put("scope", scope); put("command_id", legacyId); put("txn_id", t.id)
                        put("state", "NOT_SENT"); put("pending", 1)
                    }, SQLiteDatabase.CONFLICT_IGNORE)
                } else if (commands.isEmpty()) {
                    val b = t.bundleId?.let { id ->
                        db.rawQuery("SELECT name FROM bundles WHERE id=?", arrayOf(id.toString())).use {
                            if (it.moveToFirst()) it.getString(0) else ""
                        }
                    }.orEmpty()
                    db.insertOrThrow("license_audit", null, ContentValues().apply {
                        put("scope", scope); put("txn_id", t.id)
                        put("details", "expired · local ${t.id} · $b".take(300)); put("created", System.currentTimeMillis())
                    })
                } else {
                    db.execSQL("UPDATE license_commands SET state='NOT_SENT',pending=1 WHERE scope=? AND txn_id=? AND state='QUEUED'",
                        arrayOf(scope, t.id))
                }
                updated = Math.addExact(updated, 1)
                db.update("txns", ContentValues().apply {
                    put("status", Status.WAITING)
                    put("note", "Not sent: rental expired. The shop must decide whether to resend. • ${t.note}")
                    put("updated", updated)
                }, "id=? AND status=?", arrayOf(t.id.toString(), t.status))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun recordExpiredRetry(txnId: Long) {
        val scope = Prefs(appCtx).licenseTenant
        val t = txn(txnId) ?: return
        val bundleName = t.bundleId?.let { bundle(it)?.name }.orEmpty()
        writableDatabase.insertOrThrow("license_audit", null, ContentValues().apply {
            put("scope", scope); put("txn_id", txnId)
            put("details", "expired · local $txnId · $bundleName".take(300)); put("created", System.currentTimeMillis())
        })
    }

    fun pendingNotSent(scope: String): List<String> =
        readableDatabase.rawQuery("SELECT command_id FROM license_commands WHERE scope=? AND state='NOT_SENT' AND pending=1 LIMIT 500",
            arrayOf(scope)).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    fun acknowledgeNotSent(scope: String, ids: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                db.execSQL("UPDATE license_commands SET pending=0 WHERE scope=? AND command_id=? AND state='NOT_SENT'",
                    arrayOf(scope, id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun quarantineNotSent(scope: String, ids: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                db.execSQL("UPDATE license_commands SET pending=2 WHERE scope=? AND command_id=? AND state='NOT_SENT' AND pending=1",
                    arrayOf(scope, id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun pendingExpiryAudit(scope: String): List<ExpiryAudit> =
        readableDatabase.rawQuery("SELECT id,details,created FROM license_audit WHERE scope=? ORDER BY id LIMIT 500",
            arrayOf(scope)).use { c -> buildList { while (c.moveToNext()) add(ExpiryAudit(c.getLong(0), c.getString(1), c.getLong(2))) } }

    fun acknowledgeExpiryAudit(scope: String, ids: List<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { db.delete("license_audit", "scope=? AND id=?", arrayOf(scope, it.toString())) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun update(id: Long, status: String, note: String? = null, bundleId: Long? = null, phone: String? = null) {
        val autoPattern = Regex("auto: customer main bundle \\(\\d+ of \\d+\\)")
        val autoNote = if (note != null && !autoPattern.containsMatchIn(note)) txn(id)?.note?.let {
            autoPattern.find(it)?.value
        } else null
        val v = ContentValues().apply {
            put("status", status); put("updated", System.currentTimeMillis())
            if (status == Status.QUEUED) {
                put("queued_at", License.trustedNow(Prefs(appCtx)) ?: 0L)
                put("queue_origin", "local")
            }
            if (note != null) put("note", if (autoNote != null && !note.contains(autoNote))
                listOf(note, autoNote).filter { it.isNotBlank() }.joinToString(" • ") else note)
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

    fun txnByTxid(txid: String): Txn? =
        readableDatabase.rawQuery("SELECT $txnCols FROM txns WHERE txid=?", arrayOf(txid))
            .use { c -> if (c.moveToFirst()) c.toTxn() else null }

    /** Transactions whose latest local version has not yet been accepted by sync. */
    fun unsyncedTxns(limit: Int = 150): List<Txn> =
        readableDatabase.rawQuery(
            """SELECT $txnCols FROM txns WHERE sync_revision>synced_revision
                AND NOT EXISTS (SELECT 1 FROM wallet_deposits WHERE txn_id=txns.id)
                AND NOT EXISTS (SELECT 1 FROM wallet_commands WHERE txn_id=txns.id)
                ORDER BY updated ASC,id ASC LIMIT $limit""",
            null
        ).use { c ->
            val out = ArrayList<Txn>()
            while (c.moveToNext()) out.add(c.toTxn())
            out
        }

    fun acknowledgeTxns(sent: List<Txn>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            sent.forEach { t ->
                db.execSQL("UPDATE txns SET synced_revision=? WHERE id=? AND sync_revision=?",
                    arrayOf(t.syncRevision, t.id, t.syncRevision))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    data class PendingPhoneData(val sends: Int, val reports: Int, val reviewReports: Int, val queued: Int)

    fun pendingPhoneData(tenant: String): PendingPhoneData {
        val db = readableDatabase
        fun count(sql: String, args: Array<String>? = null): Int =
            db.rawQuery(sql, args).use { c -> check(c.moveToFirst()); c.getInt(0) }
        val sends = count("""SELECT COUNT(*) FROM txns WHERE sync_revision>synced_revision
            AND NOT EXISTS (SELECT 1 FROM wallet_deposits WHERE txn_id=txns.id)
            AND NOT EXISTS (SELECT 1 FROM wallet_commands WHERE txn_id=txns.id)""")
        val commandReports = count("SELECT COUNT(*) FROM license_commands WHERE state='NOT_SENT' AND pending>0")
        val review = count("SELECT COUNT(*) FROM license_commands WHERE state='NOT_SENT' AND pending>0 AND (pending<>1 OR scope='' OR scope<>?)",
            arrayOf(tenant)) + count("SELECT COUNT(*) FROM license_audit WHERE scope='' OR scope<>?", arrayOf(tenant)) +
            count("""SELECT COUNT(*) FROM wallet_deposits d JOIN txns t ON t.id=d.txn_id
                WHERE d.tenant<>? AND (d.state='PENDING' OR (d.state='REFUSED' AND t.updated>d.last_sent_updated))""",
                arrayOf(tenant)) +
            count("SELECT COUNT(*) FROM wallet_commands WHERE tenant<>? AND result_pending=1", arrayOf(tenant))
        val audits = count("SELECT COUNT(*) FROM license_audit")
        val walletDeposits = count("""SELECT COUNT(*) FROM wallet_deposits d JOIN txns t ON t.id=d.txn_id
            WHERE d.state='PENDING' OR (d.state='REFUSED' AND t.updated>d.last_sent_updated)""")
        val walletResults = count("SELECT COUNT(*) FROM wallet_commands WHERE result_pending=1")
        val queued = count("SELECT COUNT(*) FROM txns WHERE status IN (?,?,?,?)",
            arrayOf(Status.QUEUED, Status.SENDING, Status.REFUND_QUEUED, Status.REFUNDING)) +
            count("SELECT COUNT(*) FROM incoming_sms WHERE status!='DONE'")
        return PendingPhoneData(sends, commandReports + audits + walletDeposits + walletResults, review, queued)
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
            db.execSQL("DELETE FROM delivery_types WHERE tenant=? AND bundle_id NOT IN (SELECT id FROM bundles)",
                arrayOf(Prefs(appCtx).licenseTenant))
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
                val tenant = Prefs(appCtx).licenseTenant
                if (tenant.isNotBlank())
                    db.execSQL("UPDATE delivery_types SET bundle_id=? WHERE tenant=? AND bundle_id=?",
                        arrayOf<Any>(-new, tenant, old))
            }
            db.execSQL("UPDATE txns SET bundle_id=-bundle_id WHERE bundle_id<0")
            db.execSQL("UPDATE customers SET bundle_id=-bundle_id WHERE bundle_id<0")
            db.execSQL("UPDATE delivery_types SET bundle_id=-bundle_id WHERE tenant=? AND bundle_id<0",
                arrayOf(Prefs(appCtx).licenseTenant))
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
        val ids = readableDatabase.rawQuery("""SELECT id FROM txns WHERE status=? AND updated<?
            AND note NOT LIKE '%Not sent: rental expired.%' AND note NOT LIKE '%App is locked:%'""",
            arrayOf(Status.WAITING, cut.toString()))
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
