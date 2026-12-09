package so.xirmo.auto

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch

/** Shared building blocks for the Settings screens + the SIM PIN sheet (also opened from the dashboard). */

/** Wallet balances read from payment SMS ("Haraagaagu waa…"): name, value text, time. */
object Wallets {
    private val NAMES = mapOf("192" to "EVC Plus", "evcplus" to "EVC Plus", "evc plus" to "EVC Plus", "edahab" to "eDahab",
        "zaad" to "Zaad", "sahal" to "Sahal", "mycash" to "MyCash", "jeeb" to "Jeeb", "premier wallet" to "Premier Wallet")

    fun name(sender: String): String = NAMES[sender.trim().lowercase()] ?: sender.trim().ifBlank { "Wallet" }

    fun list(p: Prefs): List<Triple<String, String, Long>> {
        val o = try { org.json.JSONObject(p.wallets) } catch (e: Exception) { return emptyList() }
        val out = LinkedHashMap<String, Triple<String, String, Long>>()
        o.keys().forEach { k ->
            val w = o.optJSONObject(k) ?: return@forEach
            val n = name(k)
            val t = w.optLong("t")
            // the same wallet can arrive under two sender names (192 / EVCPlus) — keep the newest
            if ((out[n]?.third ?: -1L) < t) out[n] = Triple(n, "$" + fmt(w.optDouble("v")), t)
        }
        return out.values.sortedByDescending { it.third }
    }
}

/** A rounded group of rows (iOS/Android settings style). Returns the column to add rows to. */
fun LinearLayout.settingsGroup(highlight: Int? = null): LinearLayout {
    val card = MaterialCardView(context).apply {
        radius = context.dp(20f); cardElevation = 0f
        strokeWidth = context.dp(if (highlight != null) 1.5f else 1f).toInt()
        strokeColor = highlight?.let { alpha(it, 140) } ?: C.BORDER
        setCardBackgroundColor(highlight?.let { alpha(it, if (C.dark) 26 else 16) } ?: C.CARD)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(10) }
    }
    val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    card.addView(col)
    addView(card)
    return col
}

fun LinearLayout.settingsHeader(s: String) {
    text(s.uppercase(), 11.5f, bold = true, color = C.MUTED).apply {
        letterSpacing = 0.08f; setPadding(context.dp(6), context.dp(14), 0, context.dp(6))
    }
}

/**
 * One settings row: icon, title, subtitle, and on the right a value / chevron / switch.
 * Returns the subtitle view so callers can update it.
 */
fun LinearLayout.settingsRow(
    iconRes: Int, tint: Int, title: String, sub: String = "", value: String? = null, valueColor: Int = C.PRIMARY,
    subColor: Int = C.MUTED, switch: Boolean? = null, onSwitch: ((MaterialSwitch, Boolean) -> Unit)? = null,
    onClick: (() -> Unit)? = null
): TextView {
    if (childCount > 0) addView(View(context).apply { setBackgroundColor(C.BORDER) },
        LinearLayout.LayoutParams(MATCH, context.dp(1)).apply { marginStart = context.dp(60) })
    val r = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
        minimumHeight = context.dp(60)
    }
    addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
    r.icon(iconRes, tint, 36)
    val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    r.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
    t.text(title, 15f, bold = true).setPadding(0, 0, 0, 0)
    val subV = t.text(sub, 12.5f, color = subColor).apply { setPadding(0, context.dp(1), 0, 0); if (sub.isBlank()) visibility = View.GONE }
    var sw: MaterialSwitch? = null
    when {
        switch != null -> {
            sw = MaterialSwitch(context).apply { isChecked = switch }
            r.addView(sw)
            sw.setOnCheckedChangeListener { b, c -> onSwitch?.invoke(b as MaterialSwitch, c) }
            r.setOnClickListener { sw.toggle() }
        }
        value != null -> r.addView(TextView(context).apply {
            text = L(value); textSize = 13.5f; setTextColor(valueColor); setTypeface(typeface, Typeface.BOLD)
            setPadding(context.dp(8), 0, 0, 0)
        })
        onClick != null -> r.addView(TextView(context).apply { text = "›"; textSize = 22f; setTextColor(C.MUTED); setPadding(context.dp(8), 0, 0, context.dp(2)) })
    }
    if (onClick != null && sw == null) { r.isClickable = true; r.setOnClickListener { onClick() }
        r.background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(alpha(C.PRIMARY, 40)), null, null) }
    return subV
}

/** "SIM 1 · Amtel ✓ • SIM 2 · Hormuud not set" */
fun pinSummary(act: Activity, p: Prefs): Pair<String, Boolean> {
    val sims = SimHelper.sims(act)
    val missing = SimHelper.missingPins(act, p)
    if (p.samePin || sims.size < 2) return (if (p.pin.isBlank()) "Not set — bundles can't be sent" else
        "Saved" + (if (sims.size > 1) " • same PIN for both SIMs" else "")) to missing.isEmpty()
    return sims.joinToString("  •  ") { s -> "SIM ${s.slot + 1} · ${s.carrier.ifBlank { s.display }} " +
        (if (p.pinFor(s.slot).isNotBlank()) "✓" else "not set") } to missing.isEmpty()
}

