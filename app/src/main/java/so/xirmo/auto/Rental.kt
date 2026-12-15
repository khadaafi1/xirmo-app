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

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("rental", Context.MODE_PRIVATE)
    fun key(ctx: Context): String = sp(ctx).getString("key", "") ?: ""
    fun active(ctx: Context) = BuildConfig.RENTAL && key(ctx).isNotBlank()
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
        flush(ctx)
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
            main.post { done?.invoke(err) }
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
        if (!Rental.active(this)) { drawLink(); return }
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        if (checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.READ_SMS), 8)
        Rental.loop(this)
        draw()
    }

    override fun onResume() { super.onResume(); if (::col.isInitialized && Rental.active(this)) Rental.flush(this) { draw() } }

    /** First start: link this phone with the code from the portal. */
    private fun drawLink() {
        col.removeAllViews()
        col.setPadding(dp(20), dp(48), dp(20), dp(24))
        col.addView(TextView(this).apply {
            text = "X"; textSize = 34f; setTextColor(GREEN); gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = dp(22f); setColor(C.WHITE); setStroke(dp(2), alpha(GREEN, 60)) }
        }, LinearLayout.LayoutParams(dp(76), dp(76)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        col.text("XIRMO Rental", 26f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(4)) }
        col.text("Companies pay rent to this SIM → they open by themselves.", 14.5f, color = C.MUTED).gravity = Gravity.CENTER
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
        }
        col.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(26) })
        box.text("LINK CODE", 12f, bold = true, color = C.MUTED).letterSpacing = 0.06f
        val e = EditText(this).apply {
            hint = "e.g. BBFFA3485A4B"; textSize = 20f; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTypeface(typeface, android.graphics.Typeface.BOLD); letterSpacing = 0.08f
        }
        box.addView(e, LinearLayout.LayoutParams(MATCH, WRAP))
        box.text("Portal → Billing → Rental payments → Link the receiver phone → Make a link code", 12.5f, color = C.MUTED).setPadding(0, dp(6), 0, 0)
        val err = box.text("", 13f, bold = true, color = C.DANGER)
        val btn = TextView(this).apply {
            text = "Link this phone"; textSize = 16f; setTextColor(C.WHITE); gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(15), 0, dp(15)); background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(GREEN, GREEN2)).apply { cornerRadius = dp(16f) }
        }
        box.addView(btn, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        btn.setOnClickListener {
            val code = e.text.toString().trim()
            if (code.length < 8) { err.text = "Type the code from the portal"; return@setOnClickListener }
            btn.isEnabled = false; btn.text = "Linking…"; err.text = ""
            Rental.link(this, code) { msg ->
                btn.isEnabled = true; btn.text = "Link this phone"
                if (msg != null) err.text = msg else { col.setPadding(dp(16), dp(36), dp(16), dp(24)); Rental.loop(this); draw() }
            }
        }
        col.card(bg = alpha(GREEN, 18), stroke = false).text("🛡 Only for the XIRMO DATA owner. This app reads payment SMS (EVC Plus, Zaad, eDahab, Sahal, MyCash, Premier…) and sends no bundles.\n\nAfter linking: Settings → Apps → XIRMO Rental → Battery → Unrestricted.", 12.5f, color = C.TEXT)
    }

    private fun draw() {
        col.removeAllViews()
        val last = Rental.last(this)
        val month = last.optJSONObject("month") ?: JSONObject()
        val head = col.row().apply { setPadding(dp(4), 0, dp(4), dp(10)) }
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.addView(ht, LinearLayout.LayoutParams(0, WRAP, 1f))
        ht.text("XIRMO Rental", 12.5f, color = C.MUTED)
        ht.text("Rental receiver", 21f, bold = true)
        head.addView(TextView(this).apply {
            text = "⚙️"; textSize = 18f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(12f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
            setOnClickListener { menu() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))

        // green hero
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(GREEN, GREEN2)).apply { cornerRadius = dp(22f) }
        }
        col.addView(hero)
        hero.text("Rental received this month", 13f, color = alpha(C.WHITE, 220))
        hero.text("$" + "%.2f".format(month.optDouble("sum", 0.0)), 34f, bold = true, color = C.WHITE)
        hero.text("${month.optInt("n")} payments · ${month.optInt("auto")} opened automatically", 13f, color = alpha(C.WHITE, 220))
        val pend = Rental.pending(this).length()
        val fresh = System.currentTimeMillis() - Rental.lastOk(this) < 10 * 60_000L
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        hero.addView(chips)
        fun chip(s: String) = chips.addView(TextView(this).apply {
            text = s; textSize = 12f; setTextColor(C.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5)); background = GradientDrawable().apply { cornerRadius = dp(12f); setColor(0x2EFFFFFF) }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(6) })
        chip(if (fresh) "● Listening to payments" else "● Not reaching the portal")
        if (pend > 0) chip("⏳ $pend to send")

        val sec = col.row().apply { setPadding(dp(4), dp(16), dp(4), dp(8)) }
        sec.text("Latest", 16f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        sec.text("Refresh", 13f, bold = true, color = C.PRIMARY).setOnClickListener { Rental.flush(this) { err -> if (err != null) toast(err); draw() } }

        val list = last.optJSONArray("latest") ?: JSONArray()
        if (list.length() == 0) col.card(stroke = false).text("No rent yet. When a company sends rent to this SIM, it shows here and the company opens by itself.", 13f, color = C.MUTED)
        for (i in 0 until minOf(list.length(), 30)) {
            val r = list.optJSONObject(i) ?: continue
            val st = r.optString("status")
            val (emoji, bg, pillText, pc) = when (st) {
                "applied" -> Quad("🔓", alpha(C.SUCCESS, 30), (if (r.optInt("months") > 1) "+${r.optInt("months")} months · " else "") + "Open until " + android.text.format.DateFormat.format("d MMM", r.optLong("until")), C.SUCCESS)
                "ignored" -> Quad("✕", alpha(C.MUTED, 30), "Not rent", C.MUTED)
                else -> if (r.optString("tenantId").isNotBlank()) Quad("⚖️", alpha(C.WARNING, 30), r.optString("why"), C.WARNING) else Quad("❓", alpha(C.DANGER, 30), "To check in the portal", C.DANGER)
            }
            val c = col.card()
            c.row().apply {
                gravity = Gravity.TOP
                addView(TextView(context).apply { text = emoji; textSize = 17f; gravity = Gravity.CENTER; background = GradientDrawable().apply { cornerRadius = dp(11f); setColor(bg) } },
                    LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) })
                val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
                t.text(r.optString("tenantName").ifBlank { "Unknown number" }, 15f, bold = true)
                val ph = r.optString("payer").let { if (it.length == 9) it.chunked(3).joinToString(" ") else it }
                t.text(listOf(ph, r.optString("name"), r.optString("op"), android.text.format.DateFormat.format("d MMM HH:mm", r.optLong("created")).toString())
                    .filter { it.isNotBlank() }.joinToString(" · "), 12f, color = C.MUTED)
                t.pill(pillText, pc)
                text("$" + "%.2f".format(r.optDouble("amount")), 15f, bold = true)
            }
        }
        col.card(bg = alpha(C.PRIMARY, 16), stroke = false).text("🛡 Only SMS from official payment senders count (EVC Plus, Zaad, eDahab, Sahal, MyCash, Premier…). Each transaction is used once. This phone sends no bundles.", 12.5f, color = C.TEXT)
    }

    private data class Quad(val a: String, val b: Int, val c: String, val d: Int)

    private fun menu() {
        MaterialAlertDialogBuilder(this).setTitle("Rental receiver")
            .setItems(arrayOf("Refresh now", "SMS senders & rules (Advanced)", "Unlink this phone")) { _, w ->
                when (w) {
                    0 -> Rental.flush(this) { err -> if (err != null) toast(err); draw() }
                    1 -> startActivity(Intent(this, AdvancedSettingsActivity::class.java))
                    2 -> MaterialAlertDialogBuilder(this).setTitle("Unlink this phone?").setMessage("Rent SMS will no longer open companies until you link a phone again.")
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
