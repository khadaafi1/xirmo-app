package so.xirmo.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        XirmoApp.ensureZone()
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        Crash.install(ctx)
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val subId = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))
        val app = ctx.applicationContext
        val items = msgs.groupBy { it.originatingAddress ?: "" }.map { (addr, parts) -> addr to parts.joinToString("") { it.messageBody ?: "" } }
        if (items.isEmpty()) return
        val pr = goAsync()
        RECEIVER.execute {
            try {
                val db = Db.get(app)
                items.filter { it.second.isNotBlank() }.forEach { (addr, body) ->
                    try {
                        synchronized(SessionGuard) {
                            val prefs = Prefs(app)
                            val tenant = if (WalletProtocol.ENABLED && !prefs.phoneSessionInvalid &&
                                SmsParser.senderTrusted(prefs, addr)) prefs.walletTenantId else ""
                            db.storeIncomingSms(addr, body, subId, tenant)
                        }
                    } catch (e: Exception) {
                        Crash.log(app, "sms inbox", e)
                    }
                }
                enqueuePending(app)
            } catch (e: Exception) {
                Crash.log(app, "sms inbox", e)
            } finally { pr.finish() }
        }
    }

    companion object {
        private const val WORK_NAME = "incoming-sms"
        private val RECEIVER = Executors.newSingleThreadExecutor()

        fun resumePending(ctx: Context) {
            val app = ctx.applicationContext
            RECEIVER.execute { try { enqueuePending(app) } catch (e: Exception) { Crash.log(app, "sms inbox resume", e) } }
        }

        private fun enqueuePending(ctx: Context) {
            if (Db.get(ctx).pendingIncomingSms().isEmpty()) return
            val request = OneTimeWorkRequestBuilder<IncomingSmsWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx)
                .beginUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
                .enqueue().result.get(8, TimeUnit.SECONDS)
        }
    }
}

class IncomingSmsWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        return try {
            val db = Db.get(app)
            while (true) {
                val pending = db.pendingIncomingSms()
                if (pending.isEmpty()) break
                for (sms in pending) {
                    try {
                        if (WalletProtocol.ENABLED && sms.walletTenant.isNotBlank() && sms.subscriptionId >= 0) {
                            val prefs = Prefs(app)
                            val pins = (listOf(prefs.pin) + (0..2).map(prefs::simPin)).filter { it.length >= 3 }.distinct()
                            val masked = pins.fold(sms.body) { text, pin -> text.replace(pin, "••••") }
                            WalletStore(db).retainEvidence(sms, masked)
                        }
                        val simName = if (sms.subscriptionId >= 0) SimHelper.nameOfSub(app, sms.subscriptionId) else ""
                        Incoming.handle(app, sms.address, sms.body, simName)
                        db.completeIncomingSms(sms.id)
                    } catch (e: Exception) {
                        Crash.log(app, "sms processing", e)
                        return Result.retry()
                    }
                }
            }
            Result.success()
        } catch (e: Exception) {
            Crash.log(app, "sms processing", e)
            Result.retry()
        }
    }
}

object Incoming {
    /** "REG 615xxxxxx" — macmiilku wuxuu ka soo diraa number-ka datada (tusaale Somtel), kuna qoraa number-ka EVC. */
    private val REG = Regex("(?i)^\\s*(REG|DIIWAAN|XIRMO)\\s*[:\\-]?\\s*(\\+?[0-9][0-9 ]{7,15})\\s*$")
    private const val DAY = 86_400_000L

    private val SENT = Regex("(?i)(u dirtay|u shubtay|ku shubtay|lagu shubay|la shubay|waad iibsatay|waxaad iibsatay|la iibsaday|" +
        "la hawlgeliyay|hawlgeliyay|you have sent|has been sent|sent to|transferred|purchased|you have bought|activated|successfully)")
    private val RECEIVED = Regex("(?i)(heshay|helay|received|you have received)")

