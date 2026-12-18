package so.xirmo.auto

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * "Rental receiver" — the system owner's phone with the rent SIM (EVC Plus, Zaad, eDahab, Sahal, MyCash, Premier…).
 * Each payment SMS from an official sender is sent to the portal; the portal opens the company that paid.
 * This phone sends no bundles.
 */
object Rental {
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var looping = false
    /** The open screen redraws itself whenever a sync finishes (SMS, 2-min loop, or its own 30 s tick). */
    @Volatile var onChange: (() -> Unit)? = null

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("rental", Context.MODE_PRIVATE)
    fun key(ctx: Context): String = sp(ctx).getString("key", "") ?: ""
    fun active(ctx: Context) = BuildConfig.RENTAL && key(ctx).isNotBlank()

    /** Debug screenshots only: sample rent so the screens can be photographed. */
    fun demoSeed(ctx: Context) {
        val now = System.currentTimeMillis(); val d = 86_400_000L
        fun r(st: String, name: String, id: String, payer: String, op: String, ago: Long, amt: Double, months: Int = 1, why: String = "") = JSONObject()
            .put("status", st).put("tenantName", name).put("tenantId", id).put("payer", payer).put("op", op).put("created", now - ago)
            .put("amount", amt).put("months", months).put("until", now - ago + months * 30 * d).put("why", why)
        val latest = JSONArray().put(r("applied", "Hodan Telecom", "T104", "615223344", "EVC", 40 * 60_000L, 30.0))
            .put(r("check", "", "", "617889900", "EVC", 3 * 3600_000L, 25.0, why = "unknown number"))
            .put(r("applied", "Barwaaqo Data", "T101", "634556677", "eDahab", 26 * 3600_000L, 60.0, 2))
            .put(r("ignored", "", "", "612001122", "EVC", 2 * d, 1.5))
            .put(r("applied", "Nasiye Shop", "T108", "619334455", "EVC", 4 * d, 30.0))
            .put(r("applied", "Daru Salaam", "T102", "907112233", "Premier", 6 * d, 30.0))
        sp(ctx).edit().putString("key", "DEMO12345678").putLong("lastOk", now - 2 * 60_000L)
            .putString("last", JSONObject().put("month", JSONObject().put("sum", 150.0).put("n", 4).put("auto", 4)).put("latest", latest).toString()).apply()
    }
    fun url(ctx: Context): String = sp(ctx).getString("url", "")?.ifBlank { null } ?: Config.PORTAL_URL
    fun last(ctx: Context): JSONObject = try { JSONObject(sp(ctx).getString("last", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    fun pending(ctx: Context): JSONArray = try { JSONArray(sp(ctx).getString("pending", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
    fun lastOk(ctx: Context): Long = sp(ctx).getLong("lastOk", 0L)

    /** Payment SMS → queue → portal. Called from SmsReceiver (worker thread). */
    fun onSms(ctx: Context, sender: String, body: String) {
        val p = Prefs(ctx)
        if (!SmsParser.senderTrusted(p, sender) || !SmsParser.isPaymentSms(p, body)) return
        val (parsed, _) = SmsParser.parse(p, body)
        if (parsed == null) return
        val arr = pending(ctx)
        for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("txid") == parsed.txid) return
        arr.put(JSONObject().put("sender", sender).put("body", body).put("amount", parsed.amount).put("phone", parsed.phone)
            .put("txid", parsed.txid).put("at", System.currentTimeMillis()))
        sp(ctx).edit().putString("pending", arr.toString()).apply()
        flush(ctx) { err -> if (err != null) RentalBeat.schedule(ctx, 60_000L) }   // no internet now (screen off) → try again soon
    }

    /** Send what is waiting (and refresh the list). Safe to call often. */
    fun flush(ctx: Context, done: ((String?) -> Unit)? = null) {
        val app = ctx.applicationContext
        if (!active(app)) return
        exec.execute {
            var err: String? = null
            try {
                val arr = pending(app)
                val res = Api.post(url(app), JSONObject().put("action", "rent").put("key", key(app))
                    .put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).put("sms", arr))
                if (!res.optBoolean("ok")) {
                    err = res.optString("message", "Portal refused")
                    if (res.optString("error") == "auth") sp(app).edit().putString("authErr", err).apply()
                } else {
                    // drop only what was sent (new SMS may have arrived meanwhile)
                    val sent = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("txid") }.toSet()
                    val now = pending(app); val keep = JSONArray()
                    for (i in 0 until now.length()) now.optJSONObject(i)?.let { if (it.optString("txid") !in sent) keep.put(it) }
                    sp(app).edit().putString("pending", keep.toString()).putString("last", res.toString()).putLong("lastOk", System.currentTimeMillis())
                        .remove("authErr").apply()
                    res.optString("brandColor").let { bc -> if (bc != Prefs(app).brandColor) { Prefs(app).brandColor = bc } }
                    (res.optJSONArray("saved"))?.let { sv -> for (i in 0 until sv.length()) sv.optJSONObject(i)?.let { notifyResult(app, it) } }
                }
            } catch (e: Exception) { err = e.message ?: "No internet" }
            main.post { done?.invoke(err); onChange?.invoke() }
        }
    }

    private fun notifyResult(ctx: Context, r: JSONObject) {
        val ok = r.optString("status") == "applied"
        val who = r.optString("tenantName").ifBlank { r.optString("payer") }
        try {
            AutoUpdate.notify(ctx, if (ok) "🔓 $who paid $${fmt(r.optDouble("amount"))}" else "❓ Rent to check: $${fmt(r.optDouble("amount"))}",
                if (ok) "Open until " + android.text.format.DateFormat.format("d MMM yyyy", r.optLong("until")) else r.optString("why"),
                android.app.PendingIntent.getActivity(ctx, 6301, Intent(ctx, RentalActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE))
        } catch (_: Throwable) {}
    }

    /** While the process lives: retry every 2 minutes (no internet a moment ago, etc.). */
    fun loop(ctx: Context) {
        if (looping) return
        looping = true
        val app = ctx.applicationContext
        fun tick() { if (!active(app)) { looping = false; return }; flush(app); main.postDelayed({ tick() }, 120_000L) }
        tick()
    }

    fun link(ctx: Context, code: String, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        sp(app).edit().putString("key", code.trim().uppercase()).apply()
        flush(app) { err ->
            if (err != null) sp(app).edit().remove("key").apply()
            done(err)
        }
    }

    fun unlink(ctx: Context) { sp(ctx).edit().clear().apply() }
}

class RentalActivity : AppCompatActivity() {
    private lateinit var col: LinearLayout
    private val GREEN = 0xFF059669.toInt()
    private val GREEN2 = 0xFF047857.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.init(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(36), dp(16), dp(24)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(C.BG); addView(col) })
        window.statusBarColor = C.BG
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !C.dark
        val demo = if (BuildConfig.DEBUG) intent?.getStringExtra("demo") else null
        if (demo == "rlink") { drawLink(); return }
        if (demo != null) { Rental.demoSeed(this); demoMode = true; draw(); if (demo == "rmenu") col.post { menu() }; return }
        if (!Rental.active(this)) { drawLink(); return }
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        if (checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.READ_SMS), 8)
        Rental.loop(this); RentalBeat.schedule(this)
        draw()
    }

    private var demoMode = false
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { if (Rental.active(this@RentalActivity)) Rental.flush(this@RentalActivity); ui.postDelayed(this, 30_000L) } }
    override fun onResume() {
        super.onResume()
        if (!::col.isInitialized || demoMode || !Rental.active(this)) return
        Rental.onChange = { if (Rental.active(this)) draw() }
        if (System.currentTimeMillis() - Prefs(this).lastUpdateCheck > 6 * 3600_000L) checkUpdate(false)
        ui.removeCallbacks(tick); tick.run()
    }
    override fun onPause() { super.onPause(); ui.removeCallbacks(tick); Rental.onChange = null }

