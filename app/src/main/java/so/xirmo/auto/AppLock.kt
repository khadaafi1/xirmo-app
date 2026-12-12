package so.xirmo.auto

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

/**
 * App lock: fingerprint / face / phone screen-lock (PIN, pattern) to open Xirmo Auto.
 * Locks on a cold start and after 60 s in the background. If the phone has no screen lock
 * at all the lock is skipped (never locks the dealer out of their own app).
 */
object AppLock {
    private const val GRACE_MS = 60_000L
    @Volatile private var lastSeen = 0L
    @Volatile private var unlocked = false
    private var installed = false
    private var overlay: View? = null
    private var prompting = false

    const val AUTH = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun available(a: Activity): Boolean =
        BiometricManager.from(a).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS

    /** Any activity of ours pausing/resuming counts as "in use" — moving between screens never locks. */
    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { if (unlocked) lastSeen = System.currentTimeMillis() }
            override fun onActivityPaused(a: Activity) { if (unlocked) { lastSeen = System.currentTimeMillis(); if (a is MainActivity) Prefs(a).lastActive = lastSeen } }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /** Right after a password login: don't ask again. */
    fun markUnlocked(ctx: android.content.Context) { unlocked = true; lastSeen = System.currentTimeMillis(); Prefs(ctx).lastActive = lastSeen }

    /** Called from MainActivity.onResume. false = the activity was closed (go to login). */
    fun check(a: AppCompatActivity): Boolean {
        val p = Prefs(a)
        val forced = p.lockMinutes > 0 && p.deviceKey.isNotBlank()   // company policy (1.8+)
        if (!p.loggedIn || (!p.appLock && !forced)) { unlocked = true; hideOverlay(); return true }
        val now = System.currentTimeMillis()
        if (forced) {
            val limit = p.lockMinutes * 60_000L
            if (overlay != null && !unlocked) { prompt(a); return true }                      // already locked
            if (p.lastActive > 0 && now - p.lastActive < limit) { unlocked = true; return true } // used recently (also after a process restart)
            if (!available(a)) {                                                                 // no fingerprint / screen lock → password
                p.logout()
                a.startActivity(android.content.Intent(a, LoginActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
                a.finish(); return false
            }
            unlocked = false; showOverlay(a); prompt(a); return true
        }
        if (!available(a)) { unlocked = true; hideOverlay(); return true }
        if (unlocked && now - lastSeen < GRACE_MS) return true
        unlocked = false
        showOverlay(a)
        prompt(a)
        return true
    }

    /** Asks once to confirm before turning the lock on (so the dealer knows it works). */
    fun confirmEnable(a: AppCompatActivity, done: (Boolean) -> Unit) {
        if (!available(a)) { done(false); return }
        auth(a, "Turn on app lock", { done(true) }, { done(false) })
    }

    private fun prompt(a: AppCompatActivity) {
        if (prompting) return
        auth(a, "Unlock Xirmo Auto", {
            unlocked = true; lastSeen = System.currentTimeMillis(); Prefs(a).lastActive = lastSeen; hideOverlay()
        }, { /* stays locked — overlay has an Unlock button */ })
    }

    private fun auth(a: AppCompatActivity, title: String, ok: () -> Unit, fail: () -> Unit) {
        prompting = true
        val bp = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { prompting = false; ok() }
            override fun onAuthenticationError(code: Int, msg: CharSequence) { prompting = false; fail() }
        })
        try {
            bp.authenticate(BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Fingerprint, face or your phone screen lock")
                .setAllowedAuthenticators(AUTH)
                .build())
        } catch (e: Exception) { prompting = false; ok() } // never lock the user out because of a device quirk
    }

    private fun showOverlay(a: AppCompatActivity) {
        if (overlay?.parent != null && overlay?.context == a) return
        hideOverlay()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(a.dp(32), a.dp(32), a.dp(32), a.dp(32))
            addView(android.widget.ImageView(a).apply {
                setImageResource(R.drawable.ic_launcher_mono); setColorFilter(C.PRIMARY)
            }, LinearLayout.LayoutParams(a.dp(72), a.dp(72)))
            addView(android.widget.TextView(a).apply {
                text = "Xirmo Auto is locked"; textSize = 20f; setTextColor(C.TEXT)
                setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
                setPadding(0, a.dp(16), 0, a.dp(6))
            })
            addView(android.widget.TextView(a).apply {
                text = "Automatic sending keeps running in the background."; textSize = 14f; setTextColor(C.MUTED); gravity = Gravity.CENTER
            })
            addView(com.google.android.material.button.MaterialButton(a).apply {
                text = "Unlock"; setOnClickListener { prompt(a) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(24) })
        }
        val v = FrameLayout(a).apply {
            setBackgroundColor(C.BG); isClickable = true; isFocusable = true
            addView(box, FrameLayout.LayoutParams(-1, -1))
        }
        a.addContentView(v, FrameLayout.LayoutParams(-1, -1))
        v.elevation = 100f
        overlay = v
    }

    private fun hideOverlay() {
        overlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        overlay = null
    }
}
