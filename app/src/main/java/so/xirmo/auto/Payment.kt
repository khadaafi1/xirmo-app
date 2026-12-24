package so.xirmo.auto

import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Waiting payment → full page like the approved design:
 * amount card · "Why it's waiting" · SEND TO number · bundle radio cards · Register toggle ·
 * Register & send / Reject / Refund.
 */
fun MainActivity.decide(t: Txn) {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val all = db.bundles(true)
    val payer = t.payer.ifBlank { t.phone }
    val retry = t.attempts > 0 || t.note.hasAny("Fashil", "Failed") || t.note.hasAny("lama hubin", "unconfirmed") || t.note.hasAny("Jawaabta:", "Reply:")
    val cust = db.customerFor(SmsParser.normalizePhone(prefs, payer))
    var sendTo = cust?.dataPhone ?: t.phone.ifBlank { payer }
    fun spaced(p: String) = if (p.length == 9 && p.all { it.isDigit() }) p.chunked(3).joinToString(" ") else p
    fun priceFor(b: Xirmo) = cust?.priceOf(b) ?: b.price
    val near = { b: Xirmo -> kotlin.math.abs(priceFor(b) - t.amount) < 0.001 }
    val match = all.filter(near)
    var sel: Xirmo? = all.firstOrNull { it.id == t.bundleId }
        ?: cust?.allBundles?.mapNotNull { id -> all.firstOrNull { it.id == id } }?.firstOrNull(near)
        ?: match.singleOrNull()
    var showAll = match.isEmpty() || sel?.let { !near(it) } == true

    val d = Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
    d.setContentView(root)
    root.navPad()
    d.window?.apply {
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        statusBarColor = C.BG
        if (!C.dark) decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        solidNav()
    }

    // top bar: ← Payment            ⋯
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(10), dp(8), dp(6)) }
    root.addView(top)
    top.addView(TextView(this).apply { text = "←"; textSize = 24f; setTextColor(C.TEXT); setPadding(dp(10), 0, dp(10), dp(4)); setOnClickListener { d.dismiss() } })
    top.addView(TextView(this).apply { text = L("Payment"); textSize = 21f; setTextColor(C.TEXT); setTypeface(typeface, android.graphics.Typeface.BOLD) },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    top.addView(TextView(this).apply { text = "⋯"; textSize = 24f; setTextColor(C.MUTED); setPadding(dp(14), 0, dp(10), dp(4))
        setOnClickListener { d.dismiss(); moreActions(t, payer) } })

    val scroll = ScrollView(this)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(20)) }
    scroll.addView(col)

    fun box(bg: Int, stroke: Int = 0, r: Float = 20f) = GradientDrawable().apply { cornerRadius = dp(r); setColor(bg); if (stroke != 0) setStroke(dp(1), stroke) }

    // amount card
    val amt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(16), dp(18), dp(16), dp(18)); background = box(C.CARD, C.BORDER) }
    col.addView(amt)
    val src = Operators.of(prefs, payer)?.let { "$it · " } ?: ""
    amt.text(src + (if (android.text.format.DateUtils.isToday(t.created)) "today " + DateFormat.format("H:mm", t.created) else DateFormat.format("dd/MM H:mm", t.created)), 13.5f, color = C.MUTED).gravity = Gravity.CENTER
    amt.text("$" + "%.2f".format(t.amount), 38f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(2)) }
    val wallet = Operators.walletLabel(prefs, t.sms, payer)
    amt.text("💳 from ${spaced(payer)}" + (if (wallet.isNotBlank()) " · $wallet" else "") + " · " + (cust?.let { it.name.ifBlank { "registered" } } ?: "not registered yet"), 13.5f, color = C.MUTED).gravity = Gravity.CENTER

    // why it's waiting
    val failed = failedSend(t)
    val tone = if (failed) 0xFFDC2626.toInt() else 0xFFF59E0B.toInt()
    val why = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
        background = box(alpha(tone, 22), alpha(tone, 110)) }
    col.addView(why, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    val brown = if (failed) (if (C.dark) 0xFFF87171.toInt() else 0xFFB91C1C.toInt()) else if (C.dark) 0xFFFBBF24.toInt() else 0xFF92400E.toInt()
    why.text(if (failed) "✕ Send failed or was not confirmed" else "Why it's waiting", 15f, bold = true, color = brown)
    if (failed) telecomReply(t.note).takeIf { it.isNotBlank() }?.let { why.text("“$it”", 16f, bold = true, color = brown).setPadding(0, dp(6), 0, 0) }
    if (failed) UssdErrors.explain(telecomReply(t.note))?.let { why.text(it.text, 13.5f, color = brown).setPadding(0, dp(4), 0, 0) }
    val reason = plainReason(BundleInfo.mask(prefs, t.note), t.amount)
    if (!failed) why.text(reason, 14f, color = brown).setPadding(0, dp(4), 0, 0)
    why.text("Next: ${waitingNextStep(t)}", 13f, bold = true, color = brown).setPadding(0, dp(6), 0, 0)
    if (retry) why.text("⚠ Tried before${if (t.attempts > 0) " (${t.attempts + 1}×)" else ""} — check with the customer that it didn't arrive.", 13f, bold = true, color = C.DANGER).setPadding(0, dp(6), 0, 0)
    why.text("Details ›", 13f, bold = true, color = brown).apply { setPadding(0, dp(8), 0, 0)
        setOnClickListener {
            MaterialAlertDialogBuilder(this@decide).setTitle("Details")
                .setMessage(BundleInfo.mask(prefs, t.note) + (if (t.sms.isNotBlank()) "\n\nSMS:\n" + t.sms else ""))
                .setPositiveButton("OK", null).show()
        } }

    // SEND TO number (tap to change)
    val to = TextView(this).apply { textSize = 13.5f; setTextColor(C.MUTED); setTypeface(typeface, android.graphics.Typeface.BOLD); letterSpacing = 0.04f; setPadding(dp(4), dp(18), dp(4), dp(8)) }
    col.addView(to)
    var regRefresh: (() -> Unit)? = null
    val toWarn = TextView(this).apply { textSize = 13f; setTextColor(C.DANGER); setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(dp(4), 0, dp(4), dp(8)); visibility = View.GONE }
    fun warnNow(): String? = null // the bundle's company is the SIM that dials — it can load any number, so no company check
    fun drawTo() {
        val op = Operators.of(prefs, sendTo); val w = warnNow()
        to.text = "📶 DATA GOES TO ${spaced(sendTo)}" + (op?.let { " · $it" } ?: "") + "   ✎"
        to.setTextColor(if (w != null) C.DANGER else C.MUTED)
        toWarn.text = "⚠ " + (w ?: ""); toWarn.visibility = if (w != null) View.VISIBLE else View.GONE
    }
    to.setOnClickListener {
        val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_PHONE; setText(sendTo); setSelection(text.length); hint = SomaliPhone.HINT }
        val w = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
        MaterialAlertDialogBuilder(this).setTitle("Number that gets the data").setView(w)
            .setPositiveButton("OK") { _, _ ->
                val number = SomaliPhone.normalize(e.text.toString())
                if (!SomaliPhone.isValid(number)) Toast.makeText(this, L(SomaliPhone.ERROR), Toast.LENGTH_LONG).show()
                else { sendTo = number; drawTo(); regRefresh?.invoke() }
            }
            .setNegativeButton("Cancel", null).show()
    }

    col.addView(toWarn)
    // bundle radio cards
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(list)
    val regRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); background = box(alpha(C.PRIMARY, 14), 0, 16f) }
    val known = cust != null
    val hasAtPrice = cust?.allBundles?.any { id -> db.bundle(id)?.let { near(it) } == true } == true
    val canReg = !known || !hasAtPrice
    val sw = com.google.android.material.materialswitch.MaterialSwitch(this).apply { isChecked = canReg }
    val regSub = TextView(this).apply { textSize = 13.5f; setTextColor(C.PRIMARY) }
    lateinit var primary: MaterialButton
    fun drawReg() {
        val dop = Operators.of(prefs, sendTo)
        regSub.text = "Data ${spaced(sendTo)}" + (dop?.let { " ($it)" } ?: "") + " · pays" + (if (wallet.isNotBlank()) " with ${wallet.substringBefore(" ·")}" else "") + " ${spaced(payer)} · $" + fmt(t.amount) + " → " + (sel?.name ?: "this bundle")
        drawTo()
        primary.text = "✓  " + when { retry -> "Send again"; canReg && sw.isChecked -> if (known) "Send & remember" else "Register & send"; else -> "Send bundle" }
    }
    fun drawList() {
        list.removeAllViews()
        val shown = if (showAll) all.filter { near(it) }.let { BundleSort.sort(it) { b -> priceFor(b) } } + BundleSort.sort(all.filter { !near(it) }) { b -> priceFor(b) } else BundleSort.sort(match) { b -> priceFor(b) }
        shown.forEach { b ->
            val on = sel?.id == b.id
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(16), dp(14))
                background = GradientDrawable().apply { cornerRadius = dp(16f); setColor(C.CARD); setStroke(dp(if (on) 2 else 1), if (on) C.PRIMARY else C.BORDER) }
                isClickable = true
                setOnClickListener { sel = b; drawList(); drawReg() }
            }
            list.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
            val dot = FrameLayout(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.CARD); setStroke(dp(2), if (on) C.PRIMARY else C.BORDER) } }
            if (on) dot.addView(View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.PRIMARY) } },
                FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
            r.addView(dot, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
            r.addView(TextView(this).apply { text = b.name; textSize = 15.5f; setTextColor(C.TEXT); setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 2 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(TextView(this).apply { text = "$" + "%.2f".format(priceFor(b)); textSize = 15f; setTextColor(if (near(b)) C.PRIMARY else C.MUTED); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        }
        if (!showAll && all.size > match.size) list.addView(TextView(this).apply {
            text = "Show all bundles ▾"; textSize = 13.5f; setTextColor(C.PRIMARY); setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(2), dp(4), dp(12)); setOnClickListener { showAll = true; drawList() }
        })
    }
    if (canReg) {
        col.addView(regRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        regRow.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) })
        val rc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        regRow.addView(rc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rc.addView(TextView(this).apply { text = if (known) "Remember for this customer" else "Register customer"; textSize = 15f; setTextColor(C.PRIMARY); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        rc.addView(regSub)
    }

    // bottom panel
    val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(18))
        background = GradientDrawable().apply { cornerRadii = floatArrayOf(dp(24f), dp(24f), dp(24f), dp(24f), 0f, 0f, 0f, 0f); setColor(C.CARD) }; elevation = dp(10f) }
    root.addView(bottom)
    primary = MaterialButton(this).apply {
        textSize = 16.5f; isAllCaps = false; cornerRadius = dp(16); minHeight = dp(58)
        backgroundTintList = android.content.res.ColorStateList.valueOf(if (C.dark) C.PRIMARY2 else C.PRIMARY); setTextColor(C.WHITE)
    }
    bottom.addView(primary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)))
    val two = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
    bottom.addView(two)
    fun grey(label: String, onClick: () -> Unit) = MaterialButton(this).apply {
        text = label; textSize = 15f; isAllCaps = false; cornerRadius = dp(14)
        backgroundTintList = android.content.res.ColorStateList.valueOf(alpha(C.MUTED, 26)); setTextColor(C.TEXT); elevation = 0f; stateListAnimator = null
        setOnClickListener { onClick() }
    }
    fun after() { Notif.cancelPayment(this, t.id); SyncManager.syncSoon(this); QueueManager.kick(this); refresh(); d.dismiss() }
    two.addView(grey("Reject") {
        MaterialAlertDialogBuilder(this).setTitle("Reject this payment?").setMessage("No bundle is sent and the money is not returned automatically.")
            .setPositiveButton("Reject") { _, _ ->
                db.update(t.id, Status.REJECTED, "Rejected by dealer"); Audit.log(prefs, "celi", "$payer $${fmt(t.amount)}"); after()
            }.setNegativeButton("Cancel", null).show()
    }, LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginEnd = dp(5) })
    two.addView(grey("Refund") {
        val pick = Refund.pick(this, prefs, t)
        val canRefund = pick != null && prefs.deviceRole != "send"
        if (!canRefund) Toast.makeText(this, L("Refund for ${Refund.origin(this, t)} is not set up — admin: portal → Settings → Refund"), Toast.LENGTH_LONG).show()
        else MaterialAlertDialogBuilder(this).setTitle("Refund $${fmt(t.amount)} to ${spaced(payer)}?")
            .setMessage("The money goes back from the wallet it came in on: ${Refund.origin(this, t)} — ${pick!!.first.operator}" + (pick.second?.let { " (SIM ${it + 1})" } ?: "") + ", with your PIN. Check the number and amount.")
            .setPositiveButton("Refund") { _, _ ->
                db.update(t.id, Status.REFUND_QUEUED, "Dealer: refund"); Audit.log(prefs, "celi+lacag", "$payer $${fmt(t.amount)}"); after()
            }.setNegativeButton("Cancel", null).show()
    }, LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginStart = dp(5) })

    sw.setOnCheckedChangeListener { _, _ -> drawReg() }
    primary.setOnClickListener {
        val b = sel
        val num = SomaliPhone.normalize(sendTo)
        when {
            b == null -> Toast.makeText(this, L("Choose a bundle"), Toast.LENGTH_SHORT).show()
            !SomaliPhone.isValid(num) -> Toast.makeText(this, L(SomaliPhone.ERROR), Toast.LENGTH_LONG).show()
            else -> {
                val go = {
                    if (retry) db.bumpAttempts(t.id)
                    val doReg = canReg && sw.isChecked
                    if (doReg) registerCustomer(SmsParser.normalizePhone(prefs, payer), num, b.id)
                    db.update(t.id, Status.sendStatus(prefs), if (retry) "Dealer: resent (retry)" else "Approved by dealer", b.id, num)
                    Audit.log(prefs, if (retry) "retry" else "dir", "$payer $${fmt(t.amount)} → $num (${b.name})")
                    if (doReg) try { Incoming.recheckUnregistered(this) } catch (_: Exception) {}
                    after()
                }
                val underpaid = Incoming.underpaid(t.amount, priceFor(b))
                if (retry || underpaid) MaterialAlertDialogBuilder(this).setTitle(if (retry) "Review before sending again" else "Payment below bundle price")
                    .setMessage(listOf("${b.name} → ${spaced(num)}",
                        if (underpaid) "Paid $${fmt(t.amount)}; customer price is $${fmt(priceFor(b))}." else "",
                        if (retry) "Make sure the first try did not arrive — otherwise the customer gets two bundles." else ""
                    ).filter { it.isNotBlank() }.joinToString("\n\n"))
                    .setPositiveButton("Send anyway") { _, _ -> go() }.setNegativeButton("Cancel", null).show()
                else go()
            }
        }
    }
    regRefresh = { drawReg() }
    drawList(); drawReg()
    d.show()
}
