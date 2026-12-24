package so.xirmo.auto

import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** One customer: number, totals, favourite bundle, call / SMS / send, and every purchase. */
fun MainActivity.showCustomer(g: CustomerGroup) {
    val db = Db.get(this)
    val nums = (g.payPhones + g.dataPhone).toSet()
    val mine = db.txns(null, 5000).filter { it.phone in nums || it.payer in nums }
    val done = mine.filter { it.status == Status.DONE }
    val total = done.sumOf { it.amount }
    val last = done.maxOfOrNull { it.created } ?: 0L
    val names = db.bundles().associateBy({ it.id }, { it.name })
    val fav = done.groupBy { it.bundleId }.maxByOrNull { it.value.size }
    val activeBundles = db.bundles(true)
    val lastBundle = done.maxByOrNull { it.created }?.bundleId?.let { id -> activeBundles.firstOrNull { it.id == id } }
    val favBundle = fav?.key?.let { id -> activeBundles.firstOrNull { it.id == id } }
    val quickBundle = lastBundle ?: favBundle

    val d = Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
    d.setContentView(root)
    root.navPad()
    d.window?.apply {
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); statusBarColor = C.BG
        if (!C.dark) decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        solidNav()
    }
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(10), dp(8), dp(6)) }
    root.addView(top)
    top.addView(TextView(this).apply { text = "←"; textSize = 24f; setTextColor(C.TEXT); setPadding(dp(10), 0, dp(10), dp(4)); setOnClickListener { d.dismiss() } })
    top.addView(TextView(this).apply { text = L("Customer"); textSize = 20f; setTextColor(C.TEXT); setTypeface(typeface, android.graphics.Typeface.BOLD) },
        LinearLayout.LayoutParams(0, WRAP, 1f))
    top.addView(TextView(this).apply { text = L("✎ Edit"); textSize = 14.5f; setTextColor(C.PRIMARY); setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(12), dp(6), dp(12), dp(6)); setOnClickListener { d.dismiss(); editCustomer(g) } })
    val sc = ScrollView(this); root.addView(sc, LinearLayout.LayoutParams(MATCH, 0, 1f))
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(24)) }
    sc.addView(col)

    val num = Regex("^Customer (\\d+)$").find(g.name.trim())?.groupValues?.get(1)
    col.addView(TextView(this).apply {
        text = num ?: g.name.ifBlank { g.dataPhone }.trim().take(1).uppercase(); textSize = if ((num?.length ?: 1) > 2) 20f else 24f
        setTextColor(C.PRIMARY); gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(alpha(C.PRIMARY, 30)) }
    }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    col.text(g.name.ifBlank { "Customer" }, 20f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
    val ph = g.dataPhone.let { if (it.length == 9) it.chunked(3).joinToString(" ") else it }
    col.text(ph + (Operators.of(Prefs(this), g.dataPhone)?.let { " · $it" } ?: ""), 14f, color = C.MUTED).gravity = Gravity.CENTER
    val pays = g.payPhones.filter { it != g.dataPhone }
    if (pays.isNotEmpty()) col.text("Pays from " + pays.joinToString(", "), 12.5f, color = C.MUTED).gravity = Gravity.CENTER

    val acts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(4)) }
    col.addView(acts)
    fun act(t: String, primary: Boolean, go: () -> Unit) = acts.addView(TextView(this).apply {
        text = t; textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
        setTextColor(if (primary) C.WHITE else C.TEXT); setPadding(dp(16), dp(10), dp(16), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(if (primary) C.PRIMARY else C.CARD); if (!primary) setStroke(dp(1), C.BORDER) }
        setOnClickListener { go() }
    }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(4); marginEnd = dp(4) })
    act("📞 Call", false) { try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + g.dataPhone))) } catch (_: Exception) {} }
    act("💬 SMS", false) { try { startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + g.dataPhone))) } catch (_: Exception) {} }
    act(if (lastBundle != null) "↻ Repeat last" else "➤ Send", true) {
        d.dismiss()
        manualSend(quickBundle, g.dataPhone)
    }

    val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
    col.addView(stats)
    fun stat(v: String, l: String) = stats.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(6), dp(14), dp(6), dp(14))
        background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
        text(v, 21f, bold = true).gravity = Gravity.CENTER; text(l, 12f, color = C.MUTED).gravity = Gravity.CENTER
    }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
    stat("$" + fmt(Math.round(total * 100) / 100.0), "total spent")
    stat("${done.size}", "times")
    stat(if (last == 0L) "—" else ((System.currentTimeMillis() - last) / 86_400_000L).let { if (it == 0L) "today" else "${it}d" }, "last")

    if (fav != null && fav.key != null) {
        val c = col.card(stroke = true)
        (c.parent as View).layoutParams = (c.parent as View).layoutParams.also { (it as? LinearLayout.LayoutParams)?.topMargin = dp(12) }
        c.text("Favourite", 14f, bold = true)
        c.row().apply {
            setPadding(0, dp(6), 0, 0)
            pill("$" + fmt(fav.value.first().amount) + " → " + (names[fav.key] ?: "bundle"), C.PRIMARY)
            text("   ${fav.value.size} of ${done.size}", 12.5f, color = C.MUTED)
        }
    }
    if (g.allBundlesLabel().isNotBlank()) col.text("Registered: " + g.allBundlesLabel(), 12.5f, color = C.MUTED).setPadding(dp(4), dp(4), 0, 0)

    col.text("History", 15f, bold = true).setPadding(dp(4), dp(16), 0, dp(6))
    if (mine.isEmpty()) col.card(stroke = false).text("No purchase yet — the next payment from this number is sent automatically.", 13f, color = C.MUTED)
    mine.take(60).forEach { t -> val c = col.card(); txnRow(c, t, names, showNote = false) { d.dismiss(); if (t.status == Status.WAITING) decide(t) else details(t, names) } }
    d.show()
}

/** "$0.25 → Tanaad 1GB, $0.50 → Bulaal" for the profile header. */
private fun CustomerGroup.allBundlesLabel(): String = ""
