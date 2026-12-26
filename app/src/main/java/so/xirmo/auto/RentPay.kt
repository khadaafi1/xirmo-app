package so.xirmo.auto

import android.app.Activity
import android.content.Context
import android.text.format.DateFormat
import android.widget.LinearLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Pay rent from the app. The owner sets the ways to pay (USSD) in the portal; the app dials it with the SIM of
 * that wallet and its saved PIN, then tells the portal. The company opens for a short time at once and the
 * owner confirms after checking the SMS on his own number.
 */
object RentPay {
    data class Route(val id: String, val name: String, val payOp: String, val to: String, val toName: String, val ussd: String, val replies: String)

    private val exec = Executors.newSingleThreadExecutor()

    /** After the USSD: wait for the wallet's SMS that the money was sent to the owner's number. */
    private class Watch(val to: String, val amount: Double, val since: Long, val done: (String) -> Unit)
    @Volatile private var watch: Watch? = null

    /** Every incoming SMS passes here (SmsReceiver). */
    fun onSms(ctx: Context, address: String, body: String) {
        val w = watch ?: return
        if (System.currentTimeMillis() - w.since > 5 * 60_000L) { watch = null; return }
        if (!Incoming.isSentSms(ctx, address, body)) return
        val digits = body.filter { it.isDigit() }
        if (!digits.contains(w.to.takeLast(7))) return
        // the amount must be in the SMS too ($1, 1.00, 1.5 …)
        val amts = Regex("(\\d+(?:[.,]\\d{1,2})?)").findAll(body).mapNotNull { it.value.replace(',', '.').toDoubleOrNull() }.toList()
        if (amts.none { kotlin.math.abs(it - w.amount) < 0.005 }) return
        watch = null
        android.os.Handler(android.os.Looper.getMainLooper()).post { w.done(body) }
    }

    fun info(p: Prefs): JSONObject? = try { p.rentPayJson.takeIf { it.isNotBlank() }?.let { JSONObject(it) } } catch (_: Exception) { null }

