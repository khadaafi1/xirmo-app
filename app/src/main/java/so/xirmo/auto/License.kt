package so.xirmo.auto

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.util.concurrent.FutureTask
import kotlin.math.ceil

internal data class LicenseClock(val serverTime: Long, val elapsed: Long, val boot: Int) {
    fun now(elapsedNow: Long, bootNow: Int): Long? {
        if (serverTime <= 0 || elapsed < 0 || boot < 0 || boot != bootNow || elapsedNow < elapsed) return null
        return try { Math.addExact(serverTime, elapsedNow - elapsed) } catch (_: ArithmeticException) { null }
    }

    override fun toString() = "$serverTime:$elapsed:$boot"

    companion object {
        fun parse(value: String): LicenseClock? {
            val parts = value.split(':')
            if (parts.size != 3) return null
            return LicenseClock(parts[0].toLongOrNull() ?: return null,
                parts[1].toLongOrNull() ?: return null, parts[2].toIntOrNull() ?: return null)
        }
    }
}

object License {
    enum class State { OK, EXPIRED, OFFLINE, CLOCK }

    private const val DAY = 86_400_000L
    private val main = Handler(Looper.getMainLooper())

    private data class Snapshot(
        val expires: Long, val blocked: Boolean, val message: String, val name: String,
        val contact: String, val grace: Int, val offset: Long, val clock: String,
        val tenant: String, val lastExpires: Long, val contactBoot: Int, val contactElapsed: Long,
        val authBinding: String
    )

    private fun snapshot(p: Prefs): Snapshot {
        val v = p.licenseSnapshot()
        return Snapshot(v["licExp"] as? Long ?: 0L, v["licBlocked"] as? Boolean ?: false,
            v["licMsg"] as? String ?: "", v["licName"] as? String ?: "",
            v["contact"] as? String ?: "", v["grace"] as? Int ?: 72,
            v["srvOff"] as? Long ?: 0L, v["licClock"] as? String ?: "",
            v["licTenant"] as? String ?: "", v["licLastExpires"] as? Long ?: 0L,
            v["licContactBoot"] as? Int ?: -1, v["licContactElapsed"] as? Long ?: 0L,
            v["licAuth"] as? String ?: "")
    }

    private fun boot(p: Prefs): Int =
        Settings.Global.getInt(p.appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)

    internal fun evaluate(blocked: Boolean, expires: Long, grace: Int, clock: LicenseClock?,
                          elapsed: Long, boot: Int, contactBoot: Int = -1, contactElapsed: Long = 0L): State {
        if (blocked) return State.EXPIRED
        val now = clock?.now(elapsed, boot) ?: return State.OFFLINE
        if (expires <= 0L) return State.OFFLINE
        if (now >= expires) return State.EXPIRED
        val lastContact = if (contactBoot == boot && contactElapsed in clock.elapsed..elapsed) contactElapsed else clock.elapsed
        if (elapsed - lastContact > maxOf(grace, 24).toLong() * 3_600_000L) return State.OFFLINE
        return State.OK
    }

    /** 2.9.4-b167 rule, used while EXPIRY_STOP is off. */
    private fun baseState(p: Prefs): State {
        val now = System.currentTimeMillis()
        if (p.licenseBlocked) return State.EXPIRED
        if (p.licenseExpires <= 0L) return State.OFFLINE
        val lastCheck = maxOf(p.lastSyncOk, p.loginAt)
        if (lastCheck > 0 && now < lastCheck - 10 * 60_000L) return State.CLOCK
        if (now + p.serverOffset >= p.licenseExpires) return State.EXPIRED
        // any answer from the portal counts as "online": a portal-side error must never lock a working phone
        val alive = maxOf(lastCheck, p.lastContact)
        if (now - alive > maxOf(p.graceHours, 24) * 3_600_000L) return State.OFFLINE
        return State.OK
    }

    fun state(p: Prefs): State {
        if (!BuildConfig.EXPIRY_STOP) return baseState(p)
        val s = snapshot(p)
        if (!s.blocked && s.authBinding != p.authBinding()) return State.OFFLINE
        return evaluate(s.blocked, s.expires, s.grace, LicenseClock.parse(s.clock),
            SystemClock.elapsedRealtime(), boot(p), s.contactBoot, s.contactElapsed)
    }

