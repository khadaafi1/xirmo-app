package so.xirmo.auto

import android.app.Activity
import android.content.Context
import android.text.format.DateFormat
import android.widget.LinearLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Pay rent using an owner-configured route and report a matching operator response.
 */
object RentPay {
    data class Route(val id: String, val name: String, val payOp: String, val to: String, val toName: String, val ussd: String, val replies: String)

    private val exec = Executors.newSingleThreadExecutor()

    internal fun attemptState(ctx: Context, tenant: String): String =
        Prefs(ctx).let { RentAttempts.state(ctx, tenant, it.deviceId, License.trustedNow(it)) }

    internal fun validRoute(r: Route): Boolean =
        r.id.isNotBlank() && r.payOp.isNotBlank() && SomaliPhone.isValid(r.to) &&
            r.ussd.isNotBlank() && Regex("^(?:[0-9*#]|\\{to\\}|\\{amount\\}|\\{amount\\*\\}|\\{pin\\})+$").matches(r.ussd.trim()) &&
            r.replies.split("|").none { it.contains("{pin}") && it.trim() != "{pin}" }

    internal fun claimFields(token: String, deviceKey: String, device: String, route: String, amount: Double): Map<String, Any> =
        mapOf("action" to "rentPaid", "token" to token, "deviceKey" to deviceKey, "device" to device,
            "route" to route, "amount" to amount, "ref" to "", "from" to "", "reply" to "")

    fun info(p: Prefs): JSONObject? = try { p.rentPayJson.takeIf { it.isNotBlank() }?.let { JSONObject(it) } } catch (_: Exception) { null }
    internal fun hasPending(info: JSONObject?): Boolean = info?.has("pending") == true && !info.isNull("pending")
    internal fun configuredOperators(info: JSONObject?): String {
        val routes = info?.optJSONArray("routes") ?: return ""
        return (0 until routes.length()).mapNotNull { routes.optJSONObject(it)?.optString("payOp") }
            .filter { it.isNotBlank() }.joinToString(", ")
    }