    private fun pad(v: android.view.View, l: Int, t: Int, r: Int, b: Int) = v.setPadding(dp(l), dp(t), dp(r), dp(b))
    private fun round(color: Int, r: Float, stroke: Int = 0) = GradientDrawable().apply { cornerRadius = dp(r); setColor(color); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun logo(size: Int, onGreen: Boolean) = TextView(this).apply {
        text = "X"; textSize = size * 0.45f; gravity = Gravity.CENTER; typeface = C.boldFace
        setTextColor(if (onGreen) C.WHITE else GREEN); background = if (onGreen) round(GREEN, size * 0.3f) else round(C.WHITE, size * 0.3f, alpha(GREEN, 90))
    }

    /** First start: link this phone with the code from the portal. */
    private fun drawLink() {
        col.removeAllViews()
        pad(col, 20, 60, 20, 24)
        col.addView(logo(76, false), LinearLayout.LayoutParams(dp(76), dp(76)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        col.text("XIRMO Rental", 27f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(4)) }
        col.text("Rent comes to this SIM → the company opens by itself", 14.5f, color = C.MUTED).gravity = Gravity.CENTER
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(this, 18, 18, 18, 18); background = round(C.CARD, 20f) ; elevation = dp(4f) }
        col.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(26) })
        box.text("LINK CODE", 12f, bold = true, color = C.MUTED).letterSpacing = 0.06f
        val e = EditText(this).apply {
            hint = "BBFFA3485A4B"; textSize = 19f; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            typeface = C.boldFace; letterSpacing = 0.1f; pad(this, 14, 12, 14, 12); background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(C.CARD); setStroke(dp(2), GREEN) }
        }
        box.addView(e, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        val err = box.text("", 13f, bold = true, color = C.DANGER)
        val btn = TextView(this).apply {
            text = "Link this phone"; textSize = 16f; setTextColor(C.WHITE); gravity = Gravity.CENTER; typeface = C.boldFace
            pad(this, 0, 15, 0, 15); background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(GREEN, GREEN2)).apply { cornerRadius = dp(16f) }
        }
        box.addView(btn, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        box.text("1. Portal → Billing → Rental payments\n2. Make a link code\n3. Type it here", 13f, color = C.TEXT).apply { setPadding(0, dp(14), 0, 0); setLineSpacing(0f, 1.3f) }
        btn.setOnClickListener {
            val code = e.text.toString().trim()
            if (code.length < 8) { err.text = "Type the code from the portal"; return@setOnClickListener }
            btn.isEnabled = false; btn.text = "Linking…"; err.text = ""
            Rental.link(this, code) { msg ->
                btn.isEnabled = true; btn.text = "Link this phone"
                if (msg != null) err.text = msg else { Rental.loop(this); RentalBeat.schedule(this); draw() }
            }
        }
    }

    private fun draw() {
        col.removeAllViews()
        pad(col, 16, 40, 16, 24)
        val last = Rental.last(this)
        val month = last.optJSONObject("month") ?: JSONObject()
        val list = last.optJSONArray("latest") ?: JSONArray()
        val rows = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        val ms = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_MONTH, 1); set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0) }.timeInMillis
        val thisMonth = rows.filter { it.optLong("created") >= ms }
        val check = rows.filter { it.optString("status") !in setOf("applied", "ignored") }
        val ok = System.currentTimeMillis() - Rental.lastOk(this)
        val fresh = ok < 10 * 60_000L

        // header: logo · name · live status · ⚙
        val head = col.row().apply { pad(this, 2, 0, 2, 14) }
        head.addView(logo(42, true), LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.addView(ht, LinearLayout.LayoutParams(0, WRAP, 1f))
        ht.text("XIRMO Rental", 18f, bold = true)
        ht.text(if (fresh) "● Listening · synced " + (if (ok < 60_000L) "just now" else "${ok / 60_000L} min ago") else "● Not reaching the portal — check internet",
            12f, bold = true, color = if (fresh) GREEN else C.DANGER)
        head.addView(TextView(this).apply { text = "⚙"; textSize = 18f; gravity = Gravity.CENTER; background = round(C.CARD, 12f, C.BORDER); setOnClickListener { menu() } },
            LinearLayout.LayoutParams(dp(42), dp(42)))

        // screen off = Android sleeps the app and cuts its internet, unless it is allowed to run in the background
        val pm = getSystemService(android.os.PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            val w = TextView(this).apply {
                text = "🔋  Works only while the screen is on.\nTap → Allow, so rent SMS reach the portal with the screen off."; textSize = 14f
                setTextColor(C.WHITE); typeface = C.boldFace; pad(this, 14, 12, 14, 12); background = round(C.DANGER, 14f)
                setOnClickListener { try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
            }
            col.addView(w, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
        }
        if (Updater.available(Prefs(this))) {
            val u = TextView(this).apply {
                text = "⬆  Update ${Updater.latestVersion(Prefs(this@RentalActivity))} is ready — tap to install"; textSize = 14f; setTextColor(C.WHITE); typeface = C.boldFace
                pad(this, 14, 12, 14, 12); background = round(0xFF2563EB.toInt(), 14f); setOnClickListener { Updater.start(this@RentalActivity) }
            }
            col.addView(u, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
        }
        // hero: rent this month
        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(this, 18, 16, 18, 16)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(GREEN, 0xFF065F46.toInt())).apply { cornerRadius = dp(22f) } }
        col.addView(hero)
        hero.text("Rent received · " + android.text.format.DateFormat.format("MMMM", System.currentTimeMillis()), 13f, color = alpha(C.WHITE, 215))
        hero.text("$" + "%.2f".format(month.optDouble("sum", 0.0)), 34f, bold = true, color = C.WHITE)
        val pend = Rental.pending(this).length()
        hero.text("${month.optInt("n")} payments" + (if (pend > 0) " · ⏳ $pend waiting to reach the portal" else ""), 13f, color = alpha(C.WHITE, 215))

        // 3 numbers
        val st = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        col.addView(st, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        listOf(Triple("${month.optInt("auto", thisMonth.count { it.optString("status") == "applied" })}", "Opened", GREEN),
            Triple("${check.size}", "To check", 0xFFD97706.toInt()),
            Triple("${thisMonth.count { it.optString("status") == "ignored" }}", "Not rent", C.MUTED)).forEachIndexed { i, (n, l, c) ->
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; pad(this, 4, 10, 4, 10); background = round(C.CARD, 14f) }
            st.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = dp(8) })
            t.text(n, 21f, bold = true, color = c).gravity = Gravity.CENTER
            t.text(l, 11.5f, bold = true, color = C.MUTED).gravity = Gravity.CENTER
        }

        // to check (only when needed)
        if (check.isNotEmpty()) {
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(this, 14, 12, 14, 12)
                background = GradientDrawable().apply { cornerRadius = dp(16f); setColor(alpha(0xFFF59E0B.toInt(), if (C.dark) 40 else 26)); setStroke(dp(1.5f).toInt(), alpha(0xFFF59E0B.toInt(), 160)) } }
            col.addView(c, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            c.text("${check.size} payment${if (check.size == 1) "" else "s"} to check · $" + "%.2f".format(check.sumOf { it.optDouble("amount") }), 15f, bold = true)
            val f = check.first()
            c.text(listOf(f.optString("payer").let { if (it.length == 9) it.chunked(3).joinToString(" ") else it }, f.optString("why").ifBlank { "unknown number" })
                .filter { it.isNotBlank() }.joinToString(" · ") + " — open it in the portal", 12.5f, color = if (C.dark) 0xFFFCD34D.toInt() else 0xFF92400E.toInt())
        }

        // latest
        val sec = col.row().apply { pad(this, 2, 18, 2, 8) }
        sec.text("LATEST", 11.5f, bold = true, color = C.MUTED).apply { letterSpacing = 0.08f }.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        sec.text("updates by itself", 11.5f, color = C.MUTED)
        if (rows.isEmpty()) col.text("No rent yet. When a company sends rent to this SIM it shows here and the company opens by itself.", 13f, color = C.MUTED).setPadding(dp(4), dp(6), dp(4), dp(6))
        for (r in rows.take(30)) {
            val stt = r.optString("status")
            val (emoji, tint, small) = when (stt) {
                "applied" -> Triple("🔓", GREEN, "to " + android.text.format.DateFormat.format("d MMM", r.optLong("until")))
                "ignored" -> Triple("✕", C.MUTED, "not rent")
                else -> if (r.optString("tenantId").isNotBlank()) Triple("⚖", 0xFFD97706.toInt(), r.optString("why").ifBlank { "to check" }) else Triple("?", C.DANGER, "to check")
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; pad(this, 12, 10, 12, 10); background = round(C.CARD, 14f) }
            col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
            row.addView(TextView(this).apply { text = emoji; textSize = 15f; gravity = Gravity.CENTER; setTextColor(tint); background = round(alpha(tint, 34), 10f) },
                LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            row.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(r.optString("tenantName").ifBlank { "Unknown number" }, 14.5f, bold = true).maxLines = 1
            val ph = r.optString("payer").let { if (it.length == 9) it.chunked(3).joinToString(" ") else it }
            t.text(listOf(r.optString("op"), ph, android.text.format.DateFormat.format("d MMM HH:mm", r.optLong("created")).toString()).filter { it.isNotBlank() }.joinToString(" · "), 11.5f, color = C.MUTED).maxLines = 1
            val a = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
            row.addView(a)
            a.text("$" + "%.2f".format(r.optDouble("amount")).removeSuffix(".00"), 14.5f, bold = true).gravity = Gravity.END
            a.text(small, 10.5f, bold = true, color = tint).apply { gravity = Gravity.END; maxLines = 1 }
        }
        col.text("Reads only payment SMS from official senders · sends no bundles", 11.5f, color = C.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
    }

    /** Ask GitHub for the newest XIRMO Rental; one tap downloads and installs it (the link and data stay). */
    private fun checkUpdate(ask: Boolean) {
        val p = Prefs(this)
        if (ask) toast("Checking for update…")
        Thread {
            val err = Updater.fetchLatest(p)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                when {
                    Updater.available(p) -> if (ask) MaterialAlertDialogBuilder(this).setTitle("Update ${Updater.latestVersion(p)}")
                        .setMessage("A new XIRMO Rental is ready. It installs over this one — the link and your data stay.")
                        .setPositiveButton("Update") { _, _ -> Updater.start(this) }.setNegativeButton("Later", null).show() else draw()
                    ask && err != null -> toast("Could not check: $err")
                    ask -> toast("✓ You have the latest (${Config.APP_VERSION})")
                }
            }
        }.start()
    }

    private fun menu() {
        val p = Prefs(this)
        MaterialAlertDialogBuilder(this).setTitle("XIRMO Rental")
            .setItems(arrayOf("↻  Refresh now", "🔋  Battery: keep running", "📨  Payment SMS senders", "⬆  Check for update  (v${Config.APP_VERSION})", "Unlink this phone")) { _, w ->
                when (w) {
                    0 -> Rental.flush(this) { err -> if (err != null) toast(err); draw() }
                    1 -> try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                         catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    2 -> {
                        val e = EditText(this).apply { setText(p.senders); textSize = 14f; minLines = 3 }
                        val w2 = FrameLayout(this).apply { pad(this, 22, 6, 22, 0); addView(e) }
                        MaterialAlertDialogBuilder(this).setTitle("Payment SMS senders")
                            .setMessage("Only SMS from these senders count as rent (comma separated).").setView(w2)
                            .setPositiveButton("Save") { _, _ -> p.senders = e.text.toString().trim(); toast("Saved") }
                            .setNegativeButton("Cancel", null).show()
                    }
                    3 -> checkUpdate(true)
                    4 -> MaterialAlertDialogBuilder(this).setTitle("Unlink this phone?").setMessage("Rent SMS will no longer open companies until you link a phone again.")
                        .setPositiveButton("Unlink") { _, _ -> Rental.unlink(this); drawLink() }
                        .setNegativeButton("Cancel", null).show()
                }
            }.show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        /** Login screen → "Rental receiver (Xirmo)" → type the code from Portal → Billing → Rental payments. */
        fun linkDialog(a: AppCompatActivity) {
            val e = EditText(a).apply { hint = "Code from the portal"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
            val w = FrameLayout(a).apply { setPadding(a.dp(22), a.dp(6), a.dp(22), 0); addView(e) }
            val d = MaterialAlertDialogBuilder(a).setTitle("Rental receiver (Xirmo)")
                .setMessage("Only for the XIRMO DATA owner's phone with the rent SIM. Portal → Billing → Rental payments → Link the receiver phone.")
                .setView(w).setPositiveButton("Link", null).setNegativeButton("Cancel", null).show()
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { b ->
                val code = e.text.toString().trim()
                if (code.length < 8) { e.error = "Type the code"; return@setOnClickListener }
                b.isEnabled = false
                Rental.link(a, code) { err ->
                    b.isEnabled = true
                    if (err != null) e.error = err
                    else { d.dismiss(); a.startActivity(Intent(a, RentalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); a.finish() }
                }
            }
        }
    }
}
