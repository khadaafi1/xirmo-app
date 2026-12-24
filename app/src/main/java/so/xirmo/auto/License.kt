package so.xirmo.auto

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import kotlin.math.ceil

internal data class LicenseClock(val serverTime: Long, val elapsed: Long, val boot: Int) {
    fun now(currentElapsed: Long, currentBoot: Int): Long? {
        if (serverTime <= 0 || elapsed < 0 || boot < 0 || boot != currentBoot || currentElapsed < elapsed) return null
        return try { Math.addExact(serverTime, currentElapsed - elapsed) } catch (_: ArithmeticException) { null }
    }

    override fun toString() = "$serverTime:$elapsed:$boot"

    companion object {
        fun parse(value: String): LicenseClock? {
            val parts = value.split(':')
            if (parts.size != 3) return null
            return LicenseClock(parts[0].toLongOrNull() ?: return null,
                parts[1].toLongOrNull() ?: return null, parts[2].toIntOrNull() ?: return null)
        }

        fun fromResponse(serverTime: Long, started: Long, received: Long, boot: Int): LicenseClock? {
            if (serverTime <= 0 || started < 0 || received < started || boot < 0) return null
            return try { LicenseClock(Math.addExact(serverTime, received - started), received, boot) }
            catch (_: ArithmeticException) { null }
        }
    }
}

object License {
    enum class State { OK, EXPIRED, OFFLINE, CLOCK }
    private const val DAY = 86_400_000L

    internal fun evaluate(blocked: Boolean, expires: Long, graceHours: Int, clock: LicenseClock?,
                          elapsed: Long, boot: Int): State {
        if (blocked) return State.EXPIRED
        if (expires <= 0L || clock == null) return State.OFFLINE
        val now = clock.now(elapsed, boot) ?: return State.OFFLINE
        if (now >= expires) return State.EXPIRED
        if (elapsed - clock.elapsed >= graceHours.toLong() * 3_600_000L) return State.OFFLINE
        return State.OK
    }

    fun state(p: Prefs): State {
        if (p.licenseBlocked) return State.EXPIRED
        if (p.licenseTenant.isBlank() && p.userRole != "superadmin") return State.OFFLINE
        return evaluate(false, p.licenseExpires, p.graceHours,
            LicenseClock.parse(p.licenseClock), SystemClock.elapsedRealtime(), p.licenseBootCount)
    }

    fun active(p: Prefs) = state(p) == State.OK
    fun canSend(p: Prefs) = p.licenseTenant.isNotBlank() && active(p)

    fun trustedNow(p: Prefs): Long? =
        LicenseClock.parse(p.licenseClock)?.now(SystemClock.elapsedRealtime(), p.licenseBootCount)

    fun daysLeft(p: Prefs): Int {
        val now = LicenseClock.parse(p.licenseClock)?.now(SystemClock.elapsedRealtime(), p.licenseBootCount) ?: return 0
        return ceil((p.licenseExpires - now) / DAY.toDouble()).toInt()
    }

    fun holdExpired(ctx: Context, p: Prefs) {
        Db.get(ctx).holdExpiredQueue()
        p.licenseGeneration = Math.addExact(p.licenseGeneration, 1)
    }

    fun save(ctx: Context, p: Prefs, lic: JSONObject?, serverTime: Long, ok: Boolean,
             started: Long, received: Long, message: String = "") {
        val clock = LicenseClock.fromResponse(serverTime, started, received, p.licenseBootCount)
        val previousExpiry = p.licenseExpires
        if (clock != null) Db.get(ctx).timestampLegacyQueue(clock.serverTime)
        if (p.licenseTenant.isNotBlank() &&
            (!ok || (clock != null && previousExpiry > 0 && clock.serverTime >= previousExpiry))) {
            holdExpired(ctx, p)
        }
        p.licenseClock = ""
        if (serverTime > 0) p.serverOffset = serverTime - System.currentTimeMillis()
        if (lic != null) {
            p.licenseExpires = lic.optLong("expires", p.licenseExpires)
            p.licenseName = lic.optString("name", p.licenseName)
            p.contact = lic.optString("contact", p.contact)
            p.graceHours = lic.optInt("graceHours", p.graceHours).coerceIn(1, 24 * 30)
        }
        p.licenseBlocked = !ok
        p.licenseMsg = if (!ok) message.ifBlank { lic?.optString("message").orEmpty() }
            else lic?.optString("message").orEmpty()
        p.licenseClock = clock?.toString().orEmpty()
    }

    fun title(s: State) = when (s) {
        State.EXPIRED -> "The app rental has expired"
        State.OFFLINE -> "Connect to the internet"
        State.CLOCK -> "The phone's clock is wrong"
        State.OK -> ""
    }

    fun message(p: Prefs, s: State) = when (s) {
        State.EXPIRED -> p.licenseMsg.ifBlank { "The rental has expired. Pay rent to resume sending bundles." }
        State.OFFLINE -> "Connect to the internet so the rental can be checked, then tap \"Try again\"."
        State.CLOCK -> "The phone's date and time were set back. Turn on \"Automatic date & time\" in Settings."
        State.OK -> ""
    }
}