/**
 * SIM PIN sheet: one PIN for every SIM, or each SIM its own (data SIM vs EVC SIM).
 * PINs never leave the phone (encrypted "vault" prefs).
 */
fun Activity.pinSheet(onDone: () -> Unit = {}) {
    val p = Prefs(this)
    val sims = SimHelper.sims(this)
    val f = FormSheet(this, "SIM PINs", "The app uses the PIN of the SIM it dials from", R.drawable.ic_settings)
    f.info("🛡 Saved encrypted on this phone only. Never sent to the portal — logging out keeps it.", C.SUCCESS)
    val multi = sims.size > 1
    var same = p.samePin || !multi
    val sameBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val perBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    if (multi) {
        val sw = MaterialSwitch(this).apply {
            text = L("Same PIN for all SIMs"); isChecked = same; setTextColor(C.TEXT); textSize = 15f
            setPadding(dp(14), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(alpha(C.TEXT, if (C.dark) 18 else 10)) }
        }
        f.body.addView(sw, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        sw.setOnCheckedChangeListener { _, c -> same = c; sameBox.visibility = if (c) View.VISIBLE else View.GONE; perBox.visibility = if (c) View.GONE else View.VISIBLE }
    }
    f.body.addView(sameBox); f.body.addView(perBox)

    // shared PIN
    fun pinPair(box: LinearLayout, title: String?, sub: String?, saved: Boolean): Pair<android.widget.EditText, android.widget.EditText> {
        if (title != null) box.row().apply {
            setPadding(dp(2), dp(14), 0, 0)
            text(title, 15f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            text(if (saved) "✓ saved" else "not set", 12.5f, bold = true, color = if (saved) C.SUCCESS else C.DANGER)
        }
        if (sub != null) box.text(sub, 12.5f, color = C.MUTED).setPadding(dp(2), 0, 0, 0)
        val parent = f.body
        // FormSheet.field adds to body; move the field into our box
        val a = f.field(if (saved) "New PIN (leave empty to keep)" else "PIN", "", PIN_TYPE)
        val b = f.field("Repeat PIN", "", PIN_TYPE)
        listOf(a, b).forEach { et -> val til = et.parent.parent as View; parent.removeView(til); box.addView(til) }
        return a to b
    }
    val shared = pinPair(sameBox, if (multi) "All SIMs" else null, null, p.pin.isNotBlank())
    val per = sims.map { s ->
        val role = buildString {
            val ops = Db.get(this@pinSheet).bundles(true).map { it.operator }.filter { it.isNotBlank() }.distinct()
                .filter { op -> SimHelper.simFor(this@pinSheet, op)?.slot == s.slot }
            if (ops.isNotEmpty()) append("Sends ${ops.joinToString("/")} bundles")
            val ref = Refund.checks(p).map { it.operator }.filter { op -> SimHelper.simFor(this@pinSheet, op)?.slot == s.slot }
            if (ref.isNotEmpty()) { if (isNotEmpty()) append(" • "); append("refunds") }
            if (isEmpty()) append("Mobile money / bundles")
        }
        s to pinPair(perBox, "SIM ${s.slot + 1} · ${s.carrier.ifBlank { s.display }}", role, p.simPin(s.slot).isNotBlank())
    }
    sameBox.visibility = if (same) View.VISIBLE else View.GONE
    perBox.visibility = if (same) View.GONE else View.VISIBLE

    f.actions("Save", R.drawable.ic_check, onPrimary = {
        fun check(a: android.widget.EditText, b: android.widget.EditText, label: String): String? {
            val x = a.text.toString().trim(); val y = b.text.toString().trim()
            if (x.isEmpty() && y.isEmpty()) return null
            if (x.length < 3 || !x.all { it.isDigit() }) { f.error("$label: use digits only (at least 3)"); return "!" }
            if (x != y) { f.error("$label: the two PINs don't match"); a.setText(""); b.setText(""); a.requestFocus(); return "!" }
            return x
        }
        if (same) {
            val v = check(shared.first, shared.second, if (multi) "All SIMs" else "PIN")
            if (v == "!") return@actions false
            if (v == null && p.pin.isBlank()) { f.error("Enter the PIN"); return@actions false }
            if (v != null) p.pin = v
            p.samePin = true
        } else {
            val vals = per.map { (s, pair) -> s to check(pair.first, pair.second, "SIM ${s.slot + 1}") }
            if (vals.any { it.second == "!" }) return@actions false
            val stillMissing = vals.filter { (s, v) -> v == null && p.simPin(s.slot).isBlank() && p.pin.isBlank() }
            if (stillMissing.isNotEmpty()) { f.error("Enter the PIN for SIM ${stillMissing.first().first.slot + 1}"); return@actions false }
            vals.forEach { (s, v) -> if (v != null) p.setSimPin(s.slot, v) }
            p.samePin = false
        }
        Audit.log(p, "pin", if (same) "same PIN" else "PIN per SIM") // never the PIN itself
        Toast.makeText(this, L("✅ PIN saved"), Toast.LENGTH_SHORT).show()
        QueueManager.kick(this)
        onDone()
        true
    })
    f.show()
}
