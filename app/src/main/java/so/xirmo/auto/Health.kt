package so.xirmo.auto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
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

    private fun a11ySwitchedOn(ctx: Context) =
        (Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("${ctx.packageName}/")

    /** Really running, not only switched on. Android needs a few seconds to start it with the app. */
    fun a11yOn(ctx: Context): Boolean = QueueManager.serviceAlive ||
        (a11ySwitchedOn(ctx) && SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < 15_000L)

    fun check(ctx: Context): List<Item> {
        val p = Prefs(ctx)
        val sends = p.deviceRole != "receive"
        val receives = p.deviceRole != "send"
        val out = mutableListOf<Item>()
        if (receives) granted(ctx, Manifest.permission.RECEIVE_SMS).let {
            out.add(Item("sms", "SMS permission", if (it) "Payments are read from SMS" else "Off — payments can't be read", it, true)) }
        if (receives) MissedSms.allowed(ctx).let {
            out.add(Item("missed", "Missed payment SMS", if (it) "Found after an update and put in Waiting" else "Off — a payment SMS that arrives during an update can be missed", it, false)) }
        if (sends) a11yOn(ctx).let {
            out.add(Item("ussd", "USSD service (Accessibility)", when { it -> "On — bundles are sent automatically"
                a11ySwitchedOn(ctx) -> "Switched on but not running — turn it off and on again"; else -> "Off — bundles can't be sent" }, it, true)) }
        if (sends) granted(ctx, Manifest.permission.CALL_PHONE).let {
            out.add(Item("calls", "Phone calls (USSD)", if (it) "Allowed" else "Not allowed — USSD can't be dialled", it, true)) }
        val phoneState = granted(ctx, Manifest.permission.READ_PHONE_STATE)
        val sims = if (phoneState) SimHelper.sims(ctx) else emptyList()
        out.add(Item("sim", "SIM cards",
            when { !phoneState -> "Permission needed to see the SIMs"; sims.isEmpty() -> "No SIM card found"
                   else -> sims.joinToString(" • ") { "SIM ${it.slot + 1} · ${it.carrier.ifBlank { it.display }}" } },
            phoneState && sims.isNotEmpty(), true))
        val ago = if (p.lastSyncOk > 0) System.currentTimeMillis() - p.lastSyncOk else Long.MAX_VALUE
        out.add(Item("portal", "Portal connection",
            when { p.lastSyncOk == 0L -> "Not synced yet"; ago < 15 * 60_000 -> "Synced " + agoText(ago)
                   else -> "Last sync " + agoText(ago) + (if (p.lastSyncError.isNotBlank()) " — ${p.lastSyncError.take(60)}" else "") },
            ago < 15 * 60_000, true))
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

    /** {key: 1/0} — portal-ka ayaa loo diraa (Phones → setup check). Portal-ka laftiisa lama hubiyo halkan (sync-ga ayaa socda). */
    fun report(ctx: Context): JSONObject {
        val o = JSONObject()
        try { check(ctx).filter { it.key != "portal" && it.key != "missed" }.forEach { o.put(it.key, if (it.ok) 1 else 0) } } catch (_: Exception) {}
        return o
    }
}
