package so.xirmo.auto

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONArray
import org.json.JSONObject

/** Per-bundle info from the portal: catalog, on/off timer, 30-day sales, price change, change waiting for approval. */
data class BMeta(val master: Boolean, val offUntil: Long, val offBy: String, val sold: Int, val profit: Double,
                 val prevPrice: Double, val priceChanged: Long, val changePending: Boolean)

object BundleInfo {
    fun meta(p: Prefs): Map<Long, BMeta> = try {
        val o = JSONObject(p.bundleMeta)
        o.keys().asSequence().associate { k ->
            val m = o.getJSONObject(k)
            k.toLong() to BMeta(m.optBoolean("master"), m.optLong("offUntil"), m.optString("offBy"), m.optInt("sold"), m.optDouble("profit", 0.0),
                m.optDouble("prevPrice", 0.0), m.optLong("priceChanged"), m.optBoolean("changePending"))
        }
    } catch (e: Exception) { emptyMap() }

    /** Company users never see USSD codes. */
    fun canSeeUssd(p: Prefs) = p.userRole == "superadmin" || "b_ussd" in p.perms
    fun mask(p: Prefs, s: String) = if (canSeeUssd(p)) s else s.replace(Regex("[*#][^\\s|]*#"), "•••")

    /** One notification per catalog price change (sent by the owner). */
    fun notifyPriceChanges(ctx: android.content.Context, p: Prefs) {
        val seen = p.seenNotices.toMutableSet()
        val names = Db.get(ctx).bundles().associate { it.id to it }
        var changed = false
        meta(p).forEach { (id, m) ->
            if (m.priceChanged <= 0) return@forEach
            val key = "$id:${m.priceChanged}"
            if (key in seen) return@forEach
            seen += key; changed = true
            val b = names[id] ?: return@forEach
            Notif.waiting(ctx, "📢 Price update — ${b.name}: now $${fmt(b.price)} (was $${fmt(m.prevPrice)})")
        }
        if (changed) p.seenNotices = seen.toList().takeLast(200).toSet()
    }
}

private fun MainActivity.queueOp(prefs: Prefs, op: JSONObject) {
    val arr = try { JSONArray(prefs.pendingBundleOps) } catch (e: Exception) { JSONArray() }
    arr.put(op); prefs.pendingBundleOps = arr.toString()
    SyncManager.syncSoon(this)
}

/** Switch a bundle on, or off for a while (it comes back on by itself). */
fun MainActivity.toggleBundle(b: Xirmo) {
    val prefs = Prefs(this)
    fun apply(on: Boolean, until: Long) {
        Db.get(this).saveBundle(b.copy(active = on))
        queueOp(prefs, JSONObject().put("op", "toggle").put("id", b.id).put("active", on).put("until", until))
        try {   // show the timer right away; the portal confirms at the next sync
            val o = JSONObject(prefs.bundleMeta); val m = o.optJSONObject(b.id.toString()) ?: JSONObject()
            m.put("offUntil", if (on) 0 else until).put("offBy", if (on) "" else prefs.userLogin); o.put(b.id.toString(), m); prefs.bundleMeta = o.toString()
        } catch (e: Exception) {}
        Audit.log(prefs, if (on) "xirmo:shid" else "xirmo:dami", b.name)
        Toast.makeText(this, L(if (on) "${b.name} is on" else "${b.name} is off"), Toast.LENGTH_SHORT).show()
        refresh()
    }
    if (!b.active) { apply(true, 0); return }
    val night = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59) }.timeInMillis
    val now = System.currentTimeMillis()
    val opts = listOf("For 1 hour" to now + 3600_000L, "Until tonight (23:59)" to night, "For 3 days" to now + 3 * 86_400_000L, "Until I switch it on" to 0L)
    MaterialAlertDialogBuilder(this)
        .setTitle(L("Switch off ${b.name}"))
        .setItems(opts.map { (l, u) -> L(l) + if (u > 0) "   ·  " + DateFormat.format("EEE HH:mm", u) else "" }.toTypedArray()) { _, i -> apply(false, opts[i].second) }
        .setNegativeButton(L("Cancel"), null).show()
}