    /** Number-yada shirkaddu SMS ku xaqiijisay (number → waqti) — haddii SMS-ku yimaado ka hor intaan popup-ku dhammaan */
    private val recent = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val typedRecent = java.util.concurrent.ConcurrentHashMap<Long, Pair<Long, Long>>()
    fun confirmedRecently(phone: String, withinMs: Long = 180_000L): Boolean {
        val number = SomaliPhone.normalize(phone)
        if (!SomaliPhone.isValid(number)) return false
        val t = recent[number] ?: return false
        return System.currentTimeMillis() - t < withinMs
    }

    fun confirmedForJob(job: QueueManager.Job, withinMs: Long = 180_000L): Boolean {
        val (started, received) = typedRecent[job.txnId] ?: return false
        return started == job.startedAt && System.currentTimeMillis() - received in 0 until withinMs
    }

    fun clearJobConfirmation(job: QueueManager.Job) {
        typedRecent.computeIfPresent(job.txnId) { _, value -> if (value.first == job.startedAt) null else value }
    }

    /** An official wallet SMS saying money / a bundle was SENT (not received). */
    fun isSentSms(ctx: Context, address: String, body: String): Boolean {
        val a = address.trim()
        val official = a.any { it.isLetter() } || a.filter { it.isDigit() }.length in 1..6 || SmsParser.senderTrusted(Prefs(ctx), a)
        return official && SENT.containsMatchIn(body) && !RECEIVED.containsMatchIn(body)
    }

    /** SMS "waxaad u dirtay / lagu shubay … 710000594" → dalabka la isku dayay ee number-kaas → DONE. */
    private fun confirmSent(ctx: Context, address: String, body: String): String? {
        val prefs = Prefs(ctx)
        val job = QueueManager.current
        if (job != null && job.kind == "send" && job.deliveryType != DeliveryType.LEGACY &&
            job.dialStarted && job.deliverySmsSender.isNotBlank() &&
            job.deliverySmsSender.equals(address.trim(), ignoreCase = true) && SmsParser.senderTrusted(prefs, address) &&
            DeliveryConfirmation.matches(job.deliveryType, body, job.deliveryPhone, job.deliveryAmount) &&
            Db.get(ctx).txn(job.txnId)?.attempts == 0 &&
            !Db.get(ctx).hasSimilarRecentTxn(job)) {
            typedRecent[job.txnId] = job.startedAt to System.currentTimeMillis()
            return "Operator confirmation received for the active send."
        }
        // Kaliya shirkad (magac ama short code) — ma aha number caadi ah (macmiil ma been abuuri karo)
        val a = address.trim()
        val official = a.any { it.isLetter() } || a.filter { it.isDigit() }.length in 1..6 || SmsParser.senderTrusted(Prefs(ctx), a)
        if (!official) return null
        if (!SENT.containsMatchIn(body) || RECEIVED.containsMatchIn(body)) return null
        val digits = body.filter { it.isDigit() }
        val db = Db.get(ctx)
        val since = System.currentTimeMillis() - 20 * 60_000L
        val cands = (db.txns(Status.WAITING, 50) + db.txns(Status.SENDING, 20))
            .filter { it.updated >= since && SomaliPhone.isValid(it.phone) && digits.contains(it.phone) &&
                db.deliveryAttemptType(it.id) == DeliveryType.LEGACY &&
                WalletStore(db).commandForTxn(it.id) == null }
        cands.forEach { recent[it.phone] = System.currentTimeMillis() }
        var t = cands.filter { it.status == Status.WAITING && it.note.hasAny("Tallaabooyinka USSD", "USSD steps") }.maxByOrNull { it.updated }
        if (t == null && cands.isEmpty()) {
            // SMS-ku number ma laha (tusaale magaca macmiilka oo keliya) → lacagta ku beeg, 10 daqiiqo gudahood, hal dalab oo keliya
            val amt = SmsParser.parse(Prefs(ctx), body).first?.amount
                ?: Regex("(?i)(?:\\$|usd)\\s?([0-9]+(?:[.,][0-9]+)?)").find(body)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
            if (amt != null && amt > 0) {
                val near = db.txns(Status.WAITING, 50).filter {
                    it.updated >= System.currentTimeMillis() - 10 * 60_000L && it.note.hasAny("Tallaabooyinka USSD", "USSD steps") &&
                        db.deliveryAttemptType(it.id) == DeliveryType.LEGACY &&
                        WalletStore(db).commandForTxn(it.id) == null &&
                        (kotlin.math.abs(it.amount - amt) < 0.001 || it.bundleId?.let { b -> db.bundle(b)?.price }?.let { p -> kotlin.math.abs(p - amt) < 0.001 } == true)
                }
                if (near.size == 1) t = near[0]
            }
        }
        if (t == null) return if (cands.isNotEmpty()) "Confirmation SMS: ${cands.first().phone} (still sending)" else null
        db.update(t.id, Status.DONE, "✅ The operator confirmed by SMS:\n$body\n\n— earlier —\n${t.note}")
        t.bundleId?.let { db.bundle(it) }?.operator?.let { op -> try { Balance.fromSms(ctx, op, body) } catch (_: Exception) {} }
        Audit.log(Prefs(ctx), "xaqiijin:sms", "${t.phone} $${fmt(t.amount)}")
        SyncManager.syncSoon(ctx)
        return "Xaqiijin: ${t.phone} → Sent ✅"
    }