    /** Ways to pay that this phone can use (it has a SIM of that wallet). */
    fun routes(act: Activity, p: Prefs): List<Route> {
        val arr = info(p)?.optJSONArray("routes") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            Route(it.optString("id"), it.optString("name"), it.optString("payOp"), it.optString("to"), it.optString("toName"), it.optString("ussd"), it.optString("replies"))
        }.filter { SimHelper.slotFor(act, it.payOp, -1) != null || (BuildConfig.DEBUG && p.token == "demo") }
    }

    /** Home / lock screen: the "Pay rent" card when rent is due, or the "waiting for the owner" card. */
    fun card(act: MainActivity, col: LinearLayout, p: Prefs, locked: Boolean): Boolean {
        val i = info(p) ?: return false
        val pend = i.optJSONObject("pending")
        if (pend != null) {
            val c = col.card(bg = alpha(C.WARNING, if (C.dark) 34 else 22))
            c.setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(14))
            c.text("⏳ Rent $" + fmt(pend.optDouble("amount")) + " sent — waiting for the owner", 15f, bold = true, color = C.WARNING)
            val until = pend.optLong("until")
            c.text((if (until > 0) "Open until " + DateFormat.format("d MMM, HH:mm", until) + ". " else "") +
                "The full period is added when the owner confirms. Ref " + pend.optString("ref"), 12.5f, color = C.MUTED)
            return true
        }
        if (!BuildConfig.PAY_RENT) return false   // Home shows its plain "rental expires" notice instead
        val left = License.daysLeft(p)
        if (!locked && !(p.licenseExpires > 0 && left <= 7)) return false
        val amount = i.optDouble("amount", 0.0)
        val rs = routes(act, p)
        if (amount <= 0 || rs.isEmpty()) return false
        val c = col.card(bg = alpha(C.DANGER, if (C.dark) 30 else 16))
        c.setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(12))
        c.text(if (locked) "⛔ Rent has run out" else if (left <= 0) "⏳ Rent is due today" else "⏳ Rent due in $left day" + (if (left == 1) "" else "s"), 16f, bold = true, color = C.DANGER)
        val cyc = i.optInt("cycle", 1)
        c.text("$" + fmt(amount) + (if (cyc == 1) " / month" else " / $cyc months") +
            (if (p.licenseExpires > 0) " · active until " + DateFormat.format("d MMM", p.licenseExpires) else ""), 13f, color = C.MUTED)
        c.button("💳  Pay rent $" + fmt(amount)) { sheet(act, p, amount, rs) }
        return true
    }

    /** Lock screen (rent ended): the amount and a big "Pay rent" button — pay right here. */
    fun lockPay(act: MainActivity, col: LinearLayout, p: Prefs) {
        val i = info(p)
        val pend = i?.optJSONObject("pending")
        if (pend != null) { card(act, col, p, locked = true); return }
        val amount = i?.optDouble("amount", 0.0) ?: 0.0
        if (!BuildConfig.PAY_RENT) {
            val c = col.card()
            c.setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(14))
            c.text((if (amount > 0) "Rent to pay: $" + fmt(amount) + ". " else "") + "Pay XIRMO DATA directly. The app opens after the owner confirms.", 14f, bold = true)
            return
        }
        val rs = routes(act, p)
        if (i == null || amount <= 0 || rs.isEmpty()) {
            val all = i?.optJSONArray("routes")
            val ops = if (all == null) "" else (0 until all.length()).joinToString(", ") { all.optJSONObject(it).optString("payOp") }
            val c = col.card(bg = alpha(C.WARNING, if (C.dark) 30 else 18))
            c.setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(14))
            c.text(if (amount > 0 && ops.isNotBlank()) "Pay rent: this phone has no SIM for the ways to pay ($ops)."
                else "Pay rent is not ready yet. Tap Try again in a moment.", 13.5f, bold = true, color = C.WARNING)
            return
        }
        val cyc = i.optInt("cycle", 1)
        val box = col.card()
        box.setPadding(act.dp(18), act.dp(16), act.dp(18), act.dp(16))
        box.text("Rent to pay", 13f, color = C.MUTED).gravity = android.view.Gravity.CENTER
        box.text("$" + fmt(amount), 34f, bold = true).gravity = android.view.Gravity.CENTER
        box.text((if (cyc == 1) "1 month" else "$cyc months") + "  ·  " + rs.joinToString(" / ") { it.name }, 13f, color = C.MUTED).gravity = android.view.Gravity.CENTER
        box.button("💳  Pay rent $" + fmt(amount), R.drawable.ic_send) { sheet(act, p, amount, rs) }
        box.text("Opens again at once after paying.", 12.5f, color = C.MUTED).apply { gravity = android.view.Gravity.CENTER; setPadding(0, act.dp(8), 0, 0) }
    }

    /**
     * Phone notification: 7, 3 and 1 day before the rent ends, and when it has ended (sending stopped).
     * Each step once per end date. Called from the sync loop (also works without internet).
     */
    fun remind(ctx: Context) {
        val p = Prefs(ctx)
        if (p.licenseExpires <= 0L || p.userRole == "superadmin" || (!p.loggedIn && p.deviceKey.isBlank())) return
        val left = License.daysLeft(p)
        val ended = License.state(p) == License.State.EXPIRED && p.removedMsg.isBlank()
        val level = when { ended -> 0; left <= 1 -> 1; left <= 3 -> 3; left <= 7 -> 7; else -> return }
        val sp = ctx.getSharedPreferences("rentNotif", Context.MODE_PRIVATE)
        val key = "${p.licenseExpires}:$level"
        if (sp.getString("last", "") == key) return
        sp.edit().putString("last", key).apply()
        val amt = info(p)?.optDouble("amount", 0.0) ?: 0.0
        val pay = if (!BuildConfig.PAY_RENT) "Pay XIRMO DATA directly." else if (amt > 0) "Open the app → Pay rent $" + fmt(amt) + "." else "Pay the rent to keep the app working."
        if (level == 0) Notif.rent(ctx, "⛔ Rent ended — bundles are NOT being sent",
            "Payments now go to the Waiting list. $pay The app starts sending again as soon as it is paid.", true)
        else Notif.rent(ctx, "⏳ Rent ends " + (if (left <= 1) "tomorrow" else "in $left days"),
            "Active until " + DateFormat.format("d MMM", p.licenseExpires) + ". After that the app stops sending bundles. $pay", level == 1)
    }

    /** DEBUG screenshots only. */
    fun demo(act: MainActivity, what: String) {
        if (!BuildConfig.DEBUG) return
        val p = Prefs(act); val now = System.currentTimeMillis()
        p.licenseExpires = if (what == "rentlock") now - 86_400_000L else now + 2 * 86_400_000L
        if (what == "rentlock") { p.licenseBlocked = true; p.licenseMsg = "The rental has expired." }
        p.rentPayJson = JSONObject().put("amount", 10.0).put("cycle", 1).put("routes", org.json.JSONArray()
            .put(JSONObject().put("id", "evc-jeeb").put("name", "EVC Plus → Jeeb").put("payOp", "Hormuud").put("to", "688014498").put("toName", "XIRMO DATA SERVICE").put("ussd", "*712*{to}*{amount}#").put("replies", "{pin}|1"))
            .put(JSONObject().put("id", "mycash").put("name", "MyCash → MyCash").put("payOp", "Amtel").put("to", "716123456").put("toName", "XIRMO DATA SERVICE").put("ussd", "*888*{to}*{amount}#").put("replies", "{pin}")))
            .apply { if (what == "rentwait") put("pending", JSONObject().put("amount", 10.0).put("ref", "EVC-88213457").put("until", now + 47 * 3600_000L)) }
            .toString()
    }
    fun openSheet(act: MainActivity) { val p = Prefs(act); val i = info(p) ?: return; sheet(act, p, i.optDouble("amount"), routes(act, p)) }

    private fun sheet(act: MainActivity, p: Prefs, amount: Double, rs: List<Route>) {
        if (!BuildConfig.PAY_RENT) return   // the only way to QueueManager.startRent
        val f = FormSheet(act, "Pay rent", "Sent from this phone with the saved PIN", R.drawable.ic_money)
        val pick: () -> Int = if (rs.size > 1) { f.section("PAY WITH"); f.chips(rs.map { it.name }, 0) } else { { 0 } }
        val first = rs[0]
        val i = info(p)
        val cyc = i?.optInt("cycle", 1) ?: 1
        f.info("To  ${first.toName.ifBlank { "XIRMO DATA" }}\n" + rs.joinToString("\n") { "${it.name}:  ${it.to}" } +
            "\nAmount  $${fmt(amount)}  (${if (cyc == 1) "1 month" else "$cyc months"})", C.PRIMARY, bold = true)
        f.info("🔒 The PIN is used on this phone only. The company opens at once for a short time; the full period is added when the owner confirms the money.", C.MUTED)
        f.actions("Pay $" + fmt(amount) + " now", R.drawable.ic_send, onPrimary = {
            val r = rs.getOrNull(pick()) ?: first
            val why = QueueManager.startRent(act, r.ussd, r.replies, r.payOp, r.to, amount) { ok, reply, steps ->
                if (!ok) fail(act, reply) else waitSms(act, p, r, amount, reply, steps)
            }
            if (why != null) { f.error(why); false } else true
        })
        f.show()
    }

    /** The USSD ended without an error → only the wallet's SMS proves the money left. Wait up to 2 minutes. */
    private fun waitSms(act: MainActivity, p: Prefs, r: Route, amount: Double, reply: String, steps: String) {
        if (act.isFinishing) return
        val dlg = MaterialAlertDialogBuilder(act).setTitle("Checking the payment…")
            .setMessage("Waiting for the SMS from ${r.name.substringBefore(" →")} that $" + fmt(amount) + " was sent to ${r.to}.").setCancelable(false).show()
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val timeout = Runnable {
            if (watch == null) return@Runnable
            watch = null
            try { dlg.dismiss() } catch (_: Exception) {}
            if (act.isFinishing) return@Runnable
            MaterialAlertDialogBuilder(act).setTitle("Rent not paid")
                .setMessage("No SMS came from the wallet saying $" + fmt(amount) + " was sent to ${r.to}, so nothing was recorded.\n\n" +
                    "Check the balance on this SIM and try again. If the money did leave, show the wallet SMS to the owner.\n\nLast reply: " + reply.ifBlank { "—" })
                .setPositiveButton("OK", null).show()
        }
        watch = Watch(r.to, amount, System.currentTimeMillis()) { sms ->
            h.removeCallbacks(timeout)
            try { dlg.dismiss() } catch (_: Exception) {}
            report(act, p, r, amount, sms, "USSD: $reply\n$steps")
        }
        h.postDelayed(timeout, 120_000L)
    }

    private fun fail(act: MainActivity, reply: String) {
        if (act.isFinishing) return
        MaterialAlertDialogBuilder(act).setTitle("Rent not paid")
            .setMessage("The wallet did not confirm the payment.\n\n" + reply.ifBlank { "No reply" } + "\n\nCheck your balance and try again.")
            .setPositiveButton("OK", null).show()
    }

    /** The wallet said OK → tell the portal (it opens the company for a short time). */
    private fun report(act: MainActivity, p: Prefs, r: Route, amount: Double, reply: String, steps: String) {
        val ref = try { Regex(p.txidRegex).find(reply)?.let { m -> m.groupValues.getOrNull(1)?.ifBlank { null } ?: m.value } } catch (_: Exception) { null } ?: ""
        exec.execute {
            val res = try {
                Api.post(p.serverUrl, JSONObject().put("action", "rentPaid").put("token", p.token).put("deviceKey", p.deviceKey).put("device", p.deviceId)
                    .put("route", r.id).put("amount", amount).put("ref", ref).put("reply", (reply + "\n\n" + steps).take(800)))
            } catch (e: Exception) { JSONObject().put("ok", false).put("message", e.message ?: "No internet") }
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                val ok = res.optBoolean("ok")
                MaterialAlertDialogBuilder(act).setTitle(if (ok) "✅ Rent paid · $" + fmt(amount) else "Paid — portal not reached")
                    .setMessage(if (ok) res.optString("message") + (res.optString("ref").let { if (it.isNotBlank()) "\n\nRef $it" else "" })
                        else "The money was sent, but the portal could not be told (" + res.optString("message") + ").\nShow this to the owner:\n\n" + reply)
                    .setPositiveButton("Done") { _, _ -> SyncManager.syncNow(act); act.refresh() }.show()
            }
        }
    }
}
