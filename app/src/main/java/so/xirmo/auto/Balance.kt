package so.xirmo.auto

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Balance of each company with as few USSD checks as possible (a USSD drops/blocks a phone call):
 *  • the company's own reply / SMS after a send ("haraagaagu waa $16.18") is used first — free, no USSD;
 *  • otherwise the balance is estimated: last balance − the bundle's purchase cost ("≈ $15.18");
 *  • a real USSD check only every 3 hours, after 25 sends, when the estimate gets near the low limit,
 *    or when asked — and never while the phone is in a call.
 * Below the low limit (real check) → automatic for that company stops (payments go to Waiting).
 */
object Balance {
    data class Check(val operator: String, val ussd: String, val replies: String, val low: Double)

    private const val EVERY_MS = 3 * 3600_000L
    private const val EVERY_SENDS = 25

    /** Phone call active / ringing → no balance USSD now (it would cut the call). Checked again on the next kick. */
    fun inCall(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        am != null && am.mode in setOf(android.media.AudioManager.MODE_IN_CALL, android.media.AudioManager.MODE_IN_COMMUNICATION, android.media.AudioManager.MODE_RINGTONE)
    } catch (e: Exception) { false }

    fun checks(p: Prefs): List<Check> = try {
        val a = JSONArray(p.balanceChecks)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Check(o.optString("operator"), o.optString("ussd"), o.optString("replies"), o.optDouble("low", 0.0))
        }.filter { it.operator.isNotBlank() && it.ussd.isNotBlank() }
    } catch (e: Exception) { emptyList() }

    private fun state(p: Prefs): JSONObject = try { JSONObject(p.balances) } catch (e: Exception) { JSONObject() }

    /** Hubin wakhtigeedu yimid (ama la qasbay), SIM-keeduna jiro. */
    fun due(p: Prefs): Check? {
        val st = state(p)
        val configured = checks(p)
        configured.firstOrNull { st.optJSONObject(it.operator.lowercase())?.optBoolean("force", false) == true }?.let { return it }
        val now = System.currentTimeMillis()
        return configured.firstOrNull { c ->
            val o = st.optJSONObject(c.operator.lowercase())
            val last = o?.optLong("checked", 0L) ?: 0L
            val sends = o?.optInt("sends", 0) ?: 0
            val soon = o?.optLong("soon", 0L) ?: 0L
            val sms = o?.optLong("smsAt", 0L) ?: 0L
            // A recent carrier SMS avoids an automatic USSD check, but not a manual request.
            if (last > 0 && now - sms < 24 * 3600_000L) false
            else now - last > EVERY_MS || sends >= EVERY_SENDS || (soon > 0 && now >= soon)
        }
    }

    fun markChecked(p: Prefs, op: String) = edit(p, op) {
        it.put("checked", System.currentTimeMillis()).put("sends", 0).put("soon", 0L).put("force", false)
    }

    /**
     * After a bundle went out: the company's reply shows the balance → record it (no USSD).
     * Otherwise estimate: last balance − the bundle's purchase cost. Near the low limit → one real check soon.
     */
    fun afterSend(ctx: Context, op: String, reply: String = "", cost: Double = 0.0) {
        val p = Prefs(ctx)
        val c = checks(p).firstOrNull { it.operator.equals(op, true) } ?: return
        if (parseStrict(reply) != null) { record(ctx, op, reply); markChecked(p, op); return }
        edit(p, op) {
            it.put("sends", it.optInt("sends", 0) + 1)
            if (cost > 0 && it.has("value")) {
                val est = Math.round((it.getDouble("value") - cost) * 100) / 100.0
                it.put("value", est).put("est", true)
                // getting close to the limit: confirm with one real check instead of stopping on a guess
                if (c.low > 0 && est < c.low * 1.5) it.put("soon", System.currentTimeMillis())
            }
        }
    }

    /** Balance only when the text says so (haraag / balance) — never the amount just sent. */
    private val STRICT = Regex("(?i)(haraag\\w*|hadhaa\\w*|balance|bal\\b)[^0-9]{0,30}([0-9]+(?:[.,][0-9]+)?)")
    /** "…Available balance: $+48.47 … Current balance: $+48.47" → 48.47 (Current first, never an account number). */
    private val CURRENT = Regex("(?i)current\\s+balance[^0-9\\-]{0,12}(-?[0-9]+(?:[.,][0-9]+)?)")
    private val AVAILABLE = Regex("(?i)available\\s+balance[^0-9\\-]{0,12}(-?[0-9]+(?:[.,][0-9]+)?)")
    private fun money(s: String?): Double? = s?.replace(",", ".")?.toDoubleOrNull()?.takeIf { it > -100000 && it < 100000 }
    fun parseStrict(msg: String): Double? =
        money(CURRENT.find(msg)?.groupValues?.get(1)) ?: money(AVAILABLE.find(msg)?.groupValues?.get(1))
            ?: STRICT.findAll(msg).mapNotNull { money(it.groupValues[2]) }.firstOrNull()
    fun isStatement(msg: String) = CURRENT.containsMatchIn(msg) || AVAILABLE.containsMatchIn(msg)

    /** Company SMS after a send (e.g. Amtel "…haraagaagu waa $16.18") → record that company's balance at once. */
    fun fromSms(ctx: Context, op: String, body: String) {
        val p = Prefs(ctx)
        if (op.isBlank() || checks(p).none { it.operator.equals(op, true) } || parseStrict(body) == null) return
        record(ctx, op, body); markChecked(p, op)
        edit(p, op) { it.put("smsAt", System.currentTimeMillis()) }
    }

    /** Request one operator's balance without starting checks for other SIMs. */
    fun force(ctx: Context, operator: String): Boolean {
        val p = Prefs(ctx)
        val check = checks(p).firstOrNull { it.operator.equals(operator, true) } ?: return false
        val running = QueueManager.current
        if (running?.kind == "balance" && running.operator.equals(check.operator, true)) return true
        edit(p, check.operator) { it.put("force", true) }
        QueueManager.kick(ctx)
        return true
    }

    fun isForced(p: Prefs, op: String): Boolean =
        state(p).optJSONObject(op.lowercase())?.optBoolean("force", false) ?: false

    fun clearForce(p: Prefs, op: String) = edit(p, op) { it.put("force", false) }

    /** Explicitly request every configured balance check, one at a time. */
    fun forceAll(ctx: Context) {
        val p = Prefs(ctx)
        val running = QueueManager.current
        checks(p).forEach { c ->
            if (running?.kind != "balance" || !running.operator.equals(c.operator, true))
                edit(p, c.operator) { it.put("force", true) }
        }
        QueueManager.kick(ctx)
    }

    private val KEYWORD = Regex("(?i)(haraag|hadhaa|balance|lacagta|credit|bal)[^0-9]{0,30}([0-9]+(?:[.,][0-9]+)?)")
    private val DOLLAR = Regex("\\$\\s?([0-9]+(?:[.,][0-9]+)?)")

    fun parse(msg: String): Double? {
        parseStrict(msg)?.let { if (isStatement(msg)) return it }
        val m = KEYWORD.findAll(msg).firstOrNull { money(it.groupValues[2]) != null }?.groupValues?.getOrNull(2) ?: DOLLAR.find(msg)?.groupValues?.getOrNull(1)
        return m?.replace(",", ".")?.toDoubleOrNull()
    }

    fun record(ctx: Context, op: String, message: String) {
        val p = Prefs(ctx)
        val v = parse(message)
        val c = checks(p).firstOrNull { it.operator.equals(op, true) }
        val wasLow = isLow(p, op)
        edit(p, op) {
            it.put("msg", message.take(200)).put("time", System.currentTimeMillis())
            if (v != null) it.put("value", v).put("est", false).put("low", c != null && c.low > 0 && v < c.low)
        }
        val nowLow = isLow(p, op)
        if (nowLow && !wasLow) Notif.waiting(ctx, "$op balance is low: ${valueText(p, op)}. Automatic sending for $op has stopped — top up.")
    }

    /** USSD-gu wuxuu yiri "haraag kuma filna" → shirkaddaas automatic-keeda jooji; 15 daqiiqo kadib dib u hubi. */
    fun markEmpty(ctx: Context, op: String, message: String) {
        if (op.isBlank()) return
        val p = Prefs(ctx)
        val was = isLow(p, op)
        edit(p, op) { it.put("low", true).put("empty", true).put("msg", message.take(200)).put("time", System.currentTimeMillis())
            .put("checked", System.currentTimeMillis() - EVERY_MS + 15 * 60_000L) }
        if (!was) Notif.waiting(ctx, "⛔ $op balance is finished — automatic sending for $op has stopped. Top up, then tap \"I topped up\".")
    }

    /** Dealer-ka: "Waan ku shubay" → sii wad (haraaga dib ayaa loo hubinayaa haddii hubin la dejiyay). */
    fun resume(ctx: Context, op: String) {
        val p = Prefs(ctx)
        edit(p, op) { it.put("low", false).put("empty", false).put("checked", 0L) }
        QueueManager.kick(ctx)
    }

    /** Shirkadaha haraagoodu yar yahay / dhammaaday (dashboard banner). */
    fun lowOps(p: Prefs): List<String> = state(p).let { st -> st.keys().asSequence().filter { st.optJSONObject(it)?.optBoolean("low", false) == true }
        .map { k -> checks(p).firstOrNull { it.operator.lowercase() == k }?.operator ?: k.replaceFirstChar { c -> c.uppercase() } }.toList() }

    fun isLow(p: Prefs, op: String) = state(p).optJSONObject(op.lowercase())?.optBoolean("low", false) ?: false

    fun valueText(p: Prefs, op: String): String {
        val o = state(p).optJSONObject(op.lowercase()) ?: return "—"
        return if (o.has("value")) (if (o.optBoolean("est")) "≈ $" else "$") + fmt(o.getDouble("value")) else "—"
    }

    fun sourceText(p: Prefs, op: String): String {
        val o = state(p).optJSONObject(op.lowercase()) ?: return "No balance yet"
        if (!o.has("value")) return "No balance yet"
        if (o.optBoolean("est")) return "Estimated"
        val smsAt = o.optLong("smsAt", 0L)
        return if (smsAt > 0 && smsAt >= o.optLong("time", 0L)) "Carrier SMS" else "USSD"
    }

    /** Goorta haraaga ugu dambeysay la hubiyay (ms), 0 = weli. */
    fun time(p: Prefs, op: String): Long = state(p).optJSONObject(op.lowercase())?.optLong("time", 0L) ?: 0L

    /** Liiska haraaga (dashboard + portal). */
    fun list(p: Prefs): List<Triple<String, String, Boolean>> = checks(p).map { c ->
        Triple(c.operator, valueText(p, c.operator), isLow(p, c.operator))
    }

    fun json(p: Prefs): JSONArray = JSONArray().apply {
        val st = state(p)
        checks(p).forEach { c ->
            val o = st.optJSONObject(c.operator.lowercase())
            if (o != null && o.has("value")) put(JSONObject().put("operator", c.operator).put("value", o.getDouble("value"))
                .put("low", o.optBoolean("low")).put("time", o.optLong("time")).put("est", o.optBoolean("est")))
        }
    }

    private fun edit(p: Prefs, op: String, f: (JSONObject) -> Unit) {
        val st = state(p)
        val key = op.lowercase()
        val o = st.optJSONObject(key) ?: JSONObject()
        f(o)
        st.put(key, o)
        p.balances = st.toString()
    }
}
