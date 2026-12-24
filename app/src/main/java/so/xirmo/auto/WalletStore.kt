package so.xirmo.auto

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

internal class WalletStore(private val db: Db) {
    data class Customer(val payer: String, val customerId: String)
    data class Snapshot(val tenant: String, val customers: List<Customer>)
    data class Deposit(val txn: Txn, val tenant: String, val customerId: String, val operatorTxid: String)
    data class Receipt(val tenant: String, val kind: ReceiptImage.Kind, val confirmed: Boolean, val reference: String? = null)
    data class DepositInsert(val id: Long, val requiresReview: Boolean)
    data class Resolution(val tenant: String, val orderId: String, val renewalId: String, val outcome: String, val resolvedAt: Long)
    data class Evidence(val sender: String, val body: String, val receivedAt: Long)
    enum class SendStart { STARTED, BUSY, NOT_QUEUED }
    data class Command(
        val tenant: String, val id: String, val renewalId: String, val customerId: String,
        val bundleId: Long, val phone: String, val chargeAmount: Double, val ussdAmount: Double,
        val attempt: Int, val notBefore: Long, val expiresAt: Long, val window: WalletProtocol.TimeWindow,
        val txnId: Long? = null, val state: String = "QUEUED", val finishedAt: Long = 0,
        val note: String = "", val resultPending: Boolean = false,
        val manualRetry: Boolean = false, val supersedes: String = ""
    )

