package so.xirmo.auto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Setup check: wax kasta oo app-ku u baahan yahay si xirmooyinka loo diro (ogolaansho, USSD service, SIM, portal…).
 * Waxaa isticmaala bogga Setup check, banner-ka dashboard-ka iyo sync-ga (portal → Phones).
 */
object Health {
    data class Item(val key: String, val title: String, val detail: String, val ok: Boolean, val required: Boolean)

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    internal fun portalStatus(lastSync: Long, error: String, now: Long): Pair<String, Boolean> {
        val ago = if (lastSync > 0) (now - lastSync).coerceAtLeast(0L) else Long.MAX_VALUE
        val detail = when {
            error.isNotBlank() -> "Sync needs attention — ${error.take(60)}"
            lastSync == 0L -> "Not synced yet"
            ago < 15 * 60_000 -> "Synced " + agoText(ago)
            else -> "Last sync " + agoText(ago)
        }
        return detail to (error.isBlank() && lastSync > 0 && ago < 15 * 60_000)
    }

    fun a11yOn(ctx: Context): Boolean {
        val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return QueueManager.serviceAlive || s.contains("${ctx.packageName}/")
    }

    fun check(ctx: Context): List<Item> {
        val p = Prefs(ctx)
        val sends = p.deviceRole != "receive"
        val receives = p.deviceRole != "send"
        val out = mutableListOf<Item>()
        if (receives) granted(ctx, Manifest.permission.RECEIVE_SMS).let {
            out.add(Item("sms", "SMS permission", if (it) "Payments are read from SMS" else "Off — payments can't be read", it, true)) }
        if (sends) a11yOn(ctx).let {
            out.add(Item("ussd", "USSD service (Accessibility)", if (it) "On — bundles are sent automatically" else "Off — bundles can't be sent", it, true)) }
        if (sends) granted(ctx, Manifest.permission.CALL_PHONE).let {
            out.add(Item("calls", "Phone calls (USSD)", if (it) "Allowed" else "Not allowed — USSD can't be dialled", it, true)) }
        val phoneState = granted(ctx, Manifest.permission.READ_PHONE_STATE)
        val sims = if (phoneState) SimHelper.sims(ctx) else emptyList()
        out.add(Item("sim", "SIM cards",
            when { !phoneState -> "Permission needed to see the SIMs"; sims.isEmpty() -> "No SIM card found"
                   else -> sims.joinToString(" • ") { "SIM ${it.slot + 1} · ${it.carrier.ifBlank { it.display }}" } },
            phoneState && sims.isNotEmpty(), true))
        val (portalDetail, portalOk) = portalStatus(p.lastSyncOk, p.lastSyncError, System.currentTimeMillis())
        out.add(Item("portal", "Portal connection", portalDetail, portalOk, true))
        val bat = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
        out.add(Item("battery", "Battery optimisation", if (bat) "Off — the app keeps running" else "On — Android may stop the app at night", bat, false))
        if (Build.VERSION.SDK_INT >= 33) granted(ctx, Manifest.permission.POST_NOTIFICATIONS).let {
            out.add(Item("notif", "Notifications", if (it) "Waiting alerts on" else "Off — you won't hear new Waiting payments", it, false)) }
        if (sends) SimHelper.missingPins(ctx, p).let { miss ->
            out.add(Item("pin", "SIM PINs", if (miss.isEmpty()) "Saved on this phone" else "Not set: ${miss.joinToString()} — bundles that need the PIN will fail", miss.isEmpty(), false)) }
        out.add(Item("install", "App updates", if (ctx.packageManager.canRequestPackageInstalls()) "Allowed" else "Allow \"Install unknown apps\" for automatic updates",
            ctx.packageManager.canRequestPackageInstalls(), false))
        return out
    }

    /** Kuwa qasabka ah ee xun (banner-ka dashboard-ka). */
    fun problems(ctx: Context) = try { check(ctx).filter { it.required && !it.ok } } catch (e: Exception) { emptyList() }

    fun alertProblems(ctx: Context): Map<String, String> {
        val p = Prefs(ctx)
        if (!p.phoneActive || p.phoneSessionInvalid) return emptyMap()
        val problems = check(ctx).filter { item ->
            !item.ok && item.key in setOf("ussd", "sim", "portal") &&
                (item.key != "portal" || p.lastSyncOk > 0L ||
                    p.loginAt > 0L && System.currentTimeMillis() - p.loginAt >= 15 * 60_000L)
        }.associate { it.key to "${it.title}: ${it.detail}" }.toMutableMap()
        Balance.lowOps(p).forEach { op -> problems["balance:${op.lowercase()}"] = "$op balance is low — top up" }
        return problems
    }

    /** {key: 1/0} — portal-ka ayaa loo diraa (Phones → setup check). Portal-ka laftiisa lama hubiyo halkan (sync-ga ayaa socda). */
    fun report(ctx: Context): JSONObject {
        val o = JSONObject()
        try { check(ctx).filter { it.key != "portal" }.forEach { o.put(it.key, if (it.ok) 1 else 0) } } catch (_: Exception) {}
        return o
    }
}