    /** "Haraagaagu waa USD1.78" / "Your balance is $5" → haraaga wallet-ka (xisaabta dashboard-ka). */
    private fun recordWallet(prefs: Prefs, address: String, body: String) {
        val m = Regex("(?i)(haraag\\w*|balance|hadhaag\\w*)[^0-9$]{0,25}(?:usd|\\$)?\\s?([0-9]+(?:[.,][0-9]+)?)").find(body) ?: return
        val v = m.groupValues[2].replace(",", ".").toDoubleOrNull() ?: return
        if (!SmsParser.senderTrusted(prefs, address)) return
        val o = try { org.json.JSONObject(prefs.wallets) } catch (e: Exception) { org.json.JSONObject() }
        o.put(address.trim().ifBlank { "Wallet" }, org.json.JSONObject().put("v", v).put("t", System.currentTimeMillis()))
        prefs.wallets = o.toString()
    }

    /**
     * Purchase confirmation from the company ("…waad u shubtay … haraagaagu waa $16.18") on SIM n →
     * update the balance of the company whose bundles go out on that SIM, right away.
     */
    private fun simBalance(ctx: Context, prefs: Prefs, address: String, body: String, simName: String) {
        val a = address.trim()
        val official = a.any { it.isLetter() } || a.filter { it.isDigit() }.length in 1..6 || SmsParser.senderTrusted(prefs, a)
        if (!official || !(SENT.containsMatchIn(body) || Balance.isStatement(body)) || Balance.parseStrict(body) == null) return
        val slot = Regex("SIM (\\d+)").find(simName)?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: return
        Balance.checks(prefs).map { it.operator }.firstOrNull { op -> SimHelper.simFor(ctx, op)?.slot == slot }
            ?.let { op -> try { Balance.fromSms(ctx, op, body) } catch (_: Exception) {} }
    }

    /** Habka kirada: taleefanka superadmin-ka — lacagta dukaamada (EVC…) → portal-ka ayaa kirada kordhinaya. */
    private fun rentSms(ctx: Context, prefs: Prefs, address: String, body: String): String {
        if (!SmsParser.senderTrusted(prefs, address)) return "Ignored: '$address' is not a trusted operator"
        if (!SmsParser.isPaymentSms(prefs, body)) return "Ignored: the SMS is not a received payment"
        val (p, err) = SmsParser.parse(prefs, body)
        if (p == null) return "Rental: SMS not understood — $err"
        val arr = try { org.json.JSONArray(prefs.pendingRent) } catch (e: Exception) { org.json.JSONArray() }
        arr.put(org.json.JSONObject().put("payer", p.phone).put("amount", p.amount).put("txid", p.txid).put("sms", body.take(300)))
        prefs.pendingRent = arr.toString()
        SyncManager.syncNow(ctx)
        return "Rental: $${fmt(p.amount)} ka timid ${p.phone} → sent to the portal"
    }