    fun customerId(tenant: String, payer: String): String? =
        db.readableDatabase.rawQuery("SELECT customer_id FROM wallet_customers WHERE tenant=? AND payer=?",
            arrayOf(tenant, payer)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun retainEvidence(sms: IncomingSms, body: String) {
        require(sms.walletTenant.isNotBlank() && sms.subscriptionId >= 0)
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val ids = sql.rawQuery(
                """SELECT c.id FROM wallet_commands c JOIN wallet_attempt_sims a
                    ON a.tenant=c.tenant AND a.command_id=c.id
                    WHERE c.tenant=? AND a.subscription_id=? AND c.state IN ('SENDING','UNKNOWN')
                    AND CAST(? AS INTEGER)>=a.started_at
                    AND (a.unknown_at=0 OR CAST(? AS INTEGER)<=a.unknown_at+CAST(? AS INTEGER))""",
                arrayOf(sms.walletTenant, sms.subscriptionId.toString(), sms.receivedAt.toString(),
                    sms.receivedAt.toString(), EVIDENCE_RETENTION_MS.toString())
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            ids.forEach { id ->
                sql.insertWithOnConflict("wallet_sms_evidence", null, ContentValues().apply {
                    put("tenant", sms.walletTenant); put("command_id", id); put("incoming_id", sms.id)
                    put("sender", sms.address); put("body", body); put("received_at", sms.receivedAt)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            sql.setTransactionSuccessful()
        } finally { sql.endTransaction() }
    }

    fun purgeEvidence(now: Long = System.currentTimeMillis()) {
        db.writableDatabase.delete("wallet_sms_evidence", "received_at<?",
            arrayOf((now - EVIDENCE_RETENTION_MS).toString()))
    }

    fun evidence(tenant: String, txnId: Long): List<Evidence> {
        if (tenant.isBlank()) return emptyList()
        purgeEvidence()
        return db.readableDatabase.rawQuery(
            """SELECT e.sender,e.body,e.received_at FROM wallet_sms_evidence e
                JOIN wallet_commands c ON c.tenant=e.tenant AND c.id=e.command_id
                WHERE e.tenant=? AND c.txn_id=? ORDER BY e.received_at,e.incoming_id""",
            arrayOf(tenant, txnId.toString())
        ).use { c ->
            buildList { while (c.moveToNext()) add(Evidence(c.getString(0), c.getString(1), c.getLong(2))) }
        }
    }

    fun reviewTransactions(tenant: String): List<Txn> {
        if (tenant.isBlank()) return emptyList()
        return db.readableDatabase.rawQuery(
            """SELECT c.txn_id FROM wallet_commands c LEFT JOIN wallet_resolutions r
                ON r.tenant=c.tenant AND r.order_id=c.id
                WHERE c.tenant=? AND c.txn_id IS NOT NULL
                AND ((c.state='UNKNOWN' AND (r.order_id IS NULL OR r.outcome='not_sent'))
                    OR (c.state='DONE' AND r.outcome='not_sent'))
                ORDER BY c.rowid DESC LIMIT 300""",
            arrayOf(tenant)
        ).use { c -> buildList {
            while (c.moveToNext()) add(checkNotNull(db.txn(c.getLong(0))) { "Wallet review transaction is missing" })
        } }
    }

    fun receipt(txnId: Long): Receipt? {
        db.readableDatabase.rawQuery("SELECT tenant,state,operator_txid FROM wallet_deposits WHERE txn_id=?",
            arrayOf(txnId.toString())).use { c ->
            if (c.moveToFirst()) return Receipt(c.getString(0), ReceiptImage.Kind.WALLET_DEPOSIT,
                c.getString(1) == "CREDITED", c.getString(2))
        }
        return commandForTxn(txnId)?.let {
            val outcome = resolution(it.tenant, it.id)?.outcome
            Receipt(it.tenant, ReceiptImage.Kind.WALLET_RENEWAL,
                it.state != "SENDING" && if (outcome != null)
                    WalletProtocol.resolutionStatus(outcome, it.state) == Status.DONE else it.state == "DONE")
        }
    }

    fun insertDeposit(
        tenant: String, customerId: String, payment: Parsed, dataPhone: String, sms: String,
        reviewReason: String? = null
    ): DepositInsert {
        require(tenant.isNotBlank() && customerId.isNotBlank())
        require(payment.operatorTxid != null)
        require(payment.amount.isFinite() && payment.amount > 0)
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val localId = WalletProtocol.localDepositId(tenant, payment.phone, payment.operatorTxid)
            val legacyExists = sql.rawQuery("SELECT 1 FROM txns WHERE txid=? LIMIT 1",
                arrayOf(payment.operatorTxid)).use { it.moveToFirst() }
            val reason = reviewReason ?: if (legacyExists)
                "Operator transaction ID already exists on this phone — review wallet payment" else null
            val id = db.insertTxn(localId, dataPhone, payment.amount, null,
                if (reason != null) Status.WAITING else Status.DEPOSIT,
                reason ?: "Wallet deposit — waiting for portal", sms, payment.phone)
            if (id != -1L) {
                check(sql.insertOrThrow("wallet_deposits", null, ContentValues().apply {
                    put("txn_id", id); put("tenant", tenant); put("customer_id", customerId)
                    put("state", if (reason != null) "REFUSED" else "PENDING")
                    put("payer", payment.phone); put("operator_txid", payment.operatorTxid)
                }) != -1L)
            } else {
                val exists = sql.rawQuery("SELECT 1 FROM wallet_deposits WHERE tenant=? AND payer=? AND operator_txid=?",
                    arrayOf(tenant, payment.phone, payment.operatorTxid)).use { it.moveToFirst() }
                check(exists) { "Wallet deposit identifier conflicts with another transaction" }
            }
            sql.setTransactionSuccessful()
            return DepositInsert(id, reason != null)
        } finally { sql.endTransaction() }
    }

    fun pendingDeposits(tenant: String): List<Deposit> =
        db.readableDatabase.rawQuery(
            "SELECT txn_id,customer_id,operator_txid FROM wallet_deposits WHERE tenant=? AND state='PENDING' ORDER BY txn_id",
            arrayOf(tenant)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    add(Deposit(checkNotNull(db.txn(id)) { "Wallet deposit transaction is missing" },
                        tenant, cursor.getString(1), cursor.getString(2)))
                }
            }
        }

    fun changedRefusedDeposits(tenant: String): List<Deposit> =
        db.readableDatabase.rawQuery(
            """SELECT d.txn_id,d.customer_id,d.operator_txid FROM wallet_deposits d JOIN txns t ON t.id=d.txn_id
                WHERE d.tenant=? AND d.state='REFUSED' AND t.updated>d.last_sent_updated ORDER BY d.txn_id""",
            arrayOf(tenant)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    add(Deposit(checkNotNull(db.txn(id)) { "Wallet deposit transaction is missing" },
                        tenant, cursor.getString(1), cursor.getString(2)))
                }
            }
        }

    fun markRefusedPushed(deposit: Deposit) {
        db.writableDatabase.execSQL(
            """UPDATE wallet_deposits SET last_sent_updated=?
                WHERE tenant=? AND txn_id=? AND state='REFUSED' AND last_sent_updated<?""",
            arrayOf(deposit.txn.updated, deposit.tenant, deposit.txn.id, deposit.txn.updated)
        )
    }

    fun acknowledgeDeposit(deposit: Deposit, credited: Boolean, reason: String, retryLater: Boolean): Boolean {
        if (!credited && (retryLater || reason == "wrong company" || reason == "tenantId missing")) return false
        if (!credited) require(reason in setOf("not a customer", "wallet off", "customer not active", "add-on off", "txid missing")) {
            "Unrecognised wallet deposit refusal"
        }
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val changed = sql.update("wallet_deposits", ContentValues().apply {
                put("state", if (credited) "CREDITED" else "REFUSED")
            }, "txn_id=? AND tenant=? AND state='PENDING'", arrayOf(deposit.txn.id.toString(), deposit.tenant))
            if (changed == 1) {
                check(sql.update("txns", ContentValues().apply {
                    put("status", if (credited) Status.DEPOSIT else Status.WAITING)
                    put("note", if (credited) "Wallet deposit ✓" else "Wallet deposit refused: $reason — review this payment")
                    put("updated", System.currentTimeMillis())
                }, "id=? AND txid=?", arrayOf(deposit.txn.id.toString(), deposit.txn.txid)) == 1) {
                    "Wallet deposit transaction no longer matches"
                }
            }
            sql.setTransactionSuccessful()
            return changed == 1
        } finally { sql.endTransaction() }
    }

    fun command(tenant: String, id: String): Command? =
        db.readableDatabase.rawQuery(
            """SELECT renewal_id,customer_id,bundle_id,phone,charge_amount,ussd_amount,attempt,
                not_before,expires_at,boot_count,start_elapsed,expiry_elapsed,txn_id,state,finished_at,note,result_pending,
                manual_retry,supersedes
                FROM wallet_commands WHERE tenant=? AND id=?""", arrayOf(tenant, id)
        ).use { c ->
            if (!c.moveToFirst()) null else Command(tenant, id, c.getString(0), c.getString(1), c.getLong(2),
                c.getString(3), c.getDouble(4), c.getDouble(5), c.getInt(6), c.getLong(7), c.getLong(8),
                WalletProtocol.TimeWindow(c.getInt(9), c.getLong(10), c.getLong(11)),
                if (c.isNull(12)) null else c.getLong(12), c.getString(13), c.getLong(14),
                c.getString(15), c.getInt(16) != 0, c.getInt(17) != 0, c.getString(18))
        }

    fun resolution(tenant: String, orderId: String): Resolution? =
        db.readableDatabase.rawQuery(
            "SELECT renewal_id,outcome,resolved_at FROM wallet_resolutions WHERE tenant=? AND order_id=?",
            arrayOf(tenant, orderId)
        ).use { c ->
            if (c.moveToFirst()) Resolution(tenant, orderId, c.getString(0), c.getString(1), c.getLong(2)) else null
        }

    fun applyResolution(resolution: Resolution, serverTime: Long) {
        require(resolution.tenant.isNotBlank() && resolution.orderId.isNotBlank() &&
            resolution.renewalId.isNotBlank() && resolution.outcome in setOf("sent", "not_sent") &&
            resolution.resolvedAt > 0 && serverTime > 0)
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val existing = resolution(resolution.tenant, resolution.orderId)
            require(existing == null || (existing.renewalId == resolution.renewalId && existing.outcome == resolution.outcome)) {
                "Conflicting wallet resolution"
            }
            if (existing == null) sql.insertOrThrow("wallet_resolutions", null, ContentValues().apply {
                put("tenant", resolution.tenant); put("order_id", resolution.orderId); put("renewal_id", resolution.renewalId)
                put("outcome", resolution.outcome); put("resolved_at", resolution.resolvedAt)
            })
            command(resolution.tenant, resolution.orderId)?.let { command ->
                require(command.renewalId == resolution.renewalId) { "Wallet resolution does not match the order" }
                val resolvedCommand = if (command.state == "QUEUED") {
                    val note = "Shop resolved the order before this phone sent it"
                    sql.update("wallet_commands", ContentValues().apply {
                        put("state", "EXPIRED"); put("finished_at", serverTime)
                        put("note", note)
                        put("result_pending", 1)
                    }, "tenant=? AND id=? AND state='QUEUED'", arrayOf(command.tenant, command.id))
                    command.copy(state = "EXPIRED", note = note)
                } else command
                if (command.state != "SENDING")
                    updateResolvedTxn(sql, resolvedCommand, resolution, resolvedCommand.state)
            }
            sql.setTransactionSuccessful()
        } finally { sql.endTransaction() }
    }

    private fun updateResolvedTxn(sql: SQLiteDatabase, command: Command, resolution: Resolution, state: String) {
        val id = command.txnId ?: return
        val status = WalletProtocol.resolutionStatus(resolution.outcome, state)
        val decision = if (status == Status.UNKNOWN)
            "Shop marked not sent, but phone confirmed sending — review immediately"
        else if (resolution.outcome == "sent") "Shop confirmed sent"
        else "Shop confirmed not sent"
        val note = listOf(decision, "Wallet renewal", command.note).filter { it.isNotBlank() }.joinToString(" • ")
        sql.execSQL("""UPDATE txns SET status=?,note=?,updated=?
            WHERE id=? AND (status<>? OR note<>?)""",
            arrayOf(status, note, System.currentTimeMillis(), id, status, note))
    }

    fun pendingResults(tenant: String): List<Command> =
        db.readableDatabase.rawQuery("SELECT id FROM wallet_commands WHERE tenant=? AND result_pending=1 AND finished_at>0 ORDER BY rowid",
            arrayOf(tenant)).use { c ->
            buildList { while (c.moveToNext()) add(checkNotNull(command(tenant, c.getString(0)))) }
        }

    fun pendingTransactions(tenant: String): List<Txn> =
        db.readableDatabase.rawQuery(
            """SELECT txn_id FROM wallet_commands WHERE tenant=? AND txn_id IS NOT NULL
                AND (state IN ('QUEUED','SENDING') OR result_pending=1) ORDER BY rowid""",
            arrayOf(tenant)
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(checkNotNull(db.txn(c.getLong(0))) { "Wallet renewal transaction is missing" })
            }
        }

    fun refreshWindows(tenant: String, serverTime: Long, started: Long, received: Long, boot: Int) {
        require(serverTime > 0 && boot >= 0 && received >= started) { "Cannot verify wallet server time" }
        db.writableDatabase.update("wallet_commands", ContentValues().apply { put("finished_at", serverTime) },
            "tenant=? AND result_pending=1 AND finished_at=0", arrayOf(tenant))
        val commands = db.readableDatabase.rawQuery(
            "SELECT id,not_before,expires_at FROM wallet_commands WHERE tenant=? AND state='QUEUED'",
            arrayOf(tenant)
        ).use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getLong(1), c.getLong(2))) }
        }
        for ((id, notBefore, expiresAt) in commands) {
            val window = WalletProtocol.timeWindow(serverTime, notBefore, expiresAt, started, received, boot)
                ?: throw IllegalStateException("Cannot verify wallet command expiry")
            db.writableDatabase.update("wallet_commands", ContentValues().apply {
                put("boot_count", window.bootCount); put("start_elapsed", window.notBeforeElapsed)
                put("expiry_elapsed", window.expiresElapsed)
            }, "tenant=? AND id=? AND state='QUEUED'", arrayOf(tenant, id))
        }
    }

    fun expireQueued(tenant: String, boot: Int, elapsed: Long): Boolean {
        val ids = db.readableDatabase.rawQuery(
            """SELECT id FROM wallet_commands WHERE tenant=? AND state='QUEUED'
                AND boot_count=? AND expiry_elapsed<=?""",
            arrayOf(tenant, boot.toString(), elapsed.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        ids.forEach { id ->
            command(tenant, id)?.let {
                finish(it, WalletProtocol.Result.EXPIRED, "Expired before sending",
                    WalletProtocol.serverTimeUpperBound(it.expiresAt, it.window, boot, elapsed) ?: 0)
            }
        }
        return ids.isNotEmpty()
    }

    fun expireReceiveOnly(tenant: String, finishedAt: Long): Boolean {
        val ids = db.readableDatabase.rawQuery(
            "SELECT id FROM wallet_commands WHERE tenant=? AND state='QUEUED'", arrayOf(tenant)
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        ids.forEach { id ->
            command(tenant, id)?.let {
                finish(it, WalletProtocol.Result.EXPIRED, "Receive-only phone cannot send renewals", finishedAt)
            }
        }
        return ids.isNotEmpty()
    }

    fun recoverInterrupted(): Boolean {
        val ids = db.readableDatabase.rawQuery("SELECT tenant,id FROM wallet_commands WHERE state='SENDING'", null)
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }
        ids.forEach { (tenant, id) ->
            command(tenant, id)?.let { finish(it, WalletProtocol.Result.UNKNOWN, "Phone stopped while sending; review before retrying", 0) }
        }
        return ids.isNotEmpty()
    }

    fun acknowledgeResult(result: Command) {
        db.writableDatabase.update("wallet_commands", ContentValues().apply { put("result_pending", 0) },
            "tenant=? AND id=? AND result_pending=1 AND state=? AND finished_at=? AND note=?",
            arrayOf(result.tenant, result.id, result.state, result.finishedAt.toString(), result.note))
    }

    fun confirmLateSuccess(command: Command, note: String, finishedAt: Long): Boolean {
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val changed = sql.update("wallet_commands", ContentValues().apply {
                put("state", "DONE"); put("finished_at", finishedAt)
                put("note", note); put("result_pending", 1)
            }, "tenant=? AND id=? AND state='UNKNOWN'", arrayOf(command.tenant, command.id))
            if (changed == 1 && command.txnId != null) {
                check(sql.update("txns", ContentValues().apply {
                    put("status", Status.DONE); put("note", "Wallet renewal • $note")
                    put("updated", System.currentTimeMillis())
                }, "id=?", arrayOf(command.txnId.toString())) == 1) { "Wallet renewal transaction is missing" }
                resolution(command.tenant, command.id)?.let {
                    updateResolvedTxn(sql, command.copy(note = note), it, "DONE")
                }
            }
            sql.setTransactionSuccessful()
            return changed == 1
        } finally { sql.endTransaction() }
    }

    private fun hasOpenSend(sql: SQLiteDatabase, phone: String, bundleId: Long, excludeId: Long): Boolean =
        sql.rawQuery(
            """SELECT t.phone FROM txns t
                LEFT JOIN wallet_commands c ON c.txn_id=t.id
                LEFT JOIN wallet_resolutions r ON r.tenant=c.tenant AND r.order_id=c.id
                WHERE t.id<>? AND t.bundle_id=?
                AND ((c.id IS NULL AND t.status IN ('SENDING','WAITING','UNKNOWN'))
                    OR (c.id IS NOT NULL AND (c.state='SENDING' OR (c.state='UNKNOWN' AND r.order_id IS NULL))))
                """, arrayOf(excludeId.toString(), bundleId.toString())
        ).use { c ->
            var found = false
            while (c.moveToNext() && !found) found = SomaliPhone.normalize(c.getString(0)) == phone
            found
        }

    fun insertCommand(command: Command, receiveOnly: Boolean, serverTime: Long): Boolean {
        require(command.tenant.isNotBlank() && command.id.isNotBlank() && command.renewalId.isNotBlank())
        require(command.customerId.isNotBlank() && command.bundleId > 0 && SomaliPhone.isValid(command.phone))
        require(command.chargeAmount.isFinite() && command.chargeAmount > 0 &&
            command.ussdAmount.isFinite() && command.ussdAmount > 0 && command.attempt > 0 && serverTime > 0)
        require(WalletProtocol.validRetry(command.renewalId, command.manualRetry, command.supersedes)) {
            "Invalid wallet manual retry"
        }
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val existing = command(command.tenant, command.id)
            if (existing != null) {
                require(existing.renewalId == command.renewalId && existing.customerId == command.customerId &&
                    existing.bundleId == command.bundleId && existing.phone == command.phone &&
                    existing.chargeAmount == command.chargeAmount && existing.ussdAmount == command.ussdAmount &&
                    existing.attempt == command.attempt && existing.notBefore == command.notBefore &&
                    existing.expiresAt == command.expiresAt && existing.manualRetry == command.manualRetry &&
                    existing.supersedes == command.supersedes) { "Conflicting wallet command" }
                sql.setTransactionSuccessful()
                return false
            }
            var supersededSent = false
            var supersededOpen = false
            if (command.manualRetry && !receiveOnly) {
                sql.rawQuery(
                    """SELECT 1 FROM wallet_commands c LEFT JOIN wallet_resolutions r
                        ON r.tenant=c.tenant AND r.order_id=c.id
                        WHERE c.tenant=? AND c.renewal_id=?
                        AND (c.state='DONE' OR r.outcome='sent') LIMIT 1""",
                    arrayOf(command.tenant, command.supersedes)
                ).use { supersededSent = it.moveToFirst() }
                sql.rawQuery(
                    """SELECT 1 FROM wallet_commands c WHERE c.tenant=? AND c.renewal_id=?
                        AND c.state IN ('QUEUED','SENDING') LIMIT 1""",
                    arrayOf(command.tenant, command.supersedes)
                ).use { supersededOpen = it.moveToFirst() }
            }
            val blocked = !receiveOnly && (supersededSent || sql.rawQuery(
                """SELECT 1 FROM wallet_commands WHERE tenant=? AND renewal_id=?
                    AND state NOT IN ('FAILED','EXPIRED','BUNDLE_MISMATCH','BUSY') LIMIT 1""",
                arrayOf(command.tenant, command.renewalId)
            ).use { it.moveToFirst() })
            val busy = !receiveOnly && !blocked && (supersededOpen || hasOpenSend(sql, command.phone, command.bundleId, -1))
            val id = if (blocked) null else db.insertTxn("W${command.id}", command.phone, 0.0, command.bundleId,
                if (receiveOnly || busy) Status.REJECTED else Status.QUEUED,
                when {
                    receiveOnly -> "Wallet renewal • Receive-only phone cannot send renewals"
                    busy -> "Wallet renewal • Another send to this number and bundle needs review"
                    else -> "Wallet renewal"
                }, "")
            check(id != -1L) { "Wallet command transaction already exists" }
            sql.insertOrThrow("wallet_commands", null, ContentValues().apply {
                put("tenant", command.tenant); put("id", command.id); put("renewal_id", command.renewalId)
                put("customer_id", command.customerId); if (id == null) putNull("txn_id") else put("txn_id", id)
                put("bundle_id", command.bundleId); put("phone", command.phone)
                put("charge_amount", command.chargeAmount); put("ussd_amount", command.ussdAmount)
                put("attempt", command.attempt); put("not_before", command.notBefore); put("expires_at", command.expiresAt)
                put("manual_retry", if (command.manualRetry) 1 else 0); put("supersedes", command.supersedes)
                put("boot_count", command.window.bootCount); put("start_elapsed", command.window.notBeforeElapsed)
                put("expiry_elapsed", command.window.expiresElapsed)
                put("state", if (receiveOnly) "EXPIRED" else if (blocked) "SKIPPED_DUPLICATE" else if (busy) "BUSY" else "QUEUED")
                put("finished_at", if (receiveOnly || busy) serverTime else if (blocked)
                    WalletProtocol.serverTimeUpperBound(command.expiresAt, command.window,
                        command.window.bootCount, android.os.SystemClock.elapsedRealtime()) ?: 0 else 0)
                put("note", if (receiveOnly) "Receive-only phone cannot send renewals"
                    else if (busy) "Another send to this number and bundle needs review" else "")
                put("result_pending", if (blocked || receiveOnly || busy) 1 else 0)
            })
            sql.setTransactionSuccessful()
            return true
        } finally { sql.endTransaction() }
    }

    fun commandForTxn(txnId: Long): Command? =
        db.readableDatabase.rawQuery("SELECT tenant,id FROM wallet_commands WHERE txn_id=?",
            arrayOf(txnId.toString())).use { c -> if (c.moveToFirst()) command(c.getString(0), c.getString(1)) else null }

    fun finish(command: Command, result: WalletProtocol.Result, note: String, finishedAt: Long) {
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            val changed = sql.update("wallet_commands", ContentValues().apply {
                put("state", result.name); put("finished_at", finishedAt)
                put("note", note); put("result_pending", 1)
            }, "tenant=? AND id=? AND state IN ('QUEUED','SENDING')", arrayOf(command.tenant, command.id))
            if (changed == 1 && command.txnId != null) {
                if (result == WalletProtocol.Result.UNKNOWN) {
                    sql.update("wallet_attempt_sims", ContentValues().apply {
                        put("unknown_at", System.currentTimeMillis())
                    }, "tenant=? AND command_id=?", arrayOf(command.tenant, command.id))
                }
                val status = when (result) {
                    WalletProtocol.Result.DONE -> Status.DONE
                    WalletProtocol.Result.UNKNOWN -> Status.UNKNOWN
                    else -> Status.REJECTED
                }
                check(sql.update("txns", ContentValues().apply {
                    put("status", status); put("note", listOf("Wallet renewal", note).filter { it.isNotBlank() }.joinToString(" • "))
                    put("updated", System.currentTimeMillis())
                }, "id=?", arrayOf(command.txnId.toString())) == 1) { "Wallet renewal transaction is missing" }
                resolution(command.tenant, command.id)?.let {
                    updateResolvedTxn(sql, command.copy(note = note), it, result.name)
                }
            }
            sql.setTransactionSuccessful()
        } finally { sql.endTransaction() }
    }

    fun markSending(command: Command, subscriptionId: Int): SendStart {
        require(subscriptionId >= 0) { "Wallet send requires a known SIM" }
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            if (hasOpenSend(sql, command.phone, command.bundleId, command.txnId ?: -1)) {
                sql.setTransactionSuccessful()
                return SendStart.BUSY
            }
            val changed = sql.update("wallet_commands", ContentValues().apply { put("state", "SENDING") },
                "tenant=? AND id=? AND state='QUEUED'", arrayOf(command.tenant, command.id))
            if (changed == 1 && command.txnId != null) {
                check(sql.update("txns", ContentValues().apply {
                    put("status", Status.SENDING); put("updated", System.currentTimeMillis())
                }, "id=? AND status=?", arrayOf(command.txnId.toString(), Status.QUEUED)) == 1) {
                    "Wallet transaction is not queued"
                }
                sql.insertOrThrow("wallet_attempt_sims", null, ContentValues().apply {
                    put("tenant", command.tenant); put("command_id", command.id)
                    put("subscription_id", subscriptionId); put("started_at", System.currentTimeMillis())
                })
            }
            sql.setTransactionSuccessful()
            return if (changed == 1) SendStart.STARTED else SendStart.NOT_QUEUED
        } finally { sql.endTransaction() }
    }

    companion object {
        private const val EVIDENCE_RETENTION_MS = 7L * 24 * 60 * 60 * 1000

        fun replaceSnapshot(sql: SQLiteDatabase, snapshot: Snapshot) {
            require(snapshot.tenant.isNotBlank())
            sql.delete("wallet_customers", "tenant=?", arrayOf(snapshot.tenant))
            snapshot.customers.forEach { customer ->
                require(customer.payer.isNotBlank() && customer.customerId.isNotBlank())
                sql.insertOrThrow("wallet_customers", null, ContentValues().apply {
                    put("tenant", snapshot.tenant); put("payer", customer.payer); put("customer_id", customer.customerId)
                })
            }
        }
    }
}
