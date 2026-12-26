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

/** Next automatic name: "Customer N" (numbers never repeat on this phone; the server fixes clashes). */
fun nextCustomerName(db: Db, prefs: Prefs): String {
    val mx = db.customerGroups().mapNotNull { Regex("^Customer (\\d+)$").find(it.name.trim())?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
    return "Customer ${maxOf(mx, prefs.custNo) + 1}"
}

fun MainActivity.buildCustomers(col: LinearLayout) {
    val q = col.input("Search name or number…", custQuery, InputType.TYPE_CLASS_TEXT)
    val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    var searchTask: Runnable? = null
    val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(results)
    val render = { renderCustomerResults(results) }
    q.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) {
            searchTask?.let(searchHandler::removeCallbacks)
            val query = s?.toString()?.trim().orEmpty()
            if (custQuery == query) return
            custQuery = query
            searchTask = Runnable {
                if (q.isAttachedToWindow && custQuery == query) render()
            }.also { searchHandler.postDelayed(it, 180) }
        }
    })

    render()
    refreshCustomersInPlace = {
        if (q.isAttachedToWindow && q.hasFocus()) {
            render()
            true
        } else false
    }
}

private fun MainActivity.renderCustomerResults(col: LinearLayout) {
    col.removeAllViews()
    val db = Db.get(this)
    val all = db.customerGroups()
    val names = db.bundles().associate { it.id to it }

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
        setOnClickListener { custSeg = k; renderCustomerResults(col) } }) }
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
            Packages.of(Prefs(context), g.custId)?.let { t.pill("📦 " + it.name.ifBlank { it.id }, C.PRIMARY) }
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

internal fun cleanPhone(prefs: Prefs, raw: String): String {
    val digits = buildString {
        raw.forEach { ch ->
            val digit = Character.digit(ch, 10)
            if (digit >= 0) append(('0'.code + digit).toChar())
        }
    }
    return SmsParser.normalizePhone(prefs, digits)
}

internal fun splitPhones(prefs: Prefs, s: String): List<String> =
    s.split(',', ';', '\n', '/').map { cleanPhone(prefs, it) }
        .filter { it.length >= 7 }.distinct()

internal fun android.widget.EditText.cleanCustomerPhoneOnPaste(prefs: Prefs, multiple: Boolean = false) {
    keyListener = android.text.method.TextKeyListener.getInstance()
    setRawInputType(InputType.TYPE_CLASS_PHONE)
    var changedByPaste = false
    var cleaning = false
    addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (!cleaning && count > 1) changedByPaste = true
        }
        override fun afterTextChanged(s: android.text.Editable?) {
            if (!changedByPaste || cleaning || s == null) return
            changedByPaste = false
            val raw = s.toString()
            val cleaned = if (multiple) raw.split(',', ';', '\n', '/')
                .joinToString(", ") { cleanPhone(prefs, it) } else cleanPhone(prefs, raw)
            if (raw != cleaned) {
                cleaning = true
                s.replace(0, s.length, cleaned)
                cleaning = false
            }
        }
    })
}

internal fun customerOperatorWarning(bundleOperators: List<String>, numberOperator: String?): String? {
    val operators = bundleOperators.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    val only = operators.singleOrNull() ?: return null
    val number = numberOperator ?: return null
    if (number.equals(only, ignoreCase = true)) return null
    return "This is a $number number, but only $only bundles are available. Check the number before saving."
}

private const val HELD_NOTE = "Customer saved. Not sent yet — tap this payment to send it."

/** Waiting payments (last 6 h, no USSD tried) from [payers] that the customer re-check would release once the customer is saved. */
private fun releasableBySaving(db: Db, payers: List<String>): List<Txn> {
    val since = System.currentTimeMillis() - 6 * 3600_000L
    return db.txns(Status.WAITING, 2000).filter { t ->
        t.created >= since && t.payer.ifBlank { t.phone } in payers &&
            !t.note.hasAny("USSD steps", "Tallaabooyinka USSD", "— earlier —", "— hore —") &&
            t.note.hasAny("👤", "is unknown — add it in Customers", "bundles have this price", "No bundle costs")
    }
}

/** With this note the re-check (every portal sync) leaves the payment in Waiting: only a person can send it. */
private fun keepInWaiting(db: Db, rows: List<Txn>, dataPhone: String) =
    rows.forEach { db.update(it.id, Status.WAITING, HELD_NOTE, phone = dataPhone) }

