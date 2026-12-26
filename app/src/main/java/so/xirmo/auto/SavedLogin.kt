package so.xirmo.auto

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import org.json.JSONObject

/** Rules for "Log in with fingerprint" (Prefs.savedLogin = username + "\n" + password). */
object SavedLogin {
    const val AUTH = BIOMETRIC_STRONG

    fun strongReady(ctx: Context) = try {
        BiometricManager.from(ctx).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: Exception) { false }

    /** Can a login be saved on this phone at all? */
    fun allowed(p: Prefs, strong: Boolean) = strong && p.appLock

    /** Show the fingerprint button on the login screen? */
    fun offered(p: Prefs, strong: Boolean) = allowed(p, strong) && p.savedLogin.contains('\n')

    /** After a successful login: keep this user's login, or delete whatever was saved before. */
    fun afterLogin(p: Prefs, strong: Boolean, remember: Boolean, user: String, pass: String) {
        p.savedLogin = if (remember && allowed(p, strong)) user + "\n" + pass else ""
    }

    /** The portal said no. Delete the saved login if it is the one that was refused, unless the portal only asked to try later. */
    fun afterRefusal(p: Prefs, res: JSONObject, user: String, pass: String) {
        if (p.savedLogin == user + "\n" + pass && !tryLater(res)) p.savedLogin = ""
    }

    private fun tryLater(res: JSONObject) = res.optBoolean("retryLater") || res.optString("error") == "maintenance" ||
        res.optString("message").let { it.startsWith("Too many", true) || it == "Database error" }

    /** Older versions saved a login without App lock: delete it. */
    fun tidy(p: Prefs) { if (!p.appLock && p.savedLogin.isNotEmpty()) p.savedLogin = "" }
}
