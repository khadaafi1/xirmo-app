package so.xirmo.auto

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Haraaga (balance) shirkad kasta: USSD ayaa lagu hubiyaa 30-kii daqiiqo mar iyo 10-kii dirid kadib.
 * Haddii uu ka yaraado xadka → automatic-ka shirkaddaas wuu joogsadaa (lacaguhu waxay galayaan Waiting).
 */
object Balance {
    data class Check(val operator: String, val ussd: String, val replies: String, val low: Double)

    private const val EVERY_MS = 30 * 60_000L
    private const val EVERY_SENDS = 10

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
        val now = System.currentTimeMillis()
        return checks(p).firstOrNull { c ->
            val o = st.optJSONObject(c.operator.lowercase())
            val last = o?.optLong("checked", 0L) ?: 0L
            val sends = o?.optInt("sends", 0) ?: 0
            val soon = o?.optLong("soon", 0L) ?: 0L
            now - last > EVERY_MS || sends >= EVERY_SENDS || (soon > 0 && now >= soon)
        }
    }

    fun markChecked(p: Prefs, op: String) = edit(p, op) { it.put("checked", System.currentTimeMillis()).put("sends", 0).put("soon", 0L) }

    private const val AFTER_SEND_MS = 45_000L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * After a bundle went out: if the company's reply already shows the balance ("Haraagaagu waa $7.40") record it now.
     * Otherwise check this company's balance ~45 s after the last send (a burst of sends → one check at the end),
     * so Amtel & co. update as fast as Hormuud instead of waiting up to 30 minutes.
     */
    fun afterSend(ctx: Context, op: String, reply: String = "") {
        val p = Prefs(ctx)
        if (op.isBlank() || checks(p).none { it.operator.equals(op, true) }) return
        if (parseStrict(reply) != null) { record(ctx, op, reply); markChecked(p, op); return }
        edit(p, op) { it.put("sends", it.optInt("sends", 0) + 1).put("soon", System.currentTimeMillis() + AFTER_SEND_MS) }
        main.postDelayed({ QueueManager.kick(ctx) }, AFTER_SEND_MS + 1_000L)
    }

    /** Balance only when the text says so (haraag / balance) — never the amount just sent. */
    private val STRICT = Regex("(?i)(haraag\\w*|hadhaa\\w*|balance|bal\\b)[^0-9]{0,30}([0-9]+(?:[.,][0-9]+)?)")
    fun parseStrict(msg: String): Double? = STRICT.find(msg)?.groupValues?.getOrNull(2)?.replace(",", ".")?.toDoubleOrNull()

    /** Company SMS after a send (e.g. Amtel "…haraagaagu waa $16.18") → record that company's balance at once. */
    fun fromSms(ctx: Context, op: String, body: String) {
        val p = Prefs(ctx)
        if (op.isBlank() || checks(p).none { it.operator.equals(op, true) } || parseStrict(body) == null) return
        record(ctx, op, body); markChecked(p, op)
    }

    /** Hubin degdeg ah (badhanka "Hubi haraaga"). */
    fun forceAll(ctx: Context) {
        val p = Prefs(ctx)
        checks(p).forEach { c -> edit(p, c.operator) { it.put("checked", 0L) } }
        QueueManager.kick(ctx)
    }

    private val KEYWORD = Regex("(?i)(haraag|hadhaa|balance|lacagta|credit|bal)[^0-9]{0,30}([0-9]+(?:[.,][0-9]+)?)")
    private val DOLLAR = Regex("\\$\\s?([0-9]+(?:[.,][0-9]+)?)")

    fun parse(msg: String): Double? {
        val m = KEYWORD.find(msg)?.groupValues?.getOrNull(2) ?: DOLLAR.find(msg)?.groupValues?.getOrNull(1)
        return m?.replace(",", ".")?.toDoubleOrNull()
    }

    fun record(ctx: Context, op: String, message: String) {
        val p = Prefs(ctx)
        val v = parse(message)
        val c = checks(p).firstOrNull { it.operator.equals(op, true) }
        val wasLow = isLow(p, op)
        edit(p, op) {
            it.put("msg", message.take(200)).put("time", System.currentTimeMillis())
            if (v != null) it.put("value", v).put("low", c != null && c.low > 0 && v < c.low)
        }
        val nowLow = isLow(p, op)
        if (nowLow && !wasLow) Notif.waiting(ctx, "Haraaga $op waa yar yahay: ${valueText(p, op)}. Automatic-ka $op wuu joogsaday — ku shub.")
    }

    /** USSD-gu wuxuu yiri "haraag kuma filna" → shirkaddaas automatic-keeda jooji; 15 daqiiqo kadib dib u hubi. */
    fun markEmpty(ctx: Context, op: String, message: String) {
        if (op.isBlank()) return
        val p = Prefs(ctx)
        val was = isLow(p, op)
        edit(p, op) { it.put("low", true).put("empty", true).put("msg", message.take(200)).put("time", System.currentTimeMillis())
            .put("checked", System.currentTimeMillis() - EVERY_MS + 15 * 60_000L) }
        if (!was) Notif.waiting(ctx, "⛔ Haraaga $op wuu dhammaaday — automatic-ka $op wuu joogsaday. Ku shub, kadib riix \"Waan ku shubay\".")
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
        return if (o.has("value")) "$" + fmt(o.getDouble("value")) else "—"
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
                .put("low", o.optBoolean("low")).put("time", o.optLong("time")))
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
