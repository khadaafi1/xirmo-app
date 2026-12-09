package so.xirmo.auto

import android.text.InputType
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// ===================== Macaamiisha =====================
// Macmiil: magac + number-ka data-da lagu shubo + xirmada uu rabo + numbarada lacagta uu ka soo diri karo.

private var custQuery = ""

fun MainActivity.buildCustomers(col: LinearLayout) {
    val db = Db.get(this)
    val all = db.customerGroups()
    val names = db.bundles().associate { it.id to it }

    col.button("Ku dar macmiil", R.drawable.ic_add) { editCustomer(null) }
    val q = col.input("Raadi (magac ama number)", custQuery, InputType.TYPE_CLASS_TEXT)
    q.setOnEditorActionListener { v, _, _ -> custQuery = v.text.toString().trim(); refresh(); true }
    col.text("", 4f)

    val qq = custQuery.filter { it.isLetterOrDigit() }.lowercase()
    val list = if (qq.isEmpty()) all else all.filter { g ->
        g.name.lowercase().contains(qq) || g.dataPhone.contains(qq) || g.payPhones.any { it.contains(qq) }
    }
    if (list.isEmpty()) {
        col.emptyState(R.drawable.ic_people, if (all.isEmpty()) "Weli macmiil ma jiro" else "Lama helin",
            "Ku dar macmiil: number-ka data-da, xirmada uu rabo iyo numbarada uu lacagta ka soo diro (EVC, eDahab…).")
    } else col.text("${list.size} macmiil", 13f, color = C.MUTED)

    for (g in list) {
        val c = col.card { editCustomer(g) }
        c.row().apply {
            icon(R.drawable.ic_people, C.PRIMARY, 46)
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(g.name.ifBlank { "Macmiil" }, 16f, bold = true)
            t.text("📶 Data: ${g.dataPhone}" + (Operators.of(Prefs(context), g.dataPhone)?.let { " ($it)" } ?: ""), 13f)
            val pays = g.payPhones.filter { it != g.dataPhone }
            if (pays.isNotEmpty()) t.text("💵 Lacag: ${pays.joinToString(", ")}", 12f, color = C.MUTED)
            val bs = g.bundleIds.mapNotNull { names[it] }.sortedBy { it.price }
            if (bs.isNotEmpty()) {
                val wrap = com.google.android.material.chip.ChipGroup(context).apply { chipSpacingVertical = dp(2) }
                bs.forEach { b -> wrap.addView(com.google.android.material.chip.Chip(context).apply {
                    text = "$${fmt(b.price)} → ${b.name}"; textSize = 12f; isClickable = false; chipMinHeight = dp(28f)
                    chipBackgroundColor = android.content.res.ColorStateList.valueOf(alpha(C.INFO, if (C.dark) 50 else 30)); setTextColor(C.TEXT)
                    chipStrokeWidth = 0f }) }
                t.addView(wrap)
            } else t.text("Bundle by amount", 12f, color = C.MUTED)
            when (g.status) {
                "blocked" -> t.pill("⛔ La xannibay", C.DANGER)
                "inactive" -> t.pill("⏸ Dansan", C.MUTED)
            }
        }
    }

    col.sectionTitle("Sida ay u shaqeyso")
    col.card(bg = alpha(C.INFO, 18), stroke = false).text(
        "• Lacag kasta oo ka timaada numbarada lacagta → data-da waxaa lagu shubaa number-ka data-da.\n" +
            "• Haddii lacagtu la mid tahay qiimaha xirmadiisa → isla xirmadaas ayaa loo diraa.\n" +
            "• Haddii kale → xirmada lacagtaas ku beegan; haddii aysan jirin → waiting list.\n" +
            "• Isbeddelku wuxuu tagayaa portal-ka iyo taleefannada kale (sync).", 13f
    )
}

private fun splitPhones(prefs: Prefs, s: String): List<String> =
    s.split(',', ';', '\n', ' ', '/').map { SmsParser.normalizePhone(prefs, it.trim()) }
        .filter { it.length >= 7 }.distinct()