fun MainActivity.buildBundles2(col: LinearLayout) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    val admin = prefs.userRole == "admin" && prefs.can("b_add")
    val canToggle = prefs.can("b_toggle")
    val meta = BundleInfo.meta(prefs)
    val bundles = db.bundles()

    if (admin) col.button("Ku dar xirmo", R.drawable.ic_add) { editBundle(null) }
    if (prefs.bundleErrors.isNotBlank()) {
        val e = col.card(bg = alpha(C.DANGER, 26))
        e.text("Portal-ku wuu diiday:\n${prefs.bundleErrors}", 13f, bold = true, color = C.DANGER)
        e.button("Waan fahmay", outlined = true) { prefs.bundleErrors = ""; refresh() }
    }
    // Waiting for approval / not approved (own bundles made by the admin)
    val pend = try { JSONArray(prefs.pendingBundlesJson) } catch (e: Exception) { JSONArray() }
    if (pend.length() > 0) {
        val c = col.card(bg = alpha(C.WARNING, if (C.dark) 30 else 20))
        c.text("⏳ Waiting for approval", 15f, bold = true, color = C.WARNING)
        for (i in 0 until pend.length()) {
            val o = pend.getJSONObject(i)
            val rej = o.optString("status") == "rejected"
            c.text((if (rej) "✕ " else "• ") + o.optString("name") + "  $" + fmt(o.optDouble("price")) +
                (if (rej) "  — not approved" + o.optString("note").let { if (it.isNotBlank()) ": $it" else "" } else ""), 13f, color = if (rej) C.DANGER else C.TEXT)
        }
    }

    if (bundles.isEmpty()) { col.emptyState(R.drawable.ic_tag, "Weli xirmo ma jirto", if (admin) "Riix \"Ku dar xirmo\"." else "Admin-ka ayaa xirmooyinka ku daraya."); return }

    // filter chips: All / On / Off / Not selling
    val f = prefs.bundleSeg
    val counts = mapOf("all" to bundles.size, "on" to bundles.count { it.active }, "off" to bundles.count { !it.active },
        "idle" to bundles.count { it.active && (meta[it.id]?.sold ?: 0) == 0 })
    val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
    val cg = ChipGroup(this).apply { isSingleLine = true; isSingleSelection = true }
    hs.addView(cg); col.addView(hs)
    listOf("all" to "All", "on" to "On", "off" to "Off", "idle" to "Not selling").forEach { (k, l) ->
        cg.addView(Chip(this).apply { text = L(l) + " " + counts[k]; isCheckable = true; isChecked = f == k
            setOnClickListener { prefs.bundleSeg = k; refresh() } })
    }
    val list = bundles.filter { b -> when (f) { "on" -> b.active; "off" -> !b.active; "idle" -> b.active && (meta[b.id]?.sold ?: 0) == 0; else -> true } }

    list.groupBy { it.operator }.forEach { (op, items) ->
        val hdr = col.row().apply { setPadding(dp(2), dp(14), 0, dp(8)) }
        hdr.opBadge(op.ifBlank { "Xirmo" }, 26)
        hdr.text("  " + op.ifBlank { "Xirmo" } + "  ·  ${items.size}", 15f, bold = true)
        val card = col.card(stroke = true)
        card.setPadding(dp(14), dp(4), dp(14), dp(4))
        val fams = items.groupBy { BundleSort.family(it.name) }
        val showFam = fams.size > 1
        items.forEachIndexed { i, b ->
            val m = meta[b.id]
            val fk = BundleSort.family(b.name)
            if (showFam && (i == 0 || BundleSort.family(items[i - 1].name) != fk)) {
                val fh = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(if (i == 0) 8 else 12), 0, 0) }
                card.addView(fh)
                fh.addView(TextView(this).apply { text = BundleSort.label(fams[fk].orEmpty()); textSize = 11.5f; letterSpacing = 0.06f
                    setTextColor(C.PRIMARY); typeface = C.boldFace }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                fh.addView(TextView(this).apply { text = "${fams[fk]?.size ?: 0}"; textSize = 11.5f; setTextColor(C.MUTED); typeface = C.boldFace })
            }
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)) }
            card.addView(r)
            r.opBadge(b.operator.ifBlank { "Xirmo" }, 34)
            val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            r.addView(mid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            mid.addView(TextView(this).apply {
                text = android.text.SpannableStringBuilder(b.name).apply {
                    val s = length; append("  $" + fmt(b.price) + if (m?.master == true) "  🔒" else "")
                    setSpan(android.text.style.ForegroundColorSpan(C.MUTED), s, length, 0)
                    setSpan(android.text.style.RelativeSizeSpan(0.85f), s, length, 0)
                }
                textSize = 15.5f; setTextColor(C.TEXT); setTypeface(typeface, Typeface.BOLD); maxLines = 2
            })
            val (line, col2) = when {
                !b.active && (m?.offUntil ?: 0) > System.currentTimeMillis() -> "⏸ Off until " + DateFormat.format("EEE HH:mm", m!!.offUntil) + (if (m.offBy.isNotBlank()) " • ${m.offBy}" else "") to C.WARNING
                !b.active -> "Off" + (if (m?.offBy?.isNotBlank() == true) " • ${m.offBy}" else "") to C.MUTED
                m?.changePending == true -> "⏳ Change waiting for approval" to C.WARNING
                (m?.priceChanged ?: 0) > 0 -> "🔔 Price changed (was $" + fmt(m!!.prevPrice) + ")" to C.PRIMARY
                (m?.sold ?: 0) > 0 -> (if (m!!.sold > 50) "🔥 " else "") + "${m.sold} sold • $" + fmt(m.profit) + " profit • 30 days" to C.MUTED
                else -> "Not sold in 30 days" to C.DANGER
            }
            mid.text(line, 12.5f, color = col2)
            if (canToggle) r.addView(MaterialSwitch(this).apply {
                isChecked = b.active
                setOnClickListener { isChecked = b.active; toggleBundle(b) }
            })
            if (admin && m?.master != true) r.setOnClickListener { editBundle(b) }
            if (i < items.size - 1 && BundleSort.family(items[i + 1].name) == fk) card.addView(View(this).apply { setBackgroundColor(C.BORDER) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        }
    }
    col.text("🔒 Catalog bundles: the price and USSD are set by Xirmo. Switch a bundle off to stop selling it for a while.", 12f, color = C.MUTED)
        .apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(10), dp(8), dp(4)) }
}