/** After saving a customer: their held payments, each sent only by its own "Send now" tap. */
internal fun MainActivity.heldPaymentsSheet(name: String, ids: List<Long>): FormSheet {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val f = FormSheet(this, "Payments not sent yet", name, R.drawable.ic_hourglass, C.WARNING)
    f.info("The customer is saved. Nothing has been sent. Tap Send now for each payment you want to send.", C.MUTED)
    ids.mapNotNull { db.txn(it) }.forEach { t ->
        val payer = t.payer.ifBlank { t.phone }
        /** The bundle to send, or why this payment can't be sent from here. */
        fun check(): Pair<Xirmo?, String> {
            val d = Incoming.decide(this, prefs, db, payer, t.amount)
            val ok = d.bundle != null && (d.status != Status.WAITING || d.note.startsWith("Automatic is OFF"))
            return if (ok) d.bundle to d.dataPhone else null to plainReason(d.note, t.amount)
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        f.body.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        val time = android.text.format.DateFormat.format("HH:mm", t.created)
        box.text("$" + "%.2f".format(java.util.Locale.US, t.amount) + " from $payer · $time", 14.5f, bold = true)
        val (bundle, info) = check()
        if (bundle == null) { box.text("Stays in Waiting: $info", 13f, color = C.WARNING); return@forEach }
        lateinit var b: com.google.android.material.button.MaterialButton
        b = box.button("Send now — ${bundle.name} → ${info.take(3)}•••${info.takeLast(3)}", R.drawable.ic_send) {
            val (now, number) = check()
            val problem = when {
                // a sync re-checks Waiting on its own thread: never change the same payment at the same moment
                SyncManager.isSyncing -> "Syncing with the portal — try again in a few seconds."
                db.txn(t.id)?.let { it.status == Status.WAITING && it.note == HELD_NOTE } != true || now?.id != bundle.id || number != info ->
                    "This payment has changed. Close this and check Waiting."
                db.recentSendTo(info, bundle.id, t.id) != null -> "${bundle.name} was sent to this number less than a minute ago. Check with the customer before sending again."
                else -> null
            }
            f.error(problem)
            if (problem == null) {
                db.update(t.id, Status.sendStatus(prefs), "Approved by dealer", bundle.id, info)
                Notif.cancelPayment(this, t.id)
                Audit.log(prefs, "dir", "$payer $${fmt(t.amount)} → $info (${bundle.name})")
                b.isEnabled = false; b.text = L("✓ Sending")
                SyncManager.syncSoon(this); QueueManager.kick(this); refresh()
            }
        }
    }
    f.body.button("Close — keep the rest in Waiting", null, outlined = true) { f.dlg.dismiss() }
    f.show()
    return f
}

/** Waiting: "REG request" cards. Anyone can text REG, so nothing is saved until Confirm; Confirm itself never sends. */
internal fun MainActivity.regRequestCards(col: LinearLayout) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    prefs.regRequestList().filter { db.customerFor(it.first) == null }.forEach { (payer, data) ->
        val c = col.card(bg = alpha(C.PRIMARY, if (C.dark) 40 else 18))
        c.text("REG request: $payer → $data", 15f, bold = true)
        c.text("An SMS from $data asks to get the bundles paid from $payer. Check with the customer before you confirm.", 13f, color = C.MUTED)
        c.button("Confirm", R.drawable.ic_check) { confirmReg(payer, data) }
        c.button("Reject", null, outlined = true) {
            prefs.removeRegRequest(payer, data)
            Audit.log(prefs, "REG rejected", "$payer → $data"); refresh()
        }
    }
}