/**
 * New / edit customer in 3 steps: who (name + data number), pays from (chips), bundles —
 * one tab per telecom, tick several (one per price): the amount they send picks the bundle.
 */
fun MainActivity.editCustomer(g: CustomerGroup?, preselect: Long? = null) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    val sel = (g?.bundleIds ?: emptyList()).toMutableList()
    if (preselect != null && preselect !in sel) {
        val pb = db.bundle(preselect)
        sel.removeAll { id -> db.bundle(id)?.let { pb != null && kotlin.math.abs(it.price - pb.price) < 0.001 } == true }
        sel.add(preselect)
    }
    val bundles = db.bundles().filter { it.active || it.id in sel }
    val ops = bundles.map { it.operator.ifBlank { "Other" } }.distinct()
    var tab = bundles.firstOrNull { it.id in sel }?.operator?.ifBlank { "Other" } ?: ops.firstOrNull() ?: ""
    var status = g?.status ?: "active"

    val f = FormSheet(this, if (g == null) "New customer" else "Edit customer", "3 quick steps", R.drawable.ic_people, C.PRIMARY2)
    fun step(n: Int, t: String, hint: String = "") = f.body.row().apply {
        setPadding(dp(2), dp(16), 0, dp(2))
        addView(android.widget.TextView(context).apply {
            text = "$n"; textSize = 11f; gravity = Gravity.CENTER; setTextColor(C.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(C.PRIMARY2) }
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        text(L(t).uppercase(), 12f, bold = true, color = C.MUTED).letterSpacing = 0.06f
        if (hint.isNotBlank()) text("  " + L(hint), 11.5f, color = C.MUTED)
    }

    // 1 — who
    step(1, "Who")
    val name = f.field("Name (optional)", g?.name ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, "Habiba Ali", R.drawable.ic_people)
    val data = f.field("Data number — bundles go here", g?.dataPhone ?: "", InputType.TYPE_CLASS_PHONE, "71xxxxxxx", R.drawable.ic_send)
    val opTag = f.info("", C.MUTED).apply { visibility = android.view.View.GONE; textSize = 12.5f }
    fun showOp() {
        val op = Operators.of(prefs, SmsParser.normalizePhone(prefs, data.text.toString()))
        opTag.visibility = if (op != null) android.view.View.VISIBLE else android.view.View.GONE
        if (op != null) { opTag.text = L("📶 $op number"); opTag.setTextColor(OpLogo.color(prefs, op)) }
    }
    data.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(e: android.text.Editable?) { showOp() }
        override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
    })
    showOp()

    // 2 — pays from (chips; the data number is always included)
    step(2, "Pays from", "— the data number is included")
    val pays = (g?.payPhones?.filter { it != g.dataPhone } ?: emptyList()).toMutableList()
    val payGroup = com.google.android.material.chip.ChipGroup(this).apply { chipSpacingHorizontal = dp(6) }
    f.body.addView(payGroup)
    fun renderPays() {
        payGroup.removeAllViews()
        pays.forEach { p -> payGroup.addView(com.google.android.material.chip.Chip(this).apply {
            text = "💵 $p" + (Operators.of(prefs, p)?.let { " · $it" } ?: ""); isCloseIconVisible = true
            setOnCloseIconClickListener { pays.remove(p); renderPays() } }) }
        payGroup.addView(com.google.android.material.chip.Chip(this).apply {
            text = L("＋ Add number"); setTextColor(C.PRIMARY)
            setOnClickListener {
                val inp = android.widget.EditText(this@editCustomer).apply { inputType = InputType.TYPE_CLASS_PHONE; hint = L("615xxxxxx (EVC, eDahab…)") }
                val box = LinearLayout(this@editCustomer).apply { setPadding(dp(22), dp(6), dp(22), 0); addView(inp, LinearLayout.LayoutParams(MATCH, WRAP)) }
                MaterialAlertDialogBuilder(this@editCustomer).setTitle(L("Number they pay from")).setView(box)
                    .setPositiveButton(L("Add")) { _, _ ->
                        splitPhones(prefs, inp.text.toString()).forEach { if (it !in pays) pays.add(it) }; renderPays() }
                    .setNegativeButton(L("Cancel"), null).show()
                inp.requestFocus()
            }
        })
    }
    renderPays()

    // 3 — bundles per telecom, several (one per price)
    step(3, "Bundles", "— tick one per price")
    val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val sum = f.info("", C.SUCCESS)
    f.body.removeView(sum)
    if (ops.size > 1) f.body.addView(tabs, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
    f.body.addView(listBox); f.body.addView(sum)
    fun rounded(fill: Int, stroke: Int, w: Int = 1) = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(13f); setColor(fill); setStroke(dp(w), stroke) }
    lateinit var render: () -> Unit
    render = {
        tabs.removeAllViews()
        ops.forEach { op ->
            val on = op == tab
            val col = if (op == "Other") C.MUTED else OpLogo.color(prefs, op)
            val has = sel.any { id -> bundles.firstOrNull { it.id == id }?.operator?.ifBlank { "Other" } == op }
            tabs.addView(android.widget.TextView(this).apply {
                text = "● " + op + if (has) " ✓" else ""; textSize = 13.5f; gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (on) C.TEXT else C.MUTED); setPadding(dp(6), dp(9), dp(6), dp(9))
                background = rounded(if (on) alpha(col, if (C.dark) 50 else 28) else C.BG, if (on) col else C.BORDER, if (on) 2 else 1)
                setOnClickListener { tab = op; render() }
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(6) })
        }
        listBox.removeAllViews()
        val taken = sel.mapNotNull { id -> bundles.firstOrNull { it.id == id } }.associateBy { "%.2f".format(it.price) }
        bundles.filter { it.operator.ifBlank { "Other" } == tab }.sortedWith(compareBy({ it.price }, { it.name.lowercase() })).forEach { b ->
            val on = b.id in sel
            val other = taken["%.2f".format(b.price)]?.takeIf { it.id != b.id }
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(12), dp(9))
                background = rounded(if (on) alpha(C.PRIMARY2, if (C.dark) 40 else 18) else C.CARD, if (on) C.PRIMARY2 else C.BORDER, if (on) 2 else 1)
                alpha = if (other != null) 0.45f else 1f
            }
            r.addView(android.widget.TextView(this).apply {
                text = if (on) "✓" else ""; gravity = Gravity.CENTER; setTextColor(C.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(7f)
                    if (on) setColor(C.PRIMARY2) else { setColor(0); setStroke(dp(2), C.MUTED) } }
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            r.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(b.name, 14.5f, bold = true).setPadding(0, 0, 0, 0)
            t.text(if (other != null) "$${fmt(b.price)} already taken by ${other.name}" else f.bMeta(b).ifBlank { b.operator }, 12f, color = C.MUTED).setPadding(0, 0, 0, 0)
            r.text("$" + fmt(b.price), 14.5f, bold = true, color = C.PRIMARY)
            if (other == null) r.setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                if (on) sel.remove(b.id) else sel.add(b.id); render() }
            listBox.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        }
        if (listBox.childCount == 0) listBox.text("No bundles for this company", 13f, color = C.MUTED)
        val nm = name.text.toString().trim().ifBlank { L("the customer") }
        val picked = sel.mapNotNull { id -> bundles.firstOrNull { it.id == id } }.sortedBy { it.price }
        sum.text = if (picked.isEmpty()) L("No bundle ticked — the amount they send decides the bundle.")
            else picked.joinToString("\n") { "When $nm sends $${fmt(it.price)} → ${it.name}" } + "\n" + L("Any other amount → the bundle with that price")
    }
    render()

    // more — status (collapsed)
    val stKeys = listOf("active", "inactive", "blocked")
    val stNames = listOf("✅ Active", "⏸ Inactive", "⛔ Blocked")
    val more = f.body.text("More: status (${stNames[stKeys.indexOf(status).coerceAtLeast(0)]}) ›", 13.5f, bold = true, color = C.PRIMARY)
    more.setPadding(dp(2), dp(14), 0, dp(4))
    more.setOnClickListener {
        MaterialAlertDialogBuilder(this).setTitle(L("Customer status"))
            .setSingleChoiceItems(stNames.map { L(it) }.toTypedArray(), stKeys.indexOf(status).coerceAtLeast(0)) { d, w ->
                status = stKeys[w]; more.text = L("More: status (${stNames[w]}) ›"); d.dismiss() }.show()
    }

    f.actions("Save customer", R.drawable.ic_check, onPrimary = {
        val dp0 = SmsParser.normalizePhone(prefs, data.text.toString().trim())
        val payers = (pays + dp0).filter { it.length >= 7 }.distinct()
        val clash = payers.mapNotNull { p -> db.customerFor(p)?.takeIf { it.key != g?.key }?.let { p to it } }.firstOrNull()
        when {
            dp0.length < 7 -> { f.error("📞 Enter the data number"); false }
            clash != null -> {
                val other = db.customerGroups().firstOrNull { it.key == clash.second.key }
                val who = clash.second.name.ifBlank { clash.second.dataPhone }
                MaterialAlertDialogBuilder(this)
                    .setTitle(L("${clash.first} is already $who's"))
                    .setMessage(L("One number belongs to one customer only — add the new bundle to $who instead."))
                    .setPositiveButton(L("Open $who → add a bundle")) { _, _ ->
                        f.dlg.dismiss(); if (other != null) editCustomer(other, sel.lastOrNull()) }
                    .setNegativeButton(L("Use a different number")) { _, _ -> data.requestFocus(); data.selectAll() }
                    .setNeutralButton(L("Cancel"), null).show()
                false
            }
            else -> {
                val ids = sel.toList()
                val id = g?.custId?.ifBlank { null } ?: UUID.randomUUID().toString().take(8)
                val nm = name.text.toString().trim()
                db.saveCustomerGroup(g?.key, payers.map { Customer(it, dp0, nm, ids.firstOrNull(), id, status, ids) })
                queueCustomerOp(prefs, JSONObject().put("op", "save").put("id", id).put("name", nm).put("dataPhone", dp0).put("status", status)
                    .put("bundleId", ids.firstOrNull() ?: "").put("bundleIds", JSONArray(ids)).put("payPhones", JSONArray(payers))
                    .apply { if (g != null && g.custId.isBlank()) put("oldPayPhones", JSONArray(g.payPhones)) })
                Audit.log(prefs, "macmiil", "${payers.joinToString(",")} → $dp0" + (if (ids.isNotEmpty()) " (bundles ${ids.joinToString(",")})" else ""))
                val moved = try { Incoming.recheckUnregistered(this) } catch (e: Exception) { 0 }
                Toast.makeText(this, L(if (moved > 0) "Saved — $moved waiting payment(s) sent" else "✅ Saved"), Toast.LENGTH_SHORT).show()
                refresh()
                true
            }
        }
    }, danger = g?.let { gg -> "Delete" to {
        MaterialAlertDialogBuilder(this)
            .setMessage(L("Delete ${gg.name.ifBlank { gg.dataPhone }}?"))
            .setPositiveButton(L("Delete")) { _, _ ->
                db.deleteCustomerGroup(gg.key)
                queueCustomerOp(prefs, JSONObject().put("op", "del").put("id", gg.custId).put("payPhones", JSONArray(gg.payPhones)))
                Audit.log(prefs, "macmiil:tirtir", gg.dataPhone)
                refresh()
            }
            .setNegativeButton(L("Cancel"), null).show()
    } })
    f.show()
}

private fun MainActivity.queueCustomerOp(prefs: Prefs, op: JSONObject) {
    val arr = try { JSONArray(prefs.pendingCustomerOps) } catch (e: Exception) { JSONArray() }
    arr.put(op)
    prefs.pendingCustomerOps = arr.toString()
    if (prefs.loggedIn) SyncManager.syncSoon(this)
}