    data class Decision(val bundle: Xirmo?, val dataPhone: String, val status: String, val note: String)

    /** Waxaa loo isticmaalaa SMS dhab ah iyo tijaabada Settings-ka. Wuxuu soo celiyaa sharaxaad. */
    fun handle(ctx: Context, address: String, body: String, simName: String = ""): String {
        val prefs = Prefs(ctx)
        if (prefs.userRole == "superadmin") return rentSms(ctx, prefs, address, body)
        recordWallet(prefs, address, body)
        simBalance(ctx, prefs, address, body, simName)
        // SMS-ka shirkadda ee xaqiijinaya in xirmadu/lacagtu baxday → dalabka Waiting-ka ku jira "Waa la diray ✅"
        confirmSent(ctx, address, body)?.let { return it }
        if (prefs.deviceRole == "send") return "Ignored: this phone only sends bundles"

        REG.find(body.trim())?.let { m -> return register(ctx, address, m.groupValues[2]) }

        if (!SmsParser.senderTrusted(prefs, address)) return "Ignored: '$address' is not a trusted operator"
        if (!SmsParser.isPaymentSms(prefs, body)) return "Ignored: the SMS is not a received payment"

        val db = Db.get(ctx)
        val (p, err) = SmsParser.parse(prefs, body)
        if (p == null) {
            val id = db.insertTxn(
                "H" + SmsParser.sha1(body).take(16), "", 0.0, null,
                Status.WAITING, "SMS not fully understood: $err", body
            )
            if (id != -1L) Notif.waiting(ctx, "SMS not understood — check manually")
            return "Waiting list: $err"
        }

        if (WalletProtocol.ENABLED) {
            val walletResult = synchronized(SessionGuard) {
                val tenant = prefs.walletTenantId
                check(tenant.isNotBlank()) { "Waiting for a company wallet sync before processing payments" }
                val customerId = WalletStore(db).customerId(tenant, p.phone)
                val customer = db.customerFor(p.phone)
                fun review(reason: String, dataPhone: String): String {
                    val reference = p.operatorTxid ?: p.txid.takeIf { it.isNotBlank() }
                        ?: ("H" + SmsParser.sha1(body).take(16))
                    val deposit = WalletStore(db).insertDeposit(
                        tenant, checkNotNull(customerId), p.copy(operatorTxid = reference), dataPhone, body, reason)
                    if (deposit.id != -1L) { Notif.payment(ctx, deposit.id); SyncManager.syncSoon(ctx) }
                    return "Waiting list: $reason"
                }
                if (customerId == null) null
                else if (customer == null || customer.custId != customerId) {
                    review("Wallet customer information is out of sync — review payment", p.phone)
                } else if (customer.status != "active") null
                else if (p.operatorTxid == null) {
                    review("Wallet deposit has no operator transaction ID — review payment", customer.dataPhone)
                } else {
                    val deposit = WalletStore(db).insertDeposit(tenant, customerId, p, customer.dataPhone, body)
                    if (deposit.id == -1L) "Ignored: transaction ${p.txid} was already recorded"
                    else {
                        Sounds.cash(ctx); SyncManager.syncSoon(ctx)
                        if (deposit.requiresReview) {
                            Notif.payment(ctx, deposit.id)
                            "Waiting list: operator transaction ID needs review"
                        } else "Wallet deposit: waiting for portal confirmation"
                    }
                }
            }
            if (walletResult != null) return walletResult
        }

        val d = decide(ctx, prefs, db, p.phone, p.amount)
        val note = listOf(if (simName.isNotBlank()) "Received on $simName" else "", d.note)
            .filter { it.isNotBlank() }.joinToString(" • ")
        val id = db.insertTxn(p.txid, d.dataPhone, p.amount, d.bundle?.id, d.status, note, body, payer = p.phone)
        if (id == -1L) return "Ignored: transaction ${p.txid} was already recorded"
        Sounds.cash(ctx)
        SyncManager.syncSoon(ctx)

        return when (d.status) {
            Status.WAITING -> {
                Notif.payment(ctx, id)
                "Waiting list: ${d.note}"
            }
            Status.FORWARD -> {
                SyncManager.syncNow(ctx)
                "Forwarded to the sending phone: ${d.bundle!!.name} → ${d.dataPhone}"
            }
            else -> {
                QueueManager.kick(ctx)
                "Added to the queue: ${d.bundle!!.name} → ${d.dataPhone}"
            }
        }
    }