    fun active(p: Prefs): Boolean {
        val s = state(p)
        if (!BuildConfig.EXPIRY_STOP) return s == State.OK
        val app = p.appContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            holdUnknownLegacy(p)
            if (Db.get(app).holdInterruptedExpiredRetries(QueueManager.current?.txnId) > 0) SyncManager.syncSoon(app)
            if (s == State.EXPIRED) hold(p)
        } else if (s == State.EXPIRED) {
            main.post { if (state(p) == State.EXPIRED) hold(p) }
        }
        return s == State.OK
    }

    private fun holdUnknownLegacy(p: Prefs) {
        if (!BuildConfig.EXPIRY_STOP) return
        val db = Db.get(p.appContext)
        if (db.holdUnknownLegacyQueue(QueueManager.current?.txnId) > 0) {
            SyncManager.syncSoon(p.appContext)
            android.util.Log.e("License", "Pre-upgrade sends retained in Waiting: original company is unknown")
            Notif.waiting(p.appContext, "Pre-upgrade sends need company verification. Check the Waiting list.")
        }
    }

    private fun hold(p: Prefs) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!BuildConfig.EXPIRY_STOP) return
        holdUnknownLegacy(p)
        val db = Db.get(p.appContext)
        val unknownBefore = db.countUnknownExpiryReports()
        db.rememberSendingAtExpiry()
        if (db.holdExpiredQueue(QueueManager.current?.txnId) > 0) SyncManager.syncSoon(p.appContext)
        if (db.countUnknownExpiryReports() > unknownBefore) {
            android.util.Log.e("License", "Expiry reports retained: original company is unknown")
            Notif.waiting(p.appContext, "Some expired send reports need company verification. Contact the owner.")
        }
    }

    fun daysLeft(p: Prefs): Int {
        if (!BuildConfig.EXPIRY_STOP)
            return ceil((p.licenseExpires - (System.currentTimeMillis() + p.serverOffset)) / DAY.toDouble()).toInt()
        val s = snapshot(p)
        val now = LicenseClock.parse(s.clock)?.now(SystemClock.elapsedRealtime(), boot(p)) ?: return 0
        return ceil((s.expires - now) / DAY.toDouble()).toInt()
    }

    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(block)
        check(main.post(task)) { "Could not schedule license update" }
        return task.get()
    }

    /**
     * Call BEFORE a portal answer can unlock the app. Bundles and refunds older than 6 hours go to Waiting, like payments
     * that arrived while locked. While locked the queue can't run, and this is on its thread, so none can slip out.
     */
    internal fun holdOldQueue(p: Prefs): Int = onMain {
        if (BuildConfig.EXPIRY_STOP || state(p) == State.OK) return@onMain 0
        val db = Db.get(p.appContext)
        val now = System.currentTimeMillis()
        // a time in the future means the phone's clock was wrong: the age is unknown, so the shop decides
        val recent = now - 6 * 3_600_000L..now + 10 * 60_000L
        val old = db.txns(Status.QUEUED, Int.MAX_VALUE).filter { it.created !in recent }
        old.forEach {
            db.update(it.id, Status.WAITING, "⏳ Over 6 hours old when the app opened again — not sent automatically. " +
                (if (it.note.contains("↻ Retried")) "The first attempt may have been sent. " else "") + "Check, then send or reject.")
        }
        if (old.isNotEmpty()) Notif.waiting(p.appContext, "${old.size} old queued bundles were not sent — check the Waiting list")
        // a refund's age counts from when it was ordered (updated), not from the payment
        val refunds = db.txns(Status.REFUND_QUEUED, Int.MAX_VALUE).filter { it.updated !in recent }
        refunds.forEach {
            db.update(it.id, Status.WAITING, "↩ Refund NOT sent — it was ordered over 6 hours before the app opened again. " +
                "Check that the customer has not been paid back already, then Refund again or reject.")
        }
        if (refunds.isNotEmpty()) Notif.waiting(p.appContext, "${refunds.size} old refunds were not sent — check the Waiting list")
        old.size + refunds.size
    }

    internal fun prepareForSync(p: Prefs) = onMain { holdUnknownLegacy(p) }

    private fun store(p: Prefs, old: Snapshot, lic: JSONObject?, serverTime: Long, ok: Boolean,
                      message: String, clock: String, tenant: String, lastExpires: Long, tenantVerified: Boolean,
                      authBinding: String) {
        p.saveLicenseSnapshot(
            lic?.optLong("expires", old.expires) ?: old.expires, !ok,
            if (ok) "" else message.ifBlank { lic?.optString("message") ?: "" },
            lic?.optString("name", old.name) ?: old.name,
            lic?.optString("contact", old.contact) ?: old.contact,
            (lic?.optInt("graceHours", old.grace) ?: old.grace).coerceIn(1, 24 * 30),
            if (serverTime > 0) serverTime - System.currentTimeMillis() else old.offset,
            clock, tenant, lastExpires, tenantVerified, authBinding
        )
    }

    /** Login does not establish a trusted clock; the first sync does. */
    fun save(p: Prefs, lic: JSONObject?, serverTime: Long, ok: Boolean, message: String = "") = onMain {
        synchronized(Prefs.authLock) {
            val old = snapshot(p)
            store(p, old, lic, serverTime, ok, message, "", old.tenant,
                old.lastExpires.takeIf { it > 0 } ?: old.expires, false, "")
            Db.get(p.appContext).setExpiryTenant("", p.authBinding())
        }
    }

    internal fun saveSync(p: Prefs, lic: JSONObject?, serverTime: Long, ok: Boolean,
                          message: String, tenant: String, receivedElapsed: Long, receivedBoot: Int,
                          requestElapsed: Long = receivedElapsed, authBinding: String = p.authBinding()) = onMain {
        synchronized(Prefs.authLock) {
            check(p.authBinding() == authBinding) { "The account changed during the license check" }
            val old = snapshot(p)
            if (!ok) {
                store(p, old, null, 0, false, message, old.clock, old.tenant, old.lastExpires,
                    p.licenseTenantVerified, old.authBinding)
            }
            val changedTenant = old.tenant.isNotBlank() && tenant.isNotBlank() && tenant != old.tenant
            val previousExpiry = if (old.lastExpires > 0) old.lastExpires else old.expires
            val lapsed = !changedTenant && previousExpiry > 0 && serverTime > 0 && serverTime >= previousExpiry
            val needsHold = BuildConfig.EXPIRY_STOP && (changedTenant || !ok || lapsed || state(p) == State.EXPIRED)
            if (needsHold && ok) store(p, old, null, 0, false, "Awaiting expiry reconciliation", old.clock,
                old.tenant, old.lastExpires, p.licenseTenantVerified, old.authBinding)
            require(!BuildConfig.EXPIRY_STOP || tenant.isNotBlank() || p.userRole == "superadmin") { "Portal response is missing tenantId" }
            Db.get(p.appContext).setExpiryTenant(tenant, authBinding,
                assignUnknown = !changedTenant || old.authBinding != authBinding)
            holdUnknownLegacy(p)
            Db.get(p.appContext).timestampLegacyQueue(serverTime)
            if (needsHold) hold(p)
            val clock = if (serverTime > 0 && receivedBoot >= 0 && receivedBoot == boot(p) && requestElapsed <= receivedElapsed) {
                try { LicenseClock(Math.addExact(serverTime, receivedElapsed - requestElapsed), receivedElapsed, receivedBoot).toString() }
                catch (_: ArithmeticException) { "" }
            } else ""
            val expires = lic?.optLong("expires", old.expires) ?: old.expires
            store(p, old, lic, serverTime, ok, message, clock, tenant, expires, true, authBinding)
        }
    }

    fun title(s: State) = when (s) {
        State.EXPIRED -> "The app rental has expired"
        State.OFFLINE -> "Connect to the internet"
        State.CLOCK -> "The phone's clock is wrong"
        State.OK -> ""
    }

    fun message(p: Prefs, s: State) = when (s) {
        State.EXPIRED -> p.licenseMsg.ifBlank { "Renew the yearly rental so the app works again." }
        State.OFFLINE -> (if (BuildConfig.EXPIRY_STOP) "" else "The app can't run more than ${p.graceHours} hours without internet. ") +
            "Connect to the internet so the rental can be checked, then tap \"Try again\"."
        State.CLOCK -> "The phone's date and time were set back. Turn on \"Automatic date & time\" in Settings."
        State.OK -> ""
    }
}
