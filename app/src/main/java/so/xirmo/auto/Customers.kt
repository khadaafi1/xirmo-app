package so.xirmo.auto

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// ===================== Macaamiisha =====================
// Macmiil: magac + number-ka data-da lagu shubo + xirmada uu rabo + numbarada lacagta uu ka soo diri karo.

private var custQuery = ""
private var restoreCustSearchFocus = false
private var custSearchSelectionStart = 0
private var custSearchSelectionEnd = 0

/** Next automatic name: "Customer N" (numbers never repeat on this phone; the server fixes clashes). */
fun nextCustomerName(db: Db, prefs: Prefs): String {
    val mx = db.customerGroups().mapNotNull { Regex("^Customer (\\d+)$").find(it.name.trim())?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
    return "Customer ${maxOf(mx, prefs.custNo) + 1}"
}

fun MainActivity.buildCustomers(col: LinearLayout) {
    val db = Db.get(this)
    val all = db.customerGroups()
    val names = db.bundles().associate { it.id to it }

    val q = col.input("Search name or number…", custQuery, InputType.TYPE_CLASS_TEXT)
    val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    var searchTask: Runnable? = null
    if (restoreCustSearchFocus) {
        val selectionStart = custSearchSelectionStart
        val selectionEnd = custSearchSelectionEnd
        restoreCustSearchFocus = false
        q.post {
            q.requestFocus()
            q.setSelection(
                selectionStart.coerceIn(0, q.text?.length ?: 0),
                selectionEnd.coerceIn(0, q.text?.length ?: 0)
            )
            (getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.showSoftInput(q, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }
    q.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) {
            searchTask?.let(searchHandler::removeCallbacks)
            val query = s?.toString()?.trim().orEmpty()
            custSearchSelectionStart = q.selectionStart.coerceAtLeast(0)
            custSearchSelectionEnd = q.selectionEnd.coerceAtLeast(0)
            searchTask = Runnable {
                if (custQuery != query) {
                    custQuery = query
                    restoreCustSearchFocus = true
                    refresh()
                }
            }.also { searchHandler.postDelayed(it, 180) }
        }
    })
    // last 30 days per customer: sent / waiting / problem (rejected, refunded or a failed try)
    val since = System.currentTimeMillis() - 30L * 86_400_000L
    val recent = db.txns(null, 3000).filter { it.created >= since }
    fun statsOf(g: CustomerGroup): IntArray {
        val nums = (g.payPhones + g.dataPhone).toSet()
        val mine = recent.filter { it.phone in nums || it.payer in nums }
        return intArrayOf(mine.count { it.status == Status.DONE }, mine.count { it.status == Status.WAITING },
            mine.count { it.status == Status.REJECTED || it.status == Status.REFUNDED || (it.status == Status.WAITING && it.attempts > 0) }, 0)
    }
    val stats = all.associate { it.key to statsOf(it) }
    val lastAt = all.associate { g -> val nums = (g.payPhones + g.dataPhone).toSet(); g.key to (recent.filter { it.phone in nums || it.payer in nums }.maxOfOrNull { it.created } ?: 0L) }
    // all-time buying: active = bought in the last 14 days, absent = bought before but not for 14+ days, new = never bought
    val buys = db.buyStats()
    fun lifeOf(g: CustomerGroup): Triple<Int, Double, Long> {
        var n = 0; var s = 0.0; var l = 0L
        (g.payPhones + g.dataPhone).toSet().forEach { p -> buys[p]?.let { n += it.first; s += it.second; l = maxOf(l, it.third) } }
        return Triple(n, s, l)
    }
    val life = all.associate { it.key to lifeOf(it) }
    val nowMs = System.currentTimeMillis()
    fun daysAway(g: CustomerGroup): Int = life[g.key]?.third?.takeIf { it > 0 }?.let { ((nowMs - it) / 86_400_000L).toInt() } ?: -1
    fun segOf(g: CustomerGroup) = daysAway(g).let { d -> if (d < 0) "new" else if (d < 14) "active" else "absent" }
    val segs = listOf("all" to "All ${all.size}", "active" to "🟢 Active ${all.count { segOf(it) == "active" }}",
        "absent" to "🟠 Absent ${all.count { segOf(it) == "absent" }}", "problem" to "! Problem ${all.count { (stats[it.key]?.get(2) ?: 0) > 0 }}",
        "new" to "✨ New ${all.count { segOf(it) == "new" }}")
    val group = com.google.android.material.chip.ChipGroup(this).apply { isSingleLine = true; isSingleSelection = true }
    segs.forEach { (k, l) -> group.addView(com.google.android.material.chip.Chip(this).apply {
        text = l; isCheckable = true; isChecked = custSeg == k; isCheckedIconVisible = false; textSize = 13.5f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        chipBackgroundColor = android.content.res.ColorStateList.valueOf(if (custSeg == k) C.PRIMARY else C.CARD)
        setTextColor(if (custSeg == k) C.WHITE else C.TEXT)
        chipStrokeWidth = if (custSeg == k) 0f else dp(1f); chipStrokeColor = android.content.res.ColorStateList.valueOf(C.BORDER)
        setOnClickListener { custSeg = k; refresh() } }) }
    col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(group) })

    val qq = custQuery.filter { it.isLetterOrDigit() }.lowercase()
    val list = (if (qq.isEmpty()) all else all.filter { g ->
        g.name.lowercase().contains(qq) || g.dataPhone.contains(qq) || g.payPhones.any { it.contains(qq) }
    }).filter { g -> val s = stats[g.key] ?: intArrayOf(0, 0, 0, 0)
        when (custSeg) { "active" -> segOf(g) == "active"; "absent" -> segOf(g) == "absent"; "new" -> segOf(g) == "new"; "problem" -> s[2] > 0; else -> true } }
        .let { l -> if (custSeg == "absent") l.sortedByDescending { daysAway(it) } else l }
        .let { l -> val fresh = justAdded.isNotBlank() && nowMs - justAddedAt < 10 * 60_000L
            if (fresh) l.sortedByDescending { it.custId == justAdded } else l }
    if (custSeg == "absent" && list.isNotEmpty()) col.text("Bought before, nothing for 14+ days — call or message them", 12.5f, color = C.MUTED).setPadding(dp(4), dp(2), 0, dp(6))
    if (list.isEmpty()) {
        col.emptyState(R.drawable.ic_people, if (all.isEmpty()) "No customers yet" else "Not found",
            "Add a customer: data number, preferred bundle and the numbers they pay from (EVC, eDahab…).")
    }

    for (g in list) {
        val st = stats[g.key] ?: intArrayOf(0, 0, 0, 0)
        val tone = when { st[2] > 0 -> C.DANGER; st[1] > 0 -> C.WARNING; else -> C.PRIMARY }
        val seg = segOf(g); val away = daysAway(g); val lf = life[g.key] ?: Triple(0, 0.0, 0L)
        val isNewCard = g.custId.isNotBlank() && g.custId == justAdded && nowMs - justAddedAt < 10 * 60_000L
        val tone2 = when { st[2] > 0 -> C.DANGER; seg == "absent" -> C.WARNING; seg == "active" -> C.SUCCESS; else -> C.PRIMARY }
        val c = col.card { showCustomer(g) }
        if (isNewCard) (c.parent as? com.google.android.material.card.MaterialCardView)?.apply { strokeWidth = dp(2); strokeColor = C.PRIMARY }
        c.row().apply {
            addView(TextView(context).apply {
                val num = Regex("^Customer (\\d+)$").find(g.name.trim())?.groupValues?.get(1)
                text = num ?: g.name.ifBlank { g.dataPhone }.trim().take(1).uppercase(); textSize = if ((num?.length ?: 1) > 2) 14f else 17f; setTextColor(tone2)
                setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = android.view.Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(alpha(tone2, 30)) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(g.name.ifBlank { "Customer" }, 17f, bold = true)
            val pays = g.payPhones.filter { it != g.dataPhone }
            t.text((if (pays.isNotEmpty()) "Pays ${pays.joinToString(", ")} → data ${g.dataPhone}" else "Pays & gets data on ${g.dataPhone}") +
                (Operators.of(Prefs(context), g.dataPhone)?.let { " ($it)" } ?: ""), 12.5f, color = C.MUTED)
            val bs = g.bundleIds.mapNotNull { names[it] }.sortedBy { g.priceOf(it) }
            if (g.prices.isNotEmpty()) t.pill("🏷 Discount", C.SUCCESS)
            if (bs.isNotEmpty()) {
                val wrap = com.google.android.material.chip.ChipGroup(context).apply { chipSpacingVertical = dp(2) }
                bs.forEach { b -> wrap.addView(com.google.android.material.chip.Chip(context).apply {
                    val sp = g.prices[b.id]
                    text = "$${fmt(g.priceOf(b))} → ${b.name}" + (sp?.let { " (−$${fmt(Math.round((b.price - it.first) * 100) / 100.0)})" } ?: "")
                    textSize = 12.5f; isClickable = false; chipMinHeight = dp(30f); setTypeface(typeface, android.graphics.Typeface.BOLD)
                    chipCornerRadius = dp(10f)
                    chipBackgroundColor = android.content.res.ColorStateList.valueOf(alpha(if (sp != null) C.SUCCESS else C.PRIMARY, if (C.dark) 50 else 22)); setTextColor(if (sp != null) C.SUCCESS else C.PRIMARY)
                    chipStrokeWidth = 0f }) }
                t.addView(wrap)
            } else t.text("Bundle by amount", 12f, color = C.MUTED)
        }
        // status pill on the right (Active / N waiting / N failed)
        val first = c.getChildAt(c.childCount - 1) as LinearLayout
        val (pl, pc) = when {
            g.status == "blocked" -> "Blocked" to C.DANGER
            st[2] > 0 -> "${st[2]} failed" to C.DANGER
            st[1] > 0 -> "${st[1]} waiting" to C.WARNING
            g.status == "inactive" -> "Inactive" to C.MUTED
            seg == "new" -> "✨ New" to C.PRIMARY
            seg == "absent" -> "$away days" to C.WARNING
            else -> "Active" to C.SUCCESS
        }
        first.gravity = Gravity.TOP
        first.pill(pl, pc)
        // divider + stats line: 24 sent  1 waiting  0 failed        last: today 9:10
        c.addView(View(this).apply { setBackgroundColor(C.BORDER) }, LinearLayout.LayoutParams(MATCH, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(10) })
        if (seg == "new") {
            c.text("No purchase yet — the next payment from this number is sent automatically", 12.5f, color = C.MUTED)
            if (isNewCard) c.row().apply {
                setPadding(0, dp(8), 0, 0)
                fun mini(t: String, go: () -> Unit) = addView(TextView(context).apply {
                    text = t; textSize = 12.5f; setTextColor(C.PRIMARY); setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
                    setOnClickListener { go() }
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
                mini("✎ Add name") { editCustomer(g) }; mini("＋ Pay number") { editCustomer(g) }
            }
            continue
        }
        if (seg == "absent") {
            val sr2 = c.row()
            sr2.addView(TextView(this).apply {
                text = android.text.SpannableStringBuilder().apply {
                    val a0 = length; append("${lf.first}"); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), a0, length, 0); append(" bought · ")
                    val b0 = length; append("$" + fmt(Math.round(lf.second * 100) / 100.0)); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), b0, length, 0); append(" total")
                }; textSize = 13f; setTextColor(C.MUTED) }, LinearLayout.LayoutParams(0, WRAP, 1f))
            sr2.text("last: " + android.text.format.DateFormat.format("d MMM", lf.third), 12.5f, color = C.MUTED)
            c.row().apply {
                setPadding(0, dp(8), 0, 0)
                fun act(t: String, go: () -> Unit) = addView(TextView(context).apply {
                    text = t; textSize = 12.5f; setTextColor(C.PRIMARY); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = android.view.Gravity.CENTER
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
                    setOnClickListener { go() }
                }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(6) })
                act("📞 Call") { try { startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + g.dataPhone))) } catch (_: Exception) {} }
                act("💬 SMS") { try { startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + g.dataPhone))) } catch (_: Exception) {} }
                act("➤ Send") { manualSend(prePhone = g.dataPhone) }
            }
            continue
        }
        val sr = c.row()
        val ss = android.text.SpannableStringBuilder()
        listOf(st[0] to "sent", st[1] to "waiting", st[2] to "failed").forEach { (n, l) ->
            val s0 = ss.length; ss.append("$n"); ss.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), s0, ss.length, 0)
            ss.setSpan(android.text.style.ForegroundColorSpan(if (l == "failed" && n > 0) C.DANGER else C.TEXT), s0, ss.length, 0)
            ss.append(" $l     ")
        }
        sr.addView(TextView(this).apply { text = ss; textSize = 13f; setTextColor(C.MUTED) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        val la = lastAt[g.key] ?: 0L
        if (la > 0) sr.text("last: " + (if (android.text.format.DateUtils.isToday(la)) "today " + android.text.format.DateFormat.format("H:mm", la) else android.text.format.DateFormat.format("dd/MM H:mm", la)), 12.5f, color = C.MUTED)
    }

    col.text("", 60f)
}