    /** Ways to pay that this phone can use (it has a SIM of that wallet). */
    fun routes(act: Activity, p: Prefs): List<Route> {
        val arr = info(p)?.optJSONArray("routes") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            Route(it.optString("id"), it.optString("name"), it.optString("payOp"), it.optString("to"), it.optString("toName"), it.optString("ussd"), it.optString("replies"))
        }.filter { validRoute(it) && (SimHelper.slotFor(act, it.payOp, -1) != null || (BuildConfig.DEBUG && p.token == "demo")) }
    }

    /** Home / lock screen: the "Pay rent" card when rent is due, or the "waiting for the owner" card. */
    fun card(act: MainActivity, col: LinearLayout, p: Prefs, locked: Boolean): Boolean {
        val i = info(p)
        val pend = i?.optJSONObject("pending")
        if (hasPending(i)) {
            val c = col.card(bg = alpha(C.WARNING, if (C.dark) 34 else 22))
            c.setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(14))
            if (pend == null) {
                c.text("Rent claim pending — waiting for the owner", 15f, bold = true, color = C.WARNING)
                c.text("Do not pay again. Ask the owner to check the portal.", 12.5f, color = C.MUTED)
                return true
            }
            c.text("⏳ Rent $" + fmt(pend.optDouble("amount")) + " sent — waiting for the owner", 15f, bold = true, color = C.WARNING)
            val until = pend.optLong("until")
            c.text((if (until > 0) "Portal expiry: " + DateFormat.format("d MMM, HH:mm", until) + ". " else "") +
                "The full period is added when the owner confirms. Ref " + pend.optString("ref"), 12.5f, color = C.MUTED)
            return true
        }
        val attempt = attemptState(act, p.licenseTenant)
        if (attempt.isNotBlank()) {
            val c = col.card(bg = alpha(C.WARNING, if (C.dark) 34 else 22))
            c.setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(14))
            c.text(if (attempt in setOf("paid", "recorded")) "Rent payment marked paid" else "Rent payment needs owner review", 15f, bold = true, color = C.WARNING)
            c.text(when (attempt) {
                "paid" -> "Do not pay again. Ask the owner to record and link this payment in the portal."
                "recorded" -> "Payment recorded. Pay Rent stays disabled until the portal confirms the recording and any pending claim is resolved."
                else -> "Do not pay again. Ask the owner to check the wallet and decide in the portal."
            }, 12.5f, color = C.MUTED)
            return true
        }
        if (i == null) return false
        val left = License.daysLeft(p)
        if (!locked && !(p.licenseExpires > 0 && left <= 7)) return false
        val amount = i.optDouble("amount", 0.0)
        val rs = routes(act, p)
        if (!amount.isFinite() || amount <= 0 || rs.isEmpty()) return false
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
        if (hasPending(i) || attemptState(act, p.licenseTenant).isNotBlank()) { card(act, col, p, locked = true); return }
        val amount = i?.optDouble("amount", 0.0) ?: 0.0
        val rs = routes(act, p)
        if (i == null || !amount.isFinite() || amount <= 0 || rs.isEmpty()) {
            val ops = configuredOperators(i)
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
        box.text("The portal decides whether to open the company after the claim.", 12.5f, color = C.MUTED).apply { gravity = android.view.Gravity.CENTER; setPadding(0, act.dp(8), 0, 0) }
    }

    internal fun reminderLevel(ended: Boolean, expires: Long, now: Long?): Int? {
        if (ended) return 0
        if (expires <= 0L || now == null || now >= expires) return null
        val remaining = expires - now
        val day = 86_400_000L
        return when {
            remaining <= day -> 1
            remaining <= 3 * day -> 3
            remaining <= 7 * day -> 7
            else -> null
        }
    }

    /**
     * Phone notification: 7, 3 and 1 day before the rent ends, and when it has ended (sending stopped).
     * Each step once per end date. Called from the sync loop (also works without internet).
     */
    fun remind(ctx: Context) {
        val p = Prefs(ctx)
        if (p.userRole == "superadmin" || (!p.loggedIn && p.deviceKey.isBlank()) || p.removedMsg.isNotBlank()) return
        val left = License.daysLeft(p)
        val ended = License.state(p) == License.State.EXPIRED
        val level = reminderLevel(ended, p.licenseExpires, License.trustedNow(p)) ?: return
        val sp = ctx.getSharedPreferences("rentNotif", Context.MODE_PRIVATE)
        val key = "${p.licenseTenant}:${p.licenseExpires}:$level"
        if (sp.getString("lastDelivered", "") == key) return
        val amt = info(p)?.optDouble("amount", 0.0) ?: 0.0
        val pay = if (amt > 0) "Open the app → Pay rent $" + fmt(amt) + "." else "Pay the rent to keep the app working."
        val delivered = if (level == 0) Notif.rent(ctx, "⛔ Rent ended — bundles are NOT being sent",
            "Payments now go to the Waiting list. $pay After renewal, the shop must decide whether to resend held payments.", true)
        else Notif.rent(ctx, "⏳ Rent ends " + (if (left <= 1) "within 24 hours" else "in $left days"),
            "Active until " + DateFormat.format("d MMM", p.licenseExpires) + ". After that the app stops sending bundles. $pay", level == 1)
        if (delivered) sp.edit().putString("lastDelivered", key).apply()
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
    fun openSheet(act: MainActivity) {
        val p = Prefs(act); val i = info(p) ?: return; val rs = routes(act, p)
        if (rs.isNotEmpty() && !hasPending(i) && attemptState(act, p.licenseTenant).isEmpty())
            sheet(act, p, i.optDouble("amount"), rs)
    }

    private fun sheet(act: MainActivity, p: Prefs, amount: Double, rs: List<Route>) {
        val f = FormSheet(act, "Pay rent", "Enter the PIN on this phone", R.drawable.ic_money)
        val pick: () -> Int = if (rs.size > 1) { f.section("PAY WITH"); f.chips(rs.map { it.name }, 0) } else { { 0 } }
        val first = rs[0]
        val i = info(p)
        val cyc = i?.optInt("cycle", 1) ?: 1
        f.info("To  ${first.toName.ifBlank { "XIRMO DATA" }}\n" + rs.joinToString("\n") { "${it.name}:  ${it.to}" } +
            "\nAmount  $${fmt(amount)}  (${if (cyc == 1) "1 month" else "$cyc months"})", C.PRIMARY, bold = true)
        f.info("🔒 Enter the PIN in the operator popup. If your chosen route requires it in the code, enter it below instead. The portal decides whether to open the company.", C.MUTED)
        val pin = if (rs.any { it.ussd.contains("{pin}") }) f.field("Wallet PIN (only for routes requiring it in the code)", type = PIN_TYPE).apply {
            isSaveEnabled = false
        } else null
        f.dlg.setOnDismissListener { pin?.text?.clear() }
        f.actions("Pay $" + fmt(amount) + " now", R.drawable.ic_send, onPrimary = { synchronized(SessionGuard) {
            val r = rs.getOrNull(pick()) ?: first
            val tenant = p.licenseTenant
            val token = p.token
            val deviceKey = p.deviceKey
            val serverUrl = p.serverUrl
            val enteredPin = if (r.ussd.contains("{pin}")) pin?.text?.toString().orEmpty() else ""
            val latest = info(p)
            if (tenant.isBlank() || latest == null || hasPending(latest) ||
                !amount.isFinite() || amount <= 0 || latest.optDouble("amount", 0.0) != amount ||
                routes(act, p).none { it == r } || attemptState(act, tenant).isNotBlank()) {
                f.error("Connect to the portal and resolve any existing rent attempt before paying."); false
            } else if (r.ussd.contains("{pin}") && (enteredPin.isBlank() || enteredPin.any { !it.isDigit() })) {
                f.error("Enter the wallet PIN."); false
            } else {
                val now = License.trustedNow(p)
                if (now == null) {
                    f.error("Connect to the portal to check the time before paying.")
                    return@actions false
                }
                val id = try { RentAttempts.begin(act, tenant, p.deviceId, r.id, amount, now) }
                catch (e: IllegalStateException) {
                    android.util.Log.e("RentPay", "Could not save rent payment safeguard", e)
                    f.error("Could not save the payment safeguard. No payment was started.")
                    return@actions false
                }
                pin?.text?.clear()
                val why = QueueManager.startRent(act, r.ussd, r.replies, r.payOp, r.to, amount, enteredPin) { ok ->
                    if (!ok) {
                        RentAttempts.finish(act, tenant, id, "uncertain")
                        SyncManager.syncSoon(act)
                        fail(act)
                    } else report(act, p, tenant, token, deviceKey, serverUrl, r, amount, id)
                }
                if (why != null) {
                    try {
                        RentAttempts.finish(act, tenant, id, "cancelled")
                        f.error(why)
                    } catch (e: IllegalStateException) {
                        android.util.Log.e("RentPay", "Could not clear the unused rent safeguard", e)
                        f.error("$why. The payment safeguard could not be cleared; contact the owner.")
                    }
                    false
                } else true
            }
        } })
        f.show()
    }

    private fun fail(act: MainActivity) {
        if (act.isFinishing) return
        MaterialAlertDialogBuilder(act).setTitle("Rent payment not confirmed")
            .setMessage("The operator reply did not match a supported payment confirmation. The money may still have been sent. Do not pay again; ask the owner to check the wallet and portal records.")
            .setPositiveButton("OK") { _, _ -> act.refresh() }.show()
    }

    private fun report(act: MainActivity, p: Prefs, tenant: String, token: String, deviceKey: String,
                       serverUrl: String, r: Route, amount: Double, id: String) {
        exec.execute {
            val sessionMatches = synchronized(SessionGuard) {
                p.licenseTenant == tenant && p.token == token && p.deviceKey == deviceKey && p.serverUrl == serverUrl
            }
            val res = if (!sessionMatches) JSONObject().put("ok", false).put("message", "The phone session changed.")
            else try {
                Api.post(serverUrl, JSONObject(claimFields(token, deviceKey, p.deviceId, r.id, amount)))
            } catch (e: java.io.IOException) { JSONObject().put("ok", false).put("message", "The portal response was not received.") }
            val serverRef = res.opt("ref") as? String
            val accepted = res.optBoolean("ok") && res.opt("opened") is Boolean &&
                serverRef != null && serverRef.startsWith("APP-") && serverRef.length in 5..80
            val recorded = RentAttempts.finish(act, tenant, id, if (accepted) "accepted" else "uncertain") && accepted
            val error = res.optString("error")
            val sessionReset = if (error == "auth" || error == "removed") synchronized(SessionGuard) {
                if (p.token != token || p.deviceKey != deviceKey || p.licenseTenant != tenant) false
                else {
                    if (error == "removed") p.removePhone(res.optString("message", "This phone was removed in the portal."))
                    else {
                        p.phoneSessionInvalid = true
                        if (WalletProtocol.ENABLED) p.walletTenantId = ""
                        p.logout()
                        p.deviceKey = ""
                    }
                    true
                }
            } else false
            if (sessionReset) {
                Notif.loginNeeded(act, phoneStopped = true)
                act.runOnUiThread { (act.application as XirmoApp).showLoginIfNeeded() }
            }
            SyncManager.syncNow(act)
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                val message = if (recorded) {
                    (if (res.optBoolean("opened")) "The portal temporarily opened the company." else "The portal did not temporarily open the company.") +
                        "\n\n" + res.optString("message") + "\n\nThe owner must verify the payment."
                } else {
                    "The payment or portal claim is uncertain. Do not pay again. Ask the owner to check the wallet and portal records.\n\n" +
                        res.optString("message", "The portal response was not received.")
                }
                MaterialAlertDialogBuilder(act).setTitle(if (recorded) "Rent claim sent" else "Rent needs owner review")
                    .setMessage(message).setPositiveButton("Done") { _, _ -> act.refresh() }.show()
            }
        }
    }
}