internal fun MainActivity.confirmReg(payer: String, data: String): FormSheet {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val f = FormSheet(this, "Confirm REG request", "$payer → $data", R.drawable.ic_people, C.PRIMARY2)
    f.info("Pays from $payer. Bundles go to $data. Saving sends nothing.", C.MUTED)
    val name = f.field("Name", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, "Empty → automatic name", R.drawable.ic_people)
    var byPackage = false
    var pkg: BundlePackage? = null
    packageChooser(f.body, null) { by, chosen -> byPackage = by; pkg = chosen }
    f.actions("Confirm — save customer", R.drawable.ic_check, onPrimary = {
        val owner = db.customerFor(data)
        val problem = when {
            (payer to data) !in prefs.regRequestList() || db.customerFor(payer) != null -> "This request has changed. Close this and check Waiting again."
            // a sync re-checks Waiting on its own thread: never change the same payment at the same moment
            SyncManager.isSyncing -> "Syncing with the portal — try again in a few seconds."
            owner != null -> "$data already belongs to ${owner.name.ifBlank { "another customer" }}. Open them in Customers and add $payer under \"Pays from\"."
            byPackage && pkg == null -> "📦 Choose a package"
            else -> null
        }
        f.error(problem)
        if (problem == null) {
            val typed = name.text.toString().trim().ifBlank { null }
            registerCustomer(payer, data, null, tellHeld = false, name = typed, pkg = pkg.takeIf { byPackage })
            prefs.removeRegRequest(payer)
            val since = System.currentTimeMillis() - 86_400_000L
            val held = db.txns(Status.WAITING, 2000).filter { it.created >= since && it.note == HELD_NOTE && it.payer.ifBlank { it.phone } in listOf(payer, data) }
            SyncManager.syncSoon(this); refresh()
            if (held.isNotEmpty()) heldPaymentsSheet(typed ?: data, held.map { it.id })
        }
        problem == null
    })
    f.show()
    return f
}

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
    val isAdmin = prefs.userRole == "admin"
    val prices = (g?.prices ?: emptyMap()).toMutableMap()
    fun eff(b: Xirmo) = prices[b.id]?.first ?: b.price

    val f = FormSheet(this, if (g == null) "New customer" else "Edit customer", "", R.drawable.ic_people, C.PRIMARY2)
    @Suppress("UNUSED_PARAMETER") fun step(n: Int, t: String, hint: String = "") = f.body.row().apply {
        setPadding(dp(2), dp(14), 0, dp(2))
        text(L(t).uppercase(), 12f, bold = true, color = C.MUTED).letterSpacing = 0.06f
        if (hint.isNotBlank()) text("  " + L(hint), 11.5f, color = C.MUTED)
    }
    // name is optional: left empty, the portal gives "Customer N" (older portals: this phone does)
    val autoName = if (Packages.supported(prefs)) "" else nextCustomerName(db, prefs)
    val name = f.field("Name", g?.name?.takeIf { it.isNotBlank() } ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
        g?.name?.ifBlank { null } ?: L("Empty → automatic name"), R.drawable.ic_people)
    val nameBox = generateSequence(name as android.view.View) { it.parent as? android.view.View }.firstOrNull { it.parent === f.body }
    nameBox?.let { f.body.removeView(it) }

    step(1, "Data number", "— bundles go here")
    val data = f.field("Data number", g?.dataPhone ?: "", InputType.TYPE_CLASS_PHONE, "71xxxxxxx", R.drawable.ic_send)
    data.cleanCustomerPhoneOnPaste(prefs)
    val opTag = f.info("", C.MUTED).apply { visibility = android.view.View.GONE; textSize = 12.5f }
    val opWarning = f.info("", C.WARNING).apply { visibility = android.view.View.GONE; textSize = 12.5f }
    val activeOperators = bundles.filter { it.active }.map { it.operator }
    fun showOp() {
        val op = Operators.of(prefs, cleanPhone(prefs, data.text.toString()))
        opTag.visibility = if (op != null) android.view.View.VISIBLE else android.view.View.GONE
        if (op != null) { opTag.text = L("📶 $op number"); opTag.setTextColor(OpLogo.color(prefs, op)) }
        val warning = customerOperatorWarning(activeOperators, Operators.of(prefs, cleanPhone(prefs, data.text.toString())))
        opWarning.visibility = if (warning == null) android.view.View.GONE else android.view.View.VISIBLE
        if (warning != null) opWarning.text = L(warning)
    }
    data.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(e: android.text.Editable?) { showOp() }
        override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
    })
    showOp()

    // 2 — pays from (chips; the data number is always included)
    step(2, "Pays from")
    val pays = (g?.payPhones?.filter { it != g.dataPhone } ?: emptyList()).toMutableList()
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
                val inp = android.widget.EditText(this@editCustomer).apply {
                    inputType = InputType.TYPE_CLASS_PHONE; wrapPhoneNumber(); hint = L("615xxxxxx (EVC, eDahab…)")
                    cleanCustomerPhoneOnPaste(prefs, multiple = true)
                }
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
    step(3, "Bundle for each amount")
    val oldPkg = g?.let { Packages.of(prefs, it.custId, it.bundleIds) }
    var byPackage = false
    var pkg: BundlePackage? = null
    val pkgBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    f.body.addView(pkgBox)
    val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val sum = f.info("", C.SUCCESS)
    f.body.removeView(sum)
    if (ops.size > 1) f.body.addView(tabs, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
    f.body.addView(listBox); f.body.addView(sum)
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
            t.text(if (other != null) "$${fmt(eff(b))} already used by ${other.name}" else f.bMeta(b).ifBlank { b.operator }, 12f, color = C.MUTED).setPadding(0, 0, 0, 0)
            val sp = if (on) prices[b.id] else null
            r.text(if (sp != null) "$" + fmt(sp.first) else "$" + fmt(b.price), 14.5f, bold = true, color = if (sp != null) C.SUCCESS else C.PRIMARY)
            if (other == null) r.setOnClickListener {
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
        val nm = name.text.toString().trim().ifBlank { L("the customer") }
        val picked = sel.mapNotNull { id -> bundles.firstOrNull { it.id == id } }.sortedBy { eff(it) }
        sum.text = if (picked.isEmpty()) L("No bundle ticked — the amount they send decides the bundle.")
            else picked.joinToString("\n") { b -> "When $nm sends $${fmt(eff(b))} → ${b.name}" +
                (prices[b.id]?.let { " (−$${fmt(Math.round((b.price - it.first) * 100) / 100.0)}" + (if (it.second.isNotBlank()) " • ${it.second}" else "") + ")" } ?: "") } +
                "\n" + L("Any other amount → the bundle with that price")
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
    packageChooser(pkgBox, oldPkg) { by, chosen ->
        byPackage = by; pkg = chosen
        listOf(tabs, listBox, sum).forEach { it.visibility = if (by) View.GONE else View.VISIBLE }
    }
    // the data number's operator picks the bundle tab by itself
    data.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(e: android.text.Editable?) {
            val op = Operators.of(prefs, cleanPhone(prefs, data.text.toString())) ?: return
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
        val a0 = length; append(name.text.toString().trim().ifBlank { g?.name?.ifBlank { null } ?: autoName.ifBlank { L("automatic") } }); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), a0, length, 0) } }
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

    f.actions("Save customer", R.drawable.ic_check, onPrimary = {
        val dp0 = cleanPhone(prefs, data.text.toString())
        val payers = (pays + dp0).filter { it.length >= 7 }.distinct()
        val held = releasableBySaving(db, payers)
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
            byPackage && pkg == null -> { f.error("📦 Choose a package"); false }
            // a sync could release them while we save
            held.isNotEmpty() && SyncManager.isSyncing -> { f.error("Syncing with the portal — try again in a few seconds."); false }
            else -> {
                keepInWaiting(db, held, dp0)   // before the customer exists: saving alone never sends
                val onPkg = pkg.takeIf { byPackage }
                val ids = onPkg?.bundleIds ?: sel.toList()
                val id = g?.custId?.ifBlank { null } ?: UUID.randomUUID().toString().take(8)
                val nm = name.text.toString().trim().ifBlank { g?.name?.ifBlank { null } ?: autoName }
                Regex("^Customer (\\d+)$").find(nm)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it > prefs.custNo) prefs.custNo = it }
                val keep = prices.filterKeys { it in ids }
                Packages.set(prefs, id, onPkg)
                db.saveCustomerGroup(g?.key, payers.map { Customer(it, dp0, nm, ids.firstOrNull(), id, status, ids, keep) })
                queueCustomerOp(prefs, JSONObject().put("op", "save").put("id", id).put("name", nm).put("dataPhone", dp0).put("status", status)
                    .put("bundleId", ids.firstOrNull() ?: "").put("bundleIds", JSONArray(ids)).put("payPhones", JSONArray(payers))
                    .apply { if (onPkg != null) put("packageId", onPkg.id) else if (oldPkg != null) put("packageId", "") }   // "" = back to one by one
                    .apply { if (isAdmin) put("prices", pricesToJson(keep)) }
                    .apply { if (g != null && g.custId.isBlank()) put("oldPayPhones", JSONArray(g.payPhones)) })
                Audit.log(prefs, "macmiil", "${payers.joinToString(",")} → $dp0" + (if (ids.isNotEmpty()) " (bundles ${ids.joinToString(",")})" else ""))
                val late = releasableBySaving(db, payers)   // a payment that arrived while saving
                keepInWaiting(db, late, dp0)
                val waiting = (held + late).map { it.id }.distinct()
                if (g == null) { justAdded = id; justAddedAt = System.currentTimeMillis(); custSeg = "all"; custQuery = "" }
                refresh()
                val root = findViewById<android.view.View>(android.R.id.content)
                com.google.android.material.snackbar.Snackbar.make(root, L("✓ Saved ${nm.ifBlank { "customer" }}") + if (waiting.isNotEmpty()) L(" — nothing sent, ${waiting.size} payment(s) in Waiting") else "", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                    .apply { if (g == null) setAction(L("Add name")) { db.customerGroups().firstOrNull { it.custId == id }?.let { editCustomer(it) } } }
                    .setAnchorView(findViewById(R.id.navWrap)).show()
                if (waiting.isNotEmpty()) heldPaymentsSheet(nm.ifBlank { dp0 }, waiting)
                true
            }
        }
    }, danger = g?.let { gg -> "Delete" to {
        MaterialAlertDialogBuilder(this)
            .setMessage(L("Delete ${gg.name.ifBlank { gg.dataPhone }}?"))
            .setPositiveButton(L("Delete")) { _, _ ->
                db.deleteCustomerGroup(gg.key)
                Packages.set(prefs, gg.custId, null)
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
