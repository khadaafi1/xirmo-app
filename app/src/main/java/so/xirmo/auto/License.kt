package so.xirmo.auto

import org.json.JSONObject
import kotlin.math.ceil

/**
 * Rukhsadda (kirada sanadka). App-ku wuu xirmaa haddii:
 *  - kiradu dhacday ama shirkadda la joojiyay (server-ka ayaa sheegay)
 *  - internet la'aan ka badan graceHours (72 saacadood) — si internet-ka loo gooyo looga baxsado kirada
 *  - saacadda taleefanka dib loo celiyay (clock)
 */
object License {
    enum class State { OK, EXPIRED, OFFLINE, CLOCK }

    private const val DAY = 86_400_000L

    fun state(p: Prefs): State {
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

    fun active(p: Prefs) = state(p) == State.OK

    fun daysLeft(p: Prefs): Int =
        ceil((p.licenseExpires - (System.currentTimeMillis() + p.serverOffset)) / DAY.toDouble()).toInt()

    /** Jawaabta server-ka (login/sync) → kaydi. */
    fun save(p: Prefs, lic: JSONObject?, serverTime: Long, ok: Boolean, message: String = "") {
        if (serverTime > 0) p.serverOffset = serverTime - System.currentTimeMillis()
        if (lic != null) {
            p.licenseExpires = lic.optLong("expires", p.licenseExpires)
            p.licenseName = lic.optString("name", p.licenseName)
            p.contact = lic.optString("contact", p.contact)
            p.graceHours = lic.optInt("graceHours", p.graceHours).coerceIn(1, 24 * 30)
        }
        p.licenseBlocked = !ok
        p.licenseMsg = if (ok) "" else message.ifBlank { lic?.optString("message") ?: "" }
    }

    fun title(s: State) = when (s) {
        State.EXPIRED -> "The app rental has expired"
        State.OFFLINE -> "Connect to the internet"
        State.CLOCK -> "The phone's clock is wrong"
        State.OK -> ""
    }

    fun message(p: Prefs, s: State) = when (s) {
        State.EXPIRED -> p.licenseMsg.ifBlank { "Renew the yearly rental so the app works again." }
        State.OFFLINE -> "The app can't run more than ${p.graceHours} hours without internet. Connect to the internet so the rental can be checked, then tap \"Try again\"."
        State.CLOCK -> "The phone's date and time were set back. Turn on \"Automatic date & time\" in Settings."
        State.OK -> ""
    }
}