    internal fun customerBundle(customer: Customer, bundle: (Long) -> Xirmo?): Pair<Xirmo, Int>? =
        customer.allBundles.takeIf { customer.status == "active" }?.withIndex()?.firstNotNullOfOrNull { (index, id) ->
            bundle(id)?.takeIf { it.active }?.let { it to index + 1 }
        }

    internal fun underpaid(amount: Double, price: Double): Boolean = amount + 0.001 < price

    /** Select the first available registered bundle, then apply the normal sending safeguards. */
    fun decide(ctx: Context, prefs: Prefs, db: Db, payer: String, amount: Double): Decision {
        val licensed = License.active(prefs)
        val auto = prefs.autoEnabled && licensed
        val cust = db.customerFor(SmsParser.normalizePhone(prefs, payer))
        val dataPhone = cust?.dataPhone ?: payer
        if (WalletProtocol.ENABLED) {
            val tenant = prefs.walletTenantId
            if (tenant.isBlank())
                return Decision(null, dataPhone, Status.WAITING, "Wallet company is not yet synced — review payment")
            if (WalletStore(db).customerId(tenant, SmsParser.normalizePhone(prefs, payer)) != null)
                return Decision(null, dataPhone, Status.WAITING, "Wallet customer payment requires review before any bundle is sent")
        }
        val selected = cust?.let { customerBundle(it, db::bundle) }
        val b = selected?.first
        val custNote = ((cust?.let { "Paid from $payer → data: $dataPhone (${it.name.ifBlank { "saved customer" }})" } ?: "") +
            (if (selected != null) " • auto: customer main bundle (${selected.second} of ${cust!!.allBundles.size})" else "")).trim().removePrefix("• ")
        fun join(vararg s: String) = s.filter { it.isNotBlank() }.joinToString(" • ")

        if (prefs.phoneSessionInvalid)
            return Decision(b, dataPhone, Status.WAITING, join("Phone session expired — log in again", custNote))
        if (!licensed) {
            val why = when (License.state(prefs)) {
                License.State.EXPIRED -> if (prefs.removedMsg.isNotBlank()) "this phone was removed in the portal" else "the Xirmo rental has expired — pay in Billing"
                License.State.OFFLINE -> "the phone could not reach the portal for over ${maxOf(prefs.graceHours, 24)} h — check internet"
                License.State.CLOCK -> "the phone's date/time is wrong — turn on automatic time"
                else -> "locked"
            }
            return Decision(b, dataPhone, Status.WAITING, join("App is locked: $why. The shop must decide whether to send it.", custNote))
        }
        // Macmiilka: diiwaan gashan + firfircoon oo keliya ayaa automatic loo diraa
        if (cust == null)
            return Decision(null, dataPhone, Status.WAITING, "👤 Customer not registered ($payer) — send manually or add them in Customers")
        if (cust.status == "blocked")
            return Decision(b, dataPhone, Status.WAITING, join("⛔ This customer is blocked — not sent automatically", custNote))
        if (cust.status != "active")
            return Decision(b, dataPhone, Status.WAITING, join("⏸ This customer is inactive — not sent automatically", custNote))
        if (b == null) return Decision(null, dataPhone, Status.WAITING,
            join("No available customer bundle (missing, off, or awaiting approval)", custNote))
        val customerPrice = cust.priceOf(b)
        if (underpaid(amount, customerPrice)) return Decision(b, dataPhone, Status.WAITING,
            join("Payment $${fmt(amount)} is below the customer bundle price $${fmt(customerPrice)} — review before sending", custNote))
        // Ka hortagga khiyaanada: liis madow + xadka maalinta
        if (prefs.isBlacklisted(payer) || prefs.isBlacklisted(dataPhone))
            return Decision(b, dataPhone, Status.WAITING, join("⛔ This number is blacklisted — dealer must decide", custNote))
        val today = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0)
        }.timeInMillis
        if (prefs.dailyMaxCount > 0 && db.countFrom(dataPhone, today) >= prefs.dailyMaxCount)
            return Decision(b, dataPhone, Status.WAITING, join("⚠️ This number already bought ${prefs.dailyMaxCount} times today (limit) — check", custNote))
        if (prefs.dailyMaxAmount > 0 && db.sumFrom(dataPhone, today) + amount > prefs.dailyMaxAmount)
            return Decision(b, dataPhone, Status.WAITING, join("⚠️ Today's total for this number is over $${fmt(prefs.dailyMaxAmount)} (limit) — check", custNote))
        if (b.operator.isNotBlank() && prefs.deviceRole != "receive" && prefs.simIndex < 0 && SimHelper.simFor(ctx, b.operator) == null) {
            return Decision(b, dataPhone, Status.WAITING, join("No ${b.operator} SIM in this phone", custNote))
        }
        if (b.operator.isNotBlank() && prefs.deviceRole != "receive" && Balance.isLow(prefs, b.operator))
            return Decision(b, dataPhone, Status.WAITING, join("${b.operator} balance is low (${Balance.valueText(prefs, b.operator)}) — top up", custNote))
        if (!auto) return Decision(b, dataPhone, Status.WAITING, join("Automatic is OFF", custNote))
        val st = Status.sendStatus(prefs)
        return Decision(b, dataPhone, st, join(if (st == Status.FORWARD) "Forwarded to the sending phone" else "", custNote))
    }

    /**
     * REG: macmiilku number-kiisa datada (sender) ka soo diray "REG <number EVC>".
     * Amni: waxaa la aqbalaa oo keliya haddii lacag ka timid number-kaas ay sugayso (24 saacadood),
     * mana beddelo macmiil horey loo kaydiyay — sidaas qof kale ma xadi karo lacagta macmiil kale.
     */
    /**
     * Lacag Waiting ku jirta sababtoo ah "macmiil aan diiwaan gashnayn" — marka macmiilka la diiwaangeliyo
     * (portal-ka ama app-ka), dib u qiimee: haddii hadda la diri karo → safka. Kuwa 6-dii saacadood ee u dambeeyay oo keliya.
     */
    /** Waiting reasons that saving the customer can fix. Never re-sends a payment a USSD was already tried for. */
    private fun fixableByCustomer(note: String): Boolean {
        if (note.hasAny("Tallaabooyinka USSD", "USSD steps") || note.hasAny("— hore —", "— earlier —")) return false
        if (heldForLicense(note)) return false
        return note.contains("👤") || note.contains("is unknown — add it in Customers") ||
            note.contains("bundles have this price") || note.contains("No bundle costs") ||
            note.contains("No available customer bundle")
    }

    /** The app was locked (rental / internet) and is open again: send the payments that arrived meanwhile (last 6 hours). */
    fun recheckLocked(ctx: Context): Int = recheckWaiting(ctx, "App is locked", "Unlocked")

    fun recheckSession(ctx: Context): Int =
        if (Prefs(ctx).phoneSessionInvalid) 0 else recheckWaiting(ctx, "Phone session expired", "Logged in again")

    private fun heldForLicense(note: String): Boolean =
        note.contains("App is locked:") || note.contains("Not sent: rental expired.")

    private fun recheckWaiting(ctx: Context, reason: String, prefix: String): Int {
        val prefs = Prefs(ctx)
        if (!License.active(prefs)) return 0
        val db = Db.get(ctx)
        val since = System.currentTimeMillis() - 6 * 3600_000L
        var moved = 0
        for (t in db.txns(Status.WAITING, 200)) {
            if (t.created < since || !t.note.contains(reason)) continue
            if (heldForLicense(t.note)) continue
            if (t.note.hasAny("Tallaabooyinka USSD", "USSD steps") || t.note.hasAny("— hore —", "— earlier —")) continue
            val payer = t.payer.ifBlank { t.phone }
            if (payer.isBlank()) continue
            val d = decide(ctx, prefs, db, payer, t.amount)
            db.update(t.id, d.status, "$prefix — ${d.note}".trimEnd(' ', '—'), d.bundle?.id, d.dataPhone)
            if (d.status != Status.WAITING) { Notif.cancelPayment(ctx, t.id); moved++ }
        }
        if (moved > 0) { QueueManager.kick(ctx); SyncManager.syncSoon(ctx) }
        return moved
    }

    fun recheckUnregistered(ctx: Context): Int {
        val prefs = Prefs(ctx)
        val db = Db.get(ctx)
        val since = System.currentTimeMillis() - 6 * 3600_000L
        var moved = 0
        for (t in db.txns(Status.WAITING, 200)) {
            if (t.created < since || !fixableByCustomer(t.note)) continue
            val payer = t.payer.ifBlank { t.phone }
            if (payer.isBlank() || db.customerFor(payer) == null) continue
            val d = decide(ctx, prefs, db, payer, t.amount)
            if (d.status == Status.WAITING && d.note == t.note.substringAfter("Customer registered — ")) continue
            db.update(t.id, d.status, "Customer registered — ${d.note}", d.bundle?.id, d.dataPhone)
                    if (d.status != Status.WAITING) Notif.cancelPayment(ctx, t.id)
            if (d.status != Status.WAITING) moved++
        }
        if (moved > 0) { QueueManager.kick(ctx); SyncManager.syncSoon(ctx) }
        return moved
    }

    private fun register(ctx: Context, sender: String, payerRaw: String): String {
        val prefs = Prefs(ctx)
        val db = Db.get(ctx)
        val data = SmsParser.normalizePhone(prefs, sender)
        val payer = SmsParser.normalizePhone(prefs, payerRaw)
        if (!SomaliPhone.isValid(data) || !SomaliPhone.isValid(payer)) return "REG: number khaldan — use 9 digits"
        if (db.customerFor(payer) != null) return "REG: $payer was already registered (not changed)"
        val waiting = db.waitingFrom(payer, System.currentTimeMillis() - DAY)
        if (waiting.isEmpty()) return "REG: waiting payment from $payer doesn't exist — not accepted"

        db.saveCustomer(Customer(payer, data, "SMS REG"))
        prefs.pendingCustomers = (prefs.pendingCustomers.split(";").filter { it.isNotBlank() } + "$payer:$data").joinToString(";")
        var queued = 0
        for (t in waiting) {
            if (heldForLicense(t.note)) continue
            val d = decide(ctx, prefs, db, payer, t.amount)
            db.update(t.id, d.status, "Customer registered (REG $data). ${d.note}", d.bundle?.id, d.dataPhone)
            if (d.status != Status.WAITING) queued++
        }
        QueueManager.kick(ctx)
        SyncManager.syncSoon(ctx)
        return "REG: $payer → $data • $queued orders sent"
    }
}

fun fmt(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else "%.2f".format(d)
