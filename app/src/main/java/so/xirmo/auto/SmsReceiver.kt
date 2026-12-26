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
                        db.storeIncomingSms(addr, body, subId)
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
                        val simName = if (sms.subscriptionId >= 0) SimHelper.nameOfSub(app, sms.subscriptionId) else ""
                        Incoming.handle(app, sms.address, sms.body, simName, sms.received)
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

    /** Payment id → when the operator's SMS that fits that send arrived (it can come before the popup ends). */
    private val confirmed = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    fun confirmedAt(txnId: Long): Long? = confirmed[txnId]

    private val MONEY = Regex("(?i)(?:\\$|usd)\\s?([0-9]+(?:[.,][0-9]+)?)|([0-9]+(?:[.,][0-9]+)?)\\s?(?:\\$|usd\\b)")
    private val SIZE = Regex("(?i)([0-9]+(?:[.,][0-9]+)?)\\s?(GB|MB)\\b")
    private val LEFT = Regex("(?i)(haraag\\w*|hadhaa\\w*|balance|bal\\b)[^0-9]{0,30}[0-9]+(?:[.,][0-9]+)?(\\s?(GB|MB|USD|\\$))?")
    private fun sizes(s: String) = SIZE.findAll(s).mapNotNull { m ->
        m.groupValues[1].replace(",", ".").toDoubleOrNull()?.let { if (m.groupValues[2].equals("GB", true)) it * 1000 else it }
    }.toList()

    /** Same number, and the same amount and data size when the SMS has them. The balance left is not the amount. */
    internal fun fitsSend(body: String, phone: String, amounts: List<Double>, bundleName: String): Boolean {
        if (phone.length < 7 || !body.filter { it.isDigit() }.contains(phone.takeLast(9))) return false
        val text = LEFT.replace(body, " ")
        val money = MONEY.findAll(text).mapNotNull { m -> m.groupValues.drop(1).first { it.isNotBlank() }.replace(",", ".").toDoubleOrNull() }.toList()
        if (money.isNotEmpty() && money.none { m -> amounts.any { it > 0 && kotlin.math.abs(it - m) < 0.001 } }) return false
        val got = sizes(text); val sold = sizes(bundleName)
        return got.isEmpty() || sold.isEmpty() || got.any { g -> sold.any { kotlin.math.abs(it - g) <= it * 0.03 } }
    }

    /** An official wallet SMS saying money / a bundle was SENT (not received). */
    fun isSentSms(ctx: Context, address: String, body: String): Boolean {
        val a = address.trim()
        val official = a.any { it.isLetter() } || a.filter { it.isDigit() }.length in 1..6 || SmsParser.senderTrusted(Prefs(ctx), a)
        return official && SENT.containsMatchIn(body) && !RECEIVED.containsMatchIn(body)
    }

    /** SMS "waxaad u dirtay / lagu shubay … 710000594" → dalabka la isku dayay ee number-kaas → DONE. */
    private fun confirmSent(ctx: Context, address: String, body: String, receivedAt: Long): String? {
        // Kaliya shirkad (magac ama short code) — ma aha number caadi ah (macmiil ma been abuuri karo)
        val a = address.trim()
        val official = a.any { it.isLetter() } || a.filter { it.isDigit() }.length in 1..6 || SmsParser.senderTrusted(Prefs(ctx), a)
        if (!official) return null
        if (!SENT.containsMatchIn(body) || RECEIVED.containsMatchIn(body)) return null
        val db = Db.get(ctx)
        val since = System.currentTimeMillis() - 20 * 60_000L
        val fits = (db.txns(Status.WAITING, 50) + db.txns(Status.SENDING, 20)).filter { t ->
            // Waiting: only a bundle send that was tried — not a refund, and never one the dealer cancelled
            val tried = t.status == Status.SENDING || (t.note.hasAny("Tallaabooyinka USSD", "USSD steps") &&
                !t.note.hasAny("↩ ", "Dealer ayaa joojiyay", "Cancelled by dealer"))
            val b = t.bundleId?.let { db.bundle(it) }
            tried && t.updated >= since && receivedAt >= QueueManager.sendStartedAt(t) &&
                fitsSend(body, t.phone, listOf(t.amount, b?.price ?: 0.0, b?.cost ?: 0.0), b?.name.orEmpty())
        }
        if (fits.isEmpty()) return null
        // One SMS confirms one send. If it fits two, the shop decides.
        val t = fits.singleOrNull() ?: return "Confirmation SMS fits ${fits.size} sends — not used, check the Waiting list"
        confirmed[t.id] = receivedAt
        if (t.status == Status.SENDING) return "Confirmation SMS: ${t.phone} (still sending)"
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
    fun handle(ctx: Context, address: String, body: String, simName: String = "", receivedAt: Long = System.currentTimeMillis()): String {
        val prefs = Prefs(ctx)
        try { RentPay.onSms(ctx, address, body) } catch (_: Exception) {}
        if (prefs.userRole == "superadmin") return rentSms(ctx, prefs, address, body)
        recordWallet(prefs, address, body)
        simBalance(ctx, prefs, address, body, simName)
        // SMS-ka shirkadda ee xaqiijinaya in xirmadu/lacagtu baxday → dalabka Waiting-ka ku jira "Waa la diray ✅"
        confirmSent(ctx, address, body, receivedAt)?.let { return it }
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

    /**
     * Go'aanka: xirmadee, number-kee, automatic mise waiting?
     *  - Macmiil kaydsan → number-ka datada (tusaale lacag Hormuud 61x → data Somtel 62x)
     *  - Xirmada waxaa lagu doortaa lacagta + shirkadda number-ka datada
     *  - Haddii shirkadda number-ka iyo xirmadu kala duwan yihiin → waiting (data Somtel lagama shubi karo number Hormuud)
     */
    fun decide(ctx: Context, prefs: Prefs, db: Db, payer: String, amount: Double): Decision {
        val licensed = License.active(prefs)
        val auto = prefs.autoEnabled && licensed
        val cust = db.customerFor(payer)
        val dataPhone = cust?.dataPhone ?: payer
        val dataOp = Operators.of(prefs, dataPhone)
        // Xirmada macmiilka (haddii lacagtu la mid tahay qiimaheeda) → iyada; haddii kale lacagta ayaa go'aamisa
        // the customer's bundle for THIS amount (a customer can have several, one per price)
        // (their special price counts: $9 → Bulaal Bille $10 for this customer only)
        val own = cust?.allBundles?.mapNotNull { db.bundle(it) }?.firstOrNull { it.active && kotlin.math.abs(cust.priceOf(it) - amount) < 0.001 }
        val cands0 = db.bundlesByPrice(amount, dataOp)
        // several bundles at this price and none set for the customer → the bundle this number got last time for this amount
        val last = if (own == null && cands0.size > 1) db.lastBundleFor(dataPhone, amount)?.let { id -> cands0.firstOrNull { it.id == id } } else null
        val pref = own ?: last
        val cands = if (pref != null) listOf(pref) else cands0
        val b = pref ?: cands.firstOrNull()
        val custNote = ((cust?.let { "Paid from $payer → data: $dataPhone (${it.name.ifBlank { "saved customer" }})" } ?: "") +
            (if (own != null) " • their bundle at $${fmt(amount)}: ${own.name}" else if (last != null) " • same as last time: ${last.name}" else "")).trim().removePrefix("• ")
        fun join(vararg s: String) = s.filter { it.isNotBlank() }.joinToString(" • ")

        if (!licensed) {
            val why = when (License.state(prefs)) {
                License.State.EXPIRED -> if (prefs.removedMsg.isNotBlank()) "this phone was removed in the portal" else "the Xirmo rental has expired — pay in Billing"
                License.State.OFFLINE -> "the phone could not reach the portal for over ${maxOf(prefs.graceHours, 24)} h — check internet"
                License.State.CLOCK -> "the phone's date/time is wrong — turn on automatic time"
                else -> "locked"
            }
            return Decision(b, dataPhone, Status.WAITING, join("App is locked: $why. It is sent automatically when the app opens again (within 6 h)", custNote))
        }
        // Macmiilka: diiwaan gashan + firfircoon oo keliya ayaa automatic loo diraa
        if (cust == null && prefs.onlyRegistered)
            return Decision(b, dataPhone, Status.WAITING, "👤 Customer not registered ($payer) — send manually or add them in Customers")
        if (cust != null && cust.status == "blocked")
            return Decision(b, dataPhone, Status.WAITING, join("⛔ This customer is blocked — not sent automatically", custNote))
        if (cust != null && cust.status == "inactive")
            return Decision(b, dataPhone, Status.WAITING, join("⏸ This customer is inactive — not sent automatically", custNote))
        // a package customer only gets the package's bundles: any other amount is the shop's decision
        val pkg = cust?.let { Packages.of(prefs, it.custId) }
        if (pkg != null && own == null)
            return Decision(b, dataPhone, Status.WAITING, join("📦 $${fmt(amount)} is not in this customer's package (${pkg.name}) — choose a bundle", custNote))
        if (pref == null && cands.size > 1)
            return Decision(b, dataPhone, Status.WAITING, join("${cands.size} bundles have this price ($${fmt(amount)}): " +
                cands.joinToString(", ") { it.name } + " — choose one, or set the customer's bundle (Customers)", custNote))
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
        if (b == null) return Decision(null, dataPhone, Status.WAITING,
            join("No bundle costs $${fmt(amount)}" + (dataOp?.let { " ($it)" } ?: ""), custNote))
        // a bundle the admin set for THIS customer is trusted (e.g. a MyCash/NationLink bundle for an Amtel number);
        // only bundles picked by the amount alone are checked against the number's operator
        if (own == null && b.operator.isNotBlank() && dataOp != null && !Operators.same(b.operator, dataOp)) {
            return Decision(b, dataPhone, Status.WAITING, join(
                "Number $dataPhone is $dataOp but the bundle is ${b.operator}. The customer's ${b.operator} number is unknown — " +
                    "add it in Customers, or the customer can SMS from their ${b.operator} number: REG $payer", custNote))
        }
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
        return note.contains("👤") || note.contains("is unknown — add it in Customers") ||
            note.contains("bundles have this price") || note.contains("No bundle costs")
    }

    /** The app was locked (rental / internet) and is open again: send the payments that arrived meanwhile (last 6 hours). */
    fun recheckLocked(ctx: Context): Int {
        val prefs = Prefs(ctx)
        if (!License.active(prefs)) return 0
        val db = Db.get(ctx)
        val since = System.currentTimeMillis() - 6 * 3600_000L
        var moved = 0
        for (t in db.txns(Status.WAITING, 200)) {
            if (t.created < since || !t.note.contains("App is locked")) continue
            if (t.note.hasAny("Tallaabooyinka USSD", "USSD steps") || t.note.hasAny("— hore —", "— earlier —")) continue
            val payer = t.payer.ifBlank { t.phone }
            if (payer.isBlank()) continue
            val d = decide(ctx, prefs, db, payer, t.amount)
            db.update(t.id, d.status, "Unlocked — ${d.note}".trimEnd(' ', '—'), d.bundle?.id, d.dataPhone)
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
        if (data.length < 9 || payer.length < 9) return "REG: number khaldan"
        if (db.customerFor(payer) != null) return "REG: $payer was already registered (not changed)"
        val waiting = db.waitingFrom(payer, System.currentTimeMillis() - DAY)
        if (waiting.isEmpty()) return "REG: waiting payment from $payer doesn't exist — not accepted"

        // Anyone can text REG with someone else's paying number: only the shop's Confirm (Waiting) may save it
        prefs.addRegRequest(payer, data)
        Notif.waiting(ctx, "REG request: •••${payer.takeLast(3)} → •••${data.takeLast(3)} — Confirm or Reject in Waiting")
        return "REG request: $payer → $data — nothing is saved or sent until the shop confirms"
    }
}

fun fmt(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else "%.2f".format(d)