private fun splitPhones(s: String): List<String> = SomaliPhone.parseList(s).orEmpty()

/**
 * New / edit customer in 3 steps: who (name + data number), pays from (chips), bundles —
 * one tab per telecom, tick several; the first selected bundle is the main one.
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
    val isAdmin = prefs.userRole == "admin"
    val prices = (g?.prices ?: emptyMap()).toMutableMap()
    val reminderOwner = RenewalReminder.owner(prefs)
    val oldReminder = if (g != null && reminderOwner != null) db.renewal(reminderOwner, g.key) else null
    var reminderDate = oldReminder?.expiry?.takeIf { it.isNotBlank() }?.let(java.time.LocalDate::parse)
    fun eff(b: Xirmo) = prices[b.id]?.first ?: b.price

    val f = FormSheet(this, if (g == null) "New customer" else "Edit customer", "", R.drawable.ic_people, C.PRIMARY2)
    @Suppress("UNUSED_PARAMETER") fun step(n: Int, t: String, hint: String = "") = f.body.row().apply {
        setPadding(dp(2), dp(14), 0, dp(2))
        text(L(t).uppercase(), 12f, bold = true, color = C.MUTED).letterSpacing = 0.06f
        if (hint.isNotBlank()) text("  " + L(hint), 11.5f, color = C.MUTED)
    }
    // name is automatic ("Customer N"); the shop can still type one
    val autoName = nextCustomerName(db, prefs)
    val name = f.field("Name", g?.name?.takeIf { it.isNotBlank() } ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, autoName, R.drawable.ic_people)
    val nameBox = generateSequence(name as android.view.View) { it.parent as? android.view.View }.firstOrNull { it.parent === f.body }
    nameBox?.let { f.body.removeView(it) }

    step(1, "Data number", "— bundles go here")
    val data = f.field("Data number", g?.dataPhone ?: "", InputType.TYPE_CLASS_PHONE, SomaliPhone.HINT, R.drawable.ic_send)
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
    step(2, "Pays from")
    val pays = (g?.payPhones?.filter { it != g.dataPhone } ?: emptyList()).map(SomaliPhone::normalize).toMutableList()
    val payGroup = com.google.android.material.chip.ChipGroup(this).apply { chipSpacingHorizontal = dp(6) }
    f.body.addView(payGroup)
    fun renderPays() {
        payGroup.removeAllViews()
        payGroup.addView(com.google.android.material.chip.Chip(this).apply { text = L("✓ Same number"); isClickable = false })
        pays.forEach { p -> payGroup.addView(com.google.android.material.chip.Chip(this).apply {
            text = "💵 $p" + (Operators.of(prefs, p)?.let { " · $it" } ?: ""); isCloseIconVisible = true
            setOnCloseIconClickListener { pays.remove(p); renderPays() } }) }
        payGroup.addView(com.google.android.material.chip.Chip(this).apply {
            text = L("＋ other number"); setTextColor(C.PRIMARY)
            setOnClickListener {
                val inp = android.widget.EditText(this@editCustomer).apply { inputType = InputType.TYPE_CLASS_PHONE; hint = L(SomaliPhone.HINT) }
                val box = LinearLayout(this@editCustomer).apply { setPadding(dp(22), dp(6), dp(22), 0); addView(inp, LinearLayout.LayoutParams(MATCH, WRAP)) }
                MaterialAlertDialogBuilder(this@editCustomer).setTitle(L("Number they pay from")).setView(box)
                    .setPositiveButton(L("Add")) { _, _ ->
                        val numbers = splitPhones(inp.text.toString())
                        if (numbers.isEmpty()) android.widget.Toast.makeText(this@editCustomer, L(SomaliPhone.ERROR), android.widget.Toast.LENGTH_LONG).show()
                        else { numbers.forEach { if (it !in pays) pays.add(it) }; renderPays() }
                    }
                    .setNegativeButton(L("Cancel"), null).show()
                inp.requestFocus()
            }
        })
    }
    renderPays()

    // 3 — bundles per telecom, several (one per price)
    step(3, "Customer bundles")
    val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val sum = f.info("", C.SUCCESS)
    val orderBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    f.body.removeView(sum)
    if (ops.size > 1) f.body.addView(tabs, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
    f.body.addView(listBox); f.body.addView(sum); f.body.addView(orderBox)
    fun rounded(fill: Int, stroke: Int, w: Int = 1) = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(13f); setColor(fill); setStroke(dp(w), stroke) }
    lateinit var render: () -> Unit
    lateinit var specialPrice: (Xirmo) -> Unit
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
        val taken = sel.mapNotNull { id -> bundles.firstOrNull { it.id == id } }.associateBy { "%.2f".format(eff(it)) }
        BundleSort.sort(bundles.filter { it.operator.ifBlank { "Other" } == tab }).forEach { b ->
            val on = b.id in sel
            val other = taken["%.2f".format(eff(b))]?.takeIf { it.id != b.id }
            val bundleColor = if (b.operator.isBlank() || b.operator == "Other") C.MUTED else OpLogo.color(prefs, b.operator)
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(12), dp(9))
                background = rounded(
                    if (on) alpha(bundleColor, if (C.dark) 58 else 34) else alpha(bundleColor, if (C.dark) 30 else 18),
                    if (on) bundleColor else alpha(bundleColor, if (C.dark) 120 else 75),
                    if (on) 2 else 1
                )
                alpha = if (other != null) 0.45f else 1f
            }
            r.addView(android.widget.TextView(this).apply {
                text = if (on) "✓" else ""; gravity = Gravity.CENTER; setTextColor(C.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(7f)
                    if (on) setColor(bundleColor) else { setColor(0); setStroke(dp(2), bundleColor) } }
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            r.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(b.name, 14.5f, bold = true).setPadding(0, 0, 0, 0)
            t.text(if (other != null) "$${fmt(eff(b))} already used by ${other.name}" else f.bMeta(b).ifBlank { b.operator }, 12f, color = C.MUTED).setPadding(0, 0, 0, 0)
            val sp = if (on) prices[b.id] else null
            r.text(if (sp != null) "$" + fmt(sp.first) else "$" + fmt(b.price), 14.5f, bold = true, color = C.TEXT).apply {
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = rounded(alpha(bundleColor, if (C.dark) 78 else 38), alpha(bundleColor, if (C.dark) 150 else 110))
            }
            if (other == null || on) r.setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                if (on) { sel.remove(b.id); prices.remove(b.id) } else sel.add(b.id); render() }
            val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = r.background }
            r.background = null
            outer.addView(r)
            // special price (typed by hand, admin only)
            if (on && (sp != null || isAdmin)) {
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(42), 0, dp(12), dp(9)) }
                outer.addView(line)
                if (sp != null) {
                    val d = b.price - sp.first
                    line.text("Their price $${fmt(sp.first)}  •  −$${fmt(Math.round(d * 100) / 100.0)} (${Math.round(d / b.price * 100)}%)" +
                        (if (sp.second.isNotBlank()) "  •  ${sp.second}" else "") + "  (normal $${fmt(b.price)})", 12.5f, bold = true, color = C.SUCCESS)
                        .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    if (isAdmin) line.text("Edit", 12.5f, bold = true, color = C.PRIMARY).setOnClickListener { specialPrice(b) }
                } else line.text("＋ Special price for ${name.text.toString().trim().ifBlank { L("this customer") }}", 13f, bold = true, color = C.PRIMARY)
                    .setOnClickListener { specialPrice(b) }
            }
            listBox.addView(outer, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        }
        if (listBox.childCount == 0) listBox.text("No bundles for this company", 13f, color = C.MUTED)
        sum.text = L(if (sel.isEmpty()) "No bundle selected — payments go to the Waiting list."
            else "Bundle priority: the first available bundle is sent. Use the arrows to change the order.")
        orderBox.removeAllViews()
        sel.forEachIndexed { index, id ->
            val b = bundles.firstOrNull { it.id == id }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            orderBox.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            row.text("${index + 1}. ${b?.name ?: "Bundle #$id (unavailable)"}" +
                if (b != null && !b.active) " (off)" else "", 13.5f)
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            fun move(label: String, target: Int) {
                row.addView(android.widget.TextView(this).apply {
                    text = label; textSize = 19f; gravity = Gravity.CENTER
                    contentDescription = L(if (target < index) "Move bundle up" else "Move bundle down")
                    setTextColor(if (target in sel.indices) C.PRIMARY else C.MUTED)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    isEnabled = target in sel.indices
                    setOnClickListener {
                        java.util.Collections.swap(sel, index, target)
                        render()
                    }
                })
            }
            move("↑", index - 1); move("↓", index + 1)
        }
    }
    /** Admin types the price this customer pays for this bundle + a reason. */
    specialPrice = { b ->
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(6), dp(22), 0) }
        val inp = android.widget.EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; hint = L("Their price, e.g. ${fmt(b.price * 0.9)}")
            setText(prices[b.id]?.first?.let { fmt(it) } ?: "") }
        box.addView(inp, LinearLayout.LayoutParams(MATCH, WRAP))
        box.text("Normal price: $${fmt(b.price)}", 12.5f, color = C.MUTED)
        val reasons = listOf("Family", "Reseller", "Staff", "Promo")
        val cg = com.google.android.material.chip.ChipGroup(this).apply { isSingleSelection = true }
        reasons.forEach { r -> cg.addView(com.google.android.material.chip.Chip(this).apply {
            id = android.view.View.generateViewId(); text = r; isCheckable = true; isChecked = prices[b.id]?.second == r }) }
        box.addView(cg)
        val d = MaterialAlertDialogBuilder(this).setTitle(L("Special price • ${b.name}")).setView(box)
            .setPositiveButton(L("Save"), null).setNegativeButton(L("Cancel"), null)
            .apply { if (prices.containsKey(b.id)) setNeutralButton(L("Remove")) { _, _ -> prices.remove(b.id); render() } }.show()
        d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val p = inp.text.toString().replace(",", ".").toDoubleOrNull()
            val clash = p?.let { pv -> sel.mapNotNull { id -> bundles.firstOrNull { it.id == id } }
                .firstOrNull { it.id != b.id && kotlin.math.abs(eff(it) - pv) < 0.001 } }
            when {
                p == null || p <= 0 -> inp.error = L("Enter a price, e.g. ${fmt(b.price * 0.9)}")
                p >= b.price - 0.0001 -> inp.error = L("Must be lower than $${fmt(b.price)}")
                clash != null -> inp.error = L("$${fmt(p)} is already used by ${clash.name}")
                else -> {
                    val r = cg.findViewById<com.google.android.material.chip.Chip>(cg.checkedChipId)?.text?.toString() ?: ""
                    prices[b.id] = (Math.round(p * 100) / 100.0) to r; render(); d.dismiss()
                }
            }
        }
        inp.requestFocus()
    }
    render()
    step(4, "Renewal reminder")
    val reminderDateView = f.body.text("", 14f, bold = true, color = C.PRIMARY)
    fun showReminderDate() {
        reminderDateView.text = L(reminderDate?.let { "Expiry: $it  ✎" } ?: "Choose expiry date")
    }
    reminderDateView.setPadding(dp(6), dp(10), dp(6), dp(10))
    reminderDateView.setOnClickListener {
        val date = reminderDate ?: java.time.LocalDate.now(java.time.ZoneId.of(XirmoApp.ZONE))
        android.app.DatePickerDialog(this, { _, y, m, d ->
            reminderDate = java.time.LocalDate.of(y, m + 1, d)
            showReminderDate()
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }
    showReminderDate()
    val reminderSwitch = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
        text = L("Customer agreed to an automatic SMS reminder")
        isChecked = oldReminder?.enabled == true
        setTextColor(C.TEXT)
    }
    f.body.addView(reminderSwitch)
    f.info("One SMS to the first payment number, around 5 PM Mogadishu time one day before expiry. The phone's default SMS SIM is charged; delivery is not guaranteed.", C.INFO)
    if (oldReminder != null && reminderOwner != null) db.renewalStatus(reminderOwner, oldReminder.key, oldReminder.expiry)?.let { state ->
        f.info("Previous reminder: $state" + when (state) {
            "SENDING" -> " (unconfirmed; it will not be sent again automatically)"
            "FAILED" -> " (check the SMS SIM and contact the customer manually; no automatic retry)"
            "SENT" -> " (accepted by the phone; delivery is not guaranteed)"
            else -> ""
        }, C.MUTED)
    }
    // the data number's operator picks the bundle tab by itself
    data.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(e: android.text.Editable?) {
            val op = Operators.of(prefs, SmsParser.normalizePhone(prefs, data.text.toString())) ?: return
            val t2 = ops.firstOrNull { it.equals(op, true) } ?: return
            if (t2 != tab) { tab = t2; render() }
        }
        override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
    })

    // name row: "Name: Customer 32   ✎ Change" → opens the name field
    val nmRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(12f); setColor(alpha(C.MUTED, 18)) }
    }
    f.body.addView(nmRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
    val nmText = android.widget.TextView(this).apply { textSize = 14f; setTextColor(C.TEXT) }
    nmRow.addView(nmText, LinearLayout.LayoutParams(0, WRAP, 1f))
    nmRow.addView(android.widget.TextView(this).apply { text = L("✎ Change"); textSize = 14f; setTextColor(C.PRIMARY); setTypeface(typeface, android.graphics.Typeface.BOLD) })
    fun drawNm() { nmText.text = android.text.SpannableStringBuilder(L("Name: ")).apply {
        val a0 = length; append(name.text.toString().trim().ifBlank { g?.name?.ifBlank { null } ?: autoName }); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), a0, length, 0) } }
    drawNm()
    nmRow.setOnClickListener {
        nmRow.visibility = android.view.View.GONE
        nameBox?.let { nb -> f.body.addView(nb, f.body.indexOfChild(nmRow) + 1) }
        name.requestFocus()
    }

    // more — status (collapsed)
    val stKeys = listOf("active", "inactive", "blocked")
    val stNames = listOf("✅ Active", "⏸ Inactive", "⛔ Blocked")
    val more = f.body.text("More options: status (${stNames[stKeys.indexOf(status).coerceAtLeast(0)]}) ›", 13.5f, bold = true, color = C.PRIMARY)
    more.setPadding(dp(2), dp(14), 0, dp(4))
    more.setOnClickListener {
        MaterialAlertDialogBuilder(this).setTitle(L("Customer status"))
            .setSingleChoiceItems(stNames.map { L(it) }.toTypedArray(), stKeys.indexOf(status).coerceAtLeast(0)) { d, w ->
                status = stKeys[w]; more.text = L("More options: status (${stNames[w]}) ›"); d.dismiss() }.show()
    }

    fun showCustomerError(message: String): Boolean {
        f.error(message)
        android.widget.Toast.makeText(this, L(message), android.widget.Toast.LENGTH_LONG).show()
        return false
    }

    f.actions("Save customer", R.drawable.ic_check, onPrimary = {
        val dp0 = SomaliPhone.normalize(data.text.toString().trim())
        val payers = (pays.map(SomaliPhone::normalize) + dp0).distinct()
        val clash = payers.mapNotNull { p -> db.customerFor(p)?.takeIf { it.key != g?.key }?.let { p to it } }.firstOrNull()
        when {
            !SomaliPhone.isValid(dp0) -> showCustomerError("📞 ${SomaliPhone.ERROR}")
            payers.any { !SomaliPhone.isValid(it) } -> showCustomerError("📞 Every payee number must use the 9-digit Somalia format.")
            reminderSwitch.isChecked && reminderDate == null -> showCustomerError("Choose an expiry date for the reminder.")
            reminderSwitch.isChecked && reminderDate?.isAfter(java.time.LocalDate.now(java.time.ZoneId.of(XirmoApp.ZONE))) != true ->
                showCustomerError("The expiry date must be in the future.")
            reminderSwitch.isChecked && (reminderOwner == null || reminderOwner != RenewalReminder.owner(prefs)) ->
                showCustomerError("Sign in and sync the current company before enabling reminders.")
            reminderSwitch.isChecked && prefs.receiptContact.isBlank() ->
                showCustomerError("Set the company's receipt contact in Settings before enabling reminders.")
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
                val nm = name.text.toString().trim().ifBlank { g?.name?.ifBlank { null } ?: autoName }
                Regex("^Customer (\\d+)$").find(nm)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it > prefs.custNo) prefs.custNo = it }
                val keep = prices.filterKeys { it in ids }
                val reminder = reminderOwner?.let {
                    Db.Renewal(id, payers.first(), reminderDate?.toString().orEmpty(), reminderSwitch.isChecked)
                }
                db.saveCustomerGroup(g?.key, payers.map { Customer(it, dp0, nm, ids.firstOrNull(), id, status, ids, keep) },
                    reminderOwner, reminder)
                if (reminderSwitch.isChecked) {
                    RenewalReminder.schedule(this)
                    if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.SEND_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.SEND_SMS), 77)
                }
                queueCustomerOp(prefs, JSONObject().put("op", "save").put("id", id).put("name", nm).put("dataPhone", dp0).put("status", status)
                    .put("bundleId", ids.firstOrNull() ?: "").put("bundleIds", JSONArray(ids)).put("payPhones", JSONArray(payers))
                    .apply { if (isAdmin) put("prices", pricesToJson(keep)) }
                    .apply { if (g != null && g.custId.isBlank()) put("oldPayPhones", JSONArray(g.payPhones)) })
                Audit.log(prefs, "macmiil", "${payers.joinToString(",")} → $dp0" + (if (ids.isNotEmpty()) " (bundles ${ids.joinToString(",")})" else ""))
                val moved = try { Incoming.recheckUnregistered(this) } catch (e: Exception) { 0 }
                if (g == null) { justAdded = id; justAddedAt = System.currentTimeMillis(); custSeg = "all"; custQuery = "" }
                refresh()
                val root = findViewById<android.view.View>(android.R.id.content)
                com.google.android.material.snackbar.Snackbar.make(root, L("✓ Saved $nm") + if (moved > 0) L(" — $moved waiting payment(s) sent") else "", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                    .apply { if (g == null) setAction(L("Add name")) { db.customerGroups().firstOrNull { it.custId == id }?.let { editCustomer(it) } } }
                    .setAnchorView(findViewById(R.id.navWrap)).show()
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
