package so.xirmo.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        Crash.install(ctx)
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        // Dual SIM: SIM-kee ayuu SMS-ku ku yimid?
        val subId = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))
        val simName = if (subId >= 0) SimHelper.nameOfSub(ctx, subId) else ""
        // SMS dheer wuxuu u yimaadaa qaybo — isku dar
        msgs.groupBy { it.originatingAddress ?: "" }.forEach { (addr, parts) ->
            val body = parts.joinToString("") { it.messageBody ?: "" }
            Incoming.handle(ctx.applicationContext, addr, body, simName)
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
    fun confirmedRecently(phone: String, withinMs: Long = 180_000L): Boolean {
        val t = recent[phone.takeLast(9)] ?: return false
        return System.currentTimeMillis() - t < withinMs
    }

    /** SMS "waxaad u dirtay / lagu shubay … 710000594" → dalabka la isku dayay ee number-kaas → DONE. */
    private fun confirmSent(ctx: Context, address: String, body: String): String? {
        // Kaliya shirkad (magac ama short code) — ma aha number caadi ah (macmiil ma been abuuri karo)
        val a = address.trim()
        val official = a.any { it.isLetter() } || a.filter { it.isDigit() }.length in 1..6 || SmsParser.senderTrusted(Prefs(ctx), a)
        if (!official) return null
        if (!SENT.containsMatchIn(body) || RECEIVED.containsMatchIn(body)) return null
        val digits = body.filter { it.isDigit() }
        val db = Db.get(ctx)
        val since = System.currentTimeMillis() - 20 * 60_000L
        val cands = (db.txns(Status.WAITING, 50) + db.txns(Status.SENDING, 20))
            .filter { it.updated >= since && it.phone.length >= 7 && digits.contains(it.phone.takeLast(9)) }
        cands.forEach { recent[it.phone.takeLast(9)] = System.currentTimeMillis() }
        var t = cands.filter { it.status == Status.WAITING && it.note.contains("Tallaabooyinka USSD") }.maxByOrNull { it.updated }
        if (t == null && cands.isEmpty()) {
            // SMS-ku number ma laha (tusaale magaca macmiilka oo keliya) → lacagta ku beeg, 10 daqiiqo gudahood, hal dalab oo keliya
            val amt = SmsParser.parse(Prefs(ctx), body).first?.amount
                ?: Regex("(?i)(?:\\$|usd)\\s?([0-9]+(?:[.,][0-9]+)?)").find(body)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
            if (amt != null && amt > 0) {
                val near = db.txns(Status.WAITING, 50).filter {
                    it.updated >= System.currentTimeMillis() - 10 * 60_000L && it.note.contains("Tallaabooyinka USSD") &&
                        (kotlin.math.abs(it.amount - amt) < 0.001 || it.bundleId?.let { b -> db.bundle(b)?.price }?.let { p -> kotlin.math.abs(p - amt) < 0.001 } == true)
                }
                if (near.size == 1) t = near[0]
            }
        }
        if (t == null) return if (cands.isNotEmpty()) "Xaqiijin SMS: ${cands.first().phone} (wali waa la dirayaa)" else null
        db.update(t.id, Status.DONE, "✅ Shirkadda ayaa SMS ku xaqiijisay:\n$body\n\n— hore —\n${t.note}")
        Audit.log(Prefs(ctx), "xaqiijin:sms", "${t.phone} $${fmt(t.amount)}")
        SyncManager.syncSoon(ctx)
        return "Xaqiijin: ${t.phone} → Waa la diray ✅"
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

    /** Habka kirada: taleefanka superadmin-ka — lacagta dukaamada (EVC…) → portal-ka ayaa kirada kordhinaya. */
    private fun rentSms(ctx: Context, prefs: Prefs, address: String, body: String): String {
        if (!SmsParser.senderTrusted(prefs, address)) return "La iska dhaafay: '$address' ma aha operator la aamini karo"
        if (!SmsParser.isPaymentSms(prefs, body)) return "La iska dhaafay: SMS-ku ma aha lacag la helay"
        val (p, err) = SmsParser.parse(prefs, body)
        if (p == null) return "Kiro: SMS lama fahmin — $err"
        val arr = try { org.json.JSONArray(prefs.pendingRent) } catch (e: Exception) { org.json.JSONArray() }
        arr.put(org.json.JSONObject().put("payer", p.phone).put("amount", p.amount).put("txid", p.txid).put("sms", body.take(300)))
        prefs.pendingRent = arr.toString()
        SyncManager.syncNow(ctx)
        return "Kiro: $${fmt(p.amount)} ka timid ${p.phone} → portal-ka ayaa loo diray"
    }

    data class Decision(val bundle: Xirmo?, val dataPhone: String, val status: String, val note: String)

    /** Waxaa loo isticmaalaa SMS dhab ah iyo tijaabada Settings-ka. Wuxuu soo celiyaa sharaxaad. */
    fun handle(ctx: Context, address: String, body: String, simName: String = ""): String {
        val prefs = Prefs(ctx)
        if (prefs.userRole == "superadmin") return rentSms(ctx, prefs, address, body)
        recordWallet(prefs, address, body)
        // SMS-ka shirkadda ee xaqiijinaya in xirmadu/lacagtu baxday → dalabka Waiting-ka ku jira "Waa la diray ✅"
        confirmSent(ctx, address, body)?.let { return it }
        if (prefs.deviceRole == "send") return "La iska dhaafay: taleefankan wuxuu diraa xirmada oo keliya"

        REG.find(body.trim())?.let { m -> return register(ctx, address, m.groupValues[2]) }

        if (!SmsParser.senderTrusted(prefs, address)) return "La iska dhaafay: '$address' ma aha operator la aamini karo"
        if (!SmsParser.isPaymentSms(prefs, body)) return "La iska dhaafay: SMS-ku ma aha lacag la helay"

        val db = Db.get(ctx)
        val (p, err) = SmsParser.parse(prefs, body)
        if (p == null) {
            val id = db.insertTxn(
                "H" + SmsParser.sha1(body).take(16), "", 0.0, null,
                Status.WAITING, "SMS-ka si buuxda looma fahmin: $err", body
            )
            if (id != -1L) Notif.waiting(ctx, "SMS lama fahmin — gacanta ku hubi")
            return "Waiting list: $err"
        }

        val d = decide(ctx, prefs, db, p.phone, p.amount)
        val note = listOf(if (simName.isNotBlank()) "Lacagta: $simName" else "", d.note)
            .filter { it.isNotBlank() }.joinToString(" • ")
        val id = db.insertTxn(p.txid, d.dataPhone, p.amount, d.bundle?.id, d.status, note, body, payer = p.phone)
        if (id == -1L) return "La iska dhaafay: transaction ${p.txid} horey ayaa loo diiwaangeliyay"
        SyncManager.syncSoon(ctx)

        return when (d.status) {
            Status.WAITING -> {
                Notif.waiting(ctx, "${p.phone} wuxuu soo diray $${fmt(p.amount)} — ${d.note}")
                "Waiting list: ${d.note}"
            }
            Status.FORWARD -> {
                SyncManager.syncNow(ctx)
                "Loo gudbiyay taleefanka diraya: ${d.bundle!!.name} → ${d.dataPhone}"
            }
            else -> {
                QueueManager.kick(ctx)
                "Safka ayuu galay: ${d.bundle!!.name} → ${d.dataPhone}"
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
        val pref = cust?.bundleId?.let { db.bundle(it) }?.takeIf { it.active && kotlin.math.abs(it.price - amount) < 0.001 }
        val cands = if (pref != null) listOf(pref) else db.bundlesByPrice(amount, dataOp)
        val b = pref ?: cands.firstOrNull()
        val custNote = cust?.let { "Lacag: $payer → data: $dataPhone (${it.name.ifBlank { "macmiil kaydsan" }})" +
            (if (pref != null) " • xirmadiisa: ${pref.name}" else "") } ?: ""
        fun join(vararg s: String) = s.filter { it.isNotBlank() }.joinToString(" • ")

        if (!licensed) return Decision(b, dataPhone, Status.WAITING, join("App-ku wuu xiran yahay (kiro ama internet) — lama dirin", custNote))
        // Macmiilka: diiwaan gashan + firfircoon oo keliya ayaa automatic loo diraa
        if (cust == null && prefs.onlyRegistered)
            return Decision(b, dataPhone, Status.WAITING, "👤 Macmiil aan diiwaan gashnayn ($payer) — u dir gacan ahaan ama diiwaan geli (Macaamiil)")
        if (cust != null && cust.status == "blocked")
            return Decision(b, dataPhone, Status.WAITING, join("⛔ Macmiilkan waa la xannibay — automatic looma diro", custNote))
        if (cust != null && cust.status == "inactive")
            return Decision(b, dataPhone, Status.WAITING, join("⏸ Macmiilkan waa dansan yahay — automatic looma diro", custNote))
        if (pref == null && cands.size > 1)
            return Decision(b, dataPhone, Status.WAITING, join("${cands.size} xirmo ayaa leh lacagtan ($${fmt(amount)}): " +
                cands.joinToString(", ") { it.name } + " — dooro, ama macmiilka u qor xirmadiisa (Macaamiil)", custNote))
        // Ka hortagga khiyaanada: liis madow + xadka maalinta
        if (prefs.isBlacklisted(payer) || prefs.isBlacklisted(dataPhone))
            return Decision(b, dataPhone, Status.WAITING, join("⛔ Number-kan wuxuu ku jiraa liiska madow — dealer-ka ha go'aamiyo", custNote))
        val today = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0)
        }.timeInMillis
        if (prefs.dailyMaxCount > 0 && db.countFrom(dataPhone, today) >= prefs.dailyMaxCount)
            return Decision(b, dataPhone, Status.WAITING, join("⚠️ Number-kan maanta ${prefs.dailyMaxCount} jeer ayuu horey u iibsaday (xadka) — hubi", custNote))
        if (prefs.dailyMaxAmount > 0 && db.sumFrom(dataPhone, today) + amount > prefs.dailyMaxAmount)
            return Decision(b, dataPhone, Status.WAITING, join("⚠️ Lacagta maanta ee number-kan waxay dhaaftay $${fmt(prefs.dailyMaxAmount)} (xadka) — hubi", custNote))
        if (b == null) return Decision(null, dataPhone, Status.WAITING,
            join("Lacagtan ($${fmt(amount)}) xirmo uma diiwaan gashna" + (dataOp?.let { " ($it)" } ?: ""), custNote))
        if (b.operator.isNotBlank() && dataOp != null && !Operators.same(b.operator, dataOp)) {
            return Decision(b, dataPhone, Status.WAITING, join(
                "Number-ka $dataPhone waa $dataOp, xirmaduna waa ${b.operator}. Number-ka ${b.operator} ee macmiilka lama yaqaan — " +
                    "ku dar Macaamiil, ama macmiilku ha ka soo diro number-kiisa ${b.operator} SMS: REG $payer", custNote))
        }
        if (b.operator.isNotBlank() && prefs.deviceRole != "receive" && prefs.simIndex < 0 && SimHelper.simFor(ctx, b.operator) == null) {
            return Decision(b, dataPhone, Status.WAITING, join("SIM-ka ${b.operator} lama helin taleefankan", custNote))
        }
        if (b.operator.isNotBlank() && prefs.deviceRole != "receive" && Balance.isLow(prefs, b.operator))
            return Decision(b, dataPhone, Status.WAITING, join("Haraaga ${b.operator} waa yar yahay (${Balance.valueText(prefs, b.operator)}) — ku shub", custNote))
        if (!auto) return Decision(b, dataPhone, Status.WAITING, join("Automatic-ku waa dansan yahay", custNote))
        val st = Status.sendStatus(prefs)
        return Decision(b, dataPhone, st, join(if (st == Status.FORWARD) "Waxaa loo gudbinayaa taleefanka xirmada dira" else "", custNote))
    }

    /**
     * REG: macmiilku number-kiisa datada (sender) ka soo diray "REG <number EVC>".
     * Amni: waxaa la aqbalaa oo keliya haddii lacag ka timid number-kaas ay sugayso (24 saacadood),
     * mana beddelo macmiil horey loo kaydiyay — sidaas qof kale ma xadi karo lacagta macmiil kale.
     */
    private fun register(ctx: Context, sender: String, payerRaw: String): String {
        val prefs = Prefs(ctx)
        val db = Db.get(ctx)
        val data = SmsParser.normalizePhone(prefs, sender)
        val payer = SmsParser.normalizePhone(prefs, payerRaw)
        if (data.length < 9 || payer.length < 9) return "REG: number khaldan"
        if (db.customerFor(payer) != null) return "REG: $payer horey ayaa loo diiwaangeliyay (lama beddelin)"
        val waiting = db.waitingFrom(payer, System.currentTimeMillis() - DAY)
        if (waiting.isEmpty()) return "REG: lacag sugaysa oo ka timid $payer ma jirto — lama aqbalin"

        db.saveCustomer(Customer(payer, data, "SMS REG"))
        prefs.pendingCustomers = (prefs.pendingCustomers.split(";").filter { it.isNotBlank() } + "$payer:$data").joinToString(";")
        var queued = 0
        for (t in waiting) {
            val d = decide(ctx, prefs, db, payer, t.amount)
            db.update(t.id, d.status, "Macmiilku wuu is diiwaangeliyay (REG $data). ${d.note}", d.bundle?.id, d.dataPhone)
            if (d.status != Status.WAITING) queued++
        }
        QueueManager.kick(ctx)
        SyncManager.syncSoon(ctx)
        return "REG: $payer → $data • $queued dalab ayaa la diray"
    }
}

fun fmt(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else "%.2f".format(d)