/** Billing (admin + dealer, read-only): what the company owes, its invoice and its receipts. */
fun MainActivity.buildBilling(col: LinearLayout) {
    val prefs = Prefs(this)
    val b = try { JSONObject(prefs.billingJson) } catch (e: Exception) { null }
    if (b == null) { col.emptyState(R.drawable.ic_money, "Billing", "Waiting for the first sync…"); return }
    val owed = b.optDouble("owed", 0.0)
    val inv = b.optJSONObject("invoice")
    val payNumber = b.optString("payNumber")

    val hero = col.card(bg = C.PRIMARY2)
    val due = inv?.optLong("due") ?: 0L
    val late = owed > 0 && due in 1 until System.currentTimeMillis()
    hero.text(if (owed > 0) "Amount due" else "Nothing to pay", 14f, color = 0xFFDBE7FF.toInt())
    hero.text("$" + fmt(owed), 34f, bold = true, color = C.WHITE)
    if (inv != null && owed > 0) hero.text(inv.optString("no") + "  •  " + (if (late) "Overdue since " else "Due ") + DateFormat.format("dd MMM yyyy", due), 13.5f,
        color = if (late) 0xFFFCA5A5.toInt() else 0xFFDBE7FF.toInt())
    if (owed > 0 && payNumber.isNotBlank()) {
        val amt = fmt(Math.round((inv?.let { it.optDouble("amount") - it.optDouble("paid") } ?: owed) * 100) / 100.0)
        val code = "*712*$payNumber*$amt#"
        hero.button("Pay with EVC Plus", R.drawable.ic_money) {
            try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(code)))) }
            catch (e: Exception) { Toast.makeText(this, code, Toast.LENGTH_LONG).show() }
        }
        hero.text("Send to $payNumber from ${b.optString("phone").ifBlank { "your company number" }} — confirmed automatically", 12f, color = 0xFFDBE7FF.toInt())
    }
    val info = col.card(stroke = true)
    val r = info.row()
    fun cell(label: String, value: String) {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        r.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c.text(label, 12.5f, color = C.MUTED); c.text(value, 17f, bold = true)
    }
    val cyc = b.optInt("cycle", 12)
    cell("Paid until", DateFormat.format("dd MMM yyyy", b.optLong("expires")).toString())
    cell("Plan", "$" + fmt(b.optDouble("cyclePrice")) + " / " + when (cyc) { 1 -> "month"; 12 -> "year"; else -> "$cyc months" })

    col.sectionTitle("Payments")
    val pays = b.optJSONArray("payments") ?: JSONArray()
    val pc = col.card(stroke = true)
    if (pays.length() == 0) pc.text("No payments yet", 14f, color = C.MUTED)
    for (i in 0 until pays.length()) {
        val p = pays.getJSONObject(i)
        val row = pc.row().apply { setPadding(0, dp(8), 0, dp(8)) }
        row.icon(R.drawable.ic_check, C.SUCCESS, 34)
        val m = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(m, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        m.text(p.optString("no") + "  •  $" + fmt(p.optDouble("amount")), 15f, bold = true)
        m.text(DateFormat.format("dd MMM yyyy", p.optLong("created")).toString() + listOf(p.optString("method"), p.optString("invoice")).filter { it.isNotBlank() }.joinToString(" • ", " • "), 12.5f, color = C.MUTED)
    }
    col.text(if (prefs.userRole == "admin") "Receipts and invoices (PDF): portal → Billing." else "Dealers can see billing but not change it.", 12f, color = C.MUTED)
        .apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
}
